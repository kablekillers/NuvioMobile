package com.nuvio.app.livetv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.livetv.KkPlayableSource
import com.nuvio.app.features.livetv.KkLiveChannels
import com.nuvio.app.features.livetv.KkSourcePins
import com.nuvio.app.features.streams.LiveProbeState
import com.nuvio.app.features.streams.advertisedHeight
import com.nuvio.app.features.streams.probeLiveLinkDetailed
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** The Kable Killers channel id inside a Live TV channel link (…/kk/ch/<slug>), or null. */
internal fun kkSlugOf(url: String?): String? =
    url?.substringAfter("/kk/ch/", "")?.trim('/')?.takeIf { it.isNotEmpty() }

private data class SourceCheck(val state: LiveProbeState, val height: Int)

/**
 * Every link for a channel: iptv-org and each add-on, with its real (measured) quality.
 * Tapping one plays it and keeps it as this channel's source on this device; "Automatic"
 * goes back to letting the app pick the sharpest working link.
 */
@Composable
internal fun LiveTvSourcePicker(
    channelName: String,
    slug: String,
    onDismiss: () -> Unit,
    onPicked: () -> Unit,
) {
    var sources by remember(slug) { mutableStateOf<List<KkPlayableSource>?>(null) }
    val checks = remember(slug) { mutableStateMapOf<String, SourceCheck>() }
    var pinned by remember(slug) { mutableStateOf(KkSourcePins.get(slug)) }
    LaunchedEffect(slug) {
        val found = runCatching { KkLiveChannels.sources(slug) }.getOrDefault(emptyList())
        sources = found
        val lanes = Semaphore(6)
        coroutineScope {
            found.map { source ->
                async {
                    lanes.withPermit {
                        val probe = withTimeoutOrNull(8_000) { runCatching { probeLiveLinkDetailed(source.url, source.headers) }.getOrNull() }
                        checks[source.url] = SourceCheck(probe?.state ?: LiveProbeState.Unclear, probe?.height ?: 0)
                    }
                }
            }.awaitAll()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$channelName · sources") },
        text = {
            val list = sources
            when {
                list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(end = 12.dp))
                    Text("Finding every link for this channel…")
                }
                list.isEmpty() -> Text("No links found for this channel.")
                else -> LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        SourceRow(
                            title = "Automatic (sharpest working link)",
                            detail = "Let the app pick",
                            selected = pinned == null,
                        ) {
                            KkSourcePins.set(slug, null); pinned = null; onPicked()
                        }
                    }
                    // Working links first, sharpest picture first.
                    val ordered = list.sortedWith(
                        compareBy<KkPlayableSource> {
                            when (checks[it.url]?.state) {
                                LiveProbeState.Verified -> 0
                                null, LiveProbeState.Unclear -> 1
                                LiveProbeState.Dead -> 2
                            }
                        }.thenByDescending { checks[it.url]?.height?.takeIf { h -> h > 0 } ?: advertisedHeight(it.label) },
                    )
                    items(ordered, key = { it.url }) { source ->
                        val check = checks[source.url]
                        val height = check?.height?.takeIf { it > 0 } ?: advertisedHeight(source.label)
                        val status = when (check?.state) {
                            null -> "Checking…"
                            LiveProbeState.Verified -> "⚡ Working"
                            LiveProbeState.Dead -> "Not working"
                            LiveProbeState.Unclear -> "Untested"
                        }
                        SourceRow(
                            title = source.origin + (if (height > 0) " · ${height}p" else ""),
                            detail = status + " · " + source.label.ifBlank { channelName },
                            selected = pinned == source.url,
                            dim = check?.state == LiveProbeState.Dead,
                        ) {
                            KkSourcePins.set(slug, source.url); pinned = source.url; onPicked()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun SourceRow(title: String, detail: String, selected: Boolean, dim: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0x33E3B341) else Color(0xFF1E1E22))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            (if (selected) "✓ " else "") + title,
            color = if (dim) Color(0xFF8A8A8A) else Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(detail, color = Color(0xFFB0B0B0), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
