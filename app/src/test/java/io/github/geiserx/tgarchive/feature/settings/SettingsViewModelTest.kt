package io.github.geiserx.tgarchive.feature.settings

import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.api.Cursor
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.MessagePage
import io.github.geiserx.tgarchive.api.RETRY_SHOWS_MS
import io.github.geiserx.tgarchive.api.model.ArchiveStats
import io.github.geiserx.tgarchive.api.model.Chat
import io.github.geiserx.tgarchive.api.model.ChatsPage
import io.github.geiserx.tgarchive.api.model.Folder
import io.github.geiserx.tgarchive.api.model.SearchPage
import io.github.geiserx.tgarchive.api.model.Topic
import io.github.geiserx.tgarchive.session.Role
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.session.SessionActions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Answers stats from a queue; every other call is unused by Settings. */
internal class StatsRepository(vararg replies: () -> ArchiveStats) : ArchiveRepository {
    private val queue = ArrayDeque(replies.toList())
    var calls = 0
    var gate: CompletableDeferred<Unit>? = null
    override suspend fun stats(): ArchiveStats {
        calls++
        gate?.await()
        return queue.removeFirst()()
    }
    override suspend fun chats(limit: Int, offset: Int, search: String?, archived: Boolean?, folderId: Long?): ChatsPage = error("unused")
    override suspend fun chat(ref: String): Chat = error("unused")
    override suspend fun folders(): List<Folder> = error("unused")
    override suspend fun archivedCount(): Long = error("unused")
    override suspend fun topics(ref: String): List<Topic> = error("unused")
    override suspend fun messages(ref: String, limit: Int, cursor: Cursor, topicId: Long?): MessagePage = error("unused")
    override suspend fun search(query: String, limit: Int, offset: Int): SearchPage = error("unused")
    override fun source(request: MediaRequest): MediaSource = MediaSource.Missing
}

internal open class RecordingActions : SessionActions {
    var signOuts = 0
    var clears = 0
    override suspend fun restore() = Unit
    override suspend fun connect(input: String) = Unit
    override suspend fun signIn(username: String, password: String) = Unit
    override suspend fun signInWithToken(token: String) = Unit
    override suspend fun startDemo() = Unit
    override suspend fun signOut() { signOuts++ }
    override suspend fun sessionEnded(generation: Long) = Unit
    override suspend fun clearCache() { clears++ }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private val shown = ArchiveStats(chats = 3, messages = 40, showStats = true)

    private fun session(
        repository: ArchiveRepository = StatsRepository({ shown }),
        role: Role = Role.VIEWER,
        username: String? = "reader",
        isDemo: Boolean = false,
    ) = Session(1, repository, "archive.example", username, role, false, isDemo)

    @Test fun statsLoadOnOpenAndHideUnlessTheOwnerAllowsThem() {
        val model = SettingsViewModel(session(), RecordingActions()) { 2048L }
        val state = model.state.value
        assertFalse(state.loading)
        assertEquals(shown, state.visibleStats)
        assertEquals(2048L, state.cacheBytes)

        val hidden = SettingsViewModel(
            session(StatsRepository({ shown.copy(showStats = false) })), RecordingActions(),
        ) { null }
        assertNull(hidden.state.value.visibleStats)
        assertNull(SettingsState(stats = shown.copy(showStats = null)).visibleStats)
    }

    @Test fun failureKeepsOldFiguresAndRetryRecovers() {
        val repository = StatsRepository(
            { shown },
            { throw ArchiveException(ApiError.Offline) },
            { shown.copy(messages = 41) },
        )
        val model = SettingsViewModel(session(repository), RecordingActions()) { 0L }
        model.load(refresh = true)
        assertEquals(ApiError.Offline, model.state.value.statsError)
        assertEquals(shown, model.state.value.stats)
        assertFalse(model.state.value.refreshing)
        model.load()
        assertNull(model.state.value.statsError)
        assertEquals(41L, model.state.value.stats?.messages)
        assertEquals(3, repository.calls)
    }

    @Test fun anEndedSessionShowsNoBanner() {
        val repository = StatsRepository({ throw ArchiveException(ApiError.SessionEnded) })
        val model = SettingsViewModel(session(repository), RecordingActions()) { 0L }
        assertNull(model.state.value.statsError)
        assertFalse(model.state.value.loading)
    }

    @Test fun loadingShowsUntilTheFirstAnswer() {
        val repository = StatsRepository({ shown }).apply { gate = CompletableDeferred() }
        val model = SettingsViewModel(session(repository), RecordingActions()) { 0L }
        assertTrue(model.state.value.loading)
        repository.gate!!.complete(Unit)
        assertFalse(model.state.value.loading)
    }

    @Test fun clearCacheKeepsTheLoginAndRemeasures() {
        var size = 4096L
        val actions = object : RecordingActions() {
            override suspend fun clearCache() {
                super.clearCache()
                size = 0L
            }
        }
        val model = SettingsViewModel(session(), actions) { size }
        assertEquals(4096L, model.state.value.cacheBytes)
        model.clearCache()
        assertEquals(1, actions.clears)
        assertEquals(0, actions.signOuts)
        assertTrue(model.state.value.cacheCleared)
        assertEquals(0L, model.state.value.cacheBytes)
    }

    @Test fun failedClearCacheShowsAStorageError() {
        val actions = object : RecordingActions() {
            override suspend fun clearCache() {
                throw ArchiveException(ApiError.Storage)
            }
        }
        val model = SettingsViewModel(session(), actions) { 1L }
        model.clearCache()
        assertEquals(ApiError.Storage, model.state.value.error)
        assertFalse(model.state.value.cacheCleared)
        assertFalse(model.state.value.clearing)
    }

    @Test fun retryAfterAFailedClearClearsAgainWithoutReloadingStats() {
        var failures = 1
        val actions = object : RecordingActions() {
            override suspend fun clearCache() {
                super.clearCache()
                if (failures-- > 0) throw ArchiveException(ApiError.Storage)
            }
        }
        val repository = StatsRepository({ shown })
        val model = SettingsViewModel(session(repository), actions) { 1L }
        model.clearCache()
        assertTrue(model.state.value.clearFailed)
        model.retry()
        assertEquals(2, actions.clears)
        assertEquals(1, repository.calls)
        assertNull(model.state.value.error)
        assertFalse(model.state.value.clearFailed)
        assertTrue(model.state.value.cacheCleared)
    }

    @Test fun retryAfterAFailedLoadReloadsStatsWithoutClearing() {
        val repository = StatsRepository({ throw ArchiveException(ApiError.Offline) }, { shown })
        val actions = RecordingActions()
        val model = SettingsViewModel(session(repository), actions) { 1L }
        assertEquals(ApiError.Offline, model.state.value.statsError)
        model.retryStats()
        assertEquals(2, repository.calls)
        assertEquals(0, actions.clears)
        assertNull(model.state.value.statsError)
        assertEquals(shown, model.state.value.stats)
    }

    @Test fun clearingTheCacheLeavesTheErrorOfTheFiguresWithItsRetry() {
        val repository = StatsRepository({ throw ArchiveException(ApiError.Offline) }, { shown })
        val model = SettingsViewModel(session(repository), RecordingActions()) { 1L }
        model.clearCache()
        assertTrue(model.state.value.cacheCleared)
        assertEquals(ApiError.Offline, model.state.value.statsError)
        assertNull(model.state.value.error)
        model.retryStats()
        assertNull(model.state.value.statsError)
        assertEquals(shown, model.state.value.stats)
    }

    @Test fun leaveSignsOutOnceWhileInFlight() {
        val gate = CompletableDeferred<Unit>()
        val actions = object : RecordingActions() {
            override suspend fun signOut() {
                super.signOut()
                gate.await()
            }
        }
        val model = SettingsViewModel(session(), actions) { 0L }
        model.leave()
        model.leave()
        assertTrue(model.state.value.leaving)
        gate.complete(Unit)
        assertEquals(1, actions.signOuts)
        assertFalse(model.state.value.leaving)
    }

    @Test fun aStorageFailureOnSignOutIsShownNotThrown() {
        val actions = object : RecordingActions() {
            override suspend fun signOut() {
                super.signOut()
                throw ArchiveException(ApiError.Storage)
            }
        }
        val model = SettingsViewModel(session(), actions) { 0L }
        model.leave()
        assertEquals(1, actions.signOuts)
        assertEquals(ApiError.Storage, model.state.value.error)
        assertFalse(model.state.value.leaving)
    }

    @Test fun exitActionAndLabelsFollowTheSession() {
        assertEquals(ExitAction.EXIT_DEMO, SettingsViewModel.exitAction(session(isDemo = true, role = Role.ANONYMOUS)))
        assertEquals(ExitAction.DISCONNECT, SettingsViewModel.exitAction(session(role = Role.ANONYMOUS)))
        assertEquals(ExitAction.SIGN_OUT, SettingsViewModel.exitAction(session(role = Role.TOKEN)))
        assertEquals(ExitAction.SIGN_OUT, SettingsViewModel.exitAction(session(role = Role.MASTER)))
        assertFalse(ExitAction.EXIT_DEMO.confirms)
        assertTrue(ExitAction.SIGN_OUT.confirms && ExitAction.DISCONNECT.confirms)

        assertEquals("reader", SettingsViewModel.accountName(session(role = Role.MASTER)))
        assertNull(SettingsViewModel.accountName(session(role = Role.VIEWER, username = "  ")))
        assertNull(SettingsViewModel.accountName(session(role = Role.TOKEN, username = "token:Hike photos")))
        assertNull(SettingsViewModel.accountName(session(role = Role.ANONYMOUS)))

        assertEquals("Hike photos", SettingsViewModel.shareLinkName("token: Hike photos "))
        assertEquals("Trip", SettingsViewModel.shareLinkName("Trip"))
        assertNull(SettingsViewModel.shareLinkName("token:"))
        assertNull(SettingsViewModel.shareLinkName(null))
        assertEquals(R.string.settings_role_anonymous, SettingsViewModel.roleLabel(Role.ANONYMOUS))
        assertEquals(R.string.settings_role_master, SettingsViewModel.roleLabel(Role.MASTER))
    }

    @Test fun onlyAPullSaysOverThePageThatItFailed() {
        val offline = { throw ArchiveException(ApiError.Offline) }
        val model = SettingsViewModel(session(StatsRepository(offline, offline, { shown }, offline)), RecordingActions()) { 0L }
        assertEquals(ApiError.Offline, model.state.value.statsError)
        assertNull(model.state.value.pullFailure)

        model.load(refresh = true)
        assertEquals(ApiError.Offline, model.state.value.pullFailure)
        model.pullFailureShown()
        assertNull(model.state.value.pullFailure)
        assertEquals(ApiError.Offline, model.state.value.statsError)

        model.load(refresh = true)
        assertNull(model.state.value.pullFailure)
        model.load(refresh = true)
        assertEquals(ApiError.Offline, model.state.value.pullFailure)
        assertEquals(shown, model.state.value.stats)
    }

    @Test fun aRetryKeepsTheFiguresAndShowsThatItTries() {
        val clock = TestCoroutineScheduler()
        Dispatchers.setMain(UnconfinedTestDispatcher(clock))
        val offline = { throw ArchiveException(ApiError.Offline) }
        val model = SettingsViewModel(session(StatsRepository({ shown }, offline, offline)), RecordingActions()) { 0L }
        model.load(refresh = true)
        assertEquals(ApiError.Offline, model.state.value.statsError)
        model.retryStats()
        assertNull(model.state.value.statsError)
        assertEquals(shown, model.state.value.stats)
        assertTrue(model.state.value.refreshing)
        clock.advanceTimeBy(RETRY_SHOWS_MS + 1)
        assertEquals(ApiError.Offline, model.state.value.statsError)
        // Retry stands beside the message in the last section, so nothing shows over the page.
        assertNull(model.state.value.pullFailure)
        assertFalse(model.state.value.refreshing)
    }
}
