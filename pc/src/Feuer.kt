package de.gansklebrig.piks.pc

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Feuer-Look für Filme, dieselbe Rechnung wie die Grafikprogramme am Handy (`Look` im FilmMaler): Dunkles wird schwarz, Flammen leuchten nach außen,
 * auf Wunsch ziehen sie [spur] Sekunden lang Lichtspuren. Eine Fläche je Abschnitt des Films, weil die Spuren vom Bild davor abhängen; mit jedem Stück beginnen sie neu.
 */
class Feuer(private val w: Int, private val h: Int, private val kraft: Float, private val spur: Float) {
    private val b4 = max(16, w / 4); private val h4 = max(16, h / 4); private val b8 = max(16, w / 8); private val h8 = max(16, h / 8); private val hell = FloatArray(b4 * h4 * 3); private val quer = FloatArray(b8 * h8 * 3); private val schein = FloatArray(b8 * h8 * 3)
    private val b2 = w / 2; private val h2 = h / 2; private val spuren = if (spur > 0) FloatArray(b2 * h2 * 3) else FloatArray(0); private var leer = true
    private val kern = FloatArray(11) { exp(-(it / 1.35f) * (it / 1.35f) / 26f) }
    fun neu() { leer = true }
    private fun stufe(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    fun malen(s: IntArray, dt: Double) {
        // Helles herauslösen, warmes Licht stärker, aus vier Nachbarn gemittelt
        viele(16) { t -> for (y in h4 * t / 16 until h4 * (t + 1) / 16) for (x in 0 until b4) { val mx = ((x + .5f) * w / b4).toInt(); val my = ((y + .5f) * h / h4).toInt(); var r = 0f; var g = 0f; var b = 0f
            for (k in 0 until 4) { val c = s[(my + if (k < 2) -1 else 1).coerceIn(0, h - 1) * w + (mx + if (k % 2 == 0) -1 else 1).coerceIn(0, w - 1)]; val cr = (c ushr 16 and 255) / 255f; val cg = (c ushr 8 and 255) / 255f; val cb = (c and 255) / 255f; val l = max(cr, max(cg, cb)); if (l <= .5f) continue; val m = stufe(.5f, .92f, l) * (.45f + .55f * stufe(-.02f, .22f, cr - cb)) / 4; r += cr * m; g += cg * m; b += cb * m }
            val i = (y * b4 + x) * 3; hell[i] = r; hell[i + 1] = g; hell[i + 2] = b } }
        weich(hell, b4, h4, quer, true); weich(quer, b8, h8, schein, false)
        if (spur > 0) { val halt = if (leer) 0f else exp(-2.2 * dt / spur).toFloat(); leer = false
            viele(16) { t -> for (y in h2 * t / 16 until h2 * (t + 1) / 16) for (x in 0 until b2) { val c = s[y * 2 * w + x * 2]; val r = (c ushr 16 and 255) / 255f; val g = (c ushr 8 and 255) / 255f; val b = (c and 255) / 255f; val l = max(r, max(g, b)); val m = if (l <= .55f) 0f else stufe(.55f, .85f, l) * stufe(-.02f, .12f, r - b * .9f); val i = (y * b2 + x) * 3
                spuren[i] = max(r * m, max(spuren[i] * halt - .004f, 0f)); spuren[i + 1] = max(g * m, max(spuren[i + 1] * halt - .004f, 0f)); spuren[i + 2] = max(b * m, max(spuren[i + 2] * halt - .004f, 0f)) } } }
        viele(32) { t -> val g3 = FloatArray(3); for (y in h * t / 32 until h * (t + 1) / 32) for (x in 0 until w) { val c = s[y * w + x]; var r = (c ushr 16 and 255) / 255f; var g = (c ushr 8 and 255) / 255f; var b = (c and 255) / 255f
            if (spur > 0) { hol(spuren, b2, h2, x, y, g3); r = max(r, g3[0]); g = max(g, g3[1] * .86f); b = max(b, g3[2] * .66f) }
            hol(schein, b8, h8, x, y, g3); val l = max(r, max(g, b)); val gl = max(g3[0], max(g3[1], g3[2])); val m = 1 + (stufe(.06f, .5f, l + gl * .5f) - 1) * kraft; r *= m; g *= m; b *= m
            val warm = stufe(0f, .22f, r - b) * stufe(.3f, .75f, l) * kraft; r += r * .14f * warm; b -= b * .2f * warm; r += g3[0] * .6f * kraft; g += g3[1] * .42f * kraft; b += g3[2] * .228f * kraft
            s[y * w + x] = (min(255, (r * 255 + .5f).toInt()) shl 16) or (min(255, (g * 255 + .5f).toInt()) shl 8) or min(255, (b * 255 + .5f).toInt()) } }
    }
    /** weichgezeichnet und auf [quer]-Größe gebracht */
    private fun weich(q: FloatArray, qb: Int, qh: Int, z: FloatArray, waagerecht: Boolean) = viele(16) { t -> for (y in h8 * t / 16 until h8 * (t + 1) / 16) for (x in 0 until b8) { var r = 0f; var g = 0f; var b = 0f; var n = 0f
        for (d in -10..10) { val u = if (waagerecht) ((x + d + .5f) * qb / b8).toInt().coerceIn(0, qb - 1) else x; val v = if (waagerecht) ((y + .5f) * qh / h8).toInt().coerceIn(0, qh - 1) else (y + d).coerceIn(0, qh - 1); val m = kern[Math.abs(d)]; val i = (v * qb + u) * 3; r += q[i] * m; g += q[i + 1] * m; b += q[i + 2] * m; n += m }
        val i = (y * b8 + x) * 3; z[i] = r / n; z[i + 1] = g / n; z[i + 2] = b / n } }
    private fun hol(q: FloatArray, qb: Int, qh: Int, x: Int, y: Int, z: FloatArray) { val fx = ((x + .5f) * qb / w - .5f).coerceIn(0f, qb - 1f); val fy = ((y + .5f) * qh / h - .5f).coerceIn(0f, qh - 1f); val ix = fx.toInt(); val iy = fy.toInt(); val u = fx - ix; val v = fy - iy; val a = (iy * qb + ix) * 3; val dx = if (ix < qb - 1) 3 else 0; val dy = if (iy < qh - 1) qb * 3 else 0
        for (k in 0..2) z[k] = (q[a + k] * (1 - u) + q[a + dx + k] * u) * (1 - v) + (q[a + dy + k] * (1 - u) + q[a + dy + dx + k] * u) * v }
}
