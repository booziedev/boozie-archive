package dev.boozie.archive.ui.player

import android.graphics.Bitmap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.boozie.archive.data.Prefs
import dev.boozie.archive.data.Track
import dev.boozie.archive.playback.AudioTap
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.components.Cover
import dev.boozie.archive.ui.theme.LocalAccent
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The visualizer's modes, in the order the button cycles through them. Same as the site. */
enum class VizMode(val id: String, val label: String) {
    Scope("scope", "Oscilloscope"),
    Spectrum("spectrum", "Spectrum"),
    XY("xy", "Stereo scope"),
    Waterfall("waterfall", "Spectrogram"),
    Radial("radial", "Radial"),
    Meters("meters", "Levels");

    /** Swiping moves through the modes, wrapping round at either end. */
    fun next(): VizMode = entries[(ordinal + 1) % entries.size]
    fun previous(): VizMode = entries[(ordinal - 1 + entries.size) % entries.size]

    companion object {
        fun of(id: String): VizMode = entries.firstOrNull { it.id == id } ?: Scope
    }
}

/**
 * Turns the tap's samples into what the modes draw: the two channels, and a
 * smoothed log-ready spectrum from a windowed FFT of the mono mix.
 */
private class VizEngine {
    val n = 4096
    val left = FloatArray(n)
    val right = FloatArray(n)
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }
    /** dB per FFT bin, smoothed over time. */
    val spectrum = FloatArray(n / 2) { -120f }
    var sampleRate = 44100
    var live = false

    // State the modes keep between frames.
    val bars = FloatArray(256)
    val peaks = FloatArray(256)
    val peakAge = IntArray(256)
    val trails = ArrayDeque<Path>()
    var peakL = 0f; var peakR = 0f; var rmsL = 0f; var rmsR = 0f
    var holdL = 0f; var holdR = 0f; var holdAt = 0L; var clipAt = -100_000L
    var waterfall: Bitmap? = null
    var waterfallColumn = 0
    val column = IntArray(256)

    fun update() {
        live = AudioTap.read(left, right, n)
        sampleRate = AudioTap.sampleRate
        for (i in 0 until n) { re[i] = (left[i] + right[i]) * 0.5f * window[i]; im[i] = 0f }
        fft(re, im)
        val norm = n / 4f
        for (k in 0 until n / 2) {
            val mag = sqrt(re[k] * re[k] + im[k] * im[k]) / norm
            val d = if (mag > 1e-7f) 20f * log10(mag) else -140f
            spectrum[k] = if (d > spectrum[k]) d else spectrum[k] * 0.55f + d * 0.45f
        }
    }

    /** Log-spaced bands between `lo` and `hi` Hz, each 0..1. */
    fun bands(count: Int, out: FloatArray, lo: Float = 25f, hi: Float = 20000f) {
        val nyquist = sampleRate / 2f
        val top = min(hi, nyquist)
        val binHz = nyquist / (n / 2)
        for (i in 0 until count) {
            val f0 = lo * (top / lo).pow(i / count.toFloat())
            val f1 = lo * (top / lo).pow((i + 1) / count.toFloat())
            val a = (f0 / binHz).toInt().coerceIn(0, n / 2 - 1)
            val b = max(a + 1, kotlin.math.ceil(f1 / binHz).toInt()).coerceAtMost(n / 2)
            var m = -140f
            for (k in a until b) if (spectrum[k] > m) m = spectrum[k]
            out[i] = ((m + 90f) / 75f).coerceIn(0f, 1f)
        }
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val size = re.size
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= size) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < size) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val ar = re[i + k]; val ai = im[i + k]
                    val br = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val bi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ar + br; im[i + k] = ai + bi
                    re[i + k + len / 2] = ar - br; im[i + k + len / 2] = ai - bi
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/**
 * The full-screen visualizer, opened from the player like lyrics mode. Swipe
 * sideways to change mode (or tap a dot); the visualizer button in the header
 * turns it off again.
 */
@Composable
fun VisualizerMode(track: Track, onExit: () -> Unit, headerModifier: Modifier = Modifier) {
    val s by Playback.state.collectAsState()
    val modeId by Prefs.vizMode.collectAsState()
    val mode = VizMode.of(modeId)
    val accent = LocalAccent.current
    val engine = remember { VizEngine() }
    var frame by remember { mutableLongStateOf(0L) }
    var showLabel by remember { mutableStateOf(true) }
    val text = rememberTextMeasurer()

    LaunchedEffect(Unit) { while (true) withFrameNanos { frame = it } }
    LaunchedEffect(mode) { showLabel = true; delay(1600); showLabel = false }

    val glow = accent.c500
    val light = accent.c300
    val hot = accent.c200

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().then(headerModifier).padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(track.title.ifBlank { "Untitled" }, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.size(40.dp).clip40().background(accent.c500.copy(alpha = 0.22f)).clickable(onClick = onExit),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.GraphicEq, "Turn off the visualizer", tint = accent.c300, modifier = Modifier.size(22.dp)) }
        }

        val swipeThreshold = with(LocalDensity.current) { 56.dp.toPx() }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
                // Left for the next mode, right for the previous one.
                var travelled = 0f
                detectHorizontalDragGestures(
                    onDragStart = { travelled = 0f },
                    onDragEnd = {
                        val current = VizMode.of(Prefs.vizMode.value)
                        when {
                            travelled < -swipeThreshold -> Prefs.setVizMode(current.next().id)
                            travelled > swipeThreshold -> Prefs.setVizMode(current.previous().id)
                        }
                    },
                    onHorizontalDrag = { change, amount -> change.consume(); travelled += amount },
                )
            },
        ) {
            val minSide = min(constraints.maxWidth, constraints.maxHeight)
            Canvas(Modifier.fillMaxSize()) {
                @Suppress("UNUSED_EXPRESSION") frame // redraw every frame
                engine.update()
                when (mode) {
                    VizMode.Scope -> drawOscilloscope(engine, glow, light)
                    VizMode.XY -> drawXY(engine, glow, light)
                    VizMode.Spectrum -> drawSpectrum(engine, glow, accent.c400, hot)
                    VizMode.Waterfall -> drawWaterfall(engine, glow, accent.c400)
                    VizMode.Radial -> drawRadial(engine, glow, light)
                    VizMode.Meters -> drawMeters(engine, glow, light, text)
                }
            }
            if (mode == VizMode.Radial) {
                // The cover in the middle, breathing with the bass.
                var bass = 0f
                for (i in 0 until 6) bass += engine.bars[i]
                val scale = 1f + (bass / 6f) * 0.08f
                @Suppress("UNUSED_EXPRESSION") frame
                Cover(
                    track.artId,
                    Modifier.align(Alignment.Center).size(with(LocalDensity.current) { (minSide * 0.4f).toDp() })
                        .graphicsLayer { scaleX = scale; scaleY = scale },
                    size = 512, shape = CircleShape,
                )
            }
            // Where you are among the modes; a dot can be tapped too.
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
            ) {
                VizMode.entries.forEach { m ->
                    Box(Modifier.size(24.dp).clip40().clickable { Prefs.setVizMode(m.id) }, contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(if (m == mode) 8.dp else 6.dp).clip40()
                                .background(if (m == mode) accent.c400 else Color.White.copy(alpha = 0.25f)),
                        )
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(showLabel, modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp), enter = fadeIn(), exit = fadeOut()) {
                Text(
                    mode.label.uppercase(),
                    color = Color.White, style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 2.sp),
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }

        // A small transport, so the visualizer doesn't have to be left to skip a song.
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = Playback::previous) { Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(32.dp)) }
            Spacer(Modifier.width(18.dp))
            Box(
                Modifier.size(60.dp).clip40().background(Color.White).clickable(onClick = Playback::toggle),
                contentAlignment = Alignment.Center,
            ) { Icon(if (s.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.isPlaying) "Pause" else "Play", tint = Color.Black, modifier = Modifier.size(32.dp)) }
            Spacer(Modifier.width(18.dp))
            IconButton(onClick = Playback::next) { Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(32.dp)) }
        }
    }
}

private fun Modifier.clip40() = this.clip(CircleShape)

// ------------------------------------------------------------ drawing

/** A glowing line: soft wide halo, then the colour, then a white-hot core, all added together. */
private fun DrawScope.glowPath(path: Path, glow: Color, light: Color, width: Float) {
    val px = width * density
    drawPath(path, glow.copy(alpha = 0.10f), style = Stroke(px * 7, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Plus)
    drawPath(path, glow.copy(alpha = 0.28f), style = Stroke(px * 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Plus)
    drawPath(path, light.copy(alpha = 0.9f), style = Stroke(px, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Plus)
    drawPath(path, Color.White.copy(alpha = 0.5f), style = Stroke(max(1f, px * 0.4f), cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Plus)
}

/** Draws the last few frames' traces fading out: the phosphor's afterglow. */
private fun DrawScope.withTrails(e: VizEngine, newest: Path, glow: Color, light: Color, width: Float, keep: Int) {
    e.trails.addLast(newest)
    while (e.trails.size > keep) e.trails.removeFirst()
    e.trails.forEachIndexed { i, p ->
        val age = (e.trails.size - 1 - i)
        if (age == 0) glowPath(p, glow, light, width)
        else drawPath(p, glow.copy(alpha = 0.22f / (age + 1)), style = Stroke(width * density * 2.5f), blendMode = BlendMode.Plus)
    }
}

private fun DrawScope.drawOscilloscope(e: VizEngine, glow: Color, light: Color) {
    val n = e.n
    val span = min(2048, n / 2)
    // Trigger on a rising zero crossing so a steady tone stands still.
    var start = n - span
    var i = n - span - 1
    while (i > n - span * 2 && i > 0) {
        val a = (e.left[i - 1] + e.right[i - 1]) / 2
        val b = (e.left[i] + e.right[i]) / 2
        if (a < 0 && b >= 0) { start = i; break }
        i--
    }
    val path = Path()
    val mid = size.height / 2
    val amp = size.height * 0.36f
    for (k in 0 until span) {
        val v = (e.left[start + k] + e.right[start + k]) / 2
        val x = k / (span - 1f) * size.width
        val y = mid - v * amp
        if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    withTrails(e, path, glow, light, 2f, 4)
}

private fun DrawScope.drawXY(e: VizEngine, glow: Color, light: Color) {
    val n = e.n
    val count = min(2048, n)
    val cx = size.width / 2
    val cy = size.height / 2
    val scale = min(size.width, size.height) * 0.36f
    val guide = Color.White.copy(alpha = 0.06f)
    drawLine(guide, Offset(cx, cy - scale * 1.1f), Offset(cx, cy + scale * 1.1f), strokeWidth = density)
    drawLine(guide, Offset(cx - scale * 0.8f, cy - scale * 0.8f), Offset(cx + scale * 0.8f, cy + scale * 0.8f), strokeWidth = density)
    drawLine(guide, Offset(cx + scale * 0.8f, cy - scale * 0.8f), Offset(cx - scale * 0.8f, cy + scale * 0.8f), strokeWidth = density)
    // Goniometer: mono up the middle, stereo width sideways.
    val path = Path()
    for (k in n - count until n) {
        val l = e.left[k]; val r = e.right[k]
        val x = cx + (l - r) * scale * 0.7071f
        val y = cy - (l + r) * scale * 0.7071f
        if (k == n - count) path.moveTo(x, y) else path.lineTo(x, y)
    }
    withTrails(e, path, glow, light, 1.3f, 5)
}

private fun DrawScope.drawSpectrum(e: VizEngine, glow: Color, mid: Color, hot: Color) {
    val count = (size.width / (12 * density)).toInt().coerceIn(24, 96)
    val values = FloatArray(count)
    e.bands(count, values)
    val base = size.height * 0.8f
    val top = size.height * 0.1f
    val gap = max(2 * density, size.width / count * 0.24f)
    val bw = size.width / count - gap
    val brush = Brush.verticalGradient(listOf(Color.White, hot, mid, glow), startY = top, endY = base)
    for (i in 0 until count) {
        val v = max(values[i], e.bars[i] * 0.9f)
        e.bars[i] = v
        if (v >= e.peaks[i]) { e.peaks[i] = v; e.peakAge[i] = 0 }
        else if (++e.peakAge[i] > 24) e.peaks[i] = max(0f, e.peaks[i] - 0.012f)
        val x = i * (bw + gap) + gap / 2
        val bh = v * (base - top)
        // Halo, bar, reflection, peak cap.
        drawRect(glow.copy(alpha = 0.18f), Offset(x - gap / 2, base - bh - 3 * density), Size(bw + gap, bh + 3 * density), blendMode = BlendMode.Plus)
        drawRect(brush, Offset(x, base - bh), Size(bw, bh), blendMode = BlendMode.Plus)
        drawRect(glow.copy(alpha = 0.12f), Offset(x, base + 2 * density), Size(bw, bh * 0.28f))
        drawRect(Color.White.copy(alpha = 0.85f), Offset(x, base - e.peaks[i] * (base - top) - 4 * density), Size(bw, 2 * density))
    }
}

private fun DrawScope.drawWaterfall(e: VizEngine, glow: Color, mid: Color) {
    val cols = 360
    val rows = e.column.size
    val bmp = e.waterfall ?: Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888).also {
        it.eraseColor(android.graphics.Color.rgb(6, 6, 10)); e.waterfall = it
    }
    val values = FloatArray(rows)
    e.bands(rows, values, 30f)
    for (y in 0 until rows) {
        val v = values[rows - 1 - y].toDouble().pow(1.3).toFloat()
        e.column[y] = heat(v, glow, mid)
    }
    bmp.setPixels(e.column, 0, 1, e.waterfallColumn, 0, 1, rows)
    e.waterfallColumn = (e.waterfallColumn + 1) % cols
    // The bitmap is a ring: draw the oldest part first, then wrap around.
    val image = bmp.asImageBitmap()
    val split = e.waterfallColumn
    val w = size.width
    val h = size.height
    val leftWidth = (cols - split) / cols.toFloat() * w
    drawImage(image, IntOffset(split, 0), IntSize(cols - split, rows), IntOffset.Zero, IntSize(leftWidth.toInt() + 1, h.toInt()))
    if (split > 0) drawImage(image, IntOffset.Zero, IntSize(split, rows), IntOffset(leftWidth.toInt(), 0), IntSize((w - leftWidth).toInt() + 1, h.toInt()))
}

/** Background → dim accent → accent → glow → white. */
private fun heat(v: Float, glow: Color, mid: Color): Int {
    fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    val stops = listOf(0f to Color(0xFF06060A), 0.35f to mid.copy(alpha = 1f).let { Color(it.red * 0.45f, it.green * 0.45f, it.blue * 0.6f) }, 0.6f to glow, 0.82f to mid, 1f to Color.White)
    var k = 0
    while (k < stops.size - 2 && v > stops[k + 1].first) k++
    val (t0, c0) = stops[k]
    val (t1, c1) = stops[k + 1]
    val t = ((v - t0) / (t1 - t0)).coerceIn(0f, 1f)
    return android.graphics.Color.rgb(
        (lerp(c0.red, c1.red, t) * 255).toInt(),
        (lerp(c0.green, c1.green, t) * 255).toInt(),
        (lerp(c0.blue, c1.blue, t) * 255).toInt(),
    )
}

private fun DrawScope.drawRadial(e: VizEngine, glow: Color, light: Color) {
    val half = 64
    val values = FloatArray(half)
    e.bands(half, values, 30f, 16000f)
    var bass = 0f
    for (i in 0 until 6) bass += values[i]
    bass /= 6
    val cx = size.width / 2
    val cy = size.height / 2
    val base = min(size.width, size.height) * 0.2f * (1 + bass * 0.08f)
    val reach = min(size.width, size.height) * 0.24f
    val path = Path()
    for (side in intArrayOf(-1, 1)) {
        for (i in 0 until half) {
            val v = max(values[i], e.bars[i] * 0.88f)
            if (side == 1) e.bars[i] = v
            val angle = PI / 2 + side * (i / half.toDouble()) * PI
            val r0 = base + 6 * density
            val r1 = r0 + 3 * density + v * reach
            path.moveTo(cx + (cos(angle) * r0).toFloat(), cy + (sin(angle) * r0).toFloat())
            path.lineTo(cx + (cos(angle) * r1).toFloat(), cy + (sin(angle) * r1).toFloat())
        }
    }
    glowPath(path, glow, light, 2.2f)
    drawCircle(glow.copy(alpha = 0.25f), base + 4 * density, Offset(cx, cy), style = Stroke(6 * density), blendMode = BlendMode.Plus)
}

private fun dbOf(v: Float) = if (v > 1e-9f) 20f * log10(v) else -120f

private fun DrawScope.drawMeters(e: VizEngine, glow: Color, light: Color, text: androidx.compose.ui.text.TextMeasurer) {
    val n = e.n
    val peakWindow = min(n, (e.sampleRate * 0.05f).toInt())
    val rmsWindow = min(n, (e.sampleRate * 0.3f).toInt()).coerceAtLeast(1)
    var pl = 0f; var pr = 0f
    for (i in n - peakWindow until n) { pl = max(pl, abs(e.left[i])); pr = max(pr, abs(e.right[i])) }
    var sl = 0.0; var sr = 0.0; var lr = 0.0
    for (i in n - rmsWindow until n) { sl += e.left[i] * e.left[i]; sr += e.right[i] * e.right[i]; lr += e.left[i] * e.right[i] }
    val now = System.currentTimeMillis()
    e.peakL = max(pl, e.peakL * 0.92f); e.peakR = max(pr, e.peakR * 0.92f)
    e.rmsL = e.rmsL * 0.7f + sqrt(sl / rmsWindow).toFloat() * 0.3f
    e.rmsR = e.rmsR * 0.7f + sqrt(sr / rmsWindow).toFloat() * 0.3f
    if (now - e.holdAt > 1500) { e.holdL = 0f; e.holdR = 0f; e.holdAt = now }
    if (pl > e.holdL) { e.holdL = pl; e.holdAt = now }
    if (pr > e.holdR) { e.holdR = pr; e.holdAt = now }
    if (pl >= 0.999f || pr >= 0.999f) e.clipAt = now
    val correlation = if (sl > 0 && sr > 0) (lr / sqrt(sl * sr)).toFloat() else 0f

    val floor = -60f
    val x0 = size.width * 0.12f
    val width = size.width * 0.66f
    fun xOf(v: Float) = x0 + ((dbOf(v) - floor) / -floor).coerceIn(0f, 1f) * width
    val barH = min(40 * density, size.height * 0.08f)
    val topY = size.height * 0.28f
    val brush = Brush.horizontalGradient(listOf(glow, light, Color(0xFFFF5A5A)), startX = x0, endX = x0 + width)
    val label = TextStyle(color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
    listOf(Triple("L", e.peakL to e.rmsL, e.holdL), Triple("R", e.peakR to e.rmsR, e.holdR)).forEachIndexed { row, (name, pr2, hold) ->
        val y = topY + row * barH * 1.9f
        drawRect(Color.White.copy(alpha = 0.05f), Offset(x0, y), Size(width, barH))
        drawRect(brush, Offset(x0, y), Size(xOf(pr2.first) - x0, barH * 0.3f), blendMode = BlendMode.Plus)
        drawRect(brush, Offset(x0, y + barH * 0.38f), Size(xOf(pr2.second) - x0, barH * 0.62f), blendMode = BlendMode.Plus)
        drawRect(glow.copy(alpha = 0.2f), Offset(x0, y - 3 * density), Size(xOf(pr2.second) - x0, barH + 6 * density), blendMode = BlendMode.Plus)
        drawRect(Color.White, Offset(xOf(hold) - density, y), Size(2 * density, barH))
        drawText(text, name, Offset(x0 - 22 * density, y + barH * 0.3f), label)
        drawText(text, "%.1f dB".format(max(-99f, dbOf(hold))), Offset(x0 + width + 10 * density, y + barH * 0.3f), label)
    }
    val small = TextStyle(color = Color.White.copy(alpha = 0.4f), fontSize = 10.sp)
    var d = -60
    while (d <= 0) {
        val x = x0 + (d - floor) / -floor * width
        drawRect(Color.White.copy(alpha = 0.12f), Offset(x, topY - 8 * density), Size(density, barH * 3.3f))
        drawText(text, "$d", Offset(x - 8 * density, topY + barH * 3.4f), small)
        d += 12
    }
    val clipping = now - e.clipAt < 1500
    drawText(text, "CLIP", Offset(x0, topY - 28 * density), TextStyle(color = if (clipping) Color(0xFFFF5050) else Color.White.copy(alpha = 0.15f), fontSize = 11.sp))
    val cy = topY + barH * 4.6f
    drawRect(Color.White.copy(alpha = 0.05f), Offset(x0, cy), Size(width, 8 * density))
    val cx = x0 + (correlation + 1) / 2 * width
    drawRect(if (correlation < 0) Color(0xFFFF7878) else light, Offset(cx - 3 * density, cy - 4 * density), Size(6 * density, 16 * density), blendMode = BlendMode.Plus)
    drawText(text, "Stereo correlation %.2f".format(correlation), Offset(x0, cy + 18 * density), small)
    if (!e.live) drawText(text, "Waiting for sound…", Offset(x0, size.height * 0.12f), small)
}
