package dev.boozie.archive.data

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/** One scope for app-lifetime work (stores, polling, playback glue). */
/*
 * A failed background job (a sync, a play report) must never close the app,
 * so failures are recorded in the crash log instead of going uncaught.
 */
val AppScope = CoroutineScope(
    SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> CrashLog.caught(e) },
)

/** Who is signed in, and the archive's own state. */
object Session {
    sealed interface State {
        data object Loading : State
        data object SignedOut : State
        data class SignedIn(val user: AccountUser, val offline: Boolean = false) : State
        data class Maintenance(val message: String) : State
        data class TimedOut(val until: String?) : State
    }

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _announcement = MutableStateFlow<Announcement?>(null)
    val announcement: StateFlow<Announcement?> = _announcement.asStateFlow()

    val user: AccountUser? get() = (state.value as? State.SignedIn)?.user

    init {
        Core.onUnauthenticated = { AppScope.launch { signedOutLocally() } }
    }

    /** Works out where the app stands at launch, offline included. */
    suspend fun restore() {
        if (Core.native.server() == null || !Core.native.hasSession()) {
            _state.value = State.SignedOut
            return
        }
        try {
            val ctx = Api.context()
            _announcement.value = ctx.announcement
            val me = Api.me()
            _state.value = when {
                me == null -> State.SignedOut
                me.timeoutUntil != null -> State.TimedOut(me.timeoutUntil)
                else -> State.SignedIn(me)
            }
            if (me != null && ctx.maintenance?.enabled == true && !me.isAdmin) {
                _state.value = State.Maintenance(ctx.maintenance.message)
            }
            if (me != null) onSignedIn()
        } catch (e: ApiException) {
            _state.value = when {
                // No signal: trust the cookie and let downloads and the kept
                // library carry the app until the archive answers again.
                e.isOffline -> State.SignedIn(cachedUser() ?: AccountUser(username = "you"), offline = true)
                e.code == "maintenance" -> State.Maintenance(e.message)
                e.code == "timed_out" -> State.TimedOut(null)
                e.status == 401 -> State.SignedOut
                else -> State.SignedIn(cachedUser() ?: AccountUser(username = "you"), offline = true)
            }
            if (_state.value is State.SignedIn) onSignedIn()
        }
    }

    suspend fun signIn(server: String, username: String, password: String, inviteCode: String?, register: Boolean) {
        Core.call { Core.native.setServer(server) }
        val user = (if (register) Api.register(username, password, inviteCode) else Api.login(username, password))
            ?: throw ApiException(0, "", "Sign-in didn't return an account.")
        remember(user)
        _state.value = if (user.timeoutUntil != null) State.TimedOut(user.timeoutUntil) else State.SignedIn(user)
        onSignedIn()
    }

    suspend fun signOut() {
        dev.boozie.archive.playback.Playback.stop()
        Core.call { Core.native.logout() }
        signedOutLocally()
    }

    private fun signedOutLocally() {
        Core.native.clearSession()
        Hearts.clear()
        Me.clear()
        dev.boozie.archive.playback.Devices.reset()
        _state.value = State.SignedOut
    }

    private fun onSignedIn() {
        (state.value as? State.SignedIn)?.user?.let { if (it.id.isNotBlank()) remember(it) }
        Hearts.refresh()
        Downloads.refresh()
        LayoutStore.refresh()
        Me.refresh()
        Social.start()
        AppScope.launch(Dispatchers.IO) { runCatching { Core.native.flushPendingPlays() } }
    }

    private fun remember(user: AccountUser) {
        Prefs.lastUser = Core.json.encodeToString(user)
    }

    private fun cachedUser(): AccountUser? =
        Prefs.lastUser?.let { runCatching { Core.json.decodeFromString<AccountUser>(it) }.getOrNull() }

    fun dismissAnnouncement() {
        _announcement.value?.let { Prefs.dismissedAnnouncement = it.version }
        _announcement.value = null
    }

    fun visibleAnnouncement(a: Announcement?): Announcement? =
        a?.takeIf { it.message.isNotBlank() && it.version != Prefs.dismissedAnnouncement }
}

/** The hearts, server-side, with optimistic toggles. */
object Hearts {
    private val _data = MutableStateFlow(Favourites())
    val data: StateFlow<Favourites> = _data.asStateFlow()

    fun refresh() {
        Core.cached<FavouritesEnvelope>("/api/favourites")?.let { _data.value = it.favourites }
        AppScope.launch { runCatching { Api.favourites() }.onSuccess { _data.value = it } }
    }

    fun clear() { _data.value = Favourites() }

    fun isFavourite(kind: String, id: String): Boolean = when (kind) {
        "track" -> id in data.value.ids.track
        "album" -> id in data.value.ids.album
        else -> id in data.value.ids.artist
    }

    fun toggle(kind: String, id: String) {
        if (id.isBlank() || id.startsWith("rd_")) return
        val on = !isFavourite(kind, id)
        val before = _data.value
        _data.update { fav ->
            fun List<String>.flip() = if (on) this + id else this - id
            fav.copy(
                ids = when (kind) {
                    "track" -> fav.ids.copy(track = fav.ids.track.flip())
                    "album" -> fav.ids.copy(album = fav.ids.album.flip())
                    else -> fav.ids.copy(artist = fav.ids.artist.flip())
                },
            )
        }
        AppScope.launch {
            runCatching { Api.setFavourite(kind, id, on) }
                .onSuccess { _data.value = it }
                .onFailure { _data.value = before }
        }
    }
}

/** Offline downloads, driven by the Rust core. */
object Downloads {
    private val _ids = MutableStateFlow<Set<String>>(emptySet())
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    private val _progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = _progress.asStateFlow()

    private val _bytes = MutableStateFlow(0L)
    val bytes: StateFlow<Long> = _bytes.asStateFlow()

    private val queue = ArrayDeque<Track>()
    private var worker: Job? = null
    private var poller: Job? = null

    fun refresh() {
        AppScope.launch(Dispatchers.IO) {
            val ids = runCatching { Core.json.decodeFromString<List<String>>(Core.native.downloadedIds()) }.getOrDefault(emptyList())
            _ids.value = ids.toSet()
            _bytes.value = Core.native.downloadsBytes().toLong()
        }
    }

    suspend fun tracks(): List<Track> = Core.call {
        Core.json.decodeFromString<List<Track>>(Core.native.downloadedTracks())
    }

    fun localPath(trackId: String): String? = runCatching { Core.native.localPath(trackId) }.getOrNull()

    fun isQueued(trackId: String) = queue.any { it.id == trackId } || _progress.value[trackId]?.state == "running"

    /** Queues tracks; downloads run one at a time so a big album doesn't stall everything. */
    fun enqueue(tracks: List<Track>) {
        val fresh = tracks.filter { !it.isRadio && it.id.isNotBlank() && it.id !in _ids.value && !isQueued(it.id) }
        if (fresh.isEmpty()) return
        queue.addAll(fresh)
        _progress.update { map -> map + fresh.associate { it.id to DownloadProgress(state = "queued") } }
        startWorker()
    }

    private fun startWorker() {
        if (worker?.isActive == true) return
        poller = AppScope.launch {
            while (isActive) {
                delay(500)
                val live = runCatching {
                    Core.json.decodeFromString<Map<String, DownloadProgress>>(Core.native.downloadProgress())
                }.getOrDefault(emptyMap())
                _progress.update { it + live.filterValues { p -> p.state == "running" } }
            }
        }
        worker = AppScope.launch {
            while (queue.isNotEmpty()) {
                val track = queue.removeFirst()
                val json = Core.json.encodeToString(track)
                val result = runCatching { Core.call { Core.native.downloadTrack(track.id, json) } }
                _progress.update { map ->
                    map + (track.id to (result.fold(
                        { DownloadProgress(received = track.size, total = track.size, state = "done") },
                        { DownloadProgress(state = "failed", error = it.friendly()) },
                    )))
                }
                refresh()
            }
            poller?.cancel()
        }
    }

    fun cancel(trackId: String) {
        queue.removeAll { it.id == trackId }
        Core.native.cancelDownload(trackId)
        _progress.update { it - trackId }
    }

    fun delete(trackId: String) {
        cancel(trackId)
        AppScope.launch {
            runCatching { Core.call { Core.native.deleteDownload(trackId) } }
            refresh()
        }
    }

    fun deleteAll() {
        AppScope.launch {
            val all = _ids.value
            all.forEach { id -> runCatching { Core.call { Core.native.deleteDownload(id) } } }
            _progress.value = emptyMap()
            refresh()
        }
    }
}

/** Badges and friends' live statuses, polled while the app is in use. */
object Social {
    private val _badges = MutableStateFlow(Badges())
    val badges: StateFlow<Badges> = _badges.asStateFlow()

    private val _statuses = MutableStateFlow<Map<String, NowPlaying>>(emptyMap())
    val statuses: StateFlow<Map<String, NowPlaying>> = _statuses.asStateFlow()

    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = AppScope.launch {
            while (isActive) {
                if (Session.state.value is Session.State.SignedIn && dev.boozie.archive.AppVisibility.foreground) {
                    runCatching { Api.badges() }.onSuccess { _badges.value = it }
                }
                delay(15_000)
            }
        }
    }

    fun setStatuses(map: Map<String, NowPlaying>) { _statuses.value = map }

    fun refreshBadges() { AppScope.launch { runCatching { Api.badges() }.onSuccess { _badges.value = it } } }
}

/**
 * The signed-in member's own profile, for their avatar in the top bar and
 * Settings. The session only knows the username; the picture lives on the
 * profile.
 */
object Me {
    private val _profile = MutableStateFlow<PublicProfile?>(null)
    val profile: StateFlow<PublicProfile?> = _profile.asStateFlow()

    fun refresh() {
        AppScope.launch { runCatching { Api.myProfile() }.onSuccess { _profile.value = it } }
    }

    fun set(profile: PublicProfile) { _profile.value = profile }

    fun clear() { _profile.value = null }
}
