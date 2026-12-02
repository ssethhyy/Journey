package com.ssethhyy.journey.data

import com.ssethhyy.journey.data.infra.BoomGateAdvice
import com.ssethhyy.journey.data.infra.BoomGateLogic
import com.ssethhyy.journey.data.infra.GateClosure
import com.ssethhyy.journey.data.infra.InfraFeature
import com.ssethhyy.journey.data.infra.InfraFile
import com.ssethhyy.journey.data.infra.InfraFlags
import com.ssethhyy.journey.data.infra.InfraIndex
import com.ssethhyy.journey.data.infra.InfraKind
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.planner.GeoPoint
import com.ssethhyy.journey.ui.screens.map.InfraSelection
import com.ssethhyy.journey.ui.screens.plan.BoomGateText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** The bundled crossings and bridges, and boom gate allowances. */
class InfrastructureTest {
    private val t0: Instant = Instant.parse("2026-12-02T08:00:00Z")

    // A north-south railway along longitude 145.0, with a gated road crossing and a footbridge 600 m north.
    private val gated = InfraFeature(InfraKind.LEVEL_CROSSING, -37.800, 145.000, "Grange Rd", railBearing = 0.0, flags = InfraFlags.GATES or InfraFlags.LIGHTS)
    private val footbridge = InfraFeature(InfraKind.FOOTBRIDGE, -37.7946, 145.000, "", railBearing = null, flags = 0)
    private val index = InfraIndex(listOf(gated, footbridge))

    @Test
    fun theBundledFileReadsAndHasWhatItShould() {
        val file = File("src/main/assets/infrastructure.json")
        val features = InfraFile.parse(file.readText())
        assertTrue(features.size > 3_000)
        assertTrue(features.any { it.kind == InfraKind.LEVEL_CROSSING && it.hasGates && it.railBearing != null })
        assertTrue(features.any { it.kind == InfraKind.FOOTBRIDGE })
        assertTrue(features.any { it.kind == InfraKind.LOW_CLEARANCE })
        // Everything is in Victoria.
        assertTrue(features.all { it.latitude in -39.3..-33.8 && it.longitude in 140.8..150.2 })
    }

    @Test
    fun theIndexFindsWhatsNearAndWhatsOnScreen() {
        assertEquals(gated, index.near(-37.8001, 145.0003, 100.0).first().first)
        assertTrue(index.near(-37.9, 145.0, 100.0).isEmpty())
        assertEquals(2, index.inBox(-37.81, 144.99, -37.79, 145.01).size)
        // At street level, with trains on, both show; buses only: the crossing (it holds buses up too), not the footbridge.
        assertEquals(2, InfraSelection.visible(index, -37.81, 144.99, -37.79, 145.01, 15.0, setOf(TransportMode.TRAIN)).size)
        assertEquals(listOf(gated), InfraSelection.visible(index, -37.81, 144.99, -37.79, 145.01, 15.0, setOf(TransportMode.BUS)))
        assertTrue(InfraSelection.visible(index, -37.81, 144.99, -37.79, 145.01, 10.0, setOf(TransportMode.TRAIN)).isEmpty())
    }

    @Test
    fun closuresFromTrainsBothWaysAreJoinedAndTheWaitWorkedOut() {
        val a = BoomGateLogic.closure(t0, nearStation = false)
        assertEquals(t0.minusSeconds(BoomGateLogic.LOWER_BEFORE_S), a.start)
        val b = BoomGateLogic.closure(t0.plusSeconds(20), nearStation = false) // the other way, just after
        val merged = BoomGateLogic.merge(listOf(b, a, GateClosure(t0.plusSeconds(600), t0.plusSeconds(660))))
        assertEquals(2, merged.size)
        assertEquals(a.start, merged[0].start)
        assertEquals(b.end, merged[0].end)
        assertEquals(java.time.Duration.between(t0, b.end).seconds, BoomGateLogic.waitAt(t0, merged))
        assertEquals(0L, BoomGateLogic.waitAt(t0.plusSeconds(300), merged))
        // Near a station a stopping train holds them a little longer.
        assertTrue(BoomGateLogic.closure(t0, nearStation = true).seconds > a.seconds)
    }

    @Test
    fun aTrainCallingAtBothStationsPassesAtItsShareOfTheWay() {
        // 3 min between stations (30 s of it standing), crossing a third of the way along.
        val pass = BoomGateLogic.passBetween(t0, t0.plusSeconds(180), 400.0, 800.0)
        assertEquals(t0.plusSeconds(50), pass)
    }

    @Test
    fun youOnlyCrossWhenTheRailwaySeparatesYouFromTheStop() {
        val west = GeoPoint(-37.8005, 144.995)
        val east = GeoPoint(-37.8005, 145.005)
        assertTrue(BoomGateLogic.side(gated, west)!! * BoomGateLogic.side(gated, east)!! < 0)
        assertEquals(gated, BoomGateLogic.likelyCrossing(west, east, index))
        // Both on the same side: no crossing.
        assertNull(BoomGateLogic.likelyCrossing(west, GeoPoint(-37.805, 144.996), index))
        // Crossing up by the footbridge: that's the way, no gates.
        assertNull(BoomGateLogic.likelyCrossing(GeoPoint(-37.7948, 144.995), GeoPoint(-37.7944, 145.005), index))
        assertNotNull(BoomGateLogic.alternativeTo(gated, InfraIndex(listOf(gated, footbridge.copy(latitude = -37.7990)))))
    }

    @Test
    fun aWalkingPathThroughTheCrossingFindsIt() {
        val path = listOf(GeoPoint(-37.8000, 144.998), GeoPoint(-37.8000, 145.002))
        val found = BoomGateLogic.crossingsOnPath(path, index)
        assertEquals(gated, found.single().first)
        assertTrue(found.single().second in 150.0..200.0)
        assertTrue(BoomGateLogic.crossingsOnPath(listOf(GeoPoint(-37.81, 144.998), GeoPoint(-37.81, 145.002)), index).isEmpty())
    }

    @Test
    fun theCardSaysHowMuchEarlierToLeave() {
        val advice = BoomGateAdvice(gated, t0, listOf(GateClosure(t0.minusSeconds(20), t0.plusSeconds(70))), waitSeconds = 70)
        assertEquals("Boom gates at Grange Rd", BoomGateText.title(advice))
        assertTrue(BoomGateText.body(advice), BoomGateText.body(advice).contains("leave about a minute earlier"))
        val clear = advice.copy(closures = emptyList(), waitSeconds = 0)
        assertTrue(BoomGateText.body(clear).contains("No trains"))
        assertEquals(0L, clear.leaveEarlierSeconds)
    }

    @Test
    fun oneMarkerPerCrossingNotOnePerEntrance() {
        val pathEast = InfraFeature(InfraKind.PEDESTRIAN_CROSSING, -37.8002, 145.0004, "", 0.0, InfraFlags.GATES)
        val pathWest = InfraFeature(InfraKind.PEDESTRIAN_CROSSING, -37.8002, 144.9996, "", 0.0, InfraFlags.GATES)
        val far = InfraFeature(InfraKind.PEDESTRIAN_CROSSING, -37.810, 145.0, "", 0.0, 0)
        val shown = InfraSelection.dedupe(listOf(pathEast, gated, pathWest, footbridge, far))
        assertEquals(listOf(gated, footbridge, far).toSet(), shown.toSet())
        // A switched-off group isn't shown at all.
        val noCrossings = InfraSelection.visible(index, -37.81, 144.99, -37.79, 145.01, 15.0, setOf(TransportMode.TRAIN), setOf(com.ssethhyy.journey.data.infra.InfraGroup.CROSSINGS))
        assertEquals(listOf(footbridge), noCrossings)
    }
}
