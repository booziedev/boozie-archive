package dev.boozie.archive.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import dev.boozie.archive.data.Api
import dev.boozie.archive.data.ApiException
import dev.boozie.archive.data.Core
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.boozie.archive.R
import dev.boozie.archive.data.Prefs
import dev.boozie.archive.data.Session
import dev.boozie.archive.data.friendly
import dev.boozie.archive.ui.components.GhostButton
import dev.boozie.archive.ui.components.GlowButton
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.launch

@Composable
fun LoginScreen() {
    val scope = rememberCoroutineScope()
    val accent = LocalAccent.current
    var server by remember { mutableStateOf(Prefs.lastServer) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showServer by remember { mutableStateOf(Prefs.lastServer != Prefs.DEFAULT_SERVER) }
    var reach by remember { mutableStateOf<String?>(null) }
    var reachOk by remember { mutableStateOf<Boolean?>(null) }

    // Checks the address as it's typed, on the public context route, so a
    // typo shows up before a sign-in attempt rather than as a vague failure.
    LaunchedEffect(server) {
        reachOk = null; reach = null
        delay(600)
        reach = "Looking for the archive…"
        runCatching {
            Core.call { Core.native.setServer(server) }
            Api.context()
        }.onSuccess { ctx ->
            reachOk = true
            reach = when {
                ctx.maintenance?.enabled == true -> "Archive found — closed for maintenance right now"
                ctx.needsSetup -> "Archive found — it has no accounts yet"
                else -> "Archive found"
            }
        }.onFailure { e ->
            reachOk = false
            reach = (e as? ApiException)?.message ?: e.message ?: "Couldn't reach that address."
            showServer = true
        }
    }

    fun submit() {
        if (busy || username.isBlank() || password.isBlank()) return
        busy = true; error = null
        scope.launch {
            try {
                Session.signIn(server, username.trim(), password, invite, register)
                Prefs.lastServer = server.trim()
            } catch (e: Throwable) {
                error = e.friendly()
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(56.dp))
        Image(painterResource(R.mipmap.ic_launcher_foreground), null, modifier = Modifier.size(132.dp))
        Text("BOOZIE ARCHIVE", color = Zinc.c100, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, letterSpacing = 3.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            if (register) "Got an invite? Make your account." else "Sign in to the vault.",
            color = Zinc.c400, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Column(Modifier.widthIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showServer) {
                BoozieField(
                    server, { server = it }, "Archive address",
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    leading = { Icon(Icons.Rounded.Public, null, tint = Zinc.c500) },
                )
            }
            reach?.let { text ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape).background(
                            when (reachOk) { true -> Color(0xFF34D399); false -> MaterialTheme.colorScheme.error; null -> Zinc.c500 },
                        ),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(text, color = Zinc.c400, style = MaterialTheme.typography.bodySmall)
                }
            }
            BoozieField(
                username, { username = it }, "Username",
                keyboard = KeyboardOptions(imeAction = ImeAction.Next),
                leading = { Icon(Icons.Rounded.Person, null, tint = Zinc.c500) },
            )
            BoozieField(
                password, { password = it }, "Password", password = true,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (register) ImeAction.Next else ImeAction.Done),
                leading = { Icon(Icons.Rounded.Lock, null, tint = Zinc.c500) },
            )
            if (register) {
                BoozieField(invite, { invite = it }, "Invite code", keyboard = KeyboardOptions(imeAction = ImeAction.Done))
            }
            if (error != null) {
                Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(4.dp))
            GlowButton(
                if (busy) "One moment…" else if (register) "Create account" else "Sign in",
                Icons.AutoMirrored.Rounded.Login, ::submit, Modifier.fillMaxWidth(),
                enabled = !busy && username.isNotBlank() && password.isNotBlank(),
            )
            TextButton(onClick = { register = !register; error = null }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(if (register) "I already have an account" else "I have an invite code", color = accent.c300)
            }
            if (!showServer) {
                TextButton(onClick = { showServer = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text("Use a different archive address", color = Zinc.c500, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
fun GateScreen(title: String, body: String, maintenance: Boolean, onRetry: () -> Unit, onSignOut: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(if (maintenance) Icons.Rounded.Build else Icons.Rounded.HourglassTop, null, tint = LocalAccent.current.c400, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(16.dp))
        Text(title, color = Zinc.c100, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, color = Zinc.c400, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        GhostButton("Try again", Icons.Rounded.Refresh, onRetry)
        TextButton(onClick = onSignOut) { Text("Sign out", color = Zinc.c500) }
    }
}

@Composable
fun SplashScreen() {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Image(painterResource(R.mipmap.ic_launcher_foreground), null, modifier = Modifier.size(140.dp))
    }
}
