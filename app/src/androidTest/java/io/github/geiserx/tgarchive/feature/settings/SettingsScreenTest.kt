package io.github.geiserx.tgarchive.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveRepository
import io.github.geiserx.tgarchive.api.model.ArchiveStats
import io.github.geiserx.tgarchive.demo.DemoArchiveRepository
import io.github.geiserx.tgarchive.session.Role
import io.github.geiserx.tgarchive.session.Session
import io.github.geiserx.tgarchive.session.SessionActions
import io.github.geiserx.tgarchive.ui.navigation.Route
import io.github.geiserx.tgarchive.ui.shared.ErrorBannerTags
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import io.github.geiserx.tgarchive.ui.theme.ThemeMode
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private class CountingActions : SessionActions {
    val signOuts = AtomicInteger()
    val clears = AtomicInteger()
    override suspend fun restore() = Unit
    override suspend fun connect(input: String) = Unit
    override suspend fun signIn(username: String, password: String) = Unit
    override suspend fun signInWithToken(token: String) = Unit
    override suspend fun startDemo() = Unit
    override suspend fun signOut() { signOuts.incrementAndGet() }
    override suspend fun sessionEnded(generation: Long) = Unit
    override suspend fun clearCache() { clears.incrementAndGet() }
}

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    private val demoRepository: ArchiveRepository = runBlocking { DemoArchiveRepository.factory(context)() }

    private fun session(
        role: Role = Role.VIEWER,
        username: String? = "reader",
        noDownload: Boolean = false,
        isDemo: Boolean = false,
    ) = Session(1, demoRepository, if (isDemo) null else "archive.example", username, role, noDownload, isDemo)

    private fun scrollTo(tag: String) {
        compose.onNodeWithTag(SettingsTags.LIST).performScrollToNode(hasTestTag(tag))
    }

    /** Renders the stateless content with a fixed state, recording each callback. */
    private class Calls {
        var refreshes = 0
        var retries = 0
        var statsRetries = 0
        var clears = 0
        var leaves = 0
        val languages = mutableListOf<String?>()
        val themes = mutableListOf<ThemeMode>()
        val opened = mutableListOf<Route>()
        val links = mutableListOf<String>()
    }

    private fun content(session: Session, state: SettingsState, language: String? = null, dark: Boolean = false,
                        fontScale: Float = 1f, noBrowser: Boolean = false,
                        window: DpSize? = null, live: () -> SettingsState = { state }): Calls {
        val calls = Calls()
        compose.setContent {
            var chosen by remember { mutableStateOf(language) }
            var theme by remember { mutableStateOf(ThemeMode.SYSTEM) }
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
                LocalUriHandler provides object : UriHandler {
                    override fun openUri(uri: String) {
                        if (noBrowser) throw IllegalArgumentException("no browser")
                        calls.links += uri
                    }
                },
            ) {
                val page = @Composable { TGArchiveTheme(darkTheme = dark, dynamicColor = false) {
                    SettingsContent(
                        session = session,
                        state = live(),
                        language = chosen,
                        theme = theme,
                        onRefresh = { calls.refreshes++ },
                        onRetry = { calls.retries++ },
                        onRetryStats = { calls.statsRetries++ },
                        onClearCache = { calls.clears++ },
                        onLanguage = { chosen = it; calls.languages += it },
                        onTheme = { theme = it; calls.themes += it },
                        onOpen = { calls.opened += it },
                        onLeave = { calls.leaves++ },
                    )
                } }
                if (window == null) page()
                else DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(window), page)
            }
        }
        return calls
    }

    @Test fun theDemoShowsItsArchiveFiguresAndExitsWithoutAsking() {
        val actions = CountingActions()
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) { SettingsScreen(session(Role.ANONYMOUS, null, isDemo = true), actions, {}) }
        }
        compose.onNodeWithTag(SettingsTags.SERVER).assertTextContains(text(R.string.demo_server))
        compose.onNodeWithTag(SettingsTags.SIGNED_IN_AS).assertDoesNotExist()
        scrollTo(SettingsTags.FIGURES)
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(SettingsTags.ARCHIVE)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("16").assertExists()
        compose.onNodeWithText("402").assertExists()

        scrollTo(SettingsTags.EXIT)
        compose.onNodeWithTag(SettingsTags.EXIT).assertTextContains(text(R.string.demo_exit)).performClick()
        compose.onNodeWithTag(SettingsTags.CONFIRM).assertDoesNotExist()
        compose.waitUntil(5_000) { actions.signOuts.get() == 1 }
    }

    @Test fun clearCacheKeepsTheLoginAndSaysItIsDone() {
        val actions = CountingActions()
        compose.setContent {
            TGArchiveTheme(dynamicColor = false) { SettingsScreen(session(), actions, {}) }
        }
        scrollTo(SettingsTags.CLEAR_CACHE)
        compose.onNodeWithTag(SettingsTags.CLEAR_CACHE).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(SettingsTags.CACHE_CLEARED), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, actions.clears.get())
        assertEquals(0, actions.signOuts.get())
    }

    @Test fun aViewerSeesServerNameRoleAndDownloadLimit() {
        content(session(noDownload = true), SettingsState(loading = false))
        compose.onNodeWithTag(SettingsTags.SERVER).assertTextContains("archive.example")
        compose.onNodeWithTag(SettingsTags.SIGNED_IN_AS).assertTextContains("reader", substring = true)
        compose.onNodeWithTag(SettingsTags.SIGNED_IN_AS).assertTextContains(text(R.string.settings_role_viewer), substring = true)
        compose.onNodeWithTag(SettingsTags.NO_DOWNLOAD).assertIsDisplayed()
        compose.onNodeWithTag(SettingsTags.ARCHIVE).assertDoesNotExist()
    }

    @Test fun aShareLinkShowsItsLabelAndNoAccountName() {
        content(session(Role.TOKEN, "token:Hike photos"), SettingsState(loading = false))
        compose.onNodeWithTag(SettingsTags.SIGNED_IN_AS)
            .assertTextContains(text(R.string.settings_role_token_named, "Hike photos"))
    }

    @Test fun loadingShowsASpinner() {
        content(session(), SettingsState(loading = true))
        scrollTo(SettingsTags.LOADING)
        compose.onNodeWithTag(SettingsTags.LOADING).assertIsDisplayed()
    }

    @Test fun figuresShowWithAbsentValuesOmitted() {
        content(session(), SettingsState(stats = ArchiveStats(chats = 1234, showStats = true), loading = false))
        scrollTo(SettingsTags.ARCHIVE)
        compose.onNodeWithTag(SettingsTags.LOADING).assertDoesNotExist()
        compose.onNodeWithTag(SettingsTags.ARCHIVE).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.settings_stats_chats)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.settings_stats_messages)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.settings_stats_last_backup)).assertDoesNotExist()
    }

    @Test fun anErrorShowsABannerWhoseRetryReloads() {
        val calls = content(session(), SettingsState(loading = false, statsError = ApiError.Offline))
        scrollTo(ErrorBannerTags.BANNER)
        compose.onNodeWithTag(ErrorBannerTags.MESSAGE).assertTextContains(text(R.string.api_error_offline))
        compose.onNodeWithTag(ErrorBannerTags.RETRY).performClick()
        compose.runOnIdle {
            assertEquals(1, calls.statsRetries)
            assertEquals(0, calls.retries)
        }
    }

    @Test fun aFailedClearSaysSoOverThePageWithARetryOfItsOwn() {
        val calls = content(session(), SettingsState(loading = false, error = ApiError.Storage, clearFailed = true))
        compose.onNodeWithTag(ErrorBannerTags.MESSAGE).assertTextContains(text(R.string.api_error_storage))
        compose.onNodeWithTag(ErrorBannerTags.RETRY).performClick()
        compose.runOnIdle {
            assertEquals(1, calls.retries)
            assertEquals(0, calls.statsRetries)
        }
    }

    @Test fun aServerThatHidesItsFiguresSaysSo() {
        content(session(), SettingsState(stats = ArchiveStats(chats = 1234, showStats = false), loading = false))
        scrollTo(SettingsTags.HIDDEN)
        compose.onNodeWithTag(SettingsTags.HIDDEN).assertIsDisplayed()
        compose.onNodeWithTag(SettingsTags.ARCHIVE).assertDoesNotExist()
    }

    private val controls = listOf("system", "light", "dark").map { SettingsTags.THEME + it } +
        listOf("system", "en", "es").map { SettingsTags.LANGUAGE + it } +
        listOf(SettingsTags.CLEAR_CACHE, SettingsTags.DOCS, SettingsTags.IOS, SettingsTags.PRIVACY,
            SettingsTags.SOURCE, SettingsTags.ABOUT, SettingsTags.EXIT)

    /** Every way the first load can end, each after the page showed without it. */
    private val arrivals = listOf(
        SettingsState(stats = ArchiveStats(1234, 56789, 321, Instant.EPOCH, showStats = true), loading = false, cacheBytes = 1_000_000),
        SettingsState(stats = ArchiveStats(chats = 1, showStats = true), loading = false, cacheBytes = 1_000_000),
        SettingsState(stats = ArchiveStats(showStats = false), loading = false, cacheBytes = 1_000_000),
        SettingsState(loading = false, statsError = ApiError.Offline, cacheBytes = 1_000_000),
    )

    private fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    @Test fun theControlsStayWhereTheFirstFramePutThem() {
        var state by mutableStateOf(SettingsState())
        // Tall enough for the whole page, so that every control is there to measure.
        content(session(), state, window = DpSize(411.dp, 3000.dp), live = { state })
        val first = controls.associateWith(::top)
        for (arrival in arrivals) {
            compose.runOnIdle { state = arrival }
            assertEquals("$arrival", first, controls.associateWith(::top))
            compose.runOnIdle { state = SettingsState() }
            compose.waitForIdle()
        }
    }

    @Test fun onATabletTheTitleStandsInLineWithTheCards() {
        content(session(), SettingsState(loading = false), window = DpSize(1000.dp, 800.dp))
        val list = compose.onNodeWithTag(SettingsTags.LIST).fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText(text(R.string.settings_title)).fetchSemanticsNode().boundsInRoot
        // The list is 640 dp wide, and its cards start 16 dp in.
        assertEquals(list.width * 16 / 640, title.left - list.left, 3f)
    }

    @Test fun aFailedPullSaysSoOverThePageAndMovesNothing() {
        val loaded = SettingsState(stats = ArchiveStats(chats = 1, showStats = true), loading = false, cacheBytes = 1_000_000)
        var state by mutableStateOf(loaded)
        content(session(), state, window = DpSize(411.dp, 800.dp), live = { state })
        val place = top(SettingsTags.THEME + "system")
        // The first load fails quietly: only the last section says it, and that is off the screen.
        compose.runOnIdle { state = SettingsState(loading = false, statsError = ApiError.Offline) }
        compose.onNodeWithText(text(R.string.api_error_offline)).assertDoesNotExist()
        compose.runOnIdle { state = loaded.copy(statsError = ApiError.Offline, pullFailure = ApiError.Offline) }
        compose.onNodeWithText(text(R.string.api_error_offline)).assertIsDisplayed()
        assertEquals(place, top(SettingsTags.THEME + "system"))
    }

    @Test fun thePageDoesNotSlideUnderAReaderAtItsEnd() {
        var state by mutableStateOf(SettingsState())
        content(session(), state, window = DpSize(411.dp, 800.dp), live = { state })
        for (arrival in arrivals) {
            repeat(6) { compose.onNodeWithTag(SettingsTags.LIST).performTouchInput { swipeUp(durationMillis = 100) } }
            compose.waitForIdle()
            val before = top(SettingsTags.EXIT)
            compose.runOnIdle { state = arrival }
            assertEquals("$arrival", before, top(SettingsTags.EXIT))
            compose.runOnIdle { state = SettingsState() }
            compose.waitForIdle()
        }
    }

    @Test fun signOutAsksFirstAndCancelKeepsTheSession() {
        val calls = content(session(), SettingsState(loading = false))
        scrollTo(SettingsTags.EXIT)
        compose.onNodeWithTag(SettingsTags.EXIT).assertTextContains(text(R.string.settings_sign_out)).performClick()
        compose.onNodeWithText(text(R.string.settings_sign_out_confirm_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.runOnIdle { assertEquals(0, calls.leaves) }
        compose.onNodeWithTag(SettingsTags.EXIT).performClick()
        compose.onNodeWithTag(SettingsTags.CONFIRM).performClick()
        compose.runOnIdle { assertEquals(1, calls.leaves) }
    }

    @Test fun anOpenServerDisconnects() {
        val calls = content(session(Role.ANONYMOUS, null), SettingsState(loading = false))
        compose.onNodeWithTag(SettingsTags.SIGNED_IN_AS).assertTextContains(text(R.string.settings_role_anonymous))
        scrollTo(SettingsTags.EXIT)
        compose.onNodeWithTag(SettingsTags.EXIT).assertTextContains(text(R.string.settings_disconnect)).performClick()
        compose.onNodeWithText(text(R.string.settings_disconnect_confirm_title)).assertIsDisplayed()
        compose.onNodeWithTag(SettingsTags.CONFIRM).performClick()
        compose.runOnIdle { assertEquals(1, calls.leaves) }
    }

    @Test fun appearanceOffersSystemLightAndDark() {
        val calls = content(session(), SettingsState(loading = false))
        val tags = listOf("system", "light", "dark").map { SettingsTags.THEME + it }
        scrollTo(tags.last())
        compose.onNodeWithTag(tags[0]).assertIsSelected()
        compose.onNodeWithTag(tags[2]).assertIsNotSelected().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag(tags[2]).assertIsSelected()
        compose.onNodeWithTag(tags[0]).assertIsNotSelected()
        compose.onNodeWithTag(tags[1]).performClick()
        compose.runOnIdle { assertEquals(listOf(ThemeMode.DARK, ThemeMode.LIGHT), calls.themes) }
    }

    @Test fun languageLinksAndAbout() {
        val calls = content(session(), SettingsState(loading = false))
        scrollTo(SettingsTags.LANGUAGE + "system")
        compose.onNodeWithTag(SettingsTags.LANGUAGE + "system").assertIsSelected()
        compose.onNodeWithTag(SettingsTags.LANGUAGE + "es").assertIsNotSelected().performClick()
        compose.onNodeWithTag(SettingsTags.LANGUAGE + "es").assertIsSelected()
        compose.onNodeWithText("Español").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf<String?>("es"), calls.languages) }

        for ((tag, url) in listOf(
            SettingsTags.DOCS to SettingsLinks.TELEGRAM_ARCHIVE,
            SettingsTags.IOS to SettingsLinks.IOS_APP,
            SettingsTags.PRIVACY to SettingsLinks.PRIVACY,
            SettingsTags.SOURCE to SettingsLinks.SOURCE,
        )) {
            scrollTo(tag)
            compose.onNodeWithTag(tag).performClick()
            compose.runOnIdle { assertEquals(url, calls.links.last()) }
        }
        scrollTo(SettingsTags.ABOUT)
        compose.onNodeWithTag(SettingsTags.ABOUT).performClick()
        compose.runOnIdle { assertEquals(listOf<Route>(Route.About), calls.opened) }
    }

    @Test fun aLinkWithNoBrowserSaysSoInsteadOfCrashing() {
        val calls = content(session(), SettingsState(loading = false), noBrowser = true)
        scrollTo(SettingsTags.PRIVACY)
        compose.onNodeWithTag(SettingsTags.PRIVACY).performClick()
        compose.onNodeWithText(text(R.string.settings_link_no_app)).assertIsDisplayed()
        compose.runOnIdle { assertTrue(calls.links.isEmpty()) }
    }

    @Test fun darkThemeAtDoubleFontScaleStillReachesEveryAction() {
        val calls = content(session(), SettingsState(loading = false), dark = true, fontScale = 2f)
        for (tag in listOf(SettingsTags.CLEAR_CACHE, SettingsTags.LANGUAGE + "en", SettingsTags.ABOUT, SettingsTags.EXIT)) {
            scrollTo(tag)
            compose.onNodeWithTag(tag).assertIsDisplayed()
        }
        scrollTo(SettingsTags.CLEAR_CACHE)
        compose.onNodeWithTag(SettingsTags.CLEAR_CACHE).performClick()
        compose.runOnIdle { assertEquals(1, calls.clears) }
    }
}
