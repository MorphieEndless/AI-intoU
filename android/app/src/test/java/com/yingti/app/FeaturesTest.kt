package com.yingti.app

import com.yingti.app.ble.*
import com.yingti.app.patterns.PatternPlayStat
import com.yingti.app.ui.Recap
import com.yingti.app.ui.TapCounter
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class FeaturesTest {
    @Test fun importedFramesAreBoundedAndNeedStop() {
        val recipe = FrameSet("demo", "00", 500, listOf(Frame("low", "01 FF")))
        assertEquals(recipe, FrameSet.parse(recipe.json().toString()))
        for (invalid in listOf("", "0", "zz", "AA".repeat(21))) {
            assertThrows(Exception::class.java) { recipe.copy(stop = invalid) }
            assertThrows(Exception::class.java) { Frame("low", invalid) }
        }
        assertThrows(Exception::class.java) { recipe.copy(interval = 0) }
        assertThrows(Exception::class.java) { recipe.copy(frames = emptyList()) }
        assertThrows(Exception::class.java) { FrameSet.parse(recipe.json().put("version", 7).toString()) }
        assertTrue(FrameSet.presets.size >= 3)
    }

    @Test fun privateProjectionHasOnlyThreeAnonymousRanksAnd26Weeks() {
        val today = LocalDate.now()
        val data = Recap.make(mapOf(today.toString() to 4), (1..5).map {
            PatternPlayStat("private-id", "private-name", it, 123)
        }, false, "Wave", today)
        assertFalse(data.toString().contains("private"))
        assertEquals(3, data.ranks.size)
        assertEquals(182, data.cells.size)
        assertEquals(4, data.cells.last())
    }

    @Test fun developerTapsExpireAndReset() {
        val taps = TapCounter()
        repeat(6) { assertFalse(taps.hit(it * 100L)) }
        repeat(6) { assertFalse(taps.hit(5000L + it * 100)) }
        assertTrue(taps.hit(5600))
        assertFalse(taps.hit(5700))
    }
}
