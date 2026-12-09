package com.example.androidgame

import com.example.androidgame.util.debounceExceptFirst
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class FlowExtTest {

    @Test
    fun firstPassesImmediately_burstCollapsesToLast() = runBlocking {
        val result = flow {
            emit("")
            delay(50)
            emit("д")
            emit("др")
            emit("дро")
            delay(600)
        }.debounceExceptFirst(200).toList()
        assertEquals(listOf("", "дро"), result)
    }

    @Test
    fun slowTyping_passesEveryValue() = runBlocking {
        val result = flow {
            emit("a")
            delay(300)
            emit("ab")
            delay(300)
        }.debounceExceptFirst(100).toList()
        assertEquals(listOf("a", "ab"), result)
    }
}
