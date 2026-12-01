package com.example.androidgame.data.local

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase

/**
 * История версий схемы (JSON-файлы лежат в app/schemas):
 *  1 — таблицы drones, player, weather_cache;
 *  2 — в drones добавлена колонка isFavorite («избранные» дроны: фильтр и отметка в списке).
 *
 * Переход 1 → 2 выполняет автомиграция: Room сравнивает 1.json и 2.json и сам пишет
 * `ALTER TABLE drones ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0`.
 * Данные пользователя при этом сохраняются; fallbackToDestructiveMigration не используется.
 */
@Database(
    entities = [DroneEntity::class, PlayerEntity::class, WeatherCacheEntity::class],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class DroneDatabase : RoomDatabase() {
    abstract fun droneDao(): DroneDao
    abstract fun playerDao(): PlayerDao
    abstract fun weatherCacheDao(): WeatherCacheDao
}

const val DATABASE_NAME = "drone_hub.db"

fun buildDatabase(context: Context): DroneDatabase =
    Room.databaseBuilder<DroneDatabase>(context, DATABASE_NAME).build()
