package de.gansklebrig.piks

import java.io.InputStream
import java.io.OutputStream

/** Ein Stück in der Tonleiste: [von]..[bis] ms der Quelle, klingt ab [ab] ms im Film. [ein]/[aus] = Ein- und Ausblenden in ms, [zeile] = Spur, nur für die Anzeige. */
open class TonTeil {
    var von = 0L; var bis = 0L; var ab = 0L; var laut = 1f; var ein = 0; var aus = 0; var zeile = 0
    /** woher der Ton kommt; nur zum Erkennen geteilter Stücke */ open val quelle: Any get() = this
    val lang get() = bis - von
    val ende get() = ab + lang
    fun wie(o: TonTeil) { von = o.von; bis = o.bis; ab = o.ab; laut = o.laut; ein = o.ein; aus = o.aus; zeile = o.zeile }
    /** Unsinniges geraderücken; [quelle] = Länge der Quelle, [hoechstens] = so weit reicht ein Film */
    fun richten(quelle: Long, hoechstens: Long = 6 * 3_600_000L) {
        von = von.coerceIn(0, maxOf(0, quelle - Tonband.KLEINST)); bis = bis.coerceIn(minOf(quelle, von + Tonband.KLEINST), maxOf(quelle, von + 1)); ab = ab.coerceIn(0, hoechstens)
        laut = if (laut.isFinite()) laut.coerceIn(0f, 2f) else 1f; ein = ein.coerceIn(0, lang.toInt()); aus = aus.coerceIn(0, lang.toInt()); zeile = zeile.coerceIn(0, Tonband.ZEILEN - 1) }
}

/**
 * Die Tonleiste: beliebig viele Tonstücke, frei verschiebbar und übereinander, unabhängig vom Bild. Reine Rechnung ohne Android, das PC-Programm übersetzt sie mit.
 * [mischen] legt alle in eine Rohdatei (48 kHz, Stereo, 16 Bit) mit halber Aussteuerung, damit sich mehrere laute Stücke nicht schon hier überschlagen; beim Abmischen zählt sie doppelt ([GEWICHT]).
 */
object Tonband {
    const val KLEINST = 100L; const val ZEILEN = 6; const val HOECHSTENS = 500; const val GEWICHT = 2f
    /** Mindestens so viele Abtastwerte blendet jeder Rand, sonst knackt es */ private const val RAND = 192
    interface Zwischen { fun aus(): OutputStream; fun ein(): InputStream; fun weg() }

    /** Geht der Ton bei [b] genau dort weiter, wo [a] aufhört? Dann war es ein Stück, und die Naht darf nicht zu hören sein. */
    fun naht(a: TonTeil, b: TonTeil) = a.quelle == b.quelle && a.bis == b.von && a.ende == b.ab
    /** Lautstärke an der Stelle [q] (Abtastwerte ab Anfang des Stücks); [vorn]/[hinten] = dort schließt eine Naht an */
    fun staerke(t: TonTeil, q: Long, n: Long, rate: Int, vorn: Boolean = false, hinten: Boolean = false): Float {
        if (q < 0 || q >= n) return 0f; val e = maxOf(if (vorn) 0L else RAND.toLong(), t.ein * rate / 1000L).toFloat(); val a = maxOf(if (hinten) 0L else RAND.toLong(), t.aus * rate / 1000L).toFloat()
        return t.laut * (if (e > 0) minOf(1f, q / e) else 1f) * (if (a > 0) minOf(1f, (n - q) / a) else 1f) }

    /** [n] Abtastwerte lang nach [ziel]. [lesen] schreibt für das Stück i ab [vonUs] genau so viele Abtastpaare hinaus. */
    fun mischen(l: List<TonTeil>, n: Long, rate: Int, ziel: OutputStream, zwischen: (Int) -> Zwischen, lesen: (i: Int, vonUs: Long, paare: Long, aus: OutputStream) -> Unit, abbruch: () -> Boolean) {
        class Lauf(val t: TonTeil, val ab: Long, val n: Long, val ganz: Long, val z: Zwischen) { var ein: InputStream? = null; val vorn = l.any { naht(it, t) }; val hinten = l.any { naht(t, it) } }
        val laeufe = ArrayList<Lauf>()
        try {
            l.forEachIndexed { i, t -> val a = t.ab * rate / 1000; val ganz = t.lang * rate / 1000; val m = minOf(ganz, n - a); if (m > 0 && t.laut > .005f) { val z = zwischen(i); laeufe += Lauf(t, a, m, ganz, z); z.aus().buffered(1 shl 16).use { lesen(i, t.von * 1000, m, it) } } }
            val s = FloatArray(4096); val b = ByteArray(8192); var k = 0L
            while (k < n) {
                if (abbruch()) throw InterruptedException("abgebrochen"); val m = minOf(2048L, n - k).toInt(); java.util.Arrays.fill(s, 0f)
                for (x in laeufe) { val von = maxOf(k, x.ab); val bis = minOf(k + m, x.ab + x.n); if (von >= bis) { if (x.ein != null && k >= x.ab + x.n) { x.ein!!.close(); x.ein = null }; continue }
                    val e = x.ein ?: x.z.ein().buffered(1 shl 16).also { x.ein = it }; val w = ((bis - von) * 4).toInt(); var da = 0; while (da < w) { val g = e.read(b, da, w - da); if (g < 0) break; da += g }; java.util.Arrays.fill(b, da, w, 0)
                    for (j in 0 until (bis - von).toInt()) { val g = staerke(x.t, von + j - x.ab, x.ganz, rate, x.vorn, x.hinten); val o = ((von - k).toInt() + j) * 2; for (c in 0..1) { val p = j * 4 + c * 2; s[o + c] += ((b[p].toInt() and 255) or (b[p + 1].toInt() shl 8)).toShort() * g } } }
                for (j in 0 until m * 2) { val r = Math.round(s[j] / GEWICHT).coerceIn(-32768, 32767); b[j * 2] = r.toByte(); b[j * 2 + 1] = (r shr 8).toByte() }
                ziel.write(b, 0, m * 4); k += m }
        } finally { laeufe.forEach { runCatching { it.ein?.close() }; it.z.weg() } }
    }

    /** Die Spur, in der [t] niemandem im Weg liegt; möglichst die eigene */
    fun zeile(l: List<TonTeil>, t: TonTeil): Int { fun frei(z: Int): Boolean { return l.none { it !== t && it.zeile == z && it.ab < t.ende - 1 && t.ab < it.ende - 1 } }; if (frei(t.zeile)) return t.zeile; return (0 until ZEILEN).firstOrNull(::frei) ?: t.zeile }
    /** Wie viele Spuren zu sehen sind */
    fun zeilen(l: List<TonTeil>) = (l.maxOfOrNull { it.zeile } ?: -1) + 1
    /** An der Filmzeit [bei] teilen: [t] endet dort, das Ergebnis (in [neu]) beginnt dort. false = zu nah am Rand */
    fun teilen(t: TonTeil, bei: Long, neu: TonTeil): Boolean { val x = bei - t.ab; if (x < KLEINST || t.lang - x < KLEINST) return false; neu.wie(t); neu.ab = bei; neu.von = t.von + x; neu.ein = 0; t.bis = t.von + x; t.aus = 0; neu.aus = minOf(neu.aus, neu.lang.toInt()); t.ein = minOf(t.ein, t.lang.toInt()); return true }
    /** Einrasten: die nächste der [marken] (Schnitte, Schläge, Ränder anderer Stücke) für Anfang oder Ende, höchstens [nah] ms entfernt */
    fun einrasten(ab: Long, lang: Long, marken: Iterable<Long>, nah: Long): Long { var best = ab; var d = nah + 1; for (m in marken) { val a = Math.abs(m - ab); if (a < d) { d = a; best = m }; val e = Math.abs(m - ab - lang); if (e < d) { d = e; best = m - lang } }; return maxOf(0, best) }
}
