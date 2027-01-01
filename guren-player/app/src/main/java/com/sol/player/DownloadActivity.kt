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
    internal var dlColorsCache: DownloadColors? = null
    internal var dlColorsKey: List<Any?>? = null
    internal val dlColors: DownloadColors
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
    internal val bg: Int get() = dlColors.bg
    internal val surface: Int get() = dlColors.surface
    internal val surface2: Int get() = dlColors.surface2
    internal val surface3: Int get() = dlColors.surface3
    internal val textPrimary: Int get() = dlColors.textPrimary
    internal val textSecondary: Int get() = dlColors.textSecondary
    internal val accent: Int get() = dlColors.accent
    internal val onAccent: Int get() = dlColors.onAccent

    internal fun dlPill() = SolTheme.pillWith(
        dlColors.accentSoft, dlColors.accent, dlColors.accentDeep
    )

    internal fun dlCard(radiusDp: Int = -1) =
        SolTheme.downloadCard(this, dl, dlColors, radiusDp)

    internal fun dlPrimaryButton(
        label: String, onClick: () -> Unit = {}
    ): Button = SolTheme.primaryButton(this, label, onClick).apply {
        background = dlPill()
        setTextColor(onAccent)
    }

    internal fun dlSecondaryButton(label: String): Button =
        SolTheme.secondaryButton(this, label).apply {
            background = NeoUi.pill(
                this@DownloadActivity, false, accent, surface2
            )
            setTextColor(textPrimary)
        }

    // Textos com a cor efetiva da área (preset Claro = texto escuro).
    internal fun dlTitle(text: String, sizeSp: Float = 26f): TextView =
        SolTheme.title(this, text, sizeSp).apply {
            setTextColor(textPrimary)
        }

    internal fun dlSection(text: String, sizeSp: Float): TextView =
        SolTheme.sectionTitle(this, text, sizeSp).apply {
            setTextColor(textPrimary)
        }

    internal fun dlBody(
        text: String, sizeSp: Float = 15f, bold: Boolean = false
    ): TextView = SolTheme.body(this, text, sizeSp, bold).apply {
        setTextColor(textPrimary)
    }

    internal fun dlCaption(text: String, sizeSp: Float = 12.5f): TextView =
        SolTheme.caption(this, text, sizeSp).apply {
            setTextColor(textSecondary)
        }

    internal lateinit var store: DownloadStore
    internal lateinit var listView: ListView
    internal lateinit var statusText: TextView
    internal lateinit var channelChips: LinearLayout
    internal lateinit var selectionBar: LinearLayout
    internal lateinit var selectionCount: TextView
    internal lateinit var adapter: VideoAdapter
    internal lateinit var emptyContainer: LinearLayout
    internal lateinit var emptyText: TextView
    internal lateinit var emptyIcon: ImageView
    internal lateinit var newButton: Button
    internal lateinit var pendingBar: LinearLayout
    internal lateinit var pendingText: TextView
    internal val pendingStore by lazy { PendingDownloadStore(this) }
    internal val seenStore by lazy { SeenStore(this) }
    /** Vídeos novos do canal ativo nesta visita (selo NOVO + Baixar novos). */
    internal var newVideoIdsSession: Set<String> = emptySet()

    internal var channels: List<ChannelInfo> = emptyList()
    internal var activeChannel: ChannelInfo? = null
    internal var allVideos: List<VideoItem> = emptyList()
    internal var filterText: String = ""

    // Busca em todos os canais: desligada por padrão (canal atual).
    internal lateinit var searchInput: EditText
    internal lateinit var scopeCurrentButton: Button
    internal lateinit var scopeAllButton: Button
    internal var searchAllChannels = false
    internal var allResults: List<ChannelVideo> = emptyList()
    /** Selo NOVO por canal dono (o do canal ativo vem da sessão). */
    internal var newIdsByChannel: Map<String, Set<String>> = emptyMap()
    /** Última busca de lista por canal nesta sessão (frescor do cache). */
    internal val channelFetchedAt = HashMap<String, Long>()

    /**
     * 2.16.2: geração de refresh por canal. Resultado velho de
     * refreshFromNetwork não sobrescreve tela nem cache do
     * refresh mais novo do mesmo canal.
     */
    internal val channelRefreshGenerations = HashMap<String, Int>()
    @Volatile
    internal var allSearchGeneration = 0
    internal var allSearchRunning = false
    internal var allSearchWifiNote = false
    internal val allSearchExecutor = Executors.newSingleThreadExecutor()
    internal val allSearchDebounce = Runnable {
        if (searchAllChannels) runAllChannelSearch()
    }

    // 1.12.0: busca no YouTube (preferência por músicas). Modo
    // separado dos canais: a tela abre sempre nos canais/tela
    // inicial de baixadas; YouTube só quando ele toca no botão.
    internal var youtubeMode = false
    internal lateinit var modeChannelsButton: Button
    internal lateinit var modeYoutubeButton: Button
    internal lateinit var chipsScrollView: HorizontalScrollView
    internal var channelsHeaderView: View? = null
    internal lateinit var scopeRowView: LinearLayout
    internal lateinit var filterRowView: LinearLayout
    internal lateinit var ytHistoryRow: LinearLayout
    // 2.4.1: filtros fechados atrás de um botão compacto; o
    // painel guarda modo, escopo, filtros e buscas recentes.
    internal lateinit var filtersButton: Button
    internal lateinit var filtersPanel: LinearLayout
    internal var filtersDialog: AlertDialog? = null
    internal var ytHistoryEmpty: TextView? = null
    internal lateinit var scopeBlockView: LinearLayout
    internal lateinit var filterBlockView: LinearLayout
    internal lateinit var ytHistoryBlockView: LinearLayout
    internal lateinit var ytHistoryChips: FlowLayout
    /** 1.13.1: termos separados por modo (canais x YouTube). */
    internal var modeTerms = DownloadModeTerms()
    /** Evita o TextWatcher ao trocar o texto na troca de modo. */
    internal var suppressSearchWatcher = false
    internal var ytQuery: String = ""
    internal var ytHits: List<YtSearchHit> = emptyList()
    internal var ytRows: List<ChannelVideo> = emptyList()
    internal var ytSession: YtSearchSession? = null
    internal var ytSearching = false
    internal var ytLoadingMore = false
    internal var ytError: String? = null
    internal var ytSearched = false
    @Volatile
    internal var ytGeneration = 0
    internal val ytExecutor = Executors.newSingleThreadExecutor()
    internal val ytDebounce = Runnable {
        if (youtubeMode) runYouTubeSearch()
    }

    // 1.11.2: filtro rápido + ordenação da lista (guardados).
    internal var listFilter = DownloadListFilter.TODOS
    internal var listSort = DownloadListSort.RECENTES

    // 1.12.1: filtro "Sem Shorts" da lista de download (canais e
    // busca). Ligado por padrão: Shorts são desnecessários para
    // ele; um toque desliga e a escolha fica guardada.
    internal var hideShorts = true
    internal var shortsChip: Button? = null
    internal var ytShortsChip: Button? = null
    /** Shorts ocultados na lista atual (para o status). */
    internal var lastHiddenShorts = 0
    internal val filterButtons = LinkedHashMap<DownloadListFilter, Button>()
    internal lateinit var sortButton: Button
    /** Itens esperando na fila (videoId to isAudio), p/ o card. */
    internal var pendingKeys: Set<Pair<String, Boolean>> = emptySet()
    internal var lastQueueVideoId: String? = null

    /**
     * Visual da área Baixar (1.16.0): opções granulares; os temas
     * da 1.15.x são atalhos que preenchem estas opções.
     */
    internal var dl: DownloadAppearance = DownloadAppearance.default()
    internal var bannerCard: LinearLayout? = null
    internal var bannerTitle: TextView? = null
    internal var bannerMeta: TextView? = null
    internal var bannerImage: ImageView? = null
    /** 1.15.1: evita disparar a volta ao Clássico várias vezes. */
    internal var themeFallbackScheduled = false

    internal var selectionMode = false
    internal val selectedIds = LinkedHashSet<String>()
    /** Canal dono de cada vídeo selecionado (lote pode misturar canais). */
    internal val selectedOwners = LinkedHashMap<String, ChannelVideo>()

    /**
     * Inventário real do MediaStore (1.4.4): o selo ✓ só fica se o
     * arquivo estiver no aparelho. [inventoryVerified] indica que a
     * consulta daquele formato deu certo (senão, não desmarca nada).
     */
    internal var mediaInventory: List<MediaFileEntry> = emptyList()
    /** Biblioteca local p/ o "Você já tem essa música" (38). */
    @Volatile
    internal var libraryIndex: SongEquivalence.Index? = null
    internal var audioInventoryVerified = false
    internal var videoInventoryVerified = false
    internal var firstResume = true

    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val ioExecutor = Executors.newSingleThreadExecutor()
    internal val netExecutor = Executors.newCachedThreadPool()
    internal val thumbExecutor = Executors.newFixedThreadPool(4)
    // 2.0.0: quem pede a mesma miniatura espera junto e recebe
    // (antes só a primeira célula recebia; a outra ficava em branco).
    internal val thumbWaiters =
        java.util.concurrent.ConcurrentHashMap<String, MutableList<ImageView>>()
    internal val thumbCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    internal var pendingAction: (() -> Unit)? = null

    // 1.10.0: download em segundo plano — faixa de progresso que não
    // trava a tela. 2.5.1: sem sino no cabeçalho; o selo de
    // notificações mora no ícone único do app, à esquerda.
    internal var appIconWrap: View? = null
    internal var gearWrap: View? = null
    /** Raiz da tela, para a animação própria da seção. */
    internal var downloadRootView: View? = null
    internal lateinit var downloadBanner: LinearLayout
    internal lateinit var downloadBannerText: TextView
    internal lateinit var downloadBannerBar: ProgressBar
    internal var wasQueueRunning = false
    internal var lastQueueSignature: String? = null
    // 2.11.0: Cor musical no Baixar — destaque com que a tela
    // foi desenhada; trocou a musica/paleta, recolore sem
    // perder rolagem nem estado (applyDownloadAppearance).
    internal var lastAppliedAccent: Int = 0
    internal val musicalListener = object : PlayerManager.Listener {
        override fun onSongChanged(song: Song?) {
            mainHandler.post { refreshMusicalColors(song) }
        }

        override fun onPlayStateChanged(isPlaying: Boolean) = Unit
        override fun onProgress(position: Int, duration: Int) = Unit
    }

    internal fun refreshMusicalColors(song: Song?) {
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

    internal fun recolorDownload() {
        if (SolTheme.accent == lastAppliedAccent) return
        dlColorsCache = null
        dlColorsKey = null
        applyDownloadAppearance(dl, force = true)
        lastAppliedAccent = SolTheme.accent
    }

    internal val queueListener: (DownloadQueueManager.State) -> Unit = { state ->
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
    internal lateinit var previewBar: LinearLayout
    internal lateinit var previewTitle: TextView
    internal lateinit var previewState: TextView
    internal lateinit var previewPlayButton: Button
    internal var previewPlayer: MediaPlayer? = null
    internal var previewRow: ChannelVideo? = null
    internal var previewLoading = false
    internal var previewPrepared = false
    internal var previewPlaying = false
        set(value) {
            field = value
            // Atualização pronta não interrompe a prévia (2.3.0).
            UpdateChecker.setPreviewPlaying(value)
        }
    internal var previewCompleted = false
    internal var previewError = false
    @Volatile
    internal var previewGeneration = 0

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
    internal fun handleOpenIntent(openIntent: Intent) {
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
        reloadChannelsIfChanged()
        updatePendingBanner()
        refreshDownloadedState()
    }

    /**
     * Um backup importado (ou outra tela) grava canais enquanto
     * esta fica viva atrás: sem reler, parecia não haver nenhum
     * até adicionar um à mão.
     */
    private fun reloadChannelsIfChanged() {
        val stored = store.loadChannels()
        if (stored == channels) return
        channels = stored
        val savedActive = store.activeChannelId()
        activeChannel = channels.firstOrNull { it.id == savedActive }
            ?: channels.firstOrNull()
        rebuildChannelChips()
        loadActiveChannel(refresh = true)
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

    internal fun dp(value: Int): Int = SolTheme.dp(this, value)

    internal fun rounded(color: Int, radiusDp: Int): GradientDrawable =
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
    override fun onBackPressed() {
        if (selectionMode) {
            changeSelectionMode(false)
        } else {
            // Voltar previsível: de Baixar volta para Músicas.
            TopNav.goLibrary(this, NavDest.MUSICAS)
        }
    }

    /**
     * 1.13.0: tocar num resultado da busca abre o player completo
     * em streaming, com a fila sendo os resultados visíveis.
     */
    internal fun applyDownloadAppearance(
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

    internal fun updatePendingBanner() {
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

    internal fun updateDownloadBanner(state: DownloadQueueManager.State) {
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

    internal fun updateFiltersButtonSummary() {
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
    internal fun showFiltersPanel() {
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

    internal fun updateFilterButtons() {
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

    internal fun updateModeButtons() {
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
    /** Lista do Baixar deslizando como contêiner inteiro. */
    internal fun animateDownloadList(direction: Int) {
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

    internal fun rebuildYtHistoryChips() {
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

    internal fun updateScopeButtons() {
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
    internal fun setSearchScope(all: Boolean) {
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
    internal fun updateNewButton() {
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

    internal inner class VideoAdapter : BaseAdapter() {
        internal var items: List<ChannelVideo> = emptyList()

        fun setItems(newItems: List<ChannelVideo>) {
            items = newItems
            notifyDataSetChanged()
        }

        internal val grid: Boolean
            get() = dl.isGrid

        override fun getCount(): Int =
            if (grid) (items.size + 1) / 2 else items.size

        override fun getItem(position: Int): ChannelVideo =
            items[if (grid) position * 2 else position]

        override fun getItemId(position: Int): Long =
            if (position < 0 || position >= count) -1L
            else getItem(position).video.videoId.hashCode().toLong()

        internal fun actionButton(label: String, iconRes: Int): Button =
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

        internal fun styleAction(button: Button, primary: Boolean, done: Boolean) {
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

        internal fun overlayBadge(): TextView = TextView(this@DownloadActivity).apply {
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
        internal fun buildCell(): Pair<LinearLayout, RowHolder> {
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

        internal fun getViewInternal(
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

        internal fun onCellClick(row: ChannelVideo) {
            if (selectionMode) {
                toggleSelected(row)
            } else if (youtubeMode) {
                openStreamPlayer(row)
            } else {
                showDownloadOptions(row)
            }
        }

        internal fun onCellLongClick(row: ChannelVideo): Boolean {
            if (selectionMode) return false
            changeSelectionMode(true)
            selectedIds.add(row.video.videoId)
            selectedOwners[row.video.videoId] = row
            updateSelectionUi()
            notifyDataSetChanged()
            return true
        }

        internal fun bindCell(holder: RowHolder, channelVideo: ChannelVideo) {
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

        internal fun badge(text: String, bgColor: Int, fgColor: Int): TextView {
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

    internal class RowHolder(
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

    internal fun changeSelectionMode(enabled: Boolean) {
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

    internal fun startPreview(row: ChannelVideo) {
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

    internal fun playPreviewStream(stream: PreviewStream, generation: Int) {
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
    internal fun togglePreview() {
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

    /** Fecha a barra e libera tudo (Fechar, sair da tela). */
    internal fun closePreview() {
        val hadPreview = previewRow != null || previewPlayer != null
        releasePreviewPlayer()
        previewRow = null
        if (::previewBar.isInitialized) previewBar.visibility = View.GONE
        if (hadPreview && ::adapter.isInitialized) {
            adapter.notifyDataSetChanged()
        }
    }

    internal fun updatePreviewUi(state: String) {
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

    internal fun showDownloadOptions(row: ChannelVideo) {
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

        internal const val REQUEST_STORAGE = 1001
    }
}
