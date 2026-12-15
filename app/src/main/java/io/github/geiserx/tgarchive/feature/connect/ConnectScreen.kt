package io.github.geiserx.tgarchive.feature.connect

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.api.ApiError
import io.github.geiserx.tgarchive.api.message
import io.github.geiserx.tgarchive.feature.settings.rememberLinkOpener
import io.github.geiserx.tgarchive.session.SessionActions
import io.github.geiserx.tgarchive.session.SessionStore
import io.github.geiserx.tgarchive.ui.shared.ErrorBanner
import io.github.geiserx.tgarchive.ui.theme.ArchiveDimens

internal fun Context.pastedText(): String? {
    val clip = getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
    return (0 until clip.itemCount).asSequence().mapNotNull { clip.getItemAt(it).text?.toString()?.trim() }
        .firstOrNull { it.isNotEmpty() }
}

@Composable
fun ConnectScreen(
    store: SessionStore,
    modifier: Modifier = Modifier,
    incomingLink: String? = null,
    onLinkConsumed: () -> Unit = {},
) {
    val model: ConnectViewModel = viewModel()
    // A link that arrives while a request runs waits until the form is idle.
    LaunchedEffect(incomingLink, model.busy) {
        if (incomingLink != null && model.paste(incomingLink)) onLinkConsumed()
    }
    LaunchedEffect(incomingLink) {
        if (incomingLink == null && model.address.isEmpty()) model.edit(store.lastServer.orEmpty())
    }
    val cancel: (() -> Unit)? = if (store.canCancel) {
        { model.perform { store.cancelChange() } }
    } else null
    BackHandler(enabled = cancel != null) { cancel?.invoke() }
    ConnectForm(model, store, modifier, cancel)
}

@Composable
internal fun ConnectForm(
    model: ConnectViewModel,
    actions: SessionActions,
    modifier: Modifier = Modifier,
    cancel: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    // With no browser on the device, a bare openUri throws; this says so instead.
    val snackbar = remember { SnackbarHostState() }
    val open = rememberLinkOpener(snackbar)
    val keyboard = LocalSoftwareKeyboardController.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) model.submit(actions) else model.denied()
    }
    if (Build.VERSION.SDK_INT >= 37 && model.permissionPending) {
        LaunchedEffect(model) {
            model.permissionPending = false
            permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }
    val submit: () -> Unit = {
        keyboard?.hide()
        if (Build.VERSION.SDK_INT >= 37 &&
            context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) model.submit(actions) { model.permissionPending = true }
        else model.submit(actions)
    }

    Box(modifier.fillMaxSize().systemBarsPadding().displayCutoutPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = ArchiveDimens.formMaxWidth).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(72.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.connect_intro))
            TextButton(onClick = { open("https://github.com/GeiserX/Archive-TG") }) {
                Text(stringResource(R.string.connect_docs))
            }
            OutlinedTextField(
                model.address, model::edit, Modifier.fillMaxWidth().testTag("connect.address"),
                enabled = !model.busy, singleLine = true,
                label = { Text(stringResource(R.string.connect_address_label)) },
                placeholder = { Text(stringResource(R.string.connect_address_prompt)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
            )
            Text(stringResource(R.string.connect_address_footer), style = MaterialTheme.typography.bodySmall)
            model.error?.let { error ->
                ErrorBanner(error.message(), onRetry = submit)
                if (error == ApiError.SetupRequired) {
                    TextButton(onClick = {
                        open("https://github.com/GeiserX/Archive-TG/blob/main/docs/viewer/access.md")
                    }) { Text(stringResource(R.string.connect_setup_docs)) }
                }
            }
            Button(submit, Modifier.fillMaxWidth().testTag("connect.submit"),
                enabled = !model.busy && model.address.isNotBlank()) {
                if (model.busy) CircularProgressIndicator(Modifier.size(24.dp))
                else Text(stringResource(R.string.connect_continue))
            }
            Text(stringResource(R.string.connect_paste_label), style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = {
                context.pastedText()?.let {
                    model.paste(it)
                    if (model.error == null) submit()
                }
            }, enabled = !model.busy, modifier = Modifier.testTag("connect.paste")) {
                Text(stringResource(android.R.string.paste))
            }
            Text(stringResource(R.string.connect_paste_footer))
            HorizontalDivider()
            OutlinedButton(onClick = { model.perform { actions.startDemo() } },
                enabled = !model.busy, modifier = Modifier.fillMaxWidth().testTag("connect.demo")) {
                Text(stringResource(R.string.connect_demo))
            }
            Text(stringResource(R.string.connect_demo_footer))
            if (cancel != null) TextButton(cancel, enabled = !model.busy) {
                Text(stringResource(R.string.common_cancel))
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}
