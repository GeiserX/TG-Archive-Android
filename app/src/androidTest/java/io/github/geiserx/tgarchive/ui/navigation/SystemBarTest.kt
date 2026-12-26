package io.github.geiserx.tgarchive.ui.navigation

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.WindowSize
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.api.Cursor
import io.github.geiserx.tgarchive.api.MessagePage
import io.github.geiserx.tgarchive.api.model.ArchiveStats
import io.github.geiserx.tgarchive.api.model.ChatsPage
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.api.model.SearchChat
import io.github.geiserx.tgarchive.api.model.SearchPage
import io.github.geiserx.tgarchive.api.model.SearchResult
import io.github.geiserx.tgarchive.api.model.Topic
import io.github.geiserx.tgarchive.feature.about.AboutScreen
import io.github.geiserx.tgarchive.feature.about.AboutTags
import io.github.geiserx.tgarchive.feature.chats.ChatListTags
import io.github.geiserx.tgarchive.feature.chats.FakeListRepository
import io.github.geiserx.tgarchive.feature.chats.chat
import io.github.geiserx.tgarchive.feature.chats.session
import io.github.geiserx.tgarchive.feature.search.SearchTags
import io.github.geiserx.tgarchive.feature.settings.SettingsTags
import io.github.geiserx.tgarchive.feature.topics.TopicListTags
import io.github.geiserx.tgarchive.media.MediaFiles
import io.github.geiserx.tgarchive.media.SharedPlayback
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The system's own bar at the bottom, in pixels. */
private const val BAR = 130

/** Lists run under the system's bar at the bottom of the screen, and their last row rests above it. */
@RunWith(AndroidJUnit4::class)
class SystemBarTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val phone = DpSize(411.dp, 891.dp)
    private val medium = DpSize(700.dp, 900.dp)
    private val tablet = DpSize(1280.dp, 800.dp)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val root by lazy { File(compose.activity.cacheDir, "system-bar-test") }

    @After fun clean() {
        scope.cancel()
        root.deleteRecursively()
    }

    private val lists = FakeListRepository(
        chats = { ChatsPage((0..30).map { chat("c$it", forum = it == 0) }) },
        archivedCount = { 1 },
        topics = { (1L..30L).map { Topic(id = it, title = "Topic $it") } },
        chat = { chat(it, forum = it == "c0") },
    )
    private val repo = object : ArchiveRepository by lists {
        override suspend fun search(query: String, limit: Int, offset: Int) = SearchPage(
            indexed = true,
            results = (1L..20L).map { SearchResult(it, Instant.EPOCH, text = "hit $it", chat = SearchChat("a", title = "Chat")) },
        )
        override suspend fun stats() = ArchiveStats(chats = 1)
        override suspend fun messages(ref: String, limit: Int, cursor: Cursor, topicId: Long?) = MessagePage(
            if (cursor == Cursor.Newest) (40L downTo 1L).map { Message(it, Instant.ofEpochSecond(it), text = "Message $it") }
            else emptyList(),
            0,
        )
    }

    /** Every window below gets a bar of [BAR], a [keyboard] if any and no other inset, whatever the device has. */
    private fun show(content: @Composable () -> Unit) {
        inset()
        compose.setContent { TGArchiveTheme(dynamicColor = false) { content() } }
        inset()
    }

    private fun inset(keyboard: Int = 0) {
        compose.runOnUiThread {
            val view = compose.activity.findViewById<View>(android.R.id.content)
            val type = WindowInsetsCompat.Type.navigationBars()
            val bar = Insets.of(0, 0, 0, BAR)
            val insets = WindowInsetsCompat.Builder().setInsets(type, bar).setInsetsIgnoringVisibility(type, bar)
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard)).build()
            ViewCompat.setOnApplyWindowInsetsListener(view) { _, _ -> insets }
            view.requestApplyInsets()
        }
        compose.waitForIdle()
    }

    private fun shell(size: DpSize) {
        val screens = AppScreens(
            NoActions, SharedPlayback(scope, { error("nothing plays here") }), MediaFiles(root, { error("no files here") }, { null }),
        )
        show {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(size)) {
                ArchiveShell(session(repo), "bars", screens)
            }
        }
    }

    private fun tap(tag: String) {
        waitFor(hasTestTag(tag))
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil(10_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun toTheEnd(list: String) {
        repeat(12) { compose.onNodeWithTag(list).performTouchInput { swipeUp(durationMillis = 100) } }
        compose.waitForIdle()
    }

    /** Not clipped to the list, so a row half under its edge counts whole. */
    private fun bottom(matcher: SemanticsMatcher): Float =
        compose.onNode(matcher).fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** [end] is the bottom of the window the list stands in. */
    private fun assertRunsUnderTheBar(list: String, last: SemanticsMatcher, end: Float) {
        assertEquals("$list ends with the window", end, bounds(list).bottom, 1f)
        toTheEnd(list)
        waitFor(last)
        val row = bottom(last)
        assertTrue("the last row ends at $row, the bar starts at ${end - BAR}", row <= end - BAR + 1 && row > end - 2 * BAR)
    }

    /** Where the window ends: beside a rail the pane reaches that far. */
    private fun paneEnd() = bounds(ShellTags.LIST_PANE).bottom

    @Test fun theChatListBesideARail() {
        shell(medium)
        waitFor(hasTestTag(ChatListTags.row("c0")))
        assertRunsUnderTheBar(ChatListTags.LIST, hasTestTag(ChatListTags.row("c30")), end = paneEnd())
    }

    @Test fun theChatListBesideAThread() {
        shell(tablet)
        waitFor(hasTestTag(ChatListTags.row("c0")))
        assertRunsUnderTheBar(ChatListTags.LIST, hasTestTag(ChatListTags.row("c30")), end = paneEnd())
    }

    @Test fun theArchivedChats() {
        shell(medium)
        tap(ChatListTags.ARCHIVED)
        waitFor(hasTestTag(ChatListTags.BACK))
        waitFor(hasTestTag(ChatListTags.row("c0")))
        assertRunsUnderTheBar(ChatListTags.LIST, hasTestTag(ChatListTags.row("c30")), end = paneEnd())
    }

    @Test fun theTopics() {
        shell(medium)
        tap(ChatListTags.row("c0"))
        waitFor(hasTestTag(TopicListTags.row(1)))
        assertRunsUnderTheBar(TopicListTags.LIST, hasTestTag(TopicListTags.row(30)), end = paneEnd())
    }

    @Test fun theSearchResults() {
        shell(medium)
        tap(ShellTags.TAB_SEARCH)
        compose.onNodeWithTag(SearchTags.FIELD).performTextInput("hit")
        waitFor(hasTestTag(SearchTags.row("a", 1)))
        assertRunsUnderTheBar(SearchTags.LIST, hasTestTag(SearchTags.row("a", 20)), end = paneEnd())
    }

    @Test fun theMessagesAndTheArrowToTheNewest() {
        shell(tablet)
        tap(ChatListTags.row("c1"))
        val newest = hasTestTag("message.40")
        waitFor(newest)
        compose.waitForIdle()
        val end = bounds(ShellTags.DETAIL_PANE).bottom
        assertEquals("the messages end with the window", end, bounds("thread.list").bottom, 1f)
        val row = bottom(newest)
        assertTrue("the newest ends at $row, the bar starts at ${end - BAR}", row <= end - BAR + 1 && row > end - 2 * BAR)
        val arrow = hasContentDescription(compose.activity.getString(R.string.chat_jump_to_latest))
        compose.onNode(arrow).assertDoesNotExist()

        // Down until the newest message stands under the bar and nowhere else.
        val list = compose.onNodeWithTag("thread.list")
        fun top() = compose.onNode(newest).fetchSemanticsNode().positionInRoot.y
        list.performTouchInput { down(center) }
        var steps = 0
        while (top() < end - BAR + 4 && steps++ < 200) list.performTouchInput { moveBy(Offset(0f, 8f)) }
        list.performTouchInput { repeat(3) { advanceEventTime(100); move() }; up() }
        compose.waitForIdle()
        assertTrue("the newest message stands under the bar", top() in end - BAR..end)
        waitFor(arrow)
        val under = bottom(arrow)
        assertTrue("the arrow ends at $under, the bar starts at ${end - BAR}", under <= end - BAR + 1)
    }

    /** The keyboard of a tablet on its side takes half of the window or more. */
    @Test fun thePromptOfTheEmptyPaneStandsOverTheKeyboard() {
        shell(tablet)
        tap(ShellTags.TAB_SEARCH)
        waitFor(hasTestTag(ShellTags.SEARCH_EMPTY_DETAIL))
        val pane = bounds(ShellTags.DETAIL_PANE)
        // The window is drawn smaller to fit the device, so the keyboard is a share of it. It covers the bar.
        val keyboard = maxOf(pane.height * 0.6f, BAR + 10f).toInt()
        inset(keyboard)
        val prompt = bounds(ShellTags.SEARCH_EMPTY_DETAIL)
        assertEquals(pane.bottom - keyboard, prompt.bottom, 1f)
        assertTrue("$prompt has no height", prompt.height > 0)
    }

    @Test fun theSettings() {
        shell(medium)
        val end = paneEnd()
        tap(ShellTags.TAB_SETTINGS)
        waitFor(hasTestTag(SettingsTags.LIST))
        assertRunsUnderTheBar(SettingsTags.LIST, hasTestTag(SettingsTags.FIGURES), end)
    }

    @Test fun theAboutScreen() {
        show {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(phone)) {
                Box(Modifier.fillMaxSize().testTag("window")) { AboutScreen(onBack = {}) }
            }
        }
        val last = hasText(compose.activity.getString(R.string.about_open_source_footer))
        assertRunsUnderTheBar(AboutTags.LIST, last, end = bounds("window").bottom)
    }

    /** The app's own bar already stands above the system's, so the lists leave no second gap. */
    @Test fun aPhoneLeavesNoGapOverItsTabs() {
        shell(phone)
        waitFor(hasTestTag(ChatListTags.row("c0")))
        assertNoGap(ChatListTags.LIST, ChatListTags.row("c30"))
        tap(ShellTags.TAB_SEARCH)
        compose.onNodeWithTag(SearchTags.FIELD).performTextInput("hit")
        waitFor(hasTestTag(SearchTags.row("a", 1)))
        assertNoGap(SearchTags.LIST, SearchTags.row("a", 20))
    }

    private fun assertNoGap(list: String, last: String) {
        toTheEnd(list)
        val end = bounds(list).bottom
        assertTrue("the tabs stand under the list", bounds(ShellTags.TAB_CHATS).top >= end - 1)
        val row = bottom(hasTestTag(last))
        assertTrue("the last row ends at $row, the list at $end", row <= end + 1 && row > end - BAR / 2)
    }
}
