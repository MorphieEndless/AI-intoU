package com.yingti.app.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import org.robolectric.RuntimeEnvironment
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.yingti.app.BridgeState
import com.yingti.app.history.ActivityHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TabLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun headerAndFirstContentStayAligned() {
        val tab = mutableStateOf(0)
        compose.setContent {
            MaterialTheme {
                when (tab.value) {
                    0 -> DashboardScreen(BridgeState(), "", false, false, {}, {}, {}, {}, {}, {})
                    1 -> PatternLibraryPlaceholder {}
                    2 -> ActivityScreen(ActivityHistory())
                    else -> SettingsPages(true, true, "", {}, {}, showAdmin = true) {}
                }
            }
        }
        var actionBounds: androidx.compose.ui.geometry.Rect? = null
        for (i in 0..3) {
            compose.runOnIdle { tab.value = i }
            compose.onNodeWithTag("tab-header").assertHeightIsEqualTo(64.dp)
            compose.onNodeWithTag("tab-content").assertTopPositionInRootIsEqualTo(72.dp)
                .assertLeftPositionInRootIsEqualTo(20.dp)
            compose.onNodeWithTag("tab-title").assertLeftPositionInRootIsEqualTo(20.dp)
            if (i == 0 || i == 2) {
                compose.onNodeWithTag(if (i == 0) "connection-cards" else "usage-heatmap")
                    .assertTopPositionInRootIsEqualTo(72.dp).assertLeftPositionInRootIsEqualTo(20.dp)
            }
            if (i >= 2) {
                val bounds = compose.onNodeWithTag("header-action-label", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                actionBounds?.let {
                    assertEquals(it.right, bounds.right, 1f)
                    assertEquals(it.center.y, bounds.center.y, 1f)
                }
                actionBounds = bounds
            }
        }
    }

    @Test fun feedbackFollowsLabelButTextRemainsFlushRight() {
        val action = mutableStateOf("刷新")
        compose.setContent {
            MaterialTheme { TabPage("测试", actions = { HeaderAction(action.value) {} }) {} }
        }
        fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        for (label in listOf("刷新", "清空", "更多")) {
            compose.runOnIdle { action.value = label }
            val text = bounds("header-action-label")
            val pill = bounds("header-action-feedback")
            assertEquals(bounds("tab-header").right, text.right, 1f)
            assertEquals(text.center.x, pill.center.x, 1f)
            assertEquals(text.center.y, pill.center.y, 1f)
            assertTrue(pill.width > text.width)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun imageButtonsStayTogetherAndKeepTheirCallbacks() {
        val context: Context = RuntimeEnvironment.getApplication()
        val actions = mutableListOf<String>()
        val background = PageBackground(context.getSharedPreferences("layout", Context.MODE_PRIVATE)).apply {
            image = ImageBitmap(4, 4)
            busy = false
            choose = { actions.add("choose") }
            reset = { actions.add("reset") }
        }
        val width = mutableStateOf(280.dp)
        compose.setContent {
            MaterialTheme { Column(Modifier.width(width.value)) { BackgroundActions(background) } }
        }
        compose.onNodeWithText("重新裁切").assertDoesNotExist()
        val buttons = listOf("更换图片", "恢复默认").map { compose.onNodeWithText(it) }
        assertEquals(1, buttons.map { it.fetchSemanticsNode().positionInRoot.y }.distinct().size)
        buttons.forEach { it.performClick() }
        compose.runOnIdle {
            assertEquals(listOf("choose", "reset"), actions)
            width.value = 144.dp
        }
        assertEquals(2, buttons.map { it.fetchSemanticsNode().positionInRoot.y }.distinct().size)
    }

    @Test fun transparencyUsesTenPercentIncrements() {
        val value = mutableStateOf(transparencyStep(.27f))
        compose.setContent {
            MaterialTheme { Column {
                TransparencySlider("气泡透明度", value.value) { value.value = it }
            } }
        }
        compose.onNodeWithText("30%").assertExists()
        compose.onNodeWithContentDescription("气泡透明度").assertRangeInfoEquals(androidx.compose.ui.semantics.ProgressBarRangeInfo(.3f, 0f..1f, 9))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(.78f) }
        assertEquals(.8f, value.value, .001f)
        compose.onNodeWithText("80%").assertExists()
    }
}
