package com.sol.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Player 100% offline baseado em android.media.MediaPlayer.
 * Um MediaPlayer principal compartilhado entre as telas e o serviço,
 * mais um segundo só durante o crossfade (1.5.0).
 *
 * 1.5.0: continuar de onde parou (fila/posição persistidas, restaura
 * pausado) e crossfade opcional (desligado por padrão).
 */
object PlayerManager {

    const val REPEAT_OFF = 0
    const val REPEAT_ALL = 1
    const val REPEAT_ONE = 2

    interface Listener {
        fun onSongChanged(song: Song?)
        fun onPlayStateChanged(isPlaying: Boolean)
        fun onProgress(position: Int, duration: Int)
        fun onQueueChanged() {}
    }

    private var mediaPlayer: MediaPlayer? = null
    // 2.11.0: geracao da reproducao — callback de preparo/erro de
    // um toque antigo nunca troca a musica do toque novo.
    @Volatile
    private var playGeneration = 0
    private var consecutiveFailures = 0
    // 2.16.1: tentativas automáticas da música atual antes de
    // desistir (falha transitória não é música quebrada).
    private var failureAttempts = 0
    private var failureSongId = -1L
    private var lastFailurePositionMs = 0
    private var retryRunnable: Runnable? = null
    private var retryToken = 0
    // 2.16.2: posição para retomar se ele pausar na espera do
    // retry e apertar play depois; e um toast só por sequência
    // de falhas seguidas (fila quebrada não vira cascata).
    private var pendingRetryResumeMs = 0
    private var failureToastShown = false
    private var appContext: Context? = null
    private val listeners = mutableSetOf<Listener>()
    private val handler = Handler(Looper.getMainLooper())

    private var lastStateSaveAt = 0L

    private val progressRunnable = object : Runnable {
        override fun run() {
            val mp = mediaPlayer
            if (mp != null) {
                try {
                    notifyProgress(mp.currentPosition, mp.duration)
                    if (failureAttempts > 0 &&
                        PlaybackFailureOps.failureClearedByProgress(
                            mp.currentPosition, lastFailurePositionMs
                        )
                    ) {
                        failureAttempts = 0
                        failureSongId = -1L
                    }
                    // 2.16.0: se o pular-silêncio trocou de música
                    // neste tick, o crossfade NÃO roda com o player
                    // antigo (era isso que pulava a música recém-
                    // começada após 3/5/8s com os dois ligados).
                    val transitioned = maybeSkipSilenceEnd(mp)
                    if (PlaybackTickOps.mayStartCrossfade(
                            mp === mediaPlayer, isPreparing, transitioned
                        )
                    ) {
                        maybeStartCrossfade(mp)
                    }
                } catch (ignored: Exception) { }
                if (isPlaying) {
                    // Salva a posição a cada ~4s para continuar de onde parou.
                    val now = SystemClock.uptimeMillis()
                    if (now - lastStateSaveAt >= 4000L) {
                        lastStateSaveAt = now
                        savePlaybackState()
                    }
                    handler.postDelayed(this, 250)
                }
            }
        }
    }

    var queue: List<Song> = emptyList()
        private set
    var currentIndex: Int = -1
        private set
    var currentSong: Song? = null
        private set
    var isPlaying: Boolean = false
        private set
    // 2.14.0: preparando é estado próprio — play durante o
    // preparo não reinicia a música, e pausar cancela a intenção.
    var isPreparing: Boolean = false
        private set
    /**
     * 2.16.2: ícone de pause só tocando ou preparando COM
     * intenção de tocar — preparando pausado (usuário pausou
     * durante o preparo) mostra play, igual ao streaming.
     */
    val showPauseIcon: Boolean
        get() = isPlaying || (isPreparing && focusState.explicitPlay)
    var shuffle: Boolean = false
    var repeatMode: Int = REPEAT_OFF
    // 2.12.0: ordem original da fila antes de embaralhar, para
    // desligar o aleatório restaurar as próximas como eram. A
    // fila exibida É a ordem de reprodução (sem sorteio escondido).
    private var baseRanks: Map<Long, Int> = emptyMap()

    // Velocidade de reprodução (PlaybackParams, API 23+).
    private val SPEEDS = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 2f)
    private var speedIndex = 1
    val playbackSpeed: Float get() = SPEEDS[speedIndex]

    // Timer de sono: ao expirar, para a reprodução e o serviço.
    private var sleepTimerRunnable: Runnable? = null
    var sleepTimerRemainingMs: Long = 0
        private set
    val sleepTimerActive: Boolean get() = sleepTimerRunnable != null

    // Crossfade (1.5.0): segundos; 0 = desligado (padrão).
    var crossfadeSeconds: Int = 0
        private set
    private var nextPlayer: MediaPlayer? = null
    private var fadeNextIndex: Int = -1
    private var fadeStartedAt: Long = 0L
    private var fadeDurationMs: Int = 0
    private var fadeRunning = false

    // Volume nivelado + pular silêncio (1.6.0), desligados por padrão.
    var normalizeVolume: Boolean = false
        private set
    var skipSilence: Boolean = false
        private set
    private val trackGains = HashMap<MediaPlayer, Float>()
    private val loudnessEnhancers = HashMap<MediaPlayer, LoudnessEnhancer>()
    private var duckFactor = 1f
    // 1.6.1: UM listener e UM AudioFocusRequest reutilizados (ver
    // AudioFocusPolicy). Criar um pedido novo a cada play fazia o
    // listener anterior receber AUDIOFOCUS_LOSS e pausar a música
    // que tinha acabado de começar (bug do play que pausa sozinho).
    private var audioFocusRequest: AudioFocusRequest? = null
    private var focusState = AudioFocusPolicy.State()
    private var noisyRegistered = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                // Fone saiu: pausa explícita, sem retomar sozinho.
                // 2.16.2: com streaming aberto, pausa ELE.
                if (StreamControl.active) {
                    StreamControl.onNoisy?.invoke()
                } else {
                    pause()
                }
            }
        }
    }

    private val audioFocusListener =
        AudioManager.OnAudioFocusChangeListener { change ->
            val decision = AudioFocusPolicy.onChange(focusState, change, isPlaying)
            focusState = decision.state
            duckFactor = if (focusState.ducked) 0.25f else 1f
            if (StreamControl.active) {
                // 2.16.2: um pedido de foco só; enquanto o
                // streaming manda no som, perda/ganho/duck são
                // dele — a biblioteca pausada nunca retoma.
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS ->
                        StreamControl.onFocusLoss?.invoke(false)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ->
                        StreamControl.onFocusLoss?.invoke(true)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                        StreamControl.onDuck?.invoke(true)
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        StreamControl.onDuck?.invoke(false)
                        StreamControl.onFocusGain?.invoke()
                    }
                }
            } else {
                when {
                    decision.pause -> pauseInternal()
                    decision.resume -> resume()
                    else -> applyCurrentVolume()
                }
            }
        }

    private val fadeRunnable = object : Runnable {
        override fun run() {
            if (!fadeRunning) return
            val elapsed = SystemClock.uptimeMillis() - fadeStartedAt
            val progress = if (fadeDurationMs > 0) {
                elapsed.toFloat() / fadeDurationMs
            } else 1f
            if (progress >= 1f) {
                finishCrossfade()
                return
            }
            val (currentVol, nextVol) = CrossfadeMath.volumes(progress)
            val cg = currentVol * gainOf(mediaPlayer) * duckFactor
            val ng = nextVol * gainOf(nextPlayer) * duckFactor
            try { mediaPlayer?.setVolume(cg, cg) } catch (ignored: Exception) { }
            try { nextPlayer?.setVolume(ng, ng) } catch (ignored: Exception) { }
            handler.postDelayed(this, 100)
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        SolTheme.applySavedTheme(context)
        loadEqPreset(context)
        crossfadeSeconds = SolSettings.crossfadeSeconds(context)
        normalizeVolume = SolSettings.normalizeVolume(context)
        skipSilence = SolSettings.skipSilence(context)
        MediaSessionManager.init(context)
        registerNoisyReceiver(context)
    }

    fun setNormalizeVolume(context: Context, enabled: Boolean) {
        normalizeVolume = enabled
        SolSettings.setNormalizeVolume(context, enabled)
        currentSong?.let { song ->
            mediaPlayer?.let { applyTrackGain(it, song) }
            if (enabled) analyzeForGain(song)
        }
    }

    fun setSkipSilence(context: Context, enabled: Boolean) {
        skipSilence = enabled
        SolSettings.setSkipSilence(context, enabled)
        if (enabled) currentSong?.let { analyzeForGain(it) }
    }

    private fun registerNoisyReceiver(context: Context) {
        if (noisyRegistered) return
        try {
            context.applicationContext.registerReceiver(
                noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            )
            noisyRegistered = true
        } catch (ignored: Throwable) { }
    }

    /**
     * Foco de áudio (1.6.1): pede só se ainda não tiver, sempre com o
     * mesmo listener/request. Pedir de novo com um request novo fazia o
     * listener anterior receber AUDIOFOCUS_LOSS e pausar o play novo.
     */
    private fun requestAudioFocus() {
        if (!AudioFocusPolicy.shouldRequest(focusState)) return
        val ctx = appContext ?: return
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = audioFocusRequest ?: AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN
                ).setAudioAttributes(audioAttributes())
                    .setOnAudioFocusChangeListener(audioFocusListener, handler)
                    .build().also { audioFocusRequest = it }
                am.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    audioFocusListener, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
            focusState = AudioFocusPolicy.onRequestResult(
                focusState, result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            )
        } catch (ignored: Throwable) { }
    }

    /**
     * 2.16.2: streaming pede foco pelo mesmo pedido/listener
     * único (criar outro fazia o anterior receber LOSS). As
     * mudanças são delegadas ao StreamControl enquanto ativo.
     */
    fun requestAudioFocusForStream() {
        requestAudioFocus()
    }

    /** Abandona o foco só no stop de vez (nunca em pause/troca). */
    private fun abandonAudioFocus() {
        val ctx = appContext ?: return
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusListener)
            }
        } catch (ignored: Throwable) { }
        // Request abandonado não é reutilizado: o próximo play cria um
        // novo — seguro, porque não há listener ativo para receber LOSS.
        audioFocusRequest = null
        focusState = AudioFocusPolicy.onAbandon()
        duckFactor = 1f
    }

    private fun gainOf(mp: MediaPlayer?): Float =
        if (mp == null) 1f else trackGains[mp] ?: 1f

    private fun applyCurrentVolume() {
        if (fadeRunning) return
        val mp = mediaPlayer ?: return
        val v = gainOf(mp) * duckFactor
        try { mp.setVolume(v, v) } catch (ignored: Exception) { }
    }

    /**
     * Aplica o ganho nivelado da faixa (cache de análise; sem cache,
     * volume normal e analisa para a próxima vez).
     */
    private fun applyTrackGain(mp: MediaPlayer, song: Song) {
        val ctx = appContext
        var scalar = 1f
        var boostDb = 0f
        if (normalizeVolume && ctx != null) {
            val analysis = AudioAnalyzer.cached(ctx, song)
            if (analysis != null) {
                scalar = AudioMath.volumeScalar(analysis.rms)
                boostDb = AudioMath.boostDb(analysis.rms)
            }
        }
        trackGains[mp] = scalar
        try {
            loudnessEnhancers.remove(mp)?.release()
        } catch (ignored: Exception) { }
        if (boostDb > 0.1f) {
            try {
                val enhancer = LoudnessEnhancer(mp.audioSessionId)
                enhancer.setTargetGain((boostDb * 100).toInt())
                enhancer.enabled = true
                loudnessEnhancers[mp] = enhancer
            } catch (ignored: Throwable) { }
        }
        if (!fadeRunning || mp !== nextPlayer) {
            val v = scalar * duckFactor
            try { mp.setVolume(v, v) } catch (ignored: Exception) { }
        }
    }

    private fun analyzeForGain(song: Song) {
        val ctx = appContext ?: return
        if (!normalizeVolume && !skipSilence) return
        AudioAnalyzer.analyzeAsync(ctx, song) { analysis ->
            if (analysis != null && currentSong?.id == song.id) {
                mediaPlayer?.let { applyTrackGain(it, song) }
            }
        }
    }

    /** Fim silencioso: pula para a próxima antes do silêncio final. */
    /** Retorna true se trocou de música (encerra o tick). */
    private fun maybeSkipSilenceEnd(mp: MediaPlayer): Boolean {
        if (!skipSilence || !isPlaying || fadeRunning) return false
        val ctx = appContext ?: return false
        val song = currentSong ?: return false
        val analysis = AudioAnalyzer.cached(ctx, song) ?: return false
        val position = try { mp.currentPosition } catch (ignored: Exception) { return false }
        val duration = try { mp.duration } catch (ignored: Exception) { 0 }
        // 2.16.0: teto de 5s — outro/fade-out quieto de até 20s
        // não é mais cortado como "silêncio".
        if (PlaybackTickOps.maySkipSilenceEnd(
                position, duration, analysis.silenceEndMs
            )
        ) {
            logTransition("pular silêncio final", song, position, duration)
            onTrackCompleted()
            return true
        }
        return false
    }

    /** Registro de transição no Último log (diagnóstico do pulo). */
    private fun logTransition(
        reason: String, song: Song?, positionMs: Int, durationMs: Int
    ) {
        try {
            appContext?.let { ctx ->
                DownloadLog.init(ctx)
                DownloadLog.log(
                    "Transição: $reason — \"${song?.title ?: "?"}\" " +
                        "em ${positionMs / 1000}s de ${durationMs / 1000}s " +
                        "(crossfade ${crossfadeSeconds}s, " +
                        "pular silêncio ${if (skipSilence) "ligado" else "desligado"})"
                )
            }
        } catch (ignored: Throwable) { }
    }

    fun setCrossfadeSeconds(context: Context, seconds: Int) {
        crossfadeSeconds = if (seconds in SolSettings.CROSSFADE_OPTIONS) seconds else 0
        SolSettings.setCrossfadeSeconds(context, crossfadeSeconds)
        if (crossfadeSeconds == 0) cancelCrossfade()
    }

    fun addListener(l: Listener) { listeners.add(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    private fun notifySongChanged() {
        MediaSessionManager.update()
        listeners.toList().forEach { it.onSongChanged(currentSong) }
    }
    private fun notifyPlayState() {
        MediaSessionManager.update()
        listeners.toList().forEach { it.onPlayStateChanged(isPlaying) }
    }
    private fun notifyProgress(pos: Int, dur: Int) =
        listeners.toList().forEach { it.onProgress(pos, dur) }
    private fun notifyQueueChanged() = listeners.toList().forEach { it.onQueueChanged() }

    private fun notifyWidget() {
        val ctx = appContext ?: return
        try { SolWidgetProvider.updateAll(ctx) } catch (ignored: Throwable) { }
    }

    // ---------- Continuar de onde parou (1.5.0) ----------
    private fun savePlaybackState() {
        val ctx = appContext ?: return
        try {
            if (queue.isEmpty() || currentIndex !in queue.indices) {
                PlaybackStateStore(ctx).clear()
                return
            }
            PlaybackStateStore(ctx).save(
                PlaybackState(
                    queueIds = queue.map { it.id },
                    currentIndex = currentIndex,
                    positionMs = currentPosition(),
                    shuffle = shuffle,
                    repeatMode = repeatMode,
                    speedIndex = speedIndex,
                    baseQueueIds = baseRanks.entries
                        .sortedBy { it.value }.map { it.key }
                )
            )
        } catch (ignored: Throwable) { }
    }

    /**
     * Restaura fila/música/posição salvas, PAUSADO (nunca toca sozinho).
     * Chamar depois de carregar a biblioteca. Sem estado ou já com fila,
     * não faz nada. Retorna true se restaurou.
     */
    fun restorePlaybackState(library: List<Song>): Boolean {
        val ctx = appContext ?: return false
        if (queue.isNotEmpty() || currentSong != null) return false
        val state = try { PlaybackStateStore(ctx).load() } catch (ignored: Throwable) { null }
            ?: return false
        val restored = PlaybackStateOps.restore(state, library)
        if (restored == null) {
            // 2.16.0: biblioteca vazia/falha transitória (permissão,
            // MediaStore escaneando) NÃO apaga o estado salvo; só
            // limpa se a biblioteca veio com músicas e nenhuma da
            // fila existe mais.
            if (library.isNotEmpty()) {
                try { PlaybackStateStore(ctx).clear() } catch (ignored: Throwable) { }
            }
            return false
        }
        queue = restored.queue
        currentIndex = restored.currentIndex
        shuffle = state.shuffle
        // 2.12.0: ordem original guardada; estado antigo com
        // aleatório ligado ganha as próximas embaralhadas agora,
        // para a fila exibida ser a ordem real desde a abertura.
        baseRanks = if (state.baseQueueIds.isNotEmpty()) {
            state.baseQueueIds.withIndex()
                .associate { (index, id) -> id to index }
        } else {
            QueueOrderOps.ranksOf(queue)
        }
        if (shuffle && state.baseQueueIds.isEmpty()) {
            queue = QueueOrderOps.shuffled(queue, currentIndex)
        }
        currentSong = queue.getOrNull(currentIndex)
        repeatMode = state.repeatMode.coerceIn(REPEAT_OFF, REPEAT_ONE)
        speedIndex = state.speedIndex.coerceIn(0, SPEEDS.size - 1)
        isPlaying = false
        // 1.9.1: abrir/restaurar nunca toca sozinho — intenção zerada,
        // só o play explícito do usuário inicia a reprodução.
        focusState = AudioFocusPolicy.onRestore()
        // Prepara pausado na posição salva para o play continuar dali.
        preparePaused(restored.positionMs)
        notifySongChanged()
        notifyPlayState()
        notifyQueueChanged()
        notifyWidget()
        // Sessão/notificação pausadas já aparecem na tela de bloqueio.
        startService()
        return true
    }

    /** MediaPlayer preparado e pausado na posição (restauração). */
    private fun preparePaused(positionMs: Int) {
        val song = queue.getOrNull(currentIndex) ?: return
        val ctx = appContext ?: return
        try {
            cancelCrossfade()
            releasePlayer()
            val generation = ++playGeneration
            val mp = MediaPlayer()
            mediaPlayer = mp
            mp.setAudioAttributes(audioAttributes())
            mp.setDataSource(ctx, Uri.parse(song.uri))
            mp.setOnCompletionListener {
                if (generation == playGeneration && it === mediaPlayer) {
                    // 2.16.0: arquivo truncado que "completa" muito
                    // antes da duração é falha, não fim natural.
                    val pos = try { it.currentPosition } catch (e: Exception) { 0 }
                    val dur = try { it.duration } catch (e: Exception) { 0 }
                    if (PlaybackTickOps.isPrematureCompletion(pos, dur)) {
                        // Restaurada/pausada: só registra; quem
                        // decide é o play explícito (que ganha
                        // nova tentativa se falhar de verdade).
                        logTransition("fim prematuro (arquivo truncado?)", song, pos, dur)
                        isPlaying = false
                        notifyPlayState()
                        notifyWidget()
                    } else {
                        onTrackCompleted()
                    }
                }
            }
            // 2.16.0: erro no preparo pausado não vira "fim de
            // faixa" nem zera a posição salva; fica registrado.
            mp.setOnErrorListener { player, what, extra ->
                if (generation == playGeneration && player === mediaPlayer) {
                    isPreparing = false
                    logTransition(
                        "erro ao preparar restaurada (what=$what extra=$extra)",
                        song, positionMs, song.duration.toInt()
                    )
                }
                true
            }
            mp.setOnPreparedListener {
                if (generation != playGeneration || it !== mediaPlayer) {
                    return@setOnPreparedListener
                }
                isPreparing = false
                // NÃO aplicar velocidade aqui: setPlaybackParams com
                // velocidade > 0 RETOMA um MediaPlayer pausado — era
                // isso que fazia o app começar a tocar sozinho ao
                // reabrir (1.9.1). A velocidade entra no play explícito.
                applyTrackGain(it, song)
                if (positionMs > 0) {
                    try { it.seekTo(positionMs) } catch (ignored: Exception) { }
                }
                attachEqualizer(it)
                notifyProgress(positionMs, try { it.duration } catch (ignored: Exception) { 0 })
                // Deu play (app, widget, fone) antes de ficar pronta:
                // o toque vale agora. Sem toque, continua pausada.
                if (focusState.explicitPlay) resume()
            }
            isPreparing = true
            mp.prepareAsync()
        } catch (ignored: Exception) {
            // 2.16.2: exceção no preparo pausado reseta o estado
            // (antes isPreparing ficava ligado e o play morria)
            // e libera o player quebrado; o play explícito
            // recria pelo caminho comum, com nova tentativa.
            isPreparing = false
            isPlaying = false
            mediaPlayer?.let { releasePlayerInstance(it) }
            mediaPlayer = null
        }
    }

    private fun audioAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .build()

    /** Escolha explícita nova: zera tentativas e cancela retry. */
    private fun resetFailureState() {
        failureAttempts = 0
        failureSongId = -1L
        lastFailurePositionMs = 0
        pendingRetryResumeMs = 0
        cancelPendingRetry()
    }

    private fun cancelPendingRetry() {
        retryToken++
        retryRunnable?.let { handler.removeCallbacks(it) }
        retryRunnable = null
    }

    fun play(newQueue: List<Song>, index: Int) {
        if (newQueue.isEmpty() || index !in newQueue.indices) return
        resetFailureState()
        failureToastShown = false
        focusState = AudioFocusPolicy.onExplicitPlay(focusState)
        // 2.12.0: a tocada é a tocada primeiro, mesmo com
        // aleatório; só as próximas embaralham, na própria fila.
        baseRanks = QueueOrderOps.ranksOf(newQueue)
        queue = if (shuffle) {
            QueueOrderOps.shuffled(newQueue, index)
        } else {
            newQueue
        }
        currentIndex = index
        playCurrent()
    }

    fun playCurrent() = playCurrentInternal(resumeMs = 0)

    private fun playCurrentInternal(resumeMs: Int) {
        val song = queue.getOrNull(currentIndex) ?: return
        val ctx = appContext ?: return
        cancelPendingRetry()
        cancelCrossfade()
        val generation = ++playGeneration
        try {
            releasePlayer()
            val mp = MediaPlayer()
            mediaPlayer = mp
            mp.setAudioAttributes(audioAttributes())
            mp.setDataSource(ctx, Uri.parse(song.uri))
            mp.setOnCompletionListener {
                if (generation == playGeneration && it === mediaPlayer) {
                    // 2.16.1: "completou" muito antes da duração é
                    // falha (arquivo truncado/transitório), não fim
                    // natural — ganha nova tentativa como erro.
                    val pos = try { it.currentPosition }
                        catch (e: Exception) { 0 }
                    val dur = try { it.duration }
                        catch (e: Exception) { 0 }
                    if (PlaybackTickOps.isPrematureCompletion(pos, dur)) {
                        onPlaybackFailed(
                            song, what = -2, extra = 0,
                            positionMs = pos, route = "fim prematuro"
                        )
                    } else {
                        onTrackCompleted()
                    }
                }
            }
            // 2.11.0: sem este listener, erro do MediaPlayer virava
            // "fim de faixa" e, com aleatorio ligado, pulava para
            // uma musica qualquer em silencio.
            // 2.16.1: erro de geração antiga é ignorado; erro da
            // atual ganha nova tentativa antes de pular.
            mp.setOnErrorListener { player, what, extra ->
                if (generation == playGeneration &&
                    player === mediaPlayer
                ) {
                    onPlaybackFailed(
                        song, what, extra,
                        positionMs = currentPosition(),
                        route = "player"
                    )
                }
                true
            }
            mp.setOnPreparedListener {
                if (generation != playGeneration ||
                    it !== mediaPlayer
                ) {
                    return@setOnPreparedListener
                }
                isPreparing = false
                consecutiveFailures = 0
                // 2.16.1: preparar NÃO zera as tentativas — se
                // zerar, música que falha sempre 1s depois de
                // preparar entra em laço infinito. Quem zera é o
                // progresso bem além do ponto da falha.
                applyTrackGain(it, song)
                // Guarda anti-autoplay (1.9.1): sem intenção explícita
                // viva (usuário pausou durante a preparação, restaurou
                // estado, trocou aparência), fica preparado e pausado.
                if (!focusState.explicitPlay) {
                    isPlaying = false
                    currentSong = song
                    notifySongChanged()
                    notifyPlayState()
                    notifyWidget()
                    return@setOnPreparedListener
                }
                applySpeed(it, allowPaused = true)
                // 2.16.1: nova tentativa após erro no meio retoma
                // de onde estava, não do zero.
                if (resumeMs > 0) {
                    try { it.seekTo(resumeMs) }
                    catch (ignored: Exception) { }
                } else if (skipSilence) {
                    AudioAnalyzer.cached(ctx, song)?.let { analysis ->
                        if (analysis.silenceStartMs > 0) {
                            try { it.seekTo(analysis.silenceStartMs) }
                            catch (ignored: Exception) { }
                        }
                    }
                }
                requestAudioFocus()
                try {
                    it.start()
                } catch (e: Exception) {
                    // 2.16.2: start() que explode no onPrepared
                    // cai no caminho de falha (nova tentativa),
                    // não morre em silêncio com a tela "tocando".
                    onPlaybackFailed(
                        song, what = 0, extra = 0,
                        positionMs = resumeMs,
                        route = "start (${e.javaClass.simpleName})"
                    )
                    return@setOnPreparedListener
                }
                failureToastShown = false
                pendingRetryResumeMs = 0
                analyzeForGain(song)
                isPlaying = true
                currentSong = song
                onTrackStarted(ctx, song)
                attachEqualizer(it)
                notifySongChanged()
                notifyPlayState()
                notifyWidget()
                savePlaybackState()
                handler.removeCallbacks(progressRunnable)
                handler.post(progressRunnable)
                startService()
            }
            isPreparing = true
            mp.prepareAsync()
        } catch (e: Exception) {
            if (generation != playGeneration) return
            isPreparing = false
            // 2.16.1: exceção síncrona (URI temporariamente
            // inacessível etc.) também ganha nova tentativa.
            onPlaybackFailed(
                song, what = 0, extra = 0, positionMs = resumeMs,
                route = "preparo (${e.javaClass.simpleName})"
            )
        }
    }

    /**
     * 2.16.1: falha ao tocar nem sempre é música quebrada.
     * Antes, QUALQUER erro do MediaPlayer caía aqui e pulava na
     * hora com "Não consegui tocar" — mas voltando para a mesma
     * música ela tocava normal (relato do Fabricio em 25/12):
     * a falha era transitória (MediaStore reindexando download
     * recente, decodificador tropeçando no meio da faixa,
     * arquivo sendo gravado) tratada como definitiva.
     *
     * Agora: a mesma música ganha até
     * [PlaybackFailureOps.MAX_RETRIES] novas tentativas
     * automáticas curtas, retomando da posição do erro, sem
     * mensagem e sem pular. Só depois de falhar em todas é que
     * avisa e avança em ordem (nunca aleatório), com teto de
     * falhas seguidas. A última escolha do usuário sempre
     * vence: tocar/passar/voltar cancela a tentativa pendente.
     */
    private fun onPlaybackFailed(
        song: Song,
        what: Int,
        extra: Int,
        positionMs: Int,
        route: String
    ) {
        // Falha de outra música que a atual (callback atrasado
        // de geração antiga já é filtrado nos listeners; esta é
        // a segunda trava) nunca pula a música atual.
        if (queue.getOrNull(currentIndex)?.id != song.id) return
        if (!focusState.explicitPlay) {
            // 2.16.2: usuário pausado — falha sem intenção de
            // tocar não mostra toast, não pula e não tenta de
            // novo; só registra e fica na música. O play
            // explícito recria o player pelo caminho comum.
            isPreparing = false
            isPlaying = false
            logTransition(
                "falha sem intenção de tocar (what=$what " +
                    "extra=$extra, rota $route)",
                song, positionMs, duration()
            )
            notifyPlayState()
            notifyWidget()
            return
        }
        if (failureSongId != song.id) {
            failureSongId = song.id
            failureAttempts = 0
        }
        lastFailurePositionMs = positionMs
        if (PlaybackFailureOps.shouldRetry(
                failureAttempts, focusState.explicitPlay
            )
        ) {
            failureAttempts++
            val attempt = failureAttempts
            val resumeMs = PlaybackFailureOps
                .resumePositionAfterFailure(positionMs, duration())
            pendingRetryResumeMs = resumeMs
            try {
                appContext?.let { ctx ->
                    DownloadLog.init(ctx)
                    DownloadLog.log(
                        "Falha transitória em \"${song.title}\" " +
                            "(what=$what extra=$extra, rota $route, " +
                            "em ${positionMs / 1000}s) — tentando de " +
                            "novo $attempt/${PlaybackFailureOps.MAX_RETRIES} " +
                            "sem pular."
                    )
                }
            } catch (ignored: Throwable) { }
            // Player em estado de erro não serve mais; a tela
            // mostra carregando, sem mensagem de falha.
            cancelCrossfade()
            handler.removeCallbacks(progressRunnable)
            releasePlayer()
            isPlaying = false
            isPreparing = true
            currentSong = song
            notifySongChanged()
            notifyPlayState()
            notifyWidget()
            val token = ++retryToken
            val runnable = Runnable {
                if (token != retryToken) return@Runnable
                retryRunnable = null
                // Usuário pausou/trocou no meio da espera: a
                // escolha dele vence, nada toca sozinho.
                if (!focusState.explicitPlay) {
                    isPreparing = false
                    notifyPlayState()
                    notifyWidget()
                    return@Runnable
                }
                if (queue.getOrNull(currentIndex)?.id != song.id) {
                    return@Runnable
                }
                playCurrentInternal(resumeMs)
            }
            retryRunnable = runnable
            handler.postDelayed(
                runnable,
                PlaybackFailureOps.retryDelayMs(attempt)
            )
            return
        }
        // Falhou de verdade em todas as tentativas: avisa e
        // avança em ordem, com o motivo completo no log.
        consecutiveFailures++
        try {
            appContext?.let { ctx ->
                DownloadLog.init(ctx)
                DownloadLog.log(
                    "Não consegui tocar \"${song.title}\" depois de " +
                        "${failureAttempts + 1} tentativas " +
                        "(what=$what extra=$extra, rota $route, " +
                        "em ${positionMs / 1000}s; arquivo " +
                        "indisponível ou corrompido)."
                )
                // 2.16.2: um toast só por sequência de falhas
                // seguidas; as seguintes ficam no log. Sucesso
                // ou escolha explícita nova libera o próximo.
                if (!failureToastShown) {
                    failureToastShown = true
                    android.widget.Toast.makeText(
                        ctx,
                        "Não consegui tocar \"${song.title}\"",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        } catch (ignored: Throwable) {
        }
        resetFailureState()
        val nextIndex = PlaybackFailureOps.nextIndexAfterFailure(
            queue.size, currentIndex, consecutiveFailures
        )
        if (nextIndex == null) {
            // 2.15.2: sem para onde avançar, limpa o preparo —
            // antes isPreparing ficava ligado para sempre e o
            // play morria no app, notificação, widget e fone
            // até tocar numa música.
            isPreparing = false
            isPlaying = false
            handler.removeCallbacks(progressRunnable)
            notifyPlayState()
            notifyWidget()
            savePlaybackState()
            updateNotification()
            return
        }
        currentIndex = nextIndex
        playCurrent()
    }

    private fun onTrackStarted(ctx: Context, song: Song) {
        RecentStore.add(ctx, song.id)
        try { PlayCountStore.increment(ctx, song.id) } catch (ignored: Exception) { }
        // Painel dos canais (1.8.0): última vez que ouviu cada música.
        try { LastPlayedStore.record(ctx, song.id) } catch (ignored: Exception) { }
    }

    private fun onTrackCompleted() {
        // Sem intenção explícita, fim de faixa não emenda outra (1.9.1).
        if (!focusState.explicitPlay) {
            isPlaying = false
            notifyPlayState()
            notifyWidget()
            savePlaybackState()
            updateNotification()
            return
        }
        // Se a atual acabou no meio do crossfade, a próxima assume já.
        if (fadeRunning && nextPlayer != null) {
            finishCrossfade()
            return
        }
        cancelCrossfade()
        when (repeatMode) {
            REPEAT_ONE -> playCurrent()
            else -> {
                // 2.12.0: a fila exibida é a ordem real (o
                // aleatório já embaralhou as próximas nela).
                if (currentIndex < queue.size - 1) {
                    next()
                } else if (repeatMode == REPEAT_ALL &&
                    queue.isNotEmpty()
                ) {
                    if (shuffle && queue.size > 1) {
                        val (newQueue, newIndex) =
                            QueueOrderOps.reshuffledAll(
                                queue, currentIndex
                            )
                        queue = newQueue
                        currentIndex = newIndex
                        notifyQueueChanged()
                    } else {
                        currentIndex = 0
                    }
                    playCurrent()
                } else {
                    // 2.15.2: pausa o som de verdade. No fim
                    // natural o player já acabou (pause é
                    // inofensivo), mas o pular-silêncio chama
                    // aqui até 20s antes do fim — antes o áudio
                    // seguia tocando com tudo mostrando pausado.
                    try { mediaPlayer?.pause() }
                    catch (ignored: Exception) { }
                    isPlaying = false
                    handler.removeCallbacks(progressRunnable)
                    notifyPlayState()
                    notifyWidget()
                    savePlaybackState()
                    // Fim da fila: notificação pausada continua
                    // controlável, como no Spotify.
                    updateNotification()
                }
            }
        }
    }

    // ---------- Crossfade (1.5.0) ----------
    private fun maybeStartCrossfade(mp: MediaPlayer) {
        val fadeMs = crossfadeSeconds * 1000
        if (!isPlaying || fadeMs <= 0 || fadeRunning || nextPlayer != null) return
        if (mp !== mediaPlayer || isPreparing) return
        val position: Int
        val duration: Int
        try {
            position = mp.currentPosition
            duration = mp.duration
        } catch (ignored: Exception) {
            return
        }
        if (!CrossfadeMath.shouldStart(position, duration, fadeMs, fadeRunning)) return
        // 2.12.0: próxima é a próxima da fila exibida, também
        // com aleatório (as próximas já estão embaralhadas nela).
        // No fim com repetir+aleatório, sem crossfade: o fim de
        // faixa reembaralha a fila inteira.
        val effectiveRepeat = if (shuffle &&
            currentIndex >= queue.size - 1
        ) {
            REPEAT_OFF
        } else {
            repeatMode
        }
        val nextIdx = CrossfadeMath.nextIndex(
            queue.size, currentIndex, false, effectiveRepeat, -1
        ) ?: return
        val nextSong = queue.getOrNull(nextIdx) ?: return
        val ctx = appContext ?: return
        try {
            val np = MediaPlayer()
            nextPlayer = np
            fadeNextIndex = nextIdx
            np.setAudioAttributes(audioAttributes())
            np.setDataSource(ctx, Uri.parse(nextSong.uri))
            // 2.16.1: identidade obrigatória — callback atrasado
            // de um fade cancelado não pode completar/cancelar
            // a música que o usuário escolheu depois.
            np.setOnCompletionListener {
                if (it === nextPlayer && fadeRunning) {
                    onTrackCompleted()
                }
            }
            np.setOnErrorListener { player, what, extra ->
                if (player === nextPlayer) {
                    // Preparação da próxima falhou: a atual segue
                    // tocando e a troca normal no fim ganha nova
                    // tentativa pelo caminho comum, sem travar.
                    logTransition(
                        "erro preparando próxima do fade " +
                            "(what=$what extra=$extra)",
                        nextSong, 0, nextSong.duration.toInt()
                    )
                    cancelCrossfade()
                }
                true
            }
            np.setOnPreparedListener { prepared ->
                if (nextPlayer !== prepared) return@setOnPreparedListener
                try {
                    applySpeed(prepared)
                    applyTrackGain(prepared, nextSong)
                    prepared.setVolume(0f, 0f)
                    prepared.start()
                    attachEqualizer(prepared)
                    fadeDurationMs = fadeMs
                    fadeStartedAt = SystemClock.uptimeMillis()
                    fadeRunning = true
                    handler.removeCallbacks(fadeRunnable)
                    handler.post(fadeRunnable)
                } catch (ignored: Exception) {
                    cancelCrossfade()
                }
            }
            np.prepareAsync()
        } catch (ignored: Exception) {
            cancelCrossfade()
        }
    }

    /** A próxima vira a atual; a antiga é liberada. */
    private fun finishCrossfade() {
        val np = nextPlayer ?: run {
            fadeRunning = false
            return
        }
        handler.removeCallbacks(fadeRunnable)
        fadeRunning = false
        val old = mediaPlayer
        mediaPlayer = np
        nextPlayer = null
        // 2.16.0: o player promovido ganha listeners de verdade;
        // antes mantinha os do fade e erro posterior era engolido
        // ("tocando" mudo, progresso congelado).
        val generation = ++playGeneration
        val promoted = queue.getOrNull(fadeNextIndex)
        np.setOnCompletionListener {
            if (generation == playGeneration && it === mediaPlayer) {
                val pos = try { it.currentPosition }
                    catch (e: Exception) { 0 }
                val dur = try { it.duration }
                    catch (e: Exception) { 0 }
                if (PlaybackTickOps.isPrematureCompletion(pos, dur) &&
                    promoted != null
                ) {
                    onPlaybackFailed(
                        promoted, what = -2, extra = 0,
                        positionMs = pos,
                        route = "fim prematuro após fade"
                    )
                } else {
                    onTrackCompleted()
                }
            }
        }
        np.setOnErrorListener { player, what, extra ->
            if (generation == playGeneration && player === mediaPlayer) {
                promoted?.let {
                    onPlaybackFailed(
                        it, what, extra,
                        positionMs = currentPosition(),
                        route = "após transição suave"
                    )
                }
            }
            true
        }
        if (fadeNextIndex in queue.indices) currentIndex = fadeNextIndex
        fadeNextIndex = -1
        val v = gainOf(np) * duckFactor
        try { np.setVolume(v, v) } catch (ignored: Exception) { }
        if (old != null && old !== np) releasePlayerInstance(old)
        failureToastShown = false
        pendingRetryResumeMs = 0
        isPlaying = true
        currentSong = queue.getOrNull(currentIndex)
        appContext?.let { ctx -> currentSong?.let { onTrackStarted(ctx, it) } }
        notifySongChanged()
        notifyPlayState()
        notifyQueueChanged()
        notifyWidget()
        savePlaybackState()
        handler.removeCallbacks(progressRunnable)
        handler.post(progressRunnable)
        startService()
    }

    /** Cancela o fade: volume da atual volta a 1 e a próxima é liberada. */
    fun cancelCrossfade() {
        handler.removeCallbacks(fadeRunnable)
        fadeRunning = false
        fadeNextIndex = -1
        nextPlayer?.let { releasePlayerInstance(it) }
        nextPlayer = null
        applyCurrentVolume()
    }

    // ---------- Fila de reprodução (1.4.0) ----------
    /** Insere logo depois da faixa atual. Sem fila, começa a tocar. */
    fun playNext(song: Song) {
        if (queue.isEmpty() || currentIndex < 0) { play(listOf(song), 0); return }
        // 2.15.2: inserir durante o crossfade não cancelava e
        // corrompia a identidade da faixa (título/capa errados,
        // próxima repetia a já ouvida), igual a remover/mover.
        cancelCrossfade()
        val (newQueue, newIndex) = QueueOps.playNext(queue, currentIndex, song)
        rememberBaseRank(song)
        queue = newQueue
        currentIndex = newIndex
        notifyQueueChanged()
        savePlaybackState()
    }

    /** Adiciona ao fim da fila. Sem fila, começa a tocar. */
    fun addToQueue(song: Song) {
        if (queue.isEmpty() || currentIndex < 0) { play(listOf(song), 0); return }
        val (newQueue, newIndex) = QueueOps.addToQueue(queue, currentIndex, song)
        rememberBaseRank(song)
        queue = newQueue
        currentIndex = newIndex
        notifyQueueChanged()
        savePlaybackState()
    }

    /** Remove da fila (nunca a faixa atual). */
    fun removeFromQueue(index: Int): Boolean {
        val result = QueueOps.removeAt(queue, currentIndex, index) ?: return false
        // Remover a próxima preparada no crossfade cancela o fade;
        // a atual continua tocando sem interrupção.
        cancelCrossfade()
        queue = result.first
        currentIndex = result.second
        notifyQueueChanged()
        savePlaybackState()
        return true
    }

    /** 1.11.0 (54): reordena a fila (só próximas, sem mover a atual). */
    fun moveInQueue(from: Int, to: Int): Boolean {
        val result = QueueMoveOps.move(queue, currentIndex, from, to)
            ?: return false
        cancelCrossfade()
        queue = result.first
        currentIndex = result.second
        notifyQueueChanged()
        savePlaybackState()
        return true
    }

    /** 1.11.0 (54): limpa as próximas, mantendo a música atual. */
    fun clearUpcoming() {
        if (queue.isEmpty() || currentIndex !in queue.indices) return
        cancelCrossfade()
        queue = queue.take(currentIndex + 1)
        notifyQueueChanged()
        savePlaybackState()
    }

    /** Música nova na fila entra no fim da ordem original. */
    private fun rememberBaseRank(song: Song) {
        if (song.id !in baseRanks) {
            val nextRank = (baseRanks.values.maxOrNull() ?: -1) + 1
            baseRanks = baseRanks + (song.id to nextRank)
        }
    }

    fun jumpTo(index: Int) {
        if (index !in queue.indices || index == currentIndex) return
        resetFailureState()
        failureToastShown = false
        focusState = AudioFocusPolicy.onExplicitPlay(focusState)
        currentIndex = index
        playCurrent()
        notifyQueueChanged()
    }

    fun upcoming(): List<Song> = QueueOps.upcoming(queue, currentIndex)

    /**
     * Música excluída do celular: sai da fila (todas as ocorrências).
     * Se era a que estava tocando/carregada, pula para a próxima da
     * fila; sem próxima, para e limpa a atual (mini player some).
     */
    fun removeSong(songId: Long) {
        cancelPendingRetry()
        cancelCrossfade()
        val wasLoaded = currentSong?.id == songId
        val removal = QueueOps.removeSong(queue, currentIndex, songId)
        queue = removal.queue
        currentIndex = removal.currentIndex
        if (removal.currentRemoved || wasLoaded) {
            if (removal.hasNext && currentIndex in queue.indices) {
                if (focusState.explicitPlay) {
                    playCurrent()
                } else {
                    // Estava pausado: carrega a próxima pausada (1.9.1).
                    currentSong = queue.getOrNull(currentIndex)
                    isPlaying = false
                    preparePaused(0)
                    notifySongChanged()
                    notifyPlayState()
                    notifyWidget()
                }
            } else {
                handler.removeCallbacks(progressRunnable)
                try { mediaPlayer?.stop() } catch (ignored: Exception) { }
                releasePlayer()
                isPlaying = false
                currentSong = null
                notifySongChanged()
                notifyPlayState()
                notifyWidget()
                MediaSessionManager.deactivate()
                stopService()
            }
        }
        notifyQueueChanged()
        savePlaybackState()
    }

    // ---------- Equalizador (1.4.0; tela estilo Lark na 2.12.0) ----------
    private val equalizers = HashMap<MediaPlayer, Equalizer>()
    var eqPreset: String = EqPresets.NAMES[0]
        private set
    /** Liga/desliga sem apagar o ajuste (2.12.0). */
    var eqEnabled: Boolean = true
        private set
    /** Ganhos manuais -1..1 (vazio = usa o preset). */
    var eqCustomGains: List<Float> = emptyList()
        private set
    /** Bandas reais do aparelho, aprendidas ao anexar o efeito. */
    var eqBandFreqsHz: List<Int> = EqPresets.CANONICAL_FREQS_HZ
        private set
    var eqMaxDb: Float = 15f
        private set

    private fun eqPrefs(context: Context) =
        context.applicationContext.getSharedPreferences(
            "sol_player_eq", Context.MODE_PRIVATE
        )

    /** Rótulo do estado para botões/linhas: Desligado/preset/Personalizado. */
    fun eqStateLabel(): String = when {
        !eqEnabled -> "Desligado"
        eqPreset == EqPresets.CUSTOM -> EqPresets.CUSTOM
        else -> eqPreset
    }

    /** Ganhos atuais para [bandCount] bandas (preset ou manual). */
    fun eqGains(bandCount: Int): List<Float> =
        if (eqPreset == EqPresets.CUSTOM &&
            eqCustomGains.isNotEmpty()
        ) {
            EqPresets.resample(eqCustomGains, bandCount)
        } else {
            EqPresets.gainsFor(eqPreset, bandCount)
        }

    /** Aplica um preset (persiste). Falha nunca quebra a reprodução. */
    fun setEqPreset(context: Context, name: String) {
        eqPreset = if (EqPresets.NAMES.contains(name)) {
            name
        } else {
            EqPresets.NAMES[0]
        }
        eqEnabled = true
        try {
            eqPrefs(context).edit()
                .putString("preset", eqPreset)
                .putBoolean("enabled", true)
                .apply()
        } catch (ignored: Exception) { }
        reapplyEqualizer()
    }

    /** Ajuste manual: arrastar uma banda vira Personalizado. */
    fun setEqCustomGains(context: Context, gains: List<Float>) {
        eqCustomGains = gains.map { it.coerceIn(-1f, 1f) }
        eqPreset = EqPresets.CUSTOM
        eqEnabled = true
        try {
            eqPrefs(context).edit()
                .putString("preset", eqPreset)
                .putString(
                    "custom_gains",
                    EqPresets.gainsToCsv(eqCustomGains)
                )
                .putBoolean("enabled", true)
                .apply()
        } catch (ignored: Exception) { }
        reapplyEqualizer()
    }

    /** Liga/desliga mantendo preset e ajuste manual salvos. */
    fun setEqEnabled(context: Context, enabled: Boolean) {
        eqEnabled = enabled
        try {
            eqPrefs(context).edit()
                .putBoolean("enabled", enabled)
                .apply()
        } catch (ignored: Exception) { }
        reapplyEqualizer()
    }

    fun loadEqPreset(context: Context) {
        try {
            val prefs = eqPrefs(context)
            val saved = prefs.getString(
                "preset", EqPresets.NAMES[0]
            ) ?: EqPresets.NAMES[0]
            eqPreset = if (
                EqPresets.NAMES.contains(saved) ||
                saved == EqPresets.CUSTOM
            ) {
                saved
            } else {
                EqPresets.NAMES[0]
            }
            eqCustomGains = EqPresets.gainsFromCsv(
                prefs.getString("custom_gains", null)
            )
            if (eqPreset == EqPresets.CUSTOM &&
                eqCustomGains.isEmpty()
            ) {
                eqPreset = EqPresets.NAMES[0]
            }
            eqEnabled = prefs.getBoolean("enabled", true)
        } catch (ignored: Exception) { }
    }

    private fun reapplyEqualizer() {
        mediaPlayer?.let { attachEqualizer(it) }
        nextPlayer?.let { attachEqualizer(it) }
    }

    /**
     * Anexa o equalizador a um MediaPlayer (baixado, crossfade
     * ou streaming). Público para o player de streaming usar o
     * mesmo ajuste. Falha segura: segue sem efeito, com log.
     */
    fun attachEqualizer(mp: MediaPlayer) {
        try {
            try { equalizers.remove(mp)?.release() }
            catch (ignored: Exception) { }
            val gainsFlat = eqGains(5).all { it == 0f }
            if (!eqEnabled || gainsFlat) return // sem efeito
            val eq = Equalizer(0, mp.audioSessionId)
            eq.enabled = true
            val bands = eq.numberOfBands.toInt()
                .coerceAtLeast(1)
            val range = eq.bandLevelRange
            val maxLevel = range[1].toInt()
            // Aprende bandas reais para a tela se adaptar.
            try {
                eqBandFreqsHz = (0 until bands).map { band ->
                    eq.getCenterFreq(band.toShort()) / 1000
                }
                eqMaxDb = maxLevel / 100f
            } catch (ignored: Exception) { }
            val gains = eqGains(bands)
            for (band in 0 until bands) {
                val level = (gains[band] * maxLevel).toInt()
                    .coerceIn(range[0].toInt(), range[1].toInt())
                eq.setBandLevel(band.toShort(), level.toShort())
            }
            equalizers[mp] = eq
        } catch (t: Throwable) {
            // Aparelho sem suporte / sessão inválida: segue sem
            // equalizador, registrado uma vez no Último log.
            try { equalizers.remove(mp)?.release() }
            catch (ignored2: Exception) { }
            logEqFailureOnce(t)
        }
    }

    /**
     * Arrastar banda: atualiza os níveis ao vivo sem recriar o
     * efeito a cada movimento; a persistência fica para o fim
     * do arraste ([setEqCustomGains]).
     */
    fun applyEqLevelsLive(gains: List<Float>) {
        eqCustomGains = gains.map { it.coerceIn(-1f, 1f) }
        eqPreset = EqPresets.CUSTOM
        eqEnabled = true
        if (equalizers.isEmpty()) {
            reapplyEqualizer()
            return
        }
        equalizers.values.forEach { eq ->
            try {
                val bands = eq.numberOfBands.toInt().coerceAtLeast(1)
                val range = eq.bandLevelRange
                val maxLevel = range[1].toInt()
                val resampled = EqPresets.resample(gains, bands)
                for (band in 0 until bands) {
                    val level = (resampled[band] * maxLevel).toInt()
                        .coerceIn(range[0].toInt(), range[1].toInt())
                    eq.setBandLevel(band.toShort(), level.toShort())
                }
                eq.enabled = true
            } catch (ignored: Throwable) { }
        }
    }

    /** Libera o efeito de um player (streaming ao fechar/trocar). */
    fun releaseEqualizer(mp: MediaPlayer) {
        try { equalizers.remove(mp)?.release() }
        catch (ignored: Exception) { }
    }

    private var eqFailureLogged = false
    private fun logEqFailureOnce(t: Throwable) {
        if (eqFailureLogged) return
        eqFailureLogged = true
        try {
            DownloadLog.log(
                "Equalizador indisponível neste aparelho " +
                    "(${t.javaClass.simpleName}); a música segue " +
                    "tocando normal."
            )
        } catch (ignored: Throwable) { }
    }

    /** Sessão de áudio atual (visual da batida no streaming). */
    fun audioSessionId(): Int? = try {
        mediaPlayer?.audioSessionId
    } catch (ignored: Exception) {
        null
    }

    /**
     * Pausa explícita e idempotente (1.6.1): chamar já pausado não faz
     * nada — nunca vira play por acidente (o toggle cego no handler de
     * foco era metade do bug). [byFocus] marca pausa por perda
     * transitória de foco, a única que pode retomar no GAIN.
     */
    fun pause() {
        focusState = AudioFocusPolicy.onUserPause(focusState)
        // Pausar durante o preparo cancela a intenção: quando
        // preparar, fica pausado (guarda anti-autoplay).
        if (isPreparing) {
            isPlaying = false
            notifyPlayState()
            notifyWidget()
            return
        }
        pauseInternal()
    }

    private fun pauseInternal() {
        if (!isPlaying) return
        cancelCrossfade()
        try { mediaPlayer?.pause() } catch (ignored: Exception) { }
        isPlaying = false
        handler.removeCallbacks(progressRunnable)
        notifyPlayState()
        notifyWidget()
        savePlaybackState()
        updateNotification()
    }

    /**
     * Play explícito e idempotente: já tocando, não faz nada.
     * É chamado pelos botões do usuário, notificação, widget e fone —
     * nunca por abrir/restaurar o app (1.9.1).
     */
    fun resume() {
        if (isPlaying) return
        failureToastShown = false
        if (isPreparing) {
            // Já está preparando para tocar: só renova a intenção,
            // sem start() prematuro nem reiniciar o preparo.
            focusState = AudioFocusPolicy.onExplicitPlay(focusState)
            return
        }
        focusState = AudioFocusPolicy.onExplicitPlay(focusState)
        val mp = mediaPlayer
        if (mp == null) {
            // 2.16.2: pausou na espera do retry, play retoma da
            // posição da falha, não do zero.
            if (queue.isNotEmpty() && currentIndex >= 0) {
                playCurrentInternal(pendingRetryResumeMs)
            }
            return
        }
        try {
            requestAudioFocus()
            val v = gainOf(mp) * duckFactor
            mp.setVolume(v, v)
            // Velocidade só agora, no play explícito (1.9.1).
            applySpeed(mp, allowPaused = true)
            mp.start()
        } catch (ignored: Exception) {
            playCurrentInternal(pendingRetryResumeMs)
            return
        }
        pendingRetryResumeMs = 0
        isPlaying = true
        handler.removeCallbacks(progressRunnable)
        handler.post(progressRunnable)
        notifyPlayState()
        notifyWidget()
        savePlaybackState()
        startService()
    }

    fun togglePlayPause() {
        // 2.14.0: durante o preparo, o toque pausa (cancela a
        // intenção) em vez de reiniciar a preparação.
        // 2.16.2: preparando já pausado, o toque renova a
        // intenção (ícone mostra play, então play ele faz).
        if (showPauseIcon) pause() else resume()
    }

    fun next() {
        if (queue.isEmpty()) return
        resetFailureState()
        failureToastShown = false
        focusState = AudioFocusPolicy.onExplicitPlay(focusState)
        cancelCrossfade()
        // 2.12.0: próxima da ordem exibida (aleatório já está
        // embaralhado na fila); no fim, volta ao começo.
        currentIndex = (currentIndex + 1) % queue.size
        playCurrent()
    }

    fun prev() {
        if (queue.isEmpty()) return
        resetFailureState()
        failureToastShown = false
        focusState = AudioFocusPolicy.onExplicitPlay(focusState)
        cancelCrossfade()
        // 2.15.1: anterior volta de verdade, em qualquer ponto da
        // música — antes, passados 3s, só reiniciava a atual, e
        // isso valia para player, gesto, notificação, widget e
        // fone (MediaSession), pois todos caem aqui. Na primeira
        // da fila gira para a última, como o próxima gira no fim.
        currentIndex = QueueOrderOps.prevIndex(
            queue.size, currentIndex
        ) ?: return
        playCurrent()
    }

    fun seekTo(ms: Int) {
        cancelCrossfade()
        try { mediaPlayer?.seekTo(ms) } catch (ignored: Exception) { }
        MediaSessionManager.update()
        savePlaybackState()
    }

    fun currentPosition(): Int = try { mediaPlayer?.currentPosition ?: 0 } catch (e: Exception) { 0 }
    fun duration(): Int = try { mediaPlayer?.duration ?: (currentSong?.duration?.toInt() ?: 0) } catch (e: Exception) { 0 }

    fun toggleShuffle(): Boolean {
        shuffle = !shuffle
        // 2.12.0: ligar embaralha as próximas na própria fila;
        // desligar restaura a ordem original. A atual não sai
        // do lugar e nada começa a tocar por causa disso.
        cancelCrossfade()
        if (shuffle) {
            baseRanks = QueueOrderOps.ranksOf(queue)
            queue = QueueOrderOps.shuffled(queue, currentIndex)
        } else {
            queue = QueueOrderOps.restored(
                queue, currentIndex, baseRanks
            )
        }
        notifyQueueChanged()
        savePlaybackState()
        return shuffle
    }

    fun cycleRepeat(): Int {
        // 2.15.2: trocar o repetir durante o crossfade era
        // ignorado naquela transição; cancela o fade para o
        // novo modo valer já no fim desta faixa.
        cancelCrossfade()
        repeatMode = when (repeatMode) {
            REPEAT_OFF -> REPEAT_ALL
            REPEAT_ALL -> REPEAT_ONE
            else -> REPEAT_OFF
        }
        savePlaybackState()
        return repeatMode
    }

    /** Velocidades oferecidas (2.13.0: escolha direta na engrenagem). */
    val speedOptions: List<Float> get() = SPEEDS.toList()

    /** Escolhe a velocidade direto (2.13.0), sem tocar sozinho. */
    fun setSpeed(value: Float): Float {
        val index = SPEEDS.indexOfFirst { it == value }
        if (index < 0) return playbackSpeed
        speedIndex = index
        applySpeed(mediaPlayer)
        applySpeed(nextPlayer)
        MediaSessionManager.update()
        savePlaybackState()
        return playbackSpeed
    }

    /** Alterna 0.75x → 1x → 1.25x → 1.5x → 2x. Retorna a velocidade atual. */
    fun cycleSpeed(): Float {
        speedIndex = (speedIndex + 1) % SPEEDS.size
        applySpeed(mediaPlayer)
        applySpeed(nextPlayer)
        MediaSessionManager.update()
        savePlaybackState()
        return playbackSpeed
    }

    private fun applySpeed(mp: MediaPlayer?, allowPaused: Boolean = false) {
        if (mp == null) return
        // setPlaybackParams com velocidade > 0 retoma player pausado:
        // fora do play explícito, só aplica tocando (1.9.1). Trocar a
        // velocidade pausado não pode começar a tocar sozinho.
        if (!allowPaused && mp === mediaPlayer && !isPlaying) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                mp.playbackParams = mp.playbackParams.setSpeed(playbackSpeed)
            }
        } catch (ignored: Exception) { }
    }

    /** minutos = 0 desliga o timer. */
    fun setSleepTimer(minutes: Int) {
        cancelSleepTimer()
        if (minutes <= 0) return
        sleepTimerRemainingMs = minutes * 60L * 1000L
        val endAt = SystemClock.uptimeMillis() + sleepTimerRemainingMs
        val runnable = object : Runnable {
            override fun run() {
                sleepTimerRemainingMs = endAt - SystemClock.uptimeMillis()
                if (sleepTimerRemainingMs <= 0) {
                    sleepTimerRunnable = null
                    sleepTimerRemainingMs = 0
                    stop()
                } else {
                    handler.postDelayed(this, 1000)
                }
            }
        }
        sleepTimerRunnable = runnable
        handler.postDelayed(runnable, 1000)
    }

    fun cancelSleepTimer() {
        sleepTimerRunnable?.let { handler.removeCallbacks(it) }
        sleepTimerRunnable = null
        sleepTimerRemainingMs = 0
    }

    fun sleepTimerRemainingMinutes(): Int =
        ((sleepTimerRemainingMs + 59999) / 60000).toInt()

    private fun releasePlayerInstance(mp: MediaPlayer) {
        // 2.16.1: sem listeners, nenhum callback atrasado do
        // player antigo chega para culpar a música atual.
        try { mp.setOnErrorListener(null) } catch (ignored: Exception) { }
        try { mp.setOnCompletionListener(null) } catch (ignored: Exception) { }
        try { mp.setOnPreparedListener(null) } catch (ignored: Exception) { }
        trackGains.remove(mp)
        try { loudnessEnhancers.remove(mp)?.release() } catch (ignored: Exception) { }
        try { equalizers.remove(mp)?.release() } catch (ignored: Exception) { }
        try { mp.release() } catch (ignored: Exception) { }
    }

    private fun releasePlayer() {
        isPreparing = false
        mediaPlayer?.let { releasePlayerInstance(it) }
        mediaPlayer = null
    }

    private fun startService() {
        val ctx = appContext ?: return
        val intent = Intent(ctx, MusicService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        } catch (ignored: Throwable) {
            // Android 12+ pode barrar FGS vindo do fundo (widget):
            // a sessão continua publicada e o play pelo app sobe o serviço.
        }
    }

    private fun updateNotification() {
        val ctx = appContext ?: return
        try {
            ctx.startService(Intent(ctx, MusicService::class.java).apply {
                action = MusicService.ACTION_UPDATE
            })
        } catch (ignored: Throwable) {
            NotificationHelper.refresh(ctx)
        }
    }

    private fun stopService() {
        val ctx = appContext ?: return
        ctx.stopService(Intent(ctx, MusicService::class.java))
    }

    fun stop() {
        cancelPendingRetry()
        cancelCrossfade()
        handler.removeCallbacks(progressRunnable)
        savePlaybackState()
        try { mediaPlayer?.stop() } catch (ignored: Exception) { }
        releasePlayer()
        isPlaying = false
        notifyPlayState()
        notifyWidget()
        MediaSessionManager.deactivate()
        abandonAudioFocus()
        stopService()
    }

    /** Atualiza metadados da sessão após editar a música atual. */
    fun refreshCurrentSongMetadata(updated: Song) {
        if (currentSong?.id != updated.id) return
        currentSong = updated
        queue = queue.map { if (it.id == updated.id) updated else it }
        MediaSessionManager.update()
        notifySongChanged()
        notifyWidget()
        updateNotification()
    }
}
