package com.example.androidgame.ui.detail

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.androidgame.data.ActionOutcome
import com.example.androidgame.data.CachedWeather
import com.example.androidgame.data.DroneRepository
import com.example.androidgame.data.MissionEvent
import com.example.androidgame.data.SYNC_LOG_TAG
import com.example.androidgame.data.WeatherRepository
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.DroneTelemetry
import com.example.androidgame.domain.model.FleetSummary
import com.example.androidgame.domain.model.baseFor
import com.example.androidgame.ui.common.UiMessage
import com.example.androidgame.util.SoundManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface WeatherState {
    data object Loading : WeatherState
    data class Loaded(val telemetry: DroneTelemetry) : WeatherState
    data class Cached(val telemetry: DroneTelemetry, val reason: String, val canRetry: Boolean = true) : WeatherState
    data class Failed(val message: String, val canRetry: Boolean) : WeatherState
}

sealed interface DroneDetailUiState {
    data object Loading : DroneDetailUiState
    data class Content(
        val drone: Drone,
        val weatherState: WeatherState,
        val summary: FleetSummary,
    ) : DroneDetailUiState {
        val credits: Int get() = summary.credits
    }
    data object NotFound : DroneDetailUiState
}

private data class RetryState(val count: Int, val seenRestoreCount: Int)

private data class NetworkInfo(val isOnline: Boolean, val usedRetries: Int)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = DroneDetailViewModel.Factory::class)
class DroneDetailViewModel @AssistedInject constructor(
    @Assisted private val droneId: Int,
    private val repo: DroneRepository,
    private val weatherRepo: WeatherRepository,
    val soundManager: SoundManager,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(droneId: Int): DroneDetailViewModel
    }

    private val fetch = MutableStateFlow<FetchState>(FetchState.Loading(forced = false))
    private val retries = MutableStateFlow(RetryState(count = 0, seenRestoreCount = weatherRepo.networkRestoreCount.value))
    private var weatherJob: Job? = null

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)

    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    private val droneFlow: Flow<Drone?> = repo.observeDrone(droneId)

    private val networkFlow: Flow<NetworkInfo> = combine(
        weatherRepo.observeOnline(),
        retries,
        weatherRepo.networkRestoreCount,
    ) { online, retryState, restoreCount ->
        NetworkInfo(
            isOnline = online,
            usedRetries = if (retryState.seenRestoreCount == restoreCount) retryState.count else 0,
        )
    }

    // Город идёт в паре с данными, чтобы после смены базы не показать погоду прежнего города.
    // Подписка на погоду перезапускается только при смене города, а не при каждом тике миссии.
    private val cachedFlow: Flow<Pair<String, CachedWeather?>> = droneFlow
        .map { drone -> drone?.let { baseFor(it.baseCity).city } }
        .distinctUntilChanged()
        .flatMapLatest { city ->
            if (city == null) {
                flowOf<Pair<String, CachedWeather?>>("" to null)
            } else {
                weatherRepo.observeCached(city).map { city to it }
            }
        }

    val uiState: StateFlow<DroneDetailUiState> = combine(
        droneFlow,
        cachedFlow,
        fetch,
        networkFlow,
        repo.summary.filterNotNull(),
    ) { drone, cachedPair, fetchState, net, summary ->
        if (drone == null) {
            DroneDetailUiState.NotFound
        } else {
            val cached = cachedPair.second.takeIf { cachedPair.first == baseFor(drone.baseCity).city }
            DroneDetailUiState.Content(
                drone = drone,
                weatherState = buildWeatherState(drone, cached, fetchState, net.isOnline, net.usedRetries),
                summary = summary,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DroneDetailUiState.Loading)

    init {
        viewModelScope.launch {
            repo.awaitInitialized()
            if (repo.drone(droneId) != null) loadWeather(forceNetwork = false)
        }
        viewModelScope.launch {
            repo.missionEvents.collect { events ->
                val droneName = repo.drone(droneId)?.name ?: return@collect
                val relevant = events.filter { event ->
                    when (event) {
                        is MissionEvent.Completed -> event.droneName == droneName
                        is MissionEvent.Storm -> event.droneName == droneName
                    }
                }
                if (relevant.isNotEmpty()) {
                    missionText(relevant)?.let { messageChannel.send(UiMessage(it, long = true)) }
                }
            }
        }
    }

    private fun missionText(events: List<MissionEvent>): String? {
        val completed = events.filterIsInstance<MissionEvent.Completed>()
        val storms = events.filterIsInstance<MissionEvent.Storm>()
        val lines = mutableListOf<String>()
        for (comp in completed) {
            lines += "Миссия «${comp.droneName}» завершена! Награда +${comp.reward}⚡, данные +${comp.cargoGain}%."
        }
        for (storm in storms) {
            lines += DroneGameEngine.formatStormNotice(storm.droneName)
        }
        return lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    fun onRefreshWeather() {
        val restore = weatherRepo.networkRestoreCount.value
        val retryState = retries.value
        val used = if (retryState.seenRestoreCount == restore) retryState.count else 0
        if (weatherJob?.isActive == true || used >= MAX_MANUAL_RETRIES) return
        retries.value = RetryState(count = used + 1, seenRestoreCount = restore)
        loadWeather(forceNetwork = true)
    }

    fun onRename(newName: String) = runAction { repo.renameDrone(droneId, newName) }

    fun onSetBase(baseCity: String) {
        viewModelScope.launch {
            val outcome = repo.setDroneBase(droneId, baseCity)
            messageChannel.send(UiMessage(outcome.message))
            if (outcome is ActionOutcome.Done) {
                retries.value = RetryState(count = 0, seenRestoreCount = weatherRepo.networkRestoreCount.value)
                loadWeather(forceNetwork = false)
            }
        }
    }

    fun onCollectData() {
        val content = uiState.value as? DroneDetailUiState.Content
        val isWindy = when (val ws = content?.weatherState) {
            is WeatherState.Loaded -> ws.telemetry.weather.isWindy
            is WeatherState.Cached -> !ws.telemetry.isExpired && ws.telemetry.weather.isWindy
            else -> true
        }
        runAction { repo.collectData(droneId, isWindy) }
    }

    fun onTransmitData() = runAction { repo.transmitData(droneId) }

    fun onHibernate() = runAction { repo.hibernate(droneId) }

    fun onReset() = runAction { repo.resetDrone(droneId) }

    fun onStartMission(durationSeconds: Int) = runAction { repo.startMission(droneId, durationSeconds) }

    fun onUpgradeBattery() = runAction { repo.upgradeBattery(droneId) }

    fun onUpgradeCargo() = runAction { repo.upgradeCargo(droneId) }

    fun onUpgradeCooling() = runAction { repo.upgradeCooling(droneId) }

    fun onToggleFavorite() = runAction { repo.toggleFavorite(droneId) }

    private fun runAction(block: suspend () -> ActionOutcome) {
        viewModelScope.launch { messageChannel.send(UiMessage(block().message)) }
    }

    private fun loadWeather(forceNetwork: Boolean) {
        weatherJob?.cancel()
        weatherJob = viewModelScope.launch {
            val city = repo.drone(droneId)?.baseCity ?: return@launch
            fetch.value = FetchState.Loading(forceNetwork)
            val result = try {
                weatherRepo.getOrFetchWeather(city, forceNetwork)
                retries.update { it.copy(count = 0) }
                FetchState.Succeeded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(SYNC_LOG_TAG, "карточка дрона $droneId: запрос погоды не удался: ${e.message}")
                FetchState.Failed(weatherRepo.classify(e))
            }
            fetch.value = result
            if (forceNetwork) {
                messageChannel.send(
                    UiMessage(
                        if (result is FetchState.Failed) {
                            "Не удалось обновить погоду: ${result.failure.reason.userMessage}"
                        } else {
                            "Погода обновлена"
                        },
                    ),
                )
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
