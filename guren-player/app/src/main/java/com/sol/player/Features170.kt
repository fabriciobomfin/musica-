package com.sol.player

import android.content.Context
import java.text.Normalizer

/**
 * Recursos da 1.7.0 (itens 26, 27 e 31): colar vários links de uma vez,
 * faxina da biblioteca e backup automático semanal.
 *
 * Lógica pura separada e testável na JVM (LinkBatch, LibraryCleanup e
 * AutoBackupPolicy não tocam em Android); os stores são SharedPreferences
 * próprias, com chaves novas, sem tocar nas existentes. A escrita do
 * arquivo via SAF e as telas ficam na MainActivity/DownloadActivity.
 */

// ------------------------------------------------------------------ 26) colar vários links

/**
 * Extrai vários videoIds de um texto colado: um link por linha ou links
 * misturados no meio de texto (ex.: mensagem de WhatsApp com vários links
 * e comentários). Aceita youtube.com/watch?v=, youtu.be/, shorts/, live/,
 * embed/, v/, music.youtube.com e youtube-nocookie.com/embed/, com ou sem
 * https:// e www., e também ID puro de 11 caracteres em linha própria.
 *
 * Processa token a token (não usa extractVideoId no texto inteiro, que
 * acharia só o primeiro id, nem num token qualquer, que aceitaria um
 * "?v=" em qualquer site): o host precisa ser mesmo do YouTube e o id
 * precisa ter exatamente 11 caracteres. Puro/testável.
 */
object LinkBatch {

    data class Result(
        /** Ids válidos, na ordem em que apareceram, sem repetir. */
        val videoIds: List<String>,
        /** Quantas ocorrências repetidas foram removidas. */
        val duplicatesRemoved: Int,
        /**
         * Tokens que parecem link (contêm ://, youtube., youtu.be ou
         * www.) mas não são um vídeo válido — ex.: link de canal, de
         * outro site, id com tamanho errado. Palavras comuns de prosa
         * nunca entram aqui. Sem repetir, na ordem em que apareceram.
         */
        val ignored: List<String>
    )

    private const val ID = "[A-Za-z0-9_-]{11}"

    private val PURE_ID = Regex("^$ID$")

    // youtube.com (www./m./music. opcionais): watch?v=, shorts/, live/,
    // embed/ e v/. O id precisa terminar em fim de token, /, ?, # ou &
    // (um 12º caractere de id invalida o token inteiro).
    private val YOUTUBE_LINK = Regex(
        "^(?:https?://|//)?(?:www\\.)?(?:m\\.|music\\.)?youtube\\.com/" +
            "(?:watch\\?(?:[^#&\\s]*&)*v=|shorts/|live/|embed/|v/)" +
            "($ID)(?=$|[/?#&])",
        RegexOption.IGNORE_CASE
    )

    private val SHORT_LINK = Regex(
        "^(?:https?://|//)?(?:www\\.)?youtu\\.be/($ID)(?=$|[/?#&])",
        RegexOption.IGNORE_CASE
    )

    private val NOCOOKIE_LINK = Regex(
        "^(?:https?://|//)?(?:www\\.)?youtube-nocookie\\.com/embed/" +
            "($ID)(?=$|[/?#&])",
        RegexOption.IGNORE_CASE
    )

    // Link colado depois de pontuação, sem espaço: "esse,https://...",
    // "(https://...)", "[texto](https://...)", "esse;youtu.be/...".
    // Insere um espaço antes do link para ele virar um token próprio.
    private val GLUED_LINK = Regex(
        "(?<=[,;()\\[\\]{}<>\"'“”‘’])" +
            "((?:https?://|www\\.|music\\.youtube\\.com|m\\.youtube\\.com|" +
            "youtube\\.com|youtube-nocookie\\.com|youtu\\.be))",
        RegexOption.IGNORE_CASE
    )

    // Link colado depois de ":" ou "=": "olha:https://...", "link=https://...".
    private val GLUED_SCHEME = Regex("(?<=[:=])(https?://)", RegexOption.IGNORE_CASE)

    fun extract(text: String): Result {
        if (text.isBlank()) return Result(emptyList(), 0, emptyList())
        val videoIds = ArrayList<String>()
        val seen = HashSet<String>()
        var duplicatesRemoved = 0
        val ignored = LinkedHashSet<String>()

        fun addId(id: String) {
            if (seen.add(id)) videoIds.add(id) else duplicatesRemoved++
        }

        for (line in text.lines()) {
            // ID puro só vale em linha própria (senão qualquer palavra de
            // 11 letras no meio de uma frase viraria um "vídeo").
            val alone = cleanToken(line.trim())
            if (PURE_ID.matches(alone)) {
                addId(alone)
                continue
            }
            val prepared = GLUED_SCHEME.replace(
                GLUED_LINK.replace(line.replace('|', ' '), " $1"),
                " $1"
            )
            for (rawToken in prepared.split(Regex("\\s+"))) {
                if (rawToken.isEmpty()) continue
                val token = cleanToken(rawToken)
                if (token.isEmpty()) continue
                val id = videoIdOfToken(token)
                when {
                    id != null -> addId(id)
                    looksLikeLink(token) -> ignored.add(token)
                    // Palavra comum de prosa: nem vídeo, nem ignorada.
                }
            }
        }
        return Result(videoIds, duplicatesRemoved, ignored.toList())
    }

    /** Id do token se ele for um link de vídeo do YouTube; senão null. */
    private fun videoIdOfToken(token: String): String? =
        YOUTUBE_LINK.find(token)?.groupValues?.get(1)
            ?: SHORT_LINK.find(token)?.groupValues?.get(1)
            ?: NOCOOKIE_LINK.find(token)?.groupValues?.get(1)

    /** Parece link (mas não era vídeo válido)? Prosa comum não parece. */
    private fun looksLikeLink(token: String): Boolean {
        val lower = token.lowercase()
        return "://" in token ||
            token.startsWith("//") ||
            "youtube." in lower ||
            "youtu.be" in lower ||
            "www." in lower
    }

    /**
     * Tira pontuação colada nas pontas do token — "(link).", "link,",
     * "<link>;", "\"link\"" — sem tocar no id (que só tem letras,
     * números, "-" e "_", nenhum deles removido aqui).
     */
    private fun cleanToken(raw: String): String =
        raw.trim()
            .trimStart('"', '\'', '“', '”', '‘', '’', '«', '(', '[', '{', '<')
            .trimEnd(
                '.', ',', ';', ':', '!', '?', ')', ']', '}', '>',
                '"', '\'', '”', '’', '»'
            )
}

// ------------------------------------------------------------------ 27) faxina da biblioteca

/**
 * Faxina da biblioteca: aponta músicas com problema de metadado/título
 * para o usuário corrigir. Quem calcula quais músicas estão sem capa é a
 * UI (que já carrega as capas); aqui só entra o conjunto de ids sem capa.
 * Puro/testável.
 */
object LibraryCleanup {

    enum class Issue(val label: String) {
        NO_COVER("Sem capa"),
        GENERIC_METADATA("Artista ou álbum genérico"),
        MESSY_TITLE("Título bagunçado"),
        TOO_SHORT("Muito curta (menos de 30 segundos)")
    }

    /** Um grupo da faxina: o problema e as músicas com ele. */
    data class Group(val issue: Issue, val songs: List<Song>)

    /** Duração mínima para não ser "muito curta": 30 segundos. */
    const val MIN_DURATION_MS = 30_000L

    /**
     * Varre a biblioteca e agrupa por problema, na ordem do enum,
     * só com os grupos que têm alguma música. Uma música pode aparecer
     * em mais de um grupo. Dentro do grupo, mantém a ordem da lista
     * recebida. Puro/testável.
     */
    fun scan(songs: List<Song>, noCoverIds: Set<Long>): Map<Issue, List<Song>> {
        val result = LinkedHashMap<Issue, List<Song>>()
        for (issue in Issue.values()) {
            val matching = songs.filter { song ->
                when (issue) {
                    Issue.NO_COVER -> song.id in noCoverIds
                    Issue.GENERIC_METADATA ->
                        isGenericMetadata(song.artist) ||
                            isGenericMetadata(song.album)
                    Issue.MESSY_TITLE -> isMessyTitle(song.title)
                    Issue.TOO_SHORT ->
                        song.duration in 1 until MIN_DURATION_MS
                }
            }
            if (matching.isNotEmpty()) result[issue] = matching
        }
        return result
    }

    /** O mesmo que [scan], como lista de grupos ordenada (para a UI). */
    fun groups(songs: List<Song>, noCoverIds: Set<Long>): List<Group> =
        scan(songs, noCoverIds).map { (issue, songsOfIssue) ->
            Group(issue, songsOfIssue)
        }

    // Valores genéricos já normalizados (minúsculas, sem acento).
    private val GENERIC_VALUES = setOf(
        "", "-", "—", "null", "n/a",
        "inicio", "home", "youtube", "youtube music",
        "<unknown>", "unknown", "unknown artist", "unknown album",
        "desconhecido", "desconhecida",
        "artista desconhecido", "artista desconhecida",
        "album desconhecido",
        "sem artista", "sem album"
    )

    /**
     * Artista/álbum genérico: vazio, "Início"/"Home"/"YouTube" (nome de
     * página que vazou para o metadado), "<unknown>"/"unknown" e
     * "Artista/Álbum desconhecido". Compara o valor inteiro, sem
     * diferenciar caixa nem acento — "The Unknowns" não é genérico.
     * Puro/testável.
     */
    fun isGenericMetadata(value: String): Boolean =
        normalize(value) in GENERIC_VALUES

    // Sufixo de cópia no fim: "(1)", "[2]", "- cópia", "- cópia (1)",
    // "- copy". Número de 1-2 dígitos para não pegar ano: "(2024)" fica.
    private val COPY_SUFFIX = Regex(
        "(?i)(?:\\s*[\\(\\[]\\s*\\d{1,2}\\s*[\\)\\]]" +
            "|\\s*[-–—]\\s*(?:c[óo]pia|copy)(?:\\s*[\\(\\[]\\s*\\d{1,2}\\s*[\\)\\]])?)" +
            "\\s*$"
    )

    /**
     * Título bagunçado: caixa alta total (pelo menos 4 letras, nenhuma
     * minúscula), espaços duplos ou nas pontas, ou sufixo de cópia
     * "(1)"/"[2]"/"- cópia". Puro/testável.
     */
    fun isMessyTitle(title: String): Boolean {
        if (title.isEmpty()) return false
        if (title != title.trim()) return true
        if (Regex("\\s{2,}").containsMatchIn(title)) return true
        if (COPY_SUFFIX.containsMatchIn(title)) return true
        return isAllCaps(title)
    }

    // Palavras pequenas do português que ficam minúsculas no meio do título.
    private val SMALL_WORDS = setOf(
        "de", "da", "do", "das", "dos", "e", "em",
        "a", "o", "as", "os", "um", "uma"
    )

    /**
     * Correção proposta para o título: colapsa os espaços, tira o sufixo
     * de cópia e, se estiver em caixa alta total, converte para
     * Capitalizado por palavra, com as palavras pequenas minúsculas no
     * meio ("AMOR DE MÃE" -> "Amor de Mãe"). Números e parênteses ficam
     * como estão ("(AO VIVO) PARTE 2" -> "(Ao Vivo) Parte 2"). Título já
     * limpo volta igual (só com os espaços arrumados). Puro/testável.
     */
    fun fixedTitle(raw: String): String {
        var title = raw.replace(Regex("\\s+"), " ").trim()
        // Tira sufixos de cópia repetidos: "Música (1) (2)", "Música - cópia (1)".
        while (true) {
            val match = COPY_SUFFIX.find(title) ?: break
            val without = title.substring(0, match.range.first).trim()
            if (without.isEmpty()) break // título era só o sufixo: mantém
            title = without
        }
        if (!isAllCaps(title)) return title
        // Capitaliza cada sequência de letras; o resto (números,
        // parênteses, hífens, apóstrofos) fica intacto.
        val letterRuns = Regex("\\p{L}+")
        val totalRuns = letterRuns.findAll(title).count()
        var runIndex = 0
        return letterRuns.replace(title) { match ->
            val word = match.value.lowercase()
            val inMiddle = runIndex in 1 until totalRuns - 1
            runIndex++
            if (inMiddle && word in SMALL_WORDS) {
                word
            } else {
                word.replaceFirstChar { it.uppercaseChar() }
            }
        }
    }

    /** Caixa alta total: pelo menos 4 letras e nenhuma minúscula. */
    private fun isAllCaps(title: String): Boolean {
        var letters = 0
        for (ch in title) {
            if (ch.isLowerCase()) return false
            if (ch.isLetter()) letters++
        }
        return letters >= 4
    }

    /** Minúsculas, sem acento, espaços colapsados. */
    private fun normalize(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .trim()
}

// ------------------------------------------------------------------ 31) backup automático

/**
 * Política do backup automático: semanal, no máximo 2 arquivos na pasta
 * escolhida (o atual e o anterior, com nomes fixos para a rotação ser
 * simples: o atual vira anterior e o novo entra como atual). Puro/testável.
 * A escrita via SAF fica na MainActivity; aqui só nomes e prazos.
 */
object AutoBackupPolicy {

    /** Arquivo do backup mais recente (2.0.0: Cloud Player). */
    const val CURRENT_FILE_NAME = "guren-player-backup.json"

    /** Arquivo do backup anterior (rede de segurança se o atual estragar). */
    const val PREVIOUS_FILE_NAME = "guren-player-backup-anterior.json"

    /** Nomes da época Multi Play (2.0.0–2.15.2): restauram e rotacionam. */
    const val MULTI_CURRENT_FILE_NAME = "multi-play-backup.json"
    const val MULTI_PREVIOUS_FILE_NAME = "multi-play-backup-anterior.json"

    /** Nomes da época Sol Player: ainda restauram e são limpos na rotação. */
    const val LEGACY_CURRENT_FILE_NAME = "sol-player-backup.json"
    const val LEGACY_PREVIOUS_FILE_NAME = "sol-player-backup-anterior.json"

    /** Nunca mais que isso na pasta: atual + anterior. */
    const val MAX_FILES = 2

    /** Os dois nomes da rotação, do mais recente para o anterior. */
    val FILE_NAMES: List<String> = listOf(CURRENT_FILE_NAME, PREVIOUS_FILE_NAME)

    /** Ordem de procura ao restaurar: novo primeiro, antigo como reserva. */
    val RESTORE_FILE_NAMES: List<String> = listOf(
        CURRENT_FILE_NAME, PREVIOUS_FILE_NAME,
        MULTI_CURRENT_FILE_NAME, MULTI_PREVIOUS_FILE_NAME,
        LEGACY_CURRENT_FILE_NAME, LEGACY_PREVIOUS_FILE_NAME
    )

    /** Ordem de procura do "atual" na rotação: Guren, Multi, Sol. */
    val CURRENT_CANDIDATES: List<String> = listOf(
        CURRENT_FILE_NAME, MULTI_CURRENT_FILE_NAME, LEGACY_CURRENT_FILE_NAME
    )

    /** Intervalo entre backups automáticos: 7 dias. */
    const val INTERVAL_MS = 7L * 24 * 60 * 60 * 1000

    /** Aviso de falha no máximo 1 vez por dia (não encher o usuário). */
    const val FAILURE_WARN_INTERVAL_MS = 24L * 60 * 60 * 1000

    /**
     * Está na hora do backup automático? Só com ele ligado; quem nunca
     * fez (lastBackupAtMs <= 0) está devido; depois, a cada 7 dias.
     * Relógio andando para trás não dispara backup. Puro/testável.
     */
    fun isDue(enabled: Boolean, lastBackupAtMs: Long, nowMs: Long): Boolean {
        if (!enabled) return false
        if (lastBackupAtMs <= 0L) return true
        return nowMs - lastBackupAtMs >= INTERVAL_MS
    }

    /**
     * Pode avisar que o backup automático falhou? No máximo 1 vez por
     * dia; quem nunca foi avisado pode ser avisado. Puro/testável.
     */
    fun shouldWarnFailure(lastWarnedAtMs: Long, nowMs: Long): Boolean {
        if (lastWarnedAtMs <= 0L) return true
        return nowMs - lastWarnedAtMs >= FAILURE_WARN_INTERVAL_MS
    }

    /**
     * Este nome é um arquivo de backup nosso, novo ou antigo?
     * (para limpar a pasta sem deixar os da época Sol Player) Puro.
     */
    fun isBackupFileName(name: String): Boolean =
        name.trim() in RESTORE_FILE_NAMES
}

/**
 * Estado do backup automático em SharedPreferences próprias: ligado ou
 * não, pasta escolhida (URI da árvore SAF, como texto), quando foi o
 * último backup e quando o usuário foi avisado de uma falha pela última
 * vez. Só guarda estado — quem escreve o arquivo é a MainActivity.
 */
class AutoBackupStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Backup automático ligado? (desligado por padrão) */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    /** URI (texto) da pasta escolhida via SAF, ou null se nenhuma. */
    var treeUri: String?
        get() = prefs.getString(KEY_TREE_URI, null)?.ifBlank { null }
        set(value) {
            val editor = prefs.edit()
            if (value.isNullOrBlank()) {
                editor.remove(KEY_TREE_URI)
            } else {
                editor.putString(KEY_TREE_URI, value.trim())
            }
            editor.apply()
        }

    /** Quando o último backup automático deu certo (epoch ms, 0 = nunca). */
    var lastBackupAtMs: Long
        get() = prefs.getLong(KEY_LAST_BACKUP_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_BACKUP_AT, value).apply()
        }

    /** Quando o usuário foi avisado de falha pela última vez (0 = nunca). */
    var lastFailureWarnedAtMs: Long
        get() = prefs.getLong(KEY_LAST_FAILURE_WARNED_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_FAILURE_WARNED_AT, value).apply()
        }

    /** Backup automático devido agora? (política + estado guardado) */
    fun isDue(nowMs: Long = System.currentTimeMillis()): Boolean =
        AutoBackupPolicy.isDue(enabled, lastBackupAtMs, nowMs)

    /** Pode avisar de falha agora? (no máximo 1 vez por dia) */
    fun shouldWarnFailure(nowMs: Long = System.currentTimeMillis()): Boolean =
        AutoBackupPolicy.shouldWarnFailure(lastFailureWarnedAtMs, nowMs)

    /** Registra um backup automático que deu certo. */
    fun markBackupDone(nowMs: Long = System.currentTimeMillis()) {
        lastBackupAtMs = nowMs
    }

    /** Registra que o usuário acabou de ser avisado da falha. */
    fun markFailureWarned(nowMs: Long = System.currentTimeMillis()) {
        lastFailureWarnedAtMs = nowMs
    }

    companion object {
        private const val PREFS = "sol_player_auto_backup"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_TREE_URI = "tree_uri"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at_ms"
        private const val KEY_LAST_FAILURE_WARNED_AT = "last_failure_warned_at_ms"
    }
}

/** Configurações atuais do app, prontas para entrar no backup. */
fun currentSettings(context: Context): Backup.Settings {
    val a = AppearanceStore.load(context)
    return Backup.Settings(
        themeId = SolSettings.themeId(context),
        backgroundId = SolSettings.backgroundId(context),
        crossfadeSeconds = SolSettings.crossfadeSeconds(context),
        normalizeVolume = SolSettings.normalizeVolume(context),
        skipSilence = SolSettings.skipSilence(context),
        wifiOnly = SolSettings.wifiOnly(context),
        accentCustom = a.accentCustom,
        colorMode = a.colorMode,
        cardStyle = a.cardStyle,
        coverShape = a.coverShape,
        coverFill = a.coverFill,
        density = a.density,
        fontSize = a.fontSize,
        playerStyle = a.playerStyle,
        libraryLayout = a.libraryLayout,
        animations = a.animations,
        outlines = a.outlines,
        wallpaperId = a.wallpaperId,
        wallpaperOpacity = a.wallpaperOpacity,
        wallpaperSpotlight = a.wallpaperSpotlight,
        beatVisualizer = a.beatVisualizer,
        beatStyle = a.beatStyle,
        audioQuality = SolSettings.audioQuality(context),
        videoQuality = SolSettings.videoQuality(context),
        lyricsAutoSearch = SolSettings.lyricsAutoSearch(context),
        downloadTheme = a.downloadTheme,
        downloadAppearance = a.effectiveDownload()
    )
}

/**
 * Aplica as configurações vindas de um backup, pela API pública do
 * SolSettings (tema e fundo já são reaplicados na hora pelos setters;
 * valores desconhecidos caem nos padrões do próprio SolSettings).
 */
fun applySettings(context: Context, settings: Backup.Settings) {
    SolSettings.setThemeId(context, settings.themeId)
    SolSettings.setBackgroundId(context, settings.backgroundId)
    SolSettings.setCrossfadeSeconds(context, settings.crossfadeSeconds)
    SolSettings.setNormalizeVolume(context, settings.normalizeVolume)
    SolSettings.setSkipSilence(context, settings.skipSilence)
    SolSettings.setWifiOnly(context, settings.wifiOnly)
    // 1.11.0: só aplica se o backup trouxer os campos (sentinelas
    // de backup antigo não resetam qualidade/letra atuais).
    if (settings.audioQuality.isNotBlank()) {
        SolSettings.setAudioQuality(context, settings.audioQuality)
    }
    if (settings.videoQuality > 0) {
        SolSettings.setVideoQuality(context, settings.videoQuality)
    }
    settings.lyricsAutoSearch?.let {
        SolSettings.setLyricsAutoSearch(context, it)
    }
    AppearanceStore.save(
        context,
        Appearance(
            // Backup antigo sem color_mode não reseta a cor atual.
            colorMode = settings.colorMode.ifBlank {
                AppearanceStore.load(context).colorMode
            },
            accentCustom = settings.accentCustom,
            cardStyle = settings.cardStyle,
            coverShape = settings.coverShape,
            coverFill = settings.coverFill,
            density = settings.density,
            fontSize = settings.fontSize,
            playerStyle = settings.playerStyle,
            libraryLayout = settings.libraryLayout,
            animations = settings.animations,
            outlines = settings.outlines
                ?: AppearanceStore.load(context).outlines,
            // Backup antigo sem os campos não reseta foto/batida.
            wallpaperId = settings.wallpaperId
                ?: AppearanceStore.load(context).wallpaperId,
            wallpaperOpacity = settings.wallpaperOpacity
                ?: AppearanceStore.load(context).wallpaperOpacity,
            wallpaperSpotlight = settings.wallpaperSpotlight
                ?: AppearanceStore.load(context).wallpaperSpotlight,
            beatVisualizer = settings.beatVisualizer
                ?: AppearanceStore.load(context).beatVisualizer,
            beatStyle = settings.beatStyle
                ?: AppearanceStore.load(context).beatStyle,
            // Backup antigo sem os campos não reseta o visual atual;
            // backup só com o tema (1.15.x) converte o atalho.
            downloadTheme = settings.downloadTheme.ifBlank {
                AppearanceStore.load(context).downloadTheme
            },
            download = settings.downloadAppearance
                ?: if (settings.downloadTheme.isNotBlank()) {
                    DownloadAppearance.presetFor(settings.downloadTheme)
                } else {
                    AppearanceStore.load(context).effectiveDownload()
                }
        )
    )
}
