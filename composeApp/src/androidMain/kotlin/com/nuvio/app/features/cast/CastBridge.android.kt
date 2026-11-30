package com.nuvio.app.features.cast

import android.content.Context
import android.net.Uri
import android.view.ContextThemeWrapper
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.mediarouter.app.MediaRouteChooserDialog
import androidx.mediarouter.app.MediaRouteControllerDialog
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.common.images.WebImage
import com.nuvio.app.core.ui.NuvioToastController

/** Google Cast on Android. Phones without Google Play services simply show no cast button. */
internal object AndroidCast {
    private var listening = false

    var lastError: String? = null

    fun context(context: Context): CastContext? =
        runCatching { CastContext.getSharedInstance(context.applicationContext) }
            .onFailure { lastError = it.message ?: it.javaClass.simpleName }
            .getOrNull()

    private val listener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = started(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = started(session)
        override fun onSessionEnded(session: CastSession, error: Int) { CastBridge.casting.value = false }
        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            CastBridge.casting.value = false
            NuvioToastController.show("Couldn't connect to the TV")
        }
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) = Unit
    }

    fun listen(cast: CastContext) {
        if (listening) return
        listening = true
        cast.sessionManager.addSessionManagerListener(listener, CastSession::class.java)
        CastBridge.casting.value = cast.sessionManager.currentCastSession?.isConnected == true
    }

    private fun started(session: CastSession) {
        CastBridge.casting.value = true
        send(session)
    }

    /** Sends what's playing to the TV and pauses the phone. */
    fun send(session: CastSession) {
        val media = CastBridge.current ?: return
        if (!CastBridge.isCastable(media.url)) {
            NuvioToastController.show("This link only plays on this phone, so it can't be cast")
            return
        }
        val client = session.remoteMediaClient ?: return
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, media.title)
            media.subtitle?.takeIf { it.isNotBlank() }?.let { putString(MediaMetadata.KEY_SUBTITLE, it) }
            media.poster?.takeIf { it.startsWith("http") }?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val path = media.url.substringBefore('?').lowercase()
        val type = when {
            ".m3u8" in path || "m3u8" in media.url.lowercase() -> "application/x-mpegURL"
            path.endsWith(".mpd") -> "application/dash+xml"
            path.endsWith(".mkv") -> "video/x-matroska"
            path.endsWith(".webm") -> "video/webm"
            else -> "video/mp4"
        }
        val info = MediaInfo.Builder(media.url)
            .setStreamType(if (media.isLive) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(type)
            .setMetadata(metadata)
            .build()
        val position = if (media.isLive) 0L else (CastBridge.currentPosition?.invoke() ?: media.positionMs).coerceAtLeast(0L)
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .setCurrentTime(position)
            .build()
        runCatching { client.load(request) }
        CastBridge.onCastStarted?.invoke()
        NuvioToastController.show("Casting ${media.title} to ${session.castDevice?.friendlyName ?: "your TV"}")
    }
}

@Composable
actual fun PlayerCastButton() {
    val context = LocalContext.current
    val cast = remember { AndroidCast.context(context) }
    if (cast == null) {
        // No Google Cast on this phone (no Google Play services): say so instead of hiding.
        IconButton(
            onClick = { NuvioToastController.show("Casting needs Google Play services, which this phone doesn't have") },
            modifier = Modifier.size(48.dp),
        ) { Icon(Icons.Rounded.Cast, contentDescription = "Cast to TV", tint = Color.White.copy(alpha = 0.5f), modifier = Modifier.size(24.dp)) }
        return
    }
    AndroidCast.listen(cast)
    val casting by CastBridge.isCasting.collectAsState()
    val router = remember { MediaRouter.getInstance(context.applicationContext) }
    val selector = remember { cast.mergedSelector ?: MediaRouteSelector.EMPTY }
    var available by remember { mutableStateOf(router.isRouteAvailable(selector, MediaRouter.AVAILABILITY_FLAG_IGNORE_DEFAULT_ROUTE)) }
    DisposableEffect(router, selector) {
        val callback = object : MediaRouter.Callback() {
            private fun update(r: MediaRouter) {
                available = r.isRouteAvailable(selector, MediaRouter.AVAILABILITY_FLAG_IGNORE_DEFAULT_ROUTE)
            }
            override fun onRouteAdded(r: MediaRouter, route: MediaRouter.RouteInfo) = update(r)
            override fun onRouteRemoved(r: MediaRouter, route: MediaRouter.RouteInfo) = update(r)
            override fun onRouteChanged(r: MediaRouter, route: MediaRouter.RouteInfo) = update(r)
        }
        // Look for TVs while the player is open.
        router.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        onDispose { router.removeCallback(callback) }
    }
    // Always shown; with no TV found yet, the picker keeps searching and explains what to check.
    val themed = remember { ContextThemeWrapper(context, androidx.appcompat.R.style.Theme_AppCompat_NoActionBar) }
    IconButton(
        onClick = {
            val session = cast.sessionManager.currentCastSession
            if (session?.isConnected == true) {
                // Already casting: send this video to the TV, or open the TV's controls.
                if (CastBridge.current?.url != null && session.remoteMediaClient?.mediaInfo?.contentId != CastBridge.current?.url) {
                    AndroidCast.send(session)
                } else {
                    runCatching { MediaRouteControllerDialog(themed).show() }
                }
            } else {
                if (!available) NuvioToastController.show("Looking for TVs on your Wi-Fi…")
                runCatching { MediaRouteChooserDialog(themed).apply { routeSelector = selector }.show() }
                    .onFailure { NuvioToastController.show("Couldn't open the cast picker") }
            }
        },
        modifier = Modifier.size(48.dp),
    ) {
        Icon(
            if (casting) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
            contentDescription = "Cast to TV",
            tint = if (casting) Color(0xFF19A8FF) else if (available) Color.White else Color.White.copy(alpha = 0.7f),
            modifier = Modifier.size(24.dp),
        )
    }
}
