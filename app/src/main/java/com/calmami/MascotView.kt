package com.calmami

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Mostra la mascotte scelta: respira piano, sbatte gli occhi e muove la bocca quando parla. */
class MascotView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    /** Indice in Mascots.NAMES. */
    var mascot: Int = AppSettings.mascot(c)
        set(v) { field = v; contentDescription = "Mascotte ${Mascots.NAMES[v]}"; invalidate() }
    /** Stile a quadretti. */
    var pixel: Boolean = AppSettings.pixel(c)
        set(v) { field = v; invalidate() }
    /** 0 = serena, 1 = agitata. */
    var mood: Float = 0.45f
        set(v) { field = v; invalidate() }

    private var talkUntil = 0L
    private val t0 = SystemClock.uptimeMillis()
    private val pose = Mascots.Pose()                                                       // cambia piano, mai di colpo

    private val pixels = Mascots.Pixels()

    init { contentDescription = "Mascotte ${Mascots.NAMES[mascot]}" }

    fun talk(text: String) { talkUntil = SystemClock.uptimeMillis() + 400 + 35L * text.length; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val still = Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()    // animazioni disattivate nel telefono
        val t = if (still) 1f else ((now - t0) % 628_319L) / 1000f
        val breath = (1 - cos(t * 1.26f)) / 2                                              // un respiro ogni 5 secondi
        val side = min(width, height)
        val k = if (pixel) max(1, side / Mascots.PX) * Mascots.PX / 120f else side / 120f  // quadretti tutti uguali: multiplo intero
        canvas.save()
        if (pixel) canvas.translate(((width - 120 * k) / 2f).roundToInt().toFloat(), ((height - 120 * k) / 2f).roundToInt().toFloat())
        else canvas.translate((width - 120 * k) / 2f, (height - 120 * k) / 2f)
        canvas.scale(k, k)
        if (pixel) Mascots.drawPixel(canvas, mascot, if (still) Mascots.Pose() else pose, if (still) Mascots.Pixels() else pixels, breath, mood, t, !still && now < talkUntil)
        else Mascots.draw(canvas, mascot, if (still) Mascots.Pose() else pose, breath, mood, t, !still && now < talkUntil)
        canvas.restore()
        if (!still && isShown) if (pixel) postInvalidateDelayed(50) else postInvalidateOnAnimation()                                 // al ritmo dello schermo
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) invalidate()
    }
}
