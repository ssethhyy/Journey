/*
 * Feature Module: Favourites
 * File: NearbySection.kt
 * Description: The closest stops on For You, with their next departure. Shares the Map tab's nearby data, so
 * both always agree and the location is only looked up once.
 */

package com.ssethhyy.journey.ui.screens.favourites

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.ui.LoadState
import com.ssethhyy.journey.ui.components.SectionLabel
import com.ssethhyy.journey.ui.components.Sym
import com.ssethhyy.journey.ui.components.hapticClick
import com.ssethhyy.journey.ui.screens.map.NearbyStopRow
import com.ssethhyy.journey.ui.screens.nearby.LocationStatus
import com.ssethhyy.journey.ui.screens.nearby.NearbyUiState
import com.ssethhyy.journey.utils.DistanceFormatter
import java.time.Instant

fun LazyListScope.nearbySection(
    state: NearbyUiState,
    count: Int,
    now: Instant,
    onOpenStop: (Stop) -> Unit,
    onOpenMap: () -> Unit,
    onEnableLocation: () -> Unit,
    showTitle: Boolean = true,
    collapsed: Boolean = false,
    onToggle: () -> Unit = {},
    showMapButton: Boolean = true,
) {
    // One block, collapsing with the same animation as every other widget.
    item(key = "w_nearby") {
        CollapsibleWidget(
            "Near you",
            showTitle,
            collapsed,
            onToggle,
            Modifier.animateItem(placementSpec = null),
            trailing = if (showMapButton) {
                {
                    TextButton(onClick = hapticClick(onOpenMap)) {
                        Icon(Sym.Map, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Map")
                    }
                }
            } else null,
        ) {
            // Stops with a service to your top places first (Settings → Your places and lines), then the nearest.
            val placesFirst = rememberPlacesFirst(state.stops.dataOrNull.orEmpty(), state.boards, now)
            val stops = placesFirst.ordered.take(count)
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val blocked = state.locationStatus == LocationStatus.NO_PERMISSION || state.locationStatus == LocationStatus.SERVICES_OFF
                    if (blocked) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.tertiaryContainer)
                                .padding(start = 14.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Sym.LocationOff, null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                if (state.locationStatus == LocationStatus.SERVICES_OFF) "Location is off, showing the city" else "Allow location to see stops near you",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onEnableLocation,
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer),
                            ) { Text(if (state.locationStatus == LocationStatus.SERVICES_OFF) "Turn on" else "Allow") }
                        }
                    }
                    when {
                        state.stops is LoadState.Loading && stops.isEmpty() -> NearbyNote("Finding stops near you…")
                        state.stops is LoadState.Error && stops.isEmpty() -> NearbyNote("Couldn't load nearby stops. Pull down to try again.")
                        stops.isEmpty() -> NearbyNote("No stops within ${DistanceFormatter.distance(state.settings.nearbyRadiusMeters.toDouble())}")
                        else -> stops.forEach { stop ->
                            val towards = placesFirst.towards[stop.key]
                            NearbyStopRow(
                                stop, state.boards[stop.key], now, state.settings.timeDisplay,
                                onClick = hapticClick { onOpenStop(stop) },
                                towards = towards?.first,
                                towardsNext = towards?.second,
                            )
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun NearbyNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
    )
}

/** Nearby stops in order, and for the ones that get you to a place, its name and the next service that way. */
internal data class PlacesFirst(
    val ordered: List<Stop>,
    val towards: Map<String, Pair<String, com.ssethhyy.journey.data.model.Departure?>>,
)

/** Orders nearby stops. Pure, so it can be tested. */
internal object NearbyPlacesFirst {
    /**
     * [stops] (nearest first) with those linked to a place moved up, in the place's priority order and then by
     * distance; [best] is each linked stop's best link.
     */
    fun order(stops: List<Stop>, best: Map<String, com.ssethhyy.journey.data.places.PlaceLink>): List<Stop> {
        val linked = stops.filter { it.key in best }.sortedWith(compareBy({ best[it.key]!!.rank }, { it.distanceMeters ?: Double.MAX_VALUE }))
        return linked + stops.filter { it.key !in best }
    }

    /** The next departure on any of [links]' lines and directions. */
    fun next(departures: List<com.ssethhyy.journey.data.model.Departure>, links: List<com.ssethhyy.journey.data.places.PlaceLink>, now: Instant): com.ssethhyy.journey.data.model.Departure? {
        val ways = links.map { it.routeId to it.directionId }.toSet()
        return departures.filter { !it.isCancelled && it.bestTime?.isAfter(now.minusSeconds(60)) == true && (it.route?.id to it.directionId) in ways }
            .minByOrNull { it.bestTime!! }
    }
}

@androidx.compose.runtime.Composable
private fun rememberPlacesFirst(stops: List<Stop>, boards: Map<String, LoadState<com.ssethhyy.journey.data.model.DepartureBoard>>, now: Instant): PlacesFirst {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.ssethhyy.journey.JourneyApp
    val settings by app.container.settingsRepository.settings.collectAsState(initial = com.ssethhyy.journey.data.repository.AppSettings())
    val places by app.container.placesRepository.places.collectAsState(initial = emptyList())
    val ranked = androidx.compose.runtime.remember(places, settings.placeOrder, settings.placeHidden) {
        com.ssethhyy.journey.data.places.PlacePriority.ordered(places, settings.placeOrder, settings.placeHidden)
    }
    val loaded = stops.filter { boards[it.key] is LoadState.Success }
    val links by androidx.compose.runtime.produceState(emptyMap<String, List<com.ssethhyy.journey.data.places.PlaceLink>>(), loaded.map { it.key }, ranked, settings.placeWalkMeters, settings.nearbyPlacesFirst) {
        if (!settings.nearbyPlacesFirst || ranked.isEmpty()) {
            value = emptyMap()
            return@produceState
        }
        value = loaded.associate { stop ->
            val departures = (boards[stop.key] as? LoadState.Success)?.data?.departures.orEmpty()
            stop.key to app.container.placeLines.links(stop, departures, ranked, settings.placeWalkMeters.toDouble())
        }.filterValues { it.isNotEmpty() }
    }
    return androidx.compose.runtime.remember(stops, links, boards, now.epochSecond / 15) {
        val best = links.mapValues { (_, l) -> l.minWith(compareBy({ it.rank }, { it.walkMeters })) }
        val towards = links.mapValues { (key, l) ->
            val top = best[key]!!
            val departures = (boards[key] as? LoadState.Success)?.data?.departures.orEmpty()
            top.place.name to NearbyPlacesFirst.next(departures, l.filter { it.place.id == top.place.id }, now)
        }
        PlacesFirst(NearbyPlacesFirst.order(stops, best), towards)
    }
}
