package de.gansklebrig.piks.pc

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Bis zu neun Fotos in einem goldenen Rahmen, dieselbe Aufteilung und dieselben Maße wie „Collage“ am Handy */
object Mosaik {
    const val MAX = 9
    val FORMATE = listOf("1:1" to 1f, "4:5" to .8f, "9:16" to .5625f, "3:2" to 1.5f, "16:9" to 16 / 9f); val STILE = listOf("Goldrahmen", "Passepartout", "Schlicht", "Ohne Rand")
    class Teil(val d: Ding, val x: Double, val y: Double, val zoom: Double)
    /** Aufteilungen in Reihen zu 1 bis 3 (oder Spalten), die ausgewogensten zuerst */
    fun plaene(n: Int): List<Pair<List<Int>, Boolean>> {
        val o = ArrayList<List<Int>>(); fun g(rest: Int, l: List<Int>) { if (rest == 0) { o += l; return }; for (k in 1..min(3, rest)) g(rest - k, l + k) }; g(n, emptyList())
        val s = o.filter { it.size <= 4 }.sortedBy { l -> val m = sqrt(n.toDouble()); abs(l.size - m) * 2 + (l.max() - l.min()) * .7 }; val r = ArrayList<Pair<List<Int>, Boolean>>(); for (l in s) { r += l to false; if (l.size > 1 || n <= 3) r += l to true }
        return r.distinctBy { (l, q) -> if (l.all { it == l[0] }) (if (q) listOf(l[0], l.size) else listOf(l.size, l[0])) else l + (if (q) 99 else 98) }.take(8)
    }
    fun felder(n: Int, plan: Int, stil: Int, w: Double, h: Double): List<Rectangle2D.Double> { val e = min(w, h) / 1000; val a = e * intArrayOf(34, 52, 12, 0)[stil]; val g = e * intArrayOf(14, 34, 12, 0)[stil]; val l = plaene(n); val (z, spalten) = l[plan.coerceIn(l.indices)]; val o = ArrayList<Rectangle2D.Double>(); val lang = if (spalten) w else h; val quer = if (spalten) h else w
        val gew = z.map { 1 / sqrt(it.toDouble()) }; val platz = lang - 2 * a - g * (z.size - 1); var p = a
        z.forEachIndexed { i, k -> val d = platz * gew[i] / gew.sum(); val b = (quer - 2 * a - g * (k - 1)) / k; for (j in 0 until k) { val q = a + j * (b + g); o += if (spalten) Rectangle2D.Double(p, q, d, b) else Rectangle2D.Double(q, p, b, d) }; p += d + g }; return o }
    private val bilder = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, BufferedImage>(16, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, BufferedImage>?) = size > 12 })
    fun vergessen() { bilder.keys.toList().filter { it.startsWith(Kammer.VOR) }.forEach { bilder.remove(it) } }
    private fun bild(d: Ding, kante: Int): BufferedImage = if (kante > 1200) roh(d, kante) else bilder.getOrPut("${d.id}/${d.geaendert}") { roh(d, 1200) }
    private fun roh(d: Ding, kante: Int) = if (d.art == VIDEO) Bilder.ausQuelle(d.ein, min(1000, d.dauer / 2), kante) else Bilder.lesen(d, kante)
    /** [breit] = lange Kante des Ergebnisses */
    fun malen(l: List<Teil>, plan: Int, format: Int, stil: Int, breit: Int): BufferedImage { val v = FORMATE[format.coerceIn(FORMATE.indices)].second; val w = if (v >= 1) breit else (breit * v).toInt(); val h = if (v >= 1) (breit / v).toInt() else breit; val st = stil.coerceIn(0, 3); val e = min(w, h) / 1000.0
        val o = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB); val g = o.createGraphics(); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC); g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        val gold = Color(0xC9A24A); g.color = if (st == 1) Color(PAPPE) else Color(0x0B0B0B); g.fillRect(0, 0, w, h); fun rand(x: Double, y: Double, b: Double, hh: Double, dick: Double, f: Color) { g.color = f; g.stroke = BasicStroke(dick.toFloat(), BasicStroke.CAP_SQUARE, BasicStroke.JOIN_MITER); g.draw(Rectangle2D.Double(x, y, b, hh)) }
        if (st < 2) { rand(e * 3.5, e * 3.5, w - e * 7, h - e * 7, e * 7, gold); rand(e * 14, e * 14, w - e * 28, h - e * 28, e * 1.6, Color(DUNKEL)) }
        felder(l.size, plan, st, w.toDouble(), h.toDouble()).forEachIndexed { i, r -> val t = l[i]; if (st == 1) { g.color = Color(0x0B0B0B); g.fill(Rectangle2D.Double(r.x - e * 12, r.y - e * 12, r.width + e * 24, r.height + e * 24)) }
            val b = bild(t.d, if (breit <= 1400) 1200 else min(6000, (max(r.width, r.height) * t.zoom * 2).toInt())); legen(g, b, r, t); if (st < 2) { val a = if (st == 1) e * 12 else 0.0; rand(r.x - a, r.y - a, r.width + 2 * a, r.height + 2 * a, e * 2.2, gold) } }
        g.dispose(); return o }
    private fun legen(g: Graphics2D, b0: BufferedImage, r: Rectangle2D.Double, t: Teil) { var b = b0; val s0 = max(r.width / b.width, r.height / b.height) * t.zoom; if (s0 < .5) b = Bilder.masse(b, max(1, (b.width * s0).toInt()), max(1, (b.height * s0).toInt()))   // erst sauber verkleinern, sonst flimmern Kanten
        val s = max(r.width / b.width, r.height / b.height) * t.zoom; val mx = (b.width * s - r.width) / 2; val my = (b.height * s - r.height) / 2; val cx = r.centerX + t.x * mx; val cy = r.centerY + (t.y + if (t.y == 0.0 && b.height > b.width) .15 else 0.0) * my
        val alt = g.clip; g.clip(r); g.drawImage(b, java.awt.geom.AffineTransform(s, 0.0, 0.0, s, cx - b.width * s / 2, cy - b.height * s / 2), null); g.clip = alt }
    private const val PAPPE = 0x1A1814; private const val DUNKEL = 0x6E5A2C
}
