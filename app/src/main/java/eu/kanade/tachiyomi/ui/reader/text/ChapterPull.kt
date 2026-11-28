package eu.kanade.tachiyomi.ui.reader.text

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs

/**
 * Pulling past either end of a chapter to open the neighbouring one, for scroll mode without continuous scrolling.
 *
 * Once the text can't scroll any further, the rest of the drag builds up [pull]: positive past the end, toward the
 * next chapter, negative past the start. Crossing [threshold] gives a haptic tick, and letting go past it opens the
 * chapter; dragging back takes the pull down first, so the gesture can be called off. Flings that run into an end
 * never count, only a finger.
 */
class ChapterPull(
    private val threshold: Float,
    private val haptics: HapticFeedback,
    private val canScrollForward: () -> Boolean,
    private val canScrollBackward: () -> Boolean,
    private val hasNext: () -> Boolean,
    private val hasPrevious: () -> Boolean,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
) : NestedScrollConnection {
    private var pull = 0f

    private val armed: Boolean get() = abs(pull) >= threshold

    fun reset() {
        pull = 0f
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || pull == 0f) return Offset.Zero
        // Dragging back toward the text takes the pull down before the text moves.
        val consumed = when {
            pull > 0f && available.y > 0f -> minOf(available.y, pull)
            pull < 0f && available.y < 0f -> maxOf(available.y, pull)
            else -> return Offset.Zero
        }
        update(pull - consumed)
        return Offset(0f, consumed)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
        val towardNext = available.y < 0f
        val allowed = if (towardNext) {
            !canScrollForward() && hasNext() && pull >= 0f
        } else {
            !canScrollBackward() && hasPrevious() && pull <= 0f
        }
        if (allowed) update(pull - available.y)
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        val wasArmed = armed
        val next = pull > 0f
        pull = 0f
        if (wasArmed) if (next) onNext() else onPrevious()
        return Velocity.Zero
    }

    private fun update(value: Float) {
        val before = armed
        pull = value
        if (armed && !before) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
    }
}
