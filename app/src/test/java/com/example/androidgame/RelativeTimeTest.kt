package com.example.androidgame

import com.example.androidgame.util.formatLastSync
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RelativeTimeTest {
    private val zone = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 12, 8, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val minute = 60_000L

    @Test
    fun never() = assertEquals("ещё не получены", formatLastSync(null, now, zone))

    @Test
    fun justNow_andClockSkew() {
        assertEquals("только что", formatLastSync(now - 30_000, now, zone))
        assertEquals("только что", formatLastSync(now + 5 * minute, now, zone))
    }

    @Test
    fun minutes() = assertEquals("3 мин назад", formatLastSync(now - 3 * minute, now, zone))

    @Test
    fun hoursToday() = assertEquals("2 ч назад", formatLastSync(now - 120 * minute, now, zone))

    @Test
    fun yesterday() {
        val last = ZonedDateTime.of(2026, 12, 7, 20, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("вчера", formatLastSync(last, now, zone))
    }

    @Test
    fun daysAndDate() {
        val three = ZonedDateTime.of(2026, 12, 5, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("3 дн. назад", formatLastSync(three, now, zone))
        val old = ZonedDateTime.of(2026, 11, 1, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("01.11.2026", formatLastSync(old, now, zone))
    }
}
