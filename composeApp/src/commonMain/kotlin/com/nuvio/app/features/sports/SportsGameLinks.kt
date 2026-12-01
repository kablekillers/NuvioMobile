package com.nuvio.app.features.sports

import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.ManagedAddon

/**
 * Sports add-on links for a game shown somewhere else in the app (Live TV's sports pages):
 * the same search, order and add-ons as the Sports Hub game page.
 */
object SportsGameLinks {
    /** The Sports Hub league for an ESPN path ("football/nfl"). */
    fun leagueFor(espnPath: String): SportsLeague? =
        SportsLeague.entries.firstOrNull { it.scoreboardPath == espnPath }

    /** The Sports Hub game for an ESPN game (league path + ESPN id), from today's board. */
    suspend fun eventFor(espnPath: String, espnId: String): SportsEvent? {
        val league = leagueFor(espnPath) ?: return null
        val board = runCatching { SportsEventRepository.shared.scoreboard(league).events }.getOrDefault(emptyList())
        return board.firstOrNull { it.id == "${league.name}:$espnId" || it.id.substringAfterLast(':') == espnId }
    }

    private fun addons(): List<ManagedAddon> =
        AddonRepository.uiState.value.addons.filter { it.isActive && !SportsAddonPriority.excludedFromHub(it) }

    /** Links for the game, best first; [onPartial] gets them as each add-on answers. */
    suspend fun links(event: SportsEvent, onPartial: ((List<SportsCatalogMatch>) -> Unit)? = null): List<SportsCatalogMatch> {
        val replays = event.status == SportsEventStatus.FINAL
        fun shape(found: List<SportsCatalogMatch>) = rememberedFirst(found.filter { it.score > 0 })
            .sortedBy { if (replays && it.kind != SportsContentKind.REPLAY) 1 else 0 }
        val found = SportsAddonDiscovery.find(event.league, listOf(event), addons(), replays) { partial ->
            onPartial?.invoke(shape(partial))
        }
        return shape(found)
    }
}
