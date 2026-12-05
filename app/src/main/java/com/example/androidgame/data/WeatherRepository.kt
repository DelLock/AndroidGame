package com.example.androidgame.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.androidgame.data.api.OpenMeteoApi
import com.example.androidgame.data.api.dto.CurrentWeatherDto
import com.example.androidgame.data.api.dto.toDomain
import com.example.androidgame.data.local.WeatherCacheDao
import com.example.androidgame.data.local.toCached
import com.example.androidgame.data.local.toEntity
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneBase
import com.example.androidgame.domain.model.DroneTelemetry
import com.example.androidgame.domain.model.baseFor
import com.example.androidgame.util.retryIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "WeatherRepository"

@Singleton
class WeatherRepository @Inject constructor(
    private val openMeteoApi: OpenMeteoApi,
    private val weatherDao: WeatherCacheDao,
    private val scope: CoroutineScope,
) {
    private var systemOnline by mutableStateOf(true)
    private var serverReachable by mutableStateOf(true)

    var networkRestoreCount by mutableIntStateOf(0)
        private set

    val isOnline: Boolean get() = systemOnline && serverReachable

    private val cityWeatherCache = ConcurrentHashMap<String, CachedWeather>()
    private val inFlight = ConcurrentHashMap<String, WeatherRequest>()

    private class WeatherRequest(val deferred: Deferred<CurrentWeatherDto>) {
        val waiters = AtomicInteger(0)
    }

    suspend fun loadInitialCache() {
        val saved = weatherDao.all()
        saved.forEach { cityWeatherCache[it.city] = it.toCached() }
    }

    fun onSystemNetworkChanged(online: Boolean) {
        if (online && !systemOnline) {
            serverReachable = true
            networkRestoreCount++
        }
        systemOnline = online
    }

    fun isStormNow(city: String): Boolean =
        cityWeatherCache[baseFor(city).city]?.takeIf { !it.isExpired }?.weather?.toDomain()?.isStormy == true

    fun getStormyCities(): Set<String> = cityWeatherCache
        .filterValues { !it.isExpired && it.weather.toDomain().isStormy }
        .keys
        .toSet()

    fun prefetchWeather(city: String) {
        scope.launch {
            try {
                getOrFetchWeather(city, forceNetwork = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Ошибка подгрузки погоды для города $city", e)
            }
        }
    }

    suspend fun getOrFetchWeather(cityName: String, forceNetwork: Boolean): CurrentWeatherDto {
        val base = baseFor(cityName)
        val cached = cityWeatherCache[base.city]

        if (!forceNetwork && cached != null && cached.isFresh) {
            return cached.weather
        }

        val request = inFlight.computeIfAbsent(base.city) {
            WeatherRequest(scope.async(start = CoroutineStart.LAZY) { loadFromNetwork(base) })
        }

        request.waiters.incrementAndGet()
        try {
            return request.deferred.await()
        } finally {
            if (request.waiters.decrementAndGet() == 0) {
                inFlight.remove(base.city, request)
                request.deferred.cancel()
            }
        }
    }

    private suspend fun loadFromNetwork(base: DroneBase): CurrentWeatherDto {
        val response = try {
            retryIO { openMeteoApi.getWeather(base.latitude, base.longitude) }
        } catch (e: IOException) {
            serverReachable = false
            throw e
        } catch (e: HttpException) {
            serverReachable = true
            throw e
        } catch (e: SerializationException) {
            serverReachable = true
            throw e
        }
        serverReachable = true
        val dto = response.currentWeather
        val cached = CachedWeather(dto, timestamp = System.currentTimeMillis())
        cityWeatherCache[base.city] = cached
        withContext(NonCancellable) {
            try {
                weatherDao.save(cached.toEntity(base.city))
            } catch (e: Exception) {
                Log.e(TAG, "Не удалось сохранить кэш погоды для ${base.city}", e)
            }
        }
        return dto
    }

    private fun buildCachedTelemetry(
        target: Drone,
        base: DroneBase,
        cached: CachedWeather,
        notePrefix: String,
        canRetry: Boolean = true,
    ): DroneTelemetry {
        val expiredStr = if (cached.isExpired) " [УСТАРЕЛО > 2ч]" else ""
        return DroneTelemetry(
            model = "CyberScout ${target.name}",
            firmware = "v3.12.8-cyber-OFFLINE",
            rangeKm = 100 + (target.id * 10),
            sensorType = "LiDAR (из кэша)",
            weather = cached.weather.toDomain(),
            notes = "$notePrefix Показаны сохранённые данные (${base.city})$expiredStr.",
            isOnlineData = false,
            canRetry = canRetry,
            isExpired = cached.isExpired,
            fetchedAt = cached.timestamp,
        )
    }

    suspend fun fetchTelemetry(drone: Drone, forceRefresh: Boolean = false): DroneTelemetry {
        val base = baseFor(drone.baseCity)

        val fresh = cityWeatherCache[base.city]?.takeIf { it.isFresh }
        if (!forceRefresh && !isOnline && fresh != null) {
            return buildCachedTelemetry(drone, base, fresh, "Нет сети.")
        }

        try {
            val dto = getOrFetchWeather(base.city, forceNetwork = forceRefresh)
            return DroneTelemetry(
                model = "CyberScout ${drone.name}",
                firmware = "v3.12.8-cyber-LIVE",
                rangeKm = 100 + (drone.id * 10),
                sensorType = "LiDAR / Quantum Optical (Онлайн)",
                weather = dto.toDomain(),
                notes = "Прямой поток метеоданных успешно получен по сети с Open-Meteo API (${base.city}).",
                isOnlineData = true,
                fetchedAt = cityWeatherCache[base.city]?.timestamp ?: System.currentTimeMillis(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            val cached = cityWeatherCache[base.city]
            if (cached != null) {
                return buildCachedTelemetry(drone, base, cached, "Нет сети.")
            }
            throw DroneNetworkException(
                reason = NetworkErrorReason.NO_NETWORK,
                canRetry = true,
                cause = e,
            )
        } catch (e: HttpException) {
            val cached = cityWeatherCache[base.city]
            val canRetry = e.code() == 408 || e.code() == 429 || e.code() >= 500
            val reason = when (e.code()) {
                429 -> NetworkErrorReason.RATE_LIMIT
                in 500..599 -> NetworkErrorReason.SERVER_ERROR
                else -> NetworkErrorReason.OTHER
            }
            if (cached != null) {
                return buildCachedTelemetry(drone, base, cached, "Ошибка сервера (${e.code()}).", canRetry)
            }
            throw DroneNetworkException(
                reason = reason,
                canRetry = canRetry,
                cause = e,
            )
        } catch (e: SerializationException) {
            Log.e(TAG, "Ошибка десериализации ответа сервера для дрона ${drone.id}", e)
            val cached = cityWeatherCache[base.city]
            if (cached != null) {
                return buildCachedTelemetry(drone, base, cached, "Ошибка формата.", canRetry = false)
            }
            throw DroneNetworkException(
                reason = NetworkErrorReason.FORMAT_ERROR,
                canRetry = false,
                cause = e,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Неожиданная ошибка при получении телеметрии для дрона ${drone.id}", e)
            val cached = cityWeatherCache[base.city]
            if (cached != null) {
                return buildCachedTelemetry(drone, base, cached, "Системная ошибка.")
            }
            throw DroneNetworkException(
                reason = NetworkErrorReason.OTHER,
                canRetry = true,
                cause = e,
            )
        }
    }
}
