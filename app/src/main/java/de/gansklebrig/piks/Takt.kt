package de.gansklebrig.piks

/**
 * Taktraster eines Musikstücks. Entweder festes Tempo ([bpm] + [erster] Schlag) oder einzeln verfolgte Schläge ([spur]), wenn die Musik nicht starr läuft.
 * [eins] = welcher Schlag die Eins ist, [schub] = von Hand verschoben (Sekunden). Reine Rechnung ohne Android-Klassen.
 */
class Takt(var bpm: Double, var erster: Double, var spur: DoubleArray?, var fest: Boolean, var eins: Int = 0, var proTakt: Int = 4, var schub: Double = 0.0) {
    fun kopie() = Takt(bpm, erster, spur?.copyOf(), fest, eins, proTakt, schub)
    /** Zeit (Sekunden in der Musik) des Schlags [i]; auch vor dem ersten und nach dem letzten erkannten */
    fun zeit(i: Int): Double {
        val s = spur; if (fest || s == null || s.size < 2) return erster + schub + i * 60 / bpm
        val n = s.size; return schub + when { i < 0 -> s[0] + i * (s[1] - s[0]); i >= n -> s[n - 1] + (i - n + 1) * (s[n - 1] - s[n - 2]); else -> s[i] }
    }
    /** Der Schlag, der [t] am nächsten liegt, aber nicht vor dem Anfang der Musik */
    fun naechster(t: Double): Int {
        val s = spur; var i = if (fest || s == null || s.size < 2) Math.round((t - erster - schub) * bpm / 60).toInt() else { val p = java.util.Arrays.binarySearch(s, t - schub); if (p >= 0) p else { val j = -p - 1; if (j >= s.size) s.size - 1 + Math.round((t - schub - s[s.size - 1]) / (s[s.size - 1] - s[s.size - 2])).toInt() else if (j == 0) Math.round((t - schub - s[0]) / (s[1] - s[0])).toInt() else if (t - schub - s[j - 1] < s[j] - (t - schub)) j - 1 else j } }
        while (zeit(i) < -1e-6) i++; return i
    }
    /** Die Eins, die [t] am nächsten liegt */
    fun naechsteEins(t: Double): Int { val i = naechster(t); var b = i; var d = Double.MAX_VALUE; for (j in i - proTakt..i + proTakt) if (istEins(j) && zeit(j) >= -1e-6 && Math.abs(zeit(j) - t) < d) { d = Math.abs(zeit(j) - t); b = j }; return b }
    fun istEins(i: Int) = Math.floorMod(i - eins, proTakt) == 0
    fun halbieren() { if (bpm < 50) return; bpm /= 2; val s = spur; if (s != null) { val a = Math.floorMod(eins, 2); spur = s.filterIndexed { i, _ -> i % 2 == a }.toDoubleArray(); if (spur!!.size < 2) { spur = null; fest = true } }; if (Math.floorMod(eins, 2) == 1) erster += 30 / bpm; eins = Math.floorDiv(eins, 2) % proTakt }
    fun verdoppeln() { if (bpm > 300) return; bpm *= 2; spur = spur?.let { s -> DoubleArray(s.size * 2 - 1) { if (it % 2 == 0) s[it / 2] else (s[it / 2] + s[it / 2 + 1]) / 2 } }; eins = Math.floorMod(eins * 2, proTakt) }
    /** Tempo ändern und dabei den Schlag bei [halt] (Sekunden) stehen lassen */
    fun tempo(neu: Double, halt: Double) { val i = naechster(halt); val t = zeit(i); bpm = neu; fest = true; erster = t - schub - i * 60 / bpm }

    companion object {
        const val RATE = 12000; private const val SPRUNG = 64; private const val FENSTER = 512
        /** So weit liegt der gemessene Anstieg vor dem hörbaren Anschlag (an Klickspuren mit bekannter Lage gemessen) */
        private const val VERSATZ = 0.0060

        /** [alles] und [tief]: wo setzt etwas ein; [bass] und [voll]: wie viel Kraft steckt gerade darin (für den Drop) */
        class Huelle(val alles: FloatArray, val tief: FloatArray, val bass: FloatArray = FloatArray(0), val voll: FloatArray = FloatArray(0)) { val takt = RATE.toDouble() / SPRUNG; val dauer get() = alles.size / takt }

        /** Wie stark setzt zu jedem Zeitpunkt etwas Neues ein? [p] = Mono mit [RATE] */
        fun huelle(p: FloatArray): Huelle {
            val n = maxOf(1, p.size / SPRUNG); val a = FloatArray(n); val t = FloatArray(n); val f = FENSTER / 2; val w = FloatArray(FENSTER) { (.5 - .5 * Math.cos(2 * Math.PI * it / FENSTER)).toFloat() }; val kb = FloatArray(n); val kv = FloatArray(n)
            val re = FloatArray(FENSTER); val im = FloatArray(FENSTER); var vor = FloatArray(f); var vor2 = FloatArray(f); var jetzt = FloatArray(f); val co = FloatArray(f) { Math.cos(-2 * Math.PI * it / FENSTER).toFloat() }; val si = FloatArray(f) { Math.sin(-2 * Math.PI * it / FENSTER).toFloat() }
            for (i in 0 until n) { val o = i * SPRUNG - FENSTER / 2; for (k in 0 until FENSTER) { val q = o + k; re[k] = if (q in p.indices) p[q] * w[k] else 0f; im[k] = 0f }
                fft(re, im, co, si); var s = 0f; var st = 0f
                for (k in 1 until f) { val q = re[k] * re[k] + im[k] * im[k]; kv[i] += q; if (k <= 7) kb[i] += q; val m = Math.log(1.0 + 60 * Math.sqrt((re[k] * re[k] + im[k] * im[k]).toDouble()) / 8).toFloat(); jetzt[k] = m; val d = m - maxOf(vor2[k], 0f); if (d > 0) { s += d; if (k <= 7) st += d } }
                a[i] = s / f; t[i] = st / 7; val x = vor2; vor2 = vor; vor = jetzt; jetzt = x }
            return Huelle(glatt(a), glatt(t), kb, kv)
        }
        /**
         * Wo geht die Musik richtig los? Die besten Schläge (Nummern in [t]), bester zuerst. Verglichen wird, wie viel Kraft in den
         * Takten danach steckt und wie wenig davor; der Bass zählt am meisten, und danach muss es laut bleiben.
         */
        fun drops(h: Huelle, t: Takt): List<Int> {
            if (h.bass.isEmpty()) return emptyList(); val n = h.bass.size; val summe = { a: FloatArray -> val c = DoubleArray(n + 1); for (i in 0 until n) c[i + 1] = c[i] + a[i]; c }; val cb = summe(h.bass); val cv = summe(h.voll)
            fun mittel(c: DoubleArray, a: Double, b: Double): Double { val i = (a * h.takt).toInt().coerceIn(0, n); val j = (b * h.takt).toInt().coerceIn(0, n); return if (j <= i) 0.0 else (c[j] - c[i]) / (j - i) }
            val gb = cb[n] / n + 1e-9; val gv = cv[n] / n + 1e-9; val db = { x: Double, g: Double -> 10 * Math.log10(x / g + 1e-3) }
            val l = ArrayList<Pair<Int, Double>>(); var i = 0; while (t.zeit(i) < 0) i++; val p = t.proTakt
            while (t.zeit(i + 4 * p) < h.dauer) { val z = t.zeit(i); val vor = maxOf(0.0, t.zeit(i - 2 * p)); if (i >= 2 * p && z - vor > .5) {
                    // zwei Takte davor gegen vier danach; das Leisere der beiden Hälften zählt, ein einzelner Schlag ist noch kein Drop
                    val hb = minOf(mittel(cb, z, t.zeit(i + 2 * p)), mittel(cb, t.zeit(i + 2 * p), t.zeit(i + 4 * p))); val hv = minOf(mittel(cv, z, t.zeit(i + 2 * p)), mittel(cv, t.zeit(i + 2 * p), t.zeit(i + 4 * p)))
                    val s = (db(hb, gb) - db(mittel(cb, vor, z), gb)).coerceAtMost(20.0) + .6 * (db(hv, gv) - db(mittel(cv, vor, z), gv)).coerceAtMost(15.0) + .8 * minOf(0.0, db(hb, gb)) + if (t.istEins(i)) .5 else 0.0
                    if (s > 2.5) l += i to s }; i++ }
            val aus = ArrayList<Int>(); for ((k, _) in l.sortedByDescending { it.second }) if (aus.none { Math.abs(it - k) < 4 * p }) { aus += k; if (aus.size == 5) break }; return aus
        }
        /** langsame Anteile abziehen und auf gleiche Lautstärke bringen, damit leise Stellen mitzählen */
        private fun glatt(a: FloatArray): FloatArray {
            val n = a.size; val r = (RATE / SPRUNG * .4).toInt(); val c = DoubleArray(n + 1); for (i in 0 until n) c[i + 1] = c[i] + a[i]
            val b = FloatArray(n) { val l = maxOf(0, it - r); val h = minOf(n, it + r + 1); maxOf(0f, a[it] - ((c[h] - c[l]) / (h - l)).toFloat()) }
            val r2 = RATE / SPRUNG * 4; val q = DoubleArray(n + 1); for (i in 0 until n) q[i + 1] = q[i] + b[i] * b[i]; val ges = Math.sqrt(q[n] / n) + 1e-9
            return FloatArray(n) { val l = maxOf(0, it - r2); val h = minOf(n, it + r2 + 1); (b[it] / (Math.sqrt((q[h] - q[l]) / (h - l)) + ges * .3)).toFloat() }
        }
        private fun fft(re: FloatArray, im: FloatArray, co: FloatArray, si: FloatArray) {
            val n = re.size; var j = 0; for (i in 1 until n) { var b = n shr 1; while (j and b != 0) { j = j xor b; b = b shr 1 }; j = j or b; if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a } }
            var l = 2; while (l <= n) { val h = l / 2; val s = n / l; var i = 0; while (i < n) { for (k in 0 until h) { val c = co[k * s]; val d = si[k * s]; val a = i + k; val b = a + h; val x = re[b] * c - im[b] * d; val y = re[b] * d + im[b] * c; re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y }; i += l }; l *= 2 }
        }

        /** Erkennt Tempo, Schläge und die Eins. null = nichts Brauchbares zu hören. */
        fun finden(h: Huelle): Takt? {
            val a = FloatArray(h.alles.size) { h.alles[it] + 1.2f * h.tief[it] }; if (a.size < h.takt * 4) return null
            if (a.sumOf { it.toDouble() } < 1) return null
            // grob: Selbstähnlichkeit, mit Vorliebe für tanzbare Tempi
            val lo = (h.takt * 60 / 200).toInt(); val hi = (h.takt * 60 / 55).toInt(); val ac = DoubleArray(hi * 2 + 3)
            for (l in lo / 2..minOf(hi * 2 + 2, a.size - 1)) { var s = 0.0; for (i in l until a.size) s += a[i] * a[i - l]; ac[l] = s / (a.size - l) }
            var best = 0.0; var bl = lo; for (l in lo..hi) { val b = 60 * h.takt / l; val g = Math.exp(-.5 * Math.pow(Math.log(b / 122) / Math.log(2.0) / .75, 2.0)); val s = (ac[l] + .5 * maxOf(ac[2 * l], ac[2 * l + 1], ac[2 * l - 1])) * g; if (s > best) { best = s; bl = l } }
            if (best <= 0) return null
            return genau(h, a, 60 * h.takt / bl, .035)
        }
        /** Genaues Tempo in der Nähe von [bpm0] (Anteil [breite]) samt Lage der Schläge */
        fun naeher(h: Huelle, bpm0: Double, breite: Double) = genau(h, FloatArray(h.alles.size) { h.alles[it] + 1.2f * h.tief[it] }, bpm0, breite)
        private fun genau(h: Huelle, a: FloatArray, bpm0: Double, breite: Double): Takt {
            val dauer = a.size / h.takt; val idx = a.indices.filter { a[it] > .25f }.toIntArray()
            fun kraft(b: Double): Double { var s = 0.0; for ((k, g) in GEW) { val w = 2 * Math.PI * b / 60 * k / h.takt; var x = 0.0; var y = 0.0; for (i in idx) { x += a[i] * Math.cos(w * i); y += a[i] * Math.sin(w * i) }; s += g * Math.sqrt(x * x + y * y) }; return s }
            // in zwei Durchgängen: erst über ein Mittelstück, dann über das ganze Lied
            var b = bpm0; var br = breite
            run { val schritt = maxOf(15.0 / dauer, bpm0 * 2e-5); var best = -1.0; var x = bpm0 * (1 - br); var bb = bpm0; while (x <= bpm0 * (1 + br)) { val k = kraft(x); if (k > best) { best = k; bb = x }; x += schritt }; b = bb; br = schritt }
            run { var st = br / 2; while (st > b * 1e-6) { val m = kraft(b); val l = kraft(b - st); val r = kraft(b + st); if (l > m && l >= r) b -= st else if (r > m) b += st else st /= 2 } }
            val per = 60 / b * h.takt
            // Lage: alle Schläge übereinanderlegen, das Tiefe (Bassdrum) zählt mehr
            val n = 96; val falt = DoubleArray(n); for (i in a.indices) { val v = h.alles[i] + 2.2f * h.tief[i]; if (v <= 0) continue; val ph = (i % per) / per * n; val j = ph.toInt() % n; val f = ph - ph.toInt(); falt[j] += v * (1 - f); falt[(j + 1) % n] += v * f }
            val gl = DoubleArray(n) { i -> (-3..3).sumOf { falt[Math.floorMod(i + it, n)] * (4 - Math.abs(it)) } }; var p = 0; for (i in 0 until n) if (gl[i] > gl[p]) p = i
            var sx = 0.0; var sw = 0.0; val min = falt.min(); for (d in -4..4) { val w = falt[Math.floorMod(p + d, n)] - min; sx += d * w; sw += w }; val lage = (p + if (sw > 0) sx / sw else 0.0) / n * per / h.takt + VERSATZ
            val erster = ((lage % (60 / b)) + 60 / b) % (60 / b)
            // einzeln verfolgen: jeder Schlag darf ein wenig ausweichen
            val m = a.size; val pi = per; val wert = FloatArray(m); val vor = IntArray(m) { -1 }; val loL = (pi * .75).toInt(); val hiL = (pi * 1.3).toInt(); val straf = FloatArray(hiL + 1) { l -> if (l < loL || l == 0) 0f else (-90 * Math.pow(Math.log(l / pi), 2.0) * 1.0).toFloat() }
            val e = FloatArray(m) { i -> var s = 0f; for (d in -2..2) if (i + d in 0 until m) s += (h.alles[i + d] + 1.5f * h.tief[i + d]) * (3 - Math.abs(d)); s / 9 }
            for (i in 0 until m) { var bw = 0f; var bj = -1; for (l in loL..minOf(hiL, i)) { val v = wert[i - l] + straf[l]; if (v > bw) { bw = v; bj = i - l } }; wert[i] = e[i] + bw; vor[i] = bj }
            var i = (maxOf(0, m - pi.toInt() - 1) until m).maxByOrNull { wert[it] } ?: 0; val l = ArrayList<Double>(); while (i >= 0) { l += i / h.takt + VERSATZ; i = vor[i] }; l.reverse(); val spur = l.toDoubleArray()
            // Läuft die Musik starr? Dann liegen die verfolgten Schläge fast alle auf dem festen Raster.
            val fern = spur.map { s -> val q = (s - erster) * b / 60; Math.abs(q - Math.round(q)) * 60 / b }.sorted(); val fest = fern.isEmpty() || fern[(fern.size * .8).toInt().coerceAtMost(fern.size - 1)] < .03
            val t = Takt(b, erster, spur.takeIf { it.size >= 4 }, fest || spur.size < 4)
            t.eins = eins(h, t, 4); return t
        }
        private val GEW = listOf(1 to 1.0, 2 to .6, 4 to .35)
        /** Die Eins: dort setzt über das ganze Lied am meisten ein (Bass, Becken, neue Abschnitte) */
        fun eins(h: Huelle, t: Takt, proTakt: Int): Int {
            val s = DoubleArray(proTakt); var i = 0; while (true) { val z = t.zeit(i); if (z >= h.dauer) break; val k = ((z - VERSATZ) * h.takt).toInt(); var m = 0f; for (d in -3..3) if (k + d in h.alles.indices) m = maxOf(m, h.tief[k + d] + .15f * h.alles[k + d]); s[i % proTakt] += m.toDouble(); i++ }
            var b = 0; for (j in s.indices) if (s[j] > s[b] * 1.02) b = j; return b
        }
    }
}
