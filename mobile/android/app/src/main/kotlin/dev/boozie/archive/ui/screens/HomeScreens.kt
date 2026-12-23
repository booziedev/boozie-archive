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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Session
import dev.boozie.archive.data.Social
import dev.boozie.archive.data.Track
import dev.boozie.archive.data.friendly
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.Routes
import dev.boozie.archive.ui.components.AlbumCard
import dev.boozie.archive.ui.components.ArtistCard
import dev.boozie.archive.ui.components.Avatar
import dev.boozie.archive.ui.components.Cover
import dev.boozie.archive.ui.components.LoadingBox
import dev.boozie.archive.ui.components.MessageBox
import dev.boozie.archive.ui.components.PlaylistCard
import dev.boozie.archive.ui.components.SectionHeader
import dev.boozie.archive.ui.components.Sheets
import dev.boozie.archive.ui.components.TrackRow
import dev.boozie.archive.ui.rememberLoader
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime

/** Plays one track by id: from the queue's own copy when known, else asks the archive. */
suspend fun playById(trackId: String) {
    runCatching { Api.track(trackId).track }
        .onSuccess { Playback.play(listOf(it)) }
        .onFailure { Sheets.say(it.friendly()) }
}

@Composable
fun HomeTopBar() {
    val nav = LocalNav.current
    val badges by Social.badges.collectAsState()
    val user = Session.user
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(50))
                .background(Ink.c800.copy(alpha = 0.8f))
                .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(50))
                .clickable { nav.go(Routes.SEARCH) }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = Zinc.c500, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Search the archive", color = Zinc.c500, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.width(4.dp))
        dev.boozie.archive.ui.components.DevicesButton()
        IconButton(onClick = { nav.go("home/edit") }) {
            Icon(Icons.Rounded.Tune, "Edit home", tint = LocalAccent.current.c300)
        }
        IconButton(onClick = { nav.go(Routes.MESSAGES) }) {
            BadgedBox(badge = { if (badges.messages > 0) Badge(containerColor = LocalAccent.current.c500) { Text("${badges.messages}") } }) {
                Icon(Icons.AutoMirrored.Rounded.Chat, "Messages", tint = Zinc.c200)
            }
        }
        Box(Modifier.clip(CircleShape).clickable { nav.go(Routes.SETTINGS) }.padding(4.dp)) {
            val me by dev.boozie.archive.data.Me.profile.collectAsState()
            Avatar(me?.avatarUrl, me?.name ?: user?.username ?: "?", size = 34.dp)
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    val accent = LocalAccent.current
    val scope = rememberCoroutineScope()
    val announcement by Session.announcement.collectAsState()
    val layout by dev.boozie.archive.data.LayoutStore.layout.collectAsState()
    val stats = rememberLoader("stats", cached = { Core.cached<dev.boozie.archive.data.LibraryStats>("/api/stats") }) { Api.stats() }
    var refreshing by remember { mutableStateOf(false) }
    // Bumping this re-keys every section, so pull-to-refresh reloads them all.
    var generation by remember { mutableStateOf(0) }

    val hour = remember { LocalTime.now().hour }
    val greeting = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }

    Column(Modifier.fillMaxSize()) {
        HomeTopBar()
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                generation++
                stats.reload()
                dev.boozie.archive.data.LayoutStore.refresh()
                scope.launch { delay(700); refreshing = false }
            },
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (layout.home.greeting) {
                    item {
                        Text(
                            "$greeting, ${Session.user?.username ?: ""}".trimEnd(',', ' '),
                            style = MaterialTheme.typography.headlineLarge, color = Zinc.c100,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp),
                        )
                    }
                }
                Session.visibleAnnouncement(announcement)?.let { a ->
                    item {
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp)).background(accent.c500.copy(alpha = 0.12f))
                                .border(1.dp, accent.c500.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                                .padding(start = 14.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(a.message, color = accent.c50, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            IconButton(onClick = Session::dismissAnnouncement) { Icon(Icons.Rounded.Close, "Dismiss", tint = accent.c200) }
                        }
                    }
                }
                layout.home.sections.filter { it.visible }.forEach { section ->
                    item(key = "${section.id}-$generation") { HomeSectionBlock(section) }
                }
                stats.data?.let { s ->
                    item {
                        Text(
                            "%,d tracks · %,d albums · %,d artists".format(s.tracks, s.albums, s.artists),
                            color = Zinc.c600, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Row(
        modifier.height(58.dp).clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Ink.c750, Ink.c800)))
            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(58.dp).background(Brush.linearGradient(listOf(accent.c500, accent.c700))),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = Color.White) }
        Spacer(Modifier.width(12.dp))
        Text(label, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SearchScreen() {
    val nav = LocalNav.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<dev.boozie.archive.data.SearchResults?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val playing by Playback.state.collectAsState()

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query) {
        if (query.isBlank()) { results = null; return@LaunchedEffect }
        delay(250)
        runCatching { Api.search(query.trim(), 10) }
            .onSuccess { results = it; error = null }
            .onFailure { error = it.friendly() }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = nav::back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Zinc.c100) }
            BoozieField(
                query, { query = it }, "Artists, albums, tracks",
                modifier = Modifier.focusRequester(focus),
                leading = { Icon(Icons.Rounded.Search, null, tint = Zinc.c500) },
            )
        }
        val r = results
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            when {
                error != null && r == null -> item { MessageBox("Search failed", error) }
                query.isBlank() -> item { MessageBox("Search your archive", "Find any artist, album or track.", icon = Icons.Rounded.Search) }
                r == null -> item { LoadingBox() }
                r.artists.isEmpty() && r.albums.isEmpty() && r.tracks.isEmpty() ->
                    item { MessageBox("Nothing matches “$query”", icon = Icons.Rounded.MusicNote) }
                else -> {
                    if (r.tracks.isNotEmpty()) {
                        item { SectionHeader("Tracks") }
                        items(r.tracks, key = { "t" + it.id }) { t ->
                            TrackRow(
                                t, onClick = { Playback.play(r.tracks, r.tracks.indexOf(t)) }, onMore = { Sheets.open(t) },
                                current = playing.track?.id == t.id, playing = playing.isPlaying,
                            )
                        }
                    }
                    if (r.artists.isNotEmpty()) {
                        item { SectionHeader("Artists") }
                        item {
                            LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
                                items(r.artists, key = { it.id }) { a -> ArtistCard(a, { nav.artist(a.id) }, Modifier.width(130.dp)) }
                            }
                        }
                    }
                    if (r.albums.isNotEmpty()) {
                        item { SectionHeader("Albums") }
                        item {
                            LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
                                items(r.albums, key = { it.id }) { a -> AlbumCard(a, { nav.album(a.id) }, Modifier.width(150.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RadioScreen() {
    val stations = rememberLoader("radio") { Api.stations().filter { !it.disabled } }
    val playing by Playback.state.collectAsState()
    Column(Modifier.fillMaxSize()) {
        TopBar("Radio")
        Loaded(stations, empty = { it.isEmpty() }, emptyText = "No stations yet.") { list ->
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(list, key = { it.id }) { st ->
                    val asTrack = Track(id = st.id, title = st.name, artist = "Radio", albumArtist = "Radio", album = st.country ?: "Radio")
                    val detail = listOfNotNull(st.country, st.codec?.uppercase(), st.bitrate?.let { "$it kbps" }).joinToString(" · ")
                    Row(
                        Modifier.fillMaxWidth().clickable { Playback.play(listOf(asTrack)) }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Cover(null, Modifier.size(52.dp), url = Core.absolute(st.coverUrl) ?: st.faviconUrl, placeholder = Icons.Rounded.Radio)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(st.name, color = if (playing.track?.id == st.id) LocalAccent.current.c300 else Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(detail.ifBlank { st.tags.take(3).joinToString(", ") }, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
