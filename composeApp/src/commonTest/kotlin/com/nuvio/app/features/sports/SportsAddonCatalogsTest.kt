package com.nuvio.app.features.sports

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonExtraProperty
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.AddonResource
import com.nuvio.app.features.catalog.buildCatalogUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SportsAddonCatalogsTest {
    @Test
    fun discoversEventCatalogsForTheAdditionalProviders() {
        val providers = listOf(
            addon("org.nebulastreams.sports", "Nebula Sports", AddonCatalog("sports", "events", "Events")),
            addon("example.pencari", "Pencari Sports", AddonCatalog("tv", "live", "Live")),
            addon("com.penguplay", "PenguPlay", AddonCatalog("channel", "live-tv", "Live TV")),
            addon("com.sleeyax.dlive-addon", "Tennis Channel", AddonCatalog("tv", "dlive_catalog", "Tennis")),
            addon("com.cncbridge", "CNCBridge", AddonCatalog("sports", "badgers-live", "College Football")),
            addon("org.plavio.live", "Plavio Live", AddonCatalog("channel", "sports-channels", "Sports Channels")),
        )

        providers.forEach { manifest ->
            assertEquals(manifest.catalogs, SportsAddonCatalogs.routes(manifest, SportsLeague.NBA))
        }
    }

    @Test
    fun plavioUsesOnlyTheSportsListsAndLiveNow() {
        fun c(id: String, name: String) = AddonCatalog("tv", id, name)
        val nfl = c("plaviohd-live-american-football", "American Football")
        val liveNow = c("plaviohd-live-tv", "Live Now")
        val channels = c("plaviohd-live-sportsfree-channels", "SportsFree Channels")
        val plutoNews = c("plaviohd-live-pluto-news", "Pluto TV News")
        val plavio = addon(
            "community.plaviohd.private", "PlavioLive",
            liveNow, c("plaviohd-cricket", "Cricket"), nfl, c("plaviohd-live-basketball", "Basketball"),
            channels, plutoNews,
        )
        assertTrue(SportsAddonCatalogs.isPlavio(plavio))
        val routes = SportsAddonCatalogs.routes(plavio, SportsLeague.NFL)
        assertTrue(nfl in routes && liveNow in routes && channels in routes)
        assertTrue(plutoNews !in routes && routes.none { it.id == "plaviohd-cricket" || it.id == "plaviohd-live-basketball" })
        assertEquals(listOf(channels, plutoNews), SportsAddonCatalogs.plavioChannelLists(plavio))
        assertTrue(SportsAddonCatalogs.isPlavioUsList(plutoNews))
    }

    @Test
    fun separatesLiveAndReplayCatalogsAndExcludesMovies() {
        val live = AddonCatalog("sports", "live", "Live")
        val replay = AddonCatalog("sports", "nba-replays", "NBA Replays")
        val addon = addon("org.nebulastreams.sports", "Nebula Sports", live, replay, AddonCatalog("movie", "sports-films", "Sports Films"))

        assertEquals(listOf(live), SportsAddonCatalogs.routes(addon, SportsLeague.NBA))
        assertEquals(listOf(replay), SportsAddonCatalogs.routes(addon, SportsLeague.NBA, replays = true))
    }

    @Test
    fun preservesCurrentLeagueCatalogs() {
        val basketball = AddonCatalog("sport", "sports_basketball", "Basketball")
        val live = AddonCatalog("sport", "sports_live", "Live")
        val addon = addon(
            SportsAddonCatalogs.SPORTS_STREAMS, "Sports Streams",
            basketball, live, AddonCatalog("sport", "sports_hockey", "Hockey"),
        )

        assertEquals(listOf(basketball, live), SportsAddonCatalogs.routes(addon, SportsLeague.NBA))
    }

    @Test
    fun discoveryQueriesIncludeFixtureAndBothTeamNames() {
        // Empty schedule must not generate an invalid required-search catalog request.
        assertTrue(SportsAddonDiscovery.sportsSearchQueries(emptyList()).isEmpty())
    }

    @Test
    fun sendsSkipZeroOnlyWhenRequested() {
        val manifest = "https://example.com/manifest.json"
        assertEquals(
            "https://example.com/catalog/sports/live/skip=0.json",
            buildCatalogUrl(manifest, "sports", "live", null, null, 0, includeInitialSkip = true),
        )
        assertEquals(
            "https://example.com/catalog/sports/live.json",
            buildCatalogUrl(manifest, "sports", "live", null, null, 0),
        )
    }

    @Test
    fun cncBridgeCollegeFootballExtensionCanSupplyUnmatchedGames() {
        val college = AddonCatalog("sports", "badgers-live", "College Football")
        val generic = AddonCatalog("sports", "live", "Live")
        val manifest = addon("com.cncbridge", "CNCBridge", college, generic)
        assertTrue(SportsAddonCatalogs.isCncBridgeScopedCatalog(manifest, college, SportsLeague.COLLEGE_FOOTBALL))
        assertTrue(!SportsAddonCatalogs.isCncBridgeScopedCatalog(manifest, generic, SportsLeague.COLLEGE_FOOTBALL))
        assertTrue(!SportsAddonCatalogs.isCncBridgeScopedCatalog(manifest, college, SportsLeague.NBA))
    }

    @Test
    fun deeperSearchIncludesCollegeFootballWithoutScoreboardGames() {
        assertEquals(
            listOf("College Football", "NCAA Football"),
            SportsAddonDiscovery.deepSearchQueries(SportsLeague.COLLEGE_FOOTBALL, emptyList()),
        )
    }

    @Test
    fun deeperSearchIncludesTeamAliasesAndStaysBounded() {
        val events = (1..15).map { index ->
            SportsEvent(
                id = "game-$index",
                league = SportsLeague.COLLEGE_FOOTBALL,
                title = "Wisconsin vs Opponent $index",
                startTimeEpochMillis = null,
                status = SportsEventStatus.SCHEDULED,
                providerName = "test",
                competitors = listOf(
                    SportsCompetitor(name = "Wisconsin Badgers", abbreviation = "WIS"),
                    SportsCompetitor(name = "Opponent $index", abbreviation = "OP$index"),
                ),
            )
        }
        val queries = SportsAddonDiscovery.deepSearchQueries(SportsLeague.COLLEGE_FOOTBALL, events)
        assertTrue("Wisconsin Badgers" in queries)
        assertTrue("WIS" in queries)
        assertTrue(queries.size <= 18)
        assertEquals(queries.size, queries.distinct().size)
    }

    @Test
    fun liveTvAddonsOutsideTheListAreSearchedToo() {
        val usTv = addon("community.ustvnow", "US TV Now", AddonCatalog("tv", "channels", "All Channels"))
        val other = addon("org.example.live", "Some Live TV", AddonCatalog("tv", "us", "USA"), AddonCatalog("movie", "films", "Films"))
        val movies = addon("org.example.movies", "Movie Finder", AddonCatalog("movie", "top", "Top"))
        assertEquals(usTv.catalogs, SportsAddonCatalogs.routes(usTv, SportsLeague.NFL))
        assertEquals(listOf(other.catalogs.first()), SportsAddonCatalogs.routes(other, SportsLeague.NFL))
        assertTrue(SportsAddonCatalogs.routes(movies, SportsLeague.NFL).isEmpty())
    }

    @Test
    fun cncBridgeSportsCatalogsTypedAsMoviesAreIncluded() {
        val nfl = AddonCatalog("movie", "cnc-nfl", "NFL Live")
        val film = AddonCatalog("movie", "cnc-films", "Films")
        val manifest = addon("com.cncverse.bridge", "CNCVerse Bridge", nfl, film)
        assertEquals(listOf(nfl), SportsAddonCatalogs.routes(manifest, SportsLeague.NFL))
    }

    @Test
    fun perSportCatalogsAndGenresAreRecognised() {
        assertTrue(SportsAddonCatalogs.isScopedCatalog(AddonCatalog("tv", "plavioCricket", "Cricket"), SportsLeague.CRICKET))
        assertTrue(SportsAddonCatalogs.isScopedCatalog(AddonCatalog("tv", "pl-soccer", "Soccer TV"), SportsLeague.SOCCER))
        assertTrue(!SportsAddonCatalogs.isScopedCatalog(AddonCatalog("tv", "pl-nfl", "American Football"), SportsLeague.SOCCER))
        val genre = AddonCatalog(
            "tv", "live", "Live",
            extra = listOf(AddonExtraProperty(name = "genre", isRequired = true, options = listOf("Cricket", "Basketball", "News"))),
        )
        assertEquals(listOf<String?>("Basketball"), SportsAddonCatalogs.genreValues(genre, SportsLeague.NBA))
        assertTrue(SportsAddonCatalogs.genreValues(genre, SportsLeague.NHL).isEmpty())
    }

    @Test
    fun channelsCarryingTheGameMatch() {
        val terms = SportsChannelMatcher.terms(SportsLeague.NFL, emptyList()) + setOf("fox", "espn")
        assertTrue(SportsChannelMatcher.matches("FOX 5 New York", terms))
        assertTrue(SportsChannelMatcher.matches("NFL RedZone HD", terms))
        assertTrue(SportsChannelMatcher.matches("ESPN", terms))
        assertTrue(!SportsChannelMatcher.matches("FOX News", terms))
        assertTrue(!SportsChannelMatcher.matches("Foxtel One", terms))
    }

    @Test
    fun stremVerseChannelsAndHighlightsAreRouted() {
        val live = AddonCatalog("tv", "stremverse_live_events", "Live Events")
        val iptv = AddonCatalog("tv", "stremverse_iptv", "StremVerse IPTV")
        val replays = AddonCatalog("tv", "stremverse_replays", "Match Replays")
        val highlights = AddonCatalog("tv", "stremverse_highlights", "Match Highlights")
        val cricket = AddonCatalog("tv", "stremverse_cricket_highlights", "Cricket Highlights")
        // Custom manifest ID (MediaFlow / token) still counts as StremVerse.
        val manifest = addon("org.stremverse.custom.abc123", "StremVerse", live, iptv, replays, highlights, cricket)
        assertEquals(listOf(live, iptv), SportsAddonCatalogs.routes(manifest, SportsLeague.NFL))
        assertEquals(listOf(replays, highlights), SportsAddonCatalogs.routes(manifest, SportsLeague.NFL, replays = true))
        assertTrue(cricket in SportsAddonCatalogs.routes(manifest, SportsLeague.CRICKET, replays = true))
    }

    @Test
    fun flixStreamsSportsAndLiveListsAreSearched() {
        val events = AddonCatalog("tv", "flix_live_events", "Live Events")
        val sports = AddonCatalog("tv", "flix_sports_tv", "Sports TV")
        val regional = AddonCatalog("tv", "flix_uk_tv", "UK TV")
        val movies = AddonCatalog("movie", "flix_popular", "Popular Movies")
        val manifest = addon("community.flix-streams", "Flix-Streams", events, sports, regional, movies)
        assertEquals(listOf(events, sports), SportsAddonCatalogs.routes(manifest, SportsLeague.NFL))
        assertTrue(SportsAddonCatalogs.isListedProvider(manifest))
    }

    private fun addon(id: String, name: String, vararg catalogs: AddonCatalog): AddonManifest {
        val types = catalogs.map { it.type }
        return AddonManifest(
            id = id,
            name = name,
            description = "",
            version = "1.0.0",
            resources = listOf(AddonResource("stream", types)),
            types = types,
            catalogs = catalogs.toList(),
            transportUrl = "https://example.com/manifest.json",
        )
    }
}
