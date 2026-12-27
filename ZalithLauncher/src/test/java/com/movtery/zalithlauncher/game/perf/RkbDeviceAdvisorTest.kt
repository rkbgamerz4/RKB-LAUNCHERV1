package com.movtery.zalithlauncher.game.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RkbProcStatsTest {
    @Test
    fun parsesCpuTicksEvenWhenTheCommandNameHasSpacesAndParentheses() {
        // pid (comm) state ppid pgrp session tty tpgid flags minflt cminflt majflt cmajflt utime stime ...
        val line = "1234 (com.foo (bar) baz) S 1 2 3 4 5 6 7 8 9 10 250 130 0 0 20 0 30 0 100 200 300"
        assertEquals(380L, RkbProcStats.parseCpuTicks(line))
    }

    @Test
    fun badStatLinesGiveNull() {
        assertNull(RkbProcStats.parseCpuTicks(""))
        assertNull(RkbProcStats.parseCpuTicks("no parenthesis here"))
        assertNull(RkbProcStats.parseCpuTicks("1 (x) S 1 2 3"))
        assertNull(RkbProcStats.parseCpuTicks("1 (x) S 1 2 3 4 5 6 7 8 9 10 abc def"))
    }

    @Test
    fun parsesResidentMemory() {
        val status = "Name:\tmain\nVmPeak:\t 9999999 kB\nVmRSS:\t  412344 kB\nThreads:\t80\n"
        assertEquals(412344L, RkbProcStats.parseRssKb(status))
        assertNull(RkbProcStats.parseRssKb("Name:\tmain\n"))
    }

    @Test
    fun coresBusyIsCpuSecondsPerWallSecond() {
        // 250 ticks at 100 ticks/s = 2.5 s of CPU in 1 s of wall time = 2.5 cores
        assertEquals(2.5, RkbProcStats.coresBusy(250, 1000, 100)!!, 1e-9)
        assertEquals(0.5, RkbProcStats.coresBusy(100, 2000, 100)!!, 1e-9)
        assertNull(RkbProcStats.coresBusy(-1, 1000, 100))
        assertNull(RkbProcStats.coresBusy(10, 0, 100))
        assertNull(RkbProcStats.coresBusy(10, 1000, 0))
    }
}

class RkbDeviceAdvisorTest {
    private val all = listOf("Krypton Wrapper", "GL4ES", "Kopper Zink", "VirGLRenderer", "Freedreno (Adreno)", "Panfrost (Mali)")

    @Test
    fun qualcommIsAdrenoWithCertainty() {
        val g = RkbGpuGuess.fromSoc("Qualcomm", "SM8550", "qcom", "kalama")
        assertEquals(GpuFamily.ADRENO, g.family)
        assertTrue(g.confident)
    }

    @Test
    fun otherVendorsAreOnlyLikely() {
        assertEquals(GpuFamily.MALI, RkbGpuGuess.fromSoc("MediaTek", "MT6989", "mt6989", "").family)
        assertEquals(GpuFamily.MALI, RkbGpuGuess.fromSoc("Google", "Tensor G3", "zuma", "zuma").family)
        assertEquals(GpuFamily.XCLIPSE, RkbGpuGuess.fromSoc("Samsung", "S5E9925", "s5e9925", "exynos2200").family)
        assertEquals(GpuFamily.MALI, RkbGpuGuess.fromSoc("Samsung", "S5E8835", "s5e8835", "exynos1380").family)
        assertEquals(GpuFamily.UNKNOWN, RkbGpuGuess.fromSoc(null, null, null, null).family)
        listOf(
            RkbGpuGuess.fromSoc("MediaTek", "MT6989", "mt6989", ""),
            RkbGpuGuess.fromSoc("Google", "Tensor G3", "zuma", "zuma")
        ).forEach { assertFalse(it.confident) }
    }

    @Test
    fun adrenoWithVulkan12TriesZinkFirstButOnlyAsASuggestion() {
        val a = RkbRendererAdvisor.advise(GpuGuess(GpuFamily.ADRENO, true, "Qualcomm SoC"), 3, all)
        assertEquals("Kopper Zink", a.tryFirst)
        assertEquals(listOf("Krypton Wrapper", "Freedreno (Adreno)", "GL4ES"), a.alsoTry)
        assertTrue(a.notes.any { it.contains("TEST", ignoreCase = false) })
    }

    @Test
    fun zinkIsNeverSuggestedBelowVulkan12() {
        for (minor in listOf(null, 0, 1)) {
            val a = RkbRendererAdvisor.advise(GpuGuess(GpuFamily.ADRENO, true, "Qualcomm SoC"), minor, all)
            assertFalse("Zink must not appear for Vulkan minor=$minor", (listOfNotNull(a.tryFirst) + a.alsoTry).contains("Kopper Zink"))
            assertTrue(a.notes.any { it.contains("needs Vulkan 1.2") })
        }
    }

    @Test
    fun maliStartsWithTheGlWrappers() {
        val a = RkbRendererAdvisor.advise(GpuGuess(GpuFamily.MALI, false, "MediaTek SoC"), 1, all)
        assertEquals("Krypton Wrapper", a.tryFirst)
        assertEquals(listOf("GL4ES", "Panfrost (Mali)"), a.alsoTry)
    }

    @Test
    fun onlyAvailableRenderersAreSuggestedAndVirGLNever() {
        val a = RkbRendererAdvisor.advise(GpuGuess(GpuFamily.UNKNOWN, false, "x"), 2, listOf("GL4ES", "VirGLRenderer"))
        assertEquals("GL4ES", a.tryFirst)
        assertTrue(a.alsoTry.isEmpty())
        val none = RkbRendererAdvisor.advise(GpuGuess(GpuFamily.UNKNOWN, false, "x"), 2, listOf("VirGLRenderer"))
        assertNull(none.tryFirst)
    }
}
