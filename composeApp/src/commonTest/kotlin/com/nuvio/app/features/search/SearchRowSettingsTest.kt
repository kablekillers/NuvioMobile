package com.nuvio.app.features.search

import com.nuvio.app.features.home.StoredSearchRowPreference
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchRowSettingsTest {
    private fun row(key: String, type: String = "movie") =
        SearchRowItem(key = key, title = key, addonName = "A", type = type, enabled = true, isMusic = SearchRowSettings.isMusicType(type))

    @Test
    fun musicStartsOffAndEverythingElseOn() {
        val rows = SearchRowSettings.order(listOf(row("movies"), row("sc", "music"), row("series", "series")), emptyMap())
        assertEquals(listOf("movies", "sc", "series"), rows.map { it.key })
        assertEquals(listOf(true, false, true), rows.map { it.enabled })
    }

    @Test
    fun savedOrderAndSwitchesWinAndNewRowsGoLast() {
        val prefs = mapOf(
            "series" to StoredSearchRowPreference("series", enabled = true, order = 0),
            "movies" to StoredSearchRowPreference("movies", enabled = false, order = 1),
            "sc" to StoredSearchRowPreference("sc", enabled = true, order = 2),
        )
        val rows = SearchRowSettings.order(listOf(row("movies"), row("new"), row("sc", "music"), row("series", "series")), prefs)
        assertEquals(listOf("series", "movies", "sc", "new"), rows.map { it.key })
        assertEquals(listOf(true, false, true, true), rows.map { it.enabled })
    }
}
