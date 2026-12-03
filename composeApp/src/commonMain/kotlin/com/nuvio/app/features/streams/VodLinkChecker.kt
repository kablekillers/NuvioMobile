package com.nuvio.app.features.streams

import androidx.compose.runtime.mutableStateMapOf
import com.nuvio.app.features.player.sanitizePlaybackHeaders
import com.nuvio.app.features.sports.SportsMultiviewSourceSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** One look at a movie / episode link: did it send video, how fast did it start, how fast it downloads. */
internal data class VodProbe(val state: LiveProbeState, val firstByteMs: Long = 0, val mbps: Double = 0.0)

internal expect suspend fun probeVodLink(url: String, headers: Map<String, String>): VodProbe

/**
 * Tests movie and episode links in the background: highest quality first, six at a time, up to
 * 18 links. Links that send video get "⚡ Working" with their speed, and the best six (sharpest,
 * then fastest) go to the top of the list. Results are kept for 10 minutes.
 * Torrents, links that need preparing, and debrid links that aren't marked cached aren't
 * tested — opening those can start a download on the debrid account.
 */
internal object VodLinkChecker {
    private const val TTL_MILLIS = 10 * 60_000L
    private const val BATCH = 6
    private const val MAX_TESTS = 18
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val results = mutableStateMapOf<String, Pair<VodProbe, Long>>()
    private var job: Job? = null

    private fun now() = kotlin.time.Clock.System.now().toEpochMilliseconds()

    private fun label(stream: StreamItem) = listOfNotNull(stream.name, stream.title, stream.description).joinToString(" ")

    private val resolverPath = Regex("""/(resolve|playback|download)/|realdebrid|alldebrid|premiumize|torbox|debridlink""", RegexOption.IGNORE_CASE)
    private val cachedMark = Regex("""\+\]|\[\w+\+|⚡|\bcached\b|\binstant\b""", RegexOption.IGNORE_CASE)

    private fun urlOf(stream: StreamItem): String? {
        val url = SportsMultiviewSourceSelection.directUrl(stream) ?: return null
        if (resolverPath.containsMatchIn(url) && !cachedMark.containsMatchIn(label(stream))) return null
        return url
    }

    private fun key(url: String, headers: Map<String, String>) = url + "|" + headers.entries.sortedBy { it.key }.joinToString()

    private fun keyOf(stream: StreamItem): String? = urlOf(stream)?.let { key(it, sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)) }

    fun probe(stream: StreamItem): VodProbe? = keyOf(stream)?.let { results[it]?.first }

    fun isWorking(stream: StreamItem) = probe(stream)?.state == LiveProbeState.Verified

    /** A torrent your debrid service already has (looked up, nothing downloaded). */
    fun isCached(stream: StreamItem) = stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED ||
        // …or one the add-on itself marks as cached ("[RD+]", "⚡", "cached", "instant").
        (urlOf(stream) == null && cachedMark.containsMatchIn(label(stream)))

    /** Sharpest first, then the fastest download. */
    fun rank(stream: StreamItem): Double {
        val p = probe(stream)
        val height = advertisedHeight(label(stream))
        // Cached torrents rank with working links by quality; a measured speed breaks ties.
        return height * 1_000.0 + (p?.mbps ?: if (isCached(stream)) 50.0 else 0.0).coerceAtMost(999.0)
    }

    fun top(streams: List<StreamItem>, count: Int = 6): List<StreamItem> =
        streams.filter { isWorking(it) || isCached(it) }
            .distinctBy { keyOf(it) ?: ("hash:" + (it.infoHash ?: it.streamLabel)) }
            .sortedByDescending { rank(it) }
            .take(count)

    fun check(streams: List<StreamItem>) {
        val time = now()
        val queue = streams
            .mapNotNull { s -> urlOf(s)?.let { url -> Triple(key(url, sanitizePlaybackHeaders(s.behaviorHints.proxyHeaders?.request)), url, s) } }
            .distinctBy { it.first }
            .filter { (k, _, _) -> results[k]?.let { time - it.second > TTL_MILLIS } ?: true }
            .sortedByDescending { advertisedHeight(label(it.third)) }
            .take(MAX_TESTS)
        if (queue.isEmpty()) return
        job?.cancel()
        job = scope.launch {
            for (batch in queue.chunked(BATCH)) {
                val probes = batch.map { (k, url, s) ->
                    async {
                        val headers = sanitizePlaybackHeaders(s.behaviorHints.proxyHeaders?.request)
                        k to (withTimeoutOrNull(9_000) { runCatching { probeVodLink(url, headers) }.getOrNull() }
                            ?: VodProbe(LiveProbeState.Unclear))
                    }
                }.awaitAll()
                withContext(Dispatchers.Main) { probes.forEach { (k, p) -> results[k] = p to now() } }
            }
        }
    }
}
