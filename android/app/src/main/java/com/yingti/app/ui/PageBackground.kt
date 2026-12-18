package com.yingti.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.AtomicFile
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class PageBackground(private val prefs: android.content.SharedPreferences) {
    var glassStrength by mutableFloatStateOf(transparencyStep(prefs.getFloat("glassStrength", 0f)))
        private set

    fun changeGlassStrength(value: Float) {
        val step = transparencyStep(value)
        if (step == glassStrength) return
        glassStrength = step
        prefs.edit().putFloat("glassStrength", step).remove("frostedGlass").apply()
    }

    var transparency by mutableFloatStateOf(transparencyStep(prefs.getFloat("wallpaperTransparency", .8f)))
    var bubbleTransparency by mutableFloatStateOf(transparencyStep(prefs.getFloat("bubbleTransparency", 0f)))
    var image by mutableStateOf<ImageBitmap?>(null)
    var busy by mutableStateOf(true)
    var choose: () -> Unit = {}
    var reset: () -> Unit = {}
}

// 位于导航层之上，切换分栏不会重新加载图片，也不会丢失选择器的结果。
@Composable
internal fun rememberPageBackground(): PageBackground {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences("yingti_ui", Context.MODE_PRIVATE) }
    val state = remember { PageBackground(prefs) }
    LaunchedEffect(state.transparency, state.bubbleTransparency) {
        kotlinx.coroutines.delay(120)
        prefs.edit().putFloat("wallpaperTransparency", state.transparency)
            .putFloat("bubbleTransparency", state.bubbleTransparency).apply()
    }
    var pending by remember { mutableStateOf<Bitmap?>(null) }
    val store = remember { BackgroundStore(context) }
    val scope = rememberCoroutineScope()
    fun update(preview: Boolean = false, operation: () -> Bitmap?) {
        state.busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { imageLock.withLock { operation() } }
                if (preview) pending = result else state.image = result?.asImageBitmap()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, "无法处理背景图片，请换一张图片重试。", Toast.LENGTH_SHORT).show()
            } finally {
                state.busy = false
            }
        }
    }
    fun savedCrop() = CropSettings(prefs.getFloat("cropZoom", 1f), prefs.getFloat("cropX", .5f), prefs.getFloat("cropY", .5f))
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val aspect = config.screenWidthDp.toFloat() / config.screenHeightDp.coerceAtLeast(1)
    LaunchedEffect(store) { update { store.load()?.let { savedCrop().applyTo(it, prefs.getFloat("cropRatio", aspect)) } } }
    pending?.let { source ->
        CropDialog(source, aspect, CropSettings(),
            cancel = { pending = null },
            confirm = { crop ->
                pending = null
                update {
                    val result = crop.applyTo(source, aspect)
                    store.save(source)
                    prefs.edit().putFloat("cropRatio", aspect).putFloat("cropZoom", crop.zoom)
                        .putFloat("cropX", crop.x).putFloat("cropY", crop.y).apply()
                    result
                }
            },
        )
    }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) {
            update(preview = true) { store.decode(uri) }
        }
    }
    SideEffect {
        state.choose = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
        state.reset = { update { store.clear(); null } }
    }
    return state
}

private val imageLock = Mutex()

internal class BackgroundStore(private val context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "page-background.jpg"))

    fun load(): Bitmap? = try {
        file.openRead().use { BitmapFactory.decodeStream(it) }
    } catch (_: java.io.FileNotFoundException) {
        null
    }

    fun clear() = file.delete()

    fun save(result: Bitmap) {
        val out = file.startWrite()
        try {
            check(result.compress(Bitmap.CompressFormat.JPEG, 90, out))
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    // 只保存缩小并重新编码的副本，不需要永久 URI 授权，也不保留原图的定位信息。
    fun decode(uri: Uri): Bitmap {
        val temp = File.createTempFile("wallpaper", ".tmp", context.cacheDir)
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(8192)
                    var bytes = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        bytes += read
                        require(bytes <= 40L * 1024 * 1024)
                        out.write(buffer, 0, read)
                    }
                }
            }
            return decodeBackground(temp)
        } finally {
            temp.delete()
        }
    }
}

internal fun decodeBackground(source: File): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    BitmapFactory.decodeFile(source.path, options)
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    val longest = maxOf(options.outWidth, options.outHeight)
    while (longest / options.inSampleSize > 2048) options.inSampleSize *= 2
    val raw = requireNotNull(BitmapFactory.decodeFile(source.path, options))
    val orientation = try {
        ExifInterface(source.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: java.io.IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }
    val transform = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
        }
    }
    return if (transform.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, transform, true)
}
