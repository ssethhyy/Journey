/*
 * Feature Module: Live
 * File: LiveVehicles.kt
 * Description: A service's live position, as a stream of dated fixes from both sources at once.
 *
 * Transport Victoria's GTFS Realtime feed is the main source: it says exactly when each position was recorded, and the
 * hub fetches each new feed the moment it's published. PTV's run is read alongside it (it's a small request) and its
 * position is used whenever it's newer than the feed's, or the feed has nothing for this vehicle. Only fixes newer
 * than the last one go out, so the two sources never send the map backwards, and a fix too old to be live is dropped.
 *
 * The feed's vehicle is found by the carriage or fleet numbers PTV gives for the run; failing that, by being the
 * nearest vehicle to the last fix (the search widens with time, as a train can have gone a long way).
 */

package com.ssethhyy.journey.data.live

import com.ssethhyy.journey.data.api.PtvMappers
import com.ssethhyy.journey.data.api.RunDto
import com.ssethhyy.journey.data.crowding.CrowdingFeed
import com.ssethhyy.journey.data.crowding.CrowdingMatcher
import com.ssethhyy.journey.data.crowding.RtVehicle
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.model.VehiclePosition
import com.ssethhyy.journey.utils.GeoUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

enum class LiveSource { GTFS, PTV }

/** One live position of a vehicle, and when it was recorded. */
data class LiveFix(
    val latitude: Double,
    val longitude: Double,
    val bearing: Double?,
    val recordedAt: Instant,
    val source: LiveSource,
    /** Metres a second, when the source sends it. */
    val speedMs: Double? = null,
    /** The vehicle's carriage or fleet numbers as the source names it ("2506T-2545T-711M-712M-789M-790M"). */
    val vehicleLabel: String? = null,
) {
    fun toVehiclePosition(): VehiclePosition =
        VehiclePosition(latitude, longitude, bearing, recordedAt, recordedAt.plusSeconds(LiveFixRules.MAX_AGE_SECONDS))
}

/** Which fixes are passed on. Pure, so it can be tested. */
object LiveFixRules {
    /** Older than this a position isn't live any more. */
    const val MAX_AGE_SECONDS = 180L

    /** Two fixes closer together than this are the same report (one from each source). */
    const val SAME_REPORT_MS = 1_000L

    /** Whether [fix] should go out after [last]: it's live, and newer than the last one by more than a moment. */
    fun accept(fix: LiveFix, last: LiveFix?, now: Instant): Boolean {
        if (fix.recordedAt.isBefore(now.minusSeconds(MAX_AGE_SECONDS))) return false
        // A clock running ahead can date a fix in the future; allow a little, but not minutes.
        if (fix.recordedAt.isAfter(now.plusSeconds(30))) return false
        if (last == null) return true
        return fix.recordedAt.toEpochMilli() - last.recordedAt.toEpochMilli() > SAME_REPORT_MS
    }

    /** How far from the last fix to look for the vehicle in the feed: further the older that fix is. */
    fun searchRadiusMeters(last: LiveFix?, now: Instant): Double {
        last ?: return CrowdingMatcher.NEAREST_METERS
        val ageS = (now.toEpochMilli() - last.recordedAt.toEpochMilli()) / 1000.0
        return (250.0 + 35.0 * ageS.coerceAtLeast(0.0)).coerceAtMost(2_500.0)
    }

    /** The feed's vehicle for this run: by its numbers, or the nearest to [near] within [radius]. */
    fun match(vehicles: List<RtVehicle>, runVehicleIds: String?, near: Pair<Double, Double>?, radius: Double): RtVehicle? {
        val wanted = CrowdingMatcher.tokens(runVehicleIds)
        if (wanted.isNotEmpty()) vehicles.firstOrNull { v -> v.allIds.any { it in wanted } }?.let { return it }
        val point = near ?: return null
        return vehicles
            .filter { it.latitude != null && it.longitude != null }
            .map { it to GeoUtils.haversineMeters(point.first, point.second, it.latitude!!, it.longitude!!) }
            .filter { it.second <= radius }
            .minByOrNull { it.second }
            ?.first
    }
}

class LiveVehicles(
    private val hub: GtfsFeedHub,
    /** PTV's run, with its live position and vehicle; null when it can't be read. */
    private val ptvRun: suspend (runRef: String, routeType: Int) -> RunDto?,
) {
    /**
     * Live fixes for a run, newest only, while collected. [vehicleIds] are PTV's numbers for the run's vehicle;
     * [start] is the last position already known (it seeds the search and isn't sent again).
     */
    fun fixes(runRef: String, mode: TransportMode, vehicleIds: String?, start: VehiclePosition? = null): Flow<LiveFix> = channelFlow {
        val lock = Mutex()
        var last: LiveFix? = start?.recordedAt?.let { LiveFix(start.latitude, start.longitude, start.bearing, it, LiveSource.PTV) }
        var ids = vehicleIds
        var startPoint = start?.let { it.latitude to it.longitude }

        suspend fun offer(fix: LiveFix) = lock.withLock {
            if (LiveFixRules.accept(fix, last, Instant.now())) {
                last = fix
                send(fix)
            }
        }

        // The feed: each new one, as soon as it's out.
        launch {
            hub.watch(CrowdingFeed.forMode(mode)).collect { snapshot ->
                val now = Instant.now()
                val previous = last
                val near = previous?.let { it.latitude to it.longitude } ?: startPoint
                val vehicle = LiveFixRules.match(snapshot.vehicles, ids, near, LiveFixRules.searchRadiusMeters(previous, now)) ?: return@collect
                val lat = vehicle.latitude ?: return@collect
                val lon = vehicle.longitude ?: return@collect
                val recorded = vehicle.timestampSec?.let(Instant::ofEpochSecond) ?: return@collect
                offer(
                    LiveFix(
                        latitude = lat,
                        longitude = lon,
                        bearing = vehicle.bearing?.toDouble(),
                        recordedAt = recorded,
                        source = LiveSource.GTFS,
                        speedMs = vehicle.speedMs?.toDouble(),
                        vehicleLabel = vehicle.label ?: vehicle.id,
                    ),
                )
            }
        }

        // PTV's run: a backup, and sometimes a little newer.
        launch {
            while (isActive) {
                val run = runCatching { ptvRun(runRef, mode.routeType) }.getOrNull()
                if (run != null) {
                    if (ids.isNullOrBlank()) ids = run.vehicleDescriptor?.id?.takeIf { it.isNotBlank() }
                    PtvMappers.vehiclePosition(run.vehiclePosition)?.let { p ->
                        if (startPoint == null) startPoint = p.latitude to p.longitude
                        val recorded = p.recordedAt ?: return@let
                        offer(LiveFix(p.latitude, p.longitude, p.bearing, recorded, LiveSource.PTV, vehicleLabel = run.vehicleDescriptor?.id))
                    }
                }
                delay(PTV_PERIOD_MS)
            }
        }
    }

    companion object {
        /** PTV's positions change about this often; its run is small, so asking this often is cheap. */
        const val PTV_PERIOD_MS = 12_000L
    }
}
