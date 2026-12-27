package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PresetSettingsLogicTest {
    private val strings = L10n.forTag("en")
    private fun fixture(id: String) = File(System.getProperty("preset.fixtures"), "preset_$id.yaml").readText()

    @Test fun pendingPresetMayOnlySwitchTheSameBlankSessionAndNeverPrompts(): Unit = runBlocking {
        var blank = false
        var selected = "standard"
        val carrier = PresetTestCarrier { endpoint, args ->
            when (endpoint) {
                "settings/describe" -> Json.parseToJsonElement("""{"namespaces":[]}""")
                "agentPresets/list" -> Json.parseToJsonElement("""{"presets":[{"id":"minimal"},{"id":"broken","broken":"x"}]}""")
                "session/projections" -> Json.parseToJsonElement(
                    """{"values":{"sessionListMetadata":{"blank":$blank},"agentPreset":"$selected"}}""")
                "agentPresets/select" -> {
                    assertEquals(Json.parseToJsonElement("""{"agentId":"draft","agentPreset":"minimal"}"""), args)
                    selected = "minimal"
                    JsonNull
                }
                else -> error(endpoint)
            }
        }
        suspend fun apply(id: String) = restoreNewChatPreset(carrier, "draft", id) { true }
        assertTrue(runCatching { apply("minimal") }.isFailure)
        blank = true
        for (bad in listOf("missing", "broken", "dsh-go-companion")) assertTrue(runCatching { apply(bad) }.isFailure)
        apply("minimal")
        apply("minimal")
        assertEquals(1, carrier.calls.count { it == "agentPresets/select" })
        assertFalse("session/prompt" in carrier.calls)
    }

    @Test fun shippedDocumentsPreservePredicatesPersonaAndUntouchedRows() {
        for (id in listOf("standard", "minimal", "ptc", "cordis")) {
            val yaml = fixture(id)
            assertEquals(yaml, PresetComposition.parse(yaml).render())
        }
        val config = PresetComposition.parse(fixture("standard"))
        assertEquals(22, config.rows.size)
        assertFalse(config.switchable.any { it.id == "tool-pwsh" })
        val selected = config.enabled - "tool-bash" + "tool-plugin-manager"
        val yaml = config.render(selected, "Review.\n只读", true)
        val edited = PresetComposition.parse(yaml)
        assertEquals(selected, edited.enabled)
        assertTrue(yaml.contains("disabled: !!js process.platform !== 'win32'"))
        assertEquals("Review.\n只读", edited.prompt)
        assertTrue(PresetComposition.parse(fixture("minimal")).render(prompt = "Brief").contains("includeRuntimeContext: false"))
        val bundle = PresetBundle("review", "Review", "", yaml, 10)
        assertTrue(bundle.request(strings).contains("```yaml\n${bundle.patch}\n```"))
    }

    @Test fun rejectAliasingCustomTypesDuplicateKeysAndOversizedDocuments() {
        for (input in listOf("&loop [*loop]", "!!java.lang.String value", "[".repeat(40) + "]".repeat(40),
            "value\n  id: second", "x".repeat(PRESET_YAML_LIMIT))) {
            assertTrue(runCatching { PresetComposition.parse("- id: one\n  name: sample\n  config: $input") }.isFailure)
        }
    }

    @Test fun creatorPreservesHostOrderChecksIdentityAndNeverReplays() = runBlocking {
        for (leave in listOf("session/create", "agentPresets/select", null)) {
            var current = true
            val config = "- id: tool\n  name: sample"
            val carrier = PresetTestCarrier { endpoint, args ->
                if (endpoint == leave) current = false
                when (endpoint) {
                    "settings/describe" -> Json.parseToJsonElement("""{"namespaces":[]}""")
                    "agentPresets/list" -> Json.parseToJsonElement(
                        """{"presets":[{"id":"standard","order":100},{"id":"cordis","order":0.5}]}""")
                    "agentPresets/read" -> buildJsonObject { put("agentPreset", "standard"); put("content", config) }
                    "session/create" -> {
                        assertEquals(Json.parseToJsonElement("""{"request":{"cwd":"/tmp"}}"""), args)
                        Json.parseToJsonElement("""{"sessionId":"created"}""")
                    }
                    "agentPresets/select" -> {
                        assertEquals(Json.parseToJsonElement("""{"agentId":"created","agentPreset":"cordis"}"""), args)
                        JsonPrimitive("cordis")
                    }
                    "session/prompt" -> {
                        val request = args.getValue("request").jsonObject
                        assertEquals("created", request["sessionId"]?.jsonPrimitive?.content)
                        assertTrue("dsh-preset-review/cordis.patch.yml" in request.toString())
                        Json.parseToJsonElement("""{"accepted":true}""")
                    }
                    else -> error(endpoint)
                }
            }
            val api = PresetSettingsApi(PresetHost(carrier) { current }, "/tmp")
            val list = api.read()
            assertEquals(listOf("standard", "cordis"), list.entries.map { it.id })
            assertNull(list.entries.last().order)
            val proposal = PresetDraft.open(strings, list, api.document(list.entries.first()), PresetEditMode.New)
                .renamed("Review", list.ids).review(list, strings)
            val result = runCatching { api.start(proposal) }
            if (leave == null) assertEquals("created", result.getOrThrow())
            else assertEquals(PresetIssue.Changed, result.exceptionOrNull()?.presetIssue())
            assertTrue(runCatching { api.start(proposal) }.isFailure)
            assertEquals(1, carrier.calls.count { it == "session/create" })
            assertEquals(if (leave == null) 1 else 0, carrier.calls.count { it == "session/prompt" })
            assertFalse("commands/execute" in carrier.calls)
        }
    }

    @Test fun onlyOneRemovableProfileBundleMayOwnACustomPreset() = runBlocking {
        val bundle = """{"name":"@local/review","removable":true,"rows":[{"rowId":"preset-review","moduleName":"$PRESET_MODULE"}]}"""
        var installed = "[$bundle]"
        val api = PresetSettingsApi(PresetHost(PresetTestCarrier { _, _ -> Json.parseToJsonElement(installed) }) { true }, null)
        assertNull(api.owner(PresetEntry("standard")))
        assertNotNull(api.owner(PresetEntry("review")))
        installed = "[$bundle,$bundle]"
        assertNull(api.owner(PresetEntry("review")))
    }
}
