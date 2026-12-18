package io.github.kouzakiumi.dsh_pocket.runtime

import io.github.kouzakiumi.dsh_pocket.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption

/** One App-owned native root session. The inherited stdin pipe is its only stop channel. */
internal class PersonalRootSession private constructor(private val marker: File, val builder: ProcessBuilder) {
    @Volatile var cleanupConfirmed = false
        private set

    fun requestStop(process: Process) {
        // Never destroy the su wrapper: that is not proof its privileged workload stopped.
        try { process.outputStream.write("stop\n".toByteArray()); process.outputStream.flush() }
        finally { process.outputStream.close() }
    }

    fun exited(code: Int) {
        // The fixed shell exec could not run the native file: no native workload was started.
        if (code == 126 || code == 127) { cleanupConfirmed = marker.delete(); return }
        // Native code retires its own inode after cleanup, even if the App died meanwhile.
        // 70 can mean a failed workload with confirmed cleanup; 74 can be a pre-spawn refusal.
        // Neither code alone is proof: a held/unknown marker always blocks another owner.
        cleanupConfirmed = code in setOf(0, 70, 74) && Files.notExists(marker.toPath(), LinkOption.NOFOLLOW_LINKS)
    }

    fun notSpawned() { cleanupConfirmed = marker.delete() }

    companion object {
        const val EXECUTABLE = "/data/adb/dsh-pocket/root-session"
        private val lockPath = if (BuildConfig.APPLICATION_ID == "io.github.kouzakiumi.dsh_pocket.rootdev") {
            "/data/adb/dsh-pocket/rootdev-engine.lock"
        } else {
            "/data/adb/dsh-pocket/engine.lock"
        }
        private fun marker(runtimeDir: File) = File(runtimeDir, "personal-root-session.active")
        enum class MarkerState { PRESENT, ABSENT, UNKNOWN }
        fun markerState(runtimeDir: File): MarkerState = try {
            val path = marker(runtimeDir).toPath()
            when {
                Files.exists(path, LinkOption.NOFOLLOW_LINKS) -> MarkerState.PRESENT
                Files.notExists(path, LinkOption.NOFOLLOW_LINKS) -> MarkerState.ABSENT
                else -> MarkerState.UNKNOWN
            }
        } catch (_: SecurityException) { MarkerState.UNKNOWN }
        const val CLEANUP_REQUIRED = "root session cleanup requires review before starting or changing the runtime"
        fun requireIdle(runtimeDir: File) {
            // An I/O/permission error is not evidence that the previous owner released its marker.
            check(markerState(runtimeDir) == MarkerState.ABSENT) {
                CLEANUP_REQUIRED
            }
        }
        fun prepare(runtimeDir: File, rootfs: File, uid: Int, plan: DirectLaunch.Plan, dataRoot: File): PersonalRootSession {
            require(uid >= 10000) { "invalid App UID" }
            requireIdle(runtimeDir)
            PersonalRootPlan.renderScript(rootfs, plan) // Refuse secrets before creating any persistent marker.
            val marker = marker(runtimeDir)
            check(marker.createNewFile()) { "root session is already reserved" }
            try {
                check(marker.setReadable(false, false) && marker.setWritable(false, false) &&
                    marker.setReadable(true, true) && marker.setWritable(true, true)) { "cannot restrict root session marker" }
                FileOutputStream(marker).use { it.write("active\n".toByteArray()); it.fd.sync() }
                val script = PersonalRootPlan.writeScript(runtimeDir, rootfs, plan)
                fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
                // Root executes only this fixed, root-installed native program; never the App's
                // script. [dataRoot] lets the supervisor restore app_data_file labels for files
                // its own root context created during the session.
                val chroot = if (plan.chroot) " --chroot ${quote(rootfs.canonicalPath)}" +
                    (if (plan.chrootStorage) " --storage" else "") else ""
                val command = "exec $EXECUTABLE $uid ${quote(script.canonicalPath)} $lockPath --app-pipe ${quote(marker.canonicalPath)} ${quote(dataRoot.canonicalPath)}$chroot"
                val builder = ProcessBuilder("su", "-c", command).directory(runtimeDir)
                builder.environment().clear()
                builder.environment().putAll(mapOf("PATH" to "/system/bin:/system/xbin", "HOME" to "/"))
                return PersonalRootSession(marker, builder)
            } catch (error: Throwable) {
                marker.delete() // No process has been requested yet.
                throw error
            }
        }
    }
}
