package com.sol.player

import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Editar música (1.6.0): título/artista/álbum/capa gravados de verdade.
 *
 * - MediaStore: colunas TITLE/ARTIST/ALBUM atualizadas.
 * - MP3: ID3v2.4 reescrito no arquivo (TIT2/TPE1/TALB/APIC),
 *   preservando o áudio byte a byte depois da tag antiga.
 * - Capa escolhida também fica como override privado do app
 *   (custom_covers/<id>.jpg), então funciona para qualquer formato.
 * - Escrita sem permissão pede o consentimento do sistema
 *   (createWriteRequest API 30+, RecoverableSecurityException no 10).
 */
object SongEditor {

    data class EditRequest(
        val song: Song,
        val title: String,
        val artist: String,
        val album: String,
        val cover: Bitmap?,
        val coverChanged: Boolean
    )

    sealed class Result {
        data class Success(val updated: Song) : Result()
        data class NeedsConsent(val sender: IntentSender) : Result()
        data class Failure(val message: String) : Result()
    }

    /** Validação pura do formulário. Null = válido. */
    fun validate(title: String, artist: String, album: String): String? = when {
        title.isBlank() -> "O título não pode ficar vazio."
        title.length > 200 -> "Título longo demais (máx. 200)."
        artist.length > 200 -> "Artista longo demais (máx. 200)."
        album.length > 200 -> "Álbum longo demais (máx. 200)."
        else -> null
    }

    fun customCoverFile(context: Context, songId: Long): File =
        File(File(context.filesDir, "custom_covers"), "$songId.jpg")

    fun saveCustomCover(context: Context, songId: Long, bitmap: Bitmap): Boolean =
        try {
            val file = customCoverFile(context, songId)
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
            true
        } catch (ignored: Exception) { false }

    fun deleteCustomCover(context: Context, songId: Long) {
        try { customCoverFile(context, songId).delete() } catch (ignored: Exception) { }
    }

    /** Recorte quadrado central (puro o bastante para a UI). */
    fun squareCrop(source: Bitmap, maxSize: Int = 800): Bitmap {
        val side = minOf(source.width, source.height)
        val x = (source.width - side) / 2
        val y = (source.height - side) / 2
        val cropped = Bitmap.createBitmap(source, x, y, side, side)
        return if (side > maxSize) {
            Bitmap.createScaledBitmap(cropped, maxSize, maxSize, true)
        } else cropped
    }

    /**
     * Onde o áudio começa num MP3: pula a tag ID3v2 se houver.
     * Puro/testável (cabeçalho de 10 bytes + tamanho synchsafe).
     */
    fun id3AudioOffset(bytes: ByteArray): Int {
        if (bytes.size < 10) return 0
        if (bytes[0] != 'I'.code.toByte() ||
            bytes[1] != 'D'.code.toByte() ||
            bytes[2] != '3'.code.toByte()
        ) return 0
        val flags = bytes[5].toInt() and 0xFF
        val size = ((bytes[6].toInt() and 0x7F) shl 21) or
            ((bytes[7].toInt() and 0x7F) shl 14) or
            ((bytes[8].toInt() and 0x7F) shl 7) or
            (bytes[9].toInt() and 0x7F)
        var offset = 10 + size
        if (flags and 0x10 != 0) offset += 10 // rodapé ID3v2.4
        return if (offset in 0..bytes.size) offset else 0
    }

    /** Extrai o JPEG do frame APIC existente (para preservar a capa). */
    fun extractApicJpeg(bytes: ByteArray): ByteArray? {
        val audioStart = id3AudioOffset(bytes)
        if (audioStart <= 10) return null
        val major = bytes[3].toInt() and 0xFF
        var pos = 10
        while (pos + 10 <= audioStart) {
            val id = String(bytes, pos, 4, Charsets.ISO_8859_1)
            if (id[0] == '\u0000') break
            val frameSize = if (major >= 4) {
                ((bytes[pos + 4].toInt() and 0x7F) shl 21) or
                    ((bytes[pos + 5].toInt() and 0x7F) shl 14) or
                    ((bytes[pos + 6].toInt() and 0x7F) shl 7) or
                    (bytes[pos + 7].toInt() and 0x7F)
            } else {
                ((bytes[pos + 4].toInt() and 0xFF) shl 24) or
                    ((bytes[pos + 5].toInt() and 0xFF) shl 16) or
                    ((bytes[pos + 6].toInt() and 0xFF) shl 8) or
                    (bytes[pos + 7].toInt() and 0xFF)
            }
            if (frameSize < 0 || pos + 10 + frameSize > audioStart) break
            if (id == "APIC" && frameSize > 4) {
                val start = pos + 10
                // encoding(1) + mime\0 + tipo(1) + descrição\0 + imagem
                var p = start + 1
                while (p < start + frameSize && bytes[p] != 0.toByte()) p++
                p += 2 // \0 do mime + picture type
                val encoding = bytes[start].toInt() and 0xFF
                if (encoding == 1 || encoding == 2) {
                    while (p + 1 < start + frameSize &&
                        !(bytes[p] == 0.toByte() && bytes[p + 1] == 0.toByte())
                    ) p += 2
                    p += 2
                } else {
                    while (p < start + frameSize && bytes[p] != 0.toByte()) p++
                    p += 1
                }
                val imgStart = p
                val imgEnd = start + frameSize
                if (imgStart in start until imgEnd) {
                    return bytes.copyOfRange(imgStart, imgEnd)
                }
                return null
            }
            pos += 10 + frameSize
        }
        return null
    }

    /** MP3 novo = tag nova + áudio original intacto. Puro/testável. */
    fun rewriteMp3(
        original: ByteArray,
        title: String,
        artist: String,
        album: String,
        coverJpeg: ByteArray?
    ): ByteArray {
        val audioStart = id3AudioOffset(original)
        val tag = Id3.buildTag(title, artist, album, "", "", coverJpeg)
        val out = ByteArrayOutputStream(tag.size + original.size - audioStart)
        out.write(tag)
        out.write(original, audioStart, original.size - audioStart)
        return out.toByteArray()
    }

    fun performEdit(context: Context, request: EditRequest): Result {
        val song = request.song
        val title = request.title.trim()
        val artist = request.artist.trim().ifBlank { "Artista desconhecido" }
        val album = request.album.trim().ifBlank { "Álbum desconhecido" }
        validate(title, artist, album)?.let { return Result.Failure(it) }

        // Capa override privada primeiro: nunca falha por permissão.
        if (request.coverChanged && request.cover != null) {
            saveCustomCover(context, song.id, request.cover)
        }

        val uri = Uri.parse(song.uri)
        val isMp3 = song.path.lowercase().endsWith(".mp3")
        if (isMp3) {
            val writeResult = writeMp3Tag(context, uri, request, title, artist, album)
            if (writeResult != null) return writeResult
        }
        // Colunas do MediaStore (título/artista/álbum).
        try {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.ARTIST, artist)
                put(MediaStore.Audio.Media.ALBUM, album)
            }
            context.contentResolver.update(uri, values, null, null)
        } catch (e: RecoverableSecurityException) {
            return consentOrFailure(context, uri, e)
        } catch (e: SecurityException) {
            return consentOrFailure(context, uri, null)
        } catch (ignored: Exception) {
            // Coluna pode ser derivada da tag em alguns aparelhos; a tag
            // já foi gravada e o rescan abaixo atualiza a biblioteca.
        }
        try {
            android.media.MediaScannerConnection.scanFile(
                context, arrayOf(song.path), null, null
            )
        } catch (ignored: Exception) { }
        AlbumArtLoader.invalidate(song.id)
        AudioAnalyzer.invalidate(context, song.id)
        val updated = song.copy(
            title = title, artist = artist, album = album,
            dateModified = System.currentTimeMillis() / 1000
        )
        return Result.Success(updated)
    }

    /** Cópia temporária do original antes de truncar (2.16.2). */
    private fun editBackupFile(context: Context, songId: Long): File =
        File(File(context.filesDir, "song_edit_backup"), "$songId.mp3")

    /** Grava e sincroniza a cópia; false = não truncar o original. */
    private fun saveEditBackup(file: File, bytes: ByteArray): Boolean =
        try {
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { out ->
                out.write(bytes)
                out.flush()
                try { out.fd.sync() } catch (ignored: Exception) { }
            }
            file.length() == bytes.size.toLong()
        } catch (ignored: Exception) { false }

    private fun readUriBytes(context: Context, uri: Uri): ByteArray? =
        try {
            context.contentResolver.openInputStream(uri)?.use {
                it.readBytes()
            }
        } catch (ignored: Exception) { null }

    /**
     * Escreve [bytes] no uri e confere relendo byte a byte.
     * 1 = conferiu; 0 = releu e difere (truncado/corrompido);
     * -1 = escreveu sem erro mas não conseguiu reler agora
     * (ilegível transitório não justifica truncar de novo);
     * 2 = nem abriu para gravar (nada foi truncado).
     */
    private fun writeAndVerify(
        context: Context, uri: Uri, bytes: ByteArray
    ): Int {
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: return 2
        out.use {
            it.write(bytes)
            it.flush()
        }
        val reread = readUriBytes(context, uri) ?: return -1
        return if (reread.size == bytes.size &&
            reread.contentEquals(bytes)
        ) 1 else 0
    }

    /**
     * Null = gravou; senão o Result para devolver (consentimento/erro).
     *
     * 2.16.2: substituir arquivo do MediaStore de forma atômica
     * não é viável (o "wt" trunca o próprio arquivo), então o
     * original é copiado para um temporário privado ANTES de
     * truncar, o MP3 novo é validado em memória (tag parseável +
     * áudio original intacto no fim) e, depois de gravar, relido
     * e conferido. Qualquer falha restaura o original da cópia;
     * se nem restaurar der, a cópia fica guardada e a próxima
     * edição recupera dela se o arquivo estiver truncado.
     */
    private fun writeMp3Tag(
        context: Context,
        uri: Uri,
        request: EditRequest,
        title: String,
        artist: String,
        album: String
    ): Result? {
        var original = readUriBytes(context, uri)
            ?: return Result.Failure("Não consegui ler o arquivo da música.")
        val backupFile = editBackupFile(context, request.song.id)
        // Cópia de uma edição anterior que não terminou (processo
        // morreu no meio do "wt"): se o arquivo atual está menor
        // que o áudio sozinho, ele foi truncado — o original de
        // verdade é a cópia. Arquivo atual íntegro: cópia velha sai.
        if (backupFile.isFile && backupFile.length() > 0L) {
            val saved = try { backupFile.readBytes() }
                catch (ignored: Exception) { null }
            val savedAudio = if (saved != null) {
                saved.size - id3AudioOffset(saved)
            } else {
                0
            }
            if (saved != null && savedAudio > 0 &&
                original.size < savedAudio
            ) {
                original = saved
            } else {
                try { backupFile.delete() } catch (ignored: Exception) { }
            }
        }
        if (original.isEmpty()) {
            return Result.Failure("Arquivo da música vazio ou ilegível.")
        }
        val coverJpeg: ByteArray? = when {
            request.coverChanged && request.cover != null -> {
                val out = ByteArrayOutputStream()
                request.cover.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.toByteArray()
            }
            else -> extractApicJpeg(original)
        }
        val rewritten = rewriteMp3(original, title, artist, album, coverJpeg)
        // Validação antes de tocar no arquivo: tag nova parseável
        // e áudio original byte a byte depois dela.
        val audioStart = id3AudioOffset(original)
        val newTagSize = id3AudioOffset(rewritten)
        val audioIntact = newTagSize in 10 until rewritten.size &&
            rewritten.size - newTagSize == original.size - audioStart &&
            rewritten.copyOfRange(newTagSize, rewritten.size)
                .contentEquals(
                    original.copyOfRange(audioStart, original.size)
                )
        if (!audioIntact) {
            return Result.Failure(
                "Não consegui preparar a edição; a música não foi alterada."
            )
        }
        // Sem cópia de segurança gravada, não trunca o original.
        if (!saveEditBackup(backupFile, original)) {
            return Result.Failure(
                "Não consegui guardar uma cópia de segurança da " +
                    "música; a edição não foi gravada."
            )
        }
        var truncationStarted = false
        return try {
            truncationStarted = true
            when (writeAndVerify(context, uri, rewritten)) {
                1 -> {
                    try { backupFile.delete() }
                    catch (ignored: Exception) { }
                    null
                }
                2 -> {
                    try { backupFile.delete() }
                    catch (ignored: Exception) { }
                    Result.Failure(
                        "Não consegui abrir o arquivo para gravar; " +
                            "a música foi mantida como estava."
                    )
                }
                -1 -> Result.Failure(
                    "Gravei a edição, mas não consegui conferir o " +
                        "arquivo agora. Uma cópia da música ficou " +
                        "guardada no app por segurança."
                )
                else -> restoreOriginal(
                    context, uri, original, backupFile
                )
            }
        } catch (e: RecoverableSecurityException) {
            if (!truncationStarted) {
                try { backupFile.delete() } catch (ignored: Exception) { }
                consentOrFailure(context, uri, e)
            } else {
                // Pode ter truncado antes de pedir consentimento:
                // tenta restaurar; se a restauração também pedir
                // consentimento, a cópia fica para a próxima edição
                // recuperar (ver início desta função).
                val restored = try {
                    writeAndVerify(context, uri, original) == 1
                } catch (ignored: Exception) { false }
                if (restored) {
                    try { backupFile.delete() }
                    catch (ignored: Exception) { }
                }
                consentOrFailure(context, uri, e)
            }
        } catch (e: SecurityException) {
            if (!truncationStarted) {
                try { backupFile.delete() } catch (ignored: Exception) { }
                consentOrFailure(context, uri, null)
            } else {
                val restored = try {
                    writeAndVerify(context, uri, original) == 1
                } catch (ignored: Exception) { false }
                if (restored) {
                    try { backupFile.delete() }
                    catch (ignored: Exception) { }
                }
                consentOrFailure(context, uri, null)
            }
        } catch (ignored: Exception) {
            if (truncationStarted) {
                restoreOriginal(context, uri, original, backupFile)
            } else {
                try { backupFile.delete() } catch (ignored2: Exception) { }
                Result.Failure("Não consegui gravar a edição no arquivo.")
            }
        }
    }

    /** Restaura o original após falha; mensagem diz o que houve. */
    private fun restoreOriginal(
        context: Context,
        uri: Uri,
        original: ByteArray,
        backupFile: File
    ): Result {
        val restored = try {
            writeAndVerify(context, uri, original) == 1
        } catch (ignored: Exception) { false }
        return if (restored) {
            try { backupFile.delete() } catch (ignored: Exception) { }
            Result.Failure(
                "Não consegui gravar a edição; a música foi " +
                    "mantida como estava."
            )
        } else {
            // Cópia preservada de propósito: a próxima edição
            // recupera o áudio dela se o arquivo ficou truncado.
            Result.Failure(
                "Não consegui gravar a edição nem restaurar a " +
                    "música agora. Uma cópia dela ficou guardada " +
                    "no app; tente editar de novo."
            )
        }
    }

    private fun consentOrFailure(
        context: Context,
        uri: Uri,
        recoverable: RecoverableSecurityException?
    ): Result {
        return try {
            val sender = when {
                Build.VERSION.SDK_INT >= 30 ->
                    MediaStore.createWriteRequest(
                        context.contentResolver, listOf(uri)
                    ).intentSender
                recoverable != null ->
                    recoverable.userAction.actionIntent.intentSender
                else -> null
            }
            if (sender != null) Result.NeedsConsent(sender)
            else Result.Failure("Sem permissão para editar este arquivo.")
        } catch (ignored: Exception) {
            Result.Failure("Sem permissão para editar este arquivo.")
        }
    }
}

/** Compartilhar (1.6.0): nomes seguros e montagem do ZIP de playlist. */
object ShareOps {

    /** Nome de arquivo seguro para entrada do ZIP. Puro/testável. */
    fun safeEntryName(title: String, artist: String, extension: String): String {
        val base = listOf(artist, title)
            .filter { it.isNotBlank() }
            .joinToString(" - ")
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(120)
            .ifBlank { "musica" }
        val ext = extension.lowercase().trimStart('.')
            .filter { it.isLetterOrDigit() }
            .ifBlank { "mp3" }
        return "$base.$ext"
    }

    /** Evita nomes repetidos dentro do ZIP: "nome (2).mp3". Puro. */
    fun uniqueEntryNames(names: List<String>): List<String> {
        val seen = HashMap<String, Int>()
        return names.map { name ->
            val count = (seen[name] ?: 0) + 1
            seen[name] = count
            if (count == 1) name
            else {
                val dot = name.lastIndexOf('.')
                if (dot > 0) {
                    "${name.substring(0, dot)} ($count)${name.substring(dot)}"
                } else "$name ($count)"
            }
        }
    }

    fun extensionOf(path: String): String =
        path.substringAfterLast('.', "mp3").lowercase()
}

/** Classificação dos gestos da capa (1.6.0). Puro/testável. */
object GestureMath {
    enum class Swipe { NEXT, PREVIOUS, VOLUME_UP, VOLUME_DOWN, NONE }

    fun classify(
        dx: Float, dy: Float,
        velocityX: Float, velocityY: Float,
        minDistance: Float
    ): Swipe {
        val adx = kotlin.math.abs(dx)
        val ady = kotlin.math.abs(dy)
        return when {
            adx > ady && adx > minDistance && kotlin.math.abs(velocityX) > 250 ->
                if (dx < 0) Swipe.NEXT else Swipe.PREVIOUS
            ady > adx * 1.4f && ady > minDistance ->
                if (dy < 0) Swipe.VOLUME_UP else Swipe.VOLUME_DOWN
            else -> Swipe.NONE
        }
    }
}
