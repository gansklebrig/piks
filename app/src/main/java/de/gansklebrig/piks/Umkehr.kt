package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Rückwärts und Bumerang. Aus dem Ausschnitt entsteht einmal ein kleiner Zwischenfilm, in dem jedes Bild für sich steht; dessen Bilder werden
 * in umgekehrter Reihenfolge neu verpackt. Danach ist es ein gewöhnliches Video ohne Ton: Vorschau, Tempo, Cuts und Film brauchen nichts Besonderes.
 */
object Umkehr {
    const val VOR = 0; const val RUECK = 1; const val BUMERANG = 2; const val LAENGSTE = 30_000L
    fun ordner(c: Context) = File(c.filesDir, "umkehr").apply { mkdirs() }
    fun medium(f: File, name: String, b: Int, h: Int, dauer: Long) = Medium(-(3L shl 41) - (f.name.hashCode().toLong() and 0xFFFFFFFFL), VIDEO, Uri.fromFile(f), name, "", f.lastModified(), b, h, f.length(), dauer, "video/mp4", f.lastModified(), f)
    /** Zwischenfilme, die in keinem angefangenen Film mehr stecken und älter als ein Tag sind */
    private fun aufraeumen(c: Context) { val plaene = Entwuerfe.alle().map { it.plan }; ordner(c).listFiles()?.forEach { f -> if (System.currentTimeMillis() - f.lastModified() > 86_400_000 && plaene.none { it.contains(f.name) }) f.delete() } }
    /** Hintergrund-Thread. [von]/[bis] in ms */
    fun machen(c: Context, m: Medium, von: Long, bis: Long, art: Int, lf: Rechnet.Lauf, ab: () -> Boolean): Medium {
        val f = File(ordner(c), "${m.id}_${m.geaendert}_${von}_${bis}_$art.mp4"); runCatching { aufraeumen(c) }; val s = minOf(1f, 1920f / maxOf(1, maxOf(m.breite, m.hoehe))); val b = maxOf(16, (m.breite * s / 2).toInt() * 2); val h = maxOf(16, (m.hoehe * s / 2).toInt() * 2)
        if (!f.exists()) { if (c.filesDir.usableSpace < 400_000_000) throw Arbeit.Grund("Dafür ist zu wenig Speicher frei."); val vor = File(ordner(c), "${f.name}.vor"); val teil = File(ordner(c), "${f.name}.teil"); val roh = File(ordner(c), "${f.name}.roh")
            try { val p = FilmPlan(); p.clips += Clip(m).also { it.von = von; it.bis = bis }; p.feldB = b; p.feldH = h; p.fuellen = true; p.weich = false; p.ueber = Wirkung.HART; p.einzeln = true; FilmBau.nurBild(c, p, vor, ab) { _, x -> lf.stand(maxOf(0f, x) * .92f) }; verpacken(vor, roh, teil, art); if (!teil.renameTo(f)) throw IllegalStateException("umbenennen") } finally { vor.delete(); teil.delete(); roh.delete() } }
        val d = MediaMetadataRetriever().let { r -> try { r.setDataSource(f.path); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() } finally { r.release() } } ?: throw IllegalStateException("Länge"); return medium(f, m.name, b, h, d)
    }
    private class Bild(val ort: Long, val n: Int, val zeit: Long)
    private fun verpacken(vor: File, roh: File, ziel: File, art: Int) { val x = MediaExtractor(); val l = ArrayList<Bild>(); val f: MediaFormat
        try { x.setDataSource(vor.path); f = x.getTrackFormat(0); x.selectTrack(0); val puffer = ByteBuffer.allocate(16 shl 20)
            RandomAccessFile(roh, "rw").use { r -> r.setLength(0); while (true) { puffer.clear(); val n = x.readSampleData(puffer, 0); if (n < 0) break; if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC == 0) throw Arbeit.Grund("Dieses Handy kann Videos nicht umdrehen."); l += Bild(r.filePointer, n, x.sampleTime); r.write(puffer.array(), 0, n); x.advance() } } } finally { x.release() }
        if (l.size < 2) throw IllegalStateException("zu wenige Bilder"); val ende = l.last().zeit; val folge = ArrayList<Pair<Bild, Long>>(); if (art == BUMERANG) { l.forEach { folge += it to it.zeit - l[0].zeit }; for (i in l.size - 2 downTo 0) folge += l[i] to 2 * ende - l[0].zeit - l[i].zeit } else for (i in l.indices.reversed()) folge += l[i] to ende - l[i].zeit
        val m = MediaMuxer(ziel.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); try { val t = m.addTrack(f); m.start(); val info = MediaCodec.BufferInfo(); RandomAccessFile(roh, "r").use { r -> var d = ByteArray(1 shl 20); for ((b, z) in folge) { if (d.size < b.n) d = ByteArray(b.n); r.seek(b.ort); r.readFully(d, 0, b.n); info.set(0, b.n, z, MediaCodec.BUFFER_FLAG_KEY_FRAME); m.writeSampleData(t, ByteBuffer.wrap(d, 0, b.n), info) } }; m.stop() } finally { m.release() }
    }
}

/** Mittlere Farben der Aufnahmen für [Angleich] */
object Farbmittel {
    private val da = java.util.concurrent.ConcurrentHashMap<String, FloatArray>()
    private fun mittel(b0: Bitmap): FloatArray { val b = if (b0.config == Bitmap.Config.HARDWARE) b0.copy(Bitmap.Config.ARGB_8888, false) else b0; val k = Bitmap.createScaledBitmap(b, 48, 48, true); val p = IntArray(48 * 48); k.getPixels(p, 0, 48, 0, 0, 48, 48); val s = FloatArray(3); var n = 0
        for (c in p) { val r = c shr 16 and 255; val g = c shr 8 and 255; val u = c and 255; if (maxOf(r, g, u) > 250 || maxOf(r, g, u) < 6) continue; s[0] += r / 255f; s[1] += g / 255f; s[2] += u / 255f; n++ }   // Ausgefressenes und reines Schwarz sagen nichts über die Farbe
        return if (n < 60) floatArrayOf(-1f, 0f, 0f) else FloatArray(3) { s[it] / n } }
    private fun von(c: Context, m: Medium): FloatArray = da.getOrPut("${m.id}/${m.geaendert}") { if (m.art != VIDEO) mittel(Vorschau.lesen(m, 160) ?: throw IllegalStateException("Bild")) else MediaMetadataRetriever().let { r -> try { r.setDataSource(c, m.uri); val l = listOf(.15, .5, .85).mapNotNull { r.getScaledFrameAtTime((m.dauer * 1000 * it).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 96, 96) }.map(::mittel).filter { it[0] >= 0 }; if (l.isEmpty()) floatArrayOf(-1f, 0f, 0f) else FloatArray(3) { i -> l.map { it[i] }.average().toFloat() } } finally { r.release() } } }
    /** Verstärkung je Aufnahme (Id der Aufnahme → Rot, Grün, Blau) */
    fun rechnen(c: Context, l: List<Medium>, lf: Rechnet.Lauf): Map<Long, FloatArray> { val w = l.mapIndexed { i, m -> lf.stand(i / l.size.toFloat()); m.id to runCatching { von(c, m) }.getOrDefault(floatArrayOf(-1f, 0f, 0f)) }.filter { it.second[0] >= 0 }; val r = Angleich.rechnen(w.map { it.second }); return w.indices.associate { w[it].first to r[it] } }
}

/** Zwei Lieder mit Überblendung zu einem zusammenfügen; gewechselt wird auf einer Eins beider Lieder, damit der Takt durchläuft */
object LiedFolge {
    private fun hoeren(c: Context, m: Medium, ab: () -> Boolean) = (Wellen.da(m) ?: Wellen.untersuchen(c, m, {}, ab).also { x -> haupt.post { Wellen.merken(m, x) } }).let { it to Lieder.takt(m, it) }
    /** [wechsel] = Stelle im ersten Lied, [ab2] = Einstieg ins zweite, [blende] = Länge der Überblendung, alles ms */
    fun machen(c: Context, a: Medium, b: Medium, wechsel: Long, ab2: Long, blende: Long, lf: Rechnet.Lauf, ab: () -> Boolean): Medium {
        val ta = if (Wellen.zuLang(a)) null else hoeren(c, a, ab).second; lf.stand(.15f); val tb = if (Wellen.zuLang(b)) null else hoeren(c, b, ab).second; lf.stand(.3f)
        val w = if (ta != null) ta.zeit(ta.naechsteEins(wechsel / 1000.0)).coerceAtLeast(0.0) else wechsel / 1000.0; val e = if (tb != null) tb.zeit(tb.naechsteEins(ab2 / 1000.0)).coerceAtLeast(0.0) else ab2 / 1000.0
        val r = FilmTon.RATE; val nw = Math.round(w * r); val halb = minOf(blende * r / 2000, nw, Math.round(e * r).coerceAtLeast((.02 * r).toLong())); val nb = b.dauer * r / 1000 - Math.round(e * r); if (nb < r * 2) throw Arbeit.Grund("Vom zweiten Lied ist ab dieser Stelle zu wenig übrig."); val n = nw + minOf(nb, 900L * r)
        val name = "folge:${a.id}:${b.id}:$nw:$ab2:$halb"; Lieder.da(name)?.takeIf { it.datei?.exists() == true }?.let { return it }   // dieselbe Verbindung gibt es schon; andere Entwürfe hängen daran
        val fa = File.createTempFile("folge_a", ".pcm", c.cacheDir); val fb = File.createTempFile("folge_b", ".pcm", c.cacheDir); val fm = File.createTempFile("folge_m", ".pcm", c.cacheDir); val teil = File.createTempFile("folge", ".m4a", c.cacheDir)
        try { FileOutputStream(fa).buffered(1 shl 16).use { FilmTon.lesen(c, a.uri, 0, nw + halb, it, true, abbruch = ab) }; lf.stand(.5f); val b0 = Math.round(e * r) - halb; FileOutputStream(fb).buffered(1 shl 16).use { if (b0 < 0) it.write(ByteArray((-b0 * 4).toInt()));   /* vor dem Liedanfang ist Stille, sonst läge alles danach um dieses Stück zu früh */ FilmTon.lesen(c, b.uri, maxOf(0, b0) * 1_000_000 / r, n - nw + halb, it, true, abbruch = ab) }; lf.stand(.7f)
            fa.inputStream().buffered(1 shl 16).use { ia -> fb.inputStream().buffered(1 shl 16).use { ib -> FileOutputStream(fm).buffered(1 shl 16).use { o -> val x = ByteArray(4); val y = ByteArray(4); fun s(d: ByteArray, i: Int): Float { return ((d[i].toInt() and 255) or (d[i + 1].toInt() shl 8)).toShort().toFloat() }; fun voll(i: java.io.InputStream, d: ByteArray) { if (i.read(d) < 4) d.fill(0) }
                for (q in 0 until n) { val inA = q < nw + halb; val inB = q >= nw - halb; if (inA) voll(ia, x); if (inB) voll(ib, y); if (inA && inB) { val p = (q - nw + halb).toDouble() / maxOf(1, 2 * halb) * Math.PI / 2; val ga = Math.cos(p).toFloat(); val gb = Math.sin(p).toFloat(); for (i in intArrayOf(0, 2)) { val v = (s(x, i) * ga + s(y, i) * gb).toInt().coerceIn(-32768, 32767); o.write(v); o.write(v shr 8) } } else o.write(if (inA) x else y) } } } }
            lf.stand(.8f); val sp = FilmTon.mischen(emptyList(), fm, n, 1f, false, true, ab); teil.delete(); val mx = MediaMuxer(teil.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); try { val t = mx.addTrack(sp.format); mx.start(); val info = MediaCodec.BufferInfo(); for (k in sp.stuecke) { info.set(0, k.daten.size, k.zeit, MediaCodec.BUFFER_FLAG_KEY_FRAME); mx.writeSampleData(t, ByteBuffer.wrap(k.daten), info) }; mx.stop() } finally { mx.release() }
            fun n(m: Medium): String { return m.name.substringBeforeLast('.') }; val neu = Lieder.ablegen(c, MukkeLied(name, "${n(a)} und ${n(b)}", "", "Zwei Lieder", 0, 0, "", 0, 0f), teil)
            if (ta != null && tb != null) { val l = ArrayList<Double>(); var i = 0; while (ta.zeit(i) < 0) i++; val erste = i; while (ta.zeit(i) < w - .1) l += ta.zeit(i++); val eins = Math.floorMod(ta.eins - erste, ta.proTakt); var j = tb.naechster(e); while (tb.zeit(j) - e + w < n / r.toDouble()) l += tb.zeit(j++) - e + w; if (l.size > 4) Lieder.taktMerken(neu, Takt(ta.bpm, l[0], l.toDoubleArray(), false, eins, ta.proTakt)) }
            return neu } finally { fa.delete(); fb.delete(); fm.delete(); teil.delete() }
    }
}
