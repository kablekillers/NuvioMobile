package com.nuvio.app.features.streams

/**
 * "Merge all sources": every add-on's and plugin's links for a movie / episode in one list.
 *
 * Duplicates (same torrent hash, or same file name + size) are dropped, keeping the better copy
 * (cached / debrid first). Order: cached / debrid / instant first, then picture size
 * (4K, 1440p, 1080p, 720p, SD, then links that don't say), then file size (largest first).
 * Links that tie keep the order the add-ons gave them.
 */
internal object StreamSourceMerger {
    const val MERGED_GROUP_ID = "kk:merged"
    const val MERGED_GROUP_NAME = "All sources"

    /** Every group's links merged into one group; loading while any source is still loading. */
    fun mergeGroups(groups: List<AddonStreamGroup>): AddonStreamGroup = AddonStreamGroup(
        addonName = MERGED_GROUP_NAME,
        addonId = MERGED_GROUP_ID,
        streams = merge(groups.flatMap { it.streams }),
        isLoading = groups.any { it.isLoading },
        error = null,
    )

    fun merge(streams: List<StreamItem>): List<StreamItem> {
        val kept = ArrayList<StreamItem>(streams.size)
        val byKey = HashMap<String, Int>()
        streams.forEach { stream ->
            val keys = dedupKeys(stream)
            val existing = keys.firstNotNullOfOrNull { byKey[it] }
            if (existing == null) {
                kept += stream
                keys.forEach { byKey[it] = kept.lastIndex }
            } else {
                if (betterCopy(stream, kept[existing])) kept[existing] = stream
                keys.forEach { byKey.putIfAbsent(it, existing) }
            }
        }
        return kept.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<StreamItem>> { if (isInstant(it.value)) 1 else 0 }
                    .thenByDescending { resolutionTier(it.value) }
                    .thenByDescending { sizeBytes(it.value) ?: -1L }
                    .thenBy { it.index },
            )
            .map { it.value }
    }

    /** The small "where it came from" label: "AIOStreams · Torrentio", or just the add-on / plugin. */
    fun sourceLabel(stream: StreamItem): String {
        val addon = stream.addonName.trim()
        val inner = stream.sourceName?.trim()?.takeIf { it.isNotEmpty() && !it.equals(addon, ignoreCase = true) }
        return if (inner != null) "$addon · $inner" else addon
    }

    internal fun dedupKeys(stream: StreamItem): List<String> = buildList {
        stream.p2pInfoHash?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { add("hash:$it") }
        val name = fileName(stream)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val size = sizeBytes(stream)
        if (name != null && size != null && size > 0) add("file:$name|$size")
    }

    private fun betterCopy(candidate: StreamItem, current: StreamItem): Boolean {
        val c = isInstant(candidate)
        val k = isInstant(current)
        if (c != k) return c
        // Same tier: a link that plays straight away beats one that still has to be resolved.
        val cDirect = candidate.playableDirectUrl != null
        val kDirect = current.playableDirectUrl != null
        return cDirect && !kDirect
    }

    private val instantMark = Regex("""\+\]|\[\w+\+|⚡|\bcached\b|\binstant\b""", RegexOption.IGNORE_CASE)

    internal fun isInstant(stream: StreamItem): Boolean =
        stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED ||
            stream.clientResolve?.isCached == true ||
            stream.isDirectDebridStream ||
            stream.debridResolved ||
            instantMark.containsMatchIn(label(stream))

    /** 5 = 4K, 4 = 1440p, 3 = 1080p, 2 = 720p, 1 = SD, 0 = doesn't say. */
    internal fun resolutionTier(stream: StreamItem): Int {
        val parsed = stream.clientResolve?.stream?.raw?.parsed?.resolution
        val height = listOfNotNull(parsed, label(stream), fileName(stream))
            .firstNotNullOfOrNull { text -> advertisedHeight(text).takeIf { it > 0 } } ?: 0
        return when {
            height >= 2160 -> 5
            height >= 1440 -> 4
            height >= 1080 -> 3
            height >= 720 -> 2
            height > 0 -> 1
            else -> 0
        }
    }

    internal fun sizeBytes(stream: StreamItem): Long? =
        stream.behaviorHints.videoSize?.takeIf { it > 0 }
            ?: stream.clientResolve?.stream?.raw?.size?.takeIf { it > 0 }
            ?: stream.debridCacheStatus?.cachedSize?.takeIf { it > 0 }
            ?: sizeInText(label(stream))

    private val sizeText = Regex("""(\d+(?:[.,]\d+)?)\s*(TB|TiB|GB|GiB|MB|MiB)\b""", RegexOption.IGNORE_CASE)

    private fun sizeInText(text: String): Long? {
        val m = sizeText.find(text) ?: return null
        val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val unit = when (m.groupValues[2].lowercase()) {
            "tb", "tib" -> 1024.0 * 1024 * 1024 * 1024
            "gb", "gib" -> 1024.0 * 1024 * 1024
            else -> 1024.0 * 1024
        }
        return (n * unit).toLong().takeIf { it > 0 }
    }

    private fun fileName(stream: StreamItem): String? =
        stream.behaviorHints.filename?.takeIf { it.isNotBlank() }
            ?: stream.clientResolve?.filename?.takeIf { it.isNotBlank() }
            ?: stream.clientResolve?.stream?.raw?.filename?.takeIf { it.isNotBlank() }
            ?: stream.debridCacheStatus?.cachedName?.takeIf { it.isNotBlank() }

    private fun label(stream: StreamItem) = listOfNotNull(stream.name, stream.title, stream.description).joinToString(" ")
}
