package com.example.androidgame.data

import android.util.Log
import androidx.room3.withWriteTransaction
import com.example.androidgame.BuildConfig
import com.example.androidgame.data.legacy.LegacyPrefsImporter
import com.example.androidgame.data.legacy.START_CREDITS
import com.example.androidgame.data.local.DroneDatabase
import com.example.androidgame.data.local.PlayerEntity
import com.example.androidgame.data.local.toDomain
import com.example.androidgame.data.local.toEntity
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneListQuery
import com.example.androidgame.domain.model.FleetSummary
import com.example.androidgame.domain.model.baseFor
import com.example.androidgame.domain.model.createDroneBatch
import com.example.androidgame.domain.model.startDrones
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

private const val TAG = "DroneRepository"
private const val NOT_FOUND = "Дрон не найден"

@Singleton
class DroneRepository @Inject constructor(
    private val db: DroneDatabase,
    private val weatherRepo: WeatherRepository,
    private val legacyImporter: LegacyPrefsImporter,
    private val missionManager: MissionManager,
    private val actionManager: DroneActionManager,
    private val scope: CoroutineScope,
) {
    private val droneDao = db.droneDao()
    private val playerDao = db.playerDao()
    private val weatherDao = db.weatherCacheDao()
    private val writeMutex = Mutex()

    private val _isInitialized = MutableStateFlow(false)

    private val _initError = MutableStateFlow<String?>(null)
    val initError: StateFlow<String?> = _initError.asStateFlow()

    private val _missionEvents = MutableSharedFlow<List<MissionEvent>>(extraBufferCapacity = 16)

    val missionEvents: SharedFlow<List<MissionEvent>> = _missionEvents.asSharedFlow()

    val summary: StateFlow<FleetSummary?> = whenReady { summaryFlow() }
        .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            try {
                seedIfNeeded()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Ошибка инициализации базы данных", e)
                _initError.value = e.message ?: "Ошибка инициализации базы данных"
            } finally {
                _isInitialized.value = true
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
        if (BuildConfig.DEBUG) {
            // Только для отладки: правки из Database Inspector идут мимо Room и не будят подписчиков.
            // Принудительная проверка раз в секунду нужна, чтобы удаление строки сразу было видно в приложении.
            scope.launch {
                awaitInitialized()
                while (isActive) {
                    delay(1_000)
                    try {
                        db.invalidationTracker.refreshAsync()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "refreshAsync не удался", e)
                    }
                }
            }
        }
    }

    suspend fun awaitInitialized() {
        _isInitialized.first { it }
    }

    fun observeDrones(query: DroneListQuery): Flow<List<Drone>> = whenReady {
        droneDao.observeSearch(
            query = query.search.trim().lowercase(),
            status = query.status?.name.orEmpty(),
            onlyFavorites = query.onlyFavorites,
            sort = query.sort.name,
        ).map { rows -> rows.map { it.toDomain() } }.distinctUntilChanged()
    }.orFallback(emptyList())

    fun observeDrone(id: Int): Flow<Drone?> = whenReady {
        droneDao.observeById(id).map { it?.toDomain() }.distinctUntilChanged()
    }.orFallback(null)

    suspend fun drone(id: Int): Drone? = droneDao.byId(id)?.toDomain()

    suspend fun baseCities(): List<String> = droneDao.baseCities()

    private fun summaryFlow(): Flow<FleetSummary> =
        combine(droneDao.observeStats(), playerDao.observeCredits()) { stats, credits ->
            FleetSummary(
                total = stats.total,
                ready = stats.ready,
                onMission = stats.onMission,
                needAttention = stats.needAttention,
                credits = credits ?: START_CREDITS,
            )
        }.distinctUntilChanged().orFallback(FleetSummary(0, 0, 0, 0, START_CREDITS))

    private fun <T> whenReady(source: () -> Flow<T>): Flow<T> = flow {
        awaitInitialized()
        emitAll(source())
    }

    private fun <T> Flow<T>.orFallback(fallback: T): Flow<T> = catch { e ->
        Log.e(TAG, "Ошибка чтения базы данных", e)
        _initError.value = e.message ?: "Ошибка чтения базы данных"
        emit(fallback)
    }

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

    private suspend fun write(action: suspend () -> ActionOutcome): ActionOutcome {
        return writeMutex.withLock {
            try {
                db.withWriteTransaction<ActionOutcome> { action() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Ошибка записи в базу данных", e)
                ActionOutcome.Failed
            }
        }
    }

    private suspend fun tickMissions() {
        val events = writeMutex.withLock {
            missionManager.tickMissions { weatherRepo.stormyCities() }?.events
        }
        if (!events.isNullOrEmpty()) _missionEvents.emit(events)
    }

    suspend fun addDrone(customName: String? = null): ActionOutcome = write {
        val input = customName?.trim()?.ifEmpty { null }
        val name = input ?: "Дрон X-%02d".format(droneDao.maxId() + 1)
        droneDao.insert(Drone(id = 0, name = name).toEntity())
        ActionOutcome.Done("Дрон «$name» добавлен")
    }

    suspend fun addDrones(count: Int): ActionOutcome = write {
        val currentMax = droneDao.maxId()
        droneDao.insertAll(createDroneBatch(count, startNumber = currentMax + 1).map { it.toEntity() })
        ActionOutcome.Done("Добавлено дронов: $count")
    }

    suspend fun deleteDrone(id: Int): DeleteResult {
        var target: Drone? = null
        val outcome = write {
            target = droneDao.byId(id)?.toDomain()
            val found = target
            if (found == null) {
                ActionOutcome.Rejected("Дрон уже удалён")
            } else {
                droneDao.delete(id)
                ActionOutcome.Done("Дрон «${found.name}» списан")
            }
        }
        return DeleteResult(outcome, if (outcome is ActionOutcome.Done) target else null)
    }

    suspend fun restoreDrone(drone: Drone): ActionOutcome = write {
        val existingNames = droneDao.all().map { it.name.lowercase() }.toSet()
        val finalName = generateUniqueCopyName(drone.name, existingNames)
        droneDao.insert(
            drone.copy(
                id = 0,
                name = finalName,
                activeMissionDuration = 0,
                activeMissionRemaining = 0,
                missionIsStormy = false,
            ).toEntity(),
        )
        ActionOutcome.Done("Дрон «$finalName» возвращён")
    }

    private fun generateUniqueCopyName(baseName: String, existingNames: Set<String>): String {
        if (baseName.lowercase() !in existingNames) return baseName
        var index = 2
        var candidate = "$baseName (копия)"
        while (candidate.lowercase() in existingNames) {
            candidate = "$baseName (копия $index)"
            index++
        }
        return candidate
    }

    suspend fun toggleFavorite(id: Int): ActionOutcome = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write ActionOutcome.Rejected(NOT_FOUND)
        val updated = current.copy(isFavorite = !current.isFavorite)
        droneDao.save(updated.toEntity())
        ActionOutcome.Done(
            if (updated.isFavorite) "«${updated.name}» добавлен в избранное" else "«${updated.name}» убран из избранного",
        )
    }

    suspend fun setDroneBase(id: Int, cityName: String): ActionOutcome = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write ActionOutcome.Rejected(NOT_FOUND)
        if (current.status == Drone.Status.ON_MISSION) {
            return@write ActionOutcome.Rejected("Нельзя менять базу во время миссии")
        }
        val newBase = baseFor(cityName)
        if (newBase.city == current.baseCity) {
            return@write ActionOutcome.Rejected("Дрон уже на базе «${newBase.city}»")
        }
        droneDao.save(current.copy(baseCity = newBase.city).toEntity())
        ActionOutcome.Done("База изменена: ${newBase.city}")
    }

    suspend fun renameDrone(id: Int, newName: String): ActionOutcome {
        val name = newName.trim()
        if (name.isEmpty()) return ActionOutcome.Rejected("Имя не может быть пустым")
        return write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write ActionOutcome.Rejected(NOT_FOUND)
            droneDao.save(current.copy(name = name).toEntity())
            ActionOutcome.Done("Дрон переименован: «$name»")
        }
    }

    suspend fun collectData(id: Int, isWindy: Boolean = false): ActionOutcome =
        write { actionManager.collectData(id, isWindy) }

    suspend fun transmitData(id: Int): ActionOutcome = write { actionManager.transmitData(id) }

    suspend fun hibernate(id: Int): ActionOutcome = write { actionManager.hibernate(id) }

    suspend fun resetDrone(id: Int): ActionOutcome = write { actionManager.resetDrone(id) }

    suspend fun hibernateAll(): ActionOutcome = write { actionManager.hibernateAll() }

    suspend fun transmitAll(): ActionOutcome = write { actionManager.transmitAll() }

    suspend fun startMission(id: Int, durationSeconds: Int): ActionOutcome {
        val city = droneDao.byId(id)?.baseCity
        val isStorm = city?.let { weatherRepo.isStormNow(it) } ?: false
        return write { actionManager.startMission(id, durationSeconds, isStorm) }
    }

    suspend fun upgradeBattery(id: Int): ActionOutcome = write { actionManager.upgradeBattery(id) }

    suspend fun upgradeCargo(id: Int): ActionOutcome = write { actionManager.upgradeCargo(id) }

    suspend fun upgradeCooling(id: Int): ActionOutcome = write { actionManager.upgradeCooling(id) }
}
