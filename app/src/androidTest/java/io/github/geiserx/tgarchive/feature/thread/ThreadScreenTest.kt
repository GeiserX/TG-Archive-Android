package io.github.geiserx.tgarchive.feature.thread

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.*
import io.github.geiserx.tgarchive.api.model.*
import io.github.geiserx.tgarchive.feature.thread.cells.CellContext
import io.github.geiserx.tgarchive.session.Role
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.shared.ErrorBannerTags
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ThreadScreenTest {
    @get:Rule val compose = createComposeRule()
    private val repo = FakeThread()
    private val playback = FakePlayback()
    private val session = Session(7, repo, null, null, Role.VIEWER, false, true)
    private val wide = mutableStateOf(false)
    private var closed = false
    private var unavailable = false

    private fun label(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun render(anchor: Long? = null, known: Chat? = null, topic: Topic? = null) {
        compose.setContent {
            TGArchiveTheme(darkTheme = true, dynamicColor = false) {
                Box(if (wide.value) Modifier.size(520.dp, 320.dp) else Modifier.size(340.dp, 520.dp)) {
                    ThreadScreen(
                        session, Route.Thread("chat", topicId = 8, anchor = anchor), {}, null,
                        { closed = true }, playback, known = known, topic = topic, onUnavailable = { unavailable = true },
                    )
                }
            }
        }
    }

    private fun assertVisible(id: Long) {
        val matcher = hasTestTag("message.$id")
        compose.waitUntil(5000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(matcher).assertIsDisplayed()
    }

    @Test fun hitSurvivesRepeatedResizeAndReplyOpensOutsideWindow() {
        render(anchor = 100)
        assertVisible(100)
        compose.onNodeWithTag("message.100").assertIsSelected()
        repeat(4) {
            compose.runOnIdle { wide.value = !wide.value }
            assertVisible(100)
        }
        compose.onNodeWithTag("reply.20").performClick()
        assertVisible(20)
        compose.onNodeWithTag("message.20").assertIsSelected()
        assertTrue(repo.requests.contains(Cursor.BeforeId(21)))
        compose.onNodeWithContentDescription(label(R.string.chat_jump_to_latest)).performClick()
        assertVisible(200)
        assertTrue(repo.requests.contains(Cursor.Newest))
    }

    @Test fun aTopicIsTheTitleWithItsGroupUnderIt() {
        // From a search hit or after a restart, only the route is known.
        repo.topicName = "Routes"
        render()
        assertVisible(200)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Routes").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(ThreadHeaderTags.SUBTITLE, useUnmergedTree = true).assertTextEquals("Group")
    }

    @Test fun theNameStaysInItsPlaceWhileTheHeaderFills() {
        val chat = mutableStateOf<Chat?>(null)
        compose.setContent { TGArchiveTheme { ThreadHeader(chat.value, "Routes", {}) } }
        fun place() = compose.onNodeWithText("Routes", useUnmergedTree = true).fetchSemanticsNode().positionInRoot
        val first = place()
        // A search hit has no member count, so the second line can come last.
        for (step in listOf(Chat("chat", "supergroup"), Chat("chat", "supergroup", title = "Group", participantsCount = 3))) {
            compose.runOnIdle { chat.value = step }
            assertEquals("$step", first, place())
        }
    }

    @Test fun theNameFromTheListShowsWhileTheThreadLoadsAndWhenItFails() {
        repo.chatFailure = ApiError.Offline
        repo.failure = ApiError.Offline
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        render(known = Chat("chat", "supergroup", title = "Group"), topic = Topic(id = 8, title = "Routes"))
        fun assertNamed() {
            compose.onNodeWithText("Routes", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag(ThreadHeaderTags.SUBTITLE, useUnmergedTree = true).assertTextEquals("Group")
        }
        assertNamed()
        gate.complete(Unit)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(ErrorBannerTags.BANNER).fetchSemanticsNodes().isNotEmpty() }
        assertNamed()
    }

    @Test fun aHitInATallAlbumShowsItsOwnPicture() {
        repo.album = 91L..100L
        render(anchor = 100)
        assertWhole(100)
        repeat(2) {
            compose.runOnIdle { wide.value = !wide.value }
            assertWhole(100)
        }
    }

    @Test fun aReplyToTheLastPictureOfATallAlbumShowsIt() {
        repo.album = 11L..20L
        render(anchor = 100)
        assertVisible(100)
        compose.onNodeWithTag("reply.20").performClick()
        assertWhole(20)
    }

    @Test fun aTargetKeepsItsPlaceWhenPagingCompletesItsAlbum() {
        // The first page starts at 151, in the middle of the album.
        repo.album = 146L..155L
        repo.reply = 200L to 155L
        render()
        assertVisible(200)
        compose.onNodeWithTag("reply.155").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("message.146").fetchSemanticsNodes().isNotEmpty() }
        assertWhole(155)
    }

    @Test fun aHitOnTheCaptionOfATallAlbumShowsTheWords() {
        repo.album = 91L..100L
        repo.caption = 91
        render(anchor = 91)
        repeat(3) {
            compose.waitUntil(5000) { compose.onAllNodesWithText("Row 91", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            val list = compose.onNodeWithTag("thread.list").fetchSemanticsNode().boundsInRoot
            val words = compose.onNodeWithText("Row 91", useUnmergedTree = true).fetchSemanticsNode()
            val top = words.positionInRoot.y
            assertTrue("words at $top in $list", top >= list.top - 1 && top + words.size.height <= list.bottom + 1)
            compose.runOnIdle { wide.value = !wide.value }
        }
    }

    /** All of the picture is inside the list, not only its edge. */
    private fun assertWhole(id: Long) {
        assertVisible(id)
        val list = compose.onNodeWithTag("thread.list").fetchSemanticsNode().boundsInRoot
        fun tile() = compose.onNodeWithTag("message.$id").fetchSemanticsNode().let {
            androidx.compose.ui.geometry.Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))
        }
        compose.waitForIdle()
        assertTrue("picture ${tile()} in $list", tile().top >= list.top - 1 && tile().bottom <= list.bottom + 1)
    }

    @Test fun manualScrollReplacesSearchAnchorAcrossResize() {
        render(anchor = 100)
        assertVisible(100)
        compose.onNodeWithTag("thread.list").performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithTag("message.100").assertIsNotDisplayed()
        compose.runOnIdle { wide.value = true }
        compose.onNodeWithTag("message.100").assertIsNotDisplayed()
        assertEquals(1, repo.requests.count { it == Cursor.BeforeId(101) })
    }

    @Test fun newestOpensAtBottomAndOlderPagePreservesPosition() {
        render()
        assertVisible(200)
        compose.onNodeWithTag("thread.list").performScrollToIndex(0)
        compose.waitUntil(5000) { repo.requests.any { it is Cursor.Before } }
        assertVisible(151)
    }

    @Test fun theStartOfTheArchiveShowsOnlyWhenNothingOlderIsLeft() {
        val start = compose.onNodeWithText(label(R.string.chat_topic_start))
        render()
        assertVisible(200)
        compose.onNodeWithTag("thread.list").performScrollToIndex(0)
        compose.waitUntil(5_000) { repo.requests.any { it is Cursor.Before } }
        compose.waitForIdle()
        start.assertDoesNotExist()
        compose.waitUntil(10_000) {
            compose.onNodeWithTag("thread.list").performScrollToIndex(0)
            compose.onAllNodesWithTag("message.1").fetchSemanticsNodes().isNotEmpty()
        }
        // The last page was full, so only the next, empty one tells.
        compose.waitUntil(10_000) {
            compose.onNodeWithTag("thread.list").performScrollToIndex(0)
            compose.onAllNodesWithText(label(R.string.chat_topic_start)).fetchSemanticsNodes().isNotEmpty()
        }
        start.assertIsDisplayed()
        assertTrue(start.getBoundsInRoot().bottom <= compose.onNodeWithTag("message.1").getBoundsInRoot().top)
    }

    private fun swipeToTheTop() {
        val list = compose.onNodeWithTag("thread.list")
        compose.waitUntil(30_000) {
            list.performTouchInput { swipeDown() }
            repo.requests.any { it is Cursor.Before && it.id == 1L }
        }
        repeat(3) { list.performTouchInput { swipeDown() } }
        compose.waitForIdle()
        assertVisible(1)
        compose.onNodeWithText(label(R.string.chat_topic_start)).assertDoesNotExist()
    }

    @Test fun theStartShowsToAReaderWhoAlreadyWaitsAtTheTop() {
        // The last page with rows was full, and the empty one after it is slow.
        val gate = CompletableDeferred<Unit>()
        repo.pastTheStart = gate
        render()
        assertVisible(200)
        swipeToTheTop()
        gate.complete(Unit)
        val start = compose.onNodeWithText(label(R.string.chat_topic_start))
        compose.waitUntil(5_000) { compose.onAllNodesWithText(label(R.string.chat_topic_start)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        // No scroll here: the line comes to the reader.
        start.assertIsDisplayed()
        assertVisible(1)
    }

    @Test fun theStartDoesNotMoveAReaderWhoLeftTheTop() {
        val gate = CompletableDeferred<Unit>()
        repo.pastTheStart = gate
        render()
        assertVisible(200)
        swipeToTheTop()
        // Slow and without a fling, so that the list rests.
        compose.onNodeWithTag("thread.list").performTouchInput {
            down(center)
            repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(0f, -12.dp.toPx())) }
            repeat(3) { advanceEventTime(100); move() }
            up()
        }
        compose.waitForIdle()
        fun top() = compose.onNodeWithTag("message.5").getUnclippedBoundsInRoot().top.value
        val before = top()
        gate.complete(Unit)
        compose.waitUntil(5_000) { compose.onAllNodesWithText(label(R.string.chat_topic_start)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        assertEquals(before, top(), 2f)
    }

    @Test fun theStartNamesAChatOrATopic() {
        val topic = mutableStateOf<Long?>(null)
        val row = listOf(Message(1, Instant.EPOCH, text = "hello")).threadRows(ZoneOffset.UTC, false).rows.single()
        val cells = CellContext("chat", false, { MediaSource.Missing }, playback, {})
        compose.setContent { TGArchiveTheme { MessageRow(row, cells, topic.value, false, null, first = true) {} } }
        compose.onNodeWithText(label(R.string.chat_start)).assertIsDisplayed()
        compose.runOnIdle { topic.value = 8 }
        compose.onNodeWithText(label(R.string.chat_topic_start)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.chat_start)).assertDoesNotExist()
    }

    @Test fun aDayOfAnotherYearShowsItsYear() {
        val today = LocalDate.now()
        val thisYear = today.withDayOfYear(if (today.dayOfYear > 10) 1 else 100)
        val day = mutableStateOf(LocalDate.of(2019, 3, 4))
        compose.setContent { TGArchiveTheme { DayHeader(day.value) } }
        compose.onNodeWithText("2019", substring = true).assertIsDisplayed()
        compose.runOnIdle { day.value = thisYear }
        compose.onNodeWithText("2019", substring = true).assertDoesNotExist()
        compose.onNodeWithText("${today.year}", substring = true).assertDoesNotExist()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertIsDisplayed()
    }

    @Test fun theCentredLinesLeaveTheArrowItsRoomAtLargeText() {
        val date = Instant.parse("2019-09-25T12:00:00Z")
        val row = listOf(Message(1, date, text = "hello")).threadRows(ZoneOffset.UTC, false).rows.single()
        val cells = CellContext("chat", false, { MediaSource.Missing }, playback, {})
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                TGArchiveTheme {
                    // The rows of a phone 320 dp wide.
                    Box(Modifier.width(304.dp).testTag("rows")) { MessageRow(row, cells, null, false, null, first = true) {} }
                }
            }
        }
        val rows = compose.onNodeWithTag("rows").getUnclippedBoundsInRoot()
        val lines = mapOf(
            "day" to compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)),
            "start" to compose.onNodeWithText(label(R.string.chat_start)),
        )
        for ((name, line) in lines) {
            line.assertIsDisplayed()
            val bounds = line.getUnclippedBoundsInRoot()
            val before = (bounds.left - rows.left).value
            val after = (rows.right - bounds.right).value
            assertTrue("$name leaves $before and $after", minOf(before, after) >= RowMargin.value - 0.5f)
            assertEquals("$name stands in the middle", before, after, 1.5f)
        }
        // On more lines, with nothing cut.
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("2019", substring = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { val _ = it(layouts) }
        assertTrue(layouts.single().lineCount > 1)
        assertFalse(layouts.single().hasVisualOverflow)
    }

    @Test fun customReactionsShowTheEmojiTheyStandFor() {
        repo.reactions = listOf(Reaction("custom_1", 3), Reaction("custom_2", 2), Reaction("custom_3", 1))
        render()
        assertVisible(200)
        for (emoji in listOf("☀️", "🌙")) {
            compose.waitUntil(5_000) {
                compose.onAllNodesWithContentDescription("${label(R.string.chat_reaction_custom)} $emoji").fetchSemanticsNodes().isNotEmpty()
            }
        }
        // The server does not know the third.
        compose.onNodeWithContentDescription(label(R.string.chat_reaction_custom)).assertIsDisplayed()
    }

    private val arrow get() = compose.onNodeWithContentDescription(label(R.string.chat_jump_to_latest))
    private fun arrowShows() =
        compose.onAllNodesWithContentDescription(label(R.string.chat_jump_to_latest)).fetchSemanticsNodes().isNotEmpty()

    @Test fun theArrowShowsWhileTheNewestMessageIsOffTheScreen() {
        render()
        assertVisible(200)
        arrow.assertDoesNotExist()
        val list = compose.onNodeWithTag("thread.list")
        repeat(3) { list.performTouchInput { swipeDown() } }
        compose.waitUntil(5_000) { arrowShows() }
        compose.onNodeWithTag("message.200").assertDoesNotExist()
        arrow.performClick()
        assertVisible(200)
        compose.waitUntil(5_000) { !arrowShows() }
        // Back by hand, too.
        repeat(2) { list.performTouchInput { swipeDown() } }
        compose.waitUntil(5_000) { arrowShows() }
        compose.waitUntil(20_000) {
            list.performTouchInput { swipeUp() }
            !arrowShows()
        }
        assertVisible(200)
    }

    @Test fun theArrowCoversNoMessage() {
        repo.long = true
        render()
        assertVisible(200)
        // The list also prepares rows that it has not placed yet.
        fun shown(id: Long) = compose.onAllNodesWithTag("message.$id").fetchSemanticsNodes().singleOrNull { it.layoutInfo.isPlaced }
        val heights = (190L..200L).mapNotNull { id -> shown(id)?.let { id to it.size.height } }.toMap()
        // At the newest message, the reader's own ones stand at the end.
        val end = compose.onNodeWithTag("thread.list").getUnclippedBoundsInRoot().right.value - 8
        assertEquals(end, compose.onNodeWithTag("message.200").getUnclippedBoundsInRoot().right.value, 1f)
        // Only as far as the newest message goes away, so that others stay on the screen.
        compose.onNodeWithTag("thread.list").performTouchInput {
            down(center)
            repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(0f, 12.dp.toPx())) }
            repeat(3) { advanceEventTime(100); move() }
            up()
        }
        compose.waitUntil(5_000) { arrowShows() }
        compose.waitForIdle()
        val left = arrow.getUnclippedBoundsInRoot().left
        val rows = (100L..200L).filter { shown(it) != null }
        assertTrue("$rows", rows.any { it % 2 == 0L } && rows.any { it % 2 == 1L })
        for (id in rows) {
            val end = compose.onNodeWithTag("message.$id").getUnclippedBoundsInRoot().right
            assertTrue("message $id ends at $end, the arrow starts at $left", end.value <= left.value + 0.5f)
            // Moved aside, not made narrower: its lines stay as they were.
            heights[id]?.let { assertEquals("message $id", it, shown(id)?.size?.height) }
        }
        assertTrue("$rows", rows.any { it in heights })
    }

    @Test fun theArrowComesOnlyOnceTheMessagesHaveMadeRoom() {
        repo.long = true
        repo.service = setOf(190L, 192L, 194L, 196L, 198L)
        render()
        assertVisible(200)
        val messages = SemanticsMatcher("a message") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("message.") == true
        }
        var frames = 0
        fun check() {
            val arrow = compose.onAllNodesWithContentDescription(label(R.string.chat_jump_to_latest))
                .fetchSemanticsNodes().singleOrNull() ?: return
            frames++
            for (node in compose.onAllNodes(messages).fetchSemanticsNodes()) {
                val end = node.positionInRoot.x + node.size.width
                val name = node.config[SemanticsProperties.TestTag]
                assertTrue("$name ends at $end, the arrow starts at ${arrow.boundsInRoot.left}", end <= arrow.boundsInRoot.left + 1)
            }
        }
        check()
        assertEquals("at the newest message there is no arrow", 0, frames)
        compose.mainClock.autoAdvance = false
        val list = compose.onNodeWithTag("thread.list")
        list.performTouchInput { down(center) }
        repeat(20) {
            list.performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, 12.dp.toPx())) }
            check()
        }
        list.performTouchInput { repeat(3) { advanceEventTime(100); move() }; up() }
        repeat(30) {
            compose.mainClock.advanceTimeByFrame()
            check()
        }
        assertTrue("the arrow showed", frames > 0)
        assertTrue("with a long service row", repo.service.any { compose.onAllNodesWithTag("message.$it").fetchSemanticsNodes().isNotEmpty() })
        compose.mainClock.autoAdvance = true
    }

    /** An animation can pass its end by a rounding step. */
    @Test fun aMessageMayMoveAsideByAHairTooMuch() {
        val aside = mutableStateOf(0.dp)
        val row = listOf(Message(1, Instant.EPOCH, text = "hello", isOutgoing = true)).threadRows(ZoneOffset.UTC, false).rows.single()
        val cells = CellContext("chat", false, { MediaSource.Missing }, playback, {})
        compose.setContent { TGArchiveTheme { MessageRow(row, cells, null, false, null, aside = { aside.value }) {} } }
        val message = compose.onNodeWithTag("message.1")
        val end = message.getUnclippedBoundsInRoot().right.value
        for (hair in listOf(RowMargin + 0.001.dp, (-0.001).dp)) {
            compose.runOnIdle { aside.value = hair }
            assertEquals(end - hair.value, message.getUnclippedBoundsInRoot().right.value, 1f)
        }
    }

    @Test fun loadingThenEmpty() {
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        repo.empty = true
        render()
        compose.onNodeWithTag("thread.loading").assertIsDisplayed()
        gate.complete(Unit)
        compose.onNodeWithText(label(R.string.chat_empty)).assertIsDisplayed()
    }

    @Test fun theLoadingSignStaysUntilTheMessagesShow() {
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        render()
        val sign = compose.onNodeWithTag("thread.loading")
        sign.assertIsDisplayed()
        // Frame by frame, to stop at the first one that has the messages: they are not in their place yet.
        compose.mainClock.autoAdvance = false
        gate.complete(Unit)
        var frames = 0
        while (compose.onAllNodesWithTag("message.200").fetchSemanticsNodes().isEmpty() && frames++ < 300) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
        compose.onNodeWithTag("message.200").assertExists()
        sign.assertIsDisplayed()
        compose.mainClock.autoAdvance = true
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("thread.loading").fetchSemanticsNodes().isEmpty() }
        assertVisible(200)
    }

    @Test fun aJumpInsideTheThreadFlashesNoLoadingSign() {
        repo.reply = 200L to 155L
        render()
        assertVisible(200)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("reply.155").performClick()
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("thread.loading").assertDoesNotExist()
        }
        compose.mainClock.autoAdvance = true
        assertVisible(155)
    }

    @Test fun retryAfterTimeout() {
        repo.failure = ApiError.Timeout
        render()
        compose.onNodeWithText(label(R.string.api_error_timed_out)).assertIsDisplayed()
        repo.failure = null
        compose.onNodeWithText(label(R.string.banner_retry)).performClick()
        assertVisible(200)
    }

    @Test fun aTimedOutOlderPageLoadsAfterRetry() = olderPageLoadsAfterRetry(ApiError.Http(408))

    @Test fun anOlderPageABusyServerRefusedLoadsAfterRetry() = olderPageLoadsAfterRetry(ApiError.TooManyRequests())

    /** Scrolling stops at a failed page, so the banner is the only way on. */
    private fun olderPageLoadsAfterRetry(failure: ApiError) {
        render()
        assertVisible(200)
        repo.failure = failure
        compose.onNodeWithTag("thread.list").performScrollToIndex(0)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(ErrorBannerTags.RETRY).fetchSemanticsNodes().isNotEmpty() }
        val failed = repo.requests.toList()
        assertTrue("${failed.last()}", failed.last() is Cursor.Before)
        repo.failure = null
        compose.onNodeWithTag(ErrorBannerTags.RETRY).performClick()
        compose.waitUntil(5_000) { repo.requests.size > failed.size }
        assertEquals("the same page again", failed.last(), repo.requests[failed.size])
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(ErrorBannerTags.BANNER).fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(5_000) {
            compose.onNodeWithTag("thread.list").performScrollToIndex(0)
            compose.onAllNodesWithTag("message.101").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun missingChatInvalidatesListsAndClosesAfterAcknowledgment() {
        repo.failure = ApiError.NotFound
        render()
        compose.onNodeWithText(label(R.string.chat_unavailable)).assertIsDisplayed()
        assertTrue(unavailable)
        assertFalse(closed)
        compose.onNodeWithText(label(R.string.chat_unavailable_ok)).performClick()
        assertTrue(closed)
    }
}

private class FakeThread : ArchiveRepository {
    var chatFailure: ApiError? = null
    var topicName: String? = null
    val requests = java.util.concurrent.CopyOnWriteArrayList<Cursor>()
    var gate: CompletableDeferred<Unit>? = null

    /** Holds only the page before message 1, which is empty. */
    var pastTheStart: CompletableDeferred<Unit>? = null
    var empty = false
    var album = LongRange.EMPTY
    var caption: Long? = null
    var reply = 100L to 20L
    var failure: ApiError? = null
    var reactions: List<Reaction>? = null

    /** Messages as wide as they can be, and every other one the reader's own. */
    var long = false

    /** Of these, a long line of the chat itself instead of a message. */
    var service = emptySet<Long>()

    override suspend fun customEmoji(ids: List<String>) =
        mapOf("1" to CustomEmoji("☀️"), "2" to CustomEmoji("🌙")).filterKeys { it in ids }
    override suspend fun chat(ref: String): Chat {
        chatFailure?.let { throw ArchiveException(it) }
        return Chat(ref, "supergroup", title = "Group")
    }
    override suspend fun messages(ref: String, limit: Int, cursor: Cursor, topicId: Long?): MessagePage {
        assertEquals(8L, topicId)
        requests += cursor
        gate?.await()
        if (cursor is Cursor.Before && cursor.id == 1L) pastTheStart?.await()
        failure?.let { throw ArchiveException(it) }
        if (empty) return MessagePage(emptyList(), 0)
        val end = when (cursor) {
            Cursor.Newest -> 200L
            is Cursor.Before -> cursor.id - 1
            is Cursor.BeforeId -> cursor.id - 1
            is Cursor.After -> cursor.id + limit
        }
        val messages = (end downTo maxOf(1L, end - limit + 1)).filter { it <= 200L }.map { id ->
            Message(
                id, Instant.ofEpochSecond(id), text = if (long) "Row $id " + "word ".repeat(30) else "Row $id", senderName = "A",
                isOutgoing = long && id % 2 == 0L,
                replyToMsgId = reply.second.takeIf { id == reply.first }, replyToText = "Row ${reply.second}".takeIf { id == reply.first },
                reactions = reactions.takeIf { id == 200L },
            ).let {
                if (id in service) it.copy(rawData = RawData(actionType = "new_action"), isOutgoing = false) else if (id !in album) it else it.copy(
                    text = it.text.takeIf { id == caption }, replyToMsgId = null, rawData = RawData(groupedId = "g"),
                    media = MessageMedia("m$id", type = "photo", downloaded = true, width = 600, height = 1200),
                )
            }
        }
        return MessagePage(messages, 0)
    }
    override suspend fun chats(limit: Int, offset: Int, search: String?, archived: Boolean?, folderId: Long?) = error("unused")
    override suspend fun folders() = error("unused")
    override suspend fun archivedCount() = error("unused")
    override suspend fun topics(ref: String) = listOfNotNull(topicName?.let { Topic(id = 8, title = it) })
    override suspend fun search(query: String, limit: Int, offset: Int) = error("unused")
    override suspend fun stats() = error("unused")
    override fun source(request: MediaRequest) = MediaSource.Missing
}
