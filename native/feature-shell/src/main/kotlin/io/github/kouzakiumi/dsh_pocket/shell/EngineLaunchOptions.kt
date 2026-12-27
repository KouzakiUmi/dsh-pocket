package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.file.Files

/** Implemented by the local runtime owner only. Neither a remote RPC nor a URL can select a launch method. */
interface EngineLaunchHost : ManagedEngineHost {
    fun launchOptions(): EngineLaunchOptions
    fun changeLaunch(expected: EngineLaunchOptions, method: LaunchMethod, enabled: Boolean): EngineLaunchOptions
}

enum class LaunchMethod { Root, Direct, Tawc }

/** Only the preference bits and a known launch method leave the controller. */
data class EngineLaunchOptions(
    val engine: EngineReport,
    val root: Boolean,
    val direct: Boolean,
    val tawc: Boolean,
    val directAvailable: Boolean,
    val tawcAvailable: Boolean,
    val actual: String?,
    val selected: String?,
    val failed: Boolean,
    val fallback: String?,
) {
    companion object {
        private val modes = setOf("direct", "direct-chroot", "proot", "tawcroot")
        private fun mode(raw: Any?) = (raw as? String)?.takeIf { it in modes }

        fun from(snapshot: Map<String, Any?>): EngineLaunchOptions {
            val reason = snapshot["directEngineFallbackReason"] as? String
            return EngineLaunchOptions(
                EngineReport.from(snapshot),
                snapshot["personalRootEnabled"] == true, snapshot["directEngineEnabled"] == true,
                snapshot["tawcEngineEnabled"] == true, snapshot["directEngineAvailable"] == true,
                snapshot["tawcEngineAvailable"] == true, mode(snapshot["currentExecutionMode"]),
                mode(snapshot["launchSelectedMode"]), snapshot["launchFailureReason"] != null,
                when (reason) {
                    null, "safeRecovery", "directFailed", "tawcrootFailed" -> reason
                    else -> if (reason.startsWith("tawcroot")) "tawcroot" else "compatible"
                },
            )
        }
    }

    val stopped get() = engine.rootProgress == null && engine.phase in setOf("notInstalled", "installed", "error")
    val returnCompatible get() = !root && direct && selected == "direct" && failed

    fun checked(method: LaunchMethod): Boolean = when (method) {
        LaunchMethod.Root -> root
        LaunchMethod.Direct -> direct
        LaunchMethod.Tawc -> tawc
    }

    fun canChange(method: LaunchMethod): Boolean = stopped && !engine.maintenance && when (method) {
        LaunchMethod.Root -> true
        LaunchMethod.Direct -> !root && (directAvailable || direct)
        LaunchMethod.Tawc -> !root && (tawcAvailable || tawc)
    }

    internal fun hint(s: L10n, method: LaunchMethod): String = with(s) {
        when (method) {
            LaunchMethod.Root -> when {
                engine.safe -> phoneDirectSafeHint
                !stopped -> phoneDirectStopFirst
                else -> phonePersonalRootHint
            }
            LaunchMethod.Direct -> when {
                root -> phonePersonalRootConfirm
                !directAvailable -> phoneDirectNeedsRuntime
                !direct && fallback == "directFailed" -> phoneDirectFailedHint
                !tawc && fallback == "compatible" -> phoneDirectCompatibleHint
                !stopped -> phoneDirectStopFirst
                engine.safe -> phoneDirectSafeHint
                else -> phoneDirectHint
            }
            LaunchMethod.Tawc -> when {
                !tawcAvailable -> phoneTawcUnavailable
                !tawc && fallback == "tawcrootFailed" -> phoneTawcFailedHint
                tawc && fallback != null && fallback != "safeRecovery" -> phoneDirectCompatibleHint
                !stopped -> phoneDirectStopFirst
                engine.safe -> phoneDirectSafeHint
                else -> phoneTawcHint
            }
        }
    }
}

/** Export only the app-owned asset. No installer, runtime write or Root grant participates. */
internal suspend fun exportGuardian(
    cache: File, open: () -> InputStream, publish: suspend (File) -> String,
): String? {
    val asset = try { open() } catch (_: FileNotFoundException) { return null }
    return asset.use { source ->
        val directory = Files.createTempDirectory(cache.toPath(), "guardian-").toFile()
        val file = File(directory, "dsh-pocket-guardian.zip")
        try {
            if (file.outputStream().use { source.copyTo(it) } == 0L) null else publish(file)
        } finally {
            file.delete()
            directory.delete()
        }
    }
}
