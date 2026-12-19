package com.yingti.app.ui

import com.yingti.app.R
import android.content.Intent
import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.yingti.app.patterns.PatternPlayStat
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.*

/** An allowlist projection. No account, event text, device IDs, dates or exact times. */
internal data class Recap(val cells: List<Int>, val ranks: List<Pair<String, Int>>) {
    companion object {
        fun make(days: Map<String, Int>, top: List<PatternPlayStat>, names: Boolean,
                 label: String, today: LocalDate = LocalDate.now()) = Recap(
            (181L downTo 0L).map { days[today.minusDays(it).toString()] ?: 0 },
            top.take(3).mapIndexed { index, stat ->
                (if (names) stat.name.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ") else "$label ${index + 1}") to stat.count
            },
        )
    }

    fun render(title: String, subtitle: String, ranking: String): Bitmap {
        val bitmap = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val ink = TextPaint(Paint.ANTI_ALIAS_FLAG)
        fun text(value: String, x: Float, y: Float, size: Float, color: String = "#FFF3E9",
                 width: Float = 898f, face: Typeface = Typeface.DEFAULT) {
            ink.color = Color.parseColor(color)
            ink.typeface = face
            ink.textSize = size
            canvas.drawText(TextUtils.ellipsize(value, ink, width, TextUtils.TruncateAt.END).toString(), x, y, ink)
        }
        ink.shader = LinearGradient(0f, 0f, 1050f, 1350f, Color.rgb(64, 30, 58),
            Color.rgb(23, 20, 40), Shader.TileMode.CLAMP)
        canvas.drawPaint(ink)
        ink.shader = null
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 2f
        ink.color = Color.argb(49, 255, 192, 174)
        repeat(18) {
            canvas.save()
            canvas.rotate(it * 10f, 910f, 150f)
            canvas.drawOval(685f, 65f, 1135f, 235f, ink)
            canvas.restore()
        }
        ink.style = Paint.Style.FILL
        text("R H Y T H M    /    2 6", 90f, 114f, 28f, "#EDB6AA")
        text(title, 86f, 243f, 82f, width = 740f, face = Typeface.SERIF)
        text(subtitle, 90f, 340f, 36f, "#EDB6AA")
        val colors = listOf("#53364F", "#91506C", "#C76984", "#EE95A4", "#FFDCB4").map(Color::parseColor)
        cells.forEachIndexed { i, count ->
            val x = 90f + i / 7 * 35f
            val y = 390f + i % 7 * 35f
            ink.color = colors[when { count == 0 -> 0; count == 1 -> 1; count < 5 -> 2; count < 10 -> 3; else -> 4 }]
            canvas.drawRoundRect(x, y, x + 28, y + 28, 7f, 7f, ink)
        }
        text(ranking, 90f, 758f, 38f, "#EDB6AA")
        repeat(3) { i ->
            val y = 870f + i * 132
            val item = ranks.getOrNull(i)
            text("0${i + 1}", 90f, y, 45f, "#FCBBA5", face = Typeface.SERIF)
            text(item?.first ?: "—", 202f, y, 44f, width = 544f)
            ink.textAlign = Paint.Align.RIGHT
            text(item?.second?.toString().orEmpty(), 990f, y, 44f, width = 213f)
            ink.textAlign = Paint.Align.LEFT
            ink.color = Color.argb(52, 255, 226, 209)
            canvas.drawLine(90f, y + 42, 990f, y + 42, ink)
        }
        text("P E R S O N A L    E D I T I O N", 90f, 1276f, 25f, "#BC9EAE")
        return bitmap
    }
}

@Composable
internal fun ShareRecap(days: Map<String, Int>, top: List<PatternPlayStat>) {
    val strings = LocalContext.current
    var show by remember { mutableStateOf(false) }
    IconButton({ show = true }) { Icon(Icons.Outlined.Share, strings.getString(R.string.ui_share)) }
    if (!show) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var names by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val preview = remember(days, top, names) {
        Recap.make(days, top, names, strings.getString(R.string.ui_wave)).render(strings.getString(R.string.ui_rhythm), strings.getString(R.string.ui_weeks), strings.getString(R.string.ui_ranks))
    }
    AlertDialog(onDismissRequest = { show = false },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Image(preview.asImageBitmap(), strings.getString(R.string.ui_preview), Modifier.fillMaxWidth().aspectRatio(.8f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(names, { names = it })
                    Text(strings.getString(R.string.ui_names))
                }
                if (failed) Text(strings.getString(R.string.ui_share_failure))
            }
        },
        confirmButton = {
            Button(onClick = {
                scope.launch {
                    runCatching {
                        val uri = withContext(Dispatchers.IO) {
                            val folder = File(context.cacheDir, "recaps").apply { mkdirs() }
                            folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86400000L }
                                ?.forEach { it.delete() }
                            val out = File.createTempFile("rhythm-", ".png", folder)
                            out.outputStream().use { check(preview.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                            FileProvider.getUriForFile(context, "${context.packageName}.share", out)
                        }
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }, null))
                    }.onFailure { failed = true }
                }
            }) { Text(strings.getString(R.string.ui_share_image)) }
        },
        dismissButton = { TextButton({ show = false }) { Text(strings.getString(R.string.ui_cancel)) } })
}
