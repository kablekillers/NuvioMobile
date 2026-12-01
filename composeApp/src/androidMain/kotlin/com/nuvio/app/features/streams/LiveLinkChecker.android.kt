package com.nuvio.app.features.streams

import com.nuvio.app.features.player.PlayerPlaybackNetworking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.URI
import java.net.UnknownHostException

private val htmlStart = Regex("""^\s*(<!doctype html|<html|<head|<body)""", RegexOption.IGNORE_CASE)
private val mediaPath = Regex("""\.(m3u8|mp4|mkv|ts|mpd)(\?|$)""", RegexOption.IGNORE_CASE)

/** Status codes that mean the link itself is gone, not "busy" or "needs a token". */
private fun isGoneStatus(code: Int) = code == 404 || code == 410 || code in 500..504

private sealed interface Probe {
    data class Answer(val code: Int, val contentType: String?, val body: ByteArray) : Probe
    data object HostDown : Probe   // no such host / connection refused
    data object NoAnswer : Probe   // timeout or other hiccup: can't tell
}

/**
 * Only reports false when the link is clearly dead (gone status, host down,
 * an error web page where video should be, a playlist whose stream is gone).
 * Slow hosts, token/permission answers and anything unclear count as working,
 * so a good link is never hidden.
 */
internal actual suspend fun probeLiveLink(url: String, headers: Map<String, String>): Boolean? =
    when (probeLiveLinkDetailed(url, headers).state) {
        LiveProbeState.Dead -> false
        LiveProbeState.Verified -> true
        LiveProbeState.Unclear -> null
    }

private val videoTypes = Regex("""video/|mpegurl|octet-stream|dash\+xml|mp2t""", RegexOption.IGNORE_CASE)
private val resolutionAttr = Regex("""RESOLUTION=\d+x(\d+)""")

/** Highest picture height listed in a master playlist (0 if none). */
private fun playlistHeight(lines: List<String>): Int =
    lines.filter { it.startsWith("#EXT-X-STREAM-INF") }
        .mapNotNull { resolutionAttr.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        .maxOrNull() ?: 0

/** A playlist that actually lists something to play (a segment or a variant). */
private fun hasMedia(lines: List<String>): Boolean {
    lines.forEachIndexed { i, line ->
        if (line.startsWith("#EXTINF") || line.startsWith("#EXT-X-STREAM-INF")) {
            if (lines.drop(i + 1).firstOrNull { !it.startsWith("#") } != null) return true
        }
    }
    return false
}

internal actual suspend fun probeLiveLinkDetailed(url: String, headers: Map<String, String>): LiveProbe =
    withContext(Dispatchers.IO) {
        when (val first = fetchStart(url, headers)) {
            Probe.HostDown -> LiveProbe(LiveProbeState.Dead)
            Probe.NoAnswer -> LiveProbe(LiveProbeState.Unclear)
            is Probe.Answer -> {
                if (isGoneStatus(first.code)) return@withContext LiveProbe(LiveProbeState.Dead)
                if (first.code !in 200..299) return@withContext LiveProbe(LiveProbeState.Unclear)
                val text = first.body.decodeToString()
                if (text.trimStart().startsWith("#EXTM3U")) {
                    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    val height = playlistHeight(lines)
                    if (!hasMedia(lines)) return@withContext LiveProbe(LiveProbeState.Unclear, height)
                    val variantIndex = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
                    val variant = if (variantIndex >= 0) lines.drop(variantIndex + 1).firstOrNull { !it.startsWith("#") } else null
                    if (variant != null) {
                        val variantUrl = runCatching { URI(url).resolve(variant).toString() }.getOrNull()
                            ?: return@withContext LiveProbe(LiveProbeState.Verified, height)
                        val second = fetchStart(variantUrl, headers)
                        if (second == Probe.HostDown) return@withContext LiveProbe(LiveProbeState.Dead, height)
                        if (second is Probe.Answer && isGoneStatus(second.code)) return@withContext LiveProbe(LiveProbeState.Dead, height)
                        if (second !is Probe.Answer || second.code !in 200..299) return@withContext LiveProbe(LiveProbeState.Unclear, height)
                    }
                    return@withContext LiveProbe(LiveProbeState.Verified, height)
                }
                val looksHtml = first.contentType?.contains("text/html", ignoreCase = true) == true ||
                    htmlStart.containsMatchIn(text.take(200))
                // A web page where a video file / playlist should be is an error or "offline" page.
                when {
                    looksHtml && mediaPath.containsMatchIn(url) -> LiveProbe(LiveProbeState.Dead)
                    !looksHtml && first.body.isNotEmpty() && first.contentType?.let { videoTypes.containsMatchIn(it) } == true ->
                        LiveProbe(LiveProbeState.Verified)
                    else -> LiveProbe(LiveProbeState.Unclear)
                }
            }
        }
    }

private fun fetchStart(url: String, headers: Map<String, String>): Probe = try {
    val connection: HttpURLConnection = PlayerPlaybackNetworking.openConnection(
        url = url,
        headers = headers,
        method = "GET",
        connectTimeoutMs = 8_000,
        readTimeoutMs = 8_000,
        range = "bytes=0-16383",
    )
    try {
        val code = connection.responseCode
        val bytes = if (code in 200..299) {
            connection.inputStream.use { input ->
                val buffer = ByteArray(16_384)
                var read = 0
                while (read < buffer.size) {
                    val n = input.read(buffer, read, buffer.size - read)
                    if (n <= 0) break
                    read += n
                }
                buffer.copyOf(read)
            }
        } else ByteArray(0)
        Probe.Answer(code, connection.contentType, bytes)
    } finally {
        connection.disconnect()
    }
} catch (_: UnknownHostException) {
    Probe.HostDown
} catch (_: ConnectException) {
    Probe.HostDown
} catch (_: Exception) {
    Probe.NoAnswer
}
