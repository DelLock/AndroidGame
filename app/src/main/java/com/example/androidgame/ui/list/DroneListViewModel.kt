package com.example.androidgame.ui.list

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.androidgame.data.DroneRepository
import com.example.androidgame.data.MissionEvent
import com.example.androidgame.data.WeatherRepository
import com.example.androidgame.domain.model.Drone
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

    private val currentQuery: DroneListQuery
        get() = DroneListQuery(
            search = searchQuery,
            status = if (selectedFilter == DroneFilter.ALL) null else Drone.Status.valueOf(selectedFilter.name),
            onlyFavorites = onlyFavorites,
            sort = sort,
        )

    val uiState: DroneListUiState
        get() = DroneListUiState(
            drones = repoDrones,
            credits = repoCredits,
            searchQuery = searchQuery,
            selectedFilter = selectedFilter,
            sort = sort,
            onlyFavorites = onlyFavorites,
            lastDeletedDroneName = lastDeletedDrone?.name,
            undoTimerSeconds = undoTimerSeconds,
            missionNoticeMessage = missionNoticeMessage,
            isOnline = weatherRepo.isOnline,
            isLoading = false,
        )

    private var repoDrones by mutableStateOf<List<Drone>>(emptyList())
    private var repoCredits by mutableIntStateOf(300)

    init {
        viewModelScope.launch {
            repo.observeCredits().collect { repoCredits = it }
        }
        viewModelScope.launch {
            repo.missionEvents.collect { event ->
                when (event) {
                    is MissionEvent.Completed -> {
                        missionNoticeMessage = "Миссия «${event.droneName}» завершена! Награда +${event.reward}⚡, данные +${event.cargoGain}%."
                    }
                    is MissionEvent.Storm -> {
                        missionNoticeMessage = "⚠️ Дрон «${event.droneName}» попал в шторм! Связь потеряна, полёт сорван."
                    }
                }
            }
        }
        updateQueryObserver()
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
        repo.toggleFavorite(id)
    }

    fun onAddDrone(name: String? = null) {
        repo.addDrone(name)
    }

    fun onDeleteDrone(id: Int) {
        viewModelScope.launch {
            val droneToDelete = repo.drone(id)
            if (droneToDelete != null) {
                lastDeletedDrone = droneToDelete
                repo.deleteDrone(id)
                startUndoTimer()
            }
        }
    }

    fun onRestoreDeletedDrone() {
        val target = lastDeletedDrone ?: return
        lastDeletedDrone = null
        undoTimerSeconds = 0
        undoJob?.cancel()
        repo.restoreDrone(target)
    }

    fun onDismissMissionNotice() {
        missionNoticeMessage = null
    }

    fun onHibernateAll() {
        repo.hibernateAll()
    }

    fun onTransmitAll() {
        repo.transmitAll()
    }

    private var searchJob: Job? = null

    private fun updateQueryObserver() {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            repo.observeSearch(currentQuery).collect { repoDrones = it }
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
