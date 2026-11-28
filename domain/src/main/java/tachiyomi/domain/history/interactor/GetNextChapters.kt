package tachiyomi.domain.history.interactor

import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import kotlin.math.max

class GetNextChapters(
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val getManga: GetManga,
    private val historyRepository: HistoryRepository,
    // KMK -->
    private val getChapter: GetChapter,
    // KMK <--
) {

    suspend fun await(onlyUnread: Boolean = true): List<Chapter> {
        val history = historyRepository.getLastHistory() ?: return emptyList()
        return await(history.mangaId, history.chapterId, onlyUnread)
    }

    suspend fun await(mangaId: Long, onlyUnread: Boolean = true): List<Chapter> {
        val manga = getManga.await(mangaId) ?: return emptyList()

        val chapters = getChaptersByMangaId.await(mangaId, applyFilter = true)
            .sortedWith(getChapterSort(manga, sortDescending = false))

        return if (onlyUnread) {
            chapters.filterNot { it.read }
        } else {
            chapters
        }
    }

    suspend fun await(
        mangaId: Long,
        fromChapterId: Long,
        onlyUnread: Boolean = true,
    ): List<Chapter> {
        val chapters = await(mangaId, onlyUnread)
        val currChapterIndex = chapters.indexOfFirst { it.id == fromChapterId }
        // KMK -->
        if (currChapterIndex == -1) {
            // Only unread chapters drop a read chapter too, so look for it among all the filtered chapters
            val filteredChapters = if (onlyUnread) await(mangaId, onlyUnread = false) else chapters
            val fromChapterIndex = filteredChapters.indexOfFirst { it.id == fromChapterId }
            if (fromChapterIndex != -1) {
                val nextChapterIds = filteredChapters.drop(fromChapterIndex + 1).mapTo(HashSet()) { it.id }
                return chapters.filter { it.id in nextChapterIds }
            }
            getChaptersAfterHiddenChapter(mangaId, fromChapterId, chapters, filteredChapters)?.let { return it }
        }
        // KMK <--
        val nextChapters = chapters.subList(max(0, currChapterIndex), chapters.size)

        if (onlyUnread) {
            return nextChapters
        }

        // The "next chapter" is either:
        // - The current chapter if it isn't completely read
        // - The chapters after the current chapter if the current one is completely read
        val fromChapter = chapters.getOrNull(currChapterIndex)
        // KMK -->
        // Resume from the first unread chapter when the current one can't be found, e.g. it was deleted
        if (currChapterIndex == -1) {
            return nextChapters.dropWhile { it.read }
        }
        // KMK <--
        return if (fromChapter != null && !fromChapter.read) {
            nextChapters
        } else {
            nextChapters.drop(1)
        }
    }

    // KMK -->
    /**
     * The chapter to open when resuming [mangaId] from [fromChapterId]: the next one to read, or the
     * first chapter once everything after it is read, so resuming a finished entry still opens it.
     */
    suspend fun awaitResumeTarget(mangaId: Long, fromChapterId: Long): Chapter? {
        return await(mangaId, fromChapterId, onlyUnread = false).firstOrNull()
            ?: await(mangaId, onlyUnread = false).firstOrNull()
    }
    // KMK <--

    // KMK -->
    /**
     * Handles a [fromChapterId] that the chapter filters hide, e.g. a chapter whose scanlator was excluded or that the
     * bookmark filter hides. Returns the chapters of [chapters] that sort after it, plus other scanlators' copies of it
     * (same chapter number) when it isn't completely read.
     *
     * [filteredChapters] holds all the filtered chapters, which [fromChapterId] is missing from. It is empty when the
     * query failed (only unread [chapters] come from the same list) or every chapter is filtered out.
     *
     * Returns null to keep the default behavior when the chapter can't be found or [filteredChapters] is empty.
     */
    private suspend fun getChaptersAfterHiddenChapter(
        mangaId: Long,
        fromChapterId: Long,
        chapters: List<Chapter>,
        filteredChapters: List<Chapter>,
    ): List<Chapter>? {
        val fromChapter = getChapter.await(fromChapterId) ?: return null
        if (filteredChapters.isEmpty()) return null
        val manga = getManga.await(mangaId) ?: return null
        return HiddenChapterOrder(manga, fromChapter).chaptersAfter(chapters)
    }
    // KMK <--
}

// KMK -->
/**
 * Places chapters relative to [fromChapter], a chapter that the filters hide from [manga]'s chapter list.
 */
private class HiddenChapterOrder(
    manga: Manga,
    private val fromChapter: Chapter,
) {
    private val isSourceSort = manga.sorting == Manga.CHAPTER_SORTING_SOURCE
    private val chapterSort = getChapterSort(manga, sortDescending = false)

    fun chaptersAfter(chapters: List<Chapter>): List<Chapter> {
        val nextChapters = chapters.filter(::isAfter)

        // Order tied chapters the same way
        return nextChapters.sortedWith(Comparator(chapterSort).thenBy { it.chapterNumber }.thenByDescending { it.sourceOrder })
    }

    /**
     * Other scanlators' copies of [fromChapter] (same chapter number) count as after it when it isn't completely read.
     * Ties (e.g. unknown upload dates) are broken by chapter number, then by source order. Chapters still tied can't be
     * placed after it.
     */
    private fun isAfter(chapter: Chapter): Boolean {
        if (chapter.isRecognizedNumber && chapter.chapterNumber == fromChapter.chapterNumber) return !fromChapter.read
        var order = if (isSourceSort) compareSourceOrder(chapter) else chapterSort(chapter, fromChapter)
        if (order == 0) order = chapter.chapterNumber.compareTo(fromChapter.chapterNumber)
        if (order == 0 && !isSourceSort) order = compareSourceOrder(chapter)
        return order > 0
    }

    /** Compares the source order, which lists the first chapter last. */
    private fun compareSourceOrder(chapter: Chapter): Int = fromChapter.sourceOrder.compareTo(chapter.sourceOrder)
}
// KMK <--
