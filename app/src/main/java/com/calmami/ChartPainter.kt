package com.calmami

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Disegna un grafico a linea; lo usano sia le schermate sia il PDF. u = dimensione di un'unita' (densita' dello schermo o 1 nel PDF). */
object ChartPainter {
    fun draw(cv: Canvas, x0: Float, y0: Float, w: Float, h: Float, u: Float, pts: List<ChartPoint>, from: Long, to: Long,
             bucketMs: Long, color: Int, minSpan: Float, limitMax: Float = Float.MAX_VALUE) {
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * u; this.color = Ui.MUTED }
        val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Ui.LINE; strokeWidth = u; style = Paint.Style.STROKE }
        val left = x0 + 32 * u; val right = x0 + w - 6 * u; val top = y0 + 8 * u; val bottom = y0 + h - 22 * u
        if (pts.isEmpty()) {
            text.textAlign = Paint.Align.CENTER
            cv.drawText("Nessuna misura in questo periodo", x0 + w / 2, y0 + h / 2, text)
            return
        }
        var lo = pts.minOf { it.value }; var hi = pts.maxOf { it.value }
        if (hi - lo < minSpan) { val m = (hi + lo) / 2; lo = m - minSpan / 2; hi = m + minSpan / 2 }
        if (hi > limitMax) { lo -= hi - limitMax; hi = limitMax }
        val dt = (to - from).coerceAtLeast(1L).toFloat()
        fun px(t: Long) = left + (t - from) / dt * (right - left)
        fun py(v: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)

        text.textAlign = Paint.Align.RIGHT
        for (i in 0..2) {
            val v = lo + (hi - lo) * i / 2
            cv.drawLine(left, py(v), right, py(v), grid)
            cv.drawText(Math.round(v).toString(), left - 6 * u, py(v) + 4 * u, text)
        }
        // etichette del tempo: ore se il periodo e' breve, altrimenti giorni
        val fmt = SimpleDateFormat(if (to - from <= 36 * 3600_000L) "HH:mm" else "d/M", Locale.ITALY)
        for (i in 0..3) {
            val t = from + (to - from) * i / 3
            text.textAlign = when (i) { 0 -> Paint.Align.LEFT; 3 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            cv.drawText(fmt.format(Date(if (i == 3 && to - from > 36 * 3600_000L) t - 1 else t)), px(t), y0 + h - 6 * u, text)
        }
        // la linea si interrompe dove mancano misure: non va inventato un andamento
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * u; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; this.color = color }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }
        val path = Path()
        var prev: ChartPoint? = null
        pts.forEachIndexed { i, p ->
            val before = prev
            val joined = before != null && p.ts - before.ts <= bucketMs * 3 / 2
            if (joined) path.lineTo(px(p.ts), py(p.value)) else path.moveTo(px(p.ts), py(p.value))
            val alone = !joined && (i == pts.size - 1 || pts[i + 1].ts - p.ts > bucketMs * 3 / 2)
            if (alone) cv.drawCircle(px(p.ts), py(p.value), 2.5f * u, dot)
            prev = p
        }
        cv.drawPath(path, line)
    }
}
