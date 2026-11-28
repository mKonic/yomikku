package eu.kanade.tachiyomi.ui.reader.text

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tachiyomi.domain.chapter.model.Chapter
import kotlin.time.Duration.Companion.milliseconds

/**
 * Where everything sits in scroll mode's one list. With continuous scrolling the chapters either side are part of
 * it: the previous one above, the next one below, so reading runs on in both directions.
 *
 * Items are keyed by chapter, and the item between two chapters by the later one, so when a neighbour is added or
 * dropped, or the open chapter changes, the list keeps the item on screen where it was.
 */
@Immutable
private class ScrollLayout(
    val previous: ChapterDocument?,
    val current: ChapterDocument,
    val next: ChapterDocument?,
) {
    /** The transition between the previous chapter (or nothing) and this one, followed by this chapter's title. */
    val boundary = if (previous != null) previous.blocks.size + 1 else 0
    val title = boundary + 1
    val currentFirst = boundary + 2

    /** The item after this chapter's last block: its footer, or the transition into the appended next chapter. */
    val currentEnd = currentFirst + current.blocks.size

    /** The appended next chapter's first block, after the transition and its title. */
    val nextFirst = currentEnd + 2
}

/**
 * The chapter in scroll mode: one long column of paragraphs, with the neighbouring chapters at either end.
 */
@Composable
fun ScrollTextReader(
    document: ChapterDocument,
    style: ReaderTextStyle,
    chapter: Chapter,
    previousChapter: Chapter?,
    nextChapter: Chapter?,
    restoreToken: Int,
    restoreFraction: Float,
    navigation: Flow<ReaderNavigation>,
    tapToScroll: Boolean,
    swipeBetweenChapters: Boolean,
    selection: State<Boolean>,
    onProgress: (fraction: Float, reachedEnd: Boolean) -> Unit,
    onToggleMenus: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    previousDocument: ChapterDocument? = null,
    nextDocument: ChapterDocument? = null,
    onContinueToNext: (fraction: Float) -> Unit = {},
    onContinueToPrevious: (fraction: Float) -> Unit = {},
    onNearStart: () -> Unit = {},
    /** Continuous scrolling; off, pulling past an end opens the neighbouring chapter instead. */
    continuous: Boolean = false,
    /** Pulled past the end: the next chapter, at its first line of text. */
    onPullNext: () -> Unit = {},
    /** Pulled past the start: the previous chapter, at its end. */
    onPullPrevious: () -> Unit = {},
    search: ChapterSearch? = null,
    searchToken: Int = 0,
    speakingBlock: Int = -1,
    autoScrollSpeed: Int = 0,
    onAutoScrollEnd: () -> Unit = {},
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val layout = remember(previousDocument, document, nextDocument) {
        ScrollLayout(previousDocument.takeIf { previousChapter != null }, document, nextDocument)
    }
    val currentLayout by rememberUpdatedState(layout)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val currentOnContinue by rememberUpdatedState(onContinueToNext)
    val currentOnContinueBack by rememberUpdatedState(onContinueToPrevious)
    val currentOnNearStart by rememberUpdatedState(onNearStart)

    // Opening a chapter, or seeking: a chapter opened at its start shows its header with the title. Moving between
    // chapters by scrolling changes neither token nor position, as the text on screen is already right.
    LaunchedEffect(restoreToken) {
        val at = currentLayout
        if (restoreFraction <= 0f) {
            listState.scrollToItem(at.boundary)
            return@LaunchedEffect
        }
        val offset = (restoreFraction * document.length).toInt()
        // Just past zero (pulled into from the chapter before): the title at the top, the transition above it.
        if (offset == 0) {
            listState.scrollToItem(at.title)
            return@LaunchedEffect
        }
        val blockIndex = document.blockIndexAt(offset)
        listState.scrollToItem(at.currentFirst + blockIndex)
        val block = document.blocks.getOrNull(blockIndex) ?: return@LaunchedEffect
        val within = ((offset - block.start).toFloat() / block.length).coerceIn(0f, 1f)
        val size = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: return@LaunchedEffect
        if (within > 0f) listState.scrollBy(within * size)
    }

    LaunchedEffect(listState, layout) {
        snapshotFlow { listState.readingPosition(layout.current, layout.currentFirst) }
            .distinctUntilChanged()
            .collectLatest { (fraction, reachedEnd) -> currentOnProgress(fraction, reachedEnd) }
    }

    // Reading on into the next chapter makes it the open one, at the same place.
    LaunchedEffect(listState, layout) {
        val next = layout.next ?: return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex >= layout.nextFirst }.filter { it }.first()
        currentOnContinue(listState.readingPosition(next, layout.nextFirst).first)
    }

    // And reading back up into the previous one makes that the open one.
    LaunchedEffect(listState, layout) {
        val previous = layout.previous ?: return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex < layout.boundary }.filter { it }.first()
        currentOnContinueBack(listState.readingPosition(previous, firstItem = 1).first)
    }

    // Back at the top of the chapter, scrolling up asks for the previous chapter to be put above.
    LaunchedEffect(listState, layout) {
        if (layout.previous != null || previousChapter == null) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex <= layout.boundary && listState.lastScrolledBackward }
            .filter { it }
            .first()
        currentOnNearStart()
    }
    val pullAtTop = remember(listState) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 0f && !listState.canScrollBackward) currentOnNearStart()
                return Offset.Zero
            }
        }
    }

    val haptics = LocalHapticFeedback.current
    val currentOnPullNext by rememberUpdatedState(onPullNext)
    val currentOnPullPrevious by rememberUpdatedState(onPullPrevious)
    val hasNext by rememberUpdatedState(nextChapter != null)
    val hasPrevious by rememberUpdatedState(previousChapter != null)
    val chapterPull = remember(listState, haptics, density) {
        ChapterPull(
            threshold = with(density) { PULL_THRESHOLD.toPx() },
            haptics = haptics,
            canScrollForward = { listState.canScrollForward },
            canScrollBackward = { listState.canScrollBackward },
            hasNext = { hasNext },
            hasPrevious = { hasPrevious },
            onNext = { currentOnPullNext() },
            onPrevious = { currentOnPullPrevious() },
        )
    }
    LaunchedEffect(chapter.id) { chapterPull.reset() }

    // Reading aloud keeps the paragraph being spoken on screen, moving only when it is not all there already.
    LaunchedEffect(speakingBlock) {
        if (speakingBlock < 0) return@LaunchedEffect
        val item = currentLayout.currentFirst + speakingBlock
        val info = listState.layoutInfo
        val shown = info.visibleItemsInfo.firstOrNull { it.index == item }
        val fits = shown != null && shown.offset >= info.viewportStartOffset &&
            shown.offset + shown.size <= info.viewportEndOffset
        if (!fits) listState.animateScrollToItem(item)
    }

    // The current search match is brought a third of the way down the screen.
    LaunchedEffect(searchToken) {
        val match = search?.current ?: return@LaunchedEffect
        val block = document.blocks.getOrNull(match.block) as? TextBlock.Paragraph ?: return@LaunchedEffect
        val item = currentLayout.currentFirst + match.block
        listState.scrollToItem(item)
        val size = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == item }?.size ?: return@LaunchedEffect
        val viewport = listState.layoutInfo.let { it.viewportEndOffset - it.viewportStartOffset }
        val within = match.range.first.toFloat() / block.text.length.coerceAtLeast(1) * size
        listState.scrollBy(within - viewport / 3f)
    }

    // Auto-scroll moves the text a little every frame. A finger on it takes over, and it carries on once the
    // text comes to rest; at the end it opens the next chapter, or stops after the last.
    val currentOnNext by rememberUpdatedState(onNextChapter)
    val currentOnAutoScrollEnd by rememberUpdatedState(onAutoScrollEnd)
    val hasNextChapter = nextChapter != null
    val autoScrolling = autoScrollSpeed > 0
    LaunchedEffect(autoScrollSpeed, listState, document) {
        if (autoScrollSpeed <= 0) return@LaunchedEffect
        val pxPerSecond = with(density) { (autoScrollSpeed * AUTO_SCROLL_DP_PER_STEP).dp.toPx() }
        while (true) {
            snapshotFlow { listState.isScrollInProgress }.first { !it }
            if (!listState.canScrollForward) {
                if (hasNextChapter) currentOnNext() else currentOnAutoScrollEnd()
                return@LaunchedEffect
            }
            try {
                listState.scroll {
                    var last = withFrameNanos { it }
                    while (listState.canScrollForward) {
                        val now = withFrameNanos { it }
                        scrollBy(pxPerSecond * (now - last) / 1_000_000_000f)
                        last = now
                    }
                }
            } catch (e: CancellationException) {
                // A drag interrupted the scroll; only a cancelled effect ends the loop. The gesture can keep
                // the scroll to itself a little past the end of the drag, so wait before taking it back, or
                // this would retry without ever yielding the thread.
                currentCoroutineContext().ensureActive()
                delay(AUTO_SCROLL_RESUME_DELAY)
            }
        }
    }

    LaunchedEffect(navigation) {
        navigation.collect { direction ->
            when (direction) {
                ReaderNavigation.TOP -> listState.animateScrollToItem(currentLayout.boundary)
                else -> listState.animateScrollBy(listState.screenScroll(direction == ReaderNavigation.FORWARD))
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(style.background)
            .nestedScroll(if (continuous) pullAtTop else chapterPull)
            .readerGestures(
                horizontal = false,
                swipeEnabled = swipeBetweenChapters,
                ignoreScrolling = autoScrolling,
                isScrolling = { listState.isScrollInProgress },
                selection = selection,
                claims = LocalTapClaims.current,
                onTap = { zone ->
                    when {
                        zone == TapZone.MENU || !tapToScroll -> onToggleMenus()
                        else -> scope.launch {
                            listState.animateScrollBy(listState.screenScroll(zone == TapZone.NEXT))
                        }
                    }
                },
                onSwipe = { next -> if (next) onNextChapter() else onPreviousChapter() },
            ),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = if (continuous) 0f else chapterPull.offset },
            contentPadding = PaddingValues(horizontal = style.horizontalPadding, vertical = style.verticalPadding),
        ) {
            val previous = layout.previous
            if (previous != null && previousChapter != null) {
                item(key = "title-${previousChapter.id}") { ChapterTitle(previousChapter.name, style) }
                itemsIndexed(previous.blocks, key = { index, _ -> "${previousChapter.id}-$index" }) { _, block ->
                    BlockContent(block, style, Modifier.padding(bottom = style.paragraphSpacing))
                }
                item(key = "before-${chapter.id}") {
                    ChapterBoundary(
                        style = style,
                        current = previousChapter,
                        title = null,
                        neighbour = chapter,
                        onClick = {},
                        atStart = false,
                    )
                }
            } else {
                item(key = "before-${chapter.id}") {
                    ChapterBoundary(
                        style = style,
                        current = chapter,
                        title = null,
                        neighbour = previousChapter,
                        onClick = onPreviousChapter,
                        atStart = true,
                    )
                }
            }
            item(key = "title-${chapter.id}") { ChapterTitle(chapter.name, style) }
            itemsIndexed(document.blocks, key = { index, _ -> "${chapter.id}-$index" }) { index, block ->
                BlockContent(
                    block = block,
                    style = style,
                    modifier = Modifier.padding(bottom = style.paragraphSpacing),
                    speaking = index == speakingBlock,
                    matches = search?.byBlock?.get(index),
                    activeMatch = search?.current?.takeIf { it.block == index }?.range,
                )
            }
            val next = layout.next
            item(key = "before-${nextChapter?.id ?: "end"}") {
                ChapterBoundary(
                    style = style,
                    current = chapter,
                    title = null,
                    neighbour = nextChapter,
                    onClick = onNextChapter,
                    atStart = false,
                )
            }
            if (next != null && nextChapter != null) {
                item(key = "title-${nextChapter.id}") { ChapterTitle(nextChapter.name, style) }
                itemsIndexed(next.blocks, key = { index, _ -> "${nextChapter.id}-$index" }) { _, block ->
                    BlockContent(block, style, Modifier.padding(bottom = style.paragraphSpacing))
                }
            }
        }
    }
}

/** How far past the end of the chapter the finger has to keep going to open the next one. */
private val PULL_THRESHOLD = 96.dp

/** LNReader scrolls three quarters of the screen for a tap or a volume key, so a line or two stays in view. */
private fun LazyListState.screenScroll(forward: Boolean): Float {
    val viewport = layoutInfo.let { it.viewportEndOffset - it.viewportStartOffset }
    val distance = viewport * SCREEN_SCROLL_FRACTION
    return if (forward) distance else -distance
}

/**
 * Fraction of [document] above the top of the screen, and whether its end is visible. [firstItem] is the index of
 * its first block in the list.
 */
private fun LazyListState.readingPosition(document: ChapterDocument, firstItem: Int): Pair<Float, Boolean> {
    val info = layoutInfo
    val endIndex = firstItem + document.blocks.size
    val reachedEnd = info.visibleItemsInfo.any { it.index >= endIndex }
    if (document.length == 0) return 0f to reachedEnd
    val first = info.visibleItemsInfo.firstOrNull() ?: return 0f to reachedEnd
    val block = document.blocks.getOrNull(first.index - firstItem)
        ?: return (if (first.index < firstItem) 0f else 1f) to reachedEnd
    val within = if (first.size > 0) (firstVisibleItemScrollOffset.toFloat() / first.size).coerceIn(0f, 1f) else 0f
    val offset = block.start + within * block.length
    return (offset / document.length).coerceIn(0f, 1f) to reachedEnd
}

private const val SCREEN_SCROLL_FRACTION = 0.75f

/** Auto-scroll speed in scroll mode: this many dp a second for each step of the speed setting. */
private const val AUTO_SCROLL_DP_PER_STEP = 4

/** How long auto-scroll waits after a drag before it moves the text again. */
private val AUTO_SCROLL_RESUME_DELAY = 600.milliseconds

/** A chapter's title in scroll mode, its own item so a chapter can open with it at the top of the screen. */
@Composable
private fun ChapterTitle(name: String, style: ReaderTextStyle) {
    DisableSelection {
        Text(
            text = name,
            style = style.heading,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 32.dp),
        )
    }
}
