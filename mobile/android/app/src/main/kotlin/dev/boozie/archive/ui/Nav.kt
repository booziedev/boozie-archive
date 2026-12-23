package dev.boozie.archive.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController
import dev.boozie.archive.data.Core

/** Routes, named after the site's own paths where there is one. */
object Routes {
    const val HOME = "home"
    const val ARTISTS = "artists"
    const val ALBUMS = "albums"
    const val TRACKS = "tracks"
    const val LIBRARY = "library"
    const val SOCIAL = "friends"
    const val SEARCH = "search"
    const val MESSAGES = "messages"
    const val SETTINGS = "settings"
    const val RADIO = "radio"
    const val ALBUM = "albums/{id}"
    const val ARTIST = "artists/{id}"
    const val PLAYLIST = "playlists/{id}"
    const val PROFILE = "u/{username}"
    const val THREAD = "messages/{threadId}?name={name}"
}

/** Navigation as plain calls, handed down through a CompositionLocal. */
class Navigator(private val nav: NavHostController, val openPlayer: () -> Unit) {
    fun album(id: String) { if (id.isNotBlank()) nav.navigate("albums/${Core.enc(id)}") }
    fun artist(id: String) { if (id.isNotBlank()) nav.navigate("artists/${Core.enc(id)}") }
    fun playlist(id: String) { if (id.isNotBlank()) nav.navigate("playlists/${Core.enc(id)}") }
    fun profile(username: String) { if (username.isNotBlank()) nav.navigate("u/${Core.enc(username)}") }
    fun thread(threadId: String, name: String) { nav.navigate("messages/${Core.enc(threadId)}?name=${Core.enc(name)}") }
    fun go(route: String) { nav.navigate(route) { launchSingleTop = true } }
    fun back() { nav.popBackStack() }

    /** Bottom-bar tabs: one copy of each, state kept per tab. */
    fun tab(route: String) {
        nav.navigate(route) {
            popUpTo(nav.graph.startDestinationId) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
}

val LocalNav = staticCompositionLocalOf<Navigator> { error("Navigator not provided") }
