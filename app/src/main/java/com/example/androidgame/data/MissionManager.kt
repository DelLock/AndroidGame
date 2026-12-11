package com.example.androidgame.data

import androidx.room3.withWriteTransaction
import com.example.androidgame.data.local.DroneDatabase
import com.example.androidgame.data.local.toDomain
import com.example.androidgame.data.local.toEntity
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.baseFor
import kotlinx.coroutines.sync.Mutex
import javax.inject.Inject
import javax.inject.Singleton

sealed interface MissionEvent {
    data class Completed(val droneName: String, val reward: Int, val cargoGain: Int) : MissionEvent
    data class Storm(val droneName: String) : MissionEvent
}

class MissionEventResult(
    val events: List<MissionEvent>,
)

@Singleton
class MissionManager @Inject constructor(
    private val db: DroneDatabase,
) {
    private val droneDao = db.droneDao()
    private val playerDao = db.playerDao()
    private val tickMutex = Mutex()

    suspend fun tickMissions(stormyCities: suspend () -> Set<String>): MissionEventResult? {
        if (!tickMutex.tryLock()) return null
        try {
            val hasActive = droneDao.onMissionIds().isNotEmpty()
            if (!hasActive) return null

            val stormy = stormyCities()

            val pendingEvents = mutableListOf<MissionEvent>()
            val updatedDrones = mutableListOf<Drone>()
            var rewards = 0

            db.withWriteTransaction {
                val activeMissionIds = droneDao.onMissionIds()
                if (activeMissionIds.isEmpty()) return@withWriteTransaction

                for (id in activeMissionIds) {
                    val drone = droneDao.byId(id)?.toDomain() ?: continue
                    if (drone.activeMissionRemaining <= 0) continue
                    val newRemaining = drone.activeMissionRemaining - 1
                    val isCityStormy = baseFor(drone.baseCity).city in stormy
                    val midpoint = drone.activeMissionDuration / 2
                    val crossedMidpoint = drone.activeMissionDuration >= 30 &&
                        drone.activeMissionRemaining > midpoint &&
                        newRemaining <= midpoint

                    val updatedDrone = when {
                        isCityStormy && crossedMidpoint -> {
                            pendingEvents.add(MissionEvent.Storm(drone.name))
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
                            val (totalMissions, calculatedRank) = DroneGameEngine.calculateRank(drone.missionsCompleted, expGain)
                            val newRankLevel = maxOf(drone.rankLevel, calculatedRank)
                            pendingEvents.add(MissionEvent.Completed(drone.name, reward, cargoGain))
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

            return MissionEventResult(pendingEvents)
        } finally {
            tickMutex.unlock()
        }
    }
}
