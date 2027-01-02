package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.ModelTeamMode
import io.github.kouzakiumi.dsh_pocket.chat.PersonalWindow
import io.github.kouzakiumi.dsh_pocket.chat.TeamDefault
import io.github.kouzakiumi.dsh_pocket.chat.WindowChoice
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class HostModelExtrasTest {
    private fun view(current: String = "default", size: Int = 500000, key: String = "m") = Json.parseToJsonElement(
        """{"provider":"kiro-native","model":"$key","image":false,"tokens":$size,"revision":"v1",
        "current":"$current","scope":"model","choices":[{"id":"default","tokens":500000},
        {"id":"standard","tokens":256000}]}""")

    private inner class Host : DshCarrier {
        override val kind = "fixture"
        var active = true
        var root = true
        var deny = ""
        var mode = false
        var teamDefault = false
        var revision = 1
        var conflict = false
        var history = "null"
        var projectionKind = "sequenced"
        var child = false
        var ignore = false
        var window = view()
        var barrier: (suspend () -> Unit)? = null
        val writes = mutableListOf<JsonObject>()
        val calls = mutableListOf<String>()
        fun extras(local: Boolean = true) = HostModelExtras(this, local, { active }, { it == "s" && root })
        override fun allowsEndpoint(endpoint: String) = endpoint != deny
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No subscription")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            assertTrue(allowsEndpoint(endpoint))
            calls += endpoint
            val value = when (endpoint) {
                "session/projections" -> {
                    assertEquals(Json.parseToJsonElement("""{"request":{"sessionId":"s"}}"""), args)
                    val extra = if (child) """"subagent":{},""" else ""
                    val model = if (history.isEmpty()) "{}" else """{"lastUsed":$history}"""
                    Json.parseToJsonElement("""{"kind":"$projectionKind","asOfSeq":9,"values":{
                        $extra "agentTeam":{"enabled":$mode},"modelSelection":$model}}""")
                }
                "agentTeams/setEnabled" -> {
                    writes += args
                    if (!ignore) mode = args.getValue("enabled").jsonPrimitive.boolean
                    null
                }
                "settings/describe" -> Json.parseToJsonElement("""{"namespaces":[{"ns":"agent-team",
                    "revision":$revision,"autoGenerate":false,"schema":{"type":"object",
                    "dict":{"defaultEnabled":{"type":"boolean"}}},"base":{"defaultEnabled":false},
                    "user":{"defaultEnabled":$teamDefault},"value":{"defaultEnabled":$teamDefault}}]}""")
                "settings/mutate" -> {
                    writes += args
                    if (conflict) throw DshRemoteException("settings/conflict", "conflict")
                    assertEquals("agent-team", args["ns"]?.jsonPrimitive?.content)
                    assertEquals(revision, args["expectedRevision"]?.jsonPrimitive?.int)
                    val op = args.getValue("ops").jsonArray.single().jsonObject
                    assertEquals(Json.parseToJsonElement("""["defaultEnabled"]"""), op["path"])
                    teamDefault = op["value"]?.jsonPrimitive?.boolean ?: false
                    revision++
                    null
                }
                "appAuth/modelWindow" -> {
                    assertEquals(Json.parseToJsonElement("""{"provider":"kiro-native","model":"m"}"""), args)
                    window
                }
                "appAuth/selectModelWindow" -> { writes += args; window }
                else -> error(endpoint)
            }
            barrier?.invoke()
            return DshRpcResult.Ok(value)
        }
    }

    @Test fun teamRechecksHistoryAndVerifiesTheHostAfterOneWrite(): Unit = runBlocking {
        val h = Host()
        val extras = h.extras(local = false)
        val off = checkNotNull(extras.readTeam("s"))
        assertEquals(ModelTeamMode(false, false), off)
        val on = extras.setTeam("s", off, true)
        assertEquals(ModelTeamMode(true, false), on)
        assertEquals(Json.parseToJsonElement("""{"agentId":"s","enabled":true}"""), h.writes.single())
        h.history = "{}"
        assertTrue(runCatching { extras.setTeam("s", on, false) }.isFailure)
        assertEquals(1, h.writes.size)
        h.ignore = true
        assertTrue(runCatching { extras.setTeam("s", ModelTeamMode(true, true), false) }.isFailure)
        assertEquals(2, h.writes.size)
        assertTrue(h.mode)
    }

    @Test fun explicitTeamDefaultHasItsOwnRevisionAndNeverReplaysOrChangesTheCurrentSession(): Unit = runBlocking {
        val host = Host()
        val extras = host.extras()
        assertNull(extras.readTeamDefault("child"))
        val shown = checkNotNull(extras.readTeamDefault("s"))
        assertEquals(TeamDefault(false, 1, true), shown)
        assertTrue(host.writes.isEmpty())
        host.revision++
        assertTrue(runCatching { extras.setTeamDefault("s", shown, true) }.isFailure)
        assertTrue(host.writes.isEmpty())
        val updated = checkNotNull(extras.readTeamDefault("s"))
        val saved = extras.setTeamDefault("s", updated, true)
        assertEquals(TeamDefault(true, 3, true), saved)
        assertFalse(host.mode)
        host.conflict = true
        assertTrue(runCatching { extras.setTeamDefault("s", saved, false) }.isFailure)
        assertEquals(2, host.calls.count { it == "settings/mutate" })
        assertFalse("agentTeams/setEnabled" in host.calls)
        host.active = false
        assertTrue(runCatching { extras.setTeamDefault("s", saved, false) }.isFailure)
        assertEquals(2, host.writes.size)
    }

    @Test fun childUnsequencedUnknownHistoryAndUnsupportedEndpointsCannotSwitchTeams(): Unit = runBlocking {
        val h = Host()
        val extras = h.extras()
        assertNull(extras.readTeam("other"))
        h.deny = "agentTeams/setEnabled"
        assertNull(extras.readTeam("s"))
        h.deny = "session/projections"
        assertNull(extras.readTeam("s"))
        assertTrue(h.calls.isEmpty())
        h.deny = ""
        h.child = true
        assertNull(extras.readTeam("s"))
        h.child = false
        h.projectionKind = "partial"
        assertNull(extras.readTeam("s"))
        h.projectionKind = "sequenced"
        h.history = ""
        val unknown = checkNotNull(extras.readTeam("s"))
        assertNull(unknown.hasRequests)
        assertTrue(runCatching { extras.setTeam("s", unknown, true) }.isFailure)
        assertTrue(h.writes.isEmpty())
    }

    @Test(timeout = 10000) fun switchingLoginOrLosingRootDuringPreflightPreventsTheWrite(): Unit = runBlocking {
        for (login in listOf(true, false)) {
            val h = Host()
            val extras = h.extras()
            val hold = CompletableDeferred<Unit>()
            val started = CompletableDeferred<Unit>()
            h.barrier = { started.complete(Unit); hold.await() }
            val pending = async { runCatching { extras.setTeam("s", ModelTeamMode(false, false), true) } }
            started.await()
            if (login) h.active = false else h.root = false
            hold.complete(Unit)
            assertTrue(pending.await().isFailure)
            assertTrue(h.writes.isEmpty())
        }
    }

    @Test fun windowsRequireMatchingIdentityAndUnambiguousBoundedChoices() {
        assertEquals(PersonalWindow(), parseModelWindow(view(key = "stale"), "kiro-native", "m"))
        val valid = parseModelWindow(view(), "kiro-native", "m")
        assertEquals(false, valid.image)
        assertEquals(listOf(256000, 500000), valid.capacities.map { it.tokens })
        for (bad in listOf("""{"id":"standard","tokens":1}""", """{"id":"x","tokens":"1"}""",
            """{"id":"x","tokens":2147483648}""", """{"id":"x","tokens":0}""")) {
            val invalid = view().jsonObject.toMutableMap()
            invalid["choices"] = JsonArray(invalid.getValue("choices").jsonArray + Json.parseToJsonElement(bad))
            assertTrue(parseModelWindow(JsonObject(invalid), "kiro-native", "m").choices.isEmpty())
        }
        val tiers = listOf(WindowChoice("extended", 500000), WindowChoice("default", 500000))
        val fixed = valid.copy(current = "extended", choices = tiers)
        assertTrue(fixed.selected(fixed.capacities.single()))
        assertEquals("default", fixed.capacities.single().id)
    }

    @Test fun windowWritesRequireLocalOwnershipARevisionAndExactHostConfirmation(): Unit = runBlocking {
        val h = Host()
        val extras = h.extras()
        val shown = extras.readWindow("kiro-native", "m")
        suspend fun save(owner: HostModelExtras = extras, before: PersonalWindow = shown) =
            owner.chooseWindow("kiro-native", "m", before, "standard")
        assertTrue(runCatching { save(h.extras(false)) }.isFailure)
        assertTrue(runCatching { save(before = shown.copy(revision = null)) }.isFailure)
        h.deny = "appAuth/selectModelWindow"
        assertTrue(extras.readWindow("kiro-native", "m").choices.isEmpty())
        assertTrue(runCatching { save() }.isFailure)
        assertTrue(h.writes.isEmpty())
        h.deny = ""
        for (wrong in listOf(view(), view("standard", 200000), view("standard", 256000, "other"))) {
            h.window = wrong
            assertTrue(runCatching { save() }.isFailure)
        }
        h.window = view("standard", 256000)
        assertEquals(256000, save().tokens)
        assertEquals(4, h.writes.size)
        assertEquals(Json.parseToJsonElement(
            """{"provider":"kiro-native","model":"m","revision":"v1","choice":"standard"}"""), h.writes.last())
        h.barrier = { h.active = false }
        assertTrue(runCatching { save() }.isFailure)
        assertEquals(5, h.writes.size)
        assertTrue(runCatching { save() }.isFailure)
        assertEquals(5, h.writes.size)
    }

    @Test fun missingOptionalMethodsHideOnlyTheirControlsWhileBusyAndAuthFailuresStayRetryable(): Unit = runBlocking {
        withContext(HostReadDelay { }) {
            val h = Host()
            val extras = h.extras()
            h.barrier = { throw DshRemoteException("gateway/method-not-found", "absent") }
            assertEquals(PersonalWindow(), extras.readWindow("kiro-native", "m"))
            assertNull(extras.readTeam("s"))
            assertNull(extras.readTeamDefault("s"))
            h.barrier = { throw DshRemoteException("gateway/invocation-unavailable", "absent",
                buildJsonObject { put("endpoint", "appAuth/modelWindow") }) }
            assertEquals(PersonalWindow(), extras.readWindow("kiro-native", "m"))
            assertTrue(runCatching { extras.readTeam("s") }.exceptionOrNull() is DshRemoteException)
            h.barrier = { throw DshHttpException(503, "busy") }
            assertTrue(runCatching { extras.readTeam("s") }.exceptionOrNull() is DshHttpException)
            h.barrier = { throw DshHttpException(403, "expired") }
            assertTrue(runCatching { extras.readTeamDefault("s") }.exceptionOrNull() is DshHttpException)
            assertTrue(h.writes.isEmpty())
        }
    }

    @Test fun olderHostCanOmitWindowSupportButAccessFailuresSurfaceForRetry(): Unit = runBlocking {
        withContext(HostReadDelay { }) {
            val h = Host()
            val extras = h.extras()
            suspend fun read() = extras.readWindow("kiro-native", "m")
            h.deny = "appAuth/modelWindow"
            assertEquals(PersonalWindow(), read())
            assertTrue(h.calls.isEmpty())
            h.deny = ""
            h.barrier = { throw DshHttpException(404, "absent") }
            assertEquals(PersonalWindow(), read())
            h.barrier = { throw DshRemoteException("METHOD_NOT_FOUND", "absent") }
            assertEquals(PersonalWindow(), read())
            h.barrier = { throw DshHttpException(401, "expired") }
            assertTrue(runCatching { read() }.exceptionOrNull() is DshHttpException)
            h.barrier = { throw DshTransportException("interrupted") }
            assertTrue(runCatching { read() }.exceptionOrNull() is DshTransportException)
            // 404 (1) + METHOD_NOT_FOUND (1) + 401 (1) + DshTransportException (1 + 2 retries).
            assertEquals(6, h.calls.size)
            assertTrue(h.writes.isEmpty())
        }
    }
}
