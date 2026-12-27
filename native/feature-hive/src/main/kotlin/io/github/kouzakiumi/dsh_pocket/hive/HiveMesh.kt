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
    /** The downstream read survives the loss of its upstream. A forwarded message may
     * have arrived at the next hop without being acknowledged by the final recipient. */
    private class Stream(val reader: Port, val channel: Int, val feed: String, from: JsonObject) {
        val owner = feed.substringBefore('/')
        var source: Port? = null
        var upstream = 0
        private var initial: JsonObject? = from
        private var epoch = (from["epoch"] as? JsonPrimitive)?.contentOrNull
        private var mark = (from["mark"] as? JsonPrimitive)?.contentOrNull
        private var after = (from["after"] as? JsonPrimitive)?.longOrNull ?: 0L
        private var done = (from["done"] as? JsonPrimitive)?.longOrNull ?: after

        fun open() = buildJsonArray {
            add("open"); add(upstream); add(feed)
            val original = initial
            initial = null
            if (original != null) add(original) else addJsonObject {
                epoch?.let {
                    put("epoch", it)
                    put("after", after)
                    mark?.let { tag -> put("mark", tag) }
                    put("done", done)
                }
            }
        }

        fun advance(frame: JsonArray) {
            val entries = frame.getOrNull(2) as? JsonArray ?: return
            val meta = frame.getOrNull(3) as? JsonObject
            (meta?.get("epoch") as? JsonPrimitive)?.contentOrNull?.let {
                epoch = it
                after = (meta?.get("floor") as? JsonPrimitive)?.longOrNull ?: 0L
                done = 0
                mark = null
            }
            val last = entries.lastOrNull() as? JsonArray ?: return
            after = (last.getOrNull(0) as? JsonPrimitive)?.longOrNull ?: return
            val notes = last.getOrNull(2) as? JsonObject
            mark = (notes?.get("b") as? JsonPrimitive)?.contentOrNull
        }

        fun acknowledge(key: String?, position: Long) {
            if (epoch != key || key == null || position <= done || position > after) return
            done = position
            source?.send(buildJsonArray { add("ack"); add(upstream); add(key); add(done) })
        }
    }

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
        // A returning node learns even its previous card so a restart can advance its sequence.
        for (card in cards.values) port.send(card)
        announce()
        reroute()
    }

    private fun announce() {
        sequence = maxOf(System.currentTimeMillis(), sequence + 1)
        val card = buildJsonArray {
            add("node"); add(id); add(sequence)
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
        for (stream in streams.values.toList()) if (stream.reader === port) forget(stream)
        if (ports.isEmpty()) cards.clear() else announce()
        reroute()
    }

    private fun unlink(stream: Stream, close: Boolean = true) {
        val old = stream.source ?: return
        incoming.remove(old to stream.upstream)
        if (close && ports[old.link.host] === old) {
            old.send(buildJsonArray { add("close"); add(stream.upstream) })
        }
        stream.source = null
    }

    private fun forget(stream: Stream, close: Boolean = true) {
        streams.remove(stream.reader to stream.channel)
        unlink(stream, close)
    }

    // Losing a path is transient. Only a real "data, null" from the publisher ends the read.
    private fun reroute() = streams.values.forEach(::route)

    private fun route(stream: Stream) {
        val next = nextHop(stream.owner, stream.reader)
        if (next === stream.source) return
        unlink(stream)
        if (next == null) return
        stream.source = next
        stream.upstream = next.next()
        incoming[next to stream.upstream] = stream
        next.send(stream.open())
    }

    private fun nextHop(owner: String, reader: Port): Port? {
        ports[owner]?.let { return it }
        val seen = mutableSetOf(id, owner, reader.link.host)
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
                for (peer in ports.values) if (peer !== port) peer.send(frame)
                reroute()
            }
            return false
        }
        val ch = frame.field(1)?.toIntOrNull() ?: return true
        when (type) {
            "open" -> {
                val name = frame.field(2).orEmpty()
                val owner = name.substringBefore('/')
                val from = frame.getOrNull(3) as? JsonObject
                streams[port to ch]?.let { forget(it) }
                if (!allowed.matches(name) || owner == id || owner == link.host || from == null) {
                    port.send(gone(ch))
                } else {
                    val stream = Stream(port, ch, name, from)
                    streams[port to ch] = stream
                    route(stream)
                }
            }
            "data" -> {
                val stream = incoming[port to ch] ?: return false
                stream.advance(frame)
                stream.reader.send(frame.channel(stream.channel))
                if (frame.getOrNull(2) == JsonNull) forget(stream, close = false)
            }
            "close" -> streams[port to ch]?.let { forget(it) }
            "ack" -> {
                val position = frame.field(3)?.toLongOrNull() ?: return true
                streams[port to ch]?.acknowledge(frame.field(2), position)
            }
            else -> return false
        }
        return true
    }

    private val allowed = Regex("""[^/]+/(?:hive|talk|(?:t|to)/.+)""")
}
