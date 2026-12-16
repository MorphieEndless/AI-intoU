package com.yingti.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.yingti.app.BuildConfig
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yingti.app.auth.AuthMode
import com.yingti.app.auth.ConnectionConfig
import com.yingti.app.update.UpdateSources
import kotlinx.coroutines.launch

/** 破坏性操作确认：要求手动输入的 Token 末尾位数（完整 Token 过长，逐字手打不现实）。 */
private const val CONFIRM_TAIL_LENGTH = 20

/** 未配置 Token 时（如仅测蓝牙）退化为固定确认短语。 */
private const val FALLBACK_CONFIRM_PHRASE = "CONFIRM-DELETE-LOCAL-HISTORY"

@Composable
internal fun ConnectionSettingsScreen(
    initialConfig: ConnectionConfig,
    initialPassword: String = "",
    loading: Boolean,
    status: String?,
    error: String?,
    canCancel: Boolean,
    darkTheme: Boolean,
    paletteKey: String,
    devMode: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onPaletteChange: (String) -> Unit,
    onDevModeChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onSave: (ConnectionConfig, String, Boolean) -> Unit,
    onCopy: (String, String) -> Unit,
    onClearHistory: () -> Unit = {},
    onRegister: (ConnectionConfig, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onOpenAiAccess: () -> Unit = {},
    onCheckUpdate: () -> Unit = {},
    background: PageBackground? = null,
    experiments: Boolean = false,
    onExperimentsChange: (Boolean) -> Unit = {},
    recording: Boolean = true,
    onRecordingChange: (Boolean) -> Unit = {},
    onReplayOnboarding: () -> Unit = {},
    configured: Boolean = false,
    overlayEnabled: Boolean = true,
    overlayPermitted: Boolean = true,
    onOverlayChange: (Boolean) -> Unit = {},
    onRequestOverlayPermission: () -> Unit = {},
    onboarding: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    fun openProjectPage(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "没有可打开网页的浏览器，请安装浏览器后重试", Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, "系统阻止打开网页，请检查浏览器设置", Toast.LENGTH_LONG).show()
        }
    }
    var server by remember(initialConfig.serverBaseUrl) { mutableStateOf(initialConfig.serverBaseUrl) }
    var authMode by remember(initialConfig.authMode) { mutableStateOf(initialConfig.authMode) }
    var token by remember(initialConfig.token) { mutableStateOf(initialConfig.token) }
    var username by remember(initialConfig.username) { mutableStateOf(initialConfig.username) }
    var password by remember(initialPassword) { mutableStateOf(initialPassword) }
    var rememberPassword by remember { mutableStateOf(initialPassword.isNotEmpty()) }
    var showSecret by remember { mutableStateOf(false) }
    var showJsonPreview by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var clearConfirmInput by remember { mutableStateOf("") }
    var showFullAuth by remember { mutableStateOf(false) }
    var pasteBlocked by remember { mutableStateOf(false) }
    var registering by remember { mutableStateOf(false) }
    var inviteCode by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }

    val draft = ConnectionConfig(
        serverBaseUrl = server,
        authMode = authMode,
        token = token,
        username = username,
        mcpPath = initialConfig.mcpPath,
        relayPath = initialConfig.relayPath,
    )
    val endpoints = remember(server, initialConfig.mcpPath, initialConfig.relayPath) {
        runCatching { draft.mcpUrl to draft.websocketUrl }.getOrNull()
    }
    val isHttp = runCatching { draft.usesCleartext }.getOrDefault(server.trim().startsWith("http://", true))
    val formReady = server.isNotBlank() && when (authMode) {
        AuthMode.TOKEN -> token.isNotBlank()
        AuthMode.ACCOUNT -> username.isNotBlank() && password.isNotBlank()
    }

    // v0.14：破坏性操作确认由「手动输入完整 Token」改为「手动输入末尾 20 位」。
    // 账户模式下 Token 是近 200 位的 JWT，逐字手打不现实；末尾 20 位足以拦住误触。
    val requiredConfirmText = token.trim().takeLast(CONFIRM_TAIL_LENGTH).ifBlank { FALLBACK_CONFIRM_PHRASE }
    val isConfirmMatched = clearConfirmInput.trim() == requiredConfirmText

    val noPasteToolbar = remember {
        object : TextToolbar {
            override val status: TextToolbarStatus
                get() = TextToolbarStatus.Hidden
            override fun hide() {}
            override fun showMenu(
                rect: Rect,
                onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?,
                selectAll: (() -> Unit)?,
            ) {}
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = {
                showClearDialog = false
                pasteBlocked = false
            },
            title = { Text("确认清除全部本机记录？", color = MaterialTheme.colorScheme.error) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "将永久抹除本机保存的全部操作日志、使用频率及波形播放统计，不可恢复。云端波形与硬件不受影响。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "为防止误触破坏，请在下方手动输入当前 Token 的末尾 $CONFIRM_TAIL_LENGTH 位以确认（不可粘贴）：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (token.trim().isNotBlank())
                                    "当前 Token 末尾 $CONFIRM_TAIL_LENGTH 位（完整 Token 共 ${token.trim().length} 位）"
                                else "确认短语",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Text(
                                text = requiredConfirmText,
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    CompositionLocalProvider(LocalTextToolbar provides noPasteToolbar) {
                        OutlinedTextField(
                            value = clearConfirmInput,
                            onValueChange = { newText ->
                                if (newText.length - clearConfirmInput.length > 1) {
                                    pasteBlocked = true
                                } else {
                                    pasteBlocked = false
                                    clearConfirmInput = newText
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("手动输入末尾 $CONFIRM_TAIL_LENGTH 位") },
                            placeholder = {
                                Text("不可粘贴，请手动输入", style = MaterialTheme.typography.bodySmall)
                            },
                            isError = pasteBlocked || (clearConfirmInput.isNotBlank() && !isConfirmMatched),
                            supportingText = {
                                when {
                                    pasteBlocked -> Text(
                                        "⚠️ 检测到粘贴操作，已拦截！请手动逐字输入。",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    clearConfirmInput.isNotBlank() && !isConfirmMatched -> Text(
                                        "末尾 $CONFIRM_TAIL_LENGTH 位不匹配，请核对上方字符",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    isConfirmMatched -> Text(
                                        "验证通过",
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onClearHistory()
                        showClearDialog = false
                        pasteBlocked = false
                    },
                    enabled = isConfirmMatched,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showClearDialog = false
                    pasteBlocked = false
                }) {
                    Text("取消")
                }
            },
        )
    }

    Scaffold(
        topBar = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp)) {
                if (canCancel) IconButton(onClick = onCancel) { Icon(Icons.Outlined.ArrowBack, "返回") }
                Column(Modifier.padding(start = if (canCancel) 4.dp else 12.dp)) {
                    Text("连接设置", style = MaterialTheme.typography.headlineSmall)
                }
            }
        },
    ) { padding ->
        // 引导卡在列顶；「新手引导重放」点击后回到顶部让它进入视野。
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(scroll)
                .padding(horizontal = PageStyle.margin, vertical = PageStyle.contentTop),
            verticalArrangement = Arrangement.spacedBy(PageStyle.gap),
        ) {
            onboarding?.invoke()

            SettingsSection("登录认证") {
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("服务器地址") },
                    placeholder = { Text("https://your-server.example.com") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (isHttp) {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                        Text(
                            "HTTP 不加密账号、Bearer Token 和控制命令，只建议在可信局域网或 VPN 内使用。",
                            Modifier.fillMaxWidth().padding(14.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Text("认证方式", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = authMode == AuthMode.TOKEN,
                        onClick = { authMode = AuthMode.TOKEN },
                        label = { Text("手机 Token") },
                    )
                    FilterChip(
                        selected = authMode == AuthMode.ACCOUNT,
                        onClick = { authMode = AuthMode.ACCOUNT },
                        label = { Text("账号登录") },
                    )
                }
                if (authMode == AuthMode.TOKEN) {
                    SecretField(
                        value = token,
                        onValueChange = { token = it },
                        label = "手机 Token（aiu_phone_…）",
                        visible = showSecret,
                        onToggleVisibility = { showSecret = !showSecret },
                    )
                } else {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("用户名") },
                        leadingIcon = { Icon(Icons.Outlined.Person, null) },
                        singleLine = true,
                    )
                    SecretField(
                        value = password,
                        onValueChange = { password = it },
                        label = "密码",
                        visible = showSecret,
                        onToggleVisibility = { showSecret = !showSecret },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = rememberPassword, onCheckedChange = { rememberPassword = it })
                        Text("记住密码（加密存储，下次自动填充）", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (authMode == AuthMode.ACCOUNT) {
                    TextButton(onClick = { registering = !registering }, contentPadding = PaddingValues(0.dp)) {
                        Text(if (registering) "▾ 已有账号，直接登入" else "▸ 有邀请码？注册新账号")
                    }
                    if (registering) {
                        OutlinedTextField(
                            value = inviteCode,
                            onValueChange = { inviteCode = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("邀请码（XXXX-XXXX-XXXX）") },
                            singleLine = true,
                        )
                        SecretField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it },
                            label = "确认密码",
                            visible = showSecret,
                            onToggleVisibility = { showSecret = !showSecret },
                        )
                        if (confirmPassword.isNotEmpty() && confirmPassword != password) {
                            Text("两次输入的密码不一致", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                val registerMode = authMode == AuthMode.ACCOUNT && registering
                val registerReady = formReady && inviteCode.isNotBlank() && password.length >= 8 && confirmPassword == password
                // 登入：原「保存并启动」，位于记住密码下方，两种认证方式都从这里提交。
                YingtiPrimaryButton(
                    onClick = {
                        if (registerMode) onRegister(draft, inviteCode.trim(), password, rememberPassword)
                        else onSave(draft, password, rememberPassword)
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    enabled = !loading && (if (registerMode) registerReady else formReady),
                ) {
                    if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Text(if (registerMode) "注册并登入" else "登入")
                }
                if (registerMode && password.isNotEmpty() && password.length < 8) {
                    Text("密码至少 8 位", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                }
            }

            status?.let {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                    Text(it, Modifier.fillMaxWidth().padding(14.dp), color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            error?.let {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Text(it, Modifier.fillMaxWidth().padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }

            if (configured) {
                SettingsSection("AI 接入") {
                    Text(
                        "为 RikkaHub、Cherry Studio、Claude Desktop 等 AI 客户端生成专用 token，一键复制 MCP 配置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    YingtiPrimaryButton(onClick = onOpenAiAccess, modifier = Modifier.fillMaxWidth()) { Text("打开 AI 接入") }
                }
            }

            SettingsSection("外观与悬浮球") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("深色模式", style = MaterialTheme.typography.bodyLarge)
                    }
                    Switch(checked = darkTheme, onCheckedChange = onDarkThemeChange)
                }
                ThemePicker(darkTheme, paletteKey, onPaletteChange)
                if (background != null) {
                    HorizontalDivider()
                    Text("自定义背景图片", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "图片仅保存在本机，最大 40 MB。背景自动淡化以保持文字清晰。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { background.choose() }, enabled = !background.busy) {
                            Text(if (background.image == null) "选择图片" else "更换图片")
                        }
                        if (background.image != null) {
                            TextButton(onClick = { background.reset() }, enabled = !background.busy) {
                                Text("恢复默认")
                            }
                        }
                    }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("红色悬浮球（急停 / 继续）", style = MaterialTheme.typography.bodyLarge)
                    }
                    Switch(checked = overlayEnabled, onCheckedChange = onOverlayChange, modifier = Modifier.testTag("overlay-switch"))
                }
                if (overlayEnabled && !overlayPermitted) {
                    Text("需要授予“显示在其他应用上层”权限", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    TextButton(onClick = onRequestOverlayPermission) { Text("去开启") }
                }
            }

            SettingsSection("数据管理") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("记录日志", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "关闭后不再记录新操作，已有日志保留，使用频率仍会统计。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    Switch(
                        checked = recording,
                        onCheckedChange = onRecordingChange,
                        modifier = Modifier.testTag("log-recording-switch"),
                    )
                }
            }

            SettingsSection("开发者选项") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("协议调试入口", style = MaterialTheme.typography.bodyLarge)
                    }
                    Switch(checked = devMode, onCheckedChange = onDevModeChange)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("实验性功能", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "开启后可试用开发中的功能。本版暂无可试用项目。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = experiments,
                        onCheckedChange = onExperimentsChange,
                        modifier = Modifier.testTag("experiments-switch"),
                    )
                }
            }

            SettingsSection("关于") {
                Text(
                    "AI-intoU · 樱趣  ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(
                    onClick = onCheckUpdate,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("检查更新") }
                OutlinedButton(
                    onClick = {
                        onReplayOnboarding()
                        scope.launch { scroll.animateScrollTo(0) }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("replay-onboarding"),
                ) { Text("新手引导重放") }
                OutlinedButton(
                    onClick = { openProjectPage(UpdateSources.REPO_PAGE) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("作者信息") }
            }

            // 新增：破坏性操作卡片（微微标红以示警告）
            Surface(
                shape = PageStyle.cardShape,
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.22f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.40f)),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(PageStyle.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "破坏性操作",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        "清除本机记录的操作日志、使用频率及波形播放统计，此操作无法撤销。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            clearConfirmInput = ""
                            pasteBlocked = false
                            showClearDialog = true
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("清除本机记录")
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
internal fun McpCopyFieldRow(
    label: String,
    value: String,
    scrollable: Boolean = true,
    onClick: (() -> Unit)? = null,
    onCopy: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick)
                else Modifier
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.height(2.dp))
                Box(
                    modifier = if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier
                ) {
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        softWrap = false,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            IconButton(
                onClick = onCopy,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    Icons.Outlined.ContentCopy,
                    contentDescription = "复制 $label",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
internal fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = PageStyle.cardShape, tonalElevation = 1.dp) {
        Column(
            Modifier.fillMaxWidth().padding(PageStyle.cardPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
internal fun SecretField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisibility: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        leadingIcon = { Icon(Icons.Outlined.Lock, null) },
        trailingIcon = {
            IconButton(onClick = onToggleVisibility) {
                Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (visible) "隐藏" else "显示")
            }
        },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}
