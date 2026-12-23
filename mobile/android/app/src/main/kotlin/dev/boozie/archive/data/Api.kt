package dev.boozie.archive.data

import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add

/**
 * Typed calls, one per route the app uses — the Kotlin twin of
 * frontend/src/lib/api.ts. Library reads are cached (offline browse);
 * anything personal or live is not.
 */
object Api {
    private fun qs(vararg pairs: Pair<String, Any?>): String {
        val parts = pairs.mapNotNull { (k, v) ->
            if (v == null || (v is String && v.isEmpty())) null else "$k=${Core.enc(v.toString())}"
        }
        return if (parts.isEmpty()) "" else "?" + parts.joinToString("&")
    }

    // ---------------------------------------------------------------- auth
    suspend fun context(): AuthContextInfo = Core.get("/api/auth/context", cache = false)
    suspend fun me(): AccountUser? = Core.get<UserEnvelope>("/api/auth/me", cache = false).user

    suspend fun login(username: String, password: String): AccountUser? {
        val body = buildJsonObject { put("username", username); put("password", password) }.toString()
        return Core.send<UserEnvelope>("POST", "/api/auth/login", body).user
    }

    suspend fun register(username: String, password: String, inviteCode: String?): AccountUser? {
        val body = buildJsonObject {
            put("username", username); put("password", password)
            if (!inviteCode.isNullOrBlank()) put("inviteCode", inviteCode.trim())
        }.toString()
        return Core.send<UserEnvelope>("POST", "/api/auth/register", body).user
    }

    // ---------------------------------------------------------------- library
    suspend fun stats(): LibraryStats = Core.get("/api/stats")
    suspend fun recentAlbums(limit: Int = 18): List<Album> = Core.get("/api/recent${qs("limit" to limit)}")

    suspend fun artists(sort: String = "name", offset: Int = 0, limit: Int = 60, q: String? = null, genre: String? = null): Page<Artist> =
        Core.get("/api/artists${qs("sort" to sort, "limit" to limit, "offset" to offset, "q" to q, "genre" to genre)}")

    suspend fun artist(id: String): ArtistDetail = Core.get("/api/artists/${Core.enc(id)}")

    suspend fun artistTracks(id: String, limit: Int = 500): Page<Track> =
        Core.get("/api/artists/${Core.enc(id)}/tracks${qs("limit" to limit)}")

    suspend fun albums(sort: String = "recent", offset: Int = 0, limit: Int = 60, genre: String? = null, quality: String? = null): Page<Album> =
        Core.get("/api/albums${qs("sort" to sort, "limit" to limit, "offset" to offset, "genre" to genre, "quality" to quality)}")

    /** The albums page's quality filter options, with counts. */
    suspend fun albumQualities(): List<QualityOption> = Core.get("/api/albums/qualities")

    suspend fun album(id: String): AlbumDetail = Core.get("/api/albums/${Core.enc(id)}")

    suspend fun tracks(sort: String = "recent", offset: Int = 0, limit: Int = 100): Page<Track> =
        Core.get("/api/tracks${qs("sort" to sort, "limit" to limit, "offset" to offset)}")

    suspend fun track(id: String): TrackDetail = Core.get("/api/tracks/${Core.enc(id)}")

    suspend fun search(q: String, limit: Int = 8): SearchResults =
        Core.get("/api/search${qs("q" to q, "limit" to limit)}", cache = false)

    suspend fun lyrics(trackId: String): Lyrics = Core.get("/api/lyrics/${Core.enc(trackId)}")

    /** Kept like the other library reads, so notes and credits seen once are there offline. */
    suspend fun linerNotes(trackId: String): LinerNotes = Core.get("/api/liner-notes/${Core.enc(trackId)}")

    /**
     * Liner notes as they come in. The first look at a song can be answered
     * before every source has been, so this asks again, for up to half a minute.
     * A failure, or an archive without the feature, just ends it, but says so in
     * the log: from the screen it looks the same as a song without notes.
     */
    fun linerNotesFlow(trackId: String): Flow<LinerNotes> = flow {
        for (attempt in 1..10) {
            val answer = linerNotes(trackId)
            emit(answer)
            if (!answer.pending) break
            delay(3_000)
        }
    }.catch { Log.w("LinerNotes", "No liner notes for $trackId", it) }

    // ---------------------------------------------------------------- history
    suspend fun recentPlays(limit: Int = 20): List<PlayRecord> =
        Core.get<PlaysResponse>("/api/history/recent?limit=$limit").plays

    suspend fun top(kind: String, range: String = "month", limit: Int = 20): List<TopEntry> =
        Core.get<TopResponse>("/api/history/top?kind=$kind&range=$range&limit=$limit").entries

    // ---------------------------------------------------------------- favourites
    suspend fun favourites(): Favourites = Core.get<FavouritesEnvelope>("/api/favourites").favourites

    suspend fun setFavourite(kind: String, id: String, on: Boolean): Favourites =
        Core.send<FavouritesEnvelope>(if (on) "PUT" else "DELETE", "/api/favourites/$kind/${Core.enc(id)}").favourites

    // ---------------------------------------------------------------- playlists
    suspend fun playlists(): List<Playlist> = Core.get<PlaylistsResponse>("/api/playlists").playlists
    suspend fun playlist(id: String): PlaylistDetail = Core.get("/api/playlists/${Core.enc(id)}")
    suspend fun wrapped(): List<WrappedItem> = Core.get<WrappedResponse>("/api/playlists/wrapped").wrapped

    suspend fun createPlaylist(name: String, description: String?, visibility: String): Playlist {
        val body = buildJsonObject {
            put("name", name)
            if (description.isNullOrBlank()) put("description", JsonNull) else put("description", description)
            put("visibility", visibility)
        }.toString()
        return Core.send<PlaylistEnvelope>("POST", "/api/playlists", body).playlist
    }

    suspend fun updatePlaylist(id: String, name: String, description: String?, visibility: String): Playlist {
        val body = buildJsonObject {
            put("name", name)
            if (description.isNullOrBlank()) put("description", JsonNull) else put("description", description)
            put("visibility", visibility)
        }.toString()
        return Core.send<PlaylistEnvelope>("PATCH", "/api/playlists/${Core.enc(id)}", body).playlist
    }

    suspend fun deletePlaylist(id: String) { Core.sendRaw("DELETE", "/api/playlists/${Core.enc(id)}") }

    suspend fun addToPlaylist(id: String, trackIds: List<String>) {
        val body = buildJsonObject { put("trackIds", buildJsonArray { trackIds.forEach { add(it) } }) }.toString()
        Core.sendRaw("POST", "/api/playlists/${Core.enc(id)}/tracks", body)
    }

    suspend fun removeFromPlaylist(id: String, trackId: String) {
        Core.sendRaw("DELETE", "/api/playlists/${Core.enc(id)}/tracks/${Core.enc(trackId)}")
    }

    suspend fun moveInPlaylist(id: String, trackId: String, to: Int) {
        Core.sendRaw("POST", "/api/playlists/${Core.enc(id)}/tracks/${Core.enc(trackId)}/move", """{"to":$to}""")
    }

    suspend fun savePlaylist(id: String, save: Boolean): Playlist =
        Core.send<PlaylistEnvelope>(if (save) "PUT" else "DELETE", "/api/playlists/${Core.enc(id)}/save").playlist

    // ---------------------------------------------------------------- radio
    suspend fun stations(): List<Station> = Core.get<StationsResponse>("/api/radio").stations

    // ---------------------------------------------------------------- social
    suspend fun myProfile(): PublicProfile = Core.get<ProfileEnvelope>("/api/profile/me", cache = false).profile
    suspend fun profile(username: String): PublicProfile =
        Core.get<ProfileEnvelope>("/api/profile/${Core.enc(username)}", cache = false).profile

    suspend fun updateProfile(displayName: String?, bio: String?): PublicProfile {
        val body = buildJsonObject {
            if (displayName.isNullOrBlank()) put("displayName", JsonNull) else put("displayName", displayName)
            if (bio.isNullOrBlank()) put("bio", JsonNull) else put("bio", bio)
        }.toString()
        return Core.send<ProfileEnvelope>("PATCH", "/api/profile/me", body).profile
    }

    suspend fun searchUsers(q: String): List<PublicProfile> =
        Core.get<UsersResponse>("/api/users/search?q=${Core.enc(q)}", cache = false).users

    suspend fun friends(): FriendsResponse = Core.get("/api/friends", cache = false)

    suspend fun addFriend(userId: String): String =
        Core.send<FriendStatusResponse>("POST", "/api/friends/requests", buildJsonObject { put("userId", userId) }.toString()).status

    suspend fun acceptFriend(friendshipId: String): String =
        Core.send<FriendStatusResponse>("POST", "/api/friends/requests/${Core.enc(friendshipId)}/accept").status

    suspend fun removeFriend(userId: String): String =
        Core.send<FriendStatusResponse>("DELETE", "/api/friends/${Core.enc(userId)}").status

    suspend fun threads(): List<ThreadSummary> = Core.get<ThreadsResponse>("/api/dm/threads", cache = false).threads

    suspend fun openThread(userId: String): String =
        Core.send<ThreadIdResponse>("POST", "/api/dm/threads", buildJsonObject { put("userId", userId) }.toString()).threadId

    suspend fun messages(threadId: String): List<Message> =
        Core.get<MessagesResponse>("/api/dm/threads/${Core.enc(threadId)}/messages", cache = false).messages

    suspend fun sendMessage(threadId: String, body: String?, attachment: Attachment? = null): Message {
        val payload = buildJsonObject {
            if (!body.isNullOrBlank()) put("body", body)
            if (attachment != null) put("attachment", Core.json.encodeToJsonElement(Attachment.serializer(), attachment))
        }.toString()
        return Core.send<MessageEnvelope>("POST", "/api/dm/threads/${Core.enc(threadId)}/messages", payload).message
    }

    suspend fun markRead(threadId: String) { Core.sendRaw("POST", "/api/dm/threads/${Core.enc(threadId)}/read") }

    suspend fun deleteMessage(id: String) { Core.sendRaw("DELETE", "/api/dm/messages/${Core.enc(id)}") }

    suspend fun badges(): Badges = Core.get("/api/social/badges", cache = false)

    // ---------------------------------------------------------------- presence
    suspend fun heartbeat(now: NowPlayingInput?): PartyEnvelope {
        // The device id lets the server keep an idle device from overwriting one that's playing.
        val device = Prefs.deviceId
        val body = if (now == null) """{"now":null,"deviceId":"$device"}""" else """{"now":${Core.json.encodeToString(now)},"deviceId":"$device"}"""
        return Core.send("PUT", "/api/presence", body)
    }

    suspend fun presenceLive(): PresenceLive = Core.get("/api/presence/live", cache = false)
    suspend fun privacy(): PrivacySettings = Core.get("/api/presence/privacy", cache = false)

    suspend fun setPrivacy(status: String? = null, listenAlong: String? = null): PrivacySettings {
        val body = buildJsonObject {
            if (status != null) put("statusVisibility", status)
            if (listenAlong != null) put("listenAlongVisibility", listenAlong)
        }.toString()
        return Core.send("PATCH", "/api/presence/privacy", body)
    }

    suspend fun listenAlong(userId: String): PartyState? =
        Core.send<PartyEnvelope>("POST", "/api/parties/listen-along", buildJsonObject { put("userId", userId) }.toString()).party

    suspend fun party(id: String): PartyState? = Core.get<PartyEnvelope>("/api/parties/${Core.enc(id)}", cache = false).party

    suspend fun leaveParty(id: String) { Core.sendRaw("POST", "/api/parties/${Core.enc(id)}/leave") }

    // ---------------------------------------------------------------- navidrome import
    // The Navidrome password goes in the body of each call and is never kept.
    suspend fun navidromeEnabled(): Boolean =
        runCatching { Core.get<NavidromeStatus>("/api/navidrome", cache = false).enabled }.getOrDefault(false)

    suspend fun navidromePlaylists(username: String, password: String): List<NavidromePlaylist> {
        val body = buildJsonObject { put("username", username); put("password", password) }.toString()
        return Core.send<NavidromePlaylistsResponse>("POST", "/api/navidrome/playlists", body).playlists
    }

    suspend fun navidromeImport(username: String, password: String, ids: List<String>): List<NavidromeImportResult> {
        val body = buildJsonObject {
            put("username", username); put("password", password)
            put("playlistIds", buildJsonArray { ids.forEach { add(it) } })
        }.toString()
        return Core.send<NavidromeImportResponse>("POST", "/api/navidrome/import", body).results
    }

    // ---------------------------------------------------------------- home & library layout
    /** Encodes every field, defaults too: the server should see the whole layout. */
    private val layoutJson = kotlinx.serialization.json.Json { encodeDefaults = true; ignoreUnknownKeys = true }

    suspend fun layout(): Layout = Core.get<LayoutEnvelope>("/api/home/layout").layout

    suspend fun saveLayout(layout: Layout): Layout {
        val body = """{"layout":${layoutJson.encodeToString(Layout.serializer(), layout)}}"""
        return Core.send<LayoutEnvelope>("PUT", "/api/home/layout", body).layout
    }

    suspend fun resetLayout(): Layout = Core.send<LayoutEnvelope>("DELETE", "/api/home/layout").layout

    suspend fun rediscover(limit: Int): List<Album> = Core.get<RediscoverResponse>("/api/home/rediscover?limit=$limit").albums

    suspend fun onThisDay(limit: Int): List<OnThisDayPlay> = Core.get<OnThisDayResponse>("/api/home/on-this-day?limit=$limit").plays

    suspend fun albumsByGenre(genre: String, limit: Int): List<Album> =
        Core.get<Page<Album>>("/api/albums?genre=${Core.enc(genre)}&sort=random&limit=$limit").items

    suspend fun genres(): List<GenreCount> = Core.get("/api/genres")

    // ---------------------------------------------------------------- devices (remote control)
    suspend fun reportDevice(body: String): DeviceReportResult = Core.send("PUT", "/api/devices/self", body)
    suspend fun devices(): List<Device> = Core.get<DevicesEnvelope>("/api/devices", cache = false).devices
    /** Long-poll: answers when the list changes after [since], or after ~20 s. */
    suspend fun devicesWait(since: Long?): DevicesEnvelope =
        Core.get("/api/devices${if (since != null) "?since=$since" else ""}", cache = false)
    /** Long-poll: this phone's commands, the moment one arrives (or none after ~20 s). */
    suspend fun waitCommands(deviceId: String): List<DeviceCommand> =
        Core.get<DeviceCommandsEnvelope>("/api/devices/self/commands?deviceId=${Core.enc(deviceId)}", cache = false).commands
    /** Returns the command's id, which the device reports back once it's carried out. */
    suspend fun sendDeviceCommand(deviceId: String, command: String, args: kotlinx.serialization.json.JsonObject? = null): String {
        val body = buildJsonObject { put("command", command); if (args != null) put("args", args) }.toString()
        return Core.send<CommandSent>("POST", "/api/devices/${Core.enc(deviceId)}/commands", body).id
    }
    suspend fun renameDevice(deviceId: String, name: String): Device =
        Core.send<DeviceEnvelope>("PATCH", "/api/devices/${Core.enc(deviceId)}", buildJsonObject { put("name", name) }.toString()).device
    suspend fun forgetDevice(deviceId: String) { Core.sendRaw("DELETE", "/api/devices/${Core.enc(deviceId)}") }
    suspend fun lookupTracks(ids: List<String>): List<Track> {
        val body = buildJsonObject { put("ids", kotlinx.serialization.json.JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) })) }.toString()
        return Core.send<TracksEnvelope>("POST", "/api/devices/tracks", body).tracks
    }

}
