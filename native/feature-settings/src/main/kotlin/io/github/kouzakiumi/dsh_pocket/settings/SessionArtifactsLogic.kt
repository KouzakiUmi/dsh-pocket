package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.validWorkspaceFilePath
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionArtifactInput
import java.net.URI
import org.json.JSONObject

internal enum class ArtifactKind(val glyph: Int) {
    Image(0xe01d), Pdf(0xe092), Document(0xe04c), Sheet(0xe099), Slides(0xe098), Archive(0xe097),
    Audio(0xe095), Video(0xe093), Web(0xe07c), Markdown(0xe09a), Text(0xe06d), Other(0xe08f);

    fun label(strings: L10n): String = when (this) {
        Image -> strings.stateArtifactImage
        Pdf -> "PDF"
        Document -> strings.stateArtifactDocument
        Sheet -> strings.stateArtifactSheet
        Slides -> strings.stateArtifactSlides
        Archive -> strings.stateArtifactArchive
        Audio -> strings.stateArtifactAudio
        Video -> strings.stateArtifactVideo
        Web -> strings.stateArtifactWeb
        Markdown -> "Markdown"
        Text -> strings.stateArtifactText
        Other -> strings.stateArtifactFile
    }
}

internal data class SessionArtifact(
    val path: String, val description: String? = null, val phone: PhoneArtifact? = null,
) {
    fun scoped(cwd: String?): Boolean = if (phone == null) sessionArtifactPath(path, cwd) == path
        else phone.valid && path == phone.path
    fun absolute(cwd: String?): String = phone?.path ?: artifactCopyPath(path, cwd)
    // A chat image is the first successful read of this turn, even for a path in public Downloads.
    fun alreadyDownloaded(cwd: String?): Boolean =
        kind != ArtifactKind.Image && absolute(cwd).startsWith("/sdcard/Download/")
    val name = path.substringAfterLast('/')
    private val extension = name.substringAfterLast('.', "").takeIf { name.lastIndexOf('.') > 0 }.orEmpty().lowercase()
    val kind = when (extension) {
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "avif", "tif", "tiff", "ico", "svg" -> ArtifactKind.Image
        "pdf" -> ArtifactKind.Pdf
        "doc", "docx", "odt", "rtf", "pages", "wps", "epub" -> ArtifactKind.Document
        "xls", "xlsx", "ods", "csv", "tsv", "numbers", "et" -> ArtifactKind.Sheet
        "ppt", "pptx", "odp", "key", "dps" -> ArtifactKind.Slides
        "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "zst", "apk" -> ArtifactKind.Archive
        "mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "amr", "mid", "midi" -> ArtifactKind.Audio
        "mp4", "mov", "webm", "mkv", "avi", "m4v", "3gp" -> ArtifactKind.Video
        "html", "htm", "mhtml" -> ArtifactKind.Web
        "md", "markdown" -> ArtifactKind.Markdown
        "txt", "log" -> ArtifactKind.Text
        else -> ArtifactKind.Other
    }
    val generated get() = when (kind) {
        ArtifactKind.Markdown, ArtifactKind.Text -> false
        ArtifactKind.Other -> extension == "ics" || extension == "vcf"
        else -> true
    }

    fun detail(strings: L10n): String {
        if (description != null) return description
        val label = kind.label(strings)
        val suffix = extension.uppercase()
        return when {
            suffix.isEmpty() || suffix == label -> label
            kind == ArtifactKind.Other -> suffix
            else -> "$label · $suffix"
        }
    }
}

internal data class ArtifactTurn(val turn: Int, val endSeq: Int, val delivered: Boolean, val files: List<SessionArtifact>)

internal fun List<ArtifactTurn>.uniqueCount() = asSequence().flatMap { it.files.asSequence() }.map { it.path }.distinct().count()

private val drive = Regex("""^[A-Za-z]:[/\\]""")
private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

internal fun artifactCopyPath(path: String, cwd: String?): String {
    if (cwd == null) return path
    val full = cwd.trimEnd('/', '\\') + "/" + path
    if (sessionArtifactPath(full, cwd) != path) return path
    return if (drive.containsMatchIn(cwd) && '\\' in cwd) full.replace('/', '\\') else full
}

/** Convert a declared path or Markdown destination once. Only a relative name inside the
 * selected session's own working directory may ever reach the workspace client. */
internal fun sessionArtifactPath(raw: String, cwd: String?, link: Boolean = false): String? {
    if (raw.isBlank() || raw.length > 4096 || raw.startsWith("//")) return null
    val windows = cwd != null && drive.containsMatchIn(cwd)
    val drivePath = drive.containsMatchIn(raw)
    val path = when {
        link && drivePath -> runCatching {
            URI("/" + raw.replace('\\', '/').replace(" ", "%20")).path.removePrefix("/")
        }.getOrNull() ?: return null
        link || raw.startsWith("file:", true) -> {
            val uri = runCatching { URI(raw.replace(" ", "%20")) }.getOrNull() ?: return null
            if (uri.scheme != null && !uri.scheme.equals("file", true)) return null
            if (uri.rawAuthority != null && !uri.rawAuthority.equals("localhost", true)) return null
            val decoded = uri.path ?: return null
            if (windows && decoded.startsWith('/') && drive.containsMatchIn(decoded.drop(1))) decoded.drop(1) else decoded
        }
        else -> raw
    }
    val normalized = if (windows) path.replace('\\', '/') else path
    if (normalized.startsWith("//") || normalized.endsWith('/') || normalized.startsWith("~/")) return null
    val relative = if (normalized.startsWith('/') || drive.containsMatchIn(normalized)) {
        val root = cwd?.replace('\\', '/')?.trimEnd('/') ?: return null
        if ((!windows && !root.startsWith('/')) || root.isEmpty() ||
            !validWorkspaceFilePath(root.drop(if (windows) 3 else 1)) || !normalized.startsWith("$root/")
        ) return null
        normalized.drop(root.length + 1)
    } else normalized
    val segments = mutableListOf<String>()
    for (segment in relative.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (segments.isEmpty()) return null else segments.removeAt(segments.lastIndex)
            else -> segments += segment
        }
    }
    return segments.joinToString("/").takeIf {
        validWorkspaceFilePath(it) && !scheme.containsMatchIn(it) && ':' !in it.substringBefore('/') && !it.startsWith("~/")
    }
}

private val fence = Regex("^ {0,3}([`]{3,}|~{3,})")
private val inlineCode = Regex("`[^`]*`")
private val markdownLink = Regex("""\]\(\s*(?:<([^>]+)>|([^)\s]+))""")

internal fun artifactLinks(reply: String, cwd: String?): Set<String> {
    if ("](" !in reply) return emptySet()
    val names = linkedSetOf<String>()
    var block: String? = null
    for (line in reply.lineSequence()) {
        val marker = fence.find(line)?.groupValues?.get(1)
        if (marker != null) {
            if (block == null) block = marker else if (marker.startsWith(block)) block = null
            continue
        }
        if (block != null || "](" !in line) continue
        for (match in markdownLink.findAll(line.replace(inlineCode, " "))) {
            val target = match.groupValues[1].ifEmpty { match.groupValues[2] }.trim()
            val literalDrive = match.groupValues[1].isNotEmpty() && drive.containsMatchIn(target)
            val path = if (literalDrive) target.substringBefore('?').substringBefore('#') else target
            sessionArtifactPath(path, cwd, link = !literalDrive)?.let(names::add)
        }
    }
    return names
}

private class TurnScan {
    var end: Int? = null
    var reply: String? = null
    var declared = false
    val presented = linkedMapOf<String, SessionArtifact>()
    val generated = linkedMapOf<String, SessionArtifact>()
    val calls = mutableMapOf<String, SessionArtifactInput.Call>()
    val names = mutableListOf<String>()

    fun result(input: SessionArtifactInput.Result, cwd: String?) {
        names.add(input.text)
        val call = calls[input.id] ?: return
        if (input.callSeq != null && input.callSeq != call.seq) return
        if (call.name != "str_replace_editor" && !(call.name == "write" && input.operation == "create")) return
        val args by lazy(LazyThreadSafetyMode.NONE) { runCatching { JSONObject(call.arguments) }.getOrNull() }
        if (call.name == "str_replace_editor" && args?.opt("command") != "create") return
        val raw = input.path?.takeIf { it.startsWith('/') || drive.containsMatchIn(it) }
            ?: (args?.opt("file_path") as? String) ?: (args?.opt("path") as? String) ?: return
        val path = sessionArtifactPath(raw, cwd) ?: return
        val file = SessionArtifact(path)
        if (file.generated) generated.putIfAbsent(path, file)
    }
}

/** Use only complete loaded turns. An explicit presentation replaces all fallback rules
 * for that turn, including when its paths are outside the current workspace. */
internal fun sessionArtifacts(
    events: List<SessionArtifactInput>, cwd: String?,
    outputs: List<PhoneArtifact> = emptyList(), windows: Map<Int, LongRange> = emptyMap(),
): List<ArtifactTurn> {
    val phone = outputs.filter { it.valid }.sortedBy { it.modified }.associateBy { it.path }
    val turns = mutableMapOf<Int, TurnScan>()
    for (event in events) {
        val turn = event.turn
        if (turn < 1) continue
        if (event is SessionArtifactInput.Start) turns[turn] = TurnScan()
        val scan = turns[turn] ?: continue
        when (event) {
            is SessionArtifactInput.Start -> Unit
            is SessionArtifactInput.End -> scan.end = event.seq
            is SessionArtifactInput.Call -> {
                scan.calls[event.id] = event
                scan.names.add(event.arguments)
            }
            is SessionArtifactInput.Result -> scan.result(event, cwd)
            is SessionArtifactInput.Reply -> if (event.text.isNotBlank()) scan.reply = event.text
            is SessionArtifactInput.Presented -> for (file in event.files) {
                scan.declared = true
                val output = phone[file.path]
                val path = output?.path ?: sessionArtifactPath(file.path, cwd) ?: continue
                scan.presented[path] = SessionArtifact(path, file.description?.trim()?.takeIf(String::isNotEmpty), output)
            }
        }
    }
    return turns.mapNotNull { (number, scan) ->
        val end = scan.end ?: return@mapNotNull null
        if (!scan.declared) for (path in artifactLinks(scan.reply.orEmpty(), cwd)) {
            val file = SessionArtifact(path)
            if (file.generated && scan.names.any { file.name in it }) scan.generated.putIfAbsent(path, file)
        }
        val window = windows[number]
        if (!scan.declared && window != null) {
            for (output in phone.values) {
                if (output.modified !in window) continue
                val relative = sessionArtifactPath(output.path, cwd)
                if (relative != null && relative in scan.generated) continue
                scan.generated[output.path] = SessionArtifact(output.path, phone = output)
            }
        }
        val files = if (scan.declared) scan.presented else scan.generated
        if (files.isEmpty()) null else ArtifactTurn(number, end, scan.declared, files.values.toList())
    }.sortedByDescending { it.endSeq }
}
