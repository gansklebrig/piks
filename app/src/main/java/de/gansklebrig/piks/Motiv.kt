package de.gansklebrig.piks

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Dasselbe Bild oder Video in anderer Fassung, unabhängig von Name, Datum und Ordner. Reine Rechnung, am Handy und am PC dieselbe.
 *
 * Bilder: Ein kurzer Fingerabdruck (64 Bit aus 16×16 Helligkeiten, auch gedreht und gespiegelt) vergleicht jedes mit jedem, jeder Treffer wird genau nachgesehen.
 * [Fund.gleich] = dasselbe Foto, kleiner gerechnet, stärker komprimiert oder nur mit anderen Angaben in der Datei.
 * [Fund.aehnlich] = bearbeitet, leicht beschnitten, gedreht oder gespiegelt. Davon wird nie etwas von selbst markiert.
 *
 * Videos: gleich lang, dann zwölf Bilder an denselben Stellen. Entscheidend ist, ob sich auch die Bewegung deckt: Zwei Aufnahmen vom selben Stativ sind nicht dasselbe Video.
 */
object Motiv {
    const val KANTE = 192
    class Bild<T>(val d: T, val klein: ByteArray, val breite: Int, val hoehe: Int, val groesse: Long, val datum: Long) { val v = breite.toDouble() / hoehe; val punkte get() = breite.toLong() * hoehe }
    class Film<T>(val d: T, val dauer: Long, val breite: Int, val hoehe: Int, val groesse: Long) { val punkte get() = breite.toLong() * hoehe }
    /** In jeder Gruppe steht die beste Qualität vorn: höhere Auflösung, dann die weniger komprimierte Datei */
    class Fund<T>(val gleich: List<List<T>>, val aehnlich: List<List<T>>)

    fun <T> gruppen(alle: List<Bild<T>>, ab: () -> Boolean = { false }, grau: (T, Int, Int) -> IntArray?): List<List<T>> = suchen(alle, ab, {}, grau).gleich
    /** [grau] liefert das Bild in genau dieser Größe als Graustufen (null = nicht lesbar) */
    fun <T> suchen(alle: List<Bild<T>>, ab: () -> Boolean, fort: (Float) -> Unit, grau: (T, Int, Int) -> IntArray?): Fund<T> {
        val l = alle.filter { it.breite > 0 && it.hoehe > 0 && muster(it.klein) }.sortedWith(compareByDescending<Bild<T>> { it.punkte }.thenByDescending { it.groesse }); val n = l.size
        val kurz = LongArray(n) { abdruck(l[it].klein, 0) }; val gleich = LinkedHashMap<Int, ArrayList<Int>>(); val aehnl = LinkedHashMap<Int, ArrayList<Int>>(); val weg = BooleanArray(n); val nah = BooleanArray(n); val lagen = LongArray(8)
        for (i in 0 until n) { if (weg[i]) continue; if (ab()) break; if (i % 50 == 0) fort(i.toFloat() / n); val a = l[i]; for (o in 0 until 8) lagen[o] = abdruck(a.klein, o)
            for (j in i + 1 until n) { if (weg[j]) continue; val k = kurz[j]; var lage = -1; var fern = HOECHSTENS + 3; for (o in 0 until 8) { val x = java.lang.Long.bitCount(lagen[o] xor k); if (x < fern && (x <= HOECHSTENS || o == 0)) { fern = x; lage = o } }
                if (lage < 0) continue; val b = l[j]; val w = vergleich(a, b, lage, grau); if (w == 2) { gleich.getOrPut(i) { arrayListOf(i) }.add(j); weg[j] = true } else if (w == 1 && !nah[j] && !nah[i]) { aehnl.getOrPut(i) { arrayListOf(i) }.add(j); nah[j] = true } } }
        // was schon als Kopie erkannt ist, steht nicht noch einmal unter „Ähnlich“
        return Fund(gleich.values.map { g -> g.map { l[it].d } }, aehnl.values.map { g -> g.filter { !weg[it] } }.filter { it.size > 1 }.map { g -> g.map { l[it].d } }) }
    private const val HOECHSTENS = 14
    /** 2 = dasselbe, 1 = ähnlich, 0 = nichts davon. [lage]: wie [a] gedreht werden muss, damit es wie [b] liegt */
    private fun <T> vergleich(a: Bild<T>, b: Bild<T>, lage: Int, grau: (T, Int, Int) -> IntArray?): Int {
        val quer = lage >= 4; val av = if (quer) 1 / a.v else a.v
        if (lage == 0 && abs(av / b.v - 1) <= .012) { /* winzige Bilder haben keine feinen Kanten mehr */ val (w, h) = mass(a.v, (max(b.breite, b.hoehe) / 2).coerceIn(72, KANTE)); val ga = grau(a.d, w, h) ?: return 0; val gb = grau(b.d, w, h) ?: return 0; val q = abweichung(ga, gb, w, h)
            if (serie(a, b)) return if (q.first <= .5 && q.second <= 2) 2 else 0   // kurz nacheinander aufgenommen: nur wirklich dasselbe Bild zählt
            /* ganz stark komprimiert: dort sind auch größere Flecken nur Rechenfehler */ val arm = b.groesse * 8.0 / b.punkte < .25; if (q.first <= (if (arm) 4.5 else 3.0) && q.second <= (if (arm) 14.0 else 8.0)) return 2 }
        val (aw, ah) = mass(a.v, 96); val (bw, bh) = mass(b.v, 96); val ga = drehen(grau(a.d, aw, ah) ?: return 0, aw, ah, lage); val gb = grau(b.d, bw, bh) ?: return 0; val w = if (quer) ah else aw; val h = if (quer) aw else ah
        return if (deckt(ga, w, h, gb, bw, bh) || deckt(gb, bw, bh, ga, w, h)) 1 else 0 }
    private fun mass(v: Double, k: Int) = if (v >= 1) k to max(8, (k / v).toInt()) else max(8, (k * v).toInt()) to k
    /** Gleich groß und kurz nacheinander: eine Serie aus der Kamera */
    private fun serie(a: Bild<*>, b: Bild<*>) = a.breite == b.breite && a.hoehe == b.hoehe && abs(a.datum - b.datum) in 1000L..600_000L
    private fun muster(k: ByteArray): Boolean { var m = 0.0; for (x in k) m += x.toInt() and 255; m /= 256; var q = 0.0; for (x in k) { val d = (x.toInt() and 255) - m; q += d * d }; return q > 256 * 9 }
    private fun lageVon(o: Int, x: Int, y: Int, w: Int, h: Int): Int { var u = x; var v = y; if (o and 1 != 0) u = w - 1 - u; if (o and 2 != 0) v = h - 1 - v; return v * w + u }
    /** [o]: Bit 0 = links/rechts, Bit 1 = oben/unten getauscht, ab 4 zusätzlich an der Diagonale gekippt; zusammen alle acht Lagen */
    private fun drehen(g: IntArray, w: Int, h: Int, o: Int): IntArray = if (o == 0) g else if (o < 4) IntArray(w * h) { g[lageVon(o, it % w, it / w, w, h)] } else IntArray(w * h) { g[lageVon(o, it / h, it % h, w, h)] }
    private val welle = Array(9) { u -> DoubleArray(16) { cos(Math.PI * u * (2 * it + 1) / 32) } }
    /** Die 63 gröbsten Muster, jeweils stärker oder schwächer als der mittlere Wert */
    internal fun abdruck(k: ByteArray, o: Int): Long { val g = drehen(IntArray(256) { k[it].toInt() and 255 }, 16, 16, o); val z = DoubleArray(8 * 16); for (u in 0 until 8) for (y in 0 until 16) { var s = 0.0; for (x in 0 until 16) s += g[y * 16 + x] * welle[u][x]; z[u * 16 + y] = s }
        val c = DoubleArray(63); for (i in 1 until 64) { val u = i % 8; val v = i / 8; var s = 0.0; for (y in 0 until 16) s += z[u * 16 + y] * welle[v][y]; c[i - 1] = s }; val mitte = c.sortedArray()[31]; var r = 0L; for (i in 0 until 63) if (c[i] > mitte) r = r or (1L shl i); return r }
    private fun weich(g: IntArray, w: Int, h: Int, r: Int = 1): DoubleArray { val s = DoubleArray((w + 1) * (h + 1)); for (y in 0 until h) { var z = 0.0; for (x in 0 until w) { z += g[y * w + x]; s[(y + 1) * (w + 1) + x + 1] = s[y * (w + 1) + x + 1] + z } }
        return DoubleArray(w * h) { val x = it % w; val y = it / w; val x0 = max(0, x - r); val x1 = min(w, x + r + 1); val y0 = max(0, y - r); val y1 = min(h, y + r + 1); (s[y1 * (w + 1) + x1] - s[y0 * (w + 1) + x1] - s[y1 * (w + 1) + x0] + s[y0 * (w + 1) + x0]) / ((x1 - x0) * (y1 - y0)) } }
    /** Mittlerer Unterschied und der im schlechtesten Feld von 16×16 Punkten. Nach leichtem Weichzeichnen, damit Klötzchen starker Kompression nicht zählen; kleine Unterschiede in Helligkeit und Kontrast gleicht es vorher aus. */
    private fun abweichung(a0: IntArray, b0: IntArray, w: Int, h: Int): Pair<Double, Double> { val a = weich(a0, w, h); val b = weich(b0, w, h); val n = a.size; val ma = a.average(); val mb = b.average(); var ab = 0.0; var bb = 0.0; for (i in 0 until n) { ab += (a[i] - ma) * (b[i] - mb); bb += (b[i] - mb) * (b[i] - mb) }
        val f = (if (bb > 0) ab / bb else 1.0).coerceIn(.9, 1.1); val plus = (ma - f * mb).coerceIn(-12.0 - 26, 12.0 + 26); val fx = (w + 15) / 16; val s = DoubleArray(fx * ((h + 15) / 16)); val z = IntArray(s.size); var alles = 0.0
        for (i in 0 until n) { val d = abs(a[i] - f * b[i] - plus); alles += d; val k = i / w / 16 * fx + i % w / 16; s[k] += d; z[k]++ }; return alles / n to s.indices.maxOf { s[it] / z[it] } }
    /** Liegt [b] ganz in [a], höchstens um ein Fünftel je Seite beschnitten? Erst grob suchen, dann müssen auch die feinen Kanten zusammenpassen. Helligkeit und Farbstich sind egal. */
    private fun deckt(a0: IntArray, aw: Int, ah: Int, b0: IntArray, bw: Int, bh: Int): Boolean { val a = weich(a0, aw, ah); val b = weich(b0, bw, bh); val v = bw.toDouble() / bh; val voll = min(aw.toDouble(), ah * v); if (voll * voll / v < .6 * aw * ah) return false
        var best = -1.0; var bs = 1.0; var bx = 0.0; var by = 0.0
        fun probe(s: Double, x: Double, y: Double, n: Int) { val fw = voll * s; val fh = fw / v; if (x < -.01 || y < -.01 || x + fw > aw + .01 || y + fh > ah + .01) return; val r = gleichlauf(a, aw, ah, b, bw, bh, x, y, fw, fh, n); if (r > best) { best = r; bs = s; bx = x; by = y } }
        var s = 1.0; while (s > .79) { val fw = voll * s; val fh = fw / v; val nx = (ceil2(aw - fw)).coerceAtLeast(0); val ny = (ceil2(ah - fh)).coerceAtLeast(0); for (i in 0..nx) for (j in 0..ny) probe(s, if (nx == 0) 0.0 else (aw - fw) * i / nx, if (ny == 0) 0.0 else (ah - fh) * j / ny, 20); s -= .04 }
        if (best < .88) return false
        for (schritt in doubleArrayOf(1.0, .5)) { val s0 = bs; val x0 = bx; val y0 = by; best = -1.0; for (ds in -2..2) for (dx in -2..2) for (dy in -2..2) probe((s0 + ds * .01 * schritt).coerceAtMost(1.0), (x0 + dx * schritt).coerceIn(0.0, max(0.0, aw - voll * (s0 + ds * .01 * schritt).coerceAtMost(1.0))), (y0 + dy * schritt).coerceIn(0.0, max(0.0, ah - voll * (s0 + ds * .01 * schritt).coerceAtMost(1.0) / v)), 40) }
        if (best < .95) return false
        val ka = weich(a0, aw, ah, 5); val kb = weich(b0, bw, bh, 5); for (i in ka.indices) ka[i] = a[i] - ka[i]; for (i in kb.indices) kb[i] = b[i] - kb[i]; val fw = voll * bs; return gleichlauf(ka, aw, ah, kb, bw, bh, bx, by, fw, fw / v, 60) >= .6 }
    private fun ceil2(x: Double) = Math.ceil(x / 2 - .01).toInt()
    /** Wie gut die Muster zusammenpassen (1 = genau), an n×n Stellen */
    private fun gleichlauf(a: DoubleArray, aw: Int, ah: Int, b: DoubleArray, bw: Int, bh: Int, x: Double, y: Double, fw: Double, fh: Double, n: Int): Double { var sa = 0.0; var sb = 0.0; var aa = 0.0; var bb = 0.0; var ab = 0.0
        for (j in 0 until n) for (i in 0 until n) { val u = (i + .5) / n; val w = (j + .5) / n; val p = punkt(a, aw, ah, x + u * fw - .5, y + w * fh - .5); val q = punkt(b, bw, bh, u * bw - .5, w * bh - .5); sa += p; sb += q; aa += p * p; bb += q * q; ab += p * q }
        val m = (n * n).toDouble(); val va = aa - sa * sa / m; val vb = bb - sb * sb / m; return if (va < m * .05 || vb < m * .05) 0.0 else (ab - sa * sb / m) / sqrt(va * vb) }
    private fun punkt(g: DoubleArray, w: Int, h: Int, x0: Double, y0: Double): Double { val x = x0.coerceIn(0.0, w - 1.0); val y = y0.coerceIn(0.0, h - 1.0); val i = min(x.toInt(), w - 2); val j = min(y.toInt(), h - 2); val u = x - i; val v = y - j; val k = j * w + i; return (g[k] * (1 - u) + g[k + 1] * u) * (1 - v) + (g[k + w] * (1 - u) + g[k + w + 1] * u) * v }

    // ---------- Videos ----------
    const val STELLEN = 12; const val SEITE = 32
    /** Die Zeitpunkte (ms), an denen Videos verglichen werden; kurz vor dem Ende ist Schluss, dort fehlen manchen Dateien Bilder */
    fun stellen(dauer: Long) = LongArray(STELLEN) { (dauer * .97 * (it + .5) / STELLEN).toLong() }
    private fun gleichLang(a: Long, b: Long) = abs(a - b) <= max(400L, max(a, b) / 150)
    /** Nur diese Videos muss man sich ansehen: Zu jedem gibt es mindestens ein fast gleich langes */
    fun <T> kandidaten(alle: List<Film<T>>): List<Film<T>> { val l = alle.filter { it.dauer > 300 }.sortedBy { it.dauer }; return l.filterIndexed { i, f -> i > 0 && gleichLang(l[i - 1].dauer, f.dauer) || i < l.size - 1 && gleichLang(l[i + 1].dauer, f.dauer) } }
    /** [bilder]: [STELLEN] Graubilder zu je [SEITE]×[SEITE] hintereinander (null = nicht lesbar) */
    fun <T> filme(alle: List<Film<T>>, ab: () -> Boolean, bilder: (T) -> ByteArray?): Fund<T> { val l = kandidaten(alle).sortedWith(compareByDescending<Film<T>> { it.punkte }.thenByDescending { it.groesse }); val g = l.map { f -> if (ab()) null else bilder(f.d)?.takeIf { it.size == STELLEN * SEITE * SEITE } }
        val weg = BooleanArray(l.size); val nah = BooleanArray(l.size); val gleich = LinkedHashMap<Int, ArrayList<Int>>(); val aehnl = LinkedHashMap<Int, ArrayList<Int>>()
        for (i in l.indices) { if (weg[i] || g[i] == null || ab()) continue; for (j in i + 1 until l.size) { if (weg[j] || g[j] == null || !gleichLang(l[i].dauer, l[j].dauer)) continue; val w = vergleich(g[i]!!, g[j]!!); if (w == 2) { gleich.getOrPut(i) { arrayListOf(i) }.add(j); weg[j] = true } else if (w == 1 && !nah[i] && !nah[j]) { aehnl.getOrPut(i) { arrayListOf(i) }.add(j); nah[j] = true } } }
        return Fund(gleich.values.map { x -> x.map { l[it].d } }, aehnl.values.map { x -> x.filter { !weg[it] } }.filter { it.size > 1 }.map { x -> x.map { l[it].d } }) }
    internal fun vergleich(a: ByteArray, b: ByteArray): Int { val n = SEITE * SEITE; val ma = DoubleArray(n); val mb = DoubleArray(n); for (t in 0 until STELLEN) for (i in 0 until n) { ma[i] += (a[t * n + i].toInt() and 255) / STELLEN.toDouble(); mb[i] += (b[t * n + i].toInt() and 255) / STELLEN.toDouble() }
        var ab = 0.0; var aa = 0.0; var bb = 0.0; var leer = 0; val je = DoubleArray(STELLEN); val fern = DoubleArray(STELLEN)
        for (t in 0 until STELLEN) { var sa = 0.0; var sb = 0.0; var qa = 0.0; var qb = 0.0; var qab = 0.0; for (i in 0 until n) { val p = (a[t * n + i].toInt() and 255).toDouble(); val q = (b[t * n + i].toInt() and 255).toDouble(); sa += p; sb += q; qa += p * p; qb += q * q; qab += p * q; fern[t] += abs(p - q) / n; val u = p - ma[i]; val v = q - mb[i]; ab += u * v; aa += u * u; bb += v * v }
            val va = qa - sa * sa / n; val vb = qb - sb * sb / n; if (va < n * 4.0 || vb < n * 4.0) leer++; je[t] = if (va < n * 4.0 && vb < n * 4.0) (if (fern[t] <= 3) 1.0 else 0.0) else if (va < n || vb < n) 0.0 else (qab - sa * sb / n) / sqrt(va * vb) }
        if (leer > STELLEN / 2) return 0   // einfarbig oder schwarz: daran lässt sich nichts erkennen
        je.sort(); fern.sort(); val mitte = je[STELLEN / 2]; val alle = (STELLEN * n).toDouble(); val ruhig = aa < alle * 2.5 && bb < alle * 2.5; val lauf = if (aa <= 0 || bb <= 0) 0.0 else ab / sqrt(aa * bb)
        if (ruhig) return if (mitte >= .98 && fern[STELLEN / 2] <= 1.5) 2 else if (mitte >= .97) 1 else 0   // nichts bewegt sich: nur fast genau gleiche Bilder zählen
        return if (mitte >= .97 && je[2] >= .9 && lauf >= .88 && fern[STELLEN / 2] <= 8) 2 else if (mitte >= .88 && lauf >= .65) 1 else 0 }
}
