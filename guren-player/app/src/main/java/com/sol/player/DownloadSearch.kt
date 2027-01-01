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
 * Busca no YouTube e em todos os canais.
 * Parte de [DownloadActivity], separada por assunto.
 */

internal fun DownloadActivity.setYoutubeMode(on: Boolean) {
    if (youtubeMode == on) return
    youtubeMode = on
    changeSelectionMode(false)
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

internal fun DownloadActivity.ytStatusText(count: Int): String = when {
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

internal fun DownloadActivity.runYouTubeSearch(recordHistory: Boolean = false) {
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

internal fun DownloadActivity.loadMoreYouTube() {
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

internal fun DownloadActivity.ytRecentSearches(): List<String> =
    getSharedPreferences("youtube_search", android.content.Context.MODE_PRIVATE)
        .getString("recent", "")
        ?.split("\n")
        ?.map { it.trim() }
        ?.filter { it.isNotBlank() }
        ?: emptyList()

internal fun DownloadActivity.saveYtRecentSearch(term: String) {
    val updated = recentSearchAfter(
        ytRecentSearches(), term, record = true
    )
    persistYtRecentSearches(updated)
}

internal fun DownloadActivity.persistYtRecentSearches(terms: List<String>) {
    getSharedPreferences("youtube_search", android.content.Context.MODE_PRIVATE).edit()
        .putString("recent", terms.joinToString("\n"))
        .apply()
    rebuildYtHistoryChips()
}

/** 1.13.1: segurar um chip do histórico: excluir / limpar tudo. */
internal fun DownloadActivity.showYtHistoryOptions(term: String) {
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

internal fun DownloadActivity.runAllChannelSearch(forceRefresh: Boolean = false) {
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
