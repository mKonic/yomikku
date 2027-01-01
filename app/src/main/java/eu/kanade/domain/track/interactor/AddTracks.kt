package eu.kanade.domain.track.interactor

import android.app.Application
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.system.toast
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withNonCancellableContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class AddTracks(
    private val insertTrack: InsertTrack,
    private val syncChapterProgressWithTrack: SyncChapterProgressWithTrack,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val trackerManager: TrackerManager,
    // KMK -->
    private val getTracks: GetTracks,
    private val delayedTrackingStore: DelayedTrackingStore,
    // KMK <--
) {

    // KMK -->
    /**
     * @param replaceExisting whether to replace an entry [tracker] already has for the manga. Pass false when the user
     * didn't pick [item] themselves, so that it can't replace an entry registered while it was being looked up.
     */
    // KMK <--
    // TODO: update all trackers based on common data
    suspend fun bind(
        tracker: Tracker,
        item: Track,
        mangaId: Long,
        // KMK -->
        replaceExisting: Boolean = true,
        // KMK <--
    ) = withNonCancellableContext {
        withIOContext {
            // KMK -->
            if (!replaceExisting && trackOf(tracker, mangaId) != null) return@withIOContext
            // KMK <--

            val allChapters = getChaptersByMangaId.await(mangaId)
            val hasReadChapters = allChapters.any { it.read }
            tracker.bind(item, hasReadChapters)

            var track = item.toDomainTrack(idRequired = false) ?: return@withIOContext

            // KMK -->
            if (replaceExisting) {
                val replaced = trackOf(tracker, mangaId)
                insertTrack.await(track)
                // The new entry takes over the row, and would receive the chapter still waiting to be sent
                if (replaced != null && !replaced.isSameEntryAs(track)) delayedTrackingStore.remove(replaced.id)
            } else if (!insertTrack.awaitIfNotTracked(track)) {
                // Binding goes over the network, so another entry may have been registered meanwhile
                return@withIOContext
            }
            // KMK <--

            // TODO: merge into [SyncChapterProgressWithTrack]?
            // Update chapter progress if newer chapters marked read locally
            if (hasReadChapters) {
                val latestLocalReadChapterNumber = allChapters
                    .sortedBy { it.chapterNumber }
                    .takeWhile { it.read }
                    .lastOrNull()
                    ?.chapterNumber ?: -1.0

                val readDates = if (tracker.supportsReadingDates) {
                    Injekt.get<GetHistory>().await(mangaId).mapNotNull { it.readAt?.time?.takeIf { time -> time > 0 } }
                } else {
                    emptyList()
                }
                val startDate = track.startDate.takeIf { it > 0 } ?: readDates.minOrNull() ?: 0L
                if (latestLocalReadChapterNumber > track.lastChapterRead) {
                    // Supply the dates before sending progress so the tracker never receives today's date instead.
                    val chapter = latestLocalReadChapterNumber.toInt()
                    val finishing = track.totalChapters > 0 && chapter.toLong() == track.totalChapters
                    val finishDate = if (finishing && track.finishDate <= 0) readDates.maxOrNull() else null
                    val progress = track.copy(startDate = startDate, finishDate = finishDate ?: track.finishDate)
                    tracker.setRemoteLastChapterRead(progress.toDbTrack(), chapter)
                        .toDomainTrack(idRequired = false)
                        ?.let { track = it }
                } else if (startDate != track.startDate) {
                    track = track.copy(startDate = startDate)
                    tracker.setRemoteStartDate(track.toDbTrack(), startDate)
                }
            }

            syncChapterProgressWithTrack.await(mangaId, track, tracker)
                // KMK -->
                ?.let {
                    val context = Injekt.get<Application>()
                    withUIContext {
                        context.toast(context.stringResource(KMR.strings.sync_progress_from_trackers_up_to_chapter, it))
                    }
                }
            // KMK <--
        }
    }

    // KMK -->
    private suspend fun trackOf(tracker: Tracker, mangaId: Long) =
        getTracks.await(mangaId).find { it.trackerId == tracker.id }
    // KMK <--

    suspend fun bindEnhancedTrackers(manga: Manga, source: Source) = withNonCancellableContext {
        withIOContext {
            trackerManager.loggedInTrackers()
                .filterIsInstance<EnhancedTracker>()
                .filter { it.accept(source) }
                .forEach { service ->
                    try {
                        service.match(manga)?.let { track ->
                            track.manga_id = manga.id
                            (service as Tracker).bind(track)
                            insertTrack.await(track.toDomainTrack(idRequired = false)!!)

                            syncChapterProgressWithTrack.await(
                                manga.id,
                                track.toDomainTrack(idRequired = false)!!,
                                service,
                            )
                                // KMK -->
                                ?.let {
                                    val context = Injekt.get<Application>()
                                    withUIContext {
                                        context.toast(context.stringResource(KMR.strings.sync_progress_from_trackers_up_to_chapter, it))
                                    }
                                }
                            // KMK <--
                        }
                    } catch (e: Exception) {
                        logcat(
                            LogPriority.WARN,
                            e,
                        ) { "Could not match manga: ${manga.title} with service $service" }
                    }
                }
        }
    }
}
