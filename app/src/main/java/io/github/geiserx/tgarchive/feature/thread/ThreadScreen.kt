package io.github.geiserx.tgarchive.feature.thread

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.message
import io.github.geiserx.tgarchive.api.model.Chat
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.api.model.Topic
import io.github.geiserx.tgarchive.feature.thread.cells.CellContext
import io.github.geiserx.tgarchive.feature.topics.titleText
import io.github.geiserx.tgarchive.media.MediaTarget
import io.github.geiserx.tgarchive.media.Playback
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.navigation.RouteCodec
import io.github.geiserx.tgarchive.ui.shared.ErrorBanner
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme
import java.time.ZoneId
import kotlinx.coroutines.delay

/** How long messages that wait for their place leave the thread empty before it says that it loads. */
private const val PLACING_SHOWS_MS = 200L

/**
 * The shell owns the player, file handoff and viewer above this route's lazy rows.
 *
 * [onMedia] gets the tapped item and the media of every message the thread
 * has loaded, in thread order, so the viewer can swipe to its neighbours.
 * [known] and [topic] are what the list had, for the header until the thread's own answer.
 * [onSaveAs] adds Save As to document cells; null leaves it out.
 * [viewerClosed] grows each time the viewer closes, and pictures that failed then load again.
 */
@Composable
fun ThreadScreen(
    session: Session,
    route: Route.Thread,
    onOpen: (Route) -> Unit,
    onBack: (() -> Unit)?,
    onClose: () -> Unit,
    playback: Playback,
    known: Chat? = null,
    topic: Topic? = null,
    onMedia: (target: MediaTarget, loaded: List<MediaTarget>) -> Unit = { target, _ ->
        target.media.id?.let { onOpen(Route.Viewer(target.ref, target.messageId, it)) }
    },
    onSaveAs: ((MediaTarget) -> Unit)? = null,
    onUnavailable: () -> Unit = {},
    onSessionEnded: suspend (Long) -> Unit = {},
    openingDocument: MediaTarget? = null,
    onDocumentDismiss: (MediaTarget) -> Unit = {},
    videoSurface: (@Composable (MediaTarget) -> Unit)? = null,
    viewerClosed: () -> Int = { 0 },
) {
    val model = viewModel<ThreadViewModel>(key = "${session.generation}:${RouteCodec.encode(route)}") {
        ThreadViewModel(session.repository, route, topic = topic)
    }
    val state by key(model) { model.state.collectAsStateWithLifecycle() }
    // Restore before the first fetch. The first placement uses serial 1, and only a
    // subsequent jump resets the viewport. Generation can restart after process death.
    val viewport = rememberSaveable(session.generation, route, state.placement?.serial ?: 1L,
        saver = ThreadViewport.Saver) { ThreadViewport() }
    key(session.generation, route) {
        val cells = remember(session, route, playback, onMedia, onSaveAs, openingDocument, onDocumentDismiss, videoSurface) {
            CellContext(
                route.ref, session.noDownload, session.repository::source, playback,
                onMedia = { target -> onMedia(target, model.state.value.window.messages.mediaTargets(route.ref)) },
                openingDocument = openingDocument,
                onDocumentDismiss = onDocumentDismiss,
                videoSurface = videoSurface,
                onSaveAs = onSaveAs,
                emoji = { state.emoji[it] },
                viewerClosed = viewerClosed,
            )
        }
        LaunchedEffect(model) { model.open(viewport.manualTop) }
        LaunchedEffect(model, state.unavailable, state.error) {
            if (state.unavailable) onUnavailable()
            if (state.error == ApiError.SessionEnded) onSessionEnded(session.generation)
        }
        Column(
            Modifier.fillMaxSize().background(ArchiveTheme.colors.threadBackground).imePadding(),
        ) {
            ThreadHeader(state.chat ?: known.takeIf { !state.unavailable }, state.topic?.titleText(), onBack)
            val sides = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            state.error?.let {
                ErrorBanner(
                    it, onRetry = model::retry, modifier = sides,
                    message = if (it == ApiError.AccessDenied) stringResource(R.string.chat_unavailable) else it.message(),
                )
            }
            val loading = !state.unavailable && state.window.messages.isEmpty() &&
                (state.loading != null || state.placement == null && state.error == null)
            val placing = state.window.messages.isNotEmpty() && !viewport.shown
            // One sign from the request until the messages show. A jump or a turn places the
            // messages in a few frames, so there it waits, or it would flash.
            var signShows by remember { mutableStateOf(loading) }
            LaunchedEffect(loading, placing) {
                if (placing) delay(PLACING_SHOWS_MS)
                signShows = loading || placing
            }
            Box(sides.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    state.unavailable -> Unavailable(onClose)
                    state.window.messages.isNotEmpty() -> ThreadList(state, model, route.topicId, cells, viewport)
                    loading -> Unit
                    state.error == null -> Text(
                        stringResource(R.string.chat_empty), Modifier.padding(32.dp), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (loading || placing && signShows) CircularProgressIndicator(Modifier.testTag("thread.loading"))
            }
        }
    }
}

@Composable
private fun Unavailable(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        text = { Text(stringResource(R.string.chat_unavailable)) },
        confirmButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.chat_unavailable_ok)) }
        },
    )
}

@Composable
private fun ThreadList(
    state: ThreadState,
    model: ThreadViewModel,
    topic: Long?,
    cells: CellContext,
    viewport: ThreadViewport,
) {
    val placement = state.placement ?: return
    val window = state.window
    val list = rememberLazyListState()
    val rows = remember(window, cells.noDownload) { window.messages.threadRows(ZoneId.systemDefault(), cells.noDownload) }
    // Drawn by the first row, because a list index is an index into the window.
    val start = rows.rows.getOrNull(rows.host(0)).takeUnless { window.hasOlder }
    PlaceMessages(viewport, list, placement, window, rows)
    // Keep both boundaries observable. A blocked side gets another chance as soon as the other load ends.
    LaunchedEffect(list, viewport, window, rows, state.loading, state.failed) {
        if (state.loading != null || state.failed != null) return@LaunchedEffect
        snapshotFlow {
            val info = list.layoutInfo
            val visible = info.visibleItemsInfo
            when {
                !viewport.ready || info.totalItemsCount != window.messages.size -> null
                // An album at the edge shows as its last message; the ones above it take no space.
                window.hasOlder && visible.isNotEmpty() && visible.first().index <= rows.host(0) -> Load.Older
                window.hasNewer && visible.lastOrNull()?.key == window.messages.last().id -> Load.Newer
                else -> null
            }
        }.collect { edge ->
            when (edge) {
                Load.Older -> model.older()
                Load.Newer -> model.newer()
                else -> Unit
            }
        }
    }
    // Whether the newest message is off the screen. It keeps its value while the messages find their place.
    var away by remember(viewport) { mutableStateOf(false) }
    val readable = with(LocalDensity.current) { 24.dp.roundToPx() }
    LaunchedEffect(list, viewport, window, readable) {
        snapshotFlow {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            when {
                !viewport.ready || last == null || info.totalItemsCount != window.messages.size -> null
                last.index < info.totalItemsCount - 1 -> true
                // By its bubble, which ends the row: a day header above it is not the message, and
                // what stands under the system's bar cannot be read.
                else -> {
                    val end = info.viewportEndOffset - info.afterContentPadding
                    end - (last.offset + last.size - viewport.newest) < minOf(viewport.newest / 2, readable)
                }
            }
        }.collect { if (it != null) away = it }
    }
    // The messages make the room first, and take it back once the arrow is gone.
    val wanted = window.hasNewer || away
    val aside = animateDpAsState(if (wanted) RowMargin else 0.dp, tween(150), label = "aside")
    val room by remember(aside) { derivedStateOf { aside.value == RowMargin } }
    val arrow = wanted && room
    Box(Modifier.widthIn(max = ArchiveDimens.threadMaxWidth).fillMaxSize()) {
        // Messages scroll under the system's own bar; the newest one rests above it.
        val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(viewport).testTag("thread.list")
                .onGloballyPositioned { viewport.area = it }
                .alpha(if (viewport.shown) 1f else 0f),
            state = list,
            verticalArrangement = Arrangement.Bottom,
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp + bottom),
        ) {
            items(
                items = rows.rows,
                key = { it.message.id },
                contentType = { row ->
                    when {
                        row.hidden -> "hidden"
                        row.message.service -> "service"
                        row.album.isNotEmpty() -> "album"
                        else -> row.message.media?.type
                    }
                },
            ) { row ->
                MessageRow(
                    row, cells, topic, state.showsSenders, placement.anchor,
                    onAnchor = { id, tile -> viewport.picture = id to tile },
                    onCaption = { id, words -> viewport.caption = id to words },
                    first = row === start, aside = { aside.value }, jump = model::jumpTo,
                    onHeight = if (row === rows.rows.last()) ({ viewport.newest = it }) else null,
                )
            }
        }
        if (state.loading != null) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().align(
                    if (state.loading == Load.Newer) Alignment.BottomCenter else Alignment.TopCenter,
                ),
            )
        }
        if (arrow) {
            SmallFloatingActionButton(
                onClick = model::latest,
                // Inside the margin that every message leaves free at its end.
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 12.dp + bottom).size(48.dp),
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.primary,
            ) {
                Icon(painterResource(R.drawable.ic_arrow_down), stringResource(R.string.chat_jump_to_latest))
            }
        }
    }
}

/** The media of [this] messages in their order, as the viewer pages through them. */
internal fun List<Message>.mediaTargets(ref: String): List<MediaTarget> =
    mapNotNull { message -> message.media?.let { MediaTarget(ref, message.id, it) } }
