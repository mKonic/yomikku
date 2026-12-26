package tachiyomi.source.local

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class EpubDateTest {
    @Test
    fun `accepts EPUB timestamps and local dates but leaves bad metadata unset`() {
        val expected = Instant.parse("2019-04-30T21:00:00Z").toEpochMilli()
        epubDateMillis("2019-05-01T02:30:00+0530") shouldBe expected
        epubDateMillis("2019-05-01T02:30:00+05:30") shouldBe expected
        epubDateMillis("2019-04-30T21:00:00.5Z") shouldBe expected + 500
        epubDateMillis("2019-05-01", ZoneId.of("Europe/Helsinki")) shouldBe expected
        epubDateMillis("2019-02-30") shouldBe null
        epubDateMillis("2019") shouldBe null
    }
}
