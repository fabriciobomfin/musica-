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
 * Atualização pela rede e conferência do que já foi baixado.
 * Parte de [DownloadActivity], separada por assunto.
 */

internal fun DownloadActivity.refreshFromNetwork(manual: Boolean = false) {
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
internal fun DownloadActivity.refreshDownloadedState() {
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
                MusicRepository.loadSongs(this@refreshDownloadedState)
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
internal fun DownloadActivity.knownVideosForReconcile(): List<KnownVideo> {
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
internal fun DownloadActivity.queryMediaInventory(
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
internal fun DownloadActivity.isAlreadyDownloaded(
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
internal fun DownloadActivity.equivalentInLibrary(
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
