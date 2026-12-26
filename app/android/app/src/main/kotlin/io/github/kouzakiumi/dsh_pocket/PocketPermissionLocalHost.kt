package io.github.kouzakiumi.dsh_pocket

import android.content.Context
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.runtime.LastKnownGood
import io.github.kouzakiumi.dsh_pocket.runtime.PhoneStorage
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController
import io.github.kouzakiumi.dsh_pocket.runtime.SafeMode
import io.github.kouzakiumi.dsh_pocket.settings.PermissionDevice
import io.github.kouzakiumi.dsh_pocket.settings.PermissionLocalHost
import io.github.kouzakiumi.dsh_pocket.settings.permissionPatchVersion
import io.github.kouzakiumi.dsh_pocket.settings.withoutAutoDefaultPreset
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Created only by the managed phone shell. No endpoint, profile path or runtime
 * credential may come from the remote catalog. All operations run off the UI thread. */
internal class PocketPermissionLocalHost(context: Context) : PermissionLocalHost {
    private val app = context.applicationContext
    private val preferences = FlutterSharedPrefsStore(app)
    private val controller by lazy { RuntimeController.get(app).also { it.awaitInitialProbe() } }
    private val owner by lazy {
        checkNotNull(controller.withRunningEngine { _, _, current -> current })
    }

    private fun guard(current: () -> Boolean) {
        check(current() && owner() && !controller.rootMaintenanceBlocksRuntime())
    }

    private fun normal() = controller.statusSnapshot()["mode"] == "normal"

    private fun profile(): File {
        val root = File(app.filesDir.canonicalFile, "runtime/rootfs")
        val file = File(LastKnownGood.webDir(root), "cordis.patch.yml")
        check(file.absoluteFile == file.canonicalFile)
        return file
    }

    private fun readPatch(file: File): String? {
        if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return null
        val limit = 512 * 1024
        if (file.length() !in 1L..limit.toLong()) return null
        val data = ByteArray(limit + 1)
        var size = 0
        Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { source ->
            while (size < data.size) {
                val read = source.read(data, size, data.size - size)
                if (read < 0) break
                check(read != 0)
                size += read
            }
        }
        return if (size <= limit) data.decodeToString(0, size, throwOnInvalidSequence = true) else null
    }

    override fun read(): PermissionDevice {
        guard { true }
        val normal = normal()
        val version = if (normal) runCatching {
            val raw = readPatch(profile()) ?: return@runCatching null
            if ("defaultPreset" in raw && "auto" in raw && withoutAutoDefaultPreset(raw) != null) {
                permissionPatchVersion(raw)
            } else null
        }.getOrNull() else null
        guard { true }
        return PermissionDevice(
            phoneStorage = preferences.boolean("phone_storage") == true,
            granted = PhoneStorage.isGranted(app),
            legacyOverride = normal && preferences.boolean("auto_approve_commands") == true,
            repairVersion = version,
        )
    }

    override fun canOpenAllFilesSettings(): Boolean {
        val status = PhoneStorage.status(app)
        return owner() && status["permission"] == true && status["legacy"] == false &&
            status["granted"] == false && PhoneStorage.allFilesAccessIntent(app) != null
    }

    override fun setStorage(enabled: Boolean, current: () -> Boolean) {
        synchronized(controller) {
            guard(current)
            check(!enabled || PhoneStorage.isGranted(app))
            check(preferences.putBoolean("phone_storage", enabled))
        }
    }

    override fun clearLegacyOverride(current: () -> Boolean) {
        synchronized(controller) {
            guard(current)
            check(normal() && preferences.putBoolean("auto_approve_commands", false))
        }
    }

    override fun repair(version: String, current: () -> Boolean) {
        guard(current)
        val file = profile()
        check(normal())
        LastKnownGood.withLock(file, "Profile is busy") {
            guard(current)
            val raw = checkNotNull(readPatch(profile()))
            check(permissionPatchVersion(raw) == version)
            val repaired = checkNotNull(withoutAutoDefaultPreset(raw))
            synchronized(controller) {
                guard(current)
                check(normal() && raw == readPatch(profile()))
                SafeMode.writeAtomic(file, repaired)
                check(readPatch(profile()) == repaired)
            }
        }
    }
}
