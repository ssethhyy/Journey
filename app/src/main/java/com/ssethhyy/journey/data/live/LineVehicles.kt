/*
 * Feature Module: Live
 * File: LineVehicles.kt
 * Description: Live-position logic for the vehicles on a line: matching the live feed's vehicles to a PTV line, which way
 * each is going, and the running speeds learned on each line. (The map no longer shows every vehicle on a line; this is
 * kept for the live tracking logic to build on.)
 *
 * Which vehicles: Transport Victoria's GTFS Realtime feed names each vehicle's route ("aus:vic:vic-02-SUY:" for the
 * Sunbury line, "aus:vic:vic-03-86:" for the 86 tram, "903" for the 903 bus); PTV calls the same route "2-SUY", "3-086"
 * and "4-903". The last code of each is compared, without leading zeros. Bus numbers repeat between towns, so a
 * vehicle must also be on the line itself.
 *
 * Speeds: how fast vehicles really run on each line and direction is learned from successive positions (only while
 * they're moving, so stops don't drag it down) and kept between sessions, so a vehicle that has just appeared starts
 * off at the line's real speed rather than a guess. The motion model then refines it per vehicle.
 */

package com.ssethhyy.journey.data.live

import android.content.Context
import com.ssethhyy.journey.data.crowding.RtVehicle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** Matching the feed's route ids to PTV's. Pure, so it can be tested. */
object LineRouteMatch {
    /** The route's own code: "aus:vic:vic-02-SUY:" and "2-SUY" both to "SUY", "3-086" and "aus:vic:vic-03-86:" to "86". */
    fun code(id: String?): String? {
        val last = id?.trim()?.trimEnd(':')?.substringAfterLast(':')?.substringAfterLast('-')?.uppercase() ?: return null
        if (last.isEmpty()) return null
        val stripped = last.trimStart('0')
        return stripped.ifEmpty { "0" }
    }

    /** Whether the feed's [feedRouteId] is the PTV route with [ptvGtfsId] (or, failing that, route number [ptvNumber]). */
    fun matches(feedRouteId: String?, ptvGtfsId: String?, ptvNumber: String?): Boolean {
        val feed = code(feedRouteId) ?: return false
        code(ptvGtfsId)?.let { return it == feed }
        return code(ptvNumber) == feed
    }

    /** A stable name for a vehicle across feeds: its id, else its label, else its trip. */
    fun vehicleKey(v: RtVehicle): String? = v.id?.takeIf { it.isNotBlank() } ?: v.label?.takeIf { it.isNotBlank() } ?: v.tripId
}

/** Which way along a line a vehicle is going. Pure, so it can be tested. */
object LineDirection {
    /** The smallest angle between two bearings, degrees. */
    fun angle(a: Double, b: Double): Double {
        val d = abs(((a - b) % 360 + 360) % 360)
        return if (d > 180) 360 - d else d
    }

    /**
     * The direction (an index into the candidates) whose track runs within 70° of the vehicle's [bearing], when exactly
     * one does; null when there's no bearing or it doesn't settle it.
     */
    fun byBearing(bearing: Double?, trackHeadings: List<Double?>): Int? {
        bearing ?: return null
        val fits = trackHeadings.withIndex().filter { (_, h) -> h != null && angle(bearing, h) <= 70.0 }
        return fits.singleOrNull()?.index
    }

    /** From two positions along a direction's track: true when it moved forward, false back, null when it barely moved. */
    fun movedForward(fromMeters: Double, toMeters: Double, threshold: Double = 25.0): Boolean? = when {
        toMeters - fromMeters > threshold -> true
        fromMeters - toMeters > threshold -> false
        else -> null
    }
}

/** How fast vehicles really run on each line and direction, learned and kept between sessions. */
class LineSpeedStore(private val file: File?) {
    private val speeds = ConcurrentHashMap<String, Double>()
    @Volatile private var loaded = false
    @Volatile private var dirty = false
    private var lastSaved = 0L

    constructor(context: Context) : this(File(context.applicationContext.filesDir, "line_speeds.json"))

    private fun load() {
        if (loaded) return
        loaded = true
        val f = file ?: return
        runCatching {
            if (f.exists()) speeds.putAll(json.decodeFromString(serializer, f.readText()))
        }
    }

    /** The learned running speed (m/s) for [key], or null when nothing has been seen yet. */
    fun speed(key: String): Double? {
        load()
        return speeds[key]
    }

    /**
     * Adds a reading: [meters] covered in [seconds] between two positions of one vehicle. Only moving stretches count
     * (no standing at stops), and readings impossible for [maxMs] are ignored.
     */
    fun observe(key: String, meters: Double, seconds: Double, minMs: Double, maxMs: Double) {
        load()
        if (seconds !in 15.0..240.0 || meters <= 0) return
        val ms = meters / seconds
        if (ms < minMs || ms > maxMs * 1.2) return
        speeds[key] = speeds[key]?.let { it + ALPHA * (ms - it) } ?: ms
        dirty = true
    }

    /** Writes the speeds to disk, at most once a minute (or now, with [force]). */
    suspend fun save(force: Boolean = false) {
        val f = file ?: return
        val now = System.currentTimeMillis()
        if (!dirty || (!force && now - lastSaved < 60_000)) return
        lastSaved = now
        dirty = false
        val snapshot = HashMap(speeds)
        withContext(Dispatchers.IO) { runCatching { f.writeText(json.encodeToString(serializer, snapshot)) } }
    }

    companion object {
        private const val ALPHA = 0.2
        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = MapSerializer(String.serializer(), Double.serializer())

        fun key(routeType: Int, routeId: Int, directionId: Int) = "$routeType:$routeId:$directionId"
    }
}
