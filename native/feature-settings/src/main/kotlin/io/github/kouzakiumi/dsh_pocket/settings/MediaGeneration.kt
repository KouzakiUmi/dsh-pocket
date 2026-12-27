package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaResult
import io.github.kouzakiumi.dsh_pocket.chat.GenerateHeader
import io.github.kouzakiumi.dsh_pocket.chat.generationSummary
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsValueRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** The selected plugin adds a v1 header to the existing chat prompt. No separate submit path. */
class MediaGeneration internal constructor(
    val header: String, private val references: Int, private val video: Boolean, private val lastFrame: Boolean,
    internal val ratio: String?, internal val amount: Int?, internal val detail: String?,
    internal val service: String?, internal val model: String?, private val needsModel: Boolean = false,
) {
    fun hint(s: L10n, withImages: Boolean) = when {
        video -> s.mediaHintVideo
        withImages -> s.mediaHintEdit
        else -> s.mediaHintImage
    }

    fun summary(s: L10n) = generationSummary(s, video, ratio, amount, detail)

    fun problem(prompt: String, images: Int, s: L10n): String? = when {
        needsModel -> s.mediaPickModelFirst
        prompt.isBlank() -> s.mediaNoDescription
        prompt.length > 4096 || prompt.encodeToByteArray().size > 4096 -> s.mediaDescriptionTooLong
        images > 0 && references == 0 -> s.mediaNoRefs
        video && images >= 2 && !lastFrame -> s.mediaNoLastFrame
        images > references -> s.mediaRefLimit(references.toLong())
        else -> null
    }
}

private val modelId = Regex("[A-Za-z0-9][A-Za-z0-9_.:/-]{0,159}")
private val aspect = Regex("[1-9][0-9]?:[1-9][0-9]?")
private val quality = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,31}")
private val resolution = Regex("[1-9][0-9]{2,3}p")

private fun JsonObject.integer(key: String) =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

private fun JsonObject.options(key: String, filter: Regex) = (get(key) as? JsonArray).orEmpty()
    .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf(filter::matches) }.distinct()

internal class GenerationModel(
    val service: String, val id: String, val name: String, val video: Boolean, val data: JsonObject, val limit: Int,
    val ns: String, val provider: String? = null,
) {
    val supportsInput get() = (data.integer("maxRefs") ?: 0) > 0 || (!video && data.engineBool("edit") == true)

    fun selection(ratio: String?, amount: Int?, detail: String?): MediaGeneration {
        // These words, separators and units are part of the plugin wire format in every locale.
        val tokens = listOfNotNull(
            if (video) "生成视频" else "生成图像", ratio,
            amount?.let { if (video) "$it 秒" else "$it 张" },
            detail?.let { if (video) it else "质量=$it" }, "$name〈$service/$id〉",
        )
        return MediaGeneration(tokens.joinToString(" · ", "〔", "〕"),
            (data.integer("maxRefs") ?: if (supportsInput) 1 else 0).coerceIn(0, 99), video,
            (data["frames"] as? JsonObject)?.engineBool("last") == true, ratio, amount, detail, service, id)
    }
}

internal fun generationModels(plugins: List<MediaPlugin>): List<GenerationModel> {
    val choices = mutableListOf<GenerationModel>()
    for (plugin in plugins) {
        val source = plugin.catalog
        val byId = plugin.catalogModels() ?: continue
        val caps = source["capabilities"] as? JsonObject
        val hostLimit = (source["limits"] as? JsonObject)?.integer("maxN") ?: 4
        val services = plugin.services.groupBy { it.id }
        for ((service, rows) in services) {
            val row = rows.singleOrNull() ?: continue
            if (!row.enabled || !row.configured) continue
            for (id in row.models) {
                val data = byId[id] ?: continue
                val kind = data.engineText("kind") ?: continue
                if (caps != null && kind in caps && caps.engineBool(kind) != true) continue
                if (!data.acceptsProfile(row.profile)) continue
                val label = data.engineText("label") ?: continue
                if (!modelId.matches(id) || !GenerateHeader.validLabel(label)) continue
                val max = minOf(data.integer("maxN") ?: 1, hostLimit, plugin.maxImages ?: 4).coerceIn(1, 4)
                choices.add(GenerationModel(service, id, label, kind == "video", data, max, plugin.ns, row.provider))
            }
        }
    }
    // The wire header has no namespace. Never guess which host plugin a duplicate pair means.
    return choices.groupBy { it.service to it.id }.values.mapNotNull { it.singleOrNull() }
}

/** Re-pin card values to a single live catalogue entry, never a stale marker supplied by a tool. */
internal fun List<GenerationModel>.fitMedia(source: ChatMediaResult): MediaGeneration? {
    val spec = source.request
    val candidates = filter { it.video == source.video }
    val match = when {
        spec.model != null -> candidates.singleOrNull { it.id == spec.model &&
            (spec.provider == null || spec.provider == it.provider) }
        spec.label != null -> candidates.singleOrNull { it.name == spec.label }
        else -> candidates.singleOrNull()
    } ?: return null
    return match.fit(spec.ratio, spec.amount ?: if (match.video) null else source.files.size, spec.detail)
}

private fun GenerationModel.fit(ratioValue: String?, count: Int?, qualityValue: String?): MediaGeneration {
    val ratios = data.options("ratios", aspect)
    fun choose(value: String?, allowed: List<String>, preferred: String) =
        value?.takeIf { it in allowed } ?: preferred.takeIf { it in allowed } ?: allowed.firstOrNull()
    val ratio = choose(ratioValue, ratios, if (video) "16:9" else "1:1")
    val amount = if (video) {
        val allowed = (data["durations"] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonPrimitive)?.takeUnless { n -> n.isString }?.intOrNull?.takeIf { n -> n in 1..60 }
        }
        allowed.minByOrNull { kotlin.math.abs(it - (count ?: 0)) }
    } else (count ?: 1).coerceIn(1, limit)
    val detail = if (video) choose(qualityValue, data.options("resolutions", resolution), "720p")
        else qualityValue?.takeIf { it in data.options("qualities", quality) }
    return selection(ratio, amount, detail)
}

// Match Flutter's GenerateParams.fromHeader. A removed or ambiguous model must be
// chosen by the user. It must never silently switch to the host default on resend.
internal fun List<GenerationModel>.restore(header: GenerateHeader, plugins: List<MediaPlugin>): MediaGeneration? {
    if (isEmpty()) return null
    val choices = filter { it.video == header.video }
    fun defaults(prefix: String): Triple<String, String, String?>? {
        val (service, model) = mediaPair(prefix)
        return plugins.firstNotNullOfOrNull { plugin ->
            plugin.defaults.engineText(service)?.takeIf { it.isNotEmpty() }?.let {
                Triple(plugin.ns, it, plugin.defaults.engineText(model))
            }
        }
    }
    fun target(pair: Triple<String, String, String?>?) = choices.firstOrNull {
        it.ns == pair?.first && it.service == pair.second
    }
    val chosen = when {
        header.service != null -> choices.singleOrNull { it.service == header.service && it.id == header.model }
        header.label != null -> choices.singleOrNull { it.name == header.label }
        else -> {
            val byKind = defaults(if (header.video) "video" else "image")
            val legacy = defaults("")
            val first = target(byKind) ?: target(legacy) ?: choices.firstOrNull()
            val options = choices.filter { it.ns == first?.ns && it.service == first.service }
            listOfNotNull(byKind, legacy).firstNotNullOfOrNull { d ->
                options.firstOrNull { it.ns == d.first && it.id == d.third }
            } ?: first
        }
    }
    return chosen?.fit(header.ratio, header.amount, header.detail) ?: MediaGeneration(
        "", 0, header.video, false, header.ratio, header.amount, header.detail, null, null, needsModel = true)
}

suspend fun restoreGeneration(carrier: DshCarrier, header: GenerateHeader, current: () -> Boolean): MediaGeneration? =
    try {
        val plugins = loadMediaPlugins(carrier, current)
        if (current()) generationModels(plugins).restore(header, plugins) else null
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: EngineFailure) {
        // The host does not offer generation. Keep the entire original message in the editor.
        null
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaGenerationSheet(
    carrier: DshCarrier, strings: L10n, current: () -> Boolean, onClose: () -> Unit,
    onSettings: () -> Unit, onChoose: (MediaGeneration) -> Unit, initial: MediaGeneration? = null,
) {
    var models by remember(carrier) { mutableStateOf<List<GenerationModel>?>(null) }
    var failed by remember(carrier) { mutableStateOf(false) }
    var attempt by remember(carrier) { mutableIntStateOf(0) }
    LaunchedEffect(carrier, attempt) {
        failed = false
        try {
            val plugins = loadMediaPlugins(carrier, current)
            val loaded = withContext(Dispatchers.Default) { generationModels(plugins) }
            if (current()) models = loaded
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (current()) failed = true
        }
    }
    DshBottomSheet(onClose, title = strings.mediaInstallTitle, closeContentDescription = strings.commonClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            val entries = models
            when {
                failed -> TextButton(onClick = { attempt++ }) { Text(strings.commonRetry) }
                entries == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                entries.isEmpty() -> Text(strings.mediaUnavailableTitle)
                else -> {
                    val prior = entries.singleOrNull { it.service == initial?.service && it.id == initial.model }
                    var selected by remember(entries) { mutableStateOf(prior) }
                    GenerationOption(strings.mediaParamModel, entries, selected, strings.mediaModelPick,
                        { (if (it.video) strings.mediaKindVideo else strings.mediaKindImage) +
                            " · ${it.name} · ${it.service}/${it.id}" }) { selected = it }
                    selected?.let { model -> key(model) {
                        var ratio by remember { mutableStateOf(initial?.ratio?.takeIf { model === prior }) }
                        var amount by remember { mutableStateOf(initial?.amount?.takeIf { model === prior }) }
                        var detail by remember { mutableStateOf(initial?.detail?.takeIf { model === prior }) }
                        val video = model.video
                        val sizes = if (video) (model.data["durations"] as? JsonArray).orEmpty()
                            .mapNotNull { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.intOrNull }
                            .filter { it in 1..60 }.distinct() else (1..model.limit).toList()
                        GenerationOption(strings.mediaParamAspect, model.data.options("ratios", aspect),
                            ratio, strings.mediaQualityAuto, { it }) { ratio = it }
                        GenerationOption(if (video) strings.mediaParamDuration else strings.mediaParamCount,
                            sizes, amount, strings.mediaQualityAuto,
                            { if (video) strings.mediaSeconds(it.toLong()) else strings.mediaCount(it.toLong()) }) { amount = it }
                        GenerationOption(strings.mediaParamQuality, if (video) model.data.options("resolutions", resolution)
                            else model.data.options("qualities", quality), detail, strings.mediaQualityAuto, { it }) { detail = it }
                        Button(onClick = { if (current()) onChoose(model.selection(ratio, amount, detail)) },
                            modifier = Modifier.fillMaxWidth()) { Text(strings.commonConfirm) }
                    } }
                }
            }
            TextButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) { Text(strings.mediaSettingsTitle) }
        }
    }
}

@Composable
private fun <T : Any> GenerationOption(
    title: String, options: List<T>, value: T?, placeholder: String, label: (T) -> String, select: (T?) -> Unit,
) {
    if (options.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    Box {
        DshSettingsValueRow(title, value?.let(label) ?: placeholder, onClick = { expanded = true })
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text(placeholder) }, onClick = { expanded = false; select(null) })
            options.forEach { option ->
                DropdownMenuItem(text = { Text(label(option)) }, onClick = { expanded = false; select(option) })
            }
        }
    }
}
