package dev.boozie.archive.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boozie.archive.data.Device
import dev.boozie.archive.playback.Devices
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc

fun deviceIcon(kind: String): ImageVector = when (kind) {
    "android" -> Icons.Rounded.PhoneAndroid
    "windows" -> Icons.Rounded.Computer
    else -> Icons.Rounded.Language
}

fun deviceLine(device: Device): String {
    if (!device.controllable) return "Not controllable"
    val s = device.state
    if (s?.trackId == null) return "Nothing playing"
    return "${if (s.playing) "Playing" else "Paused"} · ${s.title.ifBlank { "Untitled" }}${if (s.artist.isNotBlank()) " — ${s.artist}" else ""}"
}

/** Opens the devices sheet; lit up while another device is being controlled. */
@Composable
fun DevicesButton(size: Dp = 24.dp, tint: Color = Zinc.c200) {
    val controlling by Devices.controlling.collectAsState()
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(
            Icons.Rounded.Speaker,
            controlling?.let { "Playing on ${it.name}" } ?: "Play on another device",
            tint = if (controlling != null) LocalAccent.current.c400 else tint,
            modifier = Modifier.size(size),
        )
    }
    if (open) DevicesSheet(onDismiss = { open = false })
}

/** The member's devices: tap one to control it, or bring its music to this phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesSheet(onDismiss: () -> Unit) {
    val accent = LocalAccent.current
    val devices by Devices.devices.collectAsState()
    val controlling by Devices.controlling.collectAsState()
    val name by Devices.name.collectAsState()
    val error by Devices.error.collectAsState()
    DisposableEffect(Unit) {
        Devices.watch(true)
        onDispose { Devices.watch(false) }
    }
    val others = devices.filter { it.id != Devices.id }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Ink.c850) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Speaker, null, tint = accent.c400, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Play on", color = Zinc.c100, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.size(8.dp))

            DeviceRow(
                icon = Icons.Rounded.PhoneAndroid, title = name, subtitle = "This phone",
                active = controlling == null, enabled = true,
                onClick = { Devices.control(null); onDismiss() },
            )
            others.forEach { device ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        DeviceRow(
                            icon = deviceIcon(device.kind), title = device.name, subtitle = deviceLine(device),
                            active = controlling?.id == device.id, enabled = device.controllable,
                            coverId = device.state?.coverId,
                            onClick = { Devices.control(device.id); onDismiss() },
                        )
                    }
                    if (device.controllable && device.state?.trackId != null) {
                        IconButton(onClick = { Devices.playHere(device); onDismiss() }, modifier = Modifier.padding(end = 8.dp)) {
                            Icon(Icons.Rounded.Download, "Move playback to this phone", tint = Zinc.c300)
                        }
                    }
                }
            }
            if (controlling != null) RemoteVolumeRow(Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            Text(
                error ?: if (others.isEmpty()) "Open Boozie Archive on another device with this account and it shows up here."
                else "Tap a device to control it from here, or use the arrow to move its music to this phone.",
                color = if (error != null) Color(0xFFFCA5A5) else Zinc.c500,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun DeviceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    enabled: Boolean,
    coverId: String? = null,
    onClick: () -> Unit,
) {
    val accent = LocalAccent.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp).clip(RoundedCornerShape(14.dp))
            .background(if (active) accent.c500.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (coverId != null) Cover(coverId, Modifier.size(40.dp), size = 128, shape = RoundedCornerShape(8.dp))
        else Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (active) accent.c400 else Zinc.c400)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (coverId != null) { Icon(icon, null, tint = Zinc.c500, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
                Text(
                    title, color = if (active) accent.c200 else if (enabled) Zinc.c100 else Zinc.c500,
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Text(subtitle, color = Zinc.c500, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The controlled device's volume, while this phone is a remote. The phone's
 * own volume buttons do the same (MainActivity).
 */
@Composable
fun RemoteVolumeRow(modifier: Modifier = Modifier) {
    val s by dev.boozie.archive.playback.Playback.state.collectAsState()
    val volume = s.remoteVolume ?: return
    val accent = LocalAccent.current
    var dragging by remember { mutableStateOf<Float?>(null) }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.VolumeDown, null, tint = Zinc.c400, modifier = Modifier.size(20.dp))
        androidx.compose.material3.Slider(
            value = dragging ?: volume,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { Devices.remoteVolume(it.toDouble()) }
                dragging = null
            },
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = accent.c400,
                inactiveTrackColor = Color.White.copy(alpha = 0.15f),
            ),
        )
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volume on ${s.remoteName ?: "the other device"}", tint = Zinc.c400, modifier = Modifier.size(20.dp))
    }
}
