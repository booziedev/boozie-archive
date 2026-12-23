package dev.boozie.archive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.components.LoadingBox
import dev.boozie.archive.ui.components.MessageBox
import dev.boozie.archive.ui.Load
import dev.boozie.archive.ui.Loader
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import dev.boozie.archive.data.friendly

/** A plain top bar: back arrow, title, actions. Transparent over the vault background. */
@Composable
fun TopBar(title: String, back: Boolean = true, actions: @Composable RowScope.() -> Unit = {}) {
    val nav = LocalNav.current
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back) IconButton(onClick = nav::back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Zinc.c100) }
        else Spacer(Modifier.width(12.dp))
        Text(
            title, style = MaterialTheme.typography.titleLarge, color = Zinc.c100,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        actions()
    }
}

/** Shows a loader's three states; `content` gets the data. */
@Composable
fun <T> Loaded(loader: Loader<T>, empty: (T) -> Boolean = { false }, emptyText: String = "Nothing here yet.", content: @Composable (T) -> Unit) {
    when (val s = loader.value) {
        is Load.Loading -> LoadingBox()
        is Load.Failed -> MessageBox("Couldn't load this", s.error.friendly(), actionLabel = "Try again", onAction = loader::reload)
        is Load.Ready -> if (empty(s.value)) MessageBox(emptyText, icon = Icons.Rounded.LibraryMusic) else content(s.value)
    }
}

@Composable
fun BoozieField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    password: Boolean = false,
    keyboard: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    leading: (@Composable () -> Unit)? = null,
) {
    val accent = LocalAccent.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = singleLine,
        modifier = modifier.fillMaxWidth(),
        leadingIcon = leading,
        keyboardOptions = keyboard,
        visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = accent.c400,
            unfocusedBorderColor = Color.White.copy(alpha = 0.1f),
            focusedContainerColor = Ink.c900.copy(alpha = 0.6f),
            unfocusedContainerColor = Ink.c900.copy(alpha = 0.6f),
            focusedLabelColor = accent.c300,
            cursorColor = accent.c400,
        ),
    )
}

@Composable
fun Banner(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().background(Color(0xFFFBBF24).copy(alpha = 0.1f)).padding(horizontal = 16.dp, vertical = 8.dp),
    ) { Text(text, color = Color(0xFFFDE68A), style = MaterialTheme.typography.bodySmall) }
}
