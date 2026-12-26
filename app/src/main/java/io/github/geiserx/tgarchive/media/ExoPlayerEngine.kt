package io.github.geiserx.tgarchive.media

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.retryAfter
import io.github.geiserx.tgarchive.session.Session
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

/**
 * One ExoPlayer on the session's own OkHttp client. Media3 keeps no byte cache
 * of its own: ranges go through the client, which keeps partial responses out
 * of its cache (docs/DESIGN.md "One transport").
 */
@OptIn(UnstableApi::class)
class ExoPlayerEngine(context: Context, client: OkHttpClient?) : PlayerEngine {
    private val exo: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(MediaDataSources.sources(context, client))
        .setHandleAudioBecomingNoisy(true)
        .build()
    private var events: PlayerEngine.Events? = null
    private var announced = false

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> if (!announced) {
                    announced = true
                    events?.ready(exo.duration.takeIf { it != C.TIME_UNSET && it > 0 })
                }
                Player.STATE_ENDED -> events?.ended()
                else -> Unit
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                events?.pausedBySystem()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            events?.failed(PlaybackErrors.status(error.errorCode))
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (PlaybackErrors.unplayable(tracks)) events?.failed(PlaybackStatus.UNSUPPORTED)
        }
    }

    init {
        exo.addListener(listener)
    }

    override val player: Player get() = exo
    override val positionMs: Long get() = exo.currentPosition

    override fun load(source: MediaSource, events: PlayerEngine.Events, loop: Boolean, muted: Boolean) {
        this.events = events
        announced = false
        val uri = MediaDataSources.uri(source)
        if (uri == null) {
            exo.clearMediaItems()
            events.failed(PlaybackStatus.FAILED)
            return
        }
        // A muted loop (a GIF) must not take audio focus from another app.
        exo.setAudioAttributes(attributes, !muted)
        exo.volume = if (muted) 0f else 1f
        exo.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
    }

    override fun play() = exo.play()
    override fun pause() = exo.pause()
    override fun rewind() = exo.seekTo(0)

    override fun release() {
        events = null
        exo.removeListener(listener)
        exo.release()
    }

    companion object {
        private val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        /**
         * The app's inline playback: one engine per session, on that session's
         * client. Its ticker runs on the main thread, where ExoPlayer lives.
         */
        fun playback(context: Context): SharedPlayback {
            val app = context.applicationContext
            val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            return SharedPlayback(main, { session: Session -> ExoPlayerEngine(app, MediaPolicy.client(session)) })
        }
    }
}

/** How Media3 reaches a [MediaSource]. */
@OptIn(UnstableApi::class)
object MediaDataSources {
    /** Archive files through [client]; bundled demo files from the assets. No client means no network at all. */
    fun factory(context: Context, client: OkHttpClient?): DataSource.Factory =
        DefaultDataSource.Factory(context, client?.let { OkHttpDataSource.Factory(it) } ?: OfflineDataSource.Factory)

    /** What a player loads from: [factory], with the retries of [ServerPause]. */
    fun sources(context: Context, client: OkHttpClient?): DefaultMediaSourceFactory =
        DefaultMediaSourceFactory(factory(context, client)).setLoadErrorHandlingPolicy(ServerPause)

    /**
     * Media3 asks again by itself, up to three times within seconds. A server that asked for a pause gets it first,
     * and a pause longer than [LONGEST_MS] ends the load: then only the reader starts it again.
     */
    private object ServerPause : DefaultLoadErrorHandlingPolicy() {
        private const val LONGEST_MS = 5_000L

        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val usual = super.getRetryDelayMsFor(loadErrorInfo)
            val refusal = loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException ?: return usual
            val pause = asked(refusal) ?: return usual
            return if (usual == C.TIME_UNSET || pause > LONGEST_MS) C.TIME_UNSET else maxOf(usual, pause)
        }

        /** How many milliseconds the server asked to wait. */
        fun asked(refusal: HttpDataSource.InvalidResponseCodeException): Long? =
            retryAfter(refusal.headerFields.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value?.firstOrNull())
    }

    /** Why a player of these [sources] stopped. */
    fun failure(error: PlaybackException): PlaybackFailure {
        val refusal = generateSequence<Throwable>(error) { it.cause }.take(8)
            .firstNotNullOfOrNull { it as? HttpDataSource.InvalidResponseCodeException }
        return PlaybackFailure(
            PlaybackErrors.status(error.errorCode), refusal?.responseCode,
            SystemClock.elapsedRealtime() + (refusal?.let(ServerPause::asked) ?: 0),
        )
    }

    fun uri(source: MediaSource): Uri? = when (source) {
        is MediaSource.Remote -> source.url.toString().toUri()
        is MediaSource.Asset -> ("asset:///" + source.path.trimStart('/')).toUri()
        MediaSource.Missing -> null
    }

    /** Refuses every network read, for the demo, which must never construct a network client. */
    private class OfflineDataSource : DataSource {
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long = throw IOException("No network in this session")
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = throw IOException("Not open")
        override fun getUri(): Uri? = null
        override fun close() = Unit

        object Factory : DataSource.Factory {
            override fun createDataSource(): DataSource = OfflineDataSource()
        }
    }
}

/**
 * A video that stopped: the HTTP [code] when the server refused it, and [nextTry], when the server takes
 * another try, on `SystemClock.elapsedRealtime()`.
 */
data class PlaybackFailure(val status: PlaybackStatus, val code: Int?, val nextTry: Long) {
    /** The same file can still play later: not when this device cannot, the server refuses it (403) or has none (404). */
    val canRetry: Boolean get() = status == PlaybackStatus.FAILED && code != 403 && code != 404
}

/** How a Media3 failure reads to the user, like iOS `PlayerFactory.readiness(for:)`. */
object PlaybackErrors {
    private val unsupported = setOf(
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    )

    /** The device cannot read or decode the file, or it did not load (offline, refused, server error). */
    fun status(errorCode: Int): PlaybackStatus =
        if (errorCode in unsupported) PlaybackStatus.UNSUPPORTED else PlaybackStatus.FAILED

    /** The file loaded but this device has no decoder for any of its tracks. */
    fun unplayable(tracks: Tracks): Boolean =
        tracks.groups.isNotEmpty() && tracks.groups.none { it.isSupported }
}
