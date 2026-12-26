package eu.kanade.domain.track.interactor

import android.content.Context
import android.content.SharedPreferences
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.data.backup.models.backupTrackMapper
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.kitsu.KitsuDateHelper
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.ui.manga.track.TrackDateSelection
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.data.track.TrackDates
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class ReadingDatesTest {
    @Test
    fun `offline progress can start at the last chapter and keep both reading dates`() {
        val service = MyAnimeList(1)
        val track = Track.create(1).apply { total_chapters = 8 }
        track.applyReadingDates(service, 8.0, 1000, 2000)
        track.started_reading_date shouldBe 1000L
        track.finished_reading_date shouldBe 2000L
        track.applyReadingDates(service, 1.0, 3000, 3000)
        track.started_reading_date shouldBe 1000L
    }

    @Test
    fun `progress does not recreate a removed start date`() {
        val track = Track.create(1).apply { last_chapter_read = 2.0 }
        track.applyReadingDates(MyAnimeList(1), 3.0, 3000, 3000)
        track.started_reading_date shouldBe 0L
    }

    @Test
    fun `a tracker day survives travel and backup while Kitsu keeps the instant`() {
        val east = ZoneId.of("Pacific/Auckland")
        val west = ZoneId.of("America/Los_Angeles")
        val day = LocalDate.of(2026, 12, 25)
        val start = day.atStartOfDay(east).toInstant().toEpochMilli()
        val restored = day.atStartOfDay(west).toInstant().toEpochMilli()
        for (id in listOf(1L, 2L, 3L)) {
            val stored = TrackDates.store(id, start, east)
            val expected = if (id == 3L) start else restored
            TrackDates.load(id, stored, west) shouldBe expected
            val backup = backupTrackMapper(1, 1, id, 2, null, "Book", 1.0, 2, 1, 0.0, "", stored, 0, false)
            TrackDates.restore(backup.startDate, backup.startedReadingDate, west) shouldBe expected
            backup.getTrackImpl().finishDate shouldBe 0L
            backup.copy(startDate = null).getTrackImpl().startDate shouldBe backup.startedReadingDate
        }
        KitsuDateHelper.convert(start) shouldBe Instant.ofEpochMilli(start).toString()
        KitsuDateHelper.parse("2026-12-25T00:00:00+13:00") shouldBe start
    }

    @Test
    fun `calendar uses the local day and timed selections respect the starting minute`() {
        val now = Instant.parse("2026-12-31T12:00:00Z").toEpochMilli()
        val midnight = Instant.parse("2027-01-01T00:00:00Z").toEpochMilli()
        val east = TrackDateSelection(now - 30000, 0L, false, now, ZoneId.of("Pacific/Auckland"))
        east.isSelectableYear(2027) shouldBe true
        east.isSelectableDate(midnight) shouldBe true
        east.select(east.day(midnight), LocalTime.of(0, 59)) shouldBe now - 30000
        east.select(east.day(midnight), LocalTime.of(1, 1)) shouldBe null
        val west = TrackDateSelection(0L, 0L, true, now, ZoneId.of("America/Los_Angeles"))
        west.isSelectableDate(midnight) shouldBe false
    }

    @Test
    fun `queue keeps the first and last read dates across retries and reads old entries`() {
        val values = mutableMapOf<String, Any>("7" to 1f)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putLong(any(), any()) } answers {
            values[firstArg()] = secondArg<Long>()
            editor
        }
        every { editor.putFloat(any(), any()) } answers {
            values[firstArg()] = secondArg<Float>()
            editor
        }
        every { editor.remove(any()) } answers {
            values.remove(firstArg<String>())
            editor
        }
        val prefs = mockk<SharedPreferences>()
        every { prefs.edit() } returns editor
        every { prefs.all } returns values
        every { prefs.contains(any()) } answers { firstArg<String>() in values }
        every { prefs.getFloat(any(), any()) } answers { values[firstArg<String>()] as? Float ?: 0f }
        every { prefs.getLong(any(), any()) } answers { values[firstArg<String>()] as? Long ?: 0L }
        val queue = DelayedTrackingStore(mockk<Context> { every { getSharedPreferences(any(), any()) } returns prefs })
        queue.getItems().single().lastReadDate shouldBe 0L
        queue.add(8L, 2.0, 1000L)
        queue.add(8L, 5.0, 2000L)
        queue.add(8L, 5.0, 3000L)
        queue.add(8L, 3.0, 4000L)
        queue.getItems().first { it.trackId == 8L } shouldBe DelayedTrackingStore.DelayedTrackingItem(8L, 5f, 1000L, 2000L)
        queue.remove(8L)
        values.keys shouldBe setOf("7")
    }
}
