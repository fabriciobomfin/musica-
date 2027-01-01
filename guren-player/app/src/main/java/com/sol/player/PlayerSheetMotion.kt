package com.sol.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.ColorDrawable
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * O player é uma gaveta: sobe a partir do mini player, a capa
 * cresce junto, e desce do mesmo jeito (inclusive puxando com o
 * dedo). Um único número (0 = mini player, 1 = aberto) desenha
 * tudo, então abrir, fechar e arrastar nunca se desencontram.
 *
 * Nada da biblioteca é escondido ou medido depois: ela só fica
 * atrás, visível pela janela translúcida.
 */
class PlayerSheetMotion(
    private val activity: Activity,
    private val root: ViewGroup,
    private val cover: ImageView,
    private val fading: List<View>,
    private val coverRadiusPx: () -> Float
) {
    companion object {
        private var origin: MotionRect? = null
        private var preview: Bitmap? = null

        /** Chamado pela biblioteca logo antes de abrir o player. */
        fun remember(miniCover: ImageView?, coverPreview: Bitmap?) {
            preview = coverPreview
            origin = miniCover?.takeIf { it.isShown && it.width > 0 }
                ?.let {
                    val at = IntArray(2)
                    it.getLocationOnScreen(at)
                    MotionRect(
                        at[0].toFloat(), at[1].toFloat(),
                        (at[0] + it.width).toFloat(),
                        (at[1] + it.height).toFloat()
                    )
                }
        }

        fun takePreview(): Bitmap? = preview.also { preview = null }
    }

    private var progress = 1f
    private var animator: ValueAnimator? = null

    /** Gaveta em movimento (abrindo, fechando ou no dedo). */
    val running: Boolean get() = progress < 1f

    init {
        activity.window?.setBackgroundDrawable(
            ColorDrawable(Color.TRANSPARENT)
        )
        activity.window?.addFlags(
            WindowManager.LayoutParams.FLAG_DIM_BEHIND
        )
        activity.window?.setDimAmount(0f)
        root.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = SolTheme.dp(view.context, 28) *
                    (1f - progress)
                outline.setRoundRect(
                    0, 0, view.width, view.height + radius.toInt(),
                    radius
                )
            }
        }
    }

    /** Sobe do mini player. Sem animações, abre direto. */
    fun enter(onDone: () -> Unit) {
        if (!Anim.enabled(activity)) {
            apply(1f)
            onDone()
            return
        }
        progress = 0f
        root.alpha = 0f
        root.post {
            root.alpha = 1f
            animate(1f, Anim.PLAYER_ENTER_MS, onDone)
        }
    }

    fun exit(onDone: () -> Unit) {
        animate(0f, Anim.PLAYER_EXIT_MS, onDone)
    }

    private fun animate(target: Float, millis: Long, onDone: () -> Unit) {
        animator?.cancel()
        var cancelled = false
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = millis
            interpolator = Anim.emphasizedInterpolator
            addUpdateListener { apply(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    apply(target)
                    onDone()
                }
            })
            start()
        }
    }

    fun cancel() {
        animator?.cancel()
    }

    /** Retângulo do mini player; antes de ele existir, o previsto. */
    private fun miniRect(): MotionRect {
        origin?.let { return it }
        val metrics = activity.resources.displayMetrics
        return MotionMath.predictedMiniCoverRect(
            metrics.widthPixels.toFloat(),
            metrics.heightPixels.toFloat(),
            metrics.density
        )
    }

    /** Posição da capa dentro da gaveta, sem os deslocamentos. */
    private fun coverPosition(): Pair<Float, Float> {
        var x = 0f
        var y = 0f
        var view: View = cover
        while (view !== root) {
            val parent = view.parent as? ViewGroup ?: break
            x += view.left - parent.scrollX
            y += view.top - parent.scrollY
            view = parent
        }
        return x to y
    }

    /**
     * Durante o movimento quem aparece é uma cópia da capa, solta
     * por cima de tudo: dentro da rolagem a original seria cortada.
     */
    private var flying: ImageView? = null
    private var flyingSource: Drawable? = null

    private fun flyingCover(): ImageView? {
        val host = root.parent as? ViewGroup ?: return null
        val view = flying ?: ImageView(activity).also { created ->
            created.scaleType = ImageView.ScaleType.CENTER_CROP
            created.importantForAccessibility =
                View.IMPORTANT_FOR_ACCESSIBILITY_NO
            created.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val scale = view.scaleX.coerceAtLeast(0.01f)
                    val mini = SolTheme.dp(
                        view.context, CoverDisplay.MINI_COVER_RADIUS_DP
                    ).toFloat()
                    val big = coverRadiusPx()
                    outline.setRoundRect(
                        0, 0, view.width, view.height,
                        (mini + (big - mini) * progress) / scale
                    )
                }
            }
            created.clipToOutline = true
            host.addView(
                created, FrameLayout.LayoutParams(cover.width, cover.height)
            )
            flying = created
        }
        val drawable = cover.drawable
        if (drawable !== flyingSource) {
            flyingSource = drawable
            view.setImageDrawable(
                drawable?.constantState?.newDrawable() ?: drawable
            )
        }
        return view
    }

    private fun land() {
        flying?.let { (it.parent as? ViewGroup)?.removeView(it) }
        flying = null
        flyingSource = null
        cover.alpha = 1f
    }

    private fun apply(value: Float) {
        progress = value.coerceIn(0f, 1f)
        val closed = 1f - progress
        val mini = miniRect()
        val hostAt = IntArray(2)
        (root.parent as? View)?.getLocationOnScreen(hostAt)
        val top = (mini.top - hostAt[1] - SolTheme.dp(activity, 8))
            .coerceAtLeast(0f)
        root.translationY = top * closed
        root.clipToOutline = progress < 1f
        root.invalidateOutline()
        activity.window?.setDimAmount(0.55f * progress)

        val copy = if (progress < 1f && cover.width > 0) {
            flyingCover()
        } else {
            null
        }
        if (copy != null) {
            cover.alpha = 0f
            val (x, y) = coverPosition()
            val small = mini.width / cover.width
            val fromX = mini.left - hostAt[0]
            val fromY = mini.top - hostAt[1]
            copy.pivotX = 0f
            copy.pivotY = 0f
            copy.scaleX = small + (1f - small) * progress
            copy.scaleY = copy.scaleX
            copy.translationX = fromX + (root.left + x - fromX) * progress
            copy.translationY = fromY + (root.top + y - fromY) * progress
            copy.invalidateOutline()
        } else {
            land()
        }
        val fade = MotionMath.clamp01((progress - 0.4f) / 0.6f)
        fading.forEach {
            it.alpha = fade
            it.translationY = SolTheme.dp(activity, 28) * closed
        }
    }

    /**
     * Puxar para baixo fecha acompanhando o dedo; soltar cedo
     * devolve a gaveta ao lugar.
     */
    fun attachDrag(handle: View, canStart: () -> Boolean, close: () -> Unit) {
        var startY = 0f
        var tracker: VelocityTracker? = null
        handle.setOnTouchListener { view, event ->
            val raw = MotionEvent.obtain(event)
            raw.offsetLocation(event.rawX - event.x, event.rawY - event.y)
            val dy = (event.rawY - startY).coerceAtLeast(0f)
            var handled = true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!canStart()) {
                        handled = false
                    } else {
                        startY = event.rawY
                        tracker = VelocityTracker.obtain()
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    animator?.cancel()
                    val travel = root.height.coerceAtLeast(1).toFloat()
                    apply(1f - dy / travel)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracker?.addMovement(raw)
                    tracker?.computeCurrentVelocity(1000)
                    val speed = tracker?.yVelocity ?: 0f
                    tracker?.recycle()
                    tracker = null
                    val flung = speed > SolTheme.dp(activity, 900) &&
                        dy > SolTheme.dp(activity, 24)
                    if (event.actionMasked == MotionEvent.ACTION_UP &&
                        (flung || dy > SolTheme.dp(activity, 140))
                    ) {
                        close()
                    } else {
                        animate(1f, Anim.SHEET_ENTER_MS) {}
                    }
                }
            }
            if (handled) tracker?.addMovement(raw)
            raw.recycle()
            handled
        }
    }
}
