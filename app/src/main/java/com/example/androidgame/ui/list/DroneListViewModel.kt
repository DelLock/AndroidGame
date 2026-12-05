package com.example.androidgame.ui.list

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.androidgame.data.DroneRepository
import com.example.androidgame.data.DronesChangedListener
import com.example.androidgame.data.MissionEventListener
import com.example.androidgame.data.WeatherRepository
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.DroneListQuery
import com.example.androidgame.domain.model.DroneSort
import com.example.androidgame.util.SoundManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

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

    private var missionNoticeMessage by mutableStateOf<String?>(null)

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
            val query = currentQuery
            val trimmedSearch = query.search.trim()
            val activeMap = repo.drones.associateBy { it.id }
            val currentDrones = repoDrones
                .mapNotNull { activeMap[it.id] }
                .filter { d ->
                    (!query.onlyFavorites || d.isFavorite) &&
                        (query.status == null || d.status == query.status) &&
                        (trimmedSearch.isEmpty() || d.name.contains(trimmedSearch, ignoreCase = true))
                }
            return DroneListUiState(
                drones = currentDrones,
                credits = repo.credits,
                searchQuery = searchQuery,
                selectedFilter = selectedFilter,
                sort = sort,
                onlyFavorites = onlyFavorites,
                lastDeletedDroneName = repo.lastDeletedDrone?.name,
                undoTimerSeconds = repo.undoTimerSeconds,
                missionNoticeMessage = missionNoticeMessage,
                isOnline = weatherRepo.isOnline,
                isLoading = !repo.isInitialized,
            )
        }

    init {
        repo.missionEventListener = MissionEventListener { droneName, reward, cargoGain, isStorm ->
            val nextNotice = if (isStorm) {
                DroneGameEngine.formatStormNotice(droneName)
            } else {
                "Миссия «$droneName» завершена! Награда +${reward}⚡, данные +${cargoGain}%."
            }
            missionNoticeMessage = if (missionNoticeMessage == null) {
                nextNotice
            } else {
                "${missionNoticeMessage}\n$nextNotice"
            }
        }
        repo.dronesChangedListener = DronesChangedListener {
            scheduleSearch()
        }
        if (repo.isInitialized) {
            scheduleSearch()
        }
    }

    override fun onCleared() {
        super.onCleared()
        repo.missionEventListener = null
        repo.dronesChangedListener = null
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
            repo.deleteDrone(id)
        }
    }

    fun onRestoreDeletedDrone() {
        repo.restoreDeletedDrone()
    }

    fun onDismissMissionNotice() {
        missionNoticeMessage = null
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
