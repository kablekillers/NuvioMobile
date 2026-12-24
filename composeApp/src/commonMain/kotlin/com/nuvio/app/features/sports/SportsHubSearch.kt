package com.nuvio.app.features.sports

import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.supportsResource
import com.nuvio.app.features.catalog.fetchCatalogPage
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sports Hub search: "packers", "brewers", "espn2", "ufc"… across ESPN games,
 * US channels, live events and every sports / live TV add-on that can search.
 */
internal object SportsHubSearch {
    private fun words(text: String): List<String> =
        text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }

    /** Every word typed appears somewhere in the text ("green bay", "espn 2" also finds "ESPN2"). */
    fun matches(query: String, text: String): Boolean {
        val q = words(query)
        if (q.isEmpty()) return false
        val hay = words(text)
        val compact = hay.joinToString("")
        return q.all { w -> hay.any { it.startsWith(w) } } || compact.contains(q.joinToString(""))
    }

    fun games(query: String, events: List<SportsEvent>): List<SportsEvent> =
        events.distinctBy { it.league to it.id }
            .filter { event ->
                matches(
                    query,
                    listOf(event.title, event.league.label, event.catalogMatchTitle.orEmpty()) +
                        event.competitors.flatMap { listOf(it.name, it.abbreviation.orEmpty()) } +
                        event.broadcasts,
                )
            }
            .sortedBy {
                when (it.status) {
                    SportsEventStatus.LIVE -> 0
                    SportsEventStatus.SCHEDULED -> 1
                    else -> 2
                }
            }

    private fun matches(query: String, texts: List<String>) = matches(query, texts.joinToString(" "))

    /** Plavio is left out of Sports Hub search (its links still play everywhere else). */
    internal fun isPlavioName(addonName: String) = "plavio" in addonName.lowercase().filter(Char::isLetterOrDigit)

    private fun withoutPlavio(sources: List<SportsCatalogMatch>) = sources.filterNot { isPlavioName(it.addonName) }

    /** The Live TV page's channels, as Sports Hub channels (no Plavio). */
    fun liveTvChannels(channels: List<com.nuvio.app.features.livetv.KkLiveChannel>): List<SportsTvChannel> =
        channels.mapNotNull { channel ->
            val sources = channel.sources.filterNot { isPlavioName(it.addonName) }.map {
                SportsCatalogMatch(it.addonName, MetaPreview(id = it.id, type = it.type, name = it.name, logo = channel.logo), 1, SportsContentKind.EVENT)
            }
            sources.takeIf { it.isNotEmpty() }?.let { SportsTvChannel(channel.name, it) }
        }

    private fun channelKey(name: String) = name.lowercase().replace("+", "plus").replace(Regex("[^a-z0-9]+"), "")

    /** Sports channels and Live TV channels that match, one entry per channel with every link. */
    fun channels(query: String, channels: List<SportsTvChannel>): List<SportsTvChannel> =
        channels.mapNotNull { channel -> withoutPlavio(channel.sources).takeIf { it.isNotEmpty() }?.let { channel.copy(sources = it) } }
            .filter { channel -> matches(query, channel.name) || channel.sources.any { matches(query, it.item.name) } }
            .groupBy { channelKey(it.name) }
            .map { (_, same) ->
                SportsTvChannel(
                    same.first().name,
                    same.flatMap { it.sources }.distinctBy { Triple(it.addonName, it.item.type, it.item.id) },
                )
            }

    fun events(query: String, events: List<SportsLiveEvent>): List<SportsLiveEvent> =
        events.mapNotNull { event -> withoutPlavio(event.sources).takeIf { it.isNotEmpty() }?.let { event.copy(sources = it) } }
            .filter { event -> matches(query, event.title + " " + event.sport) || event.sources.any { matches(query, it.item.name) } }

    private val sportsTypes = setOf("tv", "sport", "sports", "channel", "livetv", "live-tv", "live_tv", "events", "event")
    private val requests = Semaphore(8)

    /** Asks every add-on list that supports searching (sports / live TV types only, no movies). */
    suspend fun addons(query: String, addons: List<ManagedAddon>): List<SportsCatalogMatch> = withContext(Dispatchers.Default) {
        val active = addons.filter { it.isActive }.filterNot { addon ->
            addon.manifest?.let(SportsAddonCatalogs::isPlavio) == true || isPlavioName(addon.displayTitle)
        }
        val nuvioLive: List<Deferred<List<SportsCatalogMatch>>> = active.flatMap { addon -> nuvioLiveJobs(this, query, addon) }
        val jobs: List<Deferred<List<SportsCatalogMatch>>> = nuvioLive + active.flatMap { addon ->
            val manifest = addon.manifest ?: return@flatMap emptyList()
            if (manifest.id == SportsAddonCatalogs.NUVIO_LIVE) return@flatMap emptyList()
            manifest.catalogs.filter { catalog ->
                catalog.type in sportsTypes &&
                    catalog.extra.any { it.name == "search" } &&
                    catalog.extra.none { it.isRequired && it.name !in setOf("search", "skip") } &&
                    manifest.resources.any { it.name == "stream" && (it.types.isEmpty() || catalog.type in it.types) }
            }.take(8).map { catalog ->
                async {
                    val skipRequired = catalog.extra.any { it.name == "skip" && it.isRequired }
                    val page = requests.withPermit {
                        withTimeoutOrNull(12_000) {
                            runCatching {
                                fetchCatalogPage(
                                    manifestUrl = manifest.transportUrl,
                                    type = catalog.type,
                                    catalogId = catalog.id,
                                    search = query,
                                    skip = if (skipRequired) 0 else null,
                                    includeInitialSkip = skipRequired,
                                )
                            }.getOrElse { if (it is CancellationException) throw it; null }
                        }
                    } ?: return@async emptyList()
                    page.items
                        .filter { manifest.supportsResource("stream", it.type, it.id) }
                        .map { SportsCatalogMatch(addon.displayTitle, it, if (matches(query, it.name)) 2 else 1, SportsContentKind.EVENT) }
                }
            }
        }
        jobs.awaitAll().flatten()
            .distinctBy { Triple(it.addonName, it.item.type, it.item.id) }
            // Premium add-ons first; within each, titles that contain what was typed first.
            .sortedWith(compareBy({ SportsAddonPriority.rank(it.addonName) }, { -it.score }))
            .take(80)
    }

    private val replayWords = Regex("""replays?|highlights?|recaps?""", RegexOption.IGNORE_CASE)

    /**
     * Nuvio Sports Live has no search, so its live, upcoming and per-sport lists are read
     * (a few pages each) and filtered here by what was typed.
     */
    private fun nuvioLiveJobs(scope: kotlinx.coroutines.CoroutineScope, query: String, addon: ManagedAddon): List<Deferred<List<SportsCatalogMatch>>> {
        val manifest = addon.manifest ?: return emptyList()
        if (manifest.id != SportsAddonCatalogs.NUVIO_LIVE) return emptyList()
        return manifest.catalogs.filter { catalog ->
            !replayWords.containsMatchIn(catalog.id + " " + catalog.name) &&
                catalog.extra.none { it.isRequired && it.name !in setOf("search", "skip") }
        }.take(12).map { catalog ->
            scope.async {
                val skipRequired = catalog.extra.any { it.name == "skip" && it.isRequired }
                val canPage = catalog.extra.any { it.name == "skip" }
                val items = mutableListOf<MetaPreview>()
                var skip: Int? = if (skipRequired) 0 else null
                for (pageNumber in 0 until if (canPage) 3 else 1) {
                    val page = requests.withPermit {
                        withTimeoutOrNull(12_000) {
                            runCatching {
                                fetchCatalogPage(
                                    manifestUrl = manifest.transportUrl,
                                    type = catalog.type,
                                    catalogId = catalog.id,
                                    skip = skip,
                                    includeInitialSkip = skipRequired,
                                )
                            }.getOrElse { if (it is CancellationException) throw it; null }
                        }
                    } ?: break
                    items += page.items
                    if (page.rawItemCount < 20 || page.nextSkip == null) break
                    skip = page.nextSkip
                }
                items.filter { item ->
                    matches(query, (listOf(item.name, item.description.orEmpty()) + item.genres).joinToString(" ")) &&
                        manifest.supportsResource("stream", item.type, item.id)
                }.map { SportsCatalogMatch(addon.displayTitle, it, if (matches(query, it.name)) 2 else 1, SportsContentKind.EVENT) }
            }
        }
    }
}
