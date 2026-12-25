package io.github.kouzakiumi.dsh_pocket.core.design

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ThemePackParserTest {

    private fun seamManifest(vararg extras: Pair<String, kotlinx.serialization.json.JsonElement>): JsonObject =
        buildJsonObject {
            put("schema", 1)
            put("id", "seams")
            put("name", "Seams")
            for ((key, value) in extras) put(key, value)
        }

    @Test
    fun builtInPacksRoundTripThroughJson() {
        assertEquals(
            listOf("paper", "bamboo-celadon", "terminal-noir", "sakura-card", "amber-cafe"),
            ThemePack.BUILT_INS.map { it.id },
        )
        for (pack in ThemePack.BUILT_INS) {
            val encoded = ThemePackParser.encodeToString(pack)
            val reparsed = ThemePackParser.parse(encoded)
            assertEquals("Round-trip mismatch for ${pack.id}", pack, reparsed)
        }
    }

    @Test
    fun seamFieldsRoundTripAndKeepTokenKeysAligned() {
        val manifest = seamManifest(
            "palette" to buildJsonObject {
                put("seed", "#2B6A58")
                put(
                    "light",
                    buildJsonObject {
                        put("link", "#1A5FB4")
                        put("rule", "#802B6A58")
                        put("patternInk", "#14322A")
                    },
                )
                put(
                    "dark",
                    buildJsonObject {
                        put("sendButton", "#7FC7B0")
                        put("onSendButton", "#0E1315")
                        put("cardFill", "#CC1A2521")
                        put("danger", "#FF6B6B")
                        put("syntaxKeyword", "#E0A458")
                        put("syntaxString", "#9CCB8B")
                        put("syntaxNumber", "#F2B880")
                        put("syntaxComment", "#997F8A80")
                        put("syntaxFunction", "#8FB8DE")
                        put("syntaxType", "#7FC7B0")
                    },
                )
            },
            "surfaces" to buildJsonObject {
                put("preset", "paper")
                put("pattern", "grid")
                put("patternOpacity", 0.1)
                put("patternScale", 1.5)
                put("glowLayout", "top")
                put("backdropImage", "rain.gif")
                put("backdropBlur", 40)
                put("backdropAlign", "bottom")
                put("backdropAnimate", false)
            },
            "typography" to buildJsonObject {
                put("readingLetterSpacing", 0.3)
                put("headingLetterSpacing", -0.5)
                put("headingWeight", 700)
                put("codeScale", 0.9)
            },
            "shapes" to buildJsonObject {
                put("cornerStyle", "bevel")
                put("bubbleCorners", "tail")
                put("bubbleRadius", 20)
                put("cardRadius", 0)
                put("codeRadius", 6)
                put("composerRadius", 36)
                put("bubblePadH", 18)
                put("bubblePadV", 10)
            },
            "components" to buildJsonObject {
                put("assistantStyle", "quote")
                put("sendButtonStyle", "outlined")
                put("sendButtonShape", "square")
                put("codeHeaderStyle", "plain")
                put("turnDivider", "dashed")
                put("headingStyle", "marker")
                put("bulletStyle", "diamond")
                put("headerTitleFont", "heading")
                put("userLabel", buildJsonObject { put("zh", "我"); put("en", "Me") })
                put("assistantLabel", buildJsonObject { put("en", "Reply") })
                put("assistantAvatar", "bot.webp")
                put("userAvatar", "me.png")
                put("composerHint", buildJsonObject { put("zh", "写点什么") })
            },
            "emptyState" to buildJsonObject {
                put("heroStyle", "seal")
                put("heroGlyph", "竹韵")
                put("heroScale", 1.4)
                put("greeting", buildJsonObject { put("zh", "见字如面") })
                put("subtitle", buildJsonObject { put("zh", "慢慢写"); put("en", "Take your time") })
            },
        )

        val pack = ThemePackParser.parse(manifest)
        assertEquals(0xFF1A5FB4.toInt(), pack.palette.light.link)
        assertEquals(0x802B6A58.toInt(), pack.palette.light.rule)
        assertEquals(ThemeBackdropPattern.grid, pack.surfaces.pattern)
        assertEquals(700, pack.typography.headingWeight)
        assertEquals(0.0, pack.shapes.cardRadius!!, 0.0001)
        assertEquals(ThemeTurnDivider.dashed, pack.components.turnDivider)
        assertEquals("竹韵", pack.emptyState.heroGlyph)
        assertEquals(0xCC1A2521.toInt(), pack.palette.dark.cardFill)
        assertFalse(pack.surfaces.backdropAnimate)
        assertEquals(setOf("rain.gif", "bot.webp", "me.png"), pack.referencedImages)
        assertEquals(pack, ThemePackParser.parse(ThemePackParser.encodeToString(pack)))

        // One distinct value per token proves TOKEN_KEYS, getters, and fromMap stay aligned.
        ThemeColorOverrides.TOKEN_KEYS.forEachIndexed { index, key ->
            val colour = (0xFF000000L + index).toInt()
            val one = ThemeColorOverrides().withToken(key, colour)
            assertEquals("Mismatch for $key", colour, one[key])
            assertTrue("Clearing $key should make overrides empty", one.withToken(key, null).isEmpty)
        }
    }

    @Test
    fun rejectsOutOfRangeAndInvalidManifests() {
        val badCases = listOf(
            seamManifest("schema" to JsonPrimitive(2)),
            seamManifest("unknownField" to JsonPrimitive(true)),
            seamManifest("id" to JsonPrimitive("Bad_ID")),
            seamManifest("surfaces" to buildJsonObject { put("patternScale", 3.5) }),
            seamManifest("surfaces" to buildJsonObject { put("pattern", "stripes") }),
            seamManifest("surfaces" to buildJsonObject { put("backdropBlur", 41) }),
            seamManifest("surfaces" to buildJsonObject { put("backdropImage", "photo.jpg") }),
            seamManifest("typography" to buildJsonObject { put("headingWeight", 650) }),
            seamManifest("shapes" to buildJsonObject { put("bubbleRadius", 37) }),
            seamManifest("shapes" to buildJsonObject { put("bubbleMaxWidth", 0.5) }),
            seamManifest("components" to buildJsonObject { put("bulletStyle", "star") }),
            seamManifest("components" to buildJsonObject { put("userLabel", buildJsonObject { put("zh", "字".repeat(17)) }) }),
            seamManifest("components" to buildJsonObject { put("userLabel", buildJsonObject { put("ja", "わたし") }) }),
            seamManifest("emptyState" to buildJsonObject { put("heroScale", 0.5) }),
            seamManifest("emptyState" to buildJsonObject { put("heroStyle", "glyph") }),
            seamManifest("emptyState" to buildJsonObject { put("heroStyle", "seal"); put("heroGlyph", "一二三四五") }),
            seamManifest("emptyState" to buildJsonObject { put("heroStyle", "customImage") }),
            seamManifest("palette" to buildJsonObject { put("light", buildJsonObject { put("link", "blue") }) }),
            seamManifest("tags" to JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("a")))),
            seamManifest("source" to JsonPrimitive("http://insecure.example/theme")),
        )
        for (bad in badCases) {
            try {
                ThemePackParser.parse(bad)
                fail("Expected ThemePackFormatException for $bad")
            } catch (_: ThemePackFormatException) {
                // expected
            }
        }
    }

    @Test
    fun extendsBuiltInOverridesAndDropsNullKeys() {
        val raw = seamManifest(
            "extends" to JsonPrimitive("paper"),
            "palette" to buildJsonObject {
                put(
                    "light",
                    buildJsonObject {
                        put("link", "#112233")
                        put("userBubble", JsonNull)
                    },
                )
            },
            "components" to buildJsonObject {
                put("assistantStyle", "quote")
                put("sendButtonStyle", JsonNull)
            },
            "typography" to JsonNull,
        )
        val pack = ThemePackParser.parse(raw)
        assertEquals("seams", pack.id)
        assertEquals("Seams", pack.name)
        assertEquals(ThemePack.PAPER.palette.seed, pack.palette.seed)
        assertEquals(0xFF112233.toInt(), pack.palette.light.link)
        assertNull(pack.palette.light.userBubble)
        assertEquals(ThemeAssistantStyle.quote, pack.components.assistantStyle)
        assertEquals(ThemeSendButtonStyle.primary, pack.components.sendButtonStyle)
        assertEquals(ThemeTypographySpec(), pack.typography)
        assertEquals(ThemePack.PAPER.emptyState, pack.emptyState)

        val serialized = ThemePackParser.toJson(pack)
        assertFalse(serialized.containsKey("extends"))
        assertEquals(pack, ThemePackParser.parse(serialized))

        try {
            ThemePackParser.parse(seamManifest("extends" to JsonPrimitive("does-not-exist")))
            fail("Expected ThemePackFormatException for unknown extends parent")
        } catch (_: ThemePackFormatException) {
            // expected
        }
    }

    @Test
    fun localizedTextAndHexHelpersBehaveAsDocumented() {
        val both = ThemeLocalizedText(zh = "你好", en = "Hello")
        assertEquals("Hello", both.resolve("en"))
        assertEquals("你好", both.resolve("zh"))
        assertEquals("你好", both.resolve("zh-CN"))
        for (locale in listOf("ja", "ru", "es", "ko")) {
            assertEquals("Hello", both.resolve(locale))
        }
        assertEquals("你好", both.resolve(null))
        assertEquals("你好", ThemeLocalizedText(zh = "你好").resolve("en"))
        assertEquals("Hello", ThemeLocalizedText(en = "Hello").resolve("zh"))

        assertEquals(0xFF1A5FB4.toInt(), parseThemeHexColor("#1a5fb4"))
        assertEquals(0x802B6A58.toInt(), parseThemeHexColor("#802B6A58"))
        assertNull(parseThemeHexColor("red"))
        assertEquals("#1A5FB4", formatThemeHexColor(0xFF1A5FB4.toInt()))
        assertEquals("#802B6A58", formatThemeHexColor(0x802B6A58.toInt()))
        assertEquals("#FF1A5FB4", formatThemeHexColor(0xFF1A5FB4.toInt(), includeAlpha = true))

        assertTrue(isSafeThemeAssetName("book.otf", THEME_FONT_EXTENSIONS))
        assertFalse(isSafeThemeAssetName("../evil.ttf", THEME_FONT_EXTENSIONS))
        assertNotNull(ThemePack.builtInById("paper"))
        assertEquals("user-warm", publicThemeIdFor("user-user-warm"))
    }
}
