package io.github.geiserx.tgarchive.feature.topics

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.model.Topic
import io.github.geiserx.tgarchive.feature.chats.FakeListRepository
import io.github.geiserx.tgarchive.feature.chats.chat
import io.github.geiserx.tgarchive.feature.chats.session
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.shared.ErrorBannerTags
import io.github.geiserx.tgarchive.ui.shared.relativeDate
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TopicsTest {
    @get:Rule
    val compose = createComposeRule()

    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private val opened = mutableListOf<Route>()

    private fun show(
        repo: FakeListRepository,
        selected: Route.Thread? = null,
        onBack: () -> Unit = {},
        onUnavailable: () -> Unit = {},
    ) {
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) {
                Topics(session(repo), "club", selected, onOpen = { opened += it }, onBack = onBack, onUnavailable = onUnavailable)
            }
        }
    }

    private fun waitForTag(tag: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun listsVisibleTopicsPinnedFirstAndOpensTheThreadFilteredToOne() {
        val repo = FakeListRepository(
            topics = {
                listOf(
                    Topic(id = 1, title = "General", messageCount = 12),
                    Topic(id = 2, title = "Hidden", isHidden = true),
                    Topic(id = 3, title = "Rules", isPinned = true, isClosed = true, iconEmoji = "📌", messageCount = 1),
                    Topic(id = 4, title = " ", iconColor = 0x6FB9F0),
                )
            },
            chat = { chat(it, "Book Club", forum = true) },
        )
        show(repo, selected = Route.Thread("club", topicId = 1))
        waitForTag(TopicListTags.row(3))
        compose.onNodeWithTag(TopicListTags.TITLE).assertTextEquals("Book Club")
        compose.onNodeWithText("Hidden").assertDoesNotExist()
        compose.onNodeWithText(resources.getString(R.string.topics_untitled)).assertIsDisplayed()
        val messages = resources.getQuantityString(R.plurals.topics_message_count, 12, "12")
        compose.onNodeWithText(messages).assertIsDisplayed()
        compose.onNodeWithContentDescription(resources.getString(R.string.topics_closed)).assertExists()
        compose.onNodeWithContentDescription(resources.getString(R.string.topics_pinned)).assertExists()
        // Pinned first: Rules sits above General.
        val rules = compose.onNodeWithTag(TopicListTags.row(3)).fetchSemanticsNode().boundsInRoot
        val general = compose.onNodeWithTag(TopicListTags.row(1)).fetchSemanticsNode().boundsInRoot
        assertTrue(rules.top < general.top)
        compose.onNodeWithTag(TopicListTags.row(1)).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))

        // A closed topic still opens.
        compose.onNodeWithTag(TopicListTags.row(3)).performClick()
        assertEquals(listOf(Route.Thread("club", topicId = 3)), opened)
    }

    @Test
    fun atLargeTextTheDateStandsUnderTheTitleSoNoWordBreaks() {
        val sent = Instant.parse("2019-12-14T12:00:00Z")
        val topics = listOf(
            Topic(id = 1, title = "Electronics", messageCount = 10, lastMessageDate = sent),
            Topic(id = 2, title = "Woodworking", isClosed = true, messageCount = 9, lastMessageDate = sent),
        )
        var date = ""
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                TGArchiveTheme(dynamicColor = false) {
                    date = relativeDate(sent)
                    Column(Modifier.width(320.dp)) { for (topic in topics) TopicRow(topic, selected = false, onClick = {}) }
                }
            }
        }
        for (topic in topics) {
            val title = compose.onNodeWithText(topic.title!!, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { val _ = it(layouts) }
            assertEquals(topic.title, 1, layouts.single().lineCount)
            assertEquals(topic.title, topic.title.length, layouts.single().getLineEnd(0, visibleEnd = true))
            assertFalse(topic.title, layouts.single().isLineEllipsized(0))
            val under = compose.onNode(
                hasText(date) and hasAnyAncestor(hasTestTag(TopicListTags.row(topic.id))), useUnmergedTree = true,
            ).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val over = title.fetchSemanticsNode().boundsInRoot
            assertTrue("$over, then $under", under.top >= over.bottom && under.left == over.left)
        }
    }

    @Test
    fun anEmptyForumSaysSoAndBackLeaves() {
        var back = 0
        show(FakeListRepository(), onBack = { back++ })
        waitForTag(TopicListTags.EMPTY)
        compose.onNodeWithText(resources.getString(R.string.topics_empty)).assertIsDisplayed()
        // Without the forum's row the title falls back to "Forum".
        compose.onNodeWithTag(TopicListTags.TITLE).assertTextEquals(resources.getString(R.string.chats_forum))
        compose.onNodeWithTag(TopicListTags.BACK).performClick()
        assertEquals(1, back)
    }

    @Test
    fun anErrorShowsTheBannerAndRetryLoads() {
        var fail = true
        val repo = FakeListRepository(topics = { if (fail) throw ArchiveException(ApiError.Timeout) else listOf(Topic(id = 9, title = "Later")) })
        show(repo)
        waitForTag(ErrorBannerTags.BANNER)
        fail = false
        compose.onNodeWithTag(ErrorBannerTags.RETRY).performClick()
        waitForTag(TopicListTags.row(9))
        compose.onNodeWithTag(ErrorBannerTags.BANNER).assertDoesNotExist()
    }

    @Test
    fun aForumGoneOnRefreshClearsItsTopicsTellsTheShellAndOkLeaves() {
        var gone = false
        var back = 0
        var unavailable = 0
        val repo = FakeListRepository(
            topics = { if (gone) throw ArchiveException(ApiError.NotFound) else listOf(Topic(id = 9, title = "Later")) },
            chat = { chat(it, "Book Club", forum = true) },
        )
        show(repo, onBack = { back++ }, onUnavailable = { unavailable++ })
        waitForTag(TopicListTags.row(9))
        gone = true
        // Pull to refresh.
        compose.onNodeWithTag(TopicListTags.LIST).performTouchInput { swipeDown() }
        waitForTag(TopicListTags.UNAVAILABLE_OK)
        compose.onNodeWithTag(TopicListTags.row(9)).assertDoesNotExist()
        compose.onNodeWithText("Book Club").assertDoesNotExist()
        compose.onNodeWithText(resources.getString(R.string.chat_unavailable)).assertIsDisplayed()
        assertEquals(1, unavailable)
        compose.onNodeWithTag(TopicListTags.UNAVAILABLE_OK).performClick()
        assertEquals(1, back)
    }
}
