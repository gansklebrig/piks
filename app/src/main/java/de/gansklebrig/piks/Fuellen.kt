package de.gansklebrig.piks

/**
 * Füllt übermalte Stellen mit passendem Umfeld aus demselben Bild (PatchMatch, grob nach fein).
 * Gemerkt wird nur, WOHER jede Stelle kopiert – ein kleines Verschiebefeld. So kommt in der Vorschau und in voller Auflösung dasselbe heraus.
 * Reine Rechnung ohne Android-Klassen.
 */
class Fleck(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val gw: Int, val gh: Int, /** je Feld: Quelle minus Ziel in Feldern (dx, dy), KEIN = nicht übermalt */ val feld: ShortArray) {
    /** Der Bildausschnitt (links, oben, rechts, unten), den die Füllung in einem w×h großen Bild braucht */
    fun bereich(w: Int, h: Int) = intArrayOf(maxOf(0, (x0 * w).toInt()), maxOf(0, (y0 * h).toInt()), minOf(w, Math.ceil((x1 * w).toDouble()).toInt()), minOf(h, Math.ceil((y1 * h).toDouble()).toInt()))
    /** [alt] = Punkte dieses Bereichs; liefert dieselben gefüllt */
    fun anwenden(alt: IntArray, w: Int, h: Int): IntArray {
        val l = x0 * w; val t = y0 * h; val sx = (x1 - x0) * w / gw; val sy = (y1 - y0) * h / gh; val (li, von, re, bis) = bereich(w, h); val px = alt.copyOf()
        val b = re - li; val ho = bis - von
        for (y in von until bis) { val gy = (y + .5f - t) / sy - .5f; val j = Math.floor(gy.toDouble()).toInt(); val fy = gy - j
            for (x in li until re) { val gx = (x + .5f - l) / sx - .5f; val i = Math.floor(gx.toDouble()).toInt(); val fx = gx - i
                var r = 0f; var g = 0f; var bl = 0f; var s = 0f; var da = false; val o = alt[(y - von) * b + x - li]
                for (q in 0..3) { val a = (i + (q and 1)).coerceIn(0, gw - 1); val c = (j + (q shr 1)).coerceIn(0, gh - 1); val g0 = (if (q and 1 == 0) 1 - fx else fx) * (if (q shr 1 == 0) 1 - fy else fy); if (g0 <= 0f) continue; val k = (c * gw + a) * 2
                    val p = if (feld[k] == KEIN) o else { da = true; val u = (x + Math.round(feld[k] * sx) - li).coerceIn(0, b - 1); val v = (y + Math.round(feld[k + 1] * sy) - von).coerceIn(0, ho - 1); alt[v * b + u] }
                    r += (p shr 16 and 255) * g0; g += (p shr 8 and 255) * g0; bl += (p and 255) * g0; s += g0 }
                if (da) px[(y - von) * b + x - li] = (o and -0x1000000) or ((r / s + .5f).toInt() shl 16) or ((g / s + .5f).toInt() shl 8) or (bl / s + .5f).toInt() } }
        return px
    }
    /** gepackt fürs Rezept */
    val text: String by lazy { val r = java.nio.ByteBuffer.allocate(feld.size * 2); for (v in feld) r.putShort(v); val o = java.io.ByteArrayOutputStream(); java.util.zip.DeflaterOutputStream(o).use { it.write(r.array()) }; "$x0;$y0;$x1;$y1;$gw;$gh;" + java.util.Base64.getEncoder().encodeToString(o.toByteArray()) }
    companion object { const val KEIN: Short = Short.MIN_VALUE
        fun lies(t: String): Fleck { val q = t.split(';'); val b = java.nio.ByteBuffer.wrap(java.util.zip.InflaterInputStream(java.util.Base64.getDecoder().decode(q[6]).inputStream()).readBytes()); return Fleck(q[0].toFloat(), q[1].toFloat(), q[2].toFloat(), q[3].toFloat(), q[4].toInt(), q[5].toInt(), ShortArray(b.capacity() / 2) { b.getShort(it * 2) }) } }
}

object Fuellen {
    /** So groß ist das Feld, auf dem gesucht wird (lange Seite) */
    private const val LANG = 420; private const val R = 3

    /** [px] Bild w×h, [maske] true = soll weg. null = nichts übermalt oder kein Umfeld übrig. */
    fun rechnen(px: IntArray, w: Int, h: Int, maske: BooleanArray, abbruch: () -> Boolean = { false }): Fleck? {
        var l = w; var t = h; var r = -1; var u = -1; for (y in 0 until h) for (x in 0 until w) if (maske[y * w + x]) { l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); u = maxOf(u, y) }
        if (r < 0) return null
        // Umfeld: rundum mindestens anderthalbmal so groß wie der Fleck
        val mb = r - l + 1; val mh = u - t + 1; val um = maxOf(maxOf(mb, mh) * 3 / 2, maxOf(w, h) / 10); val cl = maxOf(0, l - um); val ct = maxOf(0, t - um); val cr = minOf(w, r + 1 + um); val cu = minOf(h, u + 1 + um)
        val s = minOf(1f, LANG.toFloat() / maxOf(cr - cl, cu - ct)); val gw = maxOf(16, Math.round((cr - cl) * s)); val gh = maxOf(16, Math.round((cu - ct) * s))
        // verkleinern: Fläche mitteln, Übermaltes nicht einmischen; ein Feld gilt als übermalt, sobald ein Punkt darin übermalt ist
        val c0 = FloatArray(gw * gh * 3); val m0 = BooleanArray(gw * gh)
        for (y in 0 until gh) { val a = ct + (cu - ct) * y / gh; val b = maxOf(a + 1, ct + (cu - ct) * (y + 1) / gh); for (x in 0 until gw) { val c = cl + (cr - cl) * x / gw; val d = maxOf(c + 1, cl + (cr - cl) * (x + 1) / gw); var n = 0; var rr = 0; var gg = 0; var bb = 0; var m = false
            for (yy in a until b) for (xx in c until d) { val i = yy * w + xx; if (maske[i]) m = true else { val p = px[i]; rr += p shr 16 and 255; gg += p shr 8 and 255; bb += p and 255; n++ } }; val k = y * gw + x; m0[k] = m; if (n > 0) { c0[k * 3] = rr.toFloat() / n; c0[k * 3 + 1] = gg.toFloat() / n; c0[k * 3 + 2] = bb.toFloat() / n } } }
        // einen Punkt Rand dazu, damit keine Farbsäume vom Übermalten bleiben
        val m1 = m0.copyOf(); for (y in 0 until gh) for (x in 0 until gw) if (m0[y * gw + x]) for (d in N4) { val a = x + d.first; val b = y + d.second; if (a in 0 until gw && b in 0 until gh) m1[b * gw + a] = true }
        class Stufe(val w: Int, val h: Int, val c: FloatArray, val m: BooleanArray)
        val st = arrayListOf(Stufe(gw, gh, c0, m1)); while (minOf(st.last().w, st.last().h) > 40 && st.size < 6) { val v = st.last(); val nw = v.w / 2; val nh = v.h / 2; val c = FloatArray(nw * nh * 3); val m = BooleanArray(nw * nh)
            for (y in 0 until nh) for (x in 0 until nw) { var n = 0; val k = y * nw + x; for (q in 0..3) { val i = (y * 2 + (q shr 1)) * v.w + x * 2 + (q and 1); if (!v.m[i]) { n++; for (z in 0..2) c[k * 3 + z] += v.c[i * 3 + z] } }; m[k] = n < 4; if (n > 0) for (z in 0..2) c[k * 3 + z] /= n.toFloat() }; st += Stufe(nw, nh, c, m) }
        val zufall = java.util.Random(7); var feld: IntArray? = null; var fw = 0; var fh = 0
        for (si in st.indices.reversed()) { val e = st[si]; val ew = e.w; val eh = e.h; val n = ew * eh
            // erlaubte Quellen: das ganze Umfeld (7×7) ist unberührt
            val gut = BooleanArray(n); val q = ArrayList<Int>(); for (y in R until eh - R) for (x in R until ew - R) { var ok = true; for (yy in y - R..y + R) { for (xx in x - R..x + R) if (e.m[yy * ew + xx]) { ok = false; break }; if (!ok) break }; if (ok) { gut[y * ew + x] = true; q += y * ew + x } }
            if (q.isEmpty()) { if (si == 0) return null; feld = null; continue }
            val ziel = (0 until n).filter { e.m[it] }.toIntArray(); val f = IntArray(n) { -1 }; val bild = e.c.copyOf(); val alt = feld
            for (k in ziel) { val x = k % ew; val y = k / ew; var s0 = -1; if (alt != null) { val a = minOf(fw - 1, x / 2); val b = minOf(fh - 1, y / 2); val v = alt[b * fw + a]; if (v >= 0) { val xx = (v % fw - a) * 2 + x; val yy = (v / fw - b) * 2 + y; if (xx in 0 until ew && yy in 0 until eh && gut[yy * ew + xx]) s0 = yy * ew + xx } }; f[k] = if (s0 >= 0) s0 else q[zufall.nextInt(q.size)] }
            if (alt == null) vorfuellen(bild, e.m, ew, eh) else for (k in ziel) for (z in 0..2) bild[k * 3 + z] = e.c[f[k] * 3 + z]
            val rand = abstand(e.m, ew, eh)
            fun diff(a: Int, b: Int, grenze: Float): Float { val ax = a % ew; val ay = a / ew; val bx = b % ew; val by = b / ew; var s = 0f; var g = 0f
                for (dy in -R..R) { val y1 = ay + dy; if (y1 < 0 || y1 >= eh) continue; for (dx in -R..R) { val x1 = ax + dx; if (x1 < 0 || x1 >= ew) continue; val i = y1 * ew + x1; val j = ((by + dy) * ew + bx + dx) * 3; val gg = if (e.m[i]) SCHWUND[minOf(rand[i], SCHWUND.size - 1)] else 1f; val o = i * 3; val r1 = bild[o] - e.c[j]; val g1 = bild[o + 1] - e.c[j + 1]; val b1 = bild[o + 2] - e.c[j + 2]; s += gg * (r1 * r1 + g1 * g1 + b1 * b1); g += gg }; if (s > grenze * 49) return Float.MAX_VALUE }
                return s / maxOf(g, .001f) }
            val runden = if (si == st.size - 1) 14 else if (si == 0) 3 else 6; val dist = FloatArray(n)
            for (runde in 0 until runden) { if (abbruch()) return null
                for (k in ziel) dist[k] = diff(k, f[k], Float.MAX_VALUE / 100)
                for (it in 0..(if (si == 0) 1 else 2)) { val vor = it % 2 == 0; val d = if (vor) -1 else 1; for (z in ziel.indices) { val k = if (vor) ziel[z] else ziel[ziel.size - 1 - z]; val x = k % ew; val y = k / ew; var bf = f[k]; var bd = dist[k]
                    fun probe(c: Int) { if (c != bf && gut[c]) { val v = diff(k, c, bd); if (v < bd) { bd = v; bf = c } } }
                    if (x + d in 0 until ew && f[k + d] >= 0) { val c = f[k + d] - d; if (c in 0 until n && c / ew == f[k + d] / ew) probe(c) }; if (y + d in 0 until eh && f[k + d * ew] >= 0) { val c = f[k + d * ew] - d * ew; if (c in 0 until n) probe(c) }
                    var rr = maxOf(ew, eh); while (rr >= 1) { val a = (bf % ew + zufall.nextInt(2 * rr + 1) - rr).coerceIn(R, ew - 1 - R); val b = (bf / ew + zufall.nextInt(2 * rr + 1) - rr).coerceIn(R, eh - 1 - R); probe(b * ew + a); rr /= 2 }
                    f[k] = bf; dist[k] = bd } }
                // jeder Punkt wird aus allen Flicken gemittelt, die ihn überdecken; schlechte Flicken zählen wenig
                val sort = ziel.map { dist[it] }.sorted(); val sig = maxOf(20f, sort[(sort.size * .75f).toInt().coerceAtMost(sort.size - 1)]); val neu = FloatArray(ziel.size * 3)
                for (z in ziel.indices) { val k = ziel[z]; val x = k % ew; val y = k / ew; var r0 = 0f; var g0 = 0f; var b0 = 0f; var g = 0f; for (dy in -R..R) { val yy = y + dy; if (yy < 0 || yy >= eh) continue; for (dx in -R..R) { val xx = x + dx; if (xx < 0 || xx >= ew) continue; val j = yy * ew + xx; if (f[j] < 0) continue; val c = f[j] - dy * ew - dx; val gg = Math.exp((-dist[j] / (2 * sig)).toDouble()).toFloat() * SCHWUND[minOf(rand[j], SCHWUND.size - 1)] + 1e-6f; r0 += e.c[c * 3] * gg; g0 += e.c[c * 3 + 1] * gg; b0 += e.c[c * 3 + 2] * gg; g += gg } }; neu[z * 3] = r0 / g; neu[z * 3 + 1] = g0 / g; neu[z * 3 + 2] = b0 / g }
                for (z in ziel.indices) { val k = ziel[z] * 3; bild[k] = neu[z * 3]; bild[k + 1] = neu[z * 3 + 1]; bild[k + 2] = neu[z * 3 + 2] }
            }
            feld = f; fw = ew; fh = eh
        }
        val f = feld ?: return null; val aus = ShortArray(gw * gh * 2) { Fleck.KEIN }
        for (k in 0 until gw * gh) if (f[k] >= 0) { aus[k * 2] = (f[k] % gw - k % gw).toShort(); aus[k * 2 + 1] = (f[k] / gw - k / gw).toShort() }
        return Fleck(cl.toFloat() / w, ct.toFloat() / h, cr.toFloat() / w, cu.toFloat() / h, gw, gh, aus)
    }
    private val N4 = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to -1, 1 to -1, -1 to 1)
    private val SCHWUND = FloatArray(60) { Math.pow(1.25, -it.toDouble()).toFloat() }
    /** Schritte bis zum Rand des Übermalten */
    private fun abstand(m: BooleanArray, w: Int, h: Int): IntArray { val d = IntArray(w * h) { if (m[it]) 9999 else 0 }
        for (y in 0 until h) for (x in 0 until w) { val i = y * w + x; if (x > 0) d[i] = minOf(d[i], d[i - 1] + 1); if (y > 0) d[i] = minOf(d[i], d[i - w] + 1) }; for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) { val i = y * w + x; if (x < w - 1) d[i] = minOf(d[i], d[i + 1] + 1); if (y < h - 1) d[i] = minOf(d[i], d[i + w] + 1) }; return d }
    /** Anfang: Farben vom Rand her weich hineinziehen */
    private fun vorfuellen(c: FloatArray, m: BooleanArray, w: Int, h: Int) { val d = abstand(m, w, h); val l = (0 until w * h).filter { m[it] }.sortedBy { d[it] }; val fertig = BooleanArray(w * h) { !m[it] }
        for (k in l) { val x = k % w; val y = k / w; var n = 0; val s = FloatArray(3); for ((a, b) in N4) { val xx = x + a; val yy = y + b; if (xx in 0 until w && yy in 0 until h && fertig[yy * w + xx]) { n++; for (z in 0..2) s[z] += c[(yy * w + xx) * 3 + z] } }; if (n > 0) for (z in 0..2) c[k * 3 + z] = s[z] / n; fertig[k] = true } }
}
