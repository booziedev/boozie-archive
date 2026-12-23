package dev.boozie.archive.playback

import android.content.ComponentName
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.AppScope
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.NowPlayingInput
import dev.boozie.archive.data.PartyState
import dev.boozie.archive.data.Prefs
import dev.boozie.archive.data.Session
import dev.boozie.archive.data.Social
import dev.boozie.archive.data.Track
import dev.boozie.archive.data.friendly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/**
 * Everything the screens need from the player, and the glue around it.
 *
 * Holds a MediaController onto [PlaybackService] for the life of the process,
 * so the play counter, the listening status and listen-along keep working
 * while the app is in the background and only the notification is showing —
 * the same jobs the web player's PlayerContext and PresenceContext do.
 */
object Playback {
    data class UiState(
        val track: Track? = null,
        val isPlaying: Boolean = false,
        val isBuffering: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val queue: List<Track> = emptyList(),
        val index: Int = -1,
        /** Playback order from the current track on, honouring shuffle. */
        val upNext: List<Pair<Int, Track>> = emptyList(),
        val shuffle: Boolean = false,
        val repeat: Int = Player.REPEAT_MODE_OFF,
        val error: String? = null,
        val local: Boolean = false,
        /** Set while this shows another device being remote-controlled ([Devices]). */
        val remoteName: String? = null,
        /** That device's volume, 0–1 (only while remote-controlling). */
        val remoteVolume: Float? = null,
    )

    private val _state = MutableStateFlow(UiState())
    /** This phone's own playback, even while it's a remote for another device. */
    val localState: StateFlow<UiState> = _state.asStateFlow()
    /**
     * What the screens show: this phone's playback, or, while it remote-controls
     * another device, that device's. Every action below goes the same way.
     */
    val state: StateFlow<UiState> = combine(_state, Devices.remoteState) { local, remote -> remote ?: local }
        .stateIn(AppScope, SharingStarted.Eagerly, UiState())

    /** Where this phone's own track is now, to the millisecond. */
    fun positionNow(): Long = controller?.currentPosition?.coerceAtLeast(0) ?: _state.value.positionMs

    private val _party = MutableStateFlow<PartyState?>(null)
    /** The listen-along session this account is hosting or following. */
    val party: StateFlow<PartyState?> = _party.asStateFlow()

    private val _bitPerfectStatus = MutableStateFlow<String?>(null)
    val bitPerfectStatus: StateFlow<String?> = _bitPerfectStatus.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** One-off lines for a snackbar: admin notices, holds, listen-along news. */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private var controller: MediaController? = null
    private lateinit var appContext: Context
    private var ticker: Job? = null
    private var presenceJob: Job? = null
    private var lastCommandAt: String? = null
    private var lastNoticeAt: String? = null
    private var holdUntil: Instant? = null
    private var sentNullStatus = false

    /*
     * Set once this phone has actually played something since the app started.
     * The queue restored from last time sits paused, and reporting it made an
     * idle phone announce its last song, overwriting the device really playing.
     */
    @Volatile var startedThisSession = false
        private set

    fun connect(context: Context) {
        if (controller != null || ::appContext.isInitialized) return
        appContext = context.applicationContext
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            if (c.mediaItemCount == 0) restoreQueue(c)
            publish()
            MediaItems.trackOf(c.currentMediaItem)?.let { onTrackStarted(it) }
            startTicker()
            startPresence()
            Devices.start(appContext)
        }, ContextCompat.getMainExecutor(appContext))

        AppScope.launch { Prefs.replayGain.collect { applyVolume() } }
        AppScope.launch { Prefs.bitPerfect.collect { applyVolume(); applyBitPerfect() } }
    }

    // ------------------------------------------------------------ commands

    fun play(tracks: List<Track>, startIndex: Int = 0, shuffle: Boolean = false, startMs: Long = 0L) {
        if (Devices.routing) {
            val list = tracks.filter { it.id.isNotBlank() }
            return Devices.remotePlay(if (shuffle) list.shuffled() else list, if (shuffle) 0 else startIndex, startMs)
        }
        val c = controller ?: return
        val playable = tracks.filter { it.id.isNotBlank() }
        if (playable.isEmpty()) return
        leaveFollowing()
        val start = if (shuffle) playable.indices.random() else startIndex.coerceIn(0, playable.lastIndex)
        c.shuffleModeEnabled = shuffle
        c.setMediaItems(playable.map(MediaItems::build), start, startMs.coerceAtLeast(0L))
        c.prepare()
        c.play()
    }

    fun playNext(tracks: List<Track>) {
        if (Devices.routing) { Devices.remoteAdd(tracks, next = true); _notices.tryEmit("Playing next there"); return }
        val c = controller ?: return
        if (c.mediaItemCount == 0) return play(tracks)
        c.addMediaItems(c.currentMediaItemIndex + 1, tracks.map(MediaItems::build))
        _notices.tryEmit(if (tracks.size == 1) "Playing next" else "${tracks.size} tracks playing next")
    }

    fun addToQueue(tracks: List<Track>) {
        if (Devices.routing) { Devices.remoteAdd(tracks, next = false); _notices.tryEmit("Added to the queue there"); return }
        val c = controller ?: return
        if (c.mediaItemCount == 0) return play(tracks)
        c.addMediaItems(tracks.map(MediaItems::build))
        _notices.tryEmit(if (tracks.size == 1) "Added to queue" else "${tracks.size} tracks added to queue")
    }

    fun toggle() {
        if (Devices.routing) return Devices.remoteToggle()
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (holdActive()) return
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(0)
            c.play()
        }
    }

    fun next() {
        if (Devices.routing) return Devices.remoteNext()
        controller?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
    }

    /** Back restarts the track after three seconds, like every player. */
    fun previous() {
        if (Devices.routing) return Devices.remotePrevious()
        controller?.seekToPrevious()
    }

    fun seekTo(ms: Long) {
        if (Devices.routing) return Devices.remoteSeek(ms.coerceAtLeast(0))
        controller?.seekTo(ms.coerceAtLeast(0))
    }

    fun skipTo(index: Int) {
        if (Devices.routing) return Devices.remoteJump(index)
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) { c.seekToDefaultPosition(index); c.play() }
    }

    fun removeAt(index: Int) {
        if (Devices.routing) return Devices.remoteRemove(index)
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) c.removeMediaItem(index)
    }

    fun move(from: Int, to: Int) {
        if (Devices.routing) return Devices.remoteMove(from, to)
        val c = controller ?: return
        if (from in 0 until c.mediaItemCount && to in 0 until c.mediaItemCount) c.moveMediaItem(from, to)
    }

    fun clearUpNext() {
        if (Devices.routing) return
        val c = controller ?: return
        val i = c.currentMediaItemIndex
        if (i + 1 < c.mediaItemCount) c.removeMediaItems(i + 1, c.mediaItemCount)
    }

    fun toggleShuffle() {
        if (Devices.routing) return Devices.remoteShuffle()
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    fun setShuffle(on: Boolean) { controller?.shuffleModeEnabled = on }

    fun setRepeat(mode: Int) { controller?.repeatMode = mode }

    fun cycleRepeat() {
        if (Devices.routing) return Devices.remoteRepeat()
        controller?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    fun stop() {
        if (Devices.routing) { if (state.value.isPlaying) Devices.remoteToggle(); return }
        leaveFollowing()
        controller?.let { it.stop(); it.clearMediaItems() }
        Prefs.queueJson = null
        publish()
    }

    // ------------------------------------------------------------ listen-along

    fun listenAlong(userId: String) {
        AppScope.launch {
            runCatching { Api.listenAlong(userId) }
                .onSuccess { party ->
                    _party.value = party
                    if (party != null) {
                        _notices.tryEmit("Listening along with ${party.hostDisplayName ?: party.hostUsername}")
                        follow(party)
                    }
                }
                .onFailure { _notices.tryEmit(it.friendly()) }
        }
    }

    fun leaveFollowing() {
        val p = _party.value ?: return
        if (p.isHost) return
        _party.value = null
        AppScope.launch { runCatching { Api.leaveParty(p.id) } }
    }

    /** Steers this player to the host's: same track, same spot, same pause. */
    private suspend fun follow(party: PartyState) {
        val c = controller ?: return
        val now = party.now
        if (!party.live || now == null) { if (c.isPlaying) c.pause(); return }
        val skew = runCatching {
            Duration.between(Instant.parse(party.positionAt), Instant.parse(party.serverTime)).toMillis() / 1000.0
        }.getOrDefault(0.0)
        val target = now.position + if (now.isPlaying) skew.coerceAtLeast(0.0) else 0.0
        val current = MediaItems.trackOf(c.currentMediaItem)
        if (current?.id != now.trackId) {
            val track = runCatching { Api.track(now.trackId).track }.getOrNull() ?: return
            c.shuffleModeEnabled = false
            c.setMediaItem(MediaItems.build(track), (target * 1000).toLong())
            c.prepare()
        } else if (abs(c.currentPosition / 1000.0 - target) > 3.0) {
            c.seekTo((target * 1000).toLong())
        }
        if (now.isPlaying && !c.isPlaying && !holdActive()) c.play()
        if (!now.isPlaying && c.isPlaying) c.pause()
    }

    // ------------------------------------------------------------ internals

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish()

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val completed = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            AppScope.launch(Core.serial) { runCatching { Core.native.playEnd(completed) } }
            MediaItems.trackOf(mediaItem)?.let { onTrackStarted(it) }
            saveQueue()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                AppScope.launch(Core.serial) { runCatching { Core.native.playEnd(true) } }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val msg = when {
                (error.cause?.message ?: "").contains("403") -> "Playback is on hold for this account right now."
                (error.cause?.message ?: "").contains("401") -> "Your session ended — sign in again."
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
                    "Can't reach the archive. Downloaded tracks still play."
                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
                    "This phone can't decode this file's format."
                else -> "Couldn't play this track (${error.errorCodeName})."
            }
            _state.update { it.copy(error = msg) }
            _notices.tryEmit(msg)
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = saveQueue()
    }

    private fun onTrackStarted(track: Track) {
        val json = Core.json.encodeToString(track)
        AppScope.launch(Core.serial) { runCatching { Core.native.playBegin(json) } }
        _state.update { it.copy(error = null) }
        applyVolume()
        applyBitPerfect()
    }

    private fun publish() {
        val c = controller ?: return
        val count = c.mediaItemCount
        val queue = (0 until count).mapNotNull { MediaItems.trackOf(c.getMediaItemAt(it)) }
        val index = c.currentMediaItemIndex
        val upNext = buildList {
            val timeline = c.currentTimeline
            if (!timeline.isEmpty && index != C.INDEX_UNSET) {
                var i = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
                var guard = 0
                while (i != C.INDEX_UNSET && guard++ < 500) {
                    MediaItems.trackOf(c.getMediaItemAt(i))?.let { add(i to it) }
                    i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
                }
            }
        }
        val current = MediaItems.trackOf(c.currentMediaItem)
        if (c.isPlaying) startedThisSession = true
        _state.update {
            it.copy(
                track = current,
                isPlaying = c.isPlaying,
                isBuffering = c.playbackState == Player.STATE_BUFFERING,
                positionMs = c.currentPosition.coerceAtLeast(0),
                durationMs = c.duration.takeIf { d -> d != C.TIME_UNSET && d > 0 }
                    ?: ((current?.duration ?: 0.0) * 1000).toLong(),
                queue = queue,
                index = index,
                upNext = upNext,
                shuffle = c.shuffleModeEnabled,
                repeat = c.repeatMode,
                local = c.currentMediaItem?.localConfiguration?.uri?.scheme == "file" ||
                    (current != null && dev.boozie.archive.data.Downloads.ids.value.contains(current.id)),
            )
        }
        Devices.nudge()
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = AppScope.launch {
            while (isActive) {
                delay(500)
                val c = controller ?: continue
                _state.update {
                    it.copy(
                        positionMs = c.currentPosition.coerceAtLeast(0),
                        durationMs = c.duration.takeIf { d -> d != C.TIME_UNSET && d > 0 } ?: it.durationMs,
                        isPlaying = c.isPlaying,
                    )
                }
                if (c.isPlaying) {
                    val pos = c.currentPosition / 1000.0
                    val dur = c.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.div(1000.0) ?: 0.0
                    launch(Core.serial) { runCatching { Core.native.playTick(pos, dur) } }
                }
                if (holdActive() && c.isPlaying) c.pause()
            }
        }
    }

    /**
     * Listening status (heartbeat) and the live poll, on the site's timings:
     * a heartbeat every 20 s (5 s while hosting a listen-along), the live poll
     * every 20 s while idle and every 3 s while following someone.
     */
    private fun startPresence() {
        presenceJob?.cancel()
        presenceJob = AppScope.launch {
            var lastBeat = 0L
            var lastLive = 0L
            while (isActive) {
                delay(1000)
                if (Session.state.value !is Session.State.SignedIn) continue
                val c = controller ?: continue
                val following = _party.value?.let { !it.isHost } == true
                val hosting = _party.value?.isHost == true
                val nowMs = System.currentTimeMillis()

                val beatEvery = if (hosting) 5_000 else 20_000
                if (!following && nowMs - lastBeat >= beatEvery) {
                    lastBeat = nowMs
                    if (c.isPlaying) startedThisSession = true
                    val track = MediaItems.trackOf(c.currentMediaItem)?.takeIf { startedThisSession }
                    val input = track?.let {
                        NowPlayingInput(
                            trackId = it.id,
                            title = it.title,
                            artist = it.artist,
                            album = it.album.ifBlank { null },
                            albumId = it.albumId.ifBlank { null },
                            coverId = it.artId,
                            duration = it.duration,
                            position = c.currentPosition / 1000.0,
                            isPlaying = c.isPlaying,
                        )
                    }
                    if (input != null || !sentNullStatus) {
                        runCatching { Api.heartbeat(input) }.onSuccess { r ->
                            sentNullStatus = input == null
                            if (r.party?.isHost == true || _party.value?.isHost == true) _party.value = r.party
                        }
                    }
                }

                val liveEvery = if (following) 3_000 else if (dev.boozie.archive.AppVisibility.foreground) 15_000 else 30_000
                if (nowMs - lastLive >= liveEvery) {
                    lastLive = nowMs
                    runCatching { Api.presenceLive() }.onSuccess { live ->
                        Social.setStatuses(live.statuses)
                        holdUntil = live.hold?.until?.let { runCatching { Instant.parse(it) }.getOrNull() }
                        if (holdActive() && c.isPlaying) {
                            c.pause()
                            _notices.tryEmit(live.hold?.reason?.let { "Playback paused by an admin: $it" } ?: "Playback paused by an admin.")
                        }
                        if (live.command != null && live.commandAt != null && live.commandAt != lastCommandAt) {
                            val first = lastCommandAt == null
                            lastCommandAt = live.commandAt
                            // A stale command from before the app opened is ignored.
                            if (!first || isRecent(live.commandAt)) {
                                when (live.command) {
                                    "skip" -> next()
                                    "stop" -> c.pause()
                                }
                            }
                        }
                        if (live.notice != null && live.noticeAt != null && live.noticeAt != lastNoticeAt) {
                            val first = lastNoticeAt == null
                            lastNoticeAt = live.noticeAt
                            if (!first || isRecent(live.noticeAt)) _notices.tryEmit(live.notice)
                        }
                        val party = live.party
                        if (following || (party != null && !party.isHost)) {
                            _party.value = party
                            if (party != null && !party.isHost) follow(party)
                            if (party == null && following) _notices.tryEmit("The listen-along ended.")
                        } else if (party?.isHost == true) {
                            _party.value = party
                        } else if (_party.value?.isHost == true && party == null) {
                            _party.value = null
                        }
                    }
                }
            }
        }
    }

    private fun isRecent(iso: String): Boolean =
        runCatching { Duration.between(Instant.parse(iso), Instant.now()).seconds < 60 }.getOrDefault(false)

    private fun holdActive(): Boolean = holdUntil?.isAfter(Instant.now()) == true

    /**
     * ReplayGain as plain volume, and only ever downwards: a positive gain
     * would need more than full scale, and the peak keeps it from clipping.
     * Off by default — any gain means the samples are no longer the file's —
     * and always off in bit-perfect mode.
     */
    private fun applyVolume() {
        val c = controller ?: return
        val track = MediaItems.trackOf(c.currentMediaItem)
        val mode = Prefs.replayGain.value
        if (mode == "off" || Prefs.bitPerfect.value || track == null) { c.volume = 1f; return }
        val rg = track.replayGain
        val gain = (if (mode == "album") rg?.albumGainDb ?: rg?.trackGainDb else rg?.trackGainDb) ?: 0.0
        var factor = 10.0.pow(gain / 20.0)
        rg?.trackPeak?.takeIf { it > 0 }?.let { factor = min(factor, 1.0 / it) }
        c.volume = factor.coerceIn(0.05, 1.0).toFloat()
    }

    /**
     * Bit-perfect output to a USB DAC (Android 14+): asks the system to hand
     * this app's audio to the DAC unmixed and unresampled, at the track's own
     * sample rate. Only a float mixer is accepted, because that's the format
     * the player writes (see PlaybackService); a DAC without one is reported,
     * not forced.
     */
    private fun applyBitPerfect() {
        if (!::appContext.isInitialized) return
        if (Build.VERSION.SDK_INT < 34) {
            _bitPerfectStatus.value = if (Prefs.bitPerfect.value) "Needs Android 14 or newer." else null
            return
        }
        bitPerfect34()
    }

    @androidx.annotation.RequiresApi(34)
    private fun bitPerfect34() {
        val am = appContext.getSystemService(AudioManager::class.java) ?: return
        val attrs = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val usb = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        if (!Prefs.bitPerfect.value) {
            usb?.let { runCatching { am.clearPreferredMixerAttributes(attrs, it) } }
            _bitPerfectStatus.value = null
            return
        }
        if (usb == null) { _bitPerfectStatus.value = "Plug in a USB DAC to use bit-perfect output."; return }
        val rate = MediaItems.trackOf(controller?.currentMediaItem)?.sampleRate
        val candidates = runCatching { am.getSupportedMixerAttributes(usb) }.getOrDefault(emptyList())
            .filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
            .filter { it.format.encoding == AudioFormat.ENCODING_PCM_FLOAT }
        val pick = candidates.firstOrNull { rate != null && it.format.sampleRate == rate }
        _bitPerfectStatus.value = if (pick != null && runCatching { am.setPreferredMixerAttributes(attrs, usb, pick) }.getOrDefault(false)) {
            "Bit-perfect to ${usb.productName}: ${pick.format.sampleRate / 1000.0} kHz"
        } else {
            runCatching { am.clearPreferredMixerAttributes(attrs, usb) }
            if (candidates.isEmpty()) "${usb.productName} doesn't offer bit-perfect output."
            else "${usb.productName} can't do ${rate?.let { "${it / 1000.0} kHz" } ?: "this rate"} bit-perfect."
        }
    }

    // ------------------------------------------------------------ queue persistence

    @Serializable
    private data class SavedQueue(val tracks: List<Track>, val index: Int, val positionMs: Long)

    private fun saveQueue() {
        val c = controller ?: return
        val tracks = (0 until c.mediaItemCount).mapNotNull { MediaItems.trackOf(c.getMediaItemAt(it)) }.filter { !it.isRadio }
        if (tracks.isEmpty()) { Prefs.queueJson = null; return }
        val saved = SavedQueue(tracks.take(500), c.currentMediaItemIndex.coerceAtLeast(0), c.currentPosition)
        AppScope.launch(Dispatchers.Default) {
            val json = Core.json.encodeToString(saved)
            withContext(Dispatchers.Main) { Prefs.queueJson = json }
        }
    }

    private fun restoreQueue(c: MediaController) {
        val raw = Prefs.queueJson ?: return
        val saved = runCatching { Core.json.decodeFromString<SavedQueue>(raw) }.getOrNull() ?: return
        if (saved.tracks.isEmpty()) return
        // Not prepared: nothing streams until play is pressed (toggle prepares).
        c.setMediaItems(saved.tracks.map(MediaItems::build), saved.index.coerceIn(0, saved.tracks.lastIndex), saved.positionMs)
    }
}
