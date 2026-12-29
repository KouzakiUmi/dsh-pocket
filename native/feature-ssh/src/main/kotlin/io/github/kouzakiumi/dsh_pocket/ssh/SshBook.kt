package io.github.kouzakiumi.dsh_pocket.ssh

import android.content.Context
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ChatViewPrefs
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.NamespacedSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Holds no password, token or Activity. Recoveries re-read the exact profile from secure storage. */
internal class SshOrigin(
    private val book: SshBook,
    private val generation: AtomicLong,
) {
    private val initial = generation.get()
    fun current() = generation.get() == initial
    suspend fun credentials(host: SshHost) = book.credentials(host, forConnection = true)
}

/** Serializes the read/compare/write operation even across Activity replacements. */
internal class SshBook(
    private val read: () -> String?,
    private val commit: (String?) -> Boolean,
    secretStore: SecretStore,
    private val forget: (String) -> Boolean = { true },
) {
    constructor(prefs: PrefsStore, secrets: SecretStore) : this(
        { prefs.string(HOSTS) },
        { if (it == null) prefs.remove(HOSTS) else prefs.putString(HOSTS, it) },
        secrets,
        { id -> ChatViewPrefs.forgetRemote(prefs, "ssh", id) },
    )

    constructor(context: Context) : this(FlutterSharedPrefsStore(context), FlutterSecureSecretStore(context))

    private val secrets = NamespacedSecretStore(secretStore, "remote.ssh.")

    private class Snapshot(val raw: String?) {
        val records = raw?.let { Json.parseToJsonElement(it).jsonArray.map { row -> row.jsonObject } }.orEmpty()
        val hosts = records.map(SshHost::decode)

        init {
            if (hosts.distinctBy { it.id }.size != hosts.size) failSsh(Problem.HOSTS)
        }

        fun index(id: String, expected: SshHost?): Int {
            val index = hosts.indexOfFirst { it.id == id }
            if (hosts.getOrNull(index) != expected) failSsh(Problem.STALE)
            return index
        }

        fun replacing(index: Int, next: SshHost?): JsonArray {
            val result = records.toMutableList()
            when {
                next == null -> result.removeAt(index)
                index < 0 -> result.add(next.encode())
                else -> result[index] = next.encode(records[index])
            }
            return JsonArray(result)
        }
    }

    private suspend fun <T> transaction(
        problem: Problem,
        block: suspend (Snapshot) -> T,
    ): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                block(Snapshot(read()))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: SshFailure) {
                throw failure
            } catch (_: Exception) {
                failSsh(problem)
            }
        }
    }

    suspend fun hosts() = transaction(Problem.HOSTS) { it.hosts }

    // Read the saved endpoint and its credential generation under the same lock. An old
    // command must not inherit credentials for a profile replaced while it was queued.
    fun execProfiles(): Flow<Map<String, SavedExecProfile>> = changes.map {
        try {
            transaction(Problem.HOSTS) { snapshot ->
                snapshot.hosts.associate { host ->
                    host.validate()
                    host.id to SavedExecProfile(host, origin(host))
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: SshFailure) { emptyMap() }
    }

    fun origin(host: SshHost) = SshOrigin(this, generation(host.id))

    private suspend fun values(id: String): List<String?> = SECRET_FIELDS.map { secrets.read("$id.$it") }

    suspend fun credentials(host: SshHost, forConnection: Boolean = false): SshSecrets = transaction(Problem.READ_KEY) {
        if (forConnection) {
            if (it.hosts.none { saved -> saved.sameConnection(host) }) failSsh(Problem.STALE)
        } else it.index(host.id, host)
        val fields = values(host.id)
        SshSecrets(fields[0].orEmpty(), fields[1].orEmpty(), fields[2].orEmpty(), fields[3].orEmpty())
    }

    suspend fun save(expected: SshHost?, next: SshHost, entered: SshSecrets) {
        val checked = entered.forHost(next)
        if (expected != null && expected.id != next.id) failSsh(Problem.STALE)
        // Persist the origin and the edited route together, even if neither
        // target has opened chat in this process. Never rebase on a later edit.
        val origin = expected?.viewOrigin ?: expected?.viewTarget?.takeUnless { it == next.viewTarget }
        change(next.id, expected, next.copy(viewOrigin = origin), checked.values().map { it.ifEmpty { null } })
    }

    suspend fun remove(host: SshHost) = change(host.id, host, null, List(SECRET_FIELDS.size) { null })

    /** A stale first-use dialog cannot overwrite a moved host, new pin, or deleted record. */
    suspend fun pin(host: SshHost, pin: HostPin?) {
        if (host.pin != null && pin != null && host.pin != pin) failSsh(Problem.KEY_CHANGED)
        change(host.id, host, host.copy(pin = pin), null)
    }

    private suspend fun put(key: String, value: String?) {
        if (value == null) secrets.delete(key) else secrets.write(key, value)
    }

    private fun publish(id: String, invalidate: Boolean) {
        if (invalidate) generation(id).incrementAndGet()
        changes.value++
    }

    // Even older installations read the fixed secret keys. They must be empty
    // at the instant the saved destination changes, including during rollback.
    // An interrupted edit can require re-entry, never a login with the other
    // machine's credentials. Caller holds the book lock and is NonCancellable.
    private suspend fun retarget(
        id: String, original: String, replacement: String, before: List<String?>, after: List<String?>,
    ) {
        suspend fun transfer(fields: List<String?>, clear: Boolean) {
            fields.forEachIndexed { i, value ->
                if (value != null) put("$id.${SECRET_FIELDS[i]}", if (clear) null else value)
            }
            if (clear) check(SECRET_FIELDS.none { secrets.contains("$id.$it") })
        }
        var committing = false
        var writingNew = false
        try {
            transfer(before, clear = true)
            committing = true
            check(commit(replacement) && read() == replacement)
            writingNew = true
            transfer(after, clear = false)
        } catch (_: Exception) {
            try {
                val current = read()
                check(current == original || current == replacement)
                // A failed secret write can still have changed the in-memory map.
                if (writingNew) transfer(after, clear = true)
                if (committing) check(commit(original))
                check(read() == original)
                transfer(before, clear = false)
            } catch (_: Exception) {
                // A rejected commit may have updated only the in-memory map.
                // Retire the login instead of restoring to an uncertain route.
                publish(id, invalidate = true)
            }
            failSsh(Problem.SAVE)
        }
        publish(id, invalidate = true)
    }

    private suspend fun change(id: String, expected: SshHost?, next: SshHost?, updated: List<String?>?) {
        transaction(Problem.SAVE) { snapshot ->
            val index = snapshot.index(id, expected)
            val replacement = snapshot.replacing(index, next).toString()
            // Finish reading *all* old fields before modifying any. An unreadable key is not blank.
            val before = if (updated == null) emptyList() else values(id)
            if (expected == null && before.any { it != null }) failSsh(Problem.STALE)
            val touched = mutableListOf<Int>()
            var committing = false
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                if (expected != null && next != null && updated != null && expected.viewTarget != next.viewTarget) {
                    retarget(id, checkNotNull(snapshot.raw), replacement, before, updated)
                    return@withContext
                }
                try {
                    updated?.forEachIndexed { i, value ->
                        if (value != before[i]) {
                            touched.add(i)
                            put("$id.${SECRET_FIELDS[i]}", value)
                        }
                    }
                    committing = true
                    if (!commit(replacement)) failSsh(Problem.SAVE)
                    if (next == null && !forget(id)) failSsh(Problem.SAVE)
                    // First trust belongs to the in-flight login. Editing, removal, or resetting an
                    // existing pin invalidates that host's active transport and any pending retry.
                    val invalidates = if (updated == null) expected?.pin != null else {
                        touched.isNotEmpty() || expected == null || next == null || !expected.sameConnection(next)
                    }
                    publish(id, invalidates)
                } catch (_: Exception) {
                    // A failed SharedPreferences commit can still update the in-memory map.
                    if (committing) runCatching { commit(snapshot.raw) }
                    for (i in touched.asReversed()) runCatching { put("$id.${SECRET_FIELDS[i]}", before[i]) }
                    failSsh(Problem.SAVE)
                }
            }
        }
    }

    companion object {
        const val HOSTS = "remote_ssh_hosts"
        private val lock = Mutex()
        private val changes = MutableStateFlow(0L)
        private val generations = ConcurrentHashMap<String, AtomicLong>()
        private fun generation(id: String) = generations.computeIfAbsent(id) { AtomicLong() }
    }
}

internal class SavedExecProfile(val host: SshHost, val origin: SshOrigin)

/** Local status only. Never publish credentials, trust prompts or raw transport errors. */
data class ExecHostUpdate(
    val count: Int,
    val phases: Map<String, String> = emptyMap(),
    val rosterChanged: Boolean = true,
)

/** Display-only rows. A subsequent connect must resolve the ID again in the current book. */
data class SshBookmark(val id: String, val name: String, val address: String)

suspend fun sshBookmarks(context: Context): List<SshBookmark> =
    SshBook(context.applicationContext).hosts().map { SshBookmark(it.id, it.name, it.address) }
