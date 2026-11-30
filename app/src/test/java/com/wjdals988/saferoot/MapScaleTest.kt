package com.wjdals988.saferoot

import org.junit.Assert.*
import org.junit.Test

class MapScaleTest {
    @Test fun scalesWithVisibleDistanceAndLatitude() {
        val city = mapScale(126.97, 126.98, 37.57, 360f)!!
        assertEquals(100, city.meters)
        assertEquals(40.8f, city.widthDp, 0.3f)
        val closer = mapScale(126.97, 126.975, 37.57, 360f)!!
        assertEquals(50, closer.meters)
        assertEquals(city.widthDp, closer.widthDp, 0.01f)
        assertTrue(mapScale(126.97, 126.98, 0.0, 360f)!!.widthDp > 0f)
    }

    @Test fun handlesWrappedAndUnmeasuredViewports() {
        assertEquals(mapScale(179.0, 181.0, 0.0, 360f), mapScale(179.0, -179.0, 0.0, 360f))
        assertNull(mapScale(127.0, 127.0, 37.0, 360f))
        assertNull(mapScale(127.0, 128.0, 37.0, 0f))
    }
}
