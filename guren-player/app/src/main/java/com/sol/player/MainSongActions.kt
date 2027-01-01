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
import com.sol.player.MainActivity.Companion.REQUEST_EDIT_CONSENT
import com.sol.player.MainActivity.Companion.REQUEST_EXPORT_ZIP
import com.sol.player.MainActivity.Companion.REQUEST_PICK_COVER

/**
 * Ações sobre uma música: editar, compartilhar, excluir, adicionar a playlist.
 * Parte de [MainActivity], separada por assunto.
 */

// ---------- Editar música (1.6.0) ----------
internal fun MainActivity.showEditSongDialog(
    song: Song,
    draftTitle: String = song.title,
    draftArtist: String = song.artist,
    draftAlbum: String = song.album,
    draftCover: Bitmap? = null
) {
    editDraftSong = song
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(SolTheme.dp(this@showEditSongDialog, 20), SolTheme.dp(this@showEditSongDialog, 8),
            SolTheme.dp(this@showEditSongDialog, 20), 0)
    }
    val coverView = ImageView(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            SolTheme.dp(this@showEditSongDialog, 132), SolTheme.dp(this@showEditSongDialog, 132)
        ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        scaleType = SolTheme.coverScaleType()
        background = SolTheme.card(this@showEditSongDialog, 16)
    }
    SolTheme.clipRounded(coverView, 16)
    if (draftCover != null) {
        SolTheme.applyCoverBitmap(coverView, draftCover)
    } else {
        coverView.setImageResource(R.drawable.ic_music_note)
        coverView.setColorFilter(SolTheme.textHint)
        AlbumArtLoader.loadAsync(this, song, 400) { bmp ->
            if (bmp != null && editDraftSong?.id == song.id) {
                SolTheme.applyCoverBitmap(coverView, bmp)
            }
        }
    }
    container.addView(coverView)
    val titleInput = SolTheme.input(this, "Título").apply { setText(draftTitle) }
    val artistInput = SolTheme.input(this, "Artista").apply { setText(draftArtist) }
    val albumInput = SolTheme.input(this, "Álbum").apply { setText(draftAlbum) }
    for (input in listOf(titleInput, artistInput, albumInput)) {
        input.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = SolTheme.dp(this@showEditSongDialog, 10) }
        container.addView(input)
    }
    val scroll = ScrollView(this).apply { addView(container) }
    LarkSheet.form(
        this, "Editar música", null, scroll, "Salvar",
        extraLabel = "Trocar capa",
        onExtra = {
            editDraftTitle = titleInput.text.toString()
            editDraftArtist = artistInput.text.toString()
            editDraftAlbum = albumInput.text.toString()
            editDraftCover = draftCover
            try {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                }
                startActivityForResult(intent, REQUEST_PICK_COVER)
            } catch (ignored: Exception) {
                Toast.makeText(this, "Não consegui abrir a galeria", Toast.LENGTH_LONG).show()
            }
        }
    ) {
            val request = SongEditor.EditRequest(
                song = song,
                title = titleInput.text.toString(),
                artist = artistInput.text.toString(),
                album = albumInput.text.toString(),
                cover = draftCover,
                coverChanged = draftCover != null
            )
            performEdit(request)
    }
}

internal fun MainActivity.performEdit(request: SongEditor.EditRequest) {
    pendingEdit = request
    if (cleanupFixQueue.isEmpty()) {
        Toast.makeText(this, "Salvando edição…", Toast.LENGTH_SHORT).show()
    }
    Thread {
        val result = SongEditor.performEdit(this, request)
        runOnUiThread { handleEditResult(request, result) }
    }.start()
}

internal fun MainActivity.handleEditResult(
    request: SongEditor.EditRequest,
    result: SongEditor.Result
) {
    when (result) {
        is SongEditor.Result.Success -> {
            pendingEdit = null
            editDraftCover = null
            allSongs = allSongs.map {
                if (it.id == result.updated.id) result.updated else it
            }
            openGroup?.let { group ->
                openGroup = group.copy(
                    songs = group.songs.map {
                        if (it.id == result.updated.id) result.updated else it
                    }
                )
            }
            PlayerManager.refreshCurrentSongMetadata(result.updated)
            miniCover.tag = null
            refreshList()
            updateMiniPlayer()
            if (cleanupFixQueue.isNotEmpty() || cleanupFixDone > 0 ||
                cleanupFixFailed > 0
            ) {
                cleanupFixDone++
                nextCleanupFix()
            } else {
                Toast.makeText(this, "Música editada ☀️", Toast.LENGTH_SHORT).show()
                // Recarrega do MediaStore para pegar tamanho/data novos.
                if (audioPermissionGranted) loadSongs()
            }
        }
        is SongEditor.Result.NeedsConsent -> {
            try {
                startIntentSenderForResult(
                    result.sender, REQUEST_EDIT_CONSENT, null, 0, 0, 0
                )
            } catch (ignored: Exception) {
                pendingEdit = null
                if (cleanupFixQueue.isNotEmpty() || cleanupFixDone > 0) {
                    cleanupFixFailed++
                    nextCleanupFix()
                } else {
                    Toast.makeText(
                        this, "Sem permissão para editar este arquivo.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        is SongEditor.Result.Failure -> {
            pendingEdit = null
            if (cleanupFixQueue.isNotEmpty() || cleanupFixDone > 0 ||
                cleanupFixFailed > 0
            ) {
                cleanupFixFailed++
                nextCleanupFix()
            } else {
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
            }
        }
    }
}

// ---------- Compartilhar (1.6.0) ----------
internal fun MainActivity.shareSong(song: Song) {
    try {
        val uri = Uri.parse(song.uri)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = contentResolver.getType(uri) ?: "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, song.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Compartilhar música"))
    } catch (ignored: Exception) {
        Toast.makeText(this, "Não consegui compartilhar esta música", Toast.LENGTH_LONG).show()
    }
}

/**
 * Opções ao segurar um grupo (56/58): lista de pares rótulo/ação,
 * sem depender de índices fixos ao inserir itens novos.
 */
internal fun MainActivity.showPlaylistOptionsDialog(group: GroupItem) {
    val options = ArrayList<Pair<String, () -> Unit>>()
    options.add("▶  Tocar" to {
        if (group.songs.isNotEmpty()) PlayerManager.play(group.songs, 0)
        else Toast.makeText(this, "Nenhuma música aqui ainda.", Toast.LENGTH_SHORT).show()
    })
    options.add("🔀  Tocar aleatório" to {
        if (group.songs.isNotEmpty()) {
            PlayerManager.play(group.songs.shuffled(), 0)
        } else {
            Toast.makeText(this, "Nenhuma música aqui ainda.", Toast.LENGTH_SHORT).show()
        }
    })
    options.add("↗  Compartilhar músicas" to { sharePlaylistSongs(group) })
    options.add("🗜  Exportar ZIP" to { exportPlaylistZip(group) })
    when (group.kind) {
        "smart" -> {
            options.add("💾  Salvar cópia como playlist" to {
                showSaveGroupCopyDialog(group)
            })
            val isPreset = SmartPlaylistOps.presets()
                .any { it.id == group.kindId }
            if (isPreset) {
                options.add("✎  Criar regra a partir desta" to {
                    val preset = SmartPlaylistOps.presets()
                        .first { it.id == group.kindId }
                    showSmartRuleEditor(
                        preset.copy(
                            id = "regra_${System.currentTimeMillis()}",
                            name = preset.name
                                .removeSuffix(" (regra)") + " (minha)"
                        ),
                        isNew = true
                    )
                })
            } else {
                options.add("✎  Editar regra" to {
                    val rule = SmartPlaylistStore(this).load()
                        .firstOrNull { it.id == group.kindId }
                    if (rule != null) showSmartRuleEditor(rule, isNew = false)
                })
                options.add("🗑  Excluir regra" to {
                    confirmDeleteSmartRule(group)
                })
            }
        }
        "collection" -> {
            options.add("💾  Salvar cópia como playlist" to {
                showSaveGroupCopyDialog(group)
            })
            options.add("✎  Editar nome e palavras-chave" to {
                val collection = CollectionStore(this).load()
                    .firstOrNull {
                        it.name.equals(group.kindId, ignoreCase = true)
                    }
                if (collection != null) {
                    showCollectionEditor(collection, isNew = false)
                }
            })
            options.add("🗑  Excluir coleção (músicas ficam)" to {
                confirmDeleteCollection(group)
            })
        }
        "manual" -> {
            options.add("🗑  Apagar playlist" to {
                // 2.14.0: confirmação como regra/coleção.
                AlertDialog.Builder(this)
                    .setTitle("Apagar playlist?")
                    .setMessage(
                        "\"${group.name}\" (${group.songs.size} " +
                            "músicas) será apagada. As músicas " +
                            "continuam no celular."
                    )
                    .setPositiveButton("Apagar") { _, _ ->
                        PlaylistStore.delete(this, group.name)
                        if (openGroup?.name == group.name) {
                            openGroup = null
                        }
                        Toast.makeText(
                            this, "Playlist apagada",
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshList()
                    }
                    .setNegativeButton("Cancelar", null)
                    .showMotion()
            })
        }
    }
    val title = when (group.kind) {
        "smart" -> group.name + "\nRegra inteligente: atualiza sozinha"
        "collection" -> group.name + "\nColeção: palavras-chave + manual"
        else -> group.name
    }
    AlertDialog.Builder(this)
        .setTitle(title)
        .setItems(options.map { it.first }.toTypedArray()) { _, which ->
            options[which].second()
        }
        .showMotion()
}

/** Cópia congelada de regra/coleção como playlist normal. */
internal fun MainActivity.showSaveGroupCopyDialog(group: GroupItem) {
    if (group.songs.isEmpty()) {
        Toast.makeText(this, "Nenhuma música para copiar.", Toast.LENGTH_SHORT)
            .show()
        return
    }
    val input = SolTheme.input(this, "Nome da playlist").apply {
        setText("${group.name.removeSuffix(" (regra)")} (cópia)")
        setSelection(text.length)
    }
    AlertDialog.Builder(this)
        .setTitle("Salvar cópia como playlist")
        .setMessage(
            "A cópia guarda as ${group.songs.size} músicas de agora " +
                "e não muda sozinha depois."
        )
        .setView(input)
        .setPositiveButton("Salvar") { _, _ ->
            val name = input.text.toString().trim()
            if (name.isEmpty()) return@setPositiveButton
            if (name in PlaylistStore.listNames(this)) {
                Toast.makeText(
                    this, "Já existe uma playlist com esse nome",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                PlaylistStore.setSongs(
                    this, name, group.songs.map { it.id }
                )
                Toast.makeText(
                    this, "Playlist \"$name\" criada ☀️",
                    Toast.LENGTH_SHORT
                ).show()
                refreshList()
            }
        }
        .setNegativeButton("Cancelar", null)
        .showMotion()
}

internal fun MainActivity.sharePlaylistSongs(group: GroupItem) {
    if (group.songs.isEmpty()) {
        Toast.makeText(this, "Playlist vazia", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uris = ArrayList(group.songs.map { Uri.parse(it.uri) })
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "audio/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_TITLE, group.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Compartilhar playlist"))
    } catch (ignored: Exception) {
        Toast.makeText(this, "Não consegui compartilhar a playlist", Toast.LENGTH_LONG).show()
    }
}

internal fun MainActivity.exportPlaylistZip(group: GroupItem) {
    if (group.songs.isEmpty()) {
        Toast.makeText(this, "Playlist vazia", Toast.LENGTH_SHORT).show()
        return
    }
    pendingZipPlaylist = group
    try {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "${group.name}.zip")
        }
        startActivityForResult(intent, REQUEST_EXPORT_ZIP)
    } catch (ignored: Exception) {
        pendingZipPlaylist = null
        Toast.makeText(this, "Não consegui abrir o seletor de arquivos", Toast.LENGTH_LONG).show()
    }
}

internal fun MainActivity.writePlaylistZip(group: GroupItem, destination: Uri) {
    Thread {
        // 2.16.2: conta incluídas/falhas — ZIP vazio é falha
        // e parcial é anunciado como parcial, nunca sucesso
        // completo com música faltando em silêncio.
        var included = 0
        var failed = 0
        val finished = try {
            val names = ShareOps.uniqueEntryNames(group.songs.map { song ->
                ShareOps.safeEntryName(
                    song.title, song.artist, ShareOps.extensionOf(song.path)
                )
            })
            val out = contentResolver.openOutputStream(destination)
                ?: throw IllegalStateException("sem destino")
            ZipOutputStream(out.buffered()).use { zip ->
                group.songs.forEachIndexed { index, song ->
                    try {
                        val input = contentResolver
                            .openInputStream(Uri.parse(song.uri))
                        if (input == null) {
                            failed++
                        } else {
                            input.use { stream ->
                                zip.putNextEntry(
                                    ZipEntry(names[index])
                                )
                                var copied = false
                                try {
                                    stream.copyTo(zip)
                                    copied = true
                                } finally {
                                    zip.closeEntry()
                                }
                                if (copied) included++
                            }
                        }
                    } catch (ignored: Exception) {
                        failed++
                    }
                }
            }
            true
        } catch (ignored: Exception) { false }
        val total = group.songs.size
        // Nenhuma música entrou: descarta o ZIP vazio se der.
        var discarded = false
        if (included == 0) {
            discarded = try {
                DocumentsContract.deleteDocument(
                    contentResolver, destination
                )
            } catch (ignored: Exception) { false }
        }
        val message = when {
            included == 0 ->
                "Não consegui exportar o ZIP: nenhuma música " +
                    "pôde ser lida" +
                    if (discarded) " e o arquivo vazio foi " +
                        "descartado." else "."
            !finished || failed > 0 ->
                "ZIP exportado parcialmente: $included de " +
                    "$total músicas entraram; $failed não " +
                    "puderam ser lidas."
            else -> "ZIP da playlist exportado ☀️"
        }
        runOnUiThread {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }.start()
}

/**
 * Segurar numa música abre a ficha nova (2.13.0, folha no
 * desenho do Lark): tocar agora em destaque, ações em
 * linhas com ícone e detalhes em grade — nenhuma ação da
 * lista antiga se perdeu.
 */
internal fun MainActivity.showSongOptionsDialog(song: Song) {
    val group = openGroup
    SongSheetUi.show(
        this, song, SolTheme.accent,
        SongSheetActions(
            isFavorite = FavoritesStore.isFavorite(this, song.id),
            onPlayNow = {
                val list = currentSongList()
                val index = list.indexOfFirst { it.id == song.id }
                if (index >= 0) PlayerManager.play(list, index)
                else PlayerManager.play(listOf(song), 0)
            },
            onPlayNext = {
                PlayerManager.playNext(song)
                Toast.makeText(
                    this, "Vai tocar a seguir", Toast.LENGTH_SHORT
                ).show()
            },
            onAddToQueue = {
                PlayerManager.addToQueue(song)
                Toast.makeText(
                    this, "Adicionada à fila", Toast.LENGTH_SHORT
                ).show()
            },
            onToggleFavorite = {
                val nowFav = FavoritesStore.toggle(this, song.id)
                Toast.makeText(
                    this,
                    if (nowFav) R.string.favorite_added
                    else R.string.favorite_removed,
                    Toast.LENGTH_SHORT
                ).show()
                refreshList()
                nowFav
            },
            onAddToPlaylist = { showAddToPlaylistDialog(song) },
            onAddToCollection = { showAddToCollectionDialog(song) },
            // Dentro de uma coleção: remover da coleção
            // (prevalece sobre a palavra-chave, sem apagar).
            onRemoveFromCollection =
                if (group != null && group.kind == "collection") {
                    {
                        val store = CollectionStore(this)
                        val collection = store.load().firstOrNull {
                            it.name.equals(
                                group.kindId, ignoreCase = true
                            )
                        }
                        if (collection != null) {
                            store.upsert(
                                CollectionOps.removeManual(
                                    collection, song.id
                                )
                            )
                            Toast.makeText(
                                this,
                                "Removida da coleção " +
                                    "\"${collection.name}\"",
                                Toast.LENGTH_SHORT
                            ).show()
                            refreshList()
                        }
                    }
                } else {
                    null
                },
            // 2.16.0: dentro de playlist manual, remover dela
            // (antes só apagar a playlist ou excluir a música).
            onRemoveFromPlaylist =
                if (group != null && group.kind == "manual") {
                    {
                        PlaylistStore.removeSong(
                            this, group.name, song.id
                        )
                        Toast.makeText(
                            this,
                            "Removida da playlist \"${group.name}\"",
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshList()
                    }
                } else {
                    null
                },
            // 2.16.0: letra também pela ficha da biblioteca.
            onLyrics = { showSavedLyrics(song) },
            onEdit = { showEditSongDialog(song) },
            onShare = { shareSong(song) },
            onDelete = { confirmDeleteSong(song) }
        )
    )
}

/** Letra salva/.lrc da música, pela ficha da biblioteca. */
internal fun MainActivity.showSavedLyrics(song: Song) {
    Thread {
        val store = LyricsStore(applicationContext)
        val text = store.load(song.id)
            ?: store.loadForTitle(song.title, song.artist)
            ?: store.loadSidecar(song)
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (text.isNullOrBlank()) {
                Toast.makeText(
                    this,
                    "Sem letra salva ainda. Toque a música e " +
                        "abra a letra no player para buscar.",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                LarkSheet.show(this, "Letra — ${song.title}") { sheet ->
                    sheet.content.addView(
                        SolTheme.body(this, text, 15f).apply {
                            setLineSpacing(0f, 1.4f)
                            setPadding(
                                SolTheme.dp(this@showSavedLyrics, 4),
                                SolTheme.dp(this@showSavedLyrics, 8),
                                SolTheme.dp(this@showSavedLyrics, 4),
                                SolTheme.dp(this@showSavedLyrics, 8)
                            )
                        }
                    )
                }
            }
        }
    }.start()
}

// ---------- Excluir do celular (1.4.3) ----------
internal fun MainActivity.confirmDeleteSong(song: Song) {
    LarkSheet.confirmDanger(
        this, "Excluir do celular?",
        "\"${song.title}\" — ${song.artist}\n\n" +
            "Isso apaga o arquivo de música do celular, não só do " +
            "Cloud Player. Não dá para desfazer.",
        "Excluir"
    ) { deleteSong(song) }
}

internal fun MainActivity.deleteSong(song: Song) {
    // Android 8/9: apagar arquivo público pede escrita no armazenamento.
    if (Build.VERSION.SDK_INT <= 28 &&
        checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
    ) {
        pendingDeleteSong = song
        requestPermissions(
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            REQUEST_DELETE_WRITE
        )
        return
    }
    performDelete(song, afterConsent = false)
}

/**
 * true = linha ainda existe no MediaStore; false = já sumiu.
 * 2.16.2: cursor nulo é existência DESCONHECIDA (provedor
 * não respondeu), nunca "apagada" — não limpa a música da
 * biblioteca/fila por falha transitória.
 */
internal fun MainActivity.songRowExists(song: Song): Boolean = try {
    contentResolver.query(
        Uri.parse(song.uri),
        arrayOf(MediaStore.Audio.Media._ID), null, null, null
    )?.use { it.moveToFirst() } ?: true
} catch (ignored: Exception) {
    true // sem certeza, não finge que sumiu
}

internal fun MainActivity.performDelete(song: Song, afterConsent: Boolean) {
    if (!songRowExists(song)) {
        onSongDeleted(song)
        return
    }
    try {
        val rows = contentResolver.delete(Uri.parse(song.uri), null, null)
        when {
            rows > 0 || !songRowExists(song) -> onSongDeleted(song)
            // Android 11+: arquivo de outro app pede o consentimento
            // do sistema (createDeleteRequest) antes de apagar.
            Build.VERSION.SDK_INT >= 30 && !afterConsent ->
                requestDeleteConsent(song, null)
            else -> onDeleteFailed(song)
        }
    } catch (e: RecoverableSecurityException) {
        // Android 10: o consentimento vem na própria exceção.
        // Android 11+: preferimos o createDeleteRequest.
        if (afterConsent) onDeleteFailed(song)
        else requestDeleteConsent(song, e)
    } catch (e: SecurityException) {
        if (Build.VERSION.SDK_INT >= 30 && !afterConsent) {
            requestDeleteConsent(song, null)
        } else {
            onDeleteFailed(song)
        }
    } catch (ignored: Exception) {
        if (!songRowExists(song)) onSongDeleted(song) else onDeleteFailed(song)
    }
}

internal fun MainActivity.requestDeleteConsent(
    song: Song,
    recoverable: RecoverableSecurityException?
) {
    pendingDeleteSong = song
    try {
        val sender = when {
            Build.VERSION.SDK_INT >= 30 ->
                MediaStore.createDeleteRequest(
                    contentResolver, listOf(Uri.parse(song.uri))
                ).intentSender
            recoverable != null ->
                recoverable.userAction.actionIntent.intentSender
            else -> null
        }
        if (sender == null) {
            pendingDeleteSong = null
            onDeleteFailed(song)
            return
        }
        startIntentSenderForResult(
            sender, REQUEST_DELETE_CONSENT, null, 0, 0, 0
        )
    } catch (ignored: Exception) {
        pendingDeleteSong = null
        onDeleteFailed(song)
    }
}

internal fun MainActivity.onDeleteFailed(song: Song) {
    pendingDeleteSong = null
    Toast.makeText(
        this,
        "Não consegui excluir \"${song.title}\". A música continua no celular.",
        Toast.LENGTH_LONG
    ).show()
}

/** Arquivo apagado (ou já não existia): limpa todas as referências. */
internal fun MainActivity.onSongDeleted(song: Song, silent: Boolean = false) {
    pendingDeleteSong = null
    // 1.4.4: desmarca o selo ✓ MP3 na hora, sem esperar reabrir o
    // Baixar pelos canais (a reconciliação lá é a rede de segurança
    // para exclusões feitas fora do app).
    try {
        val path = song.path.replace('\\', '/')
        val relativePath = when {
            path.contains("/Music/", ignoreCase = true) ->
                "Music/" + song.folderName
            path.contains("/Movies/", ignoreCase = true) ->
                "Movies/" + song.folderName
            else -> song.folderName
        }
        val channelName = listOf(song.artist, song.album, song.folderName)
            .firstOrNull {
                it.isNotBlank() && !it.contains("unknown", ignoreCase = true)
            } ?: song.folderName
        DownloadStore(this).unmarkForDeletedFile(
            isAudio = true,
            fileName = path.substringAfterLast('/'),
            relativePath = relativePath,
            title = song.title,
            channelName = channelName
        )
    } catch (ignored: Throwable) {
    }
    AlbumArtLoader.invalidate(song.id)
    SongEditor.deleteCustomCover(this, song.id)
    AudioAnalyzer.invalidate(this, song.id)
    PlayerManager.removeSong(song.id)
    FavoritesStore.remove(this, song.id)
    RecentStore.remove(this, song.id)
    PlaylistStore.removeSongFromAll(this, song.id)
    LyricsStore(this).delete(song.id)
    CollectionStore(this).removeSongFromAll(song.id)
    PlayCountStore.remove(this, song.id)
    LastPlayedStore.remove(this, song.id)
    allSongs = allSongs.filterNot { it.id == song.id }
    openGroup?.let { group ->
        val remaining = group.songs.filterNot { it.id == song.id }
        openGroup = if (remaining.isEmpty()) null
        else group.copy(count = remaining.size, songs = remaining)
    }
    updateLibrarySection()
    refreshList()
    updateMiniPlayer()
    if (!silent) {
        Toast.makeText(this, "Música excluída do celular", Toast.LENGTH_SHORT).show()
    }
}

internal fun MainActivity.showAddToPlaylistDialog(song: Song) {
    val names = PlaylistStore.listNames(this)
    val items = names + "＋ Nova playlist..."
    HelpUi.choiceDialog(
        this, getString(R.string.add_to_playlist), null, items, -1
    ) { which ->
            if (which == names.size) {
                val input = SolTheme.input(this, getString(R.string.playlist_name_hint))
                LarkSheet.form(
                    this, getString(R.string.new_playlist), null,
                    input, "Criar e adicionar"
                ) {
                        val name = input.text.toString().trim()
                        when {
                            name.isEmpty() -> Toast.makeText(
                                this, "Dê um nome para a playlist",
                                Toast.LENGTH_SHORT
                            ).show()
                            PlaylistStore.create(this, name) -> {
                                PlaylistStore.addSong(
                                    this, name, song.id
                                )
                                Toast.makeText(
                                    this,
                                    "Adicionada a \"$name\"",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            else -> Toast.makeText(
                                this,
                                "Já existe uma playlist com " +
                                    "esse nome",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                }
            } else {
                val added = PlaylistStore.addSong(
                    this, names[which], song.id
                )
                Toast.makeText(
                    this,
                    if (added) "Adicionada a \"${names[which]}\""
                    else "Já está na playlist \"${names[which]}\"",
                    Toast.LENGTH_SHORT
                ).show()
            }
    }
}


// ---------- Configurações (1.11.1: tela de verdade) ----------
/**
 * Tela cheia de Configurações, organizada em seções com cartões.
 * Título quebra de linha, valor vai abaixo como texto secundário
 * e opção técnica tem "?" com explicação. Nenhum padrão muda:
 * é só design sobre as mesmas configurações de sempre.
 * A tela fica aberta por baixo dos subdiálogos e atualiza os
 * valores ao voltar deles (preservando a posição da rolagem).
 */
