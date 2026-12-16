package com.yingti.app.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.yingti.app.BridgeState
import com.yingti.app.PausedOutput
import com.yingti.app.auth.ConnectionConfig
import androidx.compose.runtime.mutableStateOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DashboardLabelsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun showDashboard(state: () -> BridgeState = { BridgeState() }) {
        compose.setContent {
            MaterialTheme {
                DashboardScreen(
                    state = state(),
                    server = dashboardServer(ConnectionConfig(""), configured = false),
                    darkTheme = false,
                    devMode = false,
                    onToggleTheme = {},
                    onScan = {},
                    onVibrate = {},
                    onStop = {},
                    onSettings = {},
                    onLogout = {},
                )
            }
        }
    }

    @Test
    fun dashboardWithoutServerShowsSignedOutState() {
        showDashboard()
        compose.onNodeWithText("未登录").assertExists()
        compose.onNodeWithText("重新扫描").assertExists()
    }

    @Test
    fun deviceSubtitleTracksPlaybackInsteadOfCommandReplies() {
        val idle = BridgeState(lastMessage = "Scan started")
        val bridge = mutableStateOf(idle)
        showDashboard { bridge.value }
        compose.onNodeWithText("Scan started").assertDoesNotExist()
        compose.onNodeWithText("播放中").assertDoesNotExist()
        compose.runOnIdle { bridge.value = idle.copy(intensity = 2) }
        compose.onNodeWithText("播放中").assertExists()
        compose.runOnIdle { bridge.value = idle.copy(pausedOutput = PausedOutput(2, 0, 5)) }
        compose.onNodeWithText("已暂停").assertExists()
        compose.onNodeWithText("播放中").assertDoesNotExist()
        compose.runOnIdle { bridge.value = idle }
        compose.onNodeWithText("已暂停").assertDoesNotExist()
    }

    private fun assertNoLegacyLabels() {
        compose.onAllNodes(hasText("节奏 0", substring = true)).assertCountEquals(0)
        compose.onAllNodes(hasText("节奏 B", substring = true)).assertCountEquals(0)
    }

    @Test
    fun toyPresetsUseBodyFeelNames() {
        showDashboard()
        compose.onNodeWithText("玩具预设").performScrollTo()
        listOf("颤动", "深吸", "先短后长").forEach { label ->
            compose.onNodeWithText(label).assertExists()
        }
        assertNoLegacyLabels()
    }

    @Test
    fun freePanelUsesRegularSuctionName() {
        showDashboard()
        compose.onNodeWithText("自由组合").performScrollTo().performClick()
        compose.onNodeWithText("规律吮吸").assertExists()
        assertNoLegacyLabels()
    }
}
