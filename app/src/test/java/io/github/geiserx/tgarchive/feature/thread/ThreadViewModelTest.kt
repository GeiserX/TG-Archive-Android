package io.github.geiserx.tgarchive.feature.thread

import androidx.compose.runtime.saveable.SaverScope
import io.github.geiserx.tgarchive.api.*
import io.github.geiserx.tgarchive.api.model.*
import io.github.geiserx.tgarchive.ui.navigation.Route
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThreadViewModelTest {
    private val main = StandardTestDispatcher()
    private val repo = TestRepository()
    private fun model(anchor: Long? = null) = ThreadViewModel(repo, Route.Thread("opaque", 70, anchor), main)
    private fun page(vararg ids: Long, dropped: Int = 0) =
        MessagePage(ids.map { Message(it, Instant.ofEpochSecond(it)) }, dropped)

    @Before fun setup() = Dispatchers.setMain(main)
    @After fun cleanup() = Dispatchers.resetMain()

    @Test fun manualPositionReopensItsPageAfterProcessDeath() = runTest(main) {
        val original = ThreadViewport(manual = true, top = 80, offset = 13)
        val saved = with(ThreadViewport.Saver) { SaverScope { true }.save(original) }
        val restored = checkNotNull(ThreadViewport.Saver.restore(checkNotNull(saved)))
        val model = model()
        repo.respond = { cursor ->
            when (cursor) {
                Cursor.BeforeId(81) -> page(80, 79)
                Cursor.After(80) -> page(82, 81)
                else -> page(200, 199)
            }
        }
        model.open(restored.manualTop)
        advanceUntilIdle()
        assertEquals(listOf(Cursor.BeforeId(81), Cursor.After(80)), repo.calls)
        assertEquals(1, model.state.value.window.indexOf(80))
        assertEquals(13, restored.offset)
        assertNull(model.state.value.placement?.anchor)
    }

    @Test fun restoredManualScrollTakesPriorityOverSearchEvenOnRetry() = runTest(main) {
        val model = model(20)
        repo.respond = { throw ArchiveException(ApiError.Offline) }
        model.open(restoredTop = 80)
        advanceUntilIdle()
        assertNull(model.state.value.placement)
        repo.respond = { if (it is Cursor.After) page(81) else page(80) }
        model.retry()
        advanceUntilIdle()
        model.open(restoredTop = 80)
        advanceUntilIdle()
        assertEquals(listOf(Cursor.BeforeId(81), Cursor.BeforeId(81), Cursor.After(80)), repo.calls)
        assertEquals(Placement(1, null), model.state.value.placement)
        assertNull(ThreadViewport(manual = false, top = 80).manualTop)
    }

    @Test fun anchorLoadsContextOnceAndKeepsTopicOnBothEdges() = runTest(main) {
        val model = model(80)
        repo.respond = { cursor ->
            when (cursor) {
                Cursor.BeforeId(81) -> page(80, 79, dropped = 48)
                Cursor.After(80) -> page(82, 81, dropped = 48)
                is Cursor.Before -> page(78)
                Cursor.After(82) -> page(83)
                else -> error("unexpected cursor")
            }
        }
        model.open()
        model.open()
        advanceUntilIdle()
        model.open()
        assertEquals(Placement(1, 80), model.state.value.placement)
        assertTrue(model.state.value.showsSenders)
        model.older()
        model.newer()
        advanceUntilIdle()
        model.newer()
        advanceUntilIdle()
        assertEquals(listOf(78L, 79L, 80L, 81L, 82L, 83L), model.state.value.window.messages.map { it.id })
        assertEquals(listOf(Cursor.BeforeId(81), Cursor.After(80), Cursor.Before(Instant.ofEpochSecond(79), 79),
            Cursor.After(82)), repo.calls)
        assertEquals(1, repo.metadataCalls)
    }

    @Test fun failedNewerContextKeepsHitAndRetryDoesNotRepeatFirstRequest() = runTest(main) {
        val model = model(80)
        repo.respond = { if (it is Cursor.After) throw ArchiveException(ApiError.Offline) else page(80) }
        model.open()
        advanceUntilIdle()
        assertEquals(Load.Newer, model.state.value.failed)
        assertEquals(80L, model.state.value.placement?.anchor)
        repo.respond = { page(81) }
        model.retry()
        advanceUntilIdle()
        assertNull(model.state.value.error)
        assertEquals(listOf(Cursor.BeforeId(81), Cursor.After(80), Cursor.After(80)), repo.calls)
    }

    @Test fun replyWithinWindowRepositionsAndLatestReplacesInsteadOfLeavingAGap() = runTest(main) {
        val model = model()
        repo.respond = { page(20, 19) }
        model.open()
        advanceUntilIdle()
        model.jumpTo(19)
        assertEquals(Placement(2, 19), model.state.value.placement)
        assertEquals(1, repo.calls.size)
        repo.respond = { if (it is Cursor.BeforeId) page(4, 3) else page(5) }
        model.jumpTo(4)
        advanceUntilIdle()
        assertEquals(Placement(3, 4), model.state.value.placement)
        repo.respond = { throw ArchiveException(ApiError.Timeout) }
        model.latest()
        advanceUntilIdle()
        assertEquals(Load.Open(null), model.state.value.failed)
        repo.respond = { page(25) }
        model.retry()
        advanceUntilIdle()
        assertEquals(Placement(4, null), model.state.value.placement)
        assertEquals(25L, model.state.value.window.messages.single().id)
    }

    @Test fun missingHitAndOverflowFallbackWithOptionalMetadata() = runTest(main) {
        repo.metadataError = ApiError.Offline
        repo.respond = { if (it is Cursor.BeforeId) page() else page(3) }
        for (id in listOf(2L, Long.MAX_VALUE)) {
            val model = model(id)
            model.open()
            advanceUntilIdle()
            assertEquals(Placement(1, null), model.state.value.placement)
            assertNull(model.state.value.error)
        }
        assertEquals(listOf(Cursor.BeforeId(3), Cursor.Newest, Cursor.Newest), repo.calls)
    }

    @Test fun stalledOlderPageRetriesSameCursorAnd404ClosesThread() = runTest(main) {
        val model = model()
        repo.respond = { page(55, dropped = 49) }
        model.open()
        advanceUntilIdle()
        model.older()
        advanceUntilIdle()
        assertEquals(ApiError.Decoding, model.state.value.error)
        repo.respond = { throw ArchiveException(ApiError.NotFound) }
        model.retry()
        advanceUntilIdle()
        assertEquals(repo.calls[1], repo.calls[2])
        assertTrue(model.state.value.unavailable)
        assertTrue(model.state.value.window.messages.isEmpty())
    }

    @Test fun cancellationNeitherShowsAnErrorNorStrandsLoading() = runTest(main) {
        val model = model()
        repo.respond = { throw CancellationException() }
        model.open()
        advanceUntilIdle()
        assertNull(model.state.value.error)
        assertNull(model.state.value.loading)
        repo.respond = { awaitCancellation() }
        model.open()
        runCurrent()
        repo.respond = { page(99) }
        model.latest()
        advanceUntilIdle()
        assertEquals(99L, model.state.value.window.messages.single().id)
        assertNull(model.state.value.error)
    }

    @Test fun aTopicFindsItsNameAndAFailureCostsNothingElse() = runTest(main) {
        repo.respond = { page(20) }
        val named = model()
        named.open()
        advanceUntilIdle()
        assertEquals("Routes", named.state.value.topic?.title)

        repo.topicsError = ApiError.Offline
        val unnamed = model()
        unnamed.open()
        advanceUntilIdle()
        assertNull(unnamed.state.value.topic)
        assertNull(unnamed.state.value.error)
        assertEquals(listOf(20L), unnamed.state.value.window.messages.map { it.id })
    }

    @Test fun aRetryHidesTheErrorLongEnoughToBeSeen() = runTest(main) {
        val model = model()
        repo.respond = { throw ArchiveException(ApiError.Offline) }
        model.open()
        advanceUntilIdle()
        model.retry()
        advanceTimeBy(RETRY_SHOWS_MS - 100)
        runCurrent()
        assertNull(model.state.value.error)
        advanceUntilIdle()
        assertEquals(ApiError.Offline, model.state.value.error)
    }

    /** Pages as the server does: two cursors go by date, two by ID. */
    private fun serve(rows: List<Message>) {
        val byDate = rows.sortedWith(compareByDescending(Message::date).thenByDescending(Message::id))
        repo.respond = { cursor ->
            val page = when (cursor) {
                Cursor.Newest -> byDate
                is Cursor.Before -> byDate.filter { it.date < cursor.date || it.date == cursor.date && it.id < cursor.id }
                is Cursor.BeforeId -> rows.filter { it.id < cursor.id }.sortedByDescending(Message::id)
                is Cursor.After -> rows.filter { it.id > cursor.id }.sortedBy(Message::id)
            }
            MessagePage(page.take(PageSize), 0)
        }
    }

    private fun TestScope.assertEveryMessageLoads(rows: List<Message>, hit: Long) {
        serve(rows)
        for (olderFirst in listOf(true, false)) {
            repo.calls.clear()
            val model = model(hit)
            model.open()
            advanceUntilIdle()
            while (model.state.value.window.run { hasOlder || hasNewer }) {
                assertTrue("paging ends: ${repo.calls}", repo.calls.size < 12)
                assertNull(model.state.value.error)
                val window = model.state.value.window
                if (window.hasOlder && (olderFirst || !window.hasNewer)) model.older() else model.newer()
                advanceUntilIdle()
            }
            assertEquals(rows.map { it.id }.sorted(), model.state.value.window.messages.map { it.id }.sorted())
            assertEquals("no page is asked for twice", repo.calls.distinct(), repo.calls)
        }
    }

    @Test fun anOlderPageWithHighIdsHidesNoNewerMessage() = runTest(main) {
        // The page by date before the hit brings 85 to 104. The rows 7 to 84 are newer than the hit.
        val rows = (1L..104L).map { id ->
            val date = when (id) {
                3L -> 1_500L
                in 1L..6L -> 1_000 + id
                in 7L..84L -> 2_000 + id
                else -> id
            }
            Message(id, Instant.ofEpochSecond(date))
        }
        assertEveryMessageLoads(rows, hit = 6)
    }

    @Test fun aNewerPageWithAnOldDateHidesNoOlderMessage() = runTest(main) {
        // The page by ID after the hit brings 161, which is older than 11 to 110. None of those is loaded yet.
        val rows = (1L..160L).map { Message(it, Instant.ofEpochSecond(it * 10)) } + Message(161, Instant.ofEpochSecond(105))
        assertEveryMessageLoads(rows, hit = 160)
    }

    @Test fun aLongReadOfImportedRowsStillReachesTheOlderMessages() = runTest(main) {
        // 201 to 1200 are older than everything else, so the window drops the first of them when it is full.
        val rows = (1L..1_200L).map { Message(it, Instant.ofEpochSecond(if (it <= 200) it else it - 1_300)) }
        serve(rows)
        val model = model(200)
        model.open()
        advanceUntilIdle()
        while (model.state.value.window.hasNewer) {
            assertTrue("paging ends: ${repo.calls}", repo.calls.size < 25)
            model.newer()
            advanceUntilIdle()
        }
        assertEquals(RetainedRows, model.state.value.window.messages.size)
        assertEquals(251L, model.state.value.window.messages.first().id)
        // Not before 251, the first row held: that would skip 1 to 150.
        assertEquals(Cursor.Before(Instant.ofEpochSecond(151), 151), model.state.value.window.older)
        val loaded = mutableSetOf<Long>()
        repeat(3) {
            model.older()
            advanceUntilIdle()
            assertNull(model.state.value.error)
            loaded += model.state.value.window.messages.map { it.id }
        }
        assertEquals(emptyList<Long>(), (1L..150L).filter { it !in loaded })
    }

    private fun reacted(id: Long, vararg emoji: String) =
        Message(id, Instant.ofEpochSecond(id), reactions = emoji.map { Reaction(it, 1) })

    @Test fun customEmojiAreNamedOnceAndAFailureCostsTheNameOnly() = runTest(main) {
        val model = model()
        repo.respond = { cursor ->
            if (cursor == Cursor.Newest) MessagePage((151L..200L).map { reacted(it, "custom_1", "custom_2", "🔥", "custom_x") }, 0)
            else MessagePage(listOf(reacted(1, "custom_1", "custom_3")), 0)
        }
        repo.emoji = { ids -> ids.associateWith { CustomEmoji(if (it == "1") "☀️" else null) } }
        model.open()
        advanceUntilIdle()
        assertEquals(listOf(listOf("1", "2")), repo.emojiCalls)
        assertEquals(mapOf("1" to "☀️"), model.state.value.emoji)
        repo.emoji = { throw ArchiveException(ApiError.NotFound) }
        model.older()
        advanceUntilIdle()
        assertEquals(listOf(listOf("1", "2"), listOf("3")), repo.emojiCalls)
        assertEquals(mapOf("1" to "☀️"), model.state.value.emoji)
        assertEquals(51, model.state.value.window.messages.size)
        assertNull(model.state.value.error)
        assertFalse(model.state.value.unavailable)
    }

    @Test fun aFailedBatchOfCustomEmojiIsAskedAgainWithTheNextPage() = runTest(main) {
        val all = (1..CUSTOM_EMOJI_IDS + 1).map { "$it" }
        val model = model()
        repo.respond = { cursor ->
            if (cursor == Cursor.Newest) MessagePage(
                (151L..200L).map { reacted(it, *(if (it == 151L) all.map { id -> "custom_$id" } else emptyList()).toTypedArray()) }, 0,
            )
            else MessagePage(listOf(reacted(1)), 0)
        }
        repo.emoji = { throw ArchiveException(ApiError.Offline) }
        model.open()
        advanceUntilIdle()
        assertEquals(listOf(all.take(CUSTOM_EMOJI_IDS)), repo.emojiCalls)
        repo.emoji = { ids -> ids.associateWith { CustomEmoji("☀️") } }
        model.older()
        advanceUntilIdle()
        assertEquals(all.chunked(CUSTOM_EMOJI_IDS), repo.emojiCalls.drop(1))
        assertEquals(all.toSet(), model.state.value.emoji.keys)
    }

    private class TestRepository : ArchiveRepository {
        val emojiCalls = mutableListOf<List<String>>()
        var emoji: (List<String>) -> Map<String, CustomEmoji> = { emptyMap() }

        override suspend fun customEmoji(ids: List<String>): Map<String, CustomEmoji> {
            emojiCalls += ids
            return emoji(ids)
        }

        val calls = mutableListOf<Cursor>()
        var metadataCalls = 0
        var metadataError: ApiError? = null
        var topicsError: ApiError? = null
        lateinit var respond: suspend (Cursor) -> MessagePage

        override suspend fun chat(ref: String): Chat {
            metadataCalls++
            metadataError?.let { throw ArchiveException(it) }
            return Chat(ref, type = "supergroup")
        }

        override suspend fun messages(ref: String, limit: Int, cursor: Cursor, topicId: Long?): MessagePage {
            assertEquals("opaque", ref)
            assertEquals(70L, topicId)
            assertEquals(50, limit)
            calls += cursor
            return respond(cursor)
        }

        override suspend fun chats(limit: Int, offset: Int, search: String?, archived: Boolean?, folderId: Long?) = error("unused")
        override suspend fun folders() = error("unused")
        override suspend fun archivedCount() = error("unused")
        override suspend fun topics(ref: String): List<Topic> {
            topicsError?.let { throw ArchiveException(it) }
            return listOf(Topic(id = 1, title = "General"), Topic(id = 70, title = "Routes"))
        }
        override suspend fun search(query: String, limit: Int, offset: Int) = error("unused")
        override suspend fun stats() = error("unused")
        override fun source(request: MediaRequest) = error("unused")
    }
}
