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
 * Montagem da tela Baixar.
 * Parte de [DownloadActivity], separada por assunto.
 */

internal fun DownloadActivity.buildLayoutSafe(): View {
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

internal fun DownloadActivity.onThemeRenderFailure(t: Throwable, where: String) {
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

internal fun DownloadActivity.minimalFallbackView(): View {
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

internal fun DownloadActivity.buildLayout(): View {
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
                TopNav.goLibrary(this@buildLayout, NavDest.MUSICAS)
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
            View(this@buildLayout).apply {
                background = NeoUi.pill(
                    this@buildLayout, true, accent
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
        addView(TextView(this@buildLayout).apply {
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
            this@buildLayout, false, accent, surface2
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
                        this@buildLayout, helpKey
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
        adapter = this@buildLayout.adapter
        setOnItemClickListener { _, _, position, _ ->
            val row = this@buildLayout.adapter.getItem(position)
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
                val row = this@buildLayout.adapter.getItem(position)
                changeSelectionMode(true)
                selectedIds.add(row.video.videoId)
                selectedOwners[row.video.videoId] = row
                updateSelectionUi()
                this@buildLayout.adapter.notifyDataSetChanged()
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
        background = NeoUi.pill(this@buildLayout, false, accent, surface2)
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
                changeSelectionMode(false)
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
