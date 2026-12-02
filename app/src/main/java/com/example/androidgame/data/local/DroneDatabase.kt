package com.example.androidgame.data.local

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase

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
