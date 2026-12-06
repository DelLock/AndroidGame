package com.example.androidgame.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.DroneListQuery
import com.example.androidgame.domain.model.NORMAL_COLLECT_COST
import com.example.androidgame.domain.model.WINDY_COLLECT_COST
import com.example.androidgame.domain.model.baseFor
import com.example.androidgame.domain.model.startDrones
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

fun interface MissionEventListener {
    fun onMissionEvent(droneName: String, reward: Int, cargoGain: Int, isStorm: Boolean)
}

fun interface DronesChangedListener {
    fun onDronesChanged()
}

@Singleton
class DroneRepository @Inject constructor(
    private val db: DroneDatabase,
    private val weatherRepo: WeatherRepository,
    private val legacyImporter: LegacyPrefsImporter,
    private val missionManager: MissionManager,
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

    var isInitialized by mutableStateOf(false)
        private set

    var writeError: String? by mutableStateOf(null)
        private set

    private val deletedStack = mutableStateListOf<Drone>()
    val lastDeletedDrone: Drone? get() = deletedStack.lastOrNull()

    var undoTimerSeconds: Int by mutableIntStateOf(0)
        private set

    private var undoJob: Job? = null

    var missionEventListener: MissionEventListener? = null
    var dronesChangedListener: DronesChangedListener? = null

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
            } finally {
                isInitialized = true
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
                dronesChangedListener?.onDronesChanged()
                true
            } else {
                false
            }
        }
    }

    private suspend fun modify(id: Int, change: (Drone) -> Drone?) {
        write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write
            val updated = change(current) ?: return@write
            droneDao.save(updated.toEntity())
        }
    }

    private suspend fun tickMissions() {
        writeMutex.withLock {
            val result = missionManager.tickMissions() ?: return
            val updatedMap = result.updatedDrones.associateBy { it.id }
            drones = drones.map { existing -> updatedMap[existing.id] ?: existing }
            val currentCredits = playerDao.credits()
            if (currentCredits != null) {
                credits = currentCredits
            }

            for ((name, gains, isStorm) in result.events) {
                missionEventListener?.onMissionEvent(name, gains.first, gains.second, isStorm)
            }
            if (result.events.isNotEmpty()) {
                dronesChangedListener?.onDronesChanged()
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

    suspend fun deleteDrone(id: Int) {
        val target = droneDao.byId(id)?.toDomain()
        val deleted = write {
            droneDao.delete(id)
        }
        if (deleted && target != null) {
            deletedStack.add(target)
            startUndoTimer()
        }
    }

    fun deleteDroneAsync(id: Int) {
        scope.launch {
            deleteDrone(id)
        }
    }

    fun restoreDeletedDrone() {
        val target = if (deletedStack.isNotEmpty()) deletedStack.removeAt(deletedStack.lastIndex) else return
        scope.launch {
            val restored = restoreDrone(target)
            if (!restored) {
                deletedStack.add(target)
            }
            if (deletedStack.isEmpty()) {
                undoTimerSeconds = 0
                undoJob?.cancel()
            }
        }
    }

    private fun startUndoTimer() {
        undoJob?.cancel()
        undoTimerSeconds = 10
        undoJob = scope.launch {
            while (undoTimerSeconds > 0) {
                delay(1.seconds)
                undoTimerSeconds--
            }
            deletedStack.clear()
        }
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
        write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write
            if (!current.canCollectData) return@write
            val cost = if (isWindy) WINDY_COLLECT_COST else NORMAL_COLLECT_COST
            val updated = current.copy(
                battery = (current.battery - cost).coerceAtLeast(0),
                cargo = (current.cargo + 15).coerceAtMost(current.maxCargo),
                temperature = (current.temperature + current.heatRate).coerceAtMost(100),
            )
            droneDao.save(updated.toEntity())
        }
    }

    suspend fun transmitData(id: Int) {
        write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write
            if (!current.canTransmitData) return@write
            val reward = current.cargo / 2
            if (reward <= 0) return@write
            val updated = current.copy(
                cargo = 0,
                temperature = (current.temperature - 15).coerceAtLeast(20),
            )
            droneDao.save(updated.toEntity())
            playerDao.addCredits(reward)
        }
    }

    suspend fun hibernate(id: Int) {
        write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write
            if (!current.canHibernate) return@write
            droneDao.save(current.copy(battery = current.maxBattery, temperature = 20).toEntity())
        }
    }

    suspend fun resetDrone(id: Int) {
        write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write
            val reset = Drone(
                id = current.id,
                name = current.name,
                baseCity = current.baseCity,
                isFavorite = current.isFavorite,
            )
            droneDao.save(reset.toEntity())
        }
    }

    suspend fun hibernateAll() {
        write {
            val all = droneDao.all().map { it.toDomain() }
            val updated = all.filter { it.canHibernate }.map { it.copy(battery = it.maxBattery, temperature = 20) }
            if (updated.isNotEmpty()) {
                droneDao.saveAll(updated.map { it.toEntity() })
            }
        }
    }

    suspend fun transmitAll() {
        write {
            val all = droneDao.all().map { it.toDomain() }
            var totalReward = 0
            val updated = mutableListOf<Drone>()
            for (drone in all) {
                if (drone.canTransmitData) {
                    val reward = drone.cargo / 2
                    if (reward > 0) {
                        totalReward += reward
                        updated.add(drone.copy(cargo = 0, temperature = (drone.temperature - 15).coerceAtLeast(20)))
                    }
                }
            }
            if (updated.isNotEmpty()) {
                droneDao.saveAll(updated.map { it.toEntity() })
            }
            if (totalReward > 0) playerDao.addCredits(totalReward)
        }
    }

    suspend fun startMission(id: Int, durationSeconds: Int) {
        write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write
            val money = playerDao.credits() ?: 0
            if (!current.canStartMission(durationSeconds, money)) return@write
            val cost = current.missionLaunchCost(durationSeconds)
            val batteryCost = DroneGameEngine.batteryCostForMission(durationSeconds)
            playerDao.addCredits(-cost)
            droneDao.save(
                current.copy(
                    battery = (current.battery - batteryCost).coerceAtLeast(0),
                    activeMissionDuration = durationSeconds,
                    activeMissionRemaining = durationSeconds,
                    missionIsStormy = weatherRepo.isStormNow(current.baseCity),
                ).toEntity(),
            )
        }
    }

    private suspend fun upgrade(id: Int, change: (Drone) -> Drone?) {
        write {
            val current = droneDao.byId(id)?.toDomain() ?: return@write
            val cost = current.upgradeCost
            val money = playerDao.credits() ?: 0
            if (money < cost) return@write
            val updated = change(current) ?: return@write
            playerDao.addCredits(-cost)
            droneDao.save(updated.toEntity())
        }
    }

    suspend fun upgradeBattery(id: Int) {
        upgrade(id) { current ->
            val newMax = current.maxBattery + current.batteryBoostAmount
            current.copy(
                maxBattery = newMax,
                battery = (current.battery + current.batteryBoostAmount).coerceAtMost(newMax),
            )
        }
    }

    suspend fun upgradeCargo(id: Int) {
        upgrade(id) { current ->
            val newMax = current.maxCargo + current.cargoBoostAmount
            current.copy(
                maxCargo = newMax,
                cargo = current.cargo.coerceAtMost(newMax),
            )
        }
    }

    suspend fun upgradeCooling(id: Int) {
        upgrade(id) { current ->
            if (current.heatRate <= 5) {
                null
            } else {
                current.copy(heatRate = (current.heatRate - current.coolingBoostAmount).coerceAtLeast(5))
            }
        }
    }
}
