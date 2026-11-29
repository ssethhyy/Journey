package com.ssethhyy.journey.data

import com.ssethhyy.journey.data.model.LiveDistance
import com.ssethhyy.journey.data.model.LivePrediction
import com.ssethhyy.journey.data.model.LiveSpeed
import com.ssethhyy.journey.data.model.PatternStop
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.data.model.StoppingPattern
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.model.TripProgress
import com.ssethhyy.journey.data.model.VehiclePosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** Predicted times, speed and distance from a service's live position. */
class LiveTripTest {
    private val t0 = Instant.parse("2026-11-29T07:00:00Z")

    // Four stops due north, about 1.1 km apart, two minutes apart in the timetable.
    private val stops = (0..3).map { i ->
        PatternStop(Stop(i, TransportMode.TRAIN, "S$i", null, -37.80 + i * 0.01, 145.0), t0.plusSeconds(i * 120L), null, null, i)
    }

    private fun at(lat: Double, recorded: Instant) = VehiclePosition(lat, 145.0, null, recorded, recorded.plusSeconds(180))

    @Test
    fun halfwayBetweenStopsAMinuteAfterItShouldHaveBeenThereIsAMinuteLate() {
        // Halfway from S1 to S2 is timetabled for t0+3 min; it's there at t0+4 min.
        val now = t0.plusSeconds(240)
        val vehicle = at(-37.785, now)
        val progress = TripProgress.locate(stops.map { it.stop.latitude to it.stop.longitude }, vehicle.latitude, vehicle.longitude)!!
        assertEquals(60L, LivePrediction.delaySeconds(stops, progress, now))

        val predicted = LivePrediction.apply(StoppingPattern(route = null, destination = null, stops = stops, vehicle = null, disruptions = emptyList(), vehiclePosition = vehicle), now).stops
        assertNull("stops behind it keep their times", predicted[1].estimated)
        assertEquals(t0.plusSeconds(240 + 60), predicted[2].estimated)
        assertEquals(t0.plusSeconds(360 + 60), predicted[3].estimated)
    }

    @Test
    fun aheadOfTheTimetableItIsNeverCountedAsEarly() {
        val now = t0.plusSeconds(60)
        val vehicle = at(-37.785, now)
        val progress = TripProgress.locate(stops.map { it.stop.latitude to it.stop.longitude }, vehicle.latitude, vehicle.longitude)!!
        assertEquals(0L, LivePrediction.delaySeconds(stops, progress, now))
    }

    @Test
    fun withoutAFreshPositionNothingChanges() {
        val now = t0.plusSeconds(600)
        val pattern = StoppingPattern(route = null, destination = null, stops = stops, vehicle = null, disruptions = emptyList(), vehiclePosition = at(-37.785, t0))
        assertEquals(pattern, LivePrediction.apply(pattern, now))
    }

    @Test
    fun speedComesFromTwoPositions() {
        // About 1.11 km in 60 s: roughly 67 km/h.
        val kmh = LiveSpeed.kmh(at(-37.80, t0), at(-37.79, t0.plusSeconds(60)))
        assertNotNull(kmh)
        assertEquals(66.7, kmh!!, 1.5)
        assertNull("too close together", LiveSpeed.kmh(at(-37.80, t0), at(-37.79, t0.plusSeconds(2))))
        assertNull("too far apart", LiveSpeed.kmh(at(-37.80, t0), at(-37.79, t0.plusSeconds(600))))
    }

    @Test
    fun distanceToYourStopIsAlongTheStops() {
        val vehicle = at(-37.795, t0)
        val progress = TripProgress.locate(stops.map { it.stop.latitude to it.stop.longitude }, vehicle.latitude, vehicle.longitude)!!
        val (meters, count) = LiveDistance.toStop(stops, progress, vehicle, 3)!!
        assertEquals(3, count)
        assertEquals(2_780.0, meters, 60.0)
        assertNull("already passed", LiveDistance.toStop(stops, progress, vehicle, 0))
    }
}
