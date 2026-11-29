package com.nuvio.app.features.livetv

import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.streams.probeLiveLink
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

    val channels: List<KkCableChannel> = listOf(
        // Locals / broadcast networks
        ch("ABC", "Local", "ABC East", "ABC HD", "WABC"),
        ch("CBS", "Local", "CBS East", "CBS HD", "WCBS"),
        ch("NBC", "Local", "NBC East", "NBC HD", "WNBC"),
        ch("FOX", "Local", "FOX East", "FOX HD", "WNYW"),
        ch("PBS", "Local", "PBS HD", "WNET"),
        ch("The CW", "Local", "CW", "CW East", "WPIX"),
        ch("MyNetworkTV", "Local", "My Network TV", "MyNetwork", "MNT"),
        ch("ION Television", "Local", "ION", "ION TV"),
        ch("Telemundo", "Local", "Telemundo East"),
        ch("Univision", "Local", "Univision East"),
        // News
        ch("CNN", "News", "CNN USA", "CNN HD"),
        ch("HLN", "News", "Headline News", "CNN Headline News"),
        ch("Fox News", "News", "Fox News Channel", "FNC"),
        ch("MSNBC", "News", "MS NOW"),
        ch("CNBC", "News"),
        ch("Fox Business", "News", "Fox Business Network", "FBN"),
        ch("Bloomberg TV", "News", "Bloomberg", "Bloomberg Television"),
        ch("The Weather Channel", "News", "Weather Channel", "TWC"),
        ch("C-SPAN", "News", "CSPAN", "C SPAN"),
        ch("C-SPAN 2", "News", "CSPAN2", "C SPAN 2"),
        ch("ABC News Live", "News"),
        ch("CBS News", "News", "CBS News 24/7", "CBSN"),
        ch("NBC News NOW", "News", "NBC News"),
        // Sports
        ch("ESPN", "Sports", "ESPN HD", "ESPN USA"),
        ch("ESPN2", "Sports", "ESPN 2"),
        ch("ESPNU", "Sports", "ESPN U"),
        ch("ESPNews", "Sports", "ESPN News"),
        ch("FS1", "Sports", "Fox Sports 1", "FOX Sports 1"),
        ch("FS2", "Sports", "Fox Sports 2", "FOX Sports 2"),
        ch("NFL Network", "Sports", "NFL Net", "NFLN"),
        ch("NFL RedZone", "Sports", "RedZone", "NFL Red Zone"),
        ch("NBA TV", "Sports"),
        ch("MLB Network", "Sports", "MLB Net", "MLBN"),
        ch("NHL Network", "Sports"),
        ch("Golf Channel", "Sports", "Golf", "NBC Golf"),
        ch("Tennis Channel", "Sports"),
        ch("CBS Sports Network", "Sports", "CBSSN", "CBS Sports"),
        ch("Big Ten Network", "Sports", "BTN", "B1G Network"),
        ch("SEC Network", "Sports", "SECN"),
        ch("ACC Network", "Sports", "ACCN"),
        ch("beIN Sports", "Sports", "beIN Sports USA", "BeIN Sports 1"),
        // Entertainment
        ch("TBS", "Entertainment"),
        ch("TNT", "Entertainment", "TNT USA"),
        ch("USA Network", "Entertainment", "USA"),
        ch("FX", "Entertainment", "FX Network", "FX USA"),
        ch("FXX", "Entertainment"),
        ch("AMC", "Entertainment", "AMC USA"),
        ch("A&E", "Entertainment", "A and E", "AE", "A&E Network"),
        ch("Bravo", "Entertainment", "Bravo USA"),
        ch("E!", "Entertainment", "E! Entertainment", "E Entertainment", "E"),
        ch("Freeform", "Entertainment", "ABC Family"),
        ch("Lifetime", "Entertainment", "Lifetime USA"),
        ch("Hallmark Channel", "Entertainment", "Hallmark"),
        ch("Comedy Central", "Entertainment"),
        ch("Paramount Network", "Entertainment", "Spike", "Spike TV"),
        ch("Syfy", "Entertainment", "Sci Fi", "SyFy Channel"),
        ch("truTV", "Entertainment", "Tru TV"),
        ch("TV Land", "Entertainment", "TVLand"),
        ch("BET", "Entertainment", "Black Entertainment Television"),
        ch("OWN", "Entertainment", "Oprah Winfrey Network"),
        ch("Oxygen", "Entertainment", "Oxygen True Crime"),
        ch("WE tv", "Entertainment", "WEtv", "WE TV"),
        ch("GSN", "Entertainment", "Game Show Network"),
        ch("Reelz", "Entertainment", "ReelzChannel"),
        ch("Pop", "Entertainment", "Pop TV"),
        ch("Ovation", "Entertainment", "Ovation TV"),
        ch("INSP", "Entertainment"),
        ch("Cozi TV", "Entertainment", "Cozi"),
        ch("MeTV", "Entertainment", "Me TV"),
        // Lifestyle & documentary
        ch("Discovery Channel", "Lifestyle & Docs", "Discovery"),
        ch("TLC", "Lifestyle & Docs", "The Learning Channel"),
        ch("History", "Lifestyle & Docs", "History Channel", "The History Channel"),
        ch("National Geographic", "Lifestyle & Docs", "Nat Geo", "National Geographic Channel"),
        ch("Nat Geo Wild", "Lifestyle & Docs", "National Geographic Wild"),
        ch("Animal Planet", "Lifestyle & Docs"),
        ch("Science Channel", "Lifestyle & Docs", "Science"),
        ch("Investigation Discovery", "Lifestyle & Docs", "ID", "ID Investigation Discovery"),
        ch("Food Network", "Lifestyle & Docs", "Food"),
        ch("Cooking Channel", "Lifestyle & Docs"),
        ch("HGTV", "Lifestyle & Docs", "Home and Garden Television"),
        ch("Travel Channel", "Lifestyle & Docs", "Travel"),
        ch("DIY Network", "Lifestyle & Docs", "Magnolia Network", "DIY"),
        ch("Smithsonian Channel", "Lifestyle & Docs", "Smithsonian"),
        ch("Destination America", "Lifestyle & Docs"),
        ch("Motor Trend", "Lifestyle & Docs", "MotorTrend", "Velocity"),
        ch("Outdoor Channel", "Lifestyle & Docs"),
        ch("Sportsman Channel", "Lifestyle & Docs"),
        ch("RFD-TV", "Lifestyle & Docs", "RFD TV"),
        ch("QVC", "Lifestyle & Docs"),
        ch("HSN", "Lifestyle & Docs", "Home Shopping Network"),
        // Kids & family
        ch("Disney Channel", "Kids", "Disney"),
        ch("Disney Junior", "Kids", "Disney Jr"),
        ch("Disney XD", "Kids"),
        ch("Nickelodeon", "Kids", "Nick"),
        ch("Nick Jr.", "Kids", "Nick Jr", "Nick Junior"),
        ch("Nicktoons", "Kids", "Nick Toons"),
        ch("TeenNick", "Kids", "Teen Nick"),
        ch("Cartoon Network", "Kids", "CN", "Cartoon Network USA"),
        ch("Boomerang", "Kids"),
        ch("Universal Kids", "Kids", "Sprout"),
        ch("Discovery Family", "Kids", "Discovery Family Channel"),
        ch("PBS Kids", "Kids"),
        ch("BabyFirst", "Kids", "Baby First"),
        // Movies & premium
        ch("HBO", "Movies & Premium", "HBO East", "HBO HD"),
        ch("HBO 2", "Movies & Premium", "HBO2"),
        ch("HBO Signature", "Movies & Premium"),
        ch("HBO Family", "Movies & Premium"),
        ch("Cinemax", "Movies & Premium", "Cinemax East"),
        ch("Showtime", "Movies & Premium", "SHO", "Showtime East", "Paramount+ with Showtime"),
        ch("Showtime 2", "Movies & Premium", "SHO 2"),
        ch("Starz", "Movies & Premium", "Starz East"),
        ch("Starz Encore", "Movies & Premium", "Encore"),
        ch("MGM+", "Movies & Premium", "Epix", "MGM Plus", "MGMPlus"),
        ch("The Movie Channel", "Movies & Premium", "TMC"),
        ch("TCM", "Movies & Premium", "Turner Classic Movies"),
        ch("FXM", "Movies & Premium", "FX Movie Channel"),
        ch("IFC", "Movies & Premium", "Independent Film Channel"),
        ch("Sundance TV", "Movies & Premium", "SundanceTV", "Sundance"),
        ch("Hallmark Movies & Mysteries", "Movies & Premium", "Hallmark Movies and Mysteries", "HMM"),
        ch("Lifetime Movie Network", "Movies & Premium", "LMN", "Lifetime Movies"),
        ch("Sony Movie Channel", "Movies & Premium", "Sony Movies"),
        // Music
        ch("MTV", "Music", "MTV USA"),
        ch("MTV2", "Music", "MTV 2"),
        ch("VH1", "Music"),
        ch("CMT", "Music", "Country Music Television"),
        ch("BET Jams", "Music", "MTV Jams"),
        ch("Revolt", "Music", "Revolt TV"),
        ch("AXS TV", "Music", "AXS"),
        // Spanish
        ch("UniMás", "Spanish", "UniMas"),
        ch("Galavisión", "Spanish", "Galavision"),
        ch("ESPN Deportes", "Spanish"),
        ch("Fox Deportes", "Spanish"),
        ch("CNN en Español", "Spanish", "CNN en Espanol"),
    )

    private fun key(name: String): String =
        name.lowercase()
            .replace(Regex("""\[[^\]]*]|\([^)]*\)"""), " ")
            .replace(Regex("""^\s*(us|usa)\s*[|:-]\s*"""), " ")
            .replace(Regex("""\b(hd|fhd|uhd|sd|4k|east|1080p|720p)\b"""), " ")
            .replace(Regex("""\s+(usa|us)\s*$"""), " ")
            .replace("&", "and").replace("+", "plus")
            .replace(Regex("[^a-z0-9]"), "")

    private val byKey: Map<String, KkCableChannel> by lazy {
        buildMap {
            channels.forEach { c -> (listOf(c.name) + c.aliases).forEach { putIfAbsent(key(it), c) } }
        }
    }

    fun bySlug(slug: String): KkCableChannel? = channels.firstOrNull { it.slug == slug }

    /** The lineup channel a playlist or add-on name stands for, if any. */
    fun match(name: String): KkCableChannel? = byKey[key(name)]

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
                    val channel = match(name) ?: return@forEach
                    val flags = Regex("""\[([^\]]*)]""").findAll(name).joinToString(" ") { it.groupValues[1] }.lowercase()
                    out.getOrPut(channel.slug) { mutableListOf() } +=
                        IptvOrgLink(name, attr(inf, "tvg-id"), attr(inf, "tvg-logo"), line, headers.toMap(), flags)
                }
            }
        }
        // Best first: links that work everywhere and all day, then higher quality.
        return out.mapValues { (_, list) ->
            list.sortedWith(compareBy({ "geo-blocked" in it.flags }, { "not 24/7" in it.flags }, { quality(it.name) }))
        }
    }

    private fun quality(name: String): Int = when {
        "1080" in name -> 0
        "720" in name -> 1
        else -> 2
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
        return buildString {
            append("#EXTM3U x-tvg-url=\"").append(GUIDE_URL).append("\"\n")
            channels.forEach { c ->
                val best = links[c.slug]?.firstOrNull()
                val tvgId = links[c.slug]?.firstNotNullOfOrNull { it.tvgId } ?: (c.name.replace(Regex("[^A-Za-z0-9]"), "") + ".us")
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
        iptvLinks()[slug].orEmpty().take(3).forEach { link ->
            val alive = withTimeoutOrNull(5_000) { runCatching { probeLiveLink(link.url, link.headers) }.getOrNull() }
            if (alive != false) return KkResolvedStream(link.url, link.headers, "iptv-org")
        }
        val (stream, url) = KkLiveChannels.addonLinksMatching { match(it) == channel }.firstOrNull() ?: return null
        return KkResolvedStream(
            url,
            com.nuvio.app.features.player.sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request),
            stream.addonName,
        )
    }
}
