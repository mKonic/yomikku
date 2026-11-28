package eu.kanade.tachiyomi.ui.reader.text

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** A request to move through the chapter: a screen forward or back (volume keys, keyboard), or to its start. */
enum class ReaderNavigation { FORWARD, BACKWARD, TOP }

/**
 * Taps that something in the text answered itself, a link or an image, so they don't also turn the page or open the
 * menus. Selection consumes every release, so whether a release was consumed can't tell them apart.
 */
class TapClaims {
    internal var claimedAt = -1L
        private set

    fun claim() {
        claimedAt = SystemClock.uptimeMillis()
    }
}

/** The reader's [TapClaims], for links and images inside the text. */
val LocalTapClaims = staticCompositionLocalOf { TapClaims() }

/** Where a tap landed: the previous or next screen's third, or the middle, which shows the menus. */
enum class TapZone { PREVIOUS, MENU, NEXT }

/**
 * The reader's touch handling, as LNReader's: a tap goes to [onTap] with the third of the screen it landed in
 * ([horizontal] splits left to right, otherwise top to bottom), and a long horizontal swipe to [onSwipe] (true for
 * the next chapter) when [swipeEnabled]. Scroll mode's chapter swipe is LNReader's: 180 dp, starting on the half the
 * swipe heads away from. [pageSwipe] is a page turn's swipe instead, short and from anywhere.
 *
 * Gestures are watched on their way down without being consumed, so the list or pager under them still scrolls.
 * What is not a tap: a touch that stopped a fling ([isScrolling] at the moment of touch, as a browser treats it), a
 * touch while the selection toolbar is up (it only dismisses the selection), a long press, a drag, and a tap a link
 * or image [claims]. [ignoreScrolling] is for auto-scroll, where the text is always moving and a tap must still
 * reach the menus.
 */
@Composable
fun Modifier.readerGestures(
    horizontal: Boolean,
    swipeEnabled: Boolean,
    pageSwipe: Boolean = false,
    ignoreScrolling: Boolean,
    isScrolling: () -> Boolean,
    selection: State<Boolean>,
    claims: TapClaims,
    onTap: (TapZone) -> Unit,
    onSwipe: (next: Boolean) -> Unit,
): Modifier {
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnSwipe by rememberUpdatedState(onSwipe)
    val currentIsScrolling by rememberUpdatedState(isScrolling)
    return pointerInput(horizontal, swipeEnabled, pageSwipe, ignoreScrolling, selection, claims) {
        val swipeDistance = (if (pageSwipe) PAGE_SWIPE_DISTANCE else SWIPE_DISTANCE).toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val stoppedScroll = !ignoreScrolling && currentIsScrolling()
            val dismissedSelection = selection.value
            var multiTouch = false
            var last = down
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.size > 1) multiTouch = true
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                last = change
                if (!change.pressed) break
            }
            if (last.pressed || multiTouch || stoppedScroll || dismissedSelection) return@awaitEachGesture

            val delta = last.position - down.position
            val duration = last.uptimeMillis - down.uptimeMillis
            if (delta.getDistance() < viewConfiguration.touchSlop && duration < viewConfiguration.longPressTimeoutMillis) {
                // The same release, once the content has seen it: a link or image that answered it claimed it.
                awaitPointerEvent(PointerEventPass.Main)
                if (claims.claimedAt < down.uptimeMillis) currentOnTap(zoneOf(last.position, size, horizontal))
                return@awaitEachGesture
            }
            if (swipeEnabled && abs(delta.x) > swipeDistance && abs(delta.x) > abs(delta.y) * 2) {
                val half = size.width / 2f
                when {
                    delta.x < 0 && (pageSwipe || down.position.x >= half) -> currentOnSwipe(true)
                    delta.x > 0 && (pageSwipe || down.position.x <= half) -> currentOnSwipe(false)
                }
            }
        }
    }
}

private fun zoneOf(position: Offset, size: IntSize, horizontal: Boolean): TapZone {
    val (along, length) = if (horizontal) position.x to size.width else position.y to size.height
    return when {
        along < length * 0.33f -> TapZone.PREVIOUS
        along > length * 0.66f -> TapZone.NEXT
        else -> TapZone.MENU
    }
}

/** LNReader's 180 CSS pixels, which are dp. */
private val SWIPE_DISTANCE = 180.dp

/** A page turn's swipe, about what the pager itself needs to move on a page. */
private val PAGE_SWIPE_DISTANCE = 48.dp
