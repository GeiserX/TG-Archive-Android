package io.github.geiserx.tgarchive.feature.search

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.api.Cursor
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.MessagePage
import io.github.geiserx.tgarchive.api.model.ArchiveStats
import io.github.geiserx.tgarchive.api.model.Chat
import io.github.geiserx.tgarchive.api.model.ChatsPage
import io.github.geiserx.tgarchive.api.model.Folder
import io.github.geiserx.tgarchive.api.model.SearchChat
import io.github.geiserx.tgarchive.api.model.SearchPage
import io.github.geiserx.tgarchive.api.model.SearchResult
import io.github.geiserx.tgarchive.api.model.Topic
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.shared.ErrorBannerTags
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.time.Instant
import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val repository = FakeRepository()

    private fun show(
        model: SearchViewModel = SearchViewModel(repository, debounceMs = 0),
        selected: Route.Thread? = null,
        onOpen: (Route) -> Unit = {},
    ): SearchViewModel {
        compose.setContent { Themed { SearchScreen(model, selected, onOpen) } }
        return model
    }

    private fun search(text: String) {
        compose.onNodeWithTag(SearchTags.FIELD).performTextInput(text)
        compose.waitForIdle()
    }

    private fun waitFor(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aDirectChatShowsTheNameOnce() {
        fun from(sender: String, id: Long, type: String) = hit("a", id).copy(
            senderName = sender, chat = SearchChat(ref = "a", title = "Esme", type = type),
        )
        repository.respond = { page(listOf(from("Esme", 1, "private"), from("Me", 2, "private"), from("Esme", 3, "group")), hasMore = false) }
        show()
        search("hit")
        waitFor(SearchTags.row("a", 1))
        fun names(id: Long, name: String) = compose.onAllNodes(
            hasText(name) and hasAncestorTag(SearchTags.row("a", id)), useUnmergedTree = true,
        ).fetchSemanticsNodes().size
        assertEquals("the other person is the title", 1, names(1, "Esme"))
        assertEquals("the reader's own message says so", 1, names(2, "Me"))
        assertEquals("a group can have the name of a member", 2, names(3, "Esme"))
    }

    @Test fun startsWithHelpAndShowsTheHitsOfAQuery() {
        repository.respond = { page(listOf(hit("a", 1, "Parking at the north lot"), hit("b", 2)), hasMore = false) }
        show()
        compose.onNodeWithTag(SearchTags.START).assertIsDisplayed()

        search("north")
        waitFor(SearchTags.row("a", 1))
        compose.onNodeWithTag(SearchTags.START).assertDoesNotExist()
        compose.onNodeWithTag(SearchTags.row("a", 1)).assertIsDisplayed().assertTextContains("Chat a", substring = true)
        compose.onNodeWithTag(SearchTags.row("b", 2)).assertIsDisplayed()
        compose.onNodeWithText("Parking at the north lot").assertIsDisplayed()
        assertEquals(listOf("north"), repository.queries)
    }

    @Test fun typingWaitsForAPauseAndSendsOnlyTheLastQuery() {
        repository.respond = { page(listOf(hit("a", 1)), hasMore = false) }
        show(SearchViewModel(repository))
        compose.onNodeWithTag(SearchTags.FIELD).performTextInput("s")
        compose.onNodeWithTag(SearchTags.FIELD).performTextInput("o")
        compose.onNodeWithTag(SearchTags.FIELD).performTextInput("l")
        waitFor(SearchTags.row("a", 1))
        assertEquals(listOf("sol"), repository.queries)
    }

    @Test fun clearingTheFieldEmptiesTheResultsWithoutARequest() {
        repository.respond = { page(listOf(hit("a", 1)), hasMore = false) }
        show()
        search("walk")
        waitFor(SearchTags.row("a", 1))

        compose.onNodeWithTag(SearchTags.CLEAR).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SearchTags.row("a", 1)).assertDoesNotExist()
        compose.onNodeWithTag(SearchTags.START).assertIsDisplayed()
        compose.onNodeWithTag(SearchTags.CLEAR).assertDoesNotExist()
        assertEquals(1, repository.queries.size)
    }

    @Test fun replacingTheTextWithSpacesClearsLikeTheButton() {
        repository.respond = { page(listOf(hit("a", 1)), hasMore = false) }
        show()
        search("walk")
        waitFor(SearchTags.row("a", 1))
        compose.onNodeWithTag(SearchTags.FIELD).performTextReplacement("   ")
        compose.waitForIdle()
        compose.onNodeWithTag(SearchTags.row("a", 1)).assertDoesNotExist()
        compose.onNodeWithTag(SearchTags.NO_RESULTS).assertDoesNotExist()
    }

    @Test fun aQueryWithoutHitsSaysSo() {
        show()
        search("zzz")
        waitFor(SearchTags.NO_RESULTS)
        compose.onNode(
            androidx.compose.ui.test.hasText("zzz", substring = true) and hasAncestorTag(SearchTags.NO_RESULTS),
        ).assertExists()
        compose.onNodeWithTag(SearchTags.START).assertDoesNotExist()
    }

    @Test fun aServerWithoutTheIndexExplainsInsteadOfSayingNoResults() {
        repository.respond = { page(emptyList(), hasMore = false, indexed = false) }
        show()
        search("q")
        waitFor(SearchTags.NOT_INDEXED)
        compose.onNodeWithTag(SearchTags.NO_RESULTS).assertDoesNotExist()
    }

    @Test fun aFailureShowsABannerWhoseRetryLoadsTheHits() {
        var failing = true
        repository.respond = {
            if (failing) throw ArchiveException(ApiError.Offline) else page(listOf(hit("a", 1)), hasMore = false)
        }
        show()
        search("q")
        waitFor(ErrorBannerTags.BANNER)
        compose.onNodeWithTag(SearchTags.NO_RESULTS).assertDoesNotExist()

        failing = false
        compose.onNodeWithTag(ErrorBannerTags.RETRY).performClick()
        waitFor(SearchTags.row("a", 1))
        compose.onNodeWithTag(ErrorBannerTags.BANNER).assertDoesNotExist()
    }

    @Test fun tappingAHitOpensItsChatAtTheMessage() {
        repository.respond = { page(listOf(hit("ref_1", 36)), hasMore = false) }
        val opened = mutableListOf<Route>()
        show(onOpen = { opened += it })
        search("solder")
        waitFor(SearchTags.row("ref_1", 36))
        compose.onNodeWithTag(SearchTags.row("ref_1", 36)).performClick()
        assertEquals(listOf<Route>(Route.Thread(ref = "ref_1", topicId = null, anchor = 36)), opened)
    }

    @Test fun theHitOpenBesideTheListIsSelected() {
        repository.respond = { page(listOf(hit("a", 1), hit("a", 2)), hasMore = false) }
        show(selected = Route.Thread("a", anchor = 2))
        search("q")
        waitFor(SearchTags.row("a", 2))
        compose.onNodeWithTag(SearchTags.row("a", 2)).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onNodeWithTag(SearchTags.row("a", 1)).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test fun rowsShowDeletedTranscriptAndTextlessHits() {
        repository.respond = {
            SearchPage(
                hasMore = false,
                indexed = true,
                results = listOf(
                    hit("a", 1).copy(isDeleted = true),
                    hit("a", 2, text = "").copy(matchedIn = "transcript"),
                    hit("a", 3, text = null),
                    hit("a", 4).copy(chat = SearchChat(ref = "a", title = "Mirela", accountDeletedAt = Instant.EPOCH)),
                    hit("a", 5).copy(senderName = "Reader", topicTitle = "Woodworking"),
                ),
            )
        }
        show()
        search("q")
        waitFor(SearchTags.row("a", 5))
        fun inRow(id: Long, tag: String) = compose.onNode(hasTestTag(tag) and hasAncestorTag(SearchTags.row("a", id)), useUnmergedTree = true)
        inRow(1, SearchTags.DELETED).assertExists()
        inRow(2, SearchTags.TRANSCRIPT).assertExists()
        inRow(2, SearchTags.NO_TEXT).assertDoesNotExist()
        inRow(3, SearchTags.NO_TEXT).assertExists()
        inRow(4, SearchTags.ACCOUNT_DELETED).assertExists()
        inRow(1, SearchTags.ACCOUNT_DELETED).assertDoesNotExist()
        compose.onNodeWithTag(SearchTags.row("a", 5)).assertTextContains("Reader", substring = true)
            .assertTextContains("Woodworking", substring = true)
    }

    @Test fun reachingTheEndLoadsTheNextPage() {
        repository.respond = { request ->
            if (request.second == 0) {
                page((1L..20L).map { hit("a", it) }, hasMore = true)
            } else {
                page((21L..25L).map { hit("a", it) }, hasMore = false)
            }
        }
        show()
        search("q")
        // Rows below the window are not composed, so wait for the first one, then scroll.
        waitFor(SearchTags.row("a", 1))
        compose.onNodeWithTag(SearchTags.LIST).performScrollToNode(hasTestTag(SearchTags.row("a", 20)))
        waitFor(SearchTags.row("a", 21))
        compose.onNodeWithTag(SearchTags.LIST).performScrollToNode(hasTestTag(SearchTags.row("a", 25)))
        assertEquals(listOf(0, 20), repository.offsets)
    }

    @Test fun queryResultsAndScrollSurviveRecreation() {
        repository.respond = { page((1L..40L).map { hit("a", it) }, hasMore = false) }
        val model = SearchViewModel(repository, debounceMs = 0)
        val restoration = StateRestorationTester(compose)
        var listState: LazyListState? = null
        restoration.setContent {
            Themed {
                val state = rememberLazyListState()
                listState = state
                SearchScreen(model, null, {}, listState = state)
            }
        }
        search("hike")
        waitFor(SearchTags.row("a", 1))
        compose.onNodeWithTag(SearchTags.LIST).performScrollToNode(hasTestTag(SearchTags.row("a", 30)))
        val before = checkNotNull(listState).firstVisibleItemIndex

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithTag(SearchTags.FIELD).assertTextContains("hike")
        compose.onNodeWithTag(SearchTags.row("a", 30)).assertExists()
        assertEquals(before, checkNotNull(listState).firstVisibleItemIndex)
        assertEquals("rotation asks the server nothing", 1, repository.queries.size)
    }

    @Test fun aNewSearchStartsAtItsFirstHit() {
        repository.respond = { request ->
            val ref = request.first
            page((1L..40L).map { hit(ref, it) }, hasMore = false)
        }
        val model = SearchViewModel(repository, debounceMs = 0)
        var listState: LazyListState? = null
        compose.setContent {
            Themed {
                val state = rememberLazyListState()
                listState = state
                SearchScreen(model, null, {}, listState = state)
            }
        }
        search("a")
        waitFor(SearchTags.row("a", 1))
        compose.onNodeWithTag(SearchTags.LIST).performScrollToNode(hasTestTag(SearchTags.row("a", 35)))
        assertTrue(checkNotNull(listState).firstVisibleItemIndex > 0)

        compose.onNodeWithTag(SearchTags.FIELD).performTextReplacement("b")
        waitFor(SearchTags.row("b", 1))
        compose.waitForIdle()
        assertEquals(0, checkNotNull(listState).firstVisibleItemIndex)
        compose.onNodeWithTag(SearchTags.row("b", 1)).assertIsDisplayed()
    }

    @Test fun theLastRowStaysAboveAShortWindow() {
        // A short window, as with the keyboard up: the list still scrolls to its last row.
        repository.respond = { page((1L..10L).map { hit("a", it) }, hasMore = false) }
        val model = SearchViewModel(repository, debounceMs = 0)
        compose.setContent { Themed { SearchScreen(model, null, {}, Modifier.height(320.dp)) } }
        search("q")
        waitFor(SearchTags.row("a", 1))
        compose.onNodeWithTag(SearchTags.LIST).performScrollToNode(hasTestTag(SearchTags.row("a", 10)))
        compose.onNodeWithTag(SearchTags.row("a", 10)).assertIsDisplayed()
    }

    private fun hasAncestorTag(tag: String) = androidx.compose.ui.test.hasAnyAncestor(hasTestTag(tag))

    @Composable
    private fun Themed(content: @Composable () -> Unit) = TGArchiveTheme(dynamicColor = false, content = content)

    private companion object {
        fun hit(ref: String, id: Long, text: String? = "hit $id") = SearchResult(
            id = id,
            date = Instant.parse("2026-10-01T10:00:00Z"),
            text = text,
            chat = SearchChat(ref = ref, title = "Chat $ref", type = "group"),
        )

        fun page(results: List<SearchResult>, hasMore: Boolean, indexed: Boolean = true) =
            SearchPage(hasMore = hasMore, indexed = indexed, results = results)
    }

    /** Answers searches with [respond], given `(query, offset)`; records every request. */
    private class FakeRepository : ArchiveRepository {
        @Volatile var respond: suspend (Pair<String, Int>) -> SearchPage = { page(emptyList(), hasMore = false) }
        private val requests: MutableList<Pair<String, Int>> = Collections.synchronizedList(mutableListOf())
        val queries: List<String> get() = synchronized(requests) { requests.map { it.first } }
        val offsets: List<Int> get() = synchronized(requests) { requests.map { it.second } }

        override suspend fun search(query: String, limit: Int, offset: Int): SearchPage {
            val request = query to offset
            requests += request
            return respond(request)
        }

        override suspend fun chats(limit: Int, offset: Int, search: String?, archived: Boolean?, folderId: Long?): ChatsPage =
            error("not used by search")
        override suspend fun chat(ref: String): Chat = error("not used by search")
        override suspend fun folders(): List<Folder> = error("not used by search")
        override suspend fun archivedCount(): Long = error("not used by search")
        override suspend fun topics(ref: String): List<Topic> = error("not used by search")
        override suspend fun messages(ref: String, limit: Int, cursor: Cursor, topicId: Long?): MessagePage =
            error("not used by search")
        override suspend fun stats(): ArchiveStats = error("not used by search")
        override fun source(request: MediaRequest): MediaSource = MediaSource.Missing
    }
}
