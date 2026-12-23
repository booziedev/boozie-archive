package dev.boozie.archive.data

import android.content.Context
import dev.boozie.core.BoozieCore
import dev.boozie.core.CoreException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.URLEncoder

/**
 * The app's handle on the Rust core.
 *
 * Every core call that can touch the network blocks, so everything here is a
 * suspend function that hops to the IO dispatcher. Errors come back as
 * [ApiException], with the API's machine code kept so a screen can tell
 * "signed out" from "maintenance" from "no signal".
 */
object Core {
    lateinit var native: BoozieCore
        private set

    /** Lenient on purpose: tag data is arbitrary, and the API grows fields. */
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        isLenient = true
    }

    /**
     * The core's play counter is stateful; feeding it from more than one
     * thread at a time could reorder ticks, so those calls share one lane.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val serial: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    /** Called whenever the API answers 401 — the session ended elsewhere. */
    var onUnauthenticated: (() -> Unit)? = null

    fun init(context: Context) {
        if (::native.isInitialized) return
        native = BoozieCore(context.filesDir.absolutePath)
    }

    fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    suspend fun raw(path: String, cache: Boolean = false): String = call { native.get(path, cache) }

    suspend inline fun <reified T> get(path: String, cache: Boolean = true): T {
        val body = raw(path, cache)
        return json.decodeFromString<T>(body)
    }

    /** The kept copy, for drawing a screen before the network answers. */
    inline fun <reified T> cached(path: String): T? = runCatching {
        native.cached(path)?.let { json.decodeFromString<T>(it) }
    }.getOrNull()

    suspend fun sendRaw(method: String, path: String, body: String? = null): String =
        call { native.send(method, path, body) }

    suspend inline fun <reified T> send(method: String, path: String, body: String? = null): T =
        json.decodeFromString<T>(sendRaw(method, path, body))

    suspend fun <T> call(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: CoreException) {
            val mapped = ApiException.from(e)
            if (mapped.status == 401) onUnauthenticated?.invoke()
            throw mapped
        }
    }

    fun url(path: String): String = native.url(path)

    fun coverUrl(id: String?, size: Int = 320): String? =
        id?.takeIf { it.isNotBlank() }?.let { url("/api/cover/${enc(it)}?size=$size") }

    /** Avatars and uploaded covers arrive as paths on the archive. */
    fun absolute(pathOrUrl: String?): String? = when {
        pathOrUrl.isNullOrBlank() -> null
        pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://") -> pathOrUrl
        pathOrUrl.startsWith("/") -> url(pathOrUrl)
        else -> url("/$pathOrUrl")
    }

    fun streamUrl(trackId: String): String =
        if (trackId.startsWith("rd_")) url("/api/radio/${enc(trackId)}/stream")
        else url("/api/stream/${enc(trackId)}")
}

class ApiException(
    val status: Int,
    val code: String,
    override val message: String,
) : Exception(message) {
    val isOffline: Boolean get() = status == -1

    companion object {
        fun from(e: CoreException): ApiException = when (e) {
            is CoreException.Api -> ApiException(e.status, e.code, e.detail)
            is CoreException.Network -> ApiException(-1, "network", e.detail)
            is CoreException.Storage -> ApiException(-2, "storage", e.detail)
        }
    }
}

/** A short, friendly line for any failure. */
fun Throwable.friendly(): String = when (this) {
    is ApiException -> when {
        isOffline -> "You're offline — showing what's saved on this phone."
        code == "maintenance" -> "The archive is closed for maintenance."
        code == "timed_out" -> "Your account is timed out for a while."
        else -> message
    }
    else -> message ?: "Something went wrong."
}
