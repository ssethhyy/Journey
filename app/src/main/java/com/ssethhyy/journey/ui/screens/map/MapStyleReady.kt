/*
 * Feature Module: Map
 * File: MapStyleReady.kt
 * Description: Waits for the map's style to finish loading, so a layer added right as the map appears isn't lost.
 */

package com.ssethhyy.journey.ui.screens.map

import com.mapbox.maps.MapboxMap
import com.mapbox.maps.Style
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** The map's style once it has fully loaded (at once if it already has). */
internal suspend fun MapboxMap.awaitStyle(): Style {
    style?.takeIf { it.isStyleLoaded() }?.let { return it }
    return suspendCancellableCoroutine { cont -> getStyle { if (cont.isActive) cont.resume(it) } }
}
