package io.github.geiserx.tgarchive.feature.signin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.session.*
import io.github.geiserx.tgarchive.ui.shared.ErrorBanner
import io.github.geiserx.tgarchive.ui.shared.FormCard
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens
import io.github.geiserx.tgarchive.ui.theme.ArchiveTheme
import kotlinx.coroutines.launch

@Composable
fun SignInScreen(
    store: SessionStore,
    phase: Phase.SignIn,
    modifier: Modifier = Modifier,
    incomingLink: String? = null,
    onLinkConsumed: () -> Unit = {},
) {
    val model: SignInViewModel = viewModel()
    val limited by store.rateLimited.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    key(phase.form) {
        model.bind(phase, store.lastUsername)
        LaunchedEffect(incomingLink, model.busy) {
            if (incomingLink == null || model.busy) return@LaunchedEffect
            if (ServerAddress.parse(incomingLink).url == phase.server.url) {
                model.open(incomingLink)
                onLinkConsumed()
            } else {
                // For another server: Connect takes it, names that server and asks. Cancel there comes back.
                store.changeServer()
            }
        }
        SignInForm(model, phase, store, limited, modifier) {
            scope.launch { store.changeServer() }
        }
    }
}

@Composable
internal fun SignInForm(
    model: SignInViewModel,
    phase: Phase.SignIn,
    actions: SessionActions,
    limited: Boolean,
    modifier: Modifier = Modifier,
    changeServer: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val tokenFocus = remember { FocusRequester() }
    // Save only a field identifier. The draft and selection stay in the ViewModel.
    var focusedField by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (!model.busy) {
            when {
                model.share && focusedField == "link" -> tokenFocus.requestFocus()
                !model.share && focusedField == "password" -> passwordFocus.requestFocus()
                !model.share && focusedField == "username" -> usernameFocus.requestFocus()
            }
        }
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val account = remember { BringIntoViewRequester() }
    val help = remember { BringIntoViewRequester() }
    val submit: () -> Unit = {
        if (model.canSubmit(limited)) {
            keyboard?.hide()
            model.submit(actions, limited)
        }
    }
    Box(
        modifier.fillMaxSize().background(ArchiveTheme.colors.page).systemBarsPadding().displayCutoutPadding().imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = ArchiveDimens.formMaxWidth).fillMaxSize().padding(horizontal = 16.dp)) {
            Column(
                Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewport = it }
                    .verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Text(
                    stringResource(R.string.signin_title), Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.headlineMedium,
                )
                FormCard {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.signin_server), style = MaterialTheme.typography.labelLarge, color = muted)
                        Text(phase.server.base, style = MaterialTheme.typography.titleMedium)
                    }
                    Text(stringResource(R.string.signin_server_footer), style = MaterialTheme.typography.bodySmall, color = muted)
                    FilledTonalButton(onClick = { keyboard?.hide(); changeServer() }, enabled = !model.busy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("signin.changeServer")) {
                        Text(stringResource(R.string.signin_change_server))
                    }
                }
                phase.reason?.let {
                    Text(modifier = Modifier.padding(horizontal = 4.dp), text = stringResource(when (it) {
                        EndReason.EXPIRED -> R.string.signin_notice_expired
                        EndReason.ENDED -> R.string.api_error_unauthorized
                        EndReason.LOCAL_ONLY -> R.string.signin_notice_local_sign_out
                    }))
                }
                FormCard {
                    Text(stringResource(R.string.signin_method), style = MaterialTheme.typography.titleMedium)
                    PrimaryTabRow(
                        selectedTabIndex = if (model.share) 1 else 0, containerColor = Color.Transparent,
                    ) {
                        Tab(!model.share, { model.choose(link = false) }, Modifier.testTag("signin.accountTab"),
                            enabled = !model.busy, text = { Text(stringResource(R.string.signin_method_account)) })
                        Tab(model.share, { model.choose(link = true) }, Modifier.testTag("signin.linkTab"),
                            enabled = !model.busy, text = { Text(stringResource(R.string.signin_method_link)) })
                    }
                    // Right under what the reader typed, so the answer is where the eyes are.
                    val error = if (limited) ApiError.RateLimited else model.error
                    val answer: @Composable () -> Unit = {
                        if (error != null) {
                            val banner = remember { BringIntoViewRequester() }
                            Box(Modifier.bringIntoViewRequester(banner)) {
                                ErrorBanner(error, onRetry = submit.takeIf { model.canSubmit(limited) })
                            }
                            LaunchedEffect(error) { banner.bringIntoView() }
                        }
                    }
                    if (model.share) {
                        val available = with(density) { viewport.height.toDp() }.coerceAtLeast(48.dp)
                        VisibleField(viewport, tokenFocus, { focusedField = "link" }, model.lastPaste) {
                            ShareLinkField(model, available, submit, it)
                        }
                        answer()
                        ShareLinkHelp()
                    } else {
                        Column(Modifier.bringIntoViewRequester(account), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            VisibleField(viewport, usernameFocus, { focusedField = "username" }, around = account) { field ->
                                OutlinedTextField(
                                    model.username, { model.username = it },
                                    modifier = field.testTag("signin.username"),
                                    enabled = !model.busy, singleLine = true,
                                    label = { Text(stringResource(R.string.signin_username)) },
                                    shape = MaterialTheme.shapes.medium,
                                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false,
                                        capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Next),
                                    keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
                                )
                            }
                            VisibleField(viewport, passwordFocus, { focusedField = "password" }, model.lastPaste, around = help) {
                                PasswordField(model, submit, it)
                            }
                        }
                        answer()
                        PasswordHelp(Modifier.bringIntoViewRequester(help))
                    }
                }
                Text(
                    stringResource(R.string.signin_footer_one_session), Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = muted,
                )
            }
            Button(submit, Modifier.fillMaxWidth().padding(vertical = 8.dp).heightIn(min = 48.dp).testTag("signin.submit"),
                enabled = model.canSubmit(limited)) {
                if (model.busy) CircularProgressIndicator(Modifier.size(24.dp))
                else Text(stringResource(R.string.signin_submit))
            }
        }
    }
}

// Shows the focused field with the buttons under it, and the field alone where both do not fit.
// With room for it, all of [around] shows too.
// Scroll only on focus, paste, geometry changes or a new [error]. A manual drag never triggers another request.
// An [error] that stands inside [content], at [answer], comes last until the reader opens the keyboard again.
@Composable
internal fun VisibleField(
    viewport: IntSize,
    focus: FocusRequester,
    onFocused: () -> Unit,
    lastPaste: Int = 0,
    around: BringIntoViewRequester? = null,
    error: ApiError? = null,
    answer: BringIntoViewRequester? = null,
    content: @Composable (Modifier) -> Unit,
) {
    val requester = remember { BringIntoViewRequester() }
    val block = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val bottom = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(focused, viewport, size, bottom, lastPaste, error) {
        if (focused && size.height > 0) {
            withFrameNanos { }
            around?.bringIntoView()
            block.bringIntoView()
            requester.bringIntoView()
        }
        if (error != null && bottom == 0) {
            withFrameNanos { }
            answer?.bringIntoView()
        }
    }
    val field = Modifier.fillMaxWidth().bringIntoViewRequester(requester).focusRequester(focus)
        .onFocusChanged {
            focused = it.isFocused
            if (focused) onFocused()
        }
    Column(
        Modifier.fillMaxWidth().bringIntoViewRequester(block).onSizeChanged { size = it },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content(field) }
}
