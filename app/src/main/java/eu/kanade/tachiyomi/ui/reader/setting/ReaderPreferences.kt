package eu.kanade.tachiyomi.ui.reader.setting

import dev.icerock.moko.resources.StringResource
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR

class ReaderPreferences(
    private val preferenceStore: PreferenceStore,
) {

    // region Display

    fun readingMode() = preferenceStore.getEnum("pref_text_reading_mode", ReadingMode.SCROLL)

    fun fontSize() = preferenceStore.getInt("pref_text_font_size", DEFAULT_FONT_SIZE)

    fun fontFamily() = preferenceStore.getEnum("pref_text_font_family", ReaderFont.SERIF)

    /** File name of an added font the reader uses instead of [fontFamily]; empty for none. */
    fun customFont() = preferenceStore.getString("pref_text_custom_font", "")

    fun lineHeight() = preferenceStore.getFloat("pref_text_line_height", 1.6f)

    fun paragraphSpacing() = preferenceStore.getFloat("pref_text_paragraph_spacing", 0.9f)

    fun paragraphIndent() = preferenceStore.getFloat("pref_text_paragraph_indent", 0f)

    fun textAlign() = preferenceStore.getEnum("pref_text_align", ReaderTextAlign.START)

    /** Bold the start of each word, as LNReader's bionic reading does. */
    fun bionicReading() = preferenceStore.getBoolean("pref_text_bionic", false)

    fun textSelection() = preferenceStore.getBoolean("pref_text_selection", true)

    fun horizontalMargin() = preferenceStore.getInt("pref_text_horizontal_margin", 20)

    fun verticalMargin() = preferenceStore.getInt("pref_text_vertical_margin", 24)

    fun theme() = preferenceStore.getEnum("pref_text_theme", ReaderTheme.FOLLOW_APP)

    /** Background and text colours of [ReaderTheme.CUSTOM], as ARGB. */
    fun customBackground() = preferenceStore.getInt("pref_text_custom_background", 0xFF292832.toInt())
    fun customForeground() = preferenceStore.getInt("pref_text_custom_foreground", 0xFFCCCCCC.toInt())

    fun showImages() = preferenceStore.getBoolean("pref_text_show_images", true)

    /** The [eu.kanade.tachiyomi.ui.reader.text.TextReplacement]s, as JSON. */
    fun textReplacements() = preferenceStore.getString("pref_text_replacements", "[]")

    // endregion

    // region Behaviour

    fun fullscreen() = preferenceStore.getBoolean("fullscreen", true)

    fun drawUnderCutout() = preferenceStore.getBoolean("cutout_short", true)

    fun keepScreenOn() = preferenceStore.getBoolean("pref_keep_screen_on_key", false)

    fun showProgress() = preferenceStore.getBoolean("pref_show_page_number_key", true)
    fun showStatusLine() = preferenceStore.getBoolean("pref_text_show_time_battery", false)

    fun readWithVolumeKeys() = preferenceStore.getBoolean("reader_volume_keys", false)

    fun readWithVolumeKeysInverted() = preferenceStore.getBoolean("reader_volume_keys_inverted", false)

    /** In scroll mode, a tap on the top or bottom third scrolls; paged mode always turns pages on a side tap. */
    fun tapToScroll() = preferenceStore.getBoolean("pref_text_tap_to_scroll", false)

    fun swipeBetweenChapters() = preferenceStore.getBoolean("pref_text_swipe_chapters", false)

    /** The scroll-mode seekbar stands on the right edge rather than across the bottom. */
    fun verticalSeekbar() = preferenceStore.getBoolean("pref_text_vertical_seekbar", true)

    fun pageTurnAnimation() = preferenceStore.getBoolean("pref_text_page_animation", true)

    /** 1 to [MAX_AUTO_SCROLL_SPEED]: how fast auto-scroll moves, or how soon it turns the page in paged mode. */
    fun autoScrollSpeed() = preferenceStore.getInt("pref_text_auto_scroll_speed", 4)

    fun speechRate() = preferenceStore.getFloat("pref_text_speech_rate", 1f)

    fun speechPitch() = preferenceStore.getFloat("pref_text_speech_pitch", 1f)

    /** Name of the engine voice to read with; empty for the one matching the novel's language. */
    fun speechVoice() = preferenceStore.getString("pref_text_speech_voice", "")

    /** Reading aloud opens the next chapter and carries on when a chapter ends. */
    fun speechContinue() = preferenceStore.getBoolean("pref_text_speech_continue", true)

    /**
     * In scroll mode, show the neighbouring chapters above and below this one, so reading carries on. Off, pulling
     * past either end of the chapter opens the neighbouring one.
     */
    fun appendNextChapter() = preferenceStore.getBoolean("pref_text_append_next_chapter", false)

    fun skipRead() = preferenceStore.getBoolean("skip_read", false)

    fun skipFiltered() = preferenceStore.getBoolean("skip_filtered", true)

    fun skipDupe() = preferenceStore.getBoolean("skip_dupe", false)

    // KMK --> in MB; the chapter text cache
    fun cacheSize() = preferenceStore.getString("pref_reader_cache_size", "75")
    // KMK <--

    // endregion

    enum class ReadingMode(val titleRes: StringResource, private val flag: Long) {
        SCROLL(KMR.strings.reader_mode_scroll, 1L),
        PAGED(KMR.strings.reader_mode_paged, 2L),
        ;

        companion object {
            /** The low bits of a novel's viewer flags hold its own reading mode; 0 means the default one. */
            const val FLAG_MASK = 0x7L

            fun fromFlags(flags: Long): ReadingMode? = entries.firstOrNull { it.flag == flags and FLAG_MASK }

            fun toFlags(flags: Long, mode: ReadingMode?): Long = (flags and FLAG_MASK.inv()) or (mode?.flag ?: 0L)
        }
    }

    /** System families, then the fonts LNReader bundles, by their own names. */
    enum class ReaderFont(val titleRes: StringResource?, val displayName: String? = null) {
        DEFAULT(MR.strings.label_default),
        SERIF(KMR.strings.reader_font_serif),
        SANS_SERIF(KMR.strings.reader_font_sans_serif),
        MONOSPACE(KMR.strings.reader_font_monospace),
        LORA(null, "Lora"),
        NUNITO(null, "Nunito"),
        NOTO_SANS(null, "Noto Sans"),
        OPEN_SANS(null, "Open Sans"),
        ARBUTUS_SLAB(null, "Arbutus Slab"),
        DOMINE(null, "Domine"),
        LATO(null, "Lato"),
        PT_SERIF(null, "PT Serif"),
        OPEN_DYSLEXIC(null, "OpenDyslexic"),
    }

    enum class ReaderTextAlign(val titleRes: StringResource) {
        START(KMR.strings.reader_align_start),
        CENTER(KMR.strings.reader_align_center),
        JUSTIFY(KMR.strings.reader_align_justify),
        END(KMR.strings.reader_align_end),
    }

    /** LNReader's preset colours, plus the app theme and a custom pair. */
    enum class ReaderTheme(val titleRes: StringResource, val background: Long = 0, val foreground: Long = 0) {
        FOLLOW_APP(KMR.strings.reader_theme_app),
        LIGHT(MR.strings.theme_light, 0xFFF5F5FA, 0xFF111111),
        SEPIA(KMR.strings.reader_theme_sepia, 0xFFF7DFC6, 0xFF593100),
        MINT(KMR.strings.reader_theme_mint, 0xFFDCE5E2, 0xFF000000),
        DUSK(KMR.strings.reader_theme_dusk, 0xFF292832, 0xFFCCCCCC),
        DARK(MR.strings.theme_dark, 0xFF1E1E1E, 0xFFDADADA),
        BLACK(KMR.strings.reader_theme_black, 0xFF000000, 0xB3FFFFFF),
        CUSTOM(KMR.strings.reader_theme_custom),
    }

    companion object {
        const val DEFAULT_FONT_SIZE = 18
        const val MIN_FONT_SIZE = 10
        const val MAX_FONT_SIZE = 50
        const val MAX_AUTO_SCROLL_SPEED = 20
    }
}
