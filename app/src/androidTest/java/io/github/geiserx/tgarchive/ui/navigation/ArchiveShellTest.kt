package io.github.geiserx.tgarchive.ui.navigation

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.session.Role
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.ui.shared.ErrorBannerTags
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The shell on a phone-sized and a tablet-sized window, with fake screens
 * that show which route they got and offer buttons to navigate.
 */
@RunWith(AndroidJUnit4::class)
class ArchiveShellTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val phone = DpSize(411.dp, 891.dp)
    /** One pane, with the rail: the thread covers the list and the tabs stay in reach. */
    private val medium = DpSize(700.dp, 900.dp)
    private val tablet = DpSize(1280.dp, 800.dp)

    /** A Pixel 8 turned on its side: a wide window with a compact height. */
    private val landscapePhone = DpSize(914.dp, 411.dp)

    private val reader = session(isDemo = false)
    private val demo = session(isDemo = true)

    private fun session(isDemo: Boolean, generation: Long = 1, username: String = "reader") = Session(
        generation = generation,
        repository = Proxy.newProxyInstance(
            ArchiveRepository::class.java.classLoader,
            arrayOf(ArchiveRepository::class.java),
        ) { _, method, _ -> error("the shell must not call the repository: ${method.name}") } as ArchiveRepository,
        host = "archive.example",
        username = username,
        role = Role.VIEWER,
        noDownload = false,
        isDemo = isDemo,
    )

    @Composable
    private fun Shell(
        size: DpSize,
        isDemo: Boolean = false,
        onExitDemo: () -> Unit = {},
    ) {
        DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(size)) {
            TGArchiveTheme(dynamicColor = false) {
                val session = if (isDemo) demo else reader
                ArchiveShell(
                    session = session,
                    loginKey = rememberLoginKey(session),
                    screens = FakeScreens,
                    onExitDemo = onExitDemo,
                )
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun backIsEnabled(): Boolean {
        var enabled = false
        compose.runOnUiThread { enabled = compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() }
        return enabled
    }

    @Test
    fun theConnectionBannerCountsThePauseOfTheServerDown() {
        val problem = mutableStateOf<ApiError>(ApiError.TooManyRequests(until = SystemClock.elapsedRealtime() + 3_600_000))
        var retries = 0
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) {
                ArchiveShell(
                    session = reader,
                    loginKey = rememberLoginKey(reader),
                    screens = FakeScreens,
                    connectionProblem = problem.value,
                    onRetryConnectionProblem = { retries++ },
                )
            }
        }
        val retry = compose.onNodeWithTag(ErrorBannerTags.RETRY)
        retry.assertIsDisplayed().assertIsNotEnabled().performClick()
        assertEquals(0, retries)
        compose.runOnIdle { problem.value = ApiError.TooManyRequests() }
        retry.assertIsEnabled().performClick()
        assertEquals(1, retries)
        compose.runOnIdle { problem.value = ApiError.SetupRequired }
        retry.assertDoesNotExist()
        compose.onNodeWithTag(ShellTags.CONNECTION_BANNER).assertIsDisplayed()
    }

    @Test
    fun phoneShowsOnePaneAndBackReturnsToTheList() {
        compose.setContent { Shell(phone) }
        compose.onNodeWithTag(ShellTags.TAB_CHATS).assertIsDisplayed()
        compose.onNodeWithTag("chats.list").assertIsDisplayed()
        // Nothing to undo at the root: the system gets Back (predictive back-to-home).
        assertFalse(backIsEnabled())

        tap("open.a")
        compose.onNodeWithTag("thread").assertTextEquals("thread a")
        compose.onNodeWithTag("chats.list").assertDoesNotExist()
        compose.onNodeWithTag("thread.back").assertIsDisplayed()
        assertTrue(backIsEnabled())

        pressBack()
        compose.onNodeWithTag("chats.list").assertIsDisplayed()
        compose.onNodeWithTag("thread").assertDoesNotExist()
    }

    @Test
    fun tabletShowsListBesideThreadWithSelectionAndNoThreadBack() {
        compose.setContent { Shell(tablet) }
        compose.onNodeWithTag(ShellTags.CHATS_EMPTY_DETAIL).assertIsDisplayed()

        tap("open.a")
        compose.onNodeWithTag("chats.list").assertIsDisplayed()
        compose.onNodeWithTag("thread").assertTextEquals("thread a")
        compose.onNodeWithTag("chats.selected").assertTextEquals("selected a")
        compose.onNodeWithTag("thread.back").assertDoesNotExist()
        // The list sits beside the thread, never over it.
        val list = compose.onNodeWithTag(ShellTags.LIST_PANE).fetchSemanticsNode().boundsInRoot
        val detail = compose.onNodeWithTag(ShellTags.DETAIL_PANE).fetchSemanticsNode().boundsInRoot
        assertTrue("list $list overlaps detail $detail", list.right <= detail.left)

        pressBack()
        compose.onNodeWithTag(ShellTags.CHATS_EMPTY_DETAIL).assertIsDisplayed()
        compose.onNodeWithTag("chats.list").assertIsDisplayed()
    }

    @Test
    fun aPortraitPhoneKeepsTheTabsInABottomBar() {
        compose.setContent { Shell(phone) }
        val tab = compose.onNodeWithTag(ShellTags.TAB_CHATS).fetchSemanticsNode().boundsInRoot
        val list = compose.onNodeWithTag(ShellTags.LIST_PANE).fetchSemanticsNode().boundsInRoot
        assertTrue("tab $tab is not in a bar under the list $list", tab.top >= list.bottom)
    }

    @Test
    fun aLandscapePhoneGetsARailBesideBothPanes() {
        // A compact height must not bring back the bottom bar: the width has room for a rail,
        // and a bar would leave the list two rows (docs/DESIGN.md, "Adaptive layout and input").
        compose.setContent { Shell(landscapePhone) }
        val tab = compose.onNodeWithTag(ShellTags.TAB_CHATS).fetchSemanticsNode().boundsInRoot
        val list = compose.onNodeWithTag(ShellTags.LIST_PANE).fetchSemanticsNode().boundsInRoot
        assertTrue("tab $tab is not in a rail left of the list $list", tab.right <= list.left)
    }

    @Test
    fun backUndoesViewerThenThreadThenListStack() {
        compose.setContent { Shell(phone) }
        tap("open.archived")
        compose.onNodeWithTag("chats.list").assertTextEquals("archived")
        tap("open.a")
        tap("open.viewer")
        compose.onNodeWithTag(ShellTags.VIEWER).assertIsDisplayed()

        pressBack()
        compose.onNodeWithTag(ShellTags.VIEWER).assertDoesNotExist()
        compose.onNodeWithTag("thread").assertIsDisplayed()
        pressBack()
        compose.onNodeWithTag("chats.list").assertTextEquals("archived")
        pressBack()
        compose.onNodeWithTag("chats.list").assertTextEquals("chats")
        assertFalse(backIsEnabled())
    }

    @Test
    fun listStateSurvivesBeingHiddenBehindAThread() {
        compose.setContent { Shell(phone) }
        tap("count")
        tap("count")
        compose.onNodeWithTag("count").assertTextEquals("count 2")
        tap("open.a")
        compose.onNodeWithTag("count").assertDoesNotExist()
        pressBack()
        compose.onNodeWithTag("count").assertTextEquals("count 2")
    }

    @Test
    fun resizingKeepsTheOpenThreadAndCollapsesToIt() {
        var size by mutableStateOf(phone)
        compose.setContent { Shell(size) }
        tap("open.a")
        compose.onNodeWithTag("chats.list").assertDoesNotExist()

        size = tablet
        compose.waitForIdle()
        compose.onNodeWithTag("chats.list").assertIsDisplayed()
        compose.onNodeWithTag("thread").assertTextEquals("thread a")

        size = phone
        compose.waitForIdle()
        compose.onNodeWithTag("thread").assertTextEquals("thread a")
        compose.onNodeWithTag("chats.list").assertDoesNotExist()
    }

    @Test
    fun recreationKeepsTabsStacksSelectionAndScreenState() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Shell(tablet) }
        tap("open.archived")
        tap("count")
        tap("open.b")
        tap(ShellTags.TAB_SEARCH)
        tap("search.open")
        compose.onNodeWithTag("thread").assertTextEquals("thread s")

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNodeWithTag("thread").assertTextEquals("thread s")
        tap(ShellTags.TAB_CHATS)
        compose.onNodeWithTag("chats.list").assertTextEquals("archived")
        compose.onNodeWithTag("count").assertTextEquals("count 1")
        compose.onNodeWithTag("thread").assertTextEquals("thread b")
    }

    @Test
    fun aListThatLeftWhileHiddenStartsAfresh() {
        compose.setContent { Shell(medium) }
        tap("open.archived")
        tap("count")
        compose.onNodeWithTag("count").assertTextEquals("count 1")
        tap("open.a")
        // Archived sits hidden behind the thread; reselecting Chats drops it from the stack.
        tap(ShellTags.TAB_CHATS)
        pressBack()
        compose.onNodeWithTag("chats.list").assertTextEquals("chats")
        tap("open.archived")
        compose.onNodeWithTag("count").assertTextEquals("count 0")
    }

    @Test
    fun aSecondLoginFindsItsStateAgainAfterProcessDeath() {
        // A demo, then a sign-in (generation 2). After process death the same
        // login comes back as generation 1, in a new process.
        var session by mutableStateOf(demo)
        var process by mutableStateOf("first process")
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(phone)) {
                TGArchiveTheme(dynamicColor = false) {
                    val loginKey = rememberLoginKey(session, process)
                    key(loginKey) { ArchiveShell(session = session, loginKey = loginKey, screens = FakeScreens) }
                }
            }
        }
        tap("open.b")
        session = session(isDemo = false, generation = 2)
        compose.waitForIdle()
        // The new login starts afresh.
        compose.onNodeWithTag("chats.list").assertIsDisplayed()
        tap("open.archived")
        tap("count")
        tap(ShellTags.TAB_SETTINGS)

        session = session(isDemo = false, generation = 1)
        process = "second process"
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNodeWithTag("settings").assertIsDisplayed()
        tap(ShellTags.TAB_CHATS)
        compose.onNodeWithTag("chats.list").assertTextEquals("archived")
        compose.onNodeWithTag("count").assertTextEquals("count 1")
    }

    @Test
    fun anotherUserAfterProcessDeathStartsAfresh() {
        var session by mutableStateOf(session(isDemo = false, generation = 2))
        var process by mutableStateOf("first process")
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(phone)) {
                TGArchiveTheme(dynamicColor = false) {
                    val loginKey = rememberLoginKey(session, process)
                    key(loginKey) { ArchiveShell(session = session, loginKey = loginKey, screens = FakeScreens) }
                }
            }
        }
        tap(ShellTags.TAB_SETTINGS)
        session = session(isDemo = false, generation = 1, username = "other")
        process = "second process"
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithTag("chats.list").assertTextEquals("chats")
    }

    @Test
    fun searchAndChatsKeepSeparateThreads() {
        compose.setContent { Shell(medium) }
        tap("open.a")
        tap(ShellTags.TAB_SEARCH)
        compose.onNodeWithTag("search").assertIsDisplayed()
        tap("search.open")
        compose.onNodeWithTag("thread").assertTextEquals("thread s")
        tap(ShellTags.TAB_CHATS)
        compose.onNodeWithTag("thread").assertTextEquals("thread a")
    }

    @Test
    fun settingsPushesAboutAndBackReturnsToChatsLast() {
        compose.setContent { Shell(phone) }
        tap(ShellTags.TAB_SETTINGS)
        tap("settings.about")
        compose.onNodeWithTag("about").assertIsDisplayed()
        pressBack()
        compose.onNodeWithTag("settings").assertIsDisplayed()
        pressBack()
        compose.onNodeWithTag("chats.list").assertIsDisplayed()
    }

    @Test
    fun demoBannerSitsAboveTheScreensAndExits() {
        var exits = 0
        compose.setContent { Shell(phone, isDemo = true, onExitDemo = { exits++ }) }
        compose.onNodeWithTag(ShellTags.DEMO_BANNER).assertIsDisplayed()
        val banner = compose.onNodeWithTag(ShellTags.DEMO_BANNER).fetchSemanticsNode().boundsInRoot
        val list = compose.onNodeWithTag("chats.list").fetchSemanticsNode().boundsInRoot
        assertTrue("banner $banner covers the list $list", banner.bottom <= list.top)
        // The first row under the banner still takes taps.
        tap("count")
        compose.onNodeWithTag("count").assertTextEquals("count 1")
        tap(ShellTags.DEMO_EXIT)
        assertEquals(1, exits)
    }

    @Test
    fun noDemoBannerForARealArchive() {
        compose.setContent { Shell(phone) }
        compose.onNodeWithTag(ShellTags.DEMO_BANNER).assertDoesNotExist()
        compose.onNodeWithTag(ShellTags.TAB_SEARCH).assertIsDisplayed()
    }

    @Test
    fun aPhoneThreadHidesTheListAndTheTabsUntilBack() {
        compose.setContent { Shell(phone) }
        tap("count")
        tap("open.a")
        compose.onNodeWithTag("chats.list").assertDoesNotExist()
        compose.onNodeWithTag(ShellTags.DETAIL_PANE).assertIsDisplayed()
        for (tab in listOf(ShellTags.TAB_CHATS, ShellTags.TAB_SEARCH, ShellTags.TAB_SETTINGS)) {
            compose.onNodeWithTag(tab).assertDoesNotExist()
        }
        pressBack()
        compose.onNodeWithTag(ShellTags.TAB_CHATS).assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("count").assertTextEquals("count 1")
    }

    @Test
    fun aPhoneNeverShowsThePromptOfTheEmptyPane() {
        compose.setContent { Shell(phone) }
        compose.mainClock.autoAdvance = false
        fun tapAndWatch(action: () -> Unit) {
            action()
            repeat(60) {
                compose.mainClock.advanceTimeByFrame()
                compose.onNodeWithTag(ShellTags.CHATS_EMPTY_DETAIL).assertDoesNotExist()
                compose.onNodeWithTag(ShellTags.SEARCH_EMPTY_DETAIL).assertDoesNotExist()
            }
        }
        fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        tapAndWatch { compose.onNodeWithTag("open.a").performClick() }
        tapAndWatch { back() }
        tapAndWatch { compose.onNodeWithTag(ShellTags.TAB_SEARCH).performClick() }
        tapAndWatch { compose.onNodeWithTag("search.open").performClick() }
        tapAndWatch { back() }
        compose.onNodeWithTag("search").assertIsDisplayed()
    }

    @Test
    fun aRailStaysBesideTheThread() {
        for (size in listOf(medium, tablet)) {
            if (size == medium) compose.setContent { Shell(railSize) } else compose.runOnIdle { railSize = tablet }
            compose.waitForIdle()
            if (size == medium) tap("open.a")
            compose.onNodeWithTag("thread").assertIsDisplayed()
            compose.onNodeWithTag(ShellTags.TAB_SETTINGS).assertIsDisplayed()
        }
    }

    private var railSize by mutableStateOf(medium)
}

/** Screens that report their route and offer the navigation a real screen would. */
private object FakeScreens : ShellScreens {
    @Composable
    override fun ChatList(
        session: Session,
        archived: Boolean,
        selected: Route.Thread?,
        onOpen: (Route) -> Unit,
        onBack: (() -> Unit)?,
    ) {
        var count by rememberSaveable { mutableIntStateOf(0) }
        Surface(Modifier.fillMaxSize()) {
            Column {
                Text(if (archived) "archived" else "chats", Modifier.testTag("chats.list"))
                Text("selected ${selected?.ref}", Modifier.testTag("chats.selected"))
                Button(onClick = { count++ }, modifier = Modifier.testTag("count")) { Text("count $count") }
                Button(onClick = { onOpen(Route.Thread("a")) }, modifier = Modifier.testTag("open.a")) { Text("a") }
                Button(onClick = { onOpen(Route.Thread("b")) }, modifier = Modifier.testTag("open.b")) { Text("b") }
                Button(onClick = { onOpen(Route.Archived) }, modifier = Modifier.testTag("open.archived")) {
                    Text("archived")
                }
                if (onBack != null) {
                    Button(onClick = onBack, modifier = Modifier.testTag("chats.back")) { Text("back") }
                }
            }
        }
    }

    @Composable
    override fun Topics(
        session: Session,
        ref: String,
        selected: Route.Thread?,
        onOpen: (Route) -> Unit,
        onBack: () -> Unit,
    ) {
        Surface(Modifier.fillMaxSize()) { Text("topics $ref", Modifier.testTag("topics")) }
    }

    @Composable
    override fun Thread(
        session: Session,
        route: Route.Thread,
        onOpen: (Route) -> Unit,
        onBack: (() -> Unit)?,
        onClose: () -> Unit,
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                Text("thread ${route.ref}", Modifier.testTag("thread"))
                if (onBack != null) {
                    Button(onClick = onBack, modifier = Modifier.testTag("thread.back")) { Text("back") }
                }
                Button(
                    onClick = { onOpen(Route.Viewer(route.ref, 1, "photo")) },
                    modifier = Modifier.testTag("open.viewer"),
                ) { Text("photo") }
            }
        }
    }

    @Composable
    override fun Viewer(session: Session, route: Route.Viewer, onBack: () -> Unit) {
        Surface(Modifier.fillMaxSize()) { Text("viewer ${route.key}", Modifier.testTag("viewer")) }
    }

    @Composable
    override fun Search(session: Session, selected: Route.Thread?, onOpen: (Route) -> Unit) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.testTag("search")) {
                Button(onClick = { onOpen(Route.Thread("s", anchor = 5)) }, modifier = Modifier.testTag("search.open")) {
                    Text("hit")
                }
            }
        }
    }

    @Composable
    override fun Settings(session: Session, onOpen: (Route) -> Unit) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.testTag("settings")) {
                Button(onClick = { onOpen(Route.About) }, modifier = Modifier.testTag("settings.about")) {
                    Text("about")
                }
            }
        }
    }

    @Composable
    override fun About(session: Session, onBack: () -> Unit) {
        Surface(Modifier.fillMaxSize()) { Text("about", Modifier.testTag("about")) }
    }
}
