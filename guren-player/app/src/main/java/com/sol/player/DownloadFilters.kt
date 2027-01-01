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
 * Pendências, filtros, ordenação e lista de vídeos.
 * Parte de [DownloadActivity], separada por assunto.
 */

internal fun DownloadActivity.setStatus(text: String) {
    mainHandler.post { statusText.text = text }
}

// ---------- Só Wi-Fi + fila pendente (1.5.0) ----------
internal fun DownloadActivity.isOnWifi(): Boolean {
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

internal fun DownloadActivity.wifiBlocked(): Boolean =
    WifiPolicy.shouldBlock(SolSettings.wifiOnly(this), isOnWifi())

internal fun DownloadActivity.currentAudioQuality(): String = SolSettings.audioQuality(this)

internal fun DownloadActivity.currentVideoQuality(): Int = SolSettings.videoQuality(this)

internal fun DownloadActivity.rulesForChannel(channelId: String): ChannelRules =
    ChannelRulesStore(this).rulesFor(channelId)

/**
 * Formato do lote DESTE canal (49): a regra do canal manda
 * ("video" -> MP4, "audio" -> MP3); sem regra, vale [fallback]
 * (a escolha da tela / o padrão do Baixar novos).
 */
internal fun DownloadActivity.preferredIsAudio(channel: ChannelInfo?, fallback: Boolean): Boolean {
    if (channel == null) return fallback
    return when (rulesForChannel(channel.id).preferredFormat) {
        "video" -> false
        "audio" -> true
        else -> fallback
    }
}

/** "3 pulado(s) pelas regras: 2 Short, 1 mais de 10 min" ou "". */
internal fun DownloadActivity.skippedByRulesNote(
    skipped: List<Pair<VideoItem, String>>
): String {
    if (skipped.isEmpty()) return ""
    val byReason = skipped.groupingBy { it.second }.eachCount()
        .entries.sortedByDescending { it.value }
        .joinToString(", ") { "${it.value} ${it.key}" }
    return "${skipped.size} pulado(s) pelas regras do canal: $byReason."
}

internal fun DownloadActivity.pendingFor(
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

internal fun DownloadActivity.resumePending() {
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
internal fun DownloadActivity.enqueueDownloads(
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

internal fun DownloadActivity.setListFilter(filter: DownloadListFilter) {
    if (listFilter == filter) return
    listFilter = filter
    getSharedPreferences("download_list", android.content.Context.MODE_PRIVATE).edit()
        .putString("filter", filter.name).apply()
    updateFilterButtons()
    refreshList()
}

internal fun DownloadActivity.toggleListSort() {
    listSort = if (listSort == DownloadListSort.RECENTES) {
        DownloadListSort.MAIS_VISTOS
    } else {
        DownloadListSort.RECENTES
    }
    getSharedPreferences("download_list", android.content.Context.MODE_PRIVATE).edit()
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
internal fun DownloadActivity.setHideShorts(on: Boolean) {
    if (hideShorts == on) return
    hideShorts = on
    getSharedPreferences("download_list", android.content.Context.MODE_PRIVATE).edit()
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
internal fun DownloadActivity.updateShortsChips() {
    fun style(button: Button?) {
        if (button == null) return
        button.text = if (hideShorts) "✓ Sem Shorts" else "Sem Shorts"
        button.background = if (hideShorts) {
            dlPill()
        } else {
            NeoUi.pill(this@updateShortsChips, false, accent, surface2)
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

/** Vídeo novo (selo NOVO) da linha, nos dois modos de busca. */
internal fun DownloadActivity.isNewRow(row: ChannelVideo): Boolean =
    if (youtubeMode) {
        false
    } else if (searchAllChannels) {
        newIdsByChannel[row.channel.id]
            ?.contains(row.video.videoId) == true
    } else {
        newVideoIdsSession.contains(row.video.videoId)
    }

internal fun DownloadActivity.refreshPendingKeys() {
    pendingKeys = try {
        pendingStore.load().map { it.videoId to it.isAudio }.toSet()
    } catch (ignored: Throwable) {
        emptySet()
    }
}

internal fun DownloadActivity.visibleVideos(): List<VideoItem> =
    if (filterText.isBlank()) allVideos
    else allVideos.filter { it.title.lowercase().contains(filterText) }

/**
 * Linhas visíveis com canal dono (modo Todos ou canal atual),
 * já com o filtro rápido e a ordenação da 1.11.2 aplicados.
 * A seleção em lote ("Todos") usa esta mesma lista: marca só
 * o que está visível no filtro.
 */
internal fun DownloadActivity.visibleRows(): List<ChannelVideo> {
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

internal fun DownloadActivity.refreshList() {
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
