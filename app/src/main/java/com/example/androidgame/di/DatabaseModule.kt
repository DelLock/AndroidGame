package com.example.androidgame.di

import android.content.Context
import com.example.androidgame.data.local.DroneDao
import com.example.androidgame.data.local.DroneDatabase
import com.example.androidgame.data.local.PlayerDao
import com.example.androidgame.data.local.WeatherCacheDao
import com.example.androidgame.data.local.buildDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): DroneDatabase = buildDatabase(context)

    @Provides
    fun droneDao(db: DroneDatabase): DroneDao = db.droneDao()

    @Provides
    fun playerDao(db: DroneDatabase): PlayerDao = db.playerDao()

    @Provides
    fun weatherCacheDao(db: DroneDatabase): WeatherCacheDao = db.weatherCacheDao()
}
