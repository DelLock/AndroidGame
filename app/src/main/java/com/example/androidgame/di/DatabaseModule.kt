package com.example.androidgame.di

import android.content.Context
import com.example.androidgame.data.local.DroneDatabase
import com.example.androidgame.data.local.buildDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Одна база на файл `drone_hub.db`: @Singleton. DAO Hilt берёт у базы по требованию. */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): DroneDatabase = buildDatabase(context)
}
