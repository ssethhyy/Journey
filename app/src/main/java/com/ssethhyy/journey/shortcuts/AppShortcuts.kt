/*
 * Feature Module: Shortcuts
 * File: AppShortcuts.kt
 * Description: The shortcuts you get by long-pressing Journey's icon: plan home or to work, your favourite stops,
 * Nearby and Search.
 *
 * They're dynamic shortcuts, kept up to date as your places and favourites change, in the order that matters most:
 * home and work first (when they're set), then your favourites, then Nearby and Search, as many as the launcher shows.
 * Each opens the app with an extra saying what to do ([ShortcutAction]); MainActivity hands it to the navigator.
 */

package com.ssethhyy.journey.shortcuts

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.ssethhyy.journey.MainActivity
import com.ssethhyy.journey.data.model.Stop
import com.ssethhyy.journey.data.model.TransportMode
import com.ssethhyy.journey.data.repository.FavouriteStop
import com.ssethhyy.journey.data.repository.PlaceIcon
import com.ssethhyy.journey.data.repository.SavedPlace

/** What a shortcut asks the app to do. */
sealed interface ShortcutAction {
    data object Nearby : ShortcutAction
    data object Search : ShortcutAction
    /** Plan a trip to the saved place with this id. */
    data class PlanTo(val placeId: String) : ShortcutAction
    /** Show this stop on the map. */
    data class OpenStop(val stop: Stop) : ShortcutAction
}

/** One shortcut, before it becomes Android's: what it says, its picture and what it does. */
data class ShortcutSpec(val id: String, val label: String, val longLabel: String, val icon: String, val tint: Int, val action: ShortcutAction)

object AppShortcuts {
    const val EXTRA_ACTION = "com.ssethhyy.journey.shortcut.ACTION"
    private const val EXTRA_PLACE_ID = "com.ssethhyy.journey.shortcut.PLACE_ID"
    private const val EXTRA_STOP_ID = "com.ssethhyy.journey.shortcut.STOP_ID"
    private const val EXTRA_ROUTE_TYPE = "com.ssethhyy.journey.shortcut.ROUTE_TYPE"
    private const val EXTRA_NAME = "com.ssethhyy.journey.shortcut.NAME"
    private const val EXTRA_SUBURB = "com.ssethhyy.journey.shortcut.SUBURB"
    private const val EXTRA_LAT = "com.ssethhyy.journey.shortcut.LAT"
    private const val EXTRA_LON = "com.ssethhyy.journey.shortcut.LON"

    private const val APP_TINT = 0xFF3F6837.toInt()

    /**
     * The shortcuts to offer, most useful first, at most [max]: home and work (when set), then favourites, then
     * Nearby and Search.
     */
    fun specs(places: List<SavedPlace>, favourites: List<FavouriteStop>, max: Int): List<ShortcutSpec> {
        val list = mutableListOf<ShortcutSpec>()
        places.firstOrNull { it.icon == PlaceIcon.HOME }?.let {
            list += ShortcutSpec("plan_home", "Home", "Plan a trip home", "rounded_home", APP_TINT, ShortcutAction.PlanTo(it.id))
        }
        places.firstOrNull { it.icon == PlaceIcon.WORK }?.let {
            list += ShortcutSpec("plan_work", "Work", "Plan a trip to work", "rounded_work", APP_TINT, ShortcutAction.PlanTo(it.id))
        }
        val fixed = listOf(
            ShortcutSpec("nearby", "Nearby", "Stops near you", "rounded_near_me", APP_TINT, ShortcutAction.Nearby),
            ShortcutSpec("search", "Search", "Search stops and lines", "rounded_search", APP_TINT, ShortcutAction.Search),
        )
        // Favourites fill what's left after keeping room for Nearby and Search.
        val room = (max - list.size - fixed.size).coerceAtLeast(0)
        favourites
            .filter { it.latitude != 0.0 || it.longitude != 0.0 }
            .distinctBy { it.stopId to it.routeType }
            .take(room)
            .forEach { fav ->
                val mode = TransportMode.fromRouteType(fav.routeType)
                list += ShortcutSpec(
                    id = "stop_${fav.routeType}_${fav.stopId}",
                    label = fav.nickname?.takeIf { it.isNotBlank() } ?: fav.name,
                    longLabel = fav.name,
                    icon = iconFor(mode),
                    tint = tintFor(mode),
                    action = ShortcutAction.OpenStop(Stop(fav.stopId, mode, fav.name, fav.suburb, fav.latitude, fav.longitude)),
                )
            }
        return (list + fixed).take(max)
    }

    /** Keeps the launcher's shortcuts in step with [places] and [favourites]. */
    fun refresh(context: Context, places: List<SavedPlace>, favourites: List<FavouriteStop>) {
        val max = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceIn(1, 5).coerceAtMost(4)
        val shortcuts = specs(places, favourites, max).mapIndexed { rank, spec ->
            ShortcutInfoCompat.Builder(context, spec.id)
                .setShortLabel(spec.label.take(24))
                .setLongLabel(spec.longLabel.take(40))
                .setIcon(icon(context, spec.icon, spec.tint))
                .setIntent(intent(context, spec.action))
                .setRank(rank)
                .build()
        }
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts) }
    }

    /** The intent a shortcut opens the app with. */
    fun intent(context: Context, action: ShortcutAction): Intent =
        Intent(context, MainActivity::class.java).apply {
            this.action = Intent.ACTION_VIEW
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            when (action) {
                ShortcutAction.Nearby -> putExtra(EXTRA_ACTION, "nearby")
                ShortcutAction.Search -> putExtra(EXTRA_ACTION, "search")
                is ShortcutAction.PlanTo -> putExtra(EXTRA_ACTION, "plan").putExtra(EXTRA_PLACE_ID, action.placeId)
                is ShortcutAction.OpenStop -> putExtra(EXTRA_ACTION, "stop")
                    .putExtra(EXTRA_STOP_ID, action.stop.id)
                    .putExtra(EXTRA_ROUTE_TYPE, action.stop.mode.routeType)
                    .putExtra(EXTRA_NAME, action.stop.name)
                    .putExtra(EXTRA_SUBURB, action.stop.suburb)
                    .putExtra(EXTRA_LAT, action.stop.latitude)
                    .putExtra(EXTRA_LON, action.stop.longitude)
            }
        }

    /** What a shortcut's intent asks for, or null when it isn't one. */
    fun actionFrom(intent: Intent?): ShortcutAction? = when (intent?.getStringExtra(EXTRA_ACTION)) {
        "nearby" -> ShortcutAction.Nearby
        "search" -> ShortcutAction.Search
        "plan" -> intent.getStringExtra(EXTRA_PLACE_ID)?.let { ShortcutAction.PlanTo(it) }
        "stop" -> ShortcutAction.OpenStop(
            Stop(
                id = intent.getIntExtra(EXTRA_STOP_ID, -1),
                mode = TransportMode.fromRouteType(intent.getIntExtra(EXTRA_ROUTE_TYPE, 0)),
                name = intent.getStringExtra(EXTRA_NAME).orEmpty(),
                suburb = intent.getStringExtra(EXTRA_SUBURB),
                latitude = intent.getDoubleExtra(EXTRA_LAT, 0.0),
                longitude = intent.getDoubleExtra(EXTRA_LON, 0.0),
            ),
        ).takeIf { it.stop.id >= 0 }
        else -> null
    }

    /** Tells the launcher a shortcut was used, so it can rank it. */
    fun reportUsed(context: Context, intent: Intent?) {
        val id = when (val action = actionFrom(intent)) {
            ShortcutAction.Nearby -> "nearby"
            ShortcutAction.Search -> "search"
            is ShortcutAction.PlanTo -> null
            is ShortcutAction.OpenStop -> "stop_${action.stop.mode.routeType}_${action.stop.id}"
            null -> null
        } ?: return
        runCatching { ShortcutManagerCompat.reportShortcutUsed(context, id) }
    }

    private fun iconFor(mode: TransportMode): String = when (mode) {
        TransportMode.TRAIN, TransportMode.VLINE -> "rounded_train"
        TransportMode.TRAM -> "rounded_tram"
        TransportMode.BUS, TransportMode.NIGHT_BUS -> "rounded_directions_bus"
    }

    private fun tintFor(mode: TransportMode): Int = when (mode) {
        TransportMode.TRAIN -> 0xFF0072CE.toInt()
        TransportMode.TRAM -> 0xFF78BE20.toInt()
        TransportMode.BUS, TransportMode.NIGHT_BUS -> 0xFFFF8200.toInt()
        TransportMode.VLINE -> 0xFF8F1A95.toInt()
    }

    /** An adaptive icon: the symbol in white on a coloured background, the way launchers expect shortcut icons. */
    private fun icon(context: Context, symbol: String, tint: Int): IconCompat {
        val size = (108 * context.resources.displayMetrics.density).toInt().coerceAtLeast(108)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), Paint().apply { color = tint })
        val id = com.ssethhyy.journey.ui.components.symbolResId(context, symbol)
        ContextCompat.getDrawable(context, id)?.mutate()?.let { drawable ->
            drawable.setTint(0xFFFFFFFF.toInt())
            val glyph = (size * 0.40f).toInt()
            val left = (size - glyph) / 2
            drawable.setBounds(left, left, left + glyph, left + glyph)
            drawable.draw(canvas)
        }
        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }
}
