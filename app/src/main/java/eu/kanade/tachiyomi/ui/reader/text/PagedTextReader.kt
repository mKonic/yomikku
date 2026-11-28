package eu.kanade.tachiyomi.ui.reader.text

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.model.Chapter
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/**
 * The chapter in paged mode: pages laid out to the screen, turned sideways, with a page for each neighbouring
 * chapter at either end. As in LNReader, a tap on the left or right third turns the page and one in the middle
 * shows the menus.
 */
@Composable
fun PagedTextReader(
    document: ChapterDocument,
    style: ReaderTextStyle,
    chapter: Chapter,
    previousChapter: Chapter?,
    nextChapter: Chapter?,
    restoreToken: Int,
    restoreFraction: Float,
    navigation: Flow<ReaderNavigation>,
    animatePages: Boolean,
    selection: State<Boolean>,
    onProgress: (fraction: Float, reachedEnd: Boolean) -> Unit,
    onPageChange: (page: Int, pages: Int) -> Unit,
    onToggleMenus: () -> Unit,
    /** Turning back past the first page: the previous chapter opens at its end. */
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    search: ChapterSearch? = null,
    searchToken: Int = 0,
    speakingBlock: Int = -1,
    speakingOffset: Int = -1,
    autoScrollSpeed: Int = 0,
    onAutoScrollEnd: () -> Unit = {},
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val currentOnAutoScrollEnd by rememberUpdatedState(onAutoScrollEnd)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val currentOnPageChange by rememberUpdatedState(onPageChange)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(style.background),
    ) {
        val width = with(density) { (maxWidth - style.horizontalPadding * 2).roundToPx() }
        val height = with(density) { (maxHeight - style.verticalPadding * 2).roundToPx() }
        val paragraphSpacing = with(density) { style.paragraphSpacing.toPx() }
        val ruleHeight = with(density) { RULE_HEIGHT.toPx() }

        val pages by produceState<List<TextPage>?>(null, document, style, width, height) {
            value = null
            value = withContext(Dispatchers.Default) {
                TextPaginator.paginate(document, style, measurer, width, height, paragraphSpacing, ruleHeight)
            }
        }
        val laidOut = pages ?: return@BoxWithConstraints

        // Page 0 leads to the previous chapter and the last page to the next one.
        val pagerState = rememberPagerState(
            initialPage = 1 + laidOut.pageAt(restoreFraction, document),
            pageCount = { laidOut.size + 2 },
        )
        val scope = rememberCoroutineScope()
        // Turning past a transition page into another chapter ticks, as the pull does in scroll mode.
        val haptics = LocalHapticFeedback.current
        val toNextChapter = {
            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            onNextChapter()
        }
        val toPreviousChapter = {
            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            onPreviousChapter()
        }
        val turn: suspend (Boolean) -> Unit = { forward ->
            pagerState.turn(forward, animatePages, toPreviousChapter, toNextChapter)
        }

        LaunchedEffect(restoreToken) {
            val target = 1 + laidOut.pageAt(restoreFraction, document)
            if (pagerState.currentPage != target) pagerState.scrollToPage(target)
        }

        LaunchedEffect(pagerState, laidOut) {
            snapshotFlow { pagerState.settledPage }
                .distinctUntilChanged()
                .collectLatest { index ->
                    val contentIndex = (index - 1).coerceIn(0, (laidOut.size - 1).coerceAtLeast(0))
                    currentOnPageChange(contentIndex, laidOut.size)
                    val page = laidOut.getOrNull(contentIndex) ?: return@collectLatest
                    val fraction = if (document.length == 0) 0f else page.startOffset.toFloat() / document.length
                    currentOnProgress(fraction, index >= laidOut.size)
                }
        }

        // Reading aloud turns to the page with the word being spoken.
        LaunchedEffect(speakingOffset, laidOut) {
            if (speakingOffset < 0) return@LaunchedEffect
            val target = 1 + laidOut.indexOfLast { it.startOffset <= speakingOffset }.coerceAtLeast(0)
            if (pagerState.currentPage != target) pagerState.animateScrollToPage(target)
        }

        LaunchedEffect(searchToken, laidOut) {
            val match = search?.current ?: return@LaunchedEffect
            val block = document.blocks.getOrNull(match.block) ?: return@LaunchedEffect
            val offset = block.start + match.range.first
            val target = 1 + laidOut.indexOfLast { it.startOffset <= offset }.coerceAtLeast(0)
            if (pagerState.currentPage != target) pagerState.scrollToPage(target)
        }

        LaunchedEffect(navigation, pagerState) {
            navigation.collect { direction ->
                when (direction) {
                    ReaderNavigation.TOP -> pagerState.scrollToPage(1)
                    else -> turn(direction == ReaderNavigation.FORWARD)
                }
            }
        }

        // Auto-scroll in pages: a turn every so often, the faster the speed the sooner.
        LaunchedEffect(autoScrollSpeed, pagerState, laidOut) {
            if (autoScrollSpeed <= 0) return@LaunchedEffect
            while (true) {
                delay(autoTurnInterval(autoScrollSpeed))
                if (pagerState.isScrollInProgress) continue
                if (pagerState.currentPage >= laidOut.size && nextChapter == null) {
                    currentOnAutoScrollEnd()
                    return@LaunchedEffect
                }
                turn(true)
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .readerGestures(
                    horizontal = true,
                    // The pager has nothing past the transition pages, so a swipe on one opens the chapter
                    // beyond it, as a page turn would. The settled page is where the swipe started.
                    swipeEnabled = true,
                    pageSwipe = true,
                    ignoreScrolling = autoScrollSpeed > 0,
                    isScrolling = { pagerState.isScrollInProgress },
                    selection = selection,
                    claims = LocalTapClaims.current,
                    onTap = { zone ->
                        when (zone) {
                            TapZone.MENU -> onToggleMenus()
                            else -> scope.launch { turn(zone == TapZone.NEXT) }
                        }
                    },
                    onSwipe = { next ->
                        val page = pagerState.settledPage
                        when {
                            next && page == pagerState.pageCount - 1 -> toNextChapter()
                            !next && page == 0 -> toPreviousChapter()
                        }
                    },
                ),
            key = { it },
        ) { index ->
            when (index) {
                0 -> ChapterBoundary(
                    style = style,
                    current = chapter,
                    title = chapter.name,
                    neighbour = previousChapter,
                    onClick = onPreviousChapter,
                    atStart = true,
                    modifier = Modifier.fillMaxSize(),
                )
                laidOut.size + 1 -> ChapterBoundary(
                    style = style,
                    current = chapter,
                    title = null,
                    neighbour = nextChapter,
                    onClick = onNextChapter,
                    atStart = false,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> TextPageContent(
                    page = laidOut[index - 1],
                    document = document,
                    style = style,
                    speakingBlock = speakingBlock,
                    search = search,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = style.horizontalPadding, vertical = style.verticalPadding),
                )
            }
        }
    }
}

private suspend fun PagerState.turn(forward: Boolean, animate: Boolean, onPrevious: () -> Unit, onNext: () -> Unit) {
    val target = currentPage + if (forward) 1 else -1
    when {
        forward && currentPage == pageCount - 1 -> onNext()
        !forward && currentPage == 0 -> onPrevious()
        animate -> animateScrollToPage(target)
        else -> scrollToPage(target)
    }
}

private fun List<TextPage>.pageAt(fraction: Float, document: ChapterDocument): Int {
    if (isEmpty()) return 0
    val offset = (fraction * document.length).toInt()
    return (indexOfLast { it.startOffset <= offset }).coerceIn(0, lastIndex)
}

/**
 * One page, as real text so it can be selected: each slice of a paragraph is the whole paragraph laid out at the
 * page width, shifted up to the slice's first line and clipped to its lines, so line breaks match the
 * pagination exactly.
 */
@Composable
private fun TextPageContent(
    page: TextPage,
    document: ChapterDocument,
    style: ReaderTextStyle,
    speakingBlock: Int,
    search: ChapterSearch?,
    modifier: Modifier = Modifier,
) {
    val image = page.items.singleOrNull() as? PageItem.Image
    if (image != null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            ZoomableImageLink(image.block) { open ->
                AsyncImage(
                    model = image.block.url,
                    contentDescription = image.block.description,
                    // Inside: a small image, like an icon, stays its own size instead of filling the page.
                    contentScale = ContentScale.Inside,
                    modifier = Modifier.fillMaxSize().clickable(onClick = open),
                )
            }
        }
        return
    }
    Box(modifier) {
        page.items.forEach { item ->
            when (item) {
                is PageItem.Lines -> {
                    val block = document.blocks[item.block] as TextBlock.Paragraph
                    val top = item.top.roundToInt()
                    val sliceHeight = item.height.roundToInt()
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(0, item.y.roundToInt()) }
                            .fillMaxWidth()
                            .layout { measurable, constraints ->
                                val placeable = measurable.measure(constraints.copy(minHeight = 0))
                                layout(placeable.width, sliceHeight) { placeable.place(0, 0) }
                            }
                            .then(if (item.block == speakingBlock) Modifier.speakingShade(style) else Modifier)
                            .clipToBounds(),
                    ) {
                        Text(
                            text = rememberDisplayText(
                                block = block,
                                style = style,
                                matches = search?.byBlock?.get(item.block),
                                active = search?.current?.takeIf { it.block == item.block }?.range,
                            ),
                            style = style.forKind(block.kind),
                            modifier = Modifier
                                .fillMaxWidth()
                                .layout { measurable, constraints ->
                                    val placeable = measurable.measure(
                                        constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity),
                                    )
                                    layout(placeable.width, sliceHeight) { placeable.place(0, -top) }
                                },
                        )
                    }
                }
                is PageItem.Rule -> HorizontalDivider(
                    modifier = Modifier
                        .offset { IntOffset(0, item.y.roundToInt()) }
                        .height(RULE_HEIGHT)
                        .padding(horizontal = 64.dp)
                        .wrapCenter(),
                    color = style.foreground.copy(alpha = 0.4f),
                )
                is PageItem.Image -> Unit
            }
        }
    }
}

/** Puts a thin child in the vertical middle of the space it is given. */
private fun Modifier.wrapCenter(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0))
    val height = constraints.maxHeight.takeIf { it != Constraints.Infinity } ?: placeable.height
    layout(placeable.width, height) { placeable.place(0, (height - placeable.height) / 2) }
}

/** Time on a page in paged mode: a minute at the slowest speed, three seconds less for each step faster. */
private fun autoTurnInterval(speed: Int) = (63 - speed * 3).coerceAtLeast(3).seconds
