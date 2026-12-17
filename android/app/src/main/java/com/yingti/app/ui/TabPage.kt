package com.yingti.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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
    TextButton(
        onClick = onClick, enabled = enabled, modifier = modifier,
        contentPadding = PaddingValues(0.dp),
    ) {
        Box(Modifier.widthIn(min = 64.dp), contentAlignment = Alignment.CenterEnd) {
            Text(label, Modifier.testTag("header-action-label"), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}
