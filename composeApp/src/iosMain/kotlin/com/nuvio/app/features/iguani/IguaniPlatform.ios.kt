package com.nuvio.app.features.iguani

import platform.Foundation.NSDate
import platform.Foundation.NSTimeZone
import platform.Foundation.NSUserDefaults
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.timeIntervalSince1970
import kotlin.experimental.ExperimentalNativeApi

internal actual object IguaniPlatform {
    private fun date(atMs: Long): NSDate = NSDate.dateWithTimeIntervalSince1970(atMs.toDouble() / 1_000.0)

    actual fun nowMs(): Long = (NSDate().timeIntervalSince1970 * 1_000.0).toLong()

    actual fun utcOffsetMs(atMs: Long): Long =
        NSTimeZone.localTimeZone.secondsFromGMTForDate(date(atMs)).toLong() * 1_000L

    actual fun zoneId(): String = NSTimeZone.localTimeZone.name

    actual fun zoneShortName(atMs: Long): String =
        NSTimeZone.localTimeZone.abbreviationForDate(date(atMs)) ?: ""

    actual fun loadString(key: String): String? = NSUserDefaults.standardUserDefaults.stringForKey(key)

    actual fun saveString(key: String, value: String) {
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = key)
    }

    @OptIn(ExperimentalNativeApi::class)
    actual val isDebugBuild: Boolean = kotlin.native.Platform.isDebugBinary
}
