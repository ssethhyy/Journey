/*
 * Feature Module: Welcome
 * File: Welcome.kt
 * Description: The welcome screens the first time Journey opens, and "What's new" the first time after an update.
 *
 * Welcome walks through what Journey does, asks for location and notifications (saying why), lets you pick the theme
 * and bar style, and ends with a few tips. Every step after the first can be skipped. People updating from a version
 * that had no welcome screens (they've already set things up) skip it and get "What's new" instead: the GitHub
 * release notes for this version, or a short list of highlights when there aren't any (a personal build). Its logo
 * spins if you drag it, with a tick of haptics every few degrees, from the android-common onboarding guide.
 */

package com.ssethhyy.journey.ui.screens.welcome

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ssethhyy.journey.BuildConfig
import com.ssethhyy.journey.R
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.repository.BarStyle
import com.ssethhyy.journey.data.repository.Prefs
import com.ssethhyy.journey.data.repository.ThemeMode
import com.ssethhyy.journey.data.update.GitHubReleasesApi
import com.ssethhyy.journey.ui.components.MarkdownText
import com.ssethhyy.journey.ui.components.StandardBottomSheet
import com.ssethhyy.journey.ui.components.Sym
import com.ssethhyy.journey.utils.HapticUtil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2

/** When to show what. */
object WelcomeLogic {
    /** The welcome screens: the first time, for someone who hasn't set anything up yet. */
    fun showWelcome(done: Boolean, hasData: Boolean): Boolean = !done && !hasData

    /** "What's new": once per version, after the welcome screens are done (or skipped by already having data). */
    fun showWhatsNew(done: Boolean, seenVersion: String, currentVersion: String): Boolean = done && seenVersion != currentVersion

    /** This version's release notes from GitHub, if they're there (a personal build has none). */
    fun notesFor(releases: List<com.ssethhyy.journey.data.update.GitHubRelease>, version: String): String? =
        releases.firstOrNull { !com.ssethhyy.journey.data.update.GarminRelease.isGarmin(it) && it.tagName.removePrefix("v").equals(version.removePrefix("v"), ignoreCase = true) }
            ?.body?.trim()?.takeIf { it.isNotEmpty() }
}

/** The steps of the welcome screens, in order. */
enum class WelcomeStep { HELLO, LOCATION, NOTIFICATIONS, LOOK, READY }

/** Shows the welcome screens or "What's new" when it's time (drawn over everything, in MainActivity). */
@Composable
fun WelcomeHost() {
    val context = LocalContext.current
    val container = context.appContainer
    if (!container.showWelcome) return
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)
    val s = settings ?: return
    // Anything already set up means this isn't a first launch, just the first with welcome screens.
    val hasData by produceState<Boolean?>(null) {
        value = container.favouritesRepository.favourites.first().isNotEmpty() ||
            container.placesRepository.places.first().isNotEmpty() ||
            container.commuteRepository.data.first().manual.isNotEmpty()
    }
    val data = hasData ?: return
    val scope = rememberCoroutineScope()
    LaunchedEffect(s.welcomeDone, data) {
        if (!s.welcomeDone && data) container.settingsRepository.set(Prefs.WELCOME_DONE, true)
    }
    when {
        WelcomeLogic.showWelcome(s.welcomeDone, data) -> WelcomeScreens(
            themeMode = s.themeMode,
            barStyle = s.barStyle,
            onTheme = { scope.launch { container.settingsRepository.set(Prefs.THEME, it) } },
            onBarStyle = { scope.launch { container.settingsRepository.set(Prefs.BAR_STYLE, it) } },
            onFinish = {
                scope.launch {
                    container.settingsRepository.set(Prefs.WHATS_NEW_SEEN, BuildConfig.VERSION_NAME)
                    container.settingsRepository.set(Prefs.WELCOME_DONE, true)
                }
            },
        )
        WelcomeLogic.showWhatsNew(s.welcomeDone, s.whatsNewSeen, BuildConfig.VERSION_NAME) -> WhatsNewSheet(
            onDismiss = { scope.launch { container.settingsRepository.set(Prefs.WHATS_NEW_SEEN, BuildConfig.VERSION_NAME) } },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WelcomeScreens(
    themeMode: ThemeMode,
    barStyle: BarStyle,
    onTheme: (ThemeMode) -> Unit,
    onBarStyle: (BarStyle) -> Unit,
    onFinish: () -> Unit,
) {
    val view = LocalView.current
    val steps = remember {
        WelcomeStep.entries.filter { it != WelcomeStep.NOTIFICATIONS || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }
    }
    var index by rememberSaveable { mutableStateOf(0) }
    val step = steps[index]
    val next: () -> Unit = {
        HapticUtil.performUIHaptic(view)
        if (index < steps.lastIndex) index++ else onFinish()
    }
    androidx.activity.compose.BackHandler(enabled = index > 0) { index-- }

    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { next() }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { next() }

    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surface, modifier = Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.radialGradient(listOf(scheme.primaryContainer.copy(alpha = 0.55f), scheme.surface), radius = 1400f)),
        ) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 24.dp, vertical = 16.dp)) {
                // Progress, and Skip after the first step.
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                        steps.forEachIndexed { i, _ ->
                            Box(
                                Modifier
                                    .height(6.dp)
                                    .width(if (i == index) 24.dp else 6.dp)
                                    .background(if (i <= index) scheme.primary else scheme.outlineVariant, CircleShape),
                            )
                        }
                    }
                    if (index in 1 until steps.lastIndex) TextButton(onClick = { HapticUtil.performUIHaptic(view); onFinish() }) { Text("Skip") }
                }
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        val forward = targetState.ordinal > initialState.ordinal
                        val slide = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                        (slideInHorizontally(slide) { if (forward) it / 3 else -it / 3 } + fadeIn()) togetherWith
                            (slideOutHorizontally(slide) { if (forward) -it / 3 else it / 3 } + fadeOut())
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    label = "welcome step",
                ) { current ->
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        when (current) {
                            WelcomeStep.HELLO -> {
                                SpinnableLogo(Modifier.size(132.dp))
                                Spacer(Modifier.height(28.dp))
                                StepText("Welcome to Journey", "Live departures, trips planned door to door, and every service on the map, for Melbourne and Victoria.")
                            }
                            WelcomeStep.LOCATION -> {
                                StepIcon(Sym.NearMe)
                                StepText(
                                    "Stops near you",
                                    "Journey uses your location to find the stops around you, centre the map on you and plan trips from where you are. You can change this any time in Android's settings.",
                                )
                            }
                            WelcomeStep.NOTIFICATIONS -> {
                                StepIcon(Sym.NotificationsActive)
                                StepText(
                                    "Never miss your stop",
                                    "When you track a service or a trip, Journey counts down on your lock screen, tells you when to leave and wakes you before your stop.",
                                )
                            }
                            WelcomeStep.LOOK -> {
                                StepIcon(Sym.Palette)
                                StepText("Make it yours", "Pick how Journey looks. Both can be changed later in Settings.")
                                Spacer(Modifier.height(24.dp))
                                Text("Theme", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    ThemeMode.entries.forEachIndexed { i, mode ->
                                        SegmentedButton(
                                            selected = themeMode == mode,
                                            onClick = { HapticUtil.performUIHaptic(view); onTheme(mode) },
                                            shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                                        ) { Text(mode.label) }
                                    }
                                }
                                Spacer(Modifier.height(20.dp))
                                Text("Navigation", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    BarStyle.entries.forEachIndexed { i, style ->
                                        SegmentedButton(
                                            selected = barStyle == style,
                                            onClick = { HapticUtil.performUIHaptic(view); onBarStyle(style) },
                                            shape = SegmentedButtonDefaults.itemShape(i, BarStyle.entries.size),
                                        ) { Text(style.label) }
                                    }
                                }
                            }
                            WelcomeStep.READY -> {
                                StepIcon(Sym.CheckCircle)
                                StepText("You're all set", null)
                                Spacer(Modifier.height(24.dp))
                                FeatureCards(
                                    listOf(
                                        Feature(Sym.Map, "Tap a stop on the map", "See what's coming, and follow any service live."),
                                        Feature(Sym.KeyboardArrowUp, "Pull a panel up", "It becomes the full page. Pull it down to go back to the map."),
                                        Feature(Sym.Star, "Star your stops", "Favourites show their next departures on For You."),
                                        Feature(Sym.Widgets, "Long-press the icon", "Shortcuts to home, work, your favourites, Nearby and Search."),
                                    ),
                                )
                            }
                        }
                    }
                }
                // The step's buttons.
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    val (label, action) = when (step) {
                        WelcomeStep.HELLO -> "Get started" to next
                        WelcomeStep.LOCATION -> "Allow location" to {
                            locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }
                        WelcomeStep.NOTIFICATIONS -> "Allow notifications" to {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else next()
                        }
                        WelcomeStep.LOOK -> "Next" to next
                        WelcomeStep.READY -> "Let's go" to { HapticUtil.performConfirmHaptic(view); onFinish() }
                    }
                    Button(onClick = action, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text(label, style = MaterialTheme.typography.titleMedium)
                    }
                    Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                        if (step == WelcomeStep.LOCATION || step == WelcomeStep.NOTIFICATIONS) {
                            TextButton(onClick = next) { Text("Not now") }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StepIcon(icon: ImageVector) {
    Box(
        Modifier
            .size(112.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, MaterialShapes.Cookie9Sided.toShape()),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(48.dp))
    }
    Spacer(Modifier.height(28.dp))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StepText(title: String, body: String?) {
    Text(title, style = MaterialTheme.typography.displaySmallEmphasized, textAlign = TextAlign.Center)
    if (body != null) {
        Spacer(Modifier.height(12.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** One thing worth knowing: an icon, a title and a line about it. */
private data class Feature(val icon: ImageVector, val title: String, val body: String)

/**
 * [features] as a group of cards: rounded at the top and bottom of the group and close together in between, each
 * with its icon in a coloured shape, a title and a line.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FeatureCards(features: List<Feature>, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        features.forEachIndexed { i, feature ->
            val top = if (i == 0) 24.dp else 6.dp
            val bottom = if (i == features.lastIndex) 24.dp else 6.dp
            Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
                color = scheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).background(scheme.primaryContainer, MaterialShapes.Cookie6Sided.toShape()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(feature.icon, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(feature.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(feature.body, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/**
 * Journey's icon, which you can spin round by dragging it: a tick of haptics every few degrees, and a little surprise
 * after ten full turns.
 */
@Composable
private fun SpinnableLogo(modifier: Modifier = Modifier) {
    val view = LocalView.current
    val context = LocalContext.current
    var rotation by remember { mutableFloatStateOf(0f) }
    var turned by remember { mutableFloatStateOf(0f) }
    var lastTick by remember { mutableFloatStateOf(0f) }
    var surprised by remember { mutableStateOf(false) }
    Box(
        modifier
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    val centre = Offset(size.width / 2f, size.height / 2f)
                    val before = change.previousPosition - centre
                    val now = change.position - centre
                    var delta = Math.toDegrees((atan2(now.y, now.x) - atan2(before.y, before.x)).toDouble()).toFloat()
                    if (delta > 180f) delta -= 360f
                    if (delta < -180f) delta += 360f
                    rotation += delta
                    turned += abs(delta)
                    if (abs(rotation - lastTick) >= 6f) {
                        lastTick = rotation
                        HapticUtil.performMicroHaptic(view)
                    }
                    if (!surprised && turned >= 3600f) {
                        surprised = true
                        HapticUtil.performConfirmHaptic(view)
                        Toast.makeText(context, "Ten laps of the City Loop. Feeling dizzy?", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .rotate(rotation),
    ) {
        // Just the icon: the monochrome one, in the theme's colour.
        Icon(
            painterResource(R.drawable.ic_launcher_monochrome),
            contentDescription = "Journey",
            tint = MaterialTheme.colorScheme.primary,
            // The icon is drawn on an adaptive icon's canvas, with space round it; scale it up to fill the logo.
            modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.6f; scaleY = 1.6f },
        )
    }
}

/** What's new in this version: GitHub's release notes when there are some, otherwise the highlights below. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun WhatsNewSheet(onDismiss: () -> Unit) {
    val notes by produceState<String?>(null) {
        value = runCatching { WelcomeLogic.notesFor(GitHubReleasesApi().releases(), BuildConfig.VERSION_NAME) }.getOrNull()
    }
    StandardBottomSheet(onDismissRequest = onDismiss, scrollable = true) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            SpinnableLogo(Modifier.size(88.dp))
            Spacer(Modifier.height(16.dp))
            Text("What's new", style = MaterialTheme.typography.headlineMediumEmphasized)
            Text("Journey ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
        }
        val text = notes
        if (text != null) {
            Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                MarkdownText(text, Modifier.fillMaxWidth().padding(20.dp))
            }
        } else {
            FeatureCards(whatsNewHighlights())
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Nice") }
        Spacer(Modifier.height(8.dp))
    }
}

/** The highlights shown when GitHub has no notes for this version. */
@Composable
private fun whatsNewHighlights(): List<Feature> = listOf(
    Feature(Sym.Map, "Everything on the map", "Stops, lines, services and journeys open in a panel. Pull it up for the full page."),
    Feature(Sym.DirectionsRailway, "Follow services live", "Watch a train, tram or bus move, with its speed and how far it is from your stop."),
    Feature(Sym.Schedule, "Better predictions", "Times come from Transport Victoria's live positions."),
    Feature(Sym.Route, "Clearer journeys", "When to leave comes first, then the steps."),
    Feature(Sym.Layers, "A 3D map", "3D buildings, and the map leans in as you lower a panel."),
    Feature(Sym.DashboardCustomize, "Your For You", "Widgets you arrange yourself, with the weather."),
    Feature(Sym.Upload, "Back up and restore", "Everything in one file, ready for a new phone."),
    Feature(Sym.Widgets, "Shortcuts", "Long-press Journey's icon to jump straight in."),
)
