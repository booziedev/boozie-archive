package dev.boozie.archive.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Downloads
import dev.boozie.archive.data.Prefs
import dev.boozie.archive.data.Track
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Track ⇄ MediaItem, and where each one's audio comes from. */
object MediaItems {
    private const val EXTRA_TRACK = "boozie.track"

    /** Every track handed to the player, by id, so the UI never re-parses. */
    private val known = ConcurrentHashMap<String, Track>()

    fun remember(track: Track) { if (track.id.isNotBlank()) known[track.id] = track }

    fun build(track: Track): MediaItem {
        remember(track)
        val meta = MediaMetadata.Builder()
            .setTitle(track.title.ifBlank { "Untitled" })
            .setArtist(track.artist.ifBlank { "Unknown artist" })
            .setAlbumTitle(track.album.ifBlank { null })
            .setAlbumArtist(track.albumArtist.ifBlank { null })
            .setTrackNumber(track.trackNo)
            .setDiscNumber(track.discNo)
            .setReleaseYear(track.year)
            .setArtworkUri(Core.coverUrl(track.artId, 640)?.let(Uri::parse))
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setExtras(Bundle().apply { putString(EXTRA_TRACK, Core.json.encodeToString(track)) })
            .build()
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(uriFor(track.id))
            .setMediaMetadata(meta)
            .build()
    }

    /** Re-attaches the URI on the session side (see PlaybackService). */
    fun resolve(item: MediaItem): MediaItem {
        trackOf(item)?.let { remember(it) }
        return item.buildUpon().setUri(uriFor(item.mediaId)).build()
    }

    /**
     * The downloaded original when there is one (and the setting allows), else
     * the direct-play stream. Both are the same bytes; the local copy just
     * doesn't need a signal.
     */
    fun uriFor(trackId: String): Uri {
        if (Prefs.preferDownloads.value && !trackId.startsWith("rd_")) {
            Downloads.localPath(trackId)?.let { return Uri.fromFile(File(it)) }
        }
        return Uri.parse(Core.streamUrl(trackId))
    }

    fun trackOf(item: MediaItem?): Track? {
        if (item == null) return null
        known[item.mediaId]?.let { return it }
        val raw = item.mediaMetadata.extras?.getString(EXTRA_TRACK) ?: return null
        return runCatching { Core.json.decodeFromString<Track>(raw) }.getOrNull()?.also { remember(it) }
    }
}
