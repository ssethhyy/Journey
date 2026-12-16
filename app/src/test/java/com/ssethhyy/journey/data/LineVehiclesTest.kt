package com.ssethhyy.journey.data

import com.ssethhyy.journey.data.live.LineDirection
import com.ssethhyy.journey.data.live.LineRouteMatch
import com.ssethhyy.journey.data.live.LineSpeedStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Live vehicles on a line: which vehicles, which way, and the speeds learned. */
class LineVehiclesTest {
    @Test
    fun theFeedsRoutesMatchPtvsAcrossModes() {
        assertTrue(LineRouteMatch.matches("aus:vic:vic-02-SUY:", "2-SUY", ""))
        assertFalse(LineRouteMatch.matches("aus:vic:vic-02-SUY:", "2-WER", ""))
        assertTrue("trams: PTV pads with zeros", LineRouteMatch.matches("aus:vic:vic-03-1:", "3-001", "1"))
        assertTrue(LineRouteMatch.matches("aus:vic:vic-03-86:", "3-086", "86"))
        assertTrue("buses: just the number", LineRouteMatch.matches("903", "4-903", "903"))
        assertTrue(LineRouteMatch.matches("aus:vic:vic-01-GEL:", "1-GEL", ""))
        assertTrue("no GTFS id: the route number", LineRouteMatch.matches("246", null, "246"))
        assertFalse(LineRouteMatch.matches(null, "2-SUY", ""))
    }

    @Test
    fun aVehiclesDirectionComesFromItsBearingOrItsMovement() {
        assertEquals(40.0, LineDirection.angle(350.0, 30.0), 1e-9)
        // Heading roughly north: the northbound track (index 1) fits, the southbound one doesn't.
        assertEquals(1, LineDirection.byBearing(10.0, listOf(185.0, 355.0)))
        assertNull("no bearing", LineDirection.byBearing(null, listOf(185.0, 355.0)))
        assertNull("only one track known and it doesn't fit", LineDirection.byBearing(90.0, listOf(185.0, null)))
        assertEquals(true, LineDirection.movedForward(1_000.0, 1_100.0))
        assertEquals(false, LineDirection.movedForward(1_000.0, 900.0))
        assertNull("standing at a stop", LineDirection.movedForward(1_000.0, 1_010.0))
    }

    @Test
    fun runningSpeedsAreLearnedFromMovingStretchesAndKept(): Unit = runBlocking {
        val file = File.createTempFile("line_speeds", ".json").apply { delete() }
        val store = LineSpeedStore(file)
        val key = LineSpeedStore.key(0, 8, 1)
        assertNull(store.speed(key))
        store.observe(key, meters = 600.0, seconds = 30.0, minMs = 6.0, maxMs = 40.0) // 20 m/s
        assertEquals(20.0, store.speed(key)!!, 1e-9)
        store.observe(key, meters = 30.0, seconds = 30.0, minMs = 6.0, maxMs = 40.0) // standing: ignored
        store.observe(key, meters = 6_000.0, seconds = 30.0, minMs = 6.0, maxMs = 40.0) // impossible: ignored
        assertEquals(20.0, store.speed(key)!!, 1e-9)
        store.observe(key, meters = 900.0, seconds = 30.0, minMs = 6.0, maxMs = 40.0) // 30 m/s
        assertEquals(22.0, store.speed(key)!!, 1e-9)
        store.save(force = true)
        assertEquals(22.0, LineSpeedStore(file).speed(key)!!, 1e-9)
        file.delete()
        Unit
    }
}
