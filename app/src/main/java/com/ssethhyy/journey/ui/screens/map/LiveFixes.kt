/*
 * Feature Module: Map
 * File: LiveFixes.kt
 * Description: Feeds the trip layer's motion model from the live position stream ([LiveVehicles]): each new fix the
 * moment it's published, from the GTFS Realtime feed or PTV, whichever is newer, with the time it was recorded.
 *
 * The motion model dates a fix as "served time minus its reported age minus the feed's usual latency"; the age given
 * here is worked out so that comes to exactly when the source recorded the position, so the model's speed learning
 * and its catching up between fixes use the real timing.
 */

package com.ssethhyy.journey.ui.screens.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.live.LiveFix
import com.ssethhyy.journey.data.model.StoppingPattern
import com.ssethhyy.journey.data.model.TransportMode
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import java.time.Instant

/** The age to report to the motion model for a fix recorded at [recordedAt], so it dates the fix exactly then. */
internal fun motionModelAgeSeconds(recordedAt: Instant?, now: Instant = Instant.now()): Double? =
    recordedAt?.let { (now.toEpochMilli() - it.toEpochMilli()) / 1000.0 - FEED_LATENCY_S }

/** Collects the run's live fixes once its pattern (and so its vehicle's numbers) is known, calling [onFix] for each. */
@Composable
internal fun LiveFixesEffect(runRef: String, mode: TransportMode, pattern: () -> StoppingPattern?, onFix: (LiveFix) -> Unit) {
    val container = LocalContext.current.appContainer
    val currentOnFix = rememberUpdatedState(onFix)
    LaunchedEffect(runRef, mode) {
        val loaded = snapshotFlow { pattern() }.filterNotNull().first()
        container.liveVehicles.fixes(runRef, mode, loaded.vehicle?.id, loaded.vehiclePosition).collect { currentOnFix.value(it) }
    }
}
