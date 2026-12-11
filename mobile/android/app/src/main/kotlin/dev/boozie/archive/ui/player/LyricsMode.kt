package dev.boozie.archive.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.LyricLine
import dev.boozie.archive.data.Lyrics
import dev.boozie.archive.data.Track
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.components.Cover
import dev.boozie.archive.ui.components.HeartButton
import dev.boozie.archive.ui.components.QualityPill
import dev.boozie.archive.ui.components.Sheets
import dev.boozie.archive.ui.components.formatDuration
import dev.boozie.archive.ui.components.isHiRes
import dev.boozie.archive.ui.components.qualityLabel
import dev.boozie.archive.ui.theme.LocalAccent
import kotlinx.coroutines.delay
import kotlin.math.abs

/** How long the controls stay up after the last touch while music plays. */
private const val CONTROLS_HIDE_MS = 4_000L
/** After the member scrolls the lyrics, following the song waits this long. */
private const val MANUAL_SCROLL_HOLD_MS = 3_000L

private val LineStyle = TextStyle(fontSize = 31.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp)

/**
 * Lyrics as the whole screen, the way Apple Music does them.
 *
 * A compact header (art, title, heart, menu) sits over large, left-aligned
 * lyrics that follow the song. The playback controls are below while you
 * touch the screen and fade away a few seconds after, leaving lyrics edge to
 * edge; any touch brings them back. Tapping a line jumps there.
 *
 * The archive's synced lyrics are timed by line (LRC), not by word, so the
 * current line fills from left to right over the time it is sung — from its
 * timestamp to the next one's, capped so a long gap doesn't make it crawl.
 */
@Composable
fun LyricsMode(track: Track, onExit: () -> Unit, onQueue: () -> Unit, headerModifier: Modifier = Modifier) {
    val s by Playback.state.collectAsState()
    var controlsVisible by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(lastTouch, s.isPlaying) {
        controlsVisible = true
        if (s.isPlaying) {
            delay(CONTROLS_HIDE_MS)
            controlsVisible = false
        }
    }

    /*
     * Fetched, then re-checked every 20 s while this screen is open: an .lrc
     * added to the music folder mid-song turns static lyrics into synced ones
     * without leaving the screen. A failed re-check keeps what's shown.
     */
    val lyrics by produceState<Lyrics?>(null, track.id) {
        value = runCatching { Api.lyrics(track.id) }.getOrNull() ?: Lyrics(text = "")
        while (true) {
            delay(20_000)
            runCatching { Api.lyrics(track.id) }.onSuccess { fresh -> if (fresh != value) value = fresh }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            // Watch every touch without taking it, so buttons and lines still work.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        lastTouch = System.currentTimeMillis()
                    }
                }
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp),
    ) {
        // header
        Row(Modifier.fillMaxWidth().then(headerModifier).padding(top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(
                track.artId,
                Modifier.size(56.dp).clickable(onClick = onExit),
                size = 128, shape = RoundedCornerShape(7.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title.ifBlank { "Untitled" }, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!track.isRadio) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    HeartButton("track", track.id, size = 20.dp)
                }
                Spacer(Modifier.width(10.dp))
            }
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable { Sheets.open(track) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.MoreVert, "More", tint = Color.White, modifier = Modifier.size(20.dp)) }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val l = lyrics
            when {
                l == null -> CircularProgressIndicator(
                    color = Color.White.copy(alpha = 0.6f), strokeWidth = 2.dp,
                    modifier = Modifier.size(28.dp).align(Alignment.Center),
                )
                l.instrumental -> CenterNote("Instrumental")
                l.synced.isNotEmpty() -> SyncedLyrics(l.synced, s.positionMs, s.isPlaying)
                l.text.isNotBlank() -> PlainLyrics(l.text)
                else -> CenterNote("No lyrics for this one.")
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(250)) + expandVertically(tween(300)),
            exit = fadeOut(tween(400)) + shrinkVertically(tween(450)),
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Spacer(Modifier.height(10.dp))
                ThinSeekBar(s.positionMs, s.durationMs, enabled = !track.isRadio)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(formatDuration(s.positionMs / 1000.0).replace("–:––", "0:00"), color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelMedium)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { QualityBadge(track) }
                    Text(
                        if (track.isRadio) "LIVE" else "-" + formatDuration(((s.durationMs - s.positionMs).coerceAtLeast(0)) / 1000.0).replace("–:––", "0:00"),
                        color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelMedium,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 22.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = Playback::previous, modifier = Modifier.size(64.dp)) {
                        Icon(Icons.Rounded.FastRewind, "Previous", tint = Color.White, modifier = Modifier.size(44.dp))
                    }
                    IconButton(onClick = Playback::toggle, modifier = Modifier.size(80.dp)) {
                        if (s.isBuffering) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(40.dp))
                        else Icon(if (s.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.isPlaying) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(62.dp))
                    }
                    IconButton(onClick = Playback::next, modifier = Modifier.size(64.dp)) {
                        Icon(Icons.Rounded.FastForward, "Next", tint = Color.White, modifier = Modifier.size(44.dp))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    // The lit lyrics button turns lyrics off, back to the artwork.
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.85f)).clickable(onClick = onExit),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Lyrics, "Hide lyrics", tint = Color.Black.copy(alpha = 0.75f), modifier = Modifier.size(24.dp)) }
                    IconButton(onClick = onQueue) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", tint = Color.White.copy(alpha = 0.85f)) }
                }
            }
        }
    }
}

@Composable
private fun CenterNote(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
        Text(text, style = LineStyle, color = Color.White.copy(alpha = 0.7f))
    }
}

/** The same quality pill as the artwork view ("Hi-Res · FLAC 24/96"), so both screens say the same thing. */
@Composable
private fun QualityBadge(track: Track) {
    if (track.isRadio) return
    QualityPill(track)
}

/** A hairline progress bar you can drag or tap, thickening while held. */
@Composable
private fun ThinSeekBar(positionMs: Long, durationMs: Long, enabled: Boolean) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val fraction = if (dragging) dragFraction else if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val height by animateDpAsState(if (dragging) 10.dp else 6.dp, label = "bar")
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(24.dp)
            .pointerInput(durationMs, enabled) {
                if (!enabled || durationMs <= 0) return@pointerInput
                detectTapGestures { o -> Playback.seekTo(((o.x / size.width).coerceIn(0f, 1f) * durationMs).toLong()) }
            }
            .pointerInput(durationMs, enabled) {
                if (!enabled || durationMs <= 0) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragging = true; dragFraction = (o.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { Playback.seekTo((dragFraction * durationMs).toLong()); dragging = false },
                    onDragCancel = { dragging = false },
                ) { change, _ -> dragFraction = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.22f))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.White.copy(alpha = if (dragging) 0.95f else 0.7f)))
        }
    }
}

/**
 * The playhead between the player's half-second updates, so the line fill
 * moves smoothly instead of in steps.
 */
@Composable
private fun rememberSmoothPositionMs(positionMs: Long, playing: Boolean): Long {
    var smooth by remember { mutableLongStateOf(positionMs) }
    LaunchedEffect(positionMs, playing) {
        val base = positionMs
        val start = withFrameMillis { it }
        smooth = base
        if (!playing) return@LaunchedEffect
        while (true) {
            val now = withFrameMillis { it }
            // Never run more than a second ahead of the real playhead.
            smooth = base + (now - start).coerceAtMost(1_000)
        }
    }
    return smooth
}

@Composable
private fun SyncedLyrics(lines: List<LyricLine>, positionMs: Long, playing: Boolean) {
    val listState = rememberLazyListState()
    val smoothMs = rememberSmoothPositionMs(positionMs, playing)
    val seconds = smoothMs / 1000.0
    val active = lines.indexOfLast { it.at <= seconds + 0.15 }
    var holdUntil by remember { mutableLongStateOf(0L) }
    val density = LocalDensity.current

    // A drag by the member pauses following, so they can read ahead. Our own
    // follow scrolls aren't drags, so they never trip this.
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { i ->
            if (i is DragInteraction.Start || i is DragInteraction.Stop || i is DragInteraction.Cancel) {
                holdUntil = System.currentTimeMillis() + MANUAL_SCROLL_HOLD_MS
            }
        }
    }
    val following = System.currentTimeMillis() >= holdUntil

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The current line sits about a quarter of the way down, as in Apple Music.
        val anchorPx = with(density) { (maxHeight * 0.22f).roundToPx() }
        LaunchedEffect(active, following) {
            if (following && active >= 0) listState.animateScrollToItem(active, -anchorPx)
            else if (following && active < 0) listState.animateScrollToItem(0)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    // Lines fade out at both edges instead of being cut off.
                    drawRect(
                        Brush.verticalGradient(0f to Color.Transparent, 0.07f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                },
            contentPadding = PaddingValues(top = 24.dp, bottom = maxHeight * 0.6f),
        ) {
            itemsIndexed(lines) { i, line ->
                val next = lines.getOrNull(i + 1)?.at
                val fill = when {
                    i < active -> 1f
                    i > active -> 0f
                    else -> {
                        val text = line.text.trim()
                        // Line timing only: fill across the time until the next line, but not slower than the words need.
                        val natural = 1.2 + text.length * 0.075
                        val span = ((next ?: (line.at + natural)) - line.at).coerceIn(0.4, natural)
                        ((seconds - line.at) / span).toFloat().coerceIn(0f, 1f)
                    }
                }
                LyricLineView(
                    line = line,
                    isActive = i == active,
                    distance = if (active < 0) i + 1 else abs(i - active),
                    fill = fill,
                    blurred = following,
                    onClick = { Playback.seekTo((line.at * 1000).toLong()) },
                )
            }
        }
    }
}

@Composable
private fun LyricLineView(line: LyricLine, isActive: Boolean, distance: Int, fill: Float, blurred: Boolean, onClick: () -> Unit) {
    val text = line.text.trim()
    val alpha by animateFloatAsState(
        when {
            isActive -> 1f
            distance == 1 -> 0.42f
            distance == 2 -> 0.32f
            else -> 0.24f
        },
        tween(450), label = "alpha",
    )
    val scale by animateFloatAsState(if (isActive) 1f else 0.97f, tween(450), label = "scale")
    // Apple softens lines away from the current one; only while following.
    val blur = if (blurred && !isActive) (distance.coerceAtMost(4) * 0.6f).dp else 0.dp
    Box(
        Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(vertical = 13.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) }
            .blur(blur),
    ) {
        if (text.isEmpty()) {
            InterludeDots(isActive)
        } else if (isActive) {
            FillingLine(text, fill)
        } else {
            Text(text, style = LineStyle, color = Color.White.copy(alpha = alpha))
        }
    }
}

/** The current line: dim text with a bright copy revealed left to right, line by wrapped line. */
@Composable
private fun FillingLine(text: String, fill: Float) {
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    Box {
        Text(text, style = LineStyle, color = Color.White.copy(alpha = 0.42f))
        Text(
            text,
            style = LineStyle,
            color = Color.White,
            onTextLayout = { layout = it },
            modifier = Modifier.drawWithContent {
                val l = layout ?: return@drawWithContent drawContent()
                val reveal = (text.length * fill)
                val path = Path()
                for (i in 0 until l.lineCount) {
                    val start = l.getLineStart(i)
                    val end = l.getLineEnd(i, visibleEnd = true)
                    if (reveal <= start) break
                    val right = if (reveal >= end) l.getLineRight(i) else {
                        val idx = reveal.toInt().coerceIn(start, end)
                        val x0 = l.getHorizontalPosition(idx, usePrimaryDirection = true)
                        val x1 = if (idx < end) l.getHorizontalPosition((idx + 1).coerceAtMost(end), usePrimaryDirection = true) else x0
                        x0 + (x1 - x0) * (reveal - idx)
                    }
                    path.addRect(androidx.compose.ui.geometry.Rect(l.getLineLeft(i), l.getLineTop(i), right, l.getLineBottom(i)))
                }
                clipPath(path) { this@drawWithContent.drawContent() }
            },
        )
    }
}

/** A gap with no words: three dots breathing, lit while it's the current spot. */
@Composable
private fun InterludeDots(isActive: Boolean) {
    val t = rememberInfiniteTransition(label = "dots")
    val pulse by t.animateFloat(0.8f, 1.1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    val colour by animateColorAsState(if (isActive) Color.White else Color.White.copy(alpha = 0.3f), label = "dots-colour")
    Row(Modifier.height(38.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val s = if (isActive) pulse - i * 0.05f else 0.8f
            Box(Modifier.size(12.dp).graphicsLayer { scaleX = s; scaleY = s }.clip(CircleShape).background(colour))
        }
    }
}

@Composable
private fun PlainLyrics(text: String) {
    LazyColumn(
        Modifier.fillMaxSize()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.05f to Color.Black, 0.9f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            },
        contentPadding = PaddingValues(vertical = 24.dp),
    ) {
        val paragraphs = text.split("\n")
        itemsIndexed(paragraphs) { _, p ->
            Text(
                p.ifBlank { " " },
                style = LineStyle.copy(fontSize = 25.sp, lineHeight = 32.sp),
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.padding(vertical = 5.dp),
            )
        }
    }
}
