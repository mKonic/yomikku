package eu.kanade.presentation.reader

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.ReadingMode
import eu.kanade.tachiyomi.ui.reader.text.ChapterSearch
import eu.kanade.tachiyomi.ui.reader.text.LocalDownloadedChapters
import eu.kanade.tachiyomi.ui.reader.text.LocalTapClaims
import eu.kanade.tachiyomi.ui.reader.text.PagedTextReader
import eu.kanade.tachiyomi.ui.reader.text.ReaderNavigation
import eu.kanade.tachiyomi.ui.reader.text.ReaderSelectionArea
import eu.kanade.tachiyomi.ui.reader.text.ReaderSelectionState
import eu.kanade.tachiyomi.ui.reader.text.ReaderTextStyle
import eu.kanade.tachiyomi.ui.reader.text.ScrollTextReader
import eu.kanade.tachiyomi.ui.reader.text.TapClaims
import eu.kanade.tachiyomi.ui.reader.text.rememberReaderTextStyle
import kotlinx.coroutines.flow.Flow
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.automirroredrounded.FormatListBulleted
import mihon.icons.materialsymbols.automirroredrounded.OpenInNew
import mihon.icons.materialsymbols.rounded.Bookmark
import mihon.icons.materialsymbols.rounded.BookmarkAdd
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.rounded.KeyboardDoubleArrowDown
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.Pause
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.RecordVoiceOver
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.Settings
import mihon.icons.materialsymbols.rounded.Share
import mihon.icons.materialsymbols.rounded.SkipNext
import mihon.icons.materialsymbols.rounded.SkipPrevious
import mihon.icons.materialsymbols.rounded.Stop
import mihon.icons.materialsymbols.rounded.VerticalAlignTop
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.CombinedCircularProgressIndicator
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.roundToInt

/** What the reader screen asks of its owner. */
class ReaderActions(
    val onNavigateUp: () -> Unit,
    val onProgress: (Float, Boolean) -> Unit,
    val onToggleMenus: () -> Unit,
    val onPreviousChapter: () -> Unit,
    /** The previous chapter, opened at its end: turning back past the first page. */
    val onPreviousChapterAtEnd: () -> Unit,
    val onNextChapter: () -> Unit,
    val onContinueToNextChapter: (Float) -> Unit,
    val onContinueToPreviousChapter: (Float) -> Unit,
    val onNearChapterStart: () -> Unit,
    /** Pulled past the end of the chapter: the next one, at its first line of text. */
    val onPullNextChapter: () -> Unit,
    /** Pulled past the start: the previous chapter, at its end. */
    val onPullPreviousChapter: () -> Unit,
    val onSeek: (Float) -> Unit,
    val onScrollToTop: () -> Unit,
    val onRetry: () -> Unit,
    val onRefresh: () -> Unit,
    val onToggleBookmark: () -> Unit,
    val onOpenInWebView: (() -> Unit)?,
    val onOpenInBrowser: (() -> Unit)?,
    val onShare: (() -> Unit)?,
    val onOpenChapterList: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onToggleSpeech: () -> Unit,
    val onToggleAutoScroll: () -> Unit,
    val onAutoScrollEnd: () -> Unit,
    val onSearch: (String) -> Unit,
    val onSearchStep: (forward: Boolean) -> Unit,
    val onCloseSearch: () -> Unit,
    val onAddReplacement: (find: String, replace: String) -> Unit,
)

@Composable
fun ReaderScreen(
    state: ReaderViewModel.State,
    preferences: ReaderPreferences,
    navigation: Flow<ReaderNavigation>,
    language: String?,
    actions: ReaderActions,
) {
    val style = rememberReaderTextStyle(preferences, language)
    val defaultReadingMode by preferences.readingMode().collectAsState()
    val readingMode = state.manga?.let { ReadingMode.fromFlags(it.viewerFlags) } ?: defaultReadingMode
    val tapToScroll by preferences.tapToScroll().collectAsState()
    val swipeChapters by preferences.swipeBetweenChapters().collectAsState()
    val verticalSeekbar by preferences.verticalSeekbar().collectAsState()
    val pageAnimation by preferences.pageTurnAnimation().collectAsState()
    val textSelection by preferences.textSelection().collectAsState()
    val continuous by preferences.appendNextChapter().collectAsState()
    val showProgress by preferences.showProgress().collectAsState()
    val showStatusLine by preferences.showStatusLine().collectAsState()
    val autoScrollSetting by preferences.autoScrollSpeed().collectAsState()
    // Auto-scroll waits while the menus or a dialog are open, and while reading aloud moves the text instead.
    val autoScrollSpeed = autoScrollSetting.takeIf {
        state.autoScrolling && !state.menuVisible && !state.speaking && state.dialog == null
    } ?: 0
    val paged = readingMode == ReadingMode.PAGED

    // System bar icons contrast with what is under them: the menu's bars, or else the page
    val view = LocalView.current
    val lightAppBars = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    LaunchedEffect(state.menuVisible, style.background, lightAppBars) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        val lightBehindBars = if (state.menuVisible) lightAppBars else style.background.luminance() > 0.5f
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightBehindBars
            isAppearanceLightNavigationBars = lightBehindBars
        }
    }

    val selectionState = remember { ReaderSelectionState() }
    val selectionShown = remember(selectionState) { derivedStateOf { selectionState.toolbarShown } }
    var replacing by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var pages by remember { mutableIntStateOf(0) }

    // A link opened from the text claims its tap, so the tap doesn't also open the menus.
    val tapClaims = remember { TapClaims() }
    val platformUriHandler = LocalUriHandler.current
    val uriHandler = remember(platformUriHandler, tapClaims) {
        object : UriHandler {
            override fun openUri(uri: String) {
                tapClaims.claim()
                platformUriHandler.openUri(uri)
            }
        }
    }

    CompositionLocalProvider(
        LocalDownloadedChapters provides state.downloadedChapterIds,
        LocalTapClaims provides tapClaims,
        LocalUriHandler provides uriHandler,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(style.background),
        ) {
            val document = state.document
            val chapter = state.chapter
            when {
                state.initError != null -> ReaderMessage(state.initError.message.orEmpty(), style, onRetry = null)
                state.loadError != null -> ReaderMessage(
                    stringResource(MR.strings.transition_pages_error, state.loadError.message.orEmpty()),
                    style,
                    onRetry = actions.onRetry,
                    onOpenInWebView = actions.onOpenInWebView,
                )
                document == null || chapter == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    // The image readers' indicator, which always turns so a slow load never looks stuck.
                    CombinedCircularProgressIndicator(progress = { 0f })
                }
                else -> ReaderSelectionArea(
                    enabled = textSelection,
                    state = selectionState,
                    onRemove = { actions.onAddReplacement(it, "") },
                    onReplace = { replacing = it },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    ChapterEntrance(key = state.openCount, direction = state.openDirection, horizontal = paged) {
                        if (paged) {
                            PagedTextReader(
                                document = document,
                                style = style,
                                chapter = chapter,
                                previousChapter = state.previousChapter,
                                nextChapter = state.nextChapter,
                                restoreToken = state.restoreToken,
                                restoreFraction = state.restoreFraction,
                                navigation = navigation,
                                animatePages = pageAnimation,
                                selection = selectionShown,
                                onProgress = actions.onProgress,
                                onPageChange = { index, count ->
                                    page = index
                                    pages = count
                                },
                                onToggleMenus = actions.onToggleMenus,
                                onPreviousChapter = actions.onPreviousChapterAtEnd,
                                onNextChapter = actions.onNextChapter,
                                search = state.search,
                                searchToken = state.searchToken,
                                speakingBlock = state.speakingBlock,
                                speakingOffset = state.speakingOffset,
                                autoScrollSpeed = autoScrollSpeed,
                                onAutoScrollEnd = actions.onAutoScrollEnd,
                            )
                        } else {
                            ScrollTextReader(
                                document = document,
                                style = style,
                                chapter = chapter,
                                previousChapter = state.previousChapter,
                                nextChapter = state.nextChapter,
                                restoreToken = state.restoreToken,
                                restoreFraction = state.restoreFraction,
                                navigation = navigation,
                                tapToScroll = tapToScroll,
                                swipeBetweenChapters = swipeChapters,
                                selection = selectionShown,
                                onProgress = actions.onProgress,
                                onToggleMenus = actions.onToggleMenus,
                                onPreviousChapter = actions.onPreviousChapter,
                                onNextChapter = actions.onNextChapter,
                                previousDocument = state.previousDocument,
                                nextDocument = state.nextDocument,
                                onContinueToNext = actions.onContinueToNextChapter,
                                onContinueToPrevious = actions.onContinueToPreviousChapter,
                                onNearStart = actions.onNearChapterStart,
                                continuous = continuous,
                                onPullNext = actions.onPullNextChapter,
                                onPullPrevious = actions.onPullPreviousChapter,
                                search = state.search,
                                searchToken = state.searchToken,
                                speakingBlock = state.speakingBlock,
                                autoScrollSpeed = autoScrollSpeed,
                                onAutoScrollEnd = actions.onAutoScrollEnd,
                            )
                        }
                    }
                }
            }

            if (showProgress && document != null && !state.menuVisible) {
                val label = if (paged && pages > 0) {
                    stringResource(KMR.strings.reader_page_of, page + 1, pages)
                } else {
                    "${(state.progress * 100).roundToInt()}%"
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = style.foreground.copy(alpha = 0.7f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 4.dp)
                        // Over the text it would otherwise collide with the line behind it.
                        .clip(RoundedCornerShape(50))
                        .background(style.background.copy(alpha = 0.85f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }

            if (showStatusLine && document != null && !state.menuVisible) {
                ReaderStatusLine(
                    foreground = style.foreground,
                    background = style.background,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .padding(start = 8.dp, bottom = 4.dp),
                )
            }

            // The menus sit on the app's surface colour, so their icons and text take its content colour, not
            // the default black, which disappears on a dark theme.
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                ReaderTopBar(
                    visible = state.menuVisible || state.search != null,
                    mangaTitle = state.manga?.title.orEmpty(),
                    chapterTitle = chapter?.name.orEmpty(),
                    bookmarked = state.bookmarked,
                    search = state.search,
                    actions = actions,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
                val vertical = !paged && verticalSeekbar
                if (vertical) {
                    VerticalChapterNavigator(
                        visible = state.menuVisible,
                        progress = state.progress,
                        hasPrevious = state.previousChapter != null,
                        hasNext = state.nextChapter != null,
                        onPreviousChapter = actions.onPreviousChapter,
                        onNextChapter = actions.onNextChapter,
                        onSeek = actions.onSeek,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
                ReaderBottomBar(
                    visible = state.menuVisible && state.search == null,
                    showSlider = !vertical,
                    progress = state.progress,
                    hasPrevious = state.previousChapter != null,
                    hasNext = state.nextChapter != null,
                    speaking = state.speaking,
                    autoScrolling = state.autoScrolling,
                    actions = actions,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
            // While reading aloud with the menus hidden, stopping stays one tap away.
            AnimatedVisibility(
                visible = state.speaking && !state.menuVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(16.dp),
            ) {
                SmallFloatingActionButton(onClick = actions.onToggleSpeech) {
                    Icon(MaterialSymbols.Rounded.Stop, stringResource(KMR.strings.reader_tts_stop))
                }
            }
        }
    }

    replacing?.let { find ->
        ReplaceTextDialog(
            find = find,
            onDismiss = { replacing = null },
            onConfirm = { replace ->
                actions.onAddReplacement(find, replace)
                replacing = null
            },
        )
    }
}

/** LNReader's replace dialog: the selected text, and what to put in its place in every chapter. */
@Composable
private fun ReplaceTextDialog(find: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var replace by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(KMR.strings.reader_select_replace)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = find,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(KMR.strings.reader_text_replacements_find)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = replace,
                    onValueChange = { replace = it },
                    label = { Text(stringResource(KMR.strings.reader_text_replacements_replace)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(replace) }) { Text(stringResource(MR.strings.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

@Composable
private fun ReaderMessage(
    message: String,
    style: ReaderTextStyle,
    onRetry: (() -> Unit)?,
    onOpenInWebView: (() -> Unit)? = null,
) {
    // The image readers' error page: the message, then Retry and Open in WebView.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            color = style.foreground,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(8.dp),
        )
        if (onRetry != null) {
            Button(onClick = onRetry, modifier = Modifier.padding(8.dp)) {
                Text(stringResource(MR.strings.action_retry))
            }
        }
        if (onOpenInWebView != null) {
            Button(onClick = onOpenInWebView, modifier = Modifier.padding(8.dp)) {
                Text(stringResource(MR.strings.action_open_in_web_view))
            }
        }
    }
}

/** LNReader's reader app bar: back, the titles, search, bookmark, and the rest in a menu. */
@Composable
private fun ReaderTopBar(
    visible: Boolean,
    mangaTitle: String,
    chapterTitle: String,
    bookmarked: Boolean,
    search: ChapterSearch?,
    actions: ReaderActions,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (search != null) {
                SearchRow(search, actions)
                return@Row
            }
            IconButton(onClick = actions.onNavigateUp) {
                Icon(MaterialSymbols.AutoMirroredRounded.ArrowBack, stringResource(MR.strings.action_bar_up_description))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = mangaTitle,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = chapterTitle,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { actions.onSearch("") }) {
                Icon(MaterialSymbols.Rounded.Search, stringResource(KMR.strings.reader_search_hint))
            }
            IconButton(onClick = actions.onToggleBookmark) {
                Icon(
                    imageVector = if (bookmarked) MaterialSymbols.Rounded.Bookmark else MaterialSymbols.Rounded.BookmarkAdd,
                    contentDescription = stringResource(
                        if (bookmarked) MR.strings.action_remove_bookmark else MR.strings.action_bookmark,
                    ),
                )
            }
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(MaterialSymbols.Rounded.MoreVert, stringResource(MR.strings.action_menu_overflow_description))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    MenuItem(KMR.strings.reader_refresh_chapter, MaterialSymbols.Rounded.Refresh) {
                        menuOpen = false
                        actions.onRefresh()
                    }
                    actions.onOpenInWebView?.let { open ->
                        MenuItem(MR.strings.action_open_in_web_view, MaterialSymbols.Rounded.Public) {
                            menuOpen = false
                            open()
                        }
                    }
                    actions.onOpenInBrowser?.let { open ->
                        MenuItem(KMR.strings.reader_open_in_browser, MaterialSymbols.AutoMirroredRounded.OpenInNew) {
                            menuOpen = false
                            open()
                        }
                    }
                    actions.onShare?.let { share ->
                        MenuItem(MR.strings.action_share, MaterialSymbols.Rounded.Share) {
                            menuOpen = false
                            share()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuItem(
    label: dev.icerock.moko.resources.StringResource,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, null) },
        onClick = onClick,
    )
}

/** The search field in place of the titles, with the match count and stepping between matches. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.SearchRow(search: ChapterSearch, actions: ReaderActions) {
    val focus = remember { FocusRequester() }
    var query by remember { mutableStateOf(search.query) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    IconButton(onClick = actions.onCloseSearch) {
        Icon(MaterialSymbols.Rounded.Close, stringResource(MR.strings.action_close))
    }
    TextField(
        value = query,
        onValueChange = {
            query = it
            actions.onSearch(it)
        },
        placeholder = { Text(stringResource(KMR.strings.reader_search_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { actions.onSearchStep(true) }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
        ),
        modifier = Modifier
            .weight(1f)
            .focusRequester(focus),
    )
    if (search.query.trim().length >= ChapterSearch.MIN_QUERY) {
        Text(
            text = if (search.matches.isEmpty()) {
                stringResource(KMR.strings.reader_search_none)
            } else {
                stringResource(KMR.strings.reader_search_count, search.index + 1, search.matches.size)
            },
            style = MaterialTheme.typography.labelMedium,
        )
    }
    IconButton(onClick = { actions.onSearchStep(false) }, enabled = search.matches.isNotEmpty()) {
        Icon(MaterialSymbols.Rounded.KeyboardArrowUp, stringResource(KMR.strings.reader_search_previous))
    }
    IconButton(onClick = { actions.onSearchStep(true) }, enabled = search.matches.isNotEmpty()) {
        Icon(MaterialSymbols.Rounded.KeyboardArrowDown, stringResource(KMR.strings.reader_search_next))
    }
}

/**
 * LNReader's reader footer: previous chapter, back to the top, the chapter list and settings, next chapter; with
 * reading aloud and auto-scroll beside them, and the seekbar above when it is not on the side.
 */
@Composable
private fun ReaderBottomBar(
    visible: Boolean,
    showSlider: Boolean,
    progress: Float,
    hasPrevious: Boolean,
    hasNext: Boolean,
    speaking: Boolean,
    autoScrolling: Boolean,
    actions: ReaderActions,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            // The slider follows the finger while dragging and only seeks on release, so dragging does not rebuild
            // the page under it at every step.
            if (showSlider) {
                var dragging by remember { mutableStateOf(false) }
                var dragValue by remember { mutableFloatStateOf(progress) }
                Slider(
                    value = if (dragging) dragValue else progress,
                    onValueChange = {
                        dragging = true
                        dragValue = it
                    },
                    onValueChangeFinished = {
                        dragging = false
                        actions.onSeek(dragValue)
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(onClick = actions.onPreviousChapter, enabled = hasPrevious) {
                    Icon(MaterialSymbols.Rounded.SkipPrevious, stringResource(MR.strings.action_previous_chapter))
                }
                IconButton(onClick = actions.onScrollToTop) {
                    Icon(MaterialSymbols.Rounded.VerticalAlignTop, stringResource(KMR.strings.reader_scroll_to_top))
                }
                IconButton(onClick = actions.onOpenChapterList) {
                    Icon(MaterialSymbols.AutoMirroredRounded.FormatListBulleted, stringResource(MR.strings.chapters))
                }
                IconButton(onClick = actions.onToggleSpeech) {
                    if (speaking) {
                        Icon(MaterialSymbols.Rounded.Stop, stringResource(KMR.strings.reader_tts_stop))
                    } else {
                        Icon(MaterialSymbols.Rounded.RecordVoiceOver, stringResource(KMR.strings.reader_tts_start))
                    }
                }
                IconButton(onClick = actions.onToggleAutoScroll) {
                    if (autoScrolling) {
                        Icon(MaterialSymbols.Rounded.Pause, stringResource(KMR.strings.reader_auto_scroll_stop))
                    } else {
                        Icon(
                            MaterialSymbols.Rounded.KeyboardDoubleArrowDown,
                            stringResource(KMR.strings.reader_auto_scroll_start),
                        )
                    }
                }
                IconButton(onClick = actions.onOpenSettings) {
                    Icon(MaterialSymbols.Rounded.Settings, stringResource(MR.strings.action_settings))
                }
                IconButton(onClick = actions.onNextChapter, enabled = hasNext) {
                    Icon(MaterialSymbols.Rounded.SkipNext, stringResource(MR.strings.action_next_chapter))
                }
            }
        }
    }
}

/**
 * The chapter navigator for scroll mode, standing on the right edge so dragging it moves the same way the text
 * does.
 */
@Composable
private fun VerticalChapterNavigator(
    visible: Boolean,
    progress: Float,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally { it } + fadeIn(),
        exit = slideOutHorizontally { it } + fadeOut(),
        modifier = modifier,
    ) {
        var dragging by remember { mutableStateOf(false) }
        var dragValue by remember { mutableFloatStateOf(progress) }
        val shown = if (dragging) dragValue else progress
        Column(
            modifier = Modifier
                .padding(end = 8.dp)
                .fillMaxHeight(0.6f)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconButton(onClick = onPreviousChapter, enabled = hasPrevious) {
                Icon(
                    MaterialSymbols.Rounded.SkipPrevious,
                    stringResource(MR.strings.action_previous_chapter),
                    modifier = Modifier.rotate(90f),
                )
            }
            Slider(
                value = shown,
                onValueChange = {
                    dragging = true
                    dragValue = it
                },
                onValueChangeFinished = {
                    dragging = false
                    onSeek(dragValue)
                },
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer {
                        rotationZ = 90f
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(
                            Constraints(
                                minWidth = constraints.minHeight,
                                maxWidth = constraints.maxHeight,
                                minHeight = constraints.minWidth,
                                maxHeight = constraints.maxWidth,
                            ),
                        )
                        layout(placeable.height, placeable.width) {
                            placeable.place(0, -placeable.height)
                        }
                    },
            )
            Text(
                text = "${(shown * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelSmall,
            )
            IconButton(onClick = onNextChapter, enabled = hasNext) {
                Icon(
                    MaterialSymbols.Rounded.SkipNext,
                    stringResource(MR.strings.action_next_chapter),
                    modifier = Modifier.rotate(90f),
                )
            }
        }
    }
}

/**
 * A chapter opened by turning to it slides in from the side it was turned toward: from the right or left in paged
 * mode, from below or above in scroll mode. Opened in place ([direction] 0), it just appears.
 */
@Composable
private fun ChapterEntrance(key: Int, direction: Int, horizontal: Boolean, content: @Composable () -> Unit) {
    key(key) {
        val progress = remember { Animatable(if (direction == 0) 1f else 0f) }
        LaunchedEffect(Unit) {
            progress.animateTo(1f, tween(ENTRANCE_MILLIS, easing = FastOutSlowInEasing))
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val remaining = 1f - progress.value
                    alpha = 1f - remaining * ENTRANCE_FADE
                    if (horizontal) {
                        translationX = direction * size.width * ENTRANCE_SHIFT_X * remaining
                    } else {
                        translationY = direction * size.height * ENTRANCE_SHIFT_Y * remaining
                    }
                },
        ) { content() }
    }
}

private const val ENTRANCE_MILLIS = 220
private const val ENTRANCE_FADE = 0.7f
private const val ENTRANCE_SHIFT_X = 0.3f
private const val ENTRANCE_SHIFT_Y = 0.12f
