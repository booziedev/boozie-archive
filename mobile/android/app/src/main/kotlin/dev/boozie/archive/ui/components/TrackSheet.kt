package dev.boozie.archive.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.Credits
import dev.boozie.archive.data.Downloads
import dev.boozie.archive.data.Hearts
import dev.boozie.archive.data.LinerNotes
import dev.boozie.archive.data.Track
import dev.boozie.archive.data.friendly
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** What the track menu was opened on, and from where. */
data class TrackSheetRequest(
    val track: Track,
    /** Set when opened from a playlist the viewer can edit. */
    val playlistId: String? = null,
    val onRemovedFromPlaylist: (() -> Unit)? = null,
)

object Sheets {
    val track = MutableStateFlow<TrackSheetRequest?>(null)
    val addToPlaylist = MutableStateFlow<List<Track>?>(null)
    val details = MutableStateFlow<Track?>(null)
    val snackbar = MutableStateFlow<String?>(null)

    fun open(track: Track, playlistId: String? = null, onRemoved: (() -> Unit)? = null) {
        this.track.value = TrackSheetRequest(track, playlistId, onRemoved)
    }

    fun say(text: String) { snackbar.value = text }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetsHost() {
    val request by Sheets.track.collectAsState()
    val adding by Sheets.addToPlaylist.collectAsState()
    val details by Sheets.details.collectAsState()
    request?.let { TrackActions(it) { Sheets.track.value = null } }
    adding?.let { AddToPlaylist(it) { Sheets.addToPlaylist.value = null } }
    details?.let { TrackDetails(it) { Sheets.details.value = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackActions(request: TrackSheetRequest, onDismiss: () -> Unit) {
    val track = request.track
    val nav = LocalNav.current
    val fav by Hearts.data.collectAsState()
    val downloaded by Downloads.ids.collectAsState()
    val scope = rememberCoroutineScope()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = Ink.c850) {
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(track.artId, Modifier.size(56.dp), size = 128, shape = RoundedCornerShape(8.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.title.ifBlank { "Untitled" }, color = Zinc.c100, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    QualityPill(track)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Ink.c700)
            if (!track.isRadio) {
                SheetItem(Icons.AutoMirrored.Rounded.PlaylistPlay, "Play next") { Playback.playNext(listOf(track)); onDismiss() }
                SheetItem(Icons.AutoMirrored.Rounded.QueueMusic, "Add to queue") { Playback.addToQueue(listOf(track)); onDismiss() }
                SheetItem(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist") {
                    onDismiss(); Sheets.addToPlaylist.value = listOf(track)
                }
                val isFav = track.id in fav.ids.track
                SheetItem(if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (isFav) "Remove from liked songs" else "Like") {
                    Hearts.toggle("track", track.id); onDismiss()
                }
                if (track.id in downloaded) {
                    SheetItem(Icons.Rounded.Delete, "Remove download") { Downloads.delete(track.id); onDismiss() }
                } else {
                    SheetItem(Icons.Rounded.Download, "Download (original quality)") {
                        Downloads.enqueue(listOf(track)); Sheets.say("Downloading…"); onDismiss()
                    }
                }
                val playlistId = request.playlistId
                if (playlistId != null) {
                    SheetItem(Icons.Rounded.RemoveCircleOutline, "Remove from this playlist") {
                        scope.launch {
                            runCatching { Api.removeFromPlaylist(playlistId, track.id) }
                                .onSuccess { request.onRemovedFromPlaylist?.invoke(); Sheets.say("Removed from playlist") }
                                .onFailure { Sheets.say(it.friendly()) }
                            onDismiss()
                        }
                    }
                }
                if (track.albumId.isNotBlank()) SheetItem(Icons.Rounded.Album, "Go to album") { onDismiss(); nav.album(track.albumId) }
                if (track.artistId.isNotBlank()) SheetItem(Icons.Rounded.Person, "Go to artist") { onDismiss(); nav.artist(track.artistId) }
                SheetItem(Icons.Rounded.Info, "Track details") { onDismiss(); Sheets.details.value = track }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SheetItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Zinc.c300, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(18.dp))
        Text(label, color = Zinc.c100, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddToPlaylist(tracks: List<Track>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val playlists = dev.boozie.archive.ui.rememberLoader(tracks) { Api.playlists().filter { it.canEdit && it.kind == "manual" } }
    val accent = LocalAccent.current
    fun add(id: String, label: String) {
        scope.launch {
            runCatching { Api.addToPlaylist(id, tracks.map { it.id }) }
                .onSuccess { Sheets.say("Added to $label") }
                .onFailure { Sheets.say(it.friendly()) }
            onDismiss()
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Ink.c850) {
        Column(Modifier.navigationBarsPadding()) {
            Text("Add to playlist", style = MaterialTheme.typography.titleLarge, color = Zinc.c100, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
            SheetItem(Icons.Rounded.Add, "New playlist") { creating = true }
            val list = playlists.data
            if (list == null) LoadingBox()
            else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(list, key = { it.id }) { p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { add(p.id, p.name) }.padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Cover(p.coverId, Modifier.size(44.dp), size = 128, url = dev.boozie.archive.data.Core.absolute(p.coverUrl), placeholder = Icons.AutoMirrored.Rounded.QueueMusic)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${p.trackCount} tracks", color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false },
            containerColor = Ink.c800,
            title = { Text("New playlist") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it.take(100) }, singleLine = true, label = { Text("Name") })
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    scope.launch {
                        runCatching { Api.createPlaylist(name.trim(), null, "private") }
                            .onSuccess { p -> creating = false; add(p.id, p.name) }
                            .onFailure { Sheets.say(it.friendly()) }
                    }
                }) { Text("Create", color = accent.c300) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Cancel", color = Zinc.c400) } },
        )
    }
}

/**
 * Everything the tags say — the site's TrackDetails panel. Credits the tags
 * leave empty, and songs this one samples or covers, come from the archive's
 * liner notes: the tags are drawn at once and those rows follow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackDetails(track: Track, onDismiss: () -> Unit) {
    // A failure, or an archive without the feature, just leaves the tags as they are.
    val online by produceState<LinerNotes?>(null, track.id) {
        value = runCatching { Api.linerNotes(track.id) }.getOrNull()
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Ink.c850) {
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(track.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleLarge, color = Zinc.c100, modifier = Modifier.weight(1f))
                androidx.compose.material3.IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close", tint = Zinc.c400) }
            }
            Text(track.artist, color = Zinc.c400, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(14.dp))
            val credits = buildList {
                addAll((track.credits ?: Credits()).orElse(online?.credits ?: Credits()).rows())
                online?.let { addAll(it.relationRows()) }
                val sources = online?.sourceNames().orEmpty()
                if (isNotEmpty() && sources.isNotEmpty()) add("Credits from" to sources)
            }
            credits.forEach { (k, v) -> DetailRow(k, v) }
            if (credits.isNotEmpty()) Spacer(Modifier.height(12.dp))
            val rows = buildList {
                add("Album" to track.album)
                add("Album artist" to track.albumArtist)
                track.year?.let { add("Year" to it.toString()) }
                if (track.trackNo != null) add("Track" to listOfNotNull(track.discNo?.let { "Disc $it" }, "No. ${track.trackNo}").joinToString(" · "))
                if (track.genres.isNotEmpty()) add("Genre" to track.genres.joinToString(", "))
                add("Duration" to formatDuration(track.duration))
                add("Format" to qualityLabel(track))
                track.codec?.let { add("Codec" to it) }
                track.sampleRate?.let { add("Sample rate" to "${it / 1000.0} kHz") }
                track.bitsPerSample?.let { add("Bit depth" to "$it-bit") }
                track.channels?.let { add("Channels" to it.toString()) }
                track.bitrate?.let { add("Bitrate" to "${(if (it > 5000) it / 1000 else it).toInt()} kbps") }
                if (track.size > 0) add("File size" to formatBytes(track.size))
                track.bpm?.let { add("BPM" to "%.0f".format(it)) }
                track.key?.let { add("Key" to it) }
                track.mood?.let { add("Mood" to it) }
                track.isrc?.let { add("ISRC" to it) }
                track.work?.let { add("Work" to it) }
                track.movement?.let { add("Movement" to it) }
                track.replayGain?.trackGainDb?.let { add("ReplayGain" to "%+.2f dB".format(it)) }
                add("Path" to track.path)
            }.filter { it.second.isNotBlank() }
            rows.forEach { (k, v) -> DetailRow(k, v) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, color = Zinc.c500, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(110.dp))
        Text(value, color = Zinc.c200, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}
