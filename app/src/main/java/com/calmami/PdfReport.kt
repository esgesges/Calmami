package com.calmami

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Dati da stampare, gia' letti dal database. */
class ReportData(val user: String, val period: Period, val stats: Stats, val bpm: List<ChartPoint>, val spo2: List<ChartPoint>, val events: List<EventRow>)

/** Report in PDF, formato A4 (595 x 842 punti). */
object PdfReport {
    const val W = 595
    const val H = 842
    private const val M = 40f                    // margine
    private const val BOTTOM = H - 56f

    fun load(db: CalmDb, user: String, p: Period) = ReportData(
        user, p, db.stats(p.from, p.to), db.series(p.from, p.to, p.bucketMs, false), db.series(p.from, p.to, p.bucketMs, true),
        db.events(p.from, p.to, 2000)
    )

    fun fileName(p: Period): String {
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.ITALY)
        val a = f.format(Date(p.from)); val b = f.format(Date(p.to - 1))
        return "Calmami_" + (if (a == b) a else "${a}_$b") + ".pdf"
    }

    fun write(d: ReportData, out: OutputStream) {
        val doc = PdfDocument()
        try {
            var n = 0
            var page: PdfDocument.Page? = null
            render(d, newPage = {
                page?.let { doc.finishPage(it) }
                n++
                val p = doc.startPage(PdfDocument.PageInfo.Builder(W, H, n).create())
                page = p
                p.canvas
            })
            page?.let { doc.finishPage(it) }
            doc.writeTo(out)
        } finally { doc.close() }
    }

    private fun paint(size: Float, color: Int, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color; textAlign = align
        typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    /** Disegna tutte le pagine; newPage chiude la precedente e ne da' una nuova. */
    fun render(d: ReportData, newPage: () -> Canvas) {
        val day = SimpleDateFormat("d MMMM yyyy", Locale.ITALY)
        val time = SimpleDateFormat("dd/MM HH:mm", Locale.ITALY)
        val body = paint(10f, Ui.INK); val small = paint(9f, Ui.MUTED); val head = paint(9f, Ui.MUTED, true)
        val rule = Paint().apply { color = Ui.LINE; strokeWidth = 1f }
        var number = 0

        fun page(): Canvas {
            val c = newPage(); number++
            c.drawText("Valori indicativi rilevati da Calmami: non sono misure mediche e non sostituiscono il parere di un medico.", M, H - 30f, paint(8f, Ui.MUTED))
            c.drawText("$number", W - M, H - 30f, paint(8f, Ui.MUTED, align = Paint.Align.RIGHT))
            return c
        }

        var c = page()
        // intestazione
        c.drawText("Calmami", M, 62f, paint(26f, Ui.ROSE, true))
        val a = day.format(Date(d.period.from)); val b = day.format(Date(d.period.to - 1))
        c.drawText(if (a == b) a else "$a – $b", W - M, 54f, paint(12f, Ui.INK, true, Paint.Align.RIGHT))
        c.drawText((if (d.user.isBlank()) "" else "${clip(d.user, paint(10f, 0), 200f)} · ") + "creato il " + SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY).format(Date()), W - M, 70f, paint(10f, Ui.MUTED, align = Paint.Align.RIGHT))
        c.drawLine(M, 84f, W - M, 84f, rule)

        // riepilogo
        val s = d.stats
        val cells = listOf(
            "${s.sessions}" to "Sessioni", "${s.panic}" to "Attacchi di panico", "${s.anxiety}" to "Attacchi d'ansia", "${s.emergencies}" to "Emergenze",
            (if (s.avgBpm > 0) "${s.avgBpm}" else "–") to "BPM medio",
            (if (s.minBpm > 0) "${s.minBpm}–${s.maxBpm}" else "–") to "BPM min–max",
            (if (s.avgSpo2 > 0) "${s.avgSpo2}%" else "–") to "SpO2 media",
            (if (s.totalSec > 0) "${(s.totalSec + 30) / 60} min" else "–") to "Tempo di esercizio"
        )
        val cw = (W - 2 * M) / 4
        cells.forEachIndexed { i, (v, n) ->
            val x = M + (i % 4) * cw; val y = 112f + (i / 4) * 46
            c.drawText(v, x, y, paint(18f, Ui.INK, true)); c.drawText(n, x, y + 14, small)
        }

        // grafici
        var y = 200f
        fun chart(name: String, pts: List<ChartPoint>, color: Int, span: Float, max: Float) {
            c.drawText(name, M, y, paint(12f, Ui.INK, true))
            ChartPainter.draw(c, M, y + 6, W - 2 * M, 150f, 1f, pts, d.period.from, d.period.to, d.period.bucketMs, color, span, max)
            y += 182f
        }
        chart("Battito (BPM)", d.bpm, Ui.ROSE, 20f, Float.MAX_VALUE)
        chart("Ossigenazione (SpO2 %, indicativa)", d.spo2, Ui.BLUE, 4f, 100f)

        // eventi
        val cols = floatArrayOf(M, 122f, 232f, 372f, 420f, 490f)
        fun header() {
            listOf("Quando", "Evento", "Esercizio", "Durata", "BPM", "SpO2").forEachIndexed { i, t -> c.drawText(t, cols[i], y, head) }
            c.drawLine(M, y + 6, W - M, y + 6, rule); y += 20f
        }
        c.drawText("Eventi", M, y, paint(12f, Ui.INK, true)); y += 20f
        if (d.events.isEmpty()) { c.drawText("Nessun evento in questo periodo.", M, y, small); return }
        header()
        d.events.sortedBy { it.ts }.forEach { e ->
            val note = e.note.substringBefore(" (contatto")          // il numero del contatto non va nel report
            val rowH = if (note.isBlank()) 17f else 29f
            if (y + rowH > BOTTOM) { c = page(); y = 56f; header() }
            c.drawText(time.format(Date(e.ts)), cols[0], y, body)
            c.drawText(EventType.label(e.type), cols[1], y, if (e.type == EventType.EMERGENCY) paint(10f, Ui.ROSE, true) else body)
            if (e.technique in 1..10) c.drawText(EventType.technique(e.technique), cols[2], y, body)
            if (e.durationSec > 0) c.drawText("%d:%02d".format(e.durationSec / 60, e.durationSec % 60), cols[3], y, body)
            if (e.startBpm > 0 && e.endBpm > 0) c.drawText("${e.startBpm} → ${e.endBpm}", cols[4], y, body)
            if (e.spo2 > 0) c.drawText("${e.spo2}%", cols[5], y, body)
            if (note.isNotBlank()) c.drawText(clip(note, small, W - M - cols[1]), cols[1], y + 12, small)
            y += rowH
        }
    }

    private fun clip(t: String, p: Paint, max: Float): String {
        if (p.measureText(t) <= max) return t
        var n = t.length
        while (n > 1 && p.measureText(t.substring(0, n) + "…") > max) n--
        return t.substring(0, n) + "…"
    }
}
