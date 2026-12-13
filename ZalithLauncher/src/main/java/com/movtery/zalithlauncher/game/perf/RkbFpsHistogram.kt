package com.movtery.zalithlauncher.game.perf

import java.util.TreeMap

internal class RkbFpsHistogram {
    private val counts = TreeMap<Int, Long>()
    var size: Long = 0
        private set
    private var sum = 0L

    fun add(fps: Int) {
        if (fps <= 0) return
        counts[fps] = (counts[fps] ?: 0) + 1
        size++
        sum += fps
    }

    fun average(): Int? = if (size == 0L) null else (sum / size).toInt()

    fun maximum(): Int? = if (counts.isEmpty()) null else counts.lastKey()

    fun percentile(percent: Int): Int? {
        if (size == 0L) return null
        val rank = kotlin.math.ceil(percent.coerceIn(0, 100) / 100.0 * size).toLong().coerceAtLeast(1)
        var cumulative = 0L
        for ((fps, count) in counts) {
            cumulative += count
            if (cumulative >= rank) return fps
        }
        return counts.lastKey()
    }
}
