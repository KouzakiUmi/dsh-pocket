package io.github.kouzakiumi.dsh_pocket.diagnostics

import android.content.Context
import java.io.File

/** Persists content-free Java crash metadata, then preserves normal process death. */
internal object CrashEvidence {
    private const val MAX_STACK_LINES = 6
    private const val APP_PREFIX = "io.github.kouzakiumi.dsh_pocket."

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appContext = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching {
                    EvidenceStore(File(appContext.noBackupFilesDir, "diagnostic-evidence")).append(
                        "appErrors",
                        mapOf(
                            "source" to "platform",
                            "errorType" to errorType(error.javaClass.name),
                            "stack" to stackLocations(error.stackTrace.asSequence()),
                        ),
                    )
                }
                previous?.uncaughtException(thread, error) ?: throw error
            }
            installed = true
        }
    }

    internal fun errorType(className: String?): String {
        val simple = className?.substringAfterLast('.')?.takeIf { it.length <= 32 }
        return simple?.takeIf { it in EvidenceStore.ERROR_TYPES } ?: "OtherError"
    }

    internal fun stackLocations(stack: Sequence<StackTraceElement>): String {
        val lines = ArrayList<String>(MAX_STACK_LINES)
        var hasAppFrame = false
        for (frame in stack) {
            val name = frame.className
            val app = name.startsWith(APP_PREFIX)
            if (!app && (lines.size == MAX_STACK_LINES || !name.startsWith("androidx.compose."))) continue
            val file = frame.fileName ?: continue
            if (file.length > 120 || name.length > 120 || frame.lineNumber < 0) continue
            val line = "$name($file:${frame.lineNumber})"
            if (!EvidenceStore.allowsLocation(line) || line in lines) continue
            // A long Compose prelude would otherwise hide the first app location.
            // Keep six framework frames if there is no valid app frame at all.
            if (lines.size == MAX_STACK_LINES) {
                lines[lines.lastIndex] = line
                break
            }
            lines.add(line)
            if (app) hasAppFrame = true
            if (lines.size == MAX_STACK_LINES && hasAppFrame) break
        }
        return lines.joinToString("\n")
    }
}
