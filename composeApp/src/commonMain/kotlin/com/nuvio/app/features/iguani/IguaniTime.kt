package com.nuvio.app.features.iguani

/**
 * Local date / time helpers for iGuani Sports and Calendar. Dates are "epoch days" in the device time zone
 * (days since 1970-01-01); times are formatted the US way the TV uses ("7:30 PM").
 */
internal object IguaniTime {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60 * MINUTE_MS
    const val DAY_MS = 24 * HOUR_MS

    private val WEEKDAYS_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val WEEKDAYS_LONG = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    private val MONTHS_SHORT = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val MONTHS_LONG = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )

    fun now(): Long = IguaniPlatform.nowMs()

    /** The local calendar day of [ms]. */
    fun epochDay(ms: Long): Long = (ms + IguaniPlatform.utcOffsetMs(ms)).floorDiv(DAY_MS)

    fun today(): Long = epochDay(now())

    /** Start of the local day [day] (midnight), in epoch ms. */
    fun startOfDayMs(day: Long): Long {
        val guess = day * DAY_MS
        return guess - IguaniPlatform.utcOffsetMs(guess - IguaniPlatform.utcOffsetMs(guess))
    }

    /** 1 = Monday … 7 = Sunday. */
    fun isoDayOfWeek(day: Long): Int = ((day + 3).mod(7L)).toInt() + 1

    /** The Sunday that starts the (US) week holding [day]. */
    fun weekStart(day: Long): Long = day - (isoDayOfWeek(day) % 7)

    data class Ymd(val year: Int, val month: Int, val day: Int)

    /** Civil date of an epoch day (H. Hinnant's algorithm). */
    fun ymd(epochDay: Long): Ymd {
        val z = epochDay + 719_468
        val era = (if (z >= 0) z else z - 146_096) / 146_097
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        val y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        return Ymd((if (m <= 2) y + 1 else y).toInt(), m.toInt(), d.toInt())
    }

    fun epochDayOf(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1L else year.toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    /** "yyyy-MM-dd" → epoch day. */
    fun parseIsoDay(value: String?): Long? {
        val v = value?.trim()?.take(10) ?: return null
        if (v.length != 10 || v[4] != '-' || v[7] != '-') return null
        val y = v.substring(0, 4).toIntOrNull() ?: return null
        val m = v.substring(5, 7).toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val d = v.substring(8, 10).toIntOrNull()?.takeIf { it in 1..31 } ?: return null
        return epochDayOf(y, m, d)
    }

    private val ZONED = Regex(
        """^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?(?:\.\d{1,9})?(Z|[+-]\d{2}:?\d{2})$""",
    )

    /** An ISO time with a zone ("2026-12-06T18:00Z", "…T18:00:00.000Z", "…+01:00") → epoch ms. */
    fun parseInstant(value: String?): Long? {
        val m = ZONED.matchEntire(value?.trim() ?: return null) ?: return null
        val g = m.groupValues
        val day = epochDayOf(g[1].toInt(), g[2].toInt(), g[3].toInt())
        val secs = g[4].toInt() * 3600L + g[5].toInt() * 60L + (g[6].toIntOrNull() ?: 0)
        val zone = g[7]
        val offset = if (zone == "Z") 0L else {
            val sign = if (zone.startsWith("-")) -1 else 1
            val digits = zone.drop(1).replace(":", "")
            sign * (digits.take(2).toLong() * 3600L + digits.drop(2).toLong() * 60L)
        }
        return (day * 86_400L + secs - offset) * 1_000L
    }

    /** "7:30 PM". */
    fun time(ms: Long): String {
        val local = ms + IguaniPlatform.utcOffsetMs(ms)
        val minutes = (local.mod(DAY_MS)) / MINUTE_MS
        val h24 = (minutes / 60).toInt()
        val min = (minutes % 60).toInt()
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        return "$h12:${min.toString().padStart(2, '0')} ${if (h24 < 12) "AM" else "PM"}"
    }

    fun weekdayShort(day: Long): String = WEEKDAYS_SHORT[isoDayOfWeek(day) - 1]

    fun weekdayLong(day: Long): String = WEEKDAYS_LONG[isoDayOfWeek(day) - 1]

    fun monthLong(month: Int): String = MONTHS_LONG[(month - 1).coerceIn(0, 11)]

    /** "Dec 5". */
    fun shortDate(day: Long): String = ymd(day).let { "${MONTHS_SHORT[it.month - 1]} ${it.day}" }

    /** "Saturday, December 5". */
    fun longDate(day: Long): String = ymd(day).let { "${weekdayLong(day)}, ${MONTHS_LONG[it.month - 1]} ${it.day}" }

    /** "Dec 5, 2027". */
    fun yearDate(day: Long): String = ymd(day).let { "${MONTHS_SHORT[it.month - 1]} ${it.day}, ${it.year}" }

    /** "Today 7:30 PM", "Tomorrow 1:00 PM", "Wed 7:30 PM", "Dec 12 7:30 PM". */
    fun whenText(ms: Long, now: Long = now()): String {
        val d = epochDay(ms)
        val t = epochDay(now)
        val day = when {
            d == t -> "Today"
            d == t + 1 -> "Tomorrow"
            d in (t + 2)..(t + 6) -> weekdayShort(d)
            else -> shortDate(d)
        }
        return "$day ${time(ms)}"
    }

    /** "Detroit (EST)", like the TV's "Times in Detroit (EST)". */
    fun zoneLabel(atMs: Long = now()): String {
        val city = IguaniPlatform.zoneId().substringAfterLast('/').replace('_', ' ').trim()
        val short = IguaniPlatform.zoneShortName(atMs).trim()
        return when {
            city.isNotEmpty() && short.isNotEmpty() && !city.equals(short, ignoreCase = true) -> "$city ($short)"
            city.isNotEmpty() -> city
            else -> short
        }
    }
}
