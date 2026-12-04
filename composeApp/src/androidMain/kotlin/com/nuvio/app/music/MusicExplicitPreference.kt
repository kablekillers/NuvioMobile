package com.nuvio.app.music

import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.withTimeoutOrNull

/**
 * YouTube Music often hands out the clean (edited) version of a song. Before a song plays, this
 * looks for the explicit version of the same track — same title and artist, about the same
 * length, marked explicit — and plays that instead. Answers are remembered for the session.
 */
internal object MusicExplicitPreference {
    private val found = ConcurrentHashMap<String, String>() // videoId -> explicit videoId ("" = none)

    private val noise = Regex("""\((clean|explicit|edited|radio edit|clean version|explicit version)\)|\[(clean|explicit)]""", RegexOption.IGNORE_CASE)

    private fun norm(text: String) = text.replace(noise, " ").lowercase()
        .replace(Regex("""\(feat[^)]*\)|\bfeat\..*$|\bft\..*$"""), " ")
        .replace(Regex("[^a-z0-9]+"), " ").trim()

    /** The video id to play: the explicit version when there is one, else the song's own. */
    suspend fun playableId(song: Song): String {
        if (!MusicSettings.preferExplicit.value) return song.videoId
        if (song.isExplicit == true || song.isVideo || song.localUri != null) return song.videoId
        if (song.videoId.startsWith("local:") || MusicAddonRegistry.isAddonTrack(song.videoId)) return song.videoId
        found[song.videoId]?.let { return it.ifEmpty { song.videoId } }
        val explicit = runCatching { lookUp(song) }.getOrNull()
        found[song.videoId] = explicit.orEmpty()
        return explicit ?: song.videoId
    }

    private suspend fun lookUp(song: Song): String? {
        val title = norm(song.title)
        val artist = norm(song.artist).substringBefore(" and ").substringBefore(" x ")
        if (title.isBlank()) return null
        val rows = withTimeoutOrNull(6_000) {
            YtMusicRepository.search("${song.title} ${song.artist}", SearchFilter.SONGS).getOrNull()
        }.orEmpty()
        val length = song.durationMillis()
        return rows.mapNotNull {
            when (it) {
                is SearchResult.TopTrack -> it.song
                is SearchResult.Track -> it.song
                else -> null
            }
        }.firstOrNull { other ->
            other.isExplicit == true &&
                other.videoId != song.videoId &&
                norm(other.title) == title &&
                (artist.isBlank() || artist in norm(other.artist)) &&
                (length <= 0L || other.durationMillis() <= 0L || kotlin.math.abs(other.durationMillis() - length) <= 15_000L)
        }?.videoId
    }
}
