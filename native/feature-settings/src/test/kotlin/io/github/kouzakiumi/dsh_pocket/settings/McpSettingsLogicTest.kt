package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpSettingsLogicTest {

    private class FakeGateway(
        var caps: McpHostCapabilities = McpHostCapabilities(
            canListCustom = true,
            canSave = true,
            canRemove = true,
            canToggle = true,
            canRestartManaged = true,
        ),
        var onList: suspend () -> CustomMcpServerList? = { CustomMcpServerList(available = true, revision = "rev-1") },
        var onSave: suspend (McpServerDraft, String, String?) -> Unit = { _, _, _ -> },
        var onRemove: suspend (String, String) -> Unit = { _, _ -> },
        var onToggle: suspend (String, Boolean, String) -> Unit = { _, _, _ -> },
    ) : McpSettingsGateway {
        val saves = mutableListOf<Triple<McpServerDraft, String, String?>>()
        val removes = mutableListOf<Pair<String, String>>()
        val toggles = mutableListOf<Triple<String, Boolean, String>>()

        override fun capabilities(): McpHostCapabilities = caps
        override suspend fun listCustomServers() = onList()
        override suspend fun saveServer(draft: McpServerDraft, revision: String, id: String?) {
            saves.add(Triple(draft, revision, id))
            onSave(draft, revision, id)
        }
        override suspend fun removeServer(id: String, revision: String) {
            removes.add(id to revision)
            onRemove(id, revision)
        }
        override suspend fun setServerEnabled(id: String, enabled: Boolean, revision: String) {
            toggles.add(Triple(id, enabled, revision))
            onToggle(id, enabled, revision)
        }
    }

    @Test
    fun draftFromEntryPreservesCredentialRefsAndRedactsToString() {
        val raw = Json.parseToJsonElement(
            """
            {
              "transport": "streamable-http",
              "url": "https://example.com/mcp",
              "headers": {
                "Authorization": "Bearer ${'$'}{credential:MCP_TOKEN}",
                "X-Api-Key": "${'$'}{credential:MCP_KEY}",
                "X-Plain": "hello"
              },
              "env": {
                "API_SECRET": "${'$'}{credential:ENV_SECRET}"
              }
            }
            """.trimIndent(),
        ).jsonObject
        val draft = McpServerDraft.fromEntry("my-server", raw)
        assertEquals(McpAuthentication.Token, draft.auth)
        assertEquals("MCP_TOKEN", draft.tokenRef)
        assertEquals(2, draft.headers.size)
        assertTrue(draft.headers.first { it.key == "X-Api-Key" }.secret)
        assertEquals("MCP_KEY", draft.headers.first { it.key == "X-Api-Key" }.ref)
        assertEquals("hello", draft.headers.first { it.key == "X-Plain" }.value)
        assertTrue(draft.env.single().secret)
        assertEquals("ENV_SECRET", draft.env.single().ref)

        val sensitive = draft.copy(token = "SUPER-SECRET-TOKEN", headers = listOf(McpDraftRow("X-Api-Key", "SUPER-SECRET-KEY", secret = true)))
        assertFalse(sensitive.toString().contains("SUPER-SECRET-TOKEN"))
        assertFalse(sensitive.toString().contains("SUPER-SECRET-KEY"))
        assertFalse(sensitive.headers.single().toString().contains("SUPER-SECRET-KEY"))
        assertNotNull(sensitive.toJson())
    }

    @Test
    fun validationCatchesNamingUrlAuthHeaderReservedKeysAndSecrets() {
        val bad = McpServerDraft(
            name = "My_OAuth",
            transport = McpTransport.StreamableHttp,
            url = "ftp://bad",
            auth = McpAuthentication.OAuth,
            headers = listOf(
                McpDraftRow("Authorization", "Bearer raw"),
                McpDraftRow("__jsExpr", "1"),
                McpDraftRow("X-A", "1"),
                McpDraftRow("x_a", "2"),
                McpDraftRow("X-Sec", "", secret = true),
            ),
        )
        val problems = validateMcpDraft(bad, existingNames = setOf("other"))
        assertTrue(McpDraftProblem.NameOAuthInvalid in problems)
        assertTrue(McpDraftProblem.UrlInvalid in problems)
        assertTrue(McpDraftProblem.AuthorizationHeaderConflict in problems)
        assertTrue(McpDraftProblem.RowKeyReserved in problems)
        assertTrue(McpDraftProblem.RowKeyDuplicate in problems)
        assertTrue(McpDraftProblem.RowSecretMissing in problems)

        val dupName = McpServerDraft(name = "my_srv", transport = McpTransport.Stdio, command = "npx")
        assertTrue(McpDraftProblem.NameTaken in validateMcpDraft(dupName, existingNames = setOf("MY-SRV")))
        assertFalse(McpDraftProblem.NameTaken in validateMcpDraft(dupName, existingNames = setOf("MY-SRV"), editingName = "my_srv"))
    }

    @Test(timeout = 30_000)
    fun controllerTracksRevisionsProtectsInheritedAndNeverAutoRetriesConflicts(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val inherited = CustomMcpServer(id = "inh", name = "builtin", inherited = true, state = "on")
        val custom = CustomMcpServer(id = "c1", name = "custom", inherited = false, state = "off")
        var currentList = CustomMcpServerList(available = true, revision = "rev-1", servers = listOf(inherited, custom))
        var failConflict = false
        val gateway = FakeGateway(
            onList = { currentList },
            onToggle = { _, _, _ ->
                currentList = currentList.copy(revision = "rev-2")
            },
            onSave = { _, _, _ ->
                if (failConflict) throw DshRemoteException("connectors/conflict", "Changed elsewhere")
                currentList = currentList.copy(revision = "rev-3")
            },
            onRemove = { _, _ ->
                currentList = currentList.copy(revision = "rev-4", servers = listOf(inherited))
            },
        )
        val controller = McpSettingsController(gateway, scope)
        try {
            controller.load()
            yield()
            assertEquals("rev-1", controller.state.value.revision)

            // Inherited rows MUST never be removed.
            controller.removeServer(inherited)
            yield()
            assertTrue(gateway.removes.isEmpty())

            // Toggle advances revision via fresh readback.
            controller.toggleServer(custom, true)
            yield()
            assertEquals(listOf(Triple("c1", true, "rev-1")), gateway.toggles)
            assertEquals("rev-2", controller.state.value.revision)

            // Save conflict surfaces conflict flag with zero auto-retry.
            failConflict = true
            controller.startAdd()
            controller.updateDraft { McpServerDraft(name = "srv2", transport = McpTransport.Stdio, command = "echo") }
            controller.saveDraft()
            yield()
            assertEquals(1, gateway.saves.size)
            assertTrue(controller.state.value.conflict)

            // Retry after clearing conflict succeeds and reloads rev-3.
            failConflict = false
            controller.saveDraft()
            yield()
            assertEquals(2, gateway.saves.size)
            assertEquals("rev-3", controller.state.value.revision)
            assertEquals(McpPageMode.List, controller.state.value.page)
            assertTrue(controller.state.value.savedNotice)

            // Delete non-inherited server sends latest revision.
            controller.removeServer(custom)
            yield()
            assertEquals(listOf("c1" to "rev-3"), gateway.removes)
            assertEquals("rev-4", controller.state.value.revision)
        } finally {
            controller.cancel()
            supervisor.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun cancelDropsLateLoadAndUnavailableHostHandledCleanly(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val gate = CompletableDeferred<CustomMcpServerList?>()
        val gateway = FakeGateway(onList = { gate.await() })
        val controller = McpSettingsController(gateway, scope)
        try {
            controller.load()
            yield()
            controller.cancel()
            gate.complete(CustomMcpServerList(available = true, revision = "late", servers = listOf(CustomMcpServer("x", "x", false, "on"))))
            yield()
            assertTrue(controller.state.value.servers.isEmpty())
        } finally {
            supervisor.cancel()
        }

        val unavail = McpSettingsController(
            FakeGateway(caps = McpHostCapabilities()),
            CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job)),
        )
        unavail.load()
        yield()
        assertFalse(unavail.state.value.available)
        unavail.cancel()
    }
}
