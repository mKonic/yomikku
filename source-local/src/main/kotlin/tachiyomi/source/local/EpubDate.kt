package tachiyomi.source.local

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

private val compactOffset = Regex("([+-][0-9]{2})([0-9]{2})$")

fun epubDateMillis(text: String, zone: ZoneId = ZoneId.systemDefault()): Long? = try {
    val date = text.trim()
    if (date.length == 10) {
        LocalDate.parse(date).atStartOfDay(zone).toInstant().toEpochMilli()
    } else {
        OffsetDateTime.parse(date.replace(compactOffset, "$1:$2")).toInstant().toEpochMilli()
    }
} catch (_: DateTimeParseException) {
    null
}
