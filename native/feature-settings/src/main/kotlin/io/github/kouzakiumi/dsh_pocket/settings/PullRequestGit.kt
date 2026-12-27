package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.isAbsoluteHostDirectory
import java.net.URI
import kotlinx.serialization.json.*

/** Only the repository slug is retained. Remote URLs can contain credentials. */
internal class PullRepo private constructor(val owner: String, val name: String) {
    override fun toString() = "$owner/$name"
    override fun equals(other: Any?) = other is PullRepo &&
        owner.equals(other.owner, true) && name.equals(other.name, true)
    override fun hashCode() = toString().lowercase().hashCode()

    companion object {
        private val scp = Regex("""^(?:[^@/\s]+@)?([^:/\s]+):(?!/)(.+)$""")
        private val ownerPattern = Regex("""[A-Za-z0-9][A-Za-z0-9-]{0,38}""")
        private val namePattern = Regex("""[A-Za-z0-9._-]{1,100}""")

        fun fromPath(path: String): PullRepo? {
            val parts = path.split('/').filter(String::isNotEmpty)
            if (parts.size != 2 || !parts.first().matches(ownerPattern)) return null
            val name = parts.last().removeSuffix(".git")
            if (!name.matches(namePattern) || name == "." || name == "..") return null
            return PullRepo(parts.first(), name)
        }

        fun remote(url: String?): PullRepo? {
            val input = url?.trim()?.takeIf { it.length in 1..8192 } ?: return null
            val match = if ("://" !in input) scp.matchEntire(input) else null
            val (host, path) = if (match != null) match.destructured.let { (h, p) -> h to p } else {
                val uri = runCatching { URI(input) }.getOrNull() ?: return null
                if (uri.scheme?.lowercase() !in setOf("https", "http", "ssh", "git", "git+ssh")) return null
                (uri.host ?: return null) to (uri.rawPath ?: return null)
            }
            if (host.lowercase() !in setOf("github.com", "www.github.com", "ssh.github.com")) return null
            return fromPath(path)
        }
    }
}

internal data class WorkspaceGit(
    val branch: String, val head: PullRepo, val bases: List<PullRepo>, val sha: String?,
    val pinned: Pair<PullRepo, Long>?,
) {
    fun sameBranch(other: WorkspaceGit?) = other != null && copy(sha = other.sha) == other
}

/** Git uses the first fetch/push URL, the last branch setting, and the longest
 * repository-local insteadOf prefix once for an explicit push URL. No includes. */
private class PullGitConfig(text: String) {
    private val values = mutableMapOf<String, String>()
    private val aliases = linkedMapOf<String, MutableList<String>>()
    init {
        val header = Regex("""^\[\s*([A-Za-z0-9.-]+)(?:\s+"((?:[^"\\]|\\.)*)")?\s*]""")
        val entry = Regex("""^([A-Za-z][A-Za-z0-9-]*)\s*=\s*(.*)$""")
        var section = ""
        for (line in text.lineSequence()) {
            if (line.length > 8192) continue
            var rest = line.trim()
            if (rest.startsWith('[')) {
                val match = header.find(rest)
                if (match == null) { section = ""; continue }
                section = match.groupValues[1].lowercase() +
                    match.groups[2]?.value?.replace("\\\"", "\"")?.replace("\\\\", "\\")?.let { ".$it" }.orEmpty()
                rest = rest.drop(match.range.last + 1).trimStart()
            }
            if (section.isEmpty()) continue
            val (key, raw) = entry.matchEntire(rest)?.destructured ?: continue
            val name = key.lowercase()
            val value = if (raw.startsWith('"')) raw.drop(1).substringBefore('"')
                else raw.substringBefore('#').substringBefore(';').trim()
            if (section.startsWith("url.") && name == "insteadof") {
                aliases.getOrPut(section.drop(4)) { mutableListOf() }.add(value)
            }
            val field = "$section.$name"
            if (!section.startsWith("remote.") || !name.endsWith("url") || field !in values) values[field] = value
        }
    }

    private fun rewrite(url: String): String {
        var length = -1
        var target = url
        for ((base, prefixes) in aliases) for (prefix in prefixes) {
            if (prefix.length > length && url.startsWith(prefix)) {
                length = prefix.length
                target = base + url.drop(length)
            }
        }
        return target
    }

    fun resolve(branch: String): WorkspaceGit? {
        fun remote(name: String?, push: Boolean = false): PullRepo? {
            name ?: return null
            if (push) values["remote.$name.pushurl"]?.let { return PullRepo.remote(rewrite(it)) }
            return PullRepo.remote(values["remote.$name.url"]) ?: PullRepo.remote(name)
        }
        val track = values["branch.$branch.remote"]
        val tracking = remote(track)
        val merge = values["branch.$branch.merge"].orEmpty()
        val target = values["branch.$branch.pushremote"] ?: values["remote.pushdefault"]
            ?: track?.takeIf { merge == "refs/heads/$branch" } ?: "origin"
        val head = remote(target, push = true) ?: return null
        val bases = listOfNotNull(remote("upstream"), remote("origin"), tracking, head).distinct()
        val pin = Regex("""refs/pull/(\d+)/head""").matchEntire(merge)?.groupValues?.get(1)
            ?.toLongOrNull()?.takeIf { it > 0 && tracking != null }?.let { checkNotNull(tracking) to it }
        return WorkspaceGit(branch, head, bases, null, pin)
    }
}

private fun parentFolder(path: String): String? {
    val cut = path.lastIndexOfAny(charArrayOf('/', '\\'))
    if (cut < 0 || cut == path.lastIndex) return null
    return path.take(if (cut == 0 || cut == 2 && path[1] == ':') cut + 1 else cut)
}

private fun joinGitPath(dir: String, child: String) = if (dir.endsWith('/') || dir.endsWith('\\'))
    dir + child else "$dir/$child"

private fun gitLink(base: String, value: String): String? {
    if (value.length !in 1..4096 || value.any(Char::isISOControl) || "://" in value) return null
    return if (isAbsoluteHostDirectory(value)) value else joinGitPath(base, value)
}

private val branchRef = Regex("""refs/heads/(\S+)""")
private val objectId = Regex("""[0-9a-f]{40}(?:[0-9a-f]{24})?""")

internal suspend fun workspaceGit(cwd: String, read: suspend (String) -> String?): WorkspaceGit? {
    if (!isAbsoluteHostDirectory(cwd) || cwd.length > 4096 || cwd.any(Char::isISOControl)) return null
    var dir = cwd
    while (dir.length > 1 && (dir.endsWith('/') || dir.endsWith('\\')) && !(dir.length == 3 && dir[1] == ':')) {
        dir = dir.dropLast(1)
    }
    for (depth in 0 until 24) {
        var git = joinGitPath(dir, ".git")
        var common = git
        var head = read(joinGitPath(git, "HEAD"))
        if (head == null) {
            val link = read(git)
            if (link == null) {
                dir = parentFolder(dir) ?: return null
                continue
            }
            if (!link.startsWith("gitdir:")) return null
            git = gitLink(dir, link.drop(7).trim()) ?: return null
            head = read(joinGitPath(git, "HEAD")) ?: return null
            val shared = read(joinGitPath(git, "commondir"))?.trim()
            common = if (shared.isNullOrEmpty()) git else gitLink(git, shared) ?: return null
        }
        val ref = head.trim().takeIf { it.startsWith("ref:") }?.drop(4)?.trimStart()
        var branch = branchRef.matchEntire(ref.orEmpty())?.groupValues?.get(1)
        for (mode in listOf("rebase-merge", "rebase-apply")) {
            if (branch != null) break
            val name = read(joinGitPath(git, "$mode/head-name"))?.trim() ?: continue
            branch = branchRef.matchEntire(name)?.groupValues?.get(1)
        }
        // Neither a ref nor an alias may turn metadata discovery into an arbitrary file reader.
        if (branch == null || branch.length > 1024 || ".." in branch || '\\' in branch || ':' in branch ||
            branch.any(Char::isISOControl) || branch.split('/').any { it.isEmpty() || it.startsWith('.') }) return null
        val config = read(joinGitPath(common, "config")) ?: return null
        val checkout = PullGitConfig(config).resolve(branch) ?: return null
        val loose = read(joinGitPath(common, "refs/heads/$branch"))?.trim()
        val sha = loose?.takeIf { it.matches(objectId) } ?: read(joinGitPath(common, "packed-refs"))?.lineSequence()
            ?.map(String::trim)?.firstOrNull { it.endsWith(" refs/heads/$branch") && it.substringBefore(' ').matches(objectId) }
            ?.substringBefore(' ')
        return checkout.copy(sha = sha)
    }
    return null
}

/** These reads are limited to checkout metadata. The file browser's relative path
 * policy stays intact. Host permission and connection identity are checked per RPC. */
internal suspend fun PresetHost.workspaceGit(session: String, cwd: String): WorkspaceGit? {
    if (session.isBlank() || !allows("workspaceFiles/read")) return null
    return workspaceGit(cwd) { path ->
        try {
            request("workspaceFiles/read", buildJsonObject {
                put("workspaceFileScopeId", session)
                put("path", path)
                putJsonObject("range") { put("offset", 1); put("limit", 2000) }
            }).presetObject()["text"].presetString() ?: presetFail(PresetIssue.Malformed)
        } catch (error: DshRemoteException) {
            if (!error.code.startsWith("workspace-file/")) throw error
            null
        }
    }
}
