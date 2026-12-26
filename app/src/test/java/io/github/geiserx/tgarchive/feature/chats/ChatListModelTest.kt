package io.github.geiserx.tgarchive.feature.chats

import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.RETRY_SHOWS_MS
import io.github.geiserx.tgarchive.api.model.ChatsPage
import io.github.geiserx.tgarchive.api.model.Folder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatListModelTest {
    /**
     * The model's scope on the test clock. Not `backgroundScope`: advanceUntilIdle
     * does not wait for background work, so loads would never finish.
     */
    private fun TestScope.modelScope() = CoroutineScope(StandardTestDispatcher(testScheduler))

    private fun TestScope.model(repo: FakeListRepository, archived: Boolean = false) =
        ChatListModel(repo, archived, modelScope()) { elapsed }

    private var elapsed = 0L

    @Test fun comingBackDoesNotAskAgainDuringAPauseTheServerAskedFor() = runTest {
        val busy = ApiError.TooManyRequests(until = 90_000)
        val repo = FakeListRepository(chats = { throw ArchiveException(busy) })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        elapsed = 89_999
        model.open(ChatQuery())
        advanceUntilIdle()
        assertEquals(1, repo.calls.size)
        assertEquals("the banner stays", busy, model.state.value.error)
        elapsed = 90_000
        model.open(ChatQuery())
        advanceUntilIdle()
        assertEquals(2, repo.calls.size)
    }

    private fun refs(model: ChatListModel) = model.state.value.chats.map { it.ref }

    @Test fun theFirstPageLoadsFiftyWithTheArchivedCountAndFolders() = runTest {
        val repo = FakeListRepository(
            chats = { page("a", "b", hasMore = true) },
            archivedCount = { 3 },
            folders = { listOf(Folder(1, "Work", "💼")) },
        )
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        val state = model.state.value
        assertEquals(listOf(ChatsCall(50, 0, null, false, null)), repo.calls)
        assertEquals(listOf("a", "b"), refs(model))
        assertTrue(state.hasMore)
        assertEquals(3L, state.archivedCount)
        assertEquals(listOf(Folder(1, "Work", "💼")), state.folders)
        assertEquals(ChatQuery(), state.appliedQuery)
        assertFalse(state.loading)
    }

    @Test fun leavingTheTabClearsTheSearchButOpeningAChatDoesNot() = runTest {
        val repo = FakeListRepository(chats = { if (it.search == null) page("a", "b") else page() })
        val model = model(repo)
        model.shown(0)
        model.open(ChatQuery())
        advanceUntilIdle()
        model.searchText = "zebra"
        model.open(ChatQuery("zebra"))
        advanceUntilIdle()
        assertEquals(emptyList<String>(), refs(model))
        assertTrue("the list goes to its top for the search", model.takeStartOver())
        // A chat opened and closed: the list shows again, on the same visit.
        model.shown(0)
        assertEquals("zebra", model.searchText)
        assertEquals("zebra", model.state.value.appliedQuery?.search)
        assertFalse(model.takeStartOver())
        model.shown(1)
        assertTrue("the rows without the search start at the top", model.takeStartOver())
        assertFalse("only once", model.takeStartOver())
        assertEquals("", model.searchText)
        assertNull("no old No Results until the chats are back", model.state.value.appliedQuery)
        model.open(ChatQuery())
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), refs(model))
        // Without a search the rows stay, and nothing loads again.
        val calls = repo.calls.size
        model.shown(2)
        assertFalse(model.takeStartOver())
        model.open(ChatQuery())
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), refs(model))
        assertEquals(calls, repo.calls.size)
    }

    @Test fun foldersOfTwoAccountsWithOneIdAreOneCombinedFilter() = runTest {
        val repo = FakeListRepository(
            chats = { page("a") },
            folders = {
                listOf(Folder(2, "Work", "💼", 1, 4), Folder(3, "News", null, 2, 7), Folder(2, "Family", "🏠", 5, 9))
            },
        )
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        assertEquals(
            listOf(Folder(2, "Work + Family", null, 1, null), Folder(3, "News", null, 2, 7)),
            model.state.value.folders,
        )
    }

    @Test fun combinedUntitledFoldersKeepTheirEmoticons() {
        assertEquals(
            listOf(Folder(2, "💼 + 🏠", null, null, null)),
            listOf(Folder(2, null, "💼"), Folder(2, " ", "🏠")).sharedIdsCombined(),
        )
        // An untitled member is still named by its emoticon next to a titled one.
        assertEquals(
            listOf(Folder(3, "Work + 🏠", null, null, null)),
            listOf(Folder(3, "Work", "💼"), Folder(3, null, "🏠")).sharedIdsCombined(),
        )
    }

    @Test fun aFailedSideRequestNeverHidesTheChats() = runTest {
        val repo = FakeListRepository(
            chats = { page("a") },
            archivedCount = { throw ArchiveException(ApiError.Offline) },
            folders = { throw ArchiveException(ApiError.Http(500)) },
        )
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        assertEquals(listOf("a"), refs(model))
        assertNull(model.state.value.error)
        assertEquals(0L, model.state.value.archivedCount)
    }

    @Test fun theArchivedListAndFilteredListsAskForNoSideData() = runTest {
        val repo = FakeListRepository(chats = { page("a") }, archivedCount = { 9 })
        val archived = model(repo, archived = true)
        archived.open(ChatQuery(folderId = 4))
        advanceUntilIdle()
        // The archived list drops the folder and never asks for folders or the count.
        assertEquals(ChatsCall(50, 0, null, true, null), repo.calls.single())
        assertEquals(0, repo.sideCalls)

        // A search on the main list asks for neither either.
        val main = model(repo)
        main.open(ChatQuery(search = "bo"))
        advanceUntilIdle()
        assertEquals(ChatsCall(50, 0, "bo", false, null), repo.calls.last())
        assertEquals(0, repo.sideCalls)
    }

    @Test fun aRestoredFolderFilterLoadsTheFoldersButNotTheCount() = runTest {
        // Process death keeps the saved folder id; a fresh model knows no folders.
        val repo = FakeListRepository(
            chats = { page("work") },
            archivedCount = { 9 },
            folders = { listOf(Folder(4, "Work", null)) },
        )
        val model = model(repo)
        model.open(ChatQuery(folderId = 4))
        advanceUntilIdle()
        assertEquals(ChatsCall(50, 0, null, false, 4), repo.calls.single())
        assertEquals(listOf(Folder(4, "Work", null)), model.state.value.folders)
        assertEquals(0L, model.state.value.archivedCount)
        assertEquals(1, repo.sideCalls)
        // Once known, another folder does not ask again.
        model.open(ChatQuery(folderId = 5))
        advanceUntilIdle()
        assertEquals(1, repo.sideCalls)
    }

    @Test fun aSlowSideRequestNeverHoldsBackTheChats() = runTest {
        val side = CompletableDeferred<Unit>()
        val repo = FakeListRepository(
            chats = { page("a") },
            archivedCount = { 2 },
            folders = { listOf(Folder(1, "Work", null)) },
        )
        repo.sideGate = side
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        assertEquals(listOf("a"), refs(model))
        assertFalse(model.state.value.loading)
        assertEquals(0L, model.state.value.archivedCount)
        side.complete(Unit)
        advanceUntilIdle()
        assertEquals(2L, model.state.value.archivedCount)
        assertEquals(listOf(Folder(1, "Work", null)), model.state.value.folders)
    }

    @Test fun aSideAnswerForAReplacedLoadIsDropped() = runTest {
        val side = CompletableDeferred<Unit>()
        var count = 1L
        val repo = FakeListRepository(chats = { page("a") }, archivedCount = { count })
        repo.sideGate = side
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        // A refresh replaces the side load still waiting.
        repo.sideGate = null
        count = 5
        model.refresh()
        advanceUntilIdle()
        assertEquals(5L, model.state.value.archivedCount)
        count = 1
        side.complete(Unit)
        advanceUntilIdle()
        assertEquals(5L, model.state.value.archivedCount)
    }

    @Test fun typingWaitsForAPauseAndOnlyTheLastQueryLoads() = runTest {
        val repo = FakeListRepository(chats = { page("x") })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        model.open(ChatQuery("bo"))
        advanceTimeBy(200)
        model.open(ChatQuery("book "))
        advanceTimeBy(ChatListModel.DEBOUNCE_MS - 1)
        runCurrent()
        assertEquals(1, repo.calls.size)
        advanceTimeBy(2)
        runCurrent()
        advanceUntilIdle()
        // Trimmed, and "bo" never went out.
        assertEquals(listOf(null, "book"), repo.calls.map { it.search })
        assertEquals(ChatQuery("book"), model.state.value.appliedQuery)
    }

    @Test fun aFolderChangeLoadsAtOnce() = runTest {
        val repo = FakeListRepository(chats = { page("x") })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        model.open(ChatQuery(folderId = 2))
        runCurrent()
        assertEquals(2L, repo.calls.last().folderId)
    }

    @Test fun onlyTheRowsOfAnotherFolderOrSearchStartAtTheTop() = runTest {
        val repo = FakeListRepository(chats = { page("x${it.offset}", hasMore = it.offset < 2) })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        assertFalse("the first rows of all", model.takeStartOver())
        model.loadMore()
        advanceUntilIdle()
        model.refresh()
        advanceUntilIdle()
        model.open(ChatQuery())
        advanceUntilIdle()
        assertEquals(3, repo.calls.size)
        assertFalse("a next page, a refresh and a way back", model.takeStartOver())
        for (query in listOf(ChatQuery(folderId = 2), ChatQuery("x", 2), ChatQuery("x"), ChatQuery())) {
            model.open(query)
            runCurrent()
            if (query == ChatQuery("x", 2)) assertFalse("the old rows still show", model.takeStartOver())
            advanceUntilIdle()
            assertTrue("$query", model.takeStartOver())
            assertFalse("only once", model.takeStartOver())
        }
    }

    @Test fun reopeningTheShownQueryKeepsThePagesAndSendsNothing() = runTest {
        val repo = FakeListRepository(chats = { page("a") })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        model.open(ChatQuery("  "))
        advanceUntilIdle()
        assertEquals(1, repo.calls.size)
    }

    @Test fun theNextPageAppendsAndARepeatedRefShowsOnce() = runTest {
        val repo = FakeListRepository(chats = { call ->
            if (call.offset == 0) page("a", "b", hasMore = true) else page("b", "c", "c", hasMore = false)
        })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(2, repo.calls.last().offset)
        assertEquals(listOf("a", "b", "c"), refs(model))
        assertEquals(5, model.state.value.nextOffset)
        assertFalse(model.state.value.hasMore)
        // No more pages: nothing else goes out.
        model.loadMore()
        advanceUntilIdle()
        assertEquals(2, repo.calls.size)
    }

    @Test fun aPageOfRepeatsStillMovesTheOffsetOn() = runTest {
        val repo = FakeListRepository(chats = { call ->
            when (call.offset) {
                0 -> page("a", "b", hasMore = true)
                2 -> page("a", "b", hasMore = true)
                else -> page("c")
            }
        })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        // No new rows, but the offset counts what the server sent.
        assertEquals(listOf("a", "b"), refs(model))
        assertEquals(4, model.state.value.nextOffset)
        assertTrue(model.state.value.hasMore)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(0, 2, 4), repo.calls.map { it.offset })
        assertEquals(listOf("a", "b", "c"), refs(model))
    }

    @Test fun anEmptyPageEndsTheListEvenWhenTheServerSaysMore() = runTest {
        val repo = FakeListRepository(chats = { call ->
            if (call.offset == 0) page("a", hasMore = true) else ChatsPage(emptyList(), hasMore = true)
        })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertFalse(model.state.value.hasMore)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(2, repo.calls.size)
    }

    @Test fun retryAfterAFailedRefreshWithRowsLoadsTheFirstPage() = runTest {
        var fail = false
        var first = listOf("a", "b")
        val repo = FakeListRepository(
            chats = { call ->
                if (fail) throw ArchiveException(ApiError.Offline)
                if (call.offset == 0) ChatsPage(first.map { chat(it) }, hasMore = true) else page("z")
            },
            archivedCount = { 1 },
        )
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        fail = true
        model.refresh()
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), refs(model))
        assertEquals(ApiError.Offline, model.state.value.error)
        fail = false
        first = listOf("new", "a")
        val sideBefore = repo.sideCalls
        model.retry()
        assertTrue("the rows stay, so the pull indicator shows the try", model.state.value.refreshing)
        advanceUntilIdle()
        // The refresh is retried: offset zero, with the side requests, not the next page.
        assertEquals(0, repo.calls.last().offset)
        assertEquals(listOf("new", "a"), refs(model))
        assertEquals(sideBefore + 2, repo.sideCalls)
        assertNull(model.state.value.error)
    }

    @Test fun aFailedRefreshKeepsTheRowsAndAFailedNewQueryShowsNone() = runTest {
        var fail = false
        val repo = FakeListRepository(chats = { if (fail) throw ArchiveException(ApiError.Offline) else page("a") })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        fail = true
        model.refresh()
        advanceUntilIdle()
        assertEquals(listOf("a"), refs(model))
        assertEquals(ApiError.Offline, model.state.value.error)

        model.open(ChatQuery(folderId = 1))
        advanceUntilIdle()
        assertEquals(emptyList<String>(), refs(model))
        assertEquals(ApiError.Offline, model.state.value.error)
    }

    @Test fun retryLoadsTheFailedPage() = runTest {
        var fail = false
        val repo = FakeListRepository(chats = { call ->
            if (fail) throw ArchiveException(ApiError.Timeout)
            if (call.offset == 0) page("a", hasMore = true) else page("b")
        })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        fail = true
        model.loadMore()
        advanceUntilIdle()
        assertEquals(ApiError.Timeout, model.state.value.error)
        // An error stops automatic paging until Retry.
        model.loadMore()
        advanceUntilIdle()
        assertEquals(2, repo.calls.size)
        fail = false
        model.retry()
        advanceUntilIdle()
        assertEquals(1, repo.calls.last().offset)
        assertEquals(listOf("a", "b"), refs(model))
        assertNull(model.state.value.error)
    }

    @Test fun retryAfterAFirstPageFailureLoadsTheFirstPage() = runTest {
        var fail = true
        val repo = FakeListRepository(chats = { if (fail) throw ArchiveException(ApiError.Offline) else page("a") })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        assertEquals(ApiError.Offline, model.state.value.error)
        fail = false
        model.retry()
        advanceUntilIdle()
        assertEquals(0, repo.calls.last().offset)
        assertEquals(listOf("a"), refs(model))
    }

    @Test fun anEndedSessionShowsNoError() = runTest {
        val repo = FakeListRepository(chats = { throw ArchiveException(ApiError.SessionEnded) })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        assertNull(model.state.value.error)
    }

    @Test fun anAnswerForAReplacedQueryIsDropped() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeListRepository(chats = { call -> page(if (call.folderId == 1L) "old" else "new") })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        repo.gate = gate
        model.open(ChatQuery(folderId = 1))
        runCurrent()
        model.open(ChatQuery(folderId = 2))
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("new"), refs(model))
        assertEquals(ChatQuery(folderId = 2), model.state.value.appliedQuery)
        assertFalse(model.state.value.loading)
    }

    @Test fun refreshShowsThePullIndicatorOnlyWhileItRuns() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeListRepository(chats = { page("a") })
        val model = model(repo)
        model.open(ChatQuery())
        advanceUntilIdle()
        assertFalse(model.state.value.refreshing)
        repo.gate = gate
        model.refresh()
        runCurrent()
        assertTrue(model.state.value.refreshing)
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(model.state.value.refreshing)
    }

    @Test fun uniqueKeepsTheFirstOfEachRef() {
        assertEquals(listOf("a", "b"), ChatListModel.unique(page("a", "b", "a").chats).map { it.ref })
        assertEquals(emptyList<String>(), ChatListModel.unique(ChatsPage(emptyList()).chats).map { it.ref })
    }

    @Test fun aRetryThatFailsAtOnceStillShowsThatItTries() = runTest {
        val model = model(FakeListRepository(chats = { throw ArchiveException(ApiError.Offline) }))
        model.open(ChatQuery())
        advanceUntilIdle()
        model.retry()
        advanceTimeBy(RETRY_SHOWS_MS - 100)
        runCurrent()
        assertNull(model.state.value.error)
        assertTrue(model.state.value.loading)
        advanceUntilIdle()
        assertEquals(ApiError.Offline, model.state.value.error)
    }
}
