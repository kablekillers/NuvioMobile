package com.nuvio.app.features.sports.fantasy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YahooFantasyParserTest {
    private fun parse(text: String) = YahooFantasyParser.parse(Json.parseToJsonElement(text).jsonObject)

    @Test
    fun readsAConnectedSummary() {
        val s = parse(
            """
            {"connected":true,
             "teams":[{"team_key":"449.l.1.t.3","name":"Kable Kings","league_name":"Work League"},
                      {"team_key":"449.l.2.t.7","name":"Second Squad","league_name":"Family"}],
             "league":{"name":"Work League","week":14,"season":"2026"},
             "my_team":{"team_key":"449.l.1.t.3","name":"Kable Kings","logo":"https://x/logo.png"},
             "matchup":{"week":14,"status":"midevent","is_playoffs":true,
               "me":{"name":"Kable Kings","logo":null,"points":88.4,"projected":121.2,"win_probability":0.63},
               "opponent":{"name":"Rivals","points":"75.1","projected":110,"win_probability":0.37}},
             "roster":[{"name":"QB One","slot":"QB","position":"QB","team":"GB","status":"Q","injury":"Ankle","bye":14,"points":20.5,"projected":18},
                       {"name":"Bench Guy","slot":"BN","position":"WR","team":"MIN","bye":6,"points":0},
                       {"name":"Hurt Guy","slot":"IR+","position":"RB","team":"DET","status":"O"}],
             "standings":[{"rank":1,"name":"Kable Kings","wins":10,"losses":3,"ties":0,"points_for":1500.2,"mine":true},
                          {"rank":2,"name":"Rivals","wins":9,"losses":3,"ties":1}]}
            """,
        )
        assertTrue(s.connected)
        assertEquals(2, s.teams.size)
        assertEquals(14, s.league?.week)
        assertEquals("Live", s.matchup?.statusLabel)
        assertTrue(s.matchup!!.isPlayoffs)
        assertEquals(75.1, s.matchup.opponent?.points)
        assertNull(s.matchup.me?.logo)
        assertEquals("63%", s.matchup.me?.winProbability.winChance())
        assertEquals(listOf(false, true, true), s.roster.map { it.isBench })
        assertEquals("10-3", s.standings[0].record)
        assertEquals("9-3-1", s.standings[1].record)
        assertTrue(s.standings[0].mine && !s.standings[1].mine)
    }

    @Test
    fun notConnectedKeepsTheReason() {
        val s = parse("""{"connected":false,"reason":"Yahoo sign-in expired. Connect again."}""")
        assertFalse(s.connected)
        assertEquals("Yahoo sign-in expired. Connect again.", s.reason)
        assertTrue(s.roster.isEmpty())
    }

    @Test
    fun statusLabels() {
        fun label(status: String) = YahooMatchup(1, status, false, null, null).statusLabel
        assertEquals("Upcoming", label("preevent"))
        assertEquals("Live", label("midevent"))
        assertEquals("Final", label("postevent"))
    }
}
