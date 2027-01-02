package com.sol.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Ferramentas da 1.4.0: fila, vídeos novos, estatísticas, backup e
 * equalizador. Lógica pura separada e testável na JVM; stores simples em
 * SharedPreferences (chaves novas, sem tocar nas existentes).
 */

// ------------------------------------------------------------------ cor da capa

/**
 * Cor dominante/média de um conjunto de pixels ARGB, ignorando pixels
 * transparentes e quase pretos/brancos (que lavam o fundo do player).
 * Retorna ARGB ou null se não houver pixel aproveitável. Puro/testável.
 */
fun dominantColor(pixels: IntArray): Int? {
    if (pixels.isEmpty()) return null
    // Histograma grosseiro por baldes de cor (4 bits por canal).
    val buckets = HashMap<Int, LongArray>() // chave -> [count, somaR, somaG, somaB]
    var total = 0L
    for (pixel in pixels) {
        val a = (pixel ushr 24) and 0xFF
        if (a < 200) continue
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        if (maxC < 24) continue            // quase preto
        if (minC > 232) continue           // quase branco
        val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
        val bucket = buckets.getOrPut(key) { LongArray(4) }
        bucket[0]++
        bucket[1] = bucket[1] + r
        bucket[2] = bucket[2] + g
        bucket[3] = bucket[3] + b
        total++
    }
    if (total == 0L || buckets.isEmpty()) return null
    // Pontua por frequência + saturação (cor viva ganha de cinza frequente).
    var best: LongArray? = null
    var bestScore = -1.0
    for (bucket in buckets.values) {
        val count = bucket[0].toDouble()
        val r = bucket[1] / count
        val g = bucket[2] / count
        val b = bucket[3] / count
        val sat = (max(r, max(g, b)) - min(r, min(g, b))) / 255.0
        val score = count * (0.35 + sat)
        if (score > bestScore) {
            bestScore = score
            best = bucket
        }
    }
    val bucket = best ?: return null
    val count = bucket[0].toDouble()
    val r = (bucket[1] / count).roundToInt().coerceIn(0, 255)
    val g = (bucket[2] / count).roundToInt().coerceIn(0, 255)
    val b = (bucket[3] / count).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

/** Escurece uma cor ARGB por um fator 0..1 (1 = igual). Puro/testável. */
fun darkenColor(color: Int, factor: Float): Int {
    val f = factor.coerceIn(0f, 1f)
    val a = (color ushr 24) and 0xFF
    val r = (((color shr 16) and 0xFF) * f).roundToInt().coerceIn(0, 255)
    val g = (((color shr 8) and 0xFF) * f).roundToInt().coerceIn(0, 255)
    val b = ((color and 0xFF) * f).roundToInt().coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

/** Mistura duas cores ARGB (t=0 -> a, t=1 -> b). Puro/testável. */
fun blendColors(a: Int, b: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    fun channel(shift: Int): Int {
        val ca = (a shr shift) and 0xFF
        val cb = (b shr shift) and 0xFF
        return (ca + (cb - ca) * f).roundToInt().coerceIn(0, 255)
    }
    return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

// ------------------------------------------------------------------ fila

/**
 * Operações puras da fila de reprodução. A fila é uma lista de músicas e
 * um índice atual; cada operação devolve (novaFila, novoÍndice).
 */
/**
 * Toque numa musica toca AQUELA musica (2.11.0). A posicao do
 * toque vale na lista que o adaptador esta exibindo; a fila e
 * montada a partir dessa lista e o indice e o do id exibido —
 * nunca a posicao aplicada numa lista recalculada (filtro,
 * ordenacao ou biblioteca podem ter mudado entre desenhar e
 * tocar, e ai tocava outra musica). Aleatorio vale pras
 * proximas, nunca pra tocada. Puro/testavel.
 */
object TapPlayOps {

    /** (fila, indice) do toque, ou null se a posicao nao existe. */
    fun resolve(
        displayed: List<Song>, position: Int
    ): Pair<List<Song>, Int>? {
        val tapped = displayed.getOrNull(position) ?: return null
        val index = displayed.indexOfFirst { it.id == tapped.id }
        if (index < 0) return null
        return displayed to index
    }
}

/**
 * Falha ao tocar a musica escolhida (2.11.0): antes, erro no
 * MediaPlayer caia no fim-de-faixa e, com aleatorio ligado,
 * pulava para uma musica qualquer em silencio — era o "aperto
 * numa e toca outra do nada". Agora avanca em ordem (nunca
 * aleatorio), com teto de falhas seguidas para nao girar a
 * fila inteira se tudo estiver quebrado. Puro/testavel.
 */
object PlaybackFailureOps {

    /**
     * 2.16.1: falha do MediaPlayer nem sempre é música quebrada.
     * Erro transitório (MediaStore reindexando download recente,
     * decodificador tropeçando no meio, arquivo sendo gravado)
     * fazia o app mostrar "Não consegui tocar" e pular — e
     * voltando para a mesma música ela tocava normal, prova de
     * que a falha era passageira. Agora a mesma música ganha
     * novas tentativas automáticas curtas antes de desistir;
     * só pula depois de falhar de verdade em todas.
     */
    const val MAX_RETRIES = 2

    /** Tenta de novo a mesma música? Só com intenção de tocar. */
    fun shouldRetry(attemptsSoFar: Int, explicitPlay: Boolean): Boolean =
        explicitPlay && attemptsSoFar < MAX_RETRIES

    /** Espera curta e crescente entre tentativas (ms). */
    fun retryDelayMs(attempt: Int): Long =
        if (attempt <= 1) 400L else 1000L

    /**
     * Posição para retomar na nova tentativa: erro no meio da
     * música retoma de onde estava (não do zero); erro no
     * preparo ou colado no fim recomeça.
     */
    fun resumePositionAfterFailure(
        positionMs: Int,
        durationMs: Int
    ): Int {
        if (positionMs <= 0) return 0
        if (durationMs > 0 && positionMs >= durationMs - 2000) return 0
        return positionMs
    }

    /**
     * Tocou bem além do ponto da falha: o contador de tentativas
     * zera, para uma falha nova muito depois ganhar tentativas
     * novas (e uma música que falha sempre no mesmo ponto não
     * entrar em laço infinito de tentativas).
     */
    fun failureClearedByProgress(
        positionMs: Int,
        lastFailurePositionMs: Int
    ): Boolean = positionMs > lastFailurePositionMs + 8000

    /** Proximo indice apos falha, ou null para parar e avisar. */
    fun nextIndexAfterFailure(
        queueSize: Int,
        currentIndex: Int,
        consecutiveFailures: Int
    ): Int? {
        if (queueSize <= 0 || currentIndex !in 0 until queueSize) {
            return null
        }
        if (consecutiveFailures >= queueSize) return null
        if (consecutiveFailures >= 5) return null
        return if (currentIndex < queueSize - 1) {
            currentIndex + 1
        } else {
            null
        }
    }
}

object QueueOps {

    /** "Tocar a seguir": insere logo depois da atual. */
    fun playNext(
        queue: List<Song>,
        currentIndex: Int,
        song: Song
    ): Pair<List<Song>, Int> {
        if (queue.isEmpty() || currentIndex !in queue.indices) {
            return listOf(song) to 0
        }
        val newQueue = queue.toMutableList()
        newQueue.add(currentIndex + 1, song)
        return newQueue to currentIndex
    }

    /** "Adicionar à fila": entra no fim. */
    fun addToQueue(
        queue: List<Song>,
        currentIndex: Int,
        song: Song
    ): Pair<List<Song>, Int> {
        if (queue.isEmpty() || currentIndex !in queue.indices) {
            return listOf(song) to 0
        }
        return (queue + song) to currentIndex
    }

    /**
     * Remove um item da fila ajustando o índice atual.
     * Retorna null se o índice for inválido ou for a música tocando
     * (quem chama decide; remover a atual não é permitido pela UI).
     */
    fun removeAt(
        queue: List<Song>,
        currentIndex: Int,
        removeIndex: Int
    ): Pair<List<Song>, Int>? {
        if (removeIndex !in queue.indices) return null
        if (removeIndex == currentIndex) return null
        val newQueue = queue.toMutableList()
        newQueue.removeAt(removeIndex)
        val newIndex = if (removeIndex < currentIndex) currentIndex - 1 else currentIndex
        return newQueue to newIndex.coerceIn(0, max(0, newQueue.size - 1))
    }

    /** Próximas músicas depois da atual (na ordem da fila). */
    fun upcoming(queue: List<Song>, currentIndex: Int): List<Song> =
        if (currentIndex in queue.indices) queue.drop(currentIndex + 1) else emptyList()

    data class Removal(
        val queue: List<Song>,
        val currentIndex: Int,
        val currentRemoved: Boolean,
        val hasNext: Boolean
    )

    /**
     * Remove TODAS as ocorrências de uma música da fila (exclusão do
     * celular). Se a atual saiu, o índice aponta para a próxima que
     * restou depois dela; sem próxima, aponta para a última restante
     * (quem chama para a reprodução). Puro/testável.
     */
    fun removeSong(queue: List<Song>, currentIndex: Int, songId: Long): Removal {
        val currentRemoved = currentIndex in queue.indices &&
            queue[currentIndex].id == songId
        val remaining = queue.withIndex().filter { it.value.id != songId }
        if (remaining.isEmpty()) return Removal(emptyList(), -1, currentRemoved, false)
        if (!currentRemoved) {
            val newIndex = if (currentIndex in queue.indices) {
                remaining.count { it.index < currentIndex }
                    .coerceIn(0, remaining.size - 1)
            } else -1
            return Removal(remaining.map { it.value }, newIndex, false, false)
        }
        val nextPos = remaining.indexOfFirst { it.index > currentIndex }
        return if (nextPos >= 0) {
            Removal(remaining.map { it.value }, nextPos, true, true)
        } else {
            Removal(remaining.map { it.value }, remaining.size - 1, true, false)
        }
    }
}

/** Limpeza de referências a uma música excluída. Puro/testável. */
object SongRemovalOps {
    fun withoutId(ids: Set<Long>, songId: Long): Set<Long> = ids - songId
    fun withoutId(ids: List<Long>, songId: Long): List<Long> =
        ids.filter { it != songId }
    fun withoutId(
        playlists: Map<String, List<Long>>,
        songId: Long
    ): Map<String, List<Long>> =
        playlists.mapValues { (_, ids) -> withoutId(ids, songId) }
}

/**
 * Ordem real da fila com aleatório (2.12.0): ligar o aleatório
 * embaralha as PRÓXIMAS na própria fila — a lista exibida, o
 * "A seguir" e a reprodução seguem a mesma ordem, sem sorteio
 * escondido a cada troca. Desligar restaura a ordem original
 * (guardada em [ranksOf]). A música atual nunca sai do lugar e
 * tocar numa música continua tocando aquela primeiro.
 * Puro/testável.
 */
object QueueOrderOps {

    /** Posição original de cada música (primeira ocorrência). */
    fun ranksOf(queue: List<Song>): Map<Long, Int> {
        val ranks = LinkedHashMap<Long, Int>()
        queue.forEachIndexed { index, song ->
            if (song.id !in ranks) ranks[song.id] = index
        }
        return ranks
    }

    /** Embaralha só as próximas; histórico e atual ficam. */
    fun shuffled(
        queue: List<Song>,
        currentIndex: Int,
        random: kotlin.random.Random = kotlin.random.Random.Default
    ): List<Song> {
        if (currentIndex !in queue.indices) return queue
        val upcoming = queue.drop(currentIndex + 1)
        if (upcoming.size <= 1) return queue
        return queue.take(currentIndex + 1) + upcoming.shuffled(random)
    }

    /** Volta as próximas à ordem original (novas vão para o fim). */
    fun restored(
        queue: List<Song>,
        currentIndex: Int,
        ranks: Map<Long, Int>
    ): List<Song> {
        if (currentIndex !in queue.indices || ranks.isEmpty()) {
            return queue
        }
        val upcoming = queue.drop(currentIndex + 1)
        val sorted = upcoming.withIndex().sortedWith(
            compareBy<IndexedValue<Song>> {
                ranks[it.value.id] ?: Int.MAX_VALUE
            }.thenBy { it.index }
        ).map { it.value }
        return queue.take(currentIndex + 1) + sorted
    }

    /**
     * Repetir tudo com aleatório no fim da fila: reembaralha a
     * fila inteira evitando começar pela que acabou de tocar.
     * Devolve (nova fila, índice 0).
     */
    fun reshuffledAll(
        queue: List<Song>,
        currentIndex: Int,
        random: kotlin.random.Random = kotlin.random.Random.Default
    ): Pair<List<Song>, Int> {
        if (queue.size <= 1) return queue to 0
        val currentId = queue.getOrNull(currentIndex)?.id
        var shuffledQueue = queue.shuffled(random)
        if (shuffledQueue.firstOrNull()?.id == currentId) {
            // Troca a primeira com outra diferente, se houver.
            val swapIndex = shuffledQueue.indexOfFirst {
                it.id != currentId
            }
            if (swapIndex > 0) {
                val mutable = shuffledQueue.toMutableList()
                val first = mutable[0]
                mutable[0] = mutable[swapIndex]
                mutable[swapIndex] = first
                shuffledQueue = mutable
            }
        }
        return shuffledQueue to 0
    }

    /** Próxima posição na ordem exibida (null = fim sem repetir). */
    fun nextIndex(
        queueSize: Int, currentIndex: Int, repeatAll: Boolean
    ): Int? = when {
        queueSize <= 0 || currentIndex !in 0 until queueSize -> null
        currentIndex < queueSize - 1 -> currentIndex + 1
        repeatAll -> 0
        else -> null
    }

    /**
     * Anterior manual (2.15.1): sempre a música anterior da fila,
     * em qualquer ponto da atual — nunca reinicia a atual. Na
     * primeira, gira para a última (mesma convenção do próxima
     * manual, que gira no fim). Com aleatório, a fila exibida já
     * é a ordem tocada, então anterior é a que tocou antes, sem
     * sorteio novo. Repetir uma não segura o toque manual.
     */
    fun prevIndex(queueSize: Int, currentIndex: Int): Int? = when {
        queueSize <= 0 || currentIndex !in 0 until queueSize -> null
        currentIndex > 0 -> currentIndex - 1
        else -> queueSize - 1
    }

    /** Limpar fila: mantém só a atual (e o que já tocou). */
    fun clearedUpcoming(
        queue: List<Song>, currentIndex: Int
    ): Pair<List<Song>, Int> =
        if (currentIndex in queue.indices) {
            queue.take(currentIndex + 1) to currentIndex
        } else {
            queue to currentIndex
        }
}

// ------------------------------------------------------------------ vídeos novos

/**
 * Vídeos "novos" de um canal: ainda não vistos numa visita anterior e
 * ainda não baixados (áudio). Na primeira visita (sem conjunto visto)
 * nada é novo — senão o canal inteiro ganharia selo. Puro/testável.
 */
fun newVideoIds(
    videos: List<VideoItem>,
    seenIds: Set<String>,
    downloadedAudioIds: Set<String>,
    lastVisitMillis: Long
): Set<String> {
    if (seenIds.isEmpty() && lastVisitMillis <= 0L) return emptySet()
    return videos.filter { video ->
        video.videoId !in downloadedAudioIds &&
            (video.videoId !in seenIds ||
                (lastVisitMillis > 0 && video.publishedAt > lastVisitMillis))
    }.map { it.videoId }.toSet()
}

/** Registro de vídeos já vistos por canal + última visita (novos). */
class SeenStore(context: Context) {
    private val prefs =
        context.getSharedPreferences("sol_baixador", Context.MODE_PRIVATE)

    fun seenIds(channelId: String): Set<String> =
        prefs.getStringSet(KEY_SEEN_PREFIX + channelId, emptySet()) ?: emptySet()

    fun lastVisit(channelId: String): Long =
        prefs.getLong(KEY_VISIT_PREFIX + channelId, 0L)

    /** Marca os vídeos como vistos e registra a visita. */
    fun markSeen(channelId: String, videoIds: Collection<String>) {
        val merged = HashSet(seenIds(channelId))
        merged.addAll(videoIds)
        prefs.edit()
            .putStringSet(KEY_SEEN_PREFIX + channelId, merged)
            .putLong(KEY_VISIT_PREFIX + channelId, System.currentTimeMillis())
            .apply()
    }

    companion object {
        private const val KEY_SEEN_PREFIX = "seen_videos_"
        private const val KEY_VISIT_PREFIX = "last_visit_"
    }
}

// ------------------------------------------------------------------ estatísticas

/** Contador de reproduções por música (mais tocadas). */
object PlayCountStore {
    private const val PREFS = "sol_player_stats"
    private const val KEY_COUNTS = "play_counts"

    fun counts(context: Context): Map<Long, Int> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_COUNTS, "") ?: ""
        if (raw.isBlank()) return emptyMap()
        return raw.split(",").mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null
            else {
                val id = part.substring(0, eq).toLongOrNull()
                val count = part.substring(eq + 1).toIntOrNull()
                if (id != null && count != null && count > 0) id to count else null
            }
        }.toMap()
    }

    fun increment(context: Context, songId: Long) {
        val current = counts(context).toMutableMap()
        current[songId] = (current[songId] ?: 0) + 1
        val raw = current.entries.joinToString(",") { "${it.key}=${it.value}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_COUNTS, raw).apply()
    }

    /** Esquece o contador de uma música excluída do celular. */
    fun remove(context: Context, songId: Long) {
        val current = counts(context).toMutableMap()
        if (current.remove(songId) == null) return
        val raw = current.entries.joinToString(",") { "${it.key}=${it.value}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_COUNTS, raw).apply()
    }

    /** Mais tocadas (id -> vezes), da maior para a menor. Puro/testável. */
    fun topPlayed(counts: Map<Long, Int>, limit: Int = 5): List<Pair<Long, Int>> =
        counts.entries
            .sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }
                .thenBy { it.key })
            .take(limit)
            .map { it.key to it.value }
}

/** Tempo total legível: "3 h 25 min", "48 min", "32 s". Puro/testável. */
fun formatTotalTime(totalMs: Long): String {
    if (totalMs <= 0) return "0 min"
    val totalSec = totalMs / 1000
    val hours = totalSec / 3600
    val minutes = (totalSec % 3600) / 60
    val seconds = totalSec % 60
    return when {
        hours > 0 && minutes > 0 -> "$hours h $minutes min"
        hours > 0 -> "$hours h"
        minutes > 0 -> "$minutes min"
        else -> "$seconds s"
    }
}

/** Tamanho legível: "812 MB", "1,4 GB", "320 KB". Puro/testável. */
fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    fun oneDecimal(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString()
        else "%.1f".format(v).replace('.', ',')
    return when {
        gb >= 1.0 -> "${oneDecimal(gb)} GB"
        mb >= 1.0 -> "${oneDecimal(mb)} MB"
        else -> "${oneDecimal(kb)} KB"
    }
}

// ------------------------------------------------------------------ backup

/**
 * Backup em JSON: canais + playlists + favoritas + configurações.
 * Build/parse puros (org.json), testáveis na JVM.
 *
 * Versões: a v1 (até a 1.6.x) tinha canais/playlists/favoritas; a v2
 * (1.7.0) acrescenta "settings". O parse continua lendo a v1 sem
 * quebrar — nesse caso [Data.settings] vem null, para a importação
 * saber que não há configuração para aplicar (e não resetar a atual).
 */
object Backup {

    /** Configurações do app que viajam no backup (defaults = padrões do app). */
    data class Settings(
        val themeId: String = "ambar",
        val backgroundId: String = "grafite",
        val crossfadeSeconds: Int = 0,
        val normalizeVolume: Boolean = false,
        val skipSilence: Boolean = false,
        val wifiOnly: Boolean = false,
        // Aparência (1.9.0); padrões = app padrão, backup antigo não
        // tinha estes campos e o parse cai neles sem resetar o resto.
        val accentCustom: Int = 0,
        // 2.5.0: modo de cor; "" = backup antigo, não reseta.
        val colorMode: String = "",
        val cardStyle: String = Appearance.CARD_ROUNDED,
        val coverShape: String = Appearance.COVER_ROUNDED,
        val coverFill: String = Appearance.FILL_CROP,
        val density: String = Appearance.DENSITY_COMFORTABLE,
        val fontSize: String = Appearance.FONT_NORMAL,
        val playerStyle: String = Appearance.PLAYER_IMMERSIVE,
        val libraryLayout: String = Appearance.LAYOUT_LIST,
        val animations: Boolean = true,
        // 2.9.0: contornos coloridos; null = backup antigo, não reseta.
        val outlines: Boolean? = null,
        // 2.12.0: fundo com foto + visual da batida; null = backup
        // antigo, não reseta o atual. O id aponta para os bytes em
        // Data.wallpaperImages (a foto viaja junto no backup).
        val wallpaperId: String? = null,
        val wallpaperOpacity: Int? = null,
        val wallpaperSpotlight: Boolean? = null,
        val beatVisualizer: Boolean? = null,
        val beatStyle: String? = null,
        // 1.11.0 (47/52): sentinelas (""/0/null) = backup sem estes
        // campos; importar não reseta a qualidade/letra atuais.
        val audioQuality: String = "",
        val videoQuality: Int = 0,
        val lyricsAutoSearch: Boolean? = null,
        // 1.15.0: tema da área Baixar; "" = backup antigo, não reseta.
        val downloadTheme: String = "",
        // 1.16.0: customização granular do Baixar; null = backup
        // antigo (vale o downloadTheme) e não reseta o atual.
        val downloadAppearance: DownloadAppearance? = null,
        /**
         * 2.16.2: campos que o JSON do backup realmente trazia
         * (nomes canônicos). Settings parcial não reseta a
         * personalização: campo ausente = não mexer (quem aplica
         * completa com o valor atual). Vazio = origem não é um
         * parse (ex.: configurações atuais), aplica tudo.
         */
        val presentFields: Set<String> = emptySet()
    )

    data class Data(
        val channels: List<ChannelInfo>,
        val playlists: Map<String, List<Long>>,
        val favoriteIds: Set<Long>,
        /**
         * Configurações do backup; null = backup antigo (v1), sem
         * configurações — importar não deve mexer nas atuais.
         */
        val settings: Settings? = null,
        // 1.11.0: aditivo, backupVersion continua 2; backup antigo
        // sem estes campos importa com listas vazias.
        val channelRules: List<ChannelRules> = emptyList(),
        val collections: List<SongCollection> = emptyList(),
        val smartPlaylists: List<SmartRule> = emptyList(),
        // 1.15.0 (60): referências portáteis das músicas das
        // playlists/favoritas (nome/artista/duração), para o backup
        // encaixar em outro celular mesmo com IDs diferentes.
        val playlistRefs: Map<String, List<SongRef>> = emptyMap(),
        val favoriteRefs: List<SongRef> = emptyList(),
        // 2.1.0: temas personalizados do app inteiro; backup
        // antigo sem o campo importa com lista vazia.
        val savedThemes: List<SavedTheme> = emptyList(),
        // 2.12.0: bytes (Base64) das fotos de fundo em uso e dos
        // temas salvos, por id; backup antigo importa vazio.
        val wallpaperImages: Map<String, String> = emptyMap()
    )

    /** Referência portátil de uma música (item 60). */
    data class SongRef(
        val id: Long = 0,
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val durationMs: Long = 0,
        val videoId: String = ""
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("title", title).put("artist", artist)
            .put("album", album).put("duration_ms", durationMs)
            .put("video_id", videoId)

        companion object {
            /** Tolerante: objeto, número solto ou lixo viram ref/skip. */
            fun fromJsonValue(value: Any?): SongRef? = when (value) {
                is JSONObject -> {
                    val ref = SongRef(
                        id = value.optLong("id", 0).coerceAtLeast(0),
                        title = value.optString("title").trim(),
                        artist = value.optString("artist").trim(),
                        album = value.optString("album").trim(),
                        durationMs = value.optLong(
                            "duration_ms", value.optLong("durationMs", 0)
                        ).coerceAtLeast(0),
                        videoId = value.optString("video_id").trim()
                    )
                    if (ref.id > 0 || ref.title.isNotBlank()) ref else null
                }
                is Number -> value.toLong().takeIf { it > 0 }
                    ?.let { SongRef(id = it) }
                is String -> value.trim().toLongOrNull()
                    ?.takeIf { it > 0 }?.let { SongRef(id = it) }
                else -> null
            }

            fun listFromJson(array: JSONArray?): List<SongRef> {
                if (array == null) return emptyList()
                val out = ArrayList<SongRef>()
                for (i in 0 until array.length()) {
                    fromJsonValue(array.opt(i))?.let { out.add(it) }
                }
                return out
            }
        }
    }

    fun buildJson(data: Data): String {
        val root = JSONObject()
        root.put("app", "Multi Music")
        root.put("backupVersion", 3)
        val settings = data.settings ?: Settings()
        root.put(
            "settings",
            JSONObject()
                .put("theme_id", settings.themeId)
                .put("background_id", settings.backgroundId)
                .put("crossfade_seconds", settings.crossfadeSeconds)
                .put("normalize_volume", settings.normalizeVolume)
                .put("skip_silence", settings.skipSilence)
                .put("wifi_only", settings.wifiOnly)
                .put("accent_custom", settings.accentCustom)
                .put("color_mode", settings.colorMode)
                .put("card_style", settings.cardStyle)
                .put("cover_shape", settings.coverShape)
                .put("cover_fill", settings.coverFill)
                .put("density", settings.density)
                .put("font_size", settings.fontSize)
                .put("player_style", settings.playerStyle)
                .put("library_layout", settings.libraryLayout)
                .put("animations", settings.animations)
                .apply { settings.outlines?.let { put("outlines", it) } }
                .apply {
                    settings.wallpaperId?.let { put("wallpaper_id", it) }
                    settings.wallpaperOpacity?.let {
                        put("wallpaper_opacity", it)
                    }
                    settings.wallpaperSpotlight?.let {
                        put("wallpaper_spotlight", it)
                    }
                    settings.beatVisualizer?.let {
                        put("beat_visualizer", it)
                    }
                    settings.beatStyle?.let {
                        put("beat_style", it)
                    }
                }
                .put("audio_quality", settings.audioQuality)
                .put("video_quality", settings.videoQuality)
                .put("download_theme", settings.downloadTheme)
                .apply {
                    settings.lyricsAutoSearch?.let {
                        put("lyrics_auto_search", it)
                    }
                    settings.downloadAppearance?.let { d ->
                        put(
                            "download_appearance",
                            downloadAppearanceToJson(d)
                        )
                    }
                }
        )
        root.put(
            "channel_rules",
            JSONArray(ChannelRulesOps.toJson(data.channelRules))
        )
        root.put(
            "collections",
            JSONArray(CollectionOps.toJson(data.collections))
        )
        root.put(
            "smart_playlists",
            JSONArray(SmartPlaylistOps.toJson(data.smartPlaylists))
        )
        root.put("app_themes", AppThemes.savedToJson(data.savedThemes))
        // 2.12.0: fotos de fundo (atual + temas) viajam no backup.
        if (data.wallpaperImages.isNotEmpty()) {
            val images = JSONObject()
            data.wallpaperImages.forEach { (id, base64) ->
                val safe = WallpaperOps.sanitizeId(id)
                if (safe.isNotBlank() && base64.isNotBlank()) {
                    images.put(safe, base64)
                }
            }
            if (images.length() > 0) root.put("wallpaper_images", images)
        }
        val channels = JSONArray()
        for (channel in data.channels) {
            channels.put(
                JSONObject()
                    .put("id", channel.id)
                    .put("name", channel.name)
                    .put("handle", channel.handle)
                    .put("avatar", channel.avatarUrl)
                    .put("custom_name", channel.customName)
            )
        }
        root.put("channels", channels)
        val playlists = JSONObject()
        for ((name, ids) in data.playlists) {
            val arr = JSONArray()
            ids.forEach { arr.put(it) }
            playlists.put(name, arr)
        }
        root.put("playlists", playlists)
        // 1.15.0 (60): as mesmas músicas com nome/artista, para
        // reencaixar em outro aparelho. Os ids acima continuam
        // para compatibilidade com versões antigas.
        val playlistSongs = JSONObject()
        for ((name, refs) in data.playlistRefs) {
            val arr = JSONArray()
            refs.forEach { arr.put(it.toJson()) }
            playlistSongs.put(name, arr)
        }
        root.put("playlist_songs", playlistSongs)
        val favorites = JSONArray()
        data.favoriteIds.forEach { favorites.put(it) }
        root.put("favorites", favorites)
        val favoriteSongs = JSONArray()
        data.favoriteRefs.forEach { favoriteSongs.put(it.toJson()) }
        root.put("favorite_songs", favoriteSongs)
        return root.toString(2)
    }

    /** Parse tolerante: campos faltando viram vazios; null se não for JSON válido. */
    fun parseJson(raw: String?): Data? {
        if (raw.isNullOrBlank()) return null
        return try {
            val root = JSONObject(raw)
            // 2.14.0: JSON estranho/vazio não é backup válido.
            // 2.16.2: assinatura de verdade — "app" presente tem
            // que ser um dos nomes do app ({"app":"qualquer"}
            // não é backup), backupVersion presente tem que ser
            // >= 1 e precisa haver seção real do backup (array/
            // objeto com o tipo certo); seção real sozinha
            // (v1 muito antigo, settings parcial) continua
            // valendo, assinatura errada nunca.
            val appName = root.optString("app").trim()
            val knownApp = appName in setOf(
                "Multi Music", "Multiplayer", "Guren Player", "Multi Play", "Sol Player"
            )
            if (root.has("app") && !knownApp) return null
            val hasVersion = root.has("backupVersion") &&
                root.optInt("backupVersion", 0) >= 1
            if (root.has("backupVersion") && !hasVersion) return null
            val sectionKeys = listOf(
                "channels", "playlists", "favorites", "settings",
                "playlist_songs", "playlistSongs",
                "favorite_songs", "favoriteSongs",
                "channel_rules", "channelRules", "collections",
                "smart_playlists", "smartPlaylists",
                "app_themes", "appThemes", "wallpaper_images",
                "wallpaperImages"
            )
            val sectionCount = sectionKeys.count { key ->
                root.optJSONArray(key) != null ||
                    root.optJSONObject(key) != null
            }
            if (sectionCount == 0) return null
            val channels = ArrayList<ChannelInfo>()
            val channelsArr = root.optJSONArray("channels")
            if (channelsArr != null) {
                for (i in 0 until channelsArr.length()) {
                    val o = channelsArr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isBlank()) continue
                    channels.add(
                        ChannelInfo(
                            id = id,
                            name = o.optString("name").ifBlank { "Canal" },
                            handle = o.optString("handle"),
                            avatarUrl = o.optString("avatar"),
                            customName = o.optString("custom_name")
                        )
                    )
                }
            }
            val playlists = LinkedHashMap<String, List<Long>>()
            val playlistsObj = root.optJSONObject("playlists")
            if (playlistsObj != null) {
                val names = playlistsObj.keys()
                while (names.hasNext()) {
                    val name = names.next()
                    val arr = playlistsObj.optJSONArray(name) ?: continue
                    val ids = ArrayList<Long>()
                    for (i in 0 until arr.length()) {
                        val id = arr.optLong(i, -1L)
                        if (id > 0) ids.add(id)
                    }
                    playlists[name] = ids
                }
            }
            val favorites = HashSet<Long>()
            val favoritesArr = root.optJSONArray("favorites")
            if (favoritesArr != null) {
                for (i in 0 until favoritesArr.length()) {
                    val id = favoritesArr.optLong(i, -1L)
                    if (id > 0) favorites.add(id)
                }
            }
            val playlistRefs = LinkedHashMap<String, List<SongRef>>()
            val playlistSongsObj = root.optJSONObject("playlist_songs")
                ?: root.optJSONObject("playlistSongs")
            if (playlistSongsObj != null) {
                val names = playlistSongsObj.keys()
                while (names.hasNext()) {
                    val name = names.next()
                    playlistRefs[name] = SongRef.listFromJson(
                        playlistSongsObj.optJSONArray(name)
                    )
                }
            }
            val favoriteRefs = SongRef.listFromJson(
                root.optJSONArray("favorite_songs")
                    ?: root.optJSONArray("favoriteSongs")
            )
            Data(
                channels, playlists, favorites, parseSettings(root),
                channelRules = ChannelRulesOps.fromJson(
                    listFieldJson(root, "channel_rules", "channelRules")
                ),
                collections = CollectionOps.fromJson(
                    listFieldJson(root, "collections")
                ),
                smartPlaylists = SmartPlaylistOps.fromJson(
                    listFieldJson(root, "smart_playlists", "smartPlaylists")
                ),
                playlistRefs = playlistRefs,
                favoriteRefs = favoriteRefs,
                savedThemes = AppThemes.savedFromJson(
                    root.optJSONArray("app_themes")
                        ?: root.optJSONArray("appThemes")
                ),
                wallpaperImages = parseWallpaperImages(root)
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Configurações do backup v2; null se o JSON não tiver "settings"
     * (backup v1). Campo faltando ou inválido cai no padrão do app.
     * Aceita as chaves em snake_case (as que o buildJson grava) e em
     * camelCase, por tolerância. Puro/testável via parseJson.
     */
    /** Campo-lista do backup como texto JSON (aceita array ou string). */
    private fun listFieldJson(root: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!root.has(key) || root.isNull(key)) continue
            root.optJSONArray(key)?.let { return it.toString() }
            val text = root.optString(key)
            if (text.isNotBlank()) return text
        }
        return null
    }

    private fun parseSettings(root: JSONObject): Settings? {
        val obj = root.optJSONObject("settings") ?: return null
        val defaults = Settings()
        // 2.16.2: quais campos vieram de verdade no JSON, para
        // settings parcial não resetar o resto ao aplicar.
        fun present(vararg keys: String): Boolean =
            keys.any { obj.has(it) && !obj.isNull(it) }
        val presentFields = mutableSetOf<String>().apply {
            // Marcador: settings existia no JSON (mesmo vazio),
            // para campo ausente não virar reset ao aplicar.
            add("settings")
            if (present("theme_id", "themeId")) add("themeId")
            if (present("background_id", "backgroundId")) {
                add("backgroundId")
            }
            if (present("crossfade_seconds", "crossfadeSeconds")) {
                add("crossfadeSeconds")
            }
            if (present("normalize_volume", "normalizeVolume")) {
                add("normalizeVolume")
            }
            if (present("skip_silence", "skipSilence")) {
                add("skipSilence")
            }
            if (present("wifi_only", "wifiOnly")) add("wifiOnly")
            if (present("accent_custom", "accentCustom")) {
                add("accentCustom")
            }
            if (present("color_mode", "colorMode")) add("colorMode")
            if (present("card_style", "cardStyle")) add("cardStyle")
            if (present("cover_shape", "coverShape")) add("coverShape")
            if (present("cover_fill", "coverFill")) add("coverFill")
            if (present("density")) add("density")
            if (present("font_size", "fontSize")) add("fontSize")
            if (present("player_style", "playerStyle")) {
                add("playerStyle")
            }
            if (present("library_layout", "libraryLayout")) {
                add("libraryLayout")
            }
            if (present("animations")) add("animations")
            if (present("outlines")) add("outlines")
            if (present("wallpaper_id")) add("wallpaperId")
            if (present("wallpaper_opacity")) add("wallpaperOpacity")
            if (present("wallpaper_spotlight")) {
                add("wallpaperSpotlight")
            }
            if (present("beat_visualizer")) add("beatVisualizer")
            if (present("beat_style")) add("beatStyle")
            if (present("audio_quality", "audioQuality")) {
                add("audioQuality")
            }
            if (present("video_quality", "videoQuality")) {
                add("videoQuality")
            }
            if (present("lyrics_auto_search", "lyricsAutoSearch")) {
                add("lyricsAutoSearch")
            }
            if (present("download_theme", "downloadTheme")) {
                add("downloadTheme")
            }
            if (present("download_appearance", "downloadAppearance")) {
                add("downloadAppearance")
            }
        }
        return Settings(
            themeId = obj.optStringAny("theme_id", "themeId")
                .ifBlank { defaults.themeId },
            backgroundId = obj.optStringAny("background_id", "backgroundId")
                .ifBlank { defaults.backgroundId },
            crossfadeSeconds = obj.optIntAny(
                defaults.crossfadeSeconds, "crossfade_seconds", "crossfadeSeconds"
            ).coerceAtLeast(0),
            normalizeVolume = obj.optBooleanAny(
                defaults.normalizeVolume, "normalize_volume", "normalizeVolume"
            ),
            skipSilence = obj.optBooleanAny(
                defaults.skipSilence, "skip_silence", "skipSilence"
            ),
            wifiOnly = obj.optBooleanAny(
                defaults.wifiOnly, "wifi_only", "wifiOnly"
            ),
            accentCustom = obj.optIntAny(
                defaults.accentCustom, "accent_custom", "accentCustom"
            ),
            colorMode = obj.optStringAny("color_mode", "colorMode"),
            cardStyle = obj.optStringAny("card_style", "cardStyle")
                .ifBlank { defaults.cardStyle },
            coverShape = obj.optStringAny("cover_shape", "coverShape")
                .ifBlank { defaults.coverShape },
            coverFill = obj.optStringAny("cover_fill", "coverFill")
                .ifBlank { defaults.coverFill },
            density = obj.optStringAny("density")
                .ifBlank { defaults.density },
            fontSize = obj.optStringAny("font_size", "fontSize")
                .ifBlank { defaults.fontSize },
            playerStyle = obj.optStringAny("player_style", "playerStyle")
                .ifBlank { defaults.playerStyle },
            libraryLayout = obj.optStringAny("library_layout", "libraryLayout")
                .ifBlank { defaults.libraryLayout },
            animations = obj.optBooleanAny(
                defaults.animations, "animations"
            ),
            outlines = if (obj.has("outlines") &&
                !obj.isNull("outlines")
            ) obj.optBoolean("outlines", false) else null,
            wallpaperId = if (obj.has("wallpaper_id") &&
                !obj.isNull("wallpaper_id")
            ) {
                WallpaperOps.sanitizeId(obj.optString("wallpaper_id"))
            } else {
                null
            },
            wallpaperOpacity = if (obj.has("wallpaper_opacity") &&
                !obj.isNull("wallpaper_opacity")
            ) {
                obj.optInt(
                    "wallpaper_opacity",
                    Appearance.DEFAULT_WALLPAPER_OPACITY
                ).coerceIn(0, 100)
            } else {
                null
            },
            wallpaperSpotlight = if (obj.has("wallpaper_spotlight") &&
                !obj.isNull("wallpaper_spotlight")
            ) obj.optBoolean("wallpaper_spotlight", false) else null,
            beatVisualizer = if (obj.has("beat_visualizer") &&
                !obj.isNull("beat_visualizer")
            ) obj.optBoolean("beat_visualizer", true) else null,
            beatStyle = if (obj.has("beat_style") &&
                !obj.isNull("beat_style")
            ) obj.optString("beat_style", Appearance.BEAT_BARS)
            else null,
            audioQuality = obj.optStringAny(
                "audio_quality", "audioQuality"
            ),
            videoQuality = obj.optIntAny(
                0, "video_quality", "videoQuality"
            ).coerceAtLeast(0),
            lyricsAutoSearch = when {
                obj.has("lyrics_auto_search") &&
                    !obj.isNull("lyrics_auto_search") ->
                    obj.optBoolean("lyrics_auto_search", true)
                obj.has("lyricsAutoSearch") &&
                    !obj.isNull("lyricsAutoSearch") ->
                    obj.optBoolean("lyricsAutoSearch", true)
                else -> null
            },
            downloadTheme = obj.optStringAny(
                "download_theme", "downloadTheme"
            ),
            downloadAppearance = parseDownloadAppearance(obj),
            presentFields = presentFields
        )
    }

    /**
     * Fotos de fundo do backup (2.12.0): mapa id -> Base64 com
     * teto de quantidade/tamanho; lixo é pulado sem derrubar o
     * resto da restauração.
     */
    private fun parseWallpaperImages(
        root: JSONObject
    ): Map<String, String> {
        val obj = root.optJSONObject("wallpaper_images")
            ?: root.optJSONObject("wallpaperImages")
            ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = obj.keys()
        var totalChars = 0
        while (keys.hasNext() && out.size < 24) {
            val key = keys.next()
            val safe = WallpaperOps.sanitizeId(key)
            if (safe.isBlank()) continue
            val value = obj.optString(key)
            if (value.isBlank() || value.length > 1_600_000) continue
            totalChars += value.length
            if (totalChars > 8_000_000) break
            out[safe] = value
        }
        return out
    }

    /** Opções granulares do Baixar no backup (1.16.0), aditivo. */
    private fun downloadAppearanceToJson(
        d: DownloadAppearance
    ): JSONObject {
        val a = d.normalized()
        return JSONObject()
            .put("preset", a.preset)
            .put("layout", a.layout)
            .put("thumb_size", a.thumbSize)
            .put("thumb_shape", a.thumbShape)
            .put("card_style", a.cardStyle)
            .put("density", a.density)
            .put("actions", a.actions)
            .put("title_lines", a.titleLines)
            .put("show_meta", a.showMeta)
            .put("show_duration", a.showDuration)
            .put("show_badges", a.showBadges)
            .put("show_banner", a.showBanner)
            .put("title_over_thumb", a.titleOverThumb)
            .put("show_big_title", a.showBigTitle)
            .put("show_back", a.showBack)
            .put("channel_style", a.channelStyle)
            .put("tabs_style", a.tabsStyle)
            .put("search_on_top", a.searchOnTop)
            .put("accent_custom", a.accentCustom)
            .put("background_id", a.backgroundId)
    }

    /**
     * Lê as opções do Baixar tolerando chave ausente, desconhecida
     * ou com tipo errado: o que faltar cai no padrão e o resto
     * importa. Sem o objeto (backup antigo), devolve null.
     */
    private fun parseDownloadAppearance(
        settings: JSONObject
    ): DownloadAppearance? {
        val obj = settings.optJSONObject("download_appearance")
            ?: settings.optJSONObject("downloadAppearance")
            ?: return null
        val fallback = DownloadAppearance.default()
        fun str(key: String, camel: String, default: String): String =
            obj.optStringAny(key, camel).ifBlank { default }
        return DownloadAppearance(
            preset = str("preset", "preset", fallback.preset),
            layout = str("layout", "layout", fallback.layout),
            thumbSize = str(
                "thumb_size", "thumbSize", fallback.thumbSize
            ),
            thumbShape = str(
                "thumb_shape", "thumbShape", fallback.thumbShape
            ),
            cardStyle = str(
                "card_style", "cardStyle", fallback.cardStyle
            ),
            density = str("density", "density", fallback.density),
            actions = str("actions", "actions", fallback.actions),
            titleLines = obj.optIntAny(
                fallback.titleLines, "title_lines", "titleLines"
            ),
            showMeta = obj.optBooleanAny(
                fallback.showMeta, "show_meta", "showMeta"
            ),
            showDuration = obj.optBooleanAny(
                fallback.showDuration, "show_duration", "showDuration"
            ),
            showBadges = obj.optBooleanAny(
                fallback.showBadges, "show_badges", "showBadges"
            ),
            showBanner = obj.optBooleanAny(
                fallback.showBanner, "show_banner", "showBanner"
            ),
            titleOverThumb = obj.optBooleanAny(
                fallback.titleOverThumb,
                "title_over_thumb", "titleOverThumb"
            ),
            showBigTitle = obj.optBooleanAny(
                fallback.showBigTitle, "show_big_title", "showBigTitle"
            ),
            showBack = obj.optBooleanAny(
                fallback.showBack, "show_back", "showBack"
            ),
            channelStyle = str(
                "channel_style", "channelStyle", fallback.channelStyle
            ),
            tabsStyle = str(
                "tabs_style", "tabsStyle", fallback.tabsStyle
            ),
            searchOnTop = obj.optBooleanAny(
                fallback.searchOnTop, "search_on_top", "searchOnTop"
            ),
            accentCustom = obj.optIntAny(
                fallback.accentCustom, "accent_custom", "accentCustom"
            ),
            backgroundId = obj.optStringAny(
                "background_id", "backgroundId"
            )
        ).normalized()
    }

    private fun JSONObject.optStringAny(vararg keys: String): String {
        for (key in keys) {
            if (has(key) && !isNull(key)) return optString(key)
        }
        return ""
    }

    private fun JSONObject.optIntAny(fallback: Int, vararg keys: String): Int {
        for (key in keys) {
            if (has(key) && !isNull(key)) return optInt(key, fallback)
        }
        return fallback
    }

    private fun JSONObject.optBooleanAny(
        fallback: Boolean,
        vararg keys: String
    ): Boolean {
        for (key in keys) {
            if (has(key) && !isNull(key)) return optBoolean(key, fallback)
        }
        return fallback
    }

    /**
     * Mescla canais importados nos atuais sem apagar nada: canal novo
     * entra; canal existente mantém nome personalizado local. Puro.
     */
    fun mergeChannels(
        current: List<ChannelInfo>,
        imported: List<ChannelInfo>
    ): List<ChannelInfo> {
        val result = current.toMutableList()
        for (channel in imported) {
            val index = result.indexOfFirst { it.id == channel.id }
            if (index < 0) {
                result.add(channel)
            } else {
                val old = result[index]
                result[index] = old.copy(
                    handle = old.handle.ifBlank { channel.handle },
                    avatarUrl = old.avatarUrl.ifBlank { channel.avatarUrl },
                    customName = old.customName.ifBlank { channel.customName }
                )
            }
        }
        return result
    }
}

// ------------------------------------------------------------------ equalizador

/**
 * Presets do equalizador como ganhos relativos por faixa de frequência
 * (grave -> agudo), normalizados -1..1. A aplicação nas bandas reais do
 * aparelho fica no PlayerManager/EqualizerManager. Puro/testável.
 */
object EqPresets {
    // 2.12.0: presets no estilo Lark (Rock, Pop, Jazz, Clássico,
    // Dance) somados aos que já existiam — os nomes antigos ficam
    // para o preset salvo dele continuar valendo.
    val NAMES = listOf(
        "Normal", "Grave+", "Agudo+", "Vocal", "Festa", "Suave",
        "Rock", "Pop", "Jazz", "Clássico", "Dance"
    )

    /** Rótulo do ajuste manual (arrastar uma banda vira isto). */
    const val CUSTOM = "Personalizado"

    private val CURVES = listOf(
        floatArrayOf(0f, 0f, 0f, 0f, 0f),                    // Normal
        floatArrayOf(0.9f, 0.6f, 0.1f, 0f, 0f),              // Grave+
        floatArrayOf(0f, 0f, 0.1f, 0.6f, 0.9f),              // Agudo+
        floatArrayOf(-0.3f, 0.1f, 0.8f, 0.5f, 0f),           // Vocal
        floatArrayOf(0.8f, 0.4f, -0.2f, 0.4f, 0.8f),         // Festa
        floatArrayOf(0.4f, 0.2f, 0f, 0.2f, 0.3f),            // Suave
        floatArrayOf(0.7f, 0.3f, -0.2f, 0.3f, 0.7f),        // Rock
        floatArrayOf(0.2f, 0.5f, 0.7f, 0.5f, 0.2f),         // Pop
        floatArrayOf(0.5f, 0.3f, 0.1f, 0.4f, 0.6f),         // Jazz
        floatArrayOf(0.5f, 0.2f, -0.1f, 0.2f, 0.5f),        // Clássico
        floatArrayOf(0.9f, 0.5f, 0f, 0.4f, 0.7f)            // Dance
    )

    /** Ganho -1..1 para a banda [band] de [bandCount] no preset [preset]. */
    fun gainFor(preset: Int, band: Int, bandCount: Int): Float {
        val curve = CURVES.getOrNull(preset) ?: return 0f
        return interpolate(curve, band, bandCount)
    }

    /**
     * Interpola uma curva de ganhos para [bandCount] bandas —
     * serve para o preset (5 pontos) e para o ajuste manual
     * salvo num aparelho com outro número de bandas.
     */
    fun interpolate(curve: FloatArray, band: Int, bandCount: Int): Float {
        if (curve.isEmpty() || bandCount <= 0 ||
            band !in 0 until bandCount
        ) {
            return 0f
        }
        if (bandCount == 1) return curve[curve.size / 2]
        if (curve.size == 1) return curve[0].coerceIn(-1f, 1f)
        val pos = band.toFloat() / (bandCount - 1) * (curve.size - 1)
        val low = pos.toInt().coerceIn(0, curve.size - 1)
        val high = min(low + 1, curve.size - 1)
        val frac = pos - low
        return (curve[low] + (curve[high] - curve[low]) * frac)
            .coerceIn(-1f, 1f)
    }

    /** Ganhos de um preset para [bandCount] bandas. */
    fun gainsFor(presetName: String, bandCount: Int): List<Float> {
        val index = NAMES.indexOf(presetName).coerceAtLeast(0)
        return (0 until bandCount.coerceAtLeast(1)).map { band ->
            gainFor(index, band, bandCount.coerceAtLeast(1))
        }
    }

    /** Reamostra ganhos salvos para outro número de bandas. */
    fun resample(gains: List<Float>, bandCount: Int): List<Float> {
        val count = bandCount.coerceAtLeast(1)
        if (gains.isEmpty()) return List(count) { 0f }
        val curve = FloatArray(gains.size) {
            gains[it].coerceIn(-1f, 1f)
        }
        return (0 until count).map { band ->
            interpolate(curve, band, count)
        }
    }

    /** Frequências canônicas (Hz) quando o aparelho não informa. */
    val CANONICAL_FREQS_HZ = listOf(60, 230, 910, 3600, 14000)

    /** Rótulo curto de frequência: 60, 230, 910, 3,6k, 14k. */
    fun freqLabel(hz: Int): String = when {
        hz <= 0 -> "—"
        hz < 1000 -> hz.toString()
        hz < 10000 -> {
            val k = hz / 1000f
            val text = if (k % 1f == 0f) {
                k.toInt().toString()
            } else {
                "%.1f".format(k).replace('.', ',')
            }
            text + "k"
        }
        else -> (hz / 1000).toString() + "k"
    }

    /** Rótulo de ganho em dB a partir do ganho -1..1 e do teto. */
    fun dbLabel(gain: Float, maxDb: Float): String {
        val db = gain.coerceIn(-1f, 1f) * maxDb
        val rounded = kotlin.math.round(db * 10) / 10f
        val sign = if (rounded > 0) "+" else ""
        val text = if (rounded % 1f == 0f) {
            rounded.toInt().toString()
        } else {
            "%.1f".format(rounded).replace('.', ',')
        }
        return "$sign$text dB"
    }

    /** Serializa ganhos manuais para persistência (CSV curto). */
    fun gainsToCsv(gains: List<Float>): String =
        gains.joinToString(",") {
            "%.3f".format(it.coerceIn(-1f, 1f)).replace(',', '.')
        }

    /** Lê ganhos manuais tolerando lixo (vazio = sem ajuste). */
    fun gainsFromCsv(raw: String?): List<Float> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(",").mapNotNull { part ->
            part.trim().toFloatOrNull()?.coerceIn(-1f, 1f)
        }.take(16)
    }
}

// ------------------------------------------------------------------ 60 backup portátil

/**
 * Item 60: reencaixe de playlists/favoritas de um backup em outro
 * celular. Primeiro pelo ID do MediaStore (mesmo aparelho); se não
 * achar, por título+artista normalizados (sem acento/caixa), com
 * tolerância de duração de 3s quando os dois lados têm duração.
 * Artista genérico ("<unknown>", vazio) não veta o casamento pelo
 * título. Puro/testável.
 */
object PortableBackupOps {

    data class MatchResult(
        val matchedIds: List<Long>,
        val unmatched: List<Backup.SongRef>
    )

    private fun genericArtist(artist: String): Boolean {
        val n = normalizeForMatch(artist)
        return n.isBlank() || n == "<unknown>" || n == "unknown" ||
            n == "desconhecido" || n == "artista desconhecido"
    }

    fun match(
        refs: List<Backup.SongRef>,
        songs: List<Song>
    ): MatchResult {
        val byId = songs.associateBy { it.id }
        val matched = ArrayList<Long>()
        val seen = HashSet<Long>()
        val unmatched = ArrayList<Backup.SongRef>()
        for (ref in refs) {
            // 2.16.2: id local só casa se os metadados da ref
            // forem compatíveis com a música que hoje tem esse
            // id (id do MediaStore é reaproveitado: sem conferir,
            // restaurar backup antigo punha música errada na
            // playlist). Incompatível cai no casamento por
            // metadados e, sem casar, fica pendente.
            val byRefId = if (ref.id > 0) {
                byId[ref.id]?.takeIf { song ->
                    (ref.title.isBlank() ||
                        normalizeForMatch(song.title) ==
                        normalizeForMatch(ref.title)) &&
                        (genericArtist(ref.artist) ||
                            genericArtist(song.artist) ||
                            normalizeForMatch(song.artist) ==
                            normalizeForMatch(ref.artist)) &&
                        (ref.durationMs <= 0 || song.duration <= 0 ||
                            kotlin.math.abs(
                                song.duration - ref.durationMs
                            ) <= 3000L)
                }
            } else {
                null
            }
            val found = byRefId ?: run {
                val title = normalizeForMatch(ref.title)
                if (title.isBlank()) {
                    null
                } else {
                    val candidates = songs.filter { song ->
                        normalizeForMatch(song.title) == title &&
                            (genericArtist(ref.artist) ||
                                genericArtist(song.artist) ||
                                normalizeForMatch(song.artist) ==
                                normalizeForMatch(ref.artist)) &&
                            (ref.durationMs <= 0 || song.duration <= 0 ||
                                kotlin.math.abs(
                                    song.duration - ref.durationMs
                                ) <= 3000L)
                    }
                    // Com vários candidatos, o de duração mais perto.
                    if (ref.durationMs > 0) {
                        candidates.minByOrNull {
                            kotlin.math.abs(it.duration - ref.durationMs)
                        }
                    } else {
                        candidates.firstOrNull()
                    }
                }
            }
            if (found != null) {
                if (seen.add(found.id)) matched.add(found.id)
            } else if (ref.title.isNotBlank()) {
                unmatched.add(ref)
            }
            // Ref só com id e sem título (backup antigo) que não
            // casou: nada a guardar para depois, some em silêncio
            // do relatório de pendentes (conta como não encontrada
            // na importação pelo total de refs).
        }
        return MatchResult(matched, unmatched)
    }

    /** Refs de uma lista de ids usando a biblioteca atual. */
    fun refsFor(ids: Collection<Long>, songs: List<Song>): List<Backup.SongRef> {
        val byId = songs.associateBy { it.id }
        return ids.map { id ->
            val song = byId[id]
            if (song == null) {
                Backup.SongRef(id = id)
            } else {
                Backup.SongRef(
                    id = song.id, title = song.title,
                    artist = song.artist, album = song.album,
                    durationMs = song.duration
                )
            }
        }
    }
}

/**
 * Referências de backup que ainda não encaixaram neste aparelho
 * (música ainda não baixada aqui). Ficam guardadas e reencaixam
 * sozinhas quando a biblioteca muda (ex.: depois de baixar).
 */
object PortablePendingStore {
    private const val PREFS = "sol_player_portable_pending"
    private const val KEY_PLAYLISTS = "playlist_refs"
    private const val KEY_FAVORITES = "favorite_refs"

    fun loadPlaylists(context: Context): Map<String, List<Backup.SongRef>> {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_PLAYLISTS, null) ?: return emptyMap()
            val obj = JSONObject(raw)
            val out = LinkedHashMap<String, List<Backup.SongRef>>()
            val names = obj.keys()
            while (names.hasNext()) {
                val name = names.next()
                val refs = Backup.SongRef.listFromJson(
                    obj.optJSONArray(name)
                )
                if (refs.isNotEmpty()) out[name] = refs
            }
            out
        } catch (ignored: Exception) {
            emptyMap()
        }
    }

    fun loadFavorites(context: Context): List<Backup.SongRef> {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_FAVORITES, null) ?: return emptyList()
            Backup.SongRef.listFromJson(JSONArray(raw))
        } catch (ignored: Exception) {
            emptyList()
        }
    }

    fun save(
        context: Context,
        playlists: Map<String, List<Backup.SongRef>>,
        favorites: List<Backup.SongRef>
    ) {
        try {
            val obj = JSONObject()
            for ((name, refs) in playlists) {
                if (refs.isEmpty()) continue
                val arr = JSONArray()
                refs.forEach { arr.put(it.toJson()) }
                obj.put(name, arr)
            }
            val favArr = JSONArray()
            favorites.forEach { favArr.put(it.toJson()) }
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_PLAYLISTS, obj.toString())
                .putString(KEY_FAVORITES, favArr.toString())
                .apply()
        } catch (ignored: Exception) {
        }
    }

    /** Junta pendentes novos sem duplicar (título+artista). */
    fun mergeRefs(
        current: List<Backup.SongRef>,
        added: List<Backup.SongRef>
    ): List<Backup.SongRef> {
        val out = current.toMutableList()
        for (ref in added) {
            val key = normalizeForMatch(ref.title) + "|" +
                normalizeForMatch(ref.artist)
            if (out.none {
                    normalizeForMatch(it.title) + "|" +
                        normalizeForMatch(it.artist) == key
                }
            ) {
                out.add(ref)
            }
        }
        return out
    }
}
