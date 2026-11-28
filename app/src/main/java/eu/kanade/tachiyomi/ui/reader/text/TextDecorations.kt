package eu.kanade.tachiyomi.ui.reader.text

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight

/**
 * What the reader draws over a paragraph's own text: bionic reading and search matches. Both only add spans, so
 * offsets into the paragraph stay the same.
 */
object TextDecorations {

    /**
     * Bionic reading as LNReader does it (its bundled text-vide, fixation point 1): every word whose letters and
     * digits hold at least one letter gets its first few characters bold, more the longer the word.
     */
    fun bionic(text: AnnotatedString): AnnotatedString {
        val words = WORD.findAll(text.text).toList()
        if (words.isEmpty()) return text
        val builder = AnnotatedString.Builder(text)
        words.forEach { word ->
            val bold = boldLength(word.value.length)
            if (bold > 0) builder.addStyle(BOLD, word.range.first, word.range.first + bold)
        }
        return builder.toAnnotatedString()
    }

    /** How many leading characters of a word of [length] are bold: text-vide's table for fixation point 1. */
    internal fun boldLength(length: Int): Int {
        val index = FIXATION.indexOfFirst { length <= it }
        val bold = if (index == -1) length - FIXATION.size else length - index
        return bold.coerceAtLeast(0)
    }

    /** [ranges] of [text] marked as search matches, [active] one stronger than the rest. */
    fun highlight(
        text: AnnotatedString,
        ranges: List<IntRange>,
        active: IntRange?,
        color: Color,
        activeColor: Color,
    ): AnnotatedString {
        if (ranges.isEmpty()) return text
        val builder = AnnotatedString.Builder(text)
        ranges.forEach { range ->
            val background = if (range == active) activeColor else color
            builder.addStyle(SpanStyle(background = background), range.first, range.last + 1)
        }
        return builder.toAnnotatedString()
    }

    private val BOLD = SpanStyle(fontWeight = FontWeight.Bold)

    /** text-vide's word: letters and digits, with at least one letter. */
    private val WORD = Regex("""[\p{L}\p{Nd}]*\p{L}[\p{L}\p{Nd}]*""")

    private val FIXATION = intArrayOf(0, 4, 12, 17, 24, 29, 35, 42, 48)
}
