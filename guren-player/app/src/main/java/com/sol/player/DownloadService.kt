package com.sol.player

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Download em segundo plano (1.10.0).
 *
 * Antes, baixar prendia o Fabricio num diálogo modal olhando a
 * porcentagem. Agora apertar "baixar" só enfileira: um serviço em
 * primeiro plano (tipo dataSync) processa a fila persistida um item
 * por vez, com notificação de progresso e ação Cancelar, enquanto
 * ele usa o app, sai da tela ou deixa o app em segundo plano.
 *
 * A fila é a mesma PendingDownloadStore de sempre: se o processo
 * morrer no meio, o que faltou continua guardado e retoma ao abrir
 * o app (ou ao enfileirar de novo). Só Wi-Fi pausa entre itens sem
 * perder nada; duplicada já baixada/equivalente pula como no lote
 * antigo (exceto item com force, confirmado pelo usuário).
 *
 * Limite honesto: se ele forçar a parada do app nas configurações
 * do Android, o sistema impede qualquer retomada sozinha até ele
 * abrir o app de novo — a fila continua salva para esse momento.
 */
object DownloadQueueManager {

    data class State(
        val running: Boolean = false,
        val current: PendingDownload? = null,
        val stage: String = "",
        val percent: Int = 0,
        /** Itens esperando depois do atual. */
        val queued: Int = 0,
        val pausedWifi: Boolean = false,
        /** 63: fila pausada pelo usuário (não baixa nada até retomar). */
        val pausedByUser: Boolean = false
    )

    @Volatile
    var state: State = State()
        private set

    private val listeners = CopyOnWriteArraySet<(State) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var currentDownloader: Downloader? = null

    @Volatile
    var cancelAllRequested = false

    /** Download automático do verificador rodando fora do serviço. */
    val externalRunning = AtomicBoolean(false)

    /**
     * Item do download automático em andamento (fora do serviço),
     * para pausar/cancelar alcançarem ele igual ao item do serviço.
     */
    @Volatile
    var externalCurrentItem: PendingDownload? = null

    /**
     * 2.16.2: intenção capturada no momento em que a pausa
     * interrompe um item. Pausar e retomar rápido mudava
     * [pausedByUser] de volta para false antes de o worker ler o
     * cancelamento, e a pausa virava cancelamento destrutivo
     * (item removido e parciais apagados). Quem interrompe por
     * pausa registra aqui QUAL item foi interrompido; quem recebe
     * o CancelledException consome este registro em vez de reler
     * o estado atual da pausa. Cancelamento explícito posterior
     * limpa o registro (a última intenção do usuário manda).
     */
    @Volatile
    private var pauseInterruptedVideoId: String? = null

    @Volatile
    private var pauseInterruptedIsAudio: Boolean = true

    private fun notePauseInterrupt(item: PendingDownload?) {
        pauseInterruptedVideoId = item?.videoId
        pauseInterruptedIsAudio = item?.isAudio ?: true
    }

    private fun clearPauseInterrupt(videoId: String, isAudio: Boolean) {
        if (pauseInterruptedVideoId == videoId &&
            pauseInterruptedIsAudio == isAudio
        ) {
            pauseInterruptedVideoId = null
        }
    }

    private fun clearAnyPauseInterrupt() {
        pauseInterruptedVideoId = null
    }

    /**
     * True (uma vez só) se [item] foi interrompido por pausa —
     * mesmo que ele já tenha retomado a fila desde então.
     */
    fun consumePauseInterrupt(item: PendingDownload): Boolean {
        if (pauseInterruptedVideoId == item.videoId &&
            pauseInterruptedIsAudio == item.isAudio
        ) {
            pauseInterruptedVideoId = null
            return true
        }
        return false
    }

    /**
     * 63: pausa da fila pelo usuário. Persistida: fechar e abrir o
     * app não retoma sozinho o que ele mandou pausar.
     */
    @Volatile
    var pausedByUser: Boolean = false
        private set

    private fun pausePrefs(context: Context) =
        context.applicationContext.getSharedPreferences(
            "sol_player_pending_downloads", Context.MODE_PRIVATE
        )

    fun loadPaused(context: Context): Boolean {
        pausedByUser = try {
            pausePrefs(context).getBoolean("queue_paused", false)
        } catch (ignored: Throwable) {
            false
        }
        return pausedByUser
    }

    /**
     * Pausa a fila: o download atual é interrompido de forma limpa
     * (os parciais ficam guardados e o item continua na fila para
     * retomar de onde parou, item 50) e nenhum outro começa.
     */
    fun pauseQueue(context: Context) {
        pausedByUser = true
        try {
            pausePrefs(context).edit()
                .putBoolean("queue_paused", true).apply()
        } catch (ignored: Throwable) {
        }
        // Captura a intenção ANTES de cancelar: retomar rápido
        // não pode transformar esta pausa em cancelamento.
        notePauseInterrupt(state.current ?: externalCurrentItem)
        currentDownloader?.keepPartialsOnCancel = true
        currentDownloader?.cancelled = true
        val queued = try {
            PendingDownloadStore(context.applicationContext).load().size
        } catch (ignored: Throwable) {
            state.queued
        }
        emit(
            state.copy(
                running = false, current = null, stage = "",
                percent = 0, queued = queued, pausedByUser = true
            )
        )
    }

    /**
     * Retoma a fila pausada pelo usuário. NÃO limpa o registro de
     * interrupção por pausa: o worker ainda pode estar recebendo
     * o cancelamento da pausa e precisa saber que foi pausa.
     */
    fun resumeQueue(context: Context) {
        pausedByUser = false
        try {
            pausePrefs(context).edit()
                .putBoolean("queue_paused", false).apply()
        } catch (ignored: Throwable) {
        }
        emit(state.copy(pausedByUser = false))
        resumeIfPending(context)
    }

    /** 63: item esperando vira o próximo (não interrompe o atual). */
    fun moveToFront(context: Context, videoId: String, isAudio: Boolean) {
        val current = state.current
        val moved = PendingDownloadStore(context.applicationContext)
            .moveToFront(
                videoId, isAudio,
                if (state.running) current?.videoId else null,
                if (state.running) current?.isAudio else null
            )
        emit(state.copy(queued = moved.size))
    }

    fun addListener(listener: (State) -> Unit) {
        listeners.add(listener)
        mainHandler.post { listener(state) }
    }

    fun removeListener(listener: (State) -> Unit) {
        listeners.remove(listener)
    }

    fun emit(newState: State) {
        state = newState
        mainHandler.post {
            for (listener in listeners) {
                try {
                    listener(newState)
                } catch (ignored: Throwable) {
                }
            }
        }
    }

    fun isOnWifi(context: Context): Boolean {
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

    fun wifiBlocked(context: Context): Boolean =
        WifiPolicy.shouldBlock(SolSettings.wifiOnly(context), isOnWifi(context))

    /**
     * Enfileira e já volta: quem chama não espera nada. Devolve
     * quantos itens novos entraram (repetido já na fila não duplica).
     */
    fun enqueue(context: Context, items: List<PendingDownload>): Int {
        if (items.isEmpty()) return 0
        val appContext = context.applicationContext
        val store = PendingDownloadStore(appContext)
        val before = store.load().size
        val merged = store.addAll(items)
        val added = (merged.size - before).coerceAtLeast(0)
        cancelAllRequested = false
        if (loadPaused(appContext)) {
            emit(
                state.copy(queued = merged.size, pausedByUser = true)
            )
        } else if (wifiBlocked(appContext)) {
            emit(
                state.copy(
                    queued = merged.size,
                    pausedWifi = true
                )
            )
        } else {
            startService(appContext)
        }
        return added
    }

    /** Retoma a fila guardada (abrir o app, Wi-Fi voltou, etc.). */
    fun resumeIfPending(context: Context) {
        val appContext = context.applicationContext
        val pending = try {
            PendingDownloadStore(appContext).load()
        } catch (ignored: Throwable) {
            emptyList()
        }
        if (pending.isEmpty()) return
        if (state.running) return
        if (loadPaused(appContext)) {
            emit(
                state.copy(queued = pending.size, pausedByUser = true)
            )
            return
        }
        if (wifiBlocked(appContext)) {
            emit(state.copy(queued = pending.size, pausedWifi = true))
            return
        }
        cancelAllRequested = false
        startService(appContext)
    }

    fun startService(context: Context) {
        val appContext = context.applicationContext
        try {
            val intent = Intent(appContext, DownloadService::class.java)
                .setAction(DownloadService.ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(intent)
            } else {
                appContext.startService(intent)
            }
        } catch (ignored: Throwable) {
            // Android barrou iniciar em segundo plano (ex.: job sem
            // exemption): a fila fica guardada e retoma ao abrir o app.
            DownloadLog.log(
                "Serviço de download não iniciou agora; fila guardada."
            )
        }
    }

    /** Cancela só este item (atual ou esperando na fila). */
    fun cancelItem(context: Context, videoId: String, isAudio: Boolean) {
        // Cancelamento explícito manda sobre uma pausa anterior
        // ainda não consumida pelo worker.
        clearPauseInterrupt(videoId, isAudio)
        val current = state.current
        val external = externalCurrentItem
        val isCurrent = (current != null && current.videoId == videoId &&
            current.isAudio == isAudio) ||
            (external != null && external.videoId == videoId &&
                external.isAudio == isAudio)
        if (isCurrent) {
            // O Downloader apaga os parciais ao receber o cancelamento
            // (50); apagar aqui no meio da escrita seria corrida.
            currentDownloader?.keepPartialsOnCancel = false
            currentDownloader?.cancelled = true
        } else {
            // Esperando na fila: ninguém está escrevendo, limpa já.
            Downloader.clearPartsForVideo(
                context.applicationContext, videoId, isAudio
            )
        }
        val remaining = PendingDownloadStore(context.applicationContext)
            .remove(videoId, isAudio)
        emit(state.copy(queued = remaining.size))
    }

    /** Cancela o atual e limpa a fila inteira. */
    fun cancelAll(context: Context) {
        clearAnyPauseInterrupt()
        cancelAllRequested = true
        pausedByUser = false
        try {
            pausePrefs(context).edit()
                .putBoolean("queue_paused", false).apply()
        } catch (ignored: Throwable) {
        }
        currentDownloader?.keepPartialsOnCancel = false
        currentDownloader?.cancelled = true
        val store = PendingDownloadStore(context.applicationContext)
        val current = state.current ?: externalCurrentItem
        for (item in store.load()) {
            if (current != null && item.videoId == current.videoId &&
                item.isAudio == current.isAudio
            ) {
                continue // atual: o Downloader limpa ao cancelar
            }
            Downloader.clearPartsForVideo(
                context.applicationContext, item.videoId, item.isAudio
            )
        }
        store.clear()
        emit(state.copy(queued = 0))
    }

    fun cancelCurrent() {
        clearAnyPauseInterrupt()
        currentDownloader?.keepPartialsOnCancel = false
        currentDownloader?.cancelled = true
    }
}

class DownloadService : Service() {

    companion object {
        const val ACTION_START = "com.sol.player.action.DOWNLOAD_START"
        const val ACTION_CANCEL_CURRENT =
            "com.sol.player.action.DOWNLOAD_CANCEL_CURRENT"
        const val ACTION_CANCEL_ALL =
            "com.sol.player.action.DOWNLOAD_CANCEL_ALL"
        const val NOTIFICATION_ID = 1002

        /** HTTP transitório: retry automático com espera crescente. */
        private val TRANSIENT_HTTP_CODES = setOf(429, 500, 502, 503)
        private val TRANSIENT_HTTP_REGEX =
            Regex("""\b(429|500|502|503)\b""")
    }

    private val workerRunning = AtomicBoolean(false)

    /**
     * 2.16.2: trava do ciclo de vida do worker. Enfileirar entre
     * o fim de processQueue() e workerRunning=false perdia o
     * wakeup (o onStartCommand via worker "rodando" e o finally
     * parava o serviço com item pendente). O worker só desliga
     * depois de reler a fila sob esta trava; um start que chega
     * com worker vivo marca [restartRequested] e o worker relê a
     * fila antes de sair. [latestStartId] evita o stopSelf de um
     * worker velho matar um start mais novo.
     */
    private val workerLock = Any()
    private var restartRequested = false
    private var latestStartId = 0

    @Volatile
    private var lastNotificationAt = 0L
    @Volatile
    private var lastNotificationPercent = -1

    override fun onCreate() {
        super.onCreate()
        YouTubeClient.initContext(applicationContext)
        DownloadLog.init(applicationContext)
        SolNotify.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_CURRENT -> DownloadQueueManager.cancelCurrent()
            ACTION_CANCEL_ALL -> DownloadQueueManager.cancelAll(this)
        }
        // startForeground rápido (exigência do Android ao iniciar
        // como foreground service), mesmo se for só um cancelamento.
        startForegroundWith(buildProgressNotification())
        val startWorker = synchronized(workerLock) {
            latestStartId = startId
            if (workerRunning.get()) {
                // Worker vivo relê a fila antes de sair (wakeup
                // não se perde mesmo se ele já estava terminando).
                restartRequested = true
                false
            } else {
                workerRunning.set(true)
                true
            }
        }
        if (startWorker) {
            Thread { runWorker() }.start()
        }
        // Se o sistema matar e recriar o serviço, a fila persistida
        // continua de onde parou. Forçar parada nas configurações
        // impede isso até reabrir o app (limite do Android).
        return START_STICKY
    }

    /**
     * Roda a fila e, antes de desligar, relê os pendentes: item
     * enfileirado enquanto o worker terminava recomeça aqui em
     * vez de ficar parado esperando o próximo abrir do app.
     * Não reinicia se a fila parou por pausa/Só Wi-Fi/cancelar
     * tudo, nem se processQueue lançou (repetir o mesmo erro em
     * laço não ajuda), nem duas vezes seguidas para a mesma
     * cabeça de fila sem progresso.
     */
    private fun runWorker() {
        var lastRestartHead: String? = null
        while (true) {
            var completedNormally = false
            try {
                processQueue()
                completedNormally = true
            } catch (ignored: Throwable) {
            }
            // A releitura da fila e a decisão de desligar acontecem
            // sob a mesma trava do onStartCommand: ou o start novo
            // marca restartRequested antes (e a releitura já vê o
            // item enfileirado), ou ele encontra workerRunning=false
            // depois e sobe um worker novo. Sem janela perdida.
            var pending: List<PendingDownload> = emptyList()
            val stopId = synchronized(workerLock) {
                pending = try {
                    PendingDownloadStore(this).load()
                } catch (ignored: Throwable) {
                    emptyList()
                }
                val head = pending.firstOrNull()?.let {
                    "${it.videoId}:${it.isAudio}:${pending.size}"
                }
                val actionable = completedNormally &&
                    pending.isNotEmpty() &&
                    !DownloadQueueManager.cancelAllRequested &&
                    !DownloadQueueManager.loadPaused(this) &&
                    !DownloadQueueManager.wifiBlocked(this) &&
                    head != lastRestartHead
                if (actionable) {
                    restartRequested = false
                    lastRestartHead = head
                    -1 // continua rodando
                } else {
                    restartRequested = false
                    workerRunning.set(false)
                    latestStartId
                }
            }
            if (stopId < 0) continue
            // Só anuncia parado se nenhum worker novo assumiu.
            if (!workerRunning.get()) {
                DownloadQueueManager.emit(
                    DownloadQueueManager.State(
                        running = false,
                        queued = pending.size,
                        pausedWifi = pending.isNotEmpty() &&
                            DownloadQueueManager.wifiBlocked(this),
                        pausedByUser =
                            DownloadQueueManager.loadPaused(this)
                    )
                )
                stopForegroundCompat()
            }
            // stopSelf(startId): se um start mais novo chegou
            // depois, o Android ignora este pedido antigo.
            stopSelf(stopId)
            return
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundWith(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (ignored: Throwable) {
            try {
                @Suppress("DEPRECATION")
                startForeground(NOTIFICATION_ID, notification)
            } catch (ignored2: Throwable) {
            }
        }
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (ignored: Throwable) {
        }
    }

    private fun pendingFlags(): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE
            } else 0

    private fun buildProgressNotification(): Notification {
        SolNotify.ensureChannels(this)
        SolTheme.applySavedTheme(this)
        val state = DownloadQueueManager.state
        val current = state.current
        val title = when {
            state.pausedWifi -> "Download pausado — esperando Wi-Fi 📶"
            current != null && current.isAudio &&
                current.audioQuality == DownloadQuality.AUDIO_ORIGINAL ->
                "Baixando áudio original"
            current != null && current.isAudio -> "Baixando áudio MP3"
            current != null -> "Baixando vídeo MP4"
            else -> "Baixando…"
        }
        val name = current?.let {
            cleanTitle(it.title, it.channelName).ifBlank { it.title }
        } ?: ""
        val queuedText = when {
            state.queued <= 0 -> ""
            state.queued == 1 -> " • mais 1 na fila"
            else -> " • mais ${state.queued} na fila"
        }
        val text = when {
            state.pausedWifi ->
                "O que faltou ficou guardado e continua no Wi-Fi."
            name.isNotBlank() ->
                "$name — ${state.stage} ${state.percent}%$queuedText"
            else -> "Preparando…"
        }
        val openIntent = Intent(this, DownloadActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val cancelIntent = Intent(this, DownloadService::class.java)
            .setAction(ACTION_CANCEL_CURRENT)
        val cancelAllIntent = Intent(this, DownloadService::class.java)
            .setAction(ACTION_CANCEL_ALL)
        val builder = Notification.Builder(this, SolNotify.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(
                PendingIntent.getActivity(this, 1002, openIntent, pendingFlags())
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setColor(SolTheme.accent)
            .setProgress(100, state.percent.coerceIn(0, 100), current == null)
            .addAction(
                R.drawable.ic_close, "Cancelar esta",
                PendingIntent.getService(
                    this, 1003, cancelIntent, pendingFlags()
                )
            )
            .addAction(
                R.drawable.ic_close, "Cancelar fila",
                PendingIntent.getService(
                    this, 1004, cancelAllIntent, pendingFlags()
                )
            )
        return builder.build()
    }

    private fun updateProgressNotification(force: Boolean = false) {
        val now = System.currentTimeMillis()
        val percent = DownloadQueueManager.state.percent
        if (!force && percent == lastNotificationPercent &&
            now - lastNotificationAt < 800L
        ) {
            return
        }
        if (!force && now - lastNotificationAt < 350L) return
        lastNotificationAt = now
        lastNotificationPercent = percent
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE)
                as android.app.NotificationManager
            manager.notify(NOTIFICATION_ID, buildProgressNotification())
        } catch (ignored: Throwable) {
        }
    }

    /** Identifica título/canal dono de um link colado sem dono. */
    private fun resolveVideoOwner(videoId: String): PlayerData? {
        try {
            return NewPipeSupport.fetchPlayerInfo(videoId, applicationContext)
        } catch (ignored: Throwable) {
        }
        for (clientIndex in YouTubeClient.CLIENTS.indices.take(3)) {
            try {
                return YouTubeClient.fetchPlayerRaw(videoId, clientIndex)
            } catch (ignored: Throwable) {
            }
        }
        return null
    }

    // -------------------------------------------------- 50 retomada

    private enum class RetryWait { RETRY, ABORTED, PAUSED_WIFI, PAUSED_USER }

    /**
     * Falha transitória (vale tentar de novo sozinho): rede/sem
     * conexão e HTTP 429/500/502/503 do servidor. Bloqueio do
     * YouTube (bot check/403: insistir só piora), falta de espaço
     * e outras falhas (conversão, formato) não retentam. A
     * mensagem agregada da rotação mistura as causas, então
     * bot/403/sem-espaço vetam o retry automático.
     */
    private fun isNetworkFailure(t: Throwable): Boolean {
        val msg = (t.message ?: "").lowercase()
        if (msg.contains("bot") || msg.contains("403") ||
            msg.contains("não é um robô") || msg.contains("nao e um robo") ||
            msg.contains("sem espaço") || msg.contains("sem espaco") ||
            msg.contains("no space")
        ) {
            return false
        }
        val httpCode = (t as? DownloadException)?.httpCode ?: 0
        if (httpCode in TRANSIENT_HTTP_CODES) return true
        if (TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return true
        return msg.contains("sem conexão") || msg.contains("sem conexao") ||
            msg.contains("falha de conexão") || msg.contains("falha de conexao") ||
            msg.contains("confira sua internet") ||
            msg.contains("confira a internet") ||
            msg.contains("timeout") || msg.contains("unknownhost") ||
            msg.contains("connectexception") || msg.contains("sockettimeout") ||
            msg.contains("socketexception")
    }

    private fun hasAnyNetwork(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE)
                as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (ignored: Throwable) {
            true // na dúvida, não segura o item para sempre
        }
    }

    /**
     * Espera crescente antes de retentar (5s/15s/45s), checando
     * cancelamento (atual/fila) e Só Wi-Fi a cada meio segundo.
     * Cancelar durante a espera limpa os parciais do item (50).
     */
    private fun waitBeforeRetry(
        pendingStore: PendingDownloadStore,
        item: PendingDownload,
        queuedAfter: Int,
        delaySeconds: Long
    ): RetryWait {
        DownloadQueueManager.emit(
            DownloadQueueManager.State(
                running = true, current = item,
                // Texto verdadeiro p/ rede e p/ HTTP transitório.
                stage = "Falha temporária — tentando de novo em " +
                    "${delaySeconds}s (tentativa ${item.attempts}/3)…",
                percent = 0, queued = queuedAfter
            )
        )
        updateProgressNotification(force = true)
        var waitedMs = 0L
        while (waitedMs < delaySeconds * 1000L) {
            if (DownloadQueueManager.cancelAllRequested) {
                Downloader.clearPartsForVideo(this, item.videoId, item.isAudio)
                return RetryWait.ABORTED
            }
            val stillQueued = pendingStore.load().any {
                it.videoId == item.videoId && it.isAudio == item.isAudio
            }
            if (!stillQueued) {
                // Cancelado individualmente durante a espera.
                Downloader.clearPartsForVideo(this, item.videoId, item.isAudio)
                return RetryWait.ABORTED
            }
            if (DownloadQueueManager.loadPaused(this)) {
                // Pausou durante a espera: item e parciais ficam.
                return RetryWait.PAUSED_USER
            }
            if (DownloadQueueManager.wifiBlocked(this)) {
                return RetryWait.PAUSED_WIFI
            }
            try {
                Thread.sleep(500L)
            } catch (ignored: InterruptedException) {
                Thread.currentThread().interrupt()
                return RetryWait.ABORTED
            }
            waitedMs += 500L
        }
        return RetryWait.RETRY
    }

    private fun processQueue() {
        // Espera um download automático do verificador terminar para
        // nunca baixar dois ao mesmo tempo (nem o mesmo item duas vezes).
        while (DownloadQueueManager.externalRunning.get()) {
            if (DownloadQueueManager.cancelAllRequested) return
            try {
                Thread.sleep(500L)
            } catch (ignored: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }

        val store = DownloadStore(this)
        val pendingStore = PendingDownloadStore(this)

        // Biblioteca para pular equivalente já presente (item 38);
        // cresce com o que a fila baixar.
        val batchLibrary = try {
            MusicRepository.loadSongs(this).toMutableList()
        } catch (ignored: Throwable) {
            ArrayList()
        }
        var batchIndex = SongEquivalence.Index(batchLibrary)

        // 2.16.2: duração real do pendente p/ equivalência — o
        // pendente não guarda duração, mas o cache do canal guarda
        // o durationText do vídeo. Montado uma vez, só se precisar.
        var durationByVideoId: Map<String, Long>? = null
        fun pendingDurationSec(videoId: String): Long {
            var map = durationByVideoId
            if (map == null) {
                val built = HashMap<String, Long>()
                try {
                    for (channel in store.loadChannels()) {
                        for (video in store.loadVideoCache(channel.id)) {
                            val sec = SongEquivalence
                                .parseDurationText(video.durationText)
                            if (sec > 0) built[video.videoId] = sec
                        }
                    }
                } catch (ignored: Throwable) {
                }
                map = built
                durationByVideoId = built
            }
            return (map ?: emptyMap())[videoId] ?: 0L
        }

        fun stillPending(item: PendingDownload): Boolean =
            pendingStore.load().any {
                it.videoId == item.videoId && it.isAudio == item.isAudio
            }

        while (true) {
            if (DownloadQueueManager.cancelAllRequested) break
            val pending = pendingStore.load()
            if (pending.isEmpty()) break
            if (DownloadQueueManager.loadPaused(this)) {
                DownloadQueueManager.emit(
                    DownloadQueueManager.State(
                        running = false,
                        queued = pending.size,
                        pausedByUser = true
                    )
                )
                break
            }

            if (DownloadQueueManager.wifiBlocked(this)) {
                DownloadQueueManager.emit(
                    DownloadQueueManager.State(
                        running = false,
                        queued = pending.size,
                        pausedWifi = true
                    )
                )
                updateProgressNotification(force = true)
                break
            }

            var item = pending.first()
            val queuedAfter = pending.size - 1

            // Link colado sem dono: identifica agora (efêmero, sem
            // adicionar o canal à coleção) e guarda no pendente.
            if (item.channelId.isBlank()) {
                DownloadQueueManager.emit(
                    DownloadQueueManager.State(
                        running = true, current = item,
                        stage = "Identificando o canal…", percent = 0,
                        queued = queuedAfter
                    )
                )
                updateProgressNotification(force = true)
                val identified = resolveVideoOwner(item.videoId)
                // Cancelou/pausou enquanto identificava: não vira
                // falha nem sucesso; item segue a intenção dele.
                if (DownloadQueueManager.cancelAllRequested) break
                if (!stillPending(item)) continue
                if (DownloadQueueManager.loadPaused(this)) {
                    DownloadQueueManager.consumePauseInterrupt(item)
                    DownloadQueueManager.emit(
                        DownloadQueueManager.State(
                            running = false,
                            queued = pendingStore.load().size,
                            pausedByUser = true
                        )
                    )
                    break
                }
                if (identified == null) {
                    if (DownloadQueueManager.wifiBlocked(this)) {
                        DownloadQueueManager.emit(
                            DownloadQueueManager.State(
                                running = false,
                                queued = pendingStore.load().size,
                                pausedWifi = true
                            )
                        )
                        break
                    }
                    // Sem rede nenhuma: não perde o item, tenta de
                    // novo com espera crescente (50).
                    if (!hasAnyNetwork() && item.attempts < 3) {
                        val delaySeconds =
                            longArrayOf(5L, 15L, 45L)[item.attempts.coerceIn(0, 2)]
                        item = item.copy(attempts = item.attempts + 1)
                        pendingStore.update(item)
                        when (waitBeforeRetry(
                            pendingStore, item, queuedAfter, delaySeconds
                        )) {
                            RetryWait.RETRY -> continue
                            RetryWait.PAUSED_WIFI -> {
                                DownloadQueueManager.emit(
                                    DownloadQueueManager.State(
                                        running = false,
                                        queued = pendingStore.load().size,
                                        pausedWifi = true
                                    )
                                )
                                updateProgressNotification(force = true)
                                break
                            }
                            RetryWait.PAUSED_USER -> {
                                DownloadQueueManager.emit(
                                    DownloadQueueManager.State(
                                        running = false,
                                        queued = pendingStore.load().size,
                                        pausedByUser = true
                                    )
                                )
                                break
                            }
                            RetryWait.ABORTED -> {
                                if (DownloadQueueManager.cancelAllRequested) break
                                continue
                            }
                        }
                    }
                    pendingStore.remove(item.videoId, item.isAudio)
                    FailedDownloadStore.add(
                        this, item,
                        "Não consegui identificar o canal desse link."
                    )
                    SolNotify.downloadFailed(
                        this, item,
                        "Não consegui identificar o canal desse link."
                    )
                    continue
                }
                item = item.copy(
                    title = identified.title.ifBlank { item.title },
                    channelId = identified.channelId,
                    channelName = identified.author.takeIf {
                        !YouTubeClient.isGenericChannelName(it)
                    } ?: "Canal"
                )
                pendingStore.update(item)
            }

            // Já baixado de verdade: pula sem avisar de novo.
            if (store.isDownloaded(item.videoId, item.isAudio)) {
                pendingStore.remove(item.videoId, item.isAudio)
                continue
            }
            // Já tem essa música (outro canal/nome parecido): pula no
            // lote; quem confirmou "baixar mesmo assim" vem com force.
            val equivalent = if (item.isAudio && !item.force) {
                batchIndex.find(
                    item.title,
                    pendingDurationSec(item.videoId),
                    item.channelName
                )
            } else {
                null
            }
            if (equivalent != null) {
                // Pulo registrado na central (não é silêncio total)
                // e só se o item não foi cancelado nesse meio-tempo.
                if (stillPending(item) &&
                    !DownloadQueueManager.cancelAllRequested
                ) {
                    DownloadLog.log(
                        "Fila: \"${item.title}\" pulado, já está na " +
                            "biblioteca como \"${equivalent.title}\"."
                    )
                    SolNotify.downloadSkippedEquivalent(
                        this, item, equivalent.title
                    )
                }
                pendingStore.remove(item.videoId, item.isAudio)
                continue
            }

            DownloadQueueManager.emit(
                DownloadQueueManager.State(
                    running = true, current = item,
                    stage = "Preparando…", percent = 0,
                    queued = queuedAfter
                )
            )
            updateProgressNotification(force = true)

            val result = try {
                downloadOne(store, pendingStore, item, queuedAfter)
            } catch (e: CancelledException) {
                val wasPause = DownloadQueueManager
                    .consumePauseInterrupt(item)
                if ((wasPause || DownloadQueueManager.pausedByUser) &&
                    stillPending(item) &&
                    !DownloadQueueManager.cancelAllRequested
                ) {
                    // 63/2.16.2: pausa não é cancelamento — item e
                    // parciais ficam. Se ele já retomou rápido, a
                    // fila segue daqui (retoma o mesmo item); se
                    // continua pausado, para sem apagar nada.
                    if (DownloadQueueManager.loadPaused(this)) {
                        DownloadQueueManager.emit(
                            DownloadQueueManager.State(
                                running = false,
                                queued = pendingStore.load().size,
                                pausedByUser = true
                            )
                        )
                        break
                    }
                    continue
                }
                // Cancelado pelo usuário: sai da fila, sem aviso de
                // falha, e os parciais são apagados (50).
                Downloader.clearPartsForVideo(this, item.videoId, item.isAudio)
                pendingStore.remove(item.videoId, item.isAudio)
                if (DownloadQueueManager.cancelAllRequested) break
                continue
            } catch (t: Throwable) {
                if (t is InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                val wasPause = DownloadQueueManager
                    .consumePauseInterrupt(item)
                if ((wasPause || DownloadQueueManager.pausedByUser) &&
                    stillPending(item) &&
                    !DownloadQueueManager.cancelAllRequested
                ) {
                    if (DownloadQueueManager.loadPaused(this)) {
                        DownloadQueueManager.emit(
                            DownloadQueueManager.State(
                                running = false,
                                queued = pendingStore.load().size,
                                pausedByUser = true
                            )
                        )
                        break
                    }
                    continue
                }
                if (!stillPending(item) &&
                    !DownloadQueueManager.cancelAllRequested
                ) {
                    // Cancelado individualmente no meio: sem aviso
                    // de falha para um item que ele mandou parar.
                    Downloader.clearPartsForVideo(
                        this, item.videoId, item.isAudio
                    )
                    continue
                }
                if (DownloadQueueManager.cancelAllRequested) {
                    Downloader.clearPartsForVideo(this, item.videoId, item.isAudio)
                    break
                }
                // Wi-Fi caiu no meio (Só Wi-Fi ligado): pausa sem
                // marcar falha; o item continua pendente.
                if (DownloadQueueManager.wifiBlocked(this)) {
                    DownloadQueueManager.emit(
                        DownloadQueueManager.State(
                            running = false,
                            queued = pendingStore.load().size,
                            pausedWifi = true
                        )
                    )
                    updateProgressNotification(force = true)
                    break
                }
                // 50: falha de rede/sem conexão tenta de novo sozinho
                // (até 3 vezes, espera 5s/15s/45s), mantendo o item
                // na fila e os parciais para retomar. Outras falhas
                // seguem removendo e notificando como antes.
                if (isNetworkFailure(t) && item.attempts < 3) {
                    val delaySeconds =
                        longArrayOf(5L, 15L, 45L)[item.attempts.coerceIn(0, 2)]
                    item = item.copy(attempts = item.attempts + 1)
                    pendingStore.update(item)
                    DownloadLog.log(
                        "Fila: ${item.videoId} falha temporária; tentativa " +
                            "${item.attempts}/3 em ${delaySeconds}s."
                    )
                    when (waitBeforeRetry(
                        pendingStore, item, queuedAfter, delaySeconds
                    )) {
                        RetryWait.RETRY -> continue
                        RetryWait.PAUSED_WIFI -> {
                            DownloadQueueManager.emit(
                                DownloadQueueManager.State(
                                    running = false,
                                    queued = pendingStore.load().size,
                                    pausedWifi = true
                                )
                            )
                            updateProgressNotification(force = true)
                            break
                        }
                        RetryWait.PAUSED_USER -> {
                            DownloadQueueManager.emit(
                                DownloadQueueManager.State(
                                    running = false,
                                    queued = pendingStore.load().size,
                                    pausedByUser = true
                                )
                            )
                            break
                        }
                        RetryWait.ABORTED -> {
                            if (DownloadQueueManager.cancelAllRequested) break
                            continue
                        }
                    }
                }
                DownloadLog.log(
                    "Fila: ${item.videoId} falhou " +
                        "[${t.javaClass.simpleName}]: ${t.message}"
                )
                pendingStore.remove(item.videoId, item.isAudio)
                FailedDownloadStore.add(
                    this, item,
                    t.message ?: "Algo deu errado (${t.javaClass.simpleName})."
                )
                SolNotify.downloadFailed(
                    this, item,
                    t.message ?: "Algo deu errado (${t.javaClass.simpleName})."
                )
                continue
            }

            // 2.16.2: cancelar/pausar bem no fim não vira sucesso:
            // reconfere antes de marcar e de avisar concluído.
            DownloadQueueManager.consumePauseInterrupt(item)
            if (DownloadQueueManager.cancelAllRequested ||
                !stillPending(item)
            ) {
                pendingStore.remove(item.videoId, item.isAudio)
                if (DownloadQueueManager.cancelAllRequested) break
                continue
            }
            if (DownloadQueueManager.loadPaused(this)) {
                // Item continua pendente, sem marca nem aviso; ao
                // retomar, o equivalente/baixado resolve sem duplicar.
                DownloadQueueManager.emit(
                    DownloadQueueManager.State(
                        running = false,
                        queued = pendingStore.load().size,
                        pausedByUser = true
                    )
                )
                break
            }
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
            if (item.isAudio) {
                batchLibrary.add(
                    Song(
                        id = -item.videoId.hashCode().toLong(),
                        title = result.title,
                        artist = result.channelName,
                        album = result.channelName,
                        albumId = 0,
                        duration = result.durationSec * 1000L,
                        uri = "",
                        path = "",
                        folder = ""
                    )
                )
                batchIndex = SongEquivalence.Index(batchLibrary)
            }
            FailedDownloadStore.remove(this, item.videoId, item.isAudio)
            SolNotify.downloadDone(this, item, result.title, result.channelName)
            // 2.8.0: letra junto com o MP3 (melhor esforço, em
            // segundo plano; falhar não afeta o download).
            if (item.isAudio) {
                LyricsFetcher.fetchAfterDownload(
                    this, result.title, result.channelName,
                    durationSec = result.durationSec,
                    captions = result.captions,
                    searchTitle = result.rawTitle
                        .ifBlank { result.title }
                )
            }
        }
    }

    private fun downloadOne(
        store: DownloadStore,
        pendingStore: PendingDownloadStore,
        item: PendingDownload,
        queuedAfter: Int
    ): DownloadResult {
        // Canais salvos + donos dos pendentes (efêmeros, sem persistir).
        var channels = try {
            store.loadChannels()
        } catch (ignored: Throwable) {
            emptyList()
        }
        for (pending in pendingStore.load()) {
            if (pending.channelId.isNotBlank()) {
                channels = ephemeralChannels(
                    channels,
                    ChannelInfo(
                        pending.channelId,
                        pending.channelName.ifBlank { "Canal" }
                    )
                )
            }
        }
        if (item.channelId.isNotBlank()) {
            channels = ephemeralChannels(
                channels,
                ChannelInfo(item.channelId, item.channelName.ifBlank { "Canal" })
            )
        }

        // 2.16.2: estado de cancelamento/pausa atravessa a 2ª
        // tentativa (ChannelNotAdded) em vez de nascer um
        // Downloader limpo que baixa apesar do pausa/cancelar.
        var inheritedCancelled = false
        var inheritedKeepPartials = false

        fun attempt(withChannels: List<ChannelInfo>): DownloadResult {
            val downloader = Downloader(applicationContext, withChannels)
            DownloadQueueManager.currentDownloader = downloader
            // Reconferir a intenção antes de começar: pausou/
            // cancelou entre tentativas (ou antes da 1ª), este
            // Downloader já nasce cancelado, com parciais
            // preservados só se foi pausa.
            val stillQueued = pendingStore.load().any {
                it.videoId == item.videoId && it.isAudio == item.isAudio
            }
            when {
                DownloadQueueManager.cancelAllRequested || !stillQueued -> {
                    downloader.keepPartialsOnCancel = false
                    downloader.cancelled = true
                }
                DownloadQueueManager.loadPaused(applicationContext) -> {
                    downloader.keepPartialsOnCancel = true
                    downloader.cancelled = true
                }
                inheritedCancelled -> {
                    downloader.keepPartialsOnCancel =
                        inheritedKeepPartials
                    downloader.cancelled = true
                }
            }
            try {
                val result = downloader.download(
                    item.videoId, item.isAudio,
                    audioQuality = item.audioQuality.ifBlank {
                        SolSettings.audioQuality(applicationContext)
                    },
                    videoQuality = if (item.videoQuality > 0) {
                        item.videoQuality
                    } else {
                        SolSettings.videoQuality(applicationContext)
                    }
                ) { stage, percent ->
                    DownloadQueueManager.emit(
                        DownloadQueueManager.State(
                            running = true, current = item,
                            stage = stage, percent = percent,
                            queued = queuedAfter
                        )
                    )
                    updateProgressNotification()
                }
                // Cancelou/pausou bem no fim (depois da última
                // checagem interna): não entrega como sucesso,
                // a menos que ele já tenha retomado e o item
                // continue na fila — aí o sucesso é verdadeiro.
                if (downloader.cancelled &&
                    (DownloadQueueManager.cancelAllRequested ||
                        DownloadQueueManager.loadPaused(applicationContext) ||
                        pendingStore.load().none {
                            it.videoId == item.videoId &&
                                it.isAudio == item.isAudio
                        })
                ) {
                    throw CancelledException()
                }
                return result
            } finally {
                inheritedCancelled = downloader.cancelled
                inheritedKeepPartials = downloader.keepPartialsOnCancel
                if (DownloadQueueManager.currentDownloader === downloader) {
                    DownloadQueueManager.currentDownloader = null
                }
            }
        }

        return try {
            attempt(channels)
        } catch (e: ChannelNotAddedException) {
            // Cancelou/pausou na 1ª tentativa: propaga o estado,
            // não repete com Downloader limpo.
            if (inheritedCancelled) throw CancelledException()
            // Dono ainda não liberado: repete uma vez com ele na lista
            // efêmera (sem persistir, sem obrigar adicionar o canal).
            if (channels.any { it.id == e.channelId }) throw e
            attempt(
                ephemeralChannels(
                    channels,
                    ChannelInfo(
                        e.channelId,
                        e.channelName.takeIf {
                            !YouTubeClient.isGenericChannelName(it)
                        } ?: "Canal"
                    )
                )
            )
        }
    }
}
