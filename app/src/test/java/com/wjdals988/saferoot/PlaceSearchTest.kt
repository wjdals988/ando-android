package com.wjdals988.saferoot

import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.routing.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceSearchTest {
    private val center = RoutePoint(37.5663, 126.9779)
    private val cafe = Place("서울카페", RoutePoint(37.574, 126.981), "종로구", category = "카페")
    private val bell = Facility("bell", FacilityType.BELL, "안심벨", 37.5664, 126.9780, "서울특별시 종로구")
    private val light = bell.copy(id = "light", type = FacilityType.LIGHT, name = "보안등")

    @Test
    fun endpointLookupListsNamedBusinessesBeforeCloserFacilityAddressMatches() {
        val results = rankPlaceSearch("서울", center, listOf(cafe), emptyList(), listOf(bell), forEndpoint = true)
        assertEquals(listOf(cafe, bell.asPlace()), results)
    }

    @Test
    fun explicitFacilityCategoryAndAddressStillFindAFacility() {
        val results = rankPlaceSearch(
            "종로구 가로등", center, emptyList(), emptyList(), listOf(bell, light), forEndpoint = true,
        )
        assertEquals(listOf(light.asPlace()), results)
    }

    @Test
    fun retainsNamedIndexAliasOrderAndIndexedDetailsOnDuplicates() {
        val landmark = Place("동대문디자인플라자", RoutePoint(37.566, 127.01), "중구", category = "주요 장소")
        val partial = Place("DDP 디자인스토어", RoutePoint(37.566, 127.009), category = "상점")
        val results = rankPlaceSearch(
            "ddp", center, listOf(landmark, partial), listOf(partial.copy(category = "")), emptyList(), forEndpoint = true,
        )
        assertEquals(listOf(landmark, partial), results)
    }

    @Test
    fun generalMapSearchStillPromotesAnExactFacilityName() {
        val business = cafe.copy(name = "안심벨 카페")
        val results = rankPlaceSearch(
            "안심벨", center, listOf(business), emptyList(), listOf(bell), forEndpoint = false,
        )
        assertEquals(listOf(bell.asPlace(), business), results)
    }
}
