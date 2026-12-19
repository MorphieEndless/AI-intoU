package com.yingti.app.ui

import com.yingti.app.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yingti.app.auth.AccountApi
import com.yingti.app.auth.CreatedInvite
import com.yingti.app.auth.InviteInfo
import com.yingti.app.auth.UserInfo
import com.yingti.app.auth.shortDate

/** Same limits the server enforces (app/domain/invites.py, identity.py). */
internal object AdminLimits {
    const val MAX_USES = 50
    const val MAX_DAYS = 90
    const val MAX_NOTE = 80
    const val MIN_PASSWORD = 8

    /** Parsed and range-checked, or null if the field is invalid. */
    fun uses(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf { it in 1..MAX_USES }
    fun days(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf { it in 1..MAX_DAYS }

    /** What to send a friend: server address + code, ready to paste into a chat. */
    fun inviteMessage(server: String, code: String): String =
        "樱趣 App 邀请码：$code\n服务器地址：$server\n在 App 设置页选「账号登录」→「有邀请码？注册新账号」。邀请码只能使用一次。"
}

private fun inviteStateLabel(state: String) = when (state) {
    "active" -> "可用"
    "used_up" -> "已用完"
    "expired" -> "已过期"
    "revoked" -> "已撤销"
    else -> state
}

/**
 * Owner-only management (shown to owner accounts; independent of 开发者模式):
 * invite codes and accounts. Server-side every call re-checks that the
 * session belongs to an active owner.
 */
@Composable
fun AdminScreen(
    api: AccountApi,
    serverUrl: String,
    onBack: () -> Unit,
    onCopy: (String, String) -> Unit,
) {
    val strings = LocalContext.current
    val actions = rememberAccountActions()
    var invites by remember { mutableStateOf<List<InviteInfo>?>(null) }
    var users by remember { mutableStateOf<List<UserInfo>?>(null) }
    var created by remember { mutableStateOf<CreatedInvite?>(null) }
    var revokingInvite by remember { mutableStateOf<InviteInfo?>(null) }
    var togglingUser by remember { mutableStateOf<UserInfo?>(null) }
    var resettingUser by remember { mutableStateOf<UserInfo?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun reload() = actions.run {
        invites = api.invites()
        users = api.users()
    }
    LaunchedEffect(api) { reload() }

    SessionPasswordPrompt(actions, api)

    created?.let { invite ->
        val message = AdminLimits.inviteMessage(serverUrl, invite.code)
        AlertDialog(
            onDismissRequest = {},
            title = { Text(strings.getString(R.string.ui_invited)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(strings.getString(R.string.ui_invite_once), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                    OneTimeValue(invite.code, "admin-invite-code")
                    Text(
                        "${strings.getString(R.string.ui_uses)} · ${invite.info.maxUses}" + (invite.info.expiresAt?.let { " · ${shortDate(it)}" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    YingtiPrimaryButton(
                        onClick = { onCopy(strings.getString(R.string.ui_invite), message) },
                        modifier = Modifier.fillMaxWidth().testTag("admin-copy-invite-message"),
                    ) { Text(strings.getString(R.string.ui_invite_copy)) }
                    OutlinedButton(onClick = { onCopy(strings.getString(R.string.ui_invite), invite.code) }, modifier = Modifier.fillMaxWidth()) {
                        Text(strings.getString(R.string.ui_code_copy))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { created = null }) { Text(strings.getString(R.string.ui_done)) } },
        )
    }
    revokingInvite?.let { invite ->
        ConfirmDialog(
            title = strings.getString(R.string.ui_revoke_label, invite.prefix + "…"),
            message = strings.getString(R.string.ui_revoke_invite),
            confirmLabel = strings.getString(R.string.ui_revoke),
            onConfirm = { actions.run { api.revokeInvite(invite.id); invites = api.invites() } },
            onDismiss = { revokingInvite = null },
        )
    }
    togglingUser?.let { user ->
        val disabling = user.isActive
        ConfirmDialog(
            title = if (disabling) strings.getString(R.string.ui_disable_name, user.username) else strings.getString(R.string.ui_enable_name, user.username),
            message = if (disabling) strings.getString(R.string.ui_disable_message)
            else strings.getString(R.string.ui_enable_message),
            confirmLabel = if (disabling) strings.getString(R.string.ui_disable) else strings.getString(R.string.ui_enable),
            destructive = disabling,
            onConfirm = {
                actions.run {
                    api.setUserActive(user.id, !disabling)
                    users = api.users()
                    notice = if (disabling) strings.getString(R.string.ui_disabled) + " · " + user.username else strings.getString(R.string.ui_enable) + " · " + user.username
                }
            },
            onDismiss = { togglingUser = null },
        )
    }
    var issued by remember { mutableStateOf<String?>(null) }
    resettingUser?.let { user ->
        ConfirmDialog(
            title = strings.getString(R.string.ui_issue_title),
            message = user.username + " · " + strings.getString(R.string.ui_expiry),
            confirmLabel = strings.getString(R.string.ui_issue),
            onConfirm = { actions.run { issued = api.issueTemporaryPassword(user.id) } },
            onDismiss = { resettingUser = null },
        )
    }
    issued?.let {
        AlertDialog(onDismissRequest = {}, title = { Text(strings.getString(R.string.ui_temporary)) },
            text = { Column { Text(strings.getString(R.string.ui_private)); OneTimeValue(it, "temporary-password") } },
            confirmButton = { TextButton({ issued = null }) { Text(strings.getString(R.string.ui_done)) } })
    }

    SubPage(title = strings.getString(R.string.ui_manage), onBack = onBack, onRefresh = ::reload, busy = actions.busy) {
        ErrorBanner(actions.error)
        notice?.let { NoticeBanner(it) }

        AuthenticatorPanel(api, actions)
        InviteForm(busy = actions.busy) { uses, days, note ->
            actions.run {
                created = api.createInvite(uses, days, note)
                invites = api.invites()
            }
        }

        SettingsSection(strings.getString(R.string.ui_invite)) {
            val list = invites
            when {
                list == null -> Text(if (actions.busy) strings.getString(R.string.ui_loading) else strings.getString(R.string.ui_refresh_hint), style = MaterialTheme.typography.bodySmall)
                list.isEmpty() -> Text(strings.getString(R.string.ui_no_invites), style = MaterialTheme.typography.bodySmall)
                else -> list.forEach { invite -> InviteRow(invite) { revokingInvite = invite } }
            }
        }

        SettingsSection(strings.getString(R.string.ui_users)) {
            val list = users
            when {
                list == null -> Text(if (actions.busy) strings.getString(R.string.ui_loading) else strings.getString(R.string.ui_refresh_hint), style = MaterialTheme.typography.bodySmall)
                else -> list.forEach { user ->
                    UserRow(
                        user = user,
                        isSelf = user.username == api.username,
                        onToggle = { togglingUser = user },
                        onReset = { resettingUser = user },
                    )
                }
            }
        }
    }
}

@Composable
private fun InviteForm(busy: Boolean, onCreate: (Int, Int, String) -> Unit) {
    val strings = LocalContext.current
    var uses by remember { mutableStateOf("1") }
    var days by remember { mutableStateOf("7") }
    var note by remember { mutableStateOf("") }
    val usesValue = AdminLimits.uses(uses)
    val daysValue = AdminLimits.days(days)
    SettingsSection(strings.getString(R.string.ui_invite_create)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = uses,
                onValueChange = { uses = it.filter(Char::isDigit).take(2) },
                modifier = Modifier.weight(1f).testTag("admin-invite-uses"),
                label = { Text(strings.getString(R.string.ui_uses)) },
                singleLine = true,
                isError = usesValue == null,
                supportingText = { Text("1–${AdminLimits.MAX_USES}") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            OutlinedTextField(
                value = days,
                onValueChange = { days = it.filter(Char::isDigit).take(2) },
                modifier = Modifier.weight(1f).testTag("admin-invite-days"),
                label = { Text(strings.getString(R.string.ui_validity)) },
                singleLine = true,
                isError = daysValue == null,
                supportingText = { Text("1–${AdminLimits.MAX_DAYS}") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        OutlinedTextField(
            value = note,
            onValueChange = { note = it.take(AdminLimits.MAX_NOTE) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(strings.getString(R.string.ui_note_optional)) },
            placeholder = { Text(strings.getString(R.string.ui_note_example)) },
            singleLine = true,
        )
        YingtiPrimaryButton(
            onClick = { if (usesValue != null && daysValue != null) onCreate(usesValue, daysValue, note) },
            modifier = Modifier.fillMaxWidth().testTag("admin-invite-create"),
            enabled = !busy && usesValue != null && daysValue != null,
        ) { Text(strings.getString(R.string.ui_invite_create)) }
    }
}

@Composable
private fun InviteRow(invite: InviteInfo, onRevoke: () -> Unit) {
    val strings = LocalContext.current
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${invite.prefix}-…", style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
                    StatusPill(strings.statusText(inviteStateLabel(invite.state)), emphasized = invite.state == "active")
                }
                if (invite.note.isNotBlank()) {
                    Text(invite.note, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    buildString {
                        append("${strings.getString(R.string.ui_uses)} · ${invite.usedCount}/${invite.maxUses}")
                        append(" · ")
                        append(invite.expiresAt?.let { "${shortDate(it)}" } ?: strings.getString(R.string.ui_never))
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (invite.usedBy.isNotEmpty()) {
                    Text(
                        strings.getString(R.string.ui_users) + " · " + invite.usedBy.joinToString("、"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (invite.state == "active") {
                TextButton(onClick = onRevoke) { Text(strings.getString(R.string.ui_revoke), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun UserRow(user: UserInfo, isSelf: Boolean, onToggle: () -> Unit, onReset: () -> Unit) {
    val strings = LocalContext.current
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    user.username,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isSelf) StatusPill(strings.getString(R.string.ui_self), emphasized = true)
                if (user.isAdmin) StatusPill("owner")
                if (!user.isActive) StatusPill(strings.getString(R.string.ui_disabled))
                StatusPill(if (user.phoneOnline) strings.getString(R.string.ui_phone_online) else strings.getString(R.string.ui_phone_off), emphasized = user.phoneOnline)
            }
            Text(
                buildString {
                    append(strings.getString(R.string.ui_created, shortDate(user.createdAt)))
                    append(" · AI token ${user.activeTokens["agent"] ?: 0}")
                    append(" · ${strings.getString(R.string.ui_phone)} token ${user.activeTokens["phone"] ?: 0}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!isSelf) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (user.isActive && !user.isAdmin) OutlinedButton(onClick = onReset) { Text(strings.getString(R.string.ui_temporary)) }
                    OutlinedButton(onClick = onToggle) {
                        Text(
                            if (user.isActive) strings.getString(R.string.ui_disable) else strings.getString(R.string.ui_enable),
                            color = if (user.isActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}
