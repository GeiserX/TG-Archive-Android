package io.github.geiserx.tgarchive.feature.connect

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.session.SessionActions
import io.github.geiserx.tgarchive.ui.shared.ErrorBannerTags
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import java.net.InetAddress
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

internal open class FormActions : SessionActions {
    override suspend fun connect(input: String) = Unit
    override suspend fun signIn(username: String, password: String) = Unit
    override suspend fun signInWithToken(token: String) = Unit
    override suspend fun startDemo() = Unit
    override suspend fun restore() = Unit
    override suspend fun signOut() = Unit
    override suspend fun sessionEnded(generation: Long) = Unit
    override suspend fun clearCache() = Unit
}

class ConnectScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bothHelpLinksSayWhenNoAppCanOpenThem() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun text(id: Int): String = context.getString(id)
        val noBrowser = object : UriHandler {
            override fun openUri(uri: String) = throw android.content.ActivityNotFoundException("no browser")
        }
        val model = ConnectViewModel(resolve = { listOf(InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 10))) })
        val actions = object : FormActions() {
            override suspend fun connect(input: String) = throw ArchiveException(ApiError.SetupRequired)
        }
        compose.setContent {
            TGArchiveTheme {
                CompositionLocalProvider(LocalUriHandler provides noBrowser) { ConnectForm(model, actions) }
            }
        }
        compose.onNodeWithText(text(R.string.connect_docs)).performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text(R.string.settings_link_no_app)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.settings_link_no_app)).assertIsDisplayed()
        // Let the first message go, so the second link has to show its own.
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text(R.string.settings_link_no_app)).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("connect.address").performScrollTo().performTextInput("archive.example")
        compose.onNodeWithTag("connect.submit").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.error == ApiError.SetupRequired }
        compose.onNodeWithText(text(R.string.connect_setup_docs)).performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text(R.string.settings_link_no_app)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.settings_link_no_app)).assertIsDisplayed()
    }

    @Test fun continueStaysInViewWithTheFocusedAddress() {
        val model = ConnectViewModel()
        val height = mutableStateOf(700.dp)
        compose.setContent { TGArchiveTheme { ConnectForm(model, FormActions(), Modifier.height(height.value)) } }
        compose.onNodeWithTag("connect.address").performScrollTo().performClick()
        // The keyboard takes the lower part of the window.
        for (window in listOf(340.dp, 400.dp)) {
            compose.runOnIdle { height.value = window }
            compose.waitForIdle()
            for (tag in listOf("connect.address", "connect.submit")) {
                val shown = compose.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
                assertEquals("$tag is cut at $window", shown.size.height.toFloat(), shown.boundsInRoot.height, 1f)
            }
            compose.runOnIdle { height.value = 700.dp }
            compose.waitForIdle()
        }
    }

    @Test fun aNewErrorComesIntoViewByItself() {
        val model = ConnectViewModel(resolve = { listOf(InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 10))) })
        val actions = object : FormActions() {
            override suspend fun connect(input: String) = throw ArchiveException(ApiError.SetupRequired)
        }
        // Too low for the field with everything under it.
        compose.setContent { TGArchiveTheme { ConnectForm(model, actions, Modifier.height(220.dp)) } }
        val address = compose.onNodeWithTag("connect.address")
        address.performScrollTo().performTextInput("archive.example")
        address.performImeAction()
        compose.waitUntil(5_000) { model.error == ApiError.SetupRequired }
        compose.waitForIdle()
        val link = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.connect_setup_docs)
        fun whole(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().let { it.boundsInRoot.height >= it.size.height - 1 }
        // Once a real keyboard, if the device shows one, has gone.
        compose.waitUntil(5_000) {
            whole(compose.onNodeWithTag(ErrorBannerTags.MESSAGE)) && whole(compose.onNodeWithText(link))
        }
    }

    @Test fun emptyLoadingFailureRetryAndDemo() {
        // A public address, so no lookup or permission step depends on the test device.
        val model = ConnectViewModel(resolve = { listOf(InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 10))) })
        val pending = CompletableDeferred<Unit>()
        var attempts = 0
        var demos = 0
        val actions = object : FormActions() {
            override suspend fun connect(input: String) {
                attempts++
                pending.await()
                if (attempts == 1) throw ArchiveException(ApiError.Offline)
            }
            override suspend fun startDemo() { demos++ }
        }
        compose.setContent { TGArchiveTheme { ConnectForm(model, actions) } }
        val submit = compose.onNodeWithTag("connect.submit")
        submit.assertIsNotEnabled()
        compose.onNodeWithTag("connect.address").performScrollTo().performTextInput("archive.example")
        submit.performScrollTo().performClick()
        submit.assertIsNotEnabled()
        compose.onNodeWithTag("connect.demo").assertIsNotEnabled()
        compose.runOnIdle { pending.complete(Unit) }
        compose.waitUntil { model.error == ApiError.Offline }
        submit.performScrollTo().performClick()
        compose.waitUntil { attempts == 2 && !model.busy }
        compose.runOnIdle { assertNull(model.error) }
        compose.onNodeWithTag("connect.demo").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, demos) }
    }

    @Test fun pasteDisplaysOnlyTheDestinationAndLanPermissionCanBeRetried() {
        val model = ConnectViewModel()
        var destination: String? = null
        val actions = object : FormActions() {
            override suspend fun connect(input: String) { destination = input }
        }
        compose.setContent { TGArchiveTheme { ConnectForm(model, actions) } }
        compose.runOnIdle {
            model.paste("  http://archive.local/path/#token=A+b%2F  ")
            model.submit(actions) { model.denied() }
        }
        compose.onNodeWithTag("connect.address").assertTextContains("http://archive.local/path")
        compose.runOnIdle {
            assertNull(destination)
            assertEquals(ApiError.LocalNetworkDenied, model.error)
            model.submit(actions)
        }
        compose.runOnIdle { assertEquals("  http://archive.local/path/#token=A+b%2F  ", destination) }
    }

    @Test fun acceptsOnlyExplicitArchiveSharesWithRawNonemptyFragments() {
        fun view(input: String) = Intent(Intent.ACTION_VIEW, Uri.parse(input)).sharedLink()?.url
        assertEquals("https://archive.example/path#x=1&token=A+b%2F",
            view("tgarchive://archive.example/path#x=1&token=A+b%2F"))
        assertNull(view("https://archive.example?token=ignored"))
        assertNull(view("https://archive.example#token="))
        assertNull(view("file://archive.example#token=x"))
        val text = "https://archive.example#token=A+b%2F"
        assertEquals(text, Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text).sharedLink()?.url)
    }

    private val SharedLink.url get() = (this as? SharedLink.Link)?.url
    private fun sent(text: String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).sharedLink()

    @Test fun findsALinkInsideAMessageAndSaysWhyOneCannotOpen() {
        val link = "https://archive.example/a#token=A+b%2F"
        for (text in listOf("Family archive\n$link", "Open ($link).", "\u00ab$link\u00bb, please", "see https://example.com then $link!")) {
            assertEquals(link, sent(text)?.url)
        }
        fun error(text: String) = (sent(text) as SharedLink.Unusable).error
        assertEquals(ApiError.InvalidLink, error("no link at all"))
        assertEquals(ApiError.InvalidLink, error(""))
        assertEquals(ApiError.InvalidLink, error("https://archive.example/"))
        assertEquals(ApiError.HttpsRequired, error("http://archive.example/#token=x"))
        assertNull(Intent(Intent.ACTION_MAIN).sharedLink())
    }
}
