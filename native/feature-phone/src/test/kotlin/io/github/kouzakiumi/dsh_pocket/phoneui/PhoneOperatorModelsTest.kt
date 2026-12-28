package io.github.kouzakiumi.dsh_pocket.phoneui

import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderProtocol
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class PhoneOperatorModelsTest {
    @Test fun requestCountersKeepOnlyCompletedProviderCountsFromTheSameTraceProcess() {
        val process = "ac079df0-aab0-4a9b-95f7-85628e82d333"
        val invocation = "b512b62d-761c-402c-823f-b708c0527606"
        var clock = 500L
        val requests = PhoneOperatorRequestLog(process) { clock }
        assertNull(requests.request(null, 7, invocation, 1))
        assertNull(requests.request(invocation, 7, invocation, 1))
        assertNull(requests.request(process, 7, "private-goal", 1))
        assertNull(requests.request(process, 7, invocation, 0))
        val first = checkNotNull(requests.request(process, 7, invocation, 1))
        first.begin()
        val row = Json.parseToJsonElement("""{"usage":{"prompt_tokens":12,"completion_tokens":4,
          "prompt_tokens_details":{"cached_tokens":0},"prompt_cache_hit_tokens":9,"extra":"private"},
          "output":"private"}""").jsonObject
        first.capture(ProviderProtocol.Completions, row)
        clock = 550L
        first.finish(success = true)
        first.finish(success = false, cancelled = true)
        assertTrue(requests.peek(invocation, 7).isEmpty())
        assertTrue(requests.peek(process, 6).isEmpty())
        val record = requests.peek(process, 7).single().json(2)
        fun field(name: String) = record.getValue(name).toString().trim('"')
        assertEquals("2", field("index"))
        assertEquals("$invocation/1", field("request_id"))
        assertEquals("operator_request", field("observation"))
        assertEquals("success", field("outcome"))
        assertEquals("50", field("duration_ms"))
        assertEquals("12", field("input_tokens"))
        assertEquals("4", field("output_tokens"))
        assertEquals("0", field("cached_input_tokens"))
        assertEquals("prompt_tokens_details.cached_tokens", field("cached_input_source"))
        assertFalse(record.toString().contains("private"))
        assertEquals(record, requests.peek(process, 7).single().json(2))
    }

    @Test fun abortedAndUnsentRequestsNeverBecomeSuccessAndReadingDoesNotExtendFiftyTaskRetention() {
        val process = "ac079df0-aab0-4a9b-95f7-85628e82d333"
        val log = PhoneOperatorRequestLog(process) { 100L }
        fun request(task: Long) = checkNotNull(log.request(process, task, process, 1))
        request(1).finish(false, true)
        assertTrue(log.peek(process, 1).isEmpty())
        for (task in 1L..50L) with(request(task)) {
            begin()
            finish(success = false, cancelled = task == 1L)
            finish(success = true)
        }
        assertEquals("\"cancelled\"", log.peek(process, 1).single().json(0)["outcome"].toString())
        assertEquals("\"failure\"", log.peek(process, 2).single().json(0)["outcome"].toString())
        assertEquals("null", log.peek(process, 2).single().json(0)["input_tokens"].toString())
        request(51).apply { begin(); finish(true) }
        assertTrue(log.peek(process, 1).isEmpty())
        assertEquals(1, log.peek(process, 2).size)
    }

    @Test fun providerSpecificCacheCountsDoNotInventUsageOrCombineScopes() {
        val usage = Json.parseToJsonElement("""{"input_tokens":"12","output_tokens":-1,
            "cache_read_input_tokens":7,"input_tokens_details":{"cached_tokens":4},
            "prompt_tokens_details":{"cached_tokens":false},"prompt_cache_hit_tokens":2}""").jsonObject
        val anthropic = OperatorUsage.from(ProviderProtocol.Anthropic, usage)
        assertNull(anthropic.input)
        assertNull(anthropic.output)
        assertEquals(7L, anthropic.cached)
        assertEquals("cache_read_input_tokens", anthropic.cacheSource)
        val responses = OperatorUsage.from(ProviderProtocol.Responses, usage)
        assertEquals(4L, responses.cached)
        assertEquals("input_tokens_details.cached_tokens", responses.cacheSource)
        val chat = OperatorUsage.from(ProviderProtocol.Completions, usage)
        assertEquals(2L, chat.cached)
        assertEquals("prompt_cache_hit_tokens", chat.cacheSource)
    }

    @Test fun savedKeyIsValidOnlyForTheConfirmedRoute() {
        // Same fixture as DeviceProviderKeys.save. No live vault, server or device.
        val binding = Json.parseToJsonElement("""{
            "endpoint":"https://example.test/v1/messages","api":"anthropic-messages","keyRef":"CUSTOM_TEAM_API_KEY",
            "digest":"66e7c82b49bb291dd09c8e020448311c4a7bb96aeb5c5db769f66812b13a50b5",
            "headersDigest":"92a46125b8f9711f9337ada2a4fc6e10f6d49c91cab868f93a0ea4fcf15255b6"
        }""").jsonObject
        val profile = """{"baseURL":"https://example.test/v1","api":"anthropic-messages",
            "apiKeyEnv":"CUSTOM_TEAM_API_KEY","headers":{"Z":"last","X-Label":"Beta"}}"""
        fun target(source: String, key: String = "fixture-key") =
            OperatorTarget.custom(Json.parseToJsonElement(source).jsonObject, key, binding)
        assertEquals("https://example.test/v1/messages", target(profile)?.endpoint)
        val gemini = profile.replace("anthropic-messages", "google-generative-ai")
        val geminiBinding = binding.toString().replace("anthropic-messages", "google-generative-ai")
            .replace("/v1/messages", "/v1/models")
        assertNull(OperatorTarget.custom(Json.parseToJsonElement(gemini).jsonObject, "fixture-key",
            Json.parseToJsonElement(geminiBinding).jsonObject))
        assertNull(target(profile.replace("example.test", "elsewhere.test")))
        assertNull(target(profile.replace("Beta", "Changed")))
        assertNull(target(profile.replace("CUSTOM_TEAM_API_KEY", "OTHER_API_KEY")))
        assertNull(target(profile, "unbound-key"))
        assertNull(OperatorTarget.official(JsonObject(emptyMap()), absent = false, stored = "fixture-key"))
    }
}
