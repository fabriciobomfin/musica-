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
 * Canais salvos: adicionar, renomear, regras e remover.
 * Parte de [DownloadActivity], separada por assunto.
 */

internal fun DownloadActivity.downloadNewVideos() {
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

internal fun DownloadActivity.rebuildChannelChips() {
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

internal fun DownloadActivity.rebuildChannelChipsInternal() {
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
                    NeoUi.ring(this@rebuildChannelChipsInternal, accent, 3f)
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
            else NeoUi.pill(this@rebuildChannelChipsInternal, false, accent, surface2)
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
            val circle = LinearLayout(this@rebuildChannelChipsInternal).apply {
                gravity = Gravity.CENTER
                background = NeoUi.circle(
                    this@rebuildChannelChipsInternal, false, accent, surface2
                )
                addView(ImageView(this@rebuildChannelChipsInternal).apply {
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
            addView(ImageView(this@rebuildChannelChipsInternal).apply {
                setImageResource(R.drawable.ic_plus)
                setColorFilter(accent)
            }, LinearLayout.LayoutParams(dp(18), dp(18)))
        }
        addView(TextView(this@rebuildChannelChipsInternal).apply {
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

internal fun DownloadActivity.loadChannelAvatar(channel: ChannelInfo, imageView: ImageView) {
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
internal fun DownloadActivity.decodeSampled(bytes: ByteArray, targetWidth: Int): Bitmap? {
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

internal fun DownloadActivity.selectChannel(channel: ChannelInfo) {
    if (youtubeMode) setYoutubeMode(false)
    if (activeChannel?.id == channel.id) {
        if (searchAllChannels) setSearchScope(false)
        return
    }
    if (searchAllChannels) setSearchScope(false)
    activeChannel = channel
    store.setActiveChannelId(channel.id)
    changeSelectionMode(false)
    rebuildChannelChips()
    loadActiveChannel(refresh = true)
    animateDownloadList(direction = 0)
}

internal fun DownloadActivity.loadActiveChannel(refresh: Boolean) {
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
internal fun DownloadActivity.showChannelOptions(channel: ChannelInfo) {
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
internal fun DownloadActivity.showChannelRulesDialog(channel: ChannelInfo) {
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
                NeoUi.pill(this@showChannelRulesDialog, false, accent, surface2)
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
internal fun DownloadActivity.showChannelPanel() {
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
            MusicRepository.loadSongs(this@showChannelPanel)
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
            lastPlayedBySong = LastPlayedStore.all(this@showChannelPanel),
            autoDownloadIds = NewVideoStore(this@showChannelPanel)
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

internal fun DownloadActivity.channelPanelCard(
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
            NewVideoStore(this@channelPanelCard)
                .setAutoDownload(channel.id, enabled)
            if (enabled) {
                NewVideoChecker.checkAsync(this@channelPanelCard, force = true)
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

internal fun DownloadActivity.showEditChannelNameDialog(channel: ChannelInfo) {
    val input = SolTheme.input(this, "Nome do canal").apply {
        setText(channel.displayName)
        setSelection(text.length)
    }
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(input)
        addView(TextView(this@showEditChannelNameDialog).apply {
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
internal fun DownloadActivity.fixGenericChannelNames() {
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
internal fun DownloadActivity.remapResultChannels() {
    fun remap(row: ChannelVideo): ChannelVideo =
        channels.firstOrNull { it.id == row.channel.id }
            ?.let { row.copy(channel = it) } ?: row
    allResults = allResults.map { remap(it) }
    for ((videoId, row) in selectedOwners.toMap()) {
        selectedOwners[videoId] = remap(row)
    }
    if (searchAllChannels) refreshList()
}

internal fun DownloadActivity.confirmRemoveChannel(channel: ChannelInfo) {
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

internal fun DownloadActivity.showAddChannelDialog() {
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
        addView(TextView(this@showAddChannelDialog).apply {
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

internal fun DownloadActivity.resolveAndConfirmChannel(rawInput: String) {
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

internal fun DownloadActivity.confirmAddChannel(channel: ChannelInfo) {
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
