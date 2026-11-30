package com.wjdals988.saferoot

import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.routing.RoutePoint
import java.util.PriorityQueue

private const val PLACE_RESULT_LIMIT = 36
private const val ENDPOINT_FACILITY_LIMIT = 12
private val searchWhitespace = Regex("\\s+")

internal fun rankPlaceSearch(
    query: String,
    center: RoutePoint,
    indexedMatches: List<Place>,
    curatedPlaces: List<Place>,
    facilities: List<Facility>,
    forEndpoint: Boolean,
    checkCancellation: () -> Unit = {},
): List<Place> {
    val text = query.trim()
    if (text.isEmpty()) return emptyList()
    val words = text.split(searchWhitespace)
    val exact = compareByDescending<Place> { it.name.equals(text, ignoreCase = true) }
    val order = exact.thenByDescending { it.name.startsWith(text, ignoreCase = true) }
        .thenBy { distanceMeters(center, it.point) }
    val curatedMatches = curatedPlaces.filter { place -> words.all { place.name.contains(it, ignoreCase = true) } }
        .sortedWith(order)
    // Retain the named index's alias and neighborhood ordering for its non-exact matches.
    val named = (indexedMatches + curatedMatches).distinctBy(Place::savedPlaceKey).sortedWith(exact)
    val facilityLimit = if (forEndpoint) ENDPOINT_FACILITY_LIMIT else PLACE_RESULT_LIMIT
    val nearest = PriorityQueue(facilityLimit, order.reversed())
    for (facility in facilities) {
        checkCancellation()
        if (!words.all { word ->
                facility.name.contains(word, ignoreCase = true) ||
                    facility.address.contains(word, ignoreCase = true) ||
                    facility.type.label.contains(word, ignoreCase = true)
            }) continue
        val place = facility.asPlace()
        if (nearest.size < facilityLimit) {
            nearest.add(place)
        } else if (order.compare(place, nearest.peek()) < 0) {
            nearest.remove()
            nearest.add(place)
        }
    }
    if (forEndpoint) return named.take(PLACE_RESULT_LIMIT) + nearest.sortedWith(order)
    return (named + nearest).sortedWith(order).take(PLACE_RESULT_LIMIT)
}
