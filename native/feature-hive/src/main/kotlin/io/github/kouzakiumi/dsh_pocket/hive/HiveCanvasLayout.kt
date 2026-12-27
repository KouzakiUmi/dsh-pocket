package io.github.kouzakiumi.dsh_pocket.hive

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure 2D point in logical dp coordinates (Android/Compose-free for JVM tests). */
data class HivePoint(val x: Float, val y: Float) {
    operator fun plus(other: HivePoint): HivePoint = HivePoint(x + other.x, y + other.y)
    operator fun minus(other: HivePoint): HivePoint = HivePoint(x - other.x, y - other.y)
    operator fun times(scale: Float): HivePoint = HivePoint(x * scale, y * scale)
    operator fun div(scale: Float): HivePoint = HivePoint(x / scale, y / scale)

    val distance: Float get() = hypot(x, y)
    val distanceSquared: Float get() = x * x + y * y

    fun distanceTo(other: HivePoint): Float = hypot(x - other.x, y - other.y)

    companion object {
        val Zero = HivePoint(0f, 0f)

        fun lerp(a: HivePoint, b: HivePoint, t: Float): HivePoint =
            HivePoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

        fun fromDirection(radians: Double, length: Float): HivePoint =
            HivePoint((cos(radians) * length).toFloat(), (sin(radians) * length).toFloat())
    }
}

/** Pure logical canvas dimensions in dp. */
data class HiveSize(val width: Float, val height: Float)

/** Presentation-neutral cell activity state consumed by [HiveCanvas]. */
enum class HiveCellStatus {
    Idle,
    Busy,
    Waiting,
    Asked,
    Offline,
}

/** Public room-facing device model for [HiveCanvas]. */
data class HiveCanvasDevice(
    val id: String,
    val name: String,
    val online: Boolean = true,
    val cellIds: List<String> = emptyList(),
    val phone: Boolean = false,
)

/** Public room-facing agent cell model for [HiveCanvas]. */
data class HiveCanvasCell(
    val id: String,
    val deviceIndex: Int,
    val label: String,
    val status: HiveCellStatus = HiveCellStatus.Idle,
    val progress: Float = 0f,
    val badgeText: String? = null,
    val description: String? = null,
    val agent: String? = null,
    val devicePlaceholder: Boolean = false,
    val busy: Boolean = status == HiveCellStatus.Busy || status == HiveCellStatus.Asked,
)

/** Public link connecting two device indices in [HiveCanvasState.devices]. */
data class HiveCanvasLink(
    val fromDevice: Int,
    val toDevice: Int,
    val active: Boolean = false,
)

/** Optional travelling pulse rendered along the gap route between two cells. */
data class HiveCanvasPulse(
    val id: String,
    val fromCellId: String,
    val toCellId: String,
    /** Normalized progress in `0f..1f`. */
    val progress: Float = 0f,
)

/** Caller-supplied localized copy for [HiveCanvas] (zero hardcoded strings). */
data class HiveCanvasLabels(
    val emptyTitle: String,
    val canvasDescription: String,
    val statusLabel: (HiveCellStatus) -> String,
    val deviceDescription: (device: HiveCanvasDevice, cellCount: Int) -> String,
    val cellDescription: (cell: HiveCanvasCell, statusText: String) -> String,
    val selectedSuffix: String,
)

/** Pan/zoom viewport transform in logical dp coordinates. */
data class HiveCanvasViewport(
    val scale: Float = 1f,
    val offset: HivePoint = HivePoint.Zero,
)

/** Background honeycomb cell fading away from occupied devices. */
data class HiveGhostCell(
    val at: HivePoint,
    val fade: Float,
    val edge: Float,
)

/** Soft radial glow centered behind each device cluster. */
data class HiveNestGlow(
    val deviceIndex: Int,
    val at: HivePoint,
    val reach: Float,
)

/** One rounded quadratic corner segment of a point-up hexagon. */
data class HiveRoundedCorner(
    val start: HivePoint,
    val control: HivePoint,
    val end: HivePoint,
)

/** A routed path along honeycomb gaps with cumulative distances for partial rendering. */
class HiveCanvasPath internal constructor(
    val points: List<HivePoint>,
    val links: Set<Int>,
) {
    private val cumulative: FloatArray = FloatArray(points.size).also { out ->
        for (i in 1 until points.size) {
            out[i] = out[i - 1] + points[i].distanceTo(points[i - 1])
        }
    }

    val length: Float get() = if (cumulative.isEmpty()) 0f else cumulative.last()

    fun at(distance: Float): HivePoint {
        if (points.isEmpty()) return HivePoint.Zero
        if (points.size == 1) return points.first()
        val d = distance.coerceIn(0f, length)
        var i = 1
        while (i < points.size - 1 && cumulative[i] < d) {
            i += 1
        }
        val span = cumulative[i] - cumulative[i - 1]
        val t = if (span == 0f) 0f else (d - cumulative[i - 1]) / span
        return HivePoint.lerp(points[i - 1], points[i], t)
    }

    /** Extracts the polyline slice covering `[from, to]` in distance units. */
    fun slice(from: Float, to: Float): List<HivePoint> {
        if (points.isEmpty()) return emptyList()
        val startDist = min(from, to).coerceIn(0f, length)
        val endDist = max(from, to).coerceIn(0f, length)
        val out = ArrayList<HivePoint>()
        out.add(at(startDist))
        for (i in points.indices) {
            if (cumulative[i] > startDist && cumulative[i] < endDist) {
                out.add(points[i])
            }
        }
        out.add(at(endDist))
        return out
    }

    companion object {
        /** Builds a polyline with every interior corner rounded via quadratic Bezier steps. */
        internal fun through(corners: List<HivePoint>, links: Set<Int>): HiveCanvasPath {
            if (corners.isEmpty()) return HiveCanvasPath(listOf(HivePoint.Zero), links)
            val points = ArrayList<HivePoint>()
            points.add(corners.first())
            for (i in 1 until corners.size - 1) {
                val at = corners[i]
                val from = HivePoint.lerp(at, corners[i - 1], 0.42f)
                val to = HivePoint.lerp(at, corners[i + 1], 0.42f)
                for (k in 0..5) {
                    val t = k / 5f
                    points.add(
                        HivePoint.lerp(
                            HivePoint.lerp(from, at, t),
                            HivePoint.lerp(at, to, t),
                            t,
                        ),
                    )
                }
            }
            if (corners.size > 1) points.add(corners.last())
            return HiveCanvasPath(points, links)
        }
    }
}

private class GridCorner(val at: HivePoint) {
    val next = LinkedHashSet<Int>()
    val devices = LinkedHashSet<Int>()
}

private data class EdgeKey(val a: Int, val b: Int) {
    companion object {
        fun of(u: Int, v: Int): EdgeKey = if (u < v) EdgeKey(u, v) else EdgeKey(v, u)
    }
}

/**
 * Pure Kotlin honeycomb layout ported directly from `hive_layout.dart`.
 *
 * Places up to [MAX_DEVICE_CELLS] cells per device in clusters across the canvas,
 * routes inter-device links and message pulses along the gaps between hexagons,
 * and computes ghost cells and hit-testing geometry without Android dependencies.
 */
class HiveCanvasLayout private constructor(
    val size: HiveSize,
    val radius: Float,
    private val spread: Float,
) {
    val cells: Map<String, HivePoint> get() = _cells
    val names: List<HivePoint> get() = _names
    val links: List<HiveCanvasPath> get() = _links
    val ghosts: List<HiveGhostCell> get() = _ghosts
    val nests: List<HiveNestGlow> get() = _nests

    private val _cells = LinkedHashMap<String, HivePoint>()
    private val _names = ArrayList<HivePoint>()
    private val _links = ArrayList<HiveCanvasPath>()
    private val _ghosts = ArrayList<HiveGhostCell>()
    private val _nests = ArrayList<HiveNestGlow>()
    private val _corners = HashMap<Int, GridCorner>()
    private val _cornersOf = HashMap<String, List<Int>>()
    private val _deviceOf = HashMap<String, Int>()
    private val _linkOf = HashMap<EdgeKey, Int>()
    private val _routes = HashMap<Pair<String, String>, HiveCanvasPath>()
    private val _grounds = ArrayList<HivePoint>()
    private val _adjacency = HashMap<Int, MutableSet<Int>>()

    fun deviceOf(cellId: String): Int? = _deviceOf[cellId]

    /** Returns sibling cells on the same device plus cells on directly linked devices. */
    fun matesOf(cellId: String?): Set<String> {
        val device = cellId?.let { _deviceOf[it] } ?: return emptySet()
        val connected = _adjacency[device].orEmpty()
        return _deviceOf.entries
            .filter { (id, d) -> id != cellId && (d == device || d in connected) }
            .mapTo(LinkedHashSet()) { it.key }
    }

    /** Routes between two cells along existing links when possible, else around occupied cells. */
    fun route(from: String, to: String): HiveCanvasPath = _routes.getOrPut(from to to) {
        val a = _cornersOf[from].orEmpty()
        val b = _cornersOf[to].orEmpty()
        if (a.isEmpty() || b.isEmpty()) {
            return@getOrPut HiveCanvasPath(listOf(_cells[from] ?: _cells[to] ?: HivePoint.Zero), emptySet())
        }
        val bSet = b.toSet()
        val aSet = a.toSet()
        val touching = a.any { it in bSet }
        val start = if (touching) aSet - bSet else aSet
        val goal = if (touching) bSet - aSet else bSet
        val way = walk(start, goal) { v, w ->
            when {
                _linkOf.containsKey(EdgeKey.of(v, w)) -> 0.25
                _corners[v]?.devices?.isNotEmpty() == true && _corners[w]?.devices?.isNotEmpty() == true -> 1.0
                else -> 7.0
            }
        }
        val usedLinks = buildSet {
            for (i in 1 until way.size) {
                _linkOf[EdgeKey.of(way[i - 1], way[i])]?.let { add(it) }
            }
        }
        HiveCanvasPath.through(way.mapNotNull { _corners[it]?.at }, usedLinks)
    }

    /** Hit-tests occupied cells within [radius]. */
    fun hit(at: HivePoint): String? =
        _cells.entries.firstOrNull { (_, center) -> center.distanceTo(at) < radius }?.key

    /** Hit-tests device name anchors directly below each device cluster. */
    fun hitDevice(at: HivePoint, halfWidth: Float = 48f, halfHeight: Float = 18f): Int? =
        _names.indices.firstOrNull { index ->
            val anchor = _names[index]
            abs(at.x - anchor.x) <= halfWidth && abs(at.y - anchor.y) <= halfHeight
        }

    private fun cellCenter(q: Int, r: Int): HivePoint =
        HivePoint((SQRT_3 * radius * (q + r / 2f)).toFloat(), 1.5f * radius * r)

    private fun cornerPoint(cell: HivePoint, k: Int): HivePoint =
        cell + HivePoint.fromDirection(PI / 180.0 * (60 * k - 90), radius)

    private fun cornerKey(at: HivePoint): Int =
        (at.x + 0.013f).roundToInt() * 100_000 + (at.y + 0.013f).roundToInt()

    private fun buildGrid() {
        val rows = ceil(size.height / (1.5f * radius)).toInt() + 1
        val cols = ceil(size.width / (SQRT_3 * radius)).toInt() + 1
        for (r in -1..rows) {
            val shift = floor(r / 2.0).toInt()
            for (c in -1..cols) {
                val at = cellCenter(c - shift, r)
                _grounds.add(at)
                val keys = IntArray(6) { k -> cornerKey(cornerPoint(at, k)) }
                for (k in 0 until 6) {
                    val corner = _corners.getOrPut(keys[k]) { GridCorner(cornerPoint(at, k)) }
                    corner.next.add(keys[(k + 1) % 6])
                    corner.next.add(keys[(k + 5) % 6])
                }
            }
        }
    }

    private fun place(devices: List<List<String>>): Boolean {
        if (devices.isEmpty()) return true
        val places = PLACES[min(devices.size, PLACES.size) - 1]
        val taken = ArrayList<HivePoint>()
        var fits = true
        for ((index, rawIds) in devices.withIndex()) {
            val ids = rawIds.take(MAX_DEVICE_CELLS)
            val steps = COMB.take(max(1, ids.size)).map { (q, r) -> cellCenter(q, r) }
            val sumX = steps.fold(0f) { acc, p -> acc + p.x }
            val sumY = steps.fold(0f) { acc, p -> acc + p.y }
            val middle = HivePoint(sumX / steps.size, sumY / steps.size)
            val place = places[index % places.size]
            val aim = HivePoint(
                (0.5f + (place.x - 0.5f) * spread) * size.width,
                (0.5f + (place.y - 0.5f) * spread) * size.height,
            ) - middle

            fun inside(at: HivePoint): Boolean =
                at.x > radius + 4f &&
                    at.x < size.width - radius - 4f &&
                    at.y > radius + 2f &&
                    at.y < size.height - radius - 30f

            fun free(at: HivePoint): Boolean = taken.all { other ->
                val apart = at - other
                apart.distance > radius * 2.6f &&
                    (abs(apart.y) > radius * 2.5f || abs(apart.x) > radius * 3f)
            }

            val order = _grounds.sortedBy { (it - aim).distanceSquared }
            val fit = order.firstOrNull { candidate -> steps.all { step -> inside(candidate + step) && free(candidate + step) } }
            val anchor = fit
                ?: order.firstOrNull { candidate -> steps.all { step -> inside(candidate + step) } }
                ?: order.firstOrNull()
                ?: HivePoint(size.width / 2f, size.height / 2f)
            if (fit == null) fits = false

            val own = steps.map { anchor + it }
            for ((n, id) in ids.withIndex()) {
                val center = own[n]
                _cells[id] = center
                _deviceOf[id] = index
                val keys = List(6) { k -> cornerKey(cornerPoint(center, k)) }
                _cornersOf[id] = keys
                for (key in keys) {
                    _corners[key]?.devices?.add(index)
                }
            }
            taken.addAll(own)

            val meanX = own.fold(0f) { acc, p -> acc + p.x } / own.size
            val meanY = own.fold(0f) { acc, p -> acc + p.y } / own.size
            val maxDist = own.maxOfOrNull { it.distanceTo(HivePoint(meanX, meanY)) } ?: 0f
            _nests.add(HiveNestGlow(index, HivePoint(meanX, meanY), maxDist + radius * 2.4f))

            val low = own.maxOf { it.y }
            val bottom = own.filter { it.y > low - 1f }
            val nameX = bottom.fold(0f) { acc, p -> acc + p.x } / bottom.size
            _names.add(HivePoint(nameX, low + radius + 14f))
        }
        return fits
    }

    private fun buildGhosts() {
        for (at in _grounds) {
            val near = if (_cells.isEmpty()) {
                Float.POSITIVE_INFINITY
            } else {
                _cells.values.minOf { it.distanceTo(at) }
            }
            if (near < 1f) continue
            val edge = ((at.y + 6f) / 60f).coerceIn(0f, 1f) *
                ((size.height + 4f - at.y) / 60f).coerceIn(0f, 1f)
            val fade = if (near.isInfinite()) 0f else max(0f, 1f - near / (radius * 6f)) * edge
            _ghosts.add(HiveGhostCell(at = at, fade = fade, edge = edge))
        }
    }

    private fun nearName(a: HivePoint, b: HivePoint): Boolean =
        NAME_SAMPLES.any { t ->
            val at = HivePoint.lerp(a, b, t)
            _names.any { name -> abs(at.x - name.x) < 42f && abs(at.y - name.y) < 9f }
        }

    private fun join(joined: List<Pair<Int, Int>>) {
        fun middle(device: Int): HivePoint? {
            val own = _cells.entries.filter { _deviceOf[it.key] == device }.map { it.value }
            if (own.isEmpty()) return null
            val sumX = own.fold(0f) { acc, p -> acc + p.x }
            val sumY = own.fold(0f) { acc, p -> acc + p.y }
            return HivePoint(sumX / own.size, sumY / own.size)
        }

        fun comb(device: Int): Set<Int> = buildSet {
            for ((cellId, keys) in _cornersOf) {
                if (_deviceOf[cellId] == device) addAll(keys)
            }
        }

        for ((index, pair) in joined.withIndex()) {
            val (a, b) = pair
            if (a == b) continue
            _adjacency.getOrPut(a) { LinkedHashSet() }.add(b)
            _adjacency.getOrPut(b) { LinkedHashSet() }.add(a)
            val from = middle(a) ?: continue
            val to = middle(b) ?: continue
            val line = to - from
            val lineDist = max(1f, line.distance)
            val startCorners = comb(a)
            val endCorners = comb(b)
            if (startCorners.isEmpty() || endCorners.isEmpty()) continue
            val way = walk(startCorners, endCorners) { v, w ->
                val vCorner = _corners[v] ?: return@walk 1.0
                val wCorner = _corners[w] ?: return@walk 1.0
                val rel = wCorner.at - from
                val off = abs(line.x * rel.y - line.y * rel.x) / lineDist
                1.0 +
                    off * 0.03 +
                    (if (nearName(vCorner.at, wCorner.at)) 30.0 else 0.0) +
                    (if (_linkOf.containsKey(EdgeKey.of(v, w))) 3.0 else 0.0) +
                    (if (wCorner.devices.any { it != a && it != b }) 5.0 else 0.0) +
                    (if (wCorner.at.x < 6f || wCorner.at.x > size.width - 6f ||
                        wCorner.at.y < 2f || wCorner.at.y > size.height - 2f
                    ) 20.0 else 0.0)
            }
            for (i in 1 until way.size) {
                _linkOf.putIfAbsent(EdgeKey.of(way[i - 1], way[i]), index)
            }
            _links.add(HiveCanvasPath.through(way.mapNotNull { _corners[it]?.at }, setOf(index)))
        }
    }

    private fun walk(
        from: Set<Int>,
        to: Set<Int>,
        cost: (Int, Int) -> Double,
    ): List<Int> {
        if (from.isEmpty()) return emptyList()
        val dist = HashMap<Int, Double>()
        val came = HashMap<Int, Int>()
        val open = LinkedHashSet<Int>()
        for (key in from) {
            dist[key] = 0.0
            open.add(key)
        }
        while (open.isNotEmpty()) {
            val current = open.minBy { dist[it] ?: Double.POSITIVE_INFINITY }
            if (current in to) {
                val way = ArrayList<Int>()
                var cursor: Int? = current
                while (cursor != null) {
                    way.add(cursor)
                    cursor = came[cursor]
                }
                return way.reversed()
            }
            open.remove(current)
            val node = _corners[current] ?: continue
            val currentDist = dist[current] ?: continue
            for (next in node.next) {
                if (!_corners.containsKey(next)) continue
                val candidate = currentDist + cost(current, next)
                if (candidate < (dist[next] ?: Double.POSITIVE_INFINITY)) {
                    dist[next] = candidate
                    came[next] = current
                    open.add(next)
                }
            }
        }
        return listOf(from.first())
    }

    companion object {
        const val MAX_DEVICE_CELLS = 10
        private val SQRT_3 = sqrt(3.0)
        private val NAME_SAMPLES = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

        private val PLACES: List<List<HivePoint>> = listOf(
            listOf(HivePoint(0.5f, 0.44f)),
            listOf(HivePoint(0.3f, 0.74f), HivePoint(0.64f, 0.26f)),
            listOf(HivePoint(0.24f, 0.76f), HivePoint(0.34f, 0.3f), HivePoint(0.78f, 0.5f)),
            listOf(
                HivePoint(0.22f, 0.8f),
                HivePoint(0.32f, 0.38f),
                HivePoint(0.8f, 0.56f),
                HivePoint(0.72f, 0.1f),
            ),
            listOf(
                HivePoint(0.2f, 0.82f),
                HivePoint(0.3f, 0.42f),
                HivePoint(0.8f, 0.66f),
                HivePoint(0.78f, 0.22f),
                HivePoint(0.36f, 0.06f),
            ),
            listOf(
                HivePoint(0.18f, 0.84f),
                HivePoint(0.26f, 0.46f),
                HivePoint(0.62f, 0.86f),
                HivePoint(0.8f, 0.5f),
                HivePoint(0.72f, 0.1f),
                HivePoint(0.26f, 0.08f),
            ),
        )

        private val COMB: List<Pair<Int, Int>> = listOf(
            0 to 0, 1 to 0, 0 to 1, 1 to 1, -1 to 1,
            2 to 0, 1 to -1, 0 to -1, 2 to -1, -1 to 0,
        )

        fun of(
            size: HiveSize,
            devices: List<List<String>>,
            joined: List<Pair<Int, Int>>,
            largest: Float = 31f,
            spread: Float = 1f,
            across: Float = 15.2f,
        ): HiveCanvasLayout {
            if (size.width <= 0f || size.height <= 0f || devices.isEmpty()) {
                return HiveCanvasLayout(
                    size = HiveSize(max(0f, size.width), max(0f, size.height)),
                    radius = largest.coerceAtLeast(22f),
                    spread = spread,
                )
            }
            val heightBound = if (largest > 31f) size.height / 10f else Float.POSITIVE_INFINITY
            val maxRadius = min(size.width / across, heightBound).coerceIn(22f, largest)
            var layout: HiveCanvasLayout? = null
            var part = 1.0f
            while (part > 0.5f) {
                val candidate = HiveCanvasLayout(size, maxRadius * part, spread)
                candidate.buildGrid()
                layout = candidate
                if (candidate.place(devices)) break
                part -= 0.08f
            }
            return layout!!.apply {
                buildGhosts()
                join(joined)
            }
        }

        /**
         * Exact rounded point-up hexagon corners ported from `NativeHiveCanvas.roundedCorners`.
         * Returns 36 floats: 6 corners x (startX, startY, ctrlX, ctrlY, endX, endY).
         */
        fun roundedCorners(radius: Float, soft: Float = 0.26f): FloatArray {
            val vertices = FloatArray(12) { i ->
                val angle = (60.0 * (i / 2) - 90.0) * (PI / 180.0)
                radius * (if (i % 2 == 0) cos(angle) else sin(angle)).toFloat()
            }
            return FloatArray(36) { i ->
                val current = i / 6 * 2 + i % 2
                val neighbour = (current + (i % 6 / 2 - 1) * 2 + 12) % 12
                vertices[current] + soft * (vertices[neighbour] - vertices[current])
            }
        }

        /** Convenience list of rounded corner Bezier segments centered at [center]. */
        fun hexagonSegments(
            center: HivePoint,
            radius: Float,
            soft: Float = 0.26f,
        ): List<HiveRoundedCorner> {
            val raw = roundedCorners(radius, soft)
            return List(6) { idx ->
                val base = idx * 6
                HiveRoundedCorner(
                    start = HivePoint(center.x + raw[base], center.y + raw[base + 1]),
                    control = HivePoint(center.x + raw[base + 2], center.y + raw[base + 3]),
                    end = HivePoint(center.x + raw[base + 4], center.y + raw[base + 5]),
                )
            }
        }
    }
}

/** Transforms a viewport screen coordinate into logical honeycomb coordinates. */
fun hiveScreenToWorld(screenPoint: HivePoint, viewport: HiveCanvasViewport): HivePoint {
    val safeScale = viewport.scale.coerceAtLeast(0.01f)
    return HivePoint(
        x = (screenPoint.x - viewport.offset.x) / safeScale,
        y = (screenPoint.y - viewport.offset.y) / safeScale,
    )
}

/** Transforms a logical honeycomb coordinate into viewport screen coordinates. */
fun hiveWorldToScreen(worldPoint: HivePoint, viewport: HiveCanvasViewport): HivePoint = HivePoint(
    x = worldPoint.x * viewport.scale + viewport.offset.x,
    y = worldPoint.y * viewport.scale + viewport.offset.y,
)

/** Clamps pan and zoom so the map can never be lost off-screen. */
fun clampHiveViewport(
    viewport: HiveCanvasViewport,
    size: HiveSize,
    minScale: Float = 0.75f,
    maxScale: Float = 2.5f,
): HiveCanvasViewport {
    val scale = viewport.scale.coerceIn(minScale, maxScale)
    val maxPanX = size.width * scale * 0.5f
    val maxPanY = size.height * scale * 0.5f
    return HiveCanvasViewport(
        scale = scale,
        offset = HivePoint(
            x = viewport.offset.x.coerceIn(-maxPanX, maxPanX),
            y = viewport.offset.y.coerceIn(-maxPanY, maxPanY),
        ),
    )
}

/** Hit-tests occupied cells through the active pan/zoom [viewport]. */
fun hiveHitTestCell(
    layout: HiveCanvasLayout,
    screenPoint: HivePoint,
    viewport: HiveCanvasViewport,
): String? = layout.hit(hiveScreenToWorld(screenPoint, viewport))

/** Hit-tests device name labels through the active pan/zoom [viewport]. */
fun hiveHitTestDevice(
    layout: HiveCanvasLayout,
    screenPoint: HivePoint,
    viewport: HiveCanvasViewport,
): Int? = layout.hitDevice(hiveScreenToWorld(screenPoint, viewport))
