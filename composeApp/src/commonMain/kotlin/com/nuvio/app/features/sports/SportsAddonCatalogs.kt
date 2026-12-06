package com.nuvio.app.features.sports

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonManifest

/**
 * Manifest-derived sports catalog routing. Never construct stream IDs from ESPN IDs:
 * a catalog item must first supply its own ID, then that ID can be passed to the
 * existing StreamRepository for the matching content type.
 *
 * This registry contains public manifest identifiers only. Personalized add-on
 * URLs and credentials are deliberately not embedded in the application.
 */
object SportsAddonCatalogs {
    const val SPORTS_STREAMS = "community.sports.streamed.premium"
    private const val FREE_SPORTS_STREAMS = "community.sports.fly"
    const val NUVIO_LIVE = "community.nuvio.live-sports"
    const val STREMVERSE = "com.stremverse.org"
    const val PENGUPLAY = "com.penguplay"

    /**
     * PenguPlay (with Live TV on) lists ~190 channel groups. Only its fixture lists are used:
     * the league's own list, the sport's list and Live Now, plus its channel list searched
     * by the game's networks (ESPN, NBA TV…) — never the hundreds of PPV / team channel groups.
     */
    private fun penguPlayRoutes(addon: AddonManifest, league: SportsLeague, replays: Boolean): List<AddonCatalog> {
        if (replays) return emptyList()
        val leagueList = when (league) {
            SportsLeague.NFL -> "nfl"
            SportsLeague.COLLEGE_FOOTBALL -> "cfb"
            SportsLeague.NBA -> "nba"
            SportsLeague.WNBA -> "wnba"
            SportsLeague.NCAA_MEN, SportsLeague.NCAA_WOMEN -> "cbb"
            SportsLeague.MLB -> "mlb"
            SportsLeague.COLLEGE_BASEBALL -> "college-baseball"
            SportsLeague.NHL -> "nhl"
            SportsLeague.NCAA_HOCKEY_MEN, SportsLeague.NCAA_HOCKEY_WOMEN -> "college-hockey"
            SportsLeague.MLS -> "mls"
            SportsLeague.ATP -> "atp"
            SportsLeague.WTA -> "wta"
            SportsLeague.FORMULA_1 -> "f1"
            SportsLeague.NASCAR -> "nascar"
            SportsLeague.INDYCAR -> "indycar"
            SportsLeague.UFC -> "ufc"
            SportsLeague.PGA -> "pga"
            else -> null
        }?.let { "pp-live-league-$it" }
        val sportList = when (league.catalogSport) {
            "american_football" -> "pp-live-american_football"
            "basketball" -> "pp-live-basketball"
            "baseball" -> "pp-live-baseball"
            "hockey" -> "pp-live-hockey"
            "football" -> "pp-live-football"
            "tennis" -> "pp-live-tennis"
            "motor_sports" -> "pp-live-motorsport"
            "fight" -> "pp-live-mma"
            "golf" -> "pp-live-golf"
            else -> null
        }
        val wanted = listOfNotNull(leagueList, sportList, "pp-live-live-now", PENGU_CHANNELS)
        return addon.catalogs.filter { it.id in wanted }
    }

    private const val PENGU_CHANNELS = "pp-live-channels"

    fun isPenguPlay(addon: AddonManifest): Boolean = providerId(addon) == PENGUPLAY

    /** PenguPlay's clean channel lists (its PenguTV groups and the US network list), for Live TV. */
    val penguChannelLists = listOf(
        "pp-live-pengutv-sports", "pp-live-network-us", "pp-live-pengutv-entertainment", "pp-live-pengutv-news",
        "pp-live-pengutv-kids", "pp-live-pengutv-movies", "pp-live-pengutv-documentary", "pp-live-pengutv-lifestyle",
        "pp-live-pengutv-music", "pp-live-country-us",
    )

    /** PenguPlay's lists of games happening now / soon. */
    val penguEventLists = listOf("pp-live-live-now", "pp-live-upcoming")

    /**
     * Plavio (PlavioLive / Plavio TV, catalog IDs "plaviohd-…") lists ~40 groups: per-sport
     * fixture lists, source lists (Live Now, SportsBite, SportsFree…), and Pluto TV channel groups.
     * Only the sport's list, its live-now source lists and its sports channel lists are searched.
     */
    fun isPlavio(addon: AddonManifest): Boolean =
        "plavio" in (addon.id + " " + addon.name).lowercase().filter(Char::isLetterOrDigit) &&
            addon.catalogs.any { plavioKey(it.id) != it.id.lowercase() }

    /** "plaviohd-live-basketball" -> "live-basketball". */
    private fun plavioKey(id: String) = id.lowercase().replace(Regex("^plavio[a-z0-9]*-"), "")

    private val plavioEventKeys = listOf("live-tv", "live-plaviotv", "live-sportsfree", "live-sports", "live-roxie", "live-ksportslive")
    private val plavioSportsChannelKeys = listOf("live-sportsfree-channels", "live-pluto-sports")

    private fun plavioCatalogs(addon: AddonManifest, keys: List<String>): List<AddonCatalog> =
        keys.mapNotNull { key -> addon.catalogs.firstOrNull { plavioKey(it.id) == key } }

    private fun plavioRoutes(addon: AddonManifest, league: SportsLeague, replays: Boolean): List<AddonCatalog>? {
        if (replays) return emptyList()
        val sportKeys = when (league.catalogSport) {
            "american_football" -> listOf("live-american-football")
            "basketball" -> listOf("live-basketball")
            "baseball" -> listOf("live-baseball")
            "hockey" -> listOf("live-hockey")
            "football" -> listOf("football", "live-football")
            "tennis" -> listOf("live-tennis", "tennis")
            "golf" -> listOf("live-golf")
            "motor_sports" -> listOf("live-motor-sports")
            "fight" -> listOf("live-fight")
            "rugby" -> listOf("live-rugby")
            "afl" -> listOf("live-afl")
            "darts" -> listOf("live-darts")
            "billiards" -> listOf("live-billiards")
            "cricket" -> listOf("cricket", "live-cricket", "live-streamz")
            else -> emptyList()
        }
        val routes = plavioCatalogs(addon, sportKeys + plavioEventKeys + plavioSportsChannelKeys)
        // Unknown layout (the add-on changed its lists): fall back to the general rules.
        return routes.ifEmpty { null }
    }

    /** Plavio's channel lists for the Live TV guide (SportsFree channels and its Pluto TV groups). */
    fun plavioChannelLists(addon: AddonManifest): List<AddonCatalog> =
        addon.catalogs.filter { val key = plavioKey(it.id); key == "live-sportsfree-channels" || key == "live-pluto" || key.startsWith("live-pluto-") }

    /** Plavio's sports channel lists (matched to games by network). */
    fun plavioSportsChannelLists(addon: AddonManifest): List<AddonCatalog> = plavioCatalogs(addon, plavioSportsChannelKeys)

    /** Plavio's lists of games happening now. */
    fun plavioEventLists(addon: AddonManifest): List<AddonCatalog> = plavioCatalogs(addon, plavioEventKeys)

    /** Plavio's Pluto TV groups are US channels. */
    fun isPlavioUsList(catalog: AddonCatalog): Boolean = plavioKey(catalog.id).startsWith("live-pluto")

    /** Channel lists too big to read whole: searched by the game's networks instead. */
    internal fun prefersSearch(catalog: AddonCatalog): Boolean =
        catalog.id == PENGU_CHANNELS && catalog.extra.any { it.name == "search" }

    fun routes(
        addon: AddonManifest,
        league: SportsLeague,
        replays: Boolean = false,
        expanded: Boolean = league.androidOnly,
    ): List<AddonCatalog> {
        if (providerId(addon) == PENGUPLAY) return penguPlayRoutes(addon, league, replays)
        if (isPlavio(addon)) plavioRoutes(addon, league, replays)?.let { return it }
        val routed = if (expanded) expandedRoutes(addon, league, replays) else curatedRoutes(addon, league, replays)
        return (routed + channelAndHighlightCatalogs(addon, league, replays)).distinct()
    }

    /** Custom StremVerse manifests (MediaFlow / subscriber token) may not keep the stock ID. */
    private fun providerId(addon: AddonManifest): String {
        val identity = (addon.id + " " + addon.name).lowercase().filter(Char::isLetterOrDigit)
        return when {
            "stremverse" in identity -> STREMVERSE
            "penguplay" in identity -> PENGUPLAY
            else -> addon.id
        }
    }

    private val highlightCatalog = Regex("""highlights?""", RegexOption.IGNORE_CASE)
    private val curatedChannelLabel = Regex("""iptv|channels?|24\s*/?\s*7|live.?tv""", RegexOption.IGNORE_CASE)

    /**
     * The fixed per-sport lists above miss a known provider's 24/7 channel list
     * (StremVerse IPTV) and its highlights list (StremVerse Match Highlights).
     * Channels are matched to games by network; highlights feed Replays.
     */
    private fun channelAndHighlightCatalogs(addon: AddonManifest, league: SportsLeague, replays: Boolean): List<AddonCatalog> {
        if (providerId(addon) !in expandedProviders) return emptyList()
        return addon.catalogs.filter { catalog ->
            val label = "${catalog.id} ${catalog.name}"
            catalog.type in eventTypes && if (replays) {
                // A general highlights list, or one for this sport, never another sport's.
                highlightCatalog.containsMatchIn(label) &&
                    (namesSport(label, league) || SportsLeague.entries.none { it.catalogSport != league.catalogSport && namesSport(label, it) })
            } else {
                !replayCatalog.containsMatchIn(label) && curatedChannelLabel.containsMatchIn(label)
            }
        }
    }

    private fun curatedRoutes(addon: AddonManifest, league: SportsLeague, replays: Boolean): List<AddonCatalog> {
        val candidates = when (providerId(addon)) {
            SPORTS_STREAMS -> if (replays) listOf("sports_recaps") else listOfNotNull(
                when (league) {
                    SportsLeague.NFL, SportsLeague.COLLEGE_FOOTBALL -> "sports_american_football"
                    SportsLeague.NBA -> "sports_basketball"
                    SportsLeague.MLB -> "sports_baseball"
                    SportsLeague.NHL -> "sports_hockey"
                    SportsLeague.UFC -> "sports_fight"
                    else -> null
                }, "sports_live", "sports_today"
            )
            NUVIO_LIVE -> if (replays) when (league) {
                SportsLeague.NFL, SportsLeague.COLLEGE_FOOTBALL -> listOf("nuvio_sports_replays_american_football")
                SportsLeague.NBA -> listOf("nuvio_sports_replays_basketball")
                SportsLeague.MLB -> listOf("nuvio_sports_replays_baseball")
                SportsLeague.NHL -> listOf("nuvio_sports_replays_hockey")
                SportsLeague.UFC -> listOf("nuvio_sports_replays")
                else -> emptyList()
            } else listOfNotNull(
                when (league) {
                    SportsLeague.NFL, SportsLeague.COLLEGE_FOOTBALL -> "nuvio_sports_american_football"
                    SportsLeague.NBA -> "nuvio_sports_basketball"
                    SportsLeague.MLB -> "nuvio_sports_baseball"
                    SportsLeague.NHL -> "nuvio_sports_hockey"
                    SportsLeague.UFC -> "nuvio_sports_mma"
                    else -> null
                }, "nuvio_sports_live", "nuvio_sports_upcoming"
            )
            STREMVERSE -> if (replays) listOf("stremverse_replays")
                else listOf("stremverse_xtra_events", "stremverse_live_events")
            else -> null
        }
        val catalogs = if (candidates != null) {
            addon.catalogs.filter { it.id in candidates && it.type in setOf("tv", "sport") }
        } else {
            additionalCatalogs(addon, replays)
        }
        return catalogs
    }
    private val expandedProviders = setOf(SPORTS_STREAMS, FREE_SPORTS_STREAMS, NUVIO_LIVE, STREMVERSE)
    private val generalCatalogs = setOf(
        "sports_live", "sports_today", "sports_recaps",
        "nuvio_sports_live", "nuvio_sports_today", "nuvio_sports_upcoming", "nuvio_sports_replays",
        "stremverse_xtra_events", "stremverse_live_events", "stremverse_replays",
    )

    private fun expandedRoutes(addon: AddonManifest, league: SportsLeague, replays: Boolean): List<AddonCatalog> {
        if (providerId(addon) !in expandedProviders) {
            return additionalCatalogs(addon, replays).filter {
                league.scoreboardPath != null || isScopedCatalog(it, league)
            }
        }
        return addon.catalogs.filter { catalog ->
            catalog.type in eventTypes &&
                replayCatalog.containsMatchIn("${catalog.id} ${catalog.name}") == replays &&
                (isScopedCatalog(catalog, league) || league.scoreboardPath != null && catalog.id in generalCatalogs)
        }
    }

    internal fun isScopedCatalog(catalog: AddonCatalog, league: SportsLeague): Boolean {
        val sport = catalog.id.lowercase().replace('-', '_')
            .removePrefix("nuvio_").removePrefix("sports_").removePrefix("replays_")
        val exact = sport == league.catalogSport || when (league.catalogSport) {
            "motor_sports" -> sport in setOf("motorsport", "motorsports", "motor_sport")
            "fight" -> sport in setOf("mma", "boxing", "mma_boxing")
            "football" -> sport == "soccer"
            "other" -> sport in setOf("others", "other_sports")
            else -> false
        }
        return exact || namesSport(catalog.id + " " + catalog.name, league)
    }

    // "plavioBasketball" / "live_tv-nfl" -> " plavio basketball " / " live tv nfl "
    private fun words(text: String) = " " + text.replace(Regex("([a-z])([A-Z])"), "\$1 \$2").lowercase()
        .replace(Regex("[^a-z0-9]+"), " ").trim() + " "

    /** Words that name a league's sport, for add-ons with their own catalog IDs (Plavio, CNCBridge, US TV…). */
    internal fun sportTerms(league: SportsLeague): List<String> = when (league.catalogSport) {
        "american_football" -> if (league == SportsLeague.COLLEGE_FOOTBALL) {
            listOf("college football", "ncaa football", "ncaaf", "cfb", "fbs", "fcs", "bowl games", "college sports", "ncaa sports")
        } else listOf("nfl", "american football", "redzone")
        "basketball" -> when (league) {
            SportsLeague.NBA -> listOf("nba", "basketball")
            SportsLeague.WNBA -> listOf("wnba", "basketball")
            else -> listOf(
                "ncaa basketball", "college basketball", "ncaab", "ncaam", "ncaaw", "cbb", "wcbb", "march madness",
                "mens college basketball", "womens college basketball", "college sports", "ncaa sports", "basketball",
            )
        }
        "baseball" -> if (league == SportsLeague.COLLEGE_BASEBALL) {
            listOf("college baseball", "ncaa baseball", "college world series", "college softball", "ncaa softball", "college sports", "ncaa sports")
        } else listOf("mlb", "baseball")
        "hockey" -> if (league == SportsLeague.NCAA_HOCKEY_MEN || league == SportsLeague.NCAA_HOCKEY_WOMEN) {
            listOf("college hockey", "ncaa hockey", "frozen four", "college sports", "ncaa sports")
        } else listOf("nhl", "hockey", "ice hockey")
        "fight" -> listOf("ufc", "mma", "boxing", "fight", "fights", "combat", "wrestling", "ppv")
        "tennis" -> listOf("tennis", "atp", "wta")
        "golf" -> listOf("golf", "pga", "lpga")
        "motor_sports" -> listOf("motorsport", "motorsports", "motor sport", "motor sports", "racing", "f1", "formula 1", "formula one", "nascar", "indycar", "motogp")
        "football" -> if (league == SportsLeague.MLS) listOf("mls", "major league soccer") else
            if (league == SportsLeague.WORLD_CUP) listOf("world cup", "fifa") else listOf("soccer", "football", "premier league", "epl", "la liga", "laliga", "champions league", "serie a", "bundesliga", "ligue 1", "mls")
        "volleyball" -> listOf("volleyball", "college volleyball", "ncaa volleyball", "college sports", "ncaa sports")
        "wrestling" -> listOf("wwe", "aew", "wrestling", "raw", "smackdown", "nxt")
        "rugby" -> listOf("rugby")
        "afl" -> listOf("afl", "aussie rules")
        "cricket" -> listOf("cricket", "ipl")
        "darts" -> listOf("darts")
        "billiards" -> listOf("billiards", "snooker", "pool")
        else -> listOf("other sports", "others", "other")
    }

    /** Add-ons on the curated lists (searched deeply); others only get live channel lookups. */
    internal fun isListedProvider(addon: AddonManifest): Boolean {
        val identity = (addon.id + " " + addon.name).lowercase().filter(Char::isLetterOrDigit)
        return addon.id in expandedProviders || additionalProviders.any { it in identity } ||
            "stremverse" in identity
    }

    /**
     * True when the text names a different sport and not this league's (an MLB
     * replay that slipped into NFL because "Kansas City" matched).
     */
    internal fun namesOtherSport(label: String, league: SportsLeague): Boolean {
        if (namesSport(label, league)) return false
        val text = words(label)
        return SportsLeague.entries.any {
            it.catalogSport != league.catalogSport && it.catalogSport != "other" && if (
                it.catalogSport == "football" && league.catalogSport == "american_football"
            ) {
                // A bare "Football" list is ambiguous for NFL; only clear soccer words count.
                sportTerms(it).any { term -> term != "football" && " $term " in text }
            } else namesSport(label, it)
        }
    }

    internal fun namesSport(label: String, league: SportsLeague): Boolean {
        val text = words(label)
        // "football" alone is soccer; American football catalogs say so.
        if (league.catalogSport == "football" && (" american " in text || " nfl " in text || " college football " in text)) return false
        return sportTerms(league).any { " $it " in text }
    }

    /**
     * Value(s) to send for a required genre filter: "All" when offered, otherwise the
     * options naming this sport (Plavio-style per-sport lists), then a general sports one.
     * Empty means the catalog can't be asked for this sport.
     */
    internal fun genreValues(catalog: AddonCatalog, league: SportsLeague): List<String?> {
        val genre = catalog.extra.firstOrNull { it.isRequired && it.name == "genre" } ?: return listOf(null)
        val options = genre.options.orEmpty()
        options.firstOrNull { it.equals("all", ignoreCase = true) }?.let { return listOf(it) }
        val forSport = options.filter { namesSport(it, league) }.take(2)
        if (forSport.isNotEmpty()) return forSport
        return options.filter { Regex("sport|live|channel", RegexOption.IGNORE_CASE).containsMatchIn(it) }.take(1)
    }

    /**
     * CNCBridge exposes sport-specific extension catalogs whose IDs are not the
     * standard sports_* identifiers. Permit unmatched items only when the
     * catalog explicitly names the selected sport, never for generic live lists.
     */
    internal fun isCncBridgeScopedCatalog(addon: AddonManifest, catalog: AddonCatalog, league: SportsLeague): Boolean {
        val provider = (addon.id + " " + addon.name).lowercase().filter(Char::isLetterOrDigit)
        if ("cncbridge" !in provider && "cncverse" !in provider) return false
        val label = (catalog.id + " " + catalog.name).lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
        val terms = when (league) {
            SportsLeague.COLLEGE_FOOTBALL -> listOf("college football", "ncaa football", "ncaaf", "badgers")
            SportsLeague.NFL -> listOf("nfl", "pro football")
            SportsLeague.NBA -> listOf("nba", "basketball")
            SportsLeague.MLB -> listOf("mlb", "baseball")
            SportsLeague.NHL -> listOf("nhl", "hockey")
            SportsLeague.UFC -> listOf("ufc", "mma")
            else -> emptyList()
        }
        return terms.any { it in label }
    }

    private val additionalProviders = listOf(
        "nebula", "pencari", "penguplay", "tennis", "cncbridge", "cncverse", "plaviolive", "plavio",
        "ustv", "usatv", "ustvnow",
        // Flix-Streams: a movies/series add-on with Live TV and Live Events (sports) catalogs.
        "flixstreams", "flixstream",
    )
    // Any other add-on that looks like live TV / sports gets its live catalogs searched too.
    private val liveLabel = Regex(
        """sports?|live|\btv\b|channels?|events?|ppv|iptv|nfl|nba|mlb|nhl|ufc|football|basketball|baseball|hockey|soccer|cricket|tennis|golf|racing|boxing|mma""",
        RegexOption.IGNORE_CASE,
    )
    private val sportsLabel = Regex(
        """sports?|nfl|nba|mlb|nhl|ufc|redzone|football|basketball|baseball|hockey|ncaa|live.?tv|channels?|events?""",
        RegexOption.IGNORE_CASE,
    )
    private val eventTypes = setOf("sport", "sports", "tv", "channel", "livetv", "live-tv", "live_tv")
    private val replayCatalog = Regex(
        """(?:^|[^a-z])(?:replays?|highlights?|recaps?)(?:[^a-z]|$)""",
        RegexOption.IGNORE_CASE,
    )

    private fun additionalCatalogs(addon: AddonManifest, replays: Boolean): List<AddonCatalog> {
        val identity = (addon.id + " " + addon.name).lowercase().filter(Char::isLetterOrDigit)
        val known = additionalProviders.any { it in identity }
        val cnc = "cncbridge" in identity || "cncverse" in identity
        // Mixed add-ons (Flix-Streams) also carry regional / entertainment TV lists;
        // only their live sports, events and channel lists are relevant here.
        val mixed = "flixstream" in identity
        val liveAddon = liveLabel.containsMatchIn(addon.id + " " + addon.name)
        val catalogs = addon.catalogs.filter { catalog ->
            val label = "${catalog.id} ${catalog.name}"
            val typeOk = catalog.type in eventTypes ||
                // CNCBridge runs Cloudstream extensions that type live sports as movie/series.
                (cnc && catalog.type in setOf("movie", "series") && sportsLabel.containsMatchIn(label))
            typeOk &&
                replayCatalog.containsMatchIn(label) == replays &&
                (if (mixed) sportsLabel.containsMatchIn(label) else known || liveAddon || liveLabel.containsMatchIn(label)) &&
                addon.resources.any { it.name == "stream" && (it.types.isEmpty() || catalog.type in it.types) }
        }
        if (known) return catalogs
        // Unlisted add-ons are live TV / channel add-ons: live lists only (no replays),
        // capped so they can't slow the hub down or flood Replays with other sports.
        return if (replays) emptyList() else catalogs.take(6)
    }

}
