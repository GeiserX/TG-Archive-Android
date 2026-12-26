package io.github.geiserx.tgarchive.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.feature.about.AboutScreen
import io.github.geiserx.tgarchive.feature.chats.ChatList as ChatListScreen
import io.github.geiserx.tgarchive.feature.media.MediaViewerScreen
import io.github.geiserx.tgarchive.feature.media.ViewerTargets
import io.github.geiserx.tgarchive.feature.media.ViewerTargets.Companion.isViewable
import io.github.geiserx.tgarchive.feature.search.SearchScreen
import io.github.geiserx.tgarchive.feature.settings.SettingsScreen
import io.github.geiserx.tgarchive.feature.thread.ThreadScreen
import io.github.geiserx.tgarchive.feature.topics.Topics as TopicsScreen
import io.github.geiserx.tgarchive.media.FileNotice
import io.github.geiserx.tgarchive.media.MediaFiles
import io.github.geiserx.tgarchive.media.PlaybackVideoSurface
import io.github.geiserx.tgarchive.media.SharedPlayback
import io.github.geiserx.tgarchive.media.StopPlaybackOnLeave
import io.github.geiserx.tgarchive.media.key
import io.github.geiserx.tgarchive.media.rememberMediaFileActions
import io.github.geiserx.tgarchive.media.text
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.session.SessionActions
import io.github.geiserx.tgarchive.ui.shared.ErrorBanner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Test tags of the wiring around the screens. */
object AppScreensTags {
    /** The banner that reports a failed Open, Share or Save As, or a file saved. */
    const val FILE_FAILURE = "app.fileFailure"
}

// How long a file notice stays, as Android's own snackbars. An accessibility service can ask for longer.
private const val SAVED_MS = 4_000L
private const val FAILURE_MS = 10_000L

/**
 * The real screens of every lane, wired to the app's shared objects: the
 * session actions, the one inline [playback] and the staged [files].
 *
 * Things that live above one screen live here:
 * - one [ViewerTargets] per session, which the thread fills before it opens
 *   the viewer and the viewer reads back;
 * - one [KnownChats] per session, which the lists fill and the thread's header reads;
 * - [chatsChanged], bumped when a thread or a forum finds its chat gone (404), so the
 *   chat lists load again instead of showing a chat that no longer exists.
 */
@Stable
class AppScreens(
    private val actions: SessionActions,
    private val playback: SharedPlayback,
    private val files: MediaFiles,
) : ShellScreens {
    private val changed = MutableStateFlow(0L)

    /** Grows by one each time a chat turned out to be gone. */
    val chatsChanged: StateFlow<Long> = changed.asStateFlow()

    private class Kept(val generation: Long, val targets: ViewerTargets = ViewerTargets(), val known: KnownChats = KnownChats()) {
        /** Grows each time the reader is on another tab than Chats. */
        var leftChats = 0
    }
    private var kept: Kept? = null

    /** What the screens of [session] share. A new session starts with nothing. */
    private fun kept(session: Session): Kept =
        kept?.takeIf { it.generation == session.generation } ?: Kept(session.generation).also { kept = it }

    /** The viewer items of [session]. */
    fun viewerTargets(session: Session): ViewerTargets = kept(session).targets

    /**
     * Drops the viewer items and known chats of any session but [generation] (null: none is
     * active), so an ended session's media rows do not stay in memory. A
     * rotation keeps the same session, so it keeps them.
     */
    fun keepViewerTargetsOf(generation: Long?) {
        if (kept?.generation != generation) kept = null
    }

    override fun onTab(session: Session, tab: ShellTab) {
        if (tab != ShellTab.CHATS) kept(session).leftChats++
    }

    @Composable
    override fun ChatList(
        session: Session,
        archived: Boolean,
        selected: Route.Thread?,
        onOpen: (Route) -> Unit,
        onBack: (() -> Unit)?,
    ) {
        val changes by chatsChanged.collectAsStateWithLifecycle()
        val kept = kept(session)
        ChatListScreen(
            session, archived, selected, onOpen, onBack, refreshKey = changes, onChat = kept.known::add, left = kept.leftChats,
        )
    }

    @Composable
    override fun Topics(
        session: Session,
        ref: String,
        selected: Route.Thread?,
        onOpen: (Route) -> Unit,
        onBack: () -> Unit,
    ) {
        val known = kept(session).known
        TopicsScreen(
            session, ref, selected, onOpen, onBack,
            // A forum that went away (404) is gone from the chat list too.
            onUnavailable = { changed.value += 1 },
            known = known[ref],
            onTopic = { chat, topic ->
                chat?.let(known::add)
                known.add(ref, topic)
            },
        )
    }

    @Composable
    override fun Thread(
        session: Session,
        route: Route.Thread,
        onOpen: (Route) -> Unit,
        onBack: (() -> Unit)?,
        onClose: () -> Unit,
    ) {
        val fileActions = rememberMediaFileActions(session, files)
        val targets = viewerTargets(session)
        StopPlaybackOnLeave(playback)
        ThreadScreen(
            session = session,
            route = route,
            onOpen = onOpen,
            onBack = onBack,
            onClose = onClose,
            playback = playback,
            known = kept(session).known[route.ref],
            topic = kept(session).known.topic(route.ref, route.topicId),
            onMedia = { target, loaded ->
                val key = target.key
                if (target.isViewable() && key != null) {
                    playback.pause()
                    targets.open(target, loaded)
                    onOpen(Route.Viewer(target.ref, target.messageId, key))
                } else {
                    fileActions.open(target)
                }
            },
            onSaveAs = fileActions::saveAs,
            onUnavailable = { changed.value += 1 },
            onSessionEnded = actions::sessionEnded,
            openingDocument = fileActions.busy,
            // The cell that was staging left the screen: stop, as iOS does on disappear.
            onDocumentDismiss = { fileActions.cancel() },
            videoSurface = { target ->
                PlaybackVideoSurface(playback, target, Modifier.fillMaxSize())
            },
            viewerClosed = { targets.closed },
        )
    }

    @Composable
    override fun Viewer(session: Session, route: Route.Viewer, onBack: () -> Unit) {
        val fileActions = rememberMediaFileActions(session, files)
        MediaViewerScreen(
            session = session,
            route = route,
            targets = viewerTargets(session),
            playback = playback,
            onShare = fileActions::share,
            onBack = onBack,
            onSaveAs = fileActions::saveAs,
        )
    }

    @Composable
    override fun Search(session: Session, selected: Route.Thread?, onOpen: (Route) -> Unit) =
        SearchScreen(session, selected, onOpen, onHit = { kept(session).known.add(it.chat) })

    @Composable
    override fun Settings(session: Session, onOpen: (Route) -> Unit) =
        SettingsScreen(session, actions, onOpen)

    @Composable
    override fun About(session: Session, onBack: () -> Unit) = AboutScreen(onBack)

    /**
     * A failed Open, Share or Save As of this session, or the file it saved,
     * on whichever screen is open. It lies over that screen, so it goes when
     * the reader leaves it, and by itself after a while.
     */
    @Composable
    override fun Overlay(session: Session, screen: Any) {
        val notice = files.notice(session.generation) ?: return
        val accessibility = LocalAccessibilityManager.current
        LaunchedEffect(notice, screen) {
            val now = withFrameMillis { it }
            val shown = notice.shown ?: FileNotice.Shown(screen, now).also { notice.shown = it }
            if (shown.screen == screen) {
                val time = if (notice.failure == null) SAVED_MS else FAILURE_MS
                val wait = accessibility?.calculateRecommendedTimeoutMillis(time, containsIcons = true, containsText = true, containsControls = true) ?: time
                // A rotation starts this again, but not the time.
                delay(wait - (now - shown.since))
            }
            files.dismiss(session.generation, notice)
        }
        Box(Modifier.fillMaxSize()) {
            ErrorBanner(
                message = notice.failure?.text() ?: notice.saved?.let { stringResource(R.string.media_saved, it) }
                    ?: stringResource(R.string.media_saved_unnamed),
                good = notice.failure == null,
                onDismiss = files::dismissFailure,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // Above the keyboard too, as on Search while typing.
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    .testTag(AppScreensTags.FILE_FAILURE),
            )
        }
    }
}
