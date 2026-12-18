package io.github.kouzakiumi.dsh_pocket.credentials

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.UUID

/** Metadata only. The engine remains the sole YAML value resolver and writer.
 * The bridge accepts a random ticket only for the exact confirmed destination. */
class CredentialImports(private val home: File) {
    private val store = File(home, ".credentials.yaml")
    private val agents = File(home, "dsh-go/agents")

    fun names(): List<String> {
        check(home.absoluteFile == home.canonicalFile)
        if (!Files.isRegularFile(store.toPath(), LinkOption.NOFOLLOW_LINKS)) return emptyList()
        check(store.length() <= 8L * 1024 * 1024)
        val found = sortedSetOf<String>()
        // Match only the immediate identifier keys in the refs block produced
        // by DSH. Nested fields, lists, block bodies and aliases are not refs.
        var inside = false
        var indent = 0
        Files.newInputStream(store.toPath(), LinkOption.NOFOLLOW_LINKS).bufferedReader().useLines { lines ->
            for (source in lines) {
                val line = source.removePrefix("\uFEFF")
                if (line.isBlank() || line.trimStart().startsWith('#')) continue
                if (line.first() != ' ') {
                    inside = line.trimEnd() == "refs:"
                    indent = 0
                    continue
                }
                if (!inside) continue
                val spaces = line.indexOfFirst { it != ' ' }
                if (indent == 0) indent = spaces
                if (spaces != indent) continue
                val match = entry.find(line.substring(spaces, minOf(line.length, spaces + 140))) ?: continue
                val name = match.groupValues[2]
                if (!reserved.containsMatchIn(name) && !name.startsWith("CHANNEL_", ignoreCase = true)) {
                    found += name
                }
            }
        }
        return found.toList()
    }

    fun approve(ref: String, name: String, endpoints: Map<String, String>): String {
        require(ref in names() && name.isNotBlank() && name.length <= 128)
        require(endpoints.isNotEmpty() && endpoints.all { (protocol, url) ->
            protocol in protocols && (url.startsWith("https://") || (protocol == "gemini" && url.isEmpty()))
        })
        check(agents.canonicalFile == agents.absoluteFile && (agents.isDirectory || agents.mkdirs()))
        val now = System.currentTimeMillis()
        agents.listFiles()?.forEach { file ->
            if (ticketName.matches(file.name) && file.lastModified() < now - 120000 &&
                Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) file.delete()
        }
        val id = UUID.randomUUID().toString().replace("-", "")
        val payload = JSONObject().put("ref", ref).put("name", name)
            .put("endpoints", JSONObject(endpoints)).put("createdAt", now).toString()
        val path = File(agents, ".import-$id.json").toPath()
        Files.write(path, payload.toByteArray(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        return id
    }

    companion object {
        private val entry = Regex("""^(['"]?)([A-Za-z_][A-Za-z0-9_.:-]{0,127})\1:[ \t]+[^\s#|>&*!]""")
        private val reserved = Regex(
            """(?:oauth|password|passwd|session|cookie|refresh|private|secret|ssh|login|jwt|access[_-]?token|id[_-]?token|bearer|credential|authorization|passphrase|certificate|keychain|(?:^|[_.:-])(?:AUTH|TOKEN|GITHUB|DSH_GO)(?:[_.:-]|$))""",
            RegexOption.IGNORE_CASE,
        )
        private val protocols = setOf("openai", "responses", "anthropic", "gemini")
        private val ticketName = Regex("""\.import-[a-f0-9]{32}\.json""")
    }
}
