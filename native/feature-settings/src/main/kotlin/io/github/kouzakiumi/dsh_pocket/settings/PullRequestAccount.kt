package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.NamespacedSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.net.URI
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

// Same public OAuth application and independent PR binding as the Flutter release.
private const val CLIENT = "Ov23liKO5tYIbbbUrH1G"
internal enum class GithubBinding(val prefix: String, val key: String, val scope: String) {
    Pulls("github.pulls.", "account.v1", "repo"),
    Tools("github.pocket.tools.", "account.v2", "repo read:org workflow"),
}
private val tokenPattern = Regex("[A-Za-z0-9_]{1,255}")
private val userPattern = Regex("[A-Za-z0-9-]{1,39}")

internal enum class PullLoginIssue { Expired, Denied, Network, Rejected, Unconfigured }
internal class PullLoginError(val issue: PullLoginIssue) : Exception(issue.name)
internal class PullUserCode(val code: String, val url: String)

private fun JsonObject.expiry(key: String): Long? =
    if (containsKey(key)) id(key) ?: throw PullError() else null

internal class PullGrant private constructor(
    private val token: String, private val refresh: String?, private val expires: Long?, private val refreshExpires: Long?,
    private val id: Long, val login: String, val session: Any,
) {
    override fun toString() = "PullGrant(redacted)"
    fun api(http: PullTransport, current: () -> Boolean) = PullApi(token, http, current = current)
    suspend fun validate(http: PullTransport): Boolean {
        val response = http.send(githubGet("https://api.github.com/user".toHttpUrl(), token).build())
        if (response.status == 401) return false
        if (response.status != 200) throw PullError()
        val profile = response.json as? JsonObject ?: throw PullError()
        return (profile.id() ?: throw PullError()) == id
    }
    fun bindTools(bind: (String?) -> Boolean): Boolean = bind(token)
    fun expired(now: Long) = refresh != null && refreshExpires != null && now >= refreshExpires
    fun due(now: Long) = refresh != null && expires != null && now >= expires - 300_000L
    val refreshAt: Long? get() = if (refresh == null) null else listOfNotNull(expires?.minus(300_000L), refreshExpires).minOrNull()
    fun encode() = buildJsonObject {
        put("token", token)
        put("login", login)
        put("id", id)
        refresh?.let { put("refresh_token", it) }
        expires?.let { put("expires_at", it) }
        refreshExpires?.let { put("refresh_expires_at", it) }
    }.toString()

    suspend fun rotate(http: PullTransport, now: () -> Long): PullGrant? {
        if (refresh == null || expired(now())) return null
        val json = http.form("oauth/access_token", "grant_type" to "refresh_token", "refresh_token" to refresh)
        when (json.field("error")) {
            "bad_refresh_token", "invalid_grant" -> return null
            null -> Unit
            else -> throw PullError()
        }
        return issued(json, now(), id, login, this)
    }

    companion object {
        fun decode(raw: String): PullGrant? = runCatching {
            val json = Json.parseToJsonElement(raw).jsonObject
            val refresh = if ("refresh_token" in json) json.field("refresh_token")?.takeIf(tokenPattern::matches)
                ?: throw PullError() else null
            PullGrant(json.field("token")?.takeIf(tokenPattern::matches) ?: throw PullError(), refresh,
                json.expiry("expires_at"), json.expiry("refresh_expires_at"), json.id() ?: throw PullError(),
                json.field("login")?.takeIf(userPattern::matches) ?: throw PullError(), Any())
        }.getOrNull()

        private fun issued(json: JsonObject, now: Long, id: Long, login: String, previous: PullGrant?): PullGrant {
            fun absolute(key: String) = json.expiry(key)?.let {
                if (it > (Long.MAX_VALUE - now) / 1000) throw PullError()
                now + it * 1000
            }
            val token = json.field("access_token")?.takeIf(tokenPattern::matches) ?: throw PullError()
            val refresh = json.field("refresh_token")?.takeIf(tokenPattern::matches)
            val expires = absolute("expires_in")
            if (json["refresh_token"] != null && refresh == null || previous != null && (refresh == null || expires == null))
                throw PullError()
            return PullGrant(token, refresh, expires, absolute("refresh_token_expires_in") ?: previous?.refreshExpires,
                id, login, previous?.session ?: Any())
        }

        suspend fun identify(http: PullTransport, response: JsonObject, now: Long): PullGrant {
            val token = response.field("access_token")?.takeIf(tokenPattern::matches) ?: throw PullError()
            val user = http.send(githubGet("https://api.github.com/user".toHttpUrl(), token).build())
            if (user.status == 401 || user.status == 403) throw PullLoginError(PullLoginIssue.Rejected)
            val profile = user.json as? JsonObject ?: throw PullError()
            if (user.status != 200) throw PullError()
            return issued(response, now, profile.id() ?: throw PullError(),
                profile.field("login")?.takeIf(userPattern::matches) ?: throw PullError(), null)
        }
    }
}

private suspend fun PullTransport.form(path: String, vararg params: Pair<String, String>): JsonObject {
    val form = FormBody.Builder().add("client_id", CLIENT)
    for ((key, value) in params) form.add(key, value)
    val reply = send(Request.Builder().url("https://github.com/login/$path").header("Accept", "application/json")
        .header("User-Agent", "dsh-go").post(form.build()).build())
    when (reply.status) {
        401 -> throw PullError(PullFailure.Unauthorized)
        403 -> throw PullLoginError(PullLoginIssue.Rejected)
        200, 400 -> Unit
        else -> throw PullError()
    }
    val json = reply.json as? JsonObject ?: throw PullError()
    if (json.field("error") in setOf("incorrect_client_credentials", "device_flow_disabled"))
        throw PullLoginError(PullLoginIssue.Unconfigured)
    return json
}

/** One isolated device grant per original Flutter purpose. No lookup outside its own key. */
internal class PullAccount(
    store: SecretStore, private val http: PullTransport = PullNetwork,
    private val now: () -> Long = System::currentTimeMillis,
    private val wait: suspend (Long) -> Unit = { delay(it) },
    val binding: GithubBinding = GithubBinding.Pulls,
) {
    private val keys = NamespacedSecretStore(store, binding.prefix)
    private val changes = Mutex()
    private var generation = 0L
    var grant by mutableStateOf<PullGrant?>(null)
        private set
    var restored by mutableStateOf(false)
        private set
    var dirty by mutableStateOf(false)
        private set

    suspend fun restore() = changes.withLock {
        if (!restored) {
            // Never upgrade the old tools grant to the v2 scopes implicitly.
            if (binding == GithubBinding.Tools) try { keys.delete("account.v1") }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* An unavailable legacy entry cannot grant access. */ }
            grant = try { keys.read(binding.key)?.let { PullGrant.decode(it) } }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
            restored = true
        }
    }

    private suspend fun save(next: PullGrant) {
        dirty = try { keys.write(binding.key, next.encode()); false }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { true } // In-memory only until encrypted storage recovers.
    }

    suspend fun signOut(expected: PullGrant) = changes.withLock {
        if (grant?.session !== expected.session) return@withLock
        withContext(NonCancellable) {
            // Keep the displayed identity if the encrypted record could not be deleted.
            keys.delete(binding.key)
            generation++
            grant = null
            dirty = false
        }
    }

    suspend fun fresh(expected: PullGrant, refused: Boolean = false) = changes.withLock {
        if (grant !== expected) return@withLock
        if (!refused && !expected.due(now()) && !expected.expired(now())) {
            if (dirty) save(expected)
            return@withLock
        }
        // A consumed rotating refresh token must not be restored if a panel closes mid-request.
        withContext(NonCancellable) {
            val next = try { expected.rotate(http, now) } catch (error: PullError) {
                if (error.failure != PullFailure.Unauthorized) throw error
                null
            }
            if (next == null) {
                generation++
                grant = null
                dirty = false
                runCatching { keys.delete(binding.key) }
            } else {
                save(next)
                grant = next
            }
            Unit
        }
    }

    /** The local process cannot report a 401 back to the UI. Validate before binding and
     * only bind a replacement after checking that it still belongs to this login. */
    suspend fun syncTools(bind: (String?) -> Boolean): Boolean {
        check(binding == GithubBinding.Tools)
        restore()
        val original = grant ?: return bind(null)
        fresh(original)
        val checked = grant ?: return bind(null)
        if (original.session !== checked.session) return false
        if (!checked.validate(http)) {
            fresh(checked, refused = true)
            val next = grant ?: return bind(null)
            if (next.session !== original.session) return false
            if (!next.validate(http)) {
                if (grant === next) signOut(next)
                return bind(null)
            }
        }
        val verified = grant
        currentCoroutineContext().ensureActive()
        return changes.withLock {
            if (grant !== verified || verified == null || verified.session !== original.session) false
            else verified.bindTools(bind)
        }
    }

    suspend fun signIn(current: () -> Boolean, show: (PullUserCode) -> Unit) {
        val ticket = changes.withLock {
            if (!restored || grant != null || !current()) return
            ++generation
        }
        val job = currentCoroutineContext().job
        fun live() = job.isActive && current() && generation == ticket
        fun verify() { if (!live()) throw CancellationException() }
        val code = http.form("device/code", "scope" to binding.scope)
        verify()
        val device = code.field("device_code")?.takeIf { it.length <= 255 && it.none(Char::isISOControl) } ?: throw PullError()
        val user = code.field("user_code")?.takeIf { it.matches(Regex("[A-Z0-9-]{1,32}")) } ?: throw PullError()
        val uri = URI(code.field("verification_uri") ?: throw PullError())
        if (uri.scheme != "https" || !uri.host.equals("github.com", true) || uri.port != -1 || uri.userInfo != null)
            throw PullError()
        val ttl = code.id("expires_in")?.takeIf { it <= 86_400 } ?: throw PullError()
        val deadline = now() + ttl * 1000
        var interval = (code.expiry("interval") ?: 5L).coerceAtMost(ttl) * 1000
        show(PullUserCode(user, uri.toString()))
        var response: JsonObject
        while (true) {
            wait(interval.coerceAtMost((deadline - now()).coerceAtLeast(0L)))
            verify()
            if (now() >= deadline) throw PullLoginError(PullLoginIssue.Expired)
            response = http.form("oauth/access_token", "device_code" to device,
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")
            verify()
            when (response.field("error")) {
                "authorization_pending" -> continue
                "slow_down" -> { interval += 5000; continue }
                "expired_token" -> throw PullLoginError(PullLoginIssue.Expired)
                "access_denied" -> throw PullLoginError(PullLoginIssue.Denied)
                null -> break
                else -> throw PullError()
            }
        }
        val signedIn = PullGrant.identify(http, response, now())
        changes.withLock {
            verify()
            withContext(NonCancellable) {
                save(signedIn)
                if (live()) grant = signedIn else {
                    dirty = false
                    keys.delete(binding.key)
                }
            }
        }
    }

    companion object {
        private var shared: PullAccount? = null
        @Synchronized fun onDevice(context: Context) = shared
            ?: PullAccount(FlutterSecureSecretStore(context.applicationContext)).also { shared = it }
    }
}
