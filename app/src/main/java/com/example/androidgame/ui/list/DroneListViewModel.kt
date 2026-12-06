package com.example.androidgame.ui.list

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.androidgame.data.DroneRepository
import com.example.androidgame.data.MissionEvent
import com.example.androidgame.data.WeatherRepository
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.DroneListQuery
import com.example.androidgame.domain.model.DroneSort
import com.example.androidgame.util.SoundManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

enum class DroneFilter { ALL, NORMAL, ON_MISSION, OVERHEATED, DEPLETED, FULL_CARGO }

data class DroneListUiState(
    val drones: List<Drone> = emptyList(),
    val credits: Int = 300,
    val searchQuery: String = "",
    val selectedFilter: DroneFilter = DroneFilter.ALL,
    val sort: DroneSort = DroneSort.DEFAULT,
    val onlyFavorites: Boolean = false,
    val lastDeletedDroneName: String? = null,
    val undoTimerSeconds: Int = 0,
    val missionNoticeMessage: String? = null,
    val isOnline: Boolean = true,
    val isLoading: Boolean = false,
    val initError: String? = null,
    val writeError: String? = null,
)

@HiltViewModel
class DroneListViewModel @Inject constructor(
    private val repo: DroneRepository,
    private val weatherRepo: WeatherRepository,
    val soundManager: SoundManager,
) : ViewModel() {

    private var searchQuery by mutableStateOf("")
    private var selectedFilter by mutableStateOf(DroneFilter.ALL)
    private var sort by mutableStateOf(DroneSort.DEFAULT)
    private var onlyFavorites by mutableStateOf(false)

    private var missionNoticeMessage by mutableStateOf<String?>(null)

    private val deletedStack = mutableStateListOf<Drone>()
    private var undoTimerSeconds by mutableIntStateOf(0)
    private var undoJob: Job? = null

    private var searchJob: Job? = null
    private var repoDrones by mutableStateOf<List<Drone>>(emptyList())
    private var lastObservedVersion by mutableIntStateOf(-1)

    val repoVersion: Int
        get() = repo.dronesVersion

    private val currentQuery: DroneListQuery
        get() = DroneListQuery(
            search = searchQuery,
            status = if (selectedFilter == DroneFilter.ALL) null else Drone.Status.valueOf(selectedFilter.name),
            onlyFavorites = onlyFavorites,
            sort = sort,
        )

    val uiState: DroneListUiState
        get() {
            val activeMap = repo.drones.associateBy { it.id }
            val currentDrones = repoDrones.mapNotNull { activeMap[it.id] }
            return DroneListUiState(
                drones = currentDrones,
                credits = repo.credits,
                searchQuery = searchQuery,
                selectedFilter = selectedFilter,
                sort = sort,
                onlyFavorites = onlyFavorites,
                lastDeletedDroneName = deletedStack.lastOrNull()?.name,
                undoTimerSeconds = undoTimerSeconds,
                missionNoticeMessage = missionNoticeMessage,
                isOnline = weatherRepo.isOnline,
                isLoading = !repo.isInitialized,
                initError = repo.initError,
                writeError = repo.writeError,
            )
        }

    init {
        viewModelScope.launch {
            repo.awaitInitialized()
            scheduleSearch()
        }
    }

    fun onRepositoryVersionChanged(version: Int) {
        if (version != lastObservedVersion) {
            lastObservedVersion = version
            scheduleSearch()
        }
        val events = repo.consumeMissionEvents()
        for (event in events) {
            val nextNotice = when (event) {
                is MissionEvent.Completed -> "Миссия «${event.droneName}» завершена! Награда +${event.reward}⚡, данные +${event.cargoGain}%."
                is MissionEvent.Storm -> DroneGameEngine.formatStormNotice(event.droneName)
            }
            missionNoticeMessage = if (missionNoticeMessage == null) {
                nextNotice
            } else {
                "${missionNoticeMessage}\n$nextNotice"
            }
        }
    }

    private fun scheduleSearch() {
        val query = currentQuery
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            repoDrones = repo.searchDrones(query)
        }
    }

    fun onSearchQueryChange(newQuery: String) {
        searchQuery = newQuery
        scheduleSearch()
    }

    fun onFilterChange(newFilter: DroneFilter) {
        selectedFilter = newFilter
        scheduleSearch()
    }

    fun onSortChange(newSort: DroneSort) {
        sort = newSort
        scheduleSearch()
    }

    fun onToggleFavoritesOnly() {
        onlyFavorites = !onlyFavorites
        scheduleSearch()
    }

    fun onToggleFavorite(id: Int) {
        viewModelScope.launch {
            repo.toggleFavorite(id)
        }
    }

    fun onAddDrone(name: String? = null) {
        viewModelScope.launch {
            repo.addDrone(name)
        }
    }

    fun onDeleteDrone(id: Int) {
        viewModelScope.launch {
            val deleted = repo.deleteDrone(id)
            if (deleted != null) {
                deletedStack.add(deleted)
                startUndoTimer()
            }
        }
    }

    fun onRestoreDeletedDrone() {
        val target = if (deletedStack.isNotEmpty()) deletedStack.removeAt(deletedStack.lastIndex) else return
        viewModelScope.launch {
            val restored = repo.restoreDrone(target)
            if (!restored) {
                deletedStack.add(target)
            }
            if (deletedStack.isNotEmpty()) {
                startUndoTimer()
            } else {
                undoTimerSeconds = 0
                undoJob?.cancel()
            }
        }
    }

    private fun startUndoTimer() {
        undoJob?.cancel()
        undoTimerSeconds = 10
        undoJob = viewModelScope.launch {
            while (undoTimerSeconds > 0) {
                delay(1.seconds)
                undoTimerSeconds--
            }
            deletedStack.clear()
        }
    }

    fun onDismissMissionNotice() {
        missionNoticeMessage = null
    }

    fun onClearWriteError() {
        repo.clearWriteError()
    }

    fun onHibernateAll() {
        viewModelScope.launch {
            repo.hibernateAll()
        }
    }

    fun onTransmitAll() {
        viewModelScope.launch {
            repo.transmitAll()
        }
    }
}
