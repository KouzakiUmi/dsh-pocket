package io.github.kouzakiumi.dsh_pocket

import android.system.Os
import io.github.kouzakiumi.dsh_pocket.files.saf.*
import io.github.kouzakiumi.dsh_pocket.settings.share.*
import java.io.File
import java.util.UUID

/** Only the managed guest has skill file access. All paths are pinned under that guest. */
internal class PocketProfileSkills(private val root: File) {
    private val fs = OsSafPosix(root)
    private val base = File(root, "root/.dsh/skills")
    private val shared = File(root, "root/.agents/skills")
    private val backups = File(root, "root/.dsh/backups")

    private data class Tree(val flat: Boolean, val stamps: Map<String, SafStat>, val files: Map<String, String>)

    private fun regular(file: File): SafStat {
        val stat = checkNotNull(fs.lstat(file))
        check(stat.kind == SafNodeKind.REGULAR && stat.size in 0L..65536L)
        val raw = Os.lstat(file.path)
        check(raw.st_dev == stat.device && raw.st_ino == stat.inode && raw.st_nlink.toLong() == 1L)
        return stat
    }

    private fun text(file: File, stat: SafStat): String {
        val bytes = fs.openRegular(file, SafOpenMode.READ, stat).use { it.prefix(stat.size.toInt() + 1) }
        check(bytes.size.toLong() == stat.size && regular(file) == stat)
        return bytes.decodeToString(throwOnInvalidSequence = true).also { require('\u0000' !in it) }
    }

    /** Read everything that a replacement would move. Reject ambiguous names, links and hidden extras. */
    private fun read(parent: File, name: String): Tree? {
        require(validSharedSkillName(name))
        val dir = File(parent, name)
        val flat = File(parent, "$name.md")
        val folder = fs.lstat(dir)
        if (fs.lstat(flat) != null) {
            check(folder == null)
            val stat = regular(flat)
            return Tree(true, mapOf("SKILL.md" to stat), mapOf("SKILL.md" to text(flat, stat)))
        }
        if (folder == null) return null
        val stamps = linkedMapOf("" to folder)
        val files = linkedMapOf<String, String>()
        fun visit(path: File, prefix: String) {
            val children = fs.list(path)
            check(children.size <= 48)
            for (child in children) {
                val relative = prefix + child
                check(stamps.size <= 48 && validSharedSkillPath(relative))
                val next = File(path, child)
                val stat = checkNotNull(fs.lstat(next))
                stamps[relative] = stat
                if (stat.kind == SafNodeKind.DIRECTORY) {
                    check(relative.count { it == '/' } < 3)
                    visit(next, "$relative/")
                } else {
                    check(files.size < 12 && regular(next) == stat)
                    files[relative] = text(next, stat)
                }
            }
        }
        check(folder.kind == SafNodeKind.DIRECTORY)
        visit(dir, "")
        check(fs.lstat(dir) == folder && "SKILL.md" in files)
        return Tree(false, stamps, files)
    }

    fun list(guard: () -> Unit): List<ProfileSkill> {
        val out = linkedMapOf<String, ProfileSkill>()
        for (parent in listOf(base, shared)) {
            guard()
            if (fs.lstat(parent)?.kind != SafNodeKind.DIRECTORY) continue
            for (entry in fs.list(parent).sorted()) {
                guard()
                if (out.size == 32) break
                val name = if (entry.endsWith(".md") && fs.lstat(File(parent, entry))?.kind == SafNodeKind.REGULAR)
                    entry.dropLast(3) else entry
                if (name in out || !validSharedSkillName(name)) continue
                val tree = try { read(parent, name) } catch (_: Exception) { null } ?: continue
                val skill = ProfileSkill(name, tree.files)
                if (skill.shareable) out[name] = skill
            }
        }
        guard()
        return out.values.toList()
    }

    private fun directory(dir: File) {
        if (fs.lstat(dir) == null) fs.mkdir(dir, 0x1c0)
        check(fs.lstat(dir)?.kind == SafNodeKind.DIRECTORY)
    }

    private fun stage(parent: File, skill: ProfileSkill, guard: () -> Unit): Tree {
        val folder = File(parent, skill.name)
        fs.mkdir(folder, 0x1c0)
        for ((relative, value) in skill.files) {
            guard()
            var target = folder
            for (segment in relative.split('/').dropLast(1)) {
                target = File(target, segment)
                directory(target)
            }
            val file = File(target, relative.substringAfterLast('/'))
            fs.createFile(file, 0x180)
            val bytes = value.encodeToByteArray(throwOnInvalidSequence = true)
            val stat = regular(file)
            check(stat.size == 0L)
            fs.openRegular(file, SafOpenMode.WRITE, stat).use { out ->
                if (bytes.isNotEmpty()) check(out.writeAt(0, bytes, bytes.size) == bytes.size)
                out.flush()
            }
        }
        return checkNotNull(read(parent, skill.name)).also { check(it.files == skill.files) }
    }

    fun review(skill: ProfileSkill, mutex: Any, guard: (() -> Boolean) -> Unit, current: () -> Boolean): SkillProposal {
        guard(current)
        check(skill.shareable)
        val name = skill.name
        val before = read(base, name)
        guard(current)
        return SkillProposal(before?.files == skill.files, before != null) { owner ->
            synchronized(mutex) {
                guard(owner)
                check(before?.files != skill.files && read(base, name) == before)
                directory(base)
                directory(backups)
                val backup = File(backups, "share-import-${System.currentTimeMillis()}-${UUID.randomUUID()}")
                fs.mkdir(backup, 0x1c0)
                val staging = File(backup, ".pending")
                fs.mkdir(staging, 0x1c0)
                val next = stage(staging, skill) { guard(owner) }
                fun move(from: File, to: File, expected: Tree) {
                    val leaf = if (expected.flat) "$name.md" else name
                    check(read(from, name) == expected && read(to, name) == null)
                    fs.rename(File(from, leaf), File(to, leaf), replace = false)
                }
                profileSwap({ guard(owner) }, before?.let { { move(base, backup, it) } },
                    { move(staging, base, next) }, { check(read(base, name) == next) },
                    { move(base, staging, next) }, { move(backup, base, requireNotNull(before)) })
                SkillUndo { live ->
                    synchronized(mutex) {
                        guard(live)
                        check(read(base, name) == next && read(backup, name) == before)
                        profileSwap({ guard(live) }, { move(base, staging, next) },
                            before?.let { { move(backup, base, it) } }, { check(read(base, name) == before) },
                            { move(base, backup, requireNotNull(before)) }, { move(staging, base, next) })
                    }
                }
            }
        }
    }
}
