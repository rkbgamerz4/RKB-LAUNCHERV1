package com.movtery.zalithlauncher.game.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RkbRenderStatsTest {
    private fun columns() = mutableListOf("sdl_egl", "1", "1", "100", "150").apply {
        repeat(5) { addAll(listOf("0", "0", "0")) }
    }

    @Test fun completeRowRoundTrips() {
        val snapshot = RkbRenderStats.parseColumns(columns())!!
        assertEquals("sdl_egl", snapshot.backendName)
        assertEquals(1L, snapshot.sampledFrames)
        assertEquals(RkbRenderStats.Stage(1, 100, 150), snapshot.stages[0])
    }

    @Test fun missingOrTruncatedRow() {
        assertNull(RkbRenderStats.parseColumns(emptyList()))
        assertNull(RkbRenderStats.parseColumns(columns().dropLast(1)))
    }

    @Test fun rejectsCorruptRows() {
        for ((index, value) in listOf(0 to "invalid", 1 to "-1", 2 to "0", 3 to "-1", 4 to "99", 6 to "1")) {
            val row = columns()
            row[index] = value
            assertNull(RkbRenderStats.parseColumns(row))
        }
    }
}
