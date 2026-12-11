package com.nuvio.app.features.sports.fantasy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Card = Color.White.copy(alpha = 0.045f)
private val CardBorder = Color.White.copy(alpha = 0.07f)
private val Muted = Color.White.copy(alpha = 0.6f)
private val Leader = Color(0xFF4CD27A)
private val Warn = Color(0xFFFFB74D)
private val LiveRed = Color(0xFFFF7B86)

/** Sports Hub "Fantasy" tab: Yahoo Fantasy Football through the Kable Killers backup Worker. */
@Composable
fun YahooFantasyPanel(modifier: Modifier = Modifier) {
    val state by YahooFantasyRepository.state.collectAsStateWithLifecycle()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()

    // Every 2 minutes, only while this tab is on screen and the app is in front.
    LaunchedEffect(resumed) {
        if (!resumed) return@LaunchedEffect
        YahooFantasyRepository.pollNow() // back from the Yahoo sign-in in the browser
        while (true) {
            YahooFantasyRepository.refreshNow()
            delay(120_000)
        }
    }

    val connect: () -> Unit = {
        scope.launch {
            val url = YahooFantasyRepository.startConnect()
            if (url != null) runCatching { uriHandler.openUri(url) }
        }
    }

    val summary = state.summary
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            state.needsKableKillersSignIn -> item(key = "kk_signin") {
                Notice("Sign in to Kable Killers first", "Yahoo Fantasy links to this phone's Kable Killers sign-in.")
            }
            summary == null && state.loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            summary == null || !summary.connected -> item(key = "connect") {
                ConnectCard(
                    reason = summary?.reason,
                    connecting = state.connecting,
                    message = state.message,
                    onConnect = connect,
                    onOpenAgain = { state.signInUrl?.let { url -> runCatching { uriHandler.openUri(url) } } },
                    onCancel = YahooFantasyRepository::cancelConnect,
                    onRetry = YahooFantasyRepository::refresh,
                )
            }
            else -> {
                item(key = "header") { LeagueHeader(summary, state.loading, state.message) }
                summary.matchup?.let { matchup -> item(key = "matchup") { MatchupCard(matchup) } }
                if (summary.roster.isNotEmpty()) {
                    val starters = summary.roster.filterNot { it.isBench }
                    val bench = summary.roster.filter { it.isBench }
                    item(key = "roster_title") { SectionTitle("My roster") }
                    items(starters, key = { "s_${it.slot}_${it.name}" }) { RosterRow(it, summary.league?.week) }
                    if (bench.isNotEmpty()) {
                        item(key = "bench_title") { SectionTitle("Bench") }
                        items(bench, key = { "b_${it.slot}_${it.name}" }) { RosterRow(it, summary.league?.week) }
                    }
                }
                if (summary.standings.isNotEmpty()) {
                    item(key = "standings_title") { SectionTitle("Standings") }
                    items(summary.standings, key = { "st_${it.rank}_${it.name}" }) { StandingRow(it) }
                }
                item(key = "actions") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = YahooFantasyRepository::refresh) { Text("Refresh") }
                        if (summary.teams.size > 1) {
                            OutlinedButton(onClick = YahooFantasyRepository::switchTeam) { Text("Switch team") }
                        }
                        OutlinedButton(onClick = YahooFantasyRepository::disconnect) { Text("Disconnect") }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardBox(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp)).padding(14.dp),
    ) { content() }
}

@Composable
private fun Notice(title: String, body: String) = CardBox {
    Column {
        Text(title, fontWeight = FontWeight.SemiBold, color = Color.White)
        Spacer(Modifier.height(4.dp))
        Text(body, color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ConnectCard(
    reason: String?,
    connecting: Boolean,
    message: String?,
    onConnect: () -> Unit,
    onOpenAgain: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) = CardBox {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Yahoo Fantasy Football", fontWeight = FontWeight.SemiBold, color = Color.White, fontSize = 17.sp)
        Text("See your matchup, roster and league standings. Each phone links its own Yahoo account.", color = Muted, style = MaterialTheme.typography.bodySmall)
        reason?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }
        message?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }
        if (connecting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Finish signing in to Yahoo in your browser…", color = Color.White, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenAgain) { Text("Open sign-in again") }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConnect, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6001D2))) {
                    Text("Connect Yahoo", color = Color.White)
                }
                if (message?.startsWith("Couldn't update") == true) TextButton(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}

@Composable
private fun LeagueHeader(summary: YahooFantasySummary, loading: Boolean, message: String?) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                summary.league?.name ?: summary.myTeam?.name ?: "Fantasy",
                color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            if (loading) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            }
        }
        val parts = buildList {
            summary.league?.week?.let { add("Week $it") }
            if (summary.matchup?.isPlayoffs == true) add("Playoffs")
            summary.myTeam?.name?.let { add(it) }
        }
        if (parts.isNotEmpty()) Text(parts.joinToString(" · "), color = Muted, style = MaterialTheme.typography.bodySmall)
        // Connected but nothing to show, e.g. "No fantasy football team on this Yahoo account this season".
        summary.reason?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }
        message?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun MatchupCard(matchup: YahooMatchup) = CardBox {
    val me = matchup.me
    val opp = matchup.opponent
    val mePts = me?.points ?: 0.0
    val oppPts = opp?.points ?: 0.0
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOfNotNull(matchup.week?.let { "Week $it" }, if (matchup.isPlayoffs) "Playoffs" else null).joinToString(" · ").ifEmpty { "Matchup" },
                color = Muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f),
            )
            Text(
                matchup.statusLabel,
                color = if (matchup.status == "midevent") LiveRed else Muted,
                fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium,
            )
        }
        SideRow(me, leading = matchup.status != "preevent" && mePts > oppPts)
        SideRow(opp, leading = matchup.status != "preevent" && oppPts > mePts)
    }
}

@Composable
private fun SideRow(side: YahooMatchupSide?, leading: Boolean) {
    if (side == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Logo(side.logo, 36)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(side.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val extra = listOfNotNull(
                side.projected?.let { "Proj ${it.fantasyPoints()}" },
                side.winProbability.winChance()?.let { "$it to win" },
            ).joinToString(" · ")
            if (extra.isNotEmpty()) Text(extra, color = Muted, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            side.points.fantasyPoints(),
            color = if (leading) Leader else Color.White,
            fontWeight = FontWeight.Bold, fontSize = 20.sp,
        )
    }
}

@Composable
private fun Logo(url: String?, sizeDp: Int) {
    val mod = Modifier.size(sizeDp.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))
    if (url.isNullOrBlank()) Box(mod) else AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = mod)
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun RosterRow(player: YahooRosterPlayer, leagueWeek: Int?) = CardBox {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(player.slot.ifEmpty { "–" }, color = Muted, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.width(38.dp))
        Logo(player.headshot, 32)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(player.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                player.status?.let { status ->
                    Spacer(Modifier.width(6.dp))
                    Text(
                        status,
                        color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Warn).padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            val sub = buildList {
                listOfNotNull(player.team, player.position).joinToString(" · ").takeIf { it.isNotEmpty() }?.let(::add)
                if (player.bye != null && leagueWeek != null && player.bye == leagueWeek) add("On bye")
                player.injury?.let(::add)
            }.joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(player.points.fantasyPoints(), color = Color.White, fontWeight = FontWeight.Bold)
            player.projected?.let { Text("Proj ${it.fantasyPoints()}", color = Muted, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun StandingRow(row: YahooStanding) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier.fillMaxWidth().clip(shape)
            .background(if (row.mine) Leader.copy(alpha = 0.14f) else Card)
            .border(1.dp, if (row.mine) Leader.copy(alpha = 0.6f) else CardBorder, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(row.rank?.toString() ?: "–", color = Muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(26.dp))
        Logo(row.logo, 26)
        Spacer(Modifier.width(10.dp))
        Text(
            row.name, color = Color.White, fontWeight = if (row.mine) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Text(row.record, color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}
