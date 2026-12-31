package com.sol.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import kotlin.math.cos
import kotlin.math.sin

/**
 * Recursos da 1.5.0: duplicadas, só-Wi-Fi + fila pendente de download,
 * continuar de onde parou e crossfade. Lógica pura testável na JVM;
 * stores em SharedPreferences com chaves novas.
 */

// ------------------------------------------------------------------ duplicadas

object DuplicateFinder {

    /**
     * Normaliza título para comparar: minúsculas, sem acento, sem sufixo
     * de cópia "(1)"/"[2]"/" - cópia", espaços colapsados. Puro/testável.
     */
    fun normalizeTitle(raw: String): String {
        var s = Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()
            .trim()
        s = s.replace(Regex("\\s*[\\(\\[]\\d+[\\)\\]]\\s*$"), "")
        s = s.replace(Regex("\\s*-\\s*(copia|copy)\\s*$"), "")
        s = s.replace(Regex("[^a-z0-9]+"), " ").trim()
        return s.replace(Regex("\\s+"), " ")
    }

    /** Metadados mais completos = cópia melhor para manter. */
    fun metadataScore(song: Song): Int {
        var score = 0
        if (song.artist.isNotBlank() &&
            !song.artist.contains("unknown", ignoreCase = true)
        ) score += 2
        if (song.album.isNotBlank() &&
            !song.album.contains("unknown", ignoreCase = true)
        ) score += 2
        if (song.sizeBytes > 0) score += 1
        if (song.albumId > 0) score += 1
        return score
    }

    /** A cópia que fica: melhor metadado; empate, a mais antiga. */
    fun keeperOf(group: List<Song>): Song =
        group.sortedWith(
            compareByDescending<Song> { metadataScore(it) }
                .thenBy { if (it.dateAdded > 0) it.dateAdded else Long.MAX_VALUE }
                .thenBy { it.id }
        ).first()

    /**
     * Grupos de prováveis duplicadas: mesmo título normalizado,
     * artista compatível (igual normalizado ou um desconhecido) e
     * duração a no máximo 3s. Tamanho igual reforça, mas não é
     * exigido (a mesma música rebaixada pode vir com outro tamanho).
     * Nunca agrupa só por artista/álbum. Puro/testável.
     */
    fun findGroups(songs: List<Song>): List<List<Song>> {
        val byTitle = songs
            .filter { normalizeTitle(it.title).isNotBlank() }
            .groupBy { normalizeTitle(it.title) }
        val groups = ArrayList<List<Song>>()
        for ((_, sameTitle) in byTitle) {
            if (sameTitle.size < 2) continue
            val sorted = sameTitle.sortedBy { it.duration }
            // Vários clusters: artista diferente no meio não pode
            // separar duas cópias do mesmo artista (2.9.0).
            val clusters = ArrayList<ArrayList<Song>>()
            for (song in sorted) {
                val target = clusters.firstOrNull { cluster ->
                    song.duration - cluster.first().duration <= 3000L &&
                        (LibraryOps.nameKey(song.artist).isEmpty() ||
                            cluster.any {
                                LibraryOps.nameKey(it.artist).isEmpty() ||
                                    LibraryOps.nameKey(it.artist) ==
                                    LibraryOps.nameKey(song.artist)
                            })
                }
                if (target != null) target.add(song)
                else clusters.add(arrayListOf(song))
            }
            clusters.filter { it.size >= 2 }
                .forEach { groups.add(ArrayList(it)) }
        }
        return groups.sortedBy { normalizeTitle(it.first().title) }
    }

    /**
     * Seleção inicial de apagar: todas menos a que fica. E a regra de
     * ouro — nunca apaga todas as cópias de um grupo. Puro/testável.
     */
    fun initialDeleteSelection(group: List<Song>): Set<Long> {
        val keeper = keeperOf(group)
        return group.map { it.id }.filter { it != keeper.id }.toSet()
    }

    fun sanitizeSelection(group: List<Song>, selected: Set<Long>): Set<Long> {
        val ids = group.map { it.id }.toSet()
        val chosen = selected intersect ids
        if (chosen.size < group.size) return chosen
        // Marcou todas: desmarca a que fica.
        return chosen - keeperOf(group).id
    }
}

// ---------------------------------------------------------- foco de áudio

/**
 * Decisões puras do foco de áudio (1.6.1).
 *
 * Bug da 1.6.0: cada play criava um OnAudioFocusChangeListener e um
 * AudioFocusRequest novos. No Android, pedir foco de novo (mesmo sendo
 * o mesmo app) faz o listener anterior receber AUDIOFOCUS_LOSS, e o
 * handler antigo respondia com togglePlayPause() — a música que tinha
 * acabado de começar pausava sozinha ~1s depois, sempre.
 *
 * Correção: um único listener/request reutilizados, só pede foco se
 * ainda não tiver ([shouldRequest]), perda pausa de forma explícita e
 * idempotente (nunca toggle), e só retoma no GAIN se foi o foco que
 * pausou (perda transitória), nunca se o usuário pausou.
 *
 * 1.9.1 — guarda anti-autoplay: [State.explicitPlay] só vira true com
 * ação explícita do usuário (play, tocar numa música, mix, próxima/
 * anterior, notificação/widget/fone). Abrir/reabrir o app, restaurar
 * o estado salvo, trocar aparência ou ganhar foco NUNCA toca sozinho:
 * a retomada no GAIN exige intenção explícita viva, e restaurar/pausar
 * na mão apaga a intenção.
 */
object AudioFocusPolicy {
    // Mesmos valores de android.media.AudioManager.
    const val LOSS = -1
    const val LOSS_TRANSIENT = -2
    const val LOSS_TRANSIENT_CAN_DUCK = -3
    const val GAIN = 1

    data class State(
        val hasFocus: Boolean = false,
        val pausedByFocus: Boolean = false,
        val ducked: Boolean = false,
        /** Intenção explícita de tocar (1.9.1); sem ela, nada toca. */
        val explicitPlay: Boolean = false
    )

    data class Decision(
        val state: State,
        val pause: Boolean = false,
        val resume: Boolean = false
    )

    /** Só pede foco se ainda não tiver — nunca empilha pedidos. */
    fun shouldRequest(state: State): Boolean = !state.hasFocus

    fun onRequestResult(state: State, granted: Boolean): State =
        state.copy(hasFocus = granted)

    fun onChange(state: State, change: Int, isPlaying: Boolean): Decision =
        when (change) {
            LOSS -> Decision(
                state = State(
                    hasFocus = false, pausedByFocus = false, ducked = false,
                    explicitPlay = state.explicitPlay
                ),
                pause = isPlaying
            )
            LOSS_TRANSIENT -> Decision(
                state = State(
                    hasFocus = false,
                    // Só retoma depois se foi esta perda que pausou uma
                    // reprodução que o usuário pediu explicitamente.
                    pausedByFocus = state.explicitPlay &&
                        (isPlaying || state.pausedByFocus),
                    ducked = false,
                    explicitPlay = state.explicitPlay
                ),
                pause = isPlaying
            )
            LOSS_TRANSIENT_CAN_DUCK -> Decision(
                state = state.copy(ducked = true)
            )
            GAIN -> Decision(
                state = State(
                    hasFocus = true, pausedByFocus = false, ducked = false,
                    explicitPlay = state.explicitPlay
                ),
                // Ganhar foco nunca inicia reprodução por si só: só
                // retoma o que o foco interrompeu nesta sessão e que
                // o usuário tinha pedido explicitamente.
                resume = state.explicitPlay && state.pausedByFocus && !isPlaying
            )
            else -> Decision(state = state)
        }

    /** Usuário pausou na mão: apaga a intenção, nunca retoma sozinho. */
    fun onUserPause(state: State): State =
        state.copy(pausedByFocus = false, explicitPlay = false)

    /** Play explícito do usuário: a única forma de a intenção nascer. */
    fun onExplicitPlay(state: State): State =
        state.copy(pausedByFocus = false, explicitPlay = true)

    /**
     * Abrir/restaurar estado: intenção zerada. O app abre pausado e
     * só toca quando o usuário apertar o play.
     */
    fun onRestore(): State = State()

    /** Stop de vez: abandona o foco e limpa tudo. */
    fun onAbandon(): State = State()
}

// ------------------------------------------------------------------ só Wi-Fi

object WifiPolicy {
    /** true = deve segurar o download (só-Wi-Fi ligado e sem Wi-Fi). */
    fun shouldBlock(wifiOnly: Boolean, onWifi: Boolean): Boolean =
        wifiOnly && !onWifi
}

/** Ajustes da 1.5.0 (só-Wi-Fi desligado e crossfade desligado por padrão). */
object SolSettings {
    private const val PREFS = "sol_player_settings"
    private const val KEY_WIFI_ONLY = "wifi_only_downloads"
    private const val KEY_CROSSFADE = "crossfade_seconds"

    fun wifiOnly(context: Context): Boolean = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_WIFI_ONLY, false)
    } catch (ignored: Exception) { false }

    fun setWifiOnly(context: Context, enabled: Boolean) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_WIFI_ONLY, enabled).apply()
        } catch (ignored: Exception) { }
    }

    // ---- 2.3.0: atualização automática no Wi-Fi (ligada por
    // padrão, como ele pediu: verificar e baixar sozinho no
    // Wi-Fi e instala sozinho quando ocioso, 2.9.4) ----
    private const val KEY_AUTO_UPDATE_WIFI = "auto_update_wifi"

    fun autoUpdateWifi(context: Context): Boolean = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_UPDATE_WIFI, true)
    } catch (ignored: Exception) { true }

    fun setAutoUpdateWifi(context: Context, enabled: Boolean) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_UPDATE_WIFI, enabled).apply()
        } catch (ignored: Exception) { }
    }

    val CROSSFADE_OPTIONS = intArrayOf(0, 3, 5, 8)

    fun crossfadeSeconds(context: Context): Int = try {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_CROSSFADE, 0)
        if (saved in CROSSFADE_OPTIONS) saved else 0
    } catch (ignored: Exception) { 0 }

    fun setCrossfadeSeconds(context: Context, seconds: Int) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_CROSSFADE, if (seconds in CROSSFADE_OPTIONS) seconds else 0)
                .apply()
        } catch (ignored: Exception) { }
    }

    // ---- 1.6.0: tema de cor, volume nivelado, pular silêncio ----
    private const val KEY_THEME = "theme_id"
    private const val KEY_NORMALIZE = "normalize_volume"
    private const val KEY_SKIP_SILENCE = "skip_silence"

    fun themeId(context: Context): String = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME, "ambar") ?: "ambar"
    } catch (ignored: Exception) { "ambar" }

    private const val KEY_BACKGROUND = "background_id"

    fun backgroundId(context: Context): String = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_BACKGROUND, "grafite") ?: "grafite"
    } catch (ignored: Exception) { "grafite" }

    fun setBackgroundId(context: Context, id: String) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_BACKGROUND, SolTheme.backgroundById(id).id).apply()
        } catch (ignored: Exception) { }
        SolTheme.applyBackground(SolTheme.backgroundById(id))
    }

    fun setThemeId(context: Context, id: String) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_THEME, SolTheme.paletteById(id).id).apply()
        } catch (ignored: Exception) { }
        SolTheme.applyPalette(SolTheme.paletteById(id))
    }

    /** Volume nivelado: desligado por padrão. */
    fun normalizeVolume(context: Context): Boolean = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_NORMALIZE, false)
    } catch (ignored: Exception) { false }

    fun setNormalizeVolume(context: Context, enabled: Boolean) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_NORMALIZE, enabled).apply()
        } catch (ignored: Exception) { }
    }

    /** Pular silêncio do início/fim: desligado por padrão. */
    fun skipSilence(context: Context): Boolean = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SKIP_SILENCE, false)
    } catch (ignored: Exception) { false }

    fun setSkipSilence(context: Context, enabled: Boolean) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SKIP_SILENCE, enabled).apply()
        } catch (ignored: Exception) { }
    }

    // ---- 1.8.0: ordenação da biblioteca persistida (item 45) ----
    private const val KEY_SORT_MODE = "library_sort_mode"

    fun sortMode(context: Context): LibrarySort = try {
        LibrarySort.fromName(
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_SORT_MODE, null)
        )
    } catch (ignored: Exception) { LibrarySort.TITLE }

    fun setSortMode(context: Context, mode: LibrarySort) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_SORT_MODE, mode.name).apply()
        } catch (ignored: Exception) { }
    }

    // ---- 1.10.0: avisos de download (ligados por padrão) ----
    private const val KEY_NOTIFY_DOWNLOAD_DONE = "notify_download_done"

    /** Avisar no celular quando um download concluir (central guarda sempre). */
    fun notifyDownloadDone(context: Context): Boolean = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_NOTIFY_DOWNLOAD_DONE, true)
    } catch (ignored: Exception) { true }

    fun setNotifyDownloadDone(context: Context, enabled: Boolean) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_NOTIFY_DOWNLOAD_DONE, enabled).apply()
        } catch (ignored: Exception) { }
    }

    // ---- 1.11.0: qualidade de download (47) e letra automática (52) ----
    private const val KEY_AUDIO_QUALITY = "download_audio_quality"
    private const val KEY_VIDEO_QUALITY = "download_video_quality"
    private const val KEY_LYRICS_AUTO = "lyrics_auto_search"

    fun audioQuality(context: Context): String = try {
        DownloadQuality.normalizedAudio(
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_AUDIO_QUALITY, null)
        )
    } catch (ignored: Exception) { DownloadQuality.AUDIO_MP3_HIGH }

    fun setAudioQuality(context: Context, value: String) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(
                    KEY_AUDIO_QUALITY, DownloadQuality.normalizedAudio(value)
                ).apply()
        } catch (ignored: Exception) { }
    }

    fun videoQuality(context: Context): Int = try {
        DownloadQuality.normalizedVideoHeight(
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_VIDEO_QUALITY, 720)
        )
    } catch (ignored: Exception) { 720 }

    fun setVideoQuality(context: Context, height: Int) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(
                    KEY_VIDEO_QUALITY,
                    DownloadQuality.normalizedVideoHeight(height)
                ).apply()
        } catch (ignored: Exception) { }
    }

    /** Buscar letra na internet ao abrir a letra (52). Ligado por padrão. */
    fun lyricsAutoSearch(context: Context): Boolean = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_LYRICS_AUTO, true)
    } catch (ignored: Exception) { true }

    fun setLyricsAutoSearch(context: Context, enabled: Boolean) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_LYRICS_AUTO, enabled).apply()
        } catch (ignored: Exception) { }
    }
}

// ------------------------------------------------------------------ fila pendente

data class PendingDownload(
    val videoId: String,
    val title: String,
    val isAudio: Boolean,
    val channelId: String = "",
    val channelName: String = "",
    /**
     * Baixar mesmo se já houver música equivalente na biblioteca
     * (usuário confirmou "baixar mesmo assim" ou pediu tentar de
     * novo na central). Lote comum usa false e pula duplicadas.
     */
    val force: Boolean = false,
    /** 1.11.0 (47): qualidade escolhida ao enfileirar. */
    val audioQuality: String = "",
    val videoQuality: Int = 0,
    /** 1.11.0 (50): tentativas automáticas já feitas. */
    val attempts: Int = 0
)

object PendingQueueOps {

    fun toJson(items: List<PendingDownload>): String {
        val array = JSONArray()
        for (item in items) {
            array.put(JSONObject().apply {
                put("videoId", item.videoId)
                put("title", item.title)
                put("isAudio", item.isAudio)
                put("channelId", item.channelId)
                put("channelName", item.channelName)
                put("force", item.force)
                put("audioQuality", item.audioQuality)
                put("videoQuality", item.videoQuality)
                put("attempts", item.attempts)
            })
        }
        return array.toString()
    }

    fun fromJson(raw: String?): List<PendingDownload> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val items = ArrayList<PendingDownload>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val videoId = obj.optString("videoId")
                if (videoId.isBlank()) continue
                items.add(
                    PendingDownload(
                        videoId = videoId,
                        title = obj.optString("title"),
                        isAudio = obj.optBoolean("isAudio", true),
                        channelId = obj.optString("channelId"),
                        channelName = obj.optString("channelName"),
                        force = obj.optBoolean("force", false),
                        audioQuality = obj.optString("audioQuality"),
                        videoQuality = obj.optInt("videoQuality", 0),
                        attempts = obj.optInt("attempts", 0).coerceAtLeast(0)
                    )
                )
            }
            items
        } catch (ignored: Exception) {
            emptyList()
        }
    }

    /** Acrescenta sem duplicar (mesmo vídeo+formato já pendente fica um só). */
    fun merge(
        existing: List<PendingDownload>,
        newItems: List<PendingDownload>
    ): List<PendingDownload> {
        val merged = ArrayList(existing)
        for (item in newItems) {
            val index = merged.indexOfFirst {
                it.videoId == item.videoId && it.isAudio == item.isAudio
            }
            if (index < 0) {
                merged.add(item)
            } else if (item.audioQuality.isNotBlank() || item.videoQuality > 0 ||
                item.force
            ) {
                // Re-enfileirar com outra qualidade atualiza o pendente
                // em vez de ignorar em silêncio (47).
                val old = merged[index]
                merged[index] = old.copy(
                    title = item.title.ifBlank { old.title },
                    channelId = item.channelId.ifBlank { old.channelId },
                    channelName = item.channelName.ifBlank { old.channelName },
                    force = old.force || item.force,
                    audioQuality = item.audioQuality.ifBlank { old.audioQuality },
                    videoQuality = if (item.videoQuality > 0) {
                        item.videoQuality
                    } else old.videoQuality
                )
            }
        }
        return merged
    }

    /**
     * 63: manda um item esperando para a frente. Se há um baixando
     * ([currentVideoId]/[currentIsAudio]), ele vira o próximo da
     * fila (não interrompe o atual). Puro/testável.
     */
    fun moveToFront(
        items: List<PendingDownload>,
        videoId: String,
        isAudio: Boolean,
        currentVideoId: String? = null,
        currentIsAudio: Boolean? = null
    ): List<PendingDownload> {
        val index = items.indexOfFirst {
            it.videoId == videoId && it.isAudio == isAudio
        }
        if (index < 0) return items
        val item = items[index]
        if (currentVideoId == videoId && currentIsAudio == isAudio) {
            return items
        }
        val rest = items.filterIndexed { i, _ -> i != index }
        val insertAt = if (currentVideoId != null && rest.isNotEmpty() &&
            rest.first().videoId == currentVideoId &&
            rest.first().isAudio == currentIsAudio
        ) 1 else 0
        return rest.toMutableList().apply { add(insertAt, item) }
    }

    /** Item concluído/pulado sai da fila pendente. */
    fun without(
        items: List<PendingDownload>,
        videoId: String,
        isAudio: Boolean
    ): List<PendingDownload> =
        items.filterNot { it.videoId == videoId && it.isAudio == isAudio }
}

/** Fila de download persistente: sobrevive a fechar o app / cair a internet. */
class PendingDownloadStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("sol_player_pending_downloads", Context.MODE_PRIVATE)

    // Trava compartilhada: serviço, telas e verificador mexem na
    // mesma fila ao mesmo tempo (1.10.0).
    fun load(): List<PendingDownload> = synchronized(LOCK) {
        PendingQueueOps.fromJson(prefs.getString(KEY, null))
    }

    fun save(items: List<PendingDownload>) {
        synchronized(LOCK) {
            prefs.edit().putString(KEY, PendingQueueOps.toJson(items)).apply()
        }
    }

    fun addAll(newItems: List<PendingDownload>): List<PendingDownload> =
        synchronized(LOCK) {
            val merged = PendingQueueOps.merge(load(), newItems)
            save(merged)
            merged
        }

    /** Atualiza um pendente (ex.: dono/título identificados no lote de links). */
    fun update(item: PendingDownload) {
        synchronized(LOCK) {
            save(load().map {
                if (it.videoId == item.videoId && it.isAudio == item.isAudio) item else it
            })
        }
    }

    fun remove(videoId: String, isAudio: Boolean): List<PendingDownload> =
        synchronized(LOCK) {
            val remaining = PendingQueueOps.without(load(), videoId, isAudio)
            save(remaining)
            remaining
        }

    fun clear() {
        synchronized(LOCK) {
            prefs.edit().remove(KEY).apply()
        }
    }

    /** 63: reordena a fila persistida (ver PendingQueueOps). */
    fun moveToFront(
        videoId: String,
        isAudio: Boolean,
        currentVideoId: String?,
        currentIsAudio: Boolean?
    ): List<PendingDownload> = synchronized(LOCK) {
        val moved = PendingQueueOps.moveToFront(
            load(), videoId, isAudio, currentVideoId, currentIsAudio
        )
        save(moved)
        moved
    }

    companion object {
        private const val KEY = "pending_queue_v1"
        private val LOCK = Any()
    }
}

// ------------------------------------------------------------------ continuar de onde parou

data class PlaybackState(
    val queueIds: List<Long>,
    val currentIndex: Int,
    val positionMs: Int,
    val shuffle: Boolean,
    val repeatMode: Int,
    val speedIndex: Int,
    // 2.12.0: ordem original antes de embaralhar, para desligar
    // o aleatório restaurar a fila como era. Vazio = estado antigo.
    val baseQueueIds: List<Long> = emptyList()
)

object PlaybackStateOps {

    fun toJson(state: PlaybackState): String = JSONObject().apply {
        put("queueIds", JSONArray(state.queueIds))
        put("currentIndex", state.currentIndex)
        put("positionMs", state.positionMs)
        put("shuffle", state.shuffle)
        put("repeatMode", state.repeatMode)
        put("speedIndex", state.speedIndex)
        if (state.baseQueueIds.isNotEmpty()) {
            put("baseQueueIds", JSONArray(state.baseQueueIds))
        }
    }.toString()

    fun fromJson(raw: String?): PlaybackState? {
        if (raw.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(raw)
            val idsArray = obj.optJSONArray("queueIds") ?: return null
            val ids = ArrayList<Long>()
            for (i in 0 until idsArray.length()) ids.add(idsArray.optLong(i))
            if (ids.isEmpty()) return null
            val baseArray = obj.optJSONArray("baseQueueIds")
            val baseIds = ArrayList<Long>()
            if (baseArray != null) {
                for (i in 0 until baseArray.length()) {
                    baseIds.add(baseArray.optLong(i))
                }
            }
            PlaybackState(
                queueIds = ids,
                currentIndex = obj.optInt("currentIndex", 0),
                positionMs = obj.optInt("positionMs", 0).coerceAtLeast(0),
                shuffle = obj.optBoolean("shuffle", false),
                repeatMode = obj.optInt("repeatMode", 0),
                speedIndex = obj.optInt("speedIndex", 1),
                baseQueueIds = baseIds
            )
        } catch (ignored: Exception) {
            null
        }
    }

    data class Restored(
        val queue: List<Song>,
        val currentIndex: Int,
        val positionMs: Int
    )

    /**
     * Reconstrói a fila com as músicas que ainda existem. Se a atual foi
     * excluída, aponta para a próxima existente (posição zerada); se não
     * sobrou nenhuma, null. Puro/testável.
     */
    fun restore(state: PlaybackState, library: List<Song>): Restored? {
        val byId = library.associateBy { it.id }
        val existing = state.queueIds.withIndex()
            .mapNotNull { (index, id) -> byId[id]?.let { index to it } }
        if (existing.isEmpty()) return null
        val queue = existing.map { it.second }
        val currentPos = existing.indexOfFirst { it.first == state.currentIndex }
        if (currentPos >= 0) {
            // 2.16.0: posição salva no fim da faixa fazia o play
            // completar na hora e pular para a próxima ao voltar.
            val dur = queue[currentPos].duration
            val pos = if (dur > 0) {
                state.positionMs.coerceIn(0, (dur - 1000).coerceAtLeast(0L).toInt())
            } else {
                state.positionMs.coerceAtLeast(0)
            }
            return Restored(queue, currentPos, pos)
        }
        val nextPos = existing.indexOfFirst { it.first > state.currentIndex }
        return if (nextPos >= 0) {
            Restored(queue, nextPos, 0)
        } else {
            Restored(queue, queue.size - 1, 0)
        }
    }
}

class PlaybackStateStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("sol_player_playback_state", Context.MODE_PRIVATE)

    fun save(state: PlaybackState) {
        prefs.edit().putString(KEY, PlaybackStateOps.toJson(state)).apply()
    }

    fun load(): PlaybackState? =
        PlaybackStateOps.fromJson(prefs.getString(KEY, null))

    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    companion object {
        private const val KEY = "state_v1"
    }
}

// ------------------------------------------------------------------ crossfade

/** 2.16.0: políticas puras do tick de progresso e do fim de faixa. */
object PlaybackTickOps {
    /** Crossfade só com o player atual, sem preparo e sem transição neste tick. */
    fun mayStartCrossfade(
        samePlayer: Boolean, isPreparing: Boolean, transitionedThisTick: Boolean
    ): Boolean = samePlayer && !isPreparing && !transitionedThisTick

    /** Pular silêncio final só corta silêncio curto (até 5s), nunca trecho quieto longo. */
    fun maySkipSilenceEnd(positionMs: Int, durationMs: Int, silenceEndMs: Int): Boolean =
        durationMs > 0 && silenceEndMs > 0 && positionMs >= silenceEndMs &&
            durationMs - positionMs in 1..5_000

    /** Conclusão muito antes da duração = arquivo truncado, não fim natural. */
    fun isPrematureCompletion(positionMs: Int, durationMs: Int): Boolean =
        durationMs > 10_000 && positionMs in 0 until durationMs &&
            durationMs - positionMs > 3_000 && positionMs < durationMs * 0.95
}

object CrossfadeMath {

    /**
     * Índice da próxima faixa para o crossfade, ou null se não há
     * próxima (fim da fila sem repetir, fila vazia, repetir uma).
     * [randomPick] só é usado no aleatório. Puro/testável.
     */
    fun nextIndex(
        queueSize: Int,
        currentIndex: Int,
        shuffle: Boolean,
        repeatMode: Int,
        randomPick: Int = -1
    ): Int? {
        if (queueSize <= 0 || currentIndex !in 0 until queueSize) return null
        if (repeatMode == PlayerManager.REPEAT_ONE) return null
        if (shuffle) {
            if (queueSize == 1) {
                return if (repeatMode == PlayerManager.REPEAT_ALL) 0 else null
            }
            val pick = if (randomPick in 0 until queueSize && randomPick != currentIndex) {
                randomPick
            } else {
                (currentIndex + 1) % queueSize
            }
            return pick
        }
        if (currentIndex < queueSize - 1) return currentIndex + 1
        return if (repeatMode == PlayerManager.REPEAT_ALL) 0 else null
    }

    /** Hora de começar a preparar/iniciar a próxima? Puro/testável. */
    fun shouldStart(
        positionMs: Int,
        durationMs: Int,
        fadeMs: Int,
        alreadyFading: Boolean
    ): Boolean {
        if (alreadyFading || fadeMs <= 0 || durationMs <= 0) return false
        val remaining = durationMs - positionMs
        return remaining in 1..fadeMs
    }

    /**
     * Volumes (atual, próxima) em potência igual: sem buraco nem pico
     * no meio da transição. progress 0..1. Puro/testável.
     */
    fun volumes(progress: Float): Pair<Float, Float> {
        val p = progress.coerceIn(0f, 1f)
        val angle = p * (Math.PI / 2).toFloat()
        return cos(angle) to sin(angle)
    }
}

// ------------------------------------------------------------------ 63 falhas da fila

/** Um download que falhou de vez, guardado para tentar de novo (63). */
data class FailedDownload(
    val item: PendingDownload,
    val error: String = "",
    val failedAtMs: Long = 0
)

/** Lista persistida de falhas (máx. 30, mais recentes primeiro). */
object FailedDownloadStore {
    private const val PREFS = "sol_player_failed_downloads"
    private const val KEY = "failed_v1"
    private const val MAX = 30
    private val LOCK = Any()

    fun load(context: Context): List<FailedDownload> = synchronized(LOCK) {
        try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, null) ?: return emptyList()
            val array = JSONArray(raw)
            val out = ArrayList<FailedDownload>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val itemObj = obj.optJSONObject("item") ?: continue
                val item = PendingQueueOps.fromJson(
                    JSONArray().put(itemObj).toString()
                ).firstOrNull() ?: continue
                out.add(
                    FailedDownload(
                        item = item,
                        error = obj.optString("error"),
                        failedAtMs = obj.optLong("failed_at_ms", 0)
                    )
                )
            }
            out
        } catch (ignored: Exception) {
            emptyList()
        }
    }

    private fun save(context: Context, items: List<FailedDownload>) {
        try {
            val array = JSONArray()
            for (failed in items.take(MAX)) {
                val itemJson = JSONArray(
                    PendingQueueOps.toJson(listOf(failed.item))
                ).optJSONObject(0) ?: continue
                array.put(
                    JSONObject()
                        .put("item", itemJson)
                        .put("error", failed.error)
                        .put("failed_at_ms", failed.failedAtMs)
                )
            }
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, array.toString()).apply()
        } catch (ignored: Exception) {
        }
    }

    fun add(context: Context, item: PendingDownload, error: String) {
        synchronized(LOCK) {
            val rest = load(context).filterNot {
                it.item.videoId == item.videoId &&
                    it.item.isAudio == item.isAudio
            }
            save(
                context,
                listOf(
                    FailedDownload(
                        item.copy(attempts = 0), error,
                        System.currentTimeMillis()
                    )
                ) + rest
            )
        }
    }

    fun remove(context: Context, videoId: String, isAudio: Boolean) {
        synchronized(LOCK) {
            save(
                context,
                load(context).filterNot {
                    it.item.videoId == videoId && it.item.isAudio == isAudio
                }
            )
        }
    }

    fun clear(context: Context) {
        synchronized(LOCK) { save(context, emptyList()) }
    }
}
