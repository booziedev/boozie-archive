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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Downloads
import dev.boozie.archive.data.Hearts
import dev.boozie.archive.data.LayoutStore
import dev.boozie.archive.data.TabSettings
import dev.boozie.archive.data.friendly
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.Navigator
import dev.boozie.archive.ui.components.Cover
import dev.boozie.archive.ui.components.GhostButton
import dev.boozie.archive.ui.components.MessageBox
import dev.boozie.archive.ui.components.Sheets
import dev.boozie.archive.ui.rememberLoader
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.launch

/*
 * Library, arranged by the member: the tabs, their order, the one it opens
 * on, each tab's view, sort and filters, the cover size and pins all come
 * from the account's layout (backend/src/lib/home.ts), shared with the site.
 */

private val TabLabels = mapOf(
    "all" to "All", "playlists" to "Playlists", "liked" to "Liked", "downloads" to "Downloads",
    "albums" to "Albums", "artists" to "Artists", "generated" to "Made for you",
)

/** One thing on a Library tab: a playlist, a saved album or a saved artist. */
private data class LibItem(
    val kind: String,
    val id: String,
    val name: String,
    val subtitle: String,
    val coverId: String?,
    val url: String?,
    val savedAt: String,
    val year: Int,
    val lossless: Boolean,
    val genres: List<String>,
    val pinned: Boolean,
)

private fun open(nav: Navigator, item: LibItem) = when (item.kind) {
    "playlist" -> nav.playlist(item.id)
    "album" -> nav.album(item.id)
    else -> nav.artist(item.id)
}

@Composable
fun LibraryScreen(initialTab: String?) {
    val layout by LayoutStore.layout.collectAsState()
    val accent = LocalAccent.current
    val tabs = layout.library.tabs.filter { it.visible && it.key in TabLabels }.map { it.key }.ifEmpty { listOf("playlists") }
    var selectedKey by rememberSaveable { mutableStateOf(initialTab?.takeIf { it in TabLabels } ?: layout.library.open) }
    val tab = selectedKey.takeIf { it in tabs } ?: layout.library.open.takeIf { it in tabs } ?: tabs.first()
    val selected = tabs.indexOf(tab).coerceAtLeast(0)
    val settings = layout.library.settings[tab] ?: TabSettings()
    var customizing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopBar("Library", back = false) {
            if (tab != "liked" && tab != "downloads") {
                IconButton(onClick = { LayoutStore.setTabSettings(tab) { it.copy(view = if (it.view == "grid") "list" else "grid") } }) {
                    Icon(
                        if (settings.view == "grid") Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                        if (settings.view == "grid") "List view" else "Grid view", tint = Zinc.c300,
                    )
                }
            }
            IconButton(onClick = { customizing = true }) { Icon(Icons.Rounded.Tune, "Customize library", tint = Zinc.c300) }
        }
        ScrollableTabRow(
            selectedTabIndex = selected, containerColor = Color.Transparent, edgePadding = 12.dp,
            contentColor = Zinc.c100, divider = {},
            indicator = { pos -> if (selected < pos.size) TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[selected]), color = accent.c400) },
        ) {
            tabs.forEach { key ->
                Tab(selected = key == tab, onClick = { selectedKey = key }, text = { Text(TabLabels[key] ?: key) }, selectedContentColor = Zinc.c100, unselectedContentColor = Zinc.c500)
            }
        }
        when (tab) {
            "liked" -> LikedTab()
            "downloads" -> DownloadsTab()
            else -> CollectionTab(tab, settings, layout.library.coverSize, layout.library.pinnedFirst)
        }
    }
    if (customizing) CustomizeLibrarySheet(tab) { customizing = false }
}

@Composable
private fun CollectionTab(tab: String, settings: TabSettings, coverSize: Int, pinnedFirst: Boolean) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val fav by Hearts.data.collectAsState()
    val layout by LayoutStore.layout.collectAsState()
    val downloadedIds by Downloads.ids.collectAsState()
    val playlists = rememberLoader("playlists", cached = { Core.cached<dev.boozie.archive.data.PlaylistsResponse>("/api/playlists")?.playlists }) { Api.playlists() }
    val navidrome = rememberLoader("navidrome-enabled") { Api.navidromeEnabled() }
    // Albums that have at least one downloaded track, for the Downloaded filter.
    val downloadedAlbums = rememberLoader("downloaded-albums", downloadedIds) { Downloads.tracks().map { it.albumId }.toSet() }
    val plays = if (settings.sort == "played" && (tab == "albums" || tab == "artists")) {
        rememberLoader("plays-$tab") { Api.top(if (tab == "artists") "artist" else "album", "all", 500) }.data
            ?.associate { (it.albumId ?: it.key) to it.plays }
    } else null
    var creating by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    val pins = layout.pins.map { "${it.kind}:${it.id}" }.toSet()
    val all = buildList {
        playlists.data.orEmpty().forEach { p ->
            add(LibItem("playlist", p.id, p.name, "${p.trackCount} tracks" + if (!p.isOwner) " · ${p.ownerDisplayName ?: p.ownerUsername}" else "",
                p.coverId, Core.absolute(p.coverUrl), "", 0, false, emptyList(), "playlist:${p.id}" in pins) to p.kind)
        }
        fav.items.albums.forEach { a ->
            add(LibItem("album", a.id, a.name, listOfNotNull(a.artistName.ifBlank { null }, a.year?.toString()).joinToString(" · "),
                a.id, null, "", a.year ?: 0, a.lossless, a.genres, "album:${a.id}" in pins) to "album")
        }
        fav.items.artists.forEach { a ->
            add(LibItem("artist", a.id, a.name, "${a.albumCount} albums", if (a.hasCover) a.id else null, null, "", 0, false, emptyList(), "artist:${a.id}" in pins) to "artist")
        }
    }
    val items = all.filter { (item, kind) ->
        when (tab) {
            "playlists" -> item.kind == "playlist" && kind == "manual"
            "generated" -> item.kind == "playlist" && kind != "manual"
            "albums" -> item.kind == "album"
            "artists" -> item.kind == "artist"
            else -> true
        }
    }.map { it.first }.filter { item ->
        (!settings.hiRes || item.kind != "album" || item.lossless) &&
            (settings.genre.isBlank() || item.kind != "album" || settings.genre in item.genres) &&
            (!settings.downloaded || item.kind != "album" || item.id in downloadedAlbums.data.orEmpty())
    }.let { list ->
        // The server lists playlists and favourites newest first already, so
        // "recent" keeps their order; the others sort here.
        val sorted = when (settings.sort) {
            "name" -> list.sortedBy { it.name.lowercase() }
            "year" -> list.sortedByDescending { it.year }
            "played" -> list.sortedByDescending { plays?.get(it.id) ?: 0 }
            else -> list
        }
        if (pinnedFirst) sorted.sortedByDescending { it.pinned } else sorted
    }
    val genres = fav.items.albums.flatMap { it.genres }.distinct().sorted()

    Column(Modifier.fillMaxSize()) {
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                val options = buildList {
                    add("recent" to "Recent"); add("name" to "A–Z")
                    if (tab == "albums" || tab == "artists") add("played" to "Most played")
                    if (tab == "albums") add("year" to "Year")
                }
                val current = options.firstOrNull { it.first == settings.sort } ?: options.first()
                FilterChip("${current.second} ▾", true) {
                    val next = options[(options.indexOf(current) + 1) % options.size].first
                    LayoutStore.setTabSettings(tab) { it.copy(sort = next) }
                }
            }
            if (tab == "albums" || tab == "all") {
                item { FilterChip("Lossless only", settings.hiRes) { LayoutStore.setTabSettings(tab) { it.copy(hiRes = !it.hiRes) } } }
                item { FilterChip("Downloaded", settings.downloaded) { LayoutStore.setTabSettings(tab) { it.copy(downloaded = !it.downloaded) } } }
                if (genres.isNotEmpty()) {
                    item {
                        FilterChip(settings.genre.ifBlank { "Genre" } + " ▾", settings.genre.isNotBlank()) {
                            val i = genres.indexOf(settings.genre)
                            val next = if (i + 1 >= genres.size) "" else genres[i + 1]
                            LayoutStore.setTabSettings(tab) { it.copy(genre = next) }
                        }
                    }
                }
            }
        }

        val header: @Composable () -> Unit = {
            if (tab == "playlists") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton("New playlist", Icons.Rounded.Add, { creating = true }, Modifier.weight(1f))
                    if (navidrome.data == true) GhostButton("Import", Icons.Rounded.Download, { importing = true }, Modifier.weight(1f))
                }
            }
        }

        if (items.isEmpty() && playlists.data != null) {
            header()
            MessageBox("Nothing here yet", if (settings.hiRes || settings.downloaded || settings.genre.isNotBlank()) "Try clearing the filters." else "Heart albums and artists, or make a playlist.", icon = Icons.Rounded.Album)
        } else if (settings.view == "grid") {
            val min = when (coverSize) { 0 -> 110.dp; 2 -> 196.dp; else -> 148.dp }
            LazyVerticalGrid(GridCells.Adaptive(min), contentPadding = PaddingValues(10.dp, 0.dp, 10.dp, 24.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) { header() }
                items(items, key = { "${it.kind}:${it.id}" }) { item -> LibCard(item) { open(nav, item) } }
            }
        } else {
            val compact = settings.view == "compact"
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                item { header() }
                items(items, key = { "${it.kind}:${it.id}" }) { item -> LibRow(item, compact) { open(nav, item) } }
            }
        }
    }

    if (importing) NavidromeImportSheet(onDismiss = { importing = false }, onImported = { playlists.reload() })
    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false }, containerColor = Ink.c800,
            title = { Text("New playlist") },
            text = { BoozieField(name, { name = it.take(100) }, "Name") },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    scope.launch {
                        runCatching { Api.createPlaylist(name.trim(), null, "private") }
                            .onSuccess { creating = false; name = ""; playlists.reload(); nav.playlist(it.id) }
                            .onFailure { Sheets.say(it.friendly()) }
                    }
                }) { Text("Create", color = LocalAccent.current.c300) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Cancel", color = Zinc.c400) } },
        )
    }
}

@Composable
private fun FilterChip(label: String, on: Boolean, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Text(
        label,
        color = if (on) accent.c200 else Zinc.c400,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (on) accent.c500.copy(alpha = 0.2f) else Ink.c800.copy(alpha = 0.6f))
            .border(1.dp, if (on) accent.c500.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

private fun placeholderFor(kind: String): ImageVector = when (kind) {
    "playlist" -> Icons.AutoMirrored.Rounded.QueueMusic
    "artist" -> Icons.Rounded.Person
    else -> Icons.Rounded.Album
}

@Composable
private fun LibCard(item: LibItem, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp)) {
        Box {
            Cover(
                item.coverId, Modifier.fillMaxWidth().aspectRatio(1f), url = item.url,
                shape = if (item.kind == "artist") CircleShape else RoundedCornerShape(10.dp), placeholder = placeholderFor(item.kind),
            )
            if (item.pinned) PinMark(Modifier.align(Alignment.TopStart).padding(6.dp))
        }
        Spacer(Modifier.height(7.dp))
        Text(item.name.ifBlank { "Untitled" }, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(item.subtitle, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LibRow(item: LibItem, compact: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = if (compact) 5.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(
            item.coverId, Modifier.size(if (compact) 36.dp else 52.dp), size = 128, url = item.url,
            shape = if (item.kind == "artist") CircleShape else RoundedCornerShape(8.dp), placeholder = placeholderFor(item.kind),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name.ifBlank { "Untitled" }, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!compact) Text(
                (when (item.kind) { "playlist" -> "Playlist · "; "artist" -> "Artist · "; else -> "" }) + item.subtitle,
                color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.pinned) Icon(Icons.Rounded.PushPin, "Pinned", tint = LocalAccent.current.c400, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun PinMark(modifier: Modifier) {
    Box(
        modifier.size(24.dp).clip(CircleShape).background(Ink.c950.copy(alpha = 0.8f)).border(1.dp, LocalAccent.current.c500.copy(alpha = 0.5f), CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.PushPin, "Pinned", tint = LocalAccent.current.c300, modifier = Modifier.size(13.dp)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomizeLibrarySheet(currentTab: String, onDismiss: () -> Unit) {
    val layout by LayoutStore.layout.collectAsState()
    val accent = LocalAccent.current
    val tabs = layout.library.tabs.filter { it.key in TabLabels }
    val settings = layout.library.settings[currentTab] ?: TabSettings()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.c850) {
        LazyColumn(Modifier.navigationBarsPadding().heightIn(max = 720.dp), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Customize library", style = MaterialTheme.typography.titleLarge, color = Zinc.c100, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Done", color = accent.c300) }
                }
                Text("TABS", color = Zinc.c500, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
            }
            itemsIndexed(tabs, key = { _, t -> t.key }) { i, t ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp)).background(Ink.c800)
                        .alpha(if (t.visible) 1f else 0.55f).padding(start = 4.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { moveTab(i, i - 1) }, enabled = i > 0, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.KeyboardArrowUp, "Move up", tint = Zinc.c400) }
                    IconButton(onClick = { moveTab(i, i + 1) }, enabled = i < tabs.lastIndex, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.KeyboardArrowDown, "Move down", tint = Zinc.c400) }
                    Text(TabLabels[t.key] ?: t.key, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(start = 4.dp))
                    if (layout.library.open == t.key) Text("OPENS HERE", color = accent.c300, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(end = 6.dp))
                    else Text("Open here", color = Zinc.c500, style = MaterialTheme.typography.labelSmall, modifier = Modifier.clickable { LayoutStore.update { l -> l.copy(library = l.library.copy(open = t.key)) } }.padding(end = 6.dp, top = 8.dp, bottom = 8.dp))
                    Switch(
                        checked = t.visible,
                        onCheckedChange = { on ->
                            LayoutStore.update { l ->
                                val shown = l.library.tabs.count { it.visible }
                                if (!on && shown <= 1) l
                                else l.copy(library = l.library.copy(tabs = l.library.tabs.map { if (it.key == t.key) it.copy(visible = on) else it }))
                            }
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = accent.c500, checkedThumbColor = Color.White, uncheckedTrackColor = Ink.c700),
                    )
                }
            }
            if (currentTab != "liked" && currentTab != "downloads") {
                item {
                    Text("THIS TAB: ${(TabLabels[currentTab] ?: currentTab).uppercase()}", color = Zinc.c500, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
                    Text("View", color = Zinc.c400, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    Chips(listOf("grid" to "Grid", "list" to "List", "compact" to "Compact"), settings.view) { v -> LayoutStore.setTabSettings(currentTab) { it.copy(view = v) } }
                    Spacer(Modifier.height(12.dp))
                    Text("Cover size", color = Zinc.c400, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    Chips(listOf("0" to "Small", "1" to "Medium", "2" to "Large"), layout.library.coverSize.toString()) { v ->
                        LayoutStore.update { l -> l.copy(library = l.library.copy(coverSize = v.toInt())) }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Show pinned at the top", color = Zinc.c100, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(
                        checked = layout.library.pinnedFirst,
                        onCheckedChange = { on -> LayoutStore.update { l -> l.copy(library = l.library.copy(pinnedFirst = on)) } },
                        colors = SwitchDefaults.colors(checkedTrackColor = accent.c500, checkedThumbColor = Color.White, uncheckedTrackColor = Ink.c700),
                    )
                }
            }
        }
    }
}

private fun moveTab(from: Int, to: Int) = LayoutStore.update { l ->
    val list = l.library.tabs.toMutableList()
    if (from !in list.indices || to !in list.indices) return@update l
    list.add(to, list.removeAt(from))
    l.copy(library = l.library.copy(tabs = list))
}
