package de.gansklebrig.piks

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Alle Licht- und Farbeinstellungen als eine Rechnung Farbe → Farbe. Daraus entsteht eine Farbtabelle (33×33×33),
 * die für Fotos, Videovorschau und fertiges Video dieselbe ist – darum sieht es überall gleich aus. Ohne Android-Klassen.
 */
class Farbe {
    val licht = FloatArray(8)       // Reihenfolge wie LICHT
    val ton = FloatArray(4)         // Reihenfolge wie TON
    val einzel = FloatArray(24)     // 8 Farben × (Farbton, Sättigung, Helligkeit)
    var filter = 0

    val leer get() = nurFormOhneFarbe() && licht[RAND] == 0f && licht[SCHAERFE] == 0f
    /** true, wenn die Farbtabelle nichts ändert (Rand und Schärfe rechnen eigenständig) */
    fun nurFormOhneFarbe() = filter == 0 && ton.all { it == 0f } && einzel.all { it == 0f } && (0..5).all { licht[it] == 0f }
    fun nimm(f: Farbe) { f.licht.copyInto(licht); f.ton.copyInto(ton); f.einzel.copyInto(einzel); filter = f.filter }
    fun kopie() = Farbe().also { it.nimm(this) }
    fun null0() { licht.fill(0f); ton.fill(0f); einzel.fill(0f); filter = 0 }
    fun schluessel() = licht.contentToString() + ton.contentToString() + einzel.contentToString() + filter

    /** a enthält r, g, b von 0 bis 1 und bekommt das Ergebnis */
    fun rechne(a: FloatArray) {
        var r = a[0]; var g = a[1]; var b = a[2]
        val m = FILTER[filter].second
        if (m != null) { val r0 = r; val g0 = g; val b0 = b; val l = .2126f * r0 + .7152f * g0 + .0722f * b0; val s = m[4]
            r = kl((l + (r0 - l) * s) * m[0] + m[3]); g = kl((l + (g0 - l) * s) * m[1] + m[3]); b = kl((l + (b0 - l) * s) * m[2] + m[3]) }
        val wa = ton[0] / 50f; val tg = ton[1] / 50f
        if (wa != 0f || tg != 0f) { r *= (1 + wa * .18f) * (1 + tg * .06f); g *= (1 + wa * .02f) * (1 - tg * .14f); b *= (1 - wa * .22f) * (1 + tg * .06f) }
        r = kurve(kl(r)); g = kurve(kl(g)); b = kurve(kl(b))
        if (einzel.any { it != 0f }) { val o = einzelfarben(r, g, b); r = o[0]; g = o[1]; b = o[2] }
        val sa = ton[2] / 50f; val dy = ton[3] / 50f
        if (sa != 0f || dy != 0f) {
            val l = .2126f * r + .7152f * g + .0722f * b; val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val satt = if (mx <= 0f) 0f else (mx - mn) / mx
            val f = (1 + if (sa > 0) sa * 1.1f else sa) * (1 + dy * (1 - satt) * (if (dy > 0) 1.1f else .8f)); r = l + (r - l) * f; g = l + (g - l) * f; b = l + (b - l) * f
        }
        a[0] = kl(r); a[1] = kl(g); a[2] = kl(b)
    }
    private fun kurve(x: Float): Float {
        var v = x; val h = licht[0] / 50f; val k = licht[1] / 50f; val li = licht[2] / 50f; val sc = licht[3] / 50f; val we = licht[4] / 50f; val sw = licht[5] / 50f
        if (we > 0) v = min(1f, v / (1 - we * .25f)) else if (we < 0) v *= 1 + we * .25f
        if (sw > 0) v = sw * .2f + v * (1 - sw * .2f) else if (sw < 0) v = max(0f, (v + sw * .2f) / (1 + sw * .2f))
        if (h != 0f) v = v.toDouble().pow(2.0.pow(-h * 1.1)).toFloat()
        if (sc != 0f) v += sc * (if (sc > 0) 1.6f else .9f) * v * (1 - v) * (1 - v) * (1 - v)
        if (li != 0f) v += li * (if (li > 0) .9f else 1.6f) * v * v * v * (1 - v)
        if (k > 0) { val s = v * v * (3 - 2 * v); v += (s * s * (3 - 2 * s) * .35f + s * .65f - v) * k } else if (k < 0) v += (.5f - v) * -k * .65f
        return kl(v)
    }
    private val o = FloatArray(3)
    private fun einzelfarben(r: Float, g: Float, b: Float): FloatArray {
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val d = mx - mn; o[0] = r; o[1] = g; o[2] = b
        if (d < .004f) return o
        var h = when (mx) { r -> (g - b) / d; g -> 2 + (b - r) / d; else -> 4 + (r - g) / d } * 60f; if (h < 0) h += 360f
        var i = 7; for (n in 0 until 7) if (h >= MITTE[n] && h < MITTE[n + 1]) { i = n; break }
        val bis = if (i == 7) 360f else MITTE[i + 1]; val t = (h - MITTE[i]) / (bis - MITTE[i]); val j = (i + 1) % 8
        fun w(k: Int) = (einzel[i * 3 + k] * (1 - t) + einzel[j * 3 + k] * t) / 50f
        var s = d / mx; val stark = min(1f, s * 2.2f); var v = mx
        h = (h + w(0) * 32f + 360f) % 360f; s = kl(s * (1 + w(1) * if (w(1) > 0) 1f else 1f)); val he = w(2) * stark; v = if (he > 0) v + (1 - v) * he * .5f else v * (1 + he * .6f); if (he > 0) s *= 1 - he * .25f
        val c = v * s; val x = c * (1 - abs((h / 60f) % 2 - 1)); val n = v - c
        when ((h / 60f).toInt()) { 0 -> { o[0] = c; o[1] = x; o[2] = 0f }; 1 -> { o[0] = x; o[1] = c; o[2] = 0f }; 2 -> { o[0] = 0f; o[1] = c; o[2] = x }; 3 -> { o[0] = 0f; o[1] = x; o[2] = c }; 4 -> { o[0] = x; o[1] = 0f; o[2] = c }; else -> { o[0] = c; o[1] = 0f; o[2] = x } }
        o[0] += n; o[1] += n; o[2] += n; return o
    }

    /** Farbtabelle als 0xAARRGGBB, Zeile für Zeile: Breite N·N (Blau-Scheiben nebeneinander, darin Rot), Höhe N (Grün) */
    fun tabelle(): IntArray {
        val t = IntArray(N * N * N); val a = FloatArray(3); val m = (N - 1).toFloat()
        for (g in 0 until N) for (b in 0 until N) for (r in 0 until N) { a[0] = r / m; a[1] = g / m; a[2] = b / m; rechne(a)
            t[g * N * N + b * N + r] = (255 shl 24) or ((a[0] * 255 + .5f).toInt() shl 16) or ((a[1] * 255 + .5f).toInt() shl 8) or (a[2] * 255 + .5f).toInt() }
        return t
    }

    companion object {
        const val N = 33; const val RAND = 6; const val SCHAERFE = 7
        val LICHT = listOf("Helligkeit", "Kontrast", "Lichter", "Schatten", "Weiß", "Schwarz", "Rand", "Schärfe"); val TON = listOf("Wärme", "Tönung", "Sättigung", "Leuchtkraft")
        val FARBEN = listOf("Rot", "Orange", "Gelb", "Grün", "Türkis", "Blau", "Lila", "Pink"); val JE = listOf("Farbton", "Sättigung", "Helligkeit")
        private val MITTE = floatArrayOf(0f, 30f, 58f, 120f, 178f, 225f, 275f, 325f)
        /** Verstärkung r, g, b, Anhebung, Sättigung */
        val FILTER: List<Pair<String, FloatArray?>> = listOf("Ohne" to null, "Gold" to floatArrayOf(1.12f, 1f, .76f, .016f, .75f), "Kräftig" to floatArrayOf(1.08f, 1.08f, 1.08f, -.04f, 1.45f), "Warm" to floatArrayOf(1.1f, 1.02f, .88f, 0f, 1.1f),
            "Kino" to floatArrayOf(1.1f, 1f, .92f, -.024f, .8f), "Matt" to floatArrayOf(.86f, .85f, .82f, .118f, .75f), "Schwarzweiß" to floatArrayOf(1f, 1f, 1f, 0f, 0f), "Kontrast SW" to floatArrayOf(1.45f, 1.45f, 1.45f, -.204f, 0f), "Sepia" to floatArrayOf(1.1f, .95f, .72f, .024f, 0f))
        private fun kl(v: Float) = if (v < 0f) 0f else if (v > 1f) 1f else v
    }
}

/** Wendet die Farbtabelle auf Bildpunkte an – ganzzahlig und damit flott. */
object Tabelle {
    fun anwenden(px: IntArray, ab: Int, bis: Int, t: IntArray) {
        val n = Farbe.N; val nn = n * n
        for (i in ab until bis) {
            val p = px[i]; val r0 = p ushr 16 and 255; val g0 = p ushr 8 and 255; val b0 = p and 255
            // 255 → genau 32 · 65536: obere Bits = Stützstelle, untere 16 = Rest
            val r = r0 * 8224 + (r0 + 1 ushr 3); val g = g0 * 8224 + (g0 + 1 ushr 3); val b = b0 * 8224 + (b0 + 1 ushr 3)
            val ri = min(r ushr 16, n - 2); val gi = min(g ushr 16, n - 2); val bi = min(b ushr 16, n - 2); val rf = (r - (ri shl 16)) ushr 8; val gf = (g - (gi shl 16)) ushr 8; val bf = (b - (bi shl 16)) ushr 8
            val k = gi * nn + bi * n + ri
            // Tetraeder-Verfahren: vier Stützstellen statt acht
            val a: Int; val c: Int; val w0: Int; val w1: Int; val w2: Int; val w3: Int; val e = k + nn + n + 1
            if (rf >= gf) { if (gf >= bf) { a = k + 1; c = k + 1 + nn; w0 = 256 - rf; w1 = rf - gf; w2 = gf - bf; w3 = bf } else if (rf >= bf) { a = k + 1; c = k + 1 + n; w0 = 256 - rf; w1 = rf - bf; w2 = bf - gf; w3 = gf } else { a = k + n; c = k + n + 1; w0 = 256 - bf; w1 = bf - rf; w2 = rf - gf; w3 = gf } }
            else { if (bf >= gf) { a = k + n; c = k + n + nn; w0 = 256 - bf; w1 = bf - gf; w2 = gf - rf; w3 = rf } else if (bf >= rf) { a = k + nn; c = k + nn + n; w0 = 256 - gf; w1 = gf - bf; w2 = bf - rf; w3 = rf } else { a = k + nn; c = k + nn + 1; w0 = 256 - gf; w1 = gf - rf; w2 = rf - bf; w3 = bf } }
            val q0 = t[k]; val q1 = t[a]; val q2 = t[c]; val q3 = t[e]
            val rb = ((q0 and 0xFF00FF).toLong() * w0 + (q1 and 0xFF00FF).toLong() * w1 + (q2 and 0xFF00FF).toLong() * w2 + (q3 and 0xFF00FF).toLong() * w3) ushr 8
            val gr = ((q0 ushr 8 and 255) * w0 + (q1 ushr 8 and 255) * w1 + (q2 ushr 8 and 255) * w2 + (q3 ushr 8 and 255) * w3) ushr 8
            px[i] = (p and -0x1000000) or (rb.toInt() and 0xFF00FF) or (gr shl 8)
        }
    }
    /** Unscharf-Maske: q enthält Zeilen y0-o … ; schreibt Zeilen [y0, y1) nach z */
    fun schaerfen(q: IntArray, z: IntArray, b: Int, h: Int, o: Int, staerke: Float) {
        val s = (staerke * 256 * if (staerke > 0) 1.3f else .8f).toInt()
        for (y in 0 until h) { val ob = max(0, y - o) * b; val un = min(h - 1, y + o) * b; val ze = y * b
            for (x in 0 until b) { val p = q[ze + x]; val l = q[ze + max(0, x - o)]; val r = q[ze + min(b - 1, x + o)]; val u = q[ob + x]; val d = q[un + x]; var e = p and -0x1000000
                var sh = 0; while (sh < 24) { val m = p ushr sh and 255; val v = m + (((m * 4 - (l ushr sh and 255) - (r ushr sh and 255) - (u ushr sh and 255) - (d ushr sh and 255)) * s) shr 10); e = e or ((if (v < 0) 0 else if (v > 255) 255 else v) shl sh); sh += 8 }
                z[ze + x] = e } }
    }
}
