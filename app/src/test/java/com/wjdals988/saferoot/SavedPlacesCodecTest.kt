package com.wjdals988.saferoot

import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.routing.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SavedPlacesCodecTest {
    private val point = RoutePoint(37.584445, 127.057818)
    private val facility = Facility(
        id = "police-12",
        type = FacilityType.POLICE,
        name = "경찰관서",
        latitude = point.latitude,
        longitude = point.longitude,
        address = "서울 동대문구",
        source = "공공데이터",
        updated = "2026-11-30",
    )

    @Test
    fun restoresArbitraryLocationsNamedPlacesAndFacilityDetailsInOrder() {
        val savedPlaces = listOf(
            Place("지도에서 고른 위치", point),
            Place("시립대", RoutePoint(37.5834, 127.0594), "서울 동대문구", category = "대학교"),
            Place(facility.name, point, facility.address, facility, "경찰관서"),
        )

        assertEquals(savedPlaces, SavedPlacesCodec.decode(SavedPlacesCodec.encode(savedPlaces)))
    }

    @Test
    fun restoresEmptyListAfterLastPlaceIsDeleted() {
        assertEquals(emptyList<Place>(), SavedPlacesCodec.decode(SavedPlacesCodec.encode(emptyList())))
    }

    @Test
    fun separatesPinsWithTheSameLabelAndKeepsFacilityIdentityWhenDetailsChange() {
        val firstPin = Place("지도에서 고른 위치", point)
        val secondPin = firstPin.copy(point = RoutePoint(37.5835, 127.0578))
        assertNotEquals(firstPin.savedPlaceKey(), secondPin.savedPlaceKey())

        val firstFacility = Place(facility.name, point, facility = facility)
        val renamedFacility = firstFacility.copy(name = "지구대", facility = facility.copy(name = "지구대"))
        assertEquals(firstFacility.savedPlaceKey(), renamedFacility.savedPlaceKey())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnexpectedTrailingData() {
        SavedPlacesCodec.decode(SavedPlacesCodec.encode(emptyList()) + 0.toByte())
    }
}
