package com.sol.player

import android.content.Context
import com.sol.player.potoken.PoTokenProviderImpl
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo as ExtractorChannelInfo
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.extractor.downloader.Downloader as NpDownloader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.zip.GZIPInputStream

/**
 * Motor primário de extração: NewPipeExtractor v0.27.1 embutido (1.3.3).
 * Causa raiz do bot check da 1.3.2: na 0.26.5 o extractor tentava o
 * cliente ANDROID primeiro e lançava SignInConfirmNotBot antes de chegar
 * ao VISIONOS. Na 0.27.1 ANDROID/IOS foram removidos e os streams vêm só
 * do VISIONOS — o bump é a correção principal. O PoTokenProvider
 * (WebView/BotGuard, portado do NewPipe) é registrado como plano B
 * futuro/diagnóstico: na 0.27.1 setPoTokenProvider é NO-OP documentado
 * (só WEB, aguardando SABR), então nada depende dele.
 *
 * Licença: NewPipeExtractor e o código de PO token são GPL-3.0 (ver README).
 */
/** 1.11.0 (48): resultado de ler uma playlist pelo extractor. */
data class PlaylistFetchResult(
    val videos: List<VideoItem>,
    /** videoId -> channelId do dono, só quando o extractor expõe o ID. */
    val ownerIds: Map<String, String>,
    /** Privados/apagados/indisponíveis encontrados até o teto. */
    val unavailableCount: Int,
    /** Quantos existiam na playlist (antes do teto), quando sabido. */
    val totalFound: Int
)

/**
 * 1.12.0: estado opaco da paginação da busca no YouTube (handlers e
 * próximas páginas das duas fontes). Quem chama só guarda e devolve.
 */
class YtSearchSession internal constructor(
    internal val musicHandler: SearchQueryHandler? = null,
    internal val videosHandler: SearchQueryHandler? = null,
    internal var musicNextPage: Page? = null,
    internal var videosNextPage: Page? = null,
    /** 1.12.1: continuação da busca WEB própria. */
    internal var webContinuation: String? = null,
    /** 1.12.1: continuação da busca Music própria. */
    internal var musicContinuation: String? = null,
    /** Fonte que respondeu (para o log/status). */
    internal var source: String = ""
) {
    val hasMore: Boolean
        get() = musicNextPage != null || videosNextPage != null ||
            !webContinuation.isNullOrBlank() ||
            !musicContinuation.isNullOrBlank()
}

/** Resultado de uma página da busca no YouTube (já ordenado). */
data class YtSearchResult(
    val hits: List<YtSearchHit>,
    val session: YtSearchSession?
)

object NewPipeSupport {

    /** UA Firefox desktop: padrão do downloader do extractor (referência NewPipe). */
    const val FIREFOX_DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

    @Volatile
    private var initialized = false

    @Volatile
    private var poTokenRegistered = false

    /**
     * NewPipe.init uma única vez (lazy, thread-safe) + registro do
     * PoTokenProvider. [context] (applicationContext) é necessário para a
     * WebView do PO token; sem ele a extração segue sem PO token.
     */
    fun ensureInit(context: Context? = null) {
        if (context != null) {
            PoTokenProviderImpl.init(context)
            DownloadLog.init(context)
        }
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    NewPipe.init(
                        SolNewPipeDownloader(),
                        Localization("pt", "BR"),
                        ContentCountry("BR")
                    )
                    initialized = true
                }
            }
        }
        if (context != null && !poTokenRegistered) {
            synchronized(this) {
                if (!poTokenRegistered) {
                    YoutubeStreamExtractor.setPoTokenProvider(PoTokenProviderImpl)
                    poTokenRegistered = true
                }
            }
        }
    }

    /** Status do PO token para diagnóstico (ok/erro+classe; nunca o token). */
    fun poTokenStatus(): String = PoTokenProviderImpl.statusText()

    /**
     * Extrai o vídeo pelo NewPipeExtractor e mapeia para PlayerData.
     * Só aceita vídeo de canal adicionado (mesma regra do cliente próprio).
     */
    fun fetchPlayer(
        videoId: String,
        allowedChannelIds: Set<String>,
        context: Context? = null
    ): PlayerData {
        val data = fetchPlayerInfo(videoId, context)
        if (data.channelId !in allowedChannelIds) {
            throw ChannelNotAddedException(data.channelId, data.author, data.title)
        }
        return data
    }

    /** Extrai sem validar canal (descobrir o canal de um link colado). */
    fun fetchPlayerInfo(videoId: String, context: Context? = null): PlayerData {
        ensureInit(context)
        val info = try {
            StreamInfo.getInfo(
                ServiceList.YouTube,
                "https://www.youtube.com/watch?v=$videoId"
            )
        } catch (e: SignInConfirmNotBotException) {
            throw DownloadException(
                "O YouTube pediu login para confirmar que você não é um bot. " +
                    "(PO token: ${poTokenStatus()})"
            )
        } catch (e: ReCaptchaException) {
            throw DownloadException(
                "O YouTube pediu verificação (bot check) para esse vídeo. " +
                    "(PO token: ${poTokenStatus()})"
            )
        } catch (e: ExtractionException) {
            throw DownloadException(
                "O extrator não conseguiu ler esse vídeo" +
                    (e.message?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") +
                    " [${e.javaClass.simpleName}]."
            )
        } catch (e: IOException) {
            throw DownloadException(
                "Sem conexão com o YouTube. Confira sua internet e tente de novo. " +
                    "[${e.javaClass.simpleName}]"
            )
        } catch (e: DownloadException) {
            throw e
        } catch (t: Throwable) {
            // Error/linkage/etc. não pode escapar e travar a UI (1.3.2).
            if (t is InterruptedException) Thread.currentThread().interrupt()
            throw DownloadException(
                "O extrator falhou (${t.javaClass.simpleName}" +
                    (t.message?.takeIf { it.isNotBlank() }?.let { ": ${it.take(120)}" } ?: "") +
                    ")."
            )
        }
        val data = try {
            mapStreamInfo(info, videoId) { uploaderUrl ->
                YouTubeClient.resolveChannelIdFromPage(uploaderUrl)
            }
        } catch (e: DownloadException) {
            throw e
        } catch (t: Throwable) {
            throw DownloadException(
                "O extrator devolveu dados que não consegui ler (${t.javaClass.simpleName})."
            )
        }
        if (data.channelId.isBlank()) {
            throw DownloadException("O extrator não identificou o canal desse vídeo.")
        }
        if (data.formats.isEmpty() && data.hlsManifestUrl.isBlank()) {
            throw DownloadException("Nenhum formato de download disponível para esse vídeo agora.")
        }
        return data
    }

    /**
     * Canal pelo extractor (ChannelInfo.getInfo): caminho de fallback ao
     * adicionar canal. [url] pode ser /@handle, /channel/UC... etc.
     */
    fun fetchChannelInfo(url: String, context: Context? = null): ChannelInfo {
        ensureInit(context)
        val info = try {
            ExtractorChannelInfo.getInfo(ServiceList.YouTube, url)
        } catch (e: SignInConfirmNotBotException) {
            throw DownloadException("bot check ao ler o canal pelo extrator")
        } catch (e: ReCaptchaException) {
            throw DownloadException("bot check ao ler o canal pelo extrator")
        } catch (e: IOException) {
            throw DownloadException("Sem conexão ao ler o canal pelo extrator [${e.javaClass.simpleName}]")
        } catch (t: Throwable) {
            if (t is DownloadException) throw t
            throw DownloadException(
                "extrator falhou ao ler o canal (${t.javaClass.simpleName}" +
                    (t.message?.takeIf { it.isNotBlank() }?.let { ": ${it.take(120)}" } ?: "") + ")"
            )
        }
        val id = channelIdFromUploaderUrl(info.url)
            ?: Regex("""(UC[A-Za-z0-9_-]{20,})""").find(info.id ?: "")?.groupValues?.get(1)
            ?: channelIdFromUploaderUrl(info.originalUrl)
            ?: ""
        if (id.isBlank()) {
            throw DownloadException("extrator não identificou o ID do canal")
        }
        val handle = Regex("""youtube\.com/(@[A-Za-z0-9._-]+)""")
            .find(info.url ?: "")?.groupValues?.get(1)
            ?: Regex("""youtube\.com/(@[A-Za-z0-9._-]+)""")
                .find(info.originalUrl ?: "")?.groupValues?.get(1)
            ?: ""
        val avatar = info.avatars.orEmpty()
            .maxByOrNull { it.width }?.url ?: ""
        return ChannelInfo(
            id = id,
            name = info.name?.takeIf { !YouTubeClient.isGenericChannelName(it) } ?: "",
            handle = handle,
            avatarUrl = avatar
        )
    }

    // -------------------------------------------------- 48 playlist

    /**
     * Playlist pelo extractor (1.11.0, item 48): pagina com
     * PlaylistInfo.getMoreItems até [PlaylistLinkOps.MAX_PLAYLIST_ITEMS]
     * vídeos aproveitáveis. Privados/apagados/indisponíveis contam em
     * [PlaylistFetchResult.unavailableCount] quando o extractor deixa
     * saber (nome placeholder, sem videoId, disponibilidade restrita).
     * [PlaylistFetchResult.ownerIds] traz videoId -> channelId só
     * quando a uploaderUrl expõe o ID (/@handle fica de fora; quem
     * baixa resolve o dono pelo fluxo efêmero de link colado).
     * Falha numa página seguinte devolve o que já veio, sem perder tudo.
     */
    fun fetchPlaylist(playlistId: String): PlaylistFetchResult {
        ensureInit()
        val url = PlaylistLinkOps.playlistUrl(playlistId)
        val info = try {
            PlaylistInfo.getInfo(ServiceList.YouTube, url)
        } catch (e: SignInConfirmNotBotException) {
            throw DownloadException(
                "O YouTube pediu login para confirmar que você não é um bot. " +
                    "(PO token: ${poTokenStatus()})"
            )
        } catch (e: ReCaptchaException) {
            throw DownloadException(
                "O YouTube pediu verificação (bot check) para essa playlist. " +
                    "(PO token: ${poTokenStatus()})"
            )
        } catch (e: ExtractionException) {
            throw DownloadException(
                "Não consegui ler essa playlist" +
                    (e.message?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") +
                    " [${e.javaClass.simpleName}]. Confira se ela é pública."
            )
        } catch (e: IOException) {
            throw DownloadException(
                "Sem conexão com o YouTube. Confira sua internet e tente de novo. " +
                    "[${e.javaClass.simpleName}]"
            )
        } catch (e: DownloadException) {
            throw e
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            throw DownloadException(
                "O extrator falhou ao ler a playlist (${t.javaClass.simpleName}" +
                    (t.message?.takeIf { it.isNotBlank() }?.let { ": ${it.take(120)}" } ?: "") +
                    ")."
            )
        }

        val videos = ArrayList<VideoItem>()
        val seenIds = HashSet<String>()
        val ownerIds = LinkedHashMap<String, String>()
        var unavailableCount = 0

        fun consume(items: List<StreamInfoItem>) {
            for (item in items) {
                if (videos.size >= PlaylistLinkOps.MAX_PLAYLIST_ITEMS) return
                val mapped = playlistVideoItem(item)
                if (mapped == null) {
                    unavailableCount++
                    continue
                }
                if (!seenIds.add(mapped.videoId)) continue
                videos.add(mapped)
                channelIdFromUploaderUrl(item.uploaderUrl)?.let { ownerId ->
                    ownerIds[mapped.videoId] = ownerId
                }
            }
        }

        consume(info.relatedItems.orEmpty())
        var nextPage = if (info.hasNextPage()) info.nextPage else null
        var pages = 0
        while (nextPage != null &&
            videos.size < PlaylistLinkOps.MAX_PLAYLIST_ITEMS && pages < 20
        ) {
            pages++
            val page = try {
                PlaylistInfo.getMoreItems(ServiceList.YouTube, url, nextPage)
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
                DownloadLog.log(
                    "Playlist: página seguinte falhou " +
                        "[${t.javaClass.simpleName}]; devolvendo o que já veio."
                )
                break
            }
            val items = page.items.orEmpty()
            if (items.isEmpty()) break
            consume(items)
            nextPage = if (page.hasNextPage()) page.nextPage else null
        }

        val collected = videos.size + unavailableCount
        val streamCount = try {
            info.streamCount
        } catch (t: Throwable) {
            -1L
        }
        val totalFound = if (streamCount > collected) {
            streamCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        } else {
            collected
        }
        return PlaylistFetchResult(
            videos = videos,
            ownerIds = ownerIds,
            unavailableCount = unavailableCount,
            totalFound = totalFound
        )
    }

    /** Item da playlist -> VideoItem, ou null se indisponível/privado. */
    private fun playlistVideoItem(item: StreamInfoItem): VideoItem? {
        val name = item.name?.trim().orEmpty()
        if (name.isBlank()) return null
        val lowerName = name.lowercase()
        if (lowerName == "[private video]" || lowerName == "[deleted video]" ||
            lowerName == "[unavailable video]" ||
            lowerName.startsWith("[vídeo privado") ||
            lowerName.startsWith("[video privado") ||
            lowerName.startsWith("[vídeo excluído") ||
            lowerName.startsWith("[video excluido") ||
            lowerName.startsWith("[vídeo indisponível") ||
            lowerName.startsWith("[video indisponivel")
        ) {
            return null
        }
        val availability = try {
            item.contentAvailability
        } catch (t: Throwable) {
            null
        }
        if (availability == ContentAvailability.MEMBERSHIP ||
            availability == ContentAvailability.PAID ||
            availability == ContentAvailability.UPCOMING
        ) {
            return null
        }
        val streamType = try {
            item.streamType
        } catch (t: Throwable) {
            null
        }
        if (streamType == StreamType.LIVE_STREAM ||
            streamType == StreamType.AUDIO_LIVE_STREAM
        ) {
            return null
        }
        val videoId = extractVideoId(item.url) ?: return null
        val durationSeconds = try {
            item.duration
        } catch (t: Throwable) {
            -1L
        }
        val publishedAt = try {
            item.uploadDate?.instant?.toEpochMilli() ?: 0L
        } catch (t: Throwable) {
            0L
        }
        val metaParts = ArrayList<String>()
        item.uploaderName?.takeIf { it.isNotBlank() }?.let { metaParts.add(it) }
        val viewCount = try {
            item.viewCount
        } catch (t: Throwable) {
            -1L
        }
        if (viewCount >= 0) metaParts.add(formatViews(viewCount))
        val relative = relativeTime(publishedAt)
        if (relative.isNotBlank()) metaParts.add(relative)
        return VideoItem(
            videoId = videoId,
            title = name,
            meta = metaParts.joinToString(" • "),
            durationText = if (durationSeconds > 0) {
                formatDuration(durationSeconds)
            } else {
                ""
            },
            isShort = try {
                item.isShortFormContent
            } catch (t: Throwable) {
                false
            },
            publishedAt = publishedAt
        )
    }

    // -------------------------------------------------- 1.12.0 busca

    /**
     * Busca no YouTube com preferência por músicas (1.12.1: cascata).
     *
     * A 1.12.0 dependia só do extractor e falhou no aparelho nas
     * duas fontes. Auditoria: com transporte limpo o extractor
     * 0.27.1 busca bem (JVM via curl, 20+20 itens), mas no aparelho
     * ele monta visitorData raspando sw.js/página de resultados —
     * caminho frágil. A cascata agora é:
     *  1. Innertube próprio Music (WEB_REMIX, filtro Músicas) +
     *     WEB (vídeos) — mesmo cliente/sessão da listagem de
     *     canais, que funciona no aparelho;
     *  2. extractor (music_songs + vídeos), como antes;
     *  3. página HTML de resultados (ytInitialData).
     * Para na primeira fonte com resultados; cada tentativa e a
     * causa real da falha vão para o Último log (sem tokens).
     */
    // 2.6.0: repetir o mesmo termo em até 5 min reaproveita o
    // resultado (sem refazer a cascata de rede). Só resultados com
    // itens entram; erro/vazio nunca é cacheado.
    private val searchCache = TimedLruCache<String, YtSearchResult>(
        maxEntries = 16, ttlMillis = 5L * 60L * 1000L
    )

    fun searchYouTube(query: String, context: Context? = null): YtSearchResult {
        ensureInit(context)
        val term = query.trim()
        if (term.isBlank()) return YtSearchResult(emptyList(), null)
        val cacheKey = term.lowercase()
        searchCache.get(cacheKey, System.currentTimeMillis())?.let { cached ->
            DownloadLog.begin("Busca no YouTube: $term")
            DownloadLog.log(
                "Busca ok via cache recente: ${cached.hits.size} " +
                    "resultados (músicas primeiro)."
            )
            return cached
        }
        DownloadLog.begin("Busca no YouTube: $term")

        val cascade = runSearchCascade(
            attempts = listOf(
                "innertube" to { searchInnertube(term) },
                "extractor" to { searchExtractor(term) },
                "html" to { searchHtml(term) }
            ),
            isEmpty = { it.hits.isEmpty() },
            log = { DownloadLog.log(it) }
        )
        val result = cascade.value
        if (result == null || (result.hits.isEmpty() &&
                cascade.errors.isNotEmpty())
        ) {
            throw DownloadException(ytSearchErrorMessage(cascade.errors))
        }
        DownloadLog.log(
            "Busca ok via ${cascade.source}: ${result.hits.size} " +
                "resultados (músicas primeiro)."
        )
        if (result.hits.isNotEmpty()) {
            searchCache.put(cacheKey, result, System.currentTimeMillis())
        }
        return result
    }

    /** Fonte 1: Innertube próprio (Music + WEB), uma pode falhar. */
    private fun searchInnertube(term: String): YtSearchResult {
        val hits = ArrayList<YtSearchHit>()
        var musicContinuation: String? = null
        var webContinuation: String? = null
        var anyOk = false
        var firstError: Throwable? = null

        try {
            val page = YouTubeClient.searchMusicSongs(term)
            anyOk = true
            hits += page.hits
            musicContinuation = page.continuation
            DownloadLog.log(
                "Busca [innertube-music]: ok (${page.hits.size} itens)"
            )
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            firstError = t
            DownloadLog.log(
                "Busca [innertube-music]: falhou " +
                    "(${classifySearchFailure(t)}) ${searchFailureDetail(t)}"
            )
        }
        try {
            val page = YouTubeClient.searchWebVideos(term)
            anyOk = true
            hits += page.hits
            webContinuation = page.continuation
            DownloadLog.log(
                "Busca [innertube-web]: ok (${page.hits.size} itens)"
            )
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            if (firstError == null) firstError = t
            DownloadLog.log(
                "Busca [innertube-web]: falhou " +
                    "(${classifySearchFailure(t)}) ${searchFailureDetail(t)}"
            )
        }
        if (!anyOk) throw firstError
            ?: DownloadException("Busca Innertube sem resposta.")
        return YtSearchResult(
            hits = rankYtHits(hits),
            session = YtSearchSession(
                webContinuation = webContinuation,
                musicContinuation = musicContinuation,
                source = "innertube"
            )
        )
    }

    /** Fonte 2: extractor (caminho da 1.12.0, agora reserva). */
    private fun searchExtractor(term: String): YtSearchResult {
        val factory = ServiceList.YouTube.searchQHFactory
        val musicHandler = try {
            factory.fromQuery(
                term,
                listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
                ""
            )
        } catch (t: Throwable) {
            null
        }
        val videosHandler = try {
            factory.fromQuery(
                term,
                listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
                ""
            )
        } catch (t: Throwable) {
            null
        }

        val hits = ArrayList<YtSearchHit>()
        var musicNext: Page? = null
        var videosNext: Page? = null
        var firstError: Throwable? = null
        var anySourceOk = false

        if (musicHandler != null) {
            try {
                val info = SearchInfo.getInfo(ServiceList.YouTube, musicHandler)
                anySourceOk = true
                hits += searchHits(info.relatedItems.orEmpty(), fromMusic = true)
                musicNext = if (info.hasNextPage()) info.nextPage else null
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
                firstError = t
                DownloadLog.log(
                    "Busca [extractor-musicas]: falhou " +
                        "(${classifySearchFailure(t)}) " +
                        searchFailureDetail(t)
                )
            }
        }
        if (videosHandler != null) {
            try {
                val info = SearchInfo.getInfo(ServiceList.YouTube, videosHandler)
                anySourceOk = true
                hits += searchHits(info.relatedItems.orEmpty(), fromMusic = false)
                videosNext = if (info.hasNextPage()) info.nextPage else null
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
                if (firstError == null) firstError = t
                DownloadLog.log(
                    "Busca [extractor-videos]: falhou " +
                        "(${classifySearchFailure(t)}) " +
                        searchFailureDetail(t)
                )
            }
        }
        if (!anySourceOk) throw firstError
            ?: DownloadException("Busca pelo extrator sem resposta.")
        return YtSearchResult(
            hits = rankYtHits(hits),
            session = YtSearchSession(
                musicHandler, videosHandler, musicNext, videosNext,
                source = "extractor"
            )
        )
    }

    /** Fonte 3: página HTML de resultados. */
    private fun searchHtml(term: String): YtSearchResult {
        val page = YouTubeClient.searchResultsHtml(term)
        return YtSearchResult(
            hits = rankYtHits(page.hits),
            session = YtSearchSession(
                webContinuation = page.continuation,
                source = "html"
            )
        )
    }

    /**
     * Próxima página da fonte que respondeu. Devolve só os hits
     * novos (já ordenados entre si); quem chama junta com
     * [appendYtPage]. Fonte que falhar perde a paginação, sem
     * derrubar a outra.
     */
    fun moreYouTube(session: YtSearchSession): YtSearchResult {
        ensureInit()
        val hits = ArrayList<YtSearchHit>()
        var anyOk = false
        var firstError: Throwable? = null

        fun noteError(source: String, t: Throwable) {
            if (t is InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (firstError == null) firstError = t
            DownloadLog.log(
                "Busca página seguinte [$source]: falhou " +
                    "(${classifySearchFailure(t)}) ${searchFailureDetail(t)}"
            )
        }

        val musicContinuation = session.musicContinuation
        if (!musicContinuation.isNullOrBlank()) {
            try {
                val page = YouTubeClient.searchMusicSongs(
                    "", continuation = musicContinuation
                )
                anyOk = true
                hits += page.hits
                session.musicContinuation = page.continuation
            } catch (t: Throwable) {
                session.musicContinuation = null
                noteError("innertube-music", t)
            }
        }
        val webContinuation = session.webContinuation
        if (!webContinuation.isNullOrBlank()) {
            try {
                val page = YouTubeClient.searchWebVideos(
                    "", continuation = webContinuation
                )
                anyOk = true
                hits += page.hits
                session.webContinuation = page.continuation
            } catch (t: Throwable) {
                session.webContinuation = null
                noteError("innertube-web", t)
            }
        }

        val musicPage = session.musicNextPage
        val musicHandler = session.musicHandler
        if (musicPage != null && musicHandler != null) {
            try {
                val page = SearchInfo.getMoreItems(
                    ServiceList.YouTube, musicHandler, musicPage
                )
                anyOk = true
                hits += searchHits(page.items.orEmpty(), fromMusic = true)
                session.musicNextPage =
                    if (page.hasNextPage()) page.nextPage else null
            } catch (t: Throwable) {
                session.musicNextPage = null
                noteError("extractor-musicas", t)
            }
        }
        val videosPage = session.videosNextPage
        val videosHandler = session.videosHandler
        if (videosPage != null && videosHandler != null) {
            try {
                val page = SearchInfo.getMoreItems(
                    ServiceList.YouTube, videosHandler, videosPage
                )
                anyOk = true
                hits += searchHits(page.items.orEmpty(), fromMusic = false)
                session.videosNextPage =
                    if (page.hasNextPage()) page.nextPage else null
            } catch (t: Throwable) {
                session.videosNextPage = null
                noteError("extractor-videos", t)
            }
        }
        if (!anyOk && firstError != null) {
            throw DownloadException(
                ytSearchErrorMessage(
                    listOf(
                        SearchAttemptError(
                            session.source.ifBlank { "busca" },
                            classifySearchFailure(firstError!!),
                            searchFailureDetail(firstError!!)
                        )
                    )
                )
            )
        }
        return YtSearchResult(hits = rankYtHits(hits), session = session)
    }

    /** Itens do extractor -> hits, pulando o que não dá para baixar. */
    private fun searchHits(
        items: List<org.schabi.newpipe.extractor.InfoItem>,
        fromMusic: Boolean
    ): List<YtSearchHit> {
        val out = ArrayList<YtSearchHit>()
        for (item in items) {
            val stream = item as? StreamInfoItem ?: continue
            searchHit(stream, fromMusic)?.let { out.add(it) }
        }
        return out
    }

    private fun searchHit(item: StreamInfoItem, fromMusic: Boolean): YtSearchHit? {
        val name = item.name?.trim().orEmpty()
        if (name.isBlank()) return null
        val lowerName = name.lowercase()
        if (lowerName == "[private video]" || lowerName == "[deleted video]" ||
            lowerName == "[unavailable video]" ||
            lowerName.startsWith("[vídeo privado") ||
            lowerName.startsWith("[video privado") ||
            lowerName.startsWith("[vídeo excluído") ||
            lowerName.startsWith("[video excluido") ||
            lowerName.startsWith("[vídeo indisponível") ||
            lowerName.startsWith("[video indisponivel")
        ) {
            return null
        }
        val availability = try {
            item.contentAvailability
        } catch (t: Throwable) {
            null
        }
        if (availability == ContentAvailability.MEMBERSHIP ||
            availability == ContentAvailability.PAID ||
            availability == ContentAvailability.UPCOMING
        ) {
            return null
        }
        val streamType = try {
            item.streamType
        } catch (t: Throwable) {
            null
        }
        if (streamType == StreamType.LIVE_STREAM ||
            streamType == StreamType.AUDIO_LIVE_STREAM
        ) {
            return null
        }
        val videoId = extractVideoId(item.url) ?: return null
        return YtSearchHit(
            videoId = videoId,
            title = name,
            channelId = channelIdFromUploaderUrl(item.uploaderUrl) ?: "",
            channelName = item.uploaderName?.trim().orEmpty(),
            durationSeconds = try {
                item.duration
            } catch (t: Throwable) {
                -1L
            },
            viewCount = try {
                item.viewCount
            } catch (t: Throwable) {
                -1L
            },
            publishedAt = try {
                item.uploadDate?.instant?.toEpochMilli() ?: 0L
            } catch (t: Throwable) {
                0L
            },
            isShort = try {
                item.isShortFormContent
            } catch (t: Throwable) {
                false
            },
            fromMusicSongs = fromMusic,
            uploaderVerified = try {
                item.isUploaderVerified
            } catch (t: Throwable) {
                false
            }
        )
    }

    /**
     * Mapeia StreamInfo -> PlayerData. [resolveChannelId] só é chamado se a
     * uploaderUrl não trouxer o channelId (ex.: veio /@handle); nos testes
     * entra um fake, sem rede.
     */
    fun mapStreamInfo(
        info: StreamInfo,
        videoId: String,
        resolveChannelId: (String) -> String
    ): PlayerData {
        val uploaderUrl = info.uploaderUrl ?: ""
        val channelId = channelIdFromUploaderUrl(uploaderUrl)
            ?: if (uploaderUrl.isNotBlank()) resolveChannelId(uploaderUrl) else ""
        val formats = ArrayList<FormatInfo>()
        for (audio in info.audioStreams.orEmpty()) {
            audioFormat(audio)?.let { formats.add(it) }
        }
        for (video in info.videoOnlyStreams.orEmpty()) {
            videoFormat(video, muxed = false)?.let { formats.add(it) }
        }
        for (video in info.videoStreams.orEmpty()) {
            videoFormat(video, muxed = true)?.let { formats.add(it) }
        }
        val year = try {
            info.uploadDate?.offsetDateTime()?.year?.toString() ?: ""
        } catch (t: Throwable) {
            ""
        }
        return PlayerData(
            videoId = videoId,
            title = info.name ?: "",
            channelId = channelId,
            author = info.uploaderName?.takeIf {
                !YouTubeClient.isGenericChannelName(it)
            } ?: "",
            lengthSeconds = info.duration,
            viewCount = info.viewCount,
            year = year,
            formats = formats,
            userAgent = YouTubeClient.CLIENTS[0].userAgent,
            clientName = "EXTRATOR",
            hlsManifestUrl = info.hlsUrl ?: "",
            clientIndex = -1,
            source = "EXTRATOR",
            captions = try {
                info.subtitles.orEmpty().mapNotNull { sub ->
                    val url = sub.url?.takeIf {
                        it.isNotBlank() && sub.isUrl
                    } ?: return@mapNotNull null
                    CaptionTrack(
                        url = url,
                        languageTag = try {
                            sub.languageTag ?: ""
                        } catch (t: Throwable) {
                            ""
                        },
                        autoGenerated = try {
                            sub.isAutoGenerated
                        } catch (t: Throwable) {
                            false
                        }
                    )
                }
            } catch (t: Throwable) {
                emptyList()
            }
        )
    }

    private fun isDirectUrl(url: String?, delivery: DeliveryMethod?): Boolean {
        if (url.isNullOrBlank() || !url.startsWith("http")) return false
        if (delivery == DeliveryMethod.HLS || delivery == DeliveryMethod.SS ||
            delivery == DeliveryMethod.TORRENT
        ) return false
        return !url.contains(".m3u8")
    }

    private fun audioFormat(stream: AudioStream): FormatInfo? {
        val url = stream.url ?: return null
        if (!stream.isUrl || !isDirectUrl(url, stream.deliveryMethod)) return null
        val itagItem = stream.itagItem
        val codec = stream.codec ?: itagItem?.codec ?: ""
        val avgKbps = stream.averageBitrate
        return FormatInfo(
            itag = stream.itag,
            mimeType = audioMimeType(codec),
            url = url,
            bitrate = if (avgKbps > 0) avgKbps * 1000L else 0L,
            contentLength = (itagItem?.contentLength ?: 0L).coerceAtLeast(0L),
            userAgent = userAgentForStreamUrl(url),
            audioTrackType = try {
                stream.audioTrackType?.name ?: ""
            } catch (t: Throwable) {
                ""
            },
            audioLocale = try {
                stream.audioLocale?.toLanguageTag() ?: ""
            } catch (t: Throwable) {
                ""
            }
        )
    }

    private fun videoFormat(stream: VideoStream, muxed: Boolean): FormatInfo? {
        val url = stream.url ?: return null
        if (!stream.isUrl || !isDirectUrl(url, stream.deliveryMethod)) return null
        val itagItem = stream.itagItem
        val codec = stream.codec ?: itagItem?.codec ?: ""
        return FormatInfo(
            itag = stream.itag,
            mimeType = videoMimeType(codec),
            url = url,
            bitrate = if (stream.bitrate > 0) stream.bitrate * 1000L else 0L,
            contentLength = (itagItem?.contentLength ?: 0L).coerceAtLeast(0L),
            width = if (stream.width > 0) stream.width else (itagItem?.width ?: 0),
            height = if (stream.height > 0) stream.height else (itagItem?.height ?: 0),
            muxed = muxed && !stream.isVideoOnly,
            userAgent = userAgentForStreamUrl(url)
        )
    }

    /** Codec do extractor -> mimeType no formato que o resto do app espera. */
    fun audioMimeType(codec: String): String = when {
        codec.contains("mp4a", ignoreCase = true) -> "audio/mp4; codecs=\"$codec\""
        codec.contains("opus", ignoreCase = true) -> "audio/webm; codecs=\"opus\""
        codec.contains("vorbis", ignoreCase = true) -> "audio/webm; codecs=\"vorbis\""
        codec.isBlank() -> "audio/mp4"
        else -> "audio/mp4; codecs=\"$codec\""
    }

    fun videoMimeType(codec: String): String = when {
        codec.contains("avc1", ignoreCase = true) -> "video/mp4; codecs=\"$codec\""
        codec.contains("vp9", ignoreCase = true) ||
            codec.contains("vp09", ignoreCase = true) -> "video/webm; codecs=\"$codec\""
        codec.contains("av01", ignoreCase = true) -> "video/mp4; codecs=\"$codec\""
        codec.isBlank() -> "video/mp4"
        else -> "video/mp4; codecs=\"$codec\""
    }

    /** channelId de uma uploaderUrl .../channel/UC... (null se for /@handle). */
    fun channelIdFromUploaderUrl(uploaderUrl: String?): String? {
        if (uploaderUrl.isNullOrBlank()) return null
        return Regex("""youtube\.com/channel/(UC[A-Za-z0-9_-]{20,})""")
            .find(uploaderUrl)?.groupValues?.get(1)
    }

    /**
     * UA certo para uma URL do googlevideo, pelo parâmetro c= (cliente que
     * gerou a URL). URL é ligada ao cliente/IP: UA errado = 403 intermitente.
     */
    fun userAgentForStreamUrl(url: String): String {
        val client = queryParam(url, "c")?.uppercase() ?: ""
        val byName = YouTubeClient.CLIENTS.firstOrNull { it.name == client }
        if (byName != null) return byName.userAgent
        return when (client) {
            "WEB", "MWEB", "WEB_REMIX", "WEB_EMBEDDED_PLAYER" -> FIREFOX_DESKTOP_UA
            "ANDROID_CREATOR", "ANDROID_KIDS", "ANDROID_TESTSUITE" ->
                YouTubeClient.CLIENTS.first { it.name == "ANDROID" }.userAgent
            "IOS_MUSIC", "IOS_CREATOR", "IOS_KIDS" ->
                YouTubeClient.CLIENTS.first { it.name == "IOS" }.userAgent
            // Extrator usa VISIONOS/WEB como caminhos principais; default seguro.
            else -> YouTubeClient.CLIENTS[0].userAgent
        }
    }

    private fun queryParam(url: String, name: String): String? {
        val query = url.substringAfter('?', "")
        if (query.isEmpty()) return null
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq > 0 && part.substring(0, eq) == name) {
                return try {
                    URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                } catch (t: Throwable) {
                    part.substring(eq + 1)
                }
            }
        }
        return null
    }
}

/**
 * Downloader do NewPipeExtractor sobre HttpURLConnection, alinhado à
 * referência do NewPipe (DownloaderImpl):
 *  - UA Firefox desktop quando o extractor não manda UA;
 *  - Accept-Language pt-BR quando ausente;
 *  - NÃO injeta CONSENT/SOCS (o extractor gera o dele); no máximo
 *    PREF=f2=8000000, e só para hosts do YouTube e sem Cookie do extractor;
 *  - HTTP 429 -> ReCaptchaException;
 *  - redirects seguidos manualmente, incluindo POST (301/302/303 viram
 *    GET sem body; 307/308 preservam método/body; máx. 5);
 *  - setFixedLengthStreamingMode, disconnect em finally (vazamento zero);
 *  - gzip manual só quando Content-Encoding é gzip de fato; 'br' removido
 *    de Accept-Encoding (HttpURLConnection não decodifica brotli).
 */
class SolNewPipeDownloader : NpDownloader() {

    override fun execute(request: Request): Response {
        var url = request.url()
        var method = request.httpMethod().uppercase()
        var data: ByteArray? = request.dataToSend()
        val headers = request.headers() ?: emptyMap()

        var redirects = 0
        while (true) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 20_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = false
                conn.requestMethod = method

                var hasUserAgent = false
                var hasCookie = false
                var hasAcceptLanguage = false
                var hasAcceptEncoding = false
                for ((name, values) in headers) {
                    when {
                        name.equals("User-Agent", ignoreCase = true) -> hasUserAgent = true
                        name.equals("Cookie", ignoreCase = true) -> hasCookie = true
                        name.equals("Accept-Language", ignoreCase = true) ->
                            hasAcceptLanguage = true
                        name.equals("Accept-Encoding", ignoreCase = true) ->
                            hasAcceptEncoding = true
                    }
                    values.forEachIndexed { index, rawValue ->
                        val value = if (name.equals("Accept-Encoding", ignoreCase = true)) {
                            stripBrotli(rawValue)
                        } else {
                            rawValue
                        }
                        if (index == 0) conn.setRequestProperty(name, value)
                        else conn.addRequestProperty(name, value)
                    }
                }
                if (!hasUserAgent) {
                    conn.setRequestProperty("User-Agent", NewPipeSupport.FIREFOX_DESKTOP_UA)
                }
                if (!hasAcceptLanguage) {
                    conn.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.5")
                }
                if (!hasAcceptEncoding) {
                    conn.setRequestProperty("Accept-Encoding", "gzip")
                }
                if (!hasCookie && isYouTubeHost(hostOfUrl(url))) {
                    conn.setRequestProperty("Cookie", "PREF=f2=8000000")
                }

                if (data != null && data.isNotEmpty() &&
                    method != "GET" && method != "HEAD"
                ) {
                    conn.doOutput = true
                    conn.setFixedLengthStreamingMode(data.size)
                    conn.outputStream.use { it.write(data) }
                }

                val code = conn.responseCode
                if (code == 429) {
                    throw ReCaptchaException(url, "HTTP 429 (Too Many Requests)")
                }

                val location = conn.getHeaderField("Location")
                val decision = redirectDecision(code, method)
                if (decision != null && !location.isNullOrBlank() && redirects < 5) {
                    redirects++
                    url = URL(URL(url), location).toString()
                    method = decision.first
                    if (!decision.second) data = null
                    continue
                }

                val message = conn.responseMessage ?: ""
                // Nomes em minúsculas: o extractor busca "set-cookie"
                // minúsculo (extractCookieValue); "Set-Cookie" quebrava.
                val responseHeaders = HashMap<String, MutableList<String>>()
                for ((name, values) in conn.headerFields) {
                    if (name != null && values != null) {
                        responseHeaders.getOrPut(name.lowercase()) { ArrayList() }
                            .addAll(values)
                    }
                }
                val rawStream = if (code in 200..299) {
                    try { conn.inputStream } catch (e: IOException) { conn.errorStream }
                } else {
                    conn.errorStream
                }
                val body = if (rawStream == null) "" else {
                    val stream = if (conn.contentEncoding
                            ?.contains("gzip", ignoreCase = true) == true
                    ) {
                        GZIPInputStream(rawStream)
                    } else {
                        rawStream
                    }
                    stream.use { it.readBytes() }.toString(charsetOf(conn.contentType))
                }
                return Response(code, message, responseHeaders, body, url)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun charsetOf(contentType: String?): java.nio.charset.Charset {
        val name = contentType?.substringAfter("charset=", "")
            ?.substringBefore(';')?.trim()?.trim('"')
        if (!name.isNullOrBlank()) {
            try {
                return java.nio.charset.Charset.forName(name)
            } catch (t: Throwable) {
                // cai para UTF-8
            }
        }
        return Charsets.UTF_8
    }
}
