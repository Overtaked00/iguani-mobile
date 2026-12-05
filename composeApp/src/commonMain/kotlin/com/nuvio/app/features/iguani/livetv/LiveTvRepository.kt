package com.nuvio.app.features.iguani.livetv

import co.touchlab.kermit.Logger
import com.nuvio.app.core.time.parseZonedIsoDateTimeToEpochMs
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.watchprogress.ContinueWatchingEnrichmentStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

/**
 * The Live TV guide, loaded like the TV app's LiveTvRepository: GET [LIVE_TV_GUIDE_URL], kept in memory for 10 min,
 * refreshed every 5 min while the page is open; the last good copy is saved on the device for an instant first paint
 * (stale-while-revalidate) and used when the network fails.
 */
internal object LiveTvRepository {
    private val log = Logger.withTag("IguaniLiveTv")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mutex = Mutex()

    var cached: LiveGuide? = null
        private set
    private var cachedAtMs = 0L

    /** Saved copy (the device's key-value store): only the shows not over yet, descriptions trimmed. */
    private const val DISK_KEY = "iguani_livetv_guide_v1"
    private const val DISK_KEEP_MS = 16 * 3_600_000L
    private const val MAX_BYTES = 8 * 1024 * 1024

    private fun parseTime(s: String?): Long {
        if (s.isNullOrBlank()) return 0L
        parseZonedIsoDateTimeToEpochMs(s)?.let { return it }
        return runCatching { Instant.parse(s).toEpochMilliseconds() }.getOrDefault(0L)
    }

    private fun JsonObject.str(key: String): String? {
        val e = this[key] ?: return null
        if (e is JsonNull) return null
        return (e as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    private fun JsonObject.int(key: String): Int = (this[key] as? JsonPrimitive)?.intOrNull ?: 0

    private fun JsonObject.bool(key: String): Boolean? {
        val e = this[key] ?: return null
        if (e is JsonNull) return null
        return (e as? JsonPrimitive)?.booleanOrNull
    }

    private fun JsonElement.arr(): JsonArray = (this as? JsonArray) ?: JsonArray(emptyList())

    fun parse(text: String): LiveGuide {
        val parseNow = liveNowMs()
        val root = json.parseToJsonElement(text).jsonObject
        val cats = root["categories"]?.arr().orEmpty()
        val chans = root["channels"]?.arr().orEmpty()
        val channels = ArrayList<LiveChannel>(chans.size)
        for (ce in chans) {
            val c = ce as? JsonObject ?: continue
            val progs = c["programs"]?.arr().orEmpty()
            val list = ArrayList<LiveProgram>(progs.size)
            for (pe in progs) {
                val p = pe as? JsonObject ?: continue
                val start = parseTime(p.str("start"))
                val end = parseTime(p.str("end"))
                if (start <= 0L || end <= start) continue
                if (end <= parseNow) continue // already over (a saved guide can be hours old)
                val isNew = p.bool("isNew")
                list += LiveProgram(
                    startMs = start,
                    endMs = end,
                    title = p.str("title") ?: "Live",
                    sub = p.str("sub"),
                    desc = p.str("desc"),
                    img = p.str("img"),
                    isNew = isNew ?: false,
                    newKnown = isNew != null,
                )
            }
            val id = c.str("id") ?: continue
            channels += LiveChannel(
                id = id,
                num = c.int("num"),
                name = c.str("name") ?: id,
                cat = c.str("cat").orEmpty(),
                logo = c.str("logo"),
                live = c.bool("live") ?: false,
                programs = list.sortedBy { it.startMs },
            )
        }
        return LiveGuide(
            updatedMs = parseTime(root.str("updated")),
            categories = cats.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } },
            channels = channels.sortedBy { it.num },
        )
    }

    /** The guide saved on this device, for an instant first paint. Null when there is none. */
    suspend fun diskCopy(): LiveGuide? = withContext(Dispatchers.Default) {
        cached?.let { return@withContext it }
        val text = runCatching { ContinueWatchingEnrichmentStorage.loadPayload(DISK_KEY) }.getOrNull()
            ?: return@withContext null
        runCatching { parse(text) }.getOrNull()?.takeIf { it.channels.isNotEmpty() }?.also {
            if (cached == null) {
                cached = it
                cachedAtMs = 0L // counts as old: the next load still fetches
            }
        }
    }

    /** The guide, at most [maxAgeMs] old. On a network failure: the last good copy. */
    suspend fun load(maxAgeMs: Long = 10 * 60_000L, force: Boolean = false): LiveGuide? = mutex.withLock {
        val now = liveNowMs()
        cached?.let { if (!force && cachedAtMs > 0L && now - cachedAtMs < maxAgeMs) return@withLock it }
        val fresh = withContext(Dispatchers.IO) {
            runCatching {
                withTimeoutOrNull(30_000L) {
                    val response = httpRequestRaw(
                        method = "GET",
                        url = LIVE_TV_GUIDE_URL,
                        headers = mapOf("User-Agent" to "iGuani-Mobile", "Accept" to "application/json"),
                        body = "",
                        maxResponseBodyBytes = MAX_BYTES,
                    )
                    if (response.status !in 200..299) error("HTTP ${response.status}")
                    parse(response.body)
                }
            }.onFailure { log.w(it) { "guide load failed" } }.getOrNull()
        }
        if (fresh != null && fresh.channels.isNotEmpty()) {
            cached = fresh
            cachedAtMs = now
            withContext(Dispatchers.Default) { runCatching { saveCompact(fresh, now) } }
            return@withLock fresh
        }
        cached
    }

    private fun saveCompact(guide: LiveGuide, now: Long) {
        val text = buildJsonObject {
            put("updated", Instant.fromEpochMilliseconds(guide.updatedMs.coerceAtLeast(0L)).toString())
            put("categories", buildJsonArray { guide.categories.forEach { add(JsonPrimitive(it)) } })
            put("channels", buildJsonArray {
                guide.channels.forEach { c ->
                    add(buildJsonObject {
                        put("id", c.id)
                        put("num", c.num)
                        put("name", c.name)
                        put("cat", c.cat)
                        c.logo?.let { put("logo", it) }
                        put("live", c.live)
                        put("programs", buildJsonArray {
                            c.programs.filter { it.endMs > now && it.startMs < now + DISK_KEEP_MS }.forEach { p ->
                                add(buildJsonObject {
                                    put("start", Instant.fromEpochMilliseconds(p.startMs).toString())
                                    put("end", Instant.fromEpochMilliseconds(p.endMs).toString())
                                    put("title", p.title)
                                    p.sub?.let { put("sub", it) }
                                    p.desc?.let { put("desc", it.take(220)) }
                                    p.img?.let { put("img", it) }
                                    if (p.newKnown) put("isNew", p.isNew)
                                })
                            }
                        })
                    })
                }
            })
        }.toString()
        ContinueWatchingEnrichmentStorage.savePayload(DISK_KEY, text)
    }
}
