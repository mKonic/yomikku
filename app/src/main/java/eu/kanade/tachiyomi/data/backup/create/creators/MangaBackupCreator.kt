package eu.kanade.tachiyomi.data.backup.create.creators

import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import eu.kanade.tachiyomi.data.backup.models.backupChapterMapper
import eu.kanade.tachiyomi.data.backup.models.backupTrackMapper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import tachiyomi.data.DatabaseHandler
import tachiyomi.data.MemoColumnAdapter
import tachiyomi.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class MangaBackupCreator(
    private val handler: DatabaseHandler = Injekt.get(),
    // SY -->
    private val sourceManager: SourceManager = Injekt.get(),
    private val getCustomMangaInfo: GetCustomMangaInfo = Injekt.get(),
    // SY <--
) {

    suspend operator fun invoke(mangas: List<Manga>, options: BackupOptions): List<BackupManga> {
        return mangas.chunked(CHUNK_SIZE).flatMap { chunk ->
            val related = loadRelated(chunk, options)
            chunk.map { backupManga(it, options, related) }
        }
    }

    // KMK --> an entry at a time, for a backup written as it is built (mihonapp/mihon#3850)
    fun asFlow(mangas: List<Manga>, options: BackupOptions): Flow<BackupManga> = flow {
        for (chunk in mangas.chunked(CHUNK_SIZE)) {
            val related = loadRelated(chunk, options)
            chunk.forEach { emit(backupManga(it, options, related)) }
        }
    }
    // KMK <--

    /**
     * What a chunk of entries carries besides their own rows, a few queries for the whole chunk: one query per entry
     * and kind made a large library's backup take minutes.
     */
    private suspend fun loadRelated(mangas: List<Manga>, options: BackupOptions): Related {
        val ids = mangas.map { it.id }
        return Related(
            excludedScanlators = handler.awaitList {
                excluded_scanlatorsQueries.getExcludedScanlatorsByMangaIds(ids)
            }.groupBy({ it.manga_id }, { it.scanlator }),
            chapters = if (options.chapters) {
                handler.awaitList { ehQueries.getChaptersByMangaIds(ids) }.groupBy({ it.manga_id }) {
                    backupChapterMapper(
                        it._id, it.manga_id, it.url, it.name, it.scanlator, it.read, it.bookmark, it.last_page_read,
                        it.chapter_number, it.source_order, it.date_fetch, it.date_upload, it.last_modified_at,
                        it.version, it.is_syncing, it.memo,
                    )
                }
            } else {
                emptyMap()
            },
            categories = if (options.categories) {
                handler.awaitList { categoriesQueries.getCategoryOrdersByMangaIds(ids) }
                    .groupBy({ it.manga_id }, { it.order })
            } else {
                emptyMap()
            },
            tracks = if (options.tracking) {
                handler.awaitList { manga_syncQueries.getTracksByMangaIds(ids) }.groupBy({ it.manga_id }) {
                    backupTrackMapper(
                        it._id, it.manga_id, it.sync_id, it.remote_id, it.library_id, it.title, it.last_chapter_read,
                        it.total_chapters, it.status, it.score, it.remote_url, it.start_date, it.finish_date,
                        it.private_,
                    )
                }
            } else {
                emptyMap()
            },
            history = if (options.history) {
                handler.awaitList { historyQueries.getHistoryWithUrlByMangaIds(ids) }.groupBy({ it.manga_id }) {
                    BackupHistory(it.url, it.last_read?.time ?: 0L, it.time_read)
                }
            } else {
                emptyMap()
            },
        )
    }

    private fun backupManga(manga: Manga, options: BackupOptions, related: Related): BackupManga {
        // Entry for this manga
        val mangaObject = manga.toBackupManga(
            // SY -->
            if (options.customInfo) {
                getCustomMangaInfo.get(manga.id)
            } else {
                null
            },
            // SY <--
        )

        mangaObject.excludedScanlators = related.excludedScanlators[manga.id].orEmpty()
        related.chapters[manga.id]?.let { mangaObject.chapters = it }
        related.categories[manga.id]?.let { mangaObject.categories = it }
        related.tracks[manga.id]?.let { mangaObject.tracking = it }
        related.history[manga.id]?.let { mangaObject.history = it }

        return mangaObject
    }

    private class Related(
        val excludedScanlators: Map<Long, List<String>>,
        val chapters: Map<Long, List<BackupChapter>>,
        val categories: Map<Long, List<Long>>,
        val tracks: Map<Long, List<BackupTracking>>,
        val history: Map<Long, List<BackupHistory>>,
    )

    private companion object {
        /** Entries per batch of queries, its ids bound as parameters: well under SQLite's oldest limit of 999. */
        const val CHUNK_SIZE = 500
    }
}

private fun Manga.toBackupManga(/* SY --> */customMangaInfo: CustomMangaInfo?/* SY <-- */) =
    BackupManga(
        url = this.url,
        // SY -->
        title = this.ogTitle,
        artist = this.ogArtist,
        author = this.ogAuthor,
        description = this.ogDescription,
        genre = this.ogGenre.orEmpty(),
        status = this.ogStatus.toInt(),
        thumbnailUrl = this.ogThumbnailUrl,
        // SY <--
        favorite = this.favorite,
        source = this.source,
        dateAdded = this.dateAdded,
        viewer = 0,
        viewer_flags = this.viewerFlags.toInt(),
        chapterFlags = this.chapterFlags.toInt(),
        updateStrategy = this.updateStrategy,
        lastModifiedAt = this.lastModifiedAt,
        favoriteModifiedAt = this.favoriteModifiedAt,
        version = this.version,
        notes = this.notes,
        initialized = this.initialized,
        memo = MemoColumnAdapter.encode(this.memo),
        // SY -->
    ).also { backupManga ->
        customMangaInfo?.let {
            backupManga.customTitle = it.title
            backupManga.customArtist = it.artist
            backupManga.customAuthor = it.author
            backupManga.customThumbnailUrl = it.thumbnailUrl
            backupManga.customDescription = it.description
            backupManga.customGenre = it.genre
            backupManga.customStatus = it.status?.toInt() ?: 0
        }
    }
// SY <--
