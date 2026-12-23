package dev.boozie.archive.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dev.boozie.archive.Http
import dev.boozie.archive.R
import java.util.concurrent.Executors

/**
 * The background player: ExoPlayer in a MediaSessionService, so playback
 * survives the screen going off and shows on the lock screen, in the
 * notification shade and on Bluetooth controls.
 *
 * Direct play, always. Every item is the archive's `/api/stream/:id` (or the
 * byte-identical downloaded copy), which serves the original file untouched —
 * FLAC, ALAC, WAV, AIFF at whatever depth and rate they were mastered. Nothing
 * here asks for or performs a transcode.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val http = OkHttpDataSource.Factory(Http.client)
        // DefaultDataSource adds file:// (downloads) on top of the network source.
        val dataSources = DefaultDataSource.Factory(this, http)

        // The visualizer's tap goes in front of the normal sink; see AudioTap.
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink? = super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)?.let { AudioTap.Sink(it) }
        }
            // Float output: a 24-bit decode survives intact through the audio
            // sink instead of being truncated to 16-bit, which is ExoPlayer's
            // default PCM path. A 32-bit float holds every 24-bit sample exactly.
            .setEnableAudioFloatOutput(true)
            .setEnableDecoderFallback(true)

        val player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSources))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val activity = PendingIntent.getActivity(
            this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        // Cover art on the lock screen needs the session cookie too, so the
        // artwork loader goes through the same authenticated data source.
        val bitmaps = CacheBitmapLoader(
            DataSourceBitmapLoader(MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor()), dataSources),
        )

        session = MediaSession.Builder(this, player)
            .setSessionActivity(activity)
            .setBitmapLoader(bitmaps)
            .setCallback(object : MediaSession.Callback {
                /*
                 * Items reach the session without their URI when they cross
                 * from a controller, so the URI is worked out here from the
                 * track id: the downloaded copy when there is one, otherwise
                 * the direct-play stream.
                 */
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> =
                    Futures.immediateFuture(mediaItems.map { MediaItems.resolve(it) }.toMutableList())
            })
            .build()

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_boozie) },
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
