/*
 * Feature Module: Garmin watch
 * File: GarminBridge.kt
 * Description: The connection to the Journey app on a Garmin watch, through the Connect IQ Mobile SDK (and so through
 * Garmin Connect on the phone): starting the SDK, the linked watch, sending messages, opening the app on the watch and
 * hearing what the watch asks for.
 *
 * Messages from the watch can arrive with Journey closed: Garmin Connect binds the SDK's IQGarminBindingService, which
 * starts the app process, and JourneyApp starts the bridge (when the setting is on), which registers for app events.
 */

package com.ssethhyy.journey.garmin

import android.content.Context
import android.util.Log
import com.garmin.android.connectiq.ConnectIQ
import com.garmin.android.connectiq.IQApp
import com.garmin.android.connectiq.IQDevice
import com.ssethhyy.journey.BuildConfig
import com.ssethhyy.journey.data.repository.Prefs
import com.ssethhyy.journey.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** A Garmin watch Garmin Connect knows about. */
data class WatchDevice(val id: Long, val name: String, val connected: Boolean)

class GarminBridge(
    private val context: Context,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    enum class Status { OFF, STARTING, READY, NEEDS_GARMIN_CONNECT, FAILED }

    data class State(
        val status: Status = Status.OFF,
        /** Watches paired in Garmin Connect. */
        val devices: List<WatchDevice> = emptyList(),
        /** The linked watch is connected to the phone right now. */
        val linkedConnected: Boolean = false,
        /** Whether the Journey app is on the linked watch (null until asked). */
        val appInstalled: Boolean? = null,
        /** The last message reached the watch. */
        val lastSendOk: Boolean? = null,
        val lastSentAt: Long = 0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _requests = MutableSharedFlow<Pair<IQDevice, GarminPayload.Request>>(extraBufferCapacity = 16)

    /** What the watch asked for, and which watch asked. */
    val requests: SharedFlow<Pair<IQDevice, GarminPayload.Request>> = _requests.asSharedFlow()

    private var ciq: ConnectIQ? = null
    private val app = IQApp(APP_ID)
    private val registered = mutableSetOf<Long>()

    val isReady: Boolean get() = _state.value.status == Status.READY

    /** Starts the SDK (no-op when already started). Call on the main thread. */
    fun start() {
        if (ciq != null) return
        scope.launch(Dispatchers.Main) {
            val simulator = BuildConfig.DEBUG && settings.get(Prefs.GARMIN_SIMULATOR)
            val type = if (simulator) ConnectIQ.IQConnectType.TETHERED else ConnectIQ.IQConnectType.WIRELESS
            val instance = runCatching { ConnectIQ.getInstance(context.applicationContext, type) }.getOrNull()
            if (instance == null) {
                _state.update { it.copy(status = Status.FAILED) }
                return@launch
            }
            ciq = instance
            linkedDevice()
            _state.update { it.copy(status = Status.STARTING) }
            runCatching {
                instance.initialize(context.applicationContext, false, object : ConnectIQ.ConnectIQListener {
                    override fun onSdkReady() {
                        _state.update { it.copy(status = Status.READY) }
                        onReady(instance)
                    }

                    override fun onInitializeError(status: ConnectIQ.IQSdkErrorStatus) {
                        Log.w(TAG, "Connect IQ didn't start: $status")
                        val needsGcm = status == ConnectIQ.IQSdkErrorStatus.GCM_NOT_INSTALLED || status == ConnectIQ.IQSdkErrorStatus.GCM_UPGRADE_NEEDED
                        _state.update { it.copy(status = if (needsGcm) Status.NEEDS_GARMIN_CONNECT else Status.FAILED) }
                        ciq = null
                    }

                    override fun onSdkShutDown() {
                        _state.update { State() }
                    }
                })
            }.onFailure {
                Log.w(TAG, "Connect IQ didn't start", it)
                _state.update { s -> s.copy(status = Status.FAILED) }
                ciq = null
            }
        }
    }

    /** Stops the SDK (the setting was turned off). */
    fun stop() {
        val instance = ciq ?: return
        ciq = null
        registered.clear()
        scope.launch(Dispatchers.Main) {
            runCatching { instance.unregisterAllForEvents() }
            runCatching { instance.shutdown(context.applicationContext) }
            _state.value = State()
        }
    }

    /** Restarts with the other connection type (simulator setting changed). */
    fun restart() {
        stop()
        scope.launch(Dispatchers.Main) { start() }
    }

    private fun onReady(instance: ConnectIQ) {
        // Messages from the watch, from any device, even with Journey closed.
        runCatching { instance.registerForAppEvents(appListener) }
        runCatching { instance.registerAppToUseBinderService(APP_ID) }
        refreshDevices()
    }

    private val appListener = ConnectIQ.IQApplicationEventListener { device, _, message, status ->
        if (status != ConnectIQ.IQMessageStatus.SUCCESS) return@IQApplicationEventListener
        val request = message.firstNotNullOfOrNull { GarminPayload.parseRequest(it) } ?: return@IQApplicationEventListener
        _requests.tryEmit(device to request)
    }

    /** Watches paired in Garmin Connect, with which are connected now. */
    fun refreshDevices(): List<WatchDevice> {
        val instance = ciq ?: return emptyList()
        if (!isReady) return emptyList()
        val known = runCatching { instance.knownDevices.orEmpty() }.getOrDefault(emptyList())
        val devices = known.map { d ->
            val status = runCatching { instance.getDeviceStatus(d) }.getOrNull()
            WatchDevice(d.deviceIdentifier, d.friendlyName ?: "Garmin watch", status == IQDevice.IQDeviceStatus.CONNECTED)
        }
        // Per-device registration too: the simulator connection only delivers messages that way.
        known.forEach { d ->
            if (registered.add(d.deviceIdentifier)) {
                runCatching { instance.registerForAppEvents(d, app, appListener) }
                runCatching {
                    instance.registerForDeviceEvents(d) { device, status ->
                        _state.update { s ->
                            s.copy(
                                devices = s.devices.map { if (it.id == device.deviceIdentifier) it.copy(connected = status == IQDevice.IQDeviceStatus.CONNECTED) else it },
                                linkedConnected = if (device.deviceIdentifier == linkedId()) status == IQDevice.IQDeviceStatus.CONNECTED else s.linkedConnected,
                            )
                        }
                    }
                }
            }
        }
        val linked = linkedId()
        _state.update { s -> s.copy(devices = devices, linkedConnected = devices.any { it.id == linked && it.connected }) }
        return devices
    }

    private fun linkedId(): Long? = cachedLinkedId

    @Volatile
    private var cachedLinkedId: Long? = null

    /** The linked watch, from settings. */
    suspend fun linkedDevice(): IQDevice? {
        val id = settings.get(Prefs.GARMIN_DEVICE_ID).toLongOrNull() ?: return null.also { cachedLinkedId = null }
        cachedLinkedId = id
        return IQDevice(id, settings.get(Prefs.GARMIN_DEVICE_NAME).ifBlank { "Garmin watch" })
    }

    /** Sends [payload] to [device] (the linked watch by default). True once the watch has it. */
    suspend fun send(payload: Map<String, Any?>, device: IQDevice? = null): Boolean {
        val instance = ciq ?: return false
        if (!isReady) return false
        val target = device ?: linkedDevice() ?: return false
        val ok = withTimeoutOrNull(SEND_TIMEOUT_MS) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val started = runCatching {
                        instance.sendMessage(target, app, payload) { _, _, status ->
                            if (cont.isActive) cont.resume(status == ConnectIQ.IQMessageStatus.SUCCESS)
                        }
                    }
                    if (started.isFailure && cont.isActive) {
                        Log.w(TAG, "Couldn't send to the watch", started.exceptionOrNull())
                        cont.resume(false)
                    }
                }
            }
        } ?: false
        _state.update { it.copy(lastSendOk = ok, lastSentAt = System.currentTimeMillis()) }
        return ok
    }

    /** Asks the linked watch to open Journey (the watch asks the wearer first). */
    suspend fun openOnWatch() {
        val instance = ciq ?: return
        if (!isReady) return
        val device = linkedDevice() ?: return
        withContext(Dispatchers.Main) {
            runCatching {
                instance.getApplicationInfo(APP_ID, device, object : ConnectIQ.IQApplicationInfoListener {
                    override fun onApplicationInfoReceived(info: IQApp) {
                        _state.update { it.copy(appInstalled = true) }
                        runCatching {
                            instance.openApplication(device, info) { _, _, status -> Log.i(TAG, "Open on watch: $status") }
                        }
                    }

                    override fun onApplicationNotInstalled(applicationId: String) {
                        _state.update { it.copy(appInstalled = false) }
                    }
                })
            }.onFailure { Log.w(TAG, "Couldn't open the watch app", it) }
        }
    }

    /** Checks whether the Journey app is on the linked watch. */
    suspend fun checkInstalled() {
        val instance = ciq ?: return
        if (!isReady) return
        val device = linkedDevice() ?: return
        withContext(Dispatchers.Main) {
            runCatching {
                instance.getApplicationInfo(APP_ID, device, object : ConnectIQ.IQApplicationInfoListener {
                    override fun onApplicationInfoReceived(info: IQApp) = _state.update { it.copy(appInstalled = true) }
                    override fun onApplicationNotInstalled(applicationId: String) = _state.update { it.copy(appInstalled = false) }
                })
            }
        }
    }

    /** Opens the Connect IQ store page for the watch app. */
    fun openStore() {
        runCatching { ciq?.openStore(STORE_ID) }
    }

    /** Saves [device] as the linked watch. */
    suspend fun saveLink(device: IQDevice) {
        settings.set(Prefs.GARMIN_DEVICE_ID, device.deviceIdentifier.toString())
        settings.set(Prefs.GARMIN_DEVICE_NAME, device.friendlyName.orEmpty().ifBlank { "Garmin watch" })
        cachedLinkedId = device.deviceIdentifier
        refreshDevices()
    }

    suspend fun clearLink() {
        settings.set(Prefs.GARMIN_DEVICE_ID, "")
        settings.set(Prefs.GARMIN_DEVICE_NAME, "")
        cachedLinkedId = null
        _state.update { it.copy(linkedConnected = false, appInstalled = null) }
    }

    fun deviceFor(watch: WatchDevice) = IQDevice(watch.id, watch.name)

    companion object {
        private const val TAG = "GarminBridge"

        /** The watch app's id, from garmin-app/manifest.xml. */
        const val APP_ID = "59eb768876d64012a7c04e875b03cebb"

        /** The app's id on the Connect IQ store, once it's published (the store gives it; until then this is the app id). */
        const val STORE_ID = APP_ID

        private const val SEND_TIMEOUT_MS = 20_000L
    }
}
