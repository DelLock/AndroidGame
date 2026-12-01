package com.example.androidgame.data.local

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Таблица дронов.
 *
 * - `nameLower` — имя в нижнем регистре: SQLite умеет игнорировать регистр только у латиницы,
 *   поэтому поиск по русскому названию идёт по этой колонке.
 * - `status` — вычисленное состояние (NORMAL, ON_MISSION, ...). Хранится, чтобы фильтрацию
 *   по состоянию выполняла база (WHERE status = ...), а не код в памяти. Заполняется только
 *   в `Drone.toEntity()`, поэтому всегда согласовано с остальными колонками.
 * - `isFavorite` — появилось в версии 2 схемы (автомиграция 1 → 2).
 */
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

/** Единственная строка (id = 1): кредиты игрока. Меняется вместе с дроном в одной транзакции. */
@Entity(tableName = "player")
data class PlayerEntity(
    @PrimaryKey val id: Int = 1,
    val credits: Int,
)

/** Последний успешный ответ Open-Meteo по каждому городу: даёт данные без интернета. */
@Entity(tableName = "weather_cache")
data class WeatherCacheEntity(
    @PrimaryKey val city: String,
    val temperature: Double,
    val windSpeedKmH: Double,
    val weatherCode: Int,
    val fetchedAt: Long,
)
