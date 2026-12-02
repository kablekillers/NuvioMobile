package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals

class LiveQualityTest {
    @Test
    fun readsAdvertisedHeight() {
        assertEquals(1080, advertisedHeight("ESPN (1080p) [Geo-blocked]"))
        assertEquals(2160, advertisedHeight("Fox Sports 4K"))
        assertEquals(720, advertisedHeight("TNT HD"))
        assertEquals(1080, advertisedHeight("NBC FHD"))
        assertEquals(0, advertisedHeight("Stream 3"))
        assertEquals(3_500_000.0, advertisedBitrate("HLS 3.5 Mbps"))
    }
}

class ForeignFeedTest {
    @Test
    fun spotsForeignFeeds() {
        kotlin.test.assertTrue(com.nuvio.app.features.sports.isForeignFeed("NBA TV (Canada)"))
        kotlin.test.assertTrue(com.nuvio.app.features.sports.isForeignFeed("NBA TV 🇲🇽"))
        kotlin.test.assertFalse(com.nuvio.app.features.sports.isForeignFeed("NBA TV 🇺🇸"))
        kotlin.test.assertFalse(com.nuvio.app.features.sports.isForeignFeed("US| NBA TV FHD"))
    }
}

class EmptySlotTest {
    @Test
    fun skipsEmptySlotsAndEspnPlus() {
        val terms = setOf("espn")
        val m = com.nuvio.app.features.sports.SportsChannelMatcher
        kotlin.test.assertFalse(m.matches("📺 - NO EVENT STREAMING - | 8K EXCLUSIVE | US: ESPN+ PPV 100", terms))
        kotlin.test.assertFalse(m.matches("US: ESPN+ 12", terms))
        kotlin.test.assertTrue(m.matches("US: ESPN HD", terms))
    }
}

class ProgramSlotTest {
    @Test
    fun skipsProgramSlots() {
        val m = com.nuvio.app.features.sports.SportsChannelMatcher
        kotlin.test.assertFalse(m.matches("US (ESPN+ 416) | NFL Network: The Insiders (2026-12-02 23:00:05)", setOf("nflnetwork")))
        kotlin.test.assertTrue(m.matches("USA | NFL NETWORK", setOf("nflnetwork")))
    }
}
