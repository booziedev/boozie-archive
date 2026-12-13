package dev.boozie.archive

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.boozie.archive.data.Session
import dev.boozie.archive.data.Social
import dev.boozie.archive.playback.Playback
import dev.boozie.archive.ui.LocalNav
import dev.boozie.archive.ui.Navigator
import dev.boozie.archive.ui.Routes
import dev.boozie.archive.ui.components.Sheets
import dev.boozie.archive.ui.components.SheetsHost
import dev.boozie.archive.ui.player.MiniPlayer
import dev.boozie.archive.ui.player.NowPlayingScreen
import dev.boozie.archive.ui.screens.AlbumScreen
import dev.boozie.archive.ui.screens.EditHomeScreen
import dev.boozie.archive.ui.screens.GenreScreen
import dev.boozie.archive.ui.screens.AlbumsScreen
import dev.boozie.archive.ui.screens.ArtistScreen
import dev.boozie.archive.ui.screens.ArtistsScreen
import dev.boozie.archive.ui.screens.FriendsScreen
import dev.boozie.archive.ui.screens.GateScreen
import dev.boozie.archive.ui.screens.HomeScreen
import dev.boozie.archive.ui.screens.LibraryScreen
import dev.boozie.archive.ui.screens.LoginScreen
import dev.boozie.archive.ui.screens.MessagesScreen
import dev.boozie.archive.ui.screens.PlaylistScreen
import dev.boozie.archive.ui.screens.ProfileScreen
import dev.boozie.archive.ui.screens.RadioScreen
import dev.boozie.archive.ui.screens.RecapScreen
import dev.boozie.archive.ui.screens.SearchScreen
import dev.boozie.archive.ui.screens.SettingsScreen
import dev.boozie.archive.ui.screens.SplashScreen
import dev.boozie.archive.ui.screens.ThreadScreen
import dev.boozie.archive.ui.theme.BoozieTheme
import dev.boozie.archive.ui.theme.Ink
import dev.boozie.archive.ui.theme.LocalAccent
import dev.boozie.archive.ui.theme.VaultBackground
import dev.boozie.archive.ui.theme.Zinc
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /*
     * While this phone remote-controls another device, its volume buttons set
     * that device's volume instead of the phone's own.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val up = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP
        val down = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
        if ((up || down) && dev.boozie.archive.playback.Devices.controlling.value != null) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) dev.boozie.archive.playback.Devices.remoteVolumeStep(up)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        // The playback notification needs this on Android 13+.
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)

        Playback.connect(this)
        lifecycleScope.launch { if (Session.state.value is Session.State.Loading) Session.restore() }

        setContent { BoozieTheme { App() } }
    }
}

@Composable
private fun App() {
    val state by Session.state.collectAsState()
    val scope = rememberCoroutineScope()
    VaultBackground {
        when (val s = state) {
            Session.State.Loading -> SplashScreen()
            Session.State.SignedOut -> LoginScreen()
            is Session.State.Maintenance -> GateScreen(
                "Closed for maintenance", s.message.ifBlank { "The archive will be back shortly." }, true,
                onRetry = { scope.launch { Session.restore() } }, onSignOut = { scope.launch { Session.signOut() } },
            )
            is Session.State.TimedOut -> GateScreen(
                "You're timed out", "An admin has paused your account for a while. Try again later.", false,
                onRetry = { scope.launch { Session.restore() } }, onSignOut = { scope.launch { Session.signOut() } },
            )
            is Session.State.SignedIn -> Shell(offline = s.offline)
        }
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Routes.HOME, "Home", Icons.Rounded.Home),
    Tab(Routes.ARTISTS, "Artists", Icons.Rounded.Mic),
    Tab(Routes.ALBUMS, "Albums", Icons.Rounded.Album),
    Tab(Routes.LIBRARY, "Library", Icons.Rounded.LibraryMusic),
    Tab(Routes.SOCIAL, "Friends", Icons.Rounded.Group),
)

@Composable
private fun Shell(offline: Boolean) {
    val nav = rememberNavController()
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    val navigator = remember(nav) { Navigator(nav) { playerOpen = true } }
    val snackbar = remember { SnackbarHostState() }
    val accent = LocalAccent.current
    val badges by Social.badges.collectAsState()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route

    // One place turns every one-off message into a snackbar.
    val say by Sheets.snackbar.collectAsState()
    LaunchedEffect(say) {
        say?.let { snackbar.currentSnackbarData?.dismiss(); Sheets.snackbar.value = null; snackbar.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        Playback.notices.collect { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(it) }
    }
    LaunchedEffect(offline) { if (offline) snackbar.showSnackbar("You're offline — downloads and saved pages still work.") }

    CompositionLocalProvider(LocalNav provides navigator) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    NavHost(
                        nav,
                        startDestination = Routes.HOME,
                        // Quick fades: the default 0.7 s left the old page on screen (and on top) for too long.
                        enterTransition = { fadeIn(tween(180)) },
                        exitTransition = { fadeOut(tween(140)) },
                        popEnterTransition = { fadeIn(tween(180)) },
                        popExitTransition = { fadeOut(tween(140)) },
                    ) {
                        screen(Routes.HOME) { HomeScreen() }
                        screen(Routes.ARTISTS) { ArtistsScreen() }
                        screen(Routes.ALBUMS) { AlbumsScreen() }
                        screen(
                            "library?tab={tab}",
                            arguments = listOf(navArgument("tab") { type = NavType.StringType; nullable = true; defaultValue = null }),
                        ) { LibraryScreen(it.arguments?.getString("tab")) }
                        screen(Routes.SOCIAL) { FriendsScreen() }
                        screen(Routes.SEARCH) { SearchScreen() }
                        screen(Routes.RADIO) { RadioScreen() }
                        screen("recap") { RecapScreen() }
                        screen("home/edit") { EditHomeScreen() }
                        screen("genre/{name}") { GenreScreen(it.arguments?.getString("name") ?: "") }
                        screen(Routes.MESSAGES) { MessagesScreen() }
                        screen(Routes.SETTINGS) { SettingsScreen() }
                        screen(Routes.ALBUM) { AlbumScreen(it.arguments?.getString("id") ?: "") }
                        screen(Routes.ARTIST) { ArtistScreen(it.arguments?.getString("id") ?: "") }
                        screen(Routes.PLAYLIST) { PlaylistScreen(it.arguments?.getString("id") ?: "") }
                        screen(Routes.PROFILE) { ProfileScreen(it.arguments?.getString("username") ?: "") }
                        screen(
                            Routes.THREAD,
                            arguments = listOf(navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null }),
                        ) { ThreadScreen(it.arguments?.getString("threadId") ?: "", it.arguments?.getString("name") ?: "Messages") }
                    }
                }
                MiniPlayer(onOpen = { playerOpen = true }, modifier = Modifier.fillMaxWidth())
                NavigationBar(
                    containerColor = Ink.c900.copy(alpha = 0.96f),
                    tonalElevation = 0.dp,
                ) {
                    tabs.forEach { tab ->
                        val selected = route == tab.route || (tab.route == Routes.LIBRARY && route?.startsWith("library") == true)
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigator.tab(tab.route) },
                            icon = {
                                if (tab.route == Routes.SOCIAL && badges.friendRequests > 0) {
                                    BadgedBox(badge = { Badge(containerColor = accent.c500) { Text("${badges.friendRequests}") } }) { Icon(tab.icon, tab.label) }
                                } else Icon(tab.icon, tab.label)
                            },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = accent.c300,
                                selectedTextColor = accent.c300,
                                indicatorColor = accent.c500.copy(alpha = 0.16f),
                                unselectedIconColor = Zinc.c500,
                                unselectedTextColor = Zinc.c500,
                            ),
                        )
                    }
                }
            }

            SnackbarHost(snackbar, Modifier.align(androidx.compose.ui.Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 150.dp)) {
                Snackbar(it, containerColor = Ink.c700, contentColor = Zinc.c100, actionColor = accent.c300)
            }

            AnimatedVisibility(
                visible = playerOpen,
                enter = slideInVertically(tween(350)) { it } + fadeIn(),
                exit = slideOutVertically(tween(300)) { it } + fadeOut(),
            ) {
                /*
                 * The overlay must claim every touch itself. A plain
                 * background doesn't, so a tap on the cover or any empty spot
                 * fell through to the page underneath and played whichever
                 * track row happened to be there.
                 */
                // No backdrop of its own: dragging the player down shows the page beneath.
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { } },
                ) { NowPlayingScreen(onClose = { playerOpen = false }) }
            }

            SheetsHost()
        }
    }
}

/**
 * A destination whose page ignores every touch while it's on its way out.
 *
 * Going back fades the old page out *on top of* the one underneath, and for
 * those moments it still took touches: start scrolling straight after leaving
 * an album and a tap could land on one of its songs and play it.
 */
@OptIn(ExperimentalAnimationApi::class)
private fun NavGraphBuilder.screen(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) = composable(route, arguments) { entry ->
    val leaving = transition.targetState == EnterExitState.PostExit
    Box(Modifier.fillMaxSize()) {
        content(entry)
        if (leaving) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                },
            )
        }
    }
}
