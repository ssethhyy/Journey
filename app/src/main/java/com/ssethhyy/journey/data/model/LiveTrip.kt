/*
 * Feature Module: Data / Model
 * File: LiveTrip.kt
 * Description: What a service's live position says: how late it's running, so when it'll reach each stop, how fast
 * it's going, and how far it has to go to your stop.
 *
 * Transport Victoria's GTFS Realtime position is more accurate and more up to date than PTV's predictions, so the
 * predicted times come from where the vehicle actually is: the timetable says when it should be at that spot, and the
 * difference is how late it's running. Services don't leave early, so it's never counted as early.
 */

package com.ssethhyy.journey.data.model

import com.ssethhyy.journey.utils.GeoUtils
import java.time.Duration
import java.time.Instant

object LivePrediction {
    /**
     * How many seconds behind the timetable the vehicle is, from where it is now: [now] minus the time the timetable
     * has it at that spot (between two stops by how far along it is, or at the stop it's standing at). Null when the
     * timetable times around it aren't known.
     */
    fun delaySeconds(stops: List<PatternStop>, progress: VehicleProgress, now: Instant): Long? {
        val atTimetable: Instant = progress.atIndex?.let { stops.getOrNull(it)?.scheduled } ?: run {
            val a = stops.getOrNull(progress.afterIndex)?.scheduled ?: return null
            val b = stops.getOrNull(progress.afterIndex + 1)?.scheduled ?: return null
            val span = Duration.between(a, b).seconds.coerceAtLeast(0)
            a.plusSeconds(Math.round(span * progress.fraction.coerceIn(0.0, 1.0)))
        }
        // Never early: a service waits at its stops for the timetable.
        return Duration.between(atTimetable, now).seconds.coerceAtLeast(0)
    }

    /**
     * The pattern with each stop still ahead predicted from the live position: its timetable time plus how late the
     * vehicle is running, and never before [now]. Unchanged when there's no fresh position, it isn't on this route, or
     * the timetable around it is unknown.
     */
    fun apply(pattern: StoppingPattern, now: Instant): StoppingPattern {
        val vehicle = pattern.vehiclePosition?.takeIf { it.isFresh(now) } ?: return pattern
        val stops = pattern.stops
        val points = stops.map { it.stop.latitude to it.stop.longitude }
        val progress = TripProgress.locate(points, vehicle.latitude, vehicle.longitude)?.takeIf(TripProgress::isOnRoute) ?: return pattern
        // How late it was when the position was recorded: measuring against now would count the position's age as delay.
        val delay = delaySeconds(stops, progress, vehicle.recordedAt?.takeIf { !it.isAfter(now) } ?: now) ?: return pattern
        val firstAhead = progress.atIndex?.plus(1) ?: (progress.afterIndex + 1)
        return pattern.copy(
            stops = stops.mapIndexed { index, ps ->
                val scheduled = ps.scheduled
                if (index < firstAhead || scheduled == null) {
                    ps
                } else {
                    val predicted = scheduled.plusSeconds(delay)
                    ps.copy(estimated = if (predicted.isBefore(now)) now else predicted)
                }
            },
        )
    }
}

object LiveSpeed {
    /** Below this a vehicle counts as stopped (km/h). */
    const val STOPPED_KMH = 3.0

    /**
     * Speed in km/h between two live positions, or null when they're too close together in time to tell (under 5 s),
     * too far apart to mean anything now (over 3 min), or the jump is impossible for a train, tram or bus.
     */
    fun kmh(from: VehiclePosition, to: VehiclePosition): Double? {
        val a = from.recordedAt ?: return null
        val b = to.recordedAt ?: return null
        val seconds = Duration.between(a, b).toMillis() / 1000.0
        if (seconds < 5 || seconds > 180) return null
        val meters = GeoUtils.haversineMeters(from.latitude, from.longitude, to.latitude, to.longitude)
        val kmh = meters / seconds * 3.6
        return kmh.takeIf { it <= 200 }
    }
}

object LiveDistance {
    /**
     * How far the vehicle has left to go to stop [toIndex], along the line through the stops, in metres, and how many
     * stops that is. Null when it has already passed (or is at) that stop.
     */
    fun toStop(stops: List<PatternStop>, progress: VehicleProgress, vehicle: VehiclePosition, toIndex: Int): Pair<Double, Int>? {
        val current = progress.atIndex ?: progress.afterIndex
        if (toIndex <= current || toIndex !in stops.indices) return null
        val next = progress.atIndex?.plus(1) ?: (progress.afterIndex + 1)
        var meters = GeoUtils.haversineMeters(vehicle.latitude, vehicle.longitude, stops[next].stop.latitude, stops[next].stop.longitude)
        for (i in next until toIndex) {
            meters += GeoUtils.haversineMeters(stops[i].stop.latitude, stops[i].stop.longitude, stops[i + 1].stop.latitude, stops[i + 1].stop.longitude)
        }
        return meters to (toIndex - current)
    }
}
