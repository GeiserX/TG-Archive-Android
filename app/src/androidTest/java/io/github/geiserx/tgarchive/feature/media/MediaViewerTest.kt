package io.github.geiserx.tgarchive.feature.media

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ColorImage
import coil3.ImageLoader
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.api.HttpArchiveApi
import io.github.geiserx.tgarchive.api.MediaRequest
import io.github.geiserx.tgarchive.api.MediaSource
import io.github.geiserx.tgarchive.api.model.MessageMedia
import io.github.geiserx.tgarchive.media.MediaTarget
import io.github.geiserx.tgarchive.session.Role
import io.github.geiserx.tgarchive.session.ServerAddress
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.ui.navigation.ProvideSessionImageLoader
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.awaitCancellation
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The viewer's chrome, gating, paging and dismissal. Every source resolves to
 * Missing, so no test touches the network or decodes an image: the photo pages
 * show their status, which is enough to see which page is on screen.
 */
@RunWith(AndroidJUnit4::class)
class MediaViewerTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun session(noDownload: Boolean = false) = Session(
        generation = 1,
        repository = Proxy.newProxyInstance(
            ArchiveRepository::class.java.classLoader,
            arrayOf(ArchiveRepository::class.java),
        ) { _, method, _ ->
            if (method.name == "source") MediaSource.Missing else error("the viewer must not call ${method.name}")
        } as ArchiveRepository,
        host = "archive.example",
        username = "reader",
        role = Role.VIEWER,
        noDownload = noDownload,
        isDemo = false,
    )

    /** A demo-like session whose originals are the test APK's assets under media/, named by key. */
    private fun assetSession() = Session(
        generation = 1,
        repository = Proxy.newProxyInstance(
            ArchiveRepository::class.java.classLoader,
            arrayOf(ArchiveRepository::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "source" -> when (val request = args!![0]) {
                    is MediaRequest.Original -> MediaSource.Asset("media/${request.key}")
                    else -> MediaSource.Missing
                }
                "equals" -> proxy === args!![0]
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "assets"
                else -> error("the viewer must not call ${method.name}")
            }
        } as ArchiveRepository,
        host = null,
        username = null,
        role = Role.ANONYMOUS,
        noDownload = false,
        isDemo = true,
    )

    // The activity, reading the test APK's assets; Media3 reaches them through getApplicationContext().
    private fun assetsContext(): Context = object : ContextWrapper(compose.activity) {
        override fun getAssets(): AssetManager = InstrumentationRegistry.getInstrumentation().context.assets
        override fun getApplicationContext(): Context = this
    }

    private fun photo(id: Long, downloaded: Boolean = true, noDownload: Boolean? = null) =
        MediaTarget("chat", id, MessageMedia(id = "${id}_photo", type = "photo", downloaded = downloaded, noDownload = noDownload))

    private fun video(id: Long, type: String = "video", downloaded: Boolean = true, noDownload: Boolean? = null) =
        MediaTarget("chat", id, MessageMedia(id = "${id}_$type", type = type, downloaded = downloaded, noDownload = noDownload))

    private fun string(id: Int) = compose.activity.getString(id)

    @Composable
    private fun Viewer(
        session: Session,
        items: List<MediaTarget>,
        selected: MediaTarget = items.first(),
        onSelect: (MediaTarget) -> Unit = {},
        onShare: ((MediaTarget) -> Unit)? = {},
        onDismiss: () -> Unit = {},
        onSaveAs: ((MediaTarget) -> Unit)? = {},
    ) {
        TGArchiveTheme(dynamicColor = false) {
            MediaViewer(session, items, selected, onSelect, onShare, onDismiss, onSaveAs = onSaveAs)
        }
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun doneAndBackClose() {
        var dismissed = 0
        compose.setContent { Viewer(session(), listOf(photo(1)), onDismiss = { dismissed++ }) }
        compose.onNodeWithTag(MediaViewerTags.DONE).assertIsDisplayed().performClick()
        assertEquals(1, dismissed)
        pressBack()
        assertEquals(2, dismissed)
    }

    @Test fun shareGoesToTheItemOnScreen() {
        var shared: MediaTarget? = null
        val item = photo(1)
        compose.setContent { Viewer(session(), listOf(item), onShare = { shared = it }) }
        compose.onNodeWithTag(MediaViewerTags.SHARE).assertIsDisplayed().performClick()
        assertEquals(item, shared)
    }

    @Test fun saveAsGoesToTheItemOnScreenNextToShare() {
        var saved: MediaTarget? = null
        val items = listOf(photo(1), photo(2))
        compose.setContent { Viewer(session(), items, selected = items[1], onSaveAs = { saved = it }) }
        compose.onNodeWithTag(MediaViewerTags.SHARE).assertIsDisplayed()
        compose.onNodeWithTag(MediaViewerTags.SAVE_AS).assertIsDisplayed().performClick()
        assertEquals(items[1], saved)
    }

    @Test fun noSaveAsWithoutASaveAction() {
        compose.setContent { Viewer(session(), listOf(photo(1)), onSaveAs = null) }
        compose.onNodeWithTag(MediaViewerTags.SAVE_AS).assertDoesNotExist()
        compose.onNodeWithTag(MediaViewerTags.SHARE).assertIsDisplayed()
    }

    @Test fun noShareWhenThisLoginCannotDownload() {
        compose.setContent { Viewer(session(noDownload = true), listOf(photo(1))) }
        compose.onNodeWithTag(MediaViewerTags.SHARE).assertDoesNotExist()
        compose.onNodeWithTag(MediaViewerTags.SAVE_AS).assertDoesNotExist()
        compose.onNodeWithTag(MediaViewerTags.STATUS, useUnmergedTree = true).assertTextEquals(string(R.string.media_downloads_off))
    }

    @Test fun noShareForARowThatForbidsDownloadOrWasNeverArchived() {
        compose.setContent { Viewer(session(), listOf(photo(1, noDownload = true))) }
        compose.onNodeWithTag(MediaViewerTags.SHARE).assertDoesNotExist()
        compose.onNodeWithTag(MediaViewerTags.SAVE_AS).assertDoesNotExist()
        compose.onNodeWithTag(MediaViewerTags.STATUS, useUnmergedTree = true).assertTextEquals(string(R.string.media_downloads_off))
    }

    @Test fun noShareWithoutAShareAction() {
        compose.setContent { Viewer(session(), listOf(photo(1)), onShare = null) }
        compose.onNodeWithTag(MediaViewerTags.SHARE).assertDoesNotExist()
        compose.onNodeWithTag(MediaViewerTags.DONE).assertIsDisplayed()
    }

    @Test fun aSkippedFileSaysWhyAsItsCellDoes() {
        val big = MediaTarget("chat", 2, MessageMedia(id = "2_photo", type = "photo", downloaded = true, skipReason = "oversize"))
        compose.setContent { Viewer(session(), listOf(big)) }
        compose.onNodeWithTag(MediaViewerTags.STATUS, useUnmergedTree = true)
            .assertTextEquals(string(R.string.chat_media_too_large))
    }

    @Test fun aTapHidesAndShowsTheBars() {
        compose.setContent { Viewer(session(), listOf(photo(1, downloaded = false))) }
        compose.onNodeWithTag(MediaViewerTags.STATUS, useUnmergedTree = true).assertTextEquals(string(R.string.media_missing))
        compose.onNodeWithTag(MediaViewerTags.STATUS, useUnmergedTree = true).performClick()
        compose.onNodeWithTag(MediaViewerTags.DONE).assertDoesNotExist()
        compose.onNodeWithTag(MediaViewerTags.STATUS, useUnmergedTree = true).performClick()
        compose.onNodeWithTag(MediaViewerTags.DONE).assertIsDisplayed()
    }

    // Two pages with different texts: the pager also composes the page next
    // to the settled one, so one text names exactly one status.
    private fun cannotPlayShowsTheBarsAndTakesATap(video: MediaTarget) {
        val session = session()
        compose.setContent { Viewer(session, listOf(photo(1, downloaded = false), video)) }
        val photoStatus = hasTestTag(MediaViewerTags.STATUS) and hasText(string(R.string.media_missing))
        val videoStatus = hasTestTag(MediaViewerTags.STATUS) and hasText(string(R.string.media_downloads_off))
        // Hide the bars on the photo, then swipe to a video that cannot play.
        compose.onNode(photoStatus, useUnmergedTree = true).performClick()
        compose.onNodeWithTag(MediaViewerTags.DONE).assertDoesNotExist()
        compose.onNodeWithTag(MediaViewerTags.PAGER).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithTag(MediaViewerTags.DONE).assertIsDisplayed()
        // Its status hides and shows the bars like a photo's.
        compose.onNode(videoStatus, useUnmergedTree = true).performClick()
        compose.onNodeWithTag(MediaViewerTags.DONE).assertDoesNotExist()
        compose.onNode(videoStatus, useUnmergedTree = true).performClick()
        compose.onNodeWithTag(MediaViewerTags.DONE).assertIsDisplayed()
    }

    @Test fun aVideoThatCannotPlayShowsTheBarsAgainAndTakesATap() =
        cannotPlayShowsTheBarsAndTakesATap(video(2, noDownload = true))

    @Test fun aRoundVideoThatCannotPlayShowsTheBarsAgainAndTakesATap() =
        cannotPlayShowsTheBarsAndTakesATap(video(2, type = "video_note", noDownload = true))

    private fun roundVideoAction(): String? = runCatching {
        compose.onNodeWithTag(MediaViewerTags.VIDEO).fetchSemanticsNode().config[SemanticsActions.OnClick].label
    }.getOrNull()

    @Test fun aRoundVideoLeavesRoomForItsTimeInALowWindow() {
        val context = assetsContext()
        val clip = video(1, type = "video_note").let { it.copy(media = it.media.copy(id = "long-clip.mp4")) }
        val session = assetSession()
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                Box(Modifier.requiredHeight(320.dp).testTag("window")) { Viewer(session, listOf(clip)) }
            }
        }
        val time = hasText(" / ", substring = true)
        compose.waitUntil(10_000) { compose.onAllNodes(time, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val window = compose.onNodeWithTag("window").fetchSemanticsNode().boundsInRoot
        val circle = compose.onNodeWithTag(MediaViewerTags.VIDEO).fetchSemanticsNode()
        val text = compose.onNode(time, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
        // The size it measured, not the part of it that shows.
        assertTrue("time at ${text.positionInRoot}, ${text.size}, in $window", text.size.height > 0 &&
            text.positionInRoot.y >= circle.positionInRoot.y + circle.size.height &&
            text.positionInRoot.y + text.size.height <= window.bottom)
        assertEquals("still a circle", circle.size.width.toFloat(), circle.size.height.toFloat(), 1f)
        assertTrue("and still there", circle.size.height > 0)
    }

    private fun aVideoThatDoesNotLoadCanBeTriedAgain(type: String) {
        // The clip is nowhere until [found]: first the app's own assets, then the test's.
        var found = false
        val both = assetsContext()
        val context = object : ContextWrapper(compose.activity) {
            override fun getAssets(): AssetManager = if (found) both.assets else compose.activity.assets
            override fun getApplicationContext(): Context = this
        }
        val clip = video(1, type).let { it.copy(media = it.media.copy(id = "long-clip.mp4")) }
        val session = assetSession()
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context) { Viewer(session, listOf(clip)) }
        }
        fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        compose.waitUntil(10_000) { shows(MediaViewerTags.STATUS) }
        compose.onNodeWithTag(MediaViewerTags.STATUS, useUnmergedTree = true).assertTextEquals(string(R.string.media_failed))
        // The controls of the player hide by themselves after 5 s. Done must not go with them.
        val end = SystemClock.elapsedRealtime() + 7_000
        while (SystemClock.elapsedRealtime() < end) {
            compose.onNodeWithTag(MediaViewerTags.DONE).assertIsDisplayed()
            SystemClock.sleep(100)
        }
        // Still nothing there: it says so again.
        compose.onNodeWithTag(MediaViewerTags.RETRY).assertIsDisplayed().performClick()
        compose.waitUntil(10_000) { shows(MediaViewerTags.RETRY) }
        compose.onNodeWithTag(MediaViewerTags.DONE).assertIsDisplayed()
        found = true
        compose.onNodeWithTag(MediaViewerTags.RETRY).performClick()
        compose.waitUntil(10_000) { shows(MediaViewerTags.VIDEO) }
        SystemClock.sleep(1_000)
        compose.waitForIdle()
        assertTrue("it plays", shows(MediaViewerTags.VIDEO) && !shows(MediaViewerTags.STATUS))
    }

    @Test fun aVideoThatDoesNotLoadKeepsDoneAndCanBeTriedAgain() = aVideoThatDoesNotLoadCanBeTriedAgain("video")

    @Test fun aRoundVideoThatDoesNotLoadKeepsDoneAndCanBeTriedAgain() = aVideoThatDoesNotLoadCanBeTriedAgain("video_note")

    /** The viewer on a video that the server answers with [response]. [check] gets the number of requests so far. */
    private fun videoAnsweredWith(type: String, response: MockResponse, check: (requests: () -> Int) -> Unit) {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = response
        }
        server.start()
        val api = HttpArchiveApi(ServerAddress.parse("http://127.0.0.1:${server.port}"))
        try {
            val session = Session(1, api, null, null, Role.VIEWER, false, false)
            compose.setContent { Viewer(session, listOf(video(1, type))) }
            val status = hasTestTag(MediaViewerTags.STATUS)
            // The player tries a few times by itself first.
            compose.waitUntil(20_000) { compose.onAllNodes(status, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            check { server.requestCount }
        } finally {
            api.stop()
            server.close()
        }
    }

    private fun aVideoWithoutRetry(type: String, code: Int, words: Int) = videoAnsweredWith(type, MockResponse(code = code)) {
        compose.onNodeWithTag(MediaViewerTags.STATUS, useUnmergedTree = true).assertTextEquals(string(words))
        compose.onNodeWithTag(MediaViewerTags.RETRY).assertDoesNotExist()
        compose.onNodeWithTag(MediaViewerTags.DONE).assertIsDisplayed()
    }

    @Test fun aRefusedVideoSaysSoWithoutARetry() = aVideoWithoutRetry("video", 403, R.string.media_downloads_off)

    @Test fun aMissingRoundVideoSaysSoWithoutARetry() = aVideoWithoutRetry("video_note", 404, R.string.chat_file_missing)

    private fun busy(code: Int, seconds: Int) = MockResponse.Builder().code(code).addHeader("Retry-After", "$seconds").build()

    private fun theRetryWaitsForThePause(type: String, code: Int) = videoAnsweredWith(type, busy(code, seconds = 3_600)) { requests ->
        val asked = requests()
        compose.onNodeWithTag(MediaViewerTags.RETRY).assertIsDisplayed().assertIsNotEnabled().performClick()
        SystemClock.sleep(1_000)
        compose.waitForIdle()
        assertEquals("nothing reaches the server in its pause", asked, requests())
    }

    @Test fun theRetryOfAVideoWaitsForThePauseOfABusyServer() = theRetryWaitsForThePause("video", 429)

    @Test fun theRetryOfARoundVideoWaitsForThePauseOfAServerThatIsDown() = theRetryWaitsForThePause("video_note", 503)

    @Test fun theRetryOfAVideoWorksOnceThePauseIsOver() {
        val start = SystemClock.elapsedRealtime()
        // Longer than the player waits by itself, so it stops at the first answer.
        videoAnsweredWith("video", busy(429, seconds = 6)) { requests ->
            val asked = requests()
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag(MediaViewerTags.RETRY) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("not before the pause is over", SystemClock.elapsedRealtime() - start >= 6_000)
            compose.onNodeWithTag(MediaViewerTags.RETRY).performClick()
            compose.waitUntil(5_000) { requests() > asked }
        }
    }

    @Test fun goingToTheBackgroundPausesAPlayingClip() {
        val context = assetsContext()
        // 30 s long, so it cannot pause by reaching its end during the test.
        val clip = video(1, type = "video_note").let {
            it.copy(media = it.media.copy(id = "long-clip.mp4"))
        }
        val session = assetSession()
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context) { Viewer(session, listOf(clip)) }
        }
        val pause = string(R.string.chat_pause)
        val play = string(R.string.chat_play)
        compose.waitUntil(10_000) { roundVideoAction() == pause }

        // Home: the activity stops. Back: it stays paused.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(5_000) { roundVideoAction() == play }
        SystemClock.sleep(800)
        compose.waitForIdle()
        assertEquals(play, roundVideoAction())
    }

    @Test fun theVideoControlsStayClearOfTheSystemBars() {
        assumeTrue("insets can be dispatched from API 30", Build.VERSION.SDK_INT >= 30)
        val context = assetsContext()
        val clip = video(1).let { it.copy(media = it.media.copy(id = "long-clip.mp4")) }
        val session = assetSession()
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context) { Viewer(session, listOf(clip)) }
        }
        fun view(id: Int): View? = compose.activity.findViewById(id)
        compose.waitUntil(10_000) { view(androidx.media3.ui.R.id.exo_controller) != null }
        // Buttons under the picture, as upright, and beside it, as sideways.
        for (bars in listOf(Insets.of(0, 0, 0, 130), Insets.of(130, 0, 0, 0), Insets.of(0, 0, 130, 0))) {
            compose.runOnUiThread {
                val type = WindowInsetsCompat.Type.navigationBars()
                val insets = WindowInsetsCompat.Builder().setInsets(type, bars).setInsetsIgnoringVisibility(type, bars).build()
                ViewCompat.dispatchApplyWindowInsets(compose.activity.findViewById(android.R.id.content), insets)
            }
            fun edges() = listOf(androidx.media3.ui.R.id.exo_position, androidx.media3.ui.R.id.exo_duration, androidx.media3.ui.R.id.exo_settings).map {
                val control = view(it)!!
                val at = IntArray(2).also(control::getLocationInWindow)
                Insets.of(at[0], 0, compose.activity.window.decorView.width - at[0] - control.width,
                    compose.activity.window.decorView.height - at[1] - control.height)
            }
            compose.waitUntil(5_000) {
                compose.runOnUiThread { edges() }.all { it.left >= bars.left && it.right >= bars.right && it.bottom >= bars.bottom }
            }
        }
    }

    @Suppress("DEPRECATION") // Only Android 9 and earlier have a band to darken; later ones check the buttons.
    @Test fun theNavigationButtonsAreLightOverTheViewerAndDarkAgainAfterIt() {
        var open by mutableStateOf(false)
        val dark = { compose.runOnUiThread { WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).isAppearanceLightNavigationBars } }
        compose.runOnUiThread { WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).isAppearanceLightNavigationBars = true }
        val band = { compose.runOnUiThread { compose.activity.window.navigationBarColor } }
        compose.runOnUiThread { compose.activity.window.navigationBarColor = android.graphics.Color.WHITE }
        val before = band()
        compose.setContent { if (open) Viewer(session(), listOf(photo(1))) }
        compose.runOnIdle { open = true }
        compose.waitForIdle()
        assertEquals("over the viewer", false, dark())
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) assertEquals("a dark band under them", 0x80000000.toInt(), band())
        compose.runOnIdle { open = false }
        compose.waitForIdle()
        assertEquals("after it", true, dark())
        assertEquals("the band after it", before, band())
    }

    @Test fun aSwipeMovesToTheNextItem() {
        val selections = mutableListOf<Long>()
        val items = listOf(photo(1), photo(2), photo(3))
        compose.setContent { Viewer(session(), items, onSelect = { selections += it.messageId }) }
        compose.onNodeWithTag(MediaViewerTags.PAGER).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(2L, selections.last())
    }

    /** What the photo pages ask for while a finger holds the pager between the first two of three pages, and after it lets go. */
    private fun originalsDuringASwipe(savesData: Boolean): Pair<List<String>, List<String>> {
        val names = CopyOnWriteArrayList<String>()
        val loader = ImageLoader.Builder(compose.activity).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    names += chain.request.data.toString().substringAfterLast('/')
                    return SuccessResult(ColorImage(0xff00ff00.toInt(), 40, 40), chain.request)
                }
            })
        }.build()
        val items = listOf(photo(1), photo(2), photo(3))
        compose.setContent {
            ProvideSessionImageLoader(loader) {
                MediaViewer(assetSession(), items, items[0], {}, null, {}, savesData = { savesData })
            }
        }
        compose.waitUntil(5_000) { names.isNotEmpty() }
        val pager = compose.onNodeWithTag(MediaViewerTags.PAGER)
        pager.performTouchInput {
            down(centerRight)
            repeat(8) { moveBy(Offset(-width / 12f, 0f)) }
        }
        compose.waitForIdle()
        val held = names.toList()
        pager.performTouchInput { up() }
        compose.waitForIdle()
        return held to names.toList()
    }

    @Test fun withDataSaverOnlyTheSettledPageLoads() {
        val (held, settled) = originalsDuringASwipe(savesData = true)
        assertEquals(listOf("1_photo"), held)
        assertEquals(listOf("1_photo", "2_photo"), settled)
    }

    @Test fun withoutDataSaverTheNextPageLoadsDuringTheSwipe() {
        assertTrue("2_photo" in originalsDuringASwipe(savesData = false).first)
    }

    /** The viewer on three photos whose files never finish, on a network that starts free. */
    private inner class ChangingNetwork {
        @Volatile var savesData = false
        val started = CopyOnWriteArrayList<String>()
        val stopped = CopyOnWriteArrayList<String>()
        private val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }

        init {
            val loader = ImageLoader.Builder(compose.activity).components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        val name = chain.request.data.toString().substringAfterLast('/')
                        started += name
                        try {
                            awaitCancellation()
                        } finally {
                            stopped += name
                        }
                    }
                })
            }.build()
            val items = listOf(photo(1), photo(2), photo(3))
            compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
            compose.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    ProvideSessionImageLoader(loader) {
                        MediaViewer(assetSession(), items, items[0], {}, null, {}, savesData = { savesData })
                    }
                }
            }
            compose.waitUntil(5_000) { started.isNotEmpty() }
            compose.waitForIdle()
            assertEquals(listOf("1_photo"), started.toList())
        }

        fun leaveAndReturn() = compose.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        /** A finger holds the pager between the first two pages. */
        fun drag() {
            compose.onNodeWithTag(MediaViewerTags.PAGER).performTouchInput {
                down(centerRight)
                repeat(8) { moveBy(Offset(-width / 12f, 0f)) }
            }
            compose.waitForIdle()
        }
    }

    @Test fun aPageThatAppearsAfterTheNetworkChangedWaits() {
        val viewer = ChangingNetwork()
        viewer.savesData = true
        viewer.drag()
        assertEquals("same page, another network", listOf("1_photo"), viewer.started.toList())
    }

    @Test fun aPageThatLoadsAheadStopsWhenDataSaverHoldsTheAppBack() {
        val viewer = ChangingNetwork()
        viewer.drag()
        compose.waitUntil(5_000) { "2_photo" in viewer.started }
        viewer.savesData = true
        viewer.leaveAndReturn()
        compose.waitUntil(5_000) { "2_photo" in viewer.stopped }
        assertTrue("the page on screen goes on", "1_photo" !in viewer.stopped)
    }

    /** The system's own message about Data Saver, with the viewer open and no return to the app. */
    @Test fun aPageThatLoadsAheadStopsWhenTheReaderTurnsDataSaverOn() {
        val viewer = ChangingNetwork()
        viewer.drag()
        compose.waitUntil(5_000) { "2_photo" in viewer.started }
        try {
            viewer.savesData = true
            shell("cmd netpolicy set restrict-background true")
            compose.waitUntil(10_000) { "2_photo" in viewer.stopped }
        } finally {
            shell("cmd netpolicy set restrict-background false")
        }
    }

    private fun shell(command: String) {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(output).use { while (it.read() >= 0) { /* to its end */ } }
    }

    /** The system allows an app about a hundred network callbacks. The viewer must open without one too. */
    @Test fun theViewerOpensWhenTheSystemTakesNoMoreNetworkCallbacks() {
        val network = compose.activity.getSystemService(ConnectivityManager::class.java)
        val taken = mutableListOf<ConnectivityManager.NetworkCallback>()
        try {
            var full = false
            while (!full && taken.size < 1_000) {
                val callback = ConnectivityManager.NetworkCallback()
                try {
                    network.registerDefaultNetworkCallback(callback)
                    taken += callback
                } catch (_: RuntimeException) {
                    full = true
                }
            }
            assertTrue("the limit was reached", full)
            val viewer = ChangingNetwork()
            viewer.drag()
            compose.waitUntil(5_000) { "2_photo" in viewer.started }
            viewer.savesData = true
            viewer.leaveAndReturn()
            compose.waitUntil(5_000) { "2_photo" in viewer.stopped }
        } finally {
            taken.forEach(network::unregisterNetworkCallback)
        }
    }

    @Test fun theScreenKeepsTheSwipedItemThroughRecreation() {
        val targets = ViewerTargets()
        val items = listOf(photo(1), photo(2))
        targets.open(items[0], items)
        val route = Route.Viewer("chat", 1, "1_photo")
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TGArchiveTheme(dynamicColor = false) {
                MediaViewerScreen(session(), route, targets, playback = null, onShare = null, onBack = {})
            }
        }
        compose.onNodeWithTag(MediaViewerTags.PAGER).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(2L, targets.items("chat", 1, "1_photo")!!.selected.messageId)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(2L, targets.items("chat", 1, "1_photo")!!.selected.messageId)
        compose.onNodeWithTag(MediaViewerTags.DONE).assertIsDisplayed()
    }

    @Test fun anUnknownRouteCloses() {
        var closed = 0
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) {
                MediaViewerScreen(session(), Route.Viewer("chat", 4, "4_photo"), ViewerTargets(), null, null) { closed++ }
            }
        }
        compose.waitForIdle()
        assertEquals(1, closed)
        compose.onNodeWithTag(MediaViewerTags.VIEWER).assertDoesNotExist()
    }

    @Test fun doneForgetsTheItems() {
        val targets = ViewerTargets()
        targets.open(photo(1))
        var closed = 0
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) {
                MediaViewerScreen(session(), Route.Viewer("chat", 1, "1_photo"), targets, null, null) { closed++ }
            }
        }
        compose.onNodeWithTag(MediaViewerTags.DONE).performClick()
        assertEquals(1, closed)
        assertNull(targets.items("chat", 1, "1_photo"))
    }
}
