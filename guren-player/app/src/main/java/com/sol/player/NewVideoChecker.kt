package com.sol.player

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Vídeo novo sem trabalho (1.8.0, item 17).
 *
 * Verifica os canais salvos ao abrir o app (com trava de intervalo) e
 * periodicamente em segundo plano via JobScheduler (sem biblioteca
 * externa). Vídeo novo gera notificação com ações Abrir/Baixar MP3;
 * canal marcado "baixar novos automaticamente" baixa sozinho no
 * Wi-Fi, reaproveitando a fila pendente — sem Wi-Fi, espera nela.
 * 1.11.0 (49): regras do canal (Shorts/duração/palavras) valem para
 * automático e avisos, e o formato preferido do canal (áudio/vídeo)
 * define o que o automático baixa, na qualidade das configurações.
 *
 * Cuidados: primeira verificação de um canal é linha de base (não
 * inunda de aviso antigo), vídeo avisado/baixado nunca avisa de novo,
 * o selo NOVO não é consumido pela verificação (quem marca visto é
 * a visita ao canal) e permissão de notificação negada não quebra
 * nada — só não mostra o aviso (lição da 1.7.1).
 */
object NewVideoChecker {

    const val EXTRA_CHANNEL_ID = "extra_channel_id"
    const val EXTRA_VIDEO_ID = "extra_video_id"
    const val EXTRA_VIDEO_TITLE = "extra_video_title"
    const val EXTRA_DOWNLOAD_AUDIO = "extra_download_audio"
    const val EXTRA_OPEN_PANEL = "extra_open_panel"

    private const val CHANNEL_ID = "sol_new_videos_silenciosos"
    private const val CHANNEL_LEGACY = "sol_new_videos"
    private const val JOB_ID = 18017
    private val running = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor()

    /** Agenda a verificação periódica em segundo plano (6 em 6 horas). */
    fun schedule(context: Context) {
        try {
            val scheduler = context.applicationContext
                .getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            // 2.6.0: não reagendar se já existe — reagendar a cada
            // abertura resetava o período de 6h e a verificação em
            // segundo plano quase nunca disparava.
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(
                JOB_ID,
                ComponentName(context.applicationContext, NewVideoJobService::class.java)
            )
                .setPeriodic(6L * 60 * 60 * 1000, 60L * 60 * 1000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        } catch (ignored: Throwable) {
        }
    }

    /**
     * Verifica agora (em segundo plano). Sem [force], respeita o
     * intervalo mínimo entre verificações para não gastar rede/bateria
     * a cada abertura do app.
     */
    fun checkAsync(context: Context, force: Boolean = false) {
        val appContext = context.applicationContext
        val store = NewVideoStore(appContext)
        if (!force && !NewVideoPolicy.shouldCheck(
                store.lastCheckAtMs, System.currentTimeMillis()
            )
        ) {
            return
        }
        if (!running.compareAndSet(false, true)) return
        executor.execute {
            try {
                checkNow(appContext)
            } catch (ignored: Throwable) {
            } finally {
                running.set(false)
            }
        }
    }

    /** Verificação completa e síncrona (chamar fora da UI thread). */
    fun checkNow(context: Context) {
        val appContext = context.applicationContext
        YouTubeClient.initContext(appContext)
        DownloadLog.init(appContext)
        val store = DownloadStore(appContext)
        val seenStore = SeenStore(appContext)
        val newVideoStore = NewVideoStore(appContext)
        val pendingStore = PendingDownloadStore(appContext)
        val channels = try {
            store.loadChannels()
        } catch (ignored: Throwable) {
            emptyList()
        }
        if (channels.isEmpty()) return
        val checkStartedAtMs = System.currentTimeMillis()
        var anyChannelResponded = false

        val onWifi = isOnWifi(appContext)
        val downloadedAudioIds = try {
            store.downloadedAudioIds()
        } catch (ignored: Throwable) {
            emptySet()
        }
        val downloadedVideoIds = try {
            store.downloadedVideoIds()
        } catch (ignored: Throwable) {
            emptySet()
        }
        val rulesStore = ChannelRulesStore(appContext)

        for (channel in channels) {
            val videos = try {
                YouTubeClient.fetchChannelVideos(channel.id)
            } catch (ignored: Throwable) {
                continue // um canal falhar não derruba os outros
            }
            anyChannelResponded = true
            try {
                store.saveVideoCache(channel.id, videos)
            } catch (ignored: Throwable) {
            }
            // 1.11.0 (49): regras do canal valem para automático e
            // avisos — Short/duração/palavra ignorada nem enfileira
            // nem avisa. O selo NOVO não é consumido (seen só muda
            // na linha de base/visita, como antes). Formato
            // preferido do canal define o isAudio do automático.
            val rules = rulesStore.rulesFor(channel.id)
            val preferredIsAudio = rules.preferredFormat != "video"
            val downloadedIds = if (preferredIsAudio) {
                downloadedAudioIds
            } else {
                downloadedVideoIds
            }
            val eligible = videos.filter { video ->
                ChannelRulesOps.skipReason(video, rules) == null
            }
            if (eligible.size < videos.size) {
                DownloadLog.log(
                    "Regras de ${channel.displayName}: " +
                        "${videos.size - eligible.size} vídeo(s) pulado(s) " +
                        "no automático/aviso."
                )
            }
            val decision = NewVideoPolicy.decide(
                videos = eligible,
                seenIds = seenStore.seenIds(channel.id),
                notifiedIds = newVideoStore.notifiedIds(channel.id),
                // Já baixados no formato preferido do canal.
                downloadedAudioIds = downloadedIds,
                lastVisitMillis = seenStore.lastVisit(channel.id),
                alertsEnabled = newVideoStore.alertsEnabled,
                autoDownloadChannel = newVideoStore.isAutoDownload(channel.id),
                onWifi = onWifi
            )
            if (decision.isBaseline) {
                // Linha de base: registra o que já existe sem avisar.
                try {
                    seenStore.markSeen(channel.id, videos.map { it.videoId })
                } catch (ignored: Throwable) {
                }
                continue
            }

            // Download automático: entra na fila pendente (sobrevive a
            // fechar o app) e baixa já se estiver no Wi-Fi.
            // 2.16.2: o que conta p/ o texto do aviso é o que foi
            // REALMENTE enfileirado, não a decisão teórica.
            var enqueuedIds: Set<String> = emptySet()
            // 2.14.0: "Avisar vídeos novos" desligado também para
            // o download automático, como a ajuda promete.
            if (newVideoStore.alertsEnabled &&
                newVideoStore.isAutoDownload(channel.id)
            ) {
                val fresh = eligible.filter { video ->
                    video.videoId !in downloadedIds &&
                        (video.videoId !in seenStore.seenIds(channel.id) ||
                            (seenStore.lastVisit(channel.id) > 0 &&
                                video.publishedAt > seenStore.lastVisit(channel.id)))
                }
                if (fresh.isNotEmpty()) {
                    val merged = pendingStore.addAll(fresh.map { video ->
                        PendingDownload(
                            videoId = video.videoId,
                            title = video.title,
                            isAudio = preferredIsAudio,
                            channelId = channel.id,
                            channelName = channel.displayName,
                            audioQuality = SolSettings.audioQuality(appContext),
                            videoQuality = SolSettings.videoQuality(appContext)
                        )
                    })
                    val mergedIds = merged.map { it.videoId }.toSet()
                    enqueuedIds = fresh.map { it.videoId }
                        .filter { it in mergedIds }.toSet()
                }
            }

            if (decision.toNotify.isNotEmpty()) {
                // 1.10.0: fica salvo na central (sino) mesmo se a
                // notificação do celular for dispensada ou a
                // permissão estiver negada. Dedupe por canal+vídeo;
                // o selo NOVO não é consumido aqui.
                // 2.16.2: só marca como avisado DEPOIS de registrar
                // na central com sucesso; se registrar falhar, a
                // próxima verificação tenta avisar de novo.
                val recorded = decision.toNotify.filter { video ->
                    SolNotify.recordNewVideo(appContext, channel, video)
                }
                if (recorded.isNotEmpty()) {
                    newVideoStore.markNotified(
                        channel.id, recorded.map { it.videoId }
                    )
                    // "Baixando" só se realmente enfileirado, no
                    // Wi-Fi e sem pausa; enfileirado esperando vira
                    // "na fila", nunca "baixando".
                    // O texto fala do primeiro vídeo: é ele que
                    // precisa estar enfileirado p/ dizer "baixando".
                    val firstEnqueued =
                        recorded.first().videoId in enqueuedIds
                    val paused = DownloadQueueManager
                        .loadPaused(appContext)
                    // 2.8.0: sem banner no topo (duplicava a
                    // notificação do celular). Central + celular.
                    notifyNewVideos(
                        appContext, channel, recorded,
                        autoDownloaded = firstEnqueued && onWifi && !paused,
                        autoQueued = firstEnqueued && (!onWifi || paused),
                        autoIsAudio = preferredIsAudio
                    )
                }
            }
        }

        // Falha total de rede não consome o intervalo: a próxima
        // abertura tenta de novo em vez de esperar o intervalo.
        if (anyChannelResponded) {
            newVideoStore.lastCheckAtMs = checkStartedAtMs
        }

        // Baixa o que estiver pendente de canais automáticos (desta
        // verificação ou de uma anterior sem Wi-Fi), só no Wi-Fi.
        if (onWifi) {
            downloadAutoPending(appContext, store, pendingStore, newVideoStore)
            // Fila pausada por Só Wi-Fi também retoma quando o Wi-Fi volta.
            DownloadQueueManager.resumeIfPending(appContext)
        }
    }

    private fun downloadAutoPending(
        context: Context,
        store: DownloadStore,
        pendingStore: PendingDownloadStore,
        newVideoStore: NewVideoStore
    ) {
        val autoIds = newVideoStore.autoDownloadIds()
        if (autoIds.isEmpty()) return
        // 49: só o formato preferido de cada canal automático entra
        // aqui; pendente manual de outro formato fica para o serviço.
        val rulesStore = ChannelRulesStore(context)
        val pending = pendingStore.load().filter { item ->
            item.channelId in autoIds &&
                item.isAudio == (rulesStore.rulesFor(item.channelId)
                    .preferredFormat != "video")
        }
        if (pending.isEmpty()) return
        val channels = try {
            store.loadChannels()
        } catch (ignored: Throwable) {
            emptyList()
        }
        var downloaderChannels = channels
        for (item in pending) {
            downloaderChannels = ephemeralChannels(
                downloaderChannels,
                ChannelInfo(item.channelId, item.channelName.ifBlank { "Canal" })
            )
        }
        // Nunca dois downloads ao mesmo tempo: se a fila do serviço
        // está rodando, ela mesma processa estes pendentes.
        if (DownloadQueueManager.state.running) return
        if (!DownloadQueueManager.externalRunning.compareAndSet(false, true)) {
            return
        }
        fun stillPending(item: PendingDownload): Boolean =
            pendingStore.load().any {
                it.videoId == item.videoId && it.isAudio == item.isAudio
            }
        try {
        for (item in pending) {
            if (!isOnWifi(context)) break // Wi-Fi caiu: resto espera na fila
            // 2.16.2: reconferir antes de CADA item — cancelado
            // não baixa nem avisa concluído; pausado/cancelar-tudo
            // para o automático igual à fila do serviço.
            if (DownloadQueueManager.cancelAllRequested) break
            if (DownloadQueueManager.loadPaused(context)) break
            if (!stillPending(item)) continue
            if (store.isDownloaded(item.videoId, item.isAudio)) {
                pendingStore.remove(item.videoId, item.isAudio)
                continue
            }
            // Downloader novo por item: cancelamento de um item
            // não contamina o próximo. Registrado no gerenciador
            // para pausar/cancelar alcançarem o automático.
            val downloader = Downloader(context, downloaderChannels)
            DownloadQueueManager.externalCurrentItem = item
            DownloadQueueManager.currentDownloader = downloader
            try {
                val result = downloader.download(
                    item.videoId, item.isAudio,
                    audioQuality = item.audioQuality.ifBlank {
                        SolSettings.audioQuality(context)
                    },
                    videoQuality = if (item.videoQuality > 0) {
                        item.videoQuality
                    } else {
                        SolSettings.videoQuality(context)
                    }
                ) { _, _ -> }
                // Cancelou/pausou bem no fim: não marca nem avisa
                // concluído. Pausado mantém o item pendente.
                DownloadQueueManager.consumePauseInterrupt(item)
                if (DownloadQueueManager.cancelAllRequested ||
                    !stillPending(item)
                ) {
                    pendingStore.remove(item.videoId, item.isAudio)
                    continue
                }
                if (DownloadQueueManager.loadPaused(context)) break
                store.markDownloaded(
                    item.videoId, item.isAudio,
                    fileName = result.fileName,
                    relativePath = result.relativePath,
                    title = result.title,
                    channelName = result.channelName,
                    sizeBytes = result.sizeBytes,
                    formatLabel = result.formatLabel
                )
                pendingStore.remove(item.videoId, item.isAudio)
                DownloadLog.log(
                    "Download automático: \"${result.title}\" de " +
                        "${item.channelName} baixado no Wi-Fi"
                )
                // Central + notificação do celular (sem banner).
                SolNotify.downloadDone(
                    context, item, result.title, result.channelName
                )
                if (item.isAudio) {
                    LyricsFetcher.fetchAfterDownload(
                        context, result.title, result.channelName
                    )
                }
            } catch (e: CancelledException) {
                val wasPause = DownloadQueueManager
                    .consumePauseInterrupt(item)
                if (wasPause || DownloadQueueManager.pausedByUser) {
                    // Pausa: item e parciais ficam; para o lote se
                    // continua pausado, segue se já retomou.
                    if (DownloadQueueManager.loadPaused(context)) break
                    continue
                }
                if (DownloadQueueManager.cancelAllRequested) break
                // Cancelado individualmente: já saiu da fila, sem
                // aviso; o próximo item segue normalmente.
                continue
            } catch (ignored: Throwable) {
                // Fica na fila pendente para a próxima verificação.
                // Se foi cancelado no meio, não fica nada p/ avisar.
                if (DownloadQueueManager.cancelAllRequested) break
            } finally {
                if (DownloadQueueManager.externalCurrentItem == item) {
                    DownloadQueueManager.externalCurrentItem = null
                }
                if (DownloadQueueManager.currentDownloader === downloader) {
                    DownloadQueueManager.currentDownloader = null
                }
            }
        }
        } finally {
            DownloadQueueManager.externalRunning.set(false)
            // O que tiver sido enfileirado enquanto baixava retoma já.
            DownloadQueueManager.resumeIfPending(context)
        }
    }

    private fun isOnWifi(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
                as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } catch (ignored: Throwable) {
            false
        }
    }

    private fun notifyNewVideos(
        context: Context,
        channel: ChannelInfo,
        videos: List<VideoItem>,
        autoDownloaded: Boolean,
        autoQueued: Boolean = false,
        autoIsAudio: Boolean = true
    ) {
        // Notificação negada não quebra nada: só não mostra.
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // 2.16.3: silencioso, só gaveta + central —
                // nunca som/vibração/espiar sobre outro app.
                // Canal antigo DEFAULT apagado (importância de
                // canal criado não rebaixa no mesmo id).
                try {
                    manager.deleteNotificationChannel(CHANNEL_LEGACY)
                } catch (ignored: Throwable) {
                }
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Vídeos novos dos canais",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Vídeo novo nos seus canais — " +
                            "silencioso, só na gaveta"
                        setSound(null, null)
                        enableVibration(false)
                    }
                )
            }
            SolTheme.applySavedTheme(context)
            val first = videos.first()
            val title = if (videos.size == 1) {
                "Vídeo novo em ${channel.displayName} ✨"
            } else {
                "${videos.size} vídeos novos em ${channel.displayName} ✨"
            }
            val format = if (autoIsAudio) "MP3" else "MP4"
            val text = when {
                autoDownloaded ->
                    "${first.cleanTitle} — baixando o $format no Wi-Fi"
                autoQueued ->
                    "${first.cleanTitle} — na fila para baixar o " +
                        "$format no Wi-Fi"
                else -> first.cleanTitle
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    PendingIntent.FLAG_IMMUTABLE
                } else 0
            fun openIntent(download: Boolean): PendingIntent {
                val intent = Intent(context, DownloadActivity::class.java).apply {
                    this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(EXTRA_CHANNEL_ID, channel.id)
                    putExtra(EXTRA_VIDEO_ID, first.videoId)
                    putExtra(EXTRA_VIDEO_TITLE, first.title)
                    putExtra(EXTRA_DOWNLOAD_AUDIO, download)
                }
                return PendingIntent.getActivity(
                    context,
                    (channel.id + if (download) ":dl" else ":open").hashCode(),
                    intent, flags
                )
            }
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_sparkles)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(openIntent(download = false))
                .setAutoCancel(true)
                .setPriority(Notification.PRIORITY_LOW)
                .setOnlyAlertOnce(true)
                .setColor(SolTheme.accent)
                .addAction(
                    R.drawable.ic_download, "Baixar MP3",
                    openIntent(download = true)
                )
                .build()
            manager.notify(
                2000 + (channel.id.hashCode() and 0x3FFFF), notification
            )
        } catch (ignored: Throwable) {
        }
    }
}

/** Verificação periódica em segundo plano (JobScheduler, sem libs). */
class NewVideoJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        Thread {
            try {
                NewVideoChecker.checkNow(applicationContext)
            } catch (ignored: Throwable) {
            } finally {
                jobFinished(params, false)
            }
        }.start()
        return true // trabalho assíncrono em andamento
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}
