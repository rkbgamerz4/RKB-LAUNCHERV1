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
        val added = RkbPerf.apply(args, RkbPerfProfile.Balanced, serverVm = true)
        assertTrue(added.isEmpty())
        assertEquals(before, args)
    }

    @Test
    fun highFpsAddsG1AndKeepsHeapSettings() {
        val args = baseArgs()
        val added = RkbPerf.apply(args, RkbPerfProfile.HighFps, serverVm = true)
        assertTrue(args.containsAll(listOf("-XX:+UseG1GC", "-XX:MaxGCPauseMillis=50")))
        assertEquals(listOf("-XX:+UseG1GC", "-XX:MaxGCPauseMillis=50"), added)
        assertTrue(args.contains("-Xms3072M"))
        assertTrue(args.contains("-Xmx3072M"))
    }

    @Test
    fun maximumAddsG1RefProcAndKeepsHeapSettings() {
        val args = baseArgs()
        val added = RkbPerf.apply(args, RkbPerfProfile.Maximum, serverVm = true)
        assertTrue(args.containsAll(listOf("-XX:+UseG1GC", "-XX:MaxGCPauseMillis=30", "-XX:+ParallelRefProcEnabled")))
        assertEquals(3, added.size)
        assertTrue(args.contains("-Xms3072M"))
        assertTrue(args.contains("-Xmx3072M"))
    }

    @Test
    fun customProfileUsesItsOwnCollectorAndTuning() {
        val args = baseArgs()
        val added = RkbPerf.apply(
            args,
            RkbPerfProfile.Custom,
            serverVm = true,
            custom = RkbPerfCustom(gc = RkbPerfCustom.GC_G1, pauseMs = 100, parallelRefProc = true)
        )
        assertTrue(added.contains("-XX:+UseG1GC"))
        assertTrue(added.contains("-XX:MaxGCPauseMillis=100"))
        assertTrue(added.contains("-XX:+ParallelRefProcEnabled"))

        val serial = baseArgs()
        RkbPerf.apply(
            serial,
            RkbPerfProfile.Custom,
            serverVm = true,
            custom = RkbPerfCustom(gc = RkbPerfCustom.GC_SERIAL)
        )
        assertTrue(serial.contains("-XX:+UseSerialGC"))
        assertFalse(serial.contains("-XX:+UseG1GC"))
    }

    @Test
    fun customProfileWithNoCollectorAddsNothing() {
        val args = baseArgs()
        val before = args.toList()
        val added = RkbPerf.apply(
            args,
            RkbPerfProfile.Custom,
            serverVm = true,
            custom = RkbPerfCustom(gc = RkbPerfCustom.GC_NONE)
        )
        assertTrue(added.isEmpty())
        assertEquals(before, args)
    }

    @Test
    fun customFromSettingsToleratesMalformedValues() {
        val fallback = RkbPerfCustom.fromSettings(gc = "nonsense", pause = "not-a-number", parallelRefProc = true)
        assertEquals(RkbPerfCustom.GC_G1, fallback.gc)
        assertEquals(50, fallback.pauseMs)
        val clamped = RkbPerfCustom.fromSettings(gc = RkbPerfCustom.GC_G1, pause = "9999", parallelRefProc = false)
        assertEquals(500, clamped.pauseMs)
        val negative = RkbPerfCustom.fromSettings(gc = null, pause = "-5", parallelRefProc = true)
        assertEquals(0, negative.pauseMs)
    }

    @Test
    fun noCollectorOptionIsAddedWhenOneIsAlreadyPresent() {
        listOf(
            "-XX:+UseParallelGC",
            "-XX:+UseG1GC",
            "-XX:+UseZGC",
            "-XX:MaxGCPauseMillis=200",
            "-XX:-ParallelRefProcEnabled"
        ).forEach { existing ->
            val args = baseArgs().apply { add(existing) }
            val high = RkbPerf.apply(args, RkbPerfProfile.HighFps, serverVm = true)
            assertTrue("High FPS must not add anything next to $existing", high.isEmpty())

            val args2 = baseArgs().apply { add(existing) }
            val added = RkbPerf.apply(args2, RkbPerfProfile.Maximum, serverVm = true)
            assertTrue("Maximum must not add anything next to $existing", added.isEmpty())
        }
    }

    @Test
    fun clientVmGetsNoCollectorOptions() {
        val args = baseArgs()
        RkbPerf.apply(args, RkbPerfProfile.HighFps, serverVm = false)
        assertFalse(args.any { it.contains("GC") })
        val customArgs = baseArgs()
        RkbPerf.apply(customArgs, RkbPerfProfile.Custom, serverVm = false, custom = RkbPerfCustom())
        assertFalse(customArgs.any { it.contains("GC") })
    }

    @Test
    fun recommendationMatchesDeviceClass() {
        fun dev(ram: Int, cores: Int) = RkbDeviceInfo(cores, ram, 34, "arm64-v8a", null, null)
        assertEquals(RkbPerfProfile.Balanced, RkbPerf.recommended(dev(3800, 8)))
        assertEquals(RkbPerfProfile.Balanced, RkbPerf.recommended(dev(8000, 4)))
        assertEquals(RkbPerfProfile.Balanced, RkbPerf.recommended(dev(6000, 8)))
        assertEquals(RkbPerfProfile.HighFps, RkbPerf.recommended(dev(12000, 8)))
    }

    @Test
    fun unknownProfileIdFallsBackToBalancedAndLegacyIdsAreMapped() {
        assertEquals(RkbPerfProfile.Balanced, RkbPerfProfile.fromId("nonsense"))
        assertEquals(RkbPerfProfile.Balanced, RkbPerfProfile.fromId(null))
        assertEquals(RkbPerfProfile.HighFps, RkbPerfProfile.fromId("max_fps"))
        assertEquals(RkbPerfProfile.Balanced, RkbPerfProfile.fromId("low_end"))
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
    fun recognisesTheIntegratedServerCompletionLine() {
        // 1.13+ format, with the logger segment
        assertEquals(
            RkbMilestone.WorldGenDone,
            RkbLogMilestones.match("[12:00:20] [Server thread/INFO] [minecraft/MinecraftServer]: Done (8.421s)! For help, type \"help\"")
        )
        // older format, without the logger segment
        assertEquals(
            RkbMilestone.WorldGenDone,
            RkbLogMilestones.match("[12:00:20] [Server thread/INFO]: Done (8.421s)! For help, type \"help\"")
        )
        // "Done (...)" is only a world milestone on the integrated server thread
        assertNull(RkbLogMilestones.match("[Render thread/INFO]: Done (0.1s)"))
        assertNull(RkbLogMilestones.match("[Server thread/INFO] [mod/Foo]: Done (0.1s)"))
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
        assertNull(RkbLogMilestones.match("[Render thread/INFO]: Reloading ResourceManager: vanilla"))
        assertNull(RkbLogMilestones.match(""))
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
        RkbPerfGuard.markPending(dir, "high_fps")
        assertEquals("high_fps", RkbPerfGuard.previousLaunchFailed(dir))
        assertNull(RkbPerfGuard.previousLaunchFailed(dir))
    }

    @Test
    fun clearedMarkerMeansTheLaunchWorked() {
        val dir = tmp()
        RkbPerfGuard.markPending(dir, "custom")
        RkbPerfGuard.clearPending(dir)
        assertNull(RkbPerfGuard.previousLaunchFailed(dir))
    }
}
