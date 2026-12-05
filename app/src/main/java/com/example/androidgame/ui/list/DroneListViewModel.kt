package com.example.androidgame.ui.list

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.androidgame.data.DroneRepository
import com.example.androidgame.data.MissionEventListener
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

    private var lastDeletedDrone by mutableStateOf<Drone?>(null)
    private var undoTimerSeconds by mutableIntStateOf(0)
    private var missionNoticeMessage by mutableStateOf<String?>(null)

    private var undoJob: Job? = null
    private var searchJob: Job? = null
    private var repoDrones by mutableStateOf<List<Drone>>(emptyList())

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
            val currentDrones = repoDrones.map { existing -> activeMap[existing.id] ?: existing }
            return DroneListUiState(
                drones = currentDrones,
                credits = repo.credits,
                searchQuery = searchQuery,
                selectedFilter = selectedFilter,
                sort = sort,
                onlyFavorites = onlyFavorites,
                lastDeletedDroneName = lastDeletedDrone?.name,
                undoTimerSeconds = undoTimerSeconds,
                missionNoticeMessage = missionNoticeMessage,
                isOnline = weatherRepo.isOnline,
                isLoading = !repo.isInitialized,
            )
        }

    init {
        repo.missionEventListener = MissionEventListener { droneName, reward, cargoGain, isStorm ->
            missionNoticeMessage = if (isStorm) {
                DroneGameEngine.formatStormNotice(droneName)
            } else {
                "Миссия «$droneName» завершена! Награда +${reward}⚡, данные +${cargoGain}%."
            }
        }
        viewModelScope.launch {
            snapshotFlow { Pair(repo.drones, currentQuery) }.collect {
                repoDrones = repo.searchDrones(currentQuery)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        repo.missionEventListener = null
    }

    fun onSearchQueryChange(newQuery: String) {
        searchQuery = newQuery
        updateQueryObserver()
    }

    fun onFilterChange(newFilter: DroneFilter) {
        selectedFilter = newFilter
        updateQueryObserver()
    }

    fun onSortChange(newSort: DroneSort) {
        sort = newSort
        updateQueryObserver()
    }

    fun onToggleFavoritesOnly() {
        onlyFavorites = !onlyFavorites
        updateQueryObserver()
    }

    fun onToggleFavorite(id: Int) {
        viewModelScope.launch {
            repo.toggleFavorite(id)
            updateQueryObserver()
        }
    }

    fun onAddDrone(name: String? = null) {
        viewModelScope.launch {
            repo.addDrone(name)
            updateQueryObserver()
        }
    }

    fun onDeleteDrone(id: Int) {
        viewModelScope.launch {
            val droneToDelete = repo.drone(id)
            if (droneToDelete != null) {
                lastDeletedDrone = droneToDelete
                repo.deleteDrone(id)
                startUndoTimer()
                updateQueryObserver()
            }
        }
    }

    fun onRestoreDeletedDrone() {
        val target = lastDeletedDrone ?: return
        lastDeletedDrone = null
        undoTimerSeconds = 0
        undoJob?.cancel()
        viewModelScope.launch {
            repo.restoreDrone(target)
            updateQueryObserver()
        }
    }

    fun onDismissMissionNotice() {
        missionNoticeMessage = null
    }

    fun onHibernateAll() {
        viewModelScope.launch {
            repo.hibernateAll()
            updateQueryObserver()
        }
    }

    fun onTransmitAll() {
        viewModelScope.launch {
            repo.transmitAll()
            updateQueryObserver()
        }
    }

    private fun updateQueryObserver() {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            repoDrones = repo.searchDrones(currentQuery)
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
            lastDeletedDrone = null
        }
    }
}
