package eu.kanade.tachiyomi.ui.reader.text

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.ReaderFont
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.ReaderTextAlign
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.ReaderTheme
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/**
 * Everything the reader needs to lay text out, resolved from the reader preferences. Both reading modes take this,
 * so a setting looks the same whichever mode shows it.
 */
@Immutable
data class ReaderTextStyle(
    val body: TextStyle,
    val heading: TextStyle,
    val subheading: TextStyle,
    val quote: TextStyle,
    val preformatted: TextStyle,
    val paragraphSpacing: Dp,
    val horizontalPadding: Dp,
    val verticalPadding: Dp,
    val background: Color,
    val foreground: Color,
    val showImages: Boolean,
    /** Bionic reading: the start of each word drawn bold. */
    val bionic: Boolean,
) {
    fun forKind(kind: TextBlock.Kind): TextStyle = when (kind) {
        TextBlock.Kind.BODY -> body
        TextBlock.Kind.HEADING -> heading
        TextBlock.Kind.SUBHEADING -> subheading
        TextBlock.Kind.QUOTE -> quote
        TextBlock.Kind.PREFORMATTED -> preformatted
    }
}

/**
 * [language] is the source's language tag: hyphenation follows the text's language rather than the device's, so an
 * English novel on a phone set to another language still hyphenates.
 */
@Composable
fun rememberReaderTextStyle(preferences: ReaderPreferences, language: String? = null): ReaderTextStyle {
    val fontSize by preferences.fontSize().collectAsState()
    val font by preferences.fontFamily().collectAsState()
    val customFont by preferences.customFont().collectAsState()
    val context = LocalContext.current
    val lineHeight by preferences.lineHeight().collectAsState()
    val paragraphSpacing by preferences.paragraphSpacing().collectAsState()
    val indent by preferences.paragraphIndent().collectAsState()
    val align by preferences.textAlign().collectAsState()
    val horizontalMargin by preferences.horizontalMargin().collectAsState()
    val verticalMargin by preferences.verticalMargin().collectAsState()
    val theme by preferences.theme().collectAsState()
    val showImages by preferences.showImages().collectAsState()
    val customBackground by preferences.customBackground().collectAsState()
    val customForeground by preferences.customForeground().collectAsState()
    val bionic by preferences.bionicReading().collectAsState()

    val colorScheme = MaterialTheme.colorScheme
    val (background, foreground) = when (theme) {
        ReaderTheme.FOLLOW_APP -> colorScheme.surface to colorScheme.onSurface
        ReaderTheme.CUSTOM -> Color(customBackground) to Color(customForeground)
        else -> Color(theme.background) to Color(theme.foreground)
    }

    return remember(
        fontSize, font, customFont, lineHeight, paragraphSpacing, indent, align, horizontalMargin, verticalMargin,
        background, foreground, showImages, bionic, language,
    ) {
        val customFile = ReaderFonts.find(context, customFont)
        val family = if (customFile != null) {
            FontFamily(Font(customFile))
        } else {
            when (font) {
                ReaderFont.DEFAULT -> FontFamily.Default
                ReaderFont.SERIF -> FontFamily.Serif
                ReaderFont.SANS_SERIF -> FontFamily.SansSerif
                ReaderFont.MONOSPACE -> FontFamily.Monospace
                ReaderFont.LORA -> FontFamily(Font(R.font.lora))
                ReaderFont.NUNITO -> FontFamily(Font(R.font.nunito))
                ReaderFont.NOTO_SANS -> FontFamily(Font(R.font.noto_sans))
                ReaderFont.OPEN_SANS -> FontFamily(Font(R.font.open_sans))
                ReaderFont.ARBUTUS_SLAB -> FontFamily(Font(R.font.arbutus_slab))
                ReaderFont.DOMINE -> FontFamily(Font(R.font.domine))
                ReaderFont.LATO -> FontFamily(Font(R.font.lato))
                ReaderFont.PT_SERIF -> FontFamily(Font(R.font.pt_serif))
                ReaderFont.OPEN_DYSLEXIC -> FontFamily(Font(R.font.open_dyslexic))
            }
        }
        val body = TextStyle(
            color = foreground,
            fontSize = fontSize.sp,
            fontFamily = family,
            lineHeight = lineHeight.em,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            ),
            textAlign = when (align) {
                ReaderTextAlign.START -> TextAlign.Start
                ReaderTextAlign.CENTER -> TextAlign.Center
                ReaderTextAlign.JUSTIFY -> TextAlign.Justify
                ReaderTextAlign.END -> TextAlign.End
            },
            textIndent = if (indent > 0f) TextIndent(firstLine = indent.em) else null,
            localeList = language?.toLocaleListOrNull(),
            hyphens = Hyphens.Auto,
            // The high-quality breaker with hyphenation. Greedy breaking, as a browser does it, gets no hyphenation
            // here (Compose asks for the platform's fast hyphenation, which only the high-quality breaker applies),
            // and justified that leaves more lines with wide gaps than this does.
            lineBreak = LineBreak.Paragraph,
        )
        ReaderTextStyle(
            body = body,
            heading = body.copy(
                fontSize = (fontSize * 1.4f).sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                textIndent = null,
                lineHeight = 1.3.em,
            ),
            subheading = body.copy(
                fontSize = (fontSize * 1.15f).sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Start,
                textIndent = null,
                lineHeight = 1.3.em,
            ),
            quote = body.copy(fontStyle = FontStyle.Italic, textIndent = TextIndent(1.em, 1.em)),
            preformatted = body.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = (fontSize * 0.85f).sp,
                textAlign = TextAlign.Start,
                textIndent = null,
                hyphens = Hyphens.None,
            ),
            paragraphSpacing = (fontSize * paragraphSpacing).dp,
            horizontalPadding = horizontalMargin.dp,
            verticalPadding = verticalMargin.dp,
            background = background,
            foreground = foreground,
            showImages = showImages,
            bionic = bionic,
        )
    }
}

/** A source language tag as a locale list, or null for tags like "all" that name no language. */
private fun String.toLocaleListOrNull(): LocaleList? {
    if (length !in 2..3 && '-' !in this) return null
    if (this == "all" || this == "other") return null
    return LocaleList(this)
}

@Composable
fun ReaderFont.title(): String = titleRes?.let { stringResource(it) } ?: displayName.orEmpty()
