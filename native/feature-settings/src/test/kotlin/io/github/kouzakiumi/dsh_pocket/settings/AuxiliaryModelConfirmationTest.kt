package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AuxiliaryModelConfirmationTest {
    private val shared = "auxiliary-model"
    private val task = "auxiliary-model-session-title"

    private inner class Host : DshCarrier {
        override val kind = "fixture"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected link")
        var sharedRevision = 3
        var loseShared = false
        var staleEffort = false
        val writes = mutableListOf<JsonObject>()
        var readbacks = 0

        // RC2 describes one union on the shared row and two policies on the optional task override.
        private fun section(ns: String): JsonObject {
            val policies = if (ns == shared) """
                "4":{"type":"const","meta":{"required":true},"value":"automatic"},
                "6":{"type":"union","meta":{"default":"automatic"},"list":[4,3]}
            """ else """
                "4":{"type":"const","meta":{"required":true},"value":"auxiliary"},
                "5":{"type":"const","meta":{"required":true},"value":"primary"},
                "6":{"type":"union","list":[4,5,3]}
            """
            val schema = """{"uid":8,"refs":{
                "1":{"type":"string","meta":{"min":1,"required":true}},
                "2":{"type":"string","meta":{"min":1,"required":true}},
                "3":{"type":"object","meta":{"default":{}},"dict":{"provider":1,"model":2}},
                $policies,
                "7":{"type":"string","meta":{"min":1}},
                "8":{"type":"object","meta":{"default":{}},"dict":{"model":6,"reasoningEffort":7}}
            }}"""
            val revision = if (ns == shared) sharedRevision else 5 + writes.size
            val base = if (ns == shared) """{"model":"automatic"}""" else "{}"
            val user = buildJsonObject {
                if (ns == shared) put("model", EngineRoute("lab-alpha", "model-a").json())
                else {
                    put("model", "auxiliary")
                    if (writes.isEmpty()) put("reasoningEffort", "quick")
                    else writes.last().getValue("ops").jsonArray.single().jsonObject["value"]?.let {
                        put("reasoningEffort", it)
                    }
                }
            }
            val value = if (ns == task && staleEffort && writes.isNotEmpty()) {
                JsonObject(user + ("reasoningEffort" to JsonPrimitive("quick")))
            } else user
            return Json.parseToJsonElement("""{"ns":"$ns","revision":$revision,"schema":$schema,
                "autoGenerate":false,"applies":"live","secrets":[],"base":$base,"user":$user,"value":$value}""").jsonObject
        }

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            DshRpcResult.Ok(when (endpoint) {
                "settings/describe" -> buildJsonObject {
                    if (writes.isNotEmpty()) readbacks++
                    put("writable", true)
                    putJsonArray("namespaces") {
                        if (!loseShared || writes.isEmpty()) add(section(shared))
                        add(section(task))
                    }
                }
                "settings/mutate" -> {
                    writes += args
                    section(task)
                }
                else -> error("Unexpected endpoint $endpoint")
            })
    }

    private val host = Host()
    private val api = EngineSettingsApi(host, "en", scoped = setOf(shared, task))
    private val full = auxiliaryEdits(true, JsonPrimitive("full"))

    @Test fun unchangedSharedRouteAllowsTheTaskEffortToBeConfirmed(): Unit = runBlocking {
        val after = api.save(api.load(), task, full)
        assertEquals(JsonPrimitive("full"), after.sections.getValue(task)["reasoningEffort"]?.value)
        assertEquals(1, host.writes.size)
    }

    @Test fun changedSharedRevisionInvalidatesAnEffortPickedForAnInheritingTask(): Unit = runBlocking {
        val before = api.load()
        assertEquals(JsonPrimitive("auxiliary"), before.sections.getValue(task)["model"]?.user)
        host.sharedRevision++
        val failure = runCatching { api.save(before, task, full) }.exceptionOrNull()
        assertEquals(EngineIssue.Conflict, (failure as? EngineFailure)?.issue)
        assertTrue(host.writes.isEmpty())
    }

    @Test fun losingTheSharedRowAfterAnAcceptedTaskEditIsUnconfirmed(): Unit = runBlocking {
        host.loseShared = true
        val failure = runCatching { api.save(api.load(), task, full) }.exceptionOrNull()
        assertEquals(EngineIssue.Unconfirmed, (failure as? EngineFailure)?.issue)
        assertTrue(host.readbacks > 0)
        assertEquals(Json.parseToJsonElement("""{"ns":"$task","expectedRevision":5,
            "ops":[{"op":"set","path":["reasoningEffort"],"value":"full"}]}"""), host.writes.single())
    }

    @Test fun clearingTheUserEffortWithoutClearingTheEffectiveValueIsNotReplayed(): Unit = runBlocking {
        host.staleEffort = true
        val failure = runCatching { api.save(api.load(), task, auxiliaryEdits(true, null)) }.exceptionOrNull()
        assertEquals(EngineIssue.Unconfirmed, (failure as? EngineFailure)?.issue)
        assertTrue(host.readbacks > 0)
        assertEquals(Json.parseToJsonElement("""{"ns":"$task","expectedRevision":5,
            "ops":[{"op":"unset","path":["reasoningEffort"]}]}"""), host.writes.single())
    }
}
