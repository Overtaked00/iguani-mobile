package com.nuvio.app.features.home

import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * iGuani: Home's Continue Watching list (with progress, Next Up and resume info), shared with
 * service pages. A service page's "Continue Watching · Netflix" row comes from an addon catalog
 * ("cw-…") that only says which titles belong to that service; the cards themselves are Home's,
 * so they look and resume exactly like Home. Mirrors the TV app's IguaniContinueWatching.
 */
object SharedContinueWatching {
    private val _items = MutableStateFlow<List<ContinueWatchingItem>>(emptyList())
    val items: StateFlow<List<ContinueWatchingItem>> = _items.asStateFlow()

    fun publish(items: List<ContinueWatchingItem>) {
        if (_items.value != items) _items.value = items
    }
}

/** A service-page row that lists Continue Watching (the TV app checks for "cw-" catalog ids). */
internal fun isServiceContinueWatchingRow(catalogId: String?, title: String): Boolean =
    catalogId?.startsWith("cw-", ignoreCase = true) == true ||
        title.trim().startsWith("Continue Watching", ignoreCase = true)

/** Home's items for the titles in a service row, in Home's order. */
internal fun List<ContinueWatchingItem>.forServiceRow(ids: Set<String>): List<ContinueWatchingItem> =
    filter { it.parentMetaId in ids }
