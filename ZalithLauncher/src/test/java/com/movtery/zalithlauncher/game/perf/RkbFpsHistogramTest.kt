package com.movtery.zalithlauncher.game.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RkbFpsHistogramTest {
    @Test fun emptyAndLoadingSamples() {
        val histogram = RkbFpsHistogram()
        histogram.add(0)
        histogram.add(-1)
        assertEquals(0L, histogram.size)
        assertNull(histogram.average())
        assertNull(histogram.maximum())
        assertNull(histogram.percentile(5))
    }

    @Test fun matchesHistoricalStatistics() {
        val values = List(10000) { index -> 1 + (index * 37 % 301) }
        val histogram = RkbFpsHistogram()
        values.forEach(histogram::add)
        assertEquals(values.size.toLong(), histogram.size)
        assertEquals(values.average().toInt(), histogram.average())
        assertEquals(values.maxOrNull(), histogram.maximum())
        for (percent in listOf(0, 1, 5, 50, 99, 100)) {
            assertEquals(RkbLogMilestones.percentile(values, percent), histogram.percentile(percent))
        }
    }

    @Test fun longSessionAndExtremeValues() {
        val histogram = RkbFpsHistogram()
        repeat(100000) { histogram.add(Int.MAX_VALUE) }
        assertEquals(100000L, histogram.size)
        assertEquals(Int.MAX_VALUE, histogram.average())
        assertEquals(Int.MAX_VALUE, histogram.percentile(5))
    }
}
