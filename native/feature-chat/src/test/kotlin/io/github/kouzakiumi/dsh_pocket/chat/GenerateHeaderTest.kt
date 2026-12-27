package io.github.kouzakiumi.dsh_pocket.chat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GenerateHeaderTest {
    private val grammar = JSONObject(checkNotNull(javaClass.getResourceAsStream("/header_grammar_v1.json"))
        .bufferedReader().use { it.readText() })

    private fun cases(group: String, check: (JSONObject, String) -> Unit) {
        val rows = grammar.getJSONArray(group)
        assertTrue(rows.length() > 0)
        repeat(rows.length()) {
            val row = rows.getJSONObject(it)
            check(row, row.getString("id"))
        }
    }

    @Test fun honorTheFlutterAndPluginGrammar() {
        for (group in listOf("valid", "format")) cases(group) { row, id ->
            val expected = row.getJSONObject(if (group == "valid") "expected" else "value")
            val (header, body) = checkNotNull(GenerateHeader.parse(row.getString("text"))) { id }
            val model = expected.optJSONObject("model")
            assertEquals(id, expected.getString("prompt"), body)
            assertEquals(id, expected.getString("kind") == "video", header.video)
            assertEquals(id, expected.opt("aspect"), header.ratio)
            assertEquals(id, expected.opt(if (header.video) "seconds" else "n"), header.amount)
            assertEquals(id, expected.opt("quality"), header.detail)
            assertEquals(id, model?.opt("label"), header.label)
            assertEquals(id, model?.opt("serviceId"), header.service)
            assertEquals(id, model?.opt("id"), header.model)
        }
        for (group in listOf("invalid", "plain")) cases(group) { row, id ->
            assertNull(id, GenerateHeader.parse(row.getString("text")))
        }
    }

    @Test fun truncateOnlyValidFallbackTitles() = cases("titles") { row, id ->
        val result = GenerateHeader.splitTitle(row.getString("title"))
        if (row.isNull("kind")) assertNull(id, result)
        else assertEquals(id, (row.getString("kind") == "video") to row.getString("rest"), result)
    }
}
