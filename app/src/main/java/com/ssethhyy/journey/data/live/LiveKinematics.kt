/*
 * Feature Module: Live
 * File: LiveKinematics.kt
 * Description: How fast a service is really going, when it'll reach the stops ahead, and where it probably is when
 * the last live position is a little old.
 *
 * Speed: the feeds don't send one, so it comes from successive positions, each placed along the line through the
 * service's stops and dated by the source (not by when the phone happened to receive it), so the distance and the
 * time between two positions are both right. Readings are smoothed, and a reading that's impossible for a train,
 * tram or bus is ignored.
 *
 * Times: how late the service is running is worked out at the moment its position was recorded (not now, which
 * would count the position's age as delay). For the next stop the time is refined from the remaining distance and
 * the measured speed, allowing for braking into the platform; that correction carries on to the stops after it, as
 * a delay does. The older the position, the less the speed is trusted and the more the timetable is.
 *
 * Position: with no fresh live position the service is moved on from the last one at its measured speed towards the
 * next stop, held there for its dwell, then follows the predicted times, until a new position arrives.
 */

package com.ssethhyy.journey.data.live

import com.ssethhyy.journey.data.model.LivePrediction
import com.ssethhyy.journey.data.model.PatternStop
import com.ssethhyy.journey.data.model.StoppingPattern
import com.ssethhyy.journey.data.model.TripProgress
import com.ssethhyy.journey.data.model.VehiclePosition
import com.ssethhyy.journey.data.model.VehicleProgress
import com.ssethhyy.journey.utils.GeoUtils
import java.time.Duration
import java.time.Instant
import kotlin.math.max

/** Distances along the line through a service's stops. */
class StopLine(stops: List<PatternStop>) {
    val points: List<Pair<Double, Double>> = stops.map { it.stop.latitude to it.stop.longitude }

    /** How far along the line each stop is, in metres from the first. */
    val stopDistance: DoubleArray = DoubleArray(points.size).also { d ->
        for (i in 1 until points.size) {
            d[i] = d[i - 1] + GeoUtils.haversineMeters(points[i - 1].first, points[i - 1].second, points[i].first, points[i].second)
        }
    }

    /** Where the vehicle is along the line, in metres, from its progress. */
    fun distanceOf(progress: VehicleProgress): Double {
        progress.atIndex?.let { return stopDistance[it] }
        val a = stopDistance.getOrElse(progress.afterIndex) { 0.0 }
        val b = stopDistance.getOrElse(progress.afterIndex + 1) { a }
        return a + (b - a) * progress.fraction.coerceIn(0.0, 1.0)
    }

    /** The point [meters] along the line. */
    fun pointAt(meters: Double): Pair<Double, Double>? {
        if (points.isEmpty()) return null
        if (meters <= 0) return points.first()
        val i = stopDistance.indexOfFirst { it >= meters }
        if (i <= 0) return points.last()
        val a = stopDistance[i - 1]
        val b = stopDistance[i]
        val f = if (b > a) (meters - a) / (b - a) else 0.0
        val p = points[i - 1]
        val q = points[i]
        return (p.first + (q.first - p.first) * f) to (p.second + (q.second - p.second) * f)
    }
}

/** A service's speed from its live positions along its line. */
class LiveSpeedEstimator {
    private var lastMeters: Double? = null
    private var lastAt: Instant? = null

    /** Metres a second, smoothed; null until two positions far enough apart in time. */
    var speedMs: Double? = null
        private set

    /** Adds a position [meters] along the line, recorded [at]; [reported] is a speed the source sent, if any. */
    fun add(meters: Double, at: Instant, reported: Double? = null) {
        val previous = lastMeters
        val previousAt = lastAt
        if (previousAt != null && !at.isAfter(previousAt)) return
        val measured = if (previous != null && previousAt != null) {
            val seconds = Duration.between(previousAt, at).toMillis() / 1000.0
            if (seconds in MIN_GAP_S..MAX_GAP_S) ((meters - previous) / seconds).takeIf { it in -2.0..MAX_MS } else null
        } else {
            null
        }
        val reading = reported?.takeIf { it in 0.0..MAX_MS } ?: measured?.coerceAtLeast(0.0)
        if (reading != null) speedMs = speedMs?.let { it + ALPHA * (reading - it) } ?: reading
        lastMeters = meters
        lastAt = at
    }

    companion object {
        const val MIN_GAP_S = 4.0
        const val MAX_GAP_S = 240.0
        /** About 250 km/h: nothing here goes faster. */
        const val MAX_MS = 70.0
        /** How much each new reading counts. */
        const val ALPHA = 0.55
    }
}

object LiveEta {
    /** Typical braking into a platform, metres a second squared. */
    const val BRAKING = 0.9
    /** Below this the vehicle is standing (at a signal, say) and its speed says nothing about when it'll arrive. */
    const val MOVING_MS = 2.5
    /** Further than this, a speed now says little about the arrival. */
    const val PHYSICS_RANGE_M = 4_000.0
    /** After this many seconds a position's speed isn't trusted at all. */
    const val TRUST_S = 120.0

    /**
     * Seconds from where the vehicle was to arriving at a stop [meters] away at [speedMs], braking to a stop at the end;
     * null when it isn't moving or the stop is too far for the speed to say much.
     */
    fun secondsToStop(meters: Double, speedMs: Double?): Double? {
        val v = speedMs?.takeIf { it >= MOVING_MS } ?: return null
        if (meters < 0 || meters > PHYSICS_RANGE_M) return null
        val brakingDistance = v * v / (2 * BRAKING)
        return if (meters <= brakingDistance) {
            // Already braking: time to cover what's left while slowing to a stop.
            2 * meters / v
        } else {
            (meters - brakingDistance) / v + v / BRAKING
        }
    }

    /**
     * The pattern with the stops ahead predicted from [fix] (recorded at its own time) and [speedMs]: the timetable
     * plus how late it was running when the position was recorded, with the next stop refined by distance and speed.
     * Unchanged when the position isn't on the route or the timetable around it is unknown.
     */
    fun apply(pattern: StoppingPattern, fix: VehiclePosition, speedMs: Double?, now: Instant): StoppingPattern {
        val recorded = fix.recordedAt ?: now
        if (!fix.isFresh(now)) return pattern
        val stops = pattern.stops
        if (stops.size < 2) return pattern
        val line = StopLine(stops)
        val progress = TripProgress.locate(line.points, fix.latitude, fix.longitude)?.takeIf(TripProgress::isOnRoute) ?: return pattern
        val delay = LivePrediction.delaySeconds(stops, progress, recorded) ?: return pattern
        val firstAhead = progress.atIndex?.plus(1) ?: (progress.afterIndex + 1)
        if (firstAhead !in stops.indices) return pattern
        var correction = 0L
        val next = stops[firstAhead]
        val nextScheduled = next.scheduled
        if (progress.atIndex == null && nextScheduled != null) {
            val meters = line.stopDistance[firstAhead] - line.distanceOf(progress)
            val physics = secondsToStop(meters, speedMs)
            if (physics != null) {
                val base = nextScheduled.plusSeconds(delay)
                val byPhysics = recorded.plusMillis((physics * 1000).toLong())
                val age = Duration.between(recorded, now).seconds.coerceAtLeast(0)
                val weight = 0.6 * max(0.0, 1.0 - age / TRUST_S)
                correction = (weight * Duration.between(base, byPhysics).seconds).toLong()
                // Never earlier than the timetable: services wait for it.
                if (base.plusSeconds(correction).isBefore(nextScheduled)) correction = Duration.between(base, nextScheduled).seconds
            }
        }
        return pattern.copy(
            stops = stops.mapIndexed { index, ps ->
                val scheduled = ps.scheduled
                if (index < firstAhead || scheduled == null) {
                    ps
                } else {
                    val predicted = scheduled.plusSeconds(delay + correction)
                    ps.copy(estimated = if (predicted.isBefore(now)) now else predicted)
                }
            },
        )
    }
}

object LiveDeadReckoning {
    /** A fix younger than this is shown as it is. */
    const val FRESH_S = 15L
    /** Seconds a service usually stands at a stop. */
    const val DWELL_S = 30L

    /**
     * Where the vehicle probably is at [now], along [line], given its last [fix] at [fixMeters] along the line and the
     * pattern's predicted times: moved on at [speedMs] (or by the predicted time) to the next stop, held there for its
     * dwell, then along the predicted times. Null when there's nothing to go on.
     */
    fun metersAt(pattern: StoppingPattern, line: StopLine, fixMeters: Double, fixAt: Instant, speedMs: Double?, now: Instant): Double? {
        val elapsed = Duration.between(fixAt, now).toMillis() / 1000.0
        if (elapsed <= FRESH_S) return fixMeters
        val stops = pattern.stops
        val nextIndex = line.stopDistance.indexOfFirst { it > fixMeters + 1 }
        if (nextIndex < 0) return fixMeters
        val nextMeters = line.stopDistance[nextIndex]
        val arrive = stops[nextIndex].bestTime
        // Towards the next stop: by speed if it's moving, otherwise by the predicted arrival.
        val toNext = nextMeters - fixMeters
        val travel = when {
            speedMs != null && speedMs >= LiveEta.MOVING_MS -> LiveEta.secondsToStop(toNext, speedMs) ?: (toNext / speedMs)
            arrive != null -> Duration.between(fixAt, arrive).seconds.toDouble().coerceAtLeast(1.0)
            else -> return fixMeters
        }
        if (elapsed < travel) return fixMeters + toNext * (elapsed / travel)
        // At the stop for its dwell, then on along the predicted times.
        var at = fixAt.plusMillis(((travel + DWELL_S) * 1000).toLong())
        if (now.isBefore(at)) return nextMeters
        for (i in nextIndex until stops.size - 1) {
            val nextAt = stops[i + 1].bestTime ?: return line.stopDistance[i]
            if (!nextAt.isAfter(at)) {
                at = nextAt.plusSeconds(DWELL_S)
                if (now.isBefore(at)) return line.stopDistance[i + 1]
                continue
            }
            if (now.isBefore(nextAt)) {
                val span = Duration.between(at, nextAt).toMillis().coerceAtLeast(1)
                val f = Duration.between(at, now).toMillis().toDouble() / span
                return line.stopDistance[i] + (line.stopDistance[i + 1] - line.stopDistance[i]) * f.coerceIn(0.0, 1.0)
            }
            at = nextAt.plusSeconds(DWELL_S)
            if (now.isBefore(at)) return line.stopDistance[i + 1]
        }
        return line.stopDistance.last()
    }
}

/** Where to show the vehicle now: its last live position, moved on by [LiveDeadReckoning] once that's a little old. */
object LivePlacement {
    /** [fix] moved to where the service probably is at [now] (same recorded time), or [fix] itself while it's fresh. */
    fun at(pattern: StoppingPattern, fix: VehiclePosition, speedMs: Double?, now: Instant): VehiclePosition {
        val recorded = fix.recordedAt ?: return fix
        if (Duration.between(recorded, now).seconds <= LiveDeadReckoning.FRESH_S) return fix
        if (pattern.stops.size < 2) return fix
        val line = StopLine(pattern.stops)
        val progress = TripProgress.locate(line.points, fix.latitude, fix.longitude)?.takeIf(TripProgress::isOnRoute) ?: return fix
        val meters = LiveDeadReckoning.metersAt(pattern, line, line.distanceOf(progress), recorded, speedMs, now) ?: return fix
        val (lat, lon) = line.pointAt(meters) ?: return fix
        return fix.copy(latitude = lat, longitude = lon)
    }
}
