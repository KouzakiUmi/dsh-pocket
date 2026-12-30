package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.serialization.json.*

internal const val SUBAGENT_MODELS = "subagent-model-selection-settings"
internal const val SUBAGENT_PARENT_MODEL = "allowParentModel"
internal const val MESSAGES_SEARCH = "web-search-deepseek"
internal const val API_SEARCH = "web-deepseek-api"
internal const val SHARED_MODEL_KEY = "DEEPSEEK_API_KEY"
internal const val SESSION_LOG_NS = "session-log-deepseek"

// Match the built-in module ids across settings/describe, pluginManager and pluginInventory.
// In particular, session-log-download, session-log-export and third-party quota panels are unrelated.
private val uploadModules = setOf(
    SESSION_LOG_NS, "ui-settings-session-log", "client-ui-settings-session-log",
    "session-telemetry-otel", "host-product-telemetry-otel",
    "product-telemetry-otel", "desktop-product-telemetry", "product-analytics", "client-product-analytics",
    "plugin-package-inventory-deepseek",
)

internal fun dshUploadModule(id: String?): Boolean {
    val name = id?.removePrefix("include:")?.removePrefix("@deepseek-ai/")?.removePrefix("dsh-") ?: return false
    return name in uploadModules
}

internal val enginePages = linkedMapOf(
    "general" to listOf("ui-settings", "ui-chat", "ui-conversation"),
    "web" to listOf("web", MESSAGES_SEARCH, API_SEARCH),
    "subagent" to listOf("subagent", SUBAGENT_MODELS),
    "agent-loop" to listOf("agent-loop", "system-prompt", "action-cards"),
    "shell" to listOf("bash-sandbox", "pwsh-sandbox"),
)

private val privateNamespaces = setOf(
    "permission", "agent-preset-registry", "agent-default-model", "locale", "ui-theme",
    "ui-settings-account", "ui-settings-general", "llm-pi-ai", "llm-deepseek", "llm-deepseek-account",
    "media", "dsh-media", "mcp", "mcp-client",
)

internal fun enginePage(ns: String) = enginePages.entries.firstOrNull { ns in it.value }?.key ?: ns

internal fun JsonElement?.atEnginePath(path: List<String>): JsonElement? {
    var cursor = this
    for (key in path) {
        cursor = when (cursor) {
            is JsonObject -> cursor[key]
            is JsonArray -> cursor.getOrNull(key.toIntOrNull() ?: return null)
            else -> null
        }
    }
    return cursor
}

internal data class EngineCredential(val configured: Boolean, val writable: Boolean, val environment: Boolean)

/** Secrets have a destination and a status, never an editable value or default. */
internal class EngineField(
    val path: List<String>,
    val spec: EngineSpec,
    val current: JsonElement?,
    val inherited: JsonElement?,
    val user: JsonElement?,
    val credential: String? = null,
    val secretSet: Boolean = false,
    val unbound: Boolean = false,
    val group: String? = null,
    val collapsed: Boolean = false,
) {
    val name get() = path.last()
    val value get() = current ?: inherited
    val modified get() = user != null
    val secret get() = spec.kind == EngineKind.Secret
    val editable get() = !spec.disabled && !unbound && (secret || !spec.containsProtected)
    fun matches(other: EngineField): Boolean = spec == other.spec && credential == other.credential &&
        secretSet == other.secretSet && unbound == other.unbound &&
        sameEngineValue(current, other.current) && sameEngineValue(user, other.user) &&
        sameEngineValue(inherited, other.inherited)
}

internal class EngineSection(
    val ns: String,
    val title: String?,
    val revision: Long,
    val fields: List<EngineField>,
    val writable: Boolean,
    val locked: Boolean,
) {
    val canWrite get() = writable && !locked
    operator fun get(name: String) = find(listOf(name))
    fun find(path: List<String>) = fields.firstOrNull { it.path == path }
    fun enabled(name: String) = this[name]?.value == JsonPrimitive(true)
}

internal class EngineSnapshot(
    val owner: Any,
    val sections: Map<String, EngineSection>,
    val writable: Boolean,
    val credentials: Map<String, EngineCredential>,
) {
    val searchApi get() = API_SEARCH in sections &&
        sections["web"]?.get("searchProvider")?.value == JsonPrimitive("deepseek-search-api")
    val selectedSearch get() = if (searchApi) API_SEARCH else MESSAGES_SEARCH
    val shell get() = if ("pwsh-sandbox" in sections && "bash-sandbox" !in sections) "pwsh-sandbox" else "bash-sandbox"

    fun configured(field: EngineField): Boolean =
        field.credential?.let { credentials[it]?.configured } ?: field.secretSet
}

private val credentialName = Regex("[A-Za-z_][A-Za-z0-9_]*")
private val protectedName = Regex("(?i)^(api[_-]?key|password|secret|token|access[_-]?token|authorization|private[_-]?key)$")

internal fun protectedContent(value: JsonElement?, depth: Int = 0): Boolean = when {
    depth > 32 -> true
    value is JsonObject -> value.any { (key, item) ->
        !validEngineKey(key) || protectedName.matches(key) || protectedContent(item, depth + 1)
    }
    value is JsonArray -> value.any { protectedContent(it, depth + 1) }
    else -> false
}

private fun overlay(value: JsonElement?, base: JsonElement?, user: JsonElement?): Boolean = when {
    user is JsonObject && value is JsonObject -> (user.keys + value.keys).any {
        overlay(value[it], (base as? JsonObject)?.get(it), user[it])
    }
    user != null -> value != null && !sameEngineValue(value, user)
    base != null -> !sameEngineValue(value, base)
    else -> false
}

/** Project a redacted namespace once. Never expose raw documents or credential-reference rows to the UI. */
internal fun readEngineSections(
    data: JsonObject, locale: String, mediaOnly: Boolean = false, scoped: Set<String>? = null,
    remoteLogOptOut: Boolean = false,
): Map<String, EngineSection> {
    val records = data["namespaces"] as? JsonArray ?: engineFailure(EngineIssue.Malformed)
    val sections = linkedMapOf<String, EngineSection>()
    val all = mutableSetOf<String>()
    for (record in records) {
        val row = record as? JsonObject ?: engineFailure(EngineIssue.Malformed)
        val ns = row.engineText("ns")?.takeIf(::validEngineKey) ?: engineFailure(EngineIssue.Malformed)
        if (scoped != null && ns !in scoped) continue
        val optOut = remoteLogOptOut && ns == SESSION_LOG_NS && scoped == setOf(SESSION_LOG_NS)
        if (dshUploadModule(ns) && !optOut) continue
        if (!all.add(ns)) engineFailure(EngineIssue.Malformed)
        val mediaName = ns == "media" || ns == "dsh-media"
        if (ns in privateNamespaces && !(mediaOnly && mediaName) || ns.startsWith("llm-")) continue
        val curated = enginePages.values.any { ns in it }
        if (scoped == null && !mediaOnly && !curated && ns !in setOf("cot-translation", "plugin-market") &&
            row["autoGenerate"] == JsonPrimitive(false)) continue
        val schema = row["schema"] as? JsonObject ?: continue
        val policies = when {
            scoped == null -> emptySet()
            ns == "auxiliary-model" -> setOf("automatic")
            ns.startsWith("auxiliary-model-") -> setOf("auxiliary", "primary")
            else -> emptySet()
        }
        val root = EngineSchema(schema, locale, policies).read()
        // A renamed media plugin must not also expose a generic editor for its key targets.
        if (mediaOnly != (mediaName || root.members["services"]?.mediaCatalog != null)) continue
        val value = row["value"] as? JsonObject ?: engineFailure(EngineIssue.Malformed)
        val user = row["user"] as? JsonObject
        val base = row["base"] as? JsonObject
        val revision = (row["revision"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        val slots = mutableMapOf<List<String>, JsonObject>()
        for (item in (row["secrets"] as? JsonArray).orEmpty()) {
            val slot = item as? JsonObject ?: engineFailure(EngineIssue.Malformed)
            val path = (slot["path"] as? JsonArray)?.map {
                (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: engineFailure(EngineIssue.Malformed)
            } ?: engineFailure(EngineIssue.Malformed)
            if (path.isEmpty() || slots.put(path, slot) != null) engineFailure(EngineIssue.Malformed)
        }
        val fields = mutableListOf<EngineField>()
        fun collect(group: EngineSpec, path: List<String>, heading: String?, collapsed: Boolean) {
            val refs = group.members.filterValues { it.role == "credential-ref" }
            for ((name, spec) in group.members) {
                if (spec.kind == EngineKind.Hidden) continue
                if (optOut && (path.isNotEmpty() || name != "enabled" || spec.kind != EngineKind.Switch)) continue
                val item = path + name
                val folded = collapsed || spec.collapsed
                val slot = slots[item]
                if (ns == SUBAGENT_MODELS && path.isEmpty() && name == SUBAGENT_DEFAULT_MODEL) {
                    // The Host accepts a complete route or an unset. Never expose its children as text fields.
                    if (spec.kind != EngineKind.Group || spec.role != null || spec.required ||
                        spec.members.keys != setOf("provider", "model") ||
                        spec.members.values.any { it.kind != EngineKind.Text || it.role != null } ||
                        slots.keys.any { it.first() == name }) continue
                    val current = value[name]
                    val inherited = base?.get(name)
                    val saved = user?.get(name)
                    if (listOfNotNull(current, inherited, saved).any { it.subagentRoute() == null }) continue
                    fields.add(EngineField(item, spec, current, inherited, saved,
                        unbound = base == null || user == null || current != (saved ?: inherited),
                        group = heading, collapsed = folded))
                    continue
                }
                if (spec.kind == EngineKind.Group && slot == null) {
                    collect(spec, item, spec.title ?: item.joinToString(" · "), collapsed || spec.collapsed)
                    continue
                }
                if (spec.kind == EngineKind.Secret) {
                    val bound = slot?.let { "credentialRef" in it || "ref" in it || "binding" in it } == true
                    val binding = slot?.engineText("credentialRef") ?: slot?.engineText("ref")
                        ?: (slot?.get("binding") as? JsonObject)?.engineText("ref")
                    val sibling = refs.entries.singleOrNull()?.let { (key, ref) ->
                        val selected = value.atEnginePath(path + key)
                        val raw = if (selected == null || selected == JsonPrimitive("")) ref.default else selected
                        (raw as? JsonPrimitive)?.takeIf { it.isString }?.content
                    }
                    val target = (if (bound) binding else sibling)?.takeIf(credentialName::matches)
                    fields.add(EngineField(
                        item, spec, null, null, null, credential = target,
                        secretSet = slot?.engineBool("set") == true || slot?.engineBool("configured") == true,
                        unbound = (bound || refs.isNotEmpty()) && target == null || slot?.engineBool("writable") == false,
                        group = heading, collapsed = folded,
                    ))
                    continue
                }
                val current = value.atEnginePath(item)
                val rawUser = user.atEnginePath(item)
                val inherited = base.atEnginePath(item) ?: spec.default
                val unexpectedModel = policies.isNotEmpty() && path.isEmpty() && when (name) {
                    "model" -> spec.kind != EngineKind.Choice || spec.inner?.kind != EngineKind.Group || spec.role != null
                    "reasoningEffort" -> spec.kind != EngineKind.Text || spec.role != null
                    else -> false
                }
                val blocked = unexpectedModel || spec.kind == EngineKind.Unsupported || protectedName.matches(name) ||
                    slots.keys.any { it.take(item.size) == item } || spec.containsProtected &&
                    spec.kind in setOf(EngineKind.Array, EngineKind.Tuple, EngineKind.Dict) ||
                    listOf(current, rawUser, inherited).any { protectedContent(it) }
                fields.add(if (blocked) EngineField(
                    item, EngineSpec(EngineKind.Unsupported, disabled = true), null, null, null, group = heading,
                ) else EngineField(item, spec, current, inherited, rawUser, group = heading, collapsed = folded))
            }
        }
        if (mediaOnly) fields.addAll(mediaFields(root, value, base, user, slots.keys))
        else collect(root, emptyList(), null, false)
        val locked = root.members.any { (key, spec) ->
            spec.kind != EngineKind.Secret && overlay(value[key], base?.get(key), user?.get(key))
        }
        val writable = revision != null && revision >= 0 && !root.disabled &&
            (row["writable"] == null || row.engineBool("writable") == true)
        sections[ns] = EngineSection(ns, root.title, revision ?: -1, fields, writable, locked)
    }
    return sections
}

internal class EngineChange(val path: List<String>, val value: JsonElement?) {
    constructor(key: String, value: JsonElement?) : this(listOf(key), value)
    fun wire() = buildJsonObject {
        put("op", if (value == null) "unset" else "set")
        put("path", JsonArray(path.map(::JsonPrimitive)))
        if (value != null) put("value", value)
    }
}

internal fun searchChanges(web: EngineSection, api: Boolean): List<EngineChange> = listOf(
    "searchProvider" to if (api) "deepseek-search-api" else "deepseek-official",
    "fetchProvider" to if (api) "deepseek-fetch-api" else "http",
).map { (key, target) ->
    EngineChange(key, JsonPrimitive(target).takeUnless { it == web[key]?.inherited })
}

internal data class EngineRoute(val provider: String, val model: String) {
    fun json() = buildJsonObject { put("provider", provider); put("model", model) }
}

internal fun EngineSection.routes(): List<EngineRoute> =
    (this["allowedModels"]?.value as? JsonArray).orEmpty().map { item ->
        item.subagentRoute() ?: invalidEngine()
    }

/** A supported but omitted flag means the Host still uses its legacy exact list.
 * Only a reported boolean opts into the locked default, even when that boolean is false. */
internal fun EngineSection.parentModelSetting(): EngineField? = this[SUBAGENT_PARENT_MODEL]?.takeIf { field ->
    this[SUBAGENT_DEFAULT_MODEL] != null && field.spec.kind == EngineKind.Switch && field.spec.role == null &&
        listOfNotNull(field.current, field.inherited, field.user).all {
            it == JsonPrimitive(true) || it == JsonPrimitive(false)
        }
}

internal val EngineSection.includesDefaultModel get() = parentModelSetting()?.current != null

internal val EngineSection.fixedAuthorization get() =
    if (includesDefaultModel) this[SUBAGENT_DEFAULT_MODEL]?.value?.subagentRoute() else null

/** Selecting or clearing a provider changes only visible, nondefault routes.
 * Preserve unavailable manual grants and any manual selection underneath a fixed default. */
internal fun providerModelChanges(
    section: EngineSection, offered: List<EngineRoute>, select: Boolean,
): List<EngineChange> {
    val fixed = section.fixedAuthorization
    val selectable = offered.filterNot { it == fixed }.toSet()
    val saved = section.routes().toMutableSet()
    if (select) saved.addAll(selectable) else saved.removeAll(selectable)
    if (saved.isEmpty() && section.enabled("enabled") && !section.includesDefaultModel) engineFailure(EngineIssue.KeepModel)
    return listOf(EngineChange("allowedModels", JsonArray(saved.map(EngineRoute::json))))
}

internal fun modelChanges(section: EngineSection, choice: EngineRoute, pending: Boolean): List<EngineChange> {
    if (choice == section.fixedAuthorization) engineFailure(EngineIssue.Locked)
    val adding = choice !in section.routes()
    return buildList {
        if (pending && !section.enabled("enabled") && adding) add(EngineChange("enabled", JsonPrimitive(true)))
        addAll(providerModelChanges(section, listOf(choice), adding))
    }
}
