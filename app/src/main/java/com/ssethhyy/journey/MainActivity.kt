/*
 * Feature Module: App
 * File: MainActivity.kt
 * Description: Single activity hosting the Navigation 3 display.
 */

package com.ssethhyy.journey

import com.ssethhyy.journey.ui.components.appEdgeBlur
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import com.ssethhyy.journey.ui.components.LocalBarStyle
import com.ssethhyy.journey.ui.components.LocalAppChrome
import com.ssethhyy.journey.ui.components.AppChromeHost
import com.ssethhyy.journey.ui.components.AppChrome
import com.ssethhyy.journey.data.repository.BarStyle
import android.animation.ObjectAnimator
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.LaunchedEffect
import com.ssethhyy.journey.widget.JourneyWidget
import android.os.SystemClock
import android.view.animation.AnticipateInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.animation.doOnEnd
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.ssethhyy.journey.data.repository.AppSettings
import com.ssethhyy.journey.ui.navigation.DisruptionsKey
import com.ssethhyy.journey.ui.navigation.HomeKey
import com.ssethhyy.journey.ui.navigation.HomeTab
import com.ssethhyy.journey.ui.navigation.IslandSettingsKey
import com.ssethhyy.journey.ui.navigation.FaresKey
import com.ssethhyy.journey.ui.navigation.ProfileKey
import com.ssethhyy.journey.ui.screens.profile.ProfileScreen
import com.ssethhyy.journey.ui.navigation.MykiCardKey
import com.ssethhyy.journey.ui.screens.myki.FaresScreen
import com.ssethhyy.journey.ui.navigation.MykiWalletKey
import com.ssethhyy.journey.ui.screens.myki.MykiCardScreen
import com.ssethhyy.journey.ui.screens.myki.MykiWalletScreen
import com.ssethhyy.journey.ui.screens.settings.IslandSettingsScreen
import com.ssethhyy.journey.ui.navigation.JourneyDetailKey
import com.ssethhyy.journey.ui.screens.plan.JourneyDetailScreen
import com.ssethhyy.journey.ui.navigation.LocalNavigator
import com.ssethhyy.journey.ui.navigation.Navigator
import com.ssethhyy.journey.ui.navigation.RouteDetailKey
import com.ssethhyy.journey.ui.navigation.SearchKey
import com.ssethhyy.journey.ui.navigation.SettingsKey
import com.ssethhyy.journey.ui.navigation.StopDetailKey
import com.ssethhyy.journey.ui.navigation.TripKey
import com.ssethhyy.journey.ui.screens.disruptions.DisruptionsScreen
import com.ssethhyy.journey.ui.screens.home.HomeScreen
import com.ssethhyy.journey.ui.screens.route.RouteDetailScreen
import com.ssethhyy.journey.ui.screens.search.SearchScreen
import com.ssethhyy.journey.ui.screens.settings.SettingsScreen
import com.ssethhyy.journey.ui.screens.stop.StopDetailScreen
import com.ssethhyy.journey.ui.screens.trip.TripScreen
import com.ssethhyy.journey.ui.theme.JourneyTheme

class MainActivity : ComponentActivity() {
    /** A stop opened from the home-screen widget, consumed by [JourneyRoot]. */
    private val widgetStop = mutableStateOf<StopDetailKey?>(null)
    private val shortcut = mutableStateOf<com.ssethhyy.journey.shortcuts.ShortcutAction?>(null)

    /** Set when Essentials opens Journey's island settings. */
    private val openIsland = mutableStateOf(false)
    private val openMykiCard = mutableStateOf<String?>(null)

    @Volatile
    private var settingsLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false

        widgetStop.value = stopFromIntent(intent)
        shortcutFromIntent(intent)
        if (isIslandSettingsIntent(intent)) openIsland.value = true
        mykiCardFromIntent(intent)?.let { openMykiCard.value = it }
        val container = appContainer
        // Keep the splash up until settings (theme) are known to avoid a theme flash,
        // but never longer than a moment.
        val splashStart = SystemClock.uptimeMillis()
        lifecycleScope.launch {
            container.settingsRepository.settings.first()
            settingsLoaded = true
        }
        splashScreen.setKeepOnScreenCondition { !settingsLoaded && SystemClock.uptimeMillis() - splashStart < 800 }
        showUpdateIfAsked(intent)
        setupExitAnimation(splashScreen)

        setContent {
            val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)
            val current = settings ?: AppSettings()
            JourneyTheme(
                themeMode = current.themeMode,
                dynamicColor = current.dynamicColor,
                pitchBlack = current.pitchBlack,
            ) {
                JourneyRoot(
                    container = container,
                    pendingStop = widgetStop.value,
                    onPendingConsumed = { widgetStop.value = null },
                    pendingShortcut = shortcut.value,
                    onShortcutConsumed = { shortcut.value = null },
                    openIslandSettings = openIsland.value,
                    onIslandSettingsOpened = { openIsland.value = false },
                    openMykiCardId = openMykiCard.value,
                    onMykiCardOpened = { openMykiCard.value = null },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Look for a newer Journey each time the app is opened (at most every few hours), never in the background.
        val container = appContainer
        container.appScope.launch {
            val settings = container.settingsRepository.current()
            if (settings.updateChecks) container.updateManager.checkOnOpen(settings.updatePrereleases)
        }
    }

    /** The "update available" notification opens the update sheet. */
    private fun showUpdateIfAsked(intent: Intent?) {
        if (intent?.getBooleanExtra(com.ssethhyy.journey.data.update.UpdateManager.EXTRA_SHOW_UPDATE, false) != true) return
        val container = appContainer
        container.appScope.launch {
            val manager = container.updateManager
            val update = manager.available.value ?: runCatching { manager.check(container.settingsRepository.current().updatePrereleases) }.getOrNull()
            manager.showPrompt(update)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        showUpdateIfAsked(intent)
        stopFromIntent(intent)?.let { widgetStop.value = it }
        shortcutFromIntent(intent)
        if (isIslandSettingsIntent(intent)) openIsland.value = true
        mykiCardFromIntent(intent)?.let { openMykiCard.value = it }
    }

    /** The myki card a low-balance notification was tapped for. */
    /** A long-press shortcut from the app icon (AppShortcuts). */
    private fun shortcutFromIntent(intent: Intent?) {
        com.ssethhyy.journey.shortcuts.AppShortcuts.actionFrom(intent)?.let {
            shortcut.value = it
            com.ssethhyy.journey.shortcuts.AppShortcuts.reportUsed(this, intent)
        }
    }

    private fun mykiCardFromIntent(intent: Intent?): String? =
        intent?.getStringExtra(com.ssethhyy.journey.data.myki.MykiNotifier.EXTRA_MYKI_CARD_ID)

    /** True when launched from the gear next to Journey in Essentials' Island settings. */
    private fun isIslandSettingsIntent(intent: Intent?): Boolean =
        intent?.component?.className == "com.ssethhyy.journey.IslandSettingsActivity"

    private fun stopFromIntent(intent: Intent?): StopDetailKey? {
        val stopId = intent?.getIntExtra(JourneyWidget.EXTRA_STOP_ID, -1) ?: -1
        if (stopId < 0) return null
        return StopDetailKey(
            stopId = stopId,
            routeType = intent!!.getIntExtra(JourneyWidget.EXTRA_ROUTE_TYPE, 0),
            name = intent.getStringExtra(JourneyWidget.EXTRA_STOP_NAME).orEmpty(),
        )
    }

    private fun setupExitAnimation(splashScreen: SplashScreen) {
        splashScreen.setOnExitAnimationListener { provider ->
            val splashView = provider.view
            val icon = runCatching { provider.iconView }.getOrNull()
            val fadeOut = ObjectAnimator.ofFloat(splashView, "alpha", 1f, 0f).apply {
                interpolator = AnticipateInterpolator()
                duration = 450
            }
            fadeOut.doOnEnd {
                provider.remove()
                enableEdgeToEdge()
            }
            if (icon != null) {
                listOf("scaleX", "scaleY").forEach { property ->
                    ObjectAnimator.ofFloat(icon, property, 1f, 0.5f).apply {
                        interpolator = AnticipateInterpolator()
                        duration = 450
                        start()
                    }
                }
            }
            fadeOut.start()
        }
    }
}

@Composable
fun JourneyRoot(
    container: AppContainer,
    pendingStop: StopDetailKey? = null,
    onPendingConsumed: () -> Unit = {},
    pendingShortcut: com.ssethhyy.journey.shortcuts.ShortcutAction? = null,
    onShortcutConsumed: () -> Unit = {},
    openIslandSettings: Boolean = false,
    onIslandSettingsOpened: () -> Unit = {},
    openMykiCardId: String? = null,
    onMykiCardOpened: () -> Unit = {},
) {
    val backStack = rememberNavBackStack(HomeKey)
    // One-shot tab change requested from outside the home screen (e.g. showing a stop on the map).
    var requestedTab by remember { mutableStateOf<HomeTab?>(null) }
    val navigator = remember(backStack) { Navigator(backStack, container) { requestedTab = it } }
    LaunchedEffect(openMykiCardId) {
        openMykiCardId?.let {
            navigator.openMykiCard(it)
            onMykiCardOpened()
        }
    }
    LaunchedEffect(openIslandSettings) {
        if (openIslandSettings) {
            navigator.openIslandSettings()
            onIslandSettingsOpened()
        }
    }
    LaunchedEffect(pendingStop) {
        if (pendingStop != null) {
            navigator.open(pendingStop)
            onPendingConsumed()
        }
    }

    // A long-press shortcut from the app icon.
    LaunchedEffect(pendingShortcut) {
        val action = pendingShortcut ?: return@LaunchedEffect
        when (action) {
            com.ssethhyy.journey.shortcuts.ShortcutAction.Nearby -> navigator.goToTab(com.ssethhyy.journey.ui.navigation.HomeTab.MAP)
            com.ssethhyy.journey.shortcuts.ShortcutAction.Search -> navigator.openSearch()
            is com.ssethhyy.journey.shortcuts.ShortcutAction.PlanTo -> {
                val place = container.placesRepository.places.first().firstOrNull { it.id == action.placeId }
                if (place != null) navigator.planTo(place.toPlanLocation()) else navigator.goToTab(com.ssethhyy.journey.ui.navigation.HomeTab.PLAN)
            }
            is com.ssethhyy.journey.shortcuts.ShortcutAction.OpenStop -> navigator.openStop(action.stop)
        }
        onShortcutConsumed()
    }

    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)
    val barStyle = settings?.barStyle ?: BarStyle.BOTTOM_BAR
    val chrome = remember { AppChrome() }

    CompositionLocalProvider(LocalNavigator provides navigator, LocalAppChrome provides chrome, LocalBarStyle provides barStyle) {
        Box(Modifier.fillMaxSize()) {
            val edgeBlur = if (barStyle == BarStyle.BOTTOM_BAR) {
                val barVisible = when (val spec = chrome.current) {
                    is com.ssethhyy.journey.ui.components.ChromeSpec.Tabs -> spec.visible
                    is com.ssethhyy.journey.ui.components.ChromeSpec.Page -> true
                    null -> false
                }
                Modifier.appEdgeBlur(barVisible)
            } else Modifier
            // A page is on top of the home screen.
            val covered = backStack.size > 1
            // The home screen (with the map) lives here, under the pages, so coming back to it is instant and the
            // map isn't rebuilt. It's paused while covered (see KeepAliveHome).
            com.ssethhyy.journey.ui.navigation.KeepAliveHome(
                covered = covered,
                modifier = Modifier
                    .fillMaxSize()
                    .then(edgeBlur)
                    .background(MaterialTheme.colorScheme.surface),
            ) {
                HomeScreen(requestedTab = requestedTab, onTabRequestHandled = { requestedTab = null })
            }
            NavDisplay(
                backStack = backStack,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (covered) edgeBlur else Modifier)
                    // Pages cover the home screen: touches stop here rather than reaching it underneath.
                    .then(
                        if (covered) {
                            Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                        } else Modifier,
                    ),
                onBack = { navigator.back() },
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                    // Every page is opaque (the home screen shows through only its own see-through entry).
                    remember {
                        androidx.navigation3.runtime.NavEntryDecorator<androidx.navigation3.runtime.NavKey>(decorate = { entry ->
                            if (entry.contentKey == HomeKey.toString()) {
                                entry.Content()
                            } else {
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) { entry.Content() }
                            }
                        })
                    },
                ),
                transitionSpec = {
                    (slideInHorizontally { it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 6 } + fadeOut())
                },
                popTransitionSpec = {
                    (slideInHorizontally { -it / 6 } + fadeIn()) togetherWith (slideOutHorizontally { it / 3 } + fadeOut())
                },
                predictivePopTransitionSpec = {
                    (slideInHorizontally { -it / 6 } + fadeIn()) togetherWith (slideOutHorizontally { it / 3 } + fadeOut())
                },
                entryProvider = entryProvider {
                    // The home screen itself is drawn underneath (KeepAliveHome); its entry is see-through.
                    entry<HomeKey> { Box(Modifier.fillMaxSize()) }
                    // Pages pulled up out of a map panel morph in and drop back down, instead of sliding sideways.
                    entry<StopDetailKey>(metadata = { key -> if (key.fromMap) MapPageTransitions.metadata else emptyMap() }) { key -> StopDetailScreen(key) }
                    entry<RouteDetailKey>(metadata = { key -> if (key.fromMap) MapPageTransitions.metadata else emptyMap() }) { key -> RouteDetailScreen(key) }
                    entry<TripKey>(metadata = { key -> if (key.fromMap) MapPageTransitions.metadata else emptyMap() }) { key -> TripScreen(key) }
                    entry<SearchKey> { SearchScreen() }
                    entry<SettingsKey> { SettingsScreen() }
                    entry<DisruptionsKey> { DisruptionsScreen() }
                    entry<IslandSettingsKey> { IslandSettingsScreen() }
                    entry<MykiWalletKey> { MykiWalletScreen() }
                    entry<MykiCardKey> { key -> MykiCardScreen(key) }
                    entry<FaresKey> { FaresScreen() }
                    entry<ProfileKey> { ProfileScreen() }
                    entry<JourneyDetailKey>(metadata = { key -> if (key.fromMap) MapPageTransitions.metadata else emptyMap() }) { key -> JourneyDetailScreen(key) }
                    entry<com.ssethhyy.journey.ui.navigation.NearbyKey>(metadata = MapPageTransitions.metadata) { key -> com.ssethhyy.journey.ui.screens.map.NearbyPage(key) }
                },
            )
            // Bottom-bar style: one toolbar above every page.
            if (barStyle == BarStyle.BOTTOM_BAR) {
                AppChromeHost(chrome, Modifier.align(Alignment.BottomCenter))
            }
            // Which lines and directions to favourite, whichever screen the star was tapped on.
            com.ssethhyy.journey.ui.screens.favourites.FavouritePickerHost()
            // What's new in an available update, with the button to install it.
            com.ssethhyy.journey.ui.screens.settings.UpdateSheetHost()
            // The welcome screens on first launch, and "What's new" after an update.
            com.ssethhyy.journey.ui.screens.welcome.WelcomeHost()
        }
    }
}

/**
 * How a page a map panel turned into comes and goes. The panel has already become the page by the time it opens (and
 * the panel starts as the page when you come back), so the swap itself isn't animated: only the toolbar changes.
 */
private object MapPageTransitions {
    private val none = androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
    val metadata: Map<String, Any> =
        androidx.navigation3.ui.NavDisplay.transitionSpec { none } +
            androidx.navigation3.ui.NavDisplay.popTransitionSpec { none } +
            androidx.navigation3.ui.NavDisplay.predictivePopTransitionSpec { none }
}
