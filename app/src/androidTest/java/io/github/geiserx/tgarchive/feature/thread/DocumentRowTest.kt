package io.github.geiserx.tgarchive.feature.thread

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.api.model.MessageMedia
import io.github.geiserx.tgarchive.feature.thread.cells.CellContext
import io.github.geiserx.tgarchive.feature.thread.cells.DocumentCellTags
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** A file in a bubble: its name, and the download button at the bubble's end. */
class DocumentRowTest {
    @get:Rule val compose = createComposeRule()
    private val context = CellContext("chat", false, { MediaSource.Missing }, FakePlayback(), {}, onSaveAs = {})
    private var message by mutableStateOf(document("a.pdf", null, false))

    private fun document(name: String, caption: String?, own: Boolean) = Message(
        1, Instant.EPOCH, text = caption, isOutgoing = own,
        media = MessageMedia("key", type = "document", downloaded = true, fileName = "12_$name", fileSize = 45_150),
    )

    private fun render() = compose.setContent {
        TGArchiveTheme(dynamicColor = false) {
            // As wide as the thread on a common phone.
            Box(Modifier.width(390.dp)) {
                MessageRow(listOf(message).threadRows(ZoneOffset.UTC, false).rows.single(), context, null, false, null) {}
            }
        }
    }

    private fun drawn(name: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(name, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { val _ = it(layouts) }
        return layouts.single()
    }

    /** None, one narrower than the file, and one wider than it. */
    private val captions = listOf(null, "Ok", "Here is the budget for the cabin trip. Numbers are per person.")

    private fun forEach(name: String, check: (String) -> Unit) {
        render()
        for (own in listOf(false, true)) for (caption in captions) {
            compose.runOnIdle { message = document(name, caption, own) }
            compose.waitForIdle()
            check("own $own, caption $caption")
        }
    }

    @Test fun aShortNameStaysOnOneLine() = forEach("cabin-trip-budget.pdf") { case ->
        assertEquals(case, 1, drawn("cabin-trip-budget.pdf").lineCount)
    }

    @Test fun aLongNameKeepsItsEndingOnTwoLines() {
        val name = "cabin-trip-budget-with-every-receipt-of-the-whole-long-weekend-in-the-hills.pdf"
        forEach(name) { case ->
            val layout = drawn(name)
            val text = layout.layoutInput.text.text
            assertEquals(case, 2, layout.lineCount)
            assertTrue("$case: $text", "…" in text && text.endsWith(".pdf"))
            assertEquals("$case: all of $text is drawn", text.length, layout.getLineEnd(1))
        }
    }

    @Test fun theDownloadButtonStandsAtTheEndOfTheBubble() {
        render()
        for (name in listOf("a.pdf", "cabin-trip-budget.pdf")) {
            for (own in listOf(false, true)) for (caption in captions) {
                compose.runOnIdle { message = document(name, caption, own) }
                val bubble = compose.onNodeWithTag("message.1").getUnclippedBoundsInRoot()
                val button = compose.onNodeWithTag(DocumentCellTags.DOWNLOAD, useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertEquals("$name, own $own, caption $caption", 12f, (bubble.right - button.right).value, 1f)
            }
        }
    }
}
