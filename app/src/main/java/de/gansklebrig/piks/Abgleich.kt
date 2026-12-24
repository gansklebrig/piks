package de.gansklebrig.piks

/**
 * Findet, an welcher Stelle einer langen Aufnahme der Ton eines Videos liegt – beide haben dasselbe gehört, nur mit anderem Mikrofon.
 * Erst grob über das Auf und Ab in sechs Tonhöhenbereichen, dann auf den Abtastwert genau. Reine Rechnung ohne Android-Klassen.
 */
object Abgleich {
    const val RATE = 12000; const val HOPP = 120; private const val FENSTER = 512; private const val BAENDER = 6
    private val GRENZEN = intArrayOf(3, 7, 14, 28, 56, 110, 215)   // 70 bis 5000 Hz
    /** Stelle in der Aufnahme (Sekunden), an der das Video beginnt; negativ = das Video begann früher. [gang]: Lauf der Aufnahme gegen das Video (1 = gleich) */
    class Fund(val stelle: Double, val guete: Double, val sicher: Boolean, val gang: Double = 1.0, val genau: Boolean = false)

    /** Nimmt den Ton häppchenweise entgegen, damit auch stundenlange Aufnahmen in den Speicher passen */
    class Merkmale {
        private var baender = Array(BAENDER) { FloatArray(4096) }; var n = 0; private set
        private val ring = FloatArray(FENSTER); private var da = 0L; private val re = FloatArray(FENSTER); private val im = FloatArray(FENSTER)
        private val w = FloatArray(FENSTER) { (.5 - .5 * Math.cos(2 * Math.PI * it / FENSTER)).toFloat() }; private val fft = Fft(FENSTER)
        fun rein(p: FloatArray, anzahl: Int = p.size) { for (i in 0 until anzahl) { ring[(da % FENSTER).toInt()] = p[i]; da++; if (da >= FENSTER / 2 && (da - FENSTER / 2) % HOPP == 0L) bild() } }
        private fun bild() {
            for (k in 0 until FENSTER) { val q = da - FENSTER + k; re[k] = if (q < 0) 0f else ring[(q % FENSTER).toInt()] * w[k]; im[k] = 0f }
            fft.vor(re, im); if (n == baender[0].size) baender = Array(BAENDER) { baender[it].copyOf(n * 2) }
            for (b in 0 until BAENDER) { var s = 0f; for (k in GRENZEN[b] until GRENZEN[b + 1]) s += re[k] * re[k] + im[k] * im[k]; baender[b][n] = s }
            n++
        }
        /** Lautstärke in jedem Bereich ohne ihr langsames Auf und Ab */
        fun fertig(): Array<FloatArray> = Array(BAENDER) { b -> val e = baender[b]; var ges = 0.0; for (i in 0 until n) ges += e[i]; val boden = (ges / maxOf(1, n) * 1e-3 + 1e-9).toFloat()
            val l = FloatArray(n) { Math.log((e[it] + boden).toDouble()).toFloat() }; val c = DoubleArray(n + 1); for (i in 0 until n) c[i + 1] = c[i] + l[i]; val r = 30
            FloatArray(n) { val a = maxOf(0, it - r); val z = minOf(n, it + r + 1); (l[it] - ((c[z] - c[a]) / (z - a)).toFloat()).coerceIn(-3f, 3f) } }
    }

    /** Die besten Stellen, beste zuerst. [genau] liest Mono-Ton der Aufnahme: (erster Abtastwert, Ziel) */
    fun finden(video: FloatArray, aufnahme: Merkmale, laenge: Long, lesen: (Long, FloatArray) -> Unit, abbruch: () -> Boolean = { false }): List<Fund> {
        val mv = Merkmale().also { it.rein(video) }; val v = mv.fertig(); val a = aufnahme.fertig(); val nv = mv.n; val na = aufnahme.n; if (nv < 50 || na < 50) return emptyList()
        var g = 1; while (g < nv + na) g *= 2; val fft = Fft(g); val sr = FloatArray(g); val si = FloatArray(g)
        for (b in 0 until BAENDER step 2) { // zwei Bereiche je Durchgang: einer im reellen, einer im imaginären Teil
            if (abbruch()) throw InterruptedException("abgebrochen")
            val ar = FloatArray(g); val ai = FloatArray(g); val vr = FloatArray(g); val vi = FloatArray(g); System.arraycopy(a[b], 0, ar, 0, na); System.arraycopy(a[b + 1], 0, ai, 0, na); System.arraycopy(v[b], 0, vr, 0, nv); System.arraycopy(v[b + 1], 0, vi, 0, nv)
            fft.vor(ar, ai); fft.vor(vr, vi); for (i in 0 until g) { sr[i] += ar[i] * vr[i] + ai[i] * vi[i]; si[i] += ai[i] * vr[i] - ar[i] * vi[i] }   // A·konj(V); der Realteil danach ist die Summe beider Bereiche
        }
        fft.zurueck(sr, si)
        val ea = DoubleArray(na + 1); for (i in 0 until na) { var s = 0.0; for (b in 0 until BAENDER) s += a[b][i] * a[b][i]; ea[i + 1] = ea[i] + s }
        val ev = DoubleArray(nv + 1); for (i in 0 until nv) { var s = 0.0; for (b in 0 until BAENDER) s += v[b][i] * v[b][i]; ev[i + 1] = ev[i] + s }
        val min = minOf(nv, na, maxOf(300, nv / 3)); val lo = min - nv; val hi = na - min; val p = FloatArray(hi - lo + 1)
        for (s in lo..hi) { val von = maxOf(0, -s); val bis = minOf(nv, na - s); val e = Math.sqrt((ev[bis] - ev[von]) * (ea[s + bis] - ea[s + von])); p[s - lo] = if (e < 1e-6) 0f else (sr[Math.floorMod(s, g)] / e * Math.sqrt((bis - von) / nv.toDouble())).toFloat() }
        var qs = 0.0; for (x in p) qs += x * x; val streu = Math.sqrt(qs / p.size) + 1e-9
        val roh = ArrayList<Int>(); val frei = BooleanArray(p.size) { true }
        while (roh.size < 6) { var m = -1; for (i in p.indices) if (frei[i] && (m < 0 || p[i] > p[m])) m = i; if (m < 0 || p[m] <= 0) break; roh += m; for (i in maxOf(0, m - 20)..minOf(p.size - 1, m + 20)) frei[i] = false }
        if (abbruch()) throw InterruptedException("abgebrochen")
        val l = roh.map { m -> val f = feiner(video, laenge, (m + lo) * HOPP, lesen); f to p[m].toDouble() }
        // Feinabgleich entscheidet mit: gleiche Muster in Maschinenmusik klingen ähnlich, passen aber nicht Welle auf Welle
        val s = l.map { (f, q) -> Fund(f.stelle, q * (1 + 2 * f.guete), false, f.gang, f.genau) }.sortedByDescending { it.guete }
        val b = s.firstOrNull() ?: return s; val zweit = s.getOrNull(1)?.guete ?: 0.0; val spitze = l.maxOf { it.second } / streu
        return s.mapIndexed { i, f -> if (i == 0) Fund(f.stelle, f.guete, (spitze > 6 && b.guete > zweit * 1.12 && b.guete > .12) || (b.guete > .3 && b.guete > zweit * 1.3), f.gang, f.genau) else f }
    }
    /** Legt die Wellen übereinander, an mehreren Stellen des Videos, und misst dabei, ob eine der beiden Uhren schneller lief */
    private fun feiner(video: FloatArray, laenge: Long, grob: Int, lesen: (Long, FloatArray) -> Unit): Fund {
        val fen = RATE * 3; val such = 480; val von = maxOf(0, -grob); val bis = minOf(video.size.toLong(), laenge - grob).toInt(); val t = ArrayList<DoubleArray>()
        val anz = ((bis - von) / (fen + 1)).coerceIn(1, 14); val schritt = if (anz > 1) (bis - von - fen).toDouble() / (anz - 1) else 0.0
        val x = FloatArray(fen); val y = FloatArray(fen + 2 * such); var gross = 8192; while (gross < fen + 2 * such) gross *= 2; val fft = Fft(gross)
        for (k in 0 until anz) { val o = von + (k * schritt).toInt(); java.util.Arrays.fill(x, 0f); java.util.Arrays.fill(y, 0f)
            for (i in 1 until fen) if (o + i in video.indices) x[i] = video[o + i] - video[o + i - 1]
            lesen(o.toLong() + grob - such, y); for (i in y.size - 1 downTo 1) y[i] -= y[i - 1]; y[0] = 0f
            val yr = y.copyOf(gross); val yi = FloatArray(gross); val xr = x.copyOf(gross); val xi = FloatArray(gross); fft.vor(yr, yi); fft.vor(xr, xi)
            for (i in 0 until gross) { val a = yr[i] * xr[i] + yi[i] * xi[i]; val b = yi[i] * xr[i] - yr[i] * xi[i]; yr[i] = a; yi[i] = b }; fft.zurueck(yr, yi)
            var ex = 1e-12; for (q in x) ex += q * q; val c = DoubleArray(y.size + 1); for (i in y.indices) c[i + 1] = c[i] + y[i] * y[i]
            var m = 0; var best = 0.0; val w = DoubleArray(2 * such + 1) { i -> Math.abs(yr[i]) / Math.sqrt(ex * (c[i + fen] - c[i]) + 1e-12) }; for (i in w.indices) if (w[i] > best) { best = w[i]; m = i }
            var sub = 0.0; if (m in 1 until w.size - 1) { val n = w[m - 1] - 2 * w[m] + w[m + 1]; if (n < 0) sub = .5 * (w[m - 1] - w[m + 1]) / n }
            t += doubleArrayOf((o + fen / 2).toDouble(), m - such + sub, best) }
        val gut = t.filter { it[2] > .12 }.ifEmpty { t }; val mitte = gut.map { it[1] }.sorted()[gut.size / 2]
        // Gegeneinander laufende Uhren: Steigung als Mittelwert aller Paare, höchstens 300 Millionstel
        val st = ArrayList<Double>(); for (i in gut.indices) for (j in i + 1 until gut.size) if (gut[j][0] - gut[i][0] > RATE * 20) st += (gut[j][1] - gut[i][1]) / (gut[j][0] - gut[i][0])
        var g = if (st.size >= 6) st.sorted()[st.size / 2] else 0.0; if (Math.abs(g) > 3e-4) g = 0.0
        val a = gut.map { it[1] - g * it[0] }.sorted()[gut.size / 2]; val nah = gut.filter { Math.abs(it[1] - g * it[0] - a) < 24 }; val einig = nah.size / t.size.toDouble(); val genau = einig >= .6 && nah.sumOf { it[2] } / nah.size > .12
        return if (genau) Fund((grob + a) / RATE, einig * nah.sumOf { it[2] } / nah.size, false, 1 + g, true) else Fund((grob + if (gut.size < 3) mitte else 0.0) / RATE, einig * .1, false)
    }

    class Fft(private val n: Int) {
        private val co = FloatArray(n / 2) { Math.cos(-2 * Math.PI * it / n).toFloat() }; private val si = FloatArray(n / 2) { Math.sin(-2 * Math.PI * it / n).toFloat() }
        fun vor(re: FloatArray, im: FloatArray) {
            var j = 0; for (i in 1 until n) { var b = n shr 1; while (j and b != 0) { j = j xor b; b = b shr 1 }; j = j or b; if (i < j) { var a = re[i]; re[i] = re[j]; re[j] = a; a = im[i]; im[i] = im[j]; im[j] = a } }
            var l = 2; while (l <= n) { val h = l / 2; val s = n / l; var i = 0; while (i < n) { for (k in 0 until h) { val c = co[k * s]; val d = si[k * s]; val a = i + k; val b = a + h; val x = re[b] * c - im[b] * d; val y = re[b] * d + im[b] * c; re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y }; i += l }; l *= 2 }
        }
        fun zurueck(re: FloatArray, im: FloatArray) { for (i in 0 until n) im[i] = -im[i]; vor(re, im); for (i in 0 until n) { re[i] /= n.toFloat(); im[i] = -im[i] / n } }
    }
}
