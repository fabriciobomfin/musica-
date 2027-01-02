package com.sol.player

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.audiofx.Visualizer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Visual que reage à batida — refeito do zero.
 *
 * O desenho antigo era uma fileira uniforme derivada de UM
 * número (a energia) espalhado pelo histórico: por isso virava
 * pontinhos parados/feios no vídeo do Fabricio. Agora é um
 * espectro de verdade, banda a banda:
 *
 * 1. Ao vivo: FFT do Visualizer do Android na sessão do próprio
 *    player (sem declarar nem pedir RECORD_AUDIO; se o aparelho
 *    recusar ou devolver silêncio com a música tocando, cai para
 *    a reserva e registra no Último log uma vez).
 * 2. Reserva: espectro real medido do arquivo (FFT por janelas
 *    de 100ms na decodificação única, guardado em cache) lido na
 *    posição da reprodução — sincronia exata, sem microfone.
 * 3. Sem espectro ainda (cache antigo ou análise a caminho):
 *    espectro sintetizado do envelope de energia — graves
 *    maiores, decaimento logarítmico, variação orgânica
 *    determinística por banda e o pico da batida empurrando os
 *    graves. Nunca fileira uniforme, nunca pontinho parado.
 * 4. Sem dado nenhum: pulso orgânico ligado à posição.
 *
 * Cinco estilos bem diferentes (Barras com pico que cai, Onda
 * espelhada preenchida, Pontos que pulsam, Anel com raios,
 * Brilho aurora), escolha com prévia animada de cada um na
 * Personalização e nas Configurações de reprodução.
 * Pausado/desligado: repousa baixo e bonito; o laço de desenho
 * só roda tocando + visível (~30fps, invalidando só a si mesmo).
 */

/** Lógica pura do espectro/batida/suavização (testável na JVM). */
object BeatOps {

    /** Janela de energia (RMS) do envelope. */
    const val WINDOW_MS = 50

    /** Janela de cada quadro de espectro guardado no cache. */
    const val SPECTRUM_WINDOW_MS = 100

    /** Janela usada ao analisar hoje: 20 quadros por segundo. */
    const val DECODE_WINDOW_MS = 50

    /** Bandas internas do desenho (reamostradas por estilo). */
    const val CANONICAL_BANDS = 32

    /**
     * Normaliza RMS por janela para energia 0..1: referência é o
     * percentil 95 (pico isolado não achata o resto) e a raiz
     * quadrada levanta trechos baixos sem estourar os altos.
     */
    fun normalizeEnvelope(rmsWindows: List<Float>): FloatArray {
        if (rmsWindows.isEmpty()) return FloatArray(0)
        val sorted = rmsWindows.sorted()
        val refIndex = ((sorted.size - 1) * 0.95f).toInt()
            .coerceIn(0, sorted.size - 1)
        val reference = max(sorted[refIndex], 0.0001f)
        return FloatArray(rmsWindows.size) { i ->
            sqrt((rmsWindows[i] / reference).coerceIn(0f, 1f))
        }
    }

    /** Energia interpolada na posição (ms) do envelope. */
    fun energyAt(envelope: FloatArray, positionMs: Int): Float {
        if (envelope.isEmpty()) return 0f
        val pos = positionMs.coerceAtLeast(0).toFloat() / WINDOW_MS
        val low = pos.toInt().coerceIn(0, envelope.size - 1)
        val high = min(low + 1, envelope.size - 1)
        val frac = (pos - low).coerceIn(0f, 1f)
        return envelope[low] + (envelope[high] - envelope[low]) * frac
    }

    /**
     * Suavização escalar com ataque rápido e queda lenta
     * (mantida para energia; as bandas usam [smoothBands]).
     */
    fun smooth(previous: Float, target: Float, dtMs: Long): Float {
        val t = target.coerceIn(0f, 1f)
        val p = previous.coerceIn(0f, 1f)
        val dt = dtMs.coerceIn(1L, 100L).toFloat()
        val rate = if (t > p) {
            1f - Math.pow(0.30, (dt / 50.0)).toFloat()
        } else {
            1f - Math.pow(0.50, (dt / 180.0)).toFloat()
        }
        return (p + (t - p) * rate).coerceIn(0f, 1f)
    }

    /**
     * Suavização por banda: ataque rápido (graves mais rápidos,
     * o bumbo bate na hora) e queda macia (graves ressoam mais
     * tempo, agudos caem antes). Coeficientes por banda e por
     * direção — é o que separa espectro vivo de tremida.
     */
    fun smoothBands(
        previous: FloatArray,
        target: FloatArray,
        dtMs: Long,
        out: FloatArray = FloatArray(previous.size)
    ): FloatArray {
        val n = min(previous.size, min(target.size, out.size))
        val dt = dtMs.coerceIn(1L, 120L).toDouble()
        for (i in 0 until n) {
            val x = if (n <= 1) 0.0 else i.toDouble() / (n - 1)
            val p = previous[i].coerceIn(0f, 1f)
            val t = target[i].coerceIn(0f, 1f)
            val tau = if (t > p) {
                38.0 + 42.0 * x          // ataque: 38ms graves → 80ms agudos
            } else {
                270.0 - 140.0 * x        // queda: 270ms graves → 130ms agudos
            }
            val rate = 1.0 - exp(-dt / tau)
            out[i] = (p + (t - p) * rate).toFloat().coerceIn(0f, 1f)
        }
        return out
    }

    /** Picos que flutuam e caem com gravidade (estilo Barras). */
    fun updatePeaks(
        peaks: FloatArray,
        bands: FloatArray,
        dtMs: Long
    ): FloatArray {
        val fall = dtMs.coerceIn(0L, 200L) * 0.00055f
        for (i in peaks.indices) {
            val band = bands.getOrElse(i) { 0f }
            peaks[i] = max(band, peaks[i] - fall).coerceIn(0f, 1f)
        }
        return peaks
    }

    /**
     * Barras a partir do histórico de energia. Legado da versão
     * anterior (mantido para compatibilidade/testes); o desenho
     * novo usa o espectro banda a banda.
     */
    fun barsFromHistory(
        history: FloatArray, barCount: Int
    ): FloatArray {
        if (barCount <= 0) return FloatArray(0)
        if (history.isEmpty()) return FloatArray(barCount) { 0.05f }
        return FloatArray(barCount) { bar ->
            val pos = if (barCount == 1) {
                (history.size - 1).toFloat()
            } else {
                bar.toFloat() / (barCount - 1) * (history.size - 1)
            }
            val low = pos.toInt().coerceIn(0, history.size - 1)
            val high = min(low + 1, history.size - 1)
            val frac = pos - low
            val value = history[low] +
                (history[high] - history[low]) * frac
            val center = if (barCount == 1) {
                1f
            } else {
                val x = bar.toFloat() / (barCount - 1) * 2f - 1f
                1f - 0.25f * x * x
            }
            (0.05f + 0.95f * value * center).coerceIn(0.05f, 1f)
        }
    }

    /** Reamostra bandas para outra contagem (interpolação linear). */
    fun resampleBands(
        source: FloatArray,
        count: Int,
        out: FloatArray = FloatArray(count)
    ): FloatArray {
        if (count <= 0) return out
        if (source.isEmpty()) {
            out.fill(0f)
            return out
        }
        for (i in 0 until min(count, out.size)) {
            val pos = if (count == 1) {
                (source.size - 1) / 2f
            } else {
                i.toFloat() / (count - 1) * (source.size - 1)
            }
            val low = pos.toInt().coerceIn(0, source.size - 1)
            val high = min(low + 1, source.size - 1)
            val frac = (pos - low).coerceIn(0f, 1f)
            out[i] = (source[low] +
                (source[high] - source[low]) * frac)
                .coerceIn(0f, 1f)
        }
        return out
    }

    /**
     * Bandas a partir da FFT do Visualizer do Android.
     * Formato: byte[0] = real do DC, byte[1] = real do Nyquist,
     * pares (real, imaginário) para k = 1..n/2-1. Agrupa em
     * bandas logarítmicas 40Hz–16kHz com a mesma inclinação do
     * espectro do arquivo e compressão suave (joelho macio).
     */
    fun fftBands(
        fft: ByteArray,
        bandCount: Int,
        sampleRate: Int = 44100,
        out: FloatArray = FloatArray(bandCount)
    ): FloatArray {
        if (bandCount <= 0) return out
        out.fill(0f)
        val n = fft.size
        if (n < 16) return out
        val edges = SpectrumMath.bandEdges(bandCount, sampleRate)
        val centers = SpectrumMath.bandCenters(bandCount, sampleRate)
        val binHz = sampleRate.toDouble() / n
        for (band in 0 until min(bandCount, out.size)) {
            val fromBin = (edges[band] / binHz).toInt()
                .coerceIn(1, n / 2 - 1)
            val toBin = (edges[band + 1] / binHz).toInt()
                .coerceIn(fromBin + 1, n / 2)
            var peak = 0.0
            var sumSq = 0.0
            for (bin in fromBin until toBin) {
                val re = fft[2 * bin].toDouble()
                val im = fft[2 * bin + 1].toDouble()
                val mag = sqrt(re * re + im * im) / 128.0
                if (mag > peak) peak = mag
                sumSq += mag * mag
            }
            val rms = sqrt(sumSq / (toBin - fromBin))
            val raw = (0.62 * peak + 0.38 * rms) *
                SpectrumMath.tiltFor(centers[band])
            // Joelho macio: silêncio fica ~0, forte satura perto de 1.
            out[band] = (1.0 - exp(-raw * 2.6)).toFloat()
                .coerceIn(0f, 1f)
        }
        return out
    }

    /** Fase pseudo-aleatória determinística por banda (0..2π). */
    fun bandPhase(index: Int): Double {
        var h = (index + 1) * -1640531527
        h = h xor (h ushr 13)
        h *= -2048144789
        h = h xor (h ushr 16)
        return (h and 0xFFFF) / 65535.0 * 2.0 * Math.PI
    }

    /**
     * Espectro sintetizado do envelope (reserva sem FFT nem
     * espectro guardado): perfil logarítmico com graves maiores,
     * formantes que respiram, variação orgânica por banda em
     * ritmos diferentes (agudos mais rápidos) e o fluxo da
     * batida ([flux] = subida recente da energia) empurrando os
     * graves. Determinístico na posição: pausar e voltar mostra
     * o mesmo desenho, sem sorteio a cada quadro.
     */
    fun synthesizedBands(
        energy: Float,
        flux: Float,
        positionMs: Int,
        bandCount: Int,
        out: FloatArray = FloatArray(bandCount)
    ): FloatArray {
        if (bandCount <= 0) return out
        val e = energy.coerceIn(0f, 1f).toDouble()
        val f = flux.coerceIn(0f, 1f).toDouble()
        val t = positionMs.coerceAtLeast(0) / 1000.0
        val level = 0.04 + 0.82 * Math.pow(e, 1.25)
        for (i in 0 until min(bandCount, out.size)) {
            val x = if (bandCount <= 1) 0.0
                else i.toDouble() / (bandCount - 1)
            // Perfil: graves cheios, decaimento log até os agudos.
            var profile = exp(-1.18 * x)
            // Formantes (voz/instrumentos) que respiram devagar.
            profile += 0.42 * exp(-Math.pow((x - 0.34) / 0.16, 2.0)) *
                (0.6 + 0.4 * sin(t * 1.9 + 0.7))
            profile += 0.28 * exp(-Math.pow((x - 0.66) / 0.13, 2.0)) *
                (0.55 + 0.45 * sin(t * 2.7 + 2.1))
            profile /= 1.22
            // Variação orgânica: duas senoides por banda, ritmo
            // maior nos agudos, fase e ganho próprios de cada
            // banda — vizinhas nunca desenham igual.
            val phase = bandPhase(i)
            val bandGain = 0.84 + 0.32 *
                ((phase / (2.0 * Math.PI)) % 1.0)
            val organic = (0.70 +
                0.20 * sin(t * (2.0 + 5.5 * x) + phase) +
                0.12 * sin(t * (5.1 + 9.0 * x) + phase * 1.7)) *
                bandGain
            // Batida empurra os graves; brilho de agudo no ataque.
            val bassKick = f * 0.95 * exp(-3.4 * x)
            val sparkle = f * 0.10 * exp(-Math.pow((x - 0.82) / 0.18, 2.0))
            val raw = level * profile * organic + bassKick + sparkle
            // Joelho macio: graves fortes não saturam em fileira
            // de teto igual, diferenças continuam visíveis.
            out[i] = (raw / (raw + 0.55) * 1.55)
                .toFloat().coerceIn(0.02f, 1f)
        }
        return out
    }

    /**
     * Energia estimada de reserva: enquanto não há dado nenhum,
     * o visual pulsa no ritmo da posição em vez de ficar morto.
     */
    fun estimatedEnergy(positionMs: Int): Float {
        val t = positionMs.coerceAtLeast(0) / 1000f
        val beat = abs(sin(t * Math.PI * 2.1)).toFloat()
        val bar = 0.65f + 0.35f *
            sin(t * Math.PI * 0.53 + 1.3).toFloat()
        return (0.22f + 0.72f * beat * bar).coerceIn(0.15f, 1f)
    }

    /** Espectro estimado (sem dado nenhum) a partir da posição. */
    fun estimatedBands(
        positionMs: Int,
        bandCount: Int,
        out: FloatArray = FloatArray(bandCount)
    ): FloatArray {
        val energy = estimatedEnergy(positionMs)
        val before = estimatedEnergy(
            (positionMs - 140).coerceAtLeast(0)
        )
        val flux = ((energy - before) * 2.4f).coerceIn(0f, 1f)
        return synthesizedBands(energy, flux, positionMs, bandCount, out)
    }

    /** Fluxo da batida: subida recente da energia, 0..1. */
    fun energyFlux(previous: Float, current: Float): Float =
        ((current - previous) * 2.4f).coerceIn(0f, 1f)

    /**
     * Repouso bonito (pausado/desligado/sem animação): arco
     * baixo e variado, nada de fileira de pontinhos iguais.
     */
    fun restingBands(
        bandCount: Int,
        out: FloatArray = FloatArray(bandCount)
    ): FloatArray {
        for (i in 0 until min(bandCount, out.size)) {
            val x = if (bandCount <= 1) 0.5
                else i.toDouble() / (bandCount - 1)
            val arc = sin(x * Math.PI)
            out[i] = (0.07 + 0.10 * arc +
                0.025 * sin(bandPhase(i) + x * 5.0))
                .toFloat().coerceIn(0.03f, 0.25f)
        }
        return out
    }

    /**
     * Amplitudes da onda: reamostra e suaviza vizinhos duas
     * vezes (curva macia estilo Lark) com pontas assentadas.
     */
    fun waveAmplitudes(
        bands: FloatArray,
        count: Int,
        out: FloatArray = FloatArray(count)
    ): FloatArray {
        resampleBands(bands, count, out)
        // Núcleo largo [1,2,3,2,1] duas vezes: curva macia
        // mesmo quando uma banda salta de repente.
        repeat(2) {
            val src = out.copyOf()
            for (i in out.indices) {
                var sum = 0f
                var weight = 0f
                for (offset in -2..2) {
                    val w = (3 - abs(offset)).toFloat()
                    val j = (i + offset).coerceIn(0, out.size - 1)
                    sum += src[j] * w
                    weight += w
                }
                out[i] = sum / weight
            }
        }
        for (i in out.indices) {
            val x = if (count <= 1) 0.5f else i.toFloat() / (count - 1)
            val taper = 0.18f + 0.82f * sin(x * Math.PI).toFloat()
            out[i] = (out[i] * taper).coerceIn(0f, 1f)
        }
        return out
    }

    /**
     * Amplitudes ao redor do anel: espelha as bandas para a
     * emenda do círculo ser contínua (graves embaixo, subindo
     * pelos dois lados até os agudos no topo).
     */
    fun ringAmplitudes(
        bands: FloatArray,
        count: Int,
        out: FloatArray = FloatArray(count)
    ): FloatArray {
        if (count <= 0) return out
        val half = FloatArray(count / 2 + 1)
        resampleBands(bands, half.size, half)
        for (i in 0 until min(count, out.size)) {
            val x = i.toFloat() / count
            val tri = if (x < 0.5f) x * 2f else (1f - x) * 2f
            val pos = tri * (half.size - 1)
            val low = pos.toInt().coerceIn(0, half.size - 1)
            val high = min(low + 1, half.size - 1)
            val frac = (pos - low).coerceIn(0f, 1f)
            out[i] = half[low] + (half[high] - half[low]) * frac
        }
        return out
    }

    /** Médias graves/médios/agudos para brilho e anel. */
    fun bandGroup(bands: FloatArray, from: Float, to: Float): Float {
        if (bands.isEmpty()) return 0f
        val start = (from * bands.size).toInt()
            .coerceIn(0, bands.size - 1)
        val end = (to * bands.size).toInt()
            .coerceIn(start + 1, bands.size)
        var sum = 0f
        for (i in start until end) sum += bands[i]
        return (sum / (end - start)).coerceIn(0f, 1f)
    }

    /**
     * O visual só anima com opção ligada, animações ligadas,
     * música tocando e tela visível — bateria e desempenho.
     */
    fun shouldRun(
        optionEnabled: Boolean,
        animationsEnabled: Boolean,
        playing: Boolean,
        visible: Boolean
    ): Boolean =
        optionEnabled && animationsEnabled && playing && visible

    /**
     * A FFT ao vivo é utilizável? Erro repetido = aparelho
     * recusou (sem permissão de microfone alguns recusam);
     * silêncio longo com o envelope dizendo que a música está
     * forte = captura morta, melhor a reserva. Silêncio com
     * envelope fraco é silêncio de verdade: confia na FFT.
     */
    fun fftUsable(
        errorStreak: Int,
        zeroStreak: Int,
        fallbackEnergy: Float
    ): Boolean {
        if (errorStreak >= 8) return false
        if (zeroStreak >= 45 && fallbackEnergy > 0.32f) return false
        return true
    }

    /** RMS de uma forma de onda do Visualizer (bytes sem sinal). */
    fun waveformEnergy(waveform: ByteArray): Float {
        if (waveform.isEmpty()) return 0f
        var sum = 0.0
        for (b in waveform) {
            val sample = ((b.toInt() and 0xFF) - 128) / 128f
            sum += (sample * sample).toDouble()
        }
        val rms = sqrt(sum / waveform.size).toFloat()
        return sqrt((rms / 0.45f).coerceIn(0f, 1f))
    }
}

/**
 * O que faz o visual "sentir" a música: cada banda é comparada
 * com o próprio piso e teto recentes (o movimento fica grande em
 * música alta ou baixa) e as subidas bruscas do grave viram a
 * batida (1 no instante do golpe, caindo em ~0,25s).
 */
class BeatDynamics(bandCount: Int) {
    private val floor = FloatArray(bandCount) { 1f }
    private val ceil = FloatArray(bandCount)
    private var bassAverage = 0f
    private var sinceKickMs = 1000L

    /** Batida atual, 0..1. */
    var kick = 0f
        private set

    /** True só no quadro em que um golpe novo começa. */
    var struck = false
        private set

    fun process(raw: FloatArray, dtMs: Long) {
        val dt = dtMs.coerceIn(1L, 120L)
        val drift = dt / 1500f
        var bass = 0f
        val bassBands = (raw.size / 5).coerceAtLeast(1)
        for (i in 0 until bassBands) bass += raw[i]
        bass /= bassBands

        struck = false
        sinceKickMs += dt
        if (bass > bassAverage * 1.12f + 0.04f && sinceKickMs > 170L) {
            struck = true
            sinceKickMs = 0L
            kick = (0.55f + (bass - bassAverage) * 2f).coerceIn(0f, 1f)
        } else {
            kick *= exp(-dt / 140.0).toFloat()
        }
        bassAverage += (bass - bassAverage) * (dt / 220f).coerceAtMost(1f)

        for (i in 0 until min(raw.size, floor.size)) {
            val v = raw[i].coerceIn(0f, 1f)
            floor[i] = min(v, floor[i] + (v - floor[i]) * drift)
            ceil[i] = max(v, ceil[i] + (v - ceil[i]) * drift)
            val span = max(ceil[i] - floor[i], 0.18f)
            val moved = ((v - floor[i]) / span).coerceIn(0f, 1f)
            // Silêncio continua baixo: o contraste não inventa som.
            raw[i] = (v * 0.30f + moved * 0.70f * min(1f, v * 3f))
                .coerceIn(0f, 1f)
        }
    }
}

/**
 * Formato guardado da análise da batida, num FloatArray só
 * (a API antiga de envelope continua valendo para quem chama):
 *
 * - Legado: só o envelope RMS (valores 0..1, janela de 50ms).
 * - Novo: cabeçalho [MAGIC, versão, bandas, janelaMs, quadros]
 *   + espectro (quadros × bandas, 0..1) + envelope RMS.
 *
 * Cache antigo continua lido (espectro sintetizado dele) e é
 * atualizado na próxima análise; nada quebra em atualização.
 */
object BeatData {

    const val MAGIC = -714.25f
    private const val HEADER = 5

    fun isPacked(data: FloatArray?): Boolean =
        data != null && data.size > HEADER && data[0] == MAGIC

    fun bandCount(data: FloatArray): Int =
        if (isPacked(data)) data[2].toInt().coerceIn(1, 64) else 0

    fun spectrumWindowMs(data: FloatArray): Int =
        if (isPacked(data)) {
            data[3].toInt().coerceIn(20, 1000)
        } else {
            BeatOps.SPECTRUM_WINDOW_MS
        }

    fun frameCount(data: FloatArray): Int =
        if (isPacked(data)) data[4].toInt().coerceAtLeast(0) else 0

    /** Empacota espectro normalizado + envelope RMS. */
    fun pack(
        spectrum: List<FloatArray>,
        envelope: FloatArray,
        windowMs: Int = BeatOps.SPECTRUM_WINDOW_MS
    ): FloatArray {
        val bands = spectrum.firstOrNull()?.size ?: 0
        if (bands == 0 || spectrum.isEmpty()) return envelope
        val out = FloatArray(
            HEADER + spectrum.size * bands + envelope.size
        )
        out[0] = MAGIC
        out[1] = 2f
        out[2] = bands.toFloat()
        out[3] = windowMs.toFloat()
        out[4] = spectrum.size.toFloat()
        var at = HEADER
        for (frame in spectrum) {
            for (band in 0 until bands) {
                out[at++] = frame.getOrElse(band) { 0f }
                    .coerceIn(0f, 1f)
            }
        }
        envelope.copyInto(out, at)
        return out
    }

    /** Envelope RMS dentro do pacote (ou o próprio legado). */
    fun envelopeOf(data: FloatArray): FloatArray {
        if (!isPacked(data)) return data
        val start = HEADER + frameCount(data) * bandCount(data)
        if (start >= data.size) return FloatArray(0)
        return data.copyOfRange(start, data.size)
    }

    /** Energia na posição, pacote novo ou legado. */
    fun energyAtData(data: FloatArray, positionMs: Int): Float {
        if (!isPacked(data)) {
            return BeatOps.energyAt(data, positionMs)
        }
        val start = HEADER + frameCount(data) * bandCount(data)
        if (start >= data.size) return 0f
        val pos = positionMs.coerceAtLeast(0).toFloat() /
            BeatOps.WINDOW_MS
        val last = data.size - 1
        val low = (start + pos.toInt()).coerceIn(start, last)
        val high = min(low + 1, last)
        val frac = (pos - pos.toInt()).coerceIn(0f, 1f)
        return data[low] + (data[high] - data[low]) * frac
    }

    /**
     * Espectro guardado na posição, interpolado entre quadros
     * e reamostrado para [out]. False se não há espectro
     * (cache legado) — quem chama sintetiza do envelope.
     */
    fun spectrumAt(
        data: FloatArray,
        positionMs: Int,
        out: FloatArray
    ): Boolean {
        if (!isPacked(data) || out.isEmpty()) return false
        val bands = bandCount(data)
        val frames = frameCount(data)
        if (bands <= 0 || frames <= 0) return false
        if (HEADER + frames * bands > data.size) return false
        val pos = positionMs.coerceAtLeast(0).toFloat() /
            spectrumWindowMs(data)
        val lowFrame = pos.toInt().coerceIn(0, frames - 1)
        val highFrame = min(lowFrame + 1, frames - 1)
        val frac = (pos - lowFrame).coerceIn(0f, 1f)
        val frame = FloatArray(bands) { band ->
            val a = data[HEADER + lowFrame * bands + band]
            val b = data[HEADER + highFrame * bands + band]
            (a + (b - a) * frac).coerceIn(0f, 1f)
        }
        BeatOps.resampleBands(frame, out.size, out)
        return true
    }
}

/** Fonte de espectro/energia para o visual da batida. */
interface BeatSource {
    /** Energia atual 0..1, ou null se ainda não há dados. */
    fun energy(): Float?

    /**
     * Preenche [out] com o espectro atual 0..1 (graves →
     * agudos). False = sem espectro; a view sintetiza da
     * energia ou do pulso estimado.
     */
    fun bands(out: FloatArray): Boolean = false

    fun release() {}
}

/**
 * Reserva pelo arquivo: espectro real guardado na posição da
 * reprodução; cache antigo/sem espectro sintetiza do envelope;
 * sem análise nenhuma, pulso orgânico pela posição.
 */
class EnvelopeBeatSource(
    @Volatile var envelope: FloatArray?,
    private val positionMs: () -> Int
) : BeatSource {

    override fun energy(): Float {
        val data = envelope
        if (data == null || data.isEmpty()) {
            return BeatOps.estimatedEnergy(positionMs())
        }
        return BeatData.energyAtData(data, positionMs())
    }

    override fun bands(out: FloatArray): Boolean {
        val pos = positionMs()
        val data = envelope
        if (data == null || data.isEmpty()) {
            BeatOps.estimatedBands(pos, out.size, out)
            return true
        }
        val energy = BeatData.energyAtData(data, pos)
        val before = BeatData.energyAtData(
            data, (pos - 150).coerceAtLeast(0)
        )
        val flux = BeatOps.energyFlux(before, energy)
        if (BeatData.spectrumAt(data, pos, out)) {
            // O quadro de espectro é de 100ms; o fluxo do RMS
            // (50ms) devolve o soco do bumbo aos graves.
            if (flux > 0.03f) {
                for (i in out.indices) {
                    val x = if (out.size <= 1) 0.0
                        else i.toDouble() / (out.size - 1)
                    out[i] = (out[i] +
                        flux * 0.38f * exp(-3.2 * x).toFloat())
                        .coerceIn(0f, 1f)
                }
            }
            return true
        }
        BeatOps.synthesizedBands(energy, flux, pos, out.size, out)
        return true
    }
}

/**
 * FFT ao vivo pelo Visualizer do Android na sessão do próprio
 * player. Sem declarar nem pedir RECORD_AUDIO: se o aparelho
 * exigir a permissão, a criação/captura falha, registramos no
 * Último log uma vez e quem chama usa a reserva do arquivo.
 * Nunca grava áudio nem acessa microfone.
 */
class VisualizerBeatSource(sessionId: Int) : BeatSource {

    private var visualizer: Visualizer? = null
    private var fftBuffer: ByteArray? = null
    private var waveBuffer: ByteArray? = null

    @Volatile
    var failed: Boolean = false
        private set

    /** Erros seguidos de captura (aparelho recusando). */
    @Volatile
    var errorStreak: Int = 0
        private set

    /** Quadros seguidos de FFT zerada (captura morta?). */
    @Volatile
    var zeroStreak: Int = 0
        private set

    private var lastBands: FloatArray? = null
    private var lastBandsMs: Long = 0L
    private var lastEnergy: Float? = null
    private var lastEnergyMs: Long = 0L
    private var peak = 0.55f
    private var lastPeakMs: Long = 0L

    init {
        if (sessionId <= 0) {
            failed = true
        } else {
            try {
                val viz = Visualizer(sessionId)
                // Maior captura = FFT com resolução de grave.
                val size = Visualizer.getCaptureSizeRange()[1]
                viz.captureSize = size
                try {
                    viz.scalingMode =
                        Visualizer.SCALING_MODE_NORMALIZED
                } catch (ignored: Throwable) { }
                viz.enabled = true
                visualizer = viz
                fftBuffer = ByteArray(size)
                waveBuffer = ByteArray(size)
            } catch (t: Throwable) {
                failed = true
                logUnavailable(t)
                try { visualizer?.release() } catch (ignored: Throwable) { }
                visualizer = null
            }
        }
    }

    private fun logUnavailable(t: Throwable) {
        try {
            DownloadLog.log(
                "Visual da batida: FFT ao vivo indisponível " +
                    "neste aparelho (${t.javaClass.simpleName}); " +
                    "usando o espectro medido do áudio."
            )
        } catch (ignored: Throwable) { }
    }

    override fun bands(out: FloatArray): Boolean {
        val viz = visualizer ?: return false
        val buf = fftBuffer ?: return false
        val now = System.currentTimeMillis()
        val cached = lastBands
        if (cached != null && now - lastBandsMs < 30L) {
            BeatOps.resampleBands(cached, out.size, out)
            return !failed
        }
        return try {
            val status = viz.getFft(buf)
            if (status != Visualizer.SUCCESS) {
                errorStreak++
                if (errorStreak >= 8) {
                    failed = true
                    release()
                }
                return false
            }
            errorStreak = 0
            val raw = BeatOps.fftBands(
                buf, BeatOps.CANONICAL_BANDS, sampleRateOf(viz)
            )
            val rawMax = raw.maxOrNull() ?: 0f
            if (rawMax < 0.015f) zeroStreak++ else zeroStreak = 0
            // Ganho adaptativo lento: música naturalmente baixa
            // ainda desenha; o piso evita inflar silêncio.
            val dt = (now - lastPeakMs).coerceIn(0L, 1000L)
            lastPeakMs = now
            peak = max(rawMax, peak * exp(-dt / 6000.0).toFloat())
                .coerceIn(0.45f, 1f)
            val gain = 1f / peak
            val scaled = FloatArray(raw.size) { i ->
                (raw[i] * gain).coerceIn(0f, 1f)
            }
            lastBands = scaled
            lastBandsMs = now
            BeatOps.resampleBands(scaled, out.size, out)
            true
        } catch (t: Throwable) {
            errorStreak++
            if (errorStreak >= 8) {
                failed = true
                release()
            }
            false
        }
    }

    private fun sampleRateOf(viz: Visualizer): Int = try {
        // getSamplingRate devolve em mili-Hz.
        (viz.samplingRate / 1000).coerceIn(8000, 192000)
    } catch (ignored: Throwable) {
        44100
    }

    override fun energy(): Float? {
        val viz = visualizer ?: return null
        val buf = waveBuffer ?: return null
        val now = System.currentTimeMillis()
        if (now - lastEnergyMs < 33L) return lastEnergy
        lastEnergyMs = now
        return try {
            val status = viz.getWaveForm(buf)
            if (status == Visualizer.SUCCESS) {
                lastEnergy = BeatOps.waveformEnergy(buf)
                lastEnergy
            } else {
                lastEnergy
            }
        } catch (t: Throwable) {
            failed = true
            release()
            null
        }
    }

    override fun release() {
        try { visualizer?.enabled = false } catch (ignored: Throwable) { }
        try { visualizer?.release() } catch (ignored: Throwable) { }
        visualizer = null
        fftBuffer = null
        waveBuffer = null
        lastBands = null
    }
}

/**
 * Fonte ao vivo com reserva: tenta a FFT da sessão atual do
 * player (a sessão muda a cada faixa — acompanha sozinha) e
 * cai para o espectro/envelope do arquivo se o aparelho
 * recusar, der erro repetido ou devolver silêncio com a
 * música forte. Sessão nova tenta de novo.
 */
class LiveBeatSource(
    private val sessionProvider: () -> Int?,
    val fallback: EnvelopeBeatSource
) : BeatSource {

    private var visualizer: VisualizerBeatSource? = null
    private var visualizerSession: Int = -1
    private val badSessions = mutableSetOf<Int>()
    private var loggedDeadCapture = false
    private var scratch = FloatArray(BeatOps.CANONICAL_BANDS)

    override fun bands(out: FloatArray): Boolean {
        val session = try {
            sessionProvider()
        } catch (ignored: Throwable) {
            null
        }
        if (session != null && session > 0 &&
            session !in badSessions
        ) {
            if (visualizer == null || visualizerSession != session) {
                visualizer?.release()
                visualizerSession = session
                visualizer = VisualizerBeatSource(session)
                if (visualizer?.failed == true) {
                    badSessions.add(session)
                    visualizer = null
                }
            }
            val viz = visualizer
            if (viz != null) {
                if (scratch.size != out.size) {
                    scratch = FloatArray(out.size)
                }
                if (viz.bands(scratch)) {
                    if (BeatOps.fftUsable(
                            viz.errorStreak, viz.zeroStreak,
                            fallback.energy() ?: 0f
                        )
                    ) {
                        scratch.copyInto(out)
                        return true
                    }
                    // Captura morta neste aparelho/sessão.
                    badSessions.add(session)
                    viz.release()
                    visualizer = null
                    if (!loggedDeadCapture) {
                        loggedDeadCapture = true
                        try {
                            DownloadLog.log(
                                "Visual da batida: a FFT ao vivo " +
                                    "veio zerada com a música " +
                                    "tocando; usando o espectro " +
                                    "medido do arquivo."
                            )
                        } catch (ignored: Throwable) { }
                    }
                } else if (viz.failed) {
                    badSessions.add(session)
                    visualizer = null
                }
            }
        }
        return fallback.bands(out)
    }

    override fun energy(): Float? = fallback.energy()

    override fun release() {
        visualizer?.release()
        visualizer = null
        visualizerSession = -1
    }
}

/**
 * Fonte das prévias animadas de estilo: pulso orgânico próprio,
 * com fase deslocada por cartão para não dançarem em coro.
 */
class PreviewBeatSource(
    private val phaseMs: Int = 0
) : BeatSource {
    private val startedAt = System.currentTimeMillis()

    override fun energy(): Float = BeatOps.estimatedEnergy(
        (System.currentTimeMillis() - startedAt).toInt() + phaseMs
    )

    override fun bands(out: FloatArray): Boolean {
        val pos = (System.currentTimeMillis() - startedAt)
            .toInt() + phaseMs
        BeatOps.estimatedBands(pos, out.size, out)
        return true
    }
}

/**
 * Análise da batida por música, decodificada uma vez em
 * segundo plano e guardada em disco: envelope RMS (janelas de
 * 50ms) + espectro real (20 bandas log, quadros de 100ms;
 * uma música de 4 minutos ≈ 55 KB). Cache antigo só com
 * envelope continua valendo na hora e é atualizado para o
 * formato com espectro na próxima análise.
 */
object BeatEnvelopeStore {

    private val executor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "sol-beat-envelope").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlight = mutableSetOf<String>()
    // Quem pediu durante a decodificação também recebe (o
    // segundo pedido descartado era os pontinhos parados).
    private val waiters =
        HashMap<String, MutableList<(FloatArray?) -> Unit>>()
    private val memoryCache = HashMap<String, FloatArray>()
    private val loggedFailures = mutableSetOf<String>()

    private fun dir(context: Context): File =
        File(context.applicationContext.filesDir, "beat")

    private fun keyForSong(song: Song): String =
        "s2_${song.id}_${song.sizeBytes}_${song.dateModified}"

    private fun keyForStream(videoId: String): String =
        "v_" + videoId.filter {
            it.isLetterOrDigit() || it == '-' || it == '_'
        }

    /** Análise já pronta (memória/disco), sem decodificar. */
    fun cached(context: Context, song: Song): FloatArray? =
        cachedByKey(context, keyForSong(song))

    private fun cachedByKey(
        context: Context,
        key: String
    ): FloatArray? {
        synchronized(memoryCache) {
            memoryCache[key]?.let { return it }
        }
        val file = File(dir(context), "$key.bin")
        val data = try {
            if (!file.isFile || file.length() == 0L) {
                null
            } else {
                decodeStored(file.readBytes())
            }
        } catch (ignored: Throwable) {
            null
        }
        if (data != null) {
            synchronized(memoryCache) {
                if (memoryCache.size > 8) memoryCache.clear()
                memoryCache[key] = data
            }
        }
        return data
    }

    /**
     * Bytes guardados → FloatArray (pacote novo ou legado).
     * Novo: "SPC2" + bandas(1) + janelaMs(2) + quadros(4) +
     * espectro + envelope, 1 byte por valor. Legado: só
     * envelope, 1 byte por janela.
     */
    private fun decodeStored(bytes: ByteArray): FloatArray? {
        if (bytes.size > 11 &&
            bytes[0] == 'S'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'C'.code.toByte() &&
            bytes[3] == '2'.code.toByte()
        ) {
            val bands = bytes[4].toInt() and 0xFF
            val windowMs = ((bytes[5].toInt() and 0xFF) shl 8) or
                (bytes[6].toInt() and 0xFF)
            val frames = ((bytes[7].toInt() and 0xFF) shl 24) or
                ((bytes[8].toInt() and 0xFF) shl 16) or
                ((bytes[9].toInt() and 0xFF) shl 8) or
                (bytes[10].toInt() and 0xFF)
            val spectrumBytes = frames * bands
            if (bands in 1..64 && frames > 0 &&
                11 + spectrumBytes <= bytes.size
            ) {
                val spectrum = List(frames) { frame ->
                    FloatArray(bands) { band ->
                        (bytes[11 + frame * bands + band].toInt()
                            and 0xFF) / 255f
                    }
                }
                val envelope = FloatArray(
                    bytes.size - 11 - spectrumBytes
                ) { i ->
                    (bytes[11 + spectrumBytes + i].toInt()
                        and 0xFF) / 255f
                }
                return BeatData.pack(spectrum, envelope, windowMs)
            }
            // Cabeçalho inválido: trata como envelope legado
            // em vez de perder a análise guardada.
        }
        return FloatArray(bytes.size) { i ->
            (bytes[i].toInt() and 0xFF) / 255f
        }
    }

    private fun encodeStored(data: FloatArray): ByteArray {
        if (!BeatData.isPacked(data)) {
            return ByteArray(data.size) { i ->
                (data[i].coerceIn(0f, 1f) * 255f).toInt().toByte()
            }
        }
        val bands = BeatData.bandCount(data)
        val frames = BeatData.frameCount(data)
        val windowMs = BeatData.spectrumWindowMs(data)
        val envelope = BeatData.envelopeOf(data)
        val bytes = ByteArray(11 + frames * bands + envelope.size)
        bytes[0] = 'S'.code.toByte()
        bytes[1] = 'P'.code.toByte()
        bytes[2] = 'C'.code.toByte()
        bytes[3] = '2'.code.toByte()
        bytes[4] = bands.toByte()
        bytes[5] = (windowMs shr 8).toByte()
        bytes[6] = windowMs.toByte()
        bytes[7] = (frames shr 24).toByte()
        bytes[8] = (frames shr 16).toByte()
        bytes[9] = (frames shr 8).toByte()
        bytes[10] = frames.toByte()
        var at = 11
        val spectrumStart = 5
        for (i in 0 until frames * bands) {
            bytes[at++] = (data[spectrumStart + i]
                .coerceIn(0f, 1f) * 255f).toInt().toByte()
        }
        for (value in envelope) {
            bytes[at++] = (value.coerceIn(0f, 1f) * 255f)
                .toInt().toByte()
        }
        return bytes
    }

    /**
     * Análise da música baixada: cache imediato ou
     * decodificação em segundo plano; [onReady] na thread
     * principal. Cache legado (só envelope) é entregue na
     * hora E atualizado com espectro em seguida — [onReady]
     * pode ser chamado duas vezes, a segunda melhor.
     */
    fun envelopeAsync(
        context: Context,
        song: Song,
        onReady: (FloatArray?) -> Unit
    ) {
        init(context)
        val key = keyForSong(song)
        val ready = cachedByKey(context, key)
        if (ready != null && BeatData.isPacked(ready)) {
            onReady(ready)
            return
        }
        if (ready != null) onReady(ready)
        val appCtx = context.applicationContext
        startDecode(key, onReady) { extractor ->
            extractor.setDataSource(appCtx, Uri.parse(song.uri), null)
        }
    }

    /**
     * Análise do streaming: decodifica o áudio do stream em
     * segundo plano (só quando a FFT ao vivo não está
     * disponível e a opção está ligada). Falha = null.
     */
    fun streamEnvelopeAsync(
        context: Context,
        videoId: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        onReady: (FloatArray?) -> Unit
    ) {
        init(context)
        val key = keyForStream(videoId)
        val ready = cachedByKey(context, key)
        if (ready != null && BeatData.isPacked(ready)) {
            onReady(ready)
            return
        }
        if (ready != null) onReady(ready)
        startDecode(key, onReady) { extractor ->
            extractor.setDataSource(url, headers)
        }
    }

    private fun startDecode(
        key: String,
        onReady: (FloatArray?) -> Unit,
        configure: (MediaExtractor) -> Unit
    ) {
        synchronized(inFlight) {
            if (!inFlight.add(key)) {
                waiters.getOrPut(key) { mutableListOf() }
                    .add(onReady)
                return
            }
        }
        executor.execute {
            // Trechos já medidos saem antes da música inteira.
            val partial = { piece: FloatArray ->
                val waiting = synchronized(inFlight) {
                    waiters[key]?.toList() ?: emptyList()
                }
                mainHandler.post {
                    onReady(piece)
                    waiting.forEach { it(piece) }
                }
                Unit
            }
            val data = try {
                decode(configure, partial)
            } catch (t: Throwable) {
                logFailureOnce(key, t)
                null
            }
            if (data != null) {
                synchronized(memoryCache) {
                    if (memoryCache.size > 8) memoryCache.clear()
                    memoryCache[key] = data
                }
                persist(key, data)
            }
            val pending = synchronized(inFlight) {
                inFlight.remove(key)
                waiters.remove(key) ?: emptyList()
            }
            // Falha na atualização não apaga o cache legado que
            // já foi entregue: devolve ele de novo, não null.
            val deliver = data ?: synchronized(memoryCache) {
                memoryCache[key]
            }
            mainHandler.post {
                onReady(deliver)
                pending.forEach { it(deliver) }
            }
        }
    }

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun persist(key: String, data: FloatArray) {
        val ctx = appContext ?: return
        try {
            val dir = dir(ctx)
            if (!dir.exists()) dir.mkdirs()
            File(dir, "$key.bin").writeBytes(encodeStored(data))
        } catch (ignored: Throwable) { }
    }

    private fun logFailureOnce(key: String, t: Throwable) {
        synchronized(loggedFailures) {
            if (!loggedFailures.add(key)) return
        }
        try {
            DownloadLog.log(
                "Visual da batida: não consegui medir o " +
                    "espectro desta música " +
                    "(${t.javaClass.simpleName}); o player " +
                    "segue normal."
            )
        } catch (ignored: Throwable) { }
    }

    /**
     * Decodifica medindo RMS por 50ms e espectro real por
     * 100ms (FFT da janela mono). Qualquer falha = null e o
     * visual usa o pulso estimado — nunca trava a música.
     */
    private fun decode(
        configure: (MediaExtractor) -> Unit,
        onPartial: (FloatArray) -> Unit
    ): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            configure(extractor)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: return null
            val sampleRate = try {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } catch (ignored: Exception) { 44100 }
                .coerceIn(8000, 192000)
            val channels = try {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } catch (ignored: Exception) { 2 }.coerceIn(1, 8)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val windowSamples = (sampleRate * channels *
                BeatOps.WINDOW_MS / 1000).coerceAtLeast(1)
            val spectrumSamples = (sampleRate *
                BeatOps.DECODE_WINDOW_MS / 1000)
                .coerceAtLeast(256)
            val windowRms = ArrayList<Float>()
            var windowSumSq = 0.0
            var windowCount = 0L
            val spectrumRaw = ArrayList<FloatArray>()
            val mono = FloatArray(spectrumSamples)
            var monoCount = 0
            var channelSum = 0f
            var channelCount = 0

            fun flushSpectrum(count: Int) {
                if (count < spectrumSamples / 4) return
                spectrumRaw.add(
                    SpectrumMath.bandsFromPcm(
                        mono.copyOf(count), sampleRate
                    )
                )
            }

            val durationUs = try {
                format.getLong(MediaFormat.KEY_DURATION)
            } catch (ignored: Exception) { 0L }
            var nextPartial = 4_000
            // Completa com silêncio o que falta, para a barra não esticar o trecho.
            fun partialPack(): FloatArray {
                val totalWindows =
                    (durationUs / 1000 / BeatOps.WINDOW_MS).toInt()
                val totalFrames =
                    (durationUs / 1000 / BeatOps.DECODE_WINDOW_MS).toInt()
                val envelope = BeatOps.normalizeEnvelope(windowRms)
                    .copyOf(max(totalWindows, windowRms.size))
                val spectrum = ArrayList(
                    SpectrumMath.normalizeSpectrum(spectrumRaw)
                )
                val bands = spectrum.firstOrNull()?.size ?: 0
                while (spectrum.size < totalFrames) {
                    spectrum.add(FloatArray(bands))
                }
                return BeatData.pack(
                    spectrum, envelope, BeatOps.DECODE_WINDOW_MS
                )
            }

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val deadline = System.currentTimeMillis() + 180_000L
            while (!outputDone &&
                System.currentTimeMillis() < deadline
            ) {
                // Enche todas as entradas livres: uma por volta
                // deixava o decodificador parado esperando.
                while (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(0)
                    if (inIndex < 0) break
                    val buffer = codec.getInputBuffer(inIndex)
                    val size = if (buffer != null) {
                        extractor.readSampleData(buffer, 0)
                    } else {
                        -1
                    }
                    if (size < 0) {
                        codec.queueInputBuffer(
                            inIndex, 0, 0, 0,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(
                            inIndex, 0, size,
                            extractor.sampleTime, 0
                        )
                        extractor.advance()
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                if (outIndex >= 0) {
                    val buffer = codec.getOutputBuffer(outIndex)
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val shorts = buffer
                            .order(ByteOrder.nativeOrder())
                            .asShortBuffer()
                        while (shorts.hasRemaining()) {
                            val sample = shorts.get() / 32768f
                            windowSumSq +=
                                (sample * sample).toDouble()
                            windowCount++
                            if (windowCount >= windowSamples) {
                                windowRms.add(
                                    sqrt(windowSumSq / windowCount)
                                        .toFloat()
                                )
                                windowSumSq = 0.0
                                windowCount = 0
                            }
                            // Mono para o espectro: média dos
                            // canais de cada quadro.
                            channelSum += sample
                            channelCount++
                            if (channelCount >= channels) {
                                mono[monoCount++] =
                                    channelSum / channels
                                channelSum = 0f
                                channelCount = 0
                                if (monoCount >= spectrumSamples) {
                                    flushSpectrum(monoCount)
                                    monoCount = 0
                                }
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (durationUs > 0 && spectrumRaw.isNotEmpty() &&
                        windowRms.size * BeatOps.WINDOW_MS >= nextPartial &&
                        info.presentationTimeUs < durationUs - 3_000_000
                    ) {
                        onPartial(partialPack())
                        nextPartial = if (nextPartial < 20_000) 30_000
                            else nextPartial + 60_000
                    }
                    if (info.flags and
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    ) {
                        outputDone = true
                    }
                }
            }
            if (windowCount > 0) {
                windowRms.add(
                    sqrt(windowSumSq / windowCount).toFloat()
                )
            }
            flushSpectrum(monoCount)
            if (windowRms.isEmpty()) return null
            val envelope = BeatOps.normalizeEnvelope(windowRms)
            if (spectrumRaw.isEmpty()) return envelope
            val spectrum = SpectrumMath.normalizeSpectrum(spectrumRaw)
            return BeatData.pack(
                spectrum, envelope, BeatOps.DECODE_WINDOW_MS
            )
        } finally {
            try { codec?.stop() } catch (ignored: Exception) { }
            try { codec?.release() } catch (ignored: Exception) { }
            try { extractor.release() } catch (ignored: Exception) { }
        }
    }
}

/**
 * O visual da batida: espectro banda a banda desenhado em
 * cinco estilos. Desenha só a si mesmo, ~30fps, e só com
 * opção + animações ligadas, tocando e visível; pausado
 * decai para um repouso baixo e para de desenhar (uma
 * verificação leve a cada ~0,5s percebe o play de volta,
 * sem redesenhar nada). Compacto (mini player/fila, poucas
 * barras) vira equalizador branco vivo estilo Lark.
 */
class BeatBarsView(
    context: Context,
    private val barCount: Int = 28
) : View(context) {

    var source: BeatSource? = null
    var playingProvider: () -> Boolean = { false }
    var accent: Int = SolTheme.accent
    var accentSoft: Int = SolTheme.accentSoft

    /** 0 = deriva do accent (paleta da capa/Cor musical). */
    var accentDeep: Int = 0

    /** Estilo atual; sem prévia, segue a aparência salva. */
    var style: String = Appearance.BEAT_BARS

    /** Prévia de estilo: estilo fixo + fonte própria animada. */
    var previewStyle: String? = null
    /** Estilo imposto (fundo do equalizador). */
    var fixedStyle: String? = null
    var previewPhaseMs: Int = 0

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private val bands = BeatOps.restingBands(BeatOps.CANONICAL_BANDS)
    private val target = FloatArray(BeatOps.CANONICAL_BANDS)
    private val peaks = BeatOps.restingBands(BeatOps.CANONICAL_BANDS)
    private val restFloor = BeatOps.restingBands(
        BeatOps.CANONICAL_BANDS
    ).also { floor ->
        for (i in floor.indices) floor[i] *= 0.6f
    }
    private val scratch = FloatArray(72)
    private val scratchPeaks = FloatArray(72)

    private val dynamics = BeatDynamics(BeatOps.CANONICAL_BANDS)
    private var wavePhase = 0f
    private val waveRings = FloatArray(4) { -1f }
    private var ringNext = 0

    /** Avisa o golpe da batida (a capa pulsa junto). */
    var onPulse: ((Float) -> Unit)? = null

    /** Modo halo: desenha o brilho em volta desta capa. */
    var haloTarget: View? = null

    private var wantRunning = false
    private var scheduled = false
    private var lastFrameMs = 0L
    private var playClockMs = 0L
    private var lastEnergy = 0f
    private var restSettled = true
    private var staticPreviewSet = false

    private var gradientCache: LinearGradient? = null
    private var gradientKey: Long = 0L

    private val density: Float
        get() = resources.displayMetrics.density

    private val compact: Boolean get() = barCount <= 6
    private val previewMode: Boolean get() = previewStyle != null

    private val frameRunnable = Runnable {
        scheduled = false
        frame()
    }

    /** Liga/desliga o laço (chamar em resume/pause). */
    fun setRunning(run: Boolean) {
        if (run == wantRunning) {
            if (run) schedule(0)
            return
        }
        wantRunning = run
        if (run) {
            lastFrameMs = System.currentTimeMillis()
            schedule(0)
        } else {
            removeCallbacks(frameRunnable)
            scheduled = false
            settleToRest()
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (wantRunning) schedule(0)
    }

    override fun onDetachedFromWindow() {
        // Desliga de verdade: nada de laço religando sozinho
        // ao reanexar nem invalidando janela morta.
        wantRunning = false
        removeCallbacks(frameRunnable)
        scheduled = false
        super.onDetachedFromWindow()
    }

    private fun schedule(delayMs: Long) {
        if (!wantRunning || scheduled) return
        scheduled = true
        postDelayed(frameRunnable, delayMs)
    }

    private fun settleToRest() {
        BeatOps.restingBands(bands.size, bands)
        bands.copyInto(peaks)
        restSettled = true
    }

    private fun frame() {
        if (!wantRunning) return
        val now = System.currentTimeMillis()
        val dt = (now - lastFrameMs).coerceIn(1L, 120L)
        lastFrameMs = now
        if (!previewMode) style = SolTheme.appearance.beatStyle
        val animations = Anim.enabled(context)
        val option = previewMode || fixedStyle != null ||
            SolTheme.appearance.beatVisualizer
        val playing = previewMode || playingProvider()
        val visible = isShown

        if (option && animations && playing && visible) {
            staticPreviewSet = false
            tick(dt)
            onPulse?.invoke(dynamics.kick)
            invalidate()
            // Prévias pequenas não precisam de 60 quadros (bateria).
            schedule(if (previewMode) 33 else 16)
            return
        }
        if (!animations && previewMode) {
            // Sem animações, a prévia é um quadro bonito parado.
            if (!staticPreviewSet) {
                staticPreviewSet = true
                BeatOps.synthesizedBands(
                    0.8f, 0.55f, 2600 + previewPhaseMs,
                    bands.size, bands
                )
                bands.copyInto(peaks)
                invalidate()
            }
            schedule(600)
            return
        }
        if (option && visible && !restSettled) {
            // Pausou: decai macio até o repouso e para.
            BeatOps.restingBands(target.size, target)
            BeatOps.smoothBands(bands, target, dt, bands)
            BeatOps.updatePeaks(peaks, bands, dt)
            restSettled = bands.indices.all { i ->
                abs(bands[i] - target[i]) < 0.012f
            }
            onPulse?.invoke(0f)
            invalidate()
            schedule(if (restSettled) 450 else 33)
            return
        }
        // Parado: só percebe play/opção de volta, sem desenhar.
        schedule(450)
    }

    private fun tick(dt: Long) {
        playClockMs += dt
        val src = source
        val gotBands = src?.bands(target) == true
        if (!gotBands) {
            val energy = src?.energy()
            if (energy != null) {
                val flux = BeatOps.energyFlux(lastEnergy, energy)
                lastEnergy = energy
                BeatOps.synthesizedBands(
                    energy, flux, playClockMs.toInt(),
                    target.size, target
                )
            } else {
                BeatOps.estimatedBands(
                    playClockMs.toInt(), target.size, target
                )
            }
        } else {
            lastEnergy = BeatOps.bandGroup(target, 0f, 0.4f)
        }
        dynamics.process(target, dt)
        wavePhase += dt / 1000f * (1.6f + 5f * dynamics.kick)
        for (i in waveRings.indices) {
            if (waveRings[i] >= 0f) {
                waveRings[i] += dt / 700f
                if (waveRings[i] > 1f) waveRings[i] = -1f
            }
        }
        if (dynamics.struck) {
            waveRings[ringNext] = 0f
            ringNext = (ringNext + 1) % waveRings.size
        }
        // Piso orgânico: trecho silencioso repousa num arco
        // baixo e variado, nunca numa fileira igual de
        // pontinhos (o defeito do vídeo).
        for (i in target.indices) {
            val floor = restFloor[i] *
                (0.75f + 0.25f * sin(
                    playClockMs / 900.0 + BeatOps.bandPhase(i)
                ).toFloat())
            if (target[i] < floor) target[i] = floor
        }
        BeatOps.smoothBands(bands, target, dt, bands)
        BeatOps.updatePeaks(peaks, bands, dt)
        restSettled = false
    }

    // ---------------------------------------------------------- desenho

    private fun deepColor(): Int =
        if (accentDeep != 0) accentDeep
        else ColorMath.darken(accent, 0.42f)

    private fun brightColor(): Int =
        ColorMath.lighten(accentSoft, 0.45f)

    private fun bandColor(x: Float, value: Float): Int {
        val across = ColorMath.blend(accent, accentSoft, x)
        return ColorMath.blend(across, brightColor(), value * 0.35f)
    }

    private fun verticalGradient(h: Float): LinearGradient {
        val key = (h.toInt().toLong() shl 32) or
            (accent.toLong() and 0xFFFFFFFFL) or
            (accentSoft.toLong() shl 7)
        val cached = gradientCache
        if (cached != null && key == gradientKey) return cached
        val gradient = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(brightColor(), accent, deepColor()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        gradientCache = gradient
        gradientKey = key
        return gradient
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val effective = fixedStyle ?: previewStyle ?: SolTheme.appearance.beatStyle
        if (haloTarget != null) {
            drawGlow(canvas, w, h)
            paint.shader = null
            return
        }
        if (compact) {
            // Miniaturas (capa, mini player, fila) no estilo escolhido.
            if (!MiniBeat.enabled(context)) drawCompactBars(canvas, w, h)
            else when (effective) {
                Appearance.BEAT_WAVE -> drawWave(canvas, w, h)
                Appearance.BEAT_DOTS -> drawDots(canvas, w, h)
                Appearance.BEAT_RING -> drawRing(canvas, w, h)
                Appearance.BEAT_GLOW -> drawMiniGlow(canvas, w, h)
                else -> drawCompactBars(canvas, w, h)
            }
            paint.shader = null
            paint.alpha = 255
            return
        }
        when (effective) {
            Appearance.BEAT_WAVE -> drawWave(canvas, w, h)
            Appearance.BEAT_DOTS -> drawDots(canvas, w, h)
            Appearance.BEAT_RING -> drawRing(canvas, w, h)
            // Fora do player não há capa para contornar: Barras.
            Appearance.BEAT_GLOW ->
                if (previewMode) drawGlow(canvas, w, h)
                else drawBars(canvas, w, h)
            else -> drawBars(canvas, w, h)
        }
        paint.shader = null
        paint.alpha = 255
    }

    /** Brilho pequeno: um ponto de luz que cresce com o grave. */
    private fun drawMiniGlow(canvas: Canvas, w: Float, h: Float) {
        val level = max(BeatOps.bandGroup(bands, 0f, 0.22f), dynamics.kick)
        val radius = min(w, h) / 2f
        val glow = radius * (0.55f + 0.45f * level)
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            w / 2f, h / 2f, glow.coerceAtLeast(1f),
            intArrayOf(
                0xFFFFFFFF.toInt(), tone(0.5f),
                SolTheme.withAlpha(tone(0.5f), 0)
            ),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        paint.alpha = 255
        canvas.drawCircle(w / 2f, h / 2f, glow, paint)
    }

    /** Mini player/fila: equalizador branco vivo, centrado. */
    private fun drawCompactBars(canvas: Canvas, w: Float, h: Float) {
        val count = barCount.coerceIn(3, 6)
        val values = BeatOps.resampleBands(bands, count, scratch)
        val slot = w / count
        val barW = max(2.5f * density, slot * 0.52f)
        val radius = barW / 2f
        val mid = h / 2f
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                0xFFFFFFFF.toInt(),
                ColorMath.lighten(accentSoft, 0.35f),
                accent
            ),
            null, Shader.TileMode.CLAMP
        )
        for (i in 0 until count) {
            val barH = max(barW, (0.16f + 0.84f * values[i]) * h)
            val left = slot * i + (slot - barW) / 2f
            paint.alpha = (190 + 65 * values[i]).toInt()
                .coerceIn(0, 255)
            rect.set(left, mid - barH / 2f, left + barW, mid + barH / 2f)
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
        paint.shader = null
        paint.alpha = 255
    }

    /** Cores do tema ao longo da largura (ou tons de uma cor só). */
    private fun spread(w: Float): LinearGradient = LinearGradient(
        0f, 0f, w, 0f, NeoUi.gradientColors(accent), null,
        Shader.TileMode.CLAMP
    )

    private fun tone(x: Float): Int {
        val colors = NeoUi.gradientColors(accent)
        val pos = x.coerceIn(0f, 1f) * (colors.size - 1)
        val low = pos.toInt().coerceIn(0, colors.size - 2)
        return ColorMath.blend(colors[low], colors[low + 1], pos - low)
    }

    /**
     * Barras: cápsulas finas que crescem do meio para cima e para
     * baixo, grave no centro, com halo nos golpes.
     */
    private fun drawBars(canvas: Canvas, w: Float, h: Float) {
        val half = (w / (14f * density)).toInt().coerceIn(12, 24)
        val values = BeatOps.resampleBands(bands, half, scratch)
        val slot = w / (half * 2)
        val barW = slot * 0.56f
        val mid = h / 2f
        paint.style = Paint.Style.FILL
        paint.shader = spread(w)
        for (side in 0..1) {
            for (i in 0 until half) {
                val v = values[i]
                val left = if (side == 0) {
                    w / 2f - slot * (i + 1)
                } else {
                    w / 2f + slot * i
                } + (slot - barW) / 2f
                val reach = max(barW / 2f, v * h * 0.46f)
                // Halo largo e fraco atrás da cápsula.
                paint.alpha = (60 * v).toInt().coerceIn(0, 255)
                rect.set(
                    left - barW * 0.45f, mid - reach * 1.12f,
                    left + barW * 1.45f, mid + reach * 1.12f
                )
                canvas.drawRoundRect(rect, barW, barW, paint)
                paint.alpha = (150 + 105 * v).toInt().coerceIn(0, 255)
                rect.set(left, mid - reach, left + barW, mid + reach)
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
            }
        }
        paint.shader = null
        paint.alpha = 255
    }

    /**
     * Onda: três fitas de luz que correm; cada uma segue uma
     * faixa do som (grave, voz, agudo) e acelera na batida.
     */
    private fun drawWave(canvas: Canvas, w: Float, h: Float) {
        val mid = h / 2f
        val levels = floatArrayOf(
            BeatOps.bandGroup(bands, 0f, 0.22f),
            BeatOps.bandGroup(bands, 0.25f, 0.6f),
            BeatOps.bandGroup(bands, 0.6f, 1f)
        )
        val waves = floatArrayOf(1.3f, 2.2f, 3.4f)
        val speed = floatArrayOf(1f, -1.45f, 2.1f)
        val colorAt = floatArrayOf(0.1f, 0.5f, 0.95f)
        val steps = 60
        for (layer in 2 downTo 0) {
            val amp = h * (0.05f + 0.43f * levels[layer])
            fun y(i: Int, sign: Float): Float {
                val x = i.toFloat() / steps
                val envelope = sin(x * Math.PI).toFloat()
                val wave = sin(
                    x * Math.PI * 2 * waves[layer] +
                        wavePhase * speed[layer] + layer * 2.1
                ).toFloat()
                return mid + sign * wave * amp * envelope
            }
            val color = tone(colorAt[layer])
            for (sign in floatArrayOf(1f, -0.55f)) {
                path.reset()
                path.moveTo(0f, mid)
                for (i in 1..steps) path.lineTo(w * i / steps, y(i, sign))
                paint.style = Paint.Style.FILL
                paint.color = color
                paint.alpha = 0x2E
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = (if (compact) 3f else 7f) * density
                paint.alpha = 0x30
                canvas.drawPath(path, paint)
                paint.strokeWidth = 1.8f * density
                paint.alpha = if (sign > 0f) 0xFF else 0x90
                canvas.drawPath(path, paint)
            }
        }
        paint.style = Paint.Style.FILL
        paint.alpha = 255
    }

    /**
     * Pontos: painel de luzes. Cada coluna acende de baixo para
     * cima e o ponto mais alto fica branco, caindo devagar.
     */
    private fun drawDots(canvas: Canvas, w: Float, h: Float) {
        val columns = if (compact) 5
            else (w / (15f * density)).toInt().coerceIn(12, 24)
        val values = BeatOps.resampleBands(bands, columns, scratch)
        val tops = BeatOps.resampleBands(peaks, columns, scratchPeaks)
        val slot = w / columns
        val rows = (h / slot).toInt().coerceIn(4, if (compact) 5 else 7)
        val rowH = h / rows
        val radius = min(slot, rowH) * 0.34f
        paint.style = Paint.Style.FILL
        paint.shader = null
        for (c in 0 until columns) {
            val color = tone(c.toFloat() / (columns - 1))
            val lit = values[c] * rows
            val top = (tops[c] * rows).toInt().coerceIn(0, rows - 1)
            val cx = slot * (c + 0.5f)
            for (r in 0 until rows) {
                val cy = h - rowH * (r + 0.5f)
                val on = (lit - r).coerceIn(0f, 1f)
                if (on > 0f) {
                    paint.color = color
                    paint.alpha = (45 * on).toInt()
                    canvas.drawCircle(cx, cy, radius * 1.9f, paint)
                }
                paint.color = if (r == top && r > 0) {
                    ColorMath.lighten(color, 0.7f)
                } else {
                    color
                }
                paint.alpha = if (r == top && r > 0) {
                    0xFF
                } else {
                    (34 + 221 * on).toInt().coerceIn(0, 255)
                }
                canvas.drawCircle(cx, cy, radius * (0.8f + 0.2f * on), paint)
            }
        }
        paint.alpha = 255
    }

    /**
     * Anel: núcleo que bate junto com o grave, raios do som ao
     * redor e ondas de choque saindo a cada golpe.
     */
    private fun drawRing(canvas: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f
        val bass = BeatOps.bandGroup(bands, 0f, 0.22f)
        val core = h * (0.17f + 0.07f * dynamics.kick + 0.03f * bass)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        for (age in waveRings) {
            if (age < 0f) continue
            val rx = core + (w * 0.5f - core) * age
            val ry = core + (h * 0.5f - core) * age
            paint.strokeWidth = (3.5f - 2.5f * age) * density
            paint.color = tone(age)
            paint.alpha = (200 * (1f - age)).toInt().coerceIn(0, 255)
            rect.set(cx - rx, cy - ry, cx + rx, cy + ry)
            canvas.drawOval(rect, paint)
        }
        val rays = if (compact) 20 else 56
        val amps = BeatOps.ringAmplitudes(bands, rays, scratch)
        paint.strokeWidth = (if (compact) 1.4f else 2.2f) * density
        for (i in 0 until rays) {
            val angle = Math.PI / 2 + i.toDouble() / rays * 2 * Math.PI +
                wavePhase * 0.08
            val inner = core + (if (compact) 1f else 3f) * density
            // Duas voltas do espectro: grave em cima e embaixo, agudo
            // dos lados — o anel fica inteiro, não pela metade.
            val amp = amps[i * 2 % rays]
            val outer = inner + h * (0.03f + 0.28f * amp)
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            val t = i.toFloat() / rays * 2f
            paint.color = tone(if (t > 1f) 2f - t else t)
            paint.alpha = (140 + 115 * amp).toInt().coerceIn(0, 255)
            canvas.drawLine(
                cx + cosA * inner, cy + sinA * inner,
                cx + cosA * outer, cy + sinA * outer, paint
            )
        }
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy, core.coerceAtLeast(1f),
            intArrayOf(0xFFFFFFFF.toInt(), tone(0.5f), tone(0f)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        paint.alpha = 255
        canvas.drawCircle(cx, cy, core, paint)
        paint.shader = null
    }

    /**
     * Brilho: no player, uma aura em volta da capa que cresce e
     * troca de intensidade com a música. Na prévia, uma amostra.
     */
    private fun drawGlow(canvas: Canvas, w: Float, h: Float) {
        val bass = BeatOps.bandGroup(bands, 0f, 0.22f)
        val cover = haloTarget
        if (cover != null) {
            rect.set(
                cover.left.toFloat(), cover.top.toFloat(),
                cover.right.toFloat(), cover.bottom.toFloat()
            )
        } else {
            rect.set(w * 0.38f, h * 0.18f, w * 0.62f, h * 0.82f)
        }
        val reach = (if (cover != null) 28f * density else h * 0.30f) *
            (0.35f + 0.65f * max(bass, dynamics.kick))
        val corner = 28f * density
        val layers = 7
        paint.style = Paint.Style.STROKE
        paint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            // Mais claro que o fundo, senão a aura some nele.
            NeoUi.gradientColors(ColorMath.lighten(accent, 0.45f)),
            null, Shader.TileMode.CLAMP
        )
        val base = RectF(rect)
        for (i in layers downTo 1) {
            val grow = reach * i / layers
            paint.strokeWidth = reach / layers * 1.9f
            paint.alpha = (235 * (1f - (i - 1f) / layers) *
                (0.5f + 0.5f * max(bass, dynamics.kick))).toInt().coerceIn(0, 255)
            rect.set(base)
            rect.inset(-grow, -grow)
            canvas.drawRoundRect(rect, corner + grow, corner + grow, paint)
        }
        paint.shader = null
        paint.style = Paint.Style.FILL
        if (cover == null) {
            paint.color = tone(0.5f)
            paint.alpha = 255
            canvas.drawRoundRect(base, 10f * density, 10f * density, paint)
        }
        paint.alpha = 255
    }
}

/**
 * Escolha do estilo com prévia animada de cada um (tocável,
 * aplica na hora, sem fechar a folha nem pular a rolagem).
 * Usado na Personalização geral e nas Configurações de
 * reprodução; o liga/desliga continua interruptor separado
 * nas duas telas, e o valor salvo é o de sempre
 * (appearance_beat_style / temas / backup).
 */
object BeatStylePicker {

    fun build(
        activity: Activity,
        accent: Int,
        accentSoft: Int,
        onPick: (String) -> Unit
    ): View {
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val cards = mutableMapOf<String, LinearLayout>()
        val checks = mutableMapOf<String, TextView>()

        fun refreshSelection() {
            val current = SolTheme.appearance.beatStyle
            for ((styleId, card) in cards) {
                val selected = styleId == current
                card.background = SolTheme.rounded(
                    activity,
                    if (selected) {
                        SolTheme.withAlpha(accent, 0x1F)
                    } else {
                        SolTheme.surface2
                    },
                    16,
                    if (selected) accent else SolTheme.borderSoft,
                    if (selected) 2 else 1
                )
                checks[styleId]?.visibility =
                    if (selected) View.VISIBLE else View.INVISIBLE
                card.contentDescription =
                    "Estilo " + labelOf(styleId) +
                        if (selected) ", selecionado" else ""
            }
        }

        fun card(styleId: String, phaseMs: Int): LinearLayout {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(
                    SolTheme.dp(activity, 10),
                    SolTheme.dp(activity, 8),
                    SolTheme.dp(activity, 10),
                    SolTheme.dp(activity, 8)
                )
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    try {
                        performHapticFeedback(
                            HapticFeedbackConstants.CLOCK_TICK
                        )
                    } catch (ignored: Throwable) { }
                    onPick(styleId)
                    refreshSelection()
                }
            }
            val preview = BeatBarsView(activity, barCount = 24).apply {
                previewStyle = styleId
                previewPhaseMs = phaseMs
                this.accent = accent
                this.accentSoft = accentSoft
                source = PreviewBeatSource(phaseMs)
                playingProvider = { true }
                contentDescription = null
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    SolTheme.dp(activity, 54)
                )
            }
            card.addView(preview)
            val labelRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, SolTheme.dp(activity, 6), 0, 0)
            }
            labelRow.addView(
                SolTheme.body(activity, labelOf(styleId), 14.5f, true)
                    .apply {
                        maxLines = 2
                        ellipsize =
                            android.text.TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            1f
                        )
                    }
            )
            val check = TextView(activity).apply {
                text = "✓"
                textSize = 17f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(accent)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    SolTheme.dp(activity, 26),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            checks[styleId] = check
            labelRow.addView(check)
            card.addView(labelRow)
            cards[styleId] = card
            preview.post { preview.setRunning(true) }
            return card
        }

        val styles = Appearance.BEAT_STYLES
        var index = 0
        while (index < styles.size) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index > 0) {
                        topMargin = SolTheme.dp(activity, 10)
                    }
                }
            }
            val first = card(styles[index], index * 1700)
            first.layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
            row.addView(first)
            if (index + 1 < styles.size) {
                val second = card(styles[index + 1], (index + 1) * 1700)
                second.layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply {
                    marginStart = SolTheme.dp(activity, 10)
                }
                row.addView(second)
                index += 2
            } else {
                // Último estilo (Brilho) ocupa a largura toda:
                // a aurora respira melhor larga.
                index += 1
            }
            container.addView(row)
        }
        refreshSelection()
        return container
    }

    private fun labelOf(styleId: String): String =
        Appearance.BEAT_LABELS.getOrElse(
            Appearance.BEAT_STYLES.indexOf(styleId)
        ) { "Barras" }
}

/**
 * Barra de progresso desenhada com o som da própria música:
 * dá para ver o refrão chegando. Recebe o avanço pelo nível
 * (0..10000) que o SeekBar já entrega.
 */
class WaveformProgress(
    private val accent: Int,
    private val density: Float
) : android.graphics.drawable.Drawable() {

    /** Volume da música em janelas; null = ainda medindo. */
    var envelope: FloatArray? = null
        set(value) {
            field = value
            invalidateSelf()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onLevelChange(level: Int): Boolean {
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val count = (w / (4.5f * density)).toInt()
        if (count <= 0 || h <= 0f) return
        val slot = w / count
        val done = level / 10000f * w
        val data = envelope
        val colors = NeoUi.gradientColors(accent)
        val played = LinearGradient(
            bounds.left.toFloat(), 0f, bounds.right.toFloat(), 0f,
            colors, null, Shader.TileMode.CLAMP
        )
        for (i in 0 until count) {
            var value = 0.12f
            if (data != null && data.isNotEmpty()) {
                val from = i * data.size / count
                val to = max(from + 1, (i + 1) * data.size / count)
                var sum = 0f
                for (j in from until min(to, data.size)) sum += data[j]
                val mean = sum / (to - from)
                value = max(0.08f, mean * mean)
            }
            val left = bounds.left + slot * i + slot * 0.2f
            val half = max(density * 1.5f, value * h * 0.5f)
            val cy = bounds.exactCenterY()
            rect.set(left, cy - half, left + slot * 0.6f, cy + half)
            val before = slot * i < done
            paint.shader = if (before) played else null
            paint.color = if (before) accent else SolTheme.textHint
            paint.alpha = if (before) 255 else 0x70
            canvas.drawRoundRect(rect, slot * 0.3f, slot * 0.3f, paint)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: android.graphics.ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
