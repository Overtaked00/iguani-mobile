package com.nuvio.app.features.plugins

import kotlin.test.Test
import kotlin.test.assertEquals

class PluginLiveTypeTest {

    @Test
    fun `live sports games and channels use the live plugin type`() {
        assertEquals("live", pluginTypeFor("tv", "sports:ngramblingstate-tennesseestate-20261204"))
        assertEquals("live", pluginTypeFor("tv", "sports:ch:espn"))
    }

    @Test
    fun `other titles keep their own type`() {
        assertEquals("movie", pluginTypeFor("movie", "tt0111161"))
        assertEquals("series", pluginTypeFor("series", "tt2575988:5:8"))
    }

    @Test
    fun `live plugin is found only for live ids`() {
        val live = PluginScraper(
            id = "repo:iguani-live",
            repositoryUrl = "repo",
            name = "iGuani Live",
            description = "",
            version = "1.2.8",
            filename = "live.js",
            supportedTypes = listOf("live"),
            enabled = true,
            manifestEnabled = true,
            code = "",
        )
        assertEquals(true, live.supportsType(pluginTypeFor("tv", "sports:ch:espn")))
        assertEquals(false, live.supportsType("tv"))
    }
}
