package com.sol.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Environment
import android.os.StatFs
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.animation.ValueAnimator

/**
 * Armazenamento: quanto o Multi Music ocupa, quem ocupa mais e o
 * que dá para liberar. Substitui a caixa de texto antiga.
 */

/** Medidor em arco: parte do espaço usada pelas músicas e vídeos. */
class StorageGauge(context: Context) : View(context) {
    private var shown = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()

    /** [value] de 0 a 1; enche devagar na entrada. */
    fun set(value: Float) {
        val target = value.coerceIn(0f, 1f)
        if (!Anim.enabled(context)) {
            shown = target
            invalidate()
            return
        }
        ValueAnimator.ofFloat(0f, target).apply {
            duration = 700
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val stroke = 14f * resources.displayMetrics.density
        rect.set(
            stroke, stroke, width - stroke, height - stroke
        )
        paint.strokeWidth = stroke
        paint.shader = null
        paint.color = SolTheme.surface3
        canvas.drawArc(rect, 135f, 270f, false, paint)
        if (shown <= 0f) return
        paint.shader = LinearGradient(
            0f, 0f, width.toFloat(), 0f,
            NeoUi.gradientColors(SolTheme.accent), null,
            Shader.TileMode.CLAMP
        )
        canvas.drawArc(rect, 135f, 270f * shown, false, paint)
    }
}

/** Abre a tela, ou atualiza os números se ela já está aberta. */
internal fun MainActivity.showStorage() {
    val open = storageScreen?.takeIf { it.dialog.isShowing }
    val screen = open ?: SettingsUi.fullScreen(
        this, "Armazenamento", "O que ocupa espaço no celular"
    ) { storageScreen = null }.also { created ->
        storageScreen = created
        created.content.addView(
            SolTheme.caption(this, "Somando suas músicas…", 14f).apply {
                gravity = Gravity.CENTER
                setPadding(0, SolTheme.dp(this@showStorage, 80), 0, 0)
            }
        )
    }
    Thread {
        val entries = queryStorageEntries()
        val records = try {
            DownloadStore(this).downloadedRecords()
        } catch (ignored: Exception) {
            emptyList()
        }
        val redundant = entries.filter {
            !it.isAudio && equivalentAudioFor(it, entries, records) != null
        }
        val free = try {
            StatFs(Environment.getExternalStorageDirectory().path)
                .availableBytes
        } catch (ignored: Exception) {
            0L
        }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (!screen.dialog.isShowing) return@runOnUiThread
            val scrollY = screen.scroll.scrollY
            screen.content.removeAllViews()
            buildStorage(screen.content, entries, redundant, free)
            SettingsUi.restoreScroll(screen, scrollY)
        }
    }.start()
}

private fun MainActivity.buildStorage(
    content: LinearLayout,
    entries: List<StorageEntry>,
    redundant: List<StorageEntry>,
    freeBytes: Long
) {
    val activity = this
    fun dp(value: Int) = SolTheme.dp(activity, value)
    val total = entries.sumOf { it.sizeBytes }
    val audios = entries.filter { it.isAudio }
    val videos = entries.filter { !it.isAudio }

    // ---- medidor
    val gauge = StorageGauge(activity)
    val center = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(SolTheme.title(
            activity, StorageOps.formatBytes(total), 27f
        ).apply { gravity = Gravity.CENTER; maxLines = 1 })
        addView(SolTheme.caption(
            activity, "${entries.size} arquivos", 13f
        ).apply { gravity = Gravity.CENTER })
    }
    content.addView(
        FrameLayout(activity).apply {
            addView(gauge)
            addView(center, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            ))
        },
        LinearLayout.LayoutParams(dp(210), dp(210)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
        }
    )
    gauge.set(StorageOps.share(total, total + freeBytes))

    // ---- três números
    val numbers = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    listOf(
        Triple(R.drawable.ic_music_note,
            StorageOps.formatBytes(audios.sumOf { it.sizeBytes }),
            "${audios.size} músicas"),
        Triple(R.drawable.ic_youtube,
            StorageOps.formatBytes(videos.sumOf { it.sizeBytes }),
            "${videos.size} vídeos"),
        Triple(R.drawable.ic_folder,
            StorageOps.formatBytes(freeBytes), "livres")
    ).forEachIndexed { index, (icon, value, label) ->
        numbers.addView(
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = SolTheme.cardElevated(activity, 18)
                setPadding(dp(4), dp(12), dp(4), dp(12))
                addView(ImageView(activity).apply {
                    setImageResource(icon)
                    setColorFilter(SolTheme.accent)
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(SolTheme.body(activity, value, 15f, true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setPadding(0, dp(6), 0, 0)
                })
                addView(SolTheme.caption(activity, label, 11.5f).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                })
            },
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { if (index > 0) marginStart = dp(8) }
        )
    }
    content.addView(numbers)

    if (entries.isEmpty()) return

    // ---- liberar espaço (só o que serve para alguma coisa)
    val clean = SettingsUi.section(activity, content, "Liberar espaço")
    if (redundant.isNotEmpty()) {
        val bytes = redundant.sumOf { it.sizeBytes }
        LarkSheet.actionRow(
            activity, clean, R.drawable.ic_youtube,
            "Vídeos que você já tem em MP3",
            "${redundant.size} vídeos • libera " +
                StorageOps.formatBytes(bytes),
            accent = SolTheme.accent
        ) {
            confirmDeleteStorageEntries(
                redundant, "Apagar os vídeos repetidos?",
                "${redundant.size} vídeos serão apagados e liberam " +
                    "${StorageOps.formatBytes(bytes)}. As músicas em " +
                    "MP3 continuam. Não dá para desfazer."
            )
        }
    }
    LarkSheet.actionRow(
        activity, clean, R.drawable.ic_search,
        "Procurar músicas repetidas",
        "Acha cópias idênticas e mantém uma de cada",
        accent = SolTheme.accent
    ) { findExactDuplicates(entries) }

    // ---- por artista/pasta
    val groups = StorageOps.groups(entries)
    val byFolder = SettingsUi.section(activity, content, "Quem ocupa mais")
    val biggest = groups.firstOrNull()?.totalBytes ?: 0L
    fun folderRow(group: StorageGroup) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(SolTheme.body(
                activity, group.folderName, 15f, true
            ).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ))
            addView(SolTheme.caption(
                activity,
                "${group.audioCount + group.videoCount} • " +
                    StorageOps.formatBytes(group.totalBytes),
                13f
            ).apply { maxLines = 1 })
        })
        val share = StorageOps.share(group.totalBytes, biggest)
            .coerceAtLeast(0.02f)
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 1f
            background = SolTheme.rounded(activity, SolTheme.surface3, 999)
            addView(View(activity).apply {
                background = NeoUi.pill(activity, true)
            }, LinearLayout.LayoutParams(0, dp(7), share))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(7)
        ).apply { topMargin = dp(8) })
    }
    groups.take(6).forEach { byFolder.addView(folderRow(it)) }
    if (groups.size > 6) {
        lateinit var more: TextView
        more = SolTheme.body(
            activity, "Ver mais ${groups.size - 6}", 14f, true
        ).apply {
            gravity = Gravity.CENTER
            setTextColor(SolTheme.accent)
            minHeight = dp(48)
            setOnClickListener {
                byFolder.removeView(more)
                groups.drop(6).forEach { byFolder.addView(folderRow(it)) }
            }
        }
        byFolder.addView(more)
    }

    // ---- maiores arquivos, com capa
    val files = SettingsUi.section(activity, content, "Maiores arquivos")
    for (entry in StorageOps.largest(entries, 8)) {
        val song = allSongs.firstOrNull { it.uri == entry.uri }
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(4), dp(8))
        }
        val cover = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(SolTheme.surface3)
        }
        SolTheme.clipCover(cover, 12)
        row.addView(cover, LinearLayout.LayoutParams(dp(50), dp(50)))
        if (song != null) {
            AlbumArtLoader.loadAsync(activity, song, 160) { bitmap ->
                if (bitmap != null) SolTheme.applyCoverBitmap(cover, bitmap)
            }
        } else {
            cover.setImageResource(
                if (entry.isAudio) R.drawable.ic_music_note
                else R.drawable.ic_youtube
            )
            cover.scaleType = ImageView.ScaleType.CENTER_INSIDE
            cover.setColorFilter(SolTheme.accent)
        }
        val name = song?.title ?: storageBaseName(entry)
        row.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(6), 0)
            addView(SolTheme.body(activity, name, 14.5f, true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(SolTheme.caption(
                activity,
                "${entry.folderName} • " +
                    StorageOps.formatBytes(entry.sizeBytes),
                12.5f
            ).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        if (!entry.isAudio && entry !in redundant) {
            row.addView(SolTheme.secondaryButton(activity, "Só MP3") {
                confirmConvertVideo(entry)
            }.apply {
                contentDescription = "Transformar $name em MP3"
            })
        }
        row.addView(SolTheme.iconButton(
            activity, R.drawable.ic_trash, SolTheme.danger, 48, 14
        ).apply {
            background = null
            contentDescription = "Apagar $name"
            setOnClickListener {
                confirmDeleteStorageEntries(
                    listOf(entry), "Apagar esta música?",
                    "\"$name\" (${StorageOps.formatBytes(entry.sizeBytes)})" +
                        " sai do celular. Não dá para desfazer."
                )
            }
        })
        files.addView(row)
    }
}
