package com.example.androidgame

import com.example.androidgame.util.retryIO
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class RetryIoTest {

    @Test
    fun retriesIoErrors_andReturnsResult() = runBlocking {
        var calls = 0
        val result = retryIO(times = 3, initialDelay = 1) {
            calls++
            if (calls < 3) throw IOException("нет сети")
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(3, calls)
    }

    @Test
    fun givesUp_afterLastAttempt() = runBlocking {
        var calls = 0
        try {
            retryIO(times = 3, initialDelay = 1) {
                calls++
                throw IOException("нет сети")
            }
            fail("Ожидали IOException")
        } catch (_: IOException) {
        }
        assertEquals(3, calls)
    }
}
