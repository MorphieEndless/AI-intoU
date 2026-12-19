package com.yingti.app

import android.app.Application
import android.content.res.Configuration
import android.view.View
import com.yingti.app.ui.Language
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LocaleTest {
    @Test fun localizedContextFollowsSupportedLanguagesAndRespectsManualChoice() {
        val app = RuntimeEnvironment.getApplication()
        val expected = mapOf("en" to "Settings", "zh" to "设置", "es" to "Ajustes", "fr" to "Réglages",
            "ru" to "Настройки", "ar" to "الإعدادات", "it" to "设置")
        for ((code, label) in expected) {
            val system = app.createConfigurationContext(Configuration().apply { setLocale(Locale(code)) })
            val localized = Language.localized(system)
            assertEquals(label, localized.getString(R.string.ui_settings))
            assertEquals(if (code == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR,
                localized.resources.configuration.layoutDirection)
        }
        app.getSharedPreferences("yingti_ui", 0).edit().putString("language", "fr").commit()
        assertEquals("Réglages", Language.localized(app).getString(R.string.ui_settings))
    }
}
