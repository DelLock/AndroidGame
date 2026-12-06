package com.example.androidgame.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.room3.withWriteTransaction
import com.example.androidgame.data.legacy.LegacyPrefsImporter
import com.example.androidgame.data.legacy.START_CREDITS
import com.example.androidgame.data.local.DroneDatabase
import com.example.androidgame.data.local.PlayerEntity
import com.example.androidgame.data.local.toDomain
import com.example.androidgame.data.local.toEntity
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneListQuery
import com.example.androidgame.domain.model.baseFor
import com.example.androidgame.domain.model.startDrones
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

private const val TAG = "DroneRepository"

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

    var drones: List<Drone> by mutableStateOf(emptyList())
        private set

    var credits: Int by mutableIntStateOf(START_CREDITS)
        private set

    var dronesVersion: Int by mutableIntStateOf(0)
        private set

    var isInitialized by mutableStateOf(false)
        private set

    var initError: String? by mutableStateOf(null)
        private set

    var writeError: String? by mutableStateOf(null)
        private set

    private var pendingMissionEvents by mutableStateOf<List<MissionEvent>>(emptyList())

    private val initDeferred = CompletableDeferred<Unit>()

    suspend fun awaitInitialized() {
        initDeferred.await()
    }

    init {
        scope.launch {
            try {
                seedIfNeeded()
                weatherRepo.loadInitialCache()
                refreshDataInternal()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Ошибка инициализации базы данных", e)
                initError = e.message ?: "Ошибка инициализации базы данных"
            } finally {
                isInitialized = true
                initDeferred.complete(Unit)
                dronesVersion++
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

    fun consumeMissionEvents(): List<MissionEvent> {
        val current = pendingMissionEvents
        if (current.isNotEmpty()) {
            pendingMissionEvents = emptyList()
        }
        return current
    }

    fun clearWriteError() {
        writeError = null
    }

    suspend fun searchDrones(query: DroneListQuery): List<Drone> {
        return droneDao.search(
            query = query.search.trim().lowercase(),
            status = query.status?.name.orEmpty(),
            onlyFavorites = query.onlyFavorites,
            sort = query.sort.name,
        ).map { it.toDomain() }
    }

    suspend fun drone(id: Int): Drone? = droneDao.byId(id)?.toDomain()

    private suspend fun refreshDataInternal() {
        drones = droneDao.all().map { it.toDomain() }
        credits = playerDao.credits() ?: START_CREDITS
        dronesVersion++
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

    private suspend fun write(action: suspend () -> Unit): Boolean {
        return writeMutex.withLock {
            writeError = null
            val snapshot = try {
                db.withWriteTransaction<Pair<List<Drone>, Int>> {
                    action()
                    droneDao.all().map { it.toDomain() } to (playerDao.credits() ?: START_CREDITS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Ошибка записи в базу данных", e)
                writeError = "Не удалось сохранить данные в базу"
                null
            }

            if (snapshot != null) {
                drones = snapshot.first
                credits = snapshot.second
                dronesVersion++
                true
            } else {
                false
            }
        }
    }

    private suspend fun modify(id: Int, change: (Drone) -> Drone?): Boolean {
        return write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write
            val updated = change(current) ?: return@write
            droneDao.save(updated.toEntity())
        }
    }

    private suspend fun tickMissions() {
        writeMutex.withLock {
            val stormyCities = weatherRepo.getStormyCities()
            val result = missionManager.tickMissions(stormyCities) ?: return
            val updatedMap = result.updatedDrones.associateBy { it.id }
            drones = drones.map { existing -> updatedMap[existing.id] ?: existing }
            val currentCredits = playerDao.credits()
            if (currentCredits != null) {
                credits = currentCredits
            }

            if (result.events.isNotEmpty()) {
                pendingMissionEvents = pendingMissionEvents + result.events
                dronesVersion++
            }
        }
    }

    suspend fun addDrone(customName: String? = null) {
        write {
            val input = customName?.trim()?.ifEmpty { null }
            val name = input ?: run {
                val nextNumber = droneDao.maxId() + 1
                "Дрон X-%02d".format(nextNumber)
            }
            droneDao.insert(Drone(id = 0, name = name).toEntity())
        }
    }

    suspend fun addDrones(count: Int) {
        write {
            val currentMax = droneDao.maxId()
            val list = List(count) { i ->
                val number = currentMax + i + 1
                val nameStr = if (i % 2 == 0) "Разведчик R-%02d".format(number) else "Патрульный P-%02d".format(number)
                Drone(
                    id = 0,
                    name = nameStr,
                    baseCity = "Москва",
                    rankLevel = (1..5).random(),
                    battery = (20..100).random(),
                    maxBattery = 100,
                    cargo = 0,
                    maxCargo = 100,
                    temperature = if (i % 5 == 0) 85 else 25,
                    heatRate = 15,
                ).toEntity()
            }
            droneDao.insertAll(list)
        }
    }

    suspend fun deleteDrone(id: Int): Drone? {
        val target = droneDao.byId(id)?.toDomain()
        val deleted = write {
            droneDao.delete(id)
        }
        return if (deleted) target else null
    }

    suspend fun restoreDrone(drone: Drone): Boolean {
        return write {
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
        }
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

    suspend fun toggleFavorite(id: Int) {
        modify(id) { current ->
            current.copy(isFavorite = !current.isFavorite)
        }
    }

    suspend fun setDroneBase(id: Int, cityName: String) {
        modify(id) { current ->
            if (current.status == Drone.Status.ON_MISSION) return@modify null
            val newBase = baseFor(cityName)
            current.copy(baseCity = newBase.city)
        }
    }

    suspend fun renameDrone(id: Int, newName: String) {
        val name = newName.trim()
        if (name.isEmpty()) return
        modify(id) { current -> current.copy(name = name) }
    }

    suspend fun collectData(id: Int, isWindy: Boolean = false) {
        write { actionManager.collectData(id, isWindy) }
    }

    suspend fun transmitData(id: Int) {
        write { actionManager.transmitData(id) }
    }

    suspend fun hibernate(id: Int) {
        write { actionManager.hibernate(id) }
    }

    suspend fun resetDrone(id: Int) {
        write { actionManager.resetDrone(id) }
    }

    suspend fun hibernateAll() {
        write { actionManager.hibernateAll() }
    }

    suspend fun transmitAll() {
        write { actionManager.transmitAll() }
    }

    suspend fun startMission(id: Int, durationSeconds: Int) {
        val drone = droneDao.byId(id)?.toDomain()
        val isStorm = drone?.let { weatherRepo.isStormNow(it.baseCity) } ?: false
        write { actionManager.startMission(id, durationSeconds, isStorm) }
    }

    suspend fun upgradeBattery(id: Int) {
        write { actionManager.upgradeBattery(id) }
    }

    suspend fun upgradeCargo(id: Int) {
        write { actionManager.upgradeCargo(id) }
    }

    suspend fun upgradeCooling(id: Int) {
        write { actionManager.upgradeCooling(id) }
    }
}
