package com.example.androidgame.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private const val MINUTE_MS = 60_000L
private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

fun formatLastSync(lastSyncAt: Long?, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (lastSyncAt == null) return "ещё не получены"
    val diff = now - lastSyncAt
    if (diff < MINUTE_MS) return "только что"
    val minutes = diff / MINUTE_MS
    if (minutes < 60) return "$minutes мин назад"
    val then = Instant.ofEpochMilli(lastSyncAt).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(then, today)
    return when {
        days <= 0L -> "${minutes / 60} ч назад"
        days == 1L -> "вчера"
        days < 7L -> "$days дн. назад"
        else -> then.format(DATE_FORMAT)
    }
}
