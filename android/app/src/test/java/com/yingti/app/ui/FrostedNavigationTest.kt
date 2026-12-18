package com.yingti.app.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.yingti.app.AppScreen
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrostedNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun blurSoftensBoundariesWithoutChangingTheSource() {
        val input = Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888)
        input.eraseColor(Color.BLACK)
        android.graphics.Canvas(input).drawRect(256f, 0f, 512f, 256f, android.graphics.Paint().apply { color = Color.WHITE })
        val result = blurWallpaper(input)
        assertEquals(256, result.width)
        assertEquals(128, result.height)
        assertEquals(Color.BLACK, input.getPixel(255, 100))
        assertEquals(Color.WHITE, input.getPixel(256, 100))
        assertTrue(Color.red(result.getPixel(127, 50)) in 1..254)
        assertEquals(Color.BLACK, result.getPixel(0, 50))
        assertEquals(Color.WHITE, result.getPixel(255, 50))
    }

    @Test fun glassIsOptInAndPersistsWithoutChangingTransparency() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("glass-test", Context.MODE_PRIVATE)
        prefs.edit().clear().putFloat("bubbleTransparency", .4f).apply()
        val background = PageBackground(prefs)
        compose.setContent { FrostedGlassSwitch(background) }
        compose.onNodeWithText("毛玻璃").assertIsOff().performClick().assertIsOn()
        assertTrue(PageBackground(prefs).frosted)
        assertEquals(.4f, background.bubbleTransparency, .001f)
    }

    @Test fun floatingBarKeepsContentClearAndSelectsParentOfSubpages() {
        val screen = mutableStateOf(AppScreen.AI_ACCESS)
        val wallpaper = Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888).asImageBitmap()
        compose.setContent {
            YingtiTheme(wallpaper = wallpaper, frosted = true, bubbleOpacity = .5f) {
                AppNavigation(screen.value, { screen.value = it }) {
                    Box(Modifier.fillMaxSize().testTag("page").frostedBackground())
                }
            }
        }
        val nav = compose.onNodeWithTag("floating-navigation").assertLeftPositionInRootIsEqualTo(20.dp)
        val body = compose.onNodeWithTag("page").fetchSemanticsNode().boundsInRoot
        val bar = nav.fetchSemanticsNode().boundsInRoot
        assertEquals(body.right - bar.right, bar.left - body.left, 1f)
        assertTrue(body.bottom < bar.top)
        compose.onNodeWithText("设置").assertIsSelected()
        for (label in listOf("玩具", "波形库", "日志", "设置")) {
            compose.onNodeWithText(label).assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        }
        compose.runOnIdle { assertEquals(AppScreen.SETTINGS, screen.value) }
    }
}
