package com.wjdals988.saferoot

import com.wjdals988.saferoot.routing.RouteOptions
import com.wjdals988.saferoot.routing.RoutePath
import com.wjdals988.saferoot.routing.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteComparisonTest {
    @Test
    fun `distance delta is rounded and duration matches route estimates`() {
        val difference = routeDifference(route(225.0, "a"), route(315.8, "b", "c", "d"))

        assertEquals(RouteDifference("시설 +2곳", "거리 +91 m", "예상 시간 +2분"), difference)
    }

    @Test
    fun `submeter distance and equal estimates avoid zero increment claims`() {
        val difference = routeDifference(route(300.2, "a"), route(300.45, "a", "b"))

        assertEquals(RouteDifference("시설 +1곳", "거리 1 m 미만", "예상 시간 같음"), difference)
    }

    @Test
    fun `exactly equal distance and time are labeled equal`() {
        val difference = routeDifference(route(300.0, "a"), route(300.0, "a", "b"))

        assertEquals(RouteDifference("시설 +1곳", "거리 같음", "예상 시간 같음"), difference)
    }

    @Test
    fun `the full allowed detour stays in meters`() {
        val difference = routeDifference(route(2_400.0, "a"), route(3_200.0, "a", "b"))

        assertEquals(RouteDifference("시설 +1곳", "거리 +800 m", "예상 시간 +11분"), difference)
    }

    @Test
    fun `whole route includes both paths and unsnapped endpoint pins`() {
        val standard = route(400.0).copy(points = listOf(RoutePoint(37.57, 127.01), RoutePoint(37.58, 127.02)))
        val alternative = route(440.0).copy(points = listOf(RoutePoint(37.57, 127.01), RoutePoint(37.59, 127.03)))
        val origin = RoutePoint(37.569, 127.009)
        val destination = RoutePoint(37.581, 127.021)
        val comparison = RouteOptions(standard, alternative, startOffsetMeters = 120.0, endOffsetMeters = 110.0)

        assertEquals(standard.points + alternative.points + listOf(origin, destination), comparison.overviewPoints(origin, destination))
        assertEquals(standard.points + listOf(origin, destination), comparison.copy(alternative = null).overviewPoints(origin, destination))
    }

    private fun route(meters: Double, vararg facilities: String) = RoutePath(
        points = emptyList(), distanceMeters = meters, facilityIds = facilities.toSet(),
    )
}
