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

    @Test
    fun `speech keeps operators and removes only the label wrapper without moving highlights`() {
        speakable("<<Skill>> HP<30%, 1 < 2 and 3 > 2, 3*4") shouldBe "  Skill   HP<30%, 1 < 2 and 3 > 2, 3*4"
    }
}
