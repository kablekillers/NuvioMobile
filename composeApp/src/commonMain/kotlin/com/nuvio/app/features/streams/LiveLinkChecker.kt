package com.nuvio.app.features.streams

import androidx.compose.runtime.mutableStateMapOf
import com.nuvio.app.features.player.sanitizePlaybackHeaders
import com.nuvio.app.features.sports.SportsMultiviewSourceSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class LinkHealth { Checking, Ok, Verified, Dead }

/** What one quick look at a live link found. */
internal enum class LiveProbeState { Verified, Dead, Unclear }

internal data class LiveProbe(val state: LiveProbeState, val height: Int = 0)

/**
 * Quick reachability test for a direct live link with the headers it needs:
 * true = answers with playable media / a real HLS playlist, false = dead
 * (error status, HTML error page, empty playlist, no answer), null = can't tell.
 */
internal expect suspend fun probeLiveLink(url: String, headers: Map<String, String>): Boolean?

/** Like [probeLiveLink], but says whether the stream was really seen and its best picture height. */
internal expect suspend fun probeLiveLinkDetailed(url: String, headers: Map<String, String>): LiveProbe

/** The add-on marks its best links with ⚡ (PenguPlay: "the theoretical best to use"). */
internal fun addonMarkedBest(text: String): Boolean = '\u26A1' in text

/** Picture height a link advertises in its name ("1080p", "4K", "FHD"…); 0 when it doesn't say. */
internal fun advertisedHeight(text: String): Int {
    Regex("""\b(2160|1440|1080|720|576|540|480|360|240)[pi]?\b""", RegexOption.IGNORE_CASE).find(text)
        ?.let { return it.groupValues[1].toInt() }
    val t = text.lowercase()
    return when {
        Regex("""\b(4k|uhd)\b""").containsMatchIn(t) -> 2160
        Regex("""\bfhd\b|full ?hd""").containsMatchIn(t) -> 1080
        Regex("""\bhd\b""").containsMatchIn(t) -> 720
        Regex("""\bsd\b""").containsMatchIn(t) -> 480
        else -> 0
    }
}

internal fun advertisedBitrate(text: String): Double {
    val m = Regex("""(\d+(?:\.\d+)?)\s*(mbps|kbps)""", RegexOption.IGNORE_CASE).find(text) ?: return 0.0
    val n = m.groupValues[1].toDoubleOrNull() ?: return 0.0
    return if (m.groupValues[2].equals("mbps", true)) n * 1e6 else n * 1e3
}

/**
 * Tests live sports / TV links, the way the SportsHub add-on does: highest quality first,
 * six at a time, stopping as soon as one batch has a link that really plays. Results are
 * kept for 30 seconds and shared by the stream list, Multi-View and Live TV.
 * Links that aren't plain direct URLs (torrents, debrid, external apps) aren't tested and always show.
 */
internal object LiveLinkChecker {
    private const val TTL_MILLIS = 30_000L
    private const val BATCH = 6
    private const val MAX_PROBES = 24
    private val liveTypes = setOf("tv", "sport", "sports", "channel", "channels", "livetv", "live", "event", "events")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val results = mutableStateMapOf<String, Pair<LinkHealth, Long>>()
    private val measured = mutableStateMapOf<String, Int>()
    private val pending = mutableMapOf<String, Deferred<LiveProbe>>()
    private val pendingLock = Mutex()
    private const val FAILED_TTL_MILLIS = 120_000L
    private val failed = mutableMapOf<String, Long>()

    /** A link that dropped while playing: skipped for two minutes so the next best one is used. */
    fun markFailed(url: String, headers: Map<String, String>) {
        val key = keyOf(url, headers)
        synchronized(failed) { failed[key] = now() }
        results[key] = LinkHealth.Dead to now()
    }

    fun isRecentlyFailed(url: String, headers: Map<String, String>): Boolean = recentlyFailed(keyOf(url, headers))

    private fun recentlyFailed(key: String): Boolean =
        synchronized(failed) { failed[key]?.let { now() - it < FAILED_TTL_MILLIS } ?: false }

    fun appliesTo(type: String?): Boolean = type?.lowercase()?.trim() in liveTypes

    private fun now() = kotlin.time.Clock.System.now().toEpochMilliseconds()

    private fun headersOf(stream: StreamItem) = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)

    private fun key(stream: StreamItem): String? = SportsMultiviewSourceSelection.directUrl(stream)
        ?.let { url -> keyOf(url, headersOf(stream)) }

    private fun keyOf(url: String, headers: Map<String, String>) =
        url + "|" + headers.entries.sortedBy { it.key }.joinToString()

    /** null when the link isn't tested (always shown). */
    fun health(stream: StreamItem): LinkHealth? {
        val key = key(stream) ?: return null
        return results[key]?.first
    }

    /** Best known picture height: measured from the playlist when tested, else what the name says. */
    fun height(stream: StreamItem): Int =
        key(stream)?.let { measured[it] }?.takeIf { it > 0 } ?: advertisedHeight(label(stream))

    private fun label(stream: StreamItem) = listOfNotNull(stream.name, stream.title, stream.description).joinToString(" ")

    /** Sort key: links that really played first, then the sharpest picture, then bitrate. */
    fun rank(stream: StreamItem): Double {
        val verified = if (health(stream) == LinkHealth.Verified) 1e12 else 0.0
        val marked = if (addonMarkedBest(label(stream))) 1e11 else 0.0
        return verified + marked + height(stream) * 1e6 + advertisedBitrate(label(stream)) / 1e3
    }

    /** One shared test per link at a time, and the answer reused for 30 seconds. */
    private suspend fun probeShared(key: String, url: String, headers: Map<String, String>): LiveProbe {
        val job = pendingLock.withLock {
            pending[key] ?: scope.async {
                withTimeoutOrNull(7_000) { runCatching { probeLiveLinkDetailed(url, headers) }.getOrNull() }
                    ?: LiveProbe(LiveProbeState.Unclear)
            }.also { pending[key] = it }
        }
        return try { job.await() } finally { pendingLock.withLock { if (pending[key] === job) pending.remove(key) } }
    }

    private fun store(key: String, probe: LiveProbe) {
        results[key] = when (probe.state) {
            LiveProbeState.Verified -> LinkHealth.Verified
            LiveProbeState.Dead -> LinkHealth.Dead
            LiveProbeState.Unclear -> LinkHealth.Ok
        } to now()
        if (probe.height > 0) measured[key] = probe.height
    }

    fun check(streams: List<StreamItem>) {
        val time = now()
        val queue = LinkedHashMap<String, Pair<String, Map<String, String>>>()
        var alreadyWorking = false
        streams.sortedByDescending {
            (if (addonMarkedBest(label(it))) 1e11 else 0.0) + height(it) * 1e6 + advertisedBitrate(label(it)) / 1e3
        }.forEach { stream ->
            val url = SportsMultiviewSourceSelection.directUrl(stream) ?: return@forEach
            val headers = headersOf(stream)
            val key = keyOf(url, headers)
            if (key in queue) return@forEach
            val existing = results[key]
            if (existing != null && (existing.first == LinkHealth.Checking || time - existing.second < TTL_MILLIS)) {
                if (existing.first == LinkHealth.Verified) alreadyWorking = true
                return@forEach
            }
            queue[key] = url to headers
        }
        if (queue.isEmpty()) return
        queue.keys.forEach { results[it] = LinkHealth.Checking to time }
        scope.launch {
            var found = alreadyWorking
            var started = 0
            val entries = queue.entries.toList()
            for (batch in entries.chunked(BATCH)) {
                if (found || started >= MAX_PROBES) {
                    // Not needed: a link already works. These just show as normal.
                    withContext(Dispatchers.Main) { batch.forEach { results[it.key] = LinkHealth.Ok to now() } }
                    continue
                }
                started += batch.size
                val probes = batch.map { (key, req) -> async { key to probeShared(key, req.first, req.second) } }.awaitAll()
                withContext(Dispatchers.Main) { probes.forEach { (key, probe) -> store(key, probe) } }
                if (probes.any { it.second.state == LiveProbeState.Verified }) found = true
            }
        }
    }

    /**
     * The first working link from [candidates] (url + headers), tested best quality first, six at a
     * time. Unclear answers count as fine when nothing is verified. null only when every one is dead.
     */
    suspend fun firstWorking(
        candidates: List<Pair<String, Map<String, String>>>,
        labels: List<String> = emptyList(),
        requireVerified: Boolean = false,
        pickSharpest: Boolean = false,
    ): Int? {
        if (candidates.isEmpty()) return null
        // ⚡-marked links first, then the sharpest picture; links that just dropped are skipped.
        val order = candidates.indices
            .filterNot { recentlyFailed(keyOf(candidates[it].first, candidates[it].second)) }
            .sortedByDescending {
                val label = labels.getOrNull(it).orEmpty()
                val h = advertisedHeight(label)
                // A link that doesn't say its quality is tried after HD links but before SD ones.
                (if (addonMarkedBest(label)) 100_000 else 0) + (if (h == 0) 600 else h)
            }
        if (order.isEmpty()) return if (requireVerified) null else 0
        var fallback: Int? = null
        var started = 0
        for (batch in order.chunked(BATCH)) {
            if (started >= MAX_PROBES) break
            started += batch.size
            val probes = coroutineScope {
                batch.map { index ->
                    async {
                        val (url, headers) = candidates[index]
                        val key = keyOf(url, headers)
                        val cached = results[key]?.takeIf { now() - it.second < TTL_MILLIS && it.first != LinkHealth.Checking }
                        val state = when (cached?.first) {
                            LinkHealth.Verified -> LiveProbeState.Verified
                            LinkHealth.Dead -> LiveProbeState.Dead
                            LinkHealth.Ok -> LiveProbeState.Unclear
                            else -> probeShared(key, url, headers).also { p -> withContext(Dispatchers.Main) { store(key, p) } }.state
                        }
                        index to state
                    }
                }.awaitAll()
            }
            val verified = probes.filter { it.second == LiveProbeState.Verified }
            if (verified.isNotEmpty()) {
                if (!pickSharpest) return verified.first().first
                // Of the links in this batch that play, the sharpest measured picture.
                return verified.maxBy { (index, _) ->
                    val (url, headers) = candidates[index]
                    measured[keyOf(url, headers)]?.takeIf { it > 0 } ?: advertisedHeight(labels.getOrNull(index).orEmpty())
                }.first
            }
            if (fallback == null) fallback = probes.firstOrNull { it.second == LiveProbeState.Unclear }?.first
        }
        if (requireVerified) return null
        return fallback ?: order.drop(started).firstOrNull()
    }
}
