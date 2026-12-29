package de.gansklebrig.piks

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Dasselbe Foto in anderer Qualität: kleiner gerechnet oder stärker komprimiert. Reine Rechnung, am Handy und am PC dieselbe.
 * Zuerst ein schneller Blick auf 16×16 Helligkeiten, dann bei jedem Treffer ein genauer auf ein Graubild mit [KANTE] Punkten.
 * Eine zweite Aufnahme desselben Motivs, ein Ausschnitt oder ein bearbeitetes Bild gelten nicht als dasselbe.
 */
object Motiv {
    const val KANTE = 192
    class Bild<T>(val d: T, val klein: ByteArray, val breite: Int, val hoehe: Int, val groesse: Long, val datum: Long) { val hell = klein.sumOf { it.toInt() and 255 } / 256.0; val v = breite.toDouble() / hoehe; val punkte get() = breite.toLong() * hoehe }
    /** [grau] liefert das Bild in genau dieser Größe als Graustufen (null = nicht lesbar). In jeder Gruppe steht die beste Qualität vorn: höhere Auflösung, dann die weniger komprimierte Datei. */
    fun <T> gruppen(alle: List<Bild<T>>, ab: () -> Boolean = { false }, grau: (T, Int, Int) -> IntArray?): List<List<T>> {
        val l = alle.filter { it.breite > 0 && it.hoehe > 0 }.sortedBy { it.hell }; val weg = BooleanArray(l.size); val o = ArrayList<List<T>>()
        for (i in l.indices) { if (weg[i]) continue; if (ab()) break; val a = l[i]; var r: ArrayList<Bild<T>>? = null; var ga: IntArray? = null; var j = i; val quer = a.v >= 1; val w = if (quer) KANTE else maxOf(8, (KANTE * a.v).toInt()); val h = if (quer) maxOf(8, (KANTE / a.v).toInt()) else KANTE
            while (++j < l.size && l[j].hell - a.hell <= 3) { val b = l[j]; if (weg[j] || abs(a.v / b.v - 1) > .012 || serie(a, b) || !muster(a.klein, b.klein)) continue
                if (ga == null) ga = grau(a.d, w, h) ?: break; val gb = grau(b.d, w, h) ?: continue; if (!gleich(ga, gb, w, h)) continue
                if (r == null) r = arrayListOf(a); r.add(b); weg[j] = true }
            if (r != null) o += r.sortedWith(compareByDescending<Bild<T>> { it.punkte }.thenByDescending { it.groesse }).map { it.d } }
        return o }
    /** Gleich groß und kurz nacheinander: eine Serie aus der Kamera, kein zweites Mal dasselbe Bild */
    private fun serie(a: Bild<*>, b: Bild<*>) = a.breite == b.breite && a.hoehe == b.hoehe && abs(a.datum - b.datum) in 1000L..600_000L
    private fun muster(a: ByteArray, b: ByteArray): Boolean { var d = 0; for (k in 0 until 256) { d += abs((a[k].toInt() and 255) - (b[k].toInt() and 255)); if (d > 768) return false }
        var ma = 0.0; var mb = 0.0; for (i in 0 until 256) { ma += a[i].toInt() and 255; mb += b[i].toInt() and 255 }; ma /= 256; mb /= 256; var ab = 0.0; var aa = 0.0; var bb = 0.0
        for (i in 0 until 256) { val x = (a[i].toInt() and 255) - ma; val y = (b[i].toInt() and 255) - mb; ab += x * y; aa += x * x; bb += y * y }; return aa > 256 * 9 && bb > 256 * 9 && ab / sqrt(aa * bb) > .995 }
    /** Im Mittel und in jedem Feld von 16×16 Punkten fast deckungsgleich? Nach leichtem Weichzeichnen, damit Klötzchen starker Kompression nicht zählen. */
    fun gleich(a0: IntArray, b0: IntArray, w: Int, h: Int): Boolean { val a = weich(a0, w, h); val b = weich(b0, w, h); val fx = (w + 15) / 16; val s = LongArray(fx * ((h + 15) / 16)); val n = IntArray(s.size); var alles = 0L
        for (y in 0 until h) for (x in 0 until w) { val d = abs(a[y * w + x] - b[y * w + x]); alles += d; val k = y / 16 * fx + x / 16; s[k] += d.toLong(); n[k]++ }
        return alles <= 3L * w * h && s.indices.all { s[it] <= 8L * n[it] } }
    private fun weich(g: IntArray, w: Int, h: Int) = IntArray(w * h) { i -> val x = i % w; val y = i / w; var s = 0; var n = 0; for (v in maxOf(0, y - 1)..minOf(h - 1, y + 1)) for (u in maxOf(0, x - 1)..minOf(w - 1, x + 1)) { s += g[v * w + u]; n++ }; s / n }
}
