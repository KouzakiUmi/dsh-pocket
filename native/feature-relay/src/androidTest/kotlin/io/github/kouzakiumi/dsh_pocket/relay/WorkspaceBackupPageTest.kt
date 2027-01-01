package io.github.kouzakiumi.dsh_pocket.relay

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WorkspaceBackupPageTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.forTag("en")
    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "backup-test-" + UUID.randomUUID())
    private val secrets = object : SecretStore {
        val values = mutableMapOf<String, String>()
        override suspend fun contains(key: String) = key in values
        override suspend fun read(key: String) = values[key]
        override suspend fun readAll() = values.toMap()
        override suspend fun write(key: String, value: String) { values[key] = value }
        override suspend fun delete(key: String) = error("Unexpected key deletion")
        override suspend fun deleteAll() = error("Unexpected reset")
    }
    private val peer = BackupPeer("https://server", "host", "paired", "fingerprint", "device")
    private val data = "abc".encodeToByteArray()
    private val row = SessionBackup(peer, "old", "s", "title", 1, data.size.toLong(), sha256(data))
    private var current by mutableStateOf(true)
    private var updated = 0
    private val calls = CopyOnWriteArrayList<String>()
    private val finish = CompletableDeferred<Unit>()
    private fun node(tag: String) = compose.onNodeWithTag("backup-$tag")

    @After fun cleanup() {
        finish.complete(Unit)
        dir.listFiles()?.forEach { it.delete() }
        dir.delete()
    }

    private fun show(relay: Boolean) {
        val disk = runBlocking { WorkspaceBackupStore.open(dir, secrets).also { it.add(row, data) } }
        val rpc = object : TunnelRpc {
            override val mode = "relay"
            override val lost = MutableStateFlow(false)
            override var onEvent: ((String, JsonObject, Int) -> Unit)? = null
            override suspend fun request(method: String, params: JsonObject, timeout: Duration): RpcReply {
                calls += method
                val value = when (method) {
                    "session.transfer.import.open" -> """{"handle":"h","chunkBytes":8,"maxBytes":10}"""
                    "session.transfer.import.chunk" -> """{"receivedBytes":3}"""
                    "session.transfer.import.commit" -> {
                        assertTrue(disk.restores.single().pending)
                        finish.await()
                        """{"sessionId":"copy","workspaceAttached":false}"""
                    }
                    else -> error("Unexpected RPC $method")
                }
                return RpcReply(Json.parseToJsonElement(value))
            }
            override fun close() { lost.value = true }
        }
        val link = if (!relay) null else WorkspaceBackupTransfer(rpc,
            setOf("session.transfer.import.v1", "session.transfer.export.v1"), peer) { current }
        val work = Workspace("w", "/work", "Work", listOf("usable", "nested", "blank"))
        val first = SessionSummary("usable", Instant.EPOCH, false, false, false)
        val list = BackupDirectory(listOf(work), listOf(first, first.copy(sessionId = "nested", parentSessionId = "x"),
            first.copy(sessionId = "blank", blank = true), first.copy(sessionId = "other")))
        compose.setContent {
            DshTheme(darkTheme = false) {
                val scope = rememberCoroutineScope()
                val page = remember {
                    WorkspaceBackupActions(scope, s, link, { current }, { updated++ }, { disk }, { list })
                }
                WorkspaceBackupContent(page, s) { error("Unexpected back during operation") }
            }
        }
    }

    @Test fun offlineCatalogAllowsLocalDeleteOnlyAfterConfirmation() {
        show(false)
        node("connect").assertExists()
        node("save").assertDoesNotExist()
        node("item-0").performScrollTo().performClick()
        node("restore").assertIsNotEnabled()
        node("delete").performClick()
        compose.onNodeWithText(s.commonCancel).performClick()
        node("item-0").performScrollTo().performClick()
        node("delete").performClick()
        node("confirm").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("backup-empty").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(calls.isEmpty())
    }

    @Test fun retiredConfirmationCannotRestoreOnAnotherLogin() {
        show(true)
        node("item-0").performScrollTo().performClick()
        node("restore").performClick()
        val click = checkNotNull(node("confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { current = false; click() }
        compose.runOnIdle { assertTrue(calls.isEmpty()); assertEquals(0, updated) }
    }

    @Test fun onlyEligibleSessionsAndCommitDisablesCancellationAndDoesNotReplayDetachedReceipt() {
        show(true)
        node("session").performClick()
        node("session-0").assertExists()
        node("session-1").assertDoesNotExist()
        node("session-all").performClick()
        node("item-0").performScrollTo().performClick()
        node("restore").performClick()
        val click = checkNotNull(node("confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { click(); click() }
        compose.waitUntil(5_000) { calls.any { it.endsWith(".commit") } }
        node("cancel").performScrollTo().assertIsNotEnabled()
        finish.complete(Unit)
        compose.waitUntil(5_000) { updated == 1 }
        node("message").performScrollTo().assertTextEquals(s.backupRestoredDetached("copy"))
        assertEquals(1, calls.count { it.endsWith(".commit") })
        assertFalse(calls.any { it.endsWith(".abort") })
    }

    @Test fun topBackButtonIsDisabledWhileRestoreIsBusyAndReenabledAfterFinish() {
        show(true)
        val back = compose.onNodeWithContentDescription(s.commonBack)
        back.assertIsEnabled()
        node("item-0").performScrollTo().performClick()
        node("restore").performClick()
        node("confirm").performClick()
        compose.waitUntil(5_000) { calls.any { it.endsWith(".commit") } }
        back.assertIsNotEnabled()
        finish.complete(Unit)
        compose.waitUntil(5_000) { updated == 1 }
        back.assertIsEnabled()
    }
}
