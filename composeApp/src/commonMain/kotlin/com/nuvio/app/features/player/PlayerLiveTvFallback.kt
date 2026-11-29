package com.nuvio.app.features.player

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.livetv.KkLiveChannels
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Back-up links for the Live TV channel that's playing (reset when the channel changes). */
private object LiveTvAddonFallback {
    var channel: String? = null
    var job: Job? = null
    var links: List<Pair<StreamItem, String>>? = null
    var next = 0
    const val MAX_TRIES = 4
}

/**
 * Live TV plays the channel's own (iptv-org) link first. When that fails, this looks for the same
 * channel in the Kable Killers add-ons and plays their links, best first, up to four of them.
 * Returns true while a back-up link is being found or tried (so no error shows yet).
 */
internal fun PlayerScreenRuntime.tryLiveTvAddonFallback(): Boolean {
    val type = contentType ?: parentMetaType
    if (!type.equals("livetv", ignoreCase = true)) return false
    val state = LiveTvAddonFallback
    val channelId = parentMetaId
    if (state.channel != channelId) {
        state.job?.cancel()
        state.channel = channelId
        state.links = null
        state.next = 0
    }
    if (state.job?.isActive == true) return true
    if (state.next >= LiveTvAddonFallback.MAX_TRIES) return false
    val playingId = activeVideoId ?: videoId ?: channelId
    val failedUrl = activeSourceUrl
    errorMessage = null
    if (state.links == null) NuvioToastController.show("$title didn't play. Checking your add-ons for a working link…")
    state.job = scope.launch {
        val links = state.links
            ?: (withTimeoutOrNull(60_000) { KkLiveChannels.addonLinksFor(title) }.orEmpty()).also { state.links = it }
        val index = (state.next until links.size).firstOrNull { links[it].second != failedUrl }
        if (index == null || index >= LiveTvAddonFallback.MAX_TRIES) {
            state.next = LiveTvAddonFallback.MAX_TRIES
            errorMessage = if (links.isEmpty()) {
                "$title isn't working right now, and none of your add-ons carry it."
            } else {
                "$title isn't working right now. Your add-ons' links didn't play either."
            }
            controlsVisible = !playerControlsLocked
            return@launch
        }
        state.next = index + 1
        val (stream, url) = links[index]
        NuvioToastController.show("Playing $title from ${stream.addonName}")
        playReplacementSource(stream, url, playingId)
    }
    return true
}
