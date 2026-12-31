package com.sol.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Central de notificações (1.10.0): sino -> esta tela.
 *
 * No topo, downloads em andamento/na fila com progresso e cancelar
 * (um ou a fila toda), sem travar nada. Embaixo, o histórico
 * persistido: download concluído/falhou e vídeo novo dos canais,
 * mais recentes primeiro, com lida/não lida. Toque marca como lida
 * e navega para o lugar certo; falha oferece tentar de novo.
 */
class NotificationsActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var content: LinearLayout

    private val queueListener: (DownloadQueueManager.State) -> Unit = {
        mainHandler.post { if (!isFinishing && !isDestroyed) rebuild() }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(AppearanceStore.wrapFontScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SolTheme.applySavedTheme(this)
        setContentView(buildLayout())
        rebuild()
    }

    override fun onResume() {
        super.onResume()
        DownloadQueueManager.addListener(queueListener)
        rebuild()
    }

    override fun onPause() {
        DownloadQueueManager.removeListener(queueListener)
        super.onPause()
    }

    private fun dp(value: Int): Int = SolTheme.dp(this, value)

    private fun buildLayout(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.screenBackground()
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            SolTheme.iconButton(this, R.drawable.ic_back, SolTheme.textPrimary, 44, 11)
                .apply {
                    contentDescription = "Voltar"
                    setOnClickListener { finish() }
                },
            LinearLayout.LayoutParams(dp(44), dp(44))
        )
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(SolTheme.title(this@NotificationsActivity, "Notificações", 20f))
            addView(
                SolTheme.caption(
                    this@NotificationsActivity,
                    "Downloads e vídeos novos dos seus canais", 11.5f
                ).apply {
                    setPadding(0, dp(2), 0, 0)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    includeFontPadding = false
                }
            )
        }
        header.addView(
            titles,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER
                background = SolTheme.rounded(
                    this@NotificationsActivity, SolTheme.surface2, 999,
                    SolTheme.borderSoft
                )
                addView(ImageView(this@NotificationsActivity).apply {
                    setImageResource(R.drawable.ic_bell)
                    setColorFilter(SolTheme.accent)
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
            },
            LinearLayout.LayoutParams(dp(44), dp(44))
        )
        root.addView(header)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { topMargin = dp(8) }
        )
        return root
    }

    private fun rebuild() {
        if (!::content.isInitialized) return
        content.removeAllViews()
        buildActiveSection()
        buildHistorySection()
    }

    // ------------------------------------------------------ em andamento

    private fun sectionLabel(text: String) {
        content.addView(
            SolTheme.caption(this, text.uppercase(), 12f).apply {
                setTextColor(SolTheme.accent)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(2), dp(16), 0, dp(4))
                maxLines = 1
            }
        )
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = SolTheme.card(this@NotificationsActivity, 18)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    private fun smallButton(label: String, primary: Boolean, action: () -> Unit): Button {
        val button = if (primary) {
            SolTheme.primaryButton(this, label)
        } else {
            SolTheme.secondaryButton(this, label)
        }
        button.textSize = 13f
        button.minWidth = 0
        button.minimumWidth = 0
        button.setPadding(dp(10), 0, dp(10), 0)
        button.setOnClickListener { action() }
        return button
    }

    private fun buildActiveSection() {
        val state = DownloadQueueManager.state
        val pending = try {
            PendingDownloadStore(this).load()
        } catch (ignored: Throwable) {
            emptyList()
        }
        if (!state.running && pending.isEmpty()) return

        sectionLabel("Baixando agora")
        val current = state.current
        if (state.running && current != null) {
            val box = card()
            box.addView(
                SolTheme.body(
                    this,
                    cleanTitle(current.title, current.channelName)
                        .ifBlank { current.title },
                    15f, bold = true
                ).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            )
            box.addView(
                SolTheme.caption(
                    this,
                    "${state.stage}  ${state.percent}%" +
                        if (state.queued > 0) {
                            " • mais ${state.queued} na fila"
                        } else {
                            ""
                        },
                    13f
                ).apply { setPadding(0, dp(4), 0, 0) }
            )
            box.addView(
                ProgressBar(
                    this, null, android.R.attr.progressBarStyleHorizontal
                ).apply {
                    max = 100
                    progress = state.percent.coerceIn(0, 100)
                    progressDrawable = getDrawable(R.drawable.progress_bar)
                    minimumHeight = dp(8)
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            )
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            row.addView(
                smallButton("Cancelar esta", false) {
                    DownloadQueueManager.cancelItem(
                        this, current.videoId, current.isAudio
                    )
                    toast("Cancelando…")
                },
                LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    marginEnd = dp(8)
                }
            )
            row.addView(
                smallButton("Cancelar fila", false) {
                    DownloadQueueManager.cancelAll(this)
                    toast("Fila cancelada")
                    rebuild()
                },
                LinearLayout.LayoutParams(0, dp(44), 1f)
            )
            box.addView(row)
            content.addView(box)
        } else if (pending.isNotEmpty()) {
            val box = card()
            box.addView(
                SolTheme.body(
                    this,
                    if (state.pausedWifi) {
                        "Pausado — esperando o Wi-Fi 📶"
                    } else {
                        "Na fila para baixar"
                    },
                    15f, bold = true
                )
            )
            box.addView(
                SolTheme.caption(
                    this,
                    if (pending.size == 1) {
                        "1 download guardado. Ele continua sozinho " +
                            "quando der para baixar."
                    } else {
                        "${pending.size} downloads guardados. Eles " +
                            "continuam sozinhos quando der para baixar."
                    },
                    13f
                ).apply {
                    setPadding(0, dp(4), 0, 0)
                    setLineSpacing(0f, 1.3f)
                }
            )
            if (!state.pausedWifi) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(10), 0, 0)
                }
                row.addView(
                    smallButton("Baixar agora", true) {
                        DownloadQueueManager.resumeIfPending(this)
                        rebuild()
                    },
                    LinearLayout.LayoutParams(0, dp(44), 1f)
                )
                box.addView(row)
            }
            content.addView(box)
        }

        // Esperando na fila (depois do atual): cancelar um a um.
        val waiting = pending.filterNot {
            state.current != null &&
                it.videoId == state.current.videoId &&
                it.isAudio == state.current.isAudio
        }
        if (waiting.isNotEmpty()) {
            sectionLabel("Na fila (${waiting.size})")
            for (item in waiting) {
                val box = card()
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val texts = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }
                texts.addView(
                    SolTheme.body(
                        this,
                        cleanTitle(item.title, item.channelName)
                            .ifBlank { item.title },
                        14.5f
                    ).apply {
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                )
                texts.addView(
                    SolTheme.caption(
                        this,
                        (if (item.isAudio) "MP3" else "MP4") +
                            if (item.channelName.isNotBlank()) {
                                " • ${item.channelName}"
                            } else {
                                ""
                            },
                        12.5f
                    ).apply { setPadding(0, dp(3), 0, 0) }
                )
                row.addView(
                    texts,
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                )
                row.addView(
                    smallButton("Cancelar", false) {
                        DownloadQueueManager.cancelItem(
                            this, item.videoId, item.isAudio
                        )
                        rebuild()
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)
                    ).apply { marginStart = dp(10) }
                )
                box.addView(row)
                content.addView(box)
            }
            val clearRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            clearRow.addView(
                smallButton("Cancelar a fila toda", false) {
                    DownloadQueueManager.cancelAll(this)
                    toast("Fila cancelada")
                    rebuild()
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44)
                )
            )
            content.addView(clearRow)
        }
    }

    // ------------------------------------------------------ histórico

    private fun buildHistorySection() {
        val store = NotificationCenterStore(this)
        val items = store.load()
        sectionLabel("Histórico")

        if (items.isEmpty()) {
            val box = card()
            box.gravity = Gravity.CENTER
            box.setPadding(dp(24), dp(28), dp(24), dp(28))
            box.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_bell)
                setColorFilter(SolTheme.accent)
            }, LinearLayout.LayoutParams(dp(36), dp(36)))
            box.addView(
                SolTheme.caption(
                    this,
                    "Nada por aqui ainda.\nQuando um download terminar " +
                        "ou sair vídeo novo nos seus canais, o aviso " +
                        "fica guardado aqui.",
                    14f
                ).apply {
                    gravity = Gravity.CENTER
                    setLineSpacing(0f, 1.3f)
                    setPadding(0, dp(12), 0, 0)
                }
            )
            content.addView(box)
            return
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        actions.addView(
            smallButton("Marcar lidas", false) {
                store.markAllRead()
                rebuild()
            },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginEnd = dp(8)
            }
        )
        actions.addView(
            smallButton("Limpar tudo", false) {
                AlertDialog.Builder(this@NotificationsActivity)
                    .setTitle("Limpar notificações?")
                    .setMessage(
                        "Apaga todo o histórico da central. " +
                            "As músicas baixadas não são afetadas."
                    )
                    .setPositiveButton("Limpar") { _, _ ->
                        store.clear()
                        rebuild()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            },
            LinearLayout.LayoutParams(0, dp(44), 1f)
        )
        content.addView(actions)

        for (item in items) {
            content.addView(historyCard(store, item))
        }
    }

    private fun historyCard(
        store: NotificationCenterStore,
        item: AppNotification
    ): View {
        val box = card()
        box.isClickable = true
        box.isFocusable = true
        if (!item.read) {
            // Não lida: fundo tingido na cor do tema (sem linha
            // colorida ao redor, 2.7.0).
            box.background = SolTheme.rounded(
                this, SolTheme.withAlpha(SolTheme.accent, 0x2E), 18
            )
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconRes = when (item.type) {
            NotificationTypes.DOWNLOAD_DONE -> R.drawable.ic_download
            NotificationTypes.DOWNLOAD_FAILED -> R.drawable.ic_close
            NotificationTypes.UPDATE_READY -> R.drawable.ic_sparkles
            else -> R.drawable.ic_sparkles
        }
        val iconWrap = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = if (item.read) {
                SolTheme.rounded(this@NotificationsActivity, SolTheme.surface3, 999)
            } else {
                SolTheme.accentCircle()
            }
        }
        iconWrap.addView(ImageView(this).apply {
            setImageResource(iconRes)
            setColorFilter(
                if (item.read) SolTheme.textSecondary else SolTheme.onAccent
            )
        }, LinearLayout.LayoutParams(dp(19), dp(19)))
        row.addView(iconWrap, LinearLayout.LayoutParams(dp(38), dp(38)))

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        texts.addView(
            SolTheme.body(this, item.title, 14.5f, bold = !item.read).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        texts.addView(
            SolTheme.caption(this, item.body, 13.5f).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
                if (!item.read) setTextColor(SolTheme.textPrimary)
            }
        )
        val meta = StringBuilder(formatWhen(item.createdAt))
        if (item.channelName.isNotBlank()) {
            meta.append(" • ").append(item.channelName)
        }
        if (!item.read) meta.append(" • não lida")
        texts.addView(
            SolTheme.caption(this, meta.toString(), 12f).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            }
        )
        row.addView(
            texts,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        box.addView(row)
        box.setOnClickListener { openItem(store, item) }
        return box
    }

    private fun openItem(store: NotificationCenterStore, item: AppNotification) {
        store.markRead(item.id)
        when (item.type) {
            NotificationTypes.UPDATE_READY,
            NotificationTypes.UPDATE_AVAILABLE,
            NotificationTypes.UPDATE_FAILED -> {
                // Toque explícito: apresenta a instalação (2.9.4:
                // silenciosa se der); se ainda não baixou
                // (2.9.2), consulta e mostra o diálogo da versão
                // mais recente.
                UpdateChecker.checkAvailableNow(this)
            }
            NotificationTypes.DOWNLOAD_DONE -> {
                startActivity(
                    Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra(SolNotify.EXTRA_LIBRARY_SEARCH, item.body)
                    }
                )
            }
            NotificationTypes.NEW_VIDEO -> {
                startActivity(
                    Intent(this, DownloadActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra(NewVideoChecker.EXTRA_CHANNEL_ID, item.channelId)
                        putExtra(NewVideoChecker.EXTRA_VIDEO_ID, item.videoId)
                        putExtra(NewVideoChecker.EXTRA_VIDEO_TITLE, item.body)
                    }
                )
            }
            NotificationTypes.DOWNLOAD_FAILED -> {
                rebuild()
                AlertDialog.Builder(this)
                    .setTitle("Download falhou")
                    .setMessage(item.body)
                    .setPositiveButton("Tentar de novo") { _, _ ->
                        val added = DownloadQueueManager.enqueue(
                            this,
                            listOf(
                                PendingDownload(
                                    videoId = item.videoId,
                                    title = item.body.substringBefore(" — "),
                                    isAudio = item.isAudio,
                                    channelId = item.channelId,
                                    channelName = item.channelName,
                                    force = true
                                )
                            )
                        )
                        toast(
                            if (DownloadQueueManager.wifiBlocked(this)) {
                                "Guardado na fila — baixa quando o Wi-Fi voltar 📶"
                            } else if (added > 0) {
                                "Baixando em segundo plano ☀️"
                            } else {
                                "Já está na fila"
                            }
                        )
                        rebuild()
                    }
                    .setNegativeButton("Fechar", null)
                    .show()
            }
            else -> rebuild()
        }
    }

    private fun formatWhen(createdAt: Long): String {
        if (createdAt <= 0L) return ""
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = createdAt }
        val time = SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(then.time)
        val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
        if (sameDay) return "Hoje às $time"
        val yesterday = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val isYesterday =
            yesterday.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
                yesterday.get(Calendar.DAY_OF_YEAR) ==
                then.get(Calendar.DAY_OF_YEAR)
        if (isYesterday) return "Ontem às $time"
        val date = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR"))
            .format(then.time)
        return "$date às $time"
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
