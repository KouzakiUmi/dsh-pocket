package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostReadDelay
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration

class SkillSettingsLogicTest {

    @Test
    fun parsesHostSkillsAndFiltersQueries() {
        val raw = buildJsonObject {
            putJsonArray("skills") {
                add(
                    buildJsonObject {
                        put("name", "release-notes")
                        put("description", "Write changelog")
                        put("modelInvocable", false)
                        put("path", "/repo/.dsh/skills/release-notes/SKILL.md")
                    },
                )
                add(
                    buildJsonObject {
                        put("name", "review")
                        put("description", "Review diff")
                        put("whenToUse", "Before merge")
                    },
                )
                add(
                    buildJsonObject {
                        put("name", "")
                        put("description", "Ignored unnamed entry")
                    },
                )
                add(
                    buildJsonObject {
                        put("description", "Ignored missing name")
                    },
                )
            }
        }
        val skills = parseHostSkills(raw)
        assertEquals(listOf("release-notes", "review"), skills.map { it.name })
        assertFalse(skills[0].modelInvocable)
        assertTrue(skills[1].modelInvocable)
        assertEquals("Before merge", skills[1].whenToUse)
        assertEquals(listOf("review"), filterHostSkills(skills, "merge").map { it.name })
        assertEquals(listOf("release-notes"), filterHostSkills(skills, "changelog").map { it.name })
    }

    @Test(timeout = 30_000)
    fun carrierGatewayCallsSkillsListAndPropagatesErrorsWithoutRetry(): Unit = runBlocking {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var failNext = false
        val carrier = object : DshCarrier {
            override val kind: String = "fake"

            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls.add(endpoint to args)
                if (failNext) {
                    return DshRpcResult.Error(DshRemoteException("boom", "failed"))
                }
                return DshRpcResult.Ok(
                    buildJsonObject {
                        putJsonArray("skills") {
                            add(
                                buildJsonObject {
                                    put("name", "lint")
                                    put("description", "Run lint")
                                },
                            )
                        }
                    },
                )
            }

            override suspend fun openLink(options: DshMuxOptions): DshMuxLink =
                error("No link expected")
        }

        val gw = CarrierHostSkillsGateway(carrier)
        val ok = gw.listSkills("s-1")
        assertEquals(listOf("lint"), ok.map { it.name })
        assertEquals("skills/list", calls.single().first)
        assertEquals("s-1", calls.single().second["request"]!!.jsonObject["sessionId"]!!.jsonPrimitive.content)

        failNext = true
        val err = runCatching { gw.listSkills("s-1") }.exceptionOrNull()
        assertTrue(err is DshRemoteException)
        assertEquals(2, calls.size)

        assertFalse(UnavailableLocalSkillGateway.available)
        assertFalse(UnavailableLocalSkillGateway.list().available)
    }

    @Test(timeout = 30_000)
    fun hostSwitchCancelsStaleSessionLoadAndExcludesSubagents(): Unit = runBlocking {
        val s1 = SessionSummary(
            sessionId = "s1",
            updatedAt = Instant.EPOCH,
            running = false,
            blank = false,
            agentAvailable = true,
        )
        val s2 = SessionSummary(
            sessionId = "s2",
            updatedAt = Instant.EPOCH,
            running = false,
            blank = false,
            agentAvailable = true,
        )
        val sub = SessionSummary(
            sessionId = "sub-1",
            updatedAt = Instant.EPOCH,
            running = false,
            blank = false,
            agentAvailable = true,
            origin = "subagent",
        )
        val deferredS1 = CompletableDeferred<List<HostSkillInfo>>()
        val deferredS2 = CompletableDeferred<List<HostSkillInfo>>()

        val hostGw = object : HostSkillsGateway {
            override suspend fun listSessions(): List<SessionSummary> = listOf(sub, s1, s2)
            override suspend fun listSkills(sessionId: String): List<HostSkillInfo> = when (sessionId) {
                "s1" -> deferredS1.await()
                "s2" -> deferredS2.await()
                else -> emptyList()
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val controller = SkillSettingsController(hostGw, UnavailableLocalSkillGateway, scope)
            controller.start()
            assertEquals(listOf("s1", "s2"), controller.state.value.sessions.map { it.sessionId })
            assertEquals("s1", controller.state.value.selectedSessionId)

            controller.selectSession("s2")
            deferredS2.complete(listOf(HostSkillInfo("from-s2")))
            assertEquals(listOf("from-s2"), controller.state.value.hostSkills.map { it.name })

            // Stale completion from s1 must not overwrite s2.
            deferredS1.complete(listOf(HostSkillInfo("stale-s1")))
            assertEquals(listOf("from-s2"), controller.state.value.hostSkills.map { it.name })

            // Host switch clears selection and pending confirmations.
            controller.resetForHostSwitch()
            assertNull(controller.state.value.selectedSessionId)
            assertTrue(controller.state.value.hostSkills.isEmpty())
            assertNull(controller.state.value.pendingConfirm)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun localMutationsRequireExplicitConfirmationAndRespectCancel(): Unit = runBlocking {
        val skill = LocalSkillSummary(
            name = "open-mail",
            display = "Open Mail",
            description = "Checks inbox",
            state = LocalSkillState.Active,
            uses = 3L,
        )
        val draft = LocalSkillDraft(
            id = "d1",
            name = "new-skill",
            display = "New Skill",
            description = "Learned flow",
        )
        val mutations = mutableListOf<String>()
        val pendingList = CompletableDeferred<LocalSkillListing>()
        var useDeferred = false

        val localGw = object : LocalSkillGateway {
            override suspend fun list(): LocalSkillListing =
                if (useDeferred) pendingList.await()
                else LocalSkillListing(available = true, learn = false, skills = listOf(skill), drafts = listOf(draft))

            override suspend fun get(name: String): LocalSkillDetail = LocalSkillDetail(
                summary = skill,
                sections = LocalSkillSections(entry = "Open app", steps = "Tap inbox"),
                history = listOf(1L),
            )

            override suspend fun setLearn(enabled: Boolean) {
                mutations.add("learn:$enabled")
            }

            override suspend fun setEnabled(name: String, enabled: Boolean): LocalSkillDetail {
                mutations.add("enable:$name:$enabled")
                return LocalSkillDetail(
                    summary = skill.copy(state = if (enabled) LocalSkillState.Active else LocalSkillState.Suspended),
                )
            }

            override suspend fun restore(name: String, expectedVersion: Long?): LocalSkillDetail {
                mutations.add("restore:$name:$expectedVersion")
                return LocalSkillDetail(summary = skill)
            }

            override suspend fun delete(name: String) {
                mutations.add("delete:$name")
            }

            override suspend fun acceptDraft(draftId: String): LocalSkillDetail {
                mutations.add("accept:$draftId")
                return LocalSkillDetail(
                    summary = LocalSkillSummary(name = draft.name, display = draft.display, state = LocalSkillState.Trial),
                )
            }

            override suspend fun discardDraft(draftId: String) {
                mutations.add("discard:$draftId")
            }
        }
        val hostGw = object : HostSkillsGateway {
            override suspend fun listSessions(): List<SessionSummary> = emptyList()
            override suspend fun listSkills(sessionId: String): List<HostSkillInfo> = emptyList()
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val controller = SkillSettingsController(hostGw, localGw, scope)
            controller.start()
            assertEquals(1, controller.state.value.localSkills.size)
            assertEquals(1, controller.state.value.localDrafts.size)

            controller.requestSetLearn(true)
            assertTrue(mutations.isEmpty())
            controller.dismissConfirm()
            assertTrue(mutations.isEmpty())

            controller.requestSetLearn(true)
            controller.confirmPending()
            assertEquals(listOf("learn:true"), mutations)
            assertTrue(controller.state.value.localLearn)

            controller.requestToggleLocalSkill(skill, false)
            assertEquals(1, mutations.size)
            controller.confirmPending()
            assertFalse(controller.state.value.localSkills.single().enabled)

            controller.openLocalDetail(skill)
            assertNotNull(controller.state.value.selectedLocalDetail)
            controller.requestRestoreLocalSkill(skill, 1L)
            controller.confirmPending()
            assertTrue("restore:open-mail:1" in mutations)

            controller.requestAcceptDraft(draft)
            controller.confirmPending()
            assertTrue("accept:d1" in mutations)
            assertTrue(controller.state.value.localDrafts.isEmpty())

            controller.requestDeleteLocalSkill(skill)
            controller.confirmPending()
            assertTrue("delete:open-mail" in mutations)
            assertEquals(SkillPageMode.List, controller.state.value.mode)

            useDeferred = true
            controller.loadLocalSkills()
            controller.cancel()
            pendingList.complete(LocalSkillListing(available = true, learn = false, skills = listOf(skill)))
            assertFalse(controller.state.value.localSkills.any { it.name == "open-mail" })
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun carrierGatewayRetriesStartupUnavailableOnListSkills(): Unit = runBlocking {
        var calls = 0
        val carrier = object : DshCarrier {
            override val kind: String = "fake"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls++
                return if (calls == 1) {
                    DshRpcResult.Error(DshRemoteException("gateway/not-ready", "starting"))
                } else {
                    DshRpcResult.Ok(
                        buildJsonObject {
                            putJsonArray("skills") {
                                add(buildJsonObject {
                                    put("name", "lint")
                                    put("description", "Run lint")
                                })
                            }
                        },
                    )
                }
            }
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No link expected")
        }
        val skills = withContext(HostReadDelay { }) { CarrierHostSkillsGateway(carrier).listSkills("s-1") }
        assertEquals(listOf("lint"), skills.map { it.name })
        assertEquals(2, calls)
    }
}
