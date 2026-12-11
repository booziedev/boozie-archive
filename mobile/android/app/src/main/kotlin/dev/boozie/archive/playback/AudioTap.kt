package dev.boozie.archive.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The visualizer's view of the audio: a copy of the decoded samples, kept for
 * a few seconds and lined up with what's actually coming out of the speaker.
 *
 * It sits in front of the real audio sink and only *reads* each buffer on the
 * way past (through a duplicate, so the original's position is untouched), so
 * the samples the sink plays are exactly the ones it would have played without
 * it — float output and bit-perfect mode are unaffected. Every read is guarded:
 * a problem here may blank the visualizer, never the music.
 *
 * Buffers reach the sink ahead of time (it keeps a few hundred milliseconds
 * queued), so samples are filed by their presentation time and the visualizer
 * asks for the ones at the sink's own playback position, not the newest.
 */
@OptIn(UnstableApi::class)
object AudioTap {
    private const val CAPACITY = 1 shl 18 // frames: ~1.4 s at 192 kHz, ~6 s at 44.1 kHz
    private val left = FloatArray(CAPACITY)
    private val right = FloatArray(CAPACITY)
    private val lock = Any()

    private var written = 0L
    private var baseFrame = 0L
    private var baseTimeUs = 0L
    private var expectedNextUs = Long.MIN_VALUE

    @Volatile var sampleRate = 44100
        private set
    private var encoding = C.ENCODING_INVALID
    private var channels = 2

    @Volatile private var anchorPositionUs = Long.MIN_VALUE
    @Volatile private var anchorNanos = 0L
    @Volatile private var playing = false

    /** The newest `count` frames at the playback position, into `outL`/`outR`. False if nothing yet. */
    fun read(outL: FloatArray, outR: FloatArray, count: Int): Boolean {
        val anchor = anchorPositionUs
        synchronized(lock) {
            if (anchor == Long.MIN_VALUE || written < count) {
                outL.fill(0f, 0, count); outR.fill(0f, 0, count)
                return false
            }
            val now = anchor + if (playing) (System.nanoTime() - anchorNanos) / 1000 else 0
            var end = baseFrame + (now - baseTimeUs) * sampleRate / 1_000_000
            end = end.coerceIn(maxOf(count.toLong(), written - CAPACITY + count), written)
            val start = end - count
            for (i in 0 until count) {
                val idx = ((start + i) and (CAPACITY - 1).toLong()).toInt()
                outL[i] = left[idx]
                outR[i] = right[idx]
            }
            return true
        }
    }

    private fun reset() = synchronized(lock) {
        written = 0L; baseFrame = 0L; baseTimeUs = 0L; expectedNextUs = Long.MIN_VALUE
        anchorPositionUs = Long.MIN_VALUE
    }

    private fun configure(format: Format) {
        synchronized(lock) {
            encoding = format.pcmEncoding
            channels = format.channelCount.coerceAtLeast(1)
            if (format.sampleRate > 0) sampleRate = format.sampleRate
        }
        reset()
    }

    private fun capture(buffer: ByteBuffer, presentationTimeUs: Long) {
        val bytes = when (encoding) {
            C.ENCODING_PCM_8BIT -> 1
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> return // compressed passthrough or an encoding we don't read
        }
        val data = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val frameBytes = bytes * channels
        val frames = data.remaining() / frameBytes
        if (frames <= 0) return
        synchronized(lock) {
            // A jump in time (a seek, a new track) starts a new timeline.
            if (expectedNextUs == Long.MIN_VALUE || kotlin.math.abs(presentationTimeUs - expectedNextUs) > 30_000) {
                baseFrame = written
                baseTimeUs = presentationTimeUs
            }
            val base = data.position()
            for (f in 0 until frames) {
                val p = base + f * frameBytes
                val l = sample(data, p, bytes)
                val r = if (channels > 1) sample(data, p + bytes, bytes) else l
                val idx = (written and (CAPACITY - 1).toLong()).toInt()
                left[idx] = l
                right[idx] = r
                written++
            }
            expectedNextUs = presentationTimeUs + frames * 1_000_000L / sampleRate
        }
    }

    private fun sample(data: ByteBuffer, at: Int, bytes: Int): Float = when (bytes) {
        1 -> ((data.get(at).toInt() and 0xFF) - 128) / 128f
        2 -> data.getShort(at) / 32768f
        3 -> {
            val v = (data.get(at).toInt() and 0xFF) or ((data.get(at + 1).toInt() and 0xFF) shl 8) or (data.get(at + 2).toInt() shl 16)
            v / 8388608f
        }
        else -> if (encoding == C.ENCODING_PCM_FLOAT) data.getFloat(at) else data.getInt(at) / 2147483648f
    }

    /** Wraps the real sink. Everything is passed through unchanged. */
    class Sink(sink: AudioSink) : ForwardingAudioSink(sink) {
        private var lastBuffer: ByteBuffer? = null
        private var lastTimeUs = Long.MIN_VALUE

        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            runCatching { AudioTap.configure(inputFormat) }
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            // The same buffer comes back until the sink has taken all of it; read it once.
            if (buffer !== lastBuffer || presentationTimeUs != lastTimeUs) {
                lastBuffer = buffer
                lastTimeUs = presentationTimeUs
                runCatching { capture(buffer, presentationTimeUs) }
            }
            val handled = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            runCatching {
                val position = super.getCurrentPositionUs(false)
                if (position != AudioSink.CURRENT_POSITION_NOT_SET) {
                    anchorPositionUs = position
                    anchorNanos = System.nanoTime()
                }
            }
            return handled
        }

        override fun play() { playing = true; super.play() }
        override fun pause() { playing = false; super.pause() }
        override fun flush() { runCatching { AudioTap.reset() }; super.flush() }
        override fun reset() { playing = false; runCatching { AudioTap.reset() }; super.reset() }
    }
}
