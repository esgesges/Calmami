package com.calmami

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View

/** Grafico a linea nelle schermate. */
class MiniChartView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    private var pts: List<ChartPoint> = emptyList()
    private var period = Period(0L, 1L, 1L, "")
    private var color = Ui.ROSE
    private var minSpan = 10f
    private var limitMax = Float.MAX_VALUE

    fun setData(name: String, data: List<ChartPoint>, period: Period, lineColor: Int, minSpan: Float, limitMax: Float = Float.MAX_VALUE) {
        pts = data; this.period = period; color = lineColor; this.minSpan = minSpan; this.limitMax = limitMax
        contentDescription = if (data.isEmpty()) "$name: nessuna misura"
            else "$name: da ${Math.round(data.minOf { it.value })} a ${Math.round(data.maxOf { it.value })}"
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), Ui.dp(context, 170)) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        ChartPainter.draw(canvas, 0f, 0f, width.toFloat(), height.toFloat(), resources.displayMetrics.density,
            pts, period.from, period.to, period.bucketMs, color, minSpan, limitMax)
    }
}
