package io.github.kouzakiumi.dsh_pocket.terminal

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/* Models of the Host's `terminal` calls, ported from Dart `terminal_api.dart`. */

/** The owner of the Host's own terminals, used where a session id goes. */
const val HOST_TERMINAL_OWNER = "@host"

data class TerminalShell(val path: String, val name: String) {
    companion object {
        fun fromJson(json: JsonElement?): TerminalShell? {
            val map = json as? JsonObject ?: return null
            val path = map.text("path")?.takeIf { it.isNotEmpty() } ?: return null
            return TerminalShell(path, map.text("name") ?: path.substringAfterLast('/'))
        }
    }
}

/** The conversation's directory and the Host's limits; defaults match the Host's. */
data class TerminalEnvironment(
    val cwd: String = "",
    val maxInputBytes: Int = 65536,
    val maxBufferedBytes: Int = 2 * 1024 * 1024,
    val maxCols: Int = 500,
    val maxRows: Int = 200,
    val scrollback: Int = 1000,
) {
    internal fun size(cols: Int, rows: Int) =
        cols.coerceIn(2, maxCols.coerceIn(2, 1000)) to rows.coerceIn(1, maxRows.coerceIn(1, 500))

    companion object {
        fun fromJson(json: JsonElement?): TerminalEnvironment {
            val map = json as? JsonObject ?: return TerminalEnvironment()
            val defaults = TerminalEnvironment()
            fun positive(key: String, fallback: Int) = map.int(key)?.takeIf { it > 0 } ?: fallback
            return TerminalEnvironment(
                cwd = map.text("cwd").orEmpty(),
                maxInputBytes = positive("maxInputBytes", defaults.maxInputBytes),
                maxBufferedBytes = positive("maxBufferedBytes", defaults.maxBufferedBytes),
                maxCols = positive("maxCols", defaults.maxCols),
                maxRows = positive("maxRows", defaults.maxRows),
                scrollback = map.int("scrollback") ?: defaults.scrollback,
            )
        }
    }
}

enum class TerminalProcessState { RUNNING, EXITED, FAILED }

data class TerminalInfo(
    val id: String,
    val title: String,
    val shell: TerminalShell = TerminalShell("", ""),
    val cols: Int = 80,
    val rows: Int = 24,
    val state: TerminalProcessState = TerminalProcessState.RUNNING,
    val exitCode: Int? = null,
    /** `user` or `agent`; older Hosts do not say. */
    val origin: String? = null,
    val control: String? = null,
    val agentReleased: Boolean? = null,
    val cwd: String? = null,
    val sandboxMode: String? = null,
) {
    /** The first input takes such a terminal away from its Agent, for good. */
    val agentControlled: Boolean get() = origin == "agent" && control == "agent" && agentReleased != true
    val running: Boolean get() = state == TerminalProcessState.RUNNING

    companion object {
        fun fromJson(json: JsonElement?): TerminalInfo? {
            val map = json as? JsonObject ?: return null
            val id = map.text("id")?.takeIf { it.isNotEmpty() } ?: return null
            val shell = TerminalShell.fromJson(map["shell"]) ?: TerminalShell("", "")
            return TerminalInfo(
                id = id,
                title = map.text("title")?.trim()?.takeIf { it.isNotEmpty() } ?: shell.name,
                shell = shell,
                cols = map.int("cols")?.coerceIn(2, 1000) ?: 80,
                rows = map.int("rows")?.coerceIn(1, 500) ?: 24,
                state = when (map.text("state")) {
                    "exited" -> TerminalProcessState.EXITED
                    "failed" -> TerminalProcessState.FAILED
                    else -> TerminalProcessState.RUNNING
                },
                exitCode = map.int("exitCode"),
                origin = map.text("origin"),
                sandboxMode = map.text("sandboxMode"),
                control = map.text("control"),
                agentReleased = map.flag("agentReleased"),
                cwd = map.text("cwd"),
            )
        }

        fun listFromJson(json: JsonElement?): List<TerminalInfo> =
            (json as? JsonArray).orEmpty().mapNotNull { fromJson(it) }.distinctBy { it.id }
    }
}

/** Encoded frame bytes that may wait for the Host, plus the carrier's per-item envelope. */
data class TerminalInputWindow(val maxBytes: Int, val frameOverheadBytes: Int)

sealed interface TerminalFrame {
    /** The whole bounded screen; the first frame of every attachment. */
    data class Snapshot(
        val sequence: Long,
        val screen: String,
        val info: TerminalInfo,
        val writable: Boolean,
        val window: TerminalInputWindow?,
    ) : TerminalFrame

    data class Output(val sequence: Long, val data: String) : TerminalFrame
    data class Status(val info: TerminalInfo, val writable: Boolean) : TerminalFrame

    /** [refusal] is `read-only` or `not-running`. */
    data class Ack(val sequence: Long, val refusal: String?) : TerminalFrame

    companion object {
        /** Null for a frame this client does not know. */
        fun fromJson(json: JsonElement?): TerminalFrame? {
            val map = json as? JsonObject ?: return null
            val info = TerminalInfo.fromJson(map["info"])
            return when (map.text("type")) {
                "snapshot" -> info?.let {
                    val window = map["inputWindow"] as? JsonObject
                    val max = window?.int("maxBytes")?.takeIf { bytes -> bytes > 0 }
                    Snapshot(
                        map.long("sequence") ?: 0,
                        map.text("screen").orEmpty(),
                        it,
                        map.flag("writable") == true,
                        max?.let { bytes -> TerminalInputWindow(bytes, window.int("frameOverheadBytes") ?: 0) },
                    )
                }
                "output" -> map.long("sequence")?.let { Output(it, map.text("data").orEmpty()) }
                "state" -> info?.let { Status(it, map.flag("writable") == true) }
                "ack" -> map.long("sequence")?.let { Ack(it, map.text("refusal")) }
                else -> null
            }
        }
    }
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.flag(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

internal fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()

internal fun JsonObject.int(key: String): Int? =
    long(key)?.takeIf { it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt()
