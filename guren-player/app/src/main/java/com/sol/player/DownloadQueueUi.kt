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
 * Faixa de progresso, fila, menu e aparência da área Baixar.
 * Parte de [DownloadActivity], separada por assunto.
 */

/** Cartão do canal em destaque (opção da Aparência do Baixar). */
internal fun DownloadActivity.buildBannerCard(): View {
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
internal fun DownloadActivity.updateBannerCard() {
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

internal fun DownloadActivity.openStreamPlayer(row: ChannelVideo) {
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
internal fun DownloadActivity.queueSummaryText(): String {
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
internal fun DownloadActivity.showQueueDialog() {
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
internal fun DownloadActivity.showAppMenu() {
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

internal fun DownloadActivity.showDownloadAppearance(onDone: () -> Unit = {}) {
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
internal fun DownloadActivity.showDownloadOptions() {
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
            changeSelectionMode(true)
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
internal fun DownloadActivity.showQualityChooser(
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
