package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.io.Closeable
import org.json.JSONObject

/** Listener for one generic business Remote stream multiplexed on the session socket. */
interface MuxStreamListener {
    fun onItem(value: Any?)

    /** Normal completion from the Host (`end` frame). Never reopen automatically. */
    fun onEnd()

    /** Stream-scoped refusal/failure (`error` frame or malformed item). Does not kill other streams. */
    fun onError()

    /** Permanent stream refusal. One-shot streams report failure; supervisors may stop retrying. */
    fun onRefused() = onError()

    /** The physical socket or mux was lost; the stream will not resume by itself. */
    fun onLost()
}

/**
 * Opens one logical stream on the live socket (queued until `$events` ready when needed).
 * Cancelling [Closeable] sends `cancel` once and releases callbacks. Implementations must
 * invoke no callback synchronously before this function returns.
 */
typealias MuxStreamOpener = (endpoint: String, args: JSONObject, listener: MuxStreamListener) -> Closeable
