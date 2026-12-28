package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Fleck
import de.gansklebrig.piks.Fuellen
import de.gansklebrig.piks.Zauber
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte

/** Gemaltes auf einem Foto. Alles in Anteilen des ORIGINALS (Punkte 0..1, Breite im Verhältnis zur langen Seite), so bleibt es beim Drehen und Zuschneiden am Motiv.
 *  [art] 0 = Stift, 1 = verpixeln */
class Strich(val art: Int, val farbe: Int, val breite: Double, val p: DoubleArray) {
    fun json(): Map<String, Any?> = mapOf("art" to art, "farbe" to farbe, "breite" to breite, "p" to p)
    /** weiche Linie durch die Punkte, in Punkten eines w×h großen Originals */
    fun pfad(w: Int, h: Int) = Path2D.Double().also { o -> if (p.size < 2) return@also; o.moveTo(p[0] * w, p[1] * h); if (p.size < 4) o.lineTo(p[0] * w + .1, p[1] * h); var i = 2
        while (i + 1 < p.size) { o.quadTo(p[i - 2] * w, p[i - 1] * h, (p[i - 2] + p[i]) / 2 * w, (p[i - 1] + p[i + 1]) / 2 * h); i += 2 }; if (p.size >= 4) o.lineTo(p[p.size - 2] * w, p[p.size - 1] * h) }
    fun pinsel(w: Int, h: Int) = BasicStroke((breite * maxOf(w, h)).toFloat().coerceAtLeast(1f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
    /** Was der Strich im Original überdeckt */
    fun maske(w: Int, h: Int): ByteArray { val m = BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY); val g = m.createGraphics(); g.color = Color.WHITE; g.stroke = pinsel(w, h); g.draw(pfad(w, h)); g.dispose(); return (m.raster.dataBuffer as DataBufferByte).data }
    companion object { const val HOECHSTENS = 400; private const val PUNKTE = 8000
        fun lies(j: J): Strich? { val p = j.a("p").mapNotNull { (it as? Number)?.toDouble()?.takeIf { v -> v.isFinite() }?.coerceIn(-2.0, 3.0) }.take(PUNKTE); return if (p.size < 2) null else Strich(j.i("art").coerceIn(0, 1), j.i("farbe"), j.d("breite", .01).coerceIn(.0005, 2.0), p.toDoubleArray().let { if (it.size % 2 == 0) it else it.copyOf(it.size - 1) }) } }
}
/** Schrift auf dem Foto; [x], [y] = Mitte im Original, [gr] im Verhältnis zur langen Seite. Steht immer waagrecht im fertigen Bild. */
class Wort(val t: String, val x: Double, val y: Double, val gr: Double, val farbe: Int) { companion object { fun lies(j: J) = j.s("t").trim().take(300).takeIf { it.isNotEmpty() }?.let { Wort(it, j.d("x", .5).coerceIn(-2.0, 3.0), j.d("y", .5).coerceIn(-2.0, 3.0), j.d("gr", .06).coerceIn(.002, 1.0), j.i("farbe", -1)) } } }

object Malen {
    /** Verpixelt unwiderruflich: Je Kästchen bleibt nur der Mittelwert. [b] wird verändert. */
    fun verpixeln(b: BufferedImage, s: Strich) { val w = b.width; val h = b.height; val lang = maxOf(w, h); val m = s.maske(w, h); val z = maxOf(lang / 70.0, s.breite * lang / 5).toInt().coerceAtLeast(2); val p = px(b)
        for (j in 0..(h - 1) / z) for (i in 0..(w - 1) / z) { val x0 = i * z; val y0 = j * z; val x1 = minOf(w, x0 + z); val y1 = minOf(h, y0 + z); var da = false; var r = 0L; var g = 0L; var bl = 0L; for (y in y0 until y1) for (x in x0 until x1) { val k = y * w + x; if (m[k].toInt() != 0) da = true; val c = p[k]; r += c shr 16 and 255; g += c shr 8 and 255; bl += c and 255 }
            if (!da) continue; val n = (x1 - x0) * (y1 - y0); val c = ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (bl / n).toInt(); for (y in y0 until y1) for (x in x0 until x1) { val k = y * w + x; if (m[k].toInt() != 0) p[k] = c } } }
    fun fuellen(b: BufferedImage, f: Fleck) { val (l, t, r, u) = f.bereich(b.width, b.height); val w = r - l; val h = u - t; if (w <= 0 || h <= 0) return; val p = px(b); val a = IntArray(w * h); for (y in 0 until h) System.arraycopy(p, (t + y) * b.width + l, a, y * w, w); val n = f.anwenden(a, b.width, b.height); for (y in 0 until h) System.arraycopy(n, y * w, p, (t + y) * b.width + l, w) }
    /** Stift und Schrift kommen zuletzt, damit Farben und Filter sie nicht verändern */
    fun drauf(o: BufferedImage, r: Rezept, w: Int, h: Int, t: AffineTransform) { if (r.striche.none { it.art == 0 } && r.worte.isEmpty()) return; val g: Graphics2D = o.createGraphics(); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE); val gerade = g.transform
        g.transform(t); for (s in r.striche) if (s.art == 0) { g.color = Color(s.farbe); g.stroke = s.pinsel(w, h); g.draw(s.pfad(w, h)) }; g.transform = gerade; val k = Math.sqrt(Math.abs(t.determinant))
        for (s in r.worte) { val q = doubleArrayOf(s.x * w, s.y * h); t.transform(q, 0, q, 0, 1); val gr = (s.gr * maxOf(w, h) * k).toFloat(); val f = FilmBau.schrift(gr); val zeilen = s.t.split('\n'); val fm = g.getFontMetrics(f); val hoch = fm.height * 1.02; var y = q[1] - hoch * zeilen.size / 2 + fm.ascent
            for (z in zeilen) { if (z.isNotBlank()) { val form = f.createGlyphVector(g.fontRenderContext, z).getOutline((q[0] - fm.stringWidth(z) / 2.0).toFloat(), y.toFloat()); if (s.farbe and 0xFFFFFF != 0) { g.color = Color(0, 0, 0, 90); g.stroke = BasicStroke(gr * .07f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND); g.draw(form) }; g.color = Color(s.farbe); g.fill(form) }; y += hoch } }
        g.dispose() }

    /** Ein Strich, wie er in der Vorschau gezogen wurde (Anteile des gezeigten Bilds), in Anteile des Originals umgerechnet */
    fun strich(d: Ding, r: Rezept, j: J): Strich { val s = Strich.lies(j) ?: throw Grund("Der Strich war zu kurz."); val w = d.breite; val h = d.hoehe; val t = r.lage(w, h); val (bw, bh) = r.masse(w, h); val q = DoubleArray(s.p.size) { if (it % 2 == 0) s.p[it] * bw else s.p[it] * bh }; t.createInverse().transform(q, 0, q, 0, q.size / 2)
        return Strich(s.art, s.farbe, s.breite * maxOf(bw, bh) / Math.sqrt(Math.abs(t.determinant)) / maxOf(w, h), DoubleArray(q.size) { if (it % 2 == 0) q[it] / w else q[it] / h }) }
    /** Störendes entfernen: Woher die Stelle gefüllt wird, kommt ins Rezept; so sieht die volle Größe aus wie die Vorschau */
    fun weg(b: BufferedImage, r: Rezept, s: Strich): Fleck { val q = kopie(b); for (f in r.flecke) fuellen(q, f); val m = s.maske(q.width, q.height); return Fuellen.rechnen(px(q), q.width, q.height, BooleanArray(m.size) { m[it].toInt() != 0 }) ?: throw Grund("Das ging nicht. Versuch es mit einem kleineren Strich.") }
    private var auge: Blick? = null
    /** Über jedes gefundene Gesicht ein Strich zum Verpixeln */
    @Synchronized fun gesichter(b: BufferedImage): List<Strich> { if (!Netze.vorhanden) throw Grund("Die Gesichtssuche fehlt in dieser Fassung. Male einfach über die Gesichter."); val a = auge ?: Blick().also { auge = it }; val lang = maxOf(b.width, b.height).toDouble()
        return a.gesichter(b, true).map { g -> val x = (g.x + g.b / 2).toDouble(); val breit = g.b * b.width * 1.12; val hoch = g.h * b.height * 1.3; val my = g.y + g.h * .46; val dy = maxOf(0.0, hoch - breit) / 2 / b.height; Strich(1, 0, breit / lang, doubleArrayOf(x, my - dy, x, my + dy + .0001)) } }
    /** Licht und Farben ausgleichen, schiefen Horizont erkennen */
    fun zauber(b: BufferedImage): Map<String, Any?> { val k = 200.0 / maxOf(b.width, b.height); val q = if (k < 1) Bilder.masse(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt())) else b; val z = Zauber.rat(px(q), q.width, q.height); return mapOf("licht" to z.licht.map { it.toDouble() }, "ton" to z.ton.map { it.toDouble() }, "winkel" to Math.round(z.winkel * 2) / 2.0) }
}
