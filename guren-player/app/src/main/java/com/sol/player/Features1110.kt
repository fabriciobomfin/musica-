package com.sol.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.abs

/**
 * 1.11.0: lógica pura + stores dos itens 46–50, 52, 54, 56–59.
 * Visão: app para baixar e escutar músicas (com opção de vídeo).
 */

// ------------------------------------------------------------------ texto

private val MATCH_ACCENT_REGEX = Regex("\\p{Mn}+")
private val MATCH_SPACE_REGEX = Regex("\\s+")

/** Minúsculas, sem acentos, espaços normalizados. Puro/testável. */
fun normalizeForMatch(raw: String): String {
    val decomposed = Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
    return decomposed.replace(MATCH_ACCENT_REGEX, "")
        .replace(MATCH_SPACE_REGEX, " ").trim()
}

/** "4:31" / "1:02:03" -> segundos; inválido -> 0. Puro/testável. */
fun parseDurationTextToSeconds(raw: String): Long {
    val parts = raw.trim().split(":")
    if (parts.isEmpty() || parts.size > 3) return 0
    var total = 0L
    for (part in parts) {
        val value = part.trim().toLongOrNull() ?: return 0
        if (value < 0) return 0
        total = total * 60 + value
    }
    return total
}

// ------------------------------------------------------------------ 47 qualidade

object DownloadQuality {
    const val AUDIO_ORIGINAL = "original"
    const val AUDIO_MP3_HIGH = "mp3_alta"
    const val AUDIO_MP3_MEDIUM = "mp3_media"
    const val AUDIO_MP3_LIGHT = "mp3_leve"

    val AUDIO_OPTIONS = listOf(
        AUDIO_MP3_HIGH, AUDIO_MP3_MEDIUM, AUDIO_MP3_LIGHT, AUDIO_ORIGINAL
    )
    val AUDIO_LABELS = listOf(
        "MP3 alta (320 kbps)",
        "MP3 média (192 kbps)",
        "MP3 leve (128 kbps)",
        "Original sem converter (M4A/Opus)"
    )
    val VIDEO_OPTIONS = listOf(360, 720, 1080)
    val VIDEO_LABELS = listOf("360p (leve)", "720p (padrão)", "1080p (quando tiver)")

    fun normalizedAudio(value: String?): String =
        if (value in AUDIO_OPTIONS) value!! else AUDIO_MP3_HIGH

    fun audioLabel(value: String?): String =
        AUDIO_LABELS[AUDIO_OPTIONS.indexOf(normalizedAudio(value))]

    /** Bitrate LAME; 0 = original sem converter. */
    fun mp3BitrateKbps(value: String?): Int = when (normalizedAudio(value)) {
        AUDIO_MP3_HIGH -> 320
        AUDIO_MP3_MEDIUM -> 192
        AUDIO_MP3_LIGHT -> 128
        else -> 0
    }

    fun normalizedVideoHeight(value: Int): Int =
        if (value in VIDEO_OPTIONS) value else 720

    fun videoLabel(value: Int): String =
        VIDEO_LABELS[VIDEO_OPTIONS.indexOf(normalizedVideoHeight(value))]
}

// ------------------------------------------------------------------ 49 regras por canal

data class ChannelRules(
    val channelId: String,
    /** Ignorar Shorts em automático/Baixar novos/lote (padrão ligado). */
    val ignoreShorts: Boolean = true,
    /** 0 = sem limite. */
    val maxDurationMinutes: Int = 0,
    /** Palavras separadas por vírgula, sem diferenciar maiúsculas/acentos. */
    val ignoreWords: String = "",
    /** "audio", "video" ou "" (seguir a escolha da tela). */
    val preferredFormat: String = ""
) {
    val ignoreWordList: List<String>
        get() = ignoreWords.split(",").map { normalizeForMatch(it) }
            .filter { it.isNotBlank() }
}

object ChannelRulesOps {

    /**
     * Short pelo melhor sinal disponível: marca do extractor/RSS ou
     * duração de até 60s. Shorts de até 3 min sem marca podem passar;
     * download manual individual nunca é bloqueado por isto.
     */
    fun isShortVideo(video: VideoItem): Boolean {
        if (video.isShort) return true
        val seconds = parseDurationTextToSeconds(video.durationText)
        return seconds in 1..60
    }

    /** Motivo para pular em lote/automático, ou null se pode baixar. */
    fun skipReason(video: VideoItem, rules: ChannelRules): String? {
        if (rules.ignoreShorts && isShortVideo(video)) return "Short"
        val seconds = parseDurationTextToSeconds(video.durationText)
        if (rules.maxDurationMinutes > 0 && seconds > rules.maxDurationMinutes * 60L) {
            return "mais de ${rules.maxDurationMinutes} min"
        }
        val title = normalizeForMatch(video.title)
        for (word in rules.ignoreWordList) {
            if (word.isNotBlank() && title.contains(word)) {
                return "palavra ignorada: $word"
            }
        }
        return null
    }

    fun filterBatch(
        videos: List<VideoItem>,
        rules: ChannelRules
    ): Pair<List<VideoItem>, List<Pair<VideoItem, String>>> {
        val kept = ArrayList<VideoItem>()
        val skipped = ArrayList<Pair<VideoItem, String>>()
        for (video in videos) {
            val reason = skipReason(video, rules)
            if (reason == null) kept.add(video) else skipped.add(video to reason)
        }
        return kept to skipped
    }

    fun toJson(rules: Collection<ChannelRules>): String {
        val array = JSONArray()
        for (rule in rules) {
            array.put(JSONObject().apply {
                put("channelId", rule.channelId)
                put("ignoreShorts", rule.ignoreShorts)
                put("maxDurationMinutes", rule.maxDurationMinutes)
                put("ignoreWords", rule.ignoreWords)
                put("preferredFormat", rule.preferredFormat)
            })
        }
        return array.toString()
    }

    fun fromJson(raw: String?): List<ChannelRules> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<ChannelRules>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("channelId")
                if (id.isBlank()) continue
                result.add(
                    ChannelRules(
                        channelId = id,
                        ignoreShorts = obj.optBoolean("ignoreShorts", true),
                        maxDurationMinutes = obj.optInt("maxDurationMinutes", 0)
                            .coerceAtLeast(0),
                        ignoreWords = obj.optString("ignoreWords"),
                        preferredFormat = obj.optString("preferredFormat")
                            .takeIf { it == "audio" || it == "video" } ?: ""
                    )
                )
            }
            result
        } catch (ignored: Exception) {
            emptyList()
        }
    }
}

class ChannelRulesStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("sol_baixador", Context.MODE_PRIVATE)

    fun all(): List<ChannelRules> =
        ChannelRulesOps.fromJson(prefs.getString(KEY, null))

    fun rulesFor(channelId: String): ChannelRules =
        all().firstOrNull { it.channelId == channelId }
            ?: ChannelRules(channelId = channelId)

    fun save(rules: ChannelRules) {
        val updated = all().filterNot { it.channelId == rules.channelId } + rules
        prefs.edit().putString(KEY, ChannelRulesOps.toJson(updated)).apply()
    }

    fun saveAll(rules: List<ChannelRules>) {
        prefs.edit().putString(KEY, ChannelRulesOps.toJson(rules)).apply()
    }

    fun remove(channelId: String) {
        saveAll(all().filterNot { it.channelId == channelId })
    }

    companion object {
        private const val KEY = "channel_rules_v1"
    }
}

// ------------------------------------------------------------------ 48 playlist

object PlaylistLinkOps {
    /**
     * ID de playlist de um link colado, ou null. Mixes (RD), Watch
     * Later (WL) e Liked (LL) são recusados: não são listas fechadas
     * baixáveis. Puro/testável.
     */
    fun extractPlaylistId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        val match = Regex("""[?&]list=([A-Za-z0-9_-]{8,})""").find(text)
            ?: Regex("""youtube\.com/playlist\?list=([A-Za-z0-9_-]{8,})""").find(text)
            ?: return null
        val id = match.groupValues[1]
        if (id.startsWith("RD") || id == "WL" || id == "LL") return null
        return id
    }

    fun playlistUrl(playlistId: String): String =
        "https://www.youtube.com/playlist?list=$playlistId"

    /** Teto prático de uma playlist por vez; o excedente é informado. */
    const val MAX_PLAYLIST_ITEMS = 200
}

// ------------------------------------------------------------------ 52 letra

data class LrcLine(val timeMs: Long, val text: String)

object LyricsOps {
    private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_TAG = Regex("""(?i)\[offset:\s*([+-]?\d+)\s*]""")

    /** Letra sincronizada (.lrc) ordenada; sem tempos -> lista vazia. */
    fun parseSynced(raw: String): List<LrcLine> {
        val offset = OFFSET_TAG.find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val lines = ArrayList<LrcLine>()
        for (rawLine in raw.lines()) {
            val tags = TIME_TAG.findAll(rawLine).toList()
            if (tags.isEmpty()) continue
            val text = rawLine.replace(TIME_TAG, "").trim()
            for (tag in tags) {
                val minutes = tag.groupValues[1].toLongOrNull() ?: continue
                val seconds = tag.groupValues[2].toLongOrNull() ?: continue
                val fractionRaw = tag.groupValues[3]
                val fractionMs = when (fractionRaw.length) {
                    0 -> 0L
                    1 -> (fractionRaw.toLongOrNull() ?: 0L) * 100
                    2 -> (fractionRaw.toLongOrNull() ?: 0L) * 10
                    else -> fractionRaw.take(3).toLongOrNull() ?: 0L
                }
                val time = (minutes * 60 + seconds) * 1000 + fractionMs + offset
                lines.add(LrcLine(time.coerceAtLeast(0), text))
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    fun isSynced(raw: String): Boolean = parseSynced(raw).isNotEmpty()

    /** Texto puro para exibição sem tempos nem metadados [ti:...]. */
    fun plainText(raw: String): String =
        raw.lines().map { line ->
            line.replace(TIME_TAG, "")
                .replace(Regex("""^\[[a-zA-Z#]+:[^\]]*]\s*"""), "").trim()
        }.filter { it.isNotBlank() }.joinToString("\n")

    /** Índice da linha atual para a posição, ou -1 antes da primeira. */
    fun lineIndexAt(lines: List<LrcLine>, positionMs: Long): Int {
        var index = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= positionMs) index = i else break
        }
        return index
    }

    /**
     * Letra embutida USLT de um MP3 (bytes do arquivo). Parser mínimo
     * de frames ID3v2.3/v2.4; devolve null se não houver. Puro/testável
     * com bytes sintéticos.
     */
    fun extractUslt(bytes: ByteArray): String? {
        if (bytes.size < 10) return null
        if (!(bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() &&
                bytes[2] == '3'.code.toByte())
        ) return null
        val major = bytes[3].toInt() and 0xFF
        val tagSize = ((bytes[6].toInt() and 0x7F) shl 21) or
            ((bytes[7].toInt() and 0x7F) shl 14) or
            ((bytes[8].toInt() and 0x7F) shl 7) or
            (bytes[9].toInt() and 0x7F)
        var pos = 10
        val end = minOf(bytes.size, 10 + tagSize)
        while (pos + 10 <= end) {
            val frameId = String(bytes, pos, 4, Charsets.ISO_8859_1)
            if (!frameId.all { it.isLetterOrDigit() }) break
            val size = if (major >= 4) {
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
            if (size <= 0 || pos + 10 + size > end) break
            if (frameId == "USLT") {
                return decodeUsltFrame(bytes.copyOfRange(pos + 10, pos + 10 + size))
            }
            pos += 10 + size
        }
        return null
    }

    private fun decodeUsltFrame(frame: ByteArray): String? {
        if (frame.size < 5) return null
        val encoding = frame[0].toInt() and 0xFF
        // 1 byte encoding + 3 bytes idioma + descrição terminada em 0/00.
        var start = 4
        if (encoding == 1 || encoding == 2) {
            while (start + 1 < frame.size &&
                !(frame[start].toInt() == 0 && frame[start + 1].toInt() == 0)
            ) start += 2
            start += 2
        } else {
            while (start < frame.size && frame[start].toInt() != 0) start++
            start += 1
        }
        if (start >= frame.size) return null
        val charset = when (encoding) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        val text = String(frame, start, frame.size - start, charset)
            .trim('\u0000', ' ', '\n', '\r', '\t')
        return text.ifBlank { null }
    }
}

/** Letra salva por música (cache offline + edição manual). */
class LyricsStore(context: Context) {
    private val dir = File(context.applicationContext.filesDir, "lyrics")
        .apply { mkdirs() }

    private fun fileFor(songId: Long) = File(dir, "$songId.lrc")

    fun load(songId: Long): String? = try {
        fileFor(songId).takeIf { it.exists() }?.readText()?.ifBlank { null }
    } catch (ignored: Exception) {
        null
    }

    fun save(songId: Long, text: String) {
        try {
            if (text.isBlank()) fileFor(songId).delete()
            else fileFor(songId).writeText(text)
        } catch (ignored: Exception) {
        }
    }

    fun delete(songId: Long) {
        try { fileFor(songId).delete() } catch (ignored: Exception) { }
    }

    /** Apaga por id E por título+artista (senão ressuscita). */
    fun deleteAll(song: Song) {
        delete(song.id)
        try {
            fileForTitle(song.title, song.artist).delete()
        } catch (ignored: Throwable) { }
    }

    // 2.8.0: letra também guardada por título+artista, para a
    // busca que roda junto com o download (antes de a música
    // existir na biblioteca, sem id) ser encontrada ao abrir a
    // letra. A edição manual por id continua tendo prioridade.
    private fun fileForTitle(title: String, artist: String): File =
        File(dir, "t_${LyricsSearch.cacheKey(title, artist)}.lrc")

    fun loadForTitle(title: String, artist: String): String? = try {
        fileForTitle(title, artist).takeIf { it.exists() }
            ?.readText()?.ifBlank { null }
    } catch (ignored: Throwable) {
        null
    }

    fun saveForTitle(title: String, artist: String, text: String) {
        try {
            if (text.isNotBlank()) {
                fileForTitle(title, artist).writeText(text)
            }
        } catch (ignored: Throwable) {
        }
    }

    /** .lrc ao lado do arquivo de música, quando existir. */
    fun loadSidecar(song: Song): String? {
        return try {
            val audio = File(song.path)
            val base = audio.name.substringBeforeLast('.', audio.name)
            val candidates = listOf(
                File(audio.parentFile, "$base.lrc"),
                File(audio.parentFile, "$base.txt")
            )
            candidates.firstOrNull { it.exists() }
                ?.readText()?.ifBlank { null }
        } catch (ignored: Exception) {
            null
        }
    }
}


/**
 * Busca de letra (2.8.0): os títulos do YouTube vêm como
 * "Blxck - Agente do Caos (Shadow)" e o LRCLIB não acha nada
 * com o título cru (conferido na API: busca crua = vazia;
 * "Agente do Caos" + BLXCK = letra encontrada). Limpar o
 * título e tentar variantes é o que faz a letra funcionar
 * nas músicas geek dele. Puro/testável.
 */
object LyricsSearch {

    /** Artista utilizável (vazio se desconhecido). */
    fun cleanArtist(artist: String): String =
        artist.trim().takeUnless {
            it.isBlank() || it.contains("unknown", ignoreCase = true) ||
                it.contains("desconhecid", ignoreCase = true)
        } ?: ""

    /**
     * Título limpo para buscar: tira o prefixo "Artista - ",
     * parênteses/colchetes, "feat. ...", trechos depois de "|"
     * e aspas. "Blxck - Agente do Caos (Shadow)" -> "Agente do Caos".
     */
    fun cleanTrack(title: String, artist: String): String {
        var track = title.trim()
        val cleanArtist = cleanArtist(artist)
        // Prefixo "Artista - Título" (qualquer caixa).
        val dash = Regex("""^(.{1,60}?)\s+[-–—]\s+(.+)$""")
            .matchEntire(track)
        if (dash != null) {
            val prefix = dash.groupValues[1].trim()
            val rest = dash.groupValues[2].trim()
            if (cleanArtist.isBlank() ||
                normalizeForMatch(prefix) == normalizeForMatch(cleanArtist) ||
                normalizeForMatch(cleanArtist)
                    .contains(normalizeForMatch(prefix)) ||
                normalizeForMatch(prefix)
                    .contains(normalizeForMatch(cleanArtist))
            ) {
                track = rest
            }
        }
        track = track.substringBefore("|").trim()
        track = track.replace(Regex("""\([^)]*\)"""), " ")
        track = track.replace(Regex("""\[[^\]]*]"""), " ")
        track = track.replace(
            Regex("""(?i)\b(feat\.?|ft\.?|part\.?)\b.*$"""), " "
        )
        track = track.trim(' ', '"', '“', '”', '\'', '-', '–', '—')
        track = track.replace(Regex("""\s+"""), " ").trim()
        return track.ifBlank { title.trim() }
    }

    /**
     * Variantes (título, artista) para tentar, da mais precisa
     * para a mais solta, sem repetir.
     */
    fun variants(
        title: String, artist: String
    ): List<Pair<String, String>> {
        val cleanArtist = cleanArtist(artist)
        val clean = cleanTrack(title, artist)
        val noParen = title.replace(Regex("""\([^)]*\)"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        val out = ArrayList<Pair<String, String>>()
        fun add(track: String, who: String) {
            val t = track.trim()
            if (t.isBlank()) return
            val pair = t to who.trim()
            if (pair !in out) out.add(pair)
        }
        add(clean, cleanArtist)
        add(clean, "")
        add(noParen, cleanArtist)
        add(title.trim(), cleanArtist)
        return out
    }

    /** Chave do cache por título+artista (estável, sem acento). */
    fun cacheKey(title: String, artist: String): String {
        val base = normalizeForMatch(cleanTrack(title, artist)) +
            "|" + normalizeForMatch(cleanArtist(artist))
        var hash = 5381L
        for (c in base) hash = hash * 33 + c.code
        return (hash and Long.MAX_VALUE).toString(36)
    }

    /**
     * O candidato é mesmo esta música? Título precisa casar
     * (um contém o outro, sem acento/caixa) e, havendo artista
     * conhecido, o artista do candidato precisa casar também —
     * senão "Dia de Sorte" traria a letra de outro artista.
     */
    fun candidateMatches(
        candidateTrack: String,
        candidateArtist: String,
        title: String,
        artist: String
    ): Boolean {
        val clean = normalizeForMatch(cleanTrack(title, artist))
        val cand = normalizeForMatch(
            cleanTrack(candidateTrack, candidateArtist)
        )
        val candRaw = normalizeForMatch(candidateTrack)
        val titleOk = clean.isNotBlank() &&
            (cand == clean || cand.contains(clean) ||
                clean.contains(cand) || candRaw.contains(clean))
        if (!titleOk) return false
        val who = normalizeForMatch(cleanArtist(artist))
        if (who.isBlank()) return true
        val candWho = normalizeForMatch(candidateArtist)
        return candWho.isNotBlank() &&
            (candWho == who || candWho.contains(who) ||
                who.contains(candWho))
    }

    /**
     * Nota do candidato: menor = melhor. Duração perto ganha;
     * sincronizada ganha desconto; duração muito diferente
     * (>20s) é outra música e é recusada (null).
     */
    fun candidateScore(
        candidateDurationSec: Int,
        durationSec: Int,
        synced: Boolean
    ): Int? {
        if (durationSec > 0 && candidateDurationSec > 0) {
            val diff = abs(candidateDurationSec - durationSec)
            if (diff > 20) return null
            return diff - if (synced) 3 else 0
        }
        return 30 - if (synced) 3 else 0
    }

    // ---- 2.11.0: canal nem sempre e o artista ----
    // Causa raiz de "nenhuma letra aparece": o casamento exigia
    // artista == nome do canal. Nos canais dark/UNIONZ dele (e em
    // download da busca), a musica e de outro artista — o nome
    // certo esta no proprio titulo ("Blxck - Agente do Caos",
    // "Madara | Sonho Perfeito | AniRap") e era ignorado, entao
    // todo candidato era recusado. Agora as identidades possiveis
    // saem do titulo e a duracao quase exata tambem prova.

    /** Tira ruido de titulo de video (parenteses, feat, oficial). */
    fun stripNoise(raw: String): String {
        var t = raw.replace("♪", " ")
        t = t.replace(Regex("""\([^)]*\)"""), " ")
        t = t.replace(Regex("""\[[^\]]*]"""), " ")
        t = t.replace(
            Regex("""(?i)\b(feat\.?|ft\.?|part\.?|prod\.)\b.*$"""),
            " "
        )
        t = t.replace(
            Regex(
                "(?i)\\b(official|oficial|lyric video|video oficial|" +
                    "audio oficial|visualizer|clipe oficial)\\b"
            ),
            " "
        )
        return t.replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '–', '—', '|', '"', '\'')
    }

    /**
     * Identidades (musica, artista) possiveis a partir do titulo
     * do video e do canal, da mais provavel para a mais solta,
     * sem repetir. Cobre "Artista - Musica", "Musica | Artista",
     * "Musica | Subtitulo | Artista" e canal == artista.
     */
    fun identities(
        title: String, channel: String
    ): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun add(track: String, artist: String) {
            val t = stripNoise(track)
            val a = stripNoise(cleanArtist(artist))
            if (t.isBlank()) return
            val pair = t to a
            if (pair !in out) out.add(pair)
        }
        val raw = title.trim()
        val parts = raw.split("|").map { it.trim() }
            .filter { it.isNotBlank() }
        if (parts.size >= 2) {
            add(parts[0], parts.last())
            add(parts.dropLast(1).joinToString(" "), parts.last())
        }
        val dashBases = listOf(
            parts.firstOrNull() ?: raw,
            raw.substringBefore("|")
        )
        for (base in dashBases) {
            val dash = Regex("""^(.{1,60}?)\s+[-–—]\s+(.+)$""")
                .matchEntire(base.trim()) ?: continue
            // "Artista - Musica" e o inverso (subtitulo no lugar
            // do artista e inofensivo: so vira uma busca a mais).
            add(dash.groupValues[2], dash.groupValues[1])
            add(dash.groupValues[1], dash.groupValues[2])
        }
        add(cleanTrack(raw, channel), channel)
        if (parts.isNotEmpty()) add(parts[0], channel)
        add(cleanTrack(raw, ""), "")
        return out
    }

    /** Artistas conhecidos: canal + artistas extraidos do titulo. */
    fun knownArtists(title: String, channel: String): List<String> {
        val out = ArrayList<String>()
        fun add(name: String) {
            val n = normalizeForMatch(stripNoise(name))
            if (n.isNotBlank() && n !in out) out.add(n)
        }
        add(channel)
        for ((_, artist) in identities(title, channel)) add(artist)
        return out
    }

    /** O artista do candidato e um dos conhecidos? */
    fun artistMatches(
        candidateArtist: String, title: String, channel: String
    ): Boolean {
        val cand = normalizeForMatch(stripNoise(candidateArtist))
        if (cand.isBlank()) return false
        return knownArtists(title, channel).any { known ->
            cand == known || cand.contains(known) ||
                known.contains(cand)
        }
    }

    /** O titulo do candidato e esta musica? */
    fun titleMatches(
        candidateTrack: String,
        candidateArtist: String,
        title: String,
        channel: String
    ): Boolean {
        val cand = normalizeForMatch(stripNoise(candidateTrack))
        val candClean = normalizeForMatch(
            cleanTrack(candidateTrack, candidateArtist)
        )
        val tracks = HashSet<String>()
        for ((track, _) in identities(title, channel)) {
            tracks.add(normalizeForMatch(track))
        }
        tracks.add(normalizeForMatch(cleanTrack(title, channel)))
        for (track in tracks) {
            if (track.isBlank()) continue
            if (cand == track || candClean == track) return true
            // Contencao so quando o menor e substancial, para
            // "Canonico" nao casar com qualquer titulo maior.
            for (other in listOf(cand, candClean)) {
                val short = if (other.length < track.length) other
                else track
                val long = if (other.length < track.length) track
                else other
                if (short.length >= 8 && long.contains(short)) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Aceita o candidato? Titulo precisa casar; artista precisa
     * ser conhecido (canal ou artista do titulo) OU a duracao
     * ser quase exata (<=3s, prova forte em repost/canal dark).
     * Duracao longe (>20s) recusa sempre. Sem duracao conhecida,
     * artista desconhecido nao entra ("Dia de Sorte" de outro).
     */
    fun candidateAcceptable(
        candidateTrack: String,
        candidateArtist: String,
        candidateDurationSec: Int,
        title: String,
        channel: String,
        durationSec: Int
    ): Boolean {
        if (!titleMatches(
                candidateTrack, candidateArtist, title, channel
            )
        ) {
            return false
        }
        val diff = if (durationSec > 0 && candidateDurationSec > 0) {
            abs(candidateDurationSec - durationSec)
        } else {
            null
        }
        if (diff != null && diff > 20) return false
        if (artistMatches(candidateArtist, title, channel)) {
            return true
        }
        return diff != null && diff <= 3
    }

    /**
     * Nota final (menor = melhor): sincronizada ganha de simples
     * com folga (o pedido e letra sincronizada tipo Spotify),
     * depois duracao perto, depois artista conhecido.
     */
    fun finalScore(
        candidateDurationSec: Int,
        durationSec: Int,
        synced: Boolean,
        artistKnown: Boolean
    ): Int {
        val diff = if (durationSec > 0 && candidateDurationSec > 0) {
            abs(candidateDurationSec - durationSec)
        } else {
            25
        }
        return (if (synced) 0 else 100) + diff +
            if (artistKnown) 0 else 10
    }
}

/** Resultado da busca de letra, com a fonte para o log/tela. */
data class LyricsResult(
    val text: String,
    val synced: Boolean,
    /** "LRCLIB" ou "legenda do vídeo". */
    val source: String
)

/**
 * LRCLIB com identidades do titulo (2.11.0). So titulo,
 * artista e duracao saem do aparelho. Nunca inventa letra:
 * sem candidato que case, devolve null. Sincronizada sempre
 * ganha de simples entre os candidatos aceitos.
 */
object LyricsFetcher {

    fun fetch(title: String, artist: String, durationSec: Int): String? =
        fetchDetailed(title, artist, durationSec)?.text

    fun fetchDetailed(
        title: String, channel: String, durationSec: Int
    ): LyricsResult? {
        var best: Pair<Int, LyricsResult>? = null
        fun consider(obj: JSONObject) {
            if (obj.optBoolean("instrumental", false)) return
            val candTrack = obj.optString("trackName")
            val candArtist = obj.optString("artistName")
            val candDuration = obj.optInt("duration", 0)
            if (!LyricsSearch.candidateAcceptable(
                    candTrack, candArtist, candDuration,
                    title, channel, durationSec
                )
            ) {
                return
            }
            val lyrics = lyricsFromObject(obj) ?: return
            val synced = LyricsOps.parseSynced(lyrics).isNotEmpty()
            val score = LyricsSearch.finalScore(
                candDuration, durationSec, synced,
                LyricsSearch.artistMatches(candArtist, title, channel)
            )
            if (best == null || score < best!!.first) {
                best = score to LyricsResult(lyrics, synced, "LRCLIB")
            }
        }
        val seenQueries = HashSet<String>()
        for ((track, artist) in LyricsSearch.identities(title, channel)) {
            // 1) Busca exata (precisa de artista + duracao).
            if (artist.isNotBlank() && durationSec > 0) {
                val url = "https://lrclib.net/api/get" +
                    "?artist_name=${enc(artist)}" +
                    "&track_name=${enc(track)}" +
                    "&duration=$durationSec"
                if (seenQueries.add(url)) {
                    httpGetJson(url)?.let { body ->
                        try {
                            consider(JSONObject(body))
                        } catch (ignored: Throwable) {
                        }
                    }
                }
            }
            // 2) Busca por titulo/artista e busca livre.
            val urls = ArrayList<String>()
            if (artist.isNotBlank()) {
                urls.add(
                    "https://lrclib.net/api/search" +
                        "?track_name=${enc(track)}" +
                        "&artist_name=${enc(artist)}"
                )
            }
            urls.add(
                "https://lrclib.net/api/search?q=" +
                    enc((track + " " + artist).trim())
            )
            for (url in urls) {
                if (!seenQueries.add(url)) continue
                val body = httpGetJson(url) ?: continue
                try {
                    val array = JSONArray(body)
                    for (i in 0 until array.length()) {
                        array.optJSONObject(i)?.let { consider(it) }
                    }
                } catch (ignored: Throwable) {
                }
            }
            // Sincronizada com duracao perto: nao precisa procurar
            // mais (economiza rede no download em lote).
            val current = best
            if (current != null && current.first < 10) break
        }
        return best?.second
    }

    /**
     * Busca junto com o download (2.8.0, refeito na 2.11.0):
     * melhor esforco em segundo plano, com a duracao real do
     * video e a legenda do proprio video como fonte sincronizada
     * de reserva. Guarda no cache por titulo+canal, registra o
     * resultado no Ultimo log e nunca atrapalha o download.
     */
    fun fetchAfterDownload(
        context: Context,
        title: String,
        channelName: String,
        durationSec: Int = 0,
        captions: List<CaptionTrack> = emptyList(),
        searchTitle: String = title
    ) {
        if (!SolSettings.lyricsAutoSearch(context)) return
        val appContext = context.applicationContext
        Thread {
            try {
                DownloadLog.init(appContext)
                val store = LyricsStore(appContext)
                val existing = store.loadForTitle(title, channelName)
                if (existing != null &&
                    LyricsOps.parseSynced(existing).isNotEmpty()
                ) {
                    return@Thread
                }
                val fromLrclib = fetchDetailed(
                    searchTitle, channelName, durationSec
                )
                if (fromLrclib != null && fromLrclib.synced) {
                    store.saveForTitle(
                        title, channelName, fromLrclib.text
                    )
                    DownloadLog.log(
                        "Letra sincronizada baixada junto " +
                            "(LRCLIB): \"$title\""
                    )
                    return@Thread
                }
                // Sem sincronizada no LRCLIB: a legenda do video
                // (manual primeiro) vira letra sincronizada.
                val fromCaption = CaptionLyrics.fetch(captions)
                if (fromCaption != null) {
                    store.saveForTitle(
                        title, channelName, fromCaption.text
                    )
                    DownloadLog.log(
                        "Letra sincronizada baixada junto " +
                            "(legenda do vídeo): \"$title\""
                    )
                    return@Thread
                }
                if (fromLrclib != null) {
                    store.saveForTitle(
                        title, channelName, fromLrclib.text
                    )
                    DownloadLog.log(
                        "Letra simples baixada junto (LRCLIB, " +
                            "sem sincronizada): \"$title\""
                    )
                } else if (existing == null) {
                    DownloadLog.log(
                        "Letra não encontrada para \"$title\" " +
                            "(LRCLIB e legenda do vídeo)."
                    )
                }
            } catch (t: Throwable) {
                try {
                    DownloadLog.init(appContext)
                    DownloadLog.log(
                        "Letra: erro na busca junto ao download " +
                            "[${t.javaClass.simpleName}]: ${t.message}"
                    )
                } catch (ignored: Throwable) {
                }
            }
        }.start()
    }

    private fun lyricsFromObject(obj: JSONObject): String? {
        if (obj.optBoolean("instrumental", false)) return null
        val synced = obj.optString("syncedLyrics")
        if (synced.isNotBlank()) return synced
        return obj.optString("plainLyrics").ifBlank { null }
    }

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8")

    internal fun httpGetText(url: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection()
                as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                requestMethod = "GET"
                setRequestProperty(
                    "User-Agent", "Multiplayer/2.11.0 (Android)"
                )
                setRequestProperty("Accept", "application/json")
            }
            if (connection.responseCode != 200) return null
            connection.inputStream.bufferedReader(Charsets.UTF_8)
                .use { it.readText() }.ifBlank { null }
        } catch (ignored: Throwable) {
            null
        } finally {
            try {
                connection?.disconnect()
            } catch (ignored: Throwable) {
            }
        }
    }

    private fun httpGetJson(url: String): String? = httpGetText(url)
}

/**
 * Legenda do proprio video como letra sincronizada (2.11.0).
 * Preferencia: manual em portugues, manual em qualquer idioma,
 * automatica em portugues, automatica em qualquer idioma.
 * O texto e o da legenda, sem inventar nada; linha repetida
 * seguida (rolagem da legenda automatica) e deduplicada.
 */
object CaptionLyrics {

    fun pickTrack(tracks: List<CaptionTrack>): CaptionTrack? {
        fun isPt(track: CaptionTrack) =
            track.languageTag.lowercase().startsWith("pt")
        return tracks.firstOrNull { !it.autoGenerated && isPt(it) }
            ?: tracks.firstOrNull { !it.autoGenerated }
            ?: tracks.firstOrNull { isPt(it) }
            ?: tracks.firstOrNull()
    }

    fun fetch(tracks: List<CaptionTrack>): LyricsResult? {
        val ordered = ArrayList<CaptionTrack>()
        pickTrack(tracks)?.let { ordered.add(it) }
        for (track in tracks) {
            if (track !in ordered) ordered.add(track)
        }
        for (track in ordered.take(3)) {
            val body = LyricsFetcher.httpGetText(track.url)
                ?: continue
            val lrc = toLrc(body) ?: continue
            return LyricsResult(lrc, synced = true, "legenda do vídeo")
        }
        return null
    }

    /**
     * timedtext (srv1/srv3), json3 ou WebVTT -> LRC. Puro/testavel.
     * Exige pelo menos 8 linhas com tempo para nao salvar lixo.
     */
    fun toLrc(body: String): String? {
        val lines = ArrayList<Pair<Long, String>>()
        val trimmed = body.trim()
        when {
            trimmed.startsWith("{") -> parseJson3(trimmed, lines)
            trimmed.startsWith("WEBVTT") -> parseVtt(trimmed, lines)
            else -> parseTimedTextXml(trimmed, lines)
        }
        val cleaned = ArrayList<Pair<Long, String>>()
        for ((timeMs, rawText) in lines) {
            val text = rawText.replace(Regex("""\s+"""), " ").trim()
            if (text.isBlank()) continue
            if (cleaned.lastOrNull()?.second == text) continue
            cleaned.add(timeMs to text)
        }
        if (cleaned.size < 8) return null
        return cleaned.joinToString("\n") { (timeMs, text) ->
            val totalSec = timeMs / 1000
            val centis = (timeMs % 1000) / 10
            "[%02d:%02d.%02d]%s".format(
                totalSec / 60, totalSec % 60, centis, text
            )
        }
    }

    private fun parseJson3(
        body: String, out: MutableList<Pair<Long, String>>
    ) {
        try {
            val events = JSONObject(body).optJSONArray("events")
                ?: return
            for (i in 0 until events.length()) {
                val event = events.optJSONObject(i) ?: continue
                val startMs = event.optLong("tStartMs", -1L)
                if (startMs < 0) continue
                val segs = event.optJSONArray("segs") ?: continue
                val text = StringBuilder()
                for (j in 0 until segs.length()) {
                    text.append(
                        segs.optJSONObject(j)?.optString("utf8") ?: ""
                    )
                }
                out.add(startMs to text.toString())
            }
        } catch (ignored: Throwable) {
        }
    }

    private fun parseVtt(
        body: String, out: MutableList<Pair<Long, String>>
    ) {
        val timeRegex = Regex(
            """(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{3})\s*-->"""
        )
        var currentMs: Long? = null
        for (line in body.lines()) {
            val match = timeRegex.find(line)
            if (match != null) {
                val hours = match.groupValues[1].toLongOrNull() ?: 0L
                val minutes = match.groupValues[2].toLong()
                val seconds = match.groupValues[3].toLong()
                val millis = match.groupValues[4].toLong()
                currentMs = ((hours * 60 + minutes) * 60 + seconds) *
                    1000 + millis
                continue
            }
            val start = currentMs ?: continue
            val text = line.replace(Regex("""<[^>]+>"""), "").trim()
            if (text.isNotBlank() && !line.contains("-->")) {
                out.add(start to text)
                currentMs = null
            }
        }
    }

    private fun parseTimedTextXml(
        body: String, out: MutableList<Pair<Long, String>>
    ) {
        // srv3: <p t="1234" d="2000"><s>texto</s>...</p>
        val srv3 = Regex(
            """<p\s+[^>]*t="(\d+)"[^>]*>(.*?)</p>""",
            RegexOption.DOT_MATCHES_ALL
        )
        for (match in srv3.findAll(body)) {
            val startMs = match.groupValues[1].toLongOrNull() ?: continue
            val text = unescapeXml(
                match.groupValues[2].replace(Regex("""<[^>]+>"""), "")
            )
            out.add(startMs to text)
        }
        if (out.isNotEmpty()) return
        // srv1: <text start="1.234" dur="2.0">texto</text>
        val srv1 = Regex(
            """<text\s+[^>]*start="([\d.]+)"[^>]*>(.*?)</text>""",
            RegexOption.DOT_MATCHES_ALL
        )
        for (match in srv1.findAll(body)) {
            val startSec = match.groupValues[1].toDoubleOrNull()
                ?: continue
            val text = unescapeXml(
                match.groupValues[2].replace(Regex("""<[^>]+>"""), "")
            )
            out.add((startSec * 1000).toLong() to text)
        }
    }

    private fun unescapeXml(raw: String): String = raw
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("\n", " ")
}

// ------------------------------------------------------------------ 54 fila

object QueueMoveOps {
    /**
     * Move item da fila recalculando o índice atual. Não move a música
     * atual nem para antes dela (a UI só oferece nas próximas).
     * Retorna null se inválido. Puro/testável.
     */
    fun move(
        queue: List<Song>,
        currentIndex: Int,
        from: Int,
        to: Int
    ): Pair<List<Song>, Int>? {
        if (from !in queue.indices || to !in queue.indices) return null
        if (from == to) return queue to currentIndex
        if (from == currentIndex) return null
        if (currentIndex in queue.indices && to <= currentIndex) return null
        val newQueue = queue.toMutableList()
        val item = newQueue.removeAt(from)
        newQueue.add(to, item)
        return newQueue to currentIndex
    }
}

// ------------------------------------------------------------------ 56 playlists inteligentes

data class SmartRule(
    val id: String,
    val name: String,
    /** Canal/artista/pasta contém (vazio = qualquer). */
    val channelOrArtist: String = "",
    val favoritesOnly: Boolean = false,
    /** -1 = qualquer; 0 = nunca ouvida. */
    val minPlays: Int = -1,
    /** -1 = qualquer. */
    val maxPlays: Int = -1,
    /** 0 = qualquer; senão baixadas nos últimos N dias. */
    val lastDays: Int = 0,
    /** 0 = qualquer. */
    val maxDurationMinutes: Int = 0,
    val limit: Int = 100
)

object SmartPlaylistOps {
    fun evaluate(
        songs: List<Song>,
        rule: SmartRule,
        playCounts: Map<Long, Int>,
        favoriteIds: Set<Long>,
        nowSeconds: Long = System.currentTimeMillis() / 1000
    ): List<Song> {
        val needle = normalizeForMatch(rule.channelOrArtist)
        val filtered = songs.filter { song ->
            val plays = playCounts[song.id] ?: 0
            (needle.isBlank() ||
                normalizeForMatch(song.artist).contains(needle) ||
                normalizeForMatch(song.album).contains(needle) ||
                normalizeForMatch(song.folderName).contains(needle)) &&
                (!rule.favoritesOnly || song.id in favoriteIds) &&
                (rule.minPlays < 0 || plays >= rule.minPlays) &&
                (rule.maxPlays < 0 || plays <= rule.maxPlays) &&
                (rule.lastDays <= 0 || (song.dateAdded > 0 &&
                    nowSeconds - song.dateAdded <= rule.lastDays * 86400L)) &&
                (rule.maxDurationMinutes <= 0 ||
                    song.duration <= rule.maxDurationMinutes * 60_000L)
        }
        val sorted = when {
            rule.minPlays > 0 -> filtered.sortedWith(
                compareByDescending<Song> { playCounts[it.id] ?: 0 }
                    .thenBy { it.title.lowercase() }
            )
            rule.lastDays > 0 -> filtered.sortedByDescending { it.dateAdded }
            else -> filtered.sortedBy { it.title.lowercase() }
        }
        return sorted.take(rule.limit.coerceIn(1, 500))
    }

    /** Presets pedidos, sem duplicar os automáticos fixos existentes. */
    fun presets(): List<SmartRule> = listOf(
        SmartRule("preset_nunca", "Nunca ouvi (regra)", maxPlays = 0),
        SmartRule("preset_semana", "Baixadas essa semana (regra)", lastDays = 7),
        SmartRule("preset_mais", "Mais ouvidas (regra)", minPlays = 1)
    )

    fun toJson(rules: List<SmartRule>): String {
        val array = JSONArray()
        for (rule in rules) {
            array.put(JSONObject().apply {
                put("id", rule.id)
                put("name", rule.name)
                put("channelOrArtist", rule.channelOrArtist)
                put("favoritesOnly", rule.favoritesOnly)
                put("minPlays", rule.minPlays)
                put("maxPlays", rule.maxPlays)
                put("lastDays", rule.lastDays)
                put("maxDurationMinutes", rule.maxDurationMinutes)
                put("limit", rule.limit)
            })
        }
        return array.toString()
    }

    fun fromJson(raw: String?): List<SmartRule> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<SmartRule>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val name = obj.optString("name")
                if (name.isBlank()) continue
                result.add(
                    SmartRule(
                        id = obj.optString("id").ifBlank { "regra_$i" },
                        name = name,
                        channelOrArtist = obj.optString("channelOrArtist"),
                        favoritesOnly = obj.optBoolean("favoritesOnly"),
                        minPlays = obj.optInt("minPlays", -1),
                        maxPlays = obj.optInt("maxPlays", -1),
                        lastDays = obj.optInt("lastDays", 0).coerceAtLeast(0),
                        maxDurationMinutes = obj.optInt("maxDurationMinutes", 0)
                            .coerceAtLeast(0),
                        limit = obj.optInt("limit", 100).coerceIn(1, 500)
                    )
                )
            }
            result
        } catch (ignored: Exception) {
            emptyList()
        }
    }
}

class SmartPlaylistStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("sol_player_smart_playlists", Context.MODE_PRIVATE)

    fun load(): List<SmartRule> =
        SmartPlaylistOps.fromJson(prefs.getString(KEY, null))

    fun save(rules: List<SmartRule>) {
        prefs.edit().putString(KEY, SmartPlaylistOps.toJson(rules)).apply()
    }

    fun upsert(rule: SmartRule) {
        save(load().filterNot { it.id == rule.id } + rule)
    }

    fun delete(id: String) {
        save(load().filterNot { it.id == id })
    }

    companion object {
        private const val KEY = "rules_v1"
    }
}

// ------------------------------------------------------------------ 58 coleções

data class SongCollection(
    val name: String,
    /** Palavras-chave separadas por vírgula (título/artista/canal/pasta). */
    val keywords: String = "",
    val manualIds: List<Long> = emptyList(),
    /** Remoção manual prevalece sobre a regra de palavras-chave. */
    val removedIds: List<Long> = emptyList()
) {
    // 2.0.0: calculado uma vez por coleção (antes: por música).
    val keywordList: List<String> by lazy {
        keywords.split(",").map { normalizeForMatch(it) }
            .filter { it.isNotBlank() }
    }
}

object CollectionOps {
    fun matchesKeywords(song: Song, collection: SongCollection): Boolean {
        val keywords = collection.keywordList
        if (keywords.isEmpty()) return false
        val haystack = normalizeForMatch(
            "${song.title} ${song.artist} ${song.album} ${song.folderName}"
        )
        return keywords.any { haystack.contains(it) }
    }

    fun songsFor(songs: List<Song>, collection: SongCollection): List<Song> {
        val manual = collection.manualIds.toSet()
        val removed = collection.removedIds.toSet()
        return songs.filter { song ->
            song.id !in removed &&
                (song.id in manual || matchesKeywords(song, collection))
        }.sortedBy { it.title.lowercase() }
    }

    fun addManual(collection: SongCollection, songId: Long): SongCollection =
        collection.copy(
            manualIds = (collection.manualIds + songId).distinct(),
            removedIds = collection.removedIds - songId
        )

    fun removeManual(collection: SongCollection, songId: Long): SongCollection =
        collection.copy(
            manualIds = collection.manualIds - songId,
            removedIds = (collection.removedIds + songId).distinct()
        )

    fun toJson(collections: List<SongCollection>): String {
        val array = JSONArray()
        for (collection in collections) {
            array.put(JSONObject().apply {
                put("name", collection.name)
                put("keywords", collection.keywords)
                put("manualIds", JSONArray(collection.manualIds))
                put("removedIds", JSONArray(collection.removedIds))
            })
        }
        return array.toString()
    }

    fun fromJson(raw: String?): List<SongCollection> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<SongCollection>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val name = obj.optString("name")
                if (name.isBlank()) continue
                fun ids(key: String): List<Long> {
                    val idsArray = obj.optJSONArray(key) ?: return emptyList()
                    return (0 until idsArray.length()).map { idsArray.optLong(it) }
                        .filter { it != 0L }
                }
                result.add(
                    SongCollection(
                        name = name,
                        keywords = obj.optString("keywords"),
                        manualIds = ids("manualIds"),
                        removedIds = ids("removedIds")
                    )
                )
            }
            result
        } catch (ignored: Exception) {
            emptyList()
        }
    }
}

class CollectionStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("sol_player_collections", Context.MODE_PRIVATE)

    fun load(): List<SongCollection> =
        CollectionOps.fromJson(prefs.getString(KEY, null))

    fun save(collections: List<SongCollection>) {
        prefs.edit().putString(KEY, CollectionOps.toJson(collections)).apply()
    }

    fun upsert(collection: SongCollection) {
        save(load().filterNot {
            it.name.equals(collection.name, ignoreCase = true)
        } + collection)
    }

    fun delete(name: String) {
        save(load().filterNot { it.name.equals(name, ignoreCase = true) })
    }

    fun rename(oldName: String, newName: String) {
        save(load().map {
            if (it.name.equals(oldName, ignoreCase = true)) {
                it.copy(name = newName)
            } else it
        })
    }

    fun removeSongFromAll(songId: Long) {
        save(load().map {
            it.copy(
                manualIds = it.manualIds - songId,
                removedIds = it.removedIds - songId
            )
        })
    }

    companion object {
        private const val KEY = "collections_v1"
    }
}

// ------------------------------------------------------------------ 57 armazenamento

data class StorageEntry(
    val displayName: String,
    val relativePath: String,
    val isAudio: Boolean,
    val sizeBytes: Long,
    val uri: String = "",
    val title: String = ""
) {
    /** Canal/pasta: último segmento do caminho relativo. */
    val folderName: String
        get() = relativePath.trim('/').substringAfterLast('/')
            .ifBlank { "Sem pasta" }
}

data class StorageGroup(
    val folderName: String,
    val audioBytes: Long,
    val videoBytes: Long,
    val audioCount: Int,
    val videoCount: Int
) {
    val totalBytes: Long get() = audioBytes + videoBytes
}

object StorageOps {
    /** Parte de [part] em [whole], 0..1. */
    fun share(part: Long, whole: Long): Float =
        if (whole <= 0L) 0f
        else (part.toDouble() / whole).toFloat().coerceIn(0f, 1f)

    fun groups(entries: List<StorageEntry>): List<StorageGroup> =
        entries.groupBy { it.folderName }.map { (folder, items) ->
            StorageGroup(
                folderName = folder,
                audioBytes = items.filter { it.isAudio }.sumOf { it.sizeBytes },
                videoBytes = items.filter { !it.isAudio }.sumOf { it.sizeBytes },
                audioCount = items.count { it.isAudio },
                videoCount = items.count { !it.isAudio }
            )
        }.sortedByDescending { it.totalBytes }

    fun largest(entries: List<StorageEntry>, limit: Int = 20): List<StorageEntry> =
        entries.sortedByDescending { it.sizeBytes }.take(limit)

    /**
     * Duplicados exatos: mesmo tamanho E mesmo hash. [hashes] é
     * uri -> hash (calculado fora, em thread). Puro/testável.
     */
    fun exactDuplicateGroups(
        entries: List<StorageEntry>,
        hashes: Map<String, String>
    ): List<List<StorageEntry>> =
        entries.filter { hashes[it.uri]?.isNotBlank() == true }
            .groupBy { it.sizeBytes to hashes[it.uri] }
            .values.filter { it.size > 1 }
            .map { group -> group.sortedBy { it.displayName.lowercase() } }
            .sortedByDescending { group -> group.first().sizeBytes }

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.0f KB".format(bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
        else -> "%.2f GB".format(bytes / 1073741824.0)
    }
}
