/*
 * Feature Module: Map
 * File: InfrastructureLayer.kt
 * Description: Markers for what's along the way that can change a trip: level crossings (with or without boom gates),
 * pedestrian crossings of the line, railway and tram bridges, tunnels, footbridges, underpasses, roads over the
 * railway, railway crossings and low clearances. Each is a small coloured blip with an icon; tap one for what it is.
 *
 * Only what's on screen is handed to the map (looked up in the bundled data's grid when the camera settles), and
 * only at zooms where it means something: crossings from street level, the rest a little closer. The map's mode chips
 * filter them (low clearances are for buses and coaches; bridges and tunnels for trains and trams).
 */

package com.ssethhyy.journey.ui.screens.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mapbox.geojson.Feature
import com.mapbox.geojson.FeatureCollection
import com.mapbox.geojson.Point
import com.mapbox.maps.RenderedQueryGeometry
import com.mapbox.maps.RenderedQueryOptions
import com.mapbox.maps.Style
import com.mapbox.maps.ViewAnnotationAnchor
import com.mapbox.maps.extension.compose.MapEffect
import com.mapbox.maps.extension.compose.annotation.ViewAnnotation
import com.mapbox.maps.extension.style.expressions.dsl.generated.interpolate
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.generated.symbolLayer
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.generated.geoJsonSource
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.mapbox.maps.plugin.gestures.OnMapClickListener
import com.mapbox.maps.plugin.gestures.gestures
import com.mapbox.maps.viewannotation.annotationAnchor
import com.mapbox.maps.viewannotation.geometry
import com.mapbox.maps.toCameraOptions
import com.mapbox.maps.viewannotation.viewAnnotationOptions
import com.ssethhyy.journey.R
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.infra.InfraFeature
import com.ssethhyy.journey.data.infra.InfraIndex
import com.ssethhyy.journey.data.infra.InfraKind
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.repository.AppSettings
import kotlinx.coroutines.awaitCancellation

private const val SOURCE = "journey-infra-source"
private const val LAYER = "journey-infra-layer"

/** The zoom a kind of feature first shows at. */
internal fun infraMinZoom(kind: InfraKind): Double = when (kind) {
    InfraKind.LEVEL_CROSSING -> 12.5
    InfraKind.PEDESTRIAN_CROSSING, InfraKind.RAIL_CROSSING, InfraKind.TUNNEL -> 13.5
    InfraKind.LOW_CLEARANCE -> 13.5
    else -> 14.5
}

/** Which features to show for the map's view. Pure, so it can be tested. */
object InfraSelection {
    /** Features of one group closer than this are the same place (a road crossing and the footpaths either side). */
    const val SAME_PLACE_M = 70.0

    fun visible(
        index: InfraIndex,
        south: Double,
        west: Double,
        north: Double,
        east: Double,
        zoom: Double,
        modes: Set<TransportMode>,
        hidden: Set<com.ssethhyy.journey.data.infra.InfraGroup> = emptySet(),
        limit: Int = 700,
    ): List<InfraFeature> {
        val candidates = index.inBox(south, west, north, east)
            .filter { zoom >= infraMinZoom(it.kind) && it.kind.modes.any(modes::contains) && com.ssethhyy.journey.data.infra.InfraGroup.of(it.kind) !in hidden }
        return dedupe(candidates).take(limit)
    }

    /**
     * One marker per place: a feature of the same group within [SAME_PLACE_M] of one already kept is dropped, keeping
     * the most telling one (a road level crossing over the pedestrian crossings beside it, gated over ungated).
     */
    fun dedupe(features: List<InfraFeature>): List<InfraFeature> {
        val priority = compareBy<InfraFeature>(
            { it.kind != InfraKind.LEVEL_CROSSING },
            { !it.hasGates },
            { it.name.isBlank() },
        )
        val cell = SAME_PLACE_M / 111_000.0
        val kept = HashMap<Pair<Int, Int>, MutableList<InfraFeature>>()
        val out = ArrayList<InfraFeature>()
        for (f in features.sortedWith(priority)) {
            val ci = kotlin.math.floor(f.latitude / cell).toInt()
            val cj = kotlin.math.floor(f.longitude / cell).toInt()
            val group = com.ssethhyy.journey.data.infra.InfraGroup.of(f.kind)
            val clash = (ci - 1..ci + 1).any { i ->
                (cj - 2..cj + 2).any { j ->
                    kept[i to j]?.any {
                        com.ssethhyy.journey.data.infra.InfraGroup.of(it.kind) == group &&
                            com.ssethhyy.journey.utils.GeoUtils.haversineMeters(it.latitude, it.longitude, f.latitude, f.longitude) < SAME_PLACE_M
                    } == true
                }
            }
            if (!clash) {
                kept.getOrPut(ci to cj) { mutableListOf() } += f
                out += f
            }
        }
        return out
    }
}

private fun iconId(kind: InfraKind, gated: Boolean) = "journey-infra-${kind.name.lowercase()}${if (gated) "-gated" else ""}"

private fun colourOf(kind: InfraKind, gated: Boolean): Int = when (kind) {
    InfraKind.LEVEL_CROSSING -> if (gated) 0xFFD32F2F.toInt() else 0xFFE65100.toInt()
    InfraKind.PEDESTRIAN_CROSSING -> if (gated) 0xFFC62828.toInt() else 0xFFF9A825.toInt()
    InfraKind.RAIL_CROSSING -> 0xFF6A1B9A.toInt()
    InfraKind.RAIL_BRIDGE, InfraKind.TRAM_BRIDGE -> 0xFF455A64.toInt()
    InfraKind.TUNNEL -> 0xFF5D4037.toInt()
    InfraKind.FOOTBRIDGE -> 0xFF2E7D32.toInt()
    InfraKind.UNDERPASS -> 0xFF00796B.toInt()
    InfraKind.ROAD_BRIDGE -> 0xFF546E7A.toInt()
    InfraKind.LOW_CLEARANCE -> 0xFFEF6C00.toInt()
}

private fun drawableOf(kind: InfraKind): Int = when (kind) {
    InfraKind.LEVEL_CROSSING -> R.drawable.ic_infra_level_crossing
    InfraKind.PEDESTRIAN_CROSSING -> R.drawable.rounded_directions_walk_24px
    InfraKind.RAIL_CROSSING -> R.drawable.ic_infra_rail_crossing
    InfraKind.RAIL_BRIDGE, InfraKind.TRAM_BRIDGE -> R.drawable.ic_infra_bridge
    InfraKind.TUNNEL -> R.drawable.ic_infra_tunnel
    InfraKind.FOOTBRIDGE -> R.drawable.rounded_stairs_24px
    InfraKind.UNDERPASS -> R.drawable.ic_infra_underpass
    InfraKind.ROAD_BRIDGE -> R.drawable.rounded_directions_car_24px
    InfraKind.LOW_CLEARANCE -> R.drawable.ic_infra_low_clearance
}

/** A blip: a coloured circle with a white ring and the kind's icon. */
private fun blip(context: Context, kind: InfraKind, gated: Boolean): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (30 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = size / 2f
    paint.color = 0x33000000
    canvas.drawCircle(r, r + density, r - density, paint)
    paint.color = android.graphics.Color.WHITE
    canvas.drawCircle(r, r, r - 1.5f * density, paint)
    paint.color = colourOf(kind, gated)
    canvas.drawCircle(r, r, r - 3.5f * density, paint)
    ContextCompat.getDrawable(context, drawableOf(kind))?.mutate()?.let { icon ->
        icon.setTint(android.graphics.Color.WHITE)
        val inset = (8.5f * density).toInt()
        icon.setBounds(inset, inset, size - inset, size - inset)
        icon.draw(canvas)
    }
    return bitmap
}

private fun addImages(style: Style, context: Context) {
    InfraKind.entries.forEach { kind ->
        listOf(false, true).forEach { gated ->
            val id = iconId(kind, gated)
            if (!style.hasStyleImage(id)) style.addImage(id, blip(context, kind, gated))
        }
    }
}

@Composable
internal fun InfrastructureLayer(modes: Set<TransportMode>) {
    val container = LocalContext.current.appContainer
    val settings by container.settingsRepository.settings.collectAsState(initial = AppSettings())
    val hiddenGroups = buildSet {
        if (!settings.mapInfraCrossings) add(com.ssethhyy.journey.data.infra.InfraGroup.CROSSINGS)
        if (!settings.mapInfraBridges) add(com.ssethhyy.journey.data.infra.InfraGroup.BRIDGES)
        if (!settings.mapInfraWalkways) add(com.ssethhyy.journey.data.infra.InfraGroup.WALKWAYS)
        if (!settings.mapInfraClearances) add(com.ssethhyy.journey.data.infra.InfraGroup.CLEARANCES)
    }
    if (!settings.mapInfrastructure || hiddenGroups.size == com.ssethhyy.journey.data.infra.InfraGroup.entries.size) {
        MapEffect(Unit) { mapView -> mapView.mapboxMap.style?.let(::removeInfraLayer) }
        return
    }
    val index by produceState<InfraIndex?>(null) { value = container.infrastructure.index() }
    var selected by remember { mutableStateOf<InfraFeature?>(null) }
    val shown = remember { mutableStateOf<List<InfraFeature>>(emptyList()) }
    val idx = index ?: return

    // Keyed on the mode chips too, so changing them shows what they now include.
    MapEffect(idx, modes, hiddenGroups) { mapView ->
        selected = null
        val map = mapView.mapboxMap
        val style = map.awaitStyle()
        removeInfraLayer(style)
        addImages(style, mapView.context)
        style.addSource(geoJsonSource(SOURCE) { featureCollection(FeatureCollection.fromFeatures(emptyList())) })
        style.addLayer(
            symbolLayer(LAYER, SOURCE) {
                iconImage(Expression.get("icon"))
                iconSize(
                    interpolate {
                        linear()
                        zoom()
                        stop { literal(12.5); literal(0.55) }
                        stop { literal(15.0); literal(0.8) }
                        stop { literal(18.0); literal(1.0) }
                    },
                )
                iconAllowOverlap(true)
                iconIgnorePlacement(true)
                symbolSortKey(Expression.get("rank"))
                iconEmissiveStrength(1.0)
                slot("top")
            },
        )

        fun refresh() {
            val bounds = map.coordinateBoundsForCamera(map.cameraState.toCameraOptions())
            val features = InfraSelection.visible(idx, bounds.south(), bounds.west(), bounds.north(), bounds.east(), map.cameraState.zoom, modes, hiddenGroups)
            shown.value = features
            val collection = FeatureCollection.fromFeatures(
                features.mapIndexed { i, f ->
                    Feature.fromGeometry(Point.fromLngLat(f.longitude, f.latitude)).apply {
                        addStringProperty("icon", iconId(f.kind, f.hasGates))
                        addNumberProperty("i", i)
                        addNumberProperty("rank", if (f.kind.crossesRailAtGrade) 0 else 1)
                    }
                },
            )
            style.getSourceAs<GeoJsonSource>(SOURCE)?.featureCollection(collection)
        }
        refresh()
        val idle = map.subscribeMapIdle { refresh() }
        val click = OnMapClickListener { point ->
            val screen = map.pixelForCoordinate(point)
            map.queryRenderedFeatures(RenderedQueryGeometry(screen), RenderedQueryOptions(listOf(LAYER), null)) { result ->
                val i = result.value?.firstOrNull()?.queriedFeature?.feature?.getNumberProperty("i")?.toInt()
                selected = i?.let { shown.value.getOrNull(it) }
            }
            false
        }
        mapView.gestures.addOnMapClickListener(click)
        try {
            awaitCancellation()
        } finally {
            idle.cancel()
            mapView.gestures.removeOnMapClickListener(click)
            mapView.mapboxMap.style?.let(::removeInfraLayer)
        }
    }

    selected?.let { feature ->
        ViewAnnotation(
            options = viewAnnotationOptions {
                geometry(Point.fromLngLat(feature.longitude, feature.latitude))
                allowOverlap(true)
                annotationAnchor { anchor(ViewAnnotationAnchor.BOTTOM); offsetY(18.0) }
            },
        ) {
            InfraCallout(feature)
        }
    }
}

@Composable
private fun InfraCallout(feature: InfraFeature) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 4.dp,
        modifier = Modifier.widthIn(max = 240.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(feature.kind.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            feature.description.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun removeInfraLayer(style: Style) {
    if (style.styleLayerExists(LAYER)) style.removeStyleLayer(LAYER)
    if (style.styleSourceExists(SOURCE)) style.removeStyleSource(SOURCE)
}
