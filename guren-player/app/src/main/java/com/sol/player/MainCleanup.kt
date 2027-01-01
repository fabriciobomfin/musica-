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
import com.sol.player.MainActivity.Companion.REQUEST_DELETE_CONSENT
import com.sol.player.MainActivity.Companion.REQUEST_DELETE_WRITE

/**
 * Duplicadas, faxina da biblioteca e estatísticas.
 * Parte de [MainActivity], separada por assunto.
 */

// ---------- Duplicadas (1.5.0) ----------
internal fun MainActivity.showDuplicates() {
    val groups = DuplicateFinder.findGroups(allSongs)
    if (groups.isEmpty()) {
        AlertDialog.Builder(this)
            .setTitle("Duplicadas")
            .setMessage("Nenhuma duplicada encontrada ☀️\n\n" +
                "Sua biblioteca está limpinha: nenhuma música repetida " +
                "com o mesmo nome e duração.")
            .setPositiveButton("Beleza", null)
            .showMotion()
        return
    }
    // Seleção de apagar por grupo (sempre sobra pelo menos uma).
    val selections = groups.map {
        DuplicateFinder.initialDeleteSelection(it).toMutableSet()
    }
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(SolTheme.dp(this@showDuplicates, 20), SolTheme.dp(this@showDuplicates, 8),
            SolTheme.dp(this@showDuplicates, 20), 0)
    }
    HelpUi.headerRow(this, container, "duplicadas")
    container.addView(SolTheme.caption(
        this,
        "${groups.size} grupo(s) de músicas repetidas. " +
            "As marcadas serão apagadas do celular; a melhor cópia fica.",
        13f
    ).apply { setLineSpacing(0f, 1.3f) })

    lateinit var dialog: AlertDialog
    fun refreshDeleteButton() {
        val count = selections.sumOf { it.size }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            text = "Apagar cópias ($count)"
            isEnabled = count > 0
            setTextColor(if (count > 0) SolTheme.danger else SolTheme.textHint)
        }
    }

    for ((groupIndex, group) in groups.withIndex()) {
        val keeper = DuplicateFinder.keeperOf(group)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.cardElevated(this@showDuplicates)
            setPadding(SolTheme.dp(this@showDuplicates, 14), SolTheme.dp(this@showDuplicates, 12),
                SolTheme.dp(this@showDuplicates, 14), SolTheme.dp(this@showDuplicates, 8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cover = ImageView(this).apply {
            scaleType = SolTheme.coverScaleType()
            setImageResource(R.drawable.ic_music_note)
            setColorFilter(SolTheme.textHint)
        }
        SolTheme.clipRounded(cover, 12)
        header.addView(
            cover,
            LinearLayout.LayoutParams(
                SolTheme.dp(this, 48), SolTheme.dp(this, 48)
            )
        )
        AlbumArtLoader.loadAsync(this, keeper, 160) { bmp ->
            if (bmp != null) {
                SolTheme.applyCoverBitmap(cover, bmp)
            }
        }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(this@showDuplicates, 12), 0, 0, 0)
            addView(SolTheme.body(this@showDuplicates, keeper.title, 14.5f).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            addView(SolTheme.caption(
                this@showDuplicates,
                "${group.size} cópias • ${MusicRepository.formatDuration(keeper.duration)}",
                12.5f
            ))
        }
        header.addView(
            titles,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        card.addView(header)

        for (song in group) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, SolTheme.dp(this@showDuplicates, 6), 0, 0)
                minimumHeight = SolTheme.dp(this@showDuplicates, 48)
            }
            val check = CheckBox(this).apply {
                isChecked = selections[groupIndex].contains(song.id)
                contentDescription = "Apagar esta cópia"
                setOnCheckedChangeListener { box, checked ->
                    if (checked) {
                        val candidate = selections[groupIndex] + song.id
                        if (candidate.size >= group.size) {
                            box.isChecked = false
                            Toast.makeText(
                                this@showDuplicates,
                                "Uma cópia precisa ficar ☀️",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@setOnCheckedChangeListener
                        }
                        selections[groupIndex].add(song.id)
                    } else {
                        selections[groupIndex].remove(song.id)
                    }
                    refreshDeleteButton()
                }
            }
            row.addView(check)
            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val keepLabel = if (song.id == keeper.id) " • manter" else ""
                addView(SolTheme.body(
                    this@showDuplicates,
                    "${song.folderName}$keepLabel",
                    13.5f
                ).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    if (song.id == keeper.id) setTextColor(SolTheme.accent)
                })
                val sizeLabel = if (song.sizeBytes > 0) {
                    formatBytes(song.sizeBytes)
                } else "tamanho ?"
                val dateLabel = if (song.dateAdded > 0) {
                    java.text.SimpleDateFormat(
                        "dd/MM/yyyy", java.util.Locale("pt", "BR")
                    ).format(java.util.Date(song.dateAdded * 1000))
                } else "sem data"
                addView(SolTheme.caption(
                    this@showDuplicates,
                    "$sizeLabel • $dateLabel • ${song.artist}",
                    12f
                ).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
            row.addView(
                details,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            card.addView(row)
        }
        container.addView(
            card,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@showDuplicates, 12) }
        )
    }

    val scroll = ScrollView(this).apply { addView(container) }
    dialog = AlertDialog.Builder(this)
        .setTitle("Duplicadas")
        .setView(scroll)
        .setPositiveButton("Apagar cópias") { _, _ ->
            val toDelete = groups.flatMapIndexed { index, group ->
                val selected = DuplicateFinder.sanitizeSelection(
                    group, selections[index]
                )
                group.filter { selected.contains(it.id) }
            }
            if (toDelete.isNotEmpty()) confirmDeleteDuplicates(toDelete)
        }
        .setNegativeButton("Cancelar", null)
        .showMotion()
    refreshDeleteButton()
}

internal fun MainActivity.confirmDeleteDuplicates(songs: List<Song>) {
    val dialog = AlertDialog.Builder(this)
        .setTitle("Apagar ${songs.size} cópia(s)?")
        .setMessage(
            "Isso apaga os arquivos duplicados do celular, não só do " +
                "Guren Player. Uma cópia de cada música continua. " +
                "Não dá para desfazer."
        )
        .setPositiveButton("Apagar") { _, _ -> deleteSongsBatch(songs) }
        .setNegativeButton("Cancelar", null)
        .showMotion()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        ?.setTextColor(SolTheme.danger)
}

internal fun MainActivity.deleteSongsBatch(songs: List<Song>) {
    if (Build.VERSION.SDK_INT <= 28 &&
        checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
    ) {
        pendingDeleteSongs = songs
        requestPermissions(
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            REQUEST_DELETE_WRITE
        )
        return
    }
    performDeleteBatch(songs, afterConsent = false)
}

internal fun MainActivity.performDeleteBatch(songs: List<Song>, afterConsent: Boolean) {
    val existing = songs.filter { songRowExists(it) }
    val alreadyGone = songs.filterNot { existing.contains(it) }
    if (existing.isEmpty()) {
        onSongsDeleted(songs)
        return
    }
    // Android 11+: um consentimento só para todas as cópias.
    if (Build.VERSION.SDK_INT >= 30 && !afterConsent) {
        val deletedDirectly = ArrayList<Song>()
        val needsConsent = ArrayList<Song>()
        for (song in existing) {
            try {
                val rows = contentResolver.delete(Uri.parse(song.uri), null, null)
                if (rows > 0 || !songRowExists(song)) deletedDirectly.add(song)
                else needsConsent.add(song)
            } catch (ignored: Exception) {
                if (!songRowExists(song)) deletedDirectly.add(song)
                else needsConsent.add(song)
            }
        }
        if (needsConsent.isEmpty()) {
            onSongsDeleted(alreadyGone + deletedDirectly)
            return
        }
        pendingDeleteSongs = needsConsent
        batchDeleteAfterConsent = true
        try {
            val sender = MediaStore.createDeleteRequest(
                contentResolver, needsConsent.map { Uri.parse(it.uri) }
            ).intentSender
            startIntentSenderForResult(
                sender, REQUEST_DELETE_CONSENT, null, 0, 0, 0
            )
            if (deletedDirectly.isNotEmpty() || alreadyGone.isNotEmpty()) {
                onSongsDeleted(alreadyGone + deletedDirectly, silent = true)
            }
        } catch (ignored: Exception) {
            pendingDeleteSongs = emptyList()
            batchDeleteAfterConsent = false
            onSongsDeleted(alreadyGone + deletedDirectly, silent = true)
            Toast.makeText(
                this,
                "Não consegui apagar as cópias. Elas continuam no celular.",
                Toast.LENGTH_LONG
            ).show()
        }
        return
    }
    // Android 10 ou menos / depois do consentimento: um a um.
    val deleted = ArrayList<Song>(alreadyGone)
    var recoverable: RecoverableSecurityException? = null
    var recoverableSong: Song? = null
    for (song in existing) {
        try {
            val rows = contentResolver.delete(Uri.parse(song.uri), null, null)
            if (rows > 0 || !songRowExists(song)) deleted.add(song)
        } catch (e: RecoverableSecurityException) {
            if (!afterConsent && recoverable == null) {
                recoverable = e
                recoverableSong = song
            }
        } catch (ignored: Exception) {
            if (!songRowExists(song)) deleted.add(song)
        }
    }
    val remaining = existing.filterNot { deleted.contains(it) }
    if (recoverable != null && remaining.isNotEmpty()) {
        pendingDeleteSongs = remaining
        batchDeleteAfterConsent = true
        try {
            startIntentSenderForResult(
                recoverable.userAction.actionIntent.intentSender,
                REQUEST_DELETE_CONSENT, null, 0, 0, 0
            )
            if (deleted.isNotEmpty()) onSongsDeleted(deleted, silent = true)
            return
        } catch (ignored: Exception) {
            pendingDeleteSongs = emptyList()
            batchDeleteAfterConsent = false
        }
    }
    if (deleted.isNotEmpty()) onSongsDeleted(deleted)
    if (remaining.isNotEmpty()) {
        Toast.makeText(
            this,
            "Não consegui apagar ${remaining.size} cópia(s).",
            Toast.LENGTH_LONG
        ).show()
    }
    @Suppress("UNUSED_EXPRESSION") recoverableSong
}

internal fun MainActivity.onSongsDeleted(songs: List<Song>, silent: Boolean = false) {
    if (songs.isEmpty()) return
    for (song in songs) onSongDeleted(song, silent = true)
    if (!silent) {
        Toast.makeText(
            this,
            if (songs.size == 1) "Música apagada do celular"
            else "${songs.size} músicas apagadas do celular",
            Toast.LENGTH_SHORT
        ).show()
    }
}

// ---------- Faxina da biblioteca (1.7.0, item 27) ----------
internal fun MainActivity.showCleanup() {
    if (allSongs.isEmpty()) {
        AlertDialog.Builder(this)
            .setTitle("Faxina da biblioteca")
            .setMessage("Nenhuma música na biblioteca ainda.")
            .setPositiveButton("Beleza", null)
            .showMotion()
        return
    }
    val progress = AlertDialog.Builder(this)
        .setTitle("Faxina da biblioteca")
        .setMessage("Procurando músicas sem capa, nomes bagunçados " +
            "e arquivos curtinhos…")
        .setCancelable(false)
        .showMotion()
    val songsSnapshot = allSongs
    Thread {
        // Sem capa de verdade: tenta as mesmas fontes da lista.
        val noCoverIds = songsSnapshot.filter { song ->
            try {
                AlbumArtLoader.loadSync(this, song, 96) == null
            } catch (ignored: Throwable) {
                false
            }
        }.map { it.id }.toSet()
        val groups = LibraryCleanup.scan(songsSnapshot, noCoverIds)
        runOnUiThread {
            progress.dismiss()
            if (isFinishing || isDestroyed) return@runOnUiThread
            showCleanupResults(groups)
        }
    }.start()
}

internal fun MainActivity.showCleanupResults(
    groups: Map<LibraryCleanup.Issue, List<Song>>
) {
    val nonEmpty = LibraryCleanup.Issue.values()
        .mapNotNull { issue ->
            groups[issue]?.takeIf { it.isNotEmpty() }?.let { issue to it }
        }
    if (nonEmpty.isEmpty()) {
        AlertDialog.Builder(this)
            .setTitle("Faxina da biblioteca")
            .setMessage("Biblioteca limpinha ☀️\n\nNenhuma música sem " +
                "capa, nome bagunçado ou arquivo curtinho.")
            .setPositiveButton("Beleza", null)
            .showMotion()
        return
    }
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(SolTheme.dp(this@showCleanupResults, 20),
            SolTheme.dp(this@showCleanupResults, 8),
            SolTheme.dp(this@showCleanupResults, 20), 0)
    }
    container.addView(SolTheme.caption(
        this,
        "Marque o que quer arrumar. Nada muda sem você confirmar. " +
            "Toque numa música para editar ela na mão.",
        13f
    ).apply { setLineSpacing(0f, 1.3f) })

    lateinit var dialog: AlertDialog
    for ((issue, songs) in nonEmpty) {
        val selected = HashSet<Long>()
        // Nome bagunçado vem marcado: a correção é só capitalização/
        // limpeza e dá para desmarcar. Excluir nunca vem marcado.
        if (issue == LibraryCleanup.Issue.MESSY_TITLE) {
            selected.addAll(songs.map { it.id })
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.cardElevated(this@showCleanupResults)
            setPadding(SolTheme.dp(this@showCleanupResults, 14),
                SolTheme.dp(this@showCleanupResults, 12),
                SolTheme.dp(this@showCleanupResults, 14),
                SolTheme.dp(this@showCleanupResults, 10))
        }
        card.addView(SolTheme.body(
            this, "${issue.label} (${songs.size})", 15f, true
        ).apply { maxLines = 2 })
        for (song in songs) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = SolTheme.dp(this@showCleanupResults, 52)
                setPadding(0, SolTheme.dp(this@showCleanupResults, 4), 0,
                    SolTheme.dp(this@showCleanupResults, 4))
            }
            val check = CheckBox(this).apply {
                isChecked = song.id in selected
                contentDescription = "Selecionar ${song.title}"
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(song.id)
                    else selected.remove(song.id)
                }
            }
            row.addView(check)
            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(SolTheme.body(
                    this@showCleanupResults, song.title, 14f
                ).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                val subtitle = if (issue == LibraryCleanup.Issue.MESSY_TITLE) {
                    "→ ${LibraryCleanup.fixedTitle(song.title)}"
                } else {
                    songMetaLine(song.artist, song.album) +
                        " • " +
                        MusicRepository.formatDuration(song.duration)
                }
                addView(SolTheme.caption(
                    this@showCleanupResults, subtitle, 12.5f
                ).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    if (issue == LibraryCleanup.Issue.MESSY_TITLE) {
                        setTextColor(SolTheme.accent)
                    }
                })
                setOnClickListener {
                    dialog.dismiss()
                    showEditSongDialog(song)
                }
            }
            row.addView(
                details,
                LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            )
            card.addView(row)
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, SolTheme.dp(this@showCleanupResults, 8), 0, 0)
        }
        if (issue == LibraryCleanup.Issue.MESSY_TITLE) {
            actions.addView(Button(this).apply {
                text = "Corrigir nomes"
                isAllCaps = false
                maxLines = 1
                setOnClickListener {
                    val chosen = songs.filter { it.id in selected }
                    if (chosen.isEmpty()) {
                        Toast.makeText(
                            this@showCleanupResults,
                            "Marque pelo menos uma música.",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        dialog.dismiss()
                        confirmCleanupFix(chosen)
                    }
                }
            })
        }
        actions.addView(Button(this).apply {
            text = "Excluir selecionadas"
            isAllCaps = false
            maxLines = 1
            setTextColor(SolTheme.danger)
            setOnClickListener {
                val chosen = songs.filter { it.id in selected }
                if (chosen.isEmpty()) {
                    Toast.makeText(
                        this@showCleanupResults,
                        "Marque pelo menos uma música.",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    dialog.dismiss()
                    confirmCleanupDelete(chosen)
                }
            }
        })
        card.addView(actions)
        container.addView(
            card,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@showCleanupResults, 12) }
        )
    }
    val scroll = ScrollView(this).apply { addView(container) }
    dialog = AlertDialog.Builder(this)
        .setTitle("Faxina da biblioteca")
        .setView(scroll)
        .setPositiveButton("Fechar", null)
        .showMotion()
}

internal fun MainActivity.confirmCleanupFix(songs: List<Song>) {
    val message = StringBuilder(
        "Corrigir o nome de ${songs.size} música(s)?\n"
    )
    songs.take(8).forEach { song ->
        message.append("\n• ${song.title}\n  → " +
            LibraryCleanup.fixedTitle(song.title))
    }
    if (songs.size > 8) message.append("\n• … e mais ${songs.size - 8}")
    AlertDialog.Builder(this)
        .setTitle("Corrigir nomes")
        .setMessage(message.toString())
        .setPositiveButton("Corrigir") { _, _ ->
            cleanupFixQueue.clear()
            cleanupFixDone = 0
            cleanupFixFailed = 0
            songs.forEach { song ->
                cleanupFixQueue.add(
                    SongEditor.EditRequest(
                        song = song,
                        title = LibraryCleanup.fixedTitle(song.title),
                        artist = song.artist,
                        album = song.album,
                        cover = null,
                        coverChanged = false
                    )
                )
            }
            Toast.makeText(
                this, "Corrigindo ${songs.size} nome(s)…",
                Toast.LENGTH_SHORT
            ).show()
            nextCleanupFix()
        }
        .setNegativeButton("Cancelar", null)
        .showMotion()
}

internal fun MainActivity.nextCleanupFix() {
    if (cleanupFixQueue.isEmpty()) {
        val done = cleanupFixDone
        val failed = cleanupFixFailed
        cleanupFixDone = 0
        cleanupFixFailed = 0
        if (done > 0 || failed > 0) {
            Toast.makeText(
                this,
                when {
                    failed == 0 -> "$done nome(s) corrigido(s) ☀️"
                    done == 0 -> "Não consegui corrigir os nomes."
                    else -> "$done corrigido(s), $failed não deu."
                },
                Toast.LENGTH_LONG
            ).show()
            if (audioPermissionGranted) loadSongs()
        }
        return
    }
    performEdit(cleanupFixQueue.removeAt(0))
}

internal fun MainActivity.confirmCleanupDelete(songs: List<Song>) {
    val dialog = AlertDialog.Builder(this)
        .setTitle("Excluir ${songs.size} música(s)?")
        .setMessage(
            "Isso apaga os arquivos selecionados do celular, não só " +
                "do Guren Player. Não dá para desfazer."
        )
        .setPositiveButton("Excluir") { _, _ -> deleteSongsBatch(songs) }
        .setNegativeButton("Cancelar", null)
        .showMotion()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        ?.setTextColor(SolTheme.danger)
}

internal fun MainActivity.showStatistics() {
    val songs = allSongs
    val totalMs = songs.sumOf { it.duration }
    val counts = PlayCountStore.counts(this)
    val top = PlayCountStore.topPlayed(counts, 5)
    val byId = songs.associateBy { it.id }
    val channels = try { DownloadStore(this).loadChannels().size } catch (ignored: Exception) { 0 }
    val downloadedAudio = try { DownloadStore(this).downloadedAudioIds().size } catch (ignored: Exception) { 0 }
    val downloadedVideo = try { DownloadStore(this).downloadedVideoIds().size } catch (ignored: Exception) { 0 }
    val message = StringBuilder()
    message.append("🎵  ${songs.size} músicas • ${formatTotalTime(totalMs)}\n")
    message.append("❤️  ${FavoritesStore.ids(this).size} favoritas • ${PlaylistStore.listNames(this).size} playlists\n")
    message.append("📺  $channels canais • $downloadedAudio áudios e $downloadedVideo vídeos baixados\n")
    val topLines = top.mapNotNull { (id, count) ->
        byId[id]?.let { "• ${it.title} — ${it.artist} ($count×)" }
    }
    if (topLines.isNotEmpty()) {
        message.append("\nMais tocadas:\n").append(topLines.joinToString("\n"))
    } else {
        message.append("\nMais tocadas: toque algumas músicas e volte aqui ☀️")
    }
    val dialog = AlertDialog.Builder(this)
        .setTitle("Estatísticas")
        .setMessage(message.toString())
        .setNeutralButton("Armazenamento") { _, _ -> showStorage() }
        .setPositiveButton("Fechar", null)
        .showMotion()
    // Espaço usado calculado fora da thread de UI e acrescentado ao diálogo.
    Thread {
        var bytes = 0L
        for (song in songs) {
            try {
                val f = File(song.path)
                if (f.isFile) bytes += f.length()
            } catch (ignored: Exception) { }
        }
        runOnUiThread {
            if (dialog.isShowing) {
                dialog.setMessage(message.toString() + "\n\n💾  Biblioteca: ${formatBytes(bytes)}")
            }
        }
    }.start()
}
