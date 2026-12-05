package com.example.androidgame.data

import androidx.room3.withWriteTransaction
import com.example.androidgame.data.local.DroneDatabase
import com.example.androidgame.data.local.toDomain
import com.example.androidgame.data.local.toEntity
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.baseFor
import javax.inject.Inject
import javax.inject.Singleton

class MissionEventResult(
    val updatedDrones: List<Drone>,
    val addedCredits: Int,
    val events: List<Triple<String, Pair<Int, Int>, Boolean>>,
)

@Singleton
class MissionManager @Inject constructor(
    private val db: DroneDatabase,
    private val weatherRepo: WeatherRepository,
) {
    private val droneDao = db.droneDao()
    private val playerDao = db.playerDao()

    suspend fun tickMissions(): MissionEventResult? {
        val activeMissionIds = droneDao.onMissionIds()
        if (activeMissionIds.isEmpty()) return null

        val stormyCities = weatherRepo.getStormyCities()
        val pendingEvents = mutableListOf<Triple<String, Pair<Int, Int>, Boolean>>()
        val updatedDrones = mutableListOf<Drone>()
        var rewards = 0

        db.withWriteTransaction {
            for (id in activeMissionIds) {
                val drone = droneDao.byId(id)?.toDomain() ?: continue
                if (drone.activeMissionRemaining <= 0) continue
                val newRemaining = drone.activeMissionRemaining - 1
                val isCityStormy = drone.missionIsStormy || baseFor(drone.baseCity).city in stormyCities
                val midpoint = drone.activeMissionDuration / 2
                val crossedMidpoint = drone.activeMissionDuration >= 30 &&
                    drone.activeMissionRemaining > midpoint &&
                    newRemaining <= midpoint

                val updatedDrone = when {
                    isCityStormy && crossedMidpoint -> {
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

        return MissionEventResult(updatedDrones, rewards, pendingEvents)
    }
}
