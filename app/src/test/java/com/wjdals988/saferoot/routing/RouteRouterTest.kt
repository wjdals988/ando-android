package com.wjdals988.saferoot.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.roundToInt

class RouteRouterTest {
    private val start = point(0, 0)
    private val end = point(300, 0)

    @Test
    fun `alternative counts distinct facilities and remains within the walking detour cap`() {
        val graph = graph(
            listOf(start, point(150, 0), end, point(60, 36), point(150, 36), point(240, 36)),
            listOf(listOf(1, 3), listOf(0, 2), listOf(1, 5), listOf(0, 4), listOf(3, 5), listOf(2, 4)),
        )
        val facilities = listOf(
            facility("standard-light", 150, 0),
            facility("north-bell", 95, 36),
            facility("north-police", 190, 36),
            facility("north-police", 191, 36),
        )

        val result = requireNotNull(graph.routes(start, end, facilities))
        val alternative = requireNotNull(result.alternative)
        assertEquals(1, result.standard.facilityCount)
        assertEquals(2, alternative.facilityCount)
        assertTrue(result.standard.distanceMeters in 299.0..301.0)
        assertTrue(alternative.distanceMeters > result.standard.distanceMeters)
        assertTrue(alternative.distanceMeters <= result.standard.distanceMeters * RouteRouter.MAX_DETOUR_FACTOR)
        assertEquals(result.standard.points.first(), alternative.points.first())
        assertEquals(result.standard.points.last(), alternative.points.last())
    }

    @Test
    fun `a long facility detour is omitted`() {
        val graph = graph(
            listOf(start, point(150, 0), end, point(0, 120), point(150, 120), point(300, 120)),
            listOf(listOf(1, 3), listOf(0, 2), listOf(1, 5), listOf(0, 4), listOf(3, 5), listOf(2, 4)),
        )
        val result = requireNotNull(graph.routes(start, end, listOf(facility("too-far", 150, 120))))
        assertEquals(0, result.standard.facilityCount)
        assertNull(result.alternative)
    }

    @Test
    fun `one way foot restrictions and unsnappable endpoints yield no route`() {
        val graph = graph(listOf(start, point(150, 0), end), listOf(listOf(1), listOf(2), emptyList()))
        assertNotNull(graph.routes(start, end, emptyList()))
        assertNull(graph.routes(end, start, emptyList()))
        assertNull(graph.routes(point(0, 150), end, emptyList()))
        assertNull(graph.routes(start, point(1, 0), emptyList()))
    }

    @Test
    fun `facility count uses distance to segments and includes each id once`() {
        val graph = graph(listOf(start, point(150, 0), end), listOf(listOf(1), listOf(0, 2), listOf(1)))
        val result = requireNotNull(graph.routes(start, end, listOf(
            facility("one-light", 150, 24),
            facility("one-light", 151, 24),
            facility("too-far", 151, 26),
            facility("edge-middle", 72, -24),
        )))
        assertEquals(2, result.standard.facilityCount)
        assertEquals(setOf("one-light", "edge-middle"), result.standard.facilityIds)
        assertNull(result.alternative)
        assertEquals(5, result.standard.durationMinutes)
    }

    private fun point(east: Int, north: Int) = RoutePoint(37.56 + north / 111_195.0, 126.98 + east / 88_141.0)

    private fun facility(id: String, east: Int, north: Int): RouteFacility = point(east, north).let {
        RouteFacility(id, it.latitude, it.longitude)
    }

    private fun graph(points: List<RoutePoint>, links: List<List<Int>>): RouteRouter {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(bytes)).use { output ->
            output.writeBytes("SRG1")
            output.writeInt(points.size)
            output.writeInt(links.sumOf { it.size })
            for (point in points) {
                output.writeInt((point.latitude * 1_000_000).roundToInt())
                output.writeInt((point.longitude * 1_000_000).roundToInt())
            }
            var count = 0
            output.writeInt(count)
            for (row in links) {
                count += row.size
                output.writeInt(count)
            }
            for (row in links) {
                for (index in row) output.writeInt(index)
            }
        }
        return RouteRouter.load(ByteArrayInputStream(bytes.toByteArray()))
    }
}
