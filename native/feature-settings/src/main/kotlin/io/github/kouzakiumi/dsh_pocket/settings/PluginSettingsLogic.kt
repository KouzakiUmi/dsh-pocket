package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

internal fun uploadEntryIds(
    bundles: List<PluginBundle>, configs: Collection<PluginConfigEntrySummary>, plugins: List<PluginEntry> = emptyList(),
): Set<String> = buildSet {
    for (bundle in bundles) {
        val upload = dshUploadModule(bundle.name)
        for (row in bundle.rows) {
            if (upload || dshUploadModule(row.moduleName) || dshUploadModule(row.rowId) || dshUploadModule(row.entryId)) {
                row.entryId?.let { add(it) }
                if (row.rowId.isNotBlank()) add(row.rowId.removePrefix("include:"))
            }
        }
    }
    for (entry in plugins) if (dshUploadModule(entry.moduleName)) add(entry.entryId)
    for (config in configs) if (dshUploadModule(config.packageName) || dshUploadModule(config.entryId)) add(config.entryId)
}

internal enum class BundleGroup { Installed, Official, OnDemand, Hidden }

// Same order as installed_plugins.dart. A selected, broken package must remain repairable.
internal val PluginBundle.group: BundleGroup get() = when {
    dshUploadModule(name) -> BundleGroup.Hidden
    installed -> if (official) BundleGroup.Official else BundleGroup.Installed
    optional -> BundleGroup.Official
    official && availability == "missing" && installTargetSpec != null -> BundleGroup.OnDemand
    error != null && enabled && !official -> BundleGroup.Installed
    else -> BundleGroup.Hidden
}

internal fun List<PluginBundle>.installedPluginCount(): Int = count {
    it.group != BundleGroup.Hidden && (it.installed || (it.error != null && it.enabled && !it.official))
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
    val base: JsonObject? = null,
) {
    /** Sensitive field paths as dot-joined keys so draft edits/logging can never touch them. */
    val secretPaths: Set<List<String>> = secrets.mapTo(HashSet()) { it.path }
    internal val fields by lazy { pluginSchemaFields(this, "en").associateBy { it.field.path } }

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
            if (dshUploadModule(entryId) || dshUploadModule(map.str("package"))) return null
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
                base = map.obj("base")?.let { redactObject(it, emptyList(), secretSet) },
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
    StructuredField,
}

data class PluginConfigField(
    val path: List<String>,
    val label: String,
    val description: String? = null,
    val kind: PluginFieldKind,
    val options: List<String> = emptyList(),
    val isSecret: Boolean = false,
    val disabled: Boolean = false,
) {
    val key: String get() = path.joinToString(".")
}

internal class PluginSchemaField(val field: PluginConfigField, val spec: EngineSpec) {
    val editable get() = !field.disabled && !field.isSecret
    fun accepts(value: JsonElement?) = editable && (value == null ||
        value !is JsonNull && !protectedContent(value) && spec.accepts(value))
}

/** Use the shared bounded schema resolver, never flatten an entire object into a string edit. */
internal fun pluginSchemaFields(detail: PluginConfigEntryDetail, locale: String): List<PluginSchemaField> {
    val out = mutableListOf<PluginSchemaField>()
    fun visit(spec: EngineSpec, path: List<String>, labels: List<String>) {
        val secret = path in detail.secretPaths || spec.kind == EngineKind.Secret
        if (spec.kind == EngineKind.Hidden) return
        if (!secret && spec.kind == EngineKind.Group) {
            for ((key, child) in spec.members) visit(child, path + key, labels + (child.title ?: key))
            return
        }
        if (path.isEmpty()) return
        val options = spec.choices.mapNotNull { it.strOrNull() }
        val type = when (spec.kind) {
            EngineKind.Switch -> PluginFieldKind.BooleanField
            EngineKind.Number -> PluginFieldKind.NumberField
            EngineKind.Text, EngineKind.Secret -> PluginFieldKind.StringField
            EngineKind.Choice -> if (options.size == spec.choices.size) PluginFieldKind.EnumField else PluginFieldKind.StructuredField
            else -> PluginFieldKind.StructuredField
        }
        val disabled = spec.containsProtected || detail.secretPaths.any { it.take(path.size) == path } ||
            protectedContent(detail.value.atEnginePath(path)) || protectedContent(detail.base.atEnginePath(path))
        out.add(PluginSchemaField(PluginConfigField(path, labels.joinToString(" · "), spec.help,
            type, options, secret, disabled), spec))
    }
    visit(EngineSchema(detail.schema, locale).read(), emptyList(), emptyList())
    return out
}

fun extractPluginConfigFields(detail: PluginConfigEntryDetail, locale: String = "en"): List<PluginConfigField> =
    pluginSchemaFields(detail, locale).map { it.field }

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
    fun isCurrent(): Boolean = true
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
    override fun isCurrent() = current()

    override fun capabilities(): PluginHostCapabilities = PluginHostCapabilities(
        canListBundles = carrier.allowsEndpoint(EP_LIST_BUNDLES),
        canListPlugins = carrier.allowsEndpoint(EP_LIST_PLUGINS),
        canToggleBundles = carrier.allowsEndpoint(EP_SET_BUNDLE_ENABLED),
        canTogglePlugins = carrier.allowsEndpoint(EP_SET_PLUGIN_ENABLED),
        canConfigure = carrier is HttpWsCarrier,
    )

    override suspend fun listBundles(): List<PluginBundle> = readBundles(JsonObject(emptyMap()))

    /** RC2 can inspect one package without walking every dependency on the phone. Older
     * hosts can ignore options or explicitly reject the argument. Never retry a refusal. */
    internal suspend fun confirmsBundle(previous: PluginBundle): Boolean {
        require(previous.canOpenInPane())
        val bundles = try {
            readBundles(buildJsonObject {
                put("options", buildJsonObject {
                    put("names", buildJsonArray { add(previous.name) })
                })
            })
        } catch (failure: DshRemoteException) {
            if (failure.code == "gateway/arguments-invalid" || failure.code == "gateway/input-invalid") return false
            throw failure
        }
        return bundles.singleOrNull { it.name == previous.name } == previous
    }

    private suspend fun readBundles(args: JsonObject): List<PluginBundle> {
        val result = call(EP_LIST_BUNDLES, args)
        val rows = result as? JsonArray ?: throw DshProtocolException("Invalid plugin inventory")
        return rows.map(PluginBundle::fromJson).also { bundles ->
            if (bundles.any { it.name.isBlank() } || bundles.distinctBy { it.name }.size != bundles.size) {
                throw DshProtocolException("Invalid plugin inventory")
            }
        }
    }

    override suspend fun listPlugins(): List<PluginEntry> {
        val result = call(EP_LIST_PLUGINS, JsonObject(emptyMap()))
        return (result as? JsonArray)?.map(PluginEntry::fromJson)
            ?: throw DshProtocolException("Invalid plugin list")
    }

    override suspend fun setBundleEnabled(name: String, enabled: Boolean): PluginOperationResult {
        check(!enabled || !dshUploadModule(name))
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
        check(!enabled || !dshUploadModule(entryId))
        val result = call(
            EP_SET_PLUGIN_ENABLED,
            buildJsonObject {
                put("id", entryId)
                put("enabled", enabled)
            },
        )
        return PluginOperationResult.fromJson(result)
    }

    private suspend fun config(id: String? = null, update: JsonObject? = null): JsonElement? {
        check(!dshUploadModule(id))
        currentCoroutineContext().ensureActive()
        check(current() && carrier is HttpWsCarrier)
        val result = carrier.pluginConfig(id, update)
        currentCoroutineContext().ensureActive()
        check(current())
        return result
    }

    override suspend fun listPluginConfig(): List<PluginConfigEntrySummary>? {
        if (!capabilities().canConfigure) return null
        val rows = config() as? JsonArray ?: return null
        return rows.mapNotNull(PluginConfigEntrySummary::fromJson)
    }

    override suspend fun readPluginConfig(entryId: String): PluginConfigEntryDetail =
        PluginConfigEntryDetail.fromJson(config(entryId))
            ?: throw DshProtocolException("Invalid plugin configuration")

    override suspend fun writePluginConfig(
        entryId: String,
        revision: String,
        ops: List<PluginConfigOp>,
    ): PluginConfigEntryDetail {
        val update = buildJsonObject {
            put("revision", revision)
            putJsonArray("ops") { ops.forEach { add(it.toJson()) } }
        }
        return PluginConfigEntryDetail.fromJson(config(entryId, update))
            ?: throw DshProtocolException("Invalid plugin configuration response")
    }

    fun canInstall() = current() && carrier.allowsEndpoint(EP_LIST_BUNDLES) &&
        carrier.allowsEndpoint(EP_INSTALL) && carrier.allowsEndpoint(EP_REMOVE)

    fun canCancel() = carrier.allowsEndpoint("pluginManager/cancelInstall")

    suspend fun call(endpoint: String, args: JsonObject, timeout: Duration? = null): JsonElement? {
        check(current() && carrier.allowsEndpoint(endpoint))
        return when (val res = carrier.call(endpoint, args, timeout)) {
            is DshRpcResult.Ok -> res.value.also { value ->
                check(current())
                // These writes can replace a settings page even with no active plugin stream.
                if (endpoint == EP_INSTALL || endpoint == EP_REMOVE || endpoint == EP_SET_BUNDLE_ENABLED ||
                    endpoint == EP_SET_PLUGIN_ENABLED || endpoint == "pluginManager/waitForInstall") {
                    val receipt = PluginOperationResult.fromJson(value)
                    if (receipt.succeeded || receipt.changed) pluginSurfaceRevision.longValue++
                }
            }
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
    }
}

sealed interface PluginScreenPage {
    data object List : PluginScreenPage
    data class Detail(val bundleName: String) : PluginScreenPage
    data class Config(val entryId: String, val parent: Detail? = null) : PluginScreenPage
}

internal val PluginScreenPage.detailPage: PluginScreenPage.Detail?
    get() = when (this) {
        PluginScreenPage.List -> null
        is PluginScreenPage.Detail -> this
        is PluginScreenPage.Config -> parent
    }

enum class PluginNoticeKind {
    None,
    RestartRequired,
    Saved,
    ConfigUnknownReloaded,
    ConfigUnconfirmed,
    ToggleFailed,
    ConfigFailed,
}

/** Prefer the host's exact entry id. Presets and config editors may omit the loader prefix. */
internal fun pluginConfigIds(vararg ids: String?): Set<String> = buildSet {
    for (id in ids) {
        val bare = id?.removePrefix("include:") ?: continue
        if (bare.isBlank()) continue
        add(id)
        add(bare)
        add("include:$bare")
    }
}

internal fun resolvePluginSummary(
    summaries: Map<String, PluginConfigEntrySummary>, ids: Set<String>, module: String, owner: String?,
    upload: (String) -> Boolean,
): PluginConfigEntrySummary? {
    if (dshUploadModule(module) || dshUploadModule(owner) || ids.any(upload)) return null
    for (id in ids) {
        val summary = summaries[id] ?: continue
        if (summary.entryId != id) continue
        if (dshUploadModule(summary.packageName)) return null
        if (owner != null && !summary.packageName.isNullOrBlank() &&
            summary.packageName != owner && summary.packageName != module) continue
        return summary
    }
    return null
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
    val error: PluginLoadFailure? = null,
    val configReadFailure: PluginLoadFailure? = null,
    val noticeKind: PluginNoticeKind = PluginNoticeKind.None,
    val noticeMessage: String? = null,
    val entriesFailed: Boolean = false,
    val bundlesFailed: Boolean = false,
    val summariesFailed: Boolean = false,
) {
    /** Never expose raw draft values in `toString()`. */
    override fun toString(): String =
        "PluginSettingsState(page=$page, bundles=${bundles.size}, plugins=${plugins.size}, draftKeys=${configDraft.size})"

    private fun matches(fields: List<String>): Boolean {
        if (query.isBlank()) return true
        val text = fields.joinToString(" ").lowercase()
        return query.trim().lowercase().split(Regex("\\s+")).all { it in text }
    }

    // Hosts can assign opaque entry ids. Keep the full reports for diagnostics, but never
    // offer a second route to enable an uploader through the loader or a config form.
    private val uploadIds by lazy { uploadEntryIds(bundles, configSummaries.values, plugins) }
    private val ownedEntryIds by lazy {
        buildSet {
            for (bundle in bundles) for (row in bundle.rows) {
                addAll(pluginConfigIds(row.entryId, row.rowId))
            }
        }
    }
    internal fun uploadEntry(id: String): Boolean {
        val bare = id.removePrefix("include:")
        return dshUploadModule(id) || dshUploadModule(bare) || bare in uploadIds || "include:$bare" in uploadIds
    }

    internal val showStandaloneEntries: Boolean
        get() = capabilities.canListPlugins && !(capabilities.canListBundles && bundles.isNotEmpty())

    internal fun configSummaryFor(row: PluginBundleRow, owner: String? = null): PluginConfigEntrySummary? {
        if (summariesFailed) return null
        return resolvePluginSummary(configSummaries, pluginConfigIds(row.entryId, row.rowId),
            row.moduleName, owner, ::uploadEntry)
    }

    fun filteredBundles(locale: String): List<PluginBundle> = bundles.filter { bundle ->
        bundle.group != BundleGroup.Hidden && matches(buildList {
            add(bundle.name)
            add(bundle.title(locale))
            bundle.description?.let(::add)
            bundle.meta?.title?.all?.let(::addAll)
            bundle.meta?.description?.all?.let(::addAll)
        })
    }.sortedBy { it.group }

    fun filteredPlugins(locale: String): List<PluginEntry> = plugins.filter { entry ->
        !uploadEntry(entry.entryId) &&
            entry.entryId !in ownedEntryIds &&
            entry.entryId.removePrefix("include:") !in ownedEntryIds &&
            matches(buildList {
                add(entry.entryId)
                add(entry.moduleName)
                add(entry.title(locale))
                entry.meta?.title?.all?.let(::addAll)
                entry.meta?.description?.all?.let(::addAll)
            })
    }

    /** Optional/official rows do not fill the installed section. Selected broken third-party rows still do. */
    internal fun showEmptyInstalled(): Boolean =
        capabilities.canListBundles && !bundlesFailed && !loading && error == null && query.isBlank() &&
            !(showStandaloneEntries && plugins.isNotEmpty()) &&
            bundles.none { it.group == BundleGroup.Installed }

    internal val canChangeBundle get() = !loading && error == null && busyKeys.isEmpty() && capabilities.canToggleBundles
    internal val canChangeEntry get() = !loading && error == null && !entriesFailed &&
        busyKeys.isEmpty() && capabilities.canTogglePlugins
}

/** A failed connection can leave a useful snapshot. A rejected or unverified login cannot. */
internal fun Throwable.revokesPluginAccess(): Boolean =
    this is DshClosedException || pluginLoadFailure() != PluginLoadFailure.Other

/** After the bundle check, the loader and config summaries are independent reads.
 * A refusal retires both results. Ordinary loader errors still allow a partial catalogue. */
internal suspend fun <T> readPluginDeclarations(
    gateway: PluginSettingsGateway, current: () -> Boolean, configure: Boolean, read: suspend () -> T,
): Pair<Result<T>, Result<List<PluginConfigEntrySummary>>> = coroutineScope {
    suspend fun <R> optional(block: suspend () -> R): Result<R> = try {
        Result.success(block())
    } catch (failure: Exception) {
        if (failure is CancellationException || failure.revokesPluginAccess()) throw failure
        Result.failure(failure)
    }
    val declarations = async(start = CoroutineStart.UNDISPATCHED) { optional(read) }
    val summaries = optional {
        if (configure) readWhenReady(current, gateway::listPluginConfig).orEmpty() else emptyList()
    }
    declarations.await() to summaries
}

/**
 * Coordinates host capability checks, plugin list/detail/config loads, write-then-readback
 * confirmation, secret-path protection, and cancellation on dispose/host switch.
 */
internal class PluginSettingsController(
    private val gateway: PluginSettingsGateway,
    private val scope: CoroutineScope,
    initialBundle: String? = null,
    initialConfig: String? = null,
) {
    // The first composition precedes the effect that starts the host reads. Do not
    // advertise an empty inventory or briefly draw the list on a direct entry.
    private val _state = MutableStateFlow(gateway.capabilities().let { caps ->
        val bundle = initialBundle?.takeUnless(::dshUploadModule)?.let { PluginScreenPage.Detail(it) }
        val page = if (initialConfig != null && caps.canConfigure && !dshUploadModule(initialConfig) &&
            !dshUploadModule(initialBundle)) PluginScreenPage.Config(initialConfig, bundle)
            else bundle ?: PluginScreenPage.List
        PluginSettingsState(
            capabilities = caps,
            page = page,
            loading = caps.canManagePlugins && page !is PluginScreenPage.Config,
            configLoading = page is PluginScreenPage.Config,
        )
    })
    val state: StateFlow<PluginSettingsState> = _state.asStateFlow()

    @Volatile
    private var cancelled = false
    private var generation = 0
    private var configGeneration = 0
    private var loadJob: Job? = null
    private var configJob: Job? = null
    private var declarationsRevision: Long? = null

    // A config read/write can outlive a catalogue read and vice versa. Fence both before
    // dropping the old values, including a reply already queued on the UI dispatcher.
    private fun clearAccess(caps: PluginHostCapabilities, failure: PluginLoadFailure? = null) {
        generation++
        configGeneration++
        loadJob?.cancel()
        configJob?.cancel()
        declarationsRevision = null
        _state.update { old ->
            val page = if (failure == null) PluginScreenPage.List else old.page
            val config = page is PluginScreenPage.Config
            PluginSettingsState(capabilities = caps, page = page, error = failure,
                configReadFailure = failure.takeIf { config },
                noticeKind = if (config) PluginNoticeKind.ConfigFailed else PluginNoticeKind.None)
        }
    }

    private fun rejected(error: Throwable): Boolean {
        if (!error.revokesPluginAccess()) return false
        clearAccess(gateway.capabilities(), error.pluginLoadFailure())
        return true
    }

    fun load() {
        val caps = gateway.capabilities()
        if (cancelled) return
        if (!gateway.isCurrent() || !caps.canManagePlugins) {
            clearAccess(caps)
            return
        }
        if (caps != state.value.capabilities) clearAccess(caps)
        // The switch is already doing a mandatory readback. A refresh cannot supersede it.
        if (state.value.busyKeys.isNotEmpty()) return
        loadJob?.cancel()
        val gen = ++generation
        val revision = pluginSurfaceRevision.longValue
        _state.update {
            val previous = if (declarationsRevision == revision) it else it.copy(
                bundles = emptyList(), plugins = emptyList(), configSummaries = emptyMap())
            previous.copy(capabilities = caps, loading = true, error = null, entriesFailed = false)
        }
        loadJob = scope.launch {
            fun active() = !cancelled && gen == generation && gateway.isCurrent()
            try {
                // Login can finish before the loader and config editor register. Retry each
                // lookup independently, never the surrounding operation or a write.
                var bundlesFailed = false
                val bundles = try {
                    if (caps.canListBundles) readWhenReady(::active, gateway::listBundles) else emptyList()
                } catch (failure: Exception) {
                    if (!caps.canListPlugins || failure is CancellationException || failure.revokesPluginAccess()) throw failure
                    bundlesFailed = true
                    emptyList()
                }
                if (!active()) return@launch
                // Show the verified packages now. The optional loader and editor can be
                // slow on first login. Never carry their rows to a different installation.
                _state.update {
                    if (!bundlesFailed && it.bundles == bundles) it else it.copy(
                        bundles = bundles, plugins = emptyList(), configSummaries = emptyMap())
                }
                declarationsRevision = revision
                val (entries, summaries) = readPluginDeclarations(gateway, ::active, caps.canConfigure) {
                    if (caps.canListPlugins) readWhenReady(::active, gateway::listPlugins) else emptyList()
                }
                if (!active()) return@launch
                val retained = state.value.takeIf { pluginSurfaceRevision.longValue == revision }
                val plugins = entries.getOrElse {
                    if (bundles.isEmpty() && retained?.plugins.isNullOrEmpty()) throw it
                    retained?.plugins.orEmpty()
                }
                val configs = summaries.getOrNull()?.associateBy { it.entryId } ?: run {
                    val error = checkNotNull(summaries.exceptionOrNull())
                    if (bundles.isEmpty() && plugins.isEmpty()) throw error
                    retained?.configSummaries.orEmpty()
                }
                _state.update {
                    it.copy(
                        bundles = bundles,
                        plugins = plugins,
                        configSummaries = configs,
                        entriesFailed = entries.isFailure || summaries.isFailure,
                        summariesFailed = summaries.isFailure,
                        bundlesFailed = bundlesFailed,
                        loading = false,
                        error = if (bundlesFailed && plugins.isEmpty()) PluginLoadFailure.Other else null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Exception) {
                if (!active() || rejected(error)) return@launch
                val keep = declarationsRevision == pluginSurfaceRevision.longValue
                _state.update {
                    it.copy(
                        bundles = if (keep) it.bundles else emptyList(),
                        plugins = if (keep) it.plugins else emptyList(),
                        configSummaries = if (keep) it.configSummaries else emptyMap(),
                        loading = false,
                        error = error.pluginLoadFailure(),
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
        if (cancelled || dshUploadModule(bundleName)) return
        _state.update {
            it.copy(
                page = PluginScreenPage.Detail(bundleName),
                noticeKind = PluginNoticeKind.None,
                noticeMessage = null,
            )
        }
    }

    fun openConfig(entryId: String) {
        if (cancelled || !gateway.isCurrent() || !_state.value.capabilities.canConfigure ||
            _state.value.configSaving || _state.value.uploadEntry(entryId)) return
        configJob?.cancel()
        // Inventory refreshes do not supersede an explicitly opened entry.
        val gen = ++configGeneration
        _state.update {
            it.copy(
                page = PluginScreenPage.Config(entryId, it.page.detailPage),
                configDetail = null,
                configDraft = emptyMap(),
                configLoading = true,
                configReadFailure = null,
                noticeKind = PluginNoticeKind.None,
                noticeMessage = null,
            )
        }
        configJob = scope.launch {
            fun active() = !cancelled && gen == configGeneration && gateway.isCurrent()
            try {
                val detail = readWhenReady(::active) { gateway.readPluginConfig(entryId) }
                check(detail.entryId == entryId)
                _state.update {
                    it.copy(configDetail = detail, configLoading = false, configDraft = emptyMap())
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Exception) {
                if (!active() || rejected(error)) return@launch
                _state.update {
                    it.copy(
                        configLoading = false,
                        configReadFailure = error.pluginLoadFailure(),
                        noticeKind = PluginNoticeKind.ConfigFailed,
                        noticeMessage = null,
                    )
                }
            }
        }
    }

    fun navigateBack(): Boolean {
        return when (val page = _state.value.page) {
            is PluginScreenPage.Config -> {
                if (_state.value.configSaving) return true
                configGeneration++
                configJob?.cancel()
                _state.update {
                    it.copy(
                        page = page.parent ?: PluginScreenPage.List,
                        configDetail = null,
                        configDraft = emptyMap(),
                        configLoading = false,
                        noticeKind = if (it.configReadFailure != null) PluginNoticeKind.None else it.noticeKind,
                        configReadFailure = null,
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
        val field = detail.fields[path] ?: return
        if (cancelled || _state.value.configSaving || !detail.writable || !field.editable) return
        if (field.spec.kind == EngineKind.Text) {
            if (value !is JsonPrimitive || !value.isString) return
        } else if (!field.accepts(value)) return
        _state.update { it.copy(configDraft = it.configDraft + (path to value)) }
    }

    fun unsetDraftValue(path: List<String>) {
        val detail = _state.value.configDetail ?: return
        if (cancelled || _state.value.configSaving || !detail.writable || detail.fields[path]?.editable != true) return
        _state.update { it.copy(configDraft = it.configDraft + (path to null)) }
    }

    fun discardDraft() {
        if (cancelled || _state.value.configSaving) return
        _state.update { it.copy(configDraft = emptyMap()) }
    }

    /** Toggles a bundle and always re-reads the host list to confirm actual state. */
    fun toggleBundle(name: String, enabled: Boolean) {
        if (cancelled || !gateway.isCurrent() || !state.value.canChangeBundle || enabled && dshUploadModule(name)) return
        val busyKey = "bundle:$name"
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
                if (cancelled || gen != generation || !gateway.isCurrent()) return@launch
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
                if (cancelled || gen != generation || !gateway.isCurrent()) return@launch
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
                if (cancelled || gen != generation || !gateway.isCurrent() || rejected(error)) return@launch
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
        if (cancelled || !gateway.isCurrent() || !state.value.canChangeEntry || enabled && state.value.uploadEntry(entryId)) return
        val busyKey = "plugin:$entryId"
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
                if (cancelled || gen != generation || !gateway.isCurrent()) return@launch
                val refreshedPlugins = if (_state.value.capabilities.canListPlugins) {
                    gateway.listPlugins()
                } else {
                    _state.value.plugins
                }
                if (cancelled || gen != generation || !gateway.isCurrent()) return@launch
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
                if (cancelled || gen != generation || !gateway.isCurrent() || rejected(error)) return@launch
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
        if (cancelled || !gateway.isCurrent() || !current.capabilities.canConfigure ||
            !detail.writable || current.configSaving || current.configDraft.isEmpty() || current.uploadEntry(detail.entryId)) return
        if (current.configDraft.any { (path, value) -> detail.fields[path]?.accepts(value) != true }) {
            _state.update { it.copy(noticeKind = PluginNoticeKind.ConfigFailed, noticeMessage = null) }
            return
        }
        val safeOps = current.configDraft.entries.map { (path, value) ->
            if (value == null) PluginConfigOp.Unset(path) else PluginConfigOp.SetValue(path, value)
        }
        val gen = configGeneration
        _state.update { it.copy(configSaving = true, noticeKind = PluginNoticeKind.None, noticeMessage = null) }
        configJob = scope.launch {
            val receipt = try {
                gateway.writePluginConfig(detail.entryId, detail.revision, safeOps).also {
                    check(it.entryId == detail.entryId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: DshRemoteException) {
                if (cancelled || gen != configGeneration || !gateway.isCurrent() || rejected(error)) return@launch
                _state.update {
                    it.copy(configSaving = false, noticeKind = PluginNoticeKind.ConfigFailed,
                        configDetail = detail.takeUnless { error.code == "plugin-config/conflict" },
                        noticeMessage = error.message.takeIf { text -> text.isNotBlank() })
                }
                return@launch
            } catch (error: Exception) {
                if (cancelled || gen != configGeneration || !gateway.isCurrent() || rejected(error)) return@launch
                // Lost, malformed or unconfirmed writes are followed only by an independent read.
                null
            }
            currentCoroutineContext().ensureActive()
            if (cancelled || gen != configGeneration || !gateway.isCurrent()) return@launch
            val fresh = try {
                gateway.readPluginConfig(detail.entryId).takeIf { it.entryId == detail.entryId }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (cancelled || gen != configGeneration || !gateway.isCurrent() || rejected(error)) return@launch
                null
            }
            currentCoroutineContext().ensureActive()
            if (cancelled || gen != configGeneration || !gateway.isCurrent()) return@launch
            val confirmed = fresh != null && receipt != null && safeOps.all { op ->
                val expected = if (op is PluginConfigOp.SetValue) op.value else receipt.value.atEnginePath(op.path)
                sameEngineValue(fresh.value.atEnginePath(op.path), expected)
            }
            // Only an unchanged, re-read revision can accept the original draft for a manual retry.
            val unchanged = fresh != null && fresh == detail
            _state.update {
                it.copy(
                    configDetail = fresh.takeIf { confirmed || unchanged },
                    configDraft = if (confirmed) emptyMap() else it.configDraft,
                    configSaving = false,
                    noticeKind = when {
                        confirmed -> PluginNoticeKind.Saved
                        fresh != null && unchanged && receipt == null -> PluginNoticeKind.ConfigUnknownReloaded
                        else -> PluginNoticeKind.ConfigUnconfirmed
                    },
                    noticeMessage = null,
                )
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
