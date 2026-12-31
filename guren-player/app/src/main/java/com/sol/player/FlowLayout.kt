package com.sol.player

import android.content.Context
import android.view.View
import android.view.ViewGroup
import kotlin.math.max

/**
 * Fileira que QUEBRA em várias linhas (2.9.3): chips dos
 * filtros do Baixar nunca são cortados na borda nem escondidos
 * atrás de rolagem horizontal — com a fonte grande do Fabricio,
 * o que não cabe desce para a linha de baixo, inteiro.
 */
class FlowLayout(context: Context) : ViewGroup(context) {

    /** Espaço entre chips e entre linhas, em px. */
    var gapPx: Int = (8 * resources.displayMetrics.density).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = MeasureSpec.getSize(widthMeasureSpec)
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val available = if (widthMode == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE / 2
        } else {
            maxWidth - paddingLeft - paddingRight
        }
        var lineWidth = 0
        var lineHeight = 0
        var totalHeight = 0
        var widest = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            measureChild(child, widthMeasureSpec, heightMeasureSpec)
            val childWidth = child.measuredWidth
            val childHeight = child.measuredHeight
            if (lineWidth > 0 && lineWidth + gapPx + childWidth > available) {
                totalHeight += lineHeight + gapPx
                widest = max(widest, lineWidth)
                lineWidth = childWidth
                lineHeight = childHeight
            } else {
                lineWidth += if (lineWidth > 0) gapPx else 0
                lineWidth += childWidth
                lineHeight = max(lineHeight, childHeight)
            }
        }
        totalHeight += lineHeight
        widest = max(widest, lineWidth)
        val width = if (widthMode == MeasureSpec.EXACTLY) {
            maxWidth
        } else {
            widest + paddingLeft + paddingRight
        }
        setMeasuredDimension(
            width,
            totalHeight + paddingTop + paddingBottom
        )
    }

    override fun onLayout(
        changed: Boolean, left: Int, top: Int, right: Int, bottom: Int
    ) {
        val available = right - left - paddingLeft - paddingRight
        var x = paddingLeft
        var y = paddingTop
        var lineHeight = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val childWidth = child.measuredWidth
            val childHeight = child.measuredHeight
            if (x > paddingLeft && x - paddingLeft + gapPx + childWidth > available) {
                x = paddingLeft
                y += lineHeight + gapPx
                lineHeight = 0
            }
            child.layout(x, y, x + childWidth, y + childHeight)
            x += childWidth + gapPx
            lineHeight = max(lineHeight, childHeight)
        }
    }
}
