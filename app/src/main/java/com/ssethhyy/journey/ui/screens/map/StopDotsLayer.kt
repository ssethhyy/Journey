/*
 * Feature Module: Map
 * File: StopDotsLayer.kt
 * Description: The map's stop dots, as one GeoJSON source drawn by a circle layer.
 *
 * Thousands of stops used to be thousands of annotation objects, all rebuilt (and diffed by the annotation manager)
 * whenever a stop was picked. Now the stops are one feature collection, built off the main thread only when the stops
 * themselves change; picking a stop just changes the filter on a small second layer that draws the picked one larger.
 * The map draws the lot on the GPU either way, so panning and picking are much lighter.
 */

package com.ssethhyy.journey.ui.screens.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.toArgb
import com.mapbox.geojson.Feature
import com.mapbox.geojson.FeatureCollection
import com.mapbox.geojson.Point
import com.mapbox.maps.RenderedQueryGeometry
import com.mapbox.maps.RenderedQueryOptions
import com.mapbox.maps.Style
import com.mapbox.maps.extension.compose.MapEffect
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.generated.CircleLayer
import com.mapbox.maps.extension.style.layers.generated.circleLayer
import com.mapbox.maps.extension.style.layers.getLayerAs
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.generated.geoJsonSource
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.mapbox.maps.plugin.gestures.OnMapClickListener
import com.mapbox.maps.plugin.gestures.gestures
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.ui.theme.color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

private const val SOURCE = "journey-stops-source"
private const val LAYER = "journey-stops"
private const val SELECTED = "journey-stops-selected"

/** The stops as map features. Pure apart from colour lookups, so it can be tested. */
internal fun stopFeatures(stops: List<Stop>): FeatureCollection = FeatureCollection.fromFeatures(
    stops.map { stop ->
        Feature.fromGeometry(Point.fromLngLat(stop.longitude, stop.latitude)).apply {
            addStringProperty("key", stop.key)
            addStringProperty("color", "#%06X".format(stop.mode.color.toArgb() and 0xFFFFFF))
            // Bigger networks (V/Line, trains) above smaller ones (buses).
            addNumberProperty("rank", 5.0 - MapViewModel.minZoom(stop.mode) / 3.0)
        }
    },
)

/** Draws [stops], the one with [selectedKey] larger, and calls [onPick] with a tapped stop's key. */
@Composable
internal fun StopDotsLayer(stops: List<Stop>, selectedKey: String?, onPick: (String) -> Unit) {
    val features by produceState<FeatureCollection?>(null, stops) {
        value = withContext(Dispatchers.Default) { stopFeatures(stops) }
    }
    val pick by rememberUpdatedState(onPick)
    var ready by remember { mutableStateOf(false) }

    // The source and layers, once the style has loaded.
    MapEffect(Unit) { mapView ->
        val style = mapView.mapboxMap.awaitStyle()
        removeStopLayers(style)
        addStopLayers(style)
        ready = true
        val click = OnMapClickListener { point ->
            val map = mapView.mapboxMap
            map.queryRenderedFeatures(RenderedQueryGeometry(map.pixelForCoordinate(point)), RenderedQueryOptions(listOf(SELECTED, LAYER), null)) { result ->
                result.value?.firstOrNull()?.queriedFeature?.feature?.getStringProperty("key")?.let { pick(it) }
            }
            false
        }
        mapView.gestures.addOnMapClickListener(click)
        try {
            awaitCancellation()
        } finally {
            ready = false
            mapView.gestures.removeOnMapClickListener(click)
            mapView.mapboxMap.style?.let(::removeStopLayers)
        }
    }

    // New stops: one update of the source.
    MapEffect(features, ready) { mapView ->
        if (!ready) return@MapEffect
        val collection = features ?: return@MapEffect
        mapView.mapboxMap.style?.getSourceAs<GeoJsonSource>(SOURCE)?.featureCollection(collection)
    }

    // A stop picked: only the small layer's filter changes.
    MapEffect(selectedKey, ready) { mapView ->
        if (!ready) return@MapEffect
        mapView.mapboxMap.style?.getLayerAs<CircleLayer>(SELECTED)
            ?.filter(Expression.eq(Expression.get("key"), Expression.literal(selectedKey ?: "")))
    }
}

private fun addStopLayers(style: Style) {
    style.addSource(geoJsonSource(SOURCE) { featureCollection(FeatureCollection.fromFeatures(emptyList())) })
    style.addLayer(
        circleLayer(LAYER, SOURCE) {
            circleColor(Expression.toColor(Expression.get("color")))
            circleRadius(6.5)
            circleStrokeColor(android.graphics.Color.WHITE)
            circleStrokeWidth(1.75)
            circleSortKey(Expression.get("rank"))
            circleEmissiveStrength(1.0)
            slot("top")
        },
    )
    style.addLayer(
        circleLayer(SELECTED, SOURCE) {
            filter(Expression.eq(Expression.get("key"), Expression.literal("")))
            circleColor(Expression.toColor(Expression.get("color")))
            circleRadius(11.0)
            circleStrokeColor(android.graphics.Color.WHITE)
            circleStrokeWidth(3.5)
            circleEmissiveStrength(1.0)
            slot("top")
        },
    )
}

private fun removeStopLayers(style: Style) {
    listOf(SELECTED, LAYER).forEach { if (style.styleLayerExists(it)) style.removeStyleLayer(it) }
    if (style.styleSourceExists(SOURCE)) style.removeStyleSource(SOURCE)
}
