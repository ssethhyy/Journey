/*
 * Feature Module: Map
 * File: CarriagePillsLayer.kt
 * Description: A tracked service drawn as its carriages: one rounded pill per carriage, laid along the track (curves
 * and all), to scale lengthwise and drawn wide enough to stand out at any zoom without filling the screen.
 *
 * Where: the trip layer's motion model gives the distance along the line of the vehicle's live position, many times a
 * second. Settings say which part of the train that position is from (front, middle or back), so the train is laid
 * out ahead of or behind it to match. What: the consist (how many carriages, how long) comes from the live feed's
 * carriage numbers, PTV, or what usually runs (see [ConsistResolver]).
 *
 * Motion: the pills follow a critically damped spring towards the model's position, fed forward with the model's own
 * speed, so they glide at the train's speed with no lag and no jumps when a new live position corrects the model; a
 * correction too big to glide over (a new live position far away) is jumped straight to.
 */

package com.ssethhyy.journey.ui.screens.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.mapbox.geojson.Feature
import com.mapbox.geojson.FeatureCollection
import com.mapbox.geojson.LineString
import com.mapbox.geojson.Point
import com.mapbox.maps.Style
import com.mapbox.maps.extension.compose.MapEffect
import com.mapbox.maps.extension.style.expressions.dsl.generated.interpolate
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.generated.circleLayer
import com.mapbox.maps.extension.style.layers.generated.lineLayer
import com.mapbox.maps.extension.style.layers.properties.generated.LineCap
import com.mapbox.maps.extension.style.layers.properties.generated.LineJoin
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.generated.geoJsonSource
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.live.Consist
import com.ssethhyy.journey.data.live.ConsistResolver
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.model.VehicleInfo
import com.ssethhyy.journey.data.repository.AppSettings
import com.ssethhyy.journey.ui.theme.color
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow

/** Below this zoom a train is a few pixels long, so the badge is shown instead. */
const val CARRIAGES_MIN_ZOOM = 14.5

private const val SOURCE = "journey-carriages-source"
private const val CASING = "journey-carriages-casing"
private const val BODY = "journey-carriages-body"
private const val NOSE = "journey-carriages-nose"

/** The carriages' on-screen width, pixels, by zoom: about real size close in, exaggerated further out so they show. */
private val WIDTH_STOPS = listOf(13.0 to 6.0, 15.0 to 9.0, 16.0 to 11.0, 17.0 to 14.0, 18.0 to 20.0, 19.0 to 30.0, 20.0 to 52.0, 22.0 to 200.0)

/** The width at [zoom], as the map interpolates it. */
internal fun carriageWidthPx(zoom: Double): Double {
    if (zoom <= WIDTH_STOPS.first().first) return WIDTH_STOPS.first().second
    for (i in 1 until WIDTH_STOPS.size) {
        val (z1, w1) = WIDTH_STOPS[i]
        val (z0, w0) = WIDTH_STOPS[i - 1]
        if (zoom <= z1) return w0 + (w1 - w0) * (zoom - z0) / (z1 - z0)
    }
    return WIDTH_STOPS.last().second
}

/** Metres a screen pixel covers at [zoom] and [latitude] (512-pixel tiles). */
internal fun metersPerPixel(zoom: Double, latitude: Double): Double =
    40_075_016.686 * cos(Math.toRadians(latitude)) / (512.0 * 2.0.pow(zoom))

/** Where each carriage starts and ends along the line, front first. Pure, so it can be tested. */
object CarriageLayout {
    /**
     * Each carriage's (back, front) distance along the line, given the live position at [liveMeters], which is
     * [anchorFraction] of the way back from the front (0 front, 0.5 middle, 1 back), with each pill shortened by
     * [insetMeters] at both ends so the rounded ends don't overlap the next carriage.
     */
    fun spans(liveMeters: Double, consist: Consist, anchorFraction: Double, insetMeters: Double): List<Pair<Double, Double>> {
        var front = liveMeters + consist.length * anchorFraction.coerceIn(0.0, 1.0)
        return consist.carLengths.map { length ->
            val back = front - length
            val inset = insetMeters.coerceAtMost(length * 0.35)
            val span = (back + inset) to (front - inset)
            front = back - consist.gap
            span
        }
    }
}

/** A spring that follows a moving target smoothly, fed forward with the target's speed. */
internal class GlideFollower(private val omega: Double = 7.0, private val jumpMeters: Double = 350.0) {
    var position = Double.NaN
        private set
    private var velocity = 0.0
    private var lastTarget = Double.NaN
    private var targetSpeed = 0.0

    fun step(target: Double, dt: Double): Double {
        if (position.isNaN() || abs(target - position) > jumpMeters || dt <= 0.0) {
            position = target
            velocity = 0.0
            lastTarget = target
            targetSpeed = 0.0
            return position
        }
        val dtc = dt.coerceAtMost(0.1)
        if (!lastTarget.isNaN()) targetSpeed += 0.25 * ((target - lastTarget) / dtc - targetSpeed)
        lastTarget = target
        // Critically damped towards the target, on top of moving at its speed.
        val error = target - position
        val accel = omega * omega * error - 2 * omega * (velocity - targetSpeed)
        velocity += accel * dtc
        position += velocity * dtc
        return position
    }
}

/**
 * Draws the carriages while [enabled] (and Settings have them on, and the map is close enough), returning whether
 * they're shown so the trip layer can hide its badge.
 */
@Composable
internal fun CarriagePillsLayer(
    enabled: Boolean,
    mode: TransportMode,
    path: PathModel?,
    liveMeters: State<Double?>,
    zoom: Double,
    feedLabel: String?,
    vehicle: VehicleInfo?,
): Boolean {
    val container = LocalContext.current.appContainer
    val settings by container.settingsRepository.settings.collectAsState(initial = AppSettings())
    val show = enabled && settings.mapCarriages && path != null && zoom >= CARRIAGES_MIN_ZOOM
    val consist = remember(settings.consistSource, mode, feedLabel, vehicle) {
        ConsistResolver.resolve(settings.consistSource, mode, feedLabel, vehicle?.id, vehicle?.description)
    }
    val anchor by rememberUpdatedState(settings.positionAnchor.fraction)
    val currentConsist by rememberUpdatedState(consist)
    val currentPath by rememberUpdatedState(path)
    val color = mode.color.toArgb()

    MapEffect(show, color) { mapView ->
        val map = mapView.mapboxMap
        val style = map.awaitStyle()
        removeCarriageLayers(style)
        if (!show) return@MapEffect
        addCarriageLayers(style, color)
        val follower = GlideFollower()
        var lastFrame = 0L
        var lastPublish = 0L
        try {
            while (isActive) {
                withFrameNanos { now ->
                    val dt = if (lastFrame == 0L) 0.0 else (now - lastFrame) / 1e9
                    lastFrame = now
                    val target = liveMeters.value ?: return@withFrameNanos
                    val p = currentPath ?: return@withFrameNanos
                    val s = follower.step(target, dt)
                    // About 30 updates a second is smooth, and keeps the map's work down.
                    if (now - lastPublish < 33_000_000L) return@withFrameNanos
                    lastPublish = now
                    val z = map.cameraState.zoom
                    val here = p.pointAt(s)
                    val capMeters = carriageWidthPx(z) / 2 * metersPerPixel(z, here.latitude())
                    val gapMeters = max(0.6, 1.5 * metersPerPixel(z, here.latitude()))
                    val spans = CarriageLayout.spans(s, currentConsist, anchor, capMeters + gapMeters / 2)
                    val features = ArrayList<Feature>(spans.size + 1)
                    spans.forEachIndexed { i, (back, front) ->
                        features += Feature.fromGeometry(LineString.fromLngLats(sample(p, back, front))).apply {
                            addStringProperty("part", if (i == 0) "lead" else "car")
                        }
                    }
                    spans.firstOrNull()?.let { (_, front) ->
                        features += Feature.fromGeometry(p.pointAt(front)).apply { addStringProperty("part", "nose") }
                    }
                    style.getSourceAs<GeoJsonSource>(SOURCE)?.featureCollection(FeatureCollection.fromFeatures(features))
                }
            }
        } finally {
            mapView.mapboxMap.style?.let(::removeCarriageLayers)
        }
    }
    return show
}

/**
 * How far along the line from the live position the camera should aim: the train's front (from where Settings say
 * the live position is on the train) or its middle.
 */
@Composable
internal fun rememberCameraOffsetMeters(mode: TransportMode, feedLabel: String?, vehicle: VehicleInfo?): State<Double> {
    val container = LocalContext.current.appContainer
    val settings by container.settingsRepository.settings.collectAsState(initial = AppSettings())
    val consist = remember(settings.consistSource, mode, feedLabel, vehicle) {
        ConsistResolver.resolve(settings.consistSource, mode, feedLabel, vehicle?.id, vehicle?.description)
    }
    val front = consist.length * settings.positionAnchor.fraction
    val offset = when (settings.cameraAnchor) {
        com.ssethhyy.journey.data.live.CameraAnchor.FRONT -> front
        com.ssethhyy.journey.data.live.CameraAnchor.MIDDLE -> front - consist.length / 2
    }
    return rememberUpdatedState(offset)
}

/** Points along the line from [from] to [to] metres, close enough together to follow curves. */
private fun sample(path: PathModel, from: Double, to: Double): List<Point> {
    val a = from.coerceIn(0.0, path.length)
    val b = to.coerceIn(0.0, path.length)
    if (b - a < 0.5) return listOf(path.pointAt(a), path.pointAt(a + 0.5))
    val steps = ((b - a) / 3.0).toInt().coerceIn(1, 40)
    return List(steps + 1) { i -> path.pointAt(a + (b - a) * i / steps) }
}

private fun widthExpression(extra: Double): Expression = interpolate {
    linear()
    zoom()
    WIDTH_STOPS.forEach { (z, w) -> stop { literal(z); literal(w + extra) } }
}

private fun addCarriageLayers(style: Style, color: Int) {
    style.addSource(geoJsonSource(SOURCE) { featureCollection(FeatureCollection.fromFeatures(emptyList())) })
    // A dark edge so the carriages read against the line (same colour) and the map.
    style.addLayer(
        lineLayer(CASING, SOURCE) {
            filter(Expression.neq(Expression.get("part"), Expression.literal("nose")))
            lineColor(android.graphics.Color.argb(230, 20, 20, 24))
            lineWidth(widthExpression(4.0))
            lineCap(LineCap.ROUND)
            lineJoin(LineJoin.ROUND)
            lineEmissiveStrength(1.0)
            slot("top")
        },
    )
    style.addLayer(
        lineLayer(BODY, SOURCE) {
            filter(Expression.neq(Expression.get("part"), Expression.literal("nose")))
            lineColor(color)
            lineWidth(widthExpression(0.0))
            lineCap(LineCap.ROUND)
            lineJoin(LineJoin.ROUND)
            lineEmissiveStrength(1.0)
            slot("top")
        },
    )
    // The front of the train, so its direction is clear.
    style.addLayer(
        circleLayer(NOSE, SOURCE) {
            filter(Expression.eq(Expression.get("part"), Expression.literal("nose")))
            circleColor(android.graphics.Color.WHITE)
            circleRadius(
                interpolate {
                    linear()
                    zoom()
                    WIDTH_STOPS.forEach { (z, w) -> stop { literal(z); literal(w * 0.28) } }
                },
            )
            circleStrokeColor(color)
            circleStrokeWidth(1.5)
            circleEmissiveStrength(1.0)
            slot("top")
        },
    )
}

private fun removeCarriageLayers(style: Style) {
    listOf(NOSE, BODY, CASING).forEach { if (style.styleLayerExists(it)) style.removeStyleLayer(it) }
    if (style.styleSourceExists(SOURCE)) style.removeStyleSource(SOURCE)
}
