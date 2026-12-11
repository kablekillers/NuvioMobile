package com.nuvio.app.features.sports.fantasy

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** What the backup Worker's GET /v1/yahoo/summary returns. */
data class YahooFantasySummary(
    val connected: Boolean,
    val reason: String? = null,
    val teams: List<YahooTeamRef> = emptyList(),
    val league: YahooLeague? = null,
    val myTeam: YahooTeamRef? = null,
    val matchup: YahooMatchup? = null,
    val roster: List<YahooRosterPlayer> = emptyList(),
    val standings: List<YahooStanding> = emptyList(),
)

data class YahooTeamRef(val teamKey: String, val name: String, val leagueName: String? = null, val logo: String? = null)

data class YahooLeague(val name: String, val week: Int?, val season: String?)

data class YahooMatchup(
    val week: Int?,
    val status: String,
    val isPlayoffs: Boolean,
    val me: YahooMatchupSide?,
    val opponent: YahooMatchupSide?,
) {
    val statusLabel: String get() = when (status) {
        "midevent" -> "Live"
        "postevent" -> "Final"
        else -> "Upcoming"
    }
}

data class YahooMatchupSide(
    val name: String,
    val logo: String?,
    val points: Double?,
    val projected: Double?,
    /** 0..1 as Yahoo sends it (a value over 1 is treated as a percent). */
    val winProbability: Double?,
)

data class YahooRosterPlayer(
    val name: String,
    val slot: String,
    val position: String?,
    val team: String?,
    val status: String?,
    val injury: String?,
    val bye: Int?,
    val points: Double?,
    val projected: Double?,
    val headshot: String?,
) {
    val isBench: Boolean get() = slot.uppercase() in BENCH_SLOTS

    companion object {
        val BENCH_SLOTS = setOf("BN", "IR", "IR+")
    }
}

data class YahooStanding(
    val rank: Int?,
    val name: String,
    val logo: String?,
    val wins: Int,
    val losses: Int,
    val ties: Int,
    val pointsFor: Double?,
    val mine: Boolean,
) {
    val record: String get() = if (ties > 0) "$wins-$losses-$ties" else "$wins-$losses"
}

object YahooFantasyParser {
    fun parse(json: JsonObject): YahooFantasySummary {
        val league = json.obj("league")?.let { YahooLeague(it.str("name") ?: "League", it.int("week"), it.str("season")) }
        return YahooFantasySummary(
            connected = json.bool("connected") ?: false,
            reason = json.str("reason"),
            teams = json.arr("teams").mapNotNull { team ->
                val key = team.str("team_key") ?: return@mapNotNull null
                YahooTeamRef(key, team.str("name") ?: "Team", team.str("league_name"))
            },
            league = league,
            myTeam = json.obj("my_team")?.let { YahooTeamRef(it.str("team_key").orEmpty(), it.str("name") ?: "My team", logo = it.str("logo")) },
            matchup = json.obj("matchup")?.let { m ->
                YahooMatchup(
                    week = m.int("week"),
                    status = m.str("status") ?: "preevent",
                    isPlayoffs = m.bool("is_playoffs") ?: false,
                    me = m.obj("me")?.side(),
                    opponent = m.obj("opponent")?.side(),
                )
            },
            roster = json.arr("roster").map { p ->
                YahooRosterPlayer(
                    name = p.str("name") ?: "Player",
                    slot = p.str("slot").orEmpty(),
                    position = p.str("position"),
                    team = p.str("team"),
                    status = p.str("status"),
                    injury = p.str("injury"),
                    bye = p.int("bye"),
                    points = p.dbl("points"),
                    projected = p.dbl("projected"),
                    headshot = p.str("headshot"),
                )
            },
            standings = json.arr("standings").map { s ->
                YahooStanding(
                    rank = s.int("rank"),
                    name = s.str("name") ?: "Team",
                    logo = s.str("logo"),
                    wins = s.int("wins") ?: 0,
                    losses = s.int("losses") ?: 0,
                    ties = s.int("ties") ?: 0,
                    pointsFor = s.dbl("points_for"),
                    mine = s.bool("mine") ?: false,
                )
            },
        )
    }

    private fun JsonObject.side() = YahooMatchupSide(
        name = str("name") ?: "Team",
        logo = str("logo"),
        points = dbl("points"),
        projected = dbl("projected"),
        winProbability = dbl("win_probability"),
    )

    private fun JsonObject.prim(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
    private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    private fun JsonObject.int(key: String): Int? = prim(key)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }
    private fun JsonObject.dbl(key: String): Double? = prim(key)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
    private fun JsonObject.bool(key: String): Boolean? = prim(key)?.let { it.booleanOrNull ?: it.contentOrNull?.let { c -> c == "1" || c.equals("true", true) } }
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
}

/** "123.4" style points; a dash when unknown. */
fun Double?.fantasyPoints(): String = this?.let { (kotlin.math.round(it * 100) / 100.0).toString() } ?: "–"

/** 0.62 or 62 -> "62%". */
fun Double?.winChance(): String? = this?.let { v -> "${kotlin.math.round(if (v <= 1.0) v * 100 else v).toInt()}%" }
