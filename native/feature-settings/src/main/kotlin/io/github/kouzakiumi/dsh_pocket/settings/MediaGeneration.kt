package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaResult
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
    private val name: String, private val ratio: String?, private val amount: Int?, private val detail: String?,
) {
    fun hint(s: L10n, withImages: Boolean) = when {
        video -> s.mediaHintVideo
        withImages -> s.mediaHintEdit
        else -> s.mediaHintImage
    }

    fun summary(s: L10n) = listOfNotNull(
        if (video) s.mediaKindVideo else s.mediaKindImage, name, ratio,
        amount?.let { if (video) s.mediaSeconds(it.toLong()) else s.mediaCount(it.toLong()) }, detail,
    ).joinToString(" · ")

    fun problem(prompt: String, images: Int, s: L10n): String? = when {
        prompt.isBlank() -> s.mediaNoDescription
        prompt.length > 4096 || prompt.encodeToByteArray().size > 4096 -> s.mediaDescriptionTooLong
        images > 0 && references == 0 -> s.mediaNoRefs
        video && images >= 2 && !lastFrame -> s.mediaNoLastFrame
        images > references -> s.mediaRefLimit(references.toLong())
        else -> null
    }
}

private val modelId = Regex("[A-Za-z0-9][A-Za-z0-9_.:/-]{0,159}")
private val reservedLabel = Regex("[0-9]+(?::[0-9]+|\\s*(?:张|秒|[pPkK]))")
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
            (data["frames"] as? JsonObject)?.engineBool("last") == true, name, ratio, amount, detail)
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
                if (!modelId.matches(id) || label.isBlank() || label != label.trim() ||
                    label.length > 160 || label.encodeToByteArray().size > 160 ||
                    label.any { it.isISOControl() || it in "〔〕·〈〉" } ||
                    reservedLabel.matches(label) || label.startsWith("质量=")) continue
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
    val ratios = match.data.options("ratios", aspect)
    fun choose(value: String?, allowed: List<String>, preferred: String) =
        value?.takeIf { it in allowed } ?: preferred.takeIf { it in allowed } ?: allowed.firstOrNull()
    val ratio = choose(spec.ratio, ratios, if (source.video) "16:9" else "1:1")
    val amount = if (source.video) {
        val allowed = (match.data["durations"] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonPrimitive)?.takeUnless { n -> n.isString }?.intOrNull?.takeIf { n -> n in 1..60 }
        }
        allowed.minByOrNull { kotlin.math.abs(it - (spec.amount ?: 0)) }
    } else (spec.amount ?: source.files.size).coerceIn(1, match.limit)
    val detail = if (source.video) choose(spec.detail, match.data.options("resolutions", resolution), "720p")
        else spec.detail?.takeIf { it in match.data.options("qualities", quality) }
    return match.selection(ratio, amount, detail)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaGenerationSheet(
    carrier: DshCarrier, strings: L10n, current: () -> Boolean, onClose: () -> Unit,
    onSettings: () -> Unit, onChoose: (MediaGeneration) -> Unit,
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
                    var selected by remember(entries) { mutableStateOf<GenerationModel?>(null) }
                    GenerationOption(strings.mediaParamModel, entries, selected, strings.mediaModelPick,
                        { (if (it.video) strings.mediaKindVideo else strings.mediaKindImage) +
                            " · ${it.name} · ${it.service}/${it.id}" }) { selected = it }
                    selected?.let { model -> key(model) {
                        var ratio by remember { mutableStateOf<String?>(null) }
                        var amount by remember { mutableStateOf<Int?>(null) }
                        var detail by remember { mutableStateOf<String?>(null) }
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
