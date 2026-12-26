package eu.kanade.tachiyomi.data.track.kitsu

import java.time.Instant

object KitsuDateHelper {
    fun convert(dateValue: Long): String? = dateValue.takeIf { it != 0L }?.let { Instant.ofEpochMilli(it).toString() }

    fun parse(dateString: String?): Long = dateString?.let { Instant.parse(it).toEpochMilli() } ?: 0L
}
