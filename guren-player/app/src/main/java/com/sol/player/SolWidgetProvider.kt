package com.sol.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews

/**
 * Widget da tela inicial (1.5.0): capa, título, artista e
 * anterior/play-pause/próxima. Toque no corpo abre o app.
 * Os botões usam o mesmo receiver da notificação, então controlam a
 * reprodução mesmo com o app em segundo plano.
 */
class SolWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        PlayerManager.init(context)
        // Se o processo morreu, restaura a fila pausada para o widget
        // mostrar a última música (sem tocar sozinho).
        // 2.16.2: com streaming aberto, não restaura a biblioteca
        // por cima dele; o widget reflete o streaming.
        if (PlayerManager.currentSong == null && !StreamControl.active) {
            val pending = goAsync()
            Thread {
                try {
                    val songs = MusicRepository.loadSongs(context)
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        PlayerManager.restorePlaybackState(songs)
                        updateAll(context)
                        pending.finish()
                    }
                } catch (ignored: Throwable) {
                    pending.finish()
                }
            }.start()
        }
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {

        fun updateAll(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, SolWidgetProvider::class.java)
                )
                if (ids.isEmpty()) return
                val views = buildViews(context)
                for (id in ids) manager.updateAppWidget(id, views)
            } catch (ignored: Throwable) { }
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

        fun buildViews(context: Context): RemoteViews {
            SolTheme.applySavedTheme(context)
            val views = RemoteViews(context.packageName, R.layout.widget_sol)
            // Botão play acompanha a cor do tema (1.6.0).
            try {
                views.setInt(R.id.widgetPlayPause, "setColorFilter", SolTheme.accent)
            } catch (ignored: Throwable) { }
            // 2.16.2: streaming aberto manda no widget também;
            // ícone de pause só tocando ou preparando com
            // intenção de tocar (biblioteca e streaming).
            val streaming = StreamControl.active
            val song = if (streaming) null else PlayerManager.currentSong
            views.setTextViewText(
                R.id.widgetTitle,
                if (streaming) {
                    StreamControl.title ?: "Cloud Player"
                } else {
                    song?.title ?: "Cloud Player"
                }
            )
            views.setTextViewText(
                R.id.widgetArtist,
                if (streaming) {
                    StreamControl.artist ?: "Tocando do YouTube"
                } else {
                    song?.artist ?: "Toque para abrir ☀️"
                }
            )
            val showPause = if (streaming) {
                StreamControl.showPause
            } else {
                PlayerManager.showPauseIcon
            }
            views.setImageViewResource(
                R.id.widgetPlayPause,
                if (showPause) R.drawable.ic_pause else R.drawable.ic_play
            )
            // Capa (cache quando já carregada; senão o sol do app).
            var coverSet = false
            if (song != null) {
                try {
                    AlbumArtLoader.loadSync(context, song, 160)?.let {
                        views.setImageViewBitmap(R.id.widgetCover, it)
                        coverSet = true
                    }
                } catch (ignored: Throwable) { }
            }
            if (!coverSet) {
                views.setImageViewResource(R.id.widgetCover, R.drawable.ic_app_icon)
            }
            val openIntent = if (streaming) {
                // Sem CLEAR_TOP: recriar a tela reiniciaria o stream.
                Intent(context, StreamPlayerActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            } else {
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
            }
            views.setOnClickPendingIntent(
                R.id.widgetRoot,
                PendingIntent.getActivity(context, 0, openIntent, pendingFlags())
            )
            views.setOnClickPendingIntent(
                R.id.widgetPrev,
                actionIntent(context, "com.sol.player.ACTION_PREV")
            )
            views.setOnClickPendingIntent(
                R.id.widgetPlayPause,
                actionIntent(context, "com.sol.player.ACTION_PLAY_PAUSE")
            )
            views.setOnClickPendingIntent(
                R.id.widgetNext,
                actionIntent(context, "com.sol.player.ACTION_NEXT")
            )
            return views
        }
    }
}
