package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.serialization.json.JsonObject

private fun Map<String, String>.dshEndpoint(): Pair<ProviderProtocol, String>? {
    listOf(
        "openai" to ProviderProtocol.Completions,
        "anthropic" to ProviderProtocol.Anthropic,
        "responses" to ProviderProtocol.Responses,
    ).forEach { (field, protocol) ->
        get(field)?.takeIf(String::isNotBlank)?.let { return protocol to it }
    }
    return null
}

internal fun channelFitsDsh(endpoints: Map<String, String>, models: List<String>): Boolean =
    models.isNotEmpty() && channelPreset(endpoints) == null && endpoints.dshEndpoint() != null

internal fun ChannelSummary.providerDraft(key: String): ProviderDraft {
    require(channelFitsDsh(endpoints, models))
    val (protocol, address) = checkNotNull(endpoints.dshEndpoint())
    val tags = Regex("""\[[^\]]*]$""")
    return ProviderDraft(name, protocol, protocol.normalize(address), normalizeProviderKey(key, required = true),
        models.map { it.replace(tags, "") }.distinct().map { ProviderModel(id = it) })
}

internal fun interface ChannelProviderLink {
    /** Applies the provider-side operation once. The caller records the returned route on the same channel. */
    suspend fun change(
        previous: ChannelSummary?, row: ChannelSummary, key: String?,
        verifyChannel: suspend () -> Unit,
    ): String?
}

internal class ChannelProviders(
    carrier: DshCarrier, local: ProviderLocalKeys?, workOnly: Boolean,
    private val current: () -> Boolean, private val changed: () -> Unit,
) : ChannelProviderLink {
    // Do not allow a stale login to advance from a settings read to a write or key mutation.
    private val api = ProviderApi(object : DshCarrier by carrier {
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            check(current())
            val reply = carrier.call(endpoint, args, timeout)
            check(current())
            return reply
        }
    }, local, workOnly)

    override suspend fun change(
        previous: ChannelSummary?, row: ChannelSummary, key: String?, verifyChannel: suspend () -> Unit,
    ): String? {
        val before = api.load()
        check(before.writable)
        val route = row.dshRoute
        val linked = before.profile(route)
        if (route != null && key != null) check(linked != null)
        if (linked != null) {
            // A route id alone is not authority to edit/delete an unrelated provider. Never follow
            // an Agent-side alias to another origin or one the person customized separately.
            val reviewed = checkNotNull(previous)
            val (protocol, url) = checkNotNull(reviewed.endpoints.dshEndpoint())
            check(reviewed.dshRoute == route && linked.name == reviewed.name && linked.headerNames.isEmpty() &&
                linked.protocol == protocol && linked.baseUrl == protocol.normalize(url))
        }
        verifyChannel()
        check(current())
        return try {
            if (key != null) api.save(before, linked?.id, row.providerDraft(key))
            else {
                check(route != null)
                if (linked != null) api.remove(before, linked.id)
                null
            }
        } finally {
            if (current()) changed()
        }
    }
}
