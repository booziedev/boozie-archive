package dev.boozie.archive.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import dev.boozie.archive.data.Album
import dev.boozie.archive.data.Artist
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Downloads
import dev.boozie.archive.data.Hearts
import dev.boozie.archive.data.Playlist
import dev.boozie.archive.data.Track
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc

// ------------------------------------------------------------ formatting

fun formatDuration(seconds: Double?): String {
    if (seconds == null || seconds.isNaN() || seconds <= 0) return "–:––"
    val total = seconds.toLong()
    val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatLong(seconds: Double): String {
    val mins = (seconds / 60).toLong()
    return if (mins >= 60) "${mins / 60} h ${mins % 60} min" else "$mins min"
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}

/** The site's quality label (lib/format.ts): "FLAC 24/96", "MP3 320". */
fun qualityLabel(t: Track): String {
    val format = t.ext.uppercase().ifBlank { t.codec?.uppercase() ?: "" }
    if (t.lossless) {
        val khz = t.sampleRate?.let { r -> (r / 1000.0).let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(it) } }
        return when {
            t.bitsPerSample != null && khz != null -> "$format ${t.bitsPerSample}/$khz"
            khz != null -> "$format ${khz}kHz"
            else -> format
        }
    }
    val kbps = t.bitrate?.let { (if (it > 5000) it / 1000 else it).toInt() }
    return if (kbps != null && kbps > 0) "$format $kbps" else format
}

/** Hi-res: more than CD — 24-bit, or above 48 kHz. */
fun isHiRes(t: Track): Boolean = t.lossless && ((t.bitsPerSample ?: 16) > 16 || (t.sampleRate ?: 44100) > 48000)

// ------------------------------------------------------------ images

@Composable
fun Cover(
    id: String?,
    modifier: Modifier = Modifier,
    size: Int = 320,
    shape: Shape = RoundedCornerShape(10.dp),
    url: String? = null,
    placeholder: ImageVector = Icons.Rounded.Album,
) {
    val src = url ?: Core.coverUrl(id, size)
    val accent = LocalAccent.current
    Box(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(Ink.c700, Ink.c800))),
        contentAlignment = Alignment.Center,
    ) {
        if (src == null) {
            Icon(placeholder, null, tint = accent.c400.copy(alpha = 0.6f), modifier = Modifier.fillMaxSize(0.42f))
        } else {
            SubcomposeAsyncImage(
                model = src,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                error = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(placeholder, null, tint = accent.c400.copy(alpha = 0.6f), modifier = Modifier.fillMaxSize(0.42f))
                    }
                },
            )
        }
    }
}

@Composable
fun Avatar(url: String?, name: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val accent = LocalAccent.current
    val src = Core.absolute(url)
    Box(
        modifier.size(size).clip(CircleShape)
            .background(Brush.linearGradient(listOf(accent.c500, accent.c700))),
        contentAlignment = Alignment.Center,
    ) {
        val initial = name.trim().firstOrNull()?.uppercase() ?: "?"
        if (src == null) {
            Text(initial, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.4f).sp)
        } else {
            SubcomposeAsyncImage(
                model = src, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                error = { Text(initial, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.4f).sp) },
            )
        }
    }
}

// ------------------------------------------------------------ small pieces

@Composable
fun Pill(text: String, modifier: Modifier = Modifier, highlighted: Boolean = false) {
    val accent = LocalAccent.current
    val bg = if (highlighted) accent.c500.copy(alpha = 0.15f) else Color.White.copy(alpha = 0.04f)
    val border = if (highlighted) accent.c500.copy(alpha = 0.3f) else Color.White.copy(alpha = 0.08f)
    val fg = if (highlighted) accent.c200 else Zinc.c400
    Text(
        text.uppercase(),
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        color = fg,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
    )
}

@Composable
fun QualityPill(track: Track, modifier: Modifier = Modifier) {
    val label = qualityLabel(track)
    if (label.isBlank()) return
    Pill(if (isHiRes(track)) "Hi-Res · $label" else label, modifier, highlighted = track.lossless)
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable RowScope.() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = Zinc.c100, modifier = Modifier.weight(1f))
        action?.invoke(this)
    }
}

/** The accent button with the site's glow shadow. */
@Composable
fun GlowButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val accent = LocalAccent.current
    Row(
        modifier
            .shadow(if (enabled) 16.dp else 0.dp, RoundedCornerShape(50), ambientColor = accent.c500, spotColor = accent.c500)
            .clip(RoundedCornerShape(50))
            .background(if (enabled) accent.c500 else Ink.c700)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
fun GhostButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Zinc.c200, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = Zinc.c200, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
fun CircleAction(icon: ImageVector, contentDescription: String, onClick: () -> Unit, tint: Color = Zinc.c200, modifier: Modifier = Modifier) {
    Box(
        modifier.size(46.dp).clip(CircleShape)
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(22.dp)) }
}

@Composable
fun HeartButton(kind: String, id: String, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    val fav by Hearts.data.collectAsState()
    val on = when (kind) {
        "track" -> id in fav.ids.track
        "album" -> id in fav.ids.album
        else -> id in fav.ids.artist
    }
    val accent = LocalAccent.current
    IconButton(onClick = { Hearts.toggle(kind, id) }, modifier = modifier) {
        Icon(
            if (on) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            contentDescription = if (on) "Remove from favourites" else "Add to favourites",
            tint = if (on) accent.c400 else Zinc.c400,
            modifier = Modifier.size(size),
        )
    }
}

/** The three bouncing bars beside whatever is playing (the site's `equalize`). */
@Composable
fun Equalizer(playing: Boolean, modifier: Modifier = Modifier, color: Color = LocalAccent.current.c400) {
    val t = rememberInfiniteTransition(label = "eq")
    Row(modifier.size(16.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        listOf(0, 180, 360).forEach { delay ->
            val h by t.animateFloat(
                0.35f, 1f,
                infiniteRepeatable(tween(450, delayMillis = delay), RepeatMode.Reverse),
                label = "bar",
            )
            Box(
                Modifier.weight(1f).fillMaxHeight(if (playing) h else 0.35f)
                    .clip(RoundedCornerShape(1.dp)).background(color),
            )
        }
    }
}

// ------------------------------------------------------------ rows & cards

@Composable
fun TrackRow(
    track: Track,
    onClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    showCover: Boolean = true,
    current: Boolean = false,
    playing: Boolean = false,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val accent = LocalAccent.current
    val downloaded by Downloads.ids.collectAsState()
    Row(
        modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            showCover -> Box(contentAlignment = Alignment.Center) {
                Cover(track.artId, Modifier.size(48.dp), size = 128, shape = RoundedCornerShape(8.dp))
                if (current) Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center,
                ) { Equalizer(playing) }
            }
            number != null -> Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                if (current) Equalizer(playing)
                else Text("$number", color = Zinc.c500, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title.ifBlank { "Untitled" },
                color = if (current) accent.c300 else if (enabled) Zinc.c100 else Zinc.c600,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.id in downloaded) {
                    Icon(Icons.Rounded.DownloadDone, "Downloaded", tint = accent.c400, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                }
                if (isHiRes(track)) {
                    Text("HI-RES", color = accent.c300, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(accent.c500.copy(alpha = 0.18f)).padding(horizontal = 4.dp, vertical = 1.dp))
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    subtitle ?: track.artist.ifBlank { "Unknown artist" },
                    color = Zinc.c400, style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(formatDuration(track.duration), color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
        IconButton(onClick = onMore, enabled = enabled) {
            Icon(Icons.Rounded.MoreVert, "More", tint = Zinc.c400)
        }
    }
}

@Composable
fun AlbumCard(album: Album, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp)) {
        Cover(
            album.id, Modifier.fillMaxWidth().aspectRatio(1f)
                .shadow(14.dp, RoundedCornerShape(10.dp), ambientColor = Color.Black, spotColor = Color.Black),
        )
        Spacer(Modifier.height(8.dp))
        Text(album.name.ifBlank { "Untitled" }, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOfNotNull(album.artistName.ifBlank { null }, album.year?.toString()).joinToString(" · "),
                color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
fun ArtistCard(artist: Artist, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Cover(
            if (artist.hasCover) artist.id else null,
            Modifier.fillMaxWidth().aspectRatio(1f), shape = CircleShape, placeholder = Icons.Rounded.Person,
        )
        Spacer(Modifier.height(8.dp))
        Text(artist.name.ifBlank { "Unknown" }, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        if (artist.albumCount > 0) Text(
            "${artist.albumCount} album${if (artist.albumCount == 1) "" else "s"}",
            color = Zinc.c500, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun PlaylistCard(playlist: Playlist, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp)) {
        Cover(
            playlist.coverId, Modifier.fillMaxWidth().aspectRatio(1f),
            url = Core.absolute(playlist.coverUrl), placeholder = Icons.AutoMirrored.Rounded.QueueMusic,
        )
        Spacer(Modifier.height(8.dp))
        Text(playlist.name.ifBlank { "Untitled" }, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "${playlist.trackCount} track${if (playlist.trackCount == 1) "" else "s"}" +
                if (!playlist.isOwner) " · ${playlist.ownerDisplayName ?: playlist.ownerUsername}" else "",
            color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

// ------------------------------------------------------------ states

@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = LocalAccent.current.c400, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
    }
}

@Composable
fun MessageBox(
    title: String,
    body: String? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Rounded.CloudOff,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = LocalAccent.current.c400, modifier = Modifier.size(36.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, color = Zinc.c100, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (body != null) {
            Spacer(Modifier.height(6.dp))
            Text(body, color = Zinc.c400, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            GhostButton(actionLabel, Icons.Rounded.Refresh, onAction)
        }
    }
}

val ScreenPadding = PaddingValues(bottom = 24.dp)

/** Scale-on-press feel for big tappable things. */
fun Modifier.pressScale(pressed: Boolean): Modifier = scale(if (pressed) 0.97f else 1f)

// ------------------------------------------------------------ dropdowns

/** One option in a [DropdownChip]; `group` starts a new headed section. */
data class DropOption(val key: String, val label: String, val hint: String = "", val group: String? = null)

/**
 * The archive's dropdown: a pill that opens a dark rounded menu. The pill takes
 * the accent tint when it's set to anything but `neutral`, so an active filter
 * shows at a glance — the site's Dropdown, in Compose.
 */
@Composable
fun DropdownChip(
    options: List<DropOption>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    neutral: String? = null,
    icon: ImageVector? = null,
) {
    val accent = LocalAccent.current
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val current = options.firstOrNull { it.key == selected } ?: options.firstOrNull()
    val tinted = neutral != null && selected != neutral
    Box(modifier) {
        Row(
            Modifier.height(36.dp).clip(RoundedCornerShape(50))
                .background(if (tinted) accent.c500.copy(alpha = 0.18f) else Color.White.copy(alpha = if (open) 0.09f else 0.05f))
                .border(1.dp, if (tinted) accent.c500.copy(alpha = 0.45f) else Color.White.copy(alpha = if (open) 0.22f else 0.1f), RoundedCornerShape(50))
                .clickable { open = true }
                .padding(start = 12.dp, end = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, null, tint = if (tinted) accent.c200 else Zinc.c400, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(
                current?.label ?: "", color = if (tinted) accent.c200 else Zinc.c200,
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                androidx.compose.material.icons.Icons.Rounded.KeyboardArrowDown, null,
                tint = if (tinted) accent.c200 else Zinc.c400,
                modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = if (open) 180f else 0f },
            )
        }
        androidx.compose.material3.DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(18.dp),
            containerColor = Ink.c850,
            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
            modifier = Modifier.heightIn(max = 420.dp).widthIn(min = 200.dp),
        ) {
            options.forEachIndexed { i, o ->
                if (o.group != null) {
                    if (i > 0) androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Color.White.copy(alpha = 0.05f))
                    Text(
                        o.group.uppercase(), color = Zinc.c500, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                val on = o.key == selected
                androidx.compose.material3.DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(o.label, color = if (on) accent.c300 else Zinc.c100, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
                            if (o.hint.isNotBlank()) {
                                Spacer(Modifier.width(16.dp))
                                Text(o.hint, color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    leadingIcon = {
                        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                            if (on) Icon(androidx.compose.material.icons.Icons.Rounded.Check, null, tint = accent.c300, modifier = Modifier.size(16.dp))
                        }
                    },
                    onClick = { open = false; onSelect(o.key) },
                    modifier = Modifier.padding(horizontal = 6.dp).clip(RoundedCornerShape(12.dp)),
                )
            }
        }
    }
}
