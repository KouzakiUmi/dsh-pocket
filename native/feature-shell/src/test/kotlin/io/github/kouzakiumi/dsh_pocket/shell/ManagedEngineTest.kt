package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Application
import android.os.Looper
import io.github.kouzakiumi.dsh_pocket.chat.ChatMotion
import io.github.kouzakiumi.dsh_pocket.chat.ChatTableTint
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ChatViewPrefs
import io.github.kouzakiumi.dsh_pocket.core.design.TileStyle
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureKind
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.settings.providerKeyRecord
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

class ManagedTestActivity : NativeMainActivity()
class ManagedTestApplication : Application(), StandaloneChatHost {
    override val launcher = ManagedTestActivity::class.java
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = ManagedTestApplication::class)
class ManagedEngineTest {
    @Test fun originalTileStylePersistsAndOnlyTheNineHeadlineFeaturesUseArtwork() {
        val prefs = FlutterSharedPrefsStore(app)
        assertTrue(prefs.putString("tile_style", "unknown"))
        assertEquals(TileStyle.duotone, ShellPreferences(prefs, null).read().tiles)
        for (style in TileStyle.entries) {
            assertTrue(ShellPreferences(prefs, null).tileStyle(style))
            assertEquals(style.name, prefs.string("tile_style"))
            assertEquals(style, ShellPreferences(FlutterSharedPrefsStore(app), null).read().tiles)
        }
        val ids = listOf("files", "terminal", "subagents", "schedules", "plugins",
            "community", "workspaces", "models", "phone")
        assertEquals(FeatureKind.entries.toSet(), ids.mapNotNull(::featureKind).toSet())
        assertNull(featureKind("forum"))
        assertNull(featureKind("agent-team"))
    }

    @Test fun simulatedUninstallPublishesDeclineBeforeResetAndOnlyRollsBackAProvenPrecommitFailure(): Unit =
        runBlocking {
            val store = FlutterSharedPrefsStore(app)
            val setup = OnboardingPrefs(store)
            val remote = ChatViewPrefs(store, "ssh", "server")
            assertTrue(remote.saveSelection("remote-chat"))
            assertTrue(setup.declineLocal(false))
            for (intact in listOf(true, false)) {
                val result = runCatching {
                    resetLocalRuntime(store, uninstall = true, originalIntact = { intact }) {
                        assertTrue(setup.read().localDeclined)
                        error("fake reset failed")
                    }
                }
                assertEquals("fake reset failed", result.exceptionOrNull()?.message)
                assertEquals(!intact, setup.read().localDeclined)
                assertEquals("remote-chat", remote.loadSelection())
            }
            resetLocalRuntime(store, uninstall = true, originalIntact = { false }) {}
            assertEquals("remote-chat", remote.loadSelection())
            assertTrue(setup.read().localDeclined)
        }

    @Test fun simulatedResetRetiresOnlyTheConfirmedLocalSelectionAndPreservesRemotePreferences(): Unit = runBlocking {
        val store = FlutterSharedPrefsStore(app)
        val local = ChatViewPrefs(store, "local", "local")
        val remote = ChatViewPrefs(store, "ssh", "server")
        val setup = OnboardingPrefs(store)
        assertTrue(setup.declineLocal(false))
        assertTrue(local.saveSelection("old-chat"))
        resetLocalRuntime(store, uninstall = false, originalIntact = { false }) {}
        assertNull(local.loadSelection())
        assertFalse(setup.read().localDeclined)
        assertTrue(local.saveSelection("old-chat"))
        resetLocalRuntime(store, uninstall = false, originalIntact = { false }) {
            assertTrue(remote.saveSelection("new-selection"))
        }
        assertEquals("new-selection", remote.loadSelection())
    }

    private val app get() = RuntimeEnvironment.getApplication()
    private val url = "http://127.0.0.1:2323"

    @Test fun completedLocalAccountSurvivesRelaunchWithoutOverridingAnExplicitOrLegacySkip() {
        val store = FlutterSharedPrefsStore(app)
        val prefs = OnboardingPrefs(store)
        assertTrue(prefs.acknowledge(LaunchPage.Channels))
        val engine = EngineReport("installed", null, "current", "current", false, true, false)
        fun restart() = OnboardingPrefs(FlutterSharedPrefsStore(app)).read().initialPage(engine, false, false)
        assertEquals(LaunchPage.Key, restart())
        assertTrue(prefs.accountSetup(true))
        assertTrue(store.putString("app_language", "zh"))
        assertEquals(LaunchPage.Home, restart())
        assertTrue(prefs.accountSetup(false))
        assertEquals(LaunchPage.Key, restart())

        assertTrue(prefs.accountSetup(true))
        assertTrue(prefs.skipKey(true))
        assertTrue(prefs.accountSetup(false))
        assertEquals(LaunchPage.Home, restart())
        assertTrue(prefs.skipKey(false))
        assertEquals(LaunchPage.Key, restart())

        assertTrue(store.putBoolean("onboarding_key_skipped", true))
        assertTrue(prefs.accountSetup(true))
        assertTrue(prefs.accountSetup(false))
        assertEquals(LaunchPage.Home, restart())
    }

    @Test fun flutterFirstPromptWaitsForSelectionsAcrossHostSwitchesAndRestarts(): Unit = runBlocking {
        val store = FlutterSharedPrefsStore(app)
        val pref = "new_chat_owed_setup_v1"
        assertTrue(store.putString(pref, """{
          "[\"local\",\"local\",\"fresh\"]":{"preset":"minimal","permission":"read-only",
              "model":{"provider":"custom-gw","model":"flash","reasoningEffort":"high"}},
          "[\"ssh\",\"same\",\"fresh\"]":{"permission":"workspace-write"}
        }"""))
        val local = PendingChatSetups.load(store, "local", "local")
        val remote = PendingChatSetups.load(store, "ssh", "same")
        assertFalse(PendingChatSetups.load(store, "relay", "same").contains("fresh"))
        assertFalse(PendingChatSetups.load(store, "local", "engine-same").contains("fresh"))
        val calls = mutableListOf<String>()
        suspend fun send(picks: PendingChatSetups, permitted: Boolean) {
            picks.settle("fresh", { true }, { calls.add(it) }, {
                calls.add(it)
                check(permitted)
            }, {
                assertEquals(ModelSelection("custom-gw", "flash", "high"), it)
                calls.add(it.model)
            })
            calls.add("prompt")
        }
        assertTrue(runCatching { send(local, false) }.isFailure)
        assertEquals(listOf("minimal", "read-only"), calls)
        assertEquals("workspace-write", remote.get("fresh").permission)
        val restarted = PendingChatSetups.load(store, "local", "local")
        assertNull(restarted.get("fresh").preset)
        send(restarted, true)
        assertEquals(listOf("minimal", "read-only", "read-only", "flash", "prompt"), calls)
        assertFalse(PendingChatSetups.load(store, "local", "local").contains("fresh"))
        send(remote, true)
        assertEquals("workspace-write", calls[calls.lastIndex - 1])
        assertFalse(store.contains(pref))
    }

    @Test fun aReportedModelRetiresOnlyItsOwnFirstSendChoiceBeforeReadback(): Unit = runBlocking {
        val store = FlutterSharedPrefsStore(app)
        val picks = PendingChatSetups.load(store, "local", "model-login")
        val owed = PendingChatSetup("minimal", "read-only", ModelSelection("fixture", "alt"))
        picks.put("changed", owed)
        picks.put("other", owed)
        val secondLogin = PendingChatSetups.load(store, "local", "other-login")
        secondLogin.put("changed", owed)

        // The Host reported t1. Closing after a timeout must not reapply alt on send.
        picks.retireModel("changed") { true }
        val reopened = PendingChatSetups.load(store, "local", "model-login")
        assertEquals(owed.copy(model = null), reopened.get("changed"))
        assertEquals(owed, reopened.get("other"))
        assertEquals(owed, PendingChatSetups.load(store, "local", "other-login").get("changed"))
        val applied = mutableListOf<String>()
        reopened.settle("changed", { true }, { applied.add(it) }, { applied.add(it) },
            { fail("Must never apply the old model before sending") })
        assertEquals(listOf("minimal", "read-only"), applied)

        // The registration can retire while another draft is writing its preferences.
        var current = true
        viewPrefsLock.lock()
        val cleanup = try {
            launch(start = CoroutineStart.UNDISPATCHED) { reopened.retireModel("other") { current } }
        } finally {
            current = false
            viewPrefsLock.unlock()
        }
        cleanup.join()
        assertEquals(owed, PendingChatSetups.load(store, "local", "model-login").get("other"))
    }

    @Test fun onlyTheSameLoginCanSettleTheStillPendingSelection(): Unit = runBlocking {
        val store = FlutterSharedPrefsStore(app)
        val pending = PendingChatSetups.load(store, "computer", "desk:42")
        val choice = PendingChatSetup(permission = "read-only", model = ModelSelection("provider", "model"))
        for (i in 0..20) pending.put("draft-$i", choice)
        assertFalse(pending.contains("draft-0"))
        val stale = PendingChatSetups.load(store, "computer", "desk:42")
        var live = true
        var models = 0
        assertTrue(runCatching {
            pending.settle("draft-20", { live }, { fail() }, { live = false }, { models++ })
        }.isFailure)
        assertEquals(0, models)
        assertEquals(choice, pending.get("draft-20"))
        pending.put("draft-20", choice.copy(model = null))
        assertTrue(runCatching { stale.put("draft-20", PendingChatSetup()) }.isFailure)
        val reopened = PendingChatSetups.load(store, "computer", "desk:42")
        assertEquals(choice.copy(model = null), reopened.get("draft-20"))
    }

    @Test fun communityReadsTheShippedFeedAndPreservesNewerFlutterCacheAcrossOfflineStarts(): Unit = runBlocking {
        val prefs = FlutterSharedPrefsStore(app)
        val bundle = app.assets.open("community.json").bufferedReader().use { it.readText() }
        val shipped = CommunityFeed.parse(bundle)
        assertTrue(shipped.prompts.isNotEmpty())
        assertTrue(shipped.plugins.isNotEmpty())
        assertTrue(shipped.groups.isEmpty())
        var now = 200000000L
        val attempted = mutableListOf<String>()
        var rev = 6L
        val source = CommunityStore(prefs, { bundle }, now = { now }, fetch = { url ->
            attempted += url
            if (url.contains("raw.githubusercontent.com")) "broken"
            else """{"schema":1,"revision":$rev}"""
        })
        assertEquals(shipped, source.cached())
        assertEquals(6L, source.refresh(shipped)?.revision)
        assertEquals(2, attempted.size)
        assertEquals("jsdelivr", prefs.string("community.source"))
        assertEquals(now, prefs.long("community.fetchedAt"))
        val fromCache = checkNotNull(source.cached())
        assertEquals(6L, fromCache.revision)
        now += 6 * 60 * 60 * 1000 - 1
        assertEquals(fromCache, source.refresh(fromCache))
        assertEquals(2, attempted.size)
        rev = 4
        now++
        assertEquals(fromCache, source.refresh(fromCache))
        assertEquals(3, attempted.size)
        assertTrue(attempted.last().contains("cdn.jsdelivr.net"))
        val offline = CommunityStore(prefs, { bundle }, fetch = { error("offline") })
        assertEquals(fromCache, offline.refresh(offline.cached(), force = true))
        prefs.putString("community.feed", "broken")
        assertEquals(shipped, offline.cached())
    }

    @Test fun aSingleRefreshRateNeverVotesForAWindowModeAndMaxKeepsItsResolution() {
        val base = ShellDisplayMode(1, 1080, 2280, 60f)
        val otherResolution = ShellDisplayMode(2, 1440, 3200, 144f)
        val high = base.copy(id = 3, hz = 120f)
        val fixed = listOf(base, base.copy(id = 4), otherResolution, high.copy(hz = Float.NaN))
        assertEquals(0, bestDisplayMode(base, fixed))
        assertEquals(3, bestDisplayMode(base, fixed + high))
        assertEquals(3, bestDisplayMode(high, fixed + high))
    }

    @Test fun pushAndPopUseOneFullWidthAndAQuarterWidthRecessionUnlessMotionIsOff() {
        val standard = ShellPageMotion(enabled = true, fluid = false)
        assertEquals(300, standard.duration)
        assertEquals(720, standard.offset(720, foreground = true))
        assertEquals(-180, standard.offset(720, foreground = false))
        assertEquals(360, ShellPageMotion(enabled = true, fluid = true).duration)
        val reduced = ShellPageMotion(enabled = false, fluid = true)
        assertEquals(0, reduced.duration)
        assertEquals(0, reduced.offset(720, foreground = true))
        assertEquals(0, reduced.offset(720, foreground = false))
    }

    @Test fun effectsFollowTheModeAndResetDormantOverridesWithoutTouchingAutoStart() {
        val store = FlutterSharedPrefsStore(app)
        val prefs = ShellPreferences(store, null)
        assertEquals(ChatMotion(), prefs.read().chat.motion)
        assertTrue(prefs.performance(PerformanceMode.Full))
        val full = ChatMotion(fluid = true, progressiveBlur = true, textShimmer = true, dynamicToolbar = true)
        assertEquals(full, prefs.read().chat.motion)
        assertTrue(prefs.set(SwitchKey.AutoStart, false))
        assertTrue(store.putBoolean("performance.text_scramble", true))
        assertTrue(prefs.set(SwitchKey.Blur, false))
        assertEquals(full.copy(progressiveBlur = false, textScramble = true), prefs.read().chat.motion)
        assertTrue(prefs.set(SwitchKey.Animations, false))
        assertEquals(ChatMotion(), prefs.read().chat.motion)
        assertTrue(SwitchKey.TextScramble in prefs.read().overrides)
        assertTrue(prefs.resetEffects())
        assertEquals(full, prefs.read().chat.motion)
        assertFalse(prefs.read().autoStart)
        assertFalse(store.contains("performance.text_scramble"))
        assertTrue(prefs.performance(PerformanceMode.Light))
        assertTrue(prefs.set(SwitchKey.Fluid, true))
        assertEquals(ChatMotion(), prefs.read().chat.motion)
        assertTrue(prefs.set(SwitchKey.Animations, true))
        assertEquals(ChatMotion(fluid = true), ShellPreferences(store, null).read().chat.motion)
        assertTrue(effectKeys.all { it.settingsPage == ShellPage.Performance })
    }

    @Test fun tableTintReadsTheExistingPreferenceAndPersistsEachChoice() {
        val store = FlutterSharedPrefsStore(app)
        assertTrue(store.putString("chat.table_tint", "unknown"))
        assertEquals(ChatTableTint.Follow, ShellPreferences(store, null).read().chat.tableTint)
        for (tint in ChatTableTint.entries) {
            assertTrue(ShellPreferences(store, null).tableTint(tint))
            assertEquals(tint.pref, store.string("chat.table_tint"))
            assertEquals(tint, ShellPreferences(store, null).read().chat.tableTint)
        }
    }

    @Test fun feedbackMigratesOldPreferencesIndependentlyWithoutForgettingStreamChoice() {
        val store = FlutterSharedPrefsStore(app)
        val prefs = ShellPreferences(store, null)
        assertEquals(FeedbackPreferences(), prefs.read().feedback)
        assertTrue(store.putBoolean("feel.haptics", false))
        assertTrue(store.putBoolean("feel.sounds", false))
        assertEquals(FeedbackPreferences(false, true, false), prefs.read().feedback)
        assertTrue(prefs.set(SwitchKey.StreamHaptics, false))
        assertTrue(prefs.set(SwitchKey.Haptics, true))
        assertEquals(FeedbackPreferences(true, false, false), prefs.read().feedback)
        assertEquals(false, store.boolean("feel.stream_haptics"))
    }

    @Test fun interfacePersistsTheFlutterHomeAndIndependentWebLayoutBeforeRendering() {
        val store = FlutterSharedPrefsStore(app)
        val prefs = ShellPreferences(store, null)
        assertFalse(prefs.read().webHome)
        assertTrue(prefs.read().webPhoneLayout)
        assertTrue(store.putString("ui.mode", "web"))
        assertTrue(prefs.read().webHome)
        assertTrue(prefs.phoneLayout(false))
        assertTrue(prefs.interfaceMode(false))
        assertEquals("native", store.string("ui.mode"))
        assertEquals(false, store.boolean("web_phone_layout"))
        assertTrue(prefs.interfaceMode(true))
        assertTrue(ShellPreferences(store, null).read().webHome)
        assertFalse(ShellPreferences(store, null).read().webPhoneLayout)
        assertTrue(store.putString("ui.mode", "unknown"))
        assertFalse(prefs.read().webHome)
    }

    @Test fun settingsEditorsPreserveFlutterTextScaleAndRecentSearchStorage() {
        val store = FlutterSharedPrefsStore(app)
        assertTrue(store.putDouble("chat_text_scale", 17.5 / 16))
        assertTrue(store.putStringList("settings_search.recent", listOf("phone", "voice", "dark", "ssh", "size")))
        val prefs = ShellPreferences(store, null)
        assertEquals("17.5", chatSizeLabel(prefs.read().chat.textScale))
        assertTrue(prefs.textSize(checkNotNull(parseChatSize(" 18.25 "))))
        assertEquals(18.25 / 16, checkNotNull(store.double("chat_text_scale")), 0.0)
        assertEquals("18.25", chatSizeLabel(prefs.read().chat.textScale))
        for (text in listOf("7.9", "32.0001", "1e1", "NaN", "8.", "", "8px")) assertNull(text, parseChatSize(text))
        assertEquals(8.0, checkNotNull(parseChatSize("8")), 0.0)
        assertEquals(32.0, checkNotNull(parseChatSize("32.0")), 0.0)
        assertTrue(prefs.textSize(16))
        assertEquals("16", chatSizeLabel(prefs.read().chat.textScale))
        assertTrue(prefs.rememberSearch(" voice "))
        assertTrue(prefs.rememberSearch("language"))
        assertEquals(listOf("language", "voice", "phone", "dark", "ssh"), prefs.read().recentSearches)
    }

    @Test fun localThemeSelectionSurvivesUpgradeAndRejectsDuplicateImports() {
        val files = Files.createTempDirectory("themes").toFile()
        try {
            val library = LocalThemeLibrary(files)
            val folder = files.resolve("themes/user-paper").apply { check(mkdirs()) }
            val manifest = folder.resolve("theme.json")
            manifest.writeText("""{"schema":1,"id":"paper","name":"Personal"}""")
            val restored = checkNotNull(library.selected("user-paper"))
            assertEquals(folder.canonicalPath, restored.folderPath)
            assertEquals("paper", restored.publicId)
            assertNull(library.selected("user-../paper"))
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use {
                it.putNextEntry(ZipEntry("wrapped/theme.json"))
                it.write("""{"schema":1,"id":"other","name":"Other"}""".toByteArray())
            }
            val archive = bytes.toByteArray()
            assertEquals("user-other", library.install(archive.inputStream()))
            assertTrue(runCatching { library.install(archive.inputStream()) }.isFailure)
            manifest.writeText("{}")
            assertNull(library.selected("user-paper"))
            assertEquals("user-other", library.installed().single().id)
            assertEquals("paper", library.selected("paper")?.id)
        } finally {
            files.deleteRecursively()
        }
    }

    @Test fun optingOutOfStartupRestorationKeepsTheOriginalRemoteAndSessionUntilAnExplicitChoice() {
        val store = FlutterSharedPrefsStore(app)
        val prefs = OnboardingPrefs(store)
        val auto = "remote_auto_connect_on_startup"
        for (kind in listOf("ssh", "computer", "relay")) {
            val original = """{"kind":"$kind","id":"host","name":"My host"}"""
            assertTrue(store.putString("active_host", original))
            assertTrue(store.putBoolean(auto, false))
            assertTrue(ChatViewPrefs(store, kind, "host").saveSelection("remote-only"))
            assertNull(prefs.previousRemote())
            prefs.rememberLogin(null, automatic = true)
            assertEquals(original, store.string("active_host"))
            assertNull(ChatViewPrefs(store, "local", "local").loadSelection())
            assertTrue(store.putBoolean(auto, true))
            val resumed = checkNotNull(OnboardingPrefs(store).previousRemote())
            assertEquals(kind, resumed.kind)
            assertEquals("host", resumed.id)
            assertEquals("remote-only", ChatViewPrefs(store, resumed.kind, resumed.id).loadSelection())

            assertTrue(store.putBoolean(auto, false))
            prefs.rememberLogin(RemoteProfile(kind, "other"))
            assertTrue(store.putBoolean(auto, true))
            assertEquals("other", prefs.previousRemote()?.id)
            assertTrue(store.putBoolean(auto, false))
            prefs.rememberLogin(null)
            assertTrue(store.putBoolean(auto, true))
            assertNull(prefs.previousRemote())
        }
    }

    private class TerminalHost : DshCarrier {
        var path = "/beta"
        var terminalRequests = 0
        var directoryReads = 0
        var creates = 0
        var legacy = false
        var mayRead = true
        var blank = true
        var includeExisting = false
        var hideExisting = false
        var failWorkspace = false
        override fun allowsEndpoint(endpoint: String) = mayRead || endpoint != "workspace/follow"
        override val kind = "fake"
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) = when (endpoint) {
            "session/list" -> DshRpcResult.Ok(buildJsonObject {
                putJsonArray("items") {
                    if (includeExisting && !hideExisting) addJsonObject { put("sessionId", "existing-chat"); put("blank", false) }
                    if (creates > 0) addJsonObject { put("sessionId", "terminal-owner"); put("blank", blank) }
                }
            })
            "hostTerminal/capabilities" -> {
                terminalRequests++
                DshRpcResult.Ok(buildJsonObject { put("hostTerminal", !legacy) })
            }
            "session/create" -> {
                check(legacy)
                creates++
                DshRpcResult.Ok(buildJsonObject { put("sessionId", "terminal-owner") })
            }
            else -> DshRpcResult.Error(DshRemoteException("remote/unknown-method", endpoint))
        }
        override suspend fun openLink(options: DshMuxOptions) = object : DshMuxLink {
            private lateinit var receive: DshMuxFrameHandler
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { receive = onFrame }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                if (endpoint != "workspace/follow") {
                    check(includeExisting)
                    return
                }
                directoryReads++
                if (failWorkspace) {
                    receive(Json.parseToJsonElement(
                        """{"streamId":"$streamId","type":"error","error":{"code":"workspace/failed","message":"failed"}}""",
                    ).jsonObject)
                    return
                }
                receive(Json.parseToJsonElement("""{"streamId":"$streamId","type":"item","value":{
                    "type":"baseline","value":{"items":[
                     {"workspaceId":"a","title":"Alpha","path":"/alpha","sessionIds":[]},
                     {"workspaceId":"b","title":"Beta","path":"$path","sessionIds":[]}
                    ]}}}""").jsonObject)
            }
            override fun cancel(streamId: String) = Unit
            override fun endUplink(streamId: String) = error("no uplink")
            override fun sendItem(streamId: String, value: JsonElement?) = error("no uplink")
            override suspend fun close(code: Int, reason: String) = Unit
        }
    }

    private fun withTerminalHost(test: (ChatHostModel, TerminalHost) -> Unit) {
        val model = ChatHostModel(app)
        val carrier = TerminalHost()
        fun waitUntil(ready: () -> Boolean) {
            val main = shadowOf(Looper.getMainLooper())
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!ready() && System.nanoTime() < deadline) {
                main.idle()
                Thread.sleep(5)
            }
            assertTrue(ready())
        }
        model.foreground(true)
        assertTrue(model.connectRemote(null) {
            ChatConnection.relay("terminal-visit", carrier, MutableStateFlow(false), { true }, {})
        })
        try {
            waitUntil { !model.connecting }
            model.foreground(false)
            model.foreground(true)
            waitUntil { model.workspaceActions != null }
            test(model, carrier)
        } finally {
            if (model.connected) model.disconnect()
            // A workspace choice queues a non-cancellable preference write. Its
            // completion releases the shared lock on Main, which Robolectric
            // stops pumping as soon as this test returns.
            shadowOf(Looper.getMainLooper()).idle()
            waitUntil { !viewPrefsLock.isLocked }
        }
    }

    @Test fun draftTerminalSurvivesChatRoutePauseAndRechecksTheSelectedFolderBeforeOpening() =
        withTerminalHost { model, carrier ->
            model.filterWorkspace(checkNotNull(model.workspaceActions), "b")
            val target = checkNotNull(model.captureDraftTerminal(carrier))
            assertEquals("/beta", target.folder.cwd)
            model.foreground(false)
            assertNull(model.workspaceActions)
            assertNull(model.drawer?.workspaceId)
            assertNull(model.captureDraftTerminal(carrier))
            assertTrue(target.owns(model, carrier))
            runBlocking { target.open(model, carrier) { true } }
            assertEquals(1, carrier.terminalRequests)
            carrier.path = "/moved"
            assertTrue(runCatching { runBlocking { target.open(model, carrier) { true } } }.isFailure)
            assertEquals(3, carrier.directoryReads)
            assertEquals(1, carrier.terminalRequests)
            assertEquals(0, carrier.creates)
            assertNull(model.selection)
            model.disconnect()
            assertFalse(target.owns(model, carrier))
        }

    @Test fun legacyAgentTerminalUsesOnlyItsOwnBlankOwnerAfterTheDirectoryPauses() =
        withTerminalHost { model, carrier ->
            carrier.legacy = true
            model.foreground(false)
            assertNull(model.workspaceActions)
            fun open() = runBlocking {
                io.github.kouzakiumi.dsh_pocket.terminal.agentTerminal(carrier, "/work", current = { true }) {
                    model.terminalSession(carrier, null) { true }
                }
            }
            carrier.mayRead = false
            assertTrue(runCatching { open() }.isFailure)
            assertEquals(0, carrier.creates)
            carrier.mayRead = true
            repeat(2) { open() }
            assertEquals(1, carrier.creates)
            carrier.blank = false
            assertTrue(runCatching { open() }.isFailure)
            assertEquals(1, carrier.creates)
            assertNull(model.selection)
            assertNull(model.workspaceActions)
        }

    @Test fun legacyAgentTerminalWorksWhenDirectoryNotReadyAndFallsBackWhenSelectedChatIsArchived() =
        withTerminalHost { model, carrier ->
            fun awaitCondition(ready: () -> Boolean) {
                val main = shadowOf(Looper.getMainLooper())
                val deadline = System.nanoTime() + 5_000_000_000L
                while (!ready() && System.nanoTime() < deadline) {
                    main.idle()
                    Thread.sleep(5)
                }
                assertTrue(ready())
            }
            carrier.legacy = true
            carrier.includeExisting = true
            model.refresh()
            awaitCondition { model.sessions.any { it.sessionId == "existing-chat" } }
            model.open("existing-chat")
            awaitCondition { model.selection?.id == "existing-chat" }
            val selected = checkNotNull(model.selection)
            assertEquals("existing-chat", runBlocking { model.terminalSession(carrier, selected) { true } })
            assertEquals(0, carrier.creates)

            carrier.failWorkspace = true
            model.followWorkspace()
            awaitCondition { model.workspaceFailed }
            val readsBefore = carrier.directoryReads
            carrier.failWorkspace = false
            carrier.hideExisting = true
            assertEquals("terminal-owner", runBlocking { model.terminalSession(carrier, selected) { true } })
            assertEquals(1, carrier.creates)
            assertTrue(carrier.directoryReads > readsBefore)
        }

    @Test fun interruptedTransferDoesNotRetireTheOldLoginOrAcceptItsLateCallback() {
        val model = ChatHostModel(app)
        val releases = AtomicInteger()
        fun login(current: Boolean = true, lost: MutableStateFlow<Boolean> = MutableStateFlow(false)): ChatConnection {
            val desktop = HttpWsCarrier("http://127.0.0.1:1/")
            return ChatConnection.forwarded(RemoteProfile("computer", "same"), 0, 0, "",
                lost, { current }, { releases.incrementAndGet() },
                hasDsh = false, agents = { desktop })
        }
        fun settled(count: Int) {
            val main = shadowOf(Looper.getMainLooper())
            val limit = System.nanoTime() + 5_000_000_000L
            while ((model.connecting || releases.get() != count) && System.nanoTime() < limit) {
                main.idle()
                Thread.sleep(5)
            }
            assertFalse(model.connecting)
            assertEquals(count, releases.get())
        }
        assertFalse(model.connectRemote(null) { error("no active login screen") })
        model.foreground(true)
        assertTrue(model.firstLogin)
        assertTrue(model.connectRemote(null) { login() })
        settled(0)
        assertFalse(model.firstLogin)
        val original = checkNotNull(model.carrier)
        val firstId = model.loginIdentity
        val originalHints = checkNotNull(model.agentCommandInventory)
        model.foreground(false)
        assertTrue(model.agentOnly)
        assertNull(model.localOrigin)
        assertFalse(model.connectRemote(null) { error("stale caller") })
        assertTrue(model.connectRemote(original) { login(current = false) })
        settled(1)
        assertTrue(model.loginFailed)
        assertFalse(model.localLoginFailed)
        assertFalse(model.remoteLost)
        assertSame(original, model.carrier)
        assertEquals(firstId, model.loginIdentity)
        assertSame(originalHints, model.agentCommandInventory)
        assertTrue(model.connectRemote(original) { login() })
        settled(2)
        assertFalse(model.loginFailed)
        assertNotSame(original, model.carrier)
        assertNotEquals(firstId, model.loginIdentity)
        assertNotSame(originalHints, checkNotNull(model.agentCommandInventory))
        assertFalse(model.connectRemote(original) { error("late completion") })
        model.disconnect()
        settled(3)
        assertFalse(model.connected)
        assertNull(model.agentCommandInventory)
        assertFalse(model.firstLogin)
        assertFalse(model.maySignInLocally)

        val lost = MutableStateFlow(false)
        model.foreground(true)
        assertTrue(model.connectRemote(null) { login(lost = lost) })
        settled(3)
        lost.value = true
        settled(4)
        assertTrue(model.remoteLost)
        assertFalse(model.loginFailed)
        assertFalse(model.localLoginFailed)
        assertFalse(model.maySignInLocally)
        model.disconnect()
        assertFalse(model.loginFailed)
        assertFalse(model.maySignInLocally)
    }

    @Test fun firstPromptSurvivesRestartAfterAllocationEvenWithoutPendingOptions(): Unit = runBlocking {
        val store = FlutterSharedPrefsStore(app)
        val owner = ChatViewPrefs(store, "ssh", "one")
        assertTrue(owner.saveSelection("allocated"))
        assertTrue(owner.saveDraft("allocated", "unsent"))
        val rows = listOf(SessionSummary("allocated", Instant.EPOCH, running = false, blank = true, agentAvailable = true))
        val live = WorkspaceSnapshot(emptyList(), emptyList(), emptySet())
        val view = ChatViewPersistence.remote(store, this, RemoteProfile("ssh", "one"))
        assertFalse(view.pendingSetup.contains("allocated"))
        assertNull(view.takeChatRestore(rows, null))
        assertEquals("allocated", view.takeChatRestore(rows, live))
        assertEquals("unsent", view.drafts.take("allocated")?.text)
        assertNull(view.takeChatRestore(rows, live))
        assertTrue(ChatViewPrefs(store, "computer", "other").saveSelection("allocated"))
        val other = ChatViewPersistence.remote(store, this, RemoteProfile("computer", "other"))
        assertNull(other.takeChatRestore(rows, live))
    }

    @Test fun sshBookmarkRetargetCannotRestoreTheOtherServersSameSessionOrFirstSendChoices(): Unit = runBlocking {
        val store = FlutterSharedPrefsStore(app)
        val previous = RemoteProfile("ssh", "box")
        val moved = RemoteProfile("ssh", "box", viewId = "box@" + "a".repeat(64))
        val prefs = OnboardingPrefs(store)
        prefs.rememberLogin(previous)
        val first = ChatViewPrefs(store, "ssh", "box")
        val original = PendingChatSetup("minimal", "read-only", ModelSelection("provider", "A1"))
        assertTrue(first.saveSelection("same"))
        assertTrue(first.saveDraft("same", "server A"))
        assertTrue(first.saveDraft(NEW_DRAFT, "A unsent"))
        assertTrue(first.saveWorkspace(WorkspacePrefs(selected = "project-a")))
        assertTrue(store.putString("agent_backend.ssh.box", "codex"))
        PendingChatSetups.load(store, "ssh", "box").put("same", original)
        val rows = listOf(SessionSummary("same", Instant.EPOCH, running = false, blank = false, agentAvailable = true))
        val registry = WorkspaceSnapshot(emptyList(), emptyList(), emptySet())

        val other = ChatViewPersistence.remote(store, this, moved)
        prefs.rememberLogin(moved)
        assertEquals("box", prefs.previousRemote()?.id)
        assertEquals("ssh:" + moved.viewId, other.hostId)
        assertNull(other.takeChatRestore(rows, registry))
        assertNull(other.drafts.take("same"))
        assertNull(other.drafts.take(NEW_DRAFT))
        assertNull(other.state.prefs.selected)
        assertNull(other.engine.selected)
        assertFalse(other.pendingSetup.contains("same"))
        other.drafts.save("same", "server B", null)
        val next = PendingChatSetup(model = ModelSelection("provider", "B1"))
        other.pendingSetup.put("same", next)

        val back = ChatViewPersistence.remote(store, this, previous)
        assertEquals("same", back.takeChatRestore(rows, registry))
        assertEquals("server A", back.drafts.take("same")?.text)
        assertEquals("A unsent", back.drafts.take(NEW_DRAFT)?.text)
        assertEquals("project-a", back.state.prefs.selected)
        assertEquals("codex", back.engine.selected)
        assertEquals(original, back.pendingSetup.get("same"))
        val reopened = ChatViewPersistence.remote(store, this, moved)
        assertEquals("server B", reopened.drafts.take("same")?.text)
        assertEquals(next, reopened.pendingSetup.get("same"))
    }

    @Test fun remoteProfilesWithTheSameDeviceIdAreSeparatedByKind(): Unit = runBlocking {
        val store = FlutterSharedPrefsStore(app)
        for (kind in listOf("ssh", "relay", "computer")) {
            assertTrue(ChatViewPrefs(store, kind, "one").saveWorkspace(WorkspacePrefs(selected = kind)))
        }
        assertTrue(ChatViewPrefs(store, "computer", "one").saveSelection("before-upgrade"))
        for (kind in listOf("ssh", "relay", "computer")) {
            val view = ChatViewPersistence.remote(store, this, RemoteProfile(kind, "one"))
            assertEquals("$kind:one", view.hostId)
            assertEquals(kind, view.state.prefs.selected)
            val rows = listOf(SessionSummary("before-upgrade", Instant.EPOCH, running = false, blank = false, agentAvailable = true))
            assertEquals(if (kind == "computer") "before-upgrade" else null,
                view.state.takeRestore(rows, WorkspaceSnapshot(emptyList(), emptyList(), emptySet())))
        }
    }

    @Test fun onlyAnActiveManagedLoginMayEvenOpenTheDeviceVault(): Unit = runBlocking {
        var reads = 0
        suspend fun attempt(connection: ChatConnection, signingIn: Boolean = true) {
            try {
                assertEquals(0, connection.restoreProviderKeys({ reads++; null }) { signingIn })
            } finally { connection.close() }
        }
        fun managed(safe: Boolean = false, live: Boolean = true) = ChatConnection.local(
            2323, "dsh-auth-test=fixture", ManagedEngineRun(url, "test", safe) { live })
        attempt(ChatConnection.local(2323, "dsh-auth-test=fixture", null))
        val relay = HttpWsCarrier("http://127.0.0.1:2323/")
        attempt(ChatConnection.relay("paired", relay, MutableStateFlow(false), { true }) { relay.close() })
        for (kind in listOf("ssh", "computer")) {
            attempt(ChatConnection.forwarded(RemoteProfile(kind, "other"), 2323, 2323, "dsh-auth-test=fixture",
                MutableStateFlow(false), { true }, {}))
        }
        attempt(managed(safe = true))
        attempt(managed(live = false))
        attempt(managed(), signingIn = false)
        assertEquals(0, reads)
        attempt(managed())
        assertEquals(1, reads)
    }

    @Test fun providerWritesStayInsideTheCurrentDeviceLogin(): Unit = runBlocking {
        val records = mutableMapOf("ssh_secret" to "unrelated")
        val backing = object : SecretStore {
            override suspend fun contains(key: String) = key in records
            override suspend fun read(key: String) = records[key]
            override suspend fun readAll() = records.toMap()
            override suspend fun write(key: String, value: String) { records[key] = value }
            override suspend fun delete(key: String) { records.remove(key) }
            override suspend fun deleteAll() = records.clear()
        }
        var live = true
        val editor = ManagedProviderStore(backing) { live }
        editor.write("provider_key_route", "new")
        assertTrue(runCatching { editor.read("provider_key_route") }.isFailure)
        assertTrue(runCatching { editor.readAll() }.isFailure)
        assertTrue(runCatching { editor.deleteAll() }.isFailure)
        assertTrue(runCatching { editor.delete("ssh_secret") }.isFailure)
        live = false
        assertTrue(runCatching { editor.delete("provider_key_route") }.isFailure)
        assertTrue(runCatching { editor.write("deepseek_api_key", "late") }.isFailure)
        assertEquals(mapOf("ssh_secret" to "unrelated", "provider_key_route" to "new"), records)
        fun binding(url: String = "https://example.test/v1", key: String = "fixture", header: String = "test") =
            ProviderKeyBinding("route", ProviderProtocol.Completions, url, "ROUTE_API_KEY", key, mapOf("X-Team" to header))
        assertTrue(backing.matchesDestination(binding()))
        records["phone_operator_binding_route"] = providerKeyRecord(binding()).toString()
        assertTrue(backing.matchesDestination(binding()))
        assertFalse(backing.matchesDestination(binding("https://other.test/v1")))
        assertFalse(backing.matchesDestination(binding(key = "changed")))
        assertFalse(backing.matchesDestination(binding(header = "other")))
    }

    @Test fun rejectCredentialsInUrlsAndNonCanonicalLocalAddresses() {
        for (invalid in listOf(
            "2323", "http://127.0.0.1:+2323", "http://127.0.0.1:02323", "http://127.0.0.1:0",
            "http://127.0.0.1:65536", "http://localhost:2323", "$url@other", "$url/?token=test",
            "$url/extra", "https://127.0.0.1:2323/", "http://user@127.0.0.1:2323",
        )) {
            assertThrows(IllegalArgumentException::class.java) { ManagedEngineRun(invalid, "test") { true } }
        }
        assertThrows(IllegalArgumentException::class.java) { ManagedEngineRun(url, " ") { true } }
        assertEquals("ManagedEngineRun", ManagedEngineRun("$url/", "secret") { true }.toString())
    }

    @Test fun replacementEvenOnTheSamePortRejectsTheLoginAndNoStaleRetryIsSent(): Unit = runBlocking {
        var generation = 1
        val first = ManagedEngineRun(url, "secret") { generation == 1 }
        var exchanges = 0
        suspend fun exchange(port: Int, token: String): String {
            assertEquals(2323, port)
            assertEquals("secret", token)
            exchanges++
            generation = 2
            return "cookie"
        }
        repeat(2) {
            assertTrue(runCatching { first.signIn(::exchange) }.exceptionOrNull() is IllegalStateException)
        }
        assertEquals(1, exchanges)
        assertEquals("cookie", ManagedEngineRun(url, "secret") { generation == 2 }.signIn(::exchange))
        assertEquals(2, exchanges)
    }

    @Test fun appOwnedEngineLoadsTheLegacyLocalViewWithoutAskingAHostToIdentifyItself(): Unit = runBlocking {
        val store = FlutterSharedPrefsStore(app)
        val prefs = ChatViewPrefs(store, "local", "local")
        assertTrue(prefs.saveWorkspace(WorkspacePrefs(selected = "w")))
        assertTrue(store.putString("last_session_id", "before-upgrade"))
        val carrier = HttpWsCarrier(url)
        carrier.close() // No network call can supply the view identity.
        var current = true
        val run = ManagedEngineRun(url, "secret") { current }
        val view = ChatViewPersistence.load(store, carrier, this, run)
        assertEquals("local:local", view.hostId)
        assertEquals("w", view.state.prefs.selected)
        val rows = listOf(SessionSummary("before-upgrade", Instant.EPOCH, running = false, blank = false, agentAvailable = true))
        assertEquals("before-upgrade", view.state.takeRestore(rows, WorkspaceSnapshot(emptyList(), emptyList(), emptySet())))
        current = false
        assertTrue(runCatching { ChatViewPersistence.load(store, carrier, this, run) }.isFailure)
        assertNull(ChatViewPersistence.load(store, carrier, this).hostId)
        assertEquals("before-upgrade", prefs.loadSelection())
    }

    @Test fun ticketsCanOnlyBeDeliveredToTheActualLauncher() {
        val target = ShellShortcut.Recent("local:local", "id")
        val forward = checkNotNull(ShellShortcuts.handoff(app, ShellShortcuts.entry(app, target)))
        assertEquals(ManagedTestActivity::class.java.name, forward.component?.className)
        assertNull(ShellShortcuts.take(forward))
        assertEquals(target, ShellShortcuts.take(forward, app.nativeLauncher()))
        assertNull(ShellShortcuts.take(forward, app.nativeLauncher()))
    }
}
