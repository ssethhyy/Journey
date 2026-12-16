/*
 * Feature Module: Map
 * File: LineVehiclesLayer.kt
 * Description: When the map is showing a line and you're zoomed in enough, every train, tram or bus on it, live, as
 * its carriages (or, with carriages turned off in Settings, the mode's icon).
 *
 * Data: Transport Victoria's GTFS Realtime feed for the line's mode, through the shared feed reader, which fetches
 * each new feed as it's published (two or three requests every 30 seconds, however many vehicles are shown, and none
 * while zoomed out, in the background or with another tab open). Each vehicle's position is dated by the feed.
 *
 * Motion: each vehicle has its own motion model (the same one that moves a tracked service): it's placed on its
 * direction's track exactly when its position was recorded, then runs on at the line's learned speed, brakes into
 * stops, waits there and pulls away, and is corrected (gently ahead, firmly behind) by every new position. Which way
 * it's going comes from the feed's bearing against the track, or for trams (no bearing) from which way it moved;
 * until that's settled it's shown where it was, without guessing. Speeds learned on the line are kept between
 * sessions, so a vehicle that has just appeared starts at the line's real speed. A smoothing spring, fed the vehicle's
 * own speed, keeps it gliding.
 *
 * Cost: positions are worked out for every vehicle, but only those on screen are drawn, in one source updated about
 * 20 to 30 times a second; nothing runs while zoomed out.
 */

package com.ssethhyy.journey.ui.screens.map

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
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
import com.mapbox.maps.extension.style.layers.generated.symbolLayer
import com.mapbox.maps.extension.style.layers.properties.generated.LineCap
import com.mapbox.maps.extension.style.layers.properties.generated.LineJoin
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.generated.geoJsonSource
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.mapbox.maps.toCameraOptions
import com.ssethhyy.journey.AppContainer
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.crowding.CrowdingFeed
import com.ssethhyy.journey.data.live.ConsistResolver
import com.ssethhyy.journey.data.live.FeedSnapshot
import com.ssethhyy.journey.data.live.LineDirection
import com.ssethhyy.journey.data.live.LineRouteMatch
import com.ssethhyy.journey.data.live.LineSpeedStore
import com.ssethhyy.journey.data.live.LiveFixRules
import com.ssethhyy.journey.data.model.Route
import com.ssethhyy.journey.data.model.RouteLine
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.repository.AppSettings
import com.ssethhyy.journey.ui.components.pictogramRes
import com.ssethhyy.journey.ui.theme.color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.time.Instant

private const val SOURCE = "journey-line-vehicles-source"
private const val CASING = "journey-line-vehicles-casing"
private const val BODY = "journey-line-vehicles-body"
private const val NOSE = "journey-line-vehicles-nose"
private const val ICONS = "journey-line-vehicles-icons"

/** One direction of the line: its track, its stops, and how vehicles move on it. */
internal class LineDirectionTrack(val directionId: Int, val geometry: RouteGeometry, val profile: MotionProfile)

/** A vehicle on the line. */
internal class LineVehicle(val key: String) {
    var direction: Int = -1
    /** Settled from its bearing or its movement; until then it's shown where it was, not moved on. */
    var certain = false
    var tracker: LiveTracker? = null
    var lastMeters = 0.0
    var lastFixSec = 0L
    var label: String? = null
    var missed = 0
    val glide = GlideFollower()
    private var consistKey: Pair<String?, com.ssethhyy.journey.data.live.ConsistSource>? = null
    private var consist: com.ssethhyy.journey.data.live.Consist? = null

    /** Its carriages, worked out again only when its label or the setting changes. */
    fun consistFor(source: com.ssethhyy.journey.data.live.ConsistSource, mode: TransportMode): com.ssethhyy.journey.data.live.Consist {
        val key = label to source
        if (key != consistKey || consist == null) {
            consist = ConsistResolver.resolve(source, mode, label, null, null)
            consistKey = key
        }
        return consist!!
    }
}

/** Every live vehicle on one line, kept up to date from the feed. Used on the main thread only. */
internal class LineVehicleBoard(private val container: AppContainer, val route: Route) {
    var tracks: List<LineDirectionTrack> = emptyList()
        private set
    val vehicles = LinkedHashMap<String, LineVehicle>()
    private val speeds: LineSpeedStore get() = container.lineSpeeds

    /** Builds each direction's track from its stops in order and the line's shape (off the main thread). */
    suspend fun load() {
        if (tracks.isNotEmpty()) return
        val ptv = container.ptvRepository
        val details = runCatching { ptv.routeDetails(route.id) }.getOrNull() ?: return
        val base = motionProfileFor(route.mode)
        tracks = withContext(Dispatchers.Default) {
            details.directions.mapNotNull { dir ->
                val stops = runCatching { ptv.stopsOnRoute(route.id, route.mode, dir.id) }.getOrNull().orEmpty()
                    .filter { it.latitude != 0.0 || it.longitude != 0.0 }
                if (stops.size < 2) return@mapNotNull null
                val stopPoints = stops.map { it.latitude to it.longitude }
                val shapes = details.geopaths[dir.id].orEmpty().ifEmpty { details.geopaths.values.flatten() }
                val line = RouteLine.forStops(stopPoints, shapes).map { (lat, lon) -> Point.fromLngLat(lon, lat) }
                val learned = speeds.speed(LineSpeedStore.key(route.mode.routeType, route.id, dir.id))
                val profile = learned?.let {
                    MotionProfile(it.coerceIn(base.minCruise, base.maxCruise), base.minCruise, base.maxCruise, base.accel, base.brake, base.platformOverrun, base.dwellS)
                } ?: base
                buildRoute(line, stopPoints, profile)?.let { LineDirectionTrack(dir.id, it, profile) }
            }
        }
    }

    /** A new feed: places, adds and drops this line's vehicles. */
    fun onSnapshot(snapshot: FeedSnapshot, now: Instant = Instant.now()) {
        val tracks = tracks.takeIf { it.isNotEmpty() } ?: return
        val seen = HashSet<String>()
        for (rt in snapshot.vehicles) {
            if (!LineRouteMatch.matches(rt.routeId, route.gtfsId, route.number)) continue
            val lat = rt.latitude ?: continue
            val lon = rt.longitude ?: continue
            val ts = rt.timestampSec ?: continue
            if (ts < now.epochSecond - LiveFixRules.MAX_AGE_SECONDS) continue
            val key = LineRouteMatch.vehicleKey(rt) ?: continue
            // Where it is on each direction's track; it has to be on the line.
            val projections = tracks.map { t -> t.geometry.path.project(lat, lon)?.takeIf { it.offsetM <= ON_LINE_M } }
            if (projections.all { it == null }) continue
            seen += key
            val v = vehicles.getOrPut(key) { LineVehicle(key) }
            v.missed = 0
            rt.label?.let { v.label = it }
            if (ts == v.lastFixSec) continue

            // Which way it's going.
            val headings = tracks.mapIndexed { i, t -> projections[i]?.let { t.geometry.path.headingAt(it.s) } }
            val byBearing = LineDirection.byBearing(rt.bearing?.toDouble(), headings)
            val previous = v.direction
            when {
                byBearing != null -> {
                    v.direction = byBearing
                    v.certain = true
                }
                v.direction in tracks.indices && projections[v.direction] != null && v.lastFixSec > 0 -> {
                    when (LineDirection.movedForward(v.lastMeters, projections[v.direction]!!.s)) {
                        true -> v.certain = true
                        false -> {
                            // Going the other way: the other direction's track, if it's on it.
                            val other = tracks.indices.firstOrNull { it != v.direction && projections[it] != null }
                            if (other != null) {
                                v.direction = other
                                v.certain = true
                            }
                        }
                        null -> Unit
                    }
                }
                else -> {
                    v.direction = projections.withIndex().filter { it.value != null }.minBy { it.value!!.offsetM }.index
                    v.certain = false
                }
            }
            val track = tracks[v.direction]
            val s = projections[v.direction]?.s ?: continue

            // Learn the line's running speed from moving stretches.
            if (v.certain && previous == v.direction && v.lastFixSec > 0) {
                speeds.observe(
                    LineSpeedStore.key(route.mode.routeType, route.id, track.directionId),
                    meters = s - v.lastMeters, seconds = (ts - v.lastFixSec).toDouble(),
                    minMs = track.profile.minCruise, maxMs = track.profile.maxCruise,
                )
            }

            if (v.certain) {
                if (v.tracker == null || previous != v.direction) {
                    val length = ConsistResolver.resolve(com.ssethhyy.journey.data.live.ConsistSource.AUTO, route.mode, v.label, null, null).length
                    v.tracker = LiveTracker(track.profile, length).also { it.setRoute(track.geometry) }
                }
                v.tracker?.onFix(lat, lon, modelNowSeconds(), motionModelAgeSeconds(Instant.ofEpochSecond(ts)))
            }
            v.lastMeters = s
            v.lastFixSec = ts
        }
        // Gone from the feed (finished, or off the network) for two feeds in a row, or too old: take it off.
        val cutoff = now.epochSecond - LiveFixRules.MAX_AGE_SECONDS
        vehicles.values.removeAll { v ->
            if (v.key !in seen) v.missed++
            v.missed >= 2 || v.lastFixSec < cutoff
        }
    }

    /** Where vehicle [v] is now, metres along its track. */
    fun metersNow(v: LineVehicle, nowSec: Double): Double {
        val tracker = v.tracker ?: return v.lastMeters
        tracker.update(nowSec)
        return tracker.distanceAlongPath() ?: v.lastMeters
    }

    companion object {
        const val ON_LINE_M = 200.0
    }
}

/** The feed for a mode. */
private fun feedOf(mode: TransportMode) = CrowdingFeed.forMode(mode)

/** The mode's pictogram as a map image. */
private fun iconBitmap(context: android.content.Context, mode: TransportMode): Bitmap {
    val size = (34 * context.resources.displayMetrics.density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    ContextCompat.getDrawable(context, mode.pictogramRes)?.let {
        it.setBounds(0, 0, size, size)
        it.draw(Canvas(bitmap))
    }
    return bitmap
}

/**
 * The live vehicles on [route], while [active] (the map is on screen), Settings have them on for its mode, and the map
 * is zoomed in to at least the Settings zoom.
 */
@Composable
internal fun LineVehiclesLayer(route: Route, active: Boolean) {
    val container = LocalContext.current.appContainer
    val settings by container.settingsRepository.settings.collectAsState(initial = AppSettings())
    val enabled = active && settings.lineVehicles && route.mode in settings.lineVehicleModes
    if (!enabled) {
        MapEffect(Unit) { mapView -> mapView.mapboxMap.style?.let(::removeLineVehicleLayers) }
        return
    }
    val board = remember(route.id) { LineVehicleBoard(container, route) }
    var wanted by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val minZoom by rememberUpdatedState(settings.lineVehiclesZoom.toDouble())
    val pills by rememberUpdatedState(settings.mapCarriages)
    val anchor by rememberUpdatedState(settings.positionAnchor.fraction)
    val consistSource by rememberUpdatedState(settings.consistSource)

    LaunchedEffect(board) { board.load() }
    // The feed only while zoomed in far enough (or nearly), and the app is in front.
    LaunchedEffect(board) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { wanted }.collectLatest { on ->
                if (on) container.crowdingRepository.feeds.watch(feedOf(route.mode)).collect { board.onSnapshot(it) }
            }
        }
    }
    LaunchedEffect(board) {
        // Keep what was learned for next time.
        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) { container.lineSpeeds.save(force = true) }
        }
    }

    val color = route.mode.color.toArgb()
    MapEffect(route.id, color) { mapView ->
        val map = mapView.mapboxMap
        val style = map.awaitStyle()
        removeLineVehicleLayers(style)
        addLineVehicleLayers(style, color, mapView.context, route.mode)
        var lastFrame = 0L
        var lastPublish = 0L
        var cleared = true
        try {
            while (isActive) {
                withFrameNanos { frame ->
                    val dt = if (lastFrame == 0L) 0.0 else (frame - lastFrame) / 1e9
                    lastFrame = frame
                    val zoom = map.cameraState.zoom
                    wanted = zoom >= minZoom - 1.0
                    val show = zoom >= minZoom && board.tracks.isNotEmpty()
                    if (!show) {
                        if (!cleared) {
                            style.getSourceAs<GeoJsonSource>(SOURCE)?.featureCollection(FeatureCollection.fromFeatures(emptyList()))
                            cleared = true
                        }
                        return@withFrameNanos
                    }
                    val nowSec = modelNowSeconds()
                    // Every vehicle moves on each frame, drawn or not, so none jumps when it comes on screen.
                    val placed = board.vehicles.values.mapNotNull { v ->
                        val track = board.tracks.getOrNull(v.direction) ?: return@mapNotNull null
                        Triple(v, track, v.glide.step(board.metersNow(v, nowSec), dt))
                    }
                    val every = if (placed.size > 15) 50_000_000L else 33_000_000L
                    if (frame - lastPublish < every) return@withFrameNanos
                    lastPublish = frame
                    val bounds = map.coordinateBoundsForCamera(map.cameraState.toCameraOptions())
                    val padLat = (bounds.north() - bounds.south()) * 0.15
                    val padLon = (bounds.east() - bounds.west()) * 0.15
                    val features = ArrayList<Feature>()
                    for ((v, track, s) in placed) {
                        val path = track.geometry.path
                        val here = path.pointAt(s)
                        if (here.latitude() !in (bounds.south() - padLat)..(bounds.north() + padLat) ||
                            here.longitude() !in (bounds.west() - padLon)..(bounds.east() + padLon)
                        ) continue
                        if (pills && v.certain) {
                            val consist = v.consistFor(consistSource, route.mode)
                            val capMeters = carriageWidthPx(zoom) / 2 * metersPerPixel(zoom, here.latitude())
                            val gapMeters = maxOf(0.6, 1.5 * metersPerPixel(zoom, here.latitude()))
                            val spans = CarriageLayout.spans(s, consist, anchor, capMeters + gapMeters / 2)
                            spans.forEachIndexed { i, (back, front) ->
                                features += Feature.fromGeometry(LineString.fromLngLats(samplePath(path, back, front))).apply {
                                    addStringProperty("part", if (i == 0) "lead" else "car")
                                }
                            }
                            spans.firstOrNull()?.let { (_, front) -> features += Feature.fromGeometry(path.pointAt(front)).apply { addStringProperty("part", "nose") } }
                        } else {
                            features += Feature.fromGeometry(here).apply { addStringProperty("part", "icon") }
                        }
                    }
                    style.getSourceAs<GeoJsonSource>(SOURCE)?.featureCollection(FeatureCollection.fromFeatures(features))
                    cleared = false
                }
            }
        } finally {
            mapView.mapboxMap.style?.let(::removeLineVehicleLayers)
        }
    }
}

/** Points along [path] from [from] to [to] metres, close enough together to follow curves. */
private fun samplePath(path: PathModel, from: Double, to: Double): List<Point> {
    val a = from.coerceIn(0.0, path.length)
    val b = to.coerceIn(0.0, path.length)
    if (b - a < 0.5) return listOf(path.pointAt(a), path.pointAt(a + 0.5))
    val steps = ((b - a) / 4.0).toInt().coerceIn(1, 30)
    return List(steps + 1) { i -> path.pointAt(a + (b - a) * i / steps) }
}

private fun widthByZoom(extra: Double): Expression = interpolate {
    linear()
    zoom()
    listOf(13.0 to 6.0, 15.0 to 9.0, 16.0 to 11.0, 17.0 to 14.0, 18.0 to 20.0, 19.0 to 30.0, 20.0 to 52.0, 22.0 to 200.0)
        .forEach { (z, w) -> stop { literal(z); literal(w + extra) } }
}

private fun iconId(mode: TransportMode) = "journey-line-vehicle-${mode.name.lowercase()}"

private fun addLineVehicleLayers(style: Style, color: Int, context: android.content.Context, mode: TransportMode) {
    if (!style.hasStyleImage(iconId(mode))) style.addImage(iconId(mode), iconBitmap(context, mode))
    style.addSource(geoJsonSource(SOURCE) { featureCollection(FeatureCollection.fromFeatures(emptyList())) })
    val pill = Expression.any(Expression.eq(Expression.get("part"), Expression.literal("car")), Expression.eq(Expression.get("part"), Expression.literal("lead")))
    style.addLayer(
        lineLayer(CASING, SOURCE) {
            filter(pill)
            lineColor(android.graphics.Color.argb(230, 20, 20, 24))
            lineWidth(widthByZoom(4.0))
            lineCap(LineCap.ROUND)
            lineJoin(LineJoin.ROUND)
            lineEmissiveStrength(1.0)
            slot("top")
        },
    )
    style.addLayer(
        lineLayer(BODY, SOURCE) {
            filter(pill)
            lineColor(color)
            lineWidth(widthByZoom(0.0))
            lineCap(LineCap.ROUND)
            lineJoin(LineJoin.ROUND)
            lineEmissiveStrength(1.0)
            slot("top")
        },
    )
    style.addLayer(
        circleLayer(NOSE, SOURCE) {
            filter(Expression.eq(Expression.get("part"), Expression.literal("nose")))
            circleColor(android.graphics.Color.WHITE)
            circleRadius(
                interpolate {
                    linear()
                    zoom()
                    stop { literal(13.0); literal(1.7) }
                    stop { literal(17.0); literal(3.9) }
                    stop { literal(20.0); literal(14.5) }
                },
            )
            circleStrokeColor(color)
            circleStrokeWidth(1.5)
            circleEmissiveStrength(1.0)
            slot("top")
        },
    )
    style.addLayer(
        symbolLayer(ICONS, SOURCE) {
            filter(Expression.eq(Expression.get("part"), Expression.literal("icon")))
            iconImage(iconId(mode))
            iconSize(
                interpolate {
                    linear()
                    zoom()
                    stop { literal(11.0); literal(0.6) }
                    stop { literal(15.0); literal(0.85) }
                    stop { literal(18.0); literal(1.0) }
                },
            )
            iconAllowOverlap(true)
            iconIgnorePlacement(true)
            iconEmissiveStrength(1.0)
            slot("top")
        },
    )
}

private fun removeLineVehicleLayers(style: Style) {
    listOf(ICONS, NOSE, BODY, CASING).forEach { if (style.styleLayerExists(it)) style.removeStyleLayer(it) }
    if (style.styleSourceExists(SOURCE)) style.removeStyleSource(SOURCE)
}
