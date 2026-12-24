package com.nuvio.app.livetv

import android.content.Context
import com.nuvio.app.features.livetv.KkLiveChannels
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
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
    private var playlistDir: File? = null
    private var appContext: Context? = null
    const val FREE_SPORTS_PATH = "/kk/free_sports.m3u"
    val FREE_SPORTS_URL = "${KkLiveChannels.BASE}/free_sports.m3u"
    const val FREE_SPORTS_NAME = "Kable Killers Free Sports"
    private val buildScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val building = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<String?>>()
    private val builtAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Playlists answer at once from the last copy kept on the phone, and are rebuilt in the
     * background (every 10 minutes at most). The first time, it waits up to [firstWaitMs] — a
     * slow download can no longer leave Live TV hanging with "took too long".
     */
    internal fun cachedPlaylist(key: String, firstWaitMs: Long, build: suspend () -> String?): String? {
        val file = playlistDir?.let { File(it, key.hashCode().toUInt().toString(16) + ".m3u") }
        val saved = runCatching { file?.takeIf { it.exists() }?.readText() }.getOrNull()?.takeIf { "#EXTM3U" in it }
        val stale = System.currentTimeMillis() - (builtAt[key] ?: 0L) > 10 * 60_000L
        val job = if (saved == null || stale) synchronized(building) {
            building[key]?.takeIf { it.isActive } ?: buildScope.async {
                build()?.takeIf { "#EXTM3U" in it && "#EXTINF" in it }?.also { text ->
                    runCatching { file?.parentFile?.mkdirs(); file?.writeText(text) }
                    builtAt[key] = System.currentTimeMillis()
                }
            }.also { building[key] = it }
        } else null
        if (saved != null) return saved
        return runBlocking { withTimeoutOrNull(firstWaitMs) { job?.await() } }
    }

    fun start(context: Context) {
        com.nuvio.app.livetv.player.LiveTvReconnect.onDrop = ::linkDropped
        // Sources picked per channel in the Live TV source list, kept on this device.
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences("kk_live_source_pins", Context.MODE_PRIVATE)
            com.nuvio.app.features.livetv.KkSourcePins.load(prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap())
            com.nuvio.app.features.livetv.KkSourcePins.save = { map ->
                prefs.edit().clear().apply { map.forEach { (k, v) -> putString(k, v) } }.apply()
            }
        }
        if (server != null) return
        val app = context.applicationContext
        appContext = app
        playlistDir = File(app.filesDir, "livetv/kk_playlists")
        val file = File(app.filesDir, "livetv/kk_channels.json")
        KkLiveChannels.save = { text -> file.parentFile?.mkdirs(); file.writeText(text) }
        KkLiveChannels.load = { file.takeIf { it.exists() }?.readText() }
        val iptvFile = File(app.filesDir, "livetv/iptv_org_us.m3u")
        com.nuvio.app.features.livetv.KkCableLineup.saveIptv = { text -> iptvFile.parentFile?.mkdirs(); iptvFile.writeText(text) }
        com.nuvio.app.features.livetv.KkCableLineup.loadIptv = { iptvFile.takeIf { it.exists() }?.readText() }
        val idsFile = File(app.filesDir, "livetv/guide_us2_ids.txt")
        com.nuvio.app.features.livetv.KkCableLineup.saveGuideIds = { text -> idsFile.parentFile?.mkdirs(); idsFile.writeText(text) }
        com.nuvio.app.features.livetv.KkCableLineup.loadGuideIds = { idsFile.takeIf { it.exists() }?.readText() }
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

    /** The full iptv-org USA list (used by test builds before the cable lineup); replaced. */
    private const val IPTV_ORG_US_URL = "https://iptv-org.github.io/iptv/countries/us.m3u"

    /**
     * Once per phone: Live TV gets the Kable Killers cable lineup (iptv-org links first, add-ons
     * as back-up) and the US TV guide, replacing the older channel lists. After that the
     * playlists are the user's to keep or remove.
     */
    private suspend fun setUpPlaylists(app: Context) {
        val flags = app.getSharedPreferences("kk_livetv", Context.MODE_PRIVATE)
        // Once per phone: the free US sports channels (its own playlist; theirs to remove).
        if (!flags.getBoolean("free_sports_v1", false)) {
            kotlinx.coroutines.delay(3_000)
            runCatching {
                val live = LiveTv.get(app)
                if (live.prefs.currentPlaylists().none { it.url == FREE_SPORTS_URL }) {
                    live.repository.addPlaylist(FREE_SPORTS_NAME, FREE_SPORTS_URL)
                }
                flags.edit().putBoolean("free_sports_v1", true).apply()
            }
        }
        if (flags.getBoolean("cable_lineup_v1", false)) {
            // The lineup now matches the TV app (and the guide uses exact ids): reload it once.
            if (!flags.getBoolean("cable_lineup_v2", false)) {
                kotlinx.coroutines.delay(3_000)
                runCatching {
                    val live = LiveTv.get(app)
                    live.prefs.currentPlaylists().firstOrNull { it.url == com.nuvio.app.features.livetv.KkCableLineup.PLAYLIST_URL }
                        ?.let { live.repository.refreshPlaylist(it.id) }
                    flags.edit().putBoolean("cable_lineup_v2", true).apply()
                }
            }
            return
        }
        kotlinx.coroutines.delay(3_000)
        runCatching {
            val lineup = com.nuvio.app.features.livetv.KkCableLineup
            val live = LiveTv.get(app)
            val playlists = live.prefs.currentPlaylists()
            playlists.filter { it.url == KkLiveChannels.PLAYLIST_URL || it.url == IPTV_ORG_US_URL }
                .forEach { live.repository.removePlaylist(it.id) }
            if (playlists.none { it.url == lineup.PLAYLIST_URL }) {
                live.repository.addPlaylist(lineup.PLAYLIST_NAME, lineup.PLAYLIST_URL)
            }
            if (live.prefs.currentEpgSources().none { it.url == lineup.GUIDE_URL }) {
                live.repository.addEpg(lineup.GUIDE_NAME, lineup.GUIDE_URL)
            }
            flags.edit().putBoolean("cable_lineup_v1", true).putBoolean("cable_lineup_v2", true).putBoolean("playlist_added", true).apply()
        }
    }

    /** Last link handed out per channel, so a drop can set exactly that link aside. */
    internal val served = java.util.concurrent.ConcurrentHashMap<String, com.nuvio.app.features.livetv.KkResolvedStream>()

    private fun linkDropped(channelUrl: String) {
        val slug = channelUrl.substringAfter("/kk/ch/", "").trim('/').takeIf { it.isNotEmpty() } ?: return
        val last = served.remove(slug) ?: return
        com.nuvio.app.features.streams.LiveLinkChecker.markFailed(last.url, last.headers)
    }

    private class Server : NanoHTTPD("127.0.0.1", KkLiveChannels.PORT) {
        override fun serve(session: IHTTPSession): Response {
            val path = session.uri.orEmpty()
            return when {
                path == com.nuvio.app.features.livetv.KkCableLineup.PLAYLIST_PATH -> {
                    val body = KkLiveServer.cachedPlaylist("cable", 60_000) {
                        runCatching { com.nuvio.app.features.livetv.KkCableLineup.playlist() }.getOrNull()
                    }
                    if (body == null) newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE, MIME_PLAINTEXT, "Try again shortly")
                    else newFixedLengthResponse(Response.Status.OK, "audio/x-mpegurl", body)
                }
                path == FREE_SPORTS_PATH -> {
                    // Free, ad-supported US sports channels (FAST services), shipped with the app.
                    val body = runCatching { appContext?.assets?.open("kk_free_sports.m3u")?.bufferedReader()?.use { it.readText() } }.getOrNull()
                    if (body == null) newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
                    else newFixedLengthResponse(Response.Status.OK, "audio/x-mpegurl", body)
                }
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
                path == "/kk/addon.m3u" -> {
                    // A channel list picked from an add-on (e.g. PenguPlay "US TV RAW"), as its own playlist.
                    val code = session.parameters["l"]?.firstOrNull().orEmpty()
                    val body = KkLiveServer.cachedPlaylist("addon-$code", 80_000) {
                        runCatching { KkLiveChannels.addonPlaylist(code) }.getOrNull()
                    }
                    if (body == null) newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE, MIME_PLAINTEXT, "That add-on's channel list isn't available right now")
                    else newFixedLengthResponse(Response.Status.OK, "audio/x-mpegurl", body)
                }
                path.startsWith("/kk/ch/") -> {
                    val slug = path.removePrefix("/kk/ch/").trim('/')
                    val stream = runBlocking { withTimeoutOrNull(30_000) { KkLiveChannels.resolve(slug) } }
                    if (stream != null) KkLiveServer.served[slug] = stream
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
