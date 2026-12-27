package com.movtery.zalithlauncher.ui.screens.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Background selection / fallback rules (pure JVM). */
class RkbBackgroundsTest {
    private fun assetId(s: RkbBackgrounds.Source) = (s as RkbBackgrounds.Source.Asset).item.id

    @Test
    fun blankSelectionIsTheDefaultBackground() {
        assertEquals(RkbBackgrounds.DEFAULT_ID, assetId(RkbBackgrounds.resolve("")))
        assertFalse(RkbBackgrounds.isStale(""))
    }

    @Test
    fun builtInSelectionResolvesById() {
        assertEquals("bee", assetId(RkbBackgrounds.resolve("builtin:bee")))
        assertFalse(RkbBackgrounds.isStale("builtin:bee"))
    }

    @Test
    fun unknownBuiltInFallsBackToDefaultAndIsStale() {
        assertEquals(RkbBackgrounds.DEFAULT_ID, assetId(RkbBackgrounds.resolve("builtin:nope")))
        assertTrue(RkbBackgrounds.isStale("builtin:nope"))
    }

    @Test
    fun missingImportedFileFallsBackToDefaultAndIsStale() {
        val missing = File(System.getProperty("java.io.tmpdir"), "rkb_missing_${System.nanoTime()}.jpg")
        assertEquals(RkbBackgrounds.DEFAULT_ID, assetId(RkbBackgrounds.resolve(missing.absolutePath)))
        assertTrue(RkbBackgrounds.isStale(missing.absolutePath))
    }

    @Test
    fun existingImportedFileIsUsed() {
        val f = File.createTempFile("rkb_bg_", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3)); deleteOnExit() }
        val src = RkbBackgrounds.resolve(f.absolutePath)
        assertTrue(src is RkbBackgrounds.Source.UserFile)
        assertFalse(RkbBackgrounds.isStale(f.absolutePath))
    }

    @Test
    fun builtInsAreAllDistinctAndTheDefaultComesFirst() {
        val ids = RkbBackgrounds.builtins.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(RkbBackgrounds.DEFAULT_ID, ids.first())
        assertEquals(6, ids.size)
    }

    @Test
    fun savedValuesRoundTrip() {
        RkbBackgrounds.builtins.forEach { item ->
            assertEquals(item.id, assetId(RkbBackgrounds.resolve(RkbBackgrounds.valueFor(item))))
        }
    }
}
