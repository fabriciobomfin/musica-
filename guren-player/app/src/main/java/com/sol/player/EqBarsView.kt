package com.sol.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.sin

/**
 * Opção "capa e mini player no mesmo estilo": as animações pequenas
 * seguem o visual da batida escolhido no player.
 */
object MiniBeat {
    private const val PREFS = "sol_player_settings"
    private const val KEY = "beat_mini"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY, true)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY, value).apply()
    }

    /** Vale agora? Precisa também do visual da batida e das animações. */
    fun active(context: Context): Boolean = enabled(context) &&
        SolTheme.appearance.beatVisualizer && Anim.enabled(context)
}

/** Som medido da música que está tocando, para a animação sobre a capa. */
class CurrentSongBeat(private val context: Context) : BeatSource {
    private var songId = -1L
    private val file = EnvelopeBeatSource(null) { PlayerManager.currentPosition() }

    private fun follow() {
        val song = PlayerManager.currentSong ?: return
        if (song.id == songId) return
        songId = song.id
        file.envelope = BeatEnvelopeStore.cached(context, song)
        if (file.envelope == null) {
            BeatEnvelopeStore.envelopeAsync(context, song) {
                if (songId == song.id) file.envelope = it
            }
        }
    }

    override fun energy(): Float? {
        follow()
        return file.energy()
    }

    override fun bands(out: FloatArray): Boolean {
        follow()
        return file.bands(out)
    }
}

/**
 * Animação sobre a música atual. Com a opção ligada usa o estilo do
 * visual da batida; desligada, as quatro barrinhas de sempre.
 * Paradas quando a música está pausada.
 */
class EqBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
    }

    private val beat = BeatBarsView(context, barCount = 5).apply {
        source = CurrentSongBeat(context.applicationContext)
        playingProvider = { PlayerManager.isPlaying }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.INVISIBLE
    }

    init {
        setWillNotDraw(false)
        val inset = (resources.displayMetrics.density * 2).toInt()
        addView(beat, LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT
        ).apply { setMargins(inset * 4, inset * 4, inset * 4, inset * 4) })
    }

    var barColor: Int
        get() = paint.color
        set(value) {
            paint.color = value
            invalidate()
        }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // Na lista o indicador é minúsculo: a margem encolhe junto.
        val inset = (r - l) / 7
        (beat.layoutParams as LayoutParams).setMargins(inset, inset, inset, inset)
        super.onLayout(changed, l, t, r, b)
    }

    override fun onDraw(canvas: Canvas) {
        val synced = MiniBeat.active(context)
        val wanted = if (synced) View.VISIBLE else View.INVISIBLE
        if (beat.visibility != wanted) post { beat.visibility = wanted }
        beat.accent = SolTheme.accent
        beat.accentSoft = SolTheme.accentSoft
        beat.setRunning(synced)
        if (synced) {
            // Percebe a opção sendo desligada com a tela aberta.
            postInvalidateDelayed(400L)
            return
        }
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
