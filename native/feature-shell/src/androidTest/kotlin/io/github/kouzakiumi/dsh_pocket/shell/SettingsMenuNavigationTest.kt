package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Column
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
