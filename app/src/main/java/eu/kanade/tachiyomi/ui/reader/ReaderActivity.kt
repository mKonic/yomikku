package eu.kanade.tachiyomi.ui.reader

import android.app.assist.AssistContent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.presentation.reader.ChapterListDialog
import eu.kanade.presentation.reader.ReaderActions
import eu.kanade.presentation.reader.ReaderScreen
import eu.kanade.presentation.reader.ReaderSettingsSheet
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.connections.discord.DiscordRPCService
import eu.kanade.tachiyomi.data.connections.discord.ReaderData
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.text.ReaderNavigation
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.util.system.openInBrowser
import eu.kanade.tachiyomi.util.system.startActivityOrToast
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import logcat.LogPriority
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.injectLazy

class ReaderActivity : BaseActivity() {

    companion object {
        fun newIntent(context: Context, mangaId: Long?, chapterId: Long?, page: Int? = null): Intent {
            return Intent(context, ReaderActivity::class.java).apply {
                putExtra("manga", mangaId)
                putExtra("chapter", chapterId)
                putExtra("page", page)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }

    private val readerPreferences: ReaderPreferences by injectLazy()
    private val preferences: BasePreferences by injectLazy()
    private val connectionsPreferences: ConnectionsPreferences by injectLazy()

    val viewModel by viewModels<ReaderViewModel>()

    private val windowInsetsController by lazy { WindowInsetsControllerCompat(window, window.decorView) }

    override fun onCreate(savedInstanceState: Bundle?) {
        registerSecureActivity(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_OPEN,
                R.anim.shared_axis_x_push_enter,
                R.anim.shared_axis_x_push_exit,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.shared_axis_x_push_enter, R.anim.shared_axis_x_push_exit)
        }
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        super.onCreate(savedInstanceState)

        if (!viewModel.hasValidArgs) {
            finish()
            return
        }
        NotificationReceiver.dismissNotification(this, viewModel.mangaId.hashCode(), Notifications.ID_NEW_CHAPTERS)

        setContent {
            TachiyomiTheme {
                val state by viewModel.state.collectAsStateWithLifecycle()
                val volumeKeys by readerPreferences.readWithVolumeKeys().collectAsState()
                ReaderScreen(
                    state = state,
                    preferences = readerPreferences,
                    navigation = viewModel.navigation,
                    language = viewModel.sourceLanguage,
                    actions = remember {
                        ReaderActions(
                            onNavigateUp = ::navigateUp,
                            onProgress = viewModel::onProgress,
                            onToggleMenus = viewModel::toggleMenus,
                            onPreviousChapter = { viewModel.loadPreviousChapter() },
                            onPreviousChapterAtEnd = { viewModel.loadPreviousChapter(atEnd = true) },
                            onNextChapter = { viewModel.loadNextChapter() },
                            onContinueToNextChapter = viewModel::continueToNextChapter,
                            onContinueToPreviousChapter = viewModel::continueToPreviousChapter,
                            onNearChapterStart = viewModel::loadPreviousDocument,
                            onPullNextChapter = { viewModel.loadNextChapter(atText = true) },
                            onPullPreviousChapter = { viewModel.loadPreviousChapter(atEnd = true) },
                            onSeek = viewModel::seek,
                            onScrollToTop = { viewModel.navigate(ReaderNavigation.TOP) },
                            onRetry = viewModel::retry,
                            onRefresh = viewModel::refresh,
                            onToggleBookmark = viewModel::toggleChapterBookmark,
                            onOpenInWebView = ::openChapterInWebView.takeIf { viewModel.getSource() != null },
                            onOpenInBrowser = ::openChapterInBrowser.takeIf { viewModel.getSource() != null },
                            onShare = ::shareChapter.takeIf { viewModel.getSource() != null },
                            onOpenChapterList = viewModel::openChapterList,
                            onOpenSettings = viewModel::openSettings,
                            onToggleSpeech = viewModel::toggleSpeech,
                            onToggleAutoScroll = viewModel::toggleAutoScroll,
                            onAutoScrollEnd = viewModel::stopAutoScroll,
                            onSearch = viewModel::search,
                            onSearchStep = viewModel::searchStep,
                            onCloseSearch = viewModel::closeSearch,
                            onAddReplacement = { find, replace ->
                                viewModel.addTextReplacement(find, replace)
                                if (replace.isEmpty()) toast(KMR.strings.reader_select_removed)
                            },
                        )
                    },
                )
                when (state.dialog) {
                    ReaderViewModel.Dialog.Settings -> ReaderSettingsSheet(
                        preferences = readerPreferences,
                        voices = viewModel::speechVoices,
                        novelReadingMode = state.manga?.let { ReaderPreferences.ReadingMode.fromFlags(it.viewerFlags) },
                        onNovelReadingModeChange = viewModel::setReadingMode,
                        onDismissRequest = viewModel::closeDialog,
                    )
                    ReaderViewModel.Dialog.ChapterList -> ChapterListDialog(
                        onDismissRequest = viewModel::closeDialog,
                        chapters = viewModel.getChapters().toImmutableList(),
                        onClickChapter = {
                            viewModel.loadChapterFromList(it)
                            viewModel.closeDialog()
                        },
                        onBookmark = { viewModel.toggleBookmark(it.id, !it.bookmark) },
                        dateRelativeTime = true,
                        onDownloadAction = viewModel::handleDownloadAction,
                    )
                    null -> Unit
                }
                // Volume keys only turn pages while the setting is on; reading the state here keeps the handler
                // in sync without a second subscription.
                volumeKeysEnabled = volumeKeys
            }
        }

        viewModel.state
            .map { it.menuVisible }
            .distinctUntilChanged()
            .combine(readerPreferences.fullscreen().changes()) { visible, fullscreen -> visible to fullscreen }
            .onEach { (visible, fullscreen) -> setSystemBars(visible || !fullscreen) }
            .launchIn(lifecycleScope)

        // Nobody touches the screen while it scrolls by itself, so it stays on then too.
        readerPreferences.keepScreenOn().changes()
            .combine(viewModel.state.map { it.autoScrolling }.distinctUntilChanged()) { keep, auto -> keep || auto }
            .onEach { enabled ->
                if (enabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            .launchIn(lifecycleScope)

        readerPreferences.drawUnderCutout().changes()
            .onEach { underCutout ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = if (underCutout) {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        } else {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                        }
                    }
                }
            }
            .launchIn(lifecycleScope)

        // Finish when incognito mode is disabled.
        preferences.incognitoMode().changes()
            .drop(1)
            .onEach { if (!it) finish() }
            .launchIn(lifecycleScope)

        viewModel.state
            .map { it.initError }
            .distinctUntilChanged()
            .filterNotNull()
            .onEach { error ->
                logcat(LogPriority.ERROR, error)
                toast(error.message)
            }
            .launchIn(lifecycleScope)

        viewModel.state
            .map { it.chapter?.id }
            .distinctUntilChanged()
            .filterNotNull()
            .onEach { updateDiscordRPC(exitingReader = false) }
            .launchIn(lifecycleScope)
    }

    private var volumeKeysEnabled = false

    private fun setSystemBars(visible: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (visible) {
            windowInsetsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onPause() {
        lifecycleScope.launchNonCancellable { viewModel.updateHistory() }
        isShown = false
        updateDiscordRPC(exitingReader = true)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        viewModel.restartReadTimer()
        isShown = true
        updateDiscordRPC(exitingReader = false)
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        viewModel.getChapterUrl()?.let { outContent.webUri = it.toUri() }
    }

    /** Opened on its own, from a notification or shortcut, there is nothing to go back to: open the entry instead. */
    private fun navigateUp() {
        if (isTaskRoot && viewModel.mangaId != -1L) {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    action = Constants.SHORTCUT_MANGA
                    putExtra(Constants.MANGA_EXTRA, viewModel.mangaId)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                },
            )
        }
        finish()
    }

    override fun finish() {
        viewModel.onActivityFinish()
        super.finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                R.anim.shared_axis_x_pop_enter,
                R.anim.shared_axis_x_pop_exit,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.shared_axis_x_pop_enter, R.anim.shared_axis_x_pop_exit)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val forward = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeysEnabled) !volumeInverted() else null
            KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeysEnabled) volumeInverted() else null
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_RIGHT -> true
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT -> false
            else -> null
        } ?: return super.dispatchKeyEvent(event)
        // Consume both halves of the press so the system volume does not change, and act once on release.
        if (event.action == KeyEvent.ACTION_UP) {
            viewModel.navigate(if (forward) ReaderNavigation.FORWARD else ReaderNavigation.BACKWARD)
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_N -> viewModel.loadNextChapter()
            KeyEvent.KEYCODE_P -> viewModel.loadPreviousChapter()
            KeyEvent.KEYCODE_MENU -> viewModel.toggleMenus()
            else -> return super.onKeyUp(keyCode, event)
        }
        return true
    }

    private fun volumeInverted() = readerPreferences.readWithVolumeKeysInverted().get()

    private fun openChapterInWebView() {
        val manga = viewModel.manga ?: return
        val source = viewModel.getSource() ?: return
        val url = viewModel.getChapterUrl() ?: return
        startActivity(WebViewActivity.newIntent(this, url, source.id, manga.title))
    }

    private fun openChapterInBrowser() {
        val url = viewModel.getChapterUrl() ?: return
        openInBrowser(url, forceDefaultBrowser = false)
    }

    private fun shareChapter() {
        val url = viewModel.getChapterUrl() ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        startActivityOrToast(Intent.createChooser(intent, stringResource(MR.strings.action_share)))
    }

    /** Between onResume and onPause. The lifecycle's own state only becomes resumed after onResume returns. */
    private var isShown = false

    private fun updateDiscordRPC(exitingReader: Boolean) {
        // Recreated by Android, for example when the screen rotates: the new reader shows the chapter again,
        // and the app screen would flash on the profile in between
        if (exitingReader && isChangingConfigurations) return
        // A chapter can still load after the reader was left. Showing it then would replace the update sent on leaving,
        // and it would be remembered as still open. onResume shows it when the user comes back.
        if (!exitingReader && !isShown) return

        val enabled = connectionsPreferences.enableDiscordRPC().get()
        // Built here, not in the coroutine, so it's numbered and remembered at once, see RememberedReader.
        // Nothing to show until the chapter is loaded.
        val readerData = if (!exitingReader && enabled) discordReaderData() ?: return else null
        // Must be called before launching, or leaving could be overtaken by an earlier update. Also forgotten while
        // Rich Presence is off, so turning it on doesn't bring back a chapter that was left or read before another one.
        val update = DiscordRPCService.newReaderUpdate(readerData)

        if (!enabled) return

        DiscordRPCService.discordScope.launchIO {
            try {
                if (readerData != null) {
                    DiscordRPCService.setReaderActivity(this@ReaderActivity, readerData, update = update)
                } else {
                    with(DiscordRPCService) { setScreen(this@ReaderActivity, update = update) }
                }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR) { "Error updating Discord RPC: ${e.message}" }
            }
        }
    }

    /** What Rich Presence shows for the chapter being read, or null while it isn't loaded yet. */
    private fun discordReaderData(): ReaderData? {
        val manga = viewModel.manga ?: return null
        val chapter = viewModel.state.value.chapter ?: return null
        return ReaderData(
            incognitoMode = viewModel.incognitoMode || viewModel.isNsfwForDiscord,
            mangaId = manga.id,
            mangaTitle = manga.ogTitle,
            thumbnailUrl = manga.thumbnailUrl,
            chapterNumber = if (connectionsPreferences.useChapterTitles().get()) {
                chapter.name
            } else {
                chapter.chapterNumber.toString()
            },
            startTimestamp = System.currentTimeMillis(),
        )
    }
}
