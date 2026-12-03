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
import com.example.androidgame.data.local.DroneEntity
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
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

private const val TAG = "DroneRepository"

fun interface MissionEventListener {
    fun onMissionEvent(droneName: String, reward: Int, cargoGain: Int, isStorm: Boolean)
}

@Singleton
class DroneRepository @Inject constructor(
    private val db: DroneDatabase,
    private val weatherRepo: WeatherRepository,
    private val legacyImporter: LegacyPrefsImporter,
    private val scope: CoroutineScope,
) {
    private val droneDao = db.droneDao()
    private val playerDao = db.playerDao()
    private val weatherDao = db.weatherCacheDao()

    var drones: List<Drone> by mutableStateOf(emptyList())
        private set

    var credits: Int by mutableIntStateOf(START_CREDITS)
        private set

    var missionEventListener: MissionEventListener? = null

    init {
        scope.launch {
            try {
                seedIfNeeded()
                weatherRepo.loadInitialCache()
                refreshData()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Ошибка инициализации базы данных", e)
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

    suspend fun searchDrones(query: DroneListQuery): List<Drone> {
        return droneDao.search(
            query = query.search.trim().lowercase(),
            status = query.status?.name.orEmpty(),
            onlyFavorites = query.onlyFavorites,
            sort = query.sort.name,
        ).map { it.toDomain() }
    }

    suspend fun drone(id: Int): Drone? = droneDao.byId(id)?.toDomain()

    private suspend fun refreshData() {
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

    private fun write(action: suspend () -> Unit): Job = scope.launch {
        try {
            db.withWriteTransaction { action() }
            refreshData()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Транзакция откатана, изменения не сохранены", e)
        }
    }

    private fun modify(id: Int, change: (Drone) -> Drone?): Job = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write
        val updated = change(current) ?: return@write
        droneDao.save(updated.toEntity())
    }

    private suspend fun tickMissions() {
        val activeMissionIds = droneDao.onMissionIds()
        if (activeMissionIds.isEmpty()) return

        val stormyCities = weatherRepo.getStormyCities()
        val pendingEvents = mutableListOf<Triple<String, Pair<Int, Int>, Boolean>>()
        val updatedDrones = mutableListOf<Drone>()

        db.withWriteTransaction {
            var rewards = 0

            for (id in activeMissionIds) {
                val drone = droneDao.byId(id)?.toDomain() ?: continue
                val newRemaining = drone.activeMissionRemaining - 1
                val isCityStormy = drone.missionIsStormy || baseFor(drone.baseCity).city in stormyCities

                val updatedDrone = when {
                    isCityStormy && (drone.activeMissionDuration >= 30) &&
                        (newRemaining == (drone.activeMissionDuration / 2)) -> {
                        pendingEvents.add(Triple(drone.name, Pair(0, 0), true))
                        drone.copy(
                            activeMissionDuration = 0,
                            activeMissionRemaining = 0,
                            missionIsStormy = false,
                            cargo = 0,
                            battery = 0,
                            temperature = 90,
                        )
                    }
                    newRemaining <= 0 -> {
                        val reward = DroneGameEngine.missionReward(drone.activeMissionDuration)
                        val cargoGain = DroneGameEngine.cargoGain(drone.activeMissionDuration)
                        val expGain = DroneGameEngine.expGain(drone.activeMissionDuration)
                        rewards += reward
                        val (totalMissions, newRankLevel) = DroneGameEngine.calculateRank(drone.missionsCompleted, expGain)
                        pendingEvents.add(Triple(drone.name, Pair(reward, cargoGain), false))
                        drone.copy(
                            activeMissionDuration = 0,
                            activeMissionRemaining = 0,
                            missionIsStormy = false,
                            missionsCompleted = totalMissions,
                            rankLevel = newRankLevel,
                            cargo = (drone.cargo + cargoGain).coerceAtMost(drone.maxCargo),
                            temperature = (drone.temperature + 10).coerceAtMost(100),
                        )
                    }
                    else -> drone.copy(activeMissionRemaining = newRemaining)
                }
                updatedDrones.add(updatedDrone)
            }
            droneDao.saveAll(updatedDrones.map { it.toEntity() })
            if (rewards > 0) playerDao.addCredits(rewards)
        }

        // Точечно обновляем список в памяти без полного чтения таблицы droneDao.all()
        val updatedMap = updatedDrones.associateBy { it.id }
        drones = drones.map { existing -> updatedMap[existing.id] ?: existing }
        val currentCredits = playerDao.credits()
        if (currentCredits != null) {
            credits = currentCredits
        }

        for ((name, gains, isStorm) in pendingEvents) {
            missionEventListener?.onMissionEvent(name, gains.first, gains.second, isStorm)
        }
    }

    fun addDrone(customName: String? = null): Job = write {
        val tempEntity = DroneEntity(
            id = 0,
            name = customName?.trim()?.ifEmpty { null } ?: "TEMP_NAME",
            nameLower = (customName?.trim()?.ifEmpty { null } ?: "temp_name").lowercase(),
            baseCity = "Москва",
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
            status = Drone.Status.NORMAL.name,
        )
        val newId = droneDao.insert(tempEntity).toInt()
        val finalName = customName?.trim()?.ifEmpty { null } ?: "Дрон X-%02d".format(newId)
        droneDao.save(tempEntity.copy(id = newId, name = finalName, nameLower = finalName.lowercase()))
    }

    fun addDrones(count: Int): Job = write {
        val list = List(count) { i ->
            val nameStr = if (i % 2 == 0) "Разведчик R-%02d".format(i + 1) else "Патрульный P-%02d".format(i + 1)
            DroneEntity(
                id = 0,
                name = nameStr,
                nameLower = nameStr.lowercase(),
                baseCity = "Москва",
                rankLevel = (1..5).random(),
                battery = (20..100).random(),
                maxBattery = 100,
                cargo = 0,
                maxCargo = 100,
                temperature = if (i % 5 == 0) 85 else 25,
                heatRate = 15,
                missionsCompleted = 0,
                activeMissionDuration = 0,
                activeMissionRemaining = 0,
                missionIsStormy = false,
                status = Drone.Status.NORMAL.name,
            )
        }
        droneDao.insertAll(list)
    }

    fun deleteDrone(id: Int): Job = write {
        droneDao.delete(id)
    }

    fun restoreDrone(drone: Drone): Job = write {
        // Восстановление создает сущность с id = 0, Room AUTOINCREMENT выдает ей новый уникальный ID
        droneDao.insert(drone.copy(id = 0).toEntity())
    }

    fun toggleFavorite(id: Int): Job = modify(id) { current ->
        current.copy(isFavorite = !current.isFavorite)
    }

    fun setDroneBase(id: Int, cityName: String): Job = modify(id) { current ->
        val newBase = baseFor(cityName)
        weatherRepo.prefetchWeather(newBase.city)
        current.copy(baseCity = newBase.city)
    }

    fun renameDrone(id: Int, newName: String): Job {
        val name = newName.trim()
        if (name.isEmpty()) return Job().apply { complete() }
        return modify(id) { current -> current.copy(name = name) }
    }

    fun collectData(id: Int, isWindy: Boolean = false): Job = write {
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

    fun transmitData(id: Int): Job = write {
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

    fun hibernate(id: Int): Job = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write
        if (!current.canHibernate) return@write
        droneDao.save(current.copy(battery = current.maxBattery, temperature = 20).toEntity())
    }

    fun resetDrone(id: Int): Job = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write
        val reset = Drone(
            id = current.id,
            name = current.name,
            baseCity = current.baseCity,
            isFavorite = current.isFavorite,
        )
        droneDao.save(reset.toEntity())
    }

    fun hibernateAll(): Job = write {
        val all = droneDao.all().map { it.toDomain() }
        val updated = all.filter { it.canHibernate }.map { it.copy(battery = it.maxBattery, temperature = 20) }
        if (updated.isNotEmpty()) {
            droneDao.saveAll(updated.map { it.toEntity() })
        }
    }

    fun transmitAll(): Job = write {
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

    fun startMission(id: Int, durationSeconds: Int): Job = write {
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
