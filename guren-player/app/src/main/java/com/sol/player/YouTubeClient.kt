package com.sol.player

import android.content.Context
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Cliente Innertube minimo, limitado aos canais adicionados pelo usuario.
 * Lista: browse WEB (aba Videos) + RSS (lancamentos/Shorts).
 * Player: FALLBACK do NewPipeExtractor (NewPipeSupport e o primario, com
 * PO token desde a 1.3.3). Rotacao de clientes sem PO token primeiro
 * (VISIONOS). A sessao fallback (visitorData + cookies) tem TTL de 6h e
 * chaves versionadas; getText NAO envia cookie de sessao por padrao e
 * Cookie web nunca vai para clientes mobile/VISIONOS/TV.
 */
object YouTubeClient {

    private const val WEB_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val ANDROID_KEY = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w"
    private const val IOS_KEY = "AIzaSyB-63vPrdThhKuerbB2N_l7Kwwcxj6yUAc"
    private const val ANDROID_MUSIC_KEY = "AIzaSyAOghZGza2MQSZkY_zfZ370N-PUdXEo8AI"

    /** UA mobile (páginas m.youtube.com, thumbnails). */
    const val WEB_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    /** UA Firefox desktop (páginas www, resolve_url, oEmbed, RSS). */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

    const val WEB_CLIENT_VERSION = "2.20251211.01.00"

    /** Um cliente Innertube do endpoint /player. */
    data class PlayerClient(
        val name: String,
        val version: String,
        val clientId: Int,
        val userAgent: String,
        val apiKey: String? = null,
        val extras: Map<String, Any> = emptyMap(),
        val userAgentInContext: Boolean = false
    )

    /**
     * UA nativo do VISIONOS 1.04 (o mesmo que o extractor 0.27.1 usa e que
     * gera as URLs c=VISIONOS; UA de download tem que ser esse).
     */
    const val VISIONOS_UA =
        "com.google.visionos.youtube/1.04(RealityDevice17,1; U; " +
            "CPU visionOS 26_6_0 like Mac OS X; BR)"

    /**
     * Ordem de tentativa (1.3.3): VISIONOS e TVHTML5 primeiro (sem PO token
     * em 2026); ANDROID_MUSIC/ANDROID_VR/IOS/ANDROID rebaixados a últimos
     * recursos (403/SABR/PO token), só para não deixar buraco no fallback.
     */
    val CLIENTS: List<PlayerClient> = listOf(
        PlayerClient(
            name = "VISIONOS", version = "1.04", clientId = 101,
            userAgent = VISIONOS_UA,
            extras = mapOf(
                "deviceMake" to "Apple", "deviceModel" to "RealityDevice17,1",
                "osName" to "visionOS", "osVersion" to "26.6.0.23O770"
            ),
            userAgentInContext = true
        ),
        PlayerClient(
            name = "TVHTML5", version = "5.20260707", clientId = 7,
            userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 " +
                "(KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
            extras = mapOf(
                "deviceMake" to "Samsung", "deviceModel" to "UKS9800",
                "osName" to "Tizen", "osVersion" to "2.4.0"
            ),
            userAgentInContext = true
        ),
        PlayerClient(
            name = "ANDROID_MUSIC", version = "8.39.42", clientId = 21,
            userAgent = "com.google.android.apps.youtube.music/8.39.42 (Linux; U; Android 14) gzip",
            apiKey = ANDROID_MUSIC_KEY,
            extras = mapOf(
                "androidSdkVersion" to 34, "osName" to "Android", "osVersion" to "14"
            )
        ),
        PlayerClient(
            name = "ANDROID_VR", version = "1.65.10", clientId = 28,
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 " +
                "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            extras = mapOf(
                "deviceMake" to "Oculus", "deviceModel" to "Quest 3",
                "androidSdkVersion" to 32, "osName" to "Android", "osVersion" to "12L"
            )
        ),
        PlayerClient(
            name = "IOS", version = "21.26.4", clientId = 5,
            userAgent = "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            apiKey = IOS_KEY,
            extras = mapOf(
                "deviceMake" to "Apple", "deviceModel" to "iPhone16,2",
                "osName" to "iPhone", "osVersion" to "18.3.2.22D82"
            )
        ),
        PlayerClient(
            name = "ANDROID", version = "21.26.364", clientId = 3,
            userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
            apiKey = ANDROID_KEY,
            extras = mapOf(
                "androidSdkVersion" to 30, "osName" to "Android", "osVersion" to "11"
            )
        )
    )

    /** Campos do contexto Innertube (client). Funcao pura/testavel. */
    fun clientContextMap(
        client: PlayerClient,
        visitorData: String = ""
    ): Map<String, Any> {
        val map = LinkedHashMap<String, Any>()
        map["clientName"] = client.name
        map["clientVersion"] = client.version
        map["hl"] = "pt-BR"
        map["gl"] = "BR"
        map.putAll(client.extras)
        if (client.userAgentInContext) map["userAgent"] = client.userAgent
        if (visitorData.isNotBlank()) map["visitorData"] = visitorData
        return map
    }

    fun clientContext(client: PlayerClient, visitorData: String = ""): JSONObject {
        val obj = JSONObject()
        for ((k, v) in clientContextMap(client, visitorData)) obj.put(k, v)
        return obj
    }

    fun playerUrl(client: PlayerClient): String =
        if (client.apiKey.isNullOrBlank())
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        else
            "https://www.youtube.com/youtubei/v1/player?key=${client.apiKey}&prettyPrint=false"

    fun playerHeaders(
        client: PlayerClient,
        visitorData: String = "",
        cookieHeader: String = ""
    ): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["X-YouTube-Client-Name"] = client.clientId.toString()
        headers["X-YouTube-Client-Version"] = client.version
        headers["Origin"] = "https://www.youtube.com"
        if (visitorData.isNotBlank()) headers["X-Goog-Visitor-Id"] = visitorData
        if (cookieHeader.isNotBlank()) headers["Cookie"] = cookieHeader
        return headers
    }

    /** Indices na ordem de rotacao a partir de [start] (sem repetir o inicial). */
    fun rotationOrder(start: Int): List<Int> =
        if (start < 0) CLIENTS.indices.toList()
        else (1 until CLIENTS.size).map { (start + it) % CLIENTS.size }

    // ---------------------------------------------------------------- sessao

    /**
     * Snapshot atômico da sessão fallback (visitorData + cookies + quando
     * foi obtida). 1.3.3: chaves versionadas (yt2_*) com TTL de 6h; as
     * chaves antigas yt_visitor_data/yt_cookies (sem TTL, sessão
     * "envenenada" da 1.3.2 que quebrava adicionar canal) são apagadas na
     * primeira abertura.
     */
    data class SessionSnapshot(
        val visitorData: String = "",
        val cookies: Map<String, String> = emptyMap(),
        val savedAtMillis: Long = 0L
    )

    @Volatile
    private var session: SessionSnapshot = SessionSnapshot()

    @Volatile
    private var sessionPrefs: android.content.SharedPreferences? = null

    /** Re-bootstrap no máximo 1x por download (orçamento resetado no início). */
    @Volatile
    private var rebootstrapUsed: Boolean = false

    fun resetRebootstrapBudget() {
        rebootstrapUsed = false
    }

    private val sessionVisitorData: String get() = session.visitorData
    private val sessionCookies: Map<String, String> get() = session.cookies

    /** Liga o cache persistente da sessão (chamar na abertura da tela). */
    fun initSession(context: Context) {
        try {
            DownloadLog.init(context)
            val prefs = context.applicationContext
                .getSharedPreferences("sol_baixador", Context.MODE_PRIVATE)
            sessionPrefs = prefs
            // Migração 1.3.3: apaga a sessão antiga envenenada (sem TTL).
            if (prefs.contains("yt_visitor_data") || prefs.contains("yt_cookies")) {
                prefs.edit()
                    .remove("yt_visitor_data")
                    .remove("yt_cookies")
                    .commit()
            }
            if (session.visitorData.isBlank()) {
                val savedAt = prefs.getLong(KEY_SESSION_AT, 0L)
                if (sessionStillValid(savedAt, System.currentTimeMillis())) {
                    val visitorData = prefs.getString(KEY_SESSION_VISITOR, "") ?: ""
                    val savedCookies = prefs.getString(KEY_SESSION_COOKIES, "") ?: ""
                    val cookies = if (savedCookies.isBlank()) emptyMap()
                    else savedCookies.split("; ").mapNotNull { part ->
                        val eq = part.indexOf('=')
                        if (eq > 0) part.substring(0, eq) to part.substring(eq + 1)
                        else null
                    }.toMap()
                    if (visitorData.isNotBlank() || cookies.isNotEmpty()) {
                        session = SessionSnapshot(visitorData, cookies, savedAt)
                    }
                } else if (savedAt > 0) {
                    // Expirada: limpa para não ressuscitar sessão velha.
                    prefs.edit()
                        .remove(KEY_SESSION_VISITOR)
                        .remove(KEY_SESSION_COOKIES)
                        .remove(KEY_SESSION_AT)
                        .apply()
                }
            }
        } catch (t: Throwable) {
            // sessão em memória continua funcionando
        }
    }

    private fun saveSession() {
        try {
            val snapshot = session
            sessionPrefs?.edit()
                ?.putString(KEY_SESSION_VISITOR, snapshot.visitorData)
                ?.putString(KEY_SESSION_COOKIES, buildCookieHeader(snapshot.cookies))
                ?.putLong(KEY_SESSION_AT, snapshot.savedAtMillis)
                ?.apply()
        } catch (t: Throwable) {
            // ignora: cache em memória basta nesta execução
        }
    }

    private fun sessionIsFresh(): Boolean =
        session.visitorData.isNotBlank() &&
            sessionStillValid(session.savedAtMillis, System.currentTimeMillis())

    /**
     * Garante visitorData + cookies de sessão (bootstrap via sw.js_data e,
     * se precisar, homepage). Com [force], descarta a sessão atual e refaz
     * — no máximo 1x por download (ver [resetRebootstrapBudget]).
     */
    fun ensureSession(force: Boolean = false) {
        if (!force && sessionIsFresh()) return
        synchronized(this) {
            if (!force && sessionIsFresh()) return
            if (force) {
                if (rebootstrapUsed) return
                rebootstrapUsed = true
                session = SessionSnapshot()
            }
            var snapshot = bootstrapSession("https://www.youtube.com/sw.js_data", session)
            if (snapshot.visitorData.isBlank()) {
                snapshot = bootstrapSession("https://www.youtube.com/", snapshot)
            }
            if (snapshot.visitorData.isNotBlank() || snapshot.cookies.isNotEmpty()) {
                session = snapshot.copy(savedAtMillis = System.currentTimeMillis())
                saveSession()
            }
        }
    }

    private fun bootstrapSession(url: String, base: SessionSnapshot): SessionSnapshot {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(url, DESKTOP_UA)
            conn.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9")
            val code = conn.responseCode
            val setCookies = conn.headerFields.entries
                .filter { it.key?.equals("Set-Cookie", ignoreCase = true) == true }
                .flatMap { it.value ?: emptyList() }
            val text = try {
                if (code in 200..299) {
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else {
                    conn.errorStream?.close()
                    ""
                }
            } catch (t: Throwable) {
                ""
            }
            val cookies = parseSetCookies(setCookies)
            base.copy(
                visitorData = base.visitorData.ifBlank {
                    parseVisitorData(text) ?: ""
                },
                cookies = base.cookies + cookies
            )
        } catch (t: Throwable) {
            // sem sessão o fallback ainda tenta; o extrator é o primário
            base
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Extrai o visitorData de sw.js_data ou da homepage: regex de
     * "visitorData" primeiro, depois a estrutura [0][2][0][0][13] do
     * sw.js_data. Sem fallback de token genérico (1.3.3: token solto
     * terminado em %3D%3D podia ser qualquer coisa). Puro/testável.
     */
    fun parseVisitorData(text: String?): String? {
        if (text.isNullOrBlank()) return null
        Regex(""""visitorData"\s*:\s*"([^"]{10,})"""")
            .find(text)?.groupValues?.get(1)?.let { return it }
        try {
            val jsonText = text.trim().removePrefix(")]}'").trim()
            val root = JSONArray(jsonText)
            val candidate = root.optJSONArray(0)
                ?.optJSONArray(2)
                ?.optJSONArray(0)
                ?.optJSONArray(0)
                ?.optString(13)
            if (!candidate.isNullOrBlank() && candidate.length >= 10) return candidate
        } catch (t: Throwable) {
            // estrutura mudou: sem visitorData desta fonte
        }
        return null
    }

    /** "nome=valor; Path=/; ..." (vários Set-Cookie) -> mapa nome->valor. Puro. */
    fun parseSetCookies(setCookieHeaders: List<String>): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (header in setCookieHeaders) {
            val first = header.substringBefore(';').trim()
            val eq = first.indexOf('=')
            if (eq > 0) {
                val name = first.substring(0, eq).trim()
                val value = first.substring(eq + 1).trim()
                if (name.isNotBlank() && value.isNotBlank() &&
                    !value.equals("EXPIRED", ignoreCase = true)
                ) {
                    result[name] = value
                }
            }
        }
        return result
    }

    /**
     * Mapa de cookies -> header Cookie. 1.3.3: NÃO injeta CONSENT/SOCS
     * (sessão envenenada) e descarta esses nomes se vierem no mapa. Puro.
     */
    fun buildCookieHeader(cookies: Map<String, String>): String {
        val parts = ArrayList<String>()
        for ((name, value) in cookies) {
            if (name.equals("CONSENT", ignoreCase = true) ||
                name.equals("SOCS", ignoreCase = true)
            ) continue
            parts.add("$name=$value")
        }
        return parts.joinToString("; ")
    }

    /**
     * Cookie web da sessão só para clientes WEB. Nunca enviar Cookie web
     * para clientes mobile/VISIONOS/TV (visitorData no contexto, ok).
     */
    private fun sessionCookieHeaderFor(clientName: String): String {
        val webLike = clientName == "WEB" || clientName == "MWEB" ||
            clientName == "WEB_REMIX"
        if (!webLike) return ""
        return buildCookieHeader(sessionCookies)
    }

    private const val KEY_SESSION_VISITOR = "yt2_visitor_data"
    private const val KEY_SESSION_COOKIES = "yt2_cookies"
    private const val KEY_SESSION_AT = "yt2_saved_at"

    // ---------------------------------------------------------------- lista

    fun fetchChannelVideos(channelId: String): List<VideoItem> {
        val fromBrowse = try {
            fetchBrowse(channelId)
        } catch (t: Throwable) {
            emptyList()
        }
        val fromRss = try {
            fetchRss(channelId)
        } catch (t: Throwable) {
            emptyList()
        }
        if (fromBrowse.isEmpty() && fromRss.isEmpty()) {
            throw DownloadException(
                "Não consegui carregar os vídeos do canal. Confira sua internet e toque na engrenagem e em Atualizar."
            )
        }
        // RSS-only (geralmente Shorts e lancamentos novos) primeiro, por data;
        // depois a lista da aba Videos, na ordem do canal. Dedupe por videoId.
        val browseIds = fromBrowse.map { it.videoId }.toSet()
        val rssOnly = fromRss.filter { it.videoId !in browseIds }
            .sortedByDescending { it.publishedAt }
        // Completa meta/duracao dos itens do browse com dados do RSS quando faltar.
        // 1.11.0 (49): isShort também herda do RSS (link /shorts/) — sem
        // isso, Short que aparece na aba Vídeos escapava da regra do canal.
        val rssById = fromRss.associateBy { it.videoId }
        for (v in fromBrowse) {
            val r = rssById[v.videoId] ?: continue
            if (v.publishedAt == 0L) v.publishedAt = r.publishedAt
            if (v.meta.isBlank()) v.meta = r.meta
            if (r.isShort) v.isShort = true
            if (v.durationText.isBlank()) v.durationText = r.durationText
        }
        return rssOnly + fromBrowse
    }

    private fun fetchBrowse(channelId: String): List<VideoItem> {
        ensureSession()
        val webClient = JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", WEB_CLIENT_VERSION)
            .put("hl", "pt-BR")
            .put("gl", "BR")
        if (sessionVisitorData.isNotBlank()) {
            webClient.put("visitorData", sessionVisitorData)
        }
        val body = JSONObject()
            .put("context", JSONObject().put("client", webClient))
            .put("browseId", channelId)
            .put("params", "EgZ2aWRlb3PyBgQKAjoA")
        val headers = LinkedHashMap<String, String>()
        headers["X-YouTube-Client-Name"] = "1"
        headers["X-YouTube-Client-Version"] = WEB_CLIENT_VERSION
        headers["Origin"] = "https://www.youtube.com"
        if (sessionVisitorData.isNotBlank()) {
            headers["X-Goog-Visitor-Id"] = sessionVisitorData
        }
        val browseCookie = sessionCookieHeaderFor("WEB")
        if (browseCookie.isNotBlank()) headers["Cookie"] = browseCookie
        val json = postJson(
            "https://www.youtube.com/youtubei/v1/browse?key=$WEB_KEY&prettyPrint=false",
            body, DESKTOP_UA, headers
        )
        val videos = ArrayList<VideoItem>()
        val seen = HashSet<String>()
        walk(json) { obj ->
            val lockup = obj.optJSONObject("lockupViewModel")
            if (lockup != null) {
                parseLockup(lockup)?.let {
                    if (seen.add(it.videoId)) videos.add(it)
                }
            }
            val renderer = obj.optJSONObject("videoRenderer")
            if (renderer != null) {
                parseVideoRenderer(renderer)?.let {
                    if (seen.add(it.videoId)) videos.add(it)
                }
            }
        }
        return videos
    }

    // -------------------------------------------------- 1.12.1 busca

    private const val MUSIC_KEY = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30"
    private const val WEB_REMIX_VERSION = "1.20251209.03.00"

    /** Filtro "Vídeos" da busca WEB (conferido via curl). */
    private const val SEARCH_VIDEOS_PARAMS = "EgIQAQ=="

    /** Filtro "Músicas" da busca do YouTube Music (conferido via curl). */
    private const val SEARCH_MUSIC_SONGS_PARAMS =
        "EgWKAQIIAWoKEAMQBBAJEAoQBQ=="

    private fun webClientJson(name: String, version: String): JSONObject {
        val client = JSONObject()
            .put("clientName", name)
            .put("clientVersion", version)
            .put("hl", "pt-BR")
            .put("gl", "BR")
        if (sessionVisitorData.isNotBlank()) {
            client.put("visitorData", sessionVisitorData)
        }
        return client
    }

    private fun searchHeaders(
        clientName: String,
        clientId: String,
        version: String,
        origin: String
    ): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["X-YouTube-Client-Name"] = clientId
        headers["X-YouTube-Client-Version"] = version
        headers["Origin"] = origin
        if (sessionVisitorData.isNotBlank()) {
            headers["X-Goog-Visitor-Id"] = sessionVisitorData
        }
        val cookie = sessionCookieHeaderFor(clientName)
        if (cookie.isNotBlank()) headers["Cookie"] = cookie
        return headers
    }

    private fun throwIfInnertubeError(json: JSONObject, source: String) {
        val error = json.optJSONObject("error") ?: return
        val code = error.optInt("code", 0)
        val message = error.optString("message").take(120)
        throw DownloadException(
            "Busca $source recusada pelo YouTube" +
                if (message.isNotBlank()) " ($message)" else "",
            httpCode = code
        )
    }

    /**
     * Busca de vídeos pelo cliente WEB próprio (1.12.1) — mesmo
     * caminho/sessão da listagem de canais, que funciona no
     * aparelho. [continuation] pagina sem repetir a consulta.
     */
    fun searchWebVideos(
        query: String,
        continuation: String? = null
    ): YtSearchPage {
        ensureSession()
        val body = JSONObject()
            .put(
                "context",
                JSONObject().put("client", webClientJson("WEB", WEB_CLIENT_VERSION))
            )
        if (continuation.isNullOrBlank()) {
            body.put("query", query)
            body.put("params", SEARCH_VIDEOS_PARAMS)
        } else {
            body.put("continuation", continuation)
        }
        val json = postJson(
            "https://www.youtube.com/youtubei/v1/search" +
                "?key=$WEB_KEY&prettyPrint=false",
            body, DESKTOP_UA,
            searchHeaders("WEB", "1", WEB_CLIENT_VERSION, "https://www.youtube.com")
        )
        throwIfInnertubeError(json, "WEB")
        return parseYtWebSearch(json)
    }

    /**
     * Busca "Músicas" do YouTube Music pelo cliente WEB_REMIX
     * próprio (1.12.1). [continuation] pagina.
     */
    fun searchMusicSongs(
        query: String,
        continuation: String? = null
    ): YtSearchPage {
        ensureSession()
        val body = JSONObject()
            .put(
                "context",
                JSONObject().put(
                    "client", webClientJson("WEB_REMIX", WEB_REMIX_VERSION)
                )
            )
        if (continuation.isNullOrBlank()) {
            body.put("query", query)
            body.put("params", SEARCH_MUSIC_SONGS_PARAMS)
        } else {
            body.put("continuation", continuation)
        }
        val json = postJson(
            "https://music.youtube.com/youtubei/v1/search" +
                "?key=$MUSIC_KEY&prettyPrint=false",
            body, DESKTOP_UA,
            searchHeaders(
                "WEB_REMIX", "67", WEB_REMIX_VERSION,
                "https://music.youtube.com"
            )
        )
        throwIfInnertubeError(json, "Music")
        return parseYtMusicSearch(json)
    }

    /**
     * Último recurso da busca: página HTML de resultados e o
     * ytInitialData dela (mesmo formato da busca WEB). Sem cookie
     * de sessão (padrão do getText desde a 1.3.3).
     */
    fun searchResultsHtml(query: String): YtSearchPage {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val html = getText(
            "https://www.youtube.com/results?search_query=$encoded" +
                "&sp=EgIQAQ%253D%253D&hl=pt-BR&gl=BR",
            DESKTOP_UA
        )
        if (isConsentOrBotPage(html)) {
            throw DownloadException(
                "O YouTube pediu verificação (bot check) na página " +
                    "de resultados."
            )
        }
        val json = extractYtInitialData(html)
            ?: throw DownloadException(
                "A página de resultados do YouTube veio sem os " +
                    "dados da busca (ytInitialData ausente)."
            )
        return parseYtWebSearch(json)
    }

    private fun parseLockup(lockup: JSONObject): VideoItem? {
        val id = lockup.optString("contentId")
        if (id.length != 11) return null
        val meta = lockup.optJSONObject("metadata")
            ?.optJSONObject("lockupMetadataViewModel") ?: return null
        val title = meta.optJSONObject("title")?.optString("content") ?: return null
        if (title.isBlank()) return null
        val parts = ArrayList<String>()
        val rows = meta.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val mp = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
                for (j in 0 until mp.length()) {
                    val text = mp.optJSONObject(j)
                        ?.optJSONObject("text")?.optString("content")
                    if (!text.isNullOrBlank()) parts.add(text)
                }
            }
        }
        var duration = ""
        walk(lockup) { obj ->
            val badge = obj.optJSONObject("thumbnailBadgeViewModel")
            if (badge != null && duration.isEmpty()) {
                val text = badge.optString("text")
                if (Regex("""^\d{1,2}:\d{2}(:\d{2})?$""").matches(text)) duration = text
            }
        }
        return VideoItem(
            videoId = id,
            title = title,
            meta = parts.joinToString(" • "),
            durationText = duration
        )
    }

    private fun parseVideoRenderer(r: JSONObject): VideoItem? {
        val id = r.optString("videoId")
        if (id.length != 11) return null
        val title = textOf(r.optJSONObject("title")) ?: return null
        val views = textOf(r.optJSONObject("viewCountText")) ?: ""
        val published = textOf(r.optJSONObject("publishedTimeText")) ?: ""
        val duration = textOf(r.optJSONObject("lengthText")) ?: ""
        val meta = listOf(views, published).filter { it.isNotBlank() }.joinToString(" • ")
        return VideoItem(id, title, meta, duration)
    }

    private fun textOf(obj: JSONObject?): String? {
        if (obj == null) return null
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return null
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text") ?: "")
        }
        return sb.toString().ifBlank { null }
    }

    private fun fetchRss(channelId: String): List<VideoItem> {
        val xml = getText(
            "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId", DESKTOP_UA
        )
        val videos = ArrayList<VideoItem>()
        val entries = xml.split("<entry>").drop(1)
        for (entry in entries) {
            val id = Regex("""<yt:videoId>([^<]+)</yt:videoId>""")
                .find(entry)?.groupValues?.get(1)?.trim() ?: continue
            if (id.length != 11) continue
            val title = Regex("""<title>([^<]*)</title>""")
                .find(entry)?.groupValues?.get(1)?.let { unescapeXml(it) } ?: continue
            val link = Regex("""<link rel="alternate" href="([^"]+)"""")
                .find(entry)?.groupValues?.get(1) ?: ""
            val publishedRaw = Regex("""<published>([^<]+)</published>""")
                .find(entry)?.groupValues?.get(1) ?: ""
            val publishedAt = parseIso(publishedRaw)
            val views = Regex("""<media:statistics views="(\d+)"""")
                .find(entry)?.groupValues?.get(1)?.toLongOrNull() ?: -1L
            val metaParts = ArrayList<String>()
            if (views >= 0) metaParts.add(formatViews(views))
            val rel = relativeTime(publishedAt)
            if (rel.isNotBlank()) metaParts.add(rel)
            videos.add(
                VideoItem(
                    videoId = id,
                    title = title,
                    meta = metaParts.joinToString(" • "),
                    isShort = link.contains("/shorts/"),
                    publishedAt = publishedAt
                )
            )
        }
        return videos
    }

    // ---------------------------------------------------------------- player

    /**
     * clientIndex indexa [CLIENTS] (0 = VISIONOS, o caminho sem PO token).
     * So aceita video de canal adicionado; senao lanca ChannelNotAddedException.
     */
    fun fetchPlayer(
        videoId: String,
        clientIndex: Int,
        allowedChannelIds: Set<String>
    ): PlayerData {
        val data = fetchPlayerRaw(videoId, clientIndex)
        if (data.channelId !in allowedChannelIds) {
            throw ChannelNotAddedException(data.channelId, data.author, data.title)
        }
        return data
    }

    private fun requestPlayerJson(videoId: String, clientIndex: Int): JSONObject {
        val client = CLIENTS[clientIndex.coerceIn(CLIENTS.indices)]
        val payload = JSONObject()
            .put(
                "context", JSONObject().put(
                    "client", clientContext(client, sessionVisitorData)
                )
            )
            .put("videoId", videoId)
            .put("racyCheckOk", true)
            .put("contentCheckOk", true)
        return postJson(
            playerUrl(client), payload, client.userAgent,
            playerHeaders(
                client, sessionVisitorData, sessionCookieHeaderFor(client.name)
            )
        )
    }

    /** Player sem validar canal (usado para descobrir o canal de um link). */
    fun fetchPlayerRaw(videoId: String, clientIndex: Int): PlayerData {
        ensureSession()
        var json = requestPlayerJson(videoId, clientIndex)
        var status = json.optJSONObject("playabilityStatus")?.optString("status") ?: ""
        var reason = json.optJSONObject("playabilityStatus")?.optString("reason") ?: ""
        if (status == "LOGIN_REQUIRED" ||
            reason.contains("bot", ignoreCase = true)
        ) {
            // Sessao velha/recusada: renova visitorData+cookies e tenta 1 vez.
            ensureSession(force = true)
            json = requestPlayerJson(videoId, clientIndex)
            status = json.optJSONObject("playabilityStatus")?.optString("status") ?: ""
            reason = json.optJSONObject("playabilityStatus")?.optString("reason") ?: ""
        }
        val client = CLIENTS[clientIndex.coerceIn(CLIENTS.indices)]
        val ua = client.userAgent
        val clientName = client.name
        if (status != "OK") {
            throw DownloadException(
                "O YouTube não liberou esse vídeo agora" +
                    if (reason.isNotBlank()) " ($reason)." else ". Tente de novo em instantes."
            )
        }
        val details = json.optJSONObject("videoDetails")
            ?: throw DownloadException("Não consegui ler os dados desse vídeo. Tente de novo.")
        val channelId = details.optString("channelId")
        val formats = ArrayList<FormatInfo>()
        val streaming = json.optJSONObject("streamingData")
        fun addFormats(arr: JSONArray?, muxed: Boolean) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val formatUrl = f.optString("url")
                if (formatUrl.isBlank()) continue // cipher: nao usamos
                formats.add(
                    FormatInfo(
                        itag = f.optInt("itag"),
                        mimeType = f.optString("mimeType"),
                        url = formatUrl,
                        bitrate = f.optLong("bitrate"),
                        contentLength = f.optString("contentLength").toLongOrNull() ?: 0L,
                        width = f.optInt("width"),
                        height = f.optInt("height"),
                        audioQuality = f.optString("audioQuality"),
                        muxed = muxed,
                        userAgent = ua,
                        audioTrackType = f.optJSONObject("audioTrack")
                            ?.optString("audioTrackType") ?: "",
                        audioLocale = f.optJSONObject("audioTrack")
                            ?.optString("id")?.substringBefore('.') ?: ""
                    )
                )
            }
        }
        addFormats(streaming?.optJSONArray("adaptiveFormats"), muxed = false)
        addFormats(streaming?.optJSONArray("formats"), muxed = true)
        val hlsManifestUrl = streaming?.optString("hlsManifestUrl") ?: ""
        if (formats.isEmpty() && hlsManifestUrl.isBlank()) {
            throw DownloadException("Nenhum formato de download disponível para esse vídeo agora.")
        }
        val micro = json.optJSONObject("microformat")
            ?.optJSONObject("playerMicroformatRenderer")
        val dateRaw = micro?.optString("publishDate")?.ifBlank { null }
            ?: micro?.optString("uploadDate") ?: ""
        val year = Regex("""^(\d{4})""").find(dateRaw)?.groupValues?.get(1) ?: ""

        // 2.11.0: legendas do video (letra sincronizada de reserva).
        val captions = ArrayList<CaptionTrack>()
        try {
            val tracks = json.optJSONObject("captions")
                ?.optJSONObject("playerCaptionsTracklistRenderer")
                ?.optJSONArray("captionTracks")
            if (tracks != null) {
                for (i in 0 until tracks.length()) {
                    val track = tracks.optJSONObject(i) ?: continue
                    val baseUrl = track.optString("baseUrl")
                    if (baseUrl.isBlank()) continue
                    captions.add(
                        CaptionTrack(
                            url = baseUrl,
                            languageTag = track.optString("languageCode"),
                            autoGenerated = track.optString("kind") == "asr"
                        )
                    )
                }
            }
        } catch (ignored: Throwable) {
        }

        return PlayerData(
            videoId = videoId,
            title = details.optString("title"),
            channelId = channelId,
            author = details.optString("author"),
            lengthSeconds = details.optString("lengthSeconds").toLongOrNull() ?: 0L,
            viewCount = details.optString("viewCount").toLongOrNull() ?: -1L,
            year = year,
            formats = formats,
            userAgent = ua,
            clientName = clientName,
            hlsManifestUrl = hlsManifestUrl,
            clientIndex = clientIndex.coerceIn(CLIENTS.indices),
            captions = captions
        )
    }


    // ---------------------------------------------------------------- canal

    /** Contexto opcional (PO token do extractor) para resolveChannel. */
    @Volatile
    private var appContext: Context? = null

    fun initContext(context: Context) {
        appContext = context.applicationContext
        initSession(context)
    }

    /**
     * Resolve @handle / URL / ID / link de vídeo para os dados do canal.
     * 1.3.3: multi-caminho — nunca depende de um só; getText SEM cookie de
     * sessão por padrão (a sessão envenenada da 1.3.2 quebrava aqui); o
     * erro final lista tentativas + causas reais.
     */
    fun resolveChannel(input: ChannelInput): ChannelInfo {
        resetRebootstrapBudget()
        return try {
            when (input) {
                is ChannelInput.ByHandle -> resolveByHandleOrUrl(
                    url = "https://www.youtube.com/${input.handle}",
                    what = "o canal ${input.handle}",
                    fallbackHandle = input.handle
                )
                is ChannelInput.ByUrl -> resolveByHandleOrUrl(
                    url = input.url,
                    what = "esse canal",
                    fallbackHandle = Regex("""youtube\.com/(@[A-Za-z0-9._-]+)""")
                        .find(input.url)?.groupValues?.get(1) ?: ""
                )
                is ChannelInput.ByVideo -> resolveByVideo(input.videoId)
                is ChannelInput.ByChannelId -> resolveByChannelId(input.channelId)
            }
        } catch (e: DownloadException) {
            DownloadLog.log("Adicionar canal falhou: ${e.message}")
            throw e
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            val wrapped = DownloadException(
                "Não consegui achar esse canal (${t.javaClass.simpleName}" +
                    (t.message?.takeIf { it.isNotBlank() }?.let { ": ${it.take(120)}" } ?: "") +
                    "). Tente de novo."
            )
            DownloadLog.log("Adicionar canal falhou: ${wrapped.message}")
            throw wrapped
        }
    }

    /** Executa uma tentativa de canal; registra a causa real se falhar. */
    private fun channelAttempt(
        failures: MutableList<ChannelAttemptFailure>,
        source: String,
        block: () -> ChannelInfo?
    ): ChannelInfo? {
        return try {
            val result = block()
            if (result == null || result.id.isBlank()) {
                failures.add(
                    ChannelAttemptFailure(source, "sem ID do canal na resposta", true)
                )
                null
            } else {
                result
            }
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            val httpCode = (t as? HttpStatusException)?.code
                ?: (t as? DownloadException)?.httpCode ?: 0
            val (reason, retryable) =
                channelFailureReason(httpCode, t.javaClass.simpleName, t.message)
            failures.add(ChannelAttemptFailure(source, reason, retryable))
            DownloadLog.log("Canal: $source falhou ($reason) [${t.javaClass.simpleName}]")
            null
        }
    }

    private fun resolveByHandleOrUrl(
        url: String,
        what: String,
        fallbackHandle: String
    ): ChannelInfo {
        if (!isYouTubeHost(hostOfUrl(url))) {
            throw DownloadException(
                "Esse link não é do YouTube. Cole o @ ou o link de um canal do YouTube.",
                retryable = false
            )
        }
        val failures = ArrayList<ChannelAttemptFailure>()

        // (a) Innertube navigation/resolve_url (cliente WEB, sem cookie).
        channelAttempt(failures, "resolve_url") {
            val id = resolveUrlViaInnertube(url)
                ?: throw DownloadException("resolve_url sem browseId")
            ChannelInfo(id = id, name = "", handle = fallbackHandle)
        }?.let { return completeChannel(it, fallbackHandle, failures) }

        // (b) Página www com UA desktop Firefox, sem cookie.
        channelAttempt(failures, "página www") {
            parseChannelPageOrThrow(
                getText(url, DESKTOP_UA), fallbackHandle = fallbackHandle
            )
        }?.let { return completeChannel(it, fallbackHandle, failures) }

        // (c) Página m.youtube.com com UA mobile, sem cookie.
        val mobileUrl = url.replace("://www.youtube.com", "://m.youtube.com")
            .replace("://youtube.com", "://m.youtube.com")
        channelAttempt(failures, "página m") {
            parseChannelPageOrThrow(
                getText(mobileUrl, WEB_UA), fallbackHandle = fallbackHandle
            )
        }?.let { return completeChannel(it, fallbackHandle, failures) }

        // (d) ChannelInfo.getInfo do extractor.
        channelAttempt(failures, "extrator") {
            NewPipeSupport.fetchChannelInfo(url, appContext)
        }?.let { return completeChannel(it, fallbackHandle, failures) }

        val (message, retryable) = aggregateChannelFailure(what, failures)
        throw DownloadException(message, retryable = retryable)
    }

    private fun resolveByVideo(videoId: String): ChannelInfo {
        val failures = ArrayList<ChannelAttemptFailure>()

        // (a) oEmbed: author_name/author_url, sem cookie.
        var oembedName = ""
        var oembedHandle = ""
        channelAttempt(failures, "oEmbed") {
            val text = getText(
                "https://www.youtube.com/oembed?url=" +
                    "https://www.youtube.com/watch?v=$videoId&format=json",
                DESKTOP_UA
            )
            val parsed = parseOEmbed(text)
                ?: throw DownloadException("oEmbed sem autor")
            oembedName = parsed.name
            oembedHandle = parsed.handle
            if (parsed.id.isBlank()) {
                // Só veio @handle: resolve o ID pelos caminhos de handle,
                // mantendo o nome do oEmbed.
                throw DownloadException("oEmbed só trouxe @handle")
            }
            parsed
        }?.let { return completeChannel(it, it.handle, failures) }

        if (oembedHandle.isNotBlank()) {
            try {
                val byHandle = resolveByHandleOrUrl(
                    url = "https://www.youtube.com/$oembedHandle",
                    what = "o canal $oembedHandle",
                    fallbackHandle = oembedHandle
                )
                return if (isGenericChannelName(byHandle.name)) {
                    byHandle.copy(
                        name = oembedName.takeIf { !isGenericChannelName(it) }
                            ?: byHandle.name
                    )
                } else {
                    byHandle
                }
            } catch (e: DownloadException) {
                failures.add(
                    ChannelAttemptFailure(
                        "handle do oEmbed",
                        shortFailureReason(e.message, e.httpCode),
                        e.retryable
                    )
                )
            }
        }

        // (b) Extractor (com PO token).
        channelAttempt(failures, "extrator") {
            val info = NewPipeSupport.fetchPlayerInfo(videoId, appContext)
            ChannelInfo(
                id = info.channelId,
                name = info.author.takeIf { !isGenericChannelName(it) } ?: oembedName
            )
        }?.let { return completeChannel(it, oembedHandle, failures) }

        // (c) Clientes próprios (fallback, com sessão só no contexto).
        for (clientIndex in CLIENTS.indices.take(3)) {
            val clientName = CLIENTS[clientIndex].name
            channelAttempt(failures, clientName) {
                val player = fetchPlayerRaw(videoId, clientIndex)
                ChannelInfo(
                    id = player.channelId,
                    name = player.author.takeIf { !isGenericChannelName(it) } ?: oembedName
                )
            }?.let { return completeChannel(it, oembedHandle, failures) }
        }

        val (message, retryable) =
            aggregateChannelFailure("o canal desse vídeo", failures)
        throw DownloadException(message, retryable = retryable)
    }

    private fun resolveByChannelId(channelId: String): ChannelInfo {
        val failures = ArrayList<ChannelAttemptFailure>()
        val url = "https://www.youtube.com/channel/$channelId"

        channelAttempt(failures, "página www") {
            parseChannelPageOrThrow(getText(url, DESKTOP_UA), fallbackId = channelId)
        }?.let { return completeChannel(it, it.handle, failures) }

        channelAttempt(failures, "extrator") {
            NewPipeSupport.fetchChannelInfo(url, appContext)
        }?.let { return completeChannel(it, it.handle, failures) }

        channelAttempt(failures, "RSS") {
            val rssName = fetchRssChannelName(channelId)
                ?: throw DownloadException("RSS sem nome do canal")
            ChannelInfo(id = channelId, name = rssName)
        }?.let { return completeChannel(it, it.handle, failures) }

        // Placeholder só como último recurso: o ID já é conhecido/válido.
        DownloadLog.log(
            "Canal $channelId adicionado com nome placeholder; tentativas: " +
                failures.joinToString(" • ") { "${it.source}: ${it.reason}" }
        )
        return ChannelInfo(id = channelId, name = "Canal")
    }

    /**
     * Título genérico de página (inicial/consentimento) NUNCA é nome de
     * canal. 1.3.4: era isso que salvava canais como "Início" — o
     * og:title da página inicial passava como nome válido. Puro/testável.
     */
    fun isGenericChannelName(name: String?): Boolean {
        if (name.isNullOrBlank()) return true
        val normalized = Normalizer.normalize(name.trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .removeSuffix(" - youtube")
            .removeSuffix(" | youtube")
            .trim()
        return normalized in GENERIC_CHANNEL_NAMES
    }

    private val GENERIC_CHANNEL_NAMES = setOf(
        "", "canal", "inicio", "home", "youtube",
        "pagina inicial", "home page", "youtube home"
    )

    /** Precisa buscar o nome real? Genérico ou só o @handle como reserva. */
    fun needsRealChannelName(channel: ChannelInfo): Boolean =
        isGenericChannelName(channel.name) ||
            (channel.handle.isNotBlank() && channel.name == channel.handle)

    /**
     * Nome do canal no RSS: <author><name> do nível do feed (antes das
     * entries), senão o <title> do feed. Genérico = null. Puro/testável.
     */
    fun parseRssChannelName(xml: String): String? {
        val head = xml.substringBefore("<entry>")
        val authorName = Regex(
            """<author>\\s*<name>([^<]+)</name>""", RegexOption.IGNORE_CASE
        ).find(head)?.groupValues?.get(1)?.let { unescapeXml(it).trim() }
        if (!authorName.isNullOrBlank() && !isGenericChannelName(authorName)) {
            return authorName
        }
        val feedTitle = Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
            .find(head)?.groupValues?.get(1)?.let { unescapeXml(it).trim() }
        return feedTitle?.takeIf { it.isNotBlank() && !isGenericChannelName(it) }
    }

    /** Nome real do canal pelo RSS público (sem cookie/sessão). */
    fun fetchRssChannelName(channelId: String): String? {
        val xml = getText(
            "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId",
            DESKTOP_UA
        )
        return parseRssChannelName(xml)
    }

    /**
     * Completa nome/handle/avatar que faltarem, tentando fontes confiáveis
     * em ordem enquanto o nome for genérico: RSS -> página /channel/ID ->
     * extractor -> @handle como nome de exibição. Nome personalizado
     * (customName) nunca é tocado aqui.
     */
    private fun completeChannel(
        channel: ChannelInfo,
        fallbackHandle: String,
        failures: MutableList<ChannelAttemptFailure>
    ): ChannelInfo {
        var result = channel.copy(
            handle = channel.handle.ifBlank { fallbackHandle }
        )
        if (needsRealChannelName(result)) {
            val fromRss = channelAttempt(failures, "nome pelo RSS") {
                val rssName = fetchRssChannelName(result.id)
                    ?: throw DownloadException("RSS sem nome do canal")
                ChannelInfo(id = result.id, name = rssName)
            }
            if (fromRss != null) result = mergeChannel(result, fromRss)
        }
        if (needsRealChannelName(result) ||
            result.handle.isBlank() || result.avatarUrl.isBlank()
        ) {
            val fromPage = channelAttempt(failures, "completar pela página") {
                parseChannelPageOrThrow(
                    getText(
                        "https://www.youtube.com/channel/${result.id}", DESKTOP_UA
                    ),
                    fallbackId = result.id,
                    fallbackHandle = result.handle
                )
            }
            if (fromPage != null) result = mergeChannel(result, fromPage)
        }
        if (needsRealChannelName(result)) {
            val fromExtractor = channelAttempt(failures, "completar pelo extrator") {
                NewPipeSupport.fetchChannelInfo(
                    "https://www.youtube.com/channel/${result.id}", appContext
                )
            }
            if (fromExtractor != null) result = mergeChannel(result, fromExtractor)
        }
        if (needsRealChannelName(result)) {
            // Último recurso: @handle como exibição; sem handle, placeholder
            // que a correção automática tenta de novo ao abrir o Baixar.
            result = result.copy(
                name = result.handle.ifBlank { "Canal" }
            )
        }
        DownloadLog.log(
            "Canal resolvido: ${result.displayName} ${result.handle} (${result.id})"
        )
        return result
    }

    /**
     * Re-resolve nome/handle/avatar de um canal já salvo com nome genérico
     * (correção automática ao abrir o Baixar). Retorna o canal atualizado
     * ou null se nada melhorou. Nome personalizado nunca é sobrescrito.
     */
    fun reResolveChannelName(channel: ChannelInfo): ChannelInfo? {
        if (channel.customName.isNotBlank()) return null
        if (!needsRealChannelName(channel) &&
            channel.handle.isNotBlank() && channel.avatarUrl.isNotBlank()
        ) {
            return null
        }
        val failures = ArrayList<ChannelAttemptFailure>()
        val updated = try {
            completeChannel(channel, channel.handle, failures)
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            DownloadLog.log(
                "Corrigir nome do canal ${channel.id} falhou " +
                    "[${t.javaClass.simpleName}]: ${t.message}"
            )
            return null
        }
        return if (updated != channel &&
            (!needsRealChannelName(updated) ||
                updated.handle != channel.handle ||
                updated.avatarUrl != channel.avatarUrl)
        ) {
            updated.copy(customName = channel.customName)
        } else {
            null
        }
    }

    fun mergeChannel(base: ChannelInfo, extra: ChannelInfo): ChannelInfo =
        ChannelInfo(
            id = base.id,
            name = when {
                !needsRealChannelName(base) -> base.name
                !isGenericChannelName(extra.name) &&
                    extra.name != extra.handle -> extra.name
                else -> base.name
            },
            handle = base.handle.ifBlank { extra.handle },
            avatarUrl = base.avatarUrl.ifBlank { extra.avatarUrl },
            customName = base.customName
        )

    /** POST youtubei/v1/navigation/resolve_url (WEB, sem cookie) -> channelId. */
    private fun resolveUrlViaInnertube(url: String): String? {
        val webClient = JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", WEB_CLIENT_VERSION)
            .put("hl", "pt-BR")
            .put("gl", "BR")
        if (sessionVisitorData.isNotBlank() && sessionIsFresh()) {
            webClient.put("visitorData", sessionVisitorData)
        }
        val body = JSONObject()
            .put("context", JSONObject().put("client", webClient))
            .put("url", url)
        val headers = LinkedHashMap<String, String>()
        headers["X-YouTube-Client-Name"] = "1"
        headers["X-YouTube-Client-Version"] = WEB_CLIENT_VERSION
        headers["Origin"] = "https://www.youtube.com"
        val json = postJson(
            "https://www.youtube.com/youtubei/v1/navigation/resolve_url" +
                "?key=$WEB_KEY&prettyPrint=false",
            body, DESKTOP_UA, headers
        )
        return parseResolveUrlResponse(json)
    }

    /**
     * Extrai o channelId da resposta do resolve_url
     * (endpoint.browseEndpoint.browseId / channelId). Puro/testável.
     */
    fun parseResolveUrlResponse(json: JSONObject): String? {
        var found: String? = null
        walk(json) { obj ->
            if (found != null) return@walk
            val browse = obj.optJSONObject("browseEndpoint")
            val browseId = browse?.optString("browseId") ?: ""
            if (Regex("""^UC[A-Za-z0-9_-]{20,}$""").matches(browseId)) {
                found = browseId
                return@walk
            }
            val channelId = obj.optString("channelId")
            if (Regex("""^UC[A-Za-z0-9_-]{20,}$""").matches(channelId)) {
                found = channelId
            }
        }
        return found
    }

    /**
     * oEmbed -> ChannelInfo (id pode vir vazio se author_url for /@handle).
     * Puro/testável.
     */
    fun parseOEmbed(jsonText: String): ChannelInfo? {
        val json = try {
            JSONObject(jsonText)
        } catch (t: Throwable) {
            return null
        }
        val name = json.optString("author_name")
            .takeIf { !isGenericChannelName(it) } ?: ""
        val authorUrl = json.optString("author_url")
        if (name.isBlank() && authorUrl.isBlank()) return null
        val id = Regex("""youtube\.com/channel/(UC[A-Za-z0-9_-]{20,})""")
            .find(authorUrl)?.groupValues?.get(1) ?: ""
        val handle = Regex("""youtube\.com/(@[A-Za-z0-9._-]+)""")
            .find(authorUrl)?.groupValues?.get(1) ?: ""
        return ChannelInfo(id = id, name = name, handle = handle)
    }

    private fun parseChannelPageOrThrow(
        html: String,
        fallbackId: String = "",
        fallbackHandle: String = ""
    ): ChannelInfo {
        return parseChannelPage(html, fallbackId, fallbackHandle)
            ?: throw DownloadException(
                if (isConsentOrBotPage(html)) {
                    "página de consentimento/bot check"
                } else {
                    "página sem dados do canal"
                }
            )
    }

    /** Página de consentimento/bot (sem ytInitialData/externalId)? Puro. */
    fun isConsentOrBotPage(html: String): Boolean {
        if (html.contains("ytInitialData") || html.contains("\"externalId\"")) {
            return false
        }
        val lower = html.lowercase()
        return lower.contains("consent.youtube") ||
            lower.contains("before you continue") ||
            lower.contains("antes de continuar") ||
            lower.contains("unusual traffic") ||
            lower.contains("tráfego incomum") ||
            lower.contains("captcha") ||
            lower.contains("sign in to confirm") ||
            lower.contains("faça login para confirmar")
    }

    /**
     * Extrai channelId/nome/handle/avatar do HTML da página do canal.
     * Prioriza channelMetadataRenderer/externalId. Página de
     * consentimento/bot (sem ytInitialData/externalId) retorna null —
     * é falha daquele caminho, não "canal não existe". Nome ausente volta
     * vazio (quem chama completa); placeholder só no último recurso.
     */
    fun parseChannelPage(
        html: String,
        fallbackId: String = "",
        fallbackHandle: String = ""
    ): ChannelInfo? {
        if (isConsentOrBotPage(html)) return null
        val metaStart = html.indexOf("channelMetadataRenderer")
        val metaSlice = if (metaStart >= 0) {
            html.substring(metaStart, minOf(html.length, metaStart + 6000))
        } else {
            ""
        }
        val id = Regex(""""externalId"\s*:\s*"(UC[A-Za-z0-9_-]{20,})"""")
            .find(metaSlice)?.groupValues?.get(1)
            ?: Regex(""""externalId"\s*:\s*"(UC[A-Za-z0-9_-]{20,})"""")
                .find(html)?.groupValues?.get(1)
            ?: Regex(""""channelId"\s*:\s*"(UC[A-Za-z0-9_-]{20,})"""")
                .find(html)?.groupValues?.get(1)
            ?: fallbackId.ifBlank { null }
            ?: return null

        // Nome: renderers do ytInitialData primeiro; og:title só se não
        // for genérico ("Início" da página inicial NÃO é nome de canal).
        var name = ""
        if (metaSlice.isNotEmpty()) {
            name = Regex(""""title"\s*:\s*"((?:[^"\\]|\\.)*)"""")
                .find(metaSlice)?.groupValues?.get(1)?.let { unescapeJson(it) } ?: ""
        }
        if (isGenericChannelName(name)) {
            name = rendererTitle(html, "c4TabbedHeaderRenderer") ?: ""
        }
        if (isGenericChannelName(name)) {
            name = rendererTitle(html, "pageHeaderRenderer") ?: ""
        }
        if (isGenericChannelName(name)) {
            val ogTitle = Regex("""<meta property="og:title" content="([^"]+)"""")
                .find(html)?.groupValues?.get(1)?.let { unescapeXml(it) } ?: ""
            name = if (isGenericChannelName(ogTitle)) "" else ogTitle
        }

        var handle = Regex(""""vanityChannelUrl"\s*:\s*"[^"]*youtube\.com/(@[A-Za-z0-9._-]+)"""")
            .find(html)?.groupValues?.get(1)
            ?: Regex("""<link rel="canonical" href="[^"]*youtube\.com/(@[A-Za-z0-9._-]+)"""")
                .find(html)?.groupValues?.get(1)
            ?: fallbackHandle
        if (handle.isNotBlank() && !handle.startsWith("@")) handle = "@$handle"

        var avatar = ""
        if (metaSlice.isNotEmpty()) {
            avatar = Regex(""""url"\s*:\s*"(https://yt3\.[^"]+)"""")
                .find(metaSlice)?.groupValues?.get(1)?.let { unescapeJson(it) } ?: ""
        }
        if (avatar.isBlank()) {
            avatar = Regex("""<meta property="og:image" content="([^"]+)"""")
                .find(html)?.groupValues?.get(1)?.let { unescapeXml(it) } ?: ""
        }
        return ChannelInfo(id = id, name = name, handle = handle, avatarUrl = avatar)
    }

    /**
     * Título de um renderer do ytInitialData (c4TabbedHeaderRenderer:
     * "title":"Nome"; pageHeaderRenderer: "title":{"content":"Nome"} ou
     * simpleText/runs). Genérico = null. Puro/testável via parseChannelPage.
     */
    fun rendererTitle(html: String, renderer: String): String? {
        val start = html.indexOf(renderer)
        if (start < 0) return null
        val slice = html.substring(start, minOf(html.length, start + 8000))
        val patterns = listOf(
            Regex(""""title"\s*:\s*\{\s*"content"\s*:\s*"((?:[^"\\]|\\.)*)""""),
            Regex(""""title"\s*:\s*\{\s*"simpleText"\s*:\s*"((?:[^"\\]|\\.)*)""""),
            Regex(""""title"\s*:\s*"((?:[^"\\]|\\.)*)"""")
        )
        for (pattern in patterns) {
            val candidate = pattern.find(slice)?.groupValues?.get(1)
                ?.let { unescapeJson(it).trim() }
            if (!candidate.isNullOrBlank() && !isGenericChannelName(candidate)) {
                return candidate
            }
        }
        return null
    }

    private fun unescapeJson(s: String): String {
        return try {
            JSONObject("{\"v\":\"$s\"}").optString("v")
        } catch (t: Throwable) {
            s.replace("\\u0026", "&").replace("\\/", "/")
        }
    }

    // ---------------------------------------------------------------- download

    /** URL fresca buscada no meio do download (outro cliente), com o total dela. */
    data class RefreshedUrl(val url: String, val userAgent: String, val totalBytes: Long = 0L)

    /** Offset do probe anti-403: 1 byte além de 1 MiB (ou o último byte). Puro. */
    fun probeOffset(totalBytes: Long): Long = when {
        totalBytes > 1024L * 1024L + 1 -> 1024L * 1024L
        totalBytes > 0 -> totalBytes - 1
        else -> 1024L * 1024L
    }

    /** 206/200 = liberado; 416 com total desconhecido = arquivo menor que o offset. Puro. */
    fun probePassed(httpCode: Int, totalBytes: Long): Boolean =
        httpCode == HttpURLConnection.HTTP_PARTIAL ||
            httpCode == HttpURLConnection.HTTP_OK ||
            (httpCode == 416 && totalBytes <= 0L)

    /**
     * Probe anti-403: pede 1 byte além de 1 MiB. Clientes gated por PO token
     * servem o começo e recusam (403) daí em diante; melhor descobrir antes
     * de baixar o arquivo inteiro. Retorna o código HTTP; -1 = offline/sem
     * conexão (distinto de 403 — não é recusa do servidor).
     */
    fun probeUrl(url: String, userAgent: String, totalBytes: Long): Int {
        val offset = probeOffset(totalBytes)
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(url, userAgent)
            conn.setRequestProperty("Range", "bytes=$offset-$offset")
            conn.setRequestProperty("Accept-Encoding", "identity")
            val code = conn.responseCode
            try { conn.inputStream?.close() } catch (t: Throwable) { }
            try { conn.errorStream?.close() } catch (t: Throwable) { }
            code
        } catch (t: Throwable) {
            -1
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Baixa em chunks Range de no máximo 1 MiB (GET completo retorna 403 no
     * googlevideo). 1.3.3: RandomAccessFile com truncar/seek no retry de
     * chunk — bytes parciais de uma tentativa que falhou NUNCA são anexados
     * (era a corrupção silenciosa). Se um chunk falhar, reduz para 256 KiB;
     * se continuar, busca URL fresca via [urlRefresher] (1 extração por
     * chamada do refresher) e só retoma do mesmo ponto se o contentLength
     * for o mesmo; senão reinicia do zero truncando.
     *
     * 1.11.0 (50): [startPos] retoma de um parcial persistente válido
     * (0 < startPos <= total e arquivo com pelo menos startPos bytes):
     * sem truncar, continua do ponto onde parou. Parcial maior que o
     * total, total desconhecido ou arquivo menor que o startPos =
     * recomeça do zero (não dá para confiar nos bytes).
     */
    fun downloadInChunks(
        url: String,
        userAgent: String,
        dest: File,
        totalBytes: Long,
        isCancelled: () -> Boolean,
        urlRefresher: (() -> RefreshedUrl?)? = null,
        startPos: Long = 0,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) {
        var currentUrl = url
        var currentUa = userAgent
        var chunkSize = 1024L * 1024L
        var total = totalBytes
        var refreshes = 0
        dest.parentFile?.mkdirs()
        val existingLength = if (dest.exists()) dest.length() else 0L
        var pos = if (startPos > 0 && total > 0 && startPos <= total &&
            existingLength >= startPos
        ) {
            startPos
        } else {
            0L
        }
        if (pos > 0) {
            DownloadLog.log(
                "Download: retomando parcial em $pos de $total bytes."
            )
        }
        try {
        RandomAccessFile(dest, "rw").use { raf ->
            // Trunca só o excedente/inválido; parcial válido fica intacto.
            if (raf.length() != pos) raf.setLength(pos)
            if (pos > 0 && total > 0) onProgress(pos, total)
            while (total <= 0 || pos < total) {
                if (isCancelled()) throw CancelledException()
                val end = if (total > 0) minOf(pos + chunkSize - 1, total - 1)
                else pos + chunkSize - 1
                try {
                    raf.seek(pos)
                    val written = downloadChunk(
                        currentUrl, currentUa, pos, end, raf, isCancelled
                    )
                    if (written <= 0L) {
                        if (total > 0 && pos < total) {
                            throw DownloadException(
                                "O servidor parou de enviar no meio do download. Tente de novo."
                            )
                        }
                        break
                    }
                    pos += written
                    // Garante que o arquivo tem exatamente pos bytes (sem lixo).
                    if (raf.length() != pos) raf.setLength(pos)
                    if (total > 0) onProgress(pos, total)
                    if (written < (end - (pos - written) + 1) && total <= 0) break
                } catch (e: CancelledException) {
                    throw e
                } catch (e: Exception) {
                    // 2.16.2: armazenamento cheio não é falha de
                    // conexão — sem reduzir chunk, sem refresh em
                    // cascata e sem retry de rede; mensagem própria.
                    if (isNoSpaceFailure(e, dest)) {
                        throw DownloadException(
                            "Sem espaço no celular para baixar. " +
                                "Libere espaço e tente de novo.",
                            retryable = false
                        )
                    }
                    // Descarta qualquer byte parcial desta tentativa.
                    try {
                        raf.setLength(pos)
                        raf.seek(pos)
                    } catch (t: Throwable) {
                        // segue: o seek do próximo chunk corrige a posição
                    }
                    if (chunkSize > 256L * 1024L) {
                        chunkSize = 256L * 1024L
                        continue
                    }
                    if (isCancelled()) throw CancelledException()
                    // 2.6.0: respiro curto e crescente antes de
                    // re-extrair a URL (cada refresh é uma extração
                    // completa); evita martelar o servidor em falha
                    // seguida e economiza bateria/rede.
                    if (refreshes > 0) {
                        try {
                            Thread.sleep(
                                (400L * refreshes).coerceAtMost(2_000L)
                            )
                        } catch (ie: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw CancelledException()
                        }
                    }
                    if (isCancelled()) throw CancelledException()
                    // URL expirada/recusada: busca uma URL fresca e retoma.
                    val refreshed = if (refreshes < 8) {
                        try {
                            urlRefresher?.invoke()
                        } catch (ce: CancelledException) {
                            throw ce
                        } catch (t: Throwable) {
                            null
                        }
                    } else {
                        null
                    }
                    if (refreshed != null) {
                        refreshes++
                        currentUrl = refreshed.url
                        currentUa = refreshed.userAgent
                        when {
                            refreshed.totalBytes > 0 && total > 0 &&
                                refreshed.totalBytes != total -> {
                                // Outro tamanho = outro arquivo: reinicia do zero.
                                DownloadLog.log(
                                    "Download: URL fresca com tamanho diferente " +
                                        "(${refreshed.totalBytes} vs $total); reiniciando do zero."
                                )
                                pos = 0L
                                total = refreshed.totalBytes
                                raf.setLength(0)
                                raf.seek(0)
                            }
                            refreshed.totalBytes > 0 && total <= 0 -> {
                                if (refreshed.totalBytes < pos) {
                                    pos = 0L
                                    raf.setLength(0)
                                    raf.seek(0)
                                }
                                total = refreshed.totalBytes
                            }
                        }
                        chunkSize = 1024L * 1024L
                        continue
                    }
                    throw when (e) {
                        is DownloadException -> e
                        is IOException -> DownloadException(
                            "Falha de conexão durante o download. Confira a internet e tente de novo. " +
                                "[${e.javaClass.simpleName}]"
                        )
                        else -> DownloadException(
                            "Falha durante o download (${e.javaClass.simpleName}). Tente de novo."
                        )
                    }
                }
            }
            if (raf.length() != pos) raf.setLength(pos)
        }
        } catch (e: DownloadException) {
            throw e
        } catch (e: CancelledException) {
            throw e
        } catch (e: IOException) {
            if (isNoSpaceFailure(e, dest)) {
                throw DownloadException(
                    "Sem espaço no celular para baixar. " +
                        "Libere espaço e tente de novo.",
                    retryable = false
                )
            }
            throw e
        }
        if (total > 0 && pos < total) {
            throw DownloadException("O download terminou incompleto. Tente de novo.")
        }
        if (dest.length() == 0L) {
            throw DownloadException("O download veio vazio. Tente de novo.")
        }
    }

    /**
     * Falta de espaço (ENOSPC): mensagem da exceção (ou da causa)
     * com "No space"/ENOSPC, ou StatFs do destino sem bytes
     * livres diante de um IOException de escrita.
     */
    private fun isNoSpaceFailure(t: Throwable, dest: File): Boolean {
        var current: Throwable? = t
        while (current != null) {
            val msg = (current.message ?: "").lowercase()
            if (msg.contains("no space") || msg.contains("enospc") ||
                msg.contains("sem espaço")
            ) {
                return true
            }
            current = current.cause
        }
        if (t !is IOException) return false
        return try {
            val path = dest.parentFile?.absolutePath ?: dest.absolutePath
            StatFs(path).availableBytes <= 0L
        } catch (ignored: Throwable) {
            false
        }
    }

    private fun downloadChunk(
        url: String,
        userAgent: String,
        start: Long,
        end: Long,
        raf: RandomAccessFile,
        isCancelled: () -> Boolean
    ): Long {
        var conn: HttpURLConnection? = null
        try {
            conn = openConnection(url, userAgent)
            conn.setRequestProperty("Range", "bytes=$start-$end")
            conn.setRequestProperty("Accept-Encoding", "identity")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_PARTIAL &&
                code != HttpURLConnection.HTTP_OK
            ) {
                try { conn.errorStream?.close() } catch (t: Throwable) { }
                throw DownloadException(
                    "O servidor recusou o download (erro $code). Tente de novo.",
                    httpCode = code
                )
            }
            if (code == HttpURLConnection.HTTP_OK && start > 0) {
                throw DownloadException(
                    "O servidor não aceitou baixar em partes. Tente de novo."
                )
            }
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                val range = parseContentRange(conn.getHeaderField("Content-Range"))
                if (range != null && range.start != start) {
                    throw DownloadException(
                        "O servidor enviou o trecho errado do arquivo " +
                            "(Content-Range ${range.start}, esperado $start). Tente de novo."
                    )
                }
            }
            // Nunca escreve além do trecho pedido (anti-corrupção).
            val expected = end - start + 1
            var written = 0L
            conn.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (written < expected) {
                    if (isCancelled()) throw CancelledException()
                    val toRead = minOf(buffer.size.toLong(), expected - written).toInt()
                    val read = input.read(buffer, 0, toRead)
                    if (read < 0) break
                    raf.write(buffer, 0, read)
                    written += read
                }
            }
            return written
        } finally {
            conn?.disconnect()
        }
    }

    fun downloadBytes(url: String, userAgent: String = WEB_UA): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(url, userAgent)
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                try { conn.errorStream?.close() } catch (t: Throwable) { }
                null
            } else {
                val bytes = conn.inputStream.use { it.readBytes() }
                if (bytes.size < 1024) null else bytes
            }
        } catch (t: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    // ---------------------------------------------------------------- http

    private fun openConnection(url: String, userAgent: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", userAgent)
        return conn
    }

    private fun postJson(
        url: String,
        body: JSONObject,
        userAgent: String,
        headers: Map<String, String> = emptyMap()
    ): JSONObject {
        var conn: HttpURLConnection? = null
        try {
            conn = openConnection(url, userAgent)
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            for ((k, v) in headers) {
                // Cookie só para host do YouTube, sempre.
                if (k.equals("Cookie", ignoreCase = true) &&
                    !isYouTubeHost(hostOfUrl(url))
                ) continue
                conn.setRequestProperty(k, v)
            }
            conn.setRequestProperty("Accept-Encoding", "identity")
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw DownloadException(
                    "O YouTube respondeu com erro $code. Tente de novo em instantes.",
                    httpCode = code
                )
            }
            return try {
                JSONObject(text)
            } catch (e: org.json.JSONException) {
                throw DownloadException(
                    "O YouTube devolveu uma resposta que não consegui ler " +
                        "(${e.javaClass.simpleName}). Tente de novo."
                )
            }
        } catch (e: DownloadException) {
            throw e
        } catch (e: IOException) {
            throw DownloadException(
                "Sem conexão com o YouTube. Confira sua internet e tente de novo. " +
                    "[${e.javaClass.simpleName}]"
            )
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            throw DownloadException(
                "Falha ao falar com o YouTube (${t.javaClass.simpleName}). Tente de novo."
            )
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * GET de texto SEM cookie de sessão por padrão (1.3.3 — era a causa da
     * regressão de adicionar canal). Cookie só se passado explicitamente
     * E o host for do YouTube (validado antes de enviar).
     */
    private fun getText(
        url: String,
        userAgent: String,
        cookieHeader: String = ""
    ): String {
        var conn: HttpURLConnection? = null
        try {
            conn = openConnection(url, userAgent)
            if (cookieHeader.isNotBlank() && isYouTubeHost(hostOfUrl(url))) {
                conn.setRequestProperty("Cookie", cookieHeader)
            }
            conn.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                try { conn.errorStream?.close() } catch (t: Throwable) { }
                throw HttpStatusException(code)
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * channelId a partir da página de um canal (URL /@handle, /c/ etc.),
     * sem cookie de sessão. Usado quando o NewPipeExtractor devolve
     * uploaderUrl sem o ID. Retorna "" se não conseguir.
     */
    fun resolveChannelIdFromPage(url: String): String {
        if (!isYouTubeHost(hostOfUrl(url))) return ""
        return try {
            parseChannelPage(getText(url, DESKTOP_UA))?.id ?: ""
        } catch (t: Throwable) {
            ""
        }
    }

    // ---------------------------------------------------------------- util

    /**
     * Walk recursivo com limite de profundidade e de nós (resposta gigante/
     * maliciosa não trava nem estoura a pilha).
     */
    private fun walk(node: Any?, visit: (JSONObject) -> Unit) {
        val budget = intArrayOf(200_000)
        walkLimited(node, 0, budget, visit)
    }

    private fun walkLimited(
        node: Any?,
        depth: Int,
        budget: IntArray,
        visit: (JSONObject) -> Unit
    ) {
        if (depth > 64 || budget[0] <= 0) return
        budget[0]--
        when (node) {
            is JSONObject -> {
                visit(node)
                val keys = node.keys()
                while (keys.hasNext()) {
                    walkLimited(node.opt(keys.next()), depth + 1, budget, visit)
                }
            }
            is JSONArray -> for (i in 0 until node.length()) {
                walkLimited(node.opt(i), depth + 1, budget, visit)
            }
        }
    }

    private fun unescapeXml(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&amp;", "&")

    private fun parseIso(raw: String): Long {
        if (raw.isBlank()) return 0L
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        for (p in patterns) {
            try {
                val fmt = SimpleDateFormat(p, Locale.US)
                fmt.timeZone = TimeZone.getTimeZone("UTC")
                return fmt.parse(raw)?.time ?: 0L
            } catch (t: Throwable) {
                // tenta o próximo formato
            }
        }
        return 0L
    }
}

/** Erro HTTP com código (para a causa real nas tentativas de canal). */
class HttpStatusException(val code: Int) : IOException("HTTP $code")
