package com.movtery.zalithlauncher.game.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RkbPerfTest {
    private fun baseArgs() = mutableListOf("-Xms3072M", "-Xmx3072M", "-Dfoo=bar")

    @Test
    fun balancedChangesNothing() {
        val args = baseArgs()
        val before = args.toList()
        val added = RkbPerf.apply(args, RkbPerfProfile.Balanced, 3072, serverVm = true)
        assertTrue(added.isEmpty())
        assertEquals(before, args)
    }

    @Test
    fun maxFpsAddsG1AndKeepsHeapSettings() {
        val args = baseArgs()
        RkbPerf.apply(args, RkbPerfProfile.MaxFps, 3072, serverVm = true)
        assertTrue(args.containsAll(listOf("-XX:+UseG1GC", "-XX:MaxGCPauseMillis=50")))
        assertTrue(args.contains("-Xms3072M"))
        assertTrue(args.contains("-Xmx3072M"))
    }

    @Test
    fun lowEndHalvesStartingHeapAndUsesSerialButNeverChangesXmx() {
        val args = baseArgs()
        RkbPerf.apply(args, RkbPerfProfile.LowEnd, 3072, serverVm = true)
        assertTrue(args.contains("-Xms1536M"))
        assertFalse(args.contains("-Xms3072M"))
        assertTrue(args.contains("-Xmx3072M"))
        assertTrue(args.contains("-XX:+UseSerialGC"))
    }

    @Test
    fun lowEndStartingHeapNeverBelow512OrAboveMax() {
        val args = mutableListOf("-Xms1024M", "-Xmx1024M")
        RkbPerf.apply(args, RkbPerfProfile.LowEnd, 1024, serverVm = true)
        assertTrue(args.contains("-Xms512M"))
        val tiny = mutableListOf("-Xms768M", "-Xmx768M")
        RkbPerf.apply(tiny, RkbPerfProfile.LowEnd, 768, serverVm = true)
        assertTrue("heap below 1 GB is left alone", tiny.contains("-Xms768M"))
    }

    @Test
    fun noCollectorOptionIsAddedWhenOneIsAlreadyPresent() {
        listOf("-XX:+UseParallelGC", "-XX:+UseG1GC", "-XX:+UseZGC", "-XX:MaxGCPauseMillis=200").forEach { existing ->
            val args = baseArgs().apply { add(existing) }
            RkbPerf.apply(args, RkbPerfProfile.LowEnd, 3072, serverVm = true)
            assertFalse("must not add Serial next to $existing", args.contains("-XX:+UseSerialGC"))
            val args2 = baseArgs().apply { add(existing) }
            RkbPerf.apply(args2, RkbPerfProfile.MaxFps, 3072, serverVm = true)
            assertTrue("MaxFps must not add a second collector next to $existing", args2.count { it.startsWith("-XX:+Use") && it.endsWith("GC") } <= 1)
        }
    }

    @Test
    fun clientVmGetsNoCollectorOptions() {
        val args = baseArgs()
        RkbPerf.apply(args, RkbPerfProfile.MaxFps, 3072, serverVm = false)
        assertFalse(args.any { it.contains("GC") })
    }

    @Test
    fun recommendationMatchesDeviceClass() {
        fun dev(ram: Int, cores: Int) = RkbDeviceInfo(cores, ram, 34, "arm64-v8a", null, null)
        assertEquals(RkbPerfProfile.LowEnd, RkbPerf.recommended(dev(3800, 8)))
        assertEquals(RkbPerfProfile.LowEnd, RkbPerf.recommended(dev(8000, 4)))
        assertEquals(RkbPerfProfile.Balanced, RkbPerf.recommended(dev(6000, 8)))
        assertEquals(RkbPerfProfile.MaxFps, RkbPerf.recommended(dev(12000, 8)))
    }

    @Test
    fun unknownProfileIdFallsBackToBalanced() {
        assertEquals(RkbPerfProfile.Balanced, RkbPerfProfile.fromId("nonsense"))
        assertEquals(RkbPerfProfile.Balanced, RkbPerfProfile.fromId(null))
        RkbPerfProfile.entries.forEach { assertEquals(it, RkbPerfProfile.fromId(it.id)) }
    }
}

class RkbLogMilestonesTest {
    @Test
    fun recognisesTheReliableLogLines() {
        assertEquals(RkbMilestone.GameMain, RkbLogMilestones.match("[12:00:01] [Render thread/INFO]: Setting user: Steve"))
        assertEquals(RkbMilestone.SoundReady, RkbLogMilestones.match("[12:00:09] [Render thread/INFO]: Sound engine started"))
        assertEquals(RkbMilestone.SoundReady, RkbLogMilestones.match("[Client thread/INFO]: OpenAL initialized."))
        assertEquals(
            RkbMilestone.WorldLoadStart,
            RkbLogMilestones.match("[Server thread/INFO]: Starting integrated minecraft server version 1.21.1")
        )
        assertEquals(
            RkbMilestone.WorldLoadDone,
            RkbLogMilestones.match("[Server thread/INFO]: Steve[local:E:6a8d2f3b] logged in with entity id 77 at (1.0, 64.0, 2.0)")
        )
    }

    @Test
    fun recipesAndRemoteConnectionsAreNotTreatedAsAJoin() {
        assertNull(RkbLogMilestones.match("[Render thread/INFO]: Loaded 1344 recipes"))
        assertNull(RkbLogMilestones.match("[Render thread/INFO]: Connecting to play.example.net, 25565"))
        // a remote player's login has a network address, not a local channel
        assertNull(RkbLogMilestones.match("[Server thread/INFO]: Alex[/203.0.113.7:51234] logged in with entity id 5 at (0.0, 64.0, 0.0)"))
    }

    @Test
    fun ignoresOtherLines() {
        assertNull(RkbLogMilestones.match("[Render thread/INFO]: Created 1344 recipes"))
        assertNull(RkbLogMilestones.match(""))
    }

    @Test
    fun recognizesStartupLogMilestonesWithoutConfusingReloadStartWithCompletion() {
        assertEquals(RkbMilestone.DataFixer, RkbLogMilestones.match("[main/INFO]: Datafixer Bootstrap took 3479 milliseconds"))
        assertEquals(3479L, RkbLogMilestones.dataFixerDurationMs("[main/INFO]: Datafixer Bootstrap took 3479 milliseconds"))
        assertNull(RkbLogMilestones.dataFixerDurationMs("[main/INFO]: Datafixer Bootstrap started"))
        assertEquals(RkbMilestone.ResourceManagerStart, RkbLogMilestones.match("[Render thread/INFO]: Reloading ResourceManager: vanilla"))
        assertEquals(RkbMilestone.TextureAtlas, RkbLogMilestones.match("[Render thread/INFO]: Created: 2048x1024x0 minecraft:textures/atlas/blocks.png-atlas"))
        assertNull(RkbLogMilestones.match("[Render thread/INFO]: Reloaded 1344 recipes"))
    }

    @Test
    fun detectsMinecraftLogLines() {
        assertTrue(RkbLogMilestones.isMinecraftLogLine("[12:00:01] [main/INFO]: Setting user: Steve"))
        assertFalse(RkbLogMilestones.isMinecraftLogLine("Error: Could not create the Java Virtual Machine."))
        assertFalse(RkbLogMilestones.isMinecraftLogLine("Unrecognized VM option 'Foo'"))
    }

    @Test
    fun stalePlayTimestampsAreRejected() {
        val now = 1_000_000_000L
        assertEquals(now - 5_000, RkbLogMilestones.usablePressTime(now - 5_000, now))
        assertNull(RkbLogMilestones.usablePressTime(null, now))
        assertNull(RkbLogMilestones.usablePressTime(now - 11 * 60 * 1000, now))
        assertNull(RkbLogMilestones.usablePressTime(now + 60_000, now))
    }

    @Test
    fun percentileUsesNearestRank() {
        assertNull(RkbLogMilestones.percentile(emptyList(), 5))
        assertEquals(10, RkbLogMilestones.percentile(listOf(60, 10, 55, 58, 62), 5))
        assertEquals(62, RkbLogMilestones.percentile(listOf(60, 10, 55, 58, 62), 100))
        assertEquals(55, RkbLogMilestones.percentile(listOf(40, 50, 55, 58, 62), 50))
    }
}

class RkbPerfGuardTest {
    private fun tmp() = java.nio.file.Files.createTempDirectory("rkbguard").toFile().apply { deleteOnExit() }

    @Test
    fun noMarkerMeansNoFailure() {
        assertNull(RkbPerfGuard.previousLaunchFailed(tmp()))
    }

    @Test
    fun markerLeftBehindIsReportedOnceThenCleared() {
        val dir = tmp()
        RkbPerfGuard.markPending(dir, "max_fps")
        assertEquals("max_fps", RkbPerfGuard.previousLaunchFailed(dir))
        assertNull(RkbPerfGuard.previousLaunchFailed(dir))
    }

    @Test
    fun clearedMarkerMeansTheLaunchWorked() {
        val dir = tmp()
        RkbPerfGuard.markPending(dir, "low_end")
        RkbPerfGuard.clearPending(dir)
        assertNull(RkbPerfGuard.previousLaunchFailed(dir))
    }
}
