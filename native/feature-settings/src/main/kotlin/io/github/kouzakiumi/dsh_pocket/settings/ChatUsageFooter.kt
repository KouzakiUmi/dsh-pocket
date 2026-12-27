package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.sessionPercent
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.text.DateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal data class QuotaWindow(val id: String, val percent: Double, val seconds: Long?, val reset: Instant?) {
    fun label(s: L10n): String {
        if (id == "primary" || id == "secondary") {
            if (seconds == 18_000L) return s.activityQuotaFiveHour
            if (seconds == 604_800L) return s.activityQuotaSevenDay
        }
        return when (id) {
            "primary" -> s.activityQuotaPrimary
            "secondary" -> s.activityQuotaSecondary
            "five_hour" -> s.activityQuotaFiveHour
            "seven_day" -> s.activityQuotaSevenDay
            "seven_day_sonnet" -> s.activityQuotaSevenDaySonnet
            "seven_day_opus" -> s.activityQuotaSevenDayOpus
            else -> id
        }
    }
}

internal enum class QuotaStatus { Balance, Hidden, Loading, Ready, Unsupported, SignedOut, Unavailable, Auth, Denied, Network, Limited }
internal data class ChatQuota(val status: QuotaStatus, val windows: List<QuotaWindow> = emptyList())

internal fun quotaReply(provider: String, raw: JsonElement?): ChatQuota {
    val unavailable = ChatQuota(QuotaStatus.Unavailable)
    val data = raw as? JsonObject ?: return unavailable
    if (data["provider"].presetString() != provider) return unavailable
    return when (data["status"].presetString()) {
        "unsupported" -> ChatQuota(QuotaStatus.Unsupported)
        "not_signed_in" -> ChatQuota(QuotaStatus.SignedOut)
        "unavailable" -> ChatQuota(when (data["reason"].presetString()) {
            "expired", "auth_required" -> QuotaStatus.Auth
            "permission_denied" -> QuotaStatus.Denied
            "network" -> QuotaStatus.Network
            "rate_limited" -> QuotaStatus.Limited
            else -> QuotaStatus.Unavailable
        })
        "ok" -> {
            val rows = data["windows"] as? JsonArray ?: return unavailable
            if (rows.isEmpty()) return unavailable
            ChatQuota(QuotaStatus.Ready, rows.map { row ->
                val window = row as? JsonObject ?: return unavailable
                val id = window["id"].presetString()?.takeIf { it.isNotBlank() } ?: return unavailable
                val percent = (window["usedPercent"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                    ?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return unavailable
                val reset = window["resetAt"].presetString()?.let { text ->
                    runCatching { Instant.parse(text).also { it.toEpochMilli() } }.getOrNull()
                }
                QuotaWindow(id, percent, window["windowSeconds"].presetNumber()?.takeIf { it > 0 }, reset)
            })
        }
        else -> unavailable
    }
}

internal fun quotaSource(provider: String?, workOnly: Boolean) = when {
    workOnly -> QuotaStatus.Balance
    provider == "openai-siwc" -> QuotaStatus.Hidden
    provider == "openai-codex" || provider == "anthropic" -> QuotaStatus.Loading
    else -> QuotaStatus.Balance
}

/** Names alone do not imply a subscription. Never request OAuth usage for an API-key route. */
internal suspend fun readChatQuota(host: PresetHost, provider: String, workOnly: Boolean): ChatQuota {
    val source = quotaSource(provider, workOnly)
    if (source != QuotaStatus.Loading) return ChatQuota(source)
    val unavailable = ChatQuota(QuotaStatus.Unavailable)
    return try {
        val settings = host.request("settings/describe").presetObject()
        val namespace = (settings["namespaces"] as? JsonArray)?.filterIsInstance<JsonObject>()
            ?.singleOrNull { it["ns"].presetString() == "llm-pi-ai" } ?: return unavailable
        val routes = namespace["value"].presetObject()["providers"].presetObject()
        val profile = routes[provider] as? JsonObject ?: return unavailable
        val ref = profile["apiKeyEnv"]
        if (ref != null && ref !is JsonNull && ref.presetString() != "") return ChatQuota(QuotaStatus.Balance)
        if (!host.allows("appAuth/usage")) return ChatQuota(QuotaStatus.Unsupported)
        quotaReply(provider, host.request("appAuth/usage", buildJsonObject { put("provider", provider) }))
    } catch (error: CancellationException) {
        throw error
    } catch (error: DshRemoteException) {
        if (error.code in setOf("gateway/method-not-found", "gateway/not-found", "gateway/invocation-unavailable")) {
            ChatQuota(QuotaStatus.Unsupported)
        } else unavailable
    } catch (_: Exception) { unavailable }
}

@Composable
fun ChatUsageFooter(
    carrier: DshCarrier, s: L10n, provider: String?, workOnly: Boolean, current: () -> Boolean,
) {
    val source = quotaSource(provider, workOnly)
    if (source == QuotaStatus.Hidden) return
    if (source == QuotaStatus.Balance || provider == null) {
        BalanceCard(s)
        return
    }
    val host = remember(PresetOwnerKey(carrier), provider) { PresetHost(carrier, current) }
    DisposableEffect(host) { onDispose { host.retire() } }
    var revision by remember(host) { mutableIntStateOf(0) }
    var quota by remember(host, revision) { mutableStateOf(ChatQuota(QuotaStatus.Loading)) }
    LaunchedEffect(host, revision) {
        val result = readChatQuota(host, provider, workOnly)
        if (host.live()) quota = result
    }
    if (quota.status == QuotaStatus.Balance) {
        BalanceCard(s)
        return
    }
    Column(Modifier.fillMaxWidth().testTag("subscription-quota"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val label = if (provider == "openai-codex") "Codex" else "Claude"
        Text(label + " · " + s.activityQuotaTitle, style = MaterialTheme.typography.titleMedium)
        Surface(shape = DshThemeTokens.style.groupShape(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (quota.status == QuotaStatus.Ready) {
                    val dates = DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT, Locale.forLanguageTag(s.locale.tag))
                    for (window in quota.windows) Column {
                        Text(window.label(s))
                        Text(s.activityQuotaUsed(sessionPercent(window.percent / 100)))
                        window.reset?.let { Text(s.activityQuotaReset(dates.format(Date.from(it)))) }
                    }
                } else Text(when (quota.status) {
                    QuotaStatus.Loading -> s.activityQuotaLoading
                    QuotaStatus.SignedOut -> s.activityQuotaSignedOut
                    QuotaStatus.Unsupported -> s.activityQuotaUnsupported
                    QuotaStatus.Auth -> s.activityQuotaAuthError
                    QuotaStatus.Denied -> s.activityQuotaPermissionDenied
                    QuotaStatus.Network -> s.activityQuotaNetworkError
                    QuotaStatus.Limited -> s.activityQuotaRateLimited
                    else -> s.activityQuotaUnavailable
                })
            }
        }
        TextButton({
            if (host.live() && quota.status != QuotaStatus.Loading) {
                quota = ChatQuota(QuotaStatus.Loading)
                revision++
            }
        }, Modifier.align(Alignment.End).testTag("quota-refresh"), enabled = quota.status != QuotaStatus.Loading) {
            Text(s.activityQuotaRefresh)
        }
    }
}
