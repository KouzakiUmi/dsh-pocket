package io.github.kouzakiumi.dsh_pocket.smoke

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import io.github.kouzakiumi.dsh_pocket.shell.NativeShellBackgroundService
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.StandardTestDispatcher
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule

class NativeChatDeviceTest {
    @Target(AnnotationTarget.FUNCTION)
    private annotation class QueueComposeEffects

    private lateinit var compose: AndroidComposeTestRule<ActivityScenarioRule<NativeMainActivity>, NativeMainActivity>
    private var queuedEffects = false

    @OptIn(ExperimentalTestApi::class)
    @get:Rule val composeRule = TestRule { base, description ->
        // Select before activity launch. Unconfined effects can resume on an IO worker
        // and apply the Agent list's window insets there during the engine switch.
        queuedEffects = description.getAnnotation(QueueComposeEffects::class.java) != null
        compose = if (queuedEffects) {
            createAndroidComposeRule<NativeMainActivity>(effectContext = StandardTestDispatcher())
        } else {
            createAndroidComposeRule<NativeMainActivity>()
        }
        compose.apply(base, description)
    }

    // Match the activity's own language resolution instead of assuming English.
    private val strings: L10n
        get() {
            val app = compose.activity.application
            val prefs = app.getSharedPreferences("FlutterSharedPreferences", 0)
            val locales = compose.activity.resources.configuration.locales
            return L10n.of(L10nLocale.resolve(prefs.getString("flutter.app_language", null),
                List(locales.size()) { locales[it].language }))
        }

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
    private val delayedPromptReceipts = LinkedBlockingQueue<java.util.concurrent.CountDownLatch>()
    private val loseNextPromptReceipt = AtomicBoolean()
    private val refuseNextPrompt = AtomicBoolean()
    private val nextMainReceipt = LinkedBlockingQueue<JSONObject>()
    private val queueUpdates = LinkedBlockingQueue<JSONObject>()
    private val loseNextWithdrawalReceipt = AtomicBoolean()
    private val withSchedule = AtomicBoolean()
    private val hiveEnabled = AtomicBoolean()
    private val hiveWatches = java.util.concurrent.ConcurrentHashMap<String, Pair<WebSocket, String>>()
    private val selectedSessions = LinkedBlockingQueue<String>()

    private fun hiveFrames(request: JSONObject): JSONObject {
        check(request.getString("op") == "frames")
        val (socket, stream) = hiveWatches.getValue(request.getString("node"))
        val frames = request.getJSONArray("frames")
        val replies = JSONArray()
        for (i in 0 until frames.length()) {
            val frame = frames.getJSONArray(i)
            if (frame.optString(0) != "open") continue
            val entries = when (frame.getString(2)) {
                "phone/hive" -> JSONArray("""[[1,{"room":"r","here":{"id":"device","name":"This phone",
                    "agents":[{"id":"dsh","label":"DSH"}],
                    "sessions":[{"key":"dsh/member","agent":"dsh","room":"r","seat":"s","label":"Reviewer"}]}}]]""")
                "phone/t/r" -> JSONArray("""[
                    [1,{"id":"start","at":[1],"by":"you","say":"Check","open":{"title":"Room"}}],
                    [2,{"id":"s","at":[2],"seat":{"id":"s","agent":"dsh","node":"device","name":"Reviewer","mode":"default"}}],
                    [3,{"id":"empty","at":[3],"seat":{"id":"empty","agent":"dsh","node":"device","name":"Writer","mode":"default"}}]
                ]""")
                else -> JSONArray()
            }
            replies.put(JSONArray().put("data").put(frame.get(1)).put(entries))
        }
        if (replies.length() != 0) socket.send(JSONObject().put("type", "item").put("streamId", stream)
            .put("value", JSONObject().put("frames", replies)).toString())
        return JSONObject().put("ok", true).put("result", JSONObject())
    }

    private val follows = AtomicInteger()
    private val events = AtomicInteger()
    private val eventStreams = LinkedBlockingQueue<Pair<WebSocket, String>>()
    private val followStreams = LinkedBlockingQueue<Pair<WebSocket, String>>()
    private val workspaceStreams = LinkedBlockingQueue<Pair<WebSocket, String>>()
    private val workspaceCalls = WorkspaceCalls()
    // The default fixture snapshot is empty. A recheck can include the prompt in the baseline.
    private var followSeq = 0
    private val controlStreams = LinkedBlockingQueue<String>()
    private val replies = LinkedBlockingQueue<JSONObject>()
    private val claims = LinkedBlockingQueue<JSONObject>()
    private val closedSockets = LinkedBlockingQueue<WebSocket>()
    private val cancels = LinkedBlockingQueue<String>()
    private val decisions = LinkedBlockingQueue<JSONObject>()
    private val decisionCount = AtomicInteger()
    private val signInRequired = AtomicBoolean()
    private val logins = AtomicInteger()
    private val listRequests = AtomicInteger()
    private val listStatus = AtomicInteger(200)
    private val muxStatus = AtomicInteger(101)
    private val draftCreates = LinkedBlockingQueue<JSONObject>()
    private val createdDraft = AtomicBoolean()
    private val draftSent = AtomicBoolean()
    private val failAfterCreate = AtomicBoolean()

    private class ModelHost(val staleList: Boolean = false, val recoverFirstModel: Boolean = false) {
        val rejectAlt = AtomicBoolean(recoverFirstModel)
        val allowConfirmation = java.util.concurrent.CountDownLatch(if (recoverFirstModel) 1 else 0)
        val modelAtPrompt = LinkedBlockingQueue<String>()
        // The directory can remain at the previous turn even after selectModel succeeds.
        fun entry(live: Boolean): JSONObject {
            val old = JSONObject().put("provider", "fixture").put("model", "p")
            val next = if (live) picks["main"] ?: old else old
            val view = JSONObject().put("lastUsed", old).put("next", next)
            return JSONObject().put("kind", "sequenced").put("asOfSeq", if (live && next !== old) 2 else 1)
                .put("values", JSONObject().put("modelSelection", view))
        }

        val reads = AtomicInteger()
        val release = java.util.concurrent.CountDownLatch(1)
        val writes = LinkedBlockingQueue<JSONObject>()
        val picks = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
        val fail = AtomicBoolean()
    }

    private var models: ModelHost? = null

    // Only restoration tests expose a stable engine ID and manually release the first baseline.
    private class RestoreHost {
        val identities = LinkedBlockingQueue<JSONObject>()
        val addresses = LinkedBlockingQueue<JSONObject>()
    }

    private fun scrollAndClick(tag: String, requireEnabled: Boolean = false) {
        val target = if (requireEnabled) enabledNode(tag) else node(tag)
        if (!queuedEffects) {
            target.performScrollTo().performClick()
            return
        }
        // ui-test 1.9.4 performScrollTo loops until the bounds move. ScrollBy can
        // just enqueue work on StandardTestDispatcher, invisible to Espresso's
        // idle check. Return to waitUntil after each request so it pumps a frame.
        val container = target.onAncestors().filter(hasScrollAction()).onFirst()
        compose.waitUntil("scroll $tag into view", 10_000) {
            val viewport = container.fetchSemanticsNode().boundsInRoot
            val item = target.fetchSemanticsNode()
            val top = item.positionInRoot.y
            val dy = verticalScrollDelta(top, top + item.size.height, viewport.top, viewport.bottom)
            if (dy == 0f) return@waitUntil target.isDisplayed()
            container.performSemanticsAction(SemanticsActions.ScrollBy) { scroll ->
                check(scroll(0f, dy)) { "ScrollBy rejected for $tag" }
            }
            false
        }
        target.assertIsDisplayed().performClick()
    }

    private fun signIn(port: Int) {
        node("engine-port").performTextInput(port.toString())
        node("engine-token").performTextInput("fixture")
        scrollAndClick("engine-login")
    }

    /** Opt-in only in the mock host on the isolated Android 11 parity runner. The
     * fixture has no personal accounts, real credentials or user attachments. */
    private fun captureFixture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("pocketFixtures") != "true" ||
            android.os.Build.VERSION.SDK_INT < 29) return
        compose.waitForIdle()
        val harness = InstrumentationRegistry.getInstrumentation()
        // Modal semantics leave the tree before Android finishes removing the
        // dialog surface. Capture the settled window, not the outgoing scrim.
        harness.waitForIdleSync()
        android.os.SystemClock.sleep(400)
        compose.waitForIdle()
        val resolver = harness.targetContext.contentResolver
        val image = checkNotNull(harness.uiAutomation.takeScreenshot())
        try {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "$name.png")
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/pocket-flutter25")
            }
            val uri = checkNotNull(resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
            checkNotNull(resolver.openOutputStream(uri)).use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { image.recycle() }
    }

    private fun selectMain() {
        // The keyboard may still be closing and moving the viewport after sign-in.
        node("open-session-list").performSemanticsAction(SemanticsActions.OnClick)
        node("home-session-main").assertExists()
        compose.onNodeWithTag("home-session-child").assertDoesNotExist()
        node("home-session-main").performClick()
        assertApprovalOff()
    }

    private fun withMainChat(
        expectedConnections: Int,
        refuseFirstDecision: Boolean = false,
        exercise: (Int) -> Unit,
    ) = withChatHost(expectedConnections, refuseFirstDecision) { port ->
        signIn(port)
        selectMain()
        exercise(port)
    }

    private class AgentPickerHost(
        val hostId: String = "pickerFixture",
        @Volatile var commands: JSONArray? = null,
    ) {
        val key = "claude/fixture-session"
        val calls = LinkedBlockingQueue<JSONObject>()
        val status = LinkedBlockingQueue<JSONObject>()
        val opens = LinkedBlockingQueue<JSONObject>()
        val watches = LinkedBlockingQueue<String>()

        val streams = LinkedBlockingQueue<Pair<WebSocket, String>>()

        fun call(request: JSONObject): JSONObject {
            calls.add(request)
            val result = when (request.getString("op")) {
                // Keep reporting missing even on the fresh probe just before opening. Only
                // an explicit Use anyway on the active login page can authorize this open.
                "list" -> JSONObject().put("backends", JSONArray()
                    .put(JSONObject().put("id", "codex").put("label", "Fixture Codex")
                        .put("installed", true).put("auth", "ok"))
                    .put(JSONObject().put("id", "claude").put("label", "Fixture Claude")
                        .put("installed", true).put("auth", "missing"))).put("live", JSONArray())
                "auth" -> if (request.optString("action") == "status") {
                    status.add(request)
                    JSONObject().put("backend", "claude").put("auth", "missing").put("login", true)
                } else null
                "settings" -> JSONObject().put("idleMinutes", 10).put("maxLive", 2)
                "channels" -> JSONObject().put("channels", JSONArray()).put("targets", JSONArray())
                "commands" -> JSONObject().put("commands", commands ?: JSONArray())
                "inventory" -> JSONObject()
                "sessions" -> JSONObject().put("sessions", JSONArray()
                    .put(JSONObject().put("id", "fixture-session").put("title", "Old title").put("cwd", "/root/workspace"))
                    .put(JSONObject().put("id", "fixture-saved").put("title", "Saved Claude chat").put("cwd", "/root/other")))
                "open" -> {
                    opens.add(request)
                    JSONObject().put("key", key)
                }
                else -> null
            }
            return if (result != null) JSONObject().put("ok", true).put("result", result)
            else JSONObject().put("ok", false).put("error", JSONObject().put("code", "unsupported"))
        }

        fun watch(request: JSONObject): JSONObject {
            watches.add(request.getString("key"))
            val capabilities = JSONObject()
            if (commands != null) capabilities.put("commands", commands)
                .put("models", JSONObject().put("current", "fixture-a").put("options", JSONArray()
                    .put(JSONObject().put("id", "fixture-a").put("label", "Fixture model"))))
            return JSONObject().put("key", key).put("backendId", "claude").put("sessionId", "fixture-session")
                .put("cwd", "/root/workspace").put("status", "idle").put("title", "Controlled chat")
                .put("capabilities", capabilities).put("events", JSONArray())
        }
    }

    private fun withChatHost(
        expectedConnections: Int,
        refuseFirstDecision: Boolean = false,
        restore: RestoreHost? = null,
        agents: AgentPickerHost? = null,
        childLineage: Boolean = false,
        exercise: (Int) -> Unit,
    ) = workspaceCalls.use {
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
                val endpoint = frame.getString("endpoint")
                val value = when (endpoint) {
                    "\$events" -> {
                        val connection = events.incrementAndGet()
                        eventStreams.add(webSocket to frame.getString("streamId"))
                        JSONObject().put("type", "ready").put("clientId", "device-test-$connection")
                    }
                    "agentBackends/watch" -> {
                        if (agents == null && !hiveEnabled.get()) return
                        val target = frame.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                        if (agents != null && target.has("key")) {
                            agents.streams.add(webSocket to frame.getString("streamId"))
                            agents.watch(target)
                        } else {
                            if (!hiveEnabled.get()) return
                            hiveWatches[target.getString("node")] = webSocket to frame.getString("streamId")
                            JSONObject().put("node", "phone")
                        }
                    }
                    "session/control" -> {
                        controlStreams.add(frame.getString("streamId"))
                        return
                    }
                    "userQuestions/attachWait" -> {
                        claims.add(frame)
                        JSONObject().put("remainingMs", 60_000)
                    }
                    "session/searchStream" -> {
                        val query = frame.getJSONObject("payload").getJSONObject("args")
                            .getJSONObject("request").getString("query")
                        val items = JSONArray()
                        if (query == "needle") items.put(JSONObject().put("sessionId", "main").put("snippet", "needle"))
                        webSocket.send(JSONObject().put("type", "item").put("streamId", frame.getString("streamId"))
                            .put("value", JSONObject().put("type", "matches").put("items", items)).toString())
                        JSONObject().put("type", "done").put("hasMore", false)
                    }
                    "workspace/follow" -> {
                        if (restore != null) {
                            workspaceStreams.add(webSocket to frame.getString("streamId"))
                            return
                        }
                        JSONObject().put("type", "baseline").put("value", JSONObject().put("items", JSONArray()))
                    }
                    "session/follow" -> {
                        follows.incrementAndGet()
                        val address = frame.getJSONObject("payload").getJSONObject("args")
                            .getJSONObject("request").getJSONObject("address")
                        if (hiveEnabled.get()) selectedSessions.add(address.getString("sessionId"))
                        restore?.addresses?.add(address)
                        followStreams.add(webSocket to frame.getString("streamId"))
                        val records = JSONArray()
                        if (address.getString("sessionId") == "main") nextMainReceipt.poll()?.let { message ->
                            records.put(JSONObject().put("type", "event").put("event", JSONObject()
                                .put("type", "user/message").put("seq", 1).put("time", System.currentTimeMillis())
                                .put("data", message)))
                        }
                        JSONObject().put("type", "snapshot").put("cursor", records.length()).put("records", records)
                            .put("header", JSONObject().put("id", address.getString("sessionId")))
                            .apply {
                                models?.takeIf { it.staleList && address.getString("sessionId") == "main" }
                                    ?.let { put("projections", it.entry(live = true)) }
                            }
                    }
                    else -> return
                }
                webSocket.send(JSONObject().put("type", "item").put("streamId", frame.getString("streamId"))
                    .put("value", value).toString())
                if (endpoint == "workspace/follow") workspaceStreams.add(webSocket to frame.getString("streamId"))
            }

            // Explicit SessionOwner retirement cancels the transport. OkHttp reports EOF on
            // the server, whereas an idle link flushes stream cancels and a close frame.
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                closedSockets.add(webSocket)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                closedSockets.add(webSocket)
                webSocket.close(code, reason)
            }
        }
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/?token=fixture") {
                        logins.incrementAndGet()
                        signInRequired.set(false)
                        return MockResponse().setResponseCode(303)
                            .addHeader("Set-Cookie", "dsh-auth-smoke=isolated; Path=/; HttpOnly")
                    }
                    if (signInRequired.get() || request.getHeader("Cookie") != "dsh-auth-smoke=isolated") {
                        return MockResponse().setResponseCode(401)
                    }
                    if (request.path == "/api/remote.mux") {
                        val status = muxStatus.get()
                        if (status != 101) return MockResponse().setResponseCode(status)
                        return MockResponse().withWebSocketUpgrade(listener)
                    }
                    if (request.path == "/api/session/list") {
                        listRequests.incrementAndGet()
                        val status = listStatus.get()
                        if (status != 200) return MockResponse().setResponseCode(status)
                    }
                    val rpc = JSONObject(request.body.readUtf8())
                    val value = when (val path = request.path) {
                        "/api/models/catalog" -> models?.let { host ->
                            val count = host.reads.incrementAndGet()
                            if (count == 1) {
                                check(host.release.await(20, java.util.concurrent.TimeUnit.SECONDS))
                                return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                            }
                            if (host.fail.get()) return MockResponse().setResponseCode(503)
                            JSONObject("""{"default":{"provider":"fixture","model":"p"},
                                "groups":[{"id":"fixture","models":[{"id":"p","name":"First"},
                                {"id":"alt","name":"Alternate $count"}]}]}""").apply {
                                if (host.recoverFirstModel) {
                                    val group = getJSONArray("groups").getJSONObject(0).put("name", "Test One")
                                    for (id in listOf("t1", "t2")) {
                                        group.getJSONArray("models").put(JSONObject().put("id", id).put("name", "Twins"))
                                    }
                                }
                            }
                        } ?: JSONObject("""{
                            "default":{"provider":"fixture","model":"p","reasoningEffort":"high"},
                            "groups":[{"id":"fixture","models":[{"id":"p","name":"DeepSeek-V4-Pro"}]}]
                        }""")
                        "/api/session/selectModel" -> {
                            val host = models ?: return MockResponse().setResponseCode(404)
                            val pick = rpc.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                            host.writes.add(pick)
                            if (pick.getString("model") == "alt" && host.rejectAlt.getAndSet(false)) {
                                val refusal = JSONObject().put("ok", false)
                                    .put("error", JSONObject().put("code", "session/model-unavailable"))
                                return MockResponse().setBody(JSONObject().put("type", "server-response")
                                    .put("rpcId", rpc.getString("rpcId")).put("result", refusal).toString())
                            }
                            host.picks[pick.getString("sessionId")] = pick
                            JSONObject().put("selected", pick)
                        }
                        "/api/session/projections" -> {
                            val host = models ?: return MockResponse().setResponseCode(404)
                            val id = rpc.getJSONObject("payload").getJSONObject("args").getJSONObject("request").getString("sessionId")
                            if (host.picks[id]?.optString("model") == "t1") {
                                host.allowConfirmation.await(15, java.util.concurrent.TimeUnit.SECONDS)
                            }
                            JSONObject().put("values", JSONObject().put("modelSelection", JSONObject().put("next", host.picks[id])))
                        }
                        "/api/deviceHub/list" -> {
                            if ((restore == null && agents == null) || request.method != "POST") return MockResponse().setResponseCode(404)
                            restore?.identities?.add(rpc)
                            JSONObject().put("hostId", agents?.hostId ?: "fixtureA").put("currentDeviceId", "phone")
                                .put("pollIntervalMs", 15_000).put("devices", JSONArray())
                        }
                        "/api/session/create" -> {
                            draftCreates.add(rpc.getJSONObject("payload").getJSONObject("args").getJSONObject("request"))
                            createdDraft.set(true)
                            if (failAfterCreate.getAndSet(false)) listStatus.set(503)
                            JSONObject().put("sessionId", "shared")
                        }
                        "/api/schedule/catalog" -> if (withSchedule.get()) JSONArray()
                            .put(JSONObject().put("id", "other").put("sessionId", "child").put("prompt", "foreign schedule"))
                            .put(JSONObject().put("id", "one").put("sessionId", "main").put("prompt", "run fixture")
                                .put("title", "Same session").put("scheduledAt", "2030-01-01T12:00:00Z"))
                            else JSONArray()
                        "/api/agentBackends/call" -> {
                            val agentRequest = rpc.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                            when {
                                hiveEnabled.get() && agentRequest.optString("op") == "frames" -> hiveFrames(agentRequest)
                                agents != null -> agents.call(agentRequest)
                                else -> return MockResponse().setResponseCode(404)
                            }
                        }
                        "/api/session/search" -> {
                            val query = rpc.getJSONObject("payload").getJSONObject("args")
                                .getJSONObject("request").getString("query")
                            JSONObject().put("items", JSONArray().apply {
                                if (query == "needle") put(JSONObject().put("sessionId", "main").put("snippet", "needle"))
                            })
                        }
                        "/api/session/list" -> JSONObject().put("items", JSONArray()
                            .apply { if (hiveEnabled.get()) put(JSONObject().put("sessionId", "member")) }
                            .put(JSONObject().put("sessionId", "main").apply {
                                models?.takeIf { it.staleList }?.let { put("projections", it.entry(live = false)) }
                            })
                            .put(JSONObject().put("sessionId", "child").put("origin", "subagent").apply {
                                if (childLineage) {
                                    put("parentSessionId", "main")
                                    put("projections", JSONObject("""{"asOfSeq":1,"values":{"modelSelection":{
                                        "lastUsed":{"provider":"child-route","model":"private-model"}}}}"""))
                                }
                            })
                            .apply {
                                if (childLineage) put(JSONObject().put("sessionId", "unrelated")
                                    .put("origin", "subagent").put("parentSessionId", "another-parent"))
                            }
                            .apply { if (createdDraft.get()) put(JSONObject().put("sessionId", "shared").put("blank", !draftSent.get())) }
                            .apply { if (restore != null) put(JSONObject().put("sessionId", "archived")) })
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
                        "/api/commands/list" -> JSONArray()
                        "/api/session/prompt" -> {
                            val submitted = rpc.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                            if (submitted.optString("sessionId") == "shared") draftSent.set(true)
                            models?.takeIf { it.recoverFirstModel }?.let { host ->
                                host.modelAtPrompt.add(host.picks[submitted.getString("sessionId")]?.optString("model").orEmpty())
                            }
                            prompts.add(submitted)
                            delayedPromptReceipts.poll()?.let { release ->
                                check(release.await(20, java.util.concurrent.TimeUnit.SECONDS))
                            }
                            if (refuseNextPrompt.getAndSet(false)) {
                                val refusal = JSONObject().put("ok", false).put("error",
                                    JSONObject().put("code", "session/agent-busy").put("message", "busy"))
                                return MockResponse().setBody(JSONObject().put("type", "server-response")
                                    .put("rpcId", rpc.getString("rpcId")).put("result", refusal).toString())
                            }
                            if (loseNextPromptReceipt.getAndSet(false)) {
                                return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                            }
                            JSONObject()
                        }
                        "/api/session/updateQueue" -> {
                            queueUpdates.add(rpc.getJSONObject("payload").getJSONObject("args").getJSONObject("request"))
                            if (loseNextWithdrawalReceipt.getAndSet(false)) {
                                return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                            }
                            JSONObject()
                        }
                        else -> {
                            val httpMethod = request.method
                            if (httpMethod != "POST" || path == null ||
                                (path != "/api/directoryPicker/list" && path != "/api/session/rename" && !path.startsWith("/api/workspace/"))
                            ) return MockResponse().setResponseCode(404)
                            workspaceCalls.record(path, httpMethod, rpc) ?: return MockResponse().setResponseCode(404)
                        }
                    }
                    return MockResponse().setBody(JSONObject().put("type", "server-response")
                        .put("rpcId", rpc.getString("rpcId")).put("result", JSONObject()
                            .put("ok", true).put("value", value)).toString())
                }
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            node("open-chats").performClick()
            scrollAndClick("notice-Welcome")
            node("notice-Channels").assertExists()
            assertTrue(prefs.getBoolean("flutter.onboarding_welcome_seen", false))
            assertFalse(prefs.getBoolean("flutter.onboarding_official_channels_seen", false))
            compose.activityRule.scenario.recreate()
            scrollAndClick("notice-Channels")
            node("engine-port").assertExists()
            assertTrue(prefs.getBoolean("flutter.onboarding_official_channels_seen", false))
            exercise(server.port)
            openChatActions()
            scrollAndClick("disconnect")
            node("engine-token").assert(hasText("fixture").not())
            assertEquals(expectedConnections, follows.get())
            assertEquals(expectedConnections, events.get())
            assertTrue(prompts.isEmpty())
            assertTrue(decisions.isEmpty())
            assertTrue(claims.isEmpty())
            assertTrue(replies.isEmpty())
            assertTrue(draftCreates.isEmpty())
        }
    }

    // Deliver authoritative registry updates independently of the HTTP write acknowledgements.
    private fun workspacePublisher(): (JSONObject) -> Unit {
        val (socket, id) = take(workspaceStreams)
        return { value ->
            assertTrue(socket.send(JSONObject().put("type", "item").put("streamId", id).put("value", value).toString()))
        }
    }

    private fun enabledNode(tag: String): SemanticsNodeInteraction {
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        return compose.onNodeWithTag(tag)
    }

    private fun takeWorkspaceArgs(method: String): JSONObject {
        try {
            compose.waitUntil(10_000) { !workspaceCalls.isEmpty() }
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError("Waiting for $method: $workspaceCalls", timeout)
        }
        return workspaceCalls.expectArgs(method)
    }

    private fun workspaceRpc(tag: String, method: String, reply: JSONObject): JSONObject {
        val button = enabledNode(tag)
        workspaceCalls.queueReply(method, reply)
        button.performClick()
        return takeWorkspaceArgs(method)
    }

    private fun writeWorkspace(tag: String, method: String, reply: JSONObject, vararg fields: Pair<String, String>) {
        val args = workspaceRpc(tag, "workspace/$method", reply)
        assertEquals(1, args.length())
        val request = args.getJSONObject("request")
        assertEquals(fields.size, request.length())
        for ((name, expected) in fields) assertEquals(expected, request.getString(name))
    }

    private fun assertWorkspaceChatUnchanged() {
        assertEquals(1, logins.get())
        assertSame(take(eventStreams).first, take(followStreams).first)
        assertSingleConnection()
        assertTrue(workspaceStreams.isEmpty())
        assertApprovalOff()
    }

    private val workspaceKey = "flutter.workspaces.local.engine-fixtureA"
    private val selectionKey = "flutter.last_session_selection"

    private fun awaitSelection(prefs: SharedPreferences, expected: String?) {
        compose.waitUntil(10_000) {
            val selection = prefs.getString(selectionKey, null)?.let { JSONObject(it) }
            selection != null && selection.optString("host") == "local:engine-fixtureA" &&
                selection.has("sessionId") && selection.opt("sessionId") == (expected ?: JSONObject.NULL)
        }
    }

    private fun restoreBaseline(): JSONObject {
        fun row(id: String, title: String, sessions: JSONArray) =
            JSONObject().put("workspaceId", id).put("title", title)
                .put("path", "/root/$id").put("sessionIds", sessions)
        val folders = JSONArray()
            .put(row("a", "Alpha", JSONArray().put("main").put("archived").put("child")))
            .put(row("b", "Beta", JSONArray()))
        return JSONObject().put("type", "baseline").put("value", JSONObject()
            .put("items", folders).put("pinnedSessionIds", JSONArray())
            .put("archivedSessionIds", JSONArray().put("archived")))
    }

    private fun awaitFilter(title: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("home-workspace") and hasText(title)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun withSavedView(
        saved: String? = "main",
        host: String = "local:engine-fixtureA",
        retryList: Boolean = false,
        retryWorkspace: Boolean = false,
        changeFilterBeforeRetry: Boolean = false,
        exercise: (SharedPreferences) -> Unit,
    ) {
        val app = compose.activity.application
        check(app.packageName == "io.github.kouzakiumi.dsh_pocket.smoke")
        val prefs = app.getSharedPreferences("FlutterSharedPreferences", 0)
        val keys = listOf(workspaceKey, selectionKey, "flutter.last_session_id", "flutter.active_host",
            "flutter.onboarding_welcome_seen", "flutter.onboarding_official_channels_seen",
            "flutter.onboarding_setup_step", "flutter.onboarding_local_declined")
        val previous = prefs.all.filterKeys { it in keys }
        val selection = saved?.let {
            JSONObject().put("host", host).put("sessionId", it)
                .put("draft", "stale draft").put("autoApprove", true).toString()
        }
        // A persisted view may intentionally exclude the open chat. It is not an archive filter.
        val folders = JSONObject().put("selected", if (retryList) "b" else "a").put("pinned", JSONArray().put("b"))
            .put("groups", JSONObject().put("a", "Focus")).put("recent", JSONArray().put("/recent/project"))
        try {
            check(prefs.edit().putString(workspaceKey, folders.toString()).putString(selectionKey, selection)
                .putString("flutter.active_host", """{"kind":"local","id":"local"}""")
                .putString("flutter.last_session_id", "main").commit())
            val fixture = RestoreHost()
            withChatHost(1, restore = fixture) { port ->
                if (retryList) listStatus.set(503)
                signIn(port)
                val identity = take(fixture.identities)
                assertEquals("deviceHub/list", identity.getString("method"))
                assertEquals(0, identity.getJSONObject("payload").getJSONObject("args").length())
                val publish = workspacePublisher()
                // No archive information has arrived yet, even if session/list already succeeded.
                node(if (retryList) "directory-retry" else "directory-ready").assertExists()
                node("open-session-list").performClick()
                node("home-new-chat").assertIsNotEnabled()
                compose.onNodeWithTag("home-session-main").assertDoesNotExist()
                compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.waitUntil(10_000) { gone("home-sidebar") }
                assertEquals(0, follows.get())
                assertEquals(0, events.get())
                if (retryWorkspace) {
                    publish(JSONObject().put("type", "baseline").put("value", JSONObject().put("items", false)))
                    node("workspace-retry").assertIsEnabled().performClick()
                    val next = workspacePublisher()
                    assertEquals(0, follows.get())
                    assertEquals(0, events.get())
                    next(restoreBaseline())
                } else publish(restoreBaseline())
                if (retryList) {
                    // Wait until the baseline and saved filter are both visible before retrying the list.
                    node("open-session-list").performClick()
                    awaitFilter("Beta")
                    assertEquals(0, follows.get())
                    if (changeFilterBeforeRetry) {
                        node("home-workspace").performClick()
                        node("home-workspace-a").performClick()
                        awaitFilter("Alpha")
                    }
                    compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    compose.waitUntil(10_000) { gone("home-sidebar") }
                    listStatus.set(200)
                    node("directory-retry").performClick()
                    node("directory-ready").assertExists()
                }
                if (host == "local:engine-fixtureA" && saved == "main" && !changeFilterBeforeRetry) {
                    // Both the initial new-chat page and the restored session have a title pill.
                    node("chat-screen").assertExists()
                }
                exercise(prefs)
                val address = take(fixture.addresses)
                assertEquals("session", address.getString("kind"))
                assertEquals("main", address.getString("sessionId"))
                assertTrue(fixture.addresses.isEmpty())
                assertEquals(if (retryList) 2 else 1, listRequests.get())
                assertWorkspaceChatUnchanged()
                awaitSelection(prefs, "main")
            }
            // A deliberate disconnect clears selection. Wait for that final write before cleanup.
            awaitSelection(prefs, null)
        } finally {
            val restore = prefs.edit()
            for (key in keys) {
                when (val old = previous[key]) {
                    is Boolean -> restore.putBoolean(key, old)
                    is String -> restore.putString(key, old)
                    else -> restore.remove(key)
                }
            }
            check(restore.commit())
        }
    }

    @Test fun matchingHostReopensOnlyTheLiveMainChatAndRestoresTheDrawerView() = withSavedView { prefs ->
        assertApprovalOff()
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        node("chat-nav-drawer").performClick()
        awaitFilter("Alpha")
        node("home-session-main").assertIsSelected()
        captureFixture("drawer")
        node("home-workspace").performClick()
        node("home-workspace-section-1").assert(hasText("Focus"))
        captureFixture("workspaces")
        node("home-workspace-b").performSemanticsAction(SemanticsActions.OnLongClick)
        node("workspace-actions").assertIsDisplayed()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitUntil(10_000) { gone("workspace-actions") }
        node("home-workspace-picker").assertIsDisplayed()
        node("home-session-main").assertIsSelected()
        node("home-workspace-b").performClick()
        awaitFilter("Beta")
        compose.onNodeWithTag("home-session-main").assertDoesNotExist()
        compose.waitUntil(10_000) {
            JSONObject(checkNotNull(prefs.getString(workspaceKey, null))).optString("selected") == "b"
        }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { gone("home-sidebar") }
        openChatActions()
        enabledNode("open-workspaces").performScrollTo().performClick()
        browseWorkspaceFolders()
        node("folder-recent-0").assert(hasText("/recent/project"))
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitUntil(10_000) { gone("folder-locations") }
        node("workspace-close").performClick()
        compose.waitUntil(10_000) { gone("workspace-manager") }
    }

    @Test fun directoryRetryRestoresTheMainChatEvenWhenTheSavedFilterExcludesIt() = withSavedView(retryList = true) {
        assertApprovalOff()
    }

    @Test fun aRejectedWorkspaceBaselinePreservesTheSelectionUntilReadOnlyRetry() =
        withSavedView(retryWorkspace = true) { assertApprovalOff() }

    private fun chooseMainAfterRejectedRestore() {
        node("open-session-list").performClick()
        // This label depends on matching fixtureA preferences and a received workspace baseline.
        awaitFilter("Alpha")
        assertEquals(0, follows.get())
        assertEquals(0, events.get())
        compose.onNodeWithTag("home-session-archived").assertDoesNotExist()
        compose.onNodeWithTag("home-session-child").assertDoesNotExist()
        node("home-session-main").assertIsNotSelected().performClick()
        assertApprovalOff()
    }

    @Test fun foreignHostCannotRestoreTheSameSessionId() =
        withSavedView(host = "local:engine-fixtureB") { chooseMainAfterRejectedRestore() }

    @Test fun anExplicitFilterChangeWinsOverAPendingSelectionOnRetry() =
        withSavedView(retryList = true, changeFilterBeforeRetry = true) { chooseMainAfterRejectedRestore() }

    @Test fun archivedSessionCannotBeRestored() =
        withSavedView(saved = "archived") { chooseMainAfterRejectedRestore() }

    @Test fun childCannotBeRestoredAsTheMainSession() =
        withSavedView(saved = "child") { chooseMainAfterRejectedRestore() }

    @Test fun anUnboundLegacyIdCannotRestoreOnAManuallyAuthenticatedEngine() =
        withSavedView(saved = null) { chooseMainAfterRejectedRestore() }

    private fun share(text: String) {
        compose.activityRule.scenario.onActivity { activity ->
            activity.startActivity(Intent(activity, NativeMainActivity::class.java)
                .setAction(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text)
                .putExtra("token", "forged").putExtra("sessionId", "main")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        node("entry-preview-text").assert(hasText(text))
    }

    private fun openModels() {
        val buttons = compose.onAllNodes(hasTestTag("chat-model-picker") and isEnabled())
        if (buttons.fetchSemanticsNodes().isEmpty()) {
            val fields = compose.onAllNodes(hasTestTag("composer-field"))
            if (fields.fetchSemanticsNodes().isNotEmpty()) {
                fields.onFirst().performClick()
            }
        }
        compose.waitUntil(10_000) { buttons.fetchSemanticsNodes().isNotEmpty() }
        buttons.onFirst().performSemanticsAction(SemanticsActions.OnClick)
        node("chat-model-sheet").assertExists()
    }

    @Test fun newChatSharesDelayedCatalogAndAppliesOneVerifiedChoiceOnFirstSend() {
        val host = ModelHost().also { models = it }
        withChatHost(1) { port ->
            signIn(port)
            node("directory-ready").assertExists()
            openModels()
            node("chat-model-loading").assertExists()
            compose.waitUntil(5_000) { host.reads.get() > 0 }
            assertEquals(1, host.reads.get())
            host.release.countDown()
            node("chat-model-row:fixture/alt").performClick()
            compose.waitUntil(10_000) { gone("chat-model-sheet") }
            assertEquals(2, host.reads.get())
            assertTrue(host.writes.isEmpty() && draftCreates.isEmpty())
            node("composer-field").performTextReplacement("send using alt")
            enabledNode("composer-primary").performClick()
            take(draftCreates)
            val selected = take(host.writes)
            assertEquals("shared", selected.getString("sessionId"))
            assertEquals("alt", selected.getString("model"))
            assertEquals("shared", take(prompts).getString("sessionId"))
            assertTrue(host.writes.isEmpty())
        }
    }

    @Test fun rejectedFirstChoiceCannotOverwriteAnAcceptedTwinWhenReadbackTimesOut() {
        val host = ModelHost(recoverFirstModel = true).also { models = it }
        host.release.countDown()
        withChatHost(1) { port ->
            signIn(port)
            node("directory-ready").assertExists()
            openModels()
            node("chat-model-row:fixture/alt").performClick()
            compose.waitUntil(10_000) { gone("chat-model-sheet") }
            node("composer-field").performTextReplacement("keep this draft")
            enabledNode("composer-primary").performClick()
            take(draftCreates)
            assertEquals("alt", take(host.writes).getString("model"))
            // Waiting for the host request alone races the transition to the new session.
            // Reopen directly from the refusal, without relying on keyboard visibility.
            enabledNode("chat-status-select-model").assertExists()
            node("composer-field").assert(hasText("keep this draft"))
            compose.onNodeWithTag("chat-status-retry").assertDoesNotExist()
            enabledNode("chat-status-select-model").performSemanticsAction(SemanticsActions.OnClick)
            node("chat-model-sheet").assertExists()
            assertTrue(prompts.isEmpty())
            try {
                node("chat-model-row:fixture/t1").performSemanticsAction(SemanticsActions.OnClick)
                assertEquals("t1", take(host.writes).getString("model"))
                node("chat-model-action-retry").assertExists()
                compose.onNodeWithText("Test One · Twins (t1)", substring = true).assertExists()
                UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
                compose.waitUntil(10_000) { gone("chat-model-sheet") }
            } finally {
                host.allowConfirmation.countDown()
            }
            compose.onNodeWithTag("chat-status-select-model").assertDoesNotExist()
            node("composer-field").assert(hasText("keep this draft"))
            enabledNode("composer-primary").performClick()
            assertEquals("shared", take(prompts).getString("sessionId"))
            assertEquals("t1", take(host.modelAtPrompt))
            assertTrue(host.writes.isEmpty() && draftCreates.isEmpty())

            // The fixture omits modelSelection from follow and sends no control changes.
            // A receipt alone is provisional in both places until a picker read succeeds.
            fun expectComposerLabel(label: String, partial: Boolean) {
                node("composer-field").performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodes(hasTestTag("chat-model-picker") and
                        hasContentDescription(label, substring = partial)).fetchSemanticsNodes().isNotEmpty()
                }
            }
            expectComposerLabel("Twins (t1) · ", partial = true)
            node("chat_timeline").performTouchInput { swipeLeft() }
            node("overview-model").performScrollTo().assert(hasText("Test One · Twins (t1) · ", substring = true))
            node("overview-model").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("chat-model-row:fixture/t1") and isSelected())
                    .fetchSemanticsNodes().isNotEmpty()
            }
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
            compose.waitUntil(10_000) { gone("chat-model-sheet") }
            node("overview-model").performScrollTo().assert(hasText("Test One · Twins (t1)"))
            node("quick-panel").performTouchInput { swipeRight() }
            compose.waitUntil(10_000) { gone("quick-panel") }
            expectComposerLabel("Twins (t1)", partial = false)
            assertTrue(host.writes.isEmpty() && prompts.isEmpty() && draftCreates.isEmpty())
        }
    }

    @Test fun replacementWorkspaceRetainsDraftTextButDoesNotApplyThePreviousAccessModel() {
        val host = ModelHost().also { models = it }
        withChatHost(1) { port ->
            signIn(port)
            node("directory-ready").assertExists()
            val publish = workspacePublisher()
            openModels()
            host.release.countDown()
            node("chat-model-row:fixture/alt").performClick()
            compose.waitUntil(10_000) { gone("chat-model-sheet") }
            node("composer-field").performTextReplacement("keep my text")
            publish(JSONObject().put("type", "replace").put("value", JSONObject().put("items", JSONArray())))
            compose.waitUntil(10_000) {
                host.reads.get() >= 3 && compose.onAllNodes(hasTestTag("chat-model-picker") and
                    hasContentDescription("First", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(3, host.reads.get())
            node("composer-field").assert(hasText("keep my text"))
            assertTrue(host.writes.isEmpty() && draftCreates.isEmpty() && prompts.isEmpty())
            enabledNode("composer-primary").performClick()
            take(draftCreates)
            assertEquals("shared", take(prompts).getString("sessionId"))
            assertTrue(host.writes.isEmpty())
        }
    }

    @Test fun conversationPanelShowsTheCatalogDefaultThenConfirmsTheActualSessionChoice() {
        val host = ModelHost().also { models = it }
        host.release.countDown()
        withMainChat(1) {
            node("chat_timeline").performTouchInput { swipeLeft() }
            node("overview-model").performScrollTo()
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("overview-model") and hasText("fixture · First")).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(host.writes.isEmpty())
            node("overview-model").performClick()
            node("chat-model-row:fixture/alt").performClick()
            assertEquals("alt", take(host.writes).getString("model"))
            compose.waitUntil(10_000) { gone("chat-model-sheet") }
            node("overview-model").assert(hasText("fixture · Alternate 2"))
            node("quick-panel").performTouchInput { swipeRight() }
            compose.waitUntil(10_000) { gone("quick-panel") }
            node("composer-field").assertIsDisplayed()
            assertTrue(host.writes.isEmpty() && draftCreates.isEmpty() && prompts.isEmpty())
        }
    }

    @Test fun reopeningReadsTheNextModelFromFollowEvenWhenTheDirectoryStillShowsTheLastTurn() {
        val host = ModelHost(staleList = true).also { models = it }
        host.release.countDown()
        withMainChat(2) {
            openModels()
            node("chat-model-row:fixture/alt").performClick()
            assertEquals("alt", take(host.writes).getString("model"))
            compose.waitUntil(10_000) { gone("chat-model-sheet") }
            node("chat-new-chat").performSemanticsAction(SemanticsActions.OnClick)
            node("chat-welcome").assertExists()
            selectMain()
            node("composer-field").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("chat-model-picker") and
                    hasContentDescription("Alternate", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
            node("chat_timeline").performTouchInput { swipeLeft() }
            node("overview-model").performScrollTo().assert(hasText("Alternate", substring = true))
            node("quick-panel").performTouchInput { swipeRight() }
            compose.waitUntil(10_000) { gone("quick-panel") }
            assertTrue(host.writes.isEmpty() && prompts.isEmpty() && draftCreates.isEmpty())
        }
    }

    @Test fun existingChatRefreshesOpenPickerOnHostEventAndRetriesOnlyTheRead() {
        val host = ModelHost().also { models = it }
        withMainChat(1) {
            openModels()
            node("chat-model-loading").assertExists()
            assertEquals(1, host.reads.get())
            host.release.countDown()
            node("chat-model-row:fixture/alt").assertExists()
            assertEquals(2, host.reads.get())
            host.fail.set(true)
            val (socket, stream) = take(eventStreams)
            assertTrue(socket.send(JSONObject().put("type", "item").put("streamId", stream)
                .put("value", JSONObject().put("type", "emit").put("event", "llm/adapters-updated")).toString()))
            // The last confirmed catalogue remains readable after a failed refresh.
            // Refuse the stale selection until the user refreshes and sees revision 4.
            enabledNode("chat-model-refresh").assertIsDisplayed()
            node("chat-model-row:fixture/alt").assertIsDisplayed().assertIsNotEnabled()
                .assert(hasText("Alternate 2"))
            assertTrue(gone("chat-model-load-error"))
            assertEquals(3, host.reads.get())
            assertTrue(host.writes.isEmpty())
            host.fail.set(false)
            node("chat-model-refresh").performClick()
            enabledNode("chat-model-row:fixture/alt").assert(hasText("Alternate 4"))
            assertEquals(4, host.reads.get())
            assertTrue(host.writes.isEmpty())
            node("chat-model-row:fixture/alt").performClick()
            val selected = take(host.writes)
            assertEquals("main", selected.getString("sessionId"))
            assertEquals("alt", selected.getString("model"))
            compose.waitUntil(10_000) { gone("chat-model-sheet") }
            assertEquals(4, host.reads.get())
            node("composer-field").performTextInput("existing")
            enabledNode("composer-primary").performClick()
            assertEquals("main", take(prompts).getString("sessionId"))
            assertTrue(host.writes.isEmpty())
        }
    }

    @Test fun newChatDefersCreationAndDoubleSubmitDeliversOnlyOneFirstPrompt() = withChatHost(1) { port ->
        signIn(port)
        node("directory-ready").assertExists()
        node("open-session-list").performClick()
        enabledNode("home-new-chat").performClick()
        compose.waitUntil(10_000) { gone("home-sidebar") }
        node("chat-suggest-0").assertExists()
        captureFixture("new-chat")
        node("chat-suggest-0").performScrollTo().performClick()
        node("composer-field").assert(hasText("").not())
        assertTrue(draftCreates.isEmpty())
        assertTrue(prompts.isEmpty())
        node("composer-field").performTextReplacement("new message")
        compose.waitForIdle()
        val send = checkNotNull(enabledNode("composer-primary").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { send(); send() }
        assertEquals("/root/workspace", take(draftCreates).getString("cwd"))
        val sent = take(prompts)
        assertEquals("shared", sent.getString("sessionId"))
        assertEquals("new message", sent.getJSONArray("content").getJSONObject(0).getString("text"))
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("composer-field") and hasText("new message")).fetchSemanticsNodes().isEmpty()
        }
        assertApprovalOff()
        assertTrue(prompts.isEmpty())
        assertTrue(draftCreates.isEmpty())
    }

    @Test fun aShareWaitsForConfirmationAndOnlyRetriesTheListAfterCreation() = withChatHost(1) { port ->
        signIn(port)
        node("directory-ready").assertExists()
        share("draft from another app")
        enabledNode("entry-confirm").assertExists()
        compose.activityRule.scenario.recreate()
        node("entry-preview-text").assert(hasText("draft from another app"))
        assertEquals(0, follows.get())
        assertTrue(draftCreates.isEmpty())
        assertTrue(prompts.isEmpty())
        failAfterCreate.set(true)
        val confirm = checkNotNull(enabledNode("entry-confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { confirm(); confirm() }
        val create = take(draftCreates)
        assertEquals("/root/workspace", create.getString("cwd"))
        assertFalse(create.has("sessionId"))
        node("directory-retry").assertExists()
        listStatus.set(200)
        enabledNode("entry-confirm").performClick()
        // A single retry refreshes the directory using the already returned ID.
        node("composer-field").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.EditableText, AnnotatedString("draft from another app")))
        assertTrue(prompts.isEmpty())
        assertTrue(draftCreates.isEmpty())
        assertApprovalOff()
        assertEquals(1, logins.get())
    }

    @Test fun swipingTheOverviewKeepsChildReceiptsInPlaceAndDisablesTheCoveredAction() =
        withChatHost(1, childLineage = true) { port ->
            signIn(port)
            selectMain()
            val follow = take(followStreams)
            fun receipt(child: String, summary: String): String {
                sendLogRecord(follow, "user/message", JSONObject().put("id", "notice-$child").put("role", "user")
                    .put("source", JSONObject().put("kind", "subagent-settled").put("form", "notice")
                        .put("senderSessionId", child).put("summary", summary))
                    .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", summary))
                        .put(JSONObject().put("type", "text").put("text", "Finished reviewing the workspace."))))
                return "chat_item-n$followSeq"
            }
            val summary = "The reviewer finished checking the workspace and updated the deployment checklist for the next release."
            val first = receipt("child", summary)
            val next = receipt("unrelated", "A separate review finished.")
            node("$first-recover").assertIsEnabled()
            val following = node("$next-notice")
            // Finish both incoming-row translations (30 ms stagger + 240 ms tween)
            // on the Compose clock before recording absolute positions.
            compose.mainClock.advanceTimeBy(300L)
            compose.waitForIdle()
            following.assertIsDisplayed()

            // The slide deliberately clears accessibility semantics on the covered chat.
            // Inspect its unmerged layout while the original pointer is still down.
            fun raw(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
            data class ReceiptLayout(
                val notice: Rect, val body: Rect, val button: Rect, val following: Rect, val lineEnds: List<Int>,
            )
            fun layout(covered: Boolean): ReceiptLayout {
                val button = raw("$first-recover")
                if (covered) button.assertIsNotEnabled() else button.assertIsEnabled()
                raw("$next-recover").assertDoesNotExist()
                val body = compose.onNode(hasText(summary) and hasAnyAncestor(hasTestTag("$first-notice")),
                    useUnmergedTree = true)
                val results = mutableListOf<TextLayoutResult>()
                body.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                val text = results.single()
                val ends = List(text.lineCount) { text.getLineEnd(it) }
                assertEquals(summary.length, ends.last())
                return ReceiptLayout(raw("$first-notice").fetchSemanticsNode().boundsInRoot,
                    body.fetchSemanticsNode().boundsInRoot, button.fetchSemanticsNode().boundsInRoot,
                    raw("$next-notice").fetchSemanticsNode().boundsInRoot, ends)
            }
            val before = layout(covered = false)
            assertTrue("The receipt must wrap before dragging", before.lineEnds.size > 1)
            val list = node("chat_timeline").fetchSemanticsNode().boundsInRoot
            val start = Offset(list.left + list.width * .80f, list.top + list.height * .4f)
            val screen = compose.onRoot()
            screen.performTouchInput {
                down(start)
                moveTo(start - Offset(list.width * .20f, 0f), 100L)
            }
            compose.waitForIdle()
            compose.onNodeWithTag("quick-panel").assertIsDisplayed()
            assertEquals("While dragging", before, layout(covered = true))
            screen.performTouchInput {
                moveTo(start - Offset(list.width * .63f, 0f), 250L)
                up()
            }
            node("panel-overview").assertIsSelected()
            node("overview-subagent|child").assert(hasText("child-route · private-model", substring = true))
            raw("overview-subagent|unrelated").assertDoesNotExist()
            assertEquals("With the overview open", before, layout(covered = true))
            node("quick-panel").performTouchInput { swipeRight() }
            compose.waitUntil(10_000) { gone("quick-panel") }
            assertEquals("After dismissal", before, layout(covered = false))
        }

    @Test fun mainChatUsesTheSameSwipeAndCloseGestureAsAgent() = withMainChat(1) {
        // Split the first swipe across real frames. Opening the sheet hides the
        // timeline's semantics and tells the shell to disable its left drawer.
        val list = node("chat_timeline").fetchSemanticsNode().boundsInRoot
        val start = Offset(list.left + list.width * .80f, list.top + list.height * .4f)
        val screen = compose.onRoot()
        screen.performTouchInput {
            down(start)
            moveTo(start + Offset(-list.width * .12f, list.height * .01f), 80L)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("quick-panel").assertIsDisplayed()
        screen.performTouchInput {
            moveTo(start + Offset(-list.width * .58f, list.height * .025f), 330L)
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("quick-panel").assertIsDisplayed()
        compose.onNodeWithTag("home-sidebar").assertDoesNotExist()
        node("panel-overview").assertIsSelected()
        node("panel-plugins").performClick()
        node("panel-plugins").assertIsSelected()
        node("quick-panel").performTouchInput { swipeRight() }
        compose.waitUntil(10_000) { gone("quick-panel") }
        node("composer-field").assertIsDisplayed()
    }

    @Test fun cancellingAShareDoesNotChangeAnExistingSessionOrItsDraft() = withMainChat(1) {
        node("composer-field").performTextInput("my existing draft")
        share("/new")
        node("entry-cancel").performClick()
        compose.waitUntil(10_000) { gone("entry-preview") }
        node("composer-field").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.EditableText, AnnotatedString("my existing draft")))
        assertTrue(draftCreates.isEmpty())
        assertTrue(prompts.isEmpty())
    }

    @Test fun attachmentTrayOffersFilesAndImagesWithoutSendingOrChangingSession() = withMainChat(1) {
        node("composer-plus").performClick()
        node("chat-pick-images").assertIsEnabled()
        node("chat-take-photo").assertIsEnabled()
        node("chat-pick-files").assertIsEnabled()
        node("overview-plan").assertExists()
        node("chat-picker-close").performClick()
        compose.waitUntil(10_000) { gone("chat-add-attachment") }
        node("composer-field").assertExists()
        assertTrue(prompts.isEmpty())
        workspacePublisher()
        assertWorkspaceChatUnchanged()
    }

    @Test fun invalidWorkspaceReplacementDismissesAnOpenSessionEditorAndOffersReadOnlyRetry() = withMainChat(1) {
        val publish = workspacePublisher()
        node("chat-nav-drawer").performClick()
        node("home-workspace").assertExists()
        node("home-session-main").performSemanticsAction(SemanticsActions.OnLongClick)
        val archive = checkNotNull(enabledNode("session-archive").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        publish(JSONObject().put("type", "replace").put("value", JSONObject().put("items", false)))
        // The management entry remains available for retry. The old rows and editor must retire.
        compose.waitUntil(10_000) { gone("session-cancel") && gone("home-session-main") }
        node("home-workspace").assertIsDisplayed().performClick()
        node("home-workspace-options").performScrollToNode(hasTestTag("home-manage-workspaces"))
        val manage = node("home-manage-workspaces").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("home-add-workspace").assertDoesNotExist()
        manage.performClick()
        node("workspaces-failed").assertIsDisplayed()
        compose.onNodeWithTag("workspace-manager").assertDoesNotExist()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { gone("workspaces-failed") && gone("home-sidebar") }
        assertTrue(workspaceStreams.isEmpty())
        node("workspace-retry").performClick()
        take(workspaceStreams)
        node("chat-nav-drawer").performClick()
        node("home-session-main").assertIsSelected()
        compose.runOnIdle { archive() }
        node("home-session-main").assertIsSelected().performClick()
        compose.waitUntil(10_000) { gone("home-sidebar") }
        assertTrue(workspaceCalls.isEmpty())
        assertWorkspaceChatUnchanged()
    }

    @Test fun rejectedTitleStaysEditableAndAnAcknowledgedRenameRetriesOnlyTheList() = withMainChat(1) {
        fun assertRename(args: JSONObject, title: String) {
            val request = args.optJSONObject("request")
            val trace = workspaceCalls.toString()
            assertEquals(trace, "main", request?.optString("sessionId"))
            assertEquals(trace, title, request?.optString("title"))
        }
        workspacePublisher()
        node("composer-field").performTextReplacement("still my draft")
        node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
        node("home-session-main").performSemanticsAction(SemanticsActions.OnLongClick)
        enabledNode("home-rename").performClick()
        node("session-title").performTextReplacement("Rejected title")
        val confirm = checkNotNull(enabledNode("session-rename").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        // Keep the first HTTP 404 in flight through both callbacks and the saving frame.
        val release = workspaceCalls.holdRenameRejection()
        try {
            compose.runOnIdle { confirm(); confirm() }
            assertRename(takeWorkspaceArgs("session/rename"), "Rejected title")
            node("session-rename").assertIsNotEnabled()
            node("session-title").assertIsNotEnabled()
            workspaceCalls.assertDrained("while double confirm is in flight")
        } finally {
            release.countDown()
        }
        node("session-edit-error").assertExists()
        enabledNode("session-rename").assertIsEnabled()
        node("session-title").assert(hasText("Rejected title")).assertIsEnabled()
        workspaceCalls.assertDrained("after rejected double confirm")
        // A delayed replay of the rejected payload must not satisfy the next intentional write.
        node("session-title").performTextReplacement("Saved title")
        compose.waitUntil(10_000) { gone("session-edit-error") }
        val reads = listRequests.get()
        listStatus.set(503)
        val saved = workspaceRpc("session-rename", "session/rename", JSONObject().put("title", "Saved title"))
        assertRename(saved, "Saved title")
        compose.waitUntil(10_000) { gone("session-cancel") && listRequests.get() > reads }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { gone("home-sidebar") }
        node("directory-retry").assertIsEnabled()
        workspaceCalls.assertDrained("after acknowledged rename and failed list")
        val beforeRetry = listRequests.get()
        listStatus.set(200)
        node("directory-retry").performClick()
        compose.waitUntil(10_000) { listRequests.get() > beforeRetry && gone("directory-retry") }
        node("directory-ready").assertExists()
        compose.runOnIdle { confirm() }
        compose.waitForIdle()
        workspaceCalls.assertDrained("after list retry and stale confirm")
        node("composer-field").assert(hasText("still my draft"))
        assertWorkspaceChatUnchanged()
    }

    @Test fun pinAndUnpinFollowTheHostWithoutReopeningTheSelectedChat() = withMainChat(1) {
        val publish = workspacePublisher()
        node("chat-nav-drawer").performClick()
        node("home-workspace").assertExists()
        fun editMain() {
            node("home-session-main").assertIsSelected().performSemanticsAction(SemanticsActions.OnLongClick)
            node("session-cancel").assertExists()
        }
        fun setPinned(pinned: Boolean) {
            val ids = JSONArray().apply { if (pinned) put("main") }
            writeWorkspace(
                if (pinned) "session-pin" else "session-unpin",
                if (pinned) "pinSession" else "unpinSession",
                JSONObject().put("pinnedSessionIds", ids), "sessionId" to "main",
            )
            compose.onNodeWithTag("session-cancel").assertExists()
            publish(JSONObject().put("type", "pinned").put("pinnedSessionIds", ids))
            compose.waitUntil(10_000) { gone("session-cancel") }
        }
        editMain()
        setPinned(true)
        editMain()
        setPinned(false)
        editMain()
        enabledNode("session-pin").assertExists()
        node("session-cancel").performClick()
        node("home-session-main").performClick()
        compose.waitUntil(10_000) { gone("home-sidebar") }
        assertWorkspaceChatUnchanged()
    }

    private fun workspaceListItem(tag: String): SemanticsNodeInteraction {
        node("workspace-list").performScrollToNode(hasTestTag(tag))
        return node(tag).performScrollTo().assertIsDisplayed()
    }

    private fun browseWorkspaceFolders() {
        // The row also contains an independent manual-path button, which can overlap its center.
        workspaceListItem("workspace-browse").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun openWorkspaceActions(id: String) {
        workspaceListItem("workspace-row-$id").assertIsEnabled().performClick()
        node("workspace-actions").assertIsDisplayed()
    }

    @Test fun workspacePageBackRestoresTheOpenChatAndItsUnsentDraftWithoutReplacingTheFeed() = withMainChat(1) {
        workspacePublisher()
        val lists = listRequests.get()
        node("composer-field").performTextReplacement("stay in this chat")
        openChatActions()
        enabledNode("open-workspaces").performScrollTo().performClick()
        node("workspace-manager").assertIsDisplayed()
        workspaceListItem("workspace-browse").assertIsEnabled()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { gone("workspace-manager") }
        node("composer-field").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.EditableText, AnnotatedString("stay in this chat")))
        assertTrue(prompts.isEmpty() && draftCreates.isEmpty())
        assertEquals(lists, listRequests.get())
        assertWorkspaceChatUnchanged()
    }

    @Test fun aSessionListFailureStillAllowsWorkspaceManagementAndRetriesOnlyTheList() = withChatHost(0) { port ->
        listStatus.set(503)
        signIn(port)
        node("directory-retry").assertExists()
        val publish = workspacePublisher()
        val row = JSONObject().put("workspaceId", "alpha").put("title", "Alpha")
            .put("path", "/alpha").put("sessionIds", JSONArray())
        publish(JSONObject().put("type", "upsert").put("workspace", row))
        node("open-session-list").performSemanticsAction(SemanticsActions.OnClick)
        node("home-workspace").performClick()
        node("home-workspace-options").performScrollToNode(hasTestTag("home-manage-workspaces"))
        node("home-manage-workspaces").performScrollTo().performClick()
        node("workspace-manager").assertIsDisplayed()
        node("workspaces-retry").assertIsEnabled()
        openWorkspaceActions("alpha")
        node("workspace-rename-alpha").performScrollTo().assertIsEnabled().performClick()
        node("workspace-name").performTextReplacement("Still editable")
        node("workspace-cancel").performClick()
        listStatus.set(200)
        enabledNode("workspaces-retry").performClick()
        compose.waitUntil(10_000) { listRequests.get() == 2 && gone("workspaces-retry") }
        workspaceListItem("workspace-row-alpha").assert(hasText("Alpha"))
        assertTrue(workspaceStreams.isEmpty() && workspaceCalls.isEmpty() && draftCreates.isEmpty())
        node("workspace-close").performClick()
        compose.waitUntil(10_000) { gone("workspace-manager") && gone("home-sidebar") }
    }

    @Test fun workspacePageRetriesOnlyTheFailedFeedAndResumesAfterActivityStop() = withMainChat(1) {
        val publish = workspacePublisher()
        val lists = listRequests.get()
        openChatActions()
        enabledNode("open-workspaces").performScrollTo().performClick()
        node("workspace-manager").assertIsDisplayed()
        publish(JSONObject().put("type", "replace").put("value", JSONObject().put("items", false)))
        node("workspaces-failed").assertIsDisplayed()
        compose.onNodeWithTag("workspace-manager").assertDoesNotExist()
        assertTrue(workspaceStreams.isEmpty())
        enabledNode("workspaces-retry").performScrollTo().assertIsDisplayed().performClick()
        val retry = workspacePublisher()
        val row = JSONObject().put("workspaceId", "again").put("title", "Retry folder")
            .put("path", "/project").put("sessionIds", JSONArray())
        retry(JSONObject().put("type", "upsert").put("workspace", row))
        node("workspace-count").assertIsDisplayed()
        openWorkspaceActions("again")
        enabledNode("workspace-remove-again").performScrollTo().performClick()
        val confirm = enabledNode("workspace-confirm-remove").fetchSemanticsNode()
        val oldClick = checkNotNull(confirm.config[SemanticsActions.OnClick].action)
        assertEquals(lists, listRequests.get())
        assertTrue(workspaceStreams.isEmpty() && workspaceCalls.isEmpty())

        // Only an Activity stop should replace the healthy directory, never the selected session.
        moveToBackground()
        returnToForeground()
        val resume = workspacePublisher()
        resume(JSONObject().put("type", "upsert").put("workspace", row))
        node("workspace-count").assertIsDisplayed()
        workspaceListItem("workspace-row-again").assert(hasText("Retry folder"))
        compose.onNodeWithTag("workspace-confirm-remove").assertDoesNotExist()
        compose.runOnIdle { oldClick() }
        node("workspace-close").performClick()
        compose.waitUntil(10_000) { gone("workspace-manager") }
        assertEquals(lists + 1, listRequests.get())
        assertTrue(workspaceCalls.isEmpty())
        assertWorkspaceChatUnchanged()
    }

    @Test fun workspaceNewChatWaitsForFirstSendAndUsesTheChosenFolder() = withMainChat(2) {
        val publish = workspacePublisher()
        node("composer-field").performTextReplacement("leave this in main")
        val items = JSONArray()
        repeat(22) { index ->
            items.put(JSONObject().put("workspaceId", "project-$index").put("title", "Project $index")
                .put("path", "/projects/$index").put("sessionIds", JSONArray()))
        }
        publish(JSONObject().put("type", "replace").put("value", JSONObject().put("items", items)))
        openChatActions()
        enabledNode("open-workspaces").performScrollTo().performClick()
        node("workspace-count").assertIsDisplayed()
        openWorkspaceActions("project-21")
        enabledNode("workspace-new-project-21").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(10_000) { gone("workspace-manager") && gone("workspace-actions") }
        node("new-chat-workspace").performScrollTo().assertIsDisplayed().assert(hasText("Project 21", substring = true))
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
            .performTextReplacement("start in project 21")
        assertEquals(1, follows.get())
        assertEquals(1, events.get())
        assertTrue(workspaceStreams.isEmpty() && draftCreates.isEmpty() && prompts.isEmpty())
        enabledNode("composer-primary").performClick()
        val create = take(draftCreates)
        assertEquals("project-21", create.getString("workspaceId"))
        assertFalse(create.has("cwd"))
        assertFalse(create.has("sessionId"))
        val sent = take(prompts)
        assertEquals("shared", sent.getString("sessionId"))
        assertEquals("start in project 21", sent.getJSONArray("content").getJSONObject(0).getString("text"))
        assertApprovalOff()
        assertTrue(workspaceStreams.isEmpty() && draftCreates.isEmpty() && prompts.isEmpty())
    }

    @Test fun manageWorkspacesUsesLiveRowsAndConfirmsRemovalWithoutEndingTheChat() = withMainChat(1) {
        val publish = workspacePublisher()
        fun row(id: String, title: String) = JSONObject().put("workspaceId", id).put("title", title)
            .put("path", "/root/workspace/$id").put("sessionIds", JSONArray().apply { if (id == "alpha") put("main") })
        // Newly registered workspaces enter at the front of this existing stream.
        publish(JSONObject().put("type", "upsert").put("workspace", row("beta", "Second")))
        publish(JSONObject().put("type", "upsert").put("workspace", row("alpha", "First")))
        openChatActions()
        enabledNode("open-workspaces").performScrollTo().performClick()
        node("workspace-manager").assertExists()
        node("workspace-count").assertIsDisplayed()
        openWorkspaceActions("alpha")
        enabledNode("workspace-rename-alpha").performScrollTo().performClick()
        node("workspace-name").performTextReplacement("Renamed")
        val renamed = row("alpha", "Renamed")
        writeWorkspace("workspace-confirm-rename", "rename", JSONObject().put("workspace", renamed),
            "workspaceId" to "alpha", "title" to "Renamed")
        publish(JSONObject().put("type", "upsert").put("workspace", renamed))
        compose.waitUntil(10_000) { gone("workspace-confirm-rename") }
        workspaceListItem("workspace-row-alpha").assert(hasText("Renamed"))
        workspaceListItem("workspace-up-alpha").assertIsNotEnabled()
        val order = JSONArray().put("beta").put("alpha")
        // Moving the first of two rows to the end omits the beforeWorkspaceId field.
        writeWorkspace("workspace-down-alpha", "insertBefore", JSONObject().put("workspaceIds", order),
            "workspaceId" to "alpha")
        publish(JSONObject().put("type", "order").put("workspaceIds", order))
        compose.waitUntil(10_000) {
            runCatching {
                compose.onNodeWithTag("workspace-list")
                    .performScrollToNode(hasTestTag("workspace-up-alpha") and isEnabled())
            }.isSuccess
        }
        workspaceListItem("workspace-down-alpha").assertIsNotEnabled()

        openWorkspaceActions("alpha")
        enabledNode("workspace-remove-alpha").performScrollTo().performClick()
        node("workspace-confirm-remove").assertExists()
        node("workspace-cancel").performClick()
        compose.waitUntil(10_000) { gone("workspace-confirm-remove") }
        assertTrue(workspaceCalls.isEmpty())
        openWorkspaceActions("alpha")
        enabledNode("workspace-remove-alpha").performScrollTo().performClick()
        writeWorkspace("workspace-confirm-remove", "delete", JSONObject().put("deleted", true),
            "workspaceId" to "alpha")
        publish(JSONObject().put("type", "remove").put("workspaceId", "alpha"))
        compose.waitUntil(10_000) { gone("workspace-confirm-remove") && gone("workspace-row-alpha") }
        workspaceListItem("workspace-down-beta").assertIsNotEnabled()
        workspaceListItem("workspace-up-beta").assertIsNotEnabled()
        // A new access baseline must retire even a confirmation for an identical workspace.
        openWorkspaceActions("beta")
        enabledNode("workspace-remove-beta").performScrollTo().performClick()
        val confirm = enabledNode("workspace-confirm-remove").fetchSemanticsNode()
        val staleClick = checkNotNull(confirm.config[SemanticsActions.OnClick].action)
        val replacement = JSONObject().put("items", JSONArray().put(row("beta", "Second")))
        publish(JSONObject().put("type", "replace").put("value", replacement))
        compose.waitUntil(10_000) { gone("workspace-confirm-remove") && gone("workspace-actions") }
        // The page stays on the new baseline. The previous confirmation cannot affect it.
        workspaceListItem("workspace-row-beta").assert(hasText("Second"))
        openWorkspaceActions("beta")
        enabledNode("workspace-remove-beta").performScrollTo().performClick()
        enabledNode("workspace-confirm-remove").assertIsDisplayed()
        compose.runOnIdle { staleClick() }
        compose.waitForIdle()
        node("workspace-confirm-remove").assertIsEnabled()
        assertTrue(workspaceCalls.isEmpty())
        node("workspace-cancel").performClick()
        compose.waitUntil(10_000) { gone("workspace-confirm-remove") }
        node("workspace-close").performClick()
        compose.waitUntil(10_000) { gone("workspace-manager") }
        assertWorkspaceChatUnchanged()
    }

    @Test fun pickingTheHostHomeRegistersTheFolderAndFiltersTheDrawerAfterConfirmation() = withMainChat(1) {
        val publish = workspacePublisher()
        openChatActions()
        enabledNode("open-workspaces").performScrollTo().performClick()
        val home = "/Host Home"
        val crumbs = JSONArray().put(JSONObject().put("name", "/").put("path", "/"))
            .put(JSONObject().put("name", "Host Home").put("path", home))
        val listing = JSONObject().put("path", home).put("home", home).put("crumbs", crumbs)
            .put("entries", JSONArray())
        browseWorkspaceFolders()
        val args = workspaceRpc("folder-location-home", "directoryPicker/list", listing)
        assertEquals("The first listing must omit the path", 0, args.length())
        node("folder-path").assertTextEquals(home)

        val added = JSONObject().put("workspaceId", "picked").put("path", home)
            .put("title", "Picked folder").put("sessionIds", JSONArray())
        writeWorkspace("folder-pick", "create", JSONObject().put("workspace", added).put("created", true),
            "path" to home)
        compose.onNodeWithTag("folder-picker").assertExists()
        publish(JSONObject().put("type", "upsert").put("workspace", added))
        node("workspace-manager").assertExists()
        compose.onNodeWithTag("folder-picker").assertDoesNotExist()
        openWorkspaceActions("picked")
        enabledNode("workspace-rename-picked").assertExists()
        // The actions sheet owns a separate window. Dispatch to that window first,
        // without sending Back directly to the activity hosting the workspace page.
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitUntil(10_000) { gone("workspace-actions") }
        node("workspace-manager").assertIsDisplayed()
        workspaceListItem("workspace-row-picked").assert(hasText("Picked folder"))
        node("workspace-close").assertIsDisplayed().performClick()
        compose.waitUntil(10_000) { gone("workspace-manager") }

        // An existing chat is not moved into a newly registered folder.
        node("chat-nav-drawer").performClick()
        node("home-workspace").assert(hasText("Picked folder"))
        compose.onNodeWithTag("home-session-main").assertDoesNotExist()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { gone("home-sidebar") }
        assertWorkspaceChatUnchanged()
    }

    private fun openChatActions() {
        node("chat-title-pill").assertExists()
        if (gone("chat-screen")) {
            node("open-session-list").performSemanticsAction(SemanticsActions.OnClick)
            node("home-features").performClick()
        } else {
            node("chat-title-pill").performClick()
            node("session-detail").assertExists()
        }
        node("chat-more").performClick()
    }

    @Test fun dormantDshSeatCreatesOnSendAndShowsOnlyItsOwnPrivateExchange() {
        hiveEnabled.set(true)
        withMainChat(3) {
            assertEquals("main", take(selectedSessions))
            take(followStreams)
            node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
            node("home-host").performClick()
            node("switcher-hive").performClick()
            node("hive-room-list").performScrollTo().assertIsDisplayed()
            node("hive-room-item:r").performClick()
            node("hive-members-key").performClick()
            node("hive-side-seat-empty").performScrollTo().performClick()
            node("chat-nav-back").assertExists()
            node("composer-field").performTextReplacement("private question")
            assertTrue(draftCreates.isEmpty())
            enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
            take(draftCreates)
            assertEquals("shared", take(selectedSessions))
            val sent = take(prompts)
            assertEquals("shared", sent.getString("sessionId"))
            val follow = take(followStreams)
            fun message(role: String, text: String) = JSONObject()
                .put("role", role).put("id", "$role-1")
                .put("source", JSONObject().put("kind", if (role == "user") "user" else "model")
                    .put("rpcId", sent.getString("requestId")))
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            sendLogRecord(follow, "user/message", message("user", "private question"))
            startTurn(follow, 1)
            sendLogRecord(follow, "assistant/message", JSONObject().put("turn", 1).put("step", 1)
                .put("message", message("assistant", "private answer")))
            endTurn(follow, 1, completedReason())
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("private answer", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
            node("chat-nav-back").performClick()
            node("hive-room-timeline").assertExists()
            compose.onNodeWithText("private question", substring = true).assertExists()
            compose.onNodeWithText("private answer", substring = true).assertExists()
            node("hive-room-back").performClick()
            node("hive-home").assertIsDisplayed()
            compose.waitUntil(10_000) { gone("hive-room-timeline") }
            // The private draft previously focused the IME. Dispatch the navigation
            // event to the activity once the room has actually left composition.
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(10_000) { gone("hive-home") }
            node("home-sidebar").assertIsDisplayed()
            assertEquals("shared", take(selectedSessions))
            // A freshly sent conversation can be below the fold on small screens.
            compose.waitUntil(10_000) {
                runCatching {
                    compose.onNodeWithTag("home-list").performScrollToNode(hasTestTag("home-session-shared"))
                }.isSuccess
            }
            node("home-session-shared").assertIsSelected()
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
            compose.waitUntil(10_000) { gone("home-sidebar") }
        }
    }

    @Test fun dshSeatOpensOnlyItsMainConversationAndPopsBackToTheRoom() {
        hiveEnabled.set(true)
        withMainChat(3) {
            assertEquals("main", take(selectedSessions))
            node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
            node("home-host").performClick()
            node("switcher-hive").performClick()
            node("hive-room-list").performScrollTo().assertIsDisplayed()
            node("hive-room-item:r").assertIsDisplayed().performClick()
            node("hive-room-timeline").assertExists()
            node("hive-members-key").performClick()
            node("hive-side-to-s").performScrollTo().performClick()
            node("hive-recipient-clear").assertExists()
            node("hive-room-composer-input").performTextInput("directed draft")
            node("hive-members-key").performClick()
            node("hive-side-seat-s").performScrollTo().performClick()
            node("chat-nav-back").assertExists()
            assertEquals("member", take(selectedSessions))
            node("chat-nav-back").performClick()
            node("hive-room-timeline").assertExists()
            node("hive-recipient-clear").assertExists()
            node("hive-room-composer-input").assertTextContains("directed draft")
            node("hive-room-back").performClick()
            node("hive-home").assertExists()
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
            // The host sheet was presented over the drawer. Dismissing Hive
            // returns to that drawer, where the selected conversation changed.
            node("home-session-member").assertIsSelected()
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
            compose.waitUntil(10_000) { gone("home-sidebar") }
            node("composer-field").assertIsDisplayed()
            assertEquals("member", take(selectedSessions))
            assertTrue(prompts.isEmpty())
        }
    }

    private fun withAgentPickerPrefs(host: AgentPickerHost, body: (android.content.SharedPreferences, String) -> Unit) {
        val prefs = compose.activity.application.getSharedPreferences("FlutterSharedPreferences", 0)
        val engine = "flutter.agent_backend.local.engine-" + host.hostId
        val known = "flutter.agent_known.local.engine-" + host.hostId
        val drafts = "flutter.chat_drafts_v2.local:engine-" + host.hostId
        val saved = listOf(engine, known, drafts).associateWith { prefs.getString(it, null) }
        try {
            check(prefs.edit().remove(engine).remove(drafts)
                .putString(known, """[{"id":"claude","label":"Cached Claude"}]""").commit())
            body(prefs, engine)
        } finally {
            val editor = prefs.edit()
            saved.forEach { (key, value) -> editor.putString(key, value) }
            check(editor.commit())
        }
    }

    private fun pickMissingAgent(host: AgentPickerHost): SemanticsNodeInteraction {
        val refreshes = host.calls.count { it.optString("op") == "list" && it.optBoolean("refresh") }
        node("switcher-dsh").assertIsSelected()
        enabledNode("switcher-agent-claude").assert(hasText("Fixture Claude")).assertIsNotSelected()
            .performScrollTo().assertIsDisplayed().performClick()
        node("agent-login-page").assertIsDisplayed()
        assertEquals("claude", take(host.status).getString("backend"))
        assertTrue(host.calls.count { it.optString("op") == "list" && it.optBoolean("refresh") } > refreshes)
        val tag = "agent-sign-in-use-anyway"
        compose.waitUntil(10_000) {
            runCatching {
                compose.onNode(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag("agent-login-page")))
                    .performScrollToNode(hasTestTag(tag))
            }.isSuccess
        }
        return enabledNode(tag).performScrollTo().assertIsDisplayed()
    }

    @QueueComposeEffects
    @Test fun choosingAnInstalledAgentFromTheDraftOpensItsListWithoutCreatingOrAttaching() {
        val host = AgentPickerHost("browseFixture")
        withAgentPickerPrefs(host) { prefs, engine ->
            withChatHost(0, agents = host) { port ->
                signIn(port)
                node("directory-ready").assertExists()
                scrollAndClick("new-chat-engine", requireEnabled = true)
                scrollAndClick("switcher-agent-codex", requireEnabled = true)
                node("agent-list").assertExists()
                node("open-session-list").performSemanticsAction(SemanticsActions.OnClick)
                node("home-engine-codex").assertIsSelected()
                node("home-agent-session-fixture-saved").assertExists()
                compose.waitUntil(10_000) { prefs.getString(engine, null) == "codex" }
                assertTrue(host.opens.isEmpty() && host.watches.isEmpty())
                node("home-engine-dsh").performClick()
                if (!gone("home-sidebar")) {
                    compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    compose.waitUntil(10_000) { gone("home-sidebar") }
                }
                node("new-chat-engine").assertExists()
            }
        }
    }

    @Test fun liveEnginePickRequiresCurrentLoginConsentAndReturnsToTheUnsentDshDraft() {
        val host = AgentPickerHost()
        val draft = "keep in DSH only"
        fun assertDraft(text: String) {
            node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text)))
        }
        fun swipeAgentBody(right: Boolean) {
            // Start inside the embedded chat, clear of the screen edges, header and composer.
            node("chat-welcome").assertIsDisplayed().performTouchInput {
                val left = Offset(width * .16f, height * .16f)
                val rightEdge = Offset(width * .84f, height * .16f)
                if (right) swipe(left, rightEdge, durationMillis = 350L) else swipe(rightEdge, left, durationMillis = 350L)
            }
        }
        fun openHostPicker() {
            if (gone("home-sidebar")) node("open-session-list").performSemanticsAction(SemanticsActions.OnClick)
            node("home-host").performClick()
            enabledNode("switcher-agents").performScrollTo().performClick()
        }
        withAgentPickerPrefs(host) { prefs, engine ->
            withChatHost(0, agents = host) { port ->
                signIn(port)
                node("directory-ready").assertExists()
                node("composer-field").performTextReplacement(draft)
                enabledNode("new-chat-engine").performScrollTo().assertIsDisplayed().performClick()
                node("chat-engine-sheet").assertIsDisplayed()
                val stale = checkNotNull(pickMissingAgent(host).fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.waitUntil(10_000) { gone("agent-login-page") && gone("chat-engine-sheet") }
                node("new-chat-engine").assertExists()
                assertDraft(draft)
                assertFalse(prefs.contains(engine))
                assertTrue(host.opens.isEmpty() && host.watches.isEmpty())

                openHostPicker()
                val use = checkNotNull(pickMissingAgent(host).fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                compose.runOnIdle { stale() }
                compose.waitForIdle()
                node("agent-sign-in-use-anyway").assertIsEnabled()
                assertFalse(prefs.contains(engine))
                assertTrue(host.opens.isEmpty() && host.watches.isEmpty())
                compose.runOnIdle { use(); use() }
                val opened = take(host.opens)
                assertEquals("claude", opened.getString("backend"))
                assertEquals("create", opened.getJSONObject("target").getString("kind"))
                assertFalse(opened.getJSONObject("target").has("sessionId"))
                assertEquals(host.key, take(host.watches))
                node("agent-workspace").assertExists()
                assertDraft("")
                compose.waitUntil(10_000) { prefs.getString(engine, null) == "claude" }

                compose.waitUntil(10_000) { gone("home-sidebar") }
                swipeAgentBody(right = false)
                node("agent-quick-panel").assertIsDisplayed()
                node("agent-pane-history").assertIsDisplayed()
                compose.onNodeWithTag("quick-panel").assertDoesNotExist()
                compose.onNodeWithTag("chat-side-panel").assertDoesNotExist()
                compose.onNodeWithTag("home-sidebar").assertDoesNotExist()
                node("agent-quick-panel").performTouchInput { swipeRight() }
                compose.waitUntil(10_000) { gone("agent-quick-panel") && gone("agent-pane-history") }
                compose.onNodeWithTag("home-sidebar").assertDoesNotExist()

                swipeAgentBody(right = true)
                node("home-sidebar").assertIsDisplayed()
                node("home-agent-session-fixture-saved").assertIsDisplayed().assert(hasText("Saved Claude chat")).assertIsNotSelected()
                compose.onNodeWithTag("home-session-main").assertDoesNotExist()
                compose.onNodeWithTag("agent-quick-panel").assertDoesNotExist()
                val history = host.calls.single { it.optString("op") == "sessions" }
                assertEquals("claude", history.getString("backend"))
                assertFalse(history.has("cwd"))
                node("home-agent-session-fixture-session").assertIsDisplayed().assertIsSelected()
                    .assert(hasText("Controlled chat")).performClick()
                compose.waitUntil(10_000) { gone("home-sidebar") }
                assertDraft("")
                assertTrue(host.opens.isEmpty() && host.watches.isEmpty())

                // Exercise the actual embedded route, not a standalone AgentScreen supplied with a test picker.
                // A plain /status must open this Agent's details and never reach the host as a prompt.
                node("composer-field").performTextReplacement("/status")
                node("composer-candidates").assertIsDisplayed()
                enabledNode("composer-primary").performClick()
                node("agent-details").assertIsDisplayed()
                node("agent-pane-close").performClick()
                compose.waitUntil(10_000) { gone("agent-details") && gone("composer-candidates") }
                assertDraft("")
                assertTrue(host.calls.none { it.optString("op") == "submit" || it.has("text") })
                assertTrue(host.opens.isEmpty() && host.watches.isEmpty())

                openHostPicker()
                enabledNode("switcher-agent-claude").assertIsSelected()
                enabledNode("switcher-dsh").assertIsNotSelected().performScrollTo().assertIsDisplayed().performClick()
                compose.waitUntil(10_000) { gone("host-switcher") && !prefs.contains(engine) }
                if (!gone("home-sidebar")) {
                    compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    compose.waitUntil(10_000) { gone("home-sidebar") }
                }
                node("new-chat-engine").assertExists()
                assertDraft(draft)
                // Open the drawer explicitly via its top-bar button. System Back at the
                // embedded Agent conversation root delegates to the host/OS instead of opening the drawer.
                enabledNode("new-chat-engine").performScrollTo().performClick()
                pickMissingAgent(host).performClick()
                assertEquals("claude", take(host.opens).getString("backend"))
                assertEquals(host.key, take(host.watches))
                node("agent-workspace").assertExists()
                node("open-session-list").performSemanticsAction(SemanticsActions.OnClick)
                node("home-engine-claude").assertIsSelected()
                node("home-engine-codex").performClick()
                node("home-engine-codex").assertIsSelected()
                node("home-agent-session-fixture-saved").assertExists()
                assertTrue(host.opens.isEmpty() && host.watches.isEmpty())
                node("home-engine-dsh").performClick()
                compose.waitUntil(10_000) { !prefs.contains(engine) }
                if (!gone("home-sidebar")) {
                    compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    compose.waitUntil(10_000) { gone("home-sidebar") }
                }
                node("new-chat-engine").assertIsDisplayed()
                assertDraft(draft)
                node("composer-field").performTextClearance()
            }
            assertTrue(host.opens.isEmpty() && host.watches.isEmpty())
            assertTrue(host.calls.none { it.optString("op") == "submit" || it.has("text") ||
                (it.optString("op") == "auth" && it.optString("action") != "status") })
        }
    }

    private fun openEmbeddedAgent(host: AgentPickerHost, port: Int) {
        signIn(port)
        node("directory-ready").assertExists()
        enabledNode("new-chat-engine").performScrollTo().performClick()
        pickMissingAgent(host).performClick()
        assertEquals("claude", take(host.opens).getString("backend"))
        assertEquals(host.key, take(host.watches))
        node("agent-workspace").assertExists()
    }

    @Test fun embeddedAgentPickerOpensModelAndSettingsAndInsertsReviewWithoutSending() {
        val host = AgentPickerHost("slashFixture", JSONArray()
            .put(JSONObject().put("name", "review").put("argumentHint", "<PR>")))
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        fun enter(command: String) {
            node("composer-field").performTextReplacement(command)
            node("composer-candidates").assertIsDisplayed()
            enabledNode("composer-primary").performClick()
        }
        withAgentPickerPrefs(host) { _, _ ->
            withChatHost(0, agents = host) { port ->
                openEmbeddedAgent(host, port)
                enter("/model")
                node("agent-controls-dialog").assertIsDisplayed()
                node("agent-model-fixture-a").assertIsSelected()
                device.pressBack()
                compose.waitUntil(10_000) { gone("agent-controls-dialog") }

                enter("/settings")
                node("agent-inventory").assertIsDisplayed()
                node("agent-inventory-settings").performScrollTo().assertIsDisplayed()
                assertTrue(host.calls.any { it.optString("op") == "inventory" && it.optString("key") == host.key })
                compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                compose.waitUntil(10_000) { gone("agent-inventory") }

                // Tap the AndroidView candidate itself. A command requiring an argument must
                // restore editor focus and remain editable, never send the incomplete command.
                node("composer-field").performTextReplacement("/rev")
                node("composer-candidates").assertIsDisplayed()
                checkNotNull(device.wait(Until.findObject(By.descStartsWith("/review")), 5_000L)).click()
                compose.waitUntil(10_000) {
                    compose.onAllNodes(hasTestTag("composer-field") and hasText("/review ")).fetchSemanticsNodes().isNotEmpty()
                }
                node("composer-field").assertIsFocused()
                node("composer-candidates").assertIsDisplayed()
                node("composer-field").performTextInput("17")
                compose.waitUntil(10_000) { gone("composer-candidates") }
                node("composer-field").assert(SemanticsMatcher.expectValue(
                    SemanticsProperties.EditableText, AnnotatedString("/review 17")))
                node("composer-field").performTextClearance()
            }
            assertTrue(host.calls.none { it.optString("op") == "submit" || it.has("text") })
            assertTrue(host.opens.isEmpty() && host.watches.isEmpty())
        }
    }

    @Test fun embeddedAgentDoesNotSendASimilarCommandAfterLiveWithdrawal() {
        val host = AgentPickerHost("retiredFixture", JSONArray().put(JSONObject().put("name", "rev")))
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        withAgentPickerPrefs(host) { _, _ ->
            withChatHost(0, agents = host) { port ->
                openEmbeddedAgent(host, port)
                node("composer-field").performTextReplacement("/rev")
                node("composer-candidates").assertIsDisplayed()
                checkNotNull(device.wait(Until.findObject(By.descStartsWith("/rev")), 5_000L))
                val (socket, stream) = take(host.streams)
                fun reads() = host.calls.count { it.optString("op") == "commands" && it.optString("key") == host.key }
                val previous = reads()
                host.commands = JSONArray().put(JSONObject().put("name", "review"))
                val changed = JSONObject().put("op", "events").put("key", host.key)
                    .put("events", JSONArray().put(JSONObject().put("type", "commands.changed")))
                assertTrue(socket.send(JSONObject().put("type", "item").put("streamId", stream)
                    .put("value", changed).toString()))

                // Pump Compose frames through both the watch callback and AndroidView update.
                // Blocking here in UiDevice.wait can leave the old row on screen for the whole timeout.
                compose.waitUntil(10_000) { reads() > previous }
                compose.waitUntil(10_000) { device.hasObject(By.descStartsWith("/review")) }
                // The replacement is visible and would be executable, but was never selected.
                enabledNode("composer-primary").performClick()
                node("agent-command-error").assertIsDisplayed()
                node("composer-field").assert(SemanticsMatcher.expectValue(
                    SemanticsProperties.EditableText, AnnotatedString("/rev")))
                node("composer-field").performTextClearance()
            }
            assertTrue(host.calls.none { it.optString("op") == "submit" || it.has("text") })
            assertTrue(host.opens.isEmpty() && host.watches.isEmpty())
        }
    }

    @Test fun hostPillShowsHiveAgentChoiceAndManagementBeforeRemoteDirectory() = withMainChat(2) {
        val previous = take(followStreams)
        val events = take(eventStreams)
        assertSame(previous.first, events.first)
        node("composer-field").performTextInput("hold draft")
        node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
        node("home-host").performClick()
        node("switcher-hive").assertIsDisplayed()
        compose.onNodeWithTag("remote-hosts").assertDoesNotExist()
        node("switcher-agents").performScrollTo().performClick()
        node("switcher-dsh").performScrollTo().assertIsDisplayed()
        node("switcher-local").performScrollTo().performClick()
        compose.waitUntil(10_000) { gone("host-switcher") }
        node("home-session-main").assertIsSelected()
        node("home-host").performClick()
        assertEquals(1, follows.get())
        node("switcher-manage").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            previous.first in closedSockets || (previous.second in cancels && events.second in cancels)
        }
        assertEquals(1, follows.get())
        node("remote-hosts").assertExists()
        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        node("composer-field").assert(hasText("hold draft"))
        assertSame(take(eventStreams).first, take(followStreams).first)
        if (!gone("home-sidebar")) {
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(10_000) { gone("home-sidebar") }
        }
        assertTrue(prompts.isEmpty())
    }

    @Test fun drawerSearchCancelReturnsToListAndSelectingTheSameChatClosesIt() = withMainChat(3) {
        node("composer-field").performTextInput("keep search draft")
        node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
        node("home-library").performClick()
        node("session-library-prompt").assertIsDisplayed()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { gone("session-library") }
        node("home-session-main").assertIsSelected()
        node("home-library").performClick()
        node("session-library-search").performTextInput("needle")
        node("session-library-row:main").performClick()
        compose.waitUntil(10_000) { gone("session-library") && gone("home-sidebar") }
        node("composer-field").assert(hasText("keep search draft"))
        assertTrue(prompts.isEmpty())
    }

    @Test fun catalogueSearchBackKeepsTheListButChoosingTheCurrentChatRevealsItsDraft() = withMainChat(3) {
        fun openSearch(wasScrolled: Boolean = false): Boolean {
            val catalogue = compose.onNodeWithTag("all-features")
            val list = compose.onNodeWithTag("feature-list")
            val search = compose.onNodeWithTag("feature-search")
            fun isScrolled(): Boolean {
                val range = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                return compose.runOnIdle { range.value() > 0f }
            }
            compose.waitUntil(15_000) {
                gone("session-library") && catalogue.isDisplayed() && list.isDisplayed()
            }
            // Check before scrolling: the IME can change which rows are composed on return.
            if (wasScrolled) assertTrue("Catalogue returned to the top after search", isScrolled())
            if (gone("feature-search")) list.performScrollToNode(hasTestTag("feature-search"))
            search.performScrollTo()
            compose.waitUntil(10_000) { search.isDisplayed() }
            val scrolled = isScrolled()
            search.assertIsDisplayed().assertIsEnabled().performClick()
            compose.waitUntil(10_000) { gone("all-features") && compose.onNodeWithTag("session-library").isDisplayed() }
            return scrolled
        }
        node("composer-field").performTextInput("keep catalogue draft")
        node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
        node("home-features").performClick()
        val wasScrolled = openSearch()
        node("session-library-prompt").assertIsDisplayed()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        openSearch(wasScrolled)
        node("session-library-search").performTextInput("needle")
        node("session-library-row:main").performClick()
        compose.waitUntil(10_000) { gone("session-library") && gone("all-features") }
        node("composer-field").assert(hasText("keep catalogue draft"))
        assertTrue(prompts.isEmpty())
    }

    @Test fun drawerSettingsReturnsToTheConversationWithBothBackControls() = withMainChat(3) {
        node("composer-field").performTextInput("keep settings draft")
        repeat(2) { visit ->
            node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
            node("home-settings").performClick()
            node("settings-search").assertExists()
            if (visit == 0) {
                // Exercise activity Back after settings opens. A raw key event can
                // be consumed by the IME left over from typing the draft.
                compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            } else {
                compose.onNode(hasContentDescription(strings.commonBack) and hasAnyAncestor(hasTestTag("settings-home")))
                    .performClick()
            }
            compose.waitUntil(10_000) { gone("settings-home") }
            node("composer-field").assert(hasText("keep settings draft"))
        }
        assertTrue(prompts.isEmpty())
    }

    @Test fun settingsChildrenReturnToTheSearchAndTheHubBeforeTheChat() = withMainChat(2) {
        val previous = take(followStreams)
        val events = take(eventStreams)
        assertSame(previous.first, events.first)
        node("composer-field").performTextInput("keep the route")
        node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
        node("home-features").performClick()
        node("feature-list").performScrollToNode(hasTestTag("all-settings"))
        node("all-settings").performScrollTo().performClick()
        node("settings-query").performTextInput("Remote host")
        compose.waitUntil(10_000) {
            previous.first in closedSockets || (previous.second in cancels && events.second in cancels)
        }
        assertEquals(1, follows.get())
        node("result-Remote").performScrollTo().performClick()
        node("remote-hosts").assertExists()
        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        node("settings-query").assert(hasText("Remote host"))
        node("result-Remote").performScrollTo().performClick()
        node("remote-hosts").assertExists()
        fun systemBack() = compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        systemBack()
        node("settings-query").assert(hasText("Remote host"))
        node("settings-clear").performClick()
        node("settings-query").performTextInput("Conversation backups")
        node("result-Remote/sessionBackup").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onNodeWithTag("remote-session-backup").isDisplayed() }
        systemBack()
        node("settings-query").assert(hasText("Conversation backups"))
        systemBack()
        node("settings-search").assertExists()
        systemBack()
        node("all-settings").assertIsDisplayed()
        node("all-features").assertExists()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitUntil(10_000) { gone("all-features") }
        node("composer-field").assert(hasText("keep the route"))
        assertSame(take(eventStreams).first, take(followStreams).first)
        assertTrue(prompts.isEmpty())
    }

    @Test fun topLineOpensVisitCalendarAndReturnsToTheSameDrawerWithoutPrompting() = withMainChat(1) {
        node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
        node("home-calendar").performClick()
        node("visit-calendar").assertExists()
        node("visit-heatmap").assertExists()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitUntil(10_000) { gone("visit-calendar") }
        node("home-session-main").assertIsSelected()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(10_000) { gone("home-sidebar") }
        assertTrue(prompts.isEmpty())
    }

    @Test fun catalogueReturnsToTheOriginalDraftWithoutCreatingAChat() = withChatHost(0) { port ->
        signIn(port)
        node("directory-ready").assertExists()
        node("composer-field").performTextReplacement("keep my question")
        node("open-session-list").performSemanticsAction(SemanticsActions.OnClick)
        node("home-features").performClick()
        node("feature-session-detail").assertIsNotEnabled()
        node("feature-conversation").assertIsEnabled().performClick()
        compose.waitUntil(10_000) { gone("all-features") }
        node("composer-field").assert(hasText("keep my question"))
        assertTrue(prompts.isEmpty() && draftCreates.isEmpty())
    }

    @Test fun androidCatalogueKeepsItsPlaceOnReturnAndExplicitEditorActionsPopIt() = withMainChat(1) {
        node("composer-field").performTextInput("before opening features")
        node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
        node("home-features").performClick()
        node("feature-conversation").assertIsEnabled()
        node("feature-session-detail").performScrollTo().performClick()
        node("session-detail").assertExists()
        node("detail-back").performClick()
        node("feature-list").performScrollToNode(hasTestTag("feature-voice-input-web"))
        node("feature-voice-input-web").performScrollTo().assertHasClickAction()
        node("feature-voice-input").performScrollTo().performClick()
        compose.waitUntil(10_000) { gone("all-features") }
        node("composer-field").assert(hasText("before opening features"))
        assertTrue(prompts.isEmpty())
    }

    @Test fun scheduleClockUsesOnlyTheVisibleConversationAndKeepsItsDraftAndReader() {
        withSchedule.set(true)
        withMainChat(1) {
            node("composer-field").performTextInput("keep this draft")
            node("chat-schedule").performClick()
            compose.onNodeWithText("foreign schedule").assertDoesNotExist()
            assertTrue(prompts.isEmpty())
            node("schedule-run-now").performScrollTo().performClick()
            val sent = take(prompts)
            assertEquals("main", sent.getString("sessionId"))
            assertEquals("run fixture", sent.getJSONArray("content").getJSONObject(0).getString("text"))
            compose.waitUntil(10_000) { gone("schedule-run-now") }
            node("composer-field").assert(hasText("keep this draft"))
            assertEquals(1, follows.get())
            assertEquals(1, events.get())
            assertTrue(prompts.isEmpty())
        }
    }

    @Test fun headerNewChatPreservesTheOldDraftWithoutCreatingOrSending() = withMainChat(2) {
        val previous = take(followStreams)
        val events = take(eventStreams)
        assertSame(previous.first, events.first)
        node("composer-field").performTextInput("keep old text")
        node("chat-new-chat").performSemanticsAction(SemanticsActions.OnClick)
        node("chat-welcome").assertExists()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("chat-model-picker") and hasContentDescription("V4 Pro", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.waitUntil(10_000) {
            previous.first in closedSockets || (previous.second in cancels && events.second in cancels)
        }
        assertEquals(1, follows.get())
        selectMain()
        val reopened = take(followStreams)
        assertSame(take(eventStreams).first, reopened.first)
        org.junit.Assert.assertNotSame(previous.first, reopened.first)
        node("composer-field").assert(hasText("keep old text"))
        assertTrue(draftCreates.isEmpty())
        assertTrue(prompts.isEmpty())
    }

    @Test fun savingTheFirstDraftDoesNotCreateOrSendAndSurvivesStartingAnotherChat() = withMainChat(2) {
        node("chat-new-chat").performSemanticsAction(SemanticsActions.OnClick)
        node("chat-welcome").assertExists()
        node("composer-field").performTextReplacement("keep for later")
        enabledNode("chat-hold").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        node("chat-held").assertIsDisplayed()
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        assertEquals(1, follows.get())
        assertTrue(draftCreates.isEmpty() && prompts.isEmpty())
        node("composer-field").performTextReplacement("send this instead")
        node("chat-held").performSemanticsAction(SemanticsActions.OnClick)
        node("chat-held-restore-0").assertIsNotEnabled()
        compose.onNodeWithTag("chat-check-delivery").assertDoesNotExist()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitUntil(10_000) { gone("chat-held-restore-0") }
        node("composer-field").assert(hasText("send this instead"))
        enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
        take(draftCreates)
        val sent = take(prompts)
        assertEquals("shared", sent.getString("sessionId"))
        assertEquals("send this instead", sent.getJSONArray("content").getJSONObject(0).getString("text"))
        compose.waitUntil(10_000) { gone("chat-held") && gone("chat-hold") }
        node("chat-new-chat").performSemanticsAction(SemanticsActions.OnClick)
        node("chat-welcome").assertExists()
        node("chat-held").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-held-restore-0").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(10_000) { gone("chat-held") }
        node("composer-field").assert(hasText("keep for later"))
        assertTrue(draftCreates.isEmpty() && prompts.isEmpty() && queueUpdates.isEmpty())
    }

    @Test fun plainTextAnswersTheOnlyQuestionThroughItsOriginalTicket() = withMainChat(1) {
        val stream = take(eventStreams)
        val request = JSONObject().put("type", "waterfall").put("eventId", "answer-from-field")
            .put("agentId", "main").put("event", "user-questions/request")
            .put("request", JSONObject().put("questions", JSONArray().put(
                JSONObject().put("id", "where").put("question", "Which folder?").put("options", JSONArray()))))
        assertTrue(stream.first.send(JSONObject().put("type", "item")
            .put("streamId", stream.second).put("value", request).toString()))
        node("composer-mode").assertExists()
        node("composer-field").performTextInput("  docs  ")
        enabledNode("composer-primary").performClick()
        val reply = take(decisions)
        assertEquals("answer-from-field", reply.getString("eventId"))
        val answer = reply.getJSONObject("outcome").getJSONObject("value").getJSONArray("answers").getJSONObject(0)
        assertEquals("where", answer.getString("id"))
        assertEquals("docs", answer.getString("custom"))
        compose.waitUntil(10_000) { gone("composer-mode") }
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        assertTrue(prompts.isEmpty())
        assertEquals(1, decisionCount.get())
    }

    @Test fun titleOpensTrajectoryAndTabsWithoutReplacingTheEditorOrSubscription() = withMainChat(1) {
        val follow = take(followStreams)
        fun message(role: String, source: String, text: String) = JSONObject()
            .put("role", role).put("id", "$role-1").put("source", JSONObject().put("kind", source))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
        val question = "Which files changed?"
        val answer = "I updated the README and added a test."
        sendLogRecord(follow, "user/message", message("user", "user", question))
        startTurn(follow, 1)
        sendLogRecord(follow, "assistant/message", JSONObject().put("turn", 1).put("step", 1)
            .put("message", message("assistant", "model", answer)))
        endTurn(follow, 1, completedReason())
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(answer, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(question, substring = true).assertIsDisplayed()
        compose.onNodeWithText(answer, substring = true).assertIsDisplayed()
        captureFixture("conversation")
        node("composer-field").performTextInput("unsent in detail")
        node("chat-title-pill").performClick()
        node("session-detail").assertExists()
        node("detail-Trajectory").assertIsSelected()
        captureFixture("trajectory")
        node("detail-Changes").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("detail-Changes") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        node("detail-Files").performScrollTo().performClick()
        node("workspace-embedded").assertExists()
        node("workspace-refresh").assertIsEnabled()
        // The toolbar precedes the IO result. This fixture returns 404 for workspaceFiles/list.
        // Wait for that result to be applied before the pager cancels the Files effect.
        val filesRetry = hasTestTag("workspace-retry") and hasAnyAncestor(hasTestTag("workspace-embedded"))
        compose.waitUntil(10_000) { compose.onAllNodes(filesRetry).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(filesRetry).assertIsEnabled()
        compose.onAllNodesWithTag("detail-back").assertCountEquals(1)
        compose.onNodeWithTag("dsh-settings-large-title").assertDoesNotExist()
        node("detail-Changes").performScrollTo().performClick()
        node("detail-Changes").assertIsSelected()
        node("detail-back").performClick()
        compose.waitUntil(10_000) { gone("session-detail") }
        node("composer-field").assert(hasText("unsent in detail"))
        assertEquals(1, follows.get())
        assertEquals(1, events.get())
        assertTrue(prompts.isEmpty())
    }

    private fun assertApprovalOff() {
        openChatActions()
        node("chat-auto-approve").assertIsOff()
        node("close-chat-panel").performClick()
        compose.waitUntil(10_000) { gone("chat-side-panel") }
    }

    private fun assertApprovalOn() {
        node("chat-revoke-approval").assertExists()
        openChatActions()
        node("chat-auto-approve").assertIsOn()
        node("close-chat-panel").performClick()
        compose.waitUntil(10_000) { gone("chat-side-panel") }
    }

    private fun enableAutoApprove() {
        openChatActions()
        node("chat-auto-approve").performClick()
        node("dsh_hold_confirm_button").performSemanticsAction(SemanticsActions.OnLongClick)
        node("chat-auto-approve").assertIsOn()
        node("close-chat-panel").performClick()
        compose.waitUntil(10_000) { gone("chat-side-panel") }
        node("chat-revoke-approval").assertExists()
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

    @Test fun retryOfARefusedPromptIsBoundToOneErrorAndOneSubmission() = withMainChat(1) {
        take(followStreams)
        refuseNextPrompt.set(true)
        node("composer-field").performTextReplacement("retry me")
        enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
        val first = take(prompts)
        fun retry() = checkNotNull(enabledNode("chat-status-retry")
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val old = retry()
        refuseNextPrompt.set(true)
        compose.runOnIdle { old(); old() }
        val second = take(prompts)
        assertEquals(first.getString("requestId"), second.getString("requestId"))
        assertEquals(first.getString("mode"), second.getString("mode"))
        assertEquals(first.getJSONArray("content").toString(), second.getJSONArray("content").toString())
        val current = retry()
        // Same message, same request id, same error wording, but a different refusal.
        compose.runOnIdle { old() }
        compose.waitForIdle()
        assertTrue(prompts.isEmpty())
        compose.runOnIdle { current(); current() }
        val accepted = take(prompts)
        assertEquals(first.getString("requestId"), accepted.getString("requestId"))
        assertEquals("main", accepted.getString("sessionId"))
        compose.waitUntil(10_000) { gone("chat-status-retry") && gone("chat-hold") }
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        assertTrue(prompts.isEmpty() && queueUpdates.isEmpty() && followStreams.isEmpty())
    }

    @Test fun retryCannotSendAnEditOrReviveAfterTypingTheOldTextAgain() = withMainChat(1) {
        take(followStreams)
        refuseNextPrompt.set(true)
        node("composer-field").performTextReplacement("before")
        enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
        take(prompts)
        val stale = checkNotNull(enabledNode("chat-status-retry")
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        node("composer-field").performTextReplacement("changed")
        compose.waitUntil(10_000) { gone("chat-status-retry") }
        compose.runOnIdle { stale() }
        node("composer-field").assert(hasText("changed"))
        node("composer-field").performTextReplacement("before")
        compose.runOnIdle { stale() }
        compose.onNodeWithTag("chat-status-retry").assertDoesNotExist()
        assertTrue(prompts.isEmpty() && queueUpdates.isEmpty() && followStreams.isEmpty())
        node("composer-field").performTextReplacement("intentional")
        enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("intentional", take(prompts).getJSONArray("content").getJSONObject(0).getString("text"))
    }

    @Test fun theFirstExactEchoRetiresTheSendingDraftWithoutAlsoShowingAPendingReceipt() = withMainChat(1) {
        val reader = take(followStreams)
        val field = node("composer-field")
        fun send(body: String, queued: Boolean) {
            val release = java.util.concurrent.CountDownLatch(1)
            delayedPromptReceipts.add(release)
            try {
                field.performTextReplacement(body)
                enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
                val sent = take(prompts)
                assertEquals(body, sent.getJSONArray("content").getJSONObject(0).getString("text"))
                node("chat-hold").assertIsNotEnabled()
                compose.onNodeWithTag("chat-held").assertDoesNotExist()
                field.assert(hasText(body))
                val message = JSONObject().put("role", "user").put("id", if (queued) "queued" else "posted")
                    .put("source", JSONObject().put("kind", "user").put("rpcId", sent.getString("requestId")))
                    .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", body)))
                if (queued) sendLogRecord(reader, "agent/inbox/spliced", JSONObject().put("target", "next-turn")
                    .put("start", 0).put("removedCount", 0).put("inserted", JSONArray().put(message)))
                else sendLogRecord(reader, "user/message", message)
                compose.waitUntil(5_000) { gone("chat-hold") }
                field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
                compose.onNodeWithTag("chat-held").assertDoesNotExist()
                if (queued) {
                    node("chat-queue").assert(hasText("(1)", substring = true) and hasText(body, substring = true).not())
                    node("chat-pending-bubble-body").assertExists()
                }
                compose.onAllNodesWithText(body, substring = true).assertCountEquals(1)
                field.performTextReplacement("edited before receipt")
                node("chat-hold").assertIsNotEnabled()
                if (queued) {
                    // Consumption and the inbox splice are independent events.
                    sendLogRecord(reader, "user/message", message)
                    compose.waitUntil(5_000) { gone("chat-queue") && gone("chat-pending-bubble-body") }
                    compose.onAllNodesWithText(body, substring = true).assertCountEquals(1)
                    sendLogRecord(reader, "agent/inbox/spliced", JSONObject().put("target", "next-turn")
                        .put("start", 0).put("removedCount", 1).put("inserted", JSONArray()))
                }
            } finally {
                release.countDown()
            }
            enabledNode("chat-hold").assertExists()
            field.assert(hasText("edited before receipt"))
            assertTrue(prompts.isEmpty())
        }
        send("ordinary text", queued = false)
        send("/workspace/readme", queued = true)
    }

    @Test fun checkingDeliveryFromTheTrayClearsTheUneditedDraftOnTheFirstSnapshot() = withMainChat(2) {
        take(followStreams)
        loseNextPromptReceipt.set(true)
        node("composer-field").performTextReplacement("lost")
        enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
        val request = take(prompts)
        assertEquals("main", request.getString("sessionId"))
        enabledNode("chat-hold").assertExists()
        node("composer-field").assert(hasText("lost"))
        node("chat-held").assert(hasText("(1)", substring = true) and hasText("lost", substring = true).not())
        enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue(prompts.isEmpty())
        compose.onNodeWithTag("chat-status-retry").assertDoesNotExist()
        compose.onNodeWithTag("chat-status-banner").assertDoesNotExist()
        nextMainReceipt.add(JSONObject().put("role", "user").put("id", "arrived")
            .put("source", JSONObject().put("kind", "user").put("rpcId", request.getString("requestId")))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "lost"))))
        node("chat-held").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-check-delivery").performSemanticsAction(SemanticsActions.OnClick)
        take(followStreams)
        compose.waitUntil(10_000) { gone("chat-held") && gone("chat-hold") }
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithText("lost").assertExists()
        assertTrue(nextMainReceipt.isEmpty() && prompts.isEmpty() && queueUpdates.isEmpty())
    }

    @Test fun lostReceiptSurvivesRejoinAndOnlyItsExactEchoSettlesIt() = withMainChat(2) {
        take(followStreams)
        loseNextPromptReceipt.set(true)
        node("composer-field").performTextReplacement("original")
        enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
        val sent = take(prompts)
        val id = sent.getString("requestId")
        enabledNode("chat-hold").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(10_000) { gone("chat-hold") }
        node("chat-held").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-check-delivery").performSemanticsAction(SemanticsActions.OnClick)
        val reader = take(followStreams)
        node("composer-field").performTextReplacement("new text")
        fun echo(messageId: String, rpcId: String) = sendLogRecord(reader, "user/message",
            JSONObject().put("role", "user").put("id", messageId)
                .put("source", JSONObject().put("kind", "user").put("rpcId", rpcId))
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "original"))))
        echo("another", "unrelated")
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("original")).fetchSemanticsNodes().isNotEmpty()
        }
        node("chat-held").assertExists()
        echo("mine", id)
        compose.waitUntil(10_000) { gone("chat-held") }
        node("composer-field").assert(hasText("new text"))
        assertTrue(prompts.isEmpty() && queueUpdates.isEmpty())
    }

    @Test fun lostSendsSettleSeparatelyEvenAfterTheEditorWasUsedForAnotherMessage() = withMainChat(1) {
        val reader = take(followStreams)
        fun sendWithoutReply(body: String): String {
            loseNextPromptReceipt.set(true)
            node("composer-field").performTextReplacement(body)
            enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
            val id = take(prompts).getString("requestId")
            enabledNode("chat-hold").assertExists()
            return id
        }
        val first = sendWithoutReply("older")
        val latest = sendWithoutReply("latest")
        assertNotEquals(first, latest)
        fun message(id: String, body: String) = JSONObject().put("role", "user").put("id", "q-$id")
            .put("source", JSONObject().put("kind", "user").put("rpcId", id))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", body)))
        sendLogRecord(reader, "agent/inbox/spliced", JSONObject().put("target", "next-turn").put("start", 0)
            .put("removedCount", 0).put("inserted", JSONArray().put(message(first, "older"))))
        node("chat-queue").assert(hasText("older", substring = true).not())
        node("composer-field").assert(hasText("latest"))
        node("chat-held").assert(hasText("(1)", substring = true) and hasText("latest", substring = true).not())
        sendLogRecord(reader, "user/message", message(latest, "latest"))
        compose.waitUntil(10_000) { gone("chat-held") && gone("chat-hold") }
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        assertTrue(prompts.isEmpty() && queueUpdates.isEmpty())
    }

    @Test fun aLaterEchoCannotConsumeAnIndependentHeldDraftWithTheSameText() = withMainChat(1) {
        val reader = take(followStreams)
        loseNextPromptReceipt.set(true)
        node("composer-field").performTextReplacement("same")
        enabledNode("composer-primary").performSemanticsAction(SemanticsActions.OnClick)
        val sent = take(prompts)
        fun hold() {
            enabledNode("chat-hold").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(10_000) { gone("chat-hold") }
        }
        hold()
        node("composer-field").performTextReplacement("same")
        hold()
        node("chat-held").assert(hasText("(2)", substring = true))
        sendLogRecord(reader, "user/message", JSONObject().put("role", "user").put("id", "first")
            .put("source", JSONObject().put("kind", "user").put("rpcId", sent.getString("requestId")))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "same"))))
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("chat-held") and hasText("(1)", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        node("chat-held").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-held-restore-0").performSemanticsAction(SemanticsActions.OnClick)
        node("composer-field").assert(hasText("same"))
        assertTrue(prompts.isEmpty())
    }

    @Test fun aLostWithdrawalReplyCannotBeReissuedAsAnOrdinaryDraftFromAnEmptyFrame() = withMainChat(1) {
        val reader = take(followStreams)
        val original = JSONObject().put("role", "user").put("id", "q")
            .put("source", JSONObject().put("kind", "user").put("rpcId", "queued-original"))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "older")))
        fun splice(removed: Int, rows: JSONArray) = sendLogRecord(reader, "agent/inbox/spliced",
            JSONObject().put("target", "next-turn").put("start", 0).put("removedCount", removed).put("inserted", rows))
        splice(0, JSONArray().put(original))
        loseNextWithdrawalReceipt.set(true)
        node("chat-queue").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-queue-withdraw-q").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-queue-confirm").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("q", take(queueUpdates).getString("itemId"))
        splice(1, JSONArray())
        compose.waitUntil(10_000) { gone("chat-queue") }
        node("chat-held").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-check-delivery").assertExists()
        compose.onNodeWithTag("chat-status-retry").assertDoesNotExist()
        node("chat-held-restore-0").assertIsNotEnabled()
        splice(0, JSONArray().put(original))
        node("chat-queue").assertExists()
        node("chat-held-restore-0").assertIsNotEnabled()
        splice(1, JSONArray())
        sendLogRecord(reader, "user/message", original)
        compose.waitUntil(10_000) { gone("chat-held") && gone("chat-held-restore-0") }
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        assertTrue(prompts.isEmpty() && queueUpdates.isEmpty())
    }

    @Test fun withdrawingAnInboxMessageKeepsBothTheMessageAndTheNewDraft() = withMainChat(1) {
        val reader = take(followStreams)
        val original = JSONObject().put("role", "user").put("id", "q")
            .put("source", JSONObject().put("kind", "user").put("rpcId", "earlier"))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "queued text")))
        fun splice(removed: Int, rows: JSONArray) = sendLogRecord(reader, "agent/inbox/spliced",
            JSONObject().put("target", "next-turn").put("start", 0).put("removedCount", removed).put("inserted", rows))
        splice(0, JSONArray().put(original))
        node("composer-field").performTextReplacement("new text")
        node("chat-queue").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-queue-withdraw-q").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-queue-confirm").performSemanticsAction(SemanticsActions.OnClick)
        val change = take(queueUpdates)
        assertEquals("main", change.getString("sessionId"))
        assertEquals("q", change.getString("itemId"))
        assertEquals("remove", change.getJSONObject("action").getString("kind"))
        splice(1, JSONArray())
        compose.waitUntil(10_000) { gone("chat-queue") }
        node("chat-held").assertExists()
        node("composer-field").assert(hasText("new text"))
        enabledNode("chat-hold").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(10_000) { gone("chat-hold") }
        node("chat-held").performSemanticsAction(SemanticsActions.OnClick)
        enabledNode("chat-held-restore-0").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("composer-field") and hasText("queued text")).fetchSemanticsNodes().isNotEmpty()
        }
        node("chat-held").assert(hasText("(1)", substring = true) and hasText("new text", substring = true).not())
        node("chat-held").performSemanticsAction(SemanticsActions.OnClick)
        node("chat-held-restore-0").assertIsNotEnabled()
        compose.onNodeWithText("new text").assertExists()
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitUntil(10_000) { gone("chat-held-restore-0") }
        assertTrue(prompts.isEmpty() && queueUpdates.isEmpty())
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

    // moveToState covers the Activity with a test-only one, which would stay on top after a
    // notification tap. Leave through HOME and return only through the posted contentIntent.
    private fun pressHome(): NativeMainActivity {
        val activity = compose.activity
        assertTrue(InstrumentationRegistry.getInstrumentation().uiAutomation
            .performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
        pollUntil(message = "Activity did not stop after HOME") { stageOf(activity) == Stage.STOPPED }
        return activity
    }

    private fun assertRetired(note: StatusBarNotification) {
        val intent = checkNotNull(note.notification.contentIntent)
        assertThrows(PendingIntent.CanceledException::class.java) { intent.send() }
    }

    private fun tapNotification(note: StatusBarNotification, activity: NativeMainActivity) {
        // Sending our own PendingIntent from HOME is subject to background launch restrictions.
        // Let System UI send it. Match the actual localized text, not the ongoing service title.
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val delivered = LinkedBlockingQueue<Intent>()
        val listener = Consumer<Intent> { delivered.add(it) }
        val text = checkNotNull(note.notification.extras.getCharSequence(Notification.EXTRA_TEXT)).toString()
        instrumentation.runOnMainSync { activity.addOnNewIntentListener(listener) }
        try {
            // The shade can occupy a separate window and its text need not expose a clickable
            // accessibility parent. Tap the visible body with a real touch through System UI.
            assertTrue("could not open notification shade", device.openNotification())
            val body = checkNotNull(device.wait(Until.findObject(By.text(text)), 10_000L)) {
                "Notification body missing from shade (channel=${note.notification.channelId}, " +
                    "foreground=${device.currentPackageName})"
            }
            body.click()
            pollUntil(message = "notification tap did not resume the same Activity") {
                stageOf(activity) == Stage.RESUMED
            }
        } finally {
            instrumentation.runOnMainSync { activity.removeOnNewIntentListener(listener) }
            if (stageOf(activity) == Stage.STOPPED) {
                device.pressBack()
            }
        }
        assertSame(activity, compose.activity)
        // A plain launcher intent would also bring the correct task to the foreground.
        val entry = checkNotNull(delivered.poll()) { "Missing notification intent on the original activity" }
        assertEquals(ChatNotificationEntry.ACTION, entry.action)
        assertNull(entry.categories)
        assertNull(entry.data)
        assertNull(entry.extras)
        node("composer-field").assertExists()
        assertRetired(note)
    }

    private fun stageOf(activity: Activity): Stage? {
        var stage: Stage? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            stage = ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(activity)
        }
        return stage
    }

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
        // Look up the exact immutable, one-shot token without creating or replacing it.
        val expected = ChatNotificationEntry.token(
            InstrumentationRegistry.getInstrumentation().targetContext,
            note.id, checkNotNull(note.tag), PendingIntent.FLAG_NO_CREATE,
        )
        assertEquals("Posted tap must match the cold-launch entry for this tag", full.contentIntent, expected)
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

            val activity = pressHome()
            pollUntil(message = "no request notification after backgrounding") { requestNotifications().isNotEmpty() }
            val posted = requestNotifications()
            assertEquals(1, posted.size)
            assertGenericContent(posted.single(), "secret-command", "echo ", "bash")
            assertSingleConnection()

            tapNotification(posted.single(), activity)
            compose.waitUntil(10_000) { requestNotifications().isEmpty() }
            node("chat_request_approval_card").assertExists()
            assertApprovalOff()
            assertSingleConnection()
            node("chat_request_reject").performScrollTo().performClick()
            assertDecision(1, "bg-approval", "rejected")
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("chat_request_approval_card")).fetchSemanticsNodes().isEmpty()
            }
            assertTrue(requestNotifications().isEmpty())
        }

    @Test fun retiredTapCannotOpenAnotherHostWithTheSameSessionAndRequestIds() {
        fun postRequest(): StatusBarNotification {
            sendApproval(take(eventStreams), "shared")
            node("chat_request_approval_card").assertExists()
            moveToBackground()
            pollUntil(message = "missing shared request") { requestNotifications().size == 1 }
            return requestNotifications().single()
        }

        lateinit var previous: StatusBarNotification
        withMainChat(expectedConnections = 1) {
            previous = postRequest()
            returnToForeground()
            compose.waitUntil(10_000) { requestNotifications().isEmpty() }
        }

        // withMainChat disconnected and closed the first server. Use a new login and server,
        // deliberately reusing both "main" and "shared" while holding the first tap.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        node("open-chats").assertExists()
        withMainChat(expectedConnections = 2) {
            val current = postRequest()
            assertNotEquals(previous.tag, current.tag)
            assertRetired(previous)
            assertEquals(current.tag, requestNotifications().single().tag)
            assertEquals(0, decisionCount.get())
            returnToForeground()
            compose.waitUntil(10_000) { requestNotifications().isEmpty() }
            assertRetired(current)
            node("chat_request_reject").performScrollTo().performClick()
            assertDecision(2, "shared", "rejected")
        }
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

    private fun assertBlankSignIn() {
        val empty = SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(""))
        node("engine-port").assert(empty)
        node("engine-token").assert(empty)
        node("engine-login").assertIsNotEnabled()
    }

    @Test fun directoryAndWorkspaceRefusalsWaitForManualSignInOnTheCurrentHost() = withChatHost(1) { port ->
        listStatus.set(401)
        signIn(port)
        node("directory-auth-failed").assertIsDisplayed()
        val signInButton = node("directory-sign-in").assertIsEnabled()
        val oldClick = checkNotNull(signInButton.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.onNodeWithTag("directory-retry").assertDoesNotExist()
        compose.onNodeWithTag("open-session-list").assertDoesNotExist()
        compose.onNodeWithTag("home-new-chat").assertDoesNotExist()
        compose.onNodeWithTag("engine-token").assertDoesNotExist()

        // A resumed Activity must not retry the refused login even if the list is reachable again.
        moveToBackground()
        InstrumentationRegistry.getInstrumentation().runOnMainSync { oldClick() }
        listStatus.set(200)
        returnToForeground()
        node("directory-sign-in").assertIsDisplayed().performClick()
        assertBlankSignIn()
        assertEquals(1, logins.get())
        assertEquals(1, listRequests.get())

        // Same port and cookie, now only the workspace handshake is rejected.
        muxStatus.set(403)
        signIn(port)
        node("directory-auth-failed").assertIsDisplayed()
        compose.runOnIdle { oldClick() }
        node("directory-sign-in").assertIsDisplayed()
        assertEquals(2, logins.get())
        assertEquals(0, follows.get())
        assertEquals(0, events.get())
        node("directory-sign-in").performClick()
        assertBlankSignIn()

        muxStatus.set(101)
        signIn(port)
        selectMain()
        assertEquals(3, logins.get())
        compose.onNodeWithTag("directory-sign-in").assertDoesNotExist()
    }

    @Test fun temporaryDirectoryFailureRetriesAndAnOpenChatKeepsItsDraft() = withChatHost(1) { port ->
        listStatus.set(503)
        signIn(port)
        node("directory-retry").assertIsEnabled()
        compose.onNodeWithTag("directory-sign-in").assertDoesNotExist()
        listStatus.set(200)
        node("directory-retry").performClick()
        node("directory-ready").assertIsEnabled()
        assertEquals(2, listRequests.get())
        selectMain()

        node("composer-field").performTextInput("keep this draft")
        listStatus.set(401)
        openChatActions()
        node("directory-refresh").performScrollTo().performClick()
        node("directory-retry").assertExists()
        compose.onNodeWithTag("directory-sign-in").assertDoesNotExist()
        node("composer-field").assert(hasText("keep this draft"))
        listStatus.set(200)
        node("directory-retry").performClick()
        node("directory-ready").assertIsEnabled()
        assertEquals(1, logins.get())
        assertEquals(4, listRequests.get())
    }

    @Test fun statusRefreshRevokesOnlyTheRefusedDirectoryAndKeepsTheOpenEditor() = withMainChat(1) {
        val (socket, stream) = take(eventStreams)
        val draft = "unsent during refresh"
        node("composer-field").performTextReplacement(draft)
        fun refreshWith(status: Int) {
            val before = listRequests.get()
            listStatus.set(status)
            val statusEvent = JSONObject().put("type", "emit").put("event", "api-session/status")
                .put("args", JSONArray().put("other").put(false))
            assertTrue(socket.send(JSONObject().put("type", "item").put("streamId", stream)
                .put("value", statusEvent).toString()))
            compose.waitUntil(10_000) { listRequests.get() > before }
        }

        refreshWith(503)
        for (refusal in listOf(401, 403)) {
            node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
            node("home-session-main").assertIsSelected().performSemanticsAction(SemanticsActions.OnLongClick)
            val archive = checkNotNull(enabledNode("session-archive").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            refreshWith(refusal)
            compose.waitUntil(10_000) { gone("session-cancel") && gone("home-session-main") }
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(10_000) { gone("home-sidebar") }
            node("composer-field").assert(hasText(draft))
            compose.onNodeWithTag("directory-sign-in").assertDoesNotExist()
            listStatus.set(200)
            node("directory-retry").performClick()
            node("directory-ready").assertExists()
            compose.runOnIdle { archive() }
        }
        node("chat-nav-drawer").performSemanticsAction(SemanticsActions.OnClick)
        node("home-session-main").assertIsSelected().performClick()
        compose.waitUntil(10_000) { gone("home-sidebar") }
        node("composer-field").assert(hasText(draft))
        assertEquals(1, logins.get())
        assertTrue(workspaceCalls.isEmpty())
    }

    @Test fun refusedReconnectRequiresManualLoginAndIsolatesTheSameAddressAndCookie() = withMainChat(
        expectedConnections = 2,
        refuseFirstDecision = true,
    ) { port ->
        val first = take(eventStreams)
        enableAutoApprove()
        node("composer-field").performTextInput("old draft")
        sendApproval(first, "shared", "echo old")
        assertDecision(1, "shared", "allowed-once")
        node("chat-status-retry").assertExists()

        // The restarted engine refuses the socket handshake until the user signs in again.
        signInRequired.set(true)
        assertTrue(first.first.close(1012, "restart"))
        val signInAction = node("chat-status-sign-in")
        compose.waitUntil(5_000) { signInAction.isDisplayed() }
        signInAction.assertIsDisplayed()
        node("composer-field").assertIsNotFocused().assert(hasText("old draft"))
        compose.onNodeWithTag("chat-status-retry").assertDoesNotExist()
        compose.onNodeWithTag("chat-status-dismiss").assertDoesNotExist()
        compose.onNodeWithTag("chat_request_approval_card").assertDoesNotExist()
        assertTrue(signInRequired.get())
        node("chat-status-sign-in").performClick()

        assertBlankSignIn()
        signIn(port)
        selectMain()
        node("composer-field").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithTag("chat-status-banner").assertDoesNotExist()
        val second = take(eventStreams)
        sendApproval(second, "shared", "echo new")
        node("chat_request_approval_card").assertExists()
        compose.onNodeWithText("echo new", substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(1, decisionCount.get())
        node("chat_request_reject").performScrollTo().performClick()
        assertDecision(2, "shared", "rejected")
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
        assertApprovalOn()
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

            node("chat-revoke-approval").performClick()
            assertApprovalOff()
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

    private fun sendLogRecord(
        follow: Pair<WebSocket, String>, type: String, data: JSONObject, time: Long? = null,
    ) {
        val seq = ++followSeq
        val record = JSONObject().put("seq", seq).put("time", time ?: (1_700_000_000_000L + seq))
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

    private fun stoppedReason(cause: String) = JSONObject().put("kind", "aborted")
        .put("reason", JSONObject().put("kind", cause))

    private fun awaitTurnAlert(channel: String): StatusBarNotification {
        pollUntil(message = "no terminal alert on $channel") {
            turnNotifications().singleOrNull()?.notification?.channelId == channel
        }
        val posted = turnNotifications().single()
        assertEquals(channel, posted.notification.channelId)
        assertGenericContent(posted, "secret-failure-detail")
        return posted
    }

    @Test fun onlyNewBackgroundTransportRetriesShowADismissibleHintOnTheSameConnection() =
        withMainChat(expectedConnections = 1) {
            val follow = take(followStreams)
            assertSame(take(eventStreams).first, follow.first)
            fun log(turn: Int, type: String, data: JSONObject = JSONObject()) =
                sendLogRecord(follow, type, data.put("turn", turn), System.currentTimeMillis())
            fun retry(turn: Int, code: String, attempt: Int) =
                log(turn, "llm/retry", JSONObject().put("step", 1).put("retry", attempt)
                    .put("failure", JSONObject().put("code", code).put("message", "secret-retry-detail")))
            fun finishAndResume(turn: Int) {
                // This later event on the same follow must be processed before the Activity resumes.
                log(turn, "turn/end", JSONObject().put("reason", completedReason()))
                awaitTurnAlert("dsh-chat-done-2")
                returnToForeground()
                compose.waitUntil(10_000) { turnNotifications().isEmpty() }
                assertSingleConnection()
            }

            log(1, "turn/start")
            retry(1, "TRANSPORT", 1)
            node("chat_item-n$followSeq").assertExists() // Already rendered before the stop.
            moveToBackground()
            retry(1, "RATE_LIMIT", 2)
            finishAndResume(1)
            compose.onNodeWithTag("background-transport-retry").assertDoesNotExist()

            fun backgroundRetry(turn: Int) {
                moveToBackground()
                log(turn, "turn/start")
                retry(turn, "TRANSPORT", 1)
                finishAndResume(turn)
            }
            backgroundRetry(2)
            val hint = node("background-transport-retry").assertIsDisplayed()
                .fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
            assertTrue(hint.isNotBlank())
            assertFalse(hint.contains("secret-retry-detail"))
            assertFalse(hint.contains("TRANSPORT"))
            compose.onNodeWithTag("background-start-failed").assertDoesNotExist()
            node("background-transport-dismiss").assertIsDisplayed().performClick()
            compose.waitUntil(10_000) { gone("background-transport-retry") && gone("background-transport-dismiss") }

            moveToBackground()
            returnToForeground()
            assertApprovalOff()
            compose.onNodeWithTag("background-transport-retry").assertDoesNotExist()
            // A second real display is allowed. The next new record must stay quiet.
            backgroundRetry(3)
            node("background-transport-dismiss").assertIsDisplayed().performClick()
            compose.waitUntil(10_000) { gone("background-transport-retry") }
            backgroundRetry(4)
            assertApprovalOff()
            compose.onNodeWithTag("background-transport-retry").assertDoesNotExist()
            assertSingleConnection()
        }

    @Test fun backgroundTurnOutcomesSwitchChannelsAndLeaveOnlyTheLatestAlert() =
        withMainChat(expectedConnections = 1) {
            val follow = take(followStreams)
            assertSame(take(eventStreams).first, follow.first)
            moveToBackground()
            startTurn(follow, 1)
            endTurn(follow, 1, completedReason())
            val done = awaitTurnAlert("dsh-chat-done-2")
            startTurn(follow, 2)
            endTurn(follow, 2, failedReason())
            val failed = awaitTurnAlert("dsh-chat-failed")
            startTurn(follow, 3)
            endTurn(follow, 3, stoppedReason("timeout"))
            val stopped = awaitTurnAlert("dsh-chat-done-2")
            assertEquals(done.tag, failed.tag)
            assertEquals(done.tag, stopped.tag)
            assertRetired(done)
            assertRetired(failed)
            assertNotEquals(
                done.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
                stopped.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
            )
            assertTrue(requestNotifications().isEmpty())
            assertSingleConnection()

            returnToForeground()
            compose.waitUntil(10_000) { turnNotifications().isEmpty() }
            assertRetired(stopped)
            assertSingleConnection()
        }

    @Test fun userStoppedBackgroundTurnDoesNotNotifyAndALaterTurnStillDoes() =
        withMainChat(expectedConnections = 1) {
            val follow = take(followStreams)
            val stream = take(eventStreams)
            assertSame(stream.first, follow.first)
            val activity = pressHome()
            startTurn(follow, 1)
            endTurn(follow, 1, stoppedReason("user"))

            // Observe a later request on the same mux before sending another turn. A spurious
            // result would still be visible, with no newer turn to replace it.
            sendApproval(stream, "turn", "echo secret-command")
            pollUntil(message = "missing request after user stop") { requestNotifications().isNotEmpty() }
            assertTrue("user stop must stay silent", turnNotifications().isEmpty())
            startTurn(follow, 2)
            endTurn(follow, 2, failedReason())
            val failure = awaitTurnAlert("dsh-chat-failed")
            val request = requestNotifications().single()
            assertGenericContent(request, "secret-command")

            // Even the event id "turn" must withdraw only the approval.
            assertTrue(stream.first.send(JSONObject().put("type", "item").put("streamId", stream.second)
                .put("value", JSONObject().put("type", "cancel").put("eventId", "turn")).toString()))
            pollUntil(message = "withdrawn approval stayed") { requestNotifications().isEmpty() }
            assertRetired(request)
            val result = turnNotifications().single()
            assertEquals(failure.tag, result.tag)
            assertSingleConnection()

            tapNotification(result, activity)
            compose.waitUntil(10_000) { turnNotifications().isEmpty() }
            assertSingleConnection()
        }

    private fun keepAliveNotifications() =
        notificationManager.activeNotifications.filter { it.tag == null && it.id == 3194 }

    private fun gone(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isEmpty()

    // Exercise Android's real start failure path without changing the chat transport.
    @Test fun rejectedKeepAliveStartShowsRetryAndRetryRestoresItWithoutReconnecting() =
        withMainChat(expectedConnections = 1) {
            assertSame(take(eventStreams).first, take(followStreams).first)
            val activity = compose.activity
            val component = ComponentName(activity, NativeShellBackgroundService::class.java)
            val services = checkNotNull(activity.getSystemService(ActivityManager::class.java))
            // Android 8+ still lists the calling application's own services.
            @Suppress("DEPRECATION")
            fun serviceInfo() = checkNotNull(services.getRunningServices(Int.MAX_VALUE))
                .firstOrNull { it.service == component }
            fun stopped() = serviceInfo() == null && keepAliveNotifications().isEmpty()
            val packages = activity.packageManager
            val original = packages.getComponentEnabledSetting(component)
            fun setServiceState(state: Int) =
                packages.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            try {
                compose.waitUntil(10_000) { stopped() }
                setServiceState(PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                moveToBackground()
                pollUntil(message = "Activity did not stop") { stageOf(activity) == Stage.STOPPED }
                assertTrue("a disabled service must not start", keepAliveNotifications().isEmpty())
                returnToForeground()
                node("background-start-failed").assertIsDisplayed()
                val firstFailure = checkNotNull(NativeShellBackgroundService.snapshot().failedAttempt)
                // A second refusal while visible must leave a usable retry, not simply dismiss it.
                node("background-start-retry").assertIsDisplayed().performClick()
                compose.waitUntil(10_000) {
                    val failure = NativeShellBackgroundService.snapshot().failedAttempt
                    failure != null && failure != firstFailure
                }
                node("background-start-failed").assertIsDisplayed()
                node("background-start-retry").assertIsEnabled()
                assertSingleConnection()

                setServiceState(original)
                val beforeRetry = NativeShellBackgroundService.snapshot().lastPromotedAttempt
                node("background-start-retry").performClick()
                // The banner clears when the request is issued. Wait for actual promotion AND
                // shutdown while visible before allowing the next hide to start a new service.
                compose.waitUntil(10_000) {
                    val status = NativeShellBackgroundService.snapshot()
                    status.connected && status.activityVisible && !status.running && status.failedAttempt == null &&
                        status.lastPromotedAttempt != null && status.lastPromotedAttempt != beforeRetry && stopped()
                }
                val retry = checkNotNull(NativeShellBackgroundService.snapshot().lastPromotedAttempt)
                compose.waitUntil(10_000) { gone("background-start-failed") && gone("background-start-retry") }
                assertSingleConnection()

                moveToBackground()
                pollUntil(message = "keep-alive service did not start after retry") {
                    val status = NativeShellBackgroundService.snapshot()
                    status.running && !status.activityVisible && status.lastPromotedAttempt != null &&
                        status.lastPromotedAttempt != retry && serviceInfo()?.foreground == true &&
                        keepAliveNotifications().isNotEmpty()
                }
                assertSingleConnection()
                returnToForeground()
                compose.waitUntil(10_000) { !NativeShellBackgroundService.snapshot().running && stopped() }
                assertApprovalOff()
                assertTrue(gone("background-start-failed"))
                assertSingleConnection()
            } finally {
                setServiceState(original)
            }
        }
}

// Per-test fixture. Only the test thread consumes requests; the server can dispatch concurrently.
private class WorkspaceCalls : AutoCloseable {
    private class Call(val path: String, val httpMethod: String, val rpc: JSONObject) {
        private val receivedNs = SystemClock.elapsedRealtimeNanos()
        override fun toString() = "receivedNs=$receivedNs method=$httpMethod path=$path rpcId=${rpc.optString("rpcId")} body=$rpc"
    }

    private val pending = LinkedBlockingQueue<Call>()
    private val consumed = mutableListOf<Call>()
    private val replies = LinkedBlockingQueue<JSONObject>()
    private var heldRename: CountDownLatch? = null

    @Synchronized fun holdRenameRejection(): CountDownLatch {
        assertDrained("before double confirm")
        return CountDownLatch(1).also { heldRename = it }
    }

    @Synchronized fun queueReply(method: String, reply: JSONObject) {
        assertDrained("before $method")
        replies.add(reply)
    }

    fun record(path: String, httpMethod: String, rpc: JSONObject): JSONObject? {
        val release = synchronized(this) {
            // Claim the first rename's gate in the same order as the recorded requests.
            val call = Call(path, httpMethod, rpc)
            val reply = replies.poll()
            val gate = if (path == "/api/session/rename") heldRename else null
            if (gate != null) heldRename = null
            pending.add(call)
            if (gate == null) return reply
            gate
        }
        // Keep accepting duplicates and allow the test to inspect the queue while the 404 is held.
        check(release.await(20, java.util.concurrent.TimeUnit.SECONDS)) { "Rename rejection not released" }
        return null
    }

    fun isEmpty() = pending.isEmpty()

    fun expectArgs(method: String): JSONObject {
        val call = checkNotNull(pending.poll()) { "Missing $method: $this" }
        consumed.add(call)
        val trace = toString()
        assertEquals(trace, "/api/$method", call.path)
        assertEquals(trace, method, call.rpc.optString("method"))
        return call.rpc.optJSONObject("payload")?.optJSONObject("args")
            ?: throw AssertionError("Missing args for $method: $trace")
    }

    @Synchronized fun assertDrained(stage: String) {
        if (!isEmpty() || replies.isNotEmpty() || heldRename != null) fail("$stage: $this")
    }

    // The outer use block checks even late arrivals after MockWebServer closes, including on failure.
    override fun close() = assertDrained("after disconnect")

    @Synchronized override fun toString() =
        "consumed=$consumed remaining=$pending unusedReplies=$replies unusedRenameRejection=${heldRename != null}"
}

// Align the nearer edge. A row spanning the viewport must not oscillate between edges.
private fun verticalScrollDelta(top: Float, bottom: Float, start: Float, end: Float): Float = when {
    top < start && bottom < end -> maxOf(top - start, bottom - end)
    top > start && bottom > end -> minOf(top - start, bottom - end)
    else -> 0f
}

class SmokeScrollTest {
    @Test fun scrollsOnlyUntilTheRowFitsOrCoversTheViewport() {
        assertEquals(40f, verticalScrollDelta(120f, 150f, 10f, 110f), 0f)
        assertEquals(-15f, verticalScrollDelta(-5f, 25f, 10f, 110f), 0f)
        assertEquals(0f, verticalScrollDelta(80f, 110f, 10f, 110f), 0f)
        assertEquals(0f, verticalScrollDelta(0f, 120f, 10f, 110f), 0f)
    }
}

class WorkspaceCallsTest {
    @Test fun anUnusedReplyFailsCleanupEvenWhenNoRequestArrived() {
        val failure = assertThrows(AssertionError::class.java) {
            WorkspaceCalls().use { it.queueReply("session/rename", JSONObject().put("title", "unclaimed")) }
        }
        assertTrue(failure.message.orEmpty().contains("unclaimed"))
    }

    @Test fun lateRequestsCannotPassAsTheNextClickOrDisappearFromTheFailureReport() {
        val calls = WorkspaceCalls()
        fun post(id: String, method: String) = calls.record("/api/$method", "POST", JSONObject()
            .put("rpcId", id).put("method", method)
            .put("payload", JSONObject().put("args", JSONObject().put("title", "fixture title"))))

        assertNull(post("first", "session/rename"))
        calls.expectArgs("session/rename")
        assertNull(post("first", "session/rename"))
        assertNull(post("second", "session/rename"))
        assertNull(post("other", "directoryPicker/list"))
        val failure = assertThrows(AssertionError::class.java) { calls.queueReply("session/rename", JSONObject()) }
        val trace = failure.message.orEmpty()
        assertTrue(trace, trace.substringBefore("remaining=").contains("rpcId=first"))
        val remaining = trace.substringAfter("remaining=", "")
        for (detail in listOf("method=POST", "/api/session/rename", "rpcId=first", "rpcId=second",
            "/api/directoryPicker/list", "rpcId=other", "fixture title")) {
            assertTrue(trace, remaining.contains(detail))
        }
        calls.expectArgs("session/rename")
        calls.expectArgs("session/rename")
        calls.expectArgs("directoryPicker/list")
        calls.assertDrained("after inspection")
    }
}
