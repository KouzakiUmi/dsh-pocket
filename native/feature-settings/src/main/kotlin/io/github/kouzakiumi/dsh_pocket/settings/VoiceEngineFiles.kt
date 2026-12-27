package io.github.kouzakiumi.dsh_pocket.settings

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.*

private const val sense = "https://www.modelscope.cn/models/pengzhendong/sherpa-onnx-sense-voice-zh-en-ja-ko-yue/resolve/73eca47697f980daa3d16112404174b6b950b514/"
private val voiceMirrors = mapOf(
    "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51" to (239233841L to sense + "model.int8.onnx"),
    "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc" to (315894L to sense + "tokens.txt"),
    "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28" to
        (1807522L to "https://www.modelscope.cn/models/pengzhendong/silero-vad/resolve/370539c71ec0ac703627938064cf31c1852186d7/v4/silero_vad.onnx"),
)
internal const val engineVoiceLock = "opt/dsh/node_modules/@deepseek-ai/dsh-experimental-speech-to-text-sensevoice/runtime/assets.json"
internal const val voicePartSuffix = ".dsh-go.part"
internal data class EngineAsset(val directory: String, val file: CaptionFile) {
    val url get() = voiceMirrors[file.digest]?.takeIf { it.first == file.size }?.second
}

// The shipped provider owns the lock. Never interpret its fields as paths or download URLs.
internal fun parseEngineVoiceLock(text: String): List<EngineAsset>? = runCatching {
    val root = Json.parseToJsonElement(text).jsonObject
    fun asset(node: JsonElement?, dir: String): EngineAsset {
        val row = checkNotNull(node).jsonObject
        val name = row.getValue("name").jsonPrimitive.let { require(it.isString); it.content }
        val bytes = row.getValue("bytes").jsonPrimitive.let { require(!it.isString); it.long }
        val digest = row.getValue("sha256").jsonPrimitive.let { require(it.isString); it.content }
        require(name.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,179}")) && !name.endsWith(voicePartSuffix))
        require(bytes in 1L..(2L shl 30) && digest.matches(Regex("[0-9a-f]{64}")))
        return EngineAsset(dir, CaptionFile(name, bytes, digest))
    }
    listOf(
        asset(root["models"]?.jsonObject?.get("int8"), "sensevoice-onnx"),
        asset(root["tokens"], "sensevoice-onnx"),
        asset(root["vad"], "silero"),
    ).also { require(it[0].file.name != it[1].file.name) }
}.getOrNull()

internal class VoiceDigestMismatch : Exception()
internal class VoiceSpaceShort(val needed: Long) : Exception()

internal class VoiceEngineFiles(
    private val root: File,
    private val mirror: (EngineAsset) -> String? = { it.url },
) {
    private val transfer = VoiceAssetTransfer()
    private val home = File(root, "root/.dsh/speech-to-text/sensevoice")
    private val models = File(home, "models")
    private val staging = File(home, "dsh-go-staging")

    fun assets(): List<EngineAsset>? {
        check(root.canonicalFile == root)
        val lock = File(root, engineVoiceLock).canonicalFile
        if (!lock.isFile) return null
        // A pnpm package can be a symlink within the engine installation.
        check(lock.toPath().startsWith(File(root, "opt/dsh").toPath()) && lock.length() in 1..131072L)
        val bytes = ByteArray(lock.length().toInt())
        Files.newInputStream(lock.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
            java.io.DataInputStream(input).readFully(bytes)
            check(input.read() == -1)
        }
        return parseEngineVoiceLock(bytes.decodeToString())
    }

    internal fun path(asset: EngineAsset, staged: Boolean = false, partial: Boolean = false): File {
        val folder = File(if (staged) staging else models, asset.directory)
        val target = File(folder, asset.file.name + if (partial) voicePartSuffix else "")
        check(target.canonicalFile == target && !Files.isSymbolicLink(target.toPath()))
        check(!target.exists() || target.isFile)
        return target
    }

    fun present(items: List<EngineAsset>) = items.sumOf {
        if (path(it).length() == it.file.size) it.file.size
        else path(it, partial = true).length().takeIf { n -> n <= it.file.size } ?: 0L
    }

    fun mirrored(items: List<EngineAsset>) = items.all { mirror(it) != null }

    fun remove(items: List<EngineAsset>, staged: Boolean) {
        for (item in items) for (partial in listOf(false, true)) {
            Files.deleteIfExists(path(item, staged, partial).toPath())
        }
    }

    fun cancel() = transfer.cancel()

    // The caller owns the application-wide transfer gate. Keep a good model readable while
    // its replacement downloads. A complete Flutter partial still needs checking and renaming.
    suspend fun install(items: List<EngineAsset>, replace: Boolean, guard: () -> Unit, progress: (Long) -> Unit) {
        val missing = items.sumOf { it.file.size } - if (replace) 0L else present(items)
        val free = root.usableSpace
        val needed = missing + 100L * 1024 * 1024
        if (missing > 0 && free in 1 until needed) throw VoiceSpaceShort(needed)
        if (!mirrored(items)) return // Let the matching engine version fetch its own assets.
        var before = 0L
        for (item in items) {
            guard()
            val file = item.file
            val target = path(item, replace)
            if (!transfer.verify(file, target)) {
                check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                val part = path(item, replace, partial = true)
                if (part.length() > file.size) check(part.delete())
                progress(before + part.length())
                if (part.length() < file.size) {
                    transfer.fetch(file, part, listOf(checkNotNull(mirror(item))), guard) { progress(before + it) }
                }
                guard()
                if (!transfer.verify(file, part)) {
                    check(part.delete())
                    throw VoiceDigestMismatch()
                }
                guard()
                publish(item, replace, partial = true)
            }
            before += file.size
            progress(before)
        }
        if (replace) {
            guard()
            check(assets() == items)
            for (item in items) publish(item, staged = true, partial = false)
        }
    }

    private fun publish(item: EngineAsset, staged: Boolean, partial: Boolean) {
        val destination = path(item, staged && partial)
        val folder = destination.parentFile!!
        check(folder.isDirectory || folder.mkdirs())
        Files.move(path(item, staged, partial).toPath(), destination.toPath(),
            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
