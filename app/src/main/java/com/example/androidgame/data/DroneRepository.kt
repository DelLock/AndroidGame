package com.example.androidgame.data

import android.util.Log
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

private const val TAG = "DroneRepository"

sealed interface MissionEvent {
    data class Completed(val droneName: String, val reward: Int, val cargoGain: Int) : MissionEvent
    data class Storm(val droneName: String) : MissionEvent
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

    private val _missionEvents = MutableSharedFlow<MissionEvent>(extraBufferCapacity = 16)
    val missionEvents: SharedFlow<MissionEvent> = _missionEvents.asSharedFlow()

    init {
        scope.launch {
            try {
                seedIfNeeded()
                weatherRepo.loadInitialCache()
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

    fun observeSearch(query: DroneListQuery): Flow<List<Drone>> {
        return droneDao.observeSearch(
            query = query.search.trim().lowercase(),
            status = query.status?.name.orEmpty(),
            onlyFavorites = query.onlyFavorites,
            sort = query.sort.name,
        ).map { list -> list.map { it.toDomain() } }
    }

    fun observeDrone(id: Int): Flow<Drone?> {
        return droneDao.observeById(id).map { it?.toDomain() }
    }

    fun observeCredits(): Flow<Int> {
        return playerDao.observeCredits().map { it ?: START_CREDITS }
    }

    suspend fun drone(id: Int): Drone? = droneDao.byId(id)?.toDomain()

    suspend fun credits(): Int = playerDao.credits() ?: START_CREDITS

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

    private fun write(onCommitted: () -> Unit = {}, action: suspend () -> Unit): Job = scope.launch {
        try {
            db.withWriteTransaction { action() }
            onCommitted()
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
        val events = mutableListOf<MissionEvent>()

        db.withWriteTransaction {
            var rewards = 0
            val updated = mutableListOf<Drone>()

            for (id in activeMissionIds) {
                val drone = droneDao.byId(id)?.toDomain() ?: continue
                val newRemaining = drone.activeMissionRemaining - 1
                val isCityStormy = drone.missionIsStormy || baseFor(drone.baseCity).city in stormyCities

                val updatedDrone = when {
                    isCityStormy && (drone.activeMissionDuration >= 30) &&
                        (newRemaining == (drone.activeMissionDuration / 2)) -> {
                        events += MissionEvent.Storm(drone.name)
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
                    }
                    else -> drone.copy(activeMissionRemaining = newRemaining)
                }
                updated.add(updatedDrone)
            }
            droneDao.saveAll(updated.map { it.toEntity() })
            if (rewards > 0) playerDao.addCredits(rewards)
        }

        events.forEach { event ->
            _missionEvents.emit(event)
        }
    }

    fun addDrone(customName: String? = null): Job = write {
        val nextId = droneDao.maxId() + 1
        val name = customName?.trim()?.ifEmpty { null } ?: "Дрон X-%02d".format(nextId)
        droneDao.save(Drone(id = nextId, name = name).toEntity())
    }

    fun addDrones(count: Int): Job = write {
        val startId = droneDao.maxId() + 1
        val list = List(count) { i ->
            val id = startId + i
            Drone(
                id = id,
                name = if (i % 2 == 0) "Разведчик R-%02d".format(id) else "Патрульный P-%02d".format(id),
                battery = (20..100).random(),
                rankLevel = (1..5).random(),
                temperature = if (i % 5 == 0) 85 else 25,
            )
        }
        droneDao.saveAll(list.map { it.toEntity() })
    }

    fun deleteDrone(id: Int): Job = write {
        droneDao.delete(id)
    }

    fun restoreDrone(drone: Drone): Job = write {
        // Восстанавливаем с ИСХОДНЫМ ID, а не новым
        // Иначе старый ID переиспользуется для нового дрона
        droneDao.save(drone.toEntity())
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

    fun collectData(id: Int, isWindy: Boolean = false): Job = modify(id) { current ->
        val cost = if (isWindy) WINDY_COLLECT_COST else NORMAL_COLLECT_COST
        if (current.battery < cost || current.cargo >= current.maxCargo || current.temperature >= 80) {
            null
        } else {
            current.copy(
                battery = (current.battery - cost).coerceAtLeast(0),
                cargo = (current.cargo + 15).coerceAtMost(current.maxCargo),
                temperature = (current.temperature + current.heatRate).coerceAtMost(100),
            )
        }
    }

    fun transmitData(id: Int): Job = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write
        val reward = current.cargo / 2
        if (reward <= 0) return@write
        droneDao.save(current.copy(cargo = 0, battery = (current.battery + 10).coerceAtMost(current.maxBattery), temperature = (current.temperature - 15).coerceAtLeast(20)).toEntity())
        playerDao.addCredits(reward)
    }

    fun hibernate(id: Int): Job = modify(id) { current ->
        current.copy(battery = current.maxBattery, temperature = 20)
    }

    fun resetDrone(id: Int): Job = modify(id) { current ->
        current.copy(battery = current.maxBattery, cargo = 0, temperature = 20)
    }

    fun hibernateAll(): Job = write {
        val all = droneDao.all().map { it.toDomain() }
        val updated = all.map { it.copy(battery = it.maxBattery, temperature = 20) }
        droneDao.saveAll(updated.map { it.toEntity() })
    }

    fun transmitAll(): Job = write {
        val all = droneDao.all().map { it.toDomain() }
        var totalReward = 0
        val updated = all.map { drone ->
            val reward = drone.cargo / 2
            if (reward > 0) {
                totalReward += reward
                drone.copy(cargo = 0, battery = (drone.battery + 10).coerceAtMost(drone.maxBattery), temperature = (drone.temperature - 15).coerceAtLeast(20))
            } else {
                drone
            }
        }
        droneDao.saveAll(updated.map { it.toEntity() })
        if (totalReward > 0) playerDao.addCredits(totalReward)
    }

    fun startMission(id: Int, durationSeconds: Int): Job = write {
        val current = droneDao.byId(id)?.toDomain() ?: return@write
        val cost = current.missionLaunchCost(durationSeconds)
        val money = playerDao.credits() ?: 0
        if (money < cost || current.status != Drone.Status.NORMAL) return@write
        playerDao.addCredits(-cost)
        droneDao.save(
            current.copy(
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
