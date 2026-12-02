/*
 * Feature Module: Infrastructure
 * File: BoomGates.kt
 * Description: Whether boom gates are likely to hold you up on the way to your stop, and how long for.
 *
 * Which crossing: on a planned journey, the walking path is checked for level crossings it goes through. While
 * tracking (where only your position is known), you have to cross the railway when you and your stop are on opposite
 * sides of the line, and you'll most likely use the crossing nearest to where a straight walk would cut the line;
 * it only counts if that's a level crossing with gates and there's no footbridge or underpass about as close.
 *
 * When the gates close: trains in both directions are found from the stations either side of the crossing. A run
 * that calls at both gives its direction and its real running time, so it passes the crossing at the matching share
 * of the way between them; a run seen at only one station could be going either way, so both are allowed for. Gates
 * come down about [BoomGateLogic.LOWER_BEFORE_S] seconds before a train and go up about [BoomGateLogic.CLEAR_AFTER_S]
 * after it has gone; near a station a stopping train can hold them longer. Closures that overlap (a train each way)
 * are joined, since the gates stay down for both.
 *
 * The wait is what you'd face arriving when you expect to; the advice is to leave that much earlier.
 */

package com.ssethhyy.journey.data.infra

import com.ssethhyy.journey.data.model.Departure
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.planner.GeoPoint
import com.ssethhyy.journey.data.repository.PtvRepository
import com.ssethhyy.journey.utils.GeoUtils
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** When the gates are down for a train (or two). */
data class GateClosure(val start: Instant, val end: Instant) {
    val seconds: Long get() = Duration.between(start, end).seconds
}

data class BoomGateAdvice(
    val crossing: InfraFeature,
    /** When you're expected to reach it. */
    val reachAt: Instant,
    /** Closures around then, joined where they overlap, in order. */
    val closures: List<GateClosure>,
    /** How long you'd wait arriving at [reachAt]. */
    val waitSeconds: Long,
    /** A footbridge, underpass or road bridge nearby that avoids the gates, and how far it is from the crossing. */
    val alternative: Pair<InfraFeature, Double>? = null,
) {
    /** Leave this much earlier to avoid the wait (nothing when there's no wait). */
    val leaveEarlierSeconds: Long get() = if (waitSeconds > 0) waitSeconds + 15 else 0
}

object BoomGateLogic {
    const val LOWER_BEFORE_S = 30L
    const val CLEAR_AFTER_S = 10L
    /** A train stopping at a station this close can hold the gates while it stands. */
    const val NEAR_STATION_M = 350.0
    const val NEAR_STATION_EXTRA_S = 25L
    /** Speed a train passes a crossing near a station at, for trains seen at only one station. */
    const val PASS_SPEED_MS = 15.0
    /** How long a train stands at a station, between arriving and leaving. */
    const val DWELL_S = 30L
    /** A walking path closer than this to a crossing goes through it. */
    const val ON_PATH_M = 18.0
    /** How far from a level crossing a footbridge or underpass can be and still be worth suggesting. */
    const val ALTERNATIVE_M = 250.0

    /** The gates' closure for a train passing at [passAt]; [length] metres long at [speedMs]. */
    fun closure(passAt: Instant, nearStation: Boolean, length: Double = 150.0, speedMs: Double = PASS_SPEED_MS): GateClosure {
        val clearS = (length / speedMs).toLong() + CLEAR_AFTER_S
        val extra = if (nearStation) NEAR_STATION_EXTRA_S else 0L
        return GateClosure(passAt.minusSeconds(LOWER_BEFORE_S + extra), passAt.plusSeconds(clearS))
    }

    /** Joins closures that overlap or touch, in order. */
    fun merge(closures: List<GateClosure>): List<GateClosure> {
        val sorted = closures.sortedBy { it.start }
        val out = ArrayList<GateClosure>()
        for (c in sorted) {
            val last = out.lastOrNull()
            if (last != null && !c.start.isAfter(last.end)) {
                out[out.lastIndex] = GateClosure(last.start, maxOf(last.end, c.end))
            } else {
                out += c
            }
        }
        return out
    }

    /** Seconds until the gates are up, arriving at [reach] (0 when they're up then). */
    fun waitAt(reach: Instant, merged: List<GateClosure>): Long =
        merged.firstOrNull { !reach.isBefore(it.start) && reach.isBefore(it.end) }?.let { Duration.between(reach, it.end).seconds } ?: 0L

    /**
     * When a run calling at two stations passes a crossing between them: [first] and [second] are its times at the
     * stations in the order it reaches them, [dFirst] and [dSecond] the crossing's distance from each.
     */
    fun passBetween(first: Instant, second: Instant, dFirst: Double, dSecond: Double): Instant {
        val running = (Duration.between(first, second).seconds - DWELL_S).coerceAtLeast(20)
        val share = if (dFirst + dSecond > 0) dFirst / (dFirst + dSecond) else 0.5
        return first.plusSeconds((running * share).toLong())
    }

    // ---- Geometry, in metres east/north of a point ----

    private fun local(origin: GeoPoint, p: GeoPoint): Pair<Double, Double> {
        val y = (p.latitude - origin.latitude) * 111_320.0
        val x = (p.longitude - origin.longitude) * 111_320.0 * cos(Math.toRadians(origin.latitude))
        return x to y
    }

    /** Which side of the railway through [crossing] a point is on: positive one side, negative the other. */
    fun side(crossing: InfraFeature, p: GeoPoint): Double? {
        val bearing = crossing.railBearing ?: return null
        val (x, y) = local(GeoPoint(crossing.latitude, crossing.longitude), p)
        val b = Math.toRadians(bearing)
        // Direction of the line (east, north) = (sin b, cos b); cross product's sign gives the side.
        return sin(b) * y - cos(b) * x
    }

    /** How far along the railway through [crossing] a point is (positive in the railway's direction). */
    fun along(crossing: InfraFeature, p: GeoPoint): Double? {
        val bearing = crossing.railBearing ?: return null
        val (x, y) = local(GeoPoint(crossing.latitude, crossing.longitude), p)
        val b = Math.toRadians(bearing)
        return sin(b) * x + cos(b) * y
    }

    /** The level crossings a walking [path] goes through, in the order it reaches them, with the metres walked to each. */
    fun crossingsOnPath(path: List<GeoPoint>, index: InfraIndex): List<Pair<InfraFeature, Double>> {
        if (path.size < 2) return emptyList()
        val found = LinkedHashMap<InfraFeature, Double>()
        var walked = 0.0
        for (i in 0 until path.size - 1) {
            val a = path[i]
            val b = path[i + 1]
            val segment = GeoUtils.haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            val mid = GeoPoint((a.latitude + b.latitude) / 2, (a.longitude + b.longitude) / 2)
            index.near(mid.latitude, mid.longitude, segment / 2 + ON_PATH_M, AT_GRADE).forEach { (f, _) ->
                if (f !in found && distanceToSegment(GeoPoint(f.latitude, f.longitude), a, b) <= ON_PATH_M) {
                    found[f] = walked + GeoUtils.haversineMeters(a.latitude, a.longitude, f.latitude, f.longitude)
                }
            }
            walked += segment
        }
        return found.entries.map { it.key to it.value }.sortedBy { it.second }
    }

    /**
     * The gated level crossing you'll probably use walking (as the crow flies) from [from] to [to], or null when you
     * don't need to cross the railway, or there's a footbridge or underpass about as near.
     */
    fun likelyCrossing(from: GeoPoint, to: GeoPoint, index: InfraIndex): InfraFeature? {
        val straight = GeoUtils.haversineMeters(from.latitude, from.longitude, to.latitude, to.longitude)
        if (straight < 60) return null
        val mid = GeoPoint((from.latitude + to.latitude) / 2, (from.longitude + to.longitude) / 2)
        val candidates = index.near(mid.latitude, mid.longitude, straight / 2 + 600.0, CROSSINGS)
        // Crossings whose railway separates you from the stop.
        val separating = candidates.filter { (f, _) ->
            val a = side(f, from)
            val b = side(f, to)
            a != null && b != null && a * b < 0 && abs(a) > 8 && abs(b) > 8
        }
        if (separating.isEmpty()) return null
        // The crossing nearest the straight walk is the one you'd use.
        val best = separating.minByOrNull { (f, _) -> distanceToSegment(GeoPoint(f.latitude, f.longitude), from, to) } ?: return null
        val crossing = best.first
        if (!crossing.kind.crossesRailAtGrade || !crossing.hasGates) return null
        val viaGate = distanceToSegment(GeoPoint(crossing.latitude, crossing.longitude), from, to)
        // Footbridges and underpasses carry no railway direction, but one about as near the walk crosses the same line.
        val bridge = candidates.filter { it.first.kind.separatesFromRail }
            .minOfOrNull { (f, _) -> distanceToSegment(GeoPoint(f.latitude, f.longitude), from, to) }
        return if (bridge != null && bridge <= viaGate + 80) null else crossing
    }

    /** A footbridge, underpass or road bridge near [crossing] that avoids its gates. */
    fun alternativeTo(crossing: InfraFeature, index: InfraIndex): Pair<InfraFeature, Double>? =
        index.near(crossing.latitude, crossing.longitude, ALTERNATIVE_M, SEPARATED).firstOrNull()

    fun distanceToSegment(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val (px, py) = local(a, p)
        val (bx, by) = local(a, b)
        val len2 = bx * bx + by * by
        val t = if (len2 == 0.0) 0.0 else ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
        return kotlin.math.hypot(px - t * bx, py - t * by)
    }

    val AT_GRADE = setOf(InfraKind.LEVEL_CROSSING, InfraKind.PEDESTRIAN_CROSSING)
    val SEPARATED = setOf(InfraKind.FOOTBRIDGE, InfraKind.UNDERPASS, InfraKind.ROAD_BRIDGE)
    val CROSSINGS = AT_GRADE + SEPARATED
}

/** Looks up the trains that will close a crossing's gates. */
class BoomGateRepository(private val ptv: PtvRepository) {
    /**
     * Advice for reaching [crossing] at [reachAt]: the closures around then and the wait. Null when the crossing has no
     * gates, no railway direction, no stations are near enough to know its trains, or it's too far ahead to say.
     */
    suspend fun advise(crossing: InfraFeature, reachAt: Instant, index: InfraIndex, now: Instant = Instant.now()): BoomGateAdvice? {
        if (!crossing.hasGates || crossing.railBearing == null) return null
        if (reachAt.isAfter(now.plus(Duration.ofMinutes(100)))) return null
        val stations = runCatching {
            ptv.nearbyStops(crossing.latitude, crossing.longitude, setOf(TransportMode.TRAIN, TransportMode.VLINE), radiusMeters = 3_500, maxResults = 8)
        }.getOrNull().orEmpty()
        val point = { s: Stop -> GeoPoint(s.latitude, s.longitude) }
        val ahead = stations.filter { (BoomGateLogic.along(crossing, point(it)) ?: 0.0) > 0 }.minByOrNull { it.distanceTo(crossing) }
        val behind = stations.filter { (BoomGateLogic.along(crossing, point(it)) ?: 0.0) <= 0 }.minByOrNull { it.distanceTo(crossing) }
        val pair = listOfNotNull(ahead, behind)
        if (pair.isEmpty()) return null
        val boards = coroutineScope {
            pair.map { s -> async { s to runCatching { ptv.departures(s.mode, s.id, maxResults = 6).departures }.getOrNull().orEmpty() } }.map { it.await() }
        }
        val nearStation = pair.any { it.distanceTo(crossing) <= BoomGateLogic.NEAR_STATION_M }
        val passes = passTimes(boards.associate { it.first to it.second }, crossing)
        val closures = passes
            .filter { Duration.between(it, reachAt).abs() <= Duration.ofMinutes(12) }
            .map { BoomGateLogic.closure(it, nearStation) }
        val merged = BoomGateLogic.merge(closures)
        return BoomGateAdvice(
            crossing = crossing,
            reachAt = reachAt,
            closures = merged,
            waitSeconds = BoomGateLogic.waitAt(reachAt, merged),
            alternative = BoomGateLogic.alternativeTo(crossing, index),
        )
    }

    /** When each train passes the crossing, from its times at the stations either side. */
    private fun passTimes(boards: Map<Stop, List<Departure>>, crossing: InfraFeature): List<Instant> {
        val stations = boards.keys.toList()
        val byRun = HashMap<String, MutableList<Pair<Stop, Instant>>>()
        val loose = ArrayList<Pair<Stop, Instant>>()
        boards.forEach { (stop, departures) ->
            departures.filter { !it.isCancelled }.forEach { d ->
                val t = d.bestTime ?: return@forEach
                val run = d.runRef
                if (run != null) byRun.getOrPut(run) { mutableListOf() } += stop to t else loose += stop to t
            }
        }
        val passes = ArrayList<Instant>()
        byRun.values.forEach { calls ->
            if (calls.size >= 2 && stations.size >= 2) {
                val (first, second) = calls.sortedBy { it.second }.let { it[0] to it[1] }
                passes += BoomGateLogic.passBetween(first.second, second.second, first.first.distanceTo(crossing), second.first.distanceTo(crossing))
            } else {
                loose += calls.first()
            }
        }
        // Seen at one station only: it could be coming or going, so allow for both.
        loose.forEach { (stop, t) ->
            val travel = (stop.distanceTo(crossing) / BoomGateLogic.PASS_SPEED_MS).toLong()
            passes += t.plusSeconds(travel)
            passes += t.minusSeconds(BoomGateLogic.DWELL_S + travel)
        }
        return passes
    }

    private fun Stop.distanceTo(f: InfraFeature) = GeoUtils.haversineMeters(latitude, longitude, f.latitude, f.longitude)
}

/** The gated level crossings on a journey's walks before each service, with when you'll reach each. */
object JourneyCrossings {
    data class OnTheWay(val crossing: InfraFeature, val reachAt: Instant, val beforeLeg: Int)

    fun find(journey: com.ssethhyy.journey.data.planner.Journey, index: InfraIndex): List<OnTheWay> {
        val legs = journey.legs
        val found = ArrayList<OnTheWay>()
        legs.forEachIndexed { i, leg ->
            if (leg.kind != com.ssethhyy.journey.data.planner.LegKind.WALK) return@forEachIndexed
            // Only walks that lead to a service: that's where being held up matters.
            if (legs.drop(i + 1).none { it.kind == com.ssethhyy.journey.data.planner.LegKind.TRANSIT }) return@forEachIndexed
            val total = leg.distanceMeters?.takeIf { it > 0 } ?: pathLength(leg.path)
            val seconds = Duration.between(leg.start, leg.end).seconds.coerceAtLeast(1)
            BoomGateLogic.crossingsOnPath(leg.path, index).forEach { (crossing, walked) ->
                if (!crossing.hasGates) return@forEach
                val share = if (total > 0) (walked / total).coerceIn(0.0, 1.0) else 0.5
                found += OnTheWay(crossing, leg.start.plusSeconds((seconds * share).toLong()), i)
            }
        }
        return found
    }

    private fun pathLength(path: List<GeoPoint>): Double =
        path.zipWithNext { a, b -> GeoUtils.haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude) }.sum()
}
