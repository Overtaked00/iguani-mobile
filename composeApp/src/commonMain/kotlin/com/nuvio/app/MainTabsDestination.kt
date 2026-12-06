package com.nuvio.app

import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.gestures.scrollBy
import com.nuvio.app.core.ui.NuvioNavigationRail
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.MediumWidthBreakpoint
import com.nuvio.app.core.ui.LocalNuvioNavBarScrollState
import com.nuvio.app.core.ui.NuvioNavBarScrollState
import com.nuvio.app.core.ui.NuvioClassicNavigationBar
import com.nuvio.app.core.ui.FloatingNavigationBar
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.rememberNuvioNavBarScrollState
import com.nuvio.app.core.ui.TvSeasonalEffects
import com.nuvio.app.core.ui.IguaniPhoneSection
import com.nuvio.app.core.ui.IguaniPhoneSectionBar
import com.nuvio.app.core.ui.iguaniPhoneSectionBarTotalHeight
import com.nuvio.app.core.ui.TvLook
import com.nuvio.app.core.ui.LocalTvSidebarActive
import com.nuvio.app.core.ui.nuvioConsumePointerEvents
import com.nuvio.app.features.iguani.calendar.IguaniCalendarScreen
import com.nuvio.app.features.iguani.livetv.IguaniLiveTvScreen
import com.nuvio.app.features.iguani.sports.IguaniSportsScreen
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import nuvio.composeapp.generated.resources.compose_settings_page_root
import nuvio.composeapp.generated.resources.sidebar_settings
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileSwitcherTab
import com.nuvio.app.features.settings.NavBarStyle
import com.nuvio.app.features.settings.ThemeSettingsRepository
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.compose_nav_library
import nuvio.composeapp.generated.resources.compose_nav_profile
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.sidebar_library
import nuvio.composeapp.generated.resources.sidebar_search
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MainTabsDestination(
    selectedTab: AppScreenTab,
    initialHomeReady: Boolean,
    rootRouteActive: Boolean,
    useTabletFloatingTabBar: Boolean,
    useNativeNavigation: Boolean,
    useNativeTabBar: Boolean,
    liquidGlassNativeTabBarSupported: Boolean,
    liquidGlassNativeTabBarEnabled: Boolean,
    requests: AppTabRequests,
    state: AppTabState,
    actions: (isTabletLayout: Boolean) -> AppTabActions,
    onBack: () -> Unit,
    onTabSelected: (AppScreenTab) -> Unit,
    onProfileSelected: (NuvioProfile) -> Unit,
    onAddProfileRequested: () -> Unit,
) {
    PlatformBackHandler(enabled = rootRouteActive, onBack = onBack)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // iPad: the tablet top tab bar only in regular-width windows. A Slide Over or
        // narrow Split View / Stage Manager window (< 600dp) gets the phone layout with
        // the bottom bar, like UIKit's compact size class. Phones are unaffected
        // (useTabletFloatingTabBar is only true on iPad).
        val isTabletLayout = if (useTabletFloatingTabBar) {
            maxWidth >= MediumWidthBreakpoint
        } else {
            maxWidth >= 768.dp
        }
        val tabActions = remember(actions, isTabletLayout) { actions(isTabletLayout) }
        // iGuani: short + wide window (phone landscape) -> leading navigation rail instead
        // of a bottom bar that would cover the middle of a ~390pt-tall screen. iOS hides
        // its native SwiftUI tab bar for the same case (verticalSizeClass == .compact in
        // ContentView.swift), so the rail is drawn here even when the native bar is on.
        val useNavigationRail = isCompactHeightLandscape(maxWidth, maxHeight)
        val nativeBottomTabsAvailable = if (useNativeNavigation) {
            useNativeTabBar
        } else {
            liquidGlassNativeTabBarSupported && liquidGlassNativeTabBarEnabled && initialHomeReady
        }
        val useNativeBottomTabs = nativeBottomTabsAvailable && !useNavigationRail
        val showTabletTopBar = isTabletLayout && !useNavigationRail
        // iGuani: wide windows (iPad, Mac via PlayCover) use the Android TV app's left sidebar
        // instead of the floating top tab bar. It adds the TV's Live TV / Sports / Calendar pages,
        // shown over the tab host (they are not AppScreenTabs, so the native tab plumbing is untouched).
        val useTvSidebar = showTabletTopBar && maxWidth >= TvLook.MinWidth
        // iGuani: phones (and narrow iPad windows) reach the same pages from a pill row at the top of Home.
        val usePhoneSections = !useTvSidebar && !showTabletTopBar
        var iguaniPageName by rememberSaveable { mutableStateOf<String?>(DebugIguaniPage.initial) }
        val iguaniPage = if (useTvSidebar || usePhoneSections) {
            iguaniPageName?.let { name -> IguaniPage.entries.firstOrNull { it.name == name } }
        } else {
            null
        }
        var tvSidebarExpanded by remember { mutableStateOf(false) }
        // Any bottom-tab change (native iOS tab bar included) leaves an open iGuani page.
        var lastSelectedTab by remember { mutableStateOf(selectedTab) }
        if (lastSelectedTab != selectedTab) {
            lastSelectedTab = selectedTab
            if (iguaniPageName != null) iguaniPageName = null
        }
        PlatformBackHandler(enabled = rootRouteActive && (useTvSidebar || usePhoneSections) && (tvSidebarExpanded || iguaniPage != null)) {
            if (tvSidebarExpanded) tvSidebarExpanded = false else iguaniPageName = null
        }
        val selectRootTab: (AppScreenTab) -> Unit = { tab ->
            iguaniPageName = null
            onTabSelected(tab)
        }
        val tvSidebarEntries = if (useTvSidebar) {
            listOf(
                TvSidebarEntry(
                    key = "home",
                    label = stringResource(Res.string.compose_nav_home),
                    selected = iguaniPage == null && selectedTab == AppScreenTab.Home,
                    onClick = { selectRootTab(AppScreenTab.Home) },
                    icon = Icons.Filled.Home,
                ),
                TvSidebarEntry(
                    key = "search",
                    label = stringResource(Res.string.compose_nav_search),
                    selected = iguaniPage == null && selectedTab == AppScreenTab.Search,
                    onClick = { selectRootTab(AppScreenTab.Search) },
                    drawable = Res.drawable.sidebar_search,
                ),
                TvSidebarEntry(
                    key = "live_tv",
                    label = "Live TV",
                    selected = iguaniPage == IguaniPage.LiveTv,
                    onClick = { iguaniPageName = IguaniPage.LiveTv.name },
                    icon = Icons.Filled.LiveTv,
                ),
                TvSidebarEntry(
                    key = "sports",
                    label = "Sports",
                    selected = iguaniPage == IguaniPage.Sports,
                    onClick = { iguaniPageName = IguaniPage.Sports.name },
                    icon = Icons.Filled.EmojiEvents,
                ),
                TvSidebarEntry(
                    key = "library",
                    label = stringResource(Res.string.compose_nav_library),
                    selected = iguaniPage == null && selectedTab == AppScreenTab.Library,
                    onClick = { selectRootTab(AppScreenTab.Library) },
                    drawable = Res.drawable.sidebar_library,
                ),
                TvSidebarEntry(
                    key = "calendar",
                    label = "Calendar",
                    selected = iguaniPage == IguaniPage.Calendar,
                    onClick = { iguaniPageName = IguaniPage.Calendar.name },
                    icon = Icons.Filled.CalendarMonth,
                ),
                TvSidebarEntry(
                    key = "settings",
                    label = stringResource(Res.string.compose_settings_page_root),
                    selected = iguaniPage == null && selectedTab == AppScreenTab.Settings,
                    onClick = { selectRootTab(AppScreenTab.Settings) },
                    drawable = Res.drawable.sidebar_settings,
                ),
            )
        } else {
            emptyList()
        }
        val tabsRouteActive = rootRouteActive
        val navBarScrollState = rememberNuvioNavBarScrollState()
        val navBarHazeState = rememberHazeState()
        val navBarStyleSetting by remember { ThemeSettingsRepository.navBarStyle }.collectAsStateWithLifecycle()
        val navBarGlowEnabled by ThemeSettingsRepository.navBarGlowEnabled.collectAsStateWithLifecycle()
        val floatingNavigationItems = listOf(
            FloatingNavigationItem(
                selected = iguaniPage == null && selectedTab == AppScreenTab.Home,
                onClick = { selectRootTab(AppScreenTab.Home) },
                icon = Icons.Filled.Home,
                label = stringResource(Res.string.compose_nav_home),
            ),
            FloatingNavigationItem(
                selected = iguaniPage == null && selectedTab == AppScreenTab.Search,
                onClick = { selectRootTab(AppScreenTab.Search) },
                drawable = Res.drawable.sidebar_search,
                label = stringResource(Res.string.compose_nav_search),
            ),
            FloatingNavigationItem(
                selected = iguaniPage == null && selectedTab == AppScreenTab.Library,
                onClick = { selectRootTab(AppScreenTab.Library) },
                drawable = Res.drawable.sidebar_library,
                label = stringResource(Res.string.compose_nav_library),
            ),
            FloatingNavigationItem(
                selected = iguaniPage == null && selectedTab == AppScreenTab.Settings,
                onClick = { selectRootTab(AppScreenTab.Settings) },
                label = stringResource(Res.string.compose_nav_profile),
                content = { onClick ->
                    ProfileSwitcherTab(
                        selected = selectedTab == AppScreenTab.Settings,
                        onClick = onClick,
                        onProfileSelected = onProfileSelected,
                        onAddProfileRequested = onAddProfileRequested,
                        hazeState = navBarHazeState,
                        popupBelowAnchor = isTabletLayout,
                    )
                },
            ),
        )

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (initialHomeReady) 1f else 0f),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                if (!showTabletTopBar && !useNavigationRail && !useNativeBottomTabs && navBarStyleSetting == NavBarStyle.CLASSIC) {
                    NuvioClassicNavigationBar {
                        NavItem(
                            selected = selectedTab == AppScreenTab.Home,
                            onClick = { onTabSelected(AppScreenTab.Home) },
                            icon = Icons.Filled.Home,
                            contentDescription = stringResource(Res.string.compose_nav_home),
                        )
                        NavItem(
                            selected = selectedTab == AppScreenTab.Search,
                            onClick = { onTabSelected(AppScreenTab.Search) },
                            icon = Res.drawable.sidebar_search,
                            contentDescription = stringResource(Res.string.compose_nav_search),
                        )
                        NavItem(
                            selected = selectedTab == AppScreenTab.Library,
                            onClick = { onTabSelected(AppScreenTab.Library) },
                            icon = Res.drawable.sidebar_library,
                            contentDescription = stringResource(Res.string.compose_nav_library),
                        )
                        NavItem(
                            selected = selectedTab == AppScreenTab.Settings,
                            onClick = { onTabSelected(AppScreenTab.Settings) },
                        ) {
                            ProfileSwitcherTab(
                                selected = selectedTab == AppScreenTab.Settings,
                                onClick = { onTabSelected(AppScreenTab.Settings) },
                                onProfileSelected = onProfileSelected,
                                onAddProfileRequested = onAddProfileRequested,
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
          Box(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (useNavigationRail) {
                    NuvioNavigationRail(items = floatingNavigationItems)
                }
                if (useTvSidebar) {
                    // The TV rail is plain page background; the sidebar itself is drawn on top below.
                    Spacer(
                        modifier = Modifier
                            .width(TvSidebarRailWidth)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.background),
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        // The rail already covers the leading notch inset.
                        .then(
                            if (useNavigationRail) {
                                Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    CompositionLocalProvider(
                        LocalNuvioBottomNavigationOverlayPadding provides if (useNativeBottomTabs) 49.dp else if (!showTabletTopBar && !useNavigationRail && navBarStyleSetting != NavBarStyle.CLASSIC) 72.dp else 0.dp,
                        LocalNuvioNavBarScrollState provides navBarScrollState,
                        LocalTvSidebarActive provides useTvSidebar,
                    ) {
                        AppTabHost(
                            selectedTab = selectedTab,
                            requests = requests,
                            state = state,
                            actions = tabActions,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (showTabletTopBar || navBarStyleSetting != NavBarStyle.CLASSIC) Modifier.hazeSource(state = navBarHazeState) else Modifier)
                                .then(if (navBarStyleSetting == NavBarStyle.ADAPTIVE) Modifier.nestedScroll(navBarScrollState.nestedScrollConnection) else Modifier)
                                .padding(innerPadding),
                        )
                    }

                    if (iguaniPage != null) {
                        // Opaque, and it takes every touch so the tab underneath never reacts.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background)
                                .nuvioConsumePointerEvents()
                                .then(
                                    if (usePhoneSections) {
                                        // Below the pill row; the pages pad their bottom for the floating tab bar.
                                        Modifier
                                            .padding(top = iguaniPhoneSectionBarTotalHeight())
                                            .consumeWindowInsets(WindowInsets.statusBars)
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            // Live TV is ported from the TV in TV dp; the rest of the wide UI is in TV
                            // screenshot px. Scale it up like Sports / Calendar scale themselves (to 85% of
                            // the TV's 885 dp content width) and keep its wide layout.
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val baseDensity = LocalDensity.current
                                val liveScale = if (useTvSidebar) (maxWidth / (885.dp * 0.85f)).coerceIn(1f, 1.6f) else 1f
                                val pageDensity = remember(baseDensity, liveScale) {
                                    Density(baseDensity.density * liveScale, baseDensity.fontScale)
                                }
                                CompositionLocalProvider(LocalTvSidebarActive provides useTvSidebar) {
                                    when (iguaniPage) {
                                        IguaniPage.LiveTv -> CompositionLocalProvider(LocalDensity provides pageDensity) {
                                            IguaniLiveTvScreen(modifier = Modifier.fillMaxSize())
                                        }
                                        IguaniPage.Sports -> IguaniSportsScreen(modifier = Modifier.fillMaxSize())
                                        IguaniPage.Calendar -> IguaniCalendarScreen(modifier = Modifier.fillMaxSize())
                                    }
                                }
                            }
                        }
                    }

                    if (showTabletTopBar && !useTvSidebar && !useNativeBottomTabs) {
                        val tabletNavBarScrollState = remember { NuvioNavBarScrollState().apply { collapse() } }
                        FloatingNavigationBar(
                            modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 416.dp),
                            scrollState = tabletNavBarScrollState,
                            hazeState = navBarHazeState,
                            contentPadding = PaddingValues(
                                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp,
                                bottom = 8.dp,
                            ),
                            compactSize = true,
                            items = floatingNavigationItems,
                            glowEnabled = navBarGlowEnabled,
                        )
                    }

                    if (!showTabletTopBar && !useNavigationRail && !useNativeBottomTabs && navBarStyleSetting != NavBarStyle.CLASSIC) {
                        when (navBarStyleSetting) {
                            NavBarStyle.EXPANDED -> navBarScrollState.expand()
                            NavBarStyle.COMPACT -> navBarScrollState.collapse()
                            else -> {}
                        }
                        FloatingNavigationBar(
                            modifier = Modifier.align(Alignment.BottomCenter),
                            scrollState = navBarScrollState,
                            hazeState = navBarHazeState,
                            items = floatingNavigationItems,
                            glowEnabled = navBarGlowEnabled,
                        )
                    }
                }
            }

            val homeBarScrolled by animateFloatAsState(
                targetValue = if (com.nuvio.app.core.ui.IguaniHomeScroll.scrolledPastHero.value) 1f else 0f,
                animationSpec = tween(durationMillis = 200),
                label = "home_pill_bar_backdrop",
            )
            if (usePhoneSections && tabsRouteActive && (iguaniPage != null || selectedTab == AppScreenTab.Home)) {
                // Seasonal snow over Home, like the TV and the wide layout (under the pills and tab bar).
                if (iguaniPage == null) {
                    TvSeasonalEffects(
                        ready = initialHomeReady,
                        active = rootRouteActive,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                IguaniPhoneSectionBar(
                    selected = when (iguaniPage) {
                        IguaniPage.LiveTv -> IguaniPhoneSection.LiveTv
                        IguaniPage.Sports -> IguaniPhoneSection.Sports
                        IguaniPage.Calendar -> IguaniPhoneSection.Calendar
                        null -> IguaniPhoneSection.Home
                    },
                    onSelect = { section ->
                        iguaniPageName = when (section) {
                            IguaniPhoneSection.Home -> null
                            IguaniPhoneSection.LiveTv -> IguaniPage.LiveTv.name
                            IguaniPhoneSection.Sports -> IguaniPage.Sports.name
                            IguaniPhoneSection.Calendar -> IguaniPage.Calendar.name
                        }
                    },
                    solidBackground = if (iguaniPage != null) MaterialTheme.colorScheme.background else null,
                    scrolledFraction = { homeBarScrolled },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        // Phone landscape: start after the navigation rail instead of over it.
                        .then(
                            if (useNavigationRail) {
                                Modifier
                                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                                    .padding(start = com.nuvio.app.core.ui.NuvioNavigationRailWidth)
                            } else {
                                Modifier
                            },
                        ),
                )
            }

            if (useTvSidebar) {
                val tvSidebarProgress by animateFloatAsState(
                    targetValue = if (tvSidebarExpanded || DebugIguaniPage.sidebarExpanded) 1f else 0f,
                    animationSpec = tween(durationMillis = 220),
                    label = "tv_sidebar_scrim",
                )
                if (tvSidebarExpanded || DebugIguaniPage.sidebarExpanded || tvSidebarProgress > 0.01f) {
                    // TV ModalNavigationDrawer scrim: the page dims to half while the drawer is open.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = tvSidebarProgress }
                            .background(Color.Black.copy(alpha = 0.5f))
                            .pointerInput(Unit) {
                                detectTapGestures { tvSidebarExpanded = false }
                            },
                    )
                }
                TvSidebar(
                    entries = tvSidebarEntries,
                    expanded = tvSidebarExpanded,
                    onExpandedChange = { tvSidebarExpanded = it },
                    onProfileClick = onAddProfileRequested,
                    modifier = Modifier.align(Alignment.TopStart),
                )
                // Seasonal snow / fireworks over Home, like the TV (Auto by date, on by default).
                if (selectedTab == AppScreenTab.Home && iguaniPage == null) {
                    TvSeasonalEffects(
                        ready = initialHomeReady,
                        active = rootRouteActive,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = 1f - tvSidebarProgress },
                    )
                }
            }
          }
        }
    }
}

/** iGuani: TV pages without a native tab, reachable from the wide-window sidebar. */
internal enum class IguaniPage { LiveTv, Sports, Calendar }

/** Debug builds only (set by the iOS debug route): which iGuani page to open at launch. */
object DebugIguaniPage {
    var initial: String? = null
    /** Debug screenshot route "sidebar": hold the TV sidebar open. */
    var sidebarExpanded: Boolean = false
    /** Debug screenshot route "<spec>@<px>": scroll the details page (and Home / Sports) this far. */
    var detailsScrollPx: Int = 0
}

/**
 * Debug screenshot loop only (the value is 0 unless a Debug build was launched with "<route>@<px>"):
 * once the list has content, scroll it down by that many px so sim-shot can capture a scrolled page.
 */
@androidx.compose.runtime.Composable
internal fun DebugScrollEffect(
    state: androidx.compose.foundation.gestures.ScrollableState,
    hasContent: () -> Boolean,
) {
    androidx.compose.runtime.LaunchedEffect(state) {
        val px = DebugIguaniPage.detailsScrollPx
        if (px <= 0) return@LaunchedEffect
        kotlinx.coroutines.delay(3_000)
        repeat(30) {
            if (hasContent()) return@repeat
            kotlinx.coroutines.delay(500)
        }
        kotlinx.coroutines.delay(1_500)
        state.scrollBy(px.toFloat())
    }
}

/**
 * Phone in landscape: the window is wider than tall and too short for a bottom bar.
 * 480dp matches Material's compact-height class; every iPhone in landscape is below it
 * (UIKit reports verticalSizeClass == .compact there) and no iPad window reaches it
 * in normal use.
 */
internal fun isCompactHeightLandscape(width: Dp, height: Dp): Boolean =
    height < 480.dp && width > height
