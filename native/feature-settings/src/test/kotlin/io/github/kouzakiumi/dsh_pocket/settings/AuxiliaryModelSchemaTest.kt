package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AuxiliaryModelSchemaTest {
    private val ns = "auxiliary-model"
    private val schema = """{"type":"object","dict":{"model":{"type":"union","list":[
        {"type":"const","value":"automatic"},
        {"type":"object","dict":{"provider":{"type":"string","meta":{"required":true,"min":1}},
            "model":{"type":"string","meta":{"required":true,"min":1}}}}]}}}"""
    private val exact = EngineRoute("lab", "alpha").json()

    private fun field(raw: String = schema, scoped: Boolean = true, namespace: String = ns): EngineField {
        val doc = Json.parseToJsonElement("""{"namespaces":[{
            "ns":"$namespace","schema":$raw,"revision":2,"value":{"model":$exact},
            "base":{"model":"automatic"},"user":{"model":$exact}
        }]}""").jsonObject
        return readEngineSections(doc, "en", scoped = if (scoped) setOf(namespace) else null)
            .getValue(namespace)["model"]!!
    }

    @Test fun onlyDeclaredPoliciesAndCompleteRoutesCanBeSaved() {
        val f = field()
        assertTrue(f.editable)
        assertEquals(exact, f.value)
        assertEquals(exact, f.user)
        assertEquals(JsonPrimitive("automatic"), f.inherited)
        assertTrue(f.spec.accepts(exact))
        assertTrue(f.spec.accepts(JsonPrimitive("automatic")))
        assertFalse(f.spec.accepts(JsonPrimitive("primary")))
        assertFalse(f.spec.accepts(EngineRoute("", "alpha").json()))
        assertFalse(f.spec.accepts(JsonObject(exact - "provider")))
        assertFalse(f.spec.accepts(JsonObject(exact + ("extra" to JsonPrimitive("x")))))
    }

    @Test fun mixedUnionSupportIsIsolatedAndPreservesFieldRestrictions() {
        assertFalse(field(scoped = false).editable)
        assertFalse(field(namespace = "unrelated").editable)
        for (restriction in listOf(""""hidden":true""", """"disabled":true""", """"role":"secret"""",
            """"role":"credential-ref"""")) {
            assertFalse(field(schema.replace(""""min":1""", """"min":1,$restriction""")).editable)
        }
        assertFalse(field(schema.replace("automatic", "other")).editable)
        assertFalse(field(schema.replace(""""provider":""", """"extra":{"type":"string"},"provider":""")).editable)
    }
}
