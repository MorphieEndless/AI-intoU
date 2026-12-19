package com.yingti.app.ui

import com.yingti.app.R
import androidx.compose.ui.platform.LocalContext
import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import java.util.Locale

internal object Language {
    val options = mapOf("system" to "", "zh" to "中文", "en" to "English", "fr" to "Français",
        "ru" to "Русский", "es" to "Español", "ar" to "العربية")

    fun resolve(choice: String, system: String): String =
        (if (choice == "system") system else choice).takeIf { it in options && it != "system" } ?: "zh"

    fun choice(context: Context) = context.getSharedPreferences("yingti_ui", 0)
        .getString("language", "system")?.takeIf { it in options } ?: "system"

    fun localized(context: Context): Context {
        val locale = Locale(resolve(choice(context), context.resources.configuration.locales[0].language))
        return context.createConfigurationContext(Configuration().apply { setLocale(locale); setLayoutDirection(locale) })
    }
}

@Composable
internal fun LanguagePicker(context: Context) {
    val strings = LocalContext.current
    val choice = Language.choice(context)
    var menu by remember { mutableStateOf(false) }
    fun select(key: String) {
        context.getSharedPreferences("yingti_ui", 0).edit().putString("language", key).apply()
        (context as? Activity)?.recreate()
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(strings.getString(R.string.ui_language), Modifier.weight(1f))
        Switch(choice == "system", { select(if (it) "system" else "zh") })
    }
    if (choice != "system") Box {
        OutlinedButton({ menu = true }) { Text(Language.options.getValue(choice)) }
        DropdownMenu(menu, { menu = false }) {
            Language.options.filterKeys { it != "system" }.forEach { (key, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { menu = false; select(key) })
            }
        }
    }
}
