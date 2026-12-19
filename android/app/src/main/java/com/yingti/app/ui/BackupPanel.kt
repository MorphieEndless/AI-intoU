package com.yingti.app.ui

import com.yingti.app.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.yingti.app.*
import com.yingti.app.auth.ConnectionConfig
import com.yingti.app.patterns.PatternApi
import kotlinx.coroutines.*

@Composable
internal fun BackupPanel(config: ConnectionConfig, configured: Boolean) {
    val context = LocalContext.current
    val strings = context.resources
    val app = context.applicationContext as? YingtiApp ?: return
    var show by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { show = true }, modifier = Modifier.fillMaxWidth()) { Text(strings.getString(R.string.ui_backup)) }
    if (!show) return
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var library by remember(config) { mutableStateOf(configured) }
    var pending by remember(config) { mutableStateOf<PersonalBackup?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val api = remember(config) { PatternApi(config, app.httpClient) }
    fun runTask(failure: String, work: suspend () -> Unit) {
        busy = true
        status = ""
        scope.launch {
            try { work() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = failure }
            finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) runTask(strings.getString(R.string.ui_export_error)) {
            withContext(Dispatchers.IO) {
                val json = PersonalBackup.capture(app, app.history, app.patternStats, if (library) api.exportLibrary() else null)
                PersonalBackup.decode(json)
                val bytes = BackupCipher.seal(json, password)
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
            }
            password = ""
            confirmation = ""
            status = strings.getString(R.string.ui_backup_done)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTask(strings.getString(R.string.ui_bad_file)) {
            pending = withContext(Dispatchers.IO) {
                val bytes = checkNotNull(context.contentResolver.openInputStream(uri)).use(BackupCipher::read)
                PersonalBackup.decode(BackupCipher.open(bytes, password))
            }
            password = ""
            confirmation = ""
            library = configured && pending?.library != null
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) show = false },
        title = { Text(strings.getString(R.string.ui_backup)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val backup = pending
                if (backup == null) {
                    Text(strings.getString(R.string.ui_backup_info))
                    SecretField(password, { password = it.take(256) }, strings.getString(R.string.ui_backup_password), visible) { visible = !visible }
                    if (password.length >= 12) SecretField(confirmation, { confirmation = it.take(256) },
                        strings.getString(R.string.ui_save_failed), visible) { visible = !visible }
                } else {
                    Text(strings.getString(R.string.ui_backup_replace))
                    Text(strings.getString(R.string.ui_days_count, backup.days.size, backup.library?.getJSONArray("patterns")?.length() ?: 0))
                }
                if (backup == null || backup.library != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(library, { library = it }, enabled = configured && !busy)
                        Text(strings.getString(R.string.ui_include_waves))
                    }
                    if (library) {
                        Text(config.normalizedBaseUrl)
                        if (config.username.isNotBlank()) Text(config.username)
                        if (backup != null) Text(strings.getString(R.string.ui_merge))
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotEmpty()) Text(status)
            }
        },
        confirmButton = {
            val backup = pending
            if (backup == null) {
                TextButton({ open.launch(arrayOf("*/*")) }, enabled = !busy && password.length >= 12) { Text(strings.getString(R.string.ui_import_file)) }
                Button({ save.launch("personal.aiu") }, enabled = !busy && password.length >= 12 && confirmation == password) { Text(strings.getString(R.string.ui_export_file)) }
            } else Button(enabled = !busy, onClick = {
                runTask(strings.getString(R.string.ui_import_error)) {
                    if (library) api.importLibrary(checkNotNull(backup.library))
                    withContext(Dispatchers.IO + NonCancellable) { backup.applyLocal(app, app.history, app.patternStats) }
                    if (library) app.patternLibrary.refresh()
                    show = false
                    (context as? MainActivity)?.recreate()
                }
            }) { Text(strings.getString(R.string.ui_import_confirm)) }
        },
        dismissButton = { TextButton({ show = false }, enabled = !busy) { Text(strings.getString(R.string.ui_close)) } },
    )
}
