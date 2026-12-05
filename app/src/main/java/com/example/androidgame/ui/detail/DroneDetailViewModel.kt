package com.example.androidgame.ui.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.androidgame.data.DroneNetworkException
import com.example.androidgame.data.DroneRepository
import com.example.androidgame.data.WeatherRepository
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneTelemetry
import com.example.androidgame.util.SoundManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
        val credits: Int,
    ) : DroneDetailUiState
    data object NotFound : DroneDetailUiState
}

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

    private var weather: WeatherState by mutableStateOf(WeatherState.Loading)
    private var retryCount by mutableIntStateOf(0)
    private var seenRestoreCount by mutableIntStateOf(weatherRepo.networkRestoreCount)
    private var weatherJob: Job? = null
    private var weatherLoadedForBase: String? = null

    private val usedRetries: Int
        get() = if (seenRestoreCount == weatherRepo.networkRestoreCount) retryCount else 0

    val uiState: DroneDetailUiState
        get() {
            if (!repo.isInitialized) return DroneDetailUiState.Loading
            val drone = repo.drones.find { it.id == droneId } ?: return DroneDetailUiState.NotFound
            return DroneDetailUiState.Content(drone, applyRetryLimit(weather), repo.credits)
        }

    init {
        viewModelScope.launch {
            var attempts = 0
            while (attempts < 50) {
                if (repo.isInitialized) {
                    val drone = repo.drones.find { it.id == droneId } ?: repo.drone(droneId)
                    if (drone != null) {
                        loadWeather(forceNetwork = false)
                        return@launch
                    }
                    return@launch
                }
                delay(50)
                attempts++
            }
        }
    }

    fun onRefreshWeather() {
        if (weatherJob?.isActive == true || usedRetries >= MAX_MANUAL_RETRIES) return
        retryCount = usedRetries + 1
        seenRestoreCount = weatherRepo.networkRestoreCount
        loadWeather(forceNetwork = true)
    }

    fun onRename(newName: String) {
        viewModelScope.launch {
            repo.renameDrone(droneId, newName)
        }
    }

    fun onSetBase(baseCity: String) {
        val drone = repo.drones.find { it.id == droneId } ?: return
        if (drone.status == Drone.Status.ON_MISSION) return
        viewModelScope.launch {
            repo.setDroneBase(droneId, baseCity)
            retryCount = 0
            weatherJob?.cancel()
            loadWeather(forceNetwork = false)
        }
    }

    fun onCollectData() {
        val content = uiState as? DroneDetailUiState.Content
        val isWindy = when (val ws = content?.weatherState) {
            is WeatherState.Loaded -> ws.telemetry.weather.isWindy
            is WeatherState.Cached -> ws.telemetry.weather.isWindy
            else -> false
        }
        viewModelScope.launch {
            repo.collectData(droneId, isWindy)
        }
    }

    fun onTransmitData() {
        viewModelScope.launch {
            repo.transmitData(droneId)
        }
    }

    fun onHibernate() {
        viewModelScope.launch {
            repo.hibernate(droneId)
        }
    }

    fun onReset() {
        viewModelScope.launch {
            repo.resetDrone(droneId)
        }
    }

    fun onStartMission(durationSeconds: Int) {
        viewModelScope.launch {
            repo.startMission(id = droneId, durationSeconds = durationSeconds)
        }
    }

    fun onUpgradeBattery() {
        viewModelScope.launch {
            repo.upgradeBattery(droneId)
        }
    }

    fun onUpgradeCargo() {
        viewModelScope.launch {
            repo.upgradeCargo(droneId)
        }
    }

    fun onUpgradeCooling() {
        viewModelScope.launch {
            repo.upgradeCooling(droneId)
        }
    }

    fun onToggleFavorite() {
        viewModelScope.launch {
            repo.toggleFavorite(droneId)
        }
    }

    fun onDelete() {
        viewModelScope.launch {
            repo.deleteDrone(droneId)
        }
    }

    private fun loadWeather(forceNetwork: Boolean) {
        weather = WeatherState.Loading
        weatherJob = viewModelScope.launch {
            val target = repo.drones.find { it.id == droneId } ?: repo.drone(droneId)
            if (target == null) {
                return@launch
            }
            weatherLoadedForBase = target.baseCity
            try {
                val telemetry = weatherRepo.fetchTelemetry(target, forceRefresh = forceNetwork)
                weather = if (telemetry.isOnlineData) {
                    retryCount = 0
                    WeatherState.Loaded(telemetry)
                } else {
                    WeatherState.Cached(
                        telemetry = telemetry,
                        reason = if (telemetry.canRetry) "Загружено из кэша" else "Повторный запрос не поможет",
                        canRetry = telemetry.canRetry,
                    )
                }
            } catch (e: DroneNetworkException) {
                weather = WeatherState.Failed(e.reason.userMessage, e.canRetry)
            }
        }
    }

    private fun applyRetryLimit(state: WeatherState): WeatherState {
        if (usedRetries < MAX_MANUAL_RETRIES) return state
        return when (state) {
            is WeatherState.Cached -> state.copy(canRetry = false, reason = "Лимит повторов исчерпан")
            is WeatherState.Failed -> state.copy(
                canRetry = false,
                message = "${state.message}. Лимит повторов исчерпан",
            )
            else -> state
        }
    }

    private companion object {
        const val MAX_MANUAL_RETRIES = 3
    }
}
