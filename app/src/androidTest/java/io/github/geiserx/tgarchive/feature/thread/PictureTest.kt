package io.github.geiserx.tgarchive.feature.thread

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ColorImage
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.network.HttpException
import coil3.network.NetworkHeaders
import coil3.network.NetworkResponse
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Size
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.api.model.MessageMedia
import io.github.geiserx.tgarchive.api.model.RawData
import io.github.geiserx.tgarchive.feature.thread.cells.CellContext
import io.github.geiserx.tgarchive.feature.thread.cells.PICTURE_LOADING_TAG
import io.github.geiserx.tgarchive.ui.navigation.ProvideSessionImageLoader
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Which files a photo loads, at what size, and how a picture bubble is laid out. */
class PictureTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val loads = CopyOnWriteArrayList<Pair<String, Size>>()
    private val limits = CopyOnWriteArrayList<Size>()
    private var color = 0

    /** Holds every load while it is set. */
    private var gate: CompletableDeferred<Unit>? = null

    /** Holds the originals only. */
    private var originals: CompletableDeferred<Unit>? = null
    private var shown by mutableStateOf(emptyList<Message>())
    private var closed by mutableStateOf(0)
    private val photo = MessageMedia(id = "a", type = "photo", downloaded = true, width = 1280, height = 853)

    private fun loader(thumbWidth: Int, thumbHeight: Int, thumbError: Throwable?, originalError: Throwable?) = ImageLoader.Builder(context)
        .diskCache(null).memoryCachePolicy(CachePolicy.DISABLED)
        .components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    val name = chain.request.data.toString().substringAfterLast('/')
                    gate?.await()
                    if (name.startsWith("original")) originals?.await()
                    limits += chain.request.maxBitmapSize
                    loads += name to chain.size
                    if (name.startsWith("thumb") && thumbError != null) return ErrorResult(null, chain.request, thumbError)
                    if (name.startsWith("original") && originalError != null) return ErrorResult(null, chain.request, originalError)
                    val thumb = name.startsWith("thumb")
                    return SuccessResult(ColorImage(color, if (thumb) thumbWidth else 960, if (thumb) thumbHeight else 640), chain.request, DataSource.DISK)
                }
            })
        }.build()

    private fun show(
        messages: List<Message>, noDownload: Boolean = false, thumbWidth: Int = 100, thumbHeight: Int = thumbWidth * 2 / 3,
        thumbError: Throwable? = null, originalError: Throwable? = null, color: Int = 0xff00ff00.toInt(),
        width: Dp = 360.dp, senders: Boolean = false, fontScale: Float = 1f,
    ) {
        this.color = color
        val cells = CellContext("ref", noDownload, { request ->
            when (request) {
                is MediaRequest.Thumb -> MediaSource.Asset("thumb-${request.key}")
                is MediaRequest.Original -> MediaSource.Asset("original-${request.key}")
                else -> MediaSource.Missing
            }
        }, FakePlayback(), {}, viewerClosed = { closed })
        shown = messages
        val images = loader(thumbWidth, thumbHeight, thumbError, originalError)
        compose.setContent {
            val row = shown.threadRows(ZoneOffset.UTC, noDownload).rows.last()
            TGArchiveTheme(darkTheme = true, dynamicColor = false) {
                ProvideSessionImageLoader(images) {
                    DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(fontScale)) {
                        Box(Modifier.size(width, 600.dp).testTag("root")) { MessageRow(row, cells, null, senders, null) {} }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun message(id: Long = 1, media: MessageMedia = photo, text: String? = null, group: String? = null) =
        Message(id, Instant.EPOCH, text = text, media = media, rawData = RawData(groupedId = group))

    private fun names() = loads.map { it.first }

    @Test fun theOriginalFollowsTheThumbnailAtTheSizeOfTheCell() {
        show(listOf(message()))
        compose.waitUntil(5_000) { loads.size == 2 }
        assertEquals(listOf("thumb-a", "original-a"), names())
        val cell = compose.onNodeWithTag("message.1").fetchSemanticsNode().size
        // Rounded up, so a dragged divider does not ask again at every pixel.
        fun step(pixels: Int) = Dimension((pixels + 127) / 128 * 128)
        assertEquals(step(cell.width), loads.last().second.width)
        assertEquals(step(cell.height), loads.last().second.height)
        // The limit for a panorama too, or it stays soft in a cell that grows within a step.
        assertEquals(Size(step(cell.width).px * 2, step(cell.height).px * 2), limits.last())
    }

    private fun signs() = compose.onAllNodesWithTag(PICTURE_LOADING_TAG, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun aPictureOnItsWaySaysThatItLoads() {
        val held = CompletableDeferred<Unit>()
        gate = held
        show(listOf(message()))
        compose.waitUntil(5_000) { signs() == 1 }
        compose.onNodeWithTag(PICTURE_LOADING_TAG, useUnmergedTree = true).assertIsDisplayed()
        held.complete(Unit)
        compose.waitUntil(5_000) { signs() == 0 }
    }

    @Test fun withoutAThumbnailTheOriginalOnItsWaySaysThatItLoads() {
        val held = CompletableDeferred<Unit>()
        originals = held
        show(listOf(message()), thumbError = HttpException(NetworkResponse(code = 404)))
        compose.waitUntil(5_000) { signs() == 1 }
        held.complete(Unit)
        compose.waitUntil(5_000) { signs() == 0 }
        compose.onNodeWithText(context.getString(R.string.media_missing), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aThumbnailWithoutItsOriginalYetIsNoWait() {
        originals = CompletableDeferred()
        show(listOf(message()))
        compose.waitUntil(5_000) { names() == listOf("thumb-a") }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(0, signs())
    }

    @Test fun aThumbnailThatIsSharpEnoughIsTheOnlyRequest() {
        show(listOf(message()), thumbWidth = 4_000)
        assertEquals(listOf("thumb-a"), names())
    }

    @Test fun aWideThumbnailTooLowForTheCellIsReplacedToo() {
        show(listOf(message(media = photo.copy(width = 8_000, height = 2_000))), thumbWidth = 4_000, thumbHeight = 10)
        compose.waitUntil(5_000) { loads.size == 2 }
        assertEquals(listOf("thumb-a", "original-a"), names())
    }

    @Test fun aRefusedOriginalSaysSoOverTheThumbnail() {
        show(listOf(message()), originalError = HttpException(NetworkResponse(code = 403)))
        compose.waitUntil(5_000) { loads.size == 2 }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.media_downloads_off), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun aRefusedThumbnailIsFinal() {
        show(listOf(message()), thumbError = HttpException(NetworkResponse(code = 403)))
        compose.onNodeWithText(context.getString(R.string.media_downloads_off), useUnmergedTree = true).assertIsDisplayed()
        assertEquals(listOf("thumb-a"), names())
    }

    /** Time for a load to arrive and to answer: Compose is idle while Coil still works. */
    private fun settle() = repeat(10) {
        compose.waitForIdle()
        Thread.sleep(100)
    }

    @Test fun aRefusedPictureIsNotAskedForAgainAfterTheViewer() {
        show(listOf(message()), thumbError = HttpException(NetworkResponse(code = 403)))
        settle()
        closed++
        settle()
        assertEquals("a refusal is final", listOf("thumb-a"), names())
    }

    @Test fun aPictureThatShowsIsNotAskedForAgainAfterTheViewer() {
        show(listOf(message()))
        compose.waitUntil(5_000) { loads.size == 2 }
        settle()
        closed++
        settle()
        assertEquals(listOf("thumb-a", "original-a"), names())
    }

    @Test fun aMissingPictureIsNotAskedForAgainAfterTheViewer() {
        val missing = HttpException(NetworkResponse(code = 404))
        show(listOf(message()), thumbError = missing, originalError = missing)
        compose.waitUntil(5_000) { loads.size == 2 }
        settle()
        closed++
        settle()
        assertEquals(listOf("thumb-a", "original-a"), names())
    }

    @Test fun anOriginalThatShowsWithoutItsThumbnailStaysAfterTheViewer() {
        show(listOf(message()), thumbError = IllegalStateException())
        compose.waitUntil(5_000) { loads.size == 2 }
        settle()
        closed++
        settle()
        assertEquals(listOf("thumb-a", "original-a"), names())
    }

    private fun busy(seconds: Int) =
        HttpException(NetworkResponse(code = 429, headers = NetworkHeaders.Builder().set("Retry-After", "$seconds").build()))

    @Test fun aPauseOfTheServerHoldsAfterTheViewer() {
        show(listOf(message()), thumbError = busy(3_600), originalError = busy(3_600))
        compose.waitUntil(5_000) { loads.size == 2 }
        settle()
        closed++
        settle()
        assertEquals("the pause goes on", listOf("thumb-a", "original-a"), names())
    }

    @Test fun afterThePauseOfTheServerAPictureIsAskedForAgain() {
        show(listOf(message()), thumbError = busy(1), originalError = busy(1))
        compose.waitUntil(5_000) { loads.size == 2 }
        settle()
        Thread.sleep(1_100)
        closed++
        compose.waitUntil(5_000) { loads.size == 4 }
    }

    private val sticker = MessageMedia("s", type = "sticker", downloaded = true, fileName = "a.webp", width = 512, height = 512)

    /** At a large font the emoji of a failed sticker has another place than the sticker. */
    private fun closeTheViewerOnASticker(error: Throwable) {
        show(listOf(message(media = sticker)), originalError = error, fontScale = 2f)
        compose.waitUntil(5_000) { loads.size == 1 }
        settle()
        closed++
    }

    private fun aStickerIsNotAskedForAgain(code: Int) {
        closeTheViewerOnASticker(HttpException(NetworkResponse(code = code)))
        settle()
        assertEquals(listOf("original-s"), names())
    }

    @Test fun aRefusedStickerIsNotAskedForAgainAfterTheViewer() = aStickerIsNotAskedForAgain(403)

    @Test fun aMissingStickerIsNotAskedForAgainAfterTheViewer() = aStickerIsNotAskedForAgain(404)

    @Test fun aStickerThatDidNotLoadIsAskedForAgainAfterTheViewer() {
        closeTheViewerOnASticker(IllegalStateException())
        compose.waitUntil(5_000) { loads.size == 2 }
        assertEquals(listOf("original-s", "original-s"), names())
    }

    @Test fun aRefusedOriginalWinsOverAMissingThumbnail() {
        show(
            listOf(message()), thumbError = HttpException(NetworkResponse(code = 404)),
            originalError = HttpException(NetworkResponse(code = 403)),
        )
        compose.waitUntil(5_000) { loads.size == 2 }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.media_downloads_off), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.media_missing), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aReplacedPhotoLoadsAgainUnderTheSameKey() {
        show(listOf(message(media = photo.copy(url = "/media/ref/a"))))
        compose.waitUntil(5_000) { loads.size == 2 }
        color = 0xff0000ff.toInt()
        shown = listOf(message(media = photo.copy(url = "/media/ref/a?v=1")))
        compose.waitUntil(5_000) { loads.size == 4 }
        assertEquals(listOf("thumb-a", "original-a", "thumb-a", "original-a"), names())
        compose.waitForIdle()
        val image = compose.onNodeWithTag("message.1").captureToImage().toPixelMap()
        assertTrue("the new picture shows", image[image.width / 2, image.height / 2].blue > 0.9f)
    }

    @Test fun aPhotoTooBigForAListAndWithoutAPreviewSaysThatATapOpensIt() {
        show(listOf(message(media = photo.copy(fileSize = 6L shl 20))), thumbError = HttpException(NetworkResponse(code = 404)))
        compose.onNodeWithText(context.getString(R.string.media_open), useUnmergedTree = true).assertIsDisplayed()
        assertEquals(listOf("thumb-a"), names())
    }

    @Test fun aMissingThumbnailFallsBackToTheOriginal() {
        show(listOf(message()), thumbError = HttpException(NetworkResponse(code = 404)))
        compose.waitUntil(5_000) { loads.size == 2 }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.media_missing), useUnmergedTree = true).assertDoesNotExist()
        val image = compose.onNodeWithTag("message.1").captureToImage().toPixelMap()
        assertTrue("the original shows", image[image.width / 2, image.height / 2].green > 0.9f)
    }

    @Test fun aDeletedPhotoFadesButItsTimeDoesNot() {
        show(listOf(message().copy(isDeleted = true)), color = 0xff0000ff.toInt())
        compose.waitUntil(5_000) { loads.size == 2 }
        compose.waitForIdle()
        val root = compose.onNodeWithTag("message.1")
        val image = root.captureToImage().toPixelMap()
        assertTrue("the picture is faded", image[image.width / 2, image.height / 2].blue < 0.8f)
        val bubble = root.fetchSemanticsNode().boundsInRoot
        val time = time().translate(-bubble.left, -bubble.top)
        var brightest = 0f
        for (x in time.left.toInt() until time.right.toInt()) for (y in time.top.toInt() until time.bottom.toInt()) {
            brightest = maxOf(brightest, image[x, y].red)
        }
        assertTrue("white time, but its brightest pixel is $brightest", brightest > 0.9f)
    }

    @Test fun everyAlbumPictureIsWideEnoughToTapOnASmallPhone() {
        val tall = photo.copy(width = 600, height = 1200)
        val wide = photo.copy(width = 1600, height = 800)
        show(
            listOf(wide, wide, tall, wide, wide).mapIndexed { i, media -> message(i + 1L, media.copy(id = "p$i"), group = "g") },
            width = 304.dp, senders = true,
        )
        for (id in 1L..5L) compose.onNodeWithTag("message.$id").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val right = listOf(2L, 5L).map { compose.onNodeWithTag("message.$it").fetchSemanticsNode().boundsInRoot.right }
        assertEquals("the rows still end together", right[0], right[1])
    }

    @Test fun albumRowsStayHighEnoughToTapInANarrowBubble() {
        val wide = photo.copy(width = 1600, height = 400)
        show((1L..6L).map { message(it, wide.copy(id = "p$it"), group = "g") }, width = 200.dp, senders = true)
        for (id in 1L..6L) compose.onNodeWithTag("message.$id").assertHeightIsAtLeast(48.dp)
    }

    @Test fun anUnknownServiceActionHasAGlyphAndAKnownOneItsSentence() {
        val service = Message(1, Instant.EPOCH, rawData = RawData(actionType = "new_action"))
        var message by mutableStateOf(service)
        compose.setContent { TGArchiveTheme { ServiceRow(message) } }
        compose.onNodeWithTag("service.glyph", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.chat_service)).assertIsDisplayed()
        message = service.copy(text = "Esme joined")
        compose.onNodeWithText("Esme joined").assertIsDisplayed()
        compose.onNodeWithTag("service.glyph", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aVideoKeepsItsThumbnail() {
        show(listOf(message(media = photo.copy(type = "video"))))
        assertEquals(listOf("thumb-a"), names())
    }

    @Test fun aFailedOriginalLeavesTheThumbnailWithoutAnError() {
        show(listOf(message()), originalError = IllegalStateException())
        compose.waitUntil(5_000) { loads.size == 2 }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.media_failed)).assertDoesNotExist()
        val pixel = compose.onNodeWithTag("message.1").captureToImage().let { it.toPixelMap()[it.width / 2, it.height / 2] }
        assertEquals("the thumbnail's green", 1f, pixel.green, 0.02f)
    }

    @Test fun restrictedPhotosRequestNothing() {
        show(listOf(message()), noDownload = true)
        compose.onNodeWithText(context.getString(R.string.media_downloads_off)).assertIsDisplayed()
        assertEquals(emptyList<String>(), names())
    }

    @Test fun anAlbumIsOneGridWithEveryPictureInIt() {
        show((1L..4L).map { message(it, photo.copy(id = "p$it"), text = if (it == 1L) "Caption" else null, group = "g") })
        val tiles = (1L..4L).map { compose.onNodeWithTag("message.$it").assertHasClickAction().fetchSemanticsNode().boundsInRoot }
        assertEquals("two on the first row", tiles[0].top, tiles[1].top)
        assertTrue("two under them", tiles[2].top >= tiles[0].bottom)
        assertEquals("the rows are equally wide", tiles[1].right, tiles[3].right)
        assertTrue(compose.onNodeWithText("Caption").fetchSemanticsNode().boundsInRoot.top >= tiles[2].bottom)
    }

    @Test fun thePictureReachesTheEdgesAndTheTimeStandsOnItOrAfterTheCaption() {
        show(listOf(message(text = "Hi")))
        val bubble = compose.onNodeWithTag("message.1").fetchSemanticsNode().boundsInRoot
        val picture = compose.onNodeWithContentDescription(context.getString(R.string.preview_kind_photo), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(bubble.left, picture.left)
        assertEquals(bubble.right, picture.right)
        assertEquals(bubble.top, picture.top)
        val caption = compose.onNodeWithText("Hi", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val time = time()
        assertTrue("one line: caption $caption, time $time", time.top < caption.bottom && time.left > caption.right)
    }

    @Test fun withoutACaptionTheTimeIsOnThePicture() {
        show(listOf(message()))
        val picture = compose.onNodeWithTag("message.1").fetchSemanticsNode().boundsInRoot
        val time = time()
        assertTrue(time.top > picture.top && time.bottom < picture.bottom && time.right < picture.right)
    }

    private fun time() = compose.onAllNodes(hasText(":", substring = true), useUnmergedTree = true)
        .fetchSemanticsNodes().last().boundsInRoot
}
