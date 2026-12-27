package io.github.kouzakiumi.dsh_pocket.chat

import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.time.Instant
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AutoResumeBannerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val s = L10n.of(L10nLocale.Zh)
    private val host = Host()
    private val opened = mutableListOf<String>()
    private val waiting = """{"sessionId":"a","status":"awaiting-decision","title":"One"},
        {"sessionId":"b","status":"awaiting-decision","title":"Two"}"""
    private val old = """{"runId":"earlier","startedAt":1000,"items":[
        {"sessionId":"c","status":"resumed","title":"Earlier chat","errorCode":"SESSION_AUTO_RESUME_UNFLUSHED"}]}"""

    private class Host : DshCarrier, DshMuxLink {
        override val kind = "fixture"
        var watch: String? = null
        val decisions = mutableListOf<JsonObject>()
        val cancelled = mutableListOf<String>()
        private lateinit var frame: DshMuxFrameHandler
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            assertEquals("sessionAutoResume/decide", endpoint)
            decisions += args
            return DshRpcResult.Ok(null)
        }
        override suspend fun openLink(options: DshMuxOptions) = this
        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { frame = onFrame }
        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            when (endpoint) {
                "workspace/follow" -> item(streamId, """{"type":"baseline","value":{"items":[]}}""")
                "sessionAutoResume/watch" -> watch = streamId
                else -> error(endpoint)
            }
        }
        private fun item(id: String, value: String) = frame(buildJsonObject {
            put("type", "item")
            put("streamId", id)
            put("value", Json.parseToJsonElement(value))
        })
        fun report(items: String, earlier: String, limit: Int) = item(checkNotNull(watch),
            """{"previousRun":"unsettled","selectionLimit":$limit,"items":[$items],"earlierRuns":[$earlier]}""")
        override fun cancel(streamId: String) { cancelled += streamId }
        override fun sendItem(streamId: String, value: JsonElement?) = error("no uplink")
        override fun endUplink(streamId: String) = error("no uplink")
        override suspend fun close(code: Int, reason: String) = Unit
    }

    private fun show() {
        val actions = object : ChatDrawerActions {
            override var autoResume by mutableStateOf<SessionAutoResume?>(null)
            override val strings = s
            override val folders = ChatFolderStore()
            override fun current() = true
            override fun group(id: String) = id
            override fun closeSelected(ids: Set<String>) = Unit
            override fun newChat(folderId: String) = Unit
            override fun refresh() = Unit
            override suspend fun firstEvent(id: String): Instant? = null
            override suspend fun pin(id: String, pinned: Boolean) = error("no pin")
            override suspend fun archive(id: String) = error("no archive")
            override suspend fun deletionSupported() = false
            override suspend fun delete(id: String) = error("no delete")
        }
        compose.setContent {
            LaunchedEffect(actions) { workspaceFeed(host).collect { actions.autoResume = it.autoResume } }
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(400.dp, 800.dp))) {
                DshTheme(darkTheme = false) {
                    ChatHomeShell(
                        sessions = emptyList(), labels = ChatHomeLabels.from(s), onOpenSession = { opened += it },
                        onNewSession = {}, onOpenSettings = {}, drawerActions = actions,
                    ) { open -> Button(open) { Text("menu") } }
                }
            }
        }
        compose.runOnIdle { assertNull(host.watch) }
        compose.onNodeWithText("menu").performClick()
        compose.runOnIdle { assertNotNull(host.watch) }
    }

    private fun report(items: String = "", earlier: String = "", limit: Int = 1) =
        compose.runOnIdle { host.report(items, earlier, limit) }

    private fun assertDecision(json: String) = compose.runOnIdle {
        assertEquals(listOf(Json.parseToJsonElement(json)), host.decisions)
    }

    @Test fun hiddenUntilNeededAndOneTapDoesNotAbandonOverflow() {
        show()
        report()
        compose.onNodeWithTag("home-auto-resume").assertDoesNotExist()
        report(waiting)
        compose.onNodeWithText(s.autoResumeWaiting(2L)).assertIsDisplayed()
        compose.onNodeWithText(s.autoResumeAll).performClick()
        assertDecision("""{"decision":{"resume":["a"],"dismiss":[]}}""")
        compose.onNodeWithText(s.autoResumeAll).assertIsNotEnabled()
        report("""{"sessionId":"a","status":"queued"}""")
        compose.onNodeWithText(s.autoResumeMoving(1L)).assertIsDisplayed()
        compose.onNodeWithText(s.autoResumeClear).assertDoesNotExist()
        compose.onNodeWithText(s.autoResumeDetails).performClick()
        compose.onNodeWithText(s.autoResumeQueued).assertIsDisplayed()
        compose.onNodeWithText(s.autoResumeClear).assertIsNotEnabled()
    }

    @Test fun detailsStartAtLimitRetainOnlyValidChoicesAndDismissTheOthers() {
        show()
        report(waiting)
        compose.onNodeWithText(s.autoResumeDetails).performClick()
        compose.onNodeWithText("One").assertIsOn().performClick()
        compose.onNodeWithText(s.autoResumeChosen(0L)).assertIsNotEnabled()
        compose.onNodeWithText("Two").assertIsOff().performClick()
        compose.onNodeWithText("One").assertIsNotEnabled()
        report("""$waiting,{"sessionId":"d","title":"Three","status":"awaiting-decision"}""", limit = 2)
        compose.onNodeWithText("One").assertIsOff()
        compose.onNodeWithText("Three").assertIsOff()
        compose.onNodeWithText("Two").assertIsOn()
        compose.onNodeWithText(s.autoResumeChosen(1L)).performClick()
        assertDecision("""{"decision":{"resume":["b"],"dismiss":["a","d"]}}""")
        report()
        compose.onNodeWithText(s.autoResumeNothing).assertIsDisplayed()
    }

    @Test fun earlierOnlyReportOpensRecoveredSessionAndCancelsTheWatchWithTheDrawer() {
        show()
        report(earlier = old)
        compose.onNodeWithText(s.autoResumeSettledBody(1L, 0L)).assertIsDisplayed()
        compose.onNodeWithText(s.autoResumeDetails).performClick()
        compose.onNodeWithText(s.autoResumeGroupEarlier).assertIsDisplayed()
        compose.onNodeWithText(s.autoResumeUnflushed).assertIsDisplayed()
        compose.onNodeWithText("Earlier chat").performClick()
        compose.runOnIdle {
            assertEquals(listOf("c"), opened)
            assertEquals(listOf(host.watch), host.cancelled)
            assertTrue(host.decisions.isEmpty())
        }
    }

    @Test fun clearingAcknowledgesEarlierRunsAndDismissesOnlySettledCurrentRows() {
        show()
        report("""{"sessionId":"a","status":"failed","error":"offline"}""", old)
        compose.onNodeWithText(s.autoResumeSettledBody(1L, 1L)).assertIsDisplayed()
        compose.onNodeWithText(s.autoResumeClear).performClick()
        assertDecision("""{"decision":{"resume":[],"dismiss":["a"],"acknowledge":["earlier"]}}""")
    }
}
