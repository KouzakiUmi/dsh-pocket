package io.github.kouzakiumi.dsh_pocket.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import io.github.kouzakiumi.dsh_pocket.voice.VoiceDiagnostics
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeManifest
import io.github.kouzakiumi.dsh_pocket.update.ApkInstaller
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/** Read only from a worker. The rotating log already has the storage redaction policy applied. */
internal class AndroidDiagnostics(private val context: Context) {
    /** Intentionally excludes logs, the runtime manifest and speech service details. */
    fun analysisInfo() = mapOf(
        "app" to app(), "device" to device(), "evidence" to DiagnosticsEvidence.snapshot(context),
        "version" to io.github.kouzakiumi.dsh_pocket.BuildConfig.DIAGNOSTIC_APP_VERSION,
    )

    fun info() = mapOf(
        "app" to app(), "device" to device(), "manifest" to manifest(),
        "voice" to VoiceDiagnostics.snapshot(context), "evidence" to DiagnosticsEvidence.snapshot(context),
    )

    private fun app(): Map<String, Any?> {
        val pkg = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        return mapOf(
            "versionName" to pkg?.versionName,
            "versionCode" to pkg?.let { ApkInstaller.versionCodeOf(it) },
            // .../lib/arm64 or .../lib/x86_64: the ABI this APK was built for.
            "abi" to context.applicationInfo.nativeLibraryDir?.let { File(it).name },
        )
    }

    private fun device(): Map<String, Any?> {
        val memory = ActivityManager.MemoryInfo()
        runCatching { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory) }
        return mapOf(
            "manufacturer" to Build.MANUFACTURER,
            "brand" to Build.BRAND,
            "model" to Build.MODEL,
            "android" to Build.VERSION.RELEASE,
            "sdkInt" to Build.VERSION.SDK_INT,
            "abis" to Build.SUPPORTED_ABIS.toList(),
            "memoryMb" to memory.totalMem / MB,
            "freeStorageMb" to context.filesDir.usableSpace / MB,
            // Overlay and app sizes are read against the display metrics.
            "display" to display(),
        )
    }

    private fun display(): Map<String, Any?> {
        val metrics = context.resources.displayMetrics
        return mapOf(
            "widthPx" to metrics.widthPixels,
            "heightPx" to metrics.heightPixels,
            "density" to metrics.density,
            "densityDpi" to metrics.densityDpi,
            "fontScale" to context.resources.configuration.fontScale,
        )
    }

    private fun manifest(): Map<String, Any?> {
        val json = runCatching { RuntimeManifest.load(context).raw }.getOrNull() ?: return emptyMap()
        return manifestSummary(json)
    }

    fun engineLog(maxBytes: Int): List<String> {
        val dir = File(context.filesDir, "runtime/logs")
        val current = File(dir, "dsh.log")
        val rotated = File(dir, "dsh.log.1")
        val fromCurrent = tail(current, maxBytes)
        val room = maxBytes - fromCurrent.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 }
        val fromRotated = if (room > 1024) tail(rotated, room) else emptyList()
        return fromRotated + fromCurrent
    }

    companion object {
        private const val MB = 1024L * 1024L

        /** The manifest fields a bug report needs; checksums, notes and launch details left out. */
        fun manifestSummary(json: JSONObject): Map<String, Any?> {
            fun str(key: String) = json.optString(key).ifEmpty { null }
            fun long(key: String) = json.optLong(key, -1L).takeIf { it >= 0 }
            val entries = json.optJSONObject("entries")
            return mapOf(
                "runtimeVersion" to str("runtimeVersion"),
                "abi" to str("abi"),
                "dshVersion" to str("dshVersion"),
                "nodeVersion" to str("nodeVersion"),
                "pnpmVersion" to str("pnpmVersion"),
                "ubuntuVersion" to str("ubuntuVersion"),
                "prootVersion" to str("prootVersion"),
                "rootfsBytes" to long("rootfsBytes"),
                "uncompressedBytes" to long("uncompressedBytes"),
                "files" to entries?.optLong("file", -1L)?.takeIf { it >= 0 },
            ).filterValues { it != null }
        }

        /** The last whole lines of [file] within [maxBytes]; empty when it is missing. */
        fun tail(file: File, maxBytes: Int): List<String> {
            if (!file.isFile) return emptyList()
            return RandomAccessFile(file, "r").use { raf ->
                val length = raf.length()
                val start = (length - maxBytes).coerceAtLeast(0)
                val bytes = ByteArray((length - start).toInt())
                var cutFirstLine = false
                if (start > 0) {
                    raf.seek(start - 1)
                    cutFirstLine = raf.read() != '\n'.code
                }
                raf.seek(start)
                raf.readFully(bytes)
                val lines = String(bytes, Charsets.UTF_8).split('\n')
                // Drop only a clipped first line; an exact line boundary is complete.
                val whole = if (cutFirstLine) lines.drop(1) else lines
                whole.dropLastWhile { it.isEmpty() }
            }
        }
    }
}
