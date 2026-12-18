package com.yingti.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
        bottomBar = { FloatingNavigation(screen.parentTab, onScreen) },
    ) { padding -> Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) { content() } }
}

private val mainTabs = listOf(
    Triple(AppScreen.DASHBOARD, "玩具", Icons.Outlined.Bluetooth),
    Triple(AppScreen.PATTERNS, "波形库", Icons.Outlined.Waves),
    Triple(AppScreen.LOGS, "日志", Icons.Outlined.History),
    Triple(AppScreen.SETTINGS, "设置", Icons.Outlined.Settings),
)

@Composable
private fun FloatingNavigation(current: AppScreen, onScreen: (AppScreen) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    val lightWallpaper = LocalLightWallpaper.current
    val selectedFill = if (lightWallpaper) colors.primary else colors.primaryContainer
    val selectedInk = if (lightWallpaper) colors.onPrimary else colors.onPrimaryContainer
    val opacity = when {
        lightWallpaper -> .80f
        LocalFrost.current != null -> .78f
        else -> .94f
    }
    // Scaffold 为整个底栏（含留白和系统手势区）预留高度，列表末项仍然可以完整显示。
    Surface(
        modifier = Modifier
            .windowInsetsPadding(NavigationBarDefaults.windowInsets)
            .padding(horizontal = PageStyle.margin)
            .padding(top = 8.dp, bottom = 8.dp)
            .fillMaxWidth()
            .testTag("floating-navigation")
            .shadow(3.dp, shape, clip = false)
            .wallpaperBlur(shape),
        shape = shape,
        color = colors.surfaceContainer.copy(alpha = opacity),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .35f)),
    ) {
        Row(
            Modifier.selectableGroup().padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            mainTabs.forEach { (target, label, icon) ->
                val selected = current == target
                val emphasis by animateFloatAsState(
                    if (selected) 1f else 0f, animationSpec = tween(160), label = "tab highlight",
                )
                val ink = if (selected) selectedInk else colors.onSurfaceVariant
                Column(
                    modifier = Modifier.weight(1f)
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(selectedFill.copy(alpha = emphasis))
                        .selectable(selected, role = Role.Tab, onClick = { onScreen(target) })
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(24.dp))
                    Text(
                        label, color = ink, style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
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

@Composable
fun SettingsPages(
    devMode: Boolean,
    configured: Boolean,
    lastMessage: String,
    onRaw: (String) -> Unit,
    onLogout: () -> Unit,
    showAdmin: Boolean = false,
    onAdmin: () -> Unit = {},
    settings: @Composable () -> Unit,
) {
    var debug by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(devMode) { if (!devMode) debug = false }
    var expanded by remember { mutableStateOf(false) }
    BackHandler(debug && devMode) { debug = false }
    if (debug && devMode) {
        TabPage("协议调试", actions = { HeaderAction("返回设置") { debug = false } }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                ProtocolDebugCard(lastMessage, onRaw)
            }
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
        }) { settings() }
    }
}
