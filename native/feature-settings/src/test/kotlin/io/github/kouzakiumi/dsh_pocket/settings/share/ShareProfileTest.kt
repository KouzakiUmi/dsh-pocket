package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.settings.*
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ShareProfileTest {
    private val s = L10n.forTag("en")

    @Test fun excludesPrivateFieldsPathsAndDecodedQueryKeysBeforeOfferingAProfile() {
        for (key in listOf("accessToken", "API_KEY", "client_secret", "X-Api-Key", "session.key"))
            assertTrue(key, profileSecretName(key))
        for (key in listOf("apiKeyEnv", "maxTokens", "keyId", "shortcutKey"))
            assertFalse(key, profileSecretName(key))
        for (value in listOf("file:/root/key", "~/kit", "C:\\Users", "/root/.dsh", "Bearer short",
            "https://user:pass@owner.example", "https://owner.example/a?ok=1&%61pi%5fkey=k",
            "https://owner.example/a?oops=1&token=%ED%"))
            assertTrue(value, privateProfileString(value))
        assertFalse(privateProfileString("https://owner.example/a?tokenizer=1"))
        fun field(key: String, raw: String) = EngineField(listOf(key), EngineSpec(EngineKind.Text),
            JsonPrimitive(raw), null, JsonPrimitive(raw))
        val fields = listOf(field("apiKeyEnv", "CHAT_KEY"), field("accessToken", "value"),
            field("baseUrl", "https://owner.example"), field("root", "/root"))
        val options = EngineSection("custom", null, 0, fields, true, false)
        assertEquals(setOf("apiKeyEnv", "baseUrl"), options.forSharing()!!.keys)
        assertNull(EngineSection("ui-account", null, 0, fields, true, false).forSharing())
        assertNull(options.review(buildJsonObject { put("accessToken", "incoming") }))
        assertTrue(options.review(buildJsonObject { put("baseUrl", "https://new.example") })!!.sensitive)
    }

    @Test fun oldProfilesCannotBringBackCloudLoggingOrItsPlugin() {
        val logger = "@deepseek-ai/dsh-session-log-deepseek"
        val bundle = ProfileBundle.decode(buildJsonObject {
            putJsonObject("settings") {
                putJsonObject(SESSION_LOG_NS) { put("enabled", true) }
                putJsonObject("session-log-export") { put("enabled", true) }
            }
            putJsonArray("plugins") {
                for (name in listOf(logger, "local-panel")) addJsonObject {
                    put("name", name)
                    put("source", "official")
                }
            }
        }, null)
        assertEquals(setOf("session-log-export"), bundle.settings.keys)
        assertEquals("local-panel", bundle.plugins.single().getValue("name").jsonPrimitive.content)
    }

    @Test fun profileWireIncludesOnlySelectedItemsAndPresetsFollowTheirOwner() {
        val plugin = buildJsonObject {
            put("name", "sample")
            put("source", "npm")
            put("spec", "sample@1.2.3")
            put("version", "1.2.3")
        }
        val preset = buildJsonObject { put("id", "tools"); put("bundle", "sample") }
        val skill = ProfileSkill("notes", mapOf("SKILL.md" to "Use notes", "lib/name.txt" to "Original"))
        val bundle = ProfileBundle(mapOf("web" to buildJsonObject { put("poll", true) }), listOf(plugin),
            listOf(preset), listOf(skill.encode()), "personal")
        val small = bundle.body(setOf("skill:notes"), "Private")
        assertEquals(setOf("v", "kind", "created", "name", "skills"), small.keys)
        val replay = decodeShare(profileCode(bundle.body(setOf("plugin:sample", "skill:notes"), "Travel")), s)
        assertNull(replay.preferences)
        assertFalse(replay.conversation)
        val profile = requireNotNull(replay.profile)
        assertEquals(listOf(preset), profile.presets)
        assertEquals(skill.files, profile.skills.single().skill().files)
        assertEquals("sample@1.2.3", sharedPluginChange(profile.plugins.single(), null)!!.entry!!.target.spec)
        assertNull(sharedPluginChange(plugin, PluginBundle("sample", true, installed = true)))
        assertNull(sharedPluginChange(plugin, PluginBundle("sample", version = "1.2.3", installed = true)))
        for (bad in listOf("other@1.2.3", "file:private.tgz", "sample@latest", "sample@1.2.3 && echo")) {
            val forged = JsonObject(plugin + ("spec" to JsonPrimitive(bad)))
            assertTrue(runCatching {
                ProfileBundle.decode(buildJsonObject { put("plugins", JsonArray(listOf(forged))) }, null)
            }.isFailure)
        }
    }

    @Test fun refusesAmbiguousPathsLargeUtf8AndCredentialsInSkills() {
        for (path in listOf("../outside", "lib//bad", ".git/config", "a/b/c/d/e", "SKILL.md/child")) {
            assertTrue(runCatching { ProfileSkill("safe", mapOf("SKILL.md" to "a", path to "b")) }.isFailure)
        }
        assertTrue(runCatching { ProfileSkill("safe", mapOf("SKILL.md" to "汉".repeat(23000))) }.isFailure)
        assertFalse(ProfileSkill("safe", mapOf("SKILL.md" to "API_KEY=do-not-send-this")).shareable)
    }

    @Test fun reviewBindsAnActualDescribedFieldToTheOriginalLoginAndPermission(): Unit = runBlocking {
        val fixture = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "packages/dsh_client/test/fixtures/settings_describe.json") }.first { it.isFile }
        val description = Json.parseToJsonElement(fixture.readText())
        val carrier = PresetTestCarrier { endpoint, _ ->
            when (endpoint) {
                "settings/describe" -> description
                "credentials/describe" -> buildJsonObject {}
                else -> error("Unexpected write $endpoint")
            }
        }
        val incoming = ProfileBundle(mapOf("subagent" to buildJsonObject { put("maxDepth", 3) }),
            emptyList(), emptyList(), emptyList(), null)
        var signedIn = true
        val review = ProfileSession(carrier, null, s) { signedIn }
        review.read(incoming)
        val change = review.changes.getValue("subagent")
        assertFalse(change.sensitive)
        signedIn = false
        assertTrue(runCatching { review.apply(listOf(change)) }.isFailure)
        val other = ProfileSession(carrier, null, s) { true }
        other.read(incoming)
        assertTrue(runCatching { other.apply(listOf(change)) }.isFailure)
        carrier.blocked += "settings/mutate"
        val denied = ProfileSession(carrier, null, s) { true }
        denied.read(incoming)
        assertTrue(denied.changes.isEmpty())
        assertFalse("settings/mutate" in carrier.calls)
    }

    @Test fun verifiedMovesUndoAndRollBackAfterFailedInstallLostLoginOrFailedReadback() {
        val files = mutableMapOf("live" to "old", "pending" to "new")
        fun move(from: String, to: String) {
            check(to !in files)
            files[to] = files.remove(from)!!
        }
        fun swap(from: String = "pending", to: String = "backup", fail: String = "") {
            profileSwap(
                guard = { if ("live" !in files && fail == "logout") error(fail) },
                archive = { move("live", to) },
                install = { if (fail == "install") error(fail); move(from, "live") },
                verify = { if (fail == "verify") error(fail) },
                withdraw = { move("live", from) }, restore = { move(to, "live") },
            )
        }
        val previous = files.toMap()
        for (failure in listOf("install", "logout", "verify")) {
            assertTrue(runCatching { swap(fail = failure) }.isFailure)
            assertEquals(previous, files)
        }
        swap()
        assertEquals(mapOf("live" to "new", "backup" to "old"), files)
        swap("backup", "pending")
        assertEquals(previous, files)
    }
}
