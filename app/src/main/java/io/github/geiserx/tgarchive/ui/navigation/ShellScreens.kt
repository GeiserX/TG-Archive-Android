package io.github.geiserx.tgarchive.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import io.github.geiserx.tgarchive.session.Session

/**
 * The screens the shell places. Each lane writes its screen as a top-level
 * composable with the matching parameters; [AppScreens] wires each one in
 * with the app's shared objects, and tests pass fakes.
 *
 * Rules every screen follows:
 * - It gets the active [Session] and reads data only through
 *   `session.repository`. A new session gets a new shell, so a screen never
 *   sees two sessions.
 * - It opens other screens only through `onOpen(route)`; the shell decides
 *   where the route shows (a pane, a tab, the viewer).
 * - `onBack == null` means the screen shows no Back button: it is a tab root,
 *   or the thread sits beside its list on a wide window.
 * - It fills the space the shell gives it (its root uses `fillMaxSize()`).
 * - It keeps its title in its own state; routes carry none.
 * - It applies the top and side system-bar insets itself (a TopAppBar does);
 *   the shell already applied the navigation bar or rail insets and any
 *   banner above it. Beside a rail the bottom inset is left: a list takes it
 *   as content padding, so its rows run under the system bar.
 * - Screen state that must survive rotation uses `rememberSaveable` or a
 *   ViewModel from `viewModel { ... }`. The shell scopes ViewModels to the
 *   route, so two threads never share one, and drops them when the route is
 *   closed. `SavedStateHandle` is not available: use `rememberSaveable`.
 */
@Stable
interface ShellScreens {
    /**
     * Lane B, `feature/chats`: the chat list. [archived] true is the Archived
     * list (pushed from Chats). [selected] is the thread open beside the list
     * on a wide window, for the selected-row tint; null on a phone.
     */
    @Composable
    fun ChatList(
        session: Session,
        archived: Boolean,
        selected: Route.Thread?,
        onOpen: (Route) -> Unit,
        onBack: (() -> Unit)?,
    )

    /** Lane B, `feature/topics`: a forum's topics, in the list pane. */
    @Composable
    fun Topics(
        session: Session,
        ref: String,
        selected: Route.Thread?,
        onOpen: (Route) -> Unit,
        onBack: () -> Unit,
    )

    /**
     * Lane C, `feature/thread`: one thread. It opens media with
     * `onOpen(Route.Viewer(...))`. [onClose] empties the pane after the
     * thread turned out to be unavailable (404) and the user acknowledged it.
     */
    @Composable
    fun Thread(
        session: Session,
        route: Route.Thread,
        onOpen: (Route) -> Unit,
        onBack: (() -> Unit)?,
        onClose: () -> Unit,
    )

    /**
     * Lane D, `feature/media`: the full-screen viewer, above the tabs.
     * It revalidates [route] (the message may be gone after recreation) and
     * calls [onBack] to close.
     */
    @Composable
    fun Viewer(session: Session, route: Route.Viewer, onBack: () -> Unit)

    /** Lane E, `feature/search`: global search. [selected] as for [ChatList]. */
    @Composable
    fun Search(
        session: Session,
        selected: Route.Thread?,
        onOpen: (Route) -> Unit,
    )

    /** Lane F, `feature/settings`. Opens About with `onOpen(Route.About)`. */
    @Composable
    fun Settings(session: Session, onOpen: (Route) -> Unit)

    /** Lane F, `feature/about`. */
    @Composable
    fun About(session: Session, onBack: () -> Unit)

    /** The reader is on [tab]: at the start, after a rotation and after each change of tab. */
    fun onTab(session: Session, tab: ShellTab) = Unit

    /**
     * Messages about the whole session, such as a failed Save As, drawn over
     * whichever screen is open: the tabs, or the viewer while it shows. It
     * fills the space it gets and places its content itself. [screen] tells
     * one open screen from another.
     */
    @Composable
    fun Overlay(session: Session, screen: Any) = Unit
}
