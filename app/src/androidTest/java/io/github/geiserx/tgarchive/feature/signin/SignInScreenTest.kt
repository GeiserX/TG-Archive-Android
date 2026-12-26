package io.github.geiserx.tgarchive.feature.signin

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.ArchiveException
import io.github.geiserx.tgarchive.feature.connect.FormActions
import io.github.geiserx.tgarchive.session.Phase
import io.github.geiserx.tgarchive.session.ServerAddress
import io.github.geiserx.tgarchive.ui.shared.ErrorBannerTags
import io.github.geiserx.tgarchive.ui.theme.TGArchiveTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SignInScreenTest {
    @get:Rule val compose = createComposeRule()
    private val phase = Phase.SignIn(ServerAddress.parse("archive.example"))
    private val model = SignInViewModel()
    private fun node(key: String) = compose.onNodeWithTag("signin.$key")

    @Test fun passwordPasteTrimsOneClipboardItemAndRevealKeepsFocusAndSelection() {
        model.bind(phase, null)
        compose.setContent { TGArchiveTheme { SignInForm(model, phase, FormActions(), false) {} } }
        node("submit").assertIsNotEnabled()
        node("username").performScrollTo().performTextInput("reader")
        node("username").performImeAction()
        node("password").assertIsFocused()
        compose.runOnIdle {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val clip = ClipData.newPlainText("test", "  ").apply { addItem(ClipData.Item("  p a  \n")) }
            checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
        }
        fun assertPastedPassword() = compose.runOnIdle {
            assertEquals("p a", model.password.text.toString())
            assertEquals(TextRange(3), model.password.selection)
        }
        // The help names both buttons by what they say.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (button in listOf(android.R.string.paste, R.string.signin_password_show)) {
            compose.onNodeWithText(context.getString(button)).assertHasClickAction()
            node("passwordHelp").assertTextContains(context.getString(button), substring = true)
        }
        node("pastePassword").performScrollTo().performClick()
        assertPastedPassword()
        node("reveal").performScrollTo().performClick()
        node("password").assertIsFocused().assertTextContains("p a")
        assertPastedPassword()
        node("submit").assertIsEnabled()
    }

    @Test fun typedPasswordIsVerbatimAndSingleSubmissionClearsBothDraftsOnSuccess() {
        model.bind(phase, " reader ")
        val pending = CompletableDeferred<Unit>()
        val attempts = mutableListOf<Pair<String, String>>()
        val actions = object : FormActions() {
            override suspend fun signIn(username: String, password: String) {
                attempts += username to password
                pending.await()
                if (attempts.size == 1) throw ArchiveException(ApiError.WrongCredentials)
            }
        }
        compose.setContent { TGArchiveTheme { SignInForm(model, phase, actions, false) {} } }
        node("password").performScrollTo().performTextInput(" p ")
        node("password").performImeAction()
        node("submit").assertIsNotEnabled()
        compose.runOnIdle { pending.complete(Unit) }
        compose.waitUntil { model.error == ApiError.WrongCredentials }
        node("submit").performClick()
        compose.waitUntil { attempts.size == 2 && !model.busy }
        compose.runOnIdle {
            assertEquals(listOf("reader" to " p ", "reader" to " p "), attempts)
            assertTrue(model.password.text.isEmpty())
            assertTrue(model.token.text.isEmpty())
        }
    }

    @Test fun longLinkAndSecondPasteRemainVisibleAfterRepeatedHeightChanges() {
        val linkPhase = Phase.SignIn(phase.server, "a")
        model.bind(linkPhase, null)
        val tall = mutableStateOf(true)
        val limited = mutableStateOf(false)
        var sent: String? = null
        val actions = object : FormActions() {
            override suspend fun signInWithToken(token: String) { sent = token }
        }
        compose.setContent {
            TGArchiveTheme {
                DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(1.4f)) {
                    SignInForm(model, linkPhase, actions, limited.value,
                        Modifier.imePadding().height(if (tall.value) 480.dp else 240.dp)) {}
                }
            }
        }
        node("token").performScrollTo().performClick()
        fun pasteLink(value: String) {
            compose.runOnIdle {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                checkNotNull(context.getSystemService(ClipboardManager::class.java))
                    .setPrimaryClip(ClipData.newPlainText("test", value))
            }
            node("pasteToken").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(atEnd(value), model.token) }
        }
        pasteLink("x".repeat(240))
        repeat(12) { index ->
            compose.runOnIdle { tall.value = !tall.value }
            if (index == 0) pasteLink("A+b%2F".repeat(80))
            compose.waitForIdle()
            val field = node("token").assertIsFocused().assertIsDisplayed().fetchSemanticsNode()
            val submit = node("submit").assertIsDisplayed().fetchSemanticsNode()
            assertTrue(field.boundsInRoot.bottom <= submit.boundsInRoot.top + 1f)
            assertTrue(field.boundsInRoot.height >= field.size.height - 1f)
        }
        compose.runOnIdle { limited.value = true }
        node("submit").assertIsNotEnabled()
        node("accountTab").performScrollTo().performClick()
        node("submit").assertIsNotEnabled()
        compose.runOnIdle { limited.value = false }
        node("linkTab").performScrollTo().performClick()
        node("submit").performClick()
        compose.runOnIdle { assertEquals("A+b%2F".repeat(80), sent) }
    }

    @Test fun theButtonsUnderAFocusedFieldStayAboveSignIn() {
        model.bind(phase, "reader")
        val height = mutableStateOf(700.dp)
        compose.setContent {
            TGArchiveTheme { SignInForm(model, phase, FormActions(), false, Modifier.height(height.value)) {} }
        }
        fun assertAbove(vararg buttons: String) {
            // The keyboard takes the lower part of the window.
            for (window in listOf(340.dp, 380.dp, 420.dp)) {
                compose.runOnIdle { height.value = window }
                compose.waitForIdle()
                val submit = node("submit").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                for (button in buttons) {
                    val shown = node(button).assertIsDisplayed().fetchSemanticsNode()
                    assertTrue("$button at $window", shown.boundsInRoot.bottom <= submit.top + 1f)
                    assertEquals("$button is cut at $window", shown.size.height.toFloat(), shown.boundsInRoot.height, 1f)
                }
                compose.runOnIdle { height.value = 700.dp }
                compose.waitForIdle()
            }
        }
        node("username").performScrollTo().performClick()
        assertAbove("username", "password", "pastePassword", "reveal")
        node("password").performScrollTo().performClick()
        assertAbove("password", "pastePassword", "reveal", "passwordHelp")
        node("linkTab").performScrollTo().performClick()
        node("token").performScrollTo().performClick()
        assertAbove("pasteToken")
    }

    @Test fun aRefusedSignInSaysSoRightUnderTheField() {
        model.bind(phase, "reader")
        val limited = mutableStateOf(false)
        val actions = object : FormActions() {
            override suspend fun signIn(username: String, password: String) = throw ArchiveException(ApiError.WrongCredentials)
        }
        compose.setContent { TGArchiveTheme { SignInForm(model, phase, actions, limited.value) {} } }
        fun assertUnder(above: String) {
            val banner = compose.onNodeWithTag(ErrorBannerTags.BANNER).assertIsDisplayed().fetchSemanticsNode()
            val gap = banner.positionInRoot.y - node(above).fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
            val room = 24 * banner.layoutInfo.density.density
            assertTrue("the answer stands $gap px under $above", gap in 0f..room)
            compose.onNodeWithTag(ErrorBannerTags.MESSAGE, useUnmergedTree = true)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        }
        node("password").performScrollTo().performTextInput("p")
        node("submit").performClick()
        compose.waitUntil { model.error == ApiError.WrongCredentials }
        assertUnder("pastePassword")
        compose.runOnIdle { limited.value = true }
        node("linkTab").performScrollTo().performClick()
        assertUnder("pasteToken")
    }
}
