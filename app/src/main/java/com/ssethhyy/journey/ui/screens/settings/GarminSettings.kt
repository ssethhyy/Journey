/*
 * Feature Module: Settings
 * File: GarminSettings.kt
 * Description: Settings → Garmin watch: which watch is linked, linking one from the phone, and whether the Journey app
 * is on it.
 */

package com.ssethhyy.journey.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.repository.Prefs
import com.ssethhyy.journey.garmin.GarminBridge
import com.ssethhyy.journey.ui.components.ActionItem
import com.ssethhyy.journey.ui.components.Sym
import kotlinx.coroutines.launch

@Composable
internal fun GarminLinkSetting(scope: SettingsScope) {
    val container = scope.context.appContainer
    val bridge = container.garminBridge
    val state by bridge.state.collectAsStateWithLifecycle()
    val linkedName = scope.values[Prefs.GARMIN_DEVICE_NAME]
    val linked = scope.values[Prefs.GARMIN_DEVICE_ID].isNotBlank()
    val coroutines = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }

    LaunchedEffect(state.status, linked) {
        if (state.status == GarminBridge.Status.READY) {
            bridge.refreshDevices()
            if (linked) bridge.checkInstalled()
        }
    }

    val description = when (state.status) {
        GarminBridge.Status.OFF, GarminBridge.Status.STARTING -> "Connecting to Garmin Connect…"
        GarminBridge.Status.NEEDS_GARMIN_CONNECT -> "Install or update Garmin Connect, then come back"
        GarminBridge.Status.FAILED -> "Couldn't reach Garmin Connect. Tap to try again"
        GarminBridge.Status.READY -> when {
            !linked -> "Choose your watch, or link from the watch: Journey → Settings → Journey link"
            state.appInstalled == false -> "$linkedName · Journey isn't on this watch yet: tap to get the watch app"
            state.linkedConnected -> "$linkedName · connected"
            else -> "$linkedName · not connected right now"
        }
    }
    ActionItem(
        icon = Sym.SyncAlt,
        title = if (linked) "Linked watch" else "Link a watch",
        description = description,
        onClick = {
            when (state.status) {
                GarminBridge.Status.FAILED, GarminBridge.Status.OFF -> bridge.restart()
                GarminBridge.Status.READY -> if (linked && state.appInstalled == false) openGarminRelease(scope) else picking = true
                else -> Unit
            }
        },
    )

    if (picking) {
        val devices = remember(state.devices) { state.devices }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Your Garmin watch") },
            text = {
                Column {
                    if (devices.isEmpty()) {
                        Text("No watches yet. Pair your Forerunner in the Garmin Connect app first.")
                    }
                    devices.forEach { watch ->
                        Text(
                            text = watch.name + if (watch.connected) " · connected" else "",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    picking = false
                                    coroutines.launch {
                                        val ok = container.garminSync.linkFromPhone(watch)
                                        scope.toast(if (ok) "Linked with ${watch.name}" else "Linked. Open Journey on the watch to finish")
                                    }
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { picking = false }) { Text("Cancel") }
            },
            dismissButton = if (linked) {
                {
                    TextButton(onClick = {
                        picking = false
                        coroutines.launch {
                            container.garminSync.unlinkFromPhone()
                            scope.toast("Watch unlinked")
                        }
                    }) { Text("Unlink") }
                }
            } else null,
        )
    }
}

/** Opens the newest Journey for Garmin release on GitHub (the watch app isn't on the Connect IQ store). */
internal fun openGarminRelease(scope: SettingsScope) {
    val container = scope.context.appContainer
    container.appScope.launch {
        val url = container.updateManager.garminReleaseUrl()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { openLink(scope.context, url) }
    }
}
