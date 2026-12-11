package com.example.androidgame.data

import androidx.room3.withWriteTransaction
import com.example.androidgame.data.local.DroneDatabase
import com.example.androidgame.data.local.toDomain
import com.example.androidgame.data.local.toEntity
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.NORMAL_COLLECT_COST
import com.example.androidgame.domain.model.WINDY_COLLECT_COST
import javax.inject.Inject
import javax.inject.Singleton

private const val NOT_FOUND = "Дрон не найден"

@Singleton
class DroneActionManager @Inject constructor(
    private val db: DroneDatabase,
) {
    private val droneDao = db.droneDao()
    private val playerDao = db.playerDao()

    suspend fun collectData(id: Int, isWindy: Boolean = false): ActionOutcome = db.withWriteTransaction {
        val current = droneDao.byId(id)?.toDomain() ?: return@withWriteTransaction ActionOutcome.Rejected(NOT_FOUND)
        if (!current.canCollectData) return@withWriteTransaction ActionOutcome.Rejected(collectRefusal(current))
        val cost = if (isWindy) WINDY_COLLECT_COST else NORMAL_COLLECT_COST
        val updated = current.copy(
            battery = (current.battery - cost).coerceAtLeast(0),
            cargo = (current.cargo + 15).coerceAtMost(current.maxCargo),
            temperature = (current.temperature + current.heatRate).coerceAtMost(100),
        )
        droneDao.save(updated.toEntity())
        ActionOutcome.Done("Собрано данных: +${updated.cargo - current.cargo}%, заряд −$cost%")
    }

    private fun collectRefusal(drone: Drone): String = when {
        drone.status == Drone.Status.ON_MISSION -> "Дрон на миссии"
        drone.status == Drone.Status.OVERHEATED -> "Дрон перегрет, сбор невозможен"
        drone.status == Drone.Status.DEPLETED -> "Низкий заряд, сбор невозможен"
        else -> "Хранилище переполнено"
    }

    suspend fun transmitData(id: Int): ActionOutcome = db.withWriteTransaction {
        val current = droneDao.byId(id)?.toDomain() ?: return@withWriteTransaction ActionOutcome.Rejected(NOT_FOUND)
        if (!current.canTransmitData) return@withWriteTransaction ActionOutcome.Rejected("Передача сейчас недоступна")
        val reward = current.cargo / 2
        if (reward <= 0) return@withWriteTransaction ActionOutcome.Rejected("Мало данных для передачи")
        val updated = current.copy(
            cargo = 0,
            temperature = (current.temperature - 15).coerceAtLeast(20),
        )
        droneDao.save(updated.toEntity())
        playerDao.addCredits(reward)
        ActionOutcome.Done("Данные переданы на базу: +$reward⚡")
    }

    suspend fun hibernate(id: Int): ActionOutcome = db.withWriteTransaction {
        val current = droneDao.byId(id)?.toDomain() ?: return@withWriteTransaction ActionOutcome.Rejected(NOT_FOUND)
        if (current.status == Drone.Status.ON_MISSION) return@withWriteTransaction ActionOutcome.Rejected("Дрон на миссии")
        if (!current.canHibernate) return@withWriteTransaction ActionOutcome.Rejected("Дрон уже заряжен и остыл")
        droneDao.save(current.copy(battery = current.maxBattery, temperature = 20).toEntity())
        ActionOutcome.Done("Дрон заряжен и остыл")
    }

    suspend fun resetDrone(id: Int): ActionOutcome = db.withWriteTransaction {
        val current = droneDao.byId(id)?.toDomain() ?: return@withWriteTransaction ActionOutcome.Rejected(NOT_FOUND)
        if (current.status == Drone.Status.ON_MISSION) {
            return@withWriteTransaction ActionOutcome.Rejected("Нельзя сбросить дрона во время миссии")
        }
        val reset = Drone(
            id = current.id,
            name = current.name,
            baseCity = current.baseCity,
            isFavorite = current.isFavorite,
        )
        droneDao.save(reset.toEntity())
        ActionOutcome.Done("Дрон «${current.name}» сброшен к заводским настройкам")
    }

    suspend fun hibernateAll(): ActionOutcome = db.withWriteTransaction {
        val all = droneDao.all().map { it.toDomain() }
        val updated = all.filter { it.canHibernate }.map { it.copy(battery = it.maxBattery, temperature = 20) }
        if (updated.isEmpty()) return@withWriteTransaction ActionOutcome.Rejected("Все дроны уже заряжены")
        droneDao.saveAll(updated.map { it.toEntity() })
        ActionOutcome.Done("Заряжено дронов: ${updated.size}")
    }

    suspend fun transmitAll(): ActionOutcome = db.withWriteTransaction {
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
        if (updated.isEmpty()) return@withWriteTransaction ActionOutcome.Rejected("Нечего передавать")
        droneDao.saveAll(updated.map { it.toEntity() })
        playerDao.addCredits(totalReward)
        ActionOutcome.Done("Передано данных с дронов: ${updated.size}, награда +$totalReward⚡")
    }

    suspend fun startMission(id: Int, durationSeconds: Int, isStorm: Boolean): ActionOutcome = db.withWriteTransaction {
        val current = droneDao.byId(id)?.toDomain() ?: return@withWriteTransaction ActionOutcome.Rejected(NOT_FOUND)
        val money = playerDao.credits() ?: 0
        val cost = current.missionLaunchCost(durationSeconds)
        val batteryCost = DroneGameEngine.batteryCostForMission(durationSeconds)
        if (!current.canStartMission(durationSeconds, money)) {
            return@withWriteTransaction ActionOutcome.Rejected(
                when {
                    current.status == Drone.Status.ON_MISSION -> "Дрон уже на миссии"
                    current.status == Drone.Status.OVERHEATED -> "Дрон перегрет, вылет невозможен"
                    current.battery < batteryCost -> "Не хватает заряда для вылета"
                    else -> "Не хватает кредитов: нужно $cost⚡"
                },
            )
        }
        playerDao.addCredits(-cost)
        droneDao.save(
            current.copy(
                battery = (current.battery - batteryCost).coerceAtLeast(0),
                activeMissionDuration = durationSeconds,
                activeMissionRemaining = durationSeconds,
                missionIsStormy = isStorm,
            ).toEntity(),
        )
        ActionOutcome.Done("Вылет начался: $durationSeconds с, −$cost⚡")
    }

    suspend fun upgradeBattery(id: Int): ActionOutcome = upgrade(id) { current ->
        val newMax = current.maxBattery + current.batteryBoostAmount
        current.copy(
            maxBattery = newMax,
            battery = (current.battery + current.batteryBoostAmount).coerceAtMost(newMax),
        ) to "Батарея улучшена: ёмкость ${newMax}%"
    }

    suspend fun upgradeCargo(id: Int): ActionOutcome = upgrade(id) { current ->
        val newMax = current.maxCargo + current.cargoBoostAmount
        current.copy(
            maxCargo = newMax,
            cargo = current.cargo.coerceAtMost(newMax),
        ) to "Хранилище улучшено: объём ${newMax}%"
    }

    suspend fun upgradeCooling(id: Int): ActionOutcome = upgrade(id) { current ->
        if (current.heatRate <= 5) {
            null
        } else {
            val newRate = (current.heatRate - current.coolingBoostAmount).coerceAtLeast(5)
            current.copy(heatRate = newRate) to "Охлаждение улучшено: нагрев $newRate за сбор"
        }
    }

    private suspend fun upgrade(id: Int, change: (Drone) -> Pair<Drone, String>?): ActionOutcome = db.withWriteTransaction {
        val current = droneDao.byId(id)?.toDomain() ?: return@withWriteTransaction ActionOutcome.Rejected(NOT_FOUND)
        if (current.status == Drone.Status.ON_MISSION) {
            return@withWriteTransaction ActionOutcome.Rejected("Нельзя улучшать дрона во время миссии")
        }
        val cost = current.upgradeCost
        val money = playerDao.credits() ?: 0
        if (money < cost) return@withWriteTransaction ActionOutcome.Rejected("Не хватает кредитов: нужно $cost⚡")
        val (updated, text) = change(current) ?: return@withWriteTransaction ActionOutcome.Rejected("Это улучшение уже на максимуме")
        playerDao.addCredits(-cost)
        droneDao.save(updated.toEntity())
        ActionOutcome.Done("$text, −$cost⚡")
    }
}
