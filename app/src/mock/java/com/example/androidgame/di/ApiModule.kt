package com.example.androidgame.di

import com.example.androidgame.data.MockOpenMeteoApi
import com.example.androidgame.data.api.OpenMeteoApi
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Тестовый режим (вариант сборки mock): вместо сервера отвечает MockOpenMeteoApi. */
@Module
@InstallIn(SingletonComponent::class)
abstract class ApiModule {

    @Binds
    abstract fun openMeteoApi(impl: MockOpenMeteoApi): OpenMeteoApi
}
