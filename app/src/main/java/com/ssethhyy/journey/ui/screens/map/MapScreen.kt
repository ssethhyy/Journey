/*
 * Feature Module: Map
 * File: MapScreen.kt
 * Description: Full-screen, edge-to-edge Mapbox map showing stops for every mode with
 *              a floating stop preview, a journey panel, and a trip-stops mode.
 *
 * Overlays
 * --------
 * At most one context overlay is active:
 *   NEARBY  – the floating nearby-stops drawer (default)
 *   JOURNEY – a planned journey's legs
 *   TRIP    – a single run's stop dots (+ vehicle when 3D is on)
 * A tapped stop preview takes over from all of them.
 */

package com.ssethhyy.journey.ui.screens.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.gson.JsonPrimitive
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.EdgeInsets
import com.mapbox.maps.extension.compose.ComposeMapInitOptions
import com.mapbox.maps.extension.compose.MapEffect
import com.mapbox.maps.extension.compose.MapboxMap
import com.mapbox.maps.extension.compose.animation.viewport.rememberMapViewportState
import com.mapbox.maps.extension.compose.annotation.generated.CircleAnnotationGroup
import com.mapbox.maps.extension.compose.annotation.generated.CircleAnnotationGroupInteractionsState
import com.mapbox.maps.extension.compose.annotation.generated.CircleAnnotationGroupState
import com.mapbox.maps.extension.compose.style.BooleanValue
import com.mapbox.maps.extension.compose.style.standard.LightPresetValue
import com.mapbox.maps.extension.compose.style.standard.MapboxStandardStyle
import com.mapbox.maps.plugin.PuckBearing
import com.mapbox.maps.plugin.animation.MapAnimationOptions
import com.mapbox.maps.plugin.annotation.generated.CircleAnnotationOptions
import com.mapbox.maps.plugin.gestures.OnMapClickListener
import com.mapbox.maps.plugin.gestures.gestures
import com.mapbox.maps.plugin.locationcomponent.createDefault2DPuck
import com.mapbox.maps.plugin.locationcomponent.location
import com.ssethhyy.journey.R
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.model.DepartureBoard
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.ui.LoadState
import com.ssethhyy.journey.ui.appViewModel
import com.ssethhyy.journey.ui.sharedAppViewModel
import com.ssethhyy.journey.ui.components.DepartureRow
import com.ssethhyy.journey.ui.components.DepartureSkeleton
import com.ssethhyy.journey.ui.components.FavouriteToggle
import com.ssethhyy.journey.ui.components.HapticIconButton
import com.ssethhyy.journey.ui.components.InlineError
import com.ssethhyy.journey.ui.components.JourneyGeometry
import com.ssethhyy.journey.ui.components.JourneyRouteLayers
import com.ssethhyy.journey.ui.components.MapControlPill
import com.ssethhyy.journey.ui.components.MessageState
import com.ssethhyy.journey.ui.components.ModeFilterRow
import com.ssethhyy.journey.ui.components.ModePictogram
import com.ssethhyy.journey.ui.components.Sym
import com.ssethhyy.journey.ui.components.TrackingBanner
import com.ssethhyy.journey.ui.components.rememberNow
import com.ssethhyy.journey.ui.navigation.currentNavigator
import com.ssethhyy.journey.ui.screens.home.ToolbarClearance
import com.ssethhyy.journey.ui.screens.nearby.NearbyViewModel
import com.ssethhyy.journey.ui.theme.color
import com.ssethhyy.journey.ui.theme.isAppInDarkTheme
import com.ssethhyy.journey.utils.HapticUtil
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.Instant

private val MELBOURNE = Point.fromLngLat(144.9631, -37.8136)

/** Which context overlay the map is showing. At most one is active. */
private enum class MapOverlay { NEARBY, JOURNEY, TRIP }

/** Height of the row of map control pills. */
private val ControlRowHeight = 48.dp

/** Enough stops for the Nearby panel at full screen (everything within the search radius in the city). */
const val NEARBY_MAX_STOPS = 100

/** How long a live position can be missing before the map stops following it (live data comes every 10 seconds). */
private const val LIVE_GAP_MS = 25_000L

@OptIn(FlowPreview::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MapScreen(isActive: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val container = context.appContainer
    val vm = appViewModel { MapViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val navigator = currentNavigator
    val view = LocalView.current
    val darkTheme = isAppInDarkTheme(state.settings.themeMode)

    val resourceToken = stringResource(R.string.mapbox_access_token)
    val token = state.settings.mapboxTokenOverride.ifBlank { resourceToken }
    val hasValidToken = token.startsWith("pk.") && container.mapRenderingEnabled

    val viewportState = rememberMapViewportState {
        setCameraOptions {
            center(MELBOURNE)
            zoom(14.0)
            pitch(0.0)
        }
    }

    // ---- External requests -----------------------------------------------------------
    val journeyRequest by container.journeyMap.collectAsStateWithLifecycle()
    val journey = remember(journeyRequest) {
        journeyRequest?.let { container.journeyRepository.journey(it.journeyId) }
    }
    val tripRequest by container.tripMap.collectAsStateWithLifecycle()
    // The journey step picked in its panel: highlighted on the map and zoomed to.
    var journeyLeg by remember(journeyRequest) { mutableStateOf<Int?>(null) }
    var tripPanelHeightPx by remember { mutableIntStateOf(0) }
    // How open the trip panel is (0 lowered, 1 open), for the tilt as it's lowered.
    var tripProgress by remember { mutableFloatStateOf(1f) }
    // The map view itself, for gesture settings that the Compose API doesn't cover.
    val mapViewRef = remember { mutableStateOf<com.mapbox.maps.MapView?>(null) }
    // The trip's points, so it can be fitted again as its panel moves.
    var tripFitPoints by remember(tripRequest) { mutableStateOf<List<Point>>(emptyList()) }
    // A trip follows its vehicle's live position by default; "Show the line" fits the line instead.
    // One state for the map's lifetime (not keyed by the trip), so the drag listener, set up once, can turn it off.
    var tripFollow by remember { mutableStateOf(true) }
    // "Show the line" focuses the map on the line (zooms snap to it) until the map is dragged.
    var tripLineFocus by remember { mutableStateOf(false) }
    LaunchedEffect(tripRequest) {
        tripFollow = true
        tripLineFocus = false
    }
    // A stop picked on the map stays the focus (zooms snap to it) until the map is dragged.
    var stopFocus by remember { mutableStateOf(false) }
    // A finger is moving the map: the camera holds off until it lifts, so it doesn't fight the gesture.
    var mapGesture by remember { mutableStateOf(false) }
    // Whether the trip has a live position to follow. It comes from the trip layer's live marker the whole time the
    // trip is open (not just when its panel first loads), so a position that turns up later is followed too; a gap
    // in the live data has to last a while before it counts, so following doesn't drop out between updates.
    // Like tripFollow, one state for the map's lifetime, reset for each trip: the follow loop is started once, so a
    // state made fresh for each trip would leave it reading the one from before (always empty), and not following.
    var tripHasLive by remember { mutableStateOf(false) }
    // Where the trip layer draws the vehicle, many times a second; only read by the follow loop, never in composition.
    val tripVehicle = remember { mutableStateOf<Point?>(null) }
    val tripVehicleShown by remember { androidx.compose.runtime.derivedStateOf { tripVehicle.value != null } }
    LaunchedEffect(tripRequest) {
        tripHasLive = false
        tripVehicle.value = null
    }
    LaunchedEffect(tripRequest, tripVehicleShown) {
        if (tripVehicleShown) {
            tripHasLive = true
        } else if (tripHasLive) {
            kotlinx.coroutines.delay(LIVE_GAP_MS)
            tripHasLive = false
        }
    }
    val rouletteRequest by container.rouletteRequest.collectAsStateWithLifecycle()
    // A line opened from search or a stop: drawn on the map with its stops in a panel.
    val mapLine by MapLineRequests.route.collectAsStateWithLifecycle()
    var placeFullProgress by remember { mutableFloatStateOf(0f) }
    // The shown line's points, so it can be fitted again as its panel moves.
    var lineFitPoints by remember { mutableStateOf<List<Point>>(emptyList()) }
    // Until when a fly-to is under way, so re-centring doesn't cut it short.
    var flyingUntil by remember { mutableLongStateOf(0L) }

    // ---- Which overlay is active? ----------------------------------------------------
    val overlay: MapOverlay? = when {
        state.selected != null || mapLine != null -> null
        tripRequest != null -> MapOverlay.TRIP
        journey != null -> MapOverlay.JOURNEY
        else -> MapOverlay.NEARBY
    }
    val tripMode = overlay == MapOverlay.TRIP
    val journeyMode = overlay == MapOverlay.JOURNEY

    // ---- Nearby ----------------------------------------------------------------------
    val nearbyVm = sharedAppViewModel(key = "map_nearby") { NearbyViewModel(it, maxResults = NEARBY_MAX_STOPS) }
    val nearbyState by nearbyVm.state.collectAsStateWithLifecycle()
    var showNearby by rememberSaveable { mutableStateOf(true) }
    var nearbyExpanded by rememberSaveable { mutableStateOf(true) }
    var nearbyLoaded by rememberSaveable { mutableStateOf(false) }
    var nearbyProgress by remember { mutableFloatStateOf(if (nearbyExpanded) 1f else 0f) }
    var nearbyFull by rememberSaveable { mutableStateOf(false) }
    var nearbyFullProgress by remember { mutableFloatStateOf(0f) }
    var nearbyHeightPx by remember { mutableIntStateOf(0) }
    androidx.activity.compose.BackHandler(enabled = isActive && nearbyFull) { nearbyFull = false }
    val nearbyVisible = overlay == MapOverlay.NEARBY && showNearby

    // ---- Location --------------------------------------------------------------------
    var locationEnabled by remember { mutableStateOf(vm.hasLocationPermission()) }
    val locating by vm.locating.collectAsStateWithLifecycle()
    var hasCenteredOnUser by rememberSaveable { mutableStateOf(false) }
    var followingUser by remember { mutableStateOf(false) }
    // Where the map's location puck is, updated as you move; followed after "My location" until the map is dragged.
    val puckPoint = remember { mutableStateOf<Point?>(null) }

    // ---- Layout measurements ---------------------------------------------------------
    val density = LocalDensity.current
    var previewHeightPx by remember { mutableIntStateOf(0) }
    var journeyPanelHeightPx by remember { mutableIntStateOf(0) }
    var visiblePadding by remember { mutableStateOf(EdgeInsets(0.0, 0.0, 0.0, 0.0)) }

    val journeyPanelVisible = journeyMode
    val previewClearance: androidx.compose.ui.unit.Dp = when {
        state.selected != null || mapLine != null -> with(density) { previewHeightPx.toDp() } + 4.dp
        tripMode -> with(density) { tripPanelHeightPx.toDp() } + 4.dp
        journeyPanelVisible -> with(density) { journeyPanelHeightPx.toDp() } + 4.dp
        nearbyVisible -> with(density) { nearbyHeightPx.toDp() } + 4.dp
        else -> 0.dp
    }

    // ---- Roulette --------------------------------------------------------------------
    val rouletteVm = appViewModel(key = "stop_roulette") { StopRouletteViewModel(it) }
    val roulette by rouletteVm.state.collectAsStateWithLifecycle()
    val controlsVisible = (roulette is RouletteState.Idle || state.selected == null) &&
        !(nearbyVisible && nearbyFullProgress > 0.6f) && (placeFullProgress <= 0.6f || (state.selected == null && mapLine == null && !journeyMode && !tripMode))
    val controlsClearance: androidx.compose.ui.unit.Dp = if (controlsVisible) ControlRowHeight + 8.dp else 0.dp

    val statusTopPx = WindowInsets.statusBars.getTop(density)
    val navBottomPx = WindowInsets.navigationBars.getBottom(density)
    val bottomCoveredPx = navBottomPx + with(density) {
        (ToolbarClearance + previewClearance + controlsClearance).toPx()
    }
    val topCoveredPx = statusTopPx + with(density) { 72.dp.toPx() }
    val windowHeightPx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDouble()

    /**
     * Padding for fitting a line or a trip into the uncovered map. A tall panel can leave too thin a strip for Mapbox
     * to fit anything into (it then gives no camera at all), so the bottom never covers more than leaves a third of
     * the screen for the fit.
     */
    fun fitPadding(): EdgeInsets {
        val top = topCoveredPx + 24.0
        val bottom = (bottomCoveredPx + 24.0).coerceAtMost((windowHeightPx * 0.67 - top).coerceAtLeast(0.0))
        return EdgeInsets(top, 48.0, bottom, 48.0)
    }

    /** The camera that fits [points] into the uncovered map, or into the whole map if that's too small. */
    suspend fun fitCamera(points: List<Point>): CameraOptions? =
        viewportState.cameraForCoordinates(points, CameraOptions.Builder().build(), fitPadding(), 16.0, null).takeIf { it.center != null }
            ?: viewportState.cameraForCoordinates(points, CameraOptions.Builder().build(), EdgeInsets(48.0, 48.0, 48.0, 48.0), 16.0, null).takeIf { it.center != null }

    // ---- Camera helpers --------------------------------------------------------------
    fun flyTo(lat: Double, lon: Double, zoom: Double = 15.5) {
        flyingUntil = System.currentTimeMillis() + 1_200
        viewportState.flyTo(
            CameraOptions.Builder().center(Point.fromLngLat(lon, lat)).zoom(zoom).padding(visiblePadding).build(),
            MapAnimationOptions.mapAnimationOptions { duration(1_200) },
        )
    }

    fun centreOnUser(location: com.ssethhyy.journey.data.location.LatLng) {
        followingUser = true
        flyTo(location.latitude, location.longitude)
    }

    val rollStop = {
        rouletteVm.roll { stop ->
            vm.focusStop(stop)
            flyTo(stop.latitude, stop.longitude, 14.5)
        }
    }

    // ---- Effects ---------------------------------------------------------------------

    // Opening a journey or a trip clears whatever was on the map so its panel shows.
    LaunchedEffect(journeyRequest, tripRequest) {
        if (journeyRequest != null || tripRequest != null) {
            vm.select(null)
            rouletteVm.dismiss()
        }
    }

    // An old journey the planner no longer has can't be drawn.
    LaunchedEffect(journeyRequest, journey) {
        if (journeyRequest != null && journey == null) container.closeJourneyMap()
        if (journey != null) hasCenteredOnUser = true
    }

    // Leaving the tab clears any active trip overlay. Only on leaving: the first time the map is shown it's composed
    // while the tabs are still sliding (so not active yet), and that mustn't clear a trip that was just opened.
    var wasActive by remember { mutableStateOf(false) }
    LaunchedEffect(isActive) {
        if (wasActive && !isActive && tripRequest != null) container.closeTripMap()
        wasActive = isActive
    }

    androidx.activity.compose.BackHandler(enabled = isActive && journeyRequest != null) {
        if (journeyLeg != null) {
            journeyLeg = null
            return@BackHandler
        }
        val tab = MapOrigins.journeyTab
        MapOrigins.journeyTab = null
        container.closeJourneyMap()
        tab?.let(navigator::goToTab)
    }
    androidx.activity.compose.BackHandler(enabled = isActive && tripRequest != null) {
        container.closeTripMap()
    }

    // Permission → system switch → find the user and the stops around them.
    val enableLocation = com.ssethhyy.journey.ui.components.rememberLocationEnabler(
        onUnavailable = {
            locationEnabled = vm.hasLocationPermission()
            nearbyVm.load(force = true)
        },
    ) {
        locationEnabled = true
        vm.locateUser(
            onFailed = {
                android.widget.Toast.makeText(
                    context,
                    "Couldn't find your location. Try again outside or near a window.",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            },
        ) { centreOnUser(it) }
        nearbyVm.load(force = true)
    }

    // First time the tab is shown: load nearby, and centre on the user if permitted.
    LaunchedEffect(isActive) {
        if (isActive && !nearbyLoaded) {
            nearbyLoaded = true
            nearbyVm.load()
        }
        if (isActive && !hasCenteredOnUser && locationEnabled) {
            hasCenteredOnUser = true
            vm.locateUser { centreOnUser(it) }
        }
    }

    // Requests from search / stop details to show a stop on the map.
    LaunchedEffect(Unit) {
        container.mapFocus.filterNotNull().collect { request ->
            hasCenteredOnUser = true
            vm.focusStop(request.stop)
            flyTo(request.stop.latitude, request.stop.longitude, 16.5)
            container.consumeMapFocus(request.id)
        }
    }

    // A stop and a line share the panel: opening one closes the other.
    LaunchedEffect(mapLine) { if (mapLine != null) vm.select(null) }
    LaunchedEffect(state.selected) {
        if (state.selected != null) MapLineRequests.clear()
        stopFocus = state.selected != null
    }

    // The Stop roulette shortcut on For You.
    LaunchedEffect(rouletteRequest, isActive) {
        if (rouletteRequest != null && isActive) {
            container.clearRouletteRequest()
            rollStop()
        }
    }

    // The part of the map left uncovered, as camera padding. A tall panel would leave too thin a strip, so the bottom
    // never covers more than leaves a quarter of the screen. Read live (every frame) by the camera below.
    val liveTop = androidx.compose.runtime.rememberUpdatedState(topCoveredPx.toDouble())
    val liveBottom = androidx.compose.runtime.rememberUpdatedState(bottomCoveredPx.toDouble())
    fun followPadding(top: Double, bottom: Double) =
        EdgeInsets(top, 0.0, bottom.coerceAtMost((windowHeightPx * 0.75 - top).coerceAtLeast(0.0)), 0.0)

    // Keep visible padding up to date as panels open, close or resize, and keep what the map is showing (the stop,
    // the line, you, or just where you were looking) in the middle of the part the panel leaves uncovered.
    LaunchedEffect(bottomCoveredPx, topCoveredPx) {
        if (nearbyVisible && nearbyFullProgress > 0f) return@LaunchedEffect
        if (placeFullProgress > 0f && (state.selected != null || mapLine != null || journeyMode || tripMode)) return@LaunchedEffect
        visiblePadding = followPadding(topCoveredPx.toDouble(), bottomCoveredPx.toDouble())
        // Wait for the panel to come to rest, and for any fly-to to land.
        kotlinx.coroutines.delay(maxOf(140L, flyingUntil - System.currentTimeMillis()))
        val ease = MapAnimationOptions.mapAnimationOptions { duration(400) }
        val here = state.userLocation
        val selected = state.selected
        when {
            journeyMode -> Unit // Its panel fits it.
            tripMode && tripFollow && tripHasLive -> Unit // Moved frame by frame (below).
            tripMode && tripFitPoints.size > 1 -> {
                fitCamera(tripFitPoints)?.let { camera -> viewportState.easeTo(camera, ease) }
            }
            tripMode -> Unit
            selected != null -> Unit // Moved frame by frame (below).
            mapLine != null && lineFitPoints.size > 1 -> {
                fitCamera(lineFitPoints)?.let { camera -> viewportState.easeTo(camera, ease) }
            }
            nearbyVisible -> Unit // Moved frame by frame (below).
            followingUser && here != null -> viewportState.easeTo(
                CameraOptions.Builder().center(Point.fromLngLat(here.longitude, here.latitude)).padding(visiblePadding).build(),
                ease,
            )
            // Nothing in particular: keep the point you were looking at in the middle of what's still visible.
            else -> viewportState.easeTo(CameraOptions.Builder().padding(visiblePadding).build(), ease)
        }
    }

    // Following a trip's vehicle starts with a flight to it; the frame-by-frame camera below keeps it centred after.
    LaunchedEffect(tripRequest, tripFollow, tripHasLive, isActive) {
        if (tripRequest == null || !tripFollow || !tripHasLive || !isActive) return@LaunchedEffect
        val first = snapshotFlow { tripVehicle.value }.filterNotNull().first()
        flyingUntil = System.currentTimeMillis() + 900
        viewportState.flyTo(
            CameraOptions.Builder().center(first).zoom(15.5).padding(followPadding(liveTop.value, liveBottom.value)).build(),
            MapAnimationOptions.mapAnimationOptions { duration(900) },
        )
    }

    // ---- The camera, frame by frame ---------------------------------------------------
    // While a panel moves, the map moves with it in one motion: what it's focused on (the followed vehicle, a picked
    // stop, you, or just the spot you were looking at) stays in the middle of the part left uncovered, and lowering
    // the panel leans the map in (closer and tilted into 3D) at the same time. Raising it returns to flat at the zoom
    // you had. Lines and journeys are fitted instead, once the panel comes to rest.
    val selectedStop = state.selected
    val userHere = state.userLocation
    val driving = !(placeFullProgress > 0f && (tripMode || selectedStop != null)) && when {
        tripMode -> tripFollow && tripHasLive
        selectedStop != null -> true
        nearbyVisible -> nearbyFullProgress == 0f
        // "My location" anywhere on the map: keep you in the middle as you move.
        followingUser -> true
        else -> false
    }
    val tilt: Float = when {
        tripMode && tripFollow && tripHasLive -> 1f - tripProgress
        selectedStop == null && nearbyVisible && nearbyFullProgress == 0f -> 1f - nearbyProgress
        else -> 0f
    }.coerceIn(0f, 1f)
    val drivingState = androidx.compose.runtime.rememberUpdatedState(driving)
    val tiltState = androidx.compose.runtime.rememberUpdatedState(tilt)
    val stopPoint = androidx.compose.runtime.rememberUpdatedState(selectedStop?.let { Point.fromLngLat(it.longitude, it.latitude) })
    val userPoint = androidx.compose.runtime.rememberUpdatedState(
        userHere?.takeIf { followingUser }?.let { Point.fromLngLat(it.longitude, it.latitude) },
    )
    val tripFollowing = androidx.compose.runtime.rememberUpdatedState(tripMode && tripFollow && tripHasLive)
    val appliedTilt = remember { floatArrayOf(0f) }
    // The stop or place last centred, so moving to a different one eases over rather than jumping.
    val lastSubject = remember { arrayOfNulls<Point>(1) }
    LaunchedEffect(Unit) {
        snapshotFlow {
            val subject = when {
                // The focus flags are read directly, not through the values above (they only catch up on the next
                // frame), so a drag that ends the focus never puts the old subject back in the middle.
                tripFollowing.value -> tripVehicle.value?.takeIf { tripFollow }
                stopPoint.value != null -> stopPoint.value?.takeIf { stopFocus }
                else -> if (followingUser) puckPoint.value ?: userPoint.value else null
            }
            // A gesture ending re-emits, so what the map is focused on is put back in the middle after a pinch.
            listOf(drivingState.value && !mapGesture, subject, liveTop.value, liveBottom.value, tiltState.value, mapGesture)
        }.collectLatest { values ->
            val driveNow = values[0] as Boolean
            val subject = values[1] as Point?
            val top = values[2] as Double
            val bottom = values[3] as Double
            if (values[5] as Boolean) return@collectLatest // A finger is on the map.
            val amount = if (driveNow) values[4] as Float else 0f
            // Never cut a fly-to short: wait for it to land, then catch up with the latest (a newer change replaces this
            // one while it waits, so nothing is lost and nothing is stale).
            val wait = flyingUntil - System.currentTimeMillis()
            if (wait > 0) kotlinx.coroutines.delay(wait)
            val caughtUp = wait > 0
            val camera = viewportState.cameraState ?: return@collectLatest
            val builder = CameraOptions.Builder()
            if (driveNow) {
                builder.padding(followPadding(top, bottom))
                subject?.let(builder::center)
            }
            if (amount != appliedTilt[0]) {
                val baseZoom = camera.zoom - MapTilt.ZOOM * appliedTilt[0]
                builder.zoom(baseZoom + MapTilt.ZOOM * amount).pitch(MapTilt.PITCH * amount)
                appliedTilt[0] = amount
            } else if (!driveNow) {
                return@collectLatest
            }
            // A new stop (or your new position) eases over; a followed vehicle and a moving panel move frame by frame.
            val moved = subject != null && !tripFollowing.value && lastSubject[0]?.let {
                com.ssethhyy.journey.utils.GeoUtils.haversineMeters(it.latitude(), it.longitude(), subject.latitude(), subject.longitude()) > 1.0
            } != false
            if (driveNow) lastSubject[0] = subject
            if ((moved || caughtUp) && driveNow) {
                val ms = if (moved) 450L else 250L
                flyingUntil = System.currentTimeMillis() + ms
                viewportState.easeTo(builder.build(), MapAnimationOptions.mapAnimationOptions { duration(ms) })
            } else {
                viewportState.setCameraOptions(builder.build())
            }
        }
    }

    // ---- Snap zoom ------------------------------------------------------------------------
    // While the map is focused on something (you, the followed vehicle, the trip's line or a picked stop), a pinch
    // zooms around it, where the camera keeps it, and can't slide the map off it. Dragging the map to explore gives the
    // ordinary zoom around your fingers back, until a button focuses it again.
    val snapZoom = when {
        tripMode -> (tripFollow && tripHasLive) || (!tripFollow && tripLineFocus)
        selectedStop != null -> stopFocus
        followingUser -> true
        else -> false
    }
    val snapZoomState = androidx.compose.runtime.rememberUpdatedState(snapZoom)
    // True while a snap gesture has the fingers, so the map's own drag ending (it's cancelled) isn't read as exploring.
    val snapPinching = remember { booleanArrayOf(false) }
    val snapScope = androidx.compose.runtime.rememberCoroutineScope()
    val paddingNow = androidx.compose.runtime.rememberUpdatedState { t: Double, b: Double -> followPadding(t, b) }
    // The zoom gestures, while snap zoom is on. Mapbox zooms around the fingers (and its fixed focal point stopped the
    // first drag from panning), so they're handled here instead: a pinch zooms (and, past a small twist, rotates)
    // about the middle of the uncovered map, where the subject is kept, frame by frame as the fingers move; a double
    // tap zooms in and a two-finger tap zooms out about the same point. One-finger drags and taps still go to the map.
    // Remembered once: a new handler on a recomposition (and one comes mid-pinch) would restart it, and a restarted
    // handler waits for every finger to lift, so the rest of the gesture would be lost.
    val snapPinchModifier = remember {
        Modifier.pointerInput(Unit) {
            // The last single tap, so a second one soon after, close by, is a double tap.
            var lastTapAt = 0L
            var lastTapPos = Offset.Zero
            fun anchor(): com.mapbox.maps.ScreenCoordinate {
                val padding = paddingNow.value(liveTop.value, liveBottom.value)
                return com.mapbox.maps.ScreenCoordinate(size.width / 2.0, padding.top + (size.height - padding.top - padding.bottom) / 2.0)
            }
            fun zoomBy(amount: Double) {
                val camera = viewportState.cameraState ?: return
                flyingUntil = System.currentTimeMillis() + 300
                snapScope.launch {
                    viewportState.easeTo(
                        CameraOptions.Builder().anchor(anchor()).zoom(camera.zoom + amount).build(),
                        MapAnimationOptions.mapAnimationOptions { duration(300) },
                    )
                }
            }
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                val startedAt = first.uptimeMillis
                // A second tap: take the whole gesture, and zoom in when it lifts without having moved.
                val doubleTap = snapZoomState.value && startedAt - lastTapAt < 300 &&
                    (first.position - lastTapPos).getDistance() < slop * 4
                if (doubleTap) {
                    snapPinching[0] = true
                    first.consume()
                }
                var pinching = false
                var multi = false
                var moved = false
                var pair: Pair<androidx.compose.ui.input.pointer.PointerId, androidx.compose.ui.input.pointer.PointerId>? = null
                var lastSpan = 0f
                var lastAngle = 0f
                var firstSpan = 0f
                var twist = 0f
                var rotating = false
                var endedAt = startedAt
                do {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val down = event.changes.filter { it.pressed }
                    endedAt = event.changes.maxOf { it.uptimeMillis }
                    if (down.size >= 2) multi = true
                    if (event.changes.any { it.id == first.id && (it.position - first.position).getDistance() > slop }) moved = true
                    if (!pinching && down.size >= 2 && snapZoomState.value) {
                        pinching = true
                        snapPinching[0] = true
                    }
                    if (pinching || doubleTap) {
                        // Keep every event from the map until all fingers are up, so it never sees half a gesture.
                        event.changes.forEach { it.consume() }
                    }
                    if (pinching && down.size >= 2) {
                        val a = down[0].position
                        val b = down[1].position
                        val span = (a - b).getDistance()
                        val angle = Math.toDegrees(kotlin.math.atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()
                        val ids = down[0].id to down[1].id
                        val camera = viewportState.cameraState
                        if (firstSpan == 0f) firstSpan = span
                        if (ids == pair && camera != null && lastSpan > 0f && span > 0f) {
                            var turn = angle - lastAngle
                            if (turn > 180f) turn -= 360f
                            if (turn < -180f) turn += 360f
                            if (!rotating) {
                                twist += turn
                                if (kotlin.math.abs(twist) > 12f) rotating = true
                            }
                            val builder = CameraOptions.Builder()
                                .anchor(anchor())
                                .zoom(camera.zoom + kotlin.math.ln(span / lastSpan) / kotlin.math.ln(2f))
                            if (rotating) builder.bearing(camera.bearing - turn)
                            viewportState.setCameraOptions(builder.build())
                        }
                        // A finger swapped or added: start measuring again from here, without a jump.
                        pair = ids
                        lastSpan = span
                        lastAngle = angle
                    }
                } while (event.changes.any { it.pressed })
                // The map's drag was cancelled when the gesture was taken from it, and it may never say that drag
                // ended: let the camera go again, or it would stay paused and stop following.
                if (pinching || doubleTap) mapGesture = false
                val quick = endedAt - startedAt < 300
                when {
                    doubleTap -> {
                        lastTapAt = 0L
                        if (!moved) zoomBy(1.0)
                    }
                    // Two fingers down and up without pinching: zoom out, like the map's own two-finger tap.
                    pinching && quick && !rotating && kotlin.math.abs(lastSpan - firstSpan) < slop * 2 -> zoomBy(-1.0)
                    !multi && !moved && quick -> {
                        lastTapAt = endedAt
                        lastTapPos = first.position
                    }
                    else -> lastTapAt = 0L
                }
                snapPinching[0] = false
            }
        }
    }
    // Mapbox's own zoom taps are off while snap zoom is on, since they're handled above, and nothing pins its zoom to
    // a fixed point (that stopped a drag from moving the map).
    LaunchedEffect(snapZoom) {
        val mapView = snapshotFlow { mapViewRef.value }.filterNotNull().first()
        mapView.gestures.updateSettings {
            focalPoint = null
            pinchScrollEnabled = true
            doubleTapToZoomInEnabled = !snapZoom
            doubleTouchToZoomOutEnabled = !snapZoom
            quickZoomEnabled = !snapZoom
        }
    }

    // Following, but the live position has gone (for longer than a gap between updates): show the line until it
    // comes back, when the follow loop flies to the vehicle again.
    LaunchedEffect(tripRequest, tripHasLive) {
        if (tripRequest == null || tripHasLive || !tripFollow || tripFitPoints.size < 2) return@LaunchedEffect
        val camera = fitCamera(tripFitPoints) ?: return@LaunchedEffect
        flyingUntil = System.currentTimeMillis() + 900
        viewportState.flyTo(camera, MapAnimationOptions.mapAnimationOptions { duration(900) })
    }

    // "Show the line" (or no live position): fit the trip from your stop to the end. Dragging the map off the vehicle
    // stops following too, but leaves the map where you put it.
    LaunchedEffect(tripRequest, tripLineFocus) {
        if (tripRequest == null || tripFollow || !tripLineFocus || tripFitPoints.size < 2) return@LaunchedEffect
        // Let the follow loop's last camera move land first, or it would cut this flight short.
        kotlinx.coroutines.delay(60)
        val camera = fitCamera(tripFitPoints) ?: return@LaunchedEffect
        flyingUntil = System.currentTimeMillis() + 900
        viewportState.flyTo(camera, MapAnimationOptions.mapAnimationOptions { duration(900) })
    }

    // ---- Layout ----------------------------------------------------------------------

    BoxWithConstraints(modifier.fillMaxSize()) {
        val widthDp = maxWidth.value
        val heightDp = maxHeight.value

        // Load stops whenever the camera settles. Suppressed in trip mode: we don't want
        // the whole city's stop dots loading behind a single run.
        LaunchedEffect(viewportState, widthDp, heightDp, overlay) {
            if (overlay == MapOverlay.TRIP) return@LaunchedEffect
            snapshotFlow { viewportState.cameraState }
                .filterNotNull()
                .debounce(450)
                .collect { camera ->
                    vm.onViewportIdle(
                        Viewport(camera.center.latitude(), camera.center.longitude(), camera.zoom, widthDp, heightDp),
                    )
                }
        }

        if (hasValidToken) {
            val bottomOrnamentPadding = ToolbarClearance + previewClearance + controlsClearance
            val pivotY = with(density) {
                val full = heightDp.dp.toPx()
                ((topCoveredPx + (full - bottomCoveredPx)) / 2f / full).coerceIn(0f, 1f)
            }

            MapboxMap(
                modifier = Modifier
                    .fillMaxSize()
                    .then(snapPinchModifier)
                    .graphicsLayer {
                        val scale = if (nearbyVisible) nearbyZoomScale(nearbyProgress) else 1f
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, pivotY)
                    },
                composeMapInitOptions = remember(density) { ComposeMapInitOptions(density.density, textureView = true) },
                mapViewportState = viewportState,
                compass = {
                    Compass(
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .padding(top = 64.dp),
                        alignment = Alignment.TopEnd,
                    )
                },
                scaleBar = {},
                logo = {
                    Logo(
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(bottom = bottomOrnamentPadding),
                    )
                },
                attribution = {
                    Attribution(
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(bottom = bottomOrnamentPadding),
                        iconColor = MaterialTheme.colorScheme.primary,
                    )
                },
                onMapClickListener = OnMapClickListener {
                    if (state.selected != null) vm.select(null)
                    false
                },
                style = {
                    val preset = if (state.settings.mapFollowsTheme && darkTheme) LightPresetValue.NIGHT else LightPresetValue.DAY
                    MapboxStandardStyle {
                        lightPreset = preset
                        // 3D buildings: part of the map's tiles, so they cost nothing extra (Mapbox bills per monthly user).
                        show3dObjects = BooleanValue(state.settings.map3dBuildings)
                        showTransitLabels = BooleanValue(false)
                    }
                },
            ) {
                mapLine?.let { MapLineLayer(it) }
                // ---- Journey route lines (only when a journey is active) -------------
                if (overlay == MapOverlay.JOURNEY) {
                    journey?.let { j ->
                        JourneyRouteLayers(
                            j,
                            darkMap = state.settings.mapFollowsTheme && darkTheme,
                            highlight = journeyLeg?.let { j.legs.getOrNull(it) },
                        )
                    }
                }

                // ---- Trip mode: stops (+ optional vehicle), nothing else -------------
                val currentTrip = tripRequest
                if (overlay == MapOverlay.TRIP && currentTrip != null) {
                    TripMapLayer(
                        runRef = currentTrip.runRef,
                        mode = currentTrip.mode,
                        directionId = currentTrip.directionId,
                        render3dVehicles = state.settings.mapRender3dVehicles,
                        onVehicleMoved = { tripVehicle.value = it },
                    )
                }

                // ---- Search region bounds --------------------------------------------
                MapEffect(state.settings.searchRegion) { mapView ->
                    val region = state.settings.searchRegion
                    mapView.mapboxMap.setBounds(
                        com.mapbox.maps.CameraBoundsOptions.Builder()
                            .bounds(
                                com.mapbox.maps.CoordinateBounds(
                                    Point.fromLngLat(region.west, region.south),
                                    Point.fromLngLat(region.east, region.north),
                                ),
                            )
                            .minZoom(if (region == com.ssethhyy.journey.data.planner.SearchRegion.VICTORIA) 5.5 else 3.0)
                            .build(),
                    )
                }

                MapEffect(Unit) { mapView -> mapViewRef.value = mapView }

                // ---- Dragging the map stops auto-follow ------------------------------
                MapEffect(Unit) { mapView ->
                    mapView.gestures.addOnMoveListener(object : com.mapbox.maps.plugin.gestures.OnMoveListener {
                        // Whether a second finger came down during this gesture: then it was a pinch, not a drag. A
                        // pinch often starts with one finger a moment before the other, so this is only decided at
                        // the end.
                        private var pinched = false

                        override fun onMoveBegin(detector: com.mapbox.android.gestures.MoveGestureDetector) {
                            pinched = detector.pointersCount > 1
                            mapGesture = true
                        }

                        override fun onMove(detector: com.mapbox.android.gestures.MoveGestureDetector): Boolean {
                            if (detector.pointersCount > 1) pinched = true
                            return false
                        }

                        override fun onMoveEnd(detector: com.mapbox.android.gestures.MoveGestureDetector) {
                            if (!pinched && !snapPinching[0]) {
                                // A one-finger drag explores the map: nothing is the focus any more, so zooming is
                                // ordinary again until a button focuses it. Cleared before the finger counts as
                                // lifted, or the camera could see the lift alone and put you back in the middle.
                                followingUser = false
                                tripFollow = false
                                tripLineFocus = false
                                stopFocus = false
                            }
                            mapGesture = false
                        }
                    })
                }

                // ---- Location puck ---------------------------------------------------
                MapEffect(Unit) { mapView ->
                    mapView.location.addOnIndicatorPositionChangedListener { puckPoint.value = it }
                }
                MapEffect(locationEnabled) { mapView ->
                    mapView.location.updateSettings {
                        enabled = locationEnabled
                        locationPuck = createDefault2DPuck(withBearing = true)
                        puckBearingEnabled = true
                        puckBearing = PuckBearing.HEADING
                        pulsingEnabled = true
                    }
                }

                // ---- Stop dots (never in trip mode) ---------------------------------
                if (overlay != MapOverlay.TRIP) {
                    val selectedKey = state.selected?.key
                    val annotations = remember(state.stops, selectedKey, journey) {
                        val visible = if (journey != null) {
                            state.stops.filter { it.key == selectedKey }
                        } else {
                            state.stops
                        }
                        visible.map { stop ->
                            val isSelected = stop.key == selectedKey
                            CircleAnnotationOptions()
                                .withPoint(Point.fromLngLat(stop.longitude, stop.latitude))
                                .withCircleColor(stop.mode.color.toArgb())
                                .withCircleRadius(if (isSelected) 11.0 else 6.5)
                                .withCircleStrokeColor(Color.White.toArgb())
                                .withCircleStrokeWidth(if (isSelected) 3.5 else 1.75)
                                .withCircleSortKey(if (isSelected) 10.0 else 5.0 - MapViewModel.minZoom(stop.mode) / 3.0)
                                .withData(JsonPrimitive(stop.key))
                        }
                    }
                    val groupState = remember {
                        CircleAnnotationGroupState().apply { circleEmissiveStrength = 1.0 }
                    }
                    groupState.interactionsState = remember(vm, view) {
                        CircleAnnotationGroupInteractionsState().onClicked { annotation ->
                            annotation.getData()?.asString?.let { key ->
                                HapticUtil.performUIHaptic(view)
                                vm.selectByKey(key)
                            }
                            true
                        }
                    }
                    CircleAnnotationGroup(annotations = annotations, circleAnnotationGroupState = groupState)
                }
            }
        } else {
            MissingTokenCard()
        }

        // ---- Top overlay: mode filters, banner, roulette, status ---------------------
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ModeFilterRow(
                selected = state.modes,
                onToggle = vm::toggleMode,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            Spacer(Modifier.height(8.dp))
            TrackingBanner(
                onOpen = { navigator.openTracked(it) },
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
            )
            StopRouletteCard(
                state = roulette,
                onPlan = { stop ->
                    navigator.planTo(
                        com.ssethhyy.journey.data.planner.PlanLocation(
                            stop.name, stop.latitude, stop.longitude, stop.suburb,
                        ),
                    )
                },
                onOpenStop = navigator::openStop,
                onRollAgain = rollStop,
                onClose = rouletteVm::dismiss,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
            )
            when {
                state.error != null -> StatusPill(
                    icon = { Icon(Sym.Refresh, null, Modifier.size(18.dp)) },
                    text = state.error?.message ?: "Couldn't load stops",
                    onClick = vm::retry,
                )
                state.loading -> StatusPill(icon = { androidx.compose.material3.ContainedLoadingIndicator(Modifier.size(24.dp)) }, text = "Loading stops")
            }
        }

        // ---- Map control pills -------------------------------------------------------
        if (controlsVisible) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer {
                        alpha = if (nearbyVisible) (1f - nearbyFullProgress / 0.6f).coerceIn(0f, 1f) else 1f
                    }
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = ToolbarClearance + previewClearance + 4.dp),
            ) {
                // Left to right with no gaps; overflow wraps onto rows above instead of scrolling.
                MapControlFlow(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    if (tripMode && tripHasLive) {
                        val tripModeLabel = tripRequest?.mode?.label?.lowercase() ?: "service"
                        if (tripFollow) {
                            MapControlPill(icon = Sym.Route, label = "Show the line", onClick = {
                                tripFollow = false
                                tripLineFocus = true
                            })
                        } else {
                            MapControlPill(icon = Sym.NearMe, label = "Follow the $tripModeLabel", onClick = {
                                tripFollow = true
                                tripLineFocus = false
                            })
                        }
                    }
                    if (!showNearby && !tripMode) {
                        MapControlPill(
                            icon = Sym.NearMe,
                            label = "Nearby",
                            cycleIcons = listOf(Sym.NearMe, Sym.Train, Sym.Tram, Sym.DirectionsBus),
                            onClick = {
                                showNearby = true
                                nearbyExpanded = true
                            },
                        )
                    }
                    if (state.settings.gameEnabled) {
                        MapControlPill(
                            icon = Sym.Casino,
                            label = "Roll a stop",
                            loading = roulette is RouletteState.Rolling,
                            onClick = rollStop,
                        )
                    }
                    MapControlPill(
                        icon = Sym.MyLocation,
                        label = "My location",
                        loading = locating,
                        onClick = enableLocation,
                    )
                }
            }
        }

        // ---- Fit the journey into the uncovered part of the map ----------------------
        val statusTop = WindowInsets.statusBars.getTop(density)
        val navBottom = WindowInsets.navigationBars.getBottom(density)
        LaunchedEffect(journey, journeyPanelHeightPx, isActive, journeyLeg) {
            val j = journey ?: return@LaunchedEffect
            if (!isActive || placeFullProgress > 0f) return@LaunchedEffect
            // Wait for the panel to stop moving (it changes height every frame while dragged) before flying.
            kotlinx.coroutines.delay(250)
            val chosen = journeyLeg?.let { j.legs.getOrNull(it) }?.takeIf { it.path.size > 1 }
            val drawable = chosen?.let(::listOf) ?: JourneyGeometry.drawable(j)
            val points = JourneyGeometry.allPoints(drawable)
            if (points.size < 2) return@LaunchedEffect
            val px = { dp: androidx.compose.ui.unit.Dp -> with(density) { dp.toPx() }.toDouble() }
            val screenHeight = with(density) { heightDp.dp.toPx() }.toDouble()
            val top = statusTop + px(84.dp)
            val bottom = (navBottom + px(ToolbarClearance) + journeyPanelHeightPx + px(ControlRowHeight + 24.dp))
                .coerceAtMost(screenHeight * 0.66 - top)
            val padding = EdgeInsets(top, px(40.dp), bottom, px(40.dp))
            val camera = viewportState.cameraForCoordinates(points, CameraOptions.Builder().build(), padding, 17.0, null)
            viewportState.flyTo(camera, MapAnimationOptions.mapAnimationOptions { duration(900) })
        }

        // ---- Journey panel -----------------------------------------------------------
        AnimatedVisibility(
            visible = journeyPanelVisible,
            enter = slideInVertically { it / 2 } + fadeIn(),
            exit = slideOutVertically { it / 2 } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 12.dp, end = 12.dp, bottom = ToolbarClearance - 8.dp)
                .onSizeChanged { journeyPanelHeightPx = it.height },
        ) {
            val request = journeyRequest
            journey?.let { j ->
                JourneyMapPanel(
                    journey = j,
                    origin = request?.fromName.orEmpty(),
                    destination = request?.toName.orEmpty(),
                    selected = journeyLeg,
                    onSelect = { journeyLeg = it },
                    onOpenStop = com.ssethhyy.journey.ui.components.rememberLegStopOpener(),
                    onClose = {
                        MapOrigins.journeyTab = null
                        container.closeJourneyMap()
                    },
                    onFullProgress = { placeFullProgress = it },
                    onFullPage = request?.let { r -> { scroll: SheetScroll -> navigator.openJourneyPage(r.journeyId, r.fromName, r.toName, scroll, journeyLeg) } },
                )
            }
        }

        // ---- Trip panel: the service's live status and stopping pattern (MapPlaceSheets.kt) --
        AnimatedVisibility(
            visible = tripMode,
            enter = slideInVertically { it / 2 } + fadeIn(),
            exit = slideOutVertically { it / 2 } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 12.dp, end = 12.dp, bottom = ToolbarClearance - 8.dp)
                .onSizeChanged { tripPanelHeightPx = it.height },
        ) {
            val request = tripRequest
            if (request != null) {
                MapTripSheet(
                    request = request,
                    onClose = container::closeTripMap,
                    onFullProgress = { placeFullProgress = it },
                    onProgress = { tripProgress = it },
                    onLoaded = { points, vehicle ->
                        tripFitPoints = points
                        if (vehicle != null) tripHasLive = true
                        // Following starts at the vehicle (the follow loop flies there). With no live position yet the
                        // line is shown, but following stays on, so the map flies to the vehicle once it turns up.
                        if (!(tripFollow && tripHasLive) && points.size > 1) {
                            fitCamera(points)?.let { camera -> viewportState.flyTo(camera, MapAnimationOptions.mapAnimationOptions { duration(900) }) }
                        }
                    },
                )
            }
        }

        // ---- Nearby panel ------------------------------------------------------------
        AnimatedVisibility(
            visible = nearbyVisible,
            enter = slideInVertically { it / 2 } + fadeIn(),
            exit = slideOutVertically { it / 2 } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 12.dp, end = 12.dp, bottom = ToolbarClearance - 8.dp)
                .onSizeChanged { nearbyHeightPx = it.height },
        ) {
            val now by rememberNow()
            NearbyPanel(
                state = nearbyState,
                expanded = nearbyExpanded,
                full = nearbyFull,
                now = now,
                onExpandedChange = { nearbyExpanded = it },
                onFullChange = { nearbyFull = it },
                onProgress = { nearbyProgress = it },
                onFullProgress = { nearbyFullProgress = it },
                onVisibleStops = { nearbyVm.loadBoards(it) },
                maxHeight = heightDp.dp - with(density) { (statusTopPx + navBottomPx).toDp() } - ToolbarClearance,
                onClose = {
                    nearbyFull = false
                    showNearby = false
                },
                onSelect = { stop ->
                    nearbyFull = false
                    nearbyExpanded = false
                    vm.focusStop(stop)
                    flyTo(stop.latitude, stop.longitude, 16.5)
                },
                onAllowLocation = enableLocation,
            )
        }

        // ---- Stop preview ------------------------------------------------------------
        AnimatedVisibility(
            visible = state.selected != null || mapLine != null,
            enter = slideInVertically { it / 2 } + fadeIn(),
            exit = slideOutVertically { it / 2 } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 12.dp, end = 12.dp, bottom = ToolbarClearance - 8.dp)
                .onSizeChanged { previewHeightPx = it.height },
        ) {
            // The stop or line, in a panel that pulls up into a full page (MapPlaceSheets.kt).
            val stop = state.selected
            val line = mapLine
            when {
                stop != null -> MapStopSheet(stop = stop, onClose = { vm.select(null) }, onFullProgress = { placeFullProgress = it })
                line != null -> MapLineSheet(
                    route = line,
                    onClose = MapLineRequests::clear,
                    onFullProgress = { placeFullProgress = it },
                    onFit = { points ->
                        lineFitPoints = points
                        fitCamera(points)?.let { camera -> viewportState.flyTo(camera, MapAnimationOptions.mapAnimationOptions { duration(900) }) }
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Small composables
// ---------------------------------------------------------------------------------------------

@Composable
private fun StatusPill(icon: @Composable () -> Unit, text: String, onClick: (() -> Unit)? = null) {
    val view = LocalView.current
    Surface(
        onClick = {
            HapticUtil.performUIHaptic(view)
            onClick?.invoke()
        },
        enabled = onClick != null,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 2.dp,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            icon()
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun StopPreviewCard(
    stop: Stop,
    board: LoadState<DepartureBoard>?,
    now: Instant,
    isFavourite: Boolean,
    timeDisplay: com.ssethhyy.journey.data.repository.TimeDisplay,
    onToggleFavourite: () -> Unit,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
    onOpenTrip: (com.ssethhyy.journey.data.model.Departure) -> Unit,
    onPlan: () -> Unit,
) {
    val view = LocalView.current
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(bottom = 12.dp)) {
            Row(
                Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ModePictogram(stop.mode, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stop.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(stop.suburb, stop.mode.label).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HapticIconButton(Sym.Directions, "Plan a trip to ${stop.name}", onClick = onPlan)
                FavouriteToggle(isFavourite, onToggleFavourite)
                HapticIconButton(Sym.Close, "Close", onClick = onClose)
            }
            Column(
                Modifier
                    .padding(horizontal = 8.dp)
                    .fillMaxWidth(),
            ) {
                when (board) {
                    null, LoadState.Loading -> DepartureSkeleton(rows = 2)
                    is LoadState.Error -> InlineError(board.error.message ?: "Couldn't load departures", onRetry)
                    is LoadState.Success -> {
                        val upcoming = board.data.departures
                            .filter { it.bestTime?.isAfter(now.minusSeconds(60)) == true }
                            .take(3)
                        if (upcoming.isEmpty()) {
                            Text(
                                "No upcoming departures",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                        upcoming.forEachIndexed { i, dep ->
                            if (i > 0) {
                                HorizontalDivider(
                                    Modifier.padding(horizontal = 16.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                )
                            }
                            DepartureRow(
                                dep,
                                now,
                                timeDisplay,
                                hasDisruption = dep.disruptionIds.isNotEmpty(),
                                onClick = { onOpenTrip(dep) },
                            )
                        }
                    }
                }
            }
            Button(
                onClick = {
                    HapticUtil.performUIHaptic(view)
                    onOpen()
                },
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 14.dp),
            ) {
                Text("Timetable, disruptions & facilities")
                Spacer(Modifier.width(8.dp))
                Icon(Sym.ArrowForward, null, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun MissingTokenCard() {
    Box(Modifier.fillMaxSize().padding(bottom = ToolbarClearance), contentAlignment = Alignment.Center) {
        MessageState(
            icon = Sym.Map,
            title = "Map needs a Mapbox token",
            message = "Add a public Mapbox token (starts with pk.) in Settings → API access, or set MAPBOX_ACCESS_TOKEN in .env. Search still works without it.",
        )
    }
}

/** How far the map leans in when its panel is lowered all the way: extra zoom levels, and tilt in degrees. */
internal object MapTilt {
    const val ZOOM = 1.2
    const val PITCH = 50.0
}
