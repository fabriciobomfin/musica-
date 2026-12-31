package com.sol.player

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Volume nivelado + pular silêncio (1.6.0).
 *
 * A análise decodifica a faixa fora da UI thread uma única vez e guarda
 * o resultado em cache por música (id+tamanho+modificação): RMS médio,
 * pico e os limites de silêncio no início/fim. Se ainda não analisou,
 * a música toca normal e o ajuste vale da próxima vez — nunca trava a
 * troca de faixa. Matemática pura separada para teste na JVM.
 */
data class TrackAnalysis(
    val rms: Float,
    val peak: Float,
    val silenceStartMs: Int,
    val silenceEndMs: Int,
    val durationMs: Int
)

object AudioMath {
    /** RMS alvo do nivelamento (~-16 dBFS): confortável sem estourar. */
    const val TARGET_RMS = 0.16f
    const val MIN_GAIN = 0.35f
    const val MAX_GAIN = 1.6f
    const val MAX_BOOST_DB = 6f

    /** Ganho para igualar o volume médio ao alvo, com teto de segurança. */
    fun gainFor(rms: Float): Float {
        if (rms <= 0.0001f) return 1f
        return (TARGET_RMS / rms).coerceIn(MIN_GAIN, MAX_GAIN)
    }

    /** Parte do ganho aplicada como volume do player (nunca acima de 1). */
    fun volumeScalar(rms: Float): Float = min(1f, gainFor(rms))

    /** Parte acima de 1 vira reforço (LoudnessEnhancer), teto +6 dB. */
    fun boostDb(rms: Float): Float {
        val gain = gainFor(rms)
        if (gain <= 1f) return 0f
        return (20f * log10(gain)).coerceIn(0f, MAX_BOOST_DB)
    }

    /**
     * Limites do silêncio a partir do RMS por janela.
     * Limiar relativo ao trecho mais alto (intro quieta de verdade não
     * é cortada à toa) com piso absoluto. Retorna (início, fim) em ms;
     * faixa toda silenciosa devolve a faixa inteira (não pula nada).
     */
    fun silenceBounds(
        windowRms: List<Float>,
        windowMs: Int,
        durationMs: Int
    ): Pair<Int, Int> {
        if (windowRms.isEmpty() || windowMs <= 0 || durationMs <= 0) {
            return 0 to durationMs.coerceAtLeast(0)
        }
        val loudest = windowRms.maxOrNull() ?: 0f
        val threshold = maxOf(0.008f, loudest * 0.04f)
        val first = windowRms.indexOfFirst { it > threshold }
        val last = windowRms.indexOfLast { it > threshold }
        if (first < 0 || last < 0) return 0 to durationMs
        // Margem de uma janela para não comer o ataque da música.
        val start = ((first - 1).coerceAtLeast(0) * windowMs)
            .coerceAtMost(durationMs)
        val end = ((last + 2) * windowMs).coerceIn(start, durationMs)
        // Silêncio curto demais não vale o pulo.
        val safeStart = if (start < 700) 0 else start
        val safeEnd = if (durationMs - end < 700) durationMs else end
        return safeStart to safeEnd
    }

    /** RMS de amostras PCM16 normalizadas para 0..1. */
    fun rmsOf(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (s in samples) sum += (s * s).toDouble()
        return sqrt(sum / samples.size).toFloat()
    }
}

object AudioAnalyzer {

    private const val PREFS = "sol_audio_analysis"
    private const val WINDOW_MS = 250
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sol-audio-analysis").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlight = mutableSetOf<String>()

    private fun cacheKey(song: Song): String =
        "a_${song.id}_${song.sizeBytes}_${song.dateModified}"

    fun cached(context: Context, song: Song): TrackAnalysis? {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(cacheKey(song), null) ?: return null
            val p = raw.split(",")
            if (p.size != 5) null else TrackAnalysis(
                p[0].toFloat(), p[1].toFloat(), p[2].toInt(), p[3].toInt(),
                p[4].toInt()
            )
        } catch (ignored: Exception) { null }
    }

    private fun store(context: Context, song: Song, a: TrackAnalysis) {
        try {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(
                    cacheKey(song),
                    "${a.rms},${a.peak},${a.silenceStartMs},${a.silenceEndMs},${a.durationMs}"
                ).apply()
        } catch (ignored: Exception) { }
    }

    fun invalidate(context: Context, songId: Long) {
        try {
            val prefs = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            for (key in prefs.all.keys) {
                if (key.startsWith("a_${songId}_")) editor.remove(key)
            }
            editor.apply()
        } catch (ignored: Exception) { }
    }

    /** Analisa em segundo plano se ainda não houver cache. */
    fun analyzeAsync(context: Context, song: Song, onDone: (TrackAnalysis?) -> Unit = {}) {
        cached(context, song)?.let { onDone(it); return }
        val key = cacheKey(song)
        synchronized(inFlight) {
            if (!inFlight.add(key)) return
        }
        val appCtx = context.applicationContext
        executor.execute {
            val result = try { analyze(appCtx, song) } catch (ignored: Throwable) { null }
            if (result != null) store(appCtx, song, result)
            synchronized(inFlight) { inFlight.remove(key) }
            mainHandler.post { onDone(result) }
        }
    }

    /**
     * Decodifica a faixa com MediaExtractor+MediaCodec e mede RMS/picos
     * por janelas de 250ms. Qualquer falha devolve null (toca normal).
     */
    fun analyze(context: Context, song: Song): TrackAnalysis? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, Uri.parse(song.uri), null)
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
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val sampleRate = try {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } catch (ignored: Exception) { 44100 }
            val channels = try {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } catch (ignored: Exception) { 2 }.coerceIn(1, 8)
            val durationMs = song.duration.toInt().coerceAtLeast(0)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val windowSamples = (sampleRate * channels * WINDOW_MS / 1000)
                .coerceAtLeast(1)
            val windowRms = ArrayList<Float>()
            var windowSumSq = 0.0
            var windowCount = 0L
            var totalSumSq = 0.0
            var totalCount = 0L
            var peak = 0f

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val deadline = System.currentTimeMillis() + 120_000L
            while (!outputDone && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)
                        val size = if (buffer != null) {
                            extractor.readSampleData(buffer, 0)
                        } else -1
                        if (size < 0) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(
                                inIndex, 0, size, extractor.sampleTime, 0
                            )
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                if (outIndex >= 0) {
                    val buffer = codec.getOutputBuffer(outIndex)
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val shorts = buffer.order(ByteOrder.nativeOrder())
                            .asShortBuffer()
                        while (shorts.hasRemaining()) {
                            val sample = shorts.get() / 32768f
                            val sq = (sample * sample).toDouble()
                            windowSumSq += sq
                            windowCount++
                            totalSumSq += sq
                            totalCount++
                            val abs = kotlin.math.abs(sample)
                            if (abs > peak) peak = abs
                            if (windowCount >= windowSamples) {
                                windowRms.add(
                                    sqrt(windowSumSq / windowCount).toFloat()
                                )
                                windowSumSq = 0.0
                                windowCount = 0
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                }
            }
            if (windowCount > 0) {
                windowRms.add(sqrt(windowSumSq / windowCount).toFloat())
            }
            if (totalCount == 0L) return null
            val rms = sqrt(totalSumSq / totalCount).toFloat()
            val effectiveDuration = if (durationMs > 0) durationMs
                else windowRms.size * WINDOW_MS
            val (start, end) = AudioMath.silenceBounds(
                windowRms, WINDOW_MS, effectiveDuration
            )
            return TrackAnalysis(rms, peak, start, end, effectiveDuration)
        } catch (ignored: Throwable) {
            return null
        } finally {
            try { codec?.stop() } catch (ignored: Exception) { }
            try { codec?.release() } catch (ignored: Exception) { }
            try { extractor.release() } catch (ignored: Exception) { }
        }
    }
}

/**
 * Espectro real do arquivo para o visual da batida (refeito):
 * FFT própria (Cooley-Tukey iterativa, sem biblioteca) sobre
 * janelas mono do PCM decodificado, agrupada em bandas
 * logarítmicas de 40 Hz a 16 kHz — graves à esquerda, agudos à
 * direita, como um equalizador de verdade. Matemática pura,
 * testável na JVM; quem decodifica é o BeatEnvelopeStore.
 */
object SpectrumMath {

    /** Bandas guardadas por quadro de espectro no cache. */
    const val BAND_COUNT = 20
    const val MIN_HZ = 40.0
    const val MAX_HZ = 16000.0

    /** Bordas logarítmicas das bandas (bandCount + 1 valores). */
    fun bandEdges(bandCount: Int, sampleRate: Int): DoubleArray {
        val nyquist = (sampleRate.coerceAtLeast(8000) / 2.0)
        val top = min(MAX_HZ, nyquist * 0.95).coerceAtLeast(MIN_HZ * 2)
        val ratio = top / MIN_HZ
        return DoubleArray(bandCount + 1) { i ->
            MIN_HZ * Math.pow(ratio, i.toDouble() / bandCount)
        }
    }

    /** Frequência central (geométrica) de cada banda. */
    fun bandCenters(bandCount: Int, sampleRate: Int): DoubleArray {
        val edges = bandEdges(bandCount, sampleRate)
        return DoubleArray(bandCount) { i ->
            sqrt(edges[i] * edges[i + 1])
        }
    }

    /**
     * Inclinação de compensação: música tem muito mais energia
     * nos graves; sem levantar os agudos eles somem do desenho.
     * Suave (expoente 0,16) para não inventar agudo onde não há.
     */
    fun tiltFor(centerHz: Double): Double =
        Math.pow((centerHz / 100.0).coerceAtLeast(0.4), 0.16)
            .coerceIn(0.85, 2.3)

    /**
     * Bandas (magnitude bruta, ainda sem normalizar) de uma
     * janela mono PCM -1..1. Janela de Hann contra vazamento
     * espectral; FFT com zero-padding até a próxima potência
     * de dois. Valor da banda = mistura de pico e RMS dos bins
     * (pico mantém o bumbo/caixa visíveis, RMS evita tremida).
     */
    fun bandsFromPcm(
        samples: FloatArray,
        sampleRate: Int,
        bandCount: Int = BAND_COUNT
    ): FloatArray {
        val out = FloatArray(bandCount)
        if (samples.isEmpty() || bandCount <= 0) return out
        var fftSize = 256
        while (fftSize < samples.size && fftSize < 16384) {
            fftSize = fftSize shl 1
        }
        val re = DoubleArray(fftSize)
        val im = DoubleArray(fftSize)
        val n = min(samples.size, fftSize)
        for (i in 0 until n) {
            val hann = 0.5 - 0.5 *
                kotlin.math.cos(2.0 * Math.PI * i / (n - 1).coerceAtLeast(1))
            re[i] = samples[i].coerceIn(-1f, 1f) * hann
        }
        Fft.transform(re, im)
        // Magnitude normalizada: senoide de amplitude 1 com Hann
        // tem pico ~ fftSize/4.
        val scale = 4.0 / fftSize
        val edges = bandEdges(bandCount, sampleRate)
        val centers = bandCenters(bandCount, sampleRate)
        val binHz = sampleRate.toDouble() / fftSize
        for (band in 0 until bandCount) {
            val fromBin = (edges[band] / binHz).toInt()
                .coerceIn(1, fftSize / 2 - 1)
            val toBin = (edges[band + 1] / binHz).toInt()
                .coerceIn(fromBin + 1, fftSize / 2)
            var peak = 0.0
            var sumSq = 0.0
            for (bin in fromBin until toBin) {
                val mag = sqrt(re[bin] * re[bin] + im[bin] * im[bin]) * scale
                if (mag > peak) peak = mag
                sumSq += mag * mag
            }
            val rms = sqrt(sumSq / (toBin - fromBin))
            out[band] = ((0.62 * peak + 0.38 * rms) *
                tiltFor(centers[band])).toFloat()
        }
        return out
    }

    /**
     * Normaliza os quadros da música inteira para 0..1.
     * Referência global = percentil 95 do pico de cada quadro
     * (um estouro isolado não achata o resto), com equalização
     * parcial por banda: banda naturalmente fraca (agudos)
     * ganha até ~1,8x para continuar visível sem fingir força.
     */
    fun normalizeSpectrum(
        frames: List<FloatArray>
    ): List<FloatArray> {
        if (frames.isEmpty()) return frames
        val bandCount = frames[0].size
        if (bandCount == 0) return frames
        val framePeaks = frames.map { frame ->
            frame.maxOrNull() ?: 0f
        }.sorted()
        val refIndex = ((framePeaks.size - 1) * 0.95f).toInt()
            .coerceIn(0, framePeaks.size - 1)
        val reference = framePeaks[refIndex].coerceAtLeast(0.0001f)
        val bandRefs = FloatArray(bandCount) { band ->
            val column = frames.map { it.getOrElse(band) { 0f } }
                .sorted()
            val idx = ((column.size - 1) * 0.98f).toInt()
                .coerceIn(0, column.size - 1)
            column[idx]
        }
        return frames.map { frame ->
            FloatArray(bandCount) { band ->
                val bandShare = (bandRefs[band] / reference)
                    .coerceIn(0f, 1f)
                val bandReference = reference *
                    (0.55f + 0.45f * bandShare)
                sqrt(
                    (frame.getOrElse(band) { 0f } / bandReference)
                        .coerceIn(0f, 1f)
                )
            }
        }
    }
}

/** FFT complexa iterativa (radix-2), no lugar, sem alocação extra. */
object Fft {

    fun transform(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        require(n == im.size && n > 0 && (n and (n - 1)) == 0) {
            "FFT exige tamanho potência de dois"
        }
        // Reordenação por reversão de bits.
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2.0 * Math.PI / length
            val wRe = kotlin.math.cos(angle)
            val wIm = kotlin.math.sin(angle)
            var i = 0
            while (i < n) {
                var curRe = 1.0
                var curIm = 0.0
                val half = length / 2
                for (k in 0 until half) {
                    val a = i + k
                    val b = a + half
                    val vRe = re[b] * curRe - im[b] * curIm
                    val vIm = re[b] * curIm + im[b] * curRe
                    re[b] = re[a] - vRe
                    im[b] = im[a] - vIm
                    re[a] += vRe
                    im[a] += vIm
                    val nextRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nextRe
                }
                i += length
            }
            length = length shl 1
        }
    }
}
