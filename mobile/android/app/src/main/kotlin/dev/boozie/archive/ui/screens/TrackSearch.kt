package dev.boozie.archive.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.boozie.archive.data.Track
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import java.text.Normalizer

/**
 * Song search inside one album or playlist. The field stays out of the way
 * until it's wanted: swiping up on the list brings it in (even on a short
 * album that can't scroll), the top bar's search button opens it straight
 * away, and swiping back down at the top of the list puts it away again when
 * nothing has been typed.
 */
@Stable
class TrackSearch(private val list: LazyListState, initialQuery: String, initialOpen: Boolean) {
    var query by mutableStateOf(initialQuery)
    var open by mutableStateOf(initialOpen)
    var focusRequest by mutableStateOf(0)
        private set

    val visible get() = open || query.isNotEmpty()
    val active get() = query.isNotBlank()

    fun show(focus: Boolean) {
        open = true
        if (focus) focusRequest++
    }

    fun close() { query = ""; open = false }

    private val atTop get() = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput) {
                // Finger moving up: reveal. Moving down while already at the top: hide.
                if (available.y < -6f) open = true
                else if (available.y > 6f && atTop && query.isEmpty()) open = false
            }
            return Offset.Zero
        }
    }

    fun matches(t: Track): Boolean {
        val needle = fold(query)
        if (needle.isEmpty()) return true
        val haystack = fold("${t.title} ${t.artist} ${t.album}")
        return needle.split(' ').filter { it.isNotEmpty() }.all { it in haystack }
    }

    companion object {
        /** Case- and accent-insensitive, so "beyonce" finds "Beyoncé". */
        fun fold(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase().trim()
    }
}

@Composable
fun rememberTrackSearch(list: LazyListState): TrackSearch {
    val search = remember(list) { TrackSearch(list, "", false) }
    // Back clears the search before it leaves the page.
    BackHandler(enabled = search.visible) { search.close() }
    return search
}

@Composable
fun TrackSearchBar(search: TrackSearch, hint: String) {
    val accent = LocalAccent.current
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(search.focusRequest) { if (search.focusRequest > 0) runCatching { focus.requestFocus() } }
    AnimatedVisibility(
        search.visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        OutlinedTextField(
            value = search.query,
            onValueChange = { search.query = it.take(100) },
            placeholder = { Text(hint, color = Zinc.c500) },
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Zinc.c400) },
            trailingIcon = {
                IconButton(onClick = { search.close(); focusManager.clearFocus() }) {
                    Icon(Icons.Rounded.Close, "Close search", tint = Zinc.c400)
                }
            },
            // 16sp or more, so the phone doesn't zoom or squash the text.
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, color = Zinc.c100),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            shape = RoundedCornerShape(50),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent.c400.copy(alpha = 0.7f),
                unfocusedBorderColor = Color.White.copy(alpha = 0.08f),
                focusedContainerColor = Ink.c800.copy(alpha = 0.85f),
                unfocusedContainerColor = Ink.c800.copy(alpha = 0.6f),
                cursorColor = accent.c400,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 6.dp).focusRequester(focus),
        )
    }
}
