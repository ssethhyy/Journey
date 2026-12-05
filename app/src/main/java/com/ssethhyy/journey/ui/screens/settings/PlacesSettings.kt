/*
 * Feature Module: Settings
 * File: PlacesSettings.kt
 * Description: Settings → Your places and lines: which saved places matter for suggestions and in what order, and
 * your primary lines (any mode, either or both directions), in order.
 *
 * Both lists reorder by dragging a row's handle (or by the accessibility actions "Move up" and "Move down"). Places
 * have a switch: off means the place is only there for quick planning (a gym off the network, say), so stops and
 * For You don't suggest services to it. Lines are added by searching, then choosing a direction.
 */

package com.ssethhyy.journey.ui.screens.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.model.Route
import com.ssethhyy.journey.data.model.RouteDirection
import com.ssethhyy.journey.data.places.PlacePriority
import com.ssethhyy.journey.data.places.PrimaryLine
import com.ssethhyy.journey.data.repository.Prefs
import com.ssethhyy.journey.ui.components.LeadingIcon
import com.ssethhyy.journey.ui.components.ModePictogram
import com.ssethhyy.journey.ui.components.Sym
import com.ssethhyy.journey.ui.components.vector
import com.ssethhyy.journey.utils.HapticUtil
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** A row in a reorderable list. */
private data class OrderRow(
    val key: String,
    val title: String,
    val subtitle: String?,
    val leading: @Composable () -> Unit,
    /** Shown (on) or not; null for rows without a switch. */
    val on: Boolean? = null,
)

@Composable
internal fun PlacePrioritySetting(scope: SettingsScope) {
    val places by scope.context.appContainer.placesRepository.places.collectAsState(initial = emptyList())
    val order = scope.values[Prefs.PLACE_ORDER]
    val hidden = scope.values[Prefs.PLACE_HIDDEN].toSet()
    val ranked = remember(places, order) { PlacePriority.all(places, order) }
    SettingsBlock(
        icon = Sym.Home,
        title = "Your places, in order",
        subtitle = if (ranked.isEmpty()) {
            "Save Home, Work and other places on For You and they show here"
        } else {
            "Drag to choose which come first at stops and on For You. Switch off places you don't catch a service to"
        },
    ) {
        ReorderableRows(
            rows = ranked.map { p ->
                OrderRow(p.id, p.name, p.address ?: p.icon.label, leading = {
                    Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Icon(p.vector, null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                    }
                }, on = p.id !in hidden)
            },
            onReorder = { keys -> scope.save(Prefs.PLACE_ORDER, keys) },
            onSwitch = { key, on -> scope.save(Prefs.PLACE_HIDDEN, if (on) (hidden - key).toList() else (hidden + key).toList()) },
        )
    }
}

@Composable
internal fun PrimaryLinesSetting(scope: SettingsScope) {
    val lines = remember(scope.values[Prefs.PRIMARY_LINES]) { PrimaryLine.decodeAll(scope.values[Prefs.PRIMARY_LINES]) }
    var adding by remember { mutableStateOf(false) }
    SettingsBlock(
        icon = Sym.Star,
        title = "Primary lines",
        subtitle = if (lines.isEmpty()) "Lines you want first at any stop they leave from, like Hurstbridge or 86" else "Drag to reorder; they come first in this order",
    ) {
        ReorderableRows(
            rows = lines.map { line ->
                val mode = com.ssethhyy.journey.data.model.TransportMode.entries.firstOrNull { it.routeType == line.routeType }
                OrderRow(line.key, line.label, line.directionName?.let { "Towards $it" } ?: "Both directions", leading = {
                    if (mode != null) ModePictogram(mode, size = 28.dp)
                })
            },
            onReorder = { keys -> scope.save(Prefs.PRIMARY_LINES, keys.mapNotNull { k -> lines.firstOrNull { it.key == k }?.encode() }) },
            onRemove = { key -> scope.save(Prefs.PRIMARY_LINES, lines.filterNot { it.key == key }.map { it.encode() }) },
        )
        TextButton(onClick = { adding = true }, modifier = Modifier.padding(start = 8.dp)) {
            Icon(Sym.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add a line")
        }
    }
    if (adding) {
        AddLineDialog(
            scope = scope,
            onDismiss = { adding = false },
            onAdd = { line ->
                adding = false
                scope.save(Prefs.PRIMARY_LINES, (lines.filterNot { it.key == line.key } + line).map { it.encode() })
            },
        )
    }
}

@Composable
private fun SettingsBlock(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceBright).padding(top = 12.dp, bottom = 8.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            LeadingIcon(icon)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(6.dp))
        content()
    }
}

/** Rows reordered by dragging the handle; each may have a switch or a remove button. */
@Composable
private fun ReorderableRows(
    rows: List<OrderRow>,
    onReorder: (List<String>) -> Unit,
    onSwitch: ((String, Boolean) -> Unit)? = null,
    onRemove: ((String) -> Unit)? = null,
) {
    val view = LocalView.current
    val rowHeight = 60.dp
    val rowPx = with(LocalDensity.current) { rowHeight.toPx() }
    var order by remember(rows.map { it.key to it.on }) { mutableStateOf(rows) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val target = if (dragIndex < 0) -1 else (dragIndex + (dragOffset / rowPx).roundToInt()).coerceIn(0, order.lastIndex)

    fun move(from: Int, to: Int) {
        if (from == to || from !in order.indices) return
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        onReorder(order.map { it.key })
    }

    Column(Modifier.padding(horizontal = 8.dp)) {
        order.forEachIndexed { index, row ->
            val shift = when {
                dragIndex < 0 || index == dragIndex -> 0f
                index in (dragIndex + 1)..target -> -rowPx
                index in target until dragIndex -> rowPx
                else -> 0f
            }
            val animatedShift by animateFloatAsState(shift, label = "reorder_shift")
            val lifted = index == dragIndex
            Row(
                Modifier
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer { translationY = if (lifted) dragOffset else animatedShift }
                    .fillMaxWidth()
                    .height(rowHeight)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (lifted) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceBright)
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction("Move up") { move(index, (index - 1).coerceAtLeast(0)); true },
                            CustomAccessibilityAction("Move down") { move(index, (index + 1).coerceAtMost(order.lastIndex)); true },
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(48.dp).pointerInput(order) {
                        detectDragGestures(
                            onDragStart = {
                                HapticUtil.performHeavyHaptic(view)
                                dragIndex = index
                                dragOffset = 0f
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                val before = (dragIndex + (dragOffset / rowPx).roundToInt()).coerceIn(0, order.lastIndex)
                                dragOffset += amount.y
                                val after = (dragIndex + (dragOffset / rowPx).roundToInt()).coerceIn(0, order.lastIndex)
                                if (before != after) HapticUtil.performMicroHaptic(view)
                            },
                            onDragEnd = {
                                val to = (dragIndex + (dragOffset / rowPx).roundToInt()).coerceIn(0, order.lastIndex)
                                val from = dragIndex
                                dragIndex = -1
                                dragOffset = 0f
                                move(from, to)
                                HapticUtil.performLightHaptic(view)
                            },
                            onDragCancel = {
                                dragIndex = -1
                                dragOffset = 0f
                            },
                        )
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Sym.DragIndicator, contentDescription = "Drag to reorder ${row.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                row.leading()
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).graphicsLayer { alpha = if (row.on == false) 0.5f else 1f }) {
                    Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    row.subtitle?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (row.on != null && onSwitch != null) {
                    Switch(checked = row.on, onCheckedChange = { onSwitch(row.key, it) }, modifier = Modifier.padding(end = 8.dp))
                }
                if (onRemove != null) {
                    androidx.compose.material3.IconButton(onClick = { onRemove(row.key) }) {
                        Icon(Sym.Close, contentDescription = "Remove ${row.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Search for a line, then choose a direction (or both). */
@Composable
private fun AddLineDialog(scope: SettingsScope, onDismiss: () -> Unit, onAdd: (PrimaryLine) -> Unit) {
    val container = scope.context.appContainer
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Route>>(emptyList()) }
    var picked by remember { mutableStateOf<Route?>(null) }
    var directions by remember { mutableStateOf<List<RouteDirection>?>(null) }
    LaunchedEffect(query) {
        if (query.trim().length < 2) {
            results = emptyList()
            return@LaunchedEffect
        }
        delay(300)
        results = runCatching { container.ptvRepository.search(query).routes }.getOrDefault(emptyList()).take(20)
    }
    LaunchedEffect(picked) {
        val route = picked ?: return@LaunchedEffect
        directions = null
        directions = runCatching { container.ptvRepository.routeDetails(route.id).directions }.getOrDefault(emptyList())
    }
    val route = picked
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (route == null) "Add a line" else "Which way?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (route == null) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Line name or number") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(results, key = { it.key }) { r ->
                            ChoiceRow(r.mode, r.displayName, r.mode.label) { picked = r }
                        }
                    }
                } else {
                    val dirs = directions
                    if (dirs == null) {
                        Text("Loading directions…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        ChoiceRow(route.mode, "Both directions", route.displayName) {
                            onAdd(PrimaryLine(route.mode.routeType, route.id, null, lineLabel(route)))
                        }
                        dirs.forEach { d ->
                            ChoiceRow(route.mode, "Towards ${d.name}", route.displayName) {
                                onAdd(PrimaryLine(route.mode.routeType, route.id, d.id, lineLabel(route), d.name))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = { if (route != null) picked = null else onDismiss() }) { Text(if (route != null) "Back" else "Cancel") }
        },
    )
}

private fun lineLabel(route: Route): String = route.number.takeIf { it.isNotBlank() }?.let {
    if (route.name.isNotBlank() && route.name != it) "$it ${route.name}" else it
} ?: route.name

@Composable
private fun ChoiceRow(mode: com.ssethhyy.journey.data.model.TransportMode, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModePictogram(mode, size = 28.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
