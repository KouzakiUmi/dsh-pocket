package io.github.kouzakiumi.dsh_pocket.shell

import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal const val POCKET_REPO = "KouzakiUmi/dsh-pocket"
internal const val RELEASES = "https://github.com/$POCKET_REPO/releases"
private val tagFormat = Regex("""v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\+([1-9][0-9]*)""")
private val digestFormat = Regex("[0-9a-fA-F]{64}")

internal fun validReleaseTag(value: String) = tagFormat.matches(value)

internal data class UpdateAsset(val name: String, val digest: String, val size: Long)

internal data class PocketRelease(
    val tag: String, val version: String, val code: Long, val notes: String, val apk: UpdateAsset,
) {
    fun newer(name: String, build: Long): Boolean {
        val installed = name.split('-').first().split('.').map { it.toIntOrNull() ?: return false }
        if (installed.size != 3) return false
        val next = version.split('.').map(String::toInt)
        val change = next.indices.firstOrNull { next[it] != installed[it] }
        return if (change == null) code > build else next[change] > installed[change]
    }

    /** A sidecar can only reduce the download size. It never chooses a new release or APK. */
    fun patches(data: JSONObject): Map<String, UpdateAsset> {
        require(data.opt("schema") == 1 && data.opt("tag") == tag && data.hex("sha256") == apk.digest)
        val entries = data.getJSONArray("patches")
        require(entries.length() in 1..8)
        return buildMap {
            repeat(entries.length()) {
                val row = entries.getJSONObject(it)
                val base = row.hex("from")
                val file = "dsh-pocket-from-$base-arm64.dshdelta"
                require(row.opt("name") == file && !containsKey(base))
                val size = row.size()
                require(size * 5 < apk.size * 3)
                put(base, UpdateAsset(file, row.hex("sha256"), size))
            }
        }
    }

    companion object {
        fun parse(data: JSONObject): PocketRelease {
            require(data.opt("draft") == false && data.opt("prerelease") == false)
            val tag = data.getString("tag_name")
            val parts = requireNotNull(tagFormat.matchEntire(tag)).groupValues
            parts.slice(1..3).forEach { it.toInt() }
            val version = tag.substringAfter('v').substringBefore('+')
            val name = "dsh-pocket-$version-arm64.apk"
            val entries = data.getJSONArray("assets")
            require(entries.length() == 1)
            val row = entries.getJSONObject(0)
            val url = "$RELEASES/download/$tag/$name"
            val published = row.opt("browser_download_url")
            require(row.opt("name") == name && (published == url || published == url.replace("+", "%2B")))
            val digest = row.getString("digest")
            require(digest.startsWith("sha256:") && digestFormat.matches(digest.substring(7)))
            val asset = UpdateAsset(name, digest.substring(7).lowercase(), row.size())
            return PocketRelease(tag, version, parts[4].toLong(), (data.opt("body") as? String).orEmpty().trim(), asset)
        }

        private fun JSONObject.size(): Long {
            val number = get("size")
            require(number is Int || number is Long)
            return (number as Number).toLong().also { require(it in 1..Int.MAX_VALUE.toLong()) }
        }

        private fun JSONObject.hex(field: String) = getString(field).also { require(digestFormat.matches(it)) }.lowercase()
    }
}

private fun ByteArray.hexString() = joinToString("") { "%02x".format(it) }

internal suspend fun File.updateDigest(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { source ->
        val buffer = ByteArray(65536)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = source.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().hexString()
}

/** Reads the repository's DSHDLT01 format with bounded memory. Never edits the installed APK. */
internal suspend fun rebuildApk(base: File, from: String, delta: File, output: File, target: UpdateAsset) {
    var verified = false
    try {
        DataInputStream(delta.inputStream().buffered(65536)).use { input ->
            fun read(size: Int) = ByteArray(size).also { input.readFully(it) }
            require(read(8).decodeToString() == "DSHDLT01" && read(32).hexString() == from)
            require(read(32).hexString() == target.digest && input.readLong() == target.size)
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65536)
            var remaining = target.size
            RandomAccessFile(base, "r").use { installed ->
                output.outputStream().buffered().use { out ->
                    while (true) {
                        val op = input.readUnsignedByte()
                        if (op == 0) break
                        require(op == 1 || op == 2)
                        val offset = if (op == 1) input.readLong() else 0L
                        var length = input.readLong()
                        require(length in 1..remaining)
                        if (op == 1) {
                            require(offset >= 0 && offset <= installed.length() - length)
                            installed.seek(offset)
                        }
                        remaining -= length
                        while (length > 0) {
                            currentCoroutineContext().ensureActive()
                            val count = minOf(length, buffer.size.toLong()).toInt()
                            if (op == 1) installed.readFully(buffer, 0, count) else input.readFully(buffer, 0, count)
                            out.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            length -= count
                        }
                    }
                }
            }
            require(input.read() == -1 && remaining == 0L && digest.digest().hexString() == target.digest)
            verified = true
        }
    } finally {
        if (!verified) output.delete()
    }
}
