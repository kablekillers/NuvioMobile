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
