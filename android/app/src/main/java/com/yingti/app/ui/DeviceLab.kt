package com.yingti.app.ui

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.yingti.app.R
import com.yingti.app.ble.*

private data class Selection(val address: String, val label: String)

@Composable
internal fun DeviceLab(
    initial: String, profiles: List<DeviceProfile>, allowTools: Boolean, mainBusy: Boolean,
    onChange: (List<DeviceProfile>) -> Unit, onExit: () -> Unit, onStopMain: () -> Unit,
    suppliedRadio: SetupRadio? = null,
) {
    val context = LocalContext.current
    val radio = remember { suppliedRadio ?: LocalGatt(context.applicationContext) }
    var selected by remember {
        mutableStateOf(profiles.find { it.address == initial }?.let { Selection(it.address, it.name) })
    }
    var closing by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var permissionTarget by remember { mutableStateOf<String?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val address = permissionTarget
        permissionTarget = null
        denied = grants.isEmpty() || !grants.values.all { it }
        if (!denied && !closing && address == selected?.address.orEmpty()) {
            if (address.isEmpty()) radio.scan() else if (!mainBusy) radio.connect(address)
        }
    }
    fun request(address: String) {
        if (permissionTarget != null || closing) return
        permissionTarget = address
        denied = false
        if (Build.VERSION.SDK_INT >= 31)
            permissions.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT))
        else permissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
    }
    fun leave() {
        if (closing) return
        closing = true
        radio.close(onExit)
    }
    fun back() {
        if (initial.isNotEmpty() || selected == null) leave()
        else {
            radio.disconnect()
            denied = false
            selected = null
        }
    }
    BackHandler { back() }
    LifecycleStartEffect(radio) { onStopOrDispose { if (!closing) radio.disconnect() } }
    DisposableEffect(radio) { onDispose { if (!closing) radio.close {} } }

    val item = selected
    val saved = profiles.find { it.address == item?.address }
    val title = saved?.name ?: stringResource(if (allowTools) R.string.ui_debug else R.string.ui_add)
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        TabPage(title, actions = {
            HeaderAction(stringResource(R.string.ui_back), enabled = !closing) { back() }
        }) {
            if (radio.running || mainBusy) {
                Button({ if (radio.running) radio.stop() else onStopMain() }, Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.ui_stop))
                }
            }
            if (closing) return@TabPage
            val status = when {
                denied -> stringResource(R.string.ui_ble_permission)
                radio.status == "写入异常，请手动关闭设备" -> stringResource(R.string.setup_stop_warning)
                mainBusy || radio.status == "正在使用" -> stringResource(R.string.setup_busy)
                radio.status == "没有可写特征" -> stringResource(R.string.setup_unsupported)
                radio.status == "已发送停止帧" -> stringResource(R.string.ui_online)
                radio.status == "未连接" -> ""
                else -> context.statusText(radio.status)
            }
            if (status.isNotEmpty()) Text(status, Modifier.padding(vertical = 8.dp),
                color = if (denied || radio.status == "写入异常，请手动关闭设备") MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary)
            key(item?.address) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PageStyle.gap)) {
                    if (item == null) {
                        DevicePicker(radio, profiles, { request("") }) {
                            radio.disconnect()
                            selected = it
                            denied = false
                        }
                    } else {
                        DeviceSetup(item, saved, radio, allowTools, !mainBusy,
                            full = saved == null && profiles.size >= 32,
                            connect = { request(item.address) },
                            save = { profile ->
                                onChange(profiles.filterNot { it.address == item.address } + listOfNotNull(profile))
                                leave()
                            })
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun DevicePicker(
    radio: SetupRadio, profiles: List<DeviceProfile>, scan: () -> Unit, pick: (Selection) -> Unit,
) {
    SettingsSection(stringResource(R.string.setup_near)) {
        Text(stringResource(R.string.setup_find_hint))
        val scanning = radio.status == "正在扫描…"
        if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        Button(scan, Modifier.fillMaxWidth(), enabled = !scanning && !radio.running) {
            Text(stringResource(if (radio.status == "未连接") R.string.ui_nearby else R.string.ui_scan_again))
        }
        if (radio.status == "扫描结束" && radio.nearby.isEmpty()) Text(stringResource(R.string.setup_not_found))
        val items = radio.nearby.toList()
        items.forEach { (address, label) ->
            val duplicate = items.count { it.second == label } > 1
            val display = if (duplicate) "$label · ${address.takeLast(5).replace(":", "")}" else label
            OutlinedButton({ pick(Selection(address, display)) }, Modifier.fillMaxWidth()) { Text(display) }
        }
    }
    if (profiles.isNotEmpty()) SettingsSection(stringResource(R.string.ui_devices)) {
        profiles.forEach { profile ->
            OutlinedButton({ pick(Selection(profile.address, profile.name)) }, Modifier.fillMaxWidth()) {
                Text(profile.name)
            }
        }
    }
}

@Composable
private fun DeviceSetup(
    item: Selection, saved: DeviceProfile?, radio: SetupRadio, allowTools: Boolean,
    available: Boolean, full: Boolean, connect: () -> Unit, save: (DeviceProfile?) -> Unit,
) {
    var name by remember { mutableStateOf(DeviceAlias.normalize(saved?.name ?: item.label).orEmpty()) }
    var removing by remember { mutableStateOf(false) }
    var tools by remember { mutableStateOf(false) }
    val connected = radio.endpoints.isNotEmpty()
    val idle = !radio.running
    fun store(endpoint: Endpoint, set: FrameSet, pinned: Boolean) {
        if (!full) save(DeviceProfile(item.address, DeviceAlias.normalize(name) ?: item.label, endpoint, set, pinned))
    }
    SettingsSection(item.label) {
        if (full) Text(stringResource(R.string.setup_limit))
        if (!connected) {
            Text(stringResource(R.string.setup_connect_hint))
            Button(connect, Modifier.fillMaxWidth(), enabled = available && idle && !full && radio.status != "正在连接…") {
                Text(stringResource(R.string.ui_connect))
            }
        } else if (!tools) {
            if (saved != null && saved.endpoint in radio.endpoints) {
                SavedPlayback(saved, radio)
            } else {
                GuidedTrial(radio, name, { name = it }) { store(it.endpoint, it.set, true) }
            }
        }
    }
    if (saved != null) SettingsSection(stringResource(R.string.ui_rename)) {
        DeviceName(name, idle) { name = it }
        OutlinedButton({ store(saved.endpoint, saved.set, true) }, enabled = idle && name.isNotBlank()) {
            Text(stringResource(if (saved.pinned) R.string.ui_save else R.string.ui_pin))
        }
        TextButton({ removing = true }, enabled = idle) { Text(stringResource(R.string.ui_remove_device)) }
    }
    if (allowTools && !full) {
        TextButton({ tools = !tools }, enabled = idle) {
            Text(stringResource(if (tools) R.string.setup_simple else R.string.setup_advanced))
        }
        if (tools) ProtocolTools(item.address, saved, radio) { endpoint, set ->
            store(endpoint, set, saved?.pinned == true)
        }
    }
    if (removing) ConfirmDialog(stringResource(R.string.ui_remove_device), saved?.name.orEmpty(),
        stringResource(R.string.ui_delete), onConfirm = { save(null) }, onDismiss = { removing = false })
}

@Composable
private fun DeviceName(name: String, enabled: Boolean, edit: (String) -> Unit) {
    OutlinedTextField(name, { if (DeviceAlias.length(it) <= DeviceAlias.MAX_LENGTH) edit(it) },
        Modifier.fillMaxWidth(), enabled = enabled, label = { Text(stringResource(R.string.ui_device_name)) },
        singleLine = true)
}

@Composable
private fun GuidedTrial(radio: SetupRadio, name: String, edit: (String) -> Unit, save: (DeviceTrial) -> Unit) {
    val choices = remember(radio.endpoints) { DeviceTrial.choices(radio.endpoints) }
    var index by remember(choices) { mutableIntStateOf(0) }
    var answered by remember(choices) { mutableStateOf(false) }
    val trial = choices.getOrNull(index)
    when {
        trial == null -> {
            Text(stringResource(R.string.setup_unsupported))
            if (choices.isNotEmpty()) OutlinedButton({ index = 0 }) { Text(stringResource(R.string.setup_retry)) }
        }
        answered -> {
            Text(stringResource(R.string.setup_response), style = MaterialTheme.typography.titleMedium)
            DeviceName(name, true, edit)
            Button({ save(trial) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) {
                Text(stringResource(R.string.setup_yes))
            }
            OutlinedButton({ answered = false; index++ }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.setup_no))
            }
            Text(stringResource(R.string.setup_stop_warning), style = MaterialTheme.typography.bodySmall)
        }
        else -> {
            val action = if (trial.set == FrameSet.presets[1]) R.string.setup_suction else R.string.setup_vibrate
            Text(stringResource(R.string.setup_trial, index + 1, choices.size), style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(progress = { (index + 1f) / choices.size }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.setup_safety))
            Button({
                radio.play(trial.endpoint, trial.set, trial.set.frames.single(), loop = false) { answered = true }
            }, Modifier.fillMaxWidth(), enabled = !radio.running) { Text(stringResource(action)) }
        }
    }
}

@Composable
private fun SavedPlayback(profile: DeviceProfile, radio: SetupRadio) {
    var loop by remember { mutableStateOf(true) }
    val preset = FrameSet.presets.indexOf(profile.set)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.ui_loop), Modifier.weight(1f))
        Switch(loop, { loop = it }, enabled = !radio.running)
    }
    profile.set.frames.forEach { frame ->
        val title = when (preset) {
            -1 -> frame.name
            1 -> stringResource(R.string.ui_suction)
            else -> stringResource(R.string.ui_vibration)
        }
        Button({ radio.play(profile.endpoint, profile.set, frame, loop) }, Modifier.fillMaxWidth(),
            enabled = !radio.running) { Text(title) }
    }
}
