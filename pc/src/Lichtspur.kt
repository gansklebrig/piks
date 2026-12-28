package de.gansklebrig.piks.pc

import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Aus einem Video ein Foto wie mit Langzeitbelichtung: Das erste Bild bleibt scharf stehen, von allen weiteren kommt nur das Helle dazu
 * (an jeder Stelle gewinnt der hellste Punkt). Dieselbe Rechnung wie am Handy, hier auf allen Kernen.
 */
object Lichtspur {
    /** Helligkeit, ab der etwas zur Spur zählt, und ab der es ganz zählt: nur Feuer, auch Schwächeres, alles Helle */
    val STUFEN = listOf(.42f to .72f, .26f to .5f, .12f to .3f)
    /** Gewicht (0..256) je Helligkeit des Punkts */
    private fun gewicht(stufe: Int): IntArray { val (a, v) = STUFEN[stufe]; return IntArray(256) { val t = ((it / 255f - a) / (v - a)).coerceIn(0f, 1f); Math.round(t * t * (3 - 2 * t) * 256) } }
    private fun masse(d: Ding, lang: Int): Pair<Int, Int> { val s = min(1.0, lang.toDouble() / max(d.breite, d.hoehe)); return max(2, (d.breite * s / 2).toInt() * 2) to max(2, (d.hoehe * s / 2).toInt() * 2) }
    /** Alle Bilder von [von] bis [bis] (ms) der Reihe nach */
    private fun lesen(d: Ding, von: Long, bis: Long, b: Int, h: Int, fps: Double?, ab: () -> Boolean, bild: (IntArray, Int) -> Unit): Int {
        val filter = (if (fps != null) "fps=${dez(fps, 3)}," else "") + Spur.von(d).filter(b, h)
        val r = Rohr.auf(null) { u -> Ff.GRUND + listOf("-ss", dez(von / 1000.0), "-i", d.ein, "-an", "-sn", "-t", dez((bis - von) / 1000.0), "-fps_mode", if (fps == null) "passthrough" else "cfr", "-vf", filter, "-f", "rawvideo", "-pix_fmt", "bgra", u) }
        val roh = Rohr.bilder(b * h * 4); val z = IntArray(b * h); var n = 0
        try { while (r.lies(roh)) { if (ab()) throw InterruptedException("abgebrochen"); roh.asIntBuffer().get(z); bild(z, n); n++ } } catch (e: java.io.IOException) { if (n == 0) throw e } finally { r.close(); r.p.destroyForcibly() }
        return n
    }
    /** An jeder Stelle gewinnt der hellste Wert */
    private fun dazu(s: IntArray, z: IntArray, w: IntArray) = viele(32) { t -> for (i in s.size / 32 * t until if (t == 31) s.size else s.size / 32 * (t + 1)) { val c = z[i]; var r = c ushr 16 and 255; var g = c ushr 8 and 255; var b = c and 255; val m = w[max(r, max(g, b))]; if (m == 0) continue
        if (m < 256) { r = r * m ushr 8; g = g * m ushr 8; b = b * m ushr 8 }; val a = s[i]; val ar = a ushr 16 and 255; val ag = a ushr 8 and 255; val ab = a and 255; if (r > ar || g > ag || b > ab) s[i] = (max(r, ar) shl 16) or (max(g, ag) shl 8) or max(b, ab) } }

    fun machen(d: Ding, von: Long, bis: Long, stufe: Int, melde: (String, Float) -> Unit, ab: () -> Boolean): BufferedImage {
        val (b, h) = masse(d, 4096); val s = IntArray(b * h); val w = gewicht(stufe); val ges = max(1.0, (bis - von) / 1000.0 * Spur.von(d).fps)
        val n = lesen(d, von, bis, b, h, null, ab) { z, i -> if (i == 0) for (k in z.indices) s[k] = z[k] and 0xFFFFFF else dazu(s, z, w); if (i % 5 == 0) melde("Die Lichtspur entsteht", (i / ges).toFloat().coerceIn(0f, 1f)) }
        if (n < 2) throw Grund("Der Ausschnitt ist zu kurz für eine Lichtspur."); val o = BufferedImage(b, h, BufferedImage.TYPE_INT_RGB); System.arraycopy(s, 0, px(o), 0, s.size); return o
    }
    /** Dasselbe als Video: Die Spur entsteht beim Abspielen. [schweif] = Sekunden, nach denen sie verblasst (0 = sie bleibt stehen). */
    fun film(d: Ding, von: Long, bis: Long, stufe: Int, schweif: Float, ziel: Ablage, melde: (String, Float) -> Unit, ab: () -> Boolean) {
        val (b, h) = masse(d, 1920); val sp = Spur.von(d); val fps = min(60.0, sp.fps); val s = IntArray(b * h); val aus = IntArray(b * h); val w = gewicht(stufe); val ges = max(1.0, (bis - von) / 1000.0 * fps); val log = File.createTempFile("ffm", ".txt", Orte.temp); val offen = (ziel as? Platte)?.f; val t = offen?.let { File(it.parentFile, it.name + ".teil.mp4") }
        val rest = if (schweif > 0) (exp(-1.0 / fps / schweif) * 65536).toInt() else 65536
        val a = listOf(Ff.ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${b}x$h", "-r", dez(fps, 3), "-i", "EIN", "-ss", dez(von / 1000.0), "-t", dez((bis - von) / 1000.0), "-i", d.ein, "-map", "0:v", "-map", "1:a:0?", "-c:a", "aac", "-b:a", "192k",
            "-c:v", "libx264", "-preset", "medium", "-crf", "18", "-g", "${(fps * 2).toInt()}", "-vf", "scale=out_color_matrix=bt709:out_range=tv,${Ff.FARBMARKE}", "-pix_fmt", "yuv420p") + if (t != null) listOf("-movflags", "+faststart", t.path) else Kammer.MP4 + ziel.schreiben
        val r = Rohr.auf(log) { u -> a.map { if (it == "EIN") u else it } }
        try { val roh = Rohr.bilder(b * h * 4)
            val n = lesen(d, von, bis, b, h, fps, ab) { z, i ->
                // verblassen: anteilig und dazu ein fester Schritt, damit auch der letzte Rest verschwindet
                if (i > 0 && schweif > 0) viele(32) { q -> for (k in s.size / 32 * q until if (q == 31) s.size else s.size / 32 * (q + 1)) { val c = s[k]; if (c != 0) s[k] = (max(0, ((c ushr 16 and 255) * rest ushr 16) - 1) shl 16) or (max(0, ((c ushr 8 and 255) * rest ushr 16) - 1) shl 8) or max(0, ((c and 255) * rest ushr 16) - 1) } }
                dazu(s, z, w); viele(32) { q -> for (k in s.size / 32 * q until if (q == 31) s.size else s.size / 32 * (q + 1)) { val x = z[k]; val y = s[k]; aus[k] = (max(x ushr 16 and 255, y ushr 16 and 255) shl 16) or (max(x ushr 8 and 255, y ushr 8 and 255) shl 8) or max(x and 255, y and 255) } }
                roh.clear(); roh.asIntBuffer().put(aus); r.schreib(roh); if (i % 5 == 0) melde("Das Video wird gerechnet", (i / ges).toFloat().coerceIn(0f, 1f)) }
            r.close(); if (n < 2) throw Grund("Der Ausschnitt ist zu kurz für eine Lichtspur."); while (!r.p.waitFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)) if (ab()) throw InterruptedException("abgebrochen")
            if (r.p.exitValue() != 0) throw IllegalStateException("Lichtspur: " + log.readText().take(800)); if (t != null) { offen.delete(); if (!t.renameTo(offen)) throw Grund("Das Video ließ sich nicht speichern.") } else (ziel as? Kammer.Fach)?.angekommen()
        } finally { r.close(); r.p.destroyForcibly().waitFor(3, java.util.concurrent.TimeUnit.SECONDS); log.delete(); t?.delete() }
    }
}
