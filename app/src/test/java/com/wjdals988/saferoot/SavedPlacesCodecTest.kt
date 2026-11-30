package com.wjdals988.saferoot

import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.routing.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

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
    fun findsSavedPinsByAliasOrOriginalName() {
        val pin = SavedPlace(Place("지도에서 고른 위치", point), "Study Cafe")
        val sites = listOf(pin, SavedPlace(Place("시청역", point)))
        assertEquals(listOf(pin), sites.matchingSavedPlaces("cafe  study"))
        assertEquals(listOf(pin), sites.matchingSavedPlaces("고른 위치"))
        assertEquals(sites, sites.matchingSavedPlaces(""))
        assertEquals(emptyList<SavedPlace>(), sites.matchingSavedPlaces("서점"))
    }

    @Test
    fun restoresArbitraryLocationsNamedPlacesAndFacilityDetailsInOrder() {
        val savedPlaces = listOf(
            SavedPlace(Place("지도에서 고른 위치", point), "집 근처"),
            SavedPlace(Place("시립대", RoutePoint(37.5834, 127.0594), "서울 동대문구", category = "대학교")),
            SavedPlace(Place(facility.name, point, facility.address, facility, "경찰관서"), "학교 앞 지구대"),
        )

        assertEquals(savedPlaces, SavedPlacesCodec.decode(SavedPlacesCodec.encode(savedPlaces)))
    }

    @Test
    fun restoresEmptyListAfterLastPlaceIsDeleted() {
        assertEquals(emptyList<SavedPlace>(), SavedPlacesCodec.decode(SavedPlacesCodec.encode(emptyList())))
    }

    @Test
    fun loadsV1FacilityAndCanRenameAndRewriteItWithoutLosingAnyFields() {
        val legacy = ByteArrayOutputStream()
        DataOutputStream(legacy).use { output ->
            output.writeInt(1)
            output.writeInt(1)
            output.writeUTF(facility.name)
            output.writeDouble(point.latitude)
            output.writeDouble(point.longitude)
            output.writeUTF(facility.address)
            output.writeUTF("경찰관서")
            output.writeBoolean(true)
            output.writeUTF(facility.id)
            output.writeUTF("POLICE")
            output.writeUTF(facility.name)
            output.writeDouble(facility.latitude)
            output.writeDouble(facility.longitude)
            output.writeUTF(facility.address)
            output.writeUTF(facility.source)
            output.writeUTF(facility.updated)
        }

        val place = Place(facility.name, point, facility.address, facility, "경찰관서")
        val saved = SavedPlacesCodec.decode(legacy.toByteArray()).single()
        assertEquals(SavedPlace(place), saved)
        assertEquals(facility.name, saved.displayName)

        val renamed = requireNotNull(saved.withName("귀갓길 경찰관서"))
        assertEquals(saved.key, renamed.key)
        assertEquals(place, renamed.place)
        assertEquals("귀갓길 경찰관서", renamed.displayName)
        assertEquals(renamed, SavedPlacesCodec.decode(SavedPlacesCodec.encode(listOf(renamed))).single())
    }

    @Test
    fun separatesPinsWithTheSameLabelAndKeepsFacilityIdentityWhenDetailsChange() {
        val firstPin = Place("지도에서 고른 위치", point)
        val secondPin = firstPin.copy(point = RoutePoint(37.5835, 127.0578))
        assertNotEquals(firstPin.savedPlaceKey(), secondPin.savedPlaceKey())

        val renamedPin = requireNotNull(SavedPlace(firstPin).withName("집 근처"))
        assertEquals(firstPin.savedPlaceKey(), renamedPin.key)
        assertEquals(firstPin, renamedPin.place)
        assertEquals(SavedPlace(firstPin), renamedPin.withName("  "))

        val firstFacility = Place(facility.name, point, facility = facility)
        val renamedFacility = firstFacility.copy(name = "지구대", facility = facility.copy(name = "지구대"))
        assertEquals(firstFacility.savedPlaceKey(), renamedFacility.savedPlaceKey())
    }

    @Test
    fun trimsPastedLinesAndCountsSupplementaryCharactersAsOne() {
        val saved = SavedPlace(Place("지도에서 고른 위치", point))
        assertEquals("학교 앞", saved.withName(" 학교\n 앞 ")?.displayName)
        val limit = "🌙".repeat(SAVED_PLACE_NAME_LIMIT)
        assertEquals(limit, saved.withName(limit)?.displayName)
        assertNull(saved.withName(limit + "🌙"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnexpectedTrailingData() {
        SavedPlacesCodec.decode(SavedPlacesCodec.encode(emptyList()) + 0.toByte())
    }
}
