package eu.kanade.tachiyomi.ui.manga.track

import androidx.compose.material3.SelectableDates
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** The Material calendar encodes the chosen day at midnight UTC, not midnight in the user's zone. */
internal class TrackDateSelection(
    startDate: Long,
    finishDate: Long,
    start: Boolean,
    now: Long = System.currentTimeMillis(),
    private val zone: ZoneId = ZoneId.systemDefault(),
) : SelectableDates {
    private val earliest = if (start) 0L else startDate.coerceIn(0L, now)
    private val latest = if (start && finishDate > 0) minOf(now, finishDate) else now
    private val firstDay = Instant.ofEpochMilli(earliest).atZone(zone).toLocalDate()
    private val lastDay = Instant.ofEpochMilli(latest).atZone(zone).toLocalDate()
    private val initial = (if (start) startDate else finishDate).takeIf { it > 0 } ?: now
    private val initialLocal = Instant.ofEpochMilli(initial.coerceIn(earliest, latest)).atZone(zone)
    val initialDay = initialLocal.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val initialTime: LocalTime = initialLocal.toLocalTime()

    fun day(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

    override fun isSelectableDate(utcTimeMillis: Long) = day(utcTimeMillis) in firstDay..lastDay

    override fun isSelectableYear(year: Int) = year in firstDay.year..lastDay.year

    fun select(date: LocalDate, time: LocalTime?): Long? {
        if (date !in firstDay..lastDay) return null
        if (time == null) return date.atStartOfDay(zone).toInstant().toEpochMilli()
        val local = date.atTime(time)
        val zoned = local.atZone(zone)
        if (zoned.toLocalDateTime() != local) return null // Skipped by a daylight saving change.
        val millis = zoned.toInstant().toEpochMilli()
        // The picker has minute precision; allow the minute in which reading started.
        return millis.coerceAtLeast(earliest).takeIf { millis <= latest && millis + 60_000 > earliest }
    }
}
