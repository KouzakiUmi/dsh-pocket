package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

// -----------------------------------------------------------------------------
// Localized text (mirroring `LocalizedText` in Dart `plugins_api.dart`)
// -----------------------------------------------------------------------------

data class LocalizedPluginText(val values: Map<String, String>) {
    fun resolve(locale: String = "en"): String {
        if (values.isEmpty()) return ""
        val tagged = values.entries.associate { (k, v) -> normalizeTag(k) to v }
        val wanted = normalizeTag(locale)
        val lang = wanted.substringBefore('-')
        fun ofLang(target: String): String? =
            tagged[target] ?: tagged.entries.firstOrNull { it.key.startsWith("$target-") }?.value
        val plain = tagged[""]
        val plainMatches = plain != null && (HAN_REGEX.containsMatchIn(plain) == (lang == "zh"))
        return tagged[wanted]
            ?: ofLang(lang)
            ?: (if (plainMatches) plain else null)
            ?: ofLang("en")
            ?: plain
            ?: values.values.first()
    }

    val all: Collection<String> get() = values.values

    companion object {
        private val HAN_REGEX = Regex("[\\u3400-\\u9fff]")

        private fun normalizeTag(id: String): String = id.lowercase().replace('_', '-')

        fun fromJson(json: JsonElement?): LocalizedPluginText? = when (json) {
            is JsonPrimitive -> json.takeIf { it.isString }?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?.let { LocalizedPluginText(mapOf("" to it)) }
            is JsonObject -> {
                val out = LinkedHashMap<String, String>()
                for ((k, v) in json) {
                    val str = v.strOrNull()
                    if (str != null && str.isNotBlank()) out[normalizeTag(k)] = str
                }
                if (out.isEmpty()) null else LocalizedPluginText(out)
            }
            else -> null
        }
    }
}

// -----------------------------------------------------------------------------
// Plugin management models (mirroring Dart `plugins_api.dart`)
// -----------------------------------------------------------------------------

data class PluginDisplayMeta(
    val title: LocalizedPluginText? = null,
    val description: LocalizedPluginText? = null,
    val icon: String? = null,
    val error: String? = null,
) {
    companion object {
        fun fromJson(json: JsonElement?): PluginDisplayMeta? {
            val map = json as? JsonObject ?: return null
            return PluginDisplayMeta(
                title = LocalizedPluginText.fromJson(map["title"]),
                description = LocalizedPluginText.fromJson(map["description"]),
                icon = map.str("icon"),
                error = map.str("error"),
            )
        }
    }
}

data class PluginManagerError(
    val code: String,
    val diagnostic: String? = null,
) {
    companion object {
        fun fromJson(json: JsonElement?): PluginManagerError? {
            val map = json as? JsonObject ?: return null
            return PluginManagerError(
                code = map.str("code") ?: "unknown",
                diagnostic = map.str("diagnostic"),
            )
        }
    }
}

data class PluginBundleRow(
    val rowId: String,
    val moduleName: String,
    val meta: PluginDisplayMeta? = null,
    val entryId: String? = null,
) {
    companion object {
        fun fromJson(json: JsonElement?): PluginBundleRow {
            val map = json as? JsonObject ?: JsonObject(emptyMap())
            return PluginBundleRow(
                rowId = map.str("rowId") ?: "",
                moduleName = map.str("moduleName") ?: "",
                meta = PluginDisplayMeta.fromJson(map["meta"]),
                entryId = map.str("entryId"),
            )
        }
    }
}

data class PluginBundle(
    val name: String,
    val official: Boolean = false,
    val availability: String = "profile",
    val version: String? = null,
    val meta: PluginDisplayMeta? = null,
    val description: String? = null,
    val enabled: Boolean = false,
    val installed: Boolean = false,
    val source: String? = null,
    val optional: Boolean = false,
    val removable: Boolean = false,
    val readOnlyReason: String? = null,
    val error: PluginManagerError? = null,
    val rows: List<PluginBundleRow> = emptyList(),
    val installTargetSpec: String? = null,
) {
    fun title(locale: String = "en"): String = meta?.title?.resolve(locale) ?: name
    fun summary(locale: String = "en"): String? = meta?.description?.resolve(locale) ?: description

    companion object {
        fun fromJson(json: JsonElement?): PluginBundle {
            val map = json as? JsonObject ?: JsonObject(emptyMap())
            return PluginBundle(
                name = map.str("name") ?: "",
                official = map.bool("official") == true,
                availability = map.str("availability") ?: "profile",
                version = map.str("version"),
                meta = PluginDisplayMeta.fromJson(map["meta"]),
                description = map.str("description"),
                enabled = map.bool("enabled") == true,
                installed = map.bool("installed") == true,
                source = map.str("source"),
                optional = map.bool("optional") == true,
                removable = map.bool("removable") == true,
                readOnlyReason = map.str("readOnlyReason"),
                error = PluginManagerError.fromJson(map["error"]),
                installTargetSpec = map.obj("installTarget")?.str("spec"),
                rows = map.arr("rows")?.map(PluginBundleRow::fromJson) ?: emptyList(),
            )
        }
    }
}

data class PluginEntry(
    val entryId: String,
    val moduleName: String,
    val meta: PluginDisplayMeta? = null,
    val enabled: Boolean = false,
    val fiberPhase: String? = null,
    val patchId: String? = null,
    val readOnlyReason: String? = null,
) {
    fun title(locale: String = "en"): String = meta?.title?.resolve(locale) ?: moduleName.ifBlank { entryId }

    companion object {
        fun fromJson(json: JsonElement?): PluginEntry {
            val map = json as? JsonObject ?: JsonObject(emptyMap())
            return PluginEntry(
                entryId = map.str("entryId") ?: "",
                moduleName = map.str("moduleName") ?: "",
                meta = PluginDisplayMeta.fromJson(map["meta"]),
                enabled = map.bool("enabled") == true,
                fiberPhase = map.str("fiberPhase"),
                patchId = map.str("patchId"),
                readOnlyReason = map.str("readOnlyReason"),
            )
        }
    }
}

enum class PluginApplication(val wire: String) {
    Applied("applied"),
    RestartRequired("restart-required"),
    Failed("failed"),
    Cancelled("cancelled"),
    Overridden("overridden"),
    Unknown(""),
    ;

    companion object {
        fun parse(raw: String?): PluginApplication =
            entries.firstOrNull { it != Unknown && it.wire == raw } ?: Unknown
    }
}

data class PluginOperationResult(
    val changed: Boolean = false,
    val application: PluginApplication = PluginApplication.Unknown,
    val restartReason: String? = null,
    val target: String = "",
    val enabled: Boolean? = null,
    val error: PluginManagerError? = null,
    val pendingBuilds: List<String> = emptyList(),
) {
    val succeeded: Boolean
        get() = application == PluginApplication.Applied ||
            application == PluginApplication.RestartRequired ||
            application == PluginApplication.Overridden

    val needsRestart: Boolean
        get() = application == PluginApplication.RestartRequired

    companion object {
        fun fromJson(json: JsonElement?): PluginOperationResult {
            val map = json as? JsonObject ?: JsonObject(emptyMap())
            return PluginOperationResult(
                changed = map.bool("changed") == true,
                application = PluginApplication.parse(map.str("application")),
                restartReason = map.str("restartReason"),
                pendingBuilds = map.strList("pendingBuilds"),
                target = map.str("target") ?: "",
                enabled = map.bool("enabled"),
                error = PluginManagerError.fromJson(map["error"]),
            )
        }
    }
}

// -----------------------------------------------------------------------------
// Plugin configuration models (mirroring Dart `plugin_config_api.dart`)
// Secrets are represented ONLY by presence/binding facts; values are never held,
// logged, serialized in ops, or persisted.
// -----------------------------------------------------------------------------

data class PluginConfigEntrySummary(
    val entryId: String,
    val packageName: String? = null,
    val label: LocalizedPluginText? = null,
    val state: String = "active",
    val configurable: Boolean = false,
    val reason: String? = null,
    val writable: Boolean? = null,
) {
    companion object {
        fun fromJson(json: JsonElement?): PluginConfigEntrySummary? {
            val map = json as? JsonObject ?: return null
            val entryId = map.str("entryId")?.takeIf { it.isNotEmpty() } ?: return null
            return PluginConfigEntrySummary(
                entryId = entryId,
                packageName = map.str("package"),
                label = LocalizedPluginText.fromJson(map["label"]),
                state = map.str("state") ?: "active",
                configurable = map.bool("configurable") == true,
                reason = map.str("reason"),
                writable = map.bool("writable"),
            )
        }
    }
}

/** Secret slot metadata only — never carries a secret value. */
data class PluginConfigSecretFact(
    val path: List<String>,
    val configured: Boolean = false,
    val credentialRef: String? = null,
    val writable: Boolean = false,
) {
    companion object {
        fun fromJson(json: JsonElement?): PluginConfigSecretFact? {
            val map = json as? JsonObject ?: return null
            val path = map.strList("path")
            if (path.isEmpty()) return null
            val ref = map.str("credentialRef")
                ?: map.str("ref")
                ?: map.obj("binding")?.str("ref")
            val rawWritable = map.bool("writable")
            return PluginConfigSecretFact(
                path = path,
                configured = map.bool("configured") == true || map.bool("set") == true,
                credentialRef = ref,
                writable = if (rawWritable != null) rawWritable && ref != null else ref != null,
            )
        }
    }
}

/** Redacted configuration detail for one plugin entry. */
data class PluginConfigEntryDetail(
    val entryId: String,
    val revision: String,
    val schema: JsonObject,
    val value: JsonObject = JsonObject(emptyMap()),
    val secrets: List<PluginConfigSecretFact> = emptyList(),
    val writable: Boolean = true,
) {
    /** Sensitive field paths as dot-joined keys so draft edits/logging can never touch them. */
    val secretPaths: Set<List<String>> = secrets.mapTo(HashSet()) { it.path }

    /** Never include config values or secrets in `toString()`. */
    override fun toString(): String =
        "PluginConfigEntryDetail(entryId=$entryId, writable=$writable, secretCount=${secrets.size})"

    companion object {
        fun fromJson(json: JsonElement?): PluginConfigEntryDetail? {
            var map = json as? JsonObject ?: return null
            if (map["entryId"] == null && map.obj("entry") != null) {
                map = map.obj("entry")!!
            }
            if (map.long("v") != 1L) return null
            val entryId = map.str("entryId")?.takeIf { it.isNotEmpty() } ?: return null
            val revision = map.str("revision") ?: return null
            val schema = map.obj("schema") ?: return null
            val secrets = map.arr("secrets")?.mapNotNull(PluginConfigSecretFact::fromJson) ?: emptyList()
            val secretSet = secrets.mapTo(HashSet()) { it.path }
            val rawValue = map.obj("value") ?: JsonObject(emptyMap())
            return PluginConfigEntryDetail(
                entryId = entryId,
                revision = revision,
                schema = schema,
                value = redactObject(rawValue, emptyList(), secretSet),
                secrets = secrets,
                writable = map.bool("writable") == true,
            )
        }

        private fun redactObject(
            obj: JsonObject,
            prefix: List<String>,
            secretPaths: Set<List<String>>,
        ): JsonObject = buildJsonObject {
            for ((key, element) in obj) {
                val path = prefix + key
                if (path in secretPaths) continue
                when (element) {
                    is JsonObject -> put(key, redactObject(element, path, secretPaths))
                    else -> put(key, element)
                }
            }
        }
    }
}

sealed interface PluginConfigOp {
    val path: List<String>
    fun toJson(): JsonObject

    data class SetValue(override val path: List<String>, val value: JsonElement) : PluginConfigOp {
        override fun toJson(): JsonObject = buildJsonObject {
            put("op", "set")
            putJsonArray("path") { path.forEach { add(it) } }
            put("value", value)
        }
        override fun toString(): String = "SetValue(path=${path.joinToString(".")})"
    }

    data class Unset(override val path: List<String>) : PluginConfigOp {
        override fun toJson(): JsonObject = buildJsonObject {
            put("op", "unset")
            putJsonArray("path") { path.forEach { add(it) } }
        }
    }
}

enum class PluginFieldKind {
    BooleanField,
    StringField,
    NumberField,
    EnumField,
}

data class PluginConfigField(
    val path: List<String>,
    val label: String,
    val description: String? = null,
    val kind: PluginFieldKind,
    val options: List<String> = emptyList(),
    val isSecret: Boolean = false,
) {
    val key: String get() = path.joinToString(".")
}

/** Extracts editable top-level scalar fields from a schemastery `{uid, refs}` object. */
fun extractPluginConfigFields(
    detail: PluginConfigEntryDetail,
    locale: String = "en",
): List<PluginConfigField> {
    val refs = detail.schema.obj("refs") ?: return emptyList()
    val rootUid = detail.schema.str("uid") ?: return emptyList()
    val rootNode = refs.obj(rootUid) ?: return emptyList()
    val dict = rootNode.obj("dict") ?: return emptyList()
    val out = ArrayList<PluginConfigField>()
    for ((name, childRefElement) in dict) {
        val path = listOf(name)
        val childUid = (childRefElement as? JsonPrimitive)?.contentOrNull ?: childRefElement.strOrNull()
        val node = if (childUid != null) refs.obj(childUid) else childRefElement as? JsonObject
        val meta = node?.obj("meta")
        val description = LocalizedPluginText.fromJson(meta?.get("description"))?.resolve(locale)
        val isSecret = path in detail.secretPaths || meta?.str("role") == "secret"
        if (isSecret) {
            out.add(
                PluginConfigField(
                    path = path,
                    label = name,
                    description = description,
                    kind = PluginFieldKind.StringField,
                    isSecret = true,
                ),
            )
            continue
        }
        val kind = when (node?.str("type")) {
            "boolean" -> PluginFieldKind.BooleanField
            "number" -> PluginFieldKind.NumberField
            "union" -> {
                val options = extractUnionEnum(node, refs)
                if (options.isNotEmpty()) {
                    out.add(
                        PluginConfigField(
                            path = path,
                            label = name,
                            description = description,
                            kind = PluginFieldKind.EnumField,
                            options = options,
                        ),
                    )
                    continue
                }
                PluginFieldKind.StringField
            }
            else -> PluginFieldKind.StringField
        }
        out.add(
            PluginConfigField(
                path = path,
                label = name,
                description = description,
                kind = kind,
            ),
        )
    }
    return out
}

private fun extractUnionEnum(node: JsonObject, refs: JsonObject): List<String> {
    val list = node.arr("list") ?: return emptyList()
    val values = ArrayList<String>()
    for (entry in list) {
        val uid = (entry as? JsonPrimitive)?.contentOrNull
        val branch = if (uid != null) refs.obj(uid) else entry as? JsonObject
        if (branch?.str("type") != "const") continue
        branch["value"].strOrNull()?.let { values.add(it) }
    }
    return values
}

/** Reads a non-secret scalar value at [path] from [obj]. */
fun readJsonAtPath(obj: JsonObject, path: List<String>): JsonElement? {
    var current: JsonElement = obj
    for (segment in path) {
        current = (current as? JsonObject)?.get(segment) ?: return null
    }
    return current
}

// -----------------------------------------------------------------------------
// Capabilities, gateway, and controller
// -----------------------------------------------------------------------------

data class PluginHostCapabilities(
    val canListBundles: Boolean = false,
    val canListPlugins: Boolean = false,
    val canToggleBundles: Boolean = false,
    val canTogglePlugins: Boolean = false,
    val canConfigure: Boolean = false,
) {
    val canManagePlugins: Boolean get() = canListBundles || canListPlugins
}

internal interface PluginSettingsGateway {
    fun capabilities(): PluginHostCapabilities
    suspend fun listBundles(): List<PluginBundle>
    suspend fun listPlugins(): List<PluginEntry>
    suspend fun setBundleEnabled(name: String, enabled: Boolean): PluginOperationResult
    suspend fun setPluginEnabled(entryId: String, enabled: Boolean): PluginOperationResult
    suspend fun listPluginConfig(): List<PluginConfigEntrySummary>?
    suspend fun readPluginConfig(entryId: String): PluginConfigEntryDetail
    suspend fun writePluginConfig(
        entryId: String,
        revision: String,
        ops: List<PluginConfigOp>,
    ): PluginConfigEntryDetail
}

/**
 * Production gateway backed by [DshCarrier]. Always checks `allowsEndpoint` before
 * issuing any call and never persists or logs configuration values.
 */
internal class CarrierPluginSettingsGateway(
    private val carrier: DshCarrier,
    private val current: () -> Boolean = { true },
) : PluginSettingsGateway {
    override fun capabilities(): PluginHostCapabilities = PluginHostCapabilities(
        canListBundles = carrier.allowsEndpoint(EP_LIST_BUNDLES),
        canListPlugins = carrier.allowsEndpoint(EP_LIST_PLUGINS),
        canToggleBundles = carrier.allowsEndpoint(EP_SET_BUNDLE_ENABLED),
        canTogglePlugins = carrier.allowsEndpoint(EP_SET_PLUGIN_ENABLED),
        canConfigure = carrier.allowsEndpoint(EP_CONFIG_LIST) &&
            carrier.allowsEndpoint(EP_CONFIG_READ) &&
            carrier.allowsEndpoint(EP_CONFIG_WRITE),
    )

    override suspend fun listBundles(): List<PluginBundle> {
        val result = call(EP_LIST_BUNDLES, JsonObject(emptyMap()))
        val rows = result as? JsonArray ?: throw DshProtocolException("Invalid plugin inventory")
        return rows.map(PluginBundle::fromJson).also { bundles ->
            if (bundles.any { it.name.isBlank() } || bundles.distinctBy { it.name }.size != bundles.size) {
                throw DshProtocolException("Invalid plugin inventory")
            }
        }
    }

    override suspend fun listPlugins(): List<PluginEntry> {
        val result = call(EP_LIST_PLUGINS, JsonObject(emptyMap()))
        return (result as? JsonArray)?.map(PluginEntry::fromJson) ?: emptyList()
    }

    override suspend fun setBundleEnabled(name: String, enabled: Boolean): PluginOperationResult {
        val result = call(
            EP_SET_BUNDLE_ENABLED,
            buildJsonObject {
                put("name", name)
                put("enabled", enabled)
            },
        )
        return PluginOperationResult.fromJson(result)
    }

    override suspend fun setPluginEnabled(entryId: String, enabled: Boolean): PluginOperationResult {
        val result = call(
            EP_SET_PLUGIN_ENABLED,
            buildJsonObject {
                put("id", entryId)
                put("enabled", enabled)
            },
        )
        return PluginOperationResult.fromJson(result)
    }

    override suspend fun listPluginConfig(): List<PluginConfigEntrySummary>? {
        if (!capabilities().canConfigure) return null
        val result = try {
            call(EP_CONFIG_LIST, JsonObject(emptyMap()))
        } catch (error: DshRemoteException) {
            if (isUnsupportedCode(error.code)) return null
            throw error
        }
        val list = when (result) {
            is JsonArray -> result
            is JsonObject -> result.arr("entries")
            else -> throw DshProtocolException("$EP_CONFIG_LIST returned no entry list")
        } ?: throw DshProtocolException("$EP_CONFIG_LIST returned no entry list")
        return list.mapNotNull(PluginConfigEntrySummary::fromJson)
    }

    override suspend fun readPluginConfig(entryId: String): PluginConfigEntryDetail {
        val result = call(
            EP_CONFIG_READ,
            buildJsonObject { put("entryId", entryId) },
        )
        return PluginConfigEntryDetail.fromJson(result)
            ?: throw DshProtocolException("$EP_CONFIG_READ returned an invalid entry")
    }

    override suspend fun writePluginConfig(
        entryId: String,
        revision: String,
        ops: List<PluginConfigOp>,
    ): PluginConfigEntryDetail {
        val result = call(
            EP_CONFIG_WRITE,
            buildJsonObject {
                put("entryId", entryId)
                put("revision", revision)
                putJsonArray("ops") { ops.forEach { add(it.toJson()) } }
            },
        )
        return PluginConfigEntryDetail.fromJson(result)
            ?: throw DshProtocolException("$EP_CONFIG_WRITE returned an invalid entry")
    }

    fun canInstall() = current() && carrier.allowsEndpoint(EP_LIST_BUNDLES) &&
        carrier.allowsEndpoint(EP_INSTALL) && carrier.allowsEndpoint(EP_REMOVE)

    fun canCancel() = carrier.allowsEndpoint("pluginManager/cancelInstall")

    suspend fun call(endpoint: String, args: JsonObject, timeout: Duration? = null): JsonElement? {
        check(current() && carrier.allowsEndpoint(endpoint))
        return when (val res = carrier.call(endpoint, args, timeout)) {
            is DshRpcResult.Ok -> res.value.also { check(current()) }
            is DshRpcResult.Error -> throw res.error
        }
    }

    companion object {
        const val EP_INSTALL = "pluginManager/installBundle"
        const val EP_REMOVE = "pluginManager/removeBundle"
        const val EP_LIST_BUNDLES = "pluginManager/listBundles"
        const val EP_LIST_PLUGINS = "pluginManager/listPlugins"
        const val EP_SET_BUNDLE_ENABLED = "pluginManager/setBundleEnabled"
        const val EP_SET_PLUGIN_ENABLED = "pluginManager/setPluginEnabled"
        const val EP_CONFIG_LIST = "pluginConfig/list"
        const val EP_CONFIG_READ = "pluginConfig/read"
        const val EP_CONFIG_WRITE = "pluginConfig/write"

        private fun isUnsupportedCode(code: String): Boolean =
            code == "METHOD_NOT_ALLOWED" ||
                code == "gateway/invocation-unavailable" ||
                code == "plugin-config/http-404"
    }
}

sealed interface PluginScreenPage {
    data object List : PluginScreenPage
    data class Detail(val bundleName: String) : PluginScreenPage
    data class Config(val entryId: String) : PluginScreenPage
}

enum class PluginNoticeKind {
    None,
    RestartRequired,
    Saved,
    ConfigUnknownReloaded,
    ToggleFailed,
    ConfigFailed,
}

data class PluginSettingsState(
    val capabilities: PluginHostCapabilities = PluginHostCapabilities(),
    val page: PluginScreenPage = PluginScreenPage.List,
    val query: String = "",
    val bundles: List<PluginBundle> = emptyList(),
    val plugins: List<PluginEntry> = emptyList(),
    val configSummaries: Map<String, PluginConfigEntrySummary> = emptyMap(),
    val configDetail: PluginConfigEntryDetail? = null,
    val configDraft: Map<List<String>, JsonElement?> = emptyMap(),
    val configLoading: Boolean = false,
    val configSaving: Boolean = false,
    val loading: Boolean = false,
    val busyKeys: Set<String> = emptySet(),
    val error: String? = null,
    val noticeKind: PluginNoticeKind = PluginNoticeKind.None,
    val noticeMessage: String? = null,
) {
    /** Never expose raw draft values in `toString()`. */
    override fun toString(): String =
        "PluginSettingsState(page=$page, bundles=${bundles.size}, plugins=${plugins.size}, draftKeys=${configDraft.size})"

    fun filteredBundles(locale: String): List<PluginBundle> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return bundles
        return bundles.filter { bundle ->
            bundle.name.lowercase().contains(q) ||
                bundle.title(locale).lowercase().contains(q) ||
                bundle.summary(locale)?.lowercase()?.contains(q) == true
        }
    }

    fun filteredPlugins(locale: String): List<PluginEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return plugins
        return plugins.filter { entry ->
            entry.entryId.lowercase().contains(q) ||
                entry.moduleName.lowercase().contains(q) ||
                entry.title(locale).lowercase().contains(q)
        }
    }
}

/**
 * Coordinates host capability checks, plugin list/detail/config loads, write-then-readback
 * confirmation, secret-path protection, and cancellation on dispose/host switch.
 */
internal class PluginSettingsController(
    private val gateway: PluginSettingsGateway,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PluginSettingsState(capabilities = gateway.capabilities()))
    val state: StateFlow<PluginSettingsState> = _state.asStateFlow()

    @Volatile
    private var cancelled = false
    private var generation = 0
    private var loadJob: Job? = null
    private var configJob: Job? = null

    fun load() {
        val caps = gateway.capabilities()
        if (cancelled) return
        if (!caps.canManagePlugins) {
            _state.update {
                it.copy(capabilities = caps, loading = false, error = null)
            }
            return
        }
        loadJob?.cancel()
        val gen = ++generation
        _state.update {
            it.copy(capabilities = caps, loading = true, error = null)
        }
        loadJob = scope.launch {
            try {
                val bundles = if (caps.canListBundles) gateway.listBundles() else emptyList()
                if (cancelled || gen != generation) return@launch
                val plugins = if (caps.canListPlugins) gateway.listPlugins() else emptyList()
                if (cancelled || gen != generation) return@launch
                val configs = if (caps.canConfigure) {
                    try {
                        gateway.listPluginConfig()?.associateBy { it.entryId } ?: emptyMap()
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        emptyMap()
                    }
                } else {
                    emptyMap()
                }
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        bundles = bundles,
                        plugins = plugins,
                        configSummaries = configs,
                        loading = false,
                        error = null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        error = error.message?.takeIf { m -> m.isNotBlank() } ?: "",
                    )
                }
            }
        }
    }

    fun updateQuery(query: String) {
        if (cancelled) return
        _state.update { it.copy(query = query) }
    }

    fun openDetail(bundleName: String) {
        if (cancelled) return
        _state.update {
            it.copy(
                page = PluginScreenPage.Detail(bundleName),
                noticeKind = PluginNoticeKind.None,
                noticeMessage = null,
            )
        }
    }

    fun openConfig(entryId: String) {
        if (cancelled || !_state.value.capabilities.canConfigure) return
        configJob?.cancel()
        val gen = generation
        _state.update {
            it.copy(
                page = PluginScreenPage.Config(entryId),
                configDetail = null,
                configDraft = emptyMap(),
                configLoading = true,
                noticeKind = PluginNoticeKind.None,
                noticeMessage = null,
            )
        }
        configJob = scope.launch {
            try {
                val detail = gateway.readPluginConfig(entryId)
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(configDetail = detail, configLoading = false, configDraft = emptyMap())
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        configLoading = false,
                        noticeKind = PluginNoticeKind.ConfigFailed,
                        noticeMessage = error.message?.takeIf { m -> m.isNotBlank() },
                    )
                }
            }
        }
    }

    fun navigateBack(): Boolean {
        return when (_state.value.page) {
            is PluginScreenPage.Config -> {
                configJob?.cancel()
                _state.update {
                    it.copy(
                        page = PluginScreenPage.List,
                        configDetail = null,
                        configDraft = emptyMap(),
                        configLoading = false,
                        configSaving = false,
                    )
                }
                true
            }
            is PluginScreenPage.Detail -> {
                _state.update { it.copy(page = PluginScreenPage.List) }
                true
            }
            PluginScreenPage.List -> false
        }
    }

    /** Updates a non-secret draft field. Secret paths and read-only entries are strictly rejected. */
    fun setDraftValue(path: List<String>, value: JsonElement) {
        val detail = _state.value.configDetail ?: return
        if (cancelled || !detail.writable || path in detail.secretPaths) return
        _state.update { it.copy(configDraft = it.configDraft + (path to value)) }
    }

    fun unsetDraftValue(path: List<String>) {
        val detail = _state.value.configDetail ?: return
        if (cancelled || !detail.writable || path in detail.secretPaths) return
        _state.update { it.copy(configDraft = it.configDraft + (path to null)) }
    }

    fun discardDraft() {
        if (cancelled) return
        _state.update { it.copy(configDraft = emptyMap()) }
    }

    /** Toggles a bundle and always re-reads the host list to confirm actual state. */
    fun toggleBundle(name: String, enabled: Boolean) {
        if (cancelled || !_state.value.capabilities.canToggleBundles) return
        val busyKey = "bundle:$name"
        if (busyKey in _state.value.busyKeys) return
        val gen = generation
        _state.update {
            it.copy(
                busyKeys = it.busyKeys + busyKey,
                noticeKind = PluginNoticeKind.None,
                noticeMessage = null,
            )
        }
        scope.launch {
            try {
                val result = gateway.setBundleEnabled(name, enabled)
                if (cancelled || gen != generation) return@launch
                val refreshedBundles = if (_state.value.capabilities.canListBundles) {
                    gateway.listBundles()
                } else {
                    _state.value.bundles
                }
                val refreshedPlugins = if (_state.value.capabilities.canListPlugins) {
                    gateway.listPlugins()
                } else {
                    _state.value.plugins
                }
                if (cancelled || gen != generation) return@launch
                val notice = when {
                    !result.succeeded -> PluginNoticeKind.ToggleFailed
                    result.needsRestart -> PluginNoticeKind.RestartRequired
                    else -> PluginNoticeKind.None
                }
                _state.update {
                    it.copy(
                        bundles = refreshedBundles,
                        plugins = refreshedPlugins,
                        busyKeys = it.busyKeys - busyKey,
                        noticeKind = notice,
                        noticeMessage = result.error?.diagnostic,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        busyKeys = it.busyKeys - busyKey,
                        noticeKind = PluginNoticeKind.ToggleFailed,
                        noticeMessage = error.message?.takeIf { m -> m.isNotBlank() },
                    )
                }
            }
        }
    }

    /** Toggles one loader entry and always re-reads plugins to confirm actual state. */
    fun togglePlugin(entryId: String, enabled: Boolean) {
        if (cancelled || !_state.value.capabilities.canTogglePlugins) return
        val busyKey = "plugin:$entryId"
        if (busyKey in _state.value.busyKeys) return
        val gen = generation
        _state.update {
            it.copy(
                busyKeys = it.busyKeys + busyKey,
                noticeKind = PluginNoticeKind.None,
                noticeMessage = null,
            )
        }
        scope.launch {
            try {
                val result = gateway.setPluginEnabled(entryId, enabled)
                if (cancelled || gen != generation) return@launch
                val refreshedPlugins = if (_state.value.capabilities.canListPlugins) {
                    gateway.listPlugins()
                } else {
                    _state.value.plugins
                }
                if (cancelled || gen != generation) return@launch
                val notice = when {
                    !result.succeeded -> PluginNoticeKind.ToggleFailed
                    result.needsRestart -> PluginNoticeKind.RestartRequired
                    else -> PluginNoticeKind.None
                }
                _state.update {
                    it.copy(
                        plugins = refreshedPlugins,
                        busyKeys = it.busyKeys - busyKey,
                        noticeKind = notice,
                        noticeMessage = result.error?.diagnostic,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        busyKeys = it.busyKeys - busyKey,
                        noticeKind = PluginNoticeKind.ToggleFailed,
                        noticeMessage = error.message?.takeIf { m -> m.isNotBlank() },
                    )
                }
            }
        }
    }

    /** Writes non-secret config ops and ALWAYS re-reads the entry to confirm state. */
    fun saveConfig() {
        val current = _state.value
        val detail = current.configDetail ?: return
        if (cancelled || !detail.writable || current.configSaving || current.configDraft.isEmpty()) return
        val safeOps = current.configDraft.entries
            .filter { (path, _) -> path !in detail.secretPaths }
            .map { (path, value) ->
                if (value == null || value is JsonNull) PluginConfigOp.Unset(path)
                else PluginConfigOp.SetValue(path, value)
            }
        if (safeOps.isEmpty()) return
        val gen = generation
        _state.update {
            it.copy(configSaving = true, noticeKind = PluginNoticeKind.None, noticeMessage = null)
        }
        configJob = scope.launch {
            try {
                gateway.writePluginConfig(
                    entryId = detail.entryId,
                    revision = detail.revision,
                    ops = safeOps,
                )
                if (cancelled || gen != generation) return@launch
                // Mandatory readback confirmation after write.
                val readback = gateway.readPluginConfig(detail.entryId)
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        configDetail = readback,
                        configDraft = emptyMap(),
                        configSaving = false,
                        noticeKind = PluginNoticeKind.Saved,
                        noticeMessage = null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: DshTransportException) {
                // Outcome is unknown after a transport failure: reload before writing again.
                val reloaded = runCatching { gateway.readPluginConfig(detail.entryId) }.getOrNull()
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        configDetail = reloaded ?: it.configDetail,
                        configSaving = false,
                        noticeKind = PluginNoticeKind.ConfigUnknownReloaded,
                        noticeMessage = null,
                    )
                }
            } catch (error: Throwable) {
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        configSaving = false,
                        noticeKind = PluginNoticeKind.ConfigFailed,
                        noticeMessage = error.message?.takeIf { m -> m.isNotBlank() },
                    )
                }
            }
        }
    }

    fun dismissNotice() {
        if (cancelled) return
        _state.update { it.copy(noticeKind = PluginNoticeKind.None, noticeMessage = null) }
    }

    fun cancel() {
        if (cancelled) return
        cancelled = true
        generation += 1
        loadJob?.cancel()
        configJob?.cancel()
        loadJob = null
        configJob = null
    }
}

// -----------------------------------------------------------------------------
// Narrow JSON helpers
// -----------------------------------------------------------------------------

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
private fun JsonObject.str(key: String): String? = this[key].strOrNull()
private fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
private fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.toLong()
private fun JsonObject.strList(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { it.strOrNull() } ?: emptyList()

private fun JsonElement?.strOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
