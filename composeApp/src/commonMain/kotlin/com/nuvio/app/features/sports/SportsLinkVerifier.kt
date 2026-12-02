package com.nuvio.app.features.sports

import androidx.compose.runtime.mutableStateMapOf
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.player.sanitizePlaybackHeaders
import com.nuvio.app.features.streams.LiveLinkChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * After a game page's search: checks the links whose title names both teams (score ≥ 50), up to 12.
 * Each one's streams are tested best quality first, six at a time, stopping once one plays.
 * Results are kept for 30 seconds. Links that pass are marked "⚡ Working".
 */
internal object SportsLinkVerifier {
    private const val MIN_SCORE = 50
    private const val MAX_LINKS = 12
    private const val TTL_MILLIS = 30_000L
    private val lanes = Semaphore(4)
    private val results = mutableStateMapOf<String, Pair<Boolean, Long>>()

    private fun now() = kotlin.time.Clock.System.now().toEpochMilliseconds()

    private fun key(match: SportsCatalogMatch) = match.addonName + "|" + match.item.type + "|" + match.item.id

    fun isWorking(match: SportsCatalogMatch): Boolean {
        // Last test result (re-tested after 30 seconds); kept on screen in between.
        return results[key(match)]?.first == true
    }

    /** Working links on top; everything else keeps its order (premium add-ons first). */
    fun ordered(list: List<SportsCatalogMatch>): List<SportsCatalogMatch> =
        list.sortedBy { if (isWorking(it)) 0 else 1 }

    suspend fun verify(matches: List<SportsCatalogMatch>, addons: List<ManagedAddon>) =
        check(matches.filter { it.score >= MIN_SCORE }, addons, MAX_LINKS)

    /** Channels (no team names to filter by): tests up to [max] of the list, in order. */
    suspend fun verifyChannels(matches: List<SportsCatalogMatch>, addons: List<ManagedAddon>, max: Int = 18) =
        check(matches, addons, max)

    /** Tested within the last 30 seconds (working or not). */
    fun tested(match: SportsCatalogMatch): Boolean =
        results[key(match)]?.let { now() - it.second < TTL_MILLIS } ?: false

    private suspend fun check(matches: List<SportsCatalogMatch>, addons: List<ManagedAddon>, max: Int) = coroutineScope {
        matches
            .distinctBy(::key)
            .take(max)
            .map { match ->
                async(Dispatchers.Default) {
                    val k = key(match)
                    val cached = results[k]
                    if (cached != null && now() - cached.second < TTL_MILLIS) return@async
                    val ok = lanes.withPermit {
                        try {
                            val streams = SportsMultiviewStreamResolver.directStreams(match, addons)
                            val candidates = streams.mapNotNull { stream ->
                                SportsMultiviewSourceSelection.directUrl(stream)?.let { url ->
                                    url to sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)
                                }
                            }
                            val labels = streams.filter { SportsMultiviewSourceSelection.directUrl(it) != null }
                                .map { listOfNotNull(it.name, it.title, it.description).joinToString(" ") }
                            candidates.isNotEmpty() &&
                                LiveLinkChecker.firstWorking(candidates, labels, requireVerified = true) != null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            false
                        }
                    }
                    withContext(Dispatchers.Main) { results[k] = ok to now() }
                }
            }.awaitAll()
        Unit
    }
}
