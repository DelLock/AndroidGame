package com.example.androidgame.data.local

import com.example.androidgame.data.CachedWeather
import com.example.androidgame.data.api.dto.CurrentWeatherDto
import com.example.androidgame.domain.model.Drone

fun DroneEntity.toDomain() = Drone(
    id = id,
    name = name,
    baseCity = baseCity,
    rankLevel = rankLevel,
    battery = battery,
    maxBattery = maxBattery,
    cargo = cargo,
    maxCargo = maxCargo,
    temperature = temperature,
    heatRate = heatRate,
    missionsCompleted = missionsCompleted,
    activeMissionDuration = activeMissionDuration,
    activeMissionRemaining = activeMissionRemaining,
    missionIsStormy = missionIsStormy,
    isFavorite = isFavorite,
)

fun Drone.toEntity() = DroneEntity(
    id = id,
    name = name,
    nameLower = name.lowercase(),
    baseCity = baseCity,
    rankLevel = rankLevel,
    battery = battery,
    maxBattery = maxBattery,
    cargo = cargo,
    maxCargo = maxCargo,
    temperature = temperature,
    heatRate = heatRate,
    missionsCompleted = missionsCompleted,
    activeMissionDuration = activeMissionDuration,
    activeMissionRemaining = activeMissionRemaining,
    missionIsStormy = missionIsStormy,
    status = status.name,
    isFavorite = isFavorite,
)

fun WeatherCacheEntity.toCached() = CachedWeather(
    weather = CurrentWeatherDto(
        temperature = temperature,
        windSpeedKmH = windSpeedKmH,
        weatherCode = weatherCode,
    ),
    timestamp = fetchedAt,
)

fun CachedWeather.toEntity(city: String) = WeatherCacheEntity(
    city = city,
    temperature = weather.temperature,
    windSpeedKmH = weather.windSpeedKmH,
    weatherCode = weather.weatherCode,
    fetchedAt = timestamp,
)
