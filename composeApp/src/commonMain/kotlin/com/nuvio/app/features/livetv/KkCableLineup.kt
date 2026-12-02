package com.nuvio.app.features.livetv

import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** One channel of the Kable Killers lineup (a classic cable package). */
data class KkCableChannel(
    val number: Int,
    val name: String,
    val group: String,
    /** Other names the same channel goes by in playlists and add-ons. */
    val aliases: List<String> = emptyList(),
) {
    val slug: String get() = "cable-" + name.lowercase().replace("+", "plus").replace("&", "and").replace(Regex("[^a-z0-9]+"), "-").trim('-')
}

/** A channel's link from the iptv-org USA list. */
data class IptvOrgLink(val name: String, val tvgId: String?, val logo: String?, val url: String, val headers: Map<String, String>, val flags: String)

/**
 * Live TV as a cable lineup from about ten years ago, instead of thousands of channels: the
 * locals, news, sports, the big entertainment and kids networks, and the premium movie channels.
 * Each channel plays its iptv-org link first; when there isn't one (or it fails), the
 * Kable Killers add-ons' links for that channel are used.
 */
object KkCableLineup {
    const val PLAYLIST_PATH = "/kk/cable.m3u"
    const val PLAYLIST_URL = "${KkLiveChannels.BASE}/cable.m3u"
    const val PLAYLIST_NAME = "Kable Killers Cable"
    /** TV guide (XMLTV) for US cable channels, from the epgshare01 community project. */
    const val GUIDE_URL = "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz"
    const val GUIDE_NAME = "US TV Guide"
    private const val IPTV_ORG_US = "https://iptv-org.github.io/iptv/countries/us.m3u"

    private var n = 0
    private fun ch(name: String, group: String, vararg aliases: String) = KkCableChannel(++n, name, group, aliases.toList())

    /** The same lineup as the Kable Killers TV app (about 150 classic cable channels). */
    val channels: List<KkCableChannel> = listOf(
        // Local networks
        ch("ABC", "Local", "ABC East", "ABC West"),
        ch("CBS", "Local", "CBS East", "CBS West"),
        ch("NBC", "Local", "NBC East", "NBC West"),
        ch("FOX", "Local", "FOX East", "FOX West", "FOX Network"),
        ch("PBS", "Local"),
        ch("The CW", "Local", "CW"),
        ch("MyNetworkTV", "Local", "MyNetwork TV", "My Network TV", "MNTV"),
        ch("ION Television", "Local", "ION", "ION TV"),
        ch("MeTV", "Local", "Me TV"),
        // Sports
        ch("ESPN", "Sports"),
        ch("ESPN2", "Sports", "ESPN 2"),
        ch("ESPNU", "Sports", "ESPN U"),
        ch("ESPNews", "Sports", "ESPN News"),
        ch("FS1", "Sports", "Fox Sports 1"),
        ch("FS2", "Sports", "Fox Sports 2"),
        ch("NFL Network", "Sports", "NFL Net"),
        ch("NFL RedZone", "Sports", "RedZone", "NFL Red Zone"),
        ch("NBA TV", "Sports"),
        ch("MLB Network", "Sports", "MLB Net"),
        ch("NHL Network", "Sports", "NHL Net"),
        ch("Golf Channel", "Sports", "Golf"),
        ch("Tennis Channel", "Sports", "Tennis"),
        ch("CBS Sports Network", "Sports", "CBS Sports", "CBSSN"),
        ch("SEC Network", "Sports", "SECN"),
        ch("Big Ten Network", "Sports", "BTN", "Big Ten"),
        ch("ACC Network", "Sports", "ACCN"),
        ch("Pac-12 Network", "Sports", "Pac 12 Network", "Pac-12", "Pac12"),
        ch("Longhorn Network", "Sports", "LHN"),
        ch("beIN Sports", "Sports", "beIN Sports USA", "beIN"),
        ch("Outdoor Channel", "Sports", "The Outdoor Channel"),
        ch("Sportsman Channel", "Sports", "The Sportsman Channel"),
        ch("ESPN Classic", "Sports"),
        // News
        ch("CNN", "News", "CNN USA"),
        ch("HLN", "News", "Headline News"),
        ch("Fox News", "News", "Fox News Channel", "FNC"),
        ch("MSNBC", "News", "MS NOW"),
        ch("CNBC", "News"),
        ch("Fox Business", "News", "Fox Business Network", "FBN"),
        ch("Bloomberg", "News", "Bloomberg TV", "Bloomberg Television"),
        ch("The Weather Channel", "News", "Weather Channel", "TWC"),
        ch("C-SPAN", "News", "CSPAN", "C-SPAN 1"),
        ch("C-SPAN2", "News", "CSPAN2", "C-SPAN 2"),
        ch("NewsNation", "News", "WGN America", "WGN"),
        ch("Newsmax", "News", "Newsmax TV"),
        ch("BBC World News", "News", "BBC News"),
        // Entertainment
        ch("TBS", "Entertainment"),
        ch("TNT", "Entertainment"),
        ch("USA Network", "Entertainment", "USA"),
        ch("FX", "Entertainment"),
        ch("FXX", "Entertainment"),
        ch("AMC", "Entertainment"),
        ch("A&E", "Entertainment", "A and E", "AE", "A&E Network"),
        ch("Bravo", "Entertainment"),
        ch("E!", "Entertainment", "E Entertainment", "E! Entertainment", "E! East"),
        ch("Syfy", "Entertainment", "Sci Fi"),
        ch("Comedy Central", "Entertainment"),
        ch("Paramount Network", "Entertainment", "Spike", "Spike TV"),
        ch("TLC", "Entertainment"),
        ch("Discovery Channel", "Entertainment", "Discovery"),
        ch("History", "Entertainment", "History Channel"),
        ch("Lifetime", "Entertainment"),
        ch("Hallmark Channel", "Entertainment", "Hallmark"),
        ch("Food Network", "Entertainment", "Food"),
        ch("HGTV", "Entertainment"),
        ch("Travel Channel", "Entertainment", "Travel"),
        ch("Animal Planet", "Entertainment"),
        ch("National Geographic", "Entertainment", "Nat Geo", "National Geographic Channel"),
        ch("truTV", "Entertainment", "Tru TV"),
        ch("Freeform", "Entertainment", "ABC Family"),
        ch("Investigation Discovery", "Entertainment", "ID", "Investigation Discovery ID"),
        ch("OWN", "Entertainment", "Oprah Winfrey Network"),
        ch("Oxygen", "Entertainment", "Oxygen True Crime"),
        ch("WE tv", "Entertainment", "WE"),
        ch("TV Land", "Entertainment"),
        ch("Game Show Network", "Entertainment", "GSN"),
        ch("Science Channel", "Entertainment", "Science"),
        ch("Sundance TV", "Entertainment", "SundanceTV", "Sundance"),
        ch("IFC", "Entertainment"),
        ch("BBC America", "Entertainment", "BBCA"),
        ch("Nat Geo Wild", "Entertainment", "National Geographic Wild"),
        ch("Destination America", "Entertainment"),
        ch("Discovery Life", "Entertainment", "Discovery Life Channel"),
        ch("American Heroes Channel", "Entertainment", "AHC"),
        ch("Military History Channel", "Entertainment", "Military History"),
        ch("Crime & Investigation", "Entertainment", "Crime and Investigation", "Crime + Investigation"),
        ch("Smithsonian Channel", "Entertainment", "Smithsonian"),
        ch("Motor Trend", "Entertainment", "MotorTrend", "Velocity"),
        ch("Cooking Channel", "Entertainment", "Cooking"),
        ch("DIY Network", "Entertainment", "DIY", "Magnolia Network"),
        ch("FYI", "Entertainment", "FYI Channel"),
        ch("Viceland", "Entertainment", "Vice", "VICE TV", "H2"),
        ch("Reelz", "Entertainment", "ReelzChannel"),
        ch("Pop TV", "Entertainment", "POP"),
        ch("Logo", "Entertainment", "Logo TV"),
        ch("Ovation", "Entertainment", "Ovation TV"),
        ch("UP TV", "Entertainment", "UPtv"),
        ch("INSP", "Entertainment"),
        ch("Great American Country", "Entertainment", "GAC", "GAC Family"),
        ch("Hallmark Drama", "Entertainment", "Hallmark Family"),
        ch("Esquire Network", "Entertainment", "Esquire"),
        ch("QVC", "Entertainment"),
        ch("HSN", "Entertainment", "Home Shopping Network"),
        ch("TBN", "Entertainment", "Trinity Broadcasting Network"),
        ch("EWTN", "Entertainment"),
        // Movies
        ch("HBO", "Movies", "HBO East"),
        ch("Cinemax", "Movies", "Cinemax East"),
        ch("Showtime", "Movies", "Showtime East", "SHO"),
        ch("Starz", "Movies", "Starz East"),
        ch("TCM", "Movies", "Turner Classic Movies"),
        ch("FXM", "Movies", "FX Movie Channel"),
        ch("Hallmark Movies & Mysteries", "Movies", "Hallmark Movies and Mysteries", "HMM", "Hallmark Mystery"),
        ch("Lifetime Movies", "Movies", "LMN", "Lifetime Movie Network"),
        ch("HBO 2", "Movies", "HBO2", "HBO2 East"),
        ch("HBO Family", "Movies", "HBO Family East"),
        ch("HBO Signature", "Movies"),
        ch("HBO Comedy", "Movies"),
        ch("HBO Zone", "Movies"),
        ch("MoreMax", "Movies", "Cinemax MoreMax", "More Max"),
        ch("ActionMax", "Movies", "Cinemax ActionMax", "Action Max"),
        ch("Showtime 2", "Movies", "SHO2", "Showtime2"),
        ch("Showtime Showcase", "Movies", "SHO Showcase"),
        ch("Showtime Extreme", "Movies", "SHO Extreme"),
        ch("The Movie Channel", "Movies", "TMC", "Movie Channel"),
        ch("Flix", "Movies"),
        ch("Starz Encore", "Movies", "Encore"),
        ch("Starz Edge", "Movies"),
        ch("Starz Cinema", "Movies"),
        ch("Epix", "Movies", "MGM+", "MGM Plus", "EPIX HD"),
        ch("Sony Movie Channel", "Movies", "Sony Movies"),
        // Kids
        ch("Disney Channel", "Kids", "Disney", "Disney East"),
        ch("Disney Junior", "Kids", "Disney Jr"),
        ch("Disney XD", "Kids"),
        ch("Nickelodeon", "Kids", "Nick", "Nickelodeon East"),
        ch("Nick Jr.", "Kids", "Nick Jr", "Nick Junior"),
        ch("Nicktoons", "Kids"),
        ch("Cartoon Network", "Kids", "Cartoon Network East"),
        ch("Boomerang", "Kids"),
        ch("Discovery Family", "Kids"),
        ch("TeenNick", "Kids", "Teen Nick"),
        ch("Universal Kids", "Kids", "Sprout"),
        ch("Nick at Nite", "Kids", "Nick at Nite East"),
        // Music
        ch("MTV", "Music", "MTV East", "MTV Music Television"),
        ch("MTV2", "Music", "MTV 2", "MTV2 Music Television"),
        ch("VH1", "Music"),
        ch("CMT", "Music", "Country Music Television"),
        ch("BET", "Music", "Black Entertainment Television"),
        ch("MTV Classic", "Music", "VH1 Classic"),
        ch("MTV Live", "Music", "Palladia", "MTVLIVE"),
        ch("CMT Music", "Music"),
        ch("BET Her", "Music", "Centric"),
        ch("Fuse", "Music"),
        ch("Revolt", "Music", "Revolt TV"),
        ch("AXS TV", "Music", "AXS"),
    )

    private fun kkKey(name: String) = name.lowercase().replace("&", "and").replace("+", "plus").replace(Regex("[^a-z0-9]+"), "")

    private val byKey: Map<String, KkCableChannel> by lazy {
        buildMap { channels.forEach { c -> (c.aliases + c.name).forEach { putIfAbsent(kkKey(it), c) } } }
    }
    private val suffixes = listOf("east", "west", "usa", "us", "hd", "channel", "network", "tv", "eastern", "pacific")
    /** Local affiliates ("ABC 7 New York", "NBC (WNBC)") count as the network; "CBS Sports" etc. don't. */
    private val localNetwork = Regex(
        """^\s*(abc|cbs|nbc|fox|pbs|cw)\b(?!\s*(news|sports?|business|kids|life|soul|weather|deportes|family|movies?|universo|soccer|nation|now|plus|español|espanol|latino|world|international|comedy|classics?|reality|music|crime|go\b|xtra|extra|drama|action|docs?|stream|sci|entertainment|cinema|channel|true|heroes|kids|nature|food|living|signature|bet|max|one\b))""",
        RegexOption.IGNORE_CASE,
    )
    /** "(1080p)", "(United States)", "[Geo-blocked]", "[Not 24/7]". */
    private val bracketed = Regex("""\s*\([^)]*\)|\s*\[[^\]]*\]""")

    fun bySlug(slug: String): KkCableChannel? = channels.firstOrNull { it.slug == slug }

    /** The lineup channel a playlist or add-on name stands for, if any (same rules as the TV app). */
    fun match(name: String): KkCableChannel? {
        val clean = name.replace(bracketed, "").replace(Regex("""^\s*(us|usa)\s*[|:]\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ").trim()
        if (clean.isEmpty()) return null
        return matchClean(clean) ?: matchClean(clean.removePrefix("The ").removePrefix("the "))
    }

    private fun matchClean(name: String): KkCableChannel? {
        var key = kkKey(name)
        byKey[key]?.let { return it }
        repeat(3) {
            val suffix = suffixes.firstOrNull { key.endsWith(it) && key.length > it.length + 1 } ?: return@repeat
            key = key.removeSuffix(suffix)
            byKey[key]?.let { return it }
        }
        localNetwork.find(name)?.let { m -> return byKey[kkKey(m.groupValues[1])] }
        return null
    }

    // ---- Exact TV guide channel per lineup channel (as in the TV app) ----

    private const val GUIDE_IDS_URL = "https://epgshare01.online/epgshare01/epg_ripper_US2.txt"
    private var guideIds: Pair<Long, Map<String, String>>? = null
    var saveGuideIds: ((String) -> Unit)? = null
    var loadGuideIds: (() -> String?)? = null
    private val idPattern = Regex("""[A-Za-z0-9][^\s,;"]*\.us2""")
    private val networkFeed = Regex("""^(abc|cbs|nbc|fox|pbs|cw)\b(?!.*\b(news|sports?|business)\b).*\b(national|east)\b""", RegexOption.IGNORE_CASE)
    private val skipFeed = Regex("""espa[nñ]ol|deportes|latino|latin\b|musica|\bfamilia\b|international""", RegexOption.IGNORE_CASE)

    /** Lineup channel slug → its guide channel id: the national / East / HD feed, never Pacific or Spanish. */
    internal fun pickGuideIds(lines: List<String>): Map<String, String> {
        val best = HashMap<String, Pair<Int, String>>()
        lines.forEach { line ->
            val id = idPattern.find(line.trim())?.value ?: return@forEach
            val base = id.removeSuffix(".us2")
            if (skipFeed.containsMatchIn(base)) return@forEach
            val words = base.replace(Regex("""\([^)]*\)"""), " ").replace(Regex("""[._:\-]+"""), " ").replace(Regex("""\s+"""), " ").trim()
            if (words.isEmpty()) return@forEach
            val core = networkFeed.find(words)?.let { matchClean(it.groupValues[1]) }
                ?: matchClean(words)
                ?: matchClean(words.removePrefix("The ").removePrefix("the "))
                ?: sameBothWays(words)
                ?: return@forEach
            val score = guideScore(base, words, core)
            val cur = best[core.slug]
            if (cur == null || score < cur.first) best[core.slug] = score to id
        }
        return best.mapValues { it.value.second }
    }

    private fun sameBothWays(words: String): KkCableChannel? {
        val first = words.substringBefore(' ')
        val rest = words.substringAfter(' ', "")
        if (rest.isEmpty()) return null
        val a = matchClean(first) ?: return null
        return a.takeIf { matchClean(rest) === it }
    }

    private fun guideScore(base: String, words: String, core: KkCableChannel): Int {
        val lower = base.lowercase()
        val spaced = lower.replace('.', ' ')
        var score = 0
        if ("pacific" in lower || Regex("""\bwest\b""").containsMatchIn(spaced)) score += 50
        if (Regex("""alternate|outer|4k""").containsMatchIn(spaced)) score += 30
        if (Regex("""\bsd\b""").containsMatchIn(spaced)) score += 10
        val keys = (core.aliases + core.name).map(::kkKey).toSet()
        if (core.group == "Local") {
            if ("national" in lower || "east" in lower) score -= 5 else score += 20
            if ("live.stream" in lower || "(live" in lower) score += 10
        } else if (kkKey(words) !in keys) {
            val stripped = kkKey(words.replace(Regex("""\b(HD|East|Channel|Network|TV)\b""", RegexOption.IGNORE_CASE), ""))
            if (stripped !in keys) score += 5
        }
        if (Regex("""\bhd\b""").containsMatchIn(spaced)) score -= 1
        return score
    }

    /** The guide ids (downloaded every 3 days, kept for offline starts). */
    suspend fun guideIds(): Map<String, String> = withContext(Dispatchers.Default) {
        guideIds?.takeIf { now() - it.first < 3L * 24 * 60 * 60_000L && it.second.isNotEmpty() }?.let { return@withContext it.second }
        val text = runCatching {
            withTimeoutOrNull(20_000) {
                httpRequestRaw("GET", GUIDE_IDS_URL, emptyMap(), "", maxResponseBodyBytes = 8 * 1024 * 1024)
            }?.takeIf { it.status in 200..299 }?.body
        }.getOrNull()?.takeIf { ".us2" in it }
        if (text != null) runCatching { saveGuideIds?.invoke(text) }
        val source = text ?: runCatching { loadGuideIds?.invoke() }.getOrNull()
        val map = source?.let { pickGuideIds(it.lines()) }.orEmpty()
        if (map.isNotEmpty()) guideIds = (if (text != null) now() else 0L) to map
        map
    }

    // ---- iptv-org USA links ----

    private val lock = Mutex()
    private var iptv: Pair<Long, Map<String, List<IptvOrgLink>>>? = null
    private fun now() = kotlin.time.Clock.System.now().toEpochMilliseconds()
    var saveIptv: ((String) -> Unit)? = null
    var loadIptv: (() -> String?)? = null

    private fun attr(line: String, name: String): String? =
        Regex("""$name="([^"]*)"""").find(line)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    private fun parse(m3u: String): Map<String, List<IptvOrgLink>> {
        val out = HashMap<String, MutableList<IptvOrgLink>>()
        var info: String? = null
        val headers = HashMap<String, String>()
        m3u.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF", true) -> { info = line; headers.clear() }
                line.startsWith("#EXTVLCOPT:", true) -> {
                    val opt = line.substringAfter(':')
                    val value = opt.substringAfter('=', "").trim()
                    when (opt.substringBefore('=').trim().lowercase()) {
                        "http-referrer" -> headers["Referer"] = value
                        "http-user-agent" -> headers["User-Agent"] = value
                        "http-origin" -> headers["Origin"] = value
                    }
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    val inf = info ?: return@forEach
                    info = null
                    val name = inf.substringAfterLast(',').trim()
                    if (!line.startsWith("http", ignoreCase = true)) return@forEach
                    val channel = match(name) ?: return@forEach
                    val flags = Regex("""\[([^\]]*)]""").findAll(name).joinToString(" ") { it.groupValues[1] }.lowercase()
                    out.getOrPut(channel.slug) { mutableListOf() } +=
                        IptvOrgLink(name, attr(inf, "tvg-id"), attr(inf, "tvg-logo"), line, headers.toMap(), flags)
                }
            }
        }
        // Best first: links that work everywhere and all day, then higher quality.
        return out.mapValues { (slug, list) -> list.sortedBy { order(it, slug) }.distinctBy { it.url } }
    }

    /** Lower is better: always on, not geo-blocked, East, the national feed, then picture quality. */
    private fun order(link: IptvOrgLink, slug: String): Int {
        val lower = link.name.lowercase()
        var order = 0
        if ("geo-blocked" in lower) order += 40
        if ("not 24/7" in lower) order += 20
        if (Regex("""\bwest\b""").containsMatchIn(lower)) order += 5
        val core = bySlug(slug)
        if (core != null && core.group == "Local" &&
            kkKey(link.name.replace(bracketed, "").trim()) !in (core.aliases + core.name).map(::kkKey)
        ) order += 10
        order += when { "1080p" in lower -> 0; "720p" in lower -> 1; else -> 2 }
        return order
    }

    /** The iptv-org links for the lineup (downloaded every 6 hours, kept for offline starts). */
    suspend fun iptvLinks(): Map<String, List<IptvOrgLink>> = withContext(Dispatchers.Default) {
        lock.withLock {
            iptv?.takeIf { now() - it.first < 6 * 60 * 60_000L }?.let { return@withContext it.second }
            val text = runCatching {
                withTimeoutOrNull(20_000) {
                    httpRequestRaw("GET", IPTV_ORG_US, emptyMap(), "", maxResponseBodyBytes = 16 * 1024 * 1024)
                }?.takeIf { it.status in 200..299 }?.body
            }.getOrNull()?.takeIf { "#EXTINF" in it }
            if (text != null) runCatching { saveIptv?.invoke(text) }
            val source = text ?: runCatching { loadIptv?.invoke() }.getOrNull()
            val parsed = source?.let(::parse).orEmpty()
            if (parsed.isNotEmpty()) iptv = (if (text != null) now() else 0L) to parsed
            parsed
        }
    }

    /** The playlist the Live TV page reads: the lineup in channel-number order, with the guide. */
    suspend fun playlist(): String {
        val links = iptvLinks()
        val ids = runCatching { guideIds() }.getOrDefault(emptyMap())
        return buildString {
            append("#EXTM3U x-tvg-url=\"").append(GUIDE_URL).append("\"\n")
            channels.forEach { c ->
                val best = links[c.slug]?.firstOrNull()
                // The guide's own id for this channel, so the guide always matches the right feed.
                val tvgId = ids[c.slug] ?: links[c.slug]?.firstNotNullOfOrNull { it.tvgId } ?: (c.name.replace(Regex("[^A-Za-z0-9]"), "") + ".us")
                append("#EXTINF:-1 tvg-chno=\"").append(c.number).append('"')
                append(" tvg-id=\"").append(tvgId).append('"')
                append(" tvg-name=\"").append(c.name).append('"')
                (best?.logo ?: links[c.slug]?.firstNotNullOfOrNull { it.logo })?.let { append(" tvg-logo=\"").append(it).append('"') }
                append(" group-title=\"").append(c.group).append("\",").append(c.name).append('\n')
                append(KkLiveChannels.channelUrl(c.slug)).append('\n')
            }
        }
    }

    /**
     * A working link for a lineup channel: its iptv-org links first (quick check each), then the
     * add-ons' links for the same channel.
     */
    suspend fun resolve(slug: String): KkResolvedStream? {
        val channel = bySlug(slug) ?: return null
        val iptv = iptvLinks()[slug].orEmpty()
        if (iptv.isNotEmpty()) {
            // Tested six at a time, best quality first; the first that really plays wins.
            val pick = com.nuvio.app.features.streams.LiveLinkChecker.firstWorking(
                iptv.map { it.url to it.headers },
                iptv.map { it.name + " " + it.flags },
            )
            if (pick != null) iptv[pick].let { return KkResolvedStream(it.url, it.headers, "iptv-org") }
        }
        // Then the add-ons' links for the same channel, tested the same way (⚡ / best quality first).
        val addonLinks = KkLiveChannels.addonLinksMatching { match(it) == channel }
        if (addonLinks.isEmpty()) return null
        val resolved = addonLinks.map { (stream, url) ->
            KkResolvedStream(url, com.nuvio.app.features.player.sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request), stream.addonName)
        }
        val pick = com.nuvio.app.features.streams.LiveLinkChecker.firstWorking(
            resolved.map { it.url to it.headers },
            addonLinks.map { (stream, _) -> listOfNotNull(stream.name, stream.title, stream.description).joinToString(" ") },
        )
        return resolved.getOrNull(pick ?: 0) ?: resolved.first()
    }
}
