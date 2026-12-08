package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamSourceMergerTest {
    private fun s(
        name: String,
        addon: String,
        hash: String? = null,
        url: String? = null,
        file: String? = null,
        size: Long? = null,
        cached: Boolean = false,
        source: String? = null,
    ) = StreamItem(
        name = name,
        url = url,
        infoHash = hash,
        addonName = addon,
        addonId = "addon:$addon",
        sourceName = source,
        behaviorHints = StreamBehaviorHints(filename = file, videoSize = size),
        debridCacheStatus = if (cached) StreamDebridCacheStatus("rd", "RD", StreamDebridCacheState.CACHED) else null,
    )

    private val gb = 1024L * 1024 * 1024

    @Test
    fun removesDuplicatesKeepingTheCachedCopy() {
        val torrentio = s("Torrentio 1080p", "Torrentio", hash = "ABC123")
        val aioCached = s("AIOStreams 1080p", "AIOStreams", hash = "abc123", cached = true)
        val sameFileA = s("Movie 720p", "PluginA", url = "https://a/x.mkv", file = "Movie.2024.720p.mkv", size = 2 * gb)
        val sameFileB = s("Movie 720p", "PluginB", url = "https://b/x.mkv", file = "movie.2024.720p.mkv", size = 2 * gb)
        val merged = StreamSourceMerger.merge(listOf(torrentio, sameFileA, aioCached, sameFileB))
        assertEquals(2, merged.size)
        assertTrue(aioCached in merged && torrentio !in merged)
        assertTrue(sameFileA in merged && sameFileB !in merged)
    }

    @Test
    fun sortsCachedThenResolutionThenSize() {
        val sd = s("Movie 480p", "A", url = "https://x/1")
        val hd720 = s("Movie 720p", "B", url = "https://x/2")
        val fhdSmall = s("Movie 1080p", "C", url = "https://x/3", size = 3 * gb)
        val fhdBig = s("Movie 1080p", "D", url = "https://x/4", size = 9 * gb)
        val uhd = s("Movie 2160p", "E", url = "https://x/5")
        val unknown = s("Movie", "F", url = "https://x/6")
        val cached720 = s("[RD+] Movie 720p", "G", hash = "f00d")
        val merged = StreamSourceMerger.merge(listOf(unknown, sd, hd720, fhdSmall, cached720, uhd, fhdBig))
        assertEquals(listOf(cached720, uhd, fhdBig, fhdSmall, hd720, sd, unknown), merged)
    }

    @Test
    fun mergedGroupKeepsLoadingAndIgnoresFailedSources() {
        val ok = s("Movie 1080p", "Good", url = "https://x/1")
        val group = StreamSourceMerger.mergeGroups(
            listOf(
                AddonStreamGroup("Good", "addon:Good", listOf(ok)),
                AddonStreamGroup("Broken", "addon:Broken", emptyList(), error = "timeout"),
                AddonStreamGroup("Slow", "addon:Slow", emptyList(), isLoading = true),
            ),
        )
        assertEquals(listOf(ok), group.streams)
        assertTrue(group.isLoading)
    }

    @Test
    fun labelsShowWhereTheLinkCameFrom() {
        assertEquals("AIOStreams · Torrentio", StreamSourceMerger.sourceLabel(s("x", "AIOStreams", source = "Torrentio")))
        assertEquals("MyPlugin", StreamSourceMerger.sourceLabel(s("x", "MyPlugin")))
    }
}
