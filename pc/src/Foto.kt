package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Farbe
import de.gansklebrig.piks.Tabelle
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.util.stream.IntStream

fun px(b: BufferedImage): IntArray = (b.raster.dataBuffer as DataBufferInt).data
/** [n] Teile auf alle Kerne verteilen */
fun viele(n: Int, tun: (Int) -> Unit) = IntStream.range(0, n).parallel().forEach(tun)

/** Eine umkehrbare Bearbeitung, dieselben Werte wie am Handy */
class Rezept(val dreh: Int = 0, val spiegel: Boolean = false, val winkel: Double = 0.0, val x: Double = 0.0, val y: Double = 0.0, val b: Double = 1.0, val h: Double = 1.0, val farbe: Farbe = Farbe(), val striche: List<Strich> = emptyList(), val worte: List<Wort> = emptyList(), val flecke: List<de.gansklebrig.piks.Fleck> = emptyList()) {
    /** ändert nichts am Bild */ val leer get() = dreh == 0 && !spiegel && winkel == 0.0 && x == 0.0 && y == 0.0 && b == 1.0 && h == 1.0 && farbe.leer && striche.isEmpty() && worte.isEmpty() && flecke.isEmpty()
    companion object {
        fun farbe(j: J): Farbe { val f = Farbe(); fun rein(k: String, a: FloatArray) { j.a(k).forEachIndexed { i, v -> if (i < a.size) a[i] = ((v as? Number)?.toFloat() ?: 0f).coerceIn(-50f, 50f) } }; rein("licht", f.licht); rein("ton", f.ton); rein("einzel", f.einzel); f.filter = j.i("filter").coerceIn(Farbe.FILTER.indices); return f }
        fun lies(j: J) = Rezept(Math.floorMod(j.i("dreh"), 4), j.b("spiegel"), j.d("winkel").coerceIn(-45.0, 45.0), j.d("x").coerceIn(0.0, .98), j.d("y").coerceIn(0.0, .98), j.d("b", 1.0).coerceIn(.02, 1.0), j.d("h", 1.0).coerceIn(.02, 1.0), farbe(j.j("farbe")),
            j.a("striche").take(Strich.HOECHSTENS).mapNotNull { Strich.lies(J(it)) }, j.a("worte").take(50).mapNotNull { Wort.lies(J(it)) }, j.a("flecke").take(100).map { t -> runCatching { de.gansklebrig.piks.Fleck.lies(t as String) }.getOrElse { throw Grund("Eine entfernte Stelle ist nicht mehr lesbar.") } })
    }
    /** Dieselbe Lage wie [form] als Rechnung: wohin ein Punkt des w×h großen Originals kommt */
    fun lage(w: Int, h: Int, zuschneiden: Boolean = true): AffineTransform { val o = AffineTransform(); val bw = if (dreh % 2 == 0) w else h; val bh = if (dreh % 2 == 0) h else w
        if (zuschneiden) { val (x0, y0) = ecke(bw, bh); o.translate(-x0.toDouble(), -y0.toDouble()) }
        if (winkel != 0.0) { o.translate(bw / 2.0, bh / 2.0); o.rotate(Math.toRadians(winkel)); val k = weite(bw, bh); o.scale(k, k); o.translate(-bw / 2.0, -bh / 2.0) }
        if (spiegel) o.concatenate(AffineTransform(-1.0, 0.0, 0.0, 1.0, bw.toDouble(), 0.0))
        when (dreh) { 1 -> o.concatenate(AffineTransform(0.0, 1.0, -1.0, 0.0, h.toDouble(), 0.0)); 2 -> o.concatenate(AffineTransform(-1.0, 0.0, 0.0, -1.0, w.toDouble(), h.toDouble())); 3 -> o.concatenate(AffineTransform(0.0, -1.0, 1.0, 0.0, 0.0, w.toDouble())) }; return o }
    /** Größe des fertigen Bilds */
    fun masse(w: Int, h: Int, zuschneiden: Boolean = true): Pair<Int, Int> { val bw = if (dreh % 2 == 0) w else h; val bh = if (dreh % 2 == 0) h else w; if (!zuschneiden) return bw to bh; val (x0, y0) = ecke(bw, bh); return Math.round(b * bw).toInt().coerceIn(1, bw - x0) to Math.round(this.h * bh).toInt().coerceIn(1, bh - y0) }
    private fun ecke(bw: Int, bh: Int) = Math.round(x * bw).toInt().coerceIn(0, bw - 1) to Math.round(y * bh).toInt().coerceIn(0, bh - 1)
    private fun weite(w: Int, h: Int): Double { val r = Math.toRadians(winkel); val c = Math.abs(Math.cos(r)); val s = Math.abs(Math.sin(r)); return maxOf(c + s * h / w, c + s * w / h) }
    /** Lage: drehen, spiegeln, gerade richten. Der Zuschnitt gilt im fertig gedrehten Bild; [zuschneiden] = false zeigt das ganze Bild zum Einstellen. */
    fun form(q: BufferedImage, zuschneiden: Boolean = true): BufferedImage { var o = q; if (dreh != 0) o = Bilder.drehen(o, intArrayOf(1, 6, 3, 8)[dreh]); if (spiegel) o = Bilder.drehen(o, 2)
        if (winkel != 0.0) { val w = o.width; val h = o.height; val r = Math.toRadians(winkel); val k = weite(w, h); val z = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB); val g = z.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC); g.translate(w / 2.0, h / 2.0); g.rotate(r); g.scale(k, k); g.drawImage(o, AffineTransform.getTranslateInstance(-w / 2.0, -h / 2.0), null); g.dispose(); o = z }
        if (zuschneiden && (x > 0 || y > 0 || b < 1 || h < 1)) { val x0 = Math.round(x * o.width).toInt().coerceIn(0, o.width - 1); val y0 = Math.round(y * o.height).toInt().coerceIn(0, o.height - 1); val bw = Math.round(b * o.width).toInt().coerceIn(1, o.width - x0); val bh = Math.round(h * o.height).toInt().coerceIn(1, o.height - y0); val z = BufferedImage(bw, bh, BufferedImage.TYPE_INT_RGB); val g = z.createGraphics(); g.drawImage(o, -x0, -y0, null); g.dispose(); o = z }
        return o }
    /** [voll] = lange Kante des unverkleinerten Bilds, damit Schärfe in der Vorschau so wirkt wie im Ergebnis */
    fun malen(q: BufferedImage, voll: Int, zuschneiden: Boolean = true): BufferedImage {
        // Entferntes und Verpixeltes zuerst, damit nichts davon mehr durchscheint; Stift und Schrift ganz zuletzt
        var a = q; if (flecke.isNotEmpty() || striche.any { it.art == 1 }) { a = kopie(q); for (f in flecke) Malen.fuellen(a, f); for (s in striche) if (s.art == 1) Malen.verpixeln(a, s) }
        val o = form(a, zuschneiden); return farben(if (o === q) kopie(o) else o, farbe, voll).also { Malen.drauf(it, this, q.width, q.height, lage(q.width, q.height, zuschneiden)) } }
}
fun kopie(b: BufferedImage): BufferedImage { val z = BufferedImage(b.width, b.height, BufferedImage.TYPE_INT_RGB); System.arraycopy(px(b), 0, px(z), 0, b.width * b.height); return z }
fun farben(o: BufferedImage, f: Farbe, voll: Int): BufferedImage { val p = px(o); val w = o.width; val h = o.height; val teile = minOf(h, 32)
    if (!f.nurFormOhneFarbe()) { val t = f.tabelle(); viele(teile) { i -> Tabelle.anwenden(p, h * i / teile * w, h * (i + 1) / teile * w, t) } }
    var z = o; if (f.licht[Farbe.SCHAERFE] != 0f) { val n = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB); Tabelle.schaerfen(p, px(n), w, h, maxOf(1, Math.round(maxOf(w, h) / 2400f)), f.licht[Farbe.SCHAERFE] / 50f); z = n }
    // Rand wie am Handy: innen unverändert, nach außen dunkler (oder heller)
    val r = f.licht[Farbe.RAND] / 50f; if (r != 0f) { val d = px(z); val weit = Math.sqrt((w.toDouble() * w + h.toDouble() * h)) * .525; val ziel = if (r > 0) 0f else 255f; val kraft = Math.abs(r) * .843f
        viele(teile) { i -> for (y in h * i / teile until h * (i + 1) / teile) { val dy = y + .5 - h / 2.0; for (x in 0 until w) { val dx = x + .5 - w / 2.0; val k = ((Math.sqrt(dx * dx + dy * dy) / weit - .45) / .55).coerceIn(0.0, 1.0).toFloat() * kraft; if (k <= 0f) continue; val q = d[y * w + x]; val e = 1 - k; val u = ziel * k + .5f
            d[y * w + x] = (((q ushr 16 and 255) * e + u).toInt() shl 16) or (((q ushr 8 and 255) * e + u).toInt() shl 8) or ((q and 255) * e + u).toInt() } } } }
    return z }

object Foto {
    /** Der Tresor geht zu: nichts daraus bleibt im Speicher */
    @Synchronized fun vergessen() { if (gemerkt?.first?.startsWith(Kammer.VOR) == true) gemerkt = null }
    private var gemerkt: Pair<String, BufferedImage>? = null
    @Synchronized fun klein(d: Ding, kante: Int): BufferedImage { val k = "${d.id}/${d.geaendert}/$kante"; gemerkt?.takeIf { it.first == k }?.let { return it.second }; return Bilder.lesen(d, kante).also { gemerkt = k to it } }
    /** Bild mit Bearbeitung zum Ansehen; [ganz] = ohne Zuschnitt, damit man ihn einstellen kann */
    fun vorschau(d: Ding, r: Rezept, ganz: Boolean, kante: Int, ms: Long = 0): ByteArray = java.io.ByteArrayOutputStream().also { Bilder.jpeg(r.malen(VideoWerk.grund(d, ms, kante), maxOf(d.breite, d.hoehe), !ganz), .9f, it) }.toByteArray()
    /** Kleines Bild mit einem Filter, für die Auswahl */
    fun filterBild(d: Ding, filter: Int): ByteArray = java.io.ByteArrayOutputStream().also { Bilder.jpeg(farben(if (d.geheim && d.art == VIDEO) VideoWerk.still(d, 0, 160) else if (d.geheim) klein(d, 1200).let { b -> val k = 160.0 / maxOf(b.width, b.height); Bilder.masse(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt())) } else Bilder.lesen(Bilder.klein(d), 160), Farbe().also { f -> f.filter = filter }, 160), .85f, it) }.toByteArray()
    /** freier Name neben dem Original */
    @Synchronized fun frei(ordner: File, stamm: String, endung: String): File { val e = if (endung.isEmpty()) "" else ".$endung"; var f = File(ordner, stamm + e); var n = 2; while (f.exists()) f = File(ordner, "$stamm $n$e").also { n++ }; return f }
    /** Foto aus dem Tresor: Die neue Fassung liegt wieder dort */
    fun imTresor(d: Ding, r: Rezept) = d.name.substringBeforeLast('.').plus("_Piks.jpg").also { Kammer.fotoAblegen(r.malen(Bilder.lesen(d, 0), 0), it, d) }
    /** Speichert immer eine neue Datei neben dem Original, in voller Größe */
    fun sichern(d: Ding, r: Rezept): Ding {
        val b = r.malen(Bilder.lesen(d.datei, 0), 0); val o = d.datei.parentFile; val ziel = if (o.canWrite()) o else File(System.getProperty("user.home"), "Pictures").apply { mkdirs() }
        val z = frei(ziel, d.datei.nameWithoutExtension + "_Piks", "jpg"); val t = File(z.parentFile, z.name + ".teil"); val e = if (d.datei.extension.lowercase() in setOf("jpg", "jpeg")) Exif.lesen(d.datei) else null
        try { t.outputStream().buffered().use { Bilder.jpeg(b, .95f, it, e) }; if (!t.renameTo(z)) throw Grund("Das Bild ließ sich nicht speichern.") } finally { t.delete() }
        z.setLastModified(d.geaendert); return Bestand.dazu(z)
    }
}

/** Titelbilder von irgendwoher: Piks behält eine eigene kleine Kopie, damit sie bleiben, auch wenn die Datei verschwindet. Kennung `t:<Zufall>` */
object Titelbilder {
    private val ordner = File(Orte.daten, "titelbilder").apply { mkdirs() }
    fun datei(id: String): File { if (!Regex("t:[0-9a-f]{16}").matches(id)) throw Grund("Dieses Titelbild gibt es nicht."); return File(ordner, id.substring(2) + ".jpg").also { if (!it.isFile) throw Grund("Dieses Titelbild gibt es nicht mehr.") } }
    /** Bild, Video (ein Bild daraus) oder Lied (seine Plattenhülle) */
    fun neu(f: File): String { val b = try { when (Bestand.art(f)) { BILD -> Bilder.lesen(f, 1200); VIDEO -> Bilder.ausQuelle(f.path, 1000, 1200); else -> Bilder.ausQuelle(f.path, 0, 1200) } } catch (e: Exception) { try { if (Bestand.art(f) == VIDEO) Bilder.ausQuelle(f.path, 0, 1200) else throw e } catch (e: Exception) { throw Grund(if (Bestand.art(f) == AUDIO) "In diesem Lied steckt keine Plattenhülle." else "Aus „${f.name}“ lässt sich kein Bild lesen.") } }
        val id = de.gansklebrig.piks.Safe.zufall(8).joinToString("") { "%02x".format(it) }; File(ordner, "$id.jpg").outputStream().use { Bilder.jpeg(b, .9f, it) }; return "t:$id" }
    fun weg(id: String) { runCatching { datei(id).delete() } }
}
