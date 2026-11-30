package com.nuvio.app.features.cast

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What's playing in the player, ready to send to a TV. */
data class CastMedia(
    val url: String,
    val title: String,
    val subtitle: String? = null,
    val poster: String? = null,
    val positionMs: Long = 0L,
    val isLive: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Casting from the phone player to a Chromecast / Google TV. The player keeps [current] up to
 * date; when a cast session starts the media is sent to the TV and the phone player pauses.
 */
object CastBridge {
    /** The media to send (null when nothing castable is playing). */
    @kotlin.concurrent.Volatile
    var current: CastMedia? = null

    /** Latest phone playback position, read when casting starts. */
    var currentPosition: (() -> Long)? = null

    /** Pause the phone player (casting started). */
    var onCastStarted: (() -> Unit)? = null

    internal val casting = MutableStateFlow(false)
    val isCasting: StateFlow<Boolean> = casting

    /** Links only this phone can open (on-device proxies) can't be played by a TV. */
    fun isCastable(url: String): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("http")) return false
        return listOf("://127.0.0.1", "://localhost", "://0.0.0.0", "://[::1]").none { it in lower }
    }
}

/** The cast button for the player toolbar (shows only when a cast device is on the network). */
@Composable
expect fun PlayerCastButton()
