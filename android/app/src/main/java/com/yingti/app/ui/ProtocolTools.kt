package com.yingti.app.ui

import com.yingti.app.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.yingti.app.ble.*
import kotlinx.coroutines.*

@Composable
internal fun ProtocolTools(
    selected: String, saved: DeviceProfile?, radio: SetupRadio, onSave: (Endpoint, FrameSet) -> Unit,
) {
    val context = LocalContext.current
    val strings = context.resources
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf(saved?.endpoint) }
    var recipe by remember { mutableStateOf(saved?.set ?: FrameSet.presets.first()) }
    var editing by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Frame?>(null) }
    var loop by remember { mutableStateOf(true) }
    val idle = !radio.running
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                        val chars = CharArray(32769)
                        var length = 0
                        while (length < chars.size) {
                            val n = reader.read(chars, length, chars.size - length)
                            if (n < 0) break
                            length += n
                        }
                        FrameSet.parse(String(chars, 0, length))
                    }
                }
            }.onSuccess { recipe = it; message = strings.getString(R.string.ui_loaded) }
                .onFailure { message = strings.getString(R.string.ui_invalid_recipe) }
        }
    }

    SettingsSection(strings.getString(R.string.ui_family)) {
        Text(selected)
        radio.endpoints.forEach { ep ->
            FilterChip(target == ep, { target = ep }, enabled = idle, label = {
                Text("${ep.service}\n${ep.characteristic}", style = MaterialTheme.typography.labelSmall)
            })
        }
        FrameSet.presets.forEach { preset ->
            FilterChip(recipe == preset, { recipe = preset; message = "" },
                enabled = idle, label = { Text(preset.family) })
        }
        OutlinedButton({ importer.launch(arrayOf("*/*")) }, enabled = idle) { Text(strings.getString(R.string.ui_json)) }
        OutlinedButton({ editing = recipe.json().toString(2) }, enabled = idle) { Text(strings.getString(R.string.ui_frames)) }
        if (message.isNotEmpty()) Text(message)
        Text("STOP · ${recipe.stop}  /  ${recipe.interval} ms")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(strings.getString(R.string.ui_loop), Modifier.weight(1f))
            Switch(loop, { loop = it }, enabled = idle)
        }
        val ready = target?.let { it in radio.endpoints } == true && idle
        recipe.frames.forEach { frame ->
            OutlinedButton({ pending = frame }, enabled = ready) { Text("▶  ${frame.name} · ${frame.hex}") }
        }
        Button({ target?.let { onSave(it, recipe) } }, enabled = ready) { Text(strings.getString(R.string.ui_save_device)) }
    }
    editing?.let { value ->
        val parsed = remember(value) { runCatching { FrameSet.parse(value) }.getOrNull() }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(strings.getString(R.string.ui_frames)) },
            text = { OutlinedTextField(value, { editing = it.take(32768) }, isError = parsed == null, maxLines = 14) },
            confirmButton = { TextButton({ recipe = checkNotNull(parsed); editing = null }, enabled = parsed != null) {
                Text(strings.getString(R.string.ui_apply))
            } }, dismissButton = { TextButton({ editing = null }) { Text(strings.getString(R.string.ui_cancel)) } })
    }
    pending?.let { frame ->
        ConfirmDialog(strings.getString(R.string.ui_send_confirm), "$selected\n${frame.hex}\nSTOP · ${recipe.stop}", strings.getString(R.string.ui_play),
            onConfirm = { target?.let { radio.play(it, recipe, frame, loop) } }, onDismiss = { pending = null })
    }
}
