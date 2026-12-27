// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.NamespacedSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.noise.X25519KeyPair
import io.github.kouzakiumi.dsh_pocket.noise.fromBase64Url
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal class RelayIdentity(val device: Device, val privateKey: String) {
    fun record() = buildJsonObject {
        put("v", 1)
        put("deviceId", device.id)
        put("privateKey", privateKey)
        put("publicKey", device.key)
        put("name", device.name)
        put("platform", device.platform)
    }

    companion object {
        fun generate(): RelayIdentity = X25519KeyPair.generate().use {
            RelayIdentity(
                Device(uuid7(), "DSH App (Android)", "client", "dsh-app-android", it.publicKeyBase64Url),
                it.privateKeyBase64Url,
            )
        }

        fun parse(record: JsonObject): RelayIdentity {
            enforce(record.num("v") == 1L)
            val key = record.key32("publicKey")
            val privateKey = record.str("privateKey", 43)
            val secret = fromBase64Url(privateKey)
            try {
                X25519KeyPair.fromPrivateKey(secret).use { enforce(it.publicKeyBase64Url == key) }
            } finally {
                secret.fill(0)
            }
            return RelayIdentity(
                Device(record.str("deviceId", 128), record.str("name", 256), "client", record.str("platform", 64), key),
                privateKey,
            )
        }
    }
}

private val tokenFields = setOf("accessToken", "refreshToken", "accessTokenExpiresAt", "refreshTokenExpiresAt")

internal fun checkedTokens(data: JsonObject, fresh: Boolean = true): JsonObject {
    enforce(data.keys == tokenFields)
    val min = if (fresh) System.currentTimeMillis() + 1 else 1L
    for (key in listOf("accessToken", "refreshToken")) {
        val token = data.str(key, 8192)
        enforce(token.length >= 16 && token.all { it.code in 33..126 })
        data.num(key + "ExpiresAt", min)
    }
    return data
}

internal fun validateRegistration(record: JsonObject) {
    enforce(record.keys == setOf("v", "device"))
    val device = record["device"].obj()
    val role = device.str("role")
    enforce(record.num("v") == 1L && role in setOf("host", "client"))
    val parsed = Device.parse(device, role)
    enforce(Regex("[a-f0-9]{8}-[a-f0-9]{4}-[1-8][a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}", RegexOption.IGNORE_CASE)
        .matches(parsed.id) || Regex("[0-9A-HJKMNP-TV-Z]{26}", RegexOption.IGNORE_CASE).matches(parsed.id))
    enforce(parsed.name.isNotBlank() && parsed.name.encodeToByteArray().size <= 128)
    enforce(parsed.platform.matches(Regex("[a-z0-9][a-z0-9._-]*")))
    enforce(device.str("clientVersion").encodeToByteArray().size <= 64)
    if ("harnessVersion" in device) enforce(role == "host" && device.str("harnessVersion").encodeToByteArray().size <= 64)
}

internal class RelayHost(val id: String, val name: String, val online: Boolean, val pinned: Boolean)
internal class AuthorizedHost(val device: Device, val version: String?, val pinnedKey: String?) {
    val changed get() = pinnedKey != null && pinnedKey != device.key
}

internal class AccountSnapshot(val account: String, val deviceId: String, val provider: String?)
private class StorageOwner {
    val lock = Mutex()
    val generation = MutableStateFlow(0L)
}

/** Same encrypted namespace as RemoteAccount in Dart. The lock covers rotating a refresh token
 * and its durable write across all settings screens and active control reconnects. */
internal class RelayAccount(
    val api: RelayServer, storage: SecretStore, val version: String,
) {
    private val scope = sha256(api.origin.encodeToByteArray()).take(24)
    private val store = NamespacedSecretStore(storage, "remote.dsh_remote.v1.$scope.")
    private val owner = owners.getOrPut(scope) { StorageOwner() }
    @Volatile private var generation = owner.generation.value
    val changes get() = owner.generation
    val current get() = generation == changes.value

    private companion object {
        val owners = ConcurrentHashMap<String, StorageOwner>()
    }

    private fun checkOwner() {
        if (!current) throw RelayFailure("ACCOUNT_AUTH_REQUIRED")
    }

    private fun replaceOwner() {
        generation = owner.generation.value + 1L
        owner.generation.value = generation
    }

    private suspend fun identity() = store.read("identity")?.let { RelayIdentity.parse(wireObject(it)) }
    private suspend fun ensureIdentity(): RelayIdentity {
        identity()?.let { return it }
        if (store.contains("credentials")) throw RelayFailure("SECRETS_UNREADABLE")
        return RelayIdentity.generate().also { store.write("identity", it.record().toString()) }
    }

    private suspend fun credentials(): JsonObject? = store.read("credentials")?.let {
        val data = wireObject(it)
        enforce(data.num("v") == 1L)
        data.str("deviceId")
        data.str("account", 320)
        checkedTokens(JsonObject(data.filterKeys { key -> key in tokenFields }), fresh = false)
        data
    }

    private suspend fun persist(id: String, account: String, tokens: JsonObject, provider: String?) {
        checkedTokens(tokens)
        val value = buildJsonObject {
            put("v", 1)
            put("deviceId", id)
            put("account", account)
            tokens.forEach { (key, token) -> put(key, token) }
            if (provider != null) put("provider", provider)
        }
        store.write("credentials", value.toString())
    }

    suspend fun restore(): AccountSnapshot? = owner.lock.withLock {
        checkOwner()
        val data = credentials() ?: return@withLock null
        if (data.num("refreshTokenExpiresAt") <= System.currentTimeMillis() + 30_000L) return@withLock null
        val deviceId = data.str("deviceId")
        if (deviceId != identity()?.device?.id) throw RelayFailure("SECRETS_UNREADABLE")
        AccountSnapshot(data.str("account"), deviceId, data["provider"].text())
    }

    suspend fun login(email: String, password: String) {
        checkOwner()
        val body = buildJsonObject {
            put("email", email.trim())
            put("password", password)
        }.toString()
        val result = api.request("/api/v1/auth/login", body = body)
        register(result.str("account", 320), result.str("token", 8192), "password")
    }

    suspend fun signIn(provider: OAuthProvider, openBrowser: suspend (String) -> Unit) {
        checkOwner()
        val qr = api.request(authPath(provider.start), body = "{}")
        val id = qr.str("qrId", 2048)
        enforce(id.length >= 20 && (qr["provider"] == null || qr["provider"].text() == provider.id))
        val expires = System.currentTimeMillis() + qr.num("expiresIn", 1, 3600) * 1000
        openBrowser(sameOriginPage(api.origin, qr.str("scanUrl")).toString())
        while (System.currentTimeMillis() < expires) {
            checkOwner()
            val answer = try { api.request("/api/v1/auth/oauth/qr/" + api.segment(id)) } catch (e: RelayFailure) {
                if (!e.retryable) throw e
                delay(2000)
                continue
            }
            when (answer.str("status")) {
                "complete" -> {
                    val token = answer.str("token", 8192)
                    enforce(token.length >= 16)
                    val user = api.request("/api/v1/auth/me", token)
                    register(user.str("account", 320), token, provider.id)
                    return
                }
                "pending" -> delay(2000)
                "expired" -> break
                else -> invalid()
            }
        }
        throw RelayFailure("LOGIN_EXPIRED")
    }

    private suspend fun register(account: String, token: String, provider: String) = owner.lock.withLock {
        checkOwner()
        enforce(token.length >= 16)
        var identity = ensureIdentity()
        suspend fun registerDevice(): JsonObject {
            val body = buildJsonObject { put("v", 1); put("device", identity.device.descriptor(version)) }
            validateRegistration(body)
            return checkedTokens(api.request("/api/v1/devices/register", token, body.toString()))
        }
        val tokens = try { registerDevice() } catch (e: RelayFailure) {
            if (e.retryable || e.code !in setOf("DEVICE_REVOKED", "PEER_IDENTITY_MISMATCH")) throw e
            identity = RelayIdentity.generate()
            registerDevice()
        }
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            if (this@RelayAccount.identity()?.device?.id != identity.device.id) {
                // Rotation occurs only on explicit reauthorization after a revoked identity.
                store.write("identity", identity.record().toString())
            }
            persist(identity.device.id, account, tokens, provider)
            replaceOwner()
        }
    }

    suspend fun pair(
        offer: PairingOffer, profile: suspend () -> String,
        onProgress: suspend (PairingProgress) -> Unit, pollMs: Long = 2500,
    ) {
        val phone = owner.lock.withLock { checkOwner(); ensureIdentity() }
        claimPairing(api, phone, offer, onProgress, commit = { data ->
            owner.lock.withLock {
                val account = data.str("account", 320)
                val latest = credentials()?.takeIf { it.num("refreshTokenExpiresAt") > System.currentTimeMillis() + 30_000 }
                if (latest != null && latest.str("account") != account) throw RelayFailure("PAIRING_ACCOUNT_CONFLICT")
                checkOwner()
                if (identity()?.device?.matches(phone.device) != true) throw RelayFailure("PAIRING_IDENTITY_MISMATCH")
                val provider = if (latest == null) "pairing" else latest["provider"].text()
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    persist(phone.device.id, account, data["tokens"].obj(), provider)
                    replaceOwner()
                    try { savePin(offer.host) } catch (_: Exception) { throw RelayFailure("PAIRING_PIN_SAVE_FAILED") }
                }
            }
        }, pollMs = pollMs, profile = profile)
    }

    /** A rejected token is compared again under the shared lock. A competing refresh
     * may already have rotated it. Once dispatched this one-use operation must finish. */
    suspend fun accessToken(rejected: String? = null): String = owner.lock.withLock {
        checkOwner()
        val saved = credentials() ?: throw RelayFailure("ACCOUNT_AUTH_REQUIRED")
        val now = System.currentTimeMillis()
        val old = saved.str("accessToken")
        if (saved.num("refreshTokenExpiresAt") <= now) throw RelayFailure("ACCOUNT_AUTH_REQUIRED")
        if (rejected != old && saved.num("accessTokenExpiresAt") > now + 60_000) return@withLock old
        currentCoroutineContext().ensureActive()
        val id = saved.str("deviceId")
        val raw = buildJsonObject { put("deviceId", id); put("refreshToken", saved.str("refreshToken")) }.toString()
        withContext(NonCancellable) {
            val tokens = try { api.request("/api/v1/auth/refresh", body = raw) } catch (e: RelayFailure) {
                if (e.retryable || e.status !in setOf(401, 403)) throw e
                store.delete("credentials")
                replaceOwner()
                throw RelayFailure("ACCOUNT_AUTH_REQUIRED")
            }
            persist(id, saved.str("account"), tokens, saved["provider"].text())
            tokens.str("accessToken")
        }
    }

    suspend fun <T> authorized(action: suspend (String) -> T): T {
        val token = accessToken()
        val result = try { action(token) } catch (e: RelayFailure) {
            if (!e.authFailure) throw e
            action(accessToken(token))
        }
        checkOwner()
        return result
    }

    suspend fun logout() {
        checkOwner()
        val previous = generation
        val token = try { accessToken() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        owner.lock.withLock {
            checkOwner()
            if (previous != generation && token != null) return@withLock
            withContext(NonCancellable) {
                replaceOwner()
                if (token != null) {
                    try { api.request("/api/v1/devices/self", token, delete = true) } catch (_: Exception) { }
                }
                store.delete("credentials")
                store.delete("identity")
                // Host pins belong to the server and are retained on sign-out.
            }
        }
    }

    private suspend fun pins(): JsonObject {
        val data = store.read("pins")?.let { wireObject(it) } ?: return EMPTY
        enforce(data.num("v") == 1L)
        return data["hosts"].obj()
    }

    private suspend fun savePin(device: Device) {
        val pin = buildJsonObject {
            put("identityKey", device.key)
            put("name", device.name)
            put("pinnedAt", System.currentTimeMillis())
        }
        writePins(JsonObject(pins() + (device.id to pin)))
    }

    private suspend fun writePins(pins: JsonObject) {
        store.write("pins", buildJsonObject { put("v", 1); put("hosts", pins) }.toString())
    }

    suspend fun forget(id: String) = owner.lock.withLock {
        checkOwner()
        val old = pins()
        if (id in old) {
            writePins(JsonObject(old - id))
            replaceOwner()
        }
    }

    suspend fun listHosts(): List<RelayHost> {
        val items = authorized { api.request("/api/v1/devices", it) }["items"] as? JsonArray ?: invalid()
        enforce(items.size <= 2048)
        val pins = owner.lock.withLock { checkOwner(); pins() }
        val seen = mutableSetOf<String>()
        return items.mapNotNull { row ->
            val entry = row.obj()
            if (entry["role"].text() != "host" || entry["membershipId"].text().isNullOrEmpty()) return@mapNotNull null
            val id = entry.str("deviceId", 128)
            enforce(seen.add(id) && id.none(Char::isISOControl))
            RelayHost(id, entry.str("name", 256), entry["online"].flag() == true, id in pins)
        }
    }

    suspend fun inspect(id: String): AuthorizedHost {
        val path = "/api/v1/devices/" + api.segment(id)
        val data = authorized { api.request(path, it) }
        val host = Device.parse(data, "host")
        enforce(host.id == id && host.name.isNotBlank() && data.str("membershipId").isNotBlank())
        val online = data["online"].flag() ?: authorized {
            val presence = api.request("$path/presence", it)
            if ("deviceId" in presence) enforce(presence.str("deviceId") == id)
            presence["online"].flag() ?: invalid()
        }
        if (!online) throw RelayFailure("HOST_OFFLINE")
        val pinned = owner.lock.withLock { checkOwner(); pins()[id]?.obj()?.key32("identityKey") }
        return AuthorizedHost(host, data["harnessVersion"].text(), pinned)
    }

    /** First trust is scoped to exactly the displayed key. A change always needs explicit
     * forgetting and another inspection. A cold reconnect may only use an existing pin. */
    suspend fun approve(shown: AuthorizedHost): Pair<RelayIdentity, AuthorizedHost> {
        if (shown.changed) throw RelayFailure("PEER_IDENTITY_MISMATCH")
        val fresh = inspect(shown.device.id)
        if (!fresh.device.matches(shown.device) || fresh.changed) throw RelayFailure("PEER_IDENTITY_MISMATCH")
        return owner.lock.withLock {
            checkOwner()
            val phone = identity() ?: throw RelayFailure("ACCOUNT_AUTH_REQUIRED")
            if (phone.device.id != credentials()?.str("deviceId")) throw RelayFailure("ACCOUNT_AUTH_REQUIRED")
            if (phone.device.id == fresh.device.id || phone.device.key == fresh.device.key) invalid()
            val saved = pins()[fresh.device.id]?.obj()?.key32("identityKey")
            if (saved != shown.pinnedKey) throw RelayFailure("PEER_IDENTITY_MISMATCH")
            if (saved == null) savePin(fresh.device)
            phone to fresh
        }
    }
}

data class RelayBookmark(val id: String, val name: String, val online: Boolean)
data class RelayDirectory(val user: String, val hosts: List<RelayBookmark>, val refreshFailed: Boolean)

/** Same store, owner and refresh-token serialization as RelaySettings. No credentials leave this module. */
suspend fun relayDirectory(context: android.content.Context): RelayDirectory? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val app = context.applicationContext
    val prefs = io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore(app)
    val url = serverOrigin(prefs.string(SERVER_PREF)?.takeIf { it.isNotEmpty() } ?: DEFAULT_SERVER)
    val secrets = io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore(app)
    val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName?.substringBefore('+') ?: "0.1.0"
    val account = RelayAccount(RelayServer(url), secrets, version)
    val user = account.restore() ?: return@withContext null
    try {
        val rows = account.listHosts().map { RelayBookmark(it.id, it.name, it.online) }
        if (account.current) RelayDirectory(user.account, rows, false) else null
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: Exception) {
        if (account.current) RelayDirectory(user.account, emptyList(), true) else null
    }
}
