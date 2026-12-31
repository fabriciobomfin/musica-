package com.sol.player

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.RecoverableSecurityException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.ScrollView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.GridView
import android.widget.TextView
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.Toast
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.media.MediaMetadataRetriever
import android.text.InputType
import java.io.File
import java.security.MessageDigest
import java.util.Calendar
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MainActivity : Activity() {

    // 2.14.1: Álbuns/Pastas saíram (só Artistas, a pedido dele);
    // Favoritas/Ouvidas seguem como atalhos dentro de Músicas.
    private enum class Tab { SONGS, ARTISTS, PLAYLISTS, FAVORITES, RECENTS }

    private var allSongs: List<Song> = emptyList()
    private var currentTab: Tab = Tab.SONGS
    /** Ordenação da biblioteca, persistida entre aberturas (1.8.0). */
    private var sortMode: LibrarySort = LibrarySort.TITLE
    /** Para onde o filtro "Novas primeiro" volta ao desligar. */
    private var sortBeforeRecent: LibrarySort = LibrarySort.TITLE
    private var searchQuery: String = ""
    // 2.0.0: debounce da busca e carregamento da biblioteca sem
    // duplicar threads quando onCreate/onResume pedem juntos.
    private val mainHandler =
        android.os.Handler(android.os.Looper.getMainLooper())
    private val searchDebounce = Runnable { refreshList() }
    @Volatile private var loadingSongs = false
    // 2.6.2: estado vazio só depois da primeira leitura terminar;
    // antes disso a tela não pisca "Nenhuma música encontrada".
    @Volatile private var libraryLoaded = false
    // 2.16.2: primeira leitura com erro não é biblioteca vazia:
    // estado de erro com nova tentativa (atraso crescente e ao
    // voltar ao primeiro plano, via onResume -> loadSongs).
    @Volatile private var libraryLoadFailed = false
    private var libraryRetryAttempt = 0
    private val libraryRetry = Runnable {
        if (!isFinishing && !isDestroyed && libraryLoadFailed &&
            audioPermissionGranted
        ) {
            loadSongs()
        }
    }
    @Volatile private var reloadSongsPending = false
    private var openGroup: GroupItem? = null
    /** Rolagem guardada por aba (2.14.1). */
    private val tabScroll = HashMap<Tab, Pair<Int, Int>>()
    /** Música aguardando permissão/consentimento para excluir do celular. */
    private var pendingDeleteSong: Song? = null
    /** Cópias duplicadas aguardando consentimento para excluir em lote. */
    private var pendingDeleteSongs: List<Song> = emptyList()
    private var batchDeleteAfterConsent = false
    private var audioPermissionGranted: Boolean = false
    /** Edição de música aguardando capa/consentimento (1.6.0). */
    private var pendingEdit: SongEditor.EditRequest? = null
    private var editDraftSong: Song? = null
    private var editDraftTitle: String = ""
    private var editDraftArtist: String = ""
    private var editDraftAlbum: String = ""
    private var editDraftCover: Bitmap? = null
    /** Correções de nome da faxina aguardando na fila (1.7.0). */
    private val cleanupFixQueue = ArrayList<SongEditor.EditRequest>()
    private var cleanupFixDone = 0
    private var cleanupFixFailed = 0
    /** Playlist aguardando destino do ZIP (1.6.0). */
    private var pendingZipPlaylist: GroupItem? = null
    /** Linha Regra/Coleção da aba Playlists (56/58), criada por código. */
    private var playlistsExtra: LinearLayout? = null
    // 57: exclusão de arquivos do armazenamento aguardando consentimento.
    private var pendingStorageEntries: List<StorageEntry> = emptyList()
    private var pendingStorageDeleted: List<StorageEntry> = emptyList()
    private var pendingStorageCallback:
        ((List<StorageEntry>, List<StorageEntry>) -> Unit)? = null
    /** Cache de hashes de duplicados exatos (uri+tamanho -> SHA-256). */
    private val storageHashCache = HashMap<String, String>()

    private lateinit var listView: GridView
    private lateinit var emptyContainer: LinearLayout
    private lateinit var emptyView: TextView
    private lateinit var emptyIcon: ImageView
    // 2.12.0: busca expansível pelo ícone do topo.
    private var searchExpanded = false
    /** Geração do movimento da busca (reabrir cancela recolher). */
    private var searchMotionGeneration = 0
    private var miniBeatView: BeatBarsView? = null
    private var miniBeatSongId: Long = -1L
    /** Tela de Configurações aberta (1.11.1), para atualizar valores. */
    private var settingsScreen: SettingsUi.Screen? = null
    private var settingsRefresh: (() -> Unit)? = null
    private var settingsAppearanceDirty = false

    private lateinit var groupHeader: LinearLayout
    private lateinit var groupTitle: TextView
    private lateinit var miniPlayerWrap: View
    private lateinit var miniPlayer: LinearLayout
    private lateinit var miniProgress: ProgressBar
    private lateinit var miniTitle: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniCover: ImageView
    private lateinit var miniPlay: ImageButton
    private lateinit var miniShuffle: ImageButton
    // 2.9.1: paleta da capa no mini player (sempre que há música,
    // explorando o aplicativo). Sem capa = cores do tema.
    private var miniPalette: CoverPalette? = null
    private var miniDisplayedPalette: CoverPalette? = null
    private var miniPaletteAnimator: android.animation.ValueAnimator? = null
    private lateinit var newPlaylistButton: Button
    private lateinit var mixButton: Button
    private lateinit var newFirstButton: Button
    private var searchViewRef: EditText? = null
    /** Ícone único do app no topo (2.12.0: só anima ao tocar). */
    private var appIconWrap: View? = null
    /** Engrenagem do topo: abre o menu, com o selo de não lidas. */
    private var gearWrap: View? = null

    private lateinit var songAdapter: SongAdapter
    private lateinit var groupAdapter: GroupAdapter

    private val playerListener = object : PlayerManager.Listener {
        override fun onSongChanged(song: Song?) { runOnUiThread { updateMiniPlayer() } }
        override fun onPlayStateChanged(isPlaying: Boolean) {
            runOnUiThread {
                updateMiniPlayer()
                // Pausou: se uma atualização ficou pronta durante
                // a música, agora pode apresentar a confirmação.
                if (!isPlaying) {
                    UpdateChecker.presentReady(
                        this@MainActivity, force = false
                    )
                }
            }
        }
        override fun onProgress(position: Int, duration: Int) {
            runOnUiThread {
                if (duration > 0) {
                    val target = (position.toLong() * 1000 / duration)
                        .toInt().coerceIn(0, 1000)
                    // 2.9.3: progresso do mini player desliza.
                    if (Anim.enabled(this@MainActivity) &&
                        kotlin.math.abs(target - miniProgress.progress) < 120
                    ) {
                        miniProgress.setProgress(target, true)
                    } else {
                        miniProgress.progress = target
                    }
                }
            }
        }
        override fun onQueueChanged() { runOnUiThread { updateAdapterState() } }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(AppearanceStore.wrapFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppThemeStore.repairDivergentDownloadColors(this)
        SolTheme.applySavedTheme(this)
        setContentView(R.layout.activity_main)
        PlayerManager.init(this)

        listView = findViewById(R.id.listView)
        emptyContainer = findViewById(R.id.emptyContainer)
        emptyView = findViewById(R.id.emptyView)
        emptyIcon = findViewById(R.id.emptyIcon)
        groupHeader = findViewById(R.id.groupHeader)
        groupTitle = findViewById(R.id.groupTitle)
        miniPlayerWrap = findViewById(R.id.miniPlayerWrap)
        miniPlayer = findViewById(R.id.miniPlayer)
        miniProgress = findViewById(R.id.miniProgress)
        miniTitle = findViewById(R.id.miniTitle)
        miniArtist = findViewById(R.id.miniArtist)
        miniCover = findViewById(R.id.miniCover)
        // 2.5.2: fotinha do mini player sempre quadrada, com
        // cantos arredondados, independente do formato/proporção
        // escolhidos para a página inicial.
        miniCover.layoutParams = LinearLayout.LayoutParams(
            SolTheme.dp(this, CoverDisplay.MINI_COVER_DP),
            SolTheme.dp(this, CoverDisplay.MINI_COVER_DP)
        )
        SolTheme.clipRounded(
            miniCover, CoverDisplay.MINI_COVER_RADIUS_DP
        )
        miniPlay = findViewById(R.id.miniPlay)
        miniShuffle = findViewById(R.id.miniShuffle)
        newPlaylistButton = findViewById(R.id.newPlaylistButton)
        mixButton = findViewById(R.id.mixButton)
        newFirstButton = findViewById(R.id.newFirstButton)
        sortMode = SolSettings.sortMode(this)
        if (sortMode != LibrarySort.RECENT) sortBeforeRecent = sortMode
        mixButton.setOnClickListener { playSmartMix() }
        newFirstButton.setOnClickListener {
            if (sortMode == LibrarySort.RECENT) {
                setSortMode(sortBeforeRecent)
            } else {
                sortBeforeRecent = sortMode
                setSortMode(LibrarySort.RECENT)
                Toast.makeText(
                    this, "Novas primeiro: baixadas recentes no topo ☀️",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        updateNewFirstButton()

        songAdapter = SongAdapter(this, emptyList())
        groupAdapter = GroupAdapter(this, emptyList())
        listView.adapter = songAdapter

        listView.setOnItemClickListener { _, itemView, position, _ ->
            val group = openGroup
            if (group != null || currentTab == Tab.SONGS ||
                currentTab == Tab.FAVORITES ||
                currentTab == Tab.RECENTS
            ) {
                // 2.11.0: tocar numa musica toca AQUELA musica.
                // A posicao vale na lista exibida pelo adaptador,
                // nao numa lista recalculada na hora do toque
                // (filtro/ordem/biblioteca podem ter mudado).
                val resolved = TapPlayOps.resolve(
                    songAdapter.displayedSongs(), position
                ) ?: return@setOnItemClickListener
                val song = resolved.first[resolved.second]
                // A capa do cartão voa até a capa grande do
                // player (elemento compartilhado de verdade);
                // medir/esconder antes de tocar, porque tocar
                // remonta a lista atrás.
                val cover = itemView?.findViewById<ImageView>(
                    R.id.itemCover
                )
                if (cover != null) {
                    PlayerCoverTransition.prepareEnter(
                        cover, song.id,
                        SolTheme.appearance.coverRadiusDp,
                        fromMini = false
                    )
                }
                val current = PlayerManager.currentSong
                when {
                    current?.id == song.id &&
                        PlayerManager.isPlaying -> {
                        // Já é ela tocando: só abre, sem reiniciar.
                    }
                    current?.id == song.id -> {
                        // Pausada nela: continua de onde parou.
                        PlayerManager.togglePlayPause()
                    }
                    else -> PlayerManager.play(
                        resolved.first, resolved.second
                    )
                }
                openPlayer()
            } else {
                if (itemView != null) Anim.press(itemView)
                val g = groupAdapter.getItem(position) as GroupItem
                openGroup = g
                refreshList()
                animateListMotion(direction = 1)
            }
        }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            if (openGroup == null && currentTab == Tab.PLAYLISTS) {
                val group = groupAdapter.getItem(position) as? GroupItem
                    ?: return@setOnItemLongClickListener false
                showPlaylistOptionsDialog(group)
                true
            } else if (openGroup != null || currentTab == Tab.SONGS ||
                currentTab == Tab.FAVORITES || currentTab == Tab.RECENTS
            ) {
                val song = songAdapter.displayedSongs()
                    .getOrNull(position)
                    ?: return@setOnItemLongClickListener false
                showSongOptionsDialog(song)
                true
            } else false
        }

        // Atalhos dentro de Músicas (2.14.1).
        findViewById<Button>(R.id.shortcutFavorites)
            .setOnClickListener { selectTab(Tab.FAVORITES) }
        findViewById<Button>(R.id.shortcutRecents)
            .setOnClickListener { selectTab(Tab.RECENTS) }
        findViewById<ImageButton>(R.id.backButton).setOnClickListener {
            openGroup = null
            refreshList()
            animateListMotion(direction = -1)
        }
        newPlaylistButton.setOnClickListener { showCreatePlaylistDialog() }
        addPlaylistsExtraRow()
        // Fila pelo mini player: segurar abre a fila (o toque
        // continua abrindo o player, como na ilustração).

        // 2.5.1: um ícone só no topo de Músicas — o circular com
        // fundo na cor selecionada e selo de notificações, à
        // esquerda ao lado do nome. Tocar abre o menu em tela inteira,
        // onde moram Temas, Personalização geral, Configurações
        // e Notificações. O perfil da direita saiu.
        refreshAppIcon()
        findViewById<Button>(R.id.downloadButton).setOnClickListener {
            TopNav.goDownload(this, currentDest())
        }

        val searchView = findViewById<EditText>(R.id.searchView)
        searchViewRef = searchView
        searchView.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim() ?: ""
                // 2.0.0: espera parar de digitar; filtrar/recalcular
                // grupos a cada tecla travava a digitação.
                mainHandler.removeCallbacks(searchDebounce)
                mainHandler.postDelayed(searchDebounce, 180L)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        miniPlayer.setOnClickListener {
            // Abrir pelo mini player não reinicia a música:
            // só a fotinha voa até a capa grande.
            PlayerManager.currentSong?.let { song ->
                PlayerCoverTransition.prepareEnter(
                    miniCover, song.id,
                    CoverDisplay.MINI_COVER_RADIUS_DP,
                    fromMini = true
                )
                openPlayer()
            }
        }
        miniPlayer.setOnLongClickListener {
            val song = PlayerManager.currentSong
            if (song != null) {
                PlayerCoverTransition.prepareEnter(
                    miniCover, song.id,
                    CoverDisplay.MINI_COVER_RADIUS_DP,
                    fromMini = true
                )
                openPlayer(openQueue = true)
                true
            } else {
                false
            }
        }
        miniPlayer.contentDescription =
            "Mini player. Toque para abrir o player; segure para a fila"
        miniPlay.setOnClickListener { PlayerManager.togglePlayPause() }
        miniShuffle.setOnClickListener {
            val on = PlayerManager.toggleShuffle()
            updateMiniPlayer()
            Toast.makeText(
                this,
                if (on) "Aleatório ligado" else "Aleatório desligado",
                Toast.LENGTH_SHORT
            ).show()
        }
        findViewById<ImageButton>(R.id.miniNext).setOnClickListener { PlayerManager.next() }
        // 2.12.0: busca e ordenação como ícones no topo compacto,
        // como no Lark; a busca grande só aparece quando chamada.
        findViewById<ImageButton>(R.id.searchToggleButton)
            .setOnClickListener {
                // 2.14.0: fechar a busca limpa o filtro — nada de
                // lista filtrada por busca invisível.
                if (searchExpanded) {
                    setSearchExpanded(false, clear = true)
                } else {
                    setSearchExpanded(true)
                }
            }
        // 2.14.0: texto restaurado pelo sistema após recriar a
        // tela reabre a caixa visível em vez de filtrar escondido.
        if (searchView.text?.isNotBlank() == true) {
            searchQuery = searchView.text.toString().trim()
            searchView.post { setSearchExpanded(true) }
        }
        findViewById<ImageButton>(R.id.sortTopButton)
            .setOnClickListener { showSortDialog { refreshList() } }
        findViewById<ImageButton>(R.id.searchAdjustButton)
            .setOnClickListener { setSearchExpanded(false, clear = true) }

        applyThemeColors()
        selectTab(Tab.SONGS)
        checkPermissionAndLoad()
        // Vídeo novo sem trabalho (1.8.0): agenda a verificação
        // periódica e confere ao abrir (com trava de intervalo).
        NewVideoChecker.schedule(this)
        NewVideoChecker.checkAsync(this)
        handleLibrarySearchIntent(intent)
        handleNavIntent(intent)
        handleMenuIntent(intent)
        handleUpdateReadyIntent(intent)
        // 2.3.0/2.9.4: atualização automática no Wi-Fi (verifica,
        // baixa e instala sozinho). O onResume
        // logo em seguida apresenta se já estiver pronta.
        UpdateChecker.setForeground(this)
        UpdateChecker.autoCheckAsync(this, force = false)
    }

    /** Toque na notificação de atualização pronta. */
    private fun handleUpdateReadyIntent(openIntent: Intent?) {
        if (openIntent?.getBooleanExtra(
                SolNotify.EXTRA_UPDATE_READY, false
            ) != true
        ) {
            return
        }
        openIntent.removeExtra(SolNotify.EXTRA_UPDATE_READY)
        findViewById<View>(android.R.id.content).post {
            UpdateChecker.presentReady(this, force = true)
        }
    }

    private fun checkForUpdates(manual: Boolean) {
        UpdateChecker.check(this, manual, object : UpdateChecker.Listener {
            override fun onUpdateAvailable(info: UpdateChecker.UpdateInfo) {
                runOnUiThread { showUpdateDialog(info) }
            }
            override fun onUpToDate() {
                if (manual) runOnUiThread {
                    Toast.makeText(
                        this@MainActivity,
                        "Você já está na versão mais recente " +
                            "(${UpdateChecker.currentVersionName(this@MainActivity)})",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            override fun onUnavailable() { /* Silencioso ao abrir. */ }
            override fun onError(message: String) {
                if (manual) runOnUiThread {
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                }
            }
        })
    }

    private fun showUpdateDialog(info: UpdateChecker.UpdateInfo) {
        val notes = info.notes.ifEmpty { "Correções e melhorias." }
        // Explicação do Play Protect antes de baixar/instalar,
        // só neste fluxo (2.3.0).
        val message = notes + "\n\n" +
            if (info.ready) {
                UpdateTexts.readyBody(info.versionName) + "\n\n"
            } else {
                ""
            } +
            UpdateTexts.PLAY_PROTECT_TITLE + "\n" +
            UpdateTexts.PLAY_PROTECT_BODY
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.update_available, info.versionName))
            .setMessage(message)
            .setPositiveButton(
                if (info.ready) "Instalar agora"
                else getString(R.string.update_now)
            ) { _, _ ->
                UpdateChecker.startUpdate(this, info)
            }
            .setNegativeButton(R.string.update_later) { _, _ ->
                UpdateChecker.postpone(this, info.versionCode)
            }
            .showMotion()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent != null) {
            handleLibrarySearchIntent(intent)
            handleNavIntent(intent)
            handleMenuIntent(intent)
            handleUpdateReadyIntent(intent)
        }
    }

    /** Destino vindo da barra do topo de outra tela (Baixar). */
    private fun handleNavIntent(openIntent: Intent?) {
        val dest = openIntent?.getStringExtra(TopNav.EXTRA_DEST) ?: return
        val target = TopNavLogic.fromName(dest)
        val from = TopNavLogic.fromName(
            openIntent.getStringExtra(TopNav.EXTRA_FROM)
        )
        val motion = openIntent.getBooleanExtra(
            TopNav.EXTRA_MOTION, false
        )
        openIntent.removeExtra(TopNav.EXTRA_MOTION)
        selectTab(
            when (target) {
                NavDest.PLAYLISTS -> Tab.PLAYLISTS
                NavDest.ARTISTAS -> Tab.ARTISTS
                else -> Tab.SONGS
            },
            motionDirection = if (motion) {
                TopNavLogic.direction(from, target)
            } else {
                null
            },
            motionSlideDp = TopNavLogic.slideDp(from, target)
        )
    }

    /** Abre o player sem animação do sistema (a capa voa). */
    private fun openPlayer(openQueue: Boolean = false) {
        val intent = Intent(this, PlayerActivity::class.java)
        if (openQueue) {
            intent.putExtra(PlayerActivity.EXTRA_OPEN_QUEUE, true)
        }
        Anim.startActivityNoTransition(this, intent)
    }

    /** Conteúdo da lista deslizando na direção da navegação. */
    private fun animateListMotion(direction: Int, slideDp: Int = 26) {
        if (!::listView.isInitialized) return
        val target = if (emptyContainer.visibility == View.VISIBLE) {
            emptyContainer
        } else {
            listView
        }
        Anim.contentSwap(target, direction, slideDp)
    }

    private fun currentDest(): NavDest = when (currentTab) {
        Tab.PLAYLISTS -> NavDest.PLAYLISTS
        Tab.ARTISTS -> NavDest.ARTISTAS
        // Favoritas/Ouvidas são atalhos dentro de Músicas.
        else -> NavDest.MUSICAS
    }

    /**
     * Hub de quatro itens no topo (2.14.1), no estilo da
     * antiga barra inferior. Remontada ao trocar de aba/tema
     * para o selecionado e a Cor musical acompanharem; o
     * item Baixar nunca fica selecionado aqui (abre a tela
     * Baixar, onde fica destacado).
     */
    private fun refreshTopNav() {
        val wrap = findViewById<android.widget.FrameLayout>(
            R.id.topNavWrap
        ) ?: return
        wrap.removeAllViews()
        wrap.addView(
            TopNav.buildBar(this, currentDest()) { dest ->
                when (dest) {
                    NavDest.BAIXAR -> TopNav.goDownload(this, currentDest())
                    NavDest.PLAYLISTS -> selectTab(Tab.PLAYLISTS)
                    NavDest.ARTISTAS -> selectTab(Tab.ARTISTS)
                    NavDest.MUSICAS -> selectTab(Tab.SONGS)
                }
            }
        )
        // Atalhos só na área de músicas.
        findViewById<View>(R.id.libraryShortcutsScroll)?.visibility =
            if (currentTab == Tab.SONGS ||
                currentTab == Tab.FAVORITES ||
                currentTab == Tab.RECENTS
            ) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.shortcutFavorites)?.let {
            NeoUi.styleChip(it, currentTab == Tab.FAVORITES)
        }
        findViewById<Button>(R.id.shortcutRecents)?.let {
            NeoUi.styleChip(it, currentTab == Tab.RECENTS)
        }
    }

    /**
     * Busca expansível (2.12.0): o ícone do topo abre a caixa
     * de busca com o teclado; fechar limpa a busca e devolve o
     * espaço para as capas. Histórico continua só ao procurar
     * (a busca da biblioteca filtra ao digitar, como antes).
     */
    private fun setSearchExpanded(
        expanded: Boolean, clear: Boolean = false
    ) {
        searchExpanded = expanded
        val box = findViewById<View>(R.id.searchBox) ?: return
        val generation = ++searchMotionGeneration
        if (expanded) {
            Anim.expandSearch(box, expand = true)
            searchViewRef?.requestFocus()
            val imm = getSystemService(
                android.content.Context.INPUT_METHOD_SERVICE
            ) as? android.view.inputmethod.InputMethodManager
            imm?.showSoftInput(
                searchViewRef,
                android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT
            )
        } else {
            // Limpa o filtro só quando a caixa já recolheu:
            // a lista não pula no meio do movimento, e reabrir
            // rápido cancela a limpeza (geração nova).
            Anim.expandSearch(box, expand = false) {
                if (generation != searchMotionGeneration) {
                    return@expandSearch
                }
                if (clear && searchQuery.isNotEmpty()) {
                    searchViewRef?.setText("")
                    searchQuery = ""
                    refreshList()
                }
            }
            val imm = getSystemService(
                android.content.Context.INPUT_METHOD_SERVICE
            ) as? android.view.inputmethod.InputMethodManager
            imm?.hideSoftInputFromWindow(box.windowToken, 0)
        }
        findViewById<ImageButton>(R.id.searchToggleButton)
            ?.setColorFilter(
                if (expanded) SolTheme.accent
                else SolTheme.textPrimary
            )
    }

    override fun onBackPressed() {
        when {
            searchExpanded -> setSearchExpanded(false, clear = true)
            openGroup != null -> {
                openGroup = null
                refreshList()
                animateListMotion(direction = -1)
            }
            currentTab != Tab.SONGS ->
                selectTab(Tab.SONGS)
            else -> super.onBackPressed()
        }
    }

    /** Toque na notificação/central de download concluído: busca a música. */
    private fun handleLibrarySearchIntent(openIntent: Intent?) {
        val query = openIntent?.getStringExtra(SolNotify.EXTRA_LIBRARY_SEARCH)
        if (!query.isNullOrBlank()) {
            selectTab(Tab.SONGS)
            setSearchExpanded(true)
            searchViewRef?.setText(query)
            searchQuery = query.trim()
            refreshList()
        }
    }

    override fun onResume() {
        super.onResume()
        // 2.3.0: voltou ao app — continua instalação pendente,
        // apresenta atualização pronta se ocioso e verifica no
        // Wi-Fi. Com Configurações abertas, não empilha diálogo.
        if (settingsScreen?.dialog?.isShowing == true) {
            UpdateChecker.setForeground(this)
            UpdateChecker.autoCheckAsync(this, force = false)
        } else {
            UpdateChecker.onAppForeground(this)
        }
        refreshAppIconBadge()
        if (settingsScreen?.dialog?.isShowing == true) {
            settingsRefresh?.invoke()
        }
        // Fila de download guardada retoma ao abrir/voltar ao app.
        DownloadQueueManager.resumeIfPending(this)
        maybeAutoBackup()
        PlayerManager.addListener(playerListener)
        updateMiniPlayer()
        // Voltou do player: a capa encolhe até o cartão de
        // origem visível ou até a fotinha do mini player,
        // com o véu na cor do player sumindo junto.
        val metrics = resources.displayMetrics
        PlayerMotion.runReturn(
            this,
            listView = if (::listView.isInitialized) listView else null,
            miniCover = if (::miniCover.isInitialized) {
                miniCover
            } else {
                null
            },
            fallbackRect = MotionMath.predictedMiniCoverRect(
                metrics.widthPixels.toFloat(),
                metrics.heightPixels.toFloat(),
                metrics.density
            )
        )
        // Recarrega a biblioteca para MP3 recem-baixados aparecerem na hora.
        // Reconferir a permissão real (não só a flag em memória, que zera
        // no recreate() ao trocar tema/fundo e pode ficar desatualizada se
        // o usuário conceder nas configurações com o app em segundo plano).
        audioPermissionGranted =
            checkSelfPermission(audioPermission()) == PackageManager.PERMISSION_GRANTED
        if (audioPermissionGranted) loadSongs()
        else if (allSongs.isNotEmpty()) refreshList()
    }

    override fun onPause() {
        UpdateChecker.clearForeground(this)
        miniBeatView?.setRunning(false)
        super.onPause()
        PlayerManager.removeListener(playerListener)
    }

    private fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun checkPermissionAndLoad() {
        // Áudio e notificações são independentes: a biblioteca só depende
        // da permissão de áudio. Se ela já estiver concedida, carrega já,
        // mesmo que notificações estejam negadas (ex.: após o recreate()
        // da troca de tema, em que só POST_NOTIFICATIONS falta).
        audioPermissionGranted =
            checkSelfPermission(audioPermission()) == PackageManager.PERMISSION_GRANTED
        if (audioPermissionGranted) loadSongs()
        val missing = mutableListOf<String>()
        if (!audioPermissionGranted) missing.add(audioPermission())
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 100)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_DELETE_WRITE) {
            val song = pendingDeleteSong
            val batch = pendingDeleteSongs
            pendingDeleteSong = null
            pendingDeleteSongs = emptyList()
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (pendingStorageEntries.isNotEmpty()) {
                val entries = pendingStorageEntries
                val callback = pendingStorageCallback
                pendingStorageEntries = emptyList()
                pendingStorageCallback = null
                if (granted && callback != null) {
                    performDeleteEntries(entries, false, callback)
                } else {
                    callback?.invoke(emptyList(), entries)
                    Toast.makeText(
                        this,
                        "Sem permissão, não dá para excluir do celular.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } else if (batch.isNotEmpty() && granted) {
                performDeleteBatch(batch, afterConsent = false)
            } else if (song != null && granted) {
                performDelete(song, afterConsent = false)
            } else if (song != null || batch.isNotEmpty()) {
                Toast.makeText(
                    this,
                    "Sem permissão, não dá para excluir do celular.",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }
        if (requestCode == 100) {
            // Mapear por nome: grantResults[0] pode ser POST_NOTIFICATIONS
            // (quando o áudio já estava concedido e só faltava ela), e a
            // negação de notificações nunca pode esconder as músicas nem
            // mostrar o aviso de permissão de áudio.
            val results = permissions.indices.associate { i ->
                permissions[i] to grantResults.getOrElse(i) {
                    PackageManager.PERMISSION_DENIED
                }
            }
            val audioGranted = results[audioPermission()] ==
                PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(audioPermission()) ==
                PackageManager.PERMISSION_GRANTED
            if (audioGranted) {
                audioPermissionGranted = true
                loadSongs()
            } else {
                audioPermissionGranted = false
                Toast.makeText(this, R.string.need_permission, Toast.LENGTH_LONG).show()
                showPermissionEmptyState()
            }
        }
    }

    /**
     * 2.16.0: permissão de áudio negada não é beco sem saída —
     * texto próprio e botões para permitir ou abrir as
     * configurações do Android (antes: texto de biblioteca
     * vazia, sem botão nenhum).
     */
    /**
     * 2.16.2: botões de permissão só existem no estado de
     * permissão; qualquer outro estado vazio (sem músicas, sem
     * favoritas, erro de leitura) esconde os dois.
     */
    private fun hidePermissionButtons() {
        if (!::emptyContainer.isInitialized) return
        emptyContainer.findViewWithTag<View>("permButton")
            ?.visibility = View.GONE
        emptyContainer.findViewWithTag<View>("permSettings")
            ?.visibility = View.GONE
    }

    private fun showPermissionEmptyState() {
        emptyContainer.visibility = View.VISIBLE
        listView.visibility = View.GONE
        findViewById<android.widget.TextView>(R.id.emptyView)?.text =
            "O Guren Player precisa de permissão para ver as " +
                "músicas do celular. Sem ela, a biblioteca fica vazia."
        emptyContainer.findViewWithTag<View>("permButton")
            ?.visibility = View.VISIBLE
        emptyContainer.findViewWithTag<View>("permSettings")
            ?.visibility = View.VISIBLE
        if (emptyContainer.findViewWithTag<View>("permButton") == null) {
            val button = SolTheme.primaryButton(
                this, "Permitir acesso às músicas",
                { requestPermissions(arrayOf(audioPermission()), 100) }
            )
            button.tag = "permButton"
            button.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                SolTheme.dp(this@MainActivity, 52)
            ).apply { topMargin = SolTheme.dp(this@MainActivity, 16) }
            emptyContainer.addView(button)
            val settings = SolTheme.secondaryButton(
                this, "Abrir configurações do Android", false,
                {
                try {
                    startActivity(
                        android.content.Intent(
                            android.provider.Settings
                                .ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:$packageName")
                        )
                    )
                } catch (ignored: Exception) { }
                }
            )
            settings.tag = "permSettings"
            settings.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                SolTheme.dp(this@MainActivity, 52)
            ).apply { topMargin = SolTheme.dp(this@MainActivity, 10) }
            emptyContainer.addView(settings)
        }
    }

    @Volatile
    private var fetchingMissingLyrics = false

    /**
     * 2.11.0: lote leve de letras para musicas ja baixadas sem
     * letra sincronizada salva. Segundo plano, sem travar a tela;
     * resultado no Ultimo log e num aviso ao terminar.
     */
    private fun fetchMissingLyrics() {
        if (fetchingMissingLyrics) {
            Toast.makeText(
                this, "Já estou buscando as letras que faltam…",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val songs = allSongs
        if (songs.isEmpty()) {
            Toast.makeText(
                this, "Nenhuma música na biblioteca ainda.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        fetchingMissingLyrics = true
        Toast.makeText(
            this,
            "Buscando letras que faltam em segundo plano…",
            Toast.LENGTH_SHORT
        ).show()
        Thread {
            var synced = 0
            var plain = 0
            var missing = 0
            try {
                DownloadLog.init(applicationContext)
                val store = LyricsStore(applicationContext)
                for (song in songs) {
                    val existing = store.load(song.id)
                        ?: store.loadForTitle(song.title, song.artist)
                    if (existing != null &&
                        LyricsOps.parseSynced(existing).isNotEmpty()
                    ) {
                        continue
                    }
                    val result = LyricsFetcher.fetchDetailed(
                        song.title, song.artist,
                        (song.duration / 1000).toInt()
                    )
                    when {
                        result == null -> missing++
                        result.synced -> {
                            store.save(song.id, result.text)
                            store.saveForTitle(
                                song.title, song.artist, result.text
                            )
                            synced++
                        }
                        existing == null -> {
                            store.save(song.id, result.text)
                            store.saveForTitle(
                                song.title, song.artist, result.text
                            )
                            plain++
                        }
                        else -> plain++
                    }
                }
                DownloadLog.log(
                    "Letras que faltavam: $synced sincronizadas, " +
                        "$plain simples, $missing sem letra."
                )
            } catch (t: Throwable) {
                try {
                    DownloadLog.init(applicationContext)
                    DownloadLog.log(
                        "Letras que faltavam: erro " +
                            "[${t.javaClass.simpleName}]: ${t.message}"
                    )
                } catch (ignored: Throwable) {
                }
            } finally {
                fetchingMissingLyrics = false
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Letras: $synced sincronizadas, " +
                            "$plain simples, $missing sem letra.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun loadSongs() {
        // 2.0.0: pedidos simultâneos (abrir + voltar) viram um só;
        // se pedirem de novo durante a leitura, relê uma vez no fim.
        synchronized(this) {
            if (loadingSongs) {
                reloadSongsPending = true
                return
            }
            loadingSongs = true
        }
        Thread {
            val result = MusicRepository.loadSongsResult(this)
            runOnUiThread {
              var handedOff = false
              try {
                // 2.14.0: falha de leitura não apaga a biblioteca
                // que já estava na tela.
                if (!result.ok && allSongs.isNotEmpty()) {
                    updateMiniPlayer()
                    return@runOnUiThread
                }
                if (!result.ok) {
                    // 2.16.2: primeira leitura falhou e não há
                    // nada na tela: NÃO vira "nenhuma música"
                    // definitivo. Estado de erro + nova
                    // tentativa com atraso crescente (e ao
                    // voltar ao primeiro plano o onResume relê).
                    libraryLoadFailed = true
                    libraryLoaded = false
                    hidePermissionButtons()
                    emptyContainer.visibility = View.VISIBLE
                    listView.visibility = View.GONE
                    emptyView.text =
                        "Não consegui ler as músicas do celular " +
                            "agora. Vou tentar de novo em instantes…"
                    emptyIcon.setImageResource(R.drawable.ic_music_note)
                    val delayMs = when (libraryRetryAttempt) {
                        0 -> 3_000L
                        1 -> 10_000L
                        else -> 30_000L
                    }
                    libraryRetryAttempt++
                    mainHandler.removeCallbacks(libraryRetry)
                    mainHandler.postDelayed(libraryRetry, delayMs)
                    updateMiniPlayer()
                    return@runOnUiThread
                }
                libraryLoadFailed = false
                libraryRetryAttempt = 0
                mainHandler.removeCallbacks(libraryRetry)
                val songs = result.songs
                val firstLoad = !libraryLoaded
                libraryLoaded = true
                // 2.7.0: releitura idêntica (voltar ao app sem
                // baixar/editar nada) não remonta a lista nem
                // recalcula playlists — nada piscando, menos
                // trabalho. Mudou qualquer música, segue normal.
                if (!firstLoad && sameLibrary(allSongs, songs)) {
                    updateMiniPlayer()
                    val againSame = synchronized(this@MainActivity) {
                        loadingSongs = false
                        val pending = reloadSongsPending
                        reloadSongsPending = false
                        pending
                    }
                    if (againSame && audioPermissionGranted) {
                        handedOff = true
                        loadSongs()
                    }
                    return@runOnUiThread
                }
                allSongs = songs
                // 60: músicas de backup que chegaram depois
                // (baixadas) entram sozinhas nas playlists/favoritas.
                rematchPortablePending(songs)
                // 1.5.0: continuar de onde parou (restaura pausado).
                PlayerManager.restorePlaybackState(songs)
                updateLibrarySection()
                refreshList()
                updateMiniPlayer()
                val again = synchronized(this@MainActivity) {
                    loadingSongs = false
                    val pending = reloadSongsPending
                    reloadSongsPending = false
                    pending
                }
                if (again && audioPermissionGranted) {
                    handedOff = true
                    loadSongs()
                }
              } finally {
                // 2.14.0: loadingSongs sempre libera, mesmo se
                // refreshList/rematch lançar — senão nenhum
                // recarregamento futuro acontecia.
                if (!handedOff) {
                    synchronized(this@MainActivity) {
                        loadingSongs = false
                    }
                }
              }
            }
        }.start()
    }

    /**
     * Ordem interna para a direção do deslize: atalhos de
     * Músicas (Favoritas/Ouvidas) ficam entre Músicas e as
     * abas da barra, então ir e voltar desliza coerente.
     */
    private fun tabMotionIndex(tab: Tab): Int = when (tab) {
        Tab.SONGS -> 0
        Tab.FAVORITES -> 1
        Tab.RECENTS -> 2
        Tab.PLAYLISTS -> 3
        Tab.ARTISTS -> 4
    }

    private fun selectTab(
        tab: Tab,
        motionDirection: Int? = null,
        motionSlideDp: Int = 26
    ) {
        val changedTab = tab != currentTab
        val direction = motionDirection ?: if (changedTab) {
            MotionMath.direction(
                tabMotionIndex(currentTab), tabMotionIndex(tab)
            )
        } else {
            0
        }
        val slideDp = if (motionDirection != null) {
            motionSlideDp
        } else {
            MotionMath.tabSlideDp(
                tabMotionIndex(currentTab), tabMotionIndex(tab)
            )
        }
        // Preserva a rolagem de cada aba ao trocar e voltar.
        if (changedTab && ::listView.isInitialized) {
            tabScroll[currentTab] =
                listView.firstVisiblePosition to
                    (listView.getChildAt(0)?.top ?: 0)
        }
        currentTab = tab
        openGroup = null
        newPlaylistButton.visibility = if (tab == Tab.PLAYLISTS) View.VISIBLE else View.GONE
        playlistsExtra?.visibility =
            if (tab == Tab.PLAYLISTS) View.VISIBLE else View.GONE
        refreshTopNav()
        refreshList()
        if (::listView.isInitialized) {
            if (changedTab) {
                tabScroll[tab]?.let { (pos, top) ->
                    listView.post {
                        listView.setSelectionFromTop(pos, top)
                    }
                }
            }
            // Deslize direcional do conteúdo (cabeçalho e
            // barra parados); vindo do Baixar anima mesmo
            // caindo na aba que já estava aberta.
            if (direction != 0) {
                animateListMotion(direction, slideDp)
            }
        }
    }

    private fun matchesSearch(song: Song): Boolean =
        // 2.14.0: sem acento/caixa e incluindo a pasta/canal —
        // "musica" acha "Música" e o nome do canal acha a música.
        LibraryOps.matchesLibrarySearch(song, searchQuery)

    private fun sortedSongs(list: List<Song>): List<Song> =
        sortLibrarySongs(list, sortMode)

    /** Troca a ordenação, persiste e reflete no filtro rápido (45). */
    private fun setSortMode(mode: LibrarySort) {
        sortMode = mode
        SolSettings.setSortMode(this, mode)
        updateNewFirstButton()
        refreshList()
        animateListMotion(direction = 0)
    }

    private fun updateNewFirstButton() {
        if (!::newFirstButton.isInitialized) return
        val active = sortMode == LibrarySort.RECENT
        NeoUi.styleChip(newFirstButton, active)
        newFirstButton.text = if (active) "✓ Novas primeiro" else "Novas primeiro"
    }

    /** Mix inteligente (18): mais tocadas + novas + esquecidas. */
    private fun playSmartMix() {
        if (allSongs.isEmpty()) {
            Toast.makeText(
                this, "Nenhuma música na biblioteca ainda.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val mix = SmartMix.build(
            songs = allSongs,
            playCounts = PlayCountStore.counts(this),
            recentIds = RecentStore.ids(this)
        )
        if (mix.isEmpty()) return
        PlayerManager.play(mix, 0)
        Toast.makeText(
            this,
            "Mix com ${mix.size} músicas: mais tocadas, novas e esquecidas ☀️",
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Lista de músicas da aba atual (sem grupo aberto), já na ordem de exibição. */
    private fun visibleSongs(): List<Song> {
        val filtered = allSongs.filter { matchesSearch(it) }
        return when (currentTab) {
            Tab.SONGS -> sortedSongs(filtered)
            Tab.FAVORITES -> {
                val favs = FavoritesStore.ids(this)
                sortedSongs(filtered.filter { it.id in favs })
            }
            Tab.RECENTS -> RecentStore.orderedSongs(this, filtered)
            else -> emptyList()
        }
    }

    private fun currentSongList(): List<Song> {
        val group = openGroup
        if (group != null) {
            val filtered = group.songs.filter { matchesSearch(it) }
            return if (group.preserveOrder) filtered else sortedSongs(filtered)
        }
        return visibleSongs()
    }

    private fun showSortDialog(onDone: () -> Unit = {}) {
        val modes = LibrarySort.values()
        val items = modes.map { it.label }
        val checked = modes.indexOf(sortMode).coerceAtLeast(0)
        HelpUi.choiceDialog(
            this, getString(R.string.sort), "ordenar", items, checked
        ) { which ->
            if (modes[which] != LibrarySort.RECENT) {
                sortBeforeRecent = modes[which]
            }
            setSortMode(modes[which])
            onDone()
        }
    }

    private fun showSongs(songs: List<Song>, applySort: Boolean = true) {
        // Grade de capas (1.9.0): 2 colunas só para músicas, se escolhido.
        listView.numColumns = if (SolTheme.appearance.grid) 2 else 1
        songAdapter.gridMode = SolTheme.appearance.grid
        // 2.6.1: reatribuir o mesmo adapter força relayout total.
        if (listView.adapter !== songAdapter) {
            listView.adapter = songAdapter
        }
        songAdapter.update(if (applySort) sortedSongs(songs) else songs)
        updateAdapterState()
        hidePermissionButtons()
        val showEmpty = songs.isEmpty() && libraryLoaded
        emptyContainer.visibility = if (showEmpty) View.VISIBLE else View.GONE
        listView.visibility = if (showEmpty) View.GONE else View.VISIBLE
    }

    private fun updateAdapterState() {
        songAdapter.updateState(
            PlayerManager.currentSong?.id ?: -1L,
            FavoritesStore.ids(this)
        )
    }

    /**
     * 2.12.0: sem saudação e sem título de seção roubando
     * espaço — o item selecionado no topo diz onde ele está e
     * a grade começa logo abaixo da barra.
     */
    private fun updateLibrarySection() {
        // Nada a atualizar: topo compacto fixo.
    }

    private fun showGroups(groups: List<GroupItem>) {
        listView.numColumns = 1
        if (listView.adapter !== groupAdapter) {
            listView.adapter = groupAdapter
        }
        groupAdapter.update(groups)
        hidePermissionButtons()
        val showEmpty = groups.isEmpty() && libraryLoaded
        emptyContainer.visibility = if (showEmpty) View.VISIBLE else View.GONE
        listView.visibility = if (showEmpty) View.GONE else View.VISIBLE
    }

    private fun refreshList() {
        updateLibrarySection()
        // 56/58: grupo de regra/coleção recalcula ao mostrar, para
        // refletir músicas novas/removidas sem reabrir a aba.
        openGroup?.let { current ->
            val refreshed = refreshedGroup(current)
            if (refreshed != null) openGroup = refreshed
        }
        val group = openGroup
        playlistsExtra?.visibility =
            if (group == null && currentTab == Tab.PLAYLISTS) {
                View.VISIBLE
            } else {
                View.GONE
            }
        groupHeader.visibility = if (group != null) View.VISIBLE else View.GONE
        if (group != null) {
            groupTitle.text = group.name
            groupTitle.maxLines = 2
            buildGroupHeaderActions(group)
        }

        if (group != null) {
            showSongs(
                group.songs.filter { matchesSearch(it) },
                applySort = !group.preserveOrder
            )
            return
        }

        when (currentTab) {
            Tab.SONGS -> {
                showSongs(allSongs.filter { matchesSearch(it) })
                emptyView.text = if (searchQuery.isEmpty()) getString(R.string.no_songs)
                    else "Nada encontrado para \"$searchQuery\"."
                emptyIcon.setImageResource(R.drawable.ic_music_note)
            }
            Tab.FAVORITES -> {
                val favs = FavoritesStore.ids(this)
                showSongs(allSongs.filter { matchesSearch(it) && it.id in favs })
                emptyView.text = getString(R.string.no_favorites)
                emptyIcon.setImageResource(R.drawable.ic_heart)
            }
            Tab.RECENTS -> {
                val recents = RecentStore.orderedSongs(this, allSongs.filter { matchesSearch(it) })
                showSongs(recents, applySort = false)
                emptyView.text = getString(R.string.no_recents)
                emptyIcon.setImageResource(R.drawable.ic_history)
            }
            Tab.ARTISTS -> {
                // 2.9.0: BLXCK/blxck/espaços/<unknown> = um grupo só.
                // 2.14.1: só Artistas; Álbuns/Pastas saíram a
                // pedido dele (mesma coisa, na visão dele).
                val groups = LibraryOps.groupArtists(allSongs)
                    .map { it.copy(kind = "artist") }
                    .filter { g -> searchQuery.isEmpty() || g.songs.any { matchesSearch(it) } }
                showGroups(groups)
                emptyView.text = getString(R.string.no_songs)
                emptyIcon.setImageResource(R.drawable.ic_artist)
            }
            Tab.PLAYLISTS -> {
                // Automáticas (18) primeiro, marcadas com ✨; as manuais
                // dele continuam separadas, sem misturar nem apagar.
                // 2.0.0: contagens parseadas uma vez só por refresh.
                val playCounts = PlayCountStore.counts(this)
                val autoGroups = AutoPlaylists.build(
                    songs = allSongs,
                    playCounts = playCounts,
                    channels = try {
                        DownloadStore(this).loadChannels()
                    } catch (ignored: Throwable) {
                        emptyList()
                    }
                ).map { auto ->
                    GroupItem(
                        auto.name, auto.songs.size, auto.songs,
                        automatic = true, preserveOrder = true,
                        kind = "auto"
                    )
                }
                // 56: regras inteligentes (presets + do usuário),
                // avaliadas agora; sem duplicar automáticas/mix.
                val favoriteIds = FavoritesStore.ids(this)
                // 2.10.0: presets (Nunca ouvi/Baixadas essa semana/
                // Mais ouvidas) duplicavam as automáticas — fora.
                // Só regras que ele criou.
                val smartGroups = SmartPlaylistStore(this).load()
                    .map { rule ->
                    val songs = SmartPlaylistOps.evaluate(
                        allSongs, rule, playCounts, favoriteIds
                    )
                    GroupItem(
                        rule.name, songs.size, songs,
                        automatic = true, preserveOrder = true,
                        kind = "smart", kindId = rule.id
                    )
                }
                // 58: coleções por palavras-chave + manual.
                val collectionGroups = CollectionStore(this).load()
                    .map { collection ->
                        val songs = CollectionOps.songsFor(
                            allSongs, collection
                        )
                        GroupItem(
                            collection.name, songs.size, songs,
                            automatic = false, preserveOrder = true,
                            kind = "collection", kindId = collection.name
                        )
                    }
                val names = PlaylistStore.listNames(this)
                val manualGroups = names.map { name ->
                    val songs = PlaylistStore.getSongs(this, name, allSongs)
                    GroupItem(name, songs.size, songs, kind = "manual")
                }
                // 2.10.0: automática de canal com 1 música é ruído
                // (já está em Artistas); conjunto idêntico a uma
                // playlist dele também não duplica.
                val manualSets = manualGroups.map {
                    it.songs.map { s -> s.id }.toSet()
                }.toSet()
                val cleanAuto = autoGroups.filter { g ->
                    !(g.name.startsWith("Canal:") && g.songs.size < 2) &&
                        g.songs.map { it.id }.toSet() !in manualSets
                }
                // 2.9.1: as playlists dele primeiro; automáticas,
                // regras e coleções depois, em cartões compactos.
                val groups = (manualGroups + cleanAuto + smartGroups +
                    collectionGroups)
                    .filter { g ->
                        searchQuery.isEmpty() ||
                            LibraryOps.nameKey(g.name).contains(
                                LibraryOps.nameKey(searchQuery)
                            ) || g.songs.any { matchesSearch(it) }
                    }
                showGroups(groups)
                emptyIcon.setImageResource(R.drawable.ic_playlist)
                if (groups.isEmpty()) emptyView.text = "Nenhuma playlist ainda.\nToque em \"Nova playlist\", crie uma regra/coleção ou segure uma música para adicioná-la."
                else emptyView.text = getString(R.string.no_songs)
            }
        }
    }

    /**
     * Cabeçalho da playlist/artista aberto (2.9.0): contagem +
     * duração, Tocar tudo e Aleatório, sem duplicar botões a
     * cada refresh (tag guarda o grupo já montado).
     */
    private fun buildGroupHeaderActions(group: GroupItem) {
        val songs = LibraryOps.dedupeSongs(group.songs)
        val key = group.kind + "|" + group.name + "|" + songs.size
        if (groupHeader.tag == key) return
        groupHeader.tag = key
        // Remove acoes antigas (mantem voltar + titulo do XML).
        // 2.11.0: acoes em fileira propria abaixo do titulo —
        // na mesma fileira, em fonte grande o nome da playlist
        // era espremido ate virar reticencias.
        while (groupHeader.childCount > 1) {
            groupHeader.removeViewAt(groupHeader.childCount - 1)
        }
        if (songs.isEmpty()) return
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = SolTheme.dp(this@MainActivity, 8)
                marginStart = SolTheme.dp(this@MainActivity, 56)
            }
        }
        val playAll = SolTheme.primaryButton(this, "▶ Tocar tudo") {
            Anim.press(groupHeader)
            PlayerManager.play(songs, 0)
        }
        actions.addView(
            playAll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                SolTheme.dp(this, 44)
            )
        )
        val shuffleBtn = SolTheme.secondaryButton(
            this, "Aleatório", accentText = true
        ) {
            if (!PlayerManager.shuffle) PlayerManager.toggleShuffle()
            PlayerManager.play(
                songs, songs.indices.random()
            )
            updateMiniPlayer()
        }
        actions.addView(
            shuffleBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                SolTheme.dp(this, 44)
            ).apply { marginStart = SolTheme.dp(this@MainActivity, 8) }
        )
        groupHeader.addView(actions)
        Anim.enter(groupHeader, riseDp = 10)
    }

    private fun showCreatePlaylistDialog() {
        val input = SolTheme.input(this, getString(R.string.playlist_name_hint))
        AlertDialog.Builder(this)
            .setTitle(R.string.new_playlist)
            .setView(input)
            .setPositiveButton("Criar") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(
                        this, "Dê um nome para a playlist",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setPositiveButton
                }
                if (PlaylistStore.create(this, name)) {
                    Toast.makeText(this, "Playlist \"$name\" criada", Toast.LENGTH_SHORT).show()
                    refreshList()
                } else {
                    Toast.makeText(this, "Já existe uma playlist com esse nome", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    /**
     * Topo compacto (2.12.0): ícone do app só faz a
     * animaçãozinha da chama ao tocar; quem abre o menu em
     * tela inteira é a engrenagem, com o selo de não lidas
     * inteiro acima e do ladinho dela.
     */
    private fun refreshAppIcon() {
        val wrap = findViewById<android.widget.FrameLayout>(
            R.id.drawerButtonWrap
        ) ?: return
        wrap.clipChildren = false
        wrap.clipToPadding = false
        wrap.removeAllViews()
        appIconWrap = AppIcon.build(
            this, 52, showBadge = false
        ) {
            AppIcon.playWiggle(this, appIconWrap)
        }
        wrap.addView(
            appIconWrap,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        val gearHolder = findViewById<android.widget.FrameLayout>(
            R.id.gearButtonWrap
        ) ?: return
        gearHolder.clipChildren = false
        gearHolder.clipToPadding = false
        gearHolder.removeAllViews()
        gearWrap = GearButton.build(this, 48) { showAppMenu() }
        gearHolder.addView(
            gearWrap,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
    }

    /** Selo de não lidas na engrenagem (mesmo número do menu). */
    private fun refreshAppIconBadge() {
        GearButton.refresh(this, gearWrap)
    }

    /** Recolore os elementos XML com a cor do tema. */
    private fun applyThemeColors() {
        findViewById<View>(android.R.id.content).background =
            SolTheme.screenBackground()
        findViewById<Button>(R.id.downloadButton).apply {
            background = NeoUi.pill(this@MainActivity, true)
            setTextColor(0xFFFFFFFF.toInt())
            compoundDrawableTintList =
                android.content.res.ColorStateList.valueOf(SolTheme.onAccent)
        }
        findViewById<TextView>(R.id.brandView)?.let {
            NeoUi.brandText(it)
        }
        // Ícone único refeito na cor selecionada, com selo.
        refreshAppIcon()
        findViewById<View>(R.id.searchBox)?.background =
            NeoUi.pill(this, false)
        applyMiniPaletteColors()
        miniPlayer.elevation = SolTheme.dp(this, 12).toFloat()
        NeoUi.styleAction(mixButton, true)
        findViewById<ImageButton>(R.id.searchToggleButton)
            ?.setColorFilter(
                if (searchExpanded) SolTheme.accent
                else SolTheme.textPrimary
            )
        findViewById<ImageButton>(R.id.sortTopButton)
            ?.setColorFilter(SolTheme.textPrimary)
        findViewById<ImageButton>(R.id.searchAdjustButton)
            ?.setColorFilter(SolTheme.textSecondary)
        findViewById<ImageButton>(R.id.miniNext)
            ?.setColorFilter(SolTheme.textPrimary)
        updateNewFirstButton()
        newPlaylistButton.setTextColor(SolTheme.accent)
        newPlaylistButton.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(SolTheme.accent)
        emptyIcon.setColorFilter(SolTheme.accent)
    }

    // ---------- Editar música (1.6.0) ----------
    private fun showEditSongDialog(
        song: Song,
        draftTitle: String = song.title,
        draftArtist: String = song.artist,
        draftAlbum: String = song.album,
        draftCover: Bitmap? = null
    ) {
        editDraftSong = song
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(this@MainActivity, 20), SolTheme.dp(this@MainActivity, 8),
                SolTheme.dp(this@MainActivity, 20), 0)
        }
        val coverView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(this@MainActivity, 132), SolTheme.dp(this@MainActivity, 132)
            ).apply { gravity = Gravity.CENTER_HORIZONTAL }
            scaleType = SolTheme.coverScaleType()
            background = SolTheme.card(this@MainActivity, 16)
        }
        SolTheme.clipRounded(coverView, 16)
        if (draftCover != null) {
            SolTheme.applyCoverBitmap(coverView, draftCover)
        } else {
            coverView.setImageResource(R.drawable.ic_music_note)
            coverView.setColorFilter(SolTheme.textHint)
            AlbumArtLoader.loadAsync(this, song, 400) { bmp ->
                if (bmp != null && editDraftSong?.id == song.id) {
                    SolTheme.applyCoverBitmap(coverView, bmp)
                }
            }
        }
        container.addView(coverView)
        val titleInput = SolTheme.input(this, "Título").apply { setText(draftTitle) }
        val artistInput = SolTheme.input(this, "Artista").apply { setText(draftArtist) }
        val albumInput = SolTheme.input(this, "Álbum").apply { setText(draftAlbum) }
        for (input in listOf(titleInput, artistInput, albumInput)) {
            input.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@MainActivity, 10) }
            container.addView(input)
        }
        val scroll = ScrollView(this).apply { addView(container) }
        LarkSheet.form(
            this, "Editar música", null, scroll, "Salvar",
            extraLabel = "Trocar capa",
            onExtra = {
                editDraftTitle = titleInput.text.toString()
                editDraftArtist = artistInput.text.toString()
                editDraftAlbum = albumInput.text.toString()
                editDraftCover = draftCover
                try {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }
                    startActivityForResult(intent, REQUEST_PICK_COVER)
                } catch (ignored: Exception) {
                    Toast.makeText(this, "Não consegui abrir a galeria", Toast.LENGTH_LONG).show()
                }
            }
        ) {
                val request = SongEditor.EditRequest(
                    song = song,
                    title = titleInput.text.toString(),
                    artist = artistInput.text.toString(),
                    album = albumInput.text.toString(),
                    cover = draftCover,
                    coverChanged = draftCover != null
                )
                performEdit(request)
        }
    }

    private fun performEdit(request: SongEditor.EditRequest) {
        pendingEdit = request
        if (cleanupFixQueue.isEmpty()) {
            Toast.makeText(this, "Salvando edição…", Toast.LENGTH_SHORT).show()
        }
        Thread {
            val result = SongEditor.performEdit(this, request)
            runOnUiThread { handleEditResult(request, result) }
        }.start()
    }

    private fun handleEditResult(
        request: SongEditor.EditRequest,
        result: SongEditor.Result
    ) {
        when (result) {
            is SongEditor.Result.Success -> {
                pendingEdit = null
                editDraftCover = null
                allSongs = allSongs.map {
                    if (it.id == result.updated.id) result.updated else it
                }
                openGroup?.let { group ->
                    openGroup = group.copy(
                        songs = group.songs.map {
                            if (it.id == result.updated.id) result.updated else it
                        }
                    )
                }
                PlayerManager.refreshCurrentSongMetadata(result.updated)
                miniCover.tag = null
                refreshList()
                updateMiniPlayer()
                if (cleanupFixQueue.isNotEmpty() || cleanupFixDone > 0 ||
                    cleanupFixFailed > 0
                ) {
                    cleanupFixDone++
                    nextCleanupFix()
                } else {
                    Toast.makeText(this, "Música editada ☀️", Toast.LENGTH_SHORT).show()
                    // Recarrega do MediaStore para pegar tamanho/data novos.
                    if (audioPermissionGranted) loadSongs()
                }
            }
            is SongEditor.Result.NeedsConsent -> {
                try {
                    startIntentSenderForResult(
                        result.sender, REQUEST_EDIT_CONSENT, null, 0, 0, 0
                    )
                } catch (ignored: Exception) {
                    pendingEdit = null
                    if (cleanupFixQueue.isNotEmpty() || cleanupFixDone > 0) {
                        cleanupFixFailed++
                        nextCleanupFix()
                    } else {
                        Toast.makeText(
                            this, "Sem permissão para editar este arquivo.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            is SongEditor.Result.Failure -> {
                pendingEdit = null
                if (cleanupFixQueue.isNotEmpty() || cleanupFixDone > 0 ||
                    cleanupFixFailed > 0
                ) {
                    cleanupFixFailed++
                    nextCleanupFix()
                } else {
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---------- Compartilhar (1.6.0) ----------
    private fun shareSong(song: Song) {
        try {
            val uri = Uri.parse(song.uri)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = contentResolver.getType(uri) ?: "audio/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TITLE, song.title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Compartilhar música"))
        } catch (ignored: Exception) {
            Toast.makeText(this, "Não consegui compartilhar esta música", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Opções ao segurar um grupo (56/58): lista de pares rótulo/ação,
     * sem depender de índices fixos ao inserir itens novos.
     */
    private fun showPlaylistOptionsDialog(group: GroupItem) {
        val options = ArrayList<Pair<String, () -> Unit>>()
        options.add("▶  Tocar" to {
            if (group.songs.isNotEmpty()) PlayerManager.play(group.songs, 0)
            else Toast.makeText(this, "Nenhuma música aqui ainda.", Toast.LENGTH_SHORT).show()
        })
        options.add("🔀  Tocar aleatório" to {
            if (group.songs.isNotEmpty()) {
                PlayerManager.play(group.songs.shuffled(), 0)
            } else {
                Toast.makeText(this, "Nenhuma música aqui ainda.", Toast.LENGTH_SHORT).show()
            }
        })
        options.add("↗  Compartilhar músicas" to { sharePlaylistSongs(group) })
        options.add("🗜  Exportar ZIP" to { exportPlaylistZip(group) })
        when (group.kind) {
            "smart" -> {
                options.add("💾  Salvar cópia como playlist" to {
                    showSaveGroupCopyDialog(group)
                })
                val isPreset = SmartPlaylistOps.presets()
                    .any { it.id == group.kindId }
                if (isPreset) {
                    options.add("✎  Criar regra a partir desta" to {
                        val preset = SmartPlaylistOps.presets()
                            .first { it.id == group.kindId }
                        showSmartRuleEditor(
                            preset.copy(
                                id = "regra_${System.currentTimeMillis()}",
                                name = preset.name
                                    .removeSuffix(" (regra)") + " (minha)"
                            ),
                            isNew = true
                        )
                    })
                } else {
                    options.add("✎  Editar regra" to {
                        val rule = SmartPlaylistStore(this).load()
                            .firstOrNull { it.id == group.kindId }
                        if (rule != null) showSmartRuleEditor(rule, isNew = false)
                    })
                    options.add("🗑  Excluir regra" to {
                        confirmDeleteSmartRule(group)
                    })
                }
            }
            "collection" -> {
                options.add("💾  Salvar cópia como playlist" to {
                    showSaveGroupCopyDialog(group)
                })
                options.add("✎  Editar nome e palavras-chave" to {
                    val collection = CollectionStore(this).load()
                        .firstOrNull {
                            it.name.equals(group.kindId, ignoreCase = true)
                        }
                    if (collection != null) {
                        showCollectionEditor(collection, isNew = false)
                    }
                })
                options.add("🗑  Excluir coleção (músicas ficam)" to {
                    confirmDeleteCollection(group)
                })
            }
            "manual" -> {
                options.add("🗑  Apagar playlist" to {
                    // 2.14.0: confirmação como regra/coleção.
                    AlertDialog.Builder(this)
                        .setTitle("Apagar playlist?")
                        .setMessage(
                            "\"${group.name}\" (${group.songs.size} " +
                                "músicas) será apagada. As músicas " +
                                "continuam no celular."
                        )
                        .setPositiveButton("Apagar") { _, _ ->
                            PlaylistStore.delete(this, group.name)
                            if (openGroup?.name == group.name) {
                                openGroup = null
                            }
                            Toast.makeText(
                                this, "Playlist apagada",
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshList()
                        }
                        .setNegativeButton("Cancelar", null)
                        .showMotion()
                })
            }
        }
        val title = when (group.kind) {
            "smart" -> group.name + "\nRegra inteligente: atualiza sozinha"
            "collection" -> group.name + "\nColeção: palavras-chave + manual"
            else -> group.name
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                options[which].second()
            }
            .showMotion()
    }

    /** Cópia congelada de regra/coleção como playlist normal. */
    private fun showSaveGroupCopyDialog(group: GroupItem) {
        if (group.songs.isEmpty()) {
            Toast.makeText(this, "Nenhuma música para copiar.", Toast.LENGTH_SHORT)
                .show()
            return
        }
        val input = SolTheme.input(this, "Nome da playlist").apply {
            setText("${group.name.removeSuffix(" (regra)")} (cópia)")
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Salvar cópia como playlist")
            .setMessage(
                "A cópia guarda as ${group.songs.size} músicas de agora " +
                    "e não muda sozinha depois."
            )
            .setView(input)
            .setPositiveButton("Salvar") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                if (name in PlaylistStore.listNames(this)) {
                    Toast.makeText(
                        this, "Já existe uma playlist com esse nome",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    PlaylistStore.setSongs(
                        this, name, group.songs.map { it.id }
                    )
                    Toast.makeText(
                        this, "Playlist \"$name\" criada ☀️",
                        Toast.LENGTH_SHORT
                    ).show()
                    refreshList()
                }
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    private fun sharePlaylistSongs(group: GroupItem) {
        if (group.songs.isEmpty()) {
            Toast.makeText(this, "Playlist vazia", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uris = ArrayList(group.songs.map { Uri.parse(it.uri) })
            val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "audio/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_TITLE, group.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Compartilhar playlist"))
        } catch (ignored: Exception) {
            Toast.makeText(this, "Não consegui compartilhar a playlist", Toast.LENGTH_LONG).show()
        }
    }

    private fun exportPlaylistZip(group: GroupItem) {
        if (group.songs.isEmpty()) {
            Toast.makeText(this, "Playlist vazia", Toast.LENGTH_SHORT).show()
            return
        }
        pendingZipPlaylist = group
        try {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/zip"
                putExtra(Intent.EXTRA_TITLE, "${group.name}.zip")
            }
            startActivityForResult(intent, REQUEST_EXPORT_ZIP)
        } catch (ignored: Exception) {
            pendingZipPlaylist = null
            Toast.makeText(this, "Não consegui abrir o seletor de arquivos", Toast.LENGTH_LONG).show()
        }
    }

    private fun writePlaylistZip(group: GroupItem, destination: Uri) {
        Thread {
            // 2.16.2: conta incluídas/falhas — ZIP vazio é falha
            // e parcial é anunciado como parcial, nunca sucesso
            // completo com música faltando em silêncio.
            var included = 0
            var failed = 0
            val finished = try {
                val names = ShareOps.uniqueEntryNames(group.songs.map { song ->
                    ShareOps.safeEntryName(
                        song.title, song.artist, ShareOps.extensionOf(song.path)
                    )
                })
                val out = contentResolver.openOutputStream(destination)
                    ?: throw IllegalStateException("sem destino")
                ZipOutputStream(out.buffered()).use { zip ->
                    group.songs.forEachIndexed { index, song ->
                        try {
                            val input = contentResolver
                                .openInputStream(Uri.parse(song.uri))
                            if (input == null) {
                                failed++
                            } else {
                                input.use { stream ->
                                    zip.putNextEntry(
                                        ZipEntry(names[index])
                                    )
                                    var copied = false
                                    try {
                                        stream.copyTo(zip)
                                        copied = true
                                    } finally {
                                        zip.closeEntry()
                                    }
                                    if (copied) included++
                                }
                            }
                        } catch (ignored: Exception) {
                            failed++
                        }
                    }
                }
                true
            } catch (ignored: Exception) { false }
            val total = group.songs.size
            // Nenhuma música entrou: descarta o ZIP vazio se der.
            var discarded = false
            if (included == 0) {
                discarded = try {
                    DocumentsContract.deleteDocument(
                        contentResolver, destination
                    )
                } catch (ignored: Exception) { false }
            }
            val message = when {
                included == 0 ->
                    "Não consegui exportar o ZIP: nenhuma música " +
                        "pôde ser lida" +
                        if (discarded) " e o arquivo vazio foi " +
                            "descartado." else "."
                !finished || failed > 0 ->
                    "ZIP exportado parcialmente: $included de " +
                        "$total músicas entraram; $failed não " +
                        "puderam ser lidas."
                else -> "ZIP da playlist exportado ☀️"
            }
            runOnUiThread {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /**
     * Segurar numa música abre a ficha nova (2.13.0, folha no
     * desenho do Lark): tocar agora em destaque, ações em
     * linhas com ícone e detalhes em grade — nenhuma ação da
     * lista antiga se perdeu.
     */
    private fun showSongOptionsDialog(song: Song) {
        val group = openGroup
        SongSheetUi.show(
            this, song, SolTheme.accent,
            SongSheetActions(
                isFavorite = FavoritesStore.isFavorite(this, song.id),
                onPlayNow = {
                    val list = currentSongList()
                    val index = list.indexOfFirst { it.id == song.id }
                    if (index >= 0) PlayerManager.play(list, index)
                    else PlayerManager.play(listOf(song), 0)
                },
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
                    Toast.makeText(
                        this,
                        if (nowFav) R.string.favorite_added
                        else R.string.favorite_removed,
                        Toast.LENGTH_SHORT
                    ).show()
                    refreshList()
                    nowFav
                },
                onAddToPlaylist = { showAddToPlaylistDialog(song) },
                onAddToCollection = { showAddToCollectionDialog(song) },
                // Dentro de uma coleção: remover da coleção
                // (prevalece sobre a palavra-chave, sem apagar).
                onRemoveFromCollection =
                    if (group != null && group.kind == "collection") {
                        {
                            val store = CollectionStore(this)
                            val collection = store.load().firstOrNull {
                                it.name.equals(
                                    group.kindId, ignoreCase = true
                                )
                            }
                            if (collection != null) {
                                store.upsert(
                                    CollectionOps.removeManual(
                                        collection, song.id
                                    )
                                )
                                Toast.makeText(
                                    this,
                                    "Removida da coleção " +
                                        "\"${collection.name}\"",
                                    Toast.LENGTH_SHORT
                                ).show()
                                refreshList()
                            }
                        }
                    } else {
                        null
                    },
                // 2.16.0: dentro de playlist manual, remover dela
                // (antes só apagar a playlist ou excluir a música).
                onRemoveFromPlaylist =
                    if (group != null && group.kind == "manual") {
                        {
                            PlaylistStore.removeSong(
                                this, group.name, song.id
                            )
                            Toast.makeText(
                                this,
                                "Removida da playlist \"${group.name}\"",
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshList()
                        }
                    } else {
                        null
                    },
                // 2.16.0: letra também pela ficha da biblioteca.
                onLyrics = { showSavedLyrics(song) },
                onEdit = { showEditSongDialog(song) },
                onShare = { shareSong(song) },
                onDelete = { confirmDeleteSong(song) }
            )
        )
    }

    /** Letra salva/.lrc da música, pela ficha da biblioteca. */
    private fun showSavedLyrics(song: Song) {
        Thread {
            val store = LyricsStore(applicationContext)
            val text = store.load(song.id)
                ?: store.loadForTitle(song.title, song.artist)
                ?: store.loadSidecar(song)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (text.isNullOrBlank()) {
                    Toast.makeText(
                        this,
                        "Sem letra salva ainda. Toque a música e " +
                            "abra a letra no player para buscar.",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    LarkSheet.show(this, "Letra — ${song.title}") { sheet ->
                        sheet.content.addView(
                            SolTheme.body(this, text, 15f).apply {
                                setLineSpacing(0f, 1.4f)
                                setPadding(
                                    SolTheme.dp(this@MainActivity, 4),
                                    SolTheme.dp(this@MainActivity, 8),
                                    SolTheme.dp(this@MainActivity, 4),
                                    SolTheme.dp(this@MainActivity, 8)
                                )
                            }
                        )
                    }
                }
            }
        }.start()
    }

    // ---------- Excluir do celular (1.4.3) ----------
    private fun confirmDeleteSong(song: Song) {
        LarkSheet.confirmDanger(
            this, "Excluir do celular?",
            "\"${song.title}\" — ${song.artist}\n\n" +
                "Isso apaga o arquivo de música do celular, não só do " +
                "Guren Player. Não dá para desfazer.",
            "Excluir"
        ) { deleteSong(song) }
    }

    private fun deleteSong(song: Song) {
        // Android 8/9: apagar arquivo público pede escrita no armazenamento.
        if (Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            pendingDeleteSong = song
            requestPermissions(
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_DELETE_WRITE
            )
            return
        }
        performDelete(song, afterConsent = false)
    }

    /**
     * true = linha ainda existe no MediaStore; false = já sumiu.
     * 2.16.2: cursor nulo é existência DESCONHECIDA (provedor
     * não respondeu), nunca "apagada" — não limpa a música da
     * biblioteca/fila por falha transitória.
     */
    private fun songRowExists(song: Song): Boolean = try {
        contentResolver.query(
            Uri.parse(song.uri),
            arrayOf(MediaStore.Audio.Media._ID), null, null, null
        )?.use { it.moveToFirst() } ?: true
    } catch (ignored: Exception) {
        true // sem certeza, não finge que sumiu
    }

    private fun performDelete(song: Song, afterConsent: Boolean) {
        if (!songRowExists(song)) {
            onSongDeleted(song)
            return
        }
        try {
            val rows = contentResolver.delete(Uri.parse(song.uri), null, null)
            when {
                rows > 0 || !songRowExists(song) -> onSongDeleted(song)
                // Android 11+: arquivo de outro app pede o consentimento
                // do sistema (createDeleteRequest) antes de apagar.
                Build.VERSION.SDK_INT >= 30 && !afterConsent ->
                    requestDeleteConsent(song, null)
                else -> onDeleteFailed(song)
            }
        } catch (e: RecoverableSecurityException) {
            // Android 10: o consentimento vem na própria exceção.
            // Android 11+: preferimos o createDeleteRequest.
            if (afterConsent) onDeleteFailed(song)
            else requestDeleteConsent(song, e)
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= 30 && !afterConsent) {
                requestDeleteConsent(song, null)
            } else {
                onDeleteFailed(song)
            }
        } catch (ignored: Exception) {
            if (!songRowExists(song)) onSongDeleted(song) else onDeleteFailed(song)
        }
    }

    private fun requestDeleteConsent(
        song: Song,
        recoverable: RecoverableSecurityException?
    ) {
        pendingDeleteSong = song
        try {
            val sender = when {
                Build.VERSION.SDK_INT >= 30 ->
                    MediaStore.createDeleteRequest(
                        contentResolver, listOf(Uri.parse(song.uri))
                    ).intentSender
                recoverable != null ->
                    recoverable.userAction.actionIntent.intentSender
                else -> null
            }
            if (sender == null) {
                pendingDeleteSong = null
                onDeleteFailed(song)
                return
            }
            startIntentSenderForResult(
                sender, REQUEST_DELETE_CONSENT, null, 0, 0, 0
            )
        } catch (ignored: Exception) {
            pendingDeleteSong = null
            onDeleteFailed(song)
        }
    }

    private fun onDeleteFailed(song: Song) {
        pendingDeleteSong = null
        Toast.makeText(
            this,
            "Não consegui excluir \"${song.title}\". A música continua no celular.",
            Toast.LENGTH_LONG
        ).show()
    }

    /** Arquivo apagado (ou já não existia): limpa todas as referências. */
    private fun onSongDeleted(song: Song, silent: Boolean = false) {
        pendingDeleteSong = null
        // 1.4.4: desmarca o selo ✓ MP3 na hora, sem esperar reabrir o
        // Baixar pelos canais (a reconciliação lá é a rede de segurança
        // para exclusões feitas fora do app).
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
                    it.isNotBlank() && !it.contains("unknown", ignoreCase = true)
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
        PlayerManager.removeSong(song.id)
        FavoritesStore.remove(this, song.id)
        RecentStore.remove(this, song.id)
        PlaylistStore.removeSongFromAll(this, song.id)
        LyricsStore(this).delete(song.id)
        CollectionStore(this).removeSongFromAll(song.id)
        PlayCountStore.remove(this, song.id)
        LastPlayedStore.remove(this, song.id)
        allSongs = allSongs.filterNot { it.id == song.id }
        openGroup?.let { group ->
            val remaining = group.songs.filterNot { it.id == song.id }
            openGroup = if (remaining.isEmpty()) null
            else group.copy(count = remaining.size, songs = remaining)
        }
        updateLibrarySection()
        refreshList()
        updateMiniPlayer()
        if (!silent) {
            Toast.makeText(this, "Música excluída do celular", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAddToPlaylistDialog(song: Song) {
        val names = PlaylistStore.listNames(this)
        val items = names + "＋ Nova playlist..."
        HelpUi.choiceDialog(
            this, getString(R.string.add_to_playlist), null, items, -1
        ) { which ->
                if (which == names.size) {
                    val input = SolTheme.input(this, getString(R.string.playlist_name_hint))
                    LarkSheet.form(
                        this, getString(R.string.new_playlist), null,
                        input, "Criar e adicionar"
                    ) {
                            val name = input.text.toString().trim()
                            when {
                                name.isEmpty() -> Toast.makeText(
                                    this, "Dê um nome para a playlist",
                                    Toast.LENGTH_SHORT
                                ).show()
                                PlaylistStore.create(this, name) -> {
                                    PlaylistStore.addSong(
                                        this, name, song.id
                                    )
                                    Toast.makeText(
                                        this,
                                        "Adicionada a \"$name\"",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                else -> Toast.makeText(
                                    this,
                                    "Já existe uma playlist com " +
                                        "esse nome",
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


    // ---------- Configurações (1.11.1: tela de verdade) ----------
    /**
     * Tela cheia de Configurações, organizada em seções com cartões.
     * Título quebra de linha, valor vai abaixo como texto secundário
     * e opção técnica tem "?" com explicação. Nenhum padrão muda:
     * é só design sobre as mesmas configurações de sempre.
     * A tela fica aberta por baixo dos subdiálogos e atualiza os
     * valores ao voltar deles (preservando a posição da rolagem).
     */
    /** Menu em tela inteira (2.12.0): Temas em destaque, sem conta. */
    private fun showAppMenu() {
        val current = when (currentTab) {
            Tab.PLAYLISTS -> MenuAction.PLAYLISTS
            Tab.SONGS -> MenuAction.BIBLIOTECA
            else -> null
        }
        AppMenu.show(this, current) { action ->
            handleMenuAction(action)
        }
    }

    private fun handleMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.TEMAS -> {
                var themeDirty = false
                ThemesUi.show(
                    this,
                    onApplied = { themeDirty = true },
                    onClose = {
                        if (themeDirty) {
                            SolWidgetProvider.updateAll(this)
                            recreate()
                        }
                    }
                )
            }
            MenuAction.PERSONALIZACAO -> {
                AppearanceUi.show(this) { dirty ->
                    if (dirty) {
                        SolWidgetProvider.updateAll(this)
                        recreate()
                    }
                }
            }
            MenuAction.CONFIGURACOES -> showSettings()
            MenuAction.NOTIFICACOES -> Anim.startActivityFade(
                this, Intent(this, NotificationsActivity::class.java)
            )
            MenuAction.BIBLIOTECA -> selectTab(Tab.SONGS)
            MenuAction.BAIXAR -> TopNav.goDownload(this, currentDest())
            MenuAction.PLAYLISTS -> selectTab(Tab.PLAYLISTS)
            MenuAction.ARMAZENAMENTO -> showStorage()
            MenuAction.SOBRE -> showAboutDialog()
        }
    }

    /** Acesso vindo do menu de outra tela (Baixar). */
    private fun handleMenuIntent(openIntent: Intent?) {
        val action = openIntent
            ?.getStringExtra(EXTRA_MENU_ACTION) ?: return
        openIntent.removeExtra(EXTRA_MENU_ACTION)
        val parsed = MenuAction.values()
            .firstOrNull { it.name == action } ?: return
        // Espera a tela montar antes de abrir painel/diálogo.
        findViewById<View>(android.R.id.content).post {
            handleMenuAction(parsed)
        }
    }

    private fun showAboutDialog() {
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (ignored: Exception) {
            null
        }
        AlertDialog.Builder(this)
            .setTitle("Guren Player")
            .setMessage(
                "Versão " + (versionName ?: "2.1.0") + "\n\n" +
                    "Baixe e escute suas músicas, com opção de " +
                    "baixar vídeo. Tudo salvo neste celular."
            )
            .setPositiveButton("Verificar atualização") { _, _ ->
                Toast.makeText(
                    this, R.string.update_checking, Toast.LENGTH_SHORT
                ).show()
                checkForUpdates(manual = true)
            }
            .setNegativeButton("Fechar", null)
            .showMotion()
    }

    private fun showSettings() {
        if (settingsScreen?.dialog?.isShowing == true) return
        settingsAppearanceDirty = false
        lateinit var screen: SettingsUi.Screen

        fun build() {
            val scrollY = screen.scroll.scrollY
            val content = screen.content
            content.removeAllViews()
            fun refresh() = build()

            val appearance = SettingsUi.section(this, content, "Aparência")
            SettingsUi.row(
                this, appearance, "Temas do aplicativo",
                AppThemeStore.currentLabel(this) +
                    " • abrir a área de temas",
                helpKey = "temas_app"
            ) {
                ThemesUi.show(this) {
                    settingsAppearanceDirty = true
                    refresh()
                }
            }
            SettingsUi.row(
                this, appearance, "Personalização geral",
                AppColors.labelOf(SolTheme.appearance.colorMode) +
                    " • cor, cartões, capas e Baixar",
                helpKey = "aparencia"
            ) {
                AppearanceUi.show(this) { dirty ->
                    if (dirty) {
                        settingsAppearanceDirty = true
                        refresh()
                    }
                }
            }

            val playback = SettingsUi.section(this, content, "Reprodução")
            SettingsUi.row(
                this, playback, "Crossfade",
                if (PlayerManager.crossfadeSeconds == 0) "Desligado"
                else "${PlayerManager.crossfadeSeconds} segundos",
                helpKey = "crossfade"
            ) { showCrossfadeDialog { refresh() } }
            SettingsUi.switchRow(
                this, playback, "Volume nivelado",
                checked = PlayerManager.normalizeVolume,
                helpKey = "volume_nivelado"
            ) { enabled -> PlayerManager.setNormalizeVolume(this, enabled) }
            SettingsUi.switchRow(
                this, playback, "Pular silêncio",
                checked = PlayerManager.skipSilence,
                helpKey = "pular_silencio"
            ) { enabled -> PlayerManager.setSkipSilence(this, enabled) }
            SettingsUi.row(
                this, playback, "Equalizador",
                PlayerManager.eqStateLabel(), helpKey = "equalizador"
            ) { showEqualizerDialog { refresh() } }
            SettingsUi.row(
                this, playback, "Timer de sono",
                if (PlayerManager.sleepTimerActive) {
                    "Para em ${PlayerManager.sleepTimerRemainingMinutes()} min"
                } else {
                    "Desligado"
                },
                helpKey = "timer_sono"
            ) { showSleepTimerDialog { refresh() } }

            val downloads =
                SettingsUi.section(this, content, "Downloads e canais")
            SettingsUi.switchRow(
                this, downloads, "Avisar vídeos novos",
                checked = NewVideoStore(this).alertsEnabled,
                helpKey = "avisos_videos_novos"
            ) { enabled ->
                NewVideoStore(this).alertsEnabled = enabled
                if (enabled) NewVideoChecker.checkAsync(this)
            }
            SettingsUi.switchRow(
                this, downloads, "Avisar download concluído",
                checked = SolSettings.notifyDownloadDone(this),
                helpKey = "aviso_download"
            ) { enabled -> SolSettings.setNotifyDownloadDone(this, enabled) }
            SettingsUi.switchRow(
                this, downloads, "Baixar só no Wi-Fi",
                checked = SolSettings.wifiOnly(this),
                helpKey = "wifi"
            ) { enabled -> SolSettings.setWifiOnly(this, enabled) }
            SettingsUi.row(
                this, downloads, "Qualidade do áudio",
                DownloadQuality.audioLabel(SolSettings.audioQuality(this)),
                helpKey = "qualidade_audio"
            ) { showAudioQualityDialog { refresh() } }
            SettingsUi.row(
                this, downloads, "Qualidade do vídeo",
                DownloadQuality.videoLabel(SolSettings.videoQuality(this)),
                helpKey = "qualidade_video"
            ) { showVideoQualityDialog { refresh() } }
            SettingsUi.row(
                this, downloads, "Central de notificações",
                helpKey = "aviso_topo_central"
            ) {
                Anim.startActivityFade(
                    this,
                    Intent(this, NotificationsActivity::class.java)
                )
            }
            SettingsUi.row(
                this, downloads, "Painel dos canais",
                helpKey = "painel_canais"
            ) {
                Anim.startActivityNoTransition(
                    this,
                    Intent(this, DownloadActivity::class.java)
                        .putExtra(NewVideoChecker.EXTRA_OPEN_PANEL, true)
                        .putExtra(TopNav.EXTRA_MOTION, true)
                )
            }

            val library = SettingsUi.section(this, content, "Biblioteca")
            SettingsUi.row(
                this, library, "Ordenar músicas", sortMode.label,
                helpKey = "ordenar"
            ) { showSortDialog { refresh() } }
            SettingsUi.row(
                this, library, "Armazenamento",
                helpKey = "armazenamento"
            ) { showStorage() }
            SettingsUi.switchRow(
                this, library, "Buscar letra automaticamente",
                checked = SolSettings.lyricsAutoSearch(this),
                helpKey = "letra_automatica"
            ) { enabled -> SolSettings.setLyricsAutoSearch(this, enabled) }
            SettingsUi.row(
                this, library, "Buscar letras que faltam",
                helpKey = "letra_automatica"
            ) { fetchMissingLyrics() }
            SettingsUi.row(
                this, library, "Duplicadas", helpKey = "duplicadas"
            ) { showDuplicates() }
            SettingsUi.row(
                this, library, "Faxina da biblioteca", helpKey = "faxina"
            ) { showCleanup() }
            SettingsUi.row(this, library, "Estatísticas") { showStatistics() }

            val data = SettingsUi.section(this, content, "Dados e backup")
            SettingsUi.row(
                this, data, "Exportar backup", helpKey = "backup"
            ) { exportBackup() }
            SettingsUi.row(
                this, data, "Importar backup", helpKey = "backup"
            ) { importBackup() }
            SettingsUi.row(
                this, data, "Backup automático",
                if (AutoBackupStore(this).enabled) "Ligado" else "Desligado",
                helpKey = "backup_automatico"
            ) { showAutoBackupDialog { refresh() } }

            val about = SettingsUi.section(this, content, "Sobre")
            val versionName = try {
                packageManager.getPackageInfo(packageName, 0).versionName
            } catch (ignored: Exception) {
                null
            }
            SettingsUi.row(
                this, about, "Versão do Guren Player",
                versionName ?: "—"
            ) {
                Toast.makeText(this, "Guren Player " +
                    (versionName ?: ""), Toast.LENGTH_SHORT).show()
            }
            SettingsUi.switchRow(
                this, about, UpdateTexts.AUTO_TITLE,
                value = "Verifica, baixa e instala sozinho no " +
                    "Wi-Fi, sem você tocar em nada",
                checked = SolSettings.autoUpdateWifi(this),
                helpKey = "atualizacao_automatica"
            ) { enabled ->
                SolSettings.setAutoUpdateWifi(this, enabled)
                if (enabled) {
                    UpdateChecker.ensureScheduled(this)
                    UpdateChecker.autoCheckAsync(this, force = true)
                    Toast.makeText(
                        this,
                        "Atualização automática no Wi-Fi ligada ✓",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    // 2.9.2: o job continua para avisar de
                    // versão nova; só o download sozinho desliga.
                    UpdateChecker.ensureScheduled(this)
                    Toast.makeText(
                        this,
                        "Download automático desligado — o app " +
                            "ainda avisa quando sair versão nova.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            SettingsUi.row(this, about, "Verificar atualização") {
                Toast.makeText(
                    this, R.string.update_checking, Toast.LENGTH_SHORT
                ).show()
                checkForUpdates(manual = true)
            }
            if (!SolNotify.canPost(this)) {
                SettingsUi.row(
                    this, about,
                    "Notificações desligadas neste celular",
                    "Sem elas, o aviso de atualização só aparece " +
                        "dentro do app. Toque para ativar."
                ) {
                    try {
                        startActivity(
                            android.content.Intent(
                                android.provider.Settings
                                    .ACTION_APP_NOTIFICATION_SETTINGS
                            ).putExtra(
                                android.provider.Settings
                                    .EXTRA_APP_PACKAGE,
                                packageName
                            )
                        )
                    } catch (ignored: Exception) {
                        Toast.makeText(
                            this,
                            UpdateTexts.NOTIFICATION_OFF_HINT,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }

            SettingsUi.restoreScroll(screen, scrollY)
        }

        screen = SettingsUi.fullScreen(
            this, "Configurações",
            "Toque no ? para entender cada opção"
        ) {
            settingsScreen = null
            settingsRefresh = null
            // Aparência mudou: recria a biblioteca já com o visual novo
            // (antes isso acontecia ao fechar o painel de aparência).
            if (settingsAppearanceDirty) {
                settingsAppearanceDirty = false
                SolWidgetProvider.updateAll(this)
                recreate()
            }
        }
        settingsScreen = screen
        settingsRefresh = { build() }
        build()
    }

    /** Equalizador a partir das Configurações (mesmo do player). */
    private fun showEqualizerDialog(onDone: () -> Unit = {}) {
        // 2.12.0: tela do equalizador estilo Lark.
        EqualizerUi.show(this) { onDone() }
    }

    /** Timer de sono a partir das Configurações (mesmo do player). */
    private fun showSleepTimerDialog(onDone: () -> Unit = {}) {
        val labels = listOf(
            getString(R.string.sleep_off), "15 min", "30 min",
            "45 min", "60 min"
        )
        val values = intArrayOf(0, 15, 30, 45, 60)
        val current = if (!PlayerManager.sleepTimerActive) 0
            else PlayerManager.sleepTimerRemainingMinutes()
        // 2.16.0: minutos restantes fora da lista não marcam
        // "Desligado" (mesma correção já feita no player).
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
            onDone()
        }
    }

    // ---------- Crossfade (1.5.0) ----------
    private fun showCrossfadeDialog(onDone: () -> Unit = {}) {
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
            onDone()
        }
    }

    // ---------- Duplicadas (1.5.0) ----------
    private fun showDuplicates() {
        val groups = DuplicateFinder.findGroups(allSongs)
        if (groups.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Duplicadas")
                .setMessage("Nenhuma duplicada encontrada ☀️\n\n" +
                    "Sua biblioteca está limpinha: nenhuma música repetida " +
                    "com o mesmo nome e duração.")
                .setPositiveButton("Beleza", null)
                .showMotion()
            return
        }
        // Seleção de apagar por grupo (sempre sobra pelo menos uma).
        val selections = groups.map {
            DuplicateFinder.initialDeleteSelection(it).toMutableSet()
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(this@MainActivity, 20), SolTheme.dp(this@MainActivity, 8),
                SolTheme.dp(this@MainActivity, 20), 0)
        }
        HelpUi.headerRow(this, container, "duplicadas")
        container.addView(SolTheme.caption(
            this,
            "${groups.size} grupo(s) de músicas repetidas. " +
                "As marcadas serão apagadas do celular; a melhor cópia fica.",
            13f
        ).apply { setLineSpacing(0f, 1.3f) })

        lateinit var dialog: AlertDialog
        fun refreshDeleteButton() {
            val count = selections.sumOf { it.size }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                text = "Apagar cópias ($count)"
                isEnabled = count > 0
                setTextColor(if (count > 0) SolTheme.danger else SolTheme.textHint)
            }
        }

        for ((groupIndex, group) in groups.withIndex()) {
            val keeper = DuplicateFinder.keeperOf(group)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SolTheme.cardElevated(this@MainActivity)
                setPadding(SolTheme.dp(this@MainActivity, 14), SolTheme.dp(this@MainActivity, 12),
                    SolTheme.dp(this@MainActivity, 14), SolTheme.dp(this@MainActivity, 8))
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val cover = ImageView(this).apply {
                scaleType = SolTheme.coverScaleType()
                setImageResource(R.drawable.ic_music_note)
                setColorFilter(SolTheme.textHint)
            }
            SolTheme.clipRounded(cover, 12)
            header.addView(
                cover,
                LinearLayout.LayoutParams(
                    SolTheme.dp(this, 48), SolTheme.dp(this, 48)
                )
            )
            AlbumArtLoader.loadAsync(this, keeper, 160) { bmp ->
                if (bmp != null) {
                    SolTheme.applyCoverBitmap(cover, bmp)
                }
            }
            val titles = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(SolTheme.dp(this@MainActivity, 12), 0, 0, 0)
                addView(SolTheme.body(this@MainActivity, keeper.title, 14.5f).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                addView(SolTheme.caption(
                    this@MainActivity,
                    "${group.size} cópias • ${MusicRepository.formatDuration(keeper.duration)}",
                    12.5f
                ))
            }
            header.addView(
                titles,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            card.addView(header)

            for (song in group) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, SolTheme.dp(this@MainActivity, 6), 0, 0)
                    minimumHeight = SolTheme.dp(this@MainActivity, 48)
                }
                val check = CheckBox(this).apply {
                    isChecked = selections[groupIndex].contains(song.id)
                    contentDescription = "Apagar esta cópia"
                    setOnCheckedChangeListener { box, checked ->
                        if (checked) {
                            val candidate = selections[groupIndex] + song.id
                            if (candidate.size >= group.size) {
                                box.isChecked = false
                                Toast.makeText(
                                    this@MainActivity,
                                    "Uma cópia precisa ficar ☀️",
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@setOnCheckedChangeListener
                            }
                            selections[groupIndex].add(song.id)
                        } else {
                            selections[groupIndex].remove(song.id)
                        }
                        refreshDeleteButton()
                    }
                }
                row.addView(check)
                val details = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    val keepLabel = if (song.id == keeper.id) " • manter" else ""
                    addView(SolTheme.body(
                        this@MainActivity,
                        "${song.folderName}$keepLabel",
                        13.5f
                    ).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        if (song.id == keeper.id) setTextColor(SolTheme.accent)
                    })
                    val sizeLabel = if (song.sizeBytes > 0) {
                        formatBytes(song.sizeBytes)
                    } else "tamanho ?"
                    val dateLabel = if (song.dateAdded > 0) {
                        java.text.SimpleDateFormat(
                            "dd/MM/yyyy", java.util.Locale("pt", "BR")
                        ).format(java.util.Date(song.dateAdded * 1000))
                    } else "sem data"
                    addView(SolTheme.caption(
                        this@MainActivity,
                        "$sizeLabel • $dateLabel • ${song.artist}",
                        12f
                    ).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                row.addView(
                    details,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
                card.addView(row)
            }
            container.addView(
                card,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(this@MainActivity, 12) }
            )
        }

        val scroll = ScrollView(this).apply { addView(container) }
        dialog = AlertDialog.Builder(this)
            .setTitle("Duplicadas")
            .setView(scroll)
            .setPositiveButton("Apagar cópias") { _, _ ->
                val toDelete = groups.flatMapIndexed { index, group ->
                    val selected = DuplicateFinder.sanitizeSelection(
                        group, selections[index]
                    )
                    group.filter { selected.contains(it.id) }
                }
                if (toDelete.isNotEmpty()) confirmDeleteDuplicates(toDelete)
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
        refreshDeleteButton()
    }

    private fun confirmDeleteDuplicates(songs: List<Song>) {
        val dialog = AlertDialog.Builder(this)
            .setTitle("Apagar ${songs.size} cópia(s)?")
            .setMessage(
                "Isso apaga os arquivos duplicados do celular, não só do " +
                    "Guren Player. Uma cópia de cada música continua. " +
                    "Não dá para desfazer."
            )
            .setPositiveButton("Apagar") { _, _ -> deleteSongsBatch(songs) }
            .setNegativeButton("Cancelar", null)
            .showMotion()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ?.setTextColor(SolTheme.danger)
    }

    private fun deleteSongsBatch(songs: List<Song>) {
        if (Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
        ) {
            pendingDeleteSongs = songs
            requestPermissions(
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_DELETE_WRITE
            )
            return
        }
        performDeleteBatch(songs, afterConsent = false)
    }

    private fun performDeleteBatch(songs: List<Song>, afterConsent: Boolean) {
        val existing = songs.filter { songRowExists(it) }
        val alreadyGone = songs.filterNot { existing.contains(it) }
        if (existing.isEmpty()) {
            onSongsDeleted(songs)
            return
        }
        // Android 11+: um consentimento só para todas as cópias.
        if (Build.VERSION.SDK_INT >= 30 && !afterConsent) {
            val deletedDirectly = ArrayList<Song>()
            val needsConsent = ArrayList<Song>()
            for (song in existing) {
                try {
                    val rows = contentResolver.delete(Uri.parse(song.uri), null, null)
                    if (rows > 0 || !songRowExists(song)) deletedDirectly.add(song)
                    else needsConsent.add(song)
                } catch (ignored: Exception) {
                    if (!songRowExists(song)) deletedDirectly.add(song)
                    else needsConsent.add(song)
                }
            }
            if (needsConsent.isEmpty()) {
                onSongsDeleted(alreadyGone + deletedDirectly)
                return
            }
            pendingDeleteSongs = needsConsent
            batchDeleteAfterConsent = true
            try {
                val sender = MediaStore.createDeleteRequest(
                    contentResolver, needsConsent.map { Uri.parse(it.uri) }
                ).intentSender
                startIntentSenderForResult(
                    sender, REQUEST_DELETE_CONSENT, null, 0, 0, 0
                )
                if (deletedDirectly.isNotEmpty() || alreadyGone.isNotEmpty()) {
                    onSongsDeleted(alreadyGone + deletedDirectly, silent = true)
                }
            } catch (ignored: Exception) {
                pendingDeleteSongs = emptyList()
                batchDeleteAfterConsent = false
                onSongsDeleted(alreadyGone + deletedDirectly, silent = true)
                Toast.makeText(
                    this,
                    "Não consegui apagar as cópias. Elas continuam no celular.",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }
        // Android 10 ou menos / depois do consentimento: um a um.
        val deleted = ArrayList<Song>(alreadyGone)
        var recoverable: RecoverableSecurityException? = null
        var recoverableSong: Song? = null
        for (song in existing) {
            try {
                val rows = contentResolver.delete(Uri.parse(song.uri), null, null)
                if (rows > 0 || !songRowExists(song)) deleted.add(song)
            } catch (e: RecoverableSecurityException) {
                if (!afterConsent && recoverable == null) {
                    recoverable = e
                    recoverableSong = song
                }
            } catch (ignored: Exception) {
                if (!songRowExists(song)) deleted.add(song)
            }
        }
        val remaining = existing.filterNot { deleted.contains(it) }
        if (recoverable != null && remaining.isNotEmpty()) {
            pendingDeleteSongs = remaining
            batchDeleteAfterConsent = true
            try {
                startIntentSenderForResult(
                    recoverable.userAction.actionIntent.intentSender,
                    REQUEST_DELETE_CONSENT, null, 0, 0, 0
                )
                if (deleted.isNotEmpty()) onSongsDeleted(deleted, silent = true)
                return
            } catch (ignored: Exception) {
                pendingDeleteSongs = emptyList()
                batchDeleteAfterConsent = false
            }
        }
        if (deleted.isNotEmpty()) onSongsDeleted(deleted)
        if (remaining.isNotEmpty()) {
            Toast.makeText(
                this,
                "Não consegui apagar ${remaining.size} cópia(s).",
                Toast.LENGTH_LONG
            ).show()
        }
        @Suppress("UNUSED_EXPRESSION") recoverableSong
    }

    private fun onSongsDeleted(songs: List<Song>, silent: Boolean = false) {
        if (songs.isEmpty()) return
        for (song in songs) onSongDeleted(song, silent = true)
        if (!silent) {
            Toast.makeText(
                this,
                if (songs.size == 1) "Música apagada do celular"
                else "${songs.size} músicas apagadas do celular",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // ---------- Faxina da biblioteca (1.7.0, item 27) ----------
    private fun showCleanup() {
        if (allSongs.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Faxina da biblioteca")
                .setMessage("Nenhuma música na biblioteca ainda.")
                .setPositiveButton("Beleza", null)
                .showMotion()
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle("Faxina da biblioteca")
            .setMessage("Procurando músicas sem capa, nomes bagunçados " +
                "e arquivos curtinhos…")
            .setCancelable(false)
            .showMotion()
        val songsSnapshot = allSongs
        Thread {
            // Sem capa de verdade: tenta as mesmas fontes da lista.
            val noCoverIds = songsSnapshot.filter { song ->
                try {
                    AlbumArtLoader.loadSync(this, song, 96) == null
                } catch (ignored: Throwable) {
                    false
                }
            }.map { it.id }.toSet()
            val groups = LibraryCleanup.scan(songsSnapshot, noCoverIds)
            runOnUiThread {
                progress.dismiss()
                if (isFinishing || isDestroyed) return@runOnUiThread
                showCleanupResults(groups)
            }
        }.start()
    }

    private fun showCleanupResults(
        groups: Map<LibraryCleanup.Issue, List<Song>>
    ) {
        val nonEmpty = LibraryCleanup.Issue.values()
            .mapNotNull { issue ->
                groups[issue]?.takeIf { it.isNotEmpty() }?.let { issue to it }
            }
        if (nonEmpty.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Faxina da biblioteca")
                .setMessage("Biblioteca limpinha ☀️\n\nNenhuma música sem " +
                    "capa, nome bagunçado ou arquivo curtinho.")
                .setPositiveButton("Beleza", null)
                .showMotion()
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(this@MainActivity, 20),
                SolTheme.dp(this@MainActivity, 8),
                SolTheme.dp(this@MainActivity, 20), 0)
        }
        container.addView(SolTheme.caption(
            this,
            "Marque o que quer arrumar. Nada muda sem você confirmar. " +
                "Toque numa música para editar ela na mão.",
            13f
        ).apply { setLineSpacing(0f, 1.3f) })

        lateinit var dialog: AlertDialog
        for ((issue, songs) in nonEmpty) {
            val selected = HashSet<Long>()
            // Nome bagunçado vem marcado: a correção é só capitalização/
            // limpeza e dá para desmarcar. Excluir nunca vem marcado.
            if (issue == LibraryCleanup.Issue.MESSY_TITLE) {
                selected.addAll(songs.map { it.id })
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SolTheme.cardElevated(this@MainActivity)
                setPadding(SolTheme.dp(this@MainActivity, 14),
                    SolTheme.dp(this@MainActivity, 12),
                    SolTheme.dp(this@MainActivity, 14),
                    SolTheme.dp(this@MainActivity, 10))
            }
            card.addView(SolTheme.body(
                this, "${issue.label} (${songs.size})", 15f, true
            ).apply { maxLines = 2 })
            for (song in songs) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = SolTheme.dp(this@MainActivity, 52)
                    setPadding(0, SolTheme.dp(this@MainActivity, 4), 0,
                        SolTheme.dp(this@MainActivity, 4))
                }
                val check = CheckBox(this).apply {
                    isChecked = song.id in selected
                    contentDescription = "Selecionar ${song.title}"
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selected.add(song.id)
                        else selected.remove(song.id)
                    }
                }
                row.addView(check)
                val details = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(SolTheme.body(
                        this@MainActivity, song.title, 14f
                    ).apply {
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    val subtitle = if (issue == LibraryCleanup.Issue.MESSY_TITLE) {
                        "→ ${LibraryCleanup.fixedTitle(song.title)}"
                    } else {
                        songMetaLine(song.artist, song.album) +
                            " • " +
                            MusicRepository.formatDuration(song.duration)
                    }
                    addView(SolTheme.caption(
                        this@MainActivity, subtitle, 12.5f
                    ).apply {
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        if (issue == LibraryCleanup.Issue.MESSY_TITLE) {
                            setTextColor(SolTheme.accent)
                        }
                    })
                    setOnClickListener {
                        dialog.dismiss()
                        showEditSongDialog(song)
                    }
                }
                row.addView(
                    details,
                    LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    )
                )
                card.addView(row)
            }
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, SolTheme.dp(this@MainActivity, 8), 0, 0)
            }
            if (issue == LibraryCleanup.Issue.MESSY_TITLE) {
                actions.addView(Button(this).apply {
                    text = "Corrigir nomes"
                    isAllCaps = false
                    maxLines = 1
                    setOnClickListener {
                        val chosen = songs.filter { it.id in selected }
                        if (chosen.isEmpty()) {
                            Toast.makeText(
                                this@MainActivity,
                                "Marque pelo menos uma música.",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            dialog.dismiss()
                            confirmCleanupFix(chosen)
                        }
                    }
                })
            }
            actions.addView(Button(this).apply {
                text = "Excluir selecionadas"
                isAllCaps = false
                maxLines = 1
                setTextColor(SolTheme.danger)
                setOnClickListener {
                    val chosen = songs.filter { it.id in selected }
                    if (chosen.isEmpty()) {
                        Toast.makeText(
                            this@MainActivity,
                            "Marque pelo menos uma música.",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        dialog.dismiss()
                        confirmCleanupDelete(chosen)
                    }
                }
            })
            card.addView(actions)
            container.addView(
                card,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(this@MainActivity, 12) }
            )
        }
        val scroll = ScrollView(this).apply { addView(container) }
        dialog = AlertDialog.Builder(this)
            .setTitle("Faxina da biblioteca")
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .showMotion()
    }

    private fun confirmCleanupFix(songs: List<Song>) {
        val message = StringBuilder(
            "Corrigir o nome de ${songs.size} música(s)?\n"
        )
        songs.take(8).forEach { song ->
            message.append("\n• ${song.title}\n  → " +
                LibraryCleanup.fixedTitle(song.title))
        }
        if (songs.size > 8) message.append("\n• … e mais ${songs.size - 8}")
        AlertDialog.Builder(this)
            .setTitle("Corrigir nomes")
            .setMessage(message.toString())
            .setPositiveButton("Corrigir") { _, _ ->
                cleanupFixQueue.clear()
                cleanupFixDone = 0
                cleanupFixFailed = 0
                songs.forEach { song ->
                    cleanupFixQueue.add(
                        SongEditor.EditRequest(
                            song = song,
                            title = LibraryCleanup.fixedTitle(song.title),
                            artist = song.artist,
                            album = song.album,
                            cover = null,
                            coverChanged = false
                        )
                    )
                }
                Toast.makeText(
                    this, "Corrigindo ${songs.size} nome(s)…",
                    Toast.LENGTH_SHORT
                ).show()
                nextCleanupFix()
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    private fun nextCleanupFix() {
        if (cleanupFixQueue.isEmpty()) {
            val done = cleanupFixDone
            val failed = cleanupFixFailed
            cleanupFixDone = 0
            cleanupFixFailed = 0
            if (done > 0 || failed > 0) {
                Toast.makeText(
                    this,
                    when {
                        failed == 0 -> "$done nome(s) corrigido(s) ☀️"
                        done == 0 -> "Não consegui corrigir os nomes."
                        else -> "$done corrigido(s), $failed não deu."
                    },
                    Toast.LENGTH_LONG
                ).show()
                if (audioPermissionGranted) loadSongs()
            }
            return
        }
        performEdit(cleanupFixQueue.removeAt(0))
    }

    private fun confirmCleanupDelete(songs: List<Song>) {
        val dialog = AlertDialog.Builder(this)
            .setTitle("Excluir ${songs.size} música(s)?")
            .setMessage(
                "Isso apaga os arquivos selecionados do celular, não só " +
                    "do Guren Player. Não dá para desfazer."
            )
            .setPositiveButton("Excluir") { _, _ -> deleteSongsBatch(songs) }
            .setNegativeButton("Cancelar", null)
            .showMotion()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ?.setTextColor(SolTheme.danger)
    }

    private fun showStatistics() {
        val songs = allSongs
        val totalMs = songs.sumOf { it.duration }
        val counts = PlayCountStore.counts(this)
        val top = PlayCountStore.topPlayed(counts, 5)
        val byId = songs.associateBy { it.id }
        val channels = try { DownloadStore(this).loadChannels().size } catch (ignored: Exception) { 0 }
        val downloadedAudio = try { DownloadStore(this).downloadedAudioIds().size } catch (ignored: Exception) { 0 }
        val downloadedVideo = try { DownloadStore(this).downloadedVideoIds().size } catch (ignored: Exception) { 0 }
        val message = StringBuilder()
        message.append("🎵  ${songs.size} músicas • ${formatTotalTime(totalMs)}\n")
        message.append("❤️  ${FavoritesStore.ids(this).size} favoritas • ${PlaylistStore.listNames(this).size} playlists\n")
        message.append("📺  $channels canais • $downloadedAudio áudios e $downloadedVideo vídeos baixados\n")
        val topLines = top.mapNotNull { (id, count) ->
            byId[id]?.let { "• ${it.title} — ${it.artist} ($count×)" }
        }
        if (topLines.isNotEmpty()) {
            message.append("\nMais tocadas:\n").append(topLines.joinToString("\n"))
        } else {
            message.append("\nMais tocadas: toque algumas músicas e volte aqui ☀️")
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Estatísticas")
            .setMessage(message.toString())
            .setNeutralButton("Armazenamento") { _, _ -> showStorage() }
            .setPositiveButton("Fechar", null)
            .showMotion()
        // Espaço usado calculado fora da thread de UI e acrescentado ao diálogo.
        Thread {
            var bytes = 0L
            for (song in songs) {
                try {
                    val f = File(song.path)
                    if (f.isFile) bytes += f.length()
                } catch (ignored: Exception) { }
            }
            runOnUiThread {
                if (dialog.isShowing) {
                    dialog.setMessage(message.toString() + "\n\n💾  Biblioteca: ${formatBytes(bytes)}")
                }
            }
        }.start()
    }

    // ---------- Backup (1.4.0) ----------
    private fun exportBackup() {
        try {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "guren-player-backup.json")
            }
            startActivityForResult(intent, REQUEST_EXPORT_BACKUP)
        } catch (e: Exception) {
            Toast.makeText(this, "Não consegui abrir o seletor de arquivos", Toast.LENGTH_LONG).show()
        }
    }

    private fun importBackup() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, REQUEST_IMPORT_BACKUP)
        } catch (e: Exception) {
            Toast.makeText(this, "Não consegui abrir o seletor de arquivos", Toast.LENGTH_LONG).show()
        }
    }

    // ---------- Backup automático (1.7.0, item 31) ----------
    // Um arquivo rotativo na pasta escolhida (atual + anterior, nunca
    // mais que 2): canais, playlists, favoritas e ajustes, 1x por semana.
    private fun showAutoBackupDialog(onDone: () -> Unit = {}) {
        val store = AutoBackupStore(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(this@MainActivity, 20),
                SolTheme.dp(this@MainActivity, 8),
                SolTheme.dp(this@MainActivity, 20), 0)
        }
        HelpUi.headerRow(this, container, "backup_automatico")
        container.addView(SolTheme.caption(
            this,
            "Arquivos: ${AutoBackupPolicy.CURRENT_FILE_NAME} e " +
                AutoBackupPolicy.PREVIOUS_FILE_NAME,
            12.5f
        ).apply { setLineSpacing(0f, 1.3f) })

        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = SolTheme.dp(this@MainActivity, 52)
            setPadding(0, SolTheme.dp(this@MainActivity, 10), 0, 0)
        }
        switchRow.addView(
            SolTheme.body(this, "Backup automático semanal", 15f).apply {
                setLineSpacing(0f, 1.2f)
            },
            LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        val toggle = Switch(this).apply {
            isChecked = store.enabled
            contentDescription = "Backup automático semanal"
        }
        switchRow.addView(toggle)
        container.addView(switchRow)

        val folderLabel = store.treeUri?.let { uriText ->
            val decoded = Uri.decode(uriText)
            decoded.substringAfterLast(':').substringAfterLast('/')
                .ifBlank { "pasta escolhida" }
        }
        val lastLabel = if (store.lastBackupAtMs > 0) {
            java.text.SimpleDateFormat(
                "dd/MM/yyyy 'às' HH:mm", java.util.Locale("pt", "BR")
            ).format(java.util.Date(store.lastBackupAtMs))
        } else {
            "nunca"
        }
        container.addView(SolTheme.caption(
            this,
            "Pasta: ${folderLabel ?: "nenhuma escolhida"}\n" +
                "Último backup: $lastLabel",
            13f
        ).apply {
            setLineSpacing(0f, 1.35f)
            setPadding(0, SolTheme.dp(this@MainActivity, 6), 0, 0)
        })

        lateinit var dialog: AlertDialog
        fun actionButton(label: String, action: () -> Unit) {
            container.addView(Button(this).apply {
                text = label
                isAllCaps = false
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(this@MainActivity, 8) }
                setOnClickListener { dialog.dismiss(); action() }
            })
        }
        actionButton(
            if (folderLabel == null) "Escolher pasta do backup"
            else "Trocar pasta do backup"
        ) { chooseAutoBackupFolder() }
        actionButton("Fazer backup agora") {
            if (store.treeUri == null) {
                Toast.makeText(
                    this, "Escolha a pasta do backup primeiro.",
                    Toast.LENGTH_LONG
                ).show()
                chooseAutoBackupFolder()
            } else {
                runAutoBackup(manual = true)
            }
        }
        actionButton("Restaurar do backup automático") {
            restoreAutoBackup()
        }

        toggle.setOnCheckedChangeListener { _, checked ->
            store.enabled = checked
            if (checked && store.treeUri == null) {
                dialog.dismiss()
                Toast.makeText(
                    this, "Escolha a pasta onde o backup vai morar.",
                    Toast.LENGTH_LONG
                ).show()
                chooseAutoBackupFolder()
            } else if (checked) {
                maybeAutoBackup()
            }
        }

        val scroll = ScrollView(this).apply { addView(container) }
        dialog = AlertDialog.Builder(this)
            .setTitle("Backup automático")
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .setOnDismissListener { onDone() }
            .showMotion()
    }

    private fun chooseAutoBackupFolder() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
            }
            startActivityForResult(intent, REQUEST_AUTO_BACKUP_FOLDER)
        } catch (ignored: Exception) {
            Toast.makeText(
                this, "Não consegui abrir o seletor de pastas",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /** Chamado ao abrir/voltar ao app: backup semanal sem travar nada. */
    private fun maybeAutoBackup() {
        try {
            val store = AutoBackupStore(this)
            if (store.treeUri != null && store.isDue()) {
                runAutoBackup(manual = false)
            }
        } catch (ignored: Throwable) {
        }
    }

    private fun currentBackupData(): Backup.Data {
        // 60: refs com nome/artista/duração para o backup encaixar
        // em outro celular (manual e automático usam o mesmo dado).
        val songs = allSongs.ifEmpty {
            try {
                MusicRepository.loadSongs(this)
            } catch (ignored: Throwable) {
                emptyList()
            }
        }
        val playlists = PlaylistStore.listNames(this).associateWith { name ->
            PlaylistStore.getIds(this, name)
        }
        return Backup.Data(
            channels = DownloadStore(this).loadChannels(),
            playlists = playlists,
            favoriteIds = FavoritesStore.ids(this),
            settings = currentSettings(this),
            channelRules = ChannelRulesStore(this).all(),
            collections = CollectionStore(this).load(),
            smartPlaylists = SmartPlaylistStore(this).load(),
            playlistRefs = playlists.mapValues { (_, ids) ->
                PortableBackupOps.refsFor(ids, songs)
            },
            favoriteRefs = PortableBackupOps.refsFor(
                FavoritesStore.ids(this), songs
            ),
            savedThemes = AppThemeStore.savedThemes(this),
            // 2.12.0: bytes das fotos de fundo (atual + temas)
            // para o backup restaurar a foto em outro celular.
            wallpaperImages = run {
                val ids = LinkedHashSet<String>()
                val current = AppearanceStore.load(this)
                if (current.hasWallpaper) ids.add(current.wallpaperId)
                AppThemeStore.savedThemes(this).forEach { theme ->
                    val a = theme.snapshot.appearance
                    if (a.hasWallpaper) ids.add(a.wallpaperId)
                }
                ids.mapNotNull { id ->
                    WallpaperStore.base64Of(this, id)?.let { id to it }
                }.toMap()
            }
        )
    }

    /**
     * 60: tenta encaixar referências pendentes de backup na
     * biblioteca atual; o que casar entra na playlist/favoritas e
     * sai da lista de pendentes. Silencioso e sem apagar nada.
     */
    private fun rematchPortablePending(songs: List<Song>) {
        try {
            val pendingPlaylists = PortablePendingStore.loadPlaylists(this)
            val pendingFavorites = PortablePendingStore.loadFavorites(this)
            if (pendingPlaylists.isEmpty() && pendingFavorites.isEmpty()) {
                return
            }
            val remainingPlaylists =
                LinkedHashMap<String, List<Backup.SongRef>>()
            for ((name, refs) in pendingPlaylists) {
                val result = PortableBackupOps.match(refs, songs)
                if (result.matchedIds.isNotEmpty()) {
                    PlaylistStore.create(this, name)
                    result.matchedIds.forEach {
                        PlaylistStore.addSong(this, name, it)
                    }
                }
                if (result.unmatched.isNotEmpty()) {
                    remainingPlaylists[name] = result.unmatched
                }
            }
            val favResult = PortableBackupOps.match(pendingFavorites, songs)
            if (favResult.matchedIds.isNotEmpty()) {
                FavoritesStore.setAll(
                    this, FavoritesStore.ids(this) + favResult.matchedIds
                )
            }
            PortablePendingStore.save(
                this, remainingPlaylists, favResult.unmatched
            )
        } catch (ignored: Throwable) {
        }
    }

    private fun runAutoBackup(manual: Boolean) {
        val store = AutoBackupStore(this)
        val treeUriText = store.treeUri ?: return
        Thread {
            val ok = try {
                writeAutoBackup(Uri.parse(treeUriText))
            } catch (ignored: Throwable) {
                false
            }
            if (ok) {
                store.markBackupDone()
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when {
                    ok && manual -> Toast.makeText(
                        this, "Backup feito ☀️", Toast.LENGTH_SHORT
                    ).show()
                    !ok && manual -> Toast.makeText(
                        this,
                        "Não consegui fazer o backup. Confira a pasta " +
                            "escolhida em Configurações → Backup automático.",
                        Toast.LENGTH_LONG
                    ).show()
                    !ok && store.shouldWarnFailure() -> {
                        store.markFailureWarned()
                        Toast.makeText(
                            this,
                            "O backup automático falhou. Confira a pasta " +
                                "em Configurações → Backup automático.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }.start()
    }

    private fun readDocumentBytes(uri: Uri): ByteArray? = try {
        contentResolver.openInputStream(uri)?.use { it.readBytes() }
    } catch (ignored: Exception) {
        null
    }

    /** Documento relido confere byte a byte e parseia como backup. */
    private fun documentMatches(uri: Uri, bytes: ByteArray): Boolean {
        val reread = readDocumentBytes(uri) ?: return false
        return reread.contentEquals(bytes) &&
            Backup.parseJson(reread.toString(Charsets.UTF_8)) != null
    }

    private fun deleteTreeDocument(uri: Uri) {
        try {
            DocumentsContract.deleteDocument(contentResolver, uri)
        } catch (ignored: Exception) {
        }
    }

    /**
     * Escreve o backup rotativo na árvore SAF: o atual vira
     * "anterior" e o novo entra como atual.
     *
     * 2.16.2 (nunca perder backup por falha transitória): o
     * backup novo é gravado primeiro num temporário da pasta,
     * relido e parseado; só então o atual (se parseável) é
     * copiado para "anterior" com conferência — se não der
     * para preservar o anterior, aborta SEM truncar o atual.
     * A escrita final no atual também é conferida relendo; se
     * falhar, tenta restaurar o conteúdo antigo e, se nem isso
     * der, o temporário válido fica na pasta como reserva
     * (a restauração tenta ele por último).
     */
    private fun writeAutoBackup(treeUri: Uri): Boolean {
        val json = Backup.buildJson(currentBackupData())
            .toByteArray(Charsets.UTF_8)
        if (Backup.parseJson(json.toString(Charsets.UTF_8)) == null) {
            return false
        }
        var children = listTreeChildren(treeUri) ?: return false
        // Temporário de uma rotação interrompida sai antes.
        children.filter { it.second == AUTO_BACKUP_TEMP_NAME }
            .forEach { deleteTreeDocument(it.first) }
        children = listTreeChildren(treeUri) ?: return false
        // 2.0.0: se só existe o arquivo da época Sol Player, ele é o
        // "atual" a rotacionar; o novo entra com o nome Guren Player.
        val current = AutoBackupPolicy.CURRENT_CANDIDATES
            .firstNotNullOfOrNull { name ->
                children.filter { it.second == name }
                    .takeIf { it.isNotEmpty() }
            } ?: emptyList()
        val previous = children.filter {
            it.second == AutoBackupPolicy.PREVIOUS_FILE_NAME
        }
        val currentUri = current.firstOrNull()?.first
        val oldBytes = if (currentUri != null) {
            readDocumentBytes(currentUri)
        } else {
            null
        }
        if (currentUri != null && oldBytes == null) {
            // Atual ilegível agora: não trunca nada, tenta depois.
            return false
        }
        val oldParseable = oldBytes != null && oldBytes.isNotEmpty() &&
            Backup.parseJson(oldBytes.toString(Charsets.UTF_8)) != null
        // 1) Novo backup no temporário, conferido relendo.
        val tempUri = createTreeDocument(treeUri, AUTO_BACKUP_TEMP_NAME)
            ?: return false
        if (!writeDocumentBytes(tempUri, json) ||
            !documentMatches(tempUri, json)
        ) {
            deleteTreeDocument(tempUri)
            return false
        }
        // 2) Preserva o atual como "anterior" (só se ele for um
        // backup válido; atual corrompido não pode sobrescrever
        // o anterior bom). Falha aqui aborta sem truncar o atual.
        var writtenPreviousUri: Uri? = previous.firstOrNull()?.first
        var rotated = false
        if (oldParseable && oldBytes != null) {
            val previousUri = previous.firstOrNull()?.first
                ?: createTreeDocument(
                    treeUri, AutoBackupPolicy.PREVIOUS_FILE_NAME
                )
            val previousOldBytes =
                previousUri?.let { readDocumentBytes(it) }
            if (previousUri == null ||
                !writeDocumentBytes(previousUri, oldBytes) ||
                !documentMatches(previousUri, oldBytes)
            ) {
                // Tenta devolver o "anterior" como estava.
                if (previousUri != null && previousOldBytes != null &&
                    previousOldBytes.isNotEmpty()
                ) {
                    writeDocumentBytes(previousUri, previousOldBytes)
                }
                deleteTreeDocument(tempUri)
                return false
            }
            writtenPreviousUri = previousUri
            rotated = true
        }
        // 3) Novo entra como atual, conferido relendo.
        val reusableUri = current.firstOrNull {
            it.second == AutoBackupPolicy.CURRENT_FILE_NAME
        }?.first
        val targetUri = reusableUri
            ?: createTreeDocument(treeUri, AutoBackupPolicy.CURRENT_FILE_NAME)
        if (targetUri == null) {
            deleteTreeDocument(tempUri)
            return false
        }
        if (!writeDocumentBytes(targetUri, json) ||
            !documentMatches(targetUri, json)
        ) {
            if (reusableUri != null && oldBytes != null &&
                oldBytes.isNotEmpty()
            ) {
                // Devolve o atual antigo; se nem isso conferir,
                // o temporário válido fica como reserva.
                if (writeDocumentBytes(targetUri, oldBytes) &&
                    documentMatches(targetUri, oldBytes)
                ) {
                    deleteTreeDocument(tempUri)
                }
            } else {
                // Documento novo que não conferiu não pode
                // sombrear o atual antigo (nome legado intacto).
                deleteTreeDocument(targetUri)
                deleteTreeDocument(tempUri)
            }
            return false
        }
        deleteTreeDocument(tempUri)
        // Limpa duplicados homônimos (provedores SAF às vezes criam
        // " (1)") e nomes antigos já substituídos. Sem rotação,
        // os "anterior" antigos ficam: podem ser o único reserva.
        val keep = HashSet<String>()
        keep.add(targetUri.toString())
        writtenPreviousUri?.let { keep.add(it.toString()) }
        if (!rotated) {
            val previousNames = setOf(
                AutoBackupPolicy.PREVIOUS_FILE_NAME,
                AutoBackupPolicy.MULTI_PREVIOUS_FILE_NAME,
                AutoBackupPolicy.LEGACY_PREVIOUS_FILE_NAME
            )
            children.filter { it.second in previousNames }
                .forEach { keep.add(it.first.toString()) }
        }
        for ((uri, name) in listTreeChildren(treeUri).orEmpty()) {
            if (AutoBackupPolicy.isBackupFileName(name) &&
                uri.toString() !in keep
            ) {
                deleteTreeDocument(uri)
            }
        }
        return true
    }

    /**
     * Filhos da árvore SAF; null = provedor não respondeu
     * (cursor nulo), que NÃO é pasta vazia (2.16.2).
     */
    private fun listTreeChildren(
        treeUri: Uri
    ): List<Pair<Uri, String>>? {
        val result = ArrayList<Pair<Uri, String>>()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri, DocumentsContract.getTreeDocumentId(treeUri)
        )
        val cursor = contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null, null, null
        ) ?: return null
        cursor.use { cursor ->
            val idCol = cursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID
            )
            val nameCol = cursor.getColumnIndex(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            while (cursor.moveToNext()) {
                if (idCol < 0 || nameCol < 0) break
                val docId = cursor.getString(idCol) ?: continue
                val name = cursor.getString(nameCol) ?: continue
                result.add(
                    DocumentsContract.buildDocumentUriUsingTree(
                        treeUri, docId
                    ) to name
                )
            }
        }
        return result
    }

    private fun createTreeDocument(treeUri: Uri, name: String): Uri? =
        try {
            DocumentsContract.createDocument(
                contentResolver,
                DocumentsContract.buildDocumentUriUsingTree(
                    treeUri, DocumentsContract.getTreeDocumentId(treeUri)
                ),
                "application/json",
                name
            )
        } catch (ignored: Exception) {
            null
        }

    private fun writeDocumentBytes(uri: Uri, bytes: ByteArray): Boolean =
        try {
            // "wt" trunca antes de escrever: nunca sobra resto do antigo.
            contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(bytes)
                out.flush()
            } != null
        } catch (ignored: Exception) {
            false
        }

    private fun restoreAutoBackup() {
        val store = AutoBackupStore(this)
        val treeUriText = store.treeUri
        if (treeUriText == null) {
            Toast.makeText(
                this, "Nenhuma pasta de backup escolhida ainda.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        Thread {
            val result = try {
                val treeUri = Uri.parse(treeUriText)
                val children = listTreeChildren(treeUri)
                    ?: throw IllegalStateException("pasta ilegível")
                // 2.16.2: tenta atual -> anterior -> nomes antigos
                // (e o temporário de rotação interrompida) até
                // achar um que leia e parseie; arquivo atual
                // corrompido/ilegível não esconde o reserva bom.
                val names = AutoBackupPolicy.RESTORE_FILE_NAMES +
                    AUTO_BACKUP_TEMP_NAME
                var backup: Backup.Data? = null
                for (name in names) {
                    if (backup != null) break
                    for ((uri, childName) in children) {
                        if (childName != name) continue
                        val text = readDocumentBytes(uri)
                            ?.toString(Charsets.UTF_8) ?: continue
                        backup = Backup.parseJson(text)
                        if (backup != null) break
                    }
                }
                val found = backup
                    ?: throw IllegalStateException("sem backup válido")
                applyBackupData(found)
            } catch (ignored: Throwable) {
                "Não achei um backup válido na pasta escolhida."
            }
            runOnUiThread {
                Toast.makeText(this, result, Toast.LENGTH_LONG).show()
                refreshList()
            }
        }.start()
    }

    /**
     * Settings do backup completado com o atual nos campos que
     * o JSON não trazia (2.16.2). Sem registro de presença
     * (origem não é parse), devolve como veio.
     */
    private fun mergedSettings(
        imported: Backup.Settings
    ): Backup.Settings {
        if (imported.presentFields.isEmpty()) return imported
        val current = try {
            currentSettings(this)
        } catch (ignored: Throwable) {
            return imported
        }
        val present = imported.presentFields
        fun str(field: String, value: String, fallback: String): String =
            if (field in present && value.isNotBlank()) value else fallback
        return imported.copy(
            themeId = str("themeId", imported.themeId, current.themeId),
            backgroundId = str(
                "backgroundId", imported.backgroundId, current.backgroundId
            ),
            crossfadeSeconds = if ("crossfadeSeconds" in present) {
                imported.crossfadeSeconds
            } else {
                current.crossfadeSeconds
            },
            normalizeVolume = if ("normalizeVolume" in present) {
                imported.normalizeVolume
            } else {
                current.normalizeVolume
            },
            skipSilence = if ("skipSilence" in present) {
                imported.skipSilence
            } else {
                current.skipSilence
            },
            wifiOnly = if ("wifiOnly" in present) {
                imported.wifiOnly
            } else {
                current.wifiOnly
            },
            accentCustom = if ("accentCustom" in present) {
                imported.accentCustom
            } else {
                current.accentCustom
            },
            colorMode = str(
                "colorMode", imported.colorMode, current.colorMode
            ),
            cardStyle = str(
                "cardStyle", imported.cardStyle, current.cardStyle
            ),
            coverShape = str(
                "coverShape", imported.coverShape, current.coverShape
            ),
            coverFill = str(
                "coverFill", imported.coverFill, current.coverFill
            ),
            density = str("density", imported.density, current.density),
            fontSize = str(
                "fontSize", imported.fontSize, current.fontSize
            ),
            playerStyle = str(
                "playerStyle", imported.playerStyle, current.playerStyle
            ),
            libraryLayout = str(
                "libraryLayout", imported.libraryLayout,
                current.libraryLayout
            ),
            animations = if ("animations" in present) {
                imported.animations
            } else {
                current.animations
            },
            outlines = if ("outlines" in present) {
                imported.outlines
            } else {
                current.outlines
            },
            wallpaperId = if ("wallpaperId" in present) {
                imported.wallpaperId
            } else {
                current.wallpaperId
            },
            wallpaperOpacity = if ("wallpaperOpacity" in present) {
                imported.wallpaperOpacity
            } else {
                current.wallpaperOpacity
            },
            wallpaperSpotlight = if ("wallpaperSpotlight" in present) {
                imported.wallpaperSpotlight
            } else {
                current.wallpaperSpotlight
            },
            beatVisualizer = if ("beatVisualizer" in present) {
                imported.beatVisualizer
            } else {
                current.beatVisualizer
            },
            beatStyle = if ("beatStyle" in present) {
                imported.beatStyle
            } else {
                current.beatStyle
            },
            audioQuality = str(
                "audioQuality", imported.audioQuality,
                current.audioQuality
            ),
            videoQuality = if ("videoQuality" in present) {
                imported.videoQuality
            } else {
                current.videoQuality
            },
            lyricsAutoSearch = if ("lyricsAutoSearch" in present) {
                imported.lyricsAutoSearch
            } else {
                current.lyricsAutoSearch
            },
            downloadTheme = str(
                "downloadTheme", imported.downloadTheme,
                current.downloadTheme
            ),
            // Sem download_appearance mas com download_theme, o
            // applySettings converte o atalho; completar com o
            // atual aqui esconderia o tema importado.
            downloadAppearance = when {
                "downloadAppearance" in present ->
                    imported.downloadAppearance
                imported.downloadTheme.isNotBlank() &&
                    "downloadTheme" in present -> null
                else -> current.downloadAppearance
            }
        )
    }

    /** Mescla um backup no aparelho (importar/restaurar), sem apagar nada. */
    private fun applyBackupData(backup: Backup.Data): String {
        val mergedChannels = Backup.mergeChannels(
            DownloadStore(this).loadChannels(), backup.channels
        )
        DownloadStore(this).saveChannels(mergedChannels)
        // 60: encaixa por ID e, se não achar (outro celular), por
        // nome/artista/duração. O que não encaixar fica pendente e
        // entra sozinho quando a música aparecer neste aparelho.
        val library = allSongs.ifEmpty {
            try {
                MusicRepository.loadSongs(this)
            } catch (ignored: Throwable) {
                emptyList()
            }
        }
        var matchedCount = 0
        var pendingCount = 0
        val pendingPlaylists = PortablePendingStore.loadPlaylists(this)
            .toMutableMap()
        val playlistNames = backup.playlists.keys + backup.playlistRefs.keys
        for (name in playlistNames) {
            PlaylistStore.create(this, name)
            val refs = backup.playlistRefs[name]
                ?: (backup.playlists[name] ?: emptyList()).map {
                    Backup.SongRef(id = it)
                }
            val result = PortableBackupOps.match(refs, library)
            matchedCount += result.matchedIds.size
            pendingCount += result.unmatched.size
            result.matchedIds.forEach { PlaylistStore.addSong(this, name, it) }
            if (result.unmatched.isNotEmpty()) {
                pendingPlaylists[name] = PortablePendingStore.mergeRefs(
                    pendingPlaylists[name] ?: emptyList(), result.unmatched
                )
            }
        }
        val favoriteRefs = backup.favoriteRefs.ifEmpty {
            backup.favoriteIds.map { Backup.SongRef(id = it) }
        }
        val favResult = PortableBackupOps.match(favoriteRefs, library)
        matchedCount += favResult.matchedIds.size
        pendingCount += favResult.unmatched.size
        val favs = FavoritesStore.ids(this) + favResult.matchedIds
        FavoritesStore.setAll(this, favs)
        PortablePendingStore.save(
            this, pendingPlaylists,
            PortablePendingStore.mergeRefs(
                PortablePendingStore.loadFavorites(this),
                favResult.unmatched
            )
        )
        // 1.11.0: mescla regras/coleções/playlists inteligentes sem
        // apagar o que já existe neste aparelho (o local ganha em
        // caso de mesmo id/nome; coleção une palavras e músicas).
        if (backup.channelRules.isNotEmpty()) {
            val store = ChannelRulesStore(this)
            val merged = store.all().toMutableList()
            val knownIds = merged.map { it.channelId }.toSet()
            merged.addAll(
                backup.channelRules.filter { it.channelId !in knownIds }
            )
            store.saveAll(merged)
        }
        if (backup.smartPlaylists.isNotEmpty()) {
            val store = SmartPlaylistStore(this)
            val merged = store.load().toMutableList()
            val knownIds = merged.map { it.id }.toSet()
            merged.addAll(
                backup.smartPlaylists.filter { it.id !in knownIds }
            )
            store.save(merged)
        }
        if (backup.collections.isNotEmpty()) {
            val store = CollectionStore(this)
            val merged = store.load().toMutableList()
            for (imported in backup.collections) {
                val index = merged.indexOfFirst {
                    it.name.equals(imported.name, ignoreCase = true)
                }
                if (index < 0) {
                    merged.add(imported)
                } else {
                    val local = merged[index]
                    val keywords = (local.keywords.split(",") +
                        imported.keywords.split(","))
                        .map { it.trim() }.filter { it.isNotBlank() }
                        .distinctBy { normalizeForMatch(it) }
                    merged[index] = local.copy(
                        keywords = keywords.joinToString(", "),
                        manualIds = (local.manualIds +
                            imported.manualIds).distinct(),
                        removedIds = (local.removedIds +
                            imported.removedIds).distinct()
                    )
                }
            }
            store.save(merged)
        }
        // 2.12.0: fotos de fundo do backup entram antes de
        // aplicar visual/temas, para a foto já existir no disco.
        backup.wallpaperImages.forEach { (id, base64) ->
            WallpaperStore.restoreBase64(this, id, base64)
        }
        // 2.1.0: temas personalizados mesclam sem apagar os locais.
        if (backup.savedThemes.isNotEmpty()) {
            AppThemeStore.saveThemes(
                this,
                AppThemes.merge(
                    AppThemeStore.savedThemes(this), backup.savedThemes
                )
            )
        }
        // Backup antigo (v1) não tem ajustes: não mexe nos atuais.
        // 2.16.2: settings parcial completa os campos ausentes
        // com os valores atuais — importar não reseta a
        // personalização que o backup nem mencionava.
        backup.settings?.let { settings ->
            applySettings(this, mergedSettings(settings))
            PlayerManager.init(this)
            SolWidgetProvider.updateAll(this)
        }
        val portableNote = when {
            matchedCount == 0 && pendingCount == 0 -> ""
            pendingCount == 0 ->
                " $matchedCount músicas encaixaram nas playlists/favoritas."
            else ->
                " $matchedCount músicas encaixaram; $pendingCount ainda " +
                    "não estão neste celular e entram sozinhas quando " +
                    "você baixar."
        }
        return "Backup restaurado: ${backup.channels.size} canais, " +
            "${playlistNames.size} playlists, " +
            "${backup.favoriteIds.size} favoritas, " +
            "${backup.collections.size} coleções, " +
            "${backup.smartPlaylists.size} regras, " +
            "${backup.savedThemes.size} temas ☀️" + portableNote
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // 2.12.0: foto de fundo escolhida na Personalização.
        if (WallpaperPicker.handleResult(requestCode, resultCode, data)) {
            return
        }
        if (requestCode == REQUEST_EDIT_CONSENT) {
            val request = pendingEdit
            if (request == null) return
            if (resultCode == RESULT_OK) {
                performEdit(request)
            } else {
                pendingEdit = null
                if (cleanupFixQueue.isNotEmpty() || cleanupFixDone > 0) {
                    cleanupFixQueue.clear()
                    cleanupFixDone = 0
                    cleanupFixFailed = 0
                    Toast.makeText(
                        this,
                        "Faxina interrompida. O restante continua como estava.",
                        Toast.LENGTH_LONG
                    ).show()
                    if (audioPermissionGranted) loadSongs()
                } else {
                    Toast.makeText(
                        this, "Edição cancelada. A música continua como estava.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            return
        }
        if (requestCode == REQUEST_PICK_COVER) {
            val song = editDraftSong ?: return
            val picked = data?.data
            if (resultCode != RESULT_OK || picked == null) {
                showEditSongDialog(
                    song, editDraftTitle, editDraftArtist, editDraftAlbum,
                    editDraftCover
                )
                return
            }
            Thread {
                val bitmap = try {
                    contentResolver.openInputStream(picked)?.use { input ->
                        BitmapFactory.decodeStream(input)
                    }?.let { SongEditor.squareCrop(it) }
                } catch (ignored: Exception) { null }
                runOnUiThread {
                    if (bitmap == null) {
                        Toast.makeText(
                            this, "Não consegui ler essa imagem",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    showEditSongDialog(
                        song, editDraftTitle, editDraftArtist, editDraftAlbum,
                        bitmap ?: editDraftCover
                    )
                }
            }.start()
            return
        }
        if (requestCode == REQUEST_EXPORT_ZIP) {
            val group = pendingZipPlaylist
            pendingZipPlaylist = null
            val destination = data?.data
            if (resultCode == RESULT_OK && group != null && destination != null) {
                writePlaylistZip(group, destination)
            }
            return
        }
        if (requestCode == REQUEST_STORAGE_DELETE) {
            val entries = pendingStorageEntries
            val already = pendingStorageDeleted
            val callback = pendingStorageCallback
            pendingStorageEntries = emptyList()
            pendingStorageDeleted = emptyList()
            pendingStorageCallback = null
            if (callback != null && entries.isNotEmpty()) {
                if (resultCode == RESULT_OK) {
                    performDeleteEntries(
                        entries, afterConsent = true,
                        callback = callback, alreadyDeleted = already
                    )
                } else {
                    Toast.makeText(
                        this,
                        "Exclusão cancelada. Os arquivos continuam " +
                            "no celular.",
                        Toast.LENGTH_SHORT
                    ).show()
                    callback(already, entries)
                }
            }
            return
        }
        if (requestCode == REQUEST_DELETE_CONSENT) {
            val song = pendingDeleteSong
            val batch = pendingDeleteSongs
            val wasBatch = batchDeleteAfterConsent
            pendingDeleteSong = null
            pendingDeleteSongs = emptyList()
            batchDeleteAfterConsent = false
            if (song == null && batch.isEmpty()) return
            if (resultCode == RESULT_OK) {
                // Android 11+ o sistema já apagou; Android 10 libera e
                // a gente repete o delete. Os dois caminhos cobrem isso.
                if (wasBatch && batch.isNotEmpty()) {
                    performDeleteBatch(batch, afterConsent = true)
                } else if (song != null) {
                    performDelete(song, afterConsent = true)
                }
            } else {
                Toast.makeText(
                    this,
                    "Exclusão cancelada. A música continua no celular.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            return
        }
        if (requestCode == REQUEST_AUTO_BACKUP_FOLDER) {
            val treeUri = data?.data
            if (resultCode == RESULT_OK && treeUri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (ignored: Exception) {
                }
                val store = AutoBackupStore(this)
                store.treeUri = treeUri.toString()
                store.enabled = true
                Toast.makeText(
                    this, "Pasta do backup guardada ☀️",
                    Toast.LENGTH_SHORT
                ).show()
                runAutoBackup(manual = true)
            }
            return
        }
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQUEST_EXPORT_BACKUP -> Thread {
                val ok = try {
                    val backup = currentBackupData()
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(Backup.buildJson(backup).toByteArray(Charsets.UTF_8))
                    } != null
                } catch (ignored: Exception) { false }
                runOnUiThread {
                    Toast.makeText(
                        this,
                        if (ok) "Backup exportado ☀️" else "Não consegui exportar o backup",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }.start()
            REQUEST_IMPORT_BACKUP -> Thread {
                val result = try {
                    val text = contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: throw IllegalStateException("vazio")
                    val backup = Backup.parseJson(text)
                        ?: throw IllegalStateException("inválido")
                    applyBackupData(backup)
                } catch (ignored: Exception) {
                    "Arquivo de backup inválido"
                }
                runOnUiThread {
                    Toast.makeText(this, result, Toast.LENGTH_LONG).show()
                    refreshList()
                }
            }.start()
        }
    }

    // ---------- 56/58) Regra e coleção na aba Playlists ----------
    /**
     * Linha criada por código logo abaixo de "Nova playlist":
     * botões Regra/Coleção + explicação curta da diferença.
     */
    private fun addPlaylistsExtraRow() {
        val parent = newPlaylistButton.parent as? LinearLayout ?: return
        // 2.9.1: uma fileira só — Nova regra, ?, Nova coleção, ?
        // (antes eram duas fileiras: botões + "O que é regra" +
        // "O que é coleção", ocupando o dobro do espaço).
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@MainActivity, 8) }
        }
        container.addView(
            SolTheme.secondaryButton(this, "＋ Nova regra") {
                showSmartRuleEditor(
                    SmartRule(
                        id = "regra_${System.currentTimeMillis()}",
                        name = ""
                    ),
                    isNew = true
                )
            },
            LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        container.addView(
            SolTheme.secondaryButton(this, "＋ Nova coleção") {
                showCollectionEditor(SongCollection(name = ""), isNew = true)
            },
            LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        // Um "?" só (explica regra x coleção): dois apertavam os
        // botões e cortavam o texto com fonte grande.
        container.addView(HelpUi.button(this, "playlists_inteligentes"))
        val index = parent.indexOfChild(newPlaylistButton)
        parent.addView(container, index + 1)
        playlistsExtra = container
    }

    /** Recalcula um grupo aberto de regra/coleção (56/58). */
    private fun refreshedGroup(group: GroupItem): GroupItem? {
        return when (group.kind) {
            "smart" -> {
                val rule = (SmartPlaylistOps.presets() +
                    SmartPlaylistStore(this).load())
                    .firstOrNull { it.id == group.kindId } ?: return null
                val songs = SmartPlaylistOps.evaluate(
                    allSongs, rule,
                    PlayCountStore.counts(this), FavoritesStore.ids(this)
                )
                group.copy(
                    name = rule.name, count = songs.size, songs = songs
                )
            }
            "collection" -> {
                val collection = CollectionStore(this).load()
                    .firstOrNull {
                        it.name.equals(group.kindId, ignoreCase = true)
                    } ?: return null
                val songs = CollectionOps.songsFor(allSongs, collection)
                group.copy(
                    name = collection.name,
                    count = songs.size, songs = songs,
                    kindId = collection.name
                )
            }
            // 2.14.0: artista/álbum/pasta/manual/automática também
            // recalculam — baixar música nova com o grupo aberto
            // não pode escondê-la até reabrir.
            "artist" -> LibraryOps.groupArtists(allSongs)
                .firstOrNull {
                    LibraryOps.nameKey(it.name) ==
                        LibraryOps.nameKey(group.name)
                }?.copy(kind = "artist")
            "album" -> LibraryOps.groupByName(
                allSongs, "Álbum desconhecido"
            ) { it.album }.firstOrNull {
                LibraryOps.nameKey(it.name) ==
                    LibraryOps.nameKey(group.name)
            }?.copy(kind = "album")
            "folder" -> LibraryOps.groupByName(
                allSongs, "Músicas"
            ) { it.folderName }.firstOrNull {
                LibraryOps.nameKey(it.name) ==
                    LibraryOps.nameKey(group.name)
            }?.copy(kind = "folder")
            "manual" -> {
                if (group.name !in PlaylistStore.listNames(this)) {
                    null
                } else {
                    val songs = PlaylistStore.getSongs(
                        this, group.name, allSongs
                    )
                    group.copy(count = songs.size, songs = songs)
                }
            }
            "auto" -> AutoPlaylists.build(
                songs = allSongs,
                playCounts = PlayCountStore.counts(this),
                channels = try {
                    DownloadStore(this).loadChannels()
                } catch (ignored: Throwable) {
                    emptyList()
                }
            ).firstOrNull { it.name == group.name }?.let { auto ->
                group.copy(count = auto.songs.size, songs = auto.songs)
            }
            else -> null
        }
    }

    private fun labeledInput(
        container: LinearLayout,
        label: String,
        hint: String,
        value: String,
        numeric: Boolean = false,
        signed: Boolean = false
    ): EditText {
        container.addView(SolTheme.caption(this, label, 12.5f).apply {
            setPadding(0, SolTheme.dp(this@MainActivity, 12), 0,
                SolTheme.dp(this@MainActivity, 4))
        })
        val input = SolTheme.input(this, hint).apply {
            setText(value)
            if (numeric) {
                inputType = InputType.TYPE_CLASS_NUMBER or
                    (if (signed) InputType.TYPE_NUMBER_FLAG_SIGNED else 0)
            }
        }
        container.addView(input)
        return input
    }

    /** Criar/editar regra inteligente (56). */
    private fun showSmartRuleEditor(rule: SmartRule, isNew: Boolean) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                SolTheme.dp(this@MainActivity, 20),
                SolTheme.dp(this@MainActivity, 4),
                SolTheme.dp(this@MainActivity, 20), 0
            )
        }
        HelpUi.headerRow(this, container, "playlists_inteligentes")
        container.addView(SolTheme.caption(
            this, "Campo vazio = qualquer valor.", 13f
        ).apply { setLineSpacing(0f, 1.35f) })
        val nameInput = labeledInput(
            container, "Nome da regra", "Ex.: Só do UNIONZ que nunca ouvi",
            rule.name
        )
        val channelInput = labeledInput(
            container, "Canal/artista/pasta contém",
            "Ex.: UNIONZ GEEK", rule.channelOrArtist
        )
        val favoritesCheck = CheckBox(this).apply {
            text = "Só favoritas"
            isChecked = rule.favoritesOnly
            setTextColor(SolTheme.textPrimary)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@MainActivity, 12) }
        }
        container.addView(favoritesCheck)
        val minPlaysInput = labeledInput(
            container, "Ouvidas no mínimo (vazio = qualquer; 0 = nunca)",
            "Ex.: 3",
            if (rule.minPlays >= 0) rule.minPlays.toString() else "",
            numeric = true
        )
        val maxPlaysInput = labeledInput(
            container, "Ouvidas no máximo (vazio = qualquer; 0 = nunca ouvi)",
            "Ex.: 0",
            if (rule.maxPlays >= 0) rule.maxPlays.toString() else "",
            numeric = true
        )
        val lastDaysInput = labeledInput(
            container, "Baixadas nos últimos N dias (vazio = qualquer)",
            "Ex.: 7",
            if (rule.lastDays > 0) rule.lastDays.toString() else "",
            numeric = true
        )
        val maxDurationInput = labeledInput(
            container, "Duração máxima em minutos (vazio = qualquer)",
            "Ex.: 5",
            if (rule.maxDurationMinutes > 0) {
                rule.maxDurationMinutes.toString()
            } else "",
            numeric = true
        )
        val scroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle(if (isNew) "Nova regra inteligente" else "Editar regra")
            .setView(scroll)
            .setPositiveButton("Salvar") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(
                        this, "Dê um nome para a regra.",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setPositiveButton
                }
                fun numberOr(input: EditText, fallback: Int): Int =
                    input.text.toString().trim().toIntOrNull() ?: fallback
                val saved = rule.copy(
                    name = name,
                    channelOrArtist = channelInput.text.toString().trim(),
                    favoritesOnly = favoritesCheck.isChecked,
                    minPlays = numberOr(minPlaysInput, -1).coerceAtLeast(-1),
                    maxPlays = numberOr(maxPlaysInput, -1).coerceAtLeast(-1),
                    lastDays = numberOr(lastDaysInput, 0).coerceAtLeast(0),
                    maxDurationMinutes = numberOr(maxDurationInput, 0)
                        .coerceAtLeast(0)
                )
                SmartPlaylistStore(this).upsert(saved)
                Toast.makeText(
                    this, "Regra \"$name\" salva ☀️", Toast.LENGTH_SHORT
                ).show()
                refreshList()
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    private fun confirmDeleteSmartRule(group: GroupItem) {
        AlertDialog.Builder(this)
            .setTitle("Excluir a regra \"${group.name}\"?")
            .setMessage(
                "Só a regra some. Nenhuma música é apagada do celular."
            )
            .setPositiveButton("Excluir regra") { _, _ ->
                SmartPlaylistStore(this).delete(group.kindId)
                if (openGroup?.kindId == group.kindId) openGroup = null
                Toast.makeText(this, "Regra excluída", Toast.LENGTH_SHORT)
                    .show()
                refreshList()
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    /** Criar/editar coleção: nome + palavras-chave (58). */
    private fun showCollectionEditor(
        collection: SongCollection,
        isNew: Boolean
    ) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                SolTheme.dp(this@MainActivity, 20),
                SolTheme.dp(this@MainActivity, 4),
                SolTheme.dp(this@MainActivity, 20), 0
            )
        }
        HelpUi.headerRow(this, container, "colecoes")
        val nameInput = labeledInput(
            container, "Nome da coleção", "Ex.: Rap geek", collection.name
        )
        val keywordsInput = labeledInput(
            container, "Palavras-chave (separadas por vírgula)",
            "Ex.: naruto, dragon ball, anime", collection.keywords
        )
        val scroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle(if (isNew) "Nova coleção" else "Editar coleção")
            .setView(scroll)
            .setPositiveButton("Salvar") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(
                        this, "Dê um nome para a coleção.",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setPositiveButton
                }
                val store = CollectionStore(this)
                val duplicate = store.load().any {
                    it.name.equals(name, ignoreCase = true) &&
                        !it.name.equals(collection.name, ignoreCase = true)
                }
                if (duplicate) {
                    Toast.makeText(
                        this, "Já existe uma coleção com esse nome",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setPositiveButton
                }
                if (!isNew &&
                    !name.equals(collection.name, ignoreCase = true)
                ) {
                    store.rename(collection.name, name)
                }
                store.upsert(
                    collection.copy(
                        name = name,
                        keywords = keywordsInput.text.toString().trim()
                    )
                )
                Toast.makeText(
                    this, "Coleção \"$name\" salva ☀️", Toast.LENGTH_SHORT
                ).show()
                refreshList()
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    private fun confirmDeleteCollection(group: GroupItem) {
        AlertDialog.Builder(this)
            .setTitle("Excluir a coleção \"${group.name}\"?")
            .setMessage(
                "Só a coleção some. As músicas continuam no celular " +
                    "e na biblioteca."
            )
            .setPositiveButton("Excluir coleção") { _, _ ->
                CollectionStore(this).delete(group.kindId)
                if (openGroup?.kind == "collection" &&
                    openGroup?.kindId.equals(group.kindId, ignoreCase = true)
                ) {
                    openGroup = null
                }
                Toast.makeText(this, "Coleção excluída", Toast.LENGTH_SHORT)
                    .show()
                refreshList()
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }

    /** Segurar música -> Adicionar à coleção (58). */
    private fun showAddToCollectionDialog(song: Song) {
        val store = CollectionStore(this)
        val collections = store.load()
        val items = collections.map { it.name } + "＋ Nova coleção..."
        HelpUi.choiceDialog(
            this, "Adicionar à coleção", null, items, -1
        ) { which ->
                if (which == collections.size) {
                    // Criar com nome+palavras e já adicionar esta música.
                    val container = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(
                            SolTheme.dp(this@MainActivity, 20),
                            SolTheme.dp(this@MainActivity, 4),
                            SolTheme.dp(this@MainActivity, 20), 0
                        )
                    }
                    val nameInput = labeledInput(
                        container, "Nome da coleção", "Ex.: Rap geek", ""
                    )
                    val keywordsInput = labeledInput(
                        container,
                        "Palavras-chave (separadas por vírgula, opcional)",
                        "Ex.: naruto, anime", ""
                    )
                    LarkSheet.form(
                        this, "Nova coleção", null,
                        ScrollView(this).apply { addView(container) },
                        "Criar e adicionar"
                    ) {
                            val name = nameInput.text.toString().trim()
                            if (name.isEmpty()) return@form
                            val existing = store.load().firstOrNull {
                                it.name.equals(name, ignoreCase = true)
                            }
                            val base = existing ?: SongCollection(
                                name = name,
                                keywords = keywordsInput.text.toString()
                                    .trim()
                            )
                            store.upsert(
                                CollectionOps.addManual(base, song.id)
                            )
                            Toast.makeText(
                                this, "Adicionada a \"$name\"",
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshList()
                    }
                } else {
                    val collection = collections[which]
                    store.upsert(CollectionOps.addManual(collection, song.id))
                    Toast.makeText(
                        this, "Adicionada a \"${collection.name}\"",
                        Toast.LENGTH_SHORT
                    ).show()
                    refreshList()
                }
        }
    }

    // ---------- Qualidade nas Configurações (47) ----------
    private fun showAudioQualityDialog(onDone: () -> Unit = {}) {
        val options = DownloadQuality.AUDIO_OPTIONS
        val labels = DownloadQuality.AUDIO_LABELS
        val checked = options.indexOf(SolSettings.audioQuality(this))
            .coerceAtLeast(0)
        HelpUi.choiceDialog(
            this, "Qualidade do áudio", "qualidade_audio", labels, checked
        ) { which ->
            SolSettings.setAudioQuality(this, options[which])
            Toast.makeText(
                this, "Áudio: ${labels[which]}", Toast.LENGTH_SHORT
            ).show()
            onDone()
        }
    }

    private fun showVideoQualityDialog(onDone: () -> Unit = {}) {
        val options = DownloadQuality.VIDEO_OPTIONS
        val labels = DownloadQuality.VIDEO_LABELS
        val checked = options.indexOf(SolSettings.videoQuality(this))
            .coerceAtLeast(0)
        HelpUi.choiceDialog(
            this, "Qualidade do vídeo", "qualidade_video", labels, checked
        ) { which ->
            SolSettings.setVideoQuality(this, options[which])
            Toast.makeText(
                this, "Vídeo: ${labels[which]}", Toast.LENGTH_SHORT
            ).show()
            onDone()
        }
    }

    // ---------- 57) Armazenamento ----------
    /**
     * Inventário áudio (biblioteca) + vídeo visível ao app.
     * Sem permissão de vídeo, o Android mostra os vídeos criados
     * pelo próprio Sol Player — que são os downloads dele.
     */
    private fun queryStorageEntries(): List<StorageEntry> {
        val result = ArrayList<StorageEntry>()
        for (isAudio in listOf(true, false)) {
            try {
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
                val selection = if (isAudio) {
                    MediaStore.Audio.Media.IS_MUSIC + " != 0"
                } else {
                    null
                }
                contentResolver.query(
                    collection, projection, selection, null, null
                )?.use { cursor ->
                    val idIndex = cursor.getColumnIndex(
                        MediaStore.MediaColumns._ID
                    )
                    val nameIndex = cursor.getColumnIndex(
                        MediaStore.MediaColumns.DISPLAY_NAME
                    )
                    val titleIndex = cursor.getColumnIndex(
                        MediaStore.MediaColumns.TITLE
                    )
                    val sizeIndex = cursor.getColumnIndex(
                        MediaStore.MediaColumns.SIZE
                    )
                    val pathIndex = cursor.getColumnIndex(pathColumn)
                    while (cursor.moveToNext()) {
                        val name = if (nameIndex >= 0) {
                            cursor.getString(nameIndex)
                        } else null
                        if (name.isNullOrBlank()) continue
                        val rawPath = if (pathIndex >= 0) {
                            cursor.getString(pathIndex) ?: ""
                        } else ""
                        val relativePath =
                            if (Build.VERSION.SDK_INT >= 29) {
                                rawPath
                            } else {
                                val parts = rawPath.replace('\\', '/')
                                    .split('/')
                                    .filter { it.isNotBlank() }
                                val rootIndex = parts.indexOfLast {
                                    it.equals("Music", true) ||
                                        it.equals("Movies", true)
                                }
                                if (rootIndex >= 0 &&
                                    rootIndex < parts.size - 1
                                ) {
                                    parts.subList(
                                        rootIndex, parts.size - 1
                                    ).joinToString("/")
                                } else {
                                    parts.dropLast(1).takeLast(2)
                                        .joinToString("/")
                                }
                            }
                        val id = if (idIndex >= 0) {
                            cursor.getLong(idIndex)
                        } else 0L
                        result.add(
                            StorageEntry(
                                displayName = name,
                                relativePath = relativePath,
                                isAudio = isAudio,
                                sizeBytes = if (sizeIndex >= 0) {
                                    cursor.getLong(sizeIndex)
                                } else 0L,
                                uri = if (id > 0) {
                                    ContentUris.withAppendedId(
                                        collection, id
                                    ).toString()
                                } else "",
                                title = if (titleIndex >= 0) {
                                    cursor.getString(titleIndex) ?: ""
                                } else ""
                            )
                        )
                    }
                }
            } catch (ignored: Exception) {
                // Formato sem inventário: segue com o outro.
            }
        }
        return result
    }

    private fun showStorage() {
        val progress = AlertDialog.Builder(this)
            .setTitle("Armazenamento")
            .setMessage("Somando áudios e vídeos…")
            .setCancelable(false)
            .showMotion()
        Thread {
            val entries = queryStorageEntries()
            runOnUiThread {
                progress.dismiss()
                if (isFinishing || isDestroyed) return@runOnUiThread
                showStorageDialog(entries)
            }
        }.start()
    }

    private fun storageBaseName(entry: StorageEntry): String =
        entry.displayName.substringBeforeLast('.', entry.displayName)
            .replace(Regex("""\s*\(\d+\)\s*$"""), "").trim()

    private fun recordForEntry(
        entry: StorageEntry,
        records: List<DownloadedRecord>
    ): DownloadedRecord? = records.firstOrNull {
        it.isAudio == entry.isAudio &&
            ((it.uri.isNotBlank() && it.uri == entry.uri) ||
                (it.fileName.isNotBlank() &&
                    it.fileName.equals(entry.displayName, true) &&
                    (it.relativePath.isBlank() ||
                        DownloadedReconciler.normalizePath(it.relativePath)
                            .substringAfterLast('/') ==
                            DownloadedReconciler.normalizeName(
                                entry.folderName
                            ))))
    }

    /** MP3 equivalente de um vídeo: mesmo vídeo baixado ou mesmo nome/pasta. */
    private fun equivalentAudioFor(
        video: StorageEntry,
        entries: List<StorageEntry>,
        records: List<DownloadedRecord>
    ): StorageEntry? {
        val audios = entries.filter { it.isAudio }
        val videoRecord = recordForEntry(video, records)
        if (videoRecord != null) {
            val audioRecord = records.firstOrNull {
                it.isAudio && it.videoId == videoRecord.videoId
            }
            if (audioRecord != null) {
                audios.firstOrNull {
                    (audioRecord.uri.isNotBlank() &&
                        it.uri == audioRecord.uri) ||
                        (audioRecord.fileName.isNotBlank() &&
                            it.displayName.equals(
                                audioRecord.fileName, true
                            ))
                }?.let { return it }
            }
        }
        val folder = normalizeForMatch(video.folderName)
        val base = normalizeForMatch(storageBaseName(video))
        val title = normalizeForMatch(video.title)
        return audios.firstOrNull { audio ->
            normalizeForMatch(audio.folderName) == folder &&
                (normalizeForMatch(storageBaseName(audio)) == base ||
                    (title.isNotBlank() &&
                        normalizeForMatch(audio.title) == title))
        }
    }

    private fun showStorageDialog(entries: List<StorageEntry>) {
        val audios = entries.filter { it.isAudio }
        val videos = entries.filter { !it.isAudio }
        val audioBytes = audios.sumOf { it.sizeBytes }
        val videoBytes = videos.sumOf { it.sizeBytes }
        val records = try {
            DownloadStore(this).downloadedRecords()
        } catch (ignored: Exception) {
            emptyList()
        }
        val equivalentByVideo = videos.associateWith {
            equivalentAudioFor(it, entries, records)
        }
        val videosWithAudio = videos.filter {
            equivalentByVideo[it] != null
        }
        val videosWithoutAudio = videos.filter {
            equivalentByVideo[it] == null
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                SolTheme.dp(this@MainActivity, 20),
                SolTheme.dp(this@MainActivity, 8),
                SolTheme.dp(this@MainActivity, 20), 0
            )
        }
        fun section(label: String) {
            container.addView(SolTheme.body(this, label, 15f, true).apply {
                setPadding(0, SolTheme.dp(this@MainActivity, 18), 0,
                    SolTheme.dp(this@MainActivity, 4))
            })
        }
        fun caption(text: String) {
            container.addView(SolTheme.caption(this, text, 13f).apply {
                setLineSpacing(0f, 1.35f)
            })
        }
        fun actionButton(label: String, action: () -> Unit) {
            container.addView(
                SolTheme.secondaryButton(this, label, false, action),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(this@MainActivity, 8) }
            )
        }

        HelpUi.headerRow(this, container, "armazenamento")
        caption(
            "Total: ${StorageOps.formatBytes(audioBytes + videoBytes)}\n" +
                "🎵 Áudio: ${StorageOps.formatBytes(audioBytes)} " +
                "(${audios.size} arquivos)\n" +
                "🎬 Vídeo: ${StorageOps.formatBytes(videoBytes)} " +
                "(${videos.size} arquivos)"
        )

        section("Por canal/pasta")
        val groups = StorageOps.groups(entries)
        if (groups.isEmpty()) {
            caption("Nenhum áudio ou vídeo encontrado.")
        } else {
            for (group in groups.take(30)) {
                caption(
                    "• ${group.folderName}: " +
                        "${StorageOps.formatBytes(group.totalBytes)} " +
                        "(áudio ${StorageOps.formatBytes(group.audioBytes)}" +
                        " ×${group.audioCount} • vídeo " +
                        "${StorageOps.formatBytes(group.videoBytes)}" +
                        " ×${group.videoCount})"
                )
            }
            if (groups.size > 30) {
                caption("… e mais ${groups.size - 30} pasta(s).")
            }
        }

        section("Maiores arquivos")
        caption("Toque num arquivo para apagar só ele (com confirmação).")
        lateinit var dialog: AlertDialog
        for (entry in StorageOps.largest(entries, 15)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SolTheme.card(this@MainActivity)
                setPadding(
                    SolTheme.dp(this@MainActivity, 12),
                    SolTheme.dp(this@MainActivity, 9),
                    SolTheme.dp(this@MainActivity, 12),
                    SolTheme.dp(this@MainActivity, 9)
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(this@MainActivity, 6) }
                contentDescription =
                    "Apagar ${entry.displayName}, " +
                        StorageOps.formatBytes(entry.sizeBytes)
                setOnClickListener {
                    dialog.dismiss()
                    confirmDeleteStorageEntries(
                        listOf(entry),
                        "Apagar este arquivo?",
                        "\"${entry.displayName}\" " +
                            "(${StorageOps.formatBytes(entry.sizeBytes)}, " +
                            "${entry.folderName})\n\nIsso apaga o arquivo " +
                            "do celular. Não dá para desfazer."
                    )
                }
            }
            row.addView(SolTheme.body(
                this,
                "${if (entry.isAudio) "🎵" else "🎬"} ${entry.displayName}",
                14f
            ).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            row.addView(SolTheme.caption(
                this,
                "${entry.folderName} • " +
                    StorageOps.formatBytes(entry.sizeBytes),
                12.5f
            ))
            container.addView(row)
        }

        section("Vídeos com MP3 equivalente")
        if (videosWithAudio.isEmpty()) {
            caption(
                "Nenhum vídeo com MP3 equivalente na mesma pasta. " +
                    "Nada para liberar por aqui."
            )
        } else {
            val savings = videosWithAudio.sumOf { it.sizeBytes }
            caption(
                "${videosWithAudio.size} vídeo(s) já têm MP3 " +
                    "equivalente. Apagar só os MP4 libera " +
                    "${StorageOps.formatBytes(savings)} e a música " +
                    "continua em MP3."
            )
            actionButton(
                "Apagar ${videosWithAudio.size} MP4 com MP3 " +
                    "(${StorageOps.formatBytes(savings)})"
            ) {
                dialog.dismiss()
                confirmDeleteStorageEntries(
                    videosWithAudio,
                    "Apagar os MP4 com MP3?",
                    "Apaga ${videosWithAudio.size} vídeo(s) que já têm " +
                        "MP3 equivalente, liberando " +
                        "${StorageOps.formatBytes(savings)}. " +
                        "Os MP3 ficam. Não dá para desfazer."
                )
            }
        }

        section("Vídeos sem MP3")
        if (videosWithoutAudio.isEmpty()) {
            caption("Todo vídeo visível já tem MP3 equivalente. ☀️")
        } else {
            caption(
                "Estes vídeos ainda não têm MP3. Dá para extrair o " +
                    "MP3 primeiro, conferir que ele entrou na " +
                    "biblioteca e só então apagar o MP4."
            )
            for (video in videosWithoutAudio.take(20)) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = SolTheme.dp(this@MainActivity, 6) }
                }
                val texts = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    )
                }
                texts.addView(SolTheme.body(
                    this, "🎬 ${video.displayName}", 14f
                ).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                texts.addView(SolTheme.caption(
                    this,
                    "${video.folderName} • " +
                        StorageOps.formatBytes(video.sizeBytes),
                    12.5f
                ))
                row.addView(texts)
                row.addView(
                    SolTheme.secondaryButton(this, "Extrair MP3") {
                        dialog.dismiss()
                        confirmConvertVideo(video)
                    }.apply {
                        contentDescription =
                            "Extrair MP3 de ${video.displayName} e " +
                                "depois apagar o MP4"
                    }
                )
                container.addView(row)
            }
            if (videosWithoutAudio.size > 20) {
                caption(
                    "… e mais ${videosWithoutAudio.size - 20} vídeo(s) " +
                        "sem MP3."
                )
            }
        }

        section("Duplicados exatos")
        caption(
            "Mesmo tamanho e mesmo conteúdo. Pode demorar em " +
                "arquivos grandes."
        )
        actionButton("Procurar duplicados exatos") {
            dialog.dismiss()
            findExactDuplicates(entries)
        }

        val scroll = ScrollView(this).apply { addView(container) }
        dialog = AlertDialog.Builder(this)
            .setTitle("Armazenamento")
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .showMotion()
    }

    private fun confirmDeleteStorageEntries(
        entries: List<StorageEntry>,
        title: String,
        message: String
    ) {
        if (entries.isEmpty()) return
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Apagar") { _, _ ->
                deleteStorageEntries(entries) { deleted, remaining ->
                    afterStorageDeleted(deleted, remaining)
                }
            }
            .setNegativeButton("Cancelar") { _, _ -> showStorage() }
            .showMotion()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ?.setTextColor(SolTheme.danger)
    }

    /** Apaga arquivos com consentimento do Android quando exigido. */
    private fun deleteStorageEntries(
        entries: List<StorageEntry>,
        callback: (List<StorageEntry>, List<StorageEntry>) -> Unit
    ) {
        if (entries.isEmpty()) {
            callback(emptyList(), emptyList())
            return
        }
        if (Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingStorageEntries = entries
            pendingStorageCallback = callback
            requestPermissions(
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_DELETE_WRITE
            )
            return
        }
        performDeleteEntries(entries, afterConsent = false, callback)
    }

    private fun storageEntryExists(entry: StorageEntry): Boolean = try {
        if (entry.uri.isBlank()) false
        else contentResolver.query(
            Uri.parse(entry.uri),
            arrayOf(MediaStore.MediaColumns._ID), null, null, null
        )?.use { it.moveToFirst() } ?: true // 2.16.2: cursor nulo = desconhecido
    } catch (ignored: Exception) {
        true // sem certeza, não finge que sumiu
    }

    private fun performDeleteEntries(
        entries: List<StorageEntry>,
        afterConsent: Boolean,
        callback: (List<StorageEntry>, List<StorageEntry>) -> Unit,
        alreadyDeleted: List<StorageEntry> = emptyList()
    ) {
        Thread {
            val deleted = ArrayList(alreadyDeleted)
            val needsConsent = ArrayList<StorageEntry>()
            var recoverableSender:
                android.content.IntentSender? = null
            for (entry in entries) {
                if (!storageEntryExists(entry)) {
                    deleted.add(entry)
                    continue
                }
                try {
                    val rows = contentResolver.delete(
                        Uri.parse(entry.uri), null, null
                    )
                    if (rows > 0 || !storageEntryExists(entry)) {
                        deleted.add(entry)
                    } else {
                        needsConsent.add(entry)
                    }
                } catch (e: RecoverableSecurityException) {
                    if (!storageEntryExists(entry)) {
                        deleted.add(entry)
                    } else {
                        needsConsent.add(entry)
                        if (recoverableSender == null) {
                            recoverableSender =
                                e.userAction.actionIntent.intentSender
                        }
                    }
                } catch (ignored: Exception) {
                    if (!storageEntryExists(entry)) deleted.add(entry)
                    else needsConsent.add(entry)
                }
            }
            runOnUiThread {
                if (needsConsent.isEmpty()) {
                    callback(deleted, emptyList())
                    return@runOnUiThread
                }
                if (!afterConsent && Build.VERSION.SDK_INT >= 30) {
                    pendingStorageEntries = needsConsent
                    pendingStorageDeleted = deleted
                    pendingStorageCallback = callback
                    try {
                        val sender = MediaStore.createDeleteRequest(
                            contentResolver,
                            needsConsent.map { Uri.parse(it.uri) }
                        ).intentSender
                        startIntentSenderForResult(
                            sender, REQUEST_STORAGE_DELETE, null, 0, 0, 0
                        )
                    } catch (ignored: Exception) {
                        pendingStorageEntries = emptyList()
                        pendingStorageDeleted = emptyList()
                        pendingStorageCallback = null
                        callback(deleted, needsConsent)
                    }
                    return@runOnUiThread
                }
                if (!afterConsent && recoverableSender != null) {
                    pendingStorageEntries = needsConsent
                    pendingStorageDeleted = deleted
                    pendingStorageCallback = callback
                    try {
                        startIntentSenderForResult(
                            recoverableSender, REQUEST_STORAGE_DELETE,
                            null, 0, 0, 0
                        )
                    } catch (ignored: Exception) {
                        pendingStorageEntries = emptyList()
                        pendingStorageDeleted = emptyList()
                        pendingStorageCallback = null
                        callback(deleted, needsConsent)
                    }
                    return@runOnUiThread
                }
                callback(deleted, needsConsent)
            }
        }.start()
    }

    /** Depois de apagar: limpa selos/biblioteca e reabre o painel. */
    private fun afterStorageDeleted(
        deleted: List<StorageEntry>,
        remaining: List<StorageEntry>,
        reopen: Boolean = true
    ) {
        for (entry in deleted) {
            val song = if (entry.isAudio) {
                allSongs.firstOrNull { it.uri == entry.uri }
            } else null
            if (song != null) {
                onSongDeleted(song, silent = true)
            } else {
                try {
                    DownloadStore(this).unmarkForDeletedFile(
                        isAudio = entry.isAudio,
                        fileName = entry.displayName,
                        relativePath = entry.relativePath,
                        title = entry.title.ifBlank {
                            storageBaseName(entry)
                        },
                        channelName = entry.folderName
                    )
                } catch (ignored: Throwable) {
                }
            }
        }
        val freed = deleted.sumOf { it.sizeBytes }
        Toast.makeText(
            this,
            when {
                deleted.isNotEmpty() && remaining.isEmpty() ->
                    "${deleted.size} arquivo(s) apagado(s) • " +
                        "${StorageOps.formatBytes(freed)} liberados ☀️"
                deleted.isNotEmpty() ->
                    "${deleted.size} apagado(s); ${remaining.size} " +
                        "não deu para apagar e continuam no celular."
                else ->
                    "Não consegui apagar. Os arquivos continuam " +
                        "no celular."
            },
            Toast.LENGTH_LONG
        ).show()
        if (audioPermissionGranted) loadSongs() else refreshList()
        if (reopen) showStorage()
    }

    private fun confirmConvertVideo(video: StorageEntry) {
        AlertDialog.Builder(this)
            .setTitle("Extrair MP3 e apagar o MP4?")
            .setMessage(
                "\"${video.displayName}\" " +
                    "(${StorageOps.formatBytes(video.sizeBytes)})\n\n" +
                    "Primeiro o app extrai o MP3 para Música/" +
                    "${video.folderName} e confere que ele entrou na " +
                    "biblioteca. Só depois apaga o MP4 (o Android pode " +
                    "pedir confirmação). Se a extração falhar, o vídeo " +
                    "não é apagado."
            )
            .setPositiveButton("Extrair e apagar MP4") { _, _ ->
                convertVideoToMp3AndDelete(video)
            }
            .setNegativeButton("Cancelar") { _, _ -> showStorage() }
            .showMotion()
    }

    private fun convertVideoToMp3AndDelete(video: StorageEntry) {
        var cancelled = false
        val progress = AlertDialog.Builder(this)
            .setTitle("Extraindo MP3…")
            .setMessage("Preparando \"${video.displayName}\"…")
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelled = true }
            .showMotion()
        Thread {
            val stamp = System.currentTimeMillis()
            val tempVideo = File(cacheDir, "storage_video_$stamp.mp4")
            val tempMp3 = File(cacheDir, "storage_audio_$stamp.mp3")
            var failure: String? = null
            var mp3Ready = false
            val title = video.title.ifBlank { storageBaseName(video) }
            val channelName = video.folderName
            val mp3Name = safeFileName(title, "mp3")
            try {
                // Copia o vídeo para um temporário que o conversor lê.
                val input = contentResolver.openInputStream(
                    Uri.parse(video.uri)
                ) ?: throw IllegalStateException("sem acesso ao vídeo")
                input.use { stream ->
                    tempVideo.outputStream().use { out ->
                        stream.copyTo(out, 128 * 1024)
                    }
                }
                if (tempVideo.length() <= 0L) {
                    throw IllegalStateException("vídeo vazio")
                }
                var durationMs = 0L
                try {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(tempVideo.absolutePath)
                        durationMs = retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_DURATION
                        )?.toLongOrNull() ?: 0L
                    } finally {
                        try {
                            retriever.release()
                        } catch (ignored: Exception) {
                        }
                    }
                } catch (ignored: Exception) {
                }
                Converter.convertToMp3(
                    inputAudio = tempVideo,
                    outputMp3 = tempMp3,
                    title = title,
                    channelName = channelName,
                    year = "",
                    coverJpeg = null,
                    isCancelled = { cancelled },
                    onProgress = { percent ->
                        runOnUiThread {
                            if (progress.isShowing) {
                                progress.setMessage(
                                    "Extraindo o áudio de " +
                                        "\"${video.displayName}\": " +
                                        "$percent%"
                                )
                            }
                        }
                    }
                )
                if (cancelled) {
                    failure = "Extração cancelada. O vídeo não foi apagado."
                } else if (!tempMp3.isFile || tempMp3.length() <= 0L) {
                    failure = "A extração não gerou o MP3. " +
                        "O vídeo não foi apagado."
                } else {
                    Converter.saveToLibrary(
                        this, tempMp3, mp3Name, true,
                        title, channelName, durationMs
                    )
                    // Só apaga o MP4 com o MP3 confirmado na biblioteca.
                    val folder = channelFolderName(channelName)
                    val confirmed = queryStorageEntries().any {
                        it.isAudio &&
                            it.displayName.equals(mp3Name, true) &&
                            it.folderName.equals(folder, true)
                    }
                    if (!confirmed) {
                        failure = "Extraí o MP3, mas não consegui " +
                            "confirmar ele na biblioteca. Por segurança, " +
                            "o vídeo NÃO foi apagado."
                    } else {
                        mp3Ready = true
                        // Selo ✓ MP3 do mesmo vídeo, quando conhecido.
                        try {
                            val records = DownloadStore(this)
                                .downloadedRecords()
                            recordForEntry(video, records)?.let { record ->
                                DownloadStore(this).markDownloaded(
                                    videoId = record.videoId,
                                    isAudio = true,
                                    fileName = mp3Name,
                                    relativePath = "Music/$folder",
                                    title = cleanTitle(title, channelName),
                                    channelName = channelName,
                                    sizeBytes = tempMp3.length(),
                                    formatLabel = "MP3 (extraído do vídeo)"
                                )
                            }
                        } catch (ignored: Throwable) {
                        }
                    }
                }
            } catch (e: Exception) {
                failure = if (cancelled) {
                    "Extração cancelada. O vídeo não foi apagado."
                } else {
                    "Não consegui extrair o MP3 desse vídeo " +
                        "(${e.message ?: "erro desconhecido"}). " +
                        "O vídeo não foi apagado."
                }
            } finally {
                try { tempVideo.delete() } catch (ignored: Exception) { }
                try { tempMp3.delete() } catch (ignored: Exception) { }
            }
            runOnUiThread {
                progress.dismiss()
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (mp3Ready) {
                    Toast.makeText(
                        this,
                        "MP3 criado em Música/$channelName ☀️ " +
                            "Agora vou apagar o MP4.",
                        Toast.LENGTH_LONG
                    ).show()
                    if (audioPermissionGranted) loadSongs()
                    deleteStorageEntries(listOf(video)) { deleted, remaining ->
                        if (remaining.isNotEmpty()) {
                            Toast.makeText(
                                this,
                                "O MP3 ficou na biblioteca, mas o MP4 " +
                                    "não foi apagado.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        afterStorageDeleted(deleted, remaining)
                    }
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Não apaguei o vídeo")
                        .setMessage(
                            failure ?: "Algo deu errado e o vídeo " +
                                "continua no celular."
                        )
                        .setPositiveButton("Entendi") { _, _ ->
                            showStorage()
                        }
                        .showMotion()
                }
            }
        }.start()
    }

    /** Duplicados exatos por tamanho + SHA-256, com progresso. */
    private fun findExactDuplicates(entries: List<StorageEntry>) {
        val bySize = entries.filter {
            it.sizeBytes > 0 && it.uri.isNotBlank()
        }.groupBy { it.sizeBytes }.values.filter { it.size > 1 }
        val candidates = bySize.flatten()
        if (candidates.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Duplicados exatos")
                .setMessage(
                    "Nenhum arquivo com o mesmo tamanho de outro. " +
                        "Nada idêntico por aqui ☀️"
                )
                .setPositiveButton("Beleza") { _, _ -> showStorage() }
                .showMotion()
            return
        }
        var cancelled = false
        val progress = AlertDialog.Builder(this)
            .setTitle("Duplicados exatos")
            .setMessage(
                "Comparando o conteúdo de ${candidates.size} " +
                    "arquivo(s) de mesmo tamanho…"
            )
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelled = true }
            .showMotion()
        Thread {
            val hashes = HashMap<String, String>()
            var done = 0
            for (entry in candidates) {
                if (cancelled) break
                val cacheKey = "${entry.uri}|${entry.sizeBytes}"
                val hash = storageHashCache[cacheKey]
                    ?: sha256Of(entry)?.also {
                        storageHashCache[cacheKey] = it
                    }
                if (hash != null) hashes[entry.uri] = hash
                done++
                val current = done
                runOnUiThread {
                    if (progress.isShowing) {
                        progress.setMessage(
                            "Comparando conteúdo: $current de " +
                                "${candidates.size}\n${entry.displayName}"
                        )
                    }
                }
            }
            val groups = if (cancelled) emptyList()
                else StorageOps.exactDuplicateGroups(entries, hashes)
            runOnUiThread {
                progress.dismiss()
                if (isFinishing || isDestroyed) return@runOnUiThread
                when {
                    cancelled -> {
                        Toast.makeText(
                            this, "Busca de duplicados cancelada.",
                            Toast.LENGTH_SHORT
                        ).show()
                        showStorage()
                    }
                    groups.isEmpty() -> AlertDialog.Builder(this)
                        .setTitle("Duplicados exatos")
                        .setMessage(
                            "Nenhum duplicado exato: arquivos de mesmo " +
                                "tamanho têm conteúdo diferente. ☀️"
                        )
                        .setPositiveButton("Beleza") { _, _ ->
                            showStorage()
                        }
                        .showMotion()
                    else -> showExactDuplicateGroups(groups)
                }
            }
        }.start()
    }

    private fun sha256Of(entry: StorageEntry): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            contentResolver.openInputStream(Uri.parse(entry.uri))
                ?.use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                    }
                } ?: return null
            digest.digest().joinToString("") {
                "%02x".format(it.toInt() and 0xFF)
            }
        } catch (ignored: Exception) {
            null
        }
    }

    private fun showExactDuplicateGroups(
        groups: List<List<StorageEntry>>
    ) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                SolTheme.dp(this@MainActivity, 20),
                SolTheme.dp(this@MainActivity, 8),
                SolTheme.dp(this@MainActivity, 20), 0
            )
        }
        container.addView(SolTheme.caption(
            this,
            "Mesmo tamanho e mesmo conteúdo (SHA-256). Uma cópia de " +
                "cada grupo fica — a primeira, sem marca. Desmarque " +
                "o que quiser manter também.",
            13f
        ).apply { setLineSpacing(0f, 1.35f) })
        // uri -> marcado para apagar (padrão: todos menos o primeiro).
        val selected = HashSet<String>()
        for (group in groups) {
            selected.addAll(group.drop(1).map { it.uri })
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SolTheme.cardElevated(this@MainActivity)
                setPadding(
                    SolTheme.dp(this@MainActivity, 14),
                    SolTheme.dp(this@MainActivity, 12),
                    SolTheme.dp(this@MainActivity, 14),
                    SolTheme.dp(this@MainActivity, 10)
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(this@MainActivity, 12) }
            }
            card.addView(SolTheme.body(
                this,
                "${group.size} cópias • " +
                    StorageOps.formatBytes(group.first().sizeBytes) +
                    " cada",
                15f, true
            ))
            for ((index, entry) in group.withIndex()) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = SolTheme.dp(this@MainActivity, 52)
                }
                val check = CheckBox(this).apply {
                    isChecked = entry.uri in selected
                    contentDescription =
                        "Apagar cópia ${entry.displayName} de " +
                            entry.folderName
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selected.add(entry.uri)
                        else selected.remove(entry.uri)
                    }
                }
                row.addView(check)
                val texts = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    )
                }
                texts.addView(SolTheme.body(
                    this,
                    "${if (entry.isAudio) "🎵" else "🎬"} " +
                        entry.displayName +
                        if (index == 0) "  • manter" else "",
                    14f
                ).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    if (index == 0) setTextColor(SolTheme.accent)
                })
                texts.addView(SolTheme.caption(
                    this, entry.folderName, 12.5f
                ).apply { maxLines = 1 })
                row.addView(texts)
                card.addView(row)
            }
            container.addView(card)
        }
        val scroll = ScrollView(this).apply { addView(container) }
        lateinit var dialog: AlertDialog
        dialog = AlertDialog.Builder(this)
            .setTitle("Duplicados exatos")
            .setView(scroll)
            .setPositiveButton("Apagar selecionados") { _, _ ->
                // Nunca apagar todas as cópias de um grupo.
                val toDelete = ArrayList<StorageEntry>()
                var keptOne = false
                for (group in groups) {
                    var chosen = group.filter { it.uri in selected }
                    if (chosen.size == group.size) {
                        chosen = chosen.drop(1)
                        keptOne = true
                    }
                    toDelete.addAll(chosen)
                }
                if (toDelete.isEmpty()) {
                    Toast.makeText(
                        this, "Nada selecionado para apagar.",
                        Toast.LENGTH_SHORT
                    ).show()
                    showStorage()
                } else {
                    val freed = toDelete.sumOf { it.sizeBytes }
                    confirmDeleteStorageEntries(
                        toDelete,
                        "Apagar ${toDelete.size} cópia(s)?",
                        "Apaga as cópias selecionadas do celular, " +
                            "liberando ${StorageOps.formatBytes(freed)}. " +
                            "Uma cópia de cada arquivo continua." +
                            if (keptOne) {
                                "\n\nNum grupo você marcou todas: a " +
                                    "primeira cópia fica, para a música " +
                                    "não sumir."
                            } else "" +
                            "\n\nNão dá para desfazer."
                    )
                }
            }
            .setNegativeButton("Cancelar") { _, _ -> showStorage() }
            .showMotion()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ?.setTextColor(SolTheme.danger)
    }

    companion object {
        const val EXTRA_MENU_ACTION =
            "com.sol.player.extra.DRAWER_ACTION"
        private const val REQUEST_EXPORT_BACKUP = 4101
        private const val REQUEST_IMPORT_BACKUP = 4102
        private const val REQUEST_DELETE_WRITE = 4103
        private const val REQUEST_DELETE_CONSENT = 4104
        private const val REQUEST_PICK_COVER = 4105
        private const val REQUEST_EDIT_CONSENT = 4106
        private const val REQUEST_EXPORT_ZIP = 4107
        private const val REQUEST_AUTO_BACKUP_FOLDER = 4108
        private const val REQUEST_STORAGE_DELETE = 4109
        /** Temporário da rotação do backup automático (2.16.2). */
        private const val AUTO_BACKUP_TEMP_NAME =
            "guren-player-backup.tmp.json"
    }

    private fun updateMiniPlayer() {
        val song = PlayerManager.currentSong
        updateAdapterState()
        if (song == null) {
            miniPlayerWrap.visibility = View.GONE
            // Cor musical sem música: volta à cor escolhida.
            if (SolTheme.musicalPalette != null) {
                SolTheme.applyMusicalPalette(null)
                refreshMusicalAppColors()
            }
            return
        }
        val wasHidden = miniPlayerWrap.visibility != View.VISIBLE
        miniPlayerWrap.visibility = View.VISIBLE
        if (wasHidden) Anim.enter(miniPlayerWrap, riseDp = 18)
        miniTitle.text = song.title
        miniArtist.text = song.artist
        miniPlay.setImageResource(
            if (PlayerManager.isPlaying) R.drawable.ic_pause
            else R.drawable.ic_play
        )
        miniShuffle.alpha = if (PlayerManager.shuffle) 1.0f else 0.7f
        miniShuffle.setColorFilter(
            if (PlayerManager.shuffle) {
                miniDisplayedPalette?.accent ?: SolTheme.accent
            } else SolTheme.textSecondary
        )
        updateMiniBeat(song)
        if (miniCover.tag == song.id) return
        miniCover.tag = song.id
        miniCover.scaleType = ImageView.ScaleType.CENTER
        val pad = SolTheme.dp(this, 13)
        miniCover.setPadding(pad, pad, pad, pad)
        miniCover.setImageResource(R.drawable.ic_music_note)
        miniCover.imageTintList = null
        miniCover.setColorFilter(SolTheme.textHint)
        AlbumArtLoader.loadAsync(this, song, 256) { bmp ->
            if (miniCover.tag != song.id) return@loadAsync
            if (bmp == null) {
                // Sem capa: mini player volta às cores do tema.
                miniPalette = null
                miniDisplayedPalette = null
                miniPaletteAnimator?.cancel()
                applyMiniPaletteColors()
                if (SolTheme.musicalPalette != null) {
                    SolTheme.applyMusicalPalette(null)
                    refreshMusicalAppColors()
                }
                return@loadAsync
            }
            // Recorte central proporcional sempre: a fotinha
            // fica bonita e fácil de visualizar mesmo com a
            // grade em Inteira ou outro formato.
            SolTheme.applyCoverBitmap(
                miniCover, bmp, forceCrop = true
            )
            // 2.9.1: fundo/destaque do mini player na paleta
            // da capa, com transição suave ao trocar de música.
            val key = "palette:${song.id}:${song.sizeBytes}:" +
                song.dateModified
            CoverPaletteLoader.extractAsync(key, bmp) { palette ->
                if (miniCover.tag != song.id || palette == null) {
                    return@extractAsync
                }
                miniPalette = palette
                // Cor musical (2.9.3): paleta espalha pelo app.
                SolTheme.applyMusicalPalette(palette)
                refreshMusicalAppColors()
                val from = miniDisplayedPalette
                miniPaletteAnimator?.cancel()
                if (from == null || !Anim.enabled(this)) {
                    miniDisplayedPalette = palette
                    applyMiniPaletteColors()
                    return@extractAsync
                }
                miniPaletteAnimator = android.animation.ValueAnimator
                    .ofFloat(0f, 1f).apply {
                        duration = 320
                        addUpdateListener { anim ->
                            val f = anim.animatedValue as Float
                            miniDisplayedPalette =
                                CoverPaletteOps.blend(from, palette, f)
                            applyMiniPaletteColors()
                        }
                        start()
                    }
            }
        }
    }

    /**
     * Barrinhas da batida discretas no mini player (2.12.0):
     * mesma energia real do player, sem apertar título/artista
     * nem botões com a fonte grande.
     */
    private fun updateMiniBeat(song: Song) {
        val wrap = findViewById<android.widget.FrameLayout>(
            R.id.miniBeatWrap
        ) ?: return
        if (!SolTheme.appearance.beatVisualizer) {
            wrap.visibility = View.GONE
            miniBeatView?.setRunning(false)
            return
        }
        wrap.visibility = View.VISIBLE
        var view = miniBeatView
        if (view == null) {
            view = BeatBarsView(this, barCount = 5).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
                playingProvider = { PlayerManager.isPlaying }
                contentDescription = "Visual que reage à batida"
            }
            wrap.addView(view)
            miniBeatView = view
        }
        view.accent = miniDisplayedPalette?.accent ?: SolTheme.accent
        view.accentSoft = SolTheme.accentSoft
        if (miniBeatSongId != song.id) {
            miniBeatSongId = song.id
            val source = EnvelopeBeatSource(
                BeatEnvelopeStore.cached(this, song)
            ) { PlayerManager.currentPosition() }
            view.source = source
            if (source.envelope == null) {
                BeatEnvelopeStore.envelopeAsync(this, song) { env ->
                    if (miniBeatSongId == song.id) {
                        source.envelope = env
                    }
                }
            }
        }
        view.setRunning(true)
    }

    /**
     * Cor musical (2.9.3): recolore o app inteiro com a paleta
     * da capa sem remontar a tela nem perder rolagem/estado —
     * fundo, marca, barra do topo e listas (notify).
     * Fora do modo musical, não faz nada.
     */
    private fun refreshMusicalAppColors() {
        if (SolTheme.appearance.colorMode !=
            Appearance.COLOR_MUSICAL
        ) {
            return
        }
        applyThemeColors()
        refreshTopNav()
        // A barra do topo já foi remontada por refreshTopNav()
        // com a paleta nova; atalhos acompanham aqui.
        findViewById<Button>(R.id.shortcutFavorites)?.let {
            NeoUi.styleChip(it, currentTab == Tab.FAVORITES)
        }
        findViewById<Button>(R.id.shortcutRecents)?.let {
            NeoUi.styleChip(it, currentTab == Tab.RECENTS)
        }
        updateNewFirstButton()
        if (::songAdapter.isInitialized) {
            songAdapter.notifyDataSetChanged()
        }
        if (::groupAdapter.isInitialized) {
            groupAdapter.notifyDataSetChanged()
        }
    }

    /**
     * Cores do mini player (2.9.1): superfície escura tingida
     * pela capa + destaque da paleta; sem paleta, tema. Se os
     * contornos coloridos estiverem ligados, a linha segue a
     * paleta (o degradê nasce do destaque passado ao glass).
     * Título/artista claros sobre fundo escuro derivado.
     */
    private fun applyMiniPaletteColors() {
        if (!::miniPlayer.isInitialized) return
        val pal = miniDisplayedPalette
        val accent = pal?.accent ?: SolTheme.accent
        miniPlayer.background = NeoUi.glass(
            this, 24, pal?.surface ?: SolTheme.surface2, accent, 1.3f
        )
        miniPlay.background = NeoUi.circle(this, true, accent)
        miniPlay.setColorFilter(0xFFFFFFFF.toInt())
        miniProgress.progressDrawable = NeoUi.progress(this, accent)
        miniTitle.setTextColor(SolTheme.textPrimary)
        miniArtist.setTextColor(
            if (pal != null) {
                CoverPaletteOps.lightenTo(pal.vibrant, 0.42f)
            } else SolTheme.textSecondary
        )
        miniShuffle.setColorFilter(
            if (PlayerManager.shuffle) accent
            else SolTheme.textSecondary
        )
        findViewById<ImageButton>(R.id.miniNext)
            ?.setColorFilter(SolTheme.textPrimary)
    }
}
