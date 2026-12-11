package dev.boozie.archive

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dev.boozie.archive.data.Core
import dev.boozie.archive.data.Prefs
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Whether any of the app's screens is showing; background polling waits otherwise. */
object AppVisibility {
    @Volatile var foreground: Boolean = false
}

class BoozieApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        dev.boozie.archive.data.CrashLog.init(this)
        Prefs.init(this)
        Core.init(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { AppVisibility.foreground = true }
            override fun onStop(owner: LifecycleOwner) { AppVisibility.foreground = false }
        })
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(Http.client)
        .components {
            if (android.os.Build.VERSION.SDK_INT >= 28) add(coil.decode.ImageDecoderDecoder.Factory()) else add(coil.decode.GifDecoder.Factory())
        }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.2).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("covers")).maxSizeBytes(250L * 1024 * 1024).build() }
        // Covers are content-addressed on the server and cached long; respect that.
        .respectCacheHeaders(false)
        .crossfade(true)
        .build()
}

/**
 * The OkHttp client for what Kotlin fetches itself: the audio stream in
 * ExoPlayer and cover art. It carries the session cookie the Rust core holds,
 * but only to the archive itself — never to another host.
 */
object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            // Long reads are normal mid-stream (ExoPlayer buffers ahead, then idles).
            .readTimeout(60, TimeUnit.SECONDS)
            .addInterceptor(Interceptor { chain ->
                val request = chain.request()
                val server = runCatching { Core.native.server() }.getOrNull()
                val sameHost = server != null && request.url.toString().startsWith(server)
                val cookie = if (sameHost) runCatching { Core.native.cookieHeader() }.getOrNull() else null
                val builder = request.newBuilder()
                    .header("User-Agent", "BoozieArchiveAndroid/${BuildConfig.VERSION_NAME}")
                if (cookie != null) builder.header("Cookie", cookie)
                if (sameHost) builder.header("X-Requested-With", "boozie-archive")
                chain.proceed(builder.build())
            })
            .build()
    }
}
