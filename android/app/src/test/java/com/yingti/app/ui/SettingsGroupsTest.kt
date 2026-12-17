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
                    onRaw = {}, onLogout = {}, onOpenAiAccess = { aiOpens++ },
                ) { group ->
                    ConnectionSettingsScreen(
                        group = group, initialConfig = ConnectionConfig("https://example.com"),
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

    private fun open(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    @Test fun homeHasOnlyEntriesAndEachOpensItsOwnGroup() {
        show(true)
        val groups = listOf("登录认证", "AI 接入", "外观与悬浮球", "数据管理", "开发者选项", "关于", "破坏性操作")
        val positions = groups.map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertTrue(positions.zipWithNext().all { (a, b) -> a < b })
        compose.onNodeWithText("登录认证").assertTopPositionInRootIsEqualTo(72.dp)
        for (detail in listOf("服务器地址", "配色主题", "记录日志", "实验性功能", "检查更新", "清除本机记录")) {
            compose.onNodeWithText(detail).assertDoesNotExist()
        }
        open("AI 接入")
        compose.runOnIdle { assertEquals(1, aiOpens) }
        open("外观与悬浮球")
        compose.onNodeWithText("配色主题").assertExists()
        compose.onNodeWithText("主题 ·", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("log-recording-switch").assertDoesNotExist()
        compose.onNodeWithText("返回设置").performClick()
        open("开发者选项")
        compose.onNodeWithTag("experiments-switch").performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        open("数据管理")
        compose.onNodeWithTag("experiments-switch").assertDoesNotExist()
        compose.onNodeWithTag("log-recording-switch").assertIsOn()
    }

    @Test fun signedOutLoginStillAccessible() {
        show(false)
        compose.onNodeWithText("AI 接入").assertDoesNotExist()
        open("登录认证")
        compose.onNodeWithText("服务器地址").assertExists()
        compose.onNodeWithText("记录日志").assertDoesNotExist()
    }
}
