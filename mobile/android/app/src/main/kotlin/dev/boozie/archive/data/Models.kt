package dev.boozie.archive.data

import kotlinx.serialization.Serializable

/*
 * Mirrors frontend/src/lib/types.ts (itself a mirror of backend/src/types.ts).
 *
 * Every field has a default. Tag data is arbitrary user input — a file with no
 * album, a track with no duration, an artist list missing on a scrobbled play
 * — and the decoder is lenient (see Core.json), so a strange file renders as a
 * plain row instead of taking a whole screen down with it. When the API grows
 * a field, add it here with a default; unknown fields are ignored meanwhile.
 */

@Serializable
data class Track(
    val id: String = "",
    val path: String = "",
    val title: String = "",
    /** Every artist, already joined with " • " by the server. */
    val artist: String = "",
    val artists: List<String>? = null,
    val artistId: String = "",
    val albumArtist: String = "",
    val album: String = "",
    val albumId: String = "",
    val trackNo: Int? = null,
    val discNo: Int? = null,
    val year: Int? = null,
    val genres: List<String> = emptyList(),
    val duration: Double? = null,
    val bitrate: Double? = null,
    val sampleRate: Int? = null,
    val bitsPerSample: Int? = null,
    val channels: Int? = null,
    val codec: String? = null,
    val container: String? = null,
    val lossless: Boolean = false,
    val ext: String = "",
    val size: Long = 0,
    val hasEmbeddedCover: Boolean = false,
    val coverId: String? = null,
    val credits: Credits? = null,
    val bpm: Double? = null,
    val key: String? = null,
    val mood: String? = null,
    val isrc: String? = null,
    val replayGain: ReplayGain? = null,
    val work: String? = null,
    val movement: String? = null,
) {
    val isRadio: Boolean get() = id.startsWith("rd_")
    /** The id CoverImage wants: the track's own art, else its album's. */
    val artId: String? get() = coverId ?: albumId.ifBlank { null }
}

@Serializable
data class Credits(
    val composer: List<String>? = null,
    val conductor: List<String>? = null,
    val lyricist: List<String>? = null,
    val writer: List<String>? = null,
    val remixer: List<String>? = null,
    val engineer: List<String>? = null,
    val producer: List<String>? = null,
    val label: List<String>? = null,
    val catalogNumber: List<String>? = null,
) {
    /** These credits, with the fields they leave empty taken from [other]. */
    fun orElse(other: Credits): Credits {
        fun pick(own: List<String>?, theirs: List<String>?) = own?.takeIf { it.isNotEmpty() } ?: theirs
        return Credits(
            composer = pick(composer, other.composer),
            conductor = pick(conductor, other.conductor),
            lyricist = pick(lyricist, other.lyricist),
            writer = pick(writer, other.writer),
            remixer = pick(remixer, other.remixer),
            engineer = pick(engineer, other.engineer),
            producer = pick(producer, other.producer),
            label = pick(label, other.label),
            catalogNumber = pick(catalogNumber, other.catalogNumber),
        )
    }

    fun rows(): List<Pair<String, String>> = listOfNotNull(
        composer?.let { "Composer" to it.joinToString(", ") },
        lyricist?.let { "Lyricist" to it.joinToString(", ") },
        writer?.let { "Writer" to it.joinToString(", ") },
        producer?.let { "Producer" to it.joinToString(", ") },
        remixer?.let { "Remixer" to it.joinToString(", ") },
        engineer?.let { "Engineer" to it.joinToString(", ") },
        conductor?.let { "Conductor" to it.joinToString(", ") },
        label?.let { "Label" to it.joinToString(", ") },
        catalogNumber?.let { "Catalogue no." to it.joinToString(", ") },
    ).filter { it.second.isNotBlank() }
}

@Serializable
data class ReplayGain(
    val trackGainDb: Double? = null,
    val trackPeak: Double? = null,
    val albumGainDb: Double? = null,
)

@Serializable
data class LyricLine(val at: Double = 0.0, val text: String = "")

@Serializable
data class Lyrics(
    val source: String = "",
    val synced: List<LyricLine> = emptyList(),
    val text: String = "",
    val instrumental: Boolean = false,
)

/** A note from Genius, pinned to the timed lyrics it explains. */
@Serializable
data class LyricNote(
    /** The small number shown beside the lyric. */
    val n: Int = 0,
    /** `at` of the first line it covers, and of the line it opens under. */
    val startAt: Double = 0.0,
    val anchorAt: Double = 0.0,
    /** `at` of the first line after it; null at the end of the song. */
    val endAt: Double? = null,
    val text: String = "",
    val url: String = "",
)

/** Another song this one is tied to: "samples", "coveredBy"… */
@Serializable
data class SongRelation(val kind: String = "", val title: String = "", val artist: String = "")

/**
 * Kind of relation to its label, in printing order. Out here and not in a
 * companion of [LinerNotes]: the serialiser lives on that companion, and a
 * private one makes every decode fail at runtime, though it compiles.
 */
private val RELATION_LABELS = listOf(
    "samples" to "Samples",
    "interpolates" to "Interpolates",
    "sampledIn" to "Sampled in",
    "coverOf" to "Cover of",
    "coveredBy" to "Covered by",
    "remixOf" to "Remix of",
    "remixedBy" to "Remixed by",
)

@Serializable
data class LinerNotes(
    val notes: List<LyricNote> = emptyList(),
    /** Only the fields the file's own tags leave empty. */
    val credits: Credits = Credits(),
    val relations: List<SongRelation> = emptyList(),
    /** Where credits and relations came from: "tags", "musicbrainz", "genius". */
    val sources: List<String> = emptyList(),
    /** A slow source is still being asked; asking again in a few seconds gets the rest. */
    val pending: Boolean = false,
) {
    /** Samples, covers and remixes as label/value rows, in the order a sleeve would print them. */
    fun relationRows(): List<Pair<String, String>> = RELATION_LABELS.mapNotNull { (kind, label) ->
        relations.filter { it.kind == kind && it.title.isNotBlank() }
            .joinToString("\n") {
                when {
                    it.artist.isBlank() -> it.title
                    // A cover nearly always shares the song's title, so only the artist is worth saying.
                    kind == "coveredBy" -> it.artist
                    else -> "${it.title}, ${it.artist}"
                }
            }
            .takeIf { it.isNotBlank() }?.let { label to it }
    }

    /** "File tags, Genius" */
    fun sourceNames(): String = sources.mapNotNull {
        when (it) {
            "tags" -> "File tags"
            "musicbrainz" -> "MusicBrainz"
            "genius" -> "Genius"
            else -> null
        }
    }.joinToString(", ")
}

@Serializable
data class Album(
    val id: String = "",
    val name: String = "",
    val artistId: String = "",
    val artistName: String = "",
    val year: Int? = null,
    val genres: List<String> = emptyList(),
    val trackCount: Int = 0,
    val duration: Double = 0.0,
    val formats: List<String> = emptyList(),
    val lossless: Boolean = false,
    /** Best bit depth / sample rate (Hz) among its lossless tracks; null when lossy or unknown. */
    val bitDepth: Int? = null,
    val sampleRate: Int? = null,
    val addedAt: Double = 0.0,
    val hasCover: Boolean = false,
    val booklets: List<String>? = null,
)

@Serializable
data class Artist(
    val id: String = "",
    val name: String = "",
    val albumCount: Int = 0,
    val trackCount: Int = 0,
    val duration: Double = 0.0,
    val genres: List<String> = emptyList(),
    val hasCover: Boolean = false,
)

@Serializable
data class Page<T>(
    val items: List<T> = emptyList(),
    val total: Int = 0,
    val limit: Int = 0,
    val offset: Int = 0,
)

@Serializable
data class LibraryStats(
    val artists: Int = 0,
    val albums: Int = 0,
    val tracks: Int = 0,
    val duration: Double = 0.0,
    val size: Double = 0.0,
    val scanning: Boolean = false,
)

@Serializable
data class SearchResults(
    val query: String = "",
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val tracks: List<Track> = emptyList(),
)

@Serializable
data class AlbumDetail(val album: Album = Album(), val artist: Artist? = null, val tracks: List<Track> = emptyList())

@Serializable
data class ArtistDetail(val artist: Artist = Artist(), val albums: List<Album> = emptyList())

@Serializable
data class TrackDetail(val track: Track = Track(), val album: Album? = null, val artist: Artist? = null)

// --------------------------------------------------------------- accounts

@Serializable
data class AccountUser(
    val id: String = "",
    val username: String = "",
    val role: String = "user",
    val disabled: Boolean = false,
    val timeoutUntil: String? = null,
) {
    val isAdmin: Boolean get() = role == "admin"
}

@Serializable
data class UserEnvelope(val user: AccountUser? = null)

@Serializable
data class AuthContextInfo(
    val authEnabled: Boolean = true,
    val needsSetup: Boolean = false,
    val minPasswordLength: Int? = null,
    val maintenance: MaintenanceState? = null,
    val announcement: Announcement? = null,
)

@Serializable
data class MaintenanceState(val enabled: Boolean = false, val message: String = "")

@Serializable
data class Announcement(val message: String = "", val version: Int = 0)

// --------------------------------------------------------------- social

@Serializable
data class PublicProfile(
    val id: String = "",
    val username: String = "",
    val displayName: String? = null,
    val bio: String? = null,
    val avatarUrl: String? = null,
    val accentColor: String? = null,
    val role: String = "user",
    val createdAt: String = "",
    val friendStatus: String = "none",
    val listeningNow: NowPlaying? = null,
    val canListenAlong: Boolean = false,
    // Present on friend / pending rows.
    val friendshipId: String? = null,
    val since: String? = null,
) {
    val name: String get() = displayName?.takeIf { it.isNotBlank() } ?: username
}

@Serializable
data class ProfileEnvelope(val profile: PublicProfile = PublicProfile())

@Serializable
data class FriendsResponse(
    val friends: List<PublicProfile> = emptyList(),
    val incoming: List<PublicProfile> = emptyList(),
    val outgoing: List<PublicProfile> = emptyList(),
)

@Serializable
data class UsersResponse(val users: List<PublicProfile> = emptyList())

@Serializable
data class FriendStatusResponse(val status: String = "none")

/**
 * A DM attachment. The API's union is flattened into one optional-everything
 * shape and read by `kind` — a GIF, an emoji, or a piece of the library.
 */
@Serializable
data class Attachment(
    val kind: String = "",
    val url: String? = null,
    val previewUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val provider: String? = null,
    val title: String? = null,
    val name: String? = null,
    val id: String? = null,
    val subtitle: String? = null,
)

@Serializable
data class Message(
    val id: String = "",
    val threadId: String = "",
    val senderId: String = "",
    val body: String? = null,
    val attachment: Attachment? = null,
    val createdAt: String = "",
    val deleted: Boolean = false,
)

@Serializable
data class MessagesResponse(val messages: List<Message> = emptyList())

@Serializable
data class MessageEnvelope(val message: Message = Message())

@Serializable
data class ThreadSummary(
    val id: String = "",
    val friend: PublicProfile = PublicProfile(),
    val lastMessageAt: String? = null,
    val lastMessagePreview: String? = null,
    val unread: Int = 0,
)

@Serializable
data class ThreadsResponse(val threads: List<ThreadSummary> = emptyList())

@Serializable
data class ThreadIdResponse(val threadId: String = "")

@Serializable
data class Badges(val messages: Int = 0, val friendRequests: Int = 0)

// --------------------------------------------------------------- presence

@Serializable
data class NowPlaying(
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String? = null,
    val albumId: String? = null,
    val coverId: String? = null,
    val duration: Double? = null,
    val position: Double = 0.0,
    val isPlaying: Boolean = false,
    val source: String = "archive",
    val updatedAt: String = "",
)

@Serializable
data class PartyListener(
    val id: String = "",
    val username: String = "",
    val displayName: String? = null,
    val avatarUrl: String? = null,
)

@Serializable
data class PartyState(
    val id: String = "",
    val hostId: String = "",
    val hostUsername: String = "",
    val hostDisplayName: String? = null,
    val now: NowPlaying? = null,
    val positionAt: String = "",
    val serverTime: String = "",
    val listeners: List<PartyListener> = emptyList(),
    val live: Boolean = false,
    val isHost: Boolean = false,
)

@Serializable
data class PlaybackHold(val until: String = "", val reason: String? = null)

@Serializable
data class PresenceLive(
    val statuses: Map<String, NowPlaying> = emptyMap(),
    val party: PartyState? = null,
    val hold: PlaybackHold? = null,
    val command: String? = null,
    val commandAt: String? = null,
    val notice: String? = null,
    val noticeAt: String? = null,
)

@Serializable
data class PartyEnvelope(val party: PartyState? = null)

@Serializable
data class PrivacySettings(
    val statusVisibility: String = "friends",
    val listenAlongVisibility: String = "friends",
)

@Serializable
data class NowPlayingInput(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String?,
    val albumId: String?,
    val coverId: String?,
    val duration: Double?,
    val position: Double,
    val isPlaying: Boolean,
)

// --------------------------------------------------------------- history

@Serializable
data class PlayRecord(
    val id: String = "",
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String? = null,
    val albumId: String? = null,
    val playedAt: String = "",
)

@Serializable
data class PlaysResponse(val plays: List<PlayRecord> = emptyList())

@Serializable
data class TopEntry(
    val key: String = "",
    val name: String = "",
    val subtitle: String? = null,
    val albumId: String? = null,
    val plays: Int = 0,
    val msPlayed: Double = 0.0,
)

@Serializable
data class TopResponse(val entries: List<TopEntry> = emptyList())

// --------------------------------------------------------------- playlists

@Serializable
data class Playlist(
    val id: String = "",
    val ownerId: String = "",
    val ownerUsername: String = "",
    val ownerDisplayName: String? = null,
    val name: String = "",
    val description: String? = null,
    val visibility: String = "private",
    val kind: String = "manual",
    val generator: String? = null,
    val trackCount: Int = 0,
    val duration: Double = 0.0,
    val coverUrl: String? = null,
    val coverId: String? = null,
    val memberCount: Int = 0,
    val canEdit: Boolean = false,
    val isOwner: Boolean = false,
    val role: String? = null,
    val saved: Boolean = false,
)

@Serializable
data class PlaylistEntry(
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String? = null,
    val albumId: String? = null,
    val duration: Double? = null,
    val position: Int = 0,
    val addedBy: String? = null,
    val addedAt: String = "",
    val track: Track? = null,
)

@Serializable
data class PlaylistsResponse(val playlists: List<Playlist> = emptyList())

@Serializable
data class PlaylistDetail(val playlist: Playlist = Playlist(), val entries: List<PlaylistEntry> = emptyList())

@Serializable
data class PlaylistEnvelope(val playlist: Playlist = Playlist())

@Serializable
data class WrappedItem(val generator: String = "", val playlist: Playlist = Playlist(), val entries: List<PlaylistEntry> = emptyList())

@Serializable
data class WrappedResponse(val wrapped: List<WrappedItem> = emptyList())

// --------------------------------------------------------------- favourites

@Serializable
data class FavouriteIds(
    val track: List<String> = emptyList(),
    val album: List<String> = emptyList(),
    val artist: List<String> = emptyList(),
)

@Serializable
data class FavouriteItems(
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
)

@Serializable
data class Favourites(val ids: FavouriteIds = FavouriteIds(), val items: FavouriteItems = FavouriteItems())

@Serializable
data class FavouritesEnvelope(val favourites: Favourites = Favourites())

// --------------------------------------------------------------- radio

@Serializable
data class Station(
    val id: String = "",
    val name: String = "",
    val faviconUrl: String? = null,
    val coverUrl: String? = null,
    val codec: String? = null,
    val bitrate: Int? = null,
    val country: String? = null,
    val tags: List<String> = emptyList(),
    val disabled: Boolean = false,
)

@Serializable
data class StationsResponse(val stations: List<Station> = emptyList())

/** Download progress as the Rust core reports it. */
@Serializable
data class DownloadProgress(
    val received: Long = 0,
    val total: Long? = null,
    val state: String = "",
    val error: String? = null,
)

// --------------------------------------------------------------- navidrome import

@Serializable
data class NavidromeStatus(val enabled: Boolean = false)

@Serializable
data class NavidromePlaylist(
    val id: String = "",
    val name: String = "",
    val comment: String = "",
    val songCount: Int = 0,
    val duration: Double = 0.0,
    val ownerName: String = "",
    val smart: Boolean = false,
    val imported: Boolean = false,
)

@Serializable
data class NavidromePlaylistsResponse(val playlists: List<NavidromePlaylist> = emptyList())

@Serializable
data class MissingSong(val title: String = "", val artist: String = "")

@Serializable
data class NavidromeImportResult(
    val navidromeId: String = "",
    val name: String = "",
    val playlistId: String? = null,
    val updated: Boolean = false,
    val matched: Int = 0,
    val total: Int = 0,
    val missing: List<MissingSong> = emptyList(),
    val missingCount: Int = 0,
    val truncated: Boolean = false,
    val error: String? = null,
)

@Serializable
data class NavidromeImportResponse(val results: List<NavidromeImportResult> = emptyList())

// --------------------------------------------------------------- home & library layout
// Mirrors backend/src/lib/home.ts. The server normalises every layout it
// stores or returns, so unknown values never reach here from it.

@Serializable
data class Pin(
    val kind: String = "album",
    val id: String = "",
    val name: String = "",
    val subtitle: String = "",
)

@Serializable
data class HomeSection(
    val id: String = "",
    val type: String = "",
    val visible: Boolean = true,
    val view: String = "row",
    val size: String = "m",
    val count: Int = 10,
    val genre: String = "",
)

@Serializable
data class TabSettings(
    val view: String = "grid",
    val sort: String = "recent",
    val hiRes: Boolean = false,
    val downloaded: Boolean = false,
    val genre: String = "",
)

@Serializable
data class LibraryTabEntry(val key: String = "", val visible: Boolean = true)

@Serializable
data class HomeLayout(
    val greeting: Boolean = true,
    val tiles: List<Pin> = emptyList(),
    val sections: List<HomeSection> = emptyList(),
)

@Serializable
data class LibraryLayout(
    val tabs: List<LibraryTabEntry> = emptyList(),
    val open: String = "all",
    val settings: Map<String, TabSettings> = emptyMap(),
    val coverSize: Int = 1,
    val pinnedFirst: Boolean = true,
)

@Serializable
data class Layout(
    val v: Int = 1,
    val home: HomeLayout = HomeLayout(),
    val library: LibraryLayout = LibraryLayout(),
    val pins: List<Pin> = emptyList(),
)

@Serializable
data class LayoutEnvelope(val layout: Layout = Layout())

@Serializable
data class RediscoverResponse(val albums: List<Album> = emptyList())

@Serializable
data class OnThisDayPlay(val track: Track = Track(), val playedAt: String = "")

@Serializable
data class OnThisDayResponse(val plays: List<OnThisDayPlay> = emptyList())

@Serializable
data class GenreCount(val name: String = "", val count: Int = 0)

@Serializable
data class QualityOption(val key: String = "", val label: String = "", val count: Int = 0)

// ------------------------------------------------------------ devices (remote control)

@Serializable
data class DeviceQueueItem(val id: String = "", val title: String = "", val artist: String = "", val coverId: String? = null)

/** What a device reports it's doing; the twin of DeviceState in backend lib/devices.ts. */
@Serializable
data class DeviceState(
    val trackId: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumId: String? = null,
    val coverId: String? = null,
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val playing: Boolean = false,
    val volume: Double = 1.0,
    val shuffle: Boolean = false,
    val repeat: String = "off",
    val queue: List<DeviceQueueItem> = emptyList(),
    val offset: Int = 0,
    val index: Int = -1,
    /** The last command this device carried out, so a remote knows its change landed. */
    val ack: String? = null,
    val reportedAt: String = "",
)

@Serializable
data class Device(
    val id: String = "",
    val name: String = "",
    val kind: String = "web",
    val controllable: Boolean = true,
    val state: DeviceState? = null,
    val seenAt: String = "",
)

@Serializable
data class DeviceCommand(val id: String = "", val command: String = "", val args: kotlinx.serialization.json.JsonObject? = null)

@Serializable
data class DeviceReportResult(val commands: List<DeviceCommand> = emptyList(), val controlled: Boolean = false, val name: String = "")

@Serializable
data class DevicesEnvelope(val devices: List<Device> = emptyList(), val version: Long = 0)

@Serializable
data class DeviceCommandsEnvelope(val commands: List<DeviceCommand> = emptyList())

@Serializable
data class CommandSent(val ok: Boolean = false, val id: String = "")

@Serializable
data class DeviceEnvelope(val device: Device = Device())

@Serializable
data class TracksEnvelope(val tracks: List<Track> = emptyList())
