package eu.kanade.tachiyomi.benchmark

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.chapter.interactor.SyncChaptersWithSource
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mihon.domain.manga.model.toDomainManga
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/**
 * Puts a freshly cleared benchmark or debug build into the state a reader is in, so benchmarks never depend on whatever the
 * device had and never stop at first-run screens: onboarding done, storage in the app's own external folder (no
 * permission or folder picker), the library's resume button on, and one generated novel in the local source,
 * favourited with its chapters, so the reader opens offline.
 *
 * A provider rather than a broadcast receiver: some phones (RedMagic's auto-start control) won't start a stopped app
 * for a broadcast, but do for a provider call, and the call waits for the answer:
 *
 *     adb shell content call --uri content://<package>.seed --method seed
 *
 * answers `Bundle[{result=seeded}]`, or the error. Calling it again changes nothing.
 *
 * `--method mode --arg PAGED` (or SCROLL) sets the default reading mode, so a benchmark can read in both without
 * going through the settings sheet.
 */
class BenchmarkSeedProvider : ContentProvider() {

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val result = try {
            when (method) {
                "seed" -> {
                    runBlocking { withTimeout(SEED_TIMEOUT_MS) { seed(context!!.applicationContext) } }
                    "seeded"
                }
                "mode" -> {
                    runBlocking { withTimeout(SEED_TIMEOUT_MS) { awaitAppReady() } }
                    val mode = ReaderPreferences.ReadingMode.valueOf(arg.orEmpty())
                    Injekt.get<ReaderPreferences>().readingMode().set(mode)
                    "mode $mode"
                }
                else -> "unknown method $method"
            }
        } catch (e: Throwable) {
            e.toString()
        }
        return Bundle().apply { putString("result", result) }
    }

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    private suspend fun seed(context: Context) {
        awaitAppReady()
        Injekt.get<BasePreferences>().shownOnboardingFlow().set(true)
        Injekt.get<LibraryPreferences>().showContinueReadingButton().set(true)

        val storage = File(context.getExternalFilesDir(null), "storage")
        writeNovel(File(storage, "local/$NOVEL_TITLE"))
        Injekt.get<StoragePreferences>().baseStorageDirectory().set(Uri.fromFile(storage).toString())

        val sourceManager = Injekt.get<SourceManager>()
        sourceManager.isInitialized.first { it }
        val source = sourceManager.get(LocalSource.ID) as LocalSource
        // The storage folder was just set: the local source sees the novel once the change has gone through.
        val sManga = run {
            repeat(LIST_ATTEMPTS) {
                source.getPopularManga(1).mangas.firstOrNull { it.title == NOVEL_TITLE }?.let { return@run it }
                delay(LIST_RETRY_MS)
            }
            error("The local source never listed $NOVEL_TITLE")
        }
        val manga = Injekt.get<NetworkToLocalManga>()(sManga.toDomainManga(LocalSource.ID))
        if (!manga.favorite) {
            Injekt.get<MangaRepository>().update(
                MangaUpdate(id = manga.id, favorite = true, dateAdded = System.currentTimeMillis()),
            )
        }
        val update = source.getMangaUpdate(sManga, emptyList(), fetchDetails = false, fetchChapters = true)
        Injekt.get<SyncChaptersWithSource>().await(update.chapters, manga.copy(favorite = true), source)
    }

    /**
     * A provider starts before the application's onCreate, and a call can arrive while that is still registering the
     * app's dependencies, so wait for them.
     */
    private suspend fun awaitAppReady() {
        while (runCatching { Injekt.get<BasePreferences>() }.isFailure) delay(APP_READY_POLL_MS)
    }

    /** Chapters of plain generated prose, long enough to scroll and page through, the same on every run. */
    private fun writeNovel(dir: File) {
        if (dir.isDirectory && (dir.list()?.size ?: 0) >= CHAPTERS) return
        dir.mkdirs()
        repeat(CHAPTERS) { index ->
            val number = index + 1
            val body = buildString {
                append("<h1>Chapter $number</h1>\n")
                repeat(PARAGRAPHS) { paragraph ->
                    append("<p>")
                    append(sentence(number * 1_000 + paragraph))
                    append(' ')
                    append(sentence(number * 2_000 + paragraph))
                    append(' ')
                    append(sentence(number * 3_000 + paragraph))
                    append("</p>\n")
                }
            }
            File(dir, "Chapter %02d.html".format(number)).writeText("<html><body>\n$body</body></html>\n")
        }
    }

    private fun sentence(seed: Int): String {
        var state = seed.toLong() * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L
        val words = (0 until 9 + seed % 8).map {
            state = state * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L
            WORDS[((state ushr 33) % WORDS.size).toInt()]
        }
        return words.joinToString(" ").replaceFirstChar { it.uppercase() } + "."
    }

    private companion object {
        const val NOVEL_TITLE = "Benchmark Novel"
        const val CHAPTERS = 5
        const val PARAGRAPHS = 60
        const val LIST_ATTEMPTS = 50
        const val LIST_RETRY_MS = 200L
        const val SEED_TIMEOUT_MS = 30_000L
        const val APP_READY_POLL_MS = 100L

        val WORDS = listOf(
            "the", "river", "carried", "a", "lantern", "past", "quiet", "houses", "and", "she", "watched", "it",
            "drift", "toward", "the", "mountains", "where", "old", "roads", "met", "under", "pale", "stars", "while",
            "wind", "moved", "through", "tall", "grass", "beside", "stone", "walls", "of", "a", "forgotten", "city",
        )
    }
}
