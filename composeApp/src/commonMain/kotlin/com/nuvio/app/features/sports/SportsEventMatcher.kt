package com.nuvio.app.features.sports

import com.nuvio.app.features.home.MetaPreview

/**
 * An add-on catalog entry is the source of truth for the playable ID.
 * Never substitute an ESPN event ID into an add-on stream endpoint.
 */
data class SportsCatalogMatch(
    val addonName: String,
    val item: MetaPreview,
    val score: Int,
    val kind: SportsContentKind
)

internal object SportsEventMatcher {
    private val noise = setOf("fc", "cf", "the", "vs", "v", "at", "live", "stream", "hd", "4k", "watch")
    private val tokenSeparator = Regex("[^\\p{L}\\p{N}]+")
    private val practice = Regex("""\b(?:fp|(?:free\s+)?practice\s*)([1-3])\b""", RegexOption.IGNORE_CASE)
    private val qualifying = Regex("""\b(?:qualifying|qual|shootout)\b""", RegexOption.IGNORE_CASE)

    private fun tokens(value: String): Set<String> =
        tokenSeparator.split(value.lowercase())
            .filterTo(mutableSetOf()) { it.length > 1 && it !in noise }

    private fun catalogSession(title: String, titleTokens: Set<String>): String? {
        val practiceNumber = practice.find(title)?.groupValues?.get(1)
        if (practiceNumber != null) return "fp$practiceNumber"
        if ("practice" in titleTokens) return null
        val isQualifying = qualifying.containsMatchIn(title)
        val isSprint = "sprint" in titleTokens
        return when {
            isSprint && isQualifying -> "sprintqual"
            isSprint -> "sprint"
            isQualifying -> "qual"
            else -> "race"
        }
    }

    private fun normalizedSession(session: String): String =
        when (val normalized = session.lowercase().filter(Char::isLetterOrDigit)) {
            "sprintshootout", "sprintqualifying", "sprintqual", "sq" -> "sprintqual"
            else -> normalized
        }

    private data class MatchEvent(
        val title: Set<String>,
        val sides: Pair<Set<String>, Set<String>>?,
        val session: String?,
        /** Each team: its nickname/abbreviation words, and all its words (for "A vs B" titles). */
        val teams: List<Team> = emptyList(),
    )

    internal data class Team(val nick: Set<String>, val all: Set<String>)

    private fun team(c: SportsCompetitor): Team {
        val words = tokenSeparator.split(c.name.lowercase()).filter { it.length > 1 && it !in noise }
        val nick = buildSet {
            words.lastOrNull()?.let(::add)
            c.abbreviation?.lowercase()?.takeIf { it.length >= 2 }?.let(::add)
        }
        return Team(nick, words.toSet() + nick)
    }

    /** Words that can sit next to team names in a title without naming another team. */
    private val titleNoise = setOf(
        "nfl", "nba", "wnba", "nhl", "mlb", "mls", "ncaa", "ncaaf", "ncaab", "ncaam", "ncaaw", "cfb", "cbb",
        "men", "mens", "women", "womens", "week", "game", "live", "hd", "fhd", "uhd", "4k", "en", "eng", "english",
        "us", "usa", "mnf", "tnf", "snf", "monday", "thursday", "sunday", "night", "football", "basketball",
        "hockey", "baseball", "college", "replay", "full", "highlights", "today", "tonight", "et", "pt", "ct", "pm", "am",
    )
    /** Words shared by many teams' names (cities, "state"…) — never enough on their own. */
    private val placeWords = setOf(
        "los", "angeles", "la", "new", "york", "ny", "city", "san", "st", "saint", "louis", "bay", "north", "south",
        "east", "west", "united", "fc", "sc", "club", "de", "the", "of",
    )

    private val matchupSplit = Regex("""\s+(?:vs\.?|v\.?|at)\s+|\s*@\s*""", RegexOption.IGNORE_CASE)
    private val leftCut = Regex(""".*[\]|:–]\s*|.*\s-\s""")
    private val rightCut = Regex("""\s*[\[(|:,–].*|\s-\s.*""")

    /** Does one side of an "A vs B" title name this team (and nobody else)? */
    private fun sideNames(side: String, team: Team): Boolean {
        val words = tokens(side).filter { it !in titleNoise && it.toIntOrNull() == null }.toSet()
        if (words.isEmpty()) return false
        // The nickname ("Los Angeles Clippers" for "LA Clippers")…
        if (words.any { it in team.nick }) return true
        // …or exactly the school/city ("Ole Miss", "Arizona"), not "Tampa Bay Lightning" for the Buccaneers.
        val place = team.all - team.nick
        return place.isNotEmpty() && place.all { it in words } && (words - team.all).isEmpty()
    }

    /**
     * For a title that's a matchup ("Florida Panthers vs Tampa Bay Lightning"): true when it's this
     * game, false when it's a different one, null when the title isn't a matchup.
     */
    internal fun matchupIsThisGame(title: String, teams: List<Team>): Boolean? {
        if (teams.size < 2) return null
        val parts = title.split(matchupSplit)
        if (parts.size != 2) return null
        val left = parts[0].replace(leftCut, "")
        val right = parts[1].replace(rightCut, "")
        val (a, b) = teams
        return (sideNames(left, a) && sideNames(right, b)) || (sideNames(left, b) && sideNames(right, a))
    }

    /** Looks like a matchup at all ("X vs Y"), whichever teams. */
    fun isMatchup(title: String): Boolean = title.split(matchupSplit).let { it.size == 2 && it.all { p -> p.isNotBlank() } }

    // A replay catalog can contain many titles and run against a full league schedule.
    // Prepare the schedule once and tokenize each catalog title once per result.
    class Prepared(events: List<SportsEvent>) {
        private val matches = events.map { event ->
            val sides = if (event.competitors.size >= 2) {
                val first = tokens(event.competitors[0].name)
                val second = tokens(event.competitors[1].name)
                (first - second) to (second - first)
            } else null
            MatchEvent(
                title = if (sides == null) tokens(event.catalogMatchTitle ?: event.title) else emptySet(),
                sides = sides,
                session = event.racingSession?.let(::normalizedSession),
                teams = if (event.competitors.size >= 2) event.competitors.take(2).map(::team) else emptyList(),
            )
        }
        private val hasRacingSessions = matches.any { it.session != null }

        fun score(catalogTitle: String): Int {
            if (matches.isEmpty()) return 0
            val title = tokens(catalogTitle)
            if (title.isEmpty()) return 0
            val session = if (hasRacingSessions) catalogSession(catalogTitle, title) else null
            return matches.maxOf { event ->
                when {
                    event.session != null && event.session != session -> 0
                    // "Florida Panthers vs Tampa Bay Lightning" is not Buccaneers vs Panthers.
                    matchupIsThisGame(catalogTitle, event.teams) == false -> 0
                    else -> scoreTitle(event, title)
                }
            }
        }
    }

    private fun scoreTitle(event: MatchEvent, title: Set<String>): Int {
        event.sides?.let { (first, second) ->
            val a = first.count { it in title }
            val b = second.count { it in title }
            if (a == 0 || b == 0) return 0
            // City words alone aren't a team: "Los Angeles FC vs St. Louis City" is not Chiefs at Rams.
            if (first.none { it in title && it !in placeWords } || second.none { it in title && it !in placeWords }) return 0
            return 50 + (a * 10) + (b * 10)
        }
        if (event.title.size < 2) return 0
        val overlap = event.title.count { it in title }
        return if (overlap >= 2 && overlap * 3 >= event.title.size * 2) 40 + overlap * 10 else 0
    }

    fun score(event: SportsEvent, catalogTitle: String): Int = Prepared(listOf(event)).score(catalogTitle)
}
