package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Ruhe
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Was mit einem einzelnen Video geschehen soll. Zeiten in ms; [ab] = Stelle im Lied, [einsatz] = wo es im fertigen Video beginnt */
class Clipplan(val r: Rezept, val von: Long, val bis: Long, val tempo: Double, /** 0 aus, 1 sanft, 2 stark */ val ruhe: Int, val laut: Float, val lied: Ding?, val ab: Long, val einsatz: Long, val liedLaut: Float, val weich: Boolean) {
    val lang get() = (bis - von) / tempo
    fun nurTon(d: Ding) = r.leer && ruhe == 0 && tempo == 1.0 && von == 0L && bis >= d.dauer
    companion object { fun lies(j: J, d: Ding, lied: Ding?): Clipplan { val v = j.l("von").coerceIn(0, max(0, d.dauer - 200)); return Clipplan(Rezept.lies(j.j("rezept")), v, j.l("bis", d.dauer).coerceIn(v + 200, max(v + 200, d.dauer)), j.d("tempo", 1.0).coerceIn(.25, 8.0), j.i("ruhe").coerceIn(0, 2), j.f("laut", 1f).coerceIn(0f, 2f), lied, j.l("ab").coerceIn(0, max(0, (lied?.dauer ?: 0) - 300)), j.l("einsatz").coerceIn(0, 86_400_000), j.f("liedLaut", .8f).coerceIn(0f, 2f), j.b("weich", true)) } }
}

/**
 * Ein einzelnes Video bearbeiten: kürzen, Licht und Farbe, Zuschnitt, Zeichnen, Tempo, beruhigen, Musik darunter. Jedes Bild geht durch dieselbe Rechnung wie ein Foto ([Rezept.malen]),
 * darum sieht das Standbild beim Einstellen genauso aus wie das fertige Video. Ändert sich nur der Ton, bleibt die Bildspur unverändert. Das Original bleibt immer.
 */
object VideoWerk {
    private var gemerkt: Pair<String, BufferedImage>? = null
    @Synchronized fun vergessen() { if (gemerkt?.first?.startsWith(Kammer.VOR) == true) gemerkt = null }
    /** Standbild an der Stelle [ms] */
    @Synchronized fun still(d: Ding, ms: Long, kante: Int): BufferedImage { val t = ms.coerceIn(0, max(0, d.dauer - 150)); val k = "${d.id}/${d.geaendert}/$t/$kante"; gemerkt?.takeIf { it.first == k }?.let { return it.second }
        val b = Bilder.ausQuelle(d.ein, t, kante); val z = if (b.type == BufferedImage.TYPE_INT_RGB) b else BufferedImage(b.width, b.height, BufferedImage.TYPE_INT_RGB).also { val g = it.createGraphics(); g.drawImage(b, 0, 0, null); g.dispose() }; gemerkt = k to z; return z }
    fun grund(d: Ding, ms: Long, kante: Int) = if (d.art == VIDEO) still(d, ms, kante) else Foto.klein(d, kante)

    private fun gerade(x: Double) = max(2, (x / 2).toInt() * 2)
    /** Größe, in der die Aufnahme gelesen wird, und die des fertigen Videos */
    fun masse(d: Ding, r: Rezept, kante: Int): IntArray { val (w, h) = r.masse(d.breite, d.hoehe); val s = min(1.0, kante.toDouble() / max(w, h)); val b = gerade(d.breite * s); val hh = gerade(d.hoehe * s); val (x, y) = r.masse(b, hh); return intArrayOf(b, hh, gerade(x.toDouble()), gerade(y.toDouble())) }
    private fun fps(d: Ding, tempo: Double) = min(60.0, Spur.von(d).fps * tempo).coerceAtLeast(10.0)

    /** Liest die Bilder von [von] bis [bis] im gewünschten Tempo mit fester Bildrate */
    private fun lesen(d: Ding, von: Long, bis: Long, b: Int, h: Int, tempo: Double, fps: Double, fmt: String, byte: Int, ab: () -> Boolean, bild: (java.nio.ByteBuffer, Int) -> Unit): Int {
        val r = Rohr.auf(null) { u -> Ff.GRUND + listOf("-ss", dez(von / 1000.0), "-t", dez((bis - von) / 1000.0), "-i", d.ein, "-an", "-sn", "-fps_mode", "cfr", "-r", dez(fps, 3), "-vf", "setpts=(PTS-STARTPTS)/${dez(tempo, 4)},fps=${dez(fps, 3)}," + Spur.von(d).filter(b, h), "-f", "rawvideo", "-pix_fmt", fmt, "-y", u) }
        val roh = Rohr.bilder(b * h * byte); var n = 0
        try { while (r.lies(roh)) { if (ab()) throw InterruptedException("abgebrochen"); bild(roh, n); n++ } } catch (e: java.io.IOException) { if (n == 0) throw e } finally { r.close(); r.p.destroyForcibly().waitFor(3, java.util.concurrent.TimeUnit.SECONDS) }
        return n
    }
    /** Wie die Kamera gewackelt hat: ein Durchlauf mit kleinen Graubildern, dieselbe Rechnung wie am Handy */
    private fun messen(d: Ding, c: Clipplan, fps: Double, ab: () -> Boolean, melde: (Float) -> Unit): Ruhe.Korrektur? { val s = 320.0 / max(d.breite, d.hoehe); val b = max(64, (d.breite * s).toInt() / 4 * 4); val h = max(64, (d.hoehe * s).toInt() / 4 * 4); val u = Ruhe(b, h); val g = ByteArray(b * h); val ges = max(1.0, c.lang / 1000 * fps)
        lesen(d, c.von, c.bis, b, h, c.tempo, fps, "gray", 1, ab) { roh, i -> roh.get(g); u.dazu(Math.round(i * 1e6 / fps), g); if (i % 10 == 0) melde((i / ges).toFloat().coerceIn(0f, 1f)) }
        return u.korrektur(if (c.ruhe == 1) 0f else 1f) }
    /** Wie stark ein Video wackelt, zum Vergleichen */
    internal fun ruck(d: Ding): Double = messen(d, Clipplan(Rezept(), 0, d.dauer, 1.0, 1, 1f, null, 0, 0, 0f, false), fps(d, 1.0), { false }) {}?.vorher?.toDouble() ?: 0.0
    /** [q] um die Korrektur versetzt nach [z] */
    private fun rueck(q: IntArray, z: IntArray, w: Int, h: Int, k: Ruhe.Korrektur, i: Int) { val l = max(w, h).toDouble(); val c = cos(k.a[i].toDouble()); val s = sin(k.a[i].toDouble()); val du = c / k.zoom; val dv = -s / k.zoom
        viele(32) { t -> for (y in h * t / 32 until h * (t + 1) / 32) { val qy = (y + .5 - h / 2.0) / k.zoom - k.y[i] * l; val qx = (.5 - w / 2.0) / k.zoom - k.x[i] * l; var u = ((c * qx + s * qy + w / 2.0 - .5) * 65536).toLong(); var v = ((c * qy - s * qx + h / 2.0 - .5) * 65536).toLong(); val a = (du * 65536).toLong(); val e = (dv * 65536).toLong()
            for (x in 0 until w) { val fx = u.coerceIn(0, (w - 1L) shl 16); val fy = v.coerceIn(0, (h - 1L) shl 16); val ix = (fx shr 16).toInt(); val iy = (fy shr 16).toInt(); val p = iy * w + ix; val rx = if (ix < w - 1) 1 else 0; val ry = if (iy < h - 1) w else 0; val gx = (fx.toInt() ushr 8) and 255; val gy = (fy.toInt() ushr 8) and 255
                val w3 = gx * gy ushr 8; val w1 = gx - w3; val w2 = gy - w3; val w0 = 256 - gx - gy + w3; val m = q[p]; val n = q[p + rx]; val o = q[p + ry]; val r = q[p + rx + ry]
                val rb = ((m and 0xFF00FF) * w0.toLong() + (n and 0xFF00FF) * w1.toLong() + (o and 0xFF00FF) * w2.toLong() + (r and 0xFF00FF) * w3.toLong()) ushr 8; val gr = ((m ushr 8 and 255) * w0 + (n ushr 8 and 255) * w1 + (o ushr 8 and 255) * w2 + (r ushr 8 and 255) * w3) ushr 8
                z[y * w + x] = (rb.toInt() and 0xFF00FF) or (gr shl 8); u += a; v += e } } } }

    /** Ton: [n] = Nummer der ersten Eingabe mit Ton. Liefert die Eingaben und die Angaben für ffmpeg, leer = kein Ton */
    private fun ton(d: Ding, c: Clipplan, n: Int): Pair<List<String>, List<String>> { val sp = Spur.von(d); val eigen = sp.ton && c.laut > 0; val lied = c.lied?.takeIf { c.liedLaut > 0 && c.einsatz < c.lang - 100 }; if (!eigen && lied == null) return emptyList<String>() to listOf("-an")
        val ein = ArrayList<String>(); val f = ArrayList<String>(); var k = n
        if (eigen) { ein += listOf("-ss", dez(c.von / 1000.0), "-t", dez((c.bis - c.von) / 1000.0), "-i", d.ein); var t = c.tempo; val a = ArrayList<String>(); while (t < .5) { a += "atempo=0.5"; t /= .5 }; if (t != 1.0) a += "atempo=${dez(t, 5)}"
            f += "[$k:a:0]" + (if (sp.mono) Ff.MONO + "," else "") + "aresample=48000,aformat=channel_layouts=stereo," + a.joinToString("") { "$it," } + "volume=${dez(c.laut.toDouble(), 3)}[o]"; k++ }
        if (lied != null) { val lang = min(c.lang - c.einsatz, (lied.dauer - c.ab).toDouble()) / 1000; ein += listOf("-ss", dez(c.ab / 1000.0), "-t", dez(lang), "-i", lied.ein); val b = min(1.5, lang / 3)
            f += "[$k:a:0]" + (if (Spur.von(lied).mono) Ff.MONO + "," else "") + "aresample=48000,aformat=channel_layouts=stereo," + (if (c.weich) "afade=t=in:d=0.05,afade=t=out:st=${dez(lang - b)}:d=${dez(b)}," else "") + "volume=${dez(c.liedLaut.toDouble(), 3)},adelay=${c.einsatz}:all=1[l]" }
        f += (if (eigen && lied != null) "[o][l]amix=inputs=2:normalize=0:duration=longest" else if (eigen) "[o]anull" else "[l]anull") + ",alimiter=limit=0.97:level=0:latency=1,apad[t]"
        return ein to listOf("-filter_complex", f.joinToString(";"), "-map", "[t]", "-c:a", "aac", "-b:a", "256k") }

    /** Rechnet das Video nach [ziel]. [genau] = zum Speichern, sonst schnelle Vorschau */
    fun schreiben(d: Ding, c: Clipplan, ziel: Ablage, kante: Int, genau: Boolean, endung: String = "mp4", melde: (String, Float) -> Unit, ab: () -> Boolean) {
        val offen = (ziel as? Platte)?.f; val t = offen?.let { File(it.absoluteFile.parentFile, it.name + ".teil.$endung") }; val hin = if (t != null) (if (endung == "mkv") emptyList() else listOf("-movflags", "+faststart")) + t.path else Kammer.MP4 + ziel.schreiben
        try {
            if (c.nurTon(d)) { melde("Der Ton wird gemischt", -1f); val (ein, aus) = ton(d, c, 1); Ff.lauf(*(listOf("-y", "-i", d.ein) + ein + listOf("-map", "0:v:0") + aus + listOf("-map_metadata", "0", "-c:v", "copy", "-t", dez(d.dauer / 1000.0)) + hin).toTypedArray(), ab = ab) }
            else { val (b, h, w2, h2) = masse(d, c.r, kante); val fps = fps(d, c.tempo); val ruhe = if (c.ruhe > 0) messen(d, c, fps, ab) { melde("Piks misst, wie die Kamera gewackelt hat", it) } else null; var karte = if (genau) Karte.fuer(w2, h2, false) else null
                while (true) try { bilder(d, c, b, h, w2, h2, fps, ruhe, karte, genau, hin, melde, ab); break } catch (e: java.io.IOException) { if (karte == null) throw Grund("Das Video ließ sich nicht schreiben. Ist noch genug Platz auf der Festplatte?"); protokoll("Video auf der Grafikkarte", e); Karte.weg(w2, h2, false); karte = null } }
            if (t != null) { offen.delete(); if (!t.renameTo(offen)) throw Grund("Das Video ließ sich nicht speichern.") } else { (ziel as? Kammer.Fach)?.angekommen(); if (Ff.bilder(ziel.lesen) < 1) throw Grund("Das Video ließ sich nicht speichern.") }
        } finally { t?.delete() }
    }
    private fun bilder(d: Ding, c: Clipplan, b: Int, h: Int, w2: Int, h2: Int, fps: Double, ruhe: Ruhe.Korrektur?, karte: List<String>?, genau: Boolean, hin: List<String>, melde: (String, Float) -> Unit, ab: () -> Boolean) {
        val log = File.createTempFile("ffm", ".txt", Orte.temp); val ges = max(1.0, c.lang / 1000 * fps); val (ein, ton) = ton(d, c, 1); val kod = karte ?: listOf("-c:v", "libx264", "-preset", if (genau) "medium" else "ultrafast", "-crf", if (genau) "18" else "24", "-profile:v", "high")
        val r = Rohr.auf(log) { u -> Ff.GRUND + listOf("-y", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${w2}x$h2", "-r", dez(fps, 3), "-i", u) + ein + listOf("-map", "0:v") + ton + listOf("-vf", Karte.FARBEN) + kod + listOf("-g", "${(fps * 2).toInt()}", "-pix_fmt", if (karte != null) "nv12" else "yuv420p", "-t", dez(c.lang / 1000)) + hin }
        try { val roh = Rohr.bilder(w2 * h2 * 4); val a = BufferedImage(b, h, BufferedImage.TYPE_INT_RGB); val f = if (ruhe != null) BufferedImage(b, h, BufferedImage.TYPE_INT_RGB) else a; val voll = (max(d.breite, d.hoehe)).coerceAtLeast(1); val zeile = IntArray(w2 * h2)
            val n = lesen(d, c.von, c.bis, b, h, c.tempo, fps, "bgra", 4, ab) { q, i -> q.asIntBuffer().get(px(a)); if (ruhe != null) rueck(px(a), px(f), b, h, ruhe, ruhe.stelle(Math.round(i * 1e6 / fps)))
                val o = if (c.r.leer) f else c.r.malen(f, voll); val p = px(o); if (o.width == w2 && o.height == h2) { roh.clear(); roh.asIntBuffer().put(p) } else { for (y in 0 until h2) System.arraycopy(p, min(y, o.height - 1) * o.width, zeile, y * w2, min(w2, o.width)); roh.clear(); roh.asIntBuffer().put(zeile) }
                r.schreib(roh); if (i % 5 == 0) melde(if (genau) "Das Video wird gerechnet" else "Die Vorschau wird gerechnet", (i / ges).toFloat().coerceIn(0f, 1f)) }
            r.close(); if (n < 2) throw Grund("Der Ausschnitt ist zu kurz."); while (!r.p.waitFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)) if (ab()) throw InterruptedException("abgebrochen")
            if (r.p.exitValue() != 0) throw java.io.IOException(log.readText().take(800))
        } finally { r.close(); r.p.destroyForcibly().waitFor(3, java.util.concurrent.TimeUnit.SECONDS); log.delete() }
    }
    /** Neues Video neben dem Original, oder wieder im Tresor; null = Tresor */
    fun sichern(d: Ding, c: Clipplan, kante: Int, melde: (String, Float) -> Unit, ab: () -> Boolean): Ding? {
        val zusatz = if (c.nurTon(d)) "_Musik" else "_Piks"; val m = masse(d, c.r, kante); val (w, h) = if (c.nurTon(d)) d.breite to d.hoehe else m[2] to m[3]
        if (d.geheim) { val f = Kammer.Fach(); try { schreiben(d, c, f, kante, true, "mp4", melde, ab); Kammer.ablegen(f, d.name.substringBeforeLast('.') + "$zusatz.mp4", Kammer.ordnerVon(listOf(d)), w, h, Math.round(c.lang), ab) {} } finally { f.weg() }; return null }
        val endung = if (c.nurTon(d)) d.datei.extension.lowercase().let { if (it in setOf("mp4", "mov", "m4v", "mkv")) it else "mkv" } else "mp4"; val o = d.datei.absoluteFile.parentFile; val z = Foto.frei(o, d.datei.nameWithoutExtension + zusatz, endung)
        schreiben(d, c, Platte(z), kante, true, endung, melde, ab); z.setLastModified(d.datum); return Bestand.dazu(z)
    }
    /** Das Bild an dieser Stelle in voller Größe */
    fun einzelbild(d: Ding, r: Rezept, ms: Long): Ding? { val b = r.malen(still(d, ms, 20_000), 0); val n = d.name.substringBeforeLast('.') + "_Bild"; if (d.geheim) { Kammer.fotoAblegen(b, "$n.jpg", d); return null }
        val z = Foto.frei(d.datei.absoluteFile.parentFile, n, "jpg"); try { z.outputStream().buffered().use { Bilder.jpeg(b, .95f, it) } } catch (e: java.io.IOException) { z.delete(); throw Grund("Das Foto ließ sich nicht speichern.") }; z.setLastModified(d.datum); return Bestand.dazu(z) }
}
