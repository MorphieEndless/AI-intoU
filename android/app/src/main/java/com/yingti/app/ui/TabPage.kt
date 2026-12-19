package com.yingti.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 顶栏不参与滚动，正文统一从 64 + 8 dp 处开始。系统边距由 AppNavigation 处理。 */
@Composable
internal fun TabPage(
    title: String,
    showLogo: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = PageStyle.margin)) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).testTag("tab-header"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, Modifier.weight(1f, fill = false).testTag("tab-title"), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall,
                )
                if (showLogo) SakuraLogo(Modifier.padding(start = 8.dp).size(24.dp))
            }
            actions()
        }
        Spacer(Modifier.height(PageStyle.contentTop))
        Column(Modifier.fillMaxWidth().weight(1f).testTag("tab-content"), content = content)
    }
}

@Composable
internal fun HeaderAction(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    // 点击区域仍然右对齐，反馈按文字两侧等量扩展，避免文字被按钮最小宽度挤向左侧。
    val interactions = remember { MutableInteractionSource() }
    val inset = 12.dp
    val colors = ButtonDefaults.textButtonColors()
    val color = if (enabled) colors.contentColor else colors.disabledContentColor
    Box(
        modifier.widthIn(min = 64.dp).heightIn(min = 48.dp)
            .clickable(interactions, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            Modifier.offset(x = inset).testTag("header-action-feedback")
                .heightIn(min = 40.dp).clip(CircleShape)
                .indication(interactions, ripple(bounded = false, color = color))
                .padding(horizontal = inset),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label, Modifier.testTag("header-action-label"), color = color,
                style = MaterialTheme.typography.labelLarge, maxLines = 1,
            )
        }
    }
}
