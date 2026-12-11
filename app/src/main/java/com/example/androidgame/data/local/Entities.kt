package com.example.androidgame.data.local

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "drones")
data class DroneEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val nameLower: String,
    val baseCity: String,
    val rankLevel: Int,
    val battery: Int,
    val maxBattery: Int,
    val cargo: Int,
    val maxCargo: Int,
    val temperature: Int,
    val heatRate: Int,
    val missionsCompleted: Int,
    val activeMissionDuration: Int,
    val activeMissionRemaining: Int,
    val missionIsStormy: Boolean,
    val status: String,
    @ColumnInfo(defaultValue = "0") val isFavorite: Boolean = false,
)

@Entity(tableName = "player")
data class PlayerEntity(
    @PrimaryKey val id: Int = 1,
    val credits: Int,
)

@Entity(tableName = "weather_cache")
data class WeatherCacheEntity(
    @PrimaryKey val city: String,
    val temperature: Double,
    val windSpeedKmH: Double,
    val weatherCode: Int,
    val fetchedAt: Long,
)
