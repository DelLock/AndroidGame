package com.example.androidgame.ui.detail

import com.example.androidgame.data.CachedWeather
import com.example.androidgame.data.FetchFailure
import com.example.androidgame.data.api.dto.toDomain
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneBase
import com.example.androidgame.domain.model.DroneTelemetry
import com.example.androidgame.domain.model.baseFor

const val MAX_MANUAL_RETRIES = 3

sealed interface FetchState {
    data class Loading(val forced: Boolean) : FetchState
    data object Succeeded : FetchState
    /** [at] — когда запрос упал: если в базе уже лежат более свежие данные, ошибка устарела. */
    data class Failed(val failure: FetchFailure, val at: Long = System.currentTimeMillis()) : FetchState
}

fun buildWeatherState(
    drone: Drone,
    cached: CachedWeather?,
    fetch: FetchState,
    isOnline: Boolean,
    usedRetries: Int,
): WeatherState = applyRetryLimit(rawWeatherState(drone, cached, fetch, isOnline), usedRetries)

private fun rawWeatherState(
    drone: Drone,
    cached: CachedWeather?,
    fetch: FetchState,
    isOnline: Boolean,
): WeatherState {
    if (fetch is FetchState.Loading && (fetch.forced || cached == null || !cached.isFresh)) {
        return WeatherState.Loading
    }
    val failure = (fetch as? FetchState.Failed)?.takeIf { cached == null || cached.timestamp <= it.at }?.failure
    if (cached == null) {
        return if (failure != null) {
            WeatherState.Failed(failure.reason.userMessage, failure.canRetry)
        } else {
            WeatherState.Loading
        }
    }
    val base = baseFor(drone.baseCity)
    return when {
        failure != null -> cachedState(drone, base, cached, failure.notePrefix, failure.canRetry)
        !isOnline -> cachedState(drone, base, cached, "Нет сети.", canRetry = true)
        else -> WeatherState.Loaded(onlineTelemetry(drone, base, cached))
    }
}

private fun cachedState(
    drone: Drone,
    base: DroneBase,
    cached: CachedWeather,
    notePrefix: String,
    canRetry: Boolean,
): WeatherState.Cached {
    val expired = if (cached.isExpired) " [УСТАРЕЛО > 2ч]" else ""
    val telemetry = DroneTelemetry(
        model = "CyberScout ${drone.name}",
        firmware = "v3.12.8-cyber-OFFLINE",
        rangeKm = 100 + (drone.id * 10),
        sensorType = "LiDAR (из кэша)",
        weather = cached.weather.toDomain(),
        notes = "$notePrefix Показаны сохранённые данные (${base.city})$expired.",
        isOnlineData = false,
        canRetry = canRetry,
        isExpired = cached.isExpired,
        fetchedAt = cached.timestamp,
    )
    return WeatherState.Cached(
        telemetry = telemetry,
        reason = if (canRetry) "Загружено из кэша" else "Повторный запрос не поможет",
        canRetry = canRetry,
    )
}

private fun onlineTelemetry(drone: Drone, base: DroneBase, cached: CachedWeather) = DroneTelemetry(
    model = "CyberScout ${drone.name}",
    firmware = "v3.12.8-cyber-LIVE",
    rangeKm = 100 + (drone.id * 10),
    sensorType = "LiDAR / Quantum Optical (Онлайн)",
    weather = cached.weather.toDomain(),
    notes = "Прямой поток метеоданных успешно получен по сети с Open-Meteo API (${base.city}).",
    isOnlineData = true,
    fetchedAt = cached.timestamp,
)

private fun applyRetryLimit(state: WeatherState, usedRetries: Int): WeatherState {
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
