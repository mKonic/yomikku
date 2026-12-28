package eu.kanade.tachiyomi.ui.reader

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.sync.SyncDataJob
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.isNsfw
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.chapter.ReaderChapterItem
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.text.ChapterDocument
import eu.kanade.tachiyomi.ui.reader.text.ChapterSearch
import eu.kanade.tachiyomi.ui.reader.text.ChapterTextLoader
import eu.kanade.tachiyomi.ui.reader.text.ReaderNavigation
import eu.kanade.tachiyomi.ui.reader.text.ReaderSpeech
import eu.kanade.tachiyomi.ui.reader.text.TextReplacement
import eu.kanade.tachiyomi.ui.reader.text.TextReplacements
import eu.kanade.tachiyomi.util.chapter.filterDownloaded
import eu.kanade.tachiyomi.util.chapter.removeDuplicates
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withNonCancellableContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.history.interactor.GetNextChapters
import tachiyomi.domain.history.interactor.UpsertHistory
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Date
import kotlin.math.roundToLong
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Reading state for one novel: which chapter is open, its text, and how far into it the reader is.
 *
 * Progress is a fraction of the chapter's text, stored in [Chapter.lastPageRead] as parts per
 * [PROGRESS_SCALE]. It does not depend on font size or screen, so a chapter reopens at the same sentence however
 * the reader is set up.
 */
class ReaderViewModel @JvmOverloads constructor(
    private val savedState: SavedStateHandle,
    private val sourceManager: SourceManager = Injekt.get(),
    private val downloadManager: DownloadManager = Injekt.get(),
    private val textLoader: ChapterTextLoader = ChapterTextLoader(),
    val readerPreferences: ReaderPreferences = Injekt.get(),
    private val basePreferences: BasePreferences = Injekt.get(),
    private val downloadPreferences: DownloadPreferences = Injekt.get(),
    private val trackPreferences: TrackPreferences = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    private val syncPreferences: SyncPreferences = Injekt.get(),
    private val uiPreferences: UiPreferences = Injekt.get(),
    private val trackChapter: TrackChapter = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
    private val updateManga: UpdateManga = Injekt.get(),
    private val getChaptersByMangaId: GetChaptersByMangaId = Injekt.get(),
    private val getNextChapters: GetNextChapters = Injekt.get(),
    private val upsertHistory: UpsertHistory = Injekt.get(),
    private val updateChapter: UpdateChapter = Injekt.get(),
    private val getIncognitoState: GetIncognitoState = Injekt.get(),
) : ViewModel() {

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()

    val mangaId = savedState.get<Long>("manga") ?: -1L
    private val initialChapterId = savedState.get<Long>("chapter") ?: -1L
    val hasValidArgs = mangaId != -1L && initialChapterId != -1L

    /** The chapter open now, kept in the saved state so a process death reopens it. */
    private var chapterId: Long
        get() = savedState.get<Long>("chapter_id") ?: initialChapterId
        set(value) {
            savedState["chapter_id"] = value
        }

    /** Chapters in reading order, after the skip settings are applied. */
    private var chapterList: List<Chapter> = emptyList()

    /** Every chapter, whatever the skip settings, for marking duplicates read. */
    private var unfilteredChapterList: List<Chapter> = emptyList()

    private var source: Source? = null

    private var loadJob: Job? = null
    private var saveJob: Job? = null
    private var preloadedChapterId: Long? = null

    private var readStartTime: TimeMark? = null

    /** Made the first time the reader reads aloud, as starting the engine takes a moment and most never do. */
    private var speech: ReaderSpeech? = null

    val manga: Manga? get() = state.value.manga

    val incognitoMode: Boolean by lazy { getIncognitoState.await(manga?.source) }

    /**
     * Whether Discord Rich Presence must hide the novel, as its source is NSFW. Worked out when the novel is loaded,
     * since [isNsfw] can wait on the extensions and the reader builds its Discord data on the main thread. True until
     * it's known.
     */
    @Volatile
    var isNsfwForDiscord: Boolean = true
        private set

    init {
        if (hasValidArgs) viewModelScope.launch { init() }
    }

    private suspend fun init() {
        withIOContext {
            try {
                val manga = getManga.await(mangaId) ?: error("No novel with id $mangaId")
                sourceManager.isInitialized.first { it }
                source = sourceManager.getOrStub(manga.source)
                isNsfwForDiscord = source.isNsfw()
                mutableState.update { it.copy(manga = manga) }
                loadChapterLists(manga)
                val chapter = chapterList.find { it.id == chapterId }
                    ?: unfilteredChapterList.find { it.id == chapterId }
                    ?: error("Requested chapter of id $chapterId not found in chapter list")
                openChapter(chapter, startFraction = chapter.startFraction())
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e)
                mutableState.update { it.copy(initError = e) }
            }
        }
    }

    private suspend fun loadChapterLists(manga: Manga) {
        unfilteredChapterList = getChaptersByMangaId.await(manga.id, applyFilter = false)
        val chapters = getChaptersByMangaId.await(manga.id, applyFilter = true)
        val selected = chapters.find { it.id == chapterId }

        val base = if (readerPreferences.skipFiltered().get()) chapters else unfilteredChapterList
        val forReader = if (readerPreferences.skipRead().get()) {
            base.filter { !it.read || it.id == chapterId }
        } else {
            base
        }

        chapterList = forReader
            .sortedWith(getChapterSort(manga, sortDescending = false))
            .run { if (readerPreferences.skipDupe().get() && selected != null) removeDuplicates(selected) else this }
            .run { if (basePreferences.downloadedOnly().get()) filterDownloaded(manga, null) else this }
    }

    // region Chapter loading

    /**
     * Opens [chapter] at [startFraction] of its text, replacing whatever is open. [loaded] is its text when already
     * parsed, and [previousLoaded] and [nextLoaded] its neighbours' when kept from the chapter open before.
     *
     * [seamless] is for scrolling from one chapter into the next: the reader already shows the text where it is,
     * so it is not told to move. [direction] is 1 for the next chapter and -1 for the previous one, which the
     * reader shows coming in from that side; 0 opens it in place.
     */
    private fun openChapter(
        chapter: Chapter,
        startFraction: Float,
        loaded: ChapterDocument? = null,
        previousLoaded: ChapterDocument? = null,
        nextLoaded: ChapterDocument? = null,
        seamless: Boolean = false,
        refresh: Boolean = false,
        direction: Int = 0,
    ) {
        loadJob?.cancel()
        previousLoadJob?.cancel()
        chapterId = chapter.id
        val index = chapterList.indexOfFirst { it.id == chapter.id }
        val previousChapter = chapterList.getOrNull(index - 1).takeIf { index >= 0 }
        val nextChapter = chapterList.getOrNull(index + 1).takeIf { index >= 0 }
        // A next chapter not handed over has to be fetched again, even if it was before.
        preloadedChapterId = nextChapter?.id?.takeIf { nextLoaded != null }
        speech?.stop()
        mutableState.update {
            it.copy(
                chapter = chapter,
                document = loaded,
                previousDocument = previousLoaded?.takeIf { previousChapter != null },
                nextDocument = nextLoaded?.takeIf { nextChapter != null },
                loadError = null,
                isLoading = loaded == null,
                bookmarked = chapter.bookmark,
                previousChapter = previousChapter,
                nextChapter = nextChapter,
                progress = startFraction,
                speakingBlock = -1,
                speakingOffset = -1,
                search = it.search?.let { search -> loaded?.let { doc -> ChapterSearch.find(doc, search.query) } },
                // A new token makes the content jump to startFraction even when it equals the old value.
                restoreToken = if (seamless) it.restoreToken else it.restoreToken + 1,
                openCount = if (seamless) it.openCount else it.openCount + 1,
                openDirection = if (seamless) it.openDirection else direction,
                restoreFraction = startFraction,
            )
        }
        refreshDownloadedChapters()
        loadJob = viewModelScope.launchIO {
            val manga = manga ?: return@launchIO
            val source = source ?: return@launchIO
            try {
                val document = loaded ?: textLoader.load(manga, chapter, source, refresh)
                mutableState.update {
                    it.copy(
                        document = document,
                        isLoading = false,
                        search = it.search?.let { search -> ChapterSearch.find(document, search.query) },
                    )
                }
                // Reading aloud carries on into whichever chapter opens.
                if (state.value.speaking) speakFrom(document, startFraction)
                recordChapterOpened(chapter)
                readStartTime = TimeSource.Monotonic.markNow()
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to load chapter ${chapter.url}" }
                mutableState.update { it.copy(isLoading = false, loadError = e) }
            }
        }
    }

    private fun refreshDownloadedChapters() {
        val manga = manga ?: return
        val source = source ?: return
        viewModelScope.launchIO {
            val around = with(state.value) { listOfNotNull(previousChapter, chapter, nextChapter) }
            val downloaded = around.filter {
                downloadManager.isChapterDownloaded(it.name, it.scanlator, it.url, manga.ogTitle, source.id)
            }.mapTo(mutableSetOf()) { it.id }
            mutableState.update { it.copy(downloadedChapterIds = downloaded) }
        }
    }

    fun retry() {
        val chapter = state.value.chapter ?: return
        openChapter(chapter, state.value.progress)
    }

    /** Fetches the open chapter from the source again, past the cache, keeping the place in it. */
    fun refresh() {
        val chapter = state.value.chapter ?: return
        openChapter(chapter, state.value.progress, refresh = true)
    }

    /**
     * Opens the next chapter at its start. [atText] skips its header: the first line of text at the top of the
     * screen, the transition just above it, as pulling past the end of a chapter lands.
     */
    fun loadNextChapter(atText: Boolean = false) {
        val next = state.value.nextChapter ?: return
        viewModelScope.launch {
            updateHistory()
            // Any fraction above zero puts the first block at the top instead of the header.
            openChapter(next, startFraction = if (atText) Float.MIN_VALUE else 0f, direction = 1)
        }
    }

    /**
     * Scroll mode read on from the end of this chapter into the next one, which it already shows: that becomes the
     * open chapter at [fraction] of its text, and this one has been read to its end.
     */
    fun continueToNextChapter(fraction: Float) {
        val current = state.value.chapter ?: return
        val next = state.value.nextChapter ?: return
        val nextDocument = state.value.nextDocument ?: return
        val document = state.value.document
        viewModelScope.launch {
            if (!incognitoMode) saveProgress(current, 1f, reachedEnd = true)
            updateHistory()
            openChapter(
                next,
                startFraction = fraction.coerceAtLeast(Float.MIN_VALUE),
                loaded = nextDocument,
                previousLoaded = document,
                seamless = true,
            )
        }
    }

    /**
     * Scroll mode read back up from the start of this chapter into the previous one, shown above it: that becomes
     * the open chapter at [fraction] of its text, with this one kept below it.
     */
    fun continueToPreviousChapter(fraction: Float) {
        val previous = state.value.previousChapter ?: return
        val previousDocument = state.value.previousDocument ?: return
        val document = state.value.document
        viewModelScope.launch {
            updateHistory()
            openChapter(previous, startFraction = fraction, loaded = previousDocument, nextLoaded = document, seamless = true)
        }
    }

    private var previousLoadJob: Job? = null

    /** The reader is at the top of the chapter: the previous chapter's text is fetched to show above it. */
    fun loadPreviousDocument() {
        if (!readerPreferences.appendNextChapter().get()) return
        val previous = state.value.previousChapter ?: return
        if (state.value.previousDocument != null || previousLoadJob?.isActive == true) return
        val manga = manga ?: return
        val source = source ?: return
        previousLoadJob = viewModelScope.launchIO {
            try {
                val document = textLoader.load(manga, previous, source)
                mutableState.update {
                    if (it.previousChapter?.id == previous.id) it.copy(previousDocument = document) else it
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                logcat(LogPriority.WARN, e) { "Failed to load the previous chapter ${previous.url}" }
            }
        }
    }

    fun loadPreviousChapter(atEnd: Boolean = false) {
        val previous = state.value.previousChapter ?: return
        viewModelScope.launch {
            updateHistory()
            openChapter(previous, startFraction = if (atEnd) 1f else previous.startFraction(), direction = -1)
        }
    }

    fun loadChapterFromList(chapter: Chapter) {
        if (chapter.id == state.value.chapter?.id) return
        viewModelScope.launch {
            updateHistory()
            openChapter(chapter, startFraction = chapter.startFraction())
        }
    }

    private fun Chapter.startFraction(): Float {
        return if (read) 0f else (lastPageRead.toFloat() / PROGRESS_SCALE).coerceIn(0f, 1f)
    }

    /**
     * A text replacement made from a selection in the reader: [find] is removed, or replaced with [replace], in
     * every chapter. The open chapter is parsed again at the same place.
     */
    fun addTextReplacement(find: String, replace: String = "") {
        if (find.isBlank()) return
        val preference = readerPreferences.textReplacements()
        val rules = TextReplacements.decode(preference.get())
        preference.set(TextReplacements.encode(rules + TextReplacement(find = find, replace = replace)))
        val chapter = state.value.chapter ?: return
        val document = state.value.document ?: return
        viewModelScope.launchIO {
            val manga = manga ?: return@launchIO
            val source = source ?: return@launchIO
            val progress = state.value.progress
            val reparsed = runCatching { textLoader.load(manga, chapter, source) }.getOrNull() ?: return@launchIO
            if (state.value.document !== document) return@launchIO
            withUIContext { openChapter(chapter, progress, loaded = reparsed) }
        }
    }

    // endregion

    // region Search

    /** Searches the open chapter for [query], as LNReader's reader search does; the first match is shown. */
    fun search(query: String) {
        val document = state.value.document
        val search = document?.let { ChapterSearch.find(it, query) } ?: ChapterSearch(query, emptyList(), 0)
        mutableState.update { it.copy(search = search, searchToken = it.searchToken + 1) }
    }

    fun searchStep(forward: Boolean) {
        val search = state.value.search ?: return
        if (search.matches.isEmpty()) return
        val size = search.matches.size
        val index = (search.index + if (forward) 1 else -1 + size) % size
        mutableState.update { it.copy(search = search.copy(index = index), searchToken = it.searchToken + 1) }
    }

    fun closeSearch() = mutableState.update { it.copy(search = null) }

    // endregion

    // region Progress

    /**
     * Called by the content as the reader moves through the chapter.
     *
     * @param fraction how far into the chapter's text the top of the screen is, 0 to 1.
     * @param reachedEnd whether the end of the chapter is on screen.
     */
    fun onProgress(fraction: Float, reachedEnd: Boolean) {
        val chapter = state.value.chapter ?: return
        if (state.value.document == null) return
        mutableState.update { it.copy(progress = fraction) }

        if (fraction >= PRELOAD_THRESHOLD) preloadNextChapter()
        if (fraction >= DOWNLOAD_AHEAD_THRESHOLD) downloadNextChapters()

        if (incognitoMode) return
        saveJob?.cancel()
        saveJob = viewModelScope.launchNonCancellable {
            saveProgress(chapter, fraction, reachedEnd)
        }
    }

    private suspend fun saveProgress(chapter: Chapter, fraction: Float, reachedEnd: Boolean) {
        val completed = reachedEnd && !chapter.read
        val lastPageRead = (fraction * PROGRESS_SCALE).roundToLong().coerceIn(0, PROGRESS_SCALE)
        val updated = chapter.copy(
            read = chapter.read || reachedEnd,
            lastPageRead = if (reachedEnd) PROGRESS_SCALE else lastPageRead,
        )
        mutableState.update { if (it.chapter?.id == chapter.id) it.copy(chapter = updated) else it }
        chapterList = chapterList.map { if (it.id == chapter.id) updated else it }

        updateChapter.await(
            ChapterUpdate(id = chapter.id, read = updated.read, lastPageRead = updated.lastPageRead),
        )

        val sync = syncPreferences.getSyncTriggerOptions()
        val context = Injekt.get<Application>()
        if (completed) {
            onChapterCompleted(updated)
            if (syncPreferences.isSyncEnabled() && sync.syncOnChapterRead) SyncDataJob.startNow(context)
        }
    }

    private suspend fun onChapterCompleted(chapter: Chapter) {
        updateTrackChapterRead(chapter)
        deleteChapterIfNeeded(chapter)

        val markDuplicateAsRead = libraryPreferences.markDuplicateReadChapterAsRead().get()
            .contains(LibraryPreferences.MARK_DUPLICATE_CHAPTER_READ_EXISTING)
        if (!markDuplicateAsRead) return
        val duplicates = unfilteredChapterList
            .filter { !it.read && it.isRecognizedNumber && it.chapterNumber == chapter.chapterNumber }
            .map { ChapterUpdate(id = it.id, read = true) }
        updateChapter.awaitAll(duplicates)
    }

    private fun updateTrackChapterRead(chapter: Chapter) {
        if (incognitoMode || !trackPreferences.autoUpdateTrack().get()) return
        val manga = manga ?: return
        viewModelScope.launchNonCancellable {
            trackChapter.await(Injekt.get<Application>(), manga.id, chapter.chapterNumber)
        }
    }

    private fun deleteChapterIfNeeded(chapter: Chapter) {
        val removeAfterReadSlots = downloadPreferences.removeAfterReadSlots().get()
        if (removeAfterReadSlots == -1) return
        val position = chapterList.indexOfFirst { it.id == chapter.id }
        val toDelete = chapterList.getOrNull(position - removeAfterReadSlots)?.takeIf { it.read || it.id == chapter.id }
            ?: return
        val manga = manga ?: return
        // The duplicates marked read along with it, from the list loaded before they were (mihonapp/mihon#3030)
        val markDuplicateAsRead = libraryPreferences.markDuplicateReadChapterAsRead().get()
            .contains(LibraryPreferences.MARK_DUPLICATE_CHAPTER_READ_EXISTING)
        val duplicates = if (markDuplicateAsRead && toDelete.isRecognizedNumber) {
            unfilteredChapterList
                .filter { it.id != toDelete.id && it.isRecognizedNumber && it.chapterNumber == toDelete.chapterNumber }
                .map { it.copy(read = true) }
        } else {
            emptyList()
        }
        viewModelScope.launchNonCancellable {
            downloadManager.enqueueChaptersToDelete(listOf(toDelete) + duplicates, manga)
        }
    }

    private fun preloadNextChapter() {
        val next = state.value.nextChapter ?: return
        if (preloadedChapterId == next.id) return
        preloadedChapterId = next.id
        val manga = manga ?: return
        val source = source ?: return
        viewModelScope.launchIO {
            try {
                if (readerPreferences.appendNextChapter().get()) {
                    val document = textLoader.load(manga, next, source)
                    mutableState.update { if (it.nextChapter?.id == next.id) it.copy(nextDocument = document) else it }
                } else {
                    textLoader.preload(manga, next, source)
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                // The chapter still loads normally when it is opened.
                logcat(LogPriority.WARN, e) { "Failed to preload ${next.url}" }
            }
        }
    }

    private var downloadedAheadFrom: Long? = null

    private fun downloadNextChapters() {
        val amount = downloadPreferences.autoDownloadWhileReading().get()
        if (amount == 0) return
        val manga = manga ?: return
        val chapter = state.value.chapter ?: return
        val next = state.value.nextChapter ?: return
        if (downloadedAheadFrom == chapter.id) return
        downloadedAheadFrom = chapter.id
        viewModelScope.launchIO {
            // Only keep a run of downloads going: reading a chapter that is not downloaded does not start one.
            val source = source ?: return@launchIO
            val isCurrentDownloaded = downloadManager.isChapterDownloaded(
                chapter.name,
                chapter.scanlator,
                chapter.url,
                manga.ogTitle,
                source.id,
            )
            if (!isCurrentDownloaded) return@launchIO
            val toDownload = getNextChapters.await(manga.id, next.id).take(amount)
            downloadManager.downloadChapters(manga, toDownload)
        }
    }

    // endregion

    // region History

    private suspend fun recordChapterOpened(chapter: Chapter) {
        if (incognitoMode) return
        withNonCancellableContext {
            upsertHistory.await(HistoryUpdate(chapter.id, Date(), sessionReadDuration = 0L))
        }
    }

    suspend fun updateHistory() {
        if (incognitoMode) return
        val chapter = state.value.chapter ?: return
        val end = Date()
        val duration = readStartTime?.elapsedNow()?.inWholeMilliseconds ?: 0L
        readStartTime = null
        withNonCancellableContext {
            upsertHistory.await(HistoryUpdate(chapter.id, end, duration))
        }
    }

    fun restartReadTimer() {
        readStartTime = TimeSource.Monotonic.markNow()
    }

    fun onActivityFinish() {
        viewModelScope.launchNonCancellable { downloadManager.deletePendingChapters() }
    }

    // endregion

    // region Navigation

    private val navigationEvents = MutableSharedFlow<ReaderNavigation>(extraBufferCapacity = 4)
    val navigation = navigationEvents.asSharedFlow()

    /** Moves a screen forward or back, for volume keys and the keyboard. */
    fun navigate(direction: ReaderNavigation) {
        navigationEvents.tryEmit(direction)
    }

    /** Jumps to [fraction] of the chapter, from the progress slider. */
    fun seek(fraction: Float) {
        mutableState.update {
            it.copy(progress = fraction, restoreFraction = fraction, restoreToken = it.restoreToken + 1)
        }
    }

    // endregion

    // region Reading aloud

    fun toggleSpeech() {
        if (state.value.speaking) {
            stopSpeech()
            return
        }
        val document = state.value.document ?: return
        mutableState.update { it.copy(speaking = true, autoScrolling = false) }
        speakFrom(document, state.value.progress)
    }

    fun toggleAutoScroll() {
        if (state.value.speaking) stopSpeech()
        mutableState.update { it.copy(autoScrolling = !it.autoScrolling, menuVisible = false) }
    }

    /** Auto-scroll reached the end of the last chapter. */
    fun stopAutoScroll() = mutableState.update { it.copy(autoScrolling = false) }

    fun stopSpeech() {
        speech?.stop()
        mutableState.update { it.copy(speaking = false, speakingBlock = -1, speakingOffset = -1) }
    }

    private fun speakFrom(document: ChapterDocument, fraction: Float) {
        speechEngine().speak(
            document = document,
            from = document.blockIndexAt((fraction * document.length).toInt()),
            rate = readerPreferences.speechRate().get(),
            pitch = readerPreferences.speechPitch().get(),
            language = source?.lang?.takeIf { it.length in 2..3 || '-' in it },
            voice = readerPreferences.speechVoice().get(),
        )
    }

    private fun speechEngine(): ReaderSpeech {
        return speech ?: ReaderSpeech(
            context = Injekt.get<Application>(),
            onBlock = { index ->
                mutableState.update {
                    it.copy(speakingBlock = index, speakingOffset = it.document?.blocks?.getOrNull(index)?.start ?: -1)
                }
            },
            onOffset = { offset -> mutableState.update { it.copy(speakingOffset = offset) } },
            onFinished = { viewModelScope.launch { onSpeechFinished() } },
            onUnavailable = {
                viewModelScope.launch {
                    stopSpeech()
                    Injekt.get<Application>().toast(KMR.strings.reader_tts_unavailable)
                }
            },
            onInterrupted = { viewModelScope.launch { stopSpeech() } },
        ).also { speech = it }
    }

    /** The chapter has been read to its end: the next one opens and is read on, or reading stops at the last. */
    private suspend fun onSpeechFinished() {
        if (!state.value.speaking) return
        val current = state.value.chapter ?: return
        val next = state.value.nextChapter
        // The chapter was heard to its end, so it counts as read whether or not reading goes on (LNReader #2382)
        if (!incognitoMode) saveProgress(current, 1f, reachedEnd = true)
        if (next == null || !readerPreferences.speechContinue().get()) {
            stopSpeech()
            return
        }
        updateHistory()
        openChapter(next, startFraction = 0f, loaded = state.value.nextDocument, previousLoaded = state.value.document)
    }

    /** The voices reading aloud can use, for the settings; starts the engine the first time. */
    fun speechVoices(): List<android.speech.tts.Voice> = speechEngine().voices()

    override fun onCleared() {
        speech?.shutdown()
        speech = null
    }

    // endregion

    // region Menus and dialogs

    fun showMenus(visible: Boolean) {
        mutableState.update { it.copy(menuVisible = visible) }
    }

    fun toggleMenus() = showMenus(!state.value.menuVisible)

    fun openSettings() = mutableState.update { it.copy(dialog = Dialog.Settings, menuVisible = false) }

    fun openChapterList() = mutableState.update { it.copy(dialog = Dialog.ChapterList) }

    fun closeDialog() = mutableState.update { it.copy(dialog = null) }

    fun getChapters(): List<ReaderChapterItem> {
        val manga = manga ?: return emptyList()
        val current = state.value.chapter?.id
        val dateFormat = UiPreferences.dateFormat(uiPreferences.dateFormat().get())
        return chapterList.map { ReaderChapterItem(it, manga, it.id == current, dateFormat) }
    }

    fun toggleChapterBookmark() {
        val chapter = state.value.chapter ?: return
        toggleBookmark(chapter.id, !chapter.bookmark)
    }

    /** Sets the reading mode for this novel only; null goes back to the default from the settings. */
    fun setReadingMode(mode: ReaderPreferences.ReadingMode?) {
        val manga = state.value.manga ?: return
        val flags = ReaderPreferences.ReadingMode.toFlags(manga.viewerFlags, mode)
        mutableState.update { it.copy(manga = manga.copy(viewerFlags = flags)) }
        viewModelScope.launchNonCancellable {
            updateManga.await(MangaUpdate(id = manga.id, viewerFlags = flags))
        }
    }

    fun toggleBookmark(chapterId: Long, bookmarked: Boolean) {
        chapterList = chapterList.map { if (it.id == chapterId) it.copy(bookmark = bookmarked) else it }
        mutableState.update {
            if (it.chapter?.id == chapterId) {
                it.copy(chapter = it.chapter.copy(bookmark = bookmarked), bookmarked = bookmarked)
            } else {
                it
            }
        }
        viewModelScope.launchNonCancellable {
            updateChapter.await(ChapterUpdate(id = chapterId, bookmark = bookmarked))
        }
    }

    fun handleDownloadAction(chapter: Chapter, action: ChapterDownloadAction) {
        val manga = manga ?: return
        when (action) {
            ChapterDownloadAction.START -> {
                downloadManager.downloadChapters(manga, listOf(chapter))
                downloadManager.startDownloads()
            }
            ChapterDownloadAction.START_NOW -> viewModelScope.launch { downloadManager.startDownloadNow(chapter.id) }
            ChapterDownloadAction.CANCEL -> {
                val download = downloadManager.getQueuedDownloadOrNull(chapter.id) ?: return
                downloadManager.cancelQueuedDownloads(listOf(download))
            }
            ChapterDownloadAction.DELETE -> viewModelScope.launchNonCancellable {
                val source = source ?: return@launchNonCancellable
                downloadManager.deleteChapters(listOf(chapter), manga, source, ignoreCategoryExclusion = true)
            }
        }
    }

    fun getSource() = source as? HttpSource

    /** The novel's source language tag, which the text's hyphenation follows. */
    val sourceLanguage: String? get() = source?.lang

    fun getChapterUrl(): String? {
        val chapter = state.value.chapter ?: return null
        return try {
            getSource()?.getChapterUrl(chapter.toSChapter())
            // KMK -->
            // Throwable, not Exception: an Error from the extension (TODO(), a class missing from the app) would crash
            // the reader when sharing the chapter or opening it in WebView
        } catch (e: Throwable) {
            // KMK <--
            logcat(LogPriority.ERROR, e)
            null
        }
    }

    // endregion

    @Immutable
    data class State(
        val manga: Manga? = null,
        val chapter: Chapter? = null,
        val document: ChapterDocument? = null,
        /** The next chapter, parsed ahead so scroll mode can show it below this one. */
        val nextDocument: ChapterDocument? = null,
        /** The previous chapter, kept or fetched so scroll mode can show it above this one. */
        val previousDocument: ChapterDocument? = null,
        /** The in-chapter search while it is open; [searchToken] changes when the reader should show its match. */
        val search: ChapterSearch? = null,
        val searchToken: Int = 0,
        val isLoading: Boolean = true,
        val loadError: Throwable? = null,
        val initError: Throwable? = null,
        val previousChapter: Chapter? = null,
        val nextChapter: Chapter? = null,
        val bookmarked: Boolean = false,
        /** Which of the open chapter and its neighbours are downloaded, for the transition screens. */
        val downloadedChapterIds: Set<Long> = emptySet(),
        /** Fraction of the chapter's text above the top of the screen. */
        val progress: Float = 0f,
        /** Where the content should scroll to when [restoreToken] changes. */
        val restoreFraction: Float = 0f,
        val restoreToken: Int = 0,
        /**
         * Changes each time a chapter is opened other than by scrolling into it; [openDirection] is the side it
         * comes in from (1 next, -1 previous, 0 in place).
         */
        val openCount: Int = 0,
        val openDirection: Int = 0,
        val menuVisible: Boolean = false,
        /**
         * Whether the chapter is being read aloud, the index of the block being spoken and the offset in the
         * chapter's text of the word being spoken, or -1.
         */
        val speaking: Boolean = false,
        val speakingBlock: Int = -1,
        val speakingOffset: Int = -1,
        /** Auto-scroll is on; it waits while the menus are open or the chapter is read aloud. */
        val autoScrolling: Boolean = false,
        val dialog: Dialog? = null,
    )

    sealed interface Dialog {
        data object Settings : Dialog
        data object ChapterList : Dialog
    }

    companion object {
        /** [Chapter.lastPageRead] holds progress in parts per this many. */
        const val PROGRESS_SCALE = 100_000L

        private const val PRELOAD_THRESHOLD = 0.5f
        private const val DOWNLOAD_AHEAD_THRESHOLD = 0.25f
    }
}
