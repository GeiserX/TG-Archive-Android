package io.github.geiserx.tgarchive.feature.chats

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.model.ChatsPage
import io.github.geiserx.tgarchive.api.model.Folder
import io.github.geiserx.tgarchive.api.model.Preview
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.shared.ErrorBannerTags
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatListTest {
    @get:Rule
    val compose = createComposeRule()

    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private val opened = mutableListOf<Route>()

    private fun show(
        repo: FakeListRepository,
        archived: Boolean = false,
        selected: Route.Thread? = null,
        onBack: (() -> Unit)? = null,
    ) {
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) {
                ChatList(session(repo), archived, selected, onOpen = { opened += it }, onBack = onBack)
            }
        }
    }

    private fun waitForTag(tag: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private val hikers = chat("hikers", "Weekend Hikers").copy(
        preview = Preview(1, Instant.now(), "Perfect, save me a seat", "Esme", "text"),
    )

    @Test
    fun showsRowsWithTheArchivedEntryAndOpensEachKindOfRow() {
        val repo = FakeListRepository(
            chats = { ChatsPage(listOf(hikers, chat("club", "Book Club", forum = true))) },
            archivedCount = { 2 },
        )
        show(repo)
        waitForTag(ChatListTags.row("hikers"))
        compose.onNodeWithText("Weekend Hikers").assertIsDisplayed()
        compose.onNodeWithText("Esme: Perfect, save me a seat").assertIsDisplayed()
        compose.onNodeWithText(resources.getString(R.string.chats_archived, 2)).assertIsDisplayed()

        compose.onNodeWithTag(ChatListTags.ARCHIVED).performClick()
        compose.onNodeWithTag(ChatListTags.row("club")).performClick()
        compose.onNodeWithTag(ChatListTags.row("hikers")).performClick()
        assertEquals(listOf(Route.Archived, Route.Topics("club"), Route.Thread("hikers")), opened)
        // A tab root shows no Back button.
        compose.onNodeWithTag(ChatListTags.BACK).assertDoesNotExist()
    }

    @Test
    fun theArchivedEntryShowsWhenItsCountComesAfterTheChats() {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeListRepository(chats = { ChatsPage((0 until 40).map { chat("c$it") }) }, archivedCount = { 2 })
        repo.sideGate = gate
        show(repo)
        waitForTag(ChatListTags.row("c0"))
        compose.waitForIdle()
        gate.complete(Unit)
        waitForTag(ChatListTags.ARCHIVED)
        compose.waitForIdle()
        compose.onNodeWithTag(ChatListTags.ARCHIVED).assertIsDisplayed()
    }

    @Test
    fun aLateArchivedEntryDoesNotMoveAReaderWhoScrolledDown() {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeListRepository(chats = { ChatsPage((0 until 40).map { chat("c$it") }) }, archivedCount = { 2 })
        repo.sideGate = gate
        show(repo)
        waitForTag(ChatListTags.row("c0"))
        compose.onNodeWithTag(ChatListTags.LIST).performScrollToIndex(20)
        val before = compose.onNodeWithTag(ChatListTags.row("c20")).fetchSemanticsNode().boundsInRoot
        gate.complete(Unit)
        // The folders and the count come together.
        compose.waitUntil(5_000) { repo.sideCalls >= 2 }
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithTag(ChatListTags.row("c20")).fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag(ChatListTags.LIST).performScrollToIndex(0)
        compose.onNodeWithTag(ChatListTags.ARCHIVED).assertIsDisplayed()
    }

    @Test
    fun aRotationKeepsThePlaceOfAScrolledList() {
        val model = freshModel(FakeListRepository(chats = { ChatsPage((0 until 40).map { chat("c$it") }) }))
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TGArchiveTheme(dynamicColor = false) {
                ChatListContent(model, selected = null, onOpen = { opened += it }, onBack = null)
            }
        }
        waitForTag(ChatListTags.row("c0"))
        compose.onNodeWithTag(ChatListTags.LIST).performScrollToIndex(20)
        val before = compose.onNodeWithTag(ChatListTags.row("c20")).fetchSemanticsNode().boundsInRoot
        // The model stays, as it does through a rotation; the screen is made again.
        restoration.emulateSavedInstanceStateRestore()
        waitForTag(ChatListTags.row("c20"))
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithTag(ChatListTags.row("c20")).fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun aNewRefreshKeyLoadsTheListAgainAndAnUnchangedOneDoesNot() {
        val repo = FakeListRepository(chats = { ChatsPage(listOf(hikers)) })
        val key = mutableLongStateOf(0L)
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) {
                ChatList(session(repo), false, null, onOpen = {}, onBack = null, refreshKey = key.longValue)
            }
        }
        waitForTag(ChatListTags.row("hikers"))
        compose.waitForIdle()
        val first = repo.calls.size
        // A chat another screen found gone: the list asks the server again.
        compose.runOnIdle { key.longValue = 1L }
        compose.waitUntil(5_000) { repo.calls.size > first }
        compose.waitForIdle()
        val second = repo.calls.size
        compose.runOnIdle { key.longValue = 1L }
        compose.waitForIdle()
        assertEquals(second, repo.calls.size)
    }

    @Test
    fun theArchivedListHasItsTitleBackAndEmptyText() {
        var back = 0
        show(FakeListRepository(), archived = true, onBack = { back++ })
        waitForTag(ChatListTags.EMPTY)
        compose.onNodeWithText(resources.getString(R.string.chats_archived_title)).assertIsDisplayed()
        compose.onNodeWithText(resources.getString(R.string.chats_archived_empty)).assertIsDisplayed()
        compose.onNodeWithTag(ChatListTags.ARCHIVED).assertDoesNotExist()
        compose.onNodeWithTag(ChatListTags.BACK).performClick()
        assertEquals(1, back)
    }

    @Test
    fun anErrorShowsTheBannerAndRetryLoadsTheRows() {
        var fail = true
        val repo = FakeListRepository(chats = { if (fail) throw ArchiveException(ApiError.Offline) else ChatsPage(listOf(hikers)) })
        show(repo)
        waitForTag(ErrorBannerTags.BANNER)
        compose.onNodeWithText(resources.getString(R.string.api_error_offline)).assertIsDisplayed()
        fail = false
        compose.onNodeWithTag(ErrorBannerTags.RETRY).performClick()
        waitForTag(ChatListTags.row("hikers"))
        compose.onNodeWithTag(ErrorBannerTags.BANNER).assertDoesNotExist()
    }

    @Test
    fun choosingAFolderFiltersOnTheServerAndHidesTheArchivedEntry() {
        val repo = FakeListRepository(
            chats = { call -> if (call.folderId == 7L) ChatsPage(listOf(chat("work", "Work chat"))) else ChatsPage(listOf(hikers)) },
            archivedCount = { 1 },
            folders = { listOf(Folder(7, "Work", "💼")) },
        )
        show(repo)
        waitForTag(ChatListTags.FOLDERS)
        compose.onNodeWithTag(ChatListTags.FOLDERS).performClick()
        compose.onNodeWithText("💼 Work").performClick()
        waitForTag(ChatListTags.row("work"))
        assertEquals(7L, repo.calls.last().folderId)
        compose.onNodeWithTag(ChatListTags.ARCHIVED).assertDoesNotExist()
        compose.onNodeWithTag(ChatListTags.FOLDERS).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        // Back to all chats.
        compose.onNodeWithTag(ChatListTags.FOLDERS).performClick()
        compose.onNodeWithTag(ChatListTags.FOLDER_ALL).performClick()
        waitForTag(ChatListTags.ARCHIVED)
        assertEquals(null, repo.calls.last().folderId)
    }

    @Test
    fun anotherFolderOrSearchStartsAtTheTop() {
        val all = (0 until 40).map { chat("c$it") }
        val repo = FakeListRepository(
            chats = { call -> ChatsPage(if (call.folderId == 7L && call.search == null) all.filterIndexed { i, _ -> i % 2 == 0 } else all) },
            folders = { listOf(Folder(7, "Work", "💼")) },
        )
        show(repo)
        waitForTag(ChatListTags.FOLDERS)
        // Each time to a chat that the next list has as well: the list would stay at it.
        fun scrollDown() {
            compose.onNodeWithTag(ChatListTags.LIST).performScrollToNode(hasTestTag(ChatListTags.row("c20")))
            compose.onNodeWithTag(ChatListTags.LIST).performTouchInput { swipeUp(startY = centerY, endY = centerY - 60.dp.toPx()) }
            compose.waitForIdle()
            compose.onNodeWithTag(ChatListTags.row("c0")).assertDoesNotExist()
        }
        fun assertAtTheTop() {
            waitForTag(ChatListTags.row("c0"))
            compose.onNodeWithTag(ChatListTags.row("c0")).assertIsDisplayed()
        }
        scrollDown()
        compose.onNodeWithTag(ChatListTags.FOLDERS).performClick()
        compose.onNodeWithTag(ChatListTags.folder(7)).performClick()
        assertAtTheTop()
        compose.onNodeWithTag(ChatListTags.row("c1")).assertDoesNotExist()
        scrollDown()
        compose.onNodeWithTag(ChatListTags.SEARCH).performTextInput("c")
        assertAtTheTop()
        // The same chats again, from another search.
        scrollDown()
        compose.onNodeWithTag(ChatListTags.SEARCH).performTextInput("h")
        assertAtTheTop()
        assertEquals(3, repo.calls.map { it.folderId to it.search }.distinct().drop(1).size)
    }

    @Test
    fun typingSearchesTitlesOnTheServerAndSaysWhenNothingMatches() {
        val repo = FakeListRepository(chats = { call -> if (call.search == null) ChatsPage(listOf(hikers)) else ChatsPage(emptyList()) })
        show(repo)
        waitForTag(ChatListTags.row("hikers"))
        compose.onNodeWithTag(ChatListTags.SEARCH).performTextInput("zebra")
        waitForTag(ChatListTags.NO_MATCHES)
        assertEquals("zebra", repo.calls.last().search)
        compose.onNodeWithText(resources.getString(R.string.list_no_results, "zebra")).assertIsDisplayed()
        compose.onNodeWithText(resources.getString(R.string.list_no_results_hint)).assertIsDisplayed()
        compose.onNodeWithTag(ChatListTags.SEARCH_CLEAR).performClick()
        waitForTag(ChatListTags.row("hikers"))
    }

    @Test
    fun aFolderRestoredIntoAFreshModelKeepsTheMenuAndAll() {
        val repo = FakeListRepository(
            chats = { call -> if (call.folderId == 7L) ChatsPage(listOf(chat("work", "Work chat"))) else ChatsPage(listOf(hikers)) },
            archivedCount = { 1 },
            folders = { listOf(Folder(7, "Work", "💼")) },
        )
        var model = freshModel(repo)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TGArchiveTheme(dynamicColor = false) {
                ChatListContent(model, selected = null, onOpen = { opened += it }, onBack = null)
            }
        }
        waitForTag(ChatListTags.FOLDERS)
        compose.onNodeWithTag(ChatListTags.FOLDERS).performClick()
        compose.onNodeWithText("💼 Work").performClick()
        waitForTag(ChatListTags.row("work"))

        // Process death: the saved folder comes back, the model and its folders do not.
        // The folder list now fails, and the menu must still offer All.
        repo.folders = { throw ArchiveException(ApiError.Offline) }
        model = freshModel(repo)
        restoration.emulateSavedInstanceStateRestore()
        waitForTag(ChatListTags.row("work"))
        assertEquals(7L, repo.calls.last().folderId)
        compose.onNodeWithTag(ChatListTags.FOLDERS).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onNodeWithTag(ChatListTags.FOLDERS).performClick()
        compose.onNodeWithTag(ChatListTags.FOLDER_ALL).performClick()
        waitForTag(ChatListTags.row("hikers"))
        assertEquals(null, repo.calls.last().folderId)
    }

    private fun freshModel(repo: FakeListRepository) =
        ChatListModel(repo, archived = false, scope = CoroutineScope(SupervisorJob() + Dispatchers.Main))

    @Test
    fun theChatOpenBesideTheListIsMarkedSelected() {
        show(FakeListRepository(chats = { ChatsPage(listOf(hikers, chat("other"))) }), selected = Route.Thread("hikers"))
        waitForTag(ChatListTags.row("hikers"))
        compose.onNodeWithTag(ChatListTags.row("hikers")).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onNodeWithTag(ChatListTags.row("other")).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test
    fun scrollingToTheEndLoadsTheNextPage() {
        val repo = FakeListRepository(chats = { call ->
            if (call.offset == 0) ChatsPage((0 until 50).map { chat("c$it") }, hasMore = true)
            else ChatsPage(listOf(chat("last")))
        })
        show(repo)
        waitForTag(ChatListTags.row("c0"))
        // Scroll to the footer by index (50 rows, then the footer at 50), not by
        // its tag: the fake answers at once, so the footer can be gone before a
        // tag search finds it.
        compose.onNodeWithTag(ChatListTags.LIST).performScrollToIndex(50)
        compose.waitUntil(5_000) { synchronized(repo.calls) { repo.calls.any { it.offset == 50 } } }
        compose.onNodeWithTag(ChatListTags.LIST).performScrollToNode(hasText("last"))
        compose.onNodeWithTag(ChatListTags.LOADING_MORE).assertDoesNotExist()
    }
}
