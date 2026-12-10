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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.HomeSection
import dev.boozie.archive.data.LayoutStore
import dev.boozie.archive.data.Pin
import dev.boozie.archive.data.SearchResults
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.components.Cover
import dev.boozie.archive.ui.components.GlowButton
import dev.boozie.archive.ui.rememberLoader
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.delay

/** Sections with a fixed shape: no view, size or count to choose. */
private val FixedShape = setOf("resume", "tiles")

@Composable
fun Chips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val accent = LocalAccent.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (key, label) ->
            val on = key == selected
            Text(
                label,
                color = if (on) accent.c200 else Zinc.c400,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.clip(RoundedCornerShape(50))
                    .background(if (on) accent.c500.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.04f))
                    .border(1.dp, if (on) accent.c500.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
                    .clickable { onSelect(key) }
                    .padding(horizontal = 13.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * Edit home: reorder with the arrows, switch sections off, tap one for its
 * layout, size and item count. Changes save to the account on their own and
 * show on the site too.
 */
@Composable
fun EditHomeScreen() {
    val nav = LocalNav.current
    val layout by LayoutStore.layout.collectAsState()
    val accent = LocalAccent.current
    var settingsFor by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var pickingTiles by remember { mutableStateOf(false) }
    var pickingPins by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    val sections = layout.home.sections

    Column(Modifier.fillMaxSize()) {
        TopBar("Edit home") {
            TextButton(onClick = { confirmReset = true }) { Text("Reset", color = Zinc.c400) }
            TextButton(onClick = nav::back) { Text("Done", color = accent.c300) }
        }
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(
                    "Use the arrows to reorder. Switch sections off to hide them. Tap one for its view and size.",
                    color = Zinc.c400, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(4.dp, 0.dp, 4.dp, 6.dp),
                )
            }
            itemsIndexed(sections, key = { _, s -> s.id }) { i, s ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Ink.c800)
                        .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
                        .alpha(if (s.visible) 1f else 0.55f)
                        .clickable { settingsFor = s.id }
                        .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        IconButton(onClick = { LayoutStore.moveSection(i, i - 1) }, enabled = i > 0, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.KeyboardArrowUp, "Move up", tint = Zinc.c400)
                        }
                        IconButton(onClick = { LayoutStore.moveSection(i, i + 1) }, enabled = i < sections.lastIndex, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.KeyboardArrowDown, "Move down", tint = Zinc.c400)
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(sectionTitle(s), color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                !s.visible -> "Hidden"
                                s.type == "tiles" -> "${layout.home.tiles.size} tiles · tap to choose"
                                s.type in FixedShape -> SectionBlurbs[s.type] ?: ""
                                else -> "${sizeName(s.size)} · ${s.view} · ${s.count} items"
                            },
                            color = Zinc.c400, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = s.visible,
                        onCheckedChange = { on -> LayoutStore.patchSection(s.id) { it.copy(visible = on) } },
                        colors = SwitchDefaults.colors(checkedTrackColor = accent.c500, checkedThumbColor = Color.White, uncheckedTrackColor = Ink.c700),
                    )
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(14.dp))
                        .border(1.dp, accent.c500.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .clickable { adding = true },
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Add, null, tint = accent.c300)
                    Spacer(Modifier.width(8.dp))
                    Text("Add a section", color = accent.c300, style = MaterialTheme.typography.titleSmall)
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clickable { LayoutStore.update { it.copy(home = it.home.copy(greeting = !it.home.greeting)) } }.padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Show the greeting", color = Zinc.c100, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(
                        checked = layout.home.greeting,
                        onCheckedChange = { on -> LayoutStore.update { it.copy(home = it.home.copy(greeting = on)) } },
                        colors = SwitchDefaults.colors(checkedTrackColor = accent.c500, checkedThumbColor = Color.White, uncheckedTrackColor = Ink.c700),
                    )
                }
            }
        }
    }

    settingsFor?.let { id ->
        sections.firstOrNull { it.id == id }?.let { s ->
            SectionSettingsSheet(
                s,
                onDismiss = { settingsFor = null },
                onPickTiles = { settingsFor = null; pickingTiles = true },
                onPickPins = { settingsFor = null; pickingPins = true },
            )
        }
    }
    if (adding) AddSectionSheet { adding = false }
    if (pickingTiles) {
        PinPickerSheet("Quick tiles", layout.home.tiles, allowFixed = true, onDismiss = { pickingTiles = false }) { p ->
            LayoutStore.update { l ->
                val has = l.home.tiles.any { it.kind == p.kind && it.id == p.id }
                l.copy(home = l.home.copy(tiles = if (has) l.home.tiles.filterNot { it.kind == p.kind && it.id == p.id } else (l.home.tiles + p).take(8)))
            }
        }
    }
    if (pickingPins) PinPickerSheet("Pinned", layout.pins, allowFixed = false, onDismiss = { pickingPins = false }) { LayoutStore.togglePin(it) }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false }, containerColor = Ink.c800,
            title = { Text("Reset Home?") },
            text = { Text("Home goes back to the default sections, on the site too. Your pins stay.") },
            confirmButton = { TextButton(onClick = { confirmReset = false; LayoutStore.reset() }) { Text("Reset", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel", color = Zinc.c400) } },
        )
    }
}

private fun sizeName(size: String) = when (size) { "s" -> "Small"; "l" -> "Large"; else -> "Medium" }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SectionSettingsSheet(s: HomeSection, onDismiss: () -> Unit, onPickTiles: () -> Unit, onPickPins: () -> Unit) {
    val accent = LocalAccent.current
    val genres = rememberLoader("genres-picker") { Api.genres() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.c850) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 20.dp)) {
            Text(sectionTitle(s), style = MaterialTheme.typography.titleLarge, color = Zinc.c100)
            Text(SectionBlurbs[s.type] ?: "", color = Zinc.c400, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(16.dp))
            if (s.type == "tiles") {
                GlowButton("Choose tiles", null, onPickTiles, Modifier.fillMaxWidth())
            }
            if (s.type == "genre") {
                Text("GENRE", color = Zinc.c500, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(genres.data.orEmpty().take(60), key = { it.name }) { g ->
                        Chips(listOf(g.name to g.name), s.genre) { picked -> LayoutStore.patchSection(s.id) { it.copy(genre = picked) } }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            if (s.type !in FixedShape) {
                Text("LAYOUT", color = Zinc.c500, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(8.dp))
                Chips(listOf("row" to "Row", "grid" to "Grid", "list" to "List"), s.view) { v -> LayoutStore.patchSection(s.id) { it.copy(view = v) } }
                Spacer(Modifier.height(14.dp))
                Text("SIZE", color = Zinc.c500, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(8.dp))
                Chips(listOf("s" to "Small", "m" to "Medium", "l" to "Large"), s.size) { v -> LayoutStore.patchSection(s.id) { it.copy(size = v) } }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("ITEMS", color = Zinc.c500, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { LayoutStore.patchSection(s.id) { it.copy(count = (it.count - 2).coerceAtLeast(1)) } }) {
                        Icon(Icons.Rounded.Remove, "Fewer", tint = Zinc.c200)
                    }
                    Text("${s.count}", color = Zinc.c100, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { LayoutStore.patchSection(s.id) { it.copy(count = (it.count + 2).coerceAtMost(40)) } }) {
                        Icon(Icons.Rounded.Add, "More", tint = Zinc.c200)
                    }
                }
            }
            if (s.type == "pinned") {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Choose what's pinned",
                    color = accent.c300, style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(accent.c500.copy(alpha = 0.12f)).clickable(onClick = onPickPins).padding(14.dp),
                )
            }
            if (s.type == "genre") {
                TextButton(onClick = {
                    LayoutStore.update { l -> l.copy(home = l.home.copy(sections = l.home.sections.filterNot { it.id == s.id })) }
                    onDismiss()
                }) {
                    Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(6.dp))
                    Text("Remove this section", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSectionSheet(onDismiss: () -> Unit) {
    val layout by LayoutStore.layout.collectAsState()
    val hidden = layout.home.sections.filter { !it.visible && it.type != "genre" }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Ink.c850) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp)) {
            Text("Add a section", style = MaterialTheme.typography.titleLarge, color = Zinc.c100, modifier = Modifier.padding(horizontal = 4.dp))
            Spacer(Modifier.height(10.dp))
            LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(hidden, key = { it.id }) { s ->
                    AddRow(SectionTitles[s.type] ?: s.type, SectionBlurbs[s.type] ?: "") {
                        LayoutStore.update { l ->
                            val list = l.home.sections.toMutableList()
                            val i = list.indexOfFirst { it.id == s.id }
                            if (i >= 0) list.add(list.removeAt(i).copy(visible = true))
                            l.copy(home = l.home.copy(sections = list))
                        }
                        onDismiss()
                    }
                }
                item {
                    AddRow("Genre spotlight", SectionBlurbs["genre"] ?: "") {
                        LayoutStore.update { l ->
                            l.copy(home = l.home.copy(sections = l.home.sections + HomeSection(id = "genre-${System.currentTimeMillis().toString(36)}", type = "genre", view = "row", size = "m", count = 12)))
                        }
                        onDismiss()
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun AddRow(title: String, blurb: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ink.c800)
            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(12.dp),
    ) {
        Text(title, color = Zinc.c100, style = MaterialTheme.typography.titleSmall)
        Text(blurb, color = Zinc.c400, style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * Picks things to pin: shortcuts, playlists, or any album, artist or genre
 * from a search. Each tap toggles one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PinPickerSheet(title: String, selected: List<Pin>, allowFixed: Boolean, onDismiss: () -> Unit, onToggle: (Pin) -> Unit) {
    val accent = LocalAccent.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    val playlists = rememberLoader("pin-playlists") { Api.playlists() }
    val genres = rememberLoader("pin-genres") { Api.genres() }
    LaunchedEffect(query) {
        if (query.isBlank()) { results = null; return@LaunchedEffect }
        delay(250)
        results = runCatching { Api.search(query.trim(), 8) }.getOrNull()
    }
    val chosen = selected.map { "${it.kind}:${it.id}" }.toSet()
    val rows = buildList<Pair<Pin, String?>> {
        if (query.isBlank()) {
            if (allowFixed) {
                add(Pin("liked", "", "Liked songs") to null)
                add(Pin("downloads", "", "Downloads") to null)
                add(Pin("recap", "", "Your listening") to null)
                add(Pin("radio", "", "Radio") to null)
            }
            playlists.data.orEmpty().forEach { p ->
                // A playlist with no uploaded picture shows its collage cover.
                add(Pin("playlist", p.id, p.name, "${p.trackCount} tracks") to (Core.absolute(p.coverUrl) ?: p.coverId?.let { Core.coverUrl(it, 128) }))
            }
        } else {
            results?.albums?.forEach { a -> add(Pin("album", a.id, a.name, a.artistName) to null) }
            results?.artists?.forEach { a -> add(Pin("artist", a.id, a.name, "Artist") to null) }
            genres.data.orEmpty().filter { it.name.contains(query.trim(), ignoreCase = true) }.take(5)
                .forEach { g -> add(Pin("genre", g.name, g.name, "Genre · ${g.count} tracks") to null) }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.c850) {
        Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = Zinc.c100, modifier = Modifier.weight(1f).padding(start = 4.dp))
                TextButton(onClick = onDismiss) { Text("Done", color = accent.c300) }
            }
            BoozieField(query, { query = it }, "Search albums, artists, genres", leading = { Icon(Icons.Rounded.Search, null, tint = Zinc.c500) })
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(rows, key = { "${it.first.kind}:${it.first.id}" }) { (p, url) ->
                    val on = "${p.kind}:${p.id}" in chosen
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onToggle(p) }.padding(horizontal = 6.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (p.kind == "album" || p.kind == "artist" || url != null) {
                            Cover(if (url == null) p.id else null, Modifier.size(42.dp), size = 128, url = url, shape = if (p.kind == "artist") CircleShape else RoundedCornerShape(8.dp))
                        } else {
                            Box(Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)).background(accent.c500.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                                Icon(pinIcon(p.kind), null, tint = accent.c300, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (p.subtitle.isNotBlank()) Text(p.subtitle, color = Zinc.c500, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(
                            Modifier.size(26.dp).clip(CircleShape).background(if (on) accent.c500 else Color.Transparent)
                                .border(1.dp, if (on) accent.c400 else Color.White.copy(alpha = 0.15f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
