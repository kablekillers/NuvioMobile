package com.nuvio.app.features.search

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.StoredSearchRowPreference

/** One add-on list that Search can show as a row. */
data class SearchRowItem(
    val key: String,
    val title: String,
    val addonName: String,
    val type: String,
    val enabled: Boolean,
    val isMusic: Boolean,
)

/**
 * Search rows, set up like the home catalog rows: drag to reorder, switch each one on or off.
 * Saved with the home row settings, so it syncs the same way (created profiles follow Profile 1).
 * Music lists start switched off (they belong to the Music section's own search).
 */
object SearchRowSettings {
    /** Music lists (SoundCloud, Audius, concerts…) are off unless switched on here. */
    private val musicCatalogTypes = setOf("music", "audio", "song", "songs", "album", "albums", "artist", "artists", "podcast", "podcasts", "radio")

    internal fun isMusicType(type: String) = type.trim().lowercase() in musicCatalogTypes

    fun keyOf(manifestId: String, type: String, catalogId: String) = "$manifestId:$type:$catalogId"

    internal fun AddonCatalog.supportsSearchRow(): Boolean =
        extra.any { it.name == "search" } && extra.none { it.isRequired && it.name != "search" }

    /** Every searchable list from the enabled add-ons, in the order Search shows them. */
    fun items(addons: List<ManagedAddon>): List<SearchRowItem> {
        val defaults = addons.enabledAddons().mapNotNull { addon -> addon.manifest?.let { addon to it } }
            .flatMap { (addon, manifest) ->
                manifest.catalogs.filter { it.supportsSearchRow() }.map { catalog ->
                    SearchRowItem(
                        key = keyOf(manifest.id, catalog.type, catalog.id),
                        title = catalog.name.ifBlank { catalog.id },
                        addonName = addon.displayTitle,
                        type = catalog.type,
                        enabled = true,
                        isMusic = isMusicType(catalog.type),
                    )
                }
            }
            .distinctBy { it.key }
        return order(defaults, HomeCatalogSettingsRepository.searchRowPreferences())
    }

    /** Applies saved on/off and order to the lists in their default (add-on) order. */
    internal fun order(defaults: List<SearchRowItem>, prefs: Map<String, StoredSearchRowPreference>): List<SearchRowItem> =
        defaults.withIndex()
            .sortedBy { (index, item) -> prefs[item.key]?.order ?: (100_000 + index) }
            .map { (_, item) -> item.copy(enabled = prefs[item.key]?.enabled ?: !item.isMusic) }

    fun setEnabled(addons: List<ManagedAddon>, key: String, enabled: Boolean) {
        save(items(addons).map { if (it.key == key) it.copy(enabled = enabled) else it })
    }

    fun move(addons: List<ManagedAddon>, fromIndex: Int, toIndex: Int) {
        val list = items(addons).toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        list.add(toIndex, list.removeAt(fromIndex))
        save(list)
    }

    fun resetToDefaults() {
        HomeCatalogSettingsRepository.saveSearchRowPreferences(emptyMap())
    }

    private fun save(ordered: List<SearchRowItem>) {
        // Keep settings for lists of add-ons that aren't loaded right now.
        val current = HomeCatalogSettingsRepository.searchRowPreferences()
        val shown = ordered.mapIndexed { index, item -> item.key to StoredSearchRowPreference(item.key, item.enabled, index) }.toMap()
        val others = current.values.filter { it.key !in shown }.sortedBy { it.order }
            .mapIndexed { index, pref -> pref.key to pref.copy(order = ordered.size + index) }.toMap()
        HomeCatalogSettingsRepository.saveSearchRowPreferences(shown + others)
    }
}
