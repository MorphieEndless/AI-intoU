package com.yingti.app.ui

import android.app.Application
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppearancePrefsTest {
    @Test fun defaultDoesNotOverwriteAPreviouslyChosenTheme() {
        val context: Context = RuntimeEnvironment.getApplication()
        assertEquals("wine", UiPrefs.paletteKey(context))
        UiPrefs.setPaletteKey(context, "sakura")
        assertEquals("wine", UiPrefs.paletteKey(context))
        UiPrefs.setPaletteKey(context, "gemini")
        assertEquals("gemini", UiPrefs.paletteKey(context))
    }

    @Test fun experimentsAreOffByDefaultAndIndependentOfDebugging() {
        val context: Context = RuntimeEnvironment.getApplication()
        assertFalse(UiPrefs.experiments(context))
        UiPrefs.setExperiments(context, true)
        UiPrefs.setDevMode(context, false)
        assertTrue(UiPrefs.experiments(context))
        UiPrefs.setExperiments(context, false)
        assertFalse(UiPrefs.devMode(context))
    }
}
