package com.nuvio.app.livetv

import android.content.Context
import com.nuvio.app.features.livetv.KkLiveChannels
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Serves Kable Killers' add-on channels to the Live TV page, on this phone only:
 *  - /kk/playlist.m3u : every US channel the add-ons carry, as a playlist.
 *  - /kk/ch/<channel> : sends the player on to a working link for that channel.
 * The app shell resolves channels itself before playing (so add-on headers are kept); the
 * redirect is for anything that opens the link directly.
 */
object KkLiveServer {
    private var server: Server? = null

    fun start(context: Context) {
        if (server != null) return
        val app = context.applicationContext
        val file = File(app.filesDir, "livetv/kk_channels.json")
        KkLiveChannels.save = { text -> file.parentFile?.mkdirs(); file.writeText(text) }
        KkLiveChannels.load = { file.takeIf { it.exists() }?.readText() }
        server = runCatching {
            Server().also { it.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true) }
        }.getOrNull()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            setUpPlaylists(app)
            // Have the add-ons' channel list ready, so a failed Live TV channel finds a back-up fast.
            kotlinx.coroutines.delay(30_000)
            KkLiveChannels.warmUp()
        }
    }

    /** Live TV's channels: the free USA list from iptv-org (https://iptv-org.github.io). */
    const val IPTV_ORG_US_URL = "https://iptv-org.github.io/iptv/countries/us.m3u"
    const val IPTV_ORG_US_NAME = "USA Channels"

    /**
     * Once per phone: put the iptv-org USA list in Live TV and take out the old add-on channel
     * list it replaces. After that the playlists are the user's to keep or remove.
     */
    private suspend fun setUpPlaylists(app: Context) {
        val flags = app.getSharedPreferences("kk_livetv", Context.MODE_PRIVATE)
        if (flags.getBoolean("iptv_org_us_v1", false)) return
        kotlinx.coroutines.delay(3_000)
        runCatching {
            val live = LiveTv.get(app)
            val playlists = live.prefs.currentPlaylists()
            playlists.filter { it.url == KkLiveChannels.PLAYLIST_URL }.forEach { live.repository.removePlaylist(it.id) }
            if (playlists.none { it.url == IPTV_ORG_US_URL }) {
                live.repository.addPlaylist(IPTV_ORG_US_NAME, IPTV_ORG_US_URL)
            }
            flags.edit().putBoolean("iptv_org_us_v1", true).putBoolean("playlist_added", true).apply()
        }
    }

    private class Server : NanoHTTPD("127.0.0.1", KkLiveChannels.PORT) {
        override fun serve(session: IHTTPSession): Response {
            val path = session.uri.orEmpty()
            return when {
                path == "/kk/playlist.m3u" -> {
                    val body = runBlocking {
                        withTimeoutOrNull(85_000) { runCatching { KkLiveChannels.playlist() }.getOrNull() }
                    }
                    if (body == null) {
                        // Live TV keeps the channels it had and tries again later.
                        newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE, MIME_PLAINTEXT, "Your add-ons' channels aren't ready yet")
                    } else {
                        newFixedLengthResponse(Response.Status.OK, "audio/x-mpegurl", body)
                    }
                }
                path.startsWith("/kk/ch/") -> {
                    val slug = path.removePrefix("/kk/ch/").trim('/')
                    val stream = runBlocking { withTimeoutOrNull(30_000) { KkLiveChannels.resolve(slug) } }
                    if (stream == null) {
                        newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No working link for this channel right now")
                    } else {
                        newFixedLengthResponse(Response.Status.TEMPORARY_REDIRECT, MIME_PLAINTEXT, "").apply {
                            addHeader("Location", stream.url)
                        }
                    }
                }
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")
            }
        }
    }
}
