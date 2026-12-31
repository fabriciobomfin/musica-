package com.sol.player

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Log simples da última tentativa (download / adicionar canal / teste de
 * conexão), persistido em SharedPreferences e sempre sanitizado
 * ([sanitizeForLog]: sem tokens, cookies nem query de URL do googlevideo).
 * Acessível na área Baixar ("Último log"), com texto copiável.
 */
object DownloadLog {

    private const val PREFS = "sol_baixador"
    private const val KEY_LOG = "download_log_last"
    private const val MAX_CHARS = 8_000

    @Volatile
    private var buffer: StringBuilder? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var crashHandlerInstalled = false

    fun init(context: Context) {
        appContext = context.applicationContext
        installCrashHandler()
    }

    /**
     * 2.13.1: se o app fechar por erro, a causa fica no
     * Último log (antes era só hipótese). Registra e delega
     * ao handler padrão — não esconde o fechamento.
     */
    private fun installCrashHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                begin("fechamento por erro")
                var cause: Throwable? = error
                var depth = 0
                while (cause != null && depth < 4) {
                    log(
                        cause.javaClass.name + ": " + cause.message +
                            if (depth == 0) " (thread " + thread.name + ")" else ""
                    )
                    cause.stackTrace.take(12).forEach { frame ->
                        log("  em " + frame.toString())
                    }
                    cause = cause.cause
                    depth++
                }
                // 2.16.0: commit síncrono — apply() assíncrono se
                // perdia com a morte do processo logo em seguida.
                persistSync()
            } catch (ignored: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Começa um log novo (nova tentativa). */
    @Synchronized
    fun begin(title: String) {
        val stamp = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale("pt", "BR"))
            .format(Date())
        buffer = StringBuilder()
            .append("Guren Player — ").append(sanitizeForLog(title))
            .append("\n").append(stamp).append("\n")
        persist()
    }

    @Synchronized
    fun log(line: String) {
        val current = buffer ?: run {
            begin("tentativa")
            buffer!!
        }
        current.append(sanitizeForLog(line)).append("\n")
        if (current.length > MAX_CHARS) {
            current.delete(0, current.length - MAX_CHARS)
        }
        persist()
    }

    @Synchronized
    fun lastLog(context: Context? = null): String {
        buffer?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        val ctx = context?.applicationContext ?: appContext ?: return ""
        return try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LOG, "") ?: ""
        } catch (t: Throwable) {
            ""
        }
    }

    private fun persistSync() {
        val ctx = appContext ?: return
        val text = buffer?.toString() ?: return
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_LOG, text).commit()
        } catch (t: Throwable) {
        }
    }

    private fun persist() {
        val ctx = appContext ?: return
        val text = buffer?.toString() ?: return
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_LOG, text).apply()
        } catch (t: Throwable) {
            // Log é diagnóstico: nunca pode quebrar o download.
        }
    }
}
