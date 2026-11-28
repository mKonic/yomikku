package eu.kanade.tachiyomi.ui.reader.text

import androidx.compose.ui.text.font.FontWeight
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

class ChapterParserTest {

    private fun ChapterDocument.paragraphs() = blocks.filterIsInstance<TextBlock.Paragraph>()

    @Test
    fun `paragraphs, headings, rules and images become blocks`() {
        val document = ChapterParser.parse(
            "<h2>Chapter 1</h2><p>First  line<br>second</p><hr><img src='https://x/a.png' alt='pic'><p>End</p>",
        )
        document.blocks.map { it::class } shouldBe listOf(
            TextBlock.Paragraph::class,
            TextBlock.Paragraph::class,
            TextBlock.Paragraph::class,
            TextBlock.Rule::class,
            TextBlock.Image::class,
            TextBlock.Paragraph::class,
        )
        val paragraphs = document.paragraphs()
        paragraphs[0].kind shouldBe TextBlock.Kind.HEADING
        paragraphs.map { it.text.text } shouldBe listOf("Chapter 1", "First line", "second", "End")
        document.blocks[4].shouldBeInstanceOf<TextBlock.Image>().description shouldBe "pic"
    }

    @Test
    fun `an image embedded as a data uri keeps its source`() {
        val source = "data:image/png;base64,iVBORw0KGgo="
        val document = ChapterParser.parse("<p>Before</p><img src='$source'>")
        document.blocks[1].shouldBeInstanceOf<TextBlock.Image>().url shouldBe source
    }

    @Test
    fun `a line break inside bold splits the paragraph and keeps the style`() {
        // Used to throw "Nothing to pop": the break started a new paragraph while <b> was still open.
        val document = ChapterParser.parse("<p><b>one<br>two</b> plain</p>")
        val paragraphs = document.paragraphs()
        paragraphs.map { it.text.text } shouldBe listOf("one", "two plain")
        val second = paragraphs[1].text
        val bold = second.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }
        bold shouldHaveSize 1
        second.text.substring(bold[0].start, bold[0].end) shouldBe "two"
    }

    @Test
    fun `an image inside a link does not break the link`() {
        val document = ChapterParser.parse("<p><a href='https://x/'>see <img src='https://x/a.png'> here</a> end</p>")
        document.blocks.map { it::class } shouldBe listOf(
            TextBlock.Paragraph::class,
            TextBlock.Image::class,
            TextBlock.Paragraph::class,
        )
        document.paragraphs().map { it.text.text } shouldBe listOf("see", "here end")
    }

    @Test
    fun `tooltips and hidden elements are left out`() {
        val document = ChapterParser.parse(
            "<p>attacking<sup><a>1</a></sup><span role='tooltip'>the note</span>!</p>" +
                "<p hidden>gone</p><p style='display: none'>gone</p><p>kept</p>",
        )
        document.paragraphs().map { it.text.text } shouldBe listOf("attacking1!", "kept")
    }

    @Test
    fun `offsets count every block`() {
        val document = ChapterParser.parse("<p>abc</p><hr><p>de</p>")
        document.blocks.map { it.start } shouldBe listOf(0, 4, 5)
        document.length shouldBe 8
    }

    @Test
    fun `the title repeated at the top is dropped and offsets start again at zero`() {
        val document = ChapterParser.parse("<h3>Chapter 5: Name</h3><p>Chapter 5 - name</p><p>Text</p><p>Chapter 5: Name</p>")
            .withoutTitle("Chapter 5: Name")
        document.paragraphs().map { it.text.text } shouldBe listOf("Text", "Chapter 5: Name")
        document.blocks.first().start shouldBe 0

        val onlyTitle = ChapterParser.parse("<p>Chapter 5</p>")
        onlyTitle.withoutTitle("Chapter 5").blocks shouldHaveSize 1
    }

    @Test
    fun `text replacements keep styling around a match, fill groups and drop emptied paragraphs`() {
        val replace = TextReplacements.compile(
            listOf(
                TextReplacement("Lin Fen", "Lin Feng"),
                TextReplacement("""Chapter (\d+)""", "Ch. $1", regex = true),
                TextReplacement("Read at example.com"),
                TextReplacement("off", "gone", enabled = false),
            ),
        )
        val document = ChapterParser.parse(
            "<p><b>Lin Fen</b> said off</p><p>Chapter 12 ends</p><p>Read at <a href='https://example.com'>example.com</a></p>",
            replace = replace,
        )
        val paragraphs = document.paragraphs()
        paragraphs.map { it.text.text } shouldBe listOf("Lin Feng said off", "Ch. 12 ends")
        // The bold run that was not part of the match keeps its style.
        paragraphs[0].text.spanStyles.single().item.fontWeight shouldBe FontWeight.Bold
    }

    @Test
    fun `bionic reading bolds the start of words as text-vide does`() {
        listOf(1 to 0, 2 to 1, 4 to 3, 5 to 3, 12 to 10, 13 to 10).forEach { (length, bold) ->
            TextDecorations.boldLength(length) shouldBe bold
        }
    }
}
