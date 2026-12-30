package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.settings.*
import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private val deniedNamespace = Regex("(?i)(account|credential|telemetry|analytics|anonymous|remote-access|remotes|webserver|gateway|otel|login|auth)")
private val secretName = Regex("(?i)^(token|secret|password|passwd|passphrase|cookie|authorization|apikey)$")
private val keyPrefix = Regex("(?i)^(api|private|secret|access|client|session|signing|license)$")
private val secretQuery = Regex("(?i)^(token|key|secret|sig|signature|password|access_token|auth|api_key|apikey)$")
private val absolute = Regex("""(?i)^(/|~/|~$|[A-Z]:[\\/]|\\\\|file:)""")
private val opaque = Regex("""[A-Za-z0-9+/_=-]{40,}""")
private val endpoint = Regex("(?i)(url|uri|endpoint|host|proxy|registry)$")
private val namespace = Regex("[A-Za-z0-9._:@/-]{1,80}")
private val versionPin = Regex("""(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*)?(?:\+[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*)?""")
private val integrityPin = Regex("""sha(256|384|512)-[A-Za-z0-9+/]+={0,2}""")
private val gitPin = Regex("""(?:git\+https://[A-Za-z0-9.-]+/|github:)[A-Za-z0-9_./-]+#[A-Za-z0-9_./-]+(?:&path:/[A-Za-z0-9_./@+-]+)?""")

internal fun profileSecretName(key: String): Boolean {
    val words = key.split(Regex("""(?<=[a-z0-9])(?=[A-Z])|[\s_.-]+""")).filter(String::isNotBlank)
    val last = words.lastOrNull() ?: return false
    return secretName.matches(last) || last.equals("key", true) &&
        (words.size == 1 || keyPrefix.matches(words[words.lastIndex - 1]))
}

internal fun privateProfileString(input: String): Boolean {
    val value = input.trim()
    if (value.isEmpty()) return false
    if (absolute.containsMatchIn(value) || sensitivePreferences(value) || Regex("""(?i)^bearer\s""").containsMatchIn(value) ||
        opaque.matches(value) && value.any(Char::isDigit) && value.any(Char::isLetter)) return true
    if ("://" !in value) return false
    return runCatching {
        val uri = URI(value)
        uri.rawUserInfo != null || uri.rawQuery?.split('&')?.any {
            secretQuery.matches(URLDecoder.decode(it.substringBefore('='), "UTF-8"))
        } == true
    }.getOrDefault(true)
}

private fun publicValue(value: JsonElement, depth: Int = 0): Boolean = when {
    depth > 20 -> false
    value is JsonObject -> value.all { (key, child) ->
        !profileSecretName(key) && !privateProfileString(key) && publicValue(child, depth + 1)
    }
    value is JsonArray -> value.all { publicValue(it, depth + 1) }
    value is JsonPrimitive -> !value.isString || !privateProfileString(value.content)
    else -> false
}

private fun mentionsEndpoint(value: JsonElement): Boolean = when (value) {
    is JsonObject -> value.any { (key, child) -> endpoint.containsMatchIn(key) || mentionsEndpoint(child) }
    is JsonArray -> value.any(::mentionsEndpoint)
    else -> false
}

private fun safeSection(ns: String) = namespace.matches(ns) && !dshUploadModule(ns) && !deniedNamespace.containsMatchIn(ns)
private fun EngineField.safe(value: JsonElement) = !secret && credential == null && !spec.containsProtected &&
    path.none(::profileSecretName) && publicValue(value) && spec.accepts(value) && !protectedContent(value)

private fun JsonObject.withValue(path: List<String>, value: JsonElement): JsonObject {
    val key = path.first()
    return JsonObject(this + (key to if (path.size == 1) value else
        ((get(key) as? JsonObject) ?: buildJsonObject {}).withValue(path.drop(1), value)))
}

internal fun EngineSection.forSharing(): JsonObject? {
    if (!safeSection(ns)) return null
    var out = buildJsonObject {}
    for (field in fields) {
        val value = field.user ?: continue
        if (field.safe(value)) out = out.withValue(field.path, value)
    }
    return out.takeIf { it.isNotEmpty() }
}

internal class ProfileChange(
    val ns: String, val edits: List<EngineChange>, val sensitive: Boolean, val detail: String,
)

internal fun EngineSection.review(input: JsonObject): ProfileChange? {
    if (!safeSection(ns)) return null
    var sensitive = ns.startsWith("llm-") || ns in setOf("permission", "bash-sandbox", "pwsh-sandbox")
    val details = mutableListOf<String>()
    val changes = fields.mapNotNull { field ->
        val value = input.atEnginePath(field.path) ?: return@mapNotNull null
        if (!field.editable || !field.safe(value) || sameEngineValue(field.value, value)) return@mapNotNull null
        val path = field.path.joinToString(".")
        val network = field.path.any { endpoint.containsMatchIn(it) } || mentionsEndpoint(value)
        if (network) sensitive = true
        val from = field.value?.takeIf { publicValue(it) }?.toString()?.limit(160) ?: "—"
        val to = if (network) value.toString() else value.toString().limit(400)
        details += "$path   $from → $to"
        EngineChange(field.path, value)
    }
    if (changes.isEmpty()) return null
    return ProfileChange(ns, changes, sensitive, details.joinToString("\n"))
}

internal class ProfileBundle(
    val settings: Map<String, JsonObject>,
    val plugins: List<JsonObject>,
    val presets: List<JsonObject>,
    val skills: List<JsonObject>,
    val preferences: String?,
) {
    val empty get() = settings.isEmpty() && plugins.isEmpty() && skills.isEmpty() && preferences == null

    fun body(keys: Set<String>, name: String): JsonObject = buildJsonObject {
        val selectedPlugins = plugins.filter { "plugin:${it.str("name")}" in keys }
        val included = selectedPlugins.mapNotNull { it.str("name") }.toSet()
        val selectedSettings = settings.filterKeys { "settings:$it" in keys }
        val selectedSkills = skills.filter { "skill:${it.str("name")}" in keys }
        val selectedPrefs = preferences?.takeIf { "agents-md" in keys }
        require(selectedPlugins.isNotEmpty() || selectedSettings.isNotEmpty() || selectedSkills.isNotEmpty() || selectedPrefs != null)
        put("v", 1)
        put("kind", "profile")
        put("name", redactShare(name).limit(40))
        put("created", Instant.now().toString())
        if (selectedSettings.isNotEmpty()) put("settings", JsonObject(selectedSettings))
        if (selectedPlugins.isNotEmpty()) put("plugins", JsonArray(selectedPlugins.take(64)))
        val declared = presets.filter { it.str("bundle") in included }
        if (declared.isNotEmpty()) put("presets", JsonArray(declared.take(64)))
        if (selectedSkills.isNotEmpty()) put("skills", JsonArray(selectedSkills.take(32)))
        if (selectedPrefs != null) put("agentsMd", selectedPrefs)
    }

    companion object {
        fun decode(body: JsonObject, preferences: String?): ProfileBundle {
            val settings = body["settings"]?.takeUnless { it is JsonNull }?.jsonObject?.mapValues { (key, value) ->
                require(namespace.matches(key))
                value.jsonObject
            }.orEmpty().filterKeys(::safeSection)
            fun list(key: String, max: Int) = body[key]?.takeUnless { it is JsonNull }?.jsonArray?.also {
                require(it.size <= max)
            }?.map { it.jsonObject }.orEmpty()
            val plugins = if (body.str("kind") == "plugin") listOf(body.getValue("plugin").jsonObject) else list("plugins", 64)
            require(plugins.map { it.str("name") }.distinct().size == plugins.size)
            for (plugin in plugins) {
                val name = requireNotNull(plugin.str("name"))
                require(validPluginName(name))
                val spec = plugin.str("spec")
                when (plugin.str("source")) {
                    "npm" -> {
                        val version = requireNotNull(plugin.str("version"))
                        require(version.length <= 256 && versionPin.matches(version) && spec == "$name@$version")
                        plugin.str("integrity")?.let { require(it.length <= 512 && integrityPin.matches(it)) }
                    }
                    "github", "git" -> require(spec != null && spec.length <= 1024 && gitPin.matches(spec) &&
                        ".." !in spec.split('/', '#') && !sensitivePreferences(spec) && when (plugin.str("source")) {
                            "github" -> spec.startsWith("github:") || spec.startsWith("git+https://github.com/")
                            else -> spec.startsWith("git+https://")
                        })
                    "official" -> require(spec == null)
                    else -> error("Invalid package source")
                }
            }
            val presets = list("presets", 64)
            for (preset in presets) require(Regex("[A-Za-z0-9._-]{1,64}").matches(preset.str("id").orEmpty()))
            val skills = list("skills", 32)
            require(skills.map { it.str("name") }.distinct().size == skills.size)
            for (skill in skills) skill.skill()
            return ProfileBundle(settings, plugins.filterNot { dshUploadModule(it.str("name")) },
                presets.filterNot { dshUploadModule(it.str("bundle")) }, skills, preferences)
        }
    }
}

fun validSharedSkillName(name: String) = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}").matches(name)
fun validSharedSkillPath(path: String) = path.length <= 1024 && path.split('/').let { parts ->
    parts.size in 1..4 && parts.all { it.length <= 255 && !it.startsWith('.') && Regex("[A-Za-z0-9._-]+").matches(it) }
}

private fun PluginBundle.exportRow(): JsonObject? {
    if (!validPluginName(name) || dshUploadModule(name)) return null
    val source = this.source.orEmpty().trim()
    val pin = version?.takeIf { it.length <= 256 && versionPin.matches(it) }
    val kind = when {
        official && (installed || optional && enabled) -> "official"
        !installed || official -> return null
        gitPin.matches(source) && source.length <= 1024 && !sensitivePreferences(source) && ".." !in source.split('/', '#') ->
            if (source.startsWith("github:") || source.startsWith("git+https://github.com/")) "github" else "git"
        pin != null && source.removePrefix("npm:").let { it == name || it.startsWith("$name@") &&
            it.substringAfterLast('@').matches(Regex("[A-Za-z0-9~^.*+-]+")) } -> "npm"
        else -> return null
    }
    return buildJsonObject {
        put("name", name)
        put("source", kind)
        if (kind != "official") put("spec", if (kind == "npm") "$name@$pin" else source)
        if (kind != "official" && pin != null) put("version", pin)
    }
}

internal fun sharedPluginChange(row: JsonObject, before: PluginBundle?): PluginChange? {
    val name = row.str("name") ?: return null
    if (dshUploadModule(name) || before != null && before.name != name) return null
    if (row.str("source") == "official") return before?.onDemand()?.let { PluginChange(before, it) }
    val pin = row.str("version") ?: return null
    if (!versionPin.matches(pin) || !validPluginName(name) || before?.official == true) return null
    val spec = row.str("spec") ?: return null
    val npm = row.str("source") == "npm"
    if (npm && spec != "$name@$pin" || !npm && !(gitPin.matches(spec) &&
        spec.substringAfter('#').substringBefore('&').matches(Regex("[0-9a-f]{40}")))) return null
    val target = MarketTarget(pin, spec)
    val entry = MarketEntry(name, name, "", name, target, false, "high", emptyList(), if (npm) row.str("integrity") else null,
        null, emptyList(), true)
    return PluginChange(before, entry).takeIf { it.allowed }
}

internal class ProfileSession(
    carrier: DshCarrier, private val local: PersonalizationHost?, s: L10n, private val current: () -> Boolean,
) {
    val engine = EngineSettingsApi(carrier, s.locale.tag, local != null, current = current)
    val plugins = CarrierPluginSettingsGateway(carrier, current)
    var snapshot: EngineSnapshot? = null
        private set
    var inventory: List<PluginBundle>? = null
        private set
    var changes = emptyMap<String, ProfileChange>()
        private set
    var proposals = emptyMap<String, SkillProposal>()
        private set

    suspend fun read(importing: ProfileBundle?): ProfileBundle = withContext(Dispatchers.IO) {
        suspend fun <T> read(block: suspend () -> T): T? = try {
            ensureActive()
            check(current())
            block()
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { null }
        if (importing == null || importing.settings.isNotEmpty()) snapshot = read { engine.load() }
        if (importing == null || importing.plugins.isNotEmpty()) inventory = read { plugins.listBundles() }
        val files = local as? ProfileSkillStore
        if (importing != null) {
            val observed = snapshot
            if (observed != null) changes = importing.settings.mapNotNull { (ns, values) ->
                val section = observed.sections[ns] ?: return@mapNotNull null
                val change = section.review(values) ?: return@mapNotNull null
                if (change.edits.any { edit ->
                        section.find(edit.path)?.let { engine.writable(observed, section, it) } != true
                    }) return@mapNotNull null
                ns to change
            }.toMap()
            if (files != null) proposals = importing.skills.mapNotNull { row ->
                val skill = row.skill()
                read { files.review(skill, current) }?.let { skill.name to it }
            }.toMap()
            check(current())
            return@withContext importing
        }
        val settings = snapshot?.sections.orEmpty().mapNotNull { (k, v) -> v.forSharing()?.let { k to it } }.toMap()
        val list = inventory.orEmpty().mapNotNull { it.exportRow() }.take(64)
        val presets = inventory.orEmpty().flatMap { bundle ->
            bundle.rows.filter { it.moduleName == PRESET_MODULE &&
                it.rowId.matches(Regex("preset-[A-Za-z0-9._-]{1,64}")) }.map {
                buildJsonObject { put("id", it.rowId.removePrefix("preset-")); put("bundle", bundle.name) }
            }
        }
        val prefs = local?.let { read { it.read(current).text } }?.takeIf {
            it.isNotBlank() && it.length <= REPLY_LIMIT && !sensitivePreferences(it)
        }
        val skills = files?.let { read { it.skills(current).filter(ProfileSkill::shareable).map(ProfileSkill::encode) } }
        check(current())
        if (snapshot == null && inventory == null && prefs == null && skills.isNullOrEmpty()) error("No shareable host")
        ProfileBundle(settings, list, presets, skills.orEmpty(), prefs)
    }

    suspend fun apply(selected: List<ProfileChange>): Pair<Int, Int> {
        check(current() && selected.isNotEmpty() && selected.distinct().size == selected.size &&
            selected.all { changes[it.ns] === it })
        val observed = requireNotNull(snapshot)
        if (local != null) withContext(Dispatchers.IO) { local.checkpoint(current) }
        var done = 0
        for (section in selected) {
            currentCoroutineContext().ensureActive()
            check(current())
            try {
                engine.save(observed, section.ns, section.edits)
                done++
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: EngineFailure) {
                // Other, independently confirmed namespaces can still complete. Never replay an uncertain mutation.
            }
        }
        return done to (selected.size - done)
    }
}
