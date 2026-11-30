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
    }
    DisposableEffect(Unit) {
        onDispose {
            CastBridge.current = null
            CastBridge.currentPosition = null
            CastBridge.onCastStarted = null
        }
    }
}
