package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import java.util.Locale
import kotlinx.serialization.json.*

internal fun JsonObject.intField(name: String): Int? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
internal fun JsonObject.row(address: BotAddress): JsonObject? = rows(if (address.room) "rooms" else "bots")
    .singleOrNull { it.textValue("id") == address.id }
internal fun JsonObject.botWork(id: String) = ((this["work"] as? JsonObject)?.get("bots") as? JsonObject)?.get(id) as? JsonObject
internal fun JsonObject.roomWork(id: String) = ((this["work"] as? JsonObject)?.get("rooms") as? JsonObject)?.rows(id).orEmpty()
internal fun JsonObject.pausedCalls() = rows("paused").mapNotNull { it.textValue("id")?.takeIf(String::isNotBlank) }

internal fun JsonObject.workLabel(s: L10n) = if (flag("switching")) s.botsOrganizingNotes
    else textValue("tool")?.let { botToolLabel(it, s) } ?: s.botsThinking

/** bot_format.dart uses the same tool groups in progress and one-shot approval prompts. */
internal fun botToolLabel(tool: String?, s: L10n, requester: String? = null): String = with(s) {
    when (tool) {
        "bash", "pwsh", "shell", "run_code" -> requester?.let { botsToolApprovalRun(it) } ?: botsToolWorkingRun
        "read", "read_file", "fs_read", "view", "list", "glob", "grep" ->
            requester?.let { botsToolApprovalRead(it) } ?: botsToolWorkingRead
        "write", "edit", "str_replace_editor", "apply_patch" ->
            requester?.let { botsToolApprovalEdit(it) } ?: botsToolWorkingEdit
        "web_search" -> requester?.let { botsToolApprovalSearch(it) } ?: botsToolWorkingSearch
        "web_fetch", "read_browser" -> requester?.let { botsToolApprovalBrowse(it) } ?: botsToolWorkingBrowse
        "message_bot" -> requester?.let { botsToolApprovalMessage(it) } ?: botsToolWorkingMessage
        "group_relay", "post_to_group", "read_group_chat" ->
            requester?.let { botsToolApprovalGroup(it) } ?: botsToolWorkingGroup
        "remember", "forget" -> requester?.let { botsToolApprovalMemory(it) } ?: botsToolWorkingMemory
        "recall", "read_own_chat" -> requester?.let { botsToolApprovalRecall(it) } ?: botsToolWorkingRecall
        "create_bot", "update_bot", "create_group", "update_group" ->
            requester?.let { botsToolApprovalTeam(it) } ?: botsToolWorkingTeam
        "ask_user", "show_view" -> requester?.let { botsToolApprovalAsk(it) } ?: botsToolWorkingAsk
        else -> requester?.let { botsToolApprovalWork(it) } ?: botsToolWorkingWork
    }
}

internal data class BotStatus(val text: String, val busy: Boolean = false, val warning: Boolean = false)

internal fun JsonObject.speaker(address: BotAddress, current: String?): JsonObject? {
    if (!address.room) return null
    val id = current ?: roomWork(address.id).firstOrNull { it.flag("speaking") }?.textValue("botId")
    return botRow(id?.takeIf { it in address.members })
}

internal fun JsonObject.botStatus(address: BotAddress, s: L10n, speaking: String?, running: Boolean): BotStatus {
    val item = row(address) ?: return BotStatus("")
    if (address.room) {
        val work = roomWork(address.id)
        val name = speaker(address, speaking)?.textValue("name")
        return when {
            address.approvals(this).isNotEmpty() -> BotStatus(s.botsMemberNeedsApproval, warning = true)
            name != null -> BotStatus(s.botsNamedSpeaking(name), busy = true)
            work.isNotEmpty() -> BotStatus(s.botsNamedActivity(
                botRow(work.first().textValue("botId"))?.textValue("name") ?: "Bot",
                work.first().workLabel(s)), busy = true)
            running -> BotStatus(s.botsDiscussing, busy = true)
            item.pausedCalls().isNotEmpty() -> BotStatus(s.commonPaused, warning = true)
            else -> BotStatus(s.botsMemberCount(address.members.size.toLong()))
        }
    }
    val job = botWork(address.id)
    return when {
        address.pending(this) != null -> BotStatus(s.commonWaitingAnswer, warning = true)
        item.flag("waiting") -> BotStatus(s.botsWaitingModel, warning = true)
        job != null -> BotStatus(listOfNotNull(job.workLabel(s), rows("rooms").firstOrNull {
            it.textValue("id") == job.textValue("roomId")
        }?.textValue("name")).joinToString(" · "), busy = true)
        else -> BotStatus(item.textValue("role")?.ifBlank { null }
            ?: if (address.id in ids("mainBotIds")) s.botsMainBot else s.botsIdle)
    }
}

internal fun botModel(ref: String?, effort: String? = null): ModelSelection? {
    if (ref == null || ref.indexOf('/') <= 0 || ref.substringAfter('/').isBlank()) return null
    return ModelSelection(ref.substringBefore('/'), ref.substringAfter('/'), effort)
}

internal fun JsonObject.botModel() = botModel(textValue("model") ?: textValue("appliedModel"), textValue("effort"))
internal fun ModelSelection.botRef() = "$provider/$model"

internal fun JsonObject.botModelName(model: ModelSelection?, s: L10n): String {
    if (model == null) return s.botsModelNotSelected
    val label = rows("models").firstOrNull { it.textValue("ref") == model.botRef() }?.textValue("name") ?: model.model
    val effort = when (val value = model.reasoningEffort) {
        null, "" -> return label
        "none", "off" -> s.botsEffortOff
        "minimal" -> s.botsEffortMinimal
        "low" -> s.botsEffortLow
        "medium" -> s.botsEffortMedium
        "high" -> s.botsEffortHigh
        "xhigh" -> s.botsEffortXhigh
        "max" -> s.botsEffortMax
        else -> value
    }
    return "$label · $effort"
}

internal fun JsonObject.totals() = listOf("input", "cacheRead", "cacheWrite", "output")
    .sumOf { (this[it] as? JsonPrimitive)?.longOrNull ?: 0L }

internal fun botCount(n: Long, s: L10n): String {
    val locale = Locale.forLanguageTag(s.locale.tag)
    if (locale.language !in listOf("zh", "ko", "ja")) {
        return android.icu.text.CompactDecimalFormat.getInstance(locale, android.icu.text.CompactDecimalFormat.CompactStyle.SHORT)
            .format(n)
    }
    return when {
        n >= 100000000 -> s.botsCountHundredMillion(String.format(Locale.ROOT, "%.1f", n / 100000000.0))
        n >= 10000 -> s.botsCountTenThousand(String.format(Locale.ROOT, if (n >= 100000) "%.0f" else "%.1f", n / 10000.0))
        else -> n.toString()
    }
}

internal fun relayValue(input: String): JsonPrimitive {
    val text = input.trim()
    if (text.isEmpty()) return JsonNull
    require(text.all { it in '0'..'9' })
    return JsonPrimitive(requireNotNull(text.toIntOrNull()).also { require(it in 1..200) })
}

internal fun JsonObject.folders() = rows("folders").filter { !it.textValue("path").isNullOrBlank() }
    .distinctBy { it.textValue("path") }

/** Captures the fields shown to the user before a sheet opens. Live work/notice changes are
 * unrelated, but switching parts, replacing a member or changing the edited field retires it. */
internal class BotProfile(val address: BotAddress, val state: JsonObject) {
    val item = checkNotNull(state.row(address))
    val main = address.id in state.ids("mainBotIds")
    val name = item.textValue("name")?.ifEmpty { null } ?: address.id

    fun matches(live: JsonObject, vararg fields: String): Boolean {
        val row = live.row(address) ?: return false
        return live.addressFor(address.id, address.room) == address &&
            row["createdAt"] == item["createdAt"] && fields.all { row[it] == item[it] }
    }

    fun update(live: JsonObject, field: String, value: JsonElement): Pair<String, JsonObject> {
        check(matches(live, field))
        if (address.room) require(field in setOf("name", "notice", "mode", "relayLimit", "workDir", "add", "remove", "admin"))
        else require(field in setOf("name", "role", "instructions", "workDir", "color"))
        when (field) {
            "relayLimit" -> require(item.intField("relayLimitDefault") != null && (value == JsonNull ||
                (value is JsonPrimitive && !value.isString && (value.intOrNull ?: 0) in 1..200)))
            "mode" -> require(value == JsonPrimitive("admin") || value == JsonPrimitive("everyone"))
            "add", "remove", "admin" -> {
                check(matches(live, "admin"))
                val ids = if (field == "admin") listOf(value.jsonPrimitive.content) else value.jsonArray.map { it.jsonPrimitive.content }
                require(ids.isNotEmpty() && ids.distinct() == ids)
                for (id in ids) {
                    val bot = checkNotNull(state.addressFor(id, false))
                    check(live.addressFor(id, false) == bot && live.botRow(id)?.get("createdAt") == state.botRow(id)?.get("createdAt"))
                    require((id in address.members) == (field != "add"))
                }
                if (field == "remove") require(address.members.size - ids.size >= 2)
            }
            "name" -> require(value.jsonPrimitive.content.isNotBlank())
        }
        return (if (address.room) "update-room" else "update-bot") to buildJsonObject {
            put("id", address.id)
            put(field, value)
        }
    }

    fun model(live: JsonObject, next: ModelSelection): JsonObject {
        check(!address.room && matches(live, "model", "appliedModel", "effort"))
        return buildJsonObject {
            put("id", address.id)
            put("model", next.botRef())
            put("effort", next.reasoningEffort.orEmpty())
        }
    }
}
