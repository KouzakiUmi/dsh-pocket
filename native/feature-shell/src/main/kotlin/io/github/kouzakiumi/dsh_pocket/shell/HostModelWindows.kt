package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.PersonalWindow
import io.github.kouzakiumi.dsh_pocket.chat.WindowChoice
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal fun validModelKey(value: String) = value.length in 1..256 && value.none { it.code < 32 || it.code == 127 } &&
    value !in setOf("__proto__", "constructor", "prototype")

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.bool(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
private fun JsonElement?.tokens() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.content
    ?.toIntOrNull()?.takeIf { it > 0 }

private fun JsonObject.windowChoices(): List<WindowChoice> {
    val rows = (get("choices") as? JsonArray)?.takeIf { it.size <= 18 } ?: return emptyList()
    val seen = mutableSetOf<String>()
    return rows.map { item ->
        val row = item as? JsonObject ?: return emptyList()
        val id = row.text("id")?.takeIf { it.length <= 40 && validModelKey(it) && seen.add(it) } ?: return emptyList()
        WindowChoice(id, row["tokens"].tokens() ?: return emptyList())
    }
}

internal fun parseModelWindow(value: JsonElement?, provider: String, model: String): PersonalWindow {
    val row = value as? JsonObject ?: return PersonalWindow()
    if (row.text("provider") != provider || row.text("model") != model) return PersonalWindow()
    return PersonalWindow(
        tokens = row["tokens"].tokens(), image = row.bool("image"), choices = row.windowChoices(),
        current = row.text("current"), revision = row.text("revision")?.takeIf { it.length in 1..700 },
        scope = row.text("scope"),
    )
}

/** Only the personal routes already supported in 2.3.25 use the raw Unified Router API. */
internal enum class RouterModelRoute(private val list: String, val write: String) {
    PACK("model.list", "model.setParams"),
    PLAN("plan.snapshot", "plan.setModelParams"),
    WORKBUDDY("workbuddy.models", "workbuddy.setModelParams"),
    MANAGED("managed.models", "managed.setModelParams"),
    API_KEY("apikey.snapshot", "apikey.setModelParams");

    companion object {
        fun forProvider(provider: String) = when (provider) {
            "raccoon", "raccoon-pro", "qodercn", "trae" -> PACK
            "sensenova-token-plan" -> PLAN
            "workbuddy" -> WORKBUDDY
            "agnes", "unisound", "qianfan", "bailian", "stepfun", "stepfun-api", "qianfan-api", "bailian-api" -> API_KEY
            "codearts", "loomy", "qwenwork", "minimax-code" -> MANAGED
            else -> null
        }
    }

    suspend fun read(
        provider: String, model: String, base: PersonalWindow,
        call: suspend (String, JsonObject) -> JsonObject,
    ): PersonalWindow {
        val data = call(list, buildJsonObject { put("provider", provider); put("snapshot", true) })
        val items = data["models"] as? JsonArray ?: return base
        val row = items.filterIsInstance<JsonObject>().singleOrNull { it.text("id") == model } ?: return base
        if (row.bool("enabled") == false || row.bool("disabled") == true || row.bool("dead") == true ||
            row.bool("stale") == true || (data["snapshot"] as? JsonObject)?.bool("stale") == true) return base
        val pack = if (this == PACK) call("model.params", buildJsonObject { put("provider", provider) }) else null
        val params = if (pack != null) (pack["params"] as? JsonObject)?.get(model) as? JsonObject
            else row["params"] as? JsonObject
        val saved = params?.get("contextWindow").tokens()
        val cap = (if (this == PACK) null else row["defaultContextWindow"].tokens()) ?: row["contextWindow"].tokens()
        // TRAE resolves an explicit Max setting before a legacy numeric override.
        val maxMode = row.bool("maxModeCapable") == true
        val effective = (if (maxMode) cap else saved ?: cap) ?: return base
        if (base.tokens != null && effective != base.tokens) return base
        val info = base.copy(tokens = effective)
        // A shared backend strips 'field' and would replace unrelated reasoning and output parameters.
        if (cap == null || pack != null && pack.bool("contextQuickWrite") != true) return info
        if (maxMode) {
            val regular = row["regularContextWindow"].tokens() ?: return info
            val extended = row["maxModeContextWindow"].tokens() ?: return info
            val mode = params?.get("maxMode")?.takeUnless { it is JsonNull }
            if (provider != "trae" || extended <= regular || cap !in setOf(regular, extended) ||
                mode != null && mode != JsonPrimitive(cap == extended)) return info
            return info.copy(
                choices = listOf(WindowChoice("regular", regular), WindowChoice("max", extended)),
                current = if (cap == extended) "max" else "regular", scope = "max-mode", inherited = mode == null,
                revision = revision(provider, model, "max-mode", regular, extended, cap, mode),
            )
        }
        val exact = row["contextOptions"] as? JsonArray
        val sizes: Collection<Int> = if (exact != null) {
            if (exact.size !in 1..16) return info
            exact.map { it.tokens() ?: return info }.toSortedSet().takeIf { cap in it } ?: return info
        } else {
            if (provider == "minimax-code" || row["contextOptions"] != null) return info
            buildList {
                if (cap > 262144) add(if (provider == "qodercn") 200000 else 256000)
                if (cap > 524288) add(if (provider == "qodercn") 400000 else 500000)
                add(cap)
            }
        }
        val reserve = params?.get("maxTokens").tokens() ?: row["defaultMaxOutputLength"].tokens()
            ?: row["defaultMaxTokens"].tokens() ?: row["maxOutputLength"].tokens()
        val choices = sizes.filter { reserve == null || it > reserve }.map {
            WindowChoice(if (exact == null && it == cap) "default" else it.toString(), it)
        }
        if (choices.size < 2) return info
        return info.copy(
            choices = choices, current = if (exact == null && saved == null) "default" else effective.toString(),
            scope = "model", revision = revision(provider, model, name, cap, saved, reserve, choices.map { it.id }),
        )
    }

    private fun revision(vararg values: Any?) = JsonArray(values.map { JsonPrimitive(it?.toString()) }).toString()

    fun patch(provider: String, model: String, fresh: PersonalWindow, id: String) = buildJsonObject {
        put("provider", provider)
        put("modelId", model)
        if (fresh.scope == "max-mode") {
            put("field", "maxMode")
            putJsonObject("params") { put("maxMode", id == "max") }
        } else {
            putJsonObject("params") { put("contextWindow", if (id == "default") JsonNull else JsonPrimitive(id.toInt())) }
            if (this@RouterModelRoute == PACK) put("contextOnly", true)
        }
    }
}
