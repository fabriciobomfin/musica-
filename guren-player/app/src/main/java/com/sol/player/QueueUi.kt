package com.sol.player

import android.app.Activity
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fila de reprodução no desenho do Lark Player (2.12.0,
 * refeita na 2.13.0 depois dos vídeos do Fabricio): folha
 * inferior limpa, linhas sem cartão pesado, aleatório/repetir
 * em linhas com interruptor e valor inteiros (nada truncado
 * com a fonte grande), arrastar pela alça, deslizar para
 * remover, tocar toca aquela música, limpar próximas
 * mantendo a atual e salvar a fila.
 *
 * Sem ListView reciclada: as linhas são views de verdade numa
 * rolagem simples — nada de fantasma/sobreposição ao rolar.
 * A ordem exibida é a ordem real de reprodução, inclusive com
 * aleatório. Remover da fila nunca apaga a música.
 */
object QueueUi {

    fun show(
        activity: Activity,
        accent: Int,
        saveQueue: (afterSave: () -> Unit) -> Unit
    ) {
        val queue = PlayerManager.queue
        val current = PlayerManager.currentIndex
        if (queue.isEmpty() || current < 0) {
            LarkSheet.show(activity, "Fila de reprodução") { sheet ->
                sheet.content.addView(
                    SolTheme.body(
                        activity,
                        "A fila está vazia. Segure uma música na " +
                            "biblioteca para adicionar à fila.",
                        15f
                    ).apply {
                        setLineSpacing(0f, 1.35f)
                        setPadding(
                            SolTheme.dp(activity, 4),
                            SolTheme.dp(activity, 10),
                            SolTheme.dp(activity, 4),
                            SolTheme.dp(activity, 10)
                        )
                    }
                )
            }
            return
        }

        LarkSheet.show(
            activity, "Fila de reprodução",
            "Toque numa música para tocar ela agora"
        ) { sheet ->
            val content = sheet.content
            val dialog = sheet.dialog

            val countLabel = SolTheme.caption(activity, "", 13.5f).apply {
                setPadding(
                    SolTheme.dp(activity, 4), SolTheme.dp(activity, 6),
                    0, 0
                )
            }
            content.addView(countLabel)

            val togglesCard = LarkSheet.section(activity, content, "Ordem")
            val listBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(activity, 14) }
            }
            content.addView(listBox)

            val actionsRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(activity, 14) }
            }
            content.addView(actionsRow)

            // 2.13.1: janela de linhas em volta da atual.
            // Inflar a fila inteira (centenas de linhas+capas
            // numa ScrollView) estourava memória/renderização
            // rolando — crash no aparelho dele.
            var windowBefore = 10
            var windowAfter = 40

            // Estado do arraste pela alça.
            var dragPosition = -1
            var dragStartY = 0f
            var dragRowHeight = 1

            var rendering = false
            var renderImpl: (Boolean) -> Unit = {}
            fun render(keepScroll: Boolean = false) {
                // 2.13.1: nunca reconstruir a lista no meio de um
                // toque/clique/interruptor — remover as views que
                // estão recebendo o evento derrubava o app e
                // deixava linhas fantasma. Adia para o próximo
                // quadro, fora da entrega do evento.
                if (rendering) return
                rendering = true
                content.post {
                    rendering = false
                    try {
                        renderImpl(keepScroll)
                    } catch (t: Throwable) {
                        DownloadLog.log(
                            "Fila falhou ao redesenhar: " +
                                t.javaClass.simpleName + ": " +
                                t.message
                        )
                    }
                }
            }

            fun renderNow(keepScroll: Boolean = false) {
                val scrollY = if (keepScroll) sheet.scroll.scrollY else 0
                val q = PlayerManager.queue
                val cur = PlayerManager.currentIndex
                val upcomingCount = (q.size - cur - 1).coerceAtLeast(0)
                countLabel.text = when {
                    q.size == 1 -> "1 música"
                    else -> "${q.size} músicas"
                } + if (upcomingCount > 0) {
                    " • $upcomingCount a seguir"
                } else {
                    ""
                }

                togglesCard.removeAllViews()
                LarkSheet.switchRow(
                    activity, togglesCard, R.drawable.ic_shuffle,
                    "Aleatório",
                    if (PlayerManager.shuffle) {
                        "As próximas já estão embaralhadas na fila"
                    } else {
                        "Toca na ordem da fila"
                    },
                    checked = PlayerManager.shuffle,
                    accent = accent
                ) {
                    PlayerManager.toggleShuffle()
                    render(keepScroll = true)
                }
                val repeatLabel = when (PlayerManager.repeatMode) {
                    PlayerManager.REPEAT_ALL -> "Tudo"
                    PlayerManager.REPEAT_ONE -> "Esta música"
                    else -> "Desligado"
                }
                LarkSheet.actionRow(
                    activity, togglesCard, R.drawable.ic_repeat,
                    "Repetir",
                    "Toque para mudar",
                    value = repeatLabel,
                    accent = accent
                ) {
                    PlayerManager.cycleRepeat()
                    render(keepScroll = true)
                }

                actionsRow.removeAllViews()
                val clearButton = SolTheme.secondaryButton(
                    activity, "Limpar próximas"
                ) {
                    val upcoming = PlayerManager.queue.size -
                        PlayerManager.currentIndex - 1
                    if (upcoming <= 0) {
                        Toast.makeText(
                            activity, "Não há próximas na fila.",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        LarkSheet.confirmDanger(
                            activity, "Limpar próximas?",
                            "Tira $upcoming música(s) depois da " +
                                "atual. A que está tocando continua.",
                            "Limpar"
                        ) {
                            PlayerManager.clearUpcoming()
                            render(keepScroll = true)
                            Toast.makeText(
                                activity, "Próximas limpas",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                clearButton.layoutParams = LinearLayout.LayoutParams(
                    0, SolTheme.dp(activity, 52), 1f
                ).apply { marginEnd = SolTheme.dp(activity, 8) }
                actionsRow.addView(clearButton)
                val saveButton = SolTheme.secondaryButton(
                    activity, "Salvar fila"
                ) {
                    saveQueue { render(keepScroll = true) }
                }
                saveButton.layoutParams = LinearLayout.LayoutParams(
                    0, SolTheme.dp(activity, 52), 1f
                )
                actionsRow.addView(saveButton)

                listBox.removeAllViews()
                val firstShown = (cur - windowBefore)
                    .coerceAtLeast(0)
                val lastShown = (cur + windowAfter)
                    .coerceAtMost(q.size - 1)
                if (firstShown > 0) {
                    val more = SolTheme.secondaryButton(
                        activity,
                        "Mostrar anteriores (" + firstShown + ")"
                    ) {
                        windowBefore += 60
                        render(keepScroll = true)
                    }
                    more.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        SolTheme.dp(activity, 48)
                    ).apply {
                        bottomMargin = SolTheme.dp(activity, 8)
                    }
                    listBox.addView(more)
                }
                for (position in firstShown..lastShown) {
                    val song = q[position]
                    val isCurrent = position == cur
                    val isPast = position < cur
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = if (isCurrent) {
                            SolTheme.rounded(
                                activity,
                                SolTheme.withAlpha(accent, 0x2E),
                                16,
                                SolTheme.withAlpha(accent, 0x66)
                            )
                        } else {
                            SolTheme.ripple(
                                SolTheme.rounded(
                                    activity,
                                    android.graphics.Color.TRANSPARENT,
                                    16
                                )
                            )
                        }
                        setPadding(
                            SolTheme.dp(activity, 10),
                            SolTheme.dp(activity, 8),
                            SolTheme.dp(activity, 4),
                            SolTheme.dp(activity, 8)
                        )
                        minimumHeight = SolTheme.dp(activity, 68)
                        alpha = if (isPast) 0.55f else 1f
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (position > 0) {
                                topMargin = SolTheme.dp(activity, 4)
                            }
                        }
                    }

                    val cover = ImageView(activity).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            SolTheme.dp(activity, 52),
                            SolTheme.dp(activity, 52)
                        )
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundColor(SolTheme.surface2)
                        contentDescription = "Capa de ${song.title}"
                        tag = song.id
                    }
                    SolTheme.clipCover(cover, 10)
                    AlbumArtLoader.loadAsync(activity, song, 160) { bmp ->
                        if (cover.tag == song.id && bmp != null) {
                            SolTheme.applyCoverBitmap(cover, bmp)
                        }
                    }
                    row.addView(cover)

                    val label = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        ).apply {
                            marginStart = SolTheme.dp(activity, 12)
                            marginEnd = SolTheme.dp(activity, 6)
                        }
                    }
                    val prefix = when {
                        isCurrent -> "Tocando agora"
                        position == cur + 1 -> "A seguir"
                        isPast -> "Já tocou"
                        else -> "Na fila"
                    }
                    label.addView(
                        SolTheme.caption(activity, prefix, 11.5f)
                            .apply {
                                setTextColor(
                                    if (isCurrent) accent
                                    else SolTheme.textHint
                                )
                                maxLines = 1
                            }
                    )
                    label.addView(
                        SolTheme.body(activity, song.title, 15f, true)
                            .apply {
                                maxLines = 2
                                ellipsize =
                                    android.text.TextUtils.TruncateAt.END
                                if (isCurrent) setTextColor(accent)
                            }
                    )
                    label.addView(
                        SolTheme.caption(activity, song.artist, 12.5f)
                            .apply {
                                maxLines = 1
                                ellipsize =
                                    android.text.TextUtils.TruncateAt.END
                            }
                    )
                    row.addView(label)

                    if (isCurrent) {
                        val bars = BeatBarsView(activity, 5).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                SolTheme.dp(activity, 30),
                                SolTheme.dp(activity, 22)
                            ).apply {
                                marginEnd = SolTheme.dp(activity, 8)
                            }
                            this.accent = accent
                            accentSoft = SolTheme.accentSoft
                            playingProvider = { PlayerManager.isPlaying }
                            val source = EnvelopeBeatSource(
                                BeatEnvelopeStore.cached(activity, song)
                            ) { PlayerManager.currentPosition() }
                            this.source = source
                            if (source.envelope == null) {
                                BeatEnvelopeStore.envelopeAsync(
                                    activity, song
                                ) { envelope ->
                                    source.envelope = envelope
                                }
                            }
                            contentDescription = "Música tocando agora"
                        }
                        row.addView(bars)
                        bars.post { bars.setRunning(true) }
                    } else {
                        val remove = SolTheme.iconButton(
                            activity, R.drawable.ic_close,
                            SolTheme.textSecondary, 44, 11
                        )
                        remove.contentDescription =
                            "Remover ${song.title} da fila"
                        remove.setOnClickListener {
                            if (PlayerManager.removeFromQueue(position)) {
                                render(keepScroll = true)
                            }
                        }
                        row.addView(remove)
                    }

                    if (position > cur) {
                        val handle = TextView(activity).apply {
                            text = "≡"
                            textSize = 22f
                            gravity = Gravity.CENTER
                            setTextColor(SolTheme.textHint)
                            contentDescription =
                                "Arrastar ${song.title} para reordenar"
                            layoutParams = LinearLayout.LayoutParams(
                                SolTheme.dp(activity, 44),
                                SolTheme.dp(activity, 56)
                            )
                        }
                        handle.setOnTouchListener { _, event ->
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    dragPosition = position
                                    dragStartY = event.rawY
                                    dragRowHeight =
                                        row.height.coerceAtLeast(1)
                                    sheet.scroll
                                        .requestDisallowInterceptTouchEvent(
                                            true
                                        )
                                    row.alpha = 0.85f
                                    true
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    // 2.13.1: durante o arraste só a
                                    // linha acompanha o dedo. Antes
                                    // cada passo reconstruía a lista
                                    // inteira no meio do toque —
                                    // crash e linhas duplicadas.
                                    if (dragPosition >= 0) {
                                        row.translationY =
                                            event.rawY - dragStartY
                                        row.bringToFront()
                                    }
                                    true
                                }
                                MotionEvent.ACTION_UP,
                                MotionEvent.ACTION_CANCEL -> {
                                    val dy = event.rawY - dragStartY
                                    val steps =
                                        (dy / dragRowHeight).roundToInt()
                                    val target = (position + steps)
                                        .coerceIn(
                                            cur + 1,
                                            PlayerManager.queue.size - 1
                                        )
                                    if (event.actionMasked ==
                                        MotionEvent.ACTION_UP &&
                                        target != position
                                    ) {
                                        PlayerManager.moveInQueue(
                                            position, target
                                        )
                                    }
                                    dragPosition = -1
                                    row.translationY = 0f
                                    sheet.scroll
                                        .requestDisallowInterceptTouchEvent(
                                            false
                                        )
                                    render(keepScroll = true)
                                    true
                                }
                                else -> false
                            }
                        }
                        row.addView(handle)
                    }

                    if (!isCurrent) {
                        var downX = 0f
                        var downY = 0f
                        var swiping = false
                        row.setOnTouchListener { view, event ->
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    downX = event.rawX
                                    downY = event.rawY
                                    swiping = false
                                    false
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    val dx = event.rawX - downX
                                    val dy = event.rawY - downY
                                    if (!swiping &&
                                        abs(dx) > SolTheme.dp(activity, 24) &&
                                        abs(dx) > abs(dy) * 1.6f
                                    ) {
                                        swiping = true
                                        sheet.scroll
                                            .requestDisallowInterceptTouchEvent(
                                                true
                                            )
                                    }
                                    if (swiping) {
                                        view.translationX = dx
                                        view.alpha = if (isPast) {
                                            0.55f
                                        } else {
                                            1f - (abs(dx) / view.width)
                                                .coerceIn(0f, 0.6f)
                                        }
                                        true
                                    } else {
                                        false
                                    }
                                }
                                MotionEvent.ACTION_UP,
                                MotionEvent.ACTION_CANCEL -> {
                                    if (swiping) {
                                        val dx = event.rawX - downX
                                        val threshold = view.width * 0.38f
                                        sheet.scroll
                                            .requestDisallowInterceptTouchEvent(
                                                false
                                            )
                                        if (abs(dx) > threshold &&
                                            PlayerManager
                                                .removeFromQueue(position)
                                        ) {
                                            Toast.makeText(
                                                activity,
                                                "Removida da fila " +
                                                    "(a música continua " +
                                                    "na biblioteca)",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            render(keepScroll = true)
                                        } else {
                                            view.animate()
                                                .translationX(0f)
                                                .alpha(
                                                    if (isPast) 0.55f else 1f
                                                )
                                                .setDuration(190)
                                                .setInterpolator(
                                                    Anim.emphasizedInterpolator
                                                )
                                                .start()
                                        }
                                        swiping = false
                                        true
                                    } else {
                                        false
                                    }
                                }
                                else -> false
                            }
                        }
                    }

                    row.setOnClickListener {
                        if (position != PlayerManager.currentIndex) {
                            // Tocou naquela, toca aquela primeiro.
                            PlayerManager.jumpTo(position)
                            dialog.dismiss()
                        }
                    }
                    listBox.addView(row)
                }

                if (lastShown < q.size - 1) {
                    val more = SolTheme.secondaryButton(
                        activity,
                        "Mostrar mais (" +
                            (q.size - 1 - lastShown) + ")"
                    ) {
                        windowAfter += 60
                        render(keepScroll = true)
                    }
                    more.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        SolTheme.dp(activity, 48)
                    ).apply {
                        topMargin = SolTheme.dp(activity, 8)
                    }
                    listBox.addView(more)
                }

                if (keepScroll && scrollY > 0) {
                    sheet.scroll.post { sheet.scroll.scrollTo(0, scrollY) }
                } else if (!keepScroll) {
                    // Abre já mostrando a atual e as próximas.
                    sheet.scroll.post {
                        val target = listBox.getChildAt(
                            (cur - firstShown - 1 +
                                if (firstShown > 0) 1 else 0)
                                .coerceAtLeast(0)
                        ) ?: return@post
                        sheet.scroll.scrollTo(
                            0,
                            (listBox.top + target.top -
                                SolTheme.dp(activity, 120))
                                .coerceAtLeast(0)
                        )
                    }
                }
            }
            renderImpl = { renderNow(it) }
            render()
            // 2.16.0: folha viva — música termina ou fone troca
            // com a folha aberta e ela redesenha (antes ficava
            // desatualizada e ações iam para a posição errada).
            val liveListener = object : PlayerManager.Listener {
                override fun onSongChanged(song: Song?) {
                    render(keepScroll = true)
                }
                override fun onPlayStateChanged(isPlaying: Boolean) {}
                override fun onProgress(position: Int, duration: Int) {}
                override fun onQueueChanged() {
                    render(keepScroll = true)
                }
            }
            PlayerManager.addListener(liveListener)
            dialog.setOnDismissListener {
                PlayerManager.removeListener(liveListener)
            }
        }
    }
}
