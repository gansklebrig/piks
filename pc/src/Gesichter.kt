package de.gansklebrig.piks.pc

import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Ein gefundenes Gesicht, alles als Anteil am Bild; [v] = 192 Merkmale der Länge 1 */
class Gesicht(val x: Float, val y: Float, val b: Float, val h: Float, val v: FloatArray)

/** Sieht sich ein Bild an: Gesichter mit Merkmalen und was darauf ist. Je Faden ein eigenes Auge, die Netze teilen sich alle. */
class Blick {
    private val finden = Netze.finden.Lauf(); private val gesicht = Netze.gesicht.Lauf(); private val dinge = Netze.dinge.Lauf()
    /** Mitte und Größe in Punkten, Augen, Sicherheit */
    private class Fund(val x: Float, val y: Float, val b: Float, val h: Float, val rx: Float, val ry: Float, val lx: Float, val ly: Float, val nx: Float, val wert: Float)

    private fun feld(b: BufferedImage, m: Float, t: Float, n: Int): FloatArray { val p = px(b); val o = FloatArray(n * n * 3); for (i in 0 until n * n) { val c = p[i]; o[i * 3] = ((c shr 16 and 255) - m) / t; o[i * 3 + 1] = ((c shr 8 and 255) - m) / t; o[i * 3 + 2] = ((c and 255) - m) / t }; return o }
    /** Ausschnitt ab ([x],[y]) mit Kantenlänge [k], auf [n]×[n] gebracht */
    private fun kachel(b: BufferedImage, x: Float, y: Float, k: Float, n: Int): BufferedImage { val q = if (k > n * 2.2f && b.width > n) Bilder.masse(b, max(1, (b.width * (n * 1.6f / k)).toInt()), max(1, (b.height * (n * 1.6f / k)).toInt())) else b; val f = q.width / b.width.toFloat(); val z = BufferedImage(n, n, BufferedImage.TYPE_INT_RGB); val g = z.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); val s = n / (k * f).toDouble(); g.drawImage(q, AffineTransform(s, 0.0, 0.0, s, -x * f * s, -y * f * s), null); g.dispose(); return z }
    private fun suchen(b: BufferedImage, x: Float, y: Float, k: Float, ab: Float, o: ArrayList<Fund>) { val (r, w) = finden.rechne(feld(kachel(b, x, y, k, 256), 127.5f, 127.5f, 256)).let { if (it[0].size > it[1].size) it[0] to it[1] else it[1] to it[0] }
        for (i in 0 until 896) { val s = 1 / (1 + exp(-w[i].coerceIn(-50f, 50f))); if (s < ab) continue; val gitter = if (i < 512) 16 else 8; val nr = if (i < 512) i / 2 else (i - 512) / 6; val ax = (nr % gitter + .5f) / gitter; val ay = (nr / gitter + .5f) / gitter; val p = i * 16; fun u(j: Int): Float { return x + (r[p + j] / 256 + ax) * k }; fun v(j: Int): Float { return y + (r[p + j] / 256 + ay) * k }
            o += Fund(u(0), v(1), r[p + 2] / 256 * k, r[p + 3] / 256 * k, u(4), v(5), u(6), v(7), u(8), s) } }
    private fun gleich(a: Fund, b: Fund): Boolean { val w = min(a.x + a.b / 2, b.x + b.b / 2) - max(a.x - a.b / 2, b.x - b.b / 2); val h = min(a.y + a.h / 2, b.y + b.h / 2) - max(a.y - a.h / 2, b.y - b.h / 2); if (w <= 0 || h <= 0) return false; val s = w * h; return s / (a.b * a.h + b.b * b.h - s) > .3f || s / min(a.b * a.h, b.b * b.h) > .6f }

    /** Gesichter, groß genug zum Wiedererkennen und nicht zu weit zur Seite gedreht; [alle] = auch kleine und schräge, ohne Merkmale (fürs Verpixeln) */
    fun gesichter(b: BufferedImage, alle: Boolean = false): List<Gesicht> { val o = ArrayList<Fund>(); val w = b.width.toFloat(); val h = b.height.toFloat(); val lang = max(w, h); suchen(b, (w - lang) / 2, (h - lang) / 2, lang, .6f, o)
        // Kleinere Gesichter sieht das Netz erst aus der Nähe
        if (lang >= 600) { val k = min(min(w, h), lang * .55f); val nx = max(1, ceil((w - k * .2f) / (k * .8f)).toInt()); val ny = max(1, ceil((h - k * .2f) / (k * .8f)).toInt()); if (nx * ny > 1) for (j in 0 until ny) for (i in 0 until nx) suchen(b, if (nx == 1) 0f else (w - k) * i / (nx - 1), if (ny == 1) 0f else (h - k) * j / (ny - 1), k, .75f, o) }
        val l = ArrayList<Fund>(); for (f in o.sortedByDescending { it.wert }) if (l.none { gleich(it, f) }) l += f
        if (alle) return l.map { f -> Gesicht((f.x - f.b / 2) / w, (f.y - f.h / 2) / h, f.b / w, f.h / h, FloatArray(0)) }
        return l.mapNotNull { f -> val auge = hypot(f.lx - f.rx, f.ly - f.ry); if (f.b < max(44f, lang * .034f) || auge < f.b * .2f) return@mapNotNull null
            // Sitzt die Nase nicht mehr zwischen den Augen, ist das Gesicht zu weit gedreht
            val t = ((f.nx - f.rx) / (f.lx - f.rx).let { if (abs(it) < 1) 1f else it }); if (abs(f.ly - f.ry) < auge * .7f && (t < -.1f || t > 1.1f)) return@mapNotNull null
            val (v, laenge) = merkmal(b, f.rx, f.ry, f.lx, f.ly); if (laenge < Netze.KLAR) return@mapNotNull null; Gesicht(((f.x - f.b / 2) / w).coerceIn(0f, 1f), ((f.y - f.h / 2) / h).coerceIn(0f, 1f), f.b / w, f.h / h, v) } }
    /** Gesicht an den Augen ausgerichtet auf 112×112, daraus 192 Merkmale; dazu ihre Länge vorher: Bei Nicht-Gesichtern ist sie klein */
    private fun merkmal(b: BufferedImage, rx: Float, ry: Float, lx: Float, ly: Float): Pair<FloatArray, Float> { val (a, z) = if (rx <= lx) (rx to ry) to (lx to ly) else (lx to ly) to (rx to ry); val dx = z.first - a.first; val dy = z.second - a.second; val q = dx * dx + dy * dy; val c = (35.2f * dx - .2f * dy) / q; val s = (-.2f * dx - 35.2f * dy) / q
        val g = if (1 / sqrt(c * c + s * s) > 2.2f) { val f = min(1f, sqrt(c * c + s * s) * 1.6f); val k = Bilder.masse(b, max(1, (b.width * f).toInt()), max(1, (b.height * f).toInt())); k to k.width / b.width.toFloat() } else b to 1f
        val m = BufferedImage(112, 112, BufferedImage.TYPE_INT_RGB); val p = m.createGraphics(); p.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); val t = AffineTransform(c.toDouble(), s.toDouble(), -s.toDouble(), c.toDouble(), 38.3 - c * a.first + s * a.second, 51.7 - s * a.first - c * a.second); t.scale(1.0 / g.second, 1.0 / g.second); p.drawImage(g.first, t, null); p.dispose()
        val v = gesicht.rechne(feld(m, 127.5f, 128f, 112))[0].copyOf(192); val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat(); if (n > 0) for (i in v.indices) v[i] /= n; return v to n }

    /** Deutsche Begriffe mit Sicherheit, beste zuerst */
    fun dinge(b: BufferedImage): List<Pair<String, Float>> { val k = min(b.width, b.height).toFloat(); val s = HashMap<String, Float>(); fun rein(x: Float, y: Float, kx: Float, ky: Float) { val z = BufferedImage(224, 224, BufferedImage.TYPE_INT_RGB); val g = z.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); val q = Bilder.masse(b, max(224, (b.width * 224 / kx).toInt()), max(224, (b.height * 224 / ky).toInt())); g.drawImage(q, -(x * 224 / kx).toInt(), -(y * 224 / ky).toInt(), null); g.dispose(); val o = dinge.rechne(feld(z, 128f, 128f, 224))[0]; for (i in 1 until min(o.size, Woerter.je.size)) for (w in Woerter.je[i]) s.merge(w, o[i] / 2, Float::plus) }
        rein(0f, 0f, b.width.toFloat(), b.height.toFloat()); rein((b.width - k) / 2, (b.height - k) / 2, k, k); return s.entries.map { it.key to it.value }.sortedByDescending { it.second } }
}
object Netze {
    private fun da(n: String) = File(Orte.programm, "netze/$n"); val vorhanden get() = listOf("finden", "gesicht", "dinge").all { da("$it.tflite").isFile }
    val finden by lazy { Netz(da("finden.tflite").readBytes()) }; val gesicht by lazy { Netz(da("gesicht.tflite").readBytes()) }; val dinge by lazy { Netz(da("dinge.tflite").readBytes()) }
    /** kürzer sind die Merkmale nur bei Dingen, die gar kein Gesicht sind */
    const val KLAR = 52f
}
