package com.wjdals988.saferoot.routing

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream
import java.util.PriorityQueue
import java.util.concurrent.CancellationException
import java.util.zip.GZIPInputStream
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class RoutePoint(val latitude: Double, val longitude: Double)

data class RouteFacility(val id: String, val latitude: Double, val longitude: Double)

data class RoutePath(
    val points: List<RoutePoint>,
    val distanceMeters: Double,
    val facilityIds: Set<String>,
) {
    val facilityCount: Int get() = facilityIds.size
    val durationMinutes: Int get() = ceil(distanceMeters / 75).toInt()
}

data class RouteOptions(
    val standard: RoutePath,
    val alternative: RoutePath?,
    val startOffsetMeters: Double,
    val endOffsetMeters: Double,
)

/** Routes on the embedded pedestrian network. This class performs no network requests. */
class RouteRouter private constructor(
    private val latitudes: IntArray,
    private val longitudes: IntArray,
    private val offsets: IntArray,
    private val targets: IntArray,
) {
    private val east = DoubleArray(longitudes.size) { east(longitudes[it] / COORD_PRECISION) }
    private val north = DoubleArray(latitudes.size) { north(latitudes[it] / COORD_PRECISION) }
    private val vertices = Grid(CELL_SIZE_METERS).apply {
        for (index in east.indices) add(east[index], north[index], index)
    }
    private val edgeLengths = DoubleArray(targets.size).apply {
        for (vertex in east.indices) {
            for (edge in offsets[vertex] until offsets[vertex + 1]) {
                this[edge] = distance(vertex, targets[edge])
            }
        }
    }

    fun routes(start: RoutePoint, end: RoutePoint, facilities: List<RouteFacility>): RouteOptions? {
        val startSnap = snap(start) ?: return null
        val endSnap = snap(end) ?: return null
        if (startSnap.vertex == endSnap.vertex) return null

        val standard = search(startSnap.vertex, endSnap.vertex) ?: return null
        val limit = min(standard.distanceMeters * MAX_DETOUR_FACTOR, standard.distanceMeters + MAX_DETOUR_METERS)
        val corridor = Corridor(startSnap.vertex, endSnap.vertex, limit)
        val facilityGrid = FacilityGrid(facilities, corridor)
        val standardFacilities = facilityGrid.facilityIdsAlong(standard)
        val alternate = if (facilityGrid.size > standardFacilities.size) {
            findAlternative(standard, standardFacilities.size, corridor, facilityGrid)
        } else {
            null
        }
        return RouteOptions(
            standard.toPath(standardFacilities), alternate, startSnap.offsetMeters, endSnap.offsetMeters,
        )
    }

    private fun findAlternative(
        standard: Walk,
        standardCount: Int,
        corridor: Corridor,
        facilities: FacilityGrid,
    ): RoutePath? {
        val start = standard.vertices.first()
        val end = standard.vertices.last()
        val baselineEdges = HashSet<Long>()
        for (index in 1 until standard.vertices.size) {
            baselineEdges.add(undirectedEdge(standard.vertices[index - 1], standard.vertices[index]))
        }
        val rewards = ByteArray(targets.size)
        var best: Walk? = null
        var bestFacilities = emptySet<String>()
        for ((reward, overlapCost) in PREFERENCES) {
            val candidate = search(start, end, corridor, minimumMultiplier = 1.0 - reward) { from, edge, to ->
                if (rewards[edge].toInt() == 0) {
                    rewards[edge] = (1 + facilities.edgeHits(from, to, MAX_EDGE_REWARD)).toByte()
                }
                val score = (rewards[edge] - 1) / MAX_EDGE_REWARD.toDouble()
                val baselineCost = if (undirectedEdge(from, to) in baselineEdges) overlapCost else 0.0
                1.0 - reward * score + baselineCost
            } ?: continue
            if (candidate.distanceMeters > corridor.limit || candidate.vertices.contentEquals(standard.vertices)) continue

            val candidateFacilities = facilities.facilityIdsAlong(candidate)
            val count = candidateFacilities.size
            if (count <= standardCount) continue
            if (best == null || count > bestFacilities.size ||
                (count == bestFacilities.size && candidate.distanceMeters < best.distanceMeters)
            ) {
                best = candidate
                bestFacilities = candidateFacilities
            }
        }
        return best?.toPath(bestFacilities)
    }

    private fun search(
        start: Int,
        end: Int,
        corridor: Corridor? = null,
        minimumMultiplier: Double = 1.0,
        weight: ((from: Int, edge: Int, to: Int) -> Double)? = null,
    ): Walk? {
        val bestCosts = DoubleArray(east.size) { Double.POSITIVE_INFINITY }
        val previous = IntArray(east.size) { -1 }
        val queue = PriorityQueue(compareBy<Visit> { it.estimate }.thenBy { it.vertex })
        bestCosts[start] = 0.0
        queue.add(Visit(start, 0.0, distance(start, end) * minimumMultiplier))
        while (queue.isNotEmpty()) {
            if (Thread.currentThread().isInterrupted) throw CancellationException("Routing interrupted")
            val item = queue.remove()
            if (item.cost != bestCosts[item.vertex]) continue
            if (item.vertex == end) return collectWalk(previous, start, end)

            for (edge in offsets[item.vertex] until offsets[item.vertex + 1]) {
                val next = targets[edge]
                val remaining = distance(next, end)
                if (corridor != null && distance(next, start) + remaining > corridor.limit + EPSILON_METERS) continue
                val multiplier = weight?.invoke(item.vertex, edge, next) ?: 1.0
                val cost = item.cost + edgeLengths[edge] * multiplier
                if (cost < bestCosts[next]) {
                    bestCosts[next] = cost
                    previous[next] = item.vertex
                    queue.add(Visit(next, cost, cost + remaining * minimumMultiplier))
                }
            }
        }
        return null
    }

    private fun collectWalk(previous: IntArray, start: Int, end: Int): Walk {
        val reversed = mutableListOf(end)
        var vertex = end
        var length = 0.0
        while (vertex != start) {
            val parent = previous[vertex]
            check(parent >= 0)
            length += distance(parent, vertex)
            reversed.add(parent)
            vertex = parent
        }
        return Walk(reversed.asReversed().toIntArray(), length)
    }

    private fun Walk.toPath(facilities: Set<String>): RoutePath = RoutePath(
        points = vertices.map { RoutePoint(latitudes[it] / COORD_PRECISION, longitudes[it] / COORD_PRECISION) },
        distanceMeters = distanceMeters,
        facilityIds = facilities,
    )

    private fun snap(point: RoutePoint): Snap? {
        if (!point.latitude.isFinite() || !point.longitude.isFinite()) return null
        if (point.latitude !in 37.35..37.8 || point.longitude !in 126.65..127.30) return null
        val x = east(point.longitude)
        val y = north(point.latitude)
        var nearest = -1
        var best = MAX_SNAP_METERS * MAX_SNAP_METERS
        vertices.visit(x - MAX_SNAP_METERS, y - MAX_SNAP_METERS, x + MAX_SNAP_METERS, y + MAX_SNAP_METERS) { vertex ->
            val distance = square(east[vertex] - x) + square(north[vertex] - y)
            if (distance < best) {
                nearest = vertex
                best = distance
            }
            true
        }
        return if (nearest < 0) null else Snap(nearest, sqrt(best))
    }

    private fun distance(first: Int, second: Int): Double =
        hypot(east[first] - east[second], north[first] - north[second])

    private inner class Corridor(start: Int, end: Int, val limit: Double) {
        private val centerEast = (east[start] + east[end]) / 2
        private val centerNorth = (north[start] + north[end]) / 2
        private val minorSquared = max(0.0, square(limit / 2) - square(distance(start, end) / 2))
        private val radiusEast = sqrt(minorSquared + square((east[start] - east[end]) / 2)) + FACILITY_RADIUS_METERS
        private val radiusNorth = sqrt(minorSquared + square((north[start] - north[end]) / 2)) + FACILITY_RADIUS_METERS

        fun contains(x: Double, y: Double): Boolean =
            x in (centerEast - radiusEast)..(centerEast + radiusEast) &&
                y in (centerNorth - radiusNorth)..(centerNorth + radiusNorth)
    }

    private inner class FacilityGrid(facilities: List<RouteFacility>, corridor: Corridor) {
        private val points = mutableListOf<FacilityPoint>()
        private val grid = Grid(CELL_SIZE_METERS)
        val size: Int get() = points.size

        init {
            val identifiers = HashSet<String>()
            for (facility in facilities) {
                val x = east(facility.longitude)
                val y = north(facility.latitude)
                if (corridor.contains(x, y) && identifiers.add(facility.id)) {
                    grid.add(x, y, points.size)
                    points.add(FacilityPoint(facility.id, x, y))
                }
            }
        }

        fun edgeHits(first: Int, second: Int, limit: Int): Int {
            var count = 0
            forEachNear(first, second) {
                ++count < limit
            }
            return count
        }

        fun facilityIdsAlong(walk: Walk): Set<String> {
            val counted = BooleanArray(points.size)
            val ids = mutableSetOf<String>()
            for (i in 1 until walk.vertices.size) {
                forEachNear(walk.vertices[i - 1], walk.vertices[i]) { index ->
                    if (!counted[index]) {
                        counted[index] = true
                        ids.add(points[index].id)
                    }
                    true
                }
            }
            return ids
        }

        private fun forEachNear(first: Int, second: Int, visitor: (Int) -> Boolean) {
            val x = east[first]
            val y = north[first]
            val nextX = east[second]
            val nextY = north[second]
            val west = min(x, nextX) - FACILITY_RADIUS_METERS
            val south = min(y, nextY) - FACILITY_RADIUS_METERS
            val east = max(x, nextX) + FACILITY_RADIUS_METERS
            val north = max(y, nextY) + FACILITY_RADIUS_METERS
            val dx = nextX - x
            val dy = nextY - y
            val lengthSquared = square(dx) + square(dy)
            grid.visit(west, south, east, north) { index ->
                val point = points[index]
                val fraction = if (lengthSquared == 0.0) 0.0 else (
                    ((point.east - x) * dx + (point.north - y) * dy) / lengthSquared
                ).coerceIn(0.0, 1.0)
                val squaredDistance = square(point.east - x - fraction * dx) + square(point.north - y - fraction * dy)
                squaredDistance > square(FACILITY_RADIUS_METERS) || visitor(index)
            }
        }
    }

    private class Grid(private val cellSize: Double) {
        private val cells = HashMap<Long, Cell>()

        fun add(x: Double, y: Double, index: Int) {
            cells.getOrPut(cellKey(cell(x), cell(y))) { Cell() }.add(index)
        }

        fun visit(west: Double, south: Double, east: Double, north: Double, visitor: (Int) -> Boolean) {
            for (column in cell(west)..cell(east)) {
                for (row in cell(south)..cell(north)) {
                    val candidates = cells[cellKey(column, row)] ?: continue
                    for (offset in 0 until candidates.size) {
                        if (!visitor(candidates[offset])) return
                    }
                }
            }
        }

        private fun cell(meters: Double): Int = floor(meters / cellSize).toInt()

        private fun cellKey(column: Int, row: Int): Long =
            (column.toLong() shl 32) or (row.toLong() and 0xffffffffL)

        private class Cell {
            private var vertices = IntArray(8)
            var size = 0
                private set

            fun add(index: Int) {
                if (size == vertices.size) vertices = vertices.copyOf(size * 2)
                vertices[size++] = index
            }

            operator fun get(offset: Int): Int = vertices[offset]
        }
    }

    private data class Visit(val vertex: Int, val cost: Double, val estimate: Double)
    private data class Walk(val vertices: IntArray, val distanceMeters: Double)
    private data class Snap(val vertex: Int, val offsetMeters: Double)
    private data class FacilityPoint(val id: String, val east: Double, val north: Double)

    companion object {
        const val ASSET_NAME = "routing_seoul.bin.gzip"
        const val FACILITY_RADIUS_METERS = 25.0
        const val MAX_DETOUR_FACTOR = 1.35
        const val MAX_DETOUR_METERS = 800.0

        private const val GRAPH_MAGIC = 0x53524731
        private const val COORD_PRECISION = 1_000_000.0
        private const val LAT_METERS = 111_195.0
        private const val CENTER_LATITUDE = 37.56
        private const val CENTER_LONGITUDE = 126.98
        private const val MAX_SNAP_METERS = 120.0
        private const val CELL_SIZE_METERS = 75.0
        private const val MAX_EDGE_REWARD = 3
        private const val EPSILON_METERS = 0.01
        private val LON_METERS = LAT_METERS * cos(Math.toRadians(CENTER_LATITUDE))
        private val PREFERENCES = listOf(0.24 to 0.0, 0.44 to 0.0, 0.60 to 0.0, 0.45 to 0.22)

        fun load(input: InputStream): RouteRouter = DataInputStream(BufferedInputStream(GZIPInputStream(input))).use { graph ->
            require(graph.readInt() == GRAPH_MAGIC) { "Unknown pedestrian graph format" }
            val vertices = graph.readInt()
            val edges = graph.readInt()
            require(vertices in 2..2_000_000 && edges in 1..10_000_000) { "Invalid pedestrian graph size" }
            val latitudes = IntArray(vertices)
            val longitudes = IntArray(vertices)
            for (index in 0 until vertices) {
                latitudes[index] = graph.readInt()
                longitudes[index] = graph.readInt()
            }
            val offsets = IntArray(vertices + 1) { graph.readInt() }
            require(offsets.first() == 0 && offsets.last() == edges &&
                (1..vertices).all { offsets[it] >= offsets[it - 1] }) { "Invalid pedestrian graph offsets" }
            val targets = IntArray(edges) { graph.readInt().also { require(it in 0 until vertices) } }
            require(graph.read() == -1) { "Unexpected pedestrian graph data" }
            RouteRouter(latitudes, longitudes, offsets, targets)
        }

        private fun square(value: Double): Double = value * value

        private fun east(longitude: Double): Double = (longitude - CENTER_LONGITUDE) * LON_METERS

        private fun north(latitude: Double): Double = (latitude - CENTER_LATITUDE) * LAT_METERS

        private fun undirectedEdge(first: Int, second: Int): Long =
            (min(first, second).toLong() shl 32) or max(first, second).toLong()
    }
}
