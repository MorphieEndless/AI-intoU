package com.yingti.app.ui

import com.yingti.app.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yingti.app.auth.AccountApi
import com.yingti.app.auth.AiPlatform
import com.yingti.app.auth.ConnectionConfig
import com.yingti.app.auth.CreatedToken
import com.yingti.app.auth.TokenInfo
import com.yingti.app.auth.shortDate

/**
 * AI 接入: one agent token per AI client. A new token is shown exactly once,
 * together with everything the client needs (MCP URL, header, full JSON).
 *
 * [api] is null in TOKEN mode — managing tokens needs an account session.
 * [welcome] is set right after invite registration (onboarding step 3).
 */
@Composable
fun AiAccessScreen(
    api: AccountApi?,
    config: ConnectionConfig,
    phoneTokenId: String?,
    welcome: Boolean,
    onBack: () -> Unit,
    onCopy: (String, String) -> Unit,
    onHasAiAccess: () -> Unit,
) {
    val strings = LocalContext.current
    val actions = rememberAccountActions()
    var tokens by remember { mutableStateOf<List<TokenInfo>?>(null) }
    var created by remember { mutableStateOf<Pair<AiPlatform, CreatedToken>?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var revoking by remember { mutableStateOf<TokenInfo?>(null) }
    val mcpUrl = remember(config) { runCatching { config.mcpUrl }.getOrNull() }

    fun reload() {
        val account = api ?: return
        actions.run {
            val list = account.tokens()
            tokens = list
            if (list.any { it.kind == "agent" && it.isActive }) onHasAiAccess()
        }
    }
    LaunchedEffect(api) { reload() }

    if (api != null) SessionPasswordPrompt(actions, api)

    created?.let { (platform, token) ->
        CreatedTokenDialog(platform, token, config, onCopy) { created = null }
    }
    if (showCreate && api != null) {
        NewAiAccessDialog(
            busy = actions.busy,
            onDismiss = { showCreate = false },
            onCreate = { platform, name ->
                actions.run {
                    val result = api.createToken(name, "agent")
                    showCreate = false
                    created = platform to result
                    onHasAiAccess()
                    tokens = api.tokens()
                }
            },
        )
    }
    revoking?.let { token ->
        ConfirmDialog(
            title = strings.getString(R.string.ui_revoke_label, token.name.ifBlank { token.prefix }),
            message = if (token.kind == "agent") strings.getString(R.string.ui_revoke_ai)
            else strings.getString(R.string.ui_revoke_phone),
            confirmLabel = strings.getString(R.string.ui_revoke),
            onConfirm = { actions.run { api?.revokeToken(token.id); tokens = api?.tokens() } },
            onDismiss = { revoking = null },
        )
    }

    SubPage(
        title = strings.getString(R.string.ui_ai),
        onBack = onBack,
        onRefresh = if (api != null) ::reload else null,
        busy = actions.busy,
    ) {
        if (welcome) {
            NoticeBanner(strings.getString(R.string.ui_welcome))
        }
        ErrorBanner(actions.error)

        if (api == null) {
            NoticeBanner(strings.getString(R.string.ui_account_required))
            mcpUrl?.let { url ->
                SettingsSection(strings.getString(R.string.ui_mcp)) {
                    McpCopyFieldRow(label = "MCP URL", value = url, onCopy = { onCopy("MCP URL", url) })
                }
            }
            return@SubPage
        }

        SettingsSection(strings.getString(R.string.ui_how)) {
            Text(
                strings.getString(R.string.ui_one_each) +
                    strings.getString(R.string.ui_revoke_lost),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            YingtiPrimaryButton(
                onClick = { showCreate = true },
                modifier = Modifier.fillMaxWidth().testTag("ai-access-new"),
                enabled = !actions.busy,
            ) { Text(strings.getString(R.string.ui_create_ai)) }
            mcpUrl?.let { url ->
                McpCopyFieldRow(label = "MCP URL", value = url, onCopy = { onCopy("MCP URL", url) })
            }
        }

        val list = tokens
        val agents = list.orEmpty().filter { it.kind == "agent" && it.isActive }
        val phones = list.orEmpty().filter { it.kind == "phone" && it.isActive }

        SettingsSection(strings.getString(R.string.ui_clients)) {
            when {
                list == null && actions.busy -> Text(strings.getString(R.string.ui_loading), style = MaterialTheme.typography.bodySmall)
                list == null -> Text(strings.getString(R.string.ui_refresh_hint), style = MaterialTheme.typography.bodySmall)
                agents.isEmpty() -> Text(
                    strings.getString(R.string.ui_no_ai),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> agents.forEach { token -> TokenRow(token, local = false, onRevoke = { revoking = token }) }
            }
        }

        if (phones.isNotEmpty()) {
            SettingsSection(strings.getString(R.string.ui_phone)) {
                // This phone's own token is not revocable here: 退出连接 does that cleanly.
                phones.forEach { token ->
                    val local = token.id == phoneTokenId
                    TokenRow(token, local = local, onRevoke = if (local) null else ({ revoking = token }))
                }
            }
        }
    }
}

@Composable
private fun TokenRow(token: TokenInfo, local: Boolean, onRevoke: (() -> Unit)?) {
    val strings = LocalContext.current
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        token.name.ifBlank { strings.getString(R.string.ui_unnamed) },
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (local) StatusPill(strings.getString(R.string.ui_local), emphasized = true)
                }
                Text(
                    "${token.prefix}…",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    buildString {
                        append(strings.getString(R.string.ui_created, shortDate(token.createdAt)))
                        append(" · ")
                        append(token.lastUsedAt?.let { strings.getString(R.string.ui_last_used, shortDate(it)) } ?: strings.getString(R.string.ui_unused))
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onRevoke != null) TextButton(onClick = onRevoke) { Text(strings.getString(R.string.ui_revoke), color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun NewAiAccessDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreate: (AiPlatform, String) -> Unit,
) {
    val strings = LocalContext.current
    var platform by remember { mutableStateOf(AiPlatform.RIKKAHUB) }
    var name by remember { mutableStateOf(AiPlatform.RIKKAHUB.defaultName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.getString(R.string.ui_create_ai)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(strings.getString(R.string.ui_which_client), style = MaterialTheme.typography.labelLarge)
                // Two rows of two: chips stay readable on narrow phones.
                AiPlatform.entries.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { option ->
                            FilterChip(
                                selected = platform == option,
                                onClick = {
                                    // Keep a name the person typed; follow the preset otherwise.
                                    if (name.isBlank() || AiPlatform.entries.any { it.defaultName == name }) name = option.defaultName
                                    platform = option
                                },
                                label = { Text(option.label) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(64) },
                    modifier = Modifier.fillMaxWidth().testTag("ai-access-name"),
                    label = { Text(strings.getString(R.string.ui_name)) },
                    placeholder = { Text(strings.getString(R.string.ui_example_client)) },
                    singleLine = true,
                    supportingText = { Text(strings.getString(R.string.ui_identify)) },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(platform, name.trim()) },
                enabled = !busy && name.isNotBlank(),
                modifier = Modifier.testTag("ai-access-create"),
            ) { Text(strings.getString(R.string.ui_generate)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(strings.getString(R.string.ui_cancel)) } },
    )
}

@Composable
private fun CreatedTokenDialog(
    platform: AiPlatform,
    created: CreatedToken,
    config: ConnectionConfig,
    onCopy: (String, String) -> Unit,
    onDone: () -> Unit,
) {
    val strings = LocalContext.current
    val json = remember(created.token) { runCatching { platform.configJson(config, created.token) }.getOrNull() }
    val url = remember(config) { runCatching { config.mcpUrl }.getOrNull() }
    val header = "Bearer ${created.token}"
    AlertDialog(
        // Only the explicit button closes it: the token can't be shown again.
        onDismissRequest = {},
        title = { Text(strings.getString(R.string.ui_new_token, created.info.name)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Text(
                        strings.getString(R.string.ui_token_once),
                        Modifier.fillMaxWidth().padding(12.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(platform.hint, style = MaterialTheme.typography.bodySmall)
                if (json != null) {
                    YingtiPrimaryButton(
                        onClick = { onCopy(platform.label, json) },
                        modifier = Modifier.fillMaxWidth().testTag("ai-access-copy-json"),
                    ) { Text(strings.getString(R.string.ui_copy_json)) }
                }
                url?.let { McpCopyFieldRow(label = "MCP URL", value = it, onCopy = { onCopy("MCP URL", it) }) }
                McpCopyFieldRow(label = "Authorization", value = header, onCopy = { onCopy("Authorization", header) })
                if (json != null) {
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                        Text(
                            json,
                            Modifier.fillMaxWidth().heightIn(max = 160.dp)
                                .verticalScroll(rememberScrollState()).padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDone, modifier = Modifier.testTag("ai-access-done")) { Text(strings.getString(R.string.ui_copied)) }
        },
    )
}
