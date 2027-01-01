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
 * Último log, teste de conexão e mensagens.
 * Parte de [DownloadActivity], separada por assunto.
 */

internal fun DownloadActivity.copyToClipboard(label: String, text: String) {
    try {
        val clipboard =
            getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        toast("Copiado ✓ Cola onde quiser (ex.: mandar pro Sol).")
    } catch (t: Throwable) {
        toast("Não consegui copiar.")
    }
}

internal fun DownloadActivity.showLastLog() {
    if (isFinishing || isDestroyed) return
    val text = DownloadLog.lastLog(applicationContext)
        .ifBlank { "Nenhuma tentativa registrada ainda. Baixe algo ou toque em Testar conexão." }
    showCopyableDialog("Último log", text)
}

internal fun DownloadActivity.showCopyableDialog(title: String, text: String) {
    if (isFinishing || isDestroyed) return
    val textView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(textPrimary)
        setTextIsSelectable(true)
        setPadding(dp(20), dp(12), dp(20), dp(12))
    }
    val scroll = android.widget.ScrollView(this).apply { addView(textView) }
    AlertDialog.Builder(this)
        .setTitle(title)
        .setView(scroll)
        .setPositiveButton("Copiar") { _, _ -> copyToClipboard(title, text) }
        .setNegativeButton("Fechar", null)
        .showMotion()
}

/**
 * Teste de conexão passo a passo (background): resolver canal, listar
 * vídeos, extrair vídeo conhecido com PO token e probe de 1 byte além
 * de 1 MiB. Resultado visível, selecionável e copiável.
 */
internal fun DownloadActivity.runConnectionTest() {
    if (isFinishing || isDestroyed) return
    val textView = TextView(this).apply {
        text = "Testando…"
        textSize = 13f
        setTextColor(textPrimary)
        setTextIsSelectable(true)
        setPadding(dp(20), dp(12), dp(20), dp(12))
    }
    val scroll = android.widget.ScrollView(this).apply { addView(textView) }
    val dialog = AlertDialog.Builder(this)
        .setTitle("Testar conexão")
        .setView(scroll)
        .setPositiveButton("Copiar", null)
        .setNegativeButton("Fechar", null)
        .showMotion()
    // Copiar sem fechar o diálogo.
    dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
        copyToClipboard("Teste de conexão Guren Player", textView.text.toString())
    }

    DownloadLog.begin("Teste de conexão")
    netExecutor.execute {
        val lines = ArrayList<String>()
        fun step(line: String) {
            lines.add(line)
            DownloadLog.log(line)
            val snapshot = lines.joinToString("\n")
            mainHandler.post {
                if (!isFinishing && !isDestroyed) textView.text = snapshot
            }
        }
        step("Guren Player — teste de conexão")

        // (1) Resolver canal UNIONZ
        var channelId = ChannelInfo.UNIONZ.id
        try {
            val channel = YouTubeClient.resolveChannel(
                ChannelInput.ByHandle("@unionzgeekmusic")
            )
            channelId = channel.id
            step("1) Resolver canal @unionzgeekmusic: OK — ${channel.displayName} (${channel.id})")
        } catch (t: Throwable) {
            step(
                "1) Resolver canal @unionzgeekmusic: ERRO " +
                    "[${t.javaClass.simpleName}] ${t.message}"
            )
        }

        // (2) Listar vídeos do canal
        try {
            val videos = YouTubeClient.fetchChannelVideos(channelId)
            step(
                "2) Listar vídeos do canal: OK — ${videos.size} vídeos" +
                    (videos.firstOrNull()?.let { "; primeiro: ${it.title}" } ?: "")
            )
        } catch (t: Throwable) {
            step(
                "2) Listar vídeos do canal: ERRO " +
                    "[${t.javaClass.simpleName}] ${t.message}"
            )
        }

        // (3) Extrair vídeo conhecido pelo extractor (com PO token)
        var player: PlayerData? = null
        try {
            player = NewPipeSupport.fetchPlayerInfo(
                "566t18zsoC8", applicationContext
            )
            step(
                "3) Extrair Geek Aleatório (566t18zsoC8): OK — " +
                    "${player.formats.size} formatos, canal ${player.author}; " +
                    "PO token: ${NewPipeSupport.poTokenStatus()}"
            )
        } catch (t: Throwable) {
            step(
                "3) Extrair Geek Aleatório (566t18zsoC8): ERRO " +
                    "[${t.javaClass.simpleName}] ${t.message}; " +
                    "PO token: ${NewPipeSupport.poTokenStatus()}"
            )
        }

        // (4) Probe 1 byte além de 1 MiB no formato de áudio
        val audio = player?.formats
            ?.filter { it.isAudio && !it.muxed }
            ?.maxByOrNull { it.bitrate }
            ?: player?.formats?.firstOrNull()
        if (audio == null) {
            step("4) Probe de áudio (1 byte além de 1 MiB): PULADO — sem formato da etapa 3")
        } else {
            try {
                val code = YouTubeClient.probeUrl(
                    audio.url,
                    audio.userAgent.ifBlank { player?.userAgent ?: "" },
                    audio.contentLength
                )
                val verdict = when {
                    code == -1 -> "ERRO sem conexão (offline?)"
                    YouTubeClient.probePassed(code, audio.contentLength) ->
                        "OK — servidor liberou além de 1 MiB"
                    else -> "ERRO — servidor recusou"
                }
                step(
                    "4) Probe de áudio (1 byte além de 1 MiB, itag ${audio.itag}): " +
                        "$verdict (HTTP $code)"
                )
            } catch (t: Throwable) {
                step(
                    "4) Probe de áudio: ERRO " +
                        "[${t.javaClass.simpleName}] ${t.message}"
                )
            }
        }
        step("Fim do teste. Toque em Copiar para mandar esse resultado.")
    }
}

internal fun DownloadActivity.showSimpleError(message: String) {
    if (isFinishing || isDestroyed) return
    AlertDialog.Builder(this)
        .setTitle("Não deu certo")
        .setMessage(message)
        .setPositiveButton("Beleza", null)
        .showMotion()
}

internal fun DownloadActivity.toast(message: String) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
