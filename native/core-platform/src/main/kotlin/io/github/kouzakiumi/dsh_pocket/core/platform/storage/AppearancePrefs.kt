package io.github.kouzakiumi.dsh_pocket.core.platform.storage

/** Stable keys whose user-visible values were established by the Flutter app. */
object DshPrefsKeys {
    const val APP_LANGUAGE = "app_language"
    const val THEME_MODE = "theme_mode"
    const val ACCENT_SOURCE = "appearance.accent_source"
    const val ACCENT_PRESET = "appearance.preset"
    const val ACCENT_CUSTOM_COLOR = "appearance.custom_color"
    const val THEME_PACK = "appearance.theme_pack"
    const val NOTIFY_COLOR = "appearance.notify_color"
    const val UI_FONT = "ui_font"
    const val MONO_FONT = "mono_font"

    val APPEARANCE: Set<String> = setOf(
        APP_LANGUAGE,
        THEME_MODE,
        ACCENT_SOURCE,
        ACCENT_PRESET,
        ACCENT_CUSTOM_COLOR,
        THEME_PACK,
        NOTIFY_COLOR,
        UI_FONT,
        MONO_FONT,
    )
}

enum class AppLanguagePreference(val wireValue: String) {
    SYSTEM("system"),
    ZH("zh"),
    EN("en"),
    JA("ja"),
    RU("ru"),
    ES("es"),
    KO("ko");

    companion object {
        fun parse(raw: String?): AppLanguagePreference = entries.firstOrNull { it.wireValue == raw } ?: SYSTEM
    }
}

enum class ThemeModePreference(val wireValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun parse(raw: String?): ThemeModePreference = entries.firstOrNull { it.wireValue == raw } ?: SYSTEM
    }
}

enum class AccentSourcePreference(val wireValue: String) {
    PRESET("preset"),
    CUSTOM("custom"),
    WALLPAPER("wallpaper");

    companion object {
        fun parse(raw: String?): AccentSourcePreference = entries.firstOrNull { it.wireValue == raw } ?: PRESET
    }
}

enum class UiFontPreference(val wireValue: String) {
    FOLLOW_THEME("followTheme"),
    SYSTEM("system"),
    SOURCE_HAN("sourceHan");

    companion object {
        fun parse(raw: String?): UiFontPreference = entries.firstOrNull { it.wireValue == raw } ?: FOLLOW_THEME
    }
}

enum class MonoFontPreference(val wireValue: String) {
    FOLLOW_THEME("followTheme"),
    JET_BRAINS("jetBrains"),
    MAPLE("maple"),
    SYSTEM("system");

    companion object {
        fun parse(raw: String?): MonoFontPreference = entries.firstOrNull { it.wireValue == raw } ?: FOLLOW_THEME
    }
}

/** Appearance state needed before the first native frame. */
data class AppearanceSnapshot(
    val language: AppLanguagePreference,
    val themeMode: ThemeModePreference,
    val accentSource: AccentSourcePreference,
    val accentPresetId: String,
    /** ARGB channels packed in the low 32 bits, matching the Flutter `int`. */
    val accentCustomColor: Long,
    val themePackId: String?,
    /** Last light-mode accent published for native notification channels, if any. */
    val notifyColor: Long?,
    val uiFont: UiFontPreference,
    val monoFont: MonoFontPreference,
)

/**
 * Typed facade over [PrefsStore] for language and theme. It deliberately keeps
 * raw ids (preset/theme-pack) as stored; `core-design` owns validation against
 * the theme catalog and its fallback rendering rules.
 */
class AppearancePrefs(private val prefs: PrefsStore) {
    fun snapshot(): AppearanceSnapshot = AppearanceSnapshot(
        language = language(),
        themeMode = themeMode(),
        accentSource = accentSource(),
        accentPresetId = prefs.string(DshPrefsKeys.ACCENT_PRESET) ?: DEFAULT_ACCENT_PRESET,
        accentCustomColor = prefs.long(DshPrefsKeys.ACCENT_CUSTOM_COLOR) ?: DEFAULT_CUSTOM_COLOR,
        themePackId = prefs.string(DshPrefsKeys.THEME_PACK),
        notifyColor = prefs.long(DshPrefsKeys.NOTIFY_COLOR),
        uiFont = uiFont(),
        monoFont = monoFont(),
    )

    fun language(): AppLanguagePreference = AppLanguagePreference.parse(prefs.string(DshPrefsKeys.APP_LANGUAGE))
    fun themeMode(): ThemeModePreference = ThemeModePreference.parse(prefs.string(DshPrefsKeys.THEME_MODE))
    fun accentSource(): AccentSourcePreference = AccentSourcePreference.parse(prefs.string(DshPrefsKeys.ACCENT_SOURCE))
    fun notifyColor(): Long? = prefs.long(DshPrefsKeys.NOTIFY_COLOR)
    fun uiFont(): UiFontPreference = UiFontPreference.parse(prefs.string(DshPrefsKeys.UI_FONT))
    fun monoFont(): MonoFontPreference = MonoFontPreference.parse(prefs.string(DshPrefsKeys.MONO_FONT))

    fun setLanguage(value: AppLanguagePreference): Boolean = prefs.putString(DshPrefsKeys.APP_LANGUAGE, value.wireValue)
    fun setThemeMode(value: ThemeModePreference): Boolean = prefs.putString(DshPrefsKeys.THEME_MODE, value.wireValue)
    fun setAccentSource(value: AccentSourcePreference): Boolean = prefs.putString(DshPrefsKeys.ACCENT_SOURCE, value.wireValue)
    fun setAccentPreset(id: String): Boolean = prefs.putString(DshPrefsKeys.ACCENT_PRESET, id)
    fun setAccentCustomColor(argb: Long): Boolean = prefs.putLong(DshPrefsKeys.ACCENT_CUSTOM_COLOR, argb)
    fun setThemePack(id: String?): Boolean = id?.let { prefs.putString(DshPrefsKeys.THEME_PACK, it) } ?: prefs.remove(DshPrefsKeys.THEME_PACK)
    fun setNotifyColor(argb: Long?): Boolean = argb?.let { prefs.putLong(DshPrefsKeys.NOTIFY_COLOR, it) } ?: prefs.remove(DshPrefsKeys.NOTIFY_COLOR)
    fun setUiFont(value: UiFontPreference): Boolean = prefs.putString(DshPrefsKeys.UI_FONT, value.wireValue)
    fun setMonoFont(value: MonoFontPreference): Boolean = prefs.putString(DshPrefsKeys.MONO_FONT, value.wireValue)

    companion object {
        const val DEFAULT_ACCENT_PRESET = "mist"
        const val DEFAULT_CUSTOM_COLOR = 0xFF5F7A55L
    }
}
