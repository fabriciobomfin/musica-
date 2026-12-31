package com.sol.player

import android.app.Activity
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.random.Random

/** Item da fila de streaming (resultado da busca / lista de vídeos). */
data class StreamQueueItem(
    val videoId: String,
    val title: String,
    val channelId: String,
    val channelName: String
)

/** Lógica pura da fila de streaming (testável na JVM). */
object StreamQueueLogic {
    const val REPEAT_OFF = 0
    const val REPEAT_ALL = 1
    const val REPEAT_ONE = 2

    /**
     * Próximo índice ao terminar/tocar próxima. -1 = fim da fila.
     * [manual] = toque em próxima (repetir uma não segura o toque).
     */
    fun nextIndex(
        current: Int,
        size: Int,
        shuffle: Boolean,
        repeat: Int,
        manual: Boolean,
        random: Random = Random.Default
    ): Int {
        if (size <= 0) return -1
        if (repeat == REPEAT_ONE && !manual) return current.coerceIn(0, size - 1)
        if (shuffle && size > 1) {
            var next = random.nextInt(size)
            while (next == current) next = random.nextInt(size)
            return next
        }
        val next = current + 1
        return when {
            next < size -> next
            repeat == REPEAT_ALL -> 0
            manual && repeat == REPEAT_ONE -> 0
            else -> -1
        }
    }

    /** Anterior manual: sempre volta, nunca reinicia a atual (2.15.1). */
    fun prevIndex(current: Int, size: Int): Int {
        if (size <= 0) return -1
        return if (current > 0) current - 1 else size - 1
    }

    /**
     * 2.15.2: intenção de tocar no streaming. Pausar enquanto
     * carrega cancela a intenção (não começa sozinho quando
     * prepara); apertar de novo renova. Ícone de pause só
     * aparece tocando ou carregando COM intenção de tocar.
     */
    fun toggleIntendedWhileLoading(playIntended: Boolean): Boolean =
        !playIntended

    fun showPauseIcon(
        playing: Boolean,
        loading: Boolean,
        playIntended: Boolean
    ): Boolean = playing || (loading && playIntended)

    fun formatTime(ms: Int): String {
        val total = (ms.coerceAtLeast(0)) / 1000
        return "%d:%02d".format(total / 60, total % 60)
    }
}

/**
 * 2.16.0: controle externo do streaming. Enquanto a tela de
 * streaming está aberta, fone/tela de bloqueio/notificação
 * controlam ELA (antes controlavam a biblioteca pausada e
 * podiam tocar dois áudios ao mesmo tempo).
 */
object StreamControl {
    @Volatile var active: Boolean = false
    @Volatile var onPlay: (() -> Unit)? = null
    @Volatile var onPause: (() -> Unit)? = null
    /** Botão play/pause da notificação/widget (alternar). */
    @Volatile var onToggle: (() -> Unit)? = null
    @Volatile var onNext: (() -> Unit)? = null
    @Volatile var onPrev: (() -> Unit)? = null
    @Volatile var onSeek: ((Long) -> Unit)? = null
    @Volatile var onStop: (() -> Unit)? = null
    // 2.16.2: foco de áudio/noisy chegam pelo listener único do
    // PlayerManager (um pedido só) e são delegados para cá
    // enquanto o streaming manda no som.
    /** Perda de foco; true = transitória (pode retomar no ganho). */
    @Volatile var onFocusLoss: ((Boolean) -> Unit)? = null
    @Volatile var onFocusGain: (() -> Unit)? = null
    @Volatile var onDuck: ((Boolean) -> Unit)? = null
    @Volatile var onNoisy: (() -> Unit)? = null
    // 2.16.2: estado publicado para notificação/widget refletirem
    // o streaming, nunca a biblioteca pausada como se tocasse.
    @Volatile var title: String? = null
    @Volatile var artist: String? = null
    @Volatile var showPause: Boolean = false

    fun clear() {
        active = false
        onPlay = null; onPause = null; onToggle = null; onNext = null
        onPrev = null; onSeek = null; onStop = null
        onFocusLoss = null; onFocusGain = null
        onDuck = null; onNoisy = null
        title = null; artist = null; showPause = false
    }
}

/** Fila entregue pela tela Baixar ao abrir o player de streaming. */
object StreamQueueHolder {
    var items: List<StreamQueueItem> = emptyList()
    var startIndex: Int = 0
}

/**
 * Player completo em streaming (1.13.0), como no vídeo: tocar num
 * resultado da busca abre aqui — capa, progresso arrastável,
 * shuffle/anterior/play/próxima/repetir sobre os resultados e
 * Baixar MP3/MP4 sem sair. Só toca porque ele tocou; não entra no
 * histórico nem mexe na fila das músicas baixadas.
 */
class StreamPlayerActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val netExecutor = Executors.newSingleThreadExecutor()

    private var items: List<StreamQueueItem> = emptyList()
    private var index: Int = 0
    private var shuffle = false
    private var repeat = StreamQueueLogic.REPEAT_OFF

    private var player: MediaPlayer? = null
    private var prepared = false
    private var playing = false
    private var loading = false
    // 2.15.2: intenção explícita de tocar. Pausar durante o
    // carregamento (ou próxima no fim dos resultados) cancela
    // a intenção: quando preparar, fica pausado em vez de
    // começar sozinho — igual às músicas baixadas (2.14.0).
    private var playIntended = false
    private var generation = 0
    // 2.16.1: tentativas automáticas do streaming (URL expirada
    // ou rede tropeçando não é "não consegui tocar" de vez).
    private var streamAttempts = 0
    private var streamResumeMs = 0
    // 2.16.2: posição da última falha (tentativas zeram só após
    // tocar bem além dela) e a espera de retry pendente, que
    // pausar cancela de verdade em vez de travar em "Carregando".
    private var lastStreamFailurePosMs = 0
    private var pendingRetry: Runnable? = null
    private var streamPausedByFocus = false
    private var streamDucked = false
    // Última posição vista tocando: após completar, o
    // currentPosition tende a reportar a duração e esconderia
    // um fim prematuro.
    private var lastStreamPosMs = 0
    private var seeking = false
    private var streamUrl: String = ""
    private var streamHeaders: Map<String, String> = emptyMap()

    private lateinit var coverView: ImageView
    private lateinit var titleView: TextView
    private lateinit var channelView: TextView
    private lateinit var stateView: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var posView: TextView
    private lateinit var durView: TextView
    private lateinit var playButton: ImageButton
    private lateinit var shuffleButton: ImageButton
    private lateinit var repeatButton: ImageButton
    // 2.12.0: visual da batida + equalizador também no streaming.
    private var beatView: BeatBarsView? = null
    private var visualizerSource: VisualizerBeatSource? = null

    private val progressRunnable = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && prepared && !seeking) {
                try {
                    val dur = p.duration
                    val pos = p.currentPosition
                    lastStreamPosMs = pos
                    if (dur > 0) {
                        seekBar.max = dur
                        seekBar.progress = pos
                        durView.text = StreamQueueLogic.formatTime(dur)
                    }
                    posView.text = StreamQueueLogic.formatTime(pos)
                    // 2.16.2: tocou bem além do ponto da falha,
                    // tentativas zeram (falha nova ganha as suas;
                    // falha sempre no mesmo ponto não vira laço).
                    if (streamAttempts > 0 && playing &&
                        PlaybackFailureOps.failureClearedByProgress(
                            pos, lastStreamFailurePosMs
                        )
                    ) {
                        streamAttempts = 0
                    }
                } catch (ignored: Throwable) { }
            }
            mainHandler.postDelayed(this, 500)
        }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(AppearanceStore.wrapFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SolTheme.applySavedTheme(this)
        items = StreamQueueHolder.items
        index = StreamQueueHolder.startIndex.coerceIn(
            0, (items.size - 1).coerceAtLeast(0)
        )
        setContentView(buildLayout())
        if (items.isEmpty()) {
            stateView.text = "Nada para tocar. Volte e toque num resultado."
            return
        }
        // Streaming manda no som: a biblioteca pausa e não retoma sozinha.
        try { PlayerManager.pause() } catch (ignored: Throwable) { }
        // 2.16.0: fone/notificação passam a controlar o streaming.
        PlayerManager.init(this)
        MediaSessionManager.init(this)
        StreamControl.active = true
        // 2.16.2: comandos externos idempotentes — play nunca
        // pausa, pause nunca toca, stop durante o carregamento
        // impede começar (antes eram toggles disfarçados).
        StreamControl.onPlay = { externalPlay() }
        StreamControl.onPause = { externalPause() }
        StreamControl.onToggle = { togglePlay() }
        StreamControl.onNext = { goNext(manual = true) }
        StreamControl.onPrev = { goPrev() }
        StreamControl.onSeek = { pos ->
            if (prepared) {
                try {
                    player?.seekTo(pos.toInt())
                    lastStreamPosMs = pos.toInt()
                } catch (ignored: Throwable) { }
            }
        }
        StreamControl.onStop = { externalPause() }
        StreamControl.onFocusLoss = { transient ->
            onStreamFocusLoss(transient)
        }
        StreamControl.onFocusGain = { onStreamFocusGain() }
        StreamControl.onDuck = { duck -> onStreamDuck(duck) }
        StreamControl.onNoisy = { externalPause() }
        playCurrent()
        mainHandler.post(progressRunnable)
    }

    override fun onResume() {
        super.onResume()
        beatView?.setRunning(true)
    }

    override fun onPause() {
        beatView?.setRunning(false)
        super.onPause()
    }

    override fun onDestroy() {
        pendingRetry?.let { mainHandler.removeCallbacks(it) }
        pendingRetry = null
        StreamControl.clear()
        // 2.16.2: sessão/notificação/widget voltam a refletir a
        // biblioteca (pausada) em vez do streaming que fechou.
        MediaSessionManager.update()
        if (PlayerManager.currentSong != null) {
            NotificationHelper.refresh(this)
        } else {
            NotificationHelper.cancel(this)
        }
        SolWidgetProvider.updateAll(this)
        mainHandler.removeCallbacks(progressRunnable)
        releasePlayer()
        netExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun dp(v: Int): Int = SolTheme.dp(this, v)

    private fun buildLayout(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.screenBackground()
            setPadding(dp(20), dp(14), dp(20), dp(16))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            SolTheme.iconButton(this, R.drawable.ic_back, SolTheme.textPrimary, 48, 13)
                .apply {
                    contentDescription = "Voltar"
                    setOnClickListener { finish() }
                },
            LinearLayout.LayoutParams(dp(48), dp(48))
        )
        header.addView(
            SolTheme.caption(this, "TOCANDO DO YOUTUBE", 13f).apply {
                gravity = Gravity.CENTER
                letterSpacing = 0.12f
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(
            SolTheme.iconButton(
                this, R.drawable.ic_equalizer,
                SolTheme.textPrimary, 48, 13
            ).apply {
                contentDescription = "Equalizador"
                setOnClickListener { EqualizerUi.show(this@StreamPlayerActivity) }
            },
            LinearLayout.LayoutParams(dp(48), dp(48))
        )
        root.addView(header)

        coverView = ImageView(this).apply {
            // 2.9.1: nota de espera pequena e centrada (antes,
            // CENTER_CROP sem padding esticava a nota pela capa
            // inteira); a thumbnail entra em recorte central.
            scaleType = ImageView.ScaleType.CENTER
            val pad = dp(72)
            setPadding(pad, pad, pad, pad)
            background = SolTheme.rounded(SolTheme.surface2, 20, SolTheme.borderSoft)
            setImageResource(R.drawable.ic_music_note)
            setColorFilter(SolTheme.accent)
        }
        SolTheme.clipCover(coverView, 20)
        root.addView(
            coverView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { topMargin = dp(16) }
        )

        // Barrinhas da batida abaixo da capa (2.12.0).
        val bars = BeatBarsView(this, barCount = 32).apply {
            playingProvider = { playing }
            accent = SolTheme.accent
            accentSoft = SolTheme.accentSoft
            contentDescription = "Visual que reage à batida da música"
            visibility = if (SolTheme.appearance.beatVisualizer) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }
        beatView = bars
        root.addView(
            bars,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)
            ).apply { topMargin = dp(10) }
        )
        bars.post { bars.setRunning(true) }

        titleView = SolTheme.title(this, "", 21f).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(18), 0, 0)
        }
        root.addView(titleView)
        channelView = SolTheme.body(this, "", 15f).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(SolTheme.accent)
            setPadding(0, dp(4), 0, 0)
        }
        root.addView(channelView)
        stateView = SolTheme.caption(this, "", 12.5f).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            setPadding(0, dp(6), 0, 0)
        }
        root.addView(stateView)

        seekBar = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    bar: SeekBar?, progress: Int, fromUser: Boolean
                ) {
                    if (fromUser) posView.text =
                        StreamQueueLogic.formatTime(progress)
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {
                    seeking = true
                }

                override fun onStopTrackingTouch(bar: SeekBar?) {
                    seeking = false
                    val p = player
                    if (p != null && prepared && bar != null) {
                        try {
                            p.seekTo(bar.progress)
                            lastStreamPosMs = bar.progress
                        } catch (ignored: Throwable) { }
                    }
                }
            })
        }
        root.addView(
            seekBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        )
        val times = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        posView = SolTheme.caption(this, "0:00", 13f)
        durView = SolTheme.caption(this, "0:00", 13f).apply {
            gravity = Gravity.END
        }
        times.addView(
            posView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        times.addView(
            durView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(times)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        shuffleButton = controlButton(R.drawable.ic_shuffle, "Aleatório") {
            shuffle = !shuffle
            updateControlStates()
            toast(if (shuffle) "Aleatório ligado" else "Aleatório desligado")
        }
        controls.addView(shuffleButton, LinearLayout.LayoutParams(0, dp(52), 1f))
        controls.addView(
            controlButton(R.drawable.ic_prev, "Anterior") { goPrev() },
            LinearLayout.LayoutParams(0, dp(52), 1f)
        )
        playButton = ImageButton(this).apply {
            background = SolTheme.accentCircle()
            setImageResource(R.drawable.ic_pause)
            setColorFilter(SolTheme.onAccent)
            setPadding(dp(20), dp(20), dp(20), dp(20))
            contentDescription = "Play/Pause"
            setOnClickListener { togglePlay() }
        }
        controls.addView(playButton, LinearLayout.LayoutParams(dp(76), dp(76)))
        controls.addView(
            controlButton(R.drawable.ic_next, "Próxima") { goNext(manual = true) },
            LinearLayout.LayoutParams(0, dp(52), 1f)
        )
        repeatButton = controlButton(R.drawable.ic_repeat, "Repetir") {
            repeat = (repeat + 1) % 3
            updateControlStates()
            toast(
                when (repeat) {
                    StreamQueueLogic.REPEAT_ALL -> "Repetir tudo"
                    StreamQueueLogic.REPEAT_ONE -> "Repetir esta"
                    else -> "Repetir desligado"
                }
            )
        }
        controls.addView(repeatButton, LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(controls)

        val downloads = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(16), 0, 0)
        }
        downloads.addView(
            SolTheme.primaryButton(this, "Baixar MP3") { downloadCurrent(true) }
                .apply { textSize = 14f },
            LinearLayout.LayoutParams(0, dp(52), 1.2f).apply {
                marginEnd = dp(10)
            }
        )
        downloads.addView(
            SolTheme.secondaryButton(this, "Baixar MP4") { downloadCurrent(false) }
                .apply { textSize = 14f },
            LinearLayout.LayoutParams(0, dp(52), 1f)
        )
        root.addView(downloads)
        updateControlStates()
        return root
    }

    private fun controlButton(
        iconRes: Int, description: String, onClick: () -> Unit
    ): ImageButton = ImageButton(this).apply {
        background = null
        setImageResource(iconRes)
        setColorFilter(SolTheme.textPrimary)
        setPadding(dp(13), dp(13), dp(13), dp(13))
        contentDescription = description
        setOnClickListener { onClick() }
    }

    private fun updateControlStates() {
        if (!::shuffleButton.isInitialized) return
        shuffleButton.setColorFilter(
            if (shuffle) SolTheme.accent else SolTheme.textSecondary
        )
        repeatButton.setImageResource(
            if (repeat == StreamQueueLogic.REPEAT_ONE) {
                R.drawable.ic_repeat_one
            } else {
                R.drawable.ic_repeat
            }
        )
        repeatButton.setColorFilter(
            if (repeat != StreamQueueLogic.REPEAT_OFF) {
                SolTheme.accent
            } else {
                SolTheme.textSecondary
            }
        )
        playButton.setImageResource(
            if (StreamQueueLogic.showPauseIcon(
                    playing, loading, playIntended
                )
            ) {
                R.drawable.ic_pause
            } else {
                R.drawable.ic_play
            }
        )
        // 2.16.0: sessão de mídia reflete o streaming.
        // 2.16.2: notificação (a mesma, uma só) e widget também.
        val item = current()
        if (item != null && StreamControl.active) {
            val pos = try {
                if (prepared) player?.currentPosition ?: 0 else 0
            } catch (ignored: Throwable) { 0 }
            val dur = try {
                if (prepared) player?.duration ?: 0 else 0
            } catch (ignored: Throwable) { 0 }
            val clean = cleanTitle(item.title, item.channelName)
            StreamControl.title = clean
            StreamControl.artist = item.channelName
            StreamControl.showPause = StreamQueueLogic.showPauseIcon(
                playing, loading, playIntended
            )
            MediaSessionManager.updateStream(
                clean, item.channelName, playing, pos, dur,
                buffering = loading && playIntended
            )
            NotificationHelper.refresh(this)
            SolWidgetProvider.updateAll(this)
        }
    }

    private fun current(): StreamQueueItem? = items.getOrNull(index)

    private fun playCurrent(
        isRetry: Boolean = false,
        resumeMs: Int = 0
    ) {
        val item = current() ?: return
        if (!isRetry) {
            streamAttempts = 0
            lastStreamFailurePosMs = 0
        }
        // Escolha nova (ou retry disparado) cancela espera antiga.
        pendingRetry?.let { mainHandler.removeCallbacks(it) }
        pendingRetry = null
        streamPausedByFocus = false
        streamResumeMs = resumeMs
        lastStreamPosMs = resumeMs
        releasePlayer()
        val gen = ++generation
        loading = true
        playing = false
        prepared = false
        playIntended = true
        titleView.text = cleanTitle(item.title, item.channelName)
        channelView.text = item.channelName
        stateView.text = "Carregando…"
        seekBar.progress = 0
        posView.text = "0:00"
        durView.text = "0:00"
        updateControlStates()
        loadCover(item, gen)
        val channels = try {
            DownloadStore(this).loadChannels()
        } catch (ignored: Throwable) {
            emptyList()
        }
        val allowed = if (item.channelId.isNotBlank() &&
            channels.none { it.id == item.channelId }
        ) {
            channels + ChannelInfo(item.channelId, item.channelName)
        } else {
            channels
        }
        netExecutor.execute {
            val stream = try {
                StreamPreviewResolver.resolve(applicationContext, allowed, item.videoId)
            } catch (t: Throwable) {
                DownloadLog.log(
                    "Streaming ${item.videoId} falhou " +
                        "[${t.javaClass.simpleName}]: ${t.message}"
                )
                null
            }
            mainHandler.post {
                if (gen != generation || isFinishing || isDestroyed) return@post
                if (stream == null || stream.url.isBlank()) {
                    scheduleStreamRetryOrFail(gen, streamResumeMs)
                    return@post
                }
                startStream(stream, gen)
            }
        }
    }

    private fun startStream(stream: PreviewStream, gen: Int) {
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            val headers = if (stream.userAgent.isBlank()) {
                emptyMap()
            } else {
                mapOf("User-Agent" to stream.userAgent)
            }
            streamUrl = stream.url
            streamHeaders = headers
            p.setDataSource(this, Uri.parse(stream.url), headers)
            p.setOnPreparedListener { preparedPlayer ->
                if (gen != generation) return@setOnPreparedListener
                prepared = true
                loading = false
                // 2.12.0: mesmo equalizador das baixadas.
                PlayerManager.loadEqPreset(this)
                PlayerManager.attachEqualizer(preparedPlayer)
                setupBeatSource(preparedPlayer, gen)
                if (!playIntended) {
                    // 2.15.2: ele pausou enquanto carregava (ou
                    // apertou próxima no fim): preparado e
                    // pausado, nunca começa sozinho.
                    playing = false
                    stateView.text = "Pausado"
                    updateControlStates()
                    return@setOnPreparedListener
                }
                try {
                    if (streamResumeMs > 0) {
                        try { preparedPlayer.seekTo(streamResumeMs) }
                        catch (ignored: Throwable) { }
                    }
                    // 2.16.2: streaming pede foco antes de tocar
                    // (mesmo pedido/listener da biblioteca).
                    PlayerManager.requestAudioFocusForStream()
                    val v = if (streamDucked) 0.25f else 1f
                    try { preparedPlayer.setVolume(v, v) }
                    catch (ignored: Throwable) { }
                    preparedPlayer.start()
                    playing = true
                    stateView.text = "Tocando do YouTube • sem baixar"
                } catch (ignored: Throwable) {
                    scheduleStreamRetryOrFail(gen, streamResumeMs)
                    return@setOnPreparedListener
                }
                updateControlStates()
            }
            p.setOnInfoListener { _, what, _ ->
                if (gen == generation) {
                    when (what) {
                        MediaPlayer.MEDIA_INFO_BUFFERING_START ->
                            stateView.text = "Carregando…"
                        MediaPlayer.MEDIA_INFO_BUFFERING_END ->
                            stateView.text = if (playing) {
                                "Tocando do YouTube • sem baixar"
                            } else {
                                "Pausado"
                            }
                    }
                }
                false
            }
            p.setOnCompletionListener {
                if (gen != generation) return@setOnCompletionListener
                // 2.16.2: "completou" muito antes da duração é
                // falha (stream truncado), não fim natural —
                // ganha nova tentativa retomando da posição,
                // igual à biblioteca. Sem intenção de tocar,
                // fica pausado e não emenda a próxima.
                val reported = try { it.currentPosition }
                    catch (ignored: Throwable) { 0 }
                val dur = try { it.duration }
                    catch (ignored: Throwable) { 0 }
                val pos = if (lastStreamPosMs > 0) {
                    minOf(reported, lastStreamPosMs)
                } else {
                    reported
                }
                if (PlaybackTickOps.isPrematureCompletion(pos, dur)) {
                    DownloadLog.log(
                        "Streaming fim prematuro em ${pos / 1000}s " +
                            "de ${dur / 1000}s — nova tentativa " +
                            "automática se couber."
                    )
                    if (playIntended) {
                        scheduleStreamRetryOrFail(gen, pos)
                    } else {
                        playing = false
                        stateView.text = "Pausado"
                        updateControlStates()
                    }
                    return@setOnCompletionListener
                }
                playing = false
                updateControlStates()
                goNext(manual = false)
            }
            p.setOnErrorListener { player, what, extra ->
                if (gen == generation && player === this.player) {
                    val pos = try { player.currentPosition }
                        catch (ignored: Throwable) { streamResumeMs }
                    DownloadLog.log(
                        "Streaming erro (what=$what extra=$extra, " +
                            "em ${pos / 1000}s) — nova tentativa " +
                            "automática se couber."
                    )
                    scheduleStreamRetryOrFail(gen, pos)
                }
                true
            }
            p.prepareAsync()
        } catch (t: Throwable) {
            scheduleStreamRetryOrFail(gen, streamResumeMs)
        }
    }

    /**
     * 2.16.1: falha de streaming ganha nova tentativa automática
     * (re-resolve a URL, que pode ter expirado) retomando da
     * posição; só depois de esgotar mostra a mensagem. Geração
     * antiga nunca interfere na escolha atual do usuário.
     */
    private fun scheduleStreamRetryOrFail(gen: Int, positionMs: Int) {
        if (gen != generation || isFinishing || isDestroyed) return
        lastStreamFailurePosMs = positionMs
        val dur = try { player?.duration ?: 0 }
            catch (ignored: Throwable) { 0 }
        val resumeMs = PlaybackFailureOps
            .resumePositionAfterFailure(positionMs, dur)
        streamResumeMs = resumeMs
        if (!playIntended) {
            // 2.16.2: usuário já pausou — falha sem intenção não
            // mostra mensagem nem tenta de novo; fica pausado e
            // retomável pelo play, da posição da falha.
            releasePlayer(keepGeneration = true)
            loading = false
            playing = false
            prepared = false
            playIntended = false
            stateView.text = "Pausado"
            updateControlStates()
            return
        }
        if (PlaybackFailureOps.shouldRetry(streamAttempts, playIntended)) {
            streamAttempts++
            val attempt = streamAttempts
            releasePlayer(keepGeneration = true)
            loading = true
            playing = false
            playIntended = true
            stateView.text = "Carregando…"
            updateControlStates()
            val runnable = Runnable {
                pendingRetry = null
                if (gen != generation || isFinishing || isDestroyed) {
                    return@Runnable
                }
                if (!playIntended) {
                    // Pausou durante a espera: estado pausado
                    // retomável, nunca "Carregando" travado.
                    loading = false
                    playing = false
                    prepared = false
                    stateView.text = "Pausado"
                    updateControlStates()
                    return@Runnable
                }
                playCurrent(isRetry = true, resumeMs = resumeMs)
            }
            pendingRetry = runnable
            mainHandler.postDelayed(
                runnable, PlaybackFailureOps.retryDelayMs(attempt)
            )
            return
        }
        loading = false
        playing = false
        playIntended = false
        prepared = false
        releasePlayer(keepGeneration = true)
        stateView.text =
            "Não consegui tocar agora. Confira a internet " +
                "e toque no play para tentar de novo."
        updateControlStates()
    }

    /**
     * 2.16.2: pausar durante a espera do retry cancela a espera
     * e deixa estado pausado retomável (antes o runnable morria
     * em silêncio e a tela ficava em "Carregando" para sempre).
     * Retorna true se havia espera pendente.
     */
    private fun cancelPendingStreamRetry(): Boolean {
        val runnable = pendingRetry ?: return false
        mainHandler.removeCallbacks(runnable)
        pendingRetry = null
        loading = false
        playing = false
        prepared = false
        return true
    }

    /** Play externo idempotente: já tocando/carregando, nada muda. */
    private fun externalPlay() {
        if (playing) return
        if (loading) {
            if (!playIntended) {
                // Renova a intenção; o preparo/retry em andamento
                // começa quando estiver pronto.
                playIntended = true
                streamPausedByFocus = false
                stateView.text = "Carregando…"
                updateControlStates()
            }
            return
        }
        togglePlay()
    }

    /**
     * Pause/stop externo idempotente: nunca toca. Durante o
     * carregamento cancela a intenção (e a espera de retry),
     * então nada começa sozinho quando preparar.
     */
    private fun externalPause() {
        streamPausedByFocus = false
        if (loading) {
            if (!playIntended && pendingRetry == null) return
            playIntended = false
            cancelPendingStreamRetry()
            stateView.text = "Pausado"
            updateControlStates()
            return
        }
        if (playing) {
            try { player?.pause() } catch (ignored: Throwable) { }
            playing = false
            stateView.text = "Pausado"
        }
        // Já pausado: não apaga mensagem verdadeira da tela
        // (falha/fim dos resultados) com um "Pausado" genérico.
        playIntended = false
        updateControlStates()
    }

    private fun onStreamFocusLoss(transient: Boolean) {
        if (!transient) {
            // Perda definitiva: pausa sem retomar sozinho.
            externalPause()
            return
        }
        // Transitória (ligação etc.): pausa só o que estava
        // tocando ou a caminho de tocar, para retomar no ganho.
        if (playing) {
            try { player?.pause() } catch (ignored: Throwable) { }
            playing = false
            streamPausedByFocus = true
            stateView.text = "Pausado"
            updateControlStates()
        } else if (loading && playIntended) {
            playIntended = false
            cancelPendingStreamRetry()
            streamPausedByFocus = true
            stateView.text = "Pausado"
            updateControlStates()
        }
    }

    private fun onStreamFocusGain() {
        // Só retoma o que a perda transitória pausou; ganho de
        // foco por si só nunca começa a tocar.
        if (!streamPausedByFocus) return
        streamPausedByFocus = false
        externalPlay()
    }

    private fun onStreamDuck(duck: Boolean) {
        streamDucked = duck
        val v = if (duck) 0.25f else 1f
        try { player?.setVolume(v, v) } catch (ignored: Throwable) { }
    }

    private fun togglePlay() {
        // Toque manual vence qualquer retomada por foco pendente.
        streamPausedByFocus = false
        if (loading) {
            // 2.15.2: pausar enquanto carrega cancela a
            // intenção (antes o toque era ignorado e a música
            // começava mesmo assim); apertar de novo renova.
            // 2.16.2: pausar na espera do retry cancela a espera
            // e deixa pausado retomável, sem travar carregando.
            playIntended = StreamQueueLogic
                .toggleIntendedWhileLoading(playIntended)
            if (!playIntended) cancelPendingStreamRetry()
            stateView.text = if (playIntended) {
                "Carregando…"
            } else {
                "Pausado"
            }
            updateControlStates()
            return
        }
        val p = player
        if (p == null || !prepared) {
            // Retoma da posição guardada (pausa no retry/falha),
            // com tentativas novas por ser toque explícito.
            playCurrent(resumeMs = streamResumeMs)
            return
        }
        try {
            if (playing) {
                p.pause()
                playing = false
                playIntended = false
                stateView.text = "Pausado"
            } else {
                try { PlayerManager.pause() } catch (ignored: Throwable) { }
                PlayerManager.requestAudioFocusForStream()
                val v = if (streamDucked) 0.25f else 1f
                try { p.setVolume(v, v) } catch (ignored: Throwable) { }
                p.start()
                playing = true
                playIntended = true
                stateView.text = "Tocando do YouTube • sem baixar"
            }
        } catch (ignored: Throwable) {
            playing = false
            releasePlayer(keepGeneration = true)
            stateView.text = "Não consegui tocar agora. Tente de novo."
        }
        updateControlStates()
    }

    private fun goNext(manual: Boolean) {
        val next = StreamQueueLogic.nextIndex(
            index, items.size, shuffle, repeat, manual
        )
        if (next < 0) {
            // 2.15.2: fim dos resultados para o som de verdade
            // — antes só mudava o estado e o áudio seguia
            // tocando com a tela mostrando pausado. Se ainda
            // está carregando, cancela a intenção para não
            // começar quando preparar.
            playIntended = false
            streamPausedByFocus = false
            cancelPendingStreamRetry()
            if (prepared) {
                try { player?.pause() } catch (ignored: Throwable) { }
            }
            stateView.text = "Fim dos resultados"
            playing = false
            updateControlStates()
            return
        }
        index = next
        playCurrent()
    }

    private fun goPrev() {
        // 2.15.1: volta de verdade em qualquer ponto da música.
        val prev = StreamQueueLogic.prevIndex(index, items.size)
        if (prev < 0) return
        index = prev
        playCurrent()
    }

    private fun downloadCurrent(isAudio: Boolean) {
        val item = current() ?: return
        val added = DownloadQueueManager.enqueue(
            this,
            listOf(
                PendingDownload(
                    videoId = item.videoId,
                    title = item.title,
                    isAudio = isAudio,
                    channelId = item.channelId,
                    channelName = item.channelName,
                    audioQuality = SolSettings.audioQuality(this),
                    videoQuality = SolSettings.videoQuality(this)
                )
            )
        )
        toast(
            when {
                added == 0 -> "Já está na fila de download"
                SolSettings.wifiOnly(this) ->
                    "Guardado na fila — baixa no Wi-Fi 📶"
                else -> "Baixando em segundo plano ☀️"
            }
        )
    }

    private fun loadCover(item: StreamQueueItem, gen: Int) {
        coverView.scaleType = ImageView.ScaleType.CENTER
        val pad = dp(72)
        coverView.setPadding(pad, pad, pad, pad)
        coverView.setImageResource(R.drawable.ic_music_note)
        coverView.setColorFilter(SolTheme.accent)
        netExecutor.execute {
            val bytes = try {
                YouTubeClient.downloadBytes(
                    "https://i.ytimg.com/vi/${item.videoId}/hqdefault.jpg"
                )
            } catch (ignored: Throwable) {
                null
            }
            if (bytes == null) return@execute
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: return@execute
            mainHandler.post {
                if (gen != generation || isFinishing || isDestroyed) {
                    return@post
                }
                coverView.clearColorFilter()
                coverView.setPadding(0, 0, 0, 0)
                coverView.scaleType = ImageView.ScaleType.CENTER_CROP
                coverView.setImageBitmap(
                    CoverProcessor.process(bitmap, SolTheme.appearance.coverFill)
                )
            }
        }
    }

    /**
     * Energia da batida no streaming: tenta o Visualizer na
     * sessão do próprio player, sem pedir permissão de
     * microfone; se o aparelho recusar, mede o envelope
     * decodificando o stream em segundo plano.
     */
    private fun setupBeatSource(p: MediaPlayer, gen: Int) {
        val view = beatView ?: return
        if (!SolTheme.appearance.beatVisualizer) return
        visualizerSource?.release()
        visualizerSource = null
        val item = current() ?: return
        val viz = try {
            VisualizerBeatSource(p.audioSessionId)
        } catch (ignored: Throwable) {
            null
        }
        if (viz != null && !viz.failed) {
            visualizerSource = viz
            view.source = viz
            return
        }
        viz?.release()
        val source = EnvelopeBeatSource(
            null
        ) {
            try {
                player?.currentPosition ?: 0
            } catch (ignored: Throwable) {
                0
            }
        }
        view.source = source
        if (streamUrl.isNotBlank()) {
            BeatEnvelopeStore.streamEnvelopeAsync(
                this, item.videoId, streamUrl, streamHeaders
            ) { envelope ->
                if (gen == generation) source.envelope = envelope
            }
        }
    }

    private fun releasePlayer(keepGeneration: Boolean = false) {
        if (!keepGeneration) generation++
        val p = player
        player = null
        visualizerSource?.release()
        visualizerSource = null
        beatView?.source = null
        if (p != null) PlayerManager.releaseEqualizer(p)
        prepared = false
        playing = false
        loading = false
        playIntended = false
        if (p != null) {
            try { p.setOnErrorListener(null) } catch (ignored: Throwable) { }
            try { p.setOnCompletionListener(null) } catch (ignored: Throwable) { }
            try { p.setOnPreparedListener(null) } catch (ignored: Throwable) { }
            try { p.stop() } catch (ignored: Throwable) { }
            try { p.release() } catch (ignored: Throwable) { }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
