package com.wjdals988.saferoot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteOriginTest {
    @Test
    fun `slow fix is rejected after manual choice or leaving the route planner`() {
        val request = LocationRequest(LocationAction.AUTO_ROUTE_START, 1)

        assertTrue(request.isCurrent(request, inRoute = true))
        assertFalse(request.isCurrent(null, inRoute = true))
        assertFalse(request.isCurrent(request, inRoute = false))
    }

    @Test
    fun `a replaced request cannot override the newest attempt`() {
        val first = LocationRequest(LocationAction.AUTO_ROUTE_START, 1)
        val retry = LocationRequest(LocationAction.ROUTE_START, 2)
        val shortcut = LocationRequest(LocationAction.QUICK_ROUTE, 3)

        assertFalse(first.isCurrent(retry, inRoute = true))
        assertFalse(retry.isCurrent(shortcut, inRoute = true))
        assertTrue(shortcut.isCurrent(shortcut, inRoute = true))
        assertTrue(LocationRequest(LocationAction.CENTER).isCurrent(null, inRoute = false))
    }

    @Test
    fun `only a real recent fix can supply the current origin`() {
        val now = 120_000_000_000L
        val max = CURRENT_ORIGIN_MAX_AGE_NANOS

        assertTrue(isRecentLocationFix(now - max, now, max))
        assertFalse(isRecentLocationFix(now - max - 1, now, max))
        assertFalse(isRecentLocationFix(now + 1, now, max))
        assertFalse(isRecentLocationFix(0, now, max))
        assertTrue(RouteOrigin.Current(now - max - 1).isOutdated(now))
        assertFalse(RouteOrigin.Manual.isOutdated(now))
        assertFalse(RouteOrigin.Unavailable(LocationFailure.PERMISSION).isOutdated(now))
    }
}
