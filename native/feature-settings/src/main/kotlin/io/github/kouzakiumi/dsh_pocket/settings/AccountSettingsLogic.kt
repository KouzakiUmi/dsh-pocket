package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*

internal fun accountOrigin(raw: String): String? {
    val origin = raw.removeSuffix("/")
    val match = Regex("""http://(?:127\.0\.0\.1|localhost|\[::1]):([1-9][0-9]{0,4})""").matchEntire(origin)
        ?: return null
    return origin.takeIf { match.groupValues[1].toInt() <= 65535 }
}

/** Account links are browser destinations. Never pass a cookie, token, arbitrary
 * Host URL or an unvalidated return destination to an Android intent. */
internal fun accountLink(value: String?, page: String): String? {
    if (value == null || value.length !in 1..4096) return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.rawAuthority !in setOf("platform.deepseek.com", "platform.deepseek.com:443") ||
        uri.rawFragment != null || uri.rawUserInfo != null) return null
    val path = uri.rawPath.removeSuffix("/")
    return value.takeIf {
        when (page) {
            "usage", "top_up" -> path == "/$page" && uri.rawQuery == null
            "authorize" -> path in setOf("/dsh/authorize", "/login") && uri.rawQuery.orEmpty().split('&').all { pair ->
                pair.isEmpty() || pair.matches(Regex("(?:authorize_id|theme|login_source)=[a-zA-Z0-9_.~-]{1,2048}"))
            }
            else -> false
        }
    }
}

private fun JsonObject.textField(key: String, limit: Int = 256) = this[key].presetString()
    ?.takeIf { it.length in 1..limit && it.isNotBlank() && it.none(Char::isISOControl) }

internal class AccountView(
    val signedIn: Boolean,
    val changed: Boolean,
    val attempt: String?,
    val phase: String?,
    val expires: Long?,
    val error: String?,
    val authorize: String?,
    val usage: String?,
    val topUp: String?,
) {
    val active get() = !signedIn && phase in setOf("initializing", "waiting-browser", "exchanging", "committing")

    /** A restored watch snapshot is not evidence that this UI completed a login.
     * Older engines drop the attempt from the credential-stored response. */
    fun setupResult(owned: String?, directStart: Boolean = false): Boolean? = when {
        !signedIn -> if (active) null else false
        phase != null && phase != "succeeded" -> null
        owned != null && (attempt == null || attempt == owned) -> true
        directStart && owned == null && attempt == null -> true
        else -> null
    }

    companion object {
        fun parse(raw: JsonElement?): AccountView {
            val data = raw.presetObject()
            val type = data["type"].presetString()
            val state = when (type) {
                null -> data
                "snapshot", "credentials-changed" -> data["state"].presetObject()
                else -> throw DshProtocolException("Unknown account update")
            }
            val status = state.textField("status")
            requirePreset(status == "credential-stored" || status == "signed-out")
            val links = state["links"] as? JsonObject
            val attempt = state["attempt"] as? JsonObject
            val id = attempt?.textField("id")
            val phase = attempt?.textField("phase")
            requirePreset(attempt == null || id != null && phase in setOf(
                "initializing", "waiting-browser", "exchanging", "committing", "succeeded", "expired", "failed", "cancelled"))
            return AccountView(
                status == "credential-stored", type == "credentials-changed", id, phase,
                attempt?.get("expiresAt").presetNumber(), attempt?.textField("errorCode"),
                if (phase == "waiting-browser" && status == "signed-out")
                    accountLink(attempt?.textField("authorizeUrl", 4096), "authorize") else null,
                accountLink(links?.textField("usageUrl", 4096), "usage"),
                accountLink(links?.textField("topUpUrl", 4096), "top_up"),
            )
        }
    }
}

internal class AccountProfile(val id: String?, val name: String?, val contact: String?, val avatarUrl: String? = null) {
    val portrait = AccountPortrait()
}
internal class AccountWallets(
    val recharge: List<String>,
    val bonus: List<String>,
    val balance: ChatBalance? = null,
)

/** Sum each currency before rounding. Positive sub-cent balances and debts
 * have different display rules in Platform Web. Keep decimal strings exact. */
private fun walletSums(wallets: JsonElement?): Map<String, BigDecimal> {
    val rows = wallets as? JsonArray ?: error("Missing wallet list")
    require(rows.size <= 256)
    val sums = linkedMapOf<String, BigDecimal>()
    for (row in rows) {
        val wallet = row.presetObject()
        val currency = requireNotNull(wallet.textField("currency", 12))
        require(currency.all { it in 'A'..'Z' })
        val amount = requireNotNull(wallet.textField("balance", 100)).toBigDecimal()
        require(amount.scale() in -100..100)
        sums[currency] = (sums[currency] ?: BigDecimal.ZERO) + amount
    }
    return sums
}

internal fun walletLines(wallets: JsonElement?) = formatWalletLines(walletSums(wallets))

private fun formatWalletLines(sums: Map<String, BigDecimal>): List<String> {
    val format = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))
    val cent = BigDecimal("0.01")
    return sums.map { (currency, amount) ->
        val symbol = when (currency) { "CNY" -> "¥"; "USD" -> "\$"; else -> "$currency " }
        val text = when {
            amount.signum() < 0 -> format.format(amount.setScale(2, RoundingMode.HALF_UP).min(-cent))
            amount.signum() > 0 && amount < cent -> "<0.01"
            else -> format.format(amount.setScale(2, RoundingMode.DOWN))
        }
        symbol + text
    }.ifEmpty { listOf("¥0.00") }
}

internal fun accountWallets(recharge: JsonElement?, bonus: JsonElement?): AccountWallets {
    val paid = walletSums(recharge)
    val granted = walletSums(bonus ?: JsonArray(emptyList()))
    val currencies = paid.keys + granted.keys
    val balance = (currencies.firstOrNull { it == "CNY" } ?: currencies.firstOrNull())?.let { currency ->
        val a = paid[currency] ?: BigDecimal.ZERO
        val b = granted[currency] ?: BigDecimal.ZERO
        ChatBalance(currency, a + b, a, b)
    }
    return AccountWallets(formatWalletLines(paid), formatWalletLines(granted), balance)
}

private fun Exception.absent(endpoint: String) = when (this) {
    is DshHttpException -> statusCode == 404
    is DshRemoteException -> code == "gateway/invocation-unavailable" && details?.get("endpoint").presetString() == endpoint
    else -> false
}

/** The caller supplies the verified managed-engine connection, never a remote
 * tunnel. DSH keeps the PKCE exchange, callback route and stored grant. */
internal class AccountService(
    val host: PresetHost, localOrigin: String, private val version: String, private val locale: String,
) {
    private val origin = accountOrigin(localOrigin)
    val supported = origin != null && host.carrier.kind == "http" && host.allows("account/getState")

    private suspend fun rpc(endpoint: String, args: JsonObject = JsonObject(emptyMap())): JsonElement? {
        if (!supported) presetFail(PresetIssue.Unavailable)
        return host.request(endpoint, args, 15.seconds)
    }

    private suspend fun readRpc(endpoint: String, args: JsonObject = JsonObject(emptyMap())): JsonElement? {
        if (!supported) presetFail(PresetIssue.Unavailable)
        return host.read(endpoint, args, 15.seconds)
    }

    private fun clientArgs() = buildJsonObject {
        putJsonObject("client") {
            put("version", version)
            put("locale", locale)
            put("timezoneOffsetSeconds", TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000)
        }
    }

    suspend fun state(retryStartup: Boolean = true) =
        AccountView.parse(if (retryStartup) readRpc("account/getState") else rpc("account/getState"))
    suspend fun start() = AccountView.parse(rpc("account/startSignIn", buildJsonObject {
        put("client", clientArgs().getValue("client"))
        put("callbackOrigin", origin)
        put("loginSource", "web")
    }))

    suspend fun cancel(view: AccountView): AccountView {
        requirePreset(view.active)
        return AccountView.parse(rpc("account/cancelSignIn", buildJsonObject { put("attemptId", view.attempt) }))
    }

    suspend fun profile(retryStartup: Boolean = true): AccountProfile? = host.optional {
        val reply = (if (retryStartup) readRpc("account/getProfile", clientArgs()) else rpc("account/getProfile", clientArgs())).presetObject()
        requirePreset(reply.textField("status") == "ready")
        val user = reply["value"].presetObject()
        AccountProfile(user.textField("id"), user.textField("name")?.trim(),
            user.textField("contact")?.trim()?.takeIf { '*' in it }, avatarUrl(user.textField("avatarUrl", 4096)?.trim()))
    }

    suspend fun balance(retryStartup: Boolean = true): AccountWallets? = host.optional {
        val reply = (if (retryStartup) readRpc("account/getBalance", clientArgs()) else rpc("account/getBalance", clientArgs())).presetObject()
        requirePreset(reply.textField("status") == "ready")
        accountWallets(reply["value"], reply["bonusWallets"])
    }

    suspend fun running(retryStartup: Boolean = true): Boolean? = host.optional {
        (if (retryStartup) readRpc("account/hasRunningAccountTasks") else rpc("account/hasRunningAccountTasks")).presetFlag()
    }

    suspend fun signOut(expectedId: String?, wasRunning: Boolean?, current: () -> Boolean): AccountView {
        if (!current() || !state(retryStartup = false).signedIn || expectedId != profile(retryStartup = false)?.id ||
            (wasRunning == false && running(retryStartup = false) != false) || !current()) presetFail(PresetIssue.Conflict)
        val result = AccountView.parse(rpc("account/signOut", clientArgs()))
        if (result.signedIn || state(retryStartup = false).signedIn) presetFail(PresetIssue.Unconfirmed)
        return result
    }

    suspend fun initializeModel() {
        val modern = "models/initializeDefaultModel"
        if (host.allows(modern)) {
            try {
                rpc(modern)
                return
            } catch (error: Exception) {
                if (!error.absent(modern)) throw error
            }
        }
        rpc("session/initializeDefaultModel")
    }

    /** Account updates do not own the chat link. Closing this page closes only its
     * watch. The next subscription begins with a new, complete account snapshot. */
    suspend fun watch(update: (AccountView) -> Unit) {
        if (!supported || !host.allows("account/watch")) return
        host.verify()
        val link = host.carrier.openLink()
        val stream = UUID.randomUUID().toString()
        val frames = Channel<JsonElement?>(8)
        try {
            host.verify()
            link.start({ frame ->
                if (frame["streamId"].presetString() == stream) when (frame["type"].presetString()) {
                    "item" -> if (!frames.trySend(frame["value"]).isSuccess) frames.close()
                    "end", "error" -> frames.close()
                }
            }, { _, _ -> frames.close() })
            link.open(stream, "account/watch", buildJsonObject { putJsonObject("args") {} })
            for (frame in frames) {
                host.verify()
                update(AccountView.parse(frame))
            }
        } finally {
            frames.cancel()
            runCatching { link.cancel(stream) }
            withContext(NonCancellable) { runCatching { link.close(1000, "account watch closed") } }
        }
    }
}
