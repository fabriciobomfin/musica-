package com.sol.player

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * Area "Baixar" do Sol Player: videos dos canais adicionados pelo usuario,
 * download individual e em lote (MP3 com capa / MP4 na qualidade escolhida).
 * 1.11.0: ouvir antes de baixar (46), qualidade (47), playlist pelo
 * link (48) e regras por canal + selo SHORT (49).
 * Adicionar canal = colar @/link + confirmar que o canal e dele. Sem codigo,
 * sem print, sem espera.
 */
class DownloadActivity : Activity() {

    // 1.4.0: design system centralizado em SolTheme (sem cores soltas).
    // 1.16.0: cores efetivas da área Baixar — próprias quando ele
    // escolheu na Aparência do Baixar, senão as do aplicativo, sem
    // mexer no tema global (não vaza para as outras telas).
    // 2.6.1: cores cacheadas — o getter recalculava (normalizar +
    // alocar) a cada acesso, dezenas de vezes por célula no bind.
    private var dlColorsCache: DownloadColors? = null
    private var dlColorsKey: List<Any?>? = null
    private val dlColors: DownloadColors
        get() {
            val key = listOf<Any?>(
                dl, SolTheme.accent, SolTheme.bg, SolTheme.surface,
                SolTheme.surface2, SolTheme.textPrimary
            )
            val cached = dlColorsCache
            if (cached != null && dlColorsKey == key) return cached
            val colors = SolTheme.downloadColors(dl)
            dlColorsCache = colors
            dlColorsKey = key
            return colors
        }
    private val bg: Int get() = dlColors.bg
    private val surface: Int get() = dlColors.surface
    private val surface2: Int get() = dlColors.surface2
    private val surface3: Int get() = dlColors.surface3
    private val textPrimary: Int get() = dlColors.textPrimary
    private val textSecondary: Int get() = dlColors.textSecondary
    private val accent: Int get() = dlColors.accent
    private val onAccent: Int get() = dlColors.onAccent

    private fun dlPill() = SolTheme.pillWith(
        dlColors.accentSoft, dlColors.accent, dlColors.accentDeep
    )

    private fun dlCard(radiusDp: Int = -1) =
        SolTheme.downloadCard(this, dl, dlColors, radiusDp)

    private fun dlPrimaryButton(
        label: String, onClick: () -> Unit = {}
    ): Button = SolTheme.primaryButton(this, label, onClick).apply {
        background = dlPill()
        setTextColor(onAccent)
    }

    private fun dlSecondaryButton(label: String): Button =
        SolTheme.secondaryButton(this, label).apply {
            background = NeoUi.pill(
                this@DownloadActivity, false, accent, surface2
            )
            setTextColor(textPrimary)
        }

    // Textos com a cor efetiva da área (preset Claro = texto escuro).
    private fun dlTitle(text: String, sizeSp: Float = 26f): TextView =
        SolTheme.title(this, text, sizeSp).apply {
            setTextColor(textPrimary)
        }

    private fun dlSection(text: String, sizeSp: Float): TextView =
        SolTheme.sectionTitle(this, text, sizeSp).apply {
            setTextColor(textPrimary)
        }

    private fun dlBody(
        text: String, sizeSp: Float = 15f, bold: Boolean = false
    ): TextView = SolTheme.body(this, text, sizeSp, bold).apply {
        setTextColor(textPrimary)
    }

    private fun dlCaption(text: String, sizeSp: Float = 12.5f): TextView =
        SolTheme.caption(this, text, sizeSp).apply {
            setTextColor(textSecondary)
        }

    private lateinit var store: DownloadStore
    private lateinit var listView: ListView
    private lateinit var statusText: TextView
    private lateinit var channelChips: LinearLayout
    private lateinit var selectionBar: LinearLayout
    private lateinit var selectionCount: TextView
    private lateinit var adapter: VideoAdapter
    private lateinit var emptyContainer: LinearLayout
    private lateinit var emptyText: TextView
    private lateinit var emptyIcon: ImageView
    private lateinit var newButton: Button
    private lateinit var pendingBar: LinearLayout
    private lateinit var pendingText: TextView
    private val pendingStore by lazy { PendingDownloadStore(this) }
    private val seenStore by lazy { SeenStore(this) }
    /** Vídeos novos do canal ativo nesta visita (selo NOVO + Baixar novos). */
    private var newVideoIdsSession: Set<String> = emptySet()

    private var channels: List<ChannelInfo> = emptyList()
    private var activeChannel: ChannelInfo? = null
    private var allVideos: List<VideoItem> = emptyList()
    private var filterText: String = ""

    // Busca em todos os canais: desligada por padrão (canal atual).
    private lateinit var searchInput: EditText
    private lateinit var scopeCurrentButton: Button
    private lateinit var scopeAllButton: Button
    private var searchAllChannels = false
    private var allResults: List<ChannelVideo> = emptyList()
    /** Selo NOVO por canal dono (o do canal ativo vem da sessão). */
    private var newIdsByChannel: Map<String, Set<String>> = emptyMap()
    /** Última busca de lista por canal nesta sessão (frescor do cache). */
    private val channelFetchedAt = HashMap<String, Long>()

    /**
     * 2.16.2: geração de refresh por canal. Resultado velho de
     * refreshFromNetwork não sobrescreve tela nem cache do
     * refresh mais novo do mesmo canal.
     */
    private val channelRefreshGenerations = HashMap<String, Int>()
    @Volatile
    private var allSearchGeneration = 0
    private var allSearchRunning = false
    private var allSearchWifiNote = false
    private val allSearchExecutor = Executors.newSingleThreadExecutor()
    private val allSearchDebounce = Runnable {
        if (searchAllChannels) runAllChannelSearch()
    }

    // 1.12.0: busca no YouTube (preferência por músicas). Modo
    // separado dos canais: a tela abre sempre nos canais/tela
    // inicial de baixadas; YouTube só quando ele toca no botão.
    private var youtubeMode = false
    private lateinit var modeChannelsButton: Button
    private lateinit var modeYoutubeButton: Button
    private lateinit var chipsScrollView: HorizontalScrollView
    private var channelsHeaderView: View? = null
    private lateinit var scopeRowView: LinearLayout
    private lateinit var filterRowView: LinearLayout
    private lateinit var ytHistoryRow: LinearLayout
    // 2.4.1: filtros fechados atrás de um botão compacto; o
    // painel guarda modo, escopo, filtros e buscas recentes.
    private lateinit var filtersButton: Button
    private lateinit var filtersPanel: LinearLayout
    private var filtersDialog: AlertDialog? = null
    private var ytHistoryEmpty: TextView? = null
    private lateinit var scopeBlockView: LinearLayout
    private lateinit var filterBlockView: LinearLayout
    private lateinit var ytHistoryBlockView: LinearLayout
    private lateinit var ytHistoryChips: FlowLayout
    /** 1.13.1: termos separados por modo (canais x YouTube). */
    private var modeTerms = DownloadModeTerms()
    /** Evita o TextWatcher ao trocar o texto na troca de modo. */
    private var suppressSearchWatcher = false
    private var ytQuery: String = ""
    private var ytHits: List<YtSearchHit> = emptyList()
    private var ytRows: List<ChannelVideo> = emptyList()
    private var ytSession: YtSearchSession? = null
    private var ytSearching = false
    private var ytLoadingMore = false
    private var ytError: String? = null
    private var ytSearched = false
    @Volatile
    private var ytGeneration = 0
    private val ytExecutor = Executors.newSingleThreadExecutor()
    private val ytDebounce = Runnable {
        if (youtubeMode) runYouTubeSearch()
    }

    // 1.11.2: filtro rápido + ordenação da lista (guardados).
    private var listFilter = DownloadListFilter.TODOS
    private var listSort = DownloadListSort.RECENTES

    // 1.12.1: filtro "Sem Shorts" da lista de download (canais e
    // busca). Ligado por padrão: Shorts são desnecessários para
    // ele; um toque desliga e a escolha fica guardada.
    private var hideShorts = true
    private var shortsChip: Button? = null
    private var ytShortsChip: Button? = null
    /** Shorts ocultados na lista atual (para o status). */
    private var lastHiddenShorts = 0
    private val filterButtons = LinkedHashMap<DownloadListFilter, Button>()
    private lateinit var sortButton: Button
    /** Itens esperando na fila (videoId to isAudio), p/ o card. */
    private var pendingKeys: Set<Pair<String, Boolean>> = emptySet()
    private var lastQueueVideoId: String? = null

    /**
     * Visual da área Baixar (1.16.0): opções granulares; os temas
     * da 1.15.x são atalhos que preenchem estas opções.
     */
    private var dl: DownloadAppearance = DownloadAppearance.default()
    private var bannerCard: LinearLayout? = null
    private var bannerTitle: TextView? = null
    private var bannerMeta: TextView? = null
    private var bannerImage: ImageView? = null
    /** 1.15.1: evita disparar a volta ao Clássico várias vezes. */
    private var themeFallbackScheduled = false

    private var selectionMode = false
    private val selectedIds = LinkedHashSet<String>()
    /** Canal dono de cada vídeo selecionado (lote pode misturar canais). */
    private val selectedOwners = LinkedHashMap<String, ChannelVideo>()

    /**
     * Inventário real do MediaStore (1.4.4): o selo ✓ só fica se o
     * arquivo estiver no aparelho. [inventoryVerified] indica que a
     * consulta daquele formato deu certo (senão, não desmarca nada).
     */
    private var mediaInventory: List<MediaFileEntry> = emptyList()
    /** Biblioteca local p/ o "Você já tem essa música" (38). */
    @Volatile
    private var libraryIndex: SongEquivalence.Index? = null
    private var audioInventoryVerified = false
    private var videoInventoryVerified = false
    private var firstResume = true

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val netExecutor = Executors.newCachedThreadPool()
    private val thumbExecutor = Executors.newFixedThreadPool(4)
    // 2.0.0: quem pede a mesma miniatura espera junto e recebe
    // (antes só a primeira célula recebia; a outra ficava em branco).
    private val thumbWaiters =
        java.util.concurrent.ConcurrentHashMap<String, MutableList<ImageView>>()
    private val thumbCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private var pendingAction: (() -> Unit)? = null

    // 1.10.0: download em segundo plano — faixa de progresso que não
    // trava a tela. 2.5.1: sem sino no cabeçalho; o selo de
    // notificações mora no ícone único do app, à esquerda.
    private var appIconWrap: View? = null
    private var gearWrap: View? = null
    /** Raiz da tela, para a animação própria da seção. */
    private var downloadRootView: View? = null
    private lateinit var downloadBanner: LinearLayout
    private lateinit var downloadBannerText: TextView
    private lateinit var downloadBannerBar: ProgressBar
    private var wasQueueRunning = false
    private var lastQueueSignature: String? = null
    // 2.11.0: Cor musical no Baixar — destaque com que a tela
    // foi desenhada; trocou a musica/paleta, recolore sem
    // perder rolagem nem estado (applyDownloadAppearance).
    private var lastAppliedAccent: Int = 0
    private val musicalListener = object : PlayerManager.Listener {
        override fun onSongChanged(song: Song?) {
            mainHandler.post { refreshMusicalColors(song) }
        }

        override fun onPlayStateChanged(isPlaying: Boolean) = Unit
        override fun onProgress(position: Int, duration: Int) = Unit
    }

    private fun refreshMusicalColors(song: Song?) {
        if (isFinishing || isDestroyed) return
        if (SolTheme.appearance.colorMode !=
            Appearance.COLOR_MUSICAL
        ) {
            return
        }
        if (song == null) {
            if (SolTheme.musicalPalette != null) {
                SolTheme.applyMusicalPalette(null)
                recolorDownload()
            }
            return
        }
        AlbumArtLoader.loadAsync(this, song, 256) { bmp ->
            if (isFinishing || isDestroyed) return@loadAsync
            if (PlayerManager.currentSong?.id != song.id) {
                return@loadAsync
            }
            if (bmp == null) {
                if (SolTheme.musicalPalette != null) {
                    SolTheme.applyMusicalPalette(null)
                    recolorDownload()
                }
                return@loadAsync
            }
            val key = "palette:${song.id}:${song.sizeBytes}:" +
                song.dateModified
            CoverPaletteLoader.extractAsync(key, bmp) { palette ->
                if (isFinishing || isDestroyed ||
                    PlayerManager.currentSong?.id != song.id
                ) {
                    return@extractAsync
                }
                SolTheme.applyMusicalPalette(palette)
                recolorDownload()
            }
        }
    }

    private fun recolorDownload() {
        if (SolTheme.accent == lastAppliedAccent) return
        dlColorsCache = null
        dlColorsKey = null
        applyDownloadAppearance(dl, force = true)
        lastAppliedAccent = SolTheme.accent
    }

    private val queueListener: (DownloadQueueManager.State) -> Unit = { state ->
        mainHandler.post {
            if (isFinishing || isDestroyed) return@post
            updateDownloadBanner(state)
            // 2.0.0: progresso (%) sozinho não parseia JSON da fila
            // nem da central; só quando a fila muda de verdade.
            val signature = "${state.running}|${state.current?.videoId}|" +
                "${state.current?.isAudio}|${state.queued}|" +
                "${state.pausedWifi}|${state.pausedByUser}"
            if (signature == lastQueueSignature) {
                updatePendingBanner()
                return@post
            }
            lastQueueSignature = signature
            GearButton.refresh(this, gearWrap)
            val pendingBefore = pendingKeys
            refreshPendingKeys()
            val queueVideoId = state.current?.videoId
            if (queueVideoId != lastQueueVideoId ||
                pendingKeys != pendingBefore
            ) {
                lastQueueVideoId = queueVideoId
                if (::adapter.isInitialized) adapter.notifyDataSetChanged()
            }
            if (wasQueueRunning && !state.running) {
                // Terminou (ou pausou): selos e lista refletem o novo arquivo.
                refreshDownloadedState()
                // Com filtro ativo, o item pode entrar/sair da lista.
                refreshList()
                updateNewButton()
            }
            wasQueueRunning = state.running
            updatePendingBanner()
        }
    }

    // 1.11.0 (46): prévia "Ouvir antes de baixar" — MediaPlayer próprio
    // e descartável, fora da biblioteca (não entra em recentes nem em
    // estatísticas) e só toca no toque explícito em Ouvir.
    private lateinit var previewBar: LinearLayout
    private lateinit var previewTitle: TextView
    private lateinit var previewState: TextView
    private lateinit var previewPlayButton: Button
    private var previewPlayer: MediaPlayer? = null
    private var previewRow: ChannelVideo? = null
    private var previewLoading = false
    private var previewPrepared = false
    private var previewPlaying = false
        set(value) {
            field = value
            // Atualização pronta não interrompe a prévia (2.3.0).
            UpdateChecker.setPreviewPlaying(value)
        }
    private var previewCompleted = false
    private var previewError = false
    @Volatile
    private var previewGeneration = 0

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(AppearanceStore.wrapFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppThemeStore.repairDivergentDownloadColors(this)
        SolTheme.applySavedTheme(this)
        YouTubeClient.initContext(applicationContext)
        DownloadLog.init(applicationContext)
        store = DownloadStore(this)
        channels = store.loadChannels()
        val listPrefs = getSharedPreferences("download_list", MODE_PRIVATE)
        listFilter = DownloadListFilter.fromName(
            listPrefs.getString("filter", null)
        )
        listSort = DownloadListSort.fromName(
            listPrefs.getString("sort", null)
        )
        hideShorts = listPrefs.getBoolean("hide_shorts", true)
        dl = AppearanceStore.load(this).effectiveDownload()
        val savedActive = store.activeChannelId()
        activeChannel = channels.firstOrNull { it.id == savedActive } ?: channels.firstOrNull()
        val downloadRoot = buildLayoutSafe()
        downloadRootView = downloadRoot
        setContentView(downloadRoot)
        // Baixar é outra seção: conteúdo sobe em cascata
        // abaixo do cabeçalho/barra, diferente das abas.
        downloadRoot.post {
            Anim.sectionEnter(downloadRoot, skipChildren = 2)
        }
        lastAppliedAccent = SolTheme.accent
        PlayerManager.addListener(musicalListener)
        updatePendingBanner()
        rebuildChannelChips()
        loadActiveChannel(refresh = true)
        refreshDownloadedState()
        fixGenericChannelNames()
        NewVideoChecker.schedule(this)
        handleOpenIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent != null) {
            // Voltou para o Baixar pela barra: a seção entra
            // de novo com a animação própria, estado intacto.
            if (intent.getBooleanExtra(TopNav.EXTRA_MOTION, false)) {
                intent.removeExtra(TopNav.EXTRA_MOTION)
                val root = downloadRootView
                root?.post {
                    Anim.sectionEnter(root, skipChildren = 2)
                }
            }
            handleOpenIntent(intent)
        }
    }

    /**
     * Abertura pela notificação de vídeo novo (17) ou pelo Painel dos
     * canais nas Configurações (44): abre no canal certo, mostra o
     * painel ou já baixa o MP3 do vídeo avisado.
     */
    private fun handleOpenIntent(openIntent: Intent) {
        if (openIntent.getBooleanExtra(EXTRA_OPEN_APPEARANCE, false)) {
            openIntent.removeExtra(EXTRA_OPEN_APPEARANCE)
            mainHandler.post { showDownloadAppearance() }
        }
        val channelId = openIntent.getStringExtra(NewVideoChecker.EXTRA_CHANNEL_ID)
        if (!channelId.isNullOrBlank()) {
            channels.firstOrNull { it.id == channelId }?.let { channel ->
                if (activeChannel?.id != channel.id) selectChannel(channel)
                else if (searchAllChannels) setSearchScope(false)
            }
        }
        if (openIntent.getBooleanExtra(NewVideoChecker.EXTRA_OPEN_PANEL, false)) {
            mainHandler.post { showChannelPanel() }
        }
        val videoId = openIntent.getStringExtra(NewVideoChecker.EXTRA_VIDEO_ID)
        if (!videoId.isNullOrBlank() &&
            openIntent.getBooleanExtra(NewVideoChecker.EXTRA_DOWNLOAD_AUDIO, false)
        ) {
            val title = openIntent.getStringExtra(
                NewVideoChecker.EXTRA_VIDEO_TITLE
            ) ?: videoId
            val known = allVideos.firstOrNull { it.videoId == videoId }
                ?: store.loadVideoCache(channelId ?: "")
                    .firstOrNull { it.videoId == videoId }
            val item = known ?: VideoItem(videoId = videoId, title = title)
            mainHandler.post { startSingle(item, isAudio = true) }
        }
    }

    override fun onResume() {
        super.onResume()
        // 2.3.0: tela visível p/ atualização pronta (só apresenta
        // se não estiver baixando mídia nem ouvindo prévia).
        UpdateChecker.setForeground(this)
        UpdateChecker.presentReady(this, force = false)
        UpdateChecker.autoCheckAsync(this, force = false)
        DownloadQueueManager.addListener(queueListener)
        GearButton.refresh(this, gearWrap)
        // Fila guardada (app fechou / Wi-Fi voltou) retoma sozinha.
        DownloadQueueManager.resumeIfPending(this)
        // Voltou para a tela (ex.: excluiu uma música na biblioteca):
        // reconcilia os selos com os arquivos que existem de fato.
        if (firstResume) {
            firstResume = false
            return
        }
        // Aparência pode ter mudado fora daqui (backup importado ou
        // cor do aplicativo): recarrega e reconstrói se mudou.
        SolTheme.applySavedTheme(this)
        val savedDl = AppearanceStore.load(this).effectiveDownload()
        // 2.11.0: inclui a Cor musical — se a paleta da capa
        // mudou enquanto estava fora, o Baixar recolore ao voltar.
        if (savedDl != dl || SolTheme.accent != lastAppliedAccent) {
            dlColorsCache = null
            dlColorsKey = null
            applyDownloadAppearance(savedDl, force = true)
            lastAppliedAccent = SolTheme.accent
        }
        refreshMusicalColors(PlayerManager.currentSong)
        updatePendingBanner()
        refreshDownloadedState()
    }

    override fun onActivityResult(
        requestCode: Int, resultCode: Int, data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        // 2.12.0: foto de fundo escolhida na Personalização.
        WallpaperPicker.handleResult(requestCode, resultCode, data)
    }

    override fun onPause() {
        // 46: sair da tela para e libera a prévia (nunca toca sozinha
        // ao voltar; só num novo toque em Ouvir).
        closePreview()
        UpdateChecker.clearForeground(this)
        DownloadQueueManager.removeListener(queueListener)
        super.onPause()
    }

    // ------------------------------------------------------------------ layout

    private fun dp(value: Int): Int = SolTheme.dp(this, value)

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        // 2.7.0: superfície sólida sem linha colorida ao redor
        // (antes contorno tingido pela cor do tema em tudo).
        SolTheme.rounded(color, radiusDp)

    /**
     * Rede de segurança (1.15.1; 1.16.0 para qualquer combinação):
     * montar o visual nunca fecha o app. Se uma combinação falhar
     * (inclusive já salva), registra no Último log, volta para o
     * visual padrão (Clássico), grava e avisa. Se até o padrão
     * falhar, mostra uma tela mínima com volta para Músicas.
     */
    private fun buildLayoutSafe(): View {
        return try {
            buildLayout()
        } catch (t: Throwable) {
            onThemeRenderFailure(t, "montar a tela Baixar")
            if (!DownloadThemeSafety.shouldFallback(dl)) {
                try {
                    buildLayout()
                } catch (t2: Throwable) {
                    DownloadLog.log(
                        "Clássico também falhou: " +
                            t2.javaClass.simpleName + ": " + t2.message
                    )
                    minimalFallbackView()
                }
            } else {
                minimalFallbackView()
            }
        }
    }

    private fun onThemeRenderFailure(t: Throwable, where: String) {
        val failed = dl
        try {
            DownloadLog.begin("visual da área Baixar")
            DownloadLog.log(
                "Falha ao " + where + " no visual " +
                    failed.summaryLabel() + " (" + failed.preset + "/" +
                    failed.layout + "/" + failed.actions + "): " +
                    t.javaClass.simpleName + ": " + t.message
            )
        } catch (ignored: Throwable) {
        }
        if (DownloadThemeSafety.shouldFallback(failed)) {
            dl = DownloadThemeSafety.downloadAfterFailure(failed)
            try {
                AppearanceStore.save(
                    this,
                    AppearanceStore.load(this).copy(
                        downloadTheme = Appearance.DOWNLOAD_CLASSIC,
                        download = dl
                    )
                )
            } catch (ignored: Throwable) {
            }
            mainHandler.post {
                toast(
                    "Esse visual deu problema e voltei pro padrão " +
                        "(Clássico). Detalhes em Opções → Último log."
                )
            }
        }
    }

    private fun minimalFallbackView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = SolTheme.screenBackgroundWith(dlColors)
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        root.addView(dlTitle("Área Baixar", 22f))
        root.addView(
            dlCaption(
                "Algo deu errado ao montar esta tela. O erro ficou " +
                    "registrado no Último log. Volte para Músicas e " +
                    "tente abrir o Baixar de novo.",
                14f
            ).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(18))
                setLineSpacing(0f, 1.3f)
            }
        )
        root.addView(
            dlPrimaryButton("Voltar para Músicas") {
                TopNav.goLibrary(this, NavDest.MUSICAS)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            )
        )
        return root
    }

    private fun buildLayout(): View {
        // A tela é montada em seções nomeadas e as opções da
        // Aparência do Baixar ordenam/mostram as seções, sem duplicar
        // lógica nenhuma (busca, chips, filtros e lista são os mesmos).
        val sections = LinkedHashMap<String, Pair<View, ViewGroup.LayoutParams?>>()
        fun addSection(
            name: String,
            view: View,
            params: ViewGroup.LayoutParams? = null
        ) {
            sections[name] = view to params
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.screenBackgroundWith(dlColors)
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }

        // Cabeçalho consistente com a biblioteca
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Selo do ícone deslocado para cima/do lado (2.5.2)
            // não pode ser cortado pelo cabeçalho.
            clipChildren = false
            clipToPadding = false
        }
        // 2.5.1: ícone único do app (circular, fundo na cor
        // selecionada, selo de notificações) no canto superior
        // esquerdo; tocar abre o menu em tela inteira, onde ele acessa
        // as notificações se quiser. Sem sino: o selo já avisa.
        val appIcon = AppIcon.build(
            this, DownloadDensity.HEADER_DP + 4,
            accent = accent, showBadge = false
        ) { AppIcon.playWiggle(this, appIconWrap) }
        appIconWrap = appIcon
        header.addView(
            appIcon,
            LinearLayout.LayoutParams(
                dp(DownloadDensity.HEADER_DP + 4),
                dp(DownloadDensity.HEADER_DP + 4)
            ).apply { marginEnd = dp(2) }
        )
        if (dl.showBack) {
            val back = SolTheme.iconButton(
                this, R.drawable.ic_back, textPrimary,
                DownloadDensity.HEADER_DP, 11
            ).apply {
                contentDescription = "Voltar"
                setOnClickListener {
                    TopNav.goLibrary(this@DownloadActivity, NavDest.MUSICAS)
                }
            }
            header.addView(
                back,
                LinearLayout.LayoutParams(
                    dp(DownloadDensity.HEADER_DP),
                    dp(DownloadDensity.HEADER_DP)
                )
            )
        }
        // 2.4.1: uma linha só no topo. O título Baixar mora aqui,
        // sem bloco gigante/subtítulo empurrando as capas para fora
        // da primeira tela com a fonte grande.
        val headerTitle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            addView(dlTitle("Baixar", 24f).apply {
                NeoUi.gradientText(this, accent)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                includeFontPadding = false
            })
            addView(
                View(this@DownloadActivity).apply {
                    background = NeoUi.pill(
                        this@DownloadActivity, true, accent
                    )
                },
                LinearLayout.LayoutParams(dp(52), dp(3)).apply {
                    topMargin = dp(2)
                }
            )
        }
        header.addView(
            headerTitle,
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        // 2.5.1: sino removido — o selo no ícone do app já
        // cumpre o aviso de notificação.
        // 1.6.1: opções da tela atrás da engrenagem (tela limpa);
        // ela fica, porque guarda ferramentas próprias do Baixar
        // (atualizar, fila, aparência, último log), sem duplicar
        // sino nem notificação.
        // 2.12.0: a engrenagem abre o menu em tela inteira
        // (com o selo de não lidas); as opções próprias do
        // Baixar moram dentro do menu e no toque longo aqui.
        val gear = GearButton.build(
            this, DownloadDensity.HEADER_DP + 4,
            accent = accent, iconColor = textPrimary
        ) { showAppMenu() }
        gearWrap = gear
        gear.setOnLongClickListener {
            showDownloadOptions()
            true
        }
        header.addView(
            gear,
            LinearLayout.LayoutParams(
                dp(DownloadDensity.HEADER_DP + 4),
                dp(DownloadDensity.HEADER_DP + 4)
            )
        )
        addSection("header", header)

        // 2.9.3: fonte como dois cartões grandes lado a lado,
        // com ícone — dá para ver de longe se está em Meus
        // canais ou no YouTube (antes era texto sublinhado,
        // fraco). Selecionado preenchido na cor do app (Cor
        // musical, se ligada).
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun modeButton(
            label: String, iconRes: Int, youtube: Boolean
        ): Button = dlSecondaryButton(label).apply {
            textSize = 13.5f
            maxLines = 2
            gravity = Gravity.CENTER
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10), dp(4), dp(10), dp(4))
            val icon = resources.getDrawable(iconRes, theme)?.mutate()
            icon?.setBounds(0, 0, dp(20), dp(20))
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(7)
            contentDescription = if (youtube) {
                "Buscar no YouTube, com preferência por músicas"
            } else {
                "Vídeos dos meus canais"
            }
            setOnClickListener { setYoutubeMode(youtube) }
        }
        modeChannelsButton = modeButton(
            "Meus canais", R.drawable.ic_playlist, youtube = false
        )
        modeYoutubeButton = modeButton(
            "Buscar no YouTube", R.drawable.ic_youtube,
            youtube = true
        )
        modeRow.addView(
            modeChannelsButton,
            LinearLayout.LayoutParams(0, dp(54), 1f)
                .apply { marginEnd = dp(8) }
        )
        modeRow.addView(
            modeYoutubeButton,
            LinearLayout.LayoutParams(0, dp(54), 1f)
        )
        updateModeButtons()

        // 1.10.0: progresso do download em segundo plano, sem travar
        // a tela. 1.15.0 (63): toque abre a fila; X cancela o atual.
        downloadBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.rounded(surface2, 18)
            setPadding(dp(12), dp(7), dp(6), dp(7))
            visibility = View.GONE
            isClickable = true
            setOnClickListener { showQueueDialog() }
        }
        val bannerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        downloadBannerText = dlBody("", 13.5f).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        bannerRow.addView(
            downloadBannerText,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        bannerRow.addView(
            SolTheme.iconButton(this, R.drawable.ic_close, textPrimary, 36, 9).apply {
                contentDescription = "Cancelar download atual"
                setOnClickListener {
                    DownloadQueueManager.cancelCurrent()
                    toast("Cancelando…")
                }
            },
            LinearLayout.LayoutParams(dp(36), dp(36))
        )
        downloadBanner.addView(bannerRow)
        downloadBannerBar = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            progressDrawable = getDrawable(R.drawable.progress_bar)
            minimumHeight = dp(6)
        }
        downloadBanner.addView(
            downloadBannerBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6); marginEnd = dp(6) }
        )
        addSection("dlbanner", 
            downloadBanner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
        )

        // 2.4.1/2.5.1: canais numa linha compacta só: rótulo/Ver
        // todos à esquerda e avatares rolando ao lado, sem bloco
        // alto — mas com altura reservada para avatar + nome
        // aparecerem inteiros, sem corte com a fonte grande.
        channelChips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        val chipsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(channelChips)
        }
        chipsScrollView = chipsScroll
        val channelsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), 0, 0)
        }
        val channelsLabel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = "Ver todos os canais"
            setOnClickListener { showChannelPanel() }
            addView(dlSection("Canais", 16f).apply {
                includeFontPadding = false
                maxLines = 1
            })
            addView(TextView(this@DownloadActivity).apply {
                text = "Ver todos ›"
                textSize = 11f
                includeFontPadding = false
                maxLines = 1
                setTextColor(accent)
                typeface = Typeface.create(
                    Typeface.DEFAULT, Typeface.BOLD
                )
                setPadding(0, dp(2), 0, 0)
            })
        }
        channelsRow.addView(
            channelsLabel,
            // Largura que comporta "Ver todos ›" com fonte
            // grande, sem quebrar para "Ver" como no print.
            LinearLayout.LayoutParams(
                dp(84), ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        channelsRow.addView(
            chipsScroll,
            LinearLayout.LayoutParams(
                0, dp(DownloadDensity.CHANNEL_ROW_DP), 1f
            )
        )
        channelsHeaderView = channelsRow
        addSection(
            "channelsrow", channelsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )

        // Escopo da busca: canal atual (padrão) ou todos os canais.
        // Dois botões largos, sem ícone, para o rótulo caber com fonte
        // grande; o selecionado fica âmbar.
        val scopeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, 0, 0)
        }
        fun scopeButton(label: String, all: Boolean): Button =
            dlSecondaryButton(label).apply {
                textSize = 13f
                maxLines = 2
                gravity = Gravity.CENTER
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(8), 0, dp(8), 0)
                contentDescription = if (all) {
                    "Buscar em todos os canais"
                } else {
                    "Buscar só no canal atual"
                }
                setOnClickListener { setSearchScope(all) }
            }
        scopeCurrentButton = scopeButton("Canal atual", all = false)
        scopeAllButton = scopeButton("Todos os canais", all = true)
        scopeRow.addView(
            scopeCurrentButton,
            LinearLayout.LayoutParams(
                0, dp(DownloadDensity.CONTROL_ROW_DP), 1f
            ).apply { marginEnd = dp(8) }
        )
        scopeRow.addView(
            scopeAllButton,
            LinearLayout.LayoutParams(
                0, dp(DownloadDensity.CONTROL_ROW_DP), 1f
            )
        )
        scopeRowView = scopeRow
        updateScopeButtons()

        // Busca pill com ícone
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NeoUi.pill(
                this@DownloadActivity, false, accent, surface2
            )
            setPadding(dp(14), 0, dp(4), 0)
        }
        searchRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            setColorFilter(dlColors.textHint)
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        val search = EditText(this).apply {
            hint = "Buscar vídeos, aberturas..."
            setHintTextColor(dlColors.textHint)
            setTextColor(textPrimary)
            textSize = 14f
            background = null
            setPadding(dp(8), dp(8), 0, dp(8))
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId ==
                    android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                ) {
                    if (youtubeMode) {
                        mainHandler.removeCallbacks(ytDebounce)
                        // 1.13.1: só apertar procurar grava o termo
                        // final no histórico.
                        runYouTubeSearch(recordHistory = true)
                    }
                    true
                } else {
                    false
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    if (suppressSearchWatcher) return
                    val raw = s?.toString() ?: ""
                    modeTerms = modeTerms.withTerm(youtubeMode, raw)
                    if (!youtubeMode) {
                        filterText = raw.trim().lowercase()
                    }
                    if (youtubeMode) {
                        // Busca ao parar de digitar (sem rajada de
                        // requisições); apagar limpa os resultados.
                        mainHandler.removeCallbacks(ytDebounce)
                        if (raw.isBlank()) {
                            ytGeneration++
                            ytSearching = false
                            ytLoadingMore = false
                            ytHits = emptyList()
                            ytRows = emptyList()
                            ytSession = null
                            ytError = null
                            ytSearched = false
                            ytQuery = ""
                            refreshList()
                        } else {
                            mainHandler.postDelayed(ytDebounce, 700L)
                        }
                    } else if (searchAllChannels) {
                        mainHandler.removeCallbacks(allSearchDebounce)
                        if (filterText.isBlank()) {
                            // Sem termo: cancela o que estiver buscando.
                            allSearchGeneration++
                            allSearchRunning = false
                            allResults = emptyList()
                            refreshList()
                            setStatus(
                                "Digite para buscar em ${channels.size} canais"
                            )
                        } else {
                            mainHandler.postDelayed(allSearchDebounce, 400L)
                        }
                    } else {
                        refreshList()
                    }
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        searchInput = search
        searchRow.addView(
            search,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        // 2.3.0: busca larga em pílula, largura total, como na
        // ilustração; Colar link vira ação de ícone dentro dela,
        // sem roubar largura do campo.
        val pasteButton = SolTheme.iconButton(
            this, R.drawable.ic_link, accent, 40, 11
        ).apply {
            background = SolTheme.rounded(surface3, 999)
            contentDescription = "Colar link de vídeo ou playlist"
            setOnClickListener { showPasteLinkDialog() }
        }
        searchRow.addView(
            pasteButton,
            LinearLayout.LayoutParams(dp(40), dp(40))
        )
        addSection("search",
            searchRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(DownloadDensity.SEARCH_DP)
            ).apply { topMargin = dp(6) }
        )

        // 2.9.3: modo YouTube com seções separadas — Shorts de
        // um lado, Buscas recentes do outro (antes misturava
        // Sem Shorts com o histórico na mesma fileira).
        ytHistoryChips = FlowLayout(this).apply {
            gapPx = dp(8)
            setPadding(0, dp(2), 0, dp(2))
        }
        val ytShortsFixed = dlSecondaryButton("Sem Shorts").apply {
            textSize = 12.5f
            minWidth = 0
            minimumWidth = 0
            maxLines = 1
            setPadding(dp(14), 0, dp(14), 0)
            contentDescription =
                "Esconder os Shorts dos resultados da busca"
            setOnClickListener { setHideShorts(!hideShorts) }
        }
        ytShortsChip = ytShortsFixed
        fun ytSectionLabel(text: String): TextView =
            dlSection(text, 15f).apply {
                includeFontPadding = false
                setPadding(0, dp(14), 0, dp(6))
            }
        ytHistoryEmpty = dlCaption(
            "Nenhuma busca recente ainda. " +
                "Busque uma música e ela fica guardada aqui.",
            12.5f
        ).apply { setPadding(0, dp(2), 0, dp(4)) }
        ytHistoryRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(ytSectionLabel("Shorts"))
            addView(
                ytShortsFixed,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    dp(DownloadDensity.CONTROL_ROW_DP)
                )
            )
            addView(ytSectionLabel("Buscas recentes"))
            addView(
                ytHistoryChips,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            addView(ytHistoryEmpty)
        }
        updateShortsChips()
        rebuildYtHistoryChips()

        // 2.9.3: chips QUEBRAM de linha (FlowLayout) — nada
        // cortado na borda com a fonte grande, sem rolagem
        // horizontal escondendo "Não baixados".
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val filterChips = FlowLayout(this).apply {
            gapPx = dp(8)
            setPadding(0, dp(2), 0, dp(2))
        }
        fun filterChip(label: String, onClick: () -> Unit): Button =
            dlSecondaryButton(label).apply {
                textSize = 12.5f
                minWidth = 0
                minimumWidth = 0
                maxLines = 1
                setPadding(dp(14), 0, dp(14), 0)
                setOnClickListener { onClick() }
            }
        fun chipParams() = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            dp(DownloadDensity.CONTROL_ROW_DP)
        )
        for (filter in DownloadListFilter.entries) {
            val chip = filterChip(filter.label) { setListFilter(filter) }
            chip.contentDescription = "Filtrar: " + filter.label
            filterButtons[filter] = chip
            filterChips.addView(chip, chipParams())
        }
        shortsChip = filterChip("Sem Shorts") {
            setHideShorts(!hideShorts)
        }.apply {
            contentDescription =
                "Esconder os Shorts da lista de vídeos"
        }
        filterChips.addView(shortsChip, chipParams())
        sortButton = filterChip(listSort.label) { toggleListSort() }
        sortButton.contentDescription = "Ordenar a lista"
        filterChips.addView(sortButton, chipParams())
        filterRow.addView(
            filterChips,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        filterRowView = filterRow

        // 2.4.1: filtros FECHADOS por padrão. Modo, escopo,
        // filtros, Sem Shorts, ordenação, buscas recentes e os
        // "?" moram neste painel, aberto pelo botão compacto
        // abaixo — nada disso fica aberto ocupando a tela.
        fun panelLabel(text: String): TextView =
            dlSection(text, 15f).apply {
                includeFontPadding = false
                setPadding(0, dp(14), 0, dp(6))
            }
        // Rótulo + "?" com espaço próprio (não apertado na borda).
        fun panelLabelRow(text: String, helpKey: String?): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(2))
                addView(
                    panelLabel(text).apply { setPadding(0, 0, 0, 0) },
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                )
                if (helpKey != null) {
                    addView(
                        HelpUi.button(
                            this@DownloadActivity, helpKey
                        ),
                        LinearLayout.LayoutParams(dp(40), dp(40))
                    )
                }
            }
        scopeBlockView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(panelLabel("Buscar em"))
            addView(scopeRow)
        }
        filterBlockView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(panelLabelRow("Mostrar", "filtro_download"))
            addView(filterRow)
        }
        ytHistoryBlockView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(ytHistoryRow)
        }
        filtersPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(4), dp(18), dp(14))
            addView(panelLabelRow("Fonte", "busca_youtube"))
            addView(modeRow)
            addView(scopeBlockView)
            addView(filterBlockView)
            addView(ytHistoryBlockView)
        }

        // Uma fileira só na tela: botão de filtros (com resumo do
        // que está ativo) + status da lista ao lado.
        filtersButton = dlSecondaryButton("Filtros").apply {
            textSize = 13f
            minWidth = 0
            minimumWidth = 0
            maxLines = 2
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(4), dp(12), dp(4))
            val icon = resources.getDrawable(
                R.drawable.ic_equalizer, theme
            )?.mutate()
            icon?.setBounds(0, 0, dp(17), dp(17))
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(6)
            contentDescription = "Abrir filtros e opções da lista"
            setOnClickListener { showFiltersPanel() }
        }
        statusText = dlCaption("", 12.5f).apply {
            setPadding(dp(10), 0, dp(2), 0)
            maxLines = 2
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
        }
        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                filtersButton,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    minimumHeight =
                        dp(DownloadDensity.CONTROL_ROW_DP)
                }
            )
            addView(
                statusText,
                LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            )
        }
        addSection(
            "controls", controlsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )
        updateFilterButtons()

        fun actionButton(label: String, primary: Boolean, iconRes: Int, onClick: () -> Unit): Button {
            val button = if (primary) dlPrimaryButton(label)
            else dlSecondaryButton(label)
            button.textSize = 13f
            // Ícone sempre 18dp (o intrínseco de 24dp roubava largura do texto)
            val icon = resources.getDrawable(iconRes, theme)?.mutate()
            icon?.setBounds(0, 0, dp(18), dp(18))
            button.setCompoundDrawables(icon, null, null, null)
            button.compoundDrawablePadding = dp(5)
            button.setPadding(dp(10), 0, dp(10), 0)
            button.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(
                if (primary) onAccent else accent
            )
            button.setOnClickListener { onClick() }
            return button
        }
        fun rowParams(weight: Float, last: Boolean = false) =
            LinearLayout.LayoutParams(0, dp(42), weight).apply {
                if (!last) marginEnd = dp(8)
            }

        // Baixar novos: linha própria em largura total, só quando há novos.
        newButton = actionButton("Baixar novos", true, R.drawable.ic_sparkles) { downloadNewVideos() }
        newButton.visibility = View.GONE
        addSection("newbtn", 
            newButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)
            ).apply { topMargin = dp(4) }
        )

        // 1.5.0: fila pendente que continua (app fechou / internet caiu).
        pendingBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.rounded(surface2, 20)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        pendingText = dlSection("", 14.5f)
        pendingBar.addView(pendingText)
        val pendingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        pendingRow.addView(
            actionButton("Continuar", true, R.drawable.ic_download) { resumePending() },
            rowParams(1f)
        )
        pendingRow.addView(
            actionButton("Cancelar", false, R.drawable.ic_close) {
                DownloadQueueManager.cancelAll(this)
                updatePendingBanner()
                toast("Fila pendente cancelada")
            },
            rowParams(1f, last = true)
        )
        pendingBar.addView(pendingRow)
        pendingBar.addView(
            actionButton("Ver fila", false, R.drawable.ic_queue) {
                showQueueDialog()
            }.apply {
                textSize = 13f
                minWidth = 0
                minimumWidth = 0
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)
            ).apply { topMargin = dp(6) }
        )
        addSection("pending", 
            pendingBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(6) }
        )

        adapter = VideoAdapter()
        listView = ListView(this).apply {
            divider = null
            dividerHeight = dp(dl.dividerDp())
            setBackgroundColor(Color.TRANSPARENT)
            adapter = this@DownloadActivity.adapter
            setOnItemClickListener { _, _, position, _ ->
                val row = this@DownloadActivity.adapter.getItem(position)
                if (selectionMode) {
                    toggleSelected(row)
                } else if (youtubeMode) {
                    openStreamPlayer(row)
                } else {
                    showDownloadOptions(row)
                }
            }
            setOnItemLongClickListener { _, _, position, _ ->
                if (!selectionMode) {
                    val row = this@DownloadActivity.adapter.getItem(position)
                    setSelectionMode(true)
                    selectedIds.add(row.video.videoId)
                    selectedOwners[row.video.videoId] = row
                    updateSelectionUi()
                    this@DownloadActivity.adapter.notifyDataSetChanged()
                    true
                } else {
                    false
                }
            }
            // 1.12.0: paginação da busca no YouTube ao rolar até
            // perto do fim.
            setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
                override fun onScrollStateChanged(
                    view: android.widget.AbsListView?, scrollState: Int
                ) = Unit

                override fun onScroll(
                    view: android.widget.AbsListView?,
                    firstVisibleItem: Int,
                    visibleItemCount: Int,
                    totalItemCount: Int
                ) {
                    if (!youtubeMode || totalItemCount == 0) return
                    if (firstVisibleItem + visibleItemCount >=
                        totalItemCount - 4
                    ) {
                        loadMoreYouTube()
                    }
                }
            })
        }
        addSection("list", 
            listView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        // Estado vazio bonito
        emptyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
        }
        val emptyCircle = LinearLayout(this).apply {
            background = NeoUi.pill(this@DownloadActivity, false, accent, surface2)
            gravity = Gravity.CENTER
        }
        emptyIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_music_note)
            setColorFilter(accent)
        }
        emptyCircle.addView(emptyIcon, LinearLayout.LayoutParams(dp(34), dp(34)))
        emptyContainer.addView(emptyCircle, LinearLayout.LayoutParams(dp(76), dp(76)))
        emptyText = dlCaption("", 14.5f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
            setLineSpacing(0f, 1.25f)
        }
        emptyContainer.addView(emptyText)
        addSection("empty", 
            emptyContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        // 1.11.0 (46): barra de prévia fixa acima do rodapé, sem
        // bloquear a lista. Título, estado e Ouvir/Pausar, Baixar MP3
        // e Fechar em botões curtos (não cortam com fonte grande).
        previewBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.rounded(surface2, 20)
            elevation = dp(8).toFloat()
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        previewTitle = dlSection("", 14.5f).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        previewBar.addView(previewTitle)
        previewState = dlCaption("", 12.5f).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, dp(3), 0, 0)
        }
        previewBar.addView(previewState)
        val previewRowButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        previewPlayButton = dlSecondaryButton("Pausar").apply {
            textSize = 13f
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(8), 0, dp(8), 0)
            contentDescription = "Pausar ou continuar a prévia"
            setOnClickListener { togglePreview() }
        }
        previewRowButtons.addView(
            previewPlayButton,
            LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) }
        )
        previewRowButtons.addView(
            actionButton("Baixar MP3", true, R.drawable.ic_download) {
                previewRow?.let { row ->
                    startSingle(row.video, isAudio = true, ephemeralOwner = row.channel)
                }
            }.apply {
                textSize = 13f
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(8), 0, dp(8), 0)
            },
            LinearLayout.LayoutParams(0, dp(42), 1.25f).apply { marginEnd = dp(8) }
        )
        previewRowButtons.addView(
            actionButton("Fechar", false, R.drawable.ic_close) {
                closePreview()
            }.apply {
                textSize = 13f
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(8), 0, dp(8), 0)
            },
            LinearLayout.LayoutParams(0, dp(42), 0.9f)
        )
        previewBar.addView(previewRowButtons)
        addSection("preview", 
            previewBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        // Barra de seleção fixa embaixo
        selectionBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.rounded(surface2, 20)
            elevation = dp(8).toFloat()
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        selectionCount = dlSection("", 15f)
        selectionBar.addView(selectionCount)

        // 1.4.3: grade 2x2. Numa linha só, a 360dp com fonte 1.3x,
        // sobravam 12-44dp de texto por botão (ícone+padding comem 43dp)
        // e tudo virava reticências. Em 2 colunas cada botão tem ~142dp
        // (360 - 40 da página - 28 da barra - 8 do vão, dividido por 2),
        // com ~105dp livres para o texto: "Cancelar" cabe inteiro.
        fun selectionButton(
            label: String,
            primary: Boolean,
            iconRes: Int,
            onClick: () -> Unit
        ): Button = actionButton(label, primary, iconRes, onClick).apply {
            textSize = 13f
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(8), 0, dp(8), 0)
            val icon = resources.getDrawable(iconRes, theme)?.mutate()
            icon?.setBounds(0, 0, dp(16), dp(16))
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(5)
        }
        fun selectionRow(first: Button, second: Button, topDp: Int): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(topDp), 0, 0)
                addView(first, rowParams(1f))
                addView(second, rowParams(1f, last = true))
            }
        selectionBar.addView(
            selectionRow(
                selectionButton("MP3", true, R.drawable.ic_download) {
                    startBatch(isAudio = true)
                },
                selectionButton("MP4", false, R.drawable.ic_youtube) {
                    startBatch(isAudio = false)
                },
                topDp = 10
            )
        )
        selectionBar.addView(
            selectionRow(
                selectionButton("Todos", false, R.drawable.ic_check) {
                    visibleRows().forEach { row ->
                        selectedIds.add(row.video.videoId)
                        selectedOwners[row.video.videoId] = row
                    }
                    updateSelectionUi()
                    adapter.notifyDataSetChanged()
                },
                selectionButton("Cancelar", false, R.drawable.ic_close) {
                    setSelectionMode(false)
                },
                topDp = 8
            )
        )
        addSection("selection", 
            selectionBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        // 2.14.1: hub antiga de quatro itens no topo
        // (Músicas/Baixar/Playlists/Artistas), Baixar
        // destacado. Trocar de destino preserva esta tela
        // (busca/canal/resultados).
        addSection("topnav",
            TopNav.buildBar(
                this, NavDest.BAIXAR, dlColors
            ) { dest ->
                TopNav.goLibrary(this, dest)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        // Canal em destaque (opção; vem ligado no atalho Banner).
        if (dl.showBanner) {
            addSection(
                "bannercard", buildBannerCard(),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            )
        }
        // Estrutura da ilustração aprovada (2.3.0): topo, título,
        // busca larga, Canais, avatares, modo/filtros e lista.
        // A opção antiga de busca no topo não muda mais essa
        // ordem; ela continua salva para não quebrar temas.
        // 2.4.1: conteúdo primeiro — topo em uma linha, busca,
        // canais compactos, botão de filtros fechado e lista.
        // O formato da capa/cartão continua sendo a
        // personalização dele, sem redução forçada.
        val order = listOf(
            "header", "topnav", "search", "channelsrow", "controls",
            "dlbanner", "bannercard", "newbtn", "pending",
            "list", "empty", "preview", "selection"
        )
        for (name in order) {
            val (view, params) = sections[name] ?: continue
            if (params != null) root.addView(view, params)
            else root.addView(view)
        }
        updateBannerCard()
        return root
    }

    /** Cartão do canal em destaque (opção da Aparência do Baixar). */
    private fun buildBannerCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = dlCard(18) ?: rounded(surface2, 18)
            setPadding(dp(12), dp(7), dp(10), dp(7))
            isClickable = true
            isFocusable = true
            contentDescription = "Canal em destaque. Toque para opções do canal"
            setOnClickListener {
                activeChannel?.let { showChannelOptions(it) }
            }
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        texts.addView(dlCaption("CANAL EM DESTAQUE", 10f).apply {
            setTextColor(accent)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            includeFontPadding = false
        })
        bannerTitle = dlTitle("", 19f).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, dp(1), 0, 0)
        }
        texts.addView(bannerTitle)
        bannerMeta = dlCaption("", 12f).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, dp(1), 0, 0)
        }
        texts.addView(bannerMeta)
        card.addView(
            texts,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        bannerImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(surface2, 16)
            visibility = View.GONE
        }
        SolTheme.clipRounded(bannerImage!!, 16)
        card.addView(
            bannerImage,
            LinearLayout.LayoutParams(dp(76), dp(48)).apply {
                marginStart = dp(10)
            }
        )
        bannerCard = card
        return card
    }

    /** Atualiza o canal em destaque (nome, contagem e arte). */
    private fun updateBannerCard() {
        val card = bannerCard ?: return
        val channel = activeChannel
        card.visibility = if (youtubeMode || channel == null) {
            View.GONE
        } else {
            View.VISIBLE
        }
        if (channel == null) return
        bannerTitle?.text = channel.displayName
        val downloaded = allVideos.count {
            store.isDownloaded(it.videoId, isAudio = true)
        }
        bannerMeta?.text = when {
            allVideos.isEmpty() -> "Toque para opções do canal"
            downloaded > 0 ->
                "${allVideos.size} vídeos • $downloaded baixados"
            else -> "${allVideos.size} vídeos"
        }
        val art = allVideos.firstOrNull()
        val image = bannerImage
        if (art != null && image != null) {
            image.visibility = View.VISIBLE
            loadThumbnail(art, image)
        } else {
            image?.visibility = View.GONE
        }
    }

    override fun onBackPressed() {
        if (selectionMode) {
            setSelectionMode(false)
        } else {
            // Voltar previsível: de Baixar volta para Músicas.
            TopNav.goLibrary(this, NavDest.MUSICAS)
        }
    }

    /**
     * 1.13.0: tocar num resultado da busca abre o player completo
     * em streaming, com a fila sendo os resultados visíveis.
     */
    private fun openStreamPlayer(row: ChannelVideo) {
        val rows = visibleRows()
        val start = rows.indexOfFirst {
            it.video.videoId == row.video.videoId
        }.coerceAtLeast(0)
        StreamQueueHolder.items = rows.map {
            StreamQueueItem(
                videoId = it.video.videoId,
                title = it.video.title,
                channelId = it.channel.id,
                channelName = it.channel.displayName
            )
        }
        StreamQueueHolder.startIndex = start
        closePreview()
        Anim.startActivityFade(
            this, Intent(this, StreamPlayerActivity::class.java)
        )
    }

    /**
     * Opções de Baixar pelos canais atrás da engrenagem, em tela
     * cheia no mesmo padrão das Configurações (1.11.1): seções,
     * valor abaixo do título e "?" nas opções técnicas.
     */
    /** Resumo curto da fila para a linha da engrenagem (63). */
    private fun queueSummaryText(): String {
        val state = DownloadQueueManager.state
        val pending = try {
            pendingStore.load().size
        } catch (ignored: Throwable) {
            0
        }
        val failed = FailedDownloadStore.load(this).size
        return when {
            state.pausedByUser || DownloadQueueManager.pausedByUser ->
                "Pausada • $pending esperando"
            state.running ->
                "Baixando • ${state.percent}% • $pending na fila"
            state.pausedWifi -> "Esperando Wi-Fi • $pending na fila"
            pending > 0 -> "$pending esperando"
            failed > 0 -> "$failed com falha"
            else -> "Nada baixando"
        }
    }

    /**
     * 63: fila de downloads visível — baixando agora (%), esperando
     * e falhas, com pausar/continuar a fila, cancelar item, mandar
     * para a frente e tentar de novo. Atualiza ao vivo enquanto
     * aberta, sem fechar/reabrir.
     */
    private fun showQueueDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(16))
        }
        val scroll = ScrollView(this).apply { addView(content) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Fila de downloads")
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .create()

        fun smallButton(label: String, primary: Boolean, action: () -> Unit): Button {
            val button = if (primary) {
                dlPrimaryButton(label)
            } else {
                dlSecondaryButton(label)
            }
            button.textSize = 12.5f
            button.minWidth = 0
            button.minimumWidth = 0
            button.maxLines = 1
            button.ellipsize = android.text.TextUtils.TruncateAt.END
            button.setPadding(dp(8), 0, dp(8), 0)
            button.setOnClickListener { action() }
            return button
        }

        fun sectionTitle(text: String) {
            content.addView(
                dlSection(text, 14.5f).apply {
                    setPadding(0, dp(14), 0, dp(6))
                }
            )
        }

        fun itemRow(
            title: String,
            subtitle: String,
            buttons: List<Button>
        ) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = dlCard()
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            card.addView(dlBody(title, 14f, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            if (subtitle.isNotBlank()) {
                card.addView(dlCaption(subtitle, 12.5f).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(3), 0, 0)
                })
            }
            if (buttons.isNotEmpty()) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                buttons.forEachIndexed { index, button ->
                    row.addView(
                        button,
                        LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                            if (index < buttons.size - 1) marginEnd = dp(8)
                        }
                    )
                }
                card.addView(row)
            }
            content.addView(
                card,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            )
        }

        fun formatLabel(item: PendingDownload): String =
            if (item.isAudio) "MP3" else "MP4"

        fun build() {
            content.removeAllViews()
            val state = DownloadQueueManager.state
            val pending = try {
                pendingStore.load()
            } catch (ignored: Throwable) {
                emptyList()
            }
            val failed = FailedDownloadStore.load(this)
            val paused = state.pausedByUser ||
                DownloadQueueManager.loadPaused(this)

            // Pausar/continuar a fila inteira.
            if (pending.isNotEmpty() || state.running) {
                content.addView(
                    if (paused) {
                        smallButton("Continuar fila", true) {
                            DownloadQueueManager.resumeQueue(this)
                            toast("Fila retomada ☀️")
                            build()
                        }
                    } else {
                        smallButton("Pausar fila", false) {
                            DownloadQueueManager.pauseQueue(this)
                            toast(
                                "Fila pausada — continua de onde parou " +
                                    "quando você retomar"
                            )
                            build()
                        }
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
                    ).apply { topMargin = dp(8) }
                )
                if (paused) {
                    content.addView(
                        dlCaption(
                            "Pausada por você: nada baixa até tocar " +
                                "em Continuar fila.",
                            12.5f
                        ).apply { setPadding(0, dp(6), 0, 0) }
                    )
                } else if (state.pausedWifi) {
                    content.addView(
                        dlCaption(
                            "Só Wi-Fi ligado: a fila espera o Wi-Fi voltar 📶",
                            12.5f
                        ).apply { setPadding(0, dp(6), 0, 0) }
                    )
                }
            }

            val current = state.current
            if (state.running && current != null) {
                sectionTitle("Baixando agora")
                itemRow(
                    cleanTitle(current.title, current.channelName)
                        .ifBlank { current.title },
                    "${formatLabel(current)} • ${state.stage} " +
                        "${state.percent}%",
                    listOf(
                        smallButton("Cancelar", false) {
                            DownloadQueueManager.cancelItem(
                                this, current.videoId, current.isAudio
                            )
                            toast("Cancelando…")
                            build()
                        }
                    )
                )
                content.addView(
                    ProgressBar(
                        this, null,
                        android.R.attr.progressBarStyleHorizontal
                    ).apply {
                        max = 100
                        progress = state.percent.coerceIn(0, 100)
                        progressDrawable = getDrawable(R.drawable.progress_bar)
                        minimumHeight = dp(6)
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                )
            }

            val waiting = pending.filterNot { item ->
                state.running && current != null &&
                    item.videoId == current.videoId &&
                    item.isAudio == current.isAudio
            }
            if (waiting.isNotEmpty()) {
                sectionTitle("Esperando (${waiting.size})")
                for ((index, item) in waiting.withIndex()) {
                    itemRow(
                        cleanTitle(item.title, item.channelName)
                            .ifBlank { item.title },
                        "${formatLabel(item)}" +
                            if (item.channelName.isNotBlank()) {
                                " • ${item.channelName}"
                            } else {
                                ""
                            },
                        listOf(
                            smallButton("Para a frente", index == 0) {
                                DownloadQueueManager.moveToFront(
                                    this, item.videoId, item.isAudio
                                )
                                build()
                            },
                            smallButton("Cancelar", false) {
                                DownloadQueueManager.cancelItem(
                                    this, item.videoId, item.isAudio
                                )
                                updatePendingBanner()
                                build()
                            }
                        )
                    )
                }
            }

            if (failed.isNotEmpty()) {
                sectionTitle("Falhou (${failed.size})")
                for (entry in failed) {
                    val item = entry.item
                    itemRow(
                        cleanTitle(item.title, item.channelName)
                            .ifBlank { item.title },
                        "${formatLabel(item)} • ${entry.error}",
                        listOf(
                            smallButton("Tentar de novo", true) {
                                FailedDownloadStore.remove(
                                    this, item.videoId, item.isAudio
                                )
                                enqueueDownloads(
                                    listOf(item.copy(attempts = 0))
                                )
                                build()
                            },
                            smallButton("Descartar", false) {
                                FailedDownloadStore.remove(
                                    this, item.videoId, item.isAudio
                                )
                                build()
                            }
                        )
                    )
                }
                content.addView(
                    smallButton("Limpar falhas", false) {
                        FailedDownloadStore.clear(this)
                        build()
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(44)
                    ).apply { topMargin = dp(10) }
                )
            }

            if (!state.running && waiting.isEmpty() && failed.isEmpty()) {
                content.addView(
                    dlCaption(
                        "Nada na fila agora. Quando você baixar algo, " +
                            "o andamento aparece aqui.",
                        13.5f
                    ).apply { setPadding(0, dp(16), 0, dp(8)) }
                )
            }
        }

        // Atualiza ao vivo (progresso/fim) sem reconstruir à toa:
        // só quando muda o item, o % ou o tamanho da fila.
        var lastSignature = ""
        val listener: (DownloadQueueManager.State) -> Unit = { state ->
            mainHandler.post {
                if (!dialog.isShowing) return@post
                val signature = listOf(
                    state.running, state.current?.videoId,
                    state.current?.isAudio, state.percent,
                    state.queued, state.pausedByUser, state.pausedWifi
                ).joinToString("|")
                if (signature != lastSignature) {
                    lastSignature = signature
                    build()
                }
            }
        }
        dialog.setOnDismissListener {
            DownloadQueueManager.removeListener(listener)
        }
        build()
        DownloadQueueManager.addListener(listener)
        Anim.applyAlertMotion(dialog)
        dialog.show()
    }

    /**
     * Aparência do Baixar (1.15.1 separada; 1.16.0 granular): tela
     * própria nas configurações da seção de downloads — fora da
     * Aparência principal. Prévia fixa no topo, temas prontos que
     * preenchem as opções e cada opção ajustável do mesmo jeito que
     * na tela principal. Mudar uma opção aplica na hora (a tela
     * Baixar atrás reconstrói preservando modo, busca, resultados,
     * canal e rolagem), a prévia atualiza e a rolagem desta tela
     * não sobe ao topo: a linha alterada é a âncora.
     */
    /** Menu em tela inteira (2.12.0) a partir da tela Baixar. */
    private fun showAppMenu() {
        AppMenu.show(
            this, MenuAction.BAIXAR,
            extraLabel = "Opções do Baixar",
            extraDescription =
                "Aparência, qualidade, fila e ferramentas desta tela",
            onExtra = { showDownloadOptions() }
        ) { action ->
            when (action) {
                MenuAction.TEMAS -> ThemesUi.show(this) {
                    val newDl = AppearanceStore.load(this)
                        .effectiveDownload()
                    applyDownloadAppearance(newDl, force = true)
                }
                MenuAction.PERSONALIZACAO ->
                    AppearanceUi.show(this) { dirty ->
                        if (dirty) {
                            val newDl = AppearanceStore.load(this)
                                .effectiveDownload()
                            applyDownloadAppearance(newDl, force = true)
                            recreate()
                        }
                    }
                // 2.11.0: "Configuracoes" do menu abre as
                // Configuracoes gerais (mesmo destino de Musicas);
                // as opcoes do Baixar ficam no item extra do menu.
                MenuAction.CONFIGURACOES -> {
                    val intent = Intent(this, MainActivity::class.java)
                        .putExtra(
                            MainActivity.EXTRA_MENU_ACTION,
                            action.name
                        )
                        .addFlags(
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    Anim.startActivityNoTransition(this, intent)
                }
                MenuAction.NOTIFICACOES -> Anim.startActivityFade(
                    this,
                    Intent(this, NotificationsActivity::class.java)
                )
                MenuAction.BIBLIOTECA ->
                    TopNav.goLibrary(this, NavDest.MUSICAS)
                MenuAction.BAIXAR -> Unit
                MenuAction.PLAYLISTS ->
                    TopNav.goLibrary(this, NavDest.PLAYLISTS)
                MenuAction.ARMAZENAMENTO,
                MenuAction.SOBRE -> {
                    val intent = Intent(this, MainActivity::class.java)
                        .putExtra(
                            MainActivity.EXTRA_MENU_ACTION, action.name
                        )
                        .addFlags(
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    Anim.startActivityNoTransition(this, intent)
                }
            }
        }
    }

    private fun showDownloadAppearance(onDone: () -> Unit = {}) {
        lateinit var screen: SettingsUi.Screen
        val previewHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun refreshPreview() {
            previewHolder.removeAllViews()
            previewHolder.addView(
                AppearanceUi.downloadAppearancePreview(this, dl)
            )
        }

        fun build(anchorLabel: String? = null) {
            val scrollY = screen.scroll.scrollY
            val anchorTop = anchorLabel?.let {
                SettingsUi.findRowTop(screen.content, it)
            }
            refreshPreview()
            val content = screen.content
            content.removeAllViews()

            fun changed(
                anchor: String,
                newDl: DownloadAppearance,
                announce: String? = null
            ) {
                applyDownloadAppearance(newDl, announce)
                build(anchor)
            }
            fun adjust(
                anchor: String,
                change: (DownloadAppearance) -> DownloadAppearance
            ) {
                changed(anchor, dl.customized(change))
            }
            // Linhas agrupadas em seções de verdade: os helpers
            // abaixo escrevem no cartão da seção atual.
            var currentCard: LinearLayout? = null
            fun section(label: String) {
                currentCard = SettingsUi.section(this, content, label)
            }
            fun choiceRow(
                title: String,
                values: List<String>,
                labels: List<String>,
                current: String,
                helpKey: String? = null,
                dialogLabels: List<String> = labels,
                change: (DownloadAppearance, String) -> DownloadAppearance
            ) {
                SettingsUi.row(
                    this, currentCard ?: content, title,
                    DownloadAppearance.labelOf(values, labels, current),
                    helpKey = helpKey
                ) {
                    val checked = values.indexOf(current).coerceAtLeast(0)
                    HelpUi.choiceDialog(
                        this, title, helpKey, dialogLabels, checked
                    ) { which ->
                        adjust(title) { d -> change(d, values[which]) }
                    }
                }
            }
            fun switchRow(
                title: String,
                value: String?,
                checked: Boolean,
                helpKey: String? = null,
                change: (DownloadAppearance, Boolean) -> DownloadAppearance
            ) {
                SettingsUi.switchRow(
                    this, currentCard ?: content, title, value,
                    checked = checked, helpKey = helpKey
                ) { isChecked ->
                    adjust(title) { d -> change(d, isChecked) }
                }
            }

            section("Temas do aplicativo")
            SettingsUi.row(
                this, currentCard ?: content, "Meus temas",
                if (AppThemeStore.savedThemes(this).isEmpty()) {
                    "Salve seu visual atual como um tema próprio"
                } else {
                    AppThemeStore.savedThemes(this).size
                        .toString() + " tema(s) salvo(s) por você"
                },
                helpKey = "temas_app"
            ) {
                ThemesUi.show(this) {
                    val newDl = AppearanceStore.load(this)
                        .effectiveDownload()
                    applyDownloadAppearance(newDl, force = true)
                    build("Meus temas")
                }
            }
            if (dl.isCustom) {
                SettingsUi.row(
                    this, currentCard ?: content, "✓ Personalizado",
                    "Seu visual, montado nas opções abaixo • em uso",
                    helpKey = "tema_baixar"
                ) {
                    toast("Personalizado: ajuste qualquer opção abaixo ☀️")
                }
            }

            section("Layout")
            choiceRow(
                "Layout da lista",
                DownloadAppearance.LAYOUTS,
                DownloadAppearance.LAYOUT_LABELS,
                dl.layout, helpKey = "baixar_layout",
                dialogLabels = DownloadAppearance.LAYOUT_LABELS.mapIndexed {
                    i, label ->
                    label + " — " +
                        DownloadAppearance.LAYOUT_DESCRIPTIONS[i]
                }
            ) { d, v -> d.copy(layout = v) }
            choiceRow(
                "Estilo do cartão",
                DownloadAppearance.CARD_STYLES,
                DownloadAppearance.CARD_LABELS,
                dl.cardStyle, helpKey = "baixar_cartao"
            ) { d, v -> d.copy(cardStyle = v) }
            choiceRow(
                "Densidade e espaçamento",
                DownloadAppearance.DENSITIES,
                DownloadAppearance.DENSITY_LABELS,
                dl.density, helpKey = "baixar_densidade"
            ) { d, v -> d.copy(density = v) }
            choiceRow(
                "Linhas do título",
                DownloadAppearance.TITLE_LINES.map { it.toString() },
                DownloadAppearance.TITLE_LINES_LABELS,
                dl.titleLines.toString()
            ) { d, v -> d.copy(titleLines = v.toIntOrNull() ?: 2) }

            // 2.11.0: estilo dos canais tinha desenho e ajuda,
            // mas nenhuma tela para escolher.
            choiceRow(
                "Estilo dos canais",
                DownloadAppearance.CHANNEL_STYLES,
                DownloadAppearance.CHANNEL_LABELS,
                dl.channelStyle, helpKey = "baixar_canais"
            ) { d, v -> d.copy(channelStyle = v) }

            section("Botões")
            choiceRow(
                "Botões de ação",
                DownloadAppearance.ACTIONS,
                DownloadAppearance.ACTIONS_LABELS,
                dl.actions, helpKey = "baixar_botoes",
                dialogLabels = DownloadAppearance.ACTIONS_LABELS.mapIndexed {
                    i, label ->
                    label + " — " +
                        DownloadAppearance.ACTIONS_DESCRIPTIONS[i]
                }
            ) { d, v -> d.copy(actions = v) }

            section("O que aparece")
            switchRow(
                "Visualizações e data", null, dl.showMeta,
                helpKey = "baixar_mostrar"
            ) { d, v -> d.copy(showMeta = v) }
            switchRow("Duração do vídeo", null, dl.showDuration) { d, v ->
                d.copy(showDuration = v)
            }
            switchRow(
                "Selos (NOVO, ✓ MP3, Já tem)", null, dl.showBadges
            ) { d, v -> d.copy(showBadges = v) }
            switchRow(
                "Canal em destaque", null, dl.showBanner
            ) { d, v -> d.copy(showBanner = v) }
            switchRow(
                "Título sobre a miniatura",
                "Nos cards grandes e na grade, o título fica " +
                    "sobre a arte (estilo Cinema)",
                dl.titleOverThumb, helpKey = "baixar_mostrar"
            ) { d, v -> d.copy(titleOverThumb = v) }
            switchRow("Seta de voltar no topo", null, dl.showBack) { d, v ->
                d.copy(showBack = v)
            }
            val bgValues = listOf("seguir") +
                SolTheme.BACKGROUNDS.map { it.id }
            val bgLabels = listOf("Seguir o aplicativo") +
                SolTheme.BACKGROUNDS.map {
                    if (it.id == DownloadAppearance.BACKGROUND_CLARO ||
                        it.id == DownloadAppearance.BACKGROUND_VIDRO
                    ) {
                        it.label + " (só na área Baixar)"
                    } else {
                        it.label
                    }
                }
            choiceRow(
                "Cor do fundo", bgValues, bgLabels,
                dl.backgroundId.ifEmpty { "seguir" },
                helpKey = "baixar_cor"
            ) { d, v ->
                d.copy(backgroundId = if (v == "seguir") "" else v)
            }

            section("Restaurar")
            SettingsUi.row(
                this, currentCard ?: content,
                "Voltar ao padrão da área Baixar",
                "Clássico de sempre, sem mexer na Aparência " +
                    "principal nem nos seus dados"
            ) {
                AlertDialog.Builder(this)
                    .setTitle("Voltar ao padrão da área Baixar?")
                    .setMessage(
                        "Só o visual da área de downloads volta ao " +
                            "Clássico. A Aparência principal, canais, " +
                            "músicas e downloads não mudam."
                    )
                    .setPositiveButton("Voltar ao padrão") { _, _ ->
                        changed(
                            "Voltar ao padrão da área Baixar",
                            DownloadAppearance.default(),
                            announce = "Área Baixar no padrão ☀️"
                        )
                    }
                    .setNegativeButton("Cancelar", null)
                    .showMotion()
            }

            content.addView(
                dlPrimaryButton("Pronto") { screen.dialog.dismiss() },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
                ).apply { topMargin = dp(24) }
            )
            SettingsUi.restoreScroll(
                screen, scrollY, anchorLabel, anchorTop
            )
        }

        screen = SettingsUi.fullScreen(
            this, "Aparência do Baixar",
            "Prévia fixa no topo — monte do seu jeito, sem sair daqui"
        ) { onDone() }
        // Fixa a prévia entre o cabeçalho e a área rolável.
        val root = screen.scroll.parent as? LinearLayout
        if (root != null) {
            val index = root.indexOfChild(screen.scroll)
            root.addView(
                previewHolder, index,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(4)
                }
            )
        } else {
            screen.content.addView(previewHolder)
        }
        build()
    }

    /**
     * Aplica um visual novo da área Baixar preservando modo, busca,
     * resultados, canal e rolagem da lista (1.15.0; 1.16.0 para
     * qualquer combinação de opções).
     */
    private fun applyDownloadAppearance(
        newDl: DownloadAppearance,
        announce: String? = null,
        force: Boolean = false
    ) {
        val target = newDl.normalized()
        if (target == dl && !force) return
        val wasGrid = dl.isGrid
        val firstVisible = if (::listView.isInitialized) {
            listView.firstVisiblePosition
        } else {
            0
        }
        val topOffset = if (::listView.isInitialized &&
            listView.childCount > 0
        ) {
            listView.getChildAt(0).top
        } else {
            0
        }
        dl = target
        AppearanceStore.save(
            this,
            AppearanceStore.load(this).copy(download = dl)
        )
        setContentView(buildLayoutSafe())
        rebuildChannelChips()
        updateModeButtons()
        chipsScrollView.visibility =
            if (youtubeMode) View.GONE else View.VISIBLE
        channelsHeaderView?.visibility =
            if (youtubeMode) View.GONE else View.VISIBLE
        scopeBlockView.visibility =
            if (youtubeMode) View.GONE else View.VISIBLE
        filterBlockView.visibility =
            if (youtubeMode) View.GONE else View.VISIBLE
        ytHistoryBlockView.visibility =
            if (youtubeMode) View.VISIBLE else View.GONE
        ytHistoryRow.visibility =
            if (youtubeMode) View.VISIBLE else View.GONE
        suppressSearchWatcher = true
        searchInput.setText(modeTerms.termFor(youtubeMode))
        searchInput.setSelection(searchInput.text?.length ?: 0)
        suppressSearchWatcher = false
        searchInput.hint = if (youtubeMode) {
            "Buscar música no YouTube…"
        } else if (searchAllChannels) {
            "Buscar em todos os canais…"
        } else {
            "Buscar nos vídeos do canal…"
        }
        rebuildYtHistoryChips()
        updateScopeButtons()
        updateFilterButtons()
        updateShortsChips()
        updateNewButton()
        updatePendingBanner()
        updateDownloadBanner(DownloadQueueManager.state)
        refreshList()
        val effective = dl
        listView.post {
            val position = when {
                effective.isGrid && !wasGrid -> firstVisible / 2
                !effective.isGrid && wasGrid -> firstVisible * 2
                else -> firstVisible
            }
            listView.setSelectionFromTop(position, topOffset)
        }
        lastAppliedAccent = SolTheme.accent
        if (announce != null && effective == target) toast(announce)
    }

    private fun showDownloadOptions() {
        lateinit var screen: SettingsUi.Screen

        fun build() {
            val scrollY = screen.scroll.scrollY
            val content = screen.content
            content.removeAllViews()
            fun refresh() = build()

            val appearance = SettingsUi.section(this, content, "Aparência")
            SettingsUi.row(
                this, appearance, "Aparência do Baixar",
                dl.summaryLabel(), helpKey = "tema_baixar"
            ) { showDownloadAppearance { refresh() } }

            val actions = SettingsUi.section(this, content, "Nesta tela")
            SettingsUi.row(this, actions, "Atualizar") {
                screen.dialog.dismiss()
                if (searchAllChannels && filterText.isNotBlank()) {
                    runAllChannelSearch(forceRefresh = true)
                } else {
                    refreshFromNetwork(manual = true)
                }
            }
            SettingsUi.row(
                this, actions, "Painel dos canais",
                helpKey = "painel_canais"
            ) { showChannelPanel() }
            SettingsUi.row(this, actions, "Selecionar vários") {
                screen.dialog.dismiss()
                setSelectionMode(true)
            }
            SettingsUi.row(
                this, actions, "Fila de downloads",
                queueSummaryText(), helpKey = "fila_downloads"
            ) { showQueueDialog() }

            val quality = SettingsUi.section(this, content, "Qualidade")
            SettingsUi.row(
                this, quality, "Qualidade do áudio",
                DownloadQuality.audioLabel(SolSettings.audioQuality(this)),
                helpKey = "qualidade_audio"
            ) { showQualityChooser(audio = true) { refresh() } }
            SettingsUi.row(
                this, quality, "Qualidade do vídeo",
                "MP4 " + DownloadQuality.videoLabel(
                    SolSettings.videoQuality(this)
                ),
                helpKey = "qualidade_video"
            ) { showQualityChooser(audio = false) { refresh() } }

            val network = SettingsUi.section(this, content, "Rede")
            SettingsUi.switchRow(
                this, network, "Baixar só no Wi-Fi",
                checked = SolSettings.wifiOnly(this),
                helpKey = "wifi"
            ) { enabled ->
                SolSettings.setWifiOnly(this, enabled)
                if (searchAllChannels && filterText.isNotBlank()) {
                    runAllChannelSearch()
                }
                toast(
                    if (enabled) {
                        "Só Wi-Fi ligado: downloads esperam o Wi-Fi 📶"
                    } else {
                        "Só Wi-Fi desligado: baixa em qualquer internet"
                    }
                )
            }
            SettingsUi.row(
                this, network, "Testar conexão",
                helpKey = "testar_conexao"
            ) { runConnectionTest() }
            SettingsUi.row(
                this, network, "Último log", helpKey = "ultimo_log"
            ) { showLastLog() }

            SettingsUi.restoreScroll(screen, scrollY)
        }

        screen = SettingsUi.fullScreen(
            this, "Opções de download",
            "Toque no ? para entender cada opção"
        )
        build()
    }

    /** 1.11.0 (47): escolha única de qualidade, salva na hora. */
    private fun showQualityChooser(
        audio: Boolean,
        onDone: () -> Unit = {}
    ) {
        if (audio) {
            val current = DownloadQuality.AUDIO_OPTIONS
                .indexOf(SolSettings.audioQuality(this))
                .coerceAtLeast(0)
            HelpUi.choiceDialog(
                this, "Qualidade do áudio", "qualidade_audio",
                DownloadQuality.AUDIO_LABELS, current
            ) { which ->
                SolSettings.setAudioQuality(
                    this, DownloadQuality.AUDIO_OPTIONS[which]
                )
                toast(
                    "Áudio: " + DownloadQuality.AUDIO_LABELS[which] + " ✓"
                )
                onDone()
            }
        } else {
            val current = DownloadQuality.VIDEO_OPTIONS
                .indexOf(SolSettings.videoQuality(this))
                .coerceAtLeast(0)
            HelpUi.choiceDialog(
                this, "Qualidade do vídeo", "qualidade_video",
                DownloadQuality.VIDEO_LABELS, current
            ) { which ->
                SolSettings.setVideoQuality(
                    this, DownloadQuality.VIDEO_OPTIONS[which]
                )
                toast(
                    "Vídeo: MP4 " +
                        DownloadQuality.VIDEO_LABELS[which] + " ✓"
                )
                onDone()
            }
        }
    }

    private fun setStatus(text: String) {
        mainHandler.post { statusText.text = text }
    }

    // ---------- Só Wi-Fi + fila pendente (1.5.0) ----------
    private fun isOnWifi(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE)
                as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } catch (ignored: Throwable) {
            false
        }
    }

    private fun wifiBlocked(): Boolean =
        WifiPolicy.shouldBlock(SolSettings.wifiOnly(this), isOnWifi())

    private fun updatePendingBanner() {
        if (!::pendingBar.isInitialized) return
        mainHandler.post {
            val pending = try { pendingStore.load() } catch (ignored: Throwable) {
                emptyList()
            }
            if (pending.isEmpty() || DownloadQueueManager.state.running) {
                pendingBar.visibility = View.GONE
            } else {
                pendingText.text = if (pending.size == 1) {
                    "1 download pendente"
                } else {
                    "${pending.size} downloads pendentes"
                }
                pendingBar.visibility = View.VISIBLE
            }
        }
    }

    // ---- 1.11.0 (47/49): qualidade atual e regras por canal ----

    private fun currentAudioQuality(): String = SolSettings.audioQuality(this)

    private fun currentVideoQuality(): Int = SolSettings.videoQuality(this)

    private fun rulesForChannel(channelId: String): ChannelRules =
        ChannelRulesStore(this).rulesFor(channelId)

    /**
     * Formato do lote DESTE canal (49): a regra do canal manda
     * ("video" -> MP4, "audio" -> MP3); sem regra, vale [fallback]
     * (a escolha da tela / o padrão do Baixar novos).
     */
    private fun preferredIsAudio(channel: ChannelInfo?, fallback: Boolean): Boolean {
        if (channel == null) return fallback
        return when (rulesForChannel(channel.id).preferredFormat) {
            "video" -> false
            "audio" -> true
            else -> fallback
        }
    }

    /** "3 pulado(s) pelas regras: 2 Short, 1 mais de 10 min" ou "". */
    private fun skippedByRulesNote(
        skipped: List<Pair<VideoItem, String>>
    ): String {
        if (skipped.isEmpty()) return ""
        val byReason = skipped.groupingBy { it.second }.eachCount()
            .entries.sortedByDescending { it.value }
            .joinToString(", ") { "${it.value} ${it.key}" }
        return "${skipped.size} pulado(s) pelas regras do canal: $byReason."
    }

    private fun pendingFor(
        items: List<VideoItem>,
        isAudio: Boolean,
        channel: ChannelInfo?
    ): List<PendingDownload> = items.map { item ->
        PendingDownload(
            videoId = item.videoId,
            title = item.title,
            isAudio = isAudio,
            channelId = channel?.id ?: "",
            channelName = channel?.displayName ?: "",
            audioQuality = currentAudioQuality(),
            videoQuality = currentVideoQuality()
        )
    }

    private fun resumePending() {
        val pending = pendingStore.load()
        if (pending.isEmpty()) {
            updatePendingBanner()
            return
        }
        if (wifiBlocked()) {
            toast("Só Wi-Fi ligado e sem Wi-Fi agora 📶 " +
                "A fila fica guardada até o Wi-Fi voltar.")
            return
        }
        withStoragePermission {
            DownloadQueueManager.resumeIfPending(this)
            toast("Baixando em segundo plano ☀️")
            updatePendingBanner()
        }
    }

    /**
     * 1.10.0: enfileira e volta na hora. Nada de diálogo modal — o
     * serviço baixa em segundo plano, a faixa no topo mostra o
     * progresso e a central guarda o aviso quando terminar.
     * [extraNote] entra no mesmo aviso (ex.:
     * quantos o lote pulou pelas regras do canal). Devolve quantos
     * entraram de fato na fila (repetidos da fila não contam).
     */
    private fun enqueueDownloads(
        items: List<PendingDownload>,
        extraNote: String = ""
    ): Int {
        if (items.isEmpty()) return 0
        val added = DownloadQueueManager.enqueue(this, items)
        updatePendingBanner()
        val base = when {
            wifiBlocked() ->
                "Só Wi-Fi ligado e sem Wi-Fi agora 📶 " +
                    "Guardei na fila — baixa quando o Wi-Fi voltar."
            added == 0 -> "Já está na fila de download"
            items.size == 1 ->
                "Baixando em segundo plano ☀️ " +
                    "Pode usar o app enquanto isso."
            else ->
                "${items.size} downloads em segundo plano ☀️ " +
                    "Pode usar o app enquanto isso."
        }
        toast(if (extraNote.isBlank()) base else "$base $extraNote")
        return added
    }

    private fun updateDownloadBanner(state: DownloadQueueManager.State) {
        if (!::downloadBanner.isInitialized) return
        val current = state.current
        if (!state.running || current == null) {
            downloadBanner.visibility = View.GONE
            return
        }
        val name = cleanTitle(current.title, current.channelName)
            .ifBlank { current.title }
        downloadBannerText.text =
            "⬇ $name — ${state.stage} ${state.percent}%" +
                if (state.queued > 0) " • mais ${state.queued} na fila" else ""
        downloadBannerBar.progress = state.percent.coerceIn(0, 100)
        downloadBanner.visibility = View.VISIBLE
    }

    // ---------- filtro rápido + ordenação (1.11.2) ----------

    private fun setListFilter(filter: DownloadListFilter) {
        if (listFilter == filter) return
        listFilter = filter
        getSharedPreferences("download_list", MODE_PRIVATE).edit()
            .putString("filter", filter.name).apply()
        updateFilterButtons()
        refreshList()
    }

    private fun toggleListSort() {
        listSort = if (listSort == DownloadListSort.RECENTES) {
            DownloadListSort.MAIS_VISTOS
        } else {
            DownloadListSort.RECENTES
        }
        getSharedPreferences("download_list", MODE_PRIVATE).edit()
            .putString("sort", listSort.name).apply()
        updateFilterButtons()
        refreshList()
        toast(
            if (listSort == DownloadListSort.MAIS_VISTOS) {
                "Ordenado por mais vistos"
            } else {
                "Ordenado por recentes"
            }
        )
    }

    /** Liga/desliga o Sem Shorts (guardado) e atualiza a lista. */
    private fun setHideShorts(on: Boolean) {
        if (hideShorts == on) return
        hideShorts = on
        getSharedPreferences("download_list", MODE_PRIVATE).edit()
            .putBoolean("hide_shorts", on).apply()
        updateShortsChips()
        refreshList()
        updateNewButton()
        toast(
            if (on) "Shorts escondidos da lista"
            else "Shorts de volta na lista"
        )
    }

    /**
     * Botão de filtros fechado (2.9.3): mostra o MODO sempre
     * ("Filtros · Meus canais" / "Filtros · YouTube") mais o
     * que estiver ativo, sem cortar.
     */
    private fun updateFiltersButtonSummary() {
        if (!::filtersButton.isInitialized) return
        val extras = mutableListOf<String>()
        if (!youtubeMode && searchAllChannels) {
            extras.add("Todos os canais")
        }
        if (!youtubeMode && listFilter != DownloadListFilter.TODOS) {
            extras.add(listFilter.label)
        }
        if (!hideShorts) extras.add("Com Shorts")
        if (!youtubeMode &&
            listSort == DownloadListSort.MAIS_VISTOS
        ) {
            extras.add(listSort.label)
        }
        val mode = if (youtubeMode) "YouTube" else "Meus canais"
        filtersButton.text = "Filtros · " + mode +
            if (extras.isEmpty()) {
                ""
            } else {
                " • " + extras.joinToString(" • ")
            }
        val highlighted = youtubeMode || extras.isNotEmpty()
        filtersButton.background = if (!highlighted) {
            NeoUi.pill(this, false, accent, surface2)
        } else {
            dlPill()
        }
        filtersButton.setTextColor(
            if (!highlighted) textPrimary
            else 0xFFFFFFFF.toInt()
        )
        filtersButton.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(
                if (!highlighted) accent
                else 0xFFFFFFFF.toInt()
            )
        filtersButton.contentDescription =
            "Abrir filtros de " + mode + ". Ativo agora: " +
                if (extras.isEmpty()) {
                    "canal atual, todos os vídeos, sem Shorts"
                } else {
                    extras.joinToString(", ")
                }
    }

    /** Painel de filtros: abre, ajusta e fecha sem perder nada. */
    private fun showFiltersPanel() {
        if (!::filtersPanel.isInitialized) return
        (filtersPanel.parent as? ViewGroup)?.removeView(filtersPanel)
        val scroll = android.widget.ScrollView(this).apply {
            addView(filtersPanel)
        }
        filtersDialog = AlertDialog.Builder(this)
            .setTitle(
                if (youtubeMode) "Filtros · YouTube"
                else "Filtros · Meus canais"
            )
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .setOnDismissListener {
                filtersDialog = null
                (filtersPanel.parent as? ViewGroup)
                    ?.removeView(filtersPanel)
                updateFiltersButtonSummary()
            }
            .showMotion()
    }

    private fun updateShortsChips() {
        fun style(button: Button?) {
            if (button == null) return
            button.text = if (hideShorts) "✓ Sem Shorts" else "Sem Shorts"
            button.background = if (hideShorts) {
                dlPill()
            } else {
                NeoUi.pill(this@DownloadActivity, false, accent, surface2)
            }
            button.setTextColor(if (hideShorts) 0xFFFFFFFF.toInt() else textPrimary)
            button.typeface = Typeface.create(
                Typeface.DEFAULT,
                if (hideShorts) Typeface.BOLD else Typeface.NORMAL
            )
        }
        style(shortsChip)
        style(ytShortsChip)
        updateFiltersButtonSummary()
    }

    private fun updateFilterButtons() {
        fun style(button: Button, selected: Boolean) {
            button.background = if (selected) {
                dlPill()
            } else {
                NeoUi.pill(this@DownloadActivity, false, accent, surface2)
            }
            button.setTextColor(if (selected) 0xFFFFFFFF.toInt() else textPrimary)
            button.typeface = Typeface.create(
                Typeface.DEFAULT,
                if (selected) Typeface.BOLD else Typeface.NORMAL
            )
        }
        for ((filter, button) in filterButtons) {
            style(button, filter == listFilter)
        }
        if (::sortButton.isInitialized) {
            sortButton.text = "⇅ " + listSort.label
            style(sortButton, listSort == DownloadListSort.MAIS_VISTOS)
        }
        updateShortsChips()
        updateFiltersButtonSummary()
    }

    /** Vídeo novo (selo NOVO) da linha, nos dois modos de busca. */
    private fun isNewRow(row: ChannelVideo): Boolean =
        if (youtubeMode) {
            false
        } else if (searchAllChannels) {
            newIdsByChannel[row.channel.id]
                ?.contains(row.video.videoId) == true
        } else {
            newVideoIdsSession.contains(row.video.videoId)
        }

    private fun refreshPendingKeys() {
        pendingKeys = try {
            pendingStore.load().map { it.videoId to it.isAudio }.toSet()
        } catch (ignored: Throwable) {
            emptySet()
        }
    }

    private fun visibleVideos(): List<VideoItem> =
        if (filterText.isBlank()) allVideos
        else allVideos.filter { it.title.lowercase().contains(filterText) }

    /**
     * Linhas visíveis com canal dono (modo Todos ou canal atual),
     * já com o filtro rápido e a ordenação da 1.11.2 aplicados.
     * A seleção em lote ("Todos") usa esta mesma lista: marca só
     * o que está visível no filtro.
     */
    private fun visibleRows(): List<ChannelVideo> {
        // 1.12.0: resultados do YouTube já vêm ordenados (música
        // primeiro); filtro rápido/ordenação dos canais não se
        // aplicam aqui. 1.12.1: o Sem Shorts vale nos dois modos.
        if (youtubeMode) {
            if (!hideShorts) {
                lastHiddenShorts = 0
                return ytRows
            }
            val (kept, hidden) = DownloadListOps.hideShorts(ytRows) {
                ChannelRulesOps.isShortVideo(it.video)
            }
            lastHiddenShorts = hidden
            return kept
        }
        val base = if (searchAllChannels) {
            allResults
        } else {
            val channel = activeChannel ?: return emptyList()
            visibleVideos().map { ChannelVideo(channel, it) }
        }
        val filtered = DownloadListOps.filter(
            base, listFilter,
            isNew = { isNewRow(it) },
            audioDownloaded = {
                store.isDownloaded(it.video.videoId, isAudio = true)
            },
            videoDownloaded = {
                store.isDownloaded(it.video.videoId, isAudio = false)
            },
            hasEquivalent = {
                equivalentInLibrary(it.video, it.channel) != null
            }
        )
        val sorted = DownloadListOps.sort(
            filtered, listSort,
            publishedAt = { it.video.publishedAt },
            meta = { it.video.meta }
        )
        if (!hideShorts) {
            lastHiddenShorts = 0
            return sorted
        }
        val (kept, hidden) = DownloadListOps.hideShorts(sorted) {
            ChannelRulesOps.isShortVideo(it.video)
        }
        lastHiddenShorts = hidden
        return kept
    }

    private fun refreshList() {
        updateBannerCard()
        val visible = visibleRows()
        adapter.setItems(visible)
        // Canal + quantos vídeos, enxuto; com busca/filtro, mostra
        // quantos sobraram do total.
        val channel = activeChannel
        if (youtubeMode) {
            setStatus(ytStatusText(visible.size))
        } else if (!searchAllChannels && channel != null && allVideos.isNotEmpty()) {
            val shortsNote = if (hideShorts && lastHiddenShorts > 0) {
                " • $lastHiddenShorts Shorts ocultados"
            } else {
                ""
            }
            setStatus(
                if (visible.size == allVideos.size) {
                    "${channel.displayName} • ${allVideos.size} vídeos" +
                        shortsNote
                } else {
                    "${channel.displayName} • ${visible.size} de " +
                        "${allVideos.size} vídeos" + shortsNote
                }
            )
        }
        val empty = visible.isEmpty()
        listView.visibility = if (empty) View.GONE else View.VISIBLE
        emptyContainer.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) {
            when {
                youtubeMode -> {
                    emptyIcon.setImageResource(R.drawable.ic_search)
                    emptyText.text = when {
                        ytSearching ->
                            "Buscando no YouTube…\n" +
                                "Músicas primeiro 🎵"
                        ytError != null ->
                            ytError + "\n\nToque na busca e tente de novo."
                        ytSearched && hideShorts &&
                            lastHiddenShorts > 0 ->
                            "Só Shorts por aqui ($lastHiddenShorts " +
                                "ocultados).\nToque em Sem Shorts " +
                                "para mostrar."
                        ytSearched ->
                            "Nada encontrado no YouTube para " +
                                "\"$ytQuery\".\nTente outro nome."
                        else ->
                            "Busque no YouTube 🎵\n" +
                                "Digite o nome da música ou do artista. " +
                                "Os resultados vêm com preferência por " +
                                "músicas. Use para conteúdo seu ou " +
                                "autorizado."
                    }
                }
                channels.isEmpty() -> {
                    emptyIcon.setImageResource(R.drawable.ic_artist)
                    emptyText.text = "Nenhum canal ainda.\nToque em \"+ Canal\" para adicionar o seu."
                }
                searchAllChannels && filterText.isBlank() -> {
                    emptyIcon.setImageResource(R.drawable.ic_search)
                    emptyText.text = "Digite para buscar nos vídeos de " +
                        "${channels.size} canais."
                }
                searchAllChannels && allSearchRunning -> {
                    emptyIcon.setImageResource(R.drawable.ic_search)
                    emptyText.text = "Buscando em ${channels.size} canais…"
                }
                searchAllChannels -> {
                    emptyIcon.setImageResource(R.drawable.ic_search)
                    emptyText.text = "Nada encontrado para \"$filterText\" " +
                        "em ${channels.size} canais." +
                        if (allSearchWifiNote) {
                            "\nSó Wi-Fi ligado: procurei só no que já " +
                                "estava salvo 📶"
                        } else {
                            ""
                        }
                }
                activeChannel == null -> {
                    emptyIcon.setImageResource(R.drawable.ic_artist)
                    emptyText.text = "Nenhum canal ainda.\nToque em \"+ Canal\" para adicionar o seu."
                }
                hideShorts && lastHiddenShorts > 0 &&
                    allVideos.isNotEmpty() -> {
                    emptyIcon.setImageResource(R.drawable.ic_check)
                    emptyText.text =
                        "Só Shorts por aqui ($lastHiddenShorts " +
                            "ocultados).\nToque em Sem Shorts " +
                            "para mostrar."
                }
                filterText.isNotBlank() -> {
                    emptyIcon.setImageResource(R.drawable.ic_search)
                    emptyText.text = "Nada encontrado para \"$filterText\" neste canal."
                }
                listFilter != DownloadListFilter.TODOS &&
                    allVideos.isNotEmpty() -> {
                    emptyIcon.setImageResource(R.drawable.ic_check)
                    emptyText.text = when (listFilter) {
                        DownloadListFilter.NOVOS ->
                            "Nenhum vídeo novo por aqui.\n" +
                                "Toque em Todos para ver o canal inteiro."
                        DownloadListFilter.NAO_BAIXADOS ->
                            "Você já tem tudo deste canal 🎉\n" +
                                "Toque em Todos para ver a lista inteira."
                        DownloadListFilter.BAIXADOS ->
                            "Nada baixado deste canal ainda.\n" +
                                "Toque em Todos e baixe o primeiro."
                        DownloadListFilter.TODOS -> ""
                    }
                }
                else -> {
                    emptyIcon.setImageResource(R.drawable.ic_music_note)
                    emptyText.text = "Carregando os vídeos…\nSe não aparecer nada, toque na engrenagem e em Atualizar."
                }
            }
        }
        updateNewButton()
    }

    // ---------- 1.12.0 busca no YouTube ----------

    private fun updateModeButtons() {
        if (!::modeChannelsButton.isInitialized) return
        // 2.9.3: fonte sempre como cartões preenchidos — o
        // sublinhado fraco sumiu; selecionado na cor do app.
        fun style(button: Button, selected: Boolean) {
            button.background = if (selected) {
                dlPill()
            } else {
                NeoUi.pill(this@DownloadActivity, false, accent, surface2)
            }
            button.setTextColor(
                if (selected) 0xFFFFFFFF.toInt() else textPrimary
            )
            button.compoundDrawableTintList =
                android.content.res.ColorStateList.valueOf(
                    if (selected) 0xFFFFFFFF.toInt() else accent
                )
            button.paintFlags = button.paintFlags and
                android.graphics.Paint.UNDERLINE_TEXT_FLAG.inv()
            button.typeface = Typeface.create(
                Typeface.DEFAULT,
                if (selected) Typeface.BOLD else Typeface.NORMAL
            )
        }
        style(modeChannelsButton, !youtubeMode)
        style(modeYoutubeButton, youtubeMode)
        filtersDialog?.setTitle(
            if (youtubeMode) "Filtros · YouTube"
            else "Filtros · Meus canais"
        )
        updateFiltersButtonSummary()
    }

    /**
     * Alterna Meus canais <-> Buscar no YouTube. No YouTube somem
     * chips de canais, escopo e filtro rápido (são dos canais);
     * voltar restaura a lista do canal como estava.
     */
    private fun setYoutubeMode(on: Boolean) {
        if (youtubeMode == on) return
        youtubeMode = on
        setSelectionMode(false)
        mainHandler.removeCallbacks(ytDebounce)
        mainHandler.removeCallbacks(allSearchDebounce)
        updateModeButtons()
        chipsScrollView.visibility = if (on) View.GONE else View.VISIBLE
        channelsHeaderView?.visibility =
            if (on) View.GONE else View.VISIBLE
        scopeBlockView.visibility = if (on) View.GONE else View.VISIBLE
        filterBlockView.visibility = if (on) View.GONE else View.VISIBLE
        ytHistoryBlockView.visibility =
            if (on) View.VISIBLE else View.GONE
        ytHistoryRow.visibility = if (on) View.VISIBLE else View.GONE
        updateBannerCard()
        searchInput.hint = if (on) {
            "Buscar música no YouTube…"
        } else if (searchAllChannels) {
            "Buscar em todos os canais…"
        } else {
            "Buscar nos vídeos do canal…"
        }
        // 1.13.1: cada modo guarda o seu termo; trocar de modo não
        // aplica o termo de um no outro (nada de "goku" filtrando
        // o canal). Ao voltar, o termo daquele modo reaparece.
        suppressSearchWatcher = true
        searchInput.setText(modeTerms.termFor(on))
        searchInput.setSelection(searchInput.text?.length ?: 0)
        suppressSearchWatcher = false
        if (on) {
            rebuildYtHistoryChips()
            if (modeTerms.youtubeTerm.isNotBlank() && ytHits.isEmpty() &&
                !ytSearching
            ) {
                runYouTubeSearch()
            } else {
                refreshList()
            }
        } else {
            ytGeneration++
            ytSearching = false
            ytLoadingMore = false
            refreshList()
            updateNewButton()
        }
        // Troca de fonte desliza na direção dos cartões
        // (Meus canais à esquerda, YouTube à direita).
        animateDownloadList(direction = if (on) 1 else -1)
    }

    /** Lista do Baixar deslizando como contêiner inteiro. */
    private fun animateDownloadList(direction: Int) {
        if (!::listView.isInitialized) return
        val target = if (::emptyContainer.isInitialized &&
            emptyContainer.visibility == View.VISIBLE
        ) {
            emptyContainer
        } else {
            listView
        }
        Anim.contentSwap(target, direction)
    }

    private fun ytStatusText(count: Int): String = when {
        ytSearching -> "Buscando no YouTube… músicas primeiro 🎵"
        ytError != null && count == 0 -> "Busca no YouTube"
        count > 0 -> {
            val shortsNote = if (hideShorts && lastHiddenShorts > 0) {
                " • $lastHiddenShorts Shorts ocultados"
            } else {
                ""
            }
            val base = "YouTube • $count resultados • " +
                "músicas primeiro" + shortsNote
            when {
                ytLoadingMore -> "$base • carregando mais…"
                ytSession?.hasMore == true -> "$base • role para mais"
                else -> base
            }
        }
        else -> "Busca no YouTube • músicas primeiro 🎵"
    }

    private fun runYouTubeSearch(recordHistory: Boolean = false) {
        if (!youtubeMode) return
        val term = modeTerms.youtubeTerm
            .replace(Regex("\\s+"), " ").trim()
        if (term.isBlank()) return
        if (wifiBlocked()) {
            // Mesmo Só Wi-Fi dos downloads: sem Wi-Fi, não busca e
            // avisa (não gasta dados móveis escondido).
            ytError = "Só Wi-Fi ligado e sem Wi-Fi agora 📶 " +
                "A busca no YouTube espera o Wi-Fi voltar " +
                "(ou desligue o Só Wi-Fi na engrenagem)."
            ytSearched = true
            ytSearching = false
            refreshList()
            return
        }
        val generation = ++ytGeneration
        ytQuery = term
        ytSearching = true
        ytLoadingMore = false
        ytError = null
        ytSearched = true
        // 1.13.1: digitar (debounce) busca ao vivo sem gravar;
        // só procurar/chip grava no histórico.
        if (recordHistory) saveYtRecentSearch(term)
        refreshList()
        ytExecutor.execute {
            val result = try {
                NewPipeSupport.searchYouTube(term, applicationContext)
            } catch (t: Throwable) {
                if (t is InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed ||
                        generation != ytGeneration || !youtubeMode
                    ) {
                        return@post
                    }
                    ytSearching = false
                    ytHits = emptyList()
                    ytRows = emptyList()
                    ytSession = null
                    ytError = (t as? DownloadException)?.message
                        ?: "Não consegui buscar no YouTube agora. " +
                            "Tente de novo."
                    refreshList()
                }
                return@execute
            }
            mainHandler.post {
                if (isFinishing || isDestroyed ||
                    generation != ytGeneration || !youtubeMode
                ) {
                    return@post
                }
                ytSearching = false
                ytHits = result.hits
                ytRows = result.hits.map { it.toChannelVideo() }
                ytSession = result.session
                ytError = null
                refreshList()
                listView.setSelection(0)
            }
        }
    }

    private fun loadMoreYouTube() {
        if (!youtubeMode || ytSearching || ytLoadingMore) return
        val session = ytSession ?: return
        if (!session.hasMore) return
        if (wifiBlocked()) return
        val generation = ytGeneration
        ytLoadingMore = true
        setStatus(ytStatusText(ytRows.size))
        ytExecutor.execute {
            val result = try {
                NewPipeSupport.moreYouTube(session)
            } catch (t: Throwable) {
                if (t is InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed ||
                        generation != ytGeneration || !youtubeMode
                    ) {
                        return@post
                    }
                    ytLoadingMore = false
                    toast(
                        (t as? DownloadException)?.message
                            ?: "Não consegui carregar mais resultados."
                    )
                    refreshList()
                }
                return@execute
            }
            mainHandler.post {
                if (isFinishing || isDestroyed ||
                    generation != ytGeneration || !youtubeMode
                ) {
                    return@post
                }
                ytLoadingMore = false
                ytHits = appendYtPage(ytHits, result.hits)
                ytRows = ytHits.map { it.toChannelVideo() }
                ytSession = result.session
                refreshList()
            }
        }
    }

    private fun ytRecentSearches(): List<String> =
        getSharedPreferences("youtube_search", MODE_PRIVATE)
            .getString("recent", "")
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?: emptyList()

    private fun saveYtRecentSearch(term: String) {
        val updated = recentSearchAfter(
            ytRecentSearches(), term, record = true
        )
        persistYtRecentSearches(updated)
    }

    private fun persistYtRecentSearches(terms: List<String>) {
        getSharedPreferences("youtube_search", MODE_PRIVATE).edit()
            .putString("recent", terms.joinToString("\n"))
            .apply()
        rebuildYtHistoryChips()
    }

    /** 1.13.1: segurar um chip do histórico: excluir / limpar tudo. */
    private fun showYtHistoryOptions(term: String) {
        AlertDialog.Builder(this)
            .setTitle(term)
            .setItems(
                arrayOf(
                    "Excluir do histórico",
                    "Limpar histórico inteiro"
                )
            ) { _, which ->
                when (which) {
                    0 -> {
                        persistYtRecentSearches(
                            removeRecentSearch(ytRecentSearches(), term)
                        )
                        toast("“$term” saiu do histórico")
                    }
                    1 -> {
                        persistYtRecentSearches(emptyList())
                        toast("Histórico de buscas limpo")
                    }
                }
            }
            .showMotion()
    }

    private fun rebuildYtHistoryChips() {
        if (!::ytHistoryChips.isInitialized) return
        // 2.9.3: histórico em fileiras que quebram, separado do
        // Sem Shorts; segurar exclui, "Limpar" apaga tudo.
        ytHistoryChips.removeAllViews()
        val terms = ytRecentSearches()
        ytHistoryEmpty?.visibility =
            if (terms.isEmpty()) View.VISIBLE else View.GONE
        for (term in terms) {
            val chip = dlSecondaryButton(term).apply {
                textSize = 12.5f
                minWidth = 0
                minimumWidth = 0
                maxLines = 1
                setPadding(dp(14), 0, dp(14), 0)
                contentDescription =
                    "Buscar de novo: $term. Segure para excluir do histórico"
                setOnClickListener {
                    modeTerms = modeTerms.withTerm(true, term)
                    suppressSearchWatcher = true
                    searchInput.setText(term)
                    searchInput.setSelection(term.length)
                    suppressSearchWatcher = false
                    mainHandler.removeCallbacks(ytDebounce)
                    runYouTubeSearch(recordHistory = true)
                }
                setOnLongClickListener {
                    showYtHistoryOptions(term)
                    true
                }
            }
            ytHistoryChips.addView(
                chip,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)
                )
            )
        }
        if (terms.isNotEmpty()) {
            val clear = dlSecondaryButton("Limpar histórico").apply {
                textSize = 12.5f
                minWidth = 0
                minimumWidth = 0
                maxLines = 1
                setPadding(dp(14), 0, dp(14), 0)
                setTextColor(accent)
                contentDescription = "Limpar o histórico de buscas"
                setOnClickListener {
                    persistYtRecentSearches(emptyList())
                    rebuildYtHistoryChips()
                    toast("Histórico de buscas limpo")
                }
            }
            ytHistoryChips.addView(
                clear,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)
                )
            )
        }
    }

    // ---------- busca em todos os canais ----------

    private fun updateScopeButtons() {
        if (!::scopeCurrentButton.isInitialized) return
        fun style(button: Button, selected: Boolean) {
            button.background = if (selected) {
                dlPill()
            } else {
                NeoUi.pill(this@DownloadActivity, false, accent, surface2)
            }
            button.setTextColor(if (selected) 0xFFFFFFFF.toInt() else textPrimary)
            button.typeface = Typeface.create(
                Typeface.DEFAULT,
                if (selected) Typeface.BOLD else Typeface.NORMAL
            )
        }
        style(scopeCurrentButton, !searchAllChannels)
        style(scopeAllButton, searchAllChannels)
        updateFiltersButtonSummary()
    }

    /** Liga/desliga o modo Todos; voltar restaura a lista do canal ativo. */
    private fun setSearchScope(all: Boolean) {
        if (searchAllChannels == all) return
        searchAllChannels = all
        mainHandler.removeCallbacks(allSearchDebounce)
        updateScopeButtons()
        // Destaque do canal acompanha o escopo (2.5.1).
        if (::channelChips.isInitialized) rebuildChannelChips()
        searchInput.hint = if (all) {
            "Buscar em todos os canais…"
        } else {
            "Buscar nos vídeos do canal…"
        }
        if (all) {
            if (filterText.isNotBlank()) {
                runAllChannelSearch()
            } else {
                allResults = emptyList()
                refreshList()
                setStatus("Digite para buscar em ${channels.size} canais")
            }
        } else {
            // Ignora qualquer busca em andamento e volta ao canal ativo.
            allSearchGeneration++
            allSearchRunning = false
            allSearchWifiNote = false
            // refreshList já mostra canal + contagem (com filtro).
            refreshList()
        }
        animateDownloadList(direction = if (all) 1 else -1)
    }

    /**
     * Busca o termo em todos os canais salvos: primeiro os caches (na
     * hora), depois, canal a canal, a lista de quem está sem cache
     * fresco nesta sessão — mesmo caminho do Atualizar
     * (fetchChannelVideos + saveVideoCache), com progresso no status.
     * Só-Wi-Fi ligado e sem Wi-Fi: só cache, com aviso. Termo/modo
     * mudou no meio: a geração velha é ignorada entre um canal e outro.
     * Não marca vídeos como vistos (o selo NOVO de outro canal não é
     * consumido por buscar nele).
     */
    private fun runAllChannelSearch(forceRefresh: Boolean = false) {
        val term = filterText
        if (term.isBlank() || channels.isEmpty()) {
            allResults = emptyList()
            refreshList()
            return
        }
        val generation = ++allSearchGeneration
        allSearchRunning = true
        allSearchWifiNote = false
        // Canal ativo primeiro: duplicado fica com ele e ele aparece no topo.
        val orderedChannels = channels.sortedBy {
            if (it.id == activeChannel?.id) 0 else 1
        }
        val activeId = activeChannel?.id
        val activeVideos = allVideos
        val sessionNewIds = newVideoIdsSession
        setStatus("Buscando em ${orderedChannels.size} canais…")
        refreshList()
        allSearchExecutor.execute {
            val videosByChannel = LinkedHashMap<String, List<VideoItem>>()
            val newByChannel = HashMap<String, Set<String>>()
            val downloadedAudio = try {
                store.downloadedAudioIds()
            } catch (ignored: Throwable) {
                emptySet()
            }
            fun publish(status: String) {
                val snapshot = orderedChannels.map { channel ->
                    channel to (videosByChannel[channel.id] ?: emptyList())
                }
                val results = AllChannelSearch.search(term, snapshot)
                val newSnapshot = HashMap(newByChannel)
                mainHandler.post {
                    if (generation != allSearchGeneration ||
                        !searchAllChannels || isFinishing || isDestroyed
                    ) {
                        return@post
                    }
                    allResults = results
                    newIdsByChannel = newSnapshot
                    refreshList()
                    setStatus(status)
                }
            }
            fun computeNewIds(channel: ChannelInfo, videos: List<VideoItem>) {
                val computed = try {
                    newVideoIds(
                        videos,
                        seenStore.seenIds(channel.id),
                        downloadedAudio,
                        seenStore.lastVisit(channel.id)
                    )
                } catch (ignored: Throwable) {
                    emptySet()
                }
                newByChannel[channel.id] = if (channel.id == activeId) {
                    computed + sessionNewIds
                } else {
                    computed
                }
            }

            // 1) Caches primeiro: resultado imediato, sem rede.
            for (channel in orderedChannels) {
                if (generation != allSearchGeneration) return@execute
                val cached = if (channel.id == activeId &&
                    activeVideos.isNotEmpty()
                ) {
                    activeVideos
                } else {
                    try {
                        store.loadVideoCache(channel.id)
                    } catch (ignored: Throwable) {
                        emptyList()
                    }
                }
                videosByChannel[channel.id] = cached
                computeNewIds(channel, cached)
            }
            publish("Buscando em ${orderedChannels.size} canais…")

            // 2) Rede canal a canal, só quem precisa (ou forçado).
            var failed = 0
            var wifiSkipped = false
            for ((index, channel) in orderedChannels.withIndex()) {
                if (generation != allSearchGeneration) return@execute
                val fetchedAt = synchronized(channelFetchedAt) {
                    channelFetchedAt[channel.id] ?: 0L
                }
                if (!forceRefresh && !AllChannelSearch.needsFetch(
                        fetchedAt, System.currentTimeMillis()
                    )
                ) {
                    continue
                }
                if (wifiBlocked()) {
                    wifiSkipped = true
                    break
                }
                publish(
                    "Buscando em ${index + 1} de ${orderedChannels.size} canais…"
                )
                try {
                    val videos = YouTubeClient.fetchChannelVideos(channel.id)
                    try {
                        store.saveVideoCache(channel.id, videos)
                    } catch (ignored: Throwable) {
                    }
                    synchronized(channelFetchedAt) {
                        channelFetchedAt[channel.id] = System.currentTimeMillis()
                    }
                    videosByChannel[channel.id] = videos
                    computeNewIds(channel, videos)
                    if (channel.id == activeId) {
                        mainHandler.post {
                            if (activeChannel?.id == channel.id) {
                                allVideos = videos
                            }
                        }
                    }
                } catch (t: Throwable) {
                    if (t is InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    failed++
                    DownloadLog.log(
                        "Busca em todos: ${channel.displayName} não " +
                            "atualizou [${t.javaClass.simpleName}]: ${t.message}"
                    )
                }
            }
            if (generation != allSearchGeneration) return@execute
            val count = AllChannelSearch.search(
                term,
                orderedChannels.map { channel ->
                    channel to (videosByChannel[channel.id] ?: emptyList())
                }
            ).size
            val notes = StringBuilder()
            if (wifiSkipped) notes.append(" • só o salvo (Só Wi-Fi 📶)")
            if (failed > 0) notes.append(" • $failed sem atualizar")
            mainHandler.post {
                if (generation != allSearchGeneration) return@post
                allSearchRunning = false
                allSearchWifiNote = wifiSkipped
            }
            publish(
                "$count resultado(s) em ${orderedChannels.size} canais$notes"
            )
        }
    }

    /**
     * Mostra "Baixar novos (N)" quando há vídeos novos ainda sem o
     * formato do canal (MP3 por padrão; MP4 se a regra do canal
     * preferir vídeo — 49).
     */
    private fun updateNewButton() {
        if (!::newButton.isInitialized) return
        if (youtubeMode || searchAllChannels) {
            newButton.visibility = View.GONE
            return
        }
        val isAudio = preferredIsAudio(activeChannel, fallback = true)
        val count = allVideos.count {
            newVideoIdsSession.contains(it.videoId) &&
                !store.isDownloaded(it.videoId, isAudio) &&
                !(hideShorts && ChannelRulesOps.isShortVideo(it))
        }
        newButton.visibility = if (count > 0) View.VISIBLE else View.GONE
        if (count > 0) {
            newButton.text = if (isAudio) {
                "Baixar novos ($count)"
            } else {
                "Baixar novos MP4 ($count)"
            }
        }
    }

    private fun downloadNewVideos() {
        val channel = activeChannel
        val isAudio = preferredIsAudio(channel, fallback = true)
        val items = allVideos.filter {
            newVideoIdsSession.contains(it.videoId) &&
                !isAlreadyDownloaded(it, isAudio = isAudio) &&
                !(hideShorts && ChannelRulesOps.isShortVideo(it))
        }
        if (items.isEmpty()) {
            toast("Nenhum vídeo novo para baixar.")
            updateNewButton()
            return
        }
        // 49: Baixar novos respeita as regras do canal (Shorts,
        // duração, palavras) e informa o que foi pulado e por quê.
        val rules = if (channel != null) {
            rulesForChannel(channel.id)
        } else {
            ChannelRules(channelId = "")
        }
        val (kept, skipped) = ChannelRulesOps.filterBatch(items, rules)
        if (kept.isEmpty()) {
            toast("Nada baixado. " + skippedByRulesNote(skipped))
            updateNewButton()
            return
        }
        withStoragePermission {
            enqueueDownloads(
                pendingFor(kept, isAudio, channel),
                extraNote = skippedByRulesNote(skipped)
            )
        }
    }

    // ------------------------------------------------------------------ canais

    private fun rebuildChannelChips() {
        try {
            rebuildChannelChipsInternal()
        } catch (t: Throwable) {
            if (DownloadThemeSafety.shouldFallback(dl) &&
                !themeFallbackScheduled
            ) {
                themeFallbackScheduled = true
                onThemeRenderFailure(t, "montar os canais")
                setContentView(buildLayoutSafe())
                themeFallbackScheduled = false
                try {
                    rebuildChannelChipsInternal()
                } catch (ignored: Throwable) {
                }
                refreshList()
            } else {
                DownloadLog.log(
                    "Falha ao montar os canais: " +
                        t.javaClass.simpleName + ": " + t.message
                )
            }
        }
    }

    private fun rebuildChannelChipsInternal() {
        channelChips.removeAllViews()
        // Estilo dos canais (opção): avatares grandes com nome
        // embaixo, pílulas com avatar ou só o nome.
        val bigAvatars = dl.channelStyle ==
            DownloadAppearance.CHANNEL_AVATARES
        val noAvatar = dl.channelStyle ==
            DownloadAppearance.CHANNEL_SEM_AVATAR
        for (channel in channels) {
            // Destaque só do canal em uso; no escopo "Todos os
            // canais" nenhum canal fica destacado (2.5.1).
            val selected = !searchAllChannels &&
                channel.id == activeChannel?.id
            if (bigAvatars) {
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(3), dp(2), dp(3), dp(1))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Canal " + channel.displayName +
                        if (selected) ", selecionado" else ""
                    // Canal em uso com fundo suave em volta de
                    // avatar + nome, para saber onde está (2.5.1).
                    background = if (selected) {
                        SolTheme.rounded(
                            SolTheme.withAlpha(accent, 0x33), 18
                        )
                    } else null
                    setOnClickListener { selectChannel(channel) }
                    setOnLongClickListener {
                        showChannelOptions(channel)
                        true
                    }
                }
                // Foto centrada e recortada no círculo, sem vazar
                // para fora como no print (2.5.1).
                val avatarWrap = android.widget.FrameLayout(this).apply {
                    // 2.7.0: anel só no canal selecionado (destaque
                    // com significado); os outros sem linha colorida.
                    background = if (selected) {
                        NeoUi.ring(this@DownloadActivity, accent, 3f)
                    } else null
                }
                val initial = TextView(this).apply {
                    text = channel.displayName.trim()
                        .firstOrNull()?.uppercase() ?: "♪"
                    textSize = 16f
                    typeface = Typeface.create(
                        Typeface.DEFAULT, Typeface.BOLD
                    )
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextColor(if (selected) onAccent else accent)
                    background = if (selected) dlPill()
                    else SolTheme.rounded(surface3, 999)
                }
                SolTheme.clipCircle(initial)
                avatarWrap.addView(
                    initial,
                    android.widget.FrameLayout.LayoutParams(
                        dp(42), dp(42), Gravity.CENTER
                    )
                )
                val avatar = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    visibility = View.GONE
                }
                SolTheme.clipCircle(avatar)
                avatarWrap.addView(
                    avatar,
                    android.widget.FrameLayout.LayoutParams(
                        dp(42), dp(42), Gravity.CENTER
                    )
                )
                cell.addView(
                    avatarWrap,
                    LinearLayout.LayoutParams(
                        dp(DownloadDensity.CHANNEL_AVATAR_DP),
                        dp(DownloadDensity.CHANNEL_AVATAR_DP)
                    )
                )
                if (channel.avatarUrl.isNotBlank()) {
                    loadChannelAvatar(channel, avatar)
                }
                // Nome um pouco mais para baixo, com altura
                // reservada: aparece inteiro, sem corte vertical;
                // nome longo corta com reticências numa linha.
                cell.addView(TextView(this).apply {
                    text = channel.displayName
                    textSize = 11.5f
                    includeFontPadding = true
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(dp(2), 0, dp(2), 0)
                    setTextColor(
                        if (selected) accent else textSecondary
                    )
                    if (selected) {
                        typeface = Typeface.create(
                            Typeface.DEFAULT, Typeface.BOLD
                        )
                    }
                }, LinearLayout.LayoutParams(
                    dp(84),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) })
                channelChips.addView(
                    cell,
                    LinearLayout.LayoutParams(
                        dp(88), ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(4) }
                )
                continue
            }
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                // Selecionado em pílula na cor do tema — vale
                // também no modo só nome, com o destaque em
                // volta do nome (2.5.1).
                background = if (selected) dlPill()
                else NeoUi.pill(this@DownloadActivity, false, accent, surface2)
                contentDescription = "Canal " + channel.displayName +
                    if (selected) ", selecionado" else ""
                setPadding(
                    dp(if (noAvatar) 16 else 6), dp(6), dp(16), dp(6)
                )
                minimumHeight = dp(42)
                isClickable = true
                isFocusable = true
                setOnClickListener { selectChannel(channel) }
                setOnLongClickListener {
                    showChannelOptions(channel)
                    true
                }
            }
            val avatarWrap = android.widget.FrameLayout(this)
            val initial = TextView(this).apply {
                text = channel.displayName.trim().firstOrNull()?.uppercase() ?: "♪"
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(if (selected) onAccent else accent)
                background = SolTheme.rounded(
                    if (selected) SolTheme.withAlpha(onAccent, 0x22) else surface3,
                    999
                )
            }
            SolTheme.clipCircle(initial)
            avatarWrap.addView(
                initial,
                android.widget.FrameLayout.LayoutParams(
                    dp(32), dp(32), Gravity.CENTER
                )
            )
            val avatar = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                visibility = View.GONE
            }
            SolTheme.clipCircle(avatar)
            avatarWrap.addView(
                avatar,
                android.widget.FrameLayout.LayoutParams(
                    dp(32), dp(32), Gravity.CENTER
                )
            )
            if (!noAvatar) {
                chip.addView(
                    avatarWrap,
                    LinearLayout.LayoutParams(dp(36), dp(36))
                )
                if (channel.avatarUrl.isNotBlank()) {
                    loadChannelAvatar(channel, avatar)
                }
            }
            chip.addView(TextView(this).apply {
                text = channel.displayName
                textSize = 13.5f
                includeFontPadding = false
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(if (noAvatar) 0 else 9), 0, 0, 0)
                if (selected) {
                    setTextColor(0xFFFFFFFF.toInt())
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                } else {
                    setTextColor(textPrimary)
                }
            })
            channelChips.addView(
                chip,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            )
        }
        val addChip = LinearLayout(this).apply {
            orientation = if (bigAvatars) LinearLayout.VERTICAL
            else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = if (bigAvatars) null
            else SolTheme.rounded(surface2, 999)
            setPadding(dp(10), dp(4), dp(12), dp(4))
            minimumHeight = dp(42)
            isClickable = true
            isFocusable = true
            contentDescription = "Adicionar canal"
            setOnClickListener { showAddChannelDialog() }
            if (bigAvatars) {
                val circle = LinearLayout(this@DownloadActivity).apply {
                    gravity = Gravity.CENTER
                    background = NeoUi.circle(
                        this@DownloadActivity, false, accent, surface2
                    )
                    addView(ImageView(this@DownloadActivity).apply {
                        setImageResource(R.drawable.ic_plus)
                        setColorFilter(accent)
                    }, LinearLayout.LayoutParams(dp(24), dp(24)))
                }
                addView(
                    circle,
                    LinearLayout.LayoutParams(
                        dp(DownloadDensity.CHANNEL_AVATAR_DP),
                        dp(DownloadDensity.CHANNEL_AVATAR_DP)
                    )
                )
            } else {
                addView(ImageView(this@DownloadActivity).apply {
                    setImageResource(R.drawable.ic_plus)
                    setColorFilter(accent)
                }, LinearLayout.LayoutParams(dp(18), dp(18)))
            }
            addView(TextView(this@DownloadActivity).apply {
                text = "Canal"
                textSize = if (bigAvatars) 12f else 13.5f
                maxLines = 1
                includeFontPadding = false
                setTextColor(accent)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(
                    if (bigAvatars) 0 else dp(5),
                    if (bigAvatars) dp(4) else 0, 0, 0
                )
            })
        }
        channelChips.addView(addChip)
    }

    private fun loadChannelAvatar(channel: ChannelInfo, imageView: ImageView) {
        val key = "avatar:" + channel.id
        imageView.tag = key
        thumbCache.get(key)?.let {
            imageView.setImageBitmap(it)
            imageView.visibility = View.VISIBLE
            return
        }
        val waiters = thumbWaiters.getOrPut(key) { mutableListOf() }
        synchronized(waiters) {
            waiters.add(imageView)
            if (waiters.size > 1) return
        }
        thumbExecutor.execute {
            var bitmap: Bitmap? = null
            try {
                val bytes = YouTubeClient.downloadBytes(channel.avatarUrl)
                if (bytes != null) bitmap = decodeSampled(bytes, 144)
                if (bitmap != null) thumbCache.put(key, bitmap)
            } finally {
                val done = thumbWaiters.remove(key)
                val bmp = bitmap
                if (bmp != null && done != null) {
                    mainHandler.post {
                        synchronized(done) {
                            for (view in done) {
                                if (view.tag == key) {
                                    view.setImageBitmap(bmp)
                                    view.visibility = View.VISIBLE
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Decode amostrado: miniatura nunca entra inteira na memória. */
    private fun decodeSampled(bytes: ByteArray, targetWidth: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
            BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } catch (ignored: Throwable) {
            null
        }
    }

    private fun selectChannel(channel: ChannelInfo) {
        if (youtubeMode) setYoutubeMode(false)
        if (activeChannel?.id == channel.id) {
            if (searchAllChannels) setSearchScope(false)
            return
        }
        if (searchAllChannels) setSearchScope(false)
        activeChannel = channel
        store.setActiveChannelId(channel.id)
        setSelectionMode(false)
        rebuildChannelChips()
        loadActiveChannel(refresh = true)
        animateDownloadList(direction = 0)
    }

    private fun loadActiveChannel(refresh: Boolean) {
        val channel = activeChannel
        if (channel == null) {
            newVideoIdsSession = emptySet()
            allVideos = emptyList()
            refreshList()
            setStatus("Nenhum canal ainda. Toque em + Canal para adicionar o seu.")
            return
        }
        newVideoIdsSession = emptySet()
        val cached = store.loadVideoCache(channel.id)
        allVideos = cached
        refreshList()
        if (searchAllChannels) {
            // A lista visível é a da busca; só atualiza o canal ativo
            // por trás (a busca refaz com o cache novo, se houver termo).
            if (filterText.isNotBlank()) runAllChannelSearch()
            return
        }
        // 2.6.0: cache fresco (<10 min) não refaz browse+RSS ao
        // trocar de canal/reabrir; Atualizar manual força a rede.
        val cacheFresh = cached.isNotEmpty() && ChannelCachePolicy.isFresh(
            store.videoCacheAtMillis(channel.id), System.currentTimeMillis()
        )
        if (cached.isNotEmpty()) {
            setStatus(
                if (refresh && !cacheFresh) {
                    "${channel.displayName} • ${cached.size} vídeos • atualizando…"
                } else {
                    "${channel.displayName} • ${cached.size} vídeos"
                }
            )
        } else {
            setStatus("Carregando os vídeos de ${channel.displayName}…")
        }
        if (refresh && !cacheFresh) refreshFromNetwork()
    }

    /** Segurar o chip: editar nome, download automático ou remover. */
    private fun showChannelOptions(channel: ChannelInfo) {
        val autoStore = NewVideoStore(this)
        val autoLabel = if (autoStore.isAutoDownload(channel.id)) {
            "Baixar novos automaticamente: ligado ✓"
        } else {
            "Baixar novos automaticamente: desligado"
        }
        AlertDialog.Builder(this)
            .setTitle(channel.displayName)
            .setItems(
                arrayOf(
                    "Editar nome", autoLabel, "Regras do canal",
                    "Remover canal"
                )
            ) { _, which ->
                when (which) {
                    0 -> showEditChannelNameDialog(channel)
                    1 -> {
                        val enabled = !autoStore.isAutoDownload(channel.id)
                        autoStore.setAutoDownload(channel.id, enabled)
                        toast(
                            if (enabled) {
                                "Vídeos novos de ${channel.displayName} " +
                                    "baixam sozinhos no Wi-Fi ☀️"
                            } else {
                                "Download automático de " +
                                    "${channel.displayName} desligado"
                            }
                        )
                        if (enabled) {
                            NewVideoChecker.checkAsync(this, force = true)
                        }
                    }
                    2 -> showChannelRulesDialog(channel)
                    3 -> confirmRemoveChannel(channel)
                }
            }
            .showMotion()
    }

    /**
     * 1.11.0 (49): regras do canal — ignorar Shorts (ligado por
     * padrão), duração máxima, palavras para ignorar e formato
     * preferido, junto do download automático que já existia.
     * Valem para Baixar novos, lote/seleção e automático; baixar um
     * vídeo sozinho na mão continua sempre permitido.
     */
    private fun showChannelRulesDialog(channel: ChannelInfo) {
        val rules = rulesForChannel(channel.id)
        val autoStore = NewVideoStore(this)
        var preferredFormat = rules.preferredFormat

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        HelpUi.headerRow(this, container, "regras_canal")

        fun switchRow(
            label: String,
            checked: Boolean,
            description: String,
            helpKey: String? = null
        ): Switch {
            val rowView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                background = SolTheme.rounded(surface2, 14, dlColors.borderSoft)
                setPadding(dp(14), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            rowView.addView(
                dlBody(label, 14.5f).apply {
                    setLineSpacing(0f, 1.2f)
                },
                LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            )
            if (helpKey != null) {
                rowView.addView(HelpUi.button(this, helpKey))
            }
            val toggle = Switch(this).apply {
                isChecked = checked
                contentDescription = description
            }
            rowView.addView(toggle)
            rowView.setOnClickListener { toggle.isChecked = !toggle.isChecked }
            container.addView(rowView)
            return toggle
        }

        val shortsToggle = switchRow(
            "Ignorar Shorts no lote/automático",
            rules.ignoreShorts,
            "Ignorar Shorts de ${channel.displayName} no lote e no automático",
            helpKey = "ignorar_shorts"
        )
        val autoToggle = switchRow(
            "Baixar novos sozinho no Wi-Fi",
            autoStore.isAutoDownload(channel.id),
            "Baixar vídeos novos de ${channel.displayName} automaticamente",
            helpKey = "download_automatico"
        )

        fun labelWithHelp(label: String) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, 0)
            }
            row.addView(
                dlBody(label, 14.5f).apply {
                    setLineSpacing(0f, 1.2f)
                },
                LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            )
            row.addView(HelpUi.button(this, "regras_canal"))
            container.addView(row)
        }

        labelWithHelp("Duração máxima em minutos (0 = sem limite)")
        val durationInput = SolTheme.input(
            this, "0 = sem limite"
        ).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(rules.maxDurationMinutes.toString())
            setSelection(text.length)
        }
        container.addView(durationInput)

        labelWithHelp("Palavras para ignorar (separadas por vírgula)")
        val wordsInput = SolTheme.input(
            this, "Ex.: live, teaser, trailer"
        ).apply {
            setText(rules.ignoreWords)
            setSelection(text.length)
        }
        container.addView(wordsInput)

        labelWithHelp("Formato preferido no lote")
        val formatRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val formatButtons = ArrayList<Pair<String, Button>>()
        fun styleFormatButtons() {
            for ((value, button) in formatButtons) {
                val selected = value == preferredFormat
                button.background = if (selected) {
                    dlPill()
                } else {
                    NeoUi.pill(this@DownloadActivity, false, accent, surface2)
                }
                button.setTextColor(if (selected) 0xFFFFFFFF.toInt() else textPrimary)
                button.typeface = Typeface.create(
                    Typeface.DEFAULT,
                    if (selected) Typeface.BOLD else Typeface.NORMAL
                )
            }
        }
        for ((value, label) in listOf(
            "" to "Da tela", "audio" to "MP3", "video" to "MP4"
        )) {
            val button = dlSecondaryButton(label).apply {
                textSize = 13f
                maxLines = 1
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(8), 0, dp(8), 0)
                contentDescription = "Formato preferido: $label"
                setOnClickListener {
                    preferredFormat = value
                    styleFormatButtons()
                }
            }
            formatButtons.add(value to button)
            formatRow.addView(
                button,
                LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    if (value != "video") marginEnd = dp(8)
                }
            )
        }
        styleFormatButtons()
        container.addView(formatRow)

        val scroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle("Regras de ${channel.displayName}")
            .setView(scroll)
            .setPositiveButton("Salvar") { _, _ ->
                ChannelRulesStore(this).save(
                    ChannelRules(
                        channelId = channel.id,
                        ignoreShorts = shortsToggle.isChecked,
                        maxDurationMinutes = durationInput.text.toString()
                            .trim().toIntOrNull()?.coerceIn(0, 100000) ?: 0,
                        ignoreWords = wordsInput.text.toString().trim(),
                        preferredFormat = preferredFormat
                    )
                )
                val autoEnabled = autoToggle.isChecked
                autoStore.setAutoDownload(channel.id, autoEnabled)
                if (autoEnabled) {
                    NewVideoChecker.checkAsync(this, force = true)
                }
                updateNewButton()
                toast("Regras de ${channel.displayName} salvas ✓")
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    /**
     * Painel dos canais (44): um cartão por canal com novidades,
     * baixados, espaço e última ouvida. Cálculos fora da UI, só com
     * caches/registros/biblioteca — abrir o painel não dispara rede.
     * Tocar no cartão abre o canal; o interruptor liga o download
     * automático de vídeos novos daquele canal (17).
     */
    private fun showChannelPanel() {
        if (channels.isEmpty()) {
            toast("Nenhum canal ainda. Toque em + Canal para adicionar o seu.")
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        val loading = dlBody("Carregando o painel…", 14f)
        container.addView(loading)
        val scroll = ScrollView(this).apply { addView(container) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Painel dos canais")
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .showMotion()
        val channelsSnapshot = channels
        netExecutor.execute {
            val cacheByChannel = channelsSnapshot.associate {
                it.id to try {
                    store.loadVideoCache(it.id)
                } catch (ignored: Throwable) {
                    emptyList()
                }
            }
            val seenByChannel = channelsSnapshot.associate {
                it.id to seenStore.seenIds(it.id)
            }
            val lastVisitByChannel = channelsSnapshot.associate {
                it.id to seenStore.lastVisit(it.id)
            }
            val records = try {
                store.downloadedRecords()
            } catch (ignored: Throwable) {
                emptyList()
            }
            val library = try {
                MusicRepository.loadSongs(this@DownloadActivity)
            } catch (ignored: Throwable) {
                emptyList()
            }
            val (audios, _) = queryMediaInventory(isAudio = true)
            val (videos, _) = queryMediaInventory(isAudio = false)
            val stats = ChannelPanel.aggregate(
                channels = channelsSnapshot,
                cacheByChannel = cacheByChannel,
                seenByChannel = seenByChannel,
                lastVisitByChannel = lastVisitByChannel,
                records = records,
                library = library,
                mediaFiles = audios + videos,
                lastPlayedBySong = LastPlayedStore.all(this@DownloadActivity),
                autoDownloadIds = NewVideoStore(this@DownloadActivity)
                    .autoDownloadIds()
            )
            mainHandler.post {
                if (isFinishing || isDestroyed || !dialog.isShowing) {
                    return@post
                }
                container.removeView(loading)
                for (stat in stats) {
                    container.addView(channelPanelCard(stat, dialog))
                }
            }
        }
    }

    private fun channelPanelCard(
        stat: ChannelPanelStats,
        dialog: AlertDialog
    ): View {
        val channel = stat.channel
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.ripple(
                SolTheme.rounded(surface2, 16, dlColors.borderSoft)
            )
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                selectChannel(channel)
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val avatarWrap = android.widget.FrameLayout(this)
        val initial = TextView(this).apply {
            text = channel.displayName.trim().firstOrNull()?.uppercase() ?: "♪"
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(accent)
            background = SolTheme.rounded(surface3, 999)
        }
        SolTheme.clipCircle(initial)
        avatarWrap.addView(
            initial,
            android.widget.FrameLayout.LayoutParams(
                dp(40), dp(40), Gravity.CENTER
            )
        )
        val avatar = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        SolTheme.clipCircle(avatar)
        avatarWrap.addView(
            avatar,
            android.widget.FrameLayout.LayoutParams(
                dp(40), dp(40), Gravity.CENTER
            )
        )
        header.addView(
            avatarWrap, LinearLayout.LayoutParams(dp(44), dp(44))
        )
        if (channel.avatarUrl.isNotBlank()) loadChannelAvatar(channel, avatar)
        header.addView(
            dlSection(channel.displayName, 16f).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(10), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (stat.newCount > 0) {
            header.addView(TextView(this).apply {
                text = "✨ ${stat.newCount} novo(s)"
                textSize = 11.5f
                maxLines = 1
                includeFontPadding = false
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
                background = dlPill()
                setPadding(dp(9), dp(3), dp(9), dp(3))
            })
        }
        card.addView(header)

        val lastListened = if (stat.lastListenedAtMs > 0) {
            relativeTime(stat.lastListenedAtMs)
        } else {
            "—"
        }
        card.addView(dlCaption(
            "✓ ${stat.downloadedAudio} MP3 • ${stat.downloadedVideo} MP4 • " +
                "${formatBytes(stat.bytes)} no celular",
            13f
        ).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(8), 0, 0)
        })
        card.addView(dlCaption( "Última ouvida: $lastListened", 13f
        ).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        })

        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(0, dp(6), 0, 0)
        }
        autoRow.addView(
            dlBody("Baixar novos sozinho no Wi-Fi", 13.5f).apply {
                setLineSpacing(0f, 1.2f)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        autoRow.addView(HelpUi.button(this, "download_automatico"))
        val autoToggle = Switch(this).apply {
            isChecked = stat.autoDownload
            contentDescription =
                "Baixar vídeos novos de ${channel.displayName} automaticamente"
            setOnCheckedChangeListener { _, enabled ->
                NewVideoStore(this@DownloadActivity)
                    .setAutoDownload(channel.id, enabled)
                if (enabled) {
                    NewVideoChecker.checkAsync(this@DownloadActivity, force = true)
                }
            }
        }
        autoRow.addView(autoToggle)
        autoRow.setOnClickListener {
            autoToggle.isChecked = !autoToggle.isChecked
        }
        card.addView(autoRow)
        // 49: regras do canal também pelo painel.
        val rulesButton = dlSecondaryButton("Regras do canal").apply {
            textSize = 13f
            minWidth = 0
            minimumWidth = 0
            contentDescription = "Regras de ${channel.displayName}"
            setOnClickListener {
                dialog.dismiss()
                showChannelRulesDialog(channel)
            }
        }
        card.addView(
            rulesButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
            ).apply { topMargin = dp(8) }
        )
        return card
    }

    private fun showEditChannelNameDialog(channel: ChannelInfo) {
        val input = SolTheme.input(this, "Nome do canal").apply {
            setText(channel.displayName)
            setSelection(text.length)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
            addView(TextView(this@DownloadActivity).apply {
                text = "Esse nome fica salvo e não é trocado automaticamente. " +
                    "Apagar tudo volta ao nome real do canal."
                textSize = 12.5f
                setTextColor(textSecondary)
                setLineSpacing(0f, 1.25f)
                setPadding(0, dp(10), 0, 0)
            })
        }
        AlertDialog.Builder(this)
            .setTitle("Editar nome")
            .setView(container)
            .setPositiveButton("Salvar") { _, _ ->
                channels = store.renameChannel(channel.id, input.text.toString())
                activeChannel = channels.firstOrNull { it.id == activeChannel?.id }
                    ?: activeChannel
                rebuildChannelChips()
                remapResultChannels()
                if (activeChannel?.id == channel.id) loadActiveChannel(refresh = false)
                val renamed = channels.firstOrNull { it.id == channel.id }
                toast("Nome salvo: ${renamed?.displayName ?: channel.displayName} ✓")
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    /**
     * 1.3.4: canais salvos com nome genérico ("Início" da 1.3.3) são
     * re-resolvidos em background ao abrir o Baixar e atualizados na
     * lista/armazenamento. Nome personalizado nunca é tocado; se falhar,
     * mantém e tenta na próxima abertura.
     */
    private fun fixGenericChannelNames() {
        val toFix = channels.filter {
            it.customName.isBlank() && YouTubeClient.needsRealChannelName(it)
        }
        if (toFix.isEmpty()) return
        netExecutor.execute {
            var changed = false
            for (channel in toFix) {
                val updated = try {
                    YouTubeClient.reResolveChannelName(channel)
                } catch (t: Throwable) {
                    if (t is InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    null
                }
                if (updated != null) {
                    store.updateChannel(updated)
                    changed = true
                    DownloadLog.log(
                        "Nome do canal corrigido: ${channel.displayName} -> " +
                            "${updated.displayName} (${updated.id})"
                    )
                }
            }
            if (changed) {
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    channels = store.loadChannels()
                    activeChannel =
                        channels.firstOrNull { it.id == activeChannel?.id }
                            ?: channels.firstOrNull()
                    rebuildChannelChips()
                    remapResultChannels()
                    loadActiveChannel(refresh = false)
                }
            }
        }
    }

    /** Resultados/seleção passam a usar os dados atuais dos canais. */
    private fun remapResultChannels() {
        fun remap(row: ChannelVideo): ChannelVideo =
            channels.firstOrNull { it.id == row.channel.id }
                ?.let { row.copy(channel = it) } ?: row
        allResults = allResults.map { remap(it) }
        for ((videoId, row) in selectedOwners.toMap()) {
            selectedOwners[videoId] = remap(row)
        }
        if (searchAllChannels) refreshList()
    }

    private fun confirmRemoveChannel(channel: ChannelInfo) {
        AlertDialog.Builder(this)
            .setTitle("Remover canal?")
            .setMessage(
                "Remover ${channel.displayName} da lista? Os arquivos já baixados continuam no celular."
            )
            .setPositiveButton("Remover") { _, _ ->
                channels = store.removeChannel(channel.id)
                // 49: as regras do canal vão junto.
                ChannelRulesStore(this).remove(channel.id)
                if (activeChannel?.id == channel.id) {
                    activeChannel = channels.firstOrNull()
                }
                allResults = allResults.filter { it.channel.id != channel.id }
                val removedSelected = selectedOwners
                    .filterValues { it.channel.id == channel.id }.keys
                selectedOwners.keys.removeAll(removedSelected)
                selectedIds.removeAll(removedSelected)
                updateSelectionUi()
                rebuildChannelChips()
                // No modo Todos, loadActiveChannel refaz a busca sem o
                // canal removido (e atualiza o canal ativo por trás).
                loadActiveChannel(refresh = true)
                if (searchAllChannels && filterText.isBlank() &&
                    channels.isNotEmpty()
                ) {
                    refreshList()
                    setStatus("Digite para buscar em ${channels.size} canais")
                }
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    private fun showAddChannelDialog() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipText = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
        val input = SolTheme.input(this, "@seucanal, link do canal ou de um vídeo").apply {
            if (parseChannelInput(clipText) != null) setText(clipText)
            setSelection(text.length)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
            addView(TextView(this@DownloadActivity).apply {
                text = "Cole o @ ou o link de um canal seu. Sem código, sem print: " +
                    "é só confirmar que o canal é seu e ele já fica liberado."
                textSize = 12.5f
                setTextColor(textSecondary)
                setLineSpacing(0f, 1.25f)
                setPadding(0, dp(10), 0, 0)
            })
        }
        AlertDialog.Builder(this)
            .setTitle("Adicionar meu canal")
            .setView(container)
            .setPositiveButton("Buscar canal") { _, _ ->
                resolveAndConfirmChannel(input.text.toString())
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    private fun resolveAndConfirmChannel(rawInput: String) {
        val input = parseChannelInput(rawInput)
        if (input == null) {
            toast("Não reconheci isso. Cole o @ do canal ou um link do YouTube.")
            return
        }
        setStatus("Procurando o canal…")
        DownloadLog.begin("Adicionar canal: $rawInput")
        netExecutor.execute {
            try {
                val channel = YouTubeClient.resolveChannel(input)
                mainHandler.post {
                    setStatus("")
                    if (!isFinishing && !isDestroyed) {
                        confirmAddChannel(channel)
                    }
                }
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
                DownloadLog.log(
                    "Adicionar canal falhou [${t.javaClass.simpleName}]: ${t.message}"
                )
                mainHandler.post {
                    setStatus("")
                    if (!isFinishing && !isDestroyed) {
                        showSimpleError(
                            t.message
                                ?: "Não consegui achar esse canal (${t.javaClass.simpleName}). Confira e tente de novo."
                        )
                    }
                }
            }
        }
    }

    private fun confirmAddChannel(channel: ChannelInfo) {
        if (isFinishing || isDestroyed) return
        val existing = channels.firstOrNull { it.id == channel.id }
        if (existing != null) {
            if (YouTubeClient.needsRealChannelName(existing) &&
                !YouTubeClient.isGenericChannelName(channel.displayName)
            ) {
                channels = store.updateChannel(channel)
            }
            val current = channels.firstOrNull { it.id == channel.id } ?: existing
            selectChannel(current)
            toast("${current.displayName} já estava na sua lista.")
            return
        }
        val handleLine = if (channel.handle.isNotBlank()) "\n${channel.handle}" else ""
        AlertDialog.Builder(this)
            .setTitle(channel.displayName)
            .setMessage(
                "Canal encontrado:$handleLine\n\n" +
                    "Confirmo que este canal é meu ou que tenho direitos sobre os vídeos dele. " +
                    "Use só para conteúdo próprio/autorizado."
            )
            .setPositiveButton("É meu, adicionar") { _, _ ->
                if (searchAllChannels) setSearchScope(false)
                channels = store.addChannel(channel)
                activeChannel = channels.firstOrNull { it.id == channel.id } ?: channel
                store.setActiveChannelId(channel.id)
                rebuildChannelChips()
                loadActiveChannel(refresh = true)
                toast("${channel.displayName} adicionado ✓")
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    // ------------------------------------------------------------------ lista

    private fun refreshFromNetwork(manual: Boolean = false) {
        val channel = activeChannel ?: return
        val generation = synchronized(channelRefreshGenerations) {
            val next = (channelRefreshGenerations[channel.id] ?: 0) + 1
            channelRefreshGenerations[channel.id] = next
            next
        }
        fun isCurrentGeneration(): Boolean =
            synchronized(channelRefreshGenerations) {
                channelRefreshGenerations[channel.id] == generation
            }
        if (manual) setStatus("Atualizando a lista de ${channel.displayName}…")
        netExecutor.execute {
            try {
                val videos = YouTubeClient.fetchChannelVideos(channel.id)
                // Resultado velho não sobrescreve cache/tela do
                // refresh mais novo: conferência e gravação do
                // cache sob a mesma trava da geração.
                val stillCurrent = synchronized(channelRefreshGenerations) {
                    if (channelRefreshGenerations[channel.id] != generation) {
                        false
                    } else {
                        store.saveVideoCache(channel.id, videos)
                        true
                    }
                }
                if (!stillCurrent) return@execute
                synchronized(channelFetchedAt) {
                    channelFetchedAt[channel.id] = System.currentTimeMillis()
                }
                // Novos desde a última visita (antes de marcar como vistos).
                val fresh = try {
                    newVideoIds(
                        videos,
                        seenStore.seenIds(channel.id),
                        store.downloadedAudioIds(),
                        seenStore.lastVisit(channel.id)
                    )
                } catch (ignored: Throwable) {
                    emptySet()
                }
                mainHandler.post {
                    if (activeChannel?.id != channel.id) return@post
                    if (!isCurrentGeneration()) return@post
                    allVideos = videos
                    newVideoIdsSession = fresh
                    // markSeen só se a lista EXIBIDA é a deste canal
                    // (não busca em todos, não busca do YouTube):
                    // senão o selo NOVO era consumido sem ele ver.
                    if (!searchAllChannels && !youtubeMode) {
                        try {
                            seenStore.markSeen(
                                channel.id, videos.map { it.videoId }
                            )
                        } catch (ignored: Throwable) {
                        }
                    }
                    if (searchAllChannels) {
                        // Lista fresca do ativo entra na busca em todos.
                        if (filterText.isNotBlank()) {
                            runAllChannelSearch()
                        } else {
                            refreshList()
                        }
                        return@post
                    }
                    refreshList()
                    val newNote = if (fresh.isNotEmpty()) " • ${fresh.size} novos ✨" else ""
                    val shown = visibleRows().size
                    setStatus(
                        if (shown == videos.size) {
                            "${channel.displayName} • ${videos.size} vídeos$newNote"
                        } else {
                            "${channel.displayName} • $shown de " +
                                "${videos.size} vídeos$newNote"
                        }
                    )
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    if (activeChannel?.id != channel.id) return@post
                    if (!isCurrentGeneration()) return@post
                    if (searchAllChannels) {
                        if (manual) {
                            toast("Não consegui atualizar. Confira sua internet.")
                        }
                        return@post
                    }
                    if (allVideos.isNotEmpty()) {
                        setStatus("${channel.displayName} • ${allVideos.size} vídeos (lista salva)")
                    } else {
                        setStatus("Não consegui carregar. Confira a internet e toque na engrenagem e em Atualizar.")
                    }
                    if (manual) toast("Não consegui atualizar. Confira sua internet.")
                }
            }
        }
    }

    /**
     * Reconcilia os selos ✓ com os arquivos reais (1.4.4): consulta o
     * MediaStore (áudio e vídeo), desmarca o que não existe mais no
     * aparelho e enriquece registros antigos com o arquivo achado.
     * Roda ao abrir a tela, ao voltar para ela e depois de baixar.
     */
    private fun refreshDownloadedState() {
        netExecutor.execute {
            val (audios, audioOk) = queryMediaInventory(isAudio = true)
            val (videos, videoOk) = queryMediaInventory(isAudio = false)
            val inventory = audios + videos
            val known = knownVideosForReconcile()
            val removed = try {
                store.reconcileDownloaded(inventory, known, audioOk, videoOk)
            } catch (ignored: Throwable) {
                0
            }
            if (removed > 0) {
                DownloadLog.log(
                    "Selos reconciliados: $removed download(s) sem arquivo " +
                        "no aparelho foram desmarcados"
                )
            }
            // Biblioteca local para o "Você já tem essa música" (38):
            // reconhece a mesma música de outro canal/nome parecido.
            try {
                libraryIndex = SongEquivalence.Index(
                    MusicRepository.loadSongs(this@DownloadActivity)
                )
            } catch (ignored: Throwable) {
            }
            mainHandler.post {
                mediaInventory = inventory
                audioInventoryVerified = audioOk
                videoInventoryVerified = videoOk
                if (!isFinishing && !isDestroyed) {
                    if (listFilter != DownloadListFilter.TODOS) {
                        refreshList()
                    } else {
                        adapter.notifyDataSetChanged()
                    }
                    updateNewButton()
                }
            }
        }
    }

    /** Vídeos conhecidos: caches de todos os canais + lista ativa. */
    private fun knownVideosForReconcile(): List<KnownVideo> {
        val known = ArrayList<KnownVideo>()
        try {
            known.addAll(store.knownVideosFromCaches())
        } catch (ignored: Throwable) {
        }
        val channelName = activeChannel?.displayName ?: ""
        for (video in allVideos) {
            known.add(KnownVideo(video.videoId, video.title, channelName))
        }
        return known
    }

    /**
     * Inventário de um formato no MediaStore + se a consulta deu certo.
     * Sem permissão de leitura, o Android ainda mostra a mídia criada
     * pelo próprio app (os downloads) — é o que importa aqui. Se a
     * consulta falhar, verified=false e nada é desmarcado.
     */
    private fun queryMediaInventory(
        isAudio: Boolean
    ): Pair<List<MediaFileEntry>, Boolean> {
        val entries = ArrayList<MediaFileEntry>()
        return try {
            val collection = if (isAudio) {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val pathColumn = if (Build.VERSION.SDK_INT >= 29) {
                MediaStore.MediaColumns.RELATIVE_PATH
            } else {
                MediaStore.MediaColumns.DATA
            }
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.TITLE,
                MediaStore.MediaColumns.SIZE,
                pathColumn
            )
            val cursor = contentResolver.query(
                collection, projection, null, null, null
            ) ?: return entries to false
            cursor.use { c ->
                val idIndex = c.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameIndex =
                    c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val titleIndex = c.getColumnIndex(MediaStore.MediaColumns.TITLE)
                val sizeIndex = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val pathIndex = c.getColumnIndex(pathColumn)
                while (c.moveToNext()) {
                    val name = if (nameIndex >= 0) {
                        c.getString(nameIndex)
                    } else null
                    if (name.isNullOrBlank()) continue
                    val rawPath = if (pathIndex >= 0) {
                        c.getString(pathIndex) ?: ""
                    } else ""
                    // Android 8/9: DATA é o caminho completo; fica só a
                    // pasta relativa (Music/<canal> ou Movies/<canal>).
                    val relativePath = if (Build.VERSION.SDK_INT >= 29) {
                        rawPath
                    } else {
                        val parts = rawPath.replace('\\', '/')
                            .split('/').filter { it.isNotBlank() }
                        val rootIndex = parts.indexOfLast {
                            it.equals("Music", true) || it.equals("Movies", true)
                        }
                        if (rootIndex >= 0 && rootIndex < parts.size - 1) {
                            parts.subList(rootIndex, parts.size - 1)
                                .joinToString("/")
                        } else {
                            parts.dropLast(1).takeLast(2).joinToString("/")
                        }
                    }
                    val id = if (idIndex >= 0) c.getLong(idIndex) else 0L
                    entries.add(
                        MediaFileEntry(
                            isAudio = isAudio,
                            displayName = name,
                            relativePath = relativePath,
                            title = if (titleIndex >= 0) {
                                c.getString(titleIndex) ?: ""
                            } else "",
                            uri = if (id > 0) {
                                android.content.ContentUris
                                    .withAppendedId(collection, id).toString()
                            } else "",
                            sizeBytes = if (sizeIndex >= 0) {
                                c.getLong(sizeIndex)
                            } else 0L
                        )
                    )
                }
            }
            entries to true
        } catch (e: Exception) {
            entries to false
        }
    }

    /**
     * Já baixado DE VERDADE? Com inventário consultado, manda o arquivo
     * real: achou -> marca/enriquece e retorna true; não achou ->
     * desmarca (selo some) e retorna false, para o lote baixar de novo
     * em vez de pular. Sem inventário, usa só o registro interno.
     */
    private fun isAlreadyDownloaded(
        item: VideoItem,
        isAudio: Boolean,
        owner: ChannelInfo? = activeChannel
    ): Boolean {
        val verified = if (isAudio) audioInventoryVerified
        else videoInventoryVerified
        if (!verified) return store.isDownloaded(item.videoId, isAudio)
        val channelName = owner?.displayName ?: ""
        val probe = DownloadedReconciler.enrich(
            DownloadedRecord(item.videoId, isAudio),
            KnownVideo(item.videoId, item.title, channelName)
        )
        val found = DownloadedReconciler.findIn(probe, mediaInventory)
        return if (found != null) {
            store.markDownloaded(
                item.videoId, isAudio,
                fileName = found.displayName,
                relativePath = found.relativePath,
                title = probe.title,
                channelName = channelName,
                uri = found.uri
            )
            true
        } else {
            if (store.isDownloaded(item.videoId, isAudio)) {
                store.unmarkDownloaded(item.videoId, isAudio)
            }
            false
        }
    }

    /**
     * Música equivalente já na biblioteca (38), ou null. Só vale como
     * "já tem" quando o selo ✓ MP3 daquele vídeo ainda não existe —
     * quem já baixou este vídeo vê o ✓ de sempre.
     */
    private fun equivalentInLibrary(
        item: VideoItem,
        owner: ChannelInfo? = activeChannel
    ): Song? {
        if (store.isDownloaded(item.videoId, isAudio = true)) return null
        val index = libraryIndex ?: return null
        return try {
            index.find(
                item.title,
                SongEquivalence.parseDurationText(item.durationText),
                owner?.displayName ?: ""
            )
        } catch (ignored: Throwable) {
            null
        }
    }

    /**
     * Card de vídeo refeito na 1.11.2: miniatura 16:9 maior à
     * esquerda com selos sobre ela (NOVO, SHORT, duração), título
     * em até duas linhas e meta curto à direita, e as ações
     * Ouvir / MP3 / MP4 no próprio card — sem precisar abrir o
     * diálogo para baixar. Card mais baixo que o antigo: mais
     * vídeos por tela, menos espaço vazio.
     */
    private inner class VideoAdapter : BaseAdapter() {
        private var items: List<ChannelVideo> = emptyList()

        fun setItems(newItems: List<ChannelVideo>) {
            items = newItems
            notifyDataSetChanged()
        }

        private val grid: Boolean
            get() = dl.isGrid

        override fun getCount(): Int =
            if (grid) (items.size + 1) / 2 else items.size

        override fun getItem(position: Int): ChannelVideo =
            items[if (grid) position * 2 else position]

        override fun getItemId(position: Int): Long =
            getItem(position).video.videoId.hashCode().toLong()

        private fun actionButton(label: String, iconRes: Int): Button =
            dlSecondaryButton(label).apply {
                textSize = 12.5f
                minWidth = 0
                minimumWidth = 0
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                isFocusable = false
                setPadding(dp(6), 0, dp(6), 0)
                val icon = resources.getDrawable(iconRes, theme)?.mutate()
                icon?.setBounds(0, 0, dp(15), dp(15))
                setCompoundDrawables(icon, null, null, null)
                compoundDrawablePadding = dp(4)
            }

        private fun styleAction(button: Button, primary: Boolean, done: Boolean) {
            button.background = NeoUi.pill(
                this@DownloadActivity, primary, accent, surface2
            )
            button.setTextColor(
                when {
                    primary -> 0xFFFFFFFF.toInt()
                    done -> accent
                    else -> SolTheme.accent
                }
            )
            button.typeface = Typeface.create(
                Typeface.DEFAULT,
                if (primary || done) Typeface.BOLD else Typeface.NORMAL
            )
            button.compoundDrawableTintList =
                android.content.res.ColorStateList.valueOf(
                    if (primary) 0xFFFFFFFF.toInt() else SolTheme.accent
                )
        }

        private fun overlayBadge(): TextView = TextView(this@DownloadActivity).apply {
            textSize = 10f
            maxLines = 1
            includeFontPadding = false
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(7), dp(3), dp(7), dp(3))
            visibility = View.GONE
        }

        /**
         * Monta a célula de um vídeo nas opções atuais (1.16.0).
         * Todas as combinações usam os mesmos controles/ligações;
         * muda só a estrutura: layout (lista/cards/grade), tamanho
         * e formato da miniatura, cartão, densidade, linhas do
         * título e botões (redondo/separados/enxuto).
         *
         * Regra anti-crash (1.15.0): cada botão entra em UM pai só.
         * No modo redondo, o botão MP3 vira o botão redondo e a
         * fileira de ações nem é montada; nos outros modos, os três
         * botões moram só na fileira. Nunca os dois.
         */
        private fun buildCell(): Pair<LinearLayout, RowHolder> {
            val spec = dl.thumbSpec()
            val check = CheckBox(this@DownloadActivity).apply {
                isClickable = false
                isFocusable = false
                buttonTintList =
                    android.content.res.ColorStateList.valueOf(accent)
            }
            val thumb = ImageView(this@DownloadActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(surface2, spec.radiusDp.coerceAtMost(24))
            }
            SolTheme.clipRounded(thumb, spec.radiusDp)
            val newBadge = overlayBadge()
            val shortBadge = overlayBadge()
            val durationBadge = overlayBadge().apply {
                setTextColor(Color.WHITE)
                background = SolTheme.rounded(
                    Color.argb(0xCC, 0, 0, 0), 999
                )
            }
            val thumbWrap = android.widget.FrameLayout(this@DownloadActivity)
            val thumbParams = android.widget.FrameLayout.LayoutParams(
                if (spec.widthDp == 0) {
                    ViewGroup.LayoutParams.MATCH_PARENT
                } else {
                    dp(spec.widthDp)
                },
                dp(spec.heightDp)
            )
            thumbWrap.addView(thumb, thumbParams)
            thumbWrap.addView(
                newBadge,
                android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    topMargin = dp(6); marginStart = dp(6)
                }
            )
            thumbWrap.addView(
                shortBadge,
                android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.END
                    topMargin = dp(6); marginEnd = dp(6)
                }
            )
            thumbWrap.addView(
                durationBadge,
                android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.END
                    bottomMargin = dp(6); marginEnd = dp(6)
                }
            )
            // 2.11.0: sem play decorativo sobre a miniatura —
            // o botao Ouvir ja diz a acao (ele mandou tirar play
            // sobre capa na biblioteca/player; aqui era o mesmo).
            val titleOver = dl.titleOverThumb &&
                dl.layout != DownloadAppearance.LAYOUT_LISTA
            val titleView = TextView(this@DownloadActivity).apply {
                textSize = if (dl.isGrid) 13.5f else 14.5f
                setTextColor(if (titleOver) Color.WHITE else textPrimary)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                includeFontPadding = false
                maxLines = dl.titleLines
                ellipsize = android.text.TextUtils.TruncateAt.END
                setLineSpacing(0f, 1.15f)
            }
            val channelView = TextView(this@DownloadActivity).apply {
                textSize = 12f
                setTextColor(accent)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                includeFontPadding = false
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
                visibility = View.GONE
            }
            val metaView = TextView(this@DownloadActivity).apply {
                textSize = 12f
                setTextColor(textSecondary)
                includeFontPadding = false
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            }
            val badgesRow = LinearLayout(this@DownloadActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            val ouvirButton = actionButton(
                if (dl.compactActions) "▶" else "Ouvir", R.drawable.ic_play
            )
            val mp3Button = actionButton("MP3", R.drawable.ic_download)
            val mp4Button = actionButton("MP4", R.drawable.ic_youtube)
            val stackedActions = dl.isGrid && !dl.compactActions &&
                !dl.roundActions
            val actionsRow = LinearLayout(this@DownloadActivity).apply {
                orientation = if (stackedActions) {
                    LinearLayout.VERTICAL
                } else {
                    LinearLayout.HORIZONTAL
                }
                setPadding(0, dp(10), 0, 0)
            }
            fun fillActionsRow() {
                val buttons = listOf(ouvirButton, mp3Button, mp4Button)
                buttons.forEachIndexed { index, button ->
                    actionsRow.addView(
                        button,
                        if (stackedActions) {
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                dp(dl.actionHeightDp())
                            ).apply {
                                if (index > 0) topMargin = dp(8)
                            }
                        } else {
                            LinearLayout.LayoutParams(
                                0, dp(dl.actionHeightDp()), 1f
                            ).apply {
                                if (index < buttons.size - 1) {
                                    marginEnd = dp(8)
                                }
                            }
                        }
                    )
                }
            }
            val holder = RowHolder(
                check, thumb, titleView, channelView, metaView,
                badgesRow, ouvirButton, mp3Button, mp4Button,
                actionsRow, newBadge, shortBadge, durationBadge
            )
            val cell = LinearLayout(this@DownloadActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = dlCard()
            }
            val pad = when {
                dl.isGrid && dl.density ==
                    DownloadAppearance.DENSITY_NORMAL &&
                    dl.cardStyle != DownloadAppearance.CARD_SEM -> 8
                else -> dl.cellPaddingDp()
            }
            if (dl.layout == DownloadAppearance.LAYOUT_LISTA) {
                val texts = LinearLayout(this@DownloadActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(1), dp(8), dp(1))
                    addView(titleView)
                    addView(channelView)
                    addView(metaView)
                    addView(badgesRow)
                }
                val topRow = LinearLayout(this@DownloadActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(check)
                    addView(thumbWrap)
                    addView(
                        texts,
                        LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        )
                    )
                    if (dl.roundActions) {
                        addView(
                            mp3Button,
                            LinearLayout.LayoutParams(dp(48), dp(48))
                        )
                    }
                }
                if (dl.cardStyle == DownloadAppearance.CARD_SEM) {
                    val vertical = when (dl.density) {
                        DownloadAppearance.DENSITY_COMPACTA -> 5
                        DownloadAppearance.DENSITY_ESPACOSA -> 12
                        else -> 8
                    }
                    cell.setPadding(dp(2), dp(vertical), dp(2), dp(vertical))
                } else {
                    cell.setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
                }
                cell.addView(topRow)
                if (!dl.roundActions) {
                    fillActionsRow()
                    cell.addView(actionsRow)
                }
            } else {
                // Cards grandes e grade: miniatura larga no topo.
                cell.setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
                val head = LinearLayout(this@DownloadActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(check)
                    addView(
                        thumbWrap,
                        LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        )
                    )
                }
                cell.addView(head)
                if (titleOver) {
                    // Título sobre a arte, com véu escuro embaixo
                    // para ler em qualquer capa (estilo Cinema).
                    titleView.background =
                        android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable
                                .Orientation.TOP_BOTTOM,
                            intArrayOf(
                                Color.TRANSPARENT,
                                Color.argb(0xD9, 0, 0, 0)
                            )
                        )
                    titleView.setPadding(dp(10), dp(30), dp(10), dp(8))
                    titleView.setShadowLayer(
                        dp(2).toFloat(), 0f, dp(1).toFloat(),
                        Color.argb(0x99, 0, 0, 0)
                    )
                    thumbWrap.addView(
                        titleView,
                        android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { gravity = Gravity.BOTTOM }
                    )
                } else {
                    titleView.setPadding(0, dp(10), 0, 0)
                    cell.addView(titleView)
                }
                cell.addView(channelView)
                cell.addView(metaView)
                cell.addView(badgesRow)
                if (dl.roundActions) {
                    val foot = LinearLayout(this@DownloadActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(8), 0, 0)
                        addView(
                            View(this@DownloadActivity),
                            LinearLayout.LayoutParams(0, dp(1), 1f)
                        )
                        addView(
                            mp3Button,
                            LinearLayout.LayoutParams(dp(46), dp(46))
                        )
                    }
                    cell.addView(foot)
                } else {
                    fillActionsRow()
                    cell.addView(actionsRow)
                }
            }
            return cell to holder
        }

        override fun getView(
            position: Int, convertView: View?, parent: ViewGroup?
        ): View {
            return try {
                getViewInternal(position, convertView, parent)
            } catch (t: Throwable) {
                // 1.15.1: célula que falha não fecha o app; volta
                // para o Clássico (uma vez) e mostra um espaço
                // neutro enquanto a tela reconstrói.
                if (!themeFallbackScheduled &&
                    DownloadThemeSafety.shouldFallback(dl)
                ) {
                    themeFallbackScheduled = true
                    onThemeRenderFailure(t, "montar um vídeo da lista")
                    mainHandler.post {
                        themeFallbackScheduled = false
                        setContentView(buildLayoutSafe())
                        rebuildChannelChips()
                        refreshList()
                    }
                } else {
                    DownloadLog.log(
                        "Falha numa célula da lista: " +
                            t.javaClass.simpleName + ": " + t.message
                    )
                }
                TextView(this@DownloadActivity).apply {
                    text = "…"
                    gravity = Gravity.CENTER
                    setTextColor(textSecondary)
                    layoutParams = android.widget.AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(80)
                    )
                }
            }
        }

        private fun getViewInternal(
            position: Int, convertView: View?, parent: ViewGroup?
        ): View {
            if (grid) {
                val row: LinearLayout
                val holders: Array<RowHolder?>
                if (convertView is LinearLayout &&
                    convertView.tag is Array<*>
                ) {
                    row = convertView
                    @Suppress("UNCHECKED_CAST")
                    holders = row.tag as Array<RowHolder?>
                } else {
                    row = LinearLayout(this@DownloadActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    val left = buildCell()
                    val right = buildCell()
                    row.addView(
                        left.first,
                        LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        ).apply { marginEnd = dp(10) }
                    )
                    row.addView(
                        right.first,
                        LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        )
                    )
                    holders = arrayOf(left.second, right.second)
                    row.tag = holders
                }
                for (slot in 0..1) {
                    val index = position * 2 + slot
                    val cellView = row.getChildAt(slot)
                    if (index < items.size) {
                        cellView.visibility = View.VISIBLE
                        bindCell(holders[slot]!!, items[index])
                        cellView.setOnClickListener {
                            onCellClick(items[index])
                        }
                        cellView.setOnLongClickListener {
                            onCellLongClick(items[index])
                        }
                    } else {
                        cellView.visibility = View.INVISIBLE
                        cellView.setOnClickListener(null)
                        cellView.setOnLongClickListener(null)
                    }
                }
                return row
            }
            val channelVideo = items[position]
            val holder: RowHolder
            val row: LinearLayout
            if (convertView is LinearLayout && convertView.tag is RowHolder) {
                row = convertView
                holder = row.tag as RowHolder
            } else {
                val built = buildCell()
                row = built.first
                holder = built.second
                row.tag = holder
            }
            bindCell(holder, channelVideo)
            return row
        }

        private fun onCellClick(row: ChannelVideo) {
            if (selectionMode) {
                toggleSelected(row)
            } else if (youtubeMode) {
                openStreamPlayer(row)
            } else {
                showDownloadOptions(row)
            }
        }

        private fun onCellLongClick(row: ChannelVideo): Boolean {
            if (selectionMode) return false
            setSelectionMode(true)
            selectedIds.add(row.video.videoId)
            selectedOwners[row.video.videoId] = row
            updateSelectionUi()
            notifyDataSetChanged()
            return true
        }

        private fun bindCell(holder: RowHolder, channelVideo: ChannelVideo) {
            val item = channelVideo.video
            holder.check.visibility =
                if (selectionMode) View.VISIBLE else View.GONE
            holder.check.isChecked = selectedIds.contains(item.videoId)
            holder.title.text = item.title
            holder.channel.visibility =
                if (channelVideo.channel.displayName.isNotBlank()) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            holder.channel.text = channelVideo.channel.displayName
            holder.meta.text = DownloadListOps.shortMeta(item.meta)
            holder.meta.visibility =
                if (!dl.showMeta || holder.meta.text.isBlank()) {
                    View.GONE
                } else {
                    View.VISIBLE
                }

            val audioDone = store.isDownloaded(item.videoId, isAudio = true)
            val videoDone = store.isDownloaded(item.videoId, isAudio = false)
            val isNew = isNewRow(channelVideo)
            holder.newBadge.visibility =
                if (dl.showBadges && isNew && !audioDone) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            if (holder.newBadge.visibility == View.VISIBLE) {
                holder.newBadge.text = "✨ NOVO"
                holder.newBadge.setTextColor(0xFFFFFFFF.toInt())
                holder.newBadge.background = dlPill()
            }
            holder.shortBadge.visibility =
                if (dl.showBadges && ChannelRulesOps.isShortVideo(item)) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            if (holder.shortBadge.visibility == View.VISIBLE) {
                holder.shortBadge.text = "SHORT"
                holder.shortBadge.setTextColor(textSecondary)
                holder.shortBadge.background = SolTheme.rounded(
                    Color.argb(0xCC, 0, 0, 0), 999
                )
            }
            holder.durationBadge.visibility =
                if (dl.showDuration && item.durationText.isNotBlank()) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            holder.durationBadge.text = item.durationText

            holder.badges.removeAllViews()
            if (!dl.showBadges) {
                // Selos escondidos por opção: nada entra na fileira.
            } else if (audioDone) {
                holder.badges.addView(badge("✓ MP3", accent, onAccent))
            } else if (equivalentInLibrary(item, channelVideo.channel) != null) {
                holder.badges.addView(badge("Já tem", surface2, accent))
            }
            if (videoDone) {
                holder.badges.addView(badge("✓ MP4", accent, onAccent))
            }
            holder.badges.visibility =
                if (holder.badges.childCount > 0) View.VISIBLE else View.GONE

            holder.actions.visibility =
                if (selectionMode) View.GONE else View.VISIBLE
            val isPreviewing = previewRow?.video?.videoId == item.videoId
            holder.ouvir.text = if (dl.compactActions) {
                when {
                    isPreviewing && previewLoading -> "…"
                    isPreviewing && previewPlaying -> "⏸"
                    else -> "▶"
                }
            } else {
                when {
                    isPreviewing && previewLoading -> "Carregando"
                    isPreviewing && previewPlaying -> "Pausar"
                    isPreviewing && previewPrepared &&
                        !previewCompleted -> "Continuar"
                    else -> "Ouvir"
                }
            }
            styleAction(holder.ouvir, primary = true, done = isPreviewing)
            holder.ouvir.contentDescription =
                "Ouvir prévia de ${item.cleanTitle} antes de baixar"
            holder.ouvir.setOnClickListener {
                if (youtubeMode) openStreamPlayer(channelVideo)
                else startPreview(channelVideo)
            }

            val queueState = DownloadQueueManager.state
            fun bindDownload(
                button: Button,
                isAudio: Boolean,
                done: Boolean,
                label: String
            ) {
                val downloading = queueState.running &&
                    queueState.current?.videoId == item.videoId &&
                    queueState.current?.isAudio == isAudio
                val queued = !downloading &&
                    pendingKeys.contains(item.videoId to isAudio)
                button.text = when {
                    downloading && dl.compactActions -> "…"
                    queued && dl.compactActions -> "≡"
                    downloading -> "Baixando"
                    queued -> "Na fila"
                    done -> "✓ $label"
                    else -> label
                }
                styleAction(
                    button,
                    primary = false,
                    done = done || downloading || queued
                )
                button.contentDescription = when {
                    downloading -> "Baixando $label de ${item.cleanTitle}"
                    queued -> "$label de ${item.cleanTitle} na fila"
                    done -> "$label de ${item.cleanTitle} já baixado. " +
                        "Toque para opções"
                    else -> "Baixar $label de ${item.cleanTitle}"
                }
                button.setOnClickListener {
                    if (done || downloading || queued) {
                        showDownloadOptions(channelVideo)
                    } else {
                        startSingle(
                            item, isAudio = isAudio,
                            ephemeralOwner = channelVideo.channel
                        )
                    }
                }
            }
            bindDownload(holder.mp3, isAudio = true, done = audioDone, label = "MP3")
            bindDownload(holder.mp4, isAudio = false, done = videoDone, label = "MP4")

            // Botão redondo: um só. Toque abre a escolha com Ouvir,
            // MP3 e MP4 — nada de perder função nenhuma.
            if (dl.roundActions) {
                val downloadingAny = queueState.running &&
                    queueState.current?.videoId == item.videoId
                val queuedAny = pendingKeys.any { it.first == item.videoId }
                holder.mp3.text = when {
                    downloadingAny -> "…"
                    queuedAny -> "≡"
                    audioDone && videoDone -> "✓"
                    else -> ""
                }
                holder.mp3.background = dlPill()
                holder.mp3.setTextColor(0xFFFFFFFF.toInt())
                holder.mp3.compoundDrawableTintList =
                    android.content.res.ColorStateList.valueOf(onAccent)
                holder.mp3.contentDescription =
                    "Baixar ${item.cleanTitle}: escolher MP3 ou MP4"
                holder.mp3.visibility =
                    if (selectionMode) View.GONE else View.VISIBLE
                holder.mp3.setOnClickListener {
                    if (selectionMode) toggleSelected(channelVideo)
                    else showDownloadOptions(channelVideo)
                }
            }

            loadThumbnail(item, holder.thumb)
        }

        private fun badge(text: String, bgColor: Int, fgColor: Int): TextView {
            return TextView(this@DownloadActivity).apply {
                this.text = text
                textSize = 11f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                includeFontPadding = false
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(fgColor)
                background = if (bgColor == accent) dlPill()
                else SolTheme.rounded(surface3, 999)
                setPadding(dp(9), dp(3), dp(9), dp(3))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            }
        }
    }

    private class RowHolder(
        val check: CheckBox,
        val thumb: ImageView,
        val title: TextView,
        val channel: TextView,
        val meta: TextView,
        val badges: LinearLayout,
        val ouvir: Button,
        val mp3: Button,
        val mp4: Button,
        val actions: LinearLayout,
        val newBadge: TextView,
        val shortBadge: TextView,
        val durationBadge: TextView
    )

    private fun loadThumbnail(item: VideoItem, imageView: ImageView) {
        imageView.tag = item.videoId
        // 2.0.0: decode no tamanho do layout (lista/grade pequena
        // não precisa de 480px; cards grandes mantêm 480).
        val target = if (dl.layout == DownloadAppearance.LAYOUT_CARDS ||
            dl.thumbSize == DownloadAppearance.THUMB_ENORME
        ) 480 else 320
        val key = item.videoId + "@" + target
        val cached = thumbCache.get(key)
            ?: if (target < 480) thumbCache.get(item.videoId + "@480")
            else null
        if (cached != null) {
            imageView.setImageBitmap(cached)
            return
        }
        imageView.setImageBitmap(null)
        val waiters = thumbWaiters.getOrPut(key) { mutableListOf() }
        synchronized(waiters) {
            waiters.add(imageView)
            if (waiters.size > 1) return
        }
        thumbExecutor.execute {
            var bitmap: Bitmap? = null
            try {
                val bytes = YouTubeClient.downloadBytes(item.thumbnailUrl)
                if (bytes != null) bitmap = decodeSampled(bytes, target)
                if (bitmap != null) thumbCache.put(key, bitmap)
            } finally {
                val done = thumbWaiters.remove(key)
                val bmp = bitmap
                if (bmp != null && done != null) {
                    mainHandler.post {
                        synchronized(done) {
                            for (view in done) {
                                if (view.tag == item.videoId) {
                                    view.setImageBitmap(bmp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ selecao

    private fun setSelectionMode(enabled: Boolean) {
        selectionMode = enabled
        if (!enabled) {
            selectedIds.clear()
            selectedOwners.clear()
        }
        if (::selectionBar.isInitialized) {
            Anim.setVisibleAnimated(selectionBar, enabled)
        }
        updateSelectionUi()
        adapter.notifyDataSetChanged()
    }

    private fun toggleSelected(row: ChannelVideo) {
        val videoId = row.video.videoId
        if (selectedIds.add(videoId)) {
            selectedOwners[videoId] = row
        } else {
            selectedIds.remove(videoId)
            selectedOwners.remove(videoId)
        }
        updateSelectionUi()
        adapter.notifyDataSetChanged()
    }

    private fun updateSelectionUi() {
        selectionCount.text = if (selectedIds.size == 1) "1 vídeo selecionado"
        else "${selectedIds.size} vídeos selecionados"
    }

    // ------------------------------------------------------------------ acoes

    // ------------------------------------------------------------------ prévia (46)

    /**
     * Ouvir antes de baixar: resolve o stream em thread e toca num
     * MediaPlayer próprio e descartável. Só nasce no toque em Ouvir,
     * pausa a biblioteca e não entra em recentes/estatísticas.
     * Tocar de novo no mesmo vídeo pausa/continua.
     */
    private fun startPreview(row: ChannelVideo) {
        if (previewRow?.video?.videoId == row.video.videoId) {
            if (previewLoading) return
            if (previewPlayer != null && previewPrepared) {
                togglePreview()
                return
            }
            // Erro/terminou e o player já foi liberado: tenta de novo.
        }
        releasePreviewPlayer()
        previewRow = row
        previewLoading = true
        previewError = false
        // A prévia manda no som: a biblioteca pausa (nunca retoma
        // sozinha depois — quem aperta o play é o usuário).
        try { PlayerManager.pause() } catch (ignored: Throwable) { }
        updatePreviewUi("Carregando a prévia…")
        if (::adapter.isInitialized) adapter.notifyDataSetChanged()
        val generation = ++previewGeneration
        val videoId = row.video.videoId
        // 2.16.2: dono da linha como efêmero, igual ao download —
        // sem isso a prévia de busca de canal não salvo sempre
        // falhava com "canal não adicionado".
        val channelsSnapshot = ephemeralChannels(channels, row.channel)
        netExecutor.execute {
            val stream = try {
                StreamPreviewResolver.resolve(
                    applicationContext, channelsSnapshot, videoId
                )
            } catch (t: Throwable) {
                if (t is InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                DownloadLog.log(
                    "Prévia $videoId falhou " +
                        "[${t.javaClass.simpleName}]: ${t.message}"
                )
                null
            }
            mainHandler.post {
                if (generation != previewGeneration ||
                    isFinishing || isDestroyed
                ) {
                    return@post
                }
                if (stream == null || stream.url.isBlank()) {
                    previewLoading = false
                    previewError = true
                    updatePreviewUi(
                        "Não consegui tocar a prévia. " +
                            "Confira a internet e tente de novo."
                    )
                    if (::adapter.isInitialized) {
                        adapter.notifyDataSetChanged()
                    }
                    return@post
                }
                if (stream.title.isNotBlank()) {
                    previewTitle.text = stream.title
                }
                playPreviewStream(stream, generation)
            }
        }
    }

    private fun playPreviewStream(stream: PreviewStream, generation: Int) {
        val player = MediaPlayer()
        previewPlayer = player
        try {
            player.setAudioAttributes(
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
            player.setDataSource(this, Uri.parse(stream.url), headers)
            player.setOnPreparedListener { prepared ->
                if (generation != previewGeneration) return@setOnPreparedListener
                previewLoading = false
                previewPrepared = true
                previewCompleted = false
                try {
                    prepared.start()
                    previewPlaying = true
                    updatePreviewUi("Tocando a prévia • não entra no histórico")
                } catch (ignored: Throwable) {
                    previewPlaying = false
                    previewError = true
                    updatePreviewUi(
                        "Não consegui tocar a prévia. Tente de novo."
                    )
                }
                if (::adapter.isInitialized) adapter.notifyDataSetChanged()
            }
            player.setOnInfoListener { _, what, _ ->
                if (generation == previewGeneration) {
                    when (what) {
                        MediaPlayer.MEDIA_INFO_BUFFERING_START ->
                            updatePreviewUi("Carregando…")
                        MediaPlayer.MEDIA_INFO_BUFFERING_END ->
                            updatePreviewUi(
                                if (previewPlaying) {
                                    "Tocando a prévia • não entra no histórico"
                                } else {
                                    "Prévia pausada"
                                }
                            )
                    }
                }
                false
            }
            player.setOnCompletionListener {
                if (generation != previewGeneration) return@setOnCompletionListener
                previewPlaying = false
                previewCompleted = true
                updatePreviewUi("Prévia terminou")
                if (::adapter.isInitialized) adapter.notifyDataSetChanged()
            }
            player.setOnErrorListener { _, _, _ ->
                if (generation == previewGeneration) {
                    previewLoading = false
                    previewPlaying = false
                    previewPrepared = false
                    previewError = true
                    releasePreviewPlayer(keepRow = true)
                    updatePreviewUi(
                        "Não consegui tocar a prévia. " +
                            "Confira a internet e tente de novo."
                    )
                    if (::adapter.isInitialized) {
                        adapter.notifyDataSetChanged()
                    }
                }
                true
            }
            player.prepareAsync()
        } catch (t: Throwable) {
            previewLoading = false
            previewError = true
            releasePreviewPlayer(keepRow = true)
            updatePreviewUi("Não consegui tocar a prévia. Tente de novo.")
            if (::adapter.isInitialized) adapter.notifyDataSetChanged()
        }
    }

    /** Play/pause da barra de prévia (e do Ouvir da mesma linha). */
    private fun togglePreview() {
        val row = previewRow ?: return
        if (previewLoading) return
        val player = previewPlayer
        if (player == null || !previewPrepared) {
            startPreview(row)
            return
        }
        try {
            if (previewPlaying) {
                player.pause()
                previewPlaying = false
                updatePreviewUi("Prévia pausada")
            } else {
                try { PlayerManager.pause() } catch (ignored: Throwable) { }
                if (previewCompleted) {
                    player.seekTo(0)
                    previewCompleted = false
                }
                player.start()
                previewPlaying = true
                updatePreviewUi("Tocando a prévia • não entra no histórico")
            }
        } catch (ignored: Throwable) {
            previewPlaying = false
            previewError = true
            releasePreviewPlayer(keepRow = true)
            updatePreviewUi("Não consegui tocar a prévia. Tente de novo.")
        }
        if (::adapter.isInitialized) adapter.notifyDataSetChanged()
    }

    /** Para e libera o player da prévia; [keepRow] mantém a barra. */
    private fun releasePreviewPlayer(keepRow: Boolean = false) {
        previewGeneration++
        val player = previewPlayer
        previewPlayer = null
        if (player != null) {
            try { player.stop() } catch (ignored: Throwable) { }
            try { player.release() } catch (ignored: Throwable) { }
        }
        previewLoading = false
        previewPrepared = false
        previewPlaying = false
        previewCompleted = false
        if (!keepRow) previewError = false
    }

    /** Fecha a barra e libera tudo (Fechar, sair da tela). */
    private fun closePreview() {
        val hadPreview = previewRow != null || previewPlayer != null
        releasePreviewPlayer()
        previewRow = null
        if (::previewBar.isInitialized) previewBar.visibility = View.GONE
        if (hadPreview && ::adapter.isInitialized) {
            adapter.notifyDataSetChanged()
        }
    }

    private fun updatePreviewUi(state: String) {
        if (!::previewBar.isInitialized) return
        val row = previewRow
        if (row == null) {
            previewBar.visibility = View.GONE
            return
        }
        val wasHidden = previewBar.visibility != View.VISIBLE
        previewBar.visibility = View.VISIBLE
        if (wasHidden) Anim.enter(previewBar, riseDp = 18)
        if (previewTitle.text.isNullOrBlank() ||
            (previewTitle.text.toString() != row.video.cleanTitle &&
                !previewPrepared)
        ) {
            previewTitle.text = row.video.cleanTitle
        }
        previewState.text = state
        previewPlayButton.isEnabled = !previewLoading
        previewPlayButton.text = when {
            previewLoading -> "Carregando"
            previewPlaying -> "Pausar"
            previewCompleted -> "Repetir"
            previewError || previewPlayer == null -> "Tentar"
            else -> "Continuar"
        }
    }

    private fun showDownloadOptions(row: ChannelVideo) {
        val item = row.video
        val audioDone = isAlreadyDownloaded(item, isAudio = true, owner = row.channel)
        val videoDone = isAlreadyDownloaded(item, isAudio = false, owner = row.channel)
        // 38: mesma música já na biblioteca (outro canal/nome parecido).
        val equivalent = if (audioDone) null
        else equivalentInLibrary(item, row.channel)
        val videoLabel = "Baixar vídeo MP4 (${currentVideoQuality()}p)"
        val options = if (equivalent != null) {
            arrayOf(
                "Ouvir antes de baixar",
                "Baixar MP3 mesmo assim",
                videoLabel,
                "Abrir no YouTube",
                "Cancelar"
            )
        } else {
            arrayOf(
                "Ouvir antes de baixar",
                (if (audioDone) "✓ " else "") + "Baixar áudio MP3",
                (if (videoDone) "✓ " else "") + videoLabel,
                "Abrir no YouTube"
            )
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(item.cleanTitle)
        val message = StringBuilder()
        if (searchAllChannels || youtubeMode) {
            message.append("Canal: ${row.channel.displayName}")
        }
        if (equivalent != null) {
            if (message.isNotEmpty()) message.append("\n\n")
            message.append(
                "Você já tem essa música na biblioteca:\n" +
                    "\"${equivalent.title}\" — ${equivalent.artist}"
            )
        }
        if (message.isNotEmpty()) builder.setMessage(message.toString())
        builder
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startPreview(row)
                    // Dono entra na lista do Downloader (como no Colar
                    // link efêmero): valida e salva na pasta dele, mesmo
                    // se não for o canal ativo. Já salvo: lista intacta.
                    // Manual individual nunca é barrado pelas regras
                    // do canal (49) — Short incluso.
                    1 -> startSingle(
                        item, isAudio = true, ephemeralOwner = row.channel,
                        force = equivalent != null
                    )
                    2 -> startSingle(item, isAudio = false, ephemeralOwner = row.channel)
                    3 -> openInYouTube(item.videoId)
                    else -> Unit // Cancelar
                }
            }
            .showMotion()
    }

    private fun openInYouTube(videoId: String) {
        try {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.youtube.com/watch?v=$videoId")
                )
            )
        } catch (e: Exception) {
            toast("Não consegui abrir o YouTube.")
        }
    }

    private fun showPasteLinkDialog() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipText = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
        // 1.7.0 (item 26): aceita vários links de uma vez — um por linha
        // ou misturados em texto. Um link só segue o caminho de sempre.
        val input = SolTheme.input(this, "Cole um ou vários links").apply {
            isSingleLine = false
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            if (LinkBatch.extract(clipText).videoIds.isNotEmpty() ||
                PlaylistLinkOps.extractPlaylistId(clipText) != null
            ) {
                setText(clipText)
            }
            setSelection(text.length)
        }
        val countLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(accent)
            setPadding(0, dp(10), 0, 0)
        }
        fun refreshCount() {
            val text = input.text.toString()
            val result = LinkBatch.extract(text)
            // 48: playlist tem prioridade sobre vídeo único.
            val isPlaylist =
                PlaylistLinkOps.extractPlaylistId(text) != null
            countLabel.text = when {
                isPlaylist -> "Playlist reconhecida ✓"
                result.videoIds.isEmpty() -> ""
                result.videoIds.size == 1 -> "1 link reconhecido ✓"
                else -> "${result.videoIds.size} links reconhecidos ✓" +
                    if (result.duplicatesRemoved > 0) {
                        " (${result.duplicatesRemoved} repetido(s) removido(s))"
                    } else ""
            }
            countLabel.visibility =
                if (countLabel.text.isEmpty()) View.GONE else View.VISIBLE
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                refreshCount()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
            addView(countLabel)
            addView(TextView(this@DownloadActivity).apply {
                text = "Baixa só esses vídeos/músicas, sem adicionar os canais " +
                    "à sua lista. Pode colar vários links, um por linha, " +
                    "ou o link de uma playlist. " +
                    "Use só para conteúdo seu ou autorizado."
                textSize = 12.5f
                setTextColor(textSecondary)
                setLineSpacing(0f, 1.25f)
                setPadding(0, dp(10), 0, 0)
            })
        }
        refreshCount()
        AlertDialog.Builder(this)
            .setTitle("Colar link")
            .setView(container)
            .setPositiveButton("Baixar MP3") { _, _ ->
                handlePastedLinks(input.text.toString(), isAudio = true)
            }
            .setNeutralButton("Baixar MP4") { _, _ ->
                handlePastedLinks(input.text.toString(), isAudio = false)
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    /**
     * Item 26: vários links colados de uma vez. Um link só usa o caminho
     * antigo; vários mostram o resumo (reconhecidos/repetidos/ignorados)
     * e entram no lote com fila pendente, cada um na pasta do canal dono,
     * sem adicionar canal nenhum à coleção.
     */
    private fun handlePastedLinks(text: String, isAudio: Boolean) {
        // 48: playlist antes de vídeo único — inclusive link
        // watch?v=...&list=..., que baixa a playlist (avisado no
        // diálogo de confirmação).
        val playlistId = PlaylistLinkOps.extractPlaylistId(text)
        if (playlistId != null) {
            handlePlaylistLink(text, playlistId, isAudio)
            return
        }
        val result = LinkBatch.extract(text)
        when {
            result.videoIds.isEmpty() -> showSimpleError(
                "Nenhum link reconhecido. Cole links de vídeo ou de " +
                    "playlist do YouTube (youtube.com/watch, youtu.be, " +
                    "shorts ou playlist), um ou vários."
            )
            result.videoIds.size == 1 ->
                handlePastedLink(text, isAudio)
            else -> {
                val format = if (isAudio) "MP3" else "MP4"
                val message = StringBuilder()
                message.append(
                    "${result.videoIds.size} links serão baixados em $format, " +
                        "um a um, cada um na pasta do canal dono. " +
                        "Nenhum canal entra na sua lista."
                )
                if (result.duplicatesRemoved > 0) {
                    message.append(
                        "\n\n${result.duplicatesRemoved} link(s) repetido(s) " +
                            "foram removidos."
                    )
                }
                if (result.ignored.isNotEmpty()) {
                    message.append(
                        "\n\nNão reconhecidos (serão ignorados):"
                    )
                    result.ignored.take(5).forEach { message.append("\n• $it") }
                    if (result.ignored.size > 5) {
                        message.append("\n• … e mais ${result.ignored.size - 5}")
                    }
                }
                AlertDialog.Builder(this)
                    .setTitle("Baixar ${result.videoIds.size} links?")
                    .setMessage(message.toString())
                    .setPositiveButton("Baixar $format") { _, _ ->
                        startPastedBatch(result.videoIds, isAudio)
                    }
                    .setNegativeButton("Cancelar", null)
                    .showMotion()
            }
        }
    }

    /**
     * 1.11.0 (48): playlist pelo link. Busca em thread, confirma com
     * contagem (total, indisponíveis, teto, já baixados), escolha
     * MP3/MP4 e enfileira em segundo plano pulando duplicadas.
     * O resumo fica registrado na central de notificações.
     */
    private fun handlePlaylistLink(
        text: String,
        playlistId: String,
        initialIsAudio: Boolean
    ) {
        setStatus("Buscando a playlist…")
        toast("Buscando a playlist…")
        netExecutor.execute {
            val result = try {
                NewPipeSupport.fetchPlaylist(playlistId)
            } catch (t: Throwable) {
                if (t is InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                DownloadLog.log(
                    "Playlist $playlistId falhou " +
                        "[${t.javaClass.simpleName}]: ${t.message}"
                )
                null
            }
            mainHandler.post {
                setStatus("")
                if (isFinishing || isDestroyed) return@post
                if (result == null) {
                    showSimpleError(
                        "Não consegui abrir essa playlist. " +
                            "Confira o link e a internet e tente de novo."
                    )
                    return@post
                }
                showPlaylistConfirm(text, playlistId, result, initialIsAudio)
            }
        }
    }

    private fun showPlaylistConfirm(
        text: String,
        playlistId: String,
        result: PlaylistFetchResult,
        initialIsAudio: Boolean
    ) {
        // Sem repetir vídeo dentro da própria playlist.
        val uniqueVideos = result.videos.distinctBy { it.videoId }
        val cap = PlaylistLinkOps.MAX_PLAYLIST_ITEMS
        val candidates = uniqueVideos.take(cap)
        val availableTotal = maxOf(
            uniqueVideos.size,
            (result.totalFound - result.unavailableCount).coerceAtLeast(0)
        )
        val overCap = (availableTotal - cap).coerceAtLeast(0)
        val totalFound = maxOf(result.totalFound, uniqueVideos.size)
        // Nome: o contrato da busca não traz o nome da playlist; se
        // os vídeos forem de um canal salvo, mostra o canal.
        val ownerChannel = result.ownerIds.values
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            ?.let { ownerId -> channels.firstOrNull { it.id == ownerId } }
        val playlistName = ownerChannel?.displayName ?: "Playlist do YouTube"
        val hadVideoToo = extractVideoId(text) != null
        val hadOtherLinks = LinkBatch.extract(text).videoIds.size > 1

        var chosenIsAudio = initialIsAudio

        val duplicatesCache = HashMap<Boolean, Int>()
        fun duplicatesFor(isAudio: Boolean): Int =
            duplicatesCache.getOrPut(isAudio) {
                candidates.count { video ->
                    val owner = result.ownerIds[video.videoId]
                        ?.let { ownerId ->
                            channels.firstOrNull { it.id == ownerId }
                        }
                    isAlreadyDownloaded(video, isAudio, owner = owner) ||
                        (isAudio && equivalentInLibrary(video, owner) != null)
                }
            }

        val summary = TextView(this).apply {
            textSize = 14f
            setTextColor(textPrimary)
            setLineSpacing(0f, 1.3f)
        }
        fun refreshSummary() {
            val format = if (chosenIsAudio) "MP3" else "MP4"
            val duplicates = duplicatesFor(chosenIsAudio)
            val entering = (candidates.size - duplicates).coerceAtLeast(0)
            val lines = ArrayList<String>()
            if (hadVideoToo) {
                lines.add(
                    "Esse link tinha um vídeo e uma playlist: " +
                        "vou baixar a playlist inteira."
                )
            }
            if (hadOtherLinks) {
                lines.add(
                    "Encontrei uma playlist no texto colado: " +
                        "os outros links ficam de fora desta vez."
                )
            }
            lines.add("Vídeos na playlist: $totalFound")
            if (result.unavailableCount > 0) {
                lines.add(
                    "Indisponíveis (privados/removidos): " +
                        "${result.unavailableCount}"
                )
            }
            if (overCap > 0) {
                lines.add(
                    "Teto de $cap por vez: entram ${candidates.size} " +
                        "e $overCap ficam de fora."
                )
            }
            if (duplicates > 0) {
                lines.add(
                    "Já baixados em $format (pulados): $duplicates"
                )
            }
            val qualityNote = if (chosenIsAudio) {
                " (${DownloadQuality.audioLabel(currentAudioQuality())})"
            } else {
                " (${currentVideoQuality()}p)"
            }
            lines.add(
                "Entram na fila agora: $entering em $format$qualityNote, " +
                    "em segundo plano, cada um na pasta do canal dono. " +
                    "Nenhum canal entra na sua lista."
            )
            summary.text = lines.joinToString("\n\n")
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(summary)
        }
        val formatRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, 0)
        }
        lateinit var mp3Button: Button
        lateinit var mp4Button: Button
        fun styleFormatButtons() {
            fun style(button: Button, selected: Boolean) {
                button.background = if (selected) {
                    dlPill()
                } else {
                    NeoUi.pill(this@DownloadActivity, false, accent, surface2)
                }
                button.setTextColor(if (selected) 0xFFFFFFFF.toInt() else textPrimary)
                button.typeface = Typeface.create(
                    Typeface.DEFAULT,
                    if (selected) Typeface.BOLD else Typeface.NORMAL
                )
            }
            style(mp3Button, chosenIsAudio)
            style(mp4Button, !chosenIsAudio)
        }
        fun formatButton(label: String, isAudio: Boolean): Button =
            dlSecondaryButton(label).apply {
                textSize = 13.5f
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(8), 0, dp(8), 0)
                contentDescription = "Baixar a playlist em $label"
                setOnClickListener {
                    chosenIsAudio = isAudio
                    styleFormatButtons()
                    refreshSummary()
                }
            }
        mp3Button = formatButton("MP3", isAudio = true)
        mp4Button = formatButton("MP4", isAudio = false)
        formatRow.addView(
            mp3Button,
            LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                marginEnd = dp(8)
            }
        )
        formatRow.addView(
            mp4Button, LinearLayout.LayoutParams(0, dp(48), 1f)
        )
        container.addView(formatRow)
        styleFormatButtons()
        refreshSummary()

        val scroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle(playlistName)
            .setView(scroll)
            .setPositiveButton("Baixar playlist") { _, _ ->
                enqueuePlaylist(
                    playlistId, playlistName, result, candidates,
                    overCap, chosenIsAudio
                )
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    private fun enqueuePlaylist(
        playlistId: String,
        playlistName: String,
        result: PlaylistFetchResult,
        candidates: List<VideoItem>,
        overCap: Int,
        isAudio: Boolean
    ) {
        val pending = ArrayList<PendingDownload>()
        var duplicates = 0
        for (video in candidates) {
            val ownerId = result.ownerIds[video.videoId] ?: ""
            val owner = channels.firstOrNull { it.id == ownerId }
            // Duplicada (já baixada ou música equivalente) pula,
            // como no lote de sempre.
            if (isAlreadyDownloaded(video, isAudio, owner = owner) ||
                (isAudio && equivalentInLibrary(video, owner) != null)
            ) {
                duplicates++
                continue
            }
            pending.add(
                PendingDownload(
                    videoId = video.videoId,
                    title = video.title,
                    isAudio = isAudio,
                    channelId = ownerId,
                    channelName = owner?.displayName ?: "",
                    audioQuality = currentAudioQuality(),
                    videoQuality = currentVideoQuality()
                )
            )
        }
        if (pending.isEmpty()) {
            val unavailableNote = if (result.unavailableCount > 0) {
                ", ${result.unavailableCount} indisponível(is)"
            } else {
                ""
            }
            toast(
                "Nada novo para baixar dessa playlist: " +
                    "$duplicates já baixado(s)$unavailableNote."
            )
            return
        }
        val format = if (isAudio) "MP3" else "MP4"
        withStoragePermission {
            val added = enqueueDownloads(pending)
            val alreadyQueued = (pending.size - added).coerceAtLeast(0)
            val skippedParts = ArrayList<String>()
            if (duplicates > 0) {
                skippedParts.add("$duplicates já baixado(s) pulado(s)")
            }
            if (alreadyQueued > 0) {
                skippedParts.add("$alreadyQueued já estava(m) na fila")
            }
            if (result.unavailableCount > 0) {
                skippedParts.add(
                    "${result.unavailableCount} indisponível(is)"
                )
            }
            if (overCap > 0) {
                skippedParts.add(
                    "$overCap fora do teto de " +
                        "${PlaylistLinkOps.MAX_PLAYLIST_ITEMS} por vez"
                )
            }
            // Resumo no sino, mesmo se a notificação do Android
            // estiver negada (a central é a fonte da verdade).
            try {
                NotificationCenterStore(this).add(
                    AppNotification(
                        id = "playlist:$playlistId:" +
                            System.currentTimeMillis(),
                        type = NotificationTypes.DOWNLOAD_DONE,
                        title = "Playlist na fila: $added vídeo(s) " +
                            "em $format",
                        body = playlistName + if (skippedParts.isEmpty()) {
                            ""
                        } else {
                            " • " + skippedParts.joinToString(" • ")
                        },
                        channelName = playlistName,
                        isAudio = isAudio
                    )
                )
                GearButton.refresh(this, gearWrap)
            } catch (ignored: Throwable) {
            }
        }
    }

    private fun startPastedBatch(videoIds: List<String>, isAudio: Boolean) {
        // Conhecidos (canal atual / busca em todos) já entram com dono e
        // título; os demais entram sem canal e o lote identifica o dono
        // de cada um antes de baixar (canal efêmero, nada persistido).
        val pending = videoIds.map { videoId ->
            val row = allResults.firstOrNull { it.video.videoId == videoId }
            val known = allVideos.firstOrNull { it.videoId == videoId }
            when {
                row != null -> PendingDownload(
                    videoId = videoId,
                    title = row.video.title,
                    isAudio = isAudio,
                    channelId = row.channel.id,
                    channelName = row.channel.displayName,
                    audioQuality = currentAudioQuality(),
                    videoQuality = currentVideoQuality()
                )
                known != null -> PendingDownload(
                    videoId = videoId,
                    title = known.title,
                    isAudio = isAudio,
                    channelId = activeChannel?.id ?: "",
                    channelName = activeChannel?.displayName ?: "",
                    audioQuality = currentAudioQuality(),
                    videoQuality = currentVideoQuality()
                )
                else -> PendingDownload(
                    videoId = videoId,
                    title = videoId,
                    isAudio = isAudio,
                    audioQuality = currentAudioQuality(),
                    videoQuality = currentVideoQuality()
                )
            }
        }
        withStoragePermission { enqueueDownloads(pending) }
    }

    private fun handlePastedLink(text: String, isAudio: Boolean) {
        val videoId = extractVideoId(text)
        if (videoId == null) {
            showSimpleError(
                "Link não reconhecido. Cole um link de vídeo do YouTube " +
                    "(youtube.com/watch, youtu.be ou shorts)."
            )
            return
        }
        val knownRow = allResults.firstOrNull { it.video.videoId == videoId }
        if (knownRow != null) {
            startSingle(knownRow.video, isAudio, ephemeralOwner = knownRow.channel)
            return
        }
        val known = allVideos.firstOrNull { it.videoId == videoId }
        if (known != null) {
            startSingle(known, isAudio)
            return
        }
        setStatus("Identificando o canal do vídeo…")
        netExecutor.execute {
            var player: PlayerData? = null
            var lastError: Throwable? = null
            DownloadLog.begin("Colar link: vídeo $videoId")
            try {
                player = NewPipeSupport.fetchPlayerInfo(videoId, applicationContext)
            } catch (t: Throwable) {
                lastError = t
            }
            if (player == null) {
                for (clientIndex in YouTubeClient.CLIENTS.indices.take(3)) {
                    try {
                        player = YouTubeClient.fetchPlayerRaw(videoId, clientIndex)
                        break
                    } catch (t: Throwable) {
                        lastError = t
                    }
                }
            }
            val data = player
            mainHandler.post {
                setStatus("")
                if (isFinishing || isDestroyed) return@post
                if (data == null) {
                    showSimpleError(
                        lastError?.message
                            ?: "Não consegui identificar esse vídeo. Tente de novo."
                    )
                    return@post
                }
                val item = VideoItem(
                    videoId = data.videoId,
                    title = data.title,
                    meta = formatViews(data.viewCount),
                    durationText = formatDuration(data.lengthSeconds)
                )
                // 1.4.1: Colar link baixa direto. Canal já salvo: baixa sem
                // trocar o canal ativo. Canal não salvo: dono entra só numa
                // lista efêmera deste download — nada é persistido, nenhum
                // chip novo, nenhum diálogo de adicionar canal.
                val owner = channels.firstOrNull { it.id == data.channelId }
                if (owner != null) {
                    // Dono salvo: baixa na pasta dele, sem trocar ativo.
                    startSingle(item, isAudio, owner)
                } else {
                    val ephemeralOwner = ChannelInfo(
                        id = data.channelId,
                        name = data.author.takeIf {
                            !YouTubeClient.isGenericChannelName(it)
                        } ?: "Canal"
                    )
                    startSingle(item, isAudio, ephemeralOwner)
                }
            }
        }
    }

    // ------------------------------------------------------------------ download

    private fun withStoragePermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingAction = action
            requestPermissions(
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQUEST_STORAGE
            )
            return
        }
        action()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_STORAGE) {
            val action = pendingAction
            pendingAction = null
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED && action != null
            ) {
                action()
            } else {
                toast("Preciso da permissão de armazenamento para salvar em Música/Filmes.")
            }
        }
    }

    private fun startSingle(
        item: VideoItem,
        isAudio: Boolean,
        ephemeralOwner: ChannelInfo? = null,
        force: Boolean = false
    ) {
        // 38: avisa antes de baixar música que já está na biblioteca
        // (quem já confirmou no diálogo do vídeo vem com force=true).
        if (isAudio && !force) {
            val equivalent = equivalentInLibrary(
                item, ephemeralOwner ?: activeChannel
            )
            if (equivalent != null) {
                AlertDialog.Builder(this)
                    .setTitle("Você já tem essa música")
                    .setMessage(
                        "\"${equivalent.title}\" — ${equivalent.artist} " +
                            "já está na sua biblioteca.\n\n" +
                            "Baixar de novo mesmo assim?"
                    )
                    .setPositiveButton("Baixar mesmo assim") { _, _ ->
                        startSingle(item, isAudio, ephemeralOwner, force = true)
                    }
                    .setNegativeButton("Cancelar", null)
                    .showMotion()
                return
            }
        }
        val owner = ephemeralOwner ?: activeChannel
        withStoragePermission {
            enqueueDownloads(
                listOf(
                    PendingDownload(
                        videoId = item.videoId,
                        title = item.title,
                        isAudio = isAudio,
                        channelId = owner?.id ?: "",
                        channelName = owner?.displayName ?: "",
                        force = force,
                        audioQuality = currentAudioQuality(),
                        videoQuality = currentVideoQuality()
                    )
                )
            )
        }
    }

    private fun startBatch(isAudio: Boolean) {
        // Seleção guarda o dono de cada vídeo: o lote pode misturar
        // canais e cada item baixa na pasta do seu canal.
        var rows = selectedIds.mapNotNull { selectedOwners[it] }
        if (rows.isEmpty()) {
            val channel = activeChannel
            if (channel != null) {
                rows = allVideos
                    .filter { selectedIds.contains(it.videoId) }
                    .map { ChannelVideo(channel, it) }
            }
        }
        if (rows.isEmpty()) {
            toast("Selecione pelo menos um vídeo.")
            return
        }
        // 49: lote de um canal só segue o formato preferido dele;
        // lote misto segue a escolha da tela (MP3/MP4 apertado).
        val singleChannel = rows.map { it.channel.id }.distinct()
            .singleOrNull()?.let { id ->
                rows.first { it.channel.id == id }.channel
            }
        // 2.10.0: escolha explícita MP3/MP4 da tela vence a
        // preferência do canal (antes MP4 virava MP3 sozinho).
        val effectiveIsAudio = isAudio
        // 49: seleção/lote filtra pelas regras de cada canal dono
        // (Shorts, duração, palavras) e informa o que pulou.
        val rulesByChannel = HashMap<String, ChannelRules>()
        val kept = ArrayList<ChannelVideo>()
        val skipped = ArrayList<Pair<VideoItem, String>>()
        for (row in rows) {
            // 1.12.0: resultado da busca no YouTube foi escolhido na
            // mão; regra de canal (que nem está na coleção) não barra.
            val reason = if (youtubeMode) {
                null
            } else {
                val rules = rulesByChannel.getOrPut(row.channel.id) {
                    rulesForChannel(row.channel.id)
                }
                ChannelRulesOps.skipReason(row.video, rules)
            }
            if (reason == null) kept.add(row) else skipped.add(row.video to reason)
        }
        if (kept.isEmpty()) {
            // Mantém a seleção para a pessoa ajustar ou baixar um a um.
            toast("Nada baixado. " + skippedByRulesNote(skipped))
            return
        }
        val pending = kept.map { row ->
            PendingDownload(
                videoId = row.video.videoId,
                title = row.video.title,
                isAudio = effectiveIsAudio,
                channelId = row.channel.id,
                channelName = row.channel.displayName,
                audioQuality = currentAudioQuality(),
                videoQuality = currentVideoQuality()
            )
        }
        setSelectionMode(false)
        withStoragePermission {
            enqueueDownloads(
                pending, extraNote = skippedByRulesNote(skipped)
            )
        }
    }

    // ------------------------------------------------------------------ diagnóstico

    private fun copyToClipboard(label: String, text: String) {
        try {
            val clipboard =
                getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
            toast("Copiado ✓ Cola onde quiser (ex.: mandar pro Sol).")
        } catch (t: Throwable) {
            toast("Não consegui copiar.")
        }
    }

    private fun showLastLog() {
        if (isFinishing || isDestroyed) return
        val text = DownloadLog.lastLog(applicationContext)
            .ifBlank { "Nenhuma tentativa registrada ainda. Baixe algo ou toque em Testar conexão." }
        showCopyableDialog("Último log", text)
    }

    private fun showCopyableDialog(title: String, text: String) {
        if (isFinishing || isDestroyed) return
        val textView = TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(textPrimary)
            setTextIsSelectable(true)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        val scroll = android.widget.ScrollView(this).apply { addView(textView) }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("Copiar") { _, _ -> copyToClipboard(title, text) }
            .setNegativeButton("Fechar", null)
            .showMotion()
    }

    /**
     * Teste de conexão passo a passo (background): resolver canal, listar
     * vídeos, extrair vídeo conhecido com PO token e probe de 1 byte além
     * de 1 MiB. Resultado visível, selecionável e copiável.
     */
    private fun runConnectionTest() {
        if (isFinishing || isDestroyed) return
        val textView = TextView(this).apply {
            text = "Testando…"
            textSize = 13f
            setTextColor(textPrimary)
            setTextIsSelectable(true)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        val scroll = android.widget.ScrollView(this).apply { addView(textView) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Testar conexão")
            .setView(scroll)
            .setPositiveButton("Copiar", null)
            .setNegativeButton("Fechar", null)
            .showMotion()
        // Copiar sem fechar o diálogo.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            copyToClipboard("Teste de conexão Guren Player", textView.text.toString())
        }

        DownloadLog.begin("Teste de conexão")
        netExecutor.execute {
            val lines = ArrayList<String>()
            fun step(line: String) {
                lines.add(line)
                DownloadLog.log(line)
                val snapshot = lines.joinToString("\n")
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) textView.text = snapshot
                }
            }
            step("Guren Player — teste de conexão")

            // (1) Resolver canal UNIONZ
            var channelId = ChannelInfo.UNIONZ.id
            try {
                val channel = YouTubeClient.resolveChannel(
                    ChannelInput.ByHandle("@unionzgeekmusic")
                )
                channelId = channel.id
                step("1) Resolver canal @unionzgeekmusic: OK — ${channel.displayName} (${channel.id})")
            } catch (t: Throwable) {
                step(
                    "1) Resolver canal @unionzgeekmusic: ERRO " +
                        "[${t.javaClass.simpleName}] ${t.message}"
                )
            }

            // (2) Listar vídeos do canal
            try {
                val videos = YouTubeClient.fetchChannelVideos(channelId)
                step(
                    "2) Listar vídeos do canal: OK — ${videos.size} vídeos" +
                        (videos.firstOrNull()?.let { "; primeiro: ${it.title}" } ?: "")
                )
            } catch (t: Throwable) {
                step(
                    "2) Listar vídeos do canal: ERRO " +
                        "[${t.javaClass.simpleName}] ${t.message}"
                )
            }

            // (3) Extrair vídeo conhecido pelo extractor (com PO token)
            var player: PlayerData? = null
            try {
                player = NewPipeSupport.fetchPlayerInfo(
                    "566t18zsoC8", applicationContext
                )
                step(
                    "3) Extrair Geek Aleatório (566t18zsoC8): OK — " +
                        "${player.formats.size} formatos, canal ${player.author}; " +
                        "PO token: ${NewPipeSupport.poTokenStatus()}"
                )
            } catch (t: Throwable) {
                step(
                    "3) Extrair Geek Aleatório (566t18zsoC8): ERRO " +
                        "[${t.javaClass.simpleName}] ${t.message}; " +
                        "PO token: ${NewPipeSupport.poTokenStatus()}"
                )
            }

            // (4) Probe 1 byte além de 1 MiB no formato de áudio
            val audio = player?.formats
                ?.filter { it.isAudio && !it.muxed }
                ?.maxByOrNull { it.bitrate }
                ?: player?.formats?.firstOrNull()
            if (audio == null) {
                step("4) Probe de áudio (1 byte além de 1 MiB): PULADO — sem formato da etapa 3")
            } else {
                try {
                    val code = YouTubeClient.probeUrl(
                        audio.url,
                        audio.userAgent.ifBlank { player?.userAgent ?: "" },
                        audio.contentLength
                    )
                    val verdict = when {
                        code == -1 -> "ERRO sem conexão (offline?)"
                        YouTubeClient.probePassed(code, audio.contentLength) ->
                            "OK — servidor liberou além de 1 MiB"
                        else -> "ERRO — servidor recusou"
                    }
                    step(
                        "4) Probe de áudio (1 byte além de 1 MiB, itag ${audio.itag}): " +
                            "$verdict (HTTP $code)"
                    )
                } catch (t: Throwable) {
                    step(
                        "4) Probe de áudio: ERRO " +
                            "[${t.javaClass.simpleName}] ${t.message}"
                    )
                }
            }
            step("Fim do teste. Toque em Copiar para mandar esse resultado.")
        }
    }

    private fun showSimpleError(message: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle("Não deu certo")
            .setMessage(message)
            .setPositiveButton("Beleza", null)
            .showMotion()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        PlayerManager.removeListener(musicalListener)
        closePreview()
        allSearchGeneration++
        mainHandler.removeCallbacks(allSearchDebounce)
        // 2.6.1: encerra os pools da tela (download de verdade é
        // do serviço e segue em segundo plano). Sem isso, recriar
        // a tela acumulava threads segurando a Activity.
        allSearchExecutor.shutdownNow()
        ytExecutor.shutdownNow()
        ioExecutor.shutdownNow()
        netExecutor.shutdownNow()
        thumbExecutor.shutdownNow()
        // 1.10.0: sair da tela NÃO cancela o download — ele segue em
        // segundo plano no serviço e avisa na central quando terminar.
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_APPEARANCE = "open_download_appearance"

        private const val REQUEST_STORAGE = 1001
    }
}
