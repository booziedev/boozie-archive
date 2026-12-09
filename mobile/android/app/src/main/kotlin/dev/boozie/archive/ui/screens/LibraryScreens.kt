package dev.boozie.archive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boozie.archive.data.Album
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.Artist
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Downloads
import dev.boozie.archive.data.Hearts
import dev.boozie.archive.data.Page
import dev.boozie.archive.data.Track
import dev.boozie.archive.data.friendly
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.components.AlbumCard
import dev.boozie.archive.ui.components.ArtistCard
import dev.boozie.archive.ui.components.CircleAction
import dev.boozie.archive.ui.components.Cover
import dev.boozie.archive.ui.components.GhostButton
import dev.boozie.archive.ui.components.GlowButton
import dev.boozie.archive.ui.components.HeartButton
import dev.boozie.archive.ui.components.LoadingBox
import dev.boozie.archive.ui.components.MessageBox
import dev.boozie.archive.ui.components.Pill
import dev.boozie.archive.ui.components.PlaylistCard
import dev.boozie.archive.ui.components.SectionHeader
import dev.boozie.archive.ui.components.Sheets
import dev.boozie.archive.ui.components.TrackRow
import dev.boozie.archive.ui.components.formatBytes
import dev.boozie.archive.ui.components.formatLong
import dev.boozie.archive.ui.components.isHiRes
import dev.boozie.archive.ui.components.qualityLabel
import dev.boozie.archive.ui.rememberLoader
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.launch

// ------------------------------------------------------------ paging

/** A growing list fed page by page from a paged endpoint. */
private class Pager<T>(val fetch: suspend (offset: Int) -> Page<T>) {
    val items = mutableStateListOf<T>()
    var total by mutableIntStateOf(-1)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    val done get() = total >= 0 && items.size >= total

    suspend fun more() {
        if (loading || done) return
        loading = true
        runCatching { fetch(items.size) }
            .onSuccess { page -> items.addAll(page.items); total = page.total; error = null }
            .onFailure { error = it.friendly(); if (total < 0) total = items.size }
        loading = false
    }
}

@Composable
private fun LoadMoreWhenNearEnd(state: LazyGridState, pager: Pager<*>) {
    val near by remember {
        derivedStateOf {
            val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= state.layoutInfo.totalItemsCount - 12
        }
    }
    LaunchedEffect(near, pager.items.size) { if (near) pager.more() }
}

@Composable
private fun SortChips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val accent = LocalAccent.current
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options, key = { it.first }) { (key, label) ->
            FilterChip(
                selected = key == selected,
                onClick = { onSelect(key) },
                label = { Text(label) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = accent.c500.copy(alpha = 0.2f),
                    selectedLabelColor = accent.c200,
                    containerColor = Ink.c800.copy(alpha = 0.6f),
                    labelColor = Zinc.c300,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true, selected = key == selected,
                    borderColor = Color.White.copy(alpha = 0.08f), selectedBorderColor = accent.c500.copy(alpha = 0.4f),
                ),
            )
        }
    }
}

// ------------------------------------------------------------ artists & albums

@Composable
fun ArtistsScreen() {
    val nav = LocalNav.current
    var sort by rememberSaveable { mutableStateOf("name") }
    val pager = remember(sort) { Pager { offset -> Api.artists(sort = sort, offset = offset) } }
    val grid = rememberLazyGridState()
    LoadMoreWhenNearEnd(grid, pager)
    Column(Modifier.fillMaxSize()) {
        TopBar("Artists", back = false)
        SortChips(listOf("name" to "A–Z", "recent" to "Recently added", "tracks" to "Most tracks", "random" to "Shuffle"), sort) { sort = it }
        Spacer(Modifier.height(6.dp))
        LazyVerticalGrid(GridCells.Adaptive(118.dp), state = grid, contentPadding = PaddingValues(10.dp, 4.dp, 10.dp, 24.dp)) {
            items(pager.items, key = { it.id }) { a -> ArtistCard(a, { nav.artist(a.id) }) }
            footer(pager)
        }
    }
}

@Composable
fun AlbumsScreen() {
    val nav = LocalNav.current
    var sort by rememberSaveable { mutableStateOf("recent") }
    val pager = remember(sort) { Pager { offset -> Api.albums(sort = sort, offset = offset) } }
    val grid = rememberLazyGridState()
    LoadMoreWhenNearEnd(grid, pager)
    Column(Modifier.fillMaxSize()) {
        TopBar("Albums", back = false)
        SortChips(listOf("recent" to "Recently added", "name" to "A–Z", "year" to "Year", "random" to "Shuffle"), sort) { sort = it }
        Spacer(Modifier.height(6.dp))
        LazyVerticalGrid(GridCells.Adaptive(150.dp), state = grid, contentPadding = PaddingValues(10.dp, 4.dp, 10.dp, 24.dp)) {
            items(pager.items, key = { it.id }) { a -> AlbumCard(a, { nav.album(a.id) }) }
            footer(pager)
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.footer(pager: Pager<*>) {
    item(span = { GridItemSpan(maxLineSpan) }) {
        when {
            pager.error != null && pager.items.isEmpty() -> MessageBox("Couldn't load this", pager.error)
            pager.loading || pager.total < 0 -> LoadingBox()
            pager.items.isEmpty() -> MessageBox("Nothing here yet.")
            else -> Spacer(Modifier.height(8.dp))
        }
    }
}

/** The big header shared by album, artist and playlist pages. */
@Composable
private fun CollectionHeader(
    coverId: String?,
    title: String,
    subtitle: String?,
    meta: String?,
    coverUrl: String? = null,
    round: Boolean = false,
    onSubtitle: (() -> Unit)? = null,
    pills: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(
            coverId,
            Modifier.size(240.dp).shadow(36.dp, if (round) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(14.dp), ambientColor = Color.Black, spotColor = Color.Black),
            size = 640, url = coverUrl,
            shape = if (round) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(14.dp),
            placeholder = if (round) Icons.Rounded.Person else Icons.Rounded.Album,
        )
        Spacer(Modifier.height(18.dp))
        Text(title.ifBlank { "Untitled" }, style = MaterialTheme.typography.headlineMedium, color = Zinc.c100, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle, color = LocalAccent.current.c300, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp).then(if (onSubtitle != null) Modifier.clickable(onClick = onSubtitle) else Modifier),
            )
        }
        if (!meta.isNullOrBlank()) Text(meta, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp), textAlign = TextAlign.Center)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { pills() }
    }
}


/** Play · Shuffle · download · heart, under a header. */
@Composable
private fun CollectionActions(
    tracks: List<Track>,
    heartKind: String? = null,
    heartId: String? = null,
    extra: @Composable () -> Unit = {},
) {
    val downloaded by Downloads.ids.collectAsState()
    val progress by Downloads.progress.collectAsState()
    val all = tracks.isNotEmpty() && tracks.all { it.id in downloaded }
    val busy = tracks.any { progress[it.id]?.state == "running" || progress[it.id]?.state == "queued" }
    val doneCount = tracks.count { it.id in downloaded }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlowButton("Play", Icons.Rounded.PlayArrow, { Playback.play(tracks) }, Modifier.weight(1f), enabled = tracks.isNotEmpty())
            GhostButton("Shuffle", Icons.Rounded.Shuffle, { Playback.play(tracks, shuffle = true) }, Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircleAction(
                if (all) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                if (all) "Downloaded" else "Download",
                onClick = {
                    if (all) Sheets.say("All downloaded — remove from Library › Downloads")
                    else { Downloads.enqueue(tracks); Sheets.say("Downloading ${tracks.size - doneCount} tracks in original quality") }
                },
                tint = if (all) LocalAccent.current.c400 else Zinc.c200,
            )
            CircleAction(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist", { Sheets.addToPlaylist.value = tracks })
            CircleAction(Icons.AutoMirrored.Rounded.QueueMusic, "Add to queue", { Playback.addToQueue(tracks) })
            if (heartKind != null && heartId != null) {
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { HeartButton(heartKind, heartId) }
            }
            extra()
        }
        if (busy) {
            Spacer(Modifier.height(10.dp))
            Text("Downloading $doneCount of ${tracks.size}…", color = Zinc.c400, style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(
                progress = { if (tracks.isEmpty()) 0f else doneCount / tracks.size.toFloat() },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(50)),
                color = LocalAccent.current.c400, trackColor = Color.White.copy(alpha = 0.08f),
            )
        }
    }
}

@Composable
fun AlbumScreen(id: String) {
    val nav = LocalNav.current
    val loader = rememberLoader(id, cached = { Core.cached<dev.boozie.archive.data.AlbumDetail>("/api/albums/${Core.enc(id)}") }) { Api.album(id) }
    val playing by Playback.state.collectAsState()
    Column(Modifier.fillMaxSize()) {
        TopBar("")
        Loaded(loader) { d ->
            val tracks = d.tracks
            val multiDisc = tracks.mapNotNull { it.discNo }.distinct().size > 1
            val sample = tracks.maxByOrNull { (it.bitsPerSample ?: 0) * 1_000_000 + (it.sampleRate ?: 0) }
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    CollectionHeader(
                        d.album.id, d.album.name, d.album.artistName,
                        listOfNotNull(
                            d.album.year?.toString(),
                            "${tracks.size} track${if (tracks.size == 1) "" else "s"}",
                            formatLong(tracks.sumOf { it.duration ?: 0.0 }),
                        ).joinToString(" · "),
                        onSubtitle = { nav.artist(d.album.artistId) },
                    ) {
                        sample?.let { t -> Pill(if (isHiRes(t)) "Hi-Res · ${qualityLabel(t)}" else qualityLabel(t), highlighted = t.lossless) }
                        d.album.genres.firstOrNull()?.let { Pill(it) }
                    }
                }
                item { CollectionActions(tracks, "album", d.album.id) }
                var lastDisc: Int? = null
                tracks.forEach { t ->
                    if (multiDisc && t.discNo != lastDisc) {
                        lastDisc = t.discNo
                        item(key = "disc-${t.discNo}") {
                            Text("DISC ${t.discNo ?: "?"}", color = Zinc.c500, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp))
                        }
                    }
                    item(key = t.id) {
                        TrackRow(
                            t, onClick = { Playback.play(tracks, tracks.indexOf(t)) }, onMore = { Sheets.open(t) },
                            number = t.trackNo, showCover = false,
                            current = playing.track?.id == t.id, playing = playing.isPlaying,
                            subtitle = t.artist.takeIf { it != d.album.artistName } ?: qualityLabel(t),
                        )
                    }
                }
                d.tracks.firstOrNull()?.credits?.label?.firstOrNull()?.let { label ->
                    item { Text("℗ $label", color = Zinc.c600, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(20.dp)) }
                }
            }
        }
    }
}

@Composable
fun ArtistScreen(id: String) {
    val nav = LocalNav.current
    val loader = rememberLoader(id, cached = { Core.cached<dev.boozie.archive.data.ArtistDetail>("/api/artists/${Core.enc(id)}") }) { Api.artist(id) }
    val topTracks = rememberLoader("tracks-$id") { Api.artistTracks(id, 500).items }
    val playing by Playback.state.collectAsState()
    Column(Modifier.fillMaxSize()) {
        TopBar("")
        Loaded(loader) { d ->
            val tracks = topTracks.data.orEmpty()
            LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    CollectionHeader(
                        if (d.artist.hasCover) d.artist.id else null, d.artist.name, null,
                        "${d.artist.albumCount} albums · ${d.artist.trackCount} tracks", round = true,
                    ) { d.artist.genres.take(2).forEach { Pill(it) } }
                }
                item(span = { GridItemSpan(maxLineSpan) }) { CollectionActions(tracks, "artist", d.artist.id) }
                if (tracks.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader("Tracks") }
                    items(tracks.take(5), key = { "t" + it.id }, span = { GridItemSpan(maxLineSpan) }) { t ->
                        TrackRow(
                            t, onClick = { Playback.play(tracks, tracks.indexOf(t)) }, onMore = { Sheets.open(t) },
                            current = playing.track?.id == t.id, playing = playing.isPlaying,
                        )
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader("Albums") }
                items(d.albums, key = { it.id }) { a -> AlbumCard(a, { nav.album(a.id) }) }
            }
        }
    }
}

// ------------------------------------------------------------ library

@Composable
fun LibraryScreen(initialTab: String?) {
    val tabs = listOf("playlists" to "Playlists", "liked" to "Liked songs", "albums" to "Albums", "artists" to "Artists", "downloads" to "Downloads")
    var selected by rememberSaveable { mutableIntStateOf(tabs.indexOfFirst { it.first == initialTab }.coerceAtLeast(0)) }
    val accent = LocalAccent.current
    Column(Modifier.fillMaxSize()) {
        TopBar("Library", back = false)
        ScrollableTabRow(
            selectedTabIndex = selected, containerColor = Color.Transparent, edgePadding = 12.dp,
            contentColor = Zinc.c100, divider = {},
            indicator = { pos -> TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[selected]), color = accent.c400) },
        ) {
            tabs.forEachIndexed { i, (_, label) ->
                Tab(selected = i == selected, onClick = { selected = i }, text = { Text(label) }, selectedContentColor = Zinc.c100, unselectedContentColor = Zinc.c500)
            }
        }
        when (tabs[selected].first) {
            "playlists" -> PlaylistsTab()
            "liked" -> LikedTab()
            "albums" -> SavedAlbumsTab()
            "artists" -> SavedArtistsTab()
            else -> DownloadsTab()
        }
    }
}

@Composable
private fun PlaylistsTab() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val loader = rememberLoader("playlists", cached = { Core.cached<dev.boozie.archive.data.PlaylistsResponse>("/api/playlists")?.playlists }) { Api.playlists() }
    var creating by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    // Shown only when the admin has set NAVIDROME_URL on the server.
    val navidrome = rememberLoader("navidrome-enabled") { Api.navidromeEnabled() }
    Loaded(loader) { list ->
        LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(10.dp, 10.dp, 10.dp, 24.dp)) {
            if (navidrome.data == true) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    GhostButton("Import from Navidrome", Icons.Rounded.Download, { importing = true }, Modifier.fillMaxWidth().padding(6.dp))
                }
            }
            item {
                Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { creating = true }.padding(6.dp)) {
                    Box(
                        Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(LocalAccent.current.c500.copy(alpha = 0.3f), Ink.c800))),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Add, null, tint = Color.White, modifier = Modifier.size(40.dp)) }
                    Spacer(Modifier.height(8.dp))
                    Text("New playlist", color = Zinc.c100, style = MaterialTheme.typography.titleSmall)
                }
            }
            items(list, key = { it.id }) { p -> PlaylistCard(p, { nav.playlist(p.id) }) }
        }
    }
    if (importing) NavidromeImportSheet(onDismiss = { importing = false }, onImported = { loader.reload() })
    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false }, containerColor = Ink.c800,
            title = { Text("New playlist") },
            text = { BoozieField(name, { name = it.take(100) }, "Name") },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    scope.launch {
                        runCatching { Api.createPlaylist(name.trim(), null, "private") }
                            .onSuccess { creating = false; name = ""; loader.reload(); nav.playlist(it.id) }
                            .onFailure { Sheets.say(it.friendly()) }
                    }
                }) { Text("Create", color = LocalAccent.current.c300) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Cancel", color = Zinc.c400) } },
        )
    }
}

@Composable
private fun LikedTab() {
    val fav by Hearts.data.collectAsState()
    val playing by Playback.state.collectAsState()
    LaunchedEffect(Unit) { Hearts.refresh() }
    val tracks = fav.items.tracks.filter { it.id in fav.ids.track }
    if (tracks.isEmpty()) { MessageBox("No liked songs yet", "Tap the heart on any track.", icon = Icons.Rounded.Favorite); return }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item { CollectionActions(tracks) }
        items(tracks, key = { it.id }) { t ->
            TrackRow(t, onClick = { Playback.play(tracks, tracks.indexOf(t)) }, onMore = { Sheets.open(t) }, current = playing.track?.id == t.id, playing = playing.isPlaying)
        }
    }
}

@Composable
private fun SavedAlbumsTab() {
    val nav = LocalNav.current
    val fav by Hearts.data.collectAsState()
    val albums = fav.items.albums.filter { it.id in fav.ids.album }
    if (albums.isEmpty()) { MessageBox("No saved albums", "Heart an album to keep it here.", icon = Icons.Rounded.Favorite); return }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(10.dp, 10.dp, 10.dp, 24.dp)) {
        items(albums, key = { it.id }) { a: Album -> AlbumCard(a, { nav.album(a.id) }) }
    }
}

@Composable
private fun SavedArtistsTab() {
    val nav = LocalNav.current
    val fav by Hearts.data.collectAsState()
    val artists = fav.items.artists.filter { it.id in fav.ids.artist }
    if (artists.isEmpty()) { MessageBox("No saved artists", "Heart an artist to keep them here.", icon = Icons.Rounded.Favorite); return }
    LazyVerticalGrid(GridCells.Adaptive(118.dp), contentPadding = PaddingValues(10.dp, 10.dp, 10.dp, 24.dp)) {
        items(artists, key = { it.id }) { a: Artist -> ArtistCard(a, { nav.artist(a.id) }) }
    }
}

@Composable
private fun DownloadsTab() {
    val ids by Downloads.ids.collectAsState()
    val bytes by Downloads.bytes.collectAsState()
    val progress by Downloads.progress.collectAsState()
    val playing by Playback.state.collectAsState()
    val loader = rememberLoader(ids) { Downloads.tracks() }
    var confirmClear by remember { mutableStateOf(false) }
    val active = progress.filterValues { it.state == "running" || it.state == "queued" }
    val failed = progress.filterValues { it.state == "failed" }
    Loaded(loader) { tracks ->
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.DownloadForOffline, null, tint = LocalAccent.current.c400)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${tracks.size} tracks · ${formatBytes(bytes)}", color = Zinc.c100, style = MaterialTheme.typography.titleSmall)
                        Text("Original files, byte for byte — they play with no signal.", color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
                    }
                    if (tracks.isNotEmpty()) IconButton(onClick = { confirmClear = true }) { Icon(Icons.Rounded.Delete, "Remove all", tint = Zinc.c400) }
                }
            }
            if (active.isNotEmpty()) {
                item {
                    val running = active.values.firstOrNull { it.state == "running" }
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Text("Downloading · ${active.size} left", color = Zinc.c300, style = MaterialTheme.typography.bodySmall)
                        val frac = running?.let { r -> r.total?.takeIf { it > 0 }?.let { r.received / it.toFloat() } }
                        if (frac != null) LinearProgressIndicator(progress = { frac }, Modifier.fillMaxWidth().padding(top = 6.dp), color = LocalAccent.current.c400, trackColor = Color.White.copy(alpha = 0.08f))
                        else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp), color = LocalAccent.current.c400, trackColor = Color.White.copy(alpha = 0.08f))
                    }
                }
            }
            if (failed.isNotEmpty()) {
                item {
                    Text(
                        "${failed.size} download${if (failed.size == 1) "" else "s"} failed: ${failed.values.first().error ?: "unknown error"}",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
            if (tracks.isEmpty() && active.isEmpty()) {
                item { MessageBox("Nothing downloaded yet", "Download albums, playlists or tracks to play them offline.", icon = Icons.Rounded.DownloadForOffline) }
            } else if (tracks.isNotEmpty()) {
                item { CollectionActions(tracks) }
                items(tracks, key = { it.id }) { t ->
                    TrackRow(t, onClick = { Playback.play(tracks, tracks.indexOf(t)) }, onMore = { Sheets.open(t) }, current = playing.track?.id == t.id, playing = playing.isPlaying)
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false }, containerColor = Ink.c800,
            title = { Text("Remove all downloads?") },
            text = { Text("This frees ${formatBytes(bytes)} on this phone. The tracks stay in the archive.") },
            confirmButton = { TextButton(onClick = { Downloads.deleteAll(); confirmClear = false }) { Text("Remove all", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = Zinc.c400) } },
        )
    }
}

// ------------------------------------------------------------ playlist

@Composable
fun PlaylistScreen(id: String) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val loader = rememberLoader(id, cached = { Core.cached<dev.boozie.archive.data.PlaylistDetail>("/api/playlists/${Core.enc(id)}") }) { Api.playlist(id) }
    val playing by Playback.state.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar("") {
            val p = loader.data?.playlist
            if (p?.canEdit == true) IconButton(onClick = { editing = true }) { Icon(Icons.Rounded.Edit, "Edit", tint = Zinc.c200) }
            if (p?.isOwner == true && p.kind == "manual") IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Delete", tint = Zinc.c400) }
        }
        Loaded(loader) { d ->
            val p = d.playlist
            val playable = d.entries.mapNotNull { it.track }
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    CollectionHeader(
                        p.coverId, p.name, p.ownerDisplayName ?: p.ownerUsername,
                        listOfNotNull(
                            "${p.trackCount} tracks", formatLong(p.duration),
                            when (p.visibility) { "everyone" -> "Public"; "friends" -> "Friends"; else -> "Private" },
                        ).joinToString(" · "),
                        coverUrl = Core.absolute(p.coverUrl),
                        onSubtitle = { nav.profile(p.ownerUsername) },
                    )
                    if (!p.description.isNullOrBlank()) {
                        Text(p.description, color = Zinc.c400, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp))
                    }
                }
                item {
                    CollectionActions(playable, extra = {
                        if (!p.isOwner) {
                            CircleAction(
                                if (p.saved) Icons.Rounded.BookmarkAdded else Icons.Rounded.BookmarkAdd,
                                if (p.saved) "Saved" else "Save",
                                onClick = {
                                    scope.launch {
                                        runCatching { Api.savePlaylist(p.id, !p.saved) }
                                            .onSuccess { updated -> loader.set(d.copy(playlist = updated)); Sheets.say(if (updated.saved) "Saved to your library" else "Removed from your library") }
                                            .onFailure { Sheets.say(it.friendly()) }
                                    }
                                },
                                tint = if (p.saved) LocalAccent.current.c400 else Zinc.c200,
                            )
                        }
                    })
                }
                if (d.entries.isEmpty()) item { MessageBox("This playlist is empty", "Add tracks from any track's menu.", icon = Icons.AutoMirrored.Rounded.QueueMusic) }
                items(d.entries, key = { "${it.position}-${it.trackId}" }) { e ->
                    val t = e.track ?: Track(id = e.trackId, title = e.title, artist = e.artist, album = e.album ?: "", albumId = e.albumId ?: "", duration = e.duration)
                    TrackRow(
                        t,
                        onClick = { if (e.track != null) Playback.play(playable, playable.indexOf(e.track)) else Sheets.say("This file isn't in the archive any more.") },
                        onMore = { if (e.track != null) Sheets.open(e.track, if (p.canEdit && p.kind == "manual") p.id else null) { loader.reload() } },
                        current = playing.track?.id == t.id, playing = playing.isPlaying,
                        enabled = e.track != null,
                    )
                }
            }
            if (editing) EditPlaylistDialog(p, onDone = { updated -> editing = false; if (updated != null) loader.set(d.copy(playlist = updated)) })
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false }, containerColor = Ink.c800,
            title = { Text("Delete this playlist?") },
            text = { Text("It's gone for everyone it was shared with. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        runCatching { Api.deletePlaylist(id) }
                            .onSuccess { confirmDelete = false; Sheets.say("Playlist deleted"); nav.back() }
                            .onFailure { Sheets.say(it.friendly()) }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = Zinc.c400) } },
        )
    }
}

@Composable
private fun EditPlaylistDialog(p: dev.boozie.archive.data.Playlist, onDone: (dev.boozie.archive.data.Playlist?) -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(p.name) }
    var description by remember { mutableStateOf(p.description ?: "") }
    var visibility by remember { mutableStateOf(p.visibility) }
    AlertDialog(
        onDismissRequest = { onDone(null) }, containerColor = Ink.c800,
        title = { Text("Edit playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BoozieField(name, { name = it.take(100) }, "Name")
                BoozieField(description, { description = it.take(500) }, "Description", singleLine = false)
                Text("Who can see it", color = Zinc.c400, style = MaterialTheme.typography.labelMedium)
                SortChips(listOf("private" to "Only me", "friends" to "Friends", "everyone" to "Everyone"), visibility) { visibility = it }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                scope.launch {
                    runCatching { Api.updatePlaylist(p.id, name.trim(), description.trim(), visibility) }
                        .onSuccess { onDone(it) }
                        .onFailure { Sheets.say(it.friendly()) }
                }
            }) { Text("Save", color = LocalAccent.current.c300) }
        },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel", color = Zinc.c400) } },
    )
}

// ------------------------------------------------------------ recap

@Composable
fun RecapScreen() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var range by rememberSaveable { mutableStateOf("month") }
    val tracks = rememberLoader("top-t-$range") { Api.top("track", range, 20) }
    val artists = rememberLoader("top-a-$range") { Api.top("artist", range, 12) }
    val albums = rememberLoader("top-al-$range") { Api.top("album", range, 12) }
    Column(Modifier.fillMaxSize()) {
        TopBar("Your listening")
        SortChips(listOf("week" to "This week", "month" to "This month", "year" to "This year", "all" to "All time"), range) { range = it }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item { SectionHeader("Top tracks") }
            val t = tracks.data
            if (t == null) item { LoadingBox() }
            else if (t.isEmpty()) item { MessageBox("No plays yet in this range") }
            else items(t, key = { "t" + it.key }) { e ->
                Row(
                    Modifier.fillMaxWidth().clickable { scope.launch { playById(e.key) } }.padding(horizontal = 16.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${t.indexOf(e) + 1}", color = Zinc.c500, modifier = Modifier.width(28.dp))
                    Cover(e.albumId, Modifier.size(44.dp), size = 128, shape = RoundedCornerShape(6.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(e.subtitle ?: "", color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("${e.plays} plays", color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
                }
            }
            item { SectionHeader("Top artists") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
                    items(artists.data.orEmpty(), key = { it.key }) { e ->
                        ArtistCard(Artist(id = e.key, name = e.name, albumCount = 0, hasCover = false), { nav.artist(e.key) }, Modifier.width(120.dp))
                    }
                }
            }
            item { SectionHeader("Top albums") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
                    items(albums.data.orEmpty(), key = { it.key }) { e ->
                        AlbumCard(Album(id = e.albumId ?: e.key, name = e.name, artistName = e.subtitle ?: ""), { nav.album(e.albumId ?: e.key) }, Modifier.width(150.dp))
                    }
                }
            }
        }
    }
}
