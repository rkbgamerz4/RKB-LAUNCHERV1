package com.movtery.zalithlauncher.game.perf

import com.movtery.zalithlauncher.game.renderer.resolveRendererIdentifier
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArvexPlanTest {
    @get:Rule val temporary = TemporaryFolder()
    private val large = MemoryBudget(8192, 7000, 256, false, 6144)
    private val plan = ArvexPlan(RamTier.Performance)

    @Test fun physicalTiers() {
        assertEquals(RamTier.entries.toList(), listOf(1800, 3760, 5734, 7600).map { RamTier.recommend(it) })
        assertEquals(RamTier.Light, large.copy(physical = 1900).recommended)
    }

    @Test fun matrix() {
        val choices = RamTier.entries.flatMap { tier -> PlayMode.entries.map { mode ->
            val item = ArvexPlan(tier, mode)
            val heap = checkNotNull(item.heap(large, 1024))
            assertTrue(heap in tier.minimum..tier.maximum)
            assertTrue(item.options().isEmpty())
            assertEquals(4, item.copy(graphics = true).options().size)
            Triple(heap, mode.displayHz, tier.scale)
        } }
        assertEquals(16, choices.distinct().size)
    }

    @Test fun memoryPressure() {
        assertNull(plan.heap(large.copy(low = true), 1024))
        assertNull(plan.heap(large.copy(available = 800), 1024))
        assertEquals(768, plan.copy(tier = RamTier.Extreme).heap(large.copy(physical = 1900), 2048))
        assertEquals(1024, plan.heap(large.copy(limit = 1024), 2048))
        assertNull(plan.copy(memory = false).heap(large, 4096))
    }

    @Test fun collectorAndHeap() {
        val args = mutableListOf("-Xmx2048M", "-Xms2048M", "-Xms1024M")
        assertTrue(plan.tune(args, 2048, 8, true).isEmpty())
        assertTrue(plan.tune(args, 2048, 21, false).isEmpty())
        repeat(2) { plan.tune(args, 2048, 21, true) }
        assertEquals(1, args.count { it.startsWith("-Xms") })
        assertEquals(1, args.count { it == "-XX:+UseG1GC" })
        val custom = mutableListOf("-XX:+UseSerialGC", "-Xms1024M")
        plan.tune(custom, 2048, 21, true)
        assertFalse(custom.contains("-XX:+UseG1GC"))
    }

    @Test fun manualResolutionWinsUntilNextLaunch() {
        for (tier in RamTier.entries) {
            val selected = plan.copy(tier = tier, graphics = true)
            val initial = SessionResolution(selected)
            assertEquals(tier.scale, initial.percentage(117))
            assertFalse(initial.custom(true))
            val manual = initial.manual()
            assertEquals(117, manual.percentage(117))
            assertFalse(manual.custom(false))
            assertTrue(manual.custom(true))
            assertEquals(manual, manual.manual())
            assertEquals(tier.scale, SessionResolution(selected).percentage(117))
        }
    }

    @Test fun disabledGraphicsKeepsCustomRuleAndPercentage() {
        val resolution = SessionResolution(plan)
        assertTrue(resolution.custom(true))
        assertFalse(resolution.custom(false))
        assertEquals(135, resolution.percentage(135))
        assertEquals(resolution, resolution.manual())
    }

    @Test fun instanceCollectorTakesPrecedence() {
        for (flag in listOf("-XX:+UseSerialGC", "-XX:+UseZGC", "-XX:-UseG1GC", "-XX:MaxGCPauseMillis=100")) {
            val args = mutableListOf("-Xms2048M", "-Xmx2048M")
            assertEquals(listOf("-Xms768M"), plan.tune(args, 2048, 21, true, listOf(flag)))
            assertEquals(listOf("-Xmx2048M", "-Xms768M"), args)
        }
    }

    @Test fun safeInstanceHeapWinsWithoutDuplicates() {
        val args = mutableListOf("-Xms2048M", "-Xmx2048M")
        val later = listOf("-Xms512m", "-Xmx1G")
        assertEquals(1024, plan.instanceMaximum(later))
        assertTrue(plan.tune(args, 2048, 21, true, later).isEmpty())
        assertTrue(args.isEmpty())
        val smaller = mutableListOf("-Xms2048M", "-Xmx2048M")
        plan.tune(smaller, 2048, 21, true, listOf("-XX:MaxHeapSize=1073741824"))
        assertEquals(listOf("-Xms512M"), smaller)
    }

    @Test fun conflictingInstanceHeapFailsBeforeMutation() {
        for (flag in listOf("-Xmx4G", "-Xms4G", "-XX:MaxHeapSize=4G", "-XX:InitialHeapSize=4G")) {
            val args = mutableListOf("-Xms1024M", "-Xmx1024M")
            val result = runCatching { plan.tune(args, 1024, 21, true, listOf(flag)) }
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            assertEquals(listOf("-Xms1024M", "-Xmx1024M"), args)
        }
    }

    @Test fun launchRechecksHeadroomAndHonorsDisabledJvm() {
        val selected = plan.copy(jvm = false)
        assertEquals(1856, selected.heap(large, 1536))
        assertEquals(768, selected.heap(large.copy(available = 1792), 1536))
        assertNull(selected.heap(large.copy(available = 1100), 1536))
        val args = mutableListOf("-Xms768M", "-Xmx768M")
        assertTrue(selected.tune(args, 768, 21, true).isEmpty())
        assertEquals(listOf("-Xms768M", "-Xmx768M"), args)
    }

    @Test fun missingRenderer() {
        assertNull(resolveRendererIdentifier(emptyList(), "uninstalled-plugin"))
    }

    @Test fun isolatedStateAndRollback() {
        val first = temporary.newFolder("first")
        val second = temporary.newFolder("second")
        val store = ArvexStore(temporary.root, first)
        val options = File(first, "options.txt")
        val original = "custom:abc:def\r\nrenderDistance:12\r\n"
        options.writeText(original)
        store.apply(plan, false)
        assertEquals(original, options.readText())
        assertEquals(plan, ArvexStore(temporary.root, first).current())
        assertNull(ArvexStore(temporary.root, second).current())
        assertTrue(runCatching { store.apply(plan.copy(graphics = true), false) }.isFailure)
        assertEquals(plan, store.current())
        store.apply(plan.copy(graphics = true), true)
        assertTrue(options.readText().contains("renderDistance:6"))
        store.restore(true)
        assertEquals(original, options.readText())
        assertEquals(plan, store.current())
    }

    @Test fun preservePlayerEdits() {
        val folder = temporary.newFolder()
        val store = ArvexStore(temporary.root, folder)
        val options = File(folder, "options.txt")
        options.writeText("renderDistance:11\n")
        store.apply(plan.copy(graphics = true), true)
        options.writeText(options.readText().replace("renderDistance:6", "renderDistance:9"))
        store.restore(true)
        assertEquals("renderDistance:9\n", options.readText())
    }

    @Test fun graphicsToggleRollback() {
        val folder = temporary.newFolder()
        val store = ArvexStore(temporary.root, folder)
        val options = File(folder, "options.txt")
        options.writeText("renderDistance:11\n")
        store.apply(plan.copy(graphics = true), true)
        store.apply(plan, true)
        assertEquals("renderDistance:11\n", options.readText())
        store.restore(true)
        assertTrue(options.readText().contains("renderDistance:6"))
        store.restore(true)
        assertEquals("renderDistance:11\n", options.readText())
    }

    @Test fun sustainedDropsAndCooldown() {
        val guard = FpsGuard(90)
        for (second in 1L..30L) assertFalse(guard.sample(second * 1000, 20, false))
        for (second in 31L..50L) guard.sample(second * 1000, 40, true)
        assertTrue(guard.reduced)
        for (second in 51L..80L) guard.sample(second * 1000, 100, true)
        assertTrue(guard.reduced)
        for (second in 81L..110L) guard.sample(second * 1000, 100, true)
        assertFalse(guard.reduced)
        assertFalse(guard.sample(135000, 20, true))
    }
}
