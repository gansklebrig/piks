package de.gansklebrig.piks

/**
 * Beruhigt verwackelte Videos: misst zwischen aufeinanderfolgenden kleinen Graubildern, wie sich die Kamera bewegt hat (Verschiebung, Drehung, Maßstab),
 * glättet den Weg und liefert je Bild die Korrektur. Reine Rechnung ohne Android-Klassen.
 */
class Ruhe(private val w: Int, private val h: Int) {
    /** Verschiebung in Anteilen der langen Seite, Drehung im Bogenmaß */
    class Korrektur(val zeit: LongArray, val x: FloatArray, val y: FloatArray, val a: FloatArray, val zoom: Float, val vorher: Float, val nachher: Float) {
        fun stelle(us: Long): Int { val i = java.util.Arrays.binarySearch(zeit, us); if (i >= 0) return i; val j = -i - 1; return if (j >= zeit.size) zeit.size - 1 else if (j == 0) 0 else if (us - zeit[j - 1] < zeit[j] - us) j - 1 else j }
    }
    private class Bild(val w: Int, val h: Int, val p: FloatArray)
    private var vor: List<Bild>? = null; private val zeiten = ArrayList<Long>(); private val px = ArrayList<Double>(); private val py = ArrayList<Double>(); private val pa = ArrayList<Double>(); private var sx = 0.0; private var sy = 0.0; private var sa = 0.0
    private val lang = maxOf(w, h).toDouble(); var unsicher = 0; private set

    fun dazu(us: Long, grau: ByteArray) {
        var b = Bild(w, h, FloatArray(w * h) { (grau[it].toInt() and 255).toFloat() }); val l = arrayListOf(b); while (l.size < 4 && minOf(b.w, b.h) >= 40) { val v = b; b = Bild(v.w / 2, v.h / 2, FloatArray((v.w / 2) * (v.h / 2)) { val x = it % (v.w / 2) * 2; val y = it / (v.w / 2) * 2; (v.p[y * v.w + x] + v.p[y * v.w + x + 1] + v.p[(y + 1) * v.w + x] + v.p[(y + 1) * v.w + x + 1]) / 4 }); l += b }
        val a = vor; if (a != null) { val m = bewegung(a, l); if (m != null) { sx += m[0] / lang; sy += m[1] / lang; sa += m[2] } else unsicher++ }
        zeiten += us; px += sx; py += sy; pa += sa; vor = l
    }
    private fun probe(b: Bild, x: Float, y: Float): Float { val i = x.toInt(); val j = y.toInt(); if (x < 0 || y < 0 || i >= b.w - 1 || j >= b.h - 1) return Float.NaN; val fx = x - i; val fy = y - j; val k = j * b.w + i; return (b.p[k] * (1 - fx) + b.p[k + 1] * fx) * (1 - fy) + (b.p[k + b.w] * (1 - fx) + b.p[k + b.w + 1] * fx) * fy }
    /** Bewegung des Bildinhalts von [a] nach [b]: dx, dy um die Bildmitte (Punkte), Winkel */
    private fun bewegung(a: List<Bild>, b: List<Bild>): DoubleArray? {
        val v = a[0]; val punkte = ArrayList<FloatArray>(); val nx = 14; val ny = maxOf(5, 14 * h / w).coerceAtMost(14)
        for (j in 0 until ny) for (i in 0 until nx) { // je Feld die Stelle mit den deutlichsten Ecken
            val x0 = 6 + (w - 12) * i / nx; val x1 = 6 + (w - 12) * (i + 1) / nx; val y0 = 6 + (h - 12) * j / ny; val y1 = 6 + (h - 12) * (j + 1) / ny; var best = 40f; var bx = -1; var by = 0; var y = y0; while (y < y1) { var x = x0; while (x < x1) { var gxx = 0f; var gyy = 0f; var gxy = 0f; for (q in -2..2) for (r in -2..2) { val k = (y + q) * w + x + r; val gx = v.p[k + 1] - v.p[k - 1]; val gy = v.p[k + w] - v.p[k - w]; gxx += gx * gx; gyy += gy * gy; gxy += gx * gy }; val e = (gxx + gyy) / 2 - Math.sqrt(((gxx - gyy) * (gxx - gyy) / 4 + gxy * gxy).toDouble()).toFloat(); if (e > best) { best = e; bx = x; by = y }; x += 2 }; y += 2 }
            if (bx >= 0) punkte += floatArrayOf(bx.toFloat(), by.toFloat()) }
        if (punkte.size < 8) return null
        val paare = ArrayList<DoubleArray>()
        for (p in punkte) { var ux = 0f; var uy = 0f; var ok = true
            for (s in a.indices.reversed()) { val f = 1f / (1 shl s); val x = p[0] * f; val y = p[1] * f; val A = a[s]; val B = b[s]; ux *= if (s == a.size - 1) 1f else 2f; uy *= if (s == a.size - 1) 1f else 2f; val r = 5
                var gxx = 0f; var gyy = 0f; var gxy = 0f; val n = (2 * r + 1) * (2 * r + 1); val gx = FloatArray(n); val gy = FloatArray(n); val i0 = FloatArray(n); var k = 0
                for (q in -r..r) for (o in -r..r) { val c = probe(A, x + o, y + q); val l = probe(A, x + o - 1, y + q); val re = probe(A, x + o + 1, y + q); val ob = probe(A, x + o, y + q - 1); val un = probe(A, x + o, y + q + 1); if (!c.isNaN() && !l.isNaN() && !re.isNaN() && !ob.isNaN() && !un.isNaN()) { gx[k] = (re - l) / 2; gy[k] = (un - ob) / 2; i0[k] = c; gxx += gx[k] * gx[k]; gyy += gy[k] * gy[k]; gxy += gx[k] * gy[k] } else i0[k] = Float.NaN; k++ }
                val det = gxx * gyy - gxy * gxy; if (det < 1f) { if (s == 0) ok = false; continue }
                for (it in 0 until 8) { var bx = 0f; var by = 0f; var m = 0; k = 0; for (q in -r..r) for (o in -r..r) { if (!i0[k].isNaN()) { val z = probe(B, x + o + ux, y + q + uy); if (!z.isNaN()) { val d = i0[k] - z; bx += d * gx[k]; by += d * gy[k]; m++ } }; k++ }; if (m < n / 2) { ok = s != 0; break }; val dx = (gyy * bx - gxy * by) / det; val dy = (gxx * by - gxy * bx) / det; ux += dx; uy += dy; if (dx * dx + dy * dy < .0004f) break }
                if (Math.abs(ux) > A.w / 3f || Math.abs(uy) > A.h / 3f) { ok = false; break } }
            if (ok) paare += doubleArrayOf(p[0] - w / 2.0, p[1] - h / 2.0, p[0] + ux - w / 2.0, p[1] + uy - h / 2.0) }
        if (paare.size < 8) return null
        // Kamera = die Bewegung, der die meisten Stellen folgen; bewegte Personen fallen heraus
        fun modell(l: List<DoubleArray>): DoubleArray? { var ax = 0.0; var ay = 0.0; var bx = 0.0; var by = 0.0; for (q in l) { ax += q[0]; ay += q[1]; bx += q[2]; by += q[3] }; val n = l.size; ax /= n; ay /= n; bx /= n; by /= n; var c = 0.0; var s = 0.0; var d = 0.0; for (q in l) { val x = q[0] - ax; val y = q[1] - ay; val u = q[2] - bx; val v2 = q[3] - by; c += x * u + y * v2; s += x * v2 - y * u; d += x * x + y * y }; if (d < 1) return null; c /= d; s /= d; return doubleArrayOf(c, s, bx - c * ax + s * ay, by - s * ax - c * ay) }
        fun fern(m: DoubleArray, q: DoubleArray) = Math.hypot(m[0] * q[0] - m[1] * q[1] + m[2] - q[2], m[1] * q[0] + m[0] * q[1] + m[3] - q[3])
        val z = java.util.Random(5); var best: List<DoubleArray> = emptyList(); for (i in 0 until 120) { val a1 = paare[z.nextInt(paare.size)]; val a2 = paare[z.nextInt(paare.size)]; if (Math.hypot(a1[0] - a2[0], a1[1] - a2[1]) < 20) continue; val m = modell(listOf(a1, a2)) ?: continue; val sk = Math.hypot(m[0], m[1]); if (sk < .85 || sk > 1.18) continue; val l = paare.filter { fern(m, it) < 1.0 }; if (l.size > best.size) best = l }
        if (best.size < maxOf(6, paare.size / 4)) return null
        var m = modell(best) ?: return null; m = modell(paare.filter { fern(m, it) < .7 }.ifEmpty { best }) ?: m
        return doubleArrayOf(m[2], m[3], Math.atan2(m[1], m[0]))
    }
    /** [staerke] 0 sanft (Schwenks bleiben lebendig) … 1 stark (fast wie vom Stativ) */
    fun korrektur(staerke: Float): Korrektur? {
        val n = zeiten.size; if (n < 5) return null; val dt = maxOf(1.0, (zeiten[n - 1] - zeiten[0]) / 1e6 / (n - 1) * 1.0).let { (zeiten[n - 1] - zeiten[0]) / 1e6 / (n - 1) }.coerceAtLeast(1e-3); val sig = (.35 + 1.4 * staerke) / dt; val r = Math.ceil(sig * 2.5).toInt(); val g = DoubleArray(r + 1) { Math.exp(-.5 * it * it / (sig * sig)) }
        // an den Enden spiegeln, damit der Weg dort nicht abknickt
        fun weich(p: List<Double>) = DoubleArray(n) { i -> var s = 0.0; var q = 0.0; for (d in -r..r) { val j = i + d; val v = if (j < 0) 2 * p[0] - p[minOf(n - 1, -j)] else if (j >= n) 2 * p[n - 1] - p[maxOf(0, 2 * n - 2 - j)] else p[j]; s += v * g[Math.abs(d)]; q += g[Math.abs(d)] }; s / q }
        val gx = weich(px); val gy = weich(py); val ga = weich(pa); val grenze = .05 + .07 * staerke; val x = FloatArray(n); val y = FloatArray(n); val a = FloatArray(n); val hw = w / lang / 2; val hh = h / lang / 2
        // Nur so viel ausgleichen, wie der Beschnitt hergibt; Spitzen weich begrenzen
        val b = DoubleArray(n) { i -> val c = Math.abs(ga[i] - pa[i]); val br = (Math.abs(gx[i] - px[i]) + hh * c) / (hw * grenze * 2 / (1 + grenze * 2) * 1.0 + 1e-9); val ho = (Math.abs(gy[i] - py[i]) + hw * c) / (hh * grenze * 2 / (1 + grenze * 2) + 1e-9); maxOf(br, ho) }
        val f = DoubleArray(n) { if (b[it] > .98) .98 / b[it] else 1.0 }; val rr = (0.25 / dt).toInt().coerceAtLeast(1); val f2 = DoubleArray(n) { i -> var m = 1.0; for (j in maxOf(0, i - rr)..minOf(n - 1, i + rr)) m = minOf(m, f[j]); m }; val f3 = DoubleArray(n) { i -> var s = 0.0; var c = 0; for (j in i - rr..i + rr) { s += f2[j.coerceIn(0, n - 1)]; c++ }; minOf(s / c, f[i]) }
        for (i in 0 until n) { x[i] = ((gx[i] - px[i]) * f3[i]).toFloat(); y[i] = ((gy[i] - py[i]) * f3[i]).toFloat(); a[i] = ((ga[i] - pa[i]) * f3[i]).toFloat() }
        fun zittern(q: (Int) -> Double): Double { var s = 0.0; for (i in 1 until n - 1) { val d = q(i - 1) - 2 * q(i) + q(i + 1); s += d * d }; return Math.sqrt(s / (n - 2)) }
        val v0 = zittern { px[it] } + zittern { py[it] }; val v1 = zittern { px[it] + x[it] } + zittern { py[it] + y[it] }
        return Korrektur(zeiten.toLongArray(), x, y, a, (1 + grenze * 2).toFloat(), v0.toFloat(), v1.toFloat())
    }
}
