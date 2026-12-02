package com.example.androidgame.ui.list

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.example.androidgame.data.DroneRepository
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneListQuery
import com.example.androidgame.domain.model.DroneSort
import com.example.androidgame.util.SoundManager
import dagger.hilt.android.lifecycle.HiltViewModel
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
    val soundManager: SoundManager,
) : ViewModel() {

    private var searchQuery by mutableStateOf("")
    private var selectedFilter by mutableStateOf(DroneFilter.ALL)
    private var sort by mutableStateOf(DroneSort.DEFAULT)
    private var onlyFavorites by mutableStateOf(false)

    // Собирается из репозитория при каждом чтении: Compose видит чтение и обновляет экран.
    // Поиск, фильтры и сортировку уже выполнила база данных: сюда приходит готовый список.
    val uiState: DroneListUiState
        get() = DroneListUiState(
            drones = repo.visibleDrones,
            credits = repo.credits,
            searchQuery = searchQuery,
            selectedFilter = selectedFilter,
            sort = sort,
            onlyFavorites = onlyFavorites,
            lastDeletedDroneName = repo.lastDeletedDrone?.name,
            undoTimerSeconds = repo.undoTimerSeconds,
            missionNoticeMessage = repo.missionMessage,
            isOnline = repo.isOnline,
            isLoading = !repo.isLoaded,
        )

    init {
        // Репозиторий общий на приложение: новая ViewModel сообщает ему свои параметры списка.
        pushQuery()
    }

    fun onSearchQueryChange(newQuery: String) {
        searchQuery = newQuery
        pushQuery()
    }

    fun onFilterChange(newFilter: DroneFilter) {
        selectedFilter = newFilter
        pushQuery()
    }

    fun onSortChange(newSort: DroneSort) {
        sort = newSort
        pushQuery()
    }

    fun onToggleFavoritesOnly() {
        onlyFavorites = !onlyFavorites
        pushQuery()
    }

    fun onToggleFavorite(id: Int) {
        repo.toggleFavorite(id)
    }

    fun onAddDrone(name: String? = null) {
        repo.addDrone(name)
    }

    fun onDeleteDrone(id: Int) {
        repo.deleteDrone(id)
    }

    fun onRestoreDeletedDrone() {
        repo.restoreLastDeletedDrone()
    }

    fun onDismissMissionNotice() {
        repo.clearMissionNotice()
    }

    fun onHibernateAll() {
        repo.hibernateAll()
    }

    fun onTransmitAll() {
        repo.transmitAll()
    }

    private fun pushQuery() {
        repo.setListQuery(
            DroneListQuery(
                search = searchQuery,
                status = if (selectedFilter == DroneFilter.ALL) null else Drone.Status.valueOf(selectedFilter.name),
                onlyFavorites = onlyFavorites,
                sort = sort,
            ),
        )
    }
}
