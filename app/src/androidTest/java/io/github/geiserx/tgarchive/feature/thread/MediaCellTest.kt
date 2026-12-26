package io.github.geiserx.tgarchive.feature.thread

import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.model.*
import io.github.geiserx.tgarchive.feature.thread.cells.CellContext
import io.github.geiserx.tgarchive.feature.thread.cells.DocumentCellTags
import io.github.geiserx.tgarchive.feature.thread.cells.MediaCell
import io.github.geiserx.tgarchive.media.MediaTarget
import io.github.geiserx.tgarchive.media.Playback
import io.github.geiserx.tgarchive.media.PlaybackState
import io.github.geiserx.tgarchive.media.PlaybackStatus
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

internal class FakePlayback : Playback {
    override val state = MutableStateFlow(PlaybackState(null, PlaybackStatus.IDLE, 0, null))
    override fun toggle(target: MediaTarget) {
        state.value = PlaybackState(target, PlaybackStatus.PLAYING, 1200, 4000)
    }
    override fun stop() { state.value = PlaybackState(null, PlaybackStatus.IDLE, 0, null) }
}

class MediaCellTest {
    @get:Rule val compose = createComposeRule()
    private val playback = FakePlayback()
    private var opened: MediaTarget? = null
    private val context = CellContext("ref", false, { MediaSource.Missing }, playback, { opened = it })
    private val file = MessageMedia("key", downloaded = true, fileName = "12_demo.pdf")
    private fun label(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test fun imagesAndFilesOpenEvenWithoutPreview() {
        val kind = mutableStateOf("photo")
        compose.setContent {
            TGArchiveTheme {
                MediaCell(Message(3, Instant.EPOCH, media = file.copy(type = kind.value)).content(), 3, context)
            }
        }
        for (type in listOf("photo", "video", "animation", "document")) {
            compose.runOnIdle { kind.value = type }
            compose.onNode(hasClickAction()).assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(MediaTarget("ref", 3, file.copy(type = type)), opened) }
        }
    }

    @Test fun structuredContentAndFallbacks() {
        val content = mutableStateOf<MessageContent>(MessageContent.ContactCard(Contact("A", "B", "123")))
        compose.setContent { TGArchiveTheme { MediaCell(content.value, 1, context) } }
        compose.onNodeWithText("+123").assertIsDisplayed()
        compose.runOnIdle { content.value = MessageContent.PollCard(Poll("Question", listOf(PollAnswer("A")))) }
        compose.onNodeWithText("Question").assertIsDisplayed()
        compose.runOnIdle { content.value = MessageContent.Location("geo", RawData(geo = GeoPoint(4.0, 6.0)), null) }
        compose.onNodeWithText("4.000000, 6.000000").assertHasClickAction()
        compose.runOnIdle { content.value = MessageContent.Sticker(file.copy(fileName = "a.tgs"), "⭐") }
        compose.onNodeWithContentDescription("⭐", substring = true).assertIsDisplayed()
        compose.runOnIdle { content.value = MessageContent.Unsupported("future") }
        compose.onNodeWithText(label(R.string.preview_kind_unsupported)).assertIsDisplayed()
    }

    @Test fun theTimeOfAStickerStandsAtTheStickerItself() {
        val sticker = mutableStateOf(MessageContent.Sticker(file.copy(fileName = "a.tgs", width = 512, height = 512), "\u2b50"))
        compose.setContent {
            TGArchiveTheme { MediaCell(sticker.value, 1, context) { Text("12:00", Modifier.testTag("time")) } }
        }
        fun bounds() = compose.onNodeWithContentDescription("\u2b50", substring = true).getUnclippedBoundsInRoot()
        fun time() = compose.onNodeWithTag("time").getUnclippedBoundsInRoot()
        // An animated sticker shows as its emoji, with the time right under it.
        assertTrue("${bounds()} ${time()}", time().top - bounds().bottom in (-1).dp..4.dp)
        val emoji = bounds()
        assertTrue("$emoji", emoji.bottom - emoji.top < 120.dp)
        // A wide sticker leaves no empty room above and under it.
        compose.runOnIdle { sticker.value = MessageContent.Sticker(file.copy(fileName = "a.webp", width = 512, height = 256), "\u2b50") }
        val wide = bounds()
        assertEquals(86f, (wide.bottom - wide.top).value, 1f)
        assertEquals(172f, (wide.right - wide.left).value, 1f)
        assertEquals(wide.bottom.value, time().bottom.value, 1f)
    }

    @Test fun atALargeFontTheEmojiOfAFailedStickerStaysClearOfTheTime() {
        val sticker = MessageContent.Sticker(file.copy(fileName = "a.webp", width = 512, height = 256), "\u2b50")
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                TGArchiveTheme { MediaCell(sticker, 1, context) { Text("12:00", Modifier.testTag("time")) } }
            }
        }
        val emoji = compose.onNodeWithContentDescription("\u2b50", substring = true).getUnclippedBoundsInRoot()
        val time = compose.onNodeWithTag("time").getUnclippedBoundsInRoot()
        // Android 14 and later enlarge big letters less than small ones.
        assertTrue("$emoji has room for its line", emoji.bottom - emoji.top >= 72.dp)
        assertTrue("$emoji $time", time.top >= emoji.bottom - 1.dp)
    }

    @Test fun aLiveLocationSaysWhenItWasThere() {
        val live = MessageContent.Location(
            "geo_live", RawData(geoLive = LiveLocation(4.0, 6.0)), null, Instant.parse("2019-05-15T12:00:00Z"),
        )
        compose.setContent { TGArchiveTheme { MediaCell(live, 1, context) } }
        val words = label(R.string.chat_live_location_last).substringBefore("%")
        compose.onNode(hasText(words, substring = true) and hasText("2019", substring = true) and hasText("15", substring = true))
            .assertIsDisplayed()
    }

    @Test fun aLiveLocationWithoutItsTimeSaysOnlyWhenItWasSent() {
        val live = MessageContent.Location(
            "geo_live", RawData(geoLive = LiveLocation(4.0, 6.0)), null, sent = Instant.parse("2019-05-15T12:00:00Z"),
        )
        compose.setContent { TGArchiveTheme { MediaCell(live, 1, context) } }
        val sent = label(R.string.chat_live_location_sent).substringBefore("%")
        compose.onNode(hasText(sent, substring = true) and hasText("2019", substring = true)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.chat_live_location_last).substringBefore("%"), substring = true).assertDoesNotExist()
    }

    @Test fun aLocationNamesItsMapAndSaysWhenNoAppShowsIt() {
        val map = MessageMedia("map", type = "geo", downloaded = true, fileName = "map_0123456789abcdef.png")
        val location = MessageContent.Location("geo", RawData(geo = GeoPoint(4.0, 6.0)), map)
        compose.setContent {
            val base = LocalContext.current
            val noApps = remember(base) {
                object : ContextWrapper(base) {
                    override fun startActivity(intent: Intent?): Unit = throw ActivityNotFoundException("no map app")
                }
            }
            CompositionLocalProvider(LocalContext provides noApps) { TGArchiveTheme { MediaCell(location, 1, context) } }
        }
        compose.onNodeWithContentDescription(label(R.string.chat_location_map)).assertHasClickAction().performClick()
        compose.onNodeWithText(label(R.string.chat_location_no_app), substring = true).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.chat_location_unavailable), substring = true).assertDoesNotExist()
    }

    @Test fun theBubbleShowsAroundAMapThatDidNotLoad() {
        val map = MessageMedia("map", type = "geo", downloaded = true, fileName = "map_0123456789abcdef.png")
        val location = MessageContent.Location("geo", RawData(geo = GeoPoint(4.0, 6.0)), map)
        compose.setContent {
            TGArchiveTheme(darkTheme = false, dynamicColor = false) {
                Box(Modifier.background(Color.White)) { MediaCell(location, 1, context) }
            }
        }
        val image = compose.onNodeWithContentDescription(label(R.string.chat_location_map), useUnmergedTree = true)
            .captureToImage().toPixelMap()
        val middle = image.height / 2
        for ((x, y) in listOf(1 to middle, image.width - 2 to middle, image.width / 2 to 1)) {
            assertEquals("the bubble at $x, $y", Color.White, image[x, y])
        }
        assertNotEquals("the place of the map", Color.White, image[image.width / 8, middle])
    }

    @Test fun playbackAndTranscript() {
        val type = mutableStateOf("voice")
        compose.setContent {
            val media = file.copy(type = type.value, transcript = Transcript(status = "done", text = "ab ".repeat(60)))
            TGArchiveTheme { MediaCell(Message(3, Instant.EPOCH, media = media).content(), 3, context) }
        }
        compose.onNodeWithText(label(R.string.chat_transcript_more)).performClick()
        compose.onNodeWithText(label(R.string.chat_transcript_less)).performClick()
        for (kind in listOf("voice", "audio", "video_note")) {
            compose.runOnIdle { type.value = kind }
            compose.onNode(hasContentDescription(label(when (kind) {
                "voice" -> R.string.preview_kind_voice
                "audio" -> R.string.preview_kind_audio
                else -> R.string.preview_kind_video_note
            }), substring = true)).performClick()
            compose.runOnIdle { assertEquals(kind, playback.state.value.target?.media?.type) }
        }
    }

    @Test fun aTapBesideTheButtonPlaysAndPauses() {
        val noDownload = mutableStateOf(false)
        var taps = 0
        val counting = object : Playback by playback {
            override fun toggle(target: MediaTarget) { taps++ }
        }
        val media = file.copy(type = "voice", duration = 14.0, transcript = Transcript(status = "done", text = "ab ".repeat(60)))
        compose.setContent {
            TGArchiveTheme {
                MediaCell(MessageContent.Voice(media), 3, CellContext("ref", noDownload.value, { MediaSource.Missing }, counting, {}))
            }
        }
        val wave = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        wave.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, taps) }
        compose.onNodeWithText("0:14").performTouchInput { click() }
        compose.runOnIdle { assertEquals(2, taps) }
        // The button counts once, and the transcript under the row is not part of it.
        compose.onNode(hasContentDescription(label(R.string.preview_kind_voice), substring = true)).performClick()
        compose.runOnIdle { assertEquals(3, taps) }
        compose.onNodeWithText(label(R.string.chat_transcript_more)).performClick()
        compose.onNodeWithText(label(R.string.chat_transcript_less)).assertExists()
        compose.runOnIdle { assertEquals(3, taps) }
        compose.runOnIdle { noDownload.value = true }
        wave.performTouchInput { click() }
        compose.runOnIdle { assertEquals(3, taps) }
    }

    @Test fun blockedAudioNeverResolvesOrShowsTranscript() {
        val restricted = CellContext("ref", true, { error("unexpected request") }, playback, { error("unexpected open") })
        compose.setContent {
            TGArchiveTheme {
                MediaCell(MessageContent.Voice(file.copy(transcript = Transcript(status = "done", text = "hidden"))), 4, restricted)
            }
        }
        compose.onNodeWithText(label(R.string.media_downloads_off)).assertIsDisplayed()
        compose.onNodeWithText("hidden").assertDoesNotExist()
    }

    @Test fun aLongPressOnADocumentOffersSaveAs() {
        var saved: MediaTarget? = null
        val withSave = CellContext("ref", false, { MediaSource.Missing }, playback, { opened = it }, onSaveAs = { saved = it })
        val document = file.copy(type = "document")
        compose.setContent { TGArchiveTheme { MediaCell(MessageContent.Document(document), 3, withSave) } }
        compose.onNodeWithTag(DocumentCellTags.SAVE_AS).assertDoesNotExist()
        compose.onNodeWithText("demo.pdf", substring = true).performTouchInput { longClick() }
        compose.onNodeWithTag(DocumentCellTags.SAVE_AS).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(MediaTarget("ref", 3, document), saved)
            assertNull(opened)
        }
        compose.onNodeWithTag(DocumentCellTags.SAVE_AS).assertDoesNotExist()
    }

    @Test fun aDocumentShowsADownloadButton() {
        var saved: MediaTarget? = null
        val document = file.copy(type = "document")
        val withSave = CellContext("ref", false, { MediaSource.Missing }, playback, { opened = it }, onSaveAs = { saved = it })
        compose.setContent { TGArchiveTheme { MediaCell(MessageContent.Document(document), 3, withSave) } }
        compose.onNodeWithTag(DocumentCellTags.DOWNLOAD).assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals(label(R.string.media_save_as)).performClick()
        compose.runOnIdle {
            assertEquals(MediaTarget("ref", 3, document), saved)
            assertNull(opened)
        }
    }

    @Test fun aDocumentThatCannotDownloadOffersNoSaveAs() {
        val restricted = CellContext("ref", true, { error("unexpected request") }, playback, { error("unexpected open") },
            onSaveAs = { error("unexpected save") })
        compose.setContent { TGArchiveTheme { MediaCell(MessageContent.Document(file.copy(type = "document")), 3, restricted) } }
        compose.onNodeWithText(label(R.string.media_downloads_off)).performTouchInput { longClick() }
        compose.onNodeWithTag(DocumentCellTags.SAVE_AS).assertDoesNotExist()
        compose.onNodeWithTag(DocumentCellTags.DOWNLOAD).assertDoesNotExist()
    }

    @Test fun aLongFileNameKeepsItsEndingWhole() {
        val name = mutableStateOf("")
        compose.setContent {
            TGArchiveTheme { MediaCell(MessageContent.Document(file.copy(type = "document", fileName = name.value)), 3, context) }
        }
        // Many lengths, because only some of them end a line inside the ending.
        for (length in 8..60) {
            val full = "cabin-trip-budget-".repeat(4).take(length) + ".pdf"
            compose.runOnIdle { name.value = full }
            // The node still says the whole name.
            val node = compose.onNodeWithText(full, useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { val _ = it(layouts) }
            val layout = layouts.single()
            val drawn = layout.layoutInput.text.text
            val dot = drawn.lastIndexOf('.')
            assertTrue("$drawn ends with its ending", drawn.endsWith(".pdf"))
            assertEquals("the ending of $drawn is on one line", layout.getLineForOffset(dot), layout.getLineForOffset(drawn.length - 1))
            assertTrue(layout.lineCount <= 2)
            assertEquals("all of $drawn is drawn", drawn.length, layout.getLineEnd(layout.lineCount - 1))
            for (line in 0 until layout.lineCount) assertTrue(layout.getLineRight(line) <= layout.layoutInput.constraints.maxWidth)
            assertTrue("only a name that needs it is cut: $drawn", "…" in drawn || drawn.replace("\u200B", "") == full)
            if (length < 20) assertFalse(drawn, "…" in drawn)
        }
    }
}
