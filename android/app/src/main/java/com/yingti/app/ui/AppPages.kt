package com.yingti.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Waves
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yingti.app.AppScreen

@Composable
fun AppNavigation(screen: AppScreen, onScreen: (AppScreen) -> Unit, content: @Composable () -> Unit) {
    // Sub-pages of 设置 go back to 设置; every other tab goes back to 玩具.
    BackHandler(screen != AppScreen.DASHBOARD) { onScreen(screen.parentTab.takeIf { it != screen } ?: AppScreen.DASHBOARD) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                val tabs = listOf(
                    Triple(AppScreen.DASHBOARD, "玩具", Icons.Outlined.Bluetooth),
                    Triple(AppScreen.PATTERNS, "波形库", Icons.Outlined.Waves),
                    Triple(AppScreen.LOGS, "日志", Icons.Outlined.History),
                    Triple(AppScreen.SETTINGS, "设置", Icons.Outlined.Settings),
                )
                tabs.forEach { (target, label, icon) ->
                    NavigationBarItem(
                        selected = screen.parentTab == target,
                        onClick = { onScreen(target) },
                        icon = { Icon(icon, null) },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { padding -> Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) { content() } }
}

@Composable
fun PatternLibraryPlaceholder(onSettings: () -> Unit) {
    TabPage("波形库") {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(PageStyle.gap),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("先连接你的服务器", style = MaterialTheme.typography.titleLarge)
            Text(
                "波形库需要与你的云端服务器同步。请先到设置填写服务器地址与凭证，保存后即可查看云端波形库并重放。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onSettings) { Text("打开设置") }
        }
    }
}

internal enum class SettingsGroup(val label: String) {
    LOGIN("登录认证"),
    APPEARANCE("外观与悬浮球"),
    DATA("数据管理"),
    DEVELOPER("开发者选项"),
    ABOUT("关于"),
    DESTRUCTIVE("破坏性操作"),
}

@Composable
private fun SettingsEntry(title: String, destructive: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = PageStyle.cardShape,
        color = scheme.surface.copy(alpha = LocalBubbleAlpha.current),
        contentColor = if (destructive) scheme.error else scheme.onSurface,
        tonalElevation = 1.dp,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(PageStyle.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
internal fun SettingsPages(
    devMode: Boolean,
    configured: Boolean,
    lastMessage: String,
    onRaw: (String) -> Unit,
    onLogout: () -> Unit,
    showAdmin: Boolean = false,
    onAdmin: () -> Unit = {},
    onOpenAiAccess: () -> Unit = {},
    settings: @Composable (SettingsGroup) -> Unit,
) {
    var debug by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(devMode) { if (!devMode) debug = false }
    var expanded by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<SettingsGroup?>(null) }
    val menuScroll = rememberScrollState()
    val group = selected
    BackHandler((debug && devMode) || group != null) {
        if (debug) debug = false else selected = null
    }
    if (debug && devMode) {
        TabPage("协议调试", actions = { HeaderAction("返回设置") { debug = false } }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                ProtocolDebugCard(lastMessage, onRaw)
            }
        }
    } else if (group != null) {
        TabPage(group.label, actions = { HeaderAction("返回设置") { selected = null } }) {
            settings(group)
        }
    } else {
        TabPage("设置", actions = {
            if (showAdmin || devMode || configured) {
                Box {
                    HeaderAction("更多") { expanded = true }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        if (showAdmin) DropdownMenuItem(
                            text = { Text("管理") }, onClick = { expanded = false; onAdmin() },
                        )
                        if (devMode) DropdownMenuItem(
                            text = { Text("协议调试") }, onClick = { expanded = false; debug = true },
                        )
                        if (configured) DropdownMenuItem(
                            text = { Text("退出连接") }, onClick = { expanded = false; onLogout() },
                        )
                    }
                }
            }
        }) {
            Column(
                Modifier.fillMaxSize().verticalScroll(menuScroll),
                verticalArrangement = Arrangement.spacedBy(PageStyle.gap),
            ) {
                SettingsGroup.entries.forEach { entry ->
                    SettingsEntry(entry.label, destructive = entry == SettingsGroup.DESTRUCTIVE) {
                        selected = entry
                    }
                    if (entry == SettingsGroup.LOGIN && configured) {
                        SettingsEntry("AI 接入", onClick = onOpenAiAccess)
                    }
                }
            }
        }
    }
}
