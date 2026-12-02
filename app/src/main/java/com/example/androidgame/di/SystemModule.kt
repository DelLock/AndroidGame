package com.example.androidgame.di

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton

/** Объекты Android, которые берутся у системы. Классы приложения получают их готовыми. */
@Module
@InstallIn(SingletonComponent::class)
object SystemModule {

    @Provides
    @Singleton
    fun connectivityManager(@ApplicationContext context: Context): ConnectivityManager =
        requireNotNull(context.getSystemService(ConnectivityManager::class.java))

    /** Handler главного потока: колбэки сети меняют состояние из того же потока, что и пользователь. */
    @Provides
    @Singleton
    @Named("main")
    fun mainHandler(): Handler = Handler(Looper.getMainLooper())

    /** Файл настроек прежней версии (до Room): нужен только для разового переноса данных. */
    @Provides
    @Singleton
    @Named("legacy_prefs")
    fun legacyPrefs(@ApplicationContext context: Context): SharedPreferences =
        context.getSharedPreferences("drone_hub_storage", Context.MODE_PRIVATE)
}
