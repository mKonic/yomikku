package eu.kanade.tachiyomi.ui.reader.text

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ReaderSpeechTextTest {

    @Test
    fun `decorative symbols become spaces and keep the length`() {
        val text = "【Status】 ★Level 5★ *sigh*"
        speakable(text) shouldBe " Status   Level 5   sigh "
        speakable(text).length shouldBe text.length
    }

    @Test
    fun `prose punctuation, quotes, currency and maths stay`() {
        val text = "\"Wait...\" she said - it cost \$5 (or 3+4=7%)? Yes!"
        speakable(text) shouldBe text
    }
}
