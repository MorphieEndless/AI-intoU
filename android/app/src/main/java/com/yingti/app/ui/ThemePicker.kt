package com.yingti.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun ThemePicker(dark: Boolean, selected: String, onSelect: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val current = YingtiPalettes.firstOrNull { it.key == selected } ?: FeaturedPalettes.first()
    Text("主题 · ${current.name}", style = MaterialTheme.typography.labelLarge)
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemeGrid(FeaturedPalettes, dark, current.key, onSelect)
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(if (expanded) "收起更多主题" else "更多主题")
        }
        if (expanded) ThemeGrid(ClassicPalettes, dark, current.key, onSelect)
    }
}

@Composable
private fun ThemeGrid(
    palettes: List<YingtiPalette>, dark: Boolean, selected: String, onSelect: (String) -> Unit,
) {
    BoxWithConstraints {
        val columns = if (maxWidth < 248.dp) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            palettes.chunked(columns).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { palette ->
                        val active = palette.key == selected
                        val colors = if (dark) palette.dark else palette.light
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            color = colors.surface,
                            contentColor = colors.onSurface,
                            border = androidx.compose.foundation.BorderStroke(
                                if (active) 2.dp else 1.dp,
                                if (active) colors.primary else colors.outlineVariant,
                            ),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .selectable(active, role = Role.RadioButton) { onSelect(palette.key) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
                                    Box(Modifier.size(16.dp).background(colors.primaryContainer, CircleShape))
                                    Box(Modifier.size(16.dp).background(colors.primary, CircleShape))
                                }
                                Text(palette.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                if (active) Icon(Icons.Filled.Check, "当前", Modifier.size(16.dp))
                            }
                        }
                    }
                    if (pair.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
