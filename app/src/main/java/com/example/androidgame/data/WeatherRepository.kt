package com.example.androidgame.data

import android.util.Log
import com.example.androidgame.data.api.OpenMeteoApi
import com.example.androidgame.data.api.dto.CurrentWeatherDto
import com.example.androidgame.data.api.dto.toDomain
import com.example.androidgame.data.local.WeatherCacheDao
import com.example.androidgame.data.local.toCached
import com.example.androidgame.data.local.toEntity
import com.example.androidgame.domain.model.DroneBase
import com.example.androidgame.domain.model.baseFor
import com.example.androidgame.util.retryIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

const val SYNC_LOG_TAG = "DroneSync"

data class FetchFailure(
    val reason: NetworkErrorReason,
    val canRetry: Boolean,
    val notePrefix: String,
)

@Singleton
class WeatherRepository @Inject constructor(
    private val openMeteoApi: OpenMeteoApi,
    private val weatherDao: WeatherCacheDao,
    private val scope: CoroutineScope,
) {
    private val systemOnline = MutableStateFlow(true)
    private val serverReachable = MutableStateFlow(true)
    private val restoreCount = MutableStateFlow(0)

    val networkRestoreCount: StateFlow<Int> = restoreCount.asStateFlow()

    val isOnline: Boolean get() = systemOnline.value && serverReachable.value

    fun observeOnline(): Flow<Boolean> =
        combine(systemOnline, serverReachable) { system, server -> system && server }.distinctUntilChanged()

    private val inFlight = ConcurrentHashMap<String, WeatherRequest>()

    private class WeatherRequest(val deferred: Deferred<CurrentWeatherDto>) {
        val waiters = AtomicInteger(0)
    }

    fun onSystemNetworkChanged(online: Boolean) {
        if (online && !systemOnline.value) {
            serverReachable.value = true
            restoreCount.update { it + 1 }
        }
        systemOnline.value = online
    }

    fun observeCached(city: String): Flow<CachedWeather?> =
        weatherDao.observeByCity(baseFor(city).city)
            .map { it?.toCached() }
            .distinctUntilChanged()

    fun observeLastFetchedAt(): Flow<Long?> = weatherDao.observeLastFetchedAt().distinctUntilChanged()

    suspend fun isStormNow(city: String): Boolean =
        weatherDao.byCity(baseFor(city).city)
            ?.toCached()
            ?.takeIf { !it.isExpired }
            ?.weather?.toDomain()?.isStormy == true

    suspend fun stormyCities(): Set<String> = weatherDao.all()
        .filter { entry ->
            val cached = entry.toCached()
            !cached.isExpired && cached.weather.toDomain().isStormy
        }
        .map { it.city }
        .toSet()

    suspend fun getOrFetchWeather(cityName: String, forceNetwork: Boolean): CurrentWeatherDto {
        val base = baseFor(cityName)
        if (!forceNetwork) {
            val cached = weatherDao.byCity(base.city)?.toCached()
            if (cached != null && cached.isFresh) return cached.weather
        }
        return awaitRequest(base)
    }

    private suspend fun awaitRequest(base: DroneBase): CurrentWeatherDto {
        val request = inFlight.compute(base.city) { _, current ->
            (current ?: WeatherRequest(scope.async(start = CoroutineStart.LAZY) { loadFromNetwork(base) }))
                .also { it.waiters.incrementAndGet() }
        }!!
        try {
            return request.deferred.await()
        } finally {
            inFlight.compute(base.city) { _, current ->
                if (request.waiters.decrementAndGet() == 0) {
                    request.deferred.cancel()
                    if (current === request) null else current
                } else {
                    current
                }
            }
        }
    }

    private suspend fun loadFromNetwork(base: DroneBase): CurrentWeatherDto {
        Log.i(SYNC_LOG_TAG, "→ запрос погоды на сервер: ${base.city}")
        val response = try {
            retryIO { openMeteoApi.getWeather(base.latitude, base.longitude) }
        } catch (e: IOException) {
            serverReachable.value = false
            throw e
        } catch (e: HttpException) {
            serverReachable.value = true
            throw e
        } catch (e: SerializationException) {
            serverReachable.value = true
            throw e
        }
        serverReachable.value = true
        val dto = response.currentWeather
        val cached = CachedWeather(dto, timestamp = System.currentTimeMillis())

        withContext(NonCancellable) {
            weatherDao.save(cached.toEntity(base.city))
        }
        Log.i(SYNC_LOG_TAG, "← ответ сервера сохранён в базу: ${base.city}")
        return dto
    }

    fun classify(error: Throwable): FetchFailure = when (error) {
        is IOException -> FetchFailure(NetworkErrorReason.NO_NETWORK, canRetry = true, notePrefix = "Нет сети.")
        is HttpException -> {
            val code = error.code()
            FetchFailure(
                reason = when (code) {
                    429 -> NetworkErrorReason.RATE_LIMIT
                    in 500..599 -> NetworkErrorReason.SERVER_ERROR
                    else -> NetworkErrorReason.OTHER
                },
                canRetry = code == 408 || code == 429 || code >= 500,
                notePrefix = "Ошибка сервера ($code).",
            )
        }
        is SerializationException -> FetchFailure(
            NetworkErrorReason.FORMAT_ERROR,
            canRetry = false,
            notePrefix = "Ошибка формата.",
        )
        else -> FetchFailure(NetworkErrorReason.OTHER, canRetry = true, notePrefix = "Системная ошибка.")
    }
}
