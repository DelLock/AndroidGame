package com.example.androidgame.data

import com.example.androidgame.data.local.DroneDatabase
import com.example.androidgame.data.local.toDomain
import com.example.androidgame.data.local.toEntity
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.NORMAL_COLLECT_COST
import com.example.androidgame.domain.model.WINDY_COLLECT_COST
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DroneActionManager @Inject constructor(
    private val db: DroneDatabase,
) {
    private val droneDao = db.droneDao()
    private val playerDao = db.playerDao()

    suspend fun collectData(id: Int, isWindy: Boolean = false) {
        val current = droneDao.byId(id)?.toDomain() ?: return
        if (!current.canCollectData) return
        val cost = if (isWindy) WINDY_COLLECT_COST else NORMAL_COLLECT_COST
        val updated = current.copy(
            battery = (current.battery - cost).coerceAtLeast(0),
            cargo = (current.cargo + 15).coerceAtMost(current.maxCargo),
            temperature = (current.temperature + current.heatRate).coerceAtMost(100),
        )
        droneDao.save(updated.toEntity())
    }

    suspend fun transmitData(id: Int) {
        val current = droneDao.byId(id)?.toDomain() ?: return
        if (!current.canTransmitData) return
        val reward = current.cargo / 2
        if (reward <= 0) return
        val updated = current.copy(
            cargo = 0,
            temperature = (current.temperature - 15).coerceAtLeast(20),
        )
        droneDao.save(updated.toEntity())
        playerDao.addCredits(reward)
    }

    suspend fun hibernate(id: Int) {
        val current = droneDao.byId(id)?.toDomain() ?: return
        if (!current.canHibernate) return
        droneDao.save(current.copy(battery = current.maxBattery, temperature = 20).toEntity())
    }

    suspend fun resetDrone(id: Int) {
        val current = droneDao.byId(id)?.toDomain() ?: return
        if (current.status == Drone.Status.ON_MISSION) return
        val reset = Drone(
            id = current.id,
            name = current.name,
            baseCity = current.baseCity,
            isFavorite = current.isFavorite,
        )
        droneDao.save(reset.toEntity())
    }

    suspend fun hibernateAll() {
        val all = droneDao.all().map { it.toDomain() }
        val updated = all.filter { it.canHibernate }.map { it.copy(battery = it.maxBattery, temperature = 20) }
        if (updated.isNotEmpty()) {
            droneDao.saveAll(updated.map { it.toEntity() })
        }
    }

    suspend fun transmitAll() {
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

    suspend fun startMission(id: Int, durationSeconds: Int, isStorm: Boolean) {
        val current = droneDao.byId(id)?.toDomain() ?: return
        val money = playerDao.credits() ?: 0
        if (!current.canStartMission(durationSeconds, money)) return
        val cost = current.missionLaunchCost(durationSeconds)
        val batteryCost = DroneGameEngine.batteryCostForMission(durationSeconds)
        playerDao.addCredits(-cost)
        droneDao.save(
            current.copy(
                battery = (current.battery - batteryCost).coerceAtLeast(0),
                activeMissionDuration = durationSeconds,
                activeMissionRemaining = durationSeconds,
                missionIsStormy = isStorm,
            ).toEntity(),
        )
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

    private suspend fun upgrade(id: Int, change: (Drone) -> Drone?) {
        val current = droneDao.byId(id)?.toDomain() ?: return
        if (current.status == Drone.Status.ON_MISSION) return
        val cost = current.upgradeCost
        val money = playerDao.credits() ?: 0
        if (money < cost) return
        val updated = change(current) ?: return
        playerDao.addCredits(-cost)
        droneDao.save(updated.toEntity())
    }
}
