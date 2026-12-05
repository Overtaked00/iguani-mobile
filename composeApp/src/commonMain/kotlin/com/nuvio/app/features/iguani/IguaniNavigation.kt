package com.nuvio.app.features.iguani

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.app.core.deeplink.AppDeepLink
import com.nuvio.app.core.deeplink.AppDeepLinkRepository

/**
 * How iGuani Sports / Calendar open a title's page: (type, id, title).
 *
 * HOOK FOR THE SHELL (minimal, optional): where the sidebar shows IguaniSportsScreen / IguaniCalendarScreen, provide
 *
 *     CompositionLocalProvider(
 *         LocalIguaniOpenMeta provides { type, id, title ->
 *             navController.navigate(DetailRoute(type = type, id = id, title = title))
 *         }
 *     ) { IguaniSportsScreen() }
 *
 * which is exactly what a poster in the Sports Live catalog does (CatalogDestination.openPreview: type "tv",
 * id "sports:<game>"; the details page then lists the game's streams through the iGuani Live plugin).
 *
 * Without it, the screens fall back to the app's deep-link path (AppDeepLinkRepository → MainAppContent opens the
 * same DetailRoute, but first switches to the Home tab).
 */
val LocalIguaniOpenMeta = staticCompositionLocalOf<((type: String, id: String, title: String) -> Unit)?> { null }

@Composable
internal fun rememberIguaniOpenMeta(): (type: String, id: String, title: String) -> Unit {
    val provided = LocalIguaniOpenMeta.current
    return provided ?: { type, id, _ -> AppDeepLinkRepository.open(AppDeepLink.Meta(type = type, id = id)) }
}
