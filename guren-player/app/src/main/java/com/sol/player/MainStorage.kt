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
import com.sol.player.MainActivity.Companion.REQUEST_DELETE_WRITE
import com.sol.player.MainActivity.Companion.REQUEST_STORAGE_DELETE

/**
 * Tela de armazenamento: inventário, exclusão e conversão.
 * Parte de [MainActivity], separada por assunto.
 */

internal fun MainActivity.queryStorageEntries(): List<StorageEntry> {
    val result = ArrayList<StorageEntry>()
    for (isAudio in listOf(true, false)) {
        try {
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
            val selection = if (isAudio) {
                MediaStore.Audio.Media.IS_MUSIC + " != 0"
            } else {
                null
            }
            contentResolver.query(
                collection, projection, selection, null, null
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndex(
                    MediaStore.MediaColumns._ID
                )
                val nameIndex = cursor.getColumnIndex(
                    MediaStore.MediaColumns.DISPLAY_NAME
                )
                val titleIndex = cursor.getColumnIndex(
                    MediaStore.MediaColumns.TITLE
                )
                val sizeIndex = cursor.getColumnIndex(
                    MediaStore.MediaColumns.SIZE
                )
                val pathIndex = cursor.getColumnIndex(pathColumn)
                while (cursor.moveToNext()) {
                    val name = if (nameIndex >= 0) {
                        cursor.getString(nameIndex)
                    } else null
                    if (name.isNullOrBlank()) continue
                    val rawPath = if (pathIndex >= 0) {
                        cursor.getString(pathIndex) ?: ""
                    } else ""
                    val relativePath =
                        if (Build.VERSION.SDK_INT >= 29) {
                            rawPath
                        } else {
                            val parts = rawPath.replace('\\', '/')
                                .split('/')
                                .filter { it.isNotBlank() }
                            val rootIndex = parts.indexOfLast {
                                it.equals("Music", true) ||
                                    it.equals("Movies", true)
                            }
                            if (rootIndex >= 0 &&
                                rootIndex < parts.size - 1
                            ) {
                                parts.subList(
                                    rootIndex, parts.size - 1
                                ).joinToString("/")
                            } else {
                                parts.dropLast(1).takeLast(2)
                                    .joinToString("/")
                            }
                        }
                    val id = if (idIndex >= 0) {
                        cursor.getLong(idIndex)
                    } else 0L
                    result.add(
                        StorageEntry(
                            displayName = name,
                            relativePath = relativePath,
                            isAudio = isAudio,
                            sizeBytes = if (sizeIndex >= 0) {
                                cursor.getLong(sizeIndex)
                            } else 0L,
                            uri = if (id > 0) {
                                ContentUris.withAppendedId(
                                    collection, id
                                ).toString()
                            } else "",
                            title = if (titleIndex >= 0) {
                                cursor.getString(titleIndex) ?: ""
                            } else ""
                        )
                    )
                }
            }
        } catch (ignored: Exception) {
            // Formato sem inventário: segue com o outro.
        }
    }
    return result
}

internal fun MainActivity.showStorage() {
    val progress = AlertDialog.Builder(this)
        .setTitle("Armazenamento")
        .setMessage("Somando áudios e vídeos…")
        .setCancelable(false)
        .showMotion()
    Thread {
        val entries = queryStorageEntries()
        runOnUiThread {
            progress.dismiss()
            if (isFinishing || isDestroyed) return@runOnUiThread
            showStorageDialog(entries)
        }
    }.start()
}

internal fun MainActivity.storageBaseName(entry: StorageEntry): String =
    entry.displayName.substringBeforeLast('.', entry.displayName)
        .replace(Regex("""\s*\(\d+\)\s*$"""), "").trim()

internal fun MainActivity.recordForEntry(
    entry: StorageEntry,
    records: List<DownloadedRecord>
): DownloadedRecord? = records.firstOrNull {
    it.isAudio == entry.isAudio &&
        ((it.uri.isNotBlank() && it.uri == entry.uri) ||
            (it.fileName.isNotBlank() &&
                it.fileName.equals(entry.displayName, true) &&
                (it.relativePath.isBlank() ||
                    DownloadedReconciler.normalizePath(it.relativePath)
                        .substringAfterLast('/') ==
                        DownloadedReconciler.normalizeName(
                            entry.folderName
                        ))))
}

/** MP3 equivalente de um vídeo: mesmo vídeo baixado ou mesmo nome/pasta. */
internal fun MainActivity.equivalentAudioFor(
    video: StorageEntry,
    entries: List<StorageEntry>,
    records: List<DownloadedRecord>
): StorageEntry? {
    val audios = entries.filter { it.isAudio }
    val videoRecord = recordForEntry(video, records)
    if (videoRecord != null) {
        val audioRecord = records.firstOrNull {
            it.isAudio && it.videoId == videoRecord.videoId
        }
        if (audioRecord != null) {
            audios.firstOrNull {
                (audioRecord.uri.isNotBlank() &&
                    it.uri == audioRecord.uri) ||
                    (audioRecord.fileName.isNotBlank() &&
                        it.displayName.equals(
                            audioRecord.fileName, true
                        ))
            }?.let { return it }
        }
    }
    val folder = normalizeForMatch(video.folderName)
    val base = normalizeForMatch(storageBaseName(video))
    val title = normalizeForMatch(video.title)
    return audios.firstOrNull { audio ->
        normalizeForMatch(audio.folderName) == folder &&
            (normalizeForMatch(storageBaseName(audio)) == base ||
                (title.isNotBlank() &&
                    normalizeForMatch(audio.title) == title))
    }
}

internal fun MainActivity.showStorageDialog(entries: List<StorageEntry>) {
    val audios = entries.filter { it.isAudio }
    val videos = entries.filter { !it.isAudio }
    val audioBytes = audios.sumOf { it.sizeBytes }
    val videoBytes = videos.sumOf { it.sizeBytes }
    val records = try {
        DownloadStore(this).downloadedRecords()
    } catch (ignored: Exception) {
        emptyList()
    }
    val equivalentByVideo = videos.associateWith {
        equivalentAudioFor(it, entries, records)
    }
    val videosWithAudio = videos.filter {
        equivalentByVideo[it] != null
    }
    val videosWithoutAudio = videos.filter {
        equivalentByVideo[it] == null
    }

    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            SolTheme.dp(this@showStorageDialog, 20),
            SolTheme.dp(this@showStorageDialog, 8),
            SolTheme.dp(this@showStorageDialog, 20), 0
        )
    }
    fun section(label: String) {
        container.addView(SolTheme.body(this, label, 15f, true).apply {
            setPadding(0, SolTheme.dp(this@showStorageDialog, 18), 0,
                SolTheme.dp(this@showStorageDialog, 4))
        })
    }
    fun caption(text: String) {
        container.addView(SolTheme.caption(this, text, 13f).apply {
            setLineSpacing(0f, 1.35f)
        })
    }
    fun actionButton(label: String, action: () -> Unit) {
        container.addView(
            SolTheme.secondaryButton(this, label, false, action),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@showStorageDialog, 8) }
        )
    }

    HelpUi.headerRow(this, container, "armazenamento")
    caption(
        "Total: ${StorageOps.formatBytes(audioBytes + videoBytes)}\n" +
            "🎵 Áudio: ${StorageOps.formatBytes(audioBytes)} " +
            "(${audios.size} arquivos)\n" +
            "🎬 Vídeo: ${StorageOps.formatBytes(videoBytes)} " +
            "(${videos.size} arquivos)"
    )

    section("Por canal/pasta")
    val groups = StorageOps.groups(entries)
    if (groups.isEmpty()) {
        caption("Nenhum áudio ou vídeo encontrado.")
    } else {
        for (group in groups.take(30)) {
            caption(
                "• ${group.folderName}: " +
                    "${StorageOps.formatBytes(group.totalBytes)} " +
                    "(áudio ${StorageOps.formatBytes(group.audioBytes)}" +
                    " ×${group.audioCount} • vídeo " +
                    "${StorageOps.formatBytes(group.videoBytes)}" +
                    " ×${group.videoCount})"
            )
        }
        if (groups.size > 30) {
            caption("… e mais ${groups.size - 30} pasta(s).")
        }
    }

    section("Maiores arquivos")
    caption("Toque num arquivo para apagar só ele (com confirmação).")
    lateinit var dialog: AlertDialog
    for (entry in StorageOps.largest(entries, 15)) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.card(this@showStorageDialog)
            setPadding(
                SolTheme.dp(this@showStorageDialog, 12),
                SolTheme.dp(this@showStorageDialog, 9),
                SolTheme.dp(this@showStorageDialog, 12),
                SolTheme.dp(this@showStorageDialog, 9)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@showStorageDialog, 6) }
            contentDescription =
                "Apagar ${entry.displayName}, " +
                    StorageOps.formatBytes(entry.sizeBytes)
            setOnClickListener {
                dialog.dismiss()
                confirmDeleteStorageEntries(
                    listOf(entry),
                    "Apagar este arquivo?",
                    "\"${entry.displayName}\" " +
                        "(${StorageOps.formatBytes(entry.sizeBytes)}, " +
                        "${entry.folderName})\n\nIsso apaga o arquivo " +
                        "do celular. Não dá para desfazer."
                )
            }
        }
        row.addView(SolTheme.body(
            this,
            "${if (entry.isAudio) "🎵" else "🎬"} ${entry.displayName}",
            14f
        ).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(SolTheme.caption(
            this,
            "${entry.folderName} • " +
                StorageOps.formatBytes(entry.sizeBytes),
            12.5f
        ))
        container.addView(row)
    }

    section("Vídeos com MP3 equivalente")
    if (videosWithAudio.isEmpty()) {
        caption(
            "Nenhum vídeo com MP3 equivalente na mesma pasta. " +
                "Nada para liberar por aqui."
        )
    } else {
        val savings = videosWithAudio.sumOf { it.sizeBytes }
        caption(
            "${videosWithAudio.size} vídeo(s) já têm MP3 " +
                "equivalente. Apagar só os MP4 libera " +
                "${StorageOps.formatBytes(savings)} e a música " +
                "continua em MP3."
        )
        actionButton(
            "Apagar ${videosWithAudio.size} MP4 com MP3 " +
                "(${StorageOps.formatBytes(savings)})"
        ) {
            dialog.dismiss()
            confirmDeleteStorageEntries(
                videosWithAudio,
                "Apagar os MP4 com MP3?",
                "Apaga ${videosWithAudio.size} vídeo(s) que já têm " +
                    "MP3 equivalente, liberando " +
                    "${StorageOps.formatBytes(savings)}. " +
                    "Os MP3 ficam. Não dá para desfazer."
            )
        }
    }

    section("Vídeos sem MP3")
    if (videosWithoutAudio.isEmpty()) {
        caption("Todo vídeo visível já tem MP3 equivalente. ☀️")
    } else {
        caption(
            "Estes vídeos ainda não têm MP3. Dá para extrair o " +
                "MP3 primeiro, conferir que ele entrou na " +
                "biblioteca e só então apagar o MP4."
        )
        for (video in videosWithoutAudio.take(20)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(this@showStorageDialog, 6) }
            }
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            texts.addView(SolTheme.body(
                this, "🎬 ${video.displayName}", 14f
            ).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            texts.addView(SolTheme.caption(
                this,
                "${video.folderName} • " +
                    StorageOps.formatBytes(video.sizeBytes),
                12.5f
            ))
            row.addView(texts)
            row.addView(
                SolTheme.secondaryButton(this, "Extrair MP3") {
                    dialog.dismiss()
                    confirmConvertVideo(video)
                }.apply {
                    contentDescription =
                        "Extrair MP3 de ${video.displayName} e " +
                            "depois apagar o MP4"
                }
            )
            container.addView(row)
        }
        if (videosWithoutAudio.size > 20) {
            caption(
                "… e mais ${videosWithoutAudio.size - 20} vídeo(s) " +
                    "sem MP3."
            )
        }
    }

    section("Duplicados exatos")
    caption(
        "Mesmo tamanho e mesmo conteúdo. Pode demorar em " +
            "arquivos grandes."
    )
    actionButton("Procurar duplicados exatos") {
        dialog.dismiss()
        findExactDuplicates(entries)
    }

    val scroll = ScrollView(this).apply { addView(container) }
    dialog = AlertDialog.Builder(this)
        .setTitle("Armazenamento")
        .setView(scroll)
        .setPositiveButton("Fechar", null)
        .showMotion()
}

internal fun MainActivity.confirmDeleteStorageEntries(
    entries: List<StorageEntry>,
    title: String,
    message: String
) {
    if (entries.isEmpty()) return
    val dialog = AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton("Apagar") { _, _ ->
            deleteStorageEntries(entries) { deleted, remaining ->
                afterStorageDeleted(deleted, remaining)
            }
        }
        .setNegativeButton("Cancelar") { _, _ -> showStorage() }
        .showMotion()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        ?.setTextColor(SolTheme.danger)
}

/** Apaga arquivos com consentimento do Android quando exigido. */
internal fun MainActivity.deleteStorageEntries(
    entries: List<StorageEntry>,
    callback: (List<StorageEntry>, List<StorageEntry>) -> Unit
) {
    if (entries.isEmpty()) {
        callback(emptyList(), emptyList())
        return
    }
    if (Build.VERSION.SDK_INT <= 28 &&
        checkSelfPermission(
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        pendingStorageEntries = entries
        pendingStorageCallback = callback
        requestPermissions(
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            REQUEST_DELETE_WRITE
        )
        return
    }
    performDeleteEntries(entries, afterConsent = false, callback)
}

internal fun MainActivity.storageEntryExists(entry: StorageEntry): Boolean = try {
    if (entry.uri.isBlank()) false
    else contentResolver.query(
        Uri.parse(entry.uri),
        arrayOf(MediaStore.MediaColumns._ID), null, null, null
    )?.use { it.moveToFirst() } ?: true // 2.16.2: cursor nulo = desconhecido
} catch (ignored: Exception) {
    true // sem certeza, não finge que sumiu
}

internal fun MainActivity.performDeleteEntries(
    entries: List<StorageEntry>,
    afterConsent: Boolean,
    callback: (List<StorageEntry>, List<StorageEntry>) -> Unit,
    alreadyDeleted: List<StorageEntry> = emptyList()
) {
    Thread {
        val deleted = ArrayList(alreadyDeleted)
        val needsConsent = ArrayList<StorageEntry>()
        var recoverableSender:
            android.content.IntentSender? = null
        for (entry in entries) {
            if (!storageEntryExists(entry)) {
                deleted.add(entry)
                continue
            }
            try {
                val rows = contentResolver.delete(
                    Uri.parse(entry.uri), null, null
                )
                if (rows > 0 || !storageEntryExists(entry)) {
                    deleted.add(entry)
                } else {
                    needsConsent.add(entry)
                }
            } catch (e: RecoverableSecurityException) {
                if (!storageEntryExists(entry)) {
                    deleted.add(entry)
                } else {
                    needsConsent.add(entry)
                    if (recoverableSender == null) {
                        recoverableSender =
                            e.userAction.actionIntent.intentSender
                    }
                }
            } catch (ignored: Exception) {
                if (!storageEntryExists(entry)) deleted.add(entry)
                else needsConsent.add(entry)
            }
        }
        runOnUiThread {
            if (needsConsent.isEmpty()) {
                callback(deleted, emptyList())
                return@runOnUiThread
            }
            if (!afterConsent && Build.VERSION.SDK_INT >= 30) {
                pendingStorageEntries = needsConsent
                pendingStorageDeleted = deleted
                pendingStorageCallback = callback
                try {
                    val sender = MediaStore.createDeleteRequest(
                        contentResolver,
                        needsConsent.map { Uri.parse(it.uri) }
                    ).intentSender
                    startIntentSenderForResult(
                        sender, REQUEST_STORAGE_DELETE, null, 0, 0, 0
                    )
                } catch (ignored: Exception) {
                    pendingStorageEntries = emptyList()
                    pendingStorageDeleted = emptyList()
                    pendingStorageCallback = null
                    callback(deleted, needsConsent)
                }
                return@runOnUiThread
            }
            if (!afterConsent && recoverableSender != null) {
                pendingStorageEntries = needsConsent
                pendingStorageDeleted = deleted
                pendingStorageCallback = callback
                try {
                    startIntentSenderForResult(
                        recoverableSender, REQUEST_STORAGE_DELETE,
                        null, 0, 0, 0
                    )
                } catch (ignored: Exception) {
                    pendingStorageEntries = emptyList()
                    pendingStorageDeleted = emptyList()
                    pendingStorageCallback = null
                    callback(deleted, needsConsent)
                }
                return@runOnUiThread
            }
            callback(deleted, needsConsent)
        }
    }.start()
}

/** Depois de apagar: limpa selos/biblioteca e reabre o painel. */
internal fun MainActivity.afterStorageDeleted(
    deleted: List<StorageEntry>,
    remaining: List<StorageEntry>,
    reopen: Boolean = true
) {
    for (entry in deleted) {
        val song = if (entry.isAudio) {
            allSongs.firstOrNull { it.uri == entry.uri }
        } else null
        if (song != null) {
            onSongDeleted(song, silent = true)
        } else {
            try {
                DownloadStore(this).unmarkForDeletedFile(
                    isAudio = entry.isAudio,
                    fileName = entry.displayName,
                    relativePath = entry.relativePath,
                    title = entry.title.ifBlank {
                        storageBaseName(entry)
                    },
                    channelName = entry.folderName
                )
            } catch (ignored: Throwable) {
            }
        }
    }
    val freed = deleted.sumOf { it.sizeBytes }
    Toast.makeText(
        this,
        when {
            deleted.isNotEmpty() && remaining.isEmpty() ->
                "${deleted.size} arquivo(s) apagado(s) • " +
                    "${StorageOps.formatBytes(freed)} liberados ☀️"
            deleted.isNotEmpty() ->
                "${deleted.size} apagado(s); ${remaining.size} " +
                    "não deu para apagar e continuam no celular."
            else ->
                "Não consegui apagar. Os arquivos continuam " +
                    "no celular."
        },
        Toast.LENGTH_LONG
    ).show()
    if (audioPermissionGranted) loadSongs() else refreshList()
    if (reopen) showStorage()
}

internal fun MainActivity.confirmConvertVideo(video: StorageEntry) {
    AlertDialog.Builder(this)
        .setTitle("Extrair MP3 e apagar o MP4?")
        .setMessage(
            "\"${video.displayName}\" " +
                "(${StorageOps.formatBytes(video.sizeBytes)})\n\n" +
                "Primeiro o app extrai o MP3 para Música/" +
                "${video.folderName} e confere que ele entrou na " +
                "biblioteca. Só depois apaga o MP4 (o Android pode " +
                "pedir confirmação). Se a extração falhar, o vídeo " +
                "não é apagado."
        )
        .setPositiveButton("Extrair e apagar MP4") { _, _ ->
            convertVideoToMp3AndDelete(video)
        }
        .setNegativeButton("Cancelar") { _, _ -> showStorage() }
        .showMotion()
}

internal fun MainActivity.convertVideoToMp3AndDelete(video: StorageEntry) {
    var cancelled = false
    val progress = AlertDialog.Builder(this)
        .setTitle("Extraindo MP3…")
        .setMessage("Preparando \"${video.displayName}\"…")
        .setCancelable(false)
        .setNegativeButton("Cancelar") { _, _ -> cancelled = true }
        .showMotion()
    Thread {
        val stamp = System.currentTimeMillis()
        val tempVideo = File(cacheDir, "storage_video_$stamp.mp4")
        val tempMp3 = File(cacheDir, "storage_audio_$stamp.mp3")
        var failure: String? = null
        var mp3Ready = false
        val title = video.title.ifBlank { storageBaseName(video) }
        val channelName = video.folderName
        val mp3Name = safeFileName(title, "mp3")
        try {
            // Copia o vídeo para um temporário que o conversor lê.
            val input = contentResolver.openInputStream(
                Uri.parse(video.uri)
            ) ?: throw IllegalStateException("sem acesso ao vídeo")
            input.use { stream ->
                tempVideo.outputStream().use { out ->
                    stream.copyTo(out, 128 * 1024)
                }
            }
            if (tempVideo.length() <= 0L) {
                throw IllegalStateException("vídeo vazio")
            }
            var durationMs = 0L
            try {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(tempVideo.absolutePath)
                    durationMs = retriever.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION
                    )?.toLongOrNull() ?: 0L
                } finally {
                    try {
                        retriever.release()
                    } catch (ignored: Exception) {
                    }
                }
            } catch (ignored: Exception) {
            }
            Converter.convertToMp3(
                inputAudio = tempVideo,
                outputMp3 = tempMp3,
                title = title,
                channelName = channelName,
                year = "",
                coverJpeg = null,
                isCancelled = { cancelled },
                onProgress = { percent ->
                    runOnUiThread {
                        if (progress.isShowing) {
                            progress.setMessage(
                                "Extraindo o áudio de " +
                                    "\"${video.displayName}\": " +
                                    "$percent%"
                            )
                        }
                    }
                }
            )
            if (cancelled) {
                failure = "Extração cancelada. O vídeo não foi apagado."
            } else if (!tempMp3.isFile || tempMp3.length() <= 0L) {
                failure = "A extração não gerou o MP3. " +
                    "O vídeo não foi apagado."
            } else {
                Converter.saveToLibrary(
                    this, tempMp3, mp3Name, true,
                    title, channelName, durationMs
                )
                // Só apaga o MP4 com o MP3 confirmado na biblioteca.
                val folder = channelFolderName(channelName)
                val confirmed = queryStorageEntries().any {
                    it.isAudio &&
                        it.displayName.equals(mp3Name, true) &&
                        it.folderName.equals(folder, true)
                }
                if (!confirmed) {
                    failure = "Extraí o MP3, mas não consegui " +
                        "confirmar ele na biblioteca. Por segurança, " +
                        "o vídeo NÃO foi apagado."
                } else {
                    mp3Ready = true
                    // Selo ✓ MP3 do mesmo vídeo, quando conhecido.
                    try {
                        val records = DownloadStore(this)
                            .downloadedRecords()
                        recordForEntry(video, records)?.let { record ->
                            DownloadStore(this).markDownloaded(
                                videoId = record.videoId,
                                isAudio = true,
                                fileName = mp3Name,
                                relativePath = "Music/$folder",
                                title = cleanTitle(title, channelName),
                                channelName = channelName,
                                sizeBytes = tempMp3.length(),
                                formatLabel = "MP3 (extraído do vídeo)"
                            )
                        }
                    } catch (ignored: Throwable) {
                    }
                }
            }
        } catch (e: Exception) {
            failure = if (cancelled) {
                "Extração cancelada. O vídeo não foi apagado."
            } else {
                "Não consegui extrair o MP3 desse vídeo " +
                    "(${e.message ?: "erro desconhecido"}). " +
                    "O vídeo não foi apagado."
            }
        } finally {
            try { tempVideo.delete() } catch (ignored: Exception) { }
            try { tempMp3.delete() } catch (ignored: Exception) { }
        }
        runOnUiThread {
            progress.dismiss()
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (mp3Ready) {
                Toast.makeText(
                    this,
                    "MP3 criado em Música/$channelName ☀️ " +
                        "Agora vou apagar o MP4.",
                    Toast.LENGTH_LONG
                ).show()
                if (audioPermissionGranted) loadSongs()
                deleteStorageEntries(listOf(video)) { deleted, remaining ->
                    if (remaining.isNotEmpty()) {
                        Toast.makeText(
                            this,
                            "O MP3 ficou na biblioteca, mas o MP4 " +
                                "não foi apagado.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    afterStorageDeleted(deleted, remaining)
                }
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Não apaguei o vídeo")
                    .setMessage(
                        failure ?: "Algo deu errado e o vídeo " +
                            "continua no celular."
                    )
                    .setPositiveButton("Entendi") { _, _ ->
                        showStorage()
                    }
                    .showMotion()
            }
        }
    }.start()
}

/** Duplicados exatos por tamanho + SHA-256, com progresso. */
internal fun MainActivity.findExactDuplicates(entries: List<StorageEntry>) {
    val bySize = entries.filter {
        it.sizeBytes > 0 && it.uri.isNotBlank()
    }.groupBy { it.sizeBytes }.values.filter { it.size > 1 }
    val candidates = bySize.flatten()
    if (candidates.isEmpty()) {
        AlertDialog.Builder(this)
            .setTitle("Duplicados exatos")
            .setMessage(
                "Nenhum arquivo com o mesmo tamanho de outro. " +
                    "Nada idêntico por aqui ☀️"
            )
            .setPositiveButton("Beleza") { _, _ -> showStorage() }
            .showMotion()
        return
    }
    var cancelled = false
    val progress = AlertDialog.Builder(this)
        .setTitle("Duplicados exatos")
        .setMessage(
            "Comparando o conteúdo de ${candidates.size} " +
                "arquivo(s) de mesmo tamanho…"
        )
        .setCancelable(false)
        .setNegativeButton("Cancelar") { _, _ -> cancelled = true }
        .showMotion()
    Thread {
        val hashes = HashMap<String, String>()
        var done = 0
        for (entry in candidates) {
            if (cancelled) break
            val cacheKey = "${entry.uri}|${entry.sizeBytes}"
            val hash = storageHashCache[cacheKey]
                ?: sha256Of(entry)?.also {
                    storageHashCache[cacheKey] = it
                }
            if (hash != null) hashes[entry.uri] = hash
            done++
            val current = done
            runOnUiThread {
                if (progress.isShowing) {
                    progress.setMessage(
                        "Comparando conteúdo: $current de " +
                            "${candidates.size}\n${entry.displayName}"
                    )
                }
            }
        }
        val groups = if (cancelled) emptyList()
            else StorageOps.exactDuplicateGroups(entries, hashes)
        runOnUiThread {
            progress.dismiss()
            if (isFinishing || isDestroyed) return@runOnUiThread
            when {
                cancelled -> {
                    Toast.makeText(
                        this, "Busca de duplicados cancelada.",
                        Toast.LENGTH_SHORT
                    ).show()
                    showStorage()
                }
                groups.isEmpty() -> AlertDialog.Builder(this)
                    .setTitle("Duplicados exatos")
                    .setMessage(
                        "Nenhum duplicado exato: arquivos de mesmo " +
                            "tamanho têm conteúdo diferente. ☀️"
                    )
                    .setPositiveButton("Beleza") { _, _ ->
                        showStorage()
                    }
                    .showMotion()
                else -> showExactDuplicateGroups(groups)
            }
        }
    }.start()
}

internal fun MainActivity.sha256Of(entry: StorageEntry): String? {
    return try {
        val digest = MessageDigest.getInstance("SHA-256")
        contentResolver.openInputStream(Uri.parse(entry.uri))
            ?.use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            } ?: return null
        digest.digest().joinToString("") {
            "%02x".format(it.toInt() and 0xFF)
        }
    } catch (ignored: Exception) {
        null
    }
}

internal fun MainActivity.showExactDuplicateGroups(
    groups: List<List<StorageEntry>>
) {
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            SolTheme.dp(this@showExactDuplicateGroups, 20),
            SolTheme.dp(this@showExactDuplicateGroups, 8),
            SolTheme.dp(this@showExactDuplicateGroups, 20), 0
        )
    }
    container.addView(SolTheme.caption(
        this,
        "Mesmo tamanho e mesmo conteúdo (SHA-256). Uma cópia de " +
            "cada grupo fica — a primeira, sem marca. Desmarque " +
            "o que quiser manter também.",
        13f
    ).apply { setLineSpacing(0f, 1.35f) })
    // uri -> marcado para apagar (padrão: todos menos o primeiro).
    val selected = HashSet<String>()
    for (group in groups) {
        selected.addAll(group.drop(1).map { it.uri })
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.cardElevated(this@showExactDuplicateGroups)
            setPadding(
                SolTheme.dp(this@showExactDuplicateGroups, 14),
                SolTheme.dp(this@showExactDuplicateGroups, 12),
                SolTheme.dp(this@showExactDuplicateGroups, 14),
                SolTheme.dp(this@showExactDuplicateGroups, 10)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@showExactDuplicateGroups, 12) }
        }
        card.addView(SolTheme.body(
            this,
            "${group.size} cópias • " +
                StorageOps.formatBytes(group.first().sizeBytes) +
                " cada",
            15f, true
        ))
        for ((index, entry) in group.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = SolTheme.dp(this@showExactDuplicateGroups, 52)
            }
            val check = CheckBox(this).apply {
                isChecked = entry.uri in selected
                contentDescription =
                    "Apagar cópia ${entry.displayName} de " +
                        entry.folderName
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(entry.uri)
                    else selected.remove(entry.uri)
                }
            }
            row.addView(check)
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            texts.addView(SolTheme.body(
                this,
                "${if (entry.isAudio) "🎵" else "🎬"} " +
                    entry.displayName +
                    if (index == 0) "  • manter" else "",
                14f
            ).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                if (index == 0) setTextColor(SolTheme.accent)
            })
            texts.addView(SolTheme.caption(
                this, entry.folderName, 12.5f
            ).apply { maxLines = 1 })
            row.addView(texts)
            card.addView(row)
        }
        container.addView(card)
    }
    val scroll = ScrollView(this).apply { addView(container) }
    lateinit var dialog: AlertDialog
    dialog = AlertDialog.Builder(this)
        .setTitle("Duplicados exatos")
        .setView(scroll)
        .setPositiveButton("Apagar selecionados") { _, _ ->
            // Nunca apagar todas as cópias de um grupo.
            val toDelete = ArrayList<StorageEntry>()
            var keptOne = false
            for (group in groups) {
                var chosen = group.filter { it.uri in selected }
                if (chosen.size == group.size) {
                    chosen = chosen.drop(1)
                    keptOne = true
                }
                toDelete.addAll(chosen)
            }
            if (toDelete.isEmpty()) {
                Toast.makeText(
                    this, "Nada selecionado para apagar.",
                    Toast.LENGTH_SHORT
                ).show()
                showStorage()
            } else {
                val freed = toDelete.sumOf { it.sizeBytes }
                confirmDeleteStorageEntries(
                    toDelete,
                    "Apagar ${toDelete.size} cópia(s)?",
                    "Apaga as cópias selecionadas do celular, " +
                        "liberando ${StorageOps.formatBytes(freed)}. " +
                        "Uma cópia de cada arquivo continua." +
                        if (keptOne) {
                            "\n\nNum grupo você marcou todas: a " +
                                "primeira cópia fica, para a música " +
                                "não sumir."
                        } else "" +
                        "\n\nNão dá para desfazer."
                )
            }
        }
        .setNegativeButton("Cancelar") { _, _ -> showStorage() }
        .showMotion()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        ?.setTextColor(SolTheme.danger)
}
