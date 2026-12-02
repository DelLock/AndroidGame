package com.example.androidgame.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.room3.withWriteTransaction
import com.example.androidgame.data.api.OpenMeteoApi
import com.example.androidgame.data.api.dto.CurrentWeatherDto
import com.example.androidgame.data.api.dto.toDomain
import com.example.androidgame.data.legacy.LegacyPrefsImporter
import com.example.androidgame.data.legacy.START_CREDITS
import com.example.androidgame.data.local.DroneDatabase
import com.example.androidgame.data.local.PlayerEntity
import com.example.androidgame.data.local.toCached
import com.example.androidgame.data.local.toDomain
import com.example.androidgame.data.local.toEntity
import com.example.androidgame.domain.model.ALL_BASES
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneBase
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.DroneListQuery
import com.example.androidgame.domain.model.DroneTelemetry
import com.example.androidgame.domain.model.NORMAL_COLLECT_COST
import com.example.androidgame.domain.model.WINDY_COLLECT_COST
import com.example.androidgame.domain.model.baseFor
import com.example.androidgame.domain.model.startDrones
import com.example.androidgame.util.retryIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

private const val TAG = "DroneRepository"

/**
 * Единый источник данных приложения.
 *
 * - Источник правды — база Room: дроны, кредиты и кэш погоды. Каждое действие игрока
 *   выполняется одной транзакцией (`write`): изменения нескольких таблиц применяются целиком
 *   или не применяются вообще.
 * - Состояние для экранов (`drones`, `visibleDrones`, `credits`) — копия данных из базы
 *   в Compose-состоянии. Она обновляется после каждой записи и после каждого тика миссий
 *   (так же, как в лекции про Room; Flow в курсе будет позже).
 * - Все зависимости приходят через конструктор (Hilt): репозиторий сам ничего не создаёт.
 *   Один экземпляр на приложение (`@Singleton`), потому что в нём общее состояние экранов.
 */
@Singleton
class DroneRepository @Inject constructor(
    private val openMeteoApi: OpenMeteoApi,
    private val db: DroneDatabase,
    private val legacyImporter: LegacyPrefsImporter,
    private val scope: CoroutineScope,
) {
    private val droneDao = db.droneDao()
    private val playerDao = db.playerDao()
    private val weatherDao = db.weatherCacheDao()

    /** Все дроны (для карточки и проверок). Не зависит от фильтра списка. */
    var drones: List<Drone> by mutableStateOf(emptyList())
        private set

    /** Результат SQL-запроса списка: поиск, фильтры и сортировку выполнила база. */
    var visibleDrones: List<Drone> by mutableStateOf(emptyList())
        private set

    var credits by mutableIntStateOf(0)
        private set

    /** false, пока данные первый раз не прочитаны из базы. */
    var isLoaded by mutableStateOf(false)
        private set

    var lastDeletedDrone: Drone? by mutableStateOf(null)
        private set

    var undoTimerSeconds by mutableIntStateOf(0)
        private set

    var missionMessage: String? by mutableStateOf(null)
        private set

    private var listQuery = DroneListQuery()
    private var refreshTicket = 0

    private var missionNoticeTimerSeconds = 0

    // Видит ли система интернет (обновляется из DroneApp через ConnectivityMonitor).
    private var systemOnline by mutableStateOf(true)

    // false, если последний запрос провалился из-за сети (нет ответа сервера).
    private var serverReachable by mutableStateOf(true)

    /** Растёт при каждом возвращении сети: по нему карточка сбрасывает лимит повторов. */
    var networkRestoreCount by mutableIntStateOf(0)
        private set

    val isOnline: Boolean get() = systemOnline && serverReachable

    fun onSystemNetworkChanged(online: Boolean) {
        if (online && !systemOnline) {
            serverReachable = true
            networkRestoreCount++
        }
        systemOnline = online
    }

    private class WeatherRequest(val deferred: Deferred<CurrentWeatherDto>) {
        var waiters = 0
    }

    // Рабочая копия кэша погоды в памяти; каждая запись дублируется в таблицу weather_cache.
    private val cityWeatherCache = mutableMapOf<String, CachedWeather>()
    private val inFlight = mutableMapOf<String, WeatherRequest>()

    private val unhandledCompletedMissions = mutableListOf<String>()
    private var totalPendingReward = 0

    private var undoJob: Job? = null
    private var missionNoticeJob: Job? = null

    private sealed interface MissionEvent {
        data class Completed(val droneName: String, val reward: Int, val cargoGain: Int) : MissionEvent
        data class Storm(val droneName: String) : MissionEvent
    }

    init {
        scope.launch {
            try {
                seedIfNeeded()
                loadWeatherCache()
                refresh()
                refreshWeatherForActiveMissions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Не удалось прочитать базу данных", e)
            } finally {
                isLoaded = true
            }
            while (isActive) {
                delay(1.seconds)
                try {
                    tickMissions()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Ошибка обновления миссий", e)
                }
            }
        }
    }

    fun drone(id: Int): Drone? = drones.find { it.id == id }

    // ---------------------------------------------------------------- список

    /** Меняет поиск, фильтры и сортировку списка: новый SQL-запрос выполняет база. */
    fun setListQuery(query: DroneListQuery) {
        if (query == listQuery) return
        listQuery = query
        scope.launch { refresh() }
    }

    // ---------------------------------------------------------------- база данных

    /**
     * Первый запуск: если в базе ещё нет игрока, создаём данные. Старые данные из
     * SharedPreferences (прошлая версия приложения) переносим в Room, иначе — стартовый флот.
     * Если пользователь удалил всех дронов, строка игрока остаётся и стартовый флот не возвращается.
     */
    private suspend fun seedIfNeeded() {
        if (playerDao.credits() != null) return
        val legacy = withContext(Dispatchers.IO) { legacyImporter.read() }
        db.withWriteTransaction {
            if (legacy != null) {
                playerDao.save(PlayerEntity(credits = legacy.credits))
                droneDao.saveAll(legacy.drones.map { it.toEntity() })
                legacy.weather.forEach { (city, cached) -> weatherDao.save(cached.toEntity(city)) }
            } else {
                playerDao.save(PlayerEntity(credits = START_CREDITS))
                droneDao.saveAll(startDrones().map { it.toEntity() })
            }
        }
        if (legacy != null) {
            withContext(Dispatchers.IO) { legacyImporter.clear() }
        }
    }

    private suspend fun loadWeatherCache() {
        weatherDao.all().forEach { cityWeatherCache[it.city] = it.toCached() }
    }

    /** Перечитывает данные из базы в состояние экранов. Устаревший ответ отбрасывается. */
    private suspend fun refresh() {
        val ticket = ++refreshTicket
        val query = listQuery
        val all = droneDao.all().map { it.toDomain() }
        val visible = droneDao.search(
            query = query.search.trim().lowercase(),
            status = query.status?.name.orEmpty(),
            onlyFavorites = query.onlyFavorites,
            sort = query.sort.name,
        ).map { it.toDomain() }
        val money = playerDao.credits()
        if (ticket != refreshTicket) return
        drones = all
        visibleDrones = visible
        if (money != null) credits = money
    }

    /**
     * Действие игрока = одна транзакция. Если внутри произойдёт сбой, откатятся все изменения
     * всех таблиц. После фиксации обновляем состояние экранов.
     */
    private fun write(onCommitted: () -> Unit = {}, action: suspend () -> Unit): Job = scope.launch {
        try {
            db.withWriteTransaction { action() }
            onCommitted()
            refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Транзакция откатана, изменения не сохранены", e)
            refresh()
        }
    }

    private fun modify(id: Int, change: (Drone) -> Drone?): Job = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write
        val updated = change(current) ?: return@write
        droneDao.save(updated.toEntity())
    }

    // ---------------------------------------------------------------- сеть и погода

    private fun refreshWeatherForActiveMissions() {
        val activeCities = drones.filter { it.activeMissionRemaining > 0 }.map { it.baseCity }.distinct()
        activeCities.forEach { prefetchWeather(it) }
    }

    private fun prefetchWeather(city: String) {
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

    private suspend fun getOrFetchWeather(cityName: String, forceNetwork: Boolean): CurrentWeatherDto {
        val base = baseFor(cityName)
        val cached = cityWeatherCache[base.city]

        if (!forceNetwork && cached != null && cached.isFresh) {
            return cached.weather
        }

        // Один запрос на город: новые вызовы ждут уже идущий.
        val request = inFlight[base.city]
            ?: WeatherRequest(scope.async(start = CoroutineStart.LAZY) { loadFromNetwork(base) })
                .also { inFlight[base.city] = it }

        request.waiters++
        try {
            return request.deferred.await()
        } finally {
            request.waiters--
            // Ушли все ожидающие (например, пользователь нажал «Назад») — запрос отменяется.
            if (request.waiters == 0) {
                if (inFlight[base.city] === request) inFlight.remove(base.city)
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
        // Последний успешный ответ переживает перезапуск: на нём держится работа без интернета.
        scope.launch {
            try {
                weatherDao.save(cached.toEntity(base.city))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Не удалось сохранить кэш погоды для ${base.city}", e)
            }
        }
        return dto
    }

    private fun isStormNow(city: String): Boolean =
        cityWeatherCache[baseFor(city).city]?.takeIf { !it.isExpired }?.weather?.toDomain()?.isStormy == true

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

    suspend fun fetchTelemetry(id: Int, forceRefresh: Boolean = false): DroneTelemetry {
        val target = droneDao.byId(id)?.toDomain() ?: throw DroneNotFoundException()
        val base = baseFor(target.baseCity)

        // Без сети свежий кэш нельзя показывать как «Онлайн».
        val fresh = cityWeatherCache[base.city]?.takeIf { it.isFresh }
        if (!forceRefresh && !isOnline && fresh != null) {
            return buildCachedTelemetry(target, base, fresh, "Нет сети.")
        }

        try {
            val dto = getOrFetchWeather(base.city, forceNetwork = forceRefresh)
            return DroneTelemetry(
                model = "CyberScout ${target.name}",
                firmware = "v3.12.8-cyber-LIVE",
                rangeKm = 100 + (target.id * 10),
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
                return buildCachedTelemetry(target, base, cached, "Нет сети.")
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
                return buildCachedTelemetry(target, base, cached, "Ошибка сервера (${e.code()}).", canRetry)
            }
            throw DroneNetworkException(
                reason = reason,
                canRetry = canRetry,
                cause = e,
            )
        } catch (e: SerializationException) {
            Log.e(TAG, "Ошибка десериализации ответа сервера для дрона $id", e)
            val cached = cityWeatherCache[base.city]
            if (cached != null) {
                return buildCachedTelemetry(target, base, cached, "Ошибка формата.", canRetry = false)
            }
            throw DroneNetworkException(
                reason = NetworkErrorReason.FORMAT_ERROR,
                canRetry = false,
                cause = e,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Неожиданная ошибка при получении телеметрии для дрона $id", e)
            val cached = cityWeatherCache[base.city]
            if (cached != null) {
                return buildCachedTelemetry(target, base, cached, "Системная ошибка.")
            }
            throw DroneNetworkException(
                reason = NetworkErrorReason.OTHER,
                canRetry = true,
                cause = e,
            )
        }
    }

    // ---------------------------------------------------------------- действия игрока

    fun addDrone(customName: String? = null): Job = write {
        val nextId = droneDao.maxId() + 1
        val defaultName = "Дрон X-%02d".format(nextId)
        val droneName = if (customName.isNullOrBlank()) defaultName else customName.trim()
        val newDrone = Drone(
            id = nextId,
            name = droneName,
            baseCity = ALL_BASES[(nextId - 1) % ALL_BASES.size].city,
            battery = 100,
            cargo = 0,
            temperature = 20,
        )
        droneDao.save(newDrone.toEntity())
    }

    /** Добавляет сразу много дронов с разным зарядом и рангом (для проверки длинного списка). */
    fun addDrones(count: Int): Job = write {
        val firstId = droneDao.maxId() + 1
        val fleet = List(count) { i ->
            val id = firstId + i
            Drone(
                id = id,
                name = "Дрон X-%02d".format(id),
                baseCity = ALL_BASES[(id - 1) % ALL_BASES.size].city,
                rankLevel = 1 + id % 5,
                battery = 100 - (id * 7) % 90,
                temperature = if (id % 6 == 0) 85 else 20,
            )
        }
        droneDao.saveAll(fleet.map { it.toEntity() })
    }

    fun deleteDrone(id: Int): Job {
        var deleted: Drone? = null
        return write(onCommitted = { deleted?.let { startUndoWindow(it) } }) {
            val target = droneDao.byId(id)?.toDomain() ?: return@write
            droneDao.delete(id)
            deleted = target
        }
    }

    private fun startUndoWindow(target: Drone) {
        lastDeletedDrone = target
        undoTimerSeconds = 10
        undoJob?.cancel()
        undoJob = scope.launch {
            while (undoTimerSeconds > 0) {
                delay(1.seconds)
                undoTimerSeconds = undoTimerSeconds - 1
            }
            lastDeletedDrone = null
        }
    }

    fun restoreLastDeletedDrone(): Job {
        undoJob?.cancel()
        val target = lastDeletedDrone
        lastDeletedDrone = null
        undoTimerSeconds = 0
        return write {
            if (target != null && droneDao.byId(target.id) == null) {
                droneDao.save(target.toEntity())
            }
        }
    }

    fun clearMissionNotice() {
        missionNoticeJob?.cancel()
        unhandledCompletedMissions.clear()
        totalPendingReward = 0
        missionMessage = null
        missionNoticeTimerSeconds = 0
    }

    private fun triggerMissionNotice(droneName: String, reward: Int, cargoGain: Int) {
        unhandledCompletedMissions.add(droneName)
        totalPendingReward += reward

        val count = unhandledCompletedMissions.size
        missionMessage = DroneGameEngine.formatMissionNotice(
            droneName = droneName,
            reward = reward,
            cargoGain = cargoGain,
            queueCount = count,
            totalReward = totalPendingReward,
        )
        restartNoticeTimer()
    }

    private fun triggerStormNotice(droneName: String) {
        missionMessage = DroneGameEngine.formatStormNotice(droneName)
        restartNoticeTimer()
    }

    private fun restartNoticeTimer() {
        missionNoticeTimerSeconds = 8
        missionNoticeJob?.cancel()
        missionNoticeJob = scope.launch {
            while (missionNoticeTimerSeconds > 0) {
                delay(1.seconds)
                missionNoticeTimerSeconds = missionNoticeTimerSeconds - 1
            }
            clearMissionNotice()
        }
    }

    fun renameDrone(id: Int, newName: String): Job = modify(id) { current ->
        if (newName.isBlank()) null else current.copy(name = newName.trim())
    }

    fun setDroneBase(id: Int, baseCity: String): Job = modify(id) { it.copy(baseCity = baseCity) }

    fun toggleFavorite(id: Int): Job = modify(id) { it.copy(isFavorite = !it.isFavorite) }

    fun collectData(id: Int, isWindy: Boolean = false): Job = modify(id) { current ->
        if (!current.canCollectData) {
            null
        } else {
            val cost = if (isWindy) WINDY_COLLECT_COST else NORMAL_COLLECT_COST
            current.copy(
                cargo = (current.cargo + 25).coerceAtMost(current.maxCargo),
                battery = (current.battery - cost).coerceAtLeast(0),
                temperature = (current.temperature + current.heatRate).coerceAtMost(100),
            )
        }
    }

    /**
     * Главное «составное» действие: передача данных на базу меняет сразу два объекта —
     * дрона (память, заряд, нагрев) и кредиты игрока. Оба изменения — в одной транзакции:
     * если запись прервётся между ними, не сохранится ни одно.
     */
    fun transmitData(id: Int): Job = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write
        if (!current.canTransmitData) return@write
        val reward = current.cargo / 2
        droneDao.save(
            current.copy(
                cargo = 0,
                battery = (current.battery - 15).coerceAtLeast(0),
                temperature = (current.temperature - 20).coerceAtLeast(20),
            ).toEntity(),
        )
        playerDao.addCredits(reward)
    }

    fun hibernate(id: Int): Job = modify(id) { current ->
        if (!current.canHibernate) null else current.copy(battery = current.maxBattery, temperature = 20)
    }

    fun resetDrone(id: Int): Job = modify(id) { current ->
        current.copy(
            rankLevel = 1,
            battery = 100,
            maxBattery = 100,
            cargo = 0,
            maxCargo = 100,
            temperature = 20,
            heatRate = 15,
            missionsCompleted = 0,
            activeMissionDuration = 0,
            activeMissionRemaining = 0,
            missionIsStormy = false,
        )
    }

    fun hibernateAll(): Job = write {
        val changed = droneDao.all().map { it.toDomain() }.filter { it.canHibernate }
            .map { it.copy(battery = it.maxBattery, temperature = 20) }
        droneDao.saveAll(changed.map { it.toEntity() })
    }

    fun transmitAll(): Job = write {
        var totalReward = 0
        val changed = droneDao.all().map { it.toDomain() }.filter { it.canTransmitData }.map { drone ->
            totalReward += drone.cargo / 2
            drone.copy(
                cargo = 0,
                battery = (drone.battery - 15).coerceAtLeast(0),
                temperature = (drone.temperature - 20).coerceAtLeast(20),
            )
        }
        droneDao.saveAll(changed.map { it.toEntity() })
        playerDao.addCredits(totalReward)
    }

    fun startMission(id: Int, durationSeconds: Int): Job {
        val city = drone(id)?.baseCity
        val isLaunchStormy = city != null && isStormNow(city)
        val job = write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write
            val money = playerDao.credits() ?: 0
            if (!current.canStartMission(durationSeconds, money)) return@write
            playerDao.addCredits(-current.missionLaunchCost(durationSeconds))
            droneDao.save(
                current.copy(
                    activeMissionDuration = durationSeconds,
                    activeMissionRemaining = durationSeconds,
                    missionIsStormy = isLaunchStormy,
                    battery = (current.battery - DroneGameEngine.batteryCostForMission(durationSeconds))
                        .coerceAtLeast(0),
                ).toEntity(),
            )
        }
        if (city != null) {
            scope.launch {
                job.join()
                prefetchWeather(city)
            }
        }
        return job
    }

    /**
     * Раз в секунду двигает миссии. Награда за миссию и состояние дрона меняются в одной
     * транзакции. Прогресс миссии хранится в базе, поэтому после остановки процесса
     * миссия продолжится с того же места.
     */
    private suspend fun tickMissions() {
        // Вылетов нет — базу не трогаем: иначе каждую секунду открывалась бы транзакция.
        if (drones.none { it.activeMissionRemaining > 0 }) return

        // Снимок штормовых городов берём здесь, в главном потоке: внутри транзакции код
        // выполняется в потоке Room, а кэш в памяти принадлежит главному.
        val stormyCities = cityWeatherCache
            .filterValues { !it.isExpired && it.weather.toDomain().isStormy }
            .keys
            .toSet()
        val events = mutableListOf<MissionEvent>()

        val changed = db.withWriteTransaction {
            val active = droneDao.onMission().map { it.toDomain() }
            if (active.isEmpty()) return@withWriteTransaction false

            var rewards = 0
            val updated = active.map { drone ->
                val newRemaining = drone.activeMissionRemaining - 1
                val isCityStormy = drone.missionIsStormy || baseFor(drone.baseCity).city in stormyCities

                if (isCityStormy && (drone.activeMissionDuration >= 30) &&
                    (newRemaining == (drone.activeMissionDuration / 2))
                ) {
                    events += MissionEvent.Storm(drone.name)
                    drone.copy(
                        activeMissionDuration = 0,
                        activeMissionRemaining = 0,
                        missionIsStormy = false,
                        cargo = 0,
                        battery = 0,
                        temperature = 90,
                    )
                } else if (newRemaining <= 0) {
                    val reward = DroneGameEngine.missionReward(drone.activeMissionDuration)
                    val cargoGain = DroneGameEngine.cargoGain(drone.activeMissionDuration)
                    val expGain = DroneGameEngine.expGain(drone.activeMissionDuration)
                    rewards += reward
                    val (totalMissions, newRankLevel) = DroneGameEngine.calculateRank(drone.missionsCompleted, expGain)
                    events += MissionEvent.Completed(drone.name, reward, cargoGain)
                    drone.copy(
                        activeMissionDuration = 0,
                        activeMissionRemaining = 0,
                        missionIsStormy = false,
                        missionsCompleted = totalMissions,
                        rankLevel = newRankLevel,
                        cargo = (drone.cargo + cargoGain).coerceAtMost(drone.maxCargo),
                        temperature = (drone.temperature + 10).coerceAtMost(100),
                    )
                } else {
                    drone.copy(activeMissionRemaining = newRemaining)
                }
            }
            droneDao.saveAll(updated.map { it.toEntity() })
            if (rewards > 0) playerDao.addCredits(rewards)
            true
        }

        if (changed) {
            events.forEach { event ->
                when (event) {
                    is MissionEvent.Completed -> triggerMissionNotice(event.droneName, event.reward, event.cargoGain)
                    is MissionEvent.Storm -> triggerStormNotice(event.droneName)
                }
            }
            refresh()
        }
    }

    // ---------------------------------------------------------------- улучшения

    private fun upgrade(id: Int, change: (Drone) -> Drone?): Job = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write
        val cost = current.upgradeCost
        val money = playerDao.credits() ?: 0
        if (money < cost) return@write
        val updated = change(current) ?: return@write
        playerDao.addCredits(-cost)
        droneDao.save(updated.toEntity())
    }

    fun upgradeBattery(id: Int): Job = upgrade(id) { current ->
        val newMax = current.maxBattery + current.batteryBoostAmount
        current.copy(
            maxBattery = newMax,
            battery = (current.battery + current.batteryBoostAmount).coerceAtMost(newMax),
        )
    }

    fun upgradeCargo(id: Int): Job = upgrade(id) { current ->
        val newMax = current.maxCargo + current.cargoBoostAmount
        current.copy(
            maxCargo = newMax,
            cargo = current.cargo.coerceAtMost(newMax),
        )
    }

    fun upgradeCooling(id: Int): Job = upgrade(id) { current ->
        if (current.heatRate <= 5) {
            null
        } else {
            current.copy(heatRate = (current.heatRate - current.coolingBoostAmount).coerceAtLeast(5))
        }
    }
}
