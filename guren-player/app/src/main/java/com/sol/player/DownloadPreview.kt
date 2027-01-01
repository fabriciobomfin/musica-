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
 * Seleção e prévia antes de baixar.
 * Parte de [DownloadActivity], separada por assunto.
 */

internal fun DownloadActivity.loadThumbnail(item: VideoItem, imageView: ImageView) {
    imageView.tag = item.videoId
    // 2.0.0: decode no tamanho do layout (lista/grade pequena
    // não precisa de 480px; cards grandes mantêm 480).
    val target = if (dl.layout == DownloadAppearance.LAYOUT_CARDS ||
        dl.thumbSize == DownloadAppearance.THUMB_ENORME
    ) 480 else 320
    val key = item.videoId + "@" + target
    val cached = thumbCache.get(key)
        ?: if (target < 480) thumbCache.get(item.videoId + "@480")
        else null
    if (cached != null) {
        imageView.setImageBitmap(cached)
        return
    }
    imageView.setImageBitmap(null)
    val waiters = thumbWaiters.getOrPut(key) { mutableListOf() }
    synchronized(waiters) {
        waiters.add(imageView)
        if (waiters.size > 1) return
    }
    thumbExecutor.execute {
        var bitmap: Bitmap? = null
        try {
            val bytes = YouTubeClient.downloadBytes(item.thumbnailUrl)
            if (bytes != null) bitmap = decodeSampled(bytes, target)
            if (bitmap != null) thumbCache.put(key, bitmap)
        } finally {
            val done = thumbWaiters.remove(key)
            val bmp = bitmap
            if (bmp != null && done != null) {
                mainHandler.post {
                    synchronized(done) {
                        for (view in done) {
                            if (view.tag == item.videoId) {
                                view.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ selecao

internal fun DownloadActivity.toggleSelected(row: ChannelVideo) {
    val videoId = row.video.videoId
    if (selectedIds.add(videoId)) {
        selectedOwners[videoId] = row
    } else {
        selectedIds.remove(videoId)
        selectedOwners.remove(videoId)
    }
    updateSelectionUi()
    adapter.notifyDataSetChanged()
}

internal fun DownloadActivity.updateSelectionUi() {
    selectionCount.text = if (selectedIds.size == 1) "1 vídeo selecionado"
    else "${selectedIds.size} vídeos selecionados"
}

// ------------------------------------------------------------------ acoes

// ------------------------------------------------------------------ prévia (46)

/**
 * Ouvir antes de baixar: resolve o stream em thread e toca num
 * MediaPlayer próprio e descartável. Só nasce no toque em Ouvir,
 * pausa a biblioteca e não entra em recentes/estatísticas.
 * Tocar de novo no mesmo vídeo pausa/continua.
 */
/** Para e libera o player da prévia; [keepRow] mantém a barra. */
internal fun DownloadActivity.releasePreviewPlayer(keepRow: Boolean = false) {
    previewGeneration++
    val player = previewPlayer
    previewPlayer = null
    if (player != null) {
        try { player.stop() } catch (ignored: Throwable) { }
        try { player.release() } catch (ignored: Throwable) { }
    }
    previewLoading = false
    previewPrepared = false
    previewPlaying = false
    previewCompleted = false
    if (!keepRow) previewError = false
}
