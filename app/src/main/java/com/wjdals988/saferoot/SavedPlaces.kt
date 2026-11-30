package com.wjdals988.saferoot

import android.util.AtomicFile
import com.wjdals988.saferoot.data.Facility
import com.wjdals988.saferoot.data.FacilityType
import com.wjdals988.saferoot.routing.RoutePoint
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.math.roundToInt

internal const val SAVED_PLACE_NAME_LIMIT = 40

internal data class SavedPlace(val place: Place, val label: String? = null) {
    val key: String get() = place.savedPlaceKey()
    val displayName: String get() = label ?: place.name

    fun withName(name: String): SavedPlace? {
        val normalized = normalizeSavedPlaceName(name)
        if (normalized.codePointCount(0, normalized.length) > SAVED_PLACE_NAME_LIMIT) return null
        return copy(label = normalized.takeUnless { it.isEmpty() || it == place.name })
    }
}

internal fun List<SavedPlace>.matchingSavedPlaces(query: String): List<SavedPlace> {
    if (query.isBlank()) return this
    val words = query.trim().split(Regex("\\s+"))
    return filter { saved ->
        words.all { word -> saved.displayName.contains(word, true) || saved.place.name.contains(word, true) }
    }
}

internal fun normalizeSavedPlaceName(name: String): String =
    name.lineSequence().map(String::trim).filter(String::isNotEmpty).joinToString(" ")

internal class SavedPlacesStore(directory: File) {
    private val file = AtomicFile(File(directory, "saved_places.dat"))

    fun read(): List<SavedPlace> = synchronized(diskLock) {
        try {
            SavedPlacesCodec.decode(file.readFully())
        } catch (_: FileNotFoundException) {
            emptyList()
        }
    }

    fun write(places: List<SavedPlace>) = synchronized(diskLock) {
        val bytes = SavedPlacesCodec.encode(places)
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (error: IOException) {
            file.failWrite(output)
            throw error
        }
    }

    private companion object {
        val diskLock = Any()
    }
}

internal fun Place.savedPlaceKey(): String {
    facility?.let { return "facility:${it.id}" }
    val latitude = (point.latitude * 1_000_000).roundToInt()
    val longitude = (point.longitude * 1_000_000).roundToInt()
    return "place:$latitude:$longitude:$name"
}

internal object SavedPlacesCodec {
    private const val ORIGINAL_VERSION = 1
    private const val VERSION = 2

    fun encode(places: List<SavedPlace>): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(VERSION)
            output.writeInt(places.size)
            for (saved in places) {
                val place = saved.place
                output.writeUTF(place.name)
                output.writeDouble(place.point.latitude)
                output.writeDouble(place.point.longitude)
                output.writeUTF(place.subtitle)
                output.writeUTF(place.category)
                val facility = place.facility
                output.writeBoolean(facility != null)
                if (facility != null) {
                    output.writeUTF(facility.id)
                    output.writeUTF(facility.type.name)
                    output.writeUTF(facility.name)
                    output.writeDouble(facility.latitude)
                    output.writeDouble(facility.longitude)
                    output.writeUTF(facility.address)
                    output.writeUTF(facility.source)
                    output.writeUTF(facility.updated)
                }
                output.writeUTF(saved.label.orEmpty())
            }
        }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): List<SavedPlace> = DataInputStream(bytes.inputStream()).use { input ->
        val version = input.readInt()
        require(version in ORIGINAL_VERSION..VERSION) { "Unsupported saved places format" }
        val count = input.readInt()
        require(count in 0..bytes.size / 16) { "Invalid saved places count" }
        val places = List(count) {
            val name = input.readUTF()
            val point = input.readPoint()
            val subtitle = input.readUTF()
            val category = input.readUTF()
            val facility = if (input.readBoolean()) {
                val id = input.readUTF()
                val type = FacilityType.valueOf(input.readUTF())
                val facilityName = input.readUTF()
                val facilityPoint = input.readPoint()
                Facility(id, type, facilityName, facilityPoint.latitude, facilityPoint.longitude,
                    input.readUTF(), input.readUTF(), input.readUTF())
            } else null
            val saved = SavedPlace(Place(name, point, subtitle, facility, category))
            if (version == ORIGINAL_VERSION) saved else {
                requireNotNull(saved.withName(input.readUTF())) { "Invalid saved place name" }
            }
        }
        require(input.read() == -1) { "Unexpected data after saved places" }
        places
    }

    private fun DataInputStream.readPoint(): RoutePoint {
        val latitude = readDouble()
        val longitude = readDouble()
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0) { "Invalid saved place coordinates" }
        return RoutePoint(latitude, longitude)
    }
}
