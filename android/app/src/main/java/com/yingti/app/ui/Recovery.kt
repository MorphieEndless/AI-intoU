package com.yingti.app.ui

import com.yingti.app.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yingti.app.auth.AccountApi
import com.yingti.app.auth.ConnectionConfig

@Composable
internal fun AuthenticatorPanel(api: AccountApi, actions: AccountActions) {
    val strings = LocalContext.current
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var seed by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var success by remember { mutableStateOf(false) }
    SettingsSection(strings.getString(R.string.ui_admin_auth)) {
        val current = seed
        if (current == null) {
            if (success) Text(strings.getString(R.string.ui_bound))
            SecretField(password, { password = it }, strings.getString(R.string.ui_current_password), visible) { visible = !visible }
            OutlinedButton(enabled = !actions.busy && password.isNotBlank(), onClick = {
                actions.run { seed = api.beginAuthenticator(password); password = ""; success = false }
            }) { Text(strings.getString(R.string.ui_configure)) }
        } else {
            Text(strings.getString(R.string.ui_seed))
            OneTimeValue(current, "authenticator-key")
            OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, label = { Text(strings.getString(R.string.ui_six_digits)) })
            Button(enabled = code.length == 6 && !actions.busy, onClick = {
                actions.run { api.confirmAuthenticator(code); seed = null; code = ""; success = true }
            }) { Text(strings.getString(R.string.ui_bind_confirm)) }
            TextButton({ seed = null; code = "" }) { Text(strings.getString(R.string.ui_cancel)) }
        }
    }
}

@Composable
internal fun RecoverPassword(draft: ConnectionConfig, onRecover: suspend (ConnectionConfig, String, String) -> Unit) {
    val strings = LocalContext.current
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }, enabled = draft.serverBaseUrl.isNotBlank() && draft.username.isNotBlank()) {
        Text(strings.getString(R.string.ui_forgot))
    }
    if (!open) return
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val actions = rememberAccountActions()
    AlertDialog(onDismissRequest = { if (!actions.busy) open = false },
        title = { Text(strings.getString(R.string.ui_recover)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(draft.username)
                Text(strings.getString(R.string.ui_recover_hint))
                SecretField(code, { code = it.take(64) }, strings.getString(R.string.ui_proof), visible) { visible = !visible }
                SecretField(password, { password = it }, strings.getString(R.string.ui_new_password), visible) { visible = !visible }
                ErrorBanner(actions.error)
            }
        },
        confirmButton = {
            Button(enabled = !actions.busy && code.length >= 6 && password.length >= 8 && password.toByteArray().size <= 72,
                onClick = { actions.run { onRecover(draft, code, password); open = false } }) { Text(strings.getString(R.string.ui_recover)) }
        },
        dismissButton = { TextButton({ open = false }, enabled = !actions.busy) { Text(strings.getString(R.string.ui_cancel)) } })
}
