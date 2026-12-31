package com.sol.player

import android.content.Context
import java.text.Normalizer
import kotlin.math.abs
import kotlin.random.Random

/**
 * Recursos da 1.8.0: "você já tem essa música" (38), painel dos canais
 * (44), ordenação "Novas primeiro" persistente (45), vídeo novo sem
 * trabalho (17) e mix inteligente + playlists automáticas (18).
 * Lógica pura separada e testável na JVM; stores em SharedPreferences
 * com chaves novas.
 */

// ------------------------------------------------- 38) você já tem essa música

/**
 * Equivalência entre um vídeo do YouTube e uma música da biblioteca.
 *
 * O que já existia (1.4.4): o selo ✓ MP3/MP4 por videoId, reconciliado
 * com os arquivos reais — ele só reconhece o MESMO vídeo já baixado.
 * O que faltava (item 38): a mesma música vinda de OUTRO canal, ou com
 * o nome um pouco diferente, já presente na biblioteca.
 *
 * Conservador de propósito (falso positivo irrita mais que baixar de
 * novo): título normalizado igual, ou um contendo o outro com sobra
 * curta; duração conhecida divergente demais veta o casamento.
 */
object SongEquivalence {

    // 2.0.0: regex compiladas uma vez (antes: novas a cada
    // comparação, e a comparação roda por célula do Baixar).
    private val BRACKET_REGEX = Regex("""[\(\[]([^\)\]]*)[\)\]]""")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
    private val COPY_SUFFIX_REGEX = Regex("""\s*\(\d+\)\s*$""")
    private val ACCENT_REGEX = Regex("\\p{Mn}+")

    /** Palavras de "embalagem" que não fazem parte do nome da música. */
    private val NOISE_WORDS = setOf(
        "oficial", "official", "video", "audio", "clipe", "clip", "mv",
        "lyric", "lyrics", "letra", "visualizer", "hd", "4k", "remaster",
        "remasterizado", "hq", "full", "completo"
    )

    /**
     * Normaliza um título para comparar: título limpo (sem o trecho
     * depois do "|"), minúsculas, sem acento/pontuação, sem trechos
     * entre parênteses/colchetes que sejam só embalagem ("(Clipe
     * Oficial)", "[Lyric Video]") e sem sufixos de cópia "(1)".
     * Puro/testável.
     */
    fun normalize(rawTitle: String, channelName: String = ""): String {
        var s = cleanTitle(rawTitle, channelName)
        // Remove parênteses/colchetes só quando o conteúdo é embalagem.
        s = s.replace(BRACKET_REGEX) { match ->
            val inner = stripAccents(match.groupValues[1].lowercase())
                .replace(NON_ALNUM_REGEX, " ").trim()
            val words = inner.split(' ').filter { it.isNotBlank() }
            if (words.isNotEmpty() && words.all { it in NOISE_WORDS }) " "
            else " ${match.groupValues[1]} "
        }
        s = stripAccents(s.lowercase())
        s = s.replace(COPY_SUFFIX_REGEX, "")
        s = s.replace(NON_ALNUM_REGEX, " ").trim()
        // Sufixos de embalagem soltos no fim: "... clipe oficial".
        var words = s.split(' ').filter { it.isNotBlank() }
        while (words.size > 2 && words.last() in NOISE_WORDS) {
            words = words.dropLast(1)
        }
        return words.joinToString(" ")
    }

    private fun stripAccents(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(ACCENT_REGEX, "")

    /** "4:31" / "1:02:05" -> segundos; inválido/vazio -> 0. Puro. */
    fun parseDurationText(text: String): Long {
        val parts = text.trim().split(':')
        if (parts.size !in 2..3) return 0
        var total = 0L
        for (part in parts) {
            val value = part.trim().toLongOrNull() ?: return 0
            if (value < 0) return 0
            total = total * 60 + value
        }
        return total
    }

    /**
     * Durações compatíveis? Desconhecida de um lado não veta; conhecida
     * dos dois lados precisa estar perto (mesma música, outro canal,
     * pode ter intro/outro de poucos segundos de diferença).
     */
    fun durationsCompatible(videoSec: Long, songMs: Long): Boolean {
        if (videoSec <= 0 || songMs <= 0) return true
        val songSec = songMs / 1000
        val diff = abs(videoSec - songSec)
        return diff <= 8 || diff * 20 <= maxOf(videoSec, songSec) // até 5%
    }

    /**
     * O vídeo e a música da biblioteca são a mesma música?
     * Igualdade normalizada, ou um título contendo o outro com sobra
     * de no máximo 3 palavras (ex.: prefixo do artista "Blxck - ..."),
     * sempre com duração compatível quando conhecida. Puro/testável.
     */
    fun isEquivalent(
        videoTitle: String,
        videoDurationSec: Long,
        channelName: String,
        songTitle: String,
        songDurationMs: Long
    ): Boolean {
        return isEquivalentNormalized(
            normalize(videoTitle, channelName), videoDurationSec,
            normalize(songTitle), songDurationMs
        )
    }

    /** Mesma regra, com títulos já normalizados (índice do Baixar). */
    fun isEquivalentNormalized(
        video: String,
        videoDurationSec: Long,
        song: String,
        songDurationMs: Long
    ): Boolean {
        if (!durationsCompatible(videoDurationSec, songDurationMs)) return false
        if (video.isBlank() || song.isBlank()) return false
        if (video == song) return true
        val (shorter, longer) = if (video.length <= song.length) {
            video to song
        } else {
            song to video
        }
        if (shorter.split(' ').size < 2) return false
        if (!longer.contains(shorter)) return false
        val extraWords = longer.split(' ').size - shorter.split(' ').size
        // Contenção só com duração conhecida e bem perto, para não
        // casar "Amor" com "Amor de Mãe" de outra música.
        return extraWords <= 3 && videoDurationSec > 0 && songDurationMs > 0 &&
            abs(videoDurationSec - songDurationMs / 1000) <= 5
    }

    /** Índice da biblioteca para achar equivalentes sem varrer tudo. */
    class Index(songs: List<Song>) {
        private val entries: List<Pair<String, Song>> =
            songs.map { normalize(it.title) to it }
                .filter { it.first.isNotBlank() }
        private val byNormalized: Map<String, List<Song>> =
            entries.groupBy({ it.first }, { it.second })

        // 2.0.0: resultado memoizado por vídeo; o índice é refeito
        // quando a biblioteca muda, então o memo nunca fica velho.
        private val memo = HashMap<String, Song?>()

        fun find(
            videoTitle: String,
            videoDurationSec: Long,
            channelName: String = ""
        ): Song? {
            val memoKey = "$videoDurationSec|$channelName|$videoTitle"
            if (memo.containsKey(memoKey)) return memo[memoKey]
            val result = findUncached(videoTitle, videoDurationSec, channelName)
            if (memo.size > 2000) memo.clear()
            memo[memoKey] = result
            return result
        }

        private fun findUncached(
            videoTitle: String,
            videoDurationSec: Long,
            channelName: String
        ): Song? {
            val normalized = normalize(videoTitle, channelName)
            if (normalized.isBlank()) return null
            byNormalized[normalized]?.firstOrNull {
                durationsCompatible(videoDurationSec, it.duration)
            }?.let { return it }
            // Contenção (prefixo de artista etc.): varre os títulos
            // JÁ normalizados do índice, sem re-normalizar a
            // biblioteca inteira a cada célula (2.0.0).
            return entries.firstOrNull { (songNormalized, song) ->
                isEquivalentNormalized(
                    normalized, videoDurationSec,
                    songNormalized, song.duration
                )
            }?.second
        }
    }
}

// ------------------------------------------------- 45) ordenação da biblioteca

/** Modos de ordenação da biblioteca (45: persistidos entre aberturas). */
enum class LibrarySort(val label: String) {
    TITLE("Título A–Z"),
    ARTIST("Artista A–Z"),
    DURATION_DESC("Duração (maior primeiro)"),
    DURATION_ASC("Duração (menor primeiro)"),
    // Baixadas/adicionadas mais recentes no topo. Não confundir com a
    // aba "Ouvidas" (últimas tocadas).
    RECENT("Novas primeiro (baixadas)");

    companion object {
        fun fromName(name: String?): LibrarySort =
            values().firstOrNull { it.name == name } ?: TITLE
    }
}

/** Ordena a biblioteca pelo modo escolhido. Puro/testável. */
fun sortLibrarySongs(list: List<Song>, mode: LibrarySort): List<Song> =
    when (mode) {
        LibrarySort.TITLE -> list.sortedBy { it.title.lowercase() }
        LibrarySort.ARTIST -> list.sortedBy { it.artist.lowercase() }
        LibrarySort.DURATION_DESC -> list.sortedByDescending { it.duration }
        LibrarySort.DURATION_ASC -> list.sortedBy { it.duration }
        LibrarySort.RECENT -> list.sortedWith(
            compareByDescending<Song> { it.dateAdded }
                .thenByDescending { it.dateModified }
                .thenBy { it.title.lowercase() }
        )
    }

// ------------------------------------------------- 18) mix + playlists automáticas

object SmartMix {

    /**
     * Monta um mix sem repetição misturando três baldes: mais tocadas,
     * baixadas novas (dateAdded recente / nunca ouvidas novas) e
     * esquecidas (nunca ou quase nunca tocadas). Intercala os baldes
     * com pesos para não virar bloco de um tipo só; [seed] muda a cada
     * toque para o mix ser novo. Biblioteca pequena: entra tudo.
     * Puro/testável (mesma seed = mesmo mix).
     */
    fun build(
        songs: List<Song>,
        playCounts: Map<Long, Int>,
        recentIds: List<Long> = emptyList(),
        size: Int = 50,
        seed: Long = System.nanoTime()
    ): List<Song> {
        if (songs.isEmpty() || size <= 0) return emptyList()
        val random = Random(seed)
        val unique = songs.distinctBy { it.id }
        if (unique.size <= 3) return unique.shuffled(random)

        val recentSet = recentIds.toSet()
        val mostPlayed = unique
            .filter { (playCounts[it.id] ?: 0) > 0 }
            .sortedByDescending { playCounts[it.id] ?: 0 }
            .take(maxOf(10, unique.size / 3))
            .shuffled(random)
        val newest = unique
            .sortedByDescending { it.dateAdded }
            .take(maxOf(10, unique.size / 3))
            .shuffled(random)
        val forgotten = unique
            .filter { (playCounts[it.id] ?: 0) == 0 && it.id !in recentSet }
            .shuffled(random)
        val rest = unique.shuffled(random)

        // Pesos: favoritas do ouvido, novidades e redescobertas.
        val buckets = listOf(
            mostPlayed to 4,
            newest to 3,
            forgotten to 3,
            rest to 2
        )
        val queues = buckets.map { ArrayDeque(it.first) }
        val weights = buckets.map { it.second }
        val chosen = ArrayList<Song>()
        val chosenIds = HashSet<Long>()
        var guard = 0
        while (chosen.size < minOf(size, unique.size) && guard++ < unique.size * 8) {
            val available = queues.indices.filter { queues[it].isNotEmpty() }
            if (available.isEmpty()) break
            val totalWeight = available.sumOf { weights[it] }
            var roll = random.nextInt(totalWeight)
            var bucketIndex = available.last()
            for (i in available) {
                if (roll < weights[i]) {
                    bucketIndex = i
                    break
                }
                roll -= weights[i]
            }
            val song = queues[bucketIndex].removeFirst()
            if (chosenIds.add(song.id)) chosen.add(song)
        }
        // Completa com o que sobrou, se algum balde secou cedo.
        if (chosen.size < minOf(size, unique.size)) {
            for (song in rest) {
                if (chosen.size >= size) break
                if (chosenIds.add(song.id)) chosen.add(song)
            }
        }
        return chosen
    }
}

/** Playlist que se monta sozinha (18); nunca mistura com as manuais. */
data class AutoPlaylist(val name: String, val songs: List<Song>)

object AutoPlaylists {

    const val WEEK_SECONDS = 7L * 24 * 60 * 60

    /** A música pertence ao canal? Pasta, artista ou álbum do canal. */
    fun belongsToChannel(song: Song, channel: ChannelInfo): Boolean {
        val folder = channelFolderName(channel.displayName)
        return song.folderName.equals(folder, ignoreCase = true) ||
            song.folderName.equals(channel.displayName, ignoreCase = true) ||
            song.artist.equals(channel.displayName, ignoreCase = true) ||
            song.album.equals(channel.displayName, ignoreCase = true)
    }

    /**
     * Playlists automáticas não vazias, nesta ordem: baixadas esta
     * semana, mais tocadas, nunca tocadas e uma por canal salvo.
     * Puro/testável ([nowSeconds] injetável).
     */
    fun build(
        songs: List<Song>,
        playCounts: Map<Long, Int>,
        channels: List<ChannelInfo>,
        nowSeconds: Long = System.currentTimeMillis() / 1000
    ): List<AutoPlaylist> {
        if (songs.isEmpty()) return emptyList()
        val result = ArrayList<AutoPlaylist>()

        val thisWeek = songs
            .filter { it.dateAdded > 0 && nowSeconds - it.dateAdded <= WEEK_SECONDS }
            .sortedByDescending { it.dateAdded }
        if (thisWeek.isNotEmpty()) {
            result.add(AutoPlaylist("Baixadas esta semana", thisWeek))
        }

        val mostPlayed = songs
            .filter { (playCounts[it.id] ?: 0) > 0 }
            .sortedWith(
                compareByDescending<Song> { playCounts[it.id] ?: 0 }
                    .thenBy { it.title.lowercase() }
            )
        if (mostPlayed.isNotEmpty()) {
            result.add(AutoPlaylist("Mais tocadas", mostPlayed))
        }

        val neverPlayed = songs
            .filter { (playCounts[it.id] ?: 0) == 0 }
            .sortedByDescending { it.dateAdded }
        if (neverPlayed.isNotEmpty()) {
            result.add(AutoPlaylist("Nunca tocadas", neverPlayed))
        }

        for (channel in channels) {
            val channelSongs = songs
                .filter { belongsToChannel(it, channel) }
                .sortedByDescending { it.dateAdded }
            if (channelSongs.isNotEmpty()) {
                result.add(
                    AutoPlaylist("Canal: ${channel.displayName}", channelSongs)
                )
            }
        }
        return result
    }
}

// ------------------------------------------------- última vez que ouviu

/** Quando cada música tocou pela última vez (painel dos canais, 44). */
object LastPlayedStore {
    private const val PREFS = "sol_player_stats"
    private const val KEY_LAST_PLAYED = "last_played_at"

    fun all(context: Context): Map<Long, Long> {
        val raw = try {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LAST_PLAYED, "") ?: ""
        } catch (ignored: Exception) {
            ""
        }
        if (raw.isBlank()) return emptyMap()
        return raw.split(",").mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null
            else {
                val id = part.substring(0, eq).toLongOrNull()
                val at = part.substring(eq + 1).toLongOrNull()
                if (id != null && at != null && at > 0) id to at else null
            }
        }.toMap()
    }

    fun record(context: Context, songId: Long, atMs: Long = System.currentTimeMillis()) {
        try {
            val current = all(context).toMutableMap()
            current[songId] = atMs
            save(context, current)
        } catch (ignored: Exception) {
        }
    }

    fun remove(context: Context, songId: Long) {
        try {
            val current = all(context).toMutableMap()
            if (current.remove(songId) != null) save(context, current)
        } catch (ignored: Exception) {
        }
    }

    private fun save(context: Context, values: Map<Long, Long>) {
        val raw = values.entries.joinToString(",") { "${it.key}=${it.value}" }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LAST_PLAYED, raw).apply()
    }
}

// ------------------------------------------------- 44) painel dos canais

data class ChannelPanelStats(
    val channel: ChannelInfo,
    val newCount: Int,
    val downloadedAudio: Int,
    val downloadedVideo: Int,
    val bytes: Long,
    val lastListenedAtMs: Long,
    val autoDownload: Boolean
)

object ChannelPanel {

    /**
     * Agrega o painel de cada canal a partir do que já é conhecido
     * (caches, registro de baixados, biblioteca e inventário) — sem
     * rede. Ordena por novidades, depois uso recente, depois nome.
     * Puro/testável.
     */
    fun aggregate(
        channels: List<ChannelInfo>,
        cacheByChannel: Map<String, List<VideoItem>>,
        seenByChannel: Map<String, Set<String>>,
        lastVisitByChannel: Map<String, Long>,
        records: List<DownloadedRecord>,
        library: List<Song>,
        mediaFiles: List<MediaFileEntry>,
        lastPlayedBySong: Map<Long, Long>,
        autoDownloadIds: Set<String>
    ): List<ChannelPanelStats> {
        val downloadedAudioIds = records.filter { it.isAudio }
            .map { it.videoId }.toSet()
        val stats = channels.map { channel ->
            val cache = cacheByChannel[channel.id] ?: emptyList()
            val cacheIds = cache.map { it.videoId }.toSet()
            val newCount = newVideoIds(
                cache,
                seenByChannel[channel.id] ?: emptySet(),
                downloadedAudioIds,
                lastVisitByChannel[channel.id] ?: 0L
            ).size
            fun recordBelongs(record: DownloadedRecord): Boolean =
                record.videoId in cacheIds ||
                    record.channelName.equals(channel.displayName, true) ||
                    record.channelName.equals(channel.name, true) ||
                    DownloadedReconciler.normalizePath(record.relativePath)
                        .substringAfterLast('/') ==
                        DownloadedReconciler.normalizeName(
                            channelFolderName(channel.displayName)
                        )
            val channelRecords = records.filter { recordBelongs(it) }
            val folder = channelFolderName(channel.displayName)
            val bytes = mediaFiles.filter { entry ->
                DownloadedReconciler.normalizePath(entry.relativePath)
                    .substringAfterLast('/') ==
                    DownloadedReconciler.normalizeName(folder)
            }.sumOf { it.sizeBytes }
            val lastListened = library
                .filter { AutoPlaylists.belongsToChannel(it, channel) }
                .mapNotNull { lastPlayedBySong[it.id] }
                .maxOrNull() ?: 0L
            ChannelPanelStats(
                channel = channel,
                newCount = newCount,
                downloadedAudio = channelRecords.count { it.isAudio },
                downloadedVideo = channelRecords.count { !it.isAudio },
                bytes = bytes,
                lastListenedAtMs = lastListened,
                autoDownload = channel.id in autoDownloadIds
            )
        }
        return stats.sortedWith(
            compareByDescending<ChannelPanelStats> { it.newCount }
                .thenByDescending { it.lastListenedAtMs }
                .thenBy { it.channel.displayName.lowercase() }
        )
    }
}

// ------------------------------------------------- 17) vídeo novo sem trabalho

/**
 * Decisão pura da verificação de vídeos novos: o que avisar, o que
 * baixar sozinho e o que só registrar. Primeira verificação de um
 * canal (sem vistos e sem visita) é linha de base: nada de inundar
 * com aviso de vídeo antigo. Vídeo já avisado ou já baixado nunca
 * avisa de novo. Download automático só no Wi-Fi.
 */
object NewVideoPolicy {

    data class Decision(
        val toNotify: List<VideoItem>,
        val toAutoDownload: List<VideoItem>,
        val isBaseline: Boolean
    )

    fun decide(
        videos: List<VideoItem>,
        seenIds: Set<String>,
        notifiedIds: Set<String>,
        downloadedAudioIds: Set<String>,
        lastVisitMillis: Long,
        alertsEnabled: Boolean,
        autoDownloadChannel: Boolean,
        onWifi: Boolean
    ): Decision {
        if (seenIds.isEmpty() && lastVisitMillis <= 0L) {
            return Decision(emptyList(), emptyList(), isBaseline = true)
        }
        val fresh = videos.filter { video ->
            video.videoId !in downloadedAudioIds &&
                (video.videoId !in seenIds ||
                    (lastVisitMillis > 0 && video.publishedAt > lastVisitMillis))
        }
        val toNotify = if (alertsEnabled) {
            fresh.filter { it.videoId !in notifiedIds }
        } else {
            emptyList()
        }
        val toAutoDownload = if (alertsEnabled && autoDownloadChannel && onWifi) fresh
        else emptyList()
        return Decision(toNotify, toAutoDownload, isBaseline = false)
    }

    /** Verificação periódica: no máximo uma a cada [intervalMs]. */
    fun shouldCheck(
        lastCheckMs: Long,
        nowMs: Long,
        intervalMs: Long = 3L * 60 * 60 * 1000
    ): Boolean = lastCheckMs <= 0 || nowMs - lastCheckMs >= intervalMs
}

/** Avisos de vídeo novo + canais com download automático (17). */
class NewVideoStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("sol_baixador", Context.MODE_PRIVATE)

    /** Avisos ligados por padrão; o download automático é por canal. */
    var alertsEnabled: Boolean
        get() = prefs.getBoolean(KEY_ALERTS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ALERTS, value).apply()
        }

    fun autoDownloadIds(): Set<String> =
        prefs.getStringSet(KEY_AUTO_CHANNELS, emptySet()) ?: emptySet()

    fun isAutoDownload(channelId: String): Boolean =
        channelId in autoDownloadIds()

    fun setAutoDownload(channelId: String, enabled: Boolean) {
        val current = autoDownloadIds().toMutableSet()
        if (enabled) current.add(channelId) else current.remove(channelId)
        prefs.edit().putStringSet(KEY_AUTO_CHANNELS, current).apply()
    }

    fun notifiedIds(channelId: String): Set<String> =
        prefs.getStringSet(KEY_NOTIFIED_PREFIX + channelId, emptySet())
            ?: emptySet()

    fun markNotified(channelId: String, videoIds: Collection<String>) {
        if (videoIds.isEmpty()) return
        val merged = HashSet(notifiedIds(channelId))
        merged.addAll(videoIds)
        prefs.edit()
            .putStringSet(KEY_NOTIFIED_PREFIX + channelId, merged)
            .apply()
    }

    var lastCheckAtMs: Long
        get() = prefs.getLong(KEY_LAST_CHECK, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_CHECK, value).apply()
        }

    companion object {
        private const val KEY_ALERTS = "new_video_alerts"
        private const val KEY_AUTO_CHANNELS = "auto_download_channels"
        private const val KEY_NOTIFIED_PREFIX = "notified_videos_"
        private const val KEY_LAST_CHECK = "new_video_last_check"
    }
}
