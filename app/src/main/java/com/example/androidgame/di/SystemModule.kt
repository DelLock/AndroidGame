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

@Module
@InstallIn(SingletonComponent::class)
object SystemModule {

    @Provides
    @Singleton
    fun connectivityManager(@ApplicationContext context: Context): ConnectivityManager =
        requireNotNull(context.getSystemService(ConnectivityManager::class.java))

    @Provides
    @Singleton
    @Named("main")
    fun mainHandler(): Handler = Handler(Looper.getMainLooper())

    @Provides
    @Singleton
    @Named("legacy_prefs")
    fun legacyPrefs(@ApplicationContext context: Context): SharedPreferences =
        context.getSharedPreferences("drone_hub_storage", Context.MODE_PRIVATE)
}
