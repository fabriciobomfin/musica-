package com.sol.player

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/**
 * 1.12.0: busca no YouTube com preferência por músicas.
 *
 * Lógica pura (sem Android, testável na JVM): pontuação musical,
 * ordenação estável, dedupe entre as fontes (YouTube Music
 * "Músicas" + vídeos do YouTube), junção de páginas sem reordenar o
 * que já está na tela e histórico de buscas recentes.
 *
 * A busca em si fica em [NewPipeSupport.searchYouTube]; aqui só entra
 * o resultado já mapeado ([YtSearchHit]).
 */

/** Um resultado da busca no YouTube, já mapeado do extractor. */
data class YtSearchHit(
    val videoId: String,
    val title: String,
    /** ID do canal dono quando a URL expõe (UC...); pode vir vazio. */
    val channelId: String = "",
    val channelName: String = "",
    val durationSeconds: Long = -1L,
    val viewCount: Long = -1L,
    val publishedAt: Long = 0L,
    val isShort: Boolean = false,
    /** Veio do filtro "Músicas" do YouTube Music. */
    val fromMusicSongs: Boolean = false,
    val uploaderVerified: Boolean = false,
    /** "há 2 anos" como veio da busca (quando não há epoch). */
    val publishedText: String = ""
) {
    fun toChannelVideo(): ChannelVideo = ChannelVideo(
        channel = ChannelInfo(
            id = channelId,
            name = channelName.ifBlank { "YouTube" }
        ),
        video = VideoItem(
            videoId = videoId,
            title = title,
            meta = ytSearchMeta(this),
            durationText = if (durationSeconds > 0) {
                formatDuration(durationSeconds)
            } else {
                ""
            },
            isShort = isShort,
            publishedAt = publishedAt
        )
    )
}

/** "1,2 mi visualizações • há 2 anos" (sem o canal: ele tem linha própria). */
fun ytSearchMeta(hit: YtSearchHit): String {
    val parts = ArrayList<String>()
    if (hit.viewCount >= 0) parts.add(formatViews(hit.viewCount))
    val relative = relativeTime(hit.publishedAt)
    if (relative.isNotBlank()) parts.add(relative)
    else if (hit.publishedText.isNotBlank()) parts.add(hit.publishedText)
    return parts.joinToString(" • ")
}

/** Minúsculas sem acento, para casar palavras-chave. Puro. */
fun normalizeForSearch(text: String): String {
    val decomposed = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
    return decomposed.replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
}

private val MUSIC_TITLE_HINTS = listOf(
    "official audio" to 45,
    "audio oficial" to 45,
    "official music video" to 40,
    "clipe oficial" to 40,
    "music video" to 30,
    "lyric video" to 25,
    "official video" to 20,
    "audio" to 15,
    "letra" to 12,
    "lyrics" to 12,
    "remix" to 10,
    "cover" to 6,
    "ao vivo" to 6,
    "live" to 4,
    "feat" to 6,
    "ft." to 6
)

private val NON_MUSIC_TITLE_HINTS = listOf(
    "podcast" to 35,
    "entrevista" to 30,
    "react" to 30,
    "gameplay" to 30,
    "tutorial" to 25,
    "como fazer" to 25,
    "review" to 20,
    "analise" to 20,
    "noticias" to 20,
    "trailer" to 15,
    "teaser" to 12,
    "bastidores" to 15,
    "making of" to 15,
    "compilado" to 10,
    "compilation" to 10,
    "1 hora" to 12,
    "1 hour" to 12,
    "loop" to 8
)

/**
 * Pontuação de "isto parece música". Maior = mais musical.
 * A fonte "Músicas" do YouTube Music pesa mais que qualquer
 * palavra-chave; o resto só desempata a busca de vídeos sem
 * esconder nada. Puro/testável.
 */
fun musicScore(hit: YtSearchHit): Int {
    var score = 0
    if (hit.fromMusicSongs) score += 120
    val title = normalizeForSearch(hit.title)
    val channel = normalizeForSearch(hit.channelName)
    for ((hint, points) in MUSIC_TITLE_HINTS) {
        if (title.contains(hint)) score += points
    }
    for ((hint, points) in NON_MUSIC_TITLE_HINTS) {
        if (title.contains(hint)) score -= points
    }
    // Canais automáticos de música do YouTube e VEVO são sinal forte.
    if (channel.endsWith("- topic") || channel.endsWith(" topic")) score += 35
    if (channel.contains("vevo")) score += 30
    if (channel.contains("music") || channel.contains("musica")) score += 8
    if (hit.uploaderVerified) score += 5
    // Duração típica de música.
    val d = hit.durationSeconds
    when {
        d in 60..600 -> score += 15
        d in 30..59 || d in 601..900 -> score += 5
        d > 1800 -> score -= 20
        d in 1..29 -> score -= 15
    }
    if (hit.isShort) score -= 30
    return score
}

/**
 * Deduplica por vídeo (fica a cópia mais musical; empate, a primeira)
 * e ordena por pontuação musical, estável na ordem original.
 * Puro/testável.
 */
fun rankYtHits(hits: List<YtSearchHit>): List<YtSearchHit> {
    val best = LinkedHashMap<String, Pair<Int, YtSearchHit>>()
    hits.forEachIndexed { index, hit ->
        if (hit.videoId.isBlank() || hit.title.isBlank()) return@forEachIndexed
        val current = best[hit.videoId]
        if (current == null ||
            musicScore(hit) > musicScore(current.second)
        ) {
            best[hit.videoId] = index to hit
        }
    }
    return best.values
        .sortedWith(
            compareByDescending<Pair<Int, YtSearchHit>> { musicScore(it.second) }
                .thenBy { it.first }
        )
        .map { it.second }
}

/**
 * Página nova entra no fim, ordenada entre si, sem reordenar o que
 * já está na tela (a rolagem não pula) e sem repetir vídeo. Puro.
 */
fun appendYtPage(
    existing: List<YtSearchHit>,
    newPage: List<YtSearchHit>
): List<YtSearchHit> {
    val seen = existing.mapTo(HashSet()) { it.videoId }
    val fresh = newPage.filter { it.videoId !in seen }
    return existing + rankYtHits(fresh)
}

/**
 * Histórico de buscas: termo novo no topo, sem duplicar (caixa e
 * espaços ignorados), teto de [max]. Puro/testável.
 */
fun addRecentSearch(
    history: List<String>,
    term: String,
    max: Int = 8
): List<String> {
    val clean = term.replace(Regex("\\s+"), " ").trim()
    if (clean.isBlank()) return history
    val rest = history.filter {
        !it.equals(clean, ignoreCase = true)
    }
    return (listOf(clean) + rest).take(max.coerceAtLeast(1))
}

/**
 * 1.13.1: o histórico só grava quando ele aperta procurar (ou toca
 * num chip). Digitar/buscar ao vivo (debounce) NÃO grava termo
 * parcial. Puro/testável.
 */
fun recentSearchAfter(
    history: List<String>,
    term: String,
    record: Boolean,
    max: Int = 8
): List<String> = if (record) addRecentSearch(history, term, max) else history

/** 1.13.1: excluir um termo do histórico (segurar o chip). Puro. */
fun removeRecentSearch(history: List<String>, term: String): List<String> =
    history.filter { !it.equals(term.trim(), ignoreCase = true) }

/**
 * 1.13.1: termos separados por modo na tela Baixar — o filtro dos
 * canais e a busca do YouTube não vazam um para o outro ao trocar
 * de modo; cada um volta como estava. Puro/testável.
 */
data class DownloadModeTerms(
    val channelTerm: String = "",
    val youtubeTerm: String = ""
) {
    fun termFor(youtubeMode: Boolean): String =
        if (youtubeMode) youtubeTerm else channelTerm

    fun withTerm(youtubeMode: Boolean, term: String): DownloadModeTerms =
        if (youtubeMode) copy(youtubeTerm = term)
        else copy(channelTerm = term)
}

// -------------------------------------------------- 1.12.1 parsers próprios
//
// A busca da 1.12.0 dependia só do NewPipeExtractor e falhou no
// aparelho (as duas fontes). O extractor busca bem com transporte
// limpo (conferido na JVM via curl: music_songs e videos, 20 itens
// cada), mas no aparelho ele precisa montar visitorData raspando
// sw.js/página de resultados — caminho frágil (consent/bot). Os
// parsers abaixo leem a resposta Innertube direto, pelo mesmo
// cliente WEB/WEB_REMIX e sessão que já listam os canais no
// aparelho dele. Tudo puro/testável com fixture.

/** Página parseada de uma fonte de busca (hits + continuação). */
data class YtSearchPage(
    val hits: List<YtSearchHit>,
    val continuation: String? = null
)

private fun walkJson(node: Any?, budget: IntArray, visit: (JSONObject) -> Unit) {
    if (budget[0] <= 0) return
    when (node) {
        is JSONObject -> {
            budget[0]--
            visit(node)
            val keys = node.keys()
            while (keys.hasNext()) walkJson(node.opt(keys.next()), budget, visit)
        }
        is JSONArray -> for (i in 0 until node.length()) {
            walkJson(node.opt(i), budget, visit)
        }
    }
}

private fun jsonText(obj: JSONObject?): String {
    if (obj == null) return ""
    val simple = obj.optString("simpleText")
    if (simple.isNotBlank()) return simple
    val content = obj.optString("content")
    if (content.isNotBlank()) return content
    val runs = obj.optJSONArray("runs") ?: return ""
    val sb = StringBuilder()
    for (i in 0 until runs.length()) {
        sb.append(runs.optJSONObject(i)?.optString("text") ?: "")
    }
    return sb.toString()
}

/** Primeiro browseId UC... dentro de um objeto de byline. */
private fun browseIdOf(obj: JSONObject?): String {
    if (obj == null) return ""
    var found = ""
    walkJson(obj, intArrayOf(2_000)) { node ->
        if (found.isEmpty()) {
            val id = node.optJSONObject("browseEndpoint")
                ?.optString("browseId").orEmpty()
            if (id.startsWith("UC") && id.length >= 20) found = id
        }
    }
    return found
}

private fun isVerifiedBadges(badges: JSONArray?): Boolean {
    if (badges == null) return false
    for (i in 0 until badges.length()) {
        val renderer = badges.optJSONObject(i)
            ?.optJSONObject("metadataBadgeRenderer") ?: continue
        val style = renderer.optString("style")
        val icon = renderer.optJSONObject("icon")?.optString("iconType")
            .orEmpty()
        if (style.contains("VERIFIED") || icon.contains("CHECK")) return true
    }
    return false
}

/** Token de continuação (WEB: continuationItemRenderer). */
fun ytWebContinuation(json: JSONObject): String? {
    var token: String? = null
    walkJson(json, intArrayOf(200_000)) { node ->
        if (token == null) {
            val t = node.optJSONObject("continuationItemRenderer")
                ?.optJSONObject("continuationEndpoint")
                ?.optJSONObject("continuationCommand")
                ?.optString("token").orEmpty()
            if (t.isNotBlank()) token = t
        }
    }
    return token
}

/** Token de continuação (Music: nextContinuationData). */
fun ytMusicContinuation(json: JSONObject): String? {
    var token: String? = null
    walkJson(json, intArrayOf(200_000)) { node ->
        if (token == null) {
            val t = node.optJSONObject("nextContinuationData")
                ?.optString("continuation").orEmpty()
            if (t.isNotBlank()) token = t
        }
    }
    return token
}

private fun hitFromVideoRenderer(r: JSONObject): YtSearchHit? {
    val id = r.optString("videoId")
    if (id.length != 11) return null
    val title = jsonText(r.optJSONObject("title")).trim()
    if (title.isBlank()) return null
    val owner = r.optJSONObject("ownerText")
        ?: r.optJSONObject("longBylineText")
        ?: r.optJSONObject("shortBylineText")
    val durationText = jsonText(r.optJSONObject("lengthText"))
    val duration = parseDurationTextToSeconds(durationText)
    val badges = r.optJSONArray("badges")
    var shortBadge = false
    if (badges != null) {
        for (i in 0 until badges.length()) {
            val label = badges.optJSONObject(i)
                ?.optJSONObject("metadataBadgeRenderer")
                ?.optString("label").orEmpty()
            if (label.equals("Shorts", ignoreCase = true)) shortBadge = true
        }
    }
    return YtSearchHit(
        videoId = id,
        title = title,
        channelId = browseIdOf(owner),
        channelName = jsonText(owner).trim(),
        durationSeconds = if (duration > 0) duration else -1L,
        viewCount = DownloadListOps.parseViews(
            jsonText(r.optJSONObject("viewCountText"))
        ),
        isShort = shortBadge || duration in 1..60,
        uploaderVerified = isVerifiedBadges(r.optJSONArray("ownerBadges")),
        publishedText = jsonText(r.optJSONObject("publishedTimeText")).trim()
    )
}

private fun hitFromLockup(lockup: JSONObject): YtSearchHit? {
    val id = lockup.optString("contentId")
    if (id.length != 11) return null
    val meta = lockup.optJSONObject("metadata")
        ?.optJSONObject("lockupMetadataViewModel") ?: return null
    val title = meta.optJSONObject("title")?.optString("content")
        ?.trim().orEmpty()
    if (title.isBlank()) return null
    val parts = ArrayList<String>()
    val rows = meta.optJSONObject("metadata")
        ?.optJSONObject("contentMetadataViewModel")
        ?.optJSONArray("metadataRows")
    if (rows != null) {
        for (i in 0 until rows.length()) {
            val mp = rows.optJSONObject(i)?.optJSONArray("metadataParts")
                ?: continue
            for (j in 0 until mp.length()) {
                val text = mp.optJSONObject(j)
                    ?.optJSONObject("text")?.optString("content")
                if (!text.isNullOrBlank()) parts.add(text.trim())
            }
        }
    }
    var durationText = ""
    walkJson(lockup, intArrayOf(5_000)) { node ->
        val badge = node.optJSONObject("thumbnailBadgeViewModel")
        if (badge != null && durationText.isEmpty()) {
            val text = badge.optString("text")
            if (Regex("""^\d{1,2}:\d{2}(:\d{2})?$""").matches(text)) {
                durationText = text
            }
        }
    }
    val duration = parseDurationTextToSeconds(durationText)
    val viewsPart = parts.firstOrNull {
        it.contains("visualiza", ignoreCase = true) ||
            it.contains("views", ignoreCase = true)
    }
    val agePart = parts.firstOrNull {
        it.startsWith("há ") || it.startsWith("ha ")
    }
    val channelPart = parts.firstOrNull {
        it != viewsPart && it != agePart && !it.startsWith("@")
    }
    val contentType = lockup.optString("contentType")
    return YtSearchHit(
        videoId = id,
        title = title,
        channelId = browseIdOf(meta),
        channelName = channelPart.orEmpty(),
        durationSeconds = if (duration > 0) duration else -1L,
        viewCount = DownloadListOps.parseViews(viewsPart),
        isShort = contentType.contains("SHORT", ignoreCase = true) ||
            duration in 1..60,
        publishedText = agePart.orEmpty()
    )
}

private fun hitFromReel(r: JSONObject): YtSearchHit? {
    val id = r.optString("videoId")
    if (id.length != 11) return null
    val title = jsonText(r.optJSONObject("headline")).trim()
    if (title.isBlank()) return null
    return YtSearchHit(
        videoId = id,
        title = title,
        viewCount = DownloadListOps.parseViews(
            jsonText(r.optJSONObject("viewCountText"))
        ),
        isShort = true
    )
}

private fun hitFromShortsLockup(lockup: JSONObject): YtSearchHit? {
    var id = ""
    walkJson(lockup, intArrayOf(5_000)) { node ->
        if (id.isEmpty()) {
            val v = node.optJSONObject("reelWatchEndpoint")
                ?.optString("videoId").orEmpty()
            if (v.length == 11) id = v
        }
    }
    if (id.length != 11) return null
    val overlay = lockup.optJSONObject("overlayMetadata")
    val title = overlay?.optJSONObject("primaryText")
        ?.optString("content")?.trim().orEmpty()
    if (title.isBlank()) return null
    val views = overlay?.optJSONObject("secondaryText")
        ?.optString("content").orEmpty()
    return YtSearchHit(
        videoId = id,
        title = title,
        viewCount = DownloadListOps.parseViews(views),
        isShort = true
    )
}

/**
 * Resposta da busca WEB (youtubei/v1/search, cliente WEB) ou o
 * ytInitialData da página de resultados — mesmo formato. Puro.
 */
fun parseYtWebSearch(json: JSONObject): YtSearchPage {
    val hits = ArrayList<YtSearchHit>()
    val seen = HashSet<String>()
    fun add(hit: YtSearchHit?) {
        if (hit != null && seen.add(hit.videoId)) hits.add(hit)
    }
    walkJson(json, intArrayOf(200_000)) { node ->
        node.optJSONObject("videoRenderer")?.let { add(hitFromVideoRenderer(it)) }
        node.optJSONObject("lockupViewModel")?.let { add(hitFromLockup(it)) }
        node.optJSONObject("reelItemRenderer")?.let { add(hitFromReel(it)) }
        node.optJSONObject("shortsLockupViewModel")
            ?.let { add(hitFromShortsLockup(it)) }
    }
    return YtSearchPage(hits, ytWebContinuation(json))
}

private fun musicFlexText(item: JSONObject, index: Int): JSONObject? =
    item.optJSONArray("flexColumns")?.optJSONObject(index)
        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
        ?.optJSONObject("text")

private fun hitFromMusicItem(item: JSONObject): YtSearchHit? {
    var videoId = ""
    walkJson(item, intArrayOf(5_000)) { node ->
        if (videoId.isEmpty()) {
            val v = node.optJSONObject("watchEndpoint")
                ?.optString("videoId").orEmpty()
            if (v.length == 11) videoId = v
        }
    }
    if (videoId.length != 11) return null
    val title = jsonText(musicFlexText(item, 0)).trim()
    if (title.isBlank()) return null
    // Coluna 2: artista • álbum • duração (runs variam).
    var artist = ""
    var artistId = ""
    var duration = -1L
    val runs = musicFlexText(item, 1)?.optJSONArray("runs")
    if (runs != null) {
        for (i in 0 until runs.length()) {
            val run = runs.optJSONObject(i) ?: continue
            val text = run.optString("text").trim()
            if (text.isBlank() || text == "•") continue
            if (Regex("""^\d{1,2}:\d{2}(:\d{2})?$""").matches(text)) {
                duration = parseDurationTextToSeconds(text)
                continue
            }
            val browseId = run.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")?.optString("browseId")
                .orEmpty()
            if (artist.isBlank() && browseId.startsWith("UC")) {
                artist = text
                artistId = browseId
            } else if (artist.isBlank() && browseId.isBlank()) {
                artist = text
            }
        }
    }
    // Coluna 3 (quando há): "Tocou 1,2 mi vezes".
    val playsText = jsonText(musicFlexText(item, 2))
    val views = DownloadListOps.parseViews(
        playsText.replace("vezes", "visualizações")
            .replace("Tocou", "").trim()
    )
    var verified = false
    walkJson(item, intArrayOf(5_000)) { node ->
        val badge = node.optJSONObject("musicInlineBadgeRenderer")
        if (badge != null) {
            val icon = badge.optJSONObject("icon")
                ?.optString("iconType").orEmpty()
            if (icon.contains("CHECK") || icon.contains("OFFICIAL")) {
                verified = true
            }
        }
    }
    return YtSearchHit(
        videoId = videoId,
        title = title,
        channelId = artistId,
        channelName = artist,
        durationSeconds = duration,
        viewCount = views,
        fromMusicSongs = true,
        uploaderVerified = verified
    )
}

/**
 * Resposta da busca do YouTube Music (WEB_REMIX, filtro Músicas)
 * ou da continuação dela. Puro.
 */
fun parseYtMusicSearch(json: JSONObject): YtSearchPage {
    val hits = ArrayList<YtSearchHit>()
    val seen = HashSet<String>()
    walkJson(json, intArrayOf(200_000)) { node ->
        val item = node.optJSONObject("musicResponsiveListItemRenderer")
            ?: return@walkJson
        val hit = hitFromMusicItem(item)
        if (hit != null && seen.add(hit.videoId)) hits.add(hit)
    }
    return YtSearchPage(hits, ytMusicContinuation(json))
}

/**
 * Extrai o ytInitialData da página HTML de resultados (último
 * recurso). Lida com `var ytInitialData = {...};` e com o objeto
 * embutido em ytInitialData = JSON.parse('...') não — só o formato
 * direto, que é o atual. Puro/testável.
 */
fun extractYtInitialData(html: String): JSONObject? {
    val markers = listOf("var ytInitialData = ", "ytInitialData = ")
    for (marker in markers) {
        var from = 0
        while (true) {
            val at = html.indexOf(marker, from)
            if (at < 0) break
            val start = html.indexOf('{', at + marker.length)
            if (start < 0) break
            val end = matchingBrace(html, start)
            if (end > start) {
                try {
                    return JSONObject(html.substring(start, end + 1))
                } catch (t: Throwable) {
                    // tenta a próxima ocorrência
                }
            }
            from = at + marker.length
        }
    }
    return null
}

/** Fecha a chave respeitando strings/escapes do JSON. */
private fun matchingBrace(text: String, start: Int): Int {
    var depth = 0
    var inString = false
    var escaped = false
    for (i in start until text.length) {
        val c = text[i]
        if (inString) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
        } else {
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
    }
    return -1
}

// -------------------------------------------------- cascata + diagnóstico

enum class SearchFailureKind { NETWORK, BOT, UNEXPECTED }

data class SearchAttemptError(
    val source: String,
    val kind: SearchFailureKind,
    val detail: String
)

data class SearchCascadeResult<T>(
    val value: T?,
    val source: String?,
    val errors: List<SearchAttemptError>
)

/** Classifica a falha para a mensagem na tela. Puro/testável. */
fun classifySearchFailure(t: Throwable): SearchFailureKind {
    val name = t.javaClass.simpleName
    val message = (t.message ?: "").lowercase()
    val httpCode = (t as? DownloadException)?.httpCode ?: 0
    return when {
        name.contains("SignInConfirmNotBot") ||
            name.contains("ReCaptcha") ||
            httpCode == 429 ||
            message.contains("não é um bot") ||
            message.contains("nao e um bot") ||
            message.contains("bot check") ||
            message.contains("captcha") ||
            message.contains("consent") ||
            message.contains("verificação (bot") -> SearchFailureKind.BOT
        t is java.io.IOException ||
            message.contains("sem conexão") ||
            message.contains("sem conexao") ||
            message.contains("timeout") ||
            message.contains("timed out") ||
            message.contains("unable to resolve host") ||
            message.contains("failed to connect") ->
            SearchFailureKind.NETWORK
        else -> SearchFailureKind.UNEXPECTED
    }
}

/** Detalhe curto e seguro para o log (classe + mensagem + HTTP). */
fun searchFailureDetail(t: Throwable): String {
    val httpCode = (t as? DownloadException)?.httpCode ?: 0
    val message = (t.message ?: "").replace(Regex("\\s+"), " ")
        .trim().take(160)
    val base = t.javaClass.simpleName +
        if (message.isNotBlank()) ": $message" else ""
    return if (httpCode > 0 && !base.contains(httpCode.toString())) {
        "$base [HTTP $httpCode]"
    } else {
        base
    }
}

/**
 * Cascata de caminhos de busca: tenta cada fonte na ordem e para
 * na primeira que entregar algo não-vazio. Fonte que responde
 * vazia sem erro não derruba a cascata (pode ser termo sem
 * resultado naquela fonte); se todas responderem vazias sem erro,
 * o resultado é vazio de verdade, sem erro. Cada tentativa é
 * registrada via [log] com a causa real. Puro/testável.
 */
fun <T> runSearchCascade(
    attempts: List<Pair<String, () -> T>>,
    isEmpty: (T) -> Boolean,
    log: (String) -> Unit = {}
): SearchCascadeResult<T> {
    val errors = ArrayList<SearchAttemptError>()
    var emptyValue: T? = null
    var emptySource: String? = null
    for ((source, attempt) in attempts) {
        try {
            val value = attempt()
            if (!isEmpty(value)) {
                log("Busca [$source]: ok")
                return SearchCascadeResult(value, source, errors)
            }
            log("Busca [$source]: sem resultados")
            if (emptyValue == null) {
                emptyValue = value
                emptySource = source
            }
        } catch (t: Throwable) {
            if (t is InterruptedException) {
                Thread.currentThread().interrupt()
                throw t
            }
            val error = SearchAttemptError(
                source, classifySearchFailure(t), searchFailureDetail(t)
            )
            errors.add(error)
            log("Busca [$source]: falhou (${error.kind}) ${error.detail}")
        }
    }
    return SearchCascadeResult(emptyValue, emptySource, errors)
}

/** Mensagem final na tela, diferenciando rede/bot/inesperado. */
fun ytSearchErrorMessage(errors: List<SearchAttemptError>): String {
    if (errors.isEmpty()) {
        return "Não consegui buscar no YouTube agora. Tente de novo."
    }
    val kinds = errors.map { it.kind }.toSet()
    return when {
        kinds == setOf(SearchFailureKind.NETWORK) ->
            "Sem conexão com o YouTube. Confira sua internet " +
                "(Wi-Fi/dados) e tente de novo."
        SearchFailureKind.BOT in kinds &&
            SearchFailureKind.NETWORK !in kinds ->
            "O YouTube pediu verificação (bot check) nessa busca. " +
                "Tente de novo em alguns minutos ou troque de rede " +
                "(Wi-Fi/dados). O detalhe ficou em Último log, " +
                "na engrenagem."
        SearchFailureKind.NETWORK in kinds ->
            "Não consegui falar com o YouTube agora (rede). " +
                "Confira sua internet e tente de novo. " +
                "O detalhe ficou em Último log, na engrenagem."
        else ->
            "A busca no YouTube falhou de um jeito inesperado " +
                "(${errors.last().detail}). Tente de novo; " +
                "o detalhe ficou em Último log, na engrenagem."
    }
}

/**
 * 2.6.0: cache LRU com validade, lógica pura testável. Usado na
 * busca do YouTube: repetir o mesmo termo em poucos minutos não
 * refaz a cascata de rede. Limitado em entradas (sem crescer sem
 * fim) e expira sozinho.
 */
class TimedLruCache<K, V>(
    private val maxEntries: Int,
    private val ttlMillis: Long
) {
    private class Entry<V>(val value: V, val atMillis: Long)

    private val map = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)

    @Synchronized
    fun get(key: K, nowMillis: Long): V? {
        val entry = map[key] ?: return null
        if (nowMillis < entry.atMillis ||
            nowMillis - entry.atMillis >= ttlMillis
        ) {
            map.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V, nowMillis: Long) {
        map[key] = Entry(value, nowMillis)
        while (map.size > maxEntries) {
            val eldest = map.keys.firstOrNull() ?: break
            map.remove(eldest)
        }
    }

    @Synchronized
    fun size(): Int = map.size
}
