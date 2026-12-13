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
import dev.boozie.archive.data.DeviceQueueItem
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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Remote control between the member's own devices — the twin of the site's
 * context/DevicesContext.tsx, against the same API (backend lib/devices.ts).
 *
 *  1. Being a device: this phone keeps one long-poll open that the server
 *     answers the moment a command arrives, carries it out, and reports its
 *     state straight back. It also checks in every 15 s and soon after
 *     anything changes here.
 *
 *  2. Being a remote: pick another device and [Playback] drives it instead —
 *     its state becomes the one every screen shows ([remoteState]), and every
 *     play, skip and queue action becomes a command. Each action shows at once
 *     as a prediction that stays until the device reports that command done.
 *     The device list is long-polled, so its reports arrive as they're made.
 *     The phone's own audio pauses meanwhile.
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
    private var started = false
    private val nudges = Channel<Long>(Channel.CONFLATED)
    private var watchers = 0
    private var listJob: Job? = null
    private var tickJob: Job? = null
    private var receivedAt = 0L
    private var lastReportedAt = ""
    private val trackCache = HashMap<String, Track>()
    /** The last command carried out here, reported so a remote can drop its prediction. */
    @Volatile private var ack: String? = null

    /** What the remote shows right after an action, until the device confirms it. */
    private data class Prediction(val state: DeviceState, val at: Long, val commandId: String?)
    @Volatile private var prediction: Prediction? = null

    fun defaultName(): String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android phone"

    // ------------------------------------------------------------ 1. being a device

    private var audioManager: AudioManager? = null

    fun start(context: Context) {
        if (started) return
        started = true
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // Check-ins: state for remotes, and the fallback route for commands.
        AppScope.launch {
            delay(800)
            while (isActive) {
                runCatching { reportOnce() }
                // Sleeps until the next check-in, or until something changes here.
                val soon = withTimeoutOrNull(15_000L) { nudges.receive() }
                if (soon != null) delay(soon)
            }
        }

        // The command long-poll: the server answers it the moment a command arrives.
        AppScope.launch {
            delay(1500)
            var backoff = 1000L
            while (isActive) {
                if (Session.state.value !is Session.State.SignedIn || !Prefs.controllable.value) { delay(3000); continue }
                runCatching { Api.waitCommands(id) }
                    .onSuccess { commands ->
                        backoff = 1000L
                        runAll(commands)
                    }
                    .onFailure {
                        delay(backoff)
                        backoff = (backoff * 2).coerceAtMost(15_000L)
                    }
            }
        }
    }

    /** Something changed on this phone: tell the server shortly. */
    fun nudge(delayMs: Long = 150) { nudges.trySend(delayMs) }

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

    private suspend fun reportOnce() {
        if (Session.state.value !is Session.State.SignedIn) return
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
        runAll(result.commands)
    }

    /** Carries out commands in order, then reports straight back. */
    private suspend fun runAll(commands: List<DeviceCommand>) {
        if (commands.isEmpty()) return
        for (command in commands) {
            runCatching { execute(command) }
            ack = command.id
        }
        // A beat for the player to apply the change before the report describes it.
        nudge(120)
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
            queue = s.queue.drop(offset).take(QUEUE_WINDOW).map { DeviceQueueItem(it.id, it.title, it.artist, it.artId) },
            offset = offset,
            index = s.index - offset,
            ack = ack,
        )
    }

    private fun JsonObject?.long(key: String) = this?.get(key)?.jsonPrimitive?.longOrNull ?: 0L
    private fun JsonObject?.int(key: String) = long(key).toInt()
    private fun JsonObject?.ids(key: String): List<String> =
        runCatching { this?.get(key)?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrNull() ?: emptyList()

    /** The tracks a command carries (the server sends them along), or looked up if it didn't. */
    private suspend fun tracksOf(args: JsonObject?): List<Track> {
        val sent = args?.get("tracks")
        if (sent is JsonArray) {
            runCatching { Core.json.decodeFromJsonElement(ListSerializer(Track.serializer()), sent) }.getOrNull()?.let { return it }
        }
        return Api.lookupTracks(args.ids("trackIds"))
    }

    private suspend fun execute(command: DeviceCommand) {
        val a = command.args
        when (command.command) {
            "playTracks" -> {
                val ids = a.ids("trackIds")
                val tracks = tracksOf(a)
                if (tracks.isEmpty()) return
                val wanted = ids.getOrNull(a.int("index"))
                val start = tracks.indexOfFirst { it.id == wanted }.coerceAtLeast(0)
                asLocal { Playback.play(tracks, start, startMs = a.long("positionMs")) }
            }
            "queueAdd" -> {
                val tracks = tracksOf(a)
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
        ensureListening()
    }

    /** Long-polls the device list while a remote or the list is showing. */
    private fun ensureListening() {
        val needed = watchers > 0 || _controlling.value != null
        if (!needed) { listJob?.cancel(); listJob = null; return }
        if (listJob?.isActive == true) return
        listJob = AppScope.launch {
            var version: Long? = null
            var goneSince = 0L
            while (isActive && (watchers > 0 || _controlling.value != null)) {
                runCatching { Api.devicesWait(version) }
                    .onSuccess { envelope ->
                        version = envelope.version
                        _devices.value = envelope.devices
                        val target = _controlling.value
                        if (target != null) {
                            val fresh = envelope.devices.firstOrNull { it.id == target.id && it.id != id }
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
                    .onFailure {
                        version = null
                        delay(2000)
                    }
            }
        }
    }

    fun control(deviceId: String?) {
        _error.value = null
        prediction = null
        val target = deviceId?.let { did -> _devices.value.firstOrNull { it.id == did && it.id != id } }
        if (target == null) {
            _controlling.value = null
            remoteState.value = null
            tickJob?.cancel()
            ensureListening()
            return
        }
        // This phone goes quiet while it's a remote.
        if (Playback.localState.value.isPlaying) AppScope.launch { asLocal { Playback.toggle() } }
        _controlling.value = target
        onRemoteState(target.state)
        ensureListening()
        tickJob?.cancel()
        tickJob = AppScope.launch {
            while (isActive && _controlling.value != null) { delay(500); publishRemote() }
        }
    }

    private fun onRemoteState(state: DeviceState?) {
        if (state != null && state.reportedAt != lastReportedAt) {
            lastReportedAt = state.reportedAt
            receivedAt = System.currentTimeMillis()
            // The device has carried out the command the prediction was for: show the real thing.
            val pending = prediction
            val acked = state.ack?.toLongOrNull()
            val waitingFor = pending?.commandId?.toLongOrNull()
            if (acked != null && waitingFor != null && acked >= waitingFor) prediction = null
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

    /** The device as shown now — the prediction while one is pending — and when its position was true. */
    private fun shown(): Pair<DeviceState, Long>? {
        val pending = prediction
        if (pending != null) {
            if (System.currentTimeMillis() - pending.at < 6000) return pending.state to pending.at
            prediction = null
        }
        val reported = _controlling.value?.state ?: return null
        return reported to receivedAt
    }

    private fun positionOf(s: DeviceState, since: Long): Long {
        val ms = s.positionMs + if (s.playing) System.currentTimeMillis() - since else 0
        return if (s.durationMs > 0) ms.coerceIn(0, s.durationMs) else ms.coerceAtLeast(0)
    }

    private fun stub(item: DeviceQueueItem) =
        Track(id = item.id, title = item.title.ifBlank { "Untitled" }, artist = item.artist, coverId = item.coverId)

    private fun publishRemote() {
        val target = _controlling.value ?: run { remoteState.value = null; return }
        val view = shown()
        val s = view?.first
        if (s == null || s.trackId == null) {
            remoteState.value = Playback.UiState(remoteName = target.name, remoteVolume = s?.volume?.toFloat())
            return
        }
        val since = view.second
        val queue = s.queue.map { trackCache[it.id] ?: stub(it) }
        val track = trackCache[s.trackId] ?: Track(
            id = s.trackId, title = s.title.ifBlank { "Untitled" }, artist = s.artist, album = s.album,
            albumId = s.albumId ?: "", coverId = s.coverId, duration = s.durationMs / 1000.0,
        )
        remoteState.value = Playback.UiState(
            track = track,
            isPlaying = s.playing,
            positionMs = positionOf(s, since),
            durationMs = s.durationMs.takeIf { it > 0 } ?: ((track.duration ?: 0.0) * 1000).toLong(),
            queue = queue,
            index = s.index,
            upNext = queue.withIndex().drop(s.index + 1).map { it.index to it.value },
            shuffle = s.shuffle,
            repeat = when (s.repeat) { "all" -> Player.REPEAT_MODE_ALL; "one" -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF },
            remoteName = target.name,
            remoteVolume = s.volume.toFloat(),
        )
    }

    /** Sends a command, showing [predict]'s result straight away until the device confirms it. */
    private fun send(command: String, args: JsonObject? = null, predict: ((DeviceState) -> DeviceState)? = null) {
        val target = _controlling.value ?: return
        var stamp = 0L
        if (predict != null) {
            shown()?.let { (now, since) ->
                stamp = System.currentTimeMillis()
                prediction = Prediction(predict(now.copy(positionMs = positionOf(now, since))), stamp, null)
                publishRemote()
            }
        }
        AppScope.launch {
            runCatching { Api.sendDeviceCommand(target.id, command, args) }
                .onSuccess { commandId ->
                    // Keep the prediction until this command is reported done.
                    prediction?.let { if (it.at == stamp) prediction = it.copy(commandId = commandId) }
                }
                .onFailure {
                    _error.value = it.friendly()
                    prediction = null
                    publishRemote()
                }
        }
    }

    private val offset get() = shown()?.first?.offset ?: 0

    /** The queue entry [index] places along, as the shown state's current track. */
    private fun moveTo(now: DeviceState, index: Int): DeviceState {
        val item = now.queue.getOrNull(index) ?: return now
        val track = trackCache[item.id]
        return now.copy(
            index = index, trackId = item.id, title = item.title, artist = item.artist,
            album = track?.album ?: "", albumId = track?.albumId, coverId = item.coverId,
            durationMs = ((track?.duration ?: 0.0) * 1000).toLong(), positionMs = 0, playing = true,
        )
    }

    private fun Track.asItem() = DeviceQueueItem(id, title, artist, artId)

    internal fun remotePlay(tracks: List<Track>, startIndex: Int, startMs: Long = 0) {
        if (tracks.isEmpty()) return
        val from = (startIndex - 100).coerceAtMost(tracks.size - 500).coerceAtLeast(0)
        val slice = tracks.drop(from).take(500)
        val index = (startIndex - from).coerceIn(0, slice.lastIndex)
        val chosen = slice[index]
        slice.forEach { trackCache[it.id] = it }
        send("playTracks", buildJsonObject {
            put("trackIds", JsonArray(slice.map { JsonPrimitive(it.id) }))
            put("index", index)
            put("positionMs", startMs)
        }) {
            it.copy(
                queue = slice.take(QUEUE_WINDOW).map { t -> t.asItem() }, offset = 0, index = index,
                trackId = chosen.id, title = chosen.title, artist = chosen.artist, album = chosen.album,
                albumId = chosen.albumId.ifBlank { null }, coverId = chosen.artId,
                durationMs = ((chosen.duration ?: 0.0) * 1000).toLong(), positionMs = startMs, playing = true,
            )
        }
    }

    internal fun remoteToggle() = send("toggle") { it.copy(playing = !it.playing) }
    internal fun remoteNext() = send("next") { if (it.index + 1 < it.queue.size) moveTo(it, it.index + 1) else it }
    internal fun remotePrevious() = send("previous") {
        // Like every player: back restarts the song after three seconds.
        if (it.positionMs > 3000 || it.index <= 0) it.copy(positionMs = 0) else moveTo(it, it.index - 1)
    }
    internal fun remoteSeek(ms: Long) = send("seek", buildJsonObject { put("positionMs", ms) }) { it.copy(positionMs = ms) }
    internal fun remoteJump(index: Int) = send("jump", buildJsonObject { put("index", index + offset) }) { moveTo(it, index) }
    internal fun remoteRemove(index: Int) = send("queueRemove", buildJsonObject { put("index", index + offset) }) {
        it.copy(queue = it.queue.filterIndexed { i, _ -> i != index }, index = if (index < it.index) it.index - 1 else it.index)
    }
    internal fun remoteMove(from: Int, to: Int) = send("queueMove", buildJsonObject { put("from", from + offset); put("to", to + offset) }) {
        val queue = it.queue.toMutableList()
        if (from in queue.indices) { val moved = queue.removeAt(from); queue.add(to.coerceIn(0, queue.size), moved) }
        val index = when {
            from == it.index -> to
            from < it.index && to >= it.index -> it.index - 1
            from > it.index && to <= it.index -> it.index + 1
            else -> it.index
        }
        it.copy(queue = queue, index = index)
    }
    internal fun remoteShuffle() {
        val on = !(shown()?.first?.shuffle ?: false)
        send("shuffle", buildJsonObject { put("on", on) }) { it.copy(shuffle = on) }
    }
    internal fun remoteRepeat() {
        val mode = when (shown()?.first?.repeat) { "off" -> "all"; "all" -> "one"; else -> "off" }
        send("repeat", buildJsonObject { put("mode", mode) }) { it.copy(repeat = mode) }
    }
    internal fun remoteAdd(tracks: List<Track>, next: Boolean) {
        val added = tracks.take(500)
        added.forEach { trackCache[it.id] = it }
        send("queueAdd", buildJsonObject {
            put("trackIds", JsonArray(added.map { JsonPrimitive(it.id) }))
            put("next", next)
        }) {
            val items = added.map { t -> t.asItem() }
            it.copy(queue = if (next) it.queue.take(it.index + 1) + items + it.queue.drop(it.index + 1) else it.queue + items)
        }
    }

    /** Sets the controlled device's volume (0–1). */
    fun remoteVolume(value: Double) {
        val v = value.coerceIn(0.0, 1.0)
        send("volume", buildJsonObject { put("value", v) }) { it.copy(volume = v) }
    }

    /** Volume keys while remote-controlling: a step up or down on that device. Returns true if handled. */
    fun remoteVolumeStep(up: Boolean): Boolean {
        if (_controlling.value == null) return false
        val now = shown()?.first?.volume ?: return true
        remoteVolume(now + if (up) 0.06 else -0.06)
        return true
    }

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
