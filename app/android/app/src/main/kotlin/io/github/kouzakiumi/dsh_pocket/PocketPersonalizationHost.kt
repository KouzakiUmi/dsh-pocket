package io.github.kouzakiumi.dsh_pocket

import android.content.Context
import android.system.Os
import io.github.kouzakiumi.dsh_pocket.files.GuestFiles
import io.github.kouzakiumi.dsh_pocket.files.saf.OsSafPosix
import io.github.kouzakiumi.dsh_pocket.files.saf.SafNodeKind
import io.github.kouzakiumi.dsh_pocket.files.saf.SafOpenMode
import io.github.kouzakiumi.dsh_pocket.files.saf.SafStat
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController
import io.github.kouzakiumi.dsh_pocket.runtime.LastKnownGood
import io.github.kouzakiumi.dsh_pocket.settings.PersonalizationHost
import io.github.kouzakiumi.dsh_pocket.settings.ReplyPreferences
import io.github.kouzakiumi.dsh_pocket.settings.share.ProfileSkill
import io.github.kouzakiumi.dsh_pocket.settings.share.ProfileSkillStore
import io.github.kouzakiumi.dsh_pocket.settings.requireReplyText
import java.io.File
import java.util.UUID

/** One instance per managed login. The UI and imported files cannot supply a path or engine token. */
internal class PocketPersonalizationHost(context: Context) : PersonalizationHost, ProfileSkillStore {
    private val app = context.applicationContext
    private val root = GuestFiles.rootfs(app)
    private val fs = OsSafPosix(root)
    private val skillFiles = PocketProfileSkills(root)
    private val home = File(root, "root")
    private val shared = File(home, ".agents")
    private val prefs = File(shared, "AGENTS.md")
    private val controller by lazy { RuntimeController.get(app).also { it.awaitInitialProbe() } }
    private val owns by lazy { checkNotNull(controller.withRunningEngine { _, _, current -> current }) }

    private fun guard(current: () -> Boolean) {
        check(current() && owns() && !controller.rootMaintenanceBlocksRuntime() &&
            controller.statusSnapshot()["mode"] == "normal")
    }

    // OsSafPosix pins each ancestor and opens only the verified leaf inode. Refuse hard-linked
    // aliases, too: an unrelated file's contents cannot become a shareable preference.
    private fun regular(file: File): SafStat? {
        val stat = fs.lstat(file) ?: return null
        check(stat.kind == SafNodeKind.REGULAR)
        val raw = Os.lstat(file.path)
        check(raw.st_dev == stat.device && raw.st_ino == stat.inode && raw.st_nlink.toLong() == 1L)
        return stat
    }

    private fun readFile(file: File): ReplyPreferences {
        val stat = regular(file) ?: return ReplyPreferences(null, null)
        check(stat.size in 0L..(4L * 1024 * 1024))
        val bytes = fs.openRegular(file, SafOpenMode.READ, stat).use { it.prefix(stat.size.toInt() + 1) }
        check(bytes.size.toLong() == stat.size && regular(file) == stat)
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        requireReplyText(text)
        return ReplyPreferences(text, "${stat.device}:${stat.inode}:${stat.modifiedAtMs}")
    }

    override fun skills(current: () -> Boolean) = skillFiles.list { guard(current) }
    override fun review(skill: ProfileSkill, current: () -> Boolean) =
        skillFiles.review(skill, controller, ::guard, current)

    override fun checkpoint(current: () -> Boolean) = synchronized(controller) {
        guard(current)
        val snapshot = checkNotNull(LastKnownGood.read(root))
        guard(current)
        LastKnownGood.save(File(app.filesDir, "runtime/lkg/lkg.json"), snapshot, System.currentTimeMillis())
    }

    override fun read(current: () -> Boolean): ReplyPreferences {
        guard(current)
        val result = readFile(prefs)
        guard(current)
        return result
    }

    private fun directory(dir: File) {
        if (fs.lstat(dir) == null) fs.mkdir(dir, 0x1c0) // 0700
        check(fs.lstat(dir)?.kind == SafNodeKind.DIRECTORY)
    }

    private fun writeNew(file: File, text: String) {
        val bytes = text.encodeToByteArray(throwOnInvalidSequence = true)
        fs.createFile(file, 0x180) // 0600, exclusive
        val stat = checkNotNull(regular(file))
        check(stat.size == 0L)
        fs.openRegular(file, SafOpenMode.WRITE, stat).use { out ->
            if (bytes.isNotEmpty()) check(out.writeAt(0, bytes, bytes.size) == bytes.size)
            out.flush()
        }
        check(readFile(file).text == text)
    }

    override fun save(
        expected: ReplyPreferences, text: String, importing: Boolean, current: () -> Boolean,
    ): ReplyPreferences {
        guard(current)
        requireReplyText(text)
        val next = text.takeUnless { it.isBlank() }
        return synchronized(controller) {
            expected.verify(read(current))
            val previous = expected.text
            if (previous == next) return@synchronized expected
            if (importing && previous != null) {
                val backups = File(home, ".dsh/backups")
                directory(backups)
                val backup = File(backups, "share-import-${System.currentTimeMillis()}-${UUID.randomUUID()}")
                fs.mkdir(backup, 0x1c0)
                writeNew(File(backup, "AGENTS.md"), previous)
            }
            if (next == null) {
                expected.verify(read(current))
                fs.unlink(prefs)
            } else {
                directory(shared)
                val temp = File(shared, ".AGENTS.md-${UUID.randomUUID()}.tmp")
                try {
                    writeNew(temp, next)
                    expected.verify(read(current))
                    fs.rename(temp, prefs, replace = previous != null)
                } finally {
                    runCatching { if (regular(temp) != null) fs.unlink(temp) }
                }
            }
            read(current).also { check(it.text == next) }
        }
    }
}
