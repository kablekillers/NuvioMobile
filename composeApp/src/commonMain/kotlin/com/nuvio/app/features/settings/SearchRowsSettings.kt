package com.nuvio.app.features.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioActionLabel
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.search.SearchRowItem
import com.nuvio.app.features.search.SearchRowSettings
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** Settings > Homescreen > Search rows: drag to reorder Search's rows and switch each on or off. */
@Composable
internal fun SearchRowsSettingsSection(isTablet: Boolean) {
    val addonsState by AddonRepository.uiState.collectAsStateWithLifecycle()
    val version by HomeCatalogSettingsRepository.searchRowsVersion.collectAsStateWithLifecycle()
    val addons = addonsState.addons
    val items = remember(addons, version) { SearchRowSettings.items(addons) }
    if (items.isEmpty()) return

    SettingsSection(
        title = "Search rows",
        isTablet = isTablet,
        actions = {
            NuvioActionLabel(text = "Reset", onClick = SearchRowSettings::resetToDefaults)
        },
    ) {
        Text(
            text = "Drag to change the order Search shows its rows in, and switch rows off to hide them. Music lists start off: the Music tab has its own search.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.nuvio.colors.textMuted,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
        )
        SearchRowsList(isTablet = isTablet, items = items, onMove = { from, to -> SearchRowSettings.move(addons, from, to) }) { key, enabled ->
            SearchRowSettings.setEnabled(addons, key, enabled)
        }
    }
}

@Composable
private fun SearchRowsList(
    isTablet: Boolean,
    items: List<SearchRowItem>,
    onMove: (Int, Int) -> Unit,
    onEnabledChange: (String, Boolean) -> Unit,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val lazyListState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(lazyListState = lazyListState) { from, to ->
        onMove(from.index, to.index)
        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    SettingsGroup(isTablet = isTablet) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = if (isTablet) 900.dp else 680.dp),
            state = lazyListState,
        ) {
            itemsIndexed(items, key = { _, item -> item.key }) { index, item ->
                ReorderableItem(reorderState, key = item.key) { isDragging ->
                    val elevation by animateDpAsState(if (isDragging) 4.dp else 0.dp)
                    Surface(shadowElevation = elevation) {
                        Column {
                            if (index > 0) SettingsGroupDivider(isTablet = isTablet)
                            SearchRowLine(item, isTablet, this@ReorderableItem) { onEnabledChange(item.key, it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchRowLine(
    item: SearchRowItem,
    isTablet: Boolean,
    dragScope: ReorderableCollectionItemScope,
    onEnabledChange: (Boolean) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val hapticFeedback = LocalHapticFeedback.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTablet) 20.dp else 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${item.addonName} • ${typeLabel(item.type)}" + if (item.enabled) "" else " • Hidden",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = item.enabled,
            onCheckedChange = onEnabledChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = tokens.colors.onAccent,
                checkedTrackColor = tokens.colors.accent,
                uncheckedThumbColor = tokens.colors.textMuted,
                uncheckedTrackColor = tokens.colors.borderDefault,
            ),
        )
        IconButton(
            modifier = with(dragScope) {
                Modifier.draggableHandle(
                    onDragStarted = { hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onDragStopped = { hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                )
            },
            onClick = {},
        ) {
            Icon(imageVector = Icons.Rounded.Menu, contentDescription = "Reorder", tint = tokens.colors.textMuted)
        }
    }
}

private fun typeLabel(type: String): String = when (type.lowercase()) {
    "movie" -> "Movies"
    "series" -> "Series"
    "tv", "channel" -> "TV"
    "anime" -> "Anime"
    "collection", "collections" -> "Collection"
    "" -> "All"
    else -> type.replaceFirstChar { it.uppercase() }
}
