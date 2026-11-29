/*
 * Feature Module: UI Components
 * File: FloatingTopBar.kt
 * Description: The app's top bar: a floating pill with the page title (and a line underneath),
 * a round back button and an actions pill, styled like the floating navbar. Content scrolls under
 * it, and a progressive blur softens whatever passes beneath. The bar reports its real height, so
 * Scaffold's top padding is exactly the space content needs to leave clear at rest.
 */

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.ssethhyy.journey.ui.components

import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ssethhyy.journey.utils.HapticUtil

private val PillHeight = 52.dp
private val BarVerticalPadding = 8.dp

/** Height of the floating bar including the status bar: how far content must start below the top. */
@Composable
fun floatingBarInset(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + PillHeight + BarVerticalPadding * 2

/**
 * The floating top bar. [visible] fades and drops it in or out (For You shows it only once its big
 * greeting has scrolled away); the space it reserves stays the same either way.
 */
@Composable
fun ReusableTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBackClick: (() -> Unit)? = null,
    visible: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    /** Bottom-bar style: the big action button for this page. Ignored by the top pill. */
    pageFab: ToolbarFab? = null,
    /** Bottom-bar style: small icon buttons beside the title. Ignored by the top pill. */
    pageActions: List<ToolbarFab> = emptyList(),
    /** A main tab (For You, Plan): the bottom bar already names it, so no page chrome is registered. */
    isTabRoot: Boolean = false,
) {
    if (usesBottomBar()) {
        BottomBarPageHeader(title, subtitle, onBackClick, pageFab, pageActions, isTabRoot, modifier)
    } else {
        TopPillBar(title, modifier, subtitle, onBackClick, visible, actions)
    }
}

/**
 * Bottom-bar style: the page's title and actions go to the always-on toolbar, and only the status bar's
 * height is reserved at the top (the progressive blur there softens content passing under the clock and icons).
 */
@Composable
private fun BottomBarPageHeader(
    title: String,
    subtitle: String?,
    onBackClick: (() -> Unit)?,
    pageFab: ToolbarFab?,
    pageActions: List<ToolbarFab>,
    isTabRoot: Boolean,
    modifier: Modifier,
) {
    if (!isTabRoot && onBackClick != null) {
        RegisterChrome(ChromeSpec.Page(title = title, subtitle = subtitle, onBack = onBackClick, fab = pageFab, actions = pageActions))
    }
    Spacer(modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars))
}

/** The original style: a floating pill at the top of the page. */
@Composable
private fun TopPillBar(
    title: String,
    modifier: Modifier,
    subtitle: String?,
    onBackClick: (() -> Unit)?,
    visible: Boolean,
    actions: (@Composable RowScope.() -> Unit)?,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val shown by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "top_bar_visibility",
    )
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(PillHeight + BarVerticalPadding * 2),
    ) {
        // Nothing is composed while fully hidden, so an invisible bar never takes touches.
        if (shown > 0.02f) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = BarVerticalPadding)
                    .graphicsLayer {
                        alpha = shown.coerceIn(0f, 1f)
                        translationY = -(1f - shown) * with(density) { 28.dp.toPx() }
                    },
                verticalAlignment = Alignment.CenterVertically,
                // A lone title pill (no buttons) sits in the middle; with buttons it fills the gap between them.
                horizontalArrangement = if (onBackClick == null && actions == null) Arrangement.Center else Arrangement.spacedBy(8.dp),
            ) {
                if (onBackClick != null) {
                    Surface(
                        onClick = {
                            HapticUtil.performVirtualKeyHaptic(view)
                            onBackClick()
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shadowElevation = 4.dp,
                        modifier = Modifier.size(PillHeight),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            androidx.compose.material3.Icon(Sym.ArrowBack, contentDescription = "Back")
                        }
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .weight(1f, fill = onBackClick != null || actions != null)
                        .height(PillHeight),
                ) {
                    Column(
                        Modifier.padding(horizontal = 22.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.semantics { heading() },
                        )
                        if (subtitle != null) {
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                if (actions != null) {
                    Surface(
                        shape = RoundedCornerShape(PillHeight / 2),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shadowElevation = 4.dp,
                    ) {
                        Row(Modifier.height(PillHeight).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
                    }
                } else if (onBackClick != null) {
                    // Balance the back button so the title stays centred.
                    Spacer(Modifier.width(0.dp))
                }
            }
        }
    }
}

/**
 * Progressive blur over the top of scrolling content, so it softens as it passes under the status bar (and the
 * top pill, in that style). It reaches a little past [topInset] so the fade has room to happen below the clock
 * and icons instead of ending exactly at them, with a soft tint of the page colour for legibility.
 */
@Composable
fun Modifier.floatingBarBlur(topInset: Dp): Modifier {
    // In the bottom-bar style the whole app gets one status bar blur (appEdgeBlur), so pages don't add their own.
    if (usesBottomBar()) return this
    val density = LocalDensity.current
    val available = rememberBlurAvailable()
    val reach = topInset + 28.dp
    val radius = if (available) with(density) { 24.dp.toPx() } else 0f
    val tint = MaterialTheme.colorScheme.surface
    val reachPx = with(density) { reach.toPx() }
    val insetPx = with(density) { topInset.toPx() }
    return this
        .progressiveBlur(radius, reachPx, BlurDirection.TOP)
        .drawWithContent {
            drawContent()
            // Strongest behind the status bar, fading out over the extra reach. Without blur (older Android,
            // battery saver) the tint alone keeps text from clashing with the clock.
            val strength = if (available) 0.55f else 0.85f
            drawRect(
                Brush.verticalGradient(
                    0f to tint.copy(alpha = strength),
                    (insetPx / reachPx).coerceIn(0f, 1f) to tint.copy(alpha = strength * 0.6f),
                    1f to Color.Transparent,
                    endY = reachPx,
                ),
                size = Size(size.width, reachPx),
            )
        }
}

/** Pull to refresh whose spinner appears below the floating bar rather than behind it. */
@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
fun FloatingPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    topInset: Dp,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    PullRefreshHaptics(state, isRefreshing)
    val view = androidx.compose.ui.platform.LocalView.current
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            HapticUtil.performConfirmHaptic(view)
            onRefresh()
        },
        modifier = modifier,
        state = state,
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = state,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset),
            )
        },
        content = content,
    )
}

/** A tick the moment a pull has gone far enough that letting go will refresh. */
@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
fun PullRefreshHaptics(state: androidx.compose.material3.pulltorefresh.PullToRefreshState, isRefreshing: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    val refreshing by androidx.compose.runtime.rememberUpdatedState(isRefreshing)
    androidx.compose.runtime.LaunchedEffect(state) {
        androidx.compose.runtime.snapshotFlow { state.distanceFraction >= 1f }
            .distinctUntilChanged()
            .collect { ready -> if (ready && !refreshing) HapticUtil.performRefreshReadyHaptic(view) }
    }
}

/**
 * Bottom-bar style: progressive blur for every page at once, behind the status bar at the top and behind the
 * floating bar at the bottom. The bottom one fades away while the bar is hidden (scrolling down a list) and comes
 * back with it.
 */
@Composable
fun Modifier.appEdgeBlur(barVisible: Boolean): Modifier {
    val density = LocalDensity.current
    val available = rememberBlurAvailable()
    val statusTop = WindowInsets.statusBars.getTop(density).toFloat()
    val navBottom = WindowInsets.navigationBars.getBottom(density).toFloat()
    // Only a little past the status bar, so overlays that sit just below it (the map's filter chips) stay sharp.
    val topReach = statusTop + with(density) { 8.dp.toPx() }
    val bottomReach = navBottom + with(density) { 104.dp.toPx() }
    val topRadius = if (available) with(density) { 24.dp.toPx() } else 0f
    val bottomRadius by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (available && barVisible) with(density) { 18.dp.toPx() } else 0f,
        animationSpec = androidx.compose.animation.core.tween(350),
        label = "nav_blur",
    )
    val tint = MaterialTheme.colorScheme.surface
    return this
        .progressiveBlur(bottomRadius, bottomReach, BlurDirection.BOTTOM)
        .progressiveBlur(topRadius, topReach, BlurDirection.TOP)
        .drawWithContent {
            drawContent()
            val strength = if (available) 0.55f else 0.85f
            drawRect(
                Brush.verticalGradient(
                    0f to tint.copy(alpha = strength),
                    (statusTop / topReach).coerceIn(0f, 1f) to tint.copy(alpha = strength * 0.6f),
                    1f to Color.Transparent,
                    endY = topReach,
                ),
                size = Size(size.width, topReach),
            )
        }
}
