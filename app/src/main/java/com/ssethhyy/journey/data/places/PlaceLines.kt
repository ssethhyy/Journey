/*
 * Feature Module: Places
 * File: PlaceLines.kt
 * Description: Which lines from a stop get you to your saved places, and your own primary lines, so stops can put
 * them first (and For You can put the stops that get you home first).
 *
 * Places: each saved place can be turned off (it's only there for quick planning, say a gym off the network) and
 * they're ranked: by default Home, then Work, then the rest as saved; Settings can reorder them.
 *
 * A departure gets you to a place when a stop further along its line, in its direction, is within a walk of the
 * place (Settings, 800 m by default). The line's stops in order come from PTV's stops-on-route for that direction
 * (cached on disk for a week); where PTV doesn't number them in order, the run's own stopping pattern is used. Only
 * direct services count: no changes. A place you're already within a walk of isn't offered.
 *
 * Primary lines: lines (and optionally one direction) you pick in Settings, in your order, for any mode.
 */

package com.ssethhyy.journey.data.places

import com.ssethhyy.journey.data.model.Departure
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.repository.PlaceIcon
import com.ssethhyy.journey.data.repository.PtvRepository
import com.ssethhyy.journey.data.repository.SavedPlace
import com.ssethhyy.journey.utils.GeoUtils
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/** Your places in order of priority, leaving out the ones turned off. Pure, so it can be tested. */
object PlacePriority {
    /**
     * [places] ranked: those in [order] first, in that order, then the rest with Home before Work before everything
     * else (as saved); any in [hidden] are left out.
     */
    fun ordered(places: List<SavedPlace>, order: List<String>, hidden: Collection<String>): List<SavedPlace> {
        val shown = places.filter { it.id !in hidden }
        val position = order.withIndex().associate { (i, id) -> id to i }
        val default = { p: SavedPlace ->
            when (p.icon) {
                PlaceIcon.HOME -> 0
                PlaceIcon.WORK -> 1
                else -> 2
            }
        }
        return shown.withIndex().sortedWith(
            compareBy<IndexedValue<SavedPlace>>({ position[it.value.id] ?: Int.MAX_VALUE }, { default(it.value) }, { it.index }),
        ).map { it.value }
    }

    /** Every place, in priority order, including the hidden ones (for Settings). */
    fun all(places: List<SavedPlace>, order: List<String>): List<SavedPlace> = ordered(places, order, emptySet())
}

/** A line you've picked to come first, for any mode, and optionally one direction of it. */
data class PrimaryLine(
    val routeType: Int,
    val routeId: Int,
    /** Null for both directions. */
    val directionId: Int?,
    /** What to call it, like "Hurstbridge" or "86". */
    val label: String,
    /** The direction's name, like "City (Flinders Street)", when there is one. */
    val directionName: String? = null,
) {
    val key: String get() = "$routeType:$routeId:${directionId ?: "*"}"

    fun matches(d: Departure, mode: TransportMode): Boolean =
        mode.routeType == routeType && d.route?.id == routeId && (directionId == null || d.directionId == directionId)

    fun encode(): String = listOf(routeType, routeId, directionId ?: -1, clean(label), clean(directionName.orEmpty())).joinToString("|")

    companion object {
        private fun clean(s: String) = s.replace('|', '/').trim()

        fun decode(raw: String): PrimaryLine? {
            val parts = raw.split('|')
            if (parts.size < 4) return null
            return PrimaryLine(
                routeType = parts[0].toIntOrNull() ?: return null,
                routeId = parts[1].toIntOrNull() ?: return null,
                directionId = parts[2].toIntOrNull()?.takeIf { it >= 0 },
                label = parts[3],
                directionName = parts.getOrNull(4)?.takeIf { it.isNotBlank() },
            )
        }

        fun decodeAll(raw: List<String>): List<PrimaryLine> = raw.mapNotNull(::decode)
    }
}

/** A departure's line and direction that gets you to [place], getting off at [alight]. */
data class PlaceLink(
    val place: SavedPlace,
    /** 0 for your top place. */
    val rank: Int,
    val routeId: Int,
    val directionId: Int,
    val alight: Stop,
    /** The walk from where you get off to the place. */
    val walkMeters: Double,
)

/** Which way along a line reaches which places. Pure, so it can be tested. */
object PlaceReach {
    /**
     * The places reachable getting off at one of [downstream] (the stops after yours, in order), each with the
     * nearest stop to get off at; [places] are in priority order.
     */
    fun reach(downstream: List<Stop>, places: List<SavedPlace>, walkMeters: Double): List<Pair<SavedPlace, Pair<Stop, Double>>> =
        places.mapNotNull { place ->
            downstream
                .filter { it.latitude != 0.0 || it.longitude != 0.0 }
                .map { it to GeoUtils.haversineMeters(it.latitude, it.longitude, place.latitude, place.longitude) }
                .filter { it.second <= walkMeters }
                .minByOrNull { it.second }
                ?.let { place to it }
        }

    /** The stops after [stopId] in [ordered] (empty when it isn't there). */
    fun after(ordered: List<Stop>, stopId: Int): List<Stop> {
        val i = ordered.indexOfFirst { it.id == stopId }
        return if (i < 0) emptyList() else ordered.drop(i + 1)
    }

    /** Whether PTV numbered a line's stops in order (it sometimes sends 0 for every stop). */
    fun inOrder(stops: List<Stop>): Boolean = stops.size > 1 && stops.map { it.sequence }.distinct().size > stops.size / 2
}

class PlaceLineFinder(private val ptv: PtvRepository) {
    private val downstreamCache = ConcurrentHashMap<String, List<Stop>>()
    private val limiter = Semaphore(4)

    /**
     * The links from [stop] to [places] (already in priority order, turned-off ones left out) for each line and
     * direction among [departures], best first: higher-priority place, then a shorter walk.
     */
    suspend fun links(stop: Stop, departures: List<Departure>, places: List<SavedPlace>, walkMeters: Double): List<PlaceLink> {
        if (places.isEmpty()) return emptyList()
        // Places already a walk from here aren't somewhere to catch a service to.
        val targets = places.filter { GeoUtils.haversineMeters(stop.latitude, stop.longitude, it.latitude, it.longitude) > walkMeters }
        if (targets.isEmpty()) return emptyList()
        val lines = departures.filter { it.route != null && !it.isCancelled }.distinctBy { it.route!!.id to it.directionId }
        val found = coroutineScope {
            lines.map { d ->
                async {
                    limiter.withPermit {
                        val downstream = runCatching { downstream(stop, d) }.getOrNull().orEmpty()
                        PlaceReach.reach(downstream, targets, walkMeters).map { (place, alight) ->
                            PlaceLink(place, places.indexOf(place), d.route!!.id, d.directionId, alight.first, alight.second)
                        }
                    }
                }
            }.flatMap { it.await() }
        }
        return found.sortedWith(compareBy({ it.rank }, { it.walkMeters }))
    }

    /** The stops after [stop] on [d]'s line in its direction. */
    private suspend fun downstream(stop: Stop, d: Departure): List<Stop> {
        val route = d.route ?: return emptyList()
        val key = "${stop.mode.routeType}:${route.id}:${d.directionId}:${stop.id}"
        downstreamCache[key]?.let { return it }
        val onRoute = runCatching { ptv.stopsOnRoute(route.id, stop.mode, d.directionId) }.getOrNull().orEmpty()
        val result = if (PlaceReach.inOrder(onRoute) && onRoute.any { it.id == stop.id }) {
            PlaceReach.after(onRoute, stop.id)
        } else {
            // Fall back to this run's own stops in order.
            val run = d.runRef ?: return emptyList()
            val pattern = runCatching { ptv.stoppingPattern(run, stop.mode, withPath = false) }.getOrNull() ?: return emptyList()
            PlaceReach.after(pattern.stops.map { it.stop }, stop.id)
        }
        downstreamCache[key] = result
        return result
    }
}
