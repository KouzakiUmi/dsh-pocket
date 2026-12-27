package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentFeedLink
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/**
 * An ephemeral phone node shared only by explicitly joined Agent Hosts. Its links carry
 * presence, room logs, talk and addressed inter-host traffic. A session feed or RPC is
 * never routed. Both ends keep their own cursors and acknowledgements.
 */
internal class HiveMesh {
    val id = "pocket-" + UUID.randomUUID().toString().take(8)
    private val boot = UUID.randomUUID().toString().take(8)
    private var sequence = 0L
    private val ports = linkedMapOf<String, Port>()
    private val cards = mutableMapOf<String, JsonArray>()
    private val streams = mutableMapOf<Pair<Port, Int>, Stream>()
    private val incoming = mutableMapOf<Pair<Port, Int>, Stream>()
    private class Stream(val reader: Port, val channel: Int, val source: Port, val upstream: Int)
    private class Port(val link: AgentFeedLink, val next: () -> Int) {
        val queue = Channel<JsonArray>(Channel.UNLIMITED)
        fun send(frame: JsonArray) { queue.trySend(frame) }
    }

    private fun JsonArray.field(at: Int) = (getOrNull(at) as? JsonPrimitive)?.contentOrNull
    private fun JsonArray.channel(value: Int) = JsonArray(toMutableList().also { it[1] = JsonPrimitive(value) })
    private fun gone(ch: Int) = buildJsonArray { add("data"); add(ch); add(JsonNull) }

    @Synchronized
    fun join(link: AgentFeedLink, scope: CoroutineScope, next: () -> Int, fail: () -> Unit) {
        check(link.host !in ports && link.host != id)
        val port = Port(link, next)
        ports[link.host] = port
        scope.launch {
            try {
                for (frame in port.queue) link.send(frame)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fail()
            }
        }
        for ((host, card) in cards) if (host != link.host) port.send(card)
        announce()
    }

    private fun announce() {
        val card = buildJsonArray {
            add("node"); add(id); add(++sequence)
            addJsonArray { ports.keys.forEach { add(it) } }
            add(boot)
        }
        for (port in ports.values) port.send(card)
    }

    @Synchronized
    fun leave(link: AgentFeedLink) {
        val port = ports[link.host]?.takeIf { it.link === link } ?: return
        ports.remove(link.host)
        port.queue.cancel()
        for (stream in streams.values.toList()) {
            if (stream.source === port) {
                stream.reader.send(gone(stream.channel))
                forget(stream)
            } else if (stream.reader === port) {
                stream.source.send(buildJsonArray { add("close"); add(stream.upstream) })
                forget(stream)
            }
        }
        if (ports.isEmpty()) cards.clear() else announce()
    }

    private fun forget(stream: Stream) {
        streams.remove(stream.reader to stream.channel)
        incoming.remove(stream.source to stream.upstream)
    }

    private fun route(owner: String): Port? {
        ports[owner]?.let { return it }
        val seen = mutableSetOf(id, owner)
        val queue = ArrayDeque(listOf(owner))
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            val neighbours = cards[at]?.getOrNull(3) as? JsonArray ?: continue
            for (neighbour in neighbours) {
                val other = (neighbour as? JsonPrimitive)?.contentOrNull ?: continue
                if (other in seen || (cards[other]?.getOrNull(3) as? JsonArray)?.contains(JsonPrimitive(at)) != true) continue
                ports[other]?.let { return it }
                seen.add(other)
                queue.addLast(other)
            }
        }
        return null
    }

    /** Returns true for a served channel. Locally opened subscriptions keep their original channel. */
    @Synchronized
    fun receive(link: AgentFeedLink, frame: JsonArray): Boolean {
        val port = ports[link.host]?.takeIf { it.link === link } ?: return true
        val type = frame.field(0)
        if (type == "node") {
            val host = frame.field(1) ?: return true
            val seq = frame.field(2)?.toLongOrNull() ?: return true
            if (host == id || host.isBlank() || '/' in host || frame.getOrNull(3) !is JsonArray) return true
            if (seq > (cards[host]?.field(2)?.toLongOrNull() ?: -1L)) {
                cards[host] = frame
                for (peer in ports.values) if (peer !== port && peer.link.host != host) peer.send(frame)
            }
            return false
        }
        val ch = frame.field(1)?.toIntOrNull() ?: return true
        when (type) {
            "open" -> {
                val name = frame.field(2).orEmpty()
                val upstream = if (allowed.matches(name)) route(name.substringBefore('/')) else null
                streams[port to ch]?.let {
                    it.source.send(buildJsonArray { add("close"); add(it.upstream) })
                    forget(it)
                }
                if (upstream == null || upstream === port || frame.getOrNull(3) !is JsonObject) {
                    port.send(gone(ch))
                } else {
                    val stream = Stream(port, ch, upstream, upstream.next())
                    streams[port to ch] = stream
                    incoming[upstream to stream.upstream] = stream
                    upstream.send(frame.channel(stream.upstream))
                }
            }
            "data" -> {
                val stream = incoming[port to ch] ?: return false
                stream.reader.send(frame.channel(stream.channel))
                if (frame.getOrNull(2) == JsonNull) forget(stream)
            }
            "close", "ack" -> {
                val stream = streams[port to ch] ?: return true
                stream.source.send(frame.channel(stream.upstream))
                if (type == "close") forget(stream)
            }
            else -> return false
        }
        return true
    }

    private val allowed = Regex("""[^/]+/(?:hive|talk|(?:t|to)/.+)""")
}
