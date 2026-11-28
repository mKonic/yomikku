package eu.kanade.presentation.more.settings.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.reader.TextReplacementsScreen
import eu.kanade.presentation.reader.ReaderCustomColorRows
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.text.ReaderFonts
import eu.kanade.tachiyomi.ui.reader.text.title
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableMap
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object SettingsReaderScreen : SearchableSettings {
    private fun readResolve(): Any = SettingsReaderScreen

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_reader

    @Composable
    override fun getPreferences(): List<Preference> {
        val readerPref = remember { Injekt.get<ReaderPreferences>() }
        return listOf(
            getTextGroup(readerPref),
            getDisplayGroup(readerPref),
            getReadingGroup(readerPref),
        )
    }

    @Composable
    private fun getTextGroup(readerPreferences: ReaderPreferences): Preference.PreferenceGroup {
        val fontSize by readerPreferences.fontSize().collectAsState()
        val font by readerPreferences.fontFamily().collectAsState()
        val customFont by readerPreferences.customFont().collectAsState()
        val context = LocalContext.current
        val fontFiles = remember { ReaderFonts.list(context) }
        val navigator = LocalNavigator.currentOrThrow
        val theme by readerPreferences.theme().collectAsState()
        return Preference.PreferenceGroup(
            title = stringResource(KMR.strings.reader_settings_text),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.ListPreference(
                    preference = readerPreferences.readingMode(),
                    entries = ReaderPreferences.ReadingMode.entries
                        .associateWith { stringResource(it.titleRes) }
                        .toImmutableMap(),
                    title = stringResource(KMR.strings.reader_settings_mode),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = readerPreferences.theme(),
                    entries = ReaderPreferences.ReaderTheme.entries
                        .associateWith { stringResource(it.titleRes) }
                        .toImmutableMap(),
                    title = stringResource(KMR.strings.reader_settings_theme),
                ),
                Preference.PreferenceItem.CustomPreference(
                    title = stringResource(KMR.strings.reader_theme_custom),
                ) {
                    if (theme == ReaderPreferences.ReaderTheme.CUSTOM) ReaderCustomColorRows(readerPreferences)
                },
                // Added font files are listed by file name after the system fonts, which go by their enum name.
                Preference.PreferenceItem.BasicListPreference(
                    value = customFont.ifEmpty { font.name },
                    entries = (
                        ReaderPreferences.ReaderFont.entries.associate { it.name to it.title() } +
                            fontFiles.associate { it.name to ReaderFonts.title(it) }
                        ).toImmutableMap(),
                    title = stringResource(KMR.strings.reader_settings_font),
                    onValueChanged = { value ->
                        val system = ReaderPreferences.ReaderFont.entries.firstOrNull { it.name == value }
                        if (system != null) readerPreferences.fontFamily().set(system)
                        readerPreferences.customFont().set(if (system == null) value else "")
                    },
                ),
                Preference.PreferenceItem.SliderPreference(
                    value = fontSize,
                    valueRange = ReaderPreferences.MIN_FONT_SIZE..ReaderPreferences.MAX_FONT_SIZE,
                    title = stringResource(KMR.strings.reader_settings_font_size),
                    valueString = fontSize.toString(),
                    onValueChanged = { readerPreferences.fontSize().set(it) },
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = readerPreferences.textAlign(),
                    entries = ReaderPreferences.ReaderTextAlign.entries
                        .associateWith { stringResource(it.titleRes) }
                        .toImmutableMap(),
                    title = stringResource(KMR.strings.reader_settings_align),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.bionicReading(),
                    title = stringResource(KMR.strings.reader_settings_bionic),
                    subtitle = stringResource(KMR.strings.reader_settings_bionic_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.showImages(),
                    title = stringResource(KMR.strings.reader_settings_show_images),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.textSelection(),
                    title = stringResource(KMR.strings.reader_settings_text_selection),
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(KMR.strings.reader_text_replacements),
                    subtitle = stringResource(KMR.strings.reader_text_replacements_summary),
                    onClick = { navigator.push(TextReplacementsScreen()) },
                ),
            ),
        )
    }

    @Composable
    private fun getDisplayGroup(readerPreferences: ReaderPreferences): Preference.PreferenceGroup {
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_category_display),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.fullscreen(),
                    title = stringResource(MR.strings.pref_fullscreen),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.drawUnderCutout(),
                    title = stringResource(MR.strings.pref_cutout_short),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.keepScreenOn(),
                    title = stringResource(MR.strings.pref_keep_screen_on),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.showProgress(),
                    title = stringResource(KMR.strings.reader_settings_show_progress),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.showStatusLine(),
                    title = stringResource(KMR.strings.reader_settings_show_time_battery),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.verticalSeekbar(),
                    title = stringResource(KMR.strings.reader_settings_vertical_seekbar),
                ),
            ),
        )
    }

    @Composable
    private fun getReadingGroup(readerPreferences: ReaderPreferences): Preference.PreferenceGroup {
        val volumeKeys by readerPreferences.readWithVolumeKeys().collectAsState()
        val autoScrollSpeed by readerPreferences.autoScrollSpeed().collectAsState()
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_category_reading),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.skipRead(),
                    title = stringResource(MR.strings.pref_skip_read_chapters),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.skipFiltered(),
                    title = stringResource(MR.strings.pref_skip_filtered_chapters),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.skipDupe(),
                    title = stringResource(MR.strings.pref_skip_dupe_chapters),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.tapToScroll(),
                    title = stringResource(KMR.strings.reader_settings_tap_to_scroll),
                    subtitle = stringResource(KMR.strings.reader_settings_tap_to_scroll_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.swipeBetweenChapters(),
                    title = stringResource(KMR.strings.reader_settings_swipe_chapters),
                    subtitle = stringResource(KMR.strings.reader_settings_swipe_chapters_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.pageTurnAnimation(),
                    title = stringResource(KMR.strings.reader_settings_page_animation),
                ),
                Preference.PreferenceItem.SliderPreference(
                    value = autoScrollSpeed,
                    valueRange = 1..ReaderPreferences.MAX_AUTO_SCROLL_SPEED,
                    title = stringResource(KMR.strings.reader_settings_auto_scroll_speed),
                    valueString = autoScrollSpeed.toString(),
                    onValueChanged = { readerPreferences.autoScrollSpeed().set(it) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.appendNextChapter(),
                    title = stringResource(KMR.strings.reader_settings_append_next_chapter),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.readWithVolumeKeys(),
                    title = stringResource(MR.strings.pref_read_with_volume_keys),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.readWithVolumeKeysInverted(),
                    title = stringResource(MR.strings.pref_read_with_volume_keys_inverted),
                    enabled = volumeKeys,
                ),
            ),
        )
    }
}
