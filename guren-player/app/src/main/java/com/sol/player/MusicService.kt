package com.sol.player

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Serviço em primeiro plano da reprodução. Tipo mediaPlayback
 * (Android 14) declarado no manifest e passado ao startForeground.
 * Pausado, a notificação continua controlável como a do Spotify;
 * parar de vez remove a notificação e desativa a sessão.
 */
class MusicService : Service() {

    companion object {
        const val ACTION_UPDATE = "com.sol.player.ACTION_UPDATE"
    }

    private val listener = object : PlayerManager.Listener {
        override fun onSongChanged(song: Song?) { refreshNotification() }
        override fun onPlayStateChanged(isPlaying: Boolean) { refreshNotification() }
        override fun onProgress(position: Int, duration: Int) { }
    }

    override fun onCreate() {
        super.onCreate()
        PlayerManager.init(this)
        PlayerManager.addListener(listener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationHelper.buildNotification(this)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NotificationHelper.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                @Suppress("DEPRECATION")
                startForeground(NotificationHelper.NOTIFICATION_ID, notification)
            }
        } catch (ignored: Throwable) {
            try {
                @Suppress("DEPRECATION")
                startForeground(NotificationHelper.NOTIFICATION_ID, notification)
            } catch (ignored2: Throwable) { }
        }
        return START_NOT_STICKY
    }

    private fun refreshNotification() {
        NotificationHelper.refresh(this)
    }

    override fun onDestroy() {
        PlayerManager.removeListener(listener)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (ignored: Throwable) { }
        NotificationHelper.cancel(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
