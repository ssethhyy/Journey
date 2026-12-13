/*
 * Feature Module: Garmin watch
 * File: GarminSync.kt
 * Description: Keeps the Journey watch app up to date: the tracked trip as it changes, favourites and disruptions when
 * asked (and every 15 minutes in the background), opening the app on the watch when tracking starts, and acting on
 * what the watch asks for (link, refresh, track a departure, stop tracking).
 */

package com.ssethhyy.journey.garmin

import android.content.Context
import android.util.Log
import com.garmin.android.connectiq.IQDevice
import com.ssethhyy.journey.AppContainer
import com.ssethhyy.journey.data.foryou.ForYouDisruptions
import com.ssethhyy.journey.data.model.DepartureBoard
import com.ssethhyy.journey.data.repository.Prefs
import com.ssethhyy.journey.tracking.TrackingTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

class GarminSync(
    private val context: Context,
    private val container: AppContainer,
    private val bridge: GarminBridge,
) {
    private val sending = Mutex()
    private var lastTrackKey: String? = null
    private var lastTrackSentAt = 0L

    /** Starts following settings, tracking and the watch's requests. Call once. */
    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope) {
        val settings = container.settingsRepository
        // The setting itself: start or stop the SDK (and the background refresh).
        scope.launch {
            combine(settings.flow(Prefs.GARMIN_ENABLED), settings.flow(Prefs.GARMIN_SIMULATOR)) { on, sim -> on to sim }
                .distinctUntilChanged()
                .collect { (on, _) ->
                    if (on) bridge.restart() else bridge.stop()
                    GarminSyncWorker.schedule(context, on && settings.get(Prefs.GARMIN_BACKGROUND))
                }
        }
        scope.launch {
            settings.flow(Prefs.GARMIN_BACKGROUND).drop(1).collect { bg ->
                GarminSyncWorker.schedule(context, bg && settings.get(Prefs.GARMIN_ENABLED))
            }
        }
        // A new trip: send it, then open Journey on the watch, which shows it as soon as it starts. Waits for
        // Garmin Connect if it isn't connected yet (just after the app starts), so the trip still reaches the watch.
        scope.launch {
            container.trackingManager.target.map { it?.id }.distinctUntilChanged().drop(1).collect { id ->
                if (!settings.get(Prefs.GARMIN_ENABLED)) return@collect
                if (!bridge.isReady) {
                    withTimeoutOrNull(15_000) { bridge.state.first { it.status == GarminBridge.Status.READY } } ?: return@collect
                }
                if (id == null) {
                    sendTrack()
                    return@collect
                }
                sendSnapshot()
                if (settings.get(Prefs.GARMIN_AUTO_OPEN)) bridge.openOnWatch()
            }
        }
        // The trip as it changes: straight away when something that matters changes, otherwise every 30 s.
        scope.launch {
            combine(container.trackingManager.status, container.trackingManager.detail) { status, detail -> status to detail }
                .collect { if (enabled()) sendTrackIfChanged() }
        }
        // Favourites changed on the phone.
        scope.launch {
            container.favouritesRepository.favourites.map { list -> list.map { it.key to it.displayName } }
                .distinctUntilChanged().drop(1).debounce(2_000)
                .collect { if (enabled()) sendSnapshot() }
        }
        // What the watch asks for.
        scope.launch {
            bridge.requests.collect { (device, request) -> runCatching { handle(device, request) }.onFailure { Log.w(TAG, "Watch request failed", it) } }
        }
    }

    private suspend fun enabled() = container.settingsRepository.get(Prefs.GARMIN_ENABLED) && bridge.isReady

    private suspend fun handle(device: IQDevice, request: GarminPayload.Request) {
        val settings = container.settingsRepository
        if (!settings.get(Prefs.GARMIN_ENABLED)) return
        val linked = settings.get(Prefs.GARMIN_DEVICE_ID).toLongOrNull()
        when (request) {
            GarminPayload.Request.Link -> {
                // Linking from the watch: this watch becomes the linked one.
                bridge.saveLink(device)
                bridge.send(GarminPayload.link(Instant.now()), device)
                sendSnapshot()
            }
            GarminPayload.Request.Unlink -> if (linked == device.deviceIdentifier) bridge.clearLink()
            else -> {
                // Only the linked watch gets answers.
                if (linked != device.deviceIdentifier) {
                    bridge.send(GarminPayload.unlink(Instant.now()), device)
                    return
                }
                when (request) {
                    GarminPayload.Request.Hello -> sendSnapshot()
                    GarminPayload.Request.Untrack -> container.trackingManager.stop()
                    is GarminPayload.Request.Track -> startTracking(request)
                    else -> Unit
                }
            }
        }
    }

    /** "Track this" from a stop on the watch. */
    private suspend fun startTracking(request: GarminPayload.Request.Track) {
        val fav = container.favouritesRepository.favourites.first().firstOrNull { it.key == request.stopKey } ?: return
        val board = runCatching { container.ptvRepository.departures(fav.mode, fav.stopId, maxResults = DEPARTURES_PER_STOP) }.getOrNull() ?: return
        val departure = board.departures.firstOrNull { it.runRef == request.runRef } ?: return
        val target = TrackingTarget.Service(
            runRef = request.runRef,
            mode = fav.mode,
            stopId = fav.stopId,
            stopName = fav.displayName,
            routeLabel = departure.route?.badgeLabel.orEmpty(),
            headsign = departure.headsign,
        )
        // Android may not let a foreground service start while Journey is in the background; the watch hears nothing
        // new then, and the trip can be started on the phone.
        runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { container.trackingManager.start(target) } }
            .onFailure { Log.w(TAG, "Couldn't start tracking from the watch", it) }
    }

    // ---- Sending -------------------------------------------------------------------------------------------

    private fun trackMap(now: Instant): Map<String, Any?>? {
        val manager = container.trackingManager
        val target = manager.target.value ?: return null
        val status = manager.status.value ?: return null
        return GarminPayload.track(target, status, manager.detail.value.copy(disruption = trackedDisruption), now)
    }

    @Volatile
    private var trackedDisruption: String? = null

    private suspend fun sendTrackIfChanged() {
        val now = Instant.now()
        val track = trackMap(now)
        // What changes the watch's picture beyond the countdown it runs itself.
        val key = track?.let { t -> listOf("id", "at", "ph", "dl", "lv", "pf", "aid", "st", "ln").joinToString("|") { "${t[it]}" } }
        val due = System.currentTimeMillis() - lastTrackSentAt > TRACK_REFRESH_MS
        if (key == lastTrackKey && !due) return
        lastTrackKey = key
        sendTrack(track, now)
    }

    private suspend fun sendTrack(track: Map<String, Any?>? = trackMap(Instant.now()), now: Instant = Instant.now()) {
        sending.withLock {
            lastTrackSentAt = System.currentTimeMillis()
            bridge.send(GarminPayload.trackOnly(now, track))
        }
    }

    /** Everything: the trip, favourites with their next departures, and disruptions that matter. */
    suspend fun sendSnapshot(): Boolean {
        if (!bridge.isReady) return false
        val payload = buildSnapshot()
        return sending.withLock {
            lastTrackSentAt = System.currentTimeMillis()
            bridge.send(payload)
        }
    }

    suspend fun buildSnapshot(): Map<String, Any?> = coroutineScope {
        val now = Instant.now()
        val favourites = container.favouritesRepository.favourites.first().take(GarminPayload.MAX_FAVOURITES)
        val ptv = container.ptvRepository
        val boards: Map<String, DepartureBoard> = favourites.map { fav ->
            async { fav.key to runCatching { ptv.departures(fav.mode, fav.stopId, maxResults = DEPARTURES_PER_STOP) }.getOrNull() }
        }.awaitAll().mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
        val network = runCatching { ptv.disruptions() }.getOrDefault(emptyList())
        val config = runCatching { container.forYouRepository.current().disruptions }.getOrNull()
            ?: com.ssethhyy.journey.data.foryou.DisruptionsConfig()
        val relevant = ForYouDisruptions.select(network, favourites, boards, config.copy(scope = com.ssethhyy.journey.data.foryou.DisruptionScope.FAVOURITES))
        // A disruption on the tracked line, for the tracking screen.
        val trackedRoute = container.trackingManager.detail.value.departure?.route?.key
        trackedDisruption = trackedRoute?.let { key -> network.firstOrNull { d -> d.routes.any { it.key == key } && ForYouDisruptions.isMajor(d) }?.title }
        GarminPayload.snapshot(
            now = now,
            track = trackMap(now),
            favourites = GarminPayload.favourites(favourites, boards, now),
            disruptions = GarminPayload.disruptions(relevant),
            // The last fix any app got: instant and never turns on GPS. Only when the user shares it.
            here = if (container.settingsRepository.get(Prefs.GARMIN_SHARE_LOCATION))
                runCatching { container.locationProvider.lastKnownLocation() }.getOrNull() else null,
        )
    }

    /** Links [watch] from the phone's Settings. */
    suspend fun linkFromPhone(watch: WatchDevice): Boolean {
        val device = bridge.deviceFor(watch)
        bridge.saveLink(device)
        val ok = bridge.send(GarminPayload.link(Instant.now()), device)
        if (ok) sendSnapshot()
        bridge.checkInstalled()
        return ok
    }

    suspend fun unlinkFromPhone() {
        bridge.linkedDevice()?.let { bridge.send(GarminPayload.unlink(Instant.now()), it) }
        bridge.clearLink()
    }

    companion object {
        private const val TAG = "GarminSync"
        private const val DEPARTURES_PER_STOP = 10
        private const val TRACK_REFRESH_MS = 30_000L
    }
}
