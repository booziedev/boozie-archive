package dev.boozie.archive.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.NavidromeImportResult
import dev.boozie.archive.data.NavidromePlaylist
import dev.boozie.archive.data.friendly
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.components.GhostButton
import dev.boozie.archive.ui.components.GlowButton
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.launch

/**
 * Sign in to Navidrome, pick playlists, import them — the app's twin of the
 * site's NavidromeImportDialog. The password only lives in this sheet's state
 * and goes with each of the two requests; neither the app nor the server keeps it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavidromeImportSheet(onDismiss: () -> Unit, onImported: () -> Unit) {
    val nav = LocalNav.current
    val accent = LocalAccent.current
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<NavidromePlaylist>?>(null) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var results by remember { mutableStateOf<List<NavidromeImportResult>?>(null) }
    var openMissing by remember { mutableStateOf<String?>(null) }

    fun find() {
        if (busy || username.isBlank() || password.isEmpty()) return
        busy = true; error = null
        scope.launch {
            runCatching { Api.navidromePlaylists(username.trim(), password) }
                .onSuccess { list ->
                    found = list
                    chosen = list.filter { !it.imported && !it.smart }.map { it.id }.toSet()
                }
                .onFailure { error = it.friendly() }
            busy = false
        }
    }

    fun import() {
        if (busy || chosen.isEmpty()) return
        busy = true; error = null
        scope.launch {
            runCatching { Api.navidromeImport(username.trim(), password, chosen.toList()) }
                .onSuccess { results = it; password = ""; onImported() }
                .onFailure { error = it.friendly() }
            busy = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Ink.c850,
    ) {
        Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Download, null, tint = accent.c400)
                Spacer(Modifier.width(10.dp))
                Text("Import from Navidrome", style = MaterialTheme.typography.titleLarge, color = Zinc.c100)
            }
            Spacer(Modifier.size(12.dp))

            val r = results
            val f = found
            when {
                r != null -> {
                    val ok = r.count { it.error == null }
                    val tracks = r.sumOf { it.matched }
                    val missing = r.sumOf { it.missingCount }
                    Text(
                        "Imported $ok playlist${if (ok == 1) "" else "s"} · %,d tracks".format(tracks) +
                            if (missing > 0) " · $missing not found" else "",
                        color = Zinc.c200, style = MaterialTheme.typography.bodyMedium,
                    )
                    LazyColumn(Modifier.heightIn(max = 420.dp).padding(vertical = 8.dp)) {
                        items(r, key = { it.navidromeId }) { res ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        if (res.error == null) Icons.Rounded.Check else Icons.Rounded.Close, null,
                                        tint = if (res.error == null) accent.c400 else MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        res.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).clickable(enabled = res.playlistId != null) {
                                            res.playlistId?.let { onDismiss(); nav.playlist(it) }
                                        },
                                    )
                                    Text(
                                        if (res.error != null) "failed" else "${res.matched}/${res.total}" + if (res.updated) " · updated" else "",
                                        color = Zinc.c500, style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                res.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                                if (res.truncated) Text("Stopped at 2,000 tracks, the most a playlist holds.", color = Zinc.c400, style = MaterialTheme.typography.bodySmall)
                                if (res.missingCount > 0) {
                                    Text(
                                        (if (openMissing == res.navidromeId) "Hide" else "Show") + " ${res.missingCount} not found",
                                        color = accent.c300, style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(top = 2.dp).clickable {
                                            openMissing = if (openMissing == res.navidromeId) null else res.navidromeId
                                        },
                                    )
                                    if (openMissing == res.navidromeId) {
                                        res.missing.forEach { m ->
                                            Text(
                                                m.title + if (m.artist.isNotBlank()) " — ${m.artist}" else "",
                                                color = Zinc.c400, style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (res.missingCount > res.missing.size) {
                                            Text("…and ${res.missingCount - res.missing.size} more", color = Zinc.c600, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    GlowButton("Done", null, onDismiss, Modifier.fillMaxWidth())
                }

                f != null -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${f.size} playlist${if (f.size == 1) "" else "s"} in Navidrome", color = Zinc.c500, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        if (f.isNotEmpty()) TextButton(onClick = { chosen = if (chosen.size == f.size) emptySet() else f.map { it.id }.toSet() }) {
                            Text(if (chosen.size == f.size) "Select none" else "Select all", color = accent.c300)
                        }
                    }
                    if (f.isEmpty()) Text("No playlists in that Navidrome account.", color = Zinc.c400, modifier = Modifier.padding(vertical = 16.dp))
                    LazyColumn(Modifier.heightIn(max = 400.dp)) {
                        items(f, key = { it.id }) { p ->
                            Row(
                                Modifier.fillMaxWidth().clickable { chosen = if (p.id in chosen) chosen - p.id else chosen + p.id }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = p.id in chosen,
                                    onCheckedChange = { chosen = if (it) chosen + p.id else chosen - p.id },
                                    colors = CheckboxDefaults.colors(checkedColor = accent.c500),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, color = Zinc.c100, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        buildString {
                                            append("${p.songCount} songs")
                                            if (p.ownerName.isNotBlank() && p.ownerName != username.trim()) append(" · by ${p.ownerName}")
                                            if (p.smart) append(" · smart playlist")
                                            if (p.imported) append(" · imported before, will update")
                                        },
                                        color = Zinc.c500, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlowButton(
                            if (busy) "Importing…" else "Import ${chosen.size}", Icons.Rounded.Download, ::import,
                            Modifier.weight(1f), enabled = !busy && chosen.isNotEmpty(),
                        )
                        GhostButton("Back", null, { found = null })
                    }
                    Text(
                        "Imported playlists start private. Songs are matched by file, so they play from this archive.",
                        color = Zinc.c600, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp),
                    )
                }

                else -> {
                    Text(
                        "Sign in with your Navidrome account to pick playlists. Your password is only used for this import and isn't saved.",
                        color = Zinc.c400, style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.size(12.dp))
                    BoozieField(
                        username, { username = it }, "Navidrome username",
                        keyboard = KeyboardOptions(imeAction = ImeAction.Next),
                        leading = { Icon(Icons.Rounded.Person, null, tint = Zinc.c500) },
                    )
                    Spacer(Modifier.size(10.dp))
                    BoozieField(
                        password, { password = it }, "Navidrome password", password = true,
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        leading = { Icon(Icons.Rounded.Lock, null, tint = Zinc.c500) },
                    )
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
                    GlowButton(
                        if (busy) "Signing in…" else "Find my playlists", null, ::find,
                        Modifier.fillMaxWidth().padding(top = 14.dp), enabled = !busy && username.isNotBlank() && password.isNotEmpty(),
                    )
                }
            }
            Spacer(Modifier.size(16.dp))
        }
    }
}
