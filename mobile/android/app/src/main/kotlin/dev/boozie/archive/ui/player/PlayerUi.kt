package dev.boozie.archive.ui.player

import androidx.activity.compose.BackHandler
import dev.boozie.archive.data.Prefs
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Lyrics
import dev.boozie.archive.data.Track
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.components.Cover
import dev.boozie.archive.ui.components.HeartButton
import dev.boozie.archive.ui.components.Pill
import dev.boozie.archive.ui.components.QualityPill
import dev.boozie.archive.ui.components.Sheets
import dev.boozie.archive.ui.components.formatDuration
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ------------------------------------------------------------ mini player

@Composable
fun MiniPlayer(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val s by Playback.state.collectAsState()
    val controlling by dev.boozie.archive.playback.Devices.controlling.collectAsState()
    val accent = LocalAccent.current
    val track = s.track ?: run {
        // Remote-controlling a device with nothing loaded: keep a way back.
        controlling?.let { device -> RemoteIdleBar(device.name, modifier) }
        return
    }
    Column(
        modifier
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .shadow(24.dp, RoundedCornerShape(16.dp), ambientColor = Color.Black, spotColor = Color.Black)
            .clip(RoundedCornerShape(16.dp))
            .background(Ink.c800.copy(alpha = 0.97f))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(track.artId, Modifier.size(46.dp), size = 128, shape = RoundedCornerShape(10.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title.ifBlank { "Untitled" }, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val remote = s.remoteName
                if (remote != null) {
                    Text("Playing on $remote", color = accent.c300, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(track.artist, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!track.isRadio) HeartButton("track", track.id, size = 22.dp)
            PlayPauseButton(s.isPlaying, s.isBuffering, size = 42, onClick = Playback::toggle)
            IconButton(onClick = Playback::next) { Icon(Icons.Rounded.SkipNext, "Next", tint = Zinc.c200) }
        }
        val progress = if (s.durationMs > 0) (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f) else 0f
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = accent.c400,
            trackColor = Color.White.copy(alpha = 0.06f),
            strokeCap = StrokeCap.Butt,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun PlayPauseButton(playing: Boolean, buffering: Boolean, size: Int, onClick: () -> Unit, filled: Boolean = false) {
    val accent = LocalAccent.current
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .then(if (filled) Modifier.shadow(20.dp, CircleShape, ambientColor = accent.c500, spotColor = accent.c500).background(Color.White) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (buffering) {
            CircularProgressIndicator(Modifier.size((size * 0.5).dp), color = if (filled) Ink.c950 else accent.c400, strokeWidth = 2.dp)
        } else {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (playing) "Pause" else "Play",
                tint = if (filled) Ink.c950 else Zinc.c100,
                modifier = Modifier.size((size * 0.55).dp),
            )
        }
    }
}

// ------------------------------------------------------------ now playing

/** Three colours pulled from the artwork, for the drifting background. */
@Composable
private fun rememberCoverColours(track: Track?): List<Color> {
    val context = LocalContext.current
    val accent = LocalAccent.current
    val fallback = listOf(accent.c600, accent.c900, Ink.c700)
    val url = track?.let { Core.coverUrl(it.artId, 128) }
    val colours by produceState(fallback, url) {
        if (url == null) { value = fallback; return@produceState }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val result = context.imageLoader.execute(
                    ImageRequest.Builder(context).data(url).allowHardware(false).size(128).build(),
                )
                val bitmap = (result as? SuccessResult)?.drawable?.let { d ->
                    (d as? android.graphics.drawable.BitmapDrawable)?.bitmap
                } ?: return@runCatching fallback
                val p = Palette.from(bitmap).generate()
                listOfNotNull(
                    (p.vibrantSwatch ?: p.dominantSwatch)?.rgb,
                    (p.darkVibrantSwatch ?: p.mutedSwatch)?.rgb,
                    (p.lightVibrantSwatch ?: p.darkMutedSwatch)?.rgb,
                ).map { Color(it) }.takeIf { it.size >= 2 } ?: fallback
            }.getOrDefault(fallback)
        }
    }
    return colours
}

@Composable
private fun DriftingBackground(colours: List<Color>) {
    val t = rememberInfiniteTransition(label = "drift")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(24_000, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b by t.animateFloat(0f, 1f, infiniteRepeatable(tween(31_000, delayMillis = 3000, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    Canvas(Modifier.fillMaxSize().background(Ink.c950)) {
        val w = size.width; val h = size.height
        val c = colours + colours
        drawRect(Brush.radialGradient(listOf(c[0].copy(alpha = 0.55f), Color.Transparent), Offset(w * (0.2f + 0.3f * a), h * (0.15f + 0.1f * b)), w * 0.95f))
        drawRect(Brush.radialGradient(listOf(c[1].copy(alpha = 0.5f), Color.Transparent), Offset(w * (0.85f - 0.3f * b), h * (0.45f + 0.15f * a)), w * 0.9f))
        drawRect(Brush.radialGradient(listOf(c[2].copy(alpha = 0.35f), Color.Transparent), Offset(w * (0.3f + 0.4f * b), h * (0.85f - 0.1f * a)), w * 0.8f))
        drawRect(Color.Black.copy(alpha = 0.35f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(onClose: () -> Unit) {
    val s by Playback.state.collectAsState()
    val party by Playback.party.collectAsState()
    val bitPerfect by Playback.bitPerfectStatus.collectAsState()
    val track = s.track
    val nav = LocalNav.current
    val accent = LocalAccent.current
    var showLyrics by remember { mutableStateOf(false) }
    var showViz by remember { mutableStateOf(false) }
    val vizMode by Prefs.vizMode.collectAsState()
    var showQueue by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    // Declared after, so they win: back from lyrics or the visualizer returns to the artwork first.
    BackHandler(enabled = showLyrics) { showLyrics = false }
    BackHandler(enabled = showViz) { showViz = false }

    /*
     * Swipe down to minimise, as well as the arrow. The whole sheet follows
     * the finger; let go past a fifth of the screen (or flick) and it slides
     * away, otherwise it springs back. Only the artwork view and the lyrics
     * header take the gesture, so scrolling the lyrics never closes the player.
     */
    var dragY by remember { mutableFloatStateOf(0f) }
    var sheetHeight by remember { mutableIntStateOf(1) }
    val dragState = rememberDraggableState { delta -> dragY = (dragY + delta).coerceAtLeast(0f) }
    val swipeToClose = Modifier.draggable(
        dragState,
        Orientation.Vertical,
        onDragStopped = { velocity ->
            if (dragY > sheetHeight * 0.2f || velocity > 1600f) {
                animate(dragY, sheetHeight.toFloat(), animationSpec = tween(200)) { v, _ -> dragY = v }
                onClose()
            } else {
                // This spring dips just below zero before it settles, and a negative corner
                // radius crashes the app: a tap that slid a little was enough to do it.
                animate(dragY, 0f, animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f)) { v, _ -> dragY = v.coerceAtLeast(0f) }
            }
        },
    )

    val colours = rememberCoverColours(track)
    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { sheetHeight = it.height.coerceAtLeast(1) }
            .graphicsLayer {
                translationY = dragY
                val corner = (dragY / 6f).coerceIn(0f, 28.dp.toPx())
                shape = RoundedCornerShape(corner)
                clip = dragY > 0f
            },
    ) {
        DriftingBackground(colours)
        if (track == null) {
            LaunchedEffect(Unit) { onClose() }
            return@Box
        }
        if (showViz) {
            VisualizerMode(track, onExit = { showViz = false }, headerModifier = swipeToClose)
            return@Box
        }
        if (showLyrics) {
            LyricsMode(track, onExit = { showLyrics = false }, onQueue = { showQueue = true }, headerModifier = swipeToClose)
            return@Box
        }
        Column(
            Modifier.fillMaxSize().then(swipeToClose).statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // header
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "Close", tint = Zinc.c100, modifier = Modifier.size(30.dp)) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when {
                            s.remoteName != null -> "PLAYING ON ${s.remoteName?.uppercase()}"
                            party != null && party?.isHost == false -> "LISTENING ALONG"
                            else -> "PLAYING FROM"
                        },
                        color = if (s.remoteName != null) accent.c300 else Zinc.c400, style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (party != null && party?.isHost == false) (party?.hostDisplayName ?: party?.hostUsername ?: "") else track.album.ifBlank { "The archive" },
                        color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = track.albumId.isNotBlank()) { onClose(); nav.album(track.albumId) },
                    )
                }
                dev.boozie.archive.ui.components.DevicesButton(size = 22.dp, tint = Zinc.c100)
                IconButton(onClick = { Sheets.open(track) }) { Icon(Icons.Rounded.MoreHoriz, "More", tint = Zinc.c100) }
            }

            // artwork or lyrics
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth, maxHeight - 16.dp)
                Cover(
                    track.artId,
                    Modifier.size(side).shadow(40.dp, RoundedCornerShape(16.dp), ambientColor = Color.Black, spotColor = Color.Black),
                    size = 640, shape = RoundedCornerShape(16.dp),
                )
            }

            // title row
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title.ifBlank { "Untitled" }, color = Color.White, style = MaterialTheme.typography.headlineMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = track.albumId.isNotBlank()) { onClose(); nav.album(track.albumId) },
                    )
                    Text(
                        track.artist.ifBlank { "Unknown artist" }, color = Zinc.c300, style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = track.artistId.isNotBlank()) { onClose(); nav.artist(track.artistId) },
                    )
                }
                if (!track.isRadio) HeartButton("track", track.id, size = 28.dp)
            }

            // quality — the proof that direct play is direct
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QualityPill(track)
                if (s.local) Pill("Offline copy")
            }
            if (bitPerfect != null) {
                Text(bitPerfect!!, color = accent.c300, style = MaterialTheme.typography.labelSmall, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }

            // seek
            SeekBar(s.positionMs, s.durationMs, live = track.isRadio)

            // transport
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = Playback::toggleShuffle) {
                    Icon(Icons.Rounded.Shuffle, "Shuffle", tint = if (s.shuffle) accent.c400 else Zinc.c400)
                }
                IconButton(onClick = Playback::previous, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(38.dp))
                }
                PlayPauseButton(s.isPlaying, s.isBuffering, size = 72, onClick = Playback::toggle, filled = true)
                IconButton(onClick = Playback::next, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(38.dp))
                }
                IconButton(onClick = Playback::cycleRepeat) {
                    Icon(
                        if (s.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat",
                        tint = if (s.repeat != Player.REPEAT_MODE_OFF) accent.c400 else Zinc.c400,
                    )
                }
            }

            // While this phone is a remote: the other device's volume.
            if (s.remoteName != null) dev.boozie.archive.ui.components.RemoteVolumeRow(Modifier.padding(bottom = 6.dp))

            // actions
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row {
                    IconButton(onClick = { showLyrics = !showLyrics }) {
                        Icon(Icons.Rounded.Lyrics, "Lyrics", tint = if (showLyrics) accent.c400 else Zinc.c300)
                    }
                    // Opens the visualizer in the mode last used; the same button in its header turns it off.
                    IconButton(onClick = { showLyrics = false; showViz = true }) {
                        Icon(Icons.Rounded.GraphicEq, "Visualizer: ${VizMode.of(vizMode).label}", tint = Zinc.c300)
                    }
                }
                if (party != null && party?.isHost == false) {
                    TextButton(onClick = Playback::leaveFollowing) {
                        Icon(Icons.Rounded.Headphones, null, tint = accent.c300, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stop listening along", color = accent.c300)
                    }
                } else if (party?.isHost == true && party?.listeners?.isNotEmpty() == true) {
                    Text("${party?.listeners?.size} listening along", color = accent.c300, style = MaterialTheme.typography.labelMedium)
                } else if (s.local) {
                    Icon(Icons.Rounded.DownloadDone, "Downloaded", tint = accent.c400)
                }
                IconButton(onClick = { showQueue = true }) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", tint = Zinc.c300)
                }
            }
        }
    }

    if (showQueue) {
        ModalBottomSheet(onDismissRequest = { showQueue = false }, containerColor = Ink.c850) {
            QueuePanel()
        }
    }
}

@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, live: Boolean) {
    val accent = LocalAccent.current
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Slider(
            value = if (dragging) dragValue else fraction,
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = {
                Playback.seekTo((dragValue * durationMs).toLong())
                dragging = false
            },
            enabled = !live && durationMs > 0,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = accent.c400,
                inactiveTrackColor = Color.White.copy(alpha = 0.15f),
                disabledThumbColor = Color.White.copy(alpha = 0.4f),
                disabledActiveTrackColor = accent.c400.copy(alpha = 0.5f),
            ),
        )
        Row(Modifier.fillMaxWidth()) {
            val shownMs = if (dragging) (dragValue * durationMs).toLong() else positionMs
            Text(formatDuration(shownMs / 1000.0).replace("–:––", "0:00"), color = Zinc.c400, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Text(if (live) "LIVE" else formatDuration(durationMs / 1000.0), color = Zinc.c400, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun QueuePanel() {
    val s by Playback.state.collectAsState()
    val accent = LocalAccent.current
    Column(Modifier.navigationBarsPadding()) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Queue", style = MaterialTheme.typography.titleLarge, color = Zinc.c100, modifier = Modifier.weight(1f))
            if (s.upNext.isNotEmpty()) TextButton(onClick = Playback::clearUpNext) { Text("Clear", color = accent.c300) }
        }
        s.track?.let { now ->
            Text("NOW PLAYING", color = Zinc.c500, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            QueueRow(now, current = true, onClick = {}, onRemove = null)
        }
        if (s.upNext.isNotEmpty()) {
            Text("UP NEXT", color = Zinc.c500, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }
        LazyColumn(Modifier.fillMaxWidth().widthIn(max = 700.dp).height(420.dp)) {
            itemsIndexed(s.upNext, key = { pos, item -> "${item.first}-${item.second.id}-$pos" }) { _, (index, t) ->
                QueueRow(t, current = false, onClick = { Playback.skipTo(index) }, onRemove = { Playback.removeAt(index) })
            }
        }
    }
}

@Composable
private fun QueueRow(track: Track, current: Boolean, onClick: () -> Unit, onRemove: (() -> Unit)?) {
    val accent = LocalAccent.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(track.artId, Modifier.size(42.dp).aspectRatio(1f), size = 128, shape = RoundedCornerShape(6.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title.ifBlank { "Untitled" }, color = if (current) accent.c300 else Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, "Remove", tint = Zinc.c500) }
    }
}

/** The mini player's place while remote-controlling a device that has nothing playing. */
@Composable
private fun RemoteIdleBar(name: String, modifier: Modifier) {
    val accent = LocalAccent.current
    var open by remember { mutableStateOf(false) }
    Row(
        modifier.padding(horizontal = 8.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp))
            .background(Ink.c800.copy(alpha = 0.97f)).border(1.dp, accent.c500.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
            .clickable { open = true }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Playing on $name", color = accent.c200, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Nothing's playing there yet. Start something and it plays there.", color = Zinc.c500, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (open) dev.boozie.archive.ui.components.DevicesSheet(onDismiss = { open = false })
}
