package com.sol.player

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Estado visual da capa (2.6.2). Enquanto carrega, a superfície é
 * neutra — a arte de exemplo NUNCA aparece como placeholder na
 * rolagem (reclamação do Fabricio: ela piscava em todo cartão).
 * A arte gerada só entra quando a busca terminou e confirmou que
 * a música não tem capa em nenhuma fonte. Puro/testável.
 */
enum class CoverDisplayState { LOADING, COVER, NO_COVER }

fun coverDisplayState(loadFinished: Boolean, hasBitmap: Boolean): CoverDisplayState =
    when {
        hasBitmap -> CoverDisplayState.COVER
        loadFinished -> CoverDisplayState.NO_COVER
        else -> CoverDisplayState.LOADING
    }

/** Fontes de capa, na ordem de tentativa (1.4.4). Puro/testável. */
enum class CoverSource { EMBEDDED, ALBUM_ART, THUMBNAIL, FOLDER_FILE }

/**
 * Ordem das fontes de capa. A embutida no arquivo da PRÓPRIA música vem
 * primeiro: o albumart do sistema é por ÁLBUM, e como os downloads do
 * mesmo canal têm álbum = nome do canal, o Android agrupa tudo num
 * álbum só e devolve a mesma arte para todas (bug das capas repetidas
 * no lote, 1.4.3). Albumart/thumbnail/pasta ficam como reserva para
 * músicas sem capa embutida — sem regredir o conserto da 1.2.1, em que
 * as capas sumiam: se a embutida falhar, as outras fontes ainda tentam.
 */
val COVER_SOURCE_ORDER: List<CoverSource> = listOf(
    CoverSource.EMBEDDED,
    CoverSource.ALBUM_ART,
    CoverSource.THUMBNAIL,
    CoverSource.FOLDER_FILE
)

/**
 * Chave de cache da capa: por MÚSICA (id + uri + tamanho + modificação),
 * nunca só por álbum/artista/canal. Se o arquivo for substituído
 * (re-download), tamanho/modificação mudam e a capa velha não volta.
 * Puro/testável.
 */
fun coverCacheKey(
    songId: Long,
    uri: String,
    sizeBytes: Long,
    dateModified: Long,
    targetSize: Int,
    coverFill: String = Appearance.FILL_CROP
): String =
    "cover:$songId:${uri.hashCode()}:$sizeBytes:$dateModified:$targetSize:$coverFill"

/**
 * Carregamento de capas nas fontes de [COVER_SOURCE_ORDER]:
 * 1) Capa embutida no arquivo (MediaMetadataRetriever.embeddedPicture),
 *    tentando Uri e path, sempre os dois — é a capa DESTA música.
 * 2) content://media/external/audio/albumart/<albumId> (reserva; é por
 *    álbum, então pode repetir entre músicas do mesmo álbum/canal).
 * 3) MediaStore.loadThumbnail (API 29+).
 * 4) Arquivo cover.jpg / folder.jpg / album.jpg / cover.png / folder.png
 *    na mesma pasta da música.
 * Tudo assíncrono e com cache por música, para nunca travar a lista.
 */
object AlbumArtLoader {

    private val mainHandler = Handler(Looper.getMainLooper())

    // 1.4.0: pool limitado (antes: uma Thread nova por capa) + deduplicação
    // de pedidos simultâneos da mesma capa.
    private val executor = Executors.newFixedThreadPool(3) { r ->
        Thread(r, "sol-cover").apply { isDaemon = true }
    }
    private val inFlight = ConcurrentHashMap<String, MutableList<(Bitmap?) -> Unit>>()

    // ~1/8 da memória do app, em KB.
    private val cache = object : LruCache<String, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024) / 8).toInt().coerceAtLeast(4096)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    // 2.0.0: cache negativo — música sem capa em nenhuma fonte não
    // repete retriever+albumart+thumbnail+pasta a cada rolagem.
    // invalidate() limpa junto (editar capa/excluir/re-baixar).
    // 2.16.2: o miss tem TTL curto (guarda o instante): falha
    // transitória de leitura (arquivo recém-baixado ainda sendo
    // indexado, por exemplo) não condena a música a ficar sem
    // capa até o app fechar.
    private val misses = object : LruCache<String, Long>(512) {}
    private const val MISS_TTL_MS = 60_000L

    private fun isFreshMiss(key: String): Boolean {
        val at = misses.get(key) ?: return false
        if (System.currentTimeMillis() - at < MISS_TTL_MS) return true
        misses.remove(key)
        return false
    }

    private fun key(context: Context, song: Song, size: Int) =
        coverCacheKey(
            song.id, song.uri, song.sizeBytes, song.dateModified, size,
            AppearanceStore.load(context).coverFill
        )

    fun loadAsync(context: Context, song: Song, size: Int, onResult: (Bitmap?) -> Unit) {
        val k = key(context, song, size)
        val cached = cache.get(k)
        if (cached != null) {
            onResult(cached)
            return
        }
        if (isFreshMiss(k)) {
            onResult(null)
            return
        }
        val appCtx = context.applicationContext
        // 2.9.1: putIfAbsent atômico — getOrPut podia criar duas
        // listas de espera para a mesma capa em pedidos simultâneos.
        val fresh = mutableListOf<(Bitmap?) -> Unit>()
        val waiters = inFlight.putIfAbsent(k, fresh) ?: fresh
        synchronized(waiters) {
            waiters.add(onResult)
            if (waiters.size > 1) return // já há um carregamento em andamento
        }
        executor.execute {
            val bmp = try { loadSync(appCtx, song, size) } catch (ignored: Throwable) { null }
            if (bmp != null) cache.put(k, bmp)
            val callbacks = inFlight.remove(k)
            mainHandler.post {
                callbacks?.let { list -> synchronized(list) { list.forEach { it(bmp) } } }
                    ?: onResult(bmp)
            }
        }
    }

    /**
     * Só o que já está no cache, sem decodificar (2.0.0: notificação
     * na thread principal). Aceita entrada maior já cacheada.
     */
    fun cached(context: Context, song: Song, size: Int): Bitmap? {
        cache.get(key(context, song, size))?.let { return it }
        // 2.16.2: a reserva em outro tamanho só vale para a MESMA
        // versão do arquivo (uri + tamanho + modificação na
        // chave); capa de arquivo substituído/re-baixado com o
        // mesmo id não pode voltar pela porta dos fundos.
        val prefix = "cover:${song.id}:${song.uri.hashCode()}:" +
            "${song.sizeBytes}:${song.dateModified}:"
        var best: Bitmap? = null
        var bestSize = Int.MAX_VALUE
        for ((k, bmp) in cache.snapshot()) {
            if (!k.startsWith(prefix)) continue
            val entrySize = k.split(':').getOrNull(5)?.toIntOrNull()
                ?: continue
            if (entrySize >= size && entrySize < bestSize) {
                best = bmp
                bestSize = entrySize
            }
        }
        return best
    }

    /** Esquece as capas cacheadas de uma música (excluída/re-baixada). */
    fun invalidate(songId: Long) {
        val prefix = "cover:$songId:"
        for (k in cache.snapshot().keys) {
            if (k.startsWith(prefix)) cache.remove(k)
        }
        for (k in misses.snapshot().keys) {
            if (k.startsWith(prefix)) misses.remove(k)
        }
    }

    /** Síncrono (com cache). Use só onde não há callback — ex.: notificação. */
    fun loadSync(context: Context, song: Song, size: Int): Bitmap? {
        val k = key(context, song, size)
        cache.get(k)?.let { return it }
        if (isFreshMiss(k)) return null
        // Capa escolhida pelo usuário ao editar (1.6.0) ganha de todas.
        val fill = AppearanceStore.load(context).coverFill
        val custom = SongEditor.customCoverFile(context, song.id)
        if (custom.isFile) {
            decodeFileScaled(custom, size)?.let {
                val processed = CoverProcessor.process(it, fill)
                cache.put(k, processed)
                return processed
            }
        }
        var bmp: Bitmap? = null
        for (source in COVER_SOURCE_ORDER) {
            bmp = when (source) {
                CoverSource.EMBEDDED -> loadFromEmbedded(context, song, size)
                CoverSource.ALBUM_ART -> loadFromAlbumArtUri(context, song, size)
                CoverSource.THUMBNAIL -> loadFromThumbnail(context, song, size)
                CoverSource.FOLDER_FILE -> loadFromFolderFile(song, size)
            }
            if (bmp != null) break
        }
        // 1.9.1: corta as bandas desfocadas das capas já baixadas
        // no modo padrão; Desfocado mantém, Inteira mostra tudo.
        val processed = bmp?.let { CoverProcessor.process(it, fill) }
        if (processed != null) cache.put(k, processed)
        else misses.put(k, System.currentTimeMillis())
        return processed
    }

    private fun loadFromAlbumArtUri(context: Context, song: Song, size: Int): Bitmap? {
        if (song.albumId <= 0) return null
        return try {
            val uri = ContentUris.withAppendedId(
                Uri.parse("content://media/external/audio/albumart"), song.albumId
            )
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return null
            if (bytes.isEmpty()) null else decodeScaled(bytes, size)
        } catch (e: Exception) {
            null
        }
    }

    private fun loadFromThumbnail(context: Context, song: Song, size: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val uri = Uri.parse(song.uri)
            context.contentResolver.loadThumbnail(uri, Size(size, size), null)
        } catch (e: Exception) {
            null
        }
    }

    private fun loadFromEmbedded(context: Context, song: Song, size: Int): Bitmap? {
        // Tenta Uri PRIMEIRO e, se embeddedPicture for null, tenta path
        // com OUTRO retriever novo — sempre os dois caminhos (scoped
        // storage pode abrir o path mas devolver picture null, e vice-versa).
        embeddedBytes { retriever ->
            retriever.setDataSource(context, Uri.parse(song.uri))
        }?.let { return decodeScaled(it, size) }
        embeddedBytes { retriever ->
            retriever.setDataSource(song.path)
        }?.let { return decodeScaled(it, size) }
        return null
    }

    private fun embeddedBytes(setSource: (MediaMetadataRetriever) -> Unit): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            setSource(retriever)
            retriever.embeddedPicture
        } catch (e: Exception) {
            null
        } finally {
            try { retriever.release() } catch (ignored: Exception) { }
        }
    }

    private fun loadFromFolderFile(song: Song, size: Int): Bitmap? {
        return try {
            // 2.0.0: checa os nomes conhecidos direto, sem listar
            // a pasta inteira (pasta de canal tem centenas de MP3).
            val names = listOf(
                "cover.jpg", "cover.jpeg", "folder.jpg", "album.jpg",
                "cover.png", "folder.png", "album.png",
                "Cover.jpg", "Folder.jpg", "Album.jpg", "Cover.png"
            )
            val match = names
                .map { File(song.folder, it) }
                .firstOrNull { it.isFile } ?: return null
            decodeFileScaled(match, size)
        } catch (e: Exception) {
            null
        }
    }

    private fun decodeScaled(bytes: ByteArray, size: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, size)
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (e: Exception) {
            null
        }
    }

    private fun decodeFileScaled(file: File, size: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, size)
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (e: Exception) {
            null
        }
    }

    private fun sampleSize(w: Int, h: Int, target: Int): Int {
        if (w <= 0 || h <= 0) return 1
        var s = 1
        // O menor lado manda: a capa larga é recortada no centro, e
        // medir pelo maior deixava a parte visível borrada.
        val side = minOf(w, h)
        while (side / (s * 2) >= target) s *= 2
        return s
    }
}
