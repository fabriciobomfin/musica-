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
import com.sol.player.DownloadActivity.Companion.REQUEST_STORAGE

/**
 * Colar links, playlists e iniciar downloads.
 * Parte de [DownloadActivity], separada por assunto.
 */

internal fun DownloadActivity.openInYouTube(videoId: String) {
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

internal fun DownloadActivity.showPasteLinkDialog() {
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
        addView(TextView(this@showPasteLinkDialog).apply {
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
internal fun DownloadActivity.handlePastedLinks(text: String, isAudio: Boolean) {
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
internal fun DownloadActivity.handlePlaylistLink(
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

internal fun DownloadActivity.showPlaylistConfirm(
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
                NeoUi.pill(this@showPlaylistConfirm, false, accent, surface2)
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

internal fun DownloadActivity.enqueuePlaylist(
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

internal fun DownloadActivity.startPastedBatch(videoIds: List<String>, isAudio: Boolean) {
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

internal fun DownloadActivity.handlePastedLink(text: String, isAudio: Boolean) {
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

internal fun DownloadActivity.withStoragePermission(action: () -> Unit) {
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

internal fun DownloadActivity.startSingle(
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

internal fun DownloadActivity.startBatch(isAudio: Boolean) {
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
    changeSelectionMode(false)
    withStoragePermission {
        enqueueDownloads(
            pending, extraNote = skippedByRulesNote(skipped)
        )
    }
}

// ------------------------------------------------------------------ diagnóstico
