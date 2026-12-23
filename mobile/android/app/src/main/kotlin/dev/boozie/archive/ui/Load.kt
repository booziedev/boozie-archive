package dev.boozie.archive.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.boozie.archive.data.ApiException
import kotlinx.coroutines.CancellationException

/** What a screen is showing: loading, the data (maybe the offline copy), or a failure. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T, val refreshing: Boolean = false) : Load<T>
    data class Failed(val error: Throwable) : Load<Nothing>
}

class Loader<T>(private val state: MutableState<Load<T>>, private val bump: () -> Unit) {
    val value: Load<T> get() = state.value
    fun reload() = bump()
    /** Replace the shown data after a local change (optimistic edits). */
    fun set(value: T) { state.value = Load.Ready(value) }
    val data: T? get() = (state.value as? Load.Ready<T>)?.value
}

/**
 * Loads data for a screen: draws the kept copy first when there is one, then
 * the fresh answer. If the fresh fetch fails but something is already on
 * screen, it stays — offline browsing rather than an error page.
 */
@Composable
fun <T> rememberLoader(vararg keys: Any?, cached: () -> T? = { null }, fetch: suspend () -> T): Loader<T> {
    var tick by remember(*keys) { mutableIntStateOf(0) }
    val state = remember(*keys) {
        mutableStateOf<Load<T>>(cached()?.let { Load.Ready(it, refreshing = true) } ?: Load.Loading)
    }
    LaunchedEffect(*keys, tick) {
        val current = state.value
        if (current is Load.Ready) state.value = current.copy(refreshing = true)
        else if (current is Load.Failed) state.value = Load.Loading
        try {
            state.value = Load.Ready(fetch())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val shown = state.value
            state.value = if (shown is Load.Ready) shown.copy(refreshing = false) else Load.Failed(e)
            if (e !is ApiException) e.printStackTrace()
        }
    }
    return remember(state) { Loader(state) { tick++ } }
}
