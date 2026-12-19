package com.yingti.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.yingti.app.auth.ConnectionConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsGroupsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var aiOpens = 0

    private fun show(configured: Boolean) {
        val experiments = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                SettingsPages(
                    devMode = false, configured = configured, lastMessage = "",
                    onRaw = {}, onLogout = {},
                ) {
                    ConnectionSettingsScreen(
                        initialConfig = ConnectionConfig("https://example.com"),
                        configured = configured, onOpenAiAccess = { aiOpens++ },
                        loading = false, status = null, error = null,
                        darkTheme = false, paletteKey = "wine", devMode = false,
                        onDarkThemeChange = {}, onPaletteChange = {}, onDevModeChange = {},
                        onSave = { _, _, _ -> }, onCopy = { _, _ -> },
                        experiments = experiments.value, onExperimentsChange = { experiments.value = it },
                    )
                }
            }
        }
    }

    @Test fun signedInSettingsAreAvailableOnOneScrollingPage() {
        show(true)
        val groups = listOf("登录认证", "AI 接入", "外观与悬浮球", "数据管理", "开发者选项", "关于", "破坏性操作")
        val positions = groups.map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertTrue(positions.zipWithNext().all { (a, b) -> a < b })
        compose.onNodeWithTag("tab-content").assertTopPositionInRootIsEqualTo(72.dp)
        compose.onNodeWithText("服务器地址").assertExists()
        compose.onNodeWithText("打开 AI 接入").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, aiOpens) }
        compose.onNodeWithText("配色主题").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("主题 ·", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("experiments-switch").performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("log-recording-switch").assertIsOn()
        compose.onNodeWithText("检查更新").assertExists()
        compose.onNodeWithText("清除本机记录").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("返回设置").assertDoesNotExist()
    }

    @Test fun signedOutLoginIsVisibleWithoutOpeningAGroup() {
        show(false)
        compose.onNodeWithText("AI 接入").assertDoesNotExist()
        compose.onNodeWithText("服务器地址").assertExists()
        compose.onNodeWithTag("log-recording-switch").performScrollTo().assertIsDisplayed()
    }
}
