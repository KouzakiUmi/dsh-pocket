package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val hostIdFormat = Regex("[A-Za-z0-9_-][A-Za-z0-9_.:-]{0,191}")

/**
 * Optional owner of local display preferences, from the authenticated deviceHub/list call.
 * Do not use a port, currentDeviceId, credential or an entry from the device list as a fallback.
 * This identifier grants no access and never participates in session binding.
 */
suspend fun DshCarrier.preferenceHostId(): String? {
    val endpoint = "deviceHub/list"
    if (!allowsEndpoint(endpoint)) return null
    val response = call(endpoint, timeout = 3.seconds) as? DshRpcResult.Ok ?: return null
    val result = response.value as? JsonObject ?: return null
    val id = result["hostId"] as? JsonPrimitive ?: return null
    return id.content.takeIf { id.isString && hostIdFormat.matches(it) }
}
