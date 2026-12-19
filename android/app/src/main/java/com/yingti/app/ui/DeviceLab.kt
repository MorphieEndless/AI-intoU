package com.yingti.app.ui

import com.yingti.app.R
import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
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
import androidx.lifecycle.compose.LifecycleStartEffect
import com.yingti.app.ble.*
import kotlinx.coroutines.*

@Composable
internal fun DeviceLab(initial: String, profiles: List<DeviceProfile>, ready: Boolean,
                       developer: Boolean, onChange: (List<DeviceProfile>) -> Unit, onExit: () -> Unit) {
    val context = LocalContext.current
    val strings = context.resources
    val scope = rememberCoroutineScope()
    val radio = remember { LocalGatt(context.applicationContext) }
    var selected by remember { mutableStateOf(initial) }
    val saved = profiles.find { it.address == selected }
    var name by remember(selected) { mutableStateOf(saved?.name.orEmpty()) }
    var target by remember(selected) { mutableStateOf(saved?.endpoint) }
    var recipe by remember(selected) { mutableStateOf(saved?.set ?: FrameSet.presets.first()) }
    var loop by remember { mutableStateOf(true) }
    var editing by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Frame?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.all { it }) {
            if (selected.isEmpty()) radio.scan() else radio.connect(selected)
        } else message = strings.getString(R.string.ui_ble_permission)
    }
    fun permission() {
        if (Build.VERSION.SDK_INT >= 31)
            permissions.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT))
        else permissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
    }
    fun leave() {
        if (closing) return
        closing = true
        radio.close(onExit)
    }
    BackHandler { leave() }
    LifecycleStartEffect(radio) { onStopOrDispose { radio.stop() } }
    DisposableEffect(radio) { onDispose { if (!closing) radio.close {} } }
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
    TabPage(if (developer) strings.getString(R.string.ui_debug) else strings.getString(R.string.ui_add), actions = {
        HeaderAction(strings.getString(R.string.ui_back), enabled = !closing) { leave() }
    }) {
        if (radio.running) {
            Button({ radio.stop() }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error)) { Text(strings.getString(R.string.ui_stop)) }
        }
        Text(context.statusText(radio.status), color = MaterialTheme.colorScheme.primary)
        if (message.isNotEmpty()) Text(message)
        val idle = ready && !radio.running && !closing
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.getString(R.string.ui_local_info))
            if (selected.isEmpty()) {
                if (profiles.isNotEmpty()) SettingsSection(strings.getString(R.string.ui_devices)) {
                    profiles.forEach { profile ->
                        TextButton({ selected = profile.address; message = "" }, enabled = idle) {
                            Text(profile.name + " · " + profile.address.takeLast(5))
                        }
                    }
                }
                if (developer) {
                    Button({ permission() }, enabled = idle) { Text(strings.getString(R.string.ui_nearby)) }
                    radio.nearby.toList().forEach { (address, label) ->
                        OutlinedButton({
                            selected = address
                            radio.connect(address)
                            message = ""
                        }, enabled = idle) { Text("$label · $address") }
                    }
                } else Text(strings.getString(R.string.ui_enable_debug))
            } else {
                SettingsSection(strings.getString(R.string.ui_device)) {
                    Text(selected)
                    OutlinedTextField(name, { name = it.take(40) }, label = { Text(strings.getString(R.string.ui_device_name)) }, singleLine = true)
                    if (radio.endpoints.isEmpty()) Button({ permission() }, enabled = idle) { Text(strings.getString(R.string.ui_connect)) }
                    val chosen = target
                    if (developer) radio.endpoints.forEach { ep ->
                        FilterChip(chosen == ep, { target = ep }, enabled = idle, label = {
                            Text("${ep.service}\n${ep.characteristic}", style = MaterialTheme.typography.labelSmall)
                        })
                    }
                    if (chosen != null && radio.endpoints.isNotEmpty() && chosen !in radio.endpoints)
                        Text(strings.getString(R.string.ui_missing_write))
                }
                if (developer) SettingsSection(strings.getString(R.string.ui_family)) {
                    FrameSet.presets.forEach { preset ->
                        FilterChip(recipe == preset, { recipe = preset; message = "" },
                            enabled = idle, label = { Text(preset.family) })
                    }
                    OutlinedButton({ importer.launch(arrayOf("*/*")) }, enabled = idle) { Text(strings.getString(R.string.ui_json)) }
                    OutlinedButton({ editing = recipe.json().toString(2) }, enabled = idle) { Text(strings.getString(R.string.ui_frames)) }
                }
                SettingsSection(recipe.family) {
                    Text("STOP · ${recipe.stop}  /  ${recipe.interval} ms")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(strings.getString(R.string.ui_loop), Modifier.weight(1f))
                        Switch(loop, { loop = it }, enabled = idle)
                    }
                    recipe.frames.forEach { frame ->
                        OutlinedButton({ pending = frame }, enabled = idle && target?.let { it in radio.endpoints } == true) {
                            Text("▶  ${frame.name} · ${frame.hex}")
                        }
                    }
                }
                fun save(pin: Boolean) {
                    val p = DeviceProfile(selected, DeviceAlias.normalize(name) ?: "BLE " + selected.takeLast(5),
                        target ?: return, recipe, pin)
                    onChange(profiles.filterNot { it.address == selected } + p)
                    message = strings.getString(R.string.ui_saved)
                }
                val canSave = idle && target != null && (profiles.size < 32 || saved != null)
                if (developer) OutlinedButton({ save(saved?.pinned == true) }, enabled = canSave) { Text(strings.getString(R.string.ui_save_device)) }
                Button({ save(true); leave() }, enabled = canSave) { Text(strings.getString(R.string.ui_pin)) }
                if (saved != null) OutlinedButton(enabled = idle, onClick = {
                    removing = true
                }) { Text(strings.getString(R.string.ui_remove_device)) }
            }
        }
    }
    if (removing) ConfirmDialog(strings.getString(R.string.ui_remove_device), saved?.name.orEmpty(),
        strings.getString(R.string.ui_delete), onConfirm = {
            onChange(profiles.filterNot { it.address == selected })
            leave()
        }, onDismiss = { removing = false })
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
