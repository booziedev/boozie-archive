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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.Attachment
import dev.boozie.archive.data.Message
import dev.boozie.archive.data.NowPlaying
import dev.boozie.archive.data.PublicProfile
import dev.boozie.archive.data.Session
import dev.boozie.archive.data.Social
import dev.boozie.archive.data.friendly
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.Routes
import dev.boozie.archive.ui.components.Avatar
import dev.boozie.archive.ui.components.Cover
import dev.boozie.archive.ui.components.Equalizer
import dev.boozie.archive.ui.components.GhostButton
import dev.boozie.archive.ui.components.GlowButton
import dev.boozie.archive.ui.components.LoadingBox
import dev.boozie.archive.ui.components.MessageBox
import dev.boozie.archive.ui.components.Pill
import dev.boozie.archive.ui.components.SectionHeader
import dev.boozie.archive.ui.components.Sheets
import dev.boozie.archive.ui.rememberLoader
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
private fun NowLine(now: NowPlaying?) {
    if (now == null || now.trackId.isBlank()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Equalizer(now.isPlaying, Modifier.size(12.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            (if (now.source != "archive") "${now.source}: " else "") + "${now.title} · ${now.artist}",
            color = LocalAccent.current.c300, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PersonRow(p: PublicProfile, now: NowPlaying?, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(p.avatarUrl, p.name, 46.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (now != null && now.trackId.isNotBlank()) NowLine(now)
            else Text("@${p.username}", color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
        }
        trailing()
    }
}

@Composable
fun FriendsScreen() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val statuses by Social.statuses.collectAsState()
    val loader = rememberLoader("friends") { Api.friends() }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<PublicProfile>?>(null) }

    LaunchedEffect(query) {
        if (query.isBlank()) { found = null; return@LaunchedEffect }
        delay(300)
        found = runCatching { Api.searchUsers(query.trim()) }.getOrDefault(emptyList())
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("Friends", back = false) {
            IconButton(onClick = { nav.go(Routes.MESSAGES) }) { Icon(Icons.AutoMirrored.Rounded.Chat, "Messages", tint = Zinc.c200) }
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            BoozieField(query, { query = it }, "Find people", leading = { Icon(Icons.Rounded.Search, null, tint = Zinc.c500) })
        }
        val f = found
        if (f != null) {
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                if (f.isEmpty()) item { MessageBox("No one by that name") }
                items(f, key = { it.id }) { p -> PersonRow(p, null, { nav.profile(p.username) }) }
            }
            return@Column
        }
        Loaded(loader) { data ->
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                if (data.incoming.isNotEmpty()) {
                    item { SectionHeader("Requests") }
                    items(data.incoming, key = { "in" + it.id }) { p ->
                        PersonRow(p, null, { nav.profile(p.username) }) {
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching { Api.acceptFriend(p.friendshipId ?: "") }
                                        .onSuccess { loader.reload(); Social.refreshBadges() }
                                        .onFailure { Sheets.say(it.friendly()) }
                                }
                            }) { Icon(Icons.Rounded.Check, "Accept", tint = LocalAccent.current.c400) }
                            IconButton(onClick = {
                                scope.launch { runCatching { Api.removeFriend(p.id) }; loader.reload(); Social.refreshBadges() }
                            }) { Icon(Icons.Rounded.Close, "Decline", tint = Zinc.c500) }
                        }
                    }
                }
                val listening = data.friends.filter { (statuses[it.id] ?: it.listeningNow)?.trackId?.isNotBlank() == true }
                val quiet = data.friends - listening.toSet()
                if (listening.isNotEmpty()) {
                    item { SectionHeader("Listening now") }
                    items(listening, key = { "l" + it.id }) { p ->
                        PersonRow(p, statuses[p.id] ?: p.listeningNow, { nav.profile(p.username) }) {
                            if (p.canListenAlong) IconButton(onClick = { Playback.listenAlong(p.id) }) {
                                Icon(Icons.Rounded.Headphones, "Listen along", tint = LocalAccent.current.c400)
                            }
                        }
                    }
                }
                item { SectionHeader(if (listening.isEmpty()) "Friends" else "Everyone else") }
                if (data.friends.isEmpty()) item { MessageBox("No friends yet", "Search for someone above to add them.", icon = Icons.Rounded.PersonAdd) }
                items(quiet, key = { "f" + it.id }) { p -> PersonRow(p, null, { nav.profile(p.username) }) }
                if (data.outgoing.isNotEmpty()) {
                    item { SectionHeader("Sent requests") }
                    items(data.outgoing, key = { "out" + it.id }) { p -> PersonRow(p, null, { nav.profile(p.username) }) { Pill("Pending") } }
                }
            }
        }
    }
}

@Composable
fun ProfileScreen(username: String) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val statuses by Social.statuses.collectAsState()
    val loader = rememberLoader(username) { Api.profile(username) }
    val playlists = rememberLoader("pl-$username") {
        val p = Api.profile(username)
        runCatching { dev.boozie.archive.data.Core.get<dev.boozie.archive.data.PlaylistsResponse>("/api/playlists?owner=${dev.boozie.archive.data.Core.enc(p.id)}", cache = false).playlists }.getOrDefault(emptyList())
    }
    var confirmRemove by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar("")
        Loaded(loader) { p ->
            val me = Session.user?.id == p.id
            val now = statuses[p.id] ?: p.listeningNow
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Avatar(p.avatarUrl, p.name, 112.dp)
                        Spacer(Modifier.height(14.dp))
                        Text(p.name, style = MaterialTheme.typography.headlineMedium, color = Zinc.c100)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("@${p.username}", color = Zinc.c500, style = MaterialTheme.typography.bodyMedium)
                            if (p.role == "admin") { Spacer(Modifier.width(8.dp)); Pill("Admin", highlighted = true) }
                        }
                        if (!p.bio.isNullOrBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Text(p.bio, color = Zinc.c300, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (now != null && now.trackId.isNotBlank()) {
                    item {
                        Row(
                            Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Ink.c800.copy(alpha = 0.7f)).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Cover(now.coverId ?: now.albumId, Modifier.size(58.dp), size = 128)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (now.isPlaying) "LISTENING NOW" else "PAUSED", color = LocalAccent.current.c300, style = MaterialTheme.typography.labelSmall)
                                Text(now.title, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text((if (now.source != "archive") "${now.source}: " else "") + now.artist, color = Zinc.c400, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (!me) {
                    item {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            when (p.friendStatus) {
                                "friends" -> {
                                    GlowButton("Message", Icons.AutoMirrored.Rounded.Chat, {
                                        scope.launch {
                                            runCatching { Api.openThread(p.id) }
                                                .onSuccess { nav.thread(it, p.name) }
                                                .onFailure { Sheets.say(it.friendly()) }
                                        }
                                    }, Modifier.weight(1f))
                                    if (p.canListenAlong && now != null && now.source == "archive") {
                                        GhostButton("Listen along", Icons.Rounded.Headphones, { Playback.listenAlong(p.id); nav.openPlayer() }, Modifier.weight(1f))
                                    } else {
                                        GhostButton("Unfriend", Icons.Rounded.PersonRemove, { confirmRemove = true }, Modifier.weight(1f))
                                    }
                                }
                                "pending_in" -> GlowButton("Accept request", Icons.Rounded.Check, {
                                    scope.launch {
                                        runCatching { Api.acceptFriend(p.friendshipId ?: "") }
                                            .onSuccess { loader.reload(); Social.refreshBadges() }
                                            .onFailure {
                                                // The profile doesn't always carry the friendship id; the friends list does.
                                                runCatching { Api.friends().incoming.firstOrNull { it.id == p.id }?.friendshipId }
                                                    .getOrNull()?.let { fid -> runCatching { Api.acceptFriend(fid) }; loader.reload() }
                                            }
                                    }
                                }, Modifier.weight(1f))
                                "pending_out" -> GhostButton("Request sent", null, {}, Modifier.weight(1f))
                                "blocked" -> Text("You can't interact with this account.", color = Zinc.c500)
                                else -> GlowButton("Add friend", Icons.Rounded.PersonAdd, {
                                    scope.launch {
                                        runCatching { Api.addFriend(p.id) }
                                            .onSuccess { loader.reload(); Sheets.say("Friend request sent") }
                                            .onFailure { Sheets.say(it.friendly()) }
                                    }
                                }, Modifier.weight(1f))
                            }
                        }
                    }
                }
                val lists = playlists.data.orEmpty()
                if (lists.isNotEmpty()) {
                    item { SectionHeader("Playlists") }
                    items(lists, key = { it.id }) { pl ->
                        Row(
                            Modifier.fillMaxWidth().clickable { nav.playlist(pl.id) }.padding(horizontal = 16.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Cover(pl.coverId, Modifier.size(50.dp), size = 128, url = dev.boozie.archive.data.Core.absolute(pl.coverUrl))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pl.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${pl.trackCount} tracks", color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            if (confirmRemove) {
                AlertDialog(
                    onDismissRequest = { confirmRemove = false }, containerColor = Ink.c800,
                    title = { Text("Remove ${p.name} as a friend?") },
                    confirmButton = {
                        TextButton(onClick = {
                            scope.launch { runCatching { Api.removeFriend(p.id) }; confirmRemove = false; loader.reload() }
                        }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel", color = Zinc.c400) } },
                )
            }
        }
    }
}

@Composable
fun MessagesScreen() {
    val nav = LocalNav.current
    val loader = rememberLoader("threads") { Api.threads() }
    LaunchedEffect(Unit) {
        while (isActive) { delay(10_000); loader.reload() }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Messages")
        Loaded(loader, empty = { it.isEmpty() }, emptyText = "No conversations yet — message a friend from their profile.") { threads ->
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(threads, key = { it.id }) { t ->
                    Row(
                        Modifier.fillMaxWidth().clickable { nav.thread(t.id, t.friend.name) }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(t.friend.avatarUrl, t.friend.name, 48.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.friend.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall)
                            Text(
                                t.lastMessagePreview ?: "Say hi", color = if (t.unread > 0) Zinc.c200 else Zinc.c500,
                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (t.unread > 0) Badge(containerColor = LocalAccent.current.c500) { Text("${t.unread}") }
                    }
                }
            }
        }
    }
}

@Composable
fun ThreadScreen(threadId: String, name: String) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val me = Session.user?.id
    val accent = LocalAccent.current
    val messages = remember(threadId) { mutableStateListOf<Message>() }
    var loaded by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val list = rememberLazyListState()

    LaunchedEffect(threadId) {
        while (isActive) {
            runCatching { Api.messages(threadId) }.onSuccess { fresh ->
                // Newest last, however the server orders them.
                val sorted = fresh.sortedBy { it.createdAt }
                if (sorted.map { it.id } != messages.map { it.id } || sorted != messages.toList()) {
                    messages.clear(); messages.addAll(sorted)
                    if (sorted.isNotEmpty()) list.scrollToItem(sorted.lastIndex)
                }
                loaded = true
                runCatching { Api.markRead(threadId) }
                Social.refreshBadges()
            }
            delay(4_000)
        }
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || sending) return
        sending = true
        scope.launch {
            runCatching { Api.sendMessage(threadId, text) }
                .onSuccess { m -> draft = ""; messages.add(m); list.animateScrollToItem(messages.lastIndex) }
                .onFailure { Sheets.say(it.friendly()) }
            sending = false
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        TopBar(name)
        Box(Modifier.weight(1f)) {
            if (!loaded) LoadingBox()
            else if (messages.isEmpty()) MessageBox("No messages yet", "Say hi to $name.", icon = Icons.AutoMirrored.Rounded.Chat)
            LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
                items(messages, key = { it.id }) { m ->
                    val mine = m.senderId == me
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        Column(
                            Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(18.dp))
                                .background(if (mine) accent.c500 else Ink.c750)
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) {
                            if (m.deleted) {
                                Text("Message deleted", color = Zinc.c400, style = MaterialTheme.typography.bodySmall)
                            } else {
                                m.attachment?.let { AttachmentView(it) { kind, id ->
                                    when (kind) {
                                        "album" -> nav.album(id)
                                        "artist" -> nav.artist(id)
                                        "playlist" -> nav.playlist(id)
                                        "track" -> scope.launch { playById(id) }
                                    }
                                } }
                                if (!m.body.isNullOrBlank()) Text(m.body, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Ink.c900.copy(alpha = 0.95f)).navigationBarsPadding().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                BoozieField(draft, { draft = it.take(2000) }, "Message", singleLine = false, modifier = Modifier.heightIn(max = 140.dp))
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(if (draft.isBlank()) Ink.c700 else accent.c500).clickable(onClick = ::send),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send", tint = Color.White) }
        }
    }
}

@Composable
private fun AttachmentView(a: Attachment, open: (kind: String, id: String) -> Unit) {
    when (a.kind) {
        "gif", "emoji" -> AsyncImage(
            model = a.url ?: a.previewUrl, contentDescription = a.title ?: a.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.then(if (a.kind == "emoji") Modifier.size(48.dp) else Modifier.widthIn(max = 260.dp).heightIn(max = 220.dp))
                .clip(RoundedCornerShape(10.dp)),
        )
        "album", "artist", "track", "playlist" -> Row(
            Modifier.padding(bottom = 4.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.25f))
                .clickable { a.id?.let { open(a.kind, it) } }.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(if (a.kind == "album") a.id else null, Modifier.size(44.dp), size = 128, shape = RoundedCornerShape(6.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(a.kind.uppercase(), color = Zinc.c300, style = MaterialTheme.typography.labelSmall)
                Text(a.name ?: "", color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                a.subtitle?.let { Text(it, color = Zinc.c300, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        else -> Unit
    }
}
