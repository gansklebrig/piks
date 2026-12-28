package de.gansklebrig.piks

/**
 * Autoschnitt: verteilt die besten Stellen der Videos auf die Musik. Reine Rechnung ohne Android-Klassen.
 * Erst kommen die Schnittzeiten aus dem Lied (leise Stellen lang, laute kurz, der Drop bleibt frei stehen), dann bekommt jeder Platz eine Stelle:
 * die stärkste auf den Drop, möglichst nie zweimal dasselbe, und die Videos wechseln sich ab.
 */
object AutoSchnitt {
    /** Ein Video (oder Foto) mit Bewertung: [wert] 0..1 zu den [zeiten] (ms). Genommen wird nur aus [von]..[bis]. */
    class Quelle(val video: Boolean, val von: Long, val bis: Long, val zeiten: LongArray = LongArray(0), val wert: FloatArray = FloatArray(0), val momente: List<Moment> = emptyList(),
                 /** wie gut die Stelle einen ruhigen Einstieg oder Ausklang abgibt, zu denselben Zeiten */ val ruhig: FloatArray = wert,
                 /** Höhepunkte: Zeit (ms) und Stärke 0..1. Sie kommen möglichst genau auf einen Schlag. */ val spitzen: LongArray = LongArray(0), val staerke: FloatArray = FloatArray(0),
                 /** dieselbe Aufnahme gibt es im Material schon: bleibt draußen */ val doppelt: Boolean = false) {
        private fun summe(w: FloatArray) = DoubleArray(w.size + 1).also { for (i in w.indices) it[i + 1] = it[i] + w[i] }
        private val sw = summe(wert); private val sr = if (ruhig === wert) sw else summe(ruhig)
        private fun ab(t: Long): Int { var a = 0; var b = zeiten.size; while (a < b) { val m = (a + b) / 2; if (zeiten[m] < t) a = m + 1 else b = m }; return a }
        /** Durchschnitt zwischen [a] und [b] ms; liegt dort kein Probebild, zählt das nächste */
        internal fun mittel(a: Long, b: Long, still: Boolean = false): Double { if (zeiten.isEmpty()) return .3; val i = ab(a); val j = ab(b + 1); val s = if (still) sr else sw; if (j > i) return (s[j] - s[i]) / (j - i)
            val m = (a + b) / 2; val k = if (i >= zeiten.size) zeiten.size - 1 else if (i > 0 && m - zeiten[i - 1] < zeiten[i] - m) i - 1 else i; return s[k + 1] - s[k] }
    }
    /** Von Hand markiert: kommt sicher in den Film. [zeit] ms im Video, [drop] = genau auf den Drop, [wo] = [ANFANG], [ENDE] oder egal */
    data class Moment(val zeit: Long, val art: Int = WIE_ES_PASST, val drop: Boolean = false, val wo: Int = 0)
    const val ANFANG = 1; const val ENDE = 2; /** Kürzester ruhiger Einstieg und Ausklang (s) */ private const val EINSTIEG = 3.0; private const val AUSKLANG = 3.4
    const val WIE_ES_PASST = 0; const val NORMAL = 1; const val ZEITLUPE = 2; const val BREMSEN = 3; /** Tempo der gleichmäßigen Zeitlupe */ const val LANGSAM = .5f
    class Platz(val von: Double, val bis: Double, val schlaege: Int, val kraft: Double, val drop: Boolean) { var ueber = 0; var fx = 0; var rampe = 0; var tempo = 1f; /** hier liegt ein markierter Moment */ var moment = false; /** ruhiger Einstieg oder Ausklang */ var stillWo = 0; val lang get() = bis - von }
    class Teil(val quelle: Int, val von: Long, val bis: Long, val platz: Platz)
    /** [start]/[drop] in Sekunden der Musik, drop -1 = keiner */
    class Ergebnis(val teile: List<Teil>, val start: Double, val drop: Double, val takt: Boolean, /** so viele markierte Momente sind zu sehen */ val momente: Int = 0, /** so viele doppelte Aufnahmen blieben draußen */ val doppelt: Int = 0)
    /** So oft darf ein Foto im Film vorkommen, solange es genug Video gibt */ const val FOTO_HOECHSTENS = 2
    const val RUHIG = 0; const val TREIBEND = 1; const val WILD = 2

    private class Kraft(h: Takt.Companion.Huelle) { private val n = h.voll.size; private val t = h.takt; private val c = DoubleArray(n + 1); private var gross = 1e-9
        init { for (i in 0 until n) c[i + 1] = c[i] + h.voll[i]; val l = (0 until (n / t / 2).toInt()).map { roh(it * 2.0, it * 2.0 + 2) }.sorted(); if (l.isNotEmpty()) gross = maxOf(1e-9, l[(l.size * .92).toInt().coerceAtMost(l.size - 1)]) }
        fun roh(a: Double, b: Double): Double { val i = (a * t).toInt().coerceIn(0, n); val j = (b * t).toInt().coerceIn(0, n); return if (j <= i) 0.0 else (c[j] - c[i]) / (j - i) }
        /** 0 = leise, 1 = so laut wie die lauten Stellen des Lieds */
        fun bei(a: Double, b: Double) = ((10 * Math.log10(roh(a, b) / gross + 1e-4) + 14) / 14).coerceIn(0.0, 1.0) }

    fun machen(h: Takt.Companion.Huelle, t: Takt?, drops: List<Int>, q: List<Quelle>, stil: Int, sekunden: Double, mitDrop: Boolean, muster: IntArray? = null, max: Int = 80, saat: Long = 0, anzahl: Int = 0, lupe: Int = 1, /** schon in einem anderen Feld zu sehen: Quelle, von, bis, dazu die Zeit in der Musik von, bis (alles ms) */ belegt: List<LongArray> = emptyList(), /** ruhig beginnen, ruhig ausklingen */ einstieg: Boolean = false, ausklang: Boolean = false, /** jede Aufnahme mindestens einmal, soweit die Musik reicht */ jede: Boolean = false, /** so viel länger (über 1) oder kürzer werden die Stücke als im Stil vorgesehen */ abstand: Double = 1.0): Ergebnis? {
        if (q.isEmpty() || h.dauer < 1.5) return null; val k = Kraft(h); val z = java.util.Random(saat * 7919 + 17)
        val drop = if (t != null && mitDrop) drops.firstOrNull { t.zeit(it) > 2 } else null
        val p0 = if (t != null) imTakt(h, t, drop, k, stil, sekunden, muster, max, z, saat > 1) else frei(h, k, stil, sekunden, max); if (p0.isEmpty()) return null
        val alleDoppelt = q.all { it.doppelt }; val wunsch = maxOf(q.sumOf { it.momente.size }, if (jede) q.count { !it.doppelt || alleDoppelt } else 0); val soll = maxOf(if (anzahl > 0) anzahl else if (abstand == 1.0) p0.size else maxOf(1, Math.round(p0.size / abstand).toInt()), wunsch).coerceAtMost(max); val p1 = if (soll == p0.size) p0 else zaehlen(p0, soll, t, q); val p = if (einstieg || ausklang) rahmen(p1, einstieg, ausklang, wunsch, q) else p1
        gestalten(p, stil, z, lupe); val v = verteilen(p, q, z, if (saat > 1) .3 else .1, belegt, jede); return Ergebnis(v, p[0].von, if (p.any { it.drop }) t!!.zeit(drop!!) else -1.0, t != null, zuSehen(v, q), if (alleDoppelt) 0 else q.count { it.doppelt })
    }

    /** Fügt zusammen oder teilt, bis es etwa [soll] Stücke sind. Schnitte bleiben auf den Schlägen, der Drop bleibt ein Anfang. */
    private fun zaehlen(p0: List<Platz>, soll: Int, t: Takt?, q: List<Quelle>): List<Platz> {
        val l = ArrayList(p0); val laengstes = if (q.any { !it.video }) 1e9 else q.maxOf { it.bis - it.von } / 1000.0; fun neu(a: Double, b: Double, s: Int, k: Double, d: Boolean) = Platz(a, b, s, k, d)
        while (l.size > maxOf(1, soll)) { val i = (0 until l.size - 1).filter { !l[it + 1].drop && l[it].lang + l[it + 1].lang <= laengstes }.minByOrNull { l[it].lang + l[it + 1].lang } ?: break; val a = l[i]; val b = l[i + 1]
            l[i] = neu(a.von, b.bis, a.schlaege + b.schlaege, (a.kraft * a.lang + b.kraft * b.lang) / (a.lang + b.lang), a.drop); l.removeAt(i + 1) }
        while (l.size < soll) { val i = l.indices.filter { l[it].lang >= .6 && (t == null || l[it].schlaege >= 2) }.maxByOrNull { l[it].lang * (.6 + .8 * l[it].kraft) * (if (l[it].drop) .6 else 1.0) } ?: break; val a = l[i]; val s = if (t == null) 1 else (a.schlaege + 1) / 2
            val m = if (t == null) (a.von + a.bis) / 2 else t.zeit(t.naechster(a.von) + s); if (m - a.von < .2 || a.bis - m < .2) break; l[i] = neu(a.von, m, s, a.kraft, a.drop); l.add(i + 1, neu(m, a.bis, if (t == null) 1 else a.schlaege - s, a.kraft, false)) }
        return l
    }

    /** Am Anfang und Ende so viele Stücke zusammenlegen, dass Ruhe einkehrt. Der Drop bleibt ein Anfang, und für jeden Moment bleibt ein Platz. */
    private fun rahmen(p: List<Platz>, einstieg: Boolean, ausklang: Boolean, wunsch: Int, q: List<Quelle>): List<Platz> {
        val l = ArrayList(p); val ganz = p.last().bis - p[0].von; val hoechstens = if (q.any { !it.video }) 1e9 else q.maxOf { it.bis - it.von } / 1000.0; val mind = maxOf(2, wunsch)
        fun eins(i: Int): Boolean { val a = l[i]; val b = l[i + 1]; if (b.drop || l.size <= mind || a.lang + b.lang > hoechstens) return false; l[i] = Platz(a.von, b.bis, a.schlaege + b.schlaege, (a.kraft * a.lang + b.kraft * b.lang) / (a.lang + b.lang), a.drop); l.removeAt(i + 1); return true }
        if (einstieg && !l[0].drop) { while (l.size > 1 && l[0].lang < minOf(EINSTIEG, ganz * .22)) if (!eins(0)) break; l[0].stillWo = ANFANG }
        if (ausklang && l.size > 1 && !l.last().drop) { while (l.size > 2 && l.last().lang < minOf(AUSKLANG, ganz * .25)) if (!eins(l.size - 2)) break; l.last().stillWo = ENDE }
        return l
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
    fun passend(h: Takt.Companion.Huelle, grenzen: DoubleArray, drop: Int, stil: Int, saat: Long): List<Platz> { val k = Kraft(h); return (0 until grenzen.size - 1).map { Platz(grenzen[it], grenzen[it + 1], 1, k.bei(grenzen[it], maxOf(grenzen[it + 1], grenzen[it] + 1.5)), it == drop) }.also { gestalten(it, stil, java.util.Random(saat), 0) } }

    // ---------- Übergänge und Effekte ----------
    /** Zurückhaltend wie im echten Schnitt: Meist hart, die auffälligen Übergänge nur dort, wo die Musik einen neuen Abschnitt beginnt. */
    private fun gestalten(p: List<Platz>, stil: Int, z: java.util.Random, lupe: Int) {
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
                val vorDrop = p.getOrNull(i + 1)?.drop == true; if (vorDrop && s.lang >= 1.1 && lupe > 0) { s.rampe = Rampe.HINEIN; s.fx = 0 } else if (lupe == 1 && !s.drop && s.lang >= 1.5 && ++langsam % 5 == 0) s.rampe = Rampe.MITTE else if (lupe == 2 && !s.drop && s.lang >= .9 && ++langsam % 2 == 1) { if (s.kraft < .45) s.tempo = LANGSAM else s.rampe = Rampe.MITTE } }
            else if (lupe > 0 && s.lang >= 1.2 && ++langsam % (if (lupe == 2) 2 else 4) == 0) s.tempo = LANGSAM
            if (s.stillWo != 0) { s.fx = 0; s.rampe = 0; s.tempo = if (lupe > 0) LANGSAM else 1f; if (s.stillWo == ENDE && s.ueber != Wirkung.BLITZ) s.ueber = Wirkung.WEICH }
        }
    }

    // ---------- Welche Stelle wohin ----------
    private fun verteilen(p: List<Platz>, q: List<Quelle>, z: java.util.Random, streuung: Double, belegt: List<LongArray>, jede: Boolean): List<Teil> {
        val wahl = arrayOfNulls<Teil>(p.size); val benutzt = IntArray(q.size); val weg = Array(q.size) { ArrayList<LongArray>() }; val streu = DoubleArray(q.size) { z.nextDouble() * streuung }
        for (b in belegt) if (b[0].toInt() in q.indices) { weg[b[0].toInt()] += longArrayOf(b[1], b[2]) }
        momenteSetzen(p, q, z, wahl, benutzt, weg); val alleDoppelt = q.all { it.doppelt }; val raus = BooleanArray(q.size) { q[it].doppelt && !alleDoppelt }; var offen = q.indices.count { benutzt[it] == 0 && !raus[it] }
        // Fotos fallen beim zweiten Wiedersehen auf, Videos zeigen jedes Mal eine andere Szene. Reicht das Video nicht für den Rest, dürfen Fotos gleichmäßig öfter.
        val fotos = q.indices.count { !q[it].video && !raus[it] }; val jeStueck = p.sumOf { bedarf(it) }.toDouble() / p.size; val ausVideo = (q.indices.filter { q[it].video && !raus[it] }.sumOf { q[it].bis - q[it].von } / jeStueck).toInt(); val fotoGrenze = if (fotos == 0) 0 else maxOf(FOTO_HOECHSTENS, (maxOf(0, p.size - ausVideo) + fotos - 1) / fotos)
        // Zuerst der Drop, dann die lauten, dann der Rest. So landet das Beste dort, wo es zählt.
        for (i in p.indices.sortedWith(compareByDescending<Int> { p[it].drop }.thenByDescending { Math.round(p[it].kraft * 4) }.thenBy { it })) {
            if (wahl[i] != null) continue; val s = p[i]; val brauch = bedarf(s); var best = -1e9; var t: Teil? = null; val versatz = schlagStellen(s)
            for ((n, e) in q.withIndex()) { if (raus[n]) continue
                var grund = streu[n] - .16 * benutzt[n]; if (jede && offen > 0 && benutzt[n] > 0) grund -= 9.0; if (q.size > 1 && belegt.any { it.size > 4 && it[0].toInt() == n && minOf(it[4] / 1000.0, s.bis) - maxOf(it[3] / 1000.0, s.von) > .3 * s.lang }) grund -= .5;   // gleichzeitig nicht dasselbe Video in zwei Feldern
                val nachbar = listOfNotNull(wahl.getOrNull(i - 1), wahl.getOrNull(i + 1)).filter { it.quelle == n }; if (nachbar.isNotEmpty() && q.size > 1) grund -= .7
                if (!e.video) { if (benutzt[n] >= fotoGrenze) grund -= 20.0; val w = grund + .42 - .8 * benutzt[n] - (if (s.lang > 5) .2 else 0.0) - (if (s.drop) .3 else 0.0); if (w > best) { best = w; t = Teil(n, 0, (s.lang * 1000).toLong(), s) }; continue }
                val frei = e.bis - e.von; val lang = minOf(brauch, frei); if (lang < brauch) grund -= .6 + .5 * (1 - lang / brauch.toDouble())   // sonst bliebe das Bild am Ende stehen
                fun ansehen(x0: Long, extra: Double) { val a = x0.coerceIn(e.von, e.bis - lang); var g = grund + extra + e.mittel(a, a + lang, s.stillWo != 0); if (g <= best) return
                    for (x in weg[n]) { val u = minOf(x[1], a + lang) - maxOf(x[0], a); if (u > 0) g -= 1.2 * u / lang }; if (weg[n].any { it[1] > a && it[0] < a + lang }) g -= .5
                    for (x in nachbar) if (minOf(Math.abs(x.von - a), Math.abs(x.bis - a), Math.abs(x.von - a - lang)) < 700) g -= .35   // fast dieselbe Stelle direkt nebeneinander ruckelt
                    if (g > best) { best = g; t = Teil(n, a, a + lang, s) } }
                // Höhepunkte zuerst: so gelegt, dass sie auf einem Schlag im Stück liegen, beim Drop gleich am Anfang
                if (s.stillWo == 0) for ((k, z0) in e.spitzen.withIndex()) if (z0 in e.von..e.bis) for (o in versatz) { val x0 = z0 - o; if (x0 >= e.von && x0 + lang <= e.bis) ansehen(x0, (if (s.drop) .34 else .2) * e.staerke[k]) }
                val schritt = maxOf(80L, minOf(lang / 3, frei / 60)); var a = e.von
                while (true) { a = minOf(a, e.bis - lang); ansehen(a, 0.0); if (a >= e.bis - lang) break; a += schritt }
            }
            val w = t!!; wahl[i] = w; if (benutzt[w.quelle]++ == 0) offen--; if (q[w.quelle].video) weg[w.quelle] += longArrayOf(w.von, w.bis)
        }
        return wahl.map { it!! }
    }
    /** So viel Video (ms) läuft vom Anfang des Stücks bis zu den Schlägen darin, an denen ein Höhepunkt gut sitzt; höchstens drei, die nächsten an der Mitte vorn */
    private fun schlagStellen(s: Platz): LongArray { fun video(p: Double) = (if (s.rampe > 0) Rampe(s.rampe, Rampe.punkt(s.schlaege)).video(p) * s.lang * 1000 else p * s.lang * 1000 * s.tempo).toLong()
        if (s.drop) return longArrayOf(60); if (s.rampe == Rampe.MITTE) return longArrayOf(video(Rampe.punkt(s.schlaege)))
        val l = (1 until s.schlaege).map { it / s.schlaege.toDouble() }.filter { it in .12.. .8 && it * s.lang >= .2 }.sortedBy { Math.abs(it - .4) }.take(3); return if (l.isEmpty()) longArrayOf(video(.4)) else LongArray(l.size) { video(l[it]) } }
    /** So viel Video (ms) steckt in diesem Platz */
    private fun bedarf(s: Platz) = Math.ceil(s.lang * 1000 * (if (s.rampe > 0) Rampe(s.rampe, Rampe.punkt(s.schlaege)).mittel else s.tempo.toDouble())).toLong()
    /** Markierte Momente zuerst: jeder bekommt einen Platz, an dem er gut zu sehen ist, etwas vor der Mitte oder genau in der Zeitlupe. */
    private fun momenteSetzen(p: List<Platz>, q: List<Quelle>, z: java.util.Random, wahl: Array<Teil?>, benutzt: IntArray, weg: Array<ArrayList<LongArray>>) {
        val offen = ArrayList<Pair<Int, Moment>>(); q.forEachIndexed { n, e -> e.momente.filter { it.zeit in e.von..e.bis }.sortedBy { it.zeit }.forEach { offen += n to it } }; if (offen.isEmpty()) return
        // Liegen zwei dicht beieinander, zeigt ein Stück beide
        fun schonZuSehen(n: Int, m: Moment) = wahl.any { it != null && it.quelle == n && m.art == WIE_ES_PASST && !m.drop && m.wo == 0 && m.zeit in it.von + 80..it.bis - 80 }
        val frei0 = p.size > 2
        for ((n, m) in offen.sortedWith(compareByDescending<Pair<Int, Moment>> { it.second.drop || it.second.wo != 0 }.thenByDescending { it.second.art >= ZEITLUPE })) {
            if (schonZuSehen(n, m)) continue
            val i = p.indices.filter { wahl[it] == null }.maxByOrNull { i -> val s = p[i]; var g = s.kraft * .5 + minOf(s.lang, 2.4) / 2.4 * .6 + z.nextDouble() * .12; if (m.wo == ANFANG && i == 0 || m.wo == ENDE && i == p.size - 1) g += 20.0 else if (m.wo == 0 && frei0 && (i == 0 || i == p.size - 1)) g -= .4; if (s.drop) g += if (m.drop) 9.0 else .5; if (s.lang < .7) g -= .5; if (m.art >= ZEITLUPE && s.lang < 1.2) g -= .8
                for (k in listOf(i - 1, i + 1)) wahl.getOrNull(k)?.let { if (it.quelle == n && q.size > 1) g -= .7; g -= .1 }; g } ?: return
            val s = p[i]; val e = q[n]; when (m.art) { NORMAL -> { s.rampe = 0; s.tempo = 1f }; ZEITLUPE -> { s.rampe = 0; s.tempo = LANGSAM }; BREMSEN -> { s.rampe = Rampe.MITTE; s.tempo = 1f } }; s.moment = true
            val davor = if (s.rampe > 0) Rampe(s.rampe, Rampe.punkt(s.schlaege)).video(if (s.rampe == Rampe.HINEIN) .8 else Rampe.punkt(s.schlaege)) * s.lang * 1000 else s.lang * 1000 * s.tempo * (if (m.drop) .12 else .4)
            val l = minOf(bedarf(s), e.bis - e.von); val a = (m.zeit - davor.toLong()).coerceIn(e.von, e.bis - l); wahl[i] = Teil(n, a, a + l, s); benutzt[n]++; weg[n] += longArrayOf(a, a + l)
        }
    }
    private fun zuSehen(v: List<Teil>, q: List<Quelle>) = q.withIndex().sumOf { (n, e) -> e.momente.count { m -> v.any { it.quelle == n && m.zeit in it.von..it.bis } } }

    // ---------- Bewertung ----------
    /** Spalten je Probebild: eigene Bewegung im Bild (ohne die der Kamera), Zeichnung, warmes Licht 0..1, Helligkeit 0..255, Wackeln (Bildbreiten je Zehntelsekunde), Lautstärke 0..1, Einsatz im Ton 0..1 */
    const val BEWEGT = 0; const val ZEICHNUNG = 1; const val LICHT = 2; const val HELL = 3; const val WACKELT = 4; const val LAUT = 5; const val EINSATZ = 6; const val SPALTEN = 7
    class Note(val wert: FloatArray, val ruhig: FloatArray, val spitzen: LongArray, val staerke: FloatArray)
    /** Macht aus den Messwerten aller Aufnahmen Noten von 0 bis 1. Verglichen wird quer über alle, damit eine lahme Aufnahme nicht so gut abschneidet wie eine starke. */
    fun bewerten(roh: List<Array<FloatArray>>, zeiten: List<LongArray>, dauer: List<Long>): List<Note> {
        fun grenze(j: Int, l0: List<Array<FloatArray>> = roh, q: Double = .9): Float { val l = l0.flatMap { r -> r.map { it[j] } }.filter { it > 0 }.sorted(); return if (l.isEmpty()) 1f else maxOf(1e-6f, l[(l.size * q).toInt().coerceAtMost(l.size - 1)]) }
        val gb = grenze(BEWEGT); val gz = grenze(ZEICHNUNG); val gh = grenze(LICHT); fun wackel(x: FloatArray) = ((x[WACKELT] - .007f) / .03f).coerceIn(0f, 1f)
        return roh.mapIndexed { n, r -> val scharf = grenze(ZEICHNUNG, listOf(r), .8); val w = FloatArray(r.size); val ru = FloatArray(r.size); val mitTon = r.any { it[LAUT] > 0 }
            for (i in r.indices) { val x = r[i]; val be = minOf(1f, x[BEWEGT] / gb); val ze = minOf(1f, x[ZEICHNUNG] / gz); val li = minOf(1f, x[LICHT] / gh); val wa = wackel(x)
                var g = 1f; if (x[HELL] < 6f) g *= .25f; if (x[HELL] > 235f) g *= .4f; if (x[ZEICHNUNG] < scharf * .45f) g *= .65f   // zu dunkel, überstrahlt, unscharf
                val z = zeiten[n][i]; if (dauer[n] > 4000 && (z < 500 || z > dauer[n] - 600)) g *= .55f   // am Anfang und Ende wackelt meist nur das Handy
                w[i] = (.46f * be + .18f * ze + .18f * li + (if (mitTon) .18f * x[LAUT] else .18f * be)) * g * (1 - .62f * wa); ru[i] = (.4f * ze + .3f * li + .3f * (1 - be * .6f)) * g * (1 - .7f * wa) }
            // Höhepunkt: ein Ausschlag in Bewegung oder Ton, deutlich über dem, was in dieser Aufnahme sonst los ist
            val a = FloatArray(r.size) { i -> val x = r[i]; maxOf(minOf(1f, x[BEWEGT] / gb) * w[i].coerceAtLeast(.3f) / .75f * (1 - .8f * wackel(x)), .9f * x[EINSATZ]).coerceAtMost(1f) }; val m = if (a.isEmpty()) 0f else a.average().toFloat(); val sd = if (a.isEmpty()) 0f else Math.sqrt(a.map { (it - m) * (it - m).toDouble() }.average()).toFloat()
            val l = ArrayList<Int>(); for (i in a.indices.sortedByDescending { a[it] }) { if (a[i] < .35f || a[i] < m + sd || l.size >= 40) break; if (l.none { Math.abs(zeiten[n][it] - zeiten[n][i]) < 700 }) l += i }; l.sort()
            Note(w, ru, LongArray(l.size) { zeiten[n][l[it]] }, FloatArray(l.size) { a[l[it]] }) }
    }
}
