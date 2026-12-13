package dev.boozie.archive.playback

import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.media3.common.Player
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.AppScope
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Device
import dev.boozie.archive.data.DeviceCommand
import dev.boozie.archive.data.DeviceState
import dev.boozie.archive.data.Prefs
import dev.boozie.archive.data.Session
import dev.boozie.archive.data.Track
import dev.boozie.archive.data.friendly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Remote control between the member's own devices — the twin of the site's
 * context/DevicesContext.tsx, against the same API (backend lib/devices.ts).
 *
 *  1. Being a device: this phone reports itself and what it's playing, and
 *     carries out commands sent by another device of the same account. It
 *     checks in every 15 s, every second while it's being controlled, and
 *     soon after anything changes here.
 *
 *  2. Being a remote: pick another device and [Playback] drives it instead —
 *     its state becomes the one every screen shows ([remoteState]), and every
 *     play, skip and queue action becomes a command. The phone's own audio
 *     pauses meanwhile.
 */
object Devices {
    private const val QUEUE_WINDOW = 300
    private const val QUEUE_BEHIND = 50

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    /** The member's devices seen recently, this one included. */
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _controlling = MutableStateFlow<Device?>(null)
    /** The device being remote-controlled, or null while this phone plays. */
    val controlling: StateFlow<Device?> = _controlling.asStateFlow()

    private val _name = MutableStateFlow(defaultName())
    val name: StateFlow<String> = _name.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** What every screen shows while this phone is a remote; null otherwise. */
    internal val remoteState = MutableStateFlow<Playback.UiState?>(null)

    val id: String get() = Prefs.deviceId

    /** True while a command from another device is being carried out here. */
    private var executing = false
    private var controlled = false
    private var started = false
    private val nudges = Channel<Unit>(Channel.CONFLATED)
    private var watchers = 0
    private var pollJob: Job? = null
    private var tickJob: Job? = null
    private var receivedAt = 0L
    private var lastReportedAt = ""
    private val trackCache = HashMap<String, Track>()
    private var optimistic: Pair<Long, DeviceState>? = null

    fun defaultName(): String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android phone"

    // ------------------------------------------------------------ 1. being a device

    fun start(context: Context) {
        if (started) return
        started = true
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager = audio
        AppScope.launch {
            delay(1500)
            while (isActive) {
                val wait = runCatching { reportOnce() }.getOrNull()
                    ?: 15_000L
                // Sleeps until the next check-in, or until something changes here.
                withTimeoutOrNull(wait) { nudges.receive(); delay(400) }
            }
        }
    }

    /** Something changed on this phone: tell the server soon. */
    fun nudge() { nudges.trySend(Unit) }

    private var audioManager: AudioManager? = null

    private fun volume(): Double {
        val a = audioManager ?: return 1.0
        val max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return a.getStreamVolume(AudioManager.STREAM_MUSIC).toDouble() / max
    }

    private fun setVolume(value: Double) {
        val a = audioManager ?: return
        val max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        runCatching { a.setStreamVolume(AudioManager.STREAM_MUSIC, (value.coerceIn(0.0, 1.0) * max).roundToInt(), 0) }
    }

    /** One check-in. Returns how long to wait before the next. */
    private suspend fun reportOnce(): Long {
        if (Session.state.value !is Session.State.SignedIn) return 15_000
        val controllable = Prefs.controllable.value
        val state = if (controllable) withContext(Dispatchers.Main) { buildState() } else null
        val body = buildJsonObject {
            put("deviceId", id)
            put("name", defaultName())
            put("kind", "android")
            put("controllable", controllable)
            if (state != null) put("state", Core.json.encodeToJsonElement(DeviceState.serializer(), state))
        }.toString()
        val result = Api.reportDevice(body)
        _name.value = result.name.ifBlank { defaultName() }
        controlled = result.controlled
        if (result.commands.isNotEmpty()) {
            for (command in result.commands) runCatching { execute(command) }
            return 250 // report the result straight back
        }
        return if (controlled) 1000 else 15_000
    }

    private fun buildState(): DeviceState? {
        val s = Playback.localState.value
        // A queue restored from last time isn't playing anything until it's started here.
        if (!Playback.startedThisSession) return null
        val track = s.track ?: return null
        val offset = (s.index - QUEUE_BEHIND).coerceAtLeast(0)
        return DeviceState(
            trackId = track.id,
            title = track.title,
            artist = track.artist,
            album = track.album,
            albumId = track.albumId.ifBlank { null },
            coverId = track.artId,
            durationMs = s.durationMs,
            positionMs = Playback.positionNow(),
            playing = s.isPlaying,
            volume = volume(),
            shuffle = s.shuffle,
            repeat = when (s.repeat) { Player.REPEAT_MODE_ALL -> "all"; Player.REPEAT_MODE_ONE -> "one"; else -> "off" },
            queue = s.queue.drop(offset).take(QUEUE_WINDOW).map {
                dev.boozie.archive.data.DeviceQueueItem(it.id, it.title, it.artist, it.artId)
            },
            offset = offset,
            index = s.index - offset,
        )
    }

    private fun JsonObject?.long(key: String) = this?.get(key)?.jsonPrimitive?.longOrNull ?: 0L
    private fun JsonObject?.int(key: String) = long(key).toInt()
    private fun JsonObject?.ids(key: String): List<String> =
        runCatching { this?.get(key)?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrNull() ?: emptyList()

    private suspend fun execute(command: DeviceCommand) {
        val a = command.args
        when (command.command) {
            "playTracks" -> {
                val ids = a.ids("trackIds")
                val tracks = Api.lookupTracks(ids)
                if (tracks.isEmpty()) return
                val wanted = ids.getOrNull(a.int("index"))
                val start = tracks.indexOfFirst { it.id == wanted }.coerceAtLeast(0)
                asLocal { Playback.play(tracks, start, startMs = a.long("positionMs")) }
            }
            "queueAdd" -> {
                val tracks = Api.lookupTracks(a.ids("trackIds"))
                val next = a?.get("next")?.jsonPrimitive?.booleanOrNull == true
                asLocal { if (next) Playback.playNext(tracks) else Playback.addToQueue(tracks) }
            }
            else -> asLocal {
                val s = Playback.localState.value
                when (command.command) {
                    "play" -> if (!s.isPlaying) Playback.toggle()
                    "pause" -> if (s.isPlaying) Playback.toggle()
                    "toggle" -> Playback.toggle()
                    "next" -> Playback.next()
                    "previous" -> Playback.previous()
                    "seek" -> Playback.seekTo(a.long("positionMs"))
                    "volume" -> setVolume(a?.get("value")?.jsonPrimitive?.doubleOrNull ?: 1.0)
                    "shuffle" -> Playback.setShuffle(a?.get("on")?.jsonPrimitive?.booleanOrNull == true)
                    "repeat" -> Playback.setRepeat(
                        when (a?.get("mode")?.jsonPrimitive?.contentOrNull) {
                            "all" -> Player.REPEAT_MODE_ALL; "one" -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF
                        },
                    )
                    "jump" -> Playback.skipTo(a.int("index"))
                    "queueRemove" -> Playback.removeAt(a.int("index"))
                    "queueMove" -> Playback.move(a.int("from"), a.int("to"))
                }
            }
        }
    }

    /** Runs [block] against this phone's own player, even while it's a remote. */
    private suspend fun asLocal(block: () -> Unit) = withContext(Dispatchers.Main) {
        executing = true
        try { block() } finally { executing = false }
    }

    // ------------------------------------------------------------ 2. being a remote

    /** True when a [Playback] action should go to the controlled device instead. */
    internal val routing: Boolean get() = _controlling.value != null && !executing

    /** Keeps the device list fresh while something is showing it. */
    fun watch(on: Boolean) {
        watchers = (watchers + if (on) 1 else -1).coerceAtLeast(0)
        ensurePolling()
    }

    private fun ensurePolling() {
        val needed = watchers > 0 || _controlling.value != null
        if (!needed) { pollJob?.cancel(); pollJob = null; return }
        if (pollJob?.isActive == true) return
        pollJob = AppScope.launch {
            var goneSince = 0L
            while (isActive) {
                runCatching { Api.devices() }.onSuccess { list ->
                    _devices.value = list
                    val target = _controlling.value
                    if (target != null) {
                        val fresh = list.firstOrNull { it.id == target.id && it.id != id }
                        if (fresh == null) {
                            if (goneSince == 0L) goneSince = System.currentTimeMillis()
                            if (System.currentTimeMillis() - goneSince > 8000) {
                                control(null)
                                _error.value = "That device went away, so you're back on this phone."
                            }
                        } else {
                            goneSince = 0L
                            _controlling.value = fresh
                            onRemoteState(fresh.state)
                        }
                    }
                }
                delay(if (_controlling.value != null) 1000 else 3000)
                if (watchers == 0 && _controlling.value == null) break
            }
        }
    }

    fun control(deviceId: String?) {
        _error.value = null
        val target = deviceId?.let { did -> _devices.value.firstOrNull { it.id == did && it.id != id } }
        if (target == null) {
            _controlling.value = null
            remoteState.value = null
            tickJob?.cancel()
            ensurePolling()
            return
        }
        // This phone goes quiet while it's a remote.
        if (Playback.localState.value.isPlaying) AppScope.launch { asLocal { Playback.toggle() } }
        _controlling.value = target
        onRemoteState(target.state)
        ensurePolling()
        tickJob?.cancel()
        tickJob = AppScope.launch {
            while (isActive && _controlling.value != null) { delay(500); publishRemote() }
        }
    }

    private fun onRemoteState(state: DeviceState?) {
        if (state != null && state.reportedAt != lastReportedAt) {
            lastReportedAt = state.reportedAt
            receivedAt = System.currentTimeMillis()
            val missing = state.queue.map { it.id }.filter { it !in trackCache }
            if (missing.isNotEmpty()) AppScope.launch {
                runCatching { Api.lookupTracks(missing) }.onSuccess { list ->
                    list.forEach { trackCache[it.id] = it }
                    publishRemote()
                }
            }
        }
        publishRemote()
    }

    private fun currentRemote(): DeviceState? {
        val reported = _controlling.value?.state ?: return null
        val pending = optimistic
        return if (pending != null && System.currentTimeMillis() - pending.first < 2500) pending.second else reported
    }

    private fun positionOf(s: DeviceState, since: Long): Long {
        val ms = s.positionMs + if (s.playing) System.currentTimeMillis() - since else 0
        return if (s.durationMs > 0) ms.coerceIn(0, s.durationMs) else ms.coerceAtLeast(0)
    }

    private fun stub(id: String, title: String, artist: String, coverId: String?) =
        Track(id = id, title = title.ifBlank { "Untitled" }, artist = artist, coverId = coverId)

    private fun publishRemote() {
        val target = _controlling.value ?: run { remoteState.value = null; return }
        val s = currentRemote()
        if (s == null || s.trackId == null) {
            remoteState.value = Playback.UiState()
            return
        }
        val since = optimistic?.takeIf { System.currentTimeMillis() - it.first < 2500 }?.first ?: receivedAt
        val queue = s.queue.map { trackCache[it.id] ?: stub(it.id, it.title, it.artist, it.coverId) }
        val track = trackCache[s.trackId] ?: Track(
            id = s.trackId, title = s.title.ifBlank { "Untitled" }, artist = s.artist, album = s.album,
            albumId = s.albumId ?: "", coverId = s.coverId, duration = s.durationMs / 1000.0,
        )
        remoteState.value = Playback.UiState(
            track = track,
            isPlaying = s.playing,
            positionMs = positionOf(s, since),
            durationMs = s.durationMs,
            queue = queue,
            index = s.index,
            upNext = queue.withIndex().drop(s.index + 1).map { it.index to it.value },
            shuffle = s.shuffle,
            repeat = when (s.repeat) { "all" -> Player.REPEAT_MODE_ALL; "one" -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF },
            remoteName = target.name,
        )
    }

    private fun send(command: String, args: JsonObject? = null, change: ((DeviceState) -> DeviceState)? = null) {
        val target = _controlling.value ?: return
        val now = currentRemote()
        if (change != null && now != null) {
            val since = optimistic?.takeIf { System.currentTimeMillis() - it.first < 2500 }?.first ?: receivedAt
            optimistic = System.currentTimeMillis() to change(now.copy(positionMs = positionOf(now, since)))
            publishRemote()
        }
        AppScope.launch {
            runCatching { Api.sendDeviceCommand(target.id, command, args) }
                .onFailure { _error.value = it.friendly() }
        }
    }

    private val offset get() = _controlling.value?.state?.offset ?: 0

    internal fun remotePlay(tracks: List<Track>, startIndex: Int, startMs: Long = 0) {
        if (tracks.isEmpty()) return
        val from = (startIndex - 100).coerceAtMost(tracks.size - 500).coerceAtLeast(0)
        val slice = tracks.drop(from).take(500)
        send("playTracks", buildJsonObject {
            put("trackIds", JsonArray(slice.map { JsonPrimitive(it.id) }))
            put("index", startIndex - from)
            put("positionMs", startMs)
        })
    }

    internal fun remoteToggle() = send("toggle") { it.copy(playing = !it.playing) }
    internal fun remoteNext() = send("next")
    internal fun remotePrevious() = send("previous")
    internal fun remoteSeek(ms: Long) = send("seek", buildJsonObject { put("positionMs", ms) }) { it.copy(positionMs = ms) }
    internal fun remoteJump(index: Int) = send("jump", buildJsonObject { put("index", index + offset) })
    internal fun remoteRemove(index: Int) = send("queueRemove", buildJsonObject { put("index", index + offset) })
    internal fun remoteMove(from: Int, to: Int) = send("queueMove", buildJsonObject { put("from", from + offset); put("to", to + offset) })
    internal fun remoteShuffle() {
        val on = !(currentRemote()?.shuffle ?: false)
        send("shuffle", buildJsonObject { put("on", on) }) { it.copy(shuffle = on) }
    }
    internal fun remoteRepeat() {
        val mode = when (currentRemote()?.repeat) { "off" -> "all"; "all" -> "one"; else -> "off" }
        send("repeat", buildJsonObject { put("mode", mode) }) { it.copy(repeat = mode) }
    }
    internal fun remoteAdd(tracks: List<Track>, next: Boolean) = send("queueAdd", buildJsonObject {
        put("trackIds", JsonArray(tracks.take(500).map { JsonPrimitive(it.id) }))
        put("next", next)
    })
    fun remoteVolume(value: Double) = send("volume", buildJsonObject { put("value", value) }) { it.copy(volume = value) }
    fun remoteVolumeNow(): Double? = currentRemote()?.volume

    /** Continue another device's queue on this phone, from the same spot, and stop it there. */
    fun playHere(device: Device) {
        val s = device.state ?: return
        val trackId = s.trackId ?: return
        val since = if (device.id == _controlling.value?.id) receivedAt else
            runCatching { Instant.parse(s.reportedAt).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
        val startMs = positionOf(s, since)
        AppScope.launch {
            val ids = s.queue.map { it.id }
            val tracks = ids.mapNotNull { trackCache[it] }.takeIf { it.size == ids.size }
                ?: runCatching { Api.lookupTracks(ids) }.getOrElse { _error.value = it.friendly(); return@launch }
            if (tracks.isEmpty()) return@launch
            val start = tracks.indexOfFirst { it.id == trackId }.coerceAtLeast(0)
            control(null)
            asLocal { Playback.play(tracks, start, startMs = startMs) }
            runCatching { Api.sendDeviceCommand(device.id, "pause") }
        }
    }

    suspend fun rename(deviceId: String, newName: String) {
        val device = Api.renameDevice(deviceId, newName)
        if (deviceId == id) _name.value = device.name
        runCatching { _devices.value = Api.devices() }
    }

    suspend fun forget(deviceId: String) {
        Api.forgetDevice(deviceId)
        if (_controlling.value?.id == deviceId) control(null)
        runCatching { _devices.value = Api.devices() }
    }

    /** Signed out: stop being a remote, forget what was listed. */
    fun reset() {
        control(null)
        _devices.value = emptyList()
        trackCache.clear()
    }
}
