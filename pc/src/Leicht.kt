package de.gansklebrig.piks.pc

import java.io.File
import java.util.concurrent.LinkedBlockingDeque

/** Leichte Fassungen großer Videos für die flüssige Vorschau. Der fertige Film nimmt immer das Original. */
object Leicht {
    private val ordner = File(Orte.daten, "leicht").apply { mkdirs() }; private val schlange = LinkedBlockingDeque<Ding>(); private val wartet = java.util.Collections.synchronizedSet(HashSet<String>()); private val kaputt = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile var stand = ""; private set
    fun datei(d: Ding) = File(ordner, "${d.id}_${(d.geaendert xor d.groesse).toString(36)}.mp4")
    fun da(d: Ding): File? = if (d.geheim) null else datei(d).takeIf { it.exists() }
    /** Liegt eine leichte Fassung bereit? Bei Aufnahmen aus dem Tresor ist sie verschlüsselt ([Kammer.leicht]) */
    fun bereit(d: Ding) = if (d.geheim) Kammer.leicht[d.id]?.fertig == true else da(d) != null
    /** Kann das Fenster das Original selbst flüssig zeigen? */
    fun noetig(d: Ding): Boolean { if (d.id.startsWith("u:")) return false; val s = Spur.von(d); return s.codec != "h264" || s.hdr.isNotEmpty() || maxOf(d.breite, d.hoehe) > 1930 || s.fps > 61 || (if (d.geheim) d.name.substringAfterLast('.') else d.datei.extension).lowercase() !in setOf("mp4", "m4v", "mov") }
    fun misslungen(d: Ding) = d.id in kaputt
    init { Thread({ while (true) { val d = schlange.take(); try { machen(d) } catch (e: Throwable) { kaputt += d.id; protokoll("Leichte Fassung${if (d.geheim) "" else " " + d.name}", e) } finally { wartet -= d.id; stand = "" } } }, "leicht").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start() }
    /** [eilig]: zuerst machen, weil jemand davor wartet */
    fun bestellen(d: Ding, eilig: Boolean = false) { if (d.fern || d.art != VIDEO || bereit(d) || d.id in kaputt) return; if (wartet.add(d.id)) { if (eilig) schlange.putFirst(d) else schlange.put(d) } else if (eilig && schlange.remove(d)) schlange.putFirst(d) }
    private fun machen(d: Ding) { if (!d.geheim) { machen(d, null); return }; if (bereit(d) || Kammer.ding(d.id) == null) return; Kammer.Pfand().use { val f = Kammer.Fach(); try { machen(d, f); f.angekommen(); if (Ff.bilder(f.lesen) < 1) throw IllegalStateException("leer"); f.fertig = true; Kammer.leicht[d.id] = f } finally { if (!f.fertig) f.weg() } } }
    private fun machen(d: Ding, fach: Kammer.Fach?) { val z = datei(d); if (fach == null && z.exists()) return; platz(); val s = Spur.von(d); val f = minOf(1.0, 960.0 / maxOf(1, maxOf(d.breite, d.hoehe))); val b = maxOf(2, (d.breite * f / 2).toInt() * 2); val h = maxOf(2, (d.hoehe * f / 2).toInt() * 2); val t = File(ordner, z.name + ".teil.mp4")
        try { val hw = Leser.fuer(d, true); val p = Ff.start("-y", *(hw?.vor ?: emptyList()).toTypedArray(), "-i", d.ein, "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-vf", (if (s.fps > 61) "fps=60," else "") + (hw?.dazu(d, b, h) ?: "") + s.filter(b, h) + ",scale=out_color_matrix=bt709:out_range=tv,${Ff.FARBMARKE}", "-pix_fmt", "yuv420p", "-c:v", "libx264", "-preset", "ultrafast", "-crf", "24", "-g", "12", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-c:a", "aac", "-b:a", "128k", "-ac", "2", *(if (fach == null) arrayOf("-movflags", "+faststart") else Kammer.MP4.toTypedArray()), "-progress", "pipe:1", fach?.schreiben ?: t.path); p.outputStream.close()
            p.inputStream.bufferedReader().useLines { l -> for (zeile in l) if (zeile.startsWith("out_time_us=")) { val us = zeile.substringAfter('=').toLongOrNull() ?: continue; stand = "${d.id} ${(us / 10.0 / maxOf(1, d.dauer)).toInt().coerceIn(0, 100)} ${schlange.size}" } }
            if (p.waitFor() != 0 || (fach == null && t.length() < 500)) { if (hw != null) { Leser.weg(d); machen(d, fach); return }; throw IllegalStateException("ffmpeg") }; if (fach == null) t.renameTo(z) } finally { t.delete() } }
    /** Höchstens 6 GB, das am längsten Ungenutzte fällt weg */
    private fun platz() { val l = ordner.listFiles()?.sortedByDescending { it.lastModified() } ?: return; var n = 0L; for (f in l) { n += f.length(); if (n > 6_000_000_000L) f.delete() } }
    fun weg(id: String) { ordner.listFiles()?.forEach { if (it.name.startsWith(id)) it.delete() } }
}
