package com.movtery.zalithlauncher.game.renderer

import com.movtery.zalithlauncher.game.renderer.renderers.GL4ESRenderer
import com.movtery.zalithlauncher.game.renderer.renderers.NGGL4ESRenderer
import com.movtery.zalithlauncher.game.renderer.renderers.VirGLRenderer
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class RendererIdentifierResolutionTest {
    private val renderers = listOf(NGGL4ESRenderer, GL4ESRenderer, VirGLRenderer)

    @Test
    fun resolvesCurrentUniqueIdentifiers() {
        assertSame(
            NGGL4ESRenderer,
            resolveRendererIdentifier(renderers, NGGL4ESRenderer.getUniqueIdentifier())
        )
    }

    @Test
    fun resolvesLegacyGl4esIdentifiersBeforeCurrentRendererIds() {
        for (identifier in listOf("opengles2", "opengles2_5")) {
            assertSame(GL4ESRenderer, resolveRendererIdentifier(renderers, identifier))
        }
    }

    @Test
    fun resolvesOpenGles3ToNgGl4esNotGl4es() {
        assertSame(NGGL4ESRenderer, resolveRendererIdentifier(renderers, "opengles3"))
    }

    @Test
    fun resolvesRendererIdsWhenNoLegacyAliasExists() {
        assertSame(VirGLRenderer, resolveRendererIdentifier(renderers, VirGLRenderer.getRendererId()))
    }

    @Test
    fun leavesUnknownIdentifiersUnresolved() {
        assertNull(resolveRendererIdentifier(renderers, "unknown-renderer"))
    }
}
