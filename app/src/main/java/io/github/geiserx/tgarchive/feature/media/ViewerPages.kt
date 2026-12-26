package io.github.geiserx.tgarchive.feature.media

import android.os.Build
import android.os.SystemClock
import android.view.View
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.network.HttpException
import coil3.request.ImageRequest
import coil3.size.Precision
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.media.MediaDataSources
import io.github.geiserx.tgarchive.media.MediaPolicy
import io.github.geiserx.tgarchive.media.MediaTarget
import io.github.geiserx.tgarchive.media.PlaybackFailure
import io.github.geiserx.tgarchive.media.PlaybackStatus
import io.github.geiserx.tgarchive.media.formatPlaybackTime
import io.github.geiserx.tgarchive.session.Session
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** The largest side a photo decodes to in the viewer (docs/DESIGN.md "Cells and playback"). */
const val VIEWER_MAX_PIXELS = 4096

/** What Coil loads for a media source: the archive URL, or a bundled demo file. */
internal fun MediaSource.imageModel(): Any? = when (this) {
    is MediaSource.Remote -> url.toString()
    is MediaSource.Asset -> "file:///android_asset/" + path.trimStart('/')
    MediaSource.Missing -> null
}

/** The original photo, decoded to at most 4096 px, over its thumbnail while it loads. */
@Composable
internal fun PhotoPage(
    session: Session,
    target: MediaTarget,
    loader: ImageLoader?,
    onZoomChange: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    val original = remember(session, target) { MediaPolicy.original(session, target) }
    val model = original.imageModel()
    if (loader == null || model == null) {
        MediaStatus(unavailableText(session, target), Modifier.clickable(onClick = onTap))
        return
    }
    val context = LocalContext.current
    val request = remember(model) {
        ImageRequest.Builder(context).data(model).size(VIEWER_MAX_PIXELS).precision(Precision.INEXACT).build()
    }
    val painter = rememberAsyncImagePainter(request, loader)
    val state by painter.state.collectAsState()
    val label = stringResource(R.string.preview_kind_photo)
    when (val now = state) {
        is AsyncImagePainter.State.Success ->
            ZoomableImage(painter = painter, contentDescription = label, onZoomChange = onZoomChange, onTap = onTap)
        is AsyncImagePainter.State.Error -> Box(Modifier.fillMaxSize().clickable(onClick = onTap)) {
            Thumbnail(session, target, loader)
            MediaStatus(failureText(now.result.throwable))
        }
        else -> Box(Modifier.fillMaxSize().clickable(onClick = onTap)) {
            Thumbnail(session, target, loader)
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).testTag(MediaViewerTags.LOADING),
            )
        }
    }
}

/** A page that has not asked for its file yet. */
@Composable
internal fun WaitingPage(session: Session, target: MediaTarget, loader: ImageLoader?) {
    if (loader != null) Thumbnail(session, target, loader)
}

@Composable
private fun Thumbnail(session: Session, target: MediaTarget, loader: ImageLoader) {
    val model = remember(session, target) { MediaPolicy.thumbnail(session, target).imageModel() } ?: return
    AsyncImage(
        model = model,
        imageLoader = loader,
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
    )
}

/** A failed load as the user reads it: downloads off (403), no file (404), or could not load. */
@Composable
internal fun failureText(error: Throwable?): String = failureText((error as? HttpException)?.response?.code)

@Composable
private fun failureText(code: Int?): String = when (code) {
    403 -> stringResource(R.string.media_downloads_off)
    404 -> stringResource(R.string.chat_file_missing)
    else -> stringResource(R.string.media_failed)
}

/**
 * One ExoPlayer for one page, on the session's client. It plays only while its
 * page is the settled one, keeps its place and its play state through a
 * rotation, pauses when the app goes to the background, and is released when
 * the page goes. It is not the inline [io.github.geiserx.tgarchive.media.SharedPlayback]
 * player, so it watches the lifecycle itself.
 */
@OptIn(UnstableApi::class)
@Composable
private fun rememberPagePlayer(
    session: Session,
    target: MediaTarget,
    active: Boolean,
    loop: Boolean,
    onFailure: (PlaybackFailure) -> Unit,
): Player? {
    val source = remember(session, target) { MediaPolicy.original(session, target) }
    val uri = MediaDataSources.uri(source) ?: return null
    val context = LocalContext.current
    var position by rememberSaveable(target.media.id) { mutableLongStateOf(0L) }
    var wantPlay by rememberSaveable(target.media.id) { mutableStateOf(true) }
    val failed by rememberUpdatedState(onFailure)
    val player = remember(session, target) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(MediaDataSources.sources(context, MediaPolicy.client(session)))
            .build()
            .apply {
                // A GIF loops without sound and leaves other apps' audio alone.
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                    !loop,
                )
                volume = if (loop) 0f else 1f
                repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                setMediaItem(MediaItem.fromUri(uri), position)
                prepare()
            }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = failed(MediaDataSources.failure(error))
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalActivity.current
    DisposableEffect(player, lifecycle) {
        // Home, the lock screen or another app on top: stop the sound and stay
        // paused on return. A rotation also stops the activity; it keeps playing.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && activity?.isChangingConfigurations != true) {
                wantPlay = false
                player.playWhenReady = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(player, active) {
        player.playWhenReady = active && wantPlay
        // Saved state is written before the activity is destroyed, so keep it current while it plays.
        while (isActive && active) {
            position = player.currentPosition
            wantPlay = player.playWhenReady
            delay(250)
        }
    }
    return player
}

/**
 * A page that cannot play shows the bars once it settles, so Done is on screen
 * even when the reader hid them on the page before. Its status also takes a
 * tap, like a photo's.
 */
@Composable
private fun ShowBarsWhenUnplayable(active: Boolean, unplayable: Boolean, onChrome: (Boolean) -> Unit) {
    val chrome by rememberUpdatedState(onChrome)
    LaunchedEffect(active, unplayable) { if (active && unplayable) chrome(true) }
}

/**
 * A video with Media3's controls, or a GIF looping muted. A tap shows or hides
 * the controls and the bars; on a video that cannot play, [onTap] toggles the bars.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoPage(
    session: Session,
    target: MediaTarget,
    active: Boolean,
    onChrome: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    val loop = target.media.type == "animation"
    var failure by remember(target) { mutableStateOf<PlaybackFailure?>(null) }
    val player = rememberPagePlayer(session, target, active, loop) { failure = it }
    val label = stringResource(if (loop) R.string.preview_kind_animation else R.string.preview_kind_video)
    val chrome by rememberUpdatedState(onChrome)
    val bars = ViewerBars
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    ShowBarsWhenUnplayable(active, player == null || failure != null, onChrome)
    val problem = failure
    when {
        player == null -> MediaStatus(unavailableText(session, target), Modifier.clickable(onClick = onTap))
        problem != null -> PlaybackProblem(problem, onTap) { failure = null; player.prepare() }
        else -> AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    useController = !loop
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        chrome(visibility == View.VISIBLE)
                    })
                    if (loop) setOnClickListener { chrome(true) }
                }
            },
            update = { view ->
                view.player = player
                // The controls stay clear of Android's own buttons; the picture still fills the screen.
                view.findViewById<View>(androidx.media3.ui.R.id.exo_controller)?.setPadding(
                    bars.getLeft(density, direction), 0, bars.getRight(density, direction), bars.getBottom(density),
                )
            },
            onRelease = { view ->
                // Its controls still hide after a while, and would take Done with them.
                view.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
                view.player = null
            },
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = label }
                .testTag(MediaViewerTags.VIDEO),
        )
    }
}

/**
 * A round video message: a circle that plays with sound, a tap to pause or
 * play, and its time and progress under it.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun RoundVideoPage(
    session: Session,
    target: MediaTarget,
    active: Boolean,
    onChrome: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    var failure by remember(target) { mutableStateOf<PlaybackFailure?>(null) }
    val player = rememberPagePlayer(session, target, active, loop = false) { failure = it }
    ShowBarsWhenUnplayable(active, player == null || failure != null, onChrome)
    if (player == null) return MediaStatus(unavailableText(session, target), Modifier.clickable(onClick = onTap))
    failure?.let { return PlaybackProblem(it, onTap) { failure = null; player.prepare() } }
    var elapsed by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    LaunchedEffect(player) {
        while (isActive) {
            elapsed = player.currentPosition
            duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0
            playing = player.isPlaying
            // At the end, back to the start and paused, like inline playback.
            if (player.playbackState == Player.STATE_ENDED) {
                player.pause()
                player.seekTo(0)
            }
            delay(200)
        }
    }
    val label = stringResource(R.string.preview_kind_video_note)
    val action = stringResource(if (playing) R.string.chat_pause else R.string.chat_play)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize().clickable(onClick = onTap).windowInsetsPadding(ViewerBars).padding(24.dp),
    ) {
        Box(
            modifier = Modifier
                // Smaller in a low window, so the time and the progress under it stay on the screen.
                .weight(1f, fill = false)
                .widthIn(max = 480.dp)
                .aspectRatio(1f)
                .clip(CircleShape)
                .clickable(onClickLabel = action) { if (player.isPlaying) player.pause() else player.play() }
                .semantics { contentDescription = label }
                .testTag(MediaViewerTags.VIDEO),
        ) {
            PlayerSurface(player = player, modifier = Modifier.fillMaxSize(), surfaceType = SURFACE_TYPE_TEXTURE_VIEW)
        }
        LinearProgressIndicator(
            progress = { if (duration > 0) (elapsed.toFloat() / duration).coerceIn(0f, 1f) else 0f },
            color = Color.White,
            trackColor = Color.White.copy(alpha = 0.25f),
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(top = 16.dp),
        )
        Text(
            text = listOfNotNull(formatPlaybackTime(elapsed), formatPlaybackTime(duration.takeIf { it > 0 }))
                .joinToString(" / "),
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** Says why a video does not play. Its Retry, where one can work, waits for the end of the pause the server asked for. */
@Composable
private fun PlaybackProblem(failure: PlaybackFailure, onTap: () -> Unit, onRetry: () -> Unit) {
    fun left() = failure.nextTry - SystemClock.elapsedRealtime()
    var waits by remember(failure) { mutableStateOf(left() > 0) }
    LaunchedEffect(failure) {
        while (left() > 0) delay(left())
        waits = false
    }
    MediaStatus(
        if (failure.status == PlaybackStatus.UNSUPPORTED) stringResource(R.string.chat_audio_unsupported) else failureText(failure.code),
        Modifier.clickable(onClick = onTap), onRetry.takeIf { failure.canRetry }, waits,
    )
}

/** Where the system draws its bars and the camera, also while the bars are hidden, so nothing moves when they return. */
@kotlin.OptIn(ExperimentalLayoutApi::class)
private val ViewerBars: WindowInsets
    @Composable get() = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)

/** Hides the status and navigation bars while [hidden]; a swipe from the edge shows them for a moment. */
@Suppress("DEPRECATION") // navigationBarColor, set only where Android still uses it.
@Composable
internal fun HiddenSystemBars(hidden: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    DisposableEffect(window, hidden) {
        val controller = WindowCompat.getInsetsController(window, view)
        val lightStatus = controller.isAppearanceLightStatusBars
        val lightNavigation = controller.isAppearanceLightNavigationBars
        val navigationColor = window.navigationBarColor
        // Android 9 and earlier draw a pale band under the buttons of a light screen. Dark, not transparent:
        // Android 8 does not draw the band again after a transparent one.
        val band = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
        if (band) window.navigationBarColor = Color.Black.copy(alpha = 0.5f).toArgb()
        // White bar icons on the black viewer.
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = lightStatus
            controller.isAppearanceLightNavigationBars = lightNavigation
            if (band) window.navigationBarColor = navigationColor
        }
    }
}
