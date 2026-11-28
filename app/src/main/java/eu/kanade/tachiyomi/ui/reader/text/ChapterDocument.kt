package eu.kanade.tachiyomi.ui.reader.text

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * A chapter reduced to what the reader draws: a flat list of blocks, each knowing where it starts in the chapter's
 * text. Offsets are what reading progress is measured in, so they only depend on the text, never on how it is laid
 * out.
 */
@Immutable
class ChapterDocument(
    val blocks: List<TextBlock>,
) {
    /** Length of the chapter's text, counting one character for each image and rule. */
    val length: Int = blocks.lastOrNull()?.let { it.start + it.length } ?: 0

    /** Index of the block holding [offset], clamped to the document. */
    fun blockIndexAt(offset: Int): Int {
        if (blocks.isEmpty()) return 0
        var low = 0
        var high = blocks.lastIndex
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (blocks[mid].start <= offset) low = mid else high = mid - 1
        }
        return low
    }

    fun isEmpty() = blocks.isEmpty()

    /**
     * Without the paragraphs at the top that only repeat [title]: the reader shows the chapter's name above its
     * text, and many sites open the text with it too, often twice.
     */
    fun withoutTitle(title: String): ChapterDocument {
        val key = title.titleKey()
        if (key.isEmpty()) return this
        val repeats = blocks.take(MAX_TITLE_REPEATS)
            .takeWhile { it is TextBlock.Paragraph && it.text.text.titleKey() == key }
            .size
        // A chapter that is nothing but its title keeps it, rather than reading as empty.
        if (repeats == 0 || repeats == blocks.size) return this
        val shift = blocks[repeats].start
        return ChapterDocument(
            blocks.drop(repeats).map { block ->
                when (block) {
                    is TextBlock.Paragraph -> block.copy(start = block.start - shift)
                    is TextBlock.Image -> block.copy(start = block.start - shift)
                    is TextBlock.Rule -> block.copy(start = block.start - shift)
                }
            },
        )
    }

    companion object {
        val EMPTY = ChapterDocument(emptyList())

        private const val MAX_TITLE_REPEATS = 3

        /** Letters and digits only, so "Chapter 5: Name" and "Chapter 5 - Name" match. */
        private fun String.titleKey() = lowercase().filter { it.isLetterOrDigit() }
    }
}

@Immutable
sealed interface TextBlock {
    /** Offset of the block's first character in the chapter. */
    val start: Int

    /** Characters the block takes up in the chapter, plus one for the break after it. */
    val length: Int

    @Immutable
    data class Paragraph(
        val text: AnnotatedString,
        val kind: Kind,
        override val start: Int,
    ) : TextBlock {
        override val length: Int get() = text.length + 1
    }

    @Immutable
    data class Image(
        val url: String,
        val description: String?,
        override val start: Int,
    ) : TextBlock {
        override val length: Int get() = 1
    }

    @Immutable
    data class Rule(override val start: Int) : TextBlock {
        override val length: Int get() = 1
    }

    enum class Kind {
        BODY,
        HEADING,
        SUBHEADING,
        QUOTE,
        PREFORMATTED,
    }
}

/**
 * Turns chapter HTML into a [ChapterDocument]. Only structure and inline emphasis survive: sites' own styling,
 * scripts and layout are dropped, and the reader's settings decide how the text looks.
 */
object ChapterParser {

    /** [replace] rewrites each paragraph, as the reader's text replacements do; see [TextReplacements]. */
    fun parse(
        html: String,
        baseUrl: String = "",
        replace: ((AnnotatedString) -> AnnotatedString)? = null,
    ): ChapterDocument {
        val body = Jsoup.parseBodyFragment(html, baseUrl).body()
        return Builder(replace).apply { walkBlock(body) }.build()
    }

    /**
     * Plain text, one paragraph per blank-line separated block (single newlines inside a block are kept as line
     * breaks).
     */
    fun parsePlainText(text: String): ChapterDocument {
        val builder = Builder()
        text.replace("\r\n", "\n")
            .split(Regex("\n\\s*\n"))
            .map { it.trim('\n', ' ', '\t', ' ') }
            .filter { it.isNotBlank() }
            .forEach { builder.addParagraph(AnnotatedString(it), TextBlock.Kind.BODY) }
        return builder.build()
    }

    private class Builder(private val replace: ((AnnotatedString) -> AnnotatedString)? = null) {
        private val blocks = mutableListOf<TextBlock>()
        private var offset = 0

        private var current = AnnotatedString.Builder()
        private var currentKind = TextBlock.Kind.BODY

        // Whether the last character appended was whitespace, so runs collapse across text nodes.
        private var pendingSpace = false

        // Inline spans still open. A block inside an inline element (<a><div>...</div></a>) ends the paragraph
        // mid-span, so each new paragraph reopens them and closing one always has a match in the current builder.
        private val openSpans = mutableListOf<Any>()

        fun build(): ChapterDocument {
            flush()
            return ChapterDocument(blocks.toList())
        }

        fun addParagraph(text: AnnotatedString, kind: TextBlock.Kind) {
            blocks += TextBlock.Paragraph(text, kind, offset)
            offset += text.length + 1
        }

        private fun flush() {
            val text = current.toAnnotatedString()
            current = AnnotatedString.Builder()
            openSpans.forEach { current.pushSpan(it) }
            pendingSpace = false
            var trimmed = text.trimmed()
            if (replace != null && trimmed.isNotEmpty()) trimmed = replace(trimmed).trimmed()
            if (trimmed.isNotEmpty()) addParagraph(trimmed, currentKind)
            currentKind = TextBlock.Kind.BODY
        }

        fun walkBlock(element: Element) {
            element.childNodes().forEach { node -> walkNode(node) }
        }

        private fun walkNode(node: Node) {
            when (node) {
                is TextNode -> appendText(node.wholeText, preformatted = currentKind == TextBlock.Kind.PREFORMATTED)
                is Element -> walkElement(node)
            }
        }

        private fun walkElement(element: Element) {
            // What a browser never shows: hover tooltips (footnote plugins print their notes this way) and
            // hidden elements.
            if (element.isHidden()) return
            val tag = element.normalName()
            when (tag) {
                in IGNORED -> Unit
                "br" -> flush()
                "hr" -> {
                    flush()
                    blocks += TextBlock.Rule(offset)
                    offset += 1
                }
                "img", "image" -> {
                    val url = element.absUrl("src").ifBlank { element.absUrl("data-src") }
                        .ifBlank { element.absUrl("xlink:href") }
                        .ifBlank { element.attr("src") }
                    if (url.isNotBlank()) {
                        flush()
                        blocks += TextBlock.Image(url, element.attr("alt").ifBlank { null }, offset)
                        offset += 1
                    }
                }
                "h1", "h2" -> block(element, TextBlock.Kind.HEADING)
                "h3", "h4", "h5", "h6" -> block(element, TextBlock.Kind.SUBHEADING)
                "blockquote" -> block(element, TextBlock.Kind.QUOTE)
                "pre" -> block(element, TextBlock.Kind.PREFORMATTED)
                "li" -> {
                    flush()
                    current.append("• ")
                    walkBlock(element)
                    flush()
                }
                in BLOCKS -> {
                    flush()
                    walkBlock(element)
                    flush()
                }
                "rt", "rp" -> Unit // Ruby annotations would be read inline with the text they annotate.
                else -> {
                    val style = inlineStyle(element)
                    val link = if (tag == "a") element.absUrl("href").takeIf { it.startsWith("http") } else null
                    val spans = listOfNotNull(link?.let { LinkAnnotation.Url(it) }, style)
                    spans.forEach { span ->
                        openSpans += span
                        current.pushSpan(span)
                    }
                    walkBlock(element)
                    repeat(spans.size) {
                        openSpans.removeAt(openSpans.lastIndex)
                        current.pop()
                    }
                }
            }
        }

        private fun AnnotatedString.Builder.pushSpan(span: Any) {
            when (span) {
                is LinkAnnotation -> pushLink(span)
                is SpanStyle -> pushStyle(span)
            }
        }

        private fun block(element: Element, kind: TextBlock.Kind) {
            flush()
            currentKind = kind
            walkBlock(element)
            flush()
        }

        private fun appendText(raw: String, preformatted: Boolean) {
            if (preformatted) {
                current.append(raw)
                return
            }
            for (char in raw) {
                if (char.isWhitespace() || char == ' ') {
                    pendingSpace = true
                } else {
                    if (pendingSpace && current.length > 0) current.append(' ')
                    pendingSpace = false
                    current.append(char)
                }
            }
        }
    }

    private fun inlineStyle(element: Element): SpanStyle? = when (element.normalName()) {
        "b", "strong" -> SpanStyle(fontWeight = FontWeight.Bold)
        "i", "em", "cite", "dfn", "var" -> SpanStyle(fontStyle = FontStyle.Italic)
        "u", "ins" -> SpanStyle(textDecoration = TextDecoration.Underline)
        "s", "strike", "del" -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        "sup" -> SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = 0.75.em)
        "sub" -> SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = 0.75.em)
        "small" -> SpanStyle(fontSize = 0.85.em)
        "big" -> SpanStyle(fontSize = 1.15.em)
        "code", "kbd", "samp", "tt" -> SpanStyle(fontFamily = FontFamily.Monospace)
        "a" -> SpanStyle(textDecoration = TextDecoration.Underline)
        else -> element.styleOrNull()
    }

    private fun Element.isHidden(): Boolean =
        attr("role") == "tooltip" || hasAttr("hidden") || HIDDEN.containsMatchIn(attr("style").lowercase())

    /** The few inline CSS properties that carry meaning in novel text; everything else is the site's look. */
    private fun Element.styleOrNull(): SpanStyle? {
        val style = attr("style").lowercase()
        if (style.isBlank()) return null
        val bold = BOLD.containsMatchIn(style)
        val italic = ITALIC.containsMatchIn(style)
        if (!bold && !italic) return null
        return SpanStyle(
            fontWeight = if (bold) FontWeight.Bold else null,
            fontStyle = if (italic) FontStyle.Italic else null,
        )
    }

    private fun AnnotatedString.trimmed(): AnnotatedString {
        var start = 0
        var end = length
        while (start < end && text[start].isBlankChar()) start++
        while (end > start && text[end - 1].isBlankChar()) end--
        return if (start == 0 && end == length) this else subSequence(start, end)
    }

    /** Whitespace, and the invisible characters sites pad empty paragraphs with. */
    private fun Char.isBlankChar() = isWhitespace() || this == '\u200B' || this == '\u200C' || this == '\u200D' ||
        this == '\uFEFF' || this == '\u2060'

    private val BOLD = Regex("font-weight\\s*:\\s*(bold|[6-9]00)")
    private val ITALIC = Regex("font-style\\s*:\\s*italic")
    private val HIDDEN = Regex("(display\\s*:\\s*none|visibility\\s*:\\s*hidden)")

    private val IGNORED = setOf(
        "script", "style", "noscript", "iframe", "object", "embed", "form", "button", "input", "select", "textarea",
        "nav", "svg", "head", "template",
    )

    private val BLOCKS = setOf(
        "p", "div", "section", "article", "main", "header", "footer", "aside", "figure", "figcaption", "ul", "ol",
        "dl", "dt", "dd", "table", "thead", "tbody", "tr", "td", "th", "center", "address", "details", "summary",
        "body", "html",
    )
}
