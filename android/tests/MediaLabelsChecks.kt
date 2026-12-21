package org.example.swipe

import java.time.Instant
import java.util.Locale
import java.util.TimeZone

fun main() {
    val utc = TimeZone.getTimeZone("UTC")
    val moscow = TimeZone.getTimeZone("Europe/Moscow")
    val ny = TimeZone.getTimeZone("America/New_York")
    val ru = Locale.forLanguageTag("ru-RU")
    val ar = Locale.forLanguageTag("ar-EG")
    val iso = Instant.parse("2026-12-20T22:06:45.654Z")
    check(MediaLabels.date(iso.toEpochMilli(), 1L, ru, moscow) == "21.12.26 01:06")
    check(MediaLabels.date(null, iso.epochSecond, ru, utc) == "20.12.26 22:06")
    check(MediaLabels.date(0L, iso.epochSecond, ar, utc) == "20.12.26 22:06")
    check(MediaLabels.date(-1L, iso.epochSecond, ru, ny) == "20.12.26 17:06")
    check(MediaLabels.date(700L, -1L, ru, utc) == "01.01.70 00:00")
    for (s in listOf(Long.MIN_VALUE, -1L, 0L, Long.MAX_VALUE)) {
        check(MediaLabels.date(null, s, ru, utc) == "Дата неизвестна")
    }
    check(MediaLabels.date(null, Instant.parse("2026-03-08T06:59:00Z").epochSecond, ru, ny) == "08.03.26 01:59")
    check(MediaLabels.date(null, Instant.parse("2026-03-08T07:00:00Z").epochSecond, ru, ny) == "08.03.26 03:00")

    val durations = listOf(
        null to null, -1L to null, Long.MIN_VALUE to null, 0L to "0 с", 999L to "0 с", 1_000L to "1 с",
        23_456L to "23 с", 59_999L to "59 с", 60_000L to "00:01:00",
        3_599_999L to "00:59:59", 3_600_000L to "01:00:00", 4_027_000L to "01:07:07", 363_600_345L to "101:00:00"
    )
    durations.forEach { (ms, expected) -> check(MediaLabels.duration(ms) == expected) { "duration $ms" } }
    check(MediaLabels.duration(Long.MAX_VALUE)?.matches(Regex("[0-9]{2,}:[0-9]{2}:[0-9]{2}")) == true)
    println("Media labels: timestamp units, zone/day/DST changes, missing metadata, ASCII digits and duration boundaries passed")
}
