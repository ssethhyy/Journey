/*
 * Feature Module: Garmin watch
 * File: GarminPayload.kt
 * Description: What Journey sends to the Journey app on a Garmin watch, as the plain maps and lists the Connect IQ SDK
 * carries. Pure Kotlin, so it is unit tested.
 *
 * The keys are short on purpose: messages travel over Bluetooth and the watch keeps them in a small store. The watch
 * side reads them in garmin-app/source/Store.mc; keep the two in step (and bump [VERSION] for a breaking change).
 *
 *   k   kind: snap (everything), trk (the tracked trip only), end (tracking stopped), link, unlink
 *   ts  the phone's clock, epoch seconds
 *   tr  the tracked trip, or null. Times are absolute, so the watch counts down on its own when the phone is away:
 *       id, ty (0 service, 1 journey), md mode, ln line, hd towards, st stop, pf platform, at time counted to,
 *       dl delay minutes or null, lv live, ph phase, pr progress 0..100, to destination, ar arrival,
 *       dm metres to the boarding stop, wk walk minutes, lt leave-at, dw a disruption on the line,
 *       sp steps [[kind, mode, line, from, to, start, end, platform, towards, delay]],
 *       al/aid/am a one-off alert (kind, id, message) the watch buzzes for once
 *   me  the phone's last known location [lat, lon] in 1e-5 degrees, and when (epoch s); absent when not shared
 *   fv  favourite stops [{n, md, id, la, lo (1e-5 degrees, absent if unknown), d: [[line, towards, epoch, delay, platform, flags, run]]}],
 *       flags: 1 live, 2 cancelled, 4 express
 *   ds  disruptions on your lines and stops [{t title, x text, s severity, l lines, m mode}]
 */

package com.ssethhyy.journey.garmin

import com.ssethhyy.journey.data.location.LatLng
import com.ssethhyy.journey.data.model.Departure
import com.ssethhyy.journey.data.model.DepartureBoard
import com.ssethhyy.journey.data.model.Disruption
import com.ssethhyy.journey.data.model.DisruptionSeverity
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.planner.Journey
import com.ssethhyy.journey.data.planner.LegKind
import com.ssethhyy.journey.data.repository.FavouriteStop
import com.ssethhyy.journey.tracking.TrackingStatus
import com.ssethhyy.journey.tracking.TrackingTarget
import java.time.Instant
import kotlin.math.roundToInt

/** A one-off alert for the watch to buzz for (once per [id]). */
data class WatchAlert(val kind: String, val id: String, val message: String)

/** What the tracking service knows beyond the status line, for the watch. */
data class TrackingDetail(
    val departure: Departure? = null,
    val journey: Journey? = null,
    /** Straight-line metres to the stop you board at, while you're on your way to it. */
    val distanceMeters: Double? = null,
    val leaveAt: Instant? = null,
    val walkMinutes: Long? = null,
    /** A current disruption on the tracked line, by title. */
    val disruption: String? = null,
    val alert: WatchAlert? = null,
)

object GarminPayload {
    const val VERSION = 1

    /** Most a message carries, so it stays small enough for the watch's store and a quick Bluetooth send. */
    const val MAX_FAVOURITES = 8
    const val MAX_DEPARTURES = 5
    const val MAX_DISRUPTIONS = 6
    const val MAX_TEXT = 360
    const val MAX_STEPS = 8

    const val PH_TO_BOARD = 0
    const val PH_ON_BOARD = 1
    const val PH_WALK = 2
    const val PH_DEPARTED = 3
    const val PH_CANCELLED = 4
    const val PH_ARRIVED = 5

    fun snapshot(
        now: Instant,
        track: Map<String, Any?>?,
        favourites: List<Map<String, Any?>>,
        disruptions: List<Map<String, Any?>>,
        kind: String = "snap",
        here: LatLng? = null,
    ): Map<String, Any?> = buildMap {
        put("k", kind)
        put("v", VERSION)
        put("ts", now.epochSecond.toInt())
        put("tr", track)
        put("fv", favourites)
        put("ds", disruptions)
        if (here != null) put("me", listOf(e5(here.latitude), e5(here.longitude), now.epochSecond.toInt()))
    }

    /** Degrees as whole 1e-5 degrees (about a metre): exact over the watch link, where floats lose digits. */
    fun e5(degrees: Double): Int = (degrees * 100_000).roundToInt()

    fun trackOnly(now: Instant, track: Map<String, Any?>?): Map<String, Any?> =
        if (track == null) mapOf("k" to "end", "v" to VERSION, "ts" to now.epochSecond.toInt())
        else mapOf("k" to "trk", "v" to VERSION, "ts" to now.epochSecond.toInt(), "tr" to track)

    fun link(now: Instant): Map<String, Any?> = mapOf("k" to "link", "v" to VERSION, "ts" to now.epochSecond.toInt())

    fun unlink(now: Instant): Map<String, Any?> = mapOf("k" to "unlink", "v" to VERSION, "ts" to now.epochSecond.toInt())

    // ---- The tracked trip ----------------------------------------------------------------------------------

    fun track(target: TrackingTarget, status: TrackingStatus, detail: TrackingDetail, now: Instant): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>(
            "id" to target.id,
            "pr" to (status.progress * 100).toInt().coerceIn(0, 100),
            "lv" to status.isLive,
        )
        when (target) {
            is TrackingTarget.Service -> {
                val d = detail.departure
                val time = d?.bestTime
                out["ty"] = 0
                out["md"] = target.mode.routeType
                out["ln"] = target.routeLabel
                out["hd"] = target.headsign
                out["st"] = target.stopName
                out["pf"] = d?.platform
                out["at"] = (time ?: now).epochSecond.toInt()
                out["dl"] = d?.delayMinutes?.toInt()
                out["ph"] = when {
                    d?.isCancelled == true -> PH_CANCELLED
                    status.finished || time == null -> PH_DEPARTED
                    else -> PH_TO_BOARD
                }
            }
            is TrackingTarget.Trip -> {
                val j = detail.journey
                out["ty"] = 1
                out["to"] = target.toName
                if (j != null) {
                    val board = j.legs.firstOrNull { it.kind == LegKind.TRANSIT && it.start.isAfter(now) } ?: j.firstTransit
                    out["md"] = (board?.mode)?.routeType ?: -1
                    out["ln"] = board?.label.orEmpty()
                    out["hd"] = board?.headsign.orEmpty()
                    out["st"] = board?.fromName.orEmpty()
                    out["pf"] = board?.platform
                    out["at"] = (board?.start ?: j.end).epochSecond.toInt()
                    out["dl"] = board?.departureDelayMinutes?.toInt()
                    out["ar"] = j.end.epochSecond.toInt()
                    out["ph"] = if (!now.isBefore(j.end)) PH_ARRIVED else if (board?.cancelled == true) PH_CANCELLED else PH_TO_BOARD
                    out["sp"] = steps(j)
                } else {
                    out["md"] = -1
                    out["ph"] = PH_DEPARTED
                    out["at"] = now.epochSecond.toInt()
                    out["st"] = target.toName
                }
            }
        }
        detail.distanceMeters?.let { out["dm"] = it.toInt() }
        detail.walkMinutes?.let { out["wk"] = it.toInt() }
        detail.leaveAt?.let { out["lt"] = it.epochSecond.toInt() }
        detail.disruption?.let { out["dw"] = it.take(80) }
        detail.alert?.let {
            out["al"] = it.kind
            out["aid"] = it.id
            out["am"] = it.message.take(60)
        }
        // The SDK can't send nulls inside maps on every device: leave missing values out.
        return out.filterValues { it != null }
    }

    fun steps(journey: Journey): List<List<Any?>> = journey.legs
        // Very short walks (a change across the platform) only clutter the watch.
        .filter { it.kind == LegKind.TRANSIT || it.durationMinutes >= 2 || it == journey.legs.last() }
        .take(MAX_STEPS)
        .map { leg ->
            val ride = leg.kind == LegKind.TRANSIT
            listOf(
                if (ride) 1 else 0,
                if (ride) leg.mode?.routeType ?: -1 else -1,
                if (ride) leg.label else "",
                leg.fromName,
                leg.toName,
                leg.start.epochSecond.toInt(),
                leg.end.epochSecond.toInt(),
                leg.platform.orEmpty(),
                leg.headsign.orEmpty(),
                if (ride) leg.departureDelayMinutes?.toInt() ?: NO_DELAY else NO_DELAY,
            )
        }

    /** The watch reads any non-number as "no live delay"; a string keeps the list free of nulls. */
    private const val NO_DELAY = ""

    // ---- Favourites ----------------------------------------------------------------------------------------

    fun favourites(favourites: List<FavouriteStop>, boards: Map<String, DepartureBoard>, now: Instant): List<Map<String, Any?>> =
        favourites.take(MAX_FAVOURITES).map { fav ->
            val departures = boards[fav.key]?.let { fav.filter(it.departures) }.orEmpty()
                .filter { (it.bestTime ?: Instant.EPOCH).isAfter(now.minusSeconds(60)) }
                .sortedBy { it.bestTime }
                .take(MAX_DEPARTURES)
            buildMap {
                put("n", fav.displayName)
                put("md", fav.mode.routeType)
                put("id", fav.key)
                if (fav.latitude != 0.0 || fav.longitude != 0.0) {
                    put("la", e5(fav.latitude))
                    put("lo", e5(fav.longitude))
                }
                put("d", departures.map { departure(it) })
            }
        }

    fun departure(d: Departure): List<Any?> {
        var flags = 0
        if (d.isLive) flags = flags or 1
        if (d.isCancelled) flags = flags or 2
        if (d.isExpress) flags = flags or 4
        return listOf(
            d.route?.badgeLabel.orEmpty(),
            d.headsign,
            (d.bestTime ?: Instant.EPOCH).epochSecond.toInt(),
            d.delayMinutes?.toInt() ?: NO_DELAY,
            d.platform.orEmpty(),
            flags,
            d.runRef.orEmpty(),
        )
    }

    // ---- Disruptions ---------------------------------------------------------------------------------------

    fun disruptions(list: List<Disruption>): List<Map<String, Any?>> = list.take(MAX_DISRUPTIONS).map { d ->
        mapOf(
            "t" to d.title.take(120),
            "x" to plain(d.description).take(MAX_TEXT),
            "s" to severity(d.severity),
            "l" to d.routes.map { it.badgeLabel }.distinct().take(4).joinToString(", "),
            "m" to (d.mode ?: d.routes.firstOrNull()?.mode)?.routeType.let { it ?: -1 },
        )
    }

    fun severity(s: DisruptionSeverity): Int = when (s) {
        DisruptionSeverity.SEVERE -> 0
        DisruptionSeverity.MAJOR -> 1
        DisruptionSeverity.MINOR -> 2
        DisruptionSeverity.PLANNED -> 3
        DisruptionSeverity.INFO -> 4
    }

    /** PTV descriptions can carry HTML and odd whitespace; the watch draws plain text. */
    fun plain(text: String): String = text
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"")
        // The watch's fonts lack arrows, dashes and curly quotes: they would show as boxes.
        .replace('→', '>').replace('←', '<').replace('–', '-').replace('—', '-')
        .replace('‘', '\'').replace('’', '\'').replace('“', '"').replace('”', '"')
        .replace(Regex("\\s+"), " ")
        .trim()

    // ---- Requests from the watch ---------------------------------------------------------------------------

    /** What the watch asked for. */
    sealed interface Request {
        /** Send everything (the app opened, or Refresh). */
        data object Hello : Request
        data object Link : Request
        data object Unlink : Request
        data object Untrack : Request
        data class Track(val runRef: String, val stopKey: String, val mode: TransportMode) : Request
    }

    fun parseRequest(message: Any?): Request? {
        val map = (message as? Map<*, *>) ?: (message as? List<*>)?.firstOrNull() as? Map<*, *> ?: return null
        return when (map["k"]) {
            "hello" -> Request.Hello
            "link" -> Request.Link
            "unlink" -> Request.Unlink
            "untrack" -> Request.Untrack
            "track" -> {
                val run = map["run"] as? String ?: return null
                val stop = map["stop"] as? String ?: return null
                val mode = (map["md"] as? Number)?.toInt()?.let { TransportMode.fromRouteType(it) } ?: return null
                Request.Track(run, stop, mode)
            }
            else -> null
        }
    }
}
