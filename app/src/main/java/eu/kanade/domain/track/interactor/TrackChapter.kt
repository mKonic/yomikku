package eu.kanade.domain.track.interactor

import android.content.Context
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.DelayedTrackingUpdateJob
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import tachiyomi.core.common.util.lang.withNonCancellableContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.track.TrackDates
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import java.util.concurrent.ConcurrentHashMap

class TrackChapter(
    private val getTracks: GetTracks,
    private val trackerManager: TrackerManager,
    private val insertTrack: InsertTrack,
    private val delayedTrackingStore: DelayedTrackingStore,
) {

    /**
     * Fetches updated tracking data from all logged in trackers.
     * Then update chapter progress to all trackers.
     * This does not update local chapters' read status.
     */
    suspend fun await(context: Context, mangaId: Long, chapterNumber: Double, retryTrackId: Long? = null) {
        // Reaching the last page twice before the first update lands would send the same chapter twice: the
        // second call waits, re-reads the updated track and finds the chapter recorded
        mangaLocks.computeIfAbsent(mangaId) { Mutex() }.withLock {
            update(context, mangaId, chapterNumber, retryTrackId)
        }
    }

    private suspend fun update(context: Context, mangaId: Long, chapterNumber: Double, retryTrackId: Long?) {
        withNonCancellableContext {
            val tracks = getTracks.await(mangaId)
            if (tracks.isEmpty()) return@withNonCancellableContext

            tracks.mapNotNull { track ->
                if (retryTrackId != null && track.id != retryTrackId) return@mapNotNull null
                val queued = delayedTrackingStore.get(track.id)
                if (retryTrackId != null && queued == null) return@mapNotNull null
                // A reread or a stale worker must not discard a higher chapter read offline.
                if (queued != null && queued.lastChapterRead > chapterNumber.toFloat()) return@mapNotNull null
                if (chapterNumber <= track.lastChapterRead) {
                    if (queued != null) delayedTrackingStore.remove(track.id)
                    return@mapNotNull null
                }
                val service = trackerManager.get(track.trackerId)
                if (
                    service == null ||
                    !service.isLoggedIn
                ) {
                    return@mapNotNull null
                }

                val readDate = queued?.lastReadDate?.takeIf { it != 0L && queued.lastChapterRead == chapterNumber.toFloat() }
                    ?: TrackDates.store(track.trackerId, System.currentTimeMillis())
                val startDate = queued?.firstReadDate?.takeIf { it != 0L } ?: readDate
                async {
                    runCatching {
                        try {
                            val updatedTrack = service.refresh(track.toDbTrack())
                            // Progress may have advanced on another device while this update was queued.
                            if (updatedTrack.last_chapter_read >= chapterNumber) {
                                storeSent(updatedTrack)
                                return@runCatching
                            }
                            updatedTrack.applyReadingDates(
                                service,
                                chapterNumber,
                                TrackDates.load(track.trackerId, startDate),
                                TrackDates.load(track.trackerId, readDate),
                            )
                            updatedTrack.last_chapter_read = chapterNumber
                            // Trackers apply changes such as the status to this track; some return a search result
                            service.update(updatedTrack, true)
                            storeSent(updatedTrack)
                        } catch (e: Exception) {
                            // Removed or replaced meanwhile: the next entry can have the same row, and would receive
                            // the chapter
                            if (getTracks.awaitOne(track.id)?.isSameEntryAs(track) != true) throw e
                            delayedTrackingStore.add(track.id, chapterNumber, readDate)
                            if (retryTrackId == null) {
                                DelayedTrackingUpdateJob.setupTask(context)
                            }
                            throw e
                        }
                    }
                }
            }
                .awaitAll()
                .mapNotNull { it.exceptionOrNull() }
                .forEach { logcat(LogPriority.WARN, it) }
        }
    }

    private suspend fun storeSent(track: Track) {
        val sent = track.toDomainTrack(idRequired = true)!!
        // Otherwise another entry may have the row now, with its own chapter waiting
        if (insertTrack.awaitIfStillTracked(sent)) delayedTrackingStore.remove(sent.id)
    }

    private companion object {
        val mangaLocks = ConcurrentHashMap<Long, Mutex>()
    }
}

internal fun Track.applyReadingDates(service: Tracker, chapter: Double, startDate: Long, readDate: Long) {
    if (!service.supportsReadingDates || status == service.getCompletionStatus()) return
    if (last_chapter_read == 0.0 && status != service.getRereadingStatus() && started_reading_date <= 0L) {
        started_reading_date = startDate
    }
    if (total_chapters > 0 && chapter.toLong() == total_chapters && finished_reading_date <= 0L) {
        finished_reading_date = readDate
    }
}
