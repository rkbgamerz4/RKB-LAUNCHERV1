/*
 * ARVEX Launcher - renderer entry for LTW (Large Thin Wrapper, LGPL-3.0).
 * Environment matches how PojavLauncher-based launchers load it: LTW acts as the EGL and GL library
 * on top of the device's OpenGL ES 3 driver.
 */
package com.movtery.zalithlauncher.game.renderer.renderers

import com.movtery.zalithlauncher.game.renderer.RendererInterface

object LTWRenderer : RendererInterface {
    override fun getRendererId(): String = "opengles3_ltw"

    override fun getUniqueIdentifier(): String = "6f1c7a52-3d0b-4c1e-9a57-2b8d4e0f7c31"

    override fun getRendererName(): String = "LTW"

    // Older versions need a compatibility context, which LTW does not provide
    override fun getMinMCVersion(): String = "1.17"

    override fun getRendererEnv(): Lazy<Map<String, String>> = lazy { mapOf("LIBGL_ES" to "3") }

    override fun getDlopenLibrary(): Lazy<List<String>> = lazy { emptyList() }

    override fun getRendererLibrary(): String = "libltw.so"

    override fun getRendererEGL(): String = "libltw.so"
}
