package com.sol.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * Equalizador com o desenho do Lark Player (2.12.0): fundo do
 * tema (com foto/opacidade/holofote), curva ligando os pontos
 * das bandas, sliders verticais por frequência com Hz e dB,
 * presets em chips com o selecionado destacado e interruptor
 * liga/desliga — na identidade do Multi Music (vermelho/preto
 * padrão, Cor musical/paleta tingindo os destaques).
 *
 * Arrastar uma banda vira "Personalizado" e aplica ao vivo;
 * desligar não apaga o ajuste. Vale para baixado e streaming
 * (o efeito vive no PlayerManager).
 */
object EqualizerUi {

    fun show(activity: Activity, onChanged: () -> Unit = {}) {
        PlayerManager.loadEqPreset(activity)
        val bandCount = PlayerManager.eqBandFreqsHz.size
            .coerceIn(3, 10)
        val freqs = if (PlayerManager.eqBandFreqsHz.size == bandCount) {
            PlayerManager.eqBandFreqsHz
        } else {
            EqPresets.CANONICAL_FREQS_HZ
        }
        var gains = PlayerManager.eqGains(bandCount).toMutableList()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                SolTheme.dp(activity, 2), SolTheme.dp(activity, 2),
                SolTheme.dp(activity, 2), SolTheme.dp(activity, 4)
            )
        }

        // Cabeçalho: título + "?" + interruptor.
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            SolTheme.body(activity, "Som do seu jeito", 15.5f, true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            }
        )
        header.addView(HelpUi.button(activity, "equalizador"))
        val powerSwitch = Switch(activity).apply {
            isChecked = PlayerManager.eqEnabled
            contentDescription = "Ligar ou desligar o equalizador"
            try {
                thumbTintList =
                    android.content.res.ColorStateList.valueOf(
                        SolTheme.accent
                    )
                trackTintList =
                    android.content.res.ColorStateList.valueOf(
                        SolTheme.withAlpha(SolTheme.accent, 0x66)
                    )
            } catch (ignored: Exception) { }
        }
        header.addView(powerSwitch)
        root.addView(header)

        val stateLabel = SolTheme.caption(activity, "", 13f)
        root.addView(stateLabel)

        // Cartão com curva + bandas.
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.cardElevated(activity, 20)
            setPadding(
                SolTheme.dp(activity, 14), SolTheme.dp(activity, 12),
                SolTheme.dp(activity, 14), SolTheme.dp(activity, 10)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(activity, 12) }
        }
        val curve = EqCurveView(activity)
        // Por trás da curva, o som da música subindo e descendo.
        val stage = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 120)
            )
        }
        PlayerManager.currentSong?.let { song ->
            val file = EnvelopeBeatSource(
                BeatEnvelopeStore.cached(activity, song)
            ) { PlayerManager.currentPosition() }
            val live = LiveBeatSource(
                { PlayerManager.audioSessionId() }, file
            )
            val spectrum = BeatBarsView(activity, 24).apply {
                fixedStyle = Appearance.BEAT_BARS
                source = live
                playingProvider = { PlayerManager.isPlaying }
                alpha = 0.34f
                importantForAccessibility =
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO
                addOnAttachStateChangeListener(
                    object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) {
                            setRunning(true)
                        }

                        override fun onViewDetachedFromWindow(v: View) {
                            live.release()
                        }
                    }
                )
            }
            stage.addView(spectrum)
            if (!BeatData.isPacked(file.envelope)) {
                BeatEnvelopeStore.envelopeAsync(activity, song) {
                    if (it != null) file.envelope = it
                }
            }
        }
        curve.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        stage.addView(curve)
        card.addView(stage)

        val bandsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(activity, 4) }
        }
        val dbLabels = ArrayList<TextView>()
        val sliders = ArrayList<EqBandSlider>()
        for (band in 0 until bandCount) {
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            val dbLabel = SolTheme.caption(activity, "", 11.5f).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            }
            dbLabels.add(dbLabel)
            column.addView(dbLabel)
            val slider = EqBandSlider(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    SolTheme.dp(activity, 44),
                    SolTheme.dp(activity, 190)
                )
                contentDescription =
                    "Banda de ${EqPresets.freqLabel(freqs[band])} hertz"
            }
            sliders.add(slider)
            column.addView(slider)
            column.addView(
                SolTheme.caption(
                    activity,
                    EqPresets.freqLabel(freqs[band]) + " Hz",
                    11.5f
                ).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                }
            )
            bandsRow.addView(column)
        }
        card.addView(bandsRow)
        root.addView(card)

        // Perfis em cartões, cada um com o desenho da sua curva.
        val presets = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(activity, 6) }
        }
        root.addView(presets)

        fun refresh() {
            val enabled = PlayerManager.eqEnabled
            stateLabel.text = when {
                !enabled -> "Desligado — seu ajuste fica guardado"
                PlayerManager.eqPreset == EqPresets.CUSTOM ->
                    "Ajuste personalizado"
                else -> "Perfil: ${PlayerManager.eqPreset}"
            }
            curve.gains = gains
            curve.dimmed = !enabled
            curve.invalidate()
            sliders.forEachIndexed { index, slider ->
                slider.gain = gains[index]
                slider.dimmed = !enabled
                slider.invalidate()
                dbLabels[index].text = EqPresets.dbLabel(
                    gains[index], PlayerManager.eqMaxDb
                )
            }
            presets.removeAllViews()
            val names = EqPresets.NAMES +
                if (PlayerManager.eqPreset == EqPresets.CUSTOM) {
                    listOf(EqPresets.CUSTOM)
                } else {
                    emptyList()
                }
            names.chunked(3).forEach { group ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    weightSum = 3f
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = SolTheme.dp(activity, 8) }
                }
                group.forEachIndexed { column, name ->
                    val selected = enabled && PlayerManager.eqPreset == name
                    val box = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        background = SolTheme.ripple(
                            SolTheme.rounded(
                                activity,
                                if (selected) {
                                    SolTheme.withAlpha(SolTheme.accent, 0x33)
                                } else {
                                    SolTheme.surface2
                                },
                                18,
                                if (selected) SolTheme.accent
                                else SolTheme.borderSoft,
                                if (selected) 2 else 1
                            )
                        )
                        setPadding(
                            SolTheme.dp(activity, 8),
                            SolTheme.dp(activity, 10),
                            SolTheme.dp(activity, 8),
                            SolTheme.dp(activity, 9)
                        )
                        isClickable = true
                        isFocusable = true
                        contentDescription = "Perfil $name" +
                            if (selected) ", selecionado" else ""
                        setOnClickListener {
                            performHapticFeedback(
                                android.view.HapticFeedbackConstants
                                    .CLOCK_TICK
                            )
                            if (name == EqPresets.CUSTOM) {
                                PlayerManager.setEqCustomGains(
                                    activity, gains
                                )
                            } else {
                                PlayerManager.setEqPreset(activity, name)
                                gains = PlayerManager.eqGains(bandCount)
                                    .toMutableList()
                            }
                            powerSwitch.isChecked = true
                            refresh()
                            onChanged()
                        }
                    }
                    box.addView(EqCurveView(activity).apply {
                        this.gains = if (name == EqPresets.CUSTOM) {
                            gains.toList()
                        } else {
                            EqPresets.gainsFor(name, 5)
                        }
                        mini = true
                    }, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        SolTheme.dp(activity, 28)
                    ))
                    box.addView(
                        SolTheme.body(activity, name, 12.5f, true).apply {
                            gravity = Gravity.CENTER
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }
                    )
                    row.addView(box, LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply {
                        if (column > 0) marginStart = SolTheme.dp(activity, 8)
                    })
                }
                presets.addView(row)
            }
        }

        sliders.forEachIndexed { index, slider ->
            slider.onGainChanged = { value, finished ->
                gains[index] = value
                // Ao vivo sem recriar o efeito; salva ao soltar.
                PlayerManager.applyEqLevelsLive(gains)
                if (!powerSwitch.isChecked) {
                    powerSwitch.isChecked = true
                }
                curve.gains = gains
                curve.dimmed = false
                curve.invalidate()
                dbLabels[index].text = EqPresets.dbLabel(
                    value, PlayerManager.eqMaxDb
                )
                stateLabel.text = "Ajuste personalizado"
                if (finished) {
                    PlayerManager.setEqCustomGains(activity, gains)
                    refresh()
                    onChanged()
                }
            }
        }

        powerSwitch.setOnCheckedChangeListener { _, checked ->
            PlayerManager.setEqEnabled(activity, checked)
            refresh()
            onChanged()
        }

        refresh()

        // 2.13.0: folha inferior Lark, sem caixinha nem botão
        // amarelo fora da identidade.
        LarkSheet.show(activity, "Equalizador") { sheet ->
            sheet.content.addView(root)
        }
    }
}

/** Curva ligando os pontos das bandas, como no Lark. */
class EqCurveView(context: Context) : View(context) {

    var gains: List<Float> = emptyList()
    var dimmed: Boolean = false
    /** Versão pequena, dentro dos cartões de perfil. */
    var mini: Boolean = false

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val path = Path()
    private val fillPath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || gains.isEmpty()) return
        val padX = w * 0.06f
        val midY = h / 2f
        val amp = h * 0.42f

        gridPaint.color = SolTheme.withAlpha(SolTheme.textHint, 0x40)
        if (!mini) canvas.drawLine(padX, midY, w - padX, midY, gridPaint)
        linePaint.strokeWidth = (if (mini) 2f else 3.5f) *
            resources.displayMetrics.density
        linePaint.shader = android.graphics.LinearGradient(
            0f, 0f, w, 0f, NeoUi.gradientColors(SolTheme.accent), null,
            android.graphics.Shader.TileMode.CLAMP
        )

        val points = gains.mapIndexed { index, gain ->
            val x = if (gains.size == 1) {
                w / 2f
            } else {
                padX + (w - padX * 2) * index / (gains.size - 1)
            }
            val y = midY - gain.coerceIn(-1f, 1f) * amp
            x to y
        }
        path.reset()
        fillPath.reset()
        points.forEachIndexed { index, (x, y) ->
            if (index == 0) {
                path.moveTo(x, y)
                fillPath.moveTo(x, midY)
                fillPath.lineTo(x, y)
            } else {
                val (px, py) = points[index - 1]
                val cx = (px + x) / 2f
                path.cubicTo(cx, py, cx, y, x, y)
                fillPath.cubicTo(cx, py, cx, y, x, y)
            }
        }
        fillPath.lineTo(points.last().first, midY)
        fillPath.close()

        val alpha = if (dimmed) 0x55 else 0xFF
        fillPaint.color = SolTheme.withAlpha(
            SolTheme.accent, if (dimmed) 0x14 else 0x2E
        )
        canvas.drawPath(fillPath, fillPaint)
        linePaint.color = SolTheme.withAlpha(SolTheme.accent, alpha)
        canvas.drawPath(path, linePaint)
        dotPaint.color = SolTheme.withAlpha(SolTheme.accentSoft, alpha)
        val dotR = 4f * resources.displayMetrics.density
        if (!mini) points.forEach { (x, y) ->
            canvas.drawCircle(x, y, dotR, dotPaint)
        }
    }
}

/**
 * Slider vertical de uma banda: arrastar em qualquer ponto da
 * coluna move o ganho; alvo largo para o dedo, sem conflitar
 * com a rolagem da folha (a folha não rola durante o arraste).
 */
class EqBandSlider(context: Context) : View(context) {

    var gain: Float = 0f
    var dimmed: Boolean = false
    var onGainChanged: ((Float, Boolean) -> Unit)? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rect = android.graphics.RectF()

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromY(event.y, finished = false)
                return true
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                updateFromY(event.y, finished = true)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun updateFromY(y: Float, finished: Boolean) {
        val h = height.toFloat()
        if (h <= 0f) return
        val pad = h * 0.06f
        val usable = h - pad * 2
        val fraction = ((y - pad) / usable).coerceIn(0f, 1f)
        // Topo = +máximo, meio = 0, base = -máximo.
        gain = (1f - fraction * 2f).coerceIn(-1f, 1f)
        invalidate()
        onGainChanged?.invoke(gain, finished)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = h * 0.06f
        val usable = h - pad * 2
        val centerX = w / 2f
        val trackW = 10f * resources.displayMetrics.density
        val fraction = (1f - gain.coerceIn(-1f, 1f)) / 2f
        val thumbY = pad + usable * fraction
        val midY = pad + usable / 2f
        val alpha = if (dimmed) 0x55 else 0xFF

        trackPaint.color = SolTheme.withAlpha(
            SolTheme.textHint, if (dimmed) 0x30 else 0x55
        )
        rect.set(
            centerX - trackW / 2, pad,
            centerX + trackW / 2, pad + usable
        )
        canvas.drawRoundRect(rect, trackW / 2, trackW / 2, trackPaint)

        fillPaint.color = SolTheme.withAlpha(SolTheme.accent, alpha)
        rect.set(
            centerX - trackW / 2, minOf(thumbY, midY),
            centerX + trackW / 2, maxOf(thumbY, midY)
        )
        fillPaint.shader = android.graphics.LinearGradient(
            0f, pad, 0f, pad + usable,
            NeoUi.gradientColors(SolTheme.accent), null,
            android.graphics.Shader.TileMode.CLAMP
        )
        fillPaint.alpha = alpha
        canvas.drawRoundRect(rect, trackW / 2, trackW / 2, fillPaint)

        val dp = resources.displayMetrics.density
        thumbPaint.color = SolTheme.withAlpha(SolTheme.accent, 0x40)
        canvas.drawCircle(centerX, thumbY, 17f * dp, thumbPaint)
        thumbPaint.color = SolTheme.withAlpha(0xFFFFFFFF.toInt(), alpha)
        canvas.drawCircle(centerX, thumbY, 11f * dp, thumbPaint)
        thumbPaint.color = SolTheme.withAlpha(SolTheme.accent, alpha)
        canvas.drawCircle(centerX, thumbY, 5f * dp, thumbPaint)
    }
}
