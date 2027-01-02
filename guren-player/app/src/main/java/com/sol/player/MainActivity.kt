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
import android.view.ViewGroup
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
    internal enum class Tab { SONGS, ARTISTS, PLAYLISTS, FAVORITES, RECENTS }

    internal var allSongs: List<Song> = emptyList()
    internal var currentTab: Tab = Tab.SONGS
    /** Ordenação da biblioteca, persistida entre aberturas (1.8.0). */
    internal var sortMode: LibrarySort = LibrarySort.TITLE
    /** Para onde o filtro "Novas primeiro" volta ao desligar. */
    internal var sortBeforeRecent: LibrarySort = LibrarySort.TITLE
    internal var searchQuery: String = ""
    // 2.0.0: debounce da busca e carregamento da biblioteca sem
    // duplicar threads quando onCreate/onResume pedem juntos.
    internal val mainHandler =
        android.os.Handler(android.os.Looper.getMainLooper())
    internal val searchDebounce = Runnable { refreshList() }
    @Volatile private var loadingSongs = false
    // 2.6.2: estado vazio só depois da primeira leitura terminar;
    // antes disso a tela não pisca "Nenhuma música encontrada".
    @Volatile private var libraryLoaded = false
    // 2.16.2: primeira leitura com erro não é biblioteca vazia:
    // estado de erro com nova tentativa (atraso crescente e ao
    // voltar ao primeiro plano, via onResume -> loadSongs).
    @Volatile private var libraryLoadFailed = false
    internal var libraryRetryAttempt = 0
    internal val libraryRetry = Runnable {
        if (!isFinishing && !isDestroyed && libraryLoadFailed &&
            audioPermissionGranted
        ) {
            loadSongs()
        }
    }
    @Volatile private var reloadSongsPending = false
    internal var openGroup: GroupItem? = null
    /** Rolagem guardada por aba (2.14.1). */
    internal val tabScroll = HashMap<Tab, Pair<Int, Int>>()
    /** Música aguardando permissão/consentimento para excluir do celular. */
    internal var pendingDeleteSong: Song? = null
    /** Cópias duplicadas aguardando consentimento para excluir em lote. */
    internal var pendingDeleteSongs: List<Song> = emptyList()
    internal var batchDeleteAfterConsent = false
    internal var audioPermissionGranted: Boolean = false
    /** Edição de música aguardando capa/consentimento (1.6.0). */
    internal var pendingEdit: SongEditor.EditRequest? = null
    internal var editDraftSong: Song? = null
    internal var editDraftTitle: String = ""
    internal var editDraftArtist: String = ""
    internal var editDraftAlbum: String = ""
    internal var editDraftCover: Bitmap? = null
    /** Correções de nome da faxina aguardando na fila (1.7.0). */
    internal val cleanupFixQueue = ArrayList<SongEditor.EditRequest>()
    internal var cleanupFixDone = 0
    internal var cleanupFixFailed = 0
    /** Playlist aguardando destino do ZIP (1.6.0). */
    internal var pendingZipPlaylist: GroupItem? = null
    /** Linha Regra/Coleção da aba Playlists (56/58), criada por código. */
    internal var playlistsExtra: LinearLayout? = null
    // 57: exclusão de arquivos do armazenamento aguardando consentimento.
    internal var pendingStorageEntries: List<StorageEntry> = emptyList()
    internal var pendingStorageDeleted: List<StorageEntry> = emptyList()
    internal var pendingStorageCallback:
        ((List<StorageEntry>, List<StorageEntry>) -> Unit)? = null
    /** Cache de hashes de duplicados exatos (uri+tamanho -> SHA-256). */
    internal val storageHashCache = HashMap<String, String>()

    internal lateinit var listView: GridView
    internal lateinit var emptyContainer: LinearLayout
    internal lateinit var emptyView: TextView
    internal lateinit var emptyIcon: ImageView
    // 2.12.0: busca expansível pelo ícone do topo.
    internal var searchExpanded = false
    /** Geração do movimento da busca (reabrir cancela recolher). */
    internal var searchMotionGeneration = 0
    internal var miniBeatView: BeatBarsView? = null
    internal var miniBeatSongId: Long = -1L
    /** Tela de Configurações aberta (1.11.1), para atualizar valores. */
    internal var settingsScreen: SettingsUi.Screen? = null
    internal var settingsRefresh: (() -> Unit)? = null
    internal var storageScreen: SettingsUi.Screen? = null

    internal lateinit var groupHeader: LinearLayout
    internal lateinit var groupTitle: TextView
    internal lateinit var miniPlayerWrap: View
    internal lateinit var miniPlayer: LinearLayout
    internal lateinit var miniProgress: ProgressBar
    internal lateinit var miniTitle: TextView
    internal lateinit var miniArtist: TextView
    internal lateinit var miniCover: ImageView
    internal lateinit var miniPlay: ImageButton
    internal lateinit var miniShuffle: ImageButton
    // 2.9.1: paleta da capa no mini player (sempre que há música,
    // explorando o aplicativo). Sem capa = cores do tema.
    internal var miniPalette: CoverPalette? = null
    internal var miniDisplayedPalette: CoverPalette? = null
    internal var miniPaletteAnimator: android.animation.ValueAnimator? = null
    internal lateinit var newPlaylistButton: Button
    internal lateinit var mixButton: Button
    internal lateinit var newFirstButton: Button
    internal var searchViewRef: EditText? = null
    /** Ícone único do app no topo (2.12.0: só anima ao tocar). */
    internal var appIconWrap: View? = null
    /** Engrenagem do topo: abre o menu, com o selo de não lidas. */
    internal var gearWrap: View? = null

    internal lateinit var songAdapter: SongAdapter
    internal lateinit var groupAdapter: GroupAdapter

    internal val playerListener = object : PlayerManager.Listener {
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
        fitLowScreen()
        PlayerManager.init(this)

        listView = findViewById(R.id.listView)
        setupTabSwipe()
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
                applySortMode(sortBeforeRecent)
            } else {
                sortBeforeRecent = sortMode
                applySortMode(LibrarySort.RECENT)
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
                // Guarda a capa tocada para o player já abrir com ela.
                val tappedCover = (itemView
                    ?.findViewById<ImageView>(R.id.itemCover)
                    ?.drawable as? android.graphics.drawable.BitmapDrawable)
                    ?.bitmap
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
                openPlayer(preview = tappedCover)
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
            // Abrir pelo mini player não reinicia a música.
            if (PlayerManager.currentSong != null) openPlayer()
        }
        miniPlayer.setOnLongClickListener {
            if (PlayerManager.currentSong != null) {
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
        if (AppMenu.takeReopen()) {
            findViewById<View>(android.R.id.content).post { showAppMenu() }
        }
        handleUpdateReadyIntent(intent)
        // 2.3.0/2.9.4: atualização automática no Wi-Fi (verifica,
        // baixa e instala sozinho). O onResume
        // logo em seguida apresenta se já estiver pronta.
        UpdateChecker.setForeground(this)
        UpdateChecker.autoCheckAsync(this, force = false)
    }

    /** Toque na notificação de atualização pronta. */
    internal fun handleUpdateReadyIntent(openIntent: Intent?) {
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

    internal fun checkForUpdates(manual: Boolean) {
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

    internal fun showUpdateDialog(info: UpdateChecker.UpdateInfo) {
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
            // Veio de outra tela com destino: o menu sai da frente.
            AppMenu.close()
            handleLibrarySearchIntent(intent)
            handleNavIntent(intent)
            handleMenuIntent(intent)
            handleUpdateReadyIntent(intent)
        }
    }

    /** Destino vindo da barra do topo de outra tela (Baixar). */
    internal fun handleNavIntent(openIntent: Intent?) {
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

    /** Abre o player sem animação do sistema (ele sobe sozinho). */
    internal fun openPlayer(
        openQueue: Boolean = false,
        preview: android.graphics.Bitmap? = null
    ) {
        // A biblioteca continua visível atrás da gaveta.
        updateMiniPlayer()
        songAdapter.notifyDataSetChanged()
        PlayerSheetMotion.remember(
            if (::miniCover.isInitialized) miniCover else null,
            preview
        )
        val intent = Intent(this, PlayerActivity::class.java)
        if (openQueue) {
            intent.putExtra(PlayerActivity.EXTRA_OPEN_QUEUE, true)
        }
        Anim.startActivityNoTransition(this, intent)
    }

    /**
     * Deslizar de lado troca de aba, na ordem do topo:
     * Músicas, Baixar, Playlists, Artistas. Mede do toque até o
     * soltar, então vale mesmo num celular engasgado.
     */
    private fun setupTabSwipe() {
        var startX = 0f
        var startY = 0f
        var swiping = false
        listView.setOnTouchListener { view, event ->
            val dx = event.x - startX
            val dy = event.y - startY
            val sideways = kotlin.math.abs(dx) > kotlin.math.abs(dy) * 2f
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    swiping = false
                    false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!swiping && openGroup == null && sideways &&
                        kotlin.math.abs(dx) > SolTheme.dp(this, 24)
                    ) {
                        swiping = true
                        // Arraste de lado não pode virar toque na música.
                        cancelListTouch(view, event)
                    }
                    swiping
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val far = openGroup == null && sideways &&
                        kotlin.math.abs(dx) > SolTheme.dp(this, 90)
                    if (far) {
                        if (!swiping) cancelListTouch(view, event)
                        switchTabBySwipe(forward = dx < 0)
                    }
                    swiping || far
                }
                else -> swiping
            }
        }
    }

    private fun cancelListTouch(view: View, event: android.view.MotionEvent) {
        val cancel = android.view.MotionEvent.obtain(event)
        cancel.action = android.view.MotionEvent.ACTION_CANCEL
        view.onTouchEvent(cancel)
        cancel.recycle()
    }

    private fun switchTabBySwipe(forward: Boolean) {
        val order = listOf(
            NavDest.MUSICAS, NavDest.BAIXAR,
            NavDest.PLAYLISTS, NavDest.ARTISTAS
        )
        val next = order.getOrNull(
            order.indexOf(currentDest()) + if (forward) 1 else -1
        ) ?: return
        when (next) {
            NavDest.BAIXAR -> TopNav.goDownload(this, currentDest())
            NavDest.PLAYLISTS -> selectTab(Tab.PLAYLISTS)
            NavDest.ARTISTAS -> selectTab(Tab.ARTISTS)
            NavDest.MUSICAS -> selectTab(Tab.SONGS)
        }
    }

    /** Conteúdo da lista deslizando na direção da navegação. */
    internal fun animateListMotion(direction: Int, slideDp: Int = 26) {
        if (!::listView.isInitialized) return
        val target = if (emptyContainer.visibility == View.VISIBLE) {
            emptyContainer
        } else {
            listView
        }
        Anim.contentSwap(target, direction, slideDp)
    }

    internal fun currentDest(): NavDest = when (currentTab) {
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
    internal fun refreshTopNav() {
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
    internal fun setSearchExpanded(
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
    internal fun handleLibrarySearchIntent(openIntent: Intent?) {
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
        updateMiniPlayer()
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
    }

    // Do início ao fim da visibilidade: atrás do player a lista e
    // o mini player seguem a música.
    override fun onStart() {
        super.onStart()
        PlayerManager.addListener(playerListener)
    }

    override fun onStop() {
        PlayerManager.removeListener(playerListener)
        super.onStop()
    }

    internal fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    internal fun checkPermissionAndLoad() {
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
    internal fun hidePermissionButtons() {
        if (!::emptyContainer.isInitialized) return
        emptyContainer.findViewWithTag<View>("permButton")
            ?.visibility = View.GONE
        emptyContainer.findViewWithTag<View>("permSettings")
            ?.visibility = View.GONE
    }

    internal fun showPermissionEmptyState() {
        emptyContainer.visibility = View.VISIBLE
        listView.visibility = View.GONE
        findViewById<android.widget.TextView>(R.id.emptyView)?.text =
            "O Multiplayer precisa de permissão para ver as " +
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
    internal var fetchingMissingLyrics = false

    /**
     * 2.11.0: lote leve de letras para musicas ja baixadas sem
     * letra sincronizada salva. Segundo plano, sem travar a tela;
     * resultado no Ultimo log e num aviso ao terminar.
     */
    internal fun fetchMissingLyrics() {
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

    internal fun loadSongs() {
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
    internal fun tabMotionIndex(tab: Tab): Int = when (tab) {
        Tab.SONGS -> 0
        Tab.FAVORITES -> 1
        Tab.RECENTS -> 2
        Tab.PLAYLISTS -> 3
        Tab.ARTISTS -> 4
    }

    internal fun selectTab(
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
                tabScroll[tab]?.let { (pos, _) ->
                    listView.post {
                        // A grade do Android fecha o app com
                        // setSelectionFromTop em modo toque; e lista
                        // vazia guarda posição -1.
                        listView.setSelection(pos.coerceAtLeast(0))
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

    internal fun matchesSearch(song: Song): Boolean =
        // 2.14.0: sem acento/caixa e incluindo a pasta/canal —
        // "musica" acha "Música" e o nome do canal acha a música.
        LibraryOps.matchesLibrarySearch(song, searchQuery)

    internal fun sortedSongs(list: List<Song>): List<Song> =
        sortLibrarySongs(list, sortMode)

    /** Troca a ordenação, persiste e reflete no filtro rápido (45). */
    internal fun applySortMode(mode: LibrarySort) {
        sortMode = mode
        SolSettings.setSortMode(this, mode)
        updateNewFirstButton()
        refreshList()
        animateListMotion(direction = 0)
    }

    internal fun updateNewFirstButton() {
        if (!::newFirstButton.isInitialized) return
        val active = sortMode == LibrarySort.RECENT
        NeoUi.styleChip(newFirstButton, active)
        newFirstButton.text = if (active) "✓ Novas primeiro" else "Novas primeiro"
    }

    /** Mix inteligente (18): mais tocadas + novas + esquecidas. */
    internal fun playSmartMix() {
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
    internal fun visibleSongs(): List<Song> {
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

    internal fun currentSongList(): List<Song> {
        val group = openGroup
        if (group != null) {
            val filtered = group.songs.filter { matchesSearch(it) }
            return if (group.preserveOrder) filtered else sortedSongs(filtered)
        }
        return visibleSongs()
    }

    internal fun showSortDialog(onDone: () -> Unit = {}) {
        val modes = LibrarySort.values()
        val items = modes.map { it.label }
        val checked = modes.indexOf(sortMode).coerceAtLeast(0)
        HelpUi.choiceDialog(
            this, getString(R.string.sort), "ordenar", items, checked
        ) { which ->
            if (modes[which] != LibrarySort.RECENT) {
                sortBeforeRecent = modes[which]
            }
            applySortMode(modes[which])
            onDone()
        }
    }

    /** Celular deitado: pouca altura. */
    private fun lowScreen(): Boolean =
        resources.configuration.screenHeightDp < 480

    /**
     * Deitado, as abas sobem para a linha do ícone e os atalhos
     * saem, sobrando altura para a capa aparecer inteira.
     */
    private fun fitLowScreen() {
        if (!lowScreen()) return
        val brand = findViewById<View>(R.id.brandView)
        val tabs = findViewById<View>(R.id.topNavWrap)
        val header = brand.parent as LinearLayout
        val position = header.indexOfChild(brand)
        brand.visibility = View.GONE
        (tabs.parent as ViewGroup).removeView(tabs)
        header.addView(tabs, position, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply {
            marginStart = SolTheme.dp(this@MainActivity, 10)
            marginEnd = SolTheme.dp(this@MainActivity, 6)
        })
        findViewById<View>(R.id.libraryShortcutsScroll).apply {
            layoutParams = (layoutParams as LinearLayout.LayoutParams)
                .apply { height = 0; topMargin = 0 }
        }
    }

    internal fun showSongs(songs: List<Song>, applySort: Boolean = true) {
        // Grade só para músicas: 2 colunas em pé, mais com ele deitado.
        listView.numColumns = if (SolTheme.appearance.grid) {
            val metrics = resources.displayMetrics
            GridCellOps.columns(
                metrics.widthPixels / metrics.density, lowScreen()
            )
        } else {
            1
        }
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

    internal fun updateAdapterState() {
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
    internal fun updateLibrarySection() {
        // Nada a atualizar: topo compacto fixo.
    }

    internal fun showGroups(groups: List<GroupItem>) {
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

    internal fun refreshList() {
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
    internal fun buildGroupHeaderActions(group: GroupItem) {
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

    internal fun showCreatePlaylistDialog() {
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
    internal fun refreshAppIcon() {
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
    internal fun refreshAppIconBadge() {
        GearButton.refresh(this, gearWrap)
    }

    /** Recolore os elementos XML com a cor do tema. */
    internal fun applyThemeColors() {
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
    companion object {
        const val EXTRA_MENU_ACTION =
            "com.sol.player.extra.DRAWER_ACTION"
        internal const val REQUEST_EXPORT_BACKUP = 4101
        internal const val REQUEST_IMPORT_BACKUP = 4102
        internal const val REQUEST_DELETE_WRITE = 4103
        internal const val REQUEST_DELETE_CONSENT = 4104
        internal const val REQUEST_PICK_COVER = 4105
        internal const val REQUEST_EDIT_CONSENT = 4106
        internal const val REQUEST_EXPORT_ZIP = 4107
        internal const val REQUEST_AUTO_BACKUP_FOLDER = 4108
        internal const val REQUEST_STORAGE_DELETE = 4109
        /** Temporário da rotação do backup automático (2.16.2). */
        internal const val AUTO_BACKUP_TEMP_NAME =
            "guren-player-backup.tmp.json"
    }

    internal fun updateMiniPlayer() {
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
    internal fun updateMiniBeat(song: Song) {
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
    internal fun refreshMusicalAppColors() {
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
    internal fun applyMiniPaletteColors() {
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
