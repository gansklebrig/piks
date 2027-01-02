package de.gansklebrig.piks.pc

import de.gansklebrig.piks.RandWirkung
import de.gansklebrig.piks.TonTeil
import de.gansklebrig.piks.Tonband
import de.gansklebrig.piks.Farbe
import de.gansklebrig.piks.Lage
import de.gansklebrig.piks.Tabelle
import de.gansklebrig.piks.Vortritt
import de.gansklebrig.piks.Wirkung
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private const val TON = 48000

/** Was ffmpeg über die Bildspur wissen muss */
class Spur(val fps: Double, val hdr: String, val matrix: String, val codec: String, val ton: Boolean, val mono: Boolean) {
    /** Filter von der Aufnahme zu Bildpunkten in Filmfarben (BT.709). HDR-Aufnahmen werden dabei auf normale Helligkeit umgerechnet. */
    fun filter(b: Int, h: Int): String = if (hdr.isNotEmpty())
        "scale=$b:$h:flags=bicubic,zscale=tin=$hdr:min=bt2020nc:pin=bt2020:rin=tv:t=linear:npl=203,format=gbrpf32le,zscale=p=bt709,tonemap=mobius:desat=0,zscale=t=bt709:m=bt709:r=tv,format=yuv444p,scale=in_color_matrix=bt709:in_range=tv,setsar=1"
        else "scale=$b:$h:flags=bicubic:in_color_matrix=$matrix,setsar=1"
    companion object {
        private val da = ConcurrentHashMap<String, Spur>()
        fun von(d: Ding): Spur = da.getOrPut("${d.id}/${d.geaendert}") {
            val j = Ff.probe(d.ein); val l = j.a("streams").map { J(it) }; val v = l.firstOrNull { it.s("codec_type") == "video" && it.j("disposition").i("attached_pic") == 0 } ?: J(null)
            fun bruch(s: String): Double { val x = s.split('/').mapNotNull { it.toDoubleOrNull() }; return if (x.size == 2 && x[1] > 0) x[0] / x[1] else 0.0 }
            val t = v.s("color_transfer"); val m = v.s("color_space")
            Spur(bruch(v.s("avg_frame_rate")).takeIf { it in 1.0..1000.0 } ?: 30.0, if (t == "arib-std-b67" || t == "smpte2084") t else "", when { m == "bt709" -> "bt709"; m == "smpte170m" || m == "bt470bg" -> "bt601"; m.startsWith("bt2020") -> "bt2020"; min(d.breite, d.hoehe) >= 700 -> "bt709"; else -> "bt601" }, v.s("codec_name"), l.any { it.s("codec_type") == "audio" }, l.firstOrNull { it.s("codec_type") == "audio" }?.i("channels") == 1)
        }
    }
}

/** Bildrechnung auf allen Kernen. Die zweite Stufe rechnet dasselbe wie `NACH_PUNKT` am Handy: verschieben, vergrößern, drehen, verwischen, am Rand gespiegelt. */
private class Maler(val w: Int, val h: Int, /** Effekte darf die Grafikkarte malen */ mitKarte: Boolean = false) : AutoCloseable {
    private var karte: Gl.Flaeche? = null; private var fragen = mitKarte
    override fun close() { karte?.close(); karte = null; fragen = false }
    internal constructor(w: Int, h: Int, k: Gl.Flaeche) : this(w, h) { karte = k }
    private val teile = min(h, 32)
    /** [q] (Größe [qb]×[qh]) um die Filmmitte gelegt, Faktor [z], verschoben um [vx]/[vy] Bildpunkte; außerhalb bleibt [ziel], wie es ist */
    fun legen(ziel: IntArray, q: IntArray, qb: Int, qh: Int, z: Double, vx: Double, vy: Double) {
        if (z == 1.0 && vx == 0.0 && vy == 0.0 && (w - qb) % 2 == 0 && (h - qh) % 2 == 0) {
            val x0 = (w - qb) / 2; val y0 = (h - qh) / 2; if (qb == w && qh == h) { System.arraycopy(q, 0, ziel, 0, w * h); return }
            for (y in max(0, y0) until min(h, y0 + qh)) System.arraycopy(q, (y - y0) * qb + max(0, -x0), ziel, y * w + max(0, x0), min(w, qb)); return }
        val sx = (65536 / z).toLong(); val ax = ((.5 - w / 2.0 - vx) / z + qb / 2.0 - .5) * 65536; val lx = (qb - 1) * 65536L; val ly = (qh - 1) * 65536L
        viele(teile) { t -> for (y in h * t / teile until h * (t + 1) / teile) { val fy = (((y + .5 - h / 2.0 - vy) / z + qh / 2.0 - .5) * 65536).toLong(); if (fy < -32768 || fy > ly + 32768) continue; val yy = fy.coerceIn(0, ly)
            var fx = ax.toLong(); for (x in 0 until w) { if (fx >= -32768 && fx <= lx + 32768) ziel[y * w + x] = punkt(q, qb, qh, fx.coerceIn(0, lx), yy); fx += sx } } }
    }
    private fun punkt(q: IntArray, b: Int, h: Int, fx: Long, fy: Long): Int {
        val x = (fx shr 16).toInt(); val y = (fy shr 16).toInt(); val u = (fx.toInt() ushr 8) and 255; val v = (fy.toInt() ushr 8) and 255; val i = y * b + x; val dx = if (x < b - 1) 1 else 0; val dy = if (y < h - 1) b else 0
        val a = q[i]; val c = q[i + dx]; val d = q[i + dy]; val e = q[i + dx + dy]; val w3 = u * v ushr 8; val w1 = u - w3; val w2 = v - w3; val w0 = 256 - u - v + w3
        val rb = ((a and 0xFF00FF) * w0.toLong() + (c and 0xFF00FF) * w1.toLong() + (d and 0xFF00FF) * w2.toLong() + (e and 0xFF00FF) * w3.toLong()) ushr 8
        val g = ((a ushr 8 and 255) * w0 + (c ushr 8 and 255) * w1 + (d ushr 8 and 255) * w2 + (e ushr 8 and 255) * w3) ushr 8
        return (rb.toInt() and 0xFF00FF) or (g shl 8)
    }
    /** [s] = fertige Szene, [alt] = letztes Bild des Stücks davor; [hell] dunkelt zusätzlich ab */
    fun nach(ziel: IntArray, s: IntArray, alt: IntArray?, l: Lage, hell: Double) {
        if (abs(l.x) * w < .15 && abs(l.y) * h < .15 && abs(l.zoom - 1) * w < .3 && abs(l.winkel) * w < .3 && abs(l.wX) * w < .3 && abs(l.wZoom) * w < .6) { l.zoom = 1.0; l.x = 0.0; l.y = 0.0; l.winkel = 0.0; if (l.farbe * w < .4) l.farbe = 0.0; if (l.weiss < .003) l.weiss = 0.0 }
        val ueber = l.deck < 1 && alt != null; val licht = l.weiss.coerceIn(0.0, 1.0); val hl = (l.hell * hell).coerceIn(0.0, 1.0)
        if (l.ruhig && !ueber) { if (hl >= .999) System.arraycopy(s, 0, ziel, 0, w * h) else { val m = (hl * 256).toInt(); viele(teile) { t -> for (i in h * t / teile * w until h * (t + 1) / teile * w) { val c = s[i]; ziel[i] = (((c and 0xFF00FF) * m ushr 8) and 0xFF00FF) or (((c and 0xFF00) * m ushr 8) and 0xFF00) } } }; return }
        val farbe = if (l.farbe * w < .4) 0.0 else l.farbe; val weg = abs(l.wX) * w + abs(l.wY) * h + abs(l.wZoom) * w / 2 + abs(l.wWinkel) * w / 2; val n = if (weg < 1.5) 1 else min(16, 2 + (weg / 4).toInt()); val seite = w.toDouble() / h; val lagen = if (farbe > 0) 3 else 1
        // je Lage: Drehung und Zoom als feste Schritte im Bild (Festkomma 16.16); y zeigt wie am Handy nach oben
        val a = DoubleArray(n * lagen * 6)
        for (i in 0 until n) for (f in 0 until lagen) { val r = if (n == 1) 0.0 else (i + .5) / n; val z = l.zoom - l.wZoom * r; val wi = l.winkel - l.wWinkel * r; val x = l.x - l.wX * r + (if (lagen == 3) (1 - f) * farbe else 0.0); val y = l.y - l.wY * r; val c = cos(wi) / z; val si = sin(wi) / z; val o = (i * lagen + f) * 6
            a[o] = c * 65536; a[o + 1] = si / seite * w / h * 65536; a[o + 2] = ((((.5 / w - .5 - x) * seite * c - (.5 - .5 / h - y) * si) / seite + .5) * w - .5) * 65536
            a[o + 3] = -si * seite * h / w * 65536; a[o + 4] = c * 65536; a[o + 5] = ((.5 - ((.5 / w - .5 - x) * seite * si + (.5 - .5 / h - y) * c)) * h - .5) * 65536 }
        if (fragen) { fragen = false; karte = Gl.fuer(w, h) }
        karte?.let { k -> try { k.malen(ziel, s, if (ueber) alt else null, a, n, lagen, deck0(l), l.glut, licht, hl); return } catch (e: Throwable) { Gl.aus(e); k.close(); karte = null } }
        val glut = l.glut; val deck = l.deck; val mw = (w - 1) shl 16; val mh = (h - 1) shl 16; val einfach = !ueber && licht <= 0; val mal = (hl * 65536 / n).toInt()
        viele(teile) { t -> val rot = IntArray(w); val gr = IntArray(w); val bl = IntArray(w)
            for (py in h * t / teile until h * (t + 1) / teile) {
                java.util.Arrays.fill(rot, 0); java.util.Arrays.fill(gr, 0); java.util.Arrays.fill(bl, 0)
                for (i in 0 until n) for (f in 0 until lagen) { val o = (i * lagen + f) * 6; val du = a[o].toInt(); val dv = a[o + 3].toInt(); var u = (a[o + 1] * py + a[o + 2]).toInt(); var v = (a[o + 4] * py + a[o + 5]).toInt()
                    val ue = u + du.toLong() * (w - 1); val ve = v + dv.toLong() * (w - 1); val innen = u in 0..mw && ue in 0L..mw.toLong() && v in 0..mh && ve in 0L..mh.toLong()
                    // Der Regelfall: Die ganze Zeile liegt im Bild und jede Farbe an derselben Stelle. Eigene kleine Schleifen, die übersetzt Java deutlich schneller
                    if (innen && lagen == 1) { if (n == 1) zeileFein(s, rot, gr, bl, u, v, du, dv) else zeile(s, rot, gr, bl, u, v, du, dv); continue }
                    if (innen && n > 1) { zeileEine(s, if (f == 0) rot else if (f == 1) gr else bl, 16 - 8 * f, u, v, du, dv); continue }
                    for (px in 0 until w) {
                        // über den Rand hinaus gespiegelt
                        var x = if (u < 0) -u else u; if (x > mw) { x %= 2 * mw; if (x > mw) x = 2 * mw - x }; var y = if (v < 0) -v else v; if (y > mh) { y %= 2 * mh; if (y > mh) y = 2 * mh - y }
                        val c = if (n == 1) punkt(s, w, h, x.toLong(), y.toLong()) else s[(y + 32768 ushr 16) * w + (x + 32768 ushr 16)]
                        if (lagen == 1) { rot[px] += c ushr 16 and 255; gr[px] += c ushr 8 and 255; bl[px] += c and 255 } else if (f == 0) rot[px] += c ushr 16 and 255 else if (f == 1) gr[px] += c ushr 8 and 255 else bl[px] += c and 255
                        u += du; v += dv } }
                val z0 = py * w
                if (einfach) for (px in 0 until w) ziel[z0 + px] = ((rot[px] * mal + 32768 ushr 16) shl 16) or ((gr[px] * mal + 32768 ushr 16) shl 8) or (bl[px] * mal + 32768 ushr 16)
                else { val teil = 1 / (n * 255f); val m = licht.toFloat(); val hm = hl.toFloat() * 255; for (px in 0 until w) { var fr = rot[px] * teil; var fg = gr[px] * teil; var fb = bl[px] * teil
                    if (ueber) { val c = alt!![z0 + px]; val or = (c ushr 16 and 255) / 255f; val og = (c ushr 8 and 255) / 255f; val ob = (c and 255) / 255f; var d = deck.toFloat()
                        if (glut) { val li = max(fr * .4f + fg * .5f + fb * .1f, or * .4f + og * .5f + ob * .1f); d = (deck.toFloat() * 1.5f - (1 - li) * .5f).coerceIn(0f, 1f); d = d * d * (3 - 2 * d); val e = (1 - abs(d * 2 - 1)) * li * .35f; fr += .9f * e; fg += .55f * e; fb += .2f * e }
                        fr = or + (fr - or) * d; fg = og + (fg - og) * d; fb = ob + (fb - ob) * d }
                    if (m > 0) { fr += (1f - fr) * m; fg += (.985f - fg) * m; fb += (.95f - fb) * m }
                    ziel[z0 + px] = (min(255, (fr * hm + .5f).toInt()) shl 16) or (min(255, (fg * hm + .5f).toInt()) shl 8) or min(255, (fb * hm + .5f).toInt()) } } } }
    }
    private fun deck0(l: Lage) = l.deck
    private fun zeile(s: IntArray, rot: IntArray, gr: IntArray, bl: IntArray, u0: Int, v0: Int, du: Int, dv: Int) { var u = u0 + 32768; var v = v0 + 32768; val w = w
        if (v0 + 32768 ushr 16 == (v0 + dv.toLong() * (w - 1) + 32768 ushr 16).toInt()) { val z = (v ushr 16) * w; for (px in 0 until w) { val c = s[z + (u ushr 16)]; rot[px] += c ushr 16 and 255; gr[px] += c ushr 8 and 255; bl[px] += c and 255; u += du } }
        else for (px in 0 until w) { val c = s[(v ushr 16) * w + (u ushr 16)]; rot[px] += c ushr 16 and 255; gr[px] += c ushr 8 and 255; bl[px] += c and 255; u += du; v += dv } }
    private fun zeileEine(s: IntArray, ziel: IntArray, schub: Int, u0: Int, v0: Int, du: Int, dv: Int) { var u = u0 + 32768; var v = v0 + 32768; val w = w; for (px in 0 until w) { ziel[px] += s[(v ushr 16) * w + (u ushr 16)] ushr schub and 255; u += du; v += dv } }
    private fun zeileFein(s: IntArray, rot: IntArray, gr: IntArray, bl: IntArray, u0: Int, v0: Int, du: Int, dv: Int) { var u = u0; var v = v0; val w = w; val h = h; for (px in 0 until w) { val c = punkt(s, w, h, u.toLong(), v.toLong()); rot[px] += c ushr 16 and 255; gr[px] += c ushr 8 and 255; bl[px] += c and 255; u += du; v += dv } }
    /** Weicher, dunkler Hintergrund aus dem eigenen Bild */
    fun hintergrund(ziel: IntArray, q: IntArray, qb: Int, qh: Int) {
        val kw = max(8, 48 * w / max(w, h)); val kh = max(8, 48 * h / max(w, h)); val k = IntArray(kw * kh); val f = max(w.toDouble() / qb, h.toDouble() / qh) * 1.15; val bx = w / f / kw; val by = h / f / kh; val x0 = (qb - w / f) / 2; val y0 = (qh - h / f) / 2
        for (y in 0 until kh) for (x in 0 until kw) { var r = 0; var g = 0; var b = 0; for (j in 0 until 6) for (i in 0 until 6) { val c = q[(y0 + (y + (j + .5) / 6) * by).toInt().coerceIn(0, qh - 1) * qb + (x0 + (x + (i + .5) / 6) * bx).toInt().coerceIn(0, qb - 1)]; r += c ushr 16 and 255; g += c ushr 8 and 255; b += c and 255 }; k[y * kw + x] = ((r / 36) shl 16) or ((g / 36) shl 8) or (b / 36) }
        val o = IntArray(k.size); repeat(5) { for (y in 0 until kh) for (x in 0 until kw) { var r = 0; var g = 0; var b = 0; for (dy in -1..1) for (dx in -1..1) { val c = k[(y + dy).coerceIn(0, kh - 1) * kw + (x + dx).coerceIn(0, kw - 1)]; r += c ushr 16 and 255; g += c ushr 8 and 255; b += c and 255 }; o[y * kw + x] = ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9) }; System.arraycopy(o, 0, k, 0, k.size) }
        // Hochrechnen mit 8 Bit Nachkomma und etwas Streuung, sonst entstehen im Dunkeln Stufen
        viele(teile) { t -> for (y in h * t / teile until h * (t + 1) / teile) { val fy = ((y + .5) / h * kh - .5).coerceIn(0.0, kh - 1.0); val iy = min(kh - 2, fy.toInt()); val vy = fy - iy; for (x in 0 until w) { val fx = ((x + .5) / w * kw - .5).coerceIn(0.0, kw - 1.0); val ix = min(kw - 2, fx.toInt()); val vx = fx - ix
            val p = iy * kw + ix; val a = k[p]; val b = k[p + 1]; val c = k[p + kw]; val d = k[p + kw + 1]; val w0 = (1 - vx) * (1 - vy) * .36; val w1 = vx * (1 - vy) * .36; val w2 = (1 - vx) * vy * .36; val w3 = vx * vy * .36; val streu = STREU[(y and 3) * 4 + (x and 3)]
            ziel[y * w + x] = (((a ushr 16 and 255) * w0 + (b ushr 16 and 255) * w1 + (c ushr 16 and 255) * w2 + (d ushr 16 and 255) * w3 + streu).toInt() shl 16) or (((a ushr 8 and 255) * w0 + (b ushr 8 and 255) * w1 + (c ushr 8 and 255) * w2 + (d ushr 8 and 255) * w3 + streu).toInt() shl 8) or ((a and 255) * w0 + (b and 255) * w1 + (c and 255) * w2 + (d and 255) * w3 + streu).toInt() } } }
    }
    companion object { val STREU = doubleArrayOf(0.0, 8.0, 2.0, 10.0, 12.0, 4.0, 14.0, 6.0, 3.0, 11.0, 1.0, 9.0, 15.0, 7.0, 13.0, 5.0).map { (it + .5) / 16 }.toDoubleArray() }
}

object FilmBau {
    // ---------- Ton ----------
    /** Ton als WAV, auf den Abtastwert genau gemischt: Musik, dazu jedes Stück in seiner Lautstärke; weich begrenzt statt abgeschnitten */
    fun ton(p: Plan, g: LongArray, ziel: File, ab: () -> Boolean) = ton(p, g, Platte(ziel), ab)
    /** Zwischenstände: offen in temp, bei Aufnahmen aus dem Tresor verschlüsselt */
    private fun zwischen(p: Plan, name: String, endung: String): Ablage = Kammer.zwischen(p.geheim, name, endung)
    fun ton(p: Plan, g: LongArray, ziel: Ablage, ab: () -> Boolean): Boolean {
        fun st(us: Long): Long { return us * TON / 1_000_000 }
        val n = st(g.last()); val hoerbar = p.l.map { it.video && it.normal && !p.zumTon(it) && it.laut * p.tonLaut > .005f && Spur.von(it.d).ton }; val orig = hoerbar.any { it }; val mu = p.musik?.takeIf { p.musikLaut > .005f && (p.l.isEmpty() || p.l.any { it.haupt > .005f }) }
        val band = p.tonband.any { it.laut > .005f && it.ab * 1000 < g.last() }; if (!orig && mu == null && !band) return false
        val fc = zwischen(p, "band", ".pcm"); val fa = zwischen(p, "orig", ".pcm"); val fb = zwischen(p, "musik", ".pcm"); val laut = FloatArray(p.l.size) { p.l[it].laut * p.tonLaut }; val grenze = LongArray(p.l.size + 1) { st(g[it]) }
        try {
            if (orig) BufferedOutputStream(fa.aus(), 1 shl 16).use { o -> p.l.forEachIndexed { i, k -> val m = grenze[i + 1] - grenze[i]; if (hoerbar[i]) Ff.ton(k.d.ein, p.quelle(i, g).first * 1000, m, o, ab, Spur.von(k.d).mono) else Ff.stille(m * 4, o) } }
            if (mu != null) BufferedOutputStream(fb.aus(), 1 shl 16).use { Ff.ton(mu.ein, p.musikAbUs, n, it, ab, Spur.von(mu).mono) }
            if (band) band(p, n, fc, ab)
            val raum = if ((orig || band) && mu != null && p.platz) vortritt(if (orig) fa else null, if (band) fc else null, n, grenze, laut) else null; val je = (TON * Vortritt.SCHRITT).toInt()
            fun platz(q: Long): Float { if (raum == null || raum.isEmpty()) return 1f; val x = q / je.toFloat(); val i = x.toInt().coerceIn(0, raum.size - 1); val a = raum[i]; return a + (raum[min(i + 1, raum.size - 1)] - a) * (x - i).coerceIn(0f, 1f) }
            val a = if (orig) BufferedInputStream(fa.ein(), 1 shl 16) else null; val b = if (mu != null) BufferedInputStream(fb.ein(), 1 shl 16) else null; val c = if (band) BufferedInputStream(fc.ein(), 1 shl 16) else null; val pa = ByteArray(8192); val pb = ByteArray(8192); val pc = ByteArray(8192); val z = ByteArray(8192)
            fun w(q: ByteArray, x: Int): Float { return ((q[x].toInt() and 255) or (q[x + 1].toInt() shl 8)).toShort().toFloat() }
            BufferedOutputStream(ziel.aus(), 1 shl 16).use { o ->
                o.write(wavKopf(n, TON, 2)); val aus = if (p.ausblenden) min(n / 2f, TON * 2.5f) else TON * .3f; val ein = TON * if (p.getaktet) .003f else .2f; val schluss = TON * .15f; var k = 0L; var i = 0; var gg = p.l.firstOrNull()?.haupt ?: 1f; val grenz = (orig && mu != null) || band || p.musikLaut > 1 || laut.any { it > 1 }
                while (k < n) {
                    if (ab()) throw InterruptedException("abgebrochen"); val m = min(2048L, n - k).toInt(); a?.voll(pa, m * 4); b?.voll(pb, m * 4); c?.voll(pc, m * 4)
                    for (j in 0 until m) { val q = k + j; while (i < laut.size - 1 && q >= grenze[i + 1]) i++
                        // vier Tausendstel ein und aus an jedem Schnitt, damit im Originalton nichts knackt
                        val ge = min(1f, (n - q) / schluss); val gt = laut[i] * min(1f, min(q - grenze[i], grenze[i + 1] - q) / 192f); gg += ((p.l.getOrNull(i)?.haupt ?: 1f) - gg) * .002f; val gm = if (b != null) p.musikLaut * gg * min(1f, q / ein) * min(1f, (n - q) / aus) * platz(q) else 0f
                        for (s in 0..1) { val x = j * 4 + s * 2; var v = 0f; if (a != null) v += w(pa, x) * gt; if (b != null) v += w(pb, x) * gm; if (c != null) v += w(pc, x) * Tonband.GEWICHT
                            if (grenz) { val e = abs(v) / 32767f; if (e > .8f) v = Math.signum(v) * 32767f * (.8f + .2f * Math.tanh(((e - .8f) / .2f).toDouble()).toFloat()) }
                            val r = Math.round(v * ge).coerceIn(-32768, 32767); z[x] = r.toByte(); z[x + 1] = (r shr 8).toByte() } }
                    o.write(z, 0, m * 4); k += m } }
            a?.close(); b?.close(); c?.close(); return true
        } finally { fa.weg(); fb.weg(); fc.weg() }
    }
    /** Alles aus der Tonleiste in eine Rohdatei */
    private fun band(p: Plan, n: Long, ziel: Ablage, ab: () -> Boolean) = BufferedOutputStream(ziel.aus(), 1 shl 16).use { o -> Tonband.mischen(p.tonband, n, TON, o, { i -> val f = zwischen(p, "ton$i", ".pcm"); object : Tonband.Zwischen { override fun aus() = f.aus(); override fun ein() = f.ein(); override fun weg() = f.weg() } }, { i, von, m, aus -> val d = p.tonband[i].d; if (Spur.von(d).ton) Ff.ton(d.ein, von, m, aus, ab, Spur.von(d).mono) else Ff.stille(m * 4, aus) }, ab) }
    /** Wie laut die Musik gerade sein darf, für die Vorschau im Fenster */
    fun platzKurve(p: Plan): FloatArray? { val g = p.grenzen(); val grenze = LongArray(p.l.size + 1) { g[it] * TON / 1_000_000 }; val f = zwischen(p, "platz", ".pcm"); val fc = zwischen(p, "platzb", ".pcm"); val n = grenze.last(); val band = p.tonband.any { it.laut > .005f && it.ab * 1000 < g.last() }
        try { var da = false; BufferedOutputStream(f.aus(), 1 shl 16).use { o -> p.l.forEachIndexed { i, k -> val m = grenze[i + 1] - grenze[i]; if (k.video && k.normal && k.laut * p.tonLaut > .005f && Spur.von(k.d).ton) { da = true; Ff.ton(k.d.ein, p.quelle(i, g).first * 1000, m, o, { false }, Spur.von(k.d).mono) } else Ff.stille(m * 4, o) } }; if (band) band(p, n, fc) { false }; return if (da || band) vortritt(if (da) f else null, if (band) fc else null, n, grenze, FloatArray(p.l.size) { p.l[it].laut * p.tonLaut }) else null } finally { f.weg(); fc.weg() } }
    /** [f] = Originalton mit der Lautstärke je Stück, [band] = fertig gemischte Tonleiste */
    private fun vortritt(f: Ablage?, band: Ablage?, n: Long, grenze: LongArray, laut: FloatArray): FloatArray { val v = Vortritt(TON); var q = 0L; var i = 0; val b = ByteArray(1 shl 14); val c = ByteArray(1 shl 14); fun w(x: ByteArray, p: Int) = ((x[p].toInt() and 255) or (x[p + 1].toInt() shl 8)).toShort() + ((x[p + 2].toInt() and 255) or (x[p + 3].toInt() shl 8)).toShort()
        val e = f?.let { BufferedInputStream(it.ein(), 1 shl 16) }; val d = band?.let { BufferedInputStream(it.ein(), 1 shl 16) }
        try { var rest = n * 4; while (rest > 0) { val m = min(rest, b.size.toLong()).toInt(); if (e?.voll(b, m) == false || d?.voll(c, m) == false) break; rest -= m; var p = 0; while (p < m) { while (i < laut.size - 1 && q >= grenze[i + 1]) i++; v.rein(w(b, p) / 65536f * (laut.getOrNull(i) ?: 0f) + w(c, p) / 65536f * Tonband.GEWICHT); p += 4; q++ } } } finally { e?.close(); d?.close() }
        return v.verlauf() }
    fun wavKopf(n: Long, rate: Int, kanaele: Int): ByteArray { val d = (n * 2 * kanaele).toInt(); return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + d).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(kanaele.toShort()).putInt(rate).putInt(rate * 2 * kanaele).putShort((2 * kanaele).toShort()).putShort(16).put("data".toByteArray()).putInt(d).array() }

    // ---------- Bild ----------
    /** Bilder eines Stücks der Reihe nach, schon in Filmgröße. Liest in einem eigenen Faden voraus, damit Lesen und Malen gleichzeitig laufen. */
    private class Quelle(val p: Plan, val i: Int, g: LongArray, val w: Int, val h: Int, val fps: Int, faeden: Int = 0) : AutoCloseable {
        val k = p.l[i]; val lang = (g[i + 1] - g[i]) / 1e6; private val q = p.quelle(i, g); val deckt: Boolean; val b: Int; val hh: Int; /** so viel größer als nötig liegt das Bild vor (für Fahrten) */ private val dicht: Double; private val fest: Boolean
        private val ra = k.rampe(if (p.getaktet) k.schlaege else 0); private val rate: Double; @Volatile private var rohr: Rohr? = null; /* 4K-Bilder sind 33 MB groß: dann weniger im Voraus */ private val gross = w * h > 4_000_000; private val voll = ArrayBlockingQueue<IntArray>(if (gross) 1 else 3); private val leer = ArrayBlockingQueue<IntArray>(if (gross) 2 else 6); private var da = -1L; var bild: IntArray; private val stand = lang - p.stand(i, lang); @Volatile private var zu = false; private val filter: String; private var gb0 = 0; private var gh0 = 0
        init {
            val (bw, bh, d) = p.lage(k, w, h); deckt = d; fest = k.fahrt == 0; val zoom = if (fest) k.zoom.toDouble() else k.zoom * 1.22; val o = p.ort(k, 0.0, w, h)
            // nie größer lesen, als die Aufnahme hergibt: das bringt nur Rechenzeit
            val hoechst = if (k.d.breite > 0) max(1.0, k.d.breite / bw) else 1.0; dicht = if (fest) 1.0 else min(zoom, max(1.0, hoechst)); val gb = max(2, Math.round(bw * (if (fest) zoom else dicht) / 2).toInt() * 2); val gh = max(2, Math.round(bh * (if (fest) zoom else dicht) / 2).toInt() * 2)
            b = if (fest) min(w, gb) else gb; hh = if (fest) min(h, gh) else gh; val x = if (fest) ((gb - b) / 2.0 - o[1] * w).toInt().coerceIn(0, gb - b) else 0; val y = if (fest) ((gh - hh) / 2.0 - o[2] * h).toInt().coerceIn(0, gh - hh) else 0
            val teil = if (b != gb || hh != gh) ",crop=$b:$hh:$x:$y" else ""; bild = Bildfelder.hole(b * hh)
            if (k.video) { val s = Spur.von(k.d); val langsam = if (k.rampe != 0) .35 else k.tempo.toDouble(); rate = if (k.normal) fps.toDouble() else (fps / min(1.0, langsam)).coerceAtMost(max(fps.toDouble(), min(240.0, Math.round(s.fps).toDouble()))); filter = s.filter(gb, gh) + teil; gb0 = gb; gh0 = gh
                Thread({ var r: Rohr? = null; var roh: java.nio.ByteBuffer? = null; try {
                    val puffer = Bildfelder.holeRoh(b * hh * 4); roh = puffer; var weg = Leser.fuer(k.d, false); var n = 0L
                    // Steigt die Grafikkarte aus, liest der Prozessor ab derselben Stelle weiter
                    while (!zu) { val hw = weg; var ueber = n
                    try { r = Rohr.auf(null) { ziel -> Ff.GRUND + (hw?.vor ?: emptyList()) + (if (faeden > 0) listOf("-threads", "${if (hw != null) 2 else faeden}") else emptyList()) + listOf("-ss", dez(q.first / 1000.0), "-i", k.d.ein, "-an", "-sn", "-t", dez((q.second - q.first) / 1000.0 + .5), "-vf", "fps=${dez(rate, 3)}," + (hw?.dazu(k.d, gb0, gh0) ?: "") + filter, "-f", "rawvideo", "-pix_fmt", "bgra", ziel) } } catch (e: java.io.IOException) { if (hw == null) throw e; Leser.weg(k.d); weg = null; continue }; rohr = r; val rr = r
                    while (!zu && rr.lies(puffer)) { if (ueber > 0) { ueber--; continue }; n++; val z = leer.poll() ?: Bildfelder.hole(b * hh); puffer.asIntBuffer().get(z); while (!zu && !voll.offer(z, 100, TimeUnit.MILLISECONDS)) { } }
                    if (zu || hw == null || (rr.p.waitFor(5, TimeUnit.SECONDS) && rr.p.exitValue() == 0 && n > 0)) break; rr.close(); rr.p.destroyForcibly(); Leser.weg(k.d); weg = null }
                } catch (_: java.io.IOException) { } finally { r?.close(); r?.p?.destroyForcibly(); roh?.let { Bildfelder.gibRoh(it) }; while (!zu && !voll.offer(ENDE, 100, TimeUnit.MILLISECONDS)) { } } }, "bilder").apply { isDaemon = true }.start() }
            else { rate = fps.toDouble(); filter = ""; val v = Bilder.masse(Bilder.lesen(k.d, max(gb, gh)), gb, gh); System.arraycopy(px(if (teil.isEmpty()) v else BufferedImage(b, hh, BufferedImage.TYPE_INT_RGB).also { z -> val gr = z.createGraphics(); gr.drawImage(v, -x, -y, null); gr.dispose() }), 0, bild, 0, bild.size) }
        }
        /** Bringt [bild] auf den Zeitpunkt [t0] (s ab Stückanfang) */
        fun bei(t0: Double, ab: () -> Boolean) {
            if (!k.video) return; val t = min(t0, stand); val ms = if (ra != null) ra.video(t / lang) * lang * 1000 else t * 1000 * k.tempo; val soll = max(0L, Math.floor(ms / 1000 * rate + 1e-3).toLong())
            while (da < soll) { var z = voll.poll(100, TimeUnit.MILLISECONDS); while (z == null) { if (ab()) throw InterruptedException("abgebrochen"); z = voll.poll(100, TimeUnit.MILLISECONDS) }
                if (z === ENDE) { if (da < 0) runCatching { System.arraycopy(px(Bilder.masse(Bilder.ausFf(k.d, max(0, q.first - 200), max(b, hh)), b, hh)), 0, bild, 0, bild.size) }.onFailure { throw Grund("„${k.d.name}“ lässt sich nicht lesen. Nimm die Aufnahme aus dem Film.") }; da = Long.MAX_VALUE; return }
                if (!leer.offer(bild)) Bildfelder.gib(bild); bild = z; da++ }
        }
        /** Legt das Bild in die Szene */
        fun legen(m: Maler, ziel: IntArray, t: Double) { if (fest) m.legen(ziel, bild, b, hh, 1.0, 0.0, 0.0) else { val o = p.ort(k, t / lang, w, h); m.legen(ziel, bild, b, hh, o[0] / dicht, o[1] * w, o[2] * h) } }
        override fun close() { if (zu) return; zu = true; rohr?.let { it.p.destroyForcibly(); it.close() }; while (true) Bildfelder.gib(voll.poll() ?: break); while (true) Bildfelder.gib(leer.poll() ?: break); Bildfelder.gib(bild) }
        companion object { val ENDE = IntArray(0) }
    }

    /** Eine Randfläche: eigener kleiner Film mit einem Stück, das die Fläche ausfüllt */
    private class RandBild(val r: Rand, w: Int, h: Int, fps: Int, faeden: Int) : AutoCloseable {
        val x = (r.ort[0] * w).toInt(); val y = (r.ort[1] * h).toInt(); val b = maxOf(4, Math.round(r.ort[2] * w).toInt() / 2 * 2).coerceAtMost(w - x); val hh = maxOf(4, Math.round(r.ort[3] * h).toInt() / 2 * 2).coerceAtMost(h - y); private val m = Maler(b, hh); private val z = IntArray(b * hh)
        private val q = Plan().let { p -> p.feldB = b; p.feldH = hh; p.fuellen = true; val ms = (r.bis - r.ab) / 1000; p.l += Stueck(r.d).also { it.von = r.von; it.tempo = r.tempo; it.bis = if (it.video) minOf(r.d.dauer, r.von + (ms * r.tempo).toLong() + 1) else ms }; Quelle(p, 0, longArrayOf(0, r.bis - r.ab), b, hh, fps, faeden) }
        fun malen(ziel: IntArray, w: Int, us: Long, ab: () -> Boolean) { val t = maxOf(0.0, (us - r.ab) / 1e6); q.bei(t, ab); q.legen(m, z, t); for (j in 0 until hh) System.arraycopy(z, j * b, ziel, (y + j) * w + x, b) }
        override fun close() = q.close()
    }

    /** Malt die Karte dasselbe wie der Prozessor, und ist sie schneller? Name der Karte und, was dagegen spricht */
    internal fun glProbe(): Pair<String, String> { val w = 1280; val h = 720; val r = java.util.Random(4); val s = IntArray(w * h); val alt = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) { val k = if ((x / 40 + y / 40) % 2 == 0) 40 else 200; s[y * w + x] = ((x * 255 / w) shl 16) or ((y * 255 / h) shl 8) or k; alt[y * w + x] = ((255 - x * 255 / w) shl 16) or (k shl 8) or (y * 255 / h) }
        repeat(60) { val x = r.nextInt(w - 60); val y = r.nextInt(h - 60); val c = r.nextInt(0xFFFFFF); for (j in 0 until 50) for (i in 0 until 50) s[(y + j) * w + x + i] = c }
        val f = Gl.Flaeche(w, h); val name = f.karte
        if (System.getProperty("piks.gl") == null && listOf("GDI Generic", "llvmpipe", "softpipe", "SwiftShader", "Basic Render").any { name.contains(it, true) }) { f.close(); return name to "Dieser PC hat keine nutzbare Grafikkarte." }
        Maler(w, h, f).use { k -> Maler(w, h).use { p -> val a = IntArray(w * h); val b = IntArray(w * h); var tk = 0L; var tp = 0L; var schlecht = 0.0; var viele = 0.0
            fun lage(i: Int) = Lage(1 + .1 * (i % 3), .02 * (i % 4), -.015 * (i % 2), .03 * (i % 3 - 1)).also { l -> if (i % 2 == 1) { l.wX = .06; l.wZoom = .05 }; if (i % 4 == 2) l.farbe = .006; if (i % 5 == 3) l.weiss = .4; l.hell = 1 - .1 * (i % 3); if (i >= 6) { l.deck = .15 * (i - 5); l.glut = i % 2 == 0 } }
            for (i in 0 until 12) { val t0 = System.nanoTime(); k.nach(a, s, alt, lage(i), 1.0); val t1 = System.nanoTime(); p.nach(b, s, alt, lage(i), 1.0); val t2 = System.nanoTime(); if (i > 1) { tk += t1 - t0; tp += t2 - t1 }
                var d = 0L; var n = 0; for (j in a.indices) { val x = a[j]; val y = b[j]; val e = max(abs((x ushr 16 and 255) - (y ushr 16 and 255)), max(abs((x ushr 8 and 255) - (y ushr 8 and 255)), abs((x and 255) - (y and 255)))); d += e; if (e > 6) n++ }; schlecht = max(schlecht, d / a.size.toDouble()); viele = max(viele, n / a.size.toDouble()) }
            protokoll("Effekte: Karte ${dez(tk / 1e7, 1)} ms, Prozessor ${dez(tp / 1e7, 1)} ms je Bild, Unterschied im Mittel ${dez(schlecht, 2)}, deutlich an ${dez(viele * 100, 2)} %")
            return name to if (schlecht > 1.2 || viele > .02) "Die Karte malt die Effekte anders als der Prozessor." else if (tk > tp && System.getProperty("piks.gl") == null) "Der Prozessor malt die Effekte schneller." else "" } } }
    fun schrift(gr: Float): Font = grund.deriveFont(gr)
    private val grund: Font by lazy { runCatching { Font.createFont(Font.TRUETYPE_FONT, File(Orte.programm, "InstrumentSans.ttf")) }.getOrElse { Font(Font.SANS_SERIF, Font.BOLD, 12) } }

    /** Farbtabelle aus Angleichen und Filter; null = nichts zu tun */
    fun tabelle(filter: Int, gewinn: FloatArray?): IntArray? { if (filter == 0 && gewinn == null) return null; val f = Farbe().also { it.filter = filter }; val n = Farbe.N; val m = (n - 1f); val t = IntArray(n * n * n); val a = FloatArray(3); val v = gewinn ?: floatArrayOf(1f, 1f, 1f)
        for (g in 0 until n) for (b in 0 until n) for (r in 0 until n) { a[0] = min(1f, r / m * v[0]); a[1] = min(1f, g / m * v[1]); a[2] = min(1f, b / m * v[2]); f.rechne(a); t[g * n * n + b * n + r] = ((a[0] * 255 + .5f).toInt() shl 16) or ((a[1] * 255 + .5f).toInt() shl 8) or (a[2] * 255 + .5f).toInt() }
        return t }

    /** Rechnet den ganzen Film. [genau] = zum Speichern, sonst schnelle Vorschau mit denselben Schnitten und Wirkungen */
    fun schreiben(p: Plan, ziel: File, kante: Int, klein: Boolean, genau: Boolean, ab: () -> Boolean, fps: Int = 30, stumm: Boolean = false, melde: (String, Float) -> Unit) { if (p.geheim) throw IllegalStateException("Aufnahmen aus dem Tresor nie offen schreiben"); schreiben(p, Platte(ziel), kante, klein, genau, ab, fps, stumm, melde) }
    fun schreiben(p: Plan, ziel: Ablage, kante: Int, klein: Boolean, genau: Boolean, ab: () -> Boolean, fps: Int = 30, /** Zwischenfilm für eine Collage: ohne Ton, dafür fast verlustfrei */ stumm: Boolean = false, melde: (String, Float) -> Unit) {
        if (p.l.isEmpty()) throw Grund("Im Film ist noch nichts."); p.l.firstOrNull { it.d.id != Bestand.KARTE && !(if (it.d.id.startsWith("u:") && it.d.geheim) Kammer.gedreht.containsKey(it.d.id) else it.d.datei.exists()) }?.let { throw Grund("„${it.d.name}“ ist nicht mehr da.") }; p.l.firstOrNull { it.d.fern }?.let { throw Grund("„${it.d.name}“ liegt nur in OneDrive. Hol die Datei zuerst auf den PC.") }
        val (w, h) = p.masse(kante); val g = p.grenzen(); val wav = zwischen(p, "ton", ".wav"); val rand = p.raender(g); var tonFehler: Throwable? = null; var mitTon = false; var ende = false; val n = Math.round(g.last() / 1e6 * fps)
        val halt = { ende || ab() }; val tonFaden = Thread({ try { mitTon = !stumm && ton(p, g, wav, halt) } catch (e: Throwable) { tonFehler = e } }, "ton")
        try {
            melde("Der Film wird vorbereitet", -1f); tonFaden.start(); val gewinn = if (p.angleich) Farbmittel.rechnen(p, melde) else emptyMap(); val quelle = p.l.maxOf { if (it.video) it.d.breite.toLong() * it.d.hoehe else 0L }; val h265 = klein && genau
            var karte = if (genau && !stumm) Karte.fuer(w, h, h265) else null; val liest = genau && p.l.filter { it.video }.map { it.d }.distinctBy { it.id }.let { l -> l.isNotEmpty() && l.map { if (halt()) throw InterruptedException("abgebrochen"); Leser.fuer(it, true) }.count { it != null } * 2 > l.size }; val wer = if (!genau || stumm) "" else if (karte == null && !liest) ", ohne Grafikkarte" else ", mit Grafikkarte"
            tonFaden.join(); tonFehler?.let { throw it }; var viele = Zugleich.zahl(w, h, quelle, karte != null, liest)
            Bildfelder.waehrend { while (true) try { val kod = karte ?: if (stumm) listOf("-c:v", "libx264", "-preset", "ultrafast", "-crf", if (genau) "10" else "20", "-g", "$fps") else if (h265) listOf("-c:v", "libx265", "-preset", "fast", "-crf", "23", "-tag:v", "hvc1", "-x265-params", "log-level=error" + if (viele > 1) ":pools=${Zugleich.kerne / viele}" else "") else listOf("-c:v", "libx264", "-preset", if (genau) "medium" else "ultrafast", "-crf", if (genau) "18" else "25", "-profile:v", "high")
                    val dicht = if (stumm) emptyList() else listOf("-g", if (genau) "${fps * 4}" else "15"); val fd = if (karte == null && viele > 1) listOf("-threads", "${maxOf(2, Zugleich.kerne / viele)}") else emptyList()
                    val t0 = System.nanoTime(); zusammen(p, g, rand, gewinn, ziel, wav.takeIf { mitTon }, w, h, fps, n, viele, kod + dicht + fd + listOf("-pix_fmt", if (karte != null) "nv12" else "yuv420p"), h265, halt) { x -> val s = (System.nanoTime() - t0) / 1e9; val noch = s / x * (1 - x); melde((if (genau) "Film wird gerechnet$wer" else "Vorschau wird gerechnet") + if (genau && !stumm && s > 8 && x > .02f && noch >= 5) ", noch etwa " + (if (noch < 90) "${(noch / 5).toInt() * 5 + 5} Sekunden" else "${Math.round(noch / 60)} Minuten") else "", x) }
                    if (genau && !stumm) { val s = (System.nanoTime() - t0) / 1e9; protokoll("${w}x$h, $n Bilder in ${dez(s, 1)} s, ${if (karte != null) "Grafikkarte" else "Prozessor"}${if (liest) ", gelesen auf der Karte" else ""}, $viele zugleich"); if (n > 90) Merk.setze("rechnung", "Letzter Film: $w × $h, ${dez(n / s, 0)} Bilder je Sekunde, verpackt ${if (karte != null) "von der Grafikkarte" else "vom Prozessor"}, Effekte ${if (Gl.bereit()) "von der Grafikkarte" else "vom Prozessor"}, eingelesen ${if (liest) "von der Grafikkarte" else "vom Prozessor"}, $viele ${if (viele == 1) "Abschnitt" else "Abschnitte"} zugleich, ${Zugleich.kerne} Kerne.") }; break
                } catch (e: OutOfMemoryError) { protokoll("Speicher knapp bei $viele zugleich", e); if (viele == 1) throw Grund("Für diese Größe reicht der Arbeitsspeicher nicht. Nimm eine Stufe kleiner."); viele = 1
                } catch (e: Kodierfehler) { protokoll("Kodieren, ${if (karte != null) "Grafikkarte" else "Prozessor"}, $viele zugleich", e); if (karte != null && viele > Karte.SICHER) viele = Karte.SICHER else if (karte != null) { Karte.weg(w, h, h265); karte = null; viele = Zugleich.zahl(w, h, quelle, false, liest) } else if (viele > 1) viele = 1 else throw if (Orte.temp.usableSpace < 300L shl 20 || ((ziel as? Platte)?.f?.absoluteFile?.parentFile ?: Orte.temp).usableSpace < 300L shl 20) Grund("Der Film ließ sich nicht schreiben. Auf der Festplatte ist kein Platz mehr.") else e } }
        } finally { ende = true; tonFaden.join(5000); wav.weg() }
    }
    private class Kodierfehler(t: String, e: Throwable? = null) : IllegalStateException(t, e)

    /** Teilt den Film an seinen Schnitten auf, rechnet mehrere Abschnitte zugleich und hängt sie ohne neues Kodieren aneinander */
    private fun zusammen(p: Plan, g: LongArray, rand: List<Rand>, gewinn: Map<String, FloatArray>, ziel: Ablage, wav: Ablage?, w: Int, h: Int, fps: Int, n: Long, zugleich: Int, kod: List<String>, h265: Boolean, ab: () -> Boolean, melde: (Float) -> Unit) {
        val teile = abschnitte(p, g, fps, n, zugleich); val platte = (ziel as? Platte)?.f?.absoluteFile; val dateien: List<Ablage> = teile.indices.map { if (platte != null) Platte(File(platte.parentFile, platte.name + ".teil$it.mp4")) else Kammer.Fach() }; val liste = File.createTempFile("teile", ".txt", Orte.temp); val mitte = if (platte != null) Platte(File(platte.parentFile, platte.name + ".teil.mp4")) else ziel; val log = File.createTempFile("ffm", ".txt", Orte.temp)
        val fertig = java.util.concurrent.atomic.AtomicLong(); val dran = java.util.concurrent.atomic.AtomicInteger(); val fehler = java.util.concurrent.atomic.AtomicReference<Throwable>(); val halt = { fehler.get() != null || ab() }; val tabellen = HashMap<String, IntArray?>()
        fun tab(k: String): IntArray? = synchronized(tabellen) { tabellen.getOrPut(k) { tabelle(p.filter, gewinn[k]) } }
        fun rechnen() { while (true) { val i = dran.getAndIncrement(); if (i >= teile.size || halt()) return; try { abschnitt(p, g, rand, ::tab, dateien[i], teile[i].first, teile[i].last + 1, w, h, fps, kod, Zugleich.faeden(zugleich), halt) { fertig.incrementAndGet() } } catch (e: Throwable) { fehler.compareAndSet(null, e); return } } }
        try {
            val faeden = List(minOf(zugleich, teile.size)) { Thread({ rechnen() }, "film$it").apply { start() } }
            while (faeden.any { it.isAlive }) { faeden.first { it.isAlive }.join(200); val f = fertig.get(); if (f > 0) melde((f / n.toFloat()).coerceAtMost(1f)) }
            if (ab()) throw InterruptedException("abgebrochen"); fehler.get()?.let { throw it }
            liste.writeText(dateien.joinToString("\n") { "file '" + it.lesen.replace("'", "'\\''") + "'" })
            val a = arrayListOf("-y"); if (dateien.size == 1) a += listOf("-i", dateien[0].lesen) else a += listOf("-f", "concat", "-safe", "0") + (if (platte == null) listOf("-protocol_whitelist", "file,http,tcp") else emptyList()) + listOf("-i", liste.path); if (wav != null) a += listOf("-i", wav.lesen); a += listOf("-map", "0:v", "-c:v", "copy"); if (h265) a += listOf("-tag:v", "hvc1"); if (wav != null) a += listOf("-map", "1:a", "-c:a", "aac", "-b:a", "192k"); a += listOf("-video_track_timescale", "${fps * 512}") + (if (platte != null) listOf("-movflags", "+faststart") else Kammer.MP4) + listOf(mitte.schreiben)
            val e = Ff.start(*a.toTypedArray(), fehlerNach = log); e.outputStream.close(); while (!e.waitFor(100, TimeUnit.MILLISECONDS)) if (ab()) { e.destroyForcibly().waitFor(); throw InterruptedException("abgebrochen") }
            if (e.exitValue() != 0) throw Kodierfehler("Zusammenfügen: " + log.readText().take(800)); (mitte as? Kammer.Fach)?.angekommen(); val da = Ff.bilder(mitte.lesen); if (da != n) throw Kodierfehler("Zusammenfügen: $da statt $n Bilder")
            if (platte != null) { if (platte.exists()) platte.delete(); if (!(mitte as Platte).f.renameTo(platte)) throw Grund("Der Film ließ sich nicht speichern.") }
        } finally { dateien.forEach { it.weg() }; liste.delete(); if (platte != null) mitte.weg(); log.delete() }
    }
    /** Bildnummern der Abschnitte. Getrennt wird nur an Schnitten, möglichst nicht mitten in einer Überblendung (dort müsste das vorige Stück noch einmal gerechnet werden). */
    fun abschnitte(p: Plan, g: LongArray, fps: Int, n: Long, zugleich: Int): List<LongRange> { if (zugleich < 2) return listOf(0 until n)
        val soll = (n / (zugleich * 4)).coerceIn(fps * 3L, fps * 25L); val o = ArrayList<LongRange>(); var von = 0L
        for (i in 1 until p.l.size) { val b = erstes(g[i], fps); if (b <= von || b >= n || (p.spur > 0 && blendet(p, i))) continue; if (b - von >= (if (blendet(p, i)) soll * 2 else soll) && n - b >= fps) { o += von until b; von = b } }
        o += von until n; return o }
    /** Das erste Bild, das schon zum Stück ab [us] gehört; dieselbe Rundung wie beim Malen */
    private fun erstes(us: Long, fps: Int): Long { var f = maxOf(0, us * fps / 1_000_000 - 1); while (f * 1_000_000 / fps + 1 < us) f++; return f }
    private fun blendet(p: Plan, i: Int) = p.ueberVon(i) == Wirkung.WEICH || p.ueberVon(i) == Wirkung.GLUT

    /** Rechnet die Bilder [von] bis vor [bis] in eine eigene Datei ohne Ton */
    private fun abschnitt(p: Plan, g: LongArray, rand: List<Rand>, farben: (String) -> IntArray?, ziel: Ablage, von: Long, bis: Long, w: Int, h: Int, fps: Int, kod: List<String>, faeden: Int, ab: () -> Boolean, eins: () -> Unit) {
        val log = File.createTempFile("ffm", ".txt", Orte.temp); var en: Process? = null; val offen = HashMap<Int, Quelle>(); val randOffen = HashMap<Rand, RandBild>(); var ende = false; var maler: Maler? = null; var schreiber: Thread? = null; val eigene = ArrayList<IntArray>(); fun feld() = Bildfelder.hole(w * h).also { eigene += it }
        try {
            val rohr = Rohr.auf(log) { u -> listOf(Ff.ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${w}x$h", "-r", "$fps", "-i", u, "-map", "0:v", "-vf", Karte.FARBEN) + kod + listOf("-video_track_timescale", "${fps * 512}") + (if (ziel is Platte) emptyList() else Kammer.MP4) + listOf(ziel.schreiben) }; en = rohr.p
            // Schreiben läuft neben dem Malen her
            val gross = w * h > 4_000_000; val fertig = ArrayBlockingQueue<IntArray>(if (gross) 2 else 3); val leer = ArrayBlockingQueue<IntArray>(if (gross) 4 else 6); var schreibFehler: Throwable? = null
            schreiber = Thread({ val roh = Bildfelder.holeRoh(w * h * 4); try { rohr.use { while (true) { val z = fertig.poll(100, TimeUnit.MILLISECONDS) ?: if (ende) break else continue; if (z.isEmpty()) break; roh.clear(); roh.asIntBuffer().put(z); it.schreib(roh); leer.offer(z) } } } catch (e: Throwable) { schreibFehler = e } finally { Bildfelder.gibRoh(roh) } }, "schreiben").apply { isDaemon = true; start() }
            fun kaputt(e: Throwable): Throwable { en.waitFor(3, TimeUnit.SECONDS); return if (e is OutOfMemoryError) e else Kodierfehler("Kodieren: " + log.readText().take(800), e) }
            fun abgeben(z: IntArray) { while (!fertig.offer(z, 100, TimeUnit.MILLISECONDS)) { schreibFehler?.let { throw kaputt(it) }; if (ab()) throw InterruptedException("abgebrochen") } }
            fun quelle(i: Int): Quelle { return offen.getOrPut(i) { Quelle(p, i, g, w, h, fps, faeden) } }

            var wand: List<IntArray>? = null; var wandArt = 0; var wandS: DoubleArray? = null; val m = Maler(w, h, true); maler = m; val fe = if (p.feuer > 0) Feuer(w, h, p.feuer, p.spur) else null; var i = -1; var szene = feld(); var alt: IntArray? = null; var frei: IntArray? = null; var hinter: IntArray? = null; var randAb = 0; var wi: Wirkung.Stueck? = null; val l1 = Lage(); val l2 = Lage(); var tab: IntArray? = null
            // Beginnt der Abschnitt mit einer Überblendung, braucht er das letzte Bild des vorigen Stücks
            var start = 0; while (start + 1 < p.l.size && von * 1_000_000 / fps + 1 >= g[start + 1]) start++; val vor = von > 0 && blendet(p, start); val letztes = if (bis * 1_000_000 / fps + 1 >= g.last()) p.l.size - 1 else { var k = start; while (k + 1 < p.l.size && (bis - 1) * 1_000_000 / fps + 1 >= g[k + 1]) k++; k }
            for (f in (if (vor) von - 1 else von) until bis) {
                if (ab()) throw InterruptedException("abgebrochen"); val us = f * 1_000_000 / fps + 1; var neu = false; val erstes = i < 0
                while (i < 0 || (i + 1 < p.l.size && us >= g[i + 1])) { offen.remove(i)?.close(); i++; neu = true }
                if (neu) { alt?.let { frei = it }; if (blendet(p, i) && !erstes) { alt = szene; szene = frei ?: feld(); frei = null } else alt = null; wi = p.wirkung(i, g); hinter?.let { x -> eigene.remove(x); Bildfelder.gib(x) }; hinter = null; tab = farben(p.l[i].herkunft); fe?.neu() }
                val q = quelle(i)
                // Die nächsten zwei Stücke schon öffnen: ffmpeg braucht für den Anlauf je eine Drittelsekunde
                for (v in i + 1..min(letztes, i + if (gross) 1 else 2)) if (g[v] - us < 2_500_000) quelle(v)
                val t = max(0.0, (us - g[i]) / 1e6); q.bei(t, ab)
                for (r in randOffen.keys.filter { us >= it.bis }) randOffen.remove(r)?.close(); while (randAb < rand.size && rand[randAb].bis <= us) randAb++
                var jetzt = 0; var ri = randAb; while (ri < rand.size && rand[ri].ab - us < (if (gross) 700_000 else 1_500_000)) { val r = rand[ri++]; if (r.bis > us && r.ab < bis * 1_000_000 / fps) randOffen.getOrPut(r) { RandBild(r, w, h, fps, faeden) }; if (r.ab <= us && r.bis > us) jetzt++ }
                if (jetzt > 0) { java.util.Arrays.fill(szene, 0); for ((r, b) in randOffen) if (r.ab <= us) b.malen(szene, w, us, ab) }
                else if (!q.deckt || q.b < w || q.hh < h) { if (p.balken != 1) { val x = hinter ?: feld().also { hinter = it }; if (neu || f % 2 == 0L) m.hintergrund(x, q.bild, q.b, q.hh); System.arraycopy(x, 0, szene, 0, w * h) } else java.util.Arrays.fill(szene, 0) }
                if (neu) { wand = p.randFlaechen(i, w, h); wandArt = RandWirkung.art(p.randFx, i, p.balkenSaat, p.randMix); wandS = if (wand != null) p.schlaegeIn(i, g) else null }
                wand?.let { fl -> RandMaler.malen(szene, w, h, fl, RandWirkung.Stand(wandArt, t.toFloat(), wandS!!, i * 5, p.l[i].drop, p.randKraft)) }
                q.legen(m, szene, t); if (p.l[i].d.id != Bestand.KARTE) fe?.malen(szene, 1.0 / fps); tab?.let { x -> val s = szene; viele(32) { y -> Tabelle.anwenden(s, h * y / 32 * w, h * (y + 1) / 32 * w, x) } }
                if (f < von) continue
                val l = Wirkung.bei(wi!!, t, l1, l2); var hell = 1.0; if (p.weich) { val z = us / 1e6; val r = g.last() / 1e6 - z - 1.0 / fps; val d = min(.5, g.last() / 4e6); hell = min(z / d, r / d).coerceIn(0.0, 1.0) }
                val aus = leer.poll() ?: feld(); m.nach(aus, szene, alt, l, hell); if (l.deck >= 1 && alt != null) { frei = alt; alt = null }
                val k = p.l[i]; if (k.text.isNotBlank()) text(aus, k, w, h, t, (g[i + 1] - g[i]) / 1e6, hell)
                abgeben(aus); eins()
            }
            abgeben(IntArray(0)); while (!en.waitFor(100, TimeUnit.MILLISECONDS)) { schreibFehler?.let { throw kaputt(it) }; if (ab()) throw InterruptedException("abgebrochen") }
            if (en.exitValue() != 0) throw Kodierfehler("Kodieren: " + log.readText().take(800))
        } catch (e: java.io.IOException) { throw Kodierfehler("Kodieren: " + log.readText().take(800), e) }
        finally { ende = true; maler?.close(); offen.values.forEach { it.close() }; randOffen.values.forEach { it.close() }; en?.let { if (it.isAlive) it.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }; schreiber?.join(3000); if (schreiber?.isAlive != true) eigene.forEach { Bildfelder.gib(it) }; log.delete() }
    }
    private fun text(z: IntArray, k: Stueck, w: Int, h: Int, t: Double, lang: Double, hell: Double) {
        val a = (min(1.0, min(t / .3, (lang - t) / .3)).coerceIn(0.0, 1.0) * hell).toFloat(); if (a <= 0) return
        val b = textBild(k.text, k.textLage, w, h); val m = (a * 256).toInt(); val q = b.bild
        viele(8) { s -> for (y in b.hoehe * s / 8 until b.hoehe * (s + 1) / 8) { var i = y * w; var j = (y + b.oben) * w; repeat(w) { val c = q[i++]; val d = (c ushr 24) * m ushr 8; if (d > 0) { val u = z[j]; val n = 255 - d; fun e(sh: Int): Int { return min(255, ((c ushr sh and 255) * m ushr 8) + (u ushr sh and 255) * n / 255) }; z[j] = (e(16) shl 16) or (e(8) shl 8) or e(0) }; j++ } } }
    }
    class TextBild(val bild: IntArray, val oben: Int, val hoehe: Int)
    private val texte = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, TextBild>(8, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, TextBild>?) = size > 6 })
    /** Der Text einmal gemalt, vormultipliziert; je Bild wird er nur noch daraufgelegt */
    private fun textBild(text: String, lage: Int, w: Int, h: Int): TextBild = texte.getOrPut("$w/$h/$lage/$text") {
        var gs = min(w, h) * .075f; val zeilen = text.trim().lines().take(3); val probe = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB_PRE).createGraphics(); fun breit(): Int { probe.font = schrift(gs); return zeilen.maxOf { probe.fontMetrics.stringWidth(it) } }
        val b0 = breit(); if (b0 > w * .88) { gs *= w * .88f / b0; breit() }
        val fm = probe.fontMetrics; val hh = fm.height * zeilen.size; val rand = (gs / 2).toInt(); val oben = (when (lage) { 0 -> h * .08f; 1 -> (h - hh) / 2f; else -> h * .92f - hh }.toInt() - rand).coerceIn(0, max(0, h - hh - 2 * rand)); val ho = min(h - oben, hh + 2 * rand)
        val z = BufferedImage(w, ho, BufferedImage.TYPE_INT_ARGB_PRE); val gr = z.createGraphics(); hints(gr); gr.font = probe.font; var y = rand + fm.ascent.toFloat(); val o = max(1f, gs / 22)
        for (s in zeilen) { val x = (w - fm.stringWidth(s)) / 2f; gr.color = Color(0, 0, 0, 60); for (d in 1..3) gr.drawString(s, x + o * d / 2, y + o * d / 2); gr.color = Color(0, 0, 0, 130); gr.drawString(s, x + o, y + o); gr.color = Color(0xF2, 0xEE, 0xE6); gr.drawString(s, x, y); y += fm.height }
        gr.dispose(); probe.dispose(); TextBild(px(z), oben, ho) }
    private fun hints(g: Graphics2D) { g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON); g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON) }
}

/** Rückwärts und Bumerang als eigener Zwischenfilm; danach ist es ein gewöhnliches Video ohne Ton. Die Kennung sagt, woraus er entstand: `u:Art:von:bis:Aufnahme`. */
object Umkehr {
    const val RUECK = 1; const val BUMERANG = 2; private val ordner = File(Orte.daten, "umkehr").apply { mkdirs() }
    fun herkunft(id: String) = if (id.startsWith("u:")) id.substringAfterLast(':') else id
    fun teile(id: String): List<Long>? = if (id.startsWith("u:")) id.split(':').let { listOf(it[1].toLong(), it[2].toLong(), it[3].toLong()) } else null
    private fun datei(o: Ding, id: String) = File(ordner, o.id + "_" + Bestand.kennung(File(id + "/" + o.geaendert)) + ".mp4")
    fun ding(id: String): Ding? { val (art, von, bis) = teile(id) ?: return null; val o = Bestand.ding(herkunft(id)) ?: return null; val (b, h) = masse(o); val f = datei(o, id); return Ding(id, VIDEO, f, f.length(), o.geaendert, o.datum, b, h, (bis - von) * (if (art == BUMERANG.toLong()) 2 else 1), false, o.name) }
    private fun masse(o: Ding): Pair<Int, Int> { val s = min(1.0, 1920.0 / max(1, max(o.breite, o.hoehe))); return max(16, (o.breite * s / 2).toInt() * 2) to max(16, (o.hoehe * s / 2).toInt() * 2) }
    /** Zwischenfilme, die seit 60 Tagen niemand gebraucht hat; bei Bedarf entstehen sie neu */
    fun aufraeumen() { ordner.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 60L * 86_400_000) it.delete() } }
    fun weg(id: String) { ordner.listFiles()?.forEach { if (it.name.startsWith(id)) it.delete() } }
    /** Fehlt der Zwischenfilm (neuer PC, aufgeräumt), wird er neu gerechnet */
    fun sicherstellen(p: Plan, melde: (String, Float) -> Unit, ab: () -> Boolean) { for (k in p.l.map { it.d }.distinctBy { it.id }) if (k.id.startsWith("u:")) { if (if (k.geheim) !Kammer.gedreht.containsKey(k.id) else !k.datei.exists()) { val (art, von, bis) = teile(k.id)!!; machen(Bestand.ding(herkunft(k.id))!!, von, bis, art.toInt(), melde, ab) } else if (!k.geheim) k.datei.setLastModified(System.currentTimeMillis()) } }
    @Synchronized fun machen(o: Ding, von: Long, bis: Long, art: Int, melde: (String, Float) -> Unit, ab: () -> Boolean): Ding {
        if (bis - von > 60_000) throw Grund("Rückwärts geht für höchstens eine Minute. Kürze das Stück zuerst."); val id = "u:$art:$von:$bis:${o.id}"; val f = datei(o, id); if (if (o.geheim) Kammer.gedreht.containsKey(id) else f.exists()) return ding(id)!!
        val (w, h) = masse(o); val s = Spur.von(o); val fps = min(60.0, s.fps); val roh = w * h * 3 / 2; val t = File(ordner, f.name + ".teil.mp4"); val fach = if (o.geheim) Kammer.Fach() else null; var gut = false; val log = File.createTempFile("ffm", ".txt", Orte.temp)
        // In kurzen Häppchen umdrehen, damit nie die ganze Aufnahme im Speicher liegt
        val je = max(4, min((fps / 2).toInt(), (200_000_000L / roh).toInt())); val zahl = Math.floor((bis - von) / 1000.0 * fps + 1e-6).toInt().coerceAtLeast(2); val rohr = Rohr.auf(log) { u -> listOf(Ff.ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-f", "rawvideo", "-pix_fmt", "yuv420p", "-s", "${w}x$h", "-r", dez(fps, 3), "-i", u, "-vf", Ff.FARBMARKE, "-c:v", "libx264", "-preset", "veryfast", "-crf", "15", "-g", "12", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709") + if (fach != null) Kammer.MP4 + fach.schreiben else listOf("-movflags", "+faststart", t.path) }; val en = rohr.p
        try { rohr.use { aus -> var getan = 0; val alle = zahl * if (art == BUMERANG) 2 else 1
            fun lesen(ab0: Int, n: Int): List<ByteArray> { val r = Rohr.auf(null) { u -> Ff.GRUND + listOf("-ss", dez(von / 1000.0 + ab0 / fps), "-i", o.ein, "-an", "-sn", "-vf", "fps=${dez(fps, 3)}," + s.filter(w, h) + ",scale=out_color_matrix=bt709:out_range=tv", "-frames:v", "$n", "-f", "rawvideo", "-pix_fmt", "yuv420p", u) }; val l = ArrayList<ByteArray>(); try { while (l.size < n) { val b = ByteArray(roh); if (!r.lies(ByteBuffer.wrap(b))) break; l += b } } finally { r.close(); r.p.destroyForcibly() }; return l }
            fun raus(b: ByteArray) { if (ab()) throw InterruptedException("abgebrochen"); aus.schreib(ByteBuffer.wrap(b)); if (getan++ % 10 == 0) melde(if (art == BUMERANG) "Der Bumerang entsteht" else "Das Video wird umgedreht", getan / alle.toFloat()) }
            if (art == BUMERANG) { var a = 0; while (a < zahl) { val l = lesen(a, min(je, zahl - a)); if (l.isEmpty()) break; l.forEach { raus(it) }; a += je } }
            var e = zahl; var letztes: ByteArray? = null; while (e > 0) { val a = max(0, e - je); val l = lesen(a, e - a); for (b in l.asReversed()) { raus(b); letztes = b }; e = a }
            if (getan == 0 || letztes == null) throw Grund("Diese Aufnahme lässt sich nicht umdrehen.") }
            en.waitFor(); if (en.exitValue() != 0) throw IllegalStateException("Umkehren: " + log.readText().take(600)); if (fach != null) { fach.angekommen(); fach.fertig = true; Kammer.gedreht[id] = fach; gut = true } else if (!t.renameTo(f)) throw Grund("Der Zwischenfilm ließ sich nicht speichern."); return ding(id)!!
        } finally { en.destroyForcibly(); log.delete(); t.delete(); if (!gut) fach?.weg() }
    }
}

/** Malt [RandWirkung] in die freien Flächen eines fertigen Hintergrunds */
object RandMaler {
    fun malen(z: IntArray, w: Int, h: Int, fl: List<IntArray>, s: RandWirkung.Stand) { val feld = max(w, h) / 15f
        for ((i, f) in fl.withIndex()) { val (x0, y0, b, hh) = f; val quer = b == w && hh < h; val q = Bildfelder.hole(b * hh); for (y in 0 until hh) System.arraycopy(z, (y0 + y) * w + x0, q, y * b, b); val gx = b / feld; val gy = hh / feld
            viele(32) { k -> val o = FloatArray(4); for (y in hh * k / 32 until hh * (k + 1) / 32) { val v = (y + .5f) / hh; for (x in 0 until b) { val u = (x + .5f) / b; val a = if (quer) (if (i == 0) 1 - v else v) else if (i == 0) 1 - u else u; RandWirkung.punkt(s, a, if (quer) u else v, quer, i == 1, gx, gy, o)
                val qu = if (quer) o[1] else if (i == 0) 1 - o[0] else o[0]; val qv = if (!quer) o[1] else if (i == 0) 1 - o[0] else o[0]; val fx = (qu * b - .5f).coerceIn(0f, b - 1.001f); val fy = (qv * hh - .5f).coerceIn(0f, hh - 1.001f); val ix = fx.toInt(); val iy = fy.toInt(); val ax = fx - ix; val ay = fy - iy; val p = iy * b + ix
                val c0 = q[p]; val c1 = q[p + 1]; val c2 = q[p + b]; val c3 = q[p + b + 1]; var r = 0; for (n in 0..2) { val sh = 16 - 8 * n; val c = (((c0 ushr sh and 255) * (1 - ax) + (c1 ushr sh and 255) * ax) * (1 - ay) + ((c2 ushr sh and 255) * (1 - ax) + (c3 ushr sh and 255) * ax) * ay) * o[2] + o[3] * 255 * RandWirkung.LICHT[n]; r = r shl 8 or (c + .5f).toInt().coerceIn(0, 255) }; z[(y0 + y) * w + x0 + x] = r } } }
            Bildfelder.gib(q) } }
}
