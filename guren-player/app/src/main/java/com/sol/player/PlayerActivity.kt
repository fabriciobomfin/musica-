package com.sol.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import android.widget.EditText
import android.widget.ScrollView
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.text.InputType
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

class PlayerActivity : Activity() {

    private lateinit var coverView: ImageView
    private lateinit var titleView: TextView
    private lateinit var artistView: TextView
    private lateinit var albumView: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var currentTime: TextView
    private lateinit var totalTime: TextView
    private lateinit var playButton: ImageButton
    private lateinit var shuffleButton: ImageButton
    private lateinit var repeatButton: ImageButton
    private lateinit var favoriteButton: ImageButton
    private lateinit var playerRoot: View

    private var seeking = false
    /** Cópia da capa que está saindo durante o deslize de troca. */
    private var coverSlideGhost: View? = null
    private var forcedDirection: Int? = null
    private var shownIndex = -1
    private var dragging = false
    private var dragDx = 0f
    private val COVER_SLIDE_MS = 420L
    // 1.11.0 (52): estado do painel de letra.
    private var lyricsDialog: android.app.Dialog? = null
    private var lyricsScroll: ScrollView? = null
    private var lyricsContainer: LinearLayout? = null
    private var lyricsStatus: TextView? = null
    private var lyricsLines: List<LrcLine> = emptyList()
    private var lyricsLineViews: List<TextView> = emptyList()
    private var lyricsCurrentIndex = -2
    private var lyricsSongId = -1L
    private var lyricsRaw: String? = null
    // 1.11.0 (59): edição/exclusão aguardando consentimento.
    private var pendingEditRequest: SongEditor.EditRequest? = null
    private var pendingDeleteSong: Song? = null
    // 2.9.1: paleta da capa no imersivo (cores em volta da capa
    // seguem a capa). Clássico continua nas cores do tema.
    private var coverPalette: CoverPalette? = null
    private var displayedPalette: CoverPalette? = null
    private var paletteAnimator: android.animation.ValueAnimator? = null
    private var lyricsWideButton: Button? = null
    private var queueWideButton: Button? = null
    // Visual que reage à batida, abaixo da capa: FFT ao vivo
    // da sessão com espectro do arquivo de reserva.
    private var beatView: BeatBarsView? = null
    private var haloView: BeatBarsView? = null
    private var beatSource: EnvelopeBeatSource? = null
    private var beatLiveSource: LiveBeatSource? = null
    private var beatSongId: Long = -1L

    /** Destaque do player: paleta da capa no imersivo, tema no clássico. */
    private val playerAccent: Int
        get() = if (SolTheme.appearance.immersivePlayer) {
            displayedPalette?.accent ?: SolTheme.accent
        } else SolTheme.accent
    private lateinit var audioManager: AudioManager
    private lateinit var heartOverlay: ImageView
    private var volumeGestureAccum = 0f

    private val listener = object : PlayerManager.Listener {
        override fun onSongChanged(song: Song?) {
            runOnUiThread {
                showSong(song)
                // Letra aberta acompanha a troca de música (52).
                if (lyricsDialog?.isShowing == true && song != null &&
                    song.id != lyricsSongId
                ) {
                    loadLyrics(song, forceSearch = false)
                }
            }
        }
        override fun onPlayStateChanged(isPlaying: Boolean) {
            runOnUiThread {
                updatePlayButton()
                Anim.pop(playButton)
                if (!isPlaying) {
                    UpdateChecker.presentReady(
                        this@PlayerActivity, force = false
                    )
                }
            }
        }
        override fun onProgress(position: Int, duration: Int) {
            runOnUiThread {
                if (!seeking) {
                    seekBar.max = duration
                    // Progresso desliza em vez de pular (2.9.3).
                    if (Anim.enabled(this@PlayerActivity) &&
                        kotlin.math.abs(position - seekBar.progress) < 3000
                    ) {
                        seekBar.setProgress(position, true)
                    } else {
                        seekBar.progress = position
                    }
                }
                if (!seeking) {
                    currentTime.text =
                        MusicRepository.formatDuration(position.toLong())
                }
                totalTime.text = MusicRepository.formatDuration(duration.toLong())
                updateLyricsHighlight(position.toLong())
            }
        }
        override fun onQueueChanged() {
            // 2.14.0: aleatório/repetir mudados na fila repintam
            // os ícones do player na hora.
            runOnUiThread {
                updateShuffleButton()
                updateRepeatButton()
            }
        }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(AppearanceStore.wrapFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppThemeStore.repairDivergentDownloadColors(this)
        SolTheme.applySavedTheme(this)
        // Capa voando do cartão/mini player: janela
        // translúcida para a biblioteca ficar visível atrás
        // enquanto o fundo tingido do player surge.
        PlayerManager.init(this)
        // Android 14+: só a própria tela consegue desligar a
        // transição dela; pedir pela tela anterior não vale.
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        setContentView(R.layout.activity_player)
        DownloadLog.init(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        coverView = findViewById(R.id.coverView)
        titleView = findViewById(R.id.titleView)
        artistView = findViewById(R.id.artistView)
        albumView = findViewById(R.id.albumView)
        seekBar = findViewById(R.id.seekBar)
        currentTime = findViewById(R.id.currentTime)
        totalTime = findViewById(R.id.totalTime)
        playButton = findViewById(R.id.playButton)
        shuffleButton = findViewById(R.id.shuffleButton)
        repeatButton = findViewById(R.id.repeatButton)
        favoriteButton = findViewById(R.id.favoriteButton)
        playerRoot = findViewById(R.id.playerRoot)
        setupBeatView()
        SolTheme.clipCover(coverView, 28)
        makeCoverSquare()
        applyThemeColors()
        setupCoverGestures()

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) currentTime.text = MusicRepository.formatDuration(progress.toLong())
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                seeking = true
                // 2.14.0: arraste do progresso não vira rolagem.
                sb?.parent?.requestDisallowInterceptTouchEvent(true)
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                seeking = false
                PlayerManager.seekTo(sb?.progress ?: 0)
            }
        })

        playButton.setOnClickListener {
            haptic(playButton)
            if (PlayerManager.currentSong == null &&
                PlayerManager.queue.isEmpty()
            ) {
                Toast.makeText(
                    this, "Nenhuma música para tocar.",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Anim.press(playButton)
                PlayerManager.togglePlayPause()
            }
        }
        findViewById<ImageButton>(R.id.prevButton).setOnClickListener {
            haptic(it); Anim.press(it); PlayerManager.prev()
        }
        findViewById<ImageButton>(R.id.nextButton).setOnClickListener {
            haptic(it); Anim.press(it); PlayerManager.next()
        }
        shuffleButton.setOnClickListener {
            haptic(shuffleButton)
            Anim.pop(shuffleButton)
            val on = PlayerManager.toggleShuffle()
            updateShuffleButton()
            Toast.makeText(
                this,
                if (on) "Aleatório ligado" else "Aleatório desligado",
                Toast.LENGTH_SHORT
            ).show()
        }
        repeatButton.setOnClickListener {
            haptic(repeatButton)
            Anim.pop(repeatButton)
            PlayerManager.cycleRepeat()
            updateRepeatButton()
            Toast.makeText(
                this,
                when (PlayerManager.repeatMode) {
                    PlayerManager.REPEAT_ONE -> "Repetir esta música"
                    PlayerManager.REPEAT_ALL -> "Repetir tudo"
                    else -> "Repetir desligado"
                },
                Toast.LENGTH_SHORT
            ).show()
        }

        favoriteButton.setOnClickListener {
            val song = PlayerManager.currentSong ?: run {
                Toast.makeText(
                    this, "Nenhuma música tocando.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            val nowFav = FavoritesStore.toggle(this, song.id)
            Anim.pop(favoriteButton)
            updateFavoriteButton()
            Toast.makeText(
                this,
                if (nowFav) R.string.favorite_added else R.string.favorite_removed,
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<ImageButton>(R.id.playerBackButton)
            .setOnClickListener { closeWithAnimation() }
        findViewById<ImageButton>(R.id.queueButton).setOnClickListener { showQueueDialog() }
        // 2.13.0: engrenagem do player, como no Lark — folha de
        // configurações de reprodução sem sair da música.
        findViewById<ImageButton>(R.id.playerSettingsButton)
            .setOnClickListener { showPlayerSettings() }
        findViewById<ImageButton>(R.id.infoButton).setOnClickListener {
            val song = PlayerManager.currentSong
            if (song == null) {
                Toast.makeText(
                    this, "Nenhuma música tocando.", Toast.LENGTH_SHORT
                ).show()
            } else {
                showSongInfo(song)
            }
        }

        updateShuffleButton()
        updateRepeatButton()
        updateFavoriteButton()
        addLyricsAndInfoButtons()
        val preview = PlayerSheetMotion.takePreview()
        val sheet = createSheetMotion()
        sheetMotion = sheet
        opening = savedInstanceState == null
        showSong(PlayerManager.currentSong)
        // A capa tocada aparece já, enquanto a grande carrega.
        if (preview != null && coverView.drawable == null) {
            coverView.setImageBitmap(preview)
        }
        restoreIfProcessDied()
        updatePlayButton()
        // Mini player (54): caminho direto para a fila, só depois
        // de a gaveta chegar. 2.16.0: extra consumido — recriar a
        // tela não reabre a fila sozinha.
        val openQueue = intent?.getBooleanExtra(EXTRA_OPEN_QUEUE, false) == true
        intent?.removeExtra(EXTRA_OPEN_QUEUE)
        if (savedInstanceState == null) {
            sheet.enter {
                opening = false
                if (openQueue) showQueueDialog()
            }
        }
    }

    private var sheetMotion: PlayerSheetMotion? = null
    private var opening = false

    private fun createSheetMotion(): PlayerSheetMotion {
        val root = playerRoot as ViewGroup
        val content = findViewById<LinearLayout>(R.id.playerContent)
        val scroll = findViewById<View>(R.id.playerScroll)
        val header = root.getChildAt(0)
        val fading = ArrayList<View>()
        fading.add(header)
        fading.add(favoriteButton)
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            if (child.id != R.id.coverFrame) fading.add(child)
        }
        val sheet = PlayerSheetMotion(this, root, coverView, fading) {
            SolTheme.dp(this, playerCoverRadiusDp()).toFloat()
        }
        // Puxa pelo topo, pelo título ou por qualquer vão livre
        // (se a tela estiver rolando por fonte grande, rola).
        val notScrolling = {
            !scroll.canScrollVertically(1) && !scroll.canScrollVertically(-1)
        }
        sheet.attachDrag(header, { true }, ::closeWithAnimation)
        sheet.attachDrag(titleView, notScrolling, ::closeWithAnimation)
        sheet.attachDrag(content, notScrolling, ::closeWithAnimation)
        return sheet
    }

    private var closingWithAnimation = false

    /** Raio real da capa grande (quadrado x arredondado). */
    private fun playerCoverRadiusDp(): Int =
        if (SolTheme.appearance.cardStyle ==
            Appearance.CARD_SQUARE
        ) {
            6
        } else {
            28
        }

    /**
     * Voltar/fechar: a gaveta desce até o mini player.
     */
    private fun closeWithAnimation() {
        if (closingWithAnimation) return
        closingWithAnimation = true
        val sheet = sheetMotion
        if (sheet != null && Anim.enabled(this)) {
            sheet.exit { Anim.finishNoTransition(this) }
        } else {
            Anim.finishNoTransition(this)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        closeWithAnimation()
    }

    companion object {
        const val EXTRA_OPEN_QUEUE = "open_queue"
        private const val REQUEST_EDIT_CONSENT = 4201
        private const val REQUEST_DELETE_CONSENT = 4202
    }

    /**
     * Visual da batida: logo abaixo da capa, sem cobrir a
     * arte. Espectro de verdade (FFT da sessão ou espectro
     * medido do arquivo); sem microfone nem permissão nova.
     * Altura maior que a antiga fileira de pontinhos para os
     * cinco estilos respirarem.
     */
    private fun setupBeatView() {
        val content = findViewById<LinearLayout>(R.id.playerContent)
            ?: return
        val view = BeatBarsView(this, barCount = 24).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(this@PlayerActivity, 66)
            ).apply {
                topMargin = SolTheme.dp(this@PlayerActivity, 6)
                marginStart = SolTheme.dp(this@PlayerActivity, 4)
                marginEnd = SolTheme.dp(this@PlayerActivity, 4)
            }
            contentDescription = "Visual que reage à batida da música"
            playingProvider = { PlayerManager.isPlaying }
            onPulse = ::pulseCover
        }
        // Brilho atrás da capa: mora na moldura, por baixo dela.
        val frame = findViewById<FrameLayout>(R.id.coverFrame)
        frame.clipChildren = false
        content.clipChildren = false
        (content.parent as? ViewGroup)?.clipChildren = false
        (playerRoot as? ViewGroup)?.clipChildren = false
        val halo = BeatBarsView(this, barCount = 24).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            haloTarget = coverView
            playingProvider = { PlayerManager.isPlaying }
            onPulse = ::pulseCover
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        frame.addView(halo, 0)
        haloView = halo
        // Depois da moldura da capa (índice 0), antes do título.
        content.addView(view, 1)
        beatView = view
        showBeatViews()
    }

    private fun glowOn(): Boolean = SolTheme.appearance.beatVisualizer &&
        SolTheme.appearance.beatStyle == Appearance.BEAT_GLOW

    /** Brilho usa o halo; os outros estilos usam a faixa. */
    private fun showBeatViews() {
        val on = SolTheme.appearance.beatVisualizer
        val glow = SolTheme.appearance.beatStyle == Appearance.BEAT_GLOW
        beatView?.visibility = if (on && !glow) View.VISIBLE else View.GONE
        haloView?.visibility = if (on && glow) View.VISIBLE else View.GONE
        // A luz em volta da capa precisa de respiro em cima.
        (coverView.parent as? View)?.let { frame ->
            val params = frame.layoutParams as LinearLayout.LayoutParams
            val top = if (glowOn()) SolTheme.dp(this, 24) else 0
            if (params.topMargin != top) {
                params.topMargin = top
                params.bottomMargin = top
                frame.layoutParams = params
            }
        }
        // O anel precisa de mais altura para aparecer bem.
        beatView?.let { view ->
            val wanted = SolTheme.dp(
                this,
                if (SolTheme.appearance.beatStyle == Appearance.BEAT_RING) 92
                else 66
            )
            if (view.layoutParams.height != wanted) {
                view.layoutParams.height = wanted
                view.requestLayout()
            }
        }
        pulseCover(0f)
    }

    private var waveEnvelope: FloatArray? = null

    private fun waveform() = WaveformProgress(
        playerAccent, resources.displayMetrics.density
    ).also { it.envelope = waveEnvelope }

    private fun applyWaveform() {
        val level = seekBar.progressDrawable?.level ?: 0
        seekBar.progressDrawable = waveform()
        seekBar.progressDrawable.level = level
    }

    private fun setWaveform(data: FloatArray?) {
        waveEnvelope = data?.let { BeatData.envelopeOf(it) }
        (seekBar.progressDrawable as? WaveformProgress)?.envelope =
            waveEnvelope
    }

    /** A capa dá um leve salto junto com o grave. */
    private fun pulseCover(kick: Float) {
        val frame = coverView.parent as? View ?: return
        frame.scaleX = 1f + 0.025f * kick
        frame.scaleY = frame.scaleX
        playButton.scaleX = 1f + 0.07f * kick
        playButton.scaleY = playButton.scaleX
    }

    private fun setBeatRunning(run: Boolean) {
        beatView?.setRunning(run)
        haloView?.setRunning(run)
        if (!run) pulseCover(0f)
    }

    private fun updateBeatSource(song: Song?) {
        val view = beatView ?: return
        if (song == null) {
            beatSongId = -1L
            beatSource = null
            beatLiveSource?.release()
            beatLiveSource = null
            view.source = null
            haloView?.source = null
            return
        }
        if (beatSongId == song.id && beatSource != null) return
        beatSongId = song.id
        val source = EnvelopeBeatSource(
            BeatEnvelopeStore.cached(this, song)
        ) {
            // Um tiquinho adiantado compensa o desenho na tela.
            PlayerManager.currentPosition() +
                if (PlayerManager.isPlaying) 40 else 0
        }
        beatSource = source
        // FFT ao vivo da sessão do próprio player (acompanha a
        // troca de sessão a cada faixa); se o aparelho recusar,
        // a reserva é o espectro medido do arquivo.
        beatLiveSource?.release()
        val live = LiveBeatSource(
            { PlayerManager.audioSessionId() }, source
        )
        beatLiveSource = live
        view.source = live
        haloView?.source = live
        setWaveform(source.envelope)
        if (!BeatData.isPacked(source.envelope)) {
            BeatEnvelopeStore.envelopeAsync(this, song) { envelope ->
                if (beatSongId == song.id && envelope != null) {
                    source.envelope = envelope
                    setWaveform(envelope)
                }
            }
        }
        // A próxima da fila já fica medida antes de tocar.
        PlayerManager.queue.getOrNull(PlayerManager.currentIndex + 1)?.let {
            BeatEnvelopeStore.envelopeAsync(this, it) { }
        }
    }

    /** Recolore os elementos XML âmbar com a cor do tema (1.6.0). */
    private fun applyThemeColors() {
        // 2.12.0: foto de fundo no player Clássico (cheia);
        // no Imersivo quem manda é o degradê da paleta, com a
        // foto sussurrando por baixo (applyCoverGlow).
        playerRoot.background = SolTheme.screenBackground()
        titleView.setTextColor(SolTheme.textPrimary)
        artistView.setTextColor(SolTheme.textSecondary)
        albumView.setTextColor(SolTheme.textHint)
        // Moldura em degradê do tema ao redor da capa, como na
        // ilustração: camada externa degradê + capa recuada 2dp.
        val frame = findViewById<FrameLayout>(R.id.coverFrame)
        frame.setPadding(0, 0, 0, 0)
        // 2.13.0: sem contorno colorido ao redor da capa (o fio
        // vermelho dos vídeos dele) — só sombra suave, capa
        // ponta a ponta como no Lark.
        // Sem moldura: em tela baixa ela sobrava dos lados da capa
        // como um retângulo mais claro.
        frame.background = null
        frame.elevation = 0f
        favoriteButton.background = NeoUi.circle(this, false)
        favoriteButton.elevation = SolTheme.dp(this, 10).toFloat()
        findViewById<ImageButton>(R.id.infoButton).apply {
            background = NeoUi.circle(this@PlayerActivity, false)
            setColorFilter(SolTheme.textPrimary)
        }
        findViewById<ImageButton>(R.id.playerSettingsButton).apply {
            background = NeoUi.circle(this@PlayerActivity, false)
            setColorFilter(SolTheme.textPrimary)
        }
        findViewById<ImageButton>(R.id.queueButton).apply {
            background = NeoUi.circle(this@PlayerActivity, false)
            setColorFilter(SolTheme.textPrimary)
        }
        playButton.background = NeoUi.circle(this, true, playerAccent)
        playButton.setColorFilter(0xFFFFFFFF.toInt())
        playButton.elevation = SolTheme.dp(this, 16).toFloat()
        applyWaveform()
        seekBar.thumb = NeoUi.thumb(this, playerAccent)
        // Sem isso o Android recorta a trilha num quadrado em volta da bolinha.
        seekBar.splitTrack = false
    }

    /**
     * Gestos na capa (1.6.0): deslizar p/ esquerda = próxima, direita =
     * anterior; dois toques = favoritar com coração animado; deslizar
     * vertical = volume. Só na área da capa, sem brigar com seekbar.
     */
    /**
     * Capa sempre quadrada (1.9.1): o contêiner ocupava a altura que
     * sobrava e o formato redondo virava oval (print do Fabricio).
     * Lado = menor entre largura e altura disponíveis, centralizada —
     * redondo vira círculo de verdade em qualquer formato.
     */
    /**
     * Capa quadrada que CABE na tela (2.13.0, vídeos do
     * Fabricio): o lado é o menor entre a largura e a altura
     * que sobra depois de título, controles e Letra/Fila
     * (2.13.1: sem barra nem "A seguir") — o player inteiro fica
     * visível sem rolar, então a capa nunca vira faixa cortada
     * no topo. Em tela baixa/deitado, piso de 200dp e a tela
     * rola como reserva.
     */
    private fun makeCoverSquare() {
        val frame = coverView.parent as? android.view.View ?: return
        val scroll = findViewById<ScrollView>(R.id.playerScroll)
        val content = findViewById<LinearLayout>(R.id.playerContent)
        fun fit() {
            val width = frame.width
            if (width <= 0) return
            val available = scroll?.height ?: 0
            val others = if (content != null && available > 0) {
                content.height - frame.height
            } else {
                0
            }
            val byHeight = if (available > 0 && others > 0) {
                available - others
            } else {
                width
            }
            // Com o Brilho a capa encolhe um pouco: a luz precisa caber
            // dos lados sem bater na borda da tela.
            val room = if (glowOn()) SolTheme.dp(this, 48) else 0
            val side = minOf(width - room, SolTheme.dp(this, 540), byHeight)
                .coerceAtLeast(SolTheme.dp(this, 200))
            val params = coverView.layoutParams
                as? FrameLayout.LayoutParams ?: return
            if (params.width != side || params.height != side) {
                params.width = side
                params.height = side
                params.gravity = Gravity.CENTER
                coverView.layoutParams = params
            }
            // O coração fica sobre o canto da capa, não solto ao lado.
            val heart = favoriteButton.layoutParams as? FrameLayout.LayoutParams
            val end = (width - side) / 2 + SolTheme.dp(this, 14)
            if (heart != null && heart.marginEnd != end) {
                heart.marginEnd = end
                favoriteButton.layoutParams = heart
            }
            val frameParams = frame.layoutParams
            if (frameParams != null && frameParams.height != side) {
                frameParams.height = side
                frame.layoutParams = frameParams
            }
        }
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            fit()
        }
        scroll?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            fit()
        }
    }

    /** Resposta tátil leve nos controles principais (2.13.0). */
    private fun haptic(view: View) {
        try {
            view.performHapticFeedback(
                android.view.HapticFeedbackConstants.VIRTUAL_KEY
            )
        } catch (ignored: Exception) { }
    }

    private fun setupCoverGestures() {
        val parent = coverView.parent as? FrameLayout
        heartOverlay = ImageView(this).apply {
            setImageResource(R.drawable.ic_heart_filled)
            setColorFilter(playerAccent)
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                SolTheme.dp(this@PlayerActivity, 110),
                SolTheme.dp(this@PlayerActivity, 110),
                Gravity.CENTER
            )
        }
        parent?.addView(heartOverlay)

        val detector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val song = PlayerManager.currentSong ?: return true
                    val nowFav = FavoritesStore.toggle(this@PlayerActivity, song.id)
                    updateFavoriteButton()
                    animateHeart(nowFav)
                    Toast.makeText(
                        this@PlayerActivity,
                        if (nowFav) R.string.favorite_added
                        else R.string.favorite_removed,
                        Toast.LENGTH_SHORT
                    ).show()
                    return true
                }

                override fun onSingleTapUp(e: MotionEvent): Boolean = false

                override fun onFling(
                    e1: MotionEvent?, e2: MotionEvent,
                    velocityX: Float, velocityY: Float
                ): Boolean {
                    if (e1 == null) return false
                    val dx = e2.x - e1.x
                    val dy = e2.y - e1.y
                    val minDistance = SolTheme.dp(this@PlayerActivity, 60)
                    // 2.14.0: arraste longo e lento também troca.
                    if (abs(dx) > abs(dy) && abs(dx) > minDistance &&
                        (abs(velocityX) > 250 ||
                            abs(dx) > SolTheme.dp(
                                this@PlayerActivity, 90
                            ))
                    ) {
                        changeSongByGesture(dx < 0)
                        dragging = false
                        return true
                    }
                    return false
                }

                override fun onScroll(
                    e1: MotionEvent?, e2: MotionEvent,
                    distanceX: Float, distanceY: Float
                ): Boolean {
                    // Horizontal: a capa acompanha o dedo.
                    if (e1 != null && (dragging ||
                            (volumeGestureAccum == 0f &&
                                abs(distanceX) > abs(distanceY)))
                    ) {
                        dragging = true
                        dragDx = e2.rawX - e1.rawX
                        dragCover(dragDx)
                        return true
                    }
                    // Vertical dominante = volume (para cima aumenta).
                    if (abs(distanceY) > abs(distanceX) * 1.4f) {
                        volumeGestureAccum += distanceY
                        val stepPx = SolTheme.dp(this@PlayerActivity, 28).toFloat()
                        val maxVol = audioManager.getStreamMaxVolume(
                            AudioManager.STREAM_MUSIC
                        )
                        while (abs(volumeGestureAccum) >= stepPx) {
                            val delta = if (volumeGestureAccum > 0) 1 else -1
                            val current = audioManager.getStreamVolume(
                                AudioManager.STREAM_MUSIC
                            )
                            val next = (current + delta).coerceIn(0, maxVol)
                            audioManager.setStreamVolume(
                                AudioManager.STREAM_MUSIC, next,
                                AudioManager.FLAG_SHOW_UI
                            )
                            volumeGestureAccum -= stepPx * delta
                        }
                        return true
                    }
                    return false
                }
            }
        )
        coverView.isClickable = true
        heartOverlay.isClickable = false
        coverView.setOnTouchListener { view, event ->
            // 2.14.0: gesto na capa não é roubado pela rolagem
            // da tela (volume vertical funcionava mal); resto
            // do volume zera a cada gesto.
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    volumeGestureAccum = 0f
                    view.parent
                        ?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    volumeGestureAccum = 0f
                    view.parent
                        ?.requestDisallowInterceptTouchEvent(false)
                }
            }
            val handled = detector.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                // O "fling" já trocou; senão decide pela distância.
                if (dragging && !handled) releaseCover(dragDx)
                dragging = false
            }
            true
        }
    }

    private fun animateHeart(favorited: Boolean) {
        if (!Anim.enabled(this)) return
        heartOverlay.setColorFilter(
            if (favorited) playerAccent else SolTheme.textSecondary
        )
        heartOverlay.alpha = 0f
        heartOverlay.scaleX = 0.6f
        heartOverlay.scaleY = 0.6f
        heartOverlay.animate()
            .alpha(1f).scaleX(1.15f).scaleY(1.15f).setDuration(180)
            .withEndAction {
                heartOverlay.animate()
                    .alpha(0f).scaleX(1.35f).scaleY(1.35f)
                    .setDuration(320).start()
            }.start()
    }

    /**
     * Troca de música: a capa atual sai para um lado e a nova entra
     * pelo outro; título e artista acompanham. [direction] -1 é
     * "próxima" (sai para a esquerda) e 1 é "anterior".
     */
    private fun slideToNewSong(direction: Int) {
        val frame = coverView.parent as? FrameLayout ?: return
        val width = coverView.width.toFloat()
        if (width <= 0f) return
        coverSlideGhost?.let { frame.removeView(it) }
        coverView.animate().cancel()
        val startX = coverView.translationX
        val startRotation = coverView.rotation

        // A capa que sai é uma cópia; a real volta pelo lado oposto.
        val lp = coverView.layoutParams as FrameLayout.LayoutParams
        val ghost = ImageView(this).apply {
            scaleType = coverView.scaleType
            setImageDrawable(coverView.drawable)
            setBackgroundColor(SolTheme.surface2)
            layoutParams = FrameLayout.LayoutParams(
                coverView.width, coverView.height, lp.gravity
            )
            translationX = startX
            rotation = startRotation
            elevation = coverView.elevation
        }
        SolTheme.clipCover(ghost, 28)
        frame.addView(ghost, frame.indexOfChild(coverView))
        coverSlideGhost = ghost
        ghost.animate()
            .translationX(direction * width * 1.15f)
            .rotation(direction * 8f)
            .scaleX(0.82f).scaleY(0.82f)
            .alpha(0f)
            .setDuration(COVER_SLIDE_MS)
            .setInterpolator(Anim.standardInterpolator)
            .withEndAction {
                if (coverSlideGhost === ghost) {
                    frame.removeView(ghost)
                    coverSlideGhost = null
                }
            }.start()

        coverView.translationX = -direction * width * 1.05f
        coverView.rotation = -direction * 8f
        coverView.scaleX = 0.82f
        coverView.scaleY = 0.82f
        coverView.alpha = 0.4f
        coverView.animate()
            .translationX(0f).rotation(0f)
            .scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(COVER_SLIDE_MS)
            .setInterpolator(Anim.emphasizedInterpolator)
            .start()

        val shift = SolTheme.dp(this, 48).toFloat()
        listOf(titleView, artistView, albumView).forEachIndexed { i, text ->
            text.animate().cancel()
            text.translationX = -direction * shift
            text.alpha = 0f
            text.animate().translationX(0f).alpha(1f)
                .setStartDelay(60L + i * 45L)
                .setDuration(300L)
                .setInterpolator(Anim.emphasizedInterpolator)
                .start()
        }
    }

    /** Direção pela posição na fila (vale para botão, notificação e fone). */
    private fun directionForChange(): Int {
        forcedDirection?.let { forcedDirection = null; return it }
        val last = PlayerManager.queue.lastIndex
        val now = PlayerManager.currentIndex
        val before = shownIndex
        return when {
            before == 0 && now == last && last > 1 -> 1
            before == last && now == 0 && last > 1 -> -1
            now < before -> 1
            else -> -1
        }
    }

    /** Deixa as capas vizinhas prontas, para o deslize não entrar cinza. */
    private fun preloadNeighborCovers() {
        val queue = PlayerManager.queue
        val index = PlayerManager.currentIndex
        listOf(index + 1, index - 1)
            .mapNotNull { queue.getOrNull(it) }
            .forEach { AlbumArtLoader.loadAsync(this, it, 800) { } }
    }

    /** A capa segue o dedo; soltar longe troca, soltar perto volta. */
    private fun dragCover(dx: Float) {
        val width = coverView.width.toFloat()
        if (width <= 0f) return
        coverView.translationX = dx
        coverView.rotation = dx / width * 7f
        coverView.alpha = 1f - (abs(dx) / width * 0.35f).coerceAtMost(0.35f)
    }

    private fun releaseCover(dx: Float) {
        if (abs(dx) > coverView.width * 0.28f) {
            changeSongByGesture(dx < 0)
        } else {
            settleCover()
        }
    }

    private fun changeSongByGesture(next: Boolean) {
        forcedDirection = if (next) -1 else 1
        if (next) PlayerManager.next() else PlayerManager.prev()
        // Se a música não mudou (fim da fila), a capa volta.
        coverView.post { if (coverSlideGhost == null) settleCover() }
    }

    private fun settleCover() {
        forcedDirection = null
        coverView.animate()
            .translationX(0f).rotation(0f).alpha(1f)
            .setDuration(320L)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.4f))
            .start()
    }

    /** Classificação pura do gesto horizontal (testável via GestureMath). */
    private fun updateFavoriteButton() {
        val song = PlayerManager.currentSong
        val fav = song != null && FavoritesStore.isFavorite(this, song.id)
        favoriteButton.setImageResource(
            if (fav) R.drawable.ic_heart_filled else R.drawable.ic_heart
        )
        favoriteButton.setColorFilter(
            if (fav) playerAccent else SolTheme.textSecondary
        )
    }

    private fun showSleepTimerDialog() {
        val labels = listOf(
            getString(R.string.sleep_off), "15 min", "30 min",
            "45 min", "60 min"
        )
        val values = intArrayOf(0, 15, 30, 45, 60)
        val current = if (!PlayerManager.sleepTimerActive) 0
            else PlayerManager.sleepTimerRemainingMinutes()
        val checked = SongSheetOps.sleepCheckedIndex(
            values, PlayerManager.sleepTimerActive, current
        )
        HelpUi.choiceDialog(
            this, getString(R.string.sleep_timer), "timer_sono",
            labels, checked
        ) { which ->
            val minutes = values[which]
            PlayerManager.setSleepTimer(minutes)
            Toast.makeText(
                this,
                if (minutes == 0) getString(R.string.sleep_off_toast)
                else getString(R.string.sleep_set, minutes),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun updateShuffleButton() {
        val on = PlayerManager.shuffle
        shuffleButton.alpha = if (on) 1.0f else 0.7f
        shuffleButton.setColorFilter(
            if (on) playerAccent else SolTheme.textSecondary
        )
        shuffleButton.contentDescription =
            if (on) "Aleatório ligado" else "Aleatório desligado"
    }

    private fun updateRepeatButton() {
        val mode = PlayerManager.repeatMode
        repeatButton.setImageResource(
            if (mode == PlayerManager.REPEAT_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat
        )
        repeatButton.alpha = if (mode == PlayerManager.REPEAT_OFF) 0.7f else 1.0f
        repeatButton.setColorFilter(
            if (mode == PlayerManager.REPEAT_OFF) SolTheme.textSecondary
            else playerAccent
        )
        repeatButton.contentDescription = when (mode) {
            PlayerManager.REPEAT_ONE -> "Repetir esta música"
            PlayerManager.REPEAT_ALL -> "Repetir tudo"
            else -> "Repetir desligado"
        }
    }

    override fun onResume() {
        super.onResume()
        // 2.3.0: atualização pronta só aparece com a música
        // pausada; tocando, fica no sino sem interromper.
        UpdateChecker.setForeground(this)
        UpdateChecker.presentReady(this, force = false)
        PlayerManager.addListener(listener)
        showSong(PlayerManager.currentSong)
        setBeatRunning(true)
        updateFavoriteButton()
        // 2.14.0: estado mudado fora da tela (notificação,
        // widget, fila) aparece ao voltar.
        updatePlayButton()
        updateShuffleButton()
        updateRepeatButton()
        // 2.16.0: progresso sincronizado ao voltar (pausado não
        // recebe tick; posição pode ter mudado pelo fone).
        if (!seeking) {
            val dur = PlayerManager.duration()
            val pos = PlayerManager.currentPosition()
            if (dur > 0) {
                seekBar.max = dur
                seekBar.progress = pos.coerceIn(0, dur)
                currentTime.text =
                    MusicRepository.formatDuration(pos.toLong())
                totalTime.text =
                    MusicRepository.formatDuration(dur.toLong())
            }
        }
    }

    private var restoringAfterDeath = false

    /**
     * 2.16.0: processo morreu com o player no topo (ou toque na
     * notificação): restaura fila/posição salvas, pausado, em vez
     * de abrir "Nenhuma música" quebrado. Nunca toca sozinho.
     */
    private fun restoreIfProcessDied() {
        if (restoringAfterDeath) return
        if (PlayerManager.currentSong != null ||
            PlayerManager.queue.isNotEmpty()
        ) {
            return
        }
        restoringAfterDeath = true
        titleView.text = "Carregando…"
        Thread {
            val songs = try {
                MusicRepository.loadSongs(this)
            } catch (ignored: Throwable) {
                emptyList()
            }
            runOnUiThread {
                restoringAfterDeath = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                PlayerManager.restorePlaybackState(songs)
                showSong(PlayerManager.currentSong)
                updatePlayButton()
                updateShuffleButton()
                updateRepeatButton()
                updateFavoriteButton()
            }
        }.start()
    }

    override fun onPause() {
        UpdateChecker.clearForeground(this)
        setBeatRunning(false)
        super.onPause()
        PlayerManager.removeListener(listener)
    }

    override fun onDestroy() {
        sheetMotion?.cancel()
        // 2.13.1: nenhuma folha/diálogo sobrevive à tela —
        // callback tardio sobre activity morta derrubava o app.
        LarkSheet.dismissAll()
        try {
            lyricsDialog?.dismiss()
        } catch (ignored: Exception) {
        }
        setBeatRunning(false)
        beatLiveSource?.release()
        beatLiveSource = null
        super.onDestroy()
    }

    private fun showSong(song: Song?) {
        updateBeatSource(song)
        if (song == null) {
            // 2.11.0: sem musica nao mostra capa/tempo/letra da
            // anterior como se fosse a atual.
            titleView.text = "Nenhuma música"
            artistView.text = ""
            albumView.text = ""
            albumView.visibility = android.view.View.GONE
            totalTime.text = "0:00"
            currentTime.text = "0:00"
            coverView.tag = null
            coverView.setImageResource(R.drawable.ic_music_note)
            return
        }
        titleView.text = song.title
        artistView.text = song.artist
        // 2.7.0: álbum igual ao artista não repete a linha.
        albumView.text = if (
            song.album.trim().equals(song.artist.trim(), true)
        ) "" else song.album
        albumView.visibility = if (albumView.text.isEmpty()) {
            android.view.View.GONE
        } else {
            android.view.View.VISIBLE
        }
        totalTime.text = MusicRepository.formatDuration(song.duration)
        updateFavoriteButton()
        if (coverView.tag == song.id && titleView.text == song.title) {
            updateFavoriteButton()
            return
        }
        if (coverView.tag != null && coverView.tag != song.id &&
            Anim.enabled(this) && !opening
        ) {
            slideToNewSong(directionForChange())
        }
        shownIndex = PlayerManager.currentIndex
        coverView.tag = song.id
        preloadNeighborCovers()
        // Durante a subida quem manda na capa é a gaveta.
        if (!opening && coverSlideGhost == null) {
            Anim.coverSwap(coverView)
        }
        coverView.scaleType = ImageView.ScaleType.CENTER_CROP
        coverView.setPadding(0, 0, 0, 0)
        coverView.imageTintList = null
        coverView.clearColorFilter()
        // 2.6.2: neutro enquanto carrega; arte de exemplo só
        // se a música realmente não tiver capa.
        coverView.setImageBitmap(null)
        coverView.setBackgroundColor(SolTheme.surface2)
        // 2.9.1: troca de música volta às cores do tema até a
        // paleta da capa nova chegar (sem cor da música anterior).
        coverPalette = null
        displayedPalette = null
        paletteAnimator?.cancel()
        applyPaletteColors()
        applyCoverGlow(null)
        AlbumArtLoader.loadAsync(this, song, 800) { bmp ->
            if (coverView.tag != song.id) return@loadAsync
            when (coverDisplayState(true, bmp != null)) {
                CoverDisplayState.COVER -> {
                    SolTheme.applyCoverBitmap(coverView, bmp!!)
                    applyCoverGlow(bmp)
                    extractPalette(song, bmp)
                }
                CoverDisplayState.NO_COVER -> {
                    val art = AppearanceUi.previewCoverBitmap(
                        (song.id % 6).toInt().let {
                            if (it < 0) it + 6 else it
                        },
                        Appearance.FILL_CROP
                    )
                    coverView.setImageBitmap(art)
                    // Sem capa, o imersivo usa a arte gerada de
                    // fundo também (diferença continua visível).
                    applyCoverGlow(art)
                    // Sem capa de verdade: Cor musical volta
                    // à cor escolhida dele.
                    SolTheme.applyMusicalPalette(null)
                    extractPalette(song, art, feedMusical = false)
                }
                CoverDisplayState.LOADING -> Unit
            }
        }
    }


    /**
     * Fundo do player. 2.9.3: imersivo é só degradê suave da
     * paleta da capa (como o mini player) — a capa esticada/
     * desfocada de fundo saiu, ficava "pincelado feio". A capa
     * nítida fica no cartão por cima. Clássico: fundo do tema.
     */
    private fun applyCoverGlow(bitmap: Bitmap?) {
        if (!SolTheme.appearance.immersivePlayer) {
            playerRoot.background = SolTheme.screenBackground()
            return
        }
        val palette = displayedPalette
            ?: CoverPaletteOps.fromPixels(
                intArrayOf(SolTheme.accent)
            )
        val baseGradient = if (palette != null) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                CoverPaletteOps.gradientColors(palette)
            )
        } else {
            NeoUi.background()
        }
        // 2.12.0: no Imersivo a paleta da capa continua
        // mandando; a foto de fundo aparece só sussurrando
        // por baixo do degradê (força reduzida), sem poluir
        // nem cobrir a capa.
        val gradient = SolTheme.withWallpaper(
            baseGradient,
            veilColor = palette?.dark ?: SolTheme.bg,
            strength = 0.35f
        )
        val previous = playerRoot.background
        if (previous != null && Anim.enabled(this) &&
            previous !== gradient
        ) {
            val cross =
                android.graphics.drawable.TransitionDrawable(
                    arrayOf(previous, gradient)
                )
            cross.isCrossFadeEnabled = true
            playerRoot.background = cross
            cross.startTransition(320)
        } else {
            playerRoot.background = gradient
        }
    }

    /**
     * Paleta da capa (2.9.1): extrai fora da UI, com cache por
     * música, e aplica com transição suave se Animações estiver
     * ligado. Só o imersivo usa; clássico fica no tema.
     */
    private fun extractPalette(
        song: Song, bitmap: Bitmap, feedMusical: Boolean = true
    ) {
        // Imersivo usa a paleta; Cor musical também, mesmo no
        // Clássico (2.9.3).
        if (!SolTheme.appearance.immersivePlayer &&
            SolTheme.appearance.colorMode != Appearance.COLOR_MUSICAL
        ) {
            return
        }
        val key = "palette:${song.id}:${song.sizeBytes}:${song.dateModified}"
        CoverPaletteLoader.extractAsync(key, bitmap) { palette ->
            if (coverView.tag != song.id || palette == null) {
                return@extractAsync
            }
            coverPalette = palette
            if (feedMusical) SolTheme.applyMusicalPalette(palette)
            val from = displayedPalette
            paletteAnimator?.cancel()
            if (from == null || !Anim.enabled(this)) {
                displayedPalette = palette
                applyPaletteColors()
                // Refaz o fundo já com o véu na cor da paleta.
                applyCoverGlow(bitmap)
                return@extractAsync
            }
            paletteAnimator = android.animation.ValueAnimator
                .ofFloat(0f, 1f).apply {
                    duration = 320
                    addUpdateListener { anim ->
                        val f = anim.animatedValue as Float
                        displayedPalette =
                            CoverPaletteOps.blend(from, palette, f)
                        applyPaletteColors()
                        // Fundo em degradê transiciona junto,
                        // foto sussurrando por baixo (2.12.0).
                        playerRoot.background = SolTheme.withWallpaper(
                            GradientDrawable(
                                GradientDrawable.Orientation.TOP_BOTTOM,
                                CoverPaletteOps.gradientColors(
                                    displayedPalette!!
                                )
                            ),
                            veilColor = displayedPalette!!.dark,
                            strength = 0.35f
                        )
                    }
                    start()
                }
            applyCoverGlow(bitmap)
        }
    }

    /**
     * Recolore moldura, play, progresso, Letra/Fila, trecho da
     * letra e destaques com a paleta exibida (ou o tema, sem
     * paleta/clássico). Texto continua claro sobre fundo escuro
     * derivado da capa — contraste garantido na extração.
     */
    private fun applyPaletteColors() {
        applyThemeColors()
        val immersive = SolTheme.appearance.immersivePlayer
        val pal = if (immersive) displayedPalette else null
        lyricsWideButton?.let {
            NeoUi.styleAction(it, true, playerAccent)
        }
        queueWideButton?.let {
            NeoUi.styleAction(
                it, false, playerAccent,
                pal?.surface ?: SolTheme.surface2
            )
        }
        shuffleButton.setColorFilter(
            if (PlayerManager.shuffle) playerAccent
            else SolTheme.textSecondary
        )
        beatView?.let { view ->
            view.accent = playerAccent
            view.accentSoft = pal?.accent ?: SolTheme.accentSoft
            view.invalidate()
        }
        haloView?.accent = playerAccent
        showBeatViews()
        updateRepeatButton()
        updateFavoriteButton()
    }

    private fun showEqualizerDialog() {
        // 2.12.0: tela do equalizador estilo Lark.
        EqualizerUi.show(this) { }
    }

    private fun showCrossfadeDialog() {
        val options = SolSettings.CROSSFADE_OPTIONS
        val labels = options.map {
            if (it == 0) "Desligado" else "$it segundos"
        }
        val checked = options.indexOf(PlayerManager.crossfadeSeconds)
            .coerceAtLeast(0)
        HelpUi.choiceDialog(
            this, "Crossfade", "crossfade", labels, checked
        ) { which ->
            PlayerManager.setCrossfadeSeconds(this, options[which])
            Toast.makeText(
                this,
                if (options[which] == 0) "Crossfade desligado"
                else "Crossfade de ${options[which]}s ligado ☀️",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /** Fila: atual destacada, próximas tocáveis para pular, ✕ remove. */
    private fun showQueueDialog() {
        // 2.12.0: fila com o desenho do Lark Player.
        QueueUi.show(this, playerAccent) { afterSave ->
            showSaveQueueDialog(afterSave)
        }
    }

    /** 54: salva a ordem atual da fila como playlist (nome à escolha). */
    private fun showSaveQueueDialog(afterSave: () -> Unit) {
        val queue = PlayerManager.queue
        if (queue.isEmpty()) {
            Toast.makeText(this, "A fila está vazia.", Toast.LENGTH_SHORT)
                .show()
            return
        }
        val input = SolTheme.input(this, "Nome da playlist").apply {
            val stamp = java.text.SimpleDateFormat(
                "dd/MM 'às' HH:mm", java.util.Locale("pt", "BR")
            ).format(java.util.Date())
            setText("Fila de $stamp")
            setSelection(text.length)
        }
        val shuffleNote = if (PlayerManager.shuffle) {
            "\n\nO aleatório está ligado: a playlist guarda a " +
                "ordem embaralhada que está na fila agora."
        } else ""
        LarkSheet.form(
            this, "Salvar fila como playlist",
            "${queue.size} música(s), na ordem da fila.$shuffleNote",
            input, "Salvar"
        ) {
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@form
                val ids = queue.map { it.id }
                if (name in PlaylistStore.listNames(this)) {
                    LarkSheet.confirmDanger(
                        this, "Já existe \"$name\"",
                        "Substituir o conteúdo dessa playlist " +
                            "pela fila atual?",
                        "Substituir"
                    ) {
                            PlaylistStore.setSongs(this, name, ids)
                            Toast.makeText(
                                this, "Playlist \"$name\" atualizada ☀️",
                                Toast.LENGTH_SHORT
                            ).show()
                            afterSave()
                    }
                } else {
                    PlaylistStore.setSongs(this, name, ids)
                    Toast.makeText(
                        this, "Playlist \"$name\" criada ☀️",
                        Toast.LENGTH_SHORT
                    ).show()
                    afterSave()
                }
        }
    }

    // ---------- 52) Letra + fila no player (2.3.0) ----------
    /**
     * Letra e Fila em botões largos lado a lado, trecho da letra
     * em cache e "A seguir" com as próximas músicas e Ver fila,
     * como na ilustração. A ficha fica no botão ao lado do título.
     */
    private fun addLyricsAndInfoButtons() {
        val row = findViewById<LinearLayout>(R.id.lyricsQueueRow)
            ?: return
        row.removeAllViews()
        fun wideButton(
            label: String, primary: Boolean, action: () -> Unit
        ): Button =
            SolTheme.secondaryButton(this, label, false, action).apply {
                textSize = 14.5f
                minHeight = SolTheme.dp(this@PlayerActivity, 52)
                NeoUi.styleAction(this, primary, playerAccent)
            }
        lyricsWideButton = wideButton("♪  Letra", true) {
            showLyricsDialog()
        }
        queueWideButton = wideButton("≣  Fila", false) {
            showQueueDialog()
        }
        row.addView(
            lyricsWideButton,
            LinearLayout.LayoutParams(
                0, SolTheme.dp(this, 52), 1f
            ).apply { marginEnd = SolTheme.dp(this@PlayerActivity, 10) }
        )
        row.addView(
            queueWideButton,
            LinearLayout.LayoutParams(
                0, SolTheme.dp(this, 52), 1f
            )
        )
    }

    private fun showLyricsDialog() {
        val song = PlayerManager.currentSong
        if (song == null) {
            Toast.makeText(this, "Nenhuma música tocando.", Toast.LENGTH_SHORT)
                .show()
            return
        }
        // 2.13.0: letra em folha inferior Lark.
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        container.addView(SolTheme.body(this, song.title, 16f, true))
        val status = SolTheme.caption(this, "", 12.5f).apply {
            setLineSpacing(0f, 1.3f)
        }
        lyricsStatus = status
        container.addView(status)
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(this@PlayerActivity, 380)
            ).apply { topMargin = SolTheme.dp(this@PlayerActivity, 8) }
        }
        val lyricsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(lyricsBox)
        lyricsScroll = scroll
        lyricsContainer = lyricsBox
        container.addView(scroll)
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@PlayerActivity, 8) }
        }
        fun actionButton(
            label: String, description: String, action: () -> Unit
        ) {
            buttons.addView(
                SolTheme.secondaryButton(this, label, false, action).apply {
                    contentDescription = description
                },
                LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginEnd = SolTheme.dp(this@PlayerActivity, 6) }
            )
        }
        actionButton("Buscar de novo", "Buscar a letra de novo no LRCLIB") {
            val current = PlayerManager.currentSong ?: return@actionButton
            loadLyrics(current, forceSearch = true)
        }
        actionButton("Editar", "Colar ou editar a letra manualmente") {
            val current = PlayerManager.currentSong ?: return@actionButton
            showEditLyricsDialog(current)
        }
        actionButton("Apagar", "Apagar a letra salva desta música") {
            val current = PlayerManager.currentSong ?: return@actionButton
            confirmDeleteLyrics(current)
        }
        container.addView(buttons)
        LarkSheet.show(this, "Letra") { sheet ->
            sheet.content.addView(container)
            val dialog = sheet.dialog
            dialog.setOnDismissListener {
                if (lyricsDialog === dialog) {
                    lyricsDialog = null
                    lyricsScroll = null
                    lyricsContainer = null
                    lyricsStatus = null
                    lyricsLineViews = emptyList()
                    lyricsLines = emptyList()
                    lyricsCurrentIndex = -2
                }
            }
            lyricsDialog = dialog
            loadLyrics(song, forceSearch = false)
        }
    }

    /**
     * Ordem das fontes (52): salva no aparelho -> .lrc ao lado do
     * arquivo -> USLT embutido no MP3 -> LRCLIB (só ao abrir a letra
     * e se a busca automática estiver ligada; "Buscar" força).
     * Tudo fora da thread de UI; resultado entra no cache (LyricsStore).
     */
    private fun loadLyrics(song: Song, forceSearch: Boolean) {
        lyricsSongId = song.id
        lyricsStatus?.text = if (forceSearch) {
            "Buscando no LRCLIB…"
        } else {
            "Procurando a letra…"
        }
        val autoSearch = SolSettings.lyricsAutoSearch(this)
        Thread {
          try {
            val store = LyricsStore(this)
            var found: Pair<String, String>? = null // texto to fonte
            var searchedOnline = false
            if (forceSearch) {
                searchedOnline = true
                fetchLrclibLyrics(song)?.let {
                    found = it to "Letra do LRCLIB (salva no aparelho)"
                }
                if (found == null) {
                    // Não achou de novo: mantém a que já estava na tela.
                    val existing = lyricsRaw?.takeIf { lyricsSongId == song.id }
                    runOnUiThread {
                        if (lyricsDialog?.isShowing != true ||
                            lyricsSongId != song.id
                        ) return@runOnUiThread
                        lyricsStatus?.text =
                            "Não achei essa letra no LRCLIB agora. " +
                                if (existing != null) {
                                    "A letra que já estava aqui continua. " +
                                        "Você pode editar em \"Editar\"."
                                } else {
                                    "Você pode colar a letra em \"Editar\"."
                                }
                        if (existing == null) renderLyrics(song, null)
                    }
                    return@Thread
                }
            } else {
                store.load(song.id)?.let {
                    found = it to "Letra salva no aparelho"
                }
                if (found == null) {
                    // Letra baixada junto com o download (2.8.0),
                    // guardada por título+artista.
                    store.loadForTitle(song.title, song.artist)?.let {
                        found = it to "Letra salva no aparelho"
                    }
                }
                if (found == null) {
                    store.loadSidecar(song)?.let {
                        found = it to "Letra do arquivo .lrc ao lado da música"
                    }
                }
                if (found == null) {
                    readEmbeddedLyrics(song)?.let {
                        found = it to "Letra embutida no arquivo (USLT)"
                    }
                }
                if (found == null && autoSearch) {
                    searchedOnline = true
                    fetchLrclibLyrics(song)?.let {
                        found = it to "Letra do LRCLIB (salva no aparelho)"
                    }
                } else if (found != null && autoSearch &&
                    LyricsOps.parseSynced(found!!.first).isEmpty()
                ) {
                    // 2.11.0: letra simples salva tenta virar
                    // sincronizada (musicas baixadas antes da
                    // correcao do casamento). So troca se achar
                    // sincronizada; a simples continua se nao.
                    val better = LyricsFetcher.fetchDetailed(
                        song.title, song.artist,
                        (song.duration / 1000).toInt()
                    )
                    if (better != null && better.synced) {
                        found = better.text to
                            "Letra sincronizada do LRCLIB " +
                            "(salva no aparelho)"
                    }
                }
            }
            val result = found
            if (result != null) {
                try {
                    store.save(song.id, result.first)
                    store.saveForTitle(
                        song.title, song.artist, result.first
                    )
                } catch (ignored: Throwable) { }
            }
            runOnUiThread {
                if (lyricsDialog?.isShowing != true ||
                    lyricsSongId != song.id
                ) return@runOnUiThread
                lyricsStatus?.text = song.title
                when {
                    result != null -> {
                        lyricsStatus?.text = result.second +
                            if (LyricsOps.parseSynced(result.first).isNotEmpty()) {
                                " • sincronizada: toque numa linha para ir até ela"
                            } else ""
                        renderLyrics(song, result.first)
                    }
                    searchedOnline -> {
                        lyricsStatus?.text =
                            "Não achei a letra dessa música no LRCLIB. " +
                                "Nada foi inventado: se você tiver a letra, " +
                                "cole em \"Editar\" que ela fica salva."
                        renderLyrics(song, null)
                    }
                    else -> {
                        lyricsStatus?.text =
                            "Sem letra salva, no arquivo ou ao lado dele. " +
                                "A busca automática está desligada " +
                                "(Configurações): toque em \"Buscar\" para " +
                                "procurar no LRCLIB agora, ou cole a letra " +
                                "em \"Editar\"."
                        renderLyrics(song, null)
                    }
                }
            }
          } catch (t: Throwable) {
            // 2.8.0: erro na letra nunca fecha a janela em
            // silêncio — fica registrado e a janela continua
            // aberta com Buscar de novo / Editar / Fechar.
            try {
                DownloadLog.init(this)
                DownloadLog.log(
                    "Letra: erro ao procurar " +
                        "[${t.javaClass.simpleName}]: ${t.message}"
                )
            } catch (ignored: Throwable) { }
            runOnUiThread {
                if (lyricsDialog?.isShowing == true &&
                    lyricsSongId == song.id
                ) {
                    lyricsStatus?.text =
                        "Deu um erro ao procurar a letra agora. " +
                            "Toque em \"Buscar de novo\" para tentar " +
                            "outra vez, ou cole a letra em \"Editar\"."
                    renderLyrics(song, lyricsRaw)
                }
            }
          }
        }.start()
    }

    /** USLT do MP3 lendo só o começo do arquivo (teto de 4 MB). */
    private fun readEmbeddedLyrics(song: Song): String? {
        return try {
            val cap = 4 * 1024 * 1024
            val bytes: ByteArray? = try {
                val file = File(song.path)
                if (file.isFile) {
                    file.inputStream().use { input ->
                        val buffer = ByteArray(cap)
                        var read = 0
                        while (read < cap) {
                            val n = input.read(buffer, read, cap - read)
                            if (n < 0) break
                            read += n
                        }
                        buffer.copyOf(read)
                    }
                } else null
            } catch (ignored: Exception) {
                null
            } ?: try {
                contentResolver.openInputStream(Uri.parse(song.uri))?.use { input ->
                    val buffer = ByteArray(cap)
                    var read = 0
                    while (read < cap) {
                        val n = input.read(buffer, read, cap - read)
                        if (n < 0) break
                        read += n
                    }
                    buffer.copyOf(read)
                }
            } catch (ignored: Exception) {
                null
            }
            bytes?.let { LyricsOps.extractUslt(it) }
        } catch (ignored: Exception) {
            null
        }
    }

    /**
     * LRCLIB (52, refeito na 2.8.0): variantes com título limpo
     * ("Blxck - Agente do Caos (Shadow)" busca "Agente do Caos"
     * + BLXCK), sincronizada preferida, duração conferida.
     */
    private fun fetchLrclibLyrics(song: Song): String? =
        LyricsFetcher.fetch(
            song.title, song.artist, (song.duration / 1000).toInt()
        )

    /** Desenha a letra: sincronizada linha a linha ou texto corrido. */
    private fun renderLyrics(song: Song, raw: String?) {
        try {
            renderLyricsInner(song, raw)
        } catch (t: Throwable) {
            // Nunca derruba a janela da letra (2.8.0).
            try {
                DownloadLog.init(this)
                DownloadLog.log(
                    "Letra: erro ao desenhar " +
                        "[${t.javaClass.simpleName}]: ${t.message}"
                )
            } catch (ignored: Throwable) { }
            lyricsStatus?.text =
                "Deu um erro ao mostrar a letra. Toque em " +
                    "\"Buscar de novo\" ou cole a letra em \"Editar\"."
        }
    }

    private fun renderLyricsInner(song: Song, raw: String?) {
        val box = lyricsContainer ?: return
        lyricsRaw = raw
        lyricsCurrentIndex = -2
        box.removeAllViews()
        if (raw.isNullOrBlank()) {
            lyricsLines = emptyList()
            lyricsLineViews = emptyList()
            box.addView(SolTheme.body(
                this,
                "Nenhuma letra por aqui ainda.\n\n" +
                    "Toque em \"Buscar\" para procurar no LRCLIB ou em " +
                    "\"Editar\" para colar a letra você mesmo.",
                15f
            ).apply { setLineSpacing(0f, 1.35f) })
            return
        }
        val synced = LyricsOps.parseSynced(raw)
        if (synced.isEmpty()) {
            lyricsLines = emptyList()
            lyricsLineViews = emptyList()
            box.addView(SolTheme.body(
                this, LyricsOps.plainText(raw), 16f
            ).apply {
                setLineSpacing(0f, 1.45f)
                setTextIsSelectable(true)
            })
            lyricsScroll?.post { lyricsScroll?.scrollTo(0, 0) }
            return
        }
        lyricsLines = synced
        val views = ArrayList<TextView>()
        for (line in synced) {
            val view = SolTheme.body(
                this, line.text.ifBlank { "♪" }, 16f
            ).apply {
                setLineSpacing(0f, 1.3f)
                setPadding(
                    SolTheme.dp(this@PlayerActivity, 10),
                    SolTheme.dp(this@PlayerActivity, 7),
                    SolTheme.dp(this@PlayerActivity, 10),
                    SolTheme.dp(this@PlayerActivity, 7)
                )
                contentDescription =
                    "Ir para ${MusicRepository.formatDuration(line.timeMs)}: ${line.text}"
                setOnClickListener {
                    PlayerManager.seekTo(line.timeMs.toInt())
                    updateLyricsHighlight(line.timeMs, force = true)
                }
            }
            views.add(view)
            box.addView(view)
        }
        lyricsLineViews = views
        updateLyricsHighlight(
            PlayerManager.currentPosition().toLong(), force = true
        )
    }

    /** Destaca a linha atual e rola até ela (só com letra sincronizada). */
    private fun updateLyricsHighlight(positionMs: Long, force: Boolean = false) {
        if (lyricsDialog?.isShowing != true) return
        if (lyricsLines.isEmpty() || lyricsLineViews.isEmpty()) return
        val index = LyricsOps.lineIndexAt(lyricsLines, positionMs)
        if (!force && index == lyricsCurrentIndex) return
        lyricsCurrentIndex = index
        for ((i, view) in lyricsLineViews.withIndex()) {
            val active = i == index
            view.setTextColor(
                if (active) SolTheme.accent else SolTheme.textSecondary
            )
            view.setTypeface(
                view.typeface,
                if (active) android.graphics.Typeface.BOLD
                else android.graphics.Typeface.NORMAL
            )
            view.background = if (active) {
                SolTheme.rounded(
                    SolTheme.withAlpha(SolTheme.accent, 0x22), 12
                )
            } else null
        }
        if (index >= 0) {
            val target = lyricsLineViews.getOrNull(index) ?: return
            val scroll = lyricsScroll ?: return
            scroll.post {
                val y = (target.top - scroll.height / 3).coerceAtLeast(0)
                scroll.smoothScrollTo(0, y)
            }
        }
    }

    private fun showEditLyricsDialog(song: Song) {
        val input = EditText(this).apply {
            hint = "Cole a letra aqui (pode ser .lrc com tempos [00:12.34])"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 10
            gravity = Gravity.TOP or Gravity.START
            setText(lyricsRaw ?: "")
            setSelection(text.length)
            SolTheme.styleInput(this)
        }
        val scroll = ScrollView(this).apply { addView(input) }
        LarkSheet.form(
            this, "Letra de \"${song.title}\"",
            "Colar/editar na mão: fica salva no aparelho para esta " +
                "música. Apagar o texto e salvar remove a letra salva.",
            scroll, "Salvar"
        ) {
                val text = input.text.toString().trim()
                if (text.isBlank()) LyricsStore(this).deleteAll(song)
                else LyricsStore(this).save(song.id, text)
                lyricsStatus?.text = if (text.isBlank()) {
                    "Letra salva apagada."
                } else {
                    "Letra salva por você ☀️"
                }
                renderLyrics(song, text.ifBlank { null })
                Toast.makeText(
                    this,
                    if (text.isBlank()) "Letra apagada"
                    else "Letra salva ☀️",
                    Toast.LENGTH_SHORT
                ).show()
        }
    }

    private fun confirmDeleteLyrics(song: Song) {
        LarkSheet.confirmDanger(
            this, "Apagar a letra salva?",
            "Apaga a letra guardada no aparelho para \"${song.title}\". " +
                "Se houver letra embutida no arquivo ou um .lrc ao " +
                "lado, ela pode voltar ao abrir a letra de novo.",
            "Apagar"
        ) {
            LyricsStore(this).deleteAll(song)
            lyricsStatus?.text = "Letra salva apagada."
            renderLyrics(song, null)
        }
    }

    // ---------- 59) Ficha da música (player, folha Lark 2.13.0) ----------
    private fun showSongInfo(song: Song) {
        SongSheetUi.show(
            this, song, SolTheme.accent,
            SongSheetActions(
                isFavorite = FavoritesStore.isFavorite(this, song.id),
                onPlayNext = {
                    PlayerManager.playNext(song)
                    Toast.makeText(
                        this, "Vai tocar a seguir", Toast.LENGTH_SHORT
                    ).show()
                },
                onAddToQueue = {
                    PlayerManager.addToQueue(song)
                    Toast.makeText(
                        this, "Adicionada à fila", Toast.LENGTH_SHORT
                    ).show()
                },
                onToggleFavorite = {
                    val nowFav = FavoritesStore.toggle(this, song.id)
                    updateFavoriteButton()
                    Toast.makeText(
                        this,
                        if (nowFav) R.string.favorite_added
                        else R.string.favorite_removed,
                        Toast.LENGTH_SHORT
                    ).show()
                    nowFav
                },
                onAddToPlaylist = { showAddToPlaylistDialog(song) },
                onAddToCollection = { showAddToCollectionDialog(song) },
                onLyrics = { showLyricsDialog() },
                onEdit = { showEditSongDialog(song) },
                onShare = { shareSong(song) },
                onDelete = { confirmDeleteSong(song) }
            )
        )
    }

    /** Compartilhar o arquivo (2.13.0: entrou na ficha do player). */
    private fun shareSong(song: Song) {
        try {
            val uri = Uri.parse(song.uri)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = contentResolver.getType(uri) ?: "audio/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TITLE, song.title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(
                Intent.createChooser(intent, "Compartilhar música")
            )
        } catch (ignored: Exception) {
            Toast.makeText(
                this, "Não consegui compartilhar esta música",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /**
     * Engrenagem do player (2.13.0): folha de configurações de
     * reprodução no desenho do Lark, sem sair da música.
     */
    private fun showPlayerSettings() {
        PlayerSettingsUi.show(
            this, SolTheme.accent,
            PlayerSettingsCallbacks(
                onEqualizer = { showEqualizerDialog() },
                onLyrics = { showLyricsDialog() },
                onSpeedChanged = { },
                onSleepChanged = { },
                onBeatChanged = { checked ->
                    // Liga/desliga ou troca de estilo, na hora.
                    showBeatViews()
                    if (checked) {
                        beatSongId = -1L
                        updateBeatSource(PlayerManager.currentSong)
                        setBeatRunning(true)
                    }
                    beatView?.invalidate()
                    haloView?.invalidate()
                }
            )
        )
    }

    private fun showAddToCollectionDialog(song: Song) {
        val store = CollectionStore(this)
        val collections = store.load()
        val items = collections.map { it.name } + "＋ Nova coleção..."
        HelpUi.choiceDialog(
            this, "Adicionar à coleção", null, items, -1
        ) { which ->
                if (which == collections.size) {
                    val input = SolTheme.input(this, "Nome da coleção")
                    LarkSheet.form(
                        this, "Nova coleção",
                        "Coleção se monta por palavras-chave + músicas " +
                            "adicionadas na mão. As palavras-chave você " +
                            "ajusta depois na aba Playlists.",
                        input, "Criar e adicionar"
                    ) {
                            val name = input.text.toString().trim()
                            if (name.isEmpty()) return@form
                            val existing = store.load().firstOrNull {
                                it.name.equals(name, ignoreCase = true)
                            }
                            val base = existing ?: SongCollection(name)
                            store.upsert(CollectionOps.addManual(base, song.id))
                            Toast.makeText(
                                this, "Adicionada a \"$name\"",
                                Toast.LENGTH_SHORT
                            ).show()
                    }
                } else {
                    val collection = collections[which]
                    store.upsert(CollectionOps.addManual(collection, song.id))
                    Toast.makeText(
                        this, "Adicionada a \"${collection.name}\"",
                        Toast.LENGTH_SHORT
                    ).show()
                }
        }
    }

    private fun showAddToPlaylistDialog(song: Song) {
        val names = PlaylistStore.listNames(this)
        val items = names + "＋ Nova playlist..."
        HelpUi.choiceDialog(
            this, "Adicionar à playlist", null, items, -1
        ) { which ->
                if (which == names.size) {
                    val input = SolTheme.input(this, "Nome da playlist")
                    LarkSheet.form(
                        this, "Nova playlist", null,
                        input, "Criar e adicionar"
                    ) {
                            val name = input.text.toString().trim()
                            if (name.isNotEmpty() &&
                                PlaylistStore.create(this, name)
                            ) {
                                PlaylistStore.addSong(this, name, song.id)
                                Toast.makeText(
                                    this, "Adicionada a \"$name\"",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                    }
                } else {
                    val added = PlaylistStore.addSong(
                        this, names[which], song.id
                    )
                    Toast.makeText(
                        this,
                        if (added) "Adicionada a \"${names[which]}\""
                        else "Já está na playlist \"${names[which]}\"",
                        Toast.LENGTH_SHORT
                    ).show()
                }
        }
    }

    /** Editar título/artista/álbum a partir da ficha (59). */
    private fun showEditSongDialog(song: Song) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                SolTheme.dp(this@PlayerActivity, 20),
                SolTheme.dp(this@PlayerActivity, 8),
                SolTheme.dp(this@PlayerActivity, 20), 0
            )
        }
        val titleInput = SolTheme.input(this, "Título").apply {
            setText(song.title)
        }
        val artistInput = SolTheme.input(this, "Artista").apply {
            setText(song.artist)
        }
        val albumInput = SolTheme.input(this, "Álbum").apply {
            setText(song.album)
        }
        for (input in listOf(titleInput, artistInput, albumInput)) {
            container.addView(
                input,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(this@PlayerActivity, 8) }
            )
        }
        LarkSheet.form(
            this, "Editar música", null, container, "Salvar"
        ) {
                val request = SongEditor.EditRequest(
                    song = song,
                    title = titleInput.text.toString(),
                    artist = artistInput.text.toString(),
                    album = albumInput.text.toString(),
                    cover = null,
                    coverChanged = false
                )
                performEdit(request)
        }
    }

    private fun performEdit(request: SongEditor.EditRequest) {
        Thread {
            val result = try {
                SongEditor.performEdit(this, request)
            } catch (ignored: Exception) {
                SongEditor.Result.Failure("Não consegui editar a música.")
            }
            runOnUiThread {
                when (result) {
                    is SongEditor.Result.Success -> {
                        pendingEditRequest = null
                        if (PlayerManager.currentSong?.id == request.song.id) {
                            titleView.text = result.updated.title
                            artistView.text = result.updated.artist
                            albumView.text = result.updated.album
                        }
                        Toast.makeText(
                            this, "Música atualizada ☀️", Toast.LENGTH_SHORT
                        ).show()
                    }
                    is SongEditor.Result.NeedsConsent -> {
                        pendingEditRequest = request
                        try {
                            startIntentSenderForResult(
                                result.sender, REQUEST_EDIT_CONSENT,
                                null, 0, 0, 0
                            )
                        } catch (ignored: Exception) {
                            pendingEditRequest = null
                            Toast.makeText(
                                this, "Edição cancelada.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    is SongEditor.Result.Failure -> {
                        pendingEditRequest = null
                        Toast.makeText(
                            this, result.message, Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }.start()
    }

    private fun confirmDeleteSong(song: Song) {
        LarkSheet.confirmDanger(
            this, "Excluir do celular?",
            "\"${song.title}\" — ${song.artist}\n\n" +
                "Isso apaga o arquivo de música do celular, não só " +
                "do Multi Music. Não dá para desfazer.",
            "Excluir"
        ) { deleteSong(song) }
    }

    private fun deleteSong(song: Song, afterConsent: Boolean = false) {
        Thread {
            var needsConsent = false
            var deleted = false
            try {
                val rows = contentResolver.delete(
                    Uri.parse(song.uri), null, null
                )
                deleted = rows > 0 || !songRowExists(song)
                needsConsent = !deleted && !afterConsent &&
                    android.os.Build.VERSION.SDK_INT >= 30
            } catch (ignored: Exception) {
                deleted = !songRowExists(song)
                needsConsent = !deleted && !afterConsent &&
                    android.os.Build.VERSION.SDK_INT >= 30
            }
            runOnUiThread {
                when {
                    deleted -> onSongDeleted(song)
                    needsConsent -> {
                        pendingDeleteSong = song
                        try {
                            val sender = MediaStore.createDeleteRequest(
                                contentResolver, listOf(Uri.parse(song.uri))
                            ).intentSender
                            startIntentSenderForResult(
                                sender, REQUEST_DELETE_CONSENT,
                                null, 0, 0, 0
                            )
                        } catch (ignored: Exception) {
                            pendingDeleteSong = null
                            Toast.makeText(
                                this,
                                "Não consegui excluir. A música continua " +
                                    "no celular.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    else -> Toast.makeText(
                        this,
                        "Não consegui excluir. A música continua no celular.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun songRowExists(song: Song): Boolean = try {
        contentResolver.query(
            Uri.parse(song.uri),
            arrayOf(MediaStore.Audio.Media._ID), null, null, null
        )?.use { it.moveToFirst() } ?: false
    } catch (ignored: Exception) {
        true
    }

    private fun onSongDeleted(song: Song) {
        pendingDeleteSong = null
        try {
            val path = song.path.replace('\\', '/')
            val relativePath = when {
                path.contains("/Music/", ignoreCase = true) ->
                    "Music/" + song.folderName
                path.contains("/Movies/", ignoreCase = true) ->
                    "Movies/" + song.folderName
                else -> song.folderName
            }
            val channelName = listOf(song.artist, song.album, song.folderName)
                .firstOrNull {
                    it.isNotBlank() &&
                        !it.contains("unknown", ignoreCase = true)
                } ?: song.folderName
            DownloadStore(this).unmarkForDeletedFile(
                isAudio = true,
                fileName = path.substringAfterLast('/'),
                relativePath = relativePath,
                title = song.title,
                channelName = channelName
            )
        } catch (ignored: Throwable) {
        }
        AlbumArtLoader.invalidate(song.id)
        SongEditor.deleteCustomCover(this, song.id)
        AudioAnalyzer.invalidate(this, song.id)
        LyricsStore(this).deleteAll(song)
        CollectionStore(this).removeSongFromAll(song.id)
        PlayerManager.removeSong(song.id)
        FavoritesStore.remove(this, song.id)
        RecentStore.remove(this, song.id)
        PlaylistStore.removeSongFromAll(this, song.id)
        PlayCountStore.remove(this, song.id)
        LastPlayedStore.remove(this, song.id)
        showSong(PlayerManager.currentSong)
        updatePlayButton()
        Toast.makeText(
            this, "Música excluída do celular", Toast.LENGTH_SHORT
        ).show()
    }

    override fun onActivityResult(
        requestCode: Int, resultCode: Int, data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_EDIT_CONSENT -> {
                val request = pendingEditRequest
                pendingEditRequest = null
                if (request != null && resultCode == RESULT_OK) {
                    performEdit(request)
                } else if (request != null) {
                    Toast.makeText(
                        this,
                        "Edição cancelada. A música continua como estava.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            REQUEST_DELETE_CONSENT -> {
                val song = pendingDeleteSong
                if (song != null && resultCode == RESULT_OK) {
                    deleteSong(song, afterConsent = true)
                } else if (song != null) {
                    pendingDeleteSong = null
                    Toast.makeText(
                        this,
                        "Exclusão cancelada. A música continua no celular.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun updatePlayButton() {
        playButton.setImageResource(
            if (PlayerManager.isPlaying) R.drawable.ic_pause
            else R.drawable.ic_play
        )
    }
}
