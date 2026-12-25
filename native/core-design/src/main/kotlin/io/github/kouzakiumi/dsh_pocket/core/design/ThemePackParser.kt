package io.github.kouzakiumi.dsh_pocket.core.design

import java.net.URI
import kotlin.math.floor
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/** Raised when a `theme.json` document violates schema 1 or fails JSON decoding. */
class ThemePackFormatException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/**
 * Strict schema-1 `theme.json` parser and serializer backed by `kotlinx.serialization.json`.
 *
 * Matches `app/lib/themes/theme_pack.dart`: rejects unknown keys, validates ranges and asset
 * filenames, flattens `extends` against built-in packs, and omits defaults on [toJson].
 */
object ThemePackParser {
    private val WHITESPACE = Regex("\\s")
    private val TOP_KEYS = setOf(
        "schema",
        "id",
        "name",
        "title",
        "description",
        "tags",
        "author",
        "license",
        "source",
        "palette",
        "surfaces",
        "typography",
        "shapes",
        "components",
        "emptyState",
        "extends",
    )
    private val SECTION_KEYS = listOf("palette", "surfaces", "typography", "shapes", "components", "emptyState")
    private val PALETTE_KEYS = setOf("seed", "seedDark", "tintHue", "tintChroma", "glowOpacity", "light", "dark")
    private val SURFACE_KEYS = setOf(
        "preset",
        "chromeBlur",
        "sheetBlur",
        "cardOpacity",
        "pillOpacity",
        "hairlineWidth",
        "rimOpacity",
        "shadowOpacity",
        "backdropImage",
        "backdropOpacity",
        "backdropRepeat",
        "backdropAnimate",
        "backdropBlur",
        "backdropAlign",
        "pattern",
        "patternOpacity",
        "patternScale",
        "glowLayout",
        "backdropGradient",
    )
    private val TYPOGRAPHY_KEYS = setOf(
        "uiFont",
        "readingFont",
        "headingFont",
        "codeFont",
        "readingScale",
        "readingLineHeight",
        "headingScale",
        "readingLetterSpacing",
        "headingLetterSpacing",
        "headingWeight",
        "codeScale",
    )
    private val SHAPE_KEYS = setOf(
        "cornerScale",
        "borderWidth",
        "turnGap",
        "inTurnGap",
        "gutter",
        "cornerStyle",
        "bubbleCorners",
        "bubbleRadius",
        "cardRadius",
        "codeRadius",
        "composerRadius",
        "bubblePadH",
        "bubblePadV",
        "bubbleMaxWidth",
    )
    private val COMPONENT_KEYS = setOf(
        "headerStyle",
        "composerStyle",
        "sendButtonStyle",
        "userBubbleStyle",
        "assistantStyle",
        "useReadingFontForReply",
        "suggestionCardStyle",
        "codeBlockStyle",
        "sendButtonShape",
        "codeHeaderStyle",
        "turnDivider",
        "headingStyle",
        "bulletStyle",
        "headerTitleFont",
        "userLabel",
        "assistantLabel",
        "assistantAvatar",
        "userAvatar",
        "composerHint",
    )
    private val EMPTY_STATE_KEYS = setOf(
        "layout",
        "heroStyle",
        "heroImage",
        "useReadingFontForGreeting",
        "showConnectedSubtitle",
        "suggestionsDisplay",
        "heroGlyph",
        "heroScale",
        "greeting",
        "subtitle",
    )

    private val jsonCodec = Json { isLenient = false }

    /** Decodes and strictly validates a raw `theme.json` UTF-8 string. */
    fun parse(json: String, folderPath: String? = null, assetRevision: Int = 0): ThemePack {
        val element = try {
            jsonCodec.parseToJsonElement(json)
        } catch (e: SerializationException) {
            throw ThemePackFormatException("Invalid JSON: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw ThemePackFormatException("Invalid JSON: ${e.message}", e)
        }
        val obj = element as? JsonObject
            ?: throw ThemePackFormatException("theme.json root must be an object")
        return parse(obj, folderPath = folderPath, assetRevision = assetRevision)
    }

    /** Strictly validates an already decoded [JsonObject]. */
    fun parse(input: JsonObject, folderPath: String? = null, assetRevision: Int = 0): ThemePack {
        for (key in input.keys) {
            if (key !in TOP_KEYS) {
                throw ThemePackFormatException("Unknown theme.json field: $key")
            }
        }
        val raw = if (input["extends"] == null || input["extends"] is JsonNull) {
            input
        } else {
            resolveExtends(input)
        }

        val schema = raw.requireInt("schema")
        if (schema != 1) {
            throw ThemePackFormatException("theme.json schema must be 1")
        }

        val id = raw["id"].asStringOrNull()
        if (!isValidThemeId(id)) {
            throw ThemePackFormatException("theme.json id must be lower-case kebab-case up to 40 chars")
        }

        val name = raw["name"].asStringOrNull()
        if (!isNonBlankText(name, 120)) {
            throw ThemePackFormatException("theme.json name must be non-empty up to 120 chars")
        }

        var titleZh: String? = null
        var titleEn: String? = null
        val titleEl = raw["title"]
        if (titleEl != null && titleEl !is JsonNull) {
            val titleObj = titleEl as? JsonObject
                ?: throw ThemePackFormatException("theme.json title must be an object")
            for (k in titleObj.keys) {
                if (k != "zh" && k != "en") {
                    throw ThemePackFormatException("theme.json title.$k is not supported")
                }
            }
            val zh = titleObj["zh"]
            if (zh != null && zh !is JsonNull) {
                val zhText = zh.asStringOrNull()
                if (!isNonBlankText(zhText, 120)) {
                    throw ThemePackFormatException("theme.json title.zh is invalid")
                }
                titleZh = zhText
            }
            val en = titleObj["en"]
            if (en != null && en !is JsonNull) {
                val enText = en.asStringOrNull()
                if (!isNonBlankText(enText, 120)) {
                    throw ThemePackFormatException("theme.json title.en is invalid")
                }
                titleEn = enText
            }
        }

        var description = ""
        val descEl = raw["description"]
        if (descEl != null && descEl !is JsonNull) {
            val descText = descEl.asStringOrNull()
                ?: throw ThemePackFormatException("theme.json description is invalid")
            if (descText.isNotEmpty() && !isNonBlankText(descText, 512)) {
                throw ThemePackFormatException("theme.json description is invalid")
            }
            description = descText
        }

        val tags = parseTags(raw["tags"])
        val author = parseOptionalMeta(raw, "author", 256)
        val license = parseOptionalMeta(raw, "license", 100)
        val source = parseOptionalMeta(raw, "source", 2048)
        if (source != null) {
            val uri = try {
                URI(source)
            } catch (_: Exception) {
                null
            }
            if (WHITESPACE.containsMatchIn(source) ||
                uri == null ||
                uri.scheme != "https" ||
                uri.host.isNullOrEmpty() ||
                !uri.rawUserInfo.isNullOrEmpty()
            ) {
                throw ThemePackFormatException("theme.json source must be a valid https URL")
            }
        }

        return ThemePack(
            id = id!!,
            name = name!!,
            titleZh = titleZh,
            titleEn = titleEn,
            description = description,
            tags = tags,
            author = author,
            license = license,
            source = source,
            palette = parsePalette(raw["palette"]),
            surfaces = parseSurfaces(raw["surfaces"]),
            typography = parseTypography(raw["typography"]),
            shapes = parseShapes(raw["shapes"]),
            components = parseComponents(raw["components"]),
            emptyState = parseEmptyState(raw["emptyState"]),
            folderPath = folderPath,
            assetRevision = assetRevision,
        )
    }

    /** Serializes a [ThemePack] to a compact schema-1 [JsonObject], omitting default values. */
    fun toJson(pack: ThemePack): JsonObject = buildJsonObject {
        put("schema", 1)
        put("id", pack.id)
        put("name", pack.name)
        if (pack.titleZh != null || pack.titleEn != null) {
            put(
                "title",
                buildJsonObject {
                    pack.titleZh?.let { put("zh", it) }
                    pack.titleEn?.let { put("en", it) }
                },
            )
        }
        if (pack.description.isNotEmpty()) put("description", pack.description)
        if (pack.tags.isNotEmpty()) {
            put(
                "tags",
                buildJsonArray {
                    pack.tags.forEach { add(JsonPrimitive(it)) }
                },
            )
        }
        pack.author?.let { put("author", it) }
        pack.license?.let { put("license", it) }
        pack.source?.let { put("source", it) }
        put("palette", paletteToJson(pack.palette))
        put("surfaces", surfacesToJson(pack.surfaces))
        val typographyJson = typographyToJson(pack.typography)
        if (typographyJson.isNotEmpty()) put("typography", typographyJson)
        val shapesJson = shapesToJson(pack.shapes)
        if (shapesJson.isNotEmpty()) put("shapes", shapesJson)
        val componentsJson = componentsToJson(pack.components)
        if (componentsJson.isNotEmpty()) put("components", componentsJson)
        val emptyStateJson = emptyStateToJson(pack.emptyState)
        if (emptyStateJson.isNotEmpty()) put("emptyState", emptyStateJson)
    }

    /** Encodes a [ThemePack] to a JSON string. */
    fun encodeToString(pack: ThemePack): String =
        jsonCodec.encodeToString(JsonObject.serializer(), toJson(pack))

    private fun resolveExtends(raw: JsonObject): JsonObject {
        val parent = raw["extends"].asStringOrNull()
        val basePack = ThemePack.builtInById(parent)
            ?: throw ThemePackFormatException("theme.json extends must name a built-in theme")
        val baseJson = toJson(basePack)
        val baseSections = buildJsonObject {
            for (key in SECTION_KEYS) {
                baseJson[key]?.let { put(key, it) }
            }
        }
        val overSections = buildJsonObject {
            for (key in SECTION_KEYS) {
                if (raw.containsKey(key)) put(key, raw.getValue(key))
            }
        }
        val mergedSections = mergeJson(baseSections, overSections) as JsonObject
        return buildJsonObject {
            for ((key, value) in raw) {
                if (key != "extends" && key !in SECTION_KEYS) {
                    put(key, value)
                }
            }
            for ((key, value) in mergedSections) {
                put(key, value)
            }
        }
    }

    private fun mergeJson(base: JsonElement?, over: JsonElement): JsonElement {
        if (base !is JsonObject || over !is JsonObject) return over
        // Bilingual text objects replace wholesale so overriding only `zh` drops inherited `en`.
        if (over.isNotEmpty() && over.keys.all { it == "zh" || it == "en" }) return over
        val merged = base.toMutableMap()
        for ((key, value) in over) {
            if (value is JsonNull) {
                merged.remove(key)
            } else {
                merged[key] = mergeJson(merged[key], value)
            }
        }
        return JsonObject(merged)
    }

    private fun parseTags(el: JsonElement?): List<String> {
        if (el == null || el is JsonNull) return emptyList()
        val arr = el as? JsonArray
            ?: throw ThemePackFormatException("theme.json tags must be a list of up to 8 strings")
        if (arr.size > 8) {
            throw ThemePackFormatException("theme.json tags must be a list of up to 8 strings")
        }
        val result = ArrayList<String>(arr.size)
        val seen = HashSet<String>(arr.size)
        for (item in arr) {
            val tag = item.asStringOrNull()
            if (!isNonBlankText(tag, 32)) {
                throw ThemePackFormatException("theme.json tag is invalid")
            }
            if (!seen.add(tag!!)) {
                throw ThemePackFormatException("theme.json tags must be unique")
            }
            result.add(tag)
        }
        return result
    }

    private fun parseOptionalMeta(raw: JsonObject, key: String, maxCodePoints: Int): String? {
        val el = raw[key]
        if (el == null || el is JsonNull) return null
        val text = el.asStringOrNull()
        if (!isNonBlankText(text, maxCodePoints)) {
            throw ThemePackFormatException("theme.json $key is invalid")
        }
        return text
    }

    private fun parseLocalizedText(el: JsonElement?, path: String, maxCodePoints: Int): ThemeLocalizedText? {
        if (el == null || el is JsonNull) return null
        val obj = el as? JsonObject ?: throw ThemePackFormatException("$path must be an object")
        for (key in obj.keys) {
            if (key != "zh" && key != "en") {
                throw ThemePackFormatException("$path.$key is not supported")
            }
        }
        fun text(key: String): String? {
            val v = obj[key] ?: return null
            if (v is JsonNull) return null
            val s = v.asStringOrNull()
            if (!isNonBlankText(s, maxCodePoints)) {
                throw ThemePackFormatException("$path.$key must be non-empty up to $maxCodePoints chars")
            }
            return s
        }
        val parsed = ThemeLocalizedText(zh = text("zh"), en = text("en"))
        if (parsed.zh == null && parsed.en == null) {
            throw ThemePackFormatException("$path needs zh or en")
        }
        return parsed
    }

    private fun parseColorOverrides(el: JsonElement?, path: String): ThemeColorOverrides {
        if (el == null || el is JsonNull) return ThemeColorOverrides()
        val obj = el as? JsonObject ?: throw ThemePackFormatException("$path must be an object")
        for (key in obj.keys) {
            if (key !in ThemeColorOverrides.TOKEN_KEY_SET) {
                throw ThemePackFormatException("$path.$key is not a supported color token")
            }
        }
        val values = HashMap<String, Int?>()
        for (key in ThemeColorOverrides.TOKEN_KEYS) {
            val v = obj[key] ?: continue
            if (v is JsonNull) continue
            val s = v.asStringOrNull()
            val parsed = parseThemeHexColor(s)
                ?: throw ThemePackFormatException("$path.$key must be #RRGGBB or #AARRGGBB")
            values[key] = parsed
        }
        return ThemeColorOverrides.fromMap(values)
    }

    private fun parsePalette(el: JsonElement?): ThemePaletteSpec {
        if (el == null || el is JsonNull) return ThemePaletteSpec()
        val obj = el as? JsonObject ?: throw ThemePackFormatException("palette must be an object")
        obj.checkKeys(PALETTE_KEYS, "palette")

        val seedEl = obj["seed"]
        val seed = if (seedEl == null || seedEl is JsonNull) {
            0xFF4B67B4.toInt()
        } else {
            parseThemeHexColor(seedEl.asStringOrNull())
                ?: throw ThemePackFormatException("palette.seed must be #RRGGBB")
        }
        val seedDarkEl = obj["seedDark"]
        val seedDark = if (seedDarkEl == null || seedDarkEl is JsonNull) {
            null
        } else {
            parseThemeHexColor(seedDarkEl.asStringOrNull())
                ?: throw ThemePackFormatException("palette.seedDark must be #RRGGBB")
        }
        return ThemePaletteSpec(
            seed = seed,
            seedDark = seedDark,
            tintHue = obj.optionalBounded("tintHue", 0.0, 360.0, "palette"),
            tintChroma = obj.optionalBounded("tintChroma", 0.0, 2.0, "palette") ?: 1.0,
            glowOpacity = obj.optionalBounded("glowOpacity", 0.0, 1.0, "palette") ?: 1.0,
            light = parseColorOverrides(obj["light"], "palette.light"),
            dark = parseColorOverrides(obj["dark"], "palette.dark"),
        )
    }

    private fun parseSurfaces(el: JsonElement?): ThemeSurfaceSpec {
        if (el == null || el is JsonNull) return ThemeSurfaceSpec()
        val obj = el as? JsonObject ?: throw ThemePackFormatException("surfaces must be an object")
        obj.checkKeys(SURFACE_KEYS, "surfaces")
        return ThemeSurfaceSpec(
            preset = obj.pickEnum("preset", ThemeSurfacePreset.values(), ThemeSurfacePreset.glass, "surfaces"),
            chromeBlur = obj.optionalBounded("chromeBlur", 0.0, 40.0, "surfaces"),
            sheetBlur = obj.optionalBounded("sheetBlur", 0.0, 40.0, "surfaces"),
            cardOpacity = obj.optionalBounded("cardOpacity", 0.0, 1.0, "surfaces"),
            pillOpacity = obj.optionalBounded("pillOpacity", 0.0, 1.0, "surfaces"),
            hairlineWidth = obj.optionalBounded("hairlineWidth", 0.0, 3.0, "surfaces"),
            rimOpacity = obj.optionalBounded("rimOpacity", 0.0, 1.0, "surfaces"),
            shadowOpacity = obj.optionalBounded("shadowOpacity", 0.0, 1.0, "surfaces"),
            backdropImage = parseImageAsset(obj["backdropImage"], "surfaces.backdropImage"),
            backdropOpacity = obj.optionalBounded("backdropOpacity", 0.0, 1.0, "surfaces") ?: 0.18,
            backdropRepeat = obj.optionalBool("backdropRepeat", false, "surfaces"),
            backdropAnimate = obj.optionalBool("backdropAnimate", true, "surfaces"),
            backdropBlur = obj.optionalBounded("backdropBlur", 0.0, 40.0, "surfaces") ?: 0.0,
            backdropAlign = obj.pickEnum("backdropAlign", ThemeBackdropAlign.values(), ThemeBackdropAlign.center, "surfaces"),
            pattern = obj.pickEnum("pattern", ThemeBackdropPattern.values(), ThemeBackdropPattern.none, "surfaces"),
            patternOpacity = obj.optionalBounded("patternOpacity", 0.0, 1.0, "surfaces") ?: 0.06,
            patternScale = obj.optionalBounded("patternScale", 0.5, 3.0, "surfaces") ?: 1.0,
            glowLayout = obj.pickEnum("glowLayout", ThemeGlowLayout.values(), ThemeGlowLayout.corners, "surfaces"),
            backdropGradient = obj.pickEnum("backdropGradient", ThemeBackdropGradient.values(), ThemeBackdropGradient.vertical, "surfaces"),
        )
    }

    private fun parseTypography(el: JsonElement?): ThemeTypographySpec {
        if (el == null || el is JsonNull) return ThemeTypographySpec()
        val obj = el as? JsonObject ?: throw ThemePackFormatException("typography must be an object")
        obj.checkKeys(TYPOGRAPHY_KEYS, "typography")

        fun fontRole(key: String, fallback: String): String {
            val v = obj[key] ?: return fallback
            if (v is JsonNull) return fallback
            val s = v.asStringOrNull()
                ?: throw ThemePackFormatException("typography.$key must be a string")
            if (s in ThemeTypographySpec.BUILT_IN_ROLES) return s
            if (isSafeThemeAssetName(s, THEME_FONT_EXTENSIONS)) return s
            throw ThemePackFormatException("typography.$key must be system, serif, mono, or a local .ttf/.otf filename")
        }

        val weightEl = obj["headingWeight"]
        val headingWeight = if (weightEl == null || weightEl is JsonNull) {
            null
        } else {
            val d = weightEl.asNumberOrNull()
            if (d == null || !d.isFinite() || d < 300.0 || d > 900.0 || d % 100.0 != 0.0) {
                throw ThemePackFormatException("typography.headingWeight must be a multiple of 100 between 300 and 900")
            }
            d.toInt()
        }

        return ThemeTypographySpec(
            uiFont = fontRole("uiFont", "system"),
            readingFont = fontRole("readingFont", "system"),
            headingFont = fontRole("headingFont", "system"),
            codeFont = fontRole("codeFont", "JetBrainsMono"),
            readingScale = obj.optionalBounded("readingScale", 0.85, 1.25, "typography") ?: 1.0,
            readingLineHeight = obj.optionalBounded("readingLineHeight", 1.2, 2.0, "typography") ?: 1.55,
            headingScale = obj.optionalBounded("headingScale", 0.85, 1.35, "typography") ?: 1.0,
            readingLetterSpacing = obj.optionalBounded("readingLetterSpacing", -0.5, 2.0, "typography") ?: 0.0,
            headingLetterSpacing = obj.optionalBounded("headingLetterSpacing", -1.0, 4.0, "typography") ?: 0.0,
            headingWeight = headingWeight,
            codeScale = obj.optionalBounded("codeScale", 0.85, 1.2, "typography") ?: 1.0,
        )
    }

    private fun parseShapes(el: JsonElement?): ThemeShapeSpec {
        if (el == null || el is JsonNull) return ThemeShapeSpec()
        val obj = el as? JsonObject ?: throw ThemePackFormatException("shapes must be an object")
        obj.checkKeys(SHAPE_KEYS, "shapes")
        return ThemeShapeSpec(
            cornerScale = obj.optionalBounded("cornerScale", 0.0, 1.6, "shapes") ?: 1.0,
            borderWidth = obj.optionalBounded("borderWidth", 0.0, 2.5, "shapes") ?: 0.5,
            turnGap = obj.optionalBounded("turnGap", 12.0, 40.0, "shapes") ?: 24.0,
            inTurnGap = obj.optionalBounded("inTurnGap", 4.0, 20.0, "shapes") ?: 8.0,
            gutter = obj.optionalBounded("gutter", 10.0, 28.0, "shapes") ?: 16.0,
            cornerStyle = obj.pickEnum("cornerStyle", ThemeCornerStyle.values(), ThemeCornerStyle.squircle, "shapes"),
            bubbleCorners = obj.pickEnum("bubbleCorners", ThemeBubbleCorners.values(), ThemeBubbleCorners.uniform, "shapes"),
            bubbleRadius = obj.optionalBounded("bubbleRadius", 0.0, 36.0, "shapes"),
            cardRadius = obj.optionalBounded("cardRadius", 0.0, 36.0, "shapes"),
            codeRadius = obj.optionalBounded("codeRadius", 0.0, 36.0, "shapes"),
            composerRadius = obj.optionalBounded("composerRadius", 0.0, 36.0, "shapes"),
            bubblePadH = obj.optionalBounded("bubblePadH", 10.0, 24.0, "shapes") ?: 16.0,
            bubblePadV = obj.optionalBounded("bubblePadV", 6.0, 16.0, "shapes") ?: 8.0,
            bubbleMaxWidth = obj.optionalBounded("bubbleMaxWidth", 0.65, 0.92, "shapes") ?: 0.82,
        )
    }

    private fun parseComponents(el: JsonElement?): ThemeComponentSpec {
        if (el == null || el is JsonNull) return ThemeComponentSpec()
        val obj = el as? JsonObject ?: throw ThemePackFormatException("components must be an object")
        obj.checkKeys(COMPONENT_KEYS, "components")
        return ThemeComponentSpec(
            headerStyle = obj.pickEnum("headerStyle", ThemeHeaderStyle.values(), ThemeHeaderStyle.glass, "components"),
            composerStyle = obj.pickEnum("composerStyle", ThemeComposerStyle.values(), ThemeComposerStyle.floatingGlass, "components"),
            sendButtonStyle = obj.pickEnum("sendButtonStyle", ThemeSendButtonStyle.values(), ThemeSendButtonStyle.primary, "components"),
            userBubbleStyle = obj.pickEnum("userBubbleStyle", ThemeUserBubbleStyle.values(), ThemeUserBubbleStyle.soft, "components"),
            assistantStyle = obj.pickEnum("assistantStyle", ThemeAssistantStyle.values(), ThemeAssistantStyle.plain, "components"),
            useReadingFontForReply = obj.optionalBool("useReadingFontForReply", false, "components"),
            suggestionCardStyle = obj.pickEnum("suggestionCardStyle", ThemeSuggestionCardStyle.values(), ThemeSuggestionCardStyle.glass, "components"),
            codeBlockStyle = obj.pickEnum("codeBlockStyle", ThemeCodeBlockStyle.values(), ThemeCodeBlockStyle.well, "components"),
            sendButtonShape = obj.pickEnum("sendButtonShape", ThemeSendButtonShape.values(), ThemeSendButtonShape.circle, "components"),
            codeHeaderStyle = obj.pickEnum("codeHeaderStyle", ThemeCodeHeaderStyle.values(), ThemeCodeHeaderStyle.bar, "components"),
            turnDivider = obj.pickEnum("turnDivider", ThemeTurnDivider.values(), ThemeTurnDivider.none, "components"),
            headingStyle = obj.pickEnum("headingStyle", ThemeHeadingStyle.values(), ThemeHeadingStyle.plain, "components"),
            bulletStyle = obj.pickEnum("bulletStyle", ThemeBulletStyle.values(), ThemeBulletStyle.dot, "components"),
            headerTitleFont = obj.pickEnum("headerTitleFont", ThemeHeaderTitleFont.values(), ThemeHeaderTitleFont.ui, "components"),
            userLabel = parseLocalizedText(obj["userLabel"], "components.userLabel", 16),
            assistantLabel = parseLocalizedText(obj["assistantLabel"], "components.assistantLabel", 16),
            assistantAvatar = parseImageAsset(obj["assistantAvatar"], "components.assistantAvatar"),
            userAvatar = parseImageAsset(obj["userAvatar"], "components.userAvatar"),
            composerHint = parseLocalizedText(obj["composerHint"], "components.composerHint", 30),
        )
    }

    private fun parseEmptyState(el: JsonElement?): ThemeEmptyStateSpec {
        if (el == null || el is JsonNull) return ThemeEmptyStateSpec()
        val obj = el as? JsonObject ?: throw ThemePackFormatException("emptyState must be an object")
        obj.checkKeys(EMPTY_STATE_KEYS, "emptyState")
        val heroImage = parseImageAsset(obj["heroImage"], "emptyState.heroImage")
        val heroGlyphEl = obj["heroGlyph"]
        val heroGlyph = if (heroGlyphEl == null || heroGlyphEl is JsonNull) {
            null
        } else {
            val s = heroGlyphEl.asStringOrNull()
            if (!isNonBlankText(s, 4)) {
                throw ThemePackFormatException("emptyState.heroGlyph must be 1 to 4 characters")
            }
            s
        }
        val heroStyle = obj.pickEnum("heroStyle", ThemeHeroStyle.values(), ThemeHeroStyle.whale, "emptyState")
        if (heroStyle == ThemeHeroStyle.customImage && heroImage == null) {
            throw ThemePackFormatException("emptyState.heroImage is required when heroStyle is customImage")
        }
        if ((heroStyle == ThemeHeroStyle.glyph || heroStyle == ThemeHeroStyle.seal) && heroGlyph == null) {
            throw ThemePackFormatException("emptyState.heroGlyph is required when heroStyle is glyph or seal")
        }
        return ThemeEmptyStateSpec(
            layout = obj.pickEnum("layout", ThemeEmptyLayout.values(), ThemeEmptyLayout.centered, "emptyState"),
            heroStyle = heroStyle,
            heroImage = heroImage,
            useReadingFontForGreeting = obj.optionalBool("useReadingFontForGreeting", false, "emptyState"),
            showConnectedSubtitle = obj.optionalBool("showConnectedSubtitle", true, "emptyState"),
            suggestionsDisplay = obj.pickEnum("suggestionsDisplay", ThemeSuggestionsDisplay.values(), ThemeSuggestionsDisplay.expanded, "emptyState"),
            heroGlyph = heroGlyph,
            heroScale = obj.optionalBounded("heroScale", 0.6, 2.0, "emptyState") ?: 1.0,
            greeting = parseLocalizedText(obj["greeting"], "emptyState.greeting", 40),
            subtitle = parseLocalizedText(obj["subtitle"], "emptyState.subtitle", 60),
        )
    }

    private fun parseImageAsset(el: JsonElement?, path: String): String? {
        if (el == null || el is JsonNull) return null
        val s = el.asStringOrNull()
        if (!isSafeThemeAssetName(s, THEME_IMAGE_EXTENSIONS)) {
            throw ThemePackFormatException("$path must be a local .png, .webp or .gif filename")
        }
        return s
    }

    private fun colorOverridesToJson(overrides: ThemeColorOverrides): JsonObject = buildJsonObject {
        for (key in ThemeColorOverrides.TOKEN_KEYS) {
            overrides[key]?.let { put(key, formatThemeHexColor(it)) }
        }
    }

    private fun localizedTextToJson(text: ThemeLocalizedText): JsonObject = buildJsonObject {
        text.zh?.let { put("zh", it) }
        text.en?.let { put("en", it) }
    }

    private fun paletteToJson(p: ThemePaletteSpec): JsonObject = buildJsonObject {
        put("seed", formatThemeHexColor(p.seed))
        p.seedDark?.let { put("seedDark", formatThemeHexColor(it)) }
        p.tintHue?.let { put("tintHue", it) }
        if (!closeDouble(p.tintChroma, 1.0)) put("tintChroma", p.tintChroma)
        if (!closeDouble(p.glowOpacity, 1.0)) put("glowOpacity", p.glowOpacity)
        if (!p.light.isEmpty) put("light", colorOverridesToJson(p.light))
        if (!p.dark.isEmpty) put("dark", colorOverridesToJson(p.dark))
    }

    private fun surfacesToJson(s: ThemeSurfaceSpec): JsonObject = buildJsonObject {
        put("preset", s.preset.name)
        s.chromeBlur?.let { put("chromeBlur", it) }
        s.sheetBlur?.let { put("sheetBlur", it) }
        s.cardOpacity?.let { put("cardOpacity", it) }
        s.pillOpacity?.let { put("pillOpacity", it) }
        s.hairlineWidth?.let { put("hairlineWidth", it) }
        s.rimOpacity?.let { put("rimOpacity", it) }
        s.shadowOpacity?.let { put("shadowOpacity", it) }
        s.backdropImage?.let { put("backdropImage", it) }
        if (!closeDouble(s.backdropOpacity, 0.18)) put("backdropOpacity", s.backdropOpacity)
        if (s.backdropRepeat) put("backdropRepeat", true)
        if (!s.backdropAnimate) put("backdropAnimate", false)
        if (!closeDouble(s.backdropBlur, 0.0)) put("backdropBlur", s.backdropBlur)
        if (s.backdropAlign != ThemeBackdropAlign.center) put("backdropAlign", s.backdropAlign.name)
        if (s.pattern != ThemeBackdropPattern.none) put("pattern", s.pattern.name)
        if (!closeDouble(s.patternOpacity, 0.06)) put("patternOpacity", s.patternOpacity)
        if (!closeDouble(s.patternScale, 1.0)) put("patternScale", s.patternScale)
        if (s.glowLayout != ThemeGlowLayout.corners) put("glowLayout", s.glowLayout.name)
        if (s.backdropGradient != ThemeBackdropGradient.vertical) put("backdropGradient", s.backdropGradient.name)
    }

    private fun typographyToJson(t: ThemeTypographySpec): JsonObject = buildJsonObject {
        if (t.uiFont != "system") put("uiFont", t.uiFont)
        if (t.readingFont != "system") put("readingFont", t.readingFont)
        if (t.headingFont != "system") put("headingFont", t.headingFont)
        if (t.codeFont != "JetBrainsMono") put("codeFont", t.codeFont)
        if (!closeDouble(t.readingScale, 1.0)) put("readingScale", t.readingScale)
        if (!closeDouble(t.readingLineHeight, 1.55)) put("readingLineHeight", t.readingLineHeight)
        if (!closeDouble(t.headingScale, 1.0)) put("headingScale", t.headingScale)
        if (!closeDouble(t.readingLetterSpacing, 0.0)) put("readingLetterSpacing", t.readingLetterSpacing)
        if (!closeDouble(t.headingLetterSpacing, 0.0)) put("headingLetterSpacing", t.headingLetterSpacing)
        t.headingWeight?.let { put("headingWeight", it) }
        if (!closeDouble(t.codeScale, 1.0)) put("codeScale", t.codeScale)
    }

    private fun shapesToJson(s: ThemeShapeSpec): JsonObject = buildJsonObject {
        if (!closeDouble(s.cornerScale, 1.0)) put("cornerScale", s.cornerScale)
        if (!closeDouble(s.borderWidth, 0.5)) put("borderWidth", s.borderWidth)
        if (!closeDouble(s.turnGap, 24.0)) put("turnGap", s.turnGap)
        if (!closeDouble(s.inTurnGap, 8.0)) put("inTurnGap", s.inTurnGap)
        if (!closeDouble(s.gutter, 16.0)) put("gutter", s.gutter)
        if (s.cornerStyle != ThemeCornerStyle.squircle) put("cornerStyle", s.cornerStyle.name)
        if (s.bubbleCorners != ThemeBubbleCorners.uniform) put("bubbleCorners", s.bubbleCorners.name)
        s.bubbleRadius?.let { put("bubbleRadius", it) }
        s.cardRadius?.let { put("cardRadius", it) }
        s.codeRadius?.let { put("codeRadius", it) }
        s.composerRadius?.let { put("composerRadius", it) }
        if (!closeDouble(s.bubblePadH, 16.0)) put("bubblePadH", s.bubblePadH)
        if (!closeDouble(s.bubblePadV, 8.0)) put("bubblePadV", s.bubblePadV)
        if (!closeDouble(s.bubbleMaxWidth, 0.82)) put("bubbleMaxWidth", s.bubbleMaxWidth)
    }

    private fun componentsToJson(c: ThemeComponentSpec): JsonObject = buildJsonObject {
        if (c.headerStyle != ThemeHeaderStyle.glass) put("headerStyle", c.headerStyle.name)
        if (c.composerStyle != ThemeComposerStyle.floatingGlass) put("composerStyle", c.composerStyle.name)
        if (c.sendButtonStyle != ThemeSendButtonStyle.primary) put("sendButtonStyle", c.sendButtonStyle.name)
        if (c.userBubbleStyle != ThemeUserBubbleStyle.soft) put("userBubbleStyle", c.userBubbleStyle.name)
        if (c.assistantStyle != ThemeAssistantStyle.plain) put("assistantStyle", c.assistantStyle.name)
        if (c.useReadingFontForReply) put("useReadingFontForReply", true)
        if (c.suggestionCardStyle != ThemeSuggestionCardStyle.glass) put("suggestionCardStyle", c.suggestionCardStyle.name)
        if (c.codeBlockStyle != ThemeCodeBlockStyle.well) put("codeBlockStyle", c.codeBlockStyle.name)
        if (c.sendButtonShape != ThemeSendButtonShape.circle) put("sendButtonShape", c.sendButtonShape.name)
        if (c.codeHeaderStyle != ThemeCodeHeaderStyle.bar) put("codeHeaderStyle", c.codeHeaderStyle.name)
        if (c.turnDivider != ThemeTurnDivider.none) put("turnDivider", c.turnDivider.name)
        if (c.headingStyle != ThemeHeadingStyle.plain) put("headingStyle", c.headingStyle.name)
        if (c.bulletStyle != ThemeBulletStyle.dot) put("bulletStyle", c.bulletStyle.name)
        if (c.headerTitleFont != ThemeHeaderTitleFont.ui) put("headerTitleFont", c.headerTitleFont.name)
        c.userLabel?.let { put("userLabel", localizedTextToJson(it)) }
        c.assistantLabel?.let { put("assistantLabel", localizedTextToJson(it)) }
        c.assistantAvatar?.let { put("assistantAvatar", it) }
        c.userAvatar?.let { put("userAvatar", it) }
        c.composerHint?.let { put("composerHint", localizedTextToJson(it)) }
    }

    private fun emptyStateToJson(e: ThemeEmptyStateSpec): JsonObject = buildJsonObject {
        if (e.layout != ThemeEmptyLayout.centered) put("layout", e.layout.name)
        if (e.heroStyle != ThemeHeroStyle.whale) put("heroStyle", e.heroStyle.name)
        e.heroImage?.let { put("heroImage", it) }
        if (e.useReadingFontForGreeting) put("useReadingFontForGreeting", true)
        if (!e.showConnectedSubtitle) put("showConnectedSubtitle", false)
        if (e.suggestionsDisplay != ThemeSuggestionsDisplay.expanded) put("suggestionsDisplay", e.suggestionsDisplay.name)
        e.heroGlyph?.let { put("heroGlyph", it) }
        if (!closeDouble(e.heroScale, 1.0)) put("heroScale", e.heroScale)
        e.greeting?.let { put("greeting", localizedTextToJson(it)) }
        e.subtitle?.let { put("subtitle", localizedTextToJson(it)) }
    }

    private fun isNonBlankText(value: String?, maxCodePoints: Int): Boolean {
        if (value == null || value.isBlank()) return false
        val count = value.codePointCount(0, value.length)
        if (count > maxCodePoints) return false
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            if (cp < 32 || cp in 0xD800..0xDFFF) return false
            i += Character.charCount(cp)
        }
        return true
    }

    private fun JsonObject.checkKeys(allowed: Set<String>, section: String) {
        for (key in keys) {
            if (key !in allowed) {
                throw ThemePackFormatException("$section.$key is not supported")
            }
        }
    }

    private fun JsonObject.requireInt(key: String): Int {
        val el = this[key] ?: throw ThemePackFormatException("theme.json $key must be an integer")
        val d = el.asNumberOrNull()
        if (d == null || !d.isFinite() || d != floor(d)) {
            throw ThemePackFormatException("theme.json $key must be an integer")
        }
        return d.toInt()
    }

    private fun JsonObject.optionalBounded(
        key: String,
        min: Double,
        max: Double,
        section: String,
    ): Double? {
        val el = this[key] ?: return null
        if (el is JsonNull) return null
        val d = el.asNumberOrNull()
        if (d == null || !d.isFinite() || d < min || d > max) {
            throw ThemePackFormatException("$section.$key must be between $min and $max")
        }
        return d
    }

    private fun JsonObject.optionalBool(key: String, fallback: Boolean, section: String): Boolean {
        val el = this[key] ?: return fallback
        if (el is JsonNull) return fallback
        return el.asBooleanOrNull()
            ?: throw ThemePackFormatException("$section.$key must be a boolean")
    }

    private fun <T : Enum<T>> JsonObject.pickEnum(
        key: String,
        values: Array<T>,
        fallback: T,
        section: String,
    ): T {
        val el = this[key] ?: return fallback
        if (el is JsonNull) return fallback
        val name = el.asStringOrNull()
            ?: throw ThemePackFormatException("$section.$key is invalid")
        return values.firstOrNull { it.name == name }
            ?: throw ThemePackFormatException("$section.$key is invalid")
    }

    private fun JsonElement?.asStringOrNull(): String? =
        if (this is JsonPrimitive && isString) content else null

    private fun JsonElement?.asBooleanOrNull(): Boolean? =
        if (this is JsonPrimitive && !isString) booleanOrNull else null

    private fun JsonElement?.asNumberOrNull(): Double? =
        if (this is JsonPrimitive && !isString && booleanOrNull == null) doubleOrNull else null
}
