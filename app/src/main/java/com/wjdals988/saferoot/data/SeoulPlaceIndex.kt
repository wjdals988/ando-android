package com.wjdals988.saferoot.data

import android.content.Context
import java.text.Normalizer
import java.util.Collections
import java.util.Locale
import java.util.PriorityQueue
import java.util.zip.GZIPInputStream
import kotlin.math.cos
import kotlin.math.floor

internal enum class NamedPlaceType(val label: String, val minZoom: Double, val priority: Int) {
    STATION("역·터미널", 13.7, 0),
    LANDMARK("주요 장소", 14.5, 1),
    PARK("공원", 14.5, 2),
    HEALTH("병원·의원", 15.0, 3),
    SCHOOL("학교", 15.3, 4),
    CONVENIENCE("편의점", 16.0, 5),
    PHARMACY("약국", 16.0, 6),
    CAFE("카페", 16.0, 7),
    RESTAURANT("음식점", 16.0, 8),
    SHOP("상점", 16.0, 9),
    BUILDING("건물", 16.4, 10),
}

internal data class NamedPlace(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val type: NamedPlaceType,
    val address: String,
)

internal class SeoulPlaceIndex private constructor(private val entries: List<Entry>) {
    val all: List<NamedPlace> = Collections.unmodifiableList(entries.map(Entry::place))
    private val byId = all.associateBy(NamedPlace::id)
    private val grid = all.groupBy { gridKey(cell(it.latitude), cell(it.longitude)) }
    private val southLimit = all.minOf(NamedPlace::latitude)
    private val westLimit = all.minOf(NamedPlace::longitude)
    private val northLimit = all.maxOf(NamedPlace::latitude)
    private val eastLimit = all.maxOf(NamedPlace::longitude)

    fun find(id: String): NamedPlace? = byId[id]

    fun search(
        text: String,
        centerLatitude: Double,
        centerLongitude: Double,
        limit: Int = 36,
        checkCancellation: () -> Unit = {},
    ): List<NamedPlace> {
        val compact = key(text)
        if (compact.isEmpty() || limit < 1) return emptyList()
        val words = text.trim().split(WHITESPACE).map(::key).filter(String::isNotEmpty)
        val lngWeight = longitudeWeight(centerLatitude)
        val order = compareByDescending<Entry> { it.nameKey == compact }
            .thenByDescending { compact in it.aliases }
            .thenByDescending { it.nameKey.startsWith(compact) }
            .thenBy { distanceKey(it.place, centerLatitude, centerLongitude, lngWeight) }
            .thenBy { it.place.name }
            .thenBy { it.place.id }
        val best = PriorityQueue(minOf(limit, entries.size), order.reversed())
        for (entry in entries) {
            checkCancellation()
            val matches = entry.nameKey.contains(compact) || entry.aliases.any { it.contains(compact) } ||
                words.all { word -> entry.searchKey.contains(word) }
            if (!matches) continue
            if (best.size < limit) {
                best.add(entry)
            } else if (order.compare(entry, best.peek()) < 0) {
                best.remove()
                best.add(entry)
            }
        }
        return best.sortedWith(order).map(Entry::place)
    }

    fun viewport(
        south: Double,
        west: Double,
        north: Double,
        east: Double,
        zoom: Double,
        limit: Int = 52,
    ): List<NamedPlace> {
        if (!south.isFinite() || !west.isFinite() || !north.isFinite() || !east.isFinite() ||
            !zoom.isFinite() || south >= north || west >= east || zoom < MIN_LABEL_ZOOM || limit < 1 ||
            north < southLimit || south > northLimit || east < westLimit || west > eastLimit
        ) {
            return emptyList()
        }
        val centerLatitude = (south + north) / 2
        val centerLongitude = (west + east) / 2
        val lngWeight = longitudeWeight(centerLatitude)
        val candidates = ArrayList<NamedPlace>()
        for (latitudeCell in cell(maxOf(south, southLimit))..cell(minOf(north, northLimit))) {
            for (longitudeCell in cell(maxOf(west, westLimit))..cell(minOf(east, eastLimit))) {
                for (place in grid[gridKey(latitudeCell, longitudeCell)].orEmpty()) {
                    if (place.type.minZoom <= zoom && place.latitude in south..north &&
                        place.longitude in west..east
                    ) {
                        candidates.add(place)
                    }
                }
            }
        }
        candidates.sortWith(
            compareBy<NamedPlace> { it.type.priority > NamedPlaceType.SCHOOL.priority }
                .thenBy { distanceKey(it, centerLatitude, centerLongitude, lngWeight) }
                .thenBy { it.type.priority }
                .thenBy { it.id },
        )
        // Spread candidates across the viewport before MapLibre resolves text collisions.
        val rowStep = (north - south) / 8
        val columnStep = (east - west) / 6
        val occupied = HashMap<Long, Int>()
        val countsByType = IntArray(NamedPlaceType.entries.size)
        val typeLimit = maxOf(1, limit / 4)
        val accepted = ArrayList<NamedPlace>(minOf(limit, candidates.size))
        for (place in candidates) {
            val row = floor((place.latitude - south) / rowStep).toInt()
            val column = floor((place.longitude - west) / columnStep).toInt()
            val cell = gridKey(row, column)
            val count = occupied[cell] ?: 0
            val type = place.type.ordinal
            if (count >= 2 || countsByType[type] >= typeLimit) continue
            occupied[cell] = count + 1
            countsByType[type]++
            accepted += place
            if (accepted.size == limit) break
        }
        return accepted
    }

    private data class Entry(
        val place: NamedPlace,
        val nameKey: String,
        val aliases: Set<String>,
        val searchKey: String,
    )

    companion object {
        const val MIN_LABEL_ZOOM = 13.7
        private const val ASSET = "map_places_seoul.tsv.gzip"
        private const val CELL_DEGREES = 0.01
        private val WHITESPACE = Regex("\\s+")

        @Volatile private var cached: SeoulPlaceIndex? = null

        fun load(context: Context): SeoulPlaceIndex = cached ?: synchronized(this) {
            cached ?: context.assets.open(ASSET).use { raw ->
                GZIPInputStream(raw).bufferedReader(Charsets.UTF_8).useLines { lines ->
                    val entries = lines.filter(String::isNotBlank).map(::parse).toList()
                    require(entries.isNotEmpty()) { "The Seoul place index is empty" }
                    SeoulPlaceIndex(entries).also { cached = it }
                }
            }
        }

        private fun parse(line: String): Entry {
            val fields = line.split('\t')
            require(fields.size == 7) { "Invalid Seoul place index entry" }
            val place = NamedPlace(
                id = fields[0],
                name = fields[2],
                latitude = fields[3].toDouble(),
                longitude = fields[4].toDouble(),
                type = NamedPlaceType.valueOf(fields[1]),
                address = fields[5],
            )
            val aliases = fields[6].split(" | ").map(::key).filter(String::isNotEmpty).toSet()
            val name = key(place.name)
            return Entry(place, name, aliases, (listOf(name, key(place.address), key(place.type.label)) + aliases).joinToString(" "))
        }

        private fun key(value: String): String =
            Normalizer.normalize(value, Normalizer.Form.NFKC)
                .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

        private fun cell(value: Double): Int = floor(value / CELL_DEGREES).toInt()

        private fun gridKey(row: Int, column: Int): Long =
            (row.toLong() shl 32) or (column.toLong() and 0xffffffffL)

        private fun longitudeWeight(latitude: Double): Double = cos(Math.toRadians(latitude))

        private fun distanceKey(
            place: NamedPlace,
            latitude: Double,
            longitude: Double,
            lngWeight: Double,
        ): Double {
            val dy = place.latitude - latitude
            val dx = (place.longitude - longitude) * lngWeight
            return dy * dy + dx * dx
        }
    }
}
