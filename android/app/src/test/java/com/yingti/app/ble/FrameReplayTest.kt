package com.yingti.app.ble

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FrameReplayTest {
    private val set = FrameSet("pulse", "00", 500, listOf(Frame("low", "01")))

    @Test fun oneShotEndsWithStop() = runTest {
        val calls = mutableListOf<Byte>()
        assertTrue(replayFrames(set, set.frames.first(), loop = false) { calls.add(it.single()) })
        assertEquals(listOf<Byte>(1, 0), calls)
        assertEquals(500, currentTime)
    }

    @Test fun cancellationWaitsForPendingWriteThenStopsOnce() = runTest {
        val calls = mutableListOf<Byte>()
        val playback = launch {
            replayFrames(set, set.frames.first(), loop = true) {
                delay(100)
                calls.add(it.single())
            }
        }
        runCurrent()
        advanceTimeBy(670)
        playback.cancelAndJoin()
        assertEquals(listOf<Byte>(1, 1, 0), calls)
    }

    @Test fun boundedLoopNeverExceedsTenMinutesOfFrames() = runTest {
        var frames = 0
        var stopped = 0
        assertTrue(replayFrames(set, set.frames.first(), loop = true) {
            if (it.single() == 0.toByte()) stopped++ else frames++
            true
        })
        assertEquals(1200, frames)
        assertEquals(1, stopped)
        assertEquals(600000, currentTime)
    }

    @Test fun failedWriteStillAttemptsStopAndReportsFailure() = runTest {
        val calls = mutableListOf<Byte>()
        assertFalse(replayFrames(set, set.frames.first(), loop = true) {
            calls.add(it.single())
            it.single() == 0.toByte()
        })
        assertEquals(listOf<Byte>(1, 0), calls)
    }
}
