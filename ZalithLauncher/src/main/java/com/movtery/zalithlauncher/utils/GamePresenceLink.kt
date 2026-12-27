package com.movtery.zalithlauncher.utils

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder

/** Game-process side of [GamePresenceService]. Binds at most once per game session. */
class GamePresenceLink(context: Context) {
    private val context = context.applicationContext
    private var bound = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
        override fun onServiceDisconnected(name: ComponentName?) = Unit
    }

    @Synchronized
    fun start(versionName: String) {
        if (bound) return
        val intent = Intent(context, GamePresenceService::class.java)
            .putExtra(GamePresenceService.EXTRA_VERSION, versionName)
        bound = runCatching {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
    }

    @Synchronized
    fun stop() {
        if (!bound) return
        bound = false
        runCatching { context.unbindService(connection) }
    }
}
