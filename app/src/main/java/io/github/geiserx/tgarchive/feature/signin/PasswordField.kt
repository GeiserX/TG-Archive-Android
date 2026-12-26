package io.github.geiserx.tgarchive.feature.signin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import io.github.geiserx.tgarchive.R
import io.github.geiserx.tgarchive.feature.connect.pastedText

@Composable
internal fun PasswordField(model: SignInViewModel, submit: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    OutlinedSecureTextField(
        state = model.password,
        modifier = modifier.testTag("signin.password"),
        enabled = !model.busy,
        label = { Text(stringResource(R.string.signin_password)) },
        shape = MaterialTheme.shapes.medium,
        textObfuscationMode = if (model.reveal) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None,
            keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
        onKeyboardAction = { submit() },
    )
    FlowRow(Modifier.fillMaxWidth()) {
        TextButton(onClick = {
            context.pastedText()?.let(model::paste)
        }, enabled = !model.busy, modifier = Modifier.testTag("signin.pastePassword")) {
            Text(stringResource(android.R.string.paste))
        }
        TextButton(onClick = { model.reveal = !model.reveal },
            enabled = !model.busy, modifier = Modifier.testTag("signin.reveal")) {
            Text(stringResource(if (model.reveal) R.string.signin_password_hide else R.string.signin_password_show))
        }
    }
}

@Composable
internal fun PasswordHelp(modifier: Modifier = Modifier) {
    Text(
        // The buttons' own labels, so the help always names what is on the screen.
        stringResource(
            R.string.signin_password_footer, stringResource(android.R.string.paste), stringResource(R.string.signin_password_show),
        ),
        modifier.testTag("signin.passwordHelp"), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
