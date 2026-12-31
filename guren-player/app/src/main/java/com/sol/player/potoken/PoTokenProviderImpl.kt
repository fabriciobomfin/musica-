package com.sol.player.potoken

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.InnertubeClientRequestInfo
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper

/*
 * Portado do NewPipe (org.schabi.newpipe.util.potoken.PoTokenProviderImpl),
 * GPL-3.0 — https://github.com/TeamNewPipe/NewPipe
 * Na 0.27.1 o extractor NÃO chama este provider (setPoTokenProvider é
 * no-op até SABR): é plano B futuro + diagnóstico. Se um dia for chamado,
 * qualquer falha retorna null rápido (timeouts internos) e nunca trava.
 * Adaptações Sol Player 1.3.3 (sem RxJava/AndroidX):
 *  - Context via init(context) (applicationContext), sem App.instance;
 *  - visitorData com localização pt-BR / ContentCountry BR fixos;
 *  - qualquer falha (inclusive BadWebView) retorna null graciosamente e
 *    fica registrada em statusText() para o diagnóstico — o token em si
 *    NUNCA é exposto/logado;
 *  - retry com recreate 1x, cache de generator/streamingPot/visitorData
 *    como no original.
 */
object PoTokenProviderImpl : PoTokenProvider {

    private val TAG = PoTokenProviderImpl::class.simpleName

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var webViewBadImpl = false // whether the system has a bad WebView implementation

    /** Último status conhecido, para diagnóstico. Nunca contém o token. */
    @Volatile
    private var status: String =
        "registrado, extractor 0.27.1 ainda não usa (no-op até SABR)"

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Status acessível para diagnóstico (ok/erro + classe; nunca o token). */
    fun statusText(): String = status

    private object WebPoTokenGenLock
    private var webPoTokenVisitorData: String? = null
    private var webPoTokenStreamingPot: String? = null
    private var webPoTokenGenerator: PoTokenGenerator? = null

    override fun getWebClientPoToken(videoId: String): PoTokenResult? {
        val context = appContext
        if (context == null) {
            status = "erro: sem Context (init não chamado)"
            return null
        }
        if (webViewBadImpl) {
            status = "erro: BadWebViewException (WebView do sistema quebrada)"
            return null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // Gerar token espera latch e a WebView precisa da main thread:
            // na main thread travaria. O extractor chama em background.
            status = "erro: chamado na main thread"
            return null
        }
        return try {
            val result = getWebClientPoToken(context, videoId, forceRecreate = false)
            status = "ok"
            result
        } catch (e: BadWebViewException) {
            Log.e(TAG, "Could not obtain poToken because WebView is broken", e)
            webViewBadImpl = true
            status = "erro: BadWebViewException: ${shortMessage(e)}"
            null
        } catch (t: Throwable) {
            // Gracioso: sem PO token o extractor ainda pode usar outros
            // clientes (ex.: VISIONOS); travar a extração seria pior.
            Log.e(TAG, "Could not obtain poToken", t)
            status = "erro: ${t.javaClass.simpleName}: ${shortMessage(t)}"
            null
        }
    }

    private fun shortMessage(t: Throwable): String =
        (t.message ?: "").replace(Regex("""\s+"""), " ").trim().take(120)

    /**
     * @param forceRecreate whether to force the recreation of [webPoTokenGenerator], to be used in
     * case the current [webPoTokenGenerator] threw an error last time
     * [PoTokenGenerator.generatePoToken] was called
     */
    private fun getWebClientPoToken(
        context: Context,
        videoId: String,
        forceRecreate: Boolean
    ): PoTokenResult {
        // just a helper class since Kotlin does not have builtin support for 4-tuples
        data class Quadruple<T1, T2, T3, T4>(val t1: T1, val t2: T2, val t3: T3, val t4: T4)

        val (poTokenGenerator, visitorData, streamingPot, hasBeenRecreated) =
            synchronized(WebPoTokenGenLock) {
                val shouldRecreate = webPoTokenGenerator == null || forceRecreate ||
                    webPoTokenGenerator!!.isExpired()

                if (shouldRecreate) {
                    val innertubeClientRequestInfo = InnertubeClientRequestInfo.ofWebClient()
                    innertubeClientRequestInfo.clientInfo.clientVersion =
                        YoutubeParsingHelper.getClientVersion()

                    webPoTokenVisitorData = YoutubeParsingHelper.getVisitorDataFromInnertube(
                        innertubeClientRequestInfo,
                        Localization("pt", "BR"),
                        ContentCountry("BR"),
                        YoutubeParsingHelper.getYouTubeHeaders(),
                        YoutubeParsingHelper.YOUTUBEI_V1_URL,
                        null,
                        false
                    )
                    // close the current webPoTokenGenerator on the main thread
                    webPoTokenGenerator?.let {
                        Handler(Looper.getMainLooper()).post { it.close() }
                    }

                    // create a new webPoTokenGenerator
                    webPoTokenGenerator = PoTokenWebView.newPoTokenGenerator(context)

                    // The streaming poToken needs to be generated exactly once before generating
                    // any other (player) tokens.
                    webPoTokenStreamingPot = webPoTokenGenerator!!
                        .generatePoToken(webPoTokenVisitorData!!)
                }

                return@synchronized Quadruple(
                    webPoTokenGenerator!!,
                    webPoTokenVisitorData!!,
                    webPoTokenStreamingPot!!,
                    shouldRecreate
                )
            }

        val playerPot = try {
            // Not using synchronized here, since poTokenGenerator would be able to generate
            // multiple poTokens in parallel if needed. The only important thing is for exactly one
            // visitorData/streaming poToken to be generated before anything else.
            poTokenGenerator.generatePoToken(videoId)
        } catch (throwable: Throwable) {
            if (hasBeenRecreated) {
                // the poTokenGenerator has just been recreated (and possibly this is already the
                // second time we try), so there is likely nothing we can do
                throw throwable
            } else {
                // retry, this time recreating the [webPoTokenGenerator] from scratch;
                // this might happen for example if the app goes in the background and the WebView
                // content is lost
                Log.e(TAG, "Failed to obtain poToken, retrying", throwable)
                return getWebClientPoToken(context, videoId, forceRecreate = true)
            }
        }

        // Nunca logar playerPot/streamingPot/visitorData.
        return PoTokenResult(visitorData, playerPot, streamingPot)
    }
}
