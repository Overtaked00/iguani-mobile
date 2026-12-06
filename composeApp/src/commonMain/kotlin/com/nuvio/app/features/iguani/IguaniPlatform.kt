package com.nuvio.app.features.iguani

/**
 * iGuani Sports / Calendar platform bits: the clock and time zone (there is no kotlinx-datetime in this app) and a
 * small key-value store (callers scope keys per profile with ProfileScopedKey).
 * Android: [IguaniPlatform.initialize] is called from MainActivity.onCreate next to the other storages.
 */
internal expect object IguaniPlatform {
    fun nowMs(): Long

    /** The device time zone's offset from UTC at [atMs], in milliseconds. */
    fun utcOffsetMs(atMs: Long): Long

    /** The device time zone id, e.g. "America/Detroit". */
    fun zoneId(): String

    /** The zone's short name at [atMs], e.g. "EST" / "EDT" (may be "GMT-5" outside the US). */
    fun zoneShortName(atMs: Long): String

    fun loadString(key: String): String?

    fun saveString(key: String, value: String)

    /**
     * True in Debug binaries (the simulator loop, local runs). iGuani's account sync only reads and merges locally
     * then: nothing is written to the signed-in account from a debug or test run.
     */
    val isDebugBuild: Boolean
}
