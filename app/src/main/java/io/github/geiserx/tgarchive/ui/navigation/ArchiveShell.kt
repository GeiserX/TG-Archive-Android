package io.github.geiserx.tgarchive.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.window.core.layout.WindowSizeClass
import coil3.ImageLoader
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.ui.shared.ErrorBanner

/**
 * The signed-in app: Chats, Search and Settings, with the demo and connection
 * banners above them and the media viewer over everything.
 *
 * Give each login its own shell: the caller keys it by the login's
 * [rememberLoginKey] (`key(loginKey) { ArchiveShell(session, loginKey, ...) }`),
 * so nothing a screen remembers carries over to the next login, and a login
 * restored after process death finds its state again.
 *
 * - A bottom bar on compact windows, a rail when there is room
 *   (`NavigationSuiteScaffold`). A thread open on a compact window hides the bar.
 * - Chats and Search are list-detail: list and thread side by side on an
 *   expanded window, one at a time otherwise.
 * - Every route, selection and stack is saved, so rotation, folding, a resize
 *   and process death keep what is open.
 * - Back closes, in order: the viewer, the open thread, the list stack, the
 *   tab. With nothing left the system takes Back (and plays its predictive
 *   back-to-home animation).
 *
 * @param loginKey the login's [rememberLoginKey]; saved state is kept per key.
 * @param imageLoader the session's Coil loader, provided to every screen as
 *   [LocalSessionImageLoader].
 * @param connectionProblem what the banner above the tabs says, or null.
 * @param onRetryConnectionProblem checks the restored login with the server again.
 */
@Composable
fun ArchiveShell(
    session: Session,
    loginKey: String,
    screens: ShellScreens,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader? = null,
    connectionProblem: ApiError? = null,
    onDismissConnectionProblem: () -> Unit = {},
    onRetryConnectionProblem: (() -> Unit)? = null,
    retryingConnectionProblem: Boolean = false,
    onExitDemo: () -> Unit = {},
) {
    val identity = loginKey
    val state = rememberSaveable(identity, saver = ShellState.saver(identity)) { ShellState() }
    val holder = rememberSaveableStateHolder()
    val stores = rememberShellStores(identity)
    val live = remember(state) { derivedStateOf { state.liveKeys() } }
    PruneClosedScreens(holder, stores, live)
    val focus = LocalFocusManager.current
    // Hide the keyboard when the screen changes, so a row needs one tap, not two.
    val open: (Route) -> Unit = remember(state, focus) {
        { route -> focus.clearFocus(); state.open(route) }
    }

    BackHandler(enabled = state.canGoBack()) {
        focus.clearFocus()
        state.goBack()
    }

    ProvideSessionImageLoader(imageLoader) {
        Box(modifier = modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                // The banners take the top inset; the screens below them must not take it again.
                val bannerShown = session.isDemo || connectionProblem != null
                val topInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                if (bannerShown) {
                    Column(Modifier.windowInsetsPadding(topInsets)) {
                        if (session.isDemo) DemoBanner(onExit = onExitDemo)
                        if (connectionProblem != null) {
                            ErrorBanner(
                                error = connectionProblem,
                                onRetry = onRetryConnectionProblem,
                                retrying = retryingConnectionProblem,
                                onDismiss = onDismissConnectionProblem,
                                modifier = Modifier.testTag(ShellTags.CONNECTION_BANNER),
                            )
                        }
                    }
                }
                ShellTabs(
                    session = session,
                    screens = screens,
                    state = state,
                    identity = identity,
                    holder = holder,
                    stores = stores,
                    live = live,
                    open = open,
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (bannerShown) {
                                Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                            } else {
                                Modifier
                            },
                        ),
                )
            }
            // The viewer covers the tabs and the banners; the thread under it stays composed.
            state.viewer?.let { route ->
                Box(Modifier.fillMaxSize().testTag(ShellTags.VIEWER)) {
                    RouteScope(route, ShellSlot.VIEWER, identity, holder, stores, live) {
                        screens.Viewer(session = session, route = route, onBack = state::closeViewer)
                    }
                    screens.Overlay(session, state.screen)
                }
            }
        }
    }
}

@Composable
private fun ShellTabs(
    session: Session,
    screens: ShellScreens,
    state: ShellState,
    identity: String,
    holder: SaveableStateHolder,
    stores: ShellStores,
    live: State<Set<String>>,
    open: (Route) -> Unit,
    modifier: Modifier = Modifier,
) {
    val directive = rememberPaneDirective()
    val twoPane = directive.isTwoPane
    val threadOpen = when (state.tab) {
        ShellTab.CHATS -> state.chatsDetail != null
        ShellTab.SEARCH -> state.searchDetail != null
        ShellTab.SETTINGS -> false
    }
    LaunchedEffect(session, state.tab) { screens.onTab(session, state.tab) }
    val labels = ShellTab.entries.associateWith { stringResource(it.label) }
    NavigationSuiteScaffold(
        modifier = modifier,
        layoutType = navigationType(currentWindowAdaptiveInfoV2(), readingThread = threadOpen && !twoPane),
        navigationSuiteItems = {
            for (tab in ShellTab.entries) {
                val label = labels.getValue(tab)
                item(
                    selected = state.tab == tab,
                    onClick = { state.selectTab(tab) },
                    icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag(tab.tag),
                )
            }
        },
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when (state.tab) {
                ShellTab.CHATS -> {
                    val detail = state.chatsDetail
                    ListDetailPanes(
                        directive = directive,
                        showDetail = detail != null,
                        list = {
                            val top = state.chatsStack.last()
                            val onBack: (() -> Unit)? = if (state.chatsStack.size > 1) state::popStack else null
                            val selected = if (twoPane) detail else null
                            RouteScope(top, ShellSlot.CHATS, identity, holder, stores, live) {
                                when (top) {
                                    is Route.Topics -> screens.Topics(
                                        session, top.ref, selected, open,
                                        onBack = { state.popStack() },
                                    )
                                    else -> screens.ChatList(
                                        session, archived = top == Route.Archived, selected = selected,
                                        onOpen = open, onBack = onBack,
                                    )
                                }
                            }
                        },
                        detail = {
                            ThreadPane(
                                session, screens, detail, EmptyDetail.CHATS, twoPane, ShellTab.CHATS,
                                state, identity, holder, stores, live, open,
                            )
                        },
                    )
                }
                ShellTab.SEARCH -> {
                    val detail = state.searchDetail
                    ListDetailPanes(
                        directive = directive,
                        showDetail = detail != null,
                        list = {
                            RouteScope(Route.Search, ShellSlot.SEARCH, identity, holder, stores, live) {
                                screens.Search(
                                    session, selected = if (twoPane) detail else null,
                                    onOpen = open,
                                )
                            }
                        },
                        detail = {
                            ThreadPane(
                                session, screens, detail, EmptyDetail.SEARCH, twoPane, ShellTab.SEARCH,
                                state, identity, holder, stores, live, open,
                            )
                        },
                    )
                }
                ShellTab.SETTINGS -> {
                    val top = state.settingsStack.last()
                    RouteScope(top, ShellSlot.SETTINGS, identity, holder, stores, live) {
                        if (top == Route.About) {
                            screens.About(session, onBack = { state.popStack() })
                        } else {
                            screens.Settings(session, onOpen = open)
                        }
                    }
                }
            }
            // Above the bar or rail, under the viewer; the viewer shows its own while it is open.
            if (state.viewer == null) screens.Overlay(session, state.screen)
        }
    }
}

/**
 * A bottom bar on a compact width, a rail on anything wider (docs/DESIGN.md,
 * "Adaptive layout and input"). Only the width decides: Material's default
 * also picks the bar for a compact height, which on a phone in landscape
 * leaves the list two rows under it.
 *
 * A thread that covers the list ([readingThread]) takes the bar's place too:
 * the messages get the whole height, and Back brings the bar back with the
 * tabs as they were. The rail stands beside the thread, so it stays.
 */
internal fun navigationType(info: WindowAdaptiveInfo, readingThread: Boolean): NavigationSuiteType = when {
    info.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) ->
        NavigationSuiteType.NavigationRail
    readingThread -> NavigationSuiteType.None
    else -> NavigationSuiteType.NavigationBar
}

@Composable
private fun ThreadPane(
    session: Session,
    screens: ShellScreens,
    detail: Route.Thread?,
    empty: EmptyDetail,
    twoPane: Boolean,
    tab: ShellTab,
    state: ShellState,
    identity: String,
    holder: SaveableStateHolder,
    stores: ShellStores,
    live: State<Set<String>>,
    open: (Route) -> Unit,
) {
    if (detail == null) {
        // One pane still draws this one for a moment while it changes to the list.
        if (twoPane) EmptyDetailPrompt(empty)
        return
    }
    // The slot includes the tab: the same thread open under Chats and Search
    // keeps two positions, as the two tabs do on iOS.
    RouteScope(detail, ShellSlot.detail(tab), identity, holder, stores, live) {
        screens.Thread(
            session = session,
            route = detail,
            onOpen = open,
            onBack = if (twoPane) null else ({ state.closeDetail(tab) }),
            onClose = { state.closeDetail(tab) },
        )
    }
}

/** What is open now, with its tab. */
private val ShellState.screen: Pair<ShellTab, Route>
    get() = tab to (viewer ?: when (tab) {
        ShellTab.CHATS -> chatsDetail ?: chatsStack.last()
        ShellTab.SEARCH -> searchDetail ?: Route.Search
        ShellTab.SETTINGS -> settingsStack.last()
    })

private val ShellTab.label: Int
    get() = when (this) {
        ShellTab.CHATS -> R.string.tab_chats
        ShellTab.SEARCH -> R.string.tab_search
        ShellTab.SETTINGS -> R.string.tab_settings
    }

private val ShellTab.icon: Int
    get() = when (this) {
        ShellTab.CHATS -> R.drawable.ic_tab_chats
        ShellTab.SEARCH -> R.drawable.ic_tab_search
        ShellTab.SETTINGS -> R.drawable.ic_tab_settings
    }

private val ShellTab.tag: String
    get() = when (this) {
        ShellTab.CHATS -> ShellTags.TAB_CHATS
        ShellTab.SEARCH -> ShellTags.TAB_SEARCH
        ShellTab.SETTINGS -> ShellTags.TAB_SETTINGS
    }
