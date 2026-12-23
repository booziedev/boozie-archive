package dev.boozie.archive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.boozie.archive.data.Album
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Hearts
import dev.boozie.archive.data.HomeSection
import dev.boozie.archive.data.LayoutStore
import dev.boozie.archive.data.Pin
import dev.boozie.archive.data.Social
import dev.boozie.archive.data.Track
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.Navigator
import dev.boozie.archive.ui.Routes
import dev.boozie.archive.ui.components.Cover
import dev.boozie.archive.ui.components.SectionHeader
import dev.boozie.archive.ui.components.formatDuration
import dev.boozie.archive.ui.rememberLoader
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.launch

val SectionTitles = mapOf(
    "resume" to "Resume", "tiles" to "Quick tiles", "pinned" to "Pinned", "friends" to "Friends listening",
    "recent" to "Recently added", "jump" to "Jump back in", "wrapped" to "Made from your listening",
    "rediscover" to "Rediscover", "onthisday" to "On this day", "top" to "Top this week",
    "genre" to "Genre spotlight", "random" to "From the vault", "artists" to "Favourite artists", "radio" to "Radio stations",
)

val SectionBlurbs = mapOf(
    "resume" to "Pick up where you left off", "tiles" to "Shortcuts you choose", "pinned" to "Albums, playlists and artists you pin",
    "friends" to "What your friends are playing", "recent" to "New in the archive", "jump" to "Your last plays",
    "wrapped" to "Playlists built from your plays", "rediscover" to "Loved once, not played lately",
    "onthisday" to "What you played a year ago", "top" to "Your most played albums", "genre" to "Pick a genre: \"More jazz\"",
    "random" to "A fresh shuffle each visit", "artists" to "From your hearts", "radio" to "Your saved stations",
)

fun sectionTitle(s: HomeSection) = if (s.type == "genre" && s.genre.isNotBlank()) "More ${s.genre}" else SectionTitles[s.type] ?: s.type

/** One thing a section shows, whatever it is. */
data class HomeEntry(
    val key: String,
    val title: String,
    val subtitle: String = "",
    val coverId: String? = null,
    val url: String? = null,
    val round: Boolean = false,
    val icon: ImageVector? = null,
    val onClick: () -> Unit,
)

fun pinIcon(kind: String): ImageVector = when (kind) {
    "liked" -> Icons.Rounded.Favorite
    "downloads" -> Icons.Rounded.DownloadForOffline
    "recap" -> Icons.Rounded.BarChart
    "radio" -> Icons.Rounded.Radio
    "genre" -> Icons.Rounded.Sell
    "playlist" -> Icons.AutoMirrored.Rounded.QueueMusic
    "artist" -> Icons.Rounded.Person
    else -> Icons.Rounded.Album
}

fun openPin(nav: Navigator, p: Pin) {
    when (p.kind) {
        "album" -> nav.album(p.id)
        "playlist" -> nav.playlist(p.id)
        "artist" -> nav.artist(p.id)
        "liked" -> nav.go("library?tab=liked")
        "downloads" -> nav.go("library?tab=downloads")
        "recap" -> nav.go("recap")
        "radio" -> nav.go(Routes.RADIO)
        "genre" -> nav.go("genre/${Core.enc(p.id)}")
    }
}

/** A pinned playlist's cover: its uploaded picture, else the collage the server picked. */
data class ListCover(val url: String?, val coverId: String?)

/**
 * Pins keep only a playlist's id and name, so its cover comes from the
 * member's playlists (the kept copy first, so it draws offline too).
 */
@Composable
fun rememberPlaylistCovers(): Map<String, ListCover> {
    val lists = rememberLoader("playlists", cached = { Core.cached<dev.boozie.archive.data.PlaylistsResponse>("/api/playlists")?.playlists }) { Api.playlists() }
    return lists.data.orEmpty().associate { it.id to ListCover(Core.absolute(it.coverUrl), it.coverId) }
}

fun pinEntry(nav: Navigator, p: Pin, covers: Map<String, ListCover> = emptyMap()): HomeEntry {
    val art = p.kind == "album" || p.kind == "artist"
    val list = if (p.kind == "playlist") covers[p.id]?.takeIf { it.url != null || it.coverId != null } else null
    return HomeEntry(
        key = "${p.kind}:${p.id}", title = p.name, subtitle = p.subtitle,
        coverId = if (art) p.id else list?.coverId, url = list?.url, round = p.kind == "artist",
        icon = if (art || list != null) null else pinIcon(p.kind), onClick = { openPin(nav, p) },
    )
}

@Composable
private fun EntryCover(e: HomeEntry, modifier: Modifier) {
    val accent = LocalAccent.current
    if (e.icon != null) {
        Box(
            modifier.clip(if (e.round) CircleShape else RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(accent.c500, accent.c900))),
            contentAlignment = Alignment.Center,
        ) { Icon(e.icon, null, tint = Color.White, modifier = Modifier.fillMaxSize(0.4f)) }
    } else {
        Cover(e.coverId, modifier, url = e.url, shape = if (e.round) CircleShape else RoundedCornerShape(10.dp))
    }
}

private val RowWidth = mapOf("s" to 116.dp, "m" to 152.dp, "l" to 196.dp)
private val GridColumns = mapOf("s" to 4, "m" to 3, "l" to 2)

/** Lays out a section's entries as a row, a grid or a list. Not lazy vertically: it lives inside Home's list. */
@Composable
fun EntryCollection(entries: List<HomeEntry>, view: String, size: String) {
    when (view) {
        "list" -> Column {
            val cover: Dp = when (size) { "s" -> 38.dp; "l" -> 60.dp; else -> 48.dp }
            entries.forEach { e ->
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = e.onClick).padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EntryCover(e, Modifier.size(cover))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.title, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (e.subtitle.isNotBlank()) Text(e.subtitle, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        "grid" -> Column(Modifier.padding(horizontal = 10.dp)) {
            val cols = GridColumns[size] ?: 3
            entries.chunked(cols).forEach { rowItems ->
                Row(Modifier.fillMaxWidth()) {
                    rowItems.forEach { e -> Box(Modifier.weight(1f)) { EntryCard(e, Modifier.fillMaxWidth()) } }
                    repeat(cols - rowItems.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        else -> LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
            items(entries, key = { it.key }) { e -> EntryCard(e, Modifier.width(RowWidth[size] ?: 152.dp)) }
        }
    }
}

@Composable
private fun EntryCard(e: HomeEntry, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = e.onClick).padding(6.dp)) {
        EntryCover(e, Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(7.dp))
        Text(e.title.ifBlank { "Untitled" }, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (e.subtitle.isNotBlank()) Text(e.subtitle, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun albumEntry(nav: Navigator, a: Album) = HomeEntry(
    key = a.id, title = a.name, subtitle = listOfNotNull(a.artistName.ifBlank { null }, a.year?.toString()).joinToString(" · "),
    coverId = a.id, onClick = { nav.album(a.id) },
)

private fun trackEntries(tracks: List<Track>, subtitle: (Track, Int) -> String = { t, _ -> t.artist }) = tracks.mapIndexed { i, t ->
    HomeEntry(key = "${t.id}-$i", title = t.title, subtitle = subtitle(t, i), coverId = t.artId, onClick = { Playback.play(tracks, i) })
}

/** The data behind one section, as entries; null while loading. */
@Composable
private fun sectionEntries(s: HomeSection): List<HomeEntry>? {
    val nav = LocalNav.current
    val layout by LayoutStore.layout.collectAsState()
    val fav by Hearts.data.collectAsState()
    val statuses by Social.statuses.collectAsState()
    return when (s.type) {
        "pinned" -> {
            val covers = rememberPlaylistCovers()
            layout.pins.take(s.count).map { pinEntry(nav, it, covers) }
        }
        "artists" -> fav.items.artists.take(s.count).map { a ->
            HomeEntry(a.id, a.name, "${a.albumCount} albums", coverId = if (a.hasCover) a.id else null, round = true, icon = if (a.hasCover) null else Icons.Rounded.Person, onClick = { nav.artist(a.id) })
        }
        "recent" -> rememberLoader("home-recent-${s.count}", cached = { Core.cached<List<Album>>("/api/recent?limit=${s.count}") }) { Api.recentAlbums(s.count) }.data?.map { albumEntry(nav, it) }
        "random" -> rememberLoader("home-random-${s.count}") { Api.albums(sort = "random", limit = s.count).items }.data?.map { albumEntry(nav, it) }
        "genre" -> if (s.genre.isBlank()) emptyList()
            else rememberLoader("home-genre-${s.id}-${s.genre}-${s.count}") { Api.albumsByGenre(s.genre, s.count) }.data?.map { albumEntry(nav, it) }
        "rediscover" -> rememberLoader("home-rediscover-${s.count}") { Api.rediscover(s.count) }.data?.map { albumEntry(nav, it) }
        "top" -> rememberLoader("home-top-${s.count}") { Api.top("album", "week", s.count) }.data?.map { e ->
            HomeEntry(e.key, e.name, listOfNotNull(e.subtitle, "${e.plays} plays").joinToString(" · "), coverId = e.albumId ?: e.key, onClick = { nav.album(e.albumId ?: e.key) })
        }
        "wrapped" -> rememberLoader("home-wrapped") { runCatching { Api.wrapped() }.getOrDefault(emptyList()) }.data?.map { w ->
            HomeEntry(w.playlist.id, w.playlist.name, "${w.playlist.trackCount} tracks", coverId = w.playlist.coverId, url = Core.absolute(w.playlist.coverUrl), onClick = { nav.playlist(w.playlist.id) })
        }
        "jump" -> {
            val scope = rememberCoroutineScope()
            rememberLoader("home-jump-${s.count}") { Api.recentPlays(s.count * 2) }.data?.distinctBy { it.trackId }?.take(s.count)?.map { p ->
                HomeEntry(p.id, p.title, p.artist, coverId = p.albumId, onClick = { scope.launch { playById(p.trackId) } })
            }
        }
        "onthisday" -> rememberLoader("home-otd-${s.count}") { Api.onThisDay(s.count) }.data?.let { plays ->
            trackEntries(plays.map { it.track }) { t, i -> "${t.artist} · ${plays.getOrNull(i)?.playedAt?.take(10) ?: ""}" }
        }
        "radio" -> rememberLoader("home-radio") { Api.stations().filter { !it.disabled } }.data?.take(s.count)?.map { st ->
            val asTrack = Track(id = st.id, title = st.name, artist = "Radio", albumArtist = "Radio", album = st.country ?: "Radio")
            HomeEntry(st.id, st.name, listOfNotNull(st.country, st.codec?.uppercase()).joinToString(" · "), url = Core.absolute(st.coverUrl) ?: st.faviconUrl, icon = if (st.coverUrl == null && st.faviconUrl == null) Icons.Rounded.Radio else null, onClick = { Playback.play(listOf(asTrack)) })
        }
        "friends" -> rememberLoader("home-friends") { runCatching { Api.friends().friends }.getOrDefault(emptyList()) }.data?.let { friends ->
            friends.mapNotNull { f -> (statuses[f.id] ?: f.listeningNow)?.takeIf { it.trackId.isNotBlank() }?.let { f to it } }.take(s.count).map { (f, now) ->
                HomeEntry(f.id, f.name, "${now.title} · ${now.artist}", coverId = now.coverId ?: now.albumId, onClick = { nav.profile(f.username) })
            }
        }
        else -> emptyList()
    }
}

/** One Home section, drawn as the layout says. Draws nothing when it has nothing to show. */
@Composable
fun HomeSectionBlock(s: HomeSection) {
    when (s.type) {
        "resume" -> ResumeCard()
        "tiles" -> QuickTiles()
        else -> {
            val entries = sectionEntries(s)
            if (entries != null && entries.isEmpty()) return
            Column {
                SectionHeader(sectionTitle(s))
                if (entries == null) Box(Modifier.fillMaxWidth().height(120.dp))
                else EntryCollection(entries, s.view, s.size)
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun ResumeCard() {
    val state by Playback.state.collectAsState()
    val scope = rememberCoroutineScope()
    val last = rememberLoader("resume-last") { Api.recentPlays(1).firstOrNull() }.data
    val track = state.track
    val title = track?.title ?: last?.title ?: return
    val artist = track?.artist ?: last?.artist ?: ""
    val accent = LocalAccent.current
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(Ink.c800.copy(alpha = 0.85f)).border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(16.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(track?.artId ?: last?.albumId, Modifier.size(52.dp), size = 128)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    track == null -> "PICK UP WHERE YOU LEFT OFF"
                    state.isPlaying -> "NOW PLAYING"
                    state.durationMs > 0 -> "RESUME · ${formatDuration((state.durationMs - state.positionMs) / 1000.0)} LEFT"
                    else -> "PAUSED"
                },
                color = accent.c300, style = MaterialTheme.typography.labelSmall,
            )
            Text(title, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artist, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(Color.White).clickable {
                if (track != null) Playback.toggle() else last?.let { p -> scope.launch { playById(p.trackId) } }
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (track != null && state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.isPlaying) "Pause" else "Play", tint = Ink.c950)
        }
    }
}

@Composable
private fun QuickTiles() {
    val nav = LocalNav.current
    val layout by LayoutStore.layout.collectAsState()
    val tiles = layout.home.tiles
    val covers = rememberPlaylistCovers()
    if (tiles.isEmpty()) return
    val accent = LocalAccent.current
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { t ->
                    Row(
                        Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(12.dp))
                            .background(Brush.linearGradient(listOf(Ink.c750, Ink.c800)))
                            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp))
                            .clickable { openPin(nav, t) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val list = if (t.kind == "playlist") covers[t.id]?.takeIf { it.url != null || it.coverId != null } else null
                        if (t.kind == "album" || t.kind == "artist" || list != null) {
                            Cover(list?.coverId ?: t.id, Modifier.size(56.dp), size = 128, url = list?.url, shape = RoundedCornerShape(0.dp))
                        } else {
                            Box(Modifier.size(56.dp).background(Brush.linearGradient(listOf(accent.c500, accent.c700))), contentAlignment = Alignment.Center) {
                                Icon(pinIcon(t.kind), null, tint = Color.White)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(t.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 8.dp))
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A genre spotlight tile opens this: the genre's albums. */
@Composable
fun GenreScreen(genre: String) {
    val nav = LocalNav.current
    val loader = rememberLoader("genre-$genre") { Api.albumsByGenre(genre, 60) }
    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
        TopBar(genre)
        Loaded(loader, empty = { it.isEmpty() }, emptyText = "No albums in this genre.") { albums ->
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                androidx.compose.foundation.lazy.grid.GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(10.dp, 4.dp, 10.dp, 24.dp),
            ) {
                items(albums.size) { i -> dev.boozie.archive.ui.components.AlbumCard(albums[i], { nav.album(albums[i].id) }) }
            }
        }
    }
}
