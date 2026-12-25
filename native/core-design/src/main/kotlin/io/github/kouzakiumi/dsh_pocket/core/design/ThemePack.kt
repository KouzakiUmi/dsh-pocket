package io.github.kouzakiumi.dsh_pocket.core.design

/** Prefix added to local folder IDs for imported or user-created theme packs. */
const val USER_THEME_PREFIX = "user-"

fun isUserThemeId(id: String): Boolean = id.startsWith(USER_THEME_PREFIX)

/** Maps a public theme ID to its local storage folder ID without collisions. */
fun userThemeIdFor(publicId: String): String = "$USER_THEME_PREFIX$publicId"

/** Inverse of [userThemeIdFor] for a local storage folder ID. */
fun publicThemeIdFor(localId: String): String =
    if (isUserThemeId(localId)) localId.substring(USER_THEME_PREFIX.length) else localId

internal val THEME_ID_PATTERN = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
internal val HEX_COLOR_PATTERN = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
internal val ASSET_NAME_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$")
val THEME_IMAGE_EXTENSIONS: List<String> = listOf(".png", ".webp", ".gif")
val THEME_FONT_EXTENSIONS: List<String> = listOf(".ttf", ".otf")

fun isValidThemeId(value: String?): Boolean =
    value != null && value.length <= 40 && THEME_ID_PATTERN.matches(value)

fun isSafeThemeAssetName(value: String?, allowedExtensions: List<String>): Boolean {
    if (value.isNullOrEmpty() || value.length > 80) return false
    if (!ASSET_NAME_PATTERN.matches(value) || value.contains("..")) return false
    val lower = value.lowercase()
    return allowedExtensions.any { lower.endsWith(it) }
}

/** Parses `#RRGGBB` or `#AARRGGBB` into an ARGB Int, or null when invalid. */
fun parseThemeHexColor(value: String?): Int? {
    if (value == null) return null
    val trimmed = value.trim()
    if (!HEX_COLOR_PATTERN.matches(trimmed)) return null
    val hex = trimmed.substring(1)
    val parsed = hex.toLongOrNull(16) ?: return null
    return if (hex.length == 6) {
        (0xFF000000L or parsed).toInt()
    } else {
        parsed.toInt()
    }
}

/** Formats an ARGB Int as `#RRGGBB` (when opaque and [includeAlpha] is false) or `#AARRGGBB`. */
fun formatThemeHexColor(argb: Int, includeAlpha: Boolean = false): String {
    val unsigned = argb.toLong() and 0xFFFFFFFFL
    return if (!includeAlpha && (unsigned ushr 24) == 0xFFL) {
        "#%06X".format(unsigned and 0xFFFFFFL)
    } else {
        "#%08X".format(unsigned)
    }
}

enum class ThemeSurfacePreset { glass, paper, flat, outlined, elevated }
enum class ThemeBackdropPattern { none, dots, grid, lines, diagonal, grain, cross, waves }
enum class ThemeBackdropGradient { vertical, diagonal, horizontal, radial }
enum class ThemeGlowLayout { corners, top, bottom, center }
enum class ThemeBackdropAlign { center, top, bottom }
enum class ThemeCornerStyle { squircle, round, bevel }
enum class ThemeBubbleCorners { uniform, tail, leaf }
enum class ThemeHeaderStyle { glass, ghost, outlined, minimal }
enum class ThemeHeaderTitleFont { ui, heading, code }
enum class ThemeComposerStyle { floatingGlass, solidPaper, outlined }
enum class ThemeSendButtonStyle { primary, ink, tonal, outlined }
enum class ThemeSendButtonShape { circle, squircle, square }
enum class ThemeUserBubbleStyle { soft, outlined, accent, minimal, gradient }
enum class ThemeAssistantStyle { plain, card, leftRule, quote, glass }
enum class ThemeSuggestionCardStyle { glass, paper, outlined, minimal }
enum class ThemeCodeBlockStyle { well, outlined, card }
enum class ThemeCodeHeaderStyle { bar, plain }
enum class ThemeTurnDivider { none, hairline, dashed, dots, fade }
enum class ThemeHeadingStyle { plain, accent, underline, marker }
enum class ThemeBulletStyle { dot, dash, diamond, arrow, square }
enum class ThemeEmptyLayout { centered, editorial, compact }
enum class ThemeHeroStyle { whale, badge, customImage, hidden, glyph, seal }
enum class ThemeSuggestionsDisplay { expanded, collapsible, grid }

/** Short bilingual copy carried inside a theme pack. Chinese reads [zh]; other locales read [en]. */
data class ThemeLocalizedText(
    val zh: String? = null,
    val en: String? = null,
) {
    fun resolve(languageCode: String?): String? =
        if (languageCode == null || languageCode.startsWith("zh")) zh ?: en else en ?: zh
}

data class ThemeColorOverrides(
    val backdropTop: Int? = null,
    val backdropBottom: Int? = null,
    val glowPrimary: Int? = null,
    val glowSecondary: Int? = null,
    val surface: Int? = null,
    val onSurface: Int? = null,
    val onSurfaceVariant: Int? = null,
    val outline: Int? = null,
    val outlineVariant: Int? = null,
    val primary: Int? = null,
    val onPrimary: Int? = null,
    val primaryContainer: Int? = null,
    val onPrimaryContainer: Int? = null,
    val userBubble: Int? = null,
    val onUserBubble: Int? = null,
    val assistantBubble: Int? = null,
    val onAssistantBubble: Int? = null,
    val codeWellBg: Int? = null,
    val codeWellHeader: Int? = null,
    val codeWellFg: Int? = null,
    val codeWellBorder: Int? = null,
    val link: Int? = null,
    val heading: Int? = null,
    val rule: Int? = null,
    val userBubbleBorder: Int? = null,
    val assistantBorder: Int? = null,
    val composerFill: Int? = null,
    val composerBorder: Int? = null,
    val sendButton: Int? = null,
    val onSendButton: Int? = null,
    val inlineCodeBg: Int? = null,
    val inlineCodeFg: Int? = null,
    val patternInk: Int? = null,
    val cardFill: Int? = null,
    val chromeFill: Int? = null,
    val sheetFill: Int? = null,
    val hairline: Int? = null,
    val textTertiary: Int? = null,
    val success: Int? = null,
    val warning: Int? = null,
    val danger: Int? = null,
    val info: Int? = null,
    val syntaxKeyword: Int? = null,
    val syntaxString: Int? = null,
    val syntaxNumber: Int? = null,
    val syntaxComment: Int? = null,
    val syntaxFunction: Int? = null,
    val syntaxType: Int? = null,
) {
    val isEmpty: Boolean
        get() = TOKEN_KEYS.all { this[it] == null }

    operator fun get(key: String): Int? = when (key) {
        "backdropTop" -> backdropTop
        "backdropBottom" -> backdropBottom
        "glowPrimary" -> glowPrimary
        "glowSecondary" -> glowSecondary
        "surface" -> surface
        "onSurface" -> onSurface
        "onSurfaceVariant" -> onSurfaceVariant
        "outline" -> outline
        "outlineVariant" -> outlineVariant
        "primary" -> primary
        "onPrimary" -> onPrimary
        "primaryContainer" -> primaryContainer
        "onPrimaryContainer" -> onPrimaryContainer
        "userBubble" -> userBubble
        "onUserBubble" -> onUserBubble
        "assistantBubble" -> assistantBubble
        "onAssistantBubble" -> onAssistantBubble
        "codeWellBg" -> codeWellBg
        "codeWellHeader" -> codeWellHeader
        "codeWellFg" -> codeWellFg
        "codeWellBorder" -> codeWellBorder
        "link" -> link
        "heading" -> heading
        "rule" -> rule
        "userBubbleBorder" -> userBubbleBorder
        "assistantBorder" -> assistantBorder
        "composerFill" -> composerFill
        "composerBorder" -> composerBorder
        "sendButton" -> sendButton
        "onSendButton" -> onSendButton
        "inlineCodeBg" -> inlineCodeBg
        "inlineCodeFg" -> inlineCodeFg
        "patternInk" -> patternInk
        "cardFill" -> cardFill
        "chromeFill" -> chromeFill
        "sheetFill" -> sheetFill
        "hairline" -> hairline
        "textTertiary" -> textTertiary
        "success" -> success
        "warning" -> warning
        "danger" -> danger
        "info" -> info
        "syntaxKeyword" -> syntaxKeyword
        "syntaxString" -> syntaxString
        "syntaxNumber" -> syntaxNumber
        "syntaxComment" -> syntaxComment
        "syntaxFunction" -> syntaxFunction
        "syntaxType" -> syntaxType
        else -> null
    }

    fun withToken(key: String, argb: Int?): ThemeColorOverrides {
        require(key in TOKEN_KEY_SET) { "$key is not a color token" }
        val map = TOKEN_KEYS.associateWith { this[it] }.toMutableMap()
        map[key] = argb
        return fromMap(map)
    }

    companion object {
        val TOKEN_KEYS: List<String> = listOf(
            "backdropTop",
            "backdropBottom",
            "glowPrimary",
            "glowSecondary",
            "surface",
            "onSurface",
            "onSurfaceVariant",
            "outline",
            "outlineVariant",
            "primary",
            "onPrimary",
            "primaryContainer",
            "onPrimaryContainer",
            "userBubble",
            "onUserBubble",
            "assistantBubble",
            "onAssistantBubble",
            "codeWellBg",
            "codeWellHeader",
            "codeWellFg",
            "codeWellBorder",
            "link",
            "heading",
            "rule",
            "userBubbleBorder",
            "assistantBorder",
            "composerFill",
            "composerBorder",
            "sendButton",
            "onSendButton",
            "inlineCodeBg",
            "inlineCodeFg",
            "patternInk",
            "cardFill",
            "chromeFill",
            "sheetFill",
            "hairline",
            "textTertiary",
            "success",
            "warning",
            "danger",
            "info",
            "syntaxKeyword",
            "syntaxString",
            "syntaxNumber",
            "syntaxComment",
            "syntaxFunction",
            "syntaxType",
        )

        internal val TOKEN_KEY_SET: Set<String> = TOKEN_KEYS.toSet()

        fun fromMap(values: Map<String, Int?>): ThemeColorOverrides = ThemeColorOverrides(
            backdropTop = values["backdropTop"],
            backdropBottom = values["backdropBottom"],
            glowPrimary = values["glowPrimary"],
            glowSecondary = values["glowSecondary"],
            surface = values["surface"],
            onSurface = values["onSurface"],
            onSurfaceVariant = values["onSurfaceVariant"],
            outline = values["outline"],
            outlineVariant = values["outlineVariant"],
            primary = values["primary"],
            onPrimary = values["onPrimary"],
            primaryContainer = values["primaryContainer"],
            onPrimaryContainer = values["onPrimaryContainer"],
            userBubble = values["userBubble"],
            onUserBubble = values["onUserBubble"],
            assistantBubble = values["assistantBubble"],
            onAssistantBubble = values["onAssistantBubble"],
            codeWellBg = values["codeWellBg"],
            codeWellHeader = values["codeWellHeader"],
            codeWellFg = values["codeWellFg"],
            codeWellBorder = values["codeWellBorder"],
            link = values["link"],
            heading = values["heading"],
            rule = values["rule"],
            userBubbleBorder = values["userBubbleBorder"],
            assistantBorder = values["assistantBorder"],
            composerFill = values["composerFill"],
            composerBorder = values["composerBorder"],
            sendButton = values["sendButton"],
            onSendButton = values["onSendButton"],
            inlineCodeBg = values["inlineCodeBg"],
            inlineCodeFg = values["inlineCodeFg"],
            patternInk = values["patternInk"],
            cardFill = values["cardFill"],
            chromeFill = values["chromeFill"],
            sheetFill = values["sheetFill"],
            hairline = values["hairline"],
            textTertiary = values["textTertiary"],
            success = values["success"],
            warning = values["warning"],
            danger = values["danger"],
            info = values["info"],
            syntaxKeyword = values["syntaxKeyword"],
            syntaxString = values["syntaxString"],
            syntaxNumber = values["syntaxNumber"],
            syntaxComment = values["syntaxComment"],
            syntaxFunction = values["syntaxFunction"],
            syntaxType = values["syntaxType"],
        )
    }
}

data class ThemePaletteSpec(
    val seed: Int = 0xFF4B67B4.toInt(),
    val seedDark: Int? = null,
    val tintHue: Double? = null,
    val tintChroma: Double = 1.0,
    val glowOpacity: Double = 1.0,
    val light: ThemeColorOverrides = ThemeColorOverrides(),
    val dark: ThemeColorOverrides = ThemeColorOverrides(),
)

data class ThemeSurfaceSpec(
    val preset: ThemeSurfacePreset = ThemeSurfacePreset.glass,
    val chromeBlur: Double? = null,
    val sheetBlur: Double? = null,
    val cardOpacity: Double? = null,
    val pillOpacity: Double? = null,
    val hairlineWidth: Double? = null,
    val rimOpacity: Double? = null,
    val shadowOpacity: Double? = null,
    val backdropImage: String? = null,
    val backdropOpacity: Double = 0.18,
    val backdropRepeat: Boolean = false,
    val backdropAnimate: Boolean = true,
    val backdropBlur: Double = 0.0,
    val backdropAlign: ThemeBackdropAlign = ThemeBackdropAlign.center,
    val pattern: ThemeBackdropPattern = ThemeBackdropPattern.none,
    val patternOpacity: Double = 0.06,
    val patternScale: Double = 1.0,
    val glowLayout: ThemeGlowLayout = ThemeGlowLayout.corners,
    val backdropGradient: ThemeBackdropGradient = ThemeBackdropGradient.vertical,
)

data class ThemeTypographySpec(
    val uiFont: String = "system",
    val readingFont: String = "system",
    val headingFont: String = "system",
    val codeFont: String = "JetBrainsMono",
    val readingScale: Double = 1.0,
    val readingLineHeight: Double = 1.55,
    val headingScale: Double = 1.0,
    val readingLetterSpacing: Double = 0.0,
    val headingLetterSpacing: Double = 0.0,
    val headingWeight: Int? = null,
    val codeScale: Double = 1.0,
) {
    val referencedFontFiles: Set<String>
        get() = buildSet {
            if (isCustomFontAsset(uiFont)) add(uiFont)
            if (isCustomFontAsset(readingFont)) add(readingFont)
            if (isCustomFontAsset(headingFont)) add(headingFont)
            if (isCustomFontAsset(codeFont)) add(codeFont)
        }

    companion object {
        val BUILT_IN_ROLES: Set<String> = setOf("system", "serif", "mono", "JetBrainsMono", "monospace")

        fun isCustomFontAsset(value: String): Boolean = value !in BUILT_IN_ROLES
    }
}

data class ThemeShapeSpec(
    val cornerScale: Double = 1.0,
    val borderWidth: Double = 0.5,
    val turnGap: Double = 24.0,
    val inTurnGap: Double = 8.0,
    val gutter: Double = 16.0,
    val cornerStyle: ThemeCornerStyle = ThemeCornerStyle.squircle,
    val bubbleCorners: ThemeBubbleCorners = ThemeBubbleCorners.uniform,
    val bubbleRadius: Double? = null,
    val cardRadius: Double? = null,
    val codeRadius: Double? = null,
    val composerRadius: Double? = null,
    val bubblePadH: Double = 16.0,
    val bubblePadV: Double = 8.0,
    val bubbleMaxWidth: Double = 0.82,
)

data class ThemeComponentSpec(
    val headerStyle: ThemeHeaderStyle = ThemeHeaderStyle.glass,
    val composerStyle: ThemeComposerStyle = ThemeComposerStyle.floatingGlass,
    val sendButtonStyle: ThemeSendButtonStyle = ThemeSendButtonStyle.primary,
    val userBubbleStyle: ThemeUserBubbleStyle = ThemeUserBubbleStyle.soft,
    val assistantStyle: ThemeAssistantStyle = ThemeAssistantStyle.plain,
    val useReadingFontForReply: Boolean = false,
    val suggestionCardStyle: ThemeSuggestionCardStyle = ThemeSuggestionCardStyle.glass,
    val codeBlockStyle: ThemeCodeBlockStyle = ThemeCodeBlockStyle.well,
    val sendButtonShape: ThemeSendButtonShape = ThemeSendButtonShape.circle,
    val codeHeaderStyle: ThemeCodeHeaderStyle = ThemeCodeHeaderStyle.bar,
    val turnDivider: ThemeTurnDivider = ThemeTurnDivider.none,
    val headingStyle: ThemeHeadingStyle = ThemeHeadingStyle.plain,
    val bulletStyle: ThemeBulletStyle = ThemeBulletStyle.dot,
    val headerTitleFont: ThemeHeaderTitleFont = ThemeHeaderTitleFont.ui,
    val userLabel: ThemeLocalizedText? = null,
    val assistantLabel: ThemeLocalizedText? = null,
    val assistantAvatar: String? = null,
    val userAvatar: String? = null,
    val composerHint: ThemeLocalizedText? = null,
)

data class ThemeEmptyStateSpec(
    val layout: ThemeEmptyLayout = ThemeEmptyLayout.centered,
    val heroStyle: ThemeHeroStyle = ThemeHeroStyle.whale,
    val heroImage: String? = null,
    val useReadingFontForGreeting: Boolean = false,
    val showConnectedSubtitle: Boolean = true,
    val suggestionsDisplay: ThemeSuggestionsDisplay = ThemeSuggestionsDisplay.expanded,
    val heroGlyph: String? = null,
    val heroScale: Double = 1.0,
    val greeting: ThemeLocalizedText? = null,
    val subtitle: ThemeLocalizedText? = null,
)

/** Declarative theme pack model (schema 1), matching `app/lib/themes/theme_pack.dart`. */
data class ThemePack(
    val id: String,
    val name: String,
    val titleZh: String? = null,
    val titleEn: String? = null,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val author: String? = null,
    val license: String? = null,
    val source: String? = null,
    val palette: ThemePaletteSpec = ThemePaletteSpec(),
    val surfaces: ThemeSurfaceSpec = ThemeSurfaceSpec(),
    val typography: ThemeTypographySpec = ThemeTypographySpec(),
    val shapes: ThemeShapeSpec = ThemeShapeSpec(),
    val components: ThemeComponentSpec = ThemeComponentSpec(),
    val emptyState: ThemeEmptyStateSpec = ThemeEmptyStateSpec(),
    val folderPath: String? = null,
    val assetRevision: Int = 0,
) {
    val publicId: String
        get() = if (folderPath != null) publicThemeIdFor(id) else id

    val referencedImages: Set<String>
        get() = buildSet {
            surfaces.backdropImage?.let { add(it) }
            emptyState.heroImage?.let { add(it) }
            components.assistantAvatar?.let { add(it) }
            components.userAvatar?.let { add(it) }
        }

    val referencedFonts: Set<String>
        get() = typography.referencedFontFiles

    fun displayName(languageCode: String? = null): String {
        if (languageCode != null && !languageCode.startsWith("zh") && !titleEn.isNullOrBlank()) {
            return titleEn.trim()
        }
        if (languageCode != null && languageCode.startsWith("zh") && !titleZh.isNullOrBlank()) {
            return titleZh.trim()
        }
        return name
    }

    companion object {
        val PAPER = ThemePack(
            id = "paper",
            name = "纸墨书卷",
            titleZh = "纸墨书卷",
            titleEn = "Paper & Ink",
            description = "宣纸的细颗粒、朱砂印章、宋体长文和书页间的三点分隔。",
            tags = listOf("纸墨", "阅读", "衬线"),
            palette = ThemePaletteSpec(
                seed = 0xFFA14732.toInt(),
                seedDark = 0xFFE4A58C.toInt(),
                tintHue = 74.0,
                tintChroma = 0.30,
                glowOpacity = 0.0,
                light = ThemeColorOverrides(
                    backdropTop = 0xFFF7F4EC.toInt(),
                    backdropBottom = 0xFFF3EEE2.toInt(),
                    surface = 0xFFF7F4EC.toInt(),
                    onSurface = 0xFF1F1D19.toInt(),
                    onSurfaceVariant = 0xFF5A544B.toInt(),
                    textTertiary = 0xFF7D7467.toInt(),
                    outlineVariant = 0xFFDDD6C8.toInt(),
                    heading = 0xFF2B221C.toInt(),
                    link = 0xFF33577A.toInt(),
                    rule = 0xFFA14732.toInt(),
                    userBubble = 0xFFEAE3D4.toInt(),
                    onUserBubble = 0xFF1F1E1B.toInt(),
                    userBubbleBorder = 0xFFD9CFBD.toInt(),
                    composerFill = 0xFFFBF8F1.toInt(),
                    composerBorder = 0xFFD6CEC0.toInt(),
                    codeWellBg = 0xFFEFEBE1.toInt(),
                    codeWellHeader = 0xFFE7E1D4.toInt(),
                    codeWellFg = 0xFF24211C.toInt(),
                    codeWellBorder = 0xFFD9D1C2.toInt(),
                    inlineCodeBg = 0xFFEDE6D8.toInt(),
                    inlineCodeFg = 0xFF873927.toInt(),
                    syntaxKeyword = 0xFFA14732.toInt(),
                    syntaxString = 0xFF5F6F32.toInt(),
                    syntaxNumber = 0xFF96611A.toInt(),
                    syntaxComment = 0xFF968D7C.toInt(),
                    syntaxFunction = 0xFF2F4F6F.toInt(),
                    syntaxType = 0xFF7A4A63.toInt(),
                    patternInk = 0xFF5A4A3A.toInt(),
                ),
                dark = ThemeColorOverrides(
                    backdropTop = 0xFF181614.toInt(),
                    backdropBottom = 0xFF141210.toInt(),
                    surface = 0xFF181614.toInt(),
                    onSurface = 0xFFECE7DE.toInt(),
                    onSurfaceVariant = 0xFFB4ACA0.toInt(),
                    textTertiary = 0xFF92897D.toInt(),
                    outlineVariant = 0xFF332E29.toInt(),
                    heading = 0xFFF2E7D8.toInt(),
                    rule = 0xFFE4A58C.toInt(),
                    userBubble = 0xFF2F2A25.toInt(),
                    onUserBubble = 0xFFECE9E2.toInt(),
                    userBubbleBorder = 0xFF423B33.toInt(),
                    composerFill = 0xFF211E1A.toInt(),
                    composerBorder = 0xFF3B352E.toInt(),
                    codeWellBg = 0xFF211E1B.toInt(),
                    codeWellHeader = 0xFF282420.toInt(),
                    codeWellFg = 0xFFEAE4DA.toInt(),
                    codeWellBorder = 0xFF3A342E.toInt(),
                    inlineCodeBg = 0xFF2A2521.toInt(),
                    inlineCodeFg = 0xFFE4A58C.toInt(),
                    syntaxKeyword = 0xFFE4A58C.toInt(),
                    syntaxString = 0xFFB5C28A.toInt(),
                    syntaxNumber = 0xFFE0B872.toInt(),
                    syntaxComment = 0xFF7F776B.toInt(),
                    syntaxFunction = 0xFF9DB8D2.toInt(),
                    syntaxType = 0xFFCFA6C0.toInt(),
                    patternInk = 0xFFE8DCC8.toInt(),
                ),
            ),
            surfaces = ThemeSurfaceSpec(
                preset = ThemeSurfacePreset.paper,
                hairlineWidth = 1.0,
                pattern = ThemeBackdropPattern.grain,
                patternOpacity = 0.05,
            ),
            typography = ThemeTypographySpec(
                readingFont = "serif",
                headingFont = "serif",
                readingLineHeight = 1.72,
                readingLetterSpacing = 0.2,
                headingScale = 1.12,
                headingLetterSpacing = 0.6,
                headingWeight = 600,
            ),
            shapes = ThemeShapeSpec(cornerScale = 0.7, borderWidth = 1.0, turnGap = 30.0),
            components = ThemeComponentSpec(
                headerStyle = ThemeHeaderStyle.ghost,
                composerStyle = ThemeComposerStyle.solidPaper,
                sendButtonStyle = ThemeSendButtonStyle.ink,
                sendButtonShape = ThemeSendButtonShape.squircle,
                userBubbleStyle = ThemeUserBubbleStyle.soft,
                assistantStyle = ThemeAssistantStyle.plain,
                useReadingFontForReply = true,
                suggestionCardStyle = ThemeSuggestionCardStyle.paper,
                codeBlockStyle = ThemeCodeBlockStyle.outlined,
                codeHeaderStyle = ThemeCodeHeaderStyle.plain,
                turnDivider = ThemeTurnDivider.dots,
                headingStyle = ThemeHeadingStyle.underline,
                headerTitleFont = ThemeHeaderTitleFont.heading,
                composerHint = ThemeLocalizedText(zh = "落笔…", en = "Write…"),
            ),
            emptyState = ThemeEmptyStateSpec(
                layout = ThemeEmptyLayout.centered,
                heroStyle = ThemeHeroStyle.seal,
                heroGlyph = "墨",
                useReadingFontForGreeting = true,
                showConnectedSubtitle = false,
                greeting = ThemeLocalizedText(zh = "见字如面", en = "Pen to paper"),
                suggestionsDisplay = ThemeSuggestionsDisplay.expanded,
            ),
        )

        val BAMBOO_CELADON = ThemePack(
            id = "bamboo-celadon",
            name = "竹韵青瓷",
            titleZh = "竹韵青瓷",
            titleEn = "Bamboo Celadon",
            description = "一汪青瓷釉色自天光晕开，暗浮水波与竹叶气泡，回复循着青竹细线落笔。",
            tags = listOf("国风", "青瓷", "雅致"),
            palette = ThemePaletteSpec(
                seed = 0xFF2B6A58.toInt(),
                seedDark = 0xFF7FC7B0.toInt(),
                tintHue = 162.0,
                tintChroma = 0.42,
                glowOpacity = 0.62,
                light = ThemeColorOverrides(
                    backdropTop = 0xFFEBF4EF.toInt(),
                    backdropBottom = 0xFFF7FAF8.toInt(),
                    glowPrimary = 0xFFA2D6C4.toInt(),
                    glowSecondary = 0xFFCBE2E8.toInt(),
                    chromeFill = 0xCCF4FAF6.toInt(),
                    textTertiary = 0xFF5D766D.toInt(),
                    heading = 0xFF194B3E.toInt(),
                    link = 0xFF1F6A62.toInt(),
                    userBubble = 0xFFD9EAE2.toInt(),
                    onUserBubble = 0xFF14322A.toInt(),
                    userBubbleBorder = 0xFFB4D3C6.toInt(),
                    composerFill = 0xE6F7FBF8.toInt(),
                    composerBorder = 0xFFBDD8CC.toInt(),
                    sendButton = 0xFF2B6A58.toInt(),
                    onSendButton = 0xFFF4FAF7.toInt(),
                    rule = 0xFF4E9A82.toInt(),
                    codeWellBg = 0xFFE9F0EC.toInt(),
                    codeWellHeader = 0xFFDFEAE4.toInt(),
                    codeWellBorder = 0xFFC9DBD2.toInt(),
                    inlineCodeBg = 0xFFE2EEE8.toInt(),
                    inlineCodeFg = 0xFF1F5445.toInt(),
                    syntaxKeyword = 0xFF1F6B57.toInt(),
                    syntaxString = 0xFF8A6A2A.toInt(),
                    syntaxNumber = 0xFF9A5B3A.toInt(),
                    syntaxComment = 0xFF8A9A92.toInt(),
                    syntaxFunction = 0xFF2A5F86.toInt(),
                    syntaxType = 0xFF4F5F9A.toInt(),
                    patternInk = 0xFF2B6A58.toInt(),
                ),
                dark = ThemeColorOverrides(
                    backdropTop = 0xFF111A17.toInt(),
                    backdropBottom = 0xFF17211D.toInt(),
                    glowPrimary = 0xFF2E6B58.toInt(),
                    glowSecondary = 0xFF2A4E59.toInt(),
                    chromeFill = 0xCC182420.toInt(),
                    textTertiary = 0xFF7D978D.toInt(),
                    heading = 0xFF9BE0C9.toInt(),
                    link = 0xFF7FC7B0.toInt(),
                    userBubble = 0xFF21332C.toInt(),
                    onUserBubble = 0xFFE4EFEA.toInt(),
                    userBubbleBorder = 0xFF345247.toInt(),
                    composerFill = 0xE61B2924.toInt(),
                    composerBorder = 0xFF324F44.toInt(),
                    sendButton = 0xFF7FC7B0.toInt(),
                    onSendButton = 0xFF0E261F.toInt(),
                    rule = 0xFF7FC7B0.toInt(),
                    codeWellBg = 0xFF1A2521.toInt(),
                    codeWellHeader = 0xFF202E29.toInt(),
                    codeWellBorder = 0xFF2E423B.toInt(),
                    inlineCodeBg = 0xFF1F2E29.toInt(),
                    inlineCodeFg = 0xFF9AD6C2.toInt(),
                    syntaxKeyword = 0xFF7FC7B0.toInt(),
                    syntaxString = 0xFFD9C48A.toInt(),
                    syntaxNumber = 0xFFE0A583.toInt(),
                    syntaxComment = 0xFF6E8279.toInt(),
                    syntaxFunction = 0xFF8FBDE0.toInt(),
                    syntaxType = 0xFFA9B4E6.toInt(),
                    patternInk = 0xFF7FC7B0.toInt(),
                ),
            ),
            surfaces = ThemeSurfaceSpec(
                preset = ThemeSurfacePreset.glass,
                chromeBlur = 14.0,
                cardOpacity = 0.72,
                hairlineWidth = 0.8,
                pattern = ThemeBackdropPattern.waves,
                patternOpacity = 0.045,
                patternScale = 1.25,
                glowLayout = ThemeGlowLayout.center,
                backdropGradient = ThemeBackdropGradient.radial,
            ),
            typography = ThemeTypographySpec(
                readingFont = "serif",
                headingFont = "serif",
                readingLineHeight = 1.66,
                readingLetterSpacing = 0.1,
                headingScale = 1.08,
                headingLetterSpacing = 1.0,
            ),
            shapes = ThemeShapeSpec(
                cornerScale = 1.05,
                borderWidth = 0.8,
                turnGap = 26.0,
                bubbleCorners = ThemeBubbleCorners.leaf,
            ),
            components = ThemeComponentSpec(
                headerStyle = ThemeHeaderStyle.glass,
                composerStyle = ThemeComposerStyle.floatingGlass,
                sendButtonStyle = ThemeSendButtonStyle.primary,
                userBubbleStyle = ThemeUserBubbleStyle.outlined,
                assistantStyle = ThemeAssistantStyle.leftRule,
                useReadingFontForReply = true,
                suggestionCardStyle = ThemeSuggestionCardStyle.paper,
                codeBlockStyle = ThemeCodeBlockStyle.well,
                turnDivider = ThemeTurnDivider.fade,
                headingStyle = ThemeHeadingStyle.marker,
                bulletStyle = ThemeBulletStyle.diamond,
                composerHint = ThemeLocalizedText(zh = "清风落墨…", en = "Share a thought…"),
            ),
            emptyState = ThemeEmptyStateSpec(
                layout = ThemeEmptyLayout.centered,
                heroStyle = ThemeHeroStyle.glyph,
                heroGlyph = "竹",
                heroScale = 1.1,
                useReadingFontForGreeting = true,
                showConnectedSubtitle = true,
                greeting = ThemeLocalizedText(zh = "清风徐来", en = "A quiet breeze"),
                subtitle = ThemeLocalizedText(zh = "慢慢说，不着急", en = "Take your time"),
                suggestionsDisplay = ThemeSuggestionsDisplay.grid,
            ),
        )

        val TERMINAL_NOIR = ThemePack(
            id = "terminal-noir",
            name = "极夜终端",
            titleZh = "极夜终端",
            titleEn = "Terminal Noir",
            description = "切角荧光线框、精密工程坐标网格、全等宽排版，每句话自带终端提示符。",
            tags = listOf("终端", "等宽", "极简"),
            palette = ThemePaletteSpec(
                seed = 0xFF0D736A.toInt(),
                seedDark = 0xFF2DD4BF.toInt(),
                tintHue = 192.0,
                tintChroma = 0.16,
                glowOpacity = 0.16,
                light = ThemeColorOverrides(
                    backdropTop = 0xFFF2F5F4.toInt(),
                    backdropBottom = 0xFFECF1F0.toInt(),
                    chromeFill = 0xF0F4F7F6.toInt(),
                    textTertiary = 0xFF5E7370.toInt(),
                    userBubble = 0xFFE3ECEA.toInt(),
                    onUserBubble = 0xFF102422.toInt(),
                    userBubbleBorder = 0xFF9DC4BE.toInt(),
                    composerFill = 0xFFF8FAFA.toInt(),
                    composerBorder = 0xFF8FB8B2.toInt(),
                    sendButton = 0xFF0D736A.toInt(),
                    onSendButton = 0xFFF2FBF9.toInt(),
                    heading = 0xFF0D736A.toInt(),
                    link = 0xFF0D736A.toInt(),
                    rule = 0xFF0D736A.toInt(),
                    codeWellBg = 0xFFE7ECEB.toInt(),
                    codeWellHeader = 0xFFDBE3E1.toInt(),
                    codeWellBorder = 0xFFC2CFCC.toInt(),
                    inlineCodeBg = 0xFFDFE9E7.toInt(),
                    inlineCodeFg = 0xFF0B5F58.toInt(),
                    syntaxKeyword = 0xFF0D736A.toInt(),
                    syntaxString = 0xFF8A5A00.toInt(),
                    syntaxNumber = 0xFFB0483A.toInt(),
                    syntaxComment = 0xFF8B9997.toInt(),
                    syntaxFunction = 0xFF1F5FA8.toInt(),
                    syntaxType = 0xFF6A4FB0.toInt(),
                    patternInk = 0xFF0D736A.toInt(),
                ),
                dark = ThemeColorOverrides(
                    backdropTop = 0xFF0B1012.toInt(),
                    backdropBottom = 0xFF10171B.toInt(),
                    surface = 0xFF0B1012.toInt(),
                    chromeFill = 0xF00E1518.toInt(),
                    onSurface = 0xFFE2ECEB.toInt(),
                    onSurfaceVariant = 0xFF94AEB0.toInt(),
                    textTertiary = 0xFF668085.toInt(),
                    outlineVariant = 0xFF25353B.toInt(),
                    userBubble = 0xFF142428.toInt(),
                    onUserBubble = 0xFFD9F3EE.toInt(),
                    userBubbleBorder = 0xFF2A5B57.toInt(),
                    composerFill = 0xFF10181C.toInt(),
                    composerBorder = 0xFF29494C.toInt(),
                    sendButton = 0xFF2DD4BF.toInt(),
                    onSendButton = 0xFF06201E.toInt(),
                    heading = 0xFF2DD4BF.toInt(),
                    link = 0xFF5EEAD4.toInt(),
                    rule = 0xFF2DD4BF.toInt(),
                    codeWellBg = 0xFF11181B.toInt(),
                    codeWellHeader = 0xFF182125.toInt(),
                    codeWellFg = 0xFFDCEBE9.toInt(),
                    codeWellBorder = 0xFF27373D.toInt(),
                    inlineCodeBg = 0xFF15242A.toInt(),
                    inlineCodeFg = 0xFF5EEAD4.toInt(),
                    syntaxKeyword = 0xFF2DD4BF.toInt(),
                    syntaxString = 0xFFFACC6B.toInt(),
                    syntaxNumber = 0xFFF59E8B.toInt(),
                    syntaxComment = 0xFF5F7378.toInt(),
                    syntaxFunction = 0xFF7CC4FA.toInt(),
                    syntaxType = 0xFFC4A7F5.toInt(),
                    patternInk = 0xFF2DD4BF.toInt(),
                ),
            ),
            surfaces = ThemeSurfaceSpec(
                preset = ThemeSurfacePreset.outlined,
                hairlineWidth = 1.0,
                pattern = ThemeBackdropPattern.grid,
                patternOpacity = 0.055,
                patternScale = 1.1,
            ),
            typography = ThemeTypographySpec(
                uiFont = "mono",
                readingFont = "mono",
                headingFont = "mono",
                readingLineHeight = 1.5,
            ),
            shapes = ThemeShapeSpec(
                cornerScale = 0.5,
                cornerStyle = ThemeCornerStyle.bevel,
                bubbleRadius = 10.0,
                cardRadius = 10.0,
                codeRadius = 8.0,
                composerRadius = 12.0,
                borderWidth = 1.0,
                turnGap = 20.0,
                inTurnGap = 6.0,
                gutter = 14.0,
            ),
            components = ThemeComponentSpec(
                headerStyle = ThemeHeaderStyle.outlined,
                composerStyle = ThemeComposerStyle.outlined,
                sendButtonStyle = ThemeSendButtonStyle.primary,
                sendButtonShape = ThemeSendButtonShape.square,
                userBubbleStyle = ThemeUserBubbleStyle.outlined,
                assistantStyle = ThemeAssistantStyle.leftRule,
                useReadingFontForReply = true,
                suggestionCardStyle = ThemeSuggestionCardStyle.outlined,
                codeBlockStyle = ThemeCodeBlockStyle.outlined,
                codeHeaderStyle = ThemeCodeHeaderStyle.plain,
                turnDivider = ThemeTurnDivider.dashed,
                headingStyle = ThemeHeadingStyle.accent,
                bulletStyle = ThemeBulletStyle.dash,
                headerTitleFont = ThemeHeaderTitleFont.code,
                userLabel = ThemeLocalizedText(en = "you \$"),
                assistantLabel = ThemeLocalizedText(en = "dsh >"),
                composerHint = ThemeLocalizedText(zh = "输入点什么…", en = "type something…"),
            ),
            emptyState = ThemeEmptyStateSpec(
                layout = ThemeEmptyLayout.centered,
                heroStyle = ThemeHeroStyle.glyph,
                heroGlyph = ">_",
                greeting = ThemeLocalizedText(zh = "就绪", en = "Ready"),
                suggestionsDisplay = ThemeSuggestionsDisplay.grid,
            ),
        )

        val SAKURA_CARD = ThemePack(
            id = "sakura-card",
            name = "落樱手账",
            titleZh = "落樱手账",
            titleEn = "Sakura Journal",
            description = "斜向樱粉柔光与点阵手账纸，带小尾巴的气泡，每条回复像贴好的精美便签。",
            tags = listOf("手账", "卡片", "柔和"),
            palette = ThemePaletteSpec(
                seed = 0xFFB85A7C.toInt(),
                seedDark = 0xFFF2A7C3.toInt(),
                tintHue = 342.0,
                tintChroma = 0.65,
                glowOpacity = 0.85,
                light = ThemeColorOverrides(
                    backdropTop = 0xFFFDF5F8.toInt(),
                    backdropBottom = 0xFFF9EEF4.toInt(),
                    glowPrimary = 0xFFF5BFD3.toInt(),
                    glowSecondary = 0xFFE3D2F6.toInt(),
                    chromeFill = 0xD4FFF7FA.toInt(),
                    textTertiary = 0xFF8E6E7B.toInt(),
                    heading = 0xFF943D5E.toInt(),
                    link = 0xFFB85A7C.toInt(),
                    rule = 0xFFD987A5.toInt(),
                    userBubble = 0xFFF6E2EA.toInt(),
                    onUserBubble = 0xFF361A26.toInt(),
                    userBubbleBorder = 0xFFEDC9D8.toInt(),
                    assistantBubble = 0xFFFFFAFC.toInt(),
                    onAssistantBubble = 0xFF2A1D23.toInt(),
                    assistantBorder = 0xFFF1D3DF.toInt(),
                    composerFill = 0xE8FFF8FB.toInt(),
                    composerBorder = 0xFFEDD0DC.toInt(),
                    sendButton = 0xFFA6466A.toInt(),
                    onSendButton = 0xFFFFF8FA.toInt(),
                    codeWellBg = 0xFFFBF1F5.toInt(),
                    codeWellHeader = 0xFFF6E4EC.toInt(),
                    codeWellBorder = 0xFFEFD3DE.toInt(),
                    inlineCodeBg = 0xFFF8E6EE.toInt(),
                    inlineCodeFg = 0xFF8E3F5C.toInt(),
                    syntaxKeyword = 0xFFB85A7C.toInt(),
                    syntaxString = 0xFF7A6FB0.toInt(),
                    syntaxNumber = 0xFFB0704A.toInt(),
                    syntaxComment = 0xFFA898A0.toInt(),
                    syntaxFunction = 0xFF4F7FA8.toInt(),
                    syntaxType = 0xFF8A5FA8.toInt(),
                    patternInk = 0xFFB85A7C.toInt(),
                ),
                dark = ThemeColorOverrides(
                    backdropTop = 0xFF1B1418.toInt(),
                    backdropBottom = 0xFF23191F.toInt(),
                    glowPrimary = 0xFF7D3E56.toInt(),
                    glowSecondary = 0xFF56426B.toInt(),
                    chromeFill = 0xCC241A1F.toInt(),
                    textTertiary = 0xFF9F8491.toInt(),
                    heading = 0xFFF6BCD2.toInt(),
                    link = 0xFFF2A7C3.toInt(),
                    rule = 0xFFD985A7.toInt(),
                    userBubble = 0xFF392630.toInt(),
                    onUserBubble = 0xFFF6E6ED.toInt(),
                    userBubbleBorder = 0xFF593A49.toInt(),
                    assistantBubble = 0xFF261D22.toInt(),
                    onAssistantBubble = 0xFFF0E4E9.toInt(),
                    assistantBorder = 0xFF45333D.toInt(),
                    composerFill = 0xE6281D23.toInt(),
                    composerBorder = 0xFF4B3641.toInt(),
                    sendButton = 0xFFF2A7C3.toInt(),
                    onSendButton = 0xFF331420.toInt(),
                    codeWellBg = 0xFF2A1F25.toInt(),
                    codeWellHeader = 0xFF33262D.toInt(),
                    codeWellBorder = 0xFF46333C.toInt(),
                    inlineCodeBg = 0xFF33252C.toInt(),
                    inlineCodeFg = 0xFFF2A7C3.toInt(),
                    syntaxKeyword = 0xFFF2A7C3.toInt(),
                    syntaxString = 0xFFC3B6F2.toInt(),
                    syntaxNumber = 0xFFF0B894.toInt(),
                    syntaxComment = 0xFF8A7780.toInt(),
                    syntaxFunction = 0xFF9CC6EA.toInt(),
                    syntaxType = 0xFFD4A9E8.toInt(),
                    patternInk = 0xFFF2A7C3.toInt(),
                ),
            ),
            surfaces = ThemeSurfaceSpec(
                preset = ThemeSurfacePreset.glass,
                cardOpacity = 0.78,
                rimOpacity = 0.9,
                shadowOpacity = 0.5,
                pattern = ThemeBackdropPattern.dots,
                patternOpacity = 0.11,
                patternScale = 0.8,
                backdropGradient = ThemeBackdropGradient.diagonal,
            ),
            typography = ThemeTypographySpec(readingLineHeight = 1.6),
            shapes = ThemeShapeSpec(
                cornerScale = 1.32,
                borderWidth = 0.6,
                turnGap = 24.0,
                bubbleCorners = ThemeBubbleCorners.tail,
            ),
            components = ThemeComponentSpec(
                headerStyle = ThemeHeaderStyle.glass,
                composerStyle = ThemeComposerStyle.floatingGlass,
                sendButtonStyle = ThemeSendButtonStyle.primary,
                userBubbleStyle = ThemeUserBubbleStyle.soft,
                assistantStyle = ThemeAssistantStyle.card,
                suggestionCardStyle = ThemeSuggestionCardStyle.glass,
                codeBlockStyle = ThemeCodeBlockStyle.card,
                turnDivider = ThemeTurnDivider.fade,
                headingStyle = ThemeHeadingStyle.marker,
                bulletStyle = ThemeBulletStyle.diamond,
                composerHint = ThemeLocalizedText(zh = "写点什么…", en = "Write something…"),
            ),
            emptyState = ThemeEmptyStateSpec(
                layout = ThemeEmptyLayout.centered,
                heroStyle = ThemeHeroStyle.whale,
                heroScale = 1.15,
                subtitle = ThemeLocalizedText(zh = "今天想记点什么？", en = "What would you like to note down?"),
                suggestionsDisplay = ThemeSuggestionsDisplay.grid,
            ),
        )

        val AMBER_CAFE = ThemePack(
            id = "amber-cafe",
            name = "琥珀咖啡馆",
            titleZh = "琥珀咖啡馆",
            titleEn = "Amber Café",
            description = "头顶一盏琥珀暖灯，浮雕燕麦卡片配细腻纸纹，回复像写在杯垫上的一段话。",
            tags = listOf("暖调", "舒适", "卡片"),
            palette = ThemePaletteSpec(
                seed = 0xFF9A5B1F.toInt(),
                seedDark = 0xFFE8B272.toInt(),
                tintHue = 52.0,
                tintChroma = 0.45,
                glowOpacity = 0.62,
                light = ThemeColorOverrides(
                    backdropTop = 0xFFFBF6EE.toInt(),
                    backdropBottom = 0xFFF2E8D8.toInt(),
                    glowPrimary = 0xFFF0CFA6.toInt(),
                    glowSecondary = 0xFFEADBC4.toInt(),
                    chromeFill = 0xFFFFFAF1.toInt(),
                    textTertiary = 0xFF826E5B.toInt(),
                    heading = 0xFF7B4414.toInt(),
                    link = 0xFF9A5B1F.toInt(),
                    userBubble = 0xFFF0E2CC.toInt(),
                    onUserBubble = 0xFF2C1E12.toInt(),
                    userBubbleBorder = 0xFFE2CEB1.toInt(),
                    assistantBubble = 0xFFFFFBF4.toInt(),
                    onAssistantBubble = 0xFF271D15.toInt(),
                    assistantBorder = 0xFFE6D8C0.toInt(),
                    composerFill = 0xFFFFFCF6.toInt(),
                    composerBorder = 0xFFE3D4BC.toInt(),
                    sendButton = 0xFF9A5B1F.toInt(),
                    onSendButton = 0xFFFFF9F0.toInt(),
                    rule = 0xFFC98A3C.toInt(),
                    codeWellBg = 0xFFF2E9DA.toInt(),
                    codeWellHeader = 0xFFE9DEC9.toInt(),
                    codeWellBorder = 0xFFDDD0B8.toInt(),
                    inlineCodeBg = 0xFFF0E4D0.toInt(),
                    inlineCodeFg = 0xFF7A4514.toInt(),
                    syntaxKeyword = 0xFF9A5B1F.toInt(),
                    syntaxString = 0xFF5E7039.toInt(),
                    syntaxNumber = 0xFFA8432E.toInt(),
                    syntaxComment = 0xFF9A8E7C.toInt(),
                    syntaxFunction = 0xFF3E5F7A.toInt(),
                    syntaxType = 0xFF7A4A63.toInt(),
                    patternInk = 0xFF6B4423.toInt(),
                ),
                dark = ThemeColorOverrides(
                    backdropTop = 0xFF191410.toInt(),
                    backdropBottom = 0xFF211A14.toInt(),
                    glowPrimary = 0xFF704922.toInt(),
                    glowSecondary = 0xFF4F3D2D.toInt(),
                    chromeFill = 0xFF231C16.toInt(),
                    textTertiary = 0xFF978675.toInt(),
                    heading = 0xFFF0C68E.toInt(),
                    link = 0xFFE8B272.toInt(),
                    userBubble = 0xFF33271D.toInt(),
                    onUserBubble = 0xFFF3E9DE.toInt(),
                    userBubbleBorder = 0xFF4C3A2B.toInt(),
                    assistantBubble = 0xFF241D17.toInt(),
                    onAssistantBubble = 0xFFEDE4D9.toInt(),
                    assistantBorder = 0xFF3E3125.toInt(),
                    composerFill = 0xFF261E17.toInt(),
                    composerBorder = 0xFF453629.toInt(),
                    sendButton = 0xFFE8B272.toInt(),
                    onSendButton = 0xFF2B1A09.toInt(),
                    rule = 0xFFE8B272.toInt(),
                    codeWellBg = 0xFF221B15.toInt(),
                    codeWellHeader = 0xFF2B221A.toInt(),
                    codeWellBorder = 0xFF3E3227.toInt(),
                    inlineCodeBg = 0xFF2B2119.toInt(),
                    inlineCodeFg = 0xFFE8B272.toInt(),
                    syntaxKeyword = 0xFFE8B272.toInt(),
                    syntaxString = 0xFFB9C78E.toInt(),
                    syntaxNumber = 0xFFE89A7C.toInt(),
                    syntaxComment = 0xFF857868.toInt(),
                    syntaxFunction = 0xFF9FBAD0.toInt(),
                    syntaxType = 0xFFD2A8C2.toInt(),
                    patternInk = 0xFFE8C9A0.toInt(),
                ),
            ),
            surfaces = ThemeSurfaceSpec(
                preset = ThemeSurfacePreset.elevated,
                hairlineWidth = 0.8,
                shadowOpacity = 0.75,
                pattern = ThemeBackdropPattern.grain,
                patternOpacity = 0.035,
                glowLayout = ThemeGlowLayout.top,
                backdropGradient = ThemeBackdropGradient.diagonal,
            ),
            typography = ThemeTypographySpec(
                readingFont = "serif",
                headingFont = "serif",
                readingLineHeight = 1.64,
                headingWeight = 700,
            ),
            shapes = ThemeShapeSpec(
                cornerScale = 1.1,
                borderWidth = 0.8,
                turnGap = 24.0,
                bubbleMaxWidth = 0.80,
            ),
            components = ThemeComponentSpec(
                headerStyle = ThemeHeaderStyle.minimal,
                composerStyle = ThemeComposerStyle.solidPaper,
                sendButtonStyle = ThemeSendButtonStyle.tonal,
                sendButtonShape = ThemeSendButtonShape.squircle,
                userBubbleStyle = ThemeUserBubbleStyle.soft,
                assistantStyle = ThemeAssistantStyle.quote,
                useReadingFontForReply = true,
                suggestionCardStyle = ThemeSuggestionCardStyle.paper,
                codeBlockStyle = ThemeCodeBlockStyle.well,
                turnDivider = ThemeTurnDivider.hairline,
                headingStyle = ThemeHeadingStyle.underline,
                bulletStyle = ThemeBulletStyle.square,
                composerHint = ThemeLocalizedText(zh = "慢慢聊…", en = "Take a seat…"),
            ),
            emptyState = ThemeEmptyStateSpec(
                layout = ThemeEmptyLayout.compact,
                heroStyle = ThemeHeroStyle.badge,
                heroScale = 1.1,
                useReadingFontForGreeting = true,
                showConnectedSubtitle = true,
                greeting = ThemeLocalizedText(zh = "坐一会儿，慢慢聊", en = "Stay a while"),
                suggestionsDisplay = ThemeSuggestionsDisplay.expanded,
            ),
        )

        val BUILT_INS: List<ThemePack> = listOf(
            PAPER,
            BAMBOO_CELADON,
            TERMINAL_NOIR,
            SAKURA_CARD,
            AMBER_CAFE,
        )

        fun builtInById(id: String?): ThemePack? =
            if (id == null) null else BUILT_INS.firstOrNull { it.id == id }
    }
}
