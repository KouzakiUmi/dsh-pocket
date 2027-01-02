package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.json.*

private val shippedPresets = setOf("standard", "chat", "ptc", "minimal", "cordis")

internal data class PresetEntry(
    val id: String,
    val name: String? = null,
    val description: String? = null,
    val broken: String? = null,
    val order: Int? = null,
    val isDefault: Boolean = false,
) {
    val builtIn get() = id in shippedPresets

    fun title(s: L10n) = when (id) {
        "standard" -> s.featuresPresetStandard
        "chat" -> s.featuresPresetChat
        "ptc" -> s.featuresPresetPtc
        "minimal" -> s.featuresPresetMinimal
        "cordis" -> s.featuresPresetCreator
        else -> name?.trim()?.ifBlank { id } ?: id
    }

    fun summary(s: L10n) = when (id) {
        "standard" -> s.featuresPresetStandardDescription
        "chat" -> s.featuresPresetChatDescription
        "ptc" -> s.featuresPresetPtcDescription
        "minimal" -> s.featuresPresetMinimalDescription
        "cordis" -> s.featuresPresetCreatorDescription
        else -> description
    }
}

internal class PresetCatalog(
    val owner: PresetSettingsApi,
    val entries: List<PresetEntry>,
    val registry: PresetNamespace?,
    val creator: Boolean,
    val canRead: Boolean,
    val canRemove: Boolean,
) {
    val ids = entries.mapTo(mutableSetOf()) { it.id }
    val default = entries.singleOrNull { it.isDefault }?.id
    val initialBase = entries.firstOrNull { it.id == "standard" && it.broken == null }
        ?: entries.firstOrNull { it.broken == null }

    fun isProtected(entry: PresetEntry) = entry.builtIn || entry.isDefault || entry.id == registry?.selected
    fun canSetDefault(entry: PresetEntry) = !entry.isDefault && entry.broken == null && registry?.revision != null

    fun nextOrder(): Int {
        val highest = entries.mapNotNull { it.order }.maxOrNull() ?: return 10
        requirePreset(highest < Int.MAX_VALUE)
        return highest + 1
    }
}

internal class PresetDocument(val entry: PresetEntry, val content: String) {
    fun composition(): PresetComposition = try {
        PresetComposition.parse(content)
    } catch (_: Exception) {
        presetFail(PresetIssue.Malformed)
    }
}

internal enum class PresetEditMode { New, Duplicate, Edit }

/** Never serialize this draft or the exact Creator prompt into an Activity state bundle. */
internal data class PresetDraft(
    val mode: PresetEditMode,
    val source: PresetEntry,
    val composition: PresetComposition,
    val owner: PluginBundle?,
    val name: String,
    val id: String,
    val description: String,
    val idTouched: Boolean = false,
    val prompt: String = composition.prompt,
    val complete: Boolean = composition.complete,
    val enabled: Set<String> = composition.enabled,
) {
    fun renamed(value: String, taken: Set<String>): PresetDraft {
        val next = if (idTouched || mode == PresetEditMode.Edit) id
            else presetIdFromName(value)?.let { freePresetId(it, taken) }.orEmpty()
        return copy(name = value, id = next)
    }

    fun withBase(base: PresetDocument): PresetDraft {
        require(mode == PresetEditMode.New)
        val config = base.composition()
        return copy(source = base.entry, composition = config,
            enabled = config.enabled, prompt = config.prompt, complete = config.complete)
    }

    fun errors(catalog: PresetCatalog, s: L10n): Map<String, String> = buildMap {
        val displayName = name.trim()
        if (displayName.isEmpty()) put("name", s.featuresNameRequired)
        else if (displayName.any { it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
            put("name", s.engineFieldInvalidFormat)
        } else if (displayName.codePointCount(0, displayName.length) > 40 &&
            (mode != PresetEditMode.Edit || displayName != source.title(s))) {
            put("name", s.engineFieldMaxCharacters(40L))
        }
        val taken = if (mode == PresetEditMode.Edit) catalog.ids - source.id else catalog.ids
        presetIdError(s, id.trim(), taken)?.let { put("id", it) }
        if (description.codePointCount(0, description.length) > 120 &&
            (mode == PresetEditMode.New || description != source.summary(s))) {
            put("description", s.engineFieldMaxCharacters(120L))
        }
        if (prompt.encodeToByteArray().size > PRESET_YAML_LIMIT) put("prompt", s.engineFieldInvalidFormat)
    }

    fun review(catalog: PresetCatalog, s: L10n): PresetProposal {
        requirePreset(catalog.creator && source in catalog.entries && errors(catalog, s).isEmpty())
        val edit = mode == PresetEditMode.Edit
        if (edit) {
            requirePreset(!source.builtIn && source.id == id && owner != null && owns(owner, id))
        } else requirePreset(owner == null && id.trim() !in catalog.ids)
        val request = try {
            val rendered = composition.render(enabled, if (prompt == composition.prompt) prompt else prompt.trim(), complete)
            PresetBundle(id.trim(), name.trim(), description.trim(), rendered,
                if (edit) source.order else catalog.nextOrder(), owner?.name).request(s)
        } catch (_: Exception) {
            presetFail(PresetIssue.Malformed)
        }
        return PresetProposal(catalog, this, request)
    }

    companion object {
        fun open(
            s: L10n, catalog: PresetCatalog, document: PresetDocument, mode: PresetEditMode,
            owner: PluginBundle? = null,
        ): PresetDraft {
            val source = document.entry
            requirePreset(catalog.creator && source in catalog.entries)
            val title = source.title(s)
            val name = when (mode) {
                PresetEditMode.New -> ""
                PresetEditMode.Duplicate -> s.featuresPresetCopyName(title)
                PresetEditMode.Edit -> title
            }
            val id = when (mode) {
                PresetEditMode.New -> ""
                PresetEditMode.Edit -> source.id
                PresetEditMode.Duplicate -> freePresetId(
                    (presetIdFromName(source.id) ?: "preset").take(35).trimEnd('-') + "-copy", catalog.ids)
            }
            return PresetDraft(mode, source, document.composition(), owner, name, id,
                if (mode == PresetEditMode.New) "" else source.summary(s).orEmpty())
        }
    }
}

internal class PresetProposal(val catalog: PresetCatalog, val draft: PresetDraft, val request: String) {
    private val used = AtomicBoolean()
    fun consume() {
        if (!used.compareAndSet(false, true)) presetFail(PresetIssue.Conflict)
    }
}

internal class PresetPartial(val sessionId: String, val problem: PresetIssue) : Exception(problem.name)

internal fun owns(bundle: PluginBundle, id: String) =
    id !in shippedPresets && validPresetPackage(bundle.name) && bundle.removable &&
        !bundle.official && !bundle.optional && bundle.availability == "profile" &&
        bundle.rows.any { it.moduleName == PRESET_MODULE && it.rowId == "preset-$id" }

internal class PresetSettingsApi(val host: PresetHost, private val cwd: String?) {
    private fun allowsCreator() = host.allows("agentPresets/read", "session/create", "agentPresets/select", "session/prompt")

    suspend fun read(retryStartup: Boolean = true): PresetCatalog {
        val rows = (if (retryStartup) host.read("agentPresets/list") else host.request("agentPresets/list"))
            .presetObject()["presets"] as? JsonArray
            ?: presetFail(PresetIssue.Malformed)
        requirePreset(rows.size <= 1024)
        val ids = mutableSetOf<String>()
        // The Host already resolved the order (including fractional and absent ranks).
        val entries = rows.map { item ->
            val raw = item.presetObject()
            val id = raw["id"].presetString() ?: presetFail(PresetIssue.Malformed)
            requirePreset(id.isNotBlank() && id.length <= 256 && id.none { it.isISOControl() } && ids.add(id))
            requirePreset("isDefault" !in raw || raw["isDefault"].presetFlag() != null)
            requirePreset(raw["broken"] == null || raw["broken"] == JsonNull || raw["broken"].presetString() != null)
            PresetEntry(id, raw["name"].presetString()?.take(512), raw["description"].presetString()?.take(4096),
                raw["broken"].presetString()?.take(4096),
                raw["order"].presetNumber()?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt(),
                raw["isDefault"].presetFlag() == true)
        }
        requirePreset(entries.count { it.isDefault } <= 1)
        val section = host.optional { host.namespace("agent-preset-registry", "selectedDefault", retryStartup = retryStartup) }
        host.verify()
        return PresetCatalog(
            this, entries, section?.copy(revision = section.revision?.takeIf { host.allows("settings/update") }),
            entries.any { it.id == "cordis" && it.broken == null } && allowsCreator(),
            host.allows("agentPresets/read"), host.allows("pluginManager/listBundles", "pluginManager/removeBundle"),
        )
    }

    suspend fun document(source: PresetEntry, retryStartup: Boolean = true): PresetDocument {
        val args = buildJsonObject { put("agentPreset", source.id) }
        val raw = (if (retryStartup) host.read("agentPresets/read", args) else host.request("agentPresets/read", args)).presetObject()
        if ("agentPreset" in raw && raw["agentPreset"].presetString() != source.id) presetFail(PresetIssue.Conflict)
        val text = raw["content"].presetString() ?: presetFail(PresetIssue.Malformed)
        requirePreset(text.length <= PRESET_YAML_LIMIT && text.encodeToByteArray().size <= PRESET_YAML_LIMIT)
        return PresetDocument(source, text)
    }

    private suspend fun bundles(retryStartup: Boolean = false): List<PluginBundle> {
        val rows = (if (retryStartup) host.read("pluginManager/listBundles") else host.request("pluginManager/listBundles"))
            as? JsonArray ?: presetFail(PresetIssue.Malformed)
        requirePreset(rows.size <= 2048)
        return rows.map { PluginBundle.fromJson(it.presetObject()) }
    }

    suspend fun owner(source: PresetEntry, retryStartup: Boolean = true): PluginBundle? {
        if (source.builtIn || !host.allows("pluginManager/listBundles")) return null
        val installed = bundles(retryStartup = retryStartup)
        val match = installed.singleOrNull { owns(it, source.id) } ?: return null
        return match.takeIf { installed.count { it.name == match.name } == 1 }
    }

    suspend fun setDefault(catalog: PresetCatalog, source: PresetEntry): PresetCatalog {
        if (catalog.owner !== this) presetFail(PresetIssue.Changed)
        if (!catalog.canSetDefault(source) || source !in catalog.entries) presetFail(PresetIssue.Unavailable)
        val fresh = read(retryStartup = false)
        if (fresh.registry != catalog.registry || !fresh.canSetDefault(source) || source !in fresh.entries ||
            catalog.default != fresh.default) presetFail(PresetIssue.Conflict)
        val revision = fresh.registry?.revision ?: presetFail(PresetIssue.Unavailable)
        host.request("settings/update", buildJsonObject {
            put("ns", "agent-preset-registry")
            put("expectedRevision", revision)
            putJsonObject("patch") { put("selectedDefault", source.id) }
        })
        val updated = host.optional { read(retryStartup = false) }
        if (updated == null || updated.default != source.id || updated.registry?.selected != source.id) {
            presetFail(PresetIssue.Unconfirmed)
        }
        return updated
    }

    suspend fun remove(
        catalog: PresetCatalog, source: PresetEntry, bundle: PluginBundle,
    ): Pair<PresetCatalog, Boolean> {
        if (catalog.owner !== this) presetFail(PresetIssue.Changed)
        if (!catalog.canRemove || source !in catalog.entries || catalog.isProtected(source) || !owns(bundle, source.id)) {
            presetFail(PresetIssue.Unavailable)
        }
        if (owner(source, retryStartup = false) != bundle) presetFail(PresetIssue.Conflict)
        val fresh = read(retryStartup = false)
        if (source !in fresh.entries || fresh.isProtected(source) || !fresh.canRemove) presetFail(PresetIssue.Conflict)
        val result = PluginOperationResult.fromJson(host.request("pluginManager/removeBundle",
            buildJsonObject { put("name", bundle.name) }, 10.minutes))
        if (!result.succeeded || result.error != null) presetFail(PresetIssue.Denied)
        val remaining = host.optional { bundles(retryStartup = false) } ?: presetFail(PresetIssue.Unconfirmed)
        val updated = host.optional { read(retryStartup = false) } ?: presetFail(PresetIssue.Unconfirmed)
        if (remaining.any { it.name == bundle.name && owns(it, source.id) } ||
            (!result.needsRestart && source.id in updated.ids)) presetFail(PresetIssue.Unconfirmed)
        return updated to result.needsRestart
    }

    suspend fun start(proposal: PresetProposal): String {
        host.verify()
        if (proposal.catalog.owner !== this) presetFail(PresetIssue.Changed)
        proposal.consume()
        val draft = proposal.draft
        val source = draft.source
        val current = read(retryStartup = false)
        if (!current.creator || proposal.catalog.entries != current.entries) presetFail(PresetIssue.Conflict)
        if (draft.owner != null && owner(source, retryStartup = false) != draft.owner) presetFail(PresetIssue.Conflict)
        if (document(source, retryStartup = false).content != draft.composition.source) presetFail(PresetIssue.Conflict)
        host.verify()
        if (!allowsCreator()) presetFail(PresetIssue.Unavailable)
        val directory = SessionDirectory.from(host.carrier)
        val id = directory.createSession(cwd = cwd?.takeIf { it.isNotBlank() }).sessionId
        host.verify()
        requirePreset(id.length <= 512 && id.none { it.isISOControl() })
        try {
            host.selectSessionPreset(id, "cordis")
            host.carrier.promptPresetCreator(id, proposal.request, TimeZone.getDefault().id, host::live)
            host.verify()
            return id
        } catch (error: Exception) {
            val why = error.presetIssue()
            host.verify()
            if (why == PresetIssue.Changed) throw error
            // A blank or even already-prompted chat exists. Let the user inspect it
            // explicitly and never replay a possibly accepted prompt.
            throw PresetPartial(id, why)
        }
    }
}
