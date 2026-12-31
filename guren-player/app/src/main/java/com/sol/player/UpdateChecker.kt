package com.sol.player

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Atualização dentro do app via Google Drive discreto.
 * Endereços fixos: a cada versão o CONTEÚDO dos dois arquivos é
 * substituído mantendo o mesmo fileId — ver UPDATE-HOSTING.md.
 *
 * 2.3.0: com "Atualizar automaticamente no Wi-Fi" ligado (padrão),
 * o app verifica sozinho ao abrir/voltar, quando o Wi-Fi volta e
 * num job periódico; baixa o APK em segundo plano só pelo Wi-Fi
 * (conexão presa à rede Wi-Fi), retoma download interrompido e
 * confere tamanho/SHA-256/pacote/versão/assinatura.
 *
 * 2.9.4: instalação realmente automática. Com o APK conferido e
 * o app ocioso (sem tocar música, sem baixar mídia), instala
 * sozinho via PackageInstaller (USER_ACTION_NOT_REQUIRED,
 * Android 12+, permissão de instalar liberada para o Guren Player
 * e UPDATE_PACKAGES_WITHOUT_USER_ACTION no manifesto) — sem
 * diálogo e sem toque, igual aos outros aplicativos. Tocando/
 * baixando, adia até ficar ocioso (pausar, fila esvaziar, abrir
 * de novo). Versão adiada não instala sozinha; mais nova sim.
 * Fora das condições (Android antigo, permissão não liberada,
 * Play Protect), cai para uma confirmação do sistema ou para o
 * instalador manual de antes, com o motivo no Último log e
 * aviso na central. Depois de atualizar, avisa na próxima
 * abertura (o processo morre na troca de versão).
 */
object UpdateChecker {

    /** Tri-estado da conferência do APK baixado (2.16.2): divergente pode
     *  descartar; ilegível agora (falha transitória) preserva arquivo/ready. */
    private enum class ApkFileCheck { VALID, DIVERGENT, UNREADABLE }

    const val VERSION_FILE_ID = "1RcZniTNQtZYeWQ4mUAw0AHz9f6569aXW"
    const val APK_FILE_ID = "1Ax8XJcnob21FhWu49_t9dQ4ZO450BVwC"
    const val UPDATE_JSON_URL =
        "https://drive.google.com/uc?export=download&id=$VERSION_FILE_ID"
    const val APK_URL =
        "https://drive.usercontent.google.com/download?id=$APK_FILE_ID&export=download&confirm=t"

    private const val PREFS = "sol_update"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val KEY_LAST_AUTO_CHECK = "last_auto_check_ms"
    private const val KEY_POSTPONED = "postponed_version_code"
    private const val KEY_POSTPONED_READY = "postponed_ready_code"
    private const val KEY_PENDING_APK = "pending_apk_path"
    private const val KEY_READY_CODE = "ready_version_code"
    private const val KEY_READY_NAME = "ready_version_name"
    private const val KEY_READY_NOTES = "ready_notes"
    private const val KEY_READY_SIZE = "ready_size"
    private const val KEY_READY_SHA = "ready_sha256"
    private const val KEY_REMOTE_CODE = "remote_version_code"
    private const val KEY_REMOTE_NAME = "remote_version_name"
    private const val KEY_REMOTE_NOTES = "remote_notes"
    private const val KEY_REMOTE_URL = "remote_apk_url"
    private const val KEY_REMOTE_SIZE = "remote_size"
    private const val KEY_REMOTE_SHA = "remote_sha256"
    private const val KEY_NOTIFIED_READY = "notified_ready_code"
    private const val KEY_PROMPTED_REMOTE = "prompted_remote_code"
    private const val KEY_LAST_FAILED = "last_failed_check_ms"
    private const val KEY_NOTIFIED_AVAILABLE =
        "notified_available_code"
    private const val KEY_JOB_VERSION = "update_job_version"
    // 2.9.4: instalação silenciosa em andamento/concluída.
    private const val KEY_INSTALLING_CODE = "installing_version_code"
    private const val KEY_INSTALLING_NAME = "installing_version_name"
    private const val KEY_INSTALLING_AT = "installing_at_ms"
    private const val KEY_NOTIFIED_INSTALLED =
        "notified_installed_code"
    private const val KEY_PERMISSION_ASKED =
        "permission_asked_code"
    private const val KEY_FALLBACK_CODE = "fallback_installer_code"
    private const val JOB_ID = 2301

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val notes: String,
        val sha256: String = "",
        val size: Long = 0L,
        /** APK já baixado e conferido neste aparelho. */
        val ready: Boolean = false
    )

    interface Listener {
        fun onUpdateAvailable(info: UpdateInfo)
        fun onUpToDate()
        fun onUnavailable()
        fun onError(message: String) { onUnavailable() }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoBusy = AtomicBoolean(false)
    private val manualBusy = AtomicBoolean(false)
    // 2.14.0: automático e manual nunca baixam o mesmo APK ao
    // mesmo tempo disputando o arquivo parcial.
    private val downloadLock = Any()
    private val refreshBusy = AtomicBoolean(false)
    /** Versão cujo APK está baixando agora (não apagar o parcial). */
    @Volatile private var downloadingCode = 0
    @Volatile private var cancelRequested = false
    @Volatile private var dialogShowing = false
    @Volatile private var networkCallbackRegistered = false
    @Volatile private var queueListenerRegistered = false
    @Volatile private var playerListenerRegistered = false
    /** Sessão de instalação em andamento (não repetir o commit). */
    @Volatile private var installingCode = 0
    @Volatile private var lastWaitReason = ""
    /** Prévia "Ouvir antes de baixar" tocando na tela Baixar. */
    @Volatile private var previewPlaying = false
    private var foregroundActivity: WeakReference<Activity>? = null

    fun setPreviewPlaying(playing: Boolean) {
        val was = previewPlaying
        previewPlaying = playing
        if (was && !playing) {
            // Prévia parou: atualização adiada pode instalar.
            foreground()?.let { autoCheckAsync(it, force = false) }
        }
    }

    fun currentVersionCode(context: Context): Int = try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION") pm.getPackageInfo(context.packageName, 0)
        }
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt()
        else @Suppress("DEPRECATION") info.versionCode
    } catch (t: Throwable) { 0 }

    fun currentVersionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0)
            .versionName ?: ""
    } catch (t: Throwable) { "" }

    private fun prefs(context: Context) =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun postpone(context: Context, versionCode: Int) {
        prefs(context).edit().putInt(KEY_POSTPONED, versionCode).apply()
    }

    // ------------------------------------------------------------ presença

    /** Tela principal visível: pode apresentar a confirmação. */
    fun setForeground(activity: Activity) {
        foregroundActivity = WeakReference(activity)
        ensureNetworkCallback(activity)
        ensureQueueListener(activity)
        ensurePlayerListener(activity)
        ensureScheduled(activity)
        announceInstalledIfNeeded(activity)
    }

    fun clearForeground(activity: Activity) {
        if (foregroundActivity?.get() === activity) {
            foregroundActivity = null
        }
    }

    private fun foreground(): Activity? =
        foregroundActivity?.get()?.takeIf {
            !it.isFinishing && !it.isDestroyed
        }

    /**
     * Abrir/voltar ao app: continua instalação pendente, apresenta
     * atualização pronta se estiver ocioso e verifica no Wi-Fi.
     */
    fun onAppForeground(activity: Activity) {
        setForeground(activity)
        resumePendingInstall(activity)
        if (!presentReady(activity, force = false)) {
            autoCheckAsync(activity, force = false)
        }
    }

    // ------------------------------------------------------------ rede

    /** Rede Wi-Fi/ethernet com internet, se houver. */
    fun wifiNetwork(context: Context): Network? = try {
        val cm = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE)
            as ConnectivityManager
        cm.allNetworks.firstOrNull { network ->
            val caps = cm.getNetworkCapabilities(network)
            caps != null &&
                caps.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_INTERNET
                ) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }
    } catch (t: Throwable) { null }

    fun isOnWifi(context: Context): Boolean = wifiNetwork(context) != null

    private fun hasNetwork(context: Context): Boolean = try {
        val cm = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE)
            as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (t: Throwable) { false }

    /**
     * Wi-Fi voltou com o app vivo: verifica/baixa sozinho. Se o
     * processo estiver morto, o job periódico e a próxima abertura
     * cobrem — o Android não acorda o app na hora sem custo.
     */
    private fun ensureNetworkCallback(context: Context) {
        if (networkCallbackRegistered) return
        val app = context.applicationContext
        try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE)
                as ConnectivityManager
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(
                request,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        mainHandler.postDelayed({
                            if (isOnWifi(app)) {
                                autoCheckAsync(app, force = true)
                            }
                        }, 1200L)
                    }
                }
            )
            networkCallbackRegistered = true
        } catch (t: Throwable) {
            // Sem callback, abrir o app e o job continuam valendo.
        }
    }

    /**
     * Job periódico em qualquer rede, sobrevive a reiniciar.
     * 2.9.2: antes era só rede não medida (Wi-Fi) e só com a
     * autoatualização ligada — quem só usa dados móveis nunca
     * era avisado. Agora o job consulta em qualquer rede
     * (arquivo pequeno); baixar o APK sozinho continua só no
     * Wi-Fi, decidido dentro do autoCheckBlocking.
     */
    fun ensureScheduled(context: Context) {
        val app = context.applicationContext
        try {
            val scheduler = app.getSystemService(Context.JOB_SCHEDULER_SERVICE)
                as JobScheduler
            val jobVersion = prefs(app).getInt(KEY_JOB_VERSION, 0)
            if (scheduler.getPendingJob(JOB_ID) != null &&
                jobVersion >= 2
            ) {
                return
            }
            scheduler.cancel(JOB_ID)
            val job = JobInfo.Builder(
                JOB_ID,
                ComponentName(app, UpdateJobService::class.java)
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(6L * 60L * 60L * 1000L, 60L * 60L * 1000L)
                .setPersisted(true)
                .build()
            if (scheduler.schedule(job) ==
                JobScheduler.RESULT_SUCCESS
            ) {
                prefs(app).edit().putInt(KEY_JOB_VERSION, 2).apply()
            }
        } catch (t: Throwable) {
        }
    }

    fun cancelScheduled(context: Context) {
        try {
            val scheduler = context.applicationContext
                .getSystemService(Context.JOB_SCHEDULER_SERVICE)
                as JobScheduler
            scheduler.cancel(JOB_ID)
        } catch (t: Throwable) {
        }
    }

    /** Fila de mídia esvaziou: a atualização que esperava retoma. */
    private fun ensureQueueListener(context: Context) {
        if (queueListenerRegistered) return
        queueListenerRegistered = true
        val app = context.applicationContext
        DownloadQueueManager.addListener { state ->
            if (!state.running && state.queued == 0 &&
                !DownloadQueueManager.externalRunning.get()
            ) {
                autoCheckAsync(app, force = false)
            }
        }
    }

    /**
     * Música pausou/terminou: atualização que esperava ocioso
     * retoma (2.9.4). Espera 5s para não instalar no meio de uma
     * troca de faixa/crossfade; se voltar a tocar, adia de novo.
     */
    private fun ensurePlayerListener(context: Context) {
        if (playerListenerRegistered) return
        playerListenerRegistered = true
        val app = context.applicationContext
        PlayerManager.addListener(object : PlayerManager.Listener {
            override fun onSongChanged(song: Song?) { }
            override fun onProgress(position: Int, duration: Int) { }
            override fun onPlayStateChanged(isPlaying: Boolean) {
                if (isPlaying) return
                mainHandler.postDelayed({
                    if (!PlayerManager.isPlaying && !previewPlaying &&
                        SolSettings.autoUpdateWifi(app) &&
                        readyInfo(app) != null
                    ) {
                        autoCheckAsync(app, force = false)
                    }
                }, 5_000L)
            }
        })
    }

    private fun mediaDownloading(context: Context): Boolean {
        if (DownloadQueueManager.state.running) return true
        if (DownloadQueueManager.externalRunning.get()) return true
        if (DownloadQueueManager.loadPaused(context)) return false
        return try {
            PendingDownloadStore(context.applicationContext)
                .load().isNotEmpty()
        } catch (t: Throwable) { false }
    }

    // ------------------------------------------------------------ arquivos

    private fun updatesDir(context: Context): File =
        File(context.applicationContext.filesDir, "updates")
            .apply { mkdirs() }

    private fun finalFile(context: Context, versionCode: Int): File =
        File(updatesDir(context), "multi-play-$versionCode.apk")

    private fun partFile(context: Context, versionCode: Int): File =
        File(updatesDir(context), "multi-play-$versionCode.apk.part")

    /** SHA-256 ou null se não deu para ler o arquivo agora. */
    private fun sha256OrNull(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (t: Throwable) { null }

    /** Confere ESTE arquivo contra os metadados da versão. */
    private fun checkApkFile(
        context: Context,
        file: File,
        info: UpdateInfo
    ): ApkFileCheck {
        if (!file.exists() || file.length() <= 0L) {
            return ApkFileCheck.DIVERGENT
        }
        if (info.size > 0L && file.length() != info.size) {
            return ApkFileCheck.DIVERGENT
        }
        val head = ByteArray(4)
        val read = try {
            FileInputStream(file).use { it.read(head) }
        } catch (t: Throwable) {
            return ApkFileCheck.UNREADABLE
        }
        if (read != 4 || !UpdateLogic.looksLikeApk(head)) {
            return ApkFileCheck.DIVERGENT
        }
        if (info.sha256.isNotBlank()) {
            val actual = sha256OrNull(file)
                ?: return ApkFileCheck.UNREADABLE
            if (!actual.equals(info.sha256.trim(), ignoreCase = true)) {
                return ApkFileCheck.DIVERGENT
            }
        }
        return archiveCheck(context, file, info)
    }

    /** Pacote, versão e assinatura do APK conferem com este app.
     *  Exceção ao ler = UNREADABLE (preserva); divergência = DIVERGENT. */
    private fun archiveCheck(
        context: Context,
        file: File,
        info: UpdateInfo
    ): ApkFileCheck = try {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        }
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
        if (archive == null || archive.packageName != context.packageName) {
            ApkFileCheck.DIVERGENT
        } else {
            val archiveCode = if (Build.VERSION.SDK_INT >= 28) {
                archive.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION") archive.versionCode
            }
            val archiveDigests = signingDigests(archive)
            val installedDigests = signingDigests(
                pm.getPackageInfo(context.packageName, flags)
            )
            when {
                archiveCode != info.versionCode -> ApkFileCheck.DIVERGENT
                archiveDigests.isEmpty() || installedDigests.isEmpty() ->
                    ApkFileCheck.UNREADABLE
                archiveDigests != installedDigests -> ApkFileCheck.DIVERGENT
                else -> ApkFileCheck.VALID
            }
        }
    } catch (t: Throwable) {
        ApkFileCheck.UNREADABLE
    }

    private fun signingDigests(
        info: android.content.pm.PackageInfo
    ): Set<String> = try {
        val certs: List<ByteArray> =
            if (Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.apkContentsSigners
                    ?.map { it.toByteArray() } ?: emptyList()
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.map { it.toByteArray() } ?: emptyList()
            }
        certs.map { bytes ->
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    } catch (t: Throwable) { emptySet() }

    /**
     * Arquivo final válido para esta versão. Só apaga quando
     * divergente de fato; ilegível agora preserva arquivo e
     * ready para a próxima tentativa (2.16.2).
     */
    private fun validFinalFile(
        context: Context,
        info: UpdateInfo
    ): File? {
        val file = finalFile(context, info.versionCode)
        return when (checkApkFile(context, file, info)) {
            ApkFileCheck.VALID -> file
            ApkFileCheck.DIVERGENT -> {
                file.delete()
                null
            }
            ApkFileCheck.UNREADABLE -> null
        }
    }

    private fun storeReady(context: Context, info: UpdateInfo) {
        prefs(context).edit()
            .putInt(KEY_READY_CODE, info.versionCode)
            .putString(KEY_READY_NAME, info.versionName)
            .putString(KEY_READY_NOTES, info.notes)
            .putLong(KEY_READY_SIZE, info.size)
            .putString(KEY_READY_SHA, info.sha256)
            .apply()
    }

    private fun clearReady(context: Context) {
        prefs(context).edit()
            .remove(KEY_READY_CODE)
            .remove(KEY_READY_NAME)
            .remove(KEY_READY_NOTES)
            .remove(KEY_READY_SIZE)
            .remove(KEY_READY_SHA)
            .apply()
    }

    /**
     * Atualização já baixada e conferida, se ainda for mais nova
     * que a instalada. Versão já instalada limpa o resíduo e
     * nunca é oferecida de novo.
     */
    fun readyInfo(context: Context): UpdateInfo? {
        val app = context.applicationContext
        val p = prefs(app)
        val code = p.getInt(KEY_READY_CODE, 0)
        if (code <= 0) return null
        if (code <= currentVersionCode(app)) {
            finalFile(app, code).delete()
            partFile(app, code).delete()
            clearReady(app)
            return null
        }
        val info = UpdateInfo(
            versionCode = code,
            versionName = p.getString(KEY_READY_NAME, code.toString())
                ?: code.toString(),
            apkUrl = APK_URL,
            notes = p.getString(KEY_READY_NOTES, "") ?: "",
            sha256 = p.getString(KEY_READY_SHA, "") ?: "",
            size = p.getLong(KEY_READY_SIZE, 0L),
            ready = true
        )
        // 2.16.2: ilegível agora não limpa o ready nem apaga o
        // arquivo — só não apresenta nesta volta.
        return when (checkApkFile(app, finalFile(app, code), info)) {
            ApkFileCheck.VALID -> info
            ApkFileCheck.DIVERGENT -> {
                finalFile(app, code).delete()
                clearReady(app)
                null
            }
            ApkFileCheck.UNREADABLE -> null
        }
    }

    private fun storeRemote(context: Context, info: UpdateInfo) {
        prefs(context).edit()
            .putInt(KEY_REMOTE_CODE, info.versionCode)
            .putString(KEY_REMOTE_NAME, info.versionName)
            .putString(KEY_REMOTE_NOTES, info.notes)
            .putString(KEY_REMOTE_URL, info.apkUrl)
            .putLong(KEY_REMOTE_SIZE, info.size)
            .putString(KEY_REMOTE_SHA, info.sha256)
            .apply()
    }

    private fun storedRemote(context: Context): UpdateInfo? {
        val p = prefs(context)
        val code = p.getInt(KEY_REMOTE_CODE, 0)
        if (code <= currentVersionCode(context)) return null
        val url = p.getString(KEY_REMOTE_URL, "") ?: ""
        if (!UpdateLogic.isTrustedApkUrl(url)) return null
        return UpdateInfo(
            versionCode = code,
            versionName = p.getString(KEY_REMOTE_NAME, code.toString())
                ?: code.toString(),
            apkUrl = url,
            notes = p.getString(KEY_REMOTE_NOTES, "") ?: "",
            sha256 = p.getString(KEY_REMOTE_SHA, "") ?: "",
            size = p.getLong(KEY_REMOTE_SIZE, 0L)
        )
    }

    // ------------------------------------------- 2.7.1: sempre a última

    private fun lastCheckMs(app: Context): Long {
        val p = prefs(app)
        return maxOf(
            p.getLong(KEY_LAST_CHECK, 0L),
            p.getLong(KEY_LAST_AUTO_CHECK, 0L)
        )
    }

    private fun markChecked(app: Context) {
        val now = System.currentTimeMillis()
        prefs(app).edit()
            .putLong(KEY_LAST_CHECK, now)
            .putLong(KEY_LAST_AUTO_CHECK, now)
            .apply()
    }

    private fun checkDue(app: Context, force: Boolean): Boolean =
        AutoUpdatePolicy.shouldCheckNow(
            lastCheckMs(app), System.currentTimeMillis(), force
        ) && AutoUpdatePolicy.failureRetryDue(
            prefs(app).getLong(KEY_LAST_FAILED, 0L),
            System.currentTimeMillis(), force
        )

    /** Apaga APK/parcial de uma versão substituída por outra nova. */
    private fun discardPendingFiles(app: Context, code: Int) {
        if (code <= 0 || code == downloadingCode) return
        finalFile(app, code).delete()
        partFile(app, code).delete()
        if (prefs(app).getInt(KEY_READY_CODE, 0) == code) {
            clearReady(app)
        }
        val pending = prefs(app).getString(KEY_PENDING_APK, null)
        if (pending != null &&
            pending.endsWith("multi-play-$code.apk")
        ) {
            prefs(app).edit().remove(KEY_PENDING_APK).apply()
        }
    }

    /**
     * Registra a versão publicada mais recente e descarta qualquer
     * aviso/APK pendente mais antigo: atualizar é sempre direto
     * para a última, nunca versão por versão (2.7.1).
     */
    private fun applyFetched(app: Context, info: UpdateInfo) {
        val installed = currentVersionCode(app)
        if (info.versionCode > installed) {
            val readyCode = prefs(app).getInt(KEY_READY_CODE, 0)
            if (AutoUpdatePolicy.supersedes(
                    info.versionCode, readyCode, installed
                )
            ) {
                log(app, "versão ${info.versionName} substitui a " +
                    "pendente (código $readyCode); a antiga foi " +
                    "descartada sem instalar")
                discardPendingFiles(app, readyCode)
            }
            val remoteCode = prefs(app).getInt(KEY_REMOTE_CODE, 0)
            if (AutoUpdatePolicy.supersedes(
                    info.versionCode, remoteCode, installed
                )
            ) {
                discardPendingFiles(app, remoteCode)
            }
            // Resíduos de versões intermediárias já baixadas.
            try {
                updatesDir(app).listFiles()?.forEach { file ->
                    val code = Regex("multi-play-(\\d+)\\.apk(\\.part)?")
                        .matchEntire(file.name)
                        ?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    if (code > installed &&
                        code < info.versionCode &&
                        code != downloadingCode
                    ) {
                        file.delete()
                    }
                }
            } catch (t: Throwable) { }
            storeRemote(app, info)
        }
    }

    /**
     * Consulta o version.json (sempre aponta para a última),
     * registra o horário e descarta pendentes substituídos.
     * Null = não conseguiu consultar (offline/erro).
     */
    private fun fetchLatest(
        app: Context,
        wifiOnly: Boolean
    ): UpdateInfo? {
        val info = fetchUpdateInfo(app, wifiOnly)
        if (info != null) {
            // 2.9.2: só consulta que deu certo marca o horário;
            // falha não queima os 30 min (nova tentativa em
            // 5 min). Sem rede/Wi-Fi não conta como falha.
            markChecked(app)
            prefs(app).edit().remove(KEY_LAST_FAILED).apply()
            applyFetched(app, info)
        } else if (hasNetwork(app) &&
            (!wifiOnly || isOnWifi(app))
        ) {
            prefs(app).edit()
                .putLong(KEY_LAST_FAILED, System.currentTimeMillis())
                .apply()
        }
        return info
    }

    /**
     * Novidades em tópicos curtos (2.8.0): um item por linha,
     * com respiro, rolável e legível com a fonte grande dele.
     * O aviso do Play Protect vira uma linha curta separada,
     * fora dos tópicos — nada de parede de texto.
     */
    private fun updateNotesView(
        activity: Activity, notes: String, intro: String?
    ): ScrollView {
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = SolTheme.dp(activity, 20)
            setPadding(pad, SolTheme.dp(activity, 8), pad, 0)
        }
        if (!intro.isNullOrBlank()) {
            container.addView(
                SolTheme.body(activity, intro, 15f).apply {
                    setLineSpacing(0f, 1.35f)
                }
            )
        }
        container.addView(
            SolTheme.caption(activity, "O QUE MUDA", 11.5f).apply {
                setTextColor(SolTheme.accent)
                typeface = android.graphics.Typeface.create(
                    android.graphics.Typeface.DEFAULT,
                    android.graphics.Typeface.BOLD
                )
                letterSpacing = 0.08f
                setPadding(0, SolTheme.dp(activity, 14), 0, 0)
            }
        )
        for (bullet in UpdateNotes.bullets(notes)) {
            container.addView(
                SolTheme.body(activity, "•  $bullet", 15.5f).apply {
                    setLineSpacing(0f, 1.35f)
                    setPadding(0, SolTheme.dp(activity, 7), 0, 0)
                }
            )
        }
        container.addView(
            SolTheme.caption(
                activity, UpdateTexts.PLAY_PROTECT_SHORT, 13f
            ).apply {
                setLineSpacing(0f, 1.35f)
                setPadding(
                    0, SolTheme.dp(activity, 16), 0,
                    SolTheme.dp(activity, 4)
                )
            }
        )
        return ScrollView(activity).apply {
            addView(container)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
    }

    /** Diálogo genérico de versão nova (ainda não baixada). */
    private fun showUpdateDialog(activity: Activity, info: UpdateInfo) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (dialogShowing) return
        dialogShowing = true
        prefs(activity).edit()
            .putInt(KEY_PROMPTED_REMOTE, info.versionCode).apply()
        AlertDialog.Builder(activity)
            .setTitle(
                "Atualização disponível — " + info.versionName
            )
            .setView(
                updateNotesView(
                    activity, info.notes,
                    intro = if (SolNotify.canPost(activity)) {
                        null
                    } else {
                        UpdateTexts.NOTIFICATION_OFF_HINT
                    }
                )
            )
            .setPositiveButton("Atualizar agora") { _, _ ->
                startUpdate(activity, info)
            }
            .setNegativeButton("Depois") { _, _ ->
                postpone(activity, info.versionCode)
            }
            .setOnDismissListener { dialogShowing = false }
            .show()
    }

    /**
     * 2.9.2: versão nova conhecida, ainda não baixada. Registra
     * na central (selo) uma vez por versão — mesmo com a
     * permissão de notificação negada —, avisa no celular se
     * não for apresentar o diálogo agora e, com o app aberto e
     * ocioso, mostra o diálogo de atualização. Versão adiada
     * não insiste; uma mais nova volta a avisar.
     */
    private fun noticeAvailable(app: Context, info: UpdateInfo) {
        val installed = currentVersionCode(app)
        if (info.versionCode <= installed) return
        val postponed = maxOf(
            prefs(app).getInt(KEY_POSTPONED, 0),
            prefs(app).getInt(KEY_POSTPONED_READY, 0)
        )
        if (!AutoUpdatePolicy.shouldPrompt(
                installed, info.versionCode, postponed, manual = false
            )
        ) {
            return
        }
        val alreadyNotified =
            prefs(app).getInt(KEY_NOTIFIED_AVAILABLE, 0)
        val recordNow = AutoUpdatePolicy.shouldRecordNotice(
            installed, info.versionCode, postponed, alreadyNotified
        )
        val prompted =
            prefs(app).getInt(KEY_PROMPTED_REMOTE, 0)
        mainHandler.post {
            val activity = foreground()
            // 2.16.3: sem o app na frente (jogo, outro app),
            // nada espia na tela — gaveta silenciosa + central.
            // O diálogo só dentro do app, ocioso, 1x por versão.
            val canDialog = NoticeIntrusionPolicy
                .updatePresentation(
                    appInForeground = activity != null,
                    busyPlayingOrDownloading =
                        PlayerManager.isPlaying || previewPlaying ||
                            mediaDownloading(app),
                    alreadyPromptedThisVersion =
                        prompted >= info.versionCode
                ) == NoticeIntrusionPolicy.Presentation.IN_APP_DIALOG
            if (recordNow) {
                SolNotify.updateAvailable(
                    app, info.versionCode, info.versionName,
                    notifyNow = !canDialog
                )
                prefs(app).edit()
                    .putInt(KEY_NOTIFIED_AVAILABLE, info.versionCode)
                    .apply()
            }
            if (canDialog && activity != null) {
                showUpdateDialog(activity, info)
            }
        }
    }

    /**
     * Silenciosa com autoatualização desligada: no máximo a cada
     * 30 min, sem insistir na versão adiada/já avisada, e uma
     * versão mais nova que a adiada volta a avisar (2.7.1).
     * 2.9.2: também registra na central/selo, não só diálogo.
     */
    private fun silentCheckBlocking(app: Context) {
        val installed = currentVersionCode(app)
        val info: UpdateInfo = if (checkDue(app, force = false)) {
            if (!hasNetwork(app)) return
            fetchLatest(app, wifiOnly = false) ?: return
        } else {
            storedRemote(app) ?: return
        }
        if (info.versionCode <= installed) return
        noticeAvailable(app, info)
    }

    // ------------------------------------------------------------ checagem

    /**
     * Manual sempre consulta o version.json na hora e vai direto
     * para a versão mais recente publicada, pulando qualquer
     * intermediária e ignorando adiamento (2.7.1). Só sem
     * conseguir consultar é que oferece o APK já baixado.
     * Silenciosa: autoatualização no Wi-Fi se ligada; senão,
     * aviso no máximo a cada 30 min.
     */
    fun check(context: Context, manual: Boolean, listener: Listener) {
        val app = context.applicationContext
        if (!manual) {
            autoCheckAsync(app, force = false)
            listener.onUnavailable()
            return
        }
        Thread {
            try {
                if (!hasNetwork(app)) {
                    readyInfo(app)?.let {
                        listener.onUpdateAvailable(it)
                        return@Thread
                    }
                    listener.onError(
                        "Sem conexão com a internet. " +
                            "Conecte e tente de novo."
                    )
                    return@Thread
                }
                val info = fetchLatest(app, wifiOnly = false)
                if (info == null) {
                    readyInfo(app)?.let {
                        listener.onUpdateAvailable(it)
                        return@Thread
                    }
                    listener.onError(
                        "Não consegui verificar agora. O detalhe " +
                            "ficou em Baixar → engrenagem → Último log."
                    )
                    return@Thread
                }
                val installed = currentVersionCode(app)
                when (UpdateLogic.decide(
                    installed, info.versionCode,
                    prefs(app).getInt(KEY_POSTPONED, 0), manual = true
                )) {
                    UpdateLogic.Decision.SHOW -> {
                        val ready = readyInfo(app)
                        listener.onUpdateAvailable(
                            if (ready != null &&
                                ready.versionCode == info.versionCode
                            ) {
                                ready
                            } else {
                                info
                            }
                        )
                    }
                    UpdateLogic.Decision.UP_TO_DATE ->
                        listener.onUpToDate()
                    UpdateLogic.Decision.POSTPONED ->
                        listener.onUnavailable()
                }
            } catch (t: Throwable) {
                log(app, "checagem falhou: " +
                    "${t.javaClass.simpleName}: ${t.message}")
                listener.onError(
                    "Não consegui verificar agora. O detalhe ficou " +
                        "em Baixar → engrenagem → Último log."
                )
            }
        }.start()
    }

    /**
     * Toque no aviso "atualização disponível" da central
     * (2.9.2): se já baixou, apresenta a instalação; senão
     * consulta na hora e mostra o diálogo da versão mais
     * recente (Atualizar agora baixa em qualquer rede, porque
     * foi ele quem pediu).
     */
    fun checkAvailableNow(activity: Activity) {
        if (presentReady(activity, force = true)) return
        check(activity, manual = true, object : Listener {
            override fun onUpdateAvailable(info: UpdateInfo) {
                activity.runOnUiThread {
                    showUpdateDialog(activity, info)
                }
            }

            override fun onUpToDate() {
                activity.runOnUiThread {
                    Toast.makeText(
                        activity,
                        "Você já está na versão mais recente " +
                            "(${currentVersionName(activity)}).",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            override fun onUnavailable() {
                activity.runOnUiThread {
                    Toast.makeText(
                        activity,
                        "Não consegui verificar agora. Confira a " +
                            "conexão e tente de novo.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        })
    }

    /** Entrada da autoatualização (abrir, Wi-Fi voltou, job, fila livre). */
    fun autoCheckAsync(
        context: Context,
        force: Boolean,
        onDone: () -> Unit = {}
    ) {
        val app = context.applicationContext
        ensureNetworkCallback(app)
        ensureQueueListener(app)
        if (!autoBusy.compareAndSet(false, true)) {
            onDone()
            return
        }
        Thread {
            try {
                if (SolSettings.autoUpdateWifi(app)) {
                    autoCheckBlocking(app, force)
                } else {
                    // Desligada: silenciosa a cada 30 min no
                    // máximo, sempre para a última versão.
                    silentCheckBlocking(app)
                }
            } catch (t: Throwable) {
                log(app, "autoatualização falhou: " +
                    "${t.javaClass.simpleName}: ${t.message}")
            } finally {
                autoBusy.set(false)
                onDone()
            }
        }.start()
    }

    private fun autoCheckBlocking(app: Context, force: Boolean) {
        if (!SolSettings.autoUpdateWifi(app)) return
        val installed = currentVersionCode(app)
        // 2.9.2: sem Wi-Fi, consulta em qualquer rede (arquivo
        // pequeno) e avisa que saiu versão nova — central,
        // selo, notificação e diálogo ao abrir. Baixar o APK
        // sozinho continua só no Wi-Fi. Antes este caminho
        // retornava em silêncio (WAIT_WIFI) e quem só usa
        // dados móveis nunca recebia aviso de atualização.
        if (!isOnWifi(app) && readyInfo(app) == null) {
            if (!hasNetwork(app)) return
            val known = storedRemote(app)
            val info: UpdateInfo = if (checkDue(app, force = force)) {
                fetchLatest(app, wifiOnly = false) ?: known ?: return
            } else {
                known ?: return
            }
            if (info.versionCode > installed) {
                noticeAvailable(app, info)
            }
            return
        }
        // No máximo 3 voltas: baixar, reconsultar e, se saiu uma
        // mais nova no meio, descartar a baixada e baixar a nova.
        repeat(3) { round ->
            val ready = readyInfo(app)
            if (ready != null) {
                val action = AutoUpdatePolicy.pendingAction(
                    installedCode = installed,
                    pendingCode = ready.versionCode,
                    publishedCode = null,
                    checkDue = checkDue(app, force = false),
                    force = force && round == 0
                )
                if (action != AutoUpdatePolicy.PendingAction
                        .RECHECK_FIRST || !isOnWifi(app)
                ) {
                    // Consulta recente, ou sem Wi-Fi para
                    // reconsultar sem usar dados móveis.
                    notifyOrPresent(app, ready)
                    return
                }
                val fetched = fetchLatest(app, wifiOnly = true)
                when {
                    fetched == null -> {
                        notifyOrPresent(app, ready)
                        return
                    }
                    fetched.versionCode <= installed -> {
                        discardPendingFiles(app, ready.versionCode)
                        return
                    }
                    fetched.versionCode > ready.versionCode -> {
                        // applyFetched já descartou a antiga;
                        // segue o laço e baixa direto a nova.
                    }
                    else -> {
                        notifyOrPresent(app, ready)
                        return
                    }
                }
            }
            val remote = storedRemote(app)
            val action = AutoUpdatePolicy.decide(
                enabled = true,
                onWifi = isOnWifi(app),
                mediaDownloading = mediaDownloading(app),
                installedCode = installed,
                remoteCode = remote?.versionCode,
                readyCode = null
            )
            when (action) {
                AutoUpdatePolicy.Action.WAIT_WIFI -> {
                    waitLog(app, "wifi",
                        "autoatualização esperando Wi-Fi " +
                            "(não usa dados móveis)")
                    return
                }
                AutoUpdatePolicy.Action.WAIT_MEDIA_DOWNLOAD -> {
                    waitLog(app, "midia",
                        "autoatualização esperando o download de " +
                            "mídia terminar para não disputar a rede")
                    return
                }
                AutoUpdatePolicy.Action.UP_TO_DATE,
                AutoUpdatePolicy.Action.DISABLED,
                AutoUpdatePolicy.Action.READY -> return
                AutoUpdatePolicy.Action.CHECK,
                AutoUpdatePolicy.Action.DOWNLOAD -> Unit
            }
            lastWaitReason = ""
            val due = checkDue(app, force = force && round == 0)
            if (remote == null && !due) return
            val info: UpdateInfo = if (remote != null && !due) {
                remote
            } else {
                val fetched = fetchLatest(app, wifiOnly = true)
                    ?: return
                if (fetched.versionCode <= installed) {
                    log(app, "autoatualização: já está na versão " +
                        "mais recente (${fetched.versionName})")
                    return
                }
                fetched
            }
            if (info.versionCode <= installed) return
            if (!AutoUpdatePolicy.canAutoDownload(
                    info.size, info.sha256
                )
            ) {
                log(app, "autoatualização: versão " +
                    "${info.versionName} sem tamanho/hash " +
                    "publicados; não baixei sozinho " +
                    "(verifique em Configurações → Sobre)")
                return
            }
            if (mediaDownloading(app)) {
                waitLog(app, "midia",
                    "autoatualização ${info.versionName} esperando " +
                        "o download de mídia terminar")
                return
            }
            DownloadLog.init(app)
            DownloadLog.begin("atualização automática no Wi-Fi")
            log(app, "baixando Guren Player ${info.versionName} " +
                "(${info.size} bytes) em segundo plano")
            val file = downloadApk(
                app, info, wifiOnly = true,
                onProgress = { _, _ -> },
                isCancelled = { !SolSettings.autoUpdateWifi(app) }
            )
            if (file == null) {
                log(app, "autoatualização ${info.versionName} não " +
                    "concluiu; o parcial fica guardado e retoma no " +
                    "próximo Wi-Fi/abertura")
                return
            }
            // Saiu uma mais nova enquanto baixava? Descarta esta
            // e baixa direto a nova, sem instalar intermediária.
            val newer = fetchLatest(app, wifiOnly = true)
            if (newer != null &&
                AutoUpdatePolicy.supersedes(
                    newer.versionCode, info.versionCode, installed
                )
            ) {
                log(app, "versão ${newer.versionName} saiu durante " +
                    "o download da ${info.versionName}; baixando " +
                    "direto a mais nova")
                return@repeat
            }
            val readyNow = info.copy(ready = true)
            storeReady(app, readyNow)
            log(app, "Guren Player ${info.versionName} baixado e " +
                "conferido; instalando sozinho quando ocioso")
            notifyOrPresent(app, readyNow)
            return
        }
    }

    // --------------------------------- 2.9.4: instalar sozinho

    private fun canRequestInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 ||
            context.packageManager.canRequestPackageInstalls()

    private fun postponedCode(app: Context): Int = maxOf(
        prefs(app).getInt(KEY_POSTPONED, 0),
        prefs(app).getInt(KEY_POSTPONED_READY, 0)
    )

    private fun installDecisionFor(
        app: Context, info: UpdateInfo, manual: Boolean
    ): AutoUpdatePolicy.InstallDecision =
        AutoUpdatePolicy.installDecision(
            deviceApi = Build.VERSION.SDK_INT,
            targetSdk = try {
                app.applicationInfo.targetSdkVersion
            } catch (t: Throwable) { 34 },
            canRequestInstalls = canRequestInstalls(app),
            playing = PlayerManager.isPlaying || previewPlaying,
            mediaDownloading = mediaDownloading(app),
            installedCode = currentVersionCode(app),
            pendingCode = info.versionCode,
            postponedCode = postponedCode(app),
            manual = manual
        )

    /**
     * Automático com APK pronto: instala sem toque se der;
     * sem permissão, explica uma vez por versão com atalho para
     * a tela do Android (depois de liberar, as próximas são
     * silenciosas). Devolve true se assumiu o caso (instalando,
     * já instalando ou pedindo a permissão); false = caminho
     * antigo de diálogo/notificação.
     */
    private fun tryAutoInstall(
        app: Context, ready: UpdateInfo
    ): Boolean {
        return when (installDecisionFor(app, ready, manual = false)) {
            AutoUpdatePolicy.InstallDecision.SILENT -> {
                val file = validFinalFile(app, ready)
                if (file == null) {
                    // Divergente já foi apagado pelo
                    // validFinalFile; ilegível agora preserva
                    // arquivo e ready para tentar de novo.
                    log(app, "APK pronto ${ready.versionName} não " +
                        "conferiu na hora de instalar")
                    if (!finalFile(app, ready.versionCode).exists()) {
                        clearReady(app)
                    }
                    false
                } else {
                    startSessionInstall(
                        app, ready, file, manual = false
                    ) != SessionStart.FAILED
                }
            }
            AutoUpdatePolicy.InstallDecision.NEED_PERMISSION -> {
                val activity = foreground()
                val asked = prefs(app).getInt(KEY_PERMISSION_ASKED, 0)
                if (activity == null || dialogShowing ||
                    asked >= ready.versionCode ||
                    PlayerManager.isPlaying || previewPlaying ||
                    mediaDownloading(app)
                ) {
                    false
                } else {
                    prefs(app).edit()
                        .putInt(KEY_PERMISSION_ASKED, ready.versionCode)
                        .apply()
                    val file = validFinalFile(app, ready)
                    if (file == null) {
                        false
                    } else {
                        // Diálogo explica e abre a permissão;
                        // voltar dela retoma a instalação.
                        installApk(
                            activity, file,
                            alreadyExplained = false,
                            info = ready, manual = false
                        )
                        true
                    }
                }
            }
            AutoUpdatePolicy.InstallDecision.DEFER_PLAYING -> {
                waitLog(app, "tocando",
                    "atualização ${ready.versionName} pronta; " +
                        "instala sozinha quando a música parar")
                false
            }
            AutoUpdatePolicy.InstallDecision.DEFER_DOWNLOADING -> {
                waitLog(app, "baixando",
                    "atualização ${ready.versionName} pronta; " +
                        "instala sozinha quando o download terminar")
                false
            }
            else -> false
        }
    }

    /**
     * Sessão do PackageInstaller com o APK já conferido
     * (tamanho/SHA-256/pacote/versão/assinatura validados antes
     * e reconferidos aqui). No Android 12+ pede
     * USER_ACTION_NOT_REQUIRED: com a permissão liberada,
     * instala sem tela nenhuma; sem as condições, o sistema
     * devolve STATUS_PENDING_USER_ACTION e o receiver apresenta
     * a confirmação. O marcador "instalando" é gravado com
     * commit() porque o processo morre na troca de versão — é
     * ele que permite avisar "atualizado" na próxima abertura.
     */
    /** Como a tentativa de sessão terminou de imediato. */
    private enum class SessionStart { STARTED, ALREADY, FAILED }

    private fun startSessionInstall(
        app: Context,
        info: UpdateInfo,
        file: File,
        manual: Boolean,
        onSessionAccepted: (() -> Unit)? = null
    ): SessionStart {
        val now = System.currentTimeMillis()
        val p = prefs(app)
        if (installingCode == info.versionCode) {
            return SessionStart.ALREADY
        }
        if (!manual &&
            p.getInt(KEY_INSTALLING_CODE, 0) == info.versionCode &&
            now - p.getLong(KEY_INSTALLING_AT, 0L) < 10L * 60L * 1000L
        ) {
            // Tentativa recente ainda pode estar pendente no
            // sistema (ex.: confirmação esperando toque).
            return SessionStart.ALREADY
        }
        // 2.16.2: confere o MESMO arquivo que será escrito na
        // sessão (antes conferia o finalFile e escrevia o
        // parâmetro, que podiam ser arquivos diferentes).
        when (checkApkFile(app, file, info)) {
            ApkFileCheck.VALID -> Unit
            ApkFileCheck.DIVERGENT -> {
                log(app, "APK ${info.versionName} divergiu antes " +
                    "da sessão de instalação; nada foi instalado")
                if (file.absolutePath ==
                    finalFile(app, info.versionCode).absolutePath
                ) {
                    file.delete()
                    if (p.getInt(KEY_READY_CODE, 0) ==
                        info.versionCode
                    ) {
                        clearReady(app)
                    }
                }
                return SessionStart.FAILED
            }
            ApkFileCheck.UNREADABLE -> {
                log(app, "APK ${info.versionName} ilegível agora " +
                    "antes da sessão; arquivo e ready preservados")
                return SessionStart.FAILED
            }
        }
        installingCode = info.versionCode
        storeReady(app, info.copy(ready = true))
        p.edit()
            .putInt(KEY_INSTALLING_CODE, info.versionCode)
            .putString(KEY_INSTALLING_NAME, info.versionName)
            .putLong(KEY_INSTALLING_AT, now)
            .commit()
        log(app, "preparando sessão de instalação do Guren " +
            "Player ${info.versionName} " +
            if (manual) "(pedido manual)" else "(sozinho, sem toque)")
        Thread {
            var session: PackageInstaller.Session? = null
            try {
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL
                ).apply {
                    setAppPackageName(app.packageName)
                    setSize(file.length())
                    if (Build.VERSION.SDK_INT >= 31) {
                        setRequireUserAction(
                            PackageInstaller.SessionParams
                                .USER_ACTION_NOT_REQUIRED
                        )
                    }
                }
                val sessionId = installer.createSession(params)
                session = installer.openSession(sessionId)
                session.openWrite("base.apk", 0L, file.length())
                    .use { out ->
                        FileInputStream(file).use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                            }
                        }
                        session.fsync(out)
                    }
                val resultIntent = Intent(
                    app, UpdateInstallReceiver::class.java
                ).apply {
                    action = ACTION_INSTALL_RESULT
                    putExtra(EXTRA_INSTALL_CODE, info.versionCode)
                    putExtra(EXTRA_INSTALL_NAME, info.versionName)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= 31) {
                        PendingIntent.FLAG_MUTABLE
                    } else {
                        0
                    }
                val sender = PendingIntent.getBroadcast(
                    app, info.versionCode, resultIntent, flags
                )
                session.commit(sender.intentSender)
                log(app, "sessão de instalação da " +
                    "${info.versionName} aceita pelo Android")
                // Só agora "instalando" é verdade (2.16.2).
                if (onSessionAccepted != null) {
                    mainHandler.post { onSessionAccepted() }
                }
            } catch (t: Throwable) {
                log(app, "sessão de instalação falhou: " +
                    "${t.javaClass.simpleName}: ${t.message}")
                try { session?.abandon() } catch (ignored: Throwable) { }
                mainHandler.post {
                    onInstallFailure(
                        app, info.versionCode, info.versionName,
                        PackageInstaller.STATUS_FAILURE,
                        t.message ?: "", userAborted = false
                    )
                }
            } finally {
                try { session?.close() } catch (ignored: Throwable) { }
            }
        }.start()
        return SessionStart.STARTED
    }

    const val ACTION_INSTALL_RESULT =
        "com.sol.player.UPDATE_INSTALL_RESULT"
    const val EXTRA_INSTALL_CODE = "extra_install_code"
    const val EXTRA_INSTALL_NAME = "extra_install_name"

    /** Resultado da sessão (receiver). Ver UpdateInstallReceiver. */
    internal fun onInstallResult(context: Context, intent: Intent) {
        val app = context.applicationContext
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE
        )
        val code = intent.getIntExtra(EXTRA_INSTALL_CODE, 0)
            .takeIf { it > 0 }
            ?: prefs(app).getInt(KEY_INSTALLING_CODE, 0)
        val name = intent.getStringExtra(EXTRA_INSTALL_NAME)
            ?: prefs(app).getString(KEY_INSTALLING_NAME, null)
            ?: code.toString()
        val message =
            intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                ?: ""
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                installingCode = 0
                log(app, "Guren Player $name instalado")
                announceInstalledIfNeeded(foreground())
            }
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Condições do silencioso não atendidas (Android
                // antigo, permissão, Play Protect): o sistema
                // pede uma confirmação. Com o app aberto,
                // apresenta na hora; fechado, avisa para tocar.
                log(app, "Android pediu confirmação para instalar " +
                    "a $name: $message")
                installingCode = 0
                prefs(app).edit()
                    .putLong(
                        KEY_INSTALLING_AT,
                        System.currentTimeMillis()
                    )
                    .commit()
                @Suppress("DEPRECATION")
                val confirm: Intent? =
                    if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(
                            Intent.EXTRA_INTENT, Intent::class.java
                        )
                    } else {
                        intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    }
                val activity = foreground()
                var launched = false
                // 2.16.3: confirmação (Play Protect/instalador)
                // nunca salta por cima de outro app/jogo. Sem o
                // Guren na frente, espera ele abrir o app: fica
                // o aviso silencioso na gaveta + central, e ao
                // abrir o diálogo de atualização apresenta.
                if (activity != null && confirm != null &&
                    NoticeIntrusionPolicy
                        .mayLaunchInstallConfirmation(true)
                ) {
                    try {
                        confirm.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK
                        )
                        activity.startActivity(confirm)
                        launched = true
                    } catch (t: Throwable) {
                        log(app, "confirmação de instalação não " +
                            "abriu: ${t.javaClass.simpleName}: " +
                            "${t.message}")
                    }
                }
                if (!launched) {
                    SolNotify.updateReady(
                        app, code, name, notifyNow = true
                    )
                }
            }
            else -> {
                onInstallFailure(
                    app, code, name, status, message,
                    userAborted = status ==
                        PackageInstaller.STATUS_FAILURE_ABORTED
                )
            }
        }
    }

    /**
     * Falha da sessão: registra, avisa na central/celular e, com
     * o app aberto, cai para o instalador manual de antes (uma
     * vez por versão). Se foi ele que cancelou a confirmação,
     * respeita e não reabre nada.
     */
    private fun onInstallFailure(
        app: Context,
        code: Int,
        name: String,
        status: Int,
        message: String,
        userAborted: Boolean
    ) {
        installingCode = 0
        prefs(app).edit()
            .remove(KEY_INSTALLING_CODE)
            .remove(KEY_INSTALLING_NAME)
            .remove(KEY_INSTALLING_AT)
            .commit()
        log(app, "instalação da $name não concluiu " +
            "(status $status): $message")
        if (userAborted) return
        SolNotify.updateInstallFailed(app, code, name)
        val activity = foreground() ?: return
        val file = finalFile(app, code)
        if (!file.exists() ||
            prefs(app).getInt(KEY_FALLBACK_CODE, 0) == code
        ) {
            Toast.makeText(
                activity,
                "Não consegui instalar a versão $name agora. " +
                    "A atualização continua guardada; tente de " +
                    "novo em Configurações → Sobre.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        prefs(app).edit().putInt(KEY_FALLBACK_CODE, code).apply()
        log(app, "abrindo o instalador manual para a $name")
        Toast.makeText(
            activity,
            "A instalação automática da versão $name não " +
                "concluiu; abrindo o instalador manual.",
            Toast.LENGTH_LONG
        ).show()
        openInstaller(activity, file)
    }

    /**
     * Depois de atualizar sozinho, o processo antigo morre e o
     * sucesso pode nunca chegar ao receiver. Na próxima
     * abertura, o marcador "instalando" menor/igual à versão
     * instalada vira o aviso "Guren Player atualizado" (central +
     * celular), uma vez por versão. Marcador velho de tentativa
     * que não instalou é limpo para poder tentar de novo.
     */
    private fun announceInstalledIfNeeded(activity: Activity?) {
        val app = (activity?.applicationContext)
            ?: foreground()?.applicationContext ?: return
        val p = prefs(app)
        val installing = p.getInt(KEY_INSTALLING_CODE, 0)
        if (installing <= 0) return
        val installed = currentVersionCode(app)
        if (installing <= installed) {
            val name = p.getString(KEY_INSTALLING_NAME, null)
                ?: currentVersionName(app)
            val already = p.getInt(KEY_NOTIFIED_INSTALLED, 0)
            p.edit()
                .putInt(KEY_NOTIFIED_INSTALLED, installing)
                .remove(KEY_INSTALLING_CODE)
                .remove(KEY_INSTALLING_NAME)
                .remove(KEY_INSTALLING_AT)
                .commit()
            clearReady(app)
            finalFile(app, installing).delete()
            partFile(app, installing).delete()
            if (already < installing) {
                log(app, "Guren Player atualizado para $name")
                SolNotify.updateInstalled(app, installing, name)
                if (activity != null && !SolNotify.canPost(app)) {
                    Toast.makeText(
                        activity,
                        "Guren Player atualizado para $name ✓",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        } else if (System.currentTimeMillis() -
            p.getLong(KEY_INSTALLING_AT, 0L) > 30L * 60L * 1000L
        ) {
            p.edit()
                .remove(KEY_INSTALLING_CODE)
                .remove(KEY_INSTALLING_NAME)
                .remove(KEY_INSTALLING_AT)
                .commit()
            log(app, "tentativa de instalação antiga (código " +
                "$installing) não concluiu; marcador limpo")
        }
    }

    /**
     * Pronto e conferido (2.9.4): se a autoatualização está
     * ligada e dá para instalar sozinho agora (ocioso, permissão
     * liberada, Android 12+), instala sem diálogo nem toque.
     * Tocando/baixando/adiada/sem permissão/Android antigo:
     * apresenta se ocioso, senão sino + notificação, e os
     * gatilhos de ociosidade retomam depois.
     */
    private fun notifyOrPresent(
        app: Context, ready: UpdateInfo, forceNotify: Boolean = false
    ) {
        mainHandler.post {
            if (SolSettings.autoUpdateWifi(app) &&
                tryAutoInstall(app, ready)
            ) {
                return@post
            }
            val activity = foreground()
            val presented = activity != null &&
                presentReady(activity, force = false)
            // Notificação do sistema uma vez por versão pronta:
            // reabrir o app não repete o aviso; a central guarda.
            val alreadyNotified =
                prefs(app).getInt(KEY_NOTIFIED_READY, 0) ==
                    ready.versionCode
            val notifyNow = !presented &&
                (forceNotify || !alreadyNotified)
            SolNotify.updateReady(
                app, ready.versionCode, ready.versionName,
                notifyNow = notifyNow
            )
            if (presented || notifyNow) {
                prefs(app).edit()
                    .putInt(KEY_NOTIFIED_READY, ready.versionCode)
                    .apply()
            }
        }
    }

    private fun waitLog(app: Context, reason: String, line: String) {
        if (lastWaitReason == reason) return
        lastWaitReason = reason
        DownloadLog.init(app)
        DownloadLog.begin("atualização automática no Wi-Fi")
        DownloadLog.log(line)
    }

    private fun log(app: Context, line: String) {
        DownloadLog.init(app)
        DownloadLog.log("atualização: $line")
    }

    private fun fetchUpdateInfo(
        app: Context,
        wifiOnly: Boolean
    ): UpdateInfo? {
        var connection: HttpURLConnection? = null
        return try {
            connection = openFollowingRedirects(
                app, UPDATE_JSON_URL, wifiOnly, offset = 0L
            ) ?: return null
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                log(app, "version.json HTTP ${connection.responseCode}")
                return null
            }
            val body = connection.inputStream.bufferedReader()
                .use { it.readText() }
            UpdateLogic.parse(body)
        } catch (t: Throwable) {
            log(app, "version.json falhou: " +
                "${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            try { connection?.disconnect() } catch (ignored: Throwable) { }
        }
    }

    // ------------------------------------------------------------ download

    /**
     * Abre conexão seguindo redirecionamentos do Drive na mão,
     * conferindo cada destino e mantendo o Range da retomada.
     * Com [wifiOnly], a conexão nasce presa à rede Wi-Fi: se o
     * Wi-Fi cair, ela falha em vez de migrar para dados móveis.
     */
    private fun openFollowingRedirects(
        app: Context,
        startUrl: String,
        wifiOnly: Boolean,
        offset: Long
    ): HttpURLConnection? {
        var url = startUrl
        repeat(6) {
            val parsed = URL(url)
            val connection = if (wifiOnly) {
                val network = wifiNetwork(app) ?: return null
                network.openConnection(parsed) as HttpURLConnection
            } else {
                parsed.openConnection() as HttpURLConnection
            }
            connection.apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", "GurenPlayer-Android")
                if (offset > 0L) {
                    setRequestProperty("Range", "bytes=$offset-")
                }
            }
            val code = connection.responseCode
            if (code in intArrayOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) return null
                val next = URL(parsed, location)
                if (!UpdateLogic.isTrustedRedirect(next.toString())) {
                    log(app, "redirecionamento recusado: ${next.host}")
                    return null
                }
                url = next.toString()
            } else {
                return connection
            }
        }
        return null
    }

    /**
     * Baixa (ou retoma) o APK e só devolve arquivo conferido:
     * tamanho, SHA-256, ZIP, pacote, versão e assinatura. Parcial
     * interrompido fica guardado; divergente é apagado e nunca
     * oferecido para instalar.
     */
    private fun downloadApk(
        app: Context,
        info: UpdateInfo,
        wifiOnly: Boolean,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean
    ): File? = synchronized(downloadLock) {
        downloadingCode = info.versionCode
        try {
            downloadApkInner(
                app, info, wifiOnly, onProgress, isCancelled
            )
        } finally {
            downloadingCode = 0
        }
    }

    private fun downloadApkInner(
        app: Context,
        info: UpdateInfo,
        wifiOnly: Boolean,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean
    ): File? {
        if (!UpdateLogic.isTrustedApkUrl(info.apkUrl)) {
            log(app, "apkUrl recusada: ${info.apkUrl}")
            return null
        }
        validFinalFile(app, info)?.let { return it }
        if (finalFile(app, info.versionCode).exists()) {
            // Existe mas ilegível agora (divergente já teria
            // sido apagado): não baixa por cima nem descarta.
            log(app, "APK final da ${info.versionName} ilegível " +
                "agora; preservado para conferir depois")
            return null
        }
        val part = partFile(app, info.versionCode)
        val urls = listOf(
            info.apkUrl, UpdateLogic.withConfirm(info.apkUrl)
        ).distinct()
        var attempt = 0
        while (attempt < urls.size + 1) {
            if (isCancelled()) return null
            val url = urls[minOf(attempt, urls.lastIndex)]
            attempt++
            var connection: HttpURLConnection? = null
            try {
                var offset = AutoUpdatePolicy.resumeOffset(
                    if (part.exists()) part.length() else 0L,
                    info.size
                )
                if (offset == 0L && part.exists() &&
                    info.size > 0L && part.length() >= info.size
                ) {
                    // Parcial completo ou maior: confere antes de
                    // descartar; divergente recomeça limpo,
                    // ilegível agora fica guardado (2.16.2).
                    when (checkApkFile(app, part, info)) {
                        ApkFileCheck.VALID ->
                            return promotePart(app, part, info)
                        ApkFileCheck.UNREADABLE -> return null
                        ApkFileCheck.DIVERGENT -> part.delete()
                    }
                }
                connection = openFollowingRedirects(
                    app, url, wifiOnly, offset
                )
                if (connection == null) {
                    log(app, "download sem conexão " +
                        "(tentativa $attempt)")
                    continue
                }
                val code = connection.responseCode
                if (code == 416) {
                    // Intervalo inválido: parcial completo confere
                    // ou recomeça do zero na próxima tentativa.
                    if (info.size > 0L && part.exists() &&
                        part.length() == info.size
                    ) {
                        when (checkApkFile(app, part, info)) {
                            ApkFileCheck.VALID ->
                                return promotePart(app, part, info)
                            ApkFileCheck.UNREADABLE -> return null
                            ApkFileCheck.DIVERGENT -> Unit
                        }
                    }
                    part.delete()
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK && code != 206) {
                    log(app, "download HTTP $code " +
                        "(tentativa $attempt)")
                    continue
                }
                if (code == 206) {
                    val range = connection.getHeaderField("Content-Range")
                    val start = range
                        ?.substringAfter("bytes ", "")
                        ?.substringBefore("-")
                        ?.toLongOrNull()
                    if (start != offset) {
                        log(app, "Content-Range inesperado: $range")
                        part.delete()
                        continue
                    }
                } else {
                    // Servidor ignorou o Range: recomeça do zero.
                    offset = 0L
                }
                var done = offset
                var wifiCheckAt = done + 512L * 1024L
                connection.inputStream.use { input ->
                    FileOutputStream(part, offset > 0L).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (isCancelled()) return null
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            done += read
                            if (wifiOnly && done >= wifiCheckAt) {
                                wifiCheckAt = done + 512L * 1024L
                                if (!isOnWifi(app)) {
                                    log(app, "Wi-Fi caiu no meio; " +
                                        "parcial guardado em $done " +
                                        "bytes para retomar")
                                    return null
                                }
                            }
                            onProgress(done, info.size)
                        }
                    }
                }
                if (info.size > 0L && done < info.size) {
                    log(app, "download interrompido em $done de " +
                        "${info.size} bytes; retoma de onde parou")
                    continue
                }
                when (checkApkFile(app, part, info)) {
                    ApkFileCheck.VALID ->
                        return promotePart(app, part, info)
                    ApkFileCheck.UNREADABLE -> {
                        log(app, "APK baixado ilegível agora na " +
                            "conferência; parcial guardado para " +
                            "conferir depois, sem apagar")
                        return null
                    }
                    ApkFileCheck.DIVERGENT -> {
                        log(app, "APK baixado divergiu " +
                            "(tamanho/hash/pacote/assinatura); " +
                            "apagado, nunca oferecido para instalar")
                        part.delete()
                        continue
                    }
                }
            } catch (t: Throwable) {
                log(app, "download falhou (tentativa $attempt): " +
                    "${t.javaClass.simpleName}: ${t.message}")
            } finally {
                try { connection?.disconnect() } catch (ignored: Throwable) { }
            }
        }
        return null
    }

    private fun promotePart(
        app: Context,
        part: File,
        info: UpdateInfo
    ): File? {
        val target = finalFile(app, info.versionCode)
        if (target.exists()) {
            when (checkApkFile(app, target, info)) {
                ApkFileCheck.VALID -> {
                    part.delete()
                    storeReady(app, info)
                    return target
                }
                // Ilegível agora: não apaga o final pronto para
                // promover o parcial por cima (2.16.2).
                ApkFileCheck.UNREADABLE -> return null
                ApkFileCheck.DIVERGENT -> target.delete()
            }
        }
        if (!part.renameTo(target)) {
            try {
                part.copyTo(target, overwrite = true)
                part.delete()
            } catch (t: Throwable) {
                log(app, "não consegui guardar o APK conferido: " +
                    "${t.javaClass.simpleName}: ${t.message}")
                return null
            }
        }
        storeReady(app, info)
        log(app, "APK ${info.versionName} baixado e validado " +
            "(${target.length()} bytes)")
        return target
    }

    // ------------------------------------------------------------ manual

    /**
     * Atualizar agora (manual): reconsulta o version.json antes
     * de baixar/instalar e vai direto para a versão mais
     * recente, mesmo que o aviso fosse de uma intermediária
     * (2.7.1). Só sem conseguir consultar usa o aviso/APK que
     * já estava no aparelho.
     */
    fun startUpdate(activity: Activity, info: UpdateInfo) {
        val app = activity.applicationContext
        if (!manualBusy.compareAndSet(false, true)) {
            Toast.makeText(
                activity, "A atualização já está baixando…",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        if (!UpdateLogic.isTrustedApkUrl(info.apkUrl)) {
            manualBusy.set(false)
            log(app, "apkUrl recusada: ${info.apkUrl}")
            Toast.makeText(
                activity,
                "Endereço de atualização não reconhecido. " +
                    "Nada foi baixado.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        cancelRequested = false
        val bar = ProgressBar(
            activity, null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            isIndeterminate = true
        }
        val label = TextView(activity).apply {
            text = "Verificando a versão mais recente…"
            setPadding(48, 24, 48, 8)
        }
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(label)
            addView(
                bar,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 48
                ).apply { setMargins(48, 8, 48, 24) }
            )
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Atualizando o Guren Player")
            .setView(layout)
            .setNegativeButton("Cancelar") { _, _ ->
                cancelRequested = true
            }
            .setCancelable(false)
            .show()
        Thread {
            DownloadLog.init(app)
            DownloadLog.begin("atualização manual")
            val installed = currentVersionCode(app)
            var target: UpdateInfo = info
            var result: File? = null
            var upToDate = false
            // Até 3 voltas: se sair uma mais nova durante o
            // download, descarta a baixada e baixa direto a nova.
            for (round in 0 until 3) {
                if (cancelRequested) break
                val fetched = if (hasNetwork(app)) {
                    fetchLatest(app, wifiOnly = false)
                } else {
                    null
                }
                when {
                    fetched == null -> {
                        // Sem consulta: vale a versão já conhecida
                        // (aviso atual ou a mais nova já vista).
                    }
                    fetched.versionCode <= installed -> {
                        upToDate = true
                        break
                    }
                    else -> target = fetched
                }
                if (target.versionCode <= installed) {
                    upToDate = true
                    break
                }
                if (!UpdateLogic.isTrustedApkUrl(target.apkUrl)) {
                    log(app, "apkUrl recusada: ${target.apkUrl}")
                    result = null
                    break
                }
                val ready = readyInfo(app)
                if (ready != null &&
                    ready.versionCode == target.versionCode
                ) {
                    result = finalFile(app, ready.versionCode)
                    // Já é a mais recente consultada: instala.
                    break
                }
                activity.runOnUiThread {
                    label.text = "Baixando Guren Player " +
                        "${target.versionName}…"
                    bar.isIndeterminate = target.size <= 0
                }
                result = downloadApk(
                    app, target, wifiOnly = false,
                    onProgress = { done, total ->
                        activity.runOnUiThread {
                            if (total > 0) {
                                bar.isIndeterminate = false
                                bar.progress =
                                    (done * 100 / total).toInt()
                                label.text = "Baixando Guren Player " +
                                    "${target.versionName}… " +
                                    "${done / 1024} KB de " +
                                    "${total / 1024} KB"
                            }
                        }
                    },
                    isCancelled = { cancelRequested }
                )
                if (result == null || cancelRequested) break
                // Reconsulta antes de instalar: nunca instalar
                // intermediária se já saiu uma mais nova.
                val newer = if (hasNetwork(app)) {
                    fetchLatest(app, wifiOnly = false)
                } else {
                    null
                }
                if (newer != null &&
                    AutoUpdatePolicy.supersedes(
                        newer.versionCode,
                        target.versionCode,
                        installed
                    )
                ) {
                    log(app, "versão ${newer.versionName} saiu " +
                        "durante o download da " +
                        "${target.versionName}; baixando direto " +
                        "a mais nova")
                    result = null
                    target = newer
                    continue
                }
                break
            }
            manualBusy.set(false)
            activity.runOnUiThread {
                dialog.dismiss()
                when {
                    cancelRequested -> Toast.makeText(
                        activity,
                        "Download pausado — continua de onde parou " +
                            "na próxima vez.",
                        Toast.LENGTH_LONG
                    ).show()
                    upToDate -> Toast.makeText(
                        activity,
                        "Você já está na versão mais recente " +
                            "(${currentVersionName(activity)}).",
                        Toast.LENGTH_LONG
                    ).show()
                    result != null -> {
                        storeReady(app, target.copy(ready = true))
                        installApk(
                            activity, result,
                            alreadyExplained = true,
                            info = target, manual = true
                        )
                    }
                    else -> Toast.makeText(
                        activity,
                        "Não consegui baixar a atualização. O " +
                            "detalhe ficou em Baixar → engrenagem → " +
                            "Último log.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    // ------------------------------------------------------------ instalar

    /**
     * Apresenta a atualização pronta — mas, se a última consulta
     * já passou de 30 min, reconsulta antes: se saiu uma versão
     * mais nova, a pronta antiga é descartada e o aviso passa a
     * ser da mais recente, sem instalar intermediária (2.7.1).
     * Sem [force], só com o app aberto, sem tocar música, sem
     * baixar mídia e sem ter sido adiada nesta versão.
     */
    fun presentReady(activity: Activity, force: Boolean): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        if (dialogShowing) return true
        val app = activity.applicationContext
        val ready = readyInfo(app) ?: return false
        if (refreshBusy.get()) return true
        val autoWifi = SolSettings.autoUpdateWifi(app)
        val canRecheck = hasNetwork(app) &&
            (!autoWifi || isOnWifi(app))
        val action = AutoUpdatePolicy.pendingAction(
            installedCode = currentVersionCode(app),
            pendingCode = ready.versionCode,
            publishedCode = null,
            checkDue = checkDue(app, force = false),
            force = false
        )
        if (action == AutoUpdatePolicy.PendingAction.RECHECK_FIRST &&
            canRecheck
        ) {
            refreshBeforePresent(activity, ready, force)
            return true
        }
        return presentReadyInternal(activity, ready, force)
    }

    private fun refreshBeforePresent(
        activity: Activity,
        ready: UpdateInfo,
        force: Boolean
    ) {
        if (!refreshBusy.compareAndSet(false, true)) return
        val app = activity.applicationContext
        Thread {
            try {
                val autoWifi = SolSettings.autoUpdateWifi(app)
                val fetched = fetchLatest(
                    app, wifiOnly = autoWifi
                )
                mainHandler.post {
                    if (activity.isFinishing ||
                        activity.isDestroyed
                    ) {
                        return@post
                    }
                    val installed = currentVersionCode(app)
                    when {
                        fetched != null &&
                            fetched.versionCode <= installed -> {
                            discardPendingFiles(
                                app, ready.versionCode
                            )
                            if (force) {
                                Toast.makeText(
                                    activity,
                                    "Você já está na versão mais " +
                                        "recente (" +
                                        currentVersionName(activity) +
                                        ").",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        fetched != null &&
                            fetched.versionCode >
                                ready.versionCode -> {
                            // A antiga já foi descartada em
                            // applyFetched. Baixa/avisa só a nova.
                            if (autoWifi && isOnWifi(app)) {
                                autoCheckAsync(app, force = false)
                            } else if (force ||
                                AutoUpdatePolicy.shouldPrompt(
                                    installed,
                                    fetched.versionCode,
                                    maxOf(
                                        prefs(app).getInt(
                                            KEY_POSTPONED, 0
                                        ),
                                        prefs(app).getInt(
                                            KEY_POSTPONED_READY, 0
                                        )
                                    ),
                                    manual = false
                                ) &&
                                prefs(app).getInt(
                                    KEY_PROMPTED_REMOTE, 0
                                ) < fetched.versionCode &&
                                !PlayerManager.isPlaying &&
                                !previewPlaying &&
                                !mediaDownloading(app)
                            ) {
                                showUpdateDialog(activity, fetched)
                            }
                        }
                        else -> {
                            // Continua sendo a mais recente (ou
                            // não deu para consultar): apresenta.
                            readyInfo(app)?.let {
                                presentReadyInternal(
                                    activity, it, force
                                )
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                log(app, "reconsulta antes do aviso falhou: " +
                    "${t.javaClass.simpleName}: ${t.message}")
            } finally {
                refreshBusy.set(false)
            }
        }.start()
    }

    private fun presentReadyInternal(
        activity: Activity,
        ready: UpdateInfo,
        force: Boolean
    ): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        if (dialogShowing) return true
        val app = activity.applicationContext
        if (!force) {
            if (prefs(app).getInt(KEY_POSTPONED_READY, 0) >=
                ready.versionCode
            ) {
                return false
            }
            // 2.9.4: autoatualização ligada e ocioso instala
            // sozinho, sem diálogo. Tocando/baixando/sem
            // permissão/Android antigo segue o caminho abaixo.
            if (SolSettings.autoUpdateWifi(app) &&
                tryAutoInstall(app, ready)
            ) {
                return true
            }
            val canPresent = AutoUpdatePolicy.shouldPresentInstaller(
                appForeground = true,
                playing = PlayerManager.isPlaying || previewPlaying,
                mediaDownloading = mediaDownloading(app),
                ready = true
            )
            if (!canPresent) return false
        }
        dialogShowing = true
        AlertDialog.Builder(activity)
            .setTitle(
                "${UpdateTexts.READY_TITLE} — " +
                    ready.versionName
            )
            .setView(
                updateNotesView(
                    activity, ready.notes,
                    intro = UpdateTexts.readyBody(ready.versionName)
                )
            )
            .setPositiveButton("Instalar agora") { _, _ ->
                // startUpdate reconsulta e só instala a última.
                startUpdate(activity, ready)
            }
            .setNegativeButton("Depois") { _, _ ->
                prefs(app).edit()
                    .putInt(KEY_POSTPONED_READY, ready.versionCode)
                    .apply()
                Toast.makeText(
                    activity,
                    "Tudo bem — o aviso fica no sino para quando " +
                        "quiser instalar.",
                    Toast.LENGTH_LONG
                ).show()
            }
            .setOnDismissListener { dialogShowing = false }
            .show()
        return true
    }

    /**
     * Instala o APK conferido pela sessão do PackageInstaller
     * (2.9.4): silencioso quando o Android permite, senão o
     * sistema apresenta uma confirmação. Sem a permissão de
     * instalar liberada, explica uma vez e abre a tela do
     * Android — voltar dela retoma daqui, e as próximas
     * atualizações já são silenciosas. O instalador manual
     * antigo (ACTION_VIEW) só entra como reserva se a sessão
     * falhar (ver onInstallFailure).
     */
    fun installApk(
        activity: Activity,
        apk: File,
        alreadyExplained: Boolean = false,
        info: UpdateInfo? = null,
        manual: Boolean = true
    ) {
        if (!apk.exists()) {
            Toast.makeText(
                activity,
                "O arquivo da atualização não está mais aqui. " +
                    "Verifique de novo em Configurações → Sobre.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val app = activity.applicationContext
        val target = info ?: readyInfo(app) ?: storedRemote(app)
        // 2.16.2: valida o mesmo arquivo que vai para a sessão.
        // Se o parâmetro não é o arquivo final da versão mas o
        // final existe, instala o final conferido; divergente
        // não instala nem anuncia, ilegível agora preserva
        // arquivo e ready para tentar de novo.
        var installFile = apk
        if (target != null) {
            val expected = finalFile(app, target.versionCode)
            if (apk.absolutePath != expected.absolutePath &&
                expected.exists()
            ) {
                installFile = expected
            }
            when (checkApkFile(app, installFile, target)) {
                ApkFileCheck.VALID ->
                    storeReady(app, target.copy(ready = true))
                ApkFileCheck.DIVERGENT -> {
                    if (installFile.absolutePath ==
                        expected.absolutePath
                    ) {
                        installFile.delete()
                        if (prefs(app).getInt(KEY_READY_CODE, 0) ==
                            target.versionCode
                        ) {
                            clearReady(app)
                        }
                    }
                    Toast.makeText(
                        activity,
                        "O arquivo da atualização não confere " +
                            "com a versão ${target.versionName}; " +
                            "não instalei nada. Verifique de novo " +
                            "em Configurações → Sobre.",
                        Toast.LENGTH_LONG
                    ).show()
                    return
                }
                ApkFileCheck.UNREADABLE -> {
                    storeReady(app, target.copy(ready = true))
                    Toast.makeText(
                        activity,
                        "Não consegui ler o arquivo da " +
                            "atualização agora. Ele continua " +
                            "guardado; tente de novo em instantes.",
                        Toast.LENGTH_LONG
                    ).show()
                    return
                }
            }
        }
        if (!canRequestInstalls(activity)) {
            prefs(activity).edit()
                .putString(KEY_PENDING_APK, installFile.absolutePath)
                .apply()
            AlertDialog.Builder(activity)
                .setTitle("Permitir a instalação")
                .setMessage(
                    "Pra o Guren Player se atualizar sozinho, o " +
                        "Android pede uma permissão única: permitir " +
                        "que ele instale aplicativos. Toque em " +
                        "Permitir, ligue a chave na tela seguinte e " +
                        "volte — a instalação continua daqui e as " +
                        "próximas atualizações já acontecem sem " +
                        "você tocar em nada.\n\n" +
                        UpdateTexts.PLAY_PROTECT_TITLE + "\n" +
                        UpdateTexts.PLAY_PROTECT_BODY
                )
                .setPositiveButton("Permitir") { _, _ ->
                    try {
                        activity.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${activity.packageName}")
                            )
                        )
                    } catch (t: Throwable) {
                        Toast.makeText(
                            activity,
                            "Abra Configurações do Android → " +
                                "Aplicativos → Guren Player → Instalar " +
                                "apps desconhecidos.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                .setNegativeButton("Depois") { _, _ ->
                    // 2.14.0: "Depois" cancela a instalação
                    // pendente de verdade.
                    prefs(activity).edit()
                        .remove(KEY_PENDING_APK).apply()
                }
                .show()
            return
        }
        if (target == null) {
            // Sem metadados conferidos não há sessão segura:
            // reserva manual de antes.
            log(app, "instalar sem metadados da versão; " +
                "abrindo o instalador manual")
            openInstaller(activity, apk)
            return
        }
        val readyTarget = target
        // "Instalando" só depois que o Android aceita a sessão;
        // falha ao começar avisa na hora, sem fingir progresso.
        fun beginInstall() {
            val result = startSessionInstall(
                app, readyTarget, installFile, manual
            ) {
                if (manual) {
                    Toast.makeText(
                        app,
                        "Instalando o Guren Player " +
                            "${readyTarget.versionName}…",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            when (result) {
                SessionStart.STARTED -> Unit
                SessionStart.ALREADY -> if (manual) {
                    Toast.makeText(
                        activity,
                        "A instalação da versão " +
                            "${readyTarget.versionName} já está em " +
                            "andamento.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                SessionStart.FAILED -> Toast.makeText(
                    activity,
                    "Não consegui começar a instalação agora. " +
                        "A atualização continua guardada; tente " +
                        "de novo em Configurações → Sobre.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        val decision = installDecisionFor(app, readyTarget, manual)
        if (decision == AutoUpdatePolicy.InstallDecision.CONFIRM &&
            !alreadyExplained
        ) {
            // Android antigo: uma confirmação do sistema, com a
            // explicação do Play Protect antes.
            AlertDialog.Builder(activity)
                .setTitle(UpdateTexts.PLAY_PROTECT_TITLE)
                .setMessage(UpdateTexts.PLAY_PROTECT_BODY)
                .setPositiveButton("Instalar") { _, _ ->
                    beginInstall()
                }
                .setNegativeButton("Depois", null)
                .show()
            return
        }
        beginInstall()
    }

    /**
     * Voltou da tela de permissão: se a consulta já venceu,
     * reconsulta antes — se saiu uma mais nova, descarta esta
     * e avisa/baixa direto a mais recente (2.7.1).
     */
    fun resumePendingInstall(activity: Activity) {
        val app = activity.applicationContext
        val path = prefs(app).getString(KEY_PENDING_APK, null)
            ?: return
        val apk = File(path)
        if (!apk.exists()) {
            prefs(app).edit().remove(KEY_PENDING_APK).apply()
            return
        }
        if (Build.VERSION.SDK_INT >= 26 &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            return
        }
        val code = Regex("multi-play-(\\d+)\\.apk")
            .matchEntire(apk.name)
            ?.groupValues?.get(1)?.toIntOrNull() ?: 0
        // 2.14.0: pendente de versão igual/menor nunca instala.
        if (code in 1..currentVersionCode(app)) {
            prefs(app).edit().remove(KEY_PENDING_APK).apply()
            return
        }
        val autoWifi = SolSettings.autoUpdateWifi(app)
        val canRecheck = code > currentVersionCode(app) &&
            checkDue(app, force = false) && hasNetwork(app) &&
            (!autoWifi || isOnWifi(app))
        if (!canRecheck) {
            prefs(app).edit().remove(KEY_PENDING_APK).apply()
            // Permissão liberada: instala (silencioso se der).
            installApk(
                activity, apk, alreadyExplained = false,
                info = readyInfo(app) ?: storedRemote(app),
                manual = true
            )
            return
        }
        if (!refreshBusy.compareAndSet(false, true)) return
        Thread {
            try {
                val fetched = fetchLatest(app, wifiOnly = autoWifi)
                mainHandler.post {
                    if (activity.isFinishing ||
                        activity.isDestroyed
                    ) {
                        return@post
                    }
                    prefs(app).edit()
                        .remove(KEY_PENDING_APK).apply()
                    when {
                        fetched != null &&
                            fetched.versionCode >
                                currentVersionCode(app) &&
                            fetched.versionCode > code -> {
                            if (autoWifi && isOnWifi(app)) {
                                autoCheckAsync(app, force = false)
                            } else {
                                showUpdateDialog(activity, fetched)
                            }
                        }
                        fetched != null &&
                            fetched.versionCode <=
                                currentVersionCode(app) -> {
                            discardPendingFiles(app, code)
                            Toast.makeText(
                                activity,
                                "Você já está na versão mais " +
                                    "recente (" +
                                    currentVersionName(activity) +
                                    ").",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        apk.exists() -> installApk(
                            activity, apk,
                            alreadyExplained = false,
                            info = readyInfo(app)
                                ?: storedRemote(app),
                            manual = true
                        )
                    }
                }
            } catch (t: Throwable) {
                log(app, "reconsulta pós-permissão falhou: " +
                    "${t.javaClass.simpleName}: ${t.message}")
            } finally {
                refreshBusy.set(false)
            }
        }.start()
    }

    private fun openInstaller(activity: Activity, apk: File) {
        try {
            val uri = Uri.Builder()
                .scheme("content")
                .authority(UpdateFileProvider.AUTHORITY)
                .appendPath(apk.name)
                .build()
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    uri, "application/vnd.android.package-archive"
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(intent)
        } catch (t: Throwable) {
            log(activity, "instalador não abriu: " +
                "${t.javaClass.simpleName}: ${t.message}")
            Toast.makeText(
                activity,
                "Não consegui abrir o instalador. O detalhe ficou " +
                    "em Baixar → engrenagem → Último log.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}

/**
 * Job periódico da autoatualização (2.3.0; 2.9.2 em qualquer
 * rede para avisar): consulta, baixa no Wi-Fi e, ocioso,
 * instala sozinho (2.9.4).
 */
class UpdateJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        UpdateChecker.autoCheckAsync(applicationContext, force = true) {
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}

/**
 * Resultado da sessão de instalação da própria atualização
 * (2.9.4): sucesso, confirmação pendente do sistema ou falha.
 * Não exportado no manifesto — só o PendingIntent criado pelo
 * próprio app entrega aqui.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        UpdateChecker.onInstallResult(context, intent)
    }
}

/** Lógica pura da atualização (testável na JVM). */
object UpdateLogic {

    enum class Decision { SHOW, UP_TO_DATE, POSTPONED }

    /** Silenciosa no máximo a cada 30 min (2.7.1; antes 1x/dia). */
    const val CHECK_INTERVAL_MS = 30L * 60L * 1000L

    fun shouldCheckNow(lastCheckMs: Long, nowMs: Long): Boolean =
        lastCheckMs <= 0 || nowMs - lastCheckMs >= CHECK_INTERVAL_MS

    fun decide(
        installed: Int, published: Int, postponed: Int, manual: Boolean
    ): Decision = when {
        published <= installed -> Decision.UP_TO_DATE
        !manual && published <= postponed -> Decision.POSTPONED
        else -> Decision.SHOW
    }

    fun parse(body: String): UpdateChecker.UpdateInfo? = try {
        val json = JSONObject(body)
        val versionCode = json.optInt("versionCode", 0)
        val apkUrl = json.optString("apkUrl", "")
        if (versionCode <= 0 || apkUrl.isEmpty()) null
        else UpdateChecker.UpdateInfo(
            versionCode = versionCode,
            versionName = json.optString(
                "versionName", versionCode.toString()
            ),
            apkUrl = apkUrl,
            notes = json.optString("notes", ""),
            sha256 = json.optString("sha256", "").trim(),
            size = json.optLong("size", 0L)
        )
    } catch (t: Throwable) { null }

    fun isTrustedApkUrl(url: String): Boolean {
        val parsed = try { URL(url) } catch (t: Throwable) {
            return false
        }
        if (!parsed.protocol.equals("https", ignoreCase = true)) {
            return false
        }
        val host = parsed.host.lowercase()
        if (host != "drive.google.com" &&
            host != "drive.usercontent.google.com"
        ) {
            return false
        }
        return url.contains(UpdateChecker.APK_FILE_ID)
    }

    /** Destino de redirecionamento do Drive (download direto). */
    fun isTrustedRedirect(url: String): Boolean {
        val parsed = try { URL(url) } catch (t: Throwable) {
            return false
        }
        if (!parsed.protocol.equals("https", ignoreCase = true)) {
            return false
        }
        val host = parsed.host.lowercase()
        return host == "drive.google.com" ||
            host == "drive.usercontent.google.com" ||
            host.endsWith(".googleusercontent.com")
    }

    fun withConfirm(url: String): String = when {
        url.contains("confirm=") -> url
        url.contains("?") -> "$url&confirm=t"
        else -> "$url?confirm=t"
    }

    fun looksLikeApk(head: ByteArray): Boolean =
        head.size >= 4 && head[0] == 'P'.code.toByte() &&
            head[1] == 'K'.code.toByte() &&
            head[2] == 3.toByte() && head[3] == 4.toByte()
}


/**
 * Notas da atualização em tópicos (2.8.0). O version.json traz
 * uma novidade por linha; texto antigo em parágrafo é quebrado
 * em frases. No máximo 6 tópicos curtos e diretos.
 */
object UpdateNotes {

    const val MAX_BULLETS = 6

    fun bullets(notes: String): List<String> {
        val raw = notes.trim()
        if (raw.isBlank()) return listOf("Correções e melhorias.")
        val lines = raw.lines()
            .map { it.trim().trimStart('•', '-', '–', ' ').trim() }
            .filter { it.isNotBlank() }
        val items = if (lines.size >= 2) {
            lines
        } else {
            // Parágrafo antigo: uma frase por tópico.
            raw.split(Regex("""(?<=[.!])\s+"""))
                .map { it.trim() }
                .filter { it.isNotBlank() }
        }
        return items.take(MAX_BULLETS).map { item ->
            val clean = item.replace(Regex("""\s+"""), " ").trim()
            if (clean.length <= 110) clean
            else clean.take(107).trimEnd() + "…"
        }.ifEmpty { listOf("Correções e melhorias.") }
    }
}
