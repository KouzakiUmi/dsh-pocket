package io.github.kouzakiumi.dsh_pocket.phoneui

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*

/** Human-readable projection of a validated saved plan. Never used as input to the runtime. */
internal fun L10n.describeStep(step: JsonObject): String {
    fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull
    fun value(raw: JsonElement?): String {
        val parameter = (raw as? JsonObject)?.get("parameter").text()
        return if (parameter != null) "〔$parameter〕" else phoneSkillQuoted(raw.text().orEmpty())
    }
    fun target(raw: JsonElement?): String {
        val node = raw as? JsonObject ?: return phoneSkillTargetFocused
        val label = node["text"] ?: node["desc"]
        var shown = if (label != null) value(label) else when (val role = node["role"].text()) {
            "button" -> phoneSkillRoleButton
            "input" -> phoneSkillRoleInput
            "list" -> phoneSkillRoleList
            "tab" -> phoneSkillRoleTab
            "switch" -> phoneSkillRoleSwitch
            "checkbox" -> phoneSkillRoleCheckbox
            "image" -> phoneSkillRoleImage
            "link" -> phoneSkillRoleLink
            else -> role ?: phoneSkillTargetAny
        }
        node["index"].text()?.toLongOrNull()?.let { shown = phoneSkillTargetIndex(shown, it + 1) }
        return node["in"]?.let { phoneSkillTargetWithin(shown, target(it)) } ?: shown
    }
    fun condition(node: JsonObject, nested: Boolean = false): String {
        node["exists"]?.let { return phoneSkillConditionExists(target(it)) }
        node["gone"]?.let { return phoneSkillConditionGone(target(it)) }
        node["app"]?.let { return phoneSkillConditionApp(it.text() ?: value(it)) }
        (node["text_equals"] as? JsonObject)?.let { return phoneSkillConditionTextEquals(target(it["on"]), value(it["text"])) }
        val parts = (node["any"] ?: node["all"]) as? JsonArray ?: return phoneSkillConditionChanged
        val separator = if ("any" in node) phoneSkillConditionOr else phoneSkillConditionAnd
        val text = parts.filterIsInstance<JsonObject>().joinToString(separator) { condition(it, true) }
        return if (nested && parts.size > 1) phoneSkillConditionGroup(text) else text
    }
    val on = step["on"]
    val until = step["until"]
    val action = when (val verb = step["do"].text()) {
        "open" -> phoneSkillStepOpen(step["app"].text() ?: value(step["url"]))
        "tap" -> if (step["long"].text() == "true") phoneSkillStepLongPress(target(on)) else phoneSkillStepTap(target(on))
        "type" -> {
            val text = value(step["text"])
            val input = if (on != null) phoneSkillStepType(target(on), text) else phoneSkillStepTypeFocused(text)
            if (step["submit"].text() == "true") input + phoneSkillStepSubmit else input
        }
        "scroll" -> {
            val direction = when (step["dir"].text()) {
                "up" -> phoneSkillDirUp
                "left" -> phoneSkillDirLeft
                "right" -> phoneSkillDirRight
                else -> phoneSkillDirDown
            }
            if (on != null) phoneSkillStepScrollIn(target(on), direction) else phoneSkillStepScroll(direction)
        }
        "key" -> phoneSkillStepKey(when (val key = step["key"].text()) {
            "back" -> phoneSkillKeyBack
            "home" -> phoneSkillKeyHome
            "enter" -> phoneSkillKeyEnter
            else -> key.orEmpty()
        })
        "wait" -> phoneSkillStepWait(if (until is JsonObject) condition(until) else phoneSkillConditionChanged)
        "collect" -> {
            val collect = if (until == null || until.text()?.isBlank() == true) phoneSkillStepCollect(target(on))
                else phoneSkillStepCollectUntil(target(on), value(until))
            collect + step["max_pages"].text()?.toLongOrNull()?.let { phoneSkillStepPageCap(it) }.orEmpty()
        }
        "read" -> phoneSkillStepRead
        else -> verb.orEmpty()
    }
    val expect = (step["expect"] as? JsonObject)?.let { "\n" + phoneSkillStepExpect(condition(it)) }.orEmpty()
    return action + (if (step["optional"].text() == "true") phoneSkillStepOptional else "") + expect
}
