package io.github.kouzakiumi.dsh_pocket.smoke

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NativeChatDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<NativeMainActivity>()

    private fun node(tag: String): SemanticsNodeInteraction {
        compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNodeWithTag(tag)
    }

    private val prompts = LinkedBlockingQueue<JSONObject>()
    private val follows = AtomicInteger()
    private val events = AtomicInteger()
    private val eventStreams = LinkedBlockingQueue<Pair<WebSocket, String>>()
    private val controlStreams = LinkedBlockingQueue<String>()
    private val replies = LinkedBlockingQueue<JSONObject>()
    private val claims = LinkedBlockingQueue<JSONObject>()
    private val cancels = LinkedBlockingQueue<String>()
    private val decisions = LinkedBlockingQueue<JSONObject>()
    private val decisionCount = AtomicInteger()

    private fun withMainChat(
        expectedConnections: Int,
        refuseFirstDecision: Boolean = false,
        exercise: () -> Unit,
    ) {
        val app = compose.activity.application
        check(app.packageName == "io.github.kouzakiumi.dsh_pocket.smoke")
        val prefs = app.getSharedPreferences("FlutterSharedPreferences", 0)
        check(prefs.edit().remove("flutter.onboarding_welcome_seen")
            .remove("flutter.onboarding_official_channels_seen")
            .remove("flutter.onboarding_setup_step")
            .remove("flutter.onboarding_local_declined").commit())
        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = JSONObject(text)
                if (frame.optString("type") == "cancel") cancels.add(frame.getString("streamId"))
                if (frame.optString("type") != "open") return
                val value = when (frame.getString("endpoint")) {
                    "\$events" -> {
                        val connection = events.incrementAndGet()
                        eventStreams.add(webSocket to frame.getString("streamId"))
                        JSONObject().put("type", "ready").put("clientId", "device-test-$connection")
                    }
                    "session/control" -> {
                        controlStreams.add(frame.getString("streamId"))
                        return
                    }
                    "userQuestions/attachWait" -> {
                        claims.add(frame)
                        JSONObject().put("remainingMs", 60_000)
                    }
                    "workspace/follow" -> JSONObject().put("type", "baseline")
                        .put("value", JSONObject().put("items", JSONArray()))
                    "session/follow" -> {
                        follows.incrementAndGet()
                        JSONObject().put("type", "snapshot").put("cursor", 0).put("records", JSONArray())
                            .put("header", JSONObject().put("id", "main"))
                    }
                    else -> return
                }
                webSocket.send(JSONObject().put("type", "item").put("streamId", frame.getString("streamId"))
                    .put("value", value).toString())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }
        }
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/?token=fixture") return MockResponse().setResponseCode(303)
                        .addHeader("Set-Cookie", "dsh-auth-smoke=isolated; Path=/; HttpOnly")
                    if (request.getHeader("Cookie") != "dsh-auth-smoke=isolated") return MockResponse().setResponseCode(401)
                    if (request.path == "/api/remote.mux") return MockResponse().withWebSocketUpgrade(listener)
                    val rpc = JSONObject(request.body.readUtf8())
                    val value = when (request.path) {
                        "/api/session/list" -> JSONObject().put("items", JSONArray()
                            .put(JSONObject().put("sessionId", "main"))
                            .put(JSONObject().put("sessionId", "child").put("origin", "subagent")))
                        "/api/\$events/result" -> {
                            val args = rpc.getJSONObject("payload").getJSONObject("args")
                            val first = decisionCount.incrementAndGet() == 1
                            decisions.add(args)
                            if (refuseFirstDecision && first) {
                                val refusal = JSONObject().put("ok", false)
                                    .put("error", JSONObject().put("code", "refused"))
                                return MockResponse().setBody(JSONObject().put("type", "server-response")
                                    .put("rpcId", rpc.getString("rpcId")).put("result", refusal).toString())
                            }
                            true
                        }
                        "/api/userQuestions/answer" -> {
                            replies.add(rpc.getJSONObject("payload").getJSONObject("args"))
                            false
                        }
                        "/api/session/prompt" -> {
                            prompts.add(rpc.getJSONObject("payload").getJSONObject("args").getJSONObject("request"))
                            JSONObject()
                        }
                        else -> return MockResponse().setResponseCode(404)
                    }
                    return MockResponse().setBody(JSONObject().put("type", "server-response")
                        .put("rpcId", rpc.getString("rpcId")).put("result", JSONObject()
                            .put("ok", true).put("value", value)).toString())
                }
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            node("open-chats").performClick()
            node("notice-Welcome").performScrollTo().performClick()
            node("notice-Channels").assertExists()
            assertTrue(prefs.getBoolean("flutter.onboarding_welcome_seen", false))
            assertFalse(prefs.getBoolean("flutter.onboarding_official_channels_seen", false))
            compose.activityRule.scenario.recreate()
            node("notice-Channels").performScrollTo().performClick()
            node("engine-port").performTextInput(server.port.toString())
            assertTrue(prefs.getBoolean("flutter.onboarding_official_channels_seen", false))
            node("engine-token").performTextInput("fixture")
            node("engine-login").performScrollTo().performClick()
            node("open-session-list").performClick()
            node("home-session-main").assertExists()
            compose.onNodeWithTag("home-session-child").assertDoesNotExist()
            node("home-session-main").performClick()
            node("chat-auto-approve").assertIsOff()
            exercise()
            node("disconnect").performClick()
            node("engine-token").assert(hasText("fixture").not())
            assertEquals(expectedConnections, follows.get())
            assertEquals(expectedConnections, events.get())
            assertTrue(prompts.isEmpty())
            assertTrue(decisions.isEmpty())
            assertTrue(claims.isEmpty())
            assertTrue(replies.isEmpty())
        }
    }

    private fun enableAutoApprove() {
        node("chat-auto-approve").performClick()
        node("dsh_hold_confirm_button").performSemanticsAction(SemanticsActions.OnLongClick)
        node("chat-auto-approve").assertIsOn()
    }

    private fun sendApproval(stream: Pair<WebSocket, String>, id: String, command: String = "echo $id") {
        val event = JSONObject().put("type", "waterfall").put("agentId", "main")
            .put("eventId", id).put("event", "approval/request")
            .put("request", JSONObject().put("toolName", "bash").put("command", command))
        assertTrue(stream.first.send(JSONObject().put("type", "item").put("streamId", stream.second)
            .put("value", event).toString()))
    }

    private fun assertDecision(connection: Int, event: String, value: String) {
        val args = checkNotNull(decisions.poll(10, TimeUnit.SECONDS))
        assertEquals("device-test-$connection", args.getString("clientId"))
        assertEquals(event, args.getString("eventId"))
        assertEquals("result", args.getJSONObject("outcome").getString("kind"))
        assertEquals(value, args.getJSONObject("outcome").getString("value"))
    }

    @Test fun loginAndSelectOneMainSessionThenSubmitExactlyOnce() = withMainChat(1) {
        node("composer-field").performTextInput("hello fixture")
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag("composer-primary") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        node("composer-primary").performClick()
        val sent = checkNotNull(prompts.poll(10, TimeUnit.SECONDS))
        assertEquals("main", sent.getString("sessionId"))
        assertTrue(sent.getString("requestId").isNotBlank())
        assertEquals("hello fixture", sent.getJSONArray("content").getJSONObject(0).getString("text"))
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("composer-field") and hasText("hello fixture")).fetchSemanticsNodes().isEmpty()
        }

        // Drive the real shell through the existing session socket, including card disposal.
        val (socket, streamId) = checkNotNull(eventStreams.poll(10, TimeUnit.SECONDS))
        fun event(value: JSONObject, target: String = streamId) {
            assertTrue(socket.send(JSONObject().put("type", "item").put("streamId", target)
                .put("value", value).toString()))
        }
        event(JSONObject().put("type", "waterfall").put("eventId", "timed")
            .put("agentId", "main").put("event", "user-questions/request")
            .put("request", JSONObject()
                .put("questions", JSONArray().put(JSONObject().put("id", "q").put("question", "Which file?")))
                .put("wait", JSONObject().put("timed", true).put("callId", "tool"))))
        node("chat_request_question_countdown").assertExists()
        compose.onNodeWithTag("chat_request_question_pause").assertDoesNotExist()
        val claim = checkNotNull(claims.poll(10, TimeUnit.SECONDS))
        val args = claim.getJSONObject("payload").getJSONObject("args")
        assertEquals("main", args.getString("agentId"))
        assertEquals("tool", args.getString("callId"))
        // Host continuation replaces the live card. A declined late reply must be visible
        // and leave the selected option available for a deliberate retry.
        val control = checkNotNull(controlStreams.poll(10, TimeUnit.SECONDS))
        val question = JSONObject().put("id", "q").put("question", "Which file?")
            .put("options", JSONArray().put(JSONObject().put("label", "README")))
        val continued = JSONObject().put("callId", "tool").put("state", "continued")
            .put("questions", JSONArray().put(question))
        val view = JSONObject().put("active", JSONArray().put(continued)).put("settled", JSONArray())
        val block = JSONObject().put("asOfSeq", 1).put("values", JSONObject().put("userQuestions", view))
        event(JSONObject().put("type", "baseline").put("value", JSONObject()
            .put("projections", JSONObject().put("main", block))), control)
        compose.waitUntil(10_000) {
            cancels.contains(claim.getString("streamId")) &&
                compose.onAllNodes(hasTestTag("chat_request_question_card")).fetchSemanticsNodes().isEmpty()
        }
        event(JSONObject().put("type", "cancel").put("eventId", "timed"))
        node("chat_question_0_option_0").performScrollTo().performClick()
        compose.onNodeWithTag("chat-status-banner").assertDoesNotExist()
        node("chat_continued_question_submit").performScrollTo().assertIsEnabled().performClick()
        val reply = checkNotNull(replies.poll(10, TimeUnit.SECONDS))
        assertEquals("tool", reply.getString("callId"))
        assertEquals("README", reply.getJSONObject("answer").getJSONArray("answers")
            .getJSONObject(0).getJSONArray("selected").getString(0))
        node("chat-status-banner").assertExists()
        node("chat_question_0_option_0").assertIsSelected()
        node("chat_continued_question_submit").assertIsEnabled()
        assertTrue(replies.isEmpty())
        assertTrue(claims.isEmpty())
    }

    @Test fun refusedAutoApprovalStaysManualWhenTheHostRedeliversAfterResume() = withMainChat(
        expectedConnections = 2,
        refuseFirstDecision = true,
    ) {
        val original = checkNotNull(eventStreams.poll(10, TimeUnit.SECONDS))
        enableAutoApprove()
        sendApproval(original, "refused", "echo refused")
        assertDecision(1, "refused", "allowed-once")
        node("chat-status-banner").assertExists()
        node("chat_request_reject").performScrollTo().performClick()
        assertDecision(1, "refused", "rejected")
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("chat_request_approval_card")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("chat-status-banner").assertDoesNotExist()

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        val resumed = checkNotNull(eventStreams.poll(10, TimeUnit.SECONDS))
        node("chat-auto-approve").assertIsOn()
        sendApproval(resumed, "refused", "echo refused")
        sendApproval(resumed, "fresh", "echo fresh")
        assertDecision(2, "fresh", "allowed-once")
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("chat_request_approval_card")).fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithText("echo refused", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("echo fresh", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("chat-status-banner").assertDoesNotExist()
        node("chat_request_reject").performScrollTo().performClick()
        assertDecision(2, "refused", "rejected")
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("chat_request_approval_card")).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(4, decisionCount.get())
        assertTrue(decisions.isEmpty())
    }

    @Test fun timedQuestionStaysManualWithAutoApproveOnAndDisablingAutoApproveRequiresManualApproval() =
        withMainChat(expectedConnections = 1, refuseFirstDecision = false) {
            val stream = checkNotNull(eventStreams.poll(10, TimeUnit.SECONDS))
            enableAutoApprove()

            val timedQuestion = JSONObject().put("type", "waterfall")
                .put("eventId", "timed-under-grant")
                .put("agentId", "main")
                .put("event", "user-questions/request")
                .put("request", JSONObject()
                    .put("questions", JSONArray().put(JSONObject()
                        .put("id", "q1")
                        .put("question", "Pick one?")
                        .put("options", JSONArray()
                            .put(JSONObject().put("label", "Alpha"))
                            .put(JSONObject().put("label", "Beta")))))
                    .put("wait", JSONObject().put("timed", true).put("callId", "wait-under-grant")))
            assertTrue(stream.first.send(JSONObject().put("type", "item")
                .put("streamId", stream.second).put("value", timedQuestion).toString()))

            node("chat_request_question_countdown").assertExists()
            compose.onNodeWithTag("chat_request_question_pause").assertDoesNotExist()
            val claim = checkNotNull(claims.poll(10, TimeUnit.SECONDS))
            val claimArgs = claim.getJSONObject("payload").getJSONObject("args")
            assertEquals("main", claimArgs.getString("agentId"))
            assertEquals("wait-under-grant", claimArgs.getString("callId"))
            assertEquals(0, decisionCount.get())
            assertTrue(decisions.isEmpty())

            node("chat_question_0_option_0").performScrollTo().performClick()
            node("chat_request_question_submit").performScrollTo().assertIsEnabled().performClick()
            val answerArgs = checkNotNull(decisions.poll(10, TimeUnit.SECONDS))
            assertEquals("device-test-1", answerArgs.getString("clientId"))
            assertEquals("timed-under-grant", answerArgs.getString("eventId"))
            val answerOutcome = answerArgs.getJSONObject("outcome")
            assertEquals("result", answerOutcome.getString("kind"))
            val firstAnswer = answerOutcome.getJSONObject("value").getJSONArray("answers").getJSONObject(0)
            assertEquals("q1", firstAnswer.getString("id"))
            assertEquals("Alpha", firstAnswer.getJSONArray("selected").getString(0))
            compose.waitUntil(10_000) {
                cancels.contains(claim.getString("streamId")) &&
                    compose.onAllNodes(hasTestTag("chat_request_question_card")).fetchSemanticsNodes().isEmpty()
            }

            node("chat-auto-approve").performClick()
            node("chat-auto-approve").assertIsOff()
            sendApproval(stream, "manual-after-off", "echo manual")
            node("chat_request_approval_card").assertExists()
            compose.onNodeWithText("echo manual", substring = true).performScrollTo().assertIsDisplayed()
            compose.waitForIdle()
            assertEquals(1, decisionCount.get())
            assertTrue(decisions.isEmpty())
            node("chat_request_reject").performScrollTo().performClick()
            assertDecision(1, "manual-after-off", "rejected")
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("chat_request_approval_card")).fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("chat-status-banner").assertDoesNotExist()
            assertEquals(2, decisionCount.get())
            assertTrue(decisions.isEmpty())
            assertTrue(claims.isEmpty())
        }
}
