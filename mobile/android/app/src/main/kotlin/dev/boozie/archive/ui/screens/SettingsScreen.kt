package dev.boozie.archive.ui.screens

import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.boozie.archive.BuildConfig
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Downloads
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import dev.boozie.archive.data.CrashLog
import dev.boozie.archive.data.Prefs
import dev.boozie.archive.data.Session
import dev.boozie.archive.data.friendly
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.components.Avatar
import dev.boozie.archive.ui.components.GhostButton
import dev.boozie.archive.ui.components.Sheets
import dev.boozie.archive.ui.components.formatBytes
import dev.boozie.archive.ui.rememberLoader
import dev.boozie.archive.ui.theme.AccentPresets
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.launch

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(title.uppercase(), color = Zinc.c500, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 20.dp, top = 22.dp, bottom = 8.dp))
    Column(
        Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(Ink.c850.copy(alpha = 0.85f)).border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(16.dp)),
    ) { content() }
}

@Composable
private fun ToggleRow(title: String, body: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val accent = LocalAccent.current
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Zinc.c100, style = MaterialTheme.typography.titleSmall)
            if (body != null) Text(body, color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = accent.c500, checkedThumbColor = Color.White, uncheckedTrackColor = Ink.c700))
    }
}

@Composable
private fun ChoiceRow(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val accent = LocalAccent.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, color = Zinc.c100, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (key, label) ->
                val on = key == selected
                Text(
                    label,
                    color = if (on) accent.c200 else Zinc.c400,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(if (on) accent.c500.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.04f))
                        .border(1.dp, if (on) accent.c500.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.06f), RoundedCornerShape(50))
                        .clickable { onSelect(key) }.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val accentArgb by Prefs.accent.collectAsState()
    val gradient by Prefs.gradient.collectAsState()
    val replayGain by Prefs.replayGain.collectAsState()
    val bitPerfect by Prefs.bitPerfect.collectAsState()
    val bitPerfectStatus by Playback.bitPerfectStatus.collectAsState()
    val preferDownloads by Prefs.preferDownloads.collectAsState()
    val bytes by Downloads.bytes.collectAsState()
    val privacy = rememberLoader("privacy") { Api.privacy() }
    var confirmSignOut by remember { mutableStateOf(false) }
    val user = Session.user

    Column(Modifier.fillMaxSize()) {
        TopBar("Settings")
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Section("Account") {
                Row(
                    Modifier.fillMaxWidth().clickable { user?.username?.let(nav::profile) }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val me by dev.boozie.archive.data.Me.profile.collectAsState()
                    Avatar(me?.avatarUrl, me?.name ?: user?.username ?: "?", 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(user?.username ?: "", color = Zinc.c100, style = MaterialTheme.typography.titleMedium)
                        Text(Core.native.server() ?: "", color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Rounded.Person, null, tint = Zinc.c500)
                }
            }

            Section("Playback") {
                ToggleRow(
                    "Bit-perfect output (USB DAC)",
                    bitPerfectStatus ?: "Sends the untouched samples to a USB DAC at the file's own rate. Android 14+. Turns ReplayGain off.",
                    bitPerfect, Prefs::setBitPerfect,
                )
                ChoiceRow(
                    "ReplayGain",
                    listOf("off" to "Off (bit-identical)", "track" to "Track", "album" to "Album"),
                    replayGain, Prefs::setReplayGain,
                )
                ToggleRow(
                    "Play downloaded copies",
                    "Use the offline file when you have one, even with signal. Same bytes, no data used.",
                    preferDownloads, Prefs::setPreferDownloads,
                )
                Text(
                    "Every track streams as the original file (direct play) — FLAC, ALAC, WAV and hi-res stay exactly as they are on the archive. Phone speakers and Bluetooth still resample on Android's side.",
                    color = Zinc.c500, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                )
            }

            Section("Devices") { DevicesSettings() }

            Section("Downloads") {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Stored on this phone", color = Zinc.c100, style = MaterialTheme.typography.titleSmall)
                        Text(formatBytes(bytes), color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { nav.go("library?tab=downloads") }) { Text("Manage", color = LocalAccent.current.c300) }
                }
            }

            Section("Appearance") {
                Column(Modifier.padding(16.dp)) {
                    Text("Accent colour", color = Zinc.c100, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AccentPresets.forEach { argb ->
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(Color(argb))
                                    .border(2.dp, if (argb == accentArgb) Color.White else Color.Transparent, CircleShape)
                                    .clickable { Prefs.setAccent(argb) },
                                contentAlignment = Alignment.Center,
                            ) { if (argb == accentArgb) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
                ChoiceRow(
                    "Background",
                    listOf("vault" to "Vault", "aurora" to "Aurora", "ember" to "Ember", "none" to "None"),
                    gradient, Prefs::setGradient,
                )
            }

            val pv = privacy.data
            if (pv != null) {
                Section("Privacy") {
                    ChoiceRow("Who sees what I'm playing", listOf("everyone" to "Everyone", "friends" to "Friends", "nobody" to "Nobody"), pv.statusVisibility) { v ->
                        scope.launch { runCatching { Api.setPrivacy(status = v) }.onSuccess { privacy.set(it) }.onFailure { Sheets.say(it.friendly()) } }
                    }
                    ChoiceRow("Who can listen along", listOf("everyone" to "Everyone", "friends" to "Friends", "nobody" to "Nobody"), pv.listenAlongVisibility) { v ->
                        scope.launch { runCatching { Api.setPrivacy(listenAlong = v) }.onSuccess { privacy.set(it) }.onFailure { Sheets.say(it.friendly()) } }
                    }
                }
            }

            val crash by CrashLog.report.collectAsState()
            crash?.let { report ->
                val clipboard = LocalClipboardManager.current
                Section("Last crash report") {
                    Column(Modifier.padding(16.dp)) {
                        Text(report.lineSequence().take(2).joinToString("\n"), color = Zinc.c300, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Kept only on this phone. Copy it and send it over if something broke.",
                            color = Zinc.c500, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
                        )
                        Row(Modifier.padding(top = 4.dp)) {
                            TextButton(onClick = { clipboard.setText(AnnotatedString(report)); Sheets.say("Crash report copied") }) {
                                Text("Copy", color = LocalAccent.current.c300)
                            }
                            TextButton(onClick = { CrashLog.clear() }) { Text("Clear", color = Zinc.c400) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                GhostButton("Sign out", Icons.AutoMirrored.Rounded.Logout, { confirmSignOut = true })
            }
            Text(
                "Boozie Archive for Android ${BuildConfig.VERSION_NAME}",
                color = Zinc.c600, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false }, containerColor = Ink.c800,
            title = { Text("Sign out?") },
            text = { Text("Your downloads stay on this phone.") },
            confirmButton = {
                TextButton(onClick = { confirmSignOut = false; scope.launch { Session.signOut() } }) {
                    Text("Sign out", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel", color = Zinc.c400) } },
        )
    }
}

/** Settings › Devices: this phone's name and whether it can be controlled, and the others. */
@Composable
private fun DevicesSettings() {
    val devices by dev.boozie.archive.playback.Devices.devices.collectAsState()
    val name by dev.boozie.archive.playback.Devices.name.collectAsState()
    val controllable by Prefs.controllable.collectAsState()
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf<Pair<String, String>?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        dev.boozie.archive.playback.Devices.watch(true)
        onDispose { dev.boozie.archive.playback.Devices.watch(false) }
    }
    val me = dev.boozie.archive.playback.Devices.id

    Row(
        Modifier.fillMaxWidth().clickable { renaming = me to name }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall)
            Text("This phone · tap to rename", color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
        }
    }
    ToggleRow(
        "Let my other devices control this phone",
        "When off, this phone is hidden from your other devices and ignores their controls.",
        controllable, Prefs::setControllable,
    )
    devices.filter { it.id != me }.forEach { device ->
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(dev.boozie.archive.ui.components.deviceIcon(device.kind), null, tint = Zinc.c500, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(dev.boozie.archive.ui.components.deviceLine(device), color = Zinc.c500, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            TextButton(onClick = { renaming = device.id to device.name }) { Text("Rename", color = Zinc.c300) }
            TextButton(onClick = { scope.launch { runCatching { dev.boozie.archive.playback.Devices.forget(device.id) } } }) {
                Text("Forget", color = Zinc.c500)
            }
        }
    }

    renaming?.let { (id, current) ->
        var draft by remember(id) { mutableStateOf(current) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename device") },
            text = {
                OutlinedTextField(draft, { draft = it.take(60) }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    val next = draft.trim()
                    renaming = null
                    if (next.isNotEmpty()) scope.launch { runCatching { dev.boozie.archive.playback.Devices.rename(id, next) } }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
}
