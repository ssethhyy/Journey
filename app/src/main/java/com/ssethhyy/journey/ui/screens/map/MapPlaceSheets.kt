/*
 * Feature Module: Map
 * File: MapPlaceSheets.kt
 * Description: A stop or a line opened on the map, in a floating panel, instead of on a page of its own.
 *
 * The panel shows what the stop and line pages show (they share their list items) and can be pulled up into a full
 * page and back down to the map. A line is also drawn on the map behind its panel.
 */

package com.ssethhyy.journey.ui.screens.map

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mapbox.geojson.Point
import com.ssethhyy.journey.data.model.Route
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.ui.LoadState
import com.ssethhyy.journey.ui.sharedAppViewModel
import com.ssethhyy.journey.ui.components.AutoRefreshEffect
import com.ssethhyy.journey.ui.components.ErrorState
import com.ssethhyy.journey.ui.components.FavouriteToggle
import com.ssethhyy.journey.ui.components.HapticIconButton
import com.ssethhyy.journey.ui.components.LoadingState
import com.ssethhyy.journey.ui.components.ModePictogram
import com.ssethhyy.journey.ui.components.Sym
import com.ssethhyy.journey.ui.components.rememberNow
import com.ssethhyy.journey.ui.navigation.currentNavigator
import com.ssethhyy.journey.ui.screens.route.RouteDetailViewModel
import com.ssethhyy.journey.ui.screens.route.routeDetailItems
import com.ssethhyy.journey.ui.screens.stop.StopDetailViewModel
import com.ssethhyy.journey.ui.screens.stop.stopDetailItems
import com.ssethhyy.journey.ui.screens.trip.tripItems
import com.ssethhyy.journey.ui.theme.color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The line the map is showing in its panel, if any; set by the navigator, cleared when the panel closes. */
object MapLineRequests {
    private val _route = MutableStateFlow<Route?>(null)
    val route: StateFlow<Route?> = _route.asStateFlow()

    fun show(route: Route) {
        _route.value = route
    }

    fun clear() {
        _route.value = null
    }
}

/**
 * Where the map's trip and journey panels came from, so Back can return there: the stop whose departure was tapped
 * (its panel reopens), or the tab the trip or journey was opened from.
 */
object MapOrigins {
    var tripStop: Stop? = null
        private set
    var tripTab: com.ssethhyy.journey.ui.navigation.HomeTab? = null
        private set
    var journeyTab: com.ssethhyy.journey.ui.navigation.HomeTab? = null

    fun trip(stop: Stop?, tab: com.ssethhyy.journey.ui.navigation.HomeTab?) {
        tripStop = stop
        tripTab = tab
    }
}

/** The header every place panel shares: a picture, a title and subtitle, then its buttons. */
@Composable
private fun PlaceHeader(
    picture: @Composable () -> Unit,
    title: String,
    subtitle: String,
    actions: @Composable () -> Unit,
) {
    Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        picture()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

/** A stop on the map: its departures, filters, facilities and lines, the same as its page. */
@Composable
fun MapStopSheet(stop: Stop, onClose: () -> Unit, modifier: Modifier = Modifier, onFullProgress: (Float) -> Unit = {}) {
    val vm = sharedAppViewModel(key = "stop_${stop.mode.routeType}_${stop.id}") { StopDetailViewModel(it, stop) }
    val state by vm.state.collectAsStateWithLifecycle()
    val navigator = currentNavigator
    val now by rememberNow()
    var step by rememberSaveable(stop.key) { mutableStateOf(SheetStep.OPEN) }
    var updatesCollapsed by rememberSaveable(stop.key) { mutableStateOf<Boolean?>(null) }
    AutoRefreshEffect(enabled = state.settings.autoRefresh) { vm.loadBoard(force = true) }
    BackHandler(onBack = onClose)

    MapSheet(
        step = step,
        onStepChange = { step = it },
        name = stop.name,
        onFullProgress = onFullProgress,
        onFullPage = { scroll -> navigator.openStopPage(stop, fromMap = true, scroll = scroll) },
        modifier = modifier,
        header = {
            PlaceHeader(
                picture = { ModePictogram(stop.mode, size = 40.dp) },
                title = stop.name,
                subtitle = listOfNotNull(stop.suburb, stop.mode.label).joinToString(" · "),
            ) {
                if (stop.latitude != 0.0) {
                    HapticIconButton(Sym.Directions, "Plan a trip to ${stop.name}", onClick = {
                        navigator.planTo(com.ssethhyy.journey.data.planner.PlanLocation(stop.name, stop.latitude, stop.longitude, stop.suburb))
                    })
                }
                FavouriteToggle(state.isFavourite, vm::toggleFavourite)
                HapticIconButton(Sym.Close, "Close ${stop.name}", onClick = onClose, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) {
        stopDetailItems(
            state = state,
            vm = vm,
            now = now,
            navigator = navigator,
            updatesCollapsed = updatesCollapsed ?: state.settings.stopDisruptionsCollapsed,
            onToggleUpdates = { updatesCollapsed = !(updatesCollapsed ?: state.settings.stopDisruptionsCollapsed) },
            // The panel's header already names the stop; the page it turns into leaves the card out too, so they match.
            showHeader = false,
        )
    }
}

/** A line on the map: its directions, service updates and stops; the line itself is drawn by [MapLineLayer]. */
@Composable
fun MapLineSheet(
    route: Route,
    onClose: () -> Unit,
    /** Fits the map to the line's points, in the part of the map the panel leaves uncovered. */
    onFit: suspend (List<Point>) -> Unit,
    modifier: Modifier = Modifier,
    onFullProgress: (Float) -> Unit = {},
) {
    val vm = sharedAppViewModel(key = "route_${route.id}") { RouteDetailViewModel(it, route.id, route.mode) }
    val state by vm.state.collectAsStateWithLifecycle()
    val navigator = currentNavigator
    var step by rememberSaveable(route.id) { mutableStateOf(SheetStep.OPEN) }
    var updatesCollapsed by rememberSaveable(route.id) { mutableStateOf<Boolean?>(null) }
    val color = route.mode.color
    BackHandler(onBack = onClose)

    val points = remember(state.details, state.directionId) { MapLineGeometry.points(state.details.dataOrNull, state.directionId) }
    LaunchedEffect(points) { if (points.size > 1) onFit(points) }

    MapSheet(
        step = step,
        onStepChange = { step = it },
        name = route.displayName,
        onFullProgress = onFullProgress,
        onFullPage = { scroll -> navigator.openRoutePage(route, fromMap = true, scroll = scroll) },
        modifier = modifier,
        header = {
            PlaceHeader(
                picture = { ModePictogram(route.mode, size = 40.dp) },
                title = route.displayName,
                subtitle = state.details.dataOrNull?.route?.serviceStatus ?: route.mode.label,
            ) {
                HapticIconButton(Sym.Close, "Close ${route.displayName}", onClick = onClose, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) {
        when (val d = state.details) {
            LoadState.Loading -> item(key = "loading") { LoadingState() }
            is LoadState.Error -> item(key = "error") { ErrorState(d.error, onRetry = { vm.load() }, onOpenSettings = navigator::openSettings) }
            is LoadState.Success -> routeDetailItems(
                data = d.data,
                state = state,
                color = color,
                onSelectDirection = vm::selectDirection,
                onRetry = { vm.load() },
                onOpenStop = navigator::openStop,
                updatesCollapsed = updatesCollapsed ?: state.settings.stopDisruptionsCollapsed,
                onToggleUpdates = { updatesCollapsed = !(updatesCollapsed ?: state.settings.stopDisruptionsCollapsed) },
                showMap = false,
            )
        }
    }
}

/** The shown line's points for the map, smoothed like every other line in the app. */
object MapLineGeometry {
    fun points(details: com.ssethhyy.journey.data.model.RouteDetails?, directionId: Int?): List<Point> =
        paths(details, directionId).flatten()

    fun paths(details: com.ssethhyy.journey.data.model.RouteDetails?, directionId: Int?): List<List<Point>> {
        val geopaths = details?.geopaths ?: return emptyList()
        val chosen = geopaths[directionId] ?: geopaths.values.firstOrNull().orEmpty()
        return chosen.map(com.ssethhyy.journey.data.model.RouteLine::smooth)
            .map { path -> path.map { (lat, lon) -> Point.fromLngLat(lon, lat) } }
            .filter { it.size > 1 }
    }
}

/** Draws the shown line on the map (inside the map's content). */
@Composable
fun MapLineLayer(route: Route) {
    val vm = sharedAppViewModel(key = "route_${route.id}") { RouteDetailViewModel(it, route.id, route.mode) }
    val state by vm.state.collectAsStateWithLifecycle()
    val paths = remember(state.details, state.directionId) { MapLineGeometry.paths(state.details.dataOrNull, state.directionId) }
    val color = route.mode.color.toArgb()
    // Emissive, so Mapbox Standard's night lighting doesn't dim the line colour.
    val lineState = remember { com.mapbox.maps.extension.compose.annotation.generated.PolylineAnnotationGroupState().apply { lineEmissiveStrength = 1.0 } }
    com.mapbox.maps.extension.compose.annotation.generated.PolylineAnnotationGroup(
        annotations = paths.map { line ->
            com.mapbox.maps.plugin.annotation.generated.PolylineAnnotationOptions().withPoints(line).withLineColor(color).withLineWidth(5.0)
        },
        polylineAnnotationGroupState = lineState,
    )
}

/**
 * A service on the map: where it is, how it's running and its stopping pattern, the same as its page. Its stops and
 * live position are drawn by the map's trip layer. Back returns to where it was opened from.
 */
@Composable
fun MapTripSheet(
    request: com.ssethhyy.journey.AppContainer.TripMapRequest,
    /** Takes the trip off the map. */
    onClose: () -> Unit,
    /**
     * Once it has loaded: the trip's points (from your stop to the end of the line) and where the vehicle is, if it's
     * sharing a live position. The map follows the vehicle, or fits the line when there's no live position.
     */
    onLoaded: suspend (points: List<Point>, vehicle: Point?) -> Unit,
    modifier: Modifier = Modifier,
    onFullProgress: (Float) -> Unit = {},
    /** How open the panel is, 0 (lowered to its header) to 1 (open), as it moves. */
    onProgress: (Float) -> Unit = {},
) {
    val vm = com.ssethhyy.journey.ui.screens.trip.tripViewModel(request.runRef, request.mode)
    val state by vm.state.collectAsStateWithLifecycle()
    val crowding by vm.crowding.collectAsStateWithLifecycle()
    val speedKmh by vm.speedKmh.collectAsStateWithLifecycle()
    val navigator = currentNavigator
    val now by rememberNow()
    val fromStopId = request.fromStopId?.toIntOrNull() ?: -1
    var step by rememberSaveable(request.runRef) { mutableStateOf(SheetStep.OPEN) }
    var showAllStops by rememberSaveable(request.runRef) { mutableStateOf(false) }
    AutoRefreshEffect(enabled = true, intervalMs = com.ssethhyy.journey.ui.screens.trip.TRIP_REFRESH_MS) { vm.load() }
    // The live position, speed and times, the moment each new position is published.
    androidx.compose.runtime.LaunchedEffect(vm) { vm.watchLive() }
    val pattern = state.dataOrNull

    // Closing goes back to the stop the departure was tapped on; Back also goes back to the tab it came from.
    val close: () -> Unit = {
        val stop = MapOrigins.tripStop
        MapOrigins.trip(null, null)
        onClose()
        stop?.let(navigator::showOnMap)
    }
    BackHandler {
        val tab = MapOrigins.tripTab.takeIf { MapOrigins.tripStop == null }
        close()
        tab?.let(navigator::goToTab)
    }

    // Once it has loaded: from your stop to the end of the line, and the vehicle wherever it is.
    LaunchedEffect(request.runRef, pattern != null) {
        val p = pattern ?: return@LaunchedEffect
        val from = p.stops.indexOfFirst { it.stop.id == fromStopId }.coerceAtLeast(0)
        val vehicle = p.vehiclePosition?.takeIf { it.isFresh(now) }?.let { Point.fromLngLat(it.longitude, it.latitude) }
        val points = p.stops.drop(from).map { Point.fromLngLat(it.stop.longitude, it.stop.latitude) } + listOfNotNull(vehicle)
        onLoaded(points, vehicle)
    }

    val trackTarget = com.ssethhyy.journey.ui.screens.trip.tripTrackTarget(request.runRef, request.mode, fromStopId, request.title, pattern)
    val trackFab = trackTarget?.let { com.ssethhyy.journey.ui.components.rememberTrackFab(it, "Track this service") }
    MapSheet(
        step = step,
        onStepChange = { step = it },
        name = "trip",
        onFullProgress = onFullProgress,
        onProgress = onProgress,
        onFullPage = { scroll -> navigator.openTripPage(request.runRef, request.mode, fromStopId, request.title, scroll) },
        modifier = modifier,
        panelPadding = 8.dp,
        pagePadding = 16.dp,
        spacing = 6.dp,
        header = {
            PlaceHeader(
                picture = { ModePictogram(request.mode, size = 40.dp) },
                title = "To ${pattern?.destination ?: request.title}",
                subtitle = listOfNotNull(pattern?.route?.displayName, request.mode.label).joinToString(" · "),
            ) {
                trackFab?.let { HapticIconButton(it.icon, it.contentDescription, onClick = it.onClick, tint = MaterialTheme.colorScheme.primary) }
                HapticIconButton(Sym.Close, "Close this service", onClick = close, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) {
        when (val s = state) {
            LoadState.Loading -> item(key = "loading") { LoadingState(label = "Loading stopping pattern") }
            is LoadState.Error -> item(key = "error") { ErrorState(s.error, onRetry = { vm.load() }, onOpenSettings = navigator::openSettings) }
            is LoadState.Success -> tripItems(
                data = s.data,
                mode = request.mode,
                fromStopId = fromStopId,
                now = now,
                crowding = crowding,
                speedKmh = speedKmh,
                showAllStops = showAllStops,
                onShowAllStops = { showAllStops = it },
                onOpenStop = navigator::openStop,
            )
        }
    }
}
