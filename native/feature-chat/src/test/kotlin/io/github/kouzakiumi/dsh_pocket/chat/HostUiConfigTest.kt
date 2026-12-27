package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class HostUiConfigTest {
    private val host = "local:local"
    private val fixtures = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/test/ui_config/fixtures") }.first { it.isDirectory }

    @Test fun statusUsesTheOriginalFieldNamesWithoutShowingCommandPayloads() {
        val s = L10n.forTag("en")
        fun label(key: String, value: JsonElement) = HostUiEntry(key, "/source", value).settingLabel(s)
        assertEquals(s.shellThemeMode to s.commonDark, label("theme.mode", JsonPrimitive("dark")))
        assertEquals(s.commonHide to s.shellHideTurnFooter, label("hide.turnFooter", JsonPrimitive(true)))
        assertEquals(s.shellHeaderActions to s.shellAllHidden, label("header.actions", JsonArray(emptyList())))
        val command = buildJsonObject { put("title", "private command") }
        assertEquals(s.shellQuickActions to s.shellSettingCount(1), label("composer.quickActions", JsonArray(listOf(command))))
    }

    @Test fun sharedFlutterAndCheckMjsFixturesAgreeOnEveryDroppedItemAndSyntaxPosition() {
        val expected = fixtures.listFiles().orEmpty().filter { it.name.endsWith(".expected.json") }
        assertTrue(expected.size >= 27)
        for (file in expected.sortedBy { it.name }) {
            val name = file.name.removeSuffix(".expected.json")
            val source = File(fixtures, "$name.json").readText()
            val cfg = parseHostUiConfig(source, host, strings = L10n.forTag("zh"))
            val summary = buildJsonObject {
                put("applied", cfg.appliedCount)
                put("fatal", cfg.fatal)
                putJsonArray("issues") {
                    for (issue in cfg.issues) addJsonObject {
                        put("pointer", issue.pointer)
                        put("kind", issue.kind)
                        put("message", issue.message)
                    }
                }
            }
            assertEquals(name, Json.parseToJsonElement(file.readText()), summary)
        }
    }

    @Test fun explicitEmptyAndInvalidAreDifferentAndActionsRemainInertData() {
        fun load(name: String) = parseHostUiConfig(File(fixtures, "$name.json").readText(), host)
        assertTrue(checkNotNull(load("header-empty").headerActions).isEmpty())
        assertNull(load("header-all-invalid").headerActions)
        val full = load("valid-full")
        // The saved Root build dropped the pet entry (1efc5e128, parser_test.dart).
        assertEquals(14, full.appliedCount)
        val mixed = load("errors-mixed")
        assertEquals("ignored", mixed.issues.single { it.pointer.startsWith("/pet") }.kind)
        assertEquals(listOf("总结", "命令", "多余"), mixed.quickActions?.map { it.label })
        assertEquals("schedule", full.headerActions?.first()?.builtin)
        assertEquals(0xe06b, hostUiIcon(full.headerActions?.last()?.icon))
        assertEquals("send", full.quickActions?.first()?.action?.type)
        assertEquals("/compact", full.quickActions?.last()?.action?.line)
        assertEquals("看看今天的待办", full.suggestions?.single()?.title)
        assertEquals("hidden", full.seat("conversation.input.dock", "dsh-cost-meter"))
        assertEquals("daiqing", full.accent)
        assertEquals(listOf("ctrl+k", "ctrl+shift+n", "f5", "alt+/"), load("shortcuts").shortcuts?.map { it.keys })
        val actions = load("actions").quickActions.orEmpty().map { it.action }
        assertEquals("https://example.com/a?b=1#c", actions.first()?.url)
        assertEquals(listOf("link", "link", "command", "command"), actions.map { it?.type })
        assertEquals("/plan 写一个计划", actions[2]?.line)
        assertEquals("/compact", actions.last()?.line)
    }

    @Test fun limitsApplyToBytesUnicodeScalarsAndIndividualActionsBeforeExecution() {
        val huge = buildJsonObject {
            put("version", 1)
            put("name", "界".repeat(22_000))
        }
        assertTrue(parseHostUiConfig(huge.toString(), host).fatal)
        val cfg = parseHostUiConfig("""{"version":1,"composer":{"quickActions":[
            {"label":"📌📌📌📌📌📌📌📌📌📌📌","action":{"type":"send","text":"  draft\r\nor edit  "}},
            {"label":"bad","action":{"type":"open","page":"not-defined"}},
            {"label":"bad","action":{"type":"command","name":"x","args":"a\n/b"}},
            {"label":"bad","action":{"type":"link","url":"https://user:pass@example.com"}}
        ]}}""", host)
        assertEquals("📌".repeat(10), cfg.quickActions?.single()?.label)
        assertEquals("draft\nor edit", cfg.quickActions?.single()?.action?.text)
        assertEquals(3, cfg.notAppliedCount)
        assertEquals(1, cfg.appliedCount)
    }

    @Test fun restoresOnlyThisHostAndCanonicalValueUntilItChanges() {
        val text = """{"version":1,"theme":{"mode":"dark"},"hide":["turnFooter"],"composer":{
            "quickActions":[{"label":"A","action":{"text":"Hi","type":"send"}}]}}"""
        val cfg = parseHostUiConfig(text, host)
        assertEquals("7b9365c5e1321c0b", cfg.entries.getValue("theme.mode").hash)
        assertEquals("b5bea41b6c623f7c", cfg.entries.getValue("hide.turnFooter").hash)
        assertEquals("3f834fe179305d02", cfg.entries.getValue("composer.quickActions").hash)
        val other = parseHostUiConfig(text, "ssh:test").updatedIgnores(null, "theme.mode")
        val saved = cfg.updatedIgnores(other, "hide.turnFooter")
        val hidden = cfg.withIgnores(saved)
        assertEquals("dark", hidden.themeMode)
        assertFalse(hidden.hides("turnFooter"))
        assertEquals(2, hidden.appliedCount)
        assertEquals(other, hidden.updatedIgnores(saved, "hide.turnFooter", false))
        assertEquals(other, parseHostUiConfig(text.replace("turnFooter", "tokenCount"), host).updatedIgnores(saved))
        assertEquals(saved, parseHostUiConfig("{", host).updatedIgnores(saved))
        assertNull(parseHostUiConfig(text, "ssh:test", saved).themeMode)
        assertEquals("light", parseHostUiConfig(text.replace("dark", "light"), "ssh:test", saved).themeMode)
    }
}
