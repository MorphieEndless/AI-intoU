package com.yingti.app.ui

import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import com.yingti.app.R
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import com.yingti.app.BridgeState
import com.yingti.app.ToyControl
import com.yingti.app.auth.ConnectionConfig
import kotlin.math.roundToInt

private enum class SuctionPanel { TOY, FREE }
private data class ToyPreset(val label: String, val mode: Int, val level: Int, val detail: Int)

private val toyPresets = listOf(
    ToyPreset("1", 5, 1, R.string.ui_low),
    ToyPreset("2", 5, 2, R.string.ui_medium),
    ToyPreset("3", 5, 3, R.string.ui_high),
    // 4/5/6 → byte4 06/07/08，v0.19.0 按真机体感定名。
    ToyPreset("4", 6, 3, R.string.ui_flutter),
    ToyPreset("5", 7, 3, R.string.ui_deep),
    ToyPreset("6", 8, 3, R.string.ui_short_long),
)

// 真机定论去重后的 6 个有效模式（02=03 抖动、08=01 脉冲均同一模式，已合并；4/5/6 经真机实测定名）。
private val suctionModes = listOf(
    5 to R.string.ui_steady,
    1 to R.string.ui_pulse,
    2 to R.string.ui_tremor,
    4 to R.string.ui_alt_pulse,
    6 to R.string.ui_wave_mode,
    7 to R.string.ui_rhythmic,
)

// 震动档位语义（0-10 档全部实测校准：7/8/9 经真机逐档体验确定）。
private val vibDescriptions = mapOf(
    0 to R.string.ui_stop,
    1 to R.string.ui_continuous,
    2 to R.string.ui_wave_vib,
    3 to R.string.ui_sharp,
    4 to R.string.ui_long_vib,
    5 to R.string.ui_bursts,
    6 to R.string.ui_mix_6,
    7 to R.string.ui_increase,
    8 to R.string.ui_mix_4,
    9 to R.string.ui_fast_mix,
    10 to R.string.ui_max_power,
)

// 保存时已规范化地址。首次启动地址为空，展示时不再调用要求非空的 normalizedBaseUrl。
internal fun dashboardServer(config: ConnectionConfig, configured: Boolean): String =
    if (configured) config.serverBaseUrl else ""

@Composable
fun DashboardScreen(
    state: BridgeState,
    server: String,
    darkTheme: Boolean,
    devMode: Boolean,
    onToggleTheme: () -> Unit,
    onScan: () -> Unit,
    onVibrate: (Double) -> Unit,
    onStop: () -> Unit,
    onSettings: () -> Unit,
    onLogout: () -> Unit,
    onRawFrame: (String) -> Unit = {},
    onSuction: (Double, Int) -> Unit = { _, _ -> },
    deviceAlias: String? = null,
    onRenameDevice: (String?) -> Unit = {},
    savedDevices: List<Pair<String, String>> = emptyList(),
    onSelectDevice: (String) -> Unit = { onSettings() },
) {
    val strings = LocalContext.current
    var showRename by remember { mutableStateOf(false) }
    var slider by remember { mutableFloatStateOf(state.intensity / 10f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(state.intensity) { if (!dragging) slider = state.intensity / 10f }
    var suctionPanel by remember { mutableStateOf(SuctionPanel.TOY) }
    var suctionMode by remember(state.suctionMode) { mutableIntStateOf(state.suctionMode.coerceIn(1, 8)) }
    var suctionLevel by remember { mutableFloatStateOf(state.suctionIntensity.coerceIn(0, 5).toFloat()) }
    var suctionDragging by remember { mutableStateOf(false) }
    LaunchedEffect(state.suctionIntensity) {
        if (!suctionDragging) suctionLevel = state.suctionIntensity.coerceIn(0, 5).toFloat()
    }
    val selectedToy = toyPresets.indexOfFirst {
        state.suctionIntensity > 0 && it.mode == state.suctionMode && it.level == state.suctionIntensity
    }

    TabPage(stringResource(R.string.app_name), showLogo = true, actions = {
        IconButton(onClick = onToggleTheme) {
            Icon(
                if (darkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                if (darkTheme) strings.getString(R.string.ui_light_switch) else strings.getString(R.string.ui_dark_switch),
            )
        }
        IconButton(onClick = { onSelectDevice("") }) { Icon(Icons.Outlined.Add, strings.getString(R.string.ui_add)) }
        IconButton(onClick = onLogout) { Icon(Icons.Outlined.Logout, strings.getString(R.string.ui_sign_out)) }
    }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(PageStyle.gap),
        ) {
            if (savedDevices.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                savedDevices.forEach { (address, name) ->
                    AssistChip(onClick = { onSelectDevice(address) }, label = { Text(name) })
                }
            }
            Row(Modifier.testTag("connection-cards").height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(PageStyle.gap)) {
                StatusCard(Modifier.weight(1f), Icons.Outlined.Bluetooth, strings.getString(R.string.ui_bluetooth), state.bleStatus)
                StatusCard(
                    Modifier.weight(1f), Icons.Outlined.Cloud, "Relay", state.relayStatus,
                    server.removePrefix("https://").ifBlank { strings.getString(R.string.ui_signed_out) },
                )
            }

            Surface(modifier = Modifier.frostedBackground(), shape = PageStyle.cardShape, color = MaterialTheme.colorScheme.surface.copy(alpha = LocalBubbleAlpha.current), tonalElevation = 1.dp) {
                Column(Modifier.padding(PageStyle.cardPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 设备卡头部：设备名 + 状态在左，红色急停按钮固定在右上角（v0.11.1 起）。
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            // 点按设备名可设置本机别名；BLE 上报名不受影响。
                            Text(
                                DeviceAlias.displayName(deviceAlias, state.deviceName),
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier
                                    .clickable(onClickLabel = strings.getString(R.string.ui_rename)) { showRename = true }
                                    .testTag("device-name"),
                            )
                            when (state.toyControl) {
                                ToyControl.RUNNING -> Text(strings.getString(R.string.ui_playing), color = MaterialTheme.colorScheme.secondary)
                                ToyControl.PAUSED -> Text(strings.getString(R.string.ui_paused), color = MaterialTheme.colorScheme.secondary)
                                ToyControl.IDLE -> Unit
                            }
                        }
                        Box(
                            Modifier
                                .size(44.dp)
                                .background(Color(0xFFB3261E), CircleShape)
                                .clickable(onClick = onStop)
                                .testTag("toy-pause-toggle"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = when (state.toyControl) {
                                    ToyControl.RUNNING -> Icons.Filled.Pause
                                    ToyControl.PAUSED -> Icons.Filled.PlayArrow
                                    ToyControl.IDLE -> Icons.Filled.Stop
                                },
                                contentDescription = when (state.toyControl) {
                                    ToyControl.RUNNING -> strings.getString(R.string.ui_pause_all)
                                    ToyControl.PAUSED -> strings.getString(R.string.ui_resume)
                                    ToyControl.IDLE -> "STOP ALL"
                                },
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(strings.getString(R.string.ui_vibration), style = MaterialTheme.typography.titleLarge)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${(slider * 10).roundToInt()}", style = MaterialTheme.typography.displayMedium)
                        Text(strings.getString(R.string.ui_vib_max), modifier = Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.secondary)
                    }
                    Slider(
                        value = slider,
                        onValueChange = { dragging = true; slider = it },
                        onValueChangeFinished = { dragging = false; onVibrate(slider.toDouble()) },
                        steps = 9,
                    )
                    val level = (slider * 10).roundToInt()
                    vibDescriptions[level]?.let { desc ->
                        Text(
                            strings.getString(R.string.ui_level_info, level, strings.getString(desc)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onScan) { Text(strings.getString(R.string.ui_scan_again)) }
                        TextButton(onClick = {
                            slider = 0f
                            onVibrate(0.0)
                        }) { Text(strings.getString(R.string.ui_stop)) }
                    }
                }
            }

            SuctionCard(
                panel = suctionPanel,
                selectedToy = selectedToy,
                mode = suctionMode,
                level = suctionLevel,
                onPanelChange = { suctionPanel = it },
                onToyPreset = { preset ->
                    suctionMode = preset.mode
                    suctionLevel = preset.level.toFloat()
                    onSuction(preset.level / 5.0, preset.mode)
                },
                onModeChange = { suctionMode = it },
                onLevelChange = { suctionDragging = true; suctionLevel = it },
                onLevelChangeFinished = {
                    // A tap updates and commits in the same frame; read the live state here.
                    suctionDragging = false
                    val level = suctionLevel.roundToInt().coerceIn(0, 5)
                    onSuction(level / 5.0, suctionMode)
                },
                onSuction = { value, mode -> suctionDragging = false; onSuction(value, mode) },
                onStopSuction = {
                    suctionDragging = false
                    suctionLevel = 0f
                    onSuction(0.0, suctionMode)
                },
            )

            if (devMode) {
                ProtocolDebugCard(lastMessage = state.lastMessage, onSendRaw = onRawFrame)
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (showRename) {
        var aliasInput by remember { mutableStateOf(deviceAlias.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text(strings.getString(R.string.ui_rename)) },
            text = {
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = { if (DeviceAlias.length(it) <= DeviceAlias.MAX_LENGTH) aliasInput = it },
                    singleLine = true,
                    placeholder = { Text(state.deviceName ?: DeviceAlias.DEFAULT_NAME) },
                    supportingText = {
                        Text("${strings.getString(R.string.ui_default_name)} · ${DeviceAlias.length(aliasInput)}/${DeviceAlias.MAX_LENGTH}")
                    },
                    modifier = Modifier.fillMaxWidth().testTag("device-alias-input"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenameDevice(DeviceAlias.normalize(aliasInput))
                    showRename = false
                }) { Text(strings.getString(R.string.ui_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) { Text(strings.getString(R.string.ui_cancel)) }
            },
        )
    }
}

@Composable
private fun StatusCard(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, status: String, subtitle: String? = null) {
    val strings = LocalContext.current
    Surface(
        modifier = modifier.fillMaxHeight().frostedBackground(),
        shape = PageStyle.cardShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = LocalBubbleAlpha.current),
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.padding(PageStyle.cardPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(10.dp).background(
                        color = when {
                            status.contains("已连接") -> Color(0xFF2E7D32)
                            status.contains("扫描") || status.contains("连接") || status.contains("发现服务") -> Color(0xFF2E6FB5)
                            else -> Color(0xFF9E9E9E)
                        },
                        shape = CircleShape,
                    )
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    strings.statusText(status),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (subtitle != null) {
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SuctionCard(
    panel: SuctionPanel,
    selectedToy: Int,
    mode: Int,
    level: Float,
    onPanelChange: (SuctionPanel) -> Unit,
    onToyPreset: (ToyPreset) -> Unit,
    onModeChange: (Int) -> Unit,
    onLevelChange: (Float) -> Unit,
    onLevelChangeFinished: () -> Unit,
    onSuction: (Double, Int) -> Unit,
    onStopSuction: () -> Unit,
) {
    val strings = LocalContext.current
    Surface(modifier = Modifier.frostedBackground(), shape = PageStyle.cardShape, color = MaterialTheme.colorScheme.surface.copy(alpha = LocalBubbleAlpha.current), tonalElevation = 1.dp) {
        Column(Modifier.padding(PageStyle.cardPadding), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.getString(R.string.ui_suction), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TabRow(
                    selectedTabIndex = panel.ordinal,
                    modifier = Modifier.width(180.dp),
                    containerColor = Color.Transparent,
                ) {
                    Tab(
                        selected = panel == SuctionPanel.TOY,
                        onClick = { onPanelChange(SuctionPanel.TOY) },
                        text = { Text(strings.getString(R.string.ui_presets)) },
                    )
                    Tab(
                        selected = panel == SuctionPanel.FREE,
                        onClick = { onPanelChange(SuctionPanel.FREE) },
                        text = { Text(strings.getString(R.string.ui_manual)) },
                    )
                }
            }

            if (panel == SuctionPanel.TOY) {
                // Restore v0.11.1's three-column, two-row preset grid.
                toyPresets.chunked(3).forEachIndexed { rowIndex, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEachIndexed { columnIndex, preset ->
                            val index = rowIndex * 3 + columnIndex
                            ElevatedButton(
                                onClick = { onToyPreset(preset) },
                                modifier = Modifier.weight(1f).heightIn(min = 72.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                colors = if (selectedToy == index) ButtonDefaults.elevatedButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ) else ButtonDefaults.elevatedButtonColors(),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        preset.label,
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                    )
                                    Text(
                                        strings.getString(preset.detail),
                                        style = MaterialTheme.typography.labelSmall,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        softWrap = true,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onStopSuction) { Text(strings.getString(R.string.ui_stop)) }
                }
            } else {
                // 自由组合模式：流体双轨分段控件 (Fluid Segmented Dual-Track)
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(strings.getString(R.string.ui_mode), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        suctionModes.chunked(3).forEach { row ->
                            val selectedIndex = row.indexOfFirst { it.first == mode }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp),
                                shape = RoundedCornerShape(21.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            ) {
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(3.dp),
                                ) {
                                    val itemWidth = maxWidth / 3

                                    if (selectedIndex != -1) {
                                        val pillOffset by animateDpAsState(
                                            targetValue = itemWidth * selectedIndex,
                                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                            label = "suction-mode-pill",
                                        )
                                        Box(
                                            modifier = Modifier
                                                .offset(x = pillOffset)
                                                .width(itemWidth)
                                                .fillMaxHeight()
                                                .shadow(1.dp, RoundedCornerShape(18.dp))
                                                .background(
                                                    color = MaterialTheme.colorScheme.surface,
                                                    shape = RoundedCornerShape(18.dp),
                                                ),
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        row.forEach { (value, label) ->
                                            val selected = mode == value
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(18.dp))
                                                    .clickable(
                                                        interactionSource = remember { MutableInteractionSource() },
                                                        indication = null,
                                                        onClick = {
                                                            onModeChange(value)
                                                            val lvl = level.roundToInt()
                                                            if (lvl > 0) {
                                                                onSuction(lvl / 5.0, value)
                                                            }
                                                        },
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = strings.getString(label),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (selected) MaterialTheme.colorScheme.primary
                                                           else MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${level.roundToInt()}", style = MaterialTheme.typography.displaySmall)
                        Text(strings.getString(R.string.ui_suck_max), modifier = Modifier.padding(bottom = 6.dp), color = MaterialTheme.colorScheme.secondary)
                    }
                    Slider(
                        value = level,
                        onValueChange = onLevelChange,
                        valueRange = 0f..5f,
                        steps = 4,
                        onValueChangeFinished = onLevelChangeFinished,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ProtocolDebugCard(lastMessage: String, onSendRaw: (String) -> Unit) {
    val strings = LocalContext.current
    var rawInput by remember { mutableStateOf("") }
    var sentConfirm by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.frostedBackground(),
        shape = PageStyle.cardShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = LocalBubbleAlpha.current),
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.padding(PageStyle.cardPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(strings.getString(R.string.ui_debug), style = MaterialTheme.typography.titleMedium)
            Text(
                "原始帧下发（大写 HEX，以 55AA 开头，必须为 8/9/10 字节）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
            OutlinedTextField(
                value = rawInput,
                onValueChange = {
                    rawInput = it
                    sentConfirm = false
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("自定义 HEX 指令") },
                placeholder = { Text("55AA...") },
                singleLine = true,
                isError = rawInput.isNotBlank() && !isValidHex(rawInput),
                supportingText = {
                    if (rawInput.isNotBlank() && !isValidHex(rawInput)) {
                        Text("格式错误：需为 8/9/10 字节偶数位 HEX，如 55AA04010000005F")
                    } else if (sentConfirm) {
                        Text("已发送：$lastMessage", color = MaterialTheme.colorScheme.primary)
                    }
                }
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = {
                        val hex = rawInput.trim().replace(" ", "").uppercase()
                        if (isValidHex(hex)) {
                            onSendRaw(hex)
                            sentConfirm = true
                        }
                    },
                    enabled = isValidHex(rawInput),
                ) {
                    Text("发送")
                }
            }
        }
    }
}

private fun isValidHex(input: String): Boolean {
    val clean = input.trim().replace(" ", "").uppercase()
    if (!clean.startsWith("55AA")) return false
    if (clean.length % 2 != 0) return false
    val byteCount = clean.length / 2
    if (byteCount !in 8..10) return false
    return clean.all { it in '0'..'9' || it in 'A'..'F' }
}
