package io.github.kouzakiumi.dsh_pocket.smoke

import androidx.compose.ui.test.*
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

    @Test fun loginAndSelectOneMainSessionThenSubmitExactlyOnce() {
        val app = compose.activity.application
        check(app.packageName == "io.github.kouzakiumi.dsh_pocket.smoke")
        val prefs = app.getSharedPreferences("FlutterSharedPreferences", 0)
        check(prefs.edit().remove("flutter.onboarding_welcome_seen")
            .remove("flutter.onboarding_official_channels_seen")
            .remove("flutter.onboarding_setup_step")
            .remove("flutter.onboarding_local_declined").commit())
        val prompts = LinkedBlockingQueue<JSONObject>()
        val follows = AtomicInteger()
        val events = AtomicInteger()
        val eventStreams = LinkedBlockingQueue<Pair<WebSocket, String>>()
        val controlStreams = LinkedBlockingQueue<String>()
        val replies = LinkedBlockingQueue<JSONObject>()
        val claims = LinkedBlockingQueue<JSONObject>()
        val cancels = LinkedBlockingQueue<String>()
        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = JSONObject(text)
                if (frame.optString("type") == "cancel") cancels.add(frame.getString("streamId"))
                if (frame.optString("type") != "open") return
                val value = when (frame.getString("endpoint")) {
                    "\$events" -> {
                        events.incrementAndGet()
                        eventStreams.add(webSocket to frame.getString("streamId"))
                        JSONObject().put("type", "ready").put("clientId", "device-test")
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
            node("disconnect").performClick()
            node("engine-token").assert(hasText("fixture").not())
            assertEquals(1, follows.get())
            assertEquals(1, events.get())
            assertTrue(prompts.isEmpty())
        }
    }
}
