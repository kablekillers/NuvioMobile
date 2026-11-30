package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import com.nuvio.app.features.cast.CastBridge
import com.nuvio.app.features.cast.CastMedia

/** Keeps the cast button pointed at whatever this player is playing. */
@Composable
internal fun PlayerScreenRuntime.ShareWithCast() {
    val type = (contentType ?: parentMetaType).lowercase()
    val url = activeSourceUrl
    SideEffect {
        CastBridge.current = url.takeIf { it.isNotBlank() }?.let {
            CastMedia(
                url = it,
                title = title,
                subtitle = activeStreamTitle,
                poster = poster,
                positionMs = playbackSnapshot.positionMs,
                isLive = type.startsWith("livetv") || type == "tv" || type == "channel" || type == "events",
                headers = activeSourceHeaders,
            )
        }
        CastBridge.currentPosition = { playbackSnapshot.positionMs }
        CastBridge.onCastStarted = { playerController?.pause() }
        // What a "Report a problem" from this player says.
        com.nuvio.app.features.reports.ProblemReports.playerDetails = {
            val seconds = playbackSnapshot.positionMs / 1000
            buildString {
                append("Title: ").append(title).append('\n')
                append("Type: ").append(contentType ?: parentMetaType).append('\n')
                parentMetaId.takeIf { it.isNotBlank() }?.let { append("Item id: ").append(it).append('\n') }
                activeProviderName?.takeIf { it.isNotBlank() }?.let { append("Add-on: ").append(it).append('\n') }
                activeStreamTitle?.takeIf { it.isNotBlank() }?.let { append("Link name: ").append(it).append('\n') }
                com.nuvio.app.features.reports.ProblemReports.safeLink(activeSourceUrl)?.let { append("Link: ").append(it).append('\n') }
                errorMessage?.takeIf { it.isNotBlank() }?.let { append("Error shown: ").append(it).append('\n') }
                append("Position: ").append(seconds / 60).append(':').append((seconds % 60).toString().padStart(2, '0'))
                append(if (playbackSnapshot.isPlaying) " (playing)" else if (playbackSnapshot.isLoading) " (loading)" else " (paused)")
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            CastBridge.current = null
            CastBridge.currentPosition = null
            CastBridge.onCastStarted = null
            com.nuvio.app.features.reports.ProblemReports.playerDetails = null
        }
    }
}
