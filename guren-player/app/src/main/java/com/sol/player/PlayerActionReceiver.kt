package com.sol.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

class PlayerActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        PlayerManager.init(context)
        val action = intent?.action ?: return
        // 2.16.2: streaming aberto manda no som — comando vai
        // para ele, sem restaurar/tocar a biblioteca por cima.
        if (StreamControl.active) {
            dispatch(action)
            return
        }
        if (PlayerManager.currentSong != null || action == "com.sol.player.ACTION_STOP") {
            dispatch(action)
            return
        }
        // Processo morreu (ex.: toque no widget): restaura a fila
        // pausada da biblioteca e só então executa o comando.
        val pending = goAsync()
        Thread {
            try {
                val songs = MusicRepository.loadSongs(context)
                Handler(Looper.getMainLooper()).post {
                    PlayerManager.restorePlaybackState(songs)
                    dispatch(action)
                    pending.finish()
                }
            } catch (ignored: Throwable) {
                pending.finish()
            }
        }.start()
    }

    private fun dispatch(action: String) {
        if (StreamControl.active) {
            when (action) {
                "com.sol.player.ACTION_PLAY_PAUSE" ->
                    StreamControl.onToggle?.invoke()
                        ?: if (StreamControl.showPause) {
                            StreamControl.onPause?.invoke()
                        } else {
                            StreamControl.onPlay?.invoke()
                        }
                "com.sol.player.ACTION_NEXT" ->
                    StreamControl.onNext?.invoke()
                "com.sol.player.ACTION_PREV" ->
                    StreamControl.onPrev?.invoke()
                "com.sol.player.ACTION_STOP" ->
                    StreamControl.onStop?.invoke()
            }
            return
        }
        when (action) {
            "com.sol.player.ACTION_PLAY_PAUSE" -> PlayerManager.togglePlayPause()
            "com.sol.player.ACTION_NEXT" -> PlayerManager.next()
            "com.sol.player.ACTION_PREV" -> PlayerManager.prev()
            "com.sol.player.ACTION_STOP" -> PlayerManager.stop()
        }
    }
}
