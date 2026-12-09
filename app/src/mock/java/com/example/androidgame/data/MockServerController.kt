package com.example.androidgame.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import javax.inject.Inject
import javax.inject.Singleton

enum class MockScenario(val title: String) {
    NORMAL("Обычный ответ"),
    SLOW("Медленный ответ (6 с)"),
    SERVER_ERROR("Ошибка сервера 503"),
    NO_NETWORK("Нет сети"),
    BAD_RESPONSE("Битый ответ (нет поля)"),
    STORM("Шторм над всеми базами"),
}

@Singleton
class MockServerController @Inject constructor() {
    var scenario by mutableStateOf(MockScenario.NORMAL)
}
