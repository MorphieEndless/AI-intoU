package com.yingti.app.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// 在小图上做三次可分离盒式模糊，近似高斯模糊。兼容 Android 8，原图始终保持清晰。
internal fun blurWallpaper(source: Bitmap, strength: Float): Bitmap {
    // 对 256 像素的预览图使用十个独立半径，避免相邻两档四舍五入后看起来一样。
    val radius = (strength.coerceIn(0f, 1f) * 10).roundToInt()
    if (radius == 0) return source
    val scale = minOf(1f, 256f / maxOf(source.width, source.height))
    val w = (source.width * scale).roundToInt().coerceAtLeast(1)
    val h = (source.height * scale).roundToInt().coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(source, w, h, true)
    val pixels = IntArray(w * h)
    small.getPixels(pixels, 0, w, 0, 0, w, h)
    val scratch = IntArray(pixels.size)

    // 每次按行滑动求平均并转置，两次后恢复方向。按 alpha 加权以免透明图片产生黑边。
    fun pass(src: IntArray, dst: IntArray, width: Int, height: Int) {
        for (y in 0 until height) {
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            fun accumulate(x: Int, sign: Int) {
                val c = src[y * width + x.coerceIn(0, width - 1)]
                val weight = sign * Color.alpha(c)
                a += weight
                r += weight * Color.red(c)
                g += weight * Color.green(c)
                b += weight * Color.blue(c)
            }
            for (x in -radius..radius) accumulate(x, 1)
            for (x in 0 until width) {
                dst[x * height + y] = if (a == 0) 0 else Color.argb(a / (2 * radius + 1), r / a, g / a, b / a)
                accumulate(x - radius, -1)
                accumulate(x + radius + 1, 1)
            }
        }
    }
    repeat(3) {
        pass(pixels, scratch, w, h)
        pass(scratch, pixels, h, w)
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}

@Composable
internal fun rememberBlurredWallpaper(image: ImageBitmap?, strength: Float): ImageBitmap? {
    if (image == null || strength <= 0f) return null
    // 换图时立即丢弃上一张预览。滚动、切换分栏和改变透明度只会重新取样。
    var blurred by remember(image) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(image, strength) {
        // 快速拖动时合并中间档位，计算期间保留上一档，避免闪回原图。
        delay(45)
        blurred = withContext(Dispatchers.Default) { blurWallpaper(image.asAndroidBitmap(), strength).asImageBitmap() }
    }
    return blurred
}

internal class FrostLayer(
    val image: ImageBitmap,
    val opacity: Float,
    val origin: Offset,
    val bounds: IntSize,
    val paintBase: DrawScope.() -> Unit,
) {
    private val scale = ContentScale.Crop.computeScaleFactor(
        Size(image.width.toFloat(), image.height.toFloat()), bounds.toSize(),
    )
    val scaled = IntSize((image.width * scale.scaleX).roundToInt(), (image.height * scale.scaleY).roundToInt())
}

internal val LocalFrost = compositionLocalOf<FrostLayer?> { null }

// 半透明浅色卡片在文字较多的左上方提亮，保留中部和右侧的壁纸细节。
// 完全透明和完全不透明时不添加额外底色，底栏也不跟随气泡透明度。
@Composable
internal fun Modifier.frostedBackground(): Modifier {
    val shape = PageStyle.cardShape
    val base = wallpaperBlur(shape)
    val alpha = LocalBubbleAlpha.current
    if (!LocalLightWallpaper.current || alpha <= 0f || alpha >= 1f) return base
    val colors = MaterialTheme.colorScheme
    val highlight = lerp(colors.surface, colors.primaryContainer, .14f)
    val weight = 4f * alpha * (1f - alpha)
    val wash = Brush.linearGradient(listOf(
        colors.surface.copy(alpha = .55f * weight),
        highlight.copy(alpha = .20f * weight),
        highlight.copy(alpha = .08f * weight),
    ))
    return base.background(wash, shape).border(1.dp, colors.surface.copy(alpha = .5f * weight), shape)
}

// 仅在圆角区域内重画同一块底图。先覆盖清晰的原图，再按原透明度画模糊图，避免透出重影。
@Composable
internal fun Modifier.wallpaperBlur(shape: Shape): Modifier {
    val layer = LocalFrost.current ?: return this
    var origin by remember { mutableStateOf(Offset.Zero) }
    return this.clip(shape).onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        val delta = origin - layer.origin
        inset(-delta.x, -delta.y, size.width + delta.x - layer.bounds.width, size.height + delta.y - layer.bounds.height) {
            layer.paintBase(this)
            drawImage(
                image = layer.image, dstSize = layer.scaled, alpha = layer.opacity,
                dstOffset = Alignment.Center.align(layer.scaled, layer.bounds, layoutDirection),
            )
        }
    }
}
