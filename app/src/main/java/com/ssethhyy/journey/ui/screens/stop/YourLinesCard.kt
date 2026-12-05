/*
 * Feature Module: Stop
 * File: YourLinesCard.kt
 * Description: At the top of a stop's departures (its map panel and its page): the lines from here that get you to
 * your places (Home and Work first, or the order you chose), then your primary lines in your order, each with its
 * next times. Tap a row to follow its next service. Nothing shows when none of them leave from here.
 */

package com.ssethhyy.journey.ui.screens.stop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.model.Departure
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.data.places.PlaceLink
import com.ssethhyy.journey.data.places.PlacePriority
import com.ssethhyy.journey.data.places.PrimaryLine
import com.ssethhyy.journey.data.repository.AppSettings
import com.ssethhyy.journey.data.repository.SavedPlace
import com.ssethhyy.journey.data.repository.TimeDisplay
import com.ssethhyy.journey.ui.components.RouteBadge
import com.ssethhyy.journey.ui.components.vector
import com.ssethhyy.journey.ui.theme.color
import com.ssethhyy.journey.utils.DistanceFormatter
import com.ssethhyy.journey.utils.TimeFormatter
import java.time.Instant

/** One row: where it gets you (a place, or a primary line), and its next services. */
data class YourLineRow(
    val key: String,
    val place: SavedPlace?,
    val title: String,
    val detail: String,
    val departures: List<Departure>,
)

/** The rows for a stop. Pure, so it can be tested. */
object YourLines {
    /** Departures still to come, soonest first. */
    private fun upcoming(departures: List<Departure>, now: Instant) =
        departures.filter { !it.isCancelled && it.bestTime?.isAfter(now.minusSeconds(60)) == true }.sortedBy { it.bestTime }

    /**
     * A row per place that a line from here reaches (in priority order: [links] are best first), then a row per
     * primary line leaving from here, in your order; each with up to three next departures.
     */
    fun rows(stop: Stop, departures: List<Departure>, links: List<PlaceLink>, primary: List<PrimaryLine>, now: Instant): List<YourLineRow> {
        val soon = upcoming(departures, now)
        val placeRows = links.groupBy { it.place.id }.values.sortedBy { it.first().rank }.mapNotNull { forPlace ->
            val place = forPlace.first().place
            val ways = forPlace.map { it.routeId to it.directionId }.toSet()
            val deps = soon.filter { (it.route?.id to it.directionId) in ways }.take(3)
            if (deps.isEmpty()) return@mapNotNull null
            val best = forPlace.minBy { it.walkMeters }
            val lines = deps.mapNotNull { it.route?.badgeLabel }.distinct().joinToString(", ")
            YourLineRow(
                key = "place:${place.id}",
                place = place,
                title = "To ${place.name}",
                detail = "$lines · get off at ${best.alight.name}" + if (best.walkMeters >= 50) ", ${DistanceFormatter.distance(best.walkMeters)} walk" else "",
                departures = deps,
            )
        }
        val lineRows = primary.mapNotNull { line ->
            val deps = soon.filter { line.matches(it, stop.mode) }.take(3)
            if (deps.isEmpty()) return@mapNotNull null
            val towards = line.directionName ?: deps.first().headsign
            YourLineRow("line:${line.key}", null, line.label, "Towards $towards", deps)
        }
        return placeRows + lineRows
    }
}

/**
 * Always takes at least a pixel of height, so the list it's in keeps it as its first item while its lines load: it
 * then pushes the departures down into view rather than appearing above them, out of sight.
 */
@Composable
internal fun YourLinesCard(stop: Stop, departures: List<Departure>, now: Instant, display: TimeDisplay, onOpen: (Departure) -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp)) { YourLinesContent(stop, departures, now, display, onOpen) }
}

@Composable
private fun YourLinesContent(stop: Stop, departures: List<Departure>, now: Instant, display: TimeDisplay, onOpen: (Departure) -> Unit) {
    val container = LocalContext.current.appContainer
    val settings by container.settingsRepository.settings.collectAsState(initial = AppSettings())
    val places by container.placesRepository.places.collectAsState(initial = emptyList())
    if (!settings.stopPlaceLines) return
    val ranked = remember(places, settings.placeOrder, settings.placeHidden) {
        PlacePriority.ordered(places, settings.placeOrder, settings.placeHidden)
    }
    val primary = remember(settings.primaryLines) { PrimaryLine.decodeAll(settings.primaryLines) }
    val lineKeys = departures.mapNotNull { d -> d.route?.id?.let { it to d.directionId } }.toSet()
    val links by produceState(emptyList<PlaceLink>(), stop.key, lineKeys, ranked, settings.placeWalkMeters) {
        value = container.placeLines.links(stop, departures, ranked, settings.placeWalkMeters.toDouble())
    }
    val rows = remember(links, primary, departures, now.epochSecond / 15) { YourLines.rows(stop, departures, links, primary, now) }
    if (rows.isEmpty()) return
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "For you",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 2.dp),
            )
            rows.forEach { row -> YourLineRowView(row, stop, now, display) { row.departures.firstOrNull()?.let(onOpen) } }
        }
    }
}

@Composable
private fun YourLineRowView(row: YourLineRow, stop: Stop, now: Instant, display: TimeDisplay, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceBright)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val place = row.place
        if (place != null) {
            Box(
                Modifier.size(36.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(place.vector, null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp)) }
        } else {
            row.departures.firstOrNull()?.route?.let { RouteBadge(it, compact = true) }
                ?: Box(Modifier.size(36.dp).background(stop.mode.color, RoundedCornerShape(12.dp)))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(row.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            row.departures.forEachIndexed { i, d ->
                val time = d.bestTime ?: return@forEachIndexed
                Text(
                    if (display == TimeDisplay.RELATIVE) TimeFormatter.countdown(time, now) else TimeFormatter.clock(time),
                    style = if (i == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                    fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal,
                    color = when {
                        i == 0 && d.isLive -> MaterialTheme.colorScheme.primary
                        i == 0 -> MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}
