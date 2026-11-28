package eu.kanade.tachiyomi.ui.reader.text

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import eu.kanade.presentation.reader.ChapterTransition
import tachiyomi.domain.chapter.model.Chapter

/** One match of the in-chapter search: a range of a paragraph's text. */
@Immutable
data class SearchMatch(val block: Int, val range: IntRange)

/** The in-chapter search: its matches in the open chapter and which one is current. */
@Immutable
data class ChapterSearch(val query: String, val matches: List<SearchMatch>, val index: Int) {
    val current: SearchMatch? get() = matches.getOrNull(index)

    /** Matches by paragraph, for drawing. */
    val byBlock: Map<Int, List<IntRange>> = matches.groupBy({ it.block }, { it.range })

    companion object {
        /** Case-insensitive matches of [query] in [document]'s paragraphs; LNReader asks for two characters. */
        fun find(document: ChapterDocument, query: String): ChapterSearch {
            val needle = query.trim()
            if (needle.length < MIN_QUERY) return ChapterSearch(query, emptyList(), 0)
            val matches = mutableListOf<SearchMatch>()
            document.blocks.forEachIndexed { index, block ->
                if (block !is TextBlock.Paragraph) return@forEachIndexed
                var from = 0
                val text = block.text.text
                while (true) {
                    val at = text.indexOf(needle, from, ignoreCase = true)
                    if (at < 0) break
                    matches += SearchMatch(index, at until at + needle.length)
                    from = at + needle.length
                }
            }
            return ChapterSearch(query, matches, 0)
        }

        const val MIN_QUERY = 2
    }
}

/** A paragraph's text as the reader draws and lays it out: its own text, with bionic reading when on. */
fun TextBlock.Paragraph.laidOutText(style: ReaderTextStyle): AnnotatedString =
    if (style.bionic && kind != TextBlock.Kind.PREFORMATTED) TextDecorations.bionic(text) else text

@Composable
internal fun rememberDisplayText(
    block: TextBlock.Paragraph,
    style: ReaderTextStyle,
    matches: List<IntRange>?,
    active: IntRange?,
): AnnotatedString {
    val base = remember(block.text, block.kind, style.bionic) { block.laidOutText(style) }
    if (matches.isNullOrEmpty()) return base
    val color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
    val activeColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
    return remember(base, matches, active, color, activeColor) {
        TextDecorations.highlight(base, matches, active, color, activeColor)
    }
}

@Composable
internal fun BlockContent(
    block: TextBlock,
    style: ReaderTextStyle,
    modifier: Modifier = Modifier,
    speaking: Boolean = false,
    matches: List<IntRange>? = null,
    activeMatch: IntRange? = null,
) {
    when (block) {
        is TextBlock.Paragraph -> Text(
            text = rememberDisplayText(block, style, matches, activeMatch),
            style = style.forKind(block.kind),
            modifier = modifier
                .fillMaxWidth()
                .then(if (speaking) Modifier.speakingShade(style) else Modifier),
        )
        is TextBlock.Image -> if (style.showImages) {
            // Scaled down to the column width but never up, so a small image stays its own size.
            Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                ZoomableImageLink(block) { open ->
                    AsyncImage(
                        model = block.url,
                        contentDescription = block.description,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.clickable(onClick = open),
                    )
                }
            }
        }
        is TextBlock.Rule -> HorizontalDivider(
            modifier = modifier
                .padding(horizontal = 64.dp)
                .padding(vertical = RULE_HEIGHT / 2),
            color = style.foreground.copy(alpha = 0.4f),
        )
    }
}

internal fun Modifier.speakingShade(style: ReaderTextStyle): Modifier = drawBehind {
    drawRoundRect(
        color = style.foreground.copy(alpha = SPEAKING_ALPHA),
        topLeft = Offset(-SPEAKING_INSET.toPx(), 0f),
        size = Size(size.width + SPEAKING_INSET.toPx() * 2, size.height),
        cornerRadius = CornerRadius(SPEAKING_INSET.toPx()),
    )
}

/** An image that opens full screen, to zoom into, as LNReader's image modal does. */
@Composable
internal fun ZoomableImageLink(block: TextBlock.Image, content: @Composable (open: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val claims = LocalTapClaims.current
    content {
        claims.claim()
        open = true
    }
    if (open) ImageViewer(block) { open = false }
}

@Composable
private fun ImageViewer(block: TextBlock.Image, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.9f))
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            scale = if (scale > 1f) 1f else 2.5f
                            offset = Offset.Zero
                        },
                        onTap = { onDismiss() },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = block.url,
                contentDescription = block.description,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
        }
    }
}

/**
 * The transition screen at a chapter's edge: the chapter being left and the one ahead. [title] is the chapter
 * title shown below it, at the start of a chapter.
 */
@Composable
internal fun ChapterBoundary(
    style: ReaderTextStyle,
    current: Chapter,
    title: String?,
    neighbour: Chapter?,
    onClick: () -> Unit,
    atStart: Boolean,
    modifier: Modifier = Modifier,
) {
    val downloaded = LocalDownloadedChapters.current
    DisableSelection {
        Column(
            modifier = modifier.padding(horizontal = style.horizontalPadding, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            ChapterTransition(
                isNext = !atStart,
                current = current,
                target = neighbour,
                currentDownloaded = current.id in downloaded,
                targetDownloaded = neighbour != null && neighbour.id in downloaded,
                contentColor = style.foreground,
                onOpenTarget = onClick,
            )
            if (title != null) {
                Spacer(Modifier.height(32.dp))
                Text(text = title, style = style.heading, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Ids of the chapters around the open one that are downloaded, for the transition screens. */
val LocalDownloadedChapters = compositionLocalOf { emptySet<Long>() }

internal val RULE_HEIGHT = 32.dp

/** The shade behind the paragraph being read aloud, reaching a little past the text on either side. */
internal const val SPEAKING_ALPHA = 0.08f
internal val SPEAKING_INSET = 6.dp

private const val MAX_ZOOM = 6f
