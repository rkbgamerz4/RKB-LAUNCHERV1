package com.movtery.zalithlauncher.utils

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

/**
 * Runs in the launcher process. The game process binds here once Minecraft draws its first frame.
 * Android calls [onUnbind] when that binding goes away, whether the game exits, crashes or is killed,
 * so no polling is needed to clear Discord Rich Presence.
 */
class GamePresenceService : Service() {
    override fun onBind(intent: Intent?): IBinder {
        RkbDiscord.gameStarted(intent?.getStringExtra(EXTRA_VERSION).orEmpty())
        return Binder()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        RkbDiscord.gameEnded()
        return false
    }

    companion object {
        const val EXTRA_VERSION = "version"
    }
}
