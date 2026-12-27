package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Reuse the session command codecs without manufacturing a live chat subscription.
 * The settings page owns the generation and may only submit these two exact calls. */
private fun DshCarrier.presetCommands(sessionId: String, current: () -> Boolean) =
    SessionCommands(sessionId, SessionRpc { endpoint, args ->
        currentCoroutineContext().ensureActive()
        if (!current()) throw DshClosedException()
        if (endpoint !in setOf("commands/execute", "session/prompt") || !allowsEndpoint(endpoint)) {
            throw DshCarrierRefusedException("METHOD_NOT_ALLOWED", "Preset action unavailable")
        }
        val response = call(endpoint, args)
        currentCoroutineContext().ensureActive()
        if (!current()) throw DshClosedException()
        when (response) {
            is DshRpcResult.Error -> throw response.error
            is DshRpcResult.Ok -> response.value.also { value ->
                val reply = value as? JsonObject
                if (endpoint == "session/prompt" && (value == JsonPrimitive(false) ||
                        (reply != null && (("accepted" in reply && reply["accepted"] != JsonPrimitive(true)) ||
                            ("sessionId" in reply && reply["sessionId"] != JsonPrimitive(sessionId)))))) {
                    throw DshProtocolException("Creator prompt was not confirmed")
                }
            }
        }
    })

suspend fun DshCarrier.selectPermissionPreset(sessionId: String, preset: String, current: () -> Boolean) {
    selectPermissionPreset(sessionId, preset, current) {}
}

suspend fun DshCarrier.selectPermissionPreset(
    sessionId: String, preset: String, current: () -> Boolean, onCommand: (String) -> Unit,
) {
    require(preset.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}")))
    val result = presetCommands(sessionId, current).executeCommandResult("/permission $preset")
    if (!result.success) throw DshProtocolException("Command was not confirmed")
    result.commandId?.let(onCommand)
}

suspend fun DshCarrier.promptPresetCreator(
    sessionId: String,
    request: String,
    timeZone: String,
    current: () -> Boolean,
) {
    presetCommands(sessionId, current).prompt(request, timeZone = timeZone)
}
