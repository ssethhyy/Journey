package com.ssethhyy.journey.garmin

import com.ssethhyy.journey.data.location.LatLng
import com.ssethhyy.journey.data.model.Departure
import com.ssethhyy.journey.data.model.DepartureBoard
import com.ssethhyy.journey.data.model.Disruption
import com.ssethhyy.journey.data.model.Route
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.planner.Journey
import com.ssethhyy.journey.data.planner.JourneyLeg
import com.ssethhyy.journey.data.planner.LegKind
import com.ssethhyy.journey.data.repository.FavouriteLine
import com.ssethhyy.journey.data.repository.FavouriteStop
import com.ssethhyy.journey.tracking.TrackingStatus
import com.ssethhyy.journey.tracking.TrackingTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class GarminPayloadTest {
    private val now = Instant.parse("2026-12-13T08:00:00Z")
    private val tram96 = Route(96, TransportMode.TRAM, "St Kilda Beach - East Brunswick", "96")
    private val tram5 = Route(5, TransportMode.TRAM, "Malvern - Melbourne University", "5")

    private fun dep(route: Route, minutes: Long, delay: Long? = null, cancelled: Boolean = false, run: String = "r$minutes") = Departure(
        stopId = 2160, route = route, runRef = run, directionId = 1, directionName = "St Kilda", destination = "St Kilda Beach",
        scheduled = now.plusSeconds(minutes * 60),
        estimated = delay?.let { now.plusSeconds((minutes + it) * 60) },
        platform = null, atPlatform = false, flags = null, disruptionIds = emptyList(), isExpress = false,
        isCancelled = cancelled, vehicle = null,
    )

    private val status = TrackingStatus("96 in 4 min", "", "4 min", 0.35f, true, false, TransportMode.TRAM, now)

    @Test
    fun aTrackedServiceCarriesAbsoluteTimesAndItsDelay() {
        val target = TrackingTarget.Service("r4", TransportMode.TRAM, 2160, "Swanston St/Collins St", "96", "St Kilda Beach")
        val detail = TrackingDetail(departure = dep(tram96, 3, delay = 1), distanceMeters = 420.6, walkMinutes = 6, leaveAt = now.plusSeconds(30))
        val tr = GarminPayload.track(target, status, detail, now)
        assertEquals("run:r4@2160", tr["id"])
        assertEquals(0, tr["ty"])
        assertEquals(1, tr["md"])
        assertEquals("96", tr["ln"])
        // Departs at 3 + 1 minutes late: the watch counts down to the live time on its own.
        assertEquals(now.plusSeconds(240).epochSecond.toInt(), tr["at"])
        assertEquals(1, tr["dl"])
        assertEquals(GarminPayload.PH_TO_BOARD, tr["ph"])
        assertEquals(35, tr["pr"])
        assertEquals(420, tr["dm"])
        assertEquals(6, tr["wk"])
        // Nothing null is sent.
        assertFalse(tr.containsValue(null))
        assertFalse(tr.containsKey("pf"))
    }

    @Test
    fun aCancelledServiceAndAnAlertReachTheWatch() {
        val target = TrackingTarget.Service("r4", TransportMode.TRAM, 2160, "Stop", "96", "St Kilda Beach")
        val detail = TrackingDetail(departure = dep(tram96, 3, delay = 0, cancelled = true), alert = WatchAlert("cancel", "cancel@x", "96 is cancelled"))
        val tr = GarminPayload.track(target, status, detail, now)
        assertEquals(GarminPayload.PH_CANCELLED, tr["ph"])
        assertEquals("cancel", tr["al"])
        assertEquals("cancel@x", tr["aid"])
    }

    private fun leg(kind: LegKind, from: String, to: String, startMin: Long, endMin: Long, label: String? = null) = JourneyLeg(
        kind = kind, mode = if (kind == LegKind.TRANSIT) TransportMode.TRAIN else null, rawMode = "RAIL",
        fromName = from, toName = to, start = now.plusSeconds(startMin * 60), end = now.plusSeconds(endMin * 60),
        scheduledStart = now.plusSeconds(startMin * 60), scheduledEnd = null, realTime = kind == LegKind.TRANSIT, headsign = "Flinders Street",
        routeShortName = label, routeLongName = null, routeColor = null, routeTextColor = null, distanceMeters = null,
        platform = if (kind == LegKind.TRANSIT) "1" else null, arrivalPlatform = null, cancelled = false,
        intermediateStops = emptyList(), path = emptyList(),
    )

    @Test
    fun aJourneyIsSentAsStepsTheWatchCanFollowOffline() {
        val journey = Journey(
            "j", now, now.plusSeconds(40 * 60), 0,
            listOf(
                leg(LegKind.WALK, "Home", "Westgarth", 0, 6),
                leg(LegKind.TRANSIT, "Westgarth", "Parliament", 7, 25, "Hurstbridge"),
                leg(LegKind.WALK, "Parliament", "Parliament", 25, 26),
                leg(LegKind.WALK, "Parliament", "Museum", 26, 40),
            ),
        )
        val target = TrackingTarget.Trip("j", "Home", "Museum")
        val tr = GarminPayload.track(target, status, TrackingDetail(journey = journey), now)
        assertEquals(1, tr["ty"])
        assertEquals("Westgarth", tr["st"])
        assertEquals("Hurstbridge", tr["ln"])
        assertEquals(now.plusSeconds(7 * 60).epochSecond.toInt(), tr["at"])
        @Suppress("UNCHECKED_CAST")
        val steps = tr["sp"] as List<List<Any?>>
        // The one-minute walk across the platform is left out; the last walk stays.
        assertEquals(3, steps.size)
        assertEquals(listOf(0, 1, 0), steps.map { it[0] })
        assertEquals("Parliament", steps[1][4])
        assertTrue(steps.all { s -> s.none { it == null } })
    }

    @Test
    fun favouritesKeepOnlyTheirLinesAndUpcomingDepartures() {
        val fav = FavouriteStop(2160, 1, "Swanston St/Collins St", lines = listOf(FavouriteLine(96, "96")))
        val board = DepartureBoard(
            departures = listOf(dep(tram96, -5), dep(tram5, 2), dep(tram96, 9, delay = 2), dep(tram96, 3)),
            disruptions = emptyMap(), routes = emptyList(), fetchedAt = now,
        )
        val out = GarminPayload.favourites(listOf(fav), mapOf(fav.key to board), now)
        val d = out.single()["d"] as List<*>
        assertEquals(2, d.size)
        val first = d[0] as List<*>
        assertEquals("96", first[0])
        assertEquals(now.plusSeconds(180).epochSecond.toInt(), first[2])
        // Not live: no delay (a string, never null) and no live flag.
        assertEquals("", first[3])
        assertEquals(0, first[5])
        val second = d[1] as List<*>
        assertEquals(2, second[3])
        assertEquals(1, second[5])
    }

    @Test
    fun theGlanceGetsStopAndPhoneLocationsInWholeHundredThousandths() {
        val placed = FavouriteStop(1071, 0, "Flinders Street", latitude = -37.818306, longitude = 144.966711)
        val unplaced = FavouriteStop(20855, 2, "Northcote Plaza")
        val out = GarminPayload.favourites(listOf(placed, unplaced), emptyMap(), now)
        assertEquals(-3781831, out[0]["la"])
        assertEquals(14496671, out[0]["lo"])
        // No location known: the watch leaves it out of "closest".
        assertFalse(out[1].containsKey("la"))

        val snap = GarminPayload.snapshot(now, null, out, emptyList(), here = LatLng(-37.8152, 144.9662))
        assertEquals(listOf(-3781520, 14496620, now.epochSecond.toInt()), snap["me"])
        // Not shared: nothing about where the phone is.
        assertFalse(GarminPayload.snapshot(now, null, out, emptyList()).containsKey("me"))
    }

    @Test
    fun disruptionsAreTrimmedToPlainText() {
        val d = Disruption(
            1, "Buses replace trains", "<p>Buses replace trains&nbsp;between <b>A</b> and B.</p>\n\n" + "x".repeat(800), null, "Current",
            "Major Delays", now, null, null, listOf(Route(6, TransportMode.TRAIN, "Frankston", "")), emptyList(), TransportMode.TRAIN,
        )
        val out = GarminPayload.disruptions(listOf(d)).single()
        assertTrue((out["x"] as String).startsWith("Buses replace trains between A and B."))
        assertEquals(GarminPayload.MAX_TEXT, (out["x"] as String).length)
        assertEquals("Frankston", out["l"])
        assertEquals(0, out["m"])
    }

    @Test
    fun watchRequestsAreParsed() {
        assertEquals(GarminPayload.Request.Hello, GarminPayload.parseRequest(mapOf("k" to "hello", "v" to 1)))
        assertEquals(GarminPayload.Request.Link, GarminPayload.parseRequest(listOf(mapOf("k" to "link"))))
        assertEquals(
            GarminPayload.Request.Track("112001", "1:2160", TransportMode.TRAM),
            GarminPayload.parseRequest(mapOf("k" to "track", "run" to "112001", "stop" to "1:2160", "md" to 1)),
        )
        assertNull(GarminPayload.parseRequest(mapOf("k" to "track", "run" to "1")))
        assertNull(GarminPayload.parseRequest("hello"))
    }

    @Test
    fun endingTrackingTellsTheWatch() {
        assertEquals("end", GarminPayload.trackOnly(now, null)["k"])
        assertEquals("trk", GarminPayload.trackOnly(now, mapOf("id" to "x"))["k"])
    }
}
