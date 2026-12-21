package org.example.swipe

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.util.Locale
import java.util.TimeZone

/** Formats MediaStore metadata without depending on Android provider or view classes. */
internal object MediaLabels {
    /** MediaStore DATE_TAKEN is milliseconds; DATE_ADDED is seconds. */
    fun date(
        takenAtMillis: Long?,
        addedEpochSeconds: Long,
        locale: Locale = Locale.getDefault(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val millis = takenAtMillis?.takeIf { it > 0 }
            ?: addedEpochSeconds.takeIf { it in 1L..Long.MAX_VALUE / 1000L }?.times(1000L)
            ?: return "Дата неизвестна"
        return DateTimeFormatter.ofPattern("dd.MM.uu HH:mm", locale)
            .withDecimalStyle(DecimalStyle.STANDARD)
            .withZone(timeZone.toZoneId())
            .format(Instant.ofEpochMilli(millis))
    }

    /** MediaStore video DURATION is milliseconds. Unknown values are not shown. */
    fun duration(durationMillis: Long?): String? {
        val seconds = durationMillis?.takeIf { it >= 0L }?.div(1000L) ?: return null
        if (seconds < 60L) return "$seconds с"
        val hours = (seconds / 3600L).toString().padStart(2, '0')
        val minutes = (seconds / 60L % 60L).toString().padStart(2, '0')
        val remainder = (seconds % 60L).toString().padStart(2, '0')
        return "$hours:$minutes:$remainder"
    }
}
