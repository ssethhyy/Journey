/*
 * Feature Module: App
 * File: JourneyApp.kt
 * Description: Application class and manual dependency container.
 */

package com.ssethhyy.journey

import android.app.Application
import android.content.Context
import com.mapbox.common.MapboxOptions
import com.ssethhyy.journey.data.api.PtvApi
import com.ssethhyy.journey.data.api.PtvCredentials
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.data.planner.JourneyRepository
import com.ssethhyy.journey.data.planner.PlanLocation
import com.ssethhyy.journey.data.planner.PlannerApi
import com.ssethhyy.journey.data.repository.PlacesRepository
import com.ssethhyy.journey.tracking.TrackingManager
import com.ssethhyy.journey.data.location.LocationProvider
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.repository.FavouritesRepository
import com.ssethhyy.journey.data.repository.PtvRepository
import com.ssethhyy.journey.data.repository.SettingsRepository
import com.ssethhyy.journey.utils.HapticUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.debounce
import com.ssethhyy.journey.widget.WidgetRefreshWorker
import kotlinx.coroutines.launch

/** A request for the map tab to fly to a point. */
data class MapFocusRequest(val stop: Stop, val id: Long = System.nanoTime())

/** A request for the Plan tab to plan a trip to [to] (optionally from [from]). */
data class JourneyMapRequest(val journeyId: String, val fromName: String, val toName: String)

data class FavouritePickerRequest(
    val stop: com.ssethhyy.journey.data.model.Stop,
    val current: List<com.ssethhyy.journey.data.repository.FavouriteLine>,
    val editing: Boolean,
    /** The favourite being edited, which may be one of several split from the stop. */
    val favouriteKey: String? = null,
)

data class PlanRequest(val to: PlanLocation, val from: PlanLocation? = null, val id: Long = System.nanoTime())

class AppContainer(
    context: Context,
    ptvBaseUrl: String = PtvApi.DEFAULT_BASE_URL,
    credentialsOverride: PtvCredentials? = null,
    /** False where no GPU surface exists (Robolectric), so the map shows its placeholder. */
    val mapRenderingEnabled: Boolean = true,
    /** The welcome screens on first launch and "What's new" after an update. Off unless the real app asks (tests). */
    val showWelcome: Boolean = false,
    plannerBaseUrl: String = PlannerApi.DEFAULT_BASE_URL,
    githubBaseUrl: String = com.ssethhyy.journey.data.update.GitHubReleasesApi.DEFAULT_BASE_URL,
    crowdingBaseUrl: String = com.ssethhyy.journey.data.crowding.CrowdingApi.DEFAULT_BASE_URL,
    /** A fixed Open Data key (tests); otherwise Settings, then the key built into the app. */
    openDataKeyOverride: String? = null,
    weatherBaseUrls: Map<com.ssethhyy.journey.data.weather.WeatherProvider, String> = com.ssethhyy.journey.data.weather.WeatherApi.DEFAULT_BASE_URLS,
    /** A fixed built-in weather key (tests); otherwise the one from .env. */
    weatherKeyOverride: String? = null,
) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settingsRepository = SettingsRepository(context)
    val favouritesRepository = FavouritesRepository(context)
    val locationProvider = LocationProvider(context)
    val ptvApi = PtvApi(
        credentialsProvider = { credentialsOverride ?: settingsRepository.current().ptvCredentials },
        baseUrl = ptvBaseUrl,
        // Stops and lines are kept on disk between launches (not in tests, which use their own server).
        client = if (ptvBaseUrl == PtvApi.DEFAULT_BASE_URL) com.ssethhyy.journey.data.api.PtvHttpCache.client(context) else PtvApi.defaultClient(),
    )
    // Live vehicle positions come from Transport Victoria's GTFS Realtime feed when there's an Open Data key.
    val ptvRepository = PtvRepository(ptvApi, liveVehicle = { mode, vehicleId, near, radius -> crowdingRepository.vehicleFor(mode, vehicleId, near, radius) })
    val crowdingRepository = com.ssethhyy.journey.data.crowding.CrowdingRepository(
        com.ssethhyy.journey.data.crowding.CrowdingApi(
            keyProvider = {
                openDataKeyOverride
                    ?: settingsRepository.current().openDataKeyOverride.ifBlank { com.ssethhyy.journey.BuildConfig.OPENDATA_KEY }
            },
            baseUrl = crowdingBaseUrl,
        ),
    )

    /** A tracked service's live position: GTFS Realtime first, PTV's run alongside, newest fix only. */
    val liveVehicles = com.ssethhyy.journey.data.live.LiveVehicles(crowdingRepository.feeds) { runRef, routeType ->
        runCatching { ptvApi.run(runRef, routeType).run }.getOrNull()
    }

    /** Level crossings, bridges and the like, from the map data bundled with the app (read once, when first needed). */
    val infrastructure by lazy { com.ssethhyy.journey.data.infra.InfrastructureRepository(context.applicationContext) }
    /** When trains are likely to close a crossing's boom gates. */
    val boomGates by lazy { com.ssethhyy.journey.data.infra.BoomGateRepository(ptvRepository) }
    val placesRepository = PlacesRepository(context)
    /** How fast vehicles really run on each line, learned from the live feed and kept between sessions. */
    val lineSpeeds by lazy { com.ssethhyy.journey.data.live.LineSpeedStore(context.applicationContext) }
    /** Which lines from a stop get you to your saved places. */
    val placeLines by lazy { com.ssethhyy.journey.data.places.PlaceLineFinder(ptvRepository) }
    /** Your trips, recorded while you track services and journeys. */
    val timeline by lazy { com.ssethhyy.journey.data.timeline.TimelineRepository(context.applicationContext) }
    val forYouRepository = com.ssethhyy.journey.data.foryou.ForYouRepository(context) { settingsRepository.current().forYouNearby }
    val weatherRepository = com.ssethhyy.journey.data.weather.WeatherRepository(
        api = com.ssethhyy.journey.data.weather.WeatherApi(baseUrls = weatherBaseUrls),
        location = { locationProvider.lastKnownLocation() },
        builtInKey = weatherKeyOverride ?: BuildConfig.WEATHER_KEY,
    )
    val commuteRepository = com.ssethhyy.journey.data.commute.CommuteRepository(context)
    val updateManager = com.ssethhyy.journey.data.update.UpdateManager(
        context,
        com.ssethhyy.journey.data.update.GitHubReleasesApi(baseUrl = githubBaseUrl),
        installedVersion = BuildConfig.VERSION_NAME,
    )
    val mykiRepository = com.ssethhyy.journey.data.myki.MykiRepository(context)
    val fareConfigRepository = com.ssethhyy.journey.data.fare.FareConfigRepository(context)
    val journeyRepository = JourneyRepository(PlannerApi(plannerBaseUrl))

    /** Back up and restore everything set up in the app (Settings → Data). Store names are as saved on the phone. */
    val backupManager by lazy {
        com.ssethhyy.journey.data.backup.BackupManager(
            stores = mapOf(
                "journey_settings" to settingsRepository.backupStore,
                "journey_favourites" to favouritesRepository.backupStore,
                "journey_places" to placesRepository.backupStore,
                "journey_commutes" to commuteRepository.backupStore,
                "for_you" to forYouRepository.backupStore,
                "journey_myki" to mykiRepository.backupStore,
                "journey_fares" to fareConfigRepository.backupStore,
                "journey_timeline" to timeline.backupStore,
            ),
            appVersion = BuildConfig.VERSION_NAME,
        )
    }
    val trackingManager = TrackingManager(context.applicationContext)

    /** The Journey app on a Garmin watch (Settings → Garmin watch). Does nothing until that's turned on. */
    val garminBridge = com.ssethhyy.journey.garmin.GarminBridge(context.applicationContext, settingsRepository, appScope)
    val garminSync by lazy { com.ssethhyy.journey.garmin.GarminSync(context.applicationContext, this, garminBridge) }
    val mykiManager = com.ssethhyy.journey.data.myki.MykiManager(
        mykiRepository,
        fareConfigRepository,
        ptvRepository,
        com.ssethhyy.journey.data.myki.MykiNotifier(context.applicationContext),
    )

    private val _planRequest = MutableStateFlow<PlanRequest?>(null)

    /** A destination the Plan tab should pick up (e.g. a saved place tapped on Favourites). */
    val planRequest: StateFlow<PlanRequest?> = _planRequest.asStateFlow()

    private val _journeyMap = MutableStateFlow<JourneyMapRequest?>(null)

    /** A planned journey to show full size on the Map tab. */
    val journeyMap: StateFlow<JourneyMapRequest?> = _journeyMap.asStateFlow()

    fun showJourneyOnMap(request: JourneyMapRequest) {
        _journeyMap.value = request
    }

    fun closeJourneyMap() {
        _journeyMap.value = null
    }

    data class TripMapRequest(
        val runRef: String,
        val mode: TransportMode,
        val directionId: Int,
        val title: String,
        val fromStopId: String?,
    )
    private val _tripMap = MutableStateFlow<TripMapRequest?>(null)
    val tripMap: StateFlow<TripMapRequest?> = _tripMap.asStateFlow()
    fun openTripMap(request: TripMapRequest) { _tripMap.value = request }
    fun closeTripMap() { _tripMap.value = null }

    private val _forYouEditRequest = MutableStateFlow(false)

    /** Settings → Customise For You: For You opens in edit mode and clears it. */
    val forYouEditRequest: StateFlow<Boolean> = _forYouEditRequest.asStateFlow()

    fun requestForYouEdit() {
        _forYouEditRequest.value = true
    }

    fun clearForYouEditRequest() {
        _forYouEditRequest.value = false
    }

    private val _rouletteRequest = MutableStateFlow<Long?>(null)

    /** Set by the For You Stop roulette shortcut; the Map tab rolls once and clears it. */
    val rouletteRequest: StateFlow<Long?> = _rouletteRequest.asStateFlow()

    fun requestRoulette() {
        _rouletteRequest.value = System.nanoTime()
    }

    fun clearRouletteRequest() {
        _rouletteRequest.value = null
    }

    private val _favouritePicker = MutableStateFlow<FavouritePickerRequest?>(null)

    /** A stop waiting for the user to choose which of its lines and directions to favourite. */
    val favouritePicker: StateFlow<FavouritePickerRequest?> = _favouritePicker.asStateFlow()

    /**
     * The star button everywhere: removes a favourite straight away, or asks which lines and directions to add
     * (the picker adds the stop directly when there is nothing to choose between).
     */
    fun toggleFavourite(stop: com.ssethhyy.journey.data.model.Stop) {
        appScope.launch {
            if (favouritesRepository.isFavourite(stop.key)) {
                favouritesRepository.removeStop(stop.key)
            } else {
                _favouritePicker.value = FavouritePickerRequest(stop, current = emptyList(), editing = false)
            }
        }
    }

    /** Change which lines and directions an existing favourite shows. */
    fun editFavouriteLines(favourite: com.ssethhyy.journey.data.repository.FavouriteStop) {
        _favouritePicker.value = FavouritePickerRequest(favourite.toStop(), current = favourite.lines, editing = true, favouriteKey = favourite.key)
    }

    fun dismissFavouritePicker() {
        _favouritePicker.value = null
    }

    fun requestPlan(request: PlanRequest) {
        _planRequest.value = request
    }

    fun consumePlanRequest(id: Long) {
        if (_planRequest.value?.id == id) _planRequest.value = null
    }

    private val _mapFocus = MutableStateFlow<MapFocusRequest?>(null)
    val mapFocus: StateFlow<MapFocusRequest?> = _mapFocus.asStateFlow()

    fun focusMap(request: MapFocusRequest) {
        _mapFocus.value = request
    }

    fun consumeMapFocus(id: Long) {
        if (_mapFocus.value?.id == id) _mapFocus.value = null
    }
}

open class JourneyApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = createContainer()
        HapticUtil.initialize(this)
        keepWidgetInSync()
        keepShortcutsInSync()
        // The Garmin watch app: starts the Connect IQ SDK when the setting is on, so the watch can reach Journey even
        // when it's closed (Garmin Connect starts the app to deliver the watch's messages).
        container.garminSync.start(container.appScope)
        if (container.mapRenderingEnabled) limitMapCache()

        // Keep runtime-configurable values (haptics, Mapbox token override) in sync with settings.
        container.appScope.launch {
            container.settingsRepository.settings
                .map { it.hapticsEnabled to it.mapboxTokenOverride }
                .distinctUntilChanged()
                .collect { (haptics, token) ->
                    HapticUtil.isAppHapticsEnabled.value = haptics
                    if (token.isNotBlank()) MapboxOptions.accessToken = token
                }
        }
    }

    /**
     * Map tiles and styles the map has loaded are kept on disk and reused instead of downloaded again (Mapbox's
     * ambient cache, shared by every map in the app). The quota keeps it to a sensible size: plenty for the places you
     * use, with the oldest tiles cleared first.
     */
    private fun limitMapCache() {
        runCatching {
            com.mapbox.common.TileStore.create().setOption(
                com.mapbox.common.TileStoreOptions.DISK_QUOTA,
                com.mapbox.bindgen.Value.valueOf(MAP_CACHE_BYTES),
            )
        }
    }

    /** Long-press shortcuts on the app icon follow your home, work and favourites (AppShortcuts). */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun keepShortcutsInSync() {
        container.appScope.launch {
            kotlinx.coroutines.flow.combine(container.placesRepository.places, container.favouritesRepository.favourites) { places, favourites -> places to favourites }
                .debounce(1_000)
                .collect { (places, favourites) ->
                    runCatching { com.ssethhyy.journey.shortcuts.AppShortcuts.refresh(this@JourneyApp, places, favourites) }
                }
        }
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun keepWidgetInSync() {
        // Refresh the widget whenever the set of favourites (or their nicknames/order) changes.
        container.appScope.launch {
            container.favouritesRepository.favourites
                .map { list -> list.map { it.key to it.displayName } }
                .distinctUntilChanged()
                .drop(1)
                .debounce(1_500)
                .collect { runCatching { WidgetRefreshWorker.refreshNow(this@JourneyApp) } }
        }
        // And when its order or contents change in Settings → Home screen widget.
        container.appScope.launch {
            container.settingsRepository.settings
                .map { it.widget }
                .distinctUntilChanged()
                .drop(1)
                .debounce(800)
                .collect { runCatching { WidgetRefreshWorker.refreshNow(this@JourneyApp) } }
        }
    }

    /** Overridden in tests to point the app at a fake PTV server. */
    protected open fun createContainer(): AppContainer = AppContainer(this, showWelcome = true)

    private companion object {
        /** 200 MB of map tiles: Melbourne and the trips you take, without filling the phone. */
        const val MAP_CACHE_BYTES = 200L * 1024 * 1024
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as JourneyApp).container
