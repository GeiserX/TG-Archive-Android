package io.github.geiserx.tgarchive.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.model.ChatsPage
import io.github.geiserx.tgarchive.api.model.Topic
import io.github.geiserx.tgarchive.feature.chats.ChatListTags
import io.github.geiserx.tgarchive.feature.chats.FakeListRepository
import io.github.geiserx.tgarchive.feature.chats.chat
import io.github.geiserx.tgarchive.feature.chats.session
import io.github.geiserx.tgarchive.feature.thread.ThreadHeaderTags
import io.github.geiserx.tgarchive.feature.topics.TopicListTags
import io.github.geiserx.tgarchive.media.MediaFiles
import io.github.geiserx.tgarchive.media.SharedPlayback
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A chat opened from its list keeps the list's name, although the server stops answering. */
@RunWith(AndroidJUnit4::class)
class KnownChatsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val root by lazy { File(compose.activity.cacheDir, "known-chats-test") }

    @After fun clean() {
        scope.cancel()
        root.deleteRecursively()
    }

    private fun show(forum: Boolean) {
        val repo = FakeListRepository(
            chats = { ChatsPage(listOf(chat("a", "Weekend Hikers", forum = forum))) },
            topics = { listOf(Topic(id = 9, title = "Routes")) },
            chat = { throw ArchiveException(ApiError.Offline) },
        )
        val files = MediaFiles(root, { error("no files here") }, { null })
        val screens = AppScreens(NoActions, SharedPlayback(scope, { error("nothing plays here") }), files)
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) { ArchiveShell(session(repo), "known", screens) }
        }
        waitFor(ChatListTags.row("a"))
        compose.onNodeWithTag(ChatListTags.row("a")).performClick()
    }

    private fun waitFor(tag: String) = compose.waitUntil(timeoutMillis = 10_000) {
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** The text in the thread's header: a wide window shows the list with the same name beside it. */
    private fun header(text: String) =
        compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(ThreadHeaderTags.HEADER)), useUnmergedTree = true)

    @Test fun aSearchOfTheChatsLastsUntilTheReaderLeavesTheTab() {
        val repo = FakeListRepository(
            chats = { ChatsPage(if (it.search == "zebra") emptyList() else listOf(chat("a", "Weekend Hikers"))) },
            chat = { chat("a", "Weekend Hikers") },
        )
        val files = MediaFiles(root, { error("no files here") }, { null })
        val screens = AppScreens(NoActions, SharedPlayback(scope, { error("nothing plays here") }), files)
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) { ArchiveShell(session(repo), "known", screens) }
        }
        waitFor(ChatListTags.row("a"))
        val field = compose.onNodeWithTag(ChatListTags.SEARCH)
        field.performTextInput("week")
        compose.waitUntil(5_000) { repo.calls.last().search == "week" }
        waitFor(ChatListTags.row("a"))
        compose.onNodeWithTag(ChatListTags.row("a")).performClick()
        waitFor(ThreadHeaderTags.HEADER)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor(ChatListTags.row("a"))
        field.assertTextContains("week")

        field.performTextReplacement("zebra")
        waitFor(ChatListTags.NO_MATCHES)
        compose.onNodeWithTag(ShellTags.TAB_SETTINGS).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ShellTags.TAB_CHATS).performClick()
        waitFor(ChatListTags.row("a"))
        compose.onNodeWithTag(ChatListTags.NO_MATCHES).assertDoesNotExist()
        compose.onNodeWithTag(ChatListTags.SEARCH_CLEAR).assertDoesNotExist()
        compose.waitUntil(5_000) { repo.calls.last().search == null }
    }

    @Test fun theListStartsAtItsTopOnceTheSearchIsCleared() {
        val chats = (0..59).map { chat("w$it", "Weekend $it") }
        val repo = FakeListRepository(chats = { ChatsPage(chats) }, chat = { chats.first() })
        val files = MediaFiles(root, { error("no files here") }, { null })
        val screens = AppScreens(NoActions, SharedPlayback(scope, { error("nothing plays here") }), files)
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) { ArchiveShell(session(repo), "known", screens) }
        }
        waitFor(ChatListTags.row("w0"))
        compose.onNodeWithTag(ChatListTags.SEARCH).performTextInput("week")
        compose.waitUntil(5_000) { repo.calls.last().search == "week" }
        waitFor(ChatListTags.row("w0"))
        compose.onNodeWithTag(ChatListTags.LIST).performScrollToNode(hasTestTag(ChatListTags.row("w50")))
        compose.onNodeWithTag(ChatListTags.row("w0")).assertDoesNotExist()
        compose.onNodeWithTag(ShellTags.TAB_SETTINGS).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ShellTags.TAB_CHATS).performClick()
        compose.waitUntil(5_000) { repo.calls.last().search == null }
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("Weekend", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(ChatListTags.row("w0")).assertIsDisplayed()
    }

    @Test fun aChatKeepsTheNameOfItsRow() {
        show(forum = false)
        waitFor(ThreadHeaderTags.HEADER)
        header("Weekend Hikers").assertIsDisplayed()
    }

    @Test fun aForumAndItsTopicKeepTheNamesOfTheirRows() {
        show(forum = true)
        waitFor(TopicListTags.row(9))
        compose.onNodeWithTag(TopicListTags.TITLE).assertTextEquals("Weekend Hikers")
        compose.onNodeWithTag(TopicListTags.row(9)).performClick()
        waitFor(ThreadHeaderTags.SUBTITLE)
        header("Routes").assertIsDisplayed()
        compose.onNodeWithTag(ThreadHeaderTags.SUBTITLE, useUnmergedTree = true).assertTextEquals("Weekend Hikers")
    }
}
