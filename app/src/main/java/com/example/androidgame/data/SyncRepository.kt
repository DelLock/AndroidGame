package com.example.androidgame.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Running : SyncStatus
    data class Failed(val reason: String) : SyncStatus
}

enum class RefreshResult { SUCCESS, FAILED, SKIPPED }

private const val SYNC_INTERVAL_MS = 60_000L
private const val NEVER = Long.MIN_VALUE

@Singleton
class SyncRepository @Inject constructor(
    private val droneRepo: DroneRepository,
    private val weatherRepo: WeatherRepository,
) {
    private val syncMutex = Mutex()

    @Volatile
    private var lastAttemptMs: Long = NEVER

    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    fun observeLastSyncAt(): Flow<Long?> = weatherRepo.observeLastFetchedAt()

    suspend fun runAutoRefresh() {
        droneRepo.awaitInitialized()
        Log.i(SYNC_LOG_TAG, "автообновление: цикл запущен (интервал ${SYNC_INTERVAL_MS / 1000} с)")
        try {
            while (true) {
                var wait = millisUntilNextAttempt()
                while (wait > 0) {
                    delay(wait)
                    wait = millisUntilNextAttempt()
                }
                refresh(REASON_AUTO)
            }
        } finally {
            Log.i(SYNC_LOG_TAG, "автообновление: цикл остановлен")
        }
    }

    private fun millisUntilNextAttempt(): Long {
        val last = lastAttemptMs
        if (last == NEVER) return 0L
        return (SYNC_INTERVAL_MS - (nowMs() - last)).coerceIn(0L, SYNC_INTERVAL_MS)
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    suspend fun refresh(reason: String): RefreshResult {
        if (!syncMutex.tryLock()) {
            Log.d(SYNC_LOG_TAG, "обновление ($reason) пропущено: уже идёт другое")
            return RefreshResult.SKIPPED
        }
        val before = _status.value
        try {
            lastAttemptMs = nowMs()
            val cities = droneRepo.baseCities()
            if (cities.isEmpty()) {
                Log.i(SYNC_LOG_TAG, "обновление ($reason): в флоте нет дронов, запрашивать нечего")
                _status.value = SyncStatus.Idle
                return RefreshResult.SUCCESS
            }
            _status.value = SyncStatus.Running
            Log.i(SYNC_LOG_TAG, "обновление ($reason): запрос к серверу, базы=$cities")
            var firstError: Exception? = null
            for (city in cities) {
                try {
                    weatherRepo.getOrFetchWeather(city, forceNetwork = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (firstError == null) firstError = e
                    Log.w(SYNC_LOG_TAG, "обновление ($reason): не удалось обновить базу $city — ${e.message}")
                }
            }
            if (firstError != null) {
                val failure = weatherRepo.classify(firstError)
                _status.value = SyncStatus.Failed(failure.reason.userMessage)
                Log.w(SYNC_LOG_TAG, "обновление ($reason): не удалось — ${failure.reason}: ${firstError.message}")
                return RefreshResult.FAILED
            }
            _status.value = SyncStatus.Idle
            Log.i(SYNC_LOG_TAG, "обновление ($reason): успех")
            return RefreshResult.SUCCESS
        } catch (e: CancellationException) {
            _status.value = if (before is SyncStatus.Running) SyncStatus.Idle else before
            Log.i(SYNC_LOG_TAG, "обновление ($reason): отменено")
            throw e
        } catch (e: Exception) {
            val failure = weatherRepo.classify(e)
            _status.value = SyncStatus.Failed(failure.reason.userMessage)
            Log.w(SYNC_LOG_TAG, "обновление ($reason): не удалось — ${failure.reason}: ${e.message}")
            return RefreshResult.FAILED
        } finally {
            syncMutex.unlock()
        }
    }

    companion object {
        const val REASON_AUTO = "авто"
        const val REASON_MANUAL = "вручную"
    }
}
