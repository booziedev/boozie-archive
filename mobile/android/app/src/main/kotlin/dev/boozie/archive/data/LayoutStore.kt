package dev.boozie.archive.data

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The member's Home and Library layout, shared with the site through the
 * account (backend/src/lib/home.ts).
 *
 * Edits apply here at once and are saved shortly after the last one, so a run
 * of taps in Edit home is one request. The server's normalised answer then
 * replaces the local copy. The last copy is kept by the core's page cache, so
 * Home draws in its own shape offline too.
 */
object LayoutStore {
    private const val PATH = "/api/home/layout"
    private const val SAVE_DELAY_MS = 800L

    private val _layout = MutableStateFlow(defaultLayout())
    val layout: StateFlow<Layout> = _layout.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    /** False until the account's layout (or its kept copy) has been read. */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private var saveJob: Job? = null

    fun refresh() {
        Core.cached<LayoutEnvelope>(PATH)?.let { _layout.value = it.layout; _loaded.value = true }
        AppScope.launch {
            runCatching { Api.layout() }.onSuccess { _layout.value = it; _loaded.value = true }
            if (!_loaded.value) _loaded.value = true
        }
    }

    fun update(change: (Layout) -> Layout) {
        _layout.value = change(_layout.value)
        saveJob?.cancel()
        saveJob = AppScope.launch {
            delay(SAVE_DELAY_MS)
            runCatching { Api.saveLayout(_layout.value) }.onSuccess { _layout.value = it }
        }
    }

    fun reset() {
        saveJob?.cancel()
        AppScope.launch { runCatching { Api.resetLayout() }.onSuccess { _layout.value = it } }
    }

    fun isPinned(kind: String, id: String) = _layout.value.pins.any { it.kind == kind && it.id == id }

    fun togglePin(pin: Pin) = update { l ->
        val has = l.pins.any { it.kind == pin.kind && it.id == pin.id }
        l.copy(pins = if (has) l.pins.filterNot { it.kind == pin.kind && it.id == pin.id } else (listOf(pin) + l.pins).take(60))
    }

    fun patchSection(id: String, change: (HomeSection) -> HomeSection) = update { l ->
        l.copy(home = l.home.copy(sections = l.home.sections.map { if (it.id == id) change(it) else it }))
    }

    fun moveSection(from: Int, to: Int) = update { l ->
        val list = l.home.sections.toMutableList()
        if (from !in list.indices || to !in list.indices) return@update l
        list.add(to, list.removeAt(from))
        l.copy(home = l.home.copy(sections = list))
    }

    fun tabSettings(key: String): TabSettings = _layout.value.library.settings[key] ?: TabSettings()

    fun setTabSettings(key: String, change: (TabSettings) -> TabSettings) = update { l ->
        l.copy(library = l.library.copy(settings = l.library.settings + (key to change(l.library.settings[key] ?: TabSettings()))))
    }

    /** The server's default, for a first launch with no signal. */
    private fun defaultLayout(): Layout {
        fun s(type: String, view: String, size: String, count: Int, visible: Boolean = true) =
            HomeSection(id = type, type = type, visible = visible, view = view, size = size, count = count)
        return Layout(
            home = HomeLayout(
                tiles = listOf(
                    Pin("liked", "", "Liked songs"), Pin("downloads", "", "Downloads"),
                    Pin("recap", "", "Your listening"), Pin("radio", "", "Radio"),
                ),
                sections = listOf(
                    s("resume", "row", "m", 1), s("tiles", "grid", "m", 4), s("pinned", "row", "l", 10),
                    s("friends", "row", "m", 10), s("recent", "row", "m", 12), s("wrapped", "row", "m", 6),
                    s("jump", "list", "m", 8), s("rediscover", "grid", "s", 8, false), s("onthisday", "list", "m", 5, false),
                    s("top", "row", "m", 10, false), s("random", "grid", "m", 12), s("artists", "row", "m", 12, false),
                    s("radio", "row", "m", 8, false),
                ),
            ),
            library = LibraryLayout(
                tabs = listOf("all", "playlists", "liked", "downloads", "albums", "artists", "generated").map { LibraryTabEntry(it, true) },
            ),
        )
    }
}
