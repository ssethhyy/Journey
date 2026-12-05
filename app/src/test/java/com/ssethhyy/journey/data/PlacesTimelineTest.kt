package com.ssethhyy.journey.data

import com.ssethhyy.journey.data.fare.FareZone
import com.ssethhyy.journey.data.model.Departure
import com.ssethhyy.journey.data.model.Route
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.myki.MykiActivity
import com.ssethhyy.journey.data.myki.MykiActivityKind
import com.ssethhyy.journey.data.myki.MykiCard
import com.ssethhyy.journey.data.myki.MykiTripRecord
import com.ssethhyy.journey.data.places.PlaceLink
import com.ssethhyy.journey.data.places.PlacePriority
import com.ssethhyy.journey.data.places.PlaceReach
import com.ssethhyy.journey.data.places.PrimaryLine
import com.ssethhyy.journey.data.planner.GeoPoint
import com.ssethhyy.journey.data.repository.PlaceIcon
import com.ssethhyy.journey.data.repository.SavedPlace
import com.ssethhyy.journey.data.timeline.MykiTimeline
import com.ssethhyy.journey.data.timeline.TimelineCodec
import com.ssethhyy.journey.data.timeline.TimelineInsights
import com.ssethhyy.journey.data.timeline.TimelineTrip
import com.ssethhyy.journey.tracking.RideCheck
import com.ssethhyy.journey.ui.screens.favourites.NearbyPlacesFirst
import com.ssethhyy.journey.ui.screens.profile.TimelineText
import com.ssethhyy.journey.ui.screens.stop.YourLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Lines to your places, primary lines, For You's nearby order, and the timeline. */
class PlacesTimelineTest {
    private val now: Instant = Instant.parse("2026-12-05T07:00:00Z")
    private val home = SavedPlace("h", "Home", latitude = -37.7790, longitude = 145.0010, icon = PlaceIcon.HOME)
    private val work = SavedPlace("w", "Work", latitude = -37.8180, longitude = 144.9670, icon = PlaceIcon.WORK)
    private val gym = SavedPlace("g", "Gym", latitude = -37.9000, longitude = 145.2000, icon = PlaceIcon.FITNESS)

    // ---- Places in order ----

    @Test
    fun homeAndWorkComeFirstUnlessYouChooseAnOrder() {
        assertEquals(listOf("h", "w", "g"), PlacePriority.ordered(listOf(gym, work, home), emptyList(), emptySet()).map { it.id })
        assertEquals(listOf("w", "h", "g"), PlacePriority.ordered(listOf(gym, work, home), listOf("w"), emptySet()).map { it.id })
        assertEquals(listOf("h", "w"), PlacePriority.ordered(listOf(gym, work, home), emptyList(), setOf("g")).map { it.id })
        assertEquals(3, PlacePriority.all(listOf(gym, work, home), emptyList()).size)
    }

    @Test
    fun primaryLinesKeepTheirDirectionAndSurviveSaving() {
        val line = PrimaryLine(0, 8, 1, "Hurstbridge", "Hurstbridge")
        assertEquals(line, PrimaryLine.decode(line.encode()))
        val both = PrimaryLine(1, 1083, null, "86 Bundoora RMIT | Docklands")
        assertEquals(null, PrimaryLine.decode(both.encode())!!.directionId)
        assertFalse(PrimaryLine.decode(both.encode())!!.label.contains("|"))
        val dep = departure(routeId = 8, direction = 1, inMinutes = 5)
        assertTrue(line.matches(dep, TransportMode.TRAIN))
        assertFalse(line.matches(dep.copy(directionId = 0), TransportMode.TRAIN))
        assertTrue(line.copy(directionId = null).matches(dep.copy(directionId = 0), TransportMode.TRAIN))
    }

    // ---- Which lines get you there ----

    private fun stop(id: Int, lat: Double, lon: Double = 145.0, seq: Int = id) = Stop(id, TransportMode.TRAIN, "Stop $id", null, lat, lon, sequence = seq)

    @Test
    fun aPlaceIsReachedWhenAStopFurtherAlongIsAWalkFromIt() {
        val line = listOf(stop(1, -37.82), stop(2, -37.80), stop(3, -37.779), stop(4, -37.76))
        val after = PlaceReach.after(line, 1)
        assertEquals(listOf(2, 3, 4), after.map { it.id })
        val reach = PlaceReach.reach(after, listOf(home, work), walkMeters = 800.0)
        assertEquals(listOf("h"), reach.map { it.first.id })
        assertEquals(3, reach.single().second.first.id)
        // Not on the way the other direction.
        assertTrue(PlaceReach.reach(PlaceReach.after(line.reversed(), 2), listOf(home), 800.0).isEmpty())
        assertTrue(PlaceReach.inOrder(line))
        assertFalse(PlaceReach.inOrder(line.map { it.copy(sequence = 0) }))
    }

    private val hurstbridge = Route(8, TransportMode.TRAIN, "Hurstbridge", "")
    private val mernda = Route(9, TransportMode.TRAIN, "Mernda", "")

    private fun departure(routeId: Int = 8, direction: Int = 1, inMinutes: Long, route: Route? = null) = Departure(
        stopId = 1, route = route ?: if (routeId == 8) hurstbridge else mernda, runRef = "r$routeId-$inMinutes", directionId = direction,
        directionName = "Out", destination = "Out", scheduled = now.plusSeconds(inMinutes * 60), estimated = null, platform = null,
        atPlatform = false, flags = null, disruptionIds = emptyList(), isExpress = false, isCancelled = false, vehicle = null,
    )

    @Test
    fun theForYouCardShowsYourPlacesInOrderThenYourLines() {
        val here = stop(100, -37.81)
        val departures = listOf(departure(8, 1, 12), departure(9, 1, 4), departure(8, 0, 2), departure(8, 1, 25))
        val links = listOf(
            PlaceLink(home, 0, 8, 1, stop(3, -37.779), 120.0),
            PlaceLink(home, 0, 9, 1, stop(5, -37.780), 300.0),
            PlaceLink(work, 1, 8, 0, stop(6, -37.818), 200.0),
        )
        val rows = YourLines.rows(here, departures, links, listOf(PrimaryLine(0, 9, null, "Mernda")), now)
        assertEquals(listOf("place:h", "place:w", "line:0:9:*"), rows.map { it.key })
        // Home: Hurstbridge and Mernda outbound, soonest first.
        assertEquals(listOf(4L, 12L, 25L), rows[0].departures.map { (it.bestTime!!.epochSecond - now.epochSecond) / 60 })
        assertTrue(rows[0].detail.contains("Stop 3"))
    }

    @Test
    fun nearbyPutsStopsThatGetYouHomeFirst() {
        val near = stop(1, -37.80).copy(distanceMeters = 100.0)
        val melbourneCentral = stop(2, -37.81).copy(distanceMeters = 600.0)
        val toWork = stop(3, -37.82).copy(distanceMeters = 300.0)
        val best = mapOf(
            melbourneCentral.key to PlaceLink(home, 0, 8, 1, stop(9, -37.779), 100.0),
            toWork.key to PlaceLink(work, 1, 8, 0, stop(8, -37.818), 100.0),
        )
        assertEquals(listOf(2, 3, 1), NearbyPlacesFirst.order(listOf(near, toWork, melbourneCentral), best).map { it.id })
        val next = NearbyPlacesFirst.next(listOf(departure(8, 0, 1), departure(8, 1, 6)), listOf(best[melbourneCentral.key]!!), now)
        assertEquals(1, next!!.directionId)
    }

    // ---- Timeline ----

    private val zone: ZoneId = TimelineInsights.zone
    private fun trip(id: String, day: LocalDate, hour: Int, from: String = "Westgarth", to: String = "Flinders Street", minutes: Long = 15, mode: TransportMode = TransportMode.TRAIN, line: String = "Hurstbridge line") =
        day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli().let { start ->
            TimelineTrip(id, start, start + minutes * 60_000, mode, line, from = from, to = to)
        }

    @Test
    fun theTimelineKeepsTripsNewestFirstWithoutDuplicates() {
        val day = LocalDate.of(2026, 12, 5)
        var list = TimelineCodec.add(emptyList(), trip("a", day, 8))
        list = TimelineCodec.add(list, trip("b", day, 17))
        list = TimelineCodec.add(list, trip("a", day, 8).copy(confirmed = true))
        assertEquals(listOf("b", "a"), list.map { it.id })
        assertTrue(list.last().confirmed)
        assertEquals(list, TimelineCodec.decode(TimelineCodec.encode(list)))
        assertTrue(TimelineCodec.decode("not json").isEmpty())
    }

    @Test
    fun aDaysRecapAndTheMonthsInsights() {
        val today = LocalDate.of(2026, 12, 20)
        val trips = (1..20).flatMap { d ->
            val day = LocalDate.of(2026, 12, d)
            if (d % 7 == 0) emptyList() else listOf(trip("m$d", day, 8), trip("e$d", day, 18, from = "Flinders Street", to = "Westgarth"))
        } + trip("tram", today, 12, from = "Bourke St", to = "Docklands", mode = TransportMode.TRAM, line = "Route 86") +
            trip("nov", LocalDate.of(2026, 11, 3), 8)
        val day = TimelineInsights.day(trips, today)
        assertEquals(3, day.count)
        assertEquals(45, day.minutes)
        assertEquals("3 trips · 45 min on board · Train, Tram", TimelineText.recap(day))
        val insights = TimelineInsights.month(trips, today)
        val top = insights.first { it.key == "top_trip" }
        assertTrue(top.detail, top.detail.startsWith("You took the train from Westgarth to Flinders Street"))
        assertTrue(insights.first { it.key == "count" }.detail.contains("more than last month"))
        assertEquals("Hurstbridge line", insights.first { it.key == "line" }.title)
        assertTrue(insights.any { it.key == "streak" })
        assertEquals(30, TimelineInsights.recentDays(trips, today).size)
        assertTrue(TimelineInsights.month(trips, LocalDate.of(2027, 3, 1)).isEmpty())
    }

    @Test
    fun loggedMykiTripsJoinTheTimeline() {
        val start = now.toEpochMilli()
        val card = MykiCard(
            id = "c", number = "1", nickname = "Mine",
            activity = listOf(
                MykiActivity("t1", MykiActivityKind.TRIP, -560, start, title = "Westgarth to Flinders Street", trip = MykiTripRecord(start, start + 900_000, FareZone.ZONE_1_2, listOf(TransportMode.TRAIN), true)),
                MykiActivity("x", MykiActivityKind.TOP_UP, 1000, start),
            ),
        )
        val trips = MykiTimeline.trips(listOf(card))
        assertEquals(1, trips.size)
        assertEquals("Westgarth", trips[0].from)
        assertEquals("Flinders Street", trips[0].to)
        assertEquals(15L, trips[0].minutes)
    }

    @Test
    fun aRideCountsWhenYouWereAtTheStopThenMovedAway() {
        assertTrue(RideCheck.boardedService(wasAtStop = true, afterMeters = 900.0))
        assertFalse("still at the stop", RideCheck.boardedService(true, 50.0))
        assertFalse("never at the stop", RideCheck.boardedService(false, 900.0))
        assertFalse("no location", RideCheck.boardedService(true, null))
        val path = listOf(GeoPoint(-37.80, 145.0), GeoPoint(-37.78, 145.0))
        assertTrue(RideCheck.distanceToPath(GeoPoint(-37.79, 145.001), path)!! < RideCheck.ON_LINE_M)
        assertNull(RideCheck.distanceToPath(GeoPoint(-37.79, 145.0), emptyList()))
    }
}
