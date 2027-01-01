package com.sol.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * Barrinhas que dançam sobre a música atual. Paradas quando ela
 * está pausada; não gastam nada fora da tela.
 */
class EqBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
    }

    var barColor: Int
        get() = paint.color
        set(value) {
            paint.color = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val playing = PlayerManager.isPlaying && Anim.enabled(context)
        val time = System.nanoTime() / 1_000_000_000.0
        val area = width * 0.56f
        val step = area / 4f
        paint.strokeWidth = step * 0.55f
        val bottom = height * 0.70f
        val tallest = height * 0.40f
        for (i in 0 until 4) {
            val level = if (playing) {
                0.2 + 0.8 * abs(sin(time * (4.3 + i * 1.1) + i * 1.7))
            } else {
                0.25
            }
            val x = (width - area) / 2f + step * (i + 0.5f)
            canvas.drawLine(
                x, bottom, x, bottom - (tallest * level).toFloat(), paint
            )
        }
        if (playing) postInvalidateOnAnimation()
        else if (isShown) postInvalidateDelayed(400L)
    }
}
