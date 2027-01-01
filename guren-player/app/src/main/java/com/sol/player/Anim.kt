package com.sol.player

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Geometria pura das transições (testável na JVM, sem Android):
 * retângulos em pixels de tela, interpolação de posição,
 * tamanho e raio da capa, direção das abas e escolha do
 * destino ao fechar o player.
 */
data class MotionRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isUsable: Boolean
        get() = width > 0f && height > 0f &&
            left.isFinite() && top.isFinite() &&
            right.isFinite() && bottom.isFinite()

    fun lerp(other: MotionRect, fraction: Float): MotionRect {
        val f = MotionMath.clamp01(fraction)
        return MotionRect(
            MotionMath.lerp(left, other.left, f),
            MotionMath.lerp(top, other.top, f),
            MotionMath.lerp(right, other.right, f),
            MotionMath.lerp(bottom, other.bottom, f)
        )
    }

    fun offset(dx: Float, dy: Float): MotionRect =
        MotionRect(left + dx, top + dy, right + dx, bottom + dy)

    /** Fração da área visível dentro da tela (0..1). */
    fun visibleFraction(screenWidth: Float, screenHeight: Float): Float {
        if (!isUsable || screenWidth <= 0f || screenHeight <= 0f) {
            return 0f
        }
        val visibleWidth = min(right, screenWidth) - max(left, 0f)
        val visibleHeight = min(bottom, screenHeight) - max(top, 0f)
        if (visibleWidth <= 0f || visibleHeight <= 0f) return 0f
        return MotionMath.clamp01(
            (visibleWidth * visibleHeight) / (width * height)
        )
    }
}

object MotionMath {

    fun clamp01(value: Float): Float =
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)

    fun lerp(from: Float, to: Float, fraction: Float): Float =
        from + (to - from) * clamp01(fraction)

    /**
     * Curva cúbica de Bézier (mesma matemática do CSS/Android),
     * resolvida por bisseção: determinística e testável.
     */
    fun cubicBezier(
        fraction: Float,
        x1: Float, y1: Float, x2: Float, y2: Float
    ): Float {
        val x = clamp01(fraction)
        if (x == 0f || x == 1f) return x
        var low = 0f
        var high = 1f
        var t = x
        repeat(28) {
            t = (low + high) / 2f
            val curveX = bezierAxis(t, x1, x2)
            if (curveX < x) low = t else high = t
        }
        return bezierAxis(t, y1, y2)
    }

    private fun bezierAxis(t: Float, p1: Float, p2: Float): Float {
        val inverse = 1f - t
        return 3f * inverse * inverse * t * p1 +
            3f * inverse * t * t * p2 +
            t * t * t
    }

    /** Entrada enfática: sai rápido e assenta suave (Lark). */
    fun emphasized(fraction: Float): Float =
        cubicBezier(fraction, 0.05f, 0.7f, 0.1f, 1f)

    /** Saída enfática: acelera para fora sem tranco inicial. */
    fun emphasizedExit(fraction: Float): Float =
        cubicBezier(fraction, 0.3f, 0f, 0.8f, 0.15f)

    /** Movimento padrão curto (abas, busca, cascatas). */
    fun standard(fraction: Float): Float =
        cubicBezier(fraction, 0.2f, 0f, 0f, 1f)

    /** Direção da troca de aba pela ordem da barra do topo. */
    fun direction(fromIndex: Int, toIndex: Int): Int = when {
        toIndex > fromIndex -> 1
        toIndex < fromIndex -> -1
        else -> 0
    }

    /** Deslize da troca de aba: perto desliza pouco, longe mais. */
    fun tabSlideDp(fromIndex: Int, toIndex: Int): Int =
        when (abs(toIndex - fromIndex)) {
            0 -> 0
            1 -> 26
            else -> 38
        }

    /** Raio interpolado, nunca maior que metade do menor lado. */
    fun radiusLerp(
        fromPx: Float, toPx: Float, fraction: Float,
        rect: MotionRect
    ): Float {
        val maxRadius = min(rect.width, rect.height) / 2f
        return lerp(fromPx, toPx, fraction)
            .coerceIn(0f, max(0f, maxRadius))
    }

    /**
     * Ao fechar o player, a capa volta para o cartão de origem
     * quando ele continua visível e é a mesma música; senão,
     * encolhe até o mini player. Sem mini, usa a origem mesmo
     * fora da tela (a capa some na direção dela).
     */
    fun returnTarget(
        origin: MotionRect?,
        mini: MotionRect?,
        originVisible: Boolean,
        sameSong: Boolean
    ): MotionRect? = when {
        sameSong && originVisible && origin != null &&
            origin.isUsable -> origin
        mini != null && mini.isUsable -> mini
        origin != null && origin.isUsable -> origin
        else -> null
    }

    /** Atraso da cascata, com teto para nunca parecer lento. */
    fun cascadeDelayMs(index: Int, baseMs: Long, stepMs: Long): Long =
        min(baseMs + max(0, index) * stepMs, baseMs + 5 * stepMs)

    /** Retângulo previsto da fotinha do mini player (reserva). */
    fun predictedMiniCoverRect(
        screenWidthPx: Float,
        screenHeightPx: Float,
        density: Float
    ): MotionRect {
        val cover = 56f * density
        val left = (14f + 10f) * density
        val bottom = screenHeightPx - (6f + 10f) * density
        return MotionRect(
            left, bottom - cover,
            min(screenWidthPx, left + cover), bottom
        )
    }
}

/**
 * Linguagem de movimento única do Guren Player.
 *
 * Tudo curto e elegante, sempre respeitando o interruptor
 * Animações e a escala de animação do sistema (a escala do
 * Android já multiplica a duração dos animadores; desligada,
 * [enabled] é falso e cada troca vira instantânea e limpa).
 *
 * Regras que vieram dos defeitos reais no aparelho:
 * - nada de translação em item reciclado de grade/lista —
 *   quem se move é o contêiner inteiro, uma vez só;
 * - folha inferior sobe dentro de uma janela cheia com véu
 *   próprio, sem redimensionar janela nem fantasma ao rolar;
 * - a capa é intocável: ponta a ponta em todos os quadros,
 *   inclusive voando entre o cartão e o player.
 */
object Anim {
    const val FAST_MS = 160L
    const val NORMAL_MS = 240L
    const val SHEET_ENTER_MS = 320L
    const val SHEET_EXIT_MS = 240L
    const val SCREEN_ENTER_MS = 280L
    const val SCREEN_EXIT_MS = 200L
    const val PLAYER_ENTER_MS = 440L
    const val PLAYER_EXIT_MS = 360L

    val emphasizedInterpolator: TimeInterpolator =
        TimeInterpolator { MotionMath.emphasized(it) }
    val exitInterpolator: TimeInterpolator =
        TimeInterpolator { MotionMath.emphasizedExit(it) }
    val standardInterpolator: TimeInterpolator =
        TimeInterpolator { MotionMath.standard(it) }

    /** Lógica pura: interruptor do app E escala do sistema. */
    fun shouldAnimate(appToggle: Boolean, systemScale: Float): Boolean =
        appToggle && systemScale > 0f

    /** Escala de animação do sistema (0 = desligada). */
    fun systemScale(context: Context): Float = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        )
    } catch (ignored: Exception) {
        1f
    }

    fun enabled(context: Context): Boolean =
        shouldAnimate(SolTheme.appearance.animations, systemScale(context))

    /** Volta a view ao estado limpo, sem resíduo de animação. */
    fun reset(view: View) {
        view.animate().cancel()
        view.alpha = 1f
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.rotation = 0f
    }

    /** Entrada suave: sobe um pouco e aparece. */
    fun enter(view: View, delayMs: Long = 0L, riseDp: Int = 14) {
        if (!enabled(view.context)) {
            reset(view)
            return
        }
        view.animate().cancel()
        view.alpha = 0f
        view.translationX = 0f
        view.translationY = SolTheme.dp(view.context, riseDp).toFloat()
        view.animate().alpha(1f).translationY(0f)
            .setDuration(NORMAL_MS).setStartDelay(delayMs)
            .setInterpolator(emphasizedInterpolator).start()
    }

    /** Entrada só com fade (itens reciclados: sem translação). */
    fun fadeEnter(view: View, delayMs: Long = 0L) {
        if (!enabled(view.context)) {
            view.animate().cancel()
            view.alpha = 1f
            view.translationX = 0f
            view.translationY = 0f
            return
        }
        view.animate().cancel()
        view.alpha = 0f
        view.translationX = 0f
        view.translationY = 0f
        view.animate().alpha(1f).setDuration(NORMAL_MS)
            .setStartDelay(delayMs)
            .setInterpolator(standardInterpolator).start()
    }

    /**
     * Troca de conteúdo de aba/grupo: o contêiner inteiro
     * desliza na direção da ordem da barra e surge. Itens
     * reciclados nunca se movem por conta própria.
     * [direction] > 0: destino à direita, conteúdo vem da
     * direita. 0: só fade com leve subida (ordenação, filtro).
     */
    fun contentSwap(view: View, direction: Int = 0, slideDp: Int = 26) {
        if (!enabled(view.context)) {
            reset(view)
            return
        }
        view.animate().cancel()
        view.alpha = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        if (direction == 0) {
            view.translationX = 0f
            view.translationY = SolTheme.dp(view.context, 8).toFloat()
        } else {
            view.translationX =
                direction * SolTheme.dp(view.context, slideDp).toFloat()
            view.translationY = 0f
        }
        view.animate().alpha(1f).translationX(0f).translationY(0f)
            .setDuration(260)
            .setInterpolator(emphasizedInterpolator).start()
    }

    /**
     * Entrar no Baixar: animação própria de seção, diferente
     * das outras abas — o conteúdo abaixo do cabeçalho e da
     * barra sobe em cascata curta e surge, como quem entra
     * noutra parte do aplicativo. Cabeçalho/barra ficam
     * parados (continuidade visual entre as abas).
     */
    fun sectionEnter(root: View, skipChildren: Int = 0) {
        if (!enabled(root.context)) {
            reset(root)
            if (root is ViewGroup) {
                for (i in 0 until root.childCount) {
                    reset(root.getChildAt(i))
                }
            }
            return
        }
        reset(root)
        if (root !is ViewGroup) {
            enter(root, riseDp = 26)
            return
        }
        var cascade = 0
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (i < skipChildren || child.visibility != View.VISIBLE) {
                reset(child)
                continue
            }
            child.animate().cancel()
            child.alpha = 0f
            child.translationX = 0f
            child.translationY =
                SolTheme.dp(child.context, 30).toFloat()
            child.animate().alpha(1f).translationY(0f)
                .setDuration(340)
                .setStartDelay(
                    MotionMath.cascadeDelayMs(cascade, 0L, 42L)
                )
                .setInterpolator(emphasizedInterpolator).start()
            cascade++
        }
    }

    /** Toque com resposta visual breve (escala e volta). */
    fun press(view: View) {
        if (!enabled(view.context)) return
        view.animate().cancel()
        view.animate().scaleX(0.96f).scaleY(0.96f)
            .setDuration(90)
            .setInterpolator(standardInterpolator)
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f)
                    .setDuration(150)
                    .setInterpolator(emphasizedInterpolator).start()
            }.start()
    }

    /** Pop curto (favoritar, selecionar). */
    fun pop(view: View) {
        if (!enabled(view.context)) {
            view.scaleX = 1f
            view.scaleY = 1f
            return
        }
        view.animate().cancel()
        view.scaleX = 0.7f
        view.scaleY = 0.7f
        view.animate().scaleX(1f).scaleY(1f)
            .setDuration(220)
            .setInterpolator(emphasizedInterpolator).start()
    }

    /**
     * Troca de música dentro do player: fade com leve escala,
     * sem deslize — a capa nunca vaza da moldura nem vira
     * fantasma sobre o título.
     */
    /**
     * Troca de capa ao mudar de música: fade com leve escala,
     * sem deslize horizontal (deslizar vazava da moldura e
     * revelava faixa do fundo atrás).
     */
    fun coverSwap(view: View) {
        if (!enabled(view.context)) {
            reset(view)
            return
        }
        view.animate().cancel()
        view.alpha = 0.25f
        view.scaleX = 0.97f
        view.scaleY = 0.97f
        view.translationX = 0f
        view.translationY = 0f
        view.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(280)
            .setInterpolator(emphasizedInterpolator).start()
    }

    /** Capa respira com o play: tocando um pouco maior. */
    fun playScale(view: View, playing: Boolean) {
        val target = if (playing) 1.025f else 1f
        if (!enabled(view.context)) {
            view.scaleX = target
            view.scaleY = target
            return
        }
        view.animate().cancel()
        view.animate().scaleX(target).scaleY(target)
            .setDuration(280)
            .setInterpolator(emphasizedInterpolator).start()
    }

    /**
     * Pulso suave e contínuo (indicador da música tocando).
     * Chamar com active=false ao reciclar/esconder cancela.
     */
    fun pulse(view: View, active: Boolean) {
        view.animate().cancel()
        if (!active || !enabled(view.context)) {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            return
        }
        view.alpha = 1f
        view.animate().alpha(0.45f).scaleX(0.88f).scaleY(0.88f)
            .setDuration(520)
            .setInterpolator(standardInterpolator)
            .withEndAction {
                if (view.visibility == View.VISIBLE &&
                    view.isAttachedToWindow
                ) {
                    view.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(520)
                        .setInterpolator(standardInterpolator)
                        .withEndAction { pulse(view, true) }
                        .start()
                }
            }.start()
    }

    /**
     * Filhos em cascata só com fade: dentro de área rolável,
     * translação em filho virava fantasma/sobreposição.
     */
    fun staggerChildren(parent: ViewGroup) {
        if (!enabled(parent.context)) {
            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i)
                child.animate().cancel()
                child.alpha = 1f
                child.translationX = 0f
                child.translationY = 0f
            }
            return
        }
        for (i in 0 until parent.childCount) {
            fadeEnter(
                parent.getChildAt(i),
                delayMs = MotionMath.cascadeDelayMs(i, 0L, 36L)
            )
        }
    }

    /** Mostra/esconde com fade e leve subida (prévia com olho). */
    fun setVisibleAnimated(view: View, visible: Boolean) {
        if (!enabled(view.context)) {
            view.visibility = if (visible) View.VISIBLE else View.GONE
            reset(view)
            return
        }
        view.animate().cancel()
        if (visible) {
            view.visibility = View.VISIBLE
            view.alpha = 0f
            view.translationY =
                -SolTheme.dp(view.context, 10).toFloat()
            view.animate().alpha(1f).translationY(0f)
                .setDuration(NORMAL_MS)
                .setInterpolator(emphasizedInterpolator).start()
        } else {
            view.animate().alpha(0f)
                .translationY(
                    -SolTheme.dp(view.context, 10).toFloat()
                )
                .setDuration(FAST_MS)
                .setInterpolator(exitInterpolator)
                .withEndAction {
                    view.visibility = View.GONE
                    reset(view)
                }.start()
        }
    }

    /**
     * Busca expandindo/recolhendo a partir da lupa: a caixa
     * cresce na horizontal a partir da direita e surge;
     * recolher encolhe e some antes de liberar o espaço.
     * [onCollapsed] roda só quando a caixa já sumiu (limpar o
     * filtro aí evita a lista pular no meio do movimento).
     */
    fun expandSearch(box: View, expand: Boolean, onCollapsed: () -> Unit = {}) {
        if (!enabled(box.context)) {
            box.visibility = if (expand) View.VISIBLE else View.GONE
            reset(box)
            if (!expand) onCollapsed()
            return
        }
        box.animate().cancel()
        if (expand) {
            box.visibility = View.VISIBLE
            box.alpha = 0f
            box.scaleX = 0.82f
            box.scaleY = 1f
            box.translationY = -SolTheme.dp(box.context, 6).toFloat()
            if (box.width > 0) {
                box.pivotX = box.width.toFloat()
                box.pivotY = box.height / 2f
            }
            box.post {
                box.pivotX = box.width.toFloat()
                box.pivotY = box.height / 2f
            }
            box.animate().alpha(1f).scaleX(1f).translationY(0f)
                .setDuration(230)
                .setInterpolator(emphasizedInterpolator)
                .withEndAction { reset(box) }
                .start()
        } else {
            if (box.visibility != View.VISIBLE) {
                onCollapsed()
                return
            }
            box.pivotX = box.width.toFloat()
            box.pivotY = box.height / 2f
            box.animate().alpha(0f).scaleX(0.88f)
                .translationY(-SolTheme.dp(box.context, 6).toFloat())
                .setDuration(170)
                .setInterpolator(exitInterpolator)
                .withEndAction {
                    box.visibility = View.GONE
                    reset(box)
                    onCollapsed()
                }.start()
        }
    }

    // -------------------------------------------------- diálogos

    /**
     * Estado inicial de folha/tela cheia antes de mostrar:
     * folha fora da tela embaixo com véu transparente; tela
     * cheia transparente. Sem isso o primeiro quadro pisca
     * no destino antes da animação começar.
     */
    fun prepareDialog(dialog: MotionDialog) {
        val root = dialog.motionRoot ?: return
        if (!enabled(root.context)) {
            reset(root)
            dialog.motionScrim?.alpha = 1f
            return
        }
        when (dialog.kind) {
            MotionDialog.Kind.SHEET -> {
                val height = root.measuredHeight.takeIf { it > 0 }
                    ?: root.resources.displayMetrics.heightPixels
                root.alpha = 1f
                root.translationX = 0f
                root.translationY = height.toFloat()
                dialog.motionScrim?.alpha = 0f
            }
            MotionDialog.Kind.SCREEN -> {
                root.alpha = 0f
                root.translationX = 0f
                root.translationY = 0f
                if (root is ViewGroup) {
                    for (i in 0 until root.childCount) {
                        val child = root.getChildAt(i)
                        child.alpha = 0f
                        child.translationY =
                            SolTheme.dp(child.context, 16).toFloat()
                    }
                }
            }
        }
    }

    fun dialogEnter(dialog: MotionDialog) {
        val root = dialog.motionRoot ?: return
        if (!enabled(root.context)) {
            reset(root)
            dialog.motionScrim?.alpha = 1f
            if (root is ViewGroup) {
                for (i in 0 until root.childCount) {
                    reset(root.getChildAt(i))
                }
            }
            return
        }
        when (dialog.kind) {
            MotionDialog.Kind.SHEET -> {
                root.animate().cancel()
                root.animate().translationY(0f)
                    .setDuration(SHEET_ENTER_MS)
                    .setInterpolator(emphasizedInterpolator)
                    .start()
                dialog.motionScrim?.let { scrim ->
                    scrim.animate().cancel()
                    scrim.animate().alpha(1f)
                        .setDuration(240)
                        .setInterpolator(standardInterpolator)
                        .start()
                }
            }
            MotionDialog.Kind.SCREEN -> {
                root.animate().cancel()
                root.animate().alpha(1f)
                    .setDuration(SCREEN_ENTER_MS)
                    .setInterpolator(standardInterpolator)
                    .start()
                if (root is ViewGroup) {
                    for (i in 0 until root.childCount) {
                        val child = root.getChildAt(i)
                        child.animate().cancel()
                        child.animate().alpha(1f).translationY(0f)
                            .setDuration(SCREEN_ENTER_MS)
                            .setStartDelay(
                                MotionMath.cascadeDelayMs(i, 30L, 45L)
                            )
                            .setInterpolator(emphasizedInterpolator)
                            .start()
                    }
                }
            }
        }
    }

    fun dialogExit(dialog: MotionDialog, done: () -> Unit) {
        val root = dialog.motionRoot
        if (root == null || !enabled(root.context) ||
            !root.isAttachedToWindow
        ) {
            done()
            return
        }
        var finished = false
        fun finishOnce() {
            if (!finished) {
                finished = true
                done()
            }
        }
        when (dialog.kind) {
            MotionDialog.Kind.SHEET -> {
                val height = root.height.takeIf { it > 0 }
                    ?: root.measuredHeight
                if (height <= 0) {
                    finishOnce()
                    return
                }
                root.animate().cancel()
                root.animate().translationY(height.toFloat())
                    .setDuration(SHEET_EXIT_MS)
                    .setInterpolator(exitInterpolator)
                    .withEndAction { finishOnce() }
                    .start()
                dialog.motionScrim?.let { scrim ->
                    scrim.animate().cancel()
                    scrim.animate().alpha(0f)
                        .setDuration(SHEET_EXIT_MS)
                        .setInterpolator(standardInterpolator)
                        .start()
                }
            }
            MotionDialog.Kind.SCREEN -> {
                root.animate().cancel()
                if (root is ViewGroup) {
                    for (i in 0 until root.childCount) {
                        val child = root.getChildAt(i)
                        child.animate().cancel()
                        child.animate()
                            .translationY(
                                SolTheme.dp(child.context, 12)
                                    .toFloat()
                            )
                            .setDuration(SCREEN_EXIT_MS)
                            .setInterpolator(exitInterpolator)
                            .start()
                    }
                }
                root.animate().alpha(0f)
                    .setDuration(SCREEN_EXIT_MS)
                    .setInterpolator(standardInterpolator)
                    .withEndAction { finishOnce() }
                    .start()
            }
        }
        // Rede de segurança: animação cancelada pelo sistema
        // nunca deixa o diálogo preso na tela (respeitando a
        // escala de duração do sistema).
        val longestMs = max(SHEET_EXIT_MS, SCREEN_EXIT_MS)
        val scaledMs = (longestMs * systemScale(root.context))
            .toLong()
        root.postDelayed({ finishOnce() }, scaledMs + 300L)
    }

    // ------------------------------------------- troca de Activity

    /**
     * Abre outra tela sem a animação do sistema: quem anima é
     * o conteúdo da tela que entra (abas) ou o elemento
     * compartilhado (player). Sem isso o Android empilha o
     * deslize dele por cima do nosso e vira tranco duplo.
     */
    fun startActivityNoTransition(activity: Activity, intent: Intent) {
        if (Build.VERSION.SDK_INT >= 34) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN, 0, 0
            )
            activity.startActivity(intent)
        } else {
            activity.startActivity(intent)
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
        }
    }

    fun finishNoTransition(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 34) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0
            )
        }
        activity.finish()
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
        }
    }

    /** Animação de janela do alerta clássico já criado. */
    fun applyAlertMotion(dialog: AlertDialog) {
        if (enabled(dialog.context)) {
            dialog.window?.setWindowAnimations(
                R.style.MotionDialogAnimation
            )
        } else {
            dialog.window?.setWindowAnimations(0)
        }
    }

    /** Entrada só com fade do sistema (Notificações, streaming). */
    fun startActivityFade(activity: Activity, intent: Intent) {
        if (!enabled(activity)) {
            startActivityNoTransition(activity, intent)
            return
        }
        if (Build.VERSION.SDK_INT >= 34) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN,
                android.R.anim.fade_in, android.R.anim.fade_out
            )
            activity.startActivity(intent)
        } else {
            activity.startActivity(intent)
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(
                android.R.anim.fade_in, android.R.anim.fade_out
            )
        }
    }
}

/**
 * Diálogo com a linguagem de movimento do app: folha inferior
 * sobe/desce com véu, tela cheia surge com cascata curta.
 * [dismiss] anima a saída antes de fechar de verdade, então
 * voltar, tocar fora, X e qualquer dismiss() dos chamadores
 * saem do mesmo jeito. Desligado o interruptor (ou a escala
 * do sistema), abre e fecha na hora, sem movimento.
 */
class MotionDialog : Dialog {

    enum class Kind { SHEET, SCREEN }

    var kind: Kind = Kind.SHEET
    var motionRoot: View? = null
    var motionScrim: View? = null

    /** Limpeza interna (registro de folhas abertas etc.). */
    var internalOnDismiss: (() -> Unit)? = null

    private var externalOnDismiss: DialogInterface.OnDismissListener? =
        null
    private var exiting = false

    constructor(context: Context) : super(context)
    constructor(context: Context, themeResId: Int) :
        super(context, themeResId)

    override fun setOnDismissListener(
        listener: DialogInterface.OnDismissListener?
    ) {
        externalOnDismiss = listener
        super.setOnDismissListener {
            try {
                internalOnDismiss?.invoke()
            } catch (ignored: Exception) {
            }
            externalOnDismiss?.onDismiss(this)
        }
    }

    override fun show() {
        // Sem a animação de janela do sistema por cima da nossa.
        window?.setWindowAnimations(0)
        Anim.prepareDialog(this)
        super.show()
        Anim.dialogEnter(this)
    }

    override fun dismiss() {
        if (exiting) return
        val activity = context as? Activity
        if (!isShowing || motionRoot == null ||
            !Anim.enabled(context) ||
            activity?.isFinishing == true ||
            activity?.isDestroyed == true
        ) {
            super.dismiss()
            return
        }
        exiting = true
        Anim.dialogExit(this) {
            exiting = false
            super.dismiss()
        }
    }

    /** Fecha já, sem animar (tela morrendo, limpeza). */
    fun dismissImmediately() {
        exiting = false
        motionRoot?.animate()?.cancel()
        motionScrim?.animate()?.cancel()
        super.dismiss()
    }
}

/**
 * Alerta clássico (confirmação/formulário) na mesma linguagem:
 * surge com fade, leve escala e subida; sai no caminho
 * inverso. Interruptor desligado = sem animação de janela.
 */
fun AlertDialog.Builder.showMotion(): AlertDialog {
    val dialog = create()
    Anim.applyAlertMotion(dialog)
    dialog.show()
    return dialog
}

/**
 * Elemento compartilhado do player: a capa de verdade voa do
 * retângulo de origem (cartão da grade/lista/busca, grupo ou
 * fotinha do mini player) até a capa grande, e volta pelo
 * mesmo caminho ao fechar.
 *
 * Técnica escolhida: overlay próprio na janela, sem depender
 * da transição compartilhada do sistema entre Activities —
 * ela briga com a capa que se redimensiona ao montar o
 * player, não sabe encolher para o mini player quando a
 * origem saiu da tela e varia entre fabricantes. Aqui quem
 * manda é a geometria medida: retângulo + raio interpolados
 * quadro a quadro, fundo do player surgindo junto (janela
 * translúcida na entrada, véu na cor do player na volta) e
 * título/controles em cascata curta. A capa de origem some
 * durante o voo (nada duplicado) e a capa real do player só
 * aparece no fim, no mesmo retângulo, em crossfade curto.
 */
object PlayerCoverTransition {

    class Origin(
        val songId: Long,
        val rect: MotionRect,
        val radiusPx: Float,
        val bitmap: Bitmap?,
        val coverRef: WeakReference<View>?,
        val fromMini: Boolean,
        val capturedAtMs: Long
    )

    class Return(
        val songId: Long,
        val rect: MotionRect,
        val radiusPx: Float,
        val bitmap: Bitmap?,
        val background: Drawable?,
        val capturedAtMs: Long
    )

    data class Snapshot(
        val rect: MotionRect,
        val radiusPx: Float,
        val bitmap: Bitmap?
    )

    private var pendingEnter: Origin? = null
    private var pendingReturn: Return? = null
    private var hiddenOrigin: WeakReference<View>? = null

    private const val FRESH_MS = 2500L

    /**
     * Mede e guarda a capa de origem antes de abrir o player.
     * Devolve false (sem esconder nada) quando animações estão
     * desligadas ou a capa não está medida — aí o player abre
     * limpo e instantâneo, como deve ser.
     */
    fun prepareEnter(
        cover: ImageView,
        songId: Long,
        radiusDp: Int,
        fromMini: Boolean
    ): Boolean {
        if (!Anim.enabled(cover.context)) return false
        val snapshot = capture(cover, radiusDp) ?: return false
        restoreHiddenOrigin()
        pendingEnter = Origin(
            songId = songId,
            rect = snapshot.rect,
            radiusPx = snapshot.radiusPx,
            bitmap = snapshot.bitmap,
            coverRef = WeakReference<View>(cover),
            fromMini = fromMini,
            capturedAtMs = SystemClock.uptimeMillis()
        )
        hiddenOrigin = WeakReference<View>(cover)
        cover.alpha = 0f
        return true
    }

    /** Origem pendente válida para esta música, sem consumir. */
    fun peekEnter(songId: Long?): Origin? {
        val origin = pendingEnter ?: return null
        val fresh = SystemClock.uptimeMillis() -
            origin.capturedAtMs <= FRESH_MS
        if (!fresh || (songId != null && origin.songId != songId)) {
            pendingEnter = null
            restoreHiddenOrigin()
            return null
        }
        return origin
    }

    fun consumeEnter(songId: Long?): Origin? {
        val origin = peekEnter(songId)
        if (origin != null) pendingEnter = null
        return origin
    }

    fun cancelEnter() {
        pendingEnter = null
        restoreHiddenOrigin()
    }

    /** Devolve a capa de origem escondida (exceto [except]). */
    fun restoreHiddenOrigin(except: View? = null) {
        val view = hiddenOrigin?.get()
        if (view != null && view !== except && view.alpha == 0f) {
            view.alpha = 1f
        }
        if (view !== except) hiddenOrigin = null
    }

    /** Guarda a capa grande antes de fechar o player. */
    fun prepareReturn(
        songId: Long,
        snapshot: Snapshot,
        background: Drawable?
    ) {
        if (!snapshot.rect.isUsable) return
        pendingReturn = Return(
            songId = songId,
            rect = snapshot.rect,
            radiusPx = snapshot.radiusPx,
            bitmap = snapshot.bitmap,
            background = background,
            capturedAtMs = SystemClock.uptimeMillis()
        )
    }

    fun consumeReturn(): Return? {
        val back = pendingReturn ?: return null
        pendingReturn = null
        // Só vale se a biblioteca voltou já em seguida; aberto
        // pelo launcher depois, nada de voo atrasado.
        return if (SystemClock.uptimeMillis() - back.capturedAtMs <=
            FRESH_MS
        ) {
            back
        } else {
            null
        }
    }

    /**
     * Fotografa a capa como ela está na tela: bitmap original
     * quando é ele que está desenhado (qualidade cheia no
     * voo), senão o desenho da view (placeholder, padding).
     */
    fun capture(cover: ImageView, radiusDp: Int): Snapshot? {
        if (cover.width <= 0 || cover.height <= 0) return null
        val location = IntArray(2)
        cover.getLocationOnScreen(location)
        val rect = MotionRect(
            location[0].toFloat(),
            location[1].toFloat(),
            (location[0] + cover.width).toFloat(),
            (location[1] + cover.height).toFloat()
        )
        if (!rect.isUsable) return null
        val drawableBitmap =
            (cover.drawable as? BitmapDrawable)?.bitmap
                ?.takeIf { !it.isRecycled }
        val bitmap = if (drawableBitmap != null &&
            cover.paddingLeft == 0 && cover.paddingTop == 0 &&
            cover.paddingRight == 0 && cover.paddingBottom == 0
        ) {
            drawableBitmap
        } else {
            try {
                val shot = Bitmap.createBitmap(
                    cover.width, cover.height,
                    Bitmap.Config.ARGB_8888
                )
                cover.draw(Canvas(shot))
                shot
            } catch (ignored: Exception) {
                drawableBitmap
            }
        }
        return Snapshot(
            rect = rect,
            radiusPx = SolTheme.dp(cover.context, radiusDp)
                .toFloat(),
            bitmap = bitmap
        )
    }
}

/** Capa voando: desenha o bitmap preenchendo o retângulo. */
private class FlyingCoverView(
    context: Context,
    private val bitmap: Bitmap?,
    private val fallbackColor: Int
) : View(context) {

    var rect: MotionRect = MotionRect(0f, 0f, 0f, 0f)
        set(value) {
            field = value
            invalidate()
            invalidateOutline()
        }
    var radiusPx: Float = 0f
        set(value) {
            field = value
            invalidate()
            invalidateOutline()
        }

    private val paint = Paint(
        Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
    )
    private val path = Path()
    private val dst = RectF()
    private val src = Rect()

    init {
        importantForAccessibility =
            IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isClickable = false
        elevation = SolTheme.dp(context, 14).toFloat()
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = rect
                if (r.isUsable) {
                    outline.setRoundRect(
                        r.left.toInt(), r.top.toInt(),
                        r.right.toInt(), r.bottom.toInt(),
                        radiusPx
                    )
                } else {
                    outline.setEmpty()
                }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val r = rect
        if (!r.isUsable) return
        dst.set(r.left, r.top, r.right, r.bottom)
        path.reset()
        path.addRoundRect(dst, radiusPx, radiusPx, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(path)
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            // Recorte central proporcional: ponta a ponta em
            // qualquer quadro, sem esticar e sem faixa.
            val dstRatio = r.width / r.height
            val srcRatio = bmp.width.toFloat() / bmp.height
            if (srcRatio > dstRatio) {
                val srcWidth = (bmp.height * dstRatio).toInt()
                    .coerceIn(1, bmp.width)
                val srcLeft = (bmp.width - srcWidth) / 2
                src.set(srcLeft, 0, srcLeft + srcWidth, bmp.height)
            } else {
                val srcHeight = (bmp.width / dstRatio).toInt()
                    .coerceIn(1, bmp.height)
                val srcTop = (bmp.height - srcHeight) / 2
                src.set(0, srcTop, bmp.width, srcTop + srcHeight)
            }
            canvas.drawBitmap(bmp, src, dst, paint)
        } else {
            paint.color = fallbackColor
            canvas.drawRect(dst, paint)
        }
        canvas.restore()
    }
}

/** Entrada e volta do player com a capa voando. */
object PlayerMotion {

    private class EnterState(
        val overlay: FrameLayout,
        val flying: FlyingCoverView,
        val root: View,
        val cover: View,
        val cascadeViews: List<View>,
        val origin: PlayerCoverTransition.Origin
    ) {
        var animator: ValueAnimator? = null
        var decorOffsetX: Float = 0f
        var decorOffsetY: Float = 0f
        var finished: Boolean = false
    }

    private var activeEnter: EnterState? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Janela translúcida antes do setContentView, para a
     * biblioteca continuar visível atrás enquanto o fundo do
     * player surge. Só quando há voo de entrada.
     */
    fun prepareWindow(activity: Activity, songId: Long?) {
        if (PlayerCoverTransition.peekEnter(songId) == null) return
        activity.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setFormat(PixelFormat.TRANSLUCENT)
        }
    }

    /**
     * A capa cresce da origem até a capa grande; fundo surge
     * junto e título/controles entram em cascata. Devolve
     * false se não há voo (abertura limpa e instantânea).
     */
    fun enter(
        activity: Activity,
        root: View,
        cover: ImageView,
        content: ViewGroup,
        header: View?,
        favorite: View?,
        songId: Long?,
        coverRadiusDp: Int,
        onDone: () -> Unit = {}
    ): Boolean {
        val origin = PlayerCoverTransition.consumeEnter(songId)
            ?: return false
        if (!Anim.enabled(activity)) {
            PlayerCoverTransition.restoreHiddenOrigin()
            return false
        }
        val decor = activity.window?.decorView as? ViewGroup
            ?: run {
                PlayerCoverTransition.restoreHiddenOrigin()
                return false
            }
        val cascade = ArrayList<View>()
        header?.let { cascade.add(it) }
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            // A moldura da capa não entra na cascata: quem
            // aparece é a capa voando, no lugar dela.
            if (child.id == R.id.coverFrame) continue
            cascade.add(child)
        }
        val overlay = FrameLayout(activity).apply {
            isClickable = true
            isFocusable = true
            importantForAccessibility =
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val flying = FlyingCoverView(
            activity, origin.bitmap, SolTheme.surface2
        )
        overlay.addView(
            flying,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val state = EnterState(
            overlay, flying, root, cover, cascade, origin
        )
        activeEnter = state

        root.alpha = 0f
        cover.alpha = 0f
        favorite?.alpha = 0f
        cascade.forEach { child ->
            child.alpha = 0f
            // Controles sobem de mais longe, em cascata, atrás da capa.
            child.translationY =
                SolTheme.dp(child.context, 56).toFloat()
        }
        decor.addView(
            overlay,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        positionFlyingAtOrigin(state)

        var started = false
        fun start() {
            if (started || state.finished) return
            started = true
            runEnter(activity, state, coverRadiusDp, onDone)
        }
        // Espera a capa grande assentar quadrada (ela se
        // redimensiona ao montar); começar antes miraria num
        // retângulo que muda no meio do voo e daria salto.
        // A capa voando já está parada sobre a origem, então
        // esperar um quadro ou dois é invisível.
        val layoutListener = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View, left: Int, top: Int, right: Int,
                bottom: Int, oldLeft: Int, oldTop: Int,
                oldRight: Int, oldBottom: Int
            ) {
                if (cover.width > 0 &&
                    cover.width == cover.height
                ) {
                    cover.removeOnLayoutChangeListener(this)
                    start()
                }
            }
        }
        cover.addOnLayoutChangeListener(layoutListener)
        cover.post {
            if (cover.width > 0 && cover.width == cover.height) {
                cover.removeOnLayoutChangeListener(layoutListener)
                start()
            }
        }
        mainHandler.postDelayed({
            cover.removeOnLayoutChangeListener(layoutListener)
            start()
        }, 350L)
        return true
    }

    private fun decorOffset(decor: View): Pair<Float, Float> {
        val location = IntArray(2)
        decor.getLocationOnScreen(location)
        return location[0].toFloat() to location[1].toFloat()
    }

    private fun positionFlyingAtOrigin(state: EnterState) {
        val decor = state.overlay.parent as? View ?: return
        val (offsetX, offsetY) = decorOffset(decor)
        state.decorOffsetX = offsetX
        state.decorOffsetY = offsetY
        state.flying.rect =
            state.origin.rect.offset(-offsetX, -offsetY)
        state.flying.radiusPx = MotionMath.radiusLerp(
            state.origin.radiusPx, state.origin.radiusPx, 0f,
            state.flying.rect
        )
        state.flying.alpha = 1f
    }

    private fun runEnter(
        activity: Activity,
        state: EnterState,
        coverRadiusDp: Int,
        onDone: () -> Unit
    ) {
        val cover = state.cover
        val destRadiusPx =
            SolTheme.dp(activity, coverRadiusDp).toFloat()
        // Cascata curta de título/controles atrás da capa.
        state.cascadeViews.forEachIndexed { index, child ->
            child.animate().cancel()
            child.animate().alpha(1f).translationY(0f)
                .setDuration(420)
                .setStartDelay(
                    MotionMath.cascadeDelayMs(index, 90L, 55L)
                )
                .setInterpolator(Anim.emphasizedInterpolator)
                .start()
        }
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Anim.PLAYER_ENTER_MS
            interpolator = Anim.emphasizedInterpolator
            addUpdateListener { anim ->
                if (state.finished) return@addUpdateListener
                val fraction = anim.animatedFraction
                val decor = state.overlay.parent as? View
                if (decor != null) {
                    val (offsetX, offsetY) = decorOffset(decor)
                    state.decorOffsetX = offsetX
                    state.decorOffsetY = offsetY
                }
                val originLocal = state.origin.rect.offset(
                    -state.decorOffsetX, -state.decorOffsetY
                )
                // Destino relido a cada quadro: se a capa
                // grande assentar de novo, o voo acompanha e
                // pousa exatamente nela, sem salto no fim.
                val coverLocation = IntArray(2)
                cover.getLocationOnScreen(coverLocation)
                val dest = MotionRect(
                    coverLocation[0] - state.decorOffsetX,
                    coverLocation[1] - state.decorOffsetY,
                    coverLocation[0] - state.decorOffsetX +
                        cover.width,
                    coverLocation[1] - state.decorOffsetY +
                        cover.height
                )
                val rect = originLocal.lerp(dest, fraction)
                state.flying.rect = rect
                state.flying.radiusPx = MotionMath.radiusLerp(
                    state.origin.radiusPx, destRadiusPx,
                    fraction, rect
                )
                // Fundo tingido entra junto, opaco bem antes
                // de a capa pousar (a lista some atrás dele).
                state.root.alpha =
                    MotionMath.clamp01(fraction * 1.7f)
                // Crossfade final no mesmo retângulo: a capa
                // real (resolução cheia) assume sem duplicar.
                val handoff =
                    MotionMath.clamp01((fraction - 0.8f) / 0.2f)
                cover.alpha = handoff
                state.flying.alpha = 1f - handoff
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(
                    animation: android.animation.Animator
                ) {
                    finishEnter(activity, state)
                    onDone()
                }

                override fun onAnimationCancel(
                    animation: android.animation.Animator
                ) {
                    // Cancelamento tratado por quem chamou
                    // (voltar no meio do voo).
                }
            })
        }
        state.animator = animator
        animator.start()
    }

    private fun finishEnter(activity: Activity, state: EnterState) {
        if (state.finished) return
        state.finished = true
        if (activeEnter === state) activeEnter = null
        (state.overlay.parent as? ViewGroup)?.removeView(state.overlay)
        state.root.alpha = 1f
        state.cover.alpha = 1f
        state.cascadeViews.forEach { Anim.reset(it) }
        // Player opaco de novo: nada da biblioteca atrás.
        activity.window?.setFormat(PixelFormat.OPAQUE)
        PlayerCoverTransition.restoreHiddenOrigin()
    }

    /**
     * Voltar no meio do voo de entrada: devolve onde a capa
     * voando está agora, para a volta continuar dali.
     */
    fun cancelEnterForExit(): PlayerCoverTransition.Snapshot? {
        val state = activeEnter ?: return null
        val rect = state.flying.rect.offset(
            state.decorOffsetX, state.decorOffsetY
        )
        val snapshot = PlayerCoverTransition.Snapshot(
            rect = rect,
            radiusPx = state.flying.radiusPx,
            bitmap = state.origin.bitmap
        )
        state.animator?.cancel()
        state.finished = true
        activeEnter = null
        (state.overlay.parent as? ViewGroup)?.removeView(state.overlay)
        state.root.alpha = 1f
        state.cover.alpha = 1f
        state.cascadeViews.forEach { Anim.reset(it) }
        return snapshot
    }

    val enterInProgress: Boolean get() = activeEnter != null

    /**
     * Volta na biblioteca: véu na cor do player some enquanto
     * a capa encolhe até o cartão de origem visível ou até a
     * fotinha do mini player. [fallbackRect] é a fotinha
     * prevista quando o mini ainda não está medido.
     */
    fun runReturn(
        activity: Activity,
        listView: ViewGroup?,
        miniCover: ImageView?,
        fallbackRect: MotionRect?
    ): Boolean {
        val back = PlayerCoverTransition.consumeReturn()
            ?: return false
        if (!Anim.enabled(activity) || activity.isFinishing ||
            activity.isDestroyed
        ) {
            PlayerCoverTransition.restoreHiddenOrigin()
            return false
        }
        val decor = activity.window?.decorView as? ViewGroup
            ?: run {
                PlayerCoverTransition.restoreHiddenOrigin()
                return false
            }
        val metrics = activity.resources.displayMetrics
        val screenWidth = metrics.widthPixels.toFloat()
        val screenHeight = metrics.heightPixels.toFloat()

        // Cartão de origem ainda visível e da mesma música?
        var cardCover: ImageView? = null
        var cardRect: MotionRect? = null
        if (listView != null) {
            for (i in 0 until listView.childCount) {
                val item = listView.getChildAt(i)
                val cover = item.findViewById<ImageView>(
                    R.id.itemCover
                ) ?: continue
                if (cover.tag != back.songId) continue
                val rect = screenRect(cover) ?: continue
                if (rect.visibleFraction(
                        screenWidth, screenHeight
                    ) >= 0.8f
                ) {
                    cardCover = cover
                    cardRect = rect
                    break
                }
            }
        }
        val miniRect = miniCover
            ?.takeIf {
                it.visibility == View.VISIBLE &&
                    (it.parent as? View)?.visibility ==
                    View.VISIBLE
            }
            ?.let { screenRect(it) }
        val target = MotionMath.returnTarget(
            origin = cardRect,
            mini = miniRect ?: fallbackRect,
            originVisible = cardRect != null,
            sameSong = cardCover != null
        ) ?: run {
            PlayerCoverTransition.restoreHiddenOrigin()
            return false
        }
        val targetView: View? = when {
            cardCover != null && target == cardRect -> cardCover
            miniCover != null && target == miniRect -> miniCover
            else -> null
        }
        val targetRadiusPx = SolTheme.dp(
            activity,
            if (targetView === miniCover) {
                CoverDisplay.MINI_COVER_RADIUS_DP
            } else {
                SolTheme.appearance.coverRadiusDp
            }
        ).toFloat()

        PlayerCoverTransition.restoreHiddenOrigin(except = targetView)
        targetView?.alpha = 0f

        val overlay = FrameLayout(activity).apply {
            isClickable = true
            isFocusable = true
            importantForAccessibility =
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val scrim = View(activity).apply {
            background = back.background
                ?: SolTheme.screenBackground()
        }
        overlay.addView(
            scrim,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val flying = FlyingCoverView(
            activity, back.bitmap, SolTheme.surface2
        )
        overlay.addView(
            flying,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        decor.addView(
            overlay,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val (offsetX, offsetY) = decorOffset(decor)
        flying.rect = back.rect.offset(-offsetX, -offsetY)
        flying.radiusPx = back.radiusPx
        flying.alpha = 1f
        scrim.alpha = 1f

        var finished = false
        fun cleanup() {
            if (finished) return
            finished = true
            (overlay.parent as? ViewGroup)?.removeView(overlay)
            // Sempre inteira no fim: um voo interrompido no meio
            // deixava a capa do cartão quase transparente.
            targetView?.alpha = 1f
            PlayerCoverTransition.restoreHiddenOrigin()
        }
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Anim.PLAYER_EXIT_MS
            interpolator = Anim.emphasizedInterpolator
            addUpdateListener { anim ->
                if (finished) return@addUpdateListener
                val fraction = anim.animatedFraction
                val (nowOffsetX, nowOffsetY) = decorOffset(decor)
                val from = back.rect.offset(-nowOffsetX, -nowOffsetY)
                // Destino relido: mini player subindo ou lista
                // assentando não deixam a capa pousar torta.
                val liveTarget = targetView
                    ?.let { screenRect(it) }
                    ?.offset(-nowOffsetX, -nowOffsetY)
                    ?: target.offset(-nowOffsetX, -nowOffsetY)
                val rect = from.lerp(liveTarget, fraction)
                flying.rect = rect
                flying.radiusPx = MotionMath.radiusLerp(
                    back.radiusPx, targetRadiusPx, fraction, rect
                )
                scrim.alpha =
                    1f - MotionMath.clamp01(fraction * 1.12f)
                // Pouso: a capa real do cartão/mini assume no
                // mesmo retângulo, sem duplicar nem piscar.
                val handoff =
                    MotionMath.clamp01((fraction - 0.82f) / 0.18f)
                if (targetView != null) {
                    targetView.alpha = handoff
                    flying.alpha = 1f - handoff
                } else {
                    flying.alpha = 1f - handoff
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(
                    animation: android.animation.Animator
                ) {
                    cleanup()
                }

                override fun onAnimationCancel(
                    animation: android.animation.Animator
                ) {
                    cleanup()
                }
            })
        }
        overlay.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    animator.cancel()
                    cleanup()
                }
            }
        )
        animator.start()
        return true
    }

    private fun screenRect(view: View): MotionRect? {
        if (view.width <= 0 || view.height <= 0) return null
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val rect = MotionRect(
            location[0].toFloat(),
            location[1].toFloat(),
            (location[0] + view.width).toFloat(),
            (location[1] + view.height).toFloat()
        )
        return rect.takeIf { it.isUsable }
    }
}
