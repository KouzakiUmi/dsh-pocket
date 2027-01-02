package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

internal class PresetTestCarrier(
    val respond: (String, JsonObject) -> JsonElement?,
) : DshCarrier {
    override val kind = "relay"
    val calls = mutableListOf<String>()
    val blocked = mutableSetOf<String>()
    override fun allowsEndpoint(endpoint: String) = endpoint !in blocked
    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        calls += endpoint
        return DshRpcResult.Ok(respond(endpoint, args))
    }
    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected subscription")
}

class PermissionSettingsLogicTest {
    @Test fun aStoredElevatedIdDoesNotReplaceTheHoldAndChangedChoicesRequireFreshReview(): Unit = runBlocking {
        val labels = io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n.forTag("en")
        var selected = "read-only"
        var offer = "auto"
        val carrier = PresetTestCarrier { endpoint, args ->
            Json.parseToJsonElement(when (endpoint) {
                "settings/describe" -> """{"namespaces":[]}"""
                "permissionPresets/catalog" -> """{"options":[{"value":"read-only"},{"value":"$offer"}]}"""
                "session/projections" -> """{"values":{"permissions":{"currentValue":"$selected"}}}"""
                "commands/execute" -> {
                    assertEquals("draft", args["agentId"]?.jsonPrimitive?.content)
                    assertEquals("/permission auto", args["line"]?.jsonPrimitive?.content)
                    selected = "auto"
                    """{"commandId":"initial-id","result":{"kind":"success"}}"""
                }
                else -> error(endpoint)
            })
        }
        val picked = newChatPermissions(carrier, labels) { true }.single { it.id == "auto" }
        assertTrue(runCatching { applyNewChatPermission(carrier, "draft", picked, { true }) { false } }.isFailure)
        assertTrue(runCatching {
            applyNewChatPermission(carrier, "draft", picked, { true }) { offer = "changed"; true }
        }.isFailure)
        assertFalse("commands/execute" in carrier.calls)
        offer = "auto"
        val received = mutableListOf<String>()
        applyNewChatPermission(carrier, "draft", picked, { true }, onCommand = { received.add(it) }) { true }
        applyNewChatPermission(carrier, "draft", picked, { true }) { error("already applied") }
        assertEquals(listOf("initial-id"), received)
        assertEquals(1, carrier.calls.count { it == "commands/execute" })
    }

    @Test fun sessionAutoNeverBecomesADefaultAndRequiresReadback() = runBlocking {
        var defaults = ""
        val carrier = PresetTestCarrier { endpoint, args ->
            Json.parseToJsonElement(when (endpoint) {
                "settings/describe" -> """{"namespaces":[{"ns":"permission","revision":7,"value":{"defaultPreset":"read-only"}}]}"""
                "permissionPresets/catalog" -> """{"options":[{"value":"read-only"},{"value":"auto"}]$defaults}"""
                "session/projections" -> """{"values":{"permissions":{"currentValue":"read-only"}}}"""
                "commands/execute" -> {
                    assertEquals("s", args["agentId"]?.jsonPrimitive?.content)
                    assertEquals("/permission auto", args["line"]?.jsonPrimitive?.content)
                    """{"result":{"kind":"success"}}"""
                }
                else -> error(endpoint)
            })
        }
        val api = PermissionSettingsApi(PresetHost(carrier) { true }, "s", null)
        val page = api.read()
        assertEquals(listOf("read-only"), page.defaults.map { it.id })
        val auto = page.options.last()
        assertTrue(auto.requiresHold)
        val result = runCatching { api.apply(page, PermissionAction.Session(auto)) }
        assertEquals(PresetIssue.Unconfirmed, result.exceptionOrNull()?.presetIssue())
        assertEquals(1, carrier.calls.count { it == "commands/execute" })
        defaults = ""","defaultOptions":[]"""
        assertTrue(api.read().defaults.isEmpty())
        val other = PermissionSettingsApi(api.host, "other", null)
        assertEquals(PresetIssue.Changed, runCatching {
            other.apply(page, PermissionAction.Default(auto))
        }.exceptionOrNull()?.presetIssue())
        assertFalse("settings/mutate" in carrier.calls)
    }

    @Test fun resetIsRevisionGuardedAndCannotWriteToAChangedHost() = runBlocking {
        var value = "auto"
        var revision = 7
        var live = true
        val carrier = PresetTestCarrier { endpoint, args ->
            when (endpoint) {
                "settings/describe" -> Json.parseToJsonElement(
                    """{"namespaces":[{"ns":"permission","revision":$revision,"value":{"defaultPreset":"$value"}}]}""")
                "permissionPresets/catalog" -> {
                    if (value == "auto") throw DshRemoteException("internal", "permission: unknown default preset")
                    Json.parseToJsonElement("""{"options":[{"value":"read-only"}]}""")
                }
                "settings/mutate" -> {
                    assertEquals(Json.parseToJsonElement(
                        """{"ns":"permission","expectedRevision":8,"ops":[{"op":"unset","path":["defaultPreset"]}]}"""), args)
                    value = "read-only"
                    null
                }
                else -> error(endpoint)
            }
        }
        val api = PermissionSettingsApi(PresetHost(carrier) { live }, null, null)
        val previous = api.read()
        revision++
        assertEquals(PresetIssue.Conflict, runCatching {
            api.apply(previous, PermissionAction.Reset)
        }.exceptionOrNull()?.presetIssue())
        val page = api.read()
        assertEquals("read-only", api.apply(page, PermissionAction.Reset).defaultId)
        live = false
        assertEquals(PresetIssue.Changed, runCatching {
            api.apply(page, PermissionAction.Reset)
        }.exceptionOrNull()?.presetIssue())
        assertEquals(1, carrier.calls.count { it == "settings/mutate" })
    }

    @Test fun readRetriesStartupUnavailableWhileApplyDoesNotRetryMutations(): Unit = runBlocking {
        var catalogReads = 0
        var mutateCalls = 0
        var commandCalls = 0
        var failCatalog = true
        var failMutate = false
        var failCommand = false
        val carrier = PresetTestCarrier { endpoint, _ ->
            when (endpoint) {
                "settings/describe" -> Json.parseToJsonElement(
                    """{"namespaces":[{"ns":"permission","revision":3,"value":{"defaultPreset":"read-only"}}]}""",
                )
                "permissionPresets/catalog" -> {
                    catalogReads++
                    if (failCatalog && catalogReads == 1) {
                        throw DshRemoteException("gateway/invocation-unavailable", "starting")
                    }
                    Json.parseToJsonElement("""{"options":[{"value":"read-only"},{"value":"workspace-write"}]}""")
                }
                "session/projections" -> Json.parseToJsonElement(
                    """{"values":{"permissions":{"currentValue":"read-only"}}}""",
                )
                "settings/mutate" -> {
                    mutateCalls++
                    if (failMutate) throw DshRemoteException("gateway/invocation-unavailable", "starting")
                    null
                }
                "commands/execute" -> {
                    commandCalls++
                    if (failCommand) throw DshRemoteException("gateway/invocation-unavailable", "starting")
                    Json.parseToJsonElement("""{"result":{"kind":"success"}}""")
                }
                else -> error(endpoint)
            }
        }
        val api = PermissionSettingsApi(PresetHost(carrier) { true }, "s", null)
        val loaded = withContext(HostReadDelay { }) { api.read() }
        assertEquals(2, catalogReads)
        assertEquals(listOf("read-only", "workspace-write"), loaded.options.map { it.id })
        failCatalog = false

        failCommand = true
        val sessionErr = runCatching {
            withContext(HostReadDelay { }) {
                api.apply(loaded, PermissionAction.Session(loaded.options.last()))
            }
        }.exceptionOrNull()
        assertEquals(PresetIssue.Unavailable, sessionErr?.presetIssue())
        assertEquals(1, commandCalls)

        failCommand = false
        failMutate = true
        val defaultErr = runCatching {
            withContext(HostReadDelay { }) {
                api.apply(loaded, PermissionAction.Default(loaded.options.last()))
            }
        }.exceptionOrNull()
        assertEquals(PresetIssue.Unavailable, defaultErr?.presetIssue())
        assertEquals(1, mutateCalls)
    }

    @Test fun targetedRepairKeepsSiblingSettingsAndIgnoresUnsupportedInput() {
        val clean = "- id: permission\r\n  config:\r\n    keep: true\r\n- id: other\r\n  config:\r\n    defaultPreset: auto\r\n"
        assertEquals(clean, withoutAutoDefaultPreset(clean.replace("    keep:", "    defaultPreset: auto\r\n    keep:")))
        assertNull(withoutAutoDefaultPreset(clean))
        assertEquals("- id: permission\n", withoutAutoDefaultPreset("- id: permission\n  config:\n    defaultPreset: auto"))
        assertNull(withoutAutoDefaultPreset("- id: permission\n  config: { defaultPreset: auto }"))
    }
}
