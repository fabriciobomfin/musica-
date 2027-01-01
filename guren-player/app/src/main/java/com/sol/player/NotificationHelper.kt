package com.sol.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Notificação de reprodução estilo Spotify (1.6.0).
 *
 * A peça que faltava era a MediaSession: sem o token ligado ao
 * MediaStyle, o Android mostrava uma notificação comum (ícone pequeno,
 * título cortado, sem capa nem progresso) e nada na tela de bloqueio.
 * Agora: sessão ativa com metadados/capa/estado, visibilidade pública,
 * categoria transport, capa grande, ações anterior/play-pause/próxima
 * (compactas) + parar, e cor de destaque do tema.
 */
object NotificationHelper {
    const val CHANNEL_ID = "sol_player_channel"
    const val NOTIFICATION_ID = 1001

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Reprodução",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Controles do player de música"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun pendingFlags(): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE
            } else 0

    private fun actionIntent(context: Context, action: String): PendingIntent {
        val intent = Intent(context, PlayerActionReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context, action.hashCode(), intent, pendingFlags()
        )
    }

    fun buildNotification(context: Context): Notification {
        createChannel(context)
        SolTheme.applySavedTheme(context)
        // 2.16.2: com streaming aberto, a mesma notificação
        // (uma só) reflete o streaming — nunca anuncia a
        // biblioteca pausada como tocando. Ícone de pause só
        // tocando ou preparando com intenção de tocar.
        val streaming = StreamControl.active
        val song = if (streaming) null else PlayerManager.currentSong
        val title = if (streaming) {
            StreamControl.title ?: "Cloud Player"
        } else {
            song?.title ?: "Cloud Player"
        }
        val artist = if (streaming) {
            StreamControl.artist ?: "Tocando do YouTube"
        } else {
            song?.artist ?: "Nenhuma música tocando"
        }
        val showPause = if (streaming) {
            StreamControl.showPause
        } else {
            PlayerManager.showPauseIcon
        }

        val openIntent = if (streaming) {
            // Sem CLEAR_TOP: recriar a tela reiniciaria o stream.
            Intent(context, StreamPlayerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        } else {
            Intent(context, PlayerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        }
        val contentIntent = PendingIntent.getActivity(
            context, 0, openIntent, pendingFlags()
        )
        val playPauseIcon = if (showPause) {
            R.drawable.ic_pause
        } else {
            R.drawable.ic_play
        }
        val playPauseLabel = if (showPause) "Pausar" else "Tocar"

        val builder = Notification.Builder(context, CHANNEL_ID)
            // Ícone pequeno monocromático (nota branca).
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle(title)
            .setContentText(artist)
            .setSubText(song?.album)
            .setContentIntent(contentIntent)
            .setDeleteIntent(actionIntent(context, "com.sol.player.ACTION_STOP"))
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColor(SolTheme.accent)
            .setOngoing(showPause)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(
                R.drawable.ic_prev, "Anterior",
                actionIntent(context, "com.sol.player.ACTION_PREV")
            )
            .addAction(
                playPauseIcon, playPauseLabel,
                actionIntent(context, "com.sol.player.ACTION_PLAY_PAUSE")
            )
            .addAction(
                R.drawable.ic_next, "Próxima",
                actionIntent(context, "com.sol.player.ACTION_NEXT")
            )
            .addAction(
                R.drawable.ic_close, "Parar",
                actionIntent(context, "com.sol.player.ACTION_STOP")
            )
        // Capa grande só do cache (2.0.0): decodificar aqui travava
        // a thread principal a cada troca de música; a sessão de
        // mídia carrega em segundo plano e republica com a capa.
        if (song != null) {
            try {
                AlbumArtLoader.cached(context, song, 512)?.let {
                    builder.setLargeIcon(it)
                }
            } catch (ignored: Throwable) { }
        }
        val style = Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
        MediaSessionManager.token()?.let { style.setMediaSession(it) }
        builder.setStyle(style)
        return builder.build()
    }

    /** Republicar a notificação (ex.: capa terminou de carregar). */
    fun refresh(context: Context) {
        if (PlayerManager.currentSong == null && !StreamControl.active) return
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(context))
        } catch (ignored: Throwable) { }
    }

    fun cancel(context: Context) {
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
            manager.cancel(NOTIFICATION_ID)
        } catch (ignored: Throwable) { }
    }
}
