package io.github.kouzakiumi.dsh_pocket.terminal

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject

/** One explicit opening, scoped to the very login which answered the capability request. */
class AgentTerminal internal constructor(
    internal val carrier: DshCarrier,
    internal val owner: String,
    internal val cwd: String?,
    input: String?,
    internal val current: () -> Boolean,
) {
    private var initial = input
    internal fun takeInput(): String? = initial.also { initial = null }
}

private val hostOperations = listOf("capabilities", "environment", "list", "create", "retain", "follow", "write", "resize")
private val missingCapability = setOf("gateway/method-not-found", "remote/method-not-found", "remote/unknown-method")

internal fun DshCarrier.hostTerminalEndpoints() = hostOperations.all { allowsEndpoint("hostTerminal/$it") }

fun DshCarrier.sessionTerminalEndpoints() = TerminalApi(this).supported &&
    listOf("list", "create", "retain", "environment").all { allowsEndpoint("terminal/$it") }

/** Passive permission check. The capability RPC and terminal creation require an explicit tap. */
fun DshCarrier.canRequestAgentTerminal(): Boolean = allowsEndpoint("hostTerminal/capabilities") &&
    (hostTerminalEndpoints() || sessionTerminalEndpoints())

/** An explicitly verified session never negotiates a different owner, including @host. */
fun sessionTerminal(carrier: DshCarrier, owner: String, current: () -> Boolean): AgentTerminal {
    require(owner.isNotBlank() && owner != HOST_TERMINAL_OWNER)
    check(current() && carrier.sessionTerminalEndpoints())
    return AgentTerminal(carrier, owner, null, null, current)
}

/**
 * Only an explicit legacy Host can borrow the current DSH terminal owner. A denied capability,
 * transport problem or malformed response must not create another conversation or open a shell.
 */
suspend fun agentTerminal(
    carrier: DshCarrier, cwd: String?, command: String? = null, current: () -> Boolean,
    legacyOwnsFolder: Boolean = false,
    legacySession: suspend () -> String?,
): AgentTerminal {
    suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        check(current())
    }
    checkOwner()
    val folder = cwd?.takeIf { it.isNotEmpty() }
    require(folder == null || folder.none(Char::isISOControl))
    require(command == null || command.none(Char::isISOControl))
    if (!carrier.allowsEndpoint("hostTerminal/capabilities")) {
        throw DshRemoteException("TERMINAL_DISABLED", "Host terminal unavailable")
    }
    val available = readWhenReady(current) {
        when (val result = carrier.call("hostTerminal/capabilities", JsonObject(emptyMap()))) {
            is DshRpcResult.Ok -> (result.value as? JsonObject)?.flag("hostTerminal")
                ?: throw DshProtocolException("Invalid Host terminal capability")
            is DshRpcResult.Error -> if (result.error.code in missingCapability) false else throw result.error
        }
    }
    checkOwner()
    if (available) {
        if (!carrier.hostTerminalEndpoints()) throw DshRemoteException("TERMINAL_DISABLED", "Host terminal unavailable")
        return AgentTerminal(carrier, HOST_TERMINAL_OWNER, folder, command, current)
    }
    if (!carrier.sessionTerminalEndpoints()) throw DshRemoteException("TERMINAL_DISABLED", "Conversation terminal unavailable")
    // A DSH draft can own a session in its exact workspace. Reuse that session's tabs
    // without sending a shell command. Agent login still needs its own fresh tab below.
    if (legacyOwnsFolder) {
        require(command == null)
        val owner = legacySession()
        checkOwner()
        require(!owner.isNullOrBlank() && owner != HOST_TERMINAL_OWNER)
        return AgentTerminal(carrier, owner, folder, null, current)
    }
    val input = buildString {
        // POSIX single-quote escaping. Never accept line breaks or terminal control sequences.
        if (folder != null) {
            require(!folder.startsWith('-'))
            append("cd '").append(folder.replace("'", "'\\''")).append("'\n")
        }
        if (command != null) append(command) // The user presses Enter.
    }
    val owner = legacySession()
    checkOwner()
    require(!owner.isNullOrBlank() && owner != HOST_TERMINAL_OWNER)
    return AgentTerminal(carrier, owner, null, input.takeIf(String::isNotEmpty), current)
}
