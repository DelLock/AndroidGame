package com.example.androidgame.data

import com.example.androidgame.domain.model.Drone

sealed interface ActionOutcome {
    val message: String

    data class Done(override val message: String) : ActionOutcome

    data class Rejected(override val message: String) : ActionOutcome

    data object Failed : ActionOutcome {
        override val message: String = "Не удалось сохранить данные в базу"
    }
}

class DeleteResult(val outcome: ActionOutcome, val drone: Drone?)
