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
import kotlinx.coroutines.coroutineScope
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
    private const val PER_LIST = 18
    private const val QUEUE_CAP = 36
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val results = mutableStateMapOf<String, Pair<VodProbe, Long>>()
    private val queue = ArrayDeque<Triple<String, String, Map<String, String>>>()
    private val queued = mutableSetOf<String>()
    private var worker: Job? = null
    private val speeds = ArrayDeque<Double>()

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

    /**
     * The connection estimate: the fastest of the last 20 working downloads, once there are 3.
     * (The 1 MB test reads low, so the fastest one is the closest to the real speed.)
     */
    fun connectionMbps(): Double? = synchronized(speeds) { if (speeds.size >= 3) speeds.max() else null }

    /** Speed each picture size needs (generous, since the short test reads low). */
    private fun neededMbps(height: Int): Double = when {
        height >= 2160 -> 15.0
        height >= 1440 -> 10.0
        height >= 1080 -> 5.0
        height >= 720 -> 2.5
        else -> 0.0
    }

    private val heights = listOf(2160, 1440, 1080, 720, 480)

    /**
     * The quality a link can really deliver here: its advertised size only if both its own speed
     * and the connection keep up; otherwise the best lower size they can keep up with.
     */
    fun effectiveHeight(stream: StreamItem, advertised: Int = advertisedHeight(label(stream))): Int {
        if (advertised == 0) return 0
        val own = probe(stream)?.takeIf { it.state == LiveProbeState.Verified }?.mbps
        val connection = connectionMbps()
        if (own == null && connection == null) return advertised
        val limit = minOf(own ?: Double.MAX_VALUE, connection ?: Double.MAX_VALUE)
        return heights.firstOrNull { it <= advertised && neededMbps(it) <= limit } ?: 480
    }

    /** Real quality first, then speed. */
    fun rank(stream: StreamItem): Double {
        val p = probe(stream)
        // Cached torrents rank with working links by quality; a measured speed breaks ties.
        return effectiveHeight(stream) * 1_000.0 + (p?.mbps ?: if (isCached(stream)) 50.0 else 0.0).coerceAtMost(999.0)
    }

    /** Measured speed (Mbps); cached torrents without a test count as fast (50). */
    internal fun speedOf(stream: StreamItem): Double =
        probe(stream)?.mbps?.takeIf { it > 0 } ?: if (isCached(stream)) 50.0 else 0.0

    /** ⚡ Top working: fastest first; same speed, the sharper picture first. */
    fun top(streams: List<StreamItem>, count: Int = 6): List<StreamItem> =
        streams.filter { isWorking(it) || isCached(it) }
            .distinctBy { keyOf(it) ?: ("hash:" + (it.infoHash ?: it.streamLabel)) }
            .sortedWith(compareByDescending<StreamItem> { speedOf(it) }.thenByDescending { effectiveHeight(it) })
            .take(count)

    /**
     * Adds a list's untested links to the queue (up to 18 per list, sharpest first, queue capped
     * at 36). Lists grow as add-ons answer: calling this again never stops tests in progress.
     */
    fun check(streams: List<StreamItem>) {
        val time = now()
        val fresh = streams
            .mapNotNull { s -> urlOf(s)?.let { url -> Triple(key(url, sanitizePlaybackHeaders(s.behaviorHints.proxyHeaders?.request)), url, s) } }
            .distinctBy { it.first }
            .filter { (k, _, _) -> results[k]?.let { time - it.second > TTL_MILLIS } ?: true }
            .sortedWith(
                // "Best tested link" auto-play wants 1080p: test those first, then 4K, then the rest.
                if (preferFullHd()) compareByDescending { fullHdFirst(it.third) }
                else compareByDescending { advertisedHeight(label(it.third)) },
            )
            .take(PER_LIST)
        if (fresh.isEmpty()) return
        synchronized(queue) {
            fresh.forEach { (k, url, s) ->
                if (k !in queued && queue.size < QUEUE_CAP) {
                    queue.addLast(Triple(k, url, sanitizePlaybackHeaders(s.behaviorHints.proxyHeaders?.request)))
                    queued += k
                }
            }
            if (worker?.isActive != true) worker = scope.launch { drain() }
        }
    }

    private fun preferFullHd() = runCatching {
        com.nuvio.app.features.player.PlayerSettingsRepository.uiState.value.streamAutoPlayMode == StreamAutoPlayMode.BEST_TESTED
    }.getOrDefault(false)

    private fun fullHdFirst(stream: StreamItem): Int = when (StreamSourceMerger.resolutionTier(stream)) {
        3 -> 5 // 1080p
        5, 4 -> 4 // 4K, 1440p
        2 -> 3 // 720p
        0 -> 2
        else -> 1
    }

    /** Tests still queued or running. */
    fun isBusy(): Boolean = synchronized(queue) { queue.isNotEmpty() || worker?.isActive == true }

    /** One worker: six tests at a time until the queue is empty. */
    private suspend fun drain() {
        while (true) {
            val batch = synchronized(queue) {
                val b = mutableListOf<Triple<String, String, Map<String, String>>>()
                while (b.size < BATCH && queue.isNotEmpty()) b += queue.removeFirst()
                b
            }
            if (batch.isEmpty()) return
            val probes = coroutineScope {
                batch.map { (k, url, headers) ->
                    async {
                        k to (withTimeoutOrNull(9_000) { runCatching { probeVodLink(url, headers) }.getOrNull() }
                            ?: VodProbe(LiveProbeState.Unclear))
                    }
                }.awaitAll()
            }
            probes.forEach { (_, p) ->
                if (p.state == LiveProbeState.Verified && p.mbps > 0) synchronized(speeds) {
                    speeds.addLast(p.mbps)
                    while (speeds.size > 20) speeds.removeFirst()
                }
            }
            withContext(Dispatchers.Main) { probes.forEach { (k, p) -> results[k] = p to now() } }
            synchronized(queue) { batch.forEach { queued -= it.first } }
        }
    }
}
