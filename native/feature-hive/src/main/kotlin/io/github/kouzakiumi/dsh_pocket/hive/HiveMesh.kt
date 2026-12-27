package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentFeedLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

private fun JsonObject.advertisedAgents() = (this["agents"] as? JsonArray).orEmpty().mapNotNull {
    ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull
}.toSet()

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
    private val discovery = MutableStateFlow(0L)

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
        private var host: String? = null
        private var agents = emptySet<String>()
        private var advertised = Long.MAX_VALUE

        private var received = false
        private var resumedHead: Long? = null

        fun knows(id: String, required: Set<String>): Boolean {
            if (!received) return false
            if (host != null) return host == id && agents.containsAll(required) && done >= advertised
            // A resumed reader can already have the entire roster. No new entry or
            // ack follows an empty response whose head it has already consumed.
            val head = resumedHead ?: return false
            val peer = source ?: return false
            return done >= head && peer.hostId == id && peer.agents.containsAll(required)
        }

        private fun presence(entries: JsonArray) {
            for (raw in entries) {
                val entry = raw as? JsonArray ?: continue
                val position = (entry.getOrNull(0) as? JsonPrimitive)?.longOrNull ?: continue
                val body = entry.getOrNull(1) as? JsonObject ?: continue
                val here = body["here"] as? JsonObject ?: continue
                val id = (here["id"] as? JsonPrimitive)?.contentOrNull ?: continue
                val available = here.advertisedAgents()
                // Activity updates on the same roster need not postpone an already safe write.
                if (host != id || agents != available) advertised = position
                agents = available
                host = id
            }
        }

        fun open() = buildJsonArray {
            received = false
            resumedHead = null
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
            val reset = (meta?.get("epoch") as? JsonPrimitive)?.contentOrNull
            if (!received && reset == null && epoch != null && after > 0) {
                resumedHead = (meta?.get("head") as? JsonPrimitive)?.longOrNull?.takeIf { it >= after }
            }
            received = true
            if (reset != null) {
                resumedHead = null
                epoch = reset
                after = (meta?.get("floor") as? JsonPrimitive)?.longOrNull ?: 0L
                done = 0
                mark = null
                host = null
                agents = emptySet()
                advertised = Long.MAX_VALUE
            }
            if (feed == "$owner/hive") presence(entries)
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
        var hostId: String? = null
        var agents = emptySet<String>()
        val queue = Channel<JsonArray>(Channel.UNLIMITED)
        fun send(frame: JsonArray) { queue.trySend(frame) }
    }

    private fun JsonArray.field(at: Int) = (getOrNull(at) as? JsonPrimitive)?.contentOrNull
    private fun JsonArray.channel(value: Int) = JsonArray(toMutableList().also { it[1] = JsonPrimitive(value) })
    private fun gone(ch: Int) = buildJsonArray { add("data"); add(ch); add(JsonNull) }

    @Synchronized
    fun identify(link: AgentFeedLink, here: JsonObject) {
        val port = ports[link.host]?.takeIf { it.link === link } ?: return
        val hostId = (here["id"] as? JsonPrimitive)?.contentOrNull ?: return
        val agents = here.advertisedAgents()
        if (port.hostId == hostId && port.agents == agents) return
        port.hostId = hostId
        port.agents = agents
        discovery.value++
    }

    /**
     * A direct watch can see a desktop before the host that will create a room has
     * consumed its presence. The latter admits agents only after Neighbours.#told.
     * Wait for that host's real feed ack, before the one and only room-open RPC.
     */
    suspend fun awaitAgents(link: AgentFeedLink, agents: List<String>, direct: Set<String>) {
        val requested = agents.filter { '@' in it }.groupBy({ it.substringAfterLast('@') }, { it.substringBeforeLast('@') })
        if (requested.isEmpty()) return
        val targets = synchronized(this) {
            requested.mapNotNull { (host, members) ->
                val matches = ports.values.filter { it.hostId == host }
                // A non-direct neighbour can be reached by the host's own mesh.
                if (matches.isEmpty() && host !in direct) return@mapNotNull null
                val peer = matches.singleOrNull() ?: throw DshClosedException("Hive peer changed")
                Triple(peer, host, members.toSet())
            }
        }
        if (targets.isEmpty()) return
        val ready = withTimeoutOrNull(12_000L) {
            discovery.first {
                synchronized(this@HiveMesh) {
                    val reader = ports[link.host]?.takeIf { it.link === link }
                        ?: throw DshClosedException("Hive room owner changed")
                    for ((peer, host) in targets) {
                        if (ports[peer.link.host] !== peer || peer.hostId != host ||
                            ports.values.any { it !== peer && it.hostId == host }) {
                            throw DshClosedException("Hive peer changed")
                        }
                    }
                    targets.all { (peer, host, members) ->
                        // Adjacent hosts already exchange their feeds on their own link.
                        peer.agents.containsAll(members) && (adjacent(reader.link.host, peer.link.host) ||
                            streams.values.any { stream ->
                                stream.reader === reader && stream.source === peer && stream.owner == peer.link.host &&
                                    stream.knows(host, members)
                            })
                    }
                }
            }
        }
        if (ready == null) throw DshClosedException("Hive agent discovery timed out")
    }

    private fun adjacent(a: String, b: String): Boolean =
        (cards[a]?.getOrNull(3) as? JsonArray)?.contains(JsonPrimitive(b)) == true &&
            (cards[b]?.getOrNull(3) as? JsonArray)?.contains(JsonPrimitive(a)) == true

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
        discovery.value++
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
                discovery.value++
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
                if (stream.feed.endsWith("/hive")) discovery.value++
            }
            "close" -> streams[port to ch]?.let { forget(it) }
            "ack" -> {
                val position = frame.field(3)?.toLongOrNull() ?: return true
                val stream = streams[port to ch] ?: return true
                stream.acknowledge(frame.field(2), position)
                if (stream.feed == "${stream.owner}/hive") discovery.value++
            }
            else -> return false
        }
        return true
    }

    private val allowed = Regex("""[^/]+/(?:hive|talk|(?:t|to)/.+)""")
}
