package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelReading
import io.github.kouzakiumi.dsh_pocket.chat.AgentSessionCatalog
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.chat.QuestionDraft
import io.github.kouzakiumi.dsh_pocket.chat.DetailPresentation
import io.github.kouzakiumi.dsh_pocket.chat.detailPresentation
import io.github.kouzakiumi.dsh_pocket.chat.panelWidth
import io.github.kouzakiumi.dsh_pocket.chat.ChatFileDraft
import io.github.kouzakiumi.dsh_pocket.chat.TurnRecovery
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicDone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicQuestion
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicStopped
import io.github.kouzakiumi.dsh_pocket.core.protocol.AutoAllowGrant
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendsSnapshot
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostReadDelay
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCreated
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionModelSnapshot
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptMode
import io.github.kouzakiumi.dsh_pocket.core.protocol.RetiredSessionOperation
import io.github.kouzakiumi.dsh_pocket.core.protocol.autoAllowOutcome
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHostModelTest {
    @Test fun sameNameChoicesCanBeDistinguishedFromThePanelAndComposerAfterTheSheetCloses() {
        val strings = L10n.forTag("zh")
        val models = listOf(ModelInfo("a", "t1", "Twins"), ModelInfo("a", "t2", "Twins"))
        val other = ProviderGroup("b", "Beta", listOf(ModelInfo("b", "t3", "Twins")))
        val catalog = ModelCatalog(null, emptyList(), listOf(ProviderGroup("a", "Alpha", models), other), emptyList())
        assertEquals("Twins (t1)", modelControlName(ModelSelection("a", "t1", null), catalog, strings))
        assertEquals("Twins (t2)", modelControlName(ModelSelection("a", "t2", null), catalog, strings))
        assertEquals("Twins", modelControlName(ModelSelection("b", "t3", null), catalog, strings))
    }

    @Test fun openingAReadOnlyPickerCannotChooseAModelForTheFirstSend() {
        val listed = ModelSelection("fixture", "p")
        val twin = ModelSelection("fixture", "t1")
        val model = ConversationModels()
        val registration = Any()
        val read = ChatModelReading(twin, null)
        model.observe(registration, null, read, pending = true)
        assertEquals(SessionModelDisplay(listed, twin), model.display(registration, null, listed))
        assertNull(model.chosen)
        model.observe(registration, null, read, pending = false)
        assertEquals(SessionModelDisplay(twin), model.display(registration, null, listed))
        assertNull(model.chosen)
        assertEquals(SessionModelDisplay(listed), model.display(Any(), null, listed))
        val live = SessionModelSnapshot(4, null)
        model.observe(registration, live, read, pending = false)
        assertNull(model.display(registration, live, listed).current)
        model.choose(listed, null)
        model.observe(registration, null, read, pending = false)
        assertEquals(twin, model.display(registration, null, null).current)
        assertEquals(listed, model.chosen)
        model.choose(null, null)
        assertEquals(SessionModelDisplay(null), model.display(registration, null, null))
    }

    @Test fun currentSessionBeatsTheStaleRowAndAConfirmedChoiceSurvivesUntilTheNextEvent() {
        val a = ModelSelection("alpha", "A1", null)
        val b = ModelSelection("beta", "B1", null)
        val byPhone = ModelSelection("alpha", "A2", "high")
        val snapshot = SessionModelSnapshot(12, b)
        assertEquals(a, resolveSessionModel(null, null, a))
        assertEquals(b, resolveSessionModel(null, snapshot, a))
        val confirmed = ConfirmedModel(byPhone, snapshot)
        assertEquals(byPhone, resolveSessionModel(confirmed, snapshot, a))
        assertEquals(a, resolveSessionModel(confirmed, SessionModelSnapshot(13, a), b))
        assertEquals(null, resolveSessionModel(confirmed, SessionModelSnapshot(14, null), a))
        // A new registration with the same wire values must not inherit the stale local override.
        assertEquals(b, resolveSessionModel(confirmed, SessionModelSnapshot(12, b), a))
    }

    @Test fun agentFolderUsesOnlyTheSelectedWorkspaceAndAllowsHostDefaultWhileLoading() {
        val rows = listOf(Workspace("a", "/a", "A", emptyList()), Workspace("b", "/b", "B", emptyList()))
        assertEquals("/b", agentWorkspacePath("b", rows))
        assertNull(agentWorkspacePath("b", emptyList()))
        assertNull(agentWorkspacePath(null, rows))
        assertNull(agentWorkspacePath("gone", rows))
        assertNull(agentWorkspacePath("b", rows + rows.last()))
    }

    @Test fun onlyTheCurrentEmptyEditorCanRequestCreationFromThePicker() {
        val row = AgentBackendInfo("codex", "Codex", false, true, auth = "ok")
        val ready = SelectedBackend(row)
        val details = SelectedBackend(row, details = true)
        assertSame(ready, EnginePickerRequest().resolve(ready))
        var empty = true
        val request = EnginePickerRequest { empty }
        assertEquals(ready.copy(newChat = true), request.resolve(ready))
        assertSame(details, request.resolve(details))
        assertEquals(SelectedBackend(null, newChat = true), request.resolve(SelectedBackend(null)))
        empty = false
        assertNull(request.resolve(ready))
    }

    @Test fun draftPickerBrowsesWithoutCreatingAndRejectsStaleResults() {
        val row = AgentBackendInfo("codex", "Codex", false, true, auth = "ok")
        val ready = SelectedBackend(row)
        val dsh = SelectedBackend(null)
        val details = SelectedBackend(row, details = true)
        val login = SelectedBackend(AgentBackendInfo("claude", "Claude", false, true, auth = "missing"))
        var current = true
        val browse = EnginePickerRequest(createNewChat = false) { current }
        val change = EnginePickerRequest { current }

        assertSame(ready, browse.resolve(ready))
        assertSame(dsh, browse.resolve(dsh))
        assertEquals(ready.copy(newChat = true), change.resolve(ready))
        assertEquals(dsh.copy(newChat = true), change.resolve(dsh))
        assertSame(details, browse.resolve(details))
        assertTrue(login.needsPage)
        assertSame(login, browse.resolve(login))
        assertSame(login, change.resolve(login))

        current = false
        assertNull(browse.resolve(ready))
        assertNull(browse.resolve(dsh))
        assertNull(browse.resolve(login))
    }

    @Test fun initialDrawerReadSharesBackoffAndRejectsLateResults(): Unit = runBlocking(HostReadDelay {}) {
        var current = true
        var calls = 0
        var failure: Exception? = DshRemoteException("not-ready", "starting")
        val directory = AgentBackendDirectory(this, { true }, readLive = {
            calls++
            failure?.let { throw it }
            current = false
            AgentBackendsSnapshot(emptyList(), emptyList())
        }) { _, _ -> error("unexpected full probe") }
        suspend fun read() = runCatching { directory.initialDrawerLive("zh") { current } }.exceptionOrNull()
        assertSame(failure, read())
        assertEquals(5, calls)
        failure = DshRemoteException("unauthorized", "expired")
        assertSame(failure, read())
        assertEquals(6, calls)
        failure = null
        assertTrue(read() is DshClosedException)
        assertTrue(read() is DshClosedException)
        assertEquals(7, calls)
    }

    @Test fun switchingAgentsKeepsEachEditorUntilLoginOrGrantChange() {
        val store = EmbeddedAgentStore()
        val engine = ChatEngineChoice("codex")
        val first = Any()
        val second = Any()
        val before = checkNotNull(store.owner(engine, first))
        assertSame(before, store.owner(engine, first))
        val changed = checkNotNull(store.owner(engine, second))
        assertNotEquals(before, changed)
        engine.select("codex", fromLogin = second)
        val loggedIn = checkNotNull(store.owner(engine, second))
        assertNotEquals(changed, loggedIn)
        engine.select("claude")
        val claude = checkNotNull(store.owner(engine, second))
        assertNotEquals(loggedIn, claude)
        engine.select(null)
        assertNull(store.owner(engine, second))
        engine.select("codex")
        assertSame(loggedIn, store.owner(engine, second))
        engine.select("claude", startFor = second)
        assertSame(claude, store.owner(engine, second))
        assertTrue(engine.takeNewChat("claude", second))
        engine.select("codex")
        assertSame(loggedIn, store.owner(engine, second))
        assertNotEquals(loggedIn, store.owner(engine, second, Any()))
        assertNull(store.owner(engine, null))
    }

    @Test(timeout = 5_000) fun drawerAndPickerJoinOneLoginProbeAndCacheOnlyBriefly(): Unit = runBlocking {
        var now = 1L
        val calls = mutableListOf<Pair<String, Boolean>>()
        val first = CompletableDeferred<AgentBackendsSnapshot>()
        val directory = AgentBackendDirectory(this, { true }, { now }) { lang, refresh ->
            calls += lang to refresh
            if (calls.size == 1) first.await() else AgentBackendsSnapshot(emptyList(), emptyList())
        }
        val drawer = async(start = CoroutineStart.UNDISPATCHED) { directory.list("zh") }
        val sheet = async(start = CoroutineStart.UNDISPATCHED) { directory.list("zh") }
        drawer.cancel()
        val result = AgentBackendsSnapshot(listOf(AgentBackendInfo("codex", "Codex", false, true)), emptyList())
        first.complete(result)
        assertSame(result, sheet.await())
        now += 2_999
        assertSame(result, directory.list("zh"))
        now++
        directory.list("zh")
        directory.list("zh", refresh = true)
        directory.list("en")
        assertNull(directory.snapshot("zh"))
        assertEquals(listOf("zh" to false, "zh" to false, "zh" to true, "en" to false), calls)
        directory.retire()
        assertNull(directory.snapshot("en"))
        assertTrue(runCatching { directory.list("en") }.exceptionOrNull() is DshClosedException)
    }

    @Test(timeout = 5_000) fun aLatePickerCanFillMissingDetectionButCannotPublishAnOlderLiveProcess(): Unit = runBlocking {
        val prefs = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PrefsStore::class.java)) { _, _, _ ->
            error("roster reads must not access disk")
        } as PrefsStore
        val catalog = AgentSessionCatalog(prefs, "test")
        val row = AgentBackendInfo("claude", "Claude", false, true, catalogScope = "a")
        val active = AgentLiveSession("claude/s1", "claude", "s1", "/w", "running", instanceId = "new", catalogScope = "a")
        val slow = CompletableDeferred<AgentBackendsSnapshot>()
        val started = CompletableDeferred<Unit>()
        var denied = false
        val directory = AgentBackendDirectory(this, { true }, readLive = {
            if (denied) throw DshRemoteException("unauthorized", "expired")
            AgentBackendsSnapshot(listOf(row.copy(installed = false, unchecked = true)), listOf(active))
        }, sessionSnapshots = catalog) { _, _ -> started.complete(Unit); slow.await() }
        val picker = async { directory.list("zh") }
        started.await()
        assertEquals(listOf(active), directory.live("zh"))
        slow.complete(AgentBackendsSnapshot(listOf(row), listOf(active.copy(instanceId = "old"))))
        val result = picker.await()
        assertEquals(listOf(row), result.backends)
        assertEquals(listOf(active), result.live)
        assertSame(result, directory.snapshot("zh"))
        denied = true
        assertTrue(runCatching { directory.live("zh") }.exceptionOrNull() is DshRemoteException)
        assertNull(catalog["claude"])
        assertNull(directory.snapshot("zh"))
    }

    @Test(timeout = 5_000) fun lastPickerLeavingCancelsTheProbeBeforeAStartupRetry(): Unit = runBlocking {
        var calls = 0
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val directory = AgentBackendDirectory(this, { true }) { _, _ ->
            calls++
            started.complete(Unit)
            try { kotlinx.coroutines.awaitCancellation() } finally { stopped.complete(Unit) }
        }
        val sheet = async { directory.list("zh") }
        started.await()
        sheet.cancel()
        stopped.await()
        assertEquals(1, calls)
        assertNull(directory.snapshot("zh"))
    }

    @Test(timeout = 5_000) fun replacingAccessOnTheSameCarrierRevokesRowsAndPendingReads(): Unit = runBlocking {
        val oldRows = AgentBackendsSnapshot(listOf(AgentBackendInfo("codex", "Codex", false, true)), emptyList())
        val newRows = oldRows.copy(backends = oldRows.backends.map { it.copy() })
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        var now = 0L
        val previous = AgentBackendDirectory(this, { true }, { now }) { _, _ ->
            if (now == 0L) oldRows else {
                started.complete(Unit)
                try { kotlinx.coroutines.awaitCancellation() } finally { stopped.complete(Unit) }
            }
        }
        val captured = previous.list("zh")
        fun canStillPick() = previous.active() && previous.snapshot("zh") === captured
        assertTrue(canStillPick())
        now += 4_000L
        val poll = async { previous.list("zh") }
        started.await()
        previous.retire()
        val replacement = AgentBackendDirectory(this, { true }) { _, _ -> newRows }
        assertSame(newRows, replacement.list("zh"))
        stopped.await()
        poll.join()
        assertTrue(poll.isCancelled)
        assertFalse(canStillPick())
        assertNull(previous.snapshot("zh"))
        assertTrue(replacement.active())
    }

    @Test(timeout = 5_000) fun aLateProbeCannotAuthenticateAReplacementLoginOrReviveADeniedSnapshot(): Unit = runBlocking {
        supervisorScope {
            val response = CompletableDeferred<AgentBackendsSnapshot>()
            val started = CompletableDeferred<Unit>()
            var current = true
            var calls = 0
            val directory = AgentBackendDirectory(this, { current }) { _, _ ->
                when (++calls) {
                    1 -> AgentBackendsSnapshot(emptyList(), emptyList())
                    2 -> throw DshRemoteException("unauthorized", "expired")
                    else -> { started.complete(Unit); response.await() }
                }
            }
            assertSame(directory.list("en"), directory.snapshot("en"))
            assertTrue(runCatching { directory.list("en", true) }.exceptionOrNull() is DshRemoteException)
            assertEquals(2, calls)
            assertNull(directory.snapshot("en"))
            val waiting = async { runCatching { directory.list("en") }.exceptionOrNull() }
            started.await()
            current = false
            response.complete(AgentBackendsSnapshot(emptyList(), emptyList()))
            assertTrue(waiting.await() is DshClosedException)
            assertNull(directory.snapshot("en"))
        }
    }

    @Test fun explicitRecoveryReusesOneRequestAndReleasesOnARealNewRunOrAChangedEnding(): Unit = runBlocking {
        val ledger = ComposerPromptLedger<RecoveryTarget>()
        val target = RecoveryTarget(9, "error", 2, 100, 200)
        val mode = TurnRecovery.RepeatText
        var request = ""
        assertTrue(runCatching {
            ledger.submit("a", target, mode) { id ->
                request = id
                assertEquals(ComposerReceipt.Sending, ledger.state("a", target, mode))
                assertFalse(ledger.submit("a", target, mode) { error("concurrent replay") })
                throw DshTransportException("lost")
            }
        }.isFailure)
        assertEquals(ComposerReceipt.Unknown, ledger.state("a", target, mode))
        assertFalse(ledger.submit("a", target, TurnRecovery.Rerun) { error("changed method") })
        assertNull(ledger.state("b", target, mode))
        assertTrue(ledger.submit("a", target, mode) { assertEquals(request, it) })
        assertEquals(ComposerReceipt.Accepted, ledger.state("a", target, mode))
        assertFalse(ledger.submit("a", target, mode) { error("accepted twice") })
        assertTrue(ledger.submit("a", target.copy(end = 300), mode) { assertNotEquals(request, it) })
        ledger.advanced("a")
        assertTrue(ledger.submit("a", target.copy(end = 300), TurnRecovery.Rerun) { assertNotEquals(request, it) })
        val again = target.copy(seq = 11)
        assertTrue(runCatching {
            ledger.submit("a", again, mode) { throw DshRemoteException("rejected", "test") }
        }.isFailure)
        assertNull(ledger.state("a", again, mode))
        assertTrue(ledger.submit("a", again, mode) { ledger.advanced("a") })
        assertNull(ledger.state("a", again, mode))
    }

    @Test fun replyPromptLocksSurviveLostReceiptsAndOnlyARejectionAllowsResubmission(): Unit = runBlocking {
        val ledger = ComposerReplyPrompts()
        var request = ""
        val lost = runCatching {
            ledger.submit("first", 5) { id ->
                request = id
                assertTrue(ledger.locked("first", 5))
                throw DshTransportException("lost")
            }
        }
        assertTrue(lost.exceptionOrNull() is DshTransportException)
        assertFalse(ledger.submit("first", 5) { error("lost reply redelivered") })
        fun item(id: String) = io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem(
            6, 0, "same text", emptyList(), emptyList(), requestId = id)
        assertFalse(ledger.observed("first", listOf(item("different")), emptyList()))
        assertFalse(ledger.observed("other", listOf(item(request)), emptyList()))
        assertTrue(ledger.observed("first", listOf(item(request)), emptyList()))
        assertFalse(ledger.submit("first", 5) { error("accepted reply redelivered") })
        assertTrue(ledger.submit("other", 5) {})
        runCatching { ledger.submit("first", 7) { throw DshRemoteException("rejected", "test") } }
        assertFalse(ledger.locked("first", 7))
        assertTrue(ledger.submit("first", 7) {})
        assertFalse(ledger.submit("first", 7) { error("accepted reply redelivered") })
        assertFalse(ComposerReplyPrompts().locked("first", 7))
    }

    @Test fun engineChoiceRejectsDisabledAndRetiredClicksWithoutOverwritingTheCurrentLogin() {
        var disabled = setOf("a")
        val writes = mutableListOf<String?>()
        val choice = ChatEngineChoice("a", { disabled }) { writes += it }
        assertNull(choice.selected)
        assertNull(ChatEngineChoice("acp:gemini").selected)
        assertFalse(choice.select("acp:gemini"))
        assertFalse(choice.select("a"))
        assertFalse(choice.select("b") { false })
        assertTrue(writes.isEmpty())
        assertTrue(choice.select("b"))
        assertTrue(choice.select("b"))
        assertFalse(choice.select(null) { false })
        choice.reconcile(setOf("b")) // old refresh, this backend is enabled again
        assertEquals("b", choice.selected)
        disabled = setOf("b")
        choice.reconcile(disabled)
        assertNull(choice.selected)
        assertEquals(listOf("b", null), writes)
    }

    @Test fun independentEngineChoicesDoNotShareAManualLoginOrTrustCachedSignInHints() {
        val first = ChatEngineChoice()
        val next = ChatEngineChoice()
        val stale = AgentBackendInfo("acp:a", "A", true, true, auth = "missing")
        assertTrue(first.select(stale.id))
        assertEquals(stale.id, first.selected)
        assertNull(next.selected)
        assertTrue(next.select("other"))
        assertTrue(first.select(null))
        assertEquals("other", next.selected)
    }

    @Test fun onlyAnExplicitNewChatTapCanStartOneProcessAndOnlyOnItsOriginalHost() {
        val host = Any()
        val choice = ChatEngineChoice("codex")
        assertFalse(choice.takeNewChat("codex", host))
        assertTrue(choice.select("claude"))
        assertFalse(choice.takeNewChat("claude", host))
        assertTrue(choice.select("claude", startFor = host))
        val visit = choice.visit
        assertTrue(choice.select("claude"))
        assertEquals(visit, choice.visit)
        assertFalse(choice.takeNewChat("claude", Any()))
        assertTrue(choice.takeNewChat("claude", host))
        assertFalse(choice.takeNewChat("claude", host))
        assertTrue(choice.select("codex", startFor = host))
        assertTrue(choice.select("claude"))
        assertTrue(choice.select("codex"))
        assertFalse(choice.takeNewChat("codex", host))
    }

    @Test fun explicitUseIsScopedToTheLoginAndNeverRestoredFromPreferences() {
        val host = Any()
        val choice = ChatEngineChoice()
        assertTrue(choice.select("codex", host))
        assertFalse(choice.takeLoginChoice("claude", host))
        assertFalse(choice.takeLoginChoice("codex", Any()))
        assertTrue(choice.takeLoginChoice("codex", host))
        assertFalse(choice.takeLoginChoice("codex", host))
        assertFalse(ChatEngineChoice(choice.selected).takeLoginChoice("codex", host))
        assertTrue(choice.select("codex", host))
        choice.select(null)
        choice.select("codex")
        assertFalse(choice.takeLoginChoice("codex", host))
    }

    @Test fun livePickerRequestsALoginOnlyForVerifiedMissingSignIn() {
        val row = AgentBackendInfo("acp:a", "A", true, true, auth = "missing")
        assertTrue(SelectedBackend(row).needsPage)
        assertTrue(SelectedBackend(row).chooseAfterLogin)
        assertFalse(SelectedBackend(null).needsPage)
        assertFalse(SelectedBackend(row.copy(auth = "ok")).needsPage)
        assertFalse(SelectedBackend(row.copy(cliConfigured = true, auth = "unknown")).needsPage)
        for (request in listOf(SelectedBackend(row, details = true), SelectedBackend(row.copy(unchecked = true)),
            SelectedBackend(row.copy(installed = false, hint = "detection timed out")),
            SelectedBackend(row.copy(installed = false, installVersion = "1")))) {
            assertTrue(request.needsPage)
            assertFalse(request.chooseAfterLogin)
        }
    }

    @Test fun reviewCacheHonorsHostKindAndStoresLabelsWithoutLongLivedAuthenticationState() {
        assertEquals("agent_known.local.local", knownAgentKey("local:local"))
        assertEquals("agent_known.ssh.box:2022", knownAgentKey("ssh:box:2022"))
        val signedOut = AgentBackendInfo("codex", "Codex", false, true, auth = "missing", version = "private")
        val known = detectedAgents(listOf(signedOut, signedOut.copy(id = "no", installed = false),
            signedOut.copy(id = "acp:gemini"), signedOut))
        assertTrue(known.single().signInMissing)
        assertNull(known.single().version)
        val saved = encodeKnownAgents(known)
        assertEquals("""[{"id":"codex","label":"Codex"}]""", saved)
        assertFalse(decodeKnownAgents(saved).single().signInMissing)
        assertTrue(decodeKnownAgents("""[{"id":"acp:gemini","label":"X"},{"id":123}]""").isEmpty())
        assertTrue(decodeKnownAgents("incomplete").isEmpty())
        assertTrue(detectedAgents(emptyList()).isEmpty())
    }

    @Test fun autosaveCoalescesEditsAndRechecksTheCurrentOwnerAndText(): Unit = runBlocking {
        val writes = mutableListOf<String>()
        var draft = "partial"
        val save = DraftAutosave()
        save.schedule(this, { true }) { writes.add("stale") }
        save.schedule(this, { true }) { writes.add(draft) }
        save.schedule(this, { false }) { error("retired editor") }
        var owner = true
        DraftAutosave().schedule(this, { owner }) { error("switched host") }
        owner = false
        draft = "latest"
        coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.join() }
        assertEquals(listOf("latest"), writes)
    }

    @Test fun hiveHeaderOnlyAppearsWithSeveralAgentsOrARoom() {
        val empty = io.github.kouzakiumi.dsh_pocket.hive.HiveHostView.empty
        val dsh = io.github.kouzakiumi.dsh_pocket.hive.HiveHostAgent("dsh", "DSH")
        val other = io.github.kouzakiumi.dsh_pocket.hive.HiveHostAgent("other", "Other")
        assertNull(hiveGlance(empty, null))
        assertNull(hiveGlance(empty.copy(agents = listOf(dsh)), "root"))
        assertEquals(HiveGlance(null, null, false, false),
            hiveGlance(empty.copy(agents = listOf(dsh, other)), "root"))
    }

    @Test fun titlePresentationAndTabsMatchTheOriginalWindowAndSession() {
        assertEquals(DetailPresentation.Page, detailPresentation(915f, 412f))
        assertEquals(DetailPresentation.Page, detailPresentation(599f, 900f))
        assertEquals(DetailPresentation.Sheet, detailPresentation(600f, 900f))
        assertEquals(DetailPresentation.Sheet, detailPresentation(839f, 480f))
        assertEquals(DetailPresentation.Panel, detailPresentation(840f, 480f))
        assertEquals(360, panelWidth(840f))
        assertEquals(420, panelWidth(1800f))
        assertEquals(DetailTab.entries.take(5), detailTabs(DetailTab.Trajectory, false, 0, false))
        assertEquals(DetailTab.entries, detailTabs(DetailTab.Subagents, false, 2, true))
        assertEquals(DetailTab.Jobs, detailTabs(DetailTab.Jobs, false, 0, false).last())
        assertEquals(DetailTab.Subagents, detailTabs(DetailTab.Progress, true, 0, false).last())
    }

    @Test fun detailScrollLeavesHorizontalSwipesAloneAndUnfoldsOnlyAtTheTop() {
        val scroll = DetailHeaderScroll()
        val user = NestedScrollSource.UserInput
        scroll.measure(100)
        assertEquals(Offset(0f, -70f), scroll.onPreScroll(Offset(30f, -70f), user))
        assertEquals(Offset(0f, -30f), scroll.onPreScroll(Offset(0f, -70f), user))
        assertEquals(Offset.Zero, scroll.onPreScroll(Offset(0f, 20f), user))
        assertEquals(Offset.Zero, scroll.onPostScroll(Offset(0f, 20f), Offset.Zero, user))
        assertEquals(Offset(0f, 30f), scroll.onPostScroll(Offset(0f, 20f), Offset(7f, 30f), user))
        scroll.measure(50)
        assertEquals(Offset(0f, 50f), scroll.onPostScroll(Offset.Zero, Offset(5f, 100f), user))
    }

    @Test fun rememberedJobsWaitForARealJobAndMovingTabsKeepTheirIdentity() {
        val visit = DetailVisit(null, DetailTab.Jobs, delegated = false)
        val loading = visit.tabs(0, plugins = true)
        assertFalse(DetailTab.Jobs in loading)
        assertEquals(DetailTab.Trajectory, loading[visit.index(loading)])
        val arrived = visit.tabs(1, plugins = true)
        assertEquals(DetailTab.Jobs, arrived[visit.index(arrived)])
        visit.jobsArrived()
        assertEquals(arrived, visit.tabs(0, plugins = true))

        val other = DetailVisit(null, DetailTab.Trajectory, delegated = false)
        other.selected = DetailTab.Plugins
        assertEquals(DetailTab.Plugins, loading[other.index(loading)])
        assertEquals(DetailTab.Plugins, arrived[other.index(arrived)])
        assertEquals(0, other.index(other.tabs(1, plugins = false)))
        val explicit = DetailVisit(DetailTab.Jobs, DetailTab.Subagents, delegated = false)
        assertEquals(DetailTab.Jobs, explicit.tabs(0, plugins = false).last())
        assertFalse(DetailTab.Subagents in explicit.tabs(0, plugins = false))
    }

    @Test fun botRepliesAndApprovalsStayWithTheOriginalRoomMemberAndPart() {
        fun json(text: String) = kotlinx.serialization.json.Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
        val state = json("""{
            "bots":[{"id":"one","sessionId":"part-a"}],
            "rooms":[{"id":"room","members":["one"]}],
            "work":{"approvals":[
                {"answerable":true,"botId":"one","id":"my","sessionId":"part-a"},
                {"answerable":true,"botId":"one","id":"group","roomId":"room","sessionId":"work"},
                {"answerable":true,"botId":"other","id":"foreign","roomId":"room","sessionId":"work"},
                {"answerable":true,"botId":"one","id":"stale","sessionId":"part-b"},
                {"answerable":false,"botId":"one","id":"old","sessionId":"part-a"}
            ]}
        }""")
        val legacy = checkNotNull(BotAddress.from(json("""{"id":"legacy"}"""), false))
        assertTrue(legacy.accepts(json("""{"sessionId":"legacy"}""")))
        assertFalse(legacy.accepts(json("""{}""")))
        val bot = checkNotNull(state.addressFor("one", false))
        val room = checkNotNull(state.addressFor("room", true))
        assertEquals("my", bot.approvals(state).single().textValue("id"))
        assertEquals("group", room.approvals(state).single().textValue("id"))
        assertTrue(bot.accepts(json("""{"sessionId":"part-a"}""")))
        assertFalse(bot.accepts(json("""{"sessionId":"part-b"}""")))
        assertFalse(room.accepts(json("""{"roomId":"different"}""")))
        assertNull(state.addressFor("room", false))
        assertNull(json("""{"bots":[{"id":"one"}],"rooms":[{"id":"one"}]}""").addressFor("one", false))
    }

    @Test fun botHttpUsesItsOwnEnvelopeAndWillNotReplayOnLoginChange(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"ok":true,"value":{"api":1}}"""))
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            val http = io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier(
                server.url("/prefix/").toString(), "dsh-auth-fixture=local")
            try {
                var live = true
                val bot = BotClient(http) { live }
                assertEquals("1", bot.hello()["api"].toString())
                val request = server.takeRequest()
                assertEquals("/prefix/api/bot", request.path)
                assertEquals("dsh-auth-fixture=local", request.getHeader("Cookie"))
                val body = JSONObject(request.body.readUtf8())
                assertEquals("hello", body.getString("endpoint"))
                assertEquals(1, body.getJSONObject("payload").getJSONArray("api").getInt(0))
                assertTrue(runCatching { bot.call("send") }.isFailure)
                live = false
                assertTrue(runCatching { bot.hello() }.exceptionOrNull() is RetiredSessionOperation)
                assertEquals(2, server.requestCount)
            } finally { http.close() }
        }
    }

    @Test fun featureCatalogPreservesOrderSessionGatesAndSimpleMode() {
        val strings = L10n.of(io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale.En)
        fun groups(simple: Boolean) = featureGroups(strings, simple).flatMap { it.second }
        val full = groups(false)
        assertEquals(28, full.map { it.id }.distinct().size)
        assertEquals(listOf("session-detail", "artifacts", "files", "terminal", "export", "jobs",
            "plan-goal", "skills", "subagents"), full.filter { it.needsSession }.map { it.id })
        assertEquals(full.filterNot { it.id == "forum" || it.id == "community" }, groups(true))
    }

    @Test fun archiveFilenameIsPortableAndStaysInTheChosenDirectory() {
        assertEquals("dsh-session-live_01-2.zip", sessionLogZipName("live_01-2"))
        assertEquals("dsh-session-___a_b.zip", sessionLogZipName("../a/b"))
        assertTrue(sessionLogZipName("m".repeat(300)).length <= 255)
    }

    @Test fun firstSendReusesOnlyConfirmedCreationForThisLoginFolderAndPreset(): Unit = runBlocking {
        val pending = NewConversation()
        var attempts = 0
        suspend fun allocate(draft: NewConversation, folder: String?, preset: String?) =
            draft.allocate(folder, preset) { (++attempts).toString() }
        assertTrue(runCatching { pending.allocate(null, null) { "" } }.isFailure)
        assertEquals("1", allocate(pending, null, null))
        assertEquals("1", allocate(pending, null, null))
        assertEquals("2", allocate(pending, "project", null))
        assertEquals("3", allocate(pending, "project", "reviewer"))
        assertEquals("3", allocate(pending, "project", "reviewer"))
        assertEquals("4", allocate(NewConversation(), "project", "reviewer"))
        val fallback = NewConversation("keep draft")
        assertEquals("keep draft", fallback.field.text.toString())
        var folder: String? = "removed"
        assertEquals("5", fallback.allocate(folder, null, resolvedWorkspace = { folder }) {
            folder = null
            (++attempts).toString()
        })
        assertEquals("5", allocate(fallback, null, null))
        assertEquals("6", allocate(fallback, "removed", null))
    }

    @Test fun firstSendMustMatchProviderModelAndExplicitEffortOnReadBack() {
        val choice = ModelSelection("primary", "fast", "high")
        assertFalse(matchesFirstModel(choice, null))
        assertFalse(matchesFirstModel(choice, choice.copy(provider = "other")))
        assertFalse(matchesFirstModel(choice, choice.copy(model = "slow")))
        assertFalse(matchesFirstModel(choice, choice.copy(reasoningEffort = "low")))
        assertTrue(matchesFirstModel(choice, choice.copy()))
        assertTrue(matchesFirstModel(choice.copy(reasoningEffort = null), choice))
    }

    @Test fun workspaceCountsUseOnlyDistinctVisibleMainChatsInTheCurrentRegistry() {
        val workspaces = listOf(
            Workspace("one", "/one", "First", listOf("a", "a", "gone", "member", "blank", "archived")),
            Workspace("two", "/two", "Second", listOf("gone")),
        )
        val registry = WorkspaceSnapshot(workspaces, emptyList(), setOf("archived"))
        val main = SessionSummary("a", java.time.Instant.EPOCH, false, false, true)
        val rows = listOf(main, main.copy(sessionId = "member", origin = "subagent"),
            main.copy(sessionId = "blank", blank = true), main.copy(sessionId = "archived"))
        assertEquals(mapOf("one" to 1, "two" to 0), workspaceChatCounts(registry, rows))
        assertEquals(2, workspaceChatCounts(registry.copy(archivedIds = emptySet()), rows)["one"])
    }

    @Test fun onlyExplicitlyMissingWorkspaceUsesHostDirectoryOnce(): Unit = runBlocking {
        val calls = mutableListOf<Pair<String?, String?>>()
        val removed = mutableListOf<String>()
        val result = createInWorkspace("gone", { removed.add(it) }) { id, cwd ->
            calls.add(id to cwd)
            if (id != null) throw DshRemoteException("workspace/not-found", "removed")
            SessionCreated("created")
        }
        assertEquals("created", result.sessionId)
        assertEquals(listOf("gone" to null, null to "/root/workspace"), calls)
        assertEquals(listOf("gone"), removed)
    }

    @Test fun changedWorkspaceDuringCreateNeverOpensTheDefaultChat(): Unit = runBlocking {
        val missing = DshRemoteException("workspace/not-found", "removed")
        val calls = mutableListOf<String?>()
        var selected = true
        val error = runCatching {
            createInWorkspace("gone", { error("must not clear another selection") }, { selected }) { id, _ ->
                calls.add(id)
                selected = false
                throw missing
            }
        }.exceptionOrNull()
        assertSame(missing, error)
        assertEquals(listOf("gone"), calls)
    }

    @Test fun remoteDraftUsesLastConversationOrCreationTimeButNeverOverridesAnExplicitDirectory() {
        fun at(n: Long) = java.time.Instant.ofEpochSecond(n)
        val first = Workspace("one", "/a", "A", listOf("old", "recent"), at(1))
        val second = Workspace("two", "/b", "B", emptyList(), at(4))
        val rows = listOf(first, second)
        fun chat(id: String, n: Long) = SessionSummary(id, at(n), false, false, true)
        val sessions = listOf(chat("old", 2), chat("recent", 8))
        assertEquals(first, newChatWorkspace(null, null, rows, sessions))
        assertEquals(second, newChatWorkspace(null, null, rows, sessions.take(1)))
        assertEquals(first, newChatWorkspace(null, null, rows, listOf(chat("old", 4))))
        assertEquals(second, newChatWorkspace("two", LOCAL_WORKSPACE, rows, sessions))
        assertEquals(null, newChatWorkspace(null, LOCAL_WORKSPACE, rows, sessions))
        assertEquals(null, newChatWorkspace(null, "/srv/project", rows, sessions))
        assertEquals(null, newChatWorkspace(null, null, emptyList(), sessions))
    }

    @Test fun unscopedLocalChatUsesTheGuestWorkspace(): Unit = runBlocking {
        createInWorkspace(null, { error("no workspace selected") }) { id, cwd ->
            assertEquals(null, id)
            assertEquals("/root/workspace", cwd)
            SessionCreated("created")
        }
    }

    @Test fun uncertainOrRepeatedFailureNeverReplaysCreation(): Unit = runBlocking {
        val missing = DshRemoteException("workspace/not-found", "removed")
        for ((id, failure) in listOf("w" to DshTransportException("lost"),
            "w" to DshRemoteException("workspace/denied", "denied"), null to missing, "w" to missing)) {
            val calls = mutableListOf<String?>()
            val error = runCatching {
                createInWorkspace(id, { error("failed creation must keep the filter") }) { workspace, _ ->
                    calls.add(workspace)
                    throw failure
                }
            }.exceptionOrNull()
            assertSame(failure, error)
            assertEquals(if (id != null && failure === missing) listOf(id, null) else listOf(id), calls)
        }
    }

    @Test fun retiredHostCannotStartAFallbackCreate(): Unit = runBlocking {
        val calls = mutableListOf<String?>()
        launch {
            createInWorkspace("w", { error("stale callback") }) { workspace, _ ->
                calls.add(workspace)
                cancel()
                throw DshRemoteException("workspace/not-found", "late")
            }
        }.join()
        assertEquals(listOf("w"), calls)
    }

    @Test fun quoteUsesTheSameParagraphAndWhitespaceRulesAsTheComposer() {
        assertEquals("> a\n>\n> b\n\nquestion", withQuote("\r\na  \r\n\n\nb \r", " question "))
        assertEquals("question", withQuote("  ", " question "))
        assertEquals("> 🧭", withQuote(" 🧭 ", ""))
    }

    @Test fun truncationNeverSplitsASurrogatePair() {
        val quote = "🧭".repeat(1200)
        assertEquals("> $quote…\n\nnext", withQuote(quote + "!", "next"))
    }

    @Test fun ambiguousRetryKeepsIdOnlyForUnchangedTextAndAttachments() {
        val first = Attempt("draft", listOf("1"))
        assertEquals(PromptMode.STEER, first.modeForDispatch(PromptMode.STEER))
        val retry = first.forSubmission("draft", listOf("1"))
        assertEquals(first.requestId, retry.requestId)
        assertEquals(null, retry.modeForDispatch(PromptMode.QUEUE))
        assertEquals(PromptMode.STEER, retry.modeForDispatch(null))
        assertEquals(PromptMode.QUEUE, first.forSubmission("edited", listOf("1")).modeForDispatch(null))
        assertNotEquals(first.requestId, first.forSubmission("edited", listOf("1")).requestId)
        assertNotEquals(first.requestId, first.forSubmission("draft", listOf("2")).requestId)
    }

    @Test fun retryPreservesConfirmedAttachmentsWithoutStagingThemTwice(): Unit = runBlocking {
        val files = listOf("a", "b").map { ChatFileDraft(it, "$it.txt", byteArrayOf(1)) }
        val first = Attempt("draft", listOf("a", "picture", "b"))
        val sent = mutableListOf<String>()
        val failure = runCatching {
            first.stage(files) { file ->
                sent.add(file.id)
                if (file.id == "b") throw DshTransportException("lost")
                StagedPromptFile("first")
            }
        }
        assertTrue(failure.exceptionOrNull() is DshTransportException)
        val again = first.forSubmission(first.text, first.attachments)
        assertEquals(listOf("first", "second"), again.stage(files) { sent.add(it.id); StagedPromptFile("second") }.map { it.value })
        assertEquals(listOf("a", "b", "b"), sent)
        assertEquals(listOf("first", "second"), again.stage(files) { error("replayed file") }.map { it.value })
        val edited = first.forSubmission("edited", first.attachments)
        assertEquals(listOf("a", "b"), edited.stage(files) { StagedPromptFile(it.id) }.map { it.value })
        assertTrue(runCatching { Attempt("", emptyList()).stage(files) { error("stale") } }
            .exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun sessionSwitchRestoresDraftAndRetryOnlyOnTheOriginalHost() {
        val writes = mutableListOf<Pair<String, String>>()
        val firstHost = SessionDrafts(mapOf("older" to "saved")) { id, text -> writes.add(id to text) }
        assertEquals("saved", firstHost.take("older")?.text)
        firstHost.save("share", "external text", null, imported = true)
        assertTrue(firstHost.take("share")!!.imported)
        assertTrue(writes.isEmpty())
        val secondHost = SessionDrafts()
        val retry = Attempt("draft", emptyList())
        firstHost.save("same-id", "draft", retry)
        firstHost.save("other", "other text", null)
        assertEquals(null, secondHost.take("same-id"))
        val restored = checkNotNull(firstHost.take("same-id"))
        assertEquals("draft", restored.text)
        assertEquals(retry.requestId, restored.retry.forSubmission("draft", emptyList()).requestId)
        assertEquals("other text", firstHost.take("other")?.text)
        assertEquals(null, firstHost.take("same-id"))
        firstHost.save("same-id", "stale", null)
        firstHost.save("same-id", "", null)
        assertEquals(null, firstHost.take("same-id"))
        assertEquals("same-id" to "", writes.last())
    }

    @Test fun unsentAutoAllowReleasesClaimSoRetrySendsOnlyOnce() {
        val attempts = ApprovalAttempts()
        val grant = AutoAllowGrant("host-1", "s1")
        val request = ApprovalRequest(eventId = "e1", sessionId = "s1", toolName = "bash")
        val pending = listOf(request)

        // Claim before sending dedups in-flight recompositions.
        assertEquals(listOf(request to HostOutcome.AllowOnce),
            attempts.claimAutoAllow("s1", grant, "host-1", pending))
        assertTrue(attempts.claimAutoAllow("s1", grant, "host-1", pending).isEmpty())

        // A stale ticket rejected before dispatch never started an automatic decision.
        attempts.releaseUnsent("s1", "e1")
        assertFalse("e1" in attempts.attempted("s1"))
        assertEquals(listOf(request to HostOutcome.AllowOnce),
            attempts.claimAutoAllow("s1", grant, "host-1", pending))

        // While the retry is in flight — and after it succeeds without release — it never re-sends.
        assertTrue(attempts.claimAutoAllow("s1", grant, "host-1", pending).isEmpty())
        assertEquals(setOf("e1"), attempts.attempted("s1"))
    }

    @Test fun refusedOrRedeliveredDecisionsStayManualButFreshRequestsStillQualify() {
        val attempts = ApprovalAttempts()
        val grant = AutoAllowGrant("host", "s")
        fun request(id: String) = ApprovalRequest(id, "s", "bash")
        val automatic = request("auto")
        assertEquals(HostOutcome.AllowOnce, attempts.outcome("s", grant, "host", automatic))
        attempts.claimAutoAllow("s", grant, "host", listOf(automatic))
        attempts.record(request("manual"))
        // A refusal replaces the ticket. A reconnect also replaces the request object.
        val restored = listOf(request("auto"), request("manual"))
        for (request in restored) assertNull(attempts.outcome("s", grant, "host", request))
        val fresh = request("fresh")
        assertNull(attempts.outcome("other", grant, "host", fresh))
        assertEquals(listOf(fresh to HostOutcome.AllowOnce),
            attempts.claimAutoAllow("s", grant, "host", restored + fresh))
        assertTrue(attempts.claimAutoAllow("s", grant, "host", restored + fresh).isEmpty())
    }

    @Test fun duplicatePendingEntriesAndMismatchedScopeOnlyClaimOnce() {
        val attempts = ApprovalAttempts()
        val grant = AutoAllowGrant("host-1", "s1")
        val first = ApprovalRequest(eventId = "e1", sessionId = "s1", toolName = "bash")
        val sameEvent = ApprovalRequest(eventId = "e1", sessionId = "s1", toolName = "bash")

        assertEquals(1, attempts.claimAutoAllow("s1", grant, "host-1", listOf(first, sameEvent)).size)
        assertTrue(attempts.claimAutoAllow("s1", null, "host-1", listOf(first)).isEmpty())
        assertTrue(attempts.claimAutoAllow("s1", AutoAllowGrant("other-host", "s1"), "host-1", listOf(first)).isEmpty())
        assertTrue(attempts.claimAutoAllow("s2", grant, "host-1",
            listOf(ApprovalRequest(eventId = "e2", sessionId = "s2", toolName = "bash"))).isEmpty())
        assertEquals(emptySet<String>(), attempts.attempted("s2"))
    }

    @Test fun approvalClaimsAreIsolatedPerSessionAndNeverInheritedByAnotherHost() {
        val firstHost = ApprovalAttempts()
        val secondHost = ApprovalAttempts()
        val grant1 = AutoAllowGrant("host-1", "s1")
        val grant2 = AutoAllowGrant("host-1", "s2")
        val inS1 = ApprovalRequest(eventId = "shared-event", sessionId = "s1", toolName = "bash")
        val inS2 = ApprovalRequest(eventId = "shared-event", sessionId = "s2", toolName = "bash")

        // Session s1 claimed and succeeded; session s2 has an unrelated event with the same eventId.
        assertEquals(1, firstHost.claimAutoAllow("s1", grant1, "host-1", listOf(inS1)).size)
        assertEquals(1, firstHost.claimAutoAllow("s2", grant2, "host-1", listOf(inS2)).size)

        // Releasing s1's unsent attempt never releases s2's in-flight/succeeded claim.
        firstHost.releaseUnsent("s1", "shared-event")
        assertTrue(firstHost.claimAutoAllow("s2", grant2, "host-1", listOf(inS2)).isEmpty())
        assertEquals(1, firstHost.claimAutoAllow("s1", grant1, "host-1", listOf(inS1)).size)

        // A different Host (or reconnect that replaces Host) does not inherit attempted eventIds.
        assertTrue(secondHost.attempted("s1").isEmpty())
        assertEquals(1, secondHost.claimAutoAllow("s1", AutoAllowGrant("host-2", "s1"), "host-2", listOf(inS1)).size)
    }

    @Test fun sessionBindingsAllocateIncreasingIntPerHostIdentityAndCredential() {
        val bindings = SessionBindings()
        val hostA = Any()
        val first = bindings.of(hostA, "cookie=1")
        assertTrue(first > 0)
        assertEquals(first, bindings.of(hostA, "cookie=1"))
        val secondHost = bindings.of(Any(), "cookie=1")
        assertNotEquals(first, secondHost)
        val newCredential = bindings.of(hostA, "cookie=2")
        assertNotEquals(first, newCredential)
        assertTrue(bindings.of(Any(), null) > 0)
    }

    @Test fun sessionBindingsFailClosedAtIntMaxInsteadOfWrappingToExistingId() {
        assertEquals(1, SessionBindings().of(Any(), "cookie=seed"))
        val bindings = SessionBindings()
        val nextIdField = SessionBindings::class.java.getDeclaredField("nextId").apply { isAccessible = true }
        val identityField = SessionBindings::class.java.getDeclaredField("identity").apply { isAccessible = true }
        val cookieField = SessionBindings::class.java.getDeclaredField("cookie").apply { isAccessible = true }
        val current = Any()
        nextIdField.setInt(bindings, Int.MAX_VALUE)
        identityField.set(bindings, current)
        cookieField.set(bindings, "cookie=a")

        // Repeat lookup of an already-issued identity + cookie needs no allocation and still works.
        assertEquals(Int.MAX_VALUE, bindings.of(current, "cookie=a"))

        // New identity or new credential at Int.MAX_VALUE must fail closed, never wrap to 1.
        assertTrue(runCatching { bindings.of(Any(), "cookie=a") }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { bindings.of(current, "cookie=b") }.exceptionOrNull() is IllegalStateException)

        // Failed allocations leave counter, identity and cookie untouched (no collision with binding 1).
        assertEquals(Int.MAX_VALUE, nextIdField.getInt(bindings))
        assertSame(current, identityField.get(bindings))
        assertEquals("cookie=a", cookieField.get(bindings))
        assertEquals(Int.MAX_VALUE, bindings.of(current, "cookie=a"))
    }

    @Test fun cookieChangeAllocatesNewBindingSoHolderNeverIgnoresCredentialOnSameUrl() {
        val bindings = SessionBindings()
        val identity = Any()
        val oldBinding = bindings.of(identity, "cookie=old")
        val newBinding = bindings.of(identity, "cookie=new")
        assertNotEquals(oldBinding, newBinding)
        val reopened = bindings.of(identity, "cookie=old")
        assertNotEquals(oldBinding, reopened)
        assertTrue(newBinding > oldBinding)
        assertTrue(reopened > newBinding)
    }

    private class ShellPeer(
        private vararg val history: JSONObject,
        private val preset: String? = null,
    ) : WebSocketListener() {
        @Volatile private var socket: WebSocket? = null
        @Volatile private var eventsStreamId: String? = null
        @Volatile private var followStreamId: String? = null

        override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
            socket = webSocket
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = JSONObject(text)
            if (frame.optString("type") != "open") return
            val streamId = frame.getString("streamId")
            when (frame.getString("endpoint")) {
                "\$events" -> {
                    eventsStreamId = streamId
                    webSocket.send(JSONObject().put("type", "item").put("streamId", streamId)
                        .put("value", JSONObject().put("type", "ready").put("clientId", "client-fixture")).toString())
                }
                "session/follow" -> {
                    followStreamId = streamId
                    val records = JSONArray()
                    for (event in history) records.put(JSONObject().put("event", event))
                    webSocket.send(JSONObject().put("type", "item").put("streamId", streamId)
                        .put("value", JSONObject().put("type", "snapshot").put("header", JSONObject().put("id", "s"))
                            .put("projections", JSONObject().put("values", JSONObject().put("agentPreset", preset)))
                            .put("cursor", history.lastOrNull()?.getInt("seq") ?: 0).put("records", records)).toString())
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        fun pushEvent(event: JSONObject) {
            check(checkNotNull(socket).send(JSONObject().put("type", "item").put("streamId", checkNotNull(followStreamId))
                .put("value", JSONObject().put("type", "event").put("event", event)).toString()))
        }

        fun withdraw(eventId: String) {
            checkNotNull(socket).send(JSONObject().put("type", "item").put("streamId", checkNotNull(eventsStreamId))
                .put("value", JSONObject().put("type", "cancel").put("eventId", eventId)).toString())
        }

        fun pushQuestion(eventId: String) {
            val target = checkNotNull(eventsStreamId)
            val questions = JSONArray().put(JSONObject().put("id", "q").put("question", "Name?"))
            checkNotNull(socket).send(JSONObject().put("type", "item").put("streamId", target)
                .put("value", JSONObject().put("type", "waterfall").put("eventId", eventId)
                    .put("agentId", "s").put("event", "user-questions/request")
                    .put("request", JSONObject().put("questions", questions))).toString())
        }

        fun pushApproval(eventId: String) {
            val target = checkNotNull(eventsStreamId)
            checkNotNull(socket).send(JSONObject().put("type", "item").put("streamId", target)
                .put("value", JSONObject().put("type", "waterfall").put("eventId", eventId)
                    .put("agentId", "s").put("event", "approval/request")
                    .put("request", JSONObject().put("toolName", "bash"))).toString())
        }
    }

    @Test(timeout = 30_000) fun legacyCompanionTurnsStaySilentButRealRequestsStillAlert(): Unit = runBlocking {
        for ((listed, snapshot) in listOf("dsh-go-companion" to null, null to "dsh-go-companion-full")) {
            MockWebServer().use { server ->
                val peer = ShellPeer(preset = snapshot)
                server.enqueue(MockResponse().withWebSocketUpgrade(peer))
                val chat = Conversation("s", server.url("/").toString(), "cookie=a", "host")
                val adapter = ShellNotificationAdapter()
                adapter.onHostChanged(chat.hostKey)
                val effects = Channel<ShellNotificationEffect>(Channel.UNLIMITED)
                val alerts = ShellSessionAlerts(adapter, L10n.forTag("en")) { batch ->
                    batch.forEach { check(effects.trySend(it).isSuccess) }
                }
                suspend fun nextKind() = withTimeout(5_000) {
                    (effects.receive() as ShellNotificationEffect.PostSystem).alert.kind
                }
                try {
                    withTimeout(5_000) { chat.session.state.first { it.actions != null } }
                    alerts.watch(this, chat, listed) { it }
                    peer.pushEvent(JSONObject().put("type", "turn/end").put("seq", 1)
                        .put("data", JSONObject().put("turn", 1).put("reason", JSONObject().put("kind", "completed"))))
                    val frame = withTimeout(5_000) { chat.session.state.first { it.turnEnd?.seq == 1 } }
                    assertEquals(snapshot, frame.turnEnd?.agentPreset)
                    peer.pushApproval("approval")
                    assertEquals(ShellAlertKind.APPROVAL, nextKind())
                    peer.pushQuestion("question")
                    assertEquals(ShellAlertKind.QUESTION, nextKind())
                } finally {
                    alerts.stop()
                    chat.close()
                }
            }
        }
    }

    @Test(timeout = 30_000) fun backgroundRetryUsesTheKeptChatAndNeverReplaysAfterARoutePause(): Unit = runBlocking {
        fun retry(seq: Int) = JSONObject().put("type", "llm/retry").put("seq", seq)
            .put("time", System.currentTimeMillis())
            .put("data", JSONObject().put("failure", JSONObject().put("code", "TRANSPORT")))
        MockWebServer().use { server ->
            val peer = ShellPeer(retry(1))
            server.enqueue(MockResponse().withWebSocketUpgrade(peer))
            val chat = Conversation("s", server.url("/").toString(), "cookie=a", "host")
            try {
                val state = chat.session.state
                val initial = withTimeout(5_000) { state.first { it.actions != null } }
                assertNull(initial.transportRetry)
                chat.foreground(false, keepSession = true)
                peer.pushEvent(retry(2))
                val live = withTimeout(5_000) { state.first { it.transportRetry?.seq == 2 } }
                assertNull(chat.transportNotice.pending)
                chat.foreground(true)
                assertSame(initial.actions, state.value.actions)
                assertSame(live.transportRetry, chat.transportNotice.pending)

                chat.foreground(false)
                assertNull(chat.transportNotice.pending)
                assertEquals(NativeChatFrame.Phase.PAUSED, state.value.phase)
                server.enqueue(MockResponse().withWebSocketUpgrade(ShellPeer(retry(2), retry(3))))
                chat.foreground(true)
                withTimeout(5_000) { state.first { it.actions != null && it.transportRetry?.seq == 3 } }
                chat.foreground(false, keepSession = true)
                chat.foreground(true)
                assertNull(chat.transportNotice.pending)
            } finally {
                chat.close()
            }
        }
    }

    @Test(timeout = 30_000) fun backgroundTurnsUseDurableEndsAndIgnoreUserStopsAndReplays(): Unit = runBlocking {
        fun end(seq: Int, turn: Int, kind: String, cause: String? = null): JSONObject {
            val reason = JSONObject().put("kind", kind).put("error", JSONObject().put("message", "private failure"))
            if (cause != null) reason.put("reason", JSONObject().put("kind", cause))
            return JSONObject().put("type", "turn/end").put("seq", seq)
                .put("data", JSONObject().put("turn", turn).put("reason", reason))
        }
        MockWebServer().use { server ->
            val first = ShellPeer(end(1, 8, "completed"))
            server.enqueue(MockResponse().withWebSocketUpgrade(first))
            val chat = Conversation("s", server.url("/").toString(), "cookie=a", "host")
            val strings = L10n.forTag("zh")
            val adapter = ShellNotificationAdapter()
            adapter.onHostChanged(chat.hostKey)
            adapter.onViewedSessionChanged(ShellSessionTarget(chat.hostKey, chat.id))
            val effects = Channel<ShellNotificationEffect>(Channel.UNLIMITED)
            val alerts = ShellSessionAlerts(adapter, strings) { batch ->
                batch.forEach { check(effects.trySend(it).isSuccess) }
            }
            suspend fun next() = withTimeout(5_000) { effects.receive() } as ShellNotificationEffect.PostSystem
            suspend fun awaitEnd(seq: Int) = withTimeout(5_000) {
                chat.session.state.first { it.actions != null && it.turnEnd?.seq == seq }
            }
            try {
                val initial = withTimeout(5_000) { chat.session.state.first { it.actions != null } }
                assertNull(initial.turnEnd)
                first.pushEvent(end(2, 9, "completed"))
                awaitEnd(2) // already visible before the Activity stops
                alerts.watch(this, chat) { it }
                first.pushEvent(end(3, 10, "aborted", "user"))
                assertEquals("user", awaitEnd(3).turnEnd?.cancelCause)
                first.pushQuestion("barrier")
                assertEquals("barrier", next().key)

                val completed = end(4, 11, "max-tokens")
                first.pushEvent(completed)
                val done = next()
                assertEquals(ShellAlertKind.DONE, done.alert.kind)
                assertEquals("11", done.alert.turn)
                assertEquals(4, done.alert.endSeq)
                assertEquals(strings.stateAlertPublicDone, done.alert.text)
                assertSame(initial.actions, chat.session.state.value.actions)
                first.pushEvent(completed)
                first.pushEvent(end(5, 12, "aborted", "timeout"))
                val stopped = next()
                assertEquals(ShellAlertKind.STOPPED, stopped.alert.kind)
                assertEquals(strings.stateAlertPublicStopped, stopped.alert.text)
                assertEquals("timeout", stopped.alert.cancelCause)

                // Replace the socket during the same observation window. A newer end in the
                // overlapping snapshot should arrive, and the next replay must be silent.
                chat.foreground(false)
                assertEquals("barrier", (withTimeout(5_000) { effects.receive() } as ShellNotificationEffect.CancelSystem).key)
                val failure = end(6, 13, "error")
                server.enqueue(MockResponse().withWebSocketUpgrade(ShellPeer(end(5, 12, "aborted", "timeout"), failure)))
                chat.foreground(true)
                val failed = next()
                assertEquals(ShellAlertKind.FAILED, failed.alert.kind)
                assertEquals(6, failed.alert.endSeq)
                assertEquals(strings.stateAlertPublicFailed, failed.content.expandedText)
                assertFalse(failed.alert.toString().contains("private failure"))
                assertTrue(failed.plan.cancelExistingFirst)

                chat.foreground(false)
                val replay = ShellPeer(failure)
                server.enqueue(MockResponse().withWebSocketUpgrade(replay))
                chat.foreground(true)
                awaitEnd(6)
                replay.pushQuestion("afterReplay")
                assertEquals("afterReplay", next().key)
                assertEquals(listOf(ShellNotificationEffect.CancelGroup(failed.group)), adapter.onForegroundChanged(true))
                alerts.stop()
                assertTrue(adapter.onForegroundChanged(false).isEmpty())
                alerts.watch(this, chat) { it }
                assertEquals("afterReplay", next().key)
                replay.pushEvent(end(7, 14, "completed"))
                assertEquals(7, next().alert.endSeq)
            } finally {
                alerts.stop()
                chat.close()
            }
        }
    }

    @Test(timeout = 30_000) fun backgroundAlertsTrackManualTicketsAndRetireOldRegistrations(): Unit = runBlocking {
        MockWebServer().use { server ->
            val first = ShellPeer()
            server.enqueue(MockResponse().withWebSocketUpgrade(first))
            val chat = Conversation("s", server.url("/").toString(), "cookie=a", "host")
            val strings = L10n.forTag("zh")
            val adapter = ShellNotificationAdapter()
            adapter.onHostChanged(chat.hostKey)
            adapter.onViewedSessionChanged(ShellSessionTarget(chat.hostKey, chat.id))
            val effects = Channel<ShellNotificationEffect>(Channel.UNLIMITED)
            fun observer() = ShellSessionAlerts(adapter, strings) { batch ->
                batch.forEach { check(effects.trySend(it).isSuccess) }
            }
            var alerts = observer()
            suspend fun next() = withTimeout(5_000) { effects.receive() }
            try {
                val attempts = ApprovalAttempts()
                chat.grant = AutoAllowGrant(chat.hostKey, chat.id)
                attempts.record(ApprovalRequest("refused", chat.id, "bash"))
                val original = withTimeout(5_000) { chat.session.state.first { it.actions != null } }
                val actions = checkNotNull(original.actions)
                first.pushApproval("fresh")
                first.pushApproval("refused")
                withTimeout(5_000) { actions.pending.first { it.size == 2 } }
                alerts.watch(this, chat) { attempts.manualRequests(chat.id, chat.grant, chat.hostKey, it) }

                val approval = next() as ShellNotificationEffect.PostSystem
                assertEquals("refused", approval.key)
                assertEquals(strings.stateAlertPublicApproval, approval.content.expandedText)
                assertFalse(approval.content.showActions)
                assertFalse(approval.alert.canApprove)
                assertTrue(approval.alert.reAlert)
                first.pushQuestion("q")
                val question = next() as ShellNotificationEffect.PostSystem
                assertEquals("q", question.key)
                assertEquals(strings.stateAlertPublicQuestion, question.alert.fullText)
                assertFalse(question.content.showActions)
                assertSame(actions, chat.session.state.value.actions)
                first.withdraw("q")
                assertEquals("q", (next() as ShellNotificationEffect.CancelSystem).key)

                // Force a registration change without ending the background observation window.
                chat.foreground(false)
                assertEquals("refused", (next() as ShellNotificationEffect.CancelSystem).key)
                val second = ShellPeer()
                server.enqueue(MockResponse().withWebSocketUpgrade(second))
                chat.foreground(true)
                val restored = withTimeout(5_000) { chat.session.state.first { it.actions != null } }
                assertNotEquals(actions, restored.actions)
                second.pushApproval("refused")
                val replay = next() as ShellNotificationEffect.PostSystem
                assertEquals(approval.key, replay.key)
                assertNotEquals(approval.alert.requestToken, replay.alert.requestToken)
                assertFalse(replay.alert.reAlert)
                assertTrue(replay.plan.onlyAlertOnce)

                assertEquals(listOf(ShellNotificationEffect.CancelGroup(approval.group)), adapter.onForegroundChanged(true))
                alerts.stop()
                assertTrue(adapter.onForegroundChanged(false).isEmpty())
                assertTrue(effects.tryReceive().isFailure)
                // Activity recreation rebinds the observer for the same live login.
                alerts = observer()
                alerts.watch(this, chat) { attempts.manualRequests(chat.id, chat.grant, chat.hostKey, it) }
                val restoredPost = next() as ShellNotificationEffect.PostSystem
                assertEquals(approval.key, restoredPost.key)
                assertNotEquals(approval.alert.requestToken, restoredPost.alert.requestToken)
                assertTrue(restoredPost.plan.onlyAlertOnce)
                alerts.stop()
                assertEquals(approval.key, (next() as ShellNotificationEffect.CancelSystem).key)
            } finally {
                alerts.stop()
                chat.close()
            }
        }
    }

    @Test(timeout = 30_000) fun restoredAccessChecksLiveManualTicketsWithoutRestartingTheChat(): Unit = runBlocking {
        MockWebServer().use { server ->
            val peer = ShellPeer()
            server.enqueue(MockResponse().withWebSocketUpgrade(peer))
            val chat = Conversation("s", server.url("/").toString(), "cookie=a", "host")
            val strings = L10n.forTag("en")
            val adapter = ShellNotificationAdapter()
            adapter.onHostChanged(chat.hostKey)
            val attempts = ApprovalAttempts()
            val posts = Channel<ShellNotificationSpec>(Channel.UNLIMITED)
            val cancelled = mutableSetOf<String>()
            var enabled = true
            val dispatcher = ShellNotificationDispatcher(object : ShellNotificationSink {
                override fun canPost(channelId: String) = enabled
                override fun notify(spec: ShellNotificationSpec) = enabled && posts.trySend(spec).isSuccess
                override fun cancel(tag: String, id: Int) { cancelled.add(tag) }
                override fun activeNotifications() = emptyList<ActiveShellNotification>()
            }, strings)
            val alerts = ShellSessionAlerts(adapter, strings, dispatcher::publish)
            fun changeAccess(allowed: Boolean) {
                enabled = allowed
                alerts.refreshPending()
                dispatcher.refreshAccess()
            }
            suspend fun next() = withTimeout(5_000) { posts.receive() }
            try {
                val initial = withTimeout(5_000) { chat.session.state.first { it.actions != null } }
                val actions = checkNotNull(initial.actions)
                chat.foreground(false, keepSession = true)
                alerts.watch(this, chat) { attempts.manualRequests(chat.id, chat.grant, chat.hostKey, it) }
                peer.pushApproval("automatic")
                val approval = next()
                peer.pushQuestion("replying")
                val replying = next()
                peer.pushQuestion("live")
                val live = next()
                changeAccess(false)
                assertEquals(setOf(approval.tag, replying.tag, live.tag), cancelled)

                // Neither local change emits a new Host pending list. The settings callback must
                // filter both stale reminders before the dispatcher can restore them.
                chat.grant = AutoAllowGrant(chat.hostKey, chat.id)
                chat.replying.add(actions.pending.value.single { it.eventId == "replying" })
                changeAccess(true)
                val restored = posts.tryReceive().getOrThrow()
                assertEquals(live.tag, restored.tag)
                assertTrue(restored.onlyAlertOnce)
                changeAccess(true)
                assertTrue(posts.tryReceive().isFailure)

                peer.pushEvent(JSONObject().put("type", "turn/end").put("seq", 1)
                    .put("data", JSONObject().put("turn", 1).put("reason", JSONObject().put("kind", "completed"))))
                val done = next()
                assertEquals(strings.stateAlertPublicDone, done.text)
                assertFalse(done.onlyAlertOnce)
                assertSame(actions, chat.session.state.value.actions)
                assertEquals(1, server.requestCount)
            } finally {
                alerts.stop()
                chat.close()
            }
        }
    }

    @Test(timeout = 30_000) fun foregroundRestoreKeepsGrantButRetiresTicketStateAndOldReplyGuards() = runBlocking {
        MockWebServer().use { server ->
            val first = ShellPeer()
            server.enqueue(MockResponse().withWebSocketUpgrade(first))
            val chat = Conversation("s", server.url("/").toString(), "cookie=a", "host", draft = "draft")
            try {
                val initial = withTimeout(5_000) { chat.session.state.first { it.actions != null } }
                val old = checkNotNull(initial.actions)
                val grant = AutoAllowGrant(chat.hostKey, chat.id)
                chat.grant = grant
                first.pushQuestion("event")
                val ticket = withTimeout(5_000) { old.pending.first { it.isNotEmpty() }.single() }
                val question = (ticket.event as UserQuestionRequestedEvent).request
                chat.questionDrafts.save(ticket, listOf(QuestionDraft(customText = "old", customOpen = true)))
                assertEquals("old", chat.questionDrafts.initial(ticket, question).single().customText)
                assertTrue(chat.owns(old))
                assertTrue(chat.replyingContinued.add(old to "call"))
                chat.foreground(false)
                assertFalse(chat.owns(old))
                assertTrue(chat.questionDrafts.initial(ticket, question).single().customText.isEmpty())

                server.enqueue(MockResponse().withWebSocketUpgrade(ShellPeer()))
                chat.foreground(true)
                val resumed = withTimeout(5_000) { chat.session.state.first { it.actions != null } }
                val fresh = checkNotNull(resumed.actions)
                assertFalse(chat.owns(old))
                assertTrue(chat.owns(fresh))
                assertSame(grant, chat.grant)
                assertEquals("draft", chat.draft)
                assertTrue(chat.replyingContinued.add(fresh to "call"))
                chat.replyingContinued.remove(old to "call")
                assertFalse(chat.replyingContinued.add(fresh to "call"))
            } finally {
                chat.close()
            }
        }
    }

    @Test fun sameUrlNewHostIdentityRetiresGrantPendingDraftsAndLateCommands(): Unit = runBlocking {
        MockWebServer().use { server ->
            val url = server.url("/").toString()
            val bindings = SessionBindings()
            val peerA = ShellPeer()
            server.enqueue(MockResponse().withWebSocketUpgrade(peerA))
            val convA = Conversation("s", url, "cookie=a", "host-key-A", binding = bindings.of(Any(), "cookie=a"))
            var convB: Conversation? = null
            try {
                val frameA = withTimeout(5_000) {
                    convA.session.state.first { it.phase == NativeChatFrame.Phase.READY && it.actions != null }
                }
                val oldActions = checkNotNull(frameA.actions)
                convA.grant = AutoAllowGrant(convA.hostKey, convA.id)
                peerA.pushApproval("ap-old")
                withTimeout(5_000) { oldActions.pending.first { it.isNotEmpty() } }

                val question = UserQuestionRequest(
                    eventId = "q1", sessionId = "s",
                    questions = listOf(UserQuestion("q1", "Pick?", options = listOf())),
                )
                val ticketCtor = PendingHostRequest::class.java.getDeclaredConstructor(
                    String::class.java, String::class.java, HostEvent::class.java,
                ).apply { isAccessible = true }
                val ticket = ticketCtor.newInstance("s", "q-ticket", ApprovalRequestedEvent(ApprovalRequest("q-ticket", "s", "bash")))
                convA.questionDrafts.save(ticket, listOf(QuestionDraft(selected = setOf(0))))

                // Same URL, new Host/engine identity: previous holder is retired first.
                convA.close()
                assertNull(convA.grant)
                assertEquals(NativeChatFrame.Phase.CLOSED, convA.session.state.value.phase)
                assertNull(convA.session.state.value.actions)
                assertTrue(oldActions.pending.value.isEmpty())
                assertTrue(runCatching { oldActions.commands.prompt("late", requestId = "late-1") }
                    .exceptionOrNull() is RetiredSessionOperation)
                assertTrue(convA.questionDrafts.initial(ticket, question).first().selected.isEmpty())

                server.enqueue(MockResponse().withWebSocketUpgrade(ShellPeer()))
                val next = Conversation("s", url, "cookie=b", "host-key-B", binding = bindings.of(Any(), "cookie=b"))
                convB = next
                withTimeout(5_000) { next.session.state.first { it.phase == NativeChatFrame.Phase.READY } }
                assertNotEquals(convA.binding, next.binding)
                assertTrue(next.binding > 0)
                assertNotEquals(convA.hostKey, next.hostKey)
                // Old host's grant must never match the new Host key even if passed explicitly.
                assertNull(autoAllowOutcome(AutoAllowGrant(convA.hostKey, next.id), next.hostKey, ApprovalRequest("e", "s", "bash")))
                assertEquals(HostOutcome.AllowOnce,
                    autoAllowOutcome(AutoAllowGrant(next.hostKey, next.id), next.hostKey, ApprovalRequest("e", "s", "bash")))
            } finally {
                convB?.close()
                convA.close()
            }
        }
    }

    @Test fun modeForDispatchDefaultsToSteerAndRespectsExplicitHostQueue() {
        val defaultAttempt = Attempt("hi", emptyList())
        assertEquals(PromptMode.STEER, defaultAttempt.modeForDispatch(null, running = true))

        val queuedAttempt = Attempt("hi", emptyList())
        assertEquals(PromptMode.QUEUE, queuedAttempt.modeForDispatch(null, running = true, defaultBusyMode = PromptMode.QUEUE))

        val idleAttempt = Attempt("hi", emptyList())
        assertEquals(PromptMode.QUEUE, idleAttempt.modeForDispatch(null, running = false, defaultBusyMode = PromptMode.STEER))
    }

    @Test fun remoteHostsRoutePreservesSettingsReturnFlagsAndDetailVisitTracksTabShifts() {
        val plain = RemoteHostsPage()
        assertNull(plain.focus)
        assertFalse(plain.fromSettings)
        assertFalse(plain.reopenRelay)
        val scoped = RemoteHostsPage(focus = "sessionBackup", fromSettings = true, reopenRelay = true)
        assertEquals("sessionBackup", scoped.focus)
        assertTrue(scoped.fromSettings)
        assertTrue(scoped.reopenRelay)

        val visit = DetailVisit(null, DetailTab.Plugins, delegated = false)
        val withoutJobs = visit.tabs(0, plugins = true)
        assertEquals(DetailTab.Plugins, withoutJobs[visit.index(withoutJobs)])
        val withJobs = visit.tabs(2, plugins = true)
        assertTrue(visit.index(withJobs) > visit.index(withoutJobs))
        assertEquals(DetailTab.Plugins, withJobs[visit.index(withJobs)])
    }

    @Test fun shellSaveRetryRetainsLastFailedWriteAndClearsOnNextAttempt() {
        val retry = ShellSaveRetry()
        assertNull(retry.take())
        var ran = 0
        val write = { ran++; true }
        retry.record(publishColor = true, write = write)
        val pending = checkNotNull(retry.take())
        assertTrue(pending.first)
        assertTrue(pending.second())
        assertEquals(1, ran)
        retry.clear()
        assertNull(retry.take())
    }
}
