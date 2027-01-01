package com.movtery.zalithlauncher.game.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DevicePresetTest {
    @Test fun referenceValues() {
        assertEquals(listOf(70, 85, 100), DevicePreset.entries.map { it.resolution })
        assertEquals(listOf(false, true, true), DevicePreset.entries.map { it.vsync })
        assertEquals(listOf(false, true, true), DevicePreset.entries.map { it.alternateSurface })
    }

    @Test fun heaps() {
        assertEquals(1536, DevicePreset.Low.heapMb(3800, 2776))
        assertEquals(3072, DevicePreset.Medium.heapMb(5700, 4676))
        assertEquals(4096, DevicePreset.High.heapMb(7400, 6376))
        assertEquals(6144, DevicePreset.High.heapMb(11500, 10476))
    }

    @Test fun heapNeverExceedsCeiling() {
        for (max in listOf(256, 1000, 1024, 2776, 4100, 6376, 15000)) {
            DevicePreset.entries.forEach { preset ->
                val heap = preset.heapMb(max + 1024, max) ?: return@forEach
                assert(heap <= maxOf(256, max)) { "$preset gave $heap for ceiling $max" }
            }
        }
    }

    @Test fun highRejectedOnSmallDevices() {
        assertNull(DevicePreset.High.heapMb(3800, 2776))
    }

    @Test fun keys() {
        assertEquals(DevicePreset.Medium, DevicePreset.fromKey("med"))
        assertNull(DevicePreset.fromKey(""))
    }

    @Test fun heapArgsStrippedOnlyFromJvmPart() {
        val args = listOf("-Xmx512M", "-XX:MaxHeapSize=1g", "-XX:+UseG1GC", "mio.Wrapper", "Main", "-Xmx-is-a-game-arg")
        assertEquals(listOf("-XX:+UseG1GC", "mio.Wrapper", "Main", "-Xmx-is-a-game-arg"), withoutHeapArgs(args))
    }

    @Test fun otherHeapSourcesStripped() {
        val args = listOf("-XX:SoftMaxHeapSize=1g", "-XX:+AggressiveHeap", "-XX:VMOptionsFile=a", "@f", "-Xss2m")
        assertEquals(listOf("-Xss2m"), withoutHeapArgs(args))
    }

    @Test fun onlySizeArgsStrippedWithoutPreset() {
        val args = listOf("-Xmx512M", "-Xms64M", "-XX:MaxHeapSize=1g", "@f", "mio.Wrapper", "-Xmx1")
        assertEquals(listOf("-XX:MaxHeapSize=1g", "@f", "mio.Wrapper", "-Xmx1"),
            withoutHeapArgs(args, matches = ::isHeapSizeArg))
    }

    @Test fun processorCount() {
        assertEquals(8, resolveProcessorCount(emptyList(), 8))
        assertEquals(6, resolveProcessorCount(listOf("-XX:ActiveProcessorCount=6"), 8))
        assertEquals(8, resolveProcessorCount(listOf("-XX:ActiveProcessorCount=99"), 8))
        assertEquals(8, resolveProcessorCount(listOf("-XX:ActiveProcessorCount=zero"), 8))
    }

    @Test fun backupRoundTrip() {
        val backup = PresetBackup(2048, "PERCENTAGE", 100, false, true)
        assertEquals(backup, PresetBackup.decode(backup.encode()))
        assertNull(PresetBackup.decode(""))
    }
}
