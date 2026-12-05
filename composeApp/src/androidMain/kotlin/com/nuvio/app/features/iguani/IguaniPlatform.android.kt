package com.nuvio.app.features.iguani

import android.content.Context
import android.content.SharedPreferences
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal actual object IguaniPlatform {
    private const val PREFS = "iguani_data"
    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    actual fun nowMs(): Long = System.currentTimeMillis()

    actual fun utcOffsetMs(atMs: Long): Long = TimeZone.getDefault().getOffset(atMs).toLong()

    actual fun zoneId(): String = TimeZone.getDefault().id

    actual fun zoneShortName(atMs: Long): String {
        val zone = TimeZone.getDefault()
        return zone.getDisplayName(zone.inDaylightTime(Date(atMs)), TimeZone.SHORT, Locale.US)
    }

    actual fun loadString(key: String): String? = preferences?.getString(key, null)

    actual fun saveString(key: String, value: String) {
        preferences?.edit()?.putString(key, value)?.apply()
    }
}
