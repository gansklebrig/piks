package de.gansklebrig.piks

// Reine Rechnungen für den Film, ohne Android-Klassen (am PC geprüft).

/** Ausschnitt und Kamerafahrt eines Stücks: wie groß und wie weit verschoben liegt das Bild? */
object Ausschnitt {
    const val RUHIG = 0; const val HINEIN = 1; const val HERAUS = 2; const val LINKS = 3; const val RECHTS = 4
    val NAMEN = listOf("Ohne Fahrt", "Hinein", "Heraus", "Nach links", "Nach rechts")
    private fun weich(p: Double) = p * p * (3 - 2 * p)
    /**
     * Ergebnis: Zoom, dazu Verschiebung nach rechts und oben als Anteil der halben Filmbreite und -höhe. [bw]×[bh] = Größe des Bilds im Film ohne Zoom, [w]×[h] = Film.
     * [zx]/[zy] −1..1 = Rand bis Rand; [p] 0..1 = wie weit ist das Stück? Es wird nie über den Bildrand hinaus geschoben.
     */
    fun bei(zoom: Float, zx: Float, zy: Float, fahrt: Int, p0: Double, bw: Double, bh: Double, w: Double, h: Double): DoubleArray {
        val p = p0.coerceIn(0.0, 1.0); val lang = .15 * p + .85 * weich(p); var z = zoom.toDouble(); var x = zx.toDouble()
        when (fahrt) { HINEIN -> z *= 1 + .22 * lang; HERAUS -> z *= 1.22 - .22 * lang; LINKS, RECHTS -> { val platz = bw * z / w; if (platz < 1.22) z *= 1.22 / platz; val a = if (fahrt == RECHTS) -1 else 1; x = (x * .35 + a * (.65 - 1.3 * lang)).coerceIn(-1.0, 1.0) } }
        val ux = maxOf(0.0, bw * z / w - 1); val uy = maxOf(0.0, bh * z / h - 1); return doubleArrayOf(z, -x * ux, zy * uy) }
}

/** „Andere Version“ mit gesperrten Stücken: die neuen Stücke werden dort gekürzt oder geteilt, wo ein gesperrtes liegt; der Film bleibt gleich lang. */
object Sperre {
    /** [alt] = Nummer des neuen Stücks oder −1; dann ist [fest] die Nummer des gesperrten. [vorn] = so viel fällt am Anfang weg */
    class Teil(val alt: Int, val fest: Int, val vorn: Long, val lang: Long)
    /** [neu] = Längen der neuen Stücke, [fest] = gewünschter Anfang und Länge der gesperrten, alles in Schlägen oder ms; kürzere Reste als [mind] gehen an den Nachbarn */
    fun einsetzen(neu: List<Long>, fest: List<Pair<Long, Long>>, mind: Long = 1): List<Teil> {
        val gesamt = neu.sum(); val folge = fest.indices.sortedBy { fest[it].first }; val lage = ArrayList<Triple<Int, Long, Long>>(); var frei = 0L; var hinter = folge.sumOf { fest[it].second }
        for (i in folge) { val l = fest[i].second; val s = fest[i].first.coerceIn(0, maxOf(0, gesamt - hinter)); var a = maxOf(frei, s); if (a - frei < mind) a = frei; lage += Triple(i, a, a + l); frei = a + l; hinter -= l }
        if (lage.isNotEmpty() && gesamt > lage.last().third && gesamt - lage.last().third < mind) { val u = lage.removeAt(lage.size - 1); lage += Triple(u.first, u.second, gesamt) }
        val o = ArrayList<Teil>(); val gesetzt = HashSet<Int>(); var z = 0L
        for ((n, l) in neu.withIndex()) { val ende = z + l; var a = z
            for ((i, von, bis) in lage) { if (bis <= a || von >= ende) continue; if (von > a) o += Teil(n, -1, a - z, von - a); if (gesetzt.add(i)) o += Teil(-1, i, 0, bis - von); a = minOf(ende, bis) }
            if (a < ende) o += Teil(n, -1, a - z, ende - a); z = ende }
        for ((i, von, bis) in lage) if (gesetzt.add(i)) o += Teil(-1, i, 0, bis - von)
        // zu kurze Reste: der Nachbar davor wird länger, damit nichts aufblitzt
        var k = 0; while (k < o.size) { val t = o[k]; if (t.alt >= 0 && t.lang < mind && o.size > 1) { val j = if (k > 0) k - 1 else 1; val q = o[j]; o[j] = Teil(q.alt, q.fest, if (k == 0 && q.alt >= 0) maxOf(0, q.vorn - t.lang) else q.vorn, q.lang + t.lang); o.removeAt(k) } else k++ }
        return o }
}

/** „Musik macht Platz“: hört im Originalton Stimmen und andere deutliche Klänge und sagt, wie laut die Musik gerade sein darf. Gleichmäßiges Rauschen zählt nicht. */
class Vortritt(private val rate: Int = 48000) {
    companion object { /** ein Wert je [SCHRITT] Sekunden */ const val SCHRITT = .02; const val TIEF = .26f }
    private val n = (rate * SCHRITT).toInt(); private val werte = ArrayList<Float>(); private var s = 0.0; private var k = 0; private var tief = 0.0; private var hoch1 = 0.0; private var hoch2 = 0.0
    private val aT = 1 - Math.exp(-2 * Math.PI * 3400 / rate); private val aH = 1 - Math.exp(-2 * Math.PI * 180 / rate)
    /** ein Abtastwert, −1..1, mit der Lautstärke, in der er im Film liegt */
    fun rein(v: Float) { tief += (v - tief) * aT; hoch1 += (tief - hoch1) * aH; val a = tief - hoch1; hoch2 += (a - hoch2) * aH; val b = a - hoch2; s += b * b; if (++k == n) { werte += Math.sqrt(s / n).toFloat(); s = 0.0; k = 0 } }
    fun verlauf(): FloatArray { if (k > 0) werte += Math.sqrt(s / k).toFloat(); val w = werte.toFloatArray(); val m = w.size; if (m == 0) return FloatArray(0)
        // Grundrauschen = leise Stellen der näheren Umgebung (vier Sekunden davor und danach), so stört ein lauter Clip den leisen nicht
        val laut = BooleanArray(m); val fenster = (4 / SCHRITT).toInt(); val hilf = FloatArray(2 * fenster + 1); var i = 0; val schritt = 10
        while (i < m) { val a = maxOf(0, i - fenster); val b = minOf(m, i + fenster + 1); var c = 0; for (j in a until b) if (w[j] > 1e-4f) hilf[c++] = w[j]; var boden = 0f; if (c > 0) { java.util.Arrays.sort(hilf, 0, c); boden = hilf[c / 5] }; val grenze = maxOf(.009f, boden * 2.3f); for (j in i until minOf(m, i + schritt)) laut[j] = w[j] > grenze; i += schritt }
        // einzelne Knackser zählen nicht; Pausen zwischen Wörtern werden überbrückt
        val gilt = BooleanArray(m); val summe = IntArray(m + 1); for (j in 0 until m) summe[j + 1] = summe[j] + if (laut[j]) 1 else 0
        for (j in 0 until m) { val a = maxOf(0, j - 12); val b = minOf(m, j + 13); if (summe[b] - summe[a] >= 6) gilt[j] = true }
        val o = FloatArray(m); val vor = (.18 / SCHRITT).toInt(); val nach = (.7 / SCHRITT).toInt(); val ziel = FloatArray(m) { 1f }; for (j in 0 until m) if (gilt[j]) for (q in maxOf(0, j - vor)..minOf(m - 1, j + nach)) ziel[q] = TIEF
        var g = ziel[0]; for (j in 0 until m) { g += (ziel[j] - g) * if (ziel[j] < g) .16f else .045f; o[j] = g }; return o }
}

/** Farben mehrerer Aufnahmen angleichen: Helligkeit ganz, Farbstich nur vorsichtig, damit Feuer Feuer bleibt */
object Angleich {
    /** [mittel] = mittleres Rot, Grün, Blau (0..1) je Aufnahme; Ergebnis: Verstärkung je Farbe */
    fun rechnen(mittel: List<FloatArray>): List<FloatArray> { if (mittel.isEmpty()) return emptyList(); fun median(l: List<Double>): Double { val s = l.sorted(); return (s[(s.size - 1) / 2] + s[s.size / 2]) / 2 }
        val hell = mittel.map { Math.log(maxOf(.02, .2126 * it[0] + .7152 * it[1] + .0722 * it[2])) }; val rg = mittel.map { Math.log((it[0] + .02) / (it[1] + .02)) }; val bg = mittel.map { Math.log((it[2] + .02) / (it[1] + .02)) }; val mh = median(hell); val mr = median(rg); val mb = median(bg)
        return mittel.indices.map { i -> val h = Math.exp((mh - hell[i]) * .85).coerceIn(.68, 1.55); val r = Math.exp((mr - rg[i]) * .6).coerceIn(.86, 1.16); val b = Math.exp((mb - bg[i]) * .6).coerceIn(.84, 1.19); val n = 1 / (.2126 * r + .7152 + .0722 * b); floatArrayOf((h * r * n).toFloat(), (h * n).toFloat(), (h * b * n).toFloat()) } }
}

/** Reihenfolge durchwürfeln: gesperrte Plätze bleiben, dieselbe Aufnahme soll möglichst nicht zweimal hintereinander kommen */
object Wuerfel {
    /** Ergebnis: welches alte Stück auf welchem Platz liegt. [strafe] = wie schlecht passt Stück (erstes) auf Platz (zweites)? */
    fun werfen(quelle: LongArray, fest: BooleanArray, z: java.util.Random, strafe: (Int, Int) -> Double = { _, _ -> 0.0 }): IntArray { val n = quelle.size; val frei = (0 until n).filter { !fest[it] }; var best = IntArray(n) { it }; if (frei.size < 2) return best; var wert = Double.MAX_VALUE
        repeat(300) { val p = IntArray(n) { it }; val m = frei.toMutableList(); m.shuffle(z); frei.forEachIndexed { i, platz -> p[platz] = m[i] }; val gleich = frei.count { p[it] == it }
            var s = gleich * .2 + (if (gleich == frei.size) 1000.0 else 0.0); for (i in 0 until n) { if (i > 0 && quelle[p[i]] == quelle[p[i - 1]]) s += 1.0; if (p[i] != i) s += strafe(p[i], i) }; if (s < wert) { wert = s; best = p } }
        return best }
}

/** Verteilt eine feste Zahl von Schlägen (oder Millisekunden) auf Stücke. Die Summe bleibt genau, jedes bekommt mindestens 1 und höchstens [hoechst]. */
object Laengen {
    /** Reicht die Obergrenze aller Stücke nicht, kommt weniger als [summe] heraus */
    fun verteilen(gewicht: DoubleArray, hoechst: LongArray, summe: Long): LongArray {
        val n = gewicht.size; val o = LongArray(n); if (n == 0) return o; val x = DoubleArray(n); val voll = BooleanArray(n); val soll = summe.coerceIn(n.toLong(), hoechst.fold(0L) { s, h -> s + maxOf(1L, h) })
        while (true) { var rest = soll.toDouble(); var g = 0.0; for (i in 0 until n) if (voll[i]) rest -= maxOf(1L, hoechst[i]) else g += maxOf(1e-9, gewicht[i]); if (g <= 0) break; var neu = false
            for (i in 0 until n) if (!voll[i]) { x[i] = rest * maxOf(1e-9, gewicht[i]) / g; if (x[i] >= maxOf(1L, hoechst[i])) { voll[i] = true; neu = true } }; if (!neu) break }
        for (i in 0 until n) o[i] = if (voll[i]) maxOf(1L, hoechst[i]) else maxOf(1L, x[i].toLong())
        var fehlt = soll - o.sum(); val folge = (0 until n).sortedByDescending { x[it] - Math.floor(x[it]) }
        while (fehlt > 0) { var tat = false; for (i in folge) { if (fehlt == 0L) break; if (o[i] < maxOf(1L, hoechst[i])) { o[i]++; fehlt--; tat = true } }; if (!tat) break }
        while (fehlt < 0) { val i = o.indices.maxByOrNull { o[it] }!!; if (o[i] <= 1) break; val w = minOf(-fehlt, maxOf(1L, (o[i] - 1) / 2)); o[i] -= w; fehlt += w }
        return o
    }
    /** Lebendiger Wechsel von kurzen und langen Stücken bei gleicher Gesamtlänge; mehr als zwei gleiche hintereinander kommen möglichst nicht vor */
    fun zufall(hoechst: LongArray, summe: Long, z: java.util.Random): LongArray {
        val n = hoechst.size; if (n < 2) return verteilen(DoubleArray(n) { 1.0 }, hoechst, summe); val arten = doubleArrayOf(.5, .5, 1.0, 1.0, 1.0, 2.0, 2.0, 3.0, 4.0); var best = LongArray(0); var wert = Int.MAX_VALUE
        // Bei langen Stücken bleiben die Schnitte auf jedem zweiten Schlag, das klingt ruhiger
        val u = if (summe >= 4L * n && hoechst.all { it >= 2 }) 2L else 1L
        repeat(40) { val o = verteilen(DoubleArray(n) { arten[z.nextInt(arten.size)] }, LongArray(n) { hoechst[it] / u }, summe / u); for (i in o.indices) o[i] *= u
            var rest = summe - o.sum(); if (rest > 0) for (i in o.indices.shuffled(z)) if (rest > 0) { val p = minOf(rest, hoechst[i] - o[i]); if (p > 0) { o[i] += p; rest -= p } }
            var s = (Math.abs(rest) * 1000).toInt() + (if (o.toSet().size < 2) 500 else 0); for (i in 2 until n) if (o[i] == o[i - 1] && o[i] == o[i - 2]) s++; if (s < wert) { wert = s; best = o } }
        return best
    }
    /**
     * Wie [zufall], aber nur aus den Längen in [erlaubt]. Die Summe bleibt, wenn sie sich mit diesen Längen und mit Abwechslung erreichen lässt;
     * liegt sie dafür zu nah am kürzesten oder längsten Wert, wird frei gemischt und der Film kürzer oder länger. Ein Stück, für das jede
     * erlaubte Länge zu lang ist, bekommt die größte Zweierlänge, die noch hineinpasst.
     */
    /**
     * Hält die Länge: Die ersten [drin] Stücke sind im Film, dahinter stehen Aufnahmen in Reserve. Zu lang: hinten fällt weg oder wird kürzer, was nicht gesperrt ist.
     * Zu kurz: erst kommt die Reserve, dann geht es von vorn los. Heraus kommen je Stück Nummer, Länge und die wievielte Wiederholung es ist.
     */
    fun halten(s: LongArray, fest: BooleanArray, hoechst: LongArray, drin: Int, ziel: Long, hoechstens: Int): List<LongArray> {
        val o = (0 until drin).mapTo(ArrayList()) { longArrayOf(it.toLong(), maxOf(1L, s[it]), 0) }; var da = o.sumOf { it[1] }; if (ziel < 1) return o
        while (da > ziel) { val j = o.indexOfLast { !fest[it[0].toInt()] }; if (j < 0) break; val zu = da - ziel; if (o[j][1] > zu) { o[j][1] -= zu; da = ziel } else { da -= o[j][1]; o.removeAt(j) } }
        val reihe = (drin until s.size).toList(); val alle = (0 until s.size).filter { it >= drin || !fest[it] }; var n = 0
        while (da < ziel && o.size < hoechstens && alle.isNotEmpty()) { val i = if (n < reihe.size) reihe[n] else alle[(n - reihe.size) % alle.size]; val runde = if (n < reihe.size) 0L else 1L + (n - reihe.size) / alle.size; val l = minOf(maxOf(1L, s[i]), maxOf(1L, hoechst[i]), ziel - da); o += longArrayOf(i.toLong(), l, runde); da += l; n++ }
        return o
    }
    fun auswahl(hoechst: LongArray, summe: Long, erlaubt: LongArray, z: java.util.Random): LongArray {
        val n = hoechst.size; if (n == 0 || erlaubt.isEmpty()) return zufall(hoechst, summe, z)
        val w = Array(n) { i -> erlaubt.filter { it <= maxOf(1L, hoechst[i]) }.sorted().toLongArray().ifLeer { longArrayOf(java.lang.Long.highestOneBit(maxOf(1L, hoechst[i]))) } }
        val klein = w.sumOf { it.first() }; val gross = w.sumOf { it.last() }; val halten = summe >= klein * 5 / 4 && summe <= maxOf(klein, gross * 4 / 5) && gross > klein
        // Ohne feste Summe höchstens das Achtfache der kürzesten Länge, sonst bestimmt ein einziges sehr langes Stück den ganzen Film
        val frei = Array(n) { i -> w[i].filter { it <= w[i].first() * 8 }.toLongArray() }
        var best = LongArray(0); var wert = Long.MAX_VALUE
        repeat(40) { val o = LongArray(n) { i -> frei[i][z.nextInt(frei[i].size)] }; var s = o.sum()
            if (halten) { var k = 0; while (s != summe && k++ < 40 * n + 200) { val i = z.nextInt(n); val v = w[i][z.nextInt(w[i].size)]; val t = s - o[i] + v; if (Math.abs(t - summe) <= Math.abs(s - summe)) { s = t; o[i] = v } } }
            var p = (if (halten) Math.abs(s - summe) * 1000 else 0L) + (if (gross > klein && o.toSet().size < 2) 500 else 0); for (i in 2 until n) if (o[i] == o[i - 1] && o[i] == o[i - 2]) p++; if (p < wert) { wert = p; best = o } }
        return best
    }
    private inline fun LongArray.ifLeer(f: () -> LongArray) = if (isEmpty()) f() else this
}
