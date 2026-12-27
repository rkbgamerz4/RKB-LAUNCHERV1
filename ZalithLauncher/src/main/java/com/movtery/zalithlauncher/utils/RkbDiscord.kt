/*
 * ARVEX Launcher - Discord Rich Presence via the official Discord Social SDK (1.10+).
 *
 * No sign-in: the SDK hands the activity to the Discord app on this device using only the public
 * application ID below. The Discord app must be installed and signed in.
 *
 * Lifecycle: presence exists only while Minecraft runs. GamePresenceService calls gameStarted() at
 * the first rendered frame and gameEnded() when the game process lets go (exit, crash or kill).
 */
package com.movtery.zalithlauncher.utils

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.discord.socialsdk.DiscordSocialSdkInit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object RkbDiscord {
    /** Public application (client) ID of the launcher's Discord application. Not a secret. */
    const val APP_ID = 1555829146490241095L

    private val _status = MutableStateFlow("Starting...")
    /** Human-readable state for the (read-only) settings line. */
    val status: StateFlow<String> = _status

    private val handler = Handler(Looper.getMainLooper())
    private var loaded = false
    private var discordInstalled: Boolean? = null

    private var details = ""
    private var startSeconds = 0L
    private var playing = false

    private val pump = object : Runnable {
        override fun run() {
            if (!loaded) return
            runCatching { nativeRunCallbacks() }
            // Delivers the SDK's callbacks: slower while nothing is being shown
            handler.postDelayed(this, if (playing) 2000L else 500L)
        }
    }

    /** Call from the main activity. Safe to call repeatedly; any failure just disables the feature. */
    fun init(activity: Activity) {
        runCatching {
            DiscordSocialSdkInit.setEngineActivity(activity)
            if (!loaded) {
                System.loadLibrary("rkb_discord")
                nativeInit(APP_ID)
                loaded = true
                // Remove the access token stored by older builds that used the sign-in flow.
                activity.applicationContext.getSharedPreferences("rkb_discord", Context.MODE_PRIVATE).edit().clear().apply()
                nativeCheckInstalled()
                handler.post(pump)
                // Drop anything left over, or publish a game that started before the SDK was ready
                if (playing) sendPresence() else clearPresence()
            }
        }.onFailure {
            loaded = false
            _status.value = "Unavailable on this build/device"
        }
    }

    /** Minecraft drew its first frame. */
    fun gameStarted(versionName: String) {
        playing = true
        details = "Playing Minecraft $versionName".trim()
        startSeconds = System.currentTimeMillis() / 1000
        sendPresence()
    }

    /** The game process ended its session. */
    fun gameEnded() {
        playing = false
        clearPresence()
    }

    private fun clearPresence() {
        if (!loaded) return
        _status.value = "Idle"
        runCatching { nativeClear() }
    }

    private fun sendPresence() {
        if (!playing || !loaded || discordInstalled == false) return
        runCatching { nativeSetPresence(details, "ARVEX Launcher", startSeconds) }
    }

    /** Called from native code (main thread, via RunCallbacks). */
    @JvmStatic
    fun onNativeEvent(type: String, a: String, @Suppress("UNUSED_PARAMETER") b: String) {
        when (type) {
            "installed" -> {
                discordInstalled = a == "true"
                _status.value = if (discordInstalled == true) "Discord app found" else "Discord app not installed"
                if (discordInstalled == true) sendPresence()
            }
            "presence" -> _status.value = if (playing) "Active" else "Idle"
            "error" -> _status.value = "Waiting for the Discord app ($a)"
        }
    }

    @JvmStatic private external fun nativeInit(appId: Long)
    @JvmStatic private external fun nativeCheckInstalled()
    @JvmStatic private external fun nativeSetPresence(details: String, state: String, startSeconds: Long)
    @JvmStatic private external fun nativeRunCallbacks()
    @JvmStatic private external fun nativeClear()
}
