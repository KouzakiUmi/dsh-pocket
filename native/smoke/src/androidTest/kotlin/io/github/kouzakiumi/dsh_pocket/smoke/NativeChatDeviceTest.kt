package io.github.kouzakiumi.dsh_pocket.smoke

import android.app.Notification
import android.app.NotificationManager
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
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

    // A blocking poll stops Compose frames, so effects that send what we wait for never run.
    // waitUntil keeps driving them until the queue has something.
    private fun <T> take(queue: LinkedBlockingQueue<T>): T {
        compose.waitUntil(10_000) { queue.isNotEmpty() }
        return checkNotNull(queue.poll())
    }

    private val prompts = LinkedBlockingQueue<JSONObject>()
    private val follows = AtomicInteger()
    private val events = AtomicInteger()
    private val eventStreams = LinkedBlockingQueue<Pair<WebSocket, String>>()
    private val followStreams = LinkedBlockingQueue<Pair<WebSocket, String>>()
    // The fixture snapshot ends at cursor 0, so the first live log record is seq 1.
    private val followSeq = AtomicInteger()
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
                        followStreams.add(webSocket to frame.getString("streamId"))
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
        val args = take(decisions)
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
        val sent = take(prompts)
        assertEquals("main", sent.getString("sessionId"))
        assertTrue(sent.getString("requestId").isNotBlank())
        assertEquals("hello fixture", sent.getJSONArray("content").getJSONObject(0).getString("text"))
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("composer-field") and hasText("hello fixture")).fetchSemanticsNodes().isEmpty()
        }

        // Drive the real shell through the existing session socket, including card disposal.
        val (socket, streamId) = take(eventStreams)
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
        val claim = take(claims)
        val args = claim.getJSONObject("payload").getJSONObject("args")
        assertEquals("main", args.getString("agentId"))
        assertEquals("tool", args.getString("callId"))
        // Host continuation replaces the live card. A declined late reply must be visible
        // and leave the selected option available for a deliberate retry.
        val control = take(controlStreams)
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
        val reply = take(replies)
        assertEquals("tool", reply.getString("callId"))
        assertEquals("README", reply.getJSONObject("answer").getJSONArray("answers")
            .getJSONObject(0).getJSONArray("selected").getString(0))
        node("chat-status-banner").assertExists()
        node("chat_question_0_option_0").assertIsSelected()
        node("chat_continued_question_submit").assertIsEnabled()
        assertTrue(replies.isEmpty())
        assertTrue(claims.isEmpty())
    }

    // Request notifications use the "shell.request." tag. The keep-alive service posts its own
    // untagged ongoing notification, which must never count as a request alert.
    private val notificationManager by lazy {
        checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(NotificationManager::class.java))
    }

    private fun requestNotifications(): List<StatusBarNotification> =
        notificationManager.activeNotifications.filter { it.tag?.startsWith("shell.request.") == true }

    // Compose idling cannot be used while the Activity is stopped, so poll on wall-clock time.
    private fun pollUntil(timeoutMs: Long = 10_000, message: String, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (!check()) {
            assertTrue(message, SystemClock.uptimeMillis() < end)
            Thread.sleep(50)
        }
    }

    private fun moveToBackground() = compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)

    private fun returnToForeground() = compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

    private fun assertGenericContent(note: StatusBarNotification, vararg secrets: String) {
        fun texts(n: Notification): List<String> = listOf(
            Notification.EXTRA_TITLE, Notification.EXTRA_TITLE_BIG, Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_SUMMARY_TEXT,
            Notification.EXTRA_INFO_TEXT,
        ).mapNotNull { n.extras.getCharSequence(it)?.toString() } +
            (n.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() } ?: emptyList()) +
            listOfNotNull(n.tickerText?.toString())
        val full = note.notification
        val public = checkNotNull(full.publicVersion)
        assertEquals(Notification.VISIBILITY_PRIVATE, full.visibility)
        assertNotNull(full.contentIntent)
        val preview = full.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        assertFalse(preview.isNullOrBlank())
        for (version in listOf(full, public)) {
            assertTrue(version.actions.isNullOrEmpty())
            assertEquals("DSH Pocket", version.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
            assertEquals(preview, version.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
            for (secret in secrets) texts(version).forEach {
                assertFalse("notification leaked $secret", it.contains(secret))
            }
        }
    }

    // After a real stop the keep-alive service holds the same sockets, so nothing reconnects and
    // nothing is answered on the user's behalf.
    private fun assertSingleConnection() {
        assertEquals(1, events.get())
        assertEquals(1, follows.get())
        assertTrue(eventStreams.isEmpty())
        assertEquals(0, decisionCount.get())
        assertTrue(decisions.isEmpty())
        assertTrue(replies.isEmpty())
        assertTrue(claims.isEmpty())
    }

    @Test fun pendingManualApprovalNotifiesGenericallyOnlyInBackgroundOnTheSameConnection() =
        withMainChat(expectedConnections = 1) {
            val stream = take(eventStreams)
            sendApproval(stream, "bg-approval", "echo secret-command")
            node("chat_request_approval_card").assertExists()
            compose.waitForIdle()
            assertTrue("foreground request must not post a system notification", requestNotifications().isEmpty())

            moveToBackground()
            pollUntil(message = "no request notification after backgrounding") { requestNotifications().isNotEmpty() }
            val posted = requestNotifications()
            assertEquals(1, posted.size)
            assertGenericContent(posted.single(), "secret-command", "echo ", "bash")
            assertSingleConnection()

            returnToForeground()
            compose.waitUntil(10_000) { requestNotifications().isEmpty() }
            node("chat_request_approval_card").assertExists()
            node("chat-auto-approve").assertIsOff()
            assertSingleConnection()
            node("chat_request_reject").performScrollTo().performClick()
            assertDecision(1, "bg-approval", "rejected")
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("chat_request_approval_card")).fetchSemanticsNodes().isEmpty()
            }
            assertTrue(requestNotifications().isEmpty())
        }

    @Test fun questionArrivingInBackgroundNotifiesGenericallyAndHostWithdrawalClearsIt() =
        withMainChat(expectedConnections = 1) {
            val stream = take(eventStreams)
            moveToBackground()
            val question = JSONObject().put("type", "waterfall").put("eventId", "bg-question")
                .put("agentId", "main").put("event", "user-questions/request")
                .put("request", JSONObject().put("questions", JSONArray().put(
                    JSONObject().put("id", "q").put("question", "Which secret-file?"))))
            assertTrue(stream.first.send(JSONObject().put("type", "item").put("streamId", stream.second)
                .put("value", question).toString()))
            pollUntil(message = "no question notification while backgrounded") { requestNotifications().isNotEmpty() }
            val posted = requestNotifications()
            assertEquals(1, posted.size)
            assertGenericContent(posted.single(), "secret-file", "Which")
            assertSingleConnection()

            // The host withdraws the request while the app is still in the background.
            assertTrue(stream.first.send(JSONObject().put("type", "item").put("streamId", stream.second)
                .put("value", JSONObject().put("type", "cancel").put("eventId", "bg-question")).toString()))
            pollUntil(message = "withdrawn request notification stayed") { requestNotifications().isEmpty() }
            assertSingleConnection()

            returnToForeground()
            compose.waitForIdle()
            assertTrue(requestNotifications().isEmpty())
            assertSingleConnection()
        }

    @Test fun refusedAutoApprovalStaysManualWhenTheHostRedeliversAfterResume() = withMainChat(
        expectedConnections = 2,
        refuseFirstDecision = true,
    ) {
        val original = take(eventStreams)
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

        // A stop alone keeps the connection. Make the host restart while the Activity is stopped.
        moveToBackground()
        assertTrue(original.first.close(1012, "restart"))
        pollUntil(message = "session did not reconnect in the background") {
            follows.get() == 2 && eventStreams.isNotEmpty()
        }
        val resumed = checkNotNull(eventStreams.poll())
        sendApproval(resumed, "fresh", "echo fresh")
        sendApproval(resumed, "refused", "echo refused")
        pollUntil(message = "manual redelivery was suppressed by the session grant") {
            requestNotifications().isNotEmpty()
        }
        assertGenericContent(requestNotifications().single(), "refused", "fresh", "echo ")
        assertEquals(2, decisionCount.get())
        returnToForeground()
        compose.waitUntil(10_000) { requestNotifications().isEmpty() }
        node("chat-auto-approve").assertIsOn()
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
            val stream = take(eventStreams)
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
            val claim = take(claims)
            val claimArgs = claim.getJSONObject("payload").getJSONObject("args")
            assertEquals("main", claimArgs.getString("agentId"))
            assertEquals("wait-under-grant", claimArgs.getString("callId"))
            assertEquals(0, decisionCount.get())
            assertTrue(decisions.isEmpty())

            node("chat_question_0_option_0").performScrollTo().performClick()
            node("chat_request_question_submit").performScrollTo().assertIsEnabled().performClick()
            val answerArgs = take(decisions)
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

    // Terminal alerts use the "shell.turn." tag and the done/failed channels. They share the
    // generic content rules of request alerts.
    private fun turnNotifications(): List<StatusBarNotification> =
        notificationManager.activeNotifications.filter { it.tag?.startsWith("shell.turn.") == true }

    private fun sendLogRecord(follow: Pair<WebSocket, String>, type: String, data: JSONObject) {
        val record = JSONObject().put("seq", followSeq.incrementAndGet()).put("time", 1_700_000_000_000L + followSeq.get())
            .put("type", type).put("data", data)
        assertTrue(follow.first.send(JSONObject().put("type", "item").put("streamId", follow.second)
            .put("value", JSONObject().put("type", "event").put("event", record)).toString()))
    }

    private fun startTurn(follow: Pair<WebSocket, String>, turn: Int) =
        sendLogRecord(follow, "turn/start", JSONObject().put("turn", turn))

    private fun endTurn(follow: Pair<WebSocket, String>, turn: Int, reason: JSONObject) =
        sendLogRecord(follow, "turn/end", JSONObject().put("turn", turn).put("reason", reason))

    private fun completedReason() = JSONObject().put("kind", "completed")

    private fun failedReason() = JSONObject().put("kind", "error")
        .put("error", JSONObject().put("message", "secret-failure-detail"))

    private fun userStoppedReason() = JSONObject().put("kind", "aborted")
        .put("reason", JSONObject().put("kind", "user"))

    /**
     * Records every (tag, channel, post time) of a terminal alert, so an alert that is posted and
     * replaced between two assertions is still seen. Stop it before reading [seen].
     */
    private inner class TurnPostSampler : Thread("turn-post-sampler") {
        val seen: MutableSet<String> = java.util.Collections.synchronizedSet(LinkedHashSet())
        @Volatile private var running = true

        override fun run() {
            while (running) {
                runCatching {
                    turnNotifications().forEach { seen.add("${it.tag}|${it.notification.channelId}|${it.postTime}") }
                }
                sleep(10)
            }
        }

        fun finish() {
            running = false
            join()
        }
    }

    private fun assertTurnAlert(channel: String, vararg secrets: String): StatusBarNotification {
        val posted = turnNotifications()
        assertEquals("expected exactly one terminal alert but saw ${posted.map { it.tag }}", 1, posted.size)
        assertEquals(channel, posted.single().notification.channelId)
        assertGenericContent(posted.single(), *secrets)
        return posted.single()
    }

    private fun awaitTurnAlert(channel: String) =
        pollUntil(message = "no terminal alert on $channel") {
            turnNotifications().singleOrNull()?.notification?.channelId == channel
        }

    @Test fun backgroundCompletedTurnNotifiesGenericallyOnTheDoneChannelAndForegroundClearsIt() =
        withMainChat(expectedConnections = 1) {
            val follow = take(followStreams)
            moveToBackground()
            startTurn(follow, 1)
            endTurn(follow, 1, completedReason())
            awaitTurnAlert("dsh-chat-done-2")
            assertTurnAlert("dsh-chat-done-2", "secret-failure-detail")
            assertSingleConnection()
            assertTrue(requestNotifications().isEmpty())

            returnToForeground()
            compose.waitUntil(10_000) { turnNotifications().isEmpty() }
            compose.waitForIdle()
            assertTrue(turnNotifications().isEmpty())
            assertSingleConnection()
        }

    @Test fun backgroundFailedTurnNotifiesGenericallyOnTheFailedChannelAndForegroundClearsIt() =
        withMainChat(expectedConnections = 1) {
            val follow = take(followStreams)
            moveToBackground()
            startTurn(follow, 1)
            endTurn(follow, 1, failedReason())
            awaitTurnAlert("dsh-chat-failed")
            assertTurnAlert("dsh-chat-failed", "secret-failure-detail", "failure")
            assertSingleConnection()

            returnToForeground()
            compose.waitUntil(10_000) { turnNotifications().isEmpty() }
            assertSingleConnection()
        }

    @Test fun backgroundTurnOutcomesSwitchChannelsAndLeaveOnlyTheLatestAlert() =
        withMainChat(expectedConnections = 1) {
            val follow = take(followStreams)
            moveToBackground()
            startTurn(follow, 1)
            endTurn(follow, 1, completedReason())
            awaitTurnAlert("dsh-chat-done-2")
            startTurn(follow, 2)
            endTurn(follow, 2, failedReason())
            awaitTurnAlert("dsh-chat-failed")
            assertTurnAlert("dsh-chat-failed", "secret-failure-detail")
            startTurn(follow, 3)
            endTurn(follow, 3, completedReason())
            awaitTurnAlert("dsh-chat-done-2")
            assertTurnAlert("dsh-chat-done-2", "secret-failure-detail")
            assertSingleConnection()

            returnToForeground()
            compose.waitUntil(10_000) { turnNotifications().isEmpty() }
            assertSingleConnection()
        }

    @Test fun userStoppedBackgroundTurnDoesNotNotifyAndALaterTurnStillDoes() =
        withMainChat(expectedConnections = 1) {
            val follow = take(followStreams)
            moveToBackground()
            val sampler = TurnPostSampler().also { it.start() }
            try {
                startTurn(follow, 1)
                endTurn(follow, 1, userStoppedReason())
                // The same ordered stream carries the sentinel, so once its alert is up the
                // stopped turn has been handled and a negative assertion is not vacuous.
                startTurn(follow, 2)
                endTurn(follow, 2, failedReason())
                awaitTurnAlert("dsh-chat-failed")
                Thread.sleep(200)
            } finally {
                sampler.finish()
            }
            assertTurnAlert("dsh-chat-failed", "secret-failure-detail")
            assertTrue("the user stop alerted: ${sampler.seen}", sampler.seen.all { it.contains("|dsh-chat-failed|") })
            assertTrue(sampler.seen.isNotEmpty())
            assertSingleConnection()

            returnToForeground()
            compose.waitUntil(10_000) { turnNotifications().isEmpty() }
            assertSingleConnection()
        }
}
