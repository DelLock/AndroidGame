package com.example.androidgame.ui.list

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.androidgame.data.ActionOutcome
import com.example.androidgame.data.DroneRepository
import com.example.androidgame.data.MissionEvent
import com.example.androidgame.data.RefreshResult
import com.example.androidgame.data.SyncRepository
import com.example.androidgame.data.SyncStatus
import com.example.androidgame.data.WeatherRepository
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.DroneListQuery
import com.example.androidgame.domain.model.DroneSort
import com.example.androidgame.domain.model.FleetSummary
import com.example.androidgame.ui.common.UiMessage
import com.example.androidgame.util.SoundManager
import com.example.androidgame.util.debounceExceptFirst
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

enum class DroneFilter { ALL, NORMAL, ON_MISSION, OVERHEATED, DEPLETED, FULL_CARGO }

data class DroneListUiState(
    val drones: List<Drone> = emptyList(),
    val summary: FleetSummary? = null,
    val selectedFilter: DroneFilter = DroneFilter.ALL,
    val sort: DroneSort = DroneSort.DEFAULT,
    val onlyFavorites: Boolean = false,
    val lastDeletedDroneName: String? = null,
    val undoTimerSeconds: Int = 0,
    val lastSyncAt: Long? = null,
    val syncStatus: SyncStatus = SyncStatus.Idle,
    val isOnline: Boolean = true,
    val isLoading: Boolean = true,
    val initError: String? = null,
)

private data class ListSelection(
    val filter: DroneFilter = DroneFilter.ALL,
    val sort: DroneSort = DroneSort.DEFAULT,
    val onlyFavorites: Boolean = false,
)

private data class UndoState(
    val stack: List<Drone> = emptyList(),
    val secondsLeft: Int = 0,
)

private data class ListStatus(
    val lastSyncAt: Long?,
    val syncStatus: SyncStatus,
    val isOnline: Boolean,
    val initError: String?,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DroneListViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repo: DroneRepository,
    private val syncRepo: SyncRepository,
    weatherRepo: WeatherRepository,
    val soundManager: SoundManager,
) : ViewModel() {

    var searchText: String by mutableStateOf(savedStateHandle.get<String>(KEY_SEARCH).orEmpty())
        private set

    private val selection = MutableStateFlow(
        ListSelection(
            filter = enumOrDefault(savedStateHandle.get<String>(KEY_FILTER), DroneFilter.ALL),
            sort = enumOrDefault(savedStateHandle.get<String>(KEY_SORT), DroneSort.DEFAULT),
            onlyFavorites = savedStateHandle.get<Boolean>(KEY_FAVORITES) ?: false,
        ),
    )

    private val undo = MutableStateFlow(UndoState())
    private var undoJob: Job? = null

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)

    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    private val appliedSearch: Flow<String> = snapshotFlow { searchText }
        .map { it.trim() }
        .distinctUntilChanged()
        .debounceExceptFirst(SEARCH_DEBOUNCE_MS)

    private val queryFlow: Flow<DroneListQuery> = combine(appliedSearch, selection) { search, sel ->
        DroneListQuery(
            search = search,
            status = if (sel.filter == DroneFilter.ALL) null else Drone.Status.valueOf(sel.filter.name),
            onlyFavorites = sel.onlyFavorites,
            sort = sel.sort,
        )
    }.distinctUntilChanged()

    private val dronesFlow: Flow<List<Drone>> = queryFlow.flatMapLatest { repo.observeDrones(it) }

    private val statusFlow: Flow<ListStatus> = combine(
        syncRepo.observeLastSyncAt(),
        syncRepo.status,
        weatherRepo.observeOnline(),
        repo.initError,
    ) { lastSyncAt, syncStatus, online, initError ->
        ListStatus(lastSyncAt, syncStatus, online, initError)
    }

    val uiState: StateFlow<DroneListUiState> = channelFlow {
        launch { syncRepo.runAutoRefresh() }
        combine(dronesFlow, repo.summary, selection, statusFlow, undo) { drones, summary, sel, status, undoState ->
            DroneListUiState(
                drones = drones,
                summary = summary,
                selectedFilter = sel.filter,
                sort = sel.sort,
                onlyFavorites = sel.onlyFavorites,
                lastDeletedDroneName = undoState.stack.lastOrNull()?.name,
                undoTimerSeconds = undoState.secondsLeft,
                lastSyncAt = status.lastSyncAt,
                syncStatus = status.syncStatus,
                isOnline = status.isOnline,
                isLoading = false,
                initError = status.initError,
            )
        }.collect { send(it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DroneListUiState())

    init {
        viewModelScope.launch {
            repo.missionEvents.collect { events ->
                missionText(events)?.let { messageChannel.send(UiMessage(it, long = true)) }
            }
        }
    }

    fun onSearchQueryChange(newQuery: String) {
        searchText = newQuery
        savedStateHandle[KEY_SEARCH] = newQuery
    }

    fun onFilterChange(newFilter: DroneFilter) = updateSelection { it.copy(filter = newFilter) }

    fun onSortChange(newSort: DroneSort) = updateSelection { it.copy(sort = newSort) }

    fun onToggleFavoritesOnly() = updateSelection { it.copy(onlyFavorites = !it.onlyFavorites) }

    private fun updateSelection(change: (ListSelection) -> ListSelection) {
        val updated = change(selection.value)
        selection.value = updated
        savedStateHandle[KEY_FILTER] = updated.filter.name
        savedStateHandle[KEY_SORT] = updated.sort.name
        savedStateHandle[KEY_FAVORITES] = updated.onlyFavorites
    }

    fun onToggleFavorite(id: Int) = runAction { repo.toggleFavorite(id) }

    fun onAddDrone(name: String? = null) = runAction { repo.addDrone(name) }

    fun onHibernateAll() = runAction { repo.hibernateAll() }

    fun onTransmitAll() = runAction { repo.transmitAll() }

    fun onDeleteDrone(id: Int) {
        viewModelScope.launch {
            val result = repo.deleteDrone(id)
            val drone = result.drone
            if (drone != null) {
                undo.update { it.copy(stack = it.stack + drone) }
                startUndoTimer()
            } else {
                messageChannel.send(UiMessage(result.outcome.message))
            }
        }
    }

    fun onRestoreDeletedDrone() {
        val target = undo.value.stack.lastOrNull() ?: return
        undo.update { it.copy(stack = it.stack.dropLast(1)) }
        viewModelScope.launch {
            val outcome = repo.restoreDrone(target)
            if (outcome !is ActionOutcome.Done) {
                undo.update { it.copy(stack = it.stack + target) }
            }
            messageChannel.send(UiMessage(outcome.message))
            if (undo.value.stack.isNotEmpty()) {
                startUndoTimer()
            } else {
                undoJob?.cancel()
                undo.update { it.copy(secondsLeft = 0) }
            }
        }
    }

    private fun startUndoTimer() {
        undoJob?.cancel()
        undo.update { it.copy(secondsLeft = UNDO_SECONDS) }
        undoJob = viewModelScope.launch {
            while (undo.value.secondsLeft > 0) {
                delay(1.seconds)
                undo.update { it.copy(secondsLeft = (it.secondsLeft - 1).coerceAtLeast(0)) }
            }
            undo.value = UndoState()
        }
    }

    fun onRefresh() {
        viewModelScope.launch {
            when (syncRepo.refresh(SyncRepository.REASON_MANUAL)) {
                RefreshResult.SUCCESS -> messageChannel.send(UiMessage("Данные обновлены"))
                RefreshResult.FAILED -> messageChannel.send(
                    UiMessage("Не удалось обновить данные. Показаны сохранённые"),
                )
                RefreshResult.SKIPPED -> Unit
            }
        }
    }

    private fun runAction(block: suspend () -> ActionOutcome) {
        viewModelScope.launch { messageChannel.send(UiMessage(block().message)) }
    }

    private fun missionText(events: List<MissionEvent>): String? {
        val completed = events.filterIsInstance<MissionEvent.Completed>()
        val storms = events.filterIsInstance<MissionEvent.Storm>()
        val lines = mutableListOf<String>()
        when (completed.size) {
            0 -> Unit
            1 -> completed.first().let {
                lines += "Миссия «${it.droneName}» завершена! Награда +${it.reward}⚡, данные +${it.cargoGain}%."
            }
            else -> lines += "Завершено миссий: ${completed.size}. Награда +${completed.sumOf { it.reward }}⚡."
        }
        when (storms.size) {
            0 -> Unit
            1 -> lines += DroneGameEngine.formatStormNotice(storms.first().droneName)
            else -> lines += "⚠️ Шторм сбил дронов: ${storms.size}. Данные утеряны, системы перегреты."
        }
        return lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private companion object {
        const val KEY_SEARCH = "search"
        const val KEY_FILTER = "filter"
        const val KEY_SORT = "sort"
        const val KEY_FAVORITES = "favorites"
        const val SEARCH_DEBOUNCE_MS = 300L
        const val STOP_TIMEOUT_MS = 5_000L
        const val UNDO_SECONDS = 10

        inline fun <reified E : Enum<E>> enumOrDefault(name: String?, default: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: default
    }
}
