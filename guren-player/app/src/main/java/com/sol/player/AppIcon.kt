package com.sol.player

import android.app.Activity
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/**
 * Ícone único do Guren Player dentro do aplicativo (2.11.1).
 *
 * É o mesmo ícone da tela inicial escolhido pelo Fabricio
 * (opção 2): chama/caveira vermelha sobre degradê vermelho
 * escuro para preto, sem disco/anel extra por cima. O selo de
 * notificações fica inteiro dentro da área reservada do
 * ícone, acima e do ladinho, sem corte.
 */
object AppIconSpec {
    /** O ícone tem fundo próprio (degradê); nada extra atrás. */
    const val HAS_BACKGROUND = true

    /** Arte dentro da área de toque, com respiro para o selo. */
    fun artDp(sizeDp: Int): Int =
        if (sizeDp <= 28) sizeDp else (sizeDp - 8).coerceAtLeast(24)

    /** Selo dentro dos limites: nenhum deslocamento para fora. */
    const val BADGE_OFFSET_X_DP = 0
    const val BADGE_OFFSET_Y_DP = 0
    const val BADGE_ELEVATION_DP = 16
    const val BADGE_MIN_DP = 20

    fun badgeText(unread: Int): String = when {
        unread <= 0 -> ""
        unread > 99 -> "99+"
        else -> unread.toString()
    }
}

object AppIcon {

    private const val BADGE_TAG = "app_icon_badge"
    private const val ART_TAG = "app_icon_art"

    fun build(
        activity: Activity,
        sizeDp: Int = 48,
        accent: Int = SolTheme.accent,
        unread: Int = NotificationCenterStore(activity).unreadCount(),
        showBadge: Boolean = true,
        descriptionText: String = "Ícone do Guren Player",
        onClick: (() -> Unit)? = null
    ): FrameLayout {
        val dp = { value: Int -> SolTheme.dp(activity, value) }
        val wrap = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            isClickable = onClick != null
            isFocusable = onClick != null
            contentDescription = description(descriptionText, unread)
            if (onClick != null) setOnClickListener { onClick() }
        }
        // Mesmo ícone da tela inicial, sem disco nem anel extra.
        val art = AppIconSpec.artDp(sizeDp)
        wrap.addView(
            ImageView(activity).apply {
                tag = ART_TAG
                setImageResource(R.drawable.ic_app_icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = null
            },
            FrameLayout.LayoutParams(
                dp(art), dp(art), Gravity.BOTTOM or Gravity.START
            )
        )
        if (showBadge) {
            val badge = TextView(activity).apply {
                tag = BADGE_TAG
                text = AppIconSpec.badgeText(unread)
                textSize = 11f
                gravity = Gravity.CENTER
                includeFontPadding = false
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
                background = NeoUi.badge(activity, accent)
                minWidth = dp(AppIconSpec.BADGE_MIN_DP)
                minHeight = dp(AppIconSpec.BADGE_MIN_DP)
                setPadding(dp(5), dp(2), dp(5), dp(2))
                elevation = dp(AppIconSpec.BADGE_ELEVATION_DP).toFloat()
                visibility = if (unread > 0) View.VISIBLE else View.GONE
            }
            // Inteiro dentro da área do ícone: topo/direita sem
            // tradução para fora, então pai nenhum corta o número.
            wrap.addView(
                badge,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                )
            )
        }
        return wrap
    }

    /**
     * Animaçãozinha ao tocar no ícone (2.12.0): a cabecinha da
     * chama balança com escala elástica e solta um pouquinho de
     * fogo, como no Lark. Curta, sem abrir tela nenhuma e sem
     * atrasar nada; Animações desligadas = nada acontece.
     */
    fun playWiggle(activity: Activity, wrap: View?) {
        if (wrap == null || !Anim.enabled(activity)) return
        val frame = wrap as? FrameLayout ?: return
        val art = frame.findViewWithTag<ImageView>(ART_TAG) ?: return
        art.animate().cancel()
        art.rotation = 0f
        art.scaleX = 1f
        art.scaleY = 1f
        art.pivotX = art.width / 2f
        art.pivotY = art.height.toFloat()
        val rotation = android.animation.ObjectAnimator.ofFloat(
            art, View.ROTATION, 0f, -9f, 8f, -5f, 3f, 0f
        ).apply { duration = 560 }
        val scaleX = android.animation.ObjectAnimator.ofFloat(
            art, View.SCALE_X, 1f, 1.10f, 0.96f, 1.04f, 1f
        ).apply { duration = 560 }
        val scaleY = android.animation.ObjectAnimator.ofFloat(
            art, View.SCALE_Y, 1f, 1.14f, 0.94f, 1.05f, 1f
        ).apply { duration = 560 }
        android.animation.AnimatorSet().apply {
            playTogether(rotation, scaleX, scaleY)
            interpolator =
                android.view.animation.DecelerateInterpolator(1.4f)
            start()
        }
        // Foguinho: bolinhas quentes subindo da cabeça da chama.
        val fireColors = intArrayOf(
            0xFFFF5722.toInt(), 0xFFFF9800.toInt(),
            0xFFFFC107.toInt(), SolTheme.accent
        )
        for (i in 0 until 6) {
            val size = SolTheme.dp(activity, 5 + (i % 3) * 2)
            val spark = View(activity).apply {
                background = SolTheme.rounded(
                    activity, fireColors[i % fireColors.size], 999
                )
                alpha = 0.95f
            }
            val startX = frame.width / 2 - size / 2 +
                SolTheme.dp(activity, (i - 2) * 4)
            frame.addView(
                spark,
                FrameLayout.LayoutParams(size, size).apply {
                    leftMargin = startX
                    topMargin = SolTheme.dp(activity, 6)
                }
            )
            spark.animate()
                .translationY(-SolTheme.dp(activity, 16 + i * 3).toFloat())
                .translationX(
                    SolTheme.dp(activity, (i - 2) * 5).toFloat()
                )
                .alpha(0f)
                .scaleX(0.4f)
                .scaleY(0.4f)
                .setDuration(480L + i * 40L)
                .setInterpolator(
                    android.view.animation.DecelerateInterpolator()
                )
                .withEndAction { frame.removeView(spark) }
                .start()
        }
    }

    fun refresh(
        activity: Activity,
        wrap: View?,
        baseDescription: String = "Ícone do Guren Player"
    ) {
        if (wrap == null) return
        val unread = NotificationCenterStore(activity).unreadCount()
        wrap.findViewWithTag<TextView>(BADGE_TAG)?.let { badge ->
            badge.text = AppIconSpec.badgeText(unread)
            badge.visibility = if (unread > 0) View.VISIBLE else View.GONE
        }
        wrap.contentDescription = description(baseDescription, unread)
    }

    private fun description(base: String, unread: Int): String =
        if (unread > 0) {
            "$base. $unread notificações não lidas"
        } else {
            base
        }
}
