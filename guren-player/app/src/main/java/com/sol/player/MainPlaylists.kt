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

/**
 * Regras inteligentes, coleções e qualidade de download.
 * Parte de [MainActivity], separada por assunto.
 */

internal fun MainActivity.addPlaylistsExtraRow() {
    val parent = newPlaylistButton.parent as? LinearLayout ?: return
    // 2.9.1: uma fileira só — Nova regra, ?, Nova coleção, ?
    // (antes eram duas fileiras: botões + "O que é regra" +
    // "O que é coleção", ocupando o dobro do espaço).
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = SolTheme.dp(this@addPlaylistsExtraRow, 8) }
    }
    container.addView(
        SolTheme.secondaryButton(this, "＋ Nova regra") {
            showSmartRuleEditor(
                SmartRule(
                    id = "regra_${System.currentTimeMillis()}",
                    name = ""
                ),
                isNew = true
            )
        },
        LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        )
    )
    container.addView(
        SolTheme.secondaryButton(this, "＋ Nova coleção") {
            showCollectionEditor(SongCollection(name = ""), isNew = true)
        },
        LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        )
    )
    // Um "?" só (explica regra x coleção): dois apertavam os
    // botões e cortavam o texto com fonte grande.
    container.addView(HelpUi.button(this, "playlists_inteligentes"))
    val index = parent.indexOfChild(newPlaylistButton)
    parent.addView(container, index + 1)
    playlistsExtra = container
}

/** Recalcula um grupo aberto de regra/coleção (56/58). */
internal fun MainActivity.refreshedGroup(group: GroupItem): GroupItem? {
    return when (group.kind) {
        "smart" -> {
            val rule = (SmartPlaylistOps.presets() +
                SmartPlaylistStore(this).load())
                .firstOrNull { it.id == group.kindId } ?: return null
            val songs = SmartPlaylistOps.evaluate(
                allSongs, rule,
                PlayCountStore.counts(this), FavoritesStore.ids(this)
            )
            group.copy(
                name = rule.name, count = songs.size, songs = songs
            )
        }
        "collection" -> {
            val collection = CollectionStore(this).load()
                .firstOrNull {
                    it.name.equals(group.kindId, ignoreCase = true)
                } ?: return null
            val songs = CollectionOps.songsFor(allSongs, collection)
            group.copy(
                name = collection.name,
                count = songs.size, songs = songs,
                kindId = collection.name
            )
        }
        // 2.14.0: artista/álbum/pasta/manual/automática também
        // recalculam — baixar música nova com o grupo aberto
        // não pode escondê-la até reabrir.
        "artist" -> LibraryOps.groupArtists(allSongs)
            .firstOrNull {
                LibraryOps.nameKey(it.name) ==
                    LibraryOps.nameKey(group.name)
            }?.copy(kind = "artist")
        "album" -> LibraryOps.groupByName(
            allSongs, "Álbum desconhecido"
        ) { it.album }.firstOrNull {
            LibraryOps.nameKey(it.name) ==
                LibraryOps.nameKey(group.name)
        }?.copy(kind = "album")
        "folder" -> LibraryOps.groupByName(
            allSongs, "Músicas"
        ) { it.folderName }.firstOrNull {
            LibraryOps.nameKey(it.name) ==
                LibraryOps.nameKey(group.name)
        }?.copy(kind = "folder")
        "manual" -> {
            if (group.name !in PlaylistStore.listNames(this)) {
                null
            } else {
                val songs = PlaylistStore.getSongs(
                    this, group.name, allSongs
                )
                group.copy(count = songs.size, songs = songs)
            }
        }
        "auto" -> AutoPlaylists.build(
            songs = allSongs,
            playCounts = PlayCountStore.counts(this),
            channels = try {
                DownloadStore(this).loadChannels()
            } catch (ignored: Throwable) {
                emptyList()
            }
        ).firstOrNull { it.name == group.name }?.let { auto ->
            group.copy(count = auto.songs.size, songs = auto.songs)
        }
        else -> null
    }
}

internal fun MainActivity.labeledInput(
    container: LinearLayout,
    label: String,
    hint: String,
    value: String,
    numeric: Boolean = false,
    signed: Boolean = false
): EditText {
    container.addView(SolTheme.caption(this, label, 12.5f).apply {
        setPadding(0, SolTheme.dp(this@labeledInput, 12), 0,
            SolTheme.dp(this@labeledInput, 4))
    })
    val input = SolTheme.input(this, hint).apply {
        setText(value)
        if (numeric) {
            inputType = InputType.TYPE_CLASS_NUMBER or
                (if (signed) InputType.TYPE_NUMBER_FLAG_SIGNED else 0)
        }
    }
    container.addView(input)
    return input
}

/** Criar/editar regra inteligente (56). */
internal fun MainActivity.showSmartRuleEditor(rule: SmartRule, isNew: Boolean) {
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            SolTheme.dp(this@showSmartRuleEditor, 20),
            SolTheme.dp(this@showSmartRuleEditor, 4),
            SolTheme.dp(this@showSmartRuleEditor, 20), 0
        )
    }
    HelpUi.headerRow(this, container, "playlists_inteligentes")
    container.addView(SolTheme.caption(
        this, "Campo vazio = qualquer valor.", 13f
    ).apply { setLineSpacing(0f, 1.35f) })
    val nameInput = labeledInput(
        container, "Nome da regra", "Ex.: Só do UNIONZ que nunca ouvi",
        rule.name
    )
    val channelInput = labeledInput(
        container, "Canal/artista/pasta contém",
        "Ex.: UNIONZ GEEK", rule.channelOrArtist
    )
    val favoritesCheck = CheckBox(this).apply {
        text = "Só favoritas"
        isChecked = rule.favoritesOnly
        setTextColor(SolTheme.textPrimary)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = SolTheme.dp(this@showSmartRuleEditor, 12) }
    }
    container.addView(favoritesCheck)
    val minPlaysInput = labeledInput(
        container, "Ouvidas no mínimo (vazio = qualquer; 0 = nunca)",
        "Ex.: 3",
        if (rule.minPlays >= 0) rule.minPlays.toString() else "",
        numeric = true
    )
    val maxPlaysInput = labeledInput(
        container, "Ouvidas no máximo (vazio = qualquer; 0 = nunca ouvi)",
        "Ex.: 0",
        if (rule.maxPlays >= 0) rule.maxPlays.toString() else "",
        numeric = true
    )
    val lastDaysInput = labeledInput(
        container, "Baixadas nos últimos N dias (vazio = qualquer)",
        "Ex.: 7",
        if (rule.lastDays > 0) rule.lastDays.toString() else "",
        numeric = true
    )
    val maxDurationInput = labeledInput(
        container, "Duração máxima em minutos (vazio = qualquer)",
        "Ex.: 5",
        if (rule.maxDurationMinutes > 0) {
            rule.maxDurationMinutes.toString()
        } else "",
        numeric = true
    )
    val scroll = ScrollView(this).apply { addView(container) }
    AlertDialog.Builder(this)
        .setTitle(if (isNew) "Nova regra inteligente" else "Editar regra")
        .setView(scroll)
        .setPositiveButton("Salvar") { _, _ ->
            val name = nameInput.text.toString().trim()
            if (name.isEmpty()) {
                Toast.makeText(
                    this, "Dê um nome para a regra.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setPositiveButton
            }
            fun numberOr(input: EditText, fallback: Int): Int =
                input.text.toString().trim().toIntOrNull() ?: fallback
            val saved = rule.copy(
                name = name,
                channelOrArtist = channelInput.text.toString().trim(),
                favoritesOnly = favoritesCheck.isChecked,
                minPlays = numberOr(minPlaysInput, -1).coerceAtLeast(-1),
                maxPlays = numberOr(maxPlaysInput, -1).coerceAtLeast(-1),
                lastDays = numberOr(lastDaysInput, 0).coerceAtLeast(0),
                maxDurationMinutes = numberOr(maxDurationInput, 0)
                    .coerceAtLeast(0)
            )
            SmartPlaylistStore(this).upsert(saved)
            Toast.makeText(
                this, "Regra \"$name\" salva ☀️", Toast.LENGTH_SHORT
            ).show()
            refreshList()
        }
        .setNegativeButton("Cancelar", null)
        .showMotion()
}

internal fun MainActivity.confirmDeleteSmartRule(group: GroupItem) {
    AlertDialog.Builder(this)
        .setTitle("Excluir a regra \"${group.name}\"?")
        .setMessage(
            "Só a regra some. Nenhuma música é apagada do celular."
        )
        .setPositiveButton("Excluir regra") { _, _ ->
            SmartPlaylistStore(this).delete(group.kindId)
            if (openGroup?.kindId == group.kindId) openGroup = null
            Toast.makeText(this, "Regra excluída", Toast.LENGTH_SHORT)
                .show()
            refreshList()
        }
        .setNegativeButton("Cancelar", null)
        .showMotion()
}

/** Criar/editar coleção: nome + palavras-chave (58). */
internal fun MainActivity.showCollectionEditor(
    collection: SongCollection,
    isNew: Boolean
) {
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            SolTheme.dp(this@showCollectionEditor, 20),
            SolTheme.dp(this@showCollectionEditor, 4),
            SolTheme.dp(this@showCollectionEditor, 20), 0
        )
    }
    HelpUi.headerRow(this, container, "colecoes")
    val nameInput = labeledInput(
        container, "Nome da coleção", "Ex.: Rap geek", collection.name
    )
    val keywordsInput = labeledInput(
        container, "Palavras-chave (separadas por vírgula)",
        "Ex.: naruto, dragon ball, anime", collection.keywords
    )
    val scroll = ScrollView(this).apply { addView(container) }
    AlertDialog.Builder(this)
        .setTitle(if (isNew) "Nova coleção" else "Editar coleção")
        .setView(scroll)
        .setPositiveButton("Salvar") { _, _ ->
            val name = nameInput.text.toString().trim()
            if (name.isEmpty()) {
                Toast.makeText(
                    this, "Dê um nome para a coleção.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setPositiveButton
            }
            val store = CollectionStore(this)
            val duplicate = store.load().any {
                it.name.equals(name, ignoreCase = true) &&
                    !it.name.equals(collection.name, ignoreCase = true)
            }
            if (duplicate) {
                Toast.makeText(
                    this, "Já existe uma coleção com esse nome",
                    Toast.LENGTH_SHORT
                ).show()
                return@setPositiveButton
            }
            if (!isNew &&
                !name.equals(collection.name, ignoreCase = true)
            ) {
                store.rename(collection.name, name)
            }
            store.upsert(
                collection.copy(
                    name = name,
                    keywords = keywordsInput.text.toString().trim()
                )
            )
            Toast.makeText(
                this, "Coleção \"$name\" salva ☀️", Toast.LENGTH_SHORT
            ).show()
            refreshList()
        }
        .setNegativeButton("Cancelar", null)
        .showMotion()
}

internal fun MainActivity.confirmDeleteCollection(group: GroupItem) {
    AlertDialog.Builder(this)
        .setTitle("Excluir a coleção \"${group.name}\"?")
        .setMessage(
            "Só a coleção some. As músicas continuam no celular " +
                "e na biblioteca."
        )
        .setPositiveButton("Excluir coleção") { _, _ ->
            CollectionStore(this).delete(group.kindId)
            if (openGroup?.kind == "collection" &&
                openGroup?.kindId.equals(group.kindId, ignoreCase = true)
            ) {
                openGroup = null
            }
            Toast.makeText(this, "Coleção excluída", Toast.LENGTH_SHORT)
                .show()
            refreshList()
        }
        .setNegativeButton("Cancelar", null)
        .showMotion()
}

/** Segurar música -> Adicionar à coleção (58). */
internal fun MainActivity.showAddToCollectionDialog(song: Song) {
    val store = CollectionStore(this)
    val collections = store.load()
    val items = collections.map { it.name } + "＋ Nova coleção..."
    HelpUi.choiceDialog(
        this, "Adicionar à coleção", null, items, -1
    ) { which ->
            if (which == collections.size) {
                // Criar com nome+palavras e já adicionar esta música.
                val container = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(
                        SolTheme.dp(this@showAddToCollectionDialog, 20),
                        SolTheme.dp(this@showAddToCollectionDialog, 4),
                        SolTheme.dp(this@showAddToCollectionDialog, 20), 0
                    )
                }
                val nameInput = labeledInput(
                    container, "Nome da coleção", "Ex.: Rap geek", ""
                )
                val keywordsInput = labeledInput(
                    container,
                    "Palavras-chave (separadas por vírgula, opcional)",
                    "Ex.: naruto, anime", ""
                )
                LarkSheet.form(
                    this, "Nova coleção", null,
                    ScrollView(this).apply { addView(container) },
                    "Criar e adicionar"
                ) {
                        val name = nameInput.text.toString().trim()
                        if (name.isEmpty()) return@form
                        val existing = store.load().firstOrNull {
                            it.name.equals(name, ignoreCase = true)
                        }
                        val base = existing ?: SongCollection(
                            name = name,
                            keywords = keywordsInput.text.toString()
                                .trim()
                        )
                        store.upsert(
                            CollectionOps.addManual(base, song.id)
                        )
                        Toast.makeText(
                            this, "Adicionada a \"$name\"",
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshList()
                }
            } else {
                val collection = collections[which]
                store.upsert(CollectionOps.addManual(collection, song.id))
                Toast.makeText(
                    this, "Adicionada a \"${collection.name}\"",
                    Toast.LENGTH_SHORT
                ).show()
                refreshList()
            }
    }
}

// ---------- Qualidade nas Configurações (47) ----------
internal fun MainActivity.showAudioQualityDialog(onDone: () -> Unit = {}) {
    val options = DownloadQuality.AUDIO_OPTIONS
    val labels = DownloadQuality.AUDIO_LABELS
    val checked = options.indexOf(SolSettings.audioQuality(this))
        .coerceAtLeast(0)
    HelpUi.choiceDialog(
        this, "Qualidade do áudio", "qualidade_audio", labels, checked
    ) { which ->
        SolSettings.setAudioQuality(this, options[which])
        Toast.makeText(
            this, "Áudio: ${labels[which]}", Toast.LENGTH_SHORT
        ).show()
        onDone()
    }
}

internal fun MainActivity.showVideoQualityDialog(onDone: () -> Unit = {}) {
    val options = DownloadQuality.VIDEO_OPTIONS
    val labels = DownloadQuality.VIDEO_LABELS
    val checked = options.indexOf(SolSettings.videoQuality(this))
        .coerceAtLeast(0)
    HelpUi.choiceDialog(
        this, "Qualidade do vídeo", "qualidade_video", labels, checked
    ) { which ->
        SolSettings.setVideoQuality(this, options[which])
        Toast.makeText(
            this, "Vídeo: ${labels[which]}", Toast.LENGTH_SHORT
        ).show()
        onDone()
    }
}

// ---------- 57) Armazenamento ----------
/**
 * Inventário áudio (biblioteca) + vídeo visível ao app.
 * Sem permissão de vídeo, o Android mostra os vídeos criados
 * pelo próprio Sol Player — que são os downloads dele.
 */
