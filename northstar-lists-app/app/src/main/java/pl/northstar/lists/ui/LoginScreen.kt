package pl.northstar.lists.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pl.northstar.lists.AppContainer
import pl.northstar.lists.LoginError
import pl.northstar.lists.R

/** First run on a device: server address and password. */
@Composable
fun LoginScreen(container: AppContainer) {
    var url by rememberSaveable { mutableStateOf("") }
    // Deliberately not rememberSaveable: the password should not end up in saved screen state.
    var password by remember { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<LoginError?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (url.isEmpty()) url = container.settings.lastUrl()
    }

    val submit = {
        if (!busy && url.isNotBlank() && password.isNotEmpty()) {
            busy = true
            error = null
            scope.launch {
                error = container.login(url, password)
                busy = false
            }
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // The full logo stands in for a title bar; it has a light and a night variant.
            Image(
                painter = painterResource(R.drawable.northstar_lists_logo),
                contentDescription = stringResource(R.string.brand_name),
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp).height(32.dp),
            )
            Text(stringResource(R.string.login_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.login_intro), color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(stringResource(R.string.server_address)) },
                placeholder = { Text(stringResource(R.string.server_address_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            )
            if (url.trim().startsWith("http://")) {
                Text(
                    stringResource(R.string.http_warning),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.password)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = { showPassword = !showPassword }) {
                        Text(stringResource(if (showPassword) R.string.hide else R.string.show))
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            error?.let { Text(loginErrorText(it), color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = { submit() },
                enabled = !busy && url.isNotBlank() && password.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (busy) R.string.connecting else R.string.connect))
            }
        }
    }
}

@Composable
private fun loginErrorText(error: LoginError): String = when (error) {
    LoginError.InvalidUrl -> stringResource(R.string.error_invalid_url)
    LoginError.Unreachable -> stringResource(R.string.error_unreachable)
    LoginError.NotListsServer -> stringResource(R.string.error_not_lists_server)
    LoginError.WrongPassword -> stringResource(R.string.error_wrong_password)
    LoginError.TooManyAttempts -> stringResource(R.string.error_too_many_attempts)
    is LoginError.Server -> stringResource(R.string.error_server, error.code)
}
