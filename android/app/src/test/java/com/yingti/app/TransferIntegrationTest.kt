package com.yingti.app

import android.app.Application
import com.yingti.app.ble.*
import com.yingti.app.history.*
import com.yingti.app.patterns.PatternStatsStore
import com.yingti.app.ui.Recap
import com.yingti.app.ui.UiPrefs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TransferIntegrationTest {
    @Test fun restoresAggregatesAndSettingsWithoutCopyingCredentialsOrLogText() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val history = ActivityStore(app)
        val stats = PatternStatsStore(File(app.filesDir, "stats"))
        val profile = DeviceProfile("00:00:00:00:00:01", "Device A",
            Endpoint(UUID.randomUUID(), UUID.randomUUID()), FrameSet.presets.last(), true)
        DeviceProfile.store(app, listOf(profile))
        val event = history.begin(OperationSource.PHONE, "private-event-text")
        history.update(event, OperationStatus.SENT, true)
        stats.recordSuccess("builtin-wave", "Sample")
        UiPrefs.setDeviceAlias(app, "alias")
        UiPrefs.setDevMode(app, false)
        app.getSharedPreferences("yingti_ui", 0).edit().putString("token", "private-token-value").commit()
        val json = PersonalBackup.capture(app, history, stats, null)
        assertFalse(json.contains("private-"))
        assertFalse(json.contains("events"))
        val backup = PersonalBackup.decode(json)
        assertNull(backup.library)
        history.clear()
        stats.clear()
        UiPrefs.setDevMode(app, true)
        UiPrefs.setDeviceAlias(app, null)
        DeviceProfile.store(app, emptyList())
        backup.applyLocal(app, history, stats)
        assertEquals(1, history.state.value.days[LocalDate.now().toString()])
        assertTrue(history.state.value.events.isEmpty())
        assertEquals(1, stats.topPatterns().single().count)
        assertEquals(listOf(profile), DeviceProfile.load(app))
        assertFalse(UiPrefs.devMode(app))
        assertEquals("alias", UiPrefs.deviceAlias(app))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun recapRendersAsPortraitEvenWithLongNames() {
        val recap = Recap(List(182) { (it * 7 + it / 9) % 13 }, listOf(
            "Wave A" to 52, "Wave B" to 29, "Wave C".repeat(30) to 8))
        val image = recap.render("My rhythm", "Activity · 26 weeks", "Top waves · all plays")
        assertEquals(1080, image.width)
        assertEquals(1350, image.height)
        assertNotEquals(image.getPixel(96, 400), image.getPixel(96, 434))
    }
}
