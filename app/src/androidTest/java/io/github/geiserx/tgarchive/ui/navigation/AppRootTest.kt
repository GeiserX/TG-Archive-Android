package io.github.geiserx.tgarchive.ui.navigation

import android.app.Activity
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.session.Hints
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.session.SessionStore
import io.github.geiserx.tgarchive.session.SessionVault
import io.github.geiserx.tgarchive.session.StoredSession
import io.github.geiserx.tgarchive.ui.shared.ErrorBannerTags
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The root phase switch against a real SessionStore with an in-memory vault and a fake demo. */
@RunWith(AndroidJUnit4::class)
class AppRootTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var cleanups = 0

    private val vault = MemoryVault()

    private val store = SessionStore(
        vault = vault,
        scope = scope,
        demoFactory = {
            Proxy.newProxyInstance(
                ArchiveRepository::class.java.classLoader,
                arrayOf(ArchiveRepository::class.java),
            ) { _, method, _ -> error("unused: ${method.name}") } as ArchiveRepository
        },
        cleanup = { _, _ -> cleanups++ },
        cacheDir = null,
    )

    @After
    fun tearDown() = scope.cancel()

    private fun waitFor(tag: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun restoreWithoutASavedSessionShowsConnect() {
        compose.setContent { TGArchiveTheme(dynamicColor = false) { AppRoot(store, BlankScreens) } }
        waitFor(RootTags.CONNECT)
        compose.onNodeWithTag(RootTags.RESTORING).assertDoesNotExist()
    }

    @Test
    fun anUnreadableLoginWarnsOnConnectUntilDismissed() {
        vault.failLoad = true
        compose.setContent { TGArchiveTheme(dynamicColor = false) { AppRoot(store, BlankScreens) } }
        waitFor(RootTags.CONNECT)
        compose.onNodeWithTag(RootTags.CONNECTION_BANNER).assertIsDisplayed()
        compose.onNodeWithTag(ErrorBannerTags.DISMISS).performClick()
        compose.onNodeWithTag(RootTags.CONNECTION_BANNER).assertDoesNotExist()
        compose.onNodeWithTag(RootTags.CONNECT).assertIsDisplayed()
    }

    @Test
    fun anExpiredLoginThatCannotBeDeletedWarnsOnSignIn() {
        vault.stored = StoredSession("https://archive.example", "reader", "VIEWER", true, "fixture", 1, false, "/")
        vault.failClear = true
        compose.setContent { TGArchiveTheme(dynamicColor = false) { AppRoot(store, BlankScreens) } }
        waitFor(RootTags.SIGN_IN)
        compose.onNodeWithTag(RootTags.CONNECTION_BANNER).assertIsDisplayed()
        compose.onNodeWithTag(ErrorBannerTags.DISMISS).performClick()
        compose.onNodeWithTag(RootTags.CONNECTION_BANNER).assertDoesNotExist()
    }

    /** Pictures of an ended session stay on the device: the form that shows then offers to delete them again. */
    private fun picturesThatStayedGoFrom(form: String) {
        val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "root-test")
        try {
            val cache = File(root, "archive-http").apply { mkdirs() }
            val picture = File(cache, "entry").apply { writeText("photo") }
            val works = AtomicBoolean()
            val tries = AtomicInteger()
            val store = SessionStore(
                vault, scope, { error("no demo") }, { _, _ -> }, cache,
                deleteFolder = { tries.incrementAndGet(); works.get() && it.deleteRecursively() },
            )
            compose.setContent { TGArchiveTheme(dynamicColor = false) { AppRoot(store, BlankScreens) } }
            waitFor(form)
            waitFor(ErrorBannerTags.RETRY)
            val before = tries.get()
            compose.onNodeWithTag(ErrorBannerTags.RETRY).performClick()
            compose.waitUntil(5_000) { tries.get() == before + 1 }
            waitFor(ErrorBannerTags.RETRY)
            works.set(true)
            compose.onNodeWithTag(ErrorBannerTags.RETRY).performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag(RootTags.CONNECTION_BANNER).fetchSemanticsNodes().isEmpty() }
            assertEquals(false, picture.exists())
            compose.onNodeWithTag(form).assertIsDisplayed()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun picturesThatStayedCanBeDeletedFromConnect() = picturesThatStayedGoFrom(RootTags.CONNECT)

    @Test
    fun picturesThatStayedCanBeDeletedFromSignIn() {
        vault.stored = StoredSession("https://archive.example", "reader", "VIEWER", true, "fixture", 1, false, "/")
        picturesThatStayedGoFrom(RootTags.SIGN_IN)
    }

    @Test
    fun aRetryOfTheConnectionBannerShowsThatItTries() {
        // Nothing listens there, so the check of the saved login fails at once, each time.
        vault.stored = StoredSession("http://127.0.0.1:1", "reader", "VIEWER", true, "fixture", null, false, "/")
        compose.setContent { TGArchiveTheme(dynamicColor = false) { AppRoot(store, BlankScreens) } }
        waitFor(ErrorBannerTags.RETRY)
        compose.onNodeWithTag(ErrorBannerTags.RETRY).performClick()
        compose.onNodeWithTag(ErrorBannerTags.RETRYING).assertIsDisplayed()
        waitFor(ErrorBannerTags.RETRY)
        compose.onNodeWithTag(ErrorBannerTags.RETRYING).assertDoesNotExist()
    }

    @Test
    fun theDemoOpensTheShellWithItsBannerAndExitReturnsToConnect() {
        compose.setContent { TGArchiveTheme(dynamicColor = false) { AppRoot(store, BlankScreens) } }
        waitFor(RootTags.CONNECT)
        runBlocking { store.startDemo() }
        waitFor(RootTags.READY)
        compose.onNodeWithTag(ShellTags.DEMO_BANNER).assertIsDisplayed()
        compose.onNodeWithTag(ShellTags.TAB_CHATS).assertIsDisplayed()

        compose.onNodeWithTag(ShellTags.DEMO_EXIT).performClick()
        waitFor(RootTags.CONNECT)
        compose.onNodeWithTag(RootTags.READY).assertDoesNotExist()
        // Leaving the demo runs the session's cleanup once, after the phase changes.
        compose.waitUntil(timeoutMillis = 10_000) { cleanups > 0 }
        assertEquals(1, cleanups)
    }

    @Test
    fun theFormsStayOutOfTheListOfRecentApps() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val pictures = CopyOnWriteArrayList<Boolean>()
        val activity = compose.runOnUiThread {
            object : Activity() {
                override fun setRecentsScreenshotEnabled(enabled: Boolean) { pictures += enabled }
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivity provides activity) {
                TGArchiveTheme(dynamicColor = false) { AppRoot(store, BlankScreens) }
            }
        }
        waitFor(RootTags.CONNECT)
        compose.waitForIdle()
        // On while the app looks for a login: a system that still has them off gets the change.
        assertEquals(listOf(true, false), pictures)
        runBlocking { store.startDemo() }
        waitFor(RootTags.READY)
        compose.waitForIdle()
        assertEquals(listOf(true, false, true), pictures)
        compose.onNodeWithTag(ShellTags.DEMO_EXIT).performClick()
        waitFor(RootTags.CONNECT)
        compose.waitForIdle()
        assertEquals(listOf(true, false, true, false), pictures)
    }

    @Test
    fun aSavedLoginThatCannotBeDeletedBlocksTheAppUntilARetryDeletesIt() {
        compose.setContent { TGArchiveTheme(dynamicColor = false) { AppRoot(store, BlankScreens) } }
        waitFor(RootTags.CONNECT)
        runBlocking { store.startDemo() }
        waitFor(RootTags.READY)
        vault.stored = StoredSession("https://archive.example", "reader", "VIEWER", true, "fixture", null, false, "/")
        vault.failClear = true
        compose.onNodeWithTag(ShellTags.DEMO_EXIT).performClick()
        waitFor(RootTags.CLEAR_FAILED)
        compose.onNodeWithTag(RootTags.CONNECT).assertDoesNotExist()
        compose.onNodeWithTag(RootTags.SIGN_IN).assertDoesNotExist()
        // A retry that fails again stays on the failure.
        compose.onNodeWithTag(RootTags.CLEAR_RETRY).performClick()
        compose.onNodeWithTag(RootTags.CLEAR_RETRY).assertIsNotEnabled()
        compose.onNodeWithTag(RootTags.CLEAR_FAILED).assertIsDisplayed()
        vault.failClear = false
        // The button is progress while it tries.
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(RootTags.CLEAR_RETRY) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(RootTags.CLEAR_RETRY).performClick()
        waitFor(RootTags.CONNECT)
        assertEquals(null, vault.stored)
    }
}

private class MemoryVault : SessionVault {
    @Volatile var stored: StoredSession? = null
    @Volatile var failLoad = false
    @Volatile var failClear = false
    private var hints = Hints()
    override suspend fun load(): StoredSession? {
        if (failLoad) throw ArchiveException(ApiError.Storage)
        return stored
    }
    override suspend fun save(session: StoredSession) { stored = session }
    override suspend fun clear() {
        if (failClear) throw ArchiveException(ApiError.Storage)
        stored = null
    }
    override suspend fun hints() = hints
    override suspend fun remember(hints: Hints) { this.hints = hints }
}

/** Every signed-in screen as an empty box: these tests look only at the root phases. */
private object BlankScreens : ShellScreens {
    @Composable
    override fun ChatList(
        session: Session,
        archived: Boolean,
        selected: Route.Thread?,
        onOpen: (Route) -> Unit,
        onBack: (() -> Unit)?,
    ) = Box(Modifier.fillMaxSize())

    @Composable
    override fun Topics(
        session: Session,
        ref: String,
        selected: Route.Thread?,
        onOpen: (Route) -> Unit,
        onBack: () -> Unit,
    ) = Box(Modifier.fillMaxSize())

    @Composable
    override fun Thread(
        session: Session,
        route: Route.Thread,
        onOpen: (Route) -> Unit,
        onBack: (() -> Unit)?,
        onClose: () -> Unit,
    ) = Box(Modifier.fillMaxSize())

    @Composable
    override fun Viewer(session: Session, route: Route.Viewer, onBack: () -> Unit) = Box(Modifier.fillMaxSize())

    @Composable
    override fun Search(session: Session, selected: Route.Thread?, onOpen: (Route) -> Unit) =
        Box(Modifier.fillMaxSize())

    @Composable
    override fun Settings(session: Session, onOpen: (Route) -> Unit) = Box(Modifier.fillMaxSize())

    @Composable
    override fun About(session: Session, onBack: () -> Unit) = Box(Modifier.fillMaxSize())
}
