package io.github.geiserx.tgarchive.ui.navigation

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import io.github.geiserx.tgarchive.PendingShareLink
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.RETRY_SHOWS_MS
import io.github.geiserx.tgarchive.api.message
import io.github.geiserx.tgarchive.feature.connect.ConnectScreen
import io.github.geiserx.tgarchive.feature.settings.SettingsViewModel
import io.github.geiserx.tgarchive.feature.signin.SignInScreen
import io.github.geiserx.tgarchive.session.Phase
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.session.SessionStore
import io.github.geiserx.tgarchive.ui.shared.ErrorBanner
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Test tags of the root phases. */
object RootTags {
    const val RESTORING = "root.restoring"
    const val CONNECT = "root.connect"
    const val SIGN_IN = "root.signin"
    const val READY = "root.ready"

    /** The session ended but its saved login is still on the device. */
    const val CLEAR_FAILED = "root.clearFailed"
    const val CLEAR_RETRY = "root.clearFailed.retry"

    /** What a share from another app needs before it opens. */
    const val SHARE_LINK = "root.shareLink"

    /** The storage warning above Connect and Sign In. */
    const val CONNECTION_BANNER = "root.connectionBanner"
}

/**
 * Picks the screen for the session phase: a spinner while the saved session
 * restores, Connect, Sign In, or the signed-in shell. The phases live outside
 * the shell's navigation, so Back inside the archive can never return to a
 * sign-in form, and a new session replaces the whole shell: nothing a screen
 * remembered carries over (iOS RootView).
 *
 * @param pending a share link that arrived from another app. Sign In takes one
 *   for its server, Connect any other. It never replaces a signed-in session:
 *   the reader hears what to do, and it waits.
 * @param imageLoaderFor builds the image loader of a session (lane D), or null.
 *
 * A warning from restore (the saved login could not be read or deleted) shows
 * above Connect and Sign In too. In the shell, a check of the restored login
 * that failed runs again each time the app comes to the foreground, so it
 * stays retryable after the banner is dismissed.
 */
@Composable
fun AppRoot(
    store: SessionStore,
    screens: ShellScreens,
    modifier: Modifier = Modifier,
    pending: PendingShareLink = remember { PendingShareLink() },
    imageLoaderFor: (Session) -> ImageLoader? = { null },
) {
    val phase by store.phase.collectAsStateWithLifecycle()
    val problem by store.connectionProblem.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(store) { store.restore() }
    var retrying by remember { mutableStateOf(false) }
    fun retry(action: suspend () -> Unit) {
        if (retrying) return
        retrying = true
        scope.launch {
            try {
                // Long enough to be seen, also when it fails at once.
                coroutineScope {
                    launch { delay(RETRY_SHOWS_MS) }
                    action()
                }
            } finally {
                retrying = false
            }
        }
    }
    val retryProblem = { retry { store.retryConnectionProblem() } }
    // No login is open on a form, so only the deletion of pictures that stayed can run again there.
    val retryOnForm = retryProblem.takeIf { problem == ApiError.CacheKept }
    ShareLinkNotice(pending, (phase as? Phase.Ready)?.session)
    HideFromRecents(phase is Phase.Connect || phase is Phase.SignIn)

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (val current = phase) {
            Phase.Restoring, Phase.Leaving -> Box(Modifier.fillMaxSize().testTag(RootTags.RESTORING)) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
            Phase.Connect -> WithWarning(problem, store::dismissConnectionProblem, retryOnForm, retrying) {
                Box(Modifier.fillMaxSize().testTag(RootTags.CONNECT)) {
                    ConnectScreen(store, incomingLink = pending.link, onLinkConsumed = pending::consume)
                }
            }
            is Phase.SignIn -> WithWarning(problem, store::dismissConnectionProblem, retryOnForm, retrying) {
                Box(Modifier.fillMaxSize().testTag(RootTags.SIGN_IN)) {
                    SignInScreen(store, current, incomingLink = pending.link, onLinkConsumed = pending::consume)
                }
            }
            is Phase.ClearFailed -> ClearFailed(retrying) { retry { store.signOut() } }
            is Phase.Ready -> {
                // Keyed by login, not generation: a login restored after process
                // death finds its saved place again (rememberLoginKey).
                val loginKey = rememberLoginKey(current.session)
                LifecycleEventEffect(Lifecycle.Event.ON_START) {
                    scope.launch { store.retryPendingVerification() }
                }
                key(loginKey) {
                    val session = current.session
                    Box(Modifier.fillMaxSize().testTag(RootTags.READY)) {
                        ArchiveShell(
                            session = session,
                            loginKey = loginKey,
                            screens = screens,
                            imageLoader = imageLoaderFor(session),
                            connectionProblem = problem,
                            onDismissConnectionProblem = store::dismissConnectionProblem,
                            onRetryConnectionProblem = retryProblem,
                            retryingConnectionProblem = retrying,
                            onExitDemo = { scope.launch { store.signOut() } },
                        )
                    }
                }
            }
        }
    }
}

/** Keeps the picture of a form out of the list of recent apps: a share link in it opens the archive. */
@Composable
private fun HideFromRecents(hidden: Boolean) {
    val activity = LocalActivity.current ?: return
    // Set both ways: the system remembers it for the task, also after it ended the app behind a form.
    DisposableEffect(activity, hidden) {
        activity.hideFromRecents(hidden)
        onDispose {}
    }
    DisposableEffect(activity) { onDispose { activity.hideFromRecents(false) } }
}

private fun Activity.hideFromRecents(hidden: Boolean) {
    // Older versions can only keep a window out of every picture, a screenshot too.
    if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hidden)
    else if (hidden) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

/** Says why a share from another app opens nothing now: it has no usable link, or a [session] is open. */
@Composable
private fun ShareLinkNotice(pending: PendingShareLink, session: Session?) {
    val problem = pending.problem
    val text = when {
        problem != null -> if (problem == ApiError.InvalidLink) stringResource(R.string.share_link_none) else problem.message()
        session != null && pending.link != null && !pending.announced ->
            stringResource(R.string.share_link_signed_in, stringResource(SettingsViewModel.exitAction(session).label))
        else -> return
    }
    val close = if (problem != null) pending::dismissProblem else pending::announce
    AlertDialog(
        onDismissRequest = close,
        text = { Text(text) },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.chat_unavailable_ok)) } },
        modifier = Modifier.testTag(RootTags.SHARE_LINK),
    )
}

/**
 * Blocks the app while a saved login that should be gone is still on the
 * device. Retry deletes it again; only then does Connect or Sign In show.
 */
@Composable
private fun ClearFailed(retrying: Boolean, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp).testTag(RootTags.CLEAR_FAILED),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.root_clear_failed_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.root_clear_failed_message),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRetry, modifier = Modifier.testTag(RootTags.CLEAR_RETRY), enabled = !retrying) {
            if (retrying) CircularProgressIndicator(Modifier.size(24.dp)) else Text(stringResource(R.string.banner_retry))
        }
    }
}

/** [content] below a dismissible [warning], when there is one. */
@Composable
private fun WithWarning(
    warning: ApiError?, onDismiss: () -> Unit, onRetry: (() -> Unit)?, retrying: Boolean, content: @Composable () -> Unit,
) {
    val top = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    // One layout with or without the banner, so dismissing it keeps the form's state.
    Column(Modifier.fillMaxSize()) {
        if (warning != null) {
            ErrorBanner(
                error = warning,
                onRetry = onRetry,
                retrying = retrying,
                onDismiss = onDismiss,
                modifier = Modifier.windowInsetsPadding(top).testTag(RootTags.CONNECTION_BANNER),
            )
        }
        // The banner took the status bar's space, so the screen does not add it again.
        // Only the top: the form still pads itself for side cutouts and bars.
        val consumed = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
        Box(Modifier.weight(1f).then(if (warning != null) Modifier.consumeWindowInsets(consumed) else Modifier)) {
            content()
        }
    }
}
