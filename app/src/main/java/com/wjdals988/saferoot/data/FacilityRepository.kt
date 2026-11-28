package com.wjdals988.saferoot.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.floor

enum class FacilityType(val label: String) {
    CCTV("CCTV"),
    LIGHT("가로등·보안등"),
    POLICE("경찰관서"),
    BELL("안심벨"),
    SAFE_PLACE("안심지킴이집"),
}

data class Facility(
    val id: String,
    val type: FacilityType,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val address: String = "",
    val source: String = "",
    val updated: String = "",
)

data class FacilitySource(
    val title: String,
    val url: String,
    val license: String,
    val coverage: String,
    val reference: String,
)

class FacilityRepository private constructor(
    facilities: List<Facility>,
    sources: List<FacilitySource>,
    private val coverage: CityCoverage,
) {
    val all: List<Facility> = Collections.unmodifiableList(facilities)
    val sources: List<FacilitySource> = Collections.unmodifiableList(sources)
    val counts: Map<FacilityType, Int> = Collections.unmodifiableMap(
        FacilityType.entries.associateWith { type -> all.count { it.type == type } },
    )

    private val byId = all.associateBy { it.id }
    private val grid = all.groupBy { cellKey(cell(it.latitude), cell(it.longitude)) }

    fun find(id: String): Facility? = byId[id]

    fun coverageContains(latitude: Double, longitude: Double): Boolean =
        coverage.contains(latitude, longitude)

    fun query(
        south: Double,
        west: Double,
        north: Double,
        east: Double,
        types: Set<FacilityType> = ALL_TYPES,
        limit: Int = Int.MAX_VALUE,
    ): List<Facility> {
        if (listOf(south, west, north, east).any { !it.isFinite() } ||
            south > north || west > east || limit < 1 || types.isEmpty() ||
            north < coverage.south || south > coverage.north ||
            east < coverage.west || west > coverage.east
        ) return emptyList()

        val matches = ArrayList<Facility>(minOf(limit, 128))
        val southCell = cell(maxOf(south, coverage.south))
        val northCell = cell(minOf(north, coverage.north))
        val westCell = cell(maxOf(west, coverage.west))
        val eastCell = cell(minOf(east, coverage.east))

        for (latitudeCell in southCell..northCell) {
            for (longitudeCell in westCell..eastCell) {
                val facilities = grid[cellKey(latitudeCell, longitudeCell)].orEmpty()
                for (facility in facilities) {
                    if (facility.type in types && facility.latitude in south..north &&
                        facility.longitude in west..east
                    ) {
                        matches.add(facility)
                        if (matches.size == limit) return matches
                    }
                }
            }
        }
        return matches
    }

    companion object {
        private const val CELL_DEGREES = 0.01
        private val ALL_TYPES = FacilityType.entries.toSet()

        fun load(context: Context): FacilityRepository {
            val facilities = context.assets.open("facilities.tsv.gzip").use { raw ->
                GZIPInputStream(raw).bufferedReader(Charsets.UTF_8).useLines { rows ->
                    rows.filter(String::isNotBlank).map(::parseFacility).toList()
                }
            }
            require(facilities.isNotEmpty()) { "The facility snapshot is empty" }
            require(facilities.map { it.id }.toSet().size == facilities.size) {
                "The facility snapshot contains duplicate identifiers"
            }

            val sourceJson = context.assets.open("facilities-sources.json").bufferedReader()
                .use { JSONArray(it.readText()) }
            val sources = List(sourceJson.length()) { index ->
                val row = sourceJson.getJSONObject(index)
                FacilitySource(
                    title = row.getString("title"),
                    url = row.getString("url"),
                    license = row.getString("license"),
                    coverage = row.getString("coverage"),
                    reference = row.getString("reference"),
                )
            }
            val knownSources = sources.mapTo(mutableSetOf()) { it.title }
            require(facilities.all { it.source in knownSources }) {
                "The facility snapshot references an unknown source"
            }

            val boundaryJson = context.assets.open("facilities-seoul-boundary.geojson")
                .bufferedReader().use { JSONObject(it.readText()) }
            return FacilityRepository(facilities, sources, CityCoverage.fromJson(boundaryJson))
        }

        private fun parseFacility(line: String): Facility {
            val fields = line.split('\t')
            require(fields.size == 8) { "Invalid facility record" }
            return Facility(
                id = fields[0],
                type = FacilityType.valueOf(fields[1]),
                name = fields[2],
                latitude = fields[3].toDouble(),
                longitude = fields[4].toDouble(),
                address = fields[5],
                source = fields[6],
                updated = fields[7],
            ).also {
                require(it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0) {
                    "Invalid facility coordinates"
                }
            }
        }

        private fun cell(value: Double): Int = floor(value / CELL_DEGREES).toInt()

        private fun cellKey(latitude: Int, longitude: Int): Long =
            (latitude.toLong() shl 32) or (longitude.toLong() and 0xffffffffL)
    }
}

private class CityCoverage private constructor(private val polygons: List<List<Ring>>) {
    private val vertices = polygons.flatten().flatMap { it.vertices }
    val south = vertices.minOf { it.latitude }
    val west = vertices.minOf { it.longitude }
    val north = vertices.maxOf { it.latitude }
    val east = vertices.maxOf { it.longitude }

    fun contains(latitude: Double, longitude: Double): Boolean {
        if (latitude !in south..north || longitude !in west..east) return false
        return polygons.any { rings ->
            rings.first().contains(latitude, longitude) &&
                rings.drop(1).none { it.contains(latitude, longitude) }
        }
    }

    private data class Vertex(val latitude: Double, val longitude: Double)

    private class Ring(val vertices: List<Vertex>) {
        fun contains(latitude: Double, longitude: Double): Boolean {
            var inside = false
            var previous = vertices.last()
            for (current in vertices) {
                if (latitude >= minOf(current.latitude, previous.latitude) &&
                    latitude <= maxOf(current.latitude, previous.latitude) &&
                    longitude >= minOf(current.longitude, previous.longitude) &&
                    longitude <= maxOf(current.longitude, previous.longitude)
                ) {
                    val cross = (longitude - current.longitude) *
                        (previous.latitude - current.latitude) -
                        (latitude - current.latitude) * (previous.longitude - current.longitude)
                    if (abs(cross) < 1e-12) return true
                }
                if ((current.latitude > latitude) != (previous.latitude > latitude)) {
                    val intersection = (previous.longitude - current.longitude) *
                        (latitude - current.latitude) / (previous.latitude - current.latitude) +
                        current.longitude
                    if (longitude < intersection) inside = !inside
                }
                previous = current
            }
            return inside
        }
    }

    companion object {
        fun fromJson(json: JSONObject): CityCoverage {
            val coordinates = json.getJSONArray("coordinates")
            val polygons = when (json.getString("type")) {
                "Polygon" -> listOf(parsePolygon(coordinates))
                "MultiPolygon" -> List(coordinates.length()) {
                    parsePolygon(coordinates.getJSONArray(it))
                }
                else -> error("Unsupported city coverage geometry")
            }
            require(polygons.isNotEmpty()) { "The city coverage geometry is empty" }
            return CityCoverage(polygons)
        }

        private fun parsePolygon(rings: JSONArray): List<Ring> {
            require(rings.length() > 0) { "The city coverage polygon has no rings" }
            return List(rings.length()) { ringIndex ->
                val ring = rings.getJSONArray(ringIndex)
                require(ring.length() >= 4) { "The city coverage ring is incomplete" }
                Ring(List(ring.length()) { vertexIndex ->
                    val vertex = ring.getJSONArray(vertexIndex)
                    Vertex(latitude = vertex.getDouble(1), longitude = vertex.getDouble(0))
                })
            }
        }
    }
}
