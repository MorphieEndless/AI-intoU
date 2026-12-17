package com.yingti.app.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.yingti.app.auth.ConnectionConfig
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsGroupsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun signedInGroupsAndIndependentExperiments() {
        val experiments = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                ConnectionSettingsScreen(
                    initialConfig = ConnectionConfig("https://example.com"),
                    loading = false, status = null, error = null,
                    configured = true, darkTheme = false, paletteKey = "wine", devMode = false,
                    onDarkThemeChange = {}, onPaletteChange = {}, onDevModeChange = {},
                    onSave = { _, _, _ -> }, onCopy = { _, _ -> },
                    experiments = experiments.value, onExperimentsChange = { experiments.value = it },
                )
            }
        }
        compose.onNodeWithText("配色主题").assertExists()
        compose.onNodeWithText("主题 ·", substring = true).assertDoesNotExist()
        val groups = listOf("登录认证", "AI 接入", "外观与悬浮球", "数据管理", "开发者选项", "关于", "破坏性操作")
        val positions = groups.map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertTrue(positions.zipWithNext().all { (a, b) -> a < b })
        compose.onNodeWithTag("experiments-switch").performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("log-recording-switch").assertIsOn()
    }
}
