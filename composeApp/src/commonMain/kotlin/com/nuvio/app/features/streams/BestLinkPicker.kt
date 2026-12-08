package com.nuvio.app.features.streams

/**
 * "Best tested link" auto-play: pick the link to start like a streaming app would, but only a
 * link that has proven it works.
 *
 * A link can only be auto-played if it passed the background test (sent video, with its speed
 * measured) or it's a torrent your debrid service already has cached. Untested, failed and
 * recently-failed links are never auto-played. Among the good ones:
 *  1. tested 1080p links fast enough for 1080p
 *  2. cached 1080p torrents
 *  3. tested 4K / 1440p links fast enough to play at least 1080p here
 *  4. tested or cached 720p links
 *  5. tested links that don't say their quality
 * Within each, links that played before come first, then the fastest, then the quickest to start.
 */
internal object BestLinkPicker {
    /** Speed a tested 1080p link needs before we start it without waiting for the other tests. */
    const val STRONG_MBPS = 8.0
    const val STRONG_FIRST_BYTE_MS = 2_500L

    data class Facts(
        val probe: VodProbe?,
        val cached: Boolean,
        val advertisedHeight: Int,
        /** What the link can really play here (its speed and the connection), see VodLinkChecker. */
        val effectiveHeight: Int,
        /** LinkMemory: >0 played before, <0 failed recently. */
        val memory: Int,
    ) {
        val verified get() = probe?.state == LiveProbeState.Verified
    }

    fun tier(f: Facts): Int {
        if (f.memory < 0) return 0
        val fullHd = f.advertisedHeight in 1080 until 1440
        return when {
            f.verified && fullHd && f.effectiveHeight >= 1080 -> 5
            f.cached && fullHd && !f.verified -> 4
            f.verified && f.advertisedHeight >= 1440 && f.effectiveHeight >= 1080 -> 3
            (f.verified || f.cached) && f.advertisedHeight >= 720 && f.effectiveHeight >= 720 -> 2
            f.verified && f.advertisedHeight == 0 -> 1
            else -> 0
        }
    }

    /** A link so clearly right that there's no need to wait for the rest of the tests. */
    fun isStrong(f: Facts): Boolean =
        tier(f) == 5 && (f.probe?.mbps ?: 0.0) >= STRONG_MBPS && (f.probe?.firstByteMs ?: Long.MAX_VALUE) <= STRONG_FIRST_BYTE_MS

    /** The links that may be auto-played, best first. Empty: show the list instead. */
    fun order(streams: List<StreamItem>, facts: (StreamItem) -> Facts): List<StreamItem> =
        streams.map { it to facts(it) }
            .filter { tier(it.second) > 0 }
            .sortedWith(
                compareByDescending<Pair<StreamItem, Facts>> { tier(it.second) }
                    .thenByDescending { it.second.memory }
                    .thenByDescending { it.second.probe?.mbps ?: if (it.second.cached) 50.0 else 0.0 }
                    .thenBy { it.second.probe?.firstByteMs ?: Long.MAX_VALUE },
            )
            .map { it.first }

    /** Facts from the live link tests and link memory. */
    fun liveFacts(stream: StreamItem): Facts {
        val memory = LinkMemory.viewing?.let { (id, title) ->
            LinkMemory.score(id, title, stream.addonName, stream.streamLabel)
        } ?: 0
        val probe = VodLinkChecker.probe(stream)
        val advertised = tierToHeight(StreamSourceMerger.resolutionTier(stream))
        return Facts(
            probe = probe,
            cached = VodLinkChecker.isCached(stream) || stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED,
            advertisedHeight = advertised,
            effectiveHeight = if (probe?.state == LiveProbeState.Verified && advertised > 0) {
                VodLinkChecker.effectiveHeight(stream, advertised)
            } else advertised,
            memory = memory,
        )
    }

    fun order(streams: List<StreamItem>): List<StreamItem> = order(streams, ::liveFacts)

    fun hasStrongPick(streams: List<StreamItem>): Boolean =
        order(streams).firstOrNull()?.let { isStrong(liveFacts(it)) } == true

    private fun tierToHeight(tier: Int) = when (tier) {
        5 -> 2160
        4 -> 1440
        3 -> 1080
        2 -> 720
        1 -> 480
        else -> 0
    }
}
