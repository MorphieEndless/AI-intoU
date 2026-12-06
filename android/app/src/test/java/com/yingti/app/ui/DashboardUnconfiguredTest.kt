package com.yingti.app.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.yingti.app.BridgeState
import com.yingti.app.auth.ConnectionConfig
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DashboardUnconfiguredTest {
    @get:Rule
    val compose = createComposeRule()

    private fun showDashboard(serverBaseUrl: String) {
        compose.setContent {
            MaterialTheme {
                DashboardScreen(
                    state = BridgeState(),
                    server = ConnectionConfig(serverBaseUrl = serverBaseUrl).displayBaseUrlOrNull,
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
    fun emptyServerShowsNotConnected() {
        // mirrors the MainActivity wiring on a fresh install (serverBaseUrl == "")
        showDashboard("")
        compose.onNodeWithText("未连接服务器").assertExists()
    }

    @Test
    fun configuredServerShowsHostWithoutScheme() {
        showDashboard("example.com")
        compose.onNodeWithText("example.com").assertExists()
        compose.onAllNodes(hasText("未连接服务器")).assertCountEquals(0)
    }
}
