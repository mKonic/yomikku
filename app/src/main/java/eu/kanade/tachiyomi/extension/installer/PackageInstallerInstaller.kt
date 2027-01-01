package eu.kanade.tachiyomi.extension.installer

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentSanitizer
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.extension.util.ExtensionInstallConfirmActivity
import eu.kanade.tachiyomi.extension.util.openInstallPrompt
import eu.kanade.tachiyomi.util.lang.use
import eu.kanade.tachiyomi.util.system.getParcelableExtraCompat
import eu.kanade.tachiyomi.util.system.getUriSize
import exh.log.xLogE
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class PackageInstallerInstaller(private val service: Service) : Installer(service) {

    private val packageInstaller = service.packageManager.packageInstaller

    private val packageActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // KMK -->
            // Abandoning a committed session still reports it, after the queue has moved on
            val reportedSessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
            if (reportedSessionId != -1 && reportedSessionId != activeSession?.second) return
            // KMK <--
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val userAction = intent.getParcelableExtraCompat<Intent>(Intent.EXTRA_INTENT)
                        ?.run {
                            // Doesn't actually needed as the receiver is actually not exported
                            // But the warnings can't be suppressed without this
                            IntentSanitizer.Builder()
                                .allowAction(this.action!!)
                                .allowExtra(PackageInstaller.EXTRA_SESSION_ID) { id -> id == activeSession?.second }
                                .allowAnyComponent()
                                .allowPackage {
                                    // There is no way to check the actual installer name so allow all.
                                    true
                                }
                                .build()
                                .sanitizeByFiltering(this)
                        }
                    if (userAction == null) {
                        xLogE("Fatal error for $intent")
                        // KMK -->
                        abandonActiveSession()
                        // KMK <--
                        continueQueue(InstallStep.Error)
                        return
                    }
                    // KMK -->
                    if (userAction.resolveActivity(service.packageManager) == null) {
                        // Some devices have the system installer's confirmation screen disabled or removed
                        xLogE("No system activity can confirm the extension install")
                        abandonActiveSession()
                        continueQueue(InstallStep.Error)
                        return
                    }
                    askForConfirmation(userAction)
                    // KMK <--
                }
                PackageInstaller.STATUS_FAILURE_ABORTED -> {
                    continueQueue(InstallStep.Idle)
                }
                PackageInstaller.STATUS_SUCCESS -> continueQueue(InstallStep.Installed)
                else -> continueQueue(InstallStep.Error)
            }
        }
    }

    // KMK -->
    // Written wherever the queue runs and read by the receiver on the main thread
    @Volatile
    // KMK <--
    private var activeSession: Pair<Entry, Int>? = null

    // KMK -->
    private val scope = MainScope()
    // KMK <--

    // Always ready
    override var ready = true

    override fun processEntry(entry: Entry) {
        activeSession = null
        super.processEntry(entry)
        try {
            val installParams = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                installParams.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            activeSession = entry to packageInstaller.createSession(installParams)
            val fileSize = service.getUriSize(entry.uri) ?: throw IllegalStateException()
            installParams.setSize(fileSize)

            val inputStream = service.contentResolver.openInputStream(entry.uri) ?: throw IllegalStateException()
            val session = packageInstaller.openSession(activeSession!!.second)
            val outputStream = session.openWrite(entry.downloadId.toString(), 0, fileSize)
            session.use {
                arrayOf(inputStream, outputStream).use {
                    inputStream.copyTo(outputStream)
                    session.fsync(outputStream)
                }
                service.contentResolver.delete(entry.uri, null, null)

                val intentSender = PendingIntent.getBroadcast(
                    service,
                    activeSession!!.second,
                    Intent(INSTALL_ACTION).setPackage(service.packageName),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
                ).intentSender
                @SuppressLint("RequestInstallPackagesPolicy")
                session.commit(intentSender)
            }
        } catch (e: Exception) {
            xLogE("Failed to install extension ${entry.downloadId} ${entry.uri}", e)
            abandonActiveSession()
            continueQueue(InstallStep.Error)
        }
    }

    // KMK -->
    /** Opens the confirmation from the app's own task, once the app is on screen. */
    private fun askForConfirmation(userAction: Intent) {
        val session = activeSession ?: return
        scope.launch {
            openInstallPrompt {
                if (activeSession != session) return@openInstallPrompt
                val sessionInfo = packageInstaller.getSessionInfo(session.second) ?: return@openInstallPrompt
                service.startActivity(ExtensionInstallConfirmActivity.getIntent(service, sessionInfo, userAction))
            }
        }
    }

    private fun abandonActiveSession() {
        // Fails when the session is already finished or abandoned
        activeSession?.let { (_, sessionId) -> runCatching { packageInstaller.abandonSession(sessionId) } }
    }
    // KMK <--

    override fun cancelEntry(entry: Entry): Boolean {
        activeSession?.let { (activeEntry, sessionId) ->
            if (activeEntry == entry) {
                return try {
                    packageInstaller.abandonSession(sessionId)
                    false
                } catch (_: SecurityException) {
                    // Highly likely the session has succeeded
                    true
                }
            }
        }
        return true
    }

    override fun onDestroy() {
        service.unregisterReceiver(packageActionReceiver)
        // KMK -->
        scope.cancel()
        abandonActiveSession()
        // KMK <--
        super.onDestroy()
    }

    init {
        ContextCompat.registerReceiver(
            service,
            packageActionReceiver,
            IntentFilter(INSTALL_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}

private const val INSTALL_ACTION = "PackageInstallerInstaller.INSTALL_ACTION"
