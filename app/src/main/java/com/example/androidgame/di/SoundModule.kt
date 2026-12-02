package com.example.androidgame.di

import android.media.AudioManager
import android.media.ToneGenerator
import com.example.androidgame.util.ToneSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Единственное место, где создаётся ToneGenerator. Один на приложение, как и SoundManager. */
@Module
@InstallIn(SingletonComponent::class)
object SoundModule {

    @Provides
    @Singleton
    fun toneSource(): ToneSource = ToneSource(
        try {
            ToneGenerator(AudioManager.STREAM_MUSIC, 60)
        } catch (_: RuntimeException) {
            null
        },
    )
}
