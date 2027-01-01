package com.calmami

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Le 12 mascotte, disegnate via codice su una griglia 120x120 (stessi disegni e stesso ordine di mascot.h nel firmware).
 * b = respiro 0..1 (0 = sgonfia), s = agitazione 0..1 (0 = serena), t = tempo in secondi.
 * I nomi delle funzioni sono quelli di mascot.h: i disegni si portano quasi riga per riga.
 * La posa (Pose) insegue i valori richiesti: nessuna parte cambia di colpo. Ogni vista ha la sua.
 */
@Suppress("FunctionName", "LocalVariableName")
object Mascots {
    val NAMES = arrayOf("Ranocchio", "Germoglio", "Gattino", "Pesce palla", "Fiammella", "Fantasmino", "Squalo",
        "Panda", "Stella", "Luna", "Koala", "Tartaruga")
    val COUNT = NAMES.size
    /** Codici fissi (MASCOT_ID nel firmware): salvati nel telefono e inviati al dispositivo. 0, 1 e 3 erano mascotte tolte: non riusarli. */
    private val IDS = intArrayOf(6, 7, 8, 2, 4, 5, 9, 10, 11, 12, 13, 14)
    fun id(index: Int): Int = IDS[index]
    /** Posizione della mascotte con questo codice, -1 se non esiste (piu'). */
    fun indexOf(id: Int): Int = IDS.indexOf(id)

    val SAY = arrayOf(
        arrayOf("Un salto alla volta", "Cra cra!", "Gonfio la gola, poi la sgonfio"),
        arrayOf("Si cresce piano piano", "Una foglia al giorno", "Con la calma fiorisco"),
        arrayOf("Prrr...", "Fusa in arrivo", "Mi acciambello qui con te"),
        arrayOf("Mi gonfio, poi mi sgonfio", "Niente spine, promesso", "Blub blub"),
        arrayOf("Basta una piccola luce", "Ti scaldo un po'?", "Resto accesa per te"),
        arrayOf("Io, far paura? Macché!", "Ci sono, anche in silenzio", "Fluttuare rilassa molto"),
        arrayOf("Tanti denti, zero morsi", "Nuoto piano, respiro piano", "Un giro al largo?"),
        arrayOf("Un morso di bambù?", "Una capriola? Dopo", "Morbido fuori e anche dentro"),
        arrayOf("Brillo piano per te", "Un desiderio? Respira", "Anche di giorno sono qui"),
        arrayOf("Anch'io ho le mie fasi", "Luce piccola, notte calma", "Cresco e calo, come il respiro"),
        arrayOf("Un abbraccio?", "Foglioline e pisolini", "Resto qui, tu respira"),
        arrayOf("Piano piano si arriva", "Nessuna fretta", "La mia casa è qui con me")
    )

    private val MC_INK = 0xFF141A2C.toInt()
    private val WHITE = 0xFFFFFFFF.toInt()
    private val MC_WHITE = WHITE
    private val MC_PINK = 0xFFF9A8C0.toInt()
    private val SHADOW = 0xFF8A94A8.toInt()
    private val SH = 0xFF221854.toInt()
    private val SIDES = intArrayOf(-1, 1)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()
    private val path = Path()
    private lateinit var cv: Canvas                                                                // la tela su cui si sta disegnando (solo thread principale)

    private fun sinf(x: Float) = sin(x)
    private fun cosf(x: Float) = cos(x)
    private fun fabsf(x: Float) = abs(x)
    private fun floorf(x: Float) = floor(x)
    private fun powf(x: Float, y: Float) = x.pow(y)
    private fun constrain(v: Float, a: Float, b: Float) = v.coerceIn(a, b)
    private fun mcMix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(sh: Int): Int { val x = (a shr sh) and 0xFF; val y = (b shr sh) and 0xFF; return ((x + (y - x) * k).toInt() and 0xFF) shl sh }
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    // ---- Stile pixel: si disegna su 40x40 quadretti senza sfumature, poi si ingrandisce. Stesse regole di mascot.h
    const val PX = 40
    private const val PX_EVERY = 0.1f                                                              // 10 disegni al secondo: l'effetto e' voluto
    private var pix = false
    private var pxDone = false
    private var pxSmall = false                                                                    // faccia piccola: occhi sempre 2x3
    private var pxLid = MC_INK                                                                     // colore degli occhi chiusi
    private val px = IntArray(PX * PX)                                                             // 0 = vuoto
    private val pxOld = IntArray(PX * PX)
    private val near = Paint().apply { isFilterBitmap = false; isAntiAlias = false; isDither = false }
    private const val K = PX / 120f
    private fun pxR(v: Float) = floor(v + 0.5f).toInt()
    private fun pxSet(x: Int, y: Int, c: Int) { if (x in 0 until PX && y in 0 until PX) px[y * PX + x] = c }
    private fun pxRect(x: Int, y: Int, w: Int, h: Int, c: Int) { for (j in 0 until h) for (i in 0 until w) pxSet(x + i, y + j, c) }
    private fun pxFilled(x: Int, y: Int) = x in 0 until PX && y in 0 until PX && px[y * PX + x] != 0
    private fun pxBlush(x: Int, y: Int, c: Int) { for (i in x..x + 1) if (pxFilled(i, y) && pxFilled(i - 1, y) && pxFilled(i + 1, y)) pxSet(i, y, c) }
    private fun pxMix(a: Int, b: Int, al: Int) = mcMix(a, b, al / 255f)
    private fun pxTone(c: Int, y: Int): Int {
        if (mcFlat(c)) return c
        val v = (((y / K) - mcG0) / (mcG1 - mcG0)).coerceIn(0f, 1f) * 2 - 1
        return if (v < -0.5f) mcTone(c, -0.8f) else if (v > 0.9f) mcTone(c, 0.85f) else if (v > 0.62f) mcTone(c, 0.42f) else c
    }
    private val cross = FloatArray(16)
    private val cover = FloatArray(PX)
    /** Poligono: 4 sotto-righe per riga; un quadretto si colora se e' coperto almeno a meta'. */
    private fun pxPoly(p: FloatArray, n: Int, c: Int, al: Int = 255, shade: Boolean = true) {
        var lo = 1e6f; var hi = -1e6f
        for (i in 0 until n) { lo = min(lo, p[2 * i + 1]); hi = max(hi, p[2 * i + 1]) }
        for (y in max(0, floor(lo * K).toInt()) until min(PX, ceil(hi * K).toInt())) {
            cover.fill(0f)
            for (q in 0..3) {
                val yy = (y + 0.125f + 0.25f * q) / K; var k = 0; var j = n - 1
                for (i in 0 until n) {
                    val ya = p[2 * i + 1]; val yb = p[2 * j + 1]
                    if ((ya <= yy) != (yb <= yy) && k < 16) {
                        val x = (p[2 * i] + (p[2 * j] - p[2 * i]) * (yy - ya) / (yb - ya)) * K
                        var z = k++; while (z > 0 && cross[z - 1] > x) { cross[z] = cross[z - 1]; z-- }; cross[z] = x
                    }
                    j = i
                }
                var i = 0
                while (i + 1 < k) { pxSpan(cross[i], cross[i + 1]); i += 2 }
            }
            pxRow(y, c, al, shade)
        }
    }
    private fun pxSpan(l: Float, r: Float) { for (x in max(0, floor(l).toInt()) until min(PX, ceil(r).toInt())) cover[x] += max(0f, min(r, x + 1f) - max(l, x.toFloat())) }
    private fun pxRow(y: Int, c: Int, al: Int, shade: Boolean) {
        val f = if (shade) pxTone(c, y) else c
        for (x in 0 until PX) if (cover[x] >= 1.995f) px[y * PX + x] = if (al == 255) f else if (px[y * PX + x] == 0) 0 else pxMix(px[y * PX + x], f, al)
    }
    private fun pxOval(x: Float, y: Float, rx: Float, ry: Float, c: Int, al: Int = 255, shade: Boolean = true) {
        for (p in max(0, floor((y - ry) * K).toInt()) until min(PX, ceil((y + ry) * K).toInt())) {
            cover.fill(0f)
            for (q in 0..3) { val d = ((p + 0.125f + 0.25f * q) / K - y) / ry; val e = 1 - d * d; if (e > 0) { val h = rx * sqrt(e); pxSpan((x - h) * K, (x + h) * K) } }
            pxRow(p, c, al, shade)
        }
    }
    private fun pxLine(x0: Float, y0: Float, x1: Float, y1: Float, w: Float, c: Int) {
        if (w * K < 1.3f) {                                                                        // tratto sottile: un quadretto esatto
            if (w < 1) return
            val a = x0 * K; val b = y0 * K; val d = x1 * K - a; val e = y1 * K - b; val n = ceil(max(abs(d), abs(e))).toInt()
            for (i in 0..n) { val u = if (n > 0) i / n.toFloat() else 0f; pxSet(floor(a + d * u).toInt(), floor(b + e * u).toInt(), c) }
            return
        }
        val r = w / 2; val l = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
        if (l > 0.01f) { val nx = -(y1 - y0) / l * r; val ny = (x1 - x0) / l * r; pxPoly(floatArrayOf(x0 + nx, y0 + ny, x1 + nx, y1 + ny, x1 - nx, y1 - ny, x0 - nx, y0 - ny), 4, c) }
        mcC(x0, y0, r, c); mcC(x1, y1, r, c)
    }
    /** Contorno scuro di un quadretto, del colore della parte che tocca. Cio' che si disegna dopo (baffi, scintille) resta senza. */
    private fun mcOutline() {
        if (!pix) return
        fun bg(c: Int) = c == 0 || c == SHADOW_PX
        for (y in 0 until PX - 1) for (x in 2 until PX - 2) {                                      // un quadretto solo sopra una riga larga e' una sbavatura
            val q = y * PX + x
            if (!bg(px[q]) && bg(px[q - 1]) && bg(px[q + 1]) && (-2..2).all { !bg(px[q + PX + it]) }) px[q] = 0
        }
        px.copyInto(pxOld)
        for (y in 0 until PX) for (x in 0 until PX) {
            if (!bg(pxOld[y * PX + x])) continue
            val c = when {
                y + 1 < PX && !bg(pxOld[(y + 1) * PX + x]) -> pxOld[(y + 1) * PX + x]
                x > 0 && !bg(pxOld[y * PX + x - 1]) -> pxOld[y * PX + x - 1]
                x + 1 < PX && !bg(pxOld[y * PX + x + 1]) -> pxOld[y * PX + x + 1]
                y > 0 && !bg(pxOld[(y - 1) * PX + x]) -> pxOld[(y - 1) * PX + x]
                else -> continue
            }
            px[y * PX + x] = pxMix(c, 0xFF1E1A3E.toInt(), 185)
        }
        pxDone = true
    }
    private val SHADOW_PX = 0xFFC4CDDE.toInt()

    // ---- Volume: la luce viene dall'alto, il colore dipende dall'altezza nella fascia mcG0..mcG1
    private var mcG0 = 10f
    private var mcG1 = 105f
    private fun mcFlat(c: Int) = c == MC_INK || c == WHITE
    /** v -1 = in luce, +1 = in ombra; le tinte calde scuriscono verso l'arancio, le altre verso il blu. */
    private fun mcTone(c: Int, v: Float): Int {
        var r = ((c shr 16) and 0xFF).toFloat(); var g = ((c shr 8) and 0xFF).toFloat(); var b = (c and 0xFF).toFloat(); val warm = r > b + 12
        if (v < 0) { val k = -v * 0.26f * (r + g + b) / 765f; r += (255 - r) * k; g += (255 - g) * k; b += (255 - b) * k * (if (warm) 0.6f else 1f) }
        else { r *= 1 - v * (if (warm) 0.10f else 0.27f); g *= 1 - v * (if (warm) 0.24f else 0.21f); b *= 1 - v * (if (warm) 0.22f else 0.09f) }
        return (0xFF shl 24) or (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
    }
    private val STOPS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
    private val shaders = HashMap<Long, LinearGradient>()                                          // gli stessi tornano a ogni respiro: non ricrearli ogni volta
    private fun shade(c: Int): LinearGradient {
        val a = (mcG0 * 2).roundToInt(); val b = max((mcG1 * 2).roundToInt(), a + 1)
        val key = (c.toLong() shl 32) or ((a + 2000).toLong() shl 16) or (b + 2000).toLong()
        if (shaders.size > 600) shaders.clear()
        return shaders.getOrPut(key) {
            LinearGradient(0f, a / 2f, 0f, b / 2f, intArrayOf(mcTone(c, -1f), mcTone(c, -0.375f), c, mcTone(c, 0.375f), mcTone(c, 1f)), STOPS, Shader.TileMode.CLAMP)
        }
    }
    private fun ink(p: Paint, c: Int) { p.color = c; p.shader = if (mcFlat(c)) null else shade(c) }

    private fun mcSoft(x: Float, y: Float, rx: Float, ry: Float, c: Int, al: Float) {
        if (pix) { if (al >= 32) pxOval(x, y, rx, ry, c, if (al < 40) 95 else if (al < 80) 80 else al.toInt(), false); return }
        fill.shader = null; fill.color = (c and 0xFFFFFF) or (al.toInt() shl 24); rect.set(x - rx, y - ry, x + rx, y + ry); cv.drawOval(rect, fill)
    }
    private fun mcE(x: Float, y: Float, rx: Float, ry: Float, c: Int) {
        if (pix && c == SHADOW) { pxOval(x, y, rx, max(ry, 4f), SHADOW_PX, shade = false); return }
        if (pix && c == MC_PINK && rx < 6) { if (rx > 1.5f) pxBlush(pxR(x * K - 1), pxR(y * K - 0.5f), c); return }
        if (c == SHADOW) { for (i in 0..1) mcSoft(x, y, rx * (1.1f - 0.22f * i), ry * (1.2f - 0.35f * i), c, 48f); return }
        if (c == MC_PINK && rx < 6) { mcSoft(x, y, rx * 1.35f, ry * 1.35f, c, 90f); mcSoft(x, y, rx * 0.95f, ry * 0.95f, c, 190f); return }
        val flat = mcFlat(c); val g0 = mcG0; val g1 = mcG1; val big = rx >= 20 && ry >= 17
        if (!flat && (big || (rx != ry && ry >= 3.5f))) { mcG0 = y - ry; mcG1 = y + ry }            // i cerchi in fila (code, steli) tengono la fascia del corpo
        if (pix) { if (rx * K >= 0.3f && ry * K >= 0.3f) pxOval(x, y, rx, ry, c, shade = rx >= 2 && ry >= 2) }
        else { ink(fill, c); rect.set(x - rx, y - ry, x + rx, y + ry); cv.drawOval(rect, fill) }
        if (!big) { mcG0 = g0; mcG1 = g1 }
        if (!flat && rx >= 28 && ry >= 20 && ry < 40) mcSoft(x - rx * 0.36f, y - ry * 0.66f, rx * 0.34f, ry * 0.16f, WHITE, 62f)
    }
    private fun mcC(x: Float, y: Float, r: Float, c: Int) = mcE(x, y, r, r, c)
    private fun mcL(x0: Float, y0: Float, x1: Float, y1: Float, w: Float, c: Int) { if (pix) { pxLine(x0, y0, x1, y1, w, c); return }; ink(line, c); line.strokeWidth = w; cv.drawLine(x0, y0, x1, y1, line) }
    private fun mcR(x: Float, y: Float, w: Float, h: Float, r: Float, c: Int) { if (pix) { pxRoundRect(x, y, w, h, r, c); return }; ink(fill, c); rect.set(x, y, x + w, y + h); cv.drawRoundRect(rect, r, r, fill) }
    private fun pxRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, c: Int) {
        for (p in max(0, floor(y * K).toInt()) until min(PX, ceil((y + h) * K).toInt())) {
            cover.fill(0f)
            for (q in 0..3) {
                val yy = (p + 0.125f + 0.25f * q) / K; if (yy < y || yy > y + h) continue
                val d = if (yy < y + r) y + r - yy else if (yy > y + h - r) yy - (y + h - r) else 0f
                val e = if (d > 0) r - sqrt(max(0f, r * r - d * d)) else 0f; pxSpan((x + e) * K, (x + w - e) * K)
            }
            pxRow(p, c, 255, false)
        }
    }
    private fun ring(x: Float, y: Float, r: Float, w: Float) { line.shader = null; line.color = 0xFF38BDF8.toInt(); line.strokeWidth = w; rect.set(x - r, y - r, x + r, y + r); cv.drawOval(rect, line) }
    /** Arco: angoli in multipli di pi greco, in senso orario da destra. */
    private fun mcA(x: Float, y: Float, r: Float, a0: Float, a1: Float, w: Float, c: Int) {
        ink(line, c); line.strokeWidth = w; rect.set(x - r, y - r, x + r, y + r); cv.drawArc(rect, a0 * 180f, (a1 - a0) * 180f, false, line)
    }
    private fun POLY(c: Int, vararg p: Float) {
        if (pix) { pxPoly(p, p.size / 2, c); return }
        path.reset(); path.moveTo(p[0], p[1]); for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1]); path.close()
        ink(fill, c); cv.drawPath(path, fill)
    }
    private fun mcT(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, c: Int) = POLY(c, x0, y0, x1, y1, x2, y2)

    // ---- Sagome curve: curva chiusa morbida che passa per i punti (Catmull-Rom, qui come Bezier). band = la luce segue questa forma
    private fun mcBlob(p: FloatArray, n: Int, c: Int, band: Boolean = true) {
        if (pix) { pxBlob(p, n, c, band); return }
        var lo = 1e6f; var hi = -1e6f
        path.reset(); path.moveTo(p[0], p[1])
        for (i in 0 until n) {
            val a = 2 * ((i + n - 1) % n); val b = 2 * i; val d = 2 * ((i + 1) % n); val e = 2 * ((i + 2) % n)
            path.cubicTo(p[b] + (p[d] - p[a]) / 6, p[b + 1] + (p[d + 1] - p[a + 1]) / 6, p[d] - (p[e] - p[b]) / 6, p[d + 1] - (p[e + 1] - p[b + 1]) / 6, p[d], p[d + 1])
            lo = min(lo, p[b + 1]); hi = max(hi, p[b + 1])
        }
        path.close()
        val g0 = mcG0; val g1 = mcG1; mcG0 = lo; mcG1 = hi
        ink(fill, c); cv.drawPath(path, fill)
        if (!band) { mcG0 = g0; mcG1 = g1 }
    }
    private fun pxBlob(p: FloatArray, n: Int, c: Int, band: Boolean) {
        val st = if (n > 22) 4 else 6; val q = FloatArray(n * st * 2); var m = 0
        for (i in 0 until n) {
            val a = 2 * ((i + n - 1) % n); val b = 2 * i; val d = 2 * ((i + 1) % n); val e = 2 * ((i + 2) % n)
            for (k in 0 until st) { val u = k / st.toFloat(); val u2 = u * u; val u3 = u2 * u
                for (z in 0..1) q[m++] = 0.5f * (2 * p[b + z] + (p[d + z] - p[a + z]) * u + (2 * p[a + z] - 5 * p[b + z] + 4 * p[d + z] - p[e + z]) * u2 + (3 * p[b + z] - p[a + z] - 3 * p[d + z] + p[e + z]) * u3) }
        }
        val g0 = mcG0; val g1 = mcG1; var lo = 1e6f; var hi = -1e6f
        for (i in 1 until m step 2) { lo = min(lo, q[i]); hi = max(hi, q[i]) }
        mcG0 = lo; mcG1 = hi; pxPoly(q, m / 2, c); if (!band) { mcG0 = g0; mcG1 = g1 }
    }
    private fun BLOB(c: Int, vararg p: Float) = mcBlob(p, p.size / 2, c, false)
    private fun BANDBLOB(c: Int, vararg p: Float) = mcBlob(p, p.size / 2, c)
    /** Forma simmetrica: meta' destra dall'alto in basso come (distanza dal centro, y); primo e ultimo punto sull'asse. */
    private fun SYM(cx: Float, c: Int, vararg h: Float) {
        val n = h.size / 2; val p = FloatArray((2 * n - 2) * 2); var m = 0
        for (i in 0 until n) { p[m++] = cx + h[2 * i]; p[m++] = h[2 * i + 1] }
        for (i in n - 2 downTo 1) { p[m++] = cx - h[2 * i]; p[m++] = h[2 * i + 1] }
        mcBlob(p, m / 2, c)
    }
    /** Arto che si assottiglia: da (x0,y0) spesso w0 a (x1,y1) spesso w1, piegato di k. */
    private fun mcLimb(x0: Float, y0: Float, x1: Float, y1: Float, a0: Float, a1: Float, k: Float, c: Int) {
        val l = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0)); val dx = (x1 - x0) / l; val dy = (y1 - y0) / l; val nx = -dy; val ny = dx
        val mx = (x0 + x1) / 2 + nx * k; val my = (y0 + y1) / 2 + ny * k; val wm = (a0 + a1) * 0.26f; val w0 = a0 / 2; val w1 = a1 / 2
        BLOB(c, x0 - dx * w0, y0 - dy * w0, x0 + nx * w0, y0 + ny * w0, mx + nx * wm, my + ny * wm, x1 + nx * w1, y1 + ny * w1, x1 + dx * w1, y1 + dy * w1, x1 - nx * w1, y1 - ny * w1, mx - nx * wm, my - ny * wm, x0 - nx * w0, y0 - ny * w0)
    }
    /** Foglia a punta con nervatura: base, punta, larghezza, curvatura. */
    private fun mcLeaf(x0: Float, y0: Float, x1: Float, y1: Float, w: Float, k: Float, c: Int, v: Int) {
        val dx = x1 - x0; val dy = y1 - y0; val l = sqrt(dx * dx + dy * dy); val nx = -dy / l; val ny = dx / l
        fun px(u: Float, o: Float) = x0 + dx * u + nx * (k * 4 * u * (1 - u) + o)
        fun py(u: Float, o: Float) = y0 + dy * u + ny * (k * 4 * u * (1 - u) + o)
        val q = w * 0.85f
        BLOB(c, px(0f, 0f), py(0f, 0f), px(0.3f, w), py(0.3f, w), px(0.65f, q), py(0.65f, q), px(0.97f, 0.6f), py(0.97f, 0.6f), px(1f, 0f), py(1f, 0f), px(0.65f, -q), py(0.65f, -q), px(0.3f, -w), py(0.3f, -w), px(0.03f, -0.5f), py(0.03f, -0.5f))
        mcL(px(0.06f, 0f), py(0.06f, 0f), px(0.45f, 0f), py(0.45f, 0f), 1.3f, v); mcL(px(0.45f, 0f), py(0.45f, 0f), px(0.8f, 0f), py(0.8f, 0f), 1.1f, v)
    }

    /** Il tempo riparte da 0 ogni LOOP secondi (200 pi greco): con velocita' multiple di 0.01 rad/s non si nota. */
    const val LOOP = 628.31853f
    class Pose {
        internal var t = -1f; internal var b = 0f; internal var late = 0f; internal var s = 0f     // late = respiro in ritardo (code, pinne, foglie)
        internal var calm = 0f; internal var worry = 0f; internal var talk = 0f
        internal var sp = 0f                                                                       // integrale di s: velocita' variabile senza salti
        private var s2 = 0f; private var calm2 = 0f; private var worry2 = 0f; private var talk2 = 0f   // intermedi: il cambio parte piano e si ferma piano
        private var isCalm = false; private var isWorry = false

        internal fun to(b1: Float, s1: Float, t1: Float, talking: Boolean) {
            var dt = t1 - t; if (dt < 0 && t >= 0) dt += LOOP
            val snap = t < 0 || dt > 0.6f
            dt = min(dt, 0.2f); t = t1
            fun f(v: Float, want: Float, tau: Float) = if (snap) want else v + (want - v) * (1 - exp(-dt / tau))
            b = f(b, b1, 0.08f); late = f(late, b1, 0.30f); s2 = f(s2, s1, 0.21f); s = f(s, s2, 0.21f)
            isCalm = s1 < (if (isCalm) 0.38f else 0.35f); isWorry = s1 > (if (isWorry) 0.62f else 0.65f)
            calm2 = f(calm2, if (isCalm) 1f else 0f, 0.09f); calm = f(calm, calm2, 0.09f)
            worry2 = f(worry2, if (isWorry) 1f else 0f, 0.10f); worry = f(worry, worry2, 0.10f)
            talk2 = f(talk2, if (talking) 1f else 0f, 0.05f); talk = f(talk, talk2, 0.05f)
            sp = (sp + s * max(dt, 0f)) % LOOP
        }
    }
    private var mp = Pose()                                                                        // quella della vista che si sta disegnando
    private fun mcLerp(a: Float, b: Float, k: Float) = a + (b - a) * k
    private fun mcEase(v: Float): Float { val k = v.coerceIn(0f, 1f); return k * k * (3 - 2 * k) }
    /** Palpebra 0..1: si chiude in fretta, si riapre piu' piano, a intervalli irregolari. */
    private fun mcBlink(t: Float): Float {
        val p = LOOP / 170; val n = (t / p).toInt()
        var u = t - n * p - 0.3f - 2.4f * ((n * 37) % 100) / 100f
        if (n % 5 == 2 && u > 0.30f) u -= 0.30f
        return if (u <= 0 || u >= 0.26f) 0f else if (u < 0.08f) mcEase(u / 0.08f) else 1 - mcEase((u - 0.11f) / 0.15f)
    }
    private fun mcSyl(t: Float) = (0.5f - 0.5f * cos(t * 17)) * (0.75f + 0.25f * sin(t * 5.3f))
    /** Linea curva: d = freccia (positiva = sorriso), d2 = doppia curva da gatto. */
    private fun mcCurve(x: Float, y: Float, hw: Float, d: Float, d2: Float, w: Float, c: Int) {
        if (pix) {
            val n = if (d2 != 0f) 12 else 8; var ax = 0f; var ay = 0f
            for (i in 0..n) { val u = 2f * i / n - 1; val v = 2 * abs(u) - 1; val qx = x + hw * u; val qy = y + d * (1 - u * u) + d2 * (1 - v * v); if (i > 0) mcL(ax, ay, qx, qy, w, c); ax = qx; ay = qy }
            return
        }
        path.reset()
        for (i in 0..24) {
            val u = i / 12f - 1; val v = 2 * abs(u) - 1; val qx = x + hw * u; val qy = y + d * (1 - u * u) + d2 * (1 - v * v)
            if (i == 0) path.moveTo(qx, qy) else path.lineTo(qx, qy)
        }
        ink(line, c); line.strokeWidth = w; cv.drawPath(path, line)
    }
    /** Un occhio: aperto, si schiaccia fino a una linea, poi la linea si incurva. Ritorna l'apertura. */
    private fun mcEye(x: Float, y: Float, rx: Float, ry: Float, r: Float, w: Float, t: Float): Float {
        val o = (1 - mp.calm) * (1 - mcBlink(t)); val hw = 0.95f * r; val q = 0.3f
        if (pix) {                                                                                 // occhio a mano: 2x3, 3x4 o 4x4 con un riflesso; chiuso = archetto
            val n = if (rx < 4.35f || pxSmall) 2 else if (rx < 6.5f) 3 else 4; val h = if (n == 4) 4 else n + 1; val ex = pxR(x * K - n * 0.5f); val ey = pxR(y * K - h * 0.5f)
            if (o > q) {
                val a = pxR(h * (o - q) / (1 - q)).coerceIn(1, h); pxRect(ex, ey + (h - a + 1) / 2, n, a, MC_INK)
                if (a == h) { pxSet(ex, ey, WHITE); if (n > 2) pxRect(ex + 1, ey + h - 1, n - 2, 1, 0xFF6C7ECE.toInt()) }
            } else {
                val l = if (n < 3) 4 else if (n % 2 == 1) n + 2 else n; val a = if (n < 3 || n % 2 == 1) ex - 1 else ex; val y0 = ey + h / 2
                pxSet(a, y0, pxLid); pxSet(a + l - 1, y0, pxLid); pxRect(a + 1, y0 + 1, l - 2, 1, pxLid)
            }
            return 0f
        }
        if (o > q) {
            val k = (o - q) / (1 - q)
            mcE(x, y + 1.5f * (1 - k), mcLerp(hw + w * 0.5f, rx, mcEase(k * 2)), mcLerp(w * 0.5f, ry, k), MC_INK)
            return k
        }
        val k = 1 - o / q
        mcCurve(x, mcLerp(y + 1.5f, y + 0.31f * r, k), hw, 0.69f * r * k, 0f, w, MC_INK)
        return 0f
    }
    private fun mcGlint(x: Float, y: Float, r: Float, k: Float) { if (k > 0.25f) mcE(x, y, r * mcEase(k * 1.5f), r * k, WHITE) }
    private fun mcIris(x: Float, y: Float, r: Float, k: Float) {
        if (k > 0.3f) { mcSoft(x, y + r * 0.42f * k, r * 0.66f, r * 0.46f * k, 0xFF6C7ECE.toInt(), 150f); mcSoft(x + r * 0.05f, y + r * 0.62f * k, r * 0.4f, r * 0.24f * k, 0xFFB0C4FF.toInt(), 170f) }
    }
    private fun mcEyes(x: Float, y: Float, d: Float, s: Float, t: Float, r0: Float = 3f) {
        val r = r0 * 1.16f + s * 1.5f
        for (i in SIDES) {
            val ex = x + i * d; val k = mcEye(ex, y, r, r * 1.08f, 4f, 2.2f, t)
            mcIris(ex, y, r, k); mcGlint(ex - r * 0.32f, y - r * 0.38f * k, r * 0.36f, k); mcGlint(ex + r * 0.4f, y + r * 0.1f * k, r * 0.16f, k)
        }
    }
    /** Bocca: da serena (0) a preoccupata (1); parlando diventa un ovale che si apre a sillabe, centrato su yt. */
    private fun mcMouth(x: Float, y0: Float, hw0: Float, d0: Float, d2: Float, y1: Float, hw1: Float, d1: Float, yt: Float, w: Float, t: Float) {
        val k = mp.worry; val e = mp.talk
        if (pix) {                                                                                 // bocca a mano, simmetrica attorno al centro
            val cx = pxR(x * K)
            if (e > 0.5f) { pxRect(cx - 1, pxR(yt * K - 0.5f), 2, 1 + pxR(1.6f * mcSyl(t)), MC_INK); return }
            val w2 = k > 0.5f; val hw = if (w2) hw1 else hw0; val d = if (w2) d1 else d0; val my = pxR((if (w2) y1 else y0) * K - 0.5f)
            val n = if (!w2 && d2 > 0) 2 else max(2, pxR(hw * K)); val dp = max(1, pxR(abs(d) * K)); var last = 0
            for (i in n - 1 downTo 0) {
                val u = (i + 0.5f) / n; var q = if (n == 2) (if (i == 0) 1 else 0) else pxR(dp * (1 - u * u)); if (d < 0) q = -q
                var a = if (i == n - 1) q else last; if (a < q) a++ else if (a > q) a--
                for (z in min(a, q)..max(a, q)) { pxSet(cx + i, my + z, MC_INK); pxSet(cx - 1 - i, my + z, MC_INK) }
                last = q
            }
            return
        }
        if (e < 0.97f) mcCurve(x, mcLerp(mcLerp(y0, y1, k), yt, e), mcLerp(mcLerp(hw0, hw1, k), 2.1f, e), mcLerp(d0, d1, k) * (1 - e), d2 * (1 - k) * (1 - e), w, MC_INK)
        if (e > 0.03f) mcE(x, yt, 3.2f * mcEase(e * 1.5f), e * (1.2f + 2.6f * mcSyl(t)), MC_INK)
    }
    private fun mcFace(x: Float, y0: Float, d0: Float, s: Float, t: Float, cheek: Int) {
        val k = mp.worry; val g = 1 - k
        val y = if (pix) y0 - 3 else y0; val d = if (pix) max(d0, 11f) else d0                     // occhi e bocca non si devono toccare
        if (pix) {
            pxSmall = true; mcEyes(x, y, d, s, t); pxSmall = false
            if (k > 0.5f) for (i in SIDES) { val a = pxR((x + i * d) * K - 0.5f); val yb = pxR(y * K - 1.5f) - 3; pxSet(a - i, yb, MC_INK); pxSet(a, yb + 1, MC_INK) }
            mcMouth(x, y + 12, 4f, 2.5f, 0f, y + 15, 3.6f, -2.2f, y + 13, 2.2f, t)
            if (g > 0.5f) for (i in SIDES) pxBlush(pxR((x + i * (d + 6)) * K - 1), pxR((y + 9) * K - 0.5f), cheek)
            return
        }
        mcEyes(x, y, d, s, t)
        if (k > 0.05f) for (i in SIDES) mcL(x + i * (d + 0.5f + 3.5f * k), y - 7.5f + 1.5f * k, x + i * (d + 0.5f - 3.5f * k), y - 7.5f - 1.5f * k, 2 * k, MC_INK)
        mcMouth(x, y + 7, 4f, 2.5f, 0f, y + 10.2f, 3.6f, -2.2f, y + 8, 2.2f, t)
        if (g > 0.05f) for (i in SIDES) { mcSoft(x + i * (d + 6), y + 6, 4.7f * g, 3 * g, cheek, 90f); mcSoft(x + i * (d + 6), y + 6, 3.3f * g, 2.1f * g, cheek, 190f) }
    }

    /** Disegno a quadretti di una vista: si rifa' 10 volte al secondo. */
    class Pixels { internal val bmp: Bitmap = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888); internal var at = -1f; internal var who = -1; internal var talk = false }

    /** Come draw, a quadretti; occupa la stessa griglia 120x120. */
    fun drawPixel(c: Canvas, which: Int, pose: Pose, px1: Pixels, breath: Float, stress: Float, t: Float, talk: Boolean) {
        if (px1.who != which || px1.at < 0 || t < px1.at || t - px1.at >= PX_EVERY || px1.talk != talk) {
            px1.who = which; px1.at = t; px1.talk = talk
            px.fill(0); pix = true; pxDone = false
            try { draw(c, which, pose, breath, stress, t, talk); if (!pxDone) mcOutline() } finally { pix = false; pxSmall = false; pxLid = MC_INK }
            px1.bmp.setPixels(px, 0, PX, 0, 0, PX, PX)
        }
        rect.set(0f, 0f, 120f, 120f); c.drawBitmap(px1.bmp, null, rect, near)
    }

    fun draw(c: Canvas, which: Int, pose: Pose, breath: Float, stress: Float, t: Float, talk: Boolean) {
        cv = c; mp = pose; mcG0 = 10f; mcG1 = 105f
        pose.to(breath.coerceIn(0f, 1f), stress.coerceIn(0f, 1f), t, talk)
        val b = pose.b; val s = pose.s
        when (which) {
            1 -> mcGermoglio(b, s, t)
            2 -> mcGattino(b, s, t)
            3 -> mcPesce(b, s, t)
            4 -> mcFiammella(b, s, t)
            5 -> mcFantasmino(b, s, t)
            6 -> mcSqualo(b, s, t)
            7 -> mcPanda(b, s, t)
            8 -> mcStella(b, s, t)
            9 -> mcLuna(b, s, t)
            10 -> mcKoala(b, s, t)
            11 -> mcTartaruga(b, s, t)
            else -> mcRana(b, s, t)
        }
    }

    private fun mcChin(x: Float, y: Float, rx: Float) { mcSoft(x, y, rx, 5f, SH, 34f); mcSoft(x, y - 1f, rx * 0.8f, 3.5f, SH, 30f); }

    private fun mcRana(b: Float, s: Float, t: Float) {
        val c = mcMix(0xFF56CE74.toInt(), 0xFF74A872.toInt(), s); val d = mcMix(0xFF38A85C.toInt(), 0xFF54885A.toInt(), s); val l = 0xFFDEF8BA.toInt()
        val hy = 52f - 1.5f * mp.late; val w = 2f * b
        mcE(60f, 107f, 40f, 4f, SHADOW)
        for (i in SIDES) {   // cosce raccolte e piedi con le dita
            BLOB(d, 60f + i * 20f, 82f, 60f + i * 34f, 78f, 60f + i * 42f, 88f, 60f + i * 40f, 101f, 60f + i * 26f, 105f, 60f + i * 17f, 96f)
            for (k in 0 until 3) mcC(60f + i * (30f + k * 6.5f), 105f - (if (k == 2) 1f else 0f), 3.8f, d)
        }
        SYM(60f, c, 0f, 64f, 18f, 68f, 24f + w, 84f, 23f + w, 99f, 12f, 106f, 0f, 107f)
        mcE(60f, 86f + b, 13f + 8f * b, 12f + 6f * b, l)
        for (i in SIDES) { mcLimb(60f + i * (21f + w), 79f, 60f + i * 17f, 102f, 9f, 7f, i * 2.5f, c); for (k in -1..1) mcC(60f + i * 17f + k * 4.2f, 105f, 2.9f, c) }
        mcChin(60f, 74f, 17f)
        SYM(60f, c, 0f, hy - 14f, 9f, hy - 16f, 14f, hy - 27f, 24f, hy - 32f, 34f, hy - 26f, 35f, hy - 13f, 42f, hy + 2f, 38f, hy + 16f, 22f, hy + 24f, 0f, hy + 26f)
        for (i in SIDES) { mcC(60f + i * 24f, hy - 19f, 9f, MC_WHITE); mcC(60f + i * 3f, hy - 1f, 0.9f, d); mcE(60f + i * 32f, hy + 7f, 4.5f, 2.8f, MC_PINK) }
        mcEyes(60f, hy - 18f, 23.5f, s, t, 4.2f)
        mcMouth(60f, hy + 5f, 17f, 9.5f, 0f, hy + 13f, 6f, -3f, hy + 11f, 2.4f, t)
    }
    private fun mcGermoglio(b: Float, s: Float, t: Float) {
        val pot = 0xFFE8825C.toInt(); val rim = 0xFFF8A074.toInt(); val g = mcMix(0xFF60D074.toInt(), 0xFFA4AC5E.toInt(), s); val g2 = mcMix(0xFF34A054.toInt(), 0xFF7A8446.toInt(), s)
        val H = 26f + 12f * b; val tip = 60f - H; val x = 60f + s * 10f + sinf(t * 1.1f - 0.5f) * 2.6f; val mx = 60f + s * 3f + sinf(t * 1.1f); val my = 62f - H * 0.42f; val L = 27f + 8f * mp.late; val dr = s * 16f - 6f * mp.late
        mcE(60f, 109f, 30f, 4f, SHADOW)
        mcL(60f, 68f, mx, my, 4.5f, g2); mcL(mx, my, x, tip + 3f, 4f, g2)
        for (i in SIDES) { val w = sinf(t * 1.1f - 0.9f + i * 0.5f) * 2f; mcLeaf(mx, my + 1f, mx + i * L, my - 9f + dr + w, 8.5f, i * (-7f - 2f * b), g, g2) }
        val fl = constrain((0.42f - s) / 0.2f, 0.0f, 1.0f)
        if (fl < 1f) {
            val pk = mcMix(0xFFFC96C3.toInt(), 0xFFD696AA.toInt(), s); val r = 6f + 1.5f * b
            BLOB(pk, x, tip - 12f - 3f * b, x + r * 0.75f, tip - 5f, x + r, tip + 1f, x, tip + 6f, x - r, tip + 1f, x - r * 0.75f, tip - 5f)
            for (i in SIDES) mcLeaf(x, tip + 7f, x + i * (r + 1f), tip - 2f, 2.6f, i * 2f, g2, g2)
        }
        if (fl > 0f) {
            for (i in 0 until 5) { val a = -1.5708f + i * 1.256637f + sinf(t * 0.5f) * 0.1f; val R = (14f + 3f * b) * (0.35f + 0.65f * fl); val ca = cosf(a); val sa = sinf(a); val w = R * 0.46f
                BLOB(0xFFFEA8CE.toInt(), x + ca * 2f, tip + sa * 2f, x + ca * R * 0.55f - sa * w, tip + sa * R * 0.55f + ca * w, x + ca * R * 0.95f - sa * w * 0.6f, tip + sa * R * 0.95f + ca * w * 0.6f, x + ca * R * 0.95f + sa * w * 0.6f, tip + sa * R * 0.95f - ca * w * 0.6f, x + ca * R * 0.55f + sa * w, tip + sa * R * 0.55f - ca * w) }
            mcC(x, tip, (4.8f + b) * fl, 0xFFFDD450.toInt())
        }
        mcE(60f, 107f, 23f, 3.6f, rim)
        SYM(60f, pot, 0f, 68f, 24f, 69f, 28f, 80f, 26f, 94f, 18f, 105f, 0f, 107f)
        mcSoft(60f, 76f, 25f, 3f, 0xFF6E2828.toInt(), 60f)
        mcR(30f, 63f, 60f, 11f, 5.5f, rim)
        mcFace(60f, 86f, 11f, s, t, 0xFFFFB096.toInt())
    }
    private fun mcTail(x0: Float, y0: Float, ph: Float, w: Float, c: Int, d: Int) {   // coda a S che si arriccia in punta
        for (i in 0..22) { val u = i / 22.0f; val x = x0 + 27f * sinf(u * 2.3f) + 5.5f * u * sinf(ph - 1.6f * u) - 3f * u * u; val y = y0 - 46f * u * u + 6f * u * u * u; mcC(x, y, w * (1f - 0.18f * u), if (i > 16) d else c) }
    }
    private fun mcGattino(b: Float, s: Float, t: Float) {
        val c = mcMix(0xFFFCB664.toInt(), 0xFFD0A074.toInt(), s); val d = mcMix(0xFFE28A3C.toInt(), 0xFFB47E54.toInt(), s); val w = 0xFFFFF4E2.toInt()
        val hy = 48f - 2.5f * mp.late; val e = 9f * mp.worry; val q = 3f * b
        mcE(60f, 107f, 34f, 4f, SHADOW); mcG0 = 40f; mcG1 = 108f
        mcTail(76f, 100f, t * 1.3f + mp.sp * 5f, 4.2f + 2f * mp.worry, c, d)
        SYM(60f, c, 0f, 62f, 14f, 66f, 21f + q, 80f, 29f + q, 96f, 23f, 106f, 0f, 107f)
        SYM(60f, w, 0f, 68f, 9f + q * 0.6f, 72f, 11f + q, 82f, 6f, 90f, 0f, 95f)
        for (i in SIDES) {
            mcCurve(60f + i * (20f + q), 92f, 6f, -5f, 0f, 1.5f, d)   // coscia
            mcLimb(60f + i * 8f, 84f, 60f + i * 8.5f, 102f, 9f, 9.5f, 0f, c); mcE(60f + i * 9f, 104f, 7f, 4.2f, w); mcL(60f + i * 9f - 2f, 104f, 60f + i * 9f - 2f, 106f, 0.9f, d); mcL(60f + i * 9f + 2f, 104f, 60f + i * 9f + 2f, 106f, 0.9f, d)
        }
        mcChin(60f, 72f, 13f)
        val ex = 27f + e * 0.9f; val ey = hy - 35f + e * 0.95f
        SYM(60f, c, 0f, hy - 20f, 11f, hy - 21f, 17f, hy - 27f + e * 0.25f, ex - 2f, ey, ex + 2f, ey + 1f, 32f + e * 0.2f, hy - 15f, 36f, hy + 4f, 30f, hy + 17f, 16f, hy + 23f, 0f, hy + 24f)
        for (i in SIDES) BLOB(MC_PINK, 60f + i * 18f, hy - 20f + e * 0.4f, 60f + i * (ex - 1f), ey + 7f, 60f + i * 29f, hy - 14f + e * 0.3f)
        BLOB(d, 60f, hy - 21f, 62.2f, hy - 19f, 60f, hy - 9f, 57.8f, hy - 19f); for (i in SIDES) BLOB(d, 60f + i * 8f, hy - 21f, 60f + i * 10.5f, hy - 19f, 60f + i * 7f, hy - 12f, 60f + i * 6f, hy - 19f)
        for (i in SIDES) mcE(60f + i * 6f, hy + 13f, 7.5f, 6f, w)
        mcEyes(60f, hy + 2f, 16f, s, t, 3.8f); BLOB(0xFFF0788A.toInt(), 56.8f, hy + 7f, 63.2f, hy + 7f, 60f, hy + 10.5f)
        mcMouth(60f, hy + 11.5f, 6.5f, 0f, 2.8f, hy + 15f, 3f, -1.6f, hy + 15f, 1.9f, t)
        mcOutline()
        for (i in SIDES) { mcE(60f + i * 25f, hy + 11f, 4f, 2.5f, MC_PINK); mcL(60f + i * 29f, hy + 6f, 60f + i * 42f, hy + 3f, 1.1f, d); mcL(60f + i * 29f, hy + 10f, 60f + i * 42f, hy + 11f, 1.1f, d) }
    }
    private fun mcPesce(b: Float, s: Float, t: Float) {
        val r = 24f + 12f * b; val rx = r * 1.08f; val sp = 5f + 8f * s; val wg = sinf(t * 2.2f + mp.sp * 4f) * 3f; val X = 56f
        val c = 0xFFFDC430.toInt(); val d = 0xFFF0961A.toInt(); val w = 0xFFFFF6DA.toInt()
        val tx = X + rx - 3f   // coda a ventaglio
        BLOB(d, tx, 57f, tx + 9f, 50f + wg * 0.5f, tx + 18f, 45f + wg, tx + 20f, 51f + wg, tx + 16f, 56f + wg, tx + 20f, 61f + wg, tx + 20f, 69f + wg, tx + 17f, 72f + wg, tx + 8f, 67f + wg * 0.5f, tx, 64f)
        BLOB(d, X - 9f, 62f - r, X - 1f, 52f - r + 2f, X + 9f, 50f - r + wg * 0.3f, X + 8f, 56f - r, X + 13f, 64f - r)   // pinna sul dorso
        for (i in 0 until 13) { val a = i / 13.0f * 6.28318f + 0.5f; val ca = cosf(a); val sa = sinf(a); val n = 3.6f; if (ca > 0.9f || sa < -0.93f) continue
            BLOB(d, X + ca * rx * 0.94f - sa * n, 60f + sa * r * 0.94f + ca * n, X + ca * (rx + sp) - sa * 0.7f, 60f + sa * (r + sp) + ca * 0.7f, X + ca * (rx + sp) + sa * 0.7f, 60f + sa * (r + sp) - ca * 0.7f, X + ca * rx * 0.94f + sa * n, 60f + sa * r * 0.94f - ca * n) }
        mcE(X, 60f, rx, r, c)
        BLOB(w, X - rx * 0.93f, 60f + r * 0.22f, X - rx * 0.45f, 60f + r * 0.3f, X, 60f + r * 0.42f, X + rx * 0.5f, 60f + r * 0.3f, X + rx * 0.9f, 60f + r * 0.25f, X + rx * 0.66f, 60f + r * 0.72f, X, 60f + r * 0.97f, X - rx * 0.66f, 60f + r * 0.72f)
        for (i in 0 until 3) mcE(X + rx * (0.25f + i * 0.2f), 60f - r * (0.62f - i * 0.12f), 2.6f - i * 0.4f, 2f - i * 0.3f, d)
        val f = sinf(t * 2.2f - 0.8f) * 3f; BLOB(d, X + rx * 0.5f, 62f, X + rx * 0.5f + 9f, 58f + f, X + rx * 0.5f + 13f, 64f + f, X + rx * 0.5f + 8f, 69f + f, X + rx * 0.5f, 68f)   // pinna laterale
        mcFace(X - 6f, 55f, 11f, s, t, 0xFFFB923C.toInt())
        mcOutline()
        for (i in 0 until 3) {
            val u0 = t * 1.71f / 6.283185f + i / 3.0f; val u = u0 - floorf(u0)
            val q = (2.0f + i * 0.8f) * mcEase(u * 5f) * mcEase((1f - u) * 5f); val x = 22f - i * 3f + 1.5f * sinf(u * 9f + i); val y = 46f - 35f * u
            if (pix) { if (q > 0.9f) { val z = if (q > 2.3f) 2 else 1; pxRect(pxR(x * K), pxR(y * K), z, z, 0xFF7DD3FC.toInt()) }; continue }
            if (q > 0.5f) ring(x, y, q - 0.6f, 1.2f)
        }
    }
    private fun mcFiammella(b: Float, s: Float, t: Float) {
        val h = 0.86f + 0.24f * b + 0.012f * sinf(t * 4.3f); val ph = t * 3f + mp.sp * 12f; val a = 1.5f + s * 4.5f; val B = 101f
        fun f(lag: Float) = a * (0.75f * sinf(ph - lag) + 0.25f * sinf(ph * 2f - lag + 1f))
        mcE(60f, 109f, 32f, 4f, SHADOW)
        val lg = 0xFF926242.toInt(); val l2 = 0xFFDEB282.toInt()   // due legnetti incrociati
        mcL(40f, 99f, 78f, 107f, 8f, lg); mcC(79f, 107f, 2.6f, l2); mcL(80f, 99f, 42f, 107f, 8f, mcTone(lg, 0.2f)); mcC(41f, 107f, 2.6f, l2)
        val C = intArrayOf(0xFFFA7022.toInt(), 0xFFFDB82C.toInt(), 0xFFFFEEB0.toInt()); val K = floatArrayOf(1f, 0.76f, 0.52f)
        for (i in 0 until 3) {
            val k = K[i]; val H = 82f * h * k; val W = 31f * k; val e = f(0.9f - 0.45f * i); val l = if (i < 2) 1f else 0f   // fiamma con due lingue laterali
            BLOB(C[i], 61f + e, B - H, 64f + e * 0.7f + W * 0.1f, B - H * 0.84f, 60f + W * 0.52f, B - H * 0.66f, 60f + W * (0.8f + 0.1f * l) + e * 0.5f, B - H * (0.52f + 0.1f * l), 60f + W * 0.98f, B - H * 0.34f, 60f + W * 0.86f, B - H * 0.12f, 60f + W * 0.45f, B,
                      60f - W * 0.45f, B, 60f - W * 0.88f, B - H * 0.13f, 60f - W * 0.96f, B - H * 0.3f, 60f - W * (0.82f + 0.1f * l) + e * 0.5f, B - H * (0.44f + 0.08f * l), 60f - W * 0.58f, B - H * 0.5f, 60f - W * 0.3f + e * 0.3f, B - H * 0.72f, 57f + e * 0.8f, B - H * 0.9f)
        }
        mcFace(60f, 82f, 10f, s, t, 0xFFFB7185.toInt())
    }
    private fun mcFantasmino(b: Float, s: Float, t: Float) {
        val y = 18f - 14f * b; val yl = 18f - 14f * mp.late; val x = 60f + sinf(t * 0.8f) * 1.5f + sinf(t * 16f) * 1.1f * mp.worry; val xl = 60f + sinf(t * 0.8f - 0.7f) * 3.5f
        val c = mcMix(0xFFBEC8EE.toInt(), 0xFF8C98C8.toInt(), s)
        val am = (y + yl) / 2f + 3f * sinf(t * 1.6f) - 4f * b
        mcE(60f, 109f, 20f - 5f * b, 3f, SHADOW)
        val p = FloatArray(80); var n = 0; fun P(px: Float, py: Float) { p[n++] = px; p[n++] = py }   // lenzuolo unico: testa, manine, orlo a onde
        P(x, 17f + y); P(x + 17f, 21f + y); P(x + 26f, 35f + y); P(x + 27f, 48f + y); P(x + 35f, 47f + am); P(x + 40f, 51f + am); P(x + 37f, 58f + am); P(x + 29f, 63f + am)
        for (i in 0 until 4) {   // quattro lobi tondi
            val X = xl + 22.5f - i * 15f; val Y = 84f + yl + 1.8f * sinf(t * 2.4f - i * 1.3f) - (if (i == 0 || i == 3) 2f else 0f)
            P(X + 5.8f, Y); P(X, Y + 5f); P(X - 5.8f, Y); if (i < 3) P(X - 7.5f, Y - 5f)
        }
        P(x - 29f, 63f + am); P(x - 37f, 58f + am); P(x - 40f, 51f + am); P(x - 35f, 47f + am); P(x - 27f, 48f + y); P(x - 26f, 35f + y); P(x - 17f, 21f + y)
        mcBlob(p, n / 2, c)
        mcSoft(x - 11f, 27f + y, 6f, 4f, WHITE, 90f)
        mcFace(x, 45f + y, 11f, s, t, MC_PINK)
    }
    private fun mcSqualo(b: Float, s: Float, t: Float) {
        val c = mcMix(0xFF70B4EA.toInt(), 0xFF8AA0B8.toInt(), s); val d = mcMix(0xFF4E8ECC.toInt(), 0xFF6A809A.toInt(), s); val w = 0xFFDAE8F8.toInt()
        val ph = t * 1.6f + mp.sp * 5f; val tl = sinf(ph) * 2.5f; val tt = sinf(ph - 0.8f) * 3.2f; val q = 4f * b; val y = 66f - 4f * b; val ey = y - 6f + tl; val top = y - 25f - q
        mcE(56f, 109f, 32f - 4f * b, 3.5f, SHADOW)
        BLOB(d, 90f, ey - 1f, 98f, ey - 9f, 105f, ey - 25f + tt, 110f, ey - 29f + tt, 111f, ey - 20f + tt, 105f, ey - 2f, 109f, ey + 10f + tt, 107f, ey + 16f + tt, 102f, ey + 13f + tt, 97f, ey + 6f)   // coda a falce
        BLOB(d, 44f, top + 9f, 51f, top - 5f, 62f, top - 17f, 69f, top - 19f, 69f, top - 12f, 67f, top - 2f, 74f, top + 12f)   // pinna sul dorso
        BLOB(d, 78f, y + 8f, 84f, y + 9f, 91f, y + 17f + tl, 86f, y + 18f + tl, 79f, y + 14f)   // pinnetta dietro
        BANDBLOB(c, 7f, y - 1f, 11f, y - 11f, 24f, y - 21f - q * 0.6f, 42f, top, 62f, top + 4f, 80f, y - 13f + tl * 0.4f, 95f, ey - 4f, 96f, ey + 4f, 82f, y + 8f + tl * 0.4f, 64f, y + 19f + q * 0.6f, 42f, y + 24f + q, 22f, y + 18f + q * 0.5f, 10f, y + 8f);
        BLOB(w, 9f, y + 4f, 22f, y + 5f, 42f, y + 8f, 62f, y + 9f, 79f, y + 8f + tl * 0.4f, 64f, y + 18f + q * 0.6f, 42f, y + 23f + q, 22f, y + 17f + q * 0.5f, 11f, y + 9f)   // pancia chiara fino alla coda
        if (pix) for (k in 0 until 2) pxRect(pxR((60f + k * 6f) * K), pxR((y - 7f) * K), 1, 3, d)
        else for (k in 0 until 3) mcA(64f + k * 5f, y - 4f, 6f, 0.8f, 1.2f, 1.6f, d)
        val f = sinf(ph - 1.2f) * 2.5f - 5f * mp.late; BLOB(d, 50f, y + 6f, 62f, y + 6f, 70f, y + 14f + f * 0.5f, 76f, y + 26f + f, 70f, y + 26f + f, 60f, y + 20f + f * 0.5f, 52f, y + 13f)
        val ox = 34f; val oy = y - 6f
        val k = mcEye(ox, oy, 5.6f + s, 6.6f + s, 5.5f, 2.6f, t); val g = 1f - mp.worry
        mcIris(ox, oy, 6.2f, k); mcGlint(ox - 1.8f, oy - 2.4f * k, 2.3f, k); mcGlint(ox + 2f, oy + 2.4f * k, 1.1f, k)
        if (g < 0.95f) mcL(ox - 0.5f - 4.5f * (1f - g), oy - 11f - (1f - g), ox - 0.5f + 4.5f * (1f - g), oy - 11f + (1f - g), 2f * (1f - g), MC_INK)
        val m = y + 6f; val z0 = g * mcLerp(1f, 0.25f + 0.9f * mcSyl(t), mp.talk); val hx = 0.5f + 0.5f * g; val mx = 25f
        if (z0 > 0.06f) {
            POLY(0xFF963250.toInt(), mx - 8.5f * hx, m, mx + 8.5f * hx, m, mx + 7f * hx, m + 4.5f * z0, mx + 3f * hx, m + 7.6f * z0, mx - 2f * hx, m + 7.6f * z0, mx - 6.5f * hx, m + 4.5f * z0)
            mcE(mx + 0.5f, m + 6f * z0, 3.6f * hx, 1.6f * z0, 0xFFFA8296.toInt())
            val z = 3.6f * (if (z0 < 1f) z0 else 1f); mcT(mx - 6.5f * hx, m, mx - 2f * hx, m, mx - 4.3f * hx, m + z, MC_WHITE); mcT(mx + 2f * hx, m, mx + 6.5f * hx, m, mx + 4.2f * hx, m + z, MC_WHITE)
        }
        mcCurve(mx, mcLerp(y + 12f, m, g), mcLerp(4f, 8f, g), -2.5f * (1f - g), 0f, mcLerp(2.2f, 1.5f, g), MC_INK)
        if (g > 0.5f && !pix) mcL(mx + 8f, m, mx + 8f + 2.5f * (2f * g - 1f), m - 2.6f * (2f * g - 1f), 1.5f, MC_INK)
        if (mp.talk * (1f - g) > 0.03f) mcE(mx, y + 11f, 3.4f, mp.talk * (1f - g) * (1.2f + 2.6f * mcSyl(t)), MC_INK)
        if (g > 0.05f) mcE(45f, y + 4f, 4.4f * g, 2.8f * g, MC_PINK)
    }
    private fun mcSole(x: Float, y: Float, r: Float, c: Int, p: Int) { mcE(x, y, r, r * 0.96f, c); mcE(x, y + r * 0.22f, r * 0.46f, r * 0.38f, p); for (k in -1..1) mcC(x + k * r * 0.45f, y - r * (if (k != 0) 0.34f else 0.5f), r * 0.17f, p) }   // zampa vista da sotto
    private fun mcPanda(b: Float, s: Float, t: Float) {
        val w = mcMix(0xFFE0E6F3.toInt(), 0xFFC8CEDC.toInt(), s * 0.7f); val k = 0xFF40445A.toInt(); val p = 0xFFD6AAB8.toInt(); val g = 0xFF70C86E.toInt(); val g2 = 0xFF409C52.toInt()
        val hy = 46f - 2.5f * mp.late; val hx = 60f + sinf(t * 0.9f) * 1.2f; val q = 4f * mp.worry; val sw = sinf(t * 1.1f - 0.6f) * 3f; val v = 4f * b
        mcE(60f, 107f, 36f, 4f, SHADOW)
        SYM(60f, w, 0f, 62f, 17f, 66f, 27f + v, 82f, 30f + v, 96f, 22f, 106f, 0f, 108f)
        SYM(60f, k, 0f, 64f, 17f, 66f, 25f + v * 0.7f, 76f, 15f, 81f, 0f, 82f)   // fascia scura sulle spalle
        mcL(91f, 104f, 93f + sw * 0.5f, 74f, 4.6f, g); mcL(93f + sw * 0.5f, 74f, 95f + sw, 50f, 4f, g); mcL(90.5f + sw * 0.5f, 77f, 95.3f + sw * 0.5f, 77f, 1.5f, g2)
        mcLeaf(95f + sw, 52f, 108f + sw * 1.6f, 42f, 3.4f, 1.5f, g, g2); mcLeaf(95f + sw, 54f, 84f + sw * 1.6f, 41f, 3.2f, -1.5f, g, g2); mcLeaf(94f + sw * 0.8f, 62f, 108f + sw * 1.4f, 60f, 3f, 1.5f, g, g2)
        mcLimb(39f - v * 0.6f, 74f, 47f - v * 0.4f, 91f, 13f, 11f, 3f, k); mcLimb(81f + v * 0.6f, 74f, 92f + sw * 0.3f, 85f, 13f, 11f, -3f, k)
        for (i in SIDES) mcSole(60f + i * 21f, 99f, 10f, k, p)
        mcChin(60f, 69f, 14f)
        for (i in SIDES) { val ex = hx + i * (25f + q * 0.6f); val ey = hy - 19f + q + 0.8f * sinf(t * 0.9f - 0.8f) * i; mcC(ex, ey, 10f, k); mcC(ex - i * 0.8f, ey + 1.5f, 5f, 0xFF68647E.toInt()) }
        SYM(hx, w, 0f, hy - 26f, 14f, hy - 23.5f, 27f, hy - 12f, 35f, hy + 5f, 31f, hy + 17f, 17f, hy + 24f, 0f, hy + 25f)
        for (i in SIDES) { BLOB(if (pix) 0xFF606480.toInt() else k, hx + i * 7f, hy - 1f, hx + i * 12f, hy - 8f, hx + i * 20f, hy - 6f, hx + i * 26f, hy + 5f, hx + i * 24f, hy + 13f, hx + i * 15f, hy + 11f); if (!pix) mcC(hx + i * 15f, hy + 1f, 6.6f, MC_WHITE) }
        pxLid = WHITE; mcEyes(hx, hy + 1f, if (pix) 16.5f else 15f, s, t, 3.8f); pxLid = MC_INK
        if (pix) pxRect(pxR(hx * K) - 1, pxR((hy + 8.5f) * K - 0.5f), 2, 1, MC_INK)   // naso piccolo, staccato dalla bocca
        else BLOB(MC_INK, hx - 4f, hy + 9.5f, hx, hy + 8.5f, hx + 4f, hy + 9.5f, hx, hy + 13f)
        mcMouth(hx, hy + (if (pix) 15.5f else 14.5f), 5.5f, 0f, 2.6f, hy + 18.3f, 3f, -1.6f, hy + 18f, 1.9f, t)
        for (i in SIDES) mcE(hx + i * 27f, hy + 16f, 3.4f, 2.2f, MC_PINK)
    }
    private fun mcStella(b: Float, s: Float, t: Float) {
        val c = mcMix(0xFFFFD454.toInt(), 0xFFD0C08E.toInt(), s); val d = mcMix(0xFFF2AA34.toInt(), 0xFFAE9C76.toInt(), s)
        val cy = 61f - 3f * b + 1.5f * sinf(t * 0.8f); val rock = sinf(t * 0.7f) * 0.07f; val p = FloatArray(40); val q = FloatArray(40); var n = 0
        for (i in 0 until 5) {   // punte paffute: due punti in cima, uno in gola
            val wv = sinf(t * 1.3f - i * 1.2f); val a = -1.5708f + i * 1.256637f + rock + 0.05f * wv; val r = 41f + 7f * b + 1.2f * wv - 3f * mp.worry; val g = a + 0.628319f; val r2 = 26f + 5f * b
            val A = floatArrayOf(a - 0.17f, a, a + 0.17f, g); val R = floatArrayOf(r * 0.93f, r, r * 0.93f, r2)
            for (k in 0 until 4) { p[n++] = 60f + cosf(A[k]) * R[k]; p[n++] = cy + sinf(A[k]) * R[k] }
        }
        for (i in 0 until n) q[i] = p[i] + (if (i % 2 == 1) 3.5f else 0f)
        mcE(60f, 112f, 20f - 4f * b, 3f, SHADOW)
        mcBlob(q, n / 2, d); mcBlob(p, n / 2, c)
        mcSoft(53f, cy - 20f - 3f * b, 4f, 2.6f, WHITE, 150f); mcSoft(48.5f, cy - 14f - 2f * b, 1.6f, 1.3f, WHITE, 150f)
        mcFace(60f, cy + 2f, 11.5f, s, t, 0xFFFB9264.toInt())
        mcOutline()
        val px = floatArrayOf(13f, 107f, 104f); val py = floatArrayOf(28f, 22f, 98f)
        for (i in 0 until 3) {
            val k = 0.5f + 0.5f * sinf(t * (0.9f + 0.2f * i) + i * 2.1f); val r = 6f * mcEase(k); val e = r * 0.24f; if (r < 0.8f) continue
            POLY(c, px[i], py[i] - r, px[i] + e, py[i] - e, px[i] + r, py[i], px[i] + e, py[i] + e, px[i], py[i] + r, px[i] - e, py[i] + e, px[i] - r, py[i], px[i] - e, py[i] - e)
        }
    }
    private fun mcLuna(b: Float, s: Float, t: Float) {
        val c = mcMix(0xFFFDEAA0.toInt(), 0xFFC0C2D0.toInt(), s); val d = mcMix(0xFFEACC78.toInt(), 0xFFA2A6BA.toInt(), s); val cap = mcMix(0xFF7A86E0.toInt(), 0xFF7076A0.toInt(), s); val w = 0xFFCCD4F0.toInt()
        val k = 1f + 0.15f * b; val tl = -0.10f + sinf(t * 0.8f) * 0.05f; val cx = 72f; val cy = 62f - 2f * b + sinf(t * 0.8f - 0.5f); val R = 27f * k
        mcE(60f, 111f, 24f - 4f * b, 3f, SHADOW)
        val p = FloatArray(60); val q = FloatArray(60); var n = 0; val N = 13   // falce paffuta con la punta in basso affilata
        fun A(i: Int) = 3.14159f + tl + (i / N.toFloat() - 0.5f) * 4.5f
        fun W(i: Int) = (0.8f + 19.5f * powf(sinf(0.02f + i / N.toFloat() * 3.1f), 0.85f)) * k
        val E = 10   // la punta in alto sta sotto il berretto
        for (i in 0..E) { p[n++] = cx + cosf(A(i)) * (R + W(i)); p[n++] = cy + sinf(A(i)) * (R + W(i)) }
        for (i in E downTo 0) { p[n++] = cx + cosf(A(i)) * (R - W(i)); p[n++] = cy + sinf(A(i)) * (R - W(i)) }
        for (i in 0 until n) q[i] = p[i] + (if (i % 2 == 1) 3f else 0f)
        mcBlob(q, n / 2, d); mcBlob(p, n / 2, c)
        mcE(cx + cosf(2.5f) * R, cy + sinf(2.5f) * (R + 8f), 3.6f * k, 2.8f * k, d); mcC(cx + cosf(1.95f) * R, cy + sinf(1.95f) * R, 2.6f * k, d); mcC(cx + cosf(2.2f) * (R + 8f), cy + sinf(2.2f) * (R + 9f), 1.7f * k, d)
    // berretto da notte: la punta ricade e il pompon dondola
        val a = 4.25f + tl; val ro = R + 20f * k; val ri = R - 17.5f * k; val Ox = cx + cosf(a) * ro; val Oy = cy + sinf(a) * ro; val Ix = cx + cosf(a + 0.25f) * ri; val Iy = cy + sinf(a + 0.25f) * ri; val sg = sinf(t * 1.1f - 0.9f) * (4f + 2f * mp.worry); val Tx = cx + 32f + sg; val Ty = cy - 6f * k
        BLOB(cap, Ox, Oy, (Ox + cx) / 2f + 6f, Oy - 9f * k, cx + 12f, cy - 45f * k, cx + 27f + sg * 0.3f, cy - 33f * k, Tx + 3f, Ty - 6f, Tx, Ty, Tx - 5f, Ty - 9f, cx + 15f + sg * 0.2f, cy - 24f * k, Ix + 5f, Iy - 1f)
        mcL(Ox, Oy, Ix, Iy, 8.5f, w); mcC(Tx, Ty + 2f, 5.5f, w)
        mcFace(cx - R * 1.0f, cy + 3f, 9f, s, t, 0xFFFAAA8C.toInt())
    }
    private fun mcKoala(b: Float, s: Float, t: Float) {
        val c = mcMix(0xFFA4B2CC.toInt(), 0xFF9096A6.toInt(), s); val d = mcMix(0xFF8290AE.toInt(), 0xFF747A8C.toInt(), s); val w = 0xFFDEE6F3.toInt(); val n = 0xFF42465C.toInt()
        val hy = 48f - 2.5f * mp.late; val hx = 60f + sinf(t * 0.8f) * 1.2f; val q = 5f * mp.worry; val v = 4f * b
        mcE(60f, 107f, 34f, 4f, SHADOW)
        SYM(60f, c, 0f, 64f, 15f, 68f, 23f + v, 82f, 27f + v, 96f, 20f, 106f, 0f, 108f)
        SYM(60f, w, 0f, 70f, 11f + v * 0.5f, 74f, 15f + v, 87f, 10f, 99f, 0f, 102f)
        for (i in SIDES) { mcLimb(60f + i * (21f + v * 0.7f), 76f, 60f + i * (11f + v * 0.5f), 90f, 11f, 9f, -i * 3f, d); mcSole(60f + i * 19f, 100f, 9f, d, 0xFFE8BAC8.toInt()) }
        mcChin(60f, 71f, 13f)
        for (i in SIDES) {   // orecchie tonde con il pelo che spunta sotto
            val ex = hx + i * (31f + 0.5f * q) + sinf(t * 0.8f - 0.7f) * 0.8f; val ey = hy - 12f + q + 1.2f * sinf(t * 1.6f - 0.5f) + 3f * (mp.late - b)
            BLOB(c, ex - i * 12f, ey - 9f, ex - i * 2f, ey - 16f, ex + i * 10f, ey - 12f, ex + i * 16f, ey - 1f, ex + i * 17f, ey + 8f, ex + i * 12f, ey + 7f, ex + i * 11f, ey + 14f, ex + i * 6f, ey + 11f, ex + i * 2f, ey + 17f, ex - i * 3f, ey + 12f, ex - i * 12f, ey + 10f)
            BLOB(0xFFF8C4D4.toInt(), ex - i * 8f, ey - 5f, ex, ey - 10f, ex + i * 8f, ey - 6f, ex + i * 10f, ey + 2f, ex + i * 5f, ey + 4f, ex + i * 2f, ey + 9f, ex - i * 8f, ey + 6f)
        }
        SYM(hx, c, 0f, hy - 24f, 4f, hy - 28f, 6f, hy - 24.5f, 17f, hy - 21f, 27f, hy - 10f, 32f, hy + 6f, 28f, hy + 17f, 15f, hy + 24f, 0f, hy + 25f)
        mcEyes(hx, hy + 1f, 17f, s, t, 3.8f)
        BLOB(n, hx, hy - 6f, hx + 5f, hy - 3f, hx + 6.5f, hy + 6f, hx + 5f, hy + 12f, hx, hy + 14f, hx - 5f, hy + 12f, hx - 6.5f, hy + 6f, hx - 5f, hy - 3f); mcSoft(hx - 2f, hy - 1f, 1.7f, 2.6f, WHITE, 110f)
        mcMouth(hx, hy + (if (pix) 18.5f else 16.5f), 4.5f, 2.6f, 0f, hy + 20f, 3.2f, -1.8f, hy + 18.5f, 2f, t)
        for (i in SIDES) mcE(hx + i * 23f, hy + 11f, 3.8f, 2.4f, MC_PINK)
    }
    private fun mcTartaruga(b: Float, s: Float, t: Float) {
        val c = mcMix(0xFF96D676.toInt(), 0xFF9CB482.toInt(), s); val d = mcMix(0xFF6EB25C.toInt(), 0xFF789268.toInt(), s)
        val g = mcMix(0xFF3E947A.toInt(), 0xFF5E8076.toInt(), s); val g2 = mcMix(0xFF70C49C.toInt(), 0xFF84A696.toInt(), s); val r = 0xFFF6DC9E.toInt()
        val H = 42f + 10f * b; val hx = 30f - 3f * mp.late + 7f * mp.worry + sinf(t * 0.8f); val hy = 54f - 5f * mp.late + 6f * mp.worry; val st = sinf(t * 1.1f) * 1.2f; val X = 73f; val B = 92f; val e = b
        mcE(64f, 109f, 42f, 4f, SHADOW)
        BLOB(d, 100f, 88f, 108f, 91f, 117f, 98f + sinf(t * 1.4f - 0.6f) * 3f, 109f, 98f, 100f, 97f)   // codina
        for (i in 0 until 2) BLOB(d, 51f + i * 34f, 90f, 65f + i * 34f, 90f, 66f + i * 34f, 104f, 60f + i * 34f, 107f, 53f + i * 34f, 106f)
        BLOB(c, 58f, 78f, 60f, 94f, 44f, 96f, 32f, 84f, hx - 6f, hy + 8f, hx + 12f, hy)   // collo che esce dal guscio
        BLOB(r, 37f - e, 90f, X - 8f, 86f, 107f + e, 89f, 109f + e, 95f, 98f, 99f, X, 100f, 48f, 99f, 37f - e, 96f)   // piastrone
        BANDBLOB(g, 36f - e, 92f, 38f - e, 78f, 47f, B - H * 0.78f, X - 7f, B - H, X + 9f, B - H * 0.98f, 98f, B - H * 0.7f, 107f + e, 76f, 110f + e, 91f, X, 94f);
        val u = B - H * 0.55f; val hh = H * 0.24f   // scaglie esagonali
        POLY(g2, X - 7f, u - hh, X + 7f, u - hh, X + 14f, u, X + 7f, u + hh, X - 7f, u + hh, X - 14f, u);
        for (i in SIDES) {
            POLY(g2, X + i * 18f, u - hh * 0.2f, X + i * 23f, u - hh * 0.85f, X + i * 29f, u + hh * 0.3f, X + i * 31f, u + hh * 1.5f, X + i * 12f, u + hh * 1.25f);
        }
        POLY(g2, X - 8f, u + hh * 1.35f, X + 8f, u + hh * 1.35f, X + 11f, 90f, X - 11f, 90f);
        for (i in 0 until 2) { val x = 47f + i * 49f + (if (i > 0) -st else st); BLOB(c, x - 8f, 92f, x + 7f, 91f, x + 9f, 103f, x + 4f, 107f, x - 8f, 107f, x - 11f, 102f); for (k in 0 until 2) mcL(x - 7f + k * 4.5f, 104f, x - 7f + k * 4.5f, 106.5f, 1f, d) }
        BLOB(c, hx, hy - 20f, hx + 13f, hy - 16f, hx + 20f, hy - 2f, hx + 16f, hy + 12f, hx, hy + 18f, hx - 16f, hy + 13f, hx - 21f, hy, hx - 14f, hy - 15f)
        mcSoft(hx - 6f, hy - 13f, 5f, 2.4f, WHITE, 100f)
        mcFace(hx - 2f, hy, 9f, s, t, 0xFFF8A08C.toInt())
    }
}
