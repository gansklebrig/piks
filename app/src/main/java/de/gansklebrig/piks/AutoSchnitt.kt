package de.gansklebrig.piks

/**
 * Autoschnitt: verteilt die besten Stellen der Videos auf die Musik. Reine Rechnung ohne Android-Klassen.
 * Erst kommen die Schnittzeiten aus dem Lied (leise Stellen lang, laute kurz, der Drop bleibt frei stehen), dann bekommt jeder Platz eine Stelle:
 * die stärkste auf den Drop, möglichst nie zweimal dasselbe, und die Videos wechseln sich ab.
 */
object AutoSchnitt {
    /** Ein Video (oder Foto) mit Bewertung: [wert] 0..1 zu den [zeiten] (ms). Genommen wird nur aus [von]..[bis]. */
    class Quelle(val video: Boolean, val von: Long, val bis: Long, val zeiten: LongArray = LongArray(0), val wert: FloatArray = FloatArray(0))
    class Platz(val von: Double, val bis: Double, val schlaege: Int, val kraft: Double, val drop: Boolean) { var ueber = 0; var fx = 0; var rampe = 0; val lang get() = bis - von }
    class Teil(val quelle: Int, val von: Long, val bis: Long, val platz: Platz)
    /** [start]/[drop] in Sekunden der Musik, drop -1 = keiner */
    class Ergebnis(val teile: List<Teil>, val start: Double, val drop: Double, val takt: Boolean)
    const val RUHIG = 0; const val TREIBEND = 1; const val WILD = 2

    private class Kraft(h: Takt.Companion.Huelle) { private val n = h.voll.size; private val t = h.takt; private val c = DoubleArray(n + 1); private var gross = 1e-9
        init { for (i in 0 until n) c[i + 1] = c[i] + h.voll[i]; val l = (0 until (n / t / 2).toInt()).map { roh(it * 2.0, it * 2.0 + 2) }.sorted(); if (l.isNotEmpty()) gross = maxOf(1e-9, l[(l.size * .92).toInt().coerceAtMost(l.size - 1)]) }
        fun roh(a: Double, b: Double): Double { val i = (a * t).toInt().coerceIn(0, n); val j = (b * t).toInt().coerceIn(0, n); return if (j <= i) 0.0 else (c[j] - c[i]) / (j - i) }
        /** 0 = leise, 1 = so laut wie die lauten Stellen des Lieds */
        fun bei(a: Double, b: Double) = ((10 * Math.log10(roh(a, b) / gross + 1e-4) + 14) / 14).coerceIn(0.0, 1.0) }

    fun machen(h: Takt.Companion.Huelle, t: Takt?, drops: List<Int>, q: List<Quelle>, stil: Int, sekunden: Double, mitDrop: Boolean, muster: IntArray? = null, max: Int = 80, saat: Long = 0): Ergebnis? {
        if (q.isEmpty() || h.dauer < 1.5) return null; val k = Kraft(h); val z = java.util.Random(saat * 7919 + 17)
        val drop = if (t != null && mitDrop) drops.firstOrNull { t.zeit(it) > 2 } else null
        val p = if (t != null) imTakt(h, t, drop, k, stil, sekunden, muster, max, z, saat > 1) else frei(h, k, stil, sekunden, max); if (p.isEmpty()) return null
        gestalten(p, stil, z); return Ergebnis(verteilen(p, q, z, if (saat > 1) .3 else .1), p[0].von, if (p.any { it.drop }) t!!.zeit(drop!!) else -1.0, t != null)
    }

    // ---------- Schnittzeiten ----------
    private fun imTakt(h: Takt.Companion.Huelle, t: Takt, drop: Int?, k: Kraft, stil: Int, sek: Double, muster: IntArray?, max: Int, z: java.util.Random, anders: Boolean): List<Platz> {
        // „Andere Version“: anderer Vorlauf, anderer Wechsel von langen und kurzen Stücken; auf dem Schlag bleibt alles
        val vor = if (anders) doubleArrayOf(.24, .3, .42, .5)[z.nextInt(4)] else .36; val dreh = if (anders) z.nextInt(4) else 0; val mut = if (anders) z.nextDouble() * .3 - .1 else 0.0
        val pt = t.proTakt; val per = 60 / t.bpm; val alleTakte = ((h.dauer - .1) / (per * pt)).toInt(); val takte = maxOf(1, Math.round(sek / (per * pt)).toInt()); val n = minOf(takte, maxOf(1, alleTakte)) * pt; var erste = 0; while (t.zeit(erste) < -1e-6) erste++
        var letzte = erste; while (t.zeit(letzte + 1) <= h.dauer + .02) letzte++; if (letzte <= erste) return emptyList()
        // Der Drop kommt nach gut einem Drittel; ohne Drop das kräftigste Stück des Lieds, von einer Eins an
        val a = if (drop != null && drop in erste..letzte) { val davor = maxOf(1, Math.round(n * vor / pt).toInt()) * pt; var s = drop - davor; while (s < erste) s += pt; minOf(s, maxOf(erste, letzte - n)).let { x -> if (x > drop) drop else drop - (drop - x) / pt * pt } }
            else { var b = erste; while (!t.istEins(b)) b++; var best = -1.0; var wo = b; var i = b; val zufall = z.nextDouble(); while (i + n <= letzte) { val g = k.roh(t.zeit(i), t.zeit(i + n)) * (1 + .04 * Math.abs(Math.sin(i * .37 + zufall * 6))); if (g > best) { best = g; wo = i }; i += pt }; wo }
        val e = minOf(a + n, letzte); val l = ArrayList<Platz>(); var i = a; var m = 0; val dropDrin = drop != null && drop in a until e
        val mind = when (stil) { RUHIG -> 1.7; TREIBEND -> .62; else -> .36 }
        while (i < e && l.size < max) {
            val kr = k.bei(t.zeit(i), t.zeit(i + pt)); val laut = kr + mut; val seit = i - (if (dropDrin && i >= drop!!) drop else a)
            var s = if (muster != null && muster.isNotEmpty()) maxOf(1, muster[m++ % muster.size]) else when (stil) {
                RUHIG -> if (laut < .45) 4 * pt else if (laut < .8 != (anders && (seit / pt + dreh) % 4 == 0)) 2 * pt else pt
                TREIBEND -> if (laut < .4) 2 * pt else if (laut < .72) pt else if ((seit / pt + dreh) % 4 == 3) maxOf(1, pt / 2) else if ((seit / pt + dreh) % 2 == 0) pt else maxOf(1, pt / 2)
                else -> if (laut < .35) pt else if (laut < .7) maxOf(1, pt / 2) else if ((seit + dreh * pt) % (2 * pt) < pt) maxOf(1, pt / 2) else 1 }
            if (muster == null) { while (s * per < mind) s *= 2; while (s > 1 && s * per > (if (stil == RUHIG) 8.0 else 4.5)) s = (s + 1) / 2
                // gegen Ende und vor dem Drop auf ganze Takte einrasten
                if (s >= pt && seit % pt != 0) s = pt - seit % pt }
            // zuletzt vor dem Drop einmal Luft holen: ein ganzer Takt am Stück
            val grenze = if (dropDrin && i < drop!!) drop else e; if (muster == null && dropDrin && i < drop!! && stil != RUHIG && drop - i in 1..pt) s = drop - i
            if (dropDrin && i == drop && muster == null) s = maxOf(s, if (stil == WILD) maxOf(1, pt / 2) else pt)
            s = minOf(s, grenze - i); if (grenze - i - s in 1 until minOf(s, maxOf(1, (mind / per).toInt()))) s = grenze - i
            l += Platz(t.zeit(i), t.zeit(i + s), s, kr, dropDrin && i == drop); i += s }
        return l
    }
    /** Musik ohne Takt: Schnitte dort, wo etwas einsetzt */
    private fun frei(h: Takt.Companion.Huelle, k: Kraft, stil: Int, sek: Double, max: Int): List<Platz> {
        val lang = minOf(sek, h.dauer); var a = 0.0; if (h.dauer > lang + 2) { var best = -1.0; var x = 0.0; while (x + lang <= h.dauer) { val g = k.roh(x, x + lang); if (g > best * 1.01) { best = g; a = x }; x += 1.0 } }
        val l = ArrayList<Platz>(); var x = a; val e = a + lang
        while (x < e - .05 && l.size < max) { val kr = k.bei(x, x + 3); val soll = when (stil) { RUHIG -> 6.5; TREIBEND -> 3.6; else -> 1.9 } * (1.25 - .5 * kr); var y = x + soll
            if (e - y < soll * .5) y = e else { var best = -1f; val i0 = ((x + soll * .7) * h.takt).toInt(); val i1 = minOf(h.alles.size - 1, ((x + soll * 1.3) * h.takt).toInt()); for (i in i0..i1) if (h.alles[i] > best) { best = h.alles[i]; y = i / h.takt }; if (best < .3f) y = x + soll }
            l += Platz(x, y, 1, kr, false); x = y }
        return l
    }

    /** Passende Übergänge und Effekte für einen Film, der schon geschnitten ist. [grenzen] = Schnittzeiten in der Musik (s), [drop] = Stück auf dem Drop oder -1 */
    fun passend(h: Takt.Companion.Huelle, grenzen: DoubleArray, drop: Int, stil: Int, saat: Long): List<Platz> { val k = Kraft(h); return (0 until grenzen.size - 1).map { Platz(grenzen[it], grenzen[it + 1], 1, k.bei(grenzen[it], maxOf(grenzen[it + 1], grenzen[it] + 1.5)), it == drop) }.also { gestalten(it, stil, java.util.Random(saat)) } }

    // ---------- Übergänge und Effekte ----------
    /** Zurückhaltend wie im echten Schnitt: Meist hart, die auffälligen Übergänge nur dort, wo die Musik einen neuen Abschnitt beginnt. */
    private fun gestalten(p: List<Platz>, stil: Int, z: java.util.Random) {
        val bunt = if (stil == WILD) intArrayOf(Wirkung.ZOOM, Wirkung.WISCH, Wirkung.DREH, Wirkung.WISCH) else intArrayOf(Wirkung.ZOOM, Wirkung.WISCH); var b = z.nextInt(bunt.size); var seit = 0.0; var langsam = 0; val hin = when (stil) { WILD -> 3.4; else -> 6.5 }
        for ((i, s) in p.withIndex()) {
            val v = p.getOrNull(i - 1); seit += v?.lang ?: 0.0; val genug = v != null && v.lang >= .5 && s.lang >= .5
            s.ueber = when { i == 0 -> Wirkung.HART; s.drop -> if (stil == RUHIG) Wirkung.WEICH else Wirkung.BLITZ
                stil == RUHIG -> if (i % 4 == 3) Wirkung.GLUT else Wirkung.WEICH
                genug && s.kraft - v!!.kraft > .35 -> { seit = 0.0; Wirkung.BLITZ }
                genug && seit >= hin && s.kraft > .35 -> { seit = 0.0; bunt[b++ % bunt.size] }
                genug && s.kraft < .3 && v!!.kraft < .3 -> Wirkung.WEICH
                else -> Wirkung.HART }
            if (s.drop) seit = 0.0
            if (stil != RUHIG) { if (s.drop) s.fx = Wirkung.STOSS or Wirkung.WACKELN else if (s.kraft > (if (stil == WILD) .5 else .7)) s.fx = Wirkung.STOSS or if (stil == WILD && i % 3 == 0) Wirkung.WACKELN else 0
                val vorDrop = p.getOrNull(i + 1)?.drop == true; if (vorDrop && s.lang >= 1.1) { s.rampe = Rampe.HINEIN; s.fx = 0 } else if (!s.drop && s.lang >= 1.5 && ++langsam % 5 == 0) s.rampe = Rampe.MITTE }
        }
    }

    // ---------- Welche Stelle wohin ----------
    private fun verteilen(p: List<Platz>, q: List<Quelle>, z: java.util.Random, streuung: Double): List<Teil> {
        val wahl = arrayOfNulls<Teil>(p.size); val benutzt = IntArray(q.size); val weg = Array(q.size) { ArrayList<LongArray>() }; val streu = DoubleArray(q.size) { z.nextDouble() * streuung }
        // Zuerst der Drop, dann die lauten, dann der Rest. So landet das Beste dort, wo es zählt.
        for (i in p.indices.sortedWith(compareByDescending<Int> { p[it].drop }.thenByDescending { Math.round(p[it].kraft * 4) }.thenBy { it })) {
            val s = p[i]; val brauch = Math.ceil(s.lang * 1000 * (if (s.rampe > 0) Rampe(s.rampe, Rampe.punkt(s.schlaege)).mittel else 1.0)).toLong(); var best = -1e9; var t: Teil? = null
            for ((n, e) in q.withIndex()) {
                var grund = streu[n] - .16 * benutzt[n]; val nachbar = listOfNotNull(wahl.getOrNull(i - 1), wahl.getOrNull(i + 1)).filter { it.quelle == n }; if (nachbar.isNotEmpty() && q.size > 1) grund -= .7
                if (!e.video) { val w = grund + .42 - .8 * benutzt[n] - (if (s.lang > 5) .2 else 0.0) - (if (s.drop) .3 else 0.0); if (w > best) { best = w; t = Teil(n, 0, (s.lang * 1000).toLong(), s) }; continue }
                val frei = e.bis - e.von; val lang = minOf(brauch, frei); if (lang < brauch) grund -= .6 + .5 * (1 - lang / brauch.toDouble())   // sonst bliebe das Bild am Ende stehen
                val schritt = maxOf(80L, minOf(lang / 3, frei / 60)); var a = e.von
                while (true) { a = minOf(a, e.bis - lang); var g = grund + mittel(e, a, a + lang); val ueberlappt = weg[n].sumOf { maxOf(0L, minOf(it[1], a + lang) - maxOf(it[0], a)) }; if (ueberlappt > 0) g -= .5 + 1.2 * ueberlappt / lang
                    for (x in nachbar) if (minOf(Math.abs(x.von - a), Math.abs(x.bis - a), Math.abs(x.von - a - lang)) < 700) g -= .35   // fast dieselbe Stelle direkt nebeneinander ruckelt
                    if (g > best) { best = g; t = Teil(n, a, a + lang, s) }; if (a >= e.bis - lang) break; a += schritt }
            }
            val w = t!!; wahl[i] = w; benutzt[w.quelle]++; if (q[w.quelle].video) weg[w.quelle] += longArrayOf(w.von, w.bis)
        }
        return wahl.map { it!! }
    }
    private fun mittel(e: Quelle, a: Long, b: Long): Double { if (e.zeiten.isEmpty()) return .3; var s = 0.0; var n = 0; for (i in e.zeiten.indices) if (e.zeiten[i] in a..b) { s += e.wert[i]; n++ }; if (n > 0) return s / n
        var j = 0; for (i in e.zeiten.indices) if (Math.abs(e.zeiten[i] - (a + b) / 2) < Math.abs(e.zeiten[j] - (a + b) / 2)) j = i; return e.wert[j].toDouble() }

    // ---------- Bewertung ----------
    /** Aus Bewegung, Zeichnung und Helligkeit je Probebild ein Wert 0..1. [roh]: je Quelle Zeilen (Bewegung, Zeichnung, Helles, Mittel 0..255) */
    fun bewerten(roh: List<Array<FloatArray>>, zeiten: List<LongArray>, dauer: List<Long>): List<FloatArray> {
        fun grenze(j: Int): Float { val l = roh.flatMap { r -> r.map { it[j] } }.filter { it > 0 }.sorted(); return if (l.isEmpty()) 1f else maxOf(1e-6f, l[(l.size * .9).toInt().coerceAtMost(l.size - 1)]) }
        val gb = grenze(0); val gz = grenze(1); val gh = grenze(2)
        return roh.mapIndexed { n, r -> FloatArray(r.size) { i -> val x = r[i]; var w = .55f * minOf(1f, x[0] / gb) + .25f * minOf(1f, x[1] / gz) + .2f * minOf(1f, x[2] / gh); if (x[3] < 6f) w *= .25f; if (x[3] > 235f) w *= .4f
            val z = zeiten[n][i]; if (dauer[n] > 4000 && (z < 500 || z > dauer[n] - 600)) w *= .55f; w } }   // am Anfang und Ende wackelt meist nur das Handy
    }
}
