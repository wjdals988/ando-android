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

internal class SavedPlacesStore(directory: File) {
    private val file = AtomicFile(File(directory, "saved_places.dat"))

    fun read(): List<Place> = synchronized(diskLock) {
        try {
            SavedPlacesCodec.decode(file.readFully())
        } catch (_: FileNotFoundException) {
            emptyList()
        }
    }

    fun write(places: List<Place>) = synchronized(diskLock) {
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
    private const val VERSION = 1

    fun encode(places: List<Place>): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(VERSION)
            output.writeInt(places.size)
            for (place in places) {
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
            }
        }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): List<Place> = DataInputStream(bytes.inputStream()).use { input ->
        require(input.readInt() == VERSION) { "Unsupported saved places format" }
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
            Place(name, point, subtitle, facility, category)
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
