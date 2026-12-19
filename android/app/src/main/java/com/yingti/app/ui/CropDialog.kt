package com.yingti.app.ui

import com.yingti.app.R
import androidx.compose.ui.platform.LocalContext
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

@Composable
internal fun BackgroundActions(background: PageBackground) {
    val strings = LocalContext.current
    val actions = if (background.image == null) {
        listOf(strings.getString(R.string.ui_pick) to background.choose)
    } else {
        listOf(strings.getString(R.string.ui_replace) to background.choose, strings.getString(R.string.ui_reset_default) to background.reset)
    }
    @Composable
    fun Action(label: String, action: () -> Unit, modifier: Modifier) {
        OutlinedButton(
            onClick = action, enabled = !background.busy,
            modifier = modifier, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        ) { Text(label) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val buttonWidth = (64 * LocalDensity.current.fontScale + 12).dp
        if (actions.size > 1 && maxWidth < buttonWidth * 2 + 8.dp) {
            Column(Modifier.fillMaxWidth()) {
                actions.forEach { (label, action) -> Action(label, action, Modifier.fillMaxWidth()) }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                actions.forEach { (label, action) -> Action(label, action, Modifier.weight(1f)) }
            }
        }
    }
}

internal fun transparencyStep(value: Float) = (value.coerceIn(0f, 1f) * 10).roundToInt() / 10f

@Composable
internal fun TransparencySlider(label: String, value: Float, change: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Text("${(value * 100).roundToInt()}%")
    }
    Slider(
        value = value,
        onValueChange = { change(transparencyStep(it)) },
        steps = 9,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
    )
}

internal data class CropSettings(val zoom: Float = 1f, val x: Float = .5f, val y: Float = .5f) {
    fun size(width: Int, height: Int, aspect: Float): IntSize {
        val h = minOf(height.toFloat(), width / aspect) / zoom
        return IntSize((h * aspect).roundToInt().coerceIn(1, width), h.roundToInt().coerceIn(1, height))
    }

    fun offset(width: Int, height: Int, size: IntSize) =
        IntOffset(((width - size.width) * x).roundToInt(), ((height - size.height) * y).roundToInt())

    fun applyTo(bitmap: Bitmap, aspect: Float): Bitmap {
        val size = size(bitmap.width, bitmap.height, aspect)
        val pos = offset(bitmap.width, bitmap.height, size)
        return Bitmap.createBitmap(bitmap, pos.x, pos.y, size.width, size.height)
    }
}

@Composable
internal fun CropDialog(
    source: Bitmap, aspect: Float, initial: CropSettings,
    cancel: () -> Unit, confirm: (CropSettings) -> Unit,
) {
    val strings = LocalContext.current
    var crop by remember(source) { mutableStateOf(initial) }
    val image = remember(source) { source.asImageBitmap() }
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.safeDrawingPadding().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(strings.getString(R.string.ui_crop), style = MaterialTheme.typography.titleMedium)
                Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.aspectRatio(aspect).pointerInput(image, aspect) {
                        detectTransformGestures { _, pan, scale, _ ->
                            val zoomed = crop.copy(zoom = (crop.zoom * scale).coerceIn(1f, 5f))
                            val area = zoomed.size(image.width, image.height, aspect)
                            fun move(pos: Float, delta: Float, view: Int, region: Int, full: Int) =
                                if (full == region) .5f else
                                    (pos - delta / view * region / (full - region)).coerceIn(0f, 1f)
                            crop = zoomed.copy(
                                x = move(crop.x, pan.x, size.width, area.width, image.width),
                                y = move(crop.y, pan.y, size.height, area.height, image.height),
                            )
                        }
                    }) {
                        val area = crop.size(image.width, image.height, aspect)
                        drawImage(image, srcOffset = crop.offset(image.width, image.height, area),
                            srcSize = area, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                    }
                }
                Text(strings.getString(R.string.ui_crop_hint), style = MaterialTheme.typography.bodySmall)
                Slider(crop.zoom, onValueChange = { crop = crop.copy(zoom = it) }, valueRange = 1f..5f)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = cancel) { Text(strings.getString(R.string.ui_cancel)) }
                    TextButton(onClick = { crop = CropSettings() }) { Text(strings.getString(R.string.ui_reset)) }
                    Button(onClick = { confirm(crop) }) { Text(strings.getString(R.string.ui_apply)) }
                }
            }
        }
    }
}
