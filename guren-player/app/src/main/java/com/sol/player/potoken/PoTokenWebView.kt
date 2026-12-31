package com.sol.player.potoken

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/*
 * Portado do NewPipe (org.schabi.newpipe.util.potoken.PoTokenWebView),
 * GPL-3.0 — https://github.com/TeamNewPipe/NewPipe
 * Adaptações Sol Player 1.3.3 (sem RxJava/AndroidX/Okio):
 *  - latches + executor no lugar de Single/CompositeDisposable;
 *  - requisições BotGuard com HttpURLConnection (no lugar do DownloaderImpl);
 *  - WebView criada na main thread com applicationContext;
 *  - timeouts: inicialização ~30s, generate ~15s;
 *  - safe browsing desligado via API do framework (API 26+), sem AndroidX;
 *  - requisições de token chaveadas por id único (o original usava o
 *    identifier, que colide se o mesmo id for pedido em paralelo).
 * O asset po_token.html também veio do NewPipe (GPL-3.0).
 */
class PoTokenWebView private constructor(context: Context) : PoTokenGenerator {

    private val appContext: Context = context.applicationContext

    // Criada na main thread em newPoTokenGenerator().
    private lateinit var webView: WebView

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sol-potoken").apply { isDaemon = true }
    }

    private val initLatch = CountDownLatch(1)

    @Volatile
    private var initError: Throwable? = null

    @Volatile
    private var expirationInstant: Instant = Instant.EPOCH

    @Volatile
    private var closed = false

    private class PendingToken {
        val latch = CountDownLatch(1)

        @Volatile
        var result: String? = null

        @Volatile
        var error: Throwable? = null
    }

    private val pendingTokens = ConcurrentHashMap<Long, PendingToken>()
    private val nextRequestId = AtomicLong(1)

    //region Initialization

    /** Deve rodar na main thread. */
    private fun createWebViewOnMainThread() {
        webView = WebView(appContext)
        val webViewSettings = webView.settings
        //noinspection SetJavaScriptEnabled we want to use JavaScript!
        webViewSettings.javaScriptEnabled = true
        try {
            // Equivalente ao WebSettingsCompat.setSafeBrowsingEnabled(false)
            // do original; API do framework desde a API 26.
            webViewSettings.safeBrowsingEnabled = false
        } catch (t: Throwable) {
            // WebView antiga/sem suporte: segue sem desligar.
        }
        webViewSettings.userAgentString = USER_AGENT
        webViewSettings.blockNetworkLoads = true // the WebView does not need internet access

        // so that we can run async functions and get back the result
        webView.addJavascriptInterface(this, JS_INTERFACE)

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.message().contains("Uncaught")) {
                    // There should not be any uncaught errors while executing the code, because
                    // everything that can fail is guarded by try-catch. Therefore, this likely
                    // indicates that there was a syntax error in the code, i.e. the WebView only
                    // supports a really old version of JS.
                    val fmt = "\"${m.message()}\", source: ${m.sourceId()} (${m.lineNumber()})"
                    val exception = BadWebViewException(fmt)
                    Log.e(TAG, "This WebView implementation is broken: $fmt")
                    onInitializationErrorCloseAndCancel(exception)
                    failAllPendingTokens(exception)
                }
                return super.onConsoleMessage(m)
            }
        }
    }

    /**
     * Must be called right after instantiating [PoTokenWebView] to perform the actual
     * initialization. This will asynchronously go through all the steps needed to load BotGuard,
     * run it, and obtain an `integrityToken`.
     */
    private fun loadHtmlAndObtainBotguard() {
        val html = try {
            appContext.assets.open("po_token.html").bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            onInitializationErrorCloseAndCancel(
                PoTokenException("Could not read po_token.html asset: ${t.javaClass.simpleName}")
            )
            return
        }
        runOnMainThread {
            try {
                webView.loadDataWithBaseURL(
                    "https://www.youtube.com",
                    html.replaceFirst(
                        "</script>",
                        // calls downloadAndRunBotguard() when the page has finished loading
                        "\n$JS_INTERFACE.downloadAndRunBotguard()</script>"
                    ),
                    "text/html",
                    "utf-8",
                    null
                )
            } catch (t: Throwable) {
                onInitializationErrorCloseAndCancel(t)
            }
        }
    }

    /**
     * Called during initialization by the JavaScript snippet appended to the HTML page content in
     * [loadHtmlAndObtainBotguard] after the WebView content has been loaded.
     */
    @JavascriptInterface
    fun downloadAndRunBotguard() {
        makeBotguardServiceRequest(
            "https://www.youtube.com/api/jnn/v1/Create",
            "[ \"$REQUEST_KEY\" ]"
        ) { responseBody ->
            val parsedChallengeData = parseChallengeData(responseBody)
            runOnMainThread {
                webView.evaluateJavascript(
                    """try {
                        data = $parsedChallengeData
                        runBotGuard(data).then(function (result) {
                            this.webPoSignalOutput = result.webPoSignalOutput
                            $JS_INTERFACE.onRunBotguardResult(result.botguardResponse)
                        }, function (error) {
                            $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                        })
                    } catch (error) {
                        $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                    }""",
                    null
                )
            }
        }
    }

    /**
     * Called during initialization by the JavaScript snippets from either
     * [downloadAndRunBotguard] or [onRunBotguardResult].
     */
    @JavascriptInterface
    fun onJsInitializationError(error: String) {
        onInitializationErrorCloseAndCancel(buildExceptionForJsError(error))
    }

    /**
     * Called during initialization by the JavaScript snippet from [downloadAndRunBotguard] after
     * obtaining the BotGuard execution output [botguardResponse].
     */
    @JavascriptInterface
    fun onRunBotguardResult(botguardResponse: String) {
        makeBotguardServiceRequest(
            "https://www.youtube.com/api/jnn/v1/GenerateIT",
            "[ \"$REQUEST_KEY\", \"$botguardResponse\" ]"
        ) { responseBody ->
            val (integrityToken, expirationTimeInSeconds) =
                parseIntegrityTokenData(responseBody)

            // leave 10 minutes of margin just to be sure
            expirationInstant = Instant.now().plusSeconds(expirationTimeInSeconds - 600)

            runOnMainThread {
                webView.evaluateJavascript(
                    "this.integrityToken = $integrityToken"
                ) {
                    initLatch.countDown()
                }
            }
        }
    }
    //endregion

    //region Obtaining poTokens

    override fun generatePoToken(identifier: String): String {
        if (closed) throw PoTokenException("PoTokenWebView already closed")
        val requestId = nextRequestId.getAndIncrement()
        val pending = PendingToken()
        pendingTokens[requestId] = pending
        val posted = runOnMainThread {
            try {
                val u8Identifier = stringToU8(identifier)
                webView.evaluateJavascript(
                    """try {
                            u8Identifier = $u8Identifier
                            poTokenU8 = obtainPoToken(webPoSignalOutput, integrityToken, u8Identifier)
                            poTokenU8String = ""
                            for (i = 0; i < poTokenU8.length; i++) {
                                if (i != 0) poTokenU8String += ","
                                poTokenU8String += poTokenU8[i]
                            }
                            $JS_INTERFACE.onObtainPoTokenResult($requestId, poTokenU8String)
                        } catch (error) {
                            $JS_INTERFACE.onObtainPoTokenError($requestId, error + "\n" + error.stack)
                        }"""
                ) {}
            } catch (t: Throwable) {
                completePending(requestId, null, t)
            }
        }
        if (!posted) {
            pendingTokens.remove(requestId)
            throw PoTokenException("Could not run on main thread")
        }
        val finished = try {
            pending.latch.await(GENERATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            pendingTokens.remove(requestId)
            throw PoTokenException("Interrupted while generating poToken")
        }
        if (!finished) {
            pendingTokens.remove(requestId)
            throw PoTokenException(
                "Timeout (${GENERATE_TIMEOUT_SECONDS}s) generating poToken"
            )
        }
        pending.error?.let { throw it }
        return pending.result
            ?: throw PoTokenException("Empty poToken result")
    }

    /**
     * Called by the JavaScript snippet from [generatePoToken] when an error occurs in calling the
     * JavaScript `obtainPoToken()` function.
     */
    @JavascriptInterface
    fun onObtainPoTokenError(requestId: Long, error: String) {
        completePending(requestId, null, buildExceptionForJsError(error))
    }

    /**
     * Called by the JavaScript snippet from [generatePoToken] with the result of the JavaScript
     * `obtainPoToken()` function.
     */
    @JavascriptInterface
    fun onObtainPoTokenResult(requestId: Long, poTokenU8: String) {
        val poToken = try {
            u8ToBase64(poTokenU8)
        } catch (t: Throwable) {
            completePending(requestId, null, t)
            return
        }
        completePending(requestId, poToken, null)
    }

    private fun completePending(requestId: Long, result: String?, error: Throwable?) {
        val pending = pendingTokens.remove(requestId) ?: return
        pending.result = result
        pending.error = error
        pending.latch.countDown()
    }

    private fun failAllPendingTokens(error: Throwable) {
        for (id in pendingTokens.keys.toList()) {
            completePending(id, null, error)
        }
    }

    override fun isExpired(): Boolean {
        return Instant.now().isAfter(expirationInstant)
    }
    //endregion

    //region Utils

    /**
     * Makes a POST request to [url] with the given [data] by setting the correct headers. Calls
     * [onInitializationErrorCloseAndCancel] in case of any network errors and also if the response
     * does not have HTTP code 200, therefore this is supposed to be used only during
     * initialization. Calls [handleResponseBody] with the response body if the response is
     * successful. The request is performed in the background.
     */
    private fun makeBotguardServiceRequest(
        url: String,
        data: String,
        handleResponseBody: (String) -> Unit
    ) {
        ioExecutor.execute {
            try {
                val (code, body) = postBotguard(url, data)
                if (code != 200) {
                    onInitializationErrorCloseAndCancel(
                        PoTokenException("Invalid response code: $code")
                    )
                    return@execute
                }
                handleResponseBody(body)
            } catch (t: Throwable) {
                onInitializationErrorCloseAndCancel(t)
            }
        }
    }

    private fun postBotguard(url: String, data: String): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.doOutput = true
            // Mesmos headers do DownloaderImpl do NewPipe nesta chamada.
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Content-Type", "application/json+protobuf")
            conn.setRequestProperty("x-goog-api-key", GOOGLE_API_KEY)
            conn.setRequestProperty("x-user-agent", "grpc-web-javascript/0.1")
            val bytes = data.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return code to body
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Handles any error happening during initialization, releasing resources and signalling
     * the waiting [newPoTokenGenerator] call.
     */
    private fun onInitializationErrorCloseAndCancel(error: Throwable) {
        if (initLatch.count > 0) {
            initError = error
            initLatch.countDown()
        }
        close()
    }

    /**
     * Releases all [webView] resources. Pode ser chamado de qualquer thread;
     * o destroy da WebView roda na main thread.
     */
    override fun close() {
        if (closed) return
        closed = true
        ioExecutor.shutdownNow()
        runOnMainThread {
            try {
                if (::webView.isInitialized) {
                    webView.clearHistory()
                    // clears RAM cache and disk cache (globally for all WebViews)
                    webView.clearCache(true)
                    // ensures that the WebView isn't doing anything when destroying it
                    webView.loadUrl("about:blank")
                    webView.onPause()
                    webView.removeAllViews()
                    webView.destroy()
                }
            } catch (t: Throwable) {
                // WebView já destruída/quebrada: nada a fazer.
            }
        }
    }

    private fun runOnMainThread(runnable: Runnable): Boolean {
        return if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run()
            true
        } else {
            Handler(Looper.getMainLooper()).post(runnable)
        }
    }
    //endregion

    companion object : PoTokenGenerator.Factory {
        private val TAG = PoTokenWebView::class.simpleName

        private const val INIT_TIMEOUT_SECONDS = 30L
        private const val GENERATE_TIMEOUT_SECONDS = 15L

        // Public API key used by BotGuard, which has been got by looking at BotGuard requests
        private const val GOOGLE_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
        private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.3"
        private const val JS_INTERFACE = "PoTokenWebView"

        /**
         * Bloqueante: cria a WebView na main thread, carrega o BotGuard e
         * espera a inicialização (timeout ~30s). Nunca chamar na main thread.
         */
        override fun newPoTokenGenerator(context: Context): PoTokenGenerator {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                throw PoTokenException("newPoTokenGenerator must not run on the main thread")
            }
            val generator = PoTokenWebView(context.applicationContext)
            val createdLatch = CountDownLatch(1)

            val createError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            val posted = Handler(Looper.getMainLooper()).post {
                try {
                    generator.createWebViewOnMainThread()
                } catch (t: Throwable) {
                    // WebView do sistema quebrada/ausente.
                    createError.set(BadWebViewException(
                        "Could not create WebView: ${t.javaClass.simpleName}: ${t.message}"
                    ))
                } finally {
                    createdLatch.countDown()
                }
            }
            if (!posted) throw PoTokenException("Could not run on main thread")
            if (!createdLatch.await(INIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                generator.close()
                throw PoTokenException(
                    "Timeout (${INIT_TIMEOUT_SECONDS}s) creating WebView"
                )
            }
            createError.get()?.let {
                generator.close()
                throw it
            }

            generator.loadHtmlAndObtainBotguard()
            val finished = try {
                generator.initLatch.await(INIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                generator.close()
                throw PoTokenException("Interrupted while initializing poToken generator")
            }
            if (!finished) {
                generator.close()
                throw PoTokenException(
                    "Timeout (${INIT_TIMEOUT_SECONDS}s) initializing poToken generator"
                )
            }
            generator.initError?.let { error ->
                generator.close()
                throw error
            }
            if (generator.closed) {
                throw PoTokenException("PoToken generator closed during initialization")
            }
            return generator
        }
    }
}
