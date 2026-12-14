package io.github.kouzakiumi.dsh_pocket.runtime

import android.app.Application
import android.content.Context
import android.os.Process
import android.provider.Settings
import android.system.Os
import android.util.Log
import io.github.kouzakiumi.dsh_pocket.BuildConfig
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import kotlin.concurrent.thread

/** Selected only by the personal release manifest, before providers, services or Flutter start. */
class DshRootApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        try {
            GuestTmpGeneration.ensure(base)
        } catch (e: Exception) {
            // Keep Settings and runtime repair available. Both guest entry points retry
            // selection and surface any persistent error before using the guest.
            Log.w("DshRuntime", "Guest /tmp preparation deferred", e)
        }
    }
}

internal object GuestTmpGeneration {
    private const val PREFIX = "var/tmp/dsh-go-boots/boot-"
    private val generation = Regex("var/tmp/dsh-go-boots/boot-(0|[1-9][0-9]*)")

    private fun attributes(path: Path): BasicFileAttributes? = try {
        Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    } catch (_: NoSuchFileException) {
        null
    }

    private fun owned(path: Path) = Os.lstat(path.toString()).st_uid == Process.myUid()

    private fun ownedDirectory(path: Path) {
        require(attributes(path)?.isDirectory == true && owned(path)) {
            "Unexpected guest /tmp directory: ${path.fileName}"
        }
    }

    private fun empty(path: Path) = Files.newDirectoryStream(path).use { !it.iterator().hasNext() }

    // FileChannel.lock and the KernelSU hook's Python lockf share a POSIX record lock.
    // The object monitor also serializes calls within this JVM.
    @Synchronized
    fun ensure(context: Context) {
        if (!BuildConfig.ROOT_RELEASE || BuildConfig.DEBUG) return
        val runtime = context.filesDir.toPath().resolve("runtime")
        if (!Files.isRegularFile(runtime.resolve("rootfs.version"), NOFOLLOW_LINKS)) return
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT)
        require(boot >= 0) { "Invalid Android boot count" }
        val root = runtime.resolve("rootfs")
        val lock = runtime.resolve("tmp-generation.lock")
        FileChannel.open(lock, CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
            channel.lock().use {
                if (!Files.isRegularFile(runtime.resolve("rootfs.version"), NOFOLLOW_LINKS)) return
                val previous = select(root, boot) ?: return
                // The guardian owns Root cleanup. In ordinary mode move only the generation
                // this app just replaced out of the guest before releasing the shared lock.
                if (RuntimeController.personalRootEnabled(context)) return
                try {
                    val retired = detachPrevious(root, previous, boot, context.cacheDir.toPath(), ::owned) ?: return
                    thread(name = "guest-tmp-cleanup", isDaemon = true) {
                        try {
                            retired.toFile().deleteRecursivelySafely()
                            if (Files.exists(retired, NOFOLLOW_LINKS)) Log.w("DshRuntime", "Guest /tmp cleanup incomplete")
                        } catch (e: Exception) {
                            Log.w("DshRuntime", "Guest /tmp cleanup failed", e)
                        }
                    }
                } catch (e: Exception) {
                    Log.w("DshRuntime", "Guest /tmp retirement skipped", e)
                }
            }
        }
    }

    internal fun detachPrevious(
        root: Path, previous: Int, boot: Int, cache: Path, isOwner: (Path) -> Boolean,
    ): Path? {
        if (previous !in 0 until boot) return null
        val old = root.resolve(PREFIX + previous)
        if (old.parent.toRealPath() != root.toRealPath().resolve("var/tmp/dsh-go-boots")) return null
        val expected = attributes(old) ?: return null
        if (!expected.isDirectory || expected.fileKey() == null || !isOwner(old)) return null
        val retired = cache.resolve("guest-tmp-" + UUID.randomUUID())
        Files.move(old, retired, ATOMIC_MOVE)
        val moved = attributes(retired)
        return retired.takeIf { moved?.isDirectory == true && moved.fileKey() == expected.fileKey() }
    }

    private fun select(root: Path, boot: Int): Int? {
        ownedDirectory(root)
        val varDir = root.resolve("var")
        val varTmp = varDir.resolve("tmp")
        require(attributes(varDir)?.isDirectory == true && attributes(varTmp)?.isDirectory == true) {
            "Guest /var/tmp unavailable"
        }
        val store = varTmp.resolve("dsh-go-boots")
        try {
            Files.createDirectory(store)
        } catch (_: FileAlreadyExistsException) {
            // Another selector (or a previous boot) created it; verify below.
        }
        ownedDirectory(store)
        val tmp = root.resolve("tmp")
        val target = Paths.get(PREFIX + boot)
        val current = root.resolve(target)
        val previous = attributes(tmp)
        var previousBoot: Int? = null
        if (previous?.isSymbolicLink == true) {
            val raw = Files.readSymbolicLink(tmp).toString()
            val number = generation.matchEntire(raw)?.groupValues?.get(1)?.toIntOrNull()
            require(number != null && number <= boot) { "Unrecognized guest /tmp link or boot counter" }
            if (raw == target.toString()) {
                ownedDirectory(current)
                return null
            }
            previousBoot = number
        } else {
            require(previous == null || previous.isDirectory) { "Guest /tmp is not a directory" }
        }

        if (previous?.isDirectory == true) {
            ownedDirectory(tmp)
            if (attributes(current) != null) {
                ownedDirectory(current)
                when {
                    empty(tmp) -> Files.delete(tmp)
                    empty(current) -> Files.delete(current)
                    else -> error("Two populated guest /tmp directories need attention")
                }
            }
            if (attributes(tmp) != null) Files.move(tmp, current, ATOMIC_MOVE)
        }
        if (attributes(current) == null) Files.createDirectory(current)
        ownedDirectory(current)
        Os.chmod(current.toString(), 1023) // 01777
        syncDirectory(store.toFile())
        val pending = root.resolve(".dsh-tmp-link-" + UUID.randomUUID())
        Files.createSymbolicLink(pending, target)
        try {
            Files.move(pending, tmp, ATOMIC_MOVE)
            syncDirectory(root.toFile())
        } finally {
            Files.deleteIfExists(pending)
        }
        return previousBoot
    }
}
