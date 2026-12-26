package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.RetiredSessionOperation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SessionTimelineActionsTest {
    private val s = L10n.of(L10nLocale.En)

    private fun task(status: String = "active"): TimelineTarget {
        val tree = TimelineTree(Json.parseToJsonElement("""
            {"id":"t","title":"Plan","tasks":[
            {"id":"a","title":"Child","done":[1,2],"status":"$status","priority":"P1"}]}
        """).jsonObject)
        return TimelineTarget(tree, tree.tasks.single())
    }

    private val requests = mutableListOf<JsonObject>()
    private val prompts = mutableListOf<String>()
    private var live = true
    private var dispatch = true
    private var answered = false

    private fun reply(payload: JsonObject) = buildJsonObject {
        put("action", payload.getValue("action"))
        if ("target" in payload) {
            put("dispatch", dispatch)
            putJsonObject("annotation") {
                for (key in listOf("id", "text", "target")) put(key, payload.getValue(key))
                put("createdAt", 1)
                if (answered) putJsonObject("reply") { put("text", "done"); put("createdAt", 2) }
            }
            putJsonObject("context") {
                put("taskTitle", "Updated")
                put("note", "x".repeat(202))
                put("start", "09:00")
                put("end", "09:30")
            }
        }
    }

    private fun editor(
        save: suspend (JsonObject) -> JsonObject? = { reply(it) },
        notify: suspend () -> Unit = {},
    ) = TimelineEditor("session", { live }, { requests.add(it); save(it) }) {
        prompts.add(it)
        notify()
    }

    @Test fun pauseDispatchesOnceAndRecordsAcceptanceWithoutChangingTheTask() = runBlocking {
        val target = task()
        assertEquals(TimelineResult.Requested, editor().submit(s, target, TimelineChoice.Control))
        val request = requests.first()
        assertEquals("control", request["action"].presetString())
        assertEquals("session", request["sessionId"].presetString())
        assertEquals("pause", request["intent"].presetString())
        assertEquals(s.chatTimelineMsgPause, request["text"].presetString())
        assertEquals(Json.parseToJsonElement("""{"kind":"task","tree":"t","task":"a"}"""), request["target"])
        val id = request["id"].presetString()!!
        assertTrue(id.startsWith("note-"))
        val message = prompts.single()
        assertTrue(message.contains("Updated (a)"))
        assertTrue(message.contains("Plan (t)"))
        assertTrue(message.contains("x".repeat(200) + "…"))
        assertTrue(message.contains(s.chatTimelineMsgReference + ": " + id))
        assertTrue(message.endsWith(s.chatTimelineMsgPause + "\n" + s.chatTimelineMsgControlReply))
        assertEquals(2, requests.size)
        assertEquals(Json.parseToJsonElement("""
            {"action":"delivery","sessionId":"session","id":"$id","delivery":"accepted"}
        """), requests.last())
        assertEquals("active", target.status)
    }

    @Test fun alreadyDispatchedPlanResumeHasNoSecondPromptOrReceipt() = runBlocking {
        dispatch = false
        val plan = TimelineTarget(task("paused").tree)
        assertEquals(TimelineResult.Requested, editor().submit(s, plan, TimelineChoice.Control))
        val saved = requests.single()
        assertEquals("resume", saved["intent"].presetString())
        assertEquals(s.chatTimelineMsgResume, saved["text"].presetString())
        assertEquals(Json.parseToJsonElement("""{"kind":"tree","tree":"t"}"""), saved["target"])
        assertTrue(prompts.isEmpty())
    }

    @Test fun ambiguousPromptWritesUnknownOnlyOnce() = runBlocking {
        val result = editor(notify = { error("reply lost") }).submit(s, task(), TimelineChoice.Control)
        assertEquals(TimelineResult.SavedOnly, result)
        assertEquals(1, prompts.size)
        assertEquals(listOf("control", "delivery"), requests.map { it["action"].presetString() })
        assertEquals("unknown", requests.last()["delivery"].presetString())
    }

    @Test fun lostReceiptAfterDispatchDoesNotOfferOrAttemptAnotherSend() = runBlocking {
        val editor = editor(save = {
            if (it["action"].presetString() == "delivery") error("reply lost")
            reply(it)
        })
        assertEquals(TimelineResult.ReceiptUnknown, editor.submit(s, task(), TimelineChoice.Control))
        assertEquals(1, prompts.size)
        assertEquals(2, requests.size)
    }

    @Test fun reportDiscussionIncludesItsWindowAndSkipsAnsweredNotes() = runBlocking {
        val report = TimelineReport.parse(Json.parseToJsonElement("""
            {"id":"r","start":1,"end":2,"level":0,
             "summary":{"progress":["moved"],"uncertainties":["maybe"],"userActions":["ask"]}}
        """).jsonObject)!!
        val target = TimelineTarget(report = report)
        val editor = editor()
        assertEquals(TimelineResult.Failed, editor.submit(s, target, TimelineChoice.Control))
        assertEquals(TimelineResult.Failed, editor.submit(s, target, TimelineChoice.Note(" \n ")))
        assertEquals(TimelineResult.Noted, editor.submit(s, target, TimelineChoice.Note("  review  ")))
        val saved = requests.single()
        assertEquals("annotate", saved["action"].presetString())
        assertEquals("review", saved["text"].presetString())
        assertEquals(Json.parseToJsonElement("""{"kind":"report","report":"r"}"""), saved["target"])
        for (part in listOf("09:00 – 09:30 (r)", "moved", "maybe", "ask", "review")) {
            assertTrue(prompts.single().contains(part))
        }
        answered = true
        assertEquals(TimelineResult.Noted, editor.submit(s, task(), TimelineChoice.Note("why")))
        assertEquals(2, requests.size)
        assertEquals(1, prompts.size)
    }

    @Test fun priorityIncludesExplicitNullToClearAndNeverNotifiesTheAgent() = runBlocking {
        val editor = editor()
        val target = task()
        for (value in listOf("P0", "P1", "P2", "P3", null)) {
            assertEquals(TimelineResult.Prioritized, editor.submit(s, target, TimelineChoice.Priority(value)))
        }
        assertEquals(TimelineResult.Failed, editor.submit(s, target, TimelineChoice.Priority("P4")))
        assertEquals(listOf("P0", "P2", "P3", null), requests.map { it["priority"].presetString() })
        assertEquals(Json.parseToJsonElement("""
            {"action":"priority","sessionId":"session","tree":"t","task":"a","priority":null}
        """), requests.last())
        assertTrue(prompts.isEmpty())
    }

    @Test fun duplicateTapAndReplacedLoginCannotDispatchOrAcknowledge() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val editor = editor(save = { entered.complete(Unit); release.await(); reply(it) })
        val first = async { editor.submit(s, task(), TimelineChoice.Control) }
        entered.await()
        assertEquals(TimelineResult.Busy, editor.submit(s, task(), TimelineChoice.Control))
        live = false
        release.complete(Unit)
        try {
            first.await()
            fail("Retired registration")
        } catch (_: RetiredSessionOperation) { }
        assertEquals(1, requests.size)
        assertTrue(prompts.isEmpty())
    }

    @Test fun replacedSessionAfterPromptMustNotReceiveOldDelivery() = runBlocking {
        try {
            editor(notify = { live = false }).submit(s, task(), TimelineChoice.Control)
            fail("Retired session")
        } catch (_: RetiredSessionOperation) { }
        assertEquals(1, requests.size)
        assertEquals(1, prompts.size)
    }

    @Test fun unavailableOrMismatchedAnnotationNeverDispatches() = runBlocking {
        assertEquals(TimelineResult.Unavailable, editor(save = { null }).submit(s, task(), TimelineChoice.Control))
        val wrong = editor(save = { reply(JsonObject(it + ("id" to JsonPrimitive("other")))) })
        assertEquals(TimelineResult.Failed, wrong.submit(s, task(), TimelineChoice.Control))
        assertEquals(TimelineResult.Failed, wrong.submit(s, task("done"), TimelineChoice.Control))
        assertEquals(2, requests.size)
        assertTrue(prompts.isEmpty())
    }
}
