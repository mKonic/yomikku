package eu.kanade.tachiyomi.extension.util

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.util.system.hasMiuiPackageInstaller
import eu.kanade.tachiyomi.util.system.toast
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.seconds

/**
 * Activity used to install extensions, because we can only receive the result of the installation
 * with [startActivityForResult], which we need to update the UI.
 */
class ExtensionInstallActivity : Activity() {

    // KMK -->
    private val downloadId by lazy { intent.getLongExtra(ExtensionInstaller.EXTRA_DOWNLOAD_ID, -1) }
    private var hasResult = false
    // KMK <--

    // MIUI package installer bug workaround
    private var ignoreUntil = 0L
    private var ignoreResult = false
    private var hasIgnoredResult = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // KMK -->
        if (savedInstanceState != null) {
            // The installer is already open
            hasIgnoredResult = savedInstanceState.getBoolean(STATE_IGNORED_RESULT)
            return
        }
        // KMK <--

        @Suppress("DEPRECATION")
        val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setDataAndType(intent.data, intent.type)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        if (hasMiuiPackageInstaller) {
            ignoreResult = true
            ignoreUntil = System.nanoTime() + 1.seconds.inWholeNanoseconds
        }

        try {
            startActivityForResult(installIntent, INSTALL_REQUEST_CODE)
        } catch (error: Exception) {
            // Either install package can't be found (probably bots) or there's a security exception
            // with the download manager. Nothing we can workaround.
            toast(error.message)
            // KMK -->
            updateInstallStep(InstallStep.Error)
            finish()
            // KMK <--
        }
    }

    // KMK -->
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_IGNORED_RESULT, hasIgnoredResult)
    }
    // KMK <--

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (ignoreResult && System.nanoTime() < ignoreUntil) {
            hasIgnoredResult = true
            return
        }
        if (requestCode == INSTALL_REQUEST_CODE) {
            checkInstallationResult(resultCode)
        }
        finish()
    }

    override fun onStart() {
        super.onStart()
        if (hasIgnoredResult) {
            checkInstallationResult(RESULT_CANCELED)
            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // KMK -->
        if (!isFinishing) return
        // Closed along with the installer, before it was answered
        updateInstallStep(InstallStep.Idle)
        // KMK <--
        intent.data?.let { contentResolver.delete(it, null, null) }
    }

    private fun checkInstallationResult(resultCode: Int) {
        val newStep = when (resultCode) {
            RESULT_OK -> InstallStep.Installed
            RESULT_CANCELED -> InstallStep.Idle
            else -> InstallStep.Error
        }
        updateInstallStep(newStep)
    }

    // KMK -->
    private fun updateInstallStep(step: InstallStep) {
        // A failed launch is followed by a cancelled result
        if (hasResult) return
        hasResult = true
        Injekt.get<ExtensionManager>().updateInstallStep(downloadId, step)
    }
    // KMK <--
}

private const val INSTALL_REQUEST_CODE = 500
private const val STATE_IGNORED_RESULT = "ignored_result"
