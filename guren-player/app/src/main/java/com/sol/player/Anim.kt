package com.sol.player

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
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
import android.widget.FrameLayout
import android.widget.ImageView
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
 * Linguagem de movimento única do Cloud Player.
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
