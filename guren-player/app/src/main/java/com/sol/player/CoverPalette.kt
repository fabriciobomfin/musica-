package com.sol.player

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Paleta de cores da capa (2.9.1). Pedido do Fabricio: no visual
 * imersivo, as cores em volta da capa seguem a paleta da própria
 * capa — e o mini player também, quando ele sai para explorar o
 * aplicativo. Extração simples e barata: reduz a capa, quantiza
 * as cores em baldes e escolhe a dominante e a mais vibrante.
 * Tudo escurecido/clareado o bastante para texto e controles
 * continuarem legíveis. Lógica pura em [CoverPaletteOps].
 */
data class CoverPalette(
    /** Cor mais presente na capa. */
    val dominant: Int,
    /** Cor viva da capa (para destaques). */
    val vibrant: Int,
    /** Fundo escuro derivado da dominante (legível com texto claro). */
    val dark: Int,
    /** Superfície tingida (cartões/mini player sobre o fundo). */
    val surface: Int,
    /** Destaque legível sobre fundo escuro (play, progresso). */
    val accent: Int
)

object CoverPaletteOps {

    /** Saturação HSV aproximada 0..1. Puro. */
    fun saturation(color: Int): Float {
        val r = ((color shr 16) and 0xFF) / 255f
        val g = ((color shr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        if (mx <= 0f) return 0f
        return (mx - mn) / mx
    }

    /** Claridade (value) 0..1. Puro. */
    fun value(color: Int): Float {
        val r = ((color shr 16) and 0xFF) / 255f
        val g = ((color shr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        return max(r, max(g, b))
    }

    /**
     * Escurece até a luminância ficar no máximo em [maxLuminance],
     * preservando o tom. Puro.
     */
    fun darkenTo(color: Int, maxLuminance: Float): Int {
        var result = color
        var guard = 0
        while (ColorMath.luminance(result) > maxLuminance && guard < 24) {
            result = ColorMath.darken(result, 0.18f)
            guard++
        }
        return result
    }

    /**
     * Clareia até a luminância ficar no mínimo em [minLuminance]
     * (destaque visível sobre fundo escuro). Puro.
     */
    fun lightenTo(color: Int, minLuminance: Float): Int {
        var result = color
        var guard = 0
        while (ColorMath.luminance(result) < minLuminance && guard < 24) {
            result = ColorMath.lighten(result, 0.16f)
            guard++
        }
        return result
    }

    /**
     * Monta a paleta a partir dos pixels (ARGB) de uma capa
     * reduzida. Retorna null se não houver pixel opaco.
     * Puro/testável.
     */
    fun fromPixels(pixels: IntArray): CoverPalette? {
        // Baldes de 4 bits por canal: cor parecida cai no mesmo.
        val counts = HashMap<Int, Int>()
        val sums = HashMap<Int, LongArray>()
        var total = 0
        for (pixel in pixels) {
            val alpha = (pixel ushr 24) and 0xFF
            if (alpha < 128) continue
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            counts[key] = (counts[key] ?: 0) + 1
            val sum = sums.getOrPut(key) { longArrayOf(0, 0, 0) }
            sum[0] = sum[0] + r; sum[1] = sum[1] + g; sum[2] = sum[2] + b
            total++
        }
        if (total == 0 || counts.isEmpty()) return null

        fun average(key: Int): Int {
            val n = counts[key]!!.toLong()
            val sum = sums[key]!!
            return (0xFF shl 24) or
                ((sum[0] / n).toInt() shl 16) or
                ((sum[1] / n).toInt() shl 8) or
                (sum[2] / n).toInt()
        }

        // Dominante: balde mais presente, com leve desconto para
        // quase-preto/quase-branco (fundo da arte não manda sozinho
        // se houver cor de verdade com presença parecida).
        var dominantKey = -1
        var dominantScore = -1.0
        var vibrantKey = -1
        var vibrantScore = -1.0
        for ((key, count) in counts) {
            val color = average(key)
            val sat = saturation(color)
            val lum = ColorMath.luminance(color)
            val extreme = if (lum < 0.04f || lum > 0.92f) 0.55 else 1.0
            val domScore = count * extreme * (0.65 + 0.35 * sat)
            if (domScore > dominantScore) {
                dominantScore = domScore
                dominantKey = key
            }
            // Vibrante: cor viva com presença real, nem escura
            // demais nem estourada.
            val v = value(color)
            if (sat > 0.25f && v in 0.20f..0.98f) {
                val vibScore = sat * sat * sqrt(count.toDouble()) *
                    (1.0 - kotlin.math.abs(lum - 0.45f))
                if (vibScore > vibrantScore) {
                    vibrantScore = vibScore
                    vibrantKey = key
                }
            }
        }
        val dominant = average(dominantKey)
        val vibrant = if (vibrantKey >= 0) average(vibrantKey) else dominant
        return paletteFrom(dominant, vibrant)
    }

    /** Deriva fundo/superfície/destaque legíveis. Puro. */
    fun paletteFrom(dominant: Int, vibrant: Int): CoverPalette {
        // Fundo: dominante bem escurecida — texto claro legível.
        val dark = darkenTo(
            ColorMath.blend(dominant, 0xFF000000.toInt(), 0.55f), 0.10f
        )
        // Superfície: fundo com um respiro da cor vibrante.
        val surface = darkenTo(
            ColorMath.blend(dark, vibrant, 0.22f), 0.16f
        )
        // Destaque: vibrante visível sobre o fundo escuro, sem
        // estourar para branco.
        var accent = lightenTo(vibrant, 0.32f)
        if (ColorMath.luminance(accent) > 0.78f) {
            accent = darkenTo(accent, 0.78f)
        }
        return CoverPalette(dominant, vibrant, dark, surface, accent)
    }

    /** Mistura duas paletas (transição suave ao trocar de música). */
    fun blend(a: CoverPalette, b: CoverPalette, fractionB: Float): CoverPalette =
        CoverPalette(
            ColorMath.blend(a.dominant, b.dominant, fractionB),
            ColorMath.blend(a.vibrant, b.vibrant, fractionB),
            ColorMath.blend(a.dark, b.dark, fractionB),
            ColorMath.blend(a.surface, b.surface, fractionB),
            ColorMath.blend(a.accent, b.accent, fractionB)
        )

    /**
     * 2.9.3: fundo do imersivo é só degradê da paleta — sem a
     * capa esticada/desfocada atrás (ficava "pincelado feio",
     * nas palavras dele). Topo na superfície tingida, meio no
     * escuro da dominante, base quase preta com o tom da capa.
     * Puro/testável; luminância sempre descendo (texto legível).
     */
    fun gradientColors(palette: CoverPalette): IntArray =
        intArrayOf(
            darkenTo(palette.surface, 0.16f),
            palette.dark,
            ColorMath.darken(palette.dark, 0.55f)
        )
}

/**
 * Extração assíncrona com cache por música (2.9.1): reduz a capa
 * para 48x48 fora da thread principal; a UI nunca espera.
 */
object CoverPaletteLoader {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sol-palette").apply { isDaemon = true }
    }
    private val cache = LruCache<String, CoverPalette>(64)

    fun cached(key: String): CoverPalette? = cache.get(key)

    fun extractAsync(
        key: String,
        bitmap: Bitmap,
        onResult: (CoverPalette?) -> Unit
    ) {
        cache.get(key)?.let {
            onResult(it)
            return
        }
        executor.execute {
            val palette = try {
                fromBitmap(bitmap)
            } catch (ignored: Throwable) {
                null
            }
            if (palette != null) cache.put(key, palette)
            mainHandler.post { onResult(palette) }
        }
    }

    fun fromBitmap(bitmap: Bitmap): CoverPalette? {
        val side = 48
        val small = if (bitmap.width == side && bitmap.height == side) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, side, side, true)
        }
        val pixels = IntArray(side * side)
        small.getPixels(pixels, 0, side, 0, 0, side, side)
        if (small !== bitmap) small.recycle()
        return CoverPaletteOps.fromPixels(pixels)
    }
}
