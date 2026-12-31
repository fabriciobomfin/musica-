package com.sol.player

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.os.Build
import android.provider.MediaStore

object MusicRepository {

    /** Resultado da leitura: falha de query não é biblioteca vazia. */
    data class LoadResult(
        val songs: List<Song>,
        val ok: Boolean,
        val totalRows: Int = 0,
        val dropped: Map<String, Int> = emptyMap()
    )

    fun loadSongs(context: Context): List<Song> =
        loadSongsResult(context).songs

    /**
     * 2.14.0: nenhuma música some em silêncio. Antes a query
     * exigia IS_MUSIC != 0 e o laço descartava duração < 1s
     * (incluindo duração 0 de metadado não extraído) e DATA
     * nulo — download concluído podia nunca aparecer na lista,
     * sem log nem contagem. Agora a seleção aceita áudio por
     * mime, a decisão por linha é pura/testável
     * (LibraryOps.libraryRowDropReason), DATA nulo deriva a
     * pasta de RELATIVE_PATH, erro numa linha não aborta o
     * cursor inteiro e o Último log registra quantos arquivos
     * havia, quantos entraram e quantos saíram por motivo.
     */
    fun loadSongsResult(context: Context): LoadResult {
        val songs = mutableListOf<Song>()
        val dropped = LinkedHashMap<String, Int>()
        var totalRows = 0
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.IS_MUSIC,
            MediaStore.Audio.Media.MIME_TYPE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection.add(MediaStore.Audio.Media.RELATIVE_PATH)
            projection.add(MediaStore.Audio.Media.DISPLAY_NAME)
        }
        val selection = "(" + MediaStore.Audio.Media.IS_MUSIC +
            " != 0 OR " + MediaStore.Audio.Media.MIME_TYPE +
            " LIKE 'audio/%')"
        var cursor: Cursor? = null
        try {
            cursor = context.contentResolver.query(
                uri, projection.toTypedArray(), selection, null,
                MediaStore.Audio.Media.TITLE + " ASC"
            ) ?: return LoadResult(emptyList(), ok = false)
            cursor.use { c ->
                fun col(name: String) = c.getColumnIndex(name)
                val idCol = col(MediaStore.Audio.Media._ID)
                val titleCol = col(MediaStore.Audio.Media.TITLE)
                val artistCol = col(MediaStore.Audio.Media.ARTIST)
                val albumCol = col(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = col(MediaStore.Audio.Media.ALBUM_ID)
                val durCol = col(MediaStore.Audio.Media.DURATION)
                val dataCol = col(MediaStore.Audio.Media.DATA)
                val dateCol = col(MediaStore.Audio.Media.DATE_ADDED)
                val sizeCol = col(MediaStore.Audio.Media.SIZE)
                val modifiedCol =
                    col(MediaStore.Audio.Media.DATE_MODIFIED)
                val isMusicCol = col(MediaStore.Audio.Media.IS_MUSIC)
                val mimeCol = col(MediaStore.Audio.Media.MIME_TYPE)
                val relativeCol =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        col(MediaStore.Audio.Media.RELATIVE_PATH)
                    } else -1
                while (c.moveToNext()) {
                    totalRows++
                    try {
                        val id = if (idCol >= 0) c.getLong(idCol) else 0L
                        val duration =
                            if (durCol >= 0) c.getLong(durCol) else 0L
                        val isMusic =
                            if (isMusicCol >= 0) c.getInt(isMusicCol)
                            else 1
                        val mime =
                            if (mimeCol >= 0) c.getString(mimeCol)
                            else null
                        val reason = LibraryOps.libraryRowDropReason(
                            isMusic, duration, mime
                        )
                        if (reason != null) {
                            dropped[reason] =
                                (dropped[reason] ?: 0) + 1
                            continue
                        }
                        val path =
                            (if (dataCol >= 0) c.getString(dataCol)
                            else null) ?: ""
                        val relative =
                            if (relativeCol >= 0) {
                                c.getString(relativeCol) ?: ""
                            } else ""
                        val folder = when {
                            path.isNotEmpty() ->
                                path.substringBeforeLast('/', "")
                            relative.isNotEmpty() ->
                                relative.trimEnd('/')
                            else -> ""
                        }
                        songs.add(
                            Song(
                                id = id,
                                title = (if (titleCol >= 0) {
                                    c.getString(titleCol)
                                } else null)?.trim()
                                    ?.ifBlank { null } ?: "Sem título",
                                artist = (if (artistCol >= 0) {
                                    c.getString(artistCol)
                                } else null)?.trim()
                                    ?.ifBlank { null }
                                    ?: "Artista desconhecido",
                                album = (if (albumCol >= 0) {
                                    c.getString(albumCol)
                                } else null)?.trim()
                                    ?.ifBlank { null }
                                    ?: "Álbum desconhecido",
                                albumId = if (albumIdCol >= 0) {
                                    c.getLong(albumIdCol)
                                } else 0L,
                                duration = duration,
                                uri = ContentUris
                                    .withAppendedId(uri, id).toString(),
                                path = path,
                                folder = folder,
                                dateAdded = if (dateCol >= 0) {
                                    c.getLong(dateCol)
                                } else 0,
                                sizeBytes = if (sizeCol >= 0) {
                                    c.getLong(sizeCol)
                                } else 0,
                                dateModified = if (modifiedCol >= 0) {
                                    c.getLong(modifiedCol)
                                } else 0
                            )
                        )
                    } catch (ignored: Exception) {
                        dropped["erro-linha"] =
                            (dropped["erro-linha"] ?: 0) + 1
                    }
                }
            }
        } catch (e: Exception) {
            try {
                DownloadLog.init(context)
                DownloadLog.log(
                    "Biblioteca: falha ao ler o MediaStore (" +
                        e.javaClass.simpleName + ": " + e.message +
                        "); mantendo a lista anterior."
                )
            } catch (ignored: Throwable) {
            }
            return LoadResult(emptyList(), ok = false)
        } finally {
            try { cursor?.close() } catch (ignored: Exception) { }
        }
        val deduped = LibraryOps.dedupeSongs(songs)
        val dupCount = songs.size - deduped.size
        if (dupCount > 0) dropped["duplicada"] = dupCount
        try {
            DownloadLog.init(context)
            DownloadLog.log(
                "Biblioteca: $totalRows arquivos de áudio, " +
                    "${deduped.size} na lista" +
                    if (dropped.isEmpty()) "."
                    else ", fora: " + dropped.entries.joinToString {
                        "${it.key}=${it.value}"
                    } + "."
            )
        } catch (ignored: Throwable) {
        }
        return LoadResult(deduped, ok = true, totalRows, dropped)
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000).toInt()
        val min = totalSec / 60
        val sec = totalSec % 60
        return if (sec < 10) "$min:0$sec" else "$min:$sec"
    }
}
