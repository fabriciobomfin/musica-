package com.sol.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView

/**
 * Sistema visual dedicado da 2.4.0.
 *
 * Não é uma camada de cor sobre os cartões antigos: fundo,
 * superfícies, pílulas, play e progresso são desenhados por
 * componentes próprios. 2.7.0: sem linhas coloridas ao redor dos
 * cartões (Fabricio achou poluído em qualquer cor) — superfície
 * sólida limpa, e a cor do tema só onde significa algo (botão
 * principal, selecionado, tocando, progresso).
 */
object NeoSpec {
    const val PAGE_PADDING_DP = 14
    const val SEARCH_HEIGHT_DP = 46
    const val CHIP_HEIGHT_DP = 38
    const val GRID_COVER_RATIO = 16f / 9f
    const val DOWNLOAD_THUMB_WIDTH_DP = 128
    const val DOWNLOAD_THUMB_HEIGHT_DP = 72
    const val PLAYER_COVER_MAX_DP = 540
    const val CARD_RADIUS_DP = 20
    const val COVER_RADIUS_DP = 16
    const val PLAYER_COVER_RADIUS_DP = 30
    val COMPONENTS = listOf(
        "NeoBackgroundDrawable", "NeoGlassDrawable",
        "NeoPillDrawable", "NeoCircleDrawable", "NeoRingDrawable",
        "NeoProgressDrawable", "gradientText", "brandText"
    )
}

object NeoUi {
    val violet: Int = 0xFF7C3AED.toInt()
    val violetSoft: Int = 0xFFB388FF.toInt()
    val magenta: Int = 0xFFD946EF.toInt()
    val amber: Int = 0xFFF59E0B.toInt()
    val amberSoft: Int = 0xFFFFC24B.toInt()

    /**
     * Multicolorido só quando ele escolhe essa opção (2.5.0).
     * 2.6.1: SolTheme.appearance já entra normalizada em
     * applyAppearance, então comparar o modo direto evita
     * renormalizar a aparência inteira a cada drawable criado.
     */
    fun multicolor(): Boolean =
        SolTheme.appearance.colorMode == Appearance.COLOR_MULTICOLOR

    // 2.6.1: degradê cacheado por (cor, multicolorido). Era
    // recalculado (lighten/darken x5) em todo glass/pill/circle.
    private val gradientCache = HashMap<Long, IntArray>()

    @Synchronized
    private fun cachedGradient(accent: Int, multi: Boolean): IntArray {
        val key = (accent.toLong() shl 1) or (if (multi) 1L else 0L)
        gradientCache[key]?.let { return it }
        val colors = computeGradientColors(accent, multi)
        if (gradientCache.size > 32) gradientCache.clear()
        gradientCache[key] = colors
        return colors
    }

    /**
     * Cor companheira do degradê. No multicolorido, âmbar pede
     * violeta e vice-versa (ilustração); em cor sólida, é só um
     * tom mais claro da própria cor — nada de arco-íris.
     */
    fun secondary(accent: Int = SolTheme.accent): Int {
        if (!multicolor()) return ColorMath.lighten(accent, 0.30f)
        val r = (accent shr 16) and 0xFF
        val g = (accent shr 8) and 0xFF
        val b = accent and 0xFF
        return if (r > 170 && g > 90 && b < 130) violet else amber
    }

    fun gradientColors(accent: Int = SolTheme.accent): IntArray =
        cachedGradient(accent, multicolor())

    private fun computeGradientColors(
        accent: Int, multi: Boolean
    ): IntArray {
        if (!multi) {
            // Degradê monocromático: tons da cor escolhida.
            return intArrayOf(
                ColorMath.lighten(accent, 0.38f),
                ColorMath.lighten(accent, 0.14f),
                accent,
                ColorMath.darken(accent, 0.22f),
                ColorMath.darken(accent, 0.42f)
            )
        }
        val second = secondary(accent)
        return if (second == violet) {
            intArrayOf(violetSoft, violet, magenta, amberSoft, amber)
        } else {
            intArrayOf(
                ColorMath.lighten(accent, 0.28f), accent, magenta,
                amberSoft, amber
            )
        }
    }

    fun isLight(): Boolean = ColorMath.luminance(SolTheme.bg) > 0.5f

    fun background(
        accent: Int = SolTheme.accent,
        base: Int = SolTheme.bg,
        top: Int = SolTheme.bgTop,
        warm: Int = SolTheme.bgWarm
    ): Drawable = NeoBackgroundDrawable(accent, secondary(accent), base, top, warm)

    fun glass(
        context: Context,
        radiusDp: Int = NeoSpec.CARD_RADIUS_DP,
        fill: Int = SolTheme.surface,
        accent: Int = SolTheme.accent,
        strokeDp: Float = 1.25f,
        fillAlpha: Int = 0xE8,
        glassy: Boolean = false
    ): Drawable = NeoGlassDrawable(
        SolTheme.dp(context, radiusDp).toFloat(),
        SolTheme.dp(context, strokeDp).toFloat().coerceAtLeast(1f),
        fill, fillAlpha, gradientColors(accent), glassy,
        // 2.9.0: contornos coloridos como opção (padrão desligado).
        outline = SolTheme.appearance.outlines
    )

    fun pill(
        context: Context,
        selected: Boolean,
        accent: Int = SolTheme.accent,
        fill: Int = SolTheme.surface2
    ): Drawable = NeoPillDrawable(
        selected, fill, gradientColors(accent),
        SolTheme.dp(context, 1.2f).toFloat().coerceAtLeast(1f),
        outline = SolTheme.appearance.outlines
    )

    fun circle(
        context: Context,
        selected: Boolean = true,
        accent: Int = SolTheme.accent,
        fill: Int = SolTheme.surface2
    ): Drawable = NeoCircleDrawable(
        selected, fill, gradientColors(accent),
        SolTheme.dp(context, 1.6f).toFloat().coerceAtLeast(1f),
        outline = SolTheme.appearance.outlines
    )

    fun ring(
        context: Context,
        accent: Int = SolTheme.accent,
        strokeDp: Float = 2.4f
    ): Drawable = NeoRingDrawable(
        gradientColors(accent),
        SolTheme.dp(context, strokeDp).toFloat().coerceAtLeast(1f)
    )

    fun badge(context: Context, accent: Int = SolTheme.accent): Drawable =
        pill(context, true, accent)

    fun progress(
        context: Context,
        accent: Int = SolTheme.accent
    ): LayerDrawable {
        val track = NeoBarDrawable(
            intArrayOf(
                SolTheme.withAlpha(SolTheme.textPrimary, 0x2E),
                SolTheme.withAlpha(SolTheme.textPrimary, 0x2E)
            ),
            SolTheme.dp(context, 3).toFloat()
        )
        val fill = ClipDrawable(
            NeoBarDrawable(
                gradientColors(accent),
                SolTheme.dp(context, 3).toFloat()
            ),
            Gravity.START, ClipDrawable.HORIZONTAL
        )
        return LayerDrawable(arrayOf(track, fill)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    fun thumb(context: Context, accent: Int = SolTheme.accent): Drawable =
        // 2.14.0: tamanho intrínseco declarado — sem ele o
        // AbsSeekBar colapsava a bolinha do progresso/volume.
        object : NeoCircleDrawable(
            true, SolTheme.surface, gradientColors(accent),
            SolTheme.dp(context, 2f).toFloat().coerceAtLeast(1f),
            innerDot = true
        ) {
            override fun getIntrinsicWidth(): Int =
                SolTheme.dp(context, 20)
            override fun getIntrinsicHeight(): Int =
                SolTheme.dp(context, 20)
        }

    /** Texto com degradê real (nome da saudação, marca, título). */
    fun gradientText(view: TextView, accent: Int = SolTheme.accent) {
        fun apply() {
            val width = view.paint.measureText(view.text?.toString().orEmpty())
                .coerceAtLeast(1f)
            view.paint.shader = LinearGradient(
                0f, 0f, width, 0f, gradientColors(accent), null,
                Shader.TileMode.CLAMP
            )
            view.invalidate()
        }
        if (view.width > 0) apply() else view.post { apply() }
    }

    /** "Multi Music": Multi na cor do texto, Music em degradê via spans. */
    fun brandText(view: TextView, accent: Int = SolTheme.accent) {
        val name = "Multi Music"
        val start = "Multi ".length
        val middle = (start + name.length) / 2
        val text = SpannableString(name)
        fun paint(color: Int, from: Int, to: Int) = text.setSpan(
            ForegroundColorSpan(color), from, to,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        paint(SolTheme.textPrimary, 0, start)
        paint(secondary(accent), start, middle)
        paint(accent, middle, name.length)
        view.text = text
        view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun styleChip(button: Button, selected: Boolean) {
        button.background = pill(button.context, selected)
        button.setTextColor(
            if (selected) SolTheme.onAccent else SolTheme.textSecondary
        )
        button.typeface = Typeface.create(
            Typeface.DEFAULT,
            if (selected) Typeface.BOLD else Typeface.NORMAL
        )
        button.elevation = if (selected) {
            SolTheme.dp(button.context, 6).toFloat()
        } else 0f
    }

    fun styleIconCircle(button: ImageButton, accent: Int = SolTheme.accent) {
        button.background = circle(button.context, false, accent)
        button.elevation = SolTheme.dp(button.context, 4).toFloat()
    }

    fun styleAction(
        button: Button,
        primary: Boolean,
        accent: Int = SolTheme.accent,
        fill: Int = SolTheme.surface2
    ) {
        button.background = pill(button.context, primary, accent, fill)
        button.setTextColor(
            if (primary) ColorMath.onColor(accent) else SolTheme.textPrimary
        )
        button.typeface = Typeface.create(
            Typeface.DEFAULT,
            if (primary) Typeface.BOLD else Typeface.NORMAL
        )
        button.elevation = if (primary) {
            SolTheme.dp(button.context, 5).toFloat()
        } else 0f
    }
}

abstract class NeoDrawable : Drawable() {
    private var alphaValue = 255
    private var colorFilterValue: ColorFilter? = null
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun setAlpha(alpha: Int) {
        alphaValue = alpha; invalidateSelf()
    }

    override fun getAlpha(): Int = alphaValue

    override fun setColorFilter(colorFilter: ColorFilter?) {
        colorFilterValue = colorFilter; invalidateSelf()
    }

    override fun getColorFilter(): ColorFilter? = colorFilterValue

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    protected fun preparePaint() {
        paint.reset()
        paint.isAntiAlias = true
        paint.alpha = alphaValue
        paint.colorFilter = colorFilterValue
    }

    /** Contorno em degradê da cor do tema (2.9.0, opção). */
    protected fun drawOutline(
        canvas: Canvas, rect: RectF, radius: Float,
        colors: IntArray, stroke: Float
    ) {
        preparePaint()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.shader = LinearGradient(
            bounds.left.toFloat(), bounds.top.toFloat(),
            bounds.right.toFloat(), bounds.bottom.toFloat(),
            colors, null, Shader.TileMode.CLAMP
        )
        val inset = stroke / 2f
        canvas.drawRoundRect(
            RectF(rect.left + inset, rect.top + inset,
                rect.right - inset, rect.bottom - inset),
            (radius - inset).coerceAtLeast(0f),
            (radius - inset).coerceAtLeast(0f), paint
        )
    }

    protected fun rectF(inset: Float = 0f): RectF = RectF(
        bounds.left + inset, bounds.top + inset,
        bounds.right - inset, bounds.bottom - inset
    )
}

class NeoBackgroundDrawable(
    private val accent: Int,
    private val secondary: Int,
    private val base: Int,
    private val top: Int,
    private val warm: Int
) : NeoDrawable() {
    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        preparePaint()
        paint.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(),
            b.right.toFloat(), b.bottom.toFloat(),
            intArrayOf(top, base, warm), floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, paint)

        // Brilho ambiente violeta no canto superior esquerdo.
        preparePaint()
        val violetGlow = if (secondary == NeoUi.violet) {
            NeoUi.violet
        } else accent
        paint.shader = RadialGradient(
            b.left + b.width() * 0.08f, b.top + b.height() * 0.02f,
            b.width() * 0.95f,
            intArrayOf(
                SolTheme.withAlpha(violetGlow, 0x3D),
                SolTheme.withAlpha(violetGlow, 0x24),
                SolTheme.withAlpha(violetGlow, 0x00)
            ),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, paint)

        // Reflexo da cor companheira no canto inferior direito.
        // Em cor sólida é tom da própria cor; âmbar só no
        // multicolorido (secondary já resolve isso).
        preparePaint()
        paint.shader = RadialGradient(
            b.right - b.width() * 0.04f, b.bottom - b.height() * 0.05f,
            b.width() * 0.9f,
            intArrayOf(
                SolTheme.withAlpha(secondary, 0x33),
                SolTheme.withAlpha(secondary, 0x1F),
                SolTheme.withAlpha(NeoUi.amber, 0x00)
            ),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, paint)

        // Vinheta leve para a profundidade da ilustração.
        preparePaint()
        paint.shader = RadialGradient(
            b.centerX().toFloat(), b.centerY().toFloat(),
            maxOf(b.width(), b.height()) * 0.78f,
            intArrayOf(0x00000000, 0x33000000),
            floatArrayOf(0.62f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, paint)
    }
}

class NeoGlassDrawable(
    private val radius: Float,
    private val stroke: Float,
    private val fill: Int,
    private val fillAlpha: Int,
    private val colors: IntArray,
    private val glassy: Boolean = false,
    private val outline: Boolean = false
) : NeoDrawable() {
    // 2.7.0: superfície sólida limpa, sem glow nem contorno em
    // degradê. A separação vem do tom da superfície contra o
    // fundo. Um único fill por draw (antes: 4 passes com shader).
    // 2.8.0: estilo Vidro de verdade — preenchimento translúcido
    // com luz suave descendo do topo e um fio de luz neutro na
    // borda superior interna. Sem linha colorida ao redor
    // (banida na 2.7.0): vidro é translucidez, não contorno.
    private val fillColor: Int = SolTheme.withAlpha(fill, fillAlpha)
    override fun draw(canvas: Canvas) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        preparePaint()
        paint.style = Paint.Style.FILL
        if (!glassy) {
            paint.color = fillColor
            canvas.drawRoundRect(rectF(), radius, radius, paint)
            if (outline) drawOutline(canvas, rectF(), radius, colors, stroke)
            return
        }
        val lightTop = ColorMath.lighten(fill, 0.38f)
        paint.shader = LinearGradient(
            bounds.left.toFloat(), bounds.top.toFloat(),
            bounds.left.toFloat(), bounds.bottom.toFloat(),
            intArrayOf(
                SolTheme.withAlpha(lightTop, 0xB8),
                SolTheme.withAlpha(fill, 0x8C),
                SolTheme.withAlpha(fill, 0x66)
            ),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rectF(), radius, radius, paint)
        // Fio de luz no topo (neutro, dentro do cartão).
        preparePaint()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        paint.color = 0x59FFFFFF
        val inset = radius.coerceAtMost(bounds.width() / 2f)
        canvas.drawLine(
            bounds.left + inset, bounds.top + 1.5f,
            bounds.right - inset, bounds.top + 1.5f, paint
        )
        if (outline) drawOutline(canvas, rectF(), radius, colors, stroke)
    }
}

class NeoPillDrawable(
    private val selected: Boolean,
    private val fill: Int,
    private val colors: IntArray,
    private val stroke: Float,
    private val outline: Boolean = false
) : NeoDrawable() {
    // 2.7.0: selecionado/primário = preenchimento na cor do tema
    // (significa ação/escolha); passivo = superfície sólida.
    // Sem contorno colorido nem glow em nenhum dos dois.
    private val fillColor: Int = SolTheme.withAlpha(fill, 0xE6)
    override fun draw(canvas: Canvas) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val radius = bounds.height() / 2f
        preparePaint()
        paint.style = Paint.Style.FILL
        if (selected) {
            paint.shader = LinearGradient(
                bounds.left.toFloat(), bounds.top.toFloat(),
                bounds.right.toFloat(), bounds.bottom.toFloat(),
                colors, null, Shader.TileMode.CLAMP
            )
        } else {
            paint.color = fillColor
        }
        canvas.drawRoundRect(rectF(), radius, radius, paint)
        if (outline && !selected) {
            drawOutline(canvas, rectF(), radius, colors, stroke)
        }
    }
}

open class NeoCircleDrawable(
    private val selected: Boolean,
    private val fill: Int,
    private val colors: IntArray,
    private val stroke: Float,
    private val innerDot: Boolean = false,
    private val outline: Boolean = false
) : NeoDrawable() {
    // 2.7.0: círculo limpo — preenchimento sólido (cor do tema
    // quando é ação principal), sem anel colorido nem glow.
    private val fillColor: Int = SolTheme.withAlpha(fill, 0xE6)
    override fun draw(canvas: Canvas) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val cx = bounds.centerX().toFloat()
        val cy = bounds.centerY().toFloat()
        val radius = minOf(bounds.width(), bounds.height()) / 2f
        preparePaint()
        paint.style = Paint.Style.FILL
        if (selected) {
            paint.shader = LinearGradient(
                bounds.left.toFloat(), bounds.top.toFloat(),
                bounds.right.toFloat(), bounds.bottom.toFloat(),
                colors, null, Shader.TileMode.CLAMP
            )
        } else {
            paint.color = fillColor
        }
        canvas.drawCircle(cx, cy, radius, paint)
        if (outline && !selected && !innerDot) {
            preparePaint()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.shader = LinearGradient(
                bounds.left.toFloat(), bounds.top.toFloat(),
                bounds.right.toFloat(), bounds.bottom.toFloat(),
                colors, null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius - stroke / 2f, paint)
        }
        if (innerDot) {
            preparePaint()
            paint.style = Paint.Style.FILL
            paint.color = 0xFFFFFFFF.toInt()
            canvas.drawCircle(cx, cy, radius * 0.34f, paint)
        }
    }
}

class NeoRingDrawable(
    private val colors: IntArray,
    private val stroke: Float
) : NeoDrawable() {
    // 2.7.0: anel só como destaque de selecionado (canal em uso),
    // traço sólido na cor do tema, sem glow nem degradê.
    override fun draw(canvas: Canvas) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val cx = bounds.centerX().toFloat()
        val cy = bounds.centerY().toFloat()
        val radius = minOf(bounds.width(), bounds.height()) / 2f
        preparePaint()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = colors[colors.size / 2]
        canvas.drawCircle(cx, cy, radius - stroke / 2f, paint)
    }
}

class NeoBarDrawable(
    private val colors: IntArray,
    private val height: Float
) : NeoDrawable() {
    override fun draw(canvas: Canvas) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val cy = bounds.centerY().toFloat()
        val rect = RectF(
            bounds.left.toFloat(), cy - height / 2f,
            bounds.right.toFloat(), cy + height / 2f
        )
        preparePaint()
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            bounds.left.toFloat(), cy, bounds.right.toFloat(), cy,
            colors, null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, height / 2f, height / 2f, paint)
    }

    override fun getIntrinsicHeight(): Int = height.toInt().coerceAtLeast(1)
}
