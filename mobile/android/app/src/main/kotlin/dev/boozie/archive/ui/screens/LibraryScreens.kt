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
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.GraphicEq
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
import androidx.compose.material.icons.rounded.PushPin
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
import dev.boozie.archive.ui.components.DropOption
import dev.boozie.archive.ui.components.DropdownChip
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException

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
        try {
            val page = fetch(items.size)
            items.addAll(page.items); total = page.total; error = null
        } catch (e: CancellationException) {
            // A cancelled load isn't a failure (the filter changed, or the screen
            // went away). Swallowing it used to show "The coroutine scope left
            // the composition" as an error and stop the list loading at all.
            throw e
        } catch (e: Throwable) {
            error = e.friendly(); if (total < 0) total = items.size
        } finally {
            loading = false
        }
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
    // One collector per pager, run one load at a time: restarting the effect on
    // every scroll or page change cancelled loads that were still in flight.
    LaunchedEffect(pager) {
        snapshotFlow { near to pager.items.size }.collect { (isNear, _) -> if (isNear) pager.more() }
    }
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
    var genre by rememberSaveable { mutableStateOf("") }
    val pager = remember(sort, genre) { Pager { offset -> Api.artists(sort = sort, offset = offset, genre = genre.ifBlank { null }) } }
    val grid = rememberLazyGridState()
    LoadMoreWhenNearEnd(grid, pager)
    Column(Modifier.fillMaxSize()) {
        TopBar("Artists", back = false)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DropdownChip(
                listOf(DropOption("name", "A–Z"), DropOption("recent", "Recently added"), DropOption("tracks", "Most tracks"), DropOption("random", "Shuffle")),
                sort, { sort = it }, icon = Icons.AutoMirrored.Rounded.Sort,
            )
            GenreDropdown(genre) { genre = it }
        }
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
    var quality by rememberSaveable { mutableStateOf("") }
    var genre by rememberSaveable { mutableStateOf("") }
    val pager = remember(sort, quality, genre) {
        Pager { offset -> Api.albums(sort = sort, offset = offset, genre = genre.ifBlank { null }, quality = quality.ifBlank { null }) }
    }
    val qualities = rememberLoader("album-qualities") { Api.albumQualities() }
    val grid = rememberLazyGridState()
    LoadMoreWhenNearEnd(grid, pager)
    Column(Modifier.fillMaxSize()) {
        TopBar("Albums", back = false)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DropdownChip(
                listOf(DropOption("recent", "Recently added"), DropOption("name", "A–Z"), DropOption("year", "Year"), DropOption("random", "Shuffle")),
                sort, { sort = it }, icon = Icons.AutoMirrored.Rounded.Sort,
            )
            val q = qualities.data.orEmpty()
            if (q.isNotEmpty()) {
                // Groups first (lossless, hi-res…), then every exact bit depth / sample rate.
                val options = listOf(DropOption("", "Any quality")) + q.mapIndexed { i, o ->
                    DropOption(
                        o.key, o.label, "%,d".format(o.count),
                        group = when {
                            i == 0 -> "Format"
                            "-" in o.key && (i == 0 || "-" !in q[i - 1].key) -> "Bit depth / sample rate"
                            else -> null
                        },
                    )
                }
                DropdownChip(options, quality, { quality = it }, neutral = "", icon = Icons.Rounded.GraphicEq)
            }
            GenreDropdown(genre) { genre = it }
        }
        Spacer(Modifier.height(6.dp))
        LazyVerticalGrid(GridCells.Adaptive(150.dp), state = grid, contentPadding = PaddingValues(10.dp, 4.dp, 10.dp, 24.dp)) {
            items(pager.items, key = { it.id }) { a -> AlbumCard(a, { nav.album(a.id) }) }
            footer(pager)
        }
    }
}

/** Genre picker shared by the Artists and Albums tabs; hidden until genres load. */
@Composable
private fun GenreDropdown(selected: String, onSelect: (String) -> Unit) {
    val genres = rememberLoader("genres") { Api.genres() }
    val list = genres.data.orEmpty().filter { it.name.isNotBlank() }
    if (list.isEmpty()) return
    DropdownChip(
        listOf(DropOption("", "Any genre")) + list.map { DropOption(it.name, it.name) },
        selected, onSelect, neutral = "", icon = Icons.Rounded.Sell,
    )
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

@Composable
private fun NoSearchMatches(query: String) {
    Text(
        "No songs match \u201c${query.trim()}\u201d",
        color = Zinc.c400, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
    )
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
    pin: dev.boozie.archive.data.Pin? = null,
    extra: @Composable () -> Unit = {},
) {
    val layout by dev.boozie.archive.data.LayoutStore.layout.collectAsState()
    val pinned = pin != null && layout.pins.any { it.kind == pin.kind && it.id == pin.id }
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
            if (pin != null) {
                CircleAction(
                    Icons.Rounded.PushPin, if (pinned) "Unpin" else "Pin to Home and Library",
                    onClick = {
                        dev.boozie.archive.data.LayoutStore.togglePin(pin)
                        Sheets.say(if (pinned) "Unpinned" else "Pinned to Home and Library")
                    },
                    tint = if (pinned) LocalAccent.current.c400 else Zinc.c200,
                )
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
    val list = rememberLazyListState()
    val search = rememberTrackSearch(list)
    Column(Modifier.fillMaxSize()) {
        TopBar("") {
            if (loader.data != null) IconButton(onClick = { search.show(focus = true) }) { Icon(Icons.Rounded.Search, "Search this album", tint = Zinc.c200) }
        }
        TrackSearchBar(search, "Search this album")
        Loaded(loader) { d ->
            val tracks = d.tracks
            val shown = if (search.active) tracks.filter(search::matches) else tracks
            val multiDisc = !search.active && tracks.mapNotNull { it.discNo }.distinct().size > 1
            val sample = tracks.maxByOrNull { (it.bitsPerSample ?: 0) * 1_000_000 + (it.sampleRate ?: 0) }
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.nestedScroll(search.connection)) {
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
                item { CollectionActions(tracks, "album", d.album.id, pin = dev.boozie.archive.data.Pin("album", d.album.id, d.album.name, d.album.artistName)) }
                if (search.active && shown.isEmpty()) item { NoSearchMatches(search.query) }
                var lastDisc: Int? = null
                shown.forEach { t ->
                    // A song without a disc tag counts as disc 1, as it does in the server's
                    // sorting. On its own it would split disc 1 and repeat a heading's key,
                    // which crashes the list.
                    val disc = t.discNo ?: 1
                    if (multiDisc && disc != lastDisc) {
                        lastDisc = disc
                        item(key = "disc-$disc") {
                            Text("DISC $disc", color = Zinc.c500, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp))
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
                item(span = { GridItemSpan(maxLineSpan) }) { CollectionActions(tracks, "artist", d.artist.id, pin = dev.boozie.archive.data.Pin("artist", d.artist.id, d.artist.name, "Artist")) }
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
internal fun LikedTab() {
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
internal fun DownloadsTab() {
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
    val list = rememberLazyListState()
    val search = rememberTrackSearch(list)
    Column(Modifier.fillMaxSize()) {
        TopBar("") {
            val p = loader.data?.playlist
            if (p != null) IconButton(onClick = { search.show(focus = true) }) { Icon(Icons.Rounded.Search, "Search this playlist", tint = Zinc.c200) }
            if (p?.canEdit == true) IconButton(onClick = { editing = true }) { Icon(Icons.Rounded.Edit, "Edit", tint = Zinc.c200) }
            if (p?.isOwner == true && p.kind == "manual") IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Delete", tint = Zinc.c400) }
        }
        TrackSearchBar(search, "Search this playlist")
        Loaded(loader) { d ->
            val p = d.playlist
            val playable = d.entries.mapNotNull { it.track }
            val shownEntries = if (!search.active) d.entries else d.entries.filter { e ->
                search.matches(e.track ?: Track(id = e.trackId, title = e.title, artist = e.artist, album = e.album ?: ""))
            }
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.nestedScroll(search.connection)) {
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
                    CollectionActions(playable, pin = dev.boozie.archive.data.Pin("playlist", p.id, p.name, "${p.trackCount} tracks"), extra = {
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
                if (search.active && shownEntries.isEmpty()) item { NoSearchMatches(search.query) }
                items(shownEntries, key = { "${it.position}-${it.trackId}" }) { e ->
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
