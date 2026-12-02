package com.ssethhyy.journey.data

import com.ssethhyy.journey.data.crowding.GtfsRealtime
import com.ssethhyy.journey.data.crowding.Occupancy
import com.ssethhyy.journey.data.crowding.RtVehicle
import com.ssethhyy.journey.data.live.ConsistResolver
import com.ssethhyy.journey.data.live.ConsistSource
import com.ssethhyy.journey.data.live.FeedRhythm
import com.ssethhyy.journey.data.live.LiveDeadReckoning
import com.ssethhyy.journey.data.live.LiveEta
import com.ssethhyy.journey.data.live.LiveFix
import com.ssethhyy.journey.data.live.LiveFixRules
import com.ssethhyy.journey.data.live.LiveSource
import com.ssethhyy.journey.data.live.LiveSpeedEstimator
import com.ssethhyy.journey.data.live.StopLine
import com.ssethhyy.journey.data.model.PatternStop
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.data.model.StoppingPattern
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.model.VehiclePosition
import com.ssethhyy.journey.ui.screens.map.CarriageLayout
import com.ssethhyy.journey.ui.screens.map.GlideFollower
import com.ssethhyy.journey.ui.screens.map.motionModelAgeSeconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.Instant

/** The live position stream, speed, predicted times and the carriages drawn on the map. */
class LiveTrackingTest {
    private val t0: Instant = Instant.parse("2026-12-02T08:00:00Z")

    // ---- Feed timing ----

    @Test
    fun theFeedIsAskedForJustAsTheNextOneIsDueThenChased() {
        // Last new feed seen at 10 s, period 30 s: wait until 39.5 s.
        assertEquals(29_500L, FeedRhythm.waitMs(nowMs = 10_000, changedAtMs = 10_000, periodS = 30.0, chases = 0))
        // Due already and not here yet: ask again shortly, then slow down if it never comes.
        assertEquals(FeedRhythm.CHASE_MS, FeedRhythm.waitMs(nowMs = 41_000, changedAtMs = 10_000, periodS = 30.0, chases = 1))
        assertEquals(FeedRhythm.STALLED_MS, FeedRhythm.waitMs(nowMs = 80_000, changedAtMs = 10_000, periodS = 30.0, chases = FeedRhythm.MAX_CHASES))
        // The period learns from gaps between feeds, ignoring silly ones.
        assertEquals(27.0, FeedRhythm.learn(30.0, 20), 1e-9)
        assertEquals(30.0, FeedRhythm.learn(30.0, 600), 1e-9)
    }

    @Test
    fun theFeedHeaderTimeAndSpeedAreRead() {
        val position = message(field(1, 5, float(-37.8f)), field(2, 5, float(145.0f)), field(5, 5, float(12.5f)))
        val vehicle = message(lengthDelimited(2, position), varintField(5, 1_000_000_123))
        val entity = message(lengthDelimited(1, "e1".toByteArray()), lengthDelimited(4, vehicle))
        val header = message(lengthDelimited(1, "2.0".toByteArray()), varintField(3, 1_000_000_150))
        val feed = GtfsRealtime.parseFeed(message(lengthDelimited(1, header), lengthDelimited(2, entity)))
        assertEquals(1_000_000_150L, feed.headerSec)
        assertEquals(12.5f, feed.vehicles.single().speedMs!!, 1e-6f)
        assertEquals(1_000_000_123L, feed.vehicles.single().timestampSec)
    }

    // ---- Fusing the two sources ----

    private fun fix(seconds: Long, source: LiveSource = LiveSource.GTFS) = LiveFix(-37.8, 145.0, null, t0.plusSeconds(seconds), source)

    @Test
    fun onlyNewerLiveFixesGoOut() {
        val now = t0.plusSeconds(60)
        assertTrue(LiveFixRules.accept(fix(30), null, now))
        assertFalse("the same report from the other source", LiveFixRules.accept(fix(30, LiveSource.PTV), fix(30), now))
        assertFalse("older than the last", LiveFixRules.accept(fix(10, LiveSource.PTV), fix(30), now))
        assertTrue(LiveFixRules.accept(fix(45, LiveSource.PTV), fix(30), now))
        assertFalse("too old to be live", LiveFixRules.accept(fix(-200), null, now))
    }

    @Test
    fun theFeedsVehicleIsFoundByItsNumbersOrNearTheLastFix() {
        fun v(label: String, lat: Double) = RtVehicle(null, label, null, null, null, lat, 145.0, null, 0, Occupancy.UNKNOWN, null, emptyList())
        val vehicles = listOf(v("2506T-2545T-711M-712M-789M-790M", -37.80), v("9056M-9956M", -37.81))
        assertEquals("9056M-9956M", LiveFixRules.match(vehicles, "9956M", null, 250.0)?.label)
        assertEquals("2506T-2545T-711M-712M-789M-790M", LiveFixRules.match(vehicles, null, -37.8005 to 145.0, 250.0)?.label)
        assertNull(LiveFixRules.match(vehicles, null, -37.9 to 145.0, 250.0))
        // The search widens the older the last fix is.
        assertTrue(LiveFixRules.searchRadiusMeters(fix(0), t0.plusSeconds(40)) > LiveFixRules.searchRadiusMeters(fix(0), t0.plusSeconds(5)))
    }

    @Test
    fun theMotionModelIsToldTheAgeThatDatesAFixWhenItWasRecorded() {
        val now = t0.plusSeconds(25)
        // The model subtracts its usual latency itself, so the age given leaves that out.
        assertEquals(25.0 - com.ssethhyy.journey.ui.screens.map.FEED_LATENCY_S, motionModelAgeSeconds(t0, now)!!, 1e-9)
        assertNull(motionModelAgeSeconds(null, now))
    }

    // ---- Speed and times ----

    @Test
    fun speedComesFromDatedPositionsAlongTheLine() {
        val speed = LiveSpeedEstimator()
        speed.add(1000.0, t0)
        assertNull(speed.speedMs)
        speed.add(1300.0, t0.plusSeconds(20)) // 15 m/s
        assertEquals(15.0, speed.speedMs!!, 1e-9)
        speed.add(1300.0, t0.plusSeconds(40)) // stopped
        assertTrue(speed.speedMs!! < 15.0)
        speed.add(99_000.0, t0.plusSeconds(50)) // impossible jump: ignored
        assertTrue(speed.speedMs!! < 15.0)
    }

    @Test
    fun timeToTheNextStopAllowsForBraking() {
        // 15 m/s, 500 m out: cruise most of it, then brake at 0.9 m/s².
        val braking = 15.0 * 15.0 / (2 * LiveEta.BRAKING)
        assertEquals((500 - braking) / 15.0 + 15.0 / LiveEta.BRAKING, LiveEta.secondsToStop(500.0, 15.0)!!, 1e-9)
        assertNull("standing at a signal says nothing", LiveEta.secondsToStop(500.0, 0.5))
        assertNull("too far for the speed to matter", LiveEta.secondsToStop(9_000.0, 20.0))
    }

    private fun stop(id: Int, lat: Double, scheduledMin: Long) = PatternStop(
        stop = Stop(id, TransportMode.TRAIN, "Stop $id", null, lat, 145.0),
        scheduled = t0.plusSeconds(scheduledMin * 60),
        estimated = null,
        platform = null,
        sequence = id,
    )

    private val pattern = StoppingPattern(
        route = null,
        destination = "City",
        stops = listOf(stop(1, -37.80, 0), stop(2, -37.81, 2), stop(3, -37.82, 4), stop(4, -37.83, 6)),
        vehicle = null,
        disruptions = emptyList(),
        vehiclePosition = null,
    )

    @Test
    fun delayIsMeasuredWhenThePositionWasRecordedNotNow() {
        // Halfway between stops 1 and 2 (timetabled 1 min after leaving stop 1), recorded 3 min in: 2 min late.
        val fix = VehiclePosition(-37.805, 145.0, null, t0.plusSeconds(180), t0.plusSeconds(360))
        val now = t0.plusSeconds(200) // 20 s after the position was recorded
        val predicted = LiveEta.apply(pattern, fix, speedMs = null, now = now)
        assertEquals(t0.plusSeconds(120 + 120), predicted.stops[1].estimated)
        assertEquals(t0.plusSeconds(240 + 120), predicted.stops[2].estimated)
    }

    @Test
    fun deadReckoningMovesOnFromAnOldPosition() {
        val line = StopLine(pattern.stops)
        val fixMeters = line.stopDistance[1] / 2
        // Fresh: as it is.
        assertEquals(fixMeters, LiveDeadReckoning.metersAt(pattern, line, fixMeters, t0, 10.0, t0.plusSeconds(5))!!, 1e-9)
        // Older: moved on towards the next stop, but not past it before its dwell is over.
        val later = LiveDeadReckoning.metersAt(pattern, line, fixMeters, t0, 10.0, t0.plusSeconds(40))!!
        assertTrue(later > fixMeters && later <= line.stopDistance[1])
    }

    // ---- Carriages ----

    @Test
    fun carriagesComeFromTheirNumbersTheDescriptionOrTheModel() {
        val siemens = ConsistResolver.fromCarNumbers("2506T-2545T-711M-712M-789M-790M", TransportMode.TRAIN, ConsistSource.LIVE_FEED)!!
        assertEquals(6, siemens.cars)
        assertTrue(siemens.name.contains("Siemens"))
        assertEquals(7, ConsistResolver.fromCarNumbers("9056M-9956M", TransportMode.TRAIN, ConsistSource.LIVE_FEED)!!.cars)
        assertEquals(3, ConsistResolver.fromCarNumbers("301M-1001T-302M", TransportMode.TRAIN, ConsistSource.PTV)!!.cars)
        assertEquals(6, ConsistResolver.fromDescription("6 Car Xtrapolis", TransportMode.TRAIN)!!.cars)
        assertEquals(3, ConsistResolver.fromCarNumbers("6012", TransportMode.TRAM, ConsistSource.LIVE_FEED)!!.cars) // E-class sections
        // Auto falls back in turn; the model always gives something.
        assertEquals(ConsistSource.PTV, ConsistResolver.resolve(ConsistSource.AUTO, TransportMode.TRAIN, null, null, "7 Car HCMT").source)
        assertEquals(ConsistSource.MODEL, ConsistResolver.resolve(ConsistSource.MODEL, TransportMode.TRAIN, "9056M-9956M", null, null).source)
        assertEquals(1, ConsistResolver.typical(TransportMode.BUS).cars)
    }

    @Test
    fun carriagesAreLaidOutFromWhereTheLivePositionIs() {
        val consist = ConsistResolver.fromDescription("3 Car Comeng", TransportMode.TRAIN)!!
        val front = CarriageLayout.spans(1000.0, consist, anchorFraction = 0.0, insetMeters = 0.0)
        assertEquals(1000.0, front.first().second, 1e-9)
        assertEquals(1000.0 - consist.length, front.last().first, 1e-9)
        // From the middle: the train extends half its length ahead.
        val middle = CarriageLayout.spans(1000.0, consist, anchorFraction = 0.5, insetMeters = 0.0)
        assertEquals(1000.0 + consist.length / 2, middle.first().second, 1e-9)
        // Insets keep rounded ends apart, and never swallow a carriage.
        val inset = CarriageLayout.spans(1000.0, consist, anchorFraction = 0.0, insetMeters = 100.0)
        inset.forEach { (back, frontEnd) -> assertTrue(frontEnd > back) }
    }

    @Test
    fun carriagesGlideAtTheTrainsSpeedAndJumpOnlyFarCorrections() {
        val follower = GlideFollower()
        var target = 0.0
        follower.step(target, 0.0)
        repeat(120) { target += 20.0 / 60; follower.step(target, 1 / 60.0) } // 20 m/s for 2 s
        assertEquals(target, follower.position, 2.0)
        follower.step(target + 1_000.0, 1 / 60.0)
        assertEquals(target + 1_000.0, follower.position, 1e-9)
    }

    // ---- A tiny protobuf writer for the feed test ----

    private fun varint(v: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var x = v
        while (true) {
            if (x and 0x7FL.inv() == 0L) { out.write(x.toInt()); break }
            out.write(((x and 0x7F) or 0x80).toInt())
            x = x ushr 7
        }
        return out.toByteArray()
    }

    private fun float(f: Float): ByteArray {
        val bits = java.lang.Float.floatToIntBits(f)
        return byteArrayOf(bits.toByte(), (bits shr 8).toByte(), (bits shr 16).toByte(), (bits shr 24).toByte())
    }

    private fun field(number: Int, wire: Int, payload: ByteArray) = varint(((number shl 3) or wire).toLong()) + payload
    private fun varintField(number: Int, value: Long) = field(number, 0, varint(value))
    private fun lengthDelimited(number: Int, payload: ByteArray) = field(number, 2, varint(payload.size.toLong()) + payload)
    private fun message(vararg parts: ByteArray) = parts.fold(ByteArray(0)) { acc, p -> acc + p }

    @Suppress("unused")
    private fun assertPresent(x: Any?) = assertNotNull(x)
}
