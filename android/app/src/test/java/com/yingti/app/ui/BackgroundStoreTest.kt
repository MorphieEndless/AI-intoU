package com.yingti.app.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackgroundStoreTest {
    @Test fun replaceSurvivesSourceRemovalAndInvalidSelectionThenResets() {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = BackgroundStore(context)
        val source = File(context.cacheDir, "test.png")
        source.outputStream().use {
            Bitmap.createBitmap(2400, 400, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val result = store.decode(Uri.fromFile(source)).also(store::save)
        val cropped = CropSettings(2f, 1f, 1f).applyTo(result, .5f)
        assertEquals(result.height / 2, cropped.height)
        assertEquals(result.height / 4, cropped.width)
        assertTrue(result.width in 1..2048)
        source.delete()
        assertEquals(result.width, BackgroundStore(context).load()?.width)
        source.writeText("not a picture")
        assertTrue(runCatching { store.decode(Uri.fromFile(source)).also(store::save) }.isFailure)
        assertEquals(result.height, store.load()?.height)
        store.clear()
        assertNull(store.load())
    }
}
