package com.sol.player

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Registro de um download (1.4.4): além do videoId/formato, guarda o
 * suficiente para localizar o arquivo no aparelho (nome, caminho
 * relativo, título, canal, URI). Registros antigos (só videoId) são
 * migrados com os campos vazios e localizados por título/pasta.
 */
data class DownloadedRecord(
    val videoId: String,
    val isAudio: Boolean,
    val fileName: String = "",
    val relativePath: String = "",
    val title: String = "",
    val channelName: String = "",
    val uri: String = "",
    /** 1.11.0 (59): quando baixou, tamanho e formato/qualidade reais. */
    val downloadedAt: Long = 0,
    val sizeBytes: Long = 0,
    val formatLabel: String = ""
)

/** Um arquivo que existe de fato no MediaStore (inventário). */
data class MediaFileEntry(
    val isAudio: Boolean,
    val displayName: String,
    val relativePath: String = "",
    val title: String = "",
    val uri: String = "",
    /** Tamanho do arquivo (painel dos canais, 1.8.0). */
    val sizeBytes: Long = 0
)

/** Vídeo conhecido (cache de canal/lista ativa) p/ localizar registro antigo. */
data class KnownVideo(
    val videoId: String,
    val title: String,
    val channelName: String = ""
)

/**
 * Reconciliação pura do selo "baixado" com os arquivos reais (1.4.4):
 * selo só fica se o arquivo estiver no aparelho. Falso positivo (selo
 * sem arquivo) é o bug; falso negativo (renomeado/movido fora do app
 * perde o selo) é aceitável. Nada aqui apaga arquivo, só a marca.
 */
object DownloadedReconciler {

    fun normalizeName(name: String): String = name.trim().lowercase()

    /** "Music/BLXCK/" e "music\\blxck" viram "music/blxck". */
    fun normalizePath(path: String): String =
        path.trim().replace('\\', '/').lowercase()
            .trim('/').replace(Regex("""/+"""), "/")

    /** Caminho relativo esperado do download: Music/<canal> ou Movies/<canal>. */
    fun expectedRelativePath(isAudio: Boolean, channelName: String): String =
        (if (isAudio) "Music/" else "Movies/") + channelFolderName(channelName)

    /**
     * Completa um registro (antigo ou parcial) com o que se sabe do
     * vídeo: nome de arquivo esperado, pasta do canal e título limpo.
     * Não sobrescreve campo já preenchido.
     */
    fun enrich(record: DownloadedRecord, known: KnownVideo?): DownloadedRecord {
        if (known == null) return record
        val ext = record.fileName.substringAfterLast('.', "")
            .ifBlank { if (record.isAudio) "mp3" else "mp4" }
        return record.copy(
            fileName = record.fileName.ifBlank { safeFileName(known.title, ext) },
            relativePath = record.relativePath.ifBlank {
                if (known.channelName.isNotBlank()) {
                    expectedRelativePath(record.isAudio, known.channelName)
                } else ""
            },
            title = record.title.ifBlank {
                cleanTitle(known.title, known.channelName)
            },
            channelName = record.channelName.ifBlank { known.channelName }
        )
    }

    /** O registro tem localizador suficiente para conferir no inventário? */
    fun hasLocator(record: DownloadedRecord): Boolean =
        record.uri.isNotBlank() || record.fileName.isNotBlank() ||
            record.title.isNotBlank()

    /**
     * O arquivo do registro existe no inventário? Casa por URI, ou por
     * nome de arquivo (na pasta esperada quando os dois lados têm
     * pasta), ou por título na pasta do canal (cobre o MediaStore ter
     * renomeado para "nome (1).mp3").
     */
    fun existsIn(
        record: DownloadedRecord,
        inventory: List<MediaFileEntry>
    ): Boolean {
        val wantedName = normalizeName(record.fileName)
        val wantedPath = normalizePath(record.relativePath)
        val wantedTitle = normalizeName(record.title)
        return inventory.any { entry ->
            if (entry.isAudio != record.isAudio) return@any false
            if (record.uri.isNotBlank() && entry.uri == record.uri) {
                return@any true
            }
            val entryPath = normalizePath(entry.relativePath)
            val sameFolder = wantedPath.isBlank() || entryPath.isBlank() ||
                entryPath == wantedPath || entryPath.endsWith("/$wantedPath") ||
                wantedPath.endsWith("/$entryPath")
            if (wantedName.isNotBlank() &&
                normalizeName(entry.displayName) == wantedName && sameFolder
            ) {
                return@any true
            }
            // Título + pasta: só quando há pasta dos dois lados, para não
            // casar com música homônima de outro lugar.
            wantedTitle.isNotBlank() && wantedPath.isNotBlank() &&
                entryPath.isNotBlank() && sameFolder &&
                normalizeName(entry.title) == wantedTitle
        }
    }

    /** Entrada do inventário que casa com o registro (para enriquecer). */
    fun findIn(
        record: DownloadedRecord,
        inventory: List<MediaFileEntry>
    ): MediaFileEntry? = inventory.firstOrNull { entry ->
        entry.isAudio == record.isAudio && existsIn(record, listOf(entry))
    }

    data class Result(
        val kept: List<DownloadedRecord>,
        val removed: List<DownloadedRecord>
    )

    /**
     * Reconcilia todos os registros contra o inventário. Só desmarca o
     * formato cujo inventário foi consultado com sucesso
     * ([audioVerified]/[videoVerified]) e registro com localizador;
     * registro sem localizador e sem vídeo conhecido fica (não dá para
     * conferir ainda — quando o vídeo aparecer numa lista, confere).
     * Registros mantidos saem enriquecidos com o arquivo encontrado.
     */
    fun reconcile(
        records: List<DownloadedRecord>,
        inventory: List<MediaFileEntry>,
        knownVideos: List<KnownVideo>,
        audioVerified: Boolean,
        videoVerified: Boolean
    ): Result {
        val knownById = knownVideos.associateBy { it.videoId }
        val kept = ArrayList<DownloadedRecord>()
        val removed = ArrayList<DownloadedRecord>()
        for (raw in records) {
            val record = enrich(raw, knownById[raw.videoId])
            val verified = if (record.isAudio) audioVerified else videoVerified
            if (!verified || !hasLocator(record)) {
                kept.add(record)
                continue
            }
            val found = findIn(record, inventory)
            if (found == null) {
                removed.add(record)
            } else {
                kept.add(
                    record.copy(
                        fileName = found.displayName.ifBlank { record.fileName },
                        relativePath = found.relativePath.ifBlank {
                            record.relativePath
                        },
                        title = record.title.ifBlank { found.title },
                        uri = found.uri.ifBlank { record.uri }
                    )
                )
            }
        }
        return Result(kept, removed)
    }

    /**
     * Registros que correspondem a um arquivo excluído pelo app
     * (desmarcar na hora, 1.4.4). Casa por nome+pasta, título+canal ou,
     * para registro antigo, pelo nome esperado do vídeo conhecido.
     */
    fun matchingDeleted(
        records: List<DownloadedRecord>,
        knownVideos: List<KnownVideo>,
        isAudio: Boolean,
        fileName: String,
        relativePath: String,
        title: String,
        channelName: String
    ): List<DownloadedRecord> {
        val knownById = knownVideos.associateBy { it.videoId }
        val deletedName = normalizeName(fileName)
        val deletedPath = normalizePath(relativePath)
        val deletedTitle = normalizeName(title)
        val deletedChannel = normalizeName(channelName)
        return records.filter { raw ->
            if (raw.isAudio != isAudio) return@filter false
            val record = enrich(raw, knownById[raw.videoId])
            val recordPath = normalizePath(record.relativePath)
            val sameFolder = deletedPath.isBlank() || recordPath.isBlank() ||
                recordPath == deletedPath ||
                recordPath.endsWith("/$deletedPath") ||
                deletedPath.endsWith("/$recordPath") ||
                // Pasta do canal pelo nome, mesmo sem caminho completo.
                (deletedChannel.isNotBlank() &&
                    recordPath.substringAfterLast('/') ==
                    normalizeName(channelFolderName(channelName)))
            if (deletedName.isNotBlank() &&
                normalizeName(record.fileName) == deletedName && sameFolder
            ) {
                return@filter true
            }
            deletedTitle.isNotBlank() &&
                normalizeName(record.title) == deletedTitle &&
                (sameFolder || deletedChannel.isBlank() ||
                    normalizeName(record.channelName) == deletedChannel)
        }
    }
}

/**
 * Canais adicionados pelo usuario + cache de videos por canal +
 * registro do que ja foi baixado (audio/video separados).
 */
/**
 * 2.6.0: política pura do cache de vídeos do canal. Trocar de canal
 * (ou reabrir o Baixar) com cache fresco não refaz as 2 requisições
 * (browse + RSS); o botão Atualizar continua forçando a rede.
 */
object ChannelCachePolicy {
    const val FRESH_TTL_MILLIS: Long = 10L * 60L * 1000L

    fun isFresh(cacheAtMillis: Long, nowMillis: Long): Boolean =
        cacheAtMillis > 0L && nowMillis >= cacheAtMillis &&
            nowMillis - cacheAtMillis < FRESH_TTL_MILLIS
}

class DownloadStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("sol_baixador", Context.MODE_PRIVATE)

    // 2.16.2: cache dos registros COMPARTILHADO entre instâncias
    // (serviço, tela e verificador criam DownloadStore próprios)
    // e protegido por trava. Antes cada instância tinha o seu:
    // a tela reconciliava com registros velhos e o saveRecords
    // dela apagava o registro que o serviço tinha acabado de
    // gravar. A validade é conferida pela string crua do prefs
    // (apply() atualiza o mapa em memória na hora): mudou,
    // relê e reparseia; igual, usa o cache — isDownloaded por
    // linha da lista continua barato.

    // ---------------------------------------------------------------- canais

    fun loadChannels(): List<ChannelInfo> {
        // 2.16.0: primeiro uso SEM canal pré-adicionado — quem
        // instala (ex.: colega) não herda o canal do Fabricio nem
        // avisos dele; o estado vazio explica como adicionar.
        // Instalações existentes têm a chave salva e nada muda.
        if (!prefs.contains(KEY_CHANNELS)) {
            saveChannels(emptyList())
            return emptyList()
        }
        val raw = prefs.getString(KEY_CHANNELS, null)
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<ChannelInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id")
                if (id.isBlank()) continue
                list.add(
                    ChannelInfo(
                        id = id,
                        name = o.optString("name").ifBlank { "Canal" },
                        handle = o.optString("handle"),
                        avatarUrl = o.optString("avatar"),
                        customName = o.optString("custom_name")
                    )
                )
            }
            list
        } catch (t: Throwable) {
            // JSON corrompido: lista vazia (não ressuscita canal removido).
            emptyList()
        }
    }

    fun saveChannels(channels: List<ChannelInfo>) {
        val arr = JSONArray()
        for (c in channels) {
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("handle", c.handle)
                    .put("avatar", c.avatarUrl)
                    .put("custom_name", c.customName)
            )
        }
        // commit(): adicionar/remover canal não pode se perder se o app fechar.
        prefs.edit().putString(KEY_CHANNELS, arr.toString()).commit()
    }

    fun addChannel(channel: ChannelInfo): List<ChannelInfo> {
        val current = loadChannels().toMutableList()
        val index = current.indexOfFirst { it.id == channel.id }
        if (index >= 0) {
            // Atualiza nome/handle/avatar se vierem mais completos.
            val old = current[index]
            current[index] = ChannelInfo(
                id = channel.id,
                name = when {
                    YouTubeClient.isGenericChannelName(channel.name) &&
                        !YouTubeClient.isGenericChannelName(old.name) -> old.name
                    channel.name.isNotBlank() -> channel.name
                    else -> old.name
                },
                handle = channel.handle.ifBlank { old.handle },
                avatarUrl = channel.avatarUrl.ifBlank { old.avatarUrl },
                customName = old.customName.ifBlank { channel.customName }
            )
        } else {
            current.add(channel)
        }
        saveChannels(current)
        return current
    }

    fun removeChannel(channelId: String): List<ChannelInfo> {
        val current = loadChannels().filter { it.id != channelId }
        saveChannels(current)
        if (activeChannelId() == channelId) {
            setActiveChannelId(current.firstOrNull()?.id ?: "")
        }
        return current
    }

    /**
     * Edita o nome de exibição manualmente (customName). Persiste na hora
     * com commit(); a correção automática nunca sobrescreve esse nome.
     * Nome vazio limpa a personalização e volta ao nome real.
     */
    fun renameChannel(channelId: String, newName: String): List<ChannelInfo> {
        val current = applyRename(loadChannels(), channelId, newName)
        saveChannels(current)
        return current
    }

    /**
     * Atualiza um canal já salvo (correção automática de nome/handle/
     * avatar), preservando o nome personalizado existente.
     */
    fun updateChannel(updated: ChannelInfo): List<ChannelInfo> {
        val current = applyChannelUpdate(loadChannels(), updated)
        saveChannels(current)
        return current
    }

    fun activeChannelId(): String = prefs.getString(KEY_ACTIVE, "") ?: ""

    fun setActiveChannelId(channelId: String) {
        prefs.edit().putString(KEY_ACTIVE, channelId).apply()
    }

    // ---------------------------------------------------------------- cache

    fun saveVideoCache(channelId: String, videos: List<VideoItem>) {
        val arr = JSONArray()
        for (v in videos) {
            arr.put(
                JSONObject()
                    .put("id", v.videoId)
                    .put("title", v.title)
                    .put("meta", v.meta)
                    .put("duration", v.durationText)
                    .put("short", v.isShort)
                    .put("published", v.publishedAt)
            )
        }
        prefs.edit()
            .putString(KEY_CACHE_PREFIX + channelId, arr.toString())
            .putLong(KEY_CACHE_AT_PREFIX + channelId, System.currentTimeMillis())
            .apply()
    }

    /** 2.6.0: quando o cache do canal foi gravado (0 = nunca). */
    fun videoCacheAtMillis(channelId: String): Long =
        prefs.getLong(KEY_CACHE_AT_PREFIX + channelId, 0L)

    fun loadVideoCache(channelId: String): List<VideoItem> {
        val raw = prefs.getString(KEY_CACHE_PREFIX + channelId, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<VideoItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    VideoItem(
                        videoId = o.optString("id"),
                        title = o.optString("title"),
                        meta = o.optString("meta"),
                        durationText = o.optString("duration"),
                        isShort = o.optBoolean("short"),
                        publishedAt = o.optLong("published")
                    )
                )
            }
            list.filter { it.videoId.length == 11 }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ---------------------------------------------------------------- baixados

    /**
     * Registros de baixados (1.4.4). Migra os conjuntos antigos
     * (só videoId) para registros com localizador vazio, sem perder
     * nenhum selo; ids que só existam no formato antigo entram também.
     */
    fun downloadedRecords(): List<DownloadedRecord> =
        synchronized(RECORDS_LOCK) { downloadedRecordsLocked() }

    private fun downloadedRecordsLocked(): List<DownloadedRecord> {
        val rawNow = prefs.getString(KEY_RECORDS, null)
        val cached = cachedRecords
        if (cached != null && cacheLoaded &&
            (rawNow === cachedRecordsRaw || rawNow == cachedRecordsRaw)
        ) {
            cachedRecordsRaw = rawNow
            return cached
        }
        val records = ArrayList<DownloadedRecord>()
        val raw = rawNow
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isBlank()) continue
                    records.add(
                        DownloadedRecord(
                            videoId = id,
                            isAudio = o.optBoolean("audio", true),
                            fileName = o.optString("file"),
                            relativePath = o.optString("path"),
                            title = o.optString("title"),
                            channelName = o.optString("channel"),
                            uri = o.optString("uri"),
                            downloadedAt = o.optLong("downloadedAt"),
                            sizeBytes = o.optLong("sizeBytes"),
                            formatLabel = o.optString("format")
                        )
                    )
                }
            } catch (ignored: Throwable) {
                // JSON corrompido: cai para os conjuntos antigos abaixo.
                records.clear()
            }
        }
        var migrated = raw.isNullOrBlank()
        for ((ids, isAudio) in listOf(
            legacyIds(KEY_AUDIO) to true,
            legacyIds(KEY_VIDEO) to false
        )) {
            for (id in ids) {
                if (records.none { it.videoId == id && it.isAudio == isAudio }) {
                    records.add(DownloadedRecord(id, isAudio))
                    migrated = true
                }
            }
        }
        if (migrated) {
            saveRecords(records)
        } else {
            cachedRecords = records
            cachedRecordKeys =
                records.map { it.videoId to it.isAudio }.toSet()
            cachedRecordsRaw = raw
            cacheLoaded = true
        }
        return records
    }

    private fun legacyIds(key: String): Set<String> =
        HashSet(prefs.getStringSet(key, emptySet()) ?: emptySet())

    /** Persiste registros e mantém os conjuntos antigos sincronizados. */
    private fun saveRecords(records: List<DownloadedRecord>) {
        synchronized(RECORDS_LOCK) { saveRecordsLocked(records) }
    }

    private fun saveRecordsLocked(records: List<DownloadedRecord>) {
        val snapshot = records.toList()
        val arr = JSONArray()
        for (r in snapshot) {
            arr.put(
                JSONObject()
                    .put("id", r.videoId)
                    .put("audio", r.isAudio)
                    .put("file", r.fileName)
                    .put("path", r.relativePath)
                    .put("title", r.title)
                    .put("channel", r.channelName)
                    .put("uri", r.uri)
                    .put("downloadedAt", r.downloadedAt)
                    .put("sizeBytes", r.sizeBytes)
                    .put("format", r.formatLabel)
            )
        }
        val json = arr.toString()
        prefs.edit()
            .putString(KEY_RECORDS, json)
            .putStringSet(
                KEY_AUDIO,
                snapshot.filter { it.isAudio }.map { it.videoId }.toSet()
            )
            .putStringSet(
                KEY_VIDEO,
                snapshot.filter { !it.isAudio }.map { it.videoId }.toSet()
            )
            .apply()
        cachedRecords = snapshot
        cachedRecordKeys =
            snapshot.map { it.videoId to it.isAudio }.toSet()
        cachedRecordsRaw = json
        cacheLoaded = true
    }

    fun markDownloaded(
        videoId: String,
        isAudio: Boolean,
        fileName: String = "",
        relativePath: String = "",
        title: String = "",
        channelName: String = "",
        uri: String = "",
        sizeBytes: Long = 0,
        formatLabel: String = ""
    ) {
        synchronized(RECORDS_LOCK) {
            val records = downloadedRecords().toMutableList()
            val index = records.indexOfFirst {
                it.videoId == videoId && it.isAudio == isAudio
            }
            val merged = if (index >= 0) {
                val old = records[index]
                old.copy(
                    fileName = fileName.ifBlank { old.fileName },
                    relativePath = relativePath.ifBlank { old.relativePath },
                    title = title.ifBlank { old.title },
                    channelName = channelName.ifBlank { old.channelName },
                    uri = uri.ifBlank { old.uri },
                    downloadedAt = if (old.downloadedAt > 0) old.downloadedAt
                        else System.currentTimeMillis(),
                    sizeBytes = if (sizeBytes > 0) sizeBytes else old.sizeBytes,
                    formatLabel = formatLabel.ifBlank { old.formatLabel }
                )
            } else {
                DownloadedRecord(
                    videoId, isAudio, fileName, relativePath, title, channelName, uri,
                    downloadedAt = System.currentTimeMillis(),
                    sizeBytes = sizeBytes,
                    formatLabel = formatLabel
                )
            }
            if (index >= 0) records[index] = merged else records.add(merged)
            saveRecords(records)
        }
    }

    fun unmarkDownloaded(videoId: String, isAudio: Boolean) {
        synchronized(RECORDS_LOCK) {
            val records = downloadedRecords()
            val kept = records.filterNot {
                it.videoId == videoId && it.isAudio == isAudio
            }
            if (kept.size != records.size) saveRecords(kept)
        }
    }

    /**
     * Reconcilia os selos com o inventário real do MediaStore: arquivo
     * que não existe mais perde a marca (selo some). Retorna quantos
     * registros foram desmarcados. Não apaga arquivo nenhum.
     */
    fun reconcileDownloaded(
        inventory: List<MediaFileEntry>,
        knownVideos: List<KnownVideo>,
        audioVerified: Boolean,
        videoVerified: Boolean
    ): Int = synchronized(RECORDS_LOCK) {
        // Sob a trava do começo ao fim: registro gravado pelo
        // serviço no meio da reconciliação não é apagado pelo
        // saveRecords daqui.
        val result = DownloadedReconciler.reconcile(
            downloadedRecords(), inventory, knownVideos,
            audioVerified, videoVerified
        )
        // 2.0.0: só grava se a reconciliação mudou algo (antes
        // reescrevia o JSON inteiro a cada abertura do Baixar).
        if (result.removed.isNotEmpty()) saveRecords(result.kept)
        result.removed.size
    }

    /**
     * Desmarca na hora o(s) registro(s) do arquivo excluído pelo app.
     * Retorna os videoIds desmarcados.
     */
    fun unmarkForDeletedFile(
        isAudio: Boolean,
        fileName: String,
        relativePath: String,
        title: String,
        channelName: String,
        knownVideos: List<KnownVideo> = knownVideosFromCaches()
    ): List<String> = synchronized(RECORDS_LOCK) {
        val records = downloadedRecords()
        val matching = DownloadedReconciler.matchingDeleted(
            records, knownVideos, isAudio, fileName, relativePath,
            title, channelName
        )
        if (matching.isEmpty()) return@synchronized emptyList()
        val keys = matching.map { it.videoId to it.isAudio }.toSet()
        saveRecords(records.filterNot { (it.videoId to it.isAudio) in keys })
        matching.map { it.videoId }
    }

    /** Vídeos conhecidos de todos os caches de canal (p/ localizar antigos). */
    fun knownVideosFromCaches(): List<KnownVideo> {
        val known = ArrayList<KnownVideo>()
        for (channel in loadChannels()) {
            for (video in loadVideoCache(channel.id)) {
                known.add(
                    KnownVideo(video.videoId, video.title, channel.displayName)
                )
            }
        }
        return known
    }

    fun downloadedAudioIds(): Set<String> =
        downloadedRecords().filter { it.isAudio }.map { it.videoId }.toSet()

    fun downloadedVideoIds(): Set<String> =
        downloadedRecords().filter { !it.isAudio }.map { it.videoId }.toSet()

    fun isDownloaded(videoId: String, isAudio: Boolean): Boolean =
        synchronized(RECORDS_LOCK) {
            downloadedRecords()
            cachedRecordKeys?.contains(videoId to isAudio) == true
        }

    companion object {
        // 2.16.2: trava e cache de registros compartilhados por
        // todas as instâncias (ver comentário no topo da classe).
        private val RECORDS_LOCK = Any()
        private var cachedRecords: List<DownloadedRecord>? = null
        private var cachedRecordKeys: Set<Pair<String, Boolean>>? = null
        private var cachedRecordsRaw: String? = null
        private var cacheLoaded: Boolean = false

        /** Puro/testável: aplica edição manual de nome. */
        fun applyRename(
            channels: List<ChannelInfo>,
            channelId: String,
            newName: String
        ): List<ChannelInfo> = channels.map { channel ->
            if (channel.id == channelId) {
                channel.copy(customName = newName.trim())
            } else {
                channel
            }
        }

        /**
         * Puro/testável: aplica atualização automática sem sobrescrever
         * nome personalizado nem trocar nome real por genérico.
         */
        fun applyChannelUpdate(
            channels: List<ChannelInfo>,
            updated: ChannelInfo
        ): List<ChannelInfo> = channels.map { channel ->
            if (channel.id != updated.id) {
                channel
            } else {
                channel.copy(
                    name = when {
                        YouTubeClient.isGenericChannelName(updated.name) &&
                            !YouTubeClient.isGenericChannelName(channel.name) ->
                            channel.name
                        updated.name.isNotBlank() -> updated.name
                        else -> channel.name
                    },
                    handle = updated.handle.ifBlank { channel.handle },
                    avatarUrl = updated.avatarUrl.ifBlank { channel.avatarUrl },
                    customName = channel.customName
                )
            }
        }

        private const val KEY_CHANNELS = "channels"
        private const val KEY_ACTIVE = "active_channel"
        private const val KEY_CACHE_PREFIX = "video_cache_"
        private const val KEY_CACHE_AT_PREFIX = "video_cache_at_"
        private const val KEY_AUDIO = "downloaded_audio"
        private const val KEY_VIDEO = "downloaded_video"
        private const val KEY_RECORDS = "downloaded_records_v2"
    }
}
