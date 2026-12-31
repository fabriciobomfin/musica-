package com.sol.player

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * Central de notificações (1.10.0): sino com badge, registros
 * persistidos (download concluído/falhou, vídeo novo) e
 * notificação silenciosa do celular, só na gaveta.
 * 2.16.3: nenhum aviso espia no meio da tela (heads-up) —
 * o Fabricio estava numa partida e o aviso de atualização
 * surgiu por cima do jogo. Em outro app, no máximo gaveta
 * silenciosa + registro na central com selo na engrenagem.
 * 2.8.0: o aviso rápido no topo do app foi removido a pedido
 * do Fabricio — ele duplicava a notificação do celular uma
 * sobre a outra. Ficam a do celular (boa fora do app) e o
 * registro na central, para olhar depois.
 *
 * A central é a fonte da verdade dentro do app: mesmo negando a
 * permissão de notificação do Android, o registro fica salvo aqui e
 * o aviso interno continua aparecendo (lição da 1.7.1: permissão de
 * notificação nunca bloqueia biblioteca nem download).
 */

object NotificationTypes {
    const val DOWNLOAD_DONE = "download_done"
    const val DOWNLOAD_FAILED = "download_failed"

    /** 2.16.2: pulado por já ter equivalente na biblioteca. */
    const val DOWNLOAD_SKIPPED = "download_skipped"
    const val NEW_VIDEO = "new_video"

    /** 2.3.0: atualização baixada no Wi-Fi, pronta p/ instalar. */
    const val UPDATE_READY = "update_ready"

    /** 2.9.2: versão nova publicada, ainda não baixada. */
    const val UPDATE_AVAILABLE = "update_available"

    /** 2.9.4: instalou sozinho; aviso depois de atualizar. */
    const val UPDATE_INSTALLED = "update_installed"

    /** 2.9.4: instalação automática falhou; toque tenta de novo. */
    const val UPDATE_FAILED = "update_failed"
}


/**
 * 2.16.3: regra de não interrupção, pura e testável.
 * Aviso de atualização (e qualquer aviso do app) nunca espia
 * no meio da tela de outro app: em segundo plano, ou com o
 * app ocupado (tocando/baixando), é gaveta silenciosa +
 * central; o diálogo só aparece dentro do app, ocioso, uma
 * vez por versão. Importância LOW (2) não gera heads-up,
 * som nem vibração; HIGH (4) gerava o espiar sobre o jogo.
 */
object NoticeIntrusionPolicy {
    /** NotificationManager.IMPORTANCE_LOW. */
    const val QUIET_IMPORTANCE = 2

    /** A partir daqui o Android espia na tela (heads-up). */
    const val HEADS_UP_IMPORTANCE = 4

    enum class Presentation { IN_APP_DIALOG, QUIET_DRAWER }

    fun updatePresentation(
        appInForeground: Boolean,
        busyPlayingOrDownloading: Boolean,
        alreadyPromptedThisVersion: Boolean
    ): Presentation =
        if (appInForeground && !busyPlayingOrDownloading &&
            !alreadyPromptedThisVersion
        ) {
            Presentation.IN_APP_DIALOG
        } else {
            Presentation.QUIET_DRAWER
        }

    /** Confirmação do sistema só abre com o app na frente. */
    fun mayLaunchInstallConfirmation(
        appInForeground: Boolean
    ): Boolean = appInForeground
}

data class AppNotification(
    val id: String,
    val type: String,
    val title: String,
    val body: String,
    val channelId: String = "",
    val channelName: String = "",
    val videoId: String = "",
    val isAudio: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val read: Boolean = false,
    /** Chave de dedupe (ex.: vídeo novo); vazia = sempre registra. */
    val dedupeKey: String = ""
)

/** Lógica pura da central, testável na JVM. */
object NotificationCenterOps {

    const val MAX_ITEMS = 100

    fun toJson(items: List<AppNotification>): String {
        val array = JSONArray()
        for (item in items) {
            array.put(JSONObject().apply {
                put("id", item.id)
                put("type", item.type)
                put("title", item.title)
                put("body", item.body)
                put("channelId", item.channelId)
                put("channelName", item.channelName)
                put("videoId", item.videoId)
                put("isAudio", item.isAudio)
                put("createdAt", item.createdAt)
                put("read", item.read)
                put("dedupeKey", item.dedupeKey)
            })
        }
        return array.toString()
    }

    fun fromJson(raw: String?): List<AppNotification> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val items = ArrayList<AppNotification>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                if (id.isBlank()) continue
                items.add(
                    AppNotification(
                        id = id,
                        type = obj.optString("type"),
                        title = obj.optString("title"),
                        body = obj.optString("body"),
                        channelId = obj.optString("channelId"),
                        channelName = obj.optString("channelName"),
                        videoId = obj.optString("videoId"),
                        isAudio = obj.optBoolean("isAudio", true),
                        createdAt = obj.optLong("createdAt", 0L),
                        read = obj.optBoolean("read", false),
                        dedupeKey = obj.optString("dedupeKey")
                    )
                )
            }
            sorted(items)
        } catch (ignored: Exception) {
            emptyList()
        }
    }

    /** Mais recentes primeiro. */
    fun sorted(items: List<AppNotification>): List<AppNotification> =
        items.sortedByDescending { it.createdAt }

    /**
     * Acrescenta no topo com teto. Com [AppNotification.dedupeKey]
     * preenchida, o mesmo evento (ex.: mesmo vídeo novo em
     * verificações repetidas) nunca entra duas vezes.
     */
    fun add(
        items: List<AppNotification>,
        item: AppNotification,
        cap: Int = MAX_ITEMS
    ): List<AppNotification> {
        if (item.dedupeKey.isNotBlank() &&
            items.any { it.dedupeKey == item.dedupeKey }
        ) {
            return sorted(items).take(cap)
        }
        return sorted(items.filterNot { it.id == item.id } + item).take(cap)
    }

    fun unreadCount(items: List<AppNotification>): Int =
        items.count { !it.read }

    fun markRead(
        items: List<AppNotification>,
        id: String
    ): List<AppNotification> =
        items.map { if (it.id == id) it.copy(read = true) else it }

    fun markAllRead(items: List<AppNotification>): List<AppNotification> =
        items.map { if (it.read) it else it.copy(read = true) }

    fun newVideoDedupeKey(channelId: String, videoId: String): String =
        "new:$channelId:$videoId"

    /** 2.16.2: um registro/aviso por vídeo+formato, sem duplicar. */
    fun downloadDoneDedupeKey(videoId: String, isAudio: Boolean): String =
        "done:$videoId:${if (isAudio) "audio" else "video"}"

    fun downloadFailedDedupeKey(videoId: String, isAudio: Boolean): String =
        "failed:$videoId:${if (isAudio) "audio" else "video"}"

    fun downloadSkippedDedupeKey(videoId: String, isAudio: Boolean): String =
        "skipped:$videoId:${if (isAudio) "audio" else "video"}"
}

/** Central persistida em SharedPreferences (sobrevive a sair e voltar). */
class NotificationCenterStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("sol_player_notifications", Context.MODE_PRIVATE)

    fun load(): List<AppNotification> = synchronized(LOCK) {
        NotificationCenterOps.fromJson(prefs.getString(KEY, null))
    }

    fun save(items: List<AppNotification>) {
        synchronized(LOCK) {
            prefs.edit()
                .putString(KEY, NotificationCenterOps.toJson(items))
                .apply()
        }
    }

    /** Registra e devolve a lista nova; dedupe pode manter a antiga. */
    fun add(item: AppNotification): List<AppNotification> =
        synchronized(LOCK) {
            val updated = NotificationCenterOps.add(load(), item)
            save(updated)
            updated
        }

    /**
     * Registra só se a dedupeKey ainda não existe, de forma
     * atômica: devolve false quando era duplicado (quem chama
     * não avisa de novo no celular).
     */
    /**
     * Registra se a dedupeKey ainda não existe. Com [windowMs] > 0,
     * registro antigo além da janela não bloqueia um novo (re-baixar
     * o mesmo vídeo depois volta a avisar; duplicata imediata não).
     */
    fun addIfAbsent(item: AppNotification, windowMs: Long = 0L): Boolean =
        synchronized(LOCK) {
            if (item.dedupeKey.isNotBlank() &&
                load().any {
                    it.dedupeKey == item.dedupeKey &&
                        (windowMs <= 0L ||
                            item.createdAt - it.createdAt < windowMs)
                }
            ) {
                false
            } else if (windowMs > 0L && item.dedupeKey.isNotBlank()) {
                // Janela vencida: substitui o registro antigo da
                // mesma chave (NotificationCenterOps.add bloquearia).
                save(
                    NotificationCenterOps.sorted(
                        load().filterNot {
                            it.dedupeKey == item.dedupeKey ||
                                it.id == item.id
                        } + item
                    ).take(NotificationCenterOps.MAX_ITEMS)
                )
                true
            } else {
                save(NotificationCenterOps.add(load(), item))
                true
            }
        }

    fun unreadCount(): Int = NotificationCenterOps.unreadCount(load())

    fun markRead(id: String) {
        synchronized(LOCK) {
            save(NotificationCenterOps.markRead(load(), id))
        }
    }

    fun markAllRead() {
        synchronized(LOCK) {
            save(NotificationCenterOps.markAllRead(load()))
        }
    }

    fun clear() {
        synchronized(LOCK) {
            prefs.edit().remove(KEY).apply()
        }
    }

    companion object {
        private const val KEY = "center_v1"
        private val LOCK = Any()
    }
}

// 2.11.0: o aviso rapido no topo (TopBanner) saiu de vez —
// ele pediu so a notificacao do celular + registro na central,
// sem banner interno duplicado. O codigo morto era uma
// regressao esperando um chamador novo.

object SolNotify {

    /** Canal antigo IMPORTANCE_HIGH (espiava na tela); apagado. */
    private const val CHANNEL_LEGACY_HIGH = "sol_downloads_done"

    /** 2.16.3: avisos silenciosos, só gaveta + central. */
    const val CHANNEL_QUIET = "sol_avisos_silenciosos"
    const val CHANNEL_PROGRESS = "sol_downloads_progress"
    const val EXTRA_OPEN_CENTER = "extra_open_center"
    const val EXTRA_LIBRARY_SEARCH = "extra_library_search"

    /** Toque na notificação de atualização pronta (2.3.0). */
    const val EXTRA_UPDATE_READY = "extra_update_ready"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
            // Canal já criado não aceita rebaixar importância:
            // apaga o antigo HIGH e usa um novo LOW. Sem isso o
            // heads-up continuaria espiando sobre outros apps.
            try {
                manager.deleteNotificationChannel(CHANNEL_LEGACY_HIGH)
            } catch (ignored: Throwable) {
            }
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_QUIET,
                    "Avisos",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Atualização, download concluído " +
                        "ou falhou — silencioso, só na gaveta"
                    setSound(null, null)
                    enableVibration(false)
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PROGRESS,
                    "Baixando",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Progresso dos downloads em segundo plano"
                    setShowBadge(false)
                }
            )
        } catch (ignored: Throwable) {
        }
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun pendingFlags(): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE
            } else 0

    /** Registra na central e avisa no celular (sem banner no topo). */
    fun downloadDone(
        context: Context,
        pending: PendingDownload,
        resultTitle: String,
        channelName: String
    ) {
        val appContext = context.applicationContext
        val name = resultTitle.ifBlank { pending.title }
        val dedupeKey = NotificationCenterOps.downloadDoneDedupeKey(
            pending.videoId, pending.isAudio
        )
        val record = AppNotification(
            id = dedupeKey,
            type = NotificationTypes.DOWNLOAD_DONE,
            title = "Download concluído ✓",
            body = name,
            channelId = pending.channelId,
            channelName = channelName.ifBlank { pending.channelName },
            videoId = pending.videoId,
            isAudio = pending.isAudio,
            dedupeKey = dedupeKey
        )
        // Duplicado (serviço + automático, por ex.): nem registro
        // novo nem aviso de novo — notificação uma só.
        val added = try {
            NotificationCenterStore(appContext)
                .addIfAbsent(record, windowMs = 10 * 60 * 1000L)
        } catch (ignored: Throwable) {
            true // central falhou: o aviso do celular ainda sai
        }
        if (!added) return
        if (!SolSettings.notifyDownloadDone(appContext)) return
        postQuiet(
            appContext, record,
            openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_LIBRARY_SEARCH, name)
            }
        )
    }

    fun downloadFailed(
        context: Context,
        pending: PendingDownload,
        reason: String
    ) {
        val appContext = context.applicationContext
        val name = cleanTitle(pending.title, pending.channelName)
            .ifBlank { pending.title }
        val shortReason = reason.replace(Regex("\\s+"), " ").trim()
            .take(140)
        val dedupeKey = NotificationCenterOps.downloadFailedDedupeKey(
            pending.videoId, pending.isAudio
        )
        val record = AppNotification(
            id = dedupeKey,
            type = NotificationTypes.DOWNLOAD_FAILED,
            title = "Download falhou",
            body = if (shortReason.isBlank()) name else "$name — $shortReason",
            channelId = pending.channelId,
            channelName = pending.channelName,
            videoId = pending.videoId,
            isAudio = pending.isAudio,
            dedupeKey = dedupeKey
        )
        val added = try {
            NotificationCenterStore(appContext)
                .addIfAbsent(record, windowMs = 10 * 60 * 1000L)
        } catch (ignored: Throwable) {
            true
        }
        if (!added) return
        // 2.14.0: falha de download respeita o interruptor de
        // aviso (o registro na central fica de qualquer forma).
        if (!SolSettings.notifyDownloadDone(appContext)) return
        postQuiet(
            appContext, record,
            openIntent = Intent(appContext, NotificationsActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        )
    }

    /**
     * Vídeo novo entra na central mesmo sem permissão de notificação
     * e mesmo se o aviso do celular for dispensado. Dedupe por
     * canal+vídeo; não consome o selo NOVO.
     *
     * Devolve true se o registro está na central (novo ou já
     * existente por dedupe); false se registrar falhou — quem
     * chama só marca como avisado depois do true.
     */
    fun recordNewVideo(
        context: Context,
        channel: ChannelInfo,
        video: VideoItem
    ): Boolean {
        val appContext = context.applicationContext
        return try {
            NotificationCenterStore(appContext).addIfAbsent(
                AppNotification(
                    id = "new:${channel.id}:${video.videoId}",
                    type = NotificationTypes.NEW_VIDEO,
                    title = "Vídeo novo em ${channel.displayName} ✨",
                    body = video.cleanTitle,
                    channelId = channel.id,
                    channelName = channel.displayName,
                    videoId = video.videoId,
                    isAudio = true,
                    dedupeKey = NotificationCenterOps.newVideoDedupeKey(
                        channel.id, video.videoId
                    )
                )
            )
            true
        } catch (ignored: Throwable) {
            false
        }
    }

    /**
     * 2.16.2: item pulado por já ter música equivalente na
     * biblioteca fica registrado na central (sem aviso no celular:
     * não baixou nada, só explica por que não baixou).
     */
    fun downloadSkippedEquivalent(
        context: Context,
        pending: PendingDownload,
        existingTitle: String
    ) {
        val appContext = context.applicationContext
        val name = cleanTitle(pending.title, pending.channelName)
            .ifBlank { pending.title }
        val dedupeKey = NotificationCenterOps.downloadSkippedDedupeKey(
            pending.videoId, pending.isAudio
        )
        try {
            NotificationCenterStore(appContext).addIfAbsent(
                AppNotification(
                    id = dedupeKey,
                    type = NotificationTypes.DOWNLOAD_SKIPPED,
                    title = "Já estava na biblioteca — não baixei de novo",
                    body = if (existingTitle.isBlank() ||
                        existingTitle == name
                    ) {
                        name
                    } else {
                        "$name (já tem como \"$existingTitle\")"
                    },
                    channelId = pending.channelId,
                    channelName = pending.channelName,
                    videoId = pending.videoId,
                    isAudio = pending.isAudio,
                    dedupeKey = dedupeKey
                )
            )
        } catch (ignored: Throwable) {
        }
    }

    /**
     * 2.3.0: atualização baixada e conferida no Wi-Fi. Fica na
     * central (sino) com dedupe por versão; a notificação do
     * celular só sai quando ela não vai ser apresentada na hora
     * (app em segundo plano, tocando música ou baixando mídia)
     * — nunca interrompe o que ele faz. O aviso de atualização
     * dentro do app continua (2.8.0: sem banner duplicado).
     */
    fun updateReady(
        context: Context,
        versionCode: Int,
        versionName: String,
        notifyNow: Boolean
    ) {
        val appContext = context.applicationContext
        val record = AppNotification(
            id = "update:$versionCode",
            type = NotificationTypes.UPDATE_READY,
            title = UpdateTexts.NOTIFICATION_TITLE,
            body = UpdateTexts.notificationBody(versionName),
            channelName = "Atualização",
            dedupeKey = "update:$versionCode"
        )
        try {
            NotificationCenterStore(appContext).add(record)
        } catch (ignored: Throwable) {
        }
        if (!notifyNow) return
        postQuiet(
            appContext, record,
            openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_UPDATE_READY, true)
            }
        )
    }

    /**
     * 2.9.2: versão nova publicada, ainda não baixada (ex.: só
     * dados móveis, sem Wi-Fi para baixar sozinho). Fica na
     * central com selo mesmo se a permissão de notificação
     * estiver negada; a notificação do celular sai quando
     * notifyNow e a permissão permitir.
     */
    fun updateAvailable(
        context: Context,
        versionCode: Int,
        versionName: String,
        notifyNow: Boolean
    ) {
        val appContext = context.applicationContext
        val record = AppNotification(
            id = "update-available:$versionCode",
            type = NotificationTypes.UPDATE_AVAILABLE,
            title = UpdateTexts.AVAILABLE_TITLE,
            body = UpdateTexts.availableBody(versionName),
            channelName = "Atualização",
            dedupeKey = "update-available:$versionCode"
        )
        try {
            NotificationCenterStore(appContext).add(record)
        } catch (ignored: Throwable) {
        }
        if (!notifyNow) return
        postQuiet(
            appContext, record,
            openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_UPDATE_READY, true)
            }
        )
    }

    /**
     * 2.9.4: atualizou sozinho. O processo morre na troca de
     * versão, então este aviso sai na próxima abertura (ou no
     * retorno da sessão, se ele chegar): central + celular,
     * uma vez por versão.
     */
    fun updateInstalled(
        context: Context,
        versionCode: Int,
        versionName: String
    ) {
        val appContext = context.applicationContext
        val record = AppNotification(
            id = "update-installed:$versionCode",
            type = NotificationTypes.UPDATE_INSTALLED,
            title = UpdateTexts.INSTALLED_TITLE,
            body = UpdateTexts.installedBody(versionName),
            channelName = "Atualização",
            dedupeKey = "update-installed:$versionCode"
        )
        try {
            NotificationCenterStore(appContext).add(record)
        } catch (ignored: Throwable) {
        }
        // 2.11.0: atualizacao sempre avisa — o interruptor
        // "Avisar download concluido" e so de download e nao
        // pode esconder "instalacao falhou".
        postQuiet(
            appContext, record,
            openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        )
    }

    /**
     * 2.9.4: a instalação automática não concluiu. Fica na
     * central e avisa no celular; tocar abre o caminho manual
     * (diálogo da versão pronta) para tentar de novo.
     */
    fun updateInstallFailed(
        context: Context,
        versionCode: Int,
        versionName: String
    ) {
        val appContext = context.applicationContext
        val record = AppNotification(
            id = "update-failed:$versionCode:" +
                System.currentTimeMillis(),
            type = NotificationTypes.UPDATE_FAILED,
            title = UpdateTexts.INSTALL_FAILED_TITLE,
            body = UpdateTexts.installFailedBody(versionName),
            channelName = "Atualização"
        )
        try {
            NotificationCenterStore(appContext).add(record)
        } catch (ignored: Throwable) {
        }
        // 2.11.0: atualizacao sempre avisa — o interruptor
        // "Avisar download concluido" e so de download e nao
        // pode esconder "instalacao falhou".
        postQuiet(
            appContext, record,
            openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_UPDATE_READY, true)
            }
        )
    }

    private fun postQuiet(
        context: Context,
        record: AppNotification,
        openIntent: Intent
    ) {
        if (!canPost(context)) return
        try {
            ensureChannels(context)
            SolTheme.applySavedTheme(context)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
            val contentIntent = PendingIntent.getActivity(
                context, record.id.hashCode(), openIntent, pendingFlags()
            )
            val icon = when (record.type) {
                NotificationTypes.DOWNLOAD_FAILED,
                NotificationTypes.UPDATE_FAILED -> R.drawable.ic_close
                NotificationTypes.UPDATE_INSTALLED -> R.drawable.ic_sparkles
                else -> R.drawable.ic_download
            }
            val notification = Notification.Builder(context, CHANNEL_QUIET)
                .setSmallIcon(icon)
                .setContentTitle(record.title)
                .setContentText(record.body)
                .setStyle(Notification.BigTextStyle().bigText(record.body))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setColor(SolTheme.accent)
                .setPriority(Notification.PRIORITY_LOW)
                .setOnlyAlertOnce(true)
                .build()
            manager.notify(
                3000 + (record.id.hashCode() and 0x3FFFF), notification
            )
        } catch (ignored: Throwable) {
        }
    }
}
