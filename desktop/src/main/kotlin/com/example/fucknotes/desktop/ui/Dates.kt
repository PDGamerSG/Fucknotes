package com.example.fucknotes.desktop.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

/** As short as it can be and still say when: a time today, a weekday this week, a date before that. */
internal fun shortDate(epoch: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
    if (epoch <= 0) return ""
    val at = Instant.ofEpochMilli(epoch).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day: LocalDate = at.toLocalDate()
    return when (val ago = ChronoUnit.DAYS.between(day, today)) {
        0L -> at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
        1L -> "Yesterday"
        in 2L..6L -> at.format(DateTimeFormatter.ofPattern("EEEE"))
        else -> at.format(DateTimeFormatter.ofPattern(if (ago in 0..300 || day.year == today.year) "d MMM" else "d MMM yyyy"))
    }
}

internal fun longDate(epoch: Long, zone: ZoneId = ZoneId.systemDefault()): String = if (epoch <= 0) "" else
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(zone).format(Instant.ofEpochMilli(epoch))

internal fun since(epoch: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = (now - epoch) / 60_000
    fun count(value: Long, unit: String) = "$value $unit${if (value == 1L) "" else "s"} ago"
    return when {
        epoch <= 0 -> "never"
        minutes < 1 -> "just now"
        minutes < 60 -> count(minutes, "minute")
        minutes < 60 * 24 -> count(minutes / 60, "hour")
        else -> count(minutes / (60 * 24), "day")
    }
}
