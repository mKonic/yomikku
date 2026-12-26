package tachiyomi.data.track

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** MyAnimeList and AniList exchange calendar dates. Kitsu exchanges instants. Zero means unset. */
object TrackDates {
    private fun dayOnly(id: Long) = id == 1L || id == 2L

    fun store(id: Long, millis: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        if (millis == 0L || !dayOnly(id)) millis else Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay()

    fun load(id: Long, value: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        if (value == 0L || !dayOnly(id)) value else LocalDate.ofEpochDay(value).atStartOfDay(zone).toInstant().toEpochMilli()

    fun backup(id: Long, value: Long): String? = when {
        value == 0L -> null
        dayOnly(id) -> LocalDate.ofEpochDay(value).toString()
        else -> Instant.ofEpochMilli(value).toString()
    }

    fun restore(text: String?, legacyMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long = when {
        text == null -> legacyMillis
        'T' in text -> Instant.parse(text).toEpochMilli()
        else -> LocalDate.parse(text).atStartOfDay(zone).toInstant().toEpochMilli()
    }
}
