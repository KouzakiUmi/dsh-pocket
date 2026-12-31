package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

internal const val BALANCE_THRESHOLD_KEY = "low_balance_threshold"
internal const val BALANCE_TOP_UP = "https://platform.deepseek.com/top_up"
internal val balanceThresholds = listOf(0.0, 1.0, 5.0, 10.0, 20.0, 50.0)
private const val BALANCE_URL = "https://api.deepseek.com/user/balance"

internal class ChatBalance(
    val currency: String,
    val total: BigDecimal,
    val paid: BigDecimal? = null,
    val granted: BigDecimal? = null,
    val available: Boolean = true,
) {
    val symbol get() = if (currency == "USD") "$" else "¥"
    fun money(value: BigDecimal = total) = symbol + value.setScale(2, RoundingMode.HALF_UP).toPlainString()
}

internal enum class BalanceStatus { Unknown, Ready, Invalid, Unavailable, NoKey }
internal enum class BalanceRead { Reminder, AccountKey, Wallet }
internal data class BalanceReply(val status: BalanceStatus, val balance: ChatBalance? = null)
internal data class BalanceState(
    val status: BalanceStatus = BalanceStatus.Unknown,
    val balance: ChatBalance? = null,
    val hasKey: Boolean = false,
    val threshold: Double = 5.0,
    val dismissed: Boolean = false,
    val loading: Boolean = false,
) {
    val low get() = balance?.let {
        status != BalanceStatus.NoKey && (!it.available || threshold > 0 && it.total < BigDecimal.valueOf(threshold))
    } == true
    val showBanner get() = threshold > 0 && low && !dismissed

    fun thresholdText(value: Double): String {
        val amount = BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros()
        return (balance?.symbol ?: "¥") + amount.toPlainString()
    }
}

private val unavailable = BalanceReply(BalanceStatus.Unavailable)

internal fun balanceReply(code: Int, text: String): BalanceReply {
    if (code == 401 || code == 403) return BalanceReply(BalanceStatus.Invalid)
    if (code != 200) return unavailable
    return try {
        val root = Json.parseToJsonElement(text).jsonObject
        val entries = root["balance_infos"]?.jsonArray?.filterIsInstance<JsonObject>() ?: return unavailable
        val info = entries.firstOrNull { it["currency"].presetString() == "CNY" }
            ?: entries.firstOrNull() ?: return unavailable
        fun amount(name: String) = (info[name] as? JsonPrimitive)?.contentOrNull
            ?.takeIf { it.length <= 100 }?.toBigDecimalOrNull()?.takeIf { it.scale() in -100..100 }
        val balance = ChatBalance(
            info["currency"].presetString() ?: "CNY", amount("total_balance") ?: return unavailable,
            amount("topped_up_balance"), amount("granted_balance"), root["is_available"].presetFlag() != false,
        )
        BalanceReply(BalanceStatus.Ready, balance)
    } catch (_: Exception) {
        unavailable
    }
}

// A saved DeepSeek API key is never sent to the active provider route or to a redirect.
// Neither the key nor raw service failures enter Compose state.
private val balanceHttp by lazy {
    OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()
}

internal suspend fun fetchChatBalance(key: String): BalanceReply {
    if (key.length !in 1..4096 || key.any { it.code !in 33..126 }) return BalanceReply(BalanceStatus.Invalid)
    val request = Request.Builder().url(BALANCE_URL).header("Authorization", "Bearer $key")
        .header("Accept", "application/json").build()
    return suspendCancellableCoroutine { result ->
        val call = balanceHttp.newCall(request)
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = result.resume(unavailable)
            override fun onResponse(call: Call, response: Response) {
                val reply = try {
                    response.use {
                        balanceReply(it.code, if (it.code == 200) it.peekBody(64L * 1024L).string() else "")
                    }
                } catch (_: Exception) {
                    unavailable
                }
                result.resume(reply)
            }
        })
    }
}

/** Lives with one verified login. Chat, settings and the usage sheet share the same minute limit. */
internal class BalanceController(
    private val scope: CoroutineScope,
    private val current: () -> Boolean,
    private val readKey: suspend () -> String?,
    private val account: suspend () -> BalanceReply,
    private val readThreshold: suspend () -> Double?,
    private val saveThreshold: suspend (Double) -> Unit,
    private val clock: () -> Long,
    private val fetch: suspend (String) -> BalanceReply = ::fetchChatBalance,
) {
    var state by mutableStateOf(BalanceState())
        private set
    private var request: Job? = null
    private var purpose = BalanceRead.Reminder
    private var writing: Job? = null
    private var loaded = false
    private var retired = false
    private var keyFingerprint: ByteArray? = null
    private var lastAttempt: Long? = null

    fun setThreshold(value: Double) {
        if (retired || value !in balanceThresholds || !current()) return
        loaded = true
        state = state.copy(threshold = value, dismissed = false)
        val previous = writing
        writing = scope.launch {
            previous?.join()
            try {
                if (current()) saveThreshold(value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { /* The choice still applies for this run. */ }
        }
    }

    fun dismiss() {
        if (!retired && current()) state = state.copy(dismissed = true)
    }

    fun refresh(read: BalanceRead = BalanceRead.Wallet) {
        if (retired || !current()) return
        if (request?.isActive == true) {
            // An explicit visit while preferences load must not be lost to a skipped reminder.
            if (read > purpose) purpose = read
            return
        }
        purpose = read
        fun disabled() = purpose == BalanceRead.Reminder && (!loaded || state.threshold == 0.0)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!loaded) {
                    try {
                        val value = readThreshold()
                        if (!current()) return@launch
                        if (!loaded && value != null && value.isFinite() && value >= 0) state = state.copy(threshold = value)
                        loaded = true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) { /* Retry the preference before the next automatic check. */ }
                }
                if (!current() || disabled()) return@launch
                val key = readKey()?.trim()?.takeIf { it.isNotEmpty() }
                if (!current() || disabled()) return@launch
                // Keep no copy of the access token in the long-lived controller.
                val fingerprint = key?.let { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()) }
                if (!fingerprint.contentEquals(keyFingerprint)) {
                    keyFingerprint = fingerprint
                    lastAttempt = null
                    state = BalanceState(hasKey = key != null, threshold = state.threshold)
                }
                // AccountSettings already loads both wallets. Its API-key line only needs key data.
                if (purpose == BalanceRead.AccountKey && key == null) return@launch
                val now = clock()
                if (lastAttempt?.let { now - it in 0L until 60_000L } == true) return@launch
                lastAttempt = now
                state = state.copy(loading = true)
                val reply = if (key != null) fetch(key) else account()
                ensureActive()
                if (!current()) return@launch
                if (key != readKey()?.trim()?.takeIf { it.isNotEmpty() }) {
                    // A credential changed while the old request was in flight. Never publish its balance.
                    state = BalanceState(threshold = state.threshold)
                    lastAttempt = null
                    request = null
                    refresh(purpose)
                    return@launch
                }
                if (current()) state = state.copy(
                    status = reply.status, loading = false,
                    balance = if (reply.status == BalanceStatus.Unavailable && key != null) state.balance else reply.balance,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current()) state = state.copy(status = BalanceStatus.Unavailable, loading = false, balance = null)
            }
        }
        request = job
        job.start()
    }

    fun retire() {
        retired = true
        request?.cancel()
        keyFingerprint = null
    }
}
