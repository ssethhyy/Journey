/*
 * Feature Module: Garmin watch
 * File: GarminSyncWorker.kt
 * Description: Every 15 minutes (Settings → Garmin watch → Keep the watch up to date), sends favourites and disruptions
 * to the watch so what it has saved stays fresh, even with Journey closed.
 */

package com.ssethhyy.journey.garmin

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.repository.Prefs
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

class GarminSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = applicationContext.appContainer
        if (!container.settingsRepository.get(Prefs.GARMIN_ENABLED)) return Result.success()
        if (container.settingsRepository.get(Prefs.GARMIN_DEVICE_ID).isBlank()) return Result.success()
        container.garminBridge.start()
        // The SDK starts asynchronously.
        var waited = 0
        while (!container.garminBridge.isReady && waited < 10_000) {
            delay(500)
            waited += 500
        }
        if (!container.garminBridge.isReady) return Result.success()
        container.garminSync.sendSnapshot()
        return Result.success()
    }

    companion object {
        private const val NAME = "garmin_sync"

        fun schedule(context: Context, on: Boolean) {
            val wm = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
            if (!on) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<GarminSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
