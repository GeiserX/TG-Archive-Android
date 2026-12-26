package io.github.geiserx.tgarchive.feature.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.media.MediaPolicy
import io.github.geiserx.tgarchive.media.MediaTarget
import io.github.geiserx.tgarchive.media.SharedPlayback
import io.github.geiserx.tgarchive.media.key
import io.github.geiserx.tgarchive.media.sameItem
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.ui.navigation.LocalSessionImageLoader
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.navigation.savesData
import kotlin.coroutines.cancellation.CancellationException

object MediaViewerTags {
    const val VIEWER = "media.viewer"
    const val PAGER = "media.viewer.pager"
    const val DONE = "media.viewer.done"
    const val SHARE = "media.viewer.share"
    const val SAVE_AS = "media.viewer.saveAs"
    const val PHOTO = "media.viewer.photo"
    const val VIDEO = "media.viewer.video"
    const val STATUS = "media.viewer.status"
    const val RETRY = "media.viewer.retry"
    const val LOADING = "media.viewer.loading"
}

/**
 * The viewer for a route: finds the items the thread opened in [targets], and
 * closes when they are gone (after process death, or another session).
 * Inline playback pauses while it is open, as on iOS.
 */
@Composable
fun MediaViewerScreen(
    session: Session,
    route: Route.Viewer,
    targets: ViewerTargets,
    playback: SharedPlayback?,
    onShare: ((MediaTarget) -> Unit)?,
    onSaveAs: ((MediaTarget) -> Unit)? = null,
    onBack: () -> Unit,
) {
    val items = targets.items(route.ref, route.messageId, route.key)
    val back by rememberUpdatedState(onBack)
    // Closing forgets the items; that must not count as a second close.
    var closed by remember { mutableStateOf(false) }
    if (items == null) {
        if (!closed) LaunchedEffect(Unit) { back() }
        return
    }
    LaunchedEffect(Unit) { playback?.pause() }
    MediaViewer(
        session = session,
        items = items.all,
        selected = items.selected,
        onSelect = targets::select,
        onShare = onShare,
        onSaveAs = onSaveAs,
        onDismiss = {
            closed = true
            back()
            targets.close()
        },
    )
}

/**
 * Photos, videos, GIFs and round videos on black, one per page. A photo zooms
 * and pans, a video plays with Media3's controls, a GIF loops muted, a round
 * video plays in a circle. Done and Back close it; a tap hides the bars for an
 * immersive view. Share and Save As show only when this login may download the item.
 */
@Composable
fun MediaViewer(
    session: Session,
    items: List<MediaTarget>,
    selected: MediaTarget,
    onSelect: (MediaTarget) -> Unit,
    onShare: ((MediaTarget) -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onSaveAs: ((MediaTarget) -> Unit)? = null,
    savesData: Context.() -> Boolean = Context::savesData,
) {
    val start = items.indexOfFirst { it.sameItem(selected) }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = start) { items.size }
    var chrome by rememberSaveable { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var back by remember { mutableFloatStateOf(0f) }
    val select by rememberUpdatedState(onSelect)
    val dismiss by rememberUpdatedState(onDismiss)
    val loader = LocalSessionImageLoader.current
    val context = LocalContext.current
    // With Data Saver on, a page loads its file only once the reader has stopped on it.
    val saves = dataSaverHolds(pager.settledPage, savesData)

    LaunchedEffect(pager, items) {
        snapshotFlow { pager.settledPage }.collect { page ->
            zoomed = false
            items.getOrNull(page)?.let(select)
        }
    }

    PredictiveBackHandler { progress ->
        try {
            progress.collect { back = it.progress }
            dismiss()
        } catch (cancelled: CancellationException) {
            back = 0f
            throw cancelled
        }
    }

    HiddenSystemBars(hidden = !chrome)

    MaterialTheme(colorScheme = darkColorScheme()) {
        Box(
            modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag(MediaViewerTags.VIEWER),
        ) {
            HorizontalPager(
                state = pager,
                userScrollEnabled = !zoomed && items.size > 1,
                key = { page -> items[page].let { "${it.ref}/${it.messageId}/${it.key}" } },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(MediaViewerTags.PAGER)
                    .graphicsLayer {
                        val scale = 1f - 0.1f * back
                        scaleX = scale
                        scaleY = scale
                        alpha = 1f - 0.3f * back
                    },
            ) { page ->
                val target = items[page]
                val active = pager.settledPage == page
                // A page asks again as it appears: that can be sooner than the news of another network.
                val waits = !active && (saves || remember { context.savesData() })
                if (waits) WaitingPage(session, target, loader) else when (target.media.type) {
                    "video", "animation" ->
                        VideoPage(session, target, active, onChrome = { chrome = it }, onTap = { chrome = !chrome })
                    "video_note" ->
                        RoundVideoPage(session, target, active, onChrome = { chrome = it }, onTap = { chrome = !chrome })
                    else -> PhotoPage(
                        session = session,
                        target = target,
                        loader = loader,
                        onZoomChange = { if (active) zoomed = it },
                        onTap = { chrome = !chrome },
                    )
                }
            }

            AnimatedVisibility(visible = chrome, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                val current = items.getOrNull(pager.currentPage)
                val canDownload = current != null && MediaPolicy.canDownload(session, current.media)
                TopBar(
                    canShare = onShare != null && canDownload,
                    canSave = onSaveAs != null && canDownload,
                    onDone = dismiss,
                    onShare = { current?.let { onShare?.invoke(it) } },
                    onSaveAs = { current?.let { onSaveAs?.invoke(it) } },
                )
            }
        }
    }
}

/**
 * Whether Data Saver holds the app back now. It follows the network, the setting and the return to the app,
 * so a page that loads ahead stops when that starts to cost data. A new [page] asks again too.
 */
@Composable
private fun dataSaverHolds(page: Int, savesData: Context.() -> Boolean): Boolean {
    val context = LocalContext.current
    val check by rememberUpdatedState(savesData)
    var holds by remember(context) { mutableStateOf(context.savesData()) }
    LaunchedEffect(context, page) { holds = context.check() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { holds = context.check() }
    DisposableEffect(context) {
        val network = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                holds = context.check()
            }
        }
        val setting = object : BroadcastReceiver() {
            override fun onReceive(received: Context, intent: Intent) {
                holds = context.check()
            }
        }
        val follows = try {
            network?.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
            network != null
        } catch (_: RuntimeException) {
            // The system allows an app only so many callbacks. A new page and the return to the app still ask.
            false
        }
        ContextCompat.registerReceiver(
            context, setting, IntentFilter(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            if (follows) network?.unregisterNetworkCallback(callback)
            context.unregisterReceiver(setting)
        }
    }
    return holds
}

@Composable
private fun TopBar(
    canShare: Boolean,
    canSave: Boolean,
    onDone: () -> Unit,
    onShare: () -> Unit,
    onSaveAs: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.6f))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
    ) {
        TextButton(onClick = onDone, modifier = Modifier.testTag(MediaViewerTags.DONE)) {
            Text(stringResource(R.string.media_viewer_done), color = Color.White)
        }
        Spacer(Modifier.weight(1f))
        if (canSave) {
            IconButton(onClick = onSaveAs, modifier = Modifier.testTag(MediaViewerTags.SAVE_AS)) {
                Icon(
                    painter = painterResource(R.drawable.ic_media_save),
                    contentDescription = stringResource(R.string.media_save_as),
                    tint = Color.White,
                )
            }
        }
        if (canShare) {
            IconButton(onClick = onShare, modifier = Modifier.testTag(MediaViewerTags.SHARE)) {
                Icon(
                    painter = painterResource(R.drawable.ic_media_share),
                    contentDescription = stringResource(R.string.media_viewer_share),
                    tint = Color.White,
                )
            }
        }
    }
}

/** The status of an item that cannot show: downloads off, no file, or a failed load, which [onRetry] tries again unless it still [waits]. */
@Composable
internal fun MediaStatus(text: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null, waits: Boolean = false) {
    Column(
        modifier.fillMaxSize(), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .background(Color.White.copy(alpha = 0.12f), MaterialTheme.shapes.medium)
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag(MediaViewerTags.STATUS),
        )
        if (onRetry != null) FilledTonalButton(onRetry, Modifier.heightIn(min = 48.dp).testTag(MediaViewerTags.RETRY), enabled = !waits) {
            Text(stringResource(R.string.banner_retry))
        }
    }
}

/** Why [target] cannot load before any request, in the words its cell in the thread uses. */
@Composable
internal fun unavailableText(session: Session, target: MediaTarget): String =
    stringResource(
        when (MediaPolicy.unavailable(session.noDownload, target.media)) {
            MediaPolicy.Unavailable.DOWNLOADS_OFF -> R.string.media_downloads_off
            MediaPolicy.Unavailable.TOO_LARGE -> R.string.chat_media_too_large
            MediaPolicy.Unavailable.FILTERED -> R.string.chat_media_filtered
            MediaPolicy.Unavailable.NOT_DOWNLOADED, null -> R.string.media_missing
        },
    )
