/*
 * Feature Module: Profile
 * File: TimelineSection.kt
 * Description: Your timeline on Profile, like a travel diary: pick a day from the strip of the last 30 days to see its
 * recap (how many trips, how long on board, on what) and each ride in order down a coloured line, then insights over
 * the month. Long-press a ride to take it off the timeline.
 */

package com.ssethhyy.journey.ui.screens.profile

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ssethhyy.journey.data.timeline.DayRecap
import com.ssethhyy.journey.data.timeline.Insight
import com.ssethhyy.journey.data.timeline.TimelineInsights
import com.ssethhyy.journey.data.timeline.TimelineSource
import com.ssethhyy.journey.data.timeline.TimelineTrip
import com.ssethhyy.journey.ui.components.Sym
import com.ssethhyy.journey.ui.components.pictogramRes
import com.ssethhyy.journey.ui.theme.color
import com.ssethhyy.journey.utils.TimeFormatter
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** The words on the timeline. Pure, so it can be tested. */
object TimelineText {
    fun dayTitle(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> "${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${date.dayOfMonth} ${date.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}"
    }

    fun recap(day: DayRecap): String {
        if (day.count == 0) return "No trips"
        val parts = mutableListOf("${day.count} trip${if (day.count == 1) "" else "s"}")
        if (day.minutes > 0) parts += if (day.minutes >= 90) "${day.minutes / 60} h ${day.minutes % 60} min on board" else "${day.minutes} min on board"
        parts += day.modes.joinToString(", ") { it.label }
        return parts.joinToString(" · ")
    }

    fun times(trip: TimelineTrip): String {
        val start = TimeFormatter.clock(trip.start)
        val end = trip.endMillis?.let { TimeFormatter.clock(java.time.Instant.ofEpochMilli(it)) }
        return if (end != null) "$start – $end" else start
    }

    fun badge(trip: TimelineTrip): String = when {
        trip.source == TimelineSource.MYKI -> "Logged on myki"
        trip.confirmed -> "You were on it"
        else -> "Tracked"
    }
}

@Composable
internal fun TimelineSection(trips: List<TimelineTrip>, today: LocalDate, onRemove: (TimelineTrip) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    val days = remember(trips, today) { TimelineInsights.recentDays(trips, today).reversed() }
    val day = remember(trips, selected) { TimelineInsights.day(trips, LocalDate.ofEpochDay(selected)) }
    var removing by remember { mutableStateOf<TimelineTrip?>(null) }
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val strip = rememberLazyListState()
            LaunchedEffect(days.size) { if (days.isNotEmpty()) strip.scrollToItem(days.lastIndex) }
            LazyRow(state = strip, horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
                items(days, key = { it.first.toEpochDay() }) { (date, count) ->
                    DayChip(date, count, isSelected = date.toEpochDay() == selected) { selected = date.toEpochDay() }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(TimelineText.dayTitle(day.date, today), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(TimelineText.recap(day), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (day.trips.isEmpty()) {
                Text(
                    if (trips.isEmpty()) "Track a service or a journey and your trips will appear here, day by day." else "Nothing recorded on this day.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            } else {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    day.trips.forEachIndexed { i, trip ->
                        TripRow(trip, isFirst = i == 0, isLast = i == day.trips.lastIndex, onLongPress = { removing = trip })
                    }
                }
            }
        }
    }
    removing?.let { trip ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove this trip?") },
            text = { Text("${trip.route}, ${TimelineText.times(trip)}. It comes off your timeline and insights." + if (trip.source == TimelineSource.MYKI) " (Logged myki trips are removed from the myki's page.)" else "") },
            confirmButton = {
                TextButton(onClick = {
                    if (trip.source != TimelineSource.MYKI) onRemove(trip)
                    removing = null
                }, enabled = trip.source != TimelineSource.MYKI) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DayChip(date: LocalDate, count: Int, isSelected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .width(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (isSelected) scheme.primary else scheme.surfaceBright)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val on = if (isSelected) scheme.onPrimary else scheme.onSurface
        Text(date.dayOfWeek.getDisplayName(TextStyle.NARROW, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), style = MaterialTheme.typography.labelSmall, color = on.copy(alpha = 0.8f))
        Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = on)
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier.size(6.dp).background(
                when {
                    count == 0 -> androidx.compose.ui.graphics.Color.Transparent
                    isSelected -> scheme.onPrimary
                    else -> scheme.primary
                },
                CircleShape,
            ),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TripRow(trip: TimelineTrip, isFirst: Boolean, isLast: Boolean, onLongPress: () -> Unit) {
    val colour = trip.mode.color
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = {}, onLongClick = onLongPress)
            .padding(horizontal = 4.dp),
    ) {
        Text(
            TimeFormatter.clock(trip.start),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(64.dp).padding(top = 12.dp),
        )
        // The line down the day, in the mode's colour, with a stop for each ride.
        Box(Modifier.width(24.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            Box(
                Modifier
                    .padding(top = if (isFirst) 16.dp else 0.dp, bottom = if (isLast) 0.dp else 0.dp)
                    .width(4.dp)
                    .fillMaxHeight(if (isLast) 0.5f else 1f)
                    .background(colour.copy(alpha = 0.5f)),
            )
            Box(Modifier.padding(top = 12.dp).size(14.dp).background(MaterialTheme.colorScheme.surface, CircleShape).padding(3.dp).background(colour, CircleShape))
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(trip.mode.pictogramRes), null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(trip.line, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(trip.route, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(TimelineText.times(trip), trip.minutes?.let { "$it min" }, TimelineText.badge(trip)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun InsightsSection(insights: List<Insight>) {
    if (insights.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val (top, rest) = insights.partition { it.key == "top_trip" }
        top.firstOrNull()?.let { InsightCard(it, big = true) }
        rest.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { InsightCard(it, big = false, modifier = Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun InsightCard(insight: Insight, big: Boolean, modifier: Modifier = Modifier.fillMaxWidth()) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (big) scheme.primaryContainer else scheme.surfaceContainerHigh,
        contentColor = if (big) scheme.onPrimaryContainer else scheme.onSurface,
        modifier = modifier,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            insight.mode?.let {
                Image(painterResource(it.pictogramRes), null, Modifier.size(if (big) 40.dp else 28.dp))
                Spacer(Modifier.width(12.dp))
            } ?: run {
                Icon(Sym.Lightbulb, null, Modifier.size(if (big) 32.dp else 22.dp))
                Spacer(Modifier.width(12.dp))
            }
            Column {
                Text(insight.title, style = if (big) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(insight.detail, style = MaterialTheme.typography.bodyMedium, color = if (big) scheme.onPrimaryContainer else scheme.onSurfaceVariant)
            }
        }
    }
}
