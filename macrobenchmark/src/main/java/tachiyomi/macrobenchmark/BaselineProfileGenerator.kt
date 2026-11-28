package tachiyomi.macrobenchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test

private const val TARGET_PACKAGE = "app.yomikku.benchmark"
private const val WAIT_MILLIS = 10_000L

/** Swipe lengths in uiautomator steps of about 5 ms: a fling, a page turn, and a press held as a long press. */
private const val FLING_STEPS = 10
private const val PAGE_STEPS = 15
private const val LONG_PRESS_STEPS = 200

/**
 * Regenerates `app/src/main/baseline-prof.txt`.
 *
 * Run on any device, in any state:
 *
 *     ./gradlew -Pabis=<device abi> :macrobenchmark:connectedBenchmarkAndroidTest
 *
 * then copy the generated profile over `app/src/main/baseline-prof.txt`.
 *
 * The first run clears the benchmark build and seeds it ([seedApp]): onboarding done, storage in the app's own folder,
 * notifications allowed, and a generated novel in the library, so nothing stops at a first-run screen or needs the
 * network. The reader steps resume that novel and read it in scroll mode and paged mode, with the menus, the
 * settings sheet, search and text selection, the code a reading session runs.
 */
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generate() = baselineProfileRule.collect(
        packageName = TARGET_PACKAGE,
        profileBlock = {
            seedApp()
            pressHome()
            startActivityAndWait()

            // Every step is optional. These used to be bare findObject().click() calls, so a
            // single missing element threw an NPE and lost the whole run - a profile covering
            // three tabs of four still beats no profile at all.
            tap(By.text("Updates"))
            tap(By.text("History"))
            tap(By.text("Browse"))
            tap(By.text("Library"))

            if (tap(By.text("More"))) {
                tap(By.text("Settings"))
                device.pressBack()
            }

            tap(By.text("Library"))
            if (tap(By.desc("Resume"))) read()
        },
    )

    private fun MacrobenchmarkScope.read() {
        val width = device.displayWidth
        val height = device.displayHeight
        val centreX = width / 2
        val centreY = height / 2
        device.wait(Until.hasObject(By.textContains(" ")), WAIT_MILLIS)

        // Scroll mode: flings both ways, a pull past the end, a selection.
        repeat(4) { device.swipe(centreX, height * 3 / 4, centreX, height / 4, FLING_STEPS) }
        repeat(2) { device.swipe(centreX, height / 4, centreX, height * 3 / 4, FLING_STEPS) }
        device.swipe(centreX, centreY, centreX, centreY, LONG_PRESS_STEPS)
        // A tap clears the selection; Back would close the reader when there is none.
        device.click(centreX, height / 5)
        device.waitForIdle(WAIT_MILLIS)

        // The menus, the settings sheet's tabs, and search.
        showMenus(centreX, centreY)
        if (tap(By.desc("Settings"))) {
            tap(By.text("General"))
            tap(By.text("Read aloud"))
            tap(By.text("Text"))
            device.pressBack()
        }
        showMenus(centreX, centreY)
        if (tap(By.desc("Search chapter"))) {
            try {
                device.findObject(By.focused(true))?.text = "the"
            } catch (_: StaleObjectException) {
                // The search still opened; matches are a bonus.
            }
            tap(By.desc("Next match"))
            tap(By.desc("Close"))
        }
        leaveReader()

        // Paged mode: page turns by swipe and by tap, then scroll mode again for the next run.
        setReadingMode("PAGED")
        if (tap(By.desc("Resume"))) {
            device.wait(Until.hasObject(By.textContains(" ")), WAIT_MILLIS)
            repeat(4) { device.swipe(width * 4 / 5, centreY, width / 5, centreY, PAGE_STEPS) }
            device.click(width * 9 / 10, centreY)
            device.click(width / 10, centreY)
            showMenus(centreX, centreY)
            leaveReader()
        }
        setReadingMode("SCROLL")
    }

    /** Back out of the reader to the library: the first Back may only close a menu or the selection. */
    private fun MacrobenchmarkScope.leaveReader() {
        repeat(3) {
            if (device.hasObject(By.desc("Resume"))) return
            device.pressBack()
            device.waitForIdle(WAIT_MILLIS)
        }
    }

    private fun MacrobenchmarkScope.setReadingMode(mode: String) {
        device.executeShellCommand("content call --uri content://$TARGET_PACKAGE.seed --method mode --arg $mode")
    }

    /** A tap in the middle toggles the menus, so tap only when they are not up already. */
    private fun MacrobenchmarkScope.showMenus(x: Int, y: Int) {
        if (device.hasObject(By.desc("Settings"))) return
        device.click(x, y)
        device.wait(Until.hasObject(By.desc("Settings")), WAIT_MILLIS)
    }

    /** Clears the app and seeds it, once per run; see the app's benchmark-only BenchmarkSeedProvider. */
    private fun MacrobenchmarkScope.seedApp() {
        if (seeded) return
        device.executeShellCommand("pm clear $TARGET_PACKAGE")
        device.executeShellCommand("pm grant $TARGET_PACKAGE android.permission.POST_NOTIFICATIONS")
        val result = device.executeShellCommand("content call --uri content://$TARGET_PACKAGE.seed --method seed")
        check("seeded" in result) { "Seeding the benchmark build failed: $result" }
        seeded = true
    }

    /** Taps what [selector] finds, if it shows up. Compose can replace a node between finding and clicking it. */
    private fun MacrobenchmarkScope.tap(selector: BySelector): Boolean {
        repeat(2) {
            val target = device.wait(Until.findObject(selector), WAIT_MILLIS) ?: return false
            try {
                target.click()
                device.waitForIdle(WAIT_MILLIS)
                return true
            } catch (_: StaleObjectException) {
                // Found again on the next pass.
            }
        }
        return false
    }

    private companion object {
        var seeded = false
    }
}
