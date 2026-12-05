package com.nuvio.app.features.iguani.livetv

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/**
 * How live links are ranked and checked, ported from the TV app's LiveLinkSpeed (core/player/LiveLinkSpeed.kt) and
 * its link panel (LiveTvPanels.kt), the Kotlin twin of the iGuani Live plugin's speed() check: one recent segment is
 * downloaded and its load time compared with its play time; under 0.8 it keeps up, over it will buffer. Links that
 * failed or were slow here are remembered for 30 min per channel and go last.
 */
internal object LiveLinkSpeed {
    private val log = Logger.withTag("IguaniLiveLinks")
    const val KEEPS_UP = 0.8
    const val LONG_WINDOW_SEC = 18.0
    private const val RESULT_TTL_MS = 5 * 60_000L
    private const val SLOW_TTL_MS = 30 * 60_000L

    private val clock = TimeSource.Monotonic
    private val origin = clock.markNow()
    private fun elapsedMs(): Long = origin.elapsedNow().inWholeMilliseconds

    class Result(val ratio: Double, val windowSec: Double, val atMs: Long, val height: Int = 0)

    private val results = HashMap<String, Result>()
    private val slow = HashMap<String, Long>()

    private fun fresh(url: String): Result? =
        results[url]?.takeIf { elapsedMs() - it.atMs < RESULT_TTL_MS }

    fun ratioOf(url: String?): Double? = url?.let { fresh(it)?.ratio }

    /** "Smooth on this device" / "Slow on this device" once measured. */
    fun note(url: String?): String? = ratioOf(url)?.let { if (it < KEEPS_UP) "Smooth on this device" else "Slow on this device" }

    fun markSlow(channelId: String?, url: String?) {
        if (channelId == null || url == null) return
        slow["$channelId|$url"] = elapsedMs()
    }

    fun isSlow(channelId: String?, url: String?): Boolean {
        if (channelId == null || url == null) return false
        val at = slow["$channelId|$url"] ?: return false
        if (elapsedMs() - at > SLOW_TTL_MS) {
            slow.remove("$channelId|$url")
            return false
        }
        return true
    }

    const val LANG_ENGLISH = 0
    const val LANG_UNKNOWN = 1
    const val LANG_OTHER = 2

    private val ENGLISH = Regex("""\benglish\b|recommended|𝗥𝗘𝗖𝗢𝗠𝗠𝗘𝗡𝗗𝗘𝗗""", RegexOption.IGNORE_CASE)
    private val OTHER_LANGUAGE = Regex(
        """\b(spanish|espa[nñ]ol|latino|castellano|chinese|mandarin|cantonese|portuguese|portugu[eê]s|""" +
            """arabic|french|fran[cç]ais|german|deutsch|italian|italiano|russian|polish|polski|turkish|t[uü]rk[cç]e|""" +
            """hindi|tamil|telugu|bengali|urdu|korean|japanese|vietnamese|thai|indonesian|malay|dutch|greek|hebrew|""" +
            """persian|farsi|czech|bulgarian|romanian|hungarian|serbian|croatian|ukrainian|swedish|norwegian|danish|""" +
            """finnish)\b|中文|普通话|國語|国语|粤语|español|عربي""",
        RegexOption.IGNORE_CASE,
    )

    fun text(s: StreamItem) = listOfNotNull(s.name, s.title, s.description).joinToString(" ")

    fun urlOf(s: StreamItem): String? = s.playableDirectUrl

    /** English (or the RECOMMENDED pick) first, no language word next, another language last. */
    fun languageRank(s: StreamItem, pluginFirst: Boolean = false): Int {
        if (pluginFirst) return LANG_ENGLISH
        val t = text(s)
        return when {
            ENGLISH.containsMatchIn(t) -> LANG_ENGLISH
            OTHER_LANGUAGE.containsMatchIn(t) -> LANG_OTHER
            else -> LANG_UNKNOWN
        }
    }

    const val Q_SD = 0
    const val Q_HD = 1
    const val Q_FHD = 2
    const val Q_UHD = 3

    private val Q_UHD_RE = Regex("""\b(2160p?|4k|uhd)\b""", RegexOption.IGNORE_CASE)
    private val Q_FHD_RE = Regex("""\b(1080[pi]?|fhd|full ?hd)\b""", RegexOption.IGNORE_CASE)
    private val Q_HD_RE = Regex("""\b(720p?|hd)\b""", RegexOption.IGNORE_CASE)

    /** The RESOLUTION this device's check saw, else the name / title (1080p / FHD > 720p / HD > SD or unknown). */
    fun quality(s: StreamItem): Int {
        val h = urlOf(s)?.let(::fresh)?.height ?: 0
        if (h > 0) return when {
            h >= 2000 -> Q_UHD
            h >= 1000 -> Q_FHD
            h >= 700 -> Q_HD
            else -> Q_SD
        }
        val t = text(s)
        return when {
            Q_UHD_RE.containsMatchIn(t) -> Q_UHD
            Q_FHD_RE.containsMatchIn(t) -> Q_FHD
            Q_HD_RE.containsMatchIn(t) -> Q_HD
            else -> Q_SD
        }
    }

    private val MANUAL_ONLY = Regex("""may show another event|channel feed""", RegexOption.IGNORE_CASE)
    private val RECOMMENDED = Regex("""recommended|𝗥𝗘𝗖𝗢𝗠𝗠𝗘𝗡𝗗𝗘𝗗""", RegexOption.IGNORE_CASE)

    /** A channel's own feed that may be showing another event: listed for a manual choice only, never auto-started. */
    fun isManualOnly(s: StreamItem): Boolean = MANUAL_ONLY.containsMatchIn(text(s))

    fun isRecommended(s: StreamItem): Boolean = RECOMMENDED.containsMatchIn(text(s))

    const val TIER_RECOMMENDED = 0
    const val TIER_CHECKED = 1
    const val TIER_UNMARKED = 2
    const val TIER_UNSURE = 3
    const val TIER_MANUAL = 9

    /** The plugin's ✅ RECOMMENDED, then its other ✅ links, then unmarked ones, then 🟡 / ⏳ / ❔, manual-only never. */
    fun tier(s: StreamItem): Int {
        if (isManualOnly(s)) return TIER_MANUAL
        if (isRecommended(s)) return TIER_RECOMMENDED
        val name = s.name.orEmpty().trimStart()
        return when {
            name.startsWith("✅") -> TIER_CHECKED
            name.startsWith("🟡") || name.startsWith("⏳") || name.startsWith("❔") -> TIER_UNSURE
            else -> TIER_UNMARKED
        }
    }

    fun isKnownBad(channelId: String?, s: StreamItem): Boolean {
        val url = urlOf(s) ?: return false
        if (isSlow(channelId, url)) return true
        return (fresh(url)?.ratio ?: return false) >= KEEPS_UP
    }

    /**
     * Tune order, as on the TV: 1) the plugin's ✅ RECOMMENDED unless measured slow / stalled here; 2) then by [tier];
     * 3) inside a tier by language, then links that keep up (highest quality, long playlist window, faster), then
     * unmeasured in their order, then measured slow, then ones that failed here; 4) manual-only links last.
     */
    fun order(channelId: String?, streams: List<StreamItem>, pluginOrder: Boolean = false): List<StreamItem> {
        if (streams.size < 2) return streams
        fun bucket(s: StreamItem): Int {
            val url = urlOf(s)
            if (isSlow(channelId, url)) return 3
            val r = fresh(url ?: return 1) ?: return 1
            return if (r.ratio < KEEPS_UP) 0 else 2
        }
        class Ranked(val index: Int, val stream: StreamItem, val lang: Int, val bucket: Int, val tier: Int)
        val ranked = streams.mapIndexed { i, st ->
            val b = bucket(st)
            var t = tier(st)
            if (t == TIER_RECOMMENDED && b >= 2) t = TIER_CHECKED
            Ranked(i, st, languageRank(st, pluginOrder && i == 0), b, t)
        }
        val leadLang = ranked.filter { it.bucket <= 1 }.groupBy { it.tier }.mapValues { (_, rs) -> rs.minOf { it.lang } }
        return ranked.sortedWith(
            compareBy<Ranked>(
                { it.tier },
                { r -> if (leadLang[r.tier] == r.lang) -1 else r.lang },
                { it.bucket },
                { r -> if (r.bucket == 0) -quality(r.stream) else 0 },
                { r ->
                    val m = urlOf(r.stream)?.let(::fresh)
                    if (m != null && m.ratio < KEEPS_UP) (if (m.windowSec >= LONG_WINDOW_SEC) 0 else 1) else 0
                },
                { r ->
                    val m = urlOf(r.stream)?.let(::fresh)
                    if (m != null && m.ratio < KEEPS_UP) m.ratio else 0.0
                },
                { it.index },
            )
        ).map { it.stream }
    }

    /**
     * Measures up to [count] links at once within [budgetMs] in all. A link whose playlist does not answer at all is
     * remembered as failed on this channel (it goes last), which is the "link checking" before a tune.
     */
    suspend fun measure(channelId: String?, streams: List<StreamItem>, count: Int = 3, budgetMs: Long = 2_500L) {
        val todo = streams.asSequence()
            .filter { tier(it) != TIER_MANUAL }
            .mapNotNull { s -> urlOf(s)?.let { it to s } }
            .filter { (url, _) -> url.startsWith("http") && fresh(url) == null }
            .distinctBy { it.first }
            .take(count)
            .toList()
        if (todo.isEmpty()) return
        val deadline = elapsedMs() + budgetMs
        withTimeoutOrNull(budgetMs + 300L) {
            coroutineScope {
                todo.map { (url, s) ->
                    async(Dispatchers.IO) {
                        url to runCatching { speedOf(url, s.behaviorHints.proxyHeaders?.request.orEmpty(), deadline) }.getOrNull()
                    }
                }.awaitAll()
            }
        }?.forEach { (url, r) ->
            // applied here, on the caller, so the maps are never written from two threads
            when (r) {
                is Measured.Ok -> results.put(url, r.result)
                Measured.Failed -> markSlow(channelId, url)
                null -> Unit
            }
        }
        log.i { "measured ${todo.size} links: " + todo.joinToString { (u, _) -> fresh(u)?.let { r -> "${(r.ratio * 100).toInt() / 100.0}/${r.windowSec.toInt()}s" } ?: "-" } }
    }

    private sealed interface Measured {
        class Ok(val result: Result) : Measured
        /** The link answered with an error (not a timeout): dead right now. */
        data object Failed : Measured
    }

    private class Fetched(val bytes: Int, val body: String, val finalUrl: String)

    /** (response or null, answered with an error status). Null without the flag: out of time or no answer. */
    private suspend fun get(url: String, headers: Map<String, String>, deadline: Long, binary: Boolean): Pair<Fetched?, Boolean> {
        val left = deadline - elapsedMs()
        if (left < 200) return null to false
        val withUa = if (headers.keys.none { it.equals("User-Agent", true) }) headers + ("User-Agent" to "Mozilla/5.0") else headers
        val response = withTimeoutOrNull(left) {
            runCatching {
                httpRequestRaw(
                    method = "GET",
                    url = url,
                    headers = withUa,
                    body = "",
                    maxResponseBodyBytes = if (binary) 24 * 1024 * 1024 else 2 * 1024 * 1024,
                )
            }.getOrNull()
        } ?: return null to false
        if (response.status !in 200..299) return null to true
        return Fetched(response.bodyBytes.size, if (binary) "" else response.body, response.url.ifBlank { url }) to false
    }

    private val EXTINF = Regex("""#EXTINF:([\d.]+)[^\n]*\n\s*([^#\s][^\n]*)""")
    private val RESOLUTION = Regex("""RESOLUTION=\d+x(\d+)""")

    private suspend fun speedOf(url: String, headers: Map<String, String>, deadline: Long): Measured? {
        val (first, failed) = get(url, headers, deadline, binary = false)
        if (failed) return Measured.Failed
        if (first == null) return null
        var text = first.body
        var base = first.finalUrl
        var playedHeight = 0
        if (text.contains("#EXT-X-STREAM-INF")) {
            val lines = text.lines()
            var best: String? = null
            var bestHeight = -1
            lines.forEachIndexed { i, line ->
                if (!line.startsWith("#EXT-X-STREAM-INF")) return@forEachIndexed
                val h = RESOLUTION.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val u = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (u.isNotEmpty() && !u.startsWith("#") && h >= bestHeight) {
                    bestHeight = h
                    best = u
                }
            }
            playedHeight = bestHeight.coerceAtLeast(0)
            val variant = resolveUrl(best ?: return null, base)
            val (vpl, vfailed) = get(variant, headers, deadline, binary = false)
            if (vfailed) return Measured.Failed
            if (vpl == null) return null
            text = vpl.body
            base = vpl.finalUrl
        }
        val entries = EXTINF.findAll(text.replace("\r", "")).map { it.groupValues[1].toDouble() to it.groupValues[2].trim() }.toList()
        if (entries.isEmpty()) return null
        val window = entries.sumOf { it.first }
        val k = (entries.size - 2).coerceAtLeast(0)
        val t0 = elapsedMs()
        val (seg, segFailed) = get(resolveUrl(entries[k].second, base), headers, deadline, binary = true)
        if (segFailed) return Measured.Failed
        if (seg == null || seg.bytes == 0) return null
        val took = (elapsedMs() - t0) / 1000.0
        val dur = entries[k].first.takeIf { it > 0 } ?: 6.0
        return Measured.Ok(Result(took / dur, window, elapsedMs(), height = playedHeight))
    }

    /** [ref] against [base], like java.net.URL(URL(base), ref). */
    internal fun resolveUrl(ref: String, base: String): String {
        val r = ref.trim()
        if (r.startsWith("http://", true) || r.startsWith("https://", true)) return r
        val scheme = base.substringBefore("://", "https")
        val afterScheme = base.substringAfter("://", base)
        val host = afterScheme.substringBefore('/').substringBefore('?')
        if (r.startsWith("//")) return "$scheme:$r"
        if (r.startsWith("/")) return "$scheme://$host$r"
        val path = afterScheme.removePrefix(host).substringBefore('?').substringBefore('#')
        val dir = path.substringBeforeLast('/', "")
        return "$scheme://$host$dir/$r"
    }
}

// ---------------------------------------------------------------- the link list ("Switch link")

/** One row of the link list. */
internal class LiveLinkRow(
    val stream: StreamItem,
    val name: String,
    val detail: String,
    /** Shown before "More links": the best link of its quality tier. */
    val primary: Boolean = true,
)

private val MBPS = Regex("""(\d+(?:[.,]\d+)?)\s*Mbps""", RegexOption.IGNORE_CASE)
private val LEAD_MARKS = Regex("""^[\s✅🟡⏳❔❌⚠️🔴🟢•·\-]+""")
private val BOLD_RECOMMENDED = Regex("""𝗥𝗘𝗖𝗢𝗠𝗠𝗘𝗡𝗗𝗘𝗗|\bRECOMMENDED\b""")
private val CHECKED_AT = Regex("""checked\s+\d{1,2}:\d{2}\s*[AaPp]\.?[Mm]\.?""", RegexOption.IGNORE_CASE)
private val SPEED_NOTE = Regex("Smooth on this TV|Should play OK|May buffer on this TV|Slow on this TV")
private val SD_RE = Regex("""\bSD\b""")
private val ENGLISH_RE = Regex("""\benglish\b""", RegexOption.IGNORE_CASE)
private val DEAD_RE = Regex("""^\s*❌|\b(dead|offline|not working|down right now)\b""", RegexOption.IGNORE_CASE)

private fun qualityTier(s: StreamItem): Int = when (LiveLinkSpeed.quality(s)) {
    LiveLinkSpeed.Q_UHD, LiveLinkSpeed.Q_FHD -> 0
    LiveLinkSpeed.Q_HD -> 1
    else -> 2
}

/** "ESPN USA · DaddyLive": the link's name without the plugin's status marks. */
internal fun liveLinkName(s: StreamItem): String {
    val raw = s.name?.lineSequence()?.firstOrNull { it.isNotBlank() }
        ?: s.title?.lineSequence()?.firstOrNull { it.isNotBlank() }
        ?: s.addonName
    return raw.replace(BOLD_RECOMMENDED, "").replace(LEAD_MARKS, "").trim().trimEnd('·', '-', ' ').ifBlank { s.addonName }
}

/** "1080p · English · Smooth on this device · checked 9:41 PM" — only what the link (or this device's check) says. */
internal fun liveLinkDetail(s: StreamItem): String {
    val t = LiveLinkSpeed.text(s)
    val quality = when (LiveLinkSpeed.quality(s)) {
        LiveLinkSpeed.Q_UHD -> "4K"
        LiveLinkSpeed.Q_FHD -> "1080p"
        LiveLinkSpeed.Q_HD -> "720p"
        else -> if (SD_RE.containsMatchIn(t)) "SD" else null
    }
    val language = when {
        ENGLISH_RE.containsMatchIn(t) -> "English"
        LiveLinkSpeed.languageRank(s) == LiveLinkSpeed.LANG_OTHER -> "Other language"
        else -> null
    }
    val speed = LiveLinkSpeed.note(LiveLinkSpeed.urlOf(s)) ?: SPEED_NOTE.find(t)?.value?.replace("this TV", "this device")
    val mbps = MBPS.find(t)?.let { "${it.groupValues[1].replace(',', '.')} Mbps" }
    val checked = CHECKED_AT.find(t)?.value
    val rec = if (LiveLinkSpeed.isRecommended(s)) "Recommended" else null
    return listOfNotNull(quality, mbps, language, speed, checked, rec).joinToString(" · ")
}

/**
 * The links the list offers, condensed like the TV's link panel: dead links and other-language ones left out
 * ("Channel feed · may show another event" links only when nothing else is left), ONE best link per quality tier
 * (1080p, 720p, SD) first, the rest behind "More links (N)".
 */
internal fun liveLinkRows(channelId: String?, links: List<StreamItem>): List<LiveLinkRow> {
    val all = links.filter { !LiveLinkSpeed.urlOf(it).isNullOrBlank() }
    if (all.isEmpty()) return emptyList()
    fun isDead(s: StreamItem) = DEAD_RE.containsMatchIn(LiveLinkSpeed.text(s)) ||
        LiveLinkSpeed.isSlow(channelId, LiveLinkSpeed.urlOf(s))
    val usable = all.withIndex().filter { (_, s) -> !isDead(s) && LiveLinkSpeed.languageRank(s) != LiveLinkSpeed.LANG_OTHER }
        .ifEmpty { all.withIndex().toList() }
    val normal = usable.filter { (_, s) -> !LiveLinkSpeed.isManualOnly(s) }
    val shown = normal.ifEmpty { usable }
    fun smooth(s: StreamItem) = LiveLinkSpeed.ratioOf(LiveLinkSpeed.urlOf(s))?.let { it < LiveLinkSpeed.KEEPS_UP } == true
    val ranked = shown.sortedWith(
        compareBy<IndexedValue<StreamItem>>(
            { (_, s) -> qualityTier(s) },
            { (_, s) -> LiveLinkSpeed.tier(s) },
            { (_, s) -> if (smooth(s)) 0 else 1 },
            { (i, _) -> i },
        )
    )
    val best = ranked.groupBy { (_, s) -> qualityTier(s) }.values.map { it.first().index }.toSet()
    val primary = ranked.filter { (i, _) -> i in best }
    val rest = shown.filter { (i, _) -> i !in best }
    return primary.map { (_, s) -> LiveLinkRow(s, liveLinkName(s), liveLinkDetail(s), primary = true) } +
        rest.map { (_, s) -> LiveLinkRow(s, liveLinkName(s), liveLinkDetail(s), primary = false) }
}
