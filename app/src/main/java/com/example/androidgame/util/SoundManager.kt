package com.example.androidgame.util

import android.media.ToneGenerator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import javax.inject.Inject
import javax.inject.Singleton

class ToneSource(val generator: ToneGenerator?)

@Singleton
class SoundManager @Inject constructor(toneSource: ToneSource) {
    enum class Effect { CLICK, SUCCESS, WARNING, DELETE }

    var enabled by mutableStateOf(value = true)

    private val tone: ToneGenerator? = toneSource.generator

    fun play(effect: Effect) {
        if (!enabled) return
        when (effect) {
            Effect.CLICK -> tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 70)
            Effect.SUCCESS -> tone?.startTone(ToneGenerator.TONE_PROP_ACK, 200)
            Effect.WARNING -> tone?.startTone(ToneGenerator.TONE_PROP_NACK, 250)
            Effect.DELETE -> tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 150)
        }
    }
}
