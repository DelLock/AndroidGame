package com.example.androidgame

import com.example.androidgame.data.CachedWeather
import com.example.androidgame.data.FetchFailure
import com.example.androidgame.data.NetworkErrorReason
import com.example.androidgame.data.api.dto.CurrentWeatherDto
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.ui.detail.FetchState
import com.example.androidgame.ui.detail.MAX_MANUAL_RETRIES
import com.example.androidgame.ui.detail.WeatherState
import com.example.androidgame.ui.detail.buildWeatherState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherStateFactoryTest {
    private val drone = Drone(id = 1, name = "Дрон")
    private val dto = CurrentWeatherDto(temperature = 10.0, windSpeedKmH = 5.0, weatherCode = 1)
    private val fresh = CachedWeather(dto, System.currentTimeMillis())
    private val old = CachedWeather(dto, System.currentTimeMillis() - 30 * 60_000L)

    private fun failure(canRetry: Boolean = true) = FetchFailure(NetworkErrorReason.SERVER_ERROR, canRetry, "Ошибка сервера (503).")

    @Test
    fun noCache_loadingThenFailed() {
        assertEquals(WeatherState.Loading, buildWeatherState(drone, null, FetchState.Loading(false), true, 0))
        val failed = buildWeatherState(drone, null, FetchState.Failed(failure()), true, 0)
        assertTrue(failed is WeatherState.Failed)
    }

    @Test
    fun freshCache_online_isLoaded() {
        assertTrue(buildWeatherState(drone, fresh, FetchState.Succeeded, true, 0) is WeatherState.Loaded)
    }

    @Test
    fun cacheAppearsFromOutside_screenUpdatesWithoutOwnRequest() {

        assertEquals(WeatherState.Loading, buildWeatherState(drone, old, FetchState.Loading(false), true, 0))
        assertTrue(buildWeatherState(drone, fresh, FetchState.Loading(false), true, 0) is WeatherState.Loaded)
    }

    @Test
    fun offline_orFailure_showsSavedData_withTime() {
        val offline = buildWeatherState(drone, fresh, FetchState.Succeeded, false, 0) as WeatherState.Cached
        assertEquals(fresh.timestamp, offline.telemetry.fetchedAt)
        val failed = buildWeatherState(drone, old, FetchState.Failed(failure()), true, 0) as WeatherState.Cached
        assertFalse(failed.telemetry.isOnlineData)
        assertTrue(failed.telemetry.notes.contains("Ошибка сервера (503)"))
    }

    @Test
    fun forcedRefresh_showsLoading() {
        assertEquals(WeatherState.Loading, buildWeatherState(drone, fresh, FetchState.Loading(true), true, 0))
    }

    @Test
    fun retryLimit_disablesRetry() {
        val s = buildWeatherState(drone, old, FetchState.Failed(failure()), true, MAX_MANUAL_RETRIES) as WeatherState.Cached
        assertFalse(s.canRetry)
    }

    @Test
    fun oldFailure_isIgnored_whenCacheIsNewer() {
        // Запрос упал раньше, чем автообновление записало свежие данные: ошибка не показывается.
        val failedEarlier = FetchState.Failed(failure(), at = fresh.timestamp - 1_000)
        assertTrue(buildWeatherState(drone, fresh, failedEarlier, true, 0) is WeatherState.Loaded)
    }
}
