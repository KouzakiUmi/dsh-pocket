package io.github.kouzakiumi.dsh_pocket.diagnostics

import android.content.Context
import java.io.File

/** Persists content-free Java crash metadata, then preserves normal process death. */
internal object CrashEvidence {
    private const val MAX_STACK_LINES = 6
    private const val MAX_LINE_LENGTH = 160
    private val sourceFile = Regex("[A-Za-z0-9_.-]{1,120}\\.(?:kt|java)")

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

    internal fun stackLocations(stack: Sequence<StackTraceElement>): String =
        stack.asSequence()
            .filter { frame ->
                val name = frame.className
                name.startsWith("io.github.kouzakiumi.dsh_pocket.") || name.startsWith("androidx.compose.")
            }
            .mapNotNull { frame ->
                val file = frame.fileName ?: return@mapNotNull null
                if (frame.lineNumber < 0 || file.length > 120 || frame.className.length > 120) return@mapNotNull null
                if (!sourceFile.matches(file)) return@mapNotNull null
                "${frame.className}($file:${frame.lineNumber})".takeIf { it.length <= MAX_LINE_LENGTH }
            }
            .distinct()
            .take(MAX_STACK_LINES)
            .joinToString("\n")
}
