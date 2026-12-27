package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.*
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

private const val CATALOG_LIMIT = 32 * 1024 * 1024
private const val KEY = "remote.session_backup.v1.key"
private val backupLock = Mutex()
private val backupId = Regex("[a-f0-9]{32}")
private val random = SecureRandom()
internal fun newBackupId() = UUID.randomUUID().toString().replace("-", "")

internal data class SessionBackup(
    val source: BackupPeer, val workspaceId: String, val sessionId: String, val title: String,
    val throughSeq: Long, val totalBytes: Long, val sha256: String,
    val id: String = newBackupId(), val createdAt: String = Instant.now().toString(),
) {
    init { enforce(backupId.matches(id)) }
}

internal data class BackupRestore(
    val backupId: String, val target: BackupPeer, val workspaceId: String,
    val batchId: String = newBackupId(), val requestId: String = newBackupId(),
    val sessionId: String? = null, val partialSessionId: String? = null, val workspaceAttached: Boolean? = null,
) {
    val pending get() = sessionId == null
    fun completed(result: BackupReceipt) = copy(sessionId = result.sessionId,
        workspaceAttached = result.workspaceAttached, partialSessionId = null)
    fun partial(error: DshRemoteException): BackupRestore? {
        if (error.code != "SESSION_TRANSFER_WRITE_FAILED") return null
        val id = error.details?.get("sessionId").text()?.takeIf(String::isNotBlank) ?: return null
        return copy(partialSessionId = id)
    }
}

private fun BackupPeer.json() = buildJsonObject {
    put("server", server)
    put("hostId", hostId)
    put("hostName", hostName)
    put("fingerprint", fingerprint)
    put("deviceId", deviceId)
}

private fun JsonObject.peer() = BackupPeer(str("server"), str("hostId"), this["hostName"].text() ?: invalid(),
    str("fingerprint"), str("deviceId"))

private fun SessionBackup.json() = buildJsonObject {
    put("id", id)
    put("source", source.json())
    put("workspaceId", workspaceId)
    put("sessionId", sessionId)
    put("title", title)
    put("throughSeq", throughSeq)
    put("createdAt", createdAt)
    put("formatVersion", 1)
    put("totalBytes", totalBytes)
    put("sha256", sha256)
}

private fun JsonObject.backup() = SessionBackup(this["source"].obj().peer(), str("workspaceId"),
    str("sessionId"), this["title"].text() ?: invalid(), num("throughSeq", -1),
    num("totalBytes", 1, BACKUP_MAX_BYTES.toLong()), str("sha256", 64), str("id"), str("createdAt"))

private fun BackupRestore.json() = buildJsonObject {
    put("backupId", backupId)
    put("target", target.json())
    put("workspaceId", workspaceId)
    put("batchId", batchId)
    put("requestId", requestId)
    put("sessionId", sessionId)
    partialSessionId?.let { put("partialSessionId", it) }
    put("workspaceAttached", workspaceAttached)
}

private fun JsonObject.restore() = BackupRestore(str("backupId"), this["target"].obj().peer(), str("workspaceId"),
    str("batchId"), str("requestId"), this["sessionId"].text(), this["partialSessionId"].text(),
    this["workspaceAttached"].flag())

/** Flutter 2.3.25 session-backups v1 uses [12-byte nonce | ciphertext | 16-byte AES-GCM tag].
 * The platform secret store owns the sole key. A missing key never replaces an existing catalog. */
internal class WorkspaceBackupStore private constructor(
    private val directory: File, private val key: SecretKeySpec,
) {
    var backups: List<SessionBackup> = emptyList()
        private set
    var restores: List<BackupRestore> = emptyList()
        private set
    private val catalog = File(directory, "catalog.enc")
    private var revision: String? = null

    companion object {
        suspend fun open(directory: File, secrets: SecretStore): WorkspaceBackupStore = withContext(Dispatchers.IO) {
            backupLock.withLock {
                check(directory.mkdirs() || Files.isDirectory(directory.toPath(), NOFOLLOW_LINKS))
                val encrypted = File(directory, "catalog.enc").readEncryptedOrNull(CATALOG_LIMIT)
                val encoded = secrets.read(KEY) ?: run {
                    check(encrypted == null && directory.listFiles()?.none { it.extension == "enc" } == true)
                    val generated = Base64.getEncoder().encodeToString(ByteArray(32).also(random::nextBytes))
                    secrets.write(KEY, generated)
                    generated
                }
                val bytes = Base64.getDecoder().decode(encoded)
                check(bytes.size == 32)
                val store = WorkspaceBackupStore(directory, SecretKeySpec(bytes, "AES"))
                if (encrypted != null) {
                    val data = Json.parseToJsonElement(store.decrypt(encrypted).decodeToString(throwOnInvalidSequence = true)).obj()
                    check(data.num("version") == 1L)
                    store.backups = data["backups"]!!.jsonArray.map { it.obj().backup() }
                    store.restores = data["restores"]!!.jsonArray.map { it.obj().restore() }
                    check(store.backups.distinctBy { it.id }.size == store.backups.size)
                    check(store.restores.distinctBy { it.requestId }.size == store.restores.size)
                    store.revision = sha256(encrypted)
                }
                store
            }
        }
    }

    private suspend fun <T> locked(operation: () -> T): T = withContext(Dispatchers.IO) {
        backupLock.withLock {
            // A page being disposed can finish a durable write after its successor opens.
            // Refuse to overwrite a newer pending receipt using a stale catalog instance.
            check(catalog.readEncryptedOrNull(CATALOG_LIMIT)?.let(::sha256) == revision)
            ensureActive()
            operation()
        }
    }

    private fun decrypt(bytes: ByteArray): ByteArray {
        check(bytes.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }

    private fun publish(file: File, value: ByteArray): String {
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        val encrypted = nonce + cipher.doFinal(value)
        val tmp = File.createTempFile("backup", ".tmp", directory)
        try {
            tmp.outputStream().use { output ->
                output.write(encrypted)
                output.fd.sync()
            }
            Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally { tmp.delete() }
        return sha256(encrypted)
    }

    private fun save(items: List<SessionBackup>, records: List<BackupRestore>) {
        val data = buildJsonObject {
            put("version", 1)
            put("backups", JsonArray(items.map { it.json() }))
            put("restores", JsonArray(records.map { it.json() }))
        }.toString().encodeToByteArray()
        check(data.size <= CATALOG_LIMIT)
        revision = publish(catalog, data)
        backups = items
        restores = records
    }

    private fun blob(row: SessionBackup) = File(directory, row.id + ".enc")

    suspend fun add(row: SessionBackup, bytes: ByteArray) = locked {
        verifyBackup(bytes, row.totalBytes, row.sha256)
        val file = blob(row)
        check(backups.none { it.id == row.id } && Files.notExists(file.toPath(), NOFOLLOW_LINKS))
        publish(file, bytes)
        try { save(listOf(row) + backups, restores) }
        catch (failure: Exception) { file.delete(); throw failure }
    }

    suspend fun read(row: SessionBackup): ByteArray = locked {
        check(row in backups)
        val data = decrypt(checkNotNull(blob(row).readEncryptedOrNull(BACKUP_MAX_BYTES)))
        verifyBackup(data, row.totalBytes, row.sha256)
        data
    }

    fun unresolved(row: SessionBackup, target: BackupPeer): BackupRestore? = restores.firstOrNull {
        it.pending && it.backupId == row.id && it.target.sameHost(target)
    }

    suspend fun record(item: BackupRestore) = locked {
        val backup = backups.single { it.id == item.backupId }
        val prior = restores.singleOrNull { it.requestId == item.requestId }
        if (prior == null) {
            check(item.pending && unresolved(backup, item.target) == null)
        } else {
            check(prior.pending && prior.backupId == item.backupId && prior.target == item.target &&
                prior.workspaceId == item.workspaceId && prior.batchId == item.batchId)
        }
        save(backups, listOf(item) + restores.filterNot { it.requestId == item.requestId })
    }

    suspend fun forget(item: BackupRestore) = locked {
        check(item.pending && item in restores)
        save(backups, restores - item)
    }

    suspend fun delete(row: SessionBackup) = locked {
        check(row in backups)
        save(backups - row, restores.filterNot { it.backupId == row.id })
        Files.deleteIfExists(blob(row).toPath())
    }
}

private fun File.readEncryptedOrNull(limit: Int): ByteArray? {
    if (Files.notExists(toPath(), NOFOLLOW_LINKS)) return null
    check(Files.isRegularFile(toPath(), NOFOLLOW_LINKS) && length() in 28L..limit.toLong() + 28)
    return readBytes()
}
