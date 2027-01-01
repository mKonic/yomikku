package eu.kanade.domain.track.interactor

import android.content.Context
import android.content.SharedPreferences
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.data.track.BaseTracker
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import java.io.IOException
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/** A request for a tracked entry must not bring it back, or reach another one, when it was removed or replaced meanwhile. */
class TrackWriteBackTest {

    private val stored = mutableListOf(track(OLD))

    // Like the database: one row per manga and tracker, which a replacing entry takes over
    private val repository = mockk<TrackRepository> {
        coEvery { getTracksByMangaId(MANGA_ID) } answers { stored.toList() }
        coEvery { getTrackById(ROW_ID) } answers { stored.firstOrNull() }
        coEvery { insert(any()) } answers { store(firstArg()) }
        coEvery { insertIfNotTracked(any(), any()) } answers { stored.isEmpty().also { if (it) store(firstArg()) } }
        coEvery { updateIfStillTracked(any()) } answers {
            val track = firstArg<Track>()
            (stored.firstOrNull()?.isSameEntryAs(track) == true).also { if (it) store(track) }
        }
    }
    private val queue = memoryQueue()

    /** What happens while a request is running. */
    private var meanwhile: () -> Unit = {}

    private val tracker = mockk<BaseTracker> {
        every { id } returns TRACKER_ID
        every { isLoggedIn } returns true
        every { supportsReadingDates } returns false
        coEvery { refresh(any()) } answers { firstArg() }
        coEvery { bind(any(), any()) } answers {
            meanwhile()
            firstArg()
        }
        coEvery { update(any(), any()) } answers {
            meanwhile()
            firstArg()
        }
    }

    private val trackChapter = TrackChapter(
        getTracks = GetTracks(repository),
        trackerManager = mockk { every { get(TRACKER_ID) } returns tracker },
        insertTrack = InsertTrack(repository),
        delayedTrackingStore = queue,
    )
    private val addTracks = AddTracks(
        insertTrack = InsertTrack(repository),
        syncChapterProgressWithTrack = mockk { coEvery { await(any(), any(), any()) } returns null },
        getChaptersByMangaId = mockk { coEvery { await(any(), any()) } returns emptyList() },
        trackerManager = mockk(),
        getTracks = GetTracks(repository),
        delayedTrackingStore = queue,
    )

    // Retried, so that a failure doesn't schedule the job
    private fun sendChapter() = runBlocking<Unit> {
        queue.add(ROW_ID, CHAPTER, 1L)
        trackChapter.await(mockk(), MANGA_ID, CHAPTER, retryTrackId = ROW_ID)
    }

    private fun bind(replaceExisting: Boolean) = runBlocking<Unit> {
        addTracks.bind(tracker, dbTrack(NEW), MANGA_ID, replaceExisting)
    }

    @Test
    fun `a sent chapter updates the entry and leaves the queue`() {
        sendChapter()
        stored.map { it.remoteId to it.lastChapterRead }.shouldContainExactly(OLD to CHAPTER)
        queue.get(ROW_ID) shouldBe null
    }

    @Test
    fun `a sent chapter doesn't bring back a removed entry`() {
        meanwhile = { stored.clear() }
        sendChapter()
        stored.shouldBeEmpty()
    }

    @Test
    fun `a sent chapter leaves an entry picked meanwhile alone`() {
        meanwhile = { stored[0] = track(NEW) }
        sendChapter()
        stored.shouldContainExactly(track(NEW))
    }

    @Test
    fun `a failed chapter isn't queued for an entry picked meanwhile`() {
        meanwhile = {
            stored[0] = track(NEW)
            queue.remove(ROW_ID)
            throw IOException("offline")
        }
        sendChapter()
        queue.get(ROW_ID) shouldBe null
    }

    @Test
    fun `picking another entry drops the chapter queued for the old one`() {
        queue.add(ROW_ID, CHAPTER, 1L)
        bind(replaceExisting = true)
        stored.map { it.remoteId }.shouldContainExactly(NEW)
        queue.get(ROW_ID) shouldBe null
    }

    @Test
    fun `an entry found by a lookup doesn't replace one picked meanwhile`() {
        stored.clear()
        meanwhile = { stored += track(OLD) }
        bind(replaceExisting = false)
        stored.map { it.remoteId }.shouldContainExactly(OLD)
    }

    private fun store(track: Track) {
        stored.clear()
        stored += track.copy(id = ROW_ID)
    }

    private fun track(remoteId: Long): Track = dbTrack(remoteId).apply { id = ROW_ID }.toDomainTrack()!!

    private fun dbTrack(remoteId: Long): DbTrack = DbTrack.create(TRACKER_ID).apply {
        manga_id = MANGA_ID
        remote_id = remoteId
        title = "Title"
    }

    private fun memoryQueue(): DelayedTrackingStore {
        val values = mutableMapOf<String, Any>()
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
        val preferences = mockk<SharedPreferences> {
            every { edit() } returns editor
            every { contains(any()) } answers { firstArg<String>() in values }
            every { getFloat(any(), any()) } answers { values[firstArg<String>()] as? Float ?: 0f }
            every { getLong(any(), any()) } answers { values[firstArg<String>()] as? Long ?: 0L }
        }
        return DelayedTrackingStore(mockk<Context> { every { getSharedPreferences(any(), any()) } returns preferences })
    }

    private companion object {
        const val MANGA_ID = 1L
        const val TRACKER_ID = 2L
        const val ROW_ID = 5L
        const val OLD = 10L
        const val NEW = 20L
        const val CHAPTER = 3.0
    }
}
