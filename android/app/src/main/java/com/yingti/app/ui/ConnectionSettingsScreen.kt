package com.yingti.app.ui

import com.yingti.app.R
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
    darkTheme: Boolean,
    paletteKey: String,
    devMode: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onPaletteChange: (String) -> Unit,
    onDevModeChange: (Boolean) -> Unit,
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
    darkSystem: Boolean = false,
    onDarkSystemChange: (Boolean) -> Unit = {},
    onRecover: suspend (ConnectionConfig, String, String) -> Unit = { _, _, _ -> },
    onboarding: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val strings = context.resources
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
            title = { Text(strings.getString(R.string.ui_erase_confirm), color = MaterialTheme.colorScheme.error) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        strings.getString(R.string.ui_erase_body),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        strings.getString(R.string.ui_token_prompt, CONFIRM_TAIL_LENGTH),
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
                                    strings.getString(R.string.ui_token_tail, CONFIRM_TAIL_LENGTH, token.trim().length)
                                else strings.getString(R.string.ui_confirm_phrase),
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
                            label = { Text(strings.getString(R.string.ui_suffix, CONFIRM_TAIL_LENGTH)) },
                            placeholder = {
                                Text(strings.getString(R.string.ui_no_paste), style = MaterialTheme.typography.bodySmall)
                            },
                            isError = pasteBlocked || (clearConfirmInput.isNotBlank() && !isConfirmMatched),
                            supportingText = {
                                when {
                                    pasteBlocked -> Text(
                                        strings.getString(R.string.ui_paste_block),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    clearConfirmInput.isNotBlank() && !isConfirmMatched -> Text(
                                        strings.getString(R.string.ui_token_error, CONFIRM_TAIL_LENGTH),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    isConfirmMatched -> Text(
                                        strings.getString(R.string.ui_verified),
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
                    Text(strings.getString(R.string.ui_confirm_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showClearDialog = false
                    pasteBlocked = false
                }) {
                    Text(strings.getString(R.string.ui_cancel))
                }
            },
        )
    }

    // 引导卡在列顶；「新手引导重放」点击后回到顶部让它进入视野。
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(PageStyle.gap),
    ) {
        onboarding?.invoke()

        SettingsSection(strings.getString(R.string.ui_login_group)) {
            OutlinedTextField(
                value = server,
                onValueChange = { server = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(strings.getString(R.string.ui_server)) },
                placeholder = { Text("https://your-server.example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            if (isHttp) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Text(
                        strings.getString(R.string.ui_cleartext),
                        Modifier.fillMaxWidth().padding(14.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Text(strings.getString(R.string.ui_auth_method), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = authMode == AuthMode.TOKEN,
                    onClick = { authMode = AuthMode.TOKEN },
                    label = { Text(strings.getString(R.string.ui_phone_token)) },
                )
                FilterChip(
                    selected = authMode == AuthMode.ACCOUNT,
                    onClick = { authMode = AuthMode.ACCOUNT },
                    label = { Text(strings.getString(R.string.ui_account)) },
                )
            }
            if (authMode == AuthMode.TOKEN) {
                SecretField(
                    value = token,
                    onValueChange = { token = it },
                    label = strings.getString(R.string.ui_phone_field),
                    visible = showSecret,
                    onToggleVisibility = { showSecret = !showSecret },
                )
            } else {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.getString(R.string.ui_username)) },
                    leadingIcon = { Icon(Icons.Outlined.Person, null) },
                    singleLine = true,
                )
                SecretField(
                    value = password,
                    onValueChange = { password = it },
                    label = strings.getString(R.string.ui_password),
                    visible = showSecret,
                    onToggleVisibility = { showSecret = !showSecret },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rememberPassword, onCheckedChange = { rememberPassword = it })
                    Text(strings.getString(R.string.ui_remember_password), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (authMode == AuthMode.ACCOUNT) {
                if (!registering) RecoverPassword(draft, onRecover)
                TextButton(onClick = { registering = !registering }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (registering) strings.getString(R.string.ui_existing) else strings.getString(R.string.ui_register))
                }
                if (registering) {
                    OutlinedTextField(
                        value = inviteCode,
                        onValueChange = { inviteCode = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(strings.getString(R.string.ui_invite_field)) },
                        singleLine = true,
                    )
                    SecretField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it },
                        label = strings.getString(R.string.ui_repeat_password),
                        visible = showSecret,
                        onToggleVisibility = { showSecret = !showSecret },
                    )
                    if (confirmPassword.isNotEmpty() && confirmPassword != password) {
                        Text(strings.getString(R.string.ui_different), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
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
                else Text(if (registerMode) strings.getString(R.string.ui_signup) else strings.getString(R.string.ui_login))
            }
            if (registerMode && password.isNotEmpty() && password.length < 8) {
                Text(strings.getString(R.string.ui_minimum), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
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
            SettingsSection(strings.getString(R.string.ui_ai)) {
                Text(
                    strings.getString(R.string.ui_ai_info),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                YingtiPrimaryButton(onClick = onOpenAiAccess, modifier = Modifier.fillMaxWidth()) { Text(strings.getString(R.string.ui_ai_open)) }
            }
        }

        SettingsSection(strings.getString(R.string.ui_appearance)) {
            LanguagePicker(context)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.getString(R.string.ui_dark_system), Modifier.weight(1f))
                Switch(darkSystem, onDarkSystemChange)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(strings.getString(R.string.ui_dark), style = MaterialTheme.typography.bodyLarge)
                }
                Switch(checked = darkTheme, onCheckedChange = onDarkThemeChange, enabled = !darkSystem)
            }
            ThemePicker(darkTheme, paletteKey, onPaletteChange)
            if (background != null) {
                HorizontalDivider()
                Text(strings.getString(R.string.ui_background), style = MaterialTheme.typography.bodyLarge)
                BackgroundActions(background)
                if (background.image != null) {
                    TransparencySlider(strings.getString(R.string.ui_opacity), background.transparency) { background.transparency = it }
                }
                TransparencySlider(strings.getString(R.string.ui_bubbles), background.bubbleTransparency) { background.bubbleTransparency = it }
                if (background.image != null) GlassStrengthSlider(background)
            }
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(strings.getString(R.string.ui_floating), style = MaterialTheme.typography.bodyLarge)
                }
                Switch(checked = overlayEnabled, onCheckedChange = onOverlayChange, modifier = Modifier.testTag("overlay-switch"))
            }
            if (overlayEnabled && !overlayPermitted) {
                Text(strings.getString(R.string.ui_permission), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                TextButton(onClick = onRequestOverlayPermission) { Text(strings.getString(R.string.ui_enable_now)) }
            }
        }

        SettingsSection(strings.getString(R.string.ui_data)) {
            BackupPanel(initialConfig, configured)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(strings.getString(R.string.ui_record), style = MaterialTheme.typography.bodyLarge)
                }
                Switch(
                    checked = recording,
                    onCheckedChange = onRecordingChange,
                    modifier = Modifier.testTag("log-recording-switch"),
                )
            }
        }

        var stress by remember { mutableStateOf(false) }
        val taps = remember { TapCounter() }
        if (stress) StressPanel { stress = false }
        SettingsSection(strings.getString(R.string.ui_developer), Modifier.testTag("developer-heading").clickable {
            if (taps.hit(android.os.SystemClock.elapsedRealtime())) stress = true
        }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(strings.getString(R.string.ui_show_debug), style = MaterialTheme.typography.bodyLarge)
                }
                Switch(checked = devMode, onCheckedChange = onDevModeChange)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(strings.getString(R.string.ui_experiments), style = MaterialTheme.typography.bodyLarge)
                }
                Switch(
                    checked = experiments,
                    onCheckedChange = onExperimentsChange,
                    modifier = Modifier.testTag("experiments-switch"),
                )
            }
        }

        SettingsSection(strings.getString(R.string.ui_about)) {
            Text(
                "AI-intoU 樱趣  ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(
                onClick = onCheckUpdate,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(strings.getString(R.string.ui_check_update)) }
            OutlinedButton(
                onClick = {
                    onReplayOnboarding()
                    scope.launch { scroll.animateScrollTo(0) }
                },
                modifier = Modifier.fillMaxWidth().testTag("replay-onboarding"),
            ) { Text(strings.getString(R.string.ui_tutorial)) }
            OutlinedButton(
                onClick = { openProjectPage(UpdateSources.REPO_PAGE) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(strings.getString(R.string.ui_author)) }
        }

        // 新增：破坏性操作卡片（微微标红以示警告）
        Surface(
            modifier = Modifier.frostedBackground(),
            shape = PageStyle.cardShape,
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.22f * LocalBubbleAlpha.current),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.40f)),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(PageStyle.cardPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    strings.getString(R.string.ui_destructive),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    strings.getString(R.string.ui_erase_hint),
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
                    Text(strings.getString(R.string.ui_erase))
                }
            }
        }

        Spacer(Modifier.height(24.dp))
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
    val strings = LocalContext.current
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
                    contentDescription = strings.getString(R.string.ui_copy, label),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
internal fun GlassStrengthSlider(background: PageBackground) {
    val strings = LocalContext.current
    TransparencySlider(strings.getString(R.string.ui_frost), background.glassStrength, background::changeGlassStrength)
}

@Composable
internal fun SettingsSection(title: String, heading: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.frostedBackground(), shape = PageStyle.cardShape, color = MaterialTheme.colorScheme.surface.copy(alpha = LocalBubbleAlpha.current), tonalElevation = 1.dp) {
        Column(
            Modifier.fillMaxWidth().padding(PageStyle.cardPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, heading, style = MaterialTheme.typography.titleMedium)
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
    val strings = LocalContext.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        leadingIcon = { Icon(Icons.Outlined.Lock, null) },
        trailingIcon = {
            IconButton(onClick = onToggleVisibility) {
                Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (visible) strings.getString(R.string.ui_hidden) else strings.getString(R.string.ui_show))
            }
        },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}
