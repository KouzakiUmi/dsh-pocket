package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.settings.FixedPageBackdrops
import org.junit.Assert.assertTrue
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import io.github.kouzakiumi.dsh_pocket.agent.SubagentNode
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.settings.AccountSettings
import io.github.kouzakiumi.dsh_pocket.settings.LocalSettingsAccount
import io.github.kouzakiumi.dsh_pocket.settings.rememberSettingsAccountSession
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SettingsMenuNavigationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun backingOutOfADraftTerminalHandshakeCannotStartALegacySession() {
        val release = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no terminal")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls += endpoint
                check(endpoint == "hostTerminal/capabilities")
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { release.await() }
                return DshRpcResult.Ok(buildJsonObject { put("hostTerminal", false) })
            }
        }
        val draft = NewConversation("keep draft")
        val folder = DraftTerminalFolder("b", "b", "/beta")
        lateinit var nav: NavHostController
        rule.setContent {
            DshTheme(darkTheme = false) {
                nav = rememberNavController()
                NavHost(nav, startDestination = ChatListRoute()) {
                    composable<ChatListRoute> { Text(draft.field.text.toString()) }
                    composable<DraftTerminalPage> { entry ->
                        CheckedTerminal(L10n.forTag("en"), { nav.currentBackStackEntry === entry },
                            { nav.popBackStack() }, true) { live -> folder.open(carrier, draft, live) }
                    }
                }
            }
        }
        try {
            rule.runOnIdle { nav.navigate(DraftTerminalPage) }
            rule.onNodeWithTag("terminal-opening-back").performClick()
            rule.onNodeWithText("keep draft").assertIsDisplayed()
        } finally {
            release.complete(Unit)
        }
        rule.runOnIdle { assertEquals(listOf("hostTerminal/capabilities"), calls) }
        rule.onNodeWithTag("terminal-opening").assertDoesNotExist()
    }

    @Test fun subagentBackFollowsVisitsAndParentActionFollowsTheTree() {
        val member = SubagentNode("root", "builder", "Builder", null, "continuable", 0, false, null)
        val grandchild = member.copy(parent = member.id, id = "review", label = "Review", depth = 1)
        val sibling = grandchild.copy(id = "other", label = "Other")
        val nodes = listOf(member, grandchild, sibling)
        lateinit var nav: NavHostController
        lateinit var back: androidx.activity.OnBackPressedDispatcher
        rule.setContent {
            back = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            nav = rememberNavController()
            NavHost(nav, startDestination = ChatListRoute()) {
                composable<ChatListRoute> { Text("Main") }
                composable<TeamRoute> { Text("Roster") }
                composable<SubagentVisitRoute> { entry ->
                    val visit = entry.toRoute<SubagentVisitRoute>()
                    androidx.activity.compose.BackHandler { nav.leaveSubagent(entry) }
                    Column {
                        Text(if (visit.teamMember) "Team member" else visit.id)
                        androidx.compose.material3.TextButton(onClick = {
                            nav.openSubagentParent(entry, nodes) { nav.popBackStack<ChatListRoute>(false) }
                        }) { Text("Parent") }
                    }
                }
            }
        }
        fun open(row: SubagentNode) = rule.runOnIdle { nav.navigate(subagentRouteOf("root", row)) }
        fun visible(label: String) = rule.onNodeWithText(label).assertIsDisplayed()
        rule.runOnIdle { nav.navigate(TeamRoute) }
        open(member.copy(teamMember = true))
        open(grandchild)
        val previous = rule.runOnIdle { checkNotNull(nav.currentBackStackEntry) }
        open(sibling)
        rule.runOnIdle { nav.leaveSubagent(previous) }
        visible("other")
        rule.runOnIdle { back.onBackPressed() }
        visible("review")
        open(sibling)
        rule.onNodeWithText("Parent").performClick()
        visible("Team member")
        rule.runOnIdle { back.onBackPressed() }
        visible("Roster")
        rule.runOnIdle { back.onBackPressed() }
        visible("Main")
        open(grandchild)
        rule.onNodeWithText("Parent").performClick()
        visible("builder")
        rule.onNodeWithText("Parent").performClick()
        visible("Main")
    }

    @Test fun aPageSlidesOverStationaryArtworkWithoutLeakingTextOrStartingTwoCopies() {
        lateinit var nav: NavHostController
        var started = 0
        var active = 0
        val s = L10n.forTag("en")
        val motion = ShellPageMotion(enabled = true, fluid = false)
        lateinit var back: OnBackPressedDispatcher
        rule.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) {
                nav = rememberNavController()
                Box(Modifier.fillMaxSize().testTag("viewport")) {
                    FixedPageBackdrops(true, false, theme = {
                        DisposableEffect(Unit) {
                            started++
                            active++
                            onDispose { active-- }
                        }
                        Canvas(Modifier.fillMaxSize()) {
                            drawRect(Color.Blue)
                            drawRect(Color.Green, size = Size(size.width * .73f, size.height))
                            drawRect(Color.Red, size = Size(size.width * .29f, size.height))
                        }
                    }) {
                        NavHost(nav, startDestination = Home,
                            enterTransition = { motion.enter(false) }, exitTransition = { motion.exit(false) },
                            popEnterTransition = { motion.enter(true) }, popExitTransition = { motion.exit(true) }) {
                            composable<Home> {
                                Box(Modifier.fillMaxSize()) {
                                    SettingsFrame("Home", s, {}, "home-page") {}
                                    Box(Modifier.fillMaxWidth().height(24.dp).align(Alignment.Center).background(Color.Magenta))
                                }
                            }
                            composable<Appearance> {
                                DshSettingsScaffold("Appearance", Modifier.testTag("incoming"), showLargeTitle = false) {}
                            }
                            composable<Conversations> { Box(Modifier.fillMaxSize().testTag("plain")) }
                        }
                    }
                }
            }
        }
        val host = rule.onNodeWithTag("viewport")
        fun verify(duringSlide: Boolean) {
            val pixels = host.captureToImage().toPixelMap()
            val w = pixels.width
            val y = pixels.height * 3 / 4
            fun expected(x: Int) = if (x < w * .29f) Color.Red else if (x < w * .73f) Color.Green else Color.Blue
            for (boundary in listOf(.29f, .73f)) for (margin in listOf(-5, 5)) {
                val x = (w * boundary).toInt() + margin
                assertEquals("Moving background at x=$x", expected(x).toArgb(), pixels[x, y].toArgb())
            }
            if (duringSlide) {
                val edge = rule.onNodeWithTag("incoming").fetchSemanticsNode().boundsInRoot.left.toInt()
                assertTrue("Expected a moving page at $edge / $w", edge in 8..(w - 12))
                assertEquals(Color.Magenta.toArgb(), pixels[edge - 6, pixels.height / 2].toArgb())
                assertEquals("Outgoing page visible through the new one",
                    expected(edge + 6).toArgb(), pixels[edge + 6, pixels.height / 2].toArgb())
            }
            assertEquals(1, active)
            assertEquals(1, started)
        }
        verify(false)
        for (pop in listOf(false, true)) {
            rule.mainClock.autoAdvance = false
            try {
                rule.runOnIdle { if (pop) nav.popBackStack() else nav.navigate(Appearance) }
                rule.mainClock.advanceTimeBy(96)
                verify(true)
                rule.mainClock.advanceTimeBy(64)
                verify(true)
            } finally { rule.mainClock.autoAdvance = true }
            rule.waitForIdle()
            verify(false)
            if (!pop) {
                // Cancel a half-complete predictive back. The old page must be discarded,
                // without losing the incoming screen or remounting its artwork.
                rule.mainClock.autoAdvance = false
                try {
                    rule.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT)) }
                    rule.mainClock.advanceTimeByFrame()
                    rule.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(100f, 0f, .42f, BackEventCompat.EDGE_LEFT)) }
                    rule.mainClock.advanceTimeBy(64)
                    verify(true)
                    rule.runOnIdle { back.dispatchOnBackCancelled() }
                } finally { rule.mainClock.autoAdvance = true }
                rule.onNodeWithTag("incoming").assertIsDisplayed()
                rule.onNodeWithTag("home-page").assertDoesNotExist()
                verify(false)
            }
        }
        rule.runOnIdle { nav.navigate(Conversations) }
        rule.onNodeWithTag("plain").assertIsDisplayed()
        rule.runOnIdle { assertEquals(0, active) }
    }

    @Test fun coveredHomeAndAccountShareTheCurrentWatchUntilTheMenuIsPopped() {
        val source = AccountCarrier()
        val origin = "http://127.0.0.1:4000"
        lateinit var nav: NavHostController
        rule.setContent {
            DshTheme(darkTheme = false) {
                nav = rememberNavController()
                val menu = settingsMenuEntry(nav)
                val account = if (menu == null) null else key(menu) {
                    rememberSettingsAccountSession(source, origin, "1", "en", 0,
                        visible = menu.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)) { true }
                }
                CompositionLocalProvider(LocalSettingsAccount provides account) {
                    NavHost(nav, startDestination = Conversations) {
                        composable<Conversations> { Text("Chats") }
                        composable<Home> {
                            Column {
                                val row = LocalSettingsAccount.current?.overview
                                Text(row?.label ?: "Loading")
                                row?.Avatar()
                            }
                        }
                        composable<Appearance> { Text("Theme") }
                        composable<ConnectedPreferences> {
                            AccountSettings(source, origin, L10n.forTag("en"), { true }, {}, {}, {})
                        }
                    }
                }
            }
        }
        rule.runOnIdle { nav.navigate(Home) }
        rule.onNodeWithText("River").assertIsDisplayed()
        rule.onNodeWithTag("account-avatar-initial").assertIsDisplayed()
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { nav.navigate(Appearance) }
            rule.mainClock.advanceTimeBy(64)
            // ON_PAUSE has already happened, but Home is still exiting on screen.
            rule.onNodeWithText("River").assertExists()
            rule.onNodeWithTag("account-avatar-initial").assertExists()
        } finally { rule.mainClock.autoAdvance = true }
        rule.onNodeWithText("Theme").assertIsDisplayed()
        rule.onNodeWithText("River").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(0, source.closes)
            nav.popBackStack()
        }
        rule.onNodeWithText("River").assertIsDisplayed()
        rule.runOnIdle { nav.navigate(ConnectedPreferences(ShellPage.Account)) }
        rule.onNodeWithTag("account-profile").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(1, source.opens)
            assertEquals(1, source.profiles)
            nav.popBackStack()
        }
        rule.onNodeWithText("River").assertIsDisplayed()
        rule.runOnIdle { nav.navigate(Appearance) }
        rule.onNodeWithText("Theme").assertIsDisplayed()
        rule.runOnIdle { source.publish("credentials-changed") }
        rule.runOnIdle { nav.popBackStack() }
        rule.onNodeWithText("River").assertDoesNotExist()
        rule.onNodeWithText("Loading").assertExists()
        rule.runOnIdle { source.next.complete(Unit) }
        rule.onNodeWithText("Lake").assertIsDisplayed()
        rule.runOnIdle { source.publish("credentials-changed", signedIn = false) }
        rule.onNodeWithText("Lake").assertDoesNotExist()
        rule.onNodeWithTag("account-avatar-initial").assertDoesNotExist()
        rule.runOnIdle { nav.popBackStack() }
        rule.onNodeWithText("Chats").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(1, source.opens)
            assertEquals(1, source.closes)
            assertEquals(2, source.profiles)
        }
    }

    @Test fun settingsAgentSessionReturnsToAgentSettingsThenHome() {
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No stream")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val op = args["request"]?.jsonObject?.get("op")?.jsonPrimitive?.content
                val reply = when (op) {
                    "list" -> """{"backends":[{"id":"claude","label":"Claude","installed":true,"auth":"ok"}]}"""
                    "sessions" -> """{"sessions":[]}"""
                    "open" -> kotlinx.coroutines.awaitCancellation()
                    else -> """{}"""
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":$reply}"""))
            }
        }
        lateinit var nav: NavHostController
        lateinit var back: androidx.activity.OnBackPressedDispatcher
        rule.setContent {
            back = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) {
                nav = rememberNavController()
                NavHost(nav, startDestination = Home) {
                    composable<Home> { Text("SettingsHome") }
                    composable<AgentSettingsPage> { Text("AgentSettings") }
                    composable<AgentRoutePage> {
                        io.github.kouzakiumi.dsh_pocket.agent.AgentRoute(
                            carrier, L10n.forTag("en"), onBack = { nav.popBackStack() },
                            initialBackend = "claude", newChatCwd = { "/project" }, directReturn = true,
                        )
                    }
                }
            }
        }
        rule.runOnIdle { nav.navigate(AgentSettingsPage) }
        rule.onNodeWithText("AgentSettings").assertIsDisplayed()
        rule.runOnIdle { nav.navigate(AgentRoutePage) }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("chat-welcome").fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnIdle { back.onBackPressed() }
        rule.onNodeWithText("AgentSettings").assertIsDisplayed()
        rule.runOnIdle { back.onBackPressed() }
        rule.onNodeWithText("SettingsHome").assertIsDisplayed()
    }

    private class AccountCarrier : DshCarrier {
        override val kind = "http"
        override fun allowsEndpoint(endpoint: String) = endpoint.startsWith("account/")
        var profiles = 0
        var opens = 0
        var closes = 0
        val next = CompletableDeferred<Unit>()
        private lateinit var receive: DshMuxFrameHandler
        private lateinit var stream: String

        fun publish(type: String, signedIn: Boolean = true) = receive(buildJsonObject {
            put("streamId", stream)
            put("type", "item")
            putJsonObject("value") {
                put("type", type)
                putJsonObject("state") { put("status", if (signedIn) "credential-stored" else "signed-out") }
            }
        })

        override suspend fun openLink(options: DshMuxOptions) = object : DshMuxLink {
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { receive = onFrame }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                assertEquals("account/watch", endpoint)
                opens++
                stream = streamId
                publish("snapshot")
            }
            override fun sendItem(streamId: String, value: JsonElement?) = error("Unexpected write")
            override fun endUplink(streamId: String) = Unit
            override fun cancel(streamId: String) = Unit
            override suspend fun close(code: Int, reason: String) { closes++ }
        }

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            val reply = when (endpoint) {
                "account/getProfile" -> if (++profiles == 1) """{"status":"ready","value":{"id":"A","name":"River"}}"""
                    else { next.await(); """{"status":"ready","value":{"id":"B","name":"Lake"}}""" }
                "account/getBalance" -> """{"status":"ready","value":[]}"""
                else -> error("Unexpected account RPC")
            }
            return DshRpcResult.Ok(Json.parseToJsonElement(reply))
        }
    }
}
