/*
 * Feature Module: Infrastructure
 * File: Infrastructure.kt
 * Description: The railway and road features that change how a trip goes: level crossings (and whether they have boom
 * gates), pedestrian crossings of the line, bridges, tunnels, footbridges and underpasses, rail and tram crossings, and
 * low clearances for buses and coaches.
 *
 * They come from OpenStreetMap (© OpenStreetMap contributors, ODbL), extracted for Victoria and bundled with the app
 * as assets/infrastructure.json, so the map shows them at once and offline. The file is read once, off the main
 * thread, the first time anything asks, and kept in a grid of small cells so "what's near here" is quick.
 *
 * File format: {"v":1,"items":[[kind, lat, lon, name, railBearing, flags], ...]}; kind is [InfraKind.code], name may be
 * "", railBearing is the railway's direction at a crossing in degrees (or -1), flags are [InfraFlags].
 */

package com.ssethhyy.journey.data.infra

import android.content.Context
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.utils.GeoUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.cos
import kotlin.math.floor

/** What a feature is. [crossesRailAtGrade] ones are where you might wait for a train. */
enum class InfraKind(val code: Int, val title: String, val crossesRailAtGrade: Boolean, val separatesFromRail: Boolean) {
    LEVEL_CROSSING(0, "Level crossing", crossesRailAtGrade = true, separatesFromRail = false),
    PEDESTRIAN_CROSSING(1, "Pedestrian crossing", crossesRailAtGrade = true, separatesFromRail = false),
    RAIL_CROSSING(2, "Railway crossing", crossesRailAtGrade = false, separatesFromRail = false),
    RAIL_BRIDGE(3, "Railway bridge", crossesRailAtGrade = false, separatesFromRail = true),
    TRAM_BRIDGE(4, "Tram bridge", crossesRailAtGrade = false, separatesFromRail = true),
    TUNNEL(5, "Railway tunnel", crossesRailAtGrade = false, separatesFromRail = true),
    FOOTBRIDGE(6, "Footbridge", crossesRailAtGrade = false, separatesFromRail = true),
    UNDERPASS(7, "Pedestrian underpass", crossesRailAtGrade = false, separatesFromRail = true),
    ROAD_BRIDGE(8, "Road over the railway", crossesRailAtGrade = false, separatesFromRail = true),
    LOW_CLEARANCE(9, "Low clearance", crossesRailAtGrade = false, separatesFromRail = false),
    ;

    /** The modes it matters to, for the map's mode filters. */
    val modes: Set<TransportMode>
        get() = when (this) {
            LOW_CLEARANCE -> setOf(TransportMode.BUS, TransportMode.NIGHT_BUS, TransportMode.VLINE)
            TRAM_BRIDGE -> setOf(TransportMode.TRAM)
            RAIL_CROSSING -> setOf(TransportMode.TRAIN, TransportMode.TRAM, TransportMode.VLINE)
            LEVEL_CROSSING, PEDESTRIAN_CROSSING -> setOf(TransportMode.TRAIN, TransportMode.VLINE, TransportMode.BUS, TransportMode.TRAM)
            else -> setOf(TransportMode.TRAIN, TransportMode.VLINE)
        }

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun of(code: Int): InfraKind? = byCode[code]
    }
}

/** Groups of features that can be switched off on the map separately. */
enum class InfraGroup(val label: String) {
    CROSSINGS("Level and pedestrian crossings"),
    BRIDGES("Bridges and tunnels"),
    WALKWAYS("Footbridges and underpasses"),
    CLEARANCES("Low clearances"),
    ;

    companion object {
        fun of(kind: InfraKind): InfraGroup = when (kind) {
            InfraKind.LEVEL_CROSSING, InfraKind.PEDESTRIAN_CROSSING, InfraKind.RAIL_CROSSING -> CROSSINGS
            InfraKind.RAIL_BRIDGE, InfraKind.TRAM_BRIDGE, InfraKind.TUNNEL, InfraKind.ROAD_BRIDGE -> BRIDGES
            InfraKind.FOOTBRIDGE, InfraKind.UNDERPASS -> WALKWAYS
            InfraKind.LOW_CLEARANCE -> CLEARANCES
        }
    }
}

object InfraFlags {
    /** Boom gates or gates close it. */
    const val GATES = 1
    /** Flashing lights and bells. */
    const val LIGHTS = 2
    /** On a V/Line or freight-only line rather than Metro. */
    const val REGIONAL = 4
}

data class InfraFeature(
    val kind: InfraKind,
    val latitude: Double,
    val longitude: Double,
    /** A road or path name, or a bridge's name, or a clearance like "3.2 m"; may be blank. */
    val name: String,
    /** The railway's direction at a crossing, degrees from north, or null. */
    val railBearing: Double?,
    val flags: Int,
) {
    val hasGates: Boolean get() = flags and InfraFlags.GATES != 0
    val hasLights: Boolean get() = flags and InfraFlags.LIGHTS != 0

    /** One line about it, like "Boom gates · Grange Rd". */
    val description: String
        get() = buildList {
            when (kind) {
                InfraKind.LEVEL_CROSSING, InfraKind.PEDESTRIAN_CROSSING -> add(
                    when {
                        hasGates -> if (kind == InfraKind.LEVEL_CROSSING) "Boom gates" else "Gated crossing"
                        hasLights -> "Lights and bells"
                        else -> "No gates"
                    },
                )
                else -> Unit
            }
            if (name.isNotBlank()) add(name)
        }.joinToString(" · ")
}

/** Reads and parses the bundled file. Pure, so it can be tested. */
object InfraFile {
    fun parse(text: String): List<InfraFeature> {
        val root = Json.parseToJsonElement(text).jsonObject
        val items = root["items"]?.jsonArray ?: return emptyList()
        return items.mapNotNull { element ->
            runCatching {
                val a = element as JsonArray
                val kind = InfraKind.of(a[0].jsonPrimitive.int) ?: return@runCatching null
                InfraFeature(
                    kind = kind,
                    latitude = a[1].jsonPrimitive.double,
                    longitude = a[2].jsonPrimitive.double,
                    name = a.getOrNull(3)?.jsonPrimitive?.content.orEmpty(),
                    railBearing = a.getOrNull(4)?.jsonPrimitive?.double?.takeIf { it >= 0 },
                    flags = a.getOrNull(5)?.jsonPrimitive?.int ?: 0,
                )
            }.getOrNull()
        }
    }
}

/** Features in cells of about a kilometre, for quick lookups near a point or along a path. */
class InfraIndex(val all: List<InfraFeature>) {
    private val cells: Map<Long, List<InfraFeature>> = all.groupBy { key(cell(it.latitude), cell(it.longitude)) }

    private fun cell(degrees: Double) = floor(degrees / CELL_DEG).toInt()
    private fun key(a: Int, b: Int) = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)

    /** Features within [radiusMeters] of a point, nearest first. */
    fun near(latitude: Double, longitude: Double, radiusMeters: Double, kinds: Set<InfraKind>? = null): List<Pair<InfraFeature, Double>> {
        val span = (radiusMeters / 111_000.0 / CELL_DEG).toInt() + 1
        val spanLon = (radiusMeters / (111_000.0 * cos(Math.toRadians(latitude)).coerceAtLeast(0.2)) / CELL_DEG).toInt() + 1
        val ci = cell(latitude)
        val cj = cell(longitude)
        val found = ArrayList<Pair<InfraFeature, Double>>()
        for (i in ci - span..ci + span) for (j in cj - spanLon..cj + spanLon) {
            cells[key(i, j)]?.forEach { f ->
                if (kinds == null || f.kind in kinds) {
                    val d = GeoUtils.haversineMeters(latitude, longitude, f.latitude, f.longitude)
                    if (d <= radiusMeters) found += f to d
                }
            }
        }
        return found.sortedBy { it.second }
    }

    /** Features in a box (for the visible map). */
    fun inBox(south: Double, west: Double, north: Double, east: Double, limit: Int = 4_000): List<InfraFeature> {
        val out = ArrayList<InfraFeature>()
        for (i in cell(south)..cell(north)) for (j in cell(west)..cell(east)) {
            cells[key(i, j)]?.forEach { f ->
                if (f.latitude in south..north && f.longitude in west..east) {
                    out += f
                    if (out.size >= limit) return out
                }
            }
        }
        return out
    }

    companion object {
        const val CELL_DEG = 0.01
    }
}

class InfrastructureRepository(private val context: Context) {
    private val lock = Mutex()
    @Volatile private var index: InfraIndex? = null

    /** The index, read from the bundled file the first time (an empty one if the file can't be read). */
    suspend fun index(): InfraIndex = index ?: lock.withLock {
        index ?: withContext(Dispatchers.IO) {
            val features = runCatching {
                context.assets.open(ASSET).bufferedReader().use { InfraFile.parse(it.readText()) }
            }.getOrDefault(emptyList())
            InfraIndex(features)
        }.also { index = it }
    }

    companion object {
        const val ASSET = "infrastructure.json"
    }
}
