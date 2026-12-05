/*
 * Feature Module: Tracking
 * File: TimelineRecorder.kt
 * Description: Puts the trips you track on your timeline, with nothing to log.
 *
 * A tracked service: once it has left your stop (a minute and a half on), it's recorded from your stop towards where
 * it was heading. A tracked journey: each ride is recorded when it ends, from where you got on to where you got off,
 * if you were tracking when it left.
 *
 * Got on? With location allowed: for a service, you were within 200 m of the stop before it left and more than
 * 350 m away from it afterwards; for a journey's ride, you were within 400 m of its line part-way through. Such trips
 * are confirmed. Settings can keep only confirmed trips, or not record at all.
 */

package com.ssethhyy.journey.tracking

import com.ssethhyy.journey.AppContainer
import com.ssethhyy.journey.data.location.LatLng
import com.ssethhyy.journey.data.model.Departure
import com.ssethhyy.journey.data.planner.GeoPoint
import com.ssethhyy.journey.data.planner.Journey
import com.ssethhyy.journey.data.planner.LegKind
import com.ssethhyy.journey.data.timeline.TimelineSource
import com.ssethhyy.journey.data.timeline.TimelineTrip
import com.ssethhyy.journey.utils.GeoUtils
import java.time.Instant

/** When a tracked trip counts as ridden. Pure, so it can be tested. */
object RideCheck {
    const val AT_STOP_M = 200.0
    const val LEFT_STOP_M = 350.0
    const val ON_LINE_M = 400.0

    /** On a service: at the stop before it left, and well away from it afterwards. */
    fun boardedService(wasAtStop: Boolean, afterMeters: Double?): Boolean = wasAtStop && afterMeters != null && afterMeters >= LEFT_STOP_M

    /** The closest [here] comes to a ride's [path], in metres. */
    fun distanceToPath(here: GeoPoint, path: List<GeoPoint>): Double? {
        if (path.isEmpty()) return null
        if (path.size == 1) return GeoUtils.haversineMeters(here.latitude, here.longitude, path[0].latitude, path[0].longitude)
        return path.zipWithNext().minOf { (a, b) -> com.ssethhyy.journey.data.infra.BoomGateLogic.distanceToSegment(here, a, b) }
    }
}

internal class TimelineRecorder(private val container: AppContainer) {
    private val recorded = HashSet<String>()
    private val rideConfirmed = HashMap<String, Boolean>()
    private var wasAtStop = false
    private var stopPoint: Pair<Double, Double>? = null
    private var lastDeparture: Departure? = null

    /** Called on each turn of the tracking loop. */
    suspend fun onTick(target: TrackingTarget, departure: Departure?, journey: Journey?, here: LatLng?, startedAt: Instant, now: Instant) {
        val settings = container.settingsRepository.current()
        if (!settings.timeline) return
        when (target) {
            is TrackingTarget.Service -> service(target, departure, here, now, settings.timelineConfirmedOnly)
            is TrackingTarget.Trip -> journey?.let { trip(target, it, startedAt, now, settings.timelineConfirmedOnly) }
        }
    }

    private suspend fun location(): LatLng? =
        if (container.locationProvider.hasPermission()) runCatching { container.locationProvider.currentLocation() }.getOrNull() else null

    private suspend fun service(target: TrackingTarget.Service, current: Departure?, here: LatLng?, now: Instant, confirmedOnly: Boolean) {
        // Once it has left, PTV's board no longer lists it: keep the last one seen.
        if (current?.bestTime != null) lastDeparture = current
        val departure = lastDeparture ?: return
        val leaves = departure.bestTime ?: return
        if (stopPoint == null) {
            stopPoint = runCatching { container.ptvRepository.stopDetails(target.mode, target.stopId).stop }.getOrNull()
                ?.takeIf { it.latitude != 0.0 || it.longitude != 0.0 }?.let { it.latitude to it.longitude }
        }
        val stop = stopPoint
        if (now.isBefore(leaves)) {
            if (here != null && stop != null && GeoUtils.haversineMeters(here.latitude, here.longitude, stop.first, stop.second) <= RideCheck.AT_STOP_M) wasAtStop = true
            return
        }
        if (now.isBefore(leaves.plusSeconds(90)) || target.id in recorded) return
        recorded += target.id
        val after = location()?.let { h -> stop?.let { GeoUtils.haversineMeters(h.latitude, h.longitude, it.first, it.second) } }
        val confirmed = RideCheck.boardedService(wasAtStop, after)
        if (confirmedOnly && !confirmed) return
        container.timeline.add(
            TimelineTrip(
                id = "${target.id}:${leaves.epochSecond}",
                startMillis = leaves.toEpochMilli(),
                mode = target.mode,
                line = target.routeLabel,
                routeId = departure.route?.id,
                from = target.stopName,
                fromLat = stop?.first,
                fromLon = stop?.second,
                to = target.headsign,
                toKnown = false,
                confirmed = confirmed,
                source = TimelineSource.TRACKED,
            ),
        )
    }

    private suspend fun trip(target: TrackingTarget.Trip, journey: Journey, startedAt: Instant, now: Instant, confirmedOnly: Boolean) {
        journey.legs.filter { it.kind == LegKind.TRANSIT && it.mode != null && !it.cancelled }.forEach { leg ->
            // Only rides that left while you were tracking.
            if (leg.start.isBefore(startedAt.minusSeconds(120))) return@forEach
            val key = "${target.id}:${leg.start.epochSecond}"
            val midway = !now.isBefore(leg.start.plusSeconds(60)) && now.isBefore(leg.end)
            if (midway && key !in rideConfirmed) {
                rideConfirmed[key] = location()?.let { h -> RideCheck.distanceToPath(GeoPoint(h.latitude, h.longitude), leg.path) }
                    ?.let { it <= RideCheck.ON_LINE_M } ?: false
            }
            if (now.isBefore(leg.end.plusSeconds(30)) || key in recorded) return@forEach
            recorded += key
            val confirmed = rideConfirmed[key] ?: false
            if (confirmedOnly && !confirmed) return@forEach
            val first = leg.path.firstOrNull()
            val last = leg.path.lastOrNull()
            container.timeline.add(
                TimelineTrip(
                    id = key,
                    startMillis = leg.start.toEpochMilli(),
                    endMillis = leg.end.toEpochMilli(),
                    mode = leg.mode!!,
                    line = leg.routeShortName?.takeIf { it.isNotBlank() }?.let { name ->
                        if (leg.mode == com.ssethhyy.journey.data.model.TransportMode.TRAIN || leg.mode == com.ssethhyy.journey.data.model.TransportMode.VLINE) "$name line" else "${leg.mode.label} $name"
                    } ?: leg.label,
                    from = leg.fromName,
                    fromLat = first?.latitude,
                    fromLon = first?.longitude,
                    to = leg.toName,
                    toLat = last?.latitude,
                    toLon = last?.longitude,
                    toKnown = true,
                    confirmed = confirmed,
                    source = TimelineSource.JOURNEY,
                ),
            )
        }
    }
}
