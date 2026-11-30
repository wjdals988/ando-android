package com.wjdals988.saferoot

import com.wjdals988.saferoot.routing.RoutePath
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteComparisonTest {
    @Test
    fun `distance delta is rounded and duration matches route estimates`() {
        val text = routeComparisonText(route(225.0, "a"), route(315.8, "b", "c", "d"))

        assertTrue(text.contains("시설 2곳"))
        assertTrue(text.contains("91 m 더"))
        assertTrue(text.contains("약 2분 더"))
    }

    @Test
    fun `submeter distance and equal estimates avoid zero increment claims`() {
        val text = routeComparisonText(route(300.2, "a"), route(300.45, "a", "b"))

        assertTrue(text.contains("시설 1곳"))
        assertTrue(text.contains("1 m 미만"))
        assertTrue(text.contains("예상 시간은 같아요"))
        assertFalse(text.contains("0 m 더"))
        assertFalse(text.contains("0분 더"))
    }

    @Test
    fun `the full allowed detour stays in meters`() {
        val text = routeComparisonText(route(2_400.0, "a"), route(3_200.0, "a", "b"))

        assertTrue(text.contains("800 m 더"))
        assertTrue(text.contains("약 11분 더"))
    }

    private fun route(meters: Double, vararg facilities: String) = RoutePath(
        points = emptyList(), distanceMeters = meters, facilityIds = facilities.toSet(),
    )
}
