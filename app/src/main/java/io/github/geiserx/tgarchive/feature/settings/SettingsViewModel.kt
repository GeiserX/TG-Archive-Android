package io.github.geiserx.tgarchive.feature.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.model.ArchiveStats
import io.github.geiserx.tgarchive.api.showingRetry
import io.github.geiserx.tgarchive.session.Role
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.session.SessionActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What Settings shows. Stats stay on screen through a failed refresh. */
data class SettingsState(
    val stats: ArchiveStats? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    /** Why the figures did not load, said in their own section. */
    val statsError: ApiError? = null,
    /** Why another action failed, said over the page. */
    val error: ApiError? = null,
    /** [error] came from Clear Cache, so its Retry clears again. */
    val clearFailed: Boolean = false,
    /** Why the reader's pull failed, until the page said so over its rows. The first load fails without it. */
    val pullFailure: ApiError? = null,
    /** Bytes the app keeps in its cache folder; null until measured or when unreadable. */
    val cacheBytes: Long? = null,
    val clearing: Boolean = false,
    /** Set after Clear Cache succeeds, so the row can say it is done. */
    val cacheCleared: Boolean = false,
    val leaving: Boolean = false,
) {
    /** The figures show only when the server's owner allows it. */
    val visibleStats: ArchiveStats? get() = stats?.takeIf { it.showStats == true }

    /** The server answered, and its owner does not show the figures. */
    val statsHidden: Boolean get() = stats != null && visibleStats == null
}

/** The button at the bottom of Settings, and whether it asks first (DESIGN.md "Leave"). */
enum class ExitAction(@param:StringRes val label: Int, val confirms: Boolean) {
    SIGN_OUT(R.string.settings_sign_out, true),
    DISCONNECT(R.string.settings_disconnect, true),
    EXIT_DEMO(R.string.demo_exit, false),
}

/**
 * Settings' state: the archive figures, the cache size, and the clear-cache and
 * leave actions. A 401 needs no handling here: the repository already ends the
 * session, and the shell goes away with it.
 */
class SettingsViewModel(
    private val session: Session,
    private val actions: SessionActions,
    private val cacheSize: suspend () -> Long?,
) : ViewModel() {
    private val current = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = current.asStateFlow()
    private var loadJob: Job? = null

    init {
        load()
        measureCache()
    }

    /** `GET /api/stats` on open, on pull and on Retry. A new load replaces a running one. */
    fun load(refresh: Boolean = false, retry: Boolean = false) {
        loadJob?.cancel()
        current.update {
            it.copy(loading = it.stats == null, refreshing = refresh, statsError = null,
                error = null, clearFailed = false, pullFailure = null)
        }
        loadJob = viewModelScope.launch {
            try {
                val stats = showingRetry(retry) { session.repository.stats() }
                current.update { it.copy(stats = stats, loading = false, refreshing = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: ArchiveException) {
                val shown = error.error.takeUnless { it == ApiError.SessionEnded }
                current.update {
                    it.copy(loading = false, refreshing = false, statsError = shown,
                        pullFailure = shown.takeIf { refresh && !retry })
                }
            }
        }
    }

    /** The reader saw why the pull failed. */
    fun pullFailureShown() = current.update { it.copy(pullFailure = null) }

    /** Retry over the page. */
    fun retry() = if (current.value.clearFailed) clearCache(retry = true) else retryStats()

    /** Retry in the figures' section. Figures that stay hide the loading row, so the pull indicator shows the try. */
    fun retryStats() = load(refresh = current.value.stats != null, retry = true)

    fun clearCache(retry: Boolean = false) {
        if (current.value.clearing) return
        current.update { it.copy(clearing = true, cacheCleared = false, error = null, clearFailed = false) }
        viewModelScope.launch {
            try {
                showingRetry(retry) { actions.clearCache() }
                current.update { it.copy(clearing = false, cacheCleared = true) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: ArchiveException) {
                current.update { it.copy(clearing = false, error = error.error, clearFailed = true) }
            }
            measureCache()
        }
    }

    /** Sign Out, Disconnect or Exit Demo. The session store decides where the app goes next. */
    fun leave() {
        if (current.value.leaving) return
        current.update { it.copy(leaving = true) }
        viewModelScope.launch {
            try {
                actions.signOut()
            } catch (error: CancellationException) {
                throw error
            } catch (error: ArchiveException) {
                // SessionStore shows a failed deletion itself (Phase.ClearFailed); this guards other SessionActions.
                current.update { it.copy(error = error.error, clearFailed = false) }
            } finally {
                current.update { it.copy(leaving = false) }
            }
        }
    }

    private fun measureCache() {
        viewModelScope.launch {
            val bytes = cacheSize()
            current.update { it.copy(cacheBytes = bytes) }
        }
    }

    companion object {
        fun exitAction(session: Session): ExitAction = when {
            session.isDemo -> ExitAction.EXIT_DEMO
            session.role == Role.ANONYMOUS -> ExitAction.DISCONNECT
            else -> ExitAction.SIGN_OUT
        }

        /** The account name beside the role: owners and viewers only. A share link's label is in its role. */
        fun accountName(session: Session): String? = when (session.role) {
            Role.MASTER, Role.VIEWER -> session.username?.trim()?.takeIf { it.isNotEmpty() }
            Role.TOKEN, Role.ANONYMOUS -> null
        }

        /** The label the owner gave a share link, from the `token:<label>` username the server reports. */
        fun shareLinkName(username: String?): String? =
            username?.removePrefix("token:")?.trim()?.takeIf { it.isNotEmpty() }

        @StringRes
        fun roleLabel(role: Role): Int = when (role) {
            Role.MASTER -> R.string.settings_role_master
            Role.VIEWER -> R.string.settings_role_viewer
            Role.TOKEN -> R.string.settings_role_token
            Role.ANONYMOUS -> R.string.settings_role_anonymous
        }
    }
}
