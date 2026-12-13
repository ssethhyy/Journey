/*
 * Feature Module: Timeline
 * File: Timeline.kt
 * Description: Your trips, kept as a timeline: a recap of each day (where you went, on what, for how long) and
 * insights over the month ("You took the train from Westgarth to Flinders Street 23 times this month").
 *
 * Trips are recorded for you, with nothing to log: when a service you're tracking leaves your stop, or each ride of a
 * journey you're tracking finishes. When Journey can use your location it checks you actually got on (you were at
 * the stop as it left, then moving along the line), and marks the trip confirmed; Settings can keep only confirmed
 * trips. Trips logged on a myki are shown alongside (Settings can leave them out). Everything stays on the phone, in
 * its own store, which backups include.
 */

package com.ssethhyy.journey.data.timeline

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ssethhyy.journey.data.fare.FareEngine
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.myki.MykiActivityKind
import com.ssethhyy.journey.data.myki.MykiCard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

enum class TimelineSource { TRACKED, JOURNEY, MYKI }

/** One ride: on what, from where to where, when. */
@Serializable
data class TimelineTrip(
    val id: String,
    val startMillis: Long,
    /** When it got in, when known. */
    val endMillis: Long? = null,
    val mode: TransportMode,
    /** The line, like "Hurstbridge line" or "Route 86". */
    val line: String,
    val routeId: Int? = null,
    val from: String,
    val fromLat: Double? = null,
    val fromLon: Double? = null,
    /** Where you got off, or where the service was heading when that isn't known. */
    val to: String,
    val toLat: Double? = null,
    val toLon: Double? = null,
    /** False when the ride ended somewhere unknown: [to] is then the service's destination. */
    val toKnown: Boolean = true,
    /** Your location showed you on it. */
    val confirmed: Boolean = false,
    val source: TimelineSource = TimelineSource.TRACKED,
) {
    val start: Instant get() = Instant.ofEpochMilli(startMillis)
    val minutes: Long? get() = endMillis?.let { ((it - startMillis) / 60_000).coerceAtLeast(1) }

    /** "Westgarth to Flinders Street", or "Westgarth towards Flinders Street". */
    val route: String get() = if (toKnown) "$from to $to" else "$from towards $to"
}

object TimelineCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(TimelineTrip.serializer())

    fun encode(list: List<TimelineTrip>): String = json.encodeToString(serializer, list)
    fun decode(raw: String?): List<TimelineTrip> = raw?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    /** Adds [trip] (replacing one with the same id), newest first, at most [max]. */
    fun add(list: List<TimelineTrip>, trip: TimelineTrip, max: Int = MAX_TRIPS): List<TimelineTrip> =
        (list.filterNot { it.id == trip.id } + trip).sortedByDescending { it.startMillis }.take(max)

    const val MAX_TRIPS = 3_000
}

private val Context.timelineStore: DataStore<Preferences> by preferencesDataStore(name = "journey_timeline")

class TimelineRepository(context: Context) {
    private val store = context.applicationContext.timelineStore
    private val key = stringPreferencesKey("trips")

    /** For backups. */
    internal val backupStore get() = store

    val trips: Flow<List<TimelineTrip>> = store.data.map { TimelineCodec.decode(it[key]) }

    suspend fun add(trip: TimelineTrip) = store.edit { p -> p[key] = TimelineCodec.encode(TimelineCodec.add(TimelineCodec.decode(p[key]), trip)) }

    suspend fun remove(id: String) = store.edit { p -> p[key] = TimelineCodec.encode(TimelineCodec.decode(p[key]).filterNot { it.id == id }) }

    suspend fun clear() = store.edit { it.remove(key) }
}

/** Trips logged on mykis, as timeline trips. */
object MykiTimeline {
    fun trips(cards: List<MykiCard>): List<TimelineTrip> = cards.flatMap { card ->
        card.activity.filter { it.kind == MykiActivityKind.TRIP && it.trip != null }.map { a ->
            val t = a.trip!!
            val title = a.title.orEmpty()
            val (from, to) = title.split(" to ", limit = 2).let { (it.getOrNull(0) ?: "").trim() to (it.getOrNull(1) ?: "").trim() }
            val mode = t.modes.firstOrNull() ?: TransportMode.TRAIN
            TimelineTrip(
                id = "myki:${a.id}",
                startMillis = t.startMillis,
                endMillis = t.endMillis.takeIf { it > t.startMillis },
                mode = mode,
                line = t.modes.distinct().joinToString(" + ") { it.label },
                from = from.ifBlank { "Touched on" },
                to = to.ifBlank { "Touched off" },
                confirmed = true,
                source = TimelineSource.MYKI,
            )
        }
    }
}

/** A day's recap. */
data class DayRecap(
    val date: LocalDate,
    val trips: List<TimelineTrip>,
) {
    val count: Int get() = trips.size
    val minutes: Long get() = trips.sumOf { it.minutes ?: 0 }
    val modes: List<TransportMode> get() = trips.map { it.mode }.distinct()
    val lines: List<String> get() = trips.map { it.line }.distinct()
    val first: TimelineTrip? get() = trips.minByOrNull { it.startMillis }
    val last: TimelineTrip? get() = trips.maxByOrNull { it.startMillis }
}

/** One thing worth knowing about your trips. */
data class Insight(val key: String, val title: String, val detail: String, val mode: TransportMode? = null)

object TimelineInsights {
    val zone: ZoneId = FareEngine.MELBOURNE

    fun dateOf(trip: TimelineTrip): LocalDate = trip.start.atZone(zone).toLocalDate()

    /** The trips on [date], in order. */
    fun day(trips: List<TimelineTrip>, date: LocalDate): DayRecap =
        DayRecap(date, trips.filter { dateOf(it) == date }.sortedBy { it.startMillis })

    /** The last [days] days, newest first, with how many trips each had. */
    fun recentDays(trips: List<TimelineTrip>, today: LocalDate, days: Int = 30): List<Pair<LocalDate, Int>> {
        val counts = trips.groupingBy { dateOf(it) }.eachCount()
        return (0 until days).map { back -> today.minusDays(back.toLong()).let { it to (counts[it] ?: 0) } }
    }

    private fun normal(name: String) = name.trim().removeSuffix(" Station").removeSuffix(" Railway Station").lowercase()

    /**
     * Insights for the month of [today]: the trip you take most ("You took the train from Westgarth to Flinders
     * Street 23 times this month"), how many trips and how long on board against last month, your line, your busiest
     * day of the week, and your run of days in a row.
     */
    fun month(trips: List<TimelineTrip>, today: LocalDate): List<Insight> {
        val month = YearMonth.from(today)
        val thisMonth = trips.filter { YearMonth.from(dateOf(it)) == month }
        val lastMonth = trips.filter { YearMonth.from(dateOf(it)) == month.minusMonths(1) }
        if (thisMonth.isEmpty()) return emptyList()
        val out = ArrayList<Insight>()

        // The trip you take most.
        thisMonth.groupBy { Triple(it.mode, normal(it.from), normal(it.to)) }
            .filterValues { it.size >= 2 }
            .maxByOrNull { it.value.size }
            ?.let { (k, group) ->
                val sample = group.first()
                val what = when (k.first) {
                    TransportMode.TRAIN, TransportMode.VLINE -> "the train"
                    TransportMode.TRAM -> "the tram"
                    else -> "the bus"
                }
                val way = if (sample.toKnown) "from ${sample.from} to ${sample.to}" else "from ${sample.from} towards ${sample.to}"
                out += Insight("top_trip", "${group.size} times", "You took $what $way ${group.size} times this month", k.first)
            }

        // How many, and against last month.
        val change = if (lastMonth.isNotEmpty()) {
            val pct = Math.round((thisMonth.size - lastMonth.size) * 100.0 / lastMonth.size)
            when {
                pct > 0 -> ", $pct% more than last month"
                pct < 0 -> ", ${-pct}% fewer than last month"
                else -> ", the same as last month"
            }
        } else ""
        out += Insight("count", "${thisMonth.size} trip${if (thisMonth.size == 1) "" else "s"}", "${thisMonth.size} trip${if (thisMonth.size == 1) "" else "s"} this month$change")

        val minutes = thisMonth.sumOf { it.minutes ?: 0 }
        if (minutes > 0) {
            val text = if (minutes >= 90) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
            out += Insight("time", text, "On board for $text this month")
        }

        // Your line.
        thisMonth.groupingBy { it.line }.eachCount().filterValues { it >= 2 }.maxByOrNull { it.value }?.let { (line, n) ->
            out += Insight("line", line, "Your most used line: $n trip${if (n == 1) "" else "s"} on the $line", thisMonth.first { it.line == line }.mode)
        }

        // Busiest day of the week.
        thisMonth.groupingBy { dateOf(it).dayOfWeek }.eachCount().maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.let { (day, n) ->
            out += Insight("day", dayName(day), "You travel most on ${dayName(day)}s ($n trips)")
        }

        // Days in a row, up to today.
        val dates = trips.map { dateOf(it) }.toSet()
        var streak = 0
        var d = if (today in dates) today else today.minusDays(1)
        while (d in dates) {
            streak++
            d = d.minusDays(1)
        }
        if (streak >= 2) out += Insight("streak", "$streak days", "$streak days in a row with a trip")
        return out
    }

    private fun dayName(d: DayOfWeek) = d.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())

    /** Minutes between two instants, for durations shown in the recap. */
    fun minutesBetween(a: Instant, b: Instant): Long = Duration.between(a, b).toMinutes()
}
