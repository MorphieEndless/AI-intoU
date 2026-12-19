package com.yingti.app.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.yingti.app.ble.*
import com.yingti.app.relay.RelayService
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "zh-rCN")
class DeviceLabTest {
    @get:Rule val compose = createComposeRule()
    private val endpoint = Endpoint(UUID.fromString(SvakomProtocol.SERVICE_UUID), UUID.fromString(SvakomProtocol.WRITE_UUID))
    private val address = "00:00:00:00:00:01"
    private val profile = DeviceProfile(address, "小花", endpoint, FrameSet.presets.first(), true)
    private var saved: List<DeviceProfile>? = null
    private var exited = false

    private inner class Radio : SetupRadio {
        override var status by mutableStateOf("未连接")
        override var endpoints by mutableStateOf(emptyList<Endpoint>())
        override var running by mutableStateOf(false)
        override val nearby = mapOf(address to "Test toy")
        var connects = 0
        val plays = mutableListOf<Pair<FrameSet, Boolean>>()
        var complete: (() -> Unit)? = null
        override fun scan() {}
        override fun connect(address: String) { connects++ }
        override fun play(target: Endpoint, set: FrameSet, frame: Frame, loop: Boolean, onComplete: () -> Unit) {
            assertEquals(endpoint, target)
            plays.add(set to loop)
            running = true
            complete = onComplete
        }
        override fun stop() { running = false; complete = null }
        override fun disconnect() { stop(); endpoints = emptyList() }
        override fun close(onClosed: () -> Unit) { disconnect(); onClosed() }
    }
    private val radio = Radio()

    private fun show(existing: Boolean = false, tools: Boolean = false, busy: Boolean = false) {
        compose.setContent {
            MaterialTheme {
                DeviceLab(if (existing) address else "", if (existing) listOf(profile) else emptyList(),
                    tools, busy, { saved = it }, { exited = true }, {}, radio)
            }
        }
    }
    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    @Test fun plusAndBackDoNotTakeControlEvenWithRealRadio() {
        compose.setContent {
            MaterialTheme {
                DeviceLab("", emptyList(), false, false, {}, { exited = true }, {})
            }
        }
        compose.onNodeWithText("扫描附近设备").assertExists()
        compose.onNodeWithText("切换到本机控制").assertDoesNotExist()
        compose.onNodeWithText("返回").performClick()
        compose.runOnIdle { assertTrue(exited); assertFalse(RelayService.testingDevice) }
    }

    @Test fun entryAndRenameAreOfflineEvenWhilePrimaryIsPlaying() {
        show(existing = true, busy = true)
        compose.onNodeWithText("连接").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("新名称")
        tap("保存")
        compose.runOnIdle {
            assertEquals(0, radio.connects)
            assertEquals(profile.copy(name = "新名称"), saved?.single())
            assertTrue(exited)
        }
    }

    @Test fun guidedTestWaitsForStopThenExplicitFeedbackBeforeSavingMatchedRecipe() {
        show()
        tap("Test toy")
        compose.onNodeWithText("高级选项").assertDoesNotExist()
        compose.onNodeWithText(address).assertDoesNotExist()
        compose.runOnIdle { radio.endpoints = listOf(endpoint) }
        compose.onNodeWithText("轻震一下").assertExists()
        assertTrue(radio.plays.isEmpty())
        tap("轻震一下")
        compose.onNodeWithText("有，添加到玩具").assertDoesNotExist()
        compose.runOnIdle { radio.running = false; radio.complete!!.invoke() }
        assertNull(saved)
        tap("没反应，试下一种")
        assertEquals(listOf(FrameSet.presets[0] to false), radio.plays)
        tap("轻吸一下")
        compose.runOnIdle { radio.running = false; radio.complete!!.invoke() }
        assertNull(saved)
        tap("有，添加到玩具")
        compose.runOnIdle {
            val result = saved!!.single()
            assertEquals(FrameSet.presets[1] to false, radio.plays.last())
            assertEquals(FrameSet.presets[1], result.set)
            assertTrue(result.pinned)
            assertTrue(exited)
        }
    }

    @Test fun stopCannotBeMistakenForACompletedTest() {
        show()
        tap("Test toy")
        compose.runOnIdle { radio.endpoints = listOf(endpoint) }
        tap("轻震一下")
        compose.onNodeWithText("停止").performClick()
        compose.onNodeWithText("有，添加到玩具").assertDoesNotExist()
        assertNull(saved)
        assertFalse(radio.running)
    }

    @Test fun unrecognizedChannelsAreNotProbedAndDeveloperToolsAreOptIn() {
        show(tools = true)
        tap("Test toy")
        compose.runOnIdle { radio.endpoints = listOf(Endpoint(UUID.randomUUID(), endpoint.characteristic)) }
        compose.onNodeWithText("暂时没找到", substring = true).assertExists()
        compose.onNodeWithText("轻震一下").assertDoesNotExist()
        compose.onNodeWithText("协议族").assertDoesNotExist()
        tap("高级选项")
        compose.onNodeWithText("协议族").assertExists()
        assertTrue(radio.plays.isEmpty())
    }

    @Test fun savedToyHasSimpleControlsWithoutRawCommands() {
        show(existing = true)
        compose.runOnIdle { radio.endpoints = listOf(endpoint) }
        compose.onNodeWithText("5503", substring = true).assertDoesNotExist()
        tap("震动")
        assertEquals(listOf(profile.set to true), radio.plays)
        compose.onNodeWithText("停止").performClick()
        assertFalse(radio.running)
    }
}
