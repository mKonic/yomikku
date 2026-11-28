package eu.kanade.tachiyomi.ui.reader.text

import android.content.ClipboardManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalView
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

/** Whether the selection toolbar is up, so a tap that only dismisses it does not also open the menus. */
@Stable
class ReaderSelectionState {
    var toolbarShown by mutableStateOf(false)
        internal set
}

/**
 * Makes the reader's text selectable, as LNReader's WebView text is, and adds its two actions to the selection
 * toolbar: remove the selected text from every chapter, or replace it. Both become text replacements.
 *
 * Compose gives a custom toolbar item no way to read the selection, so the item asks the selection to copy itself
 * (the copy shortcut) and catches the text on its way to the clipboard; the system clipboard is left alone.
 */
@Composable
fun ReaderSelectionArea(
    enabled: Boolean,
    state: ReaderSelectionState,
    onRemove: (String) -> Unit,
    onReplace: (String) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        Box(modifier) { content() }
        return
    }
    val view = LocalView.current
    val clipboard = LocalClipboard.current
    val capturing = remember(clipboard) { CapturingClipboard(clipboard) }
    val platformToolbar = LocalTextContextMenuToolbarProvider.current
    val toolbar = remember(platformToolbar, state) { platformToolbar?.let { TrackingToolbar(it, state) } }
    val currentOnRemove by rememberUpdatedState(onRemove)
    val currentOnReplace by rememberUpdatedState(onReplace)
    val removeLabel = stringResource(KMR.strings.reader_select_remove)
    val replaceLabel = stringResource(KMR.strings.reader_select_replace)

    CompositionLocalProvider(
        LocalClipboard provides capturing,
        LocalTextContextMenuToolbarProvider provides (toolbar ?: platformToolbar),
    ) {
        Box(
            modifier.appendTextContextMenuComponents {
                separator()
                item(key = KEY_REMOVE, label = removeLabel) {
                    capturing.capture(view) { currentOnRemove(it) }
                    close()
                }
                item(key = KEY_REPLACE, label = replaceLabel) {
                    capturing.capture(view) { currentOnReplace(it) }
                    close()
                }
            },
        ) {
            SelectionContainer { content() }
        }
    }
}

private class TrackingToolbar(
    private val delegate: TextContextMenuProvider,
    private val state: ReaderSelectionState,
) : TextContextMenuProvider {
    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        state.toolbarShown = true
        try {
            delegate.showTextContextMenu(dataProvider)
        } finally {
            state.toolbarShown = false
        }
    }
}

/** Passes everything to [delegate], except the one copy a toolbar action asked for. */
private class CapturingClipboard(private val delegate: Clipboard) : Clipboard {
    private var pending: ((String) -> Unit)? = null
    private var pendingSince = 0L

    fun capture(view: View, onText: (String) -> Unit) {
        pending = onText
        pendingSince = SystemClock.uptimeMillis()
        val now = SystemClock.uptimeMillis()
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        view.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_C, 0, meta))
        view.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_C, 0, meta))
    }

    override suspend fun getClipEntry(): ClipEntry? = delegate.getClipEntry()

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val onText = pending?.takeIf { SystemClock.uptimeMillis() - pendingSince < CAPTURE_WINDOW_MS }
        pending = null
        if (onText == null) {
            delegate.setClipEntry(clipEntry)
            return
        }
        val text = clipEntry?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) onText(text)
    }

    override val nativeClipboard: ClipboardManager get() = delegate.nativeClipboard
}

private const val KEY_REMOVE = "yomikku_remove_text"
private const val KEY_REPLACE = "yomikku_replace_text"
private const val CAPTURE_WINDOW_MS = 2_000L
