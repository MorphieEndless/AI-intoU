package com.yingti.app.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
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
        assertSame(input, blurWallpaper(input, 0f))
        // 坡面越宽，黑色一侧被相邻白色提亮的像素越多。
        val widths = (1..10).map { step ->
            val blurred = blurWallpaper(input, step / 10f)
            (0 until 128).sumOf { x -> Color.red(blurred.getPixel(x, 50)) }
        }
        assertTrue(widths.toString(), widths.zipWithNext().all { (a, b) -> a < b })
        val result = blurWallpaper(input, 1f)
        assertEquals(256, result.width)
        assertEquals(128, result.height)
        assertEquals(Color.BLACK, input.getPixel(255, 100))
        assertEquals(Color.WHITE, input.getPixel(256, 100))
        assertTrue(Color.red(result.getPixel(127, 50)) in 1..254)
        assertEquals(Color.BLACK, result.getPixel(0, 50))
        assertEquals(Color.WHITE, result.getPixel(255, 50))
    }

    @Test fun strengthStartsAtZeroAndPersistsIndependentlyOfBothTransparencySliders() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("glass-test", Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean("frostedGlass", true)
            .putFloat("bubbleTransparency", .4f).putFloat("wallpaperTransparency", .2f).apply()
        val background = PageBackground(prefs)
        compose.setContent { Column { GlassStrengthSlider(background) } }
        compose.onNodeWithText("毛玻璃").assertDoesNotExist()
        compose.onNodeWithText("0%").assertExists()
        val slider = compose.onNodeWithContentDescription("毛玻璃强度")
        slider.assertRangeInfoEquals(ProgressBarRangeInfo(0f, 0f..1f, 9))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(.58f) }
        compose.onNodeWithText("60%").assertExists()
        assertEquals(.6f, PageBackground(prefs).glassStrength, .001f)
        assertEquals(.4f, background.bubbleTransparency, .001f)
        assertEquals(.2f, background.transparency, .001f)
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        compose.onNodeWithText("100%").assertExists()
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        assertEquals(0f, PageBackground(prefs).glassStrength, .001f)
    }

    @Test fun lightWallpaperUsesLegibleAccentsAndLeavesOtherSchemesAlone() {
        for (palette in YingtiPalettes) {
            val light = palette.light
            val colors = light.wallpaperColors(true)
            assertTrue(palette.key, colors.primary.luminance() < .09f)
            assertTrue(palette.key, colors.secondary.luminance() < .09f)
            assertTrue(palette.key, colors.onSurfaceVariant.luminance() < light.onSurfaceVariant.luminance())
            assertTrue(palette.key, (colors.onPrimary.luminance() + .05f) / (colors.primary.luminance() + .05f) > 4.5f)
            assertSame(light, light.wallpaperColors(false))
            assertSame(palette.dark, palette.dark.wallpaperColors(true))
        }
    }

    @Test fun floatingBarKeepsContentClearAndSelectsParentOfSubpages() {
        val screen = mutableStateOf(AppScreen.AI_ACCESS)
        val wallpaper = Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888).asImageBitmap()
        compose.setContent {
            YingtiTheme(wallpaper = wallpaper, glassStrength = .5f, bubbleOpacity = .5f) {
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
