package com.nuvio.app.features.sports

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.livetv.KkChannelSource
import com.nuvio.app.features.livetv.KkLiveChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SportsHubSearchSourcesTest {
    private fun match(addon: String, id: String, name: String) =
        SportsCatalogMatch(addon, MetaPreview(id = id, type = "tv", name = name), 1, SportsContentKind.EVENT)

    @Test
    fun plavioLinksAreLeftOutAndLiveTvChannelsJoinSportsChannels() {
        val sports = listOf(
            SportsTvChannel("ESPN", listOf(match("Sports Streams", "s1", "ESPN"), match("PlavioHD", "p1", "ESPN"))),
            SportsTvChannel("FS1", listOf(match("Plavio", "p2", "FS1"))),
        )
        val liveTv = SportsHubSearch.liveTvChannels(
            listOf(
                KkLiveChannel("espn", "ESPN", "Sports", null, listOf(KkChannelSource("TvVoo", "tv", "t1", "ESPN HD"))),
                KkLiveChannel("cnn", "CNN", "News", null, listOf(KkChannelSource("TvVoo", "tv", "t2", "CNN"))),
                KkLiveChannel("fox", "FOX", "Local", null, listOf(KkChannelSource("Plavio", "tv", "p3", "FOX"))),
            ),
        )
        val espn = SportsHubSearch.channels("espn", sports + liveTv)
        assertEquals(1, espn.size)
        assertEquals(listOf("s1", "t1"), espn.single().sources.map { it.item.id })
        assertTrue(SportsHubSearch.channels("fs1", sports + liveTv).isEmpty())
        assertEquals(listOf("CNN"), SportsHubSearch.channels("cnn", sports + liveTv).map { it.name })
        assertTrue(SportsHubSearch.channels("fox", sports + liveTv).isEmpty())
    }

    @Test
    fun plavioOnlyEventsAreHidden() {
        val events = listOf(
            SportsLiveEvent("Packers vs Bears", "Football", listOf(match("Plavio", "p", "Packers vs Bears"))),
            SportsLiveEvent("Bucks vs Bulls", "Basketball", listOf(match("Plavio", "p2", "Bucks"), match("Nuvio Sports Live", "n", "Bucks vs Bulls"))),
        )
        assertTrue(SportsHubSearch.events("packers", events).isEmpty())
        assertEquals(listOf("n"), SportsHubSearch.events("bucks", events).single().sources.map { it.item.id })
    }
}
