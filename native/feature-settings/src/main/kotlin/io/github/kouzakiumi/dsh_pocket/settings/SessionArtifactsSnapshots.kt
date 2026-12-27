package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.DigestOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import org.json.JSONObject

internal const val ARTIFACT_IMAGE_LIMIT = 20L * 1024 * 1024

private val digestPattern = Regex("[a-f0-9]{64}")
private fun ByteArray.digestName() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
private fun String.digestName() = MessageDigest.getInstance("SHA-256").digest(toByteArray()).digestName()

/** The v1 image_snapshots.dart index and digest filenames. A present null is a tombstone: a
 * missing historical image can never silently turn into the current contents of that path. */
internal class SessionImageSnapshots(root: File, private val budget: Long = 128L * 1024 * 1024) {
    private val directory = File(root, "image-snapshots")
    private val contents = File(directory, "contents")
    private val indexFile = File(directory, "index.json")

    private companion object {
        val transaction = Mutex()
        // Serialize matching slots without holding the index lock during network IO.
        val loaders = Array(64) { Mutex() }
    }

    suspend fun get(
        host: String, session: String, turn: Int, path: String,
        current: () -> Boolean, load: suspend (OutputStream) -> Long,
    ): File = withContext(Dispatchers.IO) {
        require(host.isNotBlank() && session.isNotBlank() && turn > 0 && path.isNotEmpty())
        val scope = buildJsonArray { add(host); add(session) }.toString().digestName()
        val key = buildJsonArray { add(turn); add(path) }.toString().digestName()
        val lock = loaders[(scope.hashCode() xor key.hashCode()) and (loaders.size - 1)]
        lock.withLock {
            fun verify() {
                ensureActive()
                if (!current()) throw CancellationException()
            }
            verify()
            val cached = transaction.withLock {
                check(contents.mkdirs() || contents.isDirectory)
                check(!Files.isSymbolicLink(directory.toPath()) && !Files.isSymbolicLink(contents.toPath()))
                val index = read()
                find(index, scope, key)?.also { save(index) }
            }
            verify()
            if (cached != null) return@withLock cached
            val partial = File.createTempFile("image-", ".part", directory)
            try {
                val hash = MessageDigest.getInstance("SHA-256")
                FileOutputStream(partial).use { output ->
                    val size = load(DigestOutputStream(output, hash))
                    verify()
                    if (size > minOf(ARTIFACT_IMAGE_LIMIT, budget)) {
                        throw DshRemoteException("workspace-file/too-large", "Image too large")
                    }
                    check(size >= 0 && partial.length() == size)
                    output.fd.sync()
                }
                val digest = hash.digest().digestName()
                transaction.withLock {
                    verify()
                    val index = read()
                    val fixed = find(index, scope, key)
                    if (fixed != null) fixed else {
                        val file = File(contents, digest)
                        if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) move(partial, file)
                        val scopes = index.getJSONObject("references")
                        val refs = scopes.optJSONObject(scope) ?: JSONObject().also { scopes.put(scope, it) }
                        refs.put(key, digest)
                        touch(index, digest)
                        prune(index)
                        file
                    }
                }
            } finally {
                partial.delete()
            }
        }
    }

    private fun read(): JSONObject {
        if (!indexFile.exists()) return JSONObject().put("version", 1)
            .put("references", JSONObject()).put("accessed", JSONObject())
        check(Files.isRegularFile(indexFile.toPath(), LinkOption.NOFOLLOW_LINKS))
        return JSONObject(indexFile.readText()).also { check(it.getInt("version") == 1) }
    }

    private fun find(index: JSONObject, scope: String, key: String): File? {
        val scopes = index.getJSONObject("references")
        if (!scopes.has(scope)) return null
        val refs = scopes.getJSONObject(scope)
        if (!refs.has(key)) return null
        val digest = (refs.opt(key) as? String)?.takeIf(digestPattern::matches)
        if (digest == null || !Files.isRegularFile(File(contents, digest).toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw DshRemoteException("workspace-file/not-found", "Image snapshot missing")
        }
        val file = File(contents, digest)
        if (file.length() > ARTIFACT_IMAGE_LIMIT) throw DshRemoteException("workspace-file/too-large", "Image too large")
        touch(index, digest)
        return file
    }

    private fun touch(index: JSONObject, digest: String) {
        val times = index.getJSONObject("accessed")
        val clock = times.keys().asSequence().maxOfOrNull { times.getLong(it) } ?: 0
        times.put(digest, clock + 1)
    }

    /** Write eviction markers before dropping bytes. A crash may leave an orphan, never permission
     * to load a newer image for a previously fixed turn. Only the app's named digests participate. */
    private fun prune(index: JSONObject) {
        val times = index.getJSONObject("accessed")
        val files = checkNotNull(contents.listFiles()).filter {
            digestPattern.matches(it.name) && Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS)
        }
        var total = files.sumOf { it.length() }
        val drop = mutableSetOf<String>()
        if (total > budget) {
            for (old in files.sortedBy { times.optLong(it.name, 0L) }) {
                if (total <= budget) break
                total -= old.length()
                drop += old.name
                times.remove(old.name)
            }
            val scopes = index.getJSONObject("references")
            for (scope in scopes.keys()) {
                val refs = scopes.getJSONObject(scope)
                for (key in refs.keys()) {
                    val digest = refs.opt(key) as? String ?: continue
                    if (digest in drop) refs.put(key, JSONObject.NULL)
                }
            }
        }
        save(index)
        for (name in drop) File(contents, name).delete()
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun save(index: JSONObject) {
        val file = File.createTempFile("index-", ".part", directory)
        try {
            FileOutputStream(file).use { output ->
                output.write(index.toString().toByteArray())
                output.fd.sync()
            }
            move(file, indexFile)
        } finally {
            file.delete()
        }
    }
}
