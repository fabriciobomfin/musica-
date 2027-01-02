package com.sol.player

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import kotlin.math.abs

/**
 * Preenchimento da capa (1.9.1).
 *
 * Até a 1.9.0, o download gravava a capa quadrada com a thumbnail
 * 16:9 no meio e bandas desfocadas/escuras em cima e embaixo
 * (Converter.makeSquareCover). O Fabricio achou estranho — a parte do
 * meio com uma réplica em cima/embaixo — e pediu capa normal, sem
 * efeito, por padrão (igual à música antiga dele, capa quadrada
 * preenchendo tudo).
 *
 * Correção em duas pontas:
 * - Downloads novos gravam a capa já cortada quadrada do centro da
 *   thumbnail, sem bandas (Converter).
 * - A exibição corta as bandas das capas já baixadas, detectando o
 *   padrão (imagem quadrada, faixas superior/inferior bem mais
 *   "lisas" — desfoque — que o centro nítido) sem estragar capa
 *   quadrada de verdade, que não tem esse padrão.
 *
 * Modos (Configurações → Aparência → Preenchimento da capa):
 * - Cortar (padrão): sem efeito, capa preenchendo o espaço.
 * - Desfocado: o efeito antigo, bandas como estão no arquivo.
 * - Inteira: mostra a imagem toda (sem as bandas), com fundo do tema.
 */
object CoverCropMath {

    data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    /** Quadrado central de uma imagem qualquer. Puro. */
    fun centerSquare(width: Int, height: Int): Rect {
        val side = minOf(width, height).coerceAtLeast(1)
        val left = (width - side) / 2
        val top = (height - side) / 2
        return Rect(left, top, left + side, top + side)
    }

    /**
     * Retângulo do conteúdo 16:9 dentro de uma capa quadrada com
     * bandas, ou null se não parecer capa com bandas.
     *
     * [rowSharpness] = energia de detalhe por linha (média da
     * diferença entre pixels vizinhos), uma entrada por linha da
     * imagem (ou amostragem proporcional — aqui esperamos 1 por linha).
     * Banda desfocada tem detalhe muito menor que o centro nítido;
     * capa quadrada de verdade não mostra esse degrau nas duas bordas
     * esperadas (21,875% e 78,125% da altura, para thumbnail 16:9).
     */
    fun bandContentRect(
        width: Int,
        height: Int,
        rowSharpness: DoubleArray
    ): Rect? {
        if (width < 64 || height < 64) return null
        // Só o padrão gerado pelo app: imagem (quase) quadrada.
        val aspect = width.toFloat() / height
        if (aspect < 0.92f || aspect > 1.08f) return null
        if (rowSharpness.size < height) return null

        val contentHeight = (width * 9f / 16f).toInt()
        if (contentHeight <= 0 || contentHeight >= height) return null
        val top = (height - contentHeight) / 2
        val bottom = top + contentHeight
        if (top < height / 10) return null

        fun avg(from: Int, to: Int): Double {
            val a = from.coerceIn(0, height)
            val b = to.coerceIn(a, height)
            if (b <= a) return 0.0
            var sum = 0.0
            for (i in a until b) sum += rowSharpness[i]
            return sum / (b - a)
        }

        val margin = maxOf(2, height / 50)
        val topBand = avg(margin, top - margin)
        val bottomBand = avg(bottom + margin, height - margin)
        val center = avg(top + margin, bottom - margin)
        if (center <= 0.0) return null
        // As duas bandas precisam ser claramente mais lisas que o
        // centro. Um lado só pode ser céu/parede lisa de capa real.
        val threshold = center * 0.55
        if (topBand > threshold || bottomBand > threshold) return null
        return Rect(0, top, width, bottom)
    }

    /**
     * Conteúdo de uma miniatura 4:3 do YouTube com tarjas pretas em
     * cima e embaixo, ou null se não for esse caso. [rowPeak] é o
     * ponto mais claro de cada linha (0..255). Só corta tarjas
     * iguais nos dois lados que deixam um quadro 16:9: arte escura
     * de verdade fica como está.
     */
    fun blackBarRect(width: Int, height: Int, rowPeak: IntArray): Rect? {
        if (width < 64 || height < 64 || rowPeak.size < height) return null
        var top = 0
        while (top < height && rowPeak[top] < 24) top++
        if (top >= height) return null
        var bottom = height
        while (bottom > top && rowPeak[bottom - 1] < 24) bottom--
        val below = height - bottom
        if (top < height / 33 || below < height / 33) return null
        if (abs(top - below) > maxOf(2, height / 40)) return null
        val aspect = width.toFloat() / (bottom - top)
        if (aspect < 1.6f || aspect > 1.95f) return null
        // Uma linha a mais de cada lado some com a borda borrada.
        return Rect(0, top + 1, width, bottom - 1)
    }

    /**
     * Retângulo final a exibir conforme o modo. Puro.
     * - Desfocado: imagem como está.
     * - Cortar: quadrado central do conteúdo (sem bandas).
     * - Inteira: o conteúdo todo (sem bandas), para fitCenter.
     */
    fun displayRect(
        width: Int,
        height: Int,
        rowSharpness: DoubleArray,
        fillMode: String
    ): Rect {
        // 2.5.3: sem modos de preenchimento. Remove só as bandas
        // antigas gravadas pelo app e devolve o conteúdo inteiro;
        // cada tela preenche sua área com recorte central.
        return bandContentRect(width, height, rowSharpness)
            ?: Rect(0, 0, width, height)
    }
}

/**
 * Como a capa ocupa cada espaço (2.5.2). A proporção original é
 * sempre preservada: ou recorte central proporcional
 * (CENTER_CROP), ou imagem inteira proporcional (FIT_CENTER)
 * sobre fundo derivado das bordas da própria arte. Nunca
 * esticar a imagem.
 */
object CoverDisplay {
    /** Mini player: fotinha quadrada fixa, independente da grade. */
    const val MINI_COVER_DP = 56
    const val MINI_COVER_RADIUS_DP = 14

    fun scaleType(
        fillMode: String,
        forceCrop: Boolean = false
    ): ImageView.ScaleType = ImageView.ScaleType.CENTER_CROP

    /** Tamanho proporcional da imagem inteira dentro do espaço. */
    fun fittedSize(
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int
    ): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0 ||
            dstWidth <= 0 || dstHeight <= 0
        ) {
            return 0 to 0
        }
        val scale = minOf(
            dstWidth.toFloat() / srcWidth,
            dstHeight.toFloat() / srcHeight
        )
        return (srcWidth * scale).toInt().coerceAtLeast(1) to
            (srcHeight * scale).toInt().coerceAtLeast(1)
    }

    /** Recorte central proporcional para preencher o espaço. */
    fun cropRect(
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int
    ): CoverCropMath.Rect {
        if (srcWidth <= 0 || srcHeight <= 0 ||
            dstWidth <= 0 || dstHeight <= 0
        ) {
            return CoverCropMath.Rect(0, 0, 1, 1)
        }
        val srcAspect = srcWidth.toFloat() / srcHeight
        val dstAspect = dstWidth.toFloat() / dstHeight
        return if (srcAspect > dstAspect) {
            val width = (srcHeight * dstAspect).toInt()
                .coerceIn(1, srcWidth)
            val left = (srcWidth - width) / 2
            CoverCropMath.Rect(left, 0, left + width, srcHeight)
        } else {
            val height = (srcWidth / dstAspect).toInt()
                .coerceIn(1, srcHeight)
            val top = (srcHeight - height) / 2
            CoverCropMath.Rect(0, top, srcWidth, top + height)
        }
    }

    /** Média simples de cores ARGB. Puro/testável. */
    fun averageColor(colors: List<Int>): Int {
        if (colors.isEmpty()) return 0xFF000000.toInt()
        var r = 0L
        var g = 0L
        var b = 0L
        for (color in colors) {
            r += (color shr 16) and 0xFF
            g += (color shr 8) and 0xFF
            b += color and 0xFF
        }
        val n = colors.size.toLong()
        return (0xFF shl 24) or
            ((r / n).toInt() shl 16) or
            ((g / n).toInt() shl 8) or
            (b / n).toInt()
    }
}

/**
 * Fundo do modo Inteira (2.5.2): degradê das cores das bordas
 * da própria capa, escurecidas. A imagem continua inteira e
 * proporcional, sem faixa preta destoante nem réplica desfocada.
 */
object CoverBackdrop {
    fun drawable(bitmap: Bitmap, horizontal: Boolean): Drawable {
        val left = edgeAverage(bitmap, Edge.LEFT)
        val right = edgeAverage(bitmap, Edge.RIGHT)
        val top = edgeAverage(bitmap, Edge.TOP)
        val bottom = edgeAverage(bitmap, Edge.BOTTOM)
        val center = CoverDisplay.averageColor(
            listOf(left, right, top, bottom)
        )
        val colors = if (horizontal) {
            intArrayOf(
                ColorMath.darken(left, 0.18f),
                ColorMath.darken(center, 0.38f),
                ColorMath.darken(right, 0.18f)
            )
        } else {
            intArrayOf(
                ColorMath.darken(top, 0.18f),
                ColorMath.darken(center, 0.38f),
                ColorMath.darken(bottom, 0.18f)
            )
        }
        return GradientDrawable(
            if (horizontal) {
                GradientDrawable.Orientation.LEFT_RIGHT
            } else {
                GradientDrawable.Orientation.TOP_BOTTOM
            },
            colors
        )
    }

    private enum class Edge { LEFT, RIGHT, TOP, BOTTOM }

    private fun edgeAverage(bitmap: Bitmap, edge: Edge): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return 0xFF000000.toInt()
        val colors = ArrayList<Int>(48)
        val samples = 40
        for (i in 0 until samples) {
            val fraction = if (samples == 1) 0.5f
                else i.toFloat() / (samples - 1)
            val x = when (edge) {
                Edge.LEFT -> (w * 0.015f).toInt().coerceIn(0, w - 1)
                Edge.RIGHT -> (w * 0.985f).toInt().coerceIn(0, w - 1)
                else -> (fraction * (w - 1)).toInt()
            }
            val y = when (edge) {
                Edge.TOP -> (h * 0.015f).toInt().coerceIn(0, h - 1)
                Edge.BOTTOM -> (h * 0.985f).toInt().coerceIn(0, h - 1)
                else -> (fraction * (h - 1)).toInt()
            }
            colors.add(bitmap.getPixel(x, y))
        }
        return CoverDisplay.averageColor(colors)
    }
}

/** Aplica o modo de preenchimento num Bitmap já decodificado. */
object CoverProcessor {

    fun process(bitmap: Bitmap, fillMode: String): Bitmap {
        if (fillMode == Appearance.FILL_BLUR) return bitmap
        // 2.6.1: banda antiga só existe em imagem (quase) quadrada;
        // capa 16:9 não paga o cálculo de nitidez linha a linha.
        val aspect = if (bitmap.height > 0) {
            bitmap.width.toFloat() / bitmap.height
        } else {
            0f
        }
        if (aspect > 1.28f && aspect < 1.38f) return trimBlackBars(bitmap)
        if (bitmap.width < 64 || bitmap.height < 64 ||
            aspect < 0.92f || aspect > 1.08f
        ) {
            return bitmap
        }
        return try {
            val rect = CoverCropMath.displayRect(
                bitmap.width, bitmap.height, rowSharpness(bitmap), fillMode
            )
            if (rect.left == 0 && rect.top == 0 &&
                rect.right == bitmap.width && rect.bottom == bitmap.height
            ) {
                bitmap
            } else {
                Bitmap.createBitmap(
                    bitmap, rect.left, rect.top, rect.width, rect.height
                )
            }
        } catch (ignored: Throwable) {
            bitmap
        }
    }

    /** Tira as tarjas pretas da miniatura 4:3, se houver. */
    private fun trimBlackBars(bitmap: Bitmap): Bitmap = try {
        val w = bitmap.width
        val step = maxOf(1, w / 96)
        val row = IntArray(w)
        val peaks = IntArray(bitmap.height) { y ->
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            var peak = 0.0
            for (x in 0 until w step step) {
                peak = maxOf(peak, luminance(row[x]))
            }
            peak.toInt()
        }
        CoverCropMath.blackBarRect(w, bitmap.height, peaks)?.let {
            Bitmap.createBitmap(bitmap, it.left, it.top, it.width, it.height)
        } ?: bitmap
    } catch (ignored: Throwable) {
        bitmap
    }

    /**
     * Detalhe por linha: média da diferença de luminância entre
     * pixels vizinhos, amostrando colunas para ser barato mesmo em
     * capa grande. Linha de banda desfocada ≈ valor baixo.
     */
    private fun rowSharpness(bitmap: Bitmap): DoubleArray {
        val w = bitmap.width
        val h = bitmap.height
        val result = DoubleArray(h)
        if (w < 4 || h < 4) return result
        val stepX = maxOf(1, w / 128)
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            var sum = 0.0
            var count = 0
            var x = 0
            while (x + stepX < w) {
                sum += abs(luminance(row[x + stepX]) - luminance(row[x]))
                count++
                x += stepX
            }
            result[y] = if (count > 0) sum / count else 0.0
        }
        return result
    }

    private fun luminance(color: Int): Double {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}
