package io.github.geiserx.tgarchive.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import coil3.ColorImage
import coil3.ImageLoader
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.model.ChatsPage
import io.github.geiserx.tgarchive.api.model.Message
import io.github.geiserx.tgarchive.api.model.MessageMedia
import io.github.geiserx.tgarchive.feature.chats.ChatListTags
import io.github.geiserx.tgarchive.feature.chats.FakeListRepository
import io.github.geiserx.tgarchive.feature.chats.chat
import io.github.geiserx.tgarchive.feature.chats.session
import io.github.geiserx.tgarchive.feature.media.MediaViewerTags
import io.github.geiserx.tgarchive.media.MediaFiles
import io.github.geiserx.tgarchive.media.SharedPlayback
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** A photo that failed in the chat, once the server answers again and the reader comes back from the viewer. */
class FailedPictureTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val root by lazy { File(compose.activity.cacheDir, "failed-picture-test") }
    @Volatile private var up = false
    private val loaded = CopyOnWriteArrayList<String>()

    @After fun clean() {
        scope.cancel()
        root.deleteRecursively()
    }

    private fun closeAndSee(close: () -> Unit) {
        val photo = Message(1, Instant.EPOCH, media = MessageMedia("a", type = "photo", downloaded = true, width = 1280, height = 853))
        val repo = FakeListRepository(
            chats = { ChatsPage(listOf(chat("a", "Weekend Hikers"))) },
            chat = { chat("a", "Weekend Hikers") },
            messages = { listOf(photo) },
            source = {
                when (it) {
                    is MediaRequest.Thumb -> MediaSource.Asset("thumb")
                    is MediaRequest.Original -> MediaSource.Asset("original")
                    else -> MediaSource.Missing
                }
            },
        )
        val images = ImageLoader.Builder(compose.activity).diskCache(null).memoryCachePolicy(CachePolicy.DISABLED).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    if (!up) return ErrorResult(null, chain.request, IOException("the server is down"))
                    loaded += chain.request.data.toString().substringAfterLast('/')
                    return SuccessResult(ColorImage(0xff00ff00.toInt(), 960, 640), chain.request)
                }
            })
        }.build()
        val files = MediaFiles(root, { error("no files here") }, { null })
        val screens = AppScreens(NoActions, SharedPlayback(scope, { error("nothing plays here") }), files)
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) { ArchiveShell(session(repo), "failed", screens, imageLoader = images) }
        }
        val failed = hasText(compose.activity.getString(R.string.media_failed))
        fun count(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size
        compose.waitUntil(10_000) { count(ChatListTags.row("a")) == 1 }
        compose.onNodeWithTag(ChatListTags.row("a")).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(failed, useUnmergedTree = true).fetchSemanticsNodes().size == 1 }

        up = true
        compose.onNodeWithTag("message.1").performClick()
        compose.waitUntil(10_000) { count(MediaViewerTags.PHOTO) == 1 }
        // The viewer asked for the preview too, to show while the photo loads.
        compose.waitForIdle()
        loaded.clear()
        compose.onNode(failed, useUnmergedTree = true).assertExists()
        close()
        compose.waitUntil(10_000) { "thumb" in loaded }
        compose.waitUntil(10_000) { compose.onAllNodes(failed, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun thePhotoLoadsAgainAfterDone() = closeAndSee { compose.onNodeWithTag(MediaViewerTags.DONE).performClick() }

    @Test fun thePhotoLoadsAgainAfterBack() =
        closeAndSee { compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() } }
}
