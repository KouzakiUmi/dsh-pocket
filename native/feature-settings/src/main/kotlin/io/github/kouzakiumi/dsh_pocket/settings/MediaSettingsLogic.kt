package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal const val MEDIA_CATALOG = "dsh-go/media/catalog"
internal const val MEDIA_SERVICE_LIMIT = 8
internal val mediaReference = Regex("[A-Za-z_][A-Za-z0-9_]{0,127}")
private val mediaId = Regex("[a-z][a-z0-9_]{0,31}")
private val presetId = Regex("[a-z][a-z0-9-]{0,31}")
private val rootOnly = setOf("ark-image", "ark-video", "ali-wan-image", "ali-video", "silicon-image", "silicon-video")
private val endpoint = Regex(
    "/(images/(generations|edits)|chat/completions|responses|contents/generations/tasks|" +
        "video/(submit|status)|video-synthesis|multimodal-generation/generation)(/|$)", RegexOption.IGNORE_CASE,
)

internal fun mediaOrigin(url: String, profile: String): String? {
    if (url.isEmpty() || url.length > 2048 || url.any { it.isWhitespace() || it.isISOControl() }) return null
    val uri = try { URI(url) } catch (_: Exception) { return null }
    if (!uri.scheme.equals("https", true) || uri.host.isNullOrEmpty() || uri.rawUserInfo != null ||
        uri.rawQuery != null || uri.rawFragment != null || uri.port != -1 && uri.port !in 1..65535 ||
        endpoint.containsMatchIn(uri.path) || profile in rootOnly && uri.path.trim('/').isNotEmpty()) return null
    return "https://" + uri.host.lowercase() + if (uri.port in setOf(-1, 443)) "" else ":${uri.port}"
}

private fun JsonElement?.mediaModels() = when (this) {
    is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    is JsonPrimitive -> if (isString) content.split(',') else emptyList()
    else -> emptyList()
}.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

/** Keep document edits separate from credential operations. Only the known media fields enter this form. */
internal fun mediaFields(
    root: EngineSpec, value: JsonObject, base: JsonObject?, user: JsonObject?, secrets: Set<List<String>>,
): List<EngineField> = buildList {
    val spec = root.members["services"] ?: return@buildList
    val rows = (value["services"] ?: JsonArray(emptyList())) as? JsonArray ?: return@buildList
    if (spec.kind != EngineKind.Array || protectedContent(rows) ||
        secrets.any { it.first() == "services" } || spec.inner?.members?.values?.any { it.kind == EngineKind.Secret } == true
    ) return@buildList
    val catalog = spec.mediaCatalog?.takeUnless { protectedContent(it) }
    val editable = !spec.disabled && spec.inner?.disabled != true &&
        spec.inner?.members.orEmpty().none { (key, field) ->
            field.containsProtected && !(key == "keyRef" && field.role == "credential-ref")
        }
    add(EngineField(listOf("services"), EngineSpec(EngineKind.Json, disabled = !editable, mediaCatalog = catalog),
        rows, null, null))
    for (row in rows.filterIsInstance<JsonObject>()) {
        val id = row.engineText("id")?.takeIf(mediaId::matches) ?: continue
        val ref = row.engineText("keyRef")?.takeIf(mediaReference::matches) ?: continue
        val owned = ref.startsWith("DSH_MEDIA_")
        val valid = mediaOrigin(row.engineText("baseUrl").orEmpty(), row.engineText("profile").orEmpty()) != null
        add(EngineField(listOf("services", id, "apiKey"), EngineSpec(EngineKind.Secret, disabled = !editable || !owned || !valid),
            null, null, null, credential = ref))
    }
    val defaults = root.members["defaults"]
    if (defaults?.kind == EngineKind.Group && !protectedContent(value["defaults"]) &&
        secrets.none { it.first() == "defaults" }) {
        add(EngineField(listOf("defaults"), defaults.copy(kind = EngineKind.Json), value["defaults"], null, null))
    }
    for (group in listOf("budget", "limits")) {
        for ((key, field) in root.members[group]?.members.orEmpty()) {
            val path = listOf(group, key)
            if (field.kind == EngineKind.Number && path !in secrets) {
                add(EngineField(path, field, value.atEnginePath(path), base.atEnginePath(path) ?: field.default,
                    user.atEnginePath(path), group = group))
            }
        }
    }
    // The host cap also applies when the host did not publish a corresponding editable node.
    val cap = listOf("limits", "maxImages")
    if (none { it.path == cap } && cap !in secrets) {
        val limit = value.atEnginePath(cap) as? JsonPrimitive
        if (limit != null && !limit.isString && limit.intOrNull != null) {
            add(EngineField(cap, EngineSpec(EngineKind.Number, disabled = true), limit, null, null))
        }
    }
}

// A key can have consumers in more than one namespace. Reject even a change that kept its reference.
internal fun EngineSnapshot.sameMediaTargets(other: EngineSnapshot) =
    sections.keys == other.sections.keys && sections.all { (ns, section) ->
        val next = other.sections.getValue(ns)
        val old = section["services"]
        next.revision == section.revision && if (old == null) next["services"] == null else next["services"]?.matches(old) == true
    }

internal data class MediaService(
    val id: String, val label: String, val provider: String, val profile: String, val baseUrl: String,
    val responseFormat: String, val models: List<String>, val keyRef: String,
    val enabled: Boolean = true, val configured: Boolean = false,
) {
    val title get() = label.ifBlank { provider.ifBlank { id } }
    val origin get() = mediaOrigin(baseUrl, profile)
    val keyPath get() = listOf("services", id, "apiKey")

    fun requestPreview(catalog: JsonObject): String? {
        val target = origin ?: return null
        val spec = (catalog["profiles"] as? JsonObject)?.get(profile)
        if (spec != null) {
            val path = (spec as? JsonObject)?.engineText("path") ?: return null
            if (!path.startsWith('/') || path.startsWith("//") || path.length > 2048 ||
                path.any { it.isWhitespace() || it.isISOControl() || it in "?#\\" }) return null
            return target + path
        }
        return if (profile == "openai-gpt-image" || profile == "openai-compatible")
            baseUrl.trimEnd('/') + "/images/generations" else null
    }

    // Preserve future fields and untouched representations (including older array-valued models).
    fun merge(previous: JsonObject?) = buildJsonObject {
        previous?.forEach { (key, value) -> put(key, value) }
        put("id", id)
        put("enabled", enabled)
        put("keyRef", keyRef)
        put("baseUrl", baseUrl)
        put("provider", provider)
        put("profile", profile)
        if (previous == null || "label" in previous || label.isNotEmpty()) put("label", label)
        if (previous == null || "responseFormat" in previous || responseFormat.isNotEmpty()) put("responseFormat", responseFormat)
        if (previous == null || previous["models"].mediaModels() != models) {
            put("models", if (previous?.get("models") is JsonArray) JsonArray(models.map(::JsonPrimitive))
                else JsonPrimitive(models.joinToString(", ")))
        }
    }
}

internal fun mediaPair(prefix: String) =
    if (prefix.isEmpty()) "serviceId" to "modelId" else "${prefix}ServiceId" to "${prefix}ModelId"

internal class MediaPlugin(val section: EngineSection, credentials: Map<String, EngineCredential>) {
    val ns = section.ns
    val catalog = section["services"]?.spec?.mediaCatalog as? JsonObject ?: JsonObject(emptyMap())
    val defaults = section["defaults"]?.value as? JsonObject ?: JsonObject(emptyMap())
    val maxImages = (section.find(listOf("limits", "maxImages"))?.current as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    private val rows = (section["services"]?.value as? JsonArray).orEmpty()
    val full = rows.size >= MEDIA_SERVICE_LIMIT
    val services = rows.filterIsInstance<JsonObject>().mapNotNull { row ->
        val id = row.engineText("id")?.takeIf(mediaId::matches) ?: return@mapNotNull null
        val ref = row.engineText("keyRef")?.takeIf(mediaReference::matches).orEmpty()
        val profile = row.engineText("profile").orEmpty()
        val url = row.engineText("baseUrl")?.takeIf { mediaOrigin(it, profile) != null }.orEmpty()
        MediaService(id, row.engineText("label").orEmpty(), row.engineText("provider").orEmpty(), profile, url,
            row.engineText("responseFormat").orEmpty(), row["models"].mediaModels(), ref, row.engineBool("enabled") == true,
            credentials[ref]?.configured == true && ("baseUrl" !in row || url.isNotBlank()))
    }

    fun save(service: MediaService): EngineChange {
        if (service.origin == null || !mediaReference.matches(service.keyRef)) invalidEngine()
        val values = rows.toMutableList()
        val index = values.indexOfFirst { (it as? JsonObject)?.engineText("id") == service.id }
        if (index < 0) {
            if (full) invalidEngine()
            values.add(service.merge(null))
        } else {
            if (services.count { it.id == service.id } != 1) invalidEngine()
            values[index] = service.merge(values[index].jsonObject)
        }
        return EngineChange("services", JsonArray(values))
    }

    fun delete(id: String): List<EngineChange> = buildList {
        if (services.count { it.id == id } != 1) invalidEngine()
        add(EngineChange("services", JsonArray(rows.filterNot { (it as? JsonObject)?.engineText("id") == id })))
        val next = defaults.toMutableMap()
        for (prefix in listOf("", "image", "video")) {
            val (service, model) = mediaPair(prefix)
            if (defaults.engineText(service) == id) {
                next[service] = JsonPrimitive("")
                next[model] = JsonPrimitive("")
            }
        }
        if (next != defaults) add(EngineChange("defaults", JsonObject(next)))
    }
}

internal fun EngineSnapshot.mediaPlugins() = sections.values.map { MediaPlugin(it, credentials) }

internal suspend fun loadMediaPlugins(carrier: DshCarrier, current: () -> Boolean): List<MediaPlugin> = try {
    EngineSettingsApi(carrier, "en", mediaOnly = true, current = current).load().mediaPlugins()
} catch (cancel: CancellationException) {
    throw cancel
} catch (e: EngineFailure) {
    throw e
} catch (_: Exception) {
    engineFailure(EngineIssue.Read)
}

// The eight 0.2.x templates are only used if the host predates presets, and only with models it still lists.
private val legacyPresets by lazy {
    fun preset(provider: String, name: String, profile: String, url: String, vararg models: String) = buildJsonObject {
        val kind = if (profile.endsWith("video")) "video" else "image"
        put("id", "$provider-$kind")
        put("label", name)
        put("provider", provider)
        put("profile", profile)
        put("baseUrl", "https://$url")
        put("kind", kind)
        if (profile == "openai-compatible") put("responseFormat", "b64_json")
        put("models", JsonArray(models.map(::JsonPrimitive)))
    }
    listOf(
        preset("ark", "Volcengine Ark", "ark-image", "ark.cn-beijing.volces.com", "doubao-seedream-5-0-pro-260628"),
        preset("ark", "Volcengine Ark", "ark-video", "ark.cn-beijing.volces.com", "doubao-seedance-2-5-260628"),
        preset("aliyun", "Alibaba Model Studio", "ali-wan-image", "dashscope.aliyuncs.com", "wan2.7-image"),
        preset("aliyun", "Alibaba Model Studio", "ali-video", "dashscope.aliyuncs.com", "wan2.7-t2v-2026-06-12", "wan2.7-i2v-2026-04-25"),
        preset("siliconflow", "SiliconFlow", "silicon-image", "api.siliconflow.cn", "Qwen/Qwen-Image", "Qwen/Qwen-Image-Edit-2509"),
        preset("siliconflow", "SiliconFlow", "silicon-video", "api.siliconflow.cn", "Wan-AI/Wan2.2-T2V-A14B", "Wan-AI/Wan2.2-I2V-A14B"),
        preset("openai", "OpenAI", "openai-gpt-image", "api.openai.com/v1", "gpt-image-2", "gpt-image-2.5-sunburst", "gpt-image-2.5-flare"),
        preset("gemini", "Gemini", "openai-compatible", "generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash-image"),
    )
}

internal fun MediaPlugin.catalogModels(): Map<String, JsonObject>? {
    if (catalog["v"] != JsonPrimitive(1) || "contract" in catalog && catalog.engineText("contract") != MEDIA_CATALOG) return null
    if ("capabilities" in catalog && catalog["capabilities"] !is JsonObject ||
        "limits" in catalog && catalog["limits"] !is JsonObject) return null
    fun JsonObject.invalidInt(key: String) = key in this && (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull == null
    if ((catalog["limits"] as? JsonObject)?.invalidInt("maxN") == true) return null
    val available = linkedMapOf<String, JsonObject>()
    for (item in catalog["models"] as? JsonArray ?: return null) {
        val model = item as? JsonObject ?: return null
        val id = model.engineText("id")?.takeIf { it.isNotBlank() } ?: return null
        if (model.engineText("label").isNullOrBlank() || model.engineText("kind") == null ||
            available.put(id, model) != null) return null
        if (model.engineText("kind") !in setOf("image", "video")) continue
        if ("profile" in model && model.engineText("profile") == null ||
            model.invalidInt("maxN") || model.invalidInt("maxRefs")) return null
    }
    return available.filterValues { it.engineText("kind") in setOf("image", "video") }
}

internal fun MediaPlugin.presets(all: List<MediaService>, models: Map<String, JsonObject>, english: Boolean): List<MediaService> {
    if (full || models.isEmpty()) return emptyList()
    val templates = if ("presets" !in catalog) legacyPresets else (catalog["presets"] as? JsonArray).orEmpty()
    val known = mutableSetOf<String>()
    return templates.filterIsInstance<JsonObject>().mapNotNull { spec ->
        fun text(key: String) = spec.engineText(key)?.takeIf { it.length in 1..80 && it.none(Char::isISOControl) }
        val id = text("id")?.takeIf(presetId::matches) ?: return@mapNotNull null
        val profile = text("profile") ?: return@mapNotNull null
        val provider = text("provider") ?: return@mapNotNull null
        val url = spec.engineText("baseUrl") ?: return@mapNotNull null
        val origin = mediaOrigin(url, profile) ?: return@mapNotNull null
        val format = spec.engineText("responseFormat").orEmpty()
        val listed = spec["models"] as? JsonArray ?: return@mapNotNull null
        val ids = listed.mediaModels()
        if (format !in setOf("", "url", "b64_json") || listed.size !in 1..16 || listed.size != ids.size) return@mapNotNull null
        val selected = ids.filter { model ->
            val data = models[model]
            data != null && data.acceptsProfile(profile) && data.engineText("kind") == text("kind")
        }
        if (selected.isEmpty() || !known.add(id)) return@mapNotNull null
        val label = (if (english) text("labelEn") else null) ?: text("label") ?: return@mapNotNull null
        val stem = id.replace('-', '_').take(24).trimEnd('_')
        var service = stem
        var suffix = 2
        while (services.any { it.id == service }) service = "${stem}_${suffix++}"
        val group = (text("keyGroup")?.takeIf(presetId::matches) ?: id.substringBefore('-')).uppercase().replace('-', '_')
        var ref = "DSH_MEDIA_${group}_API_KEY"
        suffix = 2
        while (all.any { it.keyRef == ref }) ref = "DSH_MEDIA_${group}_${suffix++}_API_KEY"
        val donor = services.firstOrNull { it.provider == provider && it.origin == origin && it.keyRef.isNotBlank() }
        MediaService(service, label, provider, profile, url, format, selected, donor?.keyRef ?: ref)
    }
}

internal fun JsonObject.acceptsProfile(profile: String) =
    profile.isEmpty() || engineText("profile").isNullOrEmpty() || engineText("profile") == profile

/** Show the actual target before reusing a reference, including an orphan left by a deleted service. */
internal fun MediaService.confirmOrigins(previous: MediaService?, all: List<MediaService>, unknown: String): List<String> {
    if (previous != null && previous.keyRef == keyRef && previous.origin == origin) return emptyList()
    val consumers = all.filter { it.keyRef == keyRef }.map { it.origin ?: unknown }.ifEmpty { listOf(unknown) }
    return (consumers + listOfNotNull(previous?.origin)).distinct().filter { it != origin }
}
