package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration

class ScheduleSettingsLogicTest {

    private val en = L10n.of(L10nLocale.En)

    @Test
    fun parsesLegacyAndTargetTasksAndFiltersBySession() {
        val legacyActive = buildJsonObject {
            put("id", "old-1")
            put("sessionId", "s1")
            put("kind", "daily")
            put("prompt", "First line\nSecond line")
            put("time", "09:00")
            put("timeZone", "UTC")
            put("status", "active")
            putJsonObject("lastDelivery") { put("deliveredAt", "2026-12-01T09:00:00Z") }
        }
        val legacyEnded = buildJsonObject {
            put("id", "old-2")
            put("sessionId", "s1")
            put("kind", "at")
            put("prompt", "Once")
            put("status", "inactive")
        }
        val targetNew = buildJsonObject {
            put("id", "tgt-new")
            put("kind", "every")
            put("title", "Hourly")
            put("prompt", "Ping")
            put("everySeconds", 3600)
            putJsonObject("target") {
                put("kind", "new")
                putJsonObject("create") {}
            }
            putJsonArray("involvedSessionIds") { add(JsonPrimitive("s1")) }
            put("status", "active")
            put("updatedAt", "2026-12-01T00:00:00Z")
        }
        val targetPaused = buildJsonObject {
            put("id", "tgt-paused")
            put("kind", "rrule")
            put("title", "Paused")
            put("prompt", "Wait")
            putJsonObject("target") {
                put("kind", "new_once")
                put("sessionId", "target-s")
            }
            putJsonArray("involvedSessionIds") { add(JsonPrimitive("s1")) }
            put("status", "paused")
        }
        val invalidTarget = buildJsonObject {
            put("id", "bad-1")
            putJsonObject("target") { put("kind", "unknown") }
            put("status", "active")
        }
        val missingSession = buildJsonObject {
            put("id", "bad-2")
            put("kind", "at")
            put("status", "active")
        }

        val parsed = listOf(
            legacyActive,
            legacyEnded,
            targetNew,
            targetPaused,
            invalidTarget,
            missingSession,
        ).mapNotNull(ScheduleTask::fromJson)

        assertEquals(4, parsed.size)
        val first = parsed[0]
        assertEquals("First line", first.title)
        assertTrue(first.active)
        assertTrue(first.recurring)
        assertFalse(first.record.containsKey("sessionId"))
        assertFalse(first.record.containsKey("status"))
        assertFalse(first.record.containsKey("lastDelivery"))

        val second = parsed[1]
        assertFalse(second.active)
        assertTrue(second.isEnded)

        val third = parsed[2]
        assertTrue(third.usesTargetProtocol)
        assertNull(third.sessionId)
        assertTrue(third.active)

        val fourth = parsed[3]
        assertTrue(fourth.isPaused)
        assertTrue(fourth.isCustomRule)
        assertTrue(fourth.recurring)
        assertNull(fourth.sessionId)
        val paused = ScheduleSettingsState(tasks = parsed, filter = ScheduleFilter.Paused)
        assertEquals(listOf(fourth), paused.filteredTasks())
        assertEquals(1, paused.endedCount)
        assertEquals(listOf(second), paused.copy(filter = ScheduleFilter.Ended).filteredTasks())

        assertEquals(listOf("old-1", "tgt-new"), filterSessionSchedules(parsed, "s1").map { it.id })
    }

    @Test
    fun cronParserShapesAndValidationMatchHostRules() {
        val daily = tryParseScheduleCron("30 9 * * *")
        assertNotNull(daily)
        assertEquals(ScheduleCronShape.Daily(9, 30), recognizeScheduleCronShape(daily!!))
        assertEquals("30 9 * * *", scheduleCronShapeExpression(ScheduleCronShape.Daily(9, 30)))

        val weekly = tryParseScheduleCron("0 18 * * 1,3,5")
        assertNotNull(weekly)
        assertEquals(ScheduleCronShape.Weekly(listOf(1, 3, 5), 18, 0), recognizeScheduleCronShape(weekly!!))

        val sunday7 = tryParseScheduleCron("0 10 * * 7")
        assertNotNull(sunday7)
        assertTrue(sunday7!!.matchesDate(12, 6, 7))
        assertFalse(sunday7.matchesDate(12, 7, 1))

        // Vixie DOM/DOW OR semantics when neither field starts with '*'.
        val domOrDow = tryParseScheduleCron("0 9 15 * 1")!!
        assertTrue(domOrDow.matchesDate(12, 15, 3))
        assertTrue(domOrDow.matchesDate(12, 7, 1))
        assertFalse(domOrDow.matchesDate(12, 8, 2))

        assertTrue(parseScheduleCron("") is ScheduleCronResult.Error)
        assertTrue(parseScheduleCron(" 0 9 * * *") is ScheduleCronResult.Error)
        assertTrue(parseScheduleCron("0 9 * *") is ScheduleCronResult.Error)
        assertTrue(parseScheduleCron("60 9 * * *") is ScheduleCronResult.Error)
        assertTrue(parseScheduleCron("0 9 * * MON") is ScheduleCronResult.Error)

        val monthlyDraft = ScheduleDraft(
            kind = ScheduleRepeatKind.Monthly,
            hour = 8,
            minute = 15,
            monthDays = setOf(1, 15),
            timeZone = "UTC",
        )
        assertEquals(
            ScheduleCronTiming("15 8 1,15 * *", "UTC"),
            monthlyDraft.toTiming(),
        )
        assertNotNull(ScheduleDraft(kind = ScheduleRepeatKind.Interval, interval = 30, unit = ScheduleIntervalUnit.Second).validate())
        assertNull(ScheduleDraft(kind = ScheduleRepeatKind.Interval, interval = 60, unit = ScheduleIntervalUnit.Second).validate())
        assertNotNull(ScheduleDraft(kind = ScheduleRepeatKind.Once, date = "2025-02-29", timeZone = "UTC").validate())
        assertNull(ScheduleDraft(kind = ScheduleRepeatKind.Once, date = "2024-02-29", timeZone = "UTC").validate())
    }

    @Test(timeout = 30_000)
    fun carrierGatewayUsesTargetAndLegacyWireShapesWithoutSilentRetry(): Unit = runBlocking {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val carrier = FakeScheduleCarrier { endpoint, args ->
            calls.add(endpoint to args)
            when (endpoint) {
                "schedule/catalog" -> DshRpcResult.Ok(
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("id", "tgt-1")
                                put("kind", "every")
                                put("title", "Standup")
                                put("prompt", "Check board")
                                put("everySeconds", 3600)
                                putJsonObject("target") { put("kind", "new") }
                                put("status", "active")
                            },
                        )
                    },
                )
                "schedule/edit" -> {
                    val req = args["request"]!!.jsonObject
                    when (req["action"]!!.jsonPrimitive.content) {
                        "update" -> DshRpcResult.Ok(
                            buildJsonObject {
                                put("id", "tgt-1")
                                put("code", "schedule_conflict")
                            },
                        )
                        "delete" -> DshRpcResult.Ok(
                            buildJsonObject {
                                put("id", "tgt-1")
                                put("deleted", true)
                            },
                        )
                        else -> DshRpcResult.Ok(JsonNull)
                    }
                }
                "schedule/run" -> DshRpcResult.Ok(
                    buildJsonObject {
                        put("id", "tgt-1")
                        put("code", "schedule_execution_pending")
                    },
                )
                else -> DshRpcResult.Ok(JsonNull)
            }
        }
        val gw = CarrierScheduleSettingsGateway(carrier)
        assertTrue(runCatching { gw.sendCreateRequest("s", "do not dispatch") }.isFailure)
        val dispatched = mutableListOf<Triple<String, String, String?>>()
        val bound = CarrierScheduleSettingsGateway(carrier) { id, text, zone -> dispatched.add(Triple(id, text, zone)) }
        bound.sendCreateRequest("s", "confirmed", "UTC")
        assertEquals(listOf(Triple("s", "confirmed", "UTC")), dispatched)
        assertTrue(calls.isEmpty())
        val task = gw.listCatalog().single()
        assertTrue(gw.canToggle(task))

        val update = gw.updateTask(task, title = "Renamed")
        assertFalse(update.updated)
        assertEquals("schedule_conflict", update.code)
        val editReq = calls.first { it.first == "schedule/edit" }.second["request"]!!.jsonObject
        assertEquals(JsonNull, editReq["expectedUpdatedAt"])
        assertEquals(1, calls.count { it.first == "schedule/edit" })

        val runError = runCatching { gw.runTaskNow(task) }.exceptionOrNull()
        assertTrue(runError is DshRemoteException)
        assertEquals("schedule_execution_pending", (runError as DshRemoteException).code)
        assertEquals(0, calls.count { it.first == "session/prompt" })

        assertTrue(gw.deleteTask(task))
    }

    @Test
    fun directCreationHonorsTargetsAndOnlyAnExplicitlyMissingSessionEndpointCanUseTheQueue() {
        val queued = mutableListOf<String>()
        val requests = mutableListOf<JsonObject>()
        var failure: DshRemoteException? = null
        var malformed = false
        val carrier = FakeScheduleCarrier { endpoint, args ->
            assertEquals("schedule/create", endpoint)
            val request = args.getValue("request").jsonObject
            requests.add(request)
            failure?.let { return@FakeScheduleCarrier DshRpcResult.Error(it) }
            DshRpcResult.Ok(buildJsonObject {
                put("id", "new-id")
                put("status", "active")
                put("executionActive", true)
                put("deliveryFloorEndsAt", "2030-01-01T00:00:00Z")
                if (!malformed) put("target", request.getValue("target"))
            })
        }
        val gateway = CarrierScheduleSettingsGateway(carrier) { id, _, _ -> queued.add(id) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val controller = ScheduleSettingsController(gateway, scope, en, initialSession = "s", defaultTimeZone = "UTC")
            fun submit(target: ScheduleTarget): ScheduleSettingsState {
                controller.openCreate()
                controller.updateEditor { it.copy(title = "Digest", prompt = "Check", timeText = "09:30", target = target) }
                val count = requests.size
                controller.submitEditor()
                assertEquals(count, requests.size)
                controller.confirmPending()
                assertEquals(count + 1, requests.size)
                return controller.state.value
            }
            for (target in ScheduleTarget.entries) {
                val result = submit(target)
                assertEquals("created", result.notice)
                val request = requests.last()
                val destination = request.getValue("target").jsonObject
                assertEquals(target.wire, destination.getValue("kind").jsonPrimitive.content)
                assertEquals(if (target == ScheduleTarget.Session) "s" else null, destination["sessionId"]?.jsonPrimitive?.content)
                assertTrue(request.getValue("timing").jsonObject.containsKey("kind"))
                val task = result.tasks.single()
                assertTrue(task.executionActive)
                val deadline = java.time.Instant.parse("2030-01-01T00:00:00Z")
                assertFalse(task.canRunNow(deadline))
                assertFalse(task.copy(executionActive = false).canRunNow(deadline.minusMillis(1)))
                assertTrue(task.copy(executionActive = false).canRunNow(deadline))
            }
            malformed = true
            assertNotNull(submit(ScheduleTarget.Session).actionError)
            failure = DshRemoteException("permission-denied", "denied")
            assertNotNull(submit(ScheduleTarget.Session).actionError)
            failure = DshRemoteException("gateway/invocation-unavailable", "missing",
                buildJsonObject { put("endpoint", "schedule/create") })
            assertNotNull(submit(ScheduleTarget.NewEachRun).actionError)
            assertTrue(queued.isEmpty())
            assertEquals("sent", submit(ScheduleTarget.Session).notice)
            assertEquals(listOf("s"), queued)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun delayedInitialTaskCannotTakeOverTheCreateForm() {
        val catalog = CompletableDeferred<DshRpcResult>()
        val gateway = CarrierScheduleSettingsGateway(FakeScheduleCarrier { endpoint, _ ->
            assertEquals("schedule/catalog", endpoint)
            catalog.await()
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val controller = ScheduleSettingsController(gateway, scope, en, initialSession = "s", initialTask = "t")
            controller.start()
            controller.openCreate()
            controller.updateEditor { it.copy(title = "Unfinished") }
            catalog.complete(DshRpcResult.Ok(buildJsonArray {
                add(buildJsonObject { put("id", "t"); put("sessionId", "s"); put("kind", "daily") })
            }))
            assertEquals("t", controller.state.value.tasks.single().id)
            assertEquals(SchedulePageMode.Create, controller.state.value.mode)
            assertEquals("Unfinished", controller.state.value.editor?.title)
        } finally { scope.cancel() }
    }

    @Test
    fun backProtectsOnlyChangedFieldsAndNeverDropsAnInFlightEdit() {
        val response = CompletableDeferred<DshRpcResult>()
        val gateway = CarrierScheduleSettingsGateway(FakeScheduleCarrier { endpoint, _ ->
            assertEquals("schedule/update", endpoint)
            response.await()
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val controller = ScheduleSettingsController(gateway, scope, en, initialSession = "s", defaultTimeZone = "UTC")
            val state = controller.state
            controller.openCreate()
            controller.submitEditor()
            assertNotNull(state.value.editor?.titleError)
            assertFalse(controller.navigateBack())
            assertEquals(SchedulePageMode.List, state.value.mode)
            controller.openCreate()
            val initial = requireNotNull(state.value.editor)
            controller.updateEditor { it.copy(timeText = "17:00") }
            controller.navigateBack()
            assertTrue(state.value.confirmDiscard)
            controller.navigateBack()
            assertFalse(state.value.confirmDiscard)
            assertEquals("17:00", state.value.editor?.timeText)
            controller.updateEditor { initial }
            controller.navigateBack()
            assertEquals(SchedulePageMode.List, state.value.mode)

            controller.openCreate()
            controller.updateEditor { it.copy(title = "Digest", prompt = "Summarize") }
            controller.submitEditor()
            assertTrue(state.value.pendingConfirm is ScheduleConfirmAction.Create)
            controller.navigateBack()
            assertNull(state.value.pendingConfirm)
            assertFalse(state.value.confirmDiscard)
            controller.navigateBack()
            assertTrue(state.value.confirmDiscard)
            controller.confirmPending()
            assertEquals(SchedulePageMode.List, state.value.mode)
            assertNull(state.value.editor)

            val task = requireNotNull(ScheduleTask.fromJson(buildJsonObject {
                put("id", "daily"); put("sessionId", "s"); put("kind", "daily")
                put("time", "09:00"); put("timeZone", "UTC"); put("status", "active")
                put("title", "Digest"); put("prompt", "Summarize")
            }))
            controller.openEdit(task)
            controller.navigateBack()
            assertEquals(SchedulePageMode.Detail, state.value.mode)
            controller.openEdit(task)
            controller.updateEditor { it.copy(prompt = "Updated") }
            controller.submitEditor()
            assertTrue(state.value.busy)
            assertFalse(controller.navigateBack())
            controller.updateEditor { it.copy(prompt = "Late edit") }
            assertFalse(state.value.confirmDiscard)
            assertEquals("Updated", state.value.editor?.prompt)
            response.complete(DshRpcResult.Error(DshRemoteException("permission-denied", "denied")))
            assertNotNull(state.value.editor?.saveError)
            controller.navigateBack()
            assertTrue(state.value.confirmDiscard)
            controller.confirmPending()
            assertEquals(SchedulePageMode.Detail, state.value.mode)
            assertEquals(task, state.value.selectedTask)
            assertNull(state.value.editor)
        } finally { scope.cancel() }
    }

    @Test(timeout = 30_000)
    fun controllerRequiresConfirmationAndDropsStaleResultsAfterCancel(): Unit = runBlocking {
        val sampleTask = ScheduleTask.fromJson(
            buildJsonObject {
                put("id", "t1")
                put("kind", "daily")
                put("title", "Daily")
                put("prompt", "Summarize")
                put("time", "09:00")
                put("timeZone", "UTC")
                putJsonObject("target") { put("kind", "new") }
                put("status", "active")
                put("updatedAt", "v1")
            },
        )!!
        val deletedIds = mutableListOf<String>()
        val toggled = mutableListOf<Pair<String, Boolean>>()
        val created = mutableListOf<String>()
        var failToggle = true
        val pendingCatalog = CompletableDeferred<List<ScheduleTask>>()
        var useDeferred = false

        val fakeGateway = object : ScheduleSettingsGateway {
            override suspend fun listCatalog(): List<ScheduleTask> =
                if (useDeferred) pendingCatalog.await() else listOf(sampleTask)

            override suspend fun readHistory(task: ScheduleTask, limit: Int, before: String?): ScheduleHistory =
                if (before == null) {
                    ScheduleHistory(
                        runs = listOf(ScheduleRun("2026-12-01T09:00:00Z", "2026-12-01T09:00:02Z", "Run 1")),
                        nextBefore = "c1",
                        pruned = true,
                        retentionDays = 30,
                        retentionRecords = 100,
                    )
                } else {
                    ScheduleHistory(
                        runs = listOf(ScheduleRun("2026-11-30T09:00:00Z", "2026-11-30T09:00:02Z", "Run 2")),
                        nextBefore = null,
                    )
                }

            override suspend fun updateTask(
                task: ScheduleTask,
                title: String?,
                prompt: String?,
                timing: ScheduleTiming?,
            ): ScheduleUpdate = ScheduleUpdate(updated = false, code = "schedule_conflict")

            override suspend fun setTaskEnabled(task: ScheduleTask, enabled: Boolean): ScheduleUpdate {
                toggled.add(task.id to enabled)
                return if (failToggle) {
                    ScheduleUpdate(updated = false, code = "unsupported")
                } else {
                    ScheduleUpdate(updated = true, task = task.copy(active = enabled, status = if (enabled) "active" else "paused"))
                }
            }

            override suspend fun deleteTask(task: ScheduleTask): Boolean {
                deletedIds.add(task.id)
                return true
            }

            override suspend fun runTaskNow(task: ScheduleTask, timeZone: String?): ScheduleTask? = task

            override suspend fun sendCreateRequest(sessionId: String, requestText: String, timeZone: String?) {
                created.add(sessionId)
            }

            override fun canToggle(task: ScheduleTask): Boolean = task.usesTargetProtocol && !task.isEnded
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val controller = ScheduleSettingsController(fakeGateway, scope, en, defaultTimeZone = "UTC")
            controller.start()
            assertEquals(1, controller.state.value.tasks.size)

            // Open detail and paginate history.
            controller.openDetail(sampleTask)
            assertEquals(1, controller.state.value.history?.runs?.size)
            controller.loadMoreHistory()
            assertEquals(2, controller.state.value.history?.runs?.size)
            assertNull(controller.state.value.history?.nextBefore)

            // Toggle requires confirmation and never fakes local state on host refusal.
            controller.requestToggle(sampleTask, false)
            assertTrue(toggled.isEmpty())
            assertTrue(controller.state.value.pendingConfirm is ScheduleConfirmAction.Toggle)
            controller.confirmPending()
            assertEquals(listOf("t1" to false), toggled)
            assertTrue(controller.state.value.tasks.single().active)
            assertNotNull(controller.state.value.actionError)

            failToggle = false
            controller.requestToggle(sampleTask, false)
            controller.confirmPending()
            assertFalse(controller.state.value.tasks.single().active)

            // Delete requires explicit confirmation; cancel leaves task intact.
            controller.requestDelete(sampleTask)
            assertTrue(deletedIds.isEmpty())
            controller.dismissConfirm()
            assertTrue(deletedIds.isEmpty())
            controller.requestDelete(sampleTask)
            controller.confirmPending()
            assertEquals(listOf("t1"), deletedIds)
            assertTrue(controller.state.value.tasks.isEmpty())

            // Create validates inputs and opens confirmation before sending prompt.
            controller.openCreate()
            controller.submitEditor()
            assertNotNull(controller.state.value.editor?.titleError)
            assertNotNull(controller.state.value.editor?.sessionError)
            controller.updateEditor {
                it.copy(title = "Digest", prompt = "Write summary", sessionId = "s1", timeText = "09:30")
            }
            controller.submitEditor()
            assertTrue(created.isEmpty())
            assertTrue(controller.state.value.pendingConfirm is ScheduleConfirmAction.Create)
            controller.confirmPending()
            assertEquals(listOf("s1"), created)
            assertEquals("sent", controller.state.value.notice)

            // Cancel drops stale refresh responses.
            useDeferred = true
            controller.refresh()
            controller.cancel()
            pendingCatalog.complete(listOf(sampleTask))
            assertTrue(controller.state.value.tasks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    private class FakeScheduleCarrier(
        private val handler: suspend (String, JsonObject) -> DshRpcResult,
    ) : DshCarrier {
        override val kind: String = "fake"

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            handler(endpoint, args)

        override suspend fun openLink(options: DshMuxOptions): DshMuxLink =
            error("No stream link in ScheduleSettingsLogicTest")
    }
}
