package com.example.androidgame

import com.example.androidgame.data.api.dto.CurrentWeatherDto
import com.example.androidgame.data.api.dto.OpenMeteoResponseDto
import com.example.androidgame.domain.model.Drone
import com.example.androidgame.domain.model.DroneGameEngine
import com.example.androidgame.domain.model.Weather
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Быстрые тесты правил без Android: состояния дрона, награды, погода, разбор ответа сервера. */
class DroneRulesTest {

    @Test
    fun status_followsPriorityRules() {
        assertEquals(Drone.Status.NORMAL, Drone(id = 1, name = "A").status)
        assertEquals(Drone.Status.ON_MISSION, Drone(id = 1, name = "A", activeMissionRemaining = 5, temperature = 90).status)
        assertEquals(Drone.Status.OVERHEATED, Drone(id = 1, name = "A", temperature = 80).status)
        assertEquals(Drone.Status.DEPLETED, Drone(id = 1, name = "A", battery = 10).status)
        assertEquals(Drone.Status.FULL_CARGO, Drone(id = 1, name = "A", cargo = 100).status)
    }

    @Test
    fun transmit_requiresCargoAndBattery() {
        assertFalse(Drone(id = 1, name = "A", cargo = 0).canTransmitData)
        assertFalse(Drone(id = 1, name = "A", cargo = 50, battery = 10).canTransmitData)
        assertTrue(Drone(id = 1, name = "A", cargo = 50, battery = 50).canTransmitData)
    }

    @Test
    fun missionLaunch_needsCredits() {
        val drone = Drone(id = 1, name = "A")
        assertFalse(drone.canStartMission(durationSeconds = 60, currentCredits = 100))
        assertTrue(drone.canStartMission(durationSeconds = 60, currentCredits = 150))
    }

    @Test
    fun rank_growsEveryThreeMissions() {
        assertEquals(1, DroneGameEngine.calculateRank(0, 1).second)
        assertEquals(2, DroneGameEngine.calculateRank(2, 1).second)
        assertEquals(5, DroneGameEngine.calculateRank(100, 3).second)
    }

    @Test
    fun weather_convertsWindToMetersPerSecond() {
        val weather = Weather(temperature = 10.0, windSpeedKmH = 36.0, weatherCode = 0)
        assertEquals(10.0, weather.windSpeedMs, 0.001)
        assertTrue(weather.isWindy)
        assertTrue(Weather(10.0, 5.0, 95).isStormy)
    }

    @Test
    fun serverResponse_isParsed() {
        val json = Json { ignoreUnknownKeys = true }
        val dto = json.decodeFromString<OpenMeteoResponseDto>(
            """{"current_weather":{"temperature":12.5,"windspeed":7.2,"weathercode":3,"extra":1}}""",
        )
        assertEquals(CurrentWeatherDto(12.5, 7.2, 3), dto.currentWeather)
    }

    @Test
    fun serverResponse_withoutRequiredField_fails() {
        val json = Json { ignoreUnknownKeys = true }
        try {
            json.decodeFromString<OpenMeteoResponseDto>("""{"current_weather":{"temperature":12.5}}""")
            fail("Ожидали SerializationException")
        } catch (_: SerializationException) {
        }
    }
}
