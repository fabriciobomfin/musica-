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
import com.sol.player.MainActivity.Companion.AUTO_BACKUP_TEMP_NAME
import com.sol.player.MainActivity.Companion.REQUEST_AUTO_BACKUP_FOLDER
import com.sol.player.MainActivity.Companion.REQUEST_EXPORT_BACKUP
import com.sol.player.MainActivity.Companion.REQUEST_IMPORT_BACKUP

/**
 * Backup manual e automático: exportar, restaurar, mesclar.
 * Parte de [MainActivity], separada por assunto.
 */

// ---------- Backup (1.4.0) ----------
internal fun MainActivity.exportBackup() {
    try {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "guren-player-backup.json")
        }
        startActivityForResult(intent, REQUEST_EXPORT_BACKUP)
    } catch (e: Exception) {
        Toast.makeText(this, "Não consegui abrir o seletor de arquivos", Toast.LENGTH_LONG).show()
    }
}

internal fun MainActivity.importBackup() {
    try {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQUEST_IMPORT_BACKUP)
    } catch (e: Exception) {
        Toast.makeText(this, "Não consegui abrir o seletor de arquivos", Toast.LENGTH_LONG).show()
    }
}

// ---------- Backup automático (1.7.0, item 31) ----------
// Um arquivo rotativo na pasta escolhida (atual + anterior, nunca
// mais que 2): canais, playlists, favoritas e ajustes, 1x por semana.
internal fun MainActivity.showAutoBackupDialog(onDone: () -> Unit = {}) {
    val store = AutoBackupStore(this)
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(SolTheme.dp(this@showAutoBackupDialog, 20),
            SolTheme.dp(this@showAutoBackupDialog, 8),
            SolTheme.dp(this@showAutoBackupDialog, 20), 0)
    }
    HelpUi.headerRow(this, container, "backup_automatico")
    container.addView(SolTheme.caption(
        this,
        "Arquivos: ${AutoBackupPolicy.CURRENT_FILE_NAME} e " +
            AutoBackupPolicy.PREVIOUS_FILE_NAME,
        12.5f
    ).apply { setLineSpacing(0f, 1.3f) })

    val switchRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = SolTheme.dp(this@showAutoBackupDialog, 52)
        setPadding(0, SolTheme.dp(this@showAutoBackupDialog, 10), 0, 0)
    }
    switchRow.addView(
        SolTheme.body(this, "Backup automático semanal", 15f).apply {
            setLineSpacing(0f, 1.2f)
        },
        LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        )
    )
    val toggle = Switch(this).apply {
        isChecked = store.enabled
        contentDescription = "Backup automático semanal"
    }
    switchRow.addView(toggle)
    container.addView(switchRow)

    val folderLabel = store.treeUri?.let { uriText ->
        val decoded = Uri.decode(uriText)
        decoded.substringAfterLast(':').substringAfterLast('/')
            .ifBlank { "pasta escolhida" }
    }
    val lastLabel = if (store.lastBackupAtMs > 0) {
        java.text.SimpleDateFormat(
            "dd/MM/yyyy 'às' HH:mm", java.util.Locale("pt", "BR")
        ).format(java.util.Date(store.lastBackupAtMs))
    } else {
        "nunca"
    }
    container.addView(SolTheme.caption(
        this,
        "Pasta: ${folderLabel ?: "nenhuma escolhida"}\n" +
            "Último backup: $lastLabel",
        13f
    ).apply {
        setLineSpacing(0f, 1.35f)
        setPadding(0, SolTheme.dp(this@showAutoBackupDialog, 6), 0, 0)
    })

    lateinit var dialog: AlertDialog
    fun actionButton(label: String, action: () -> Unit) {
        container.addView(Button(this).apply {
            text = label
            isAllCaps = false
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(this@showAutoBackupDialog, 8) }
            setOnClickListener { dialog.dismiss(); action() }
        })
    }
    actionButton(
        if (folderLabel == null) "Escolher pasta do backup"
        else "Trocar pasta do backup"
    ) { chooseAutoBackupFolder() }
    actionButton("Fazer backup agora") {
        if (store.treeUri == null) {
            Toast.makeText(
                this, "Escolha a pasta do backup primeiro.",
                Toast.LENGTH_LONG
            ).show()
            chooseAutoBackupFolder()
        } else {
            runAutoBackup(manual = true)
        }
    }
    actionButton("Restaurar do backup automático") {
        restoreAutoBackup()
    }

    toggle.setOnCheckedChangeListener { _, checked ->
        store.enabled = checked
        if (checked && store.treeUri == null) {
            dialog.dismiss()
            Toast.makeText(
                this, "Escolha a pasta onde o backup vai morar.",
                Toast.LENGTH_LONG
            ).show()
            chooseAutoBackupFolder()
        } else if (checked) {
            maybeAutoBackup()
        }
    }

    val scroll = ScrollView(this).apply { addView(container) }
    dialog = AlertDialog.Builder(this)
        .setTitle("Backup automático")
        .setView(scroll)
        .setPositiveButton("Fechar", null)
        .setOnDismissListener { onDone() }
        .showMotion()
}

internal fun MainActivity.chooseAutoBackupFolder() {
    try {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        startActivityForResult(intent, REQUEST_AUTO_BACKUP_FOLDER)
    } catch (ignored: Exception) {
        Toast.makeText(
            this, "Não consegui abrir o seletor de pastas",
            Toast.LENGTH_LONG
        ).show()
    }
}

/** Chamado ao abrir/voltar ao app: backup semanal sem travar nada. */
internal fun MainActivity.maybeAutoBackup() {
    try {
        val store = AutoBackupStore(this)
        if (store.treeUri != null && store.isDue()) {
            runAutoBackup(manual = false)
        }
    } catch (ignored: Throwable) {
    }
}

internal fun MainActivity.currentBackupData(): Backup.Data {
    // 60: refs com nome/artista/duração para o backup encaixar
    // em outro celular (manual e automático usam o mesmo dado).
    val songs = allSongs.ifEmpty {
        try {
            MusicRepository.loadSongs(this)
        } catch (ignored: Throwable) {
            emptyList()
        }
    }
    val playlists = PlaylistStore.listNames(this).associateWith { name ->
        PlaylistStore.getIds(this, name)
    }
    return Backup.Data(
        channels = DownloadStore(this).loadChannels(),
        playlists = playlists,
        favoriteIds = FavoritesStore.ids(this),
        settings = currentSettings(this),
        channelRules = ChannelRulesStore(this).all(),
        collections = CollectionStore(this).load(),
        smartPlaylists = SmartPlaylistStore(this).load(),
        playlistRefs = playlists.mapValues { (_, ids) ->
            PortableBackupOps.refsFor(ids, songs)
        },
        favoriteRefs = PortableBackupOps.refsFor(
            FavoritesStore.ids(this), songs
        ),
        savedThemes = AppThemeStore.savedThemes(this),
        // 2.12.0: bytes das fotos de fundo (atual + temas)
        // para o backup restaurar a foto em outro celular.
        wallpaperImages = run {
            val ids = LinkedHashSet<String>()
            val current = AppearanceStore.load(this)
            if (current.hasWallpaper) ids.add(current.wallpaperId)
            AppThemeStore.savedThemes(this).forEach { theme ->
                val a = theme.snapshot.appearance
                if (a.hasWallpaper) ids.add(a.wallpaperId)
            }
            ids.mapNotNull { id ->
                WallpaperStore.base64Of(this, id)?.let { id to it }
            }.toMap()
        }
    )
}

/**
 * 60: tenta encaixar referências pendentes de backup na
 * biblioteca atual; o que casar entra na playlist/favoritas e
 * sai da lista de pendentes. Silencioso e sem apagar nada.
 */
internal fun MainActivity.rematchPortablePending(songs: List<Song>) {
    try {
        val pendingPlaylists = PortablePendingStore.loadPlaylists(this)
        val pendingFavorites = PortablePendingStore.loadFavorites(this)
        if (pendingPlaylists.isEmpty() && pendingFavorites.isEmpty()) {
            return
        }
        val remainingPlaylists =
            LinkedHashMap<String, List<Backup.SongRef>>()
        for ((name, refs) in pendingPlaylists) {
            val result = PortableBackupOps.match(refs, songs)
            if (result.matchedIds.isNotEmpty()) {
                PlaylistStore.create(this, name)
                result.matchedIds.forEach {
                    PlaylistStore.addSong(this, name, it)
                }
            }
            if (result.unmatched.isNotEmpty()) {
                remainingPlaylists[name] = result.unmatched
            }
        }
        val favResult = PortableBackupOps.match(pendingFavorites, songs)
        if (favResult.matchedIds.isNotEmpty()) {
            FavoritesStore.setAll(
                this, FavoritesStore.ids(this) + favResult.matchedIds
            )
        }
        PortablePendingStore.save(
            this, remainingPlaylists, favResult.unmatched
        )
    } catch (ignored: Throwable) {
    }
}

internal fun MainActivity.runAutoBackup(manual: Boolean) {
    val store = AutoBackupStore(this)
    val treeUriText = store.treeUri ?: return
    Thread {
        val ok = try {
            writeAutoBackup(Uri.parse(treeUriText))
        } catch (ignored: Throwable) {
            false
        }
        if (ok) {
            store.markBackupDone()
        }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            when {
                ok && manual -> Toast.makeText(
                    this, "Backup feito ☀️", Toast.LENGTH_SHORT
                ).show()
                !ok && manual -> Toast.makeText(
                    this,
                    "Não consegui fazer o backup. Confira a pasta " +
                        "escolhida em Configurações avançadas → Backup automático.",
                    Toast.LENGTH_LONG
                ).show()
                !ok && store.shouldWarnFailure() -> {
                    store.markFailureWarned()
                    Toast.makeText(
                        this,
                        "O backup automático falhou. Confira a pasta " +
                            "em Configurações avançadas → Backup automático.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }.start()
}

internal fun MainActivity.readDocumentBytes(uri: Uri): ByteArray? = try {
    contentResolver.openInputStream(uri)?.use { it.readBytes() }
} catch (ignored: Exception) {
    null
}

/** Documento relido confere byte a byte e parseia como backup. */
internal fun MainActivity.documentMatches(uri: Uri, bytes: ByteArray): Boolean {
    val reread = readDocumentBytes(uri) ?: return false
    return reread.contentEquals(bytes) &&
        Backup.parseJson(reread.toString(Charsets.UTF_8)) != null
}

internal fun MainActivity.deleteTreeDocument(uri: Uri) {
    try {
        DocumentsContract.deleteDocument(contentResolver, uri)
    } catch (ignored: Exception) {
    }
}

/**
 * Escreve o backup rotativo na árvore SAF: o atual vira
 * "anterior" e o novo entra como atual.
 *
 * 2.16.2 (nunca perder backup por falha transitória): o
 * backup novo é gravado primeiro num temporário da pasta,
 * relido e parseado; só então o atual (se parseável) é
 * copiado para "anterior" com conferência — se não der
 * para preservar o anterior, aborta SEM truncar o atual.
 * A escrita final no atual também é conferida relendo; se
 * falhar, tenta restaurar o conteúdo antigo e, se nem isso
 * der, o temporário válido fica na pasta como reserva
 * (a restauração tenta ele por último).
 */
internal fun MainActivity.writeAutoBackup(treeUri: Uri): Boolean {
    val json = Backup.buildJson(currentBackupData())
        .toByteArray(Charsets.UTF_8)
    if (Backup.parseJson(json.toString(Charsets.UTF_8)) == null) {
        return false
    }
    var children = listTreeChildren(treeUri) ?: return false
    // Temporário de uma rotação interrompida sai antes.
    children.filter { it.second == AUTO_BACKUP_TEMP_NAME }
        .forEach { deleteTreeDocument(it.first) }
    children = listTreeChildren(treeUri) ?: return false
    // 2.0.0: se só existe o arquivo da época Sol Player, ele é o
    // "atual" a rotacionar; o novo entra com o nome Multi Music.
    val current = AutoBackupPolicy.CURRENT_CANDIDATES
        .firstNotNullOfOrNull { name ->
            children.filter { it.second == name }
                .takeIf { it.isNotEmpty() }
        } ?: emptyList()
    val previous = children.filter {
        it.second == AutoBackupPolicy.PREVIOUS_FILE_NAME
    }
    val currentUri = current.firstOrNull()?.first
    val oldBytes = if (currentUri != null) {
        readDocumentBytes(currentUri)
    } else {
        null
    }
    if (currentUri != null && oldBytes == null) {
        // Atual ilegível agora: não trunca nada, tenta depois.
        return false
    }
    val oldParseable = oldBytes != null && oldBytes.isNotEmpty() &&
        Backup.parseJson(oldBytes.toString(Charsets.UTF_8)) != null
    // 1) Novo backup no temporário, conferido relendo.
    val tempUri = createTreeDocument(treeUri, AUTO_BACKUP_TEMP_NAME)
        ?: return false
    if (!writeDocumentBytes(tempUri, json) ||
        !documentMatches(tempUri, json)
    ) {
        deleteTreeDocument(tempUri)
        return false
    }
    // 2) Preserva o atual como "anterior" (só se ele for um
    // backup válido; atual corrompido não pode sobrescrever
    // o anterior bom). Falha aqui aborta sem truncar o atual.
    var writtenPreviousUri: Uri? = previous.firstOrNull()?.first
    var rotated = false
    if (oldParseable && oldBytes != null) {
        val previousUri = previous.firstOrNull()?.first
            ?: createTreeDocument(
                treeUri, AutoBackupPolicy.PREVIOUS_FILE_NAME
            )
        val previousOldBytes =
            previousUri?.let { readDocumentBytes(it) }
        if (previousUri == null ||
            !writeDocumentBytes(previousUri, oldBytes) ||
            !documentMatches(previousUri, oldBytes)
        ) {
            // Tenta devolver o "anterior" como estava.
            if (previousUri != null && previousOldBytes != null &&
                previousOldBytes.isNotEmpty()
            ) {
                writeDocumentBytes(previousUri, previousOldBytes)
            }
            deleteTreeDocument(tempUri)
            return false
        }
        writtenPreviousUri = previousUri
        rotated = true
    }
    // 3) Novo entra como atual, conferido relendo.
    val reusableUri = current.firstOrNull {
        it.second == AutoBackupPolicy.CURRENT_FILE_NAME
    }?.first
    val targetUri = reusableUri
        ?: createTreeDocument(treeUri, AutoBackupPolicy.CURRENT_FILE_NAME)
    if (targetUri == null) {
        deleteTreeDocument(tempUri)
        return false
    }
    if (!writeDocumentBytes(targetUri, json) ||
        !documentMatches(targetUri, json)
    ) {
        if (reusableUri != null && oldBytes != null &&
            oldBytes.isNotEmpty()
        ) {
            // Devolve o atual antigo; se nem isso conferir,
            // o temporário válido fica como reserva.
            if (writeDocumentBytes(targetUri, oldBytes) &&
                documentMatches(targetUri, oldBytes)
            ) {
                deleteTreeDocument(tempUri)
            }
        } else {
            // Documento novo que não conferiu não pode
            // sombrear o atual antigo (nome legado intacto).
            deleteTreeDocument(targetUri)
            deleteTreeDocument(tempUri)
        }
        return false
    }
    deleteTreeDocument(tempUri)
    // Limpa duplicados homônimos (provedores SAF às vezes criam
    // " (1)") e nomes antigos já substituídos. Sem rotação,
    // os "anterior" antigos ficam: podem ser o único reserva.
    val keep = HashSet<String>()
    keep.add(targetUri.toString())
    writtenPreviousUri?.let { keep.add(it.toString()) }
    if (!rotated) {
        val previousNames = setOf(
            AutoBackupPolicy.PREVIOUS_FILE_NAME,
            AutoBackupPolicy.MULTI_PREVIOUS_FILE_NAME,
            AutoBackupPolicy.LEGACY_PREVIOUS_FILE_NAME
        )
        children.filter { it.second in previousNames }
            .forEach { keep.add(it.first.toString()) }
    }
    for ((uri, name) in listTreeChildren(treeUri).orEmpty()) {
        if (AutoBackupPolicy.isBackupFileName(name) &&
            uri.toString() !in keep
        ) {
            deleteTreeDocument(uri)
        }
    }
    return true
}

/**
 * Filhos da árvore SAF; null = provedor não respondeu
 * (cursor nulo), que NÃO é pasta vazia (2.16.2).
 */
internal fun MainActivity.listTreeChildren(
    treeUri: Uri
): List<Pair<Uri, String>>? {
    val result = ArrayList<Pair<Uri, String>>()
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
        treeUri, DocumentsContract.getTreeDocumentId(treeUri)
    )
    val cursor = contentResolver.query(
        childrenUri,
        arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        ),
        null, null, null
    ) ?: return null
    cursor.use { cursor ->
        val idCol = cursor.getColumnIndex(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID
        )
        val nameCol = cursor.getColumnIndex(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        while (cursor.moveToNext()) {
            if (idCol < 0 || nameCol < 0) break
            val docId = cursor.getString(idCol) ?: continue
            val name = cursor.getString(nameCol) ?: continue
            result.add(
                DocumentsContract.buildDocumentUriUsingTree(
                    treeUri, docId
                ) to name
            )
        }
    }
    return result
}

internal fun MainActivity.createTreeDocument(treeUri: Uri, name: String): Uri? =
    try {
        DocumentsContract.createDocument(
            contentResolver,
            DocumentsContract.buildDocumentUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri)
            ),
            "application/json",
            name
        )
    } catch (ignored: Exception) {
        null
    }

internal fun MainActivity.writeDocumentBytes(uri: Uri, bytes: ByteArray): Boolean =
    try {
        // "wt" trunca antes de escrever: nunca sobra resto do antigo.
        contentResolver.openOutputStream(uri, "wt")?.use { out ->
            out.write(bytes)
            out.flush()
        } != null
    } catch (ignored: Exception) {
        false
    }

internal fun MainActivity.restoreAutoBackup() {
    val store = AutoBackupStore(this)
    val treeUriText = store.treeUri
    if (treeUriText == null) {
        Toast.makeText(
            this, "Nenhuma pasta de backup escolhida ainda.",
            Toast.LENGTH_LONG
        ).show()
        return
    }
    Thread {
        val result = try {
            val treeUri = Uri.parse(treeUriText)
            val children = listTreeChildren(treeUri)
                ?: throw IllegalStateException("pasta ilegível")
            // 2.16.2: tenta atual -> anterior -> nomes antigos
            // (e o temporário de rotação interrompida) até
            // achar um que leia e parseie; arquivo atual
            // corrompido/ilegível não esconde o reserva bom.
            val names = AutoBackupPolicy.RESTORE_FILE_NAMES +
                AUTO_BACKUP_TEMP_NAME
            var backup: Backup.Data? = null
            for (name in names) {
                if (backup != null) break
                for ((uri, childName) in children) {
                    if (childName != name) continue
                    val text = readDocumentBytes(uri)
                        ?.toString(Charsets.UTF_8) ?: continue
                    backup = Backup.parseJson(text)
                    if (backup != null) break
                }
            }
            val found = backup
                ?: throw IllegalStateException("sem backup válido")
            applyBackupData(found)
        } catch (ignored: Throwable) {
            "Não achei um backup válido na pasta escolhida."
        }
        runOnUiThread {
            Toast.makeText(this, result, Toast.LENGTH_LONG).show()
            refreshList()
        }
    }.start()
}

/**
 * Settings do backup completado com o atual nos campos que
 * o JSON não trazia (2.16.2). Sem registro de presença
 * (origem não é parse), devolve como veio.
 */
internal fun MainActivity.mergedSettings(
    imported: Backup.Settings
): Backup.Settings {
    if (imported.presentFields.isEmpty()) return imported
    val current = try {
        currentSettings(this)
    } catch (ignored: Throwable) {
        return imported
    }
    val present = imported.presentFields
    fun str(field: String, value: String, fallback: String): String =
        if (field in present && value.isNotBlank()) value else fallback
    return imported.copy(
        themeId = str("themeId", imported.themeId, current.themeId),
        backgroundId = str(
            "backgroundId", imported.backgroundId, current.backgroundId
        ),
        crossfadeSeconds = if ("crossfadeSeconds" in present) {
            imported.crossfadeSeconds
        } else {
            current.crossfadeSeconds
        },
        normalizeVolume = if ("normalizeVolume" in present) {
            imported.normalizeVolume
        } else {
            current.normalizeVolume
        },
        skipSilence = if ("skipSilence" in present) {
            imported.skipSilence
        } else {
            current.skipSilence
        },
        wifiOnly = if ("wifiOnly" in present) {
            imported.wifiOnly
        } else {
            current.wifiOnly
        },
        accentCustom = if ("accentCustom" in present) {
            imported.accentCustom
        } else {
            current.accentCustom
        },
        colorMode = str(
            "colorMode", imported.colorMode, current.colorMode
        ),
        cardStyle = str(
            "cardStyle", imported.cardStyle, current.cardStyle
        ),
        coverShape = str(
            "coverShape", imported.coverShape, current.coverShape
        ),
        coverFill = str(
            "coverFill", imported.coverFill, current.coverFill
        ),
        density = str("density", imported.density, current.density),
        fontSize = str(
            "fontSize", imported.fontSize, current.fontSize
        ),
        playerStyle = str(
            "playerStyle", imported.playerStyle, current.playerStyle
        ),
        libraryLayout = str(
            "libraryLayout", imported.libraryLayout,
            current.libraryLayout
        ),
        animations = if ("animations" in present) {
            imported.animations
        } else {
            current.animations
        },
        outlines = if ("outlines" in present) {
            imported.outlines
        } else {
            current.outlines
        },
        wallpaperId = if ("wallpaperId" in present) {
            imported.wallpaperId
        } else {
            current.wallpaperId
        },
        wallpaperOpacity = if ("wallpaperOpacity" in present) {
            imported.wallpaperOpacity
        } else {
            current.wallpaperOpacity
        },
        wallpaperSpotlight = if ("wallpaperSpotlight" in present) {
            imported.wallpaperSpotlight
        } else {
            current.wallpaperSpotlight
        },
        beatVisualizer = if ("beatVisualizer" in present) {
            imported.beatVisualizer
        } else {
            current.beatVisualizer
        },
        beatStyle = if ("beatStyle" in present) {
            imported.beatStyle
        } else {
            current.beatStyle
        },
        audioQuality = str(
            "audioQuality", imported.audioQuality,
            current.audioQuality
        ),
        videoQuality = if ("videoQuality" in present) {
            imported.videoQuality
        } else {
            current.videoQuality
        },
        lyricsAutoSearch = if ("lyricsAutoSearch" in present) {
            imported.lyricsAutoSearch
        } else {
            current.lyricsAutoSearch
        },
        downloadTheme = str(
            "downloadTheme", imported.downloadTheme,
            current.downloadTheme
        ),
        // Sem download_appearance mas com download_theme, o
        // applySettings converte o atalho; completar com o
        // atual aqui esconderia o tema importado.
        downloadAppearance = when {
            "downloadAppearance" in present ->
                imported.downloadAppearance
            imported.downloadTheme.isNotBlank() &&
                "downloadTheme" in present -> null
            else -> current.downloadAppearance
        }
    )
}

/** Mescla um backup no aparelho (importar/restaurar), sem apagar nada. */
internal fun MainActivity.applyBackupData(backup: Backup.Data): String {
    val mergedChannels = Backup.mergeChannels(
        DownloadStore(this).loadChannels(), backup.channels
    )
    DownloadStore(this).saveChannels(mergedChannels)
    // 60: encaixa por ID e, se não achar (outro celular), por
    // nome/artista/duração. O que não encaixar fica pendente e
    // entra sozinho quando a música aparecer neste aparelho.
    val library = allSongs.ifEmpty {
        try {
            MusicRepository.loadSongs(this)
        } catch (ignored: Throwable) {
            emptyList()
        }
    }
    var matchedCount = 0
    var pendingCount = 0
    val pendingPlaylists = PortablePendingStore.loadPlaylists(this)
        .toMutableMap()
    val playlistNames = backup.playlists.keys + backup.playlistRefs.keys
    for (name in playlistNames) {
        PlaylistStore.create(this, name)
        val refs = backup.playlistRefs[name]
            ?: (backup.playlists[name] ?: emptyList()).map {
                Backup.SongRef(id = it)
            }
        val result = PortableBackupOps.match(refs, library)
        matchedCount += result.matchedIds.size
        pendingCount += result.unmatched.size
        result.matchedIds.forEach { PlaylistStore.addSong(this, name, it) }
        if (result.unmatched.isNotEmpty()) {
            pendingPlaylists[name] = PortablePendingStore.mergeRefs(
                pendingPlaylists[name] ?: emptyList(), result.unmatched
            )
        }
    }
    val favoriteRefs = backup.favoriteRefs.ifEmpty {
        backup.favoriteIds.map { Backup.SongRef(id = it) }
    }
    val favResult = PortableBackupOps.match(favoriteRefs, library)
    matchedCount += favResult.matchedIds.size
    pendingCount += favResult.unmatched.size
    val favs = FavoritesStore.ids(this) + favResult.matchedIds
    FavoritesStore.setAll(this, favs)
    PortablePendingStore.save(
        this, pendingPlaylists,
        PortablePendingStore.mergeRefs(
            PortablePendingStore.loadFavorites(this),
            favResult.unmatched
        )
    )
    // 1.11.0: mescla regras/coleções/playlists inteligentes sem
    // apagar o que já existe neste aparelho (o local ganha em
    // caso de mesmo id/nome; coleção une palavras e músicas).
    if (backup.channelRules.isNotEmpty()) {
        val store = ChannelRulesStore(this)
        val merged = store.all().toMutableList()
        val knownIds = merged.map { it.channelId }.toSet()
        merged.addAll(
            backup.channelRules.filter { it.channelId !in knownIds }
        )
        store.saveAll(merged)
    }
    if (backup.smartPlaylists.isNotEmpty()) {
        val store = SmartPlaylistStore(this)
        val merged = store.load().toMutableList()
        val knownIds = merged.map { it.id }.toSet()
        merged.addAll(
            backup.smartPlaylists.filter { it.id !in knownIds }
        )
        store.save(merged)
    }
    if (backup.collections.isNotEmpty()) {
        val store = CollectionStore(this)
        val merged = store.load().toMutableList()
        for (imported in backup.collections) {
            val index = merged.indexOfFirst {
                it.name.equals(imported.name, ignoreCase = true)
            }
            if (index < 0) {
                merged.add(imported)
            } else {
                val local = merged[index]
                val keywords = (local.keywords.split(",") +
                    imported.keywords.split(","))
                    .map { it.trim() }.filter { it.isNotBlank() }
                    .distinctBy { normalizeForMatch(it) }
                merged[index] = local.copy(
                    keywords = keywords.joinToString(", "),
                    manualIds = (local.manualIds +
                        imported.manualIds).distinct(),
                    removedIds = (local.removedIds +
                        imported.removedIds).distinct()
                )
            }
        }
        store.save(merged)
    }
    // 2.12.0: fotos de fundo do backup entram antes de
    // aplicar visual/temas, para a foto já existir no disco.
    backup.wallpaperImages.forEach { (id, base64) ->
        WallpaperStore.restoreBase64(this, id, base64)
    }
    // 2.1.0: temas personalizados mesclam sem apagar os locais.
    if (backup.savedThemes.isNotEmpty()) {
        AppThemeStore.saveThemes(
            this,
            AppThemes.merge(
                AppThemeStore.savedThemes(this), backup.savedThemes
            )
        )
    }
    // Backup antigo (v1) não tem ajustes: não mexe nos atuais.
    // 2.16.2: settings parcial completa os campos ausentes
    // com os valores atuais — importar não reseta a
    // personalização que o backup nem mencionava.
    backup.settings?.let { settings ->
        applySettings(this, mergedSettings(settings))
        PlayerManager.init(this)
        SolWidgetProvider.updateAll(this)
    }
    val portableNote = when {
        matchedCount == 0 && pendingCount == 0 -> ""
        pendingCount == 0 ->
            " $matchedCount músicas encaixaram nas playlists/favoritas."
        else ->
            " $matchedCount músicas encaixaram; $pendingCount ainda " +
                "não estão neste celular e entram sozinhas quando " +
                "você baixar."
    }
    return "Backup restaurado: ${backup.channels.size} canais, " +
        "${playlistNames.size} playlists, " +
        "${backup.favoriteIds.size} favoritas, " +
        "${backup.collections.size} coleções, " +
        "${backup.smartPlaylists.size} regras, " +
        "${backup.savedThemes.size} temas ☀️" + portableNote
}
