package com.yingti.app.ui

import com.yingti.app.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yingti.app.history.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

@Composable
fun ActivityScreen(
    history: ActivityHistory,
    onClearEvents: () -> Unit = {},
    stats: com.yingti.app.patterns.PatternStats = com.yingti.app.patterns.PatternStats(),
) {
    val strings = LocalContext.current
    var source by remember { mutableStateOf<OperationSource?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    // 页头（标题、热力图、筛选）固定，只有下方日志列表滚动。
    TabPage(strings.getString(R.string.ui_logs), actions = {
        ShareRecap(history.days, stats.top())
        HeaderAction(strings.getString(R.string.ui_clear), Modifier.testTag("log-clear"), enabled = history.events.isNotEmpty()) {
            confirmClear = true
        }
    }) {
        UsageHeatmap(history.days)
        if (!history.recording) {
            Text(
                strings.getString(R.string.ui_record_off),
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        if (history.storageError) {
            Text(
                strings.getString(R.string.ui_write_error),
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = source == null, onClick = { source = null }, label = { Text(strings.getString(R.string.ui_all)) })
            OperationSource.entries.forEach { s ->
                FilterChip(selected = source == s, onClick = { source = s }, label = { Text(strings.statusText(s.label)) })
            }
        }
        val visible = remember(history.events, source) { history.events.filter { source == null || it.source == source } }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(PageStyle.gap),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            if (visible.isEmpty()) item { Text(strings.getString(R.string.ui_no_logs)) }
            items(visible, key = { it.id }) { event -> LogEntry(event) }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(strings.getString(R.string.ui_clear_log)) },
            text = { Text(strings.getString(R.string.ui_clear_log_info)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearEvents()
                        confirmClear = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("log-clear-confirm"),
                ) { Text(strings.getString(R.string.ui_clear)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(strings.getString(R.string.ui_cancel)) }
            },
        )
    }
}

@Composable
private fun LogEntry(event: OperationEvent) {
    val strings = LocalContext.current
    val timestamp = remember(event.time) {
        Instant.ofEpochMilli(event.time).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss"))
    }
    Surface(modifier = Modifier.frostedBackground(), shape = PageStyle.cardShape, color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = LocalBubbleAlpha.current)) {
        Column(Modifier.fillMaxWidth().padding(PageStyle.cardPadding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(event.action, style = MaterialTheme.typography.titleMedium)
            Text(
                "${strings.statusText(event.source.label)} · ${strings.statusText(event.status.label)}",
                color = if (event.status == OperationStatus.FAILED) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                timestamp,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun UsageHeatmap(days: Map<String, Int>) {
    val strings = LocalContext.current
    val today = LocalDate.now()
    val first = today.minusDays(181).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val weeks = ((java.time.temporal.ChronoUnit.DAYS.between(first, today) / 7) + 1).toInt()
    var selected by remember { mutableStateOf(today) }
    val scheme = MaterialTheme.colorScheme
    val colors = listOf(scheme.surfaceContainerHighest, scheme.primary.copy(alpha = .25f),
        scheme.primary.copy(alpha = .45f), scheme.primary.copy(alpha = .7f), scheme.primary)
    val scroll = rememberScrollState()
    LaunchedEffect(weeks, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Surface(modifier = Modifier.testTag("usage-heatmap").frostedBackground(), shape = PageStyle.cardShape, color = scheme.surfaceContainerLow.copy(alpha = LocalBubbleAlpha.current)) {
        Column(Modifier.fillMaxWidth().padding(PageStyle.cardPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.getString(R.string.ui_usage), style = MaterialTheme.typography.titleLarge)
            Text(strings.getString(R.string.ui_today, days[today.toString()] ?: 0, (0L..6L).sumOf { days[today.minusDays(it).toString()] ?: 0 }),
                color = scheme.primary)
            Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(weeks) { week ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(7) { weekday ->
                            val date = first.plusDays((week * 7 + weekday).toLong())
                            val count = days[date.toString()] ?: 0
                            val level = when { count == 0 -> 0; count == 1 -> 1; count < 5 -> 2; count < 10 -> 3; else -> 4 }
                            Box(Modifier.size(12.dp)
                                .background(if (date > today) scheme.surface else colors[level], RoundedCornerShape(3.dp))
                                .semantics { contentDescription = if (date > today) strings.getString(R.string.ui_future, date) else strings.getString(R.string.ui_date_count, date, count) }
                                .clickable(enabled = date <= today) { selected = date })
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(strings.getString(R.string.ui_less), style = MaterialTheme.typography.labelSmall)
                colors.forEach { color -> Box(Modifier.size(12.dp).background(color, RoundedCornerShape(3.dp))) }
                Text(strings.getString(R.string.ui_high_usage, selected, days[selected.toString()] ?: 0), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
