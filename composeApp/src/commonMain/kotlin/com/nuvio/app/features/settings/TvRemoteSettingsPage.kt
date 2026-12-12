package com.nuvio.app.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.tvremote.TvDevice
import com.nuvio.app.features.tvremote.TvKey
import com.nuvio.app.features.tvremote.TvKind
import com.nuvio.app.features.tvremote.TvRemoteRepository

/** Settings > TV Remote: control an onn / Google TV or Fire TV stick from the phone. */
internal fun LazyListScope.tvRemoteSettingsContent(isTablet: Boolean) {
    item(key = "tv_remote") { TvRemotePanel(isTablet) }
}

@Composable
private fun TvRemotePanel(isTablet: Boolean) {
    val state by TvRemoteRepository.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        TvRemoteRepository.load()
        if (TvRemoteRepository.state.value.saved.isEmpty()) TvRemoteRepository.scan()
    }
    DisposableEffect(Unit) { onDispose { TvRemoteRepository.leave() } }
    val tokens = MaterialTheme.nuvio

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        state.message?.let {
            Text(it, color = tokens.colors.accent, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp))
        }
        val selected = state.selected
        if (selected != null) {
            RemotePad(selected)
            TypeBox()
        }
        SettingsSection(title = "Your TVs", isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                if (state.saved.isEmpty() && state.found.isEmpty() && !state.scanning) {
                    Text(
                        "Tap Scan with the phone on the same Wi-Fi as the TV. Pairing only needs doing once per TV, so do it while the TV's remote still works.",
                        color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                state.saved.forEachIndexed { index, device ->
                    if (index > 0) SettingsGroupDivider(isTablet = isTablet)
                    DeviceRow(device, paired = true, selected = device.id == selected?.id)
                }
                state.found.forEach { device ->
                    if (state.saved.isNotEmpty() || device != state.found.first()) SettingsGroupDivider(isTablet = isTablet)
                    DeviceRow(device, paired = false, selected = false)
                }
                if (state.scanning || state.busy) {
                    SettingsGroupDivider(isTablet = isTablet)
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(if (state.scanning) "Looking for TVs on this Wi-Fi…" else "Talking to the TV…", color = tokens.colors.textMuted)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = TvRemoteRepository::scan, enabled = !state.scanning) { Text("Scan") }
            }
            Spacer(Modifier.height(10.dp))
            AddByAddress()
        }
    }

    state.pairing?.let { device -> PairingDialog(device, state.busy) }
}

@Composable
private fun DeviceRow(device: TvDevice, paired: Boolean, selected: Boolean) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier.fillMaxWidth().clickable { TvRemoteRepository.choose(device) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(device.name, color = tokens.colors.textPrimary, fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold)
            Text(
                "${device.kindLabel} • ${device.host}" + when {
                    selected -> " • In use"
                    paired -> " • Paired"
                    else -> " • Tap to pair"
                },
                color = if (selected) tokens.colors.accent else tokens.colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (paired) {
            TextButton(onClick = { TvRemoteRepository.repair(device) }) { Text("Pair again") }
            TextButton(onClick = { TvRemoteRepository.forget(device) }) { Text("Remove") }
        }
    }
}

@Composable
private fun AddByAddress() {
    var address by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = address,
            onValueChange = { address = it.trim() },
            label = { Text("TV's IP address (if Scan misses it)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (address.isNotBlank()) TvRemoteRepository.addByAddress(address) }),
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { TvRemoteRepository.addByAddress(address) }, enabled = address.isNotBlank()) { Text("Add") }
    }
}

@Composable
private fun PairingDialog(device: TvDevice, busy: Boolean) {
    var code by remember(device.id) { mutableStateOf("") }
    val google = device.kind == TvKind.GoogleTv
    AlertDialog(
        onDismissRequest = TvRemoteRepository::cancelPairing,
        title = { Text("Pair with ${device.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (google) "Type the 6-character code shown on the TV." else "Type the 4-digit PIN shown on the TV.")
                OutlinedTextField(
                    value = code,
                    onValueChange = { value -> code = value.filter { it.isLetterOrDigit() }.take(if (google) 6 else 8).uppercase() },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { TvRemoteRepository.submitCode(code) }),
                )
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        },
        confirmButton = { TextButton(onClick = { TvRemoteRepository.submitCode(code) }, enabled = !busy && code.length >= 4) { Text("Pair") } },
        dismissButton = { TextButton(onClick = TvRemoteRepository::cancelPairing) { Text("Cancel") } },
    )
}

@Composable
private fun RemotePad(device: TvDevice) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(tokens.colors.surface)
            .border(1.dp, tokens.colors.borderDefault, RoundedCornerShape(24.dp)).padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(device.name, color = tokens.colors.textMuted, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            RoundKey(Icons.Rounded.PowerSettingsNew, if (device.kind == TvKind.FireTv) "Sleep" else "Power", TvKey.Power, small = true)
            RoundKey(Icons.Rounded.Home, "Home", TvKey.Home, small = true)
            RoundKey(Icons.Rounded.Menu, "Menu", TvKey.Menu, small = true)
        }
        // D-pad
        Box(
            Modifier.size(228.dp).clip(CircleShape).background(tokens.colors.borderDefault.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp)) { RoundKey(Icons.Rounded.KeyboardArrowUp, "Up", TvKey.Up) }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)) { RoundKey(Icons.Rounded.KeyboardArrowDown, "Down", TvKey.Down) }
            Box(Modifier.align(Alignment.CenterStart).padding(start = 6.dp)) { RoundKey(Icons.Rounded.KeyboardArrowLeft, "Left", TvKey.Left) }
            Box(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)) { RoundKey(Icons.Rounded.KeyboardArrowRight, "Right", TvKey.Right) }
            KeyButton(TvKey.Ok, Modifier.size(84.dp).clip(CircleShape).background(tokens.colors.accent)) {
                Text("OK", color = tokens.colors.onAccent, fontWeight = FontWeight.Bold)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            RoundKey(Icons.AutoMirrored.Rounded.ArrowBack, "Back", TvKey.Back)
            RoundKey(Icons.Rounded.FastRewind, "Rewind", TvKey.Rewind)
            RoundKey(Icons.Rounded.PlayArrow, "Play / pause", TvKey.PlayPause)
            RoundKey(Icons.Rounded.FastForward, "Fast forward", TvKey.FastForward)
        }
        if (device.kind == TvKind.GoogleTv) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                RoundKey(Icons.AutoMirrored.Rounded.VolumeDown, "Volume down", TvKey.VolumeDown, small = true)
                RoundKey(Icons.AutoMirrored.Rounded.VolumeOff, "Mute", TvKey.Mute, small = true)
                RoundKey(Icons.AutoMirrored.Rounded.VolumeUp, "Volume up", TvKey.VolumeUp, small = true)
            }
        } else {
            Text("Volume: use the TV's own buttons", color = tokens.colors.textMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RoundKey(icon: ImageVector, label: String, key: TvKey, small: Boolean = false) {
    val tokens = MaterialTheme.nuvio
    KeyButton(key, Modifier.size(if (small) 48.dp else 56.dp).clip(CircleShape).background(tokens.colors.borderDefault.copy(alpha = 0.6f))) {
        Icon(icon, contentDescription = label, tint = tokens.colors.textPrimary)
    }
}

@Composable
private fun KeyButton(key: TvKey, modifier: Modifier, content: @Composable () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = modifier.clickable {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            TvRemoteRepository.press(key)
        },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun TypeBox() {
    var text by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Type on the TV (open a search box first)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { TvRemoteRepository.type(text) }),
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { TvRemoteRepository.type(text) }, enabled = text.isNotEmpty()) { Text("Send") }
        RoundKey(Icons.AutoMirrored.Rounded.Backspace, "Delete", TvKey.Delete, small = true)
    }
}
