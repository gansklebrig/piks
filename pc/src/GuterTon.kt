package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Abgleich
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.floor

/**
 * Tauscht den Ton eines Videos gegen eine saubere Aufnahme desselben Moments, dieselbe Rechnung wie am Handy.
 * Das Bild wird unverändert übernommen, das Original bleibt.
 */
object GuterTon {
    private const val RATE = 48000; private const val VERGLEICH = 600_000L
    /** Eine angehörte Aufnahme: Merkmale im Speicher, Mono-Ton in einer Datei */
    private class Aufnahme(val d: Ding, private val datei: File, val merkmale: Abgleich.Merkmale) {
        private val r = RandomAccessFile(datei, "r"); val laenge = r.length() / 2
        fun lesen(ab: Long, ziel: FloatArray) { java.util.Arrays.fill(ziel, 0f); val von = maxOf(0L, ab); val bis = minOf(laenge, ab + ziel.size); if (bis <= von) return; val b = ByteArray(((bis - von) * 2).toInt()); r.seek(von * 2); r.readFully(b); for (i in 0 until b.size / 2) ziel[(von - ab).toInt() + i] = wert(b, i * 2) }
        fun weg() { runCatching { r.close() }; datei.delete() }
    }
    private fun wert(b: ByteArray, i: Int) = ((b[i].toInt() and 255) or (b[i + 1].toInt() shl 8)).toShort() / 32768f
    @Volatile private var gemerkt: Aufnahme? = null

    private fun mono(d: Ding, lang: Long, ab: () -> Boolean, stueck: (ByteArray, Int) -> Unit) {
        val p = Ff.start("-i", d.ein, "-vn", "-sn", "-map", "0:a:0", "-ac", "1", "-ar", "${Abgleich.RATE}", "-t", dez(lang / 1000.0), "-f", "s16le", "-"); p.outputStream.close()
        try { val b = ByteArray(1 shl 16); BufferedInputStream(p.inputStream, 1 shl 17).use { e -> while (true) { if (ab()) throw InterruptedException("abgebrochen"); var n = 0; while (n < b.size) { val m = e.read(b, n, b.size - n); if (m < 0) break; n += m }; if (n < 2) break; stueck(b, n / 2); if (n < b.size) break } } } finally { p.destroyForcibly() }
    }
    @Synchronized private fun anhoeren(d: Ding, melde: (String, Float) -> Unit, ab: () -> Boolean): Aufnahme {
        gemerkt?.let { if (it.d.id == d.id && it.d.geaendert == d.geaendert) return it; it.weg(); gemerkt = null }
        if (Orte.temp.usableSpace < d.dauer * 24 + 300_000_000) throw Grund("Dafür ist auf der Festplatte zu wenig Platz frei.")
        val f = File.createTempFile("aufnahme", ".pcm", Orte.temp); val k = Abgleich.Merkmale(); var da = 0L; val ges = maxOf(1L, d.dauer * Abgleich.RATE / 1000)
        try { BufferedOutputStream(FileOutputStream(f), 1 shl 16).use { o -> val x = FloatArray(1 shl 15); mono(d, d.dauer + 1000, ab) { b, n -> for (i in 0 until n) x[i] = wert(b, i * 2); k.rein(x, n); o.write(b, 0, n * 2); da += n; melde("Piks hört sich die Aufnahme an", (da / ges.toFloat()).coerceIn(0f, 1f)) } } } catch (e: Throwable) { f.delete(); throw e }
        if (da < Abgleich.RATE) { f.delete(); throw Grund("In „${d.name}“ ist kein Ton zu hören.") }
        return Aufnahme(d, f, k).also { gemerkt = it }
    }
    /** Mögliche Stellen, beste zuerst */
    fun finden(v: Ding, a: Ding, melde: (String, Float) -> Unit, ab: () -> Boolean): List<Abgleich.Fund> {
        if (!Spur.von(v).ton) throw Grund("Das Video hat keinen Ton zum Vergleichen."); val auf = anhoeren(a, melde, ab); melde("Piks sucht die passende Stelle", -1f)
        val x = FloatArray((minOf(v.dauer, VERGLEICH) * Abgleich.RATE / 1000).toInt()); var k = 0; mono(v, minOf(v.dauer, VERGLEICH), ab) { b, n -> val m = minOf(n, x.size - k); for (i in 0 until m) x[k + i] = wert(b, i * 2); k += m }
        if (x.none { abs(it) > .002f }) throw Grund("Das Video hat keinen Ton zum Vergleichen.")
        return Abgleich.finden(x, auf.merkmale, auf.laenge, auf::lesen, ab)
    }

    /** weiche Kurve durch vier Abtastwerte */
    private fun kurve(l: FloatArray, j: Int, t: Float): Float { if (t == 0f) return l.getOrElse(j) { 0f }; val a = l.getOrElse(j - 1) { 0f }; val b = l.getOrElse(j) { 0f }; val c = l.getOrElse(j + 1) { 0f }; val d = l.getOrElse(j + 2) { 0f }; return b + .5f * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a))) }
    /** Mischt den Ton für das Video ab [vonMs], [lang] ms, als WAV. [handy] = Anteil des Originaltons (0..1), [versatz] in ms: positiv = Aufnahme später. */
    private fun mischen(v: Ding, a: Ding, stelle: Double, gang: Double, vonMs: Long, lang: Long, handy: Float, versatz: Float, ziel: Ablage, ab: () -> Boolean) {
        val n = lang * RATE / 1000; val g = gang; var p0 = stelle - versatz / 1000.0 + g * vonMs / 1000.0; val start = maxOf(0.0, p0 - 1); val ende = minOf(a.dauer / 1000.0, p0 + lang / 1000.0 * g + 1); val m = maxOf(0L, ((ende - start) * RATE).toLong())
        val fo = Kammer.zwischen(v.geheim, "handy", ".pcm"); val fa = File.createTempFile("gut", ".pcm", Orte.temp); var spitze = 0
        try {
            BufferedOutputStream(fo.aus(), 1 shl 16).use { if (handy > 0 || m < n || p0 < 0 || p0 + lang / 1000.0 > a.dauer / 1000.0) Ff.ton(v.ein, vonMs * 1000, n, it, ab, Spur.von(v).mono) else Ff.stille(n * 4, it) }
            val aus = BufferedOutputStream(FileOutputStream(fa), 1 shl 16); aus.use { o -> if (m > 0) Ff.ton(a.ein, Math.round(start * 1e6), m, object : OutputStream() { override fun write(b: Int) { o.write(b) }; override fun write(b: ByteArray, off: Int, len: Int) { o.write(b, off, len) } }, ab, Spur.von(a).mono) }
            spitze = spitzeVon(a, ab); val laut = if (spitze > 33) (.89f * 32768 / spitze).coerceIn(1f, 8f) * (1 - handy * .3f) else 1f   // zu leise Aufnahmen anheben, nie übersteuern
            if (g == 1.0) p0 = start + Math.round((p0 - start) * RATE) / RATE.toDouble(); val sDauer = a.dauer / 1000.0
            RandomAccessFile(fa, "r").use { r -> DataInputStream(BufferedInputStream(fo.ein(), 1 shl 16)).use { e -> BufferedOutputStream(ziel.aus(), 1 shl 16).use { o ->
                o.write(FilmBau.wavKopf(n, RATE, 2)); val block = 4096; val b = ByteArray(block * 4); val z = ByteArray(block * 4); val l = FloatArray(block + 16); val q = FloatArray(block + 16); val roh = ByteArray(l.size * 4); val da = r.length() / 4; var k = 0L
                while (k < n) { if (ab()) throw InterruptedException("abgebrochen"); val m1 = minOf(block.toLong(), n - k).toInt(); e.readFully(b, 0, m1 * 4)
                    val erst = (p0 + g * k / RATE - start) * RATE; val i0 = floor(erst + 1e-6).toLong() - 1; val von = i0.coerceIn(0, da); val bis = (i0 + l.size).coerceIn(0, da); java.util.Arrays.fill(l, 0f); java.util.Arrays.fill(q, 0f)
                    if (bis > von) { val h = ((bis - von) * 4).toInt(); r.seek(von * 4); r.readFully(roh, 0, h); for (i in 0 until h / 4) { val t = (von - i0).toInt() + i; l[t] = wert(roh, i * 4); q[t] = wert(roh, i * 4 + 2) } }
                    for (i in 0 until m1) { val x = erst + g * i - i0; val j = floor(x + 1e-6).toInt(); val t = (x - j).toFloat().let { if (it < 1e-4f) 0f else it }; val sek = p0 + g * (k + i) / RATE; val d = (minOf(sek, sDauer - sek) / .05).coerceIn(0.0, 1.0).toFloat(); val gh = handy * d + (1 - d)   // wo es keine Aufnahme gibt, bleibt der Originalton
                        for (s in 0..1) { val w = ((kurve(if (s == 0) l else q, j, t) * laut * d + wert(b, i * 4 + s * 2) * gh) * 32767).toInt().coerceIn(-32768, 32767); z[i * 4 + s * 2] = w.toByte(); z[i * 4 + s * 2 + 1] = (w shr 8).toByte() } }
                    o.write(z, 0, m1 * 4); k += m1 } } } }
        } finally { fo.weg(); fa.delete() }
    }
    private val spitzen = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Lauteste Stelle der ganzen Aufnahme, damit Hörprobe und fertiges Video gleich laut sind */
    private fun spitzeVon(a: Ding, ab: () -> Boolean): Int = spitzen.getOrPut("${a.id}/${a.geaendert}") { var s = 0; val auf = gemerkt?.takeIf { it.d.id == a.id }; if (auf != null) { val x = FloatArray(1 shl 16); var k = 0L; while (k < auf.laenge) { if (ab()) throw InterruptedException("abgebrochen"); auf.lesen(k, x); for (v in x) { val y = (abs(v) * 32768).toInt(); if (y > s) s = y }; k += x.size } } else mono(a, a.dauer, ab) { b, n -> for (i in 0 until n) { val y = (abs(wert(b, i * 2)) * 32768).toInt(); if (y > s) s = y } }; s }

    /** Kurze Hörprobe mit Bild. [nur] true = nur der Originalton zum Vergleich */
    fun probe(v: Ding, a: Ding, f: Abgleich.Fund, vonMs: Long, handy: Float, versatz: Float, nur: Boolean, ziel: Ablage, ab: () -> Boolean) {
        val lang = minOf(12_000L, v.dauer - vonMs).coerceAtLeast(500); val w = Kammer.zwischen(v.geheim, "probe", ".wav"); val offen = (ziel as? Platte)?.f; val t = offen?.let { File(it.parentFile, it.name + ".teil.mp4") }
        try { if (nur) BufferedOutputStream(w.aus(), 1 shl 16).use { o -> o.write(FilmBau.wavKopf(lang * RATE / 1000, RATE, 2)); Ff.ton(v.ein, vonMs * 1000, lang * RATE / 1000, o, ab, Spur.von(v).mono) } else mischen(v, a, f.stelle, f.gang, vonMs, lang, handy, versatz, w, ab)
            Ff.lauf("-y", "-ss", dez(vonMs / 1000.0), "-i", v.ein, "-i", w.lesen, "-map", "0:v:0", "-map", "1:a", "-t", dez(lang / 1000.0), "-vf", "scale='min(960,iw)':-2,format=yuv420p", "-c:v", "libx264", "-preset", "ultrafast", "-crf", "24", "-c:a", "aac", "-b:a", "192k", *(if (t != null) arrayOf("-movflags", "+faststart", t.path) else (Kammer.MP4 + ziel.schreiben).toTypedArray()), ab = ab); if (t != null) { offen.delete(); t.renameTo(offen) } else (ziel as? Kammer.Fach)?.angekommen() } finally { w.weg(); t?.delete() }
    }
    fun sichern(v: Ding, a: Ding, stelle: Double, gang: Double, handy: Float, versatz: Float, melde: (Float) -> Unit, ab: () -> Boolean): Ding {
        if (Orte.temp.usableSpace < v.dauer * 600 + 200_000_000 || v.datei.absoluteFile.parentFile.usableSpace < v.groesse + 200_000_000) throw Grund("Dafür ist auf der Festplatte zu wenig Platz frei.")
        val w = Platte(File.createTempFile("ton", ".wav", Orte.temp)); val endung = v.datei.extension.lowercase().let { if (it in setOf("mp4", "mov", "m4v", "mkv")) it else "mp4" }; val z = Foto.frei(v.datei.absoluteFile.parentFile, v.datei.nameWithoutExtension + "_Ton", endung); val t = File(z.parentFile, z.nameWithoutExtension + ".teil.$endung")
        try { melde(.05f); mischen(v, a, stelle, gang, 0, v.dauer, handy, versatz, w, ab); melde(.6f)
            Ff.lauf("-y", "-i", v.datei.path, "-i", w.lesen, "-map", "0:v:0", "-map", "1:a", "-map_metadata", "0", "-c:v", "copy", "-c:a", "aac", "-b:a", "256k", *(if (endung == "mkv") emptyArray() else arrayOf("-movflags", "+faststart+use_metadata_tags")), t.path, ab = ab)
            if (!t.renameTo(z)) throw Grund("Das Video ließ sich nicht speichern."); z.setLastModified(v.geaendert); melde(1f); return Bestand.dazu(z) } finally { w.weg(); t.delete() }
    }
    /** Dasselbe für ein Video aus dem Tresor: alles verschlüsselt, das Ergebnis liegt wieder dort */
    fun imTresor(v: Ding, a: Ding, stelle: Double, gang: Double, handy: Float, versatz: Float, melde: (Float) -> Unit, ab: () -> Boolean): String {
        if (Orte.temp.usableSpace < v.dauer * 800 + v.groesse * 2 + 300_000_000) throw Grund("Dafür ist auf der Festplatte zu wenig Platz frei."); val wohin = Kammer.ordnerVon(listOf(v)); val w = Kammer.Fach(); val f = Kammer.Fach()
        try { melde(.05f); mischen(v, a, stelle, gang, 0, v.dauer, handy, versatz, w, ab); melde(.6f); w.angekommen(); Ff.lauf("-y", "-i", v.ein, "-i", w.lesen, "-map", "0:v:0", "-map", "1:a", "-map_metadata", "0", "-c:v", "copy", "-c:a", "aac", "-b:a", "256k", *(Kammer.MP4 + f.schreiben).toTypedArray(), ab = ab); f.angekommen(); if (Ff.bilder(f.lesen) < 1) throw Grund("Das Video ließ sich nicht speichern.")
            val name = v.name.substringBeforeLast('.') + "_Ton.mp4"; Kammer.ablegen(f, name, wohin, v.breite, v.hoehe, v.dauer, ab) { melde(.8f + it * .2f) }; return name } finally { w.weg(); f.weg() } }
    /** wie viele davon beim letzten Mal im Tresor gelandet sind */ @Volatile var imTresor = 0; private set
    /** Mehrere Videos vom selben Auftritt. Gespeichert wird nur, was sicher passt. */
    fun viele(l: List<Ding>, a: Ding, melde: (String, Float) -> Unit, ab: () -> Boolean): Pair<List<Ding>, Int> { val neu = ArrayList<Ding>(); imTresor = 0; l.forEachIndexed { i, v -> val sag = { t: Float -> melde("Video ${i + 1} von ${l.size}", (i + t) / l.size) }
        try { val f = finden(v, a, { s, x -> if (i == 0) melde(s, x) else sag(0f) }, ab).firstOrNull(); if (f?.sicher == true) if (v.geheim) { imTresor(v, a, f.stelle, f.gang, 0f, 0f, sag, ab); imTresor++ } else neu += sichern(v, a, f.stelle, f.gang, 0f, 0f, sag, ab) } catch (e: InterruptedException) { throw e } catch (e: Grund) { protokoll("Guter Ton ${if (v.geheim) "im Tresor" else v.name}: ${e.message}") } catch (e: Exception) { protokoll("Guter Ton ${if (v.geheim) "im Tresor" else v.name}", e) } }; return neu to l.size - neu.size - imTresor }
}
