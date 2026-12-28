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
    const val VOR = 0; const val RUECK = 1; const val BUMERANG = 2; const val LAENGSTE = 30_000L; /** So beginnt die Kennung eines Zwischenfilms aus dem Tresor; er liegt verschlüsselt im selben Ordner */ const val VORN = "g-"
    fun ordner(c: Context) = File(c.filesDir, "umkehr").apply { mkdirs() }
    fun medium(f: File, name: String, b: Int, h: Int, dauer: Long) = Medium(-(3L shl 41) - (f.name.hashCode().toLong() and 0xFFFFFFFFL), VIDEO, Uri.fromFile(f), name, "", f.lastModified(), b, h, f.length(), dauer, "video/mp4", f.lastModified(), f)
    fun geheim(kennung: String, name: String, b: Int, h: Int, dauer: Long): Medium { val f = File(ordner(Lager.ctx), kennung + Safe.ENDUNG); return Medium(-(3L shl 41) - (kennung.hashCode().toLong() and 0xFFFFFFFFL), VIDEO, Uri.parse("content://${Kammer.ADRESSE}/$kennung"), name, "Tresor", f.lastModified(), b, h, f.length(), dauer, "video/mp4", f.lastModified()) }
    /** aus einem Entwurf; null = den Zwischenfilm gibt es nicht mehr */
    fun wieder(c: Context, was: String, name: String, b: Int, h: Int, dauer: Long): Medium? = if (was.startsWith(VORN)) was.takeIf { File(ordner(c), was + Safe.ENDUNG).isFile }?.let { geheim(it, name, b, h, dauer) } else File(ordner(c), was).takeIf { it.isFile }?.let { medium(it, name, b, h, dauer) }
    /** Zwischenfilme, die in keinem angefangenen Film mehr stecken und älter als ein Tag sind */
    private fun aufraeumen(c: Context) { val k = Tresor.schluesselFuerEntwurf(); val plaene = Entwuerfe.alle().map { it.plan } + (if (k != null) Entwuerfe.liste(k).map { it.plan } else emptyList()); ordner(c).listFiles()?.forEach { f -> val geheim = f.name.startsWith(VORN)   // ob einer aus dem Tresor noch gebraucht wird, steht nur in verschlüsselten Entwürfen
        if (System.currentTimeMillis() - f.lastModified() > 86_400_000 && (!geheim || k != null) && plaene.none { it.contains(f.name.removeSuffix(Safe.ENDUNG)) }) f.delete() } }
    /** Hintergrund-Thread. [von]/[bis] in ms */
    fun machen(c: Context, m: Medium, von: Long, bis: Long, art: Int, lf: Rechnet.Lauf, ab: () -> Boolean): Medium {
        if (m.geheim) return Tresor.pfand().use { imTresor(c, m, von, bis, art, lf, ab, it) }
        val f = File(ordner(c), "${m.id}_${m.geaendert}_${von}_${bis}_$art.mp4"); runCatching { aufraeumen(c) }; val s = minOf(1f, 1920f / maxOf(1, maxOf(m.breite, m.hoehe))); val b = maxOf(16, (m.breite * s / 2).toInt() * 2); val h = maxOf(16, (m.hoehe * s / 2).toInt() * 2)
        if (!f.exists()) { if (c.filesDir.usableSpace < 400_000_000) throw Arbeit.Grund("Dafür ist zu wenig Speicher frei."); val vor = File(ordner(c), "${f.name}.vor"); val teil = File(ordner(c), "${f.name}.teil"); val roh = File(ordner(c), "${f.name}.roh")
            try { val p = FilmPlan(); p.clips += Clip(m).also { it.von = von; it.bis = bis }; p.feldB = b; p.feldH = h; p.fuellen = true; p.weich = false; p.ueber = Wirkung.HART; p.einzeln = true; FilmBau.nurBild(c, p, vor, ab) { _, x -> lf.stand(maxOf(0f, x) * .92f) }; verpacken(vor, roh, teil, art); if (!teil.renameTo(f)) throw IllegalStateException("umbenennen") } finally { vor.delete(); teil.delete(); roh.delete() } }
        val d = MediaMetadataRetriever().let { r -> try { r.setDataSource(f.path); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() } finally { r.release() } } ?: throw IllegalStateException("Länge"); return medium(f, m.name, b, h, d)
    }
    /** Dasselbe mit einer Aufnahme aus dem Tresor: gerechnet wird kurz im eigenen Zwischenspeicher, liegen bleibt nur die verschlüsselte Fassung */
    private fun imTresor(c: Context, m: Medium, von: Long, bis: Long, art: Int, lf: Rechnet.Lauf, ab: () -> Boolean, pf: Tresor.Pfand): Medium {
        val kennung = VORN + java.util.UUID.nameUUIDFromBytes("${m.uri.lastPathSegment}_${m.geaendert}_${von}_${bis}_$art".toByteArray()); runCatching { aufraeumen(c) }; val s = minOf(1f, 1920f / maxOf(1, maxOf(m.breite, m.hoehe))); val b = maxOf(16, (m.breite * s / 2).toInt() * 2); val h = maxOf(16, (m.hoehe * s / 2).toInt() * 2); val dauer = (bis - von) * if (art == BUMERANG) 2 else 1
        if (!File(ordner(c), kennung + Safe.ENDUNG).isFile) { if (c.filesDir.usableSpace < 400_000_000) throw Arbeit.Grund("Dafür ist zu wenig Speicher frei."); val l = listOf(".vor", ".roh", ".mp4").map { File.createTempFile("umkehr", it, c.cacheDir) }
            try { val p = FilmPlan(); p.clips += Clip(m).also { it.von = von; it.bis = bis }; p.feldB = b; p.feldH = h; p.fuellen = true; p.weich = false; p.ueber = Wirkung.HART; p.einzeln = true; FilmBau.nurBild(c, p, l[0], ab) { _, x -> lf.stand(maxOf(0f, x) * .9f) }; verpacken(l[0], l[1], l[2], art); Tresor.umkehrAblegen(pf, l[2], kennung) } finally { l.forEach { it.delete() } } }
        val d = MediaMetadataRetriever().let { r -> try { r.setDataSource(c, Uri.parse("content://${Kammer.ADRESSE}/$kennung")); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() } finally { r.release() } } ?: dauer; return geheim(kennung, m.name, b, h, d)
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
    /** Mehrere Lieder nacheinander, alle aus den Originalen in einem Durchgang ([LiedReihe] rechnet die Stellen) */
    fun reihe(c: Context, l: List<Medium>, lf: Rechnet.Lauf, ab: () -> Boolean): Medium {
        val name = "reihe:" + l.joinToString(",") { it.id.toString() }; Lieder.da(name)?.takeIf { it.datei?.exists() == true }?.let { return it }
        if (l.sumOf { it.dauer } > 25 * 60_000) throw Arbeit.Grund("Zusammen sind die Lieder zu lang. Bis 25 Minuten geht es.")
        val g = l.mapIndexed { i, m -> hoeren(c, m, ab).let { (h, t) -> lf.stand(.4f * (i + 1) / l.size); LiedReihe.Lied(m.dauer / 1000.0, h, t) } }; val p = LiedReihe.planen(g) ?: throw Arbeit.Grund("Eines der Lieder ist dafür zu kurz."); g.forEachIndexed { i, x -> android.util.Log.i("piks", "Lied $i: ${x.dauer} s, Takt ${x.takt?.bpm} ab ${x.takt?.zeit(0)}, Teil ${p.teile[i].von}") }
        val r = FilmTon.RATE; val h = Math.round(LiedReihe.HALB * r); val grenze = LongArray(l.size + 1); var z = 0.0; for (i in l.indices) { z += p.teile[i].lang; grenze[i + 1] = Math.round(z * r) }; val n = grenze[l.size]
        if (c.cacheDir.usableSpace < n * 10 + (50L shl 20)) throw Arbeit.Grund("Auf dem Handy ist nicht genug Platz.")
        val fm = File.createTempFile("folge_m", ".pcm", c.cacheDir); val teil = File.createTempFile("folge", ".m4a", c.cacheDir)
        /** ein Lied von kurz vor seinem Einsatz bis kurz nach seinem Ende */
        fun holen(i: Int): File { val f = File.createTempFile("folge_t", ".pcm", c.cacheDir); val von = Math.round(p.teile[i].von * r) - if (i == 0) 0 else h; val lang = grenze[i + 1] - grenze[i] + (if (i == 0) 0 else h) + if (i == l.size - 1) 0 else h
            try { FileOutputStream(f).buffered(1 shl 16).use { o -> if (von < 0) o.write(ByteArray((-von * 4).toInt())); FilmTon.lesen(c, l[i].uri, maxOf(0, von) * 1_000_000 / r, lang + minOf(0, von), o, true, abbruch = ab) } } catch (e: Throwable) { f.delete(); throw e }; return f }
        try { FileOutputStream(fm).buffered(1 shl 16).use { o -> var jetzt = holen(0); var ein = jetzt.inputStream().buffered(1 shl 16)
                try { val x = ByteArray(4); val y = ByteArray(4); val block = ByteArray(1 shl 15); fun lies(i: java.io.InputStream, d: ByteArray) { if (i.voll(d) < 4) d.fill(0) }; fun s(d: ByteArray, i: Int) = ((d[i].toInt() and 255) or (d[i + 1].toInt() shl 8)).toShort().toFloat()
                    for (i in l.indices) { var allein = grenze[i + 1] - grenze[i] - (if (i == 0) 0 else h) - if (i == l.size - 1) 0 else h
                        while (allein > 0) { if (ab()) throw InterruptedException("abgebrochen"); val k = (minOf(allein, (block.size / 4).toLong()) * 4).toInt(); val m = ein.voll(block, k); if (m < k) block.fill(0, m, k); o.write(block, 0, k); allein -= k / 4 }
                        if (i < l.size - 1) { val naechste = holen(i + 1); val e2 = naechste.inputStream().buffered(1 shl 16)
                            for (q in 0 until 2 * h) { lies(ein, x); lies(e2, y); val w = q.toDouble() / (2 * h) * Math.PI / 2; val ga = Math.cos(w).toFloat(); val gb = Math.sin(w).toFloat(); for (j in intArrayOf(0, 2)) { val v = (s(x, j) * ga + s(y, j) * gb).toInt().coerceIn(-32768, 32767); o.write(v); o.write(v shr 8) } }
                            ein.close(); jetzt.delete(); jetzt = naechste; ein = e2 }; lf.stand(.4f + .4f * (i + 1) / l.size) }
                } finally { ein.close(); jetzt.delete() } }
            val sp = FilmTon.mischen(emptyList(), fm, n, 1f, false, true, ab); teil.delete(); val mx = MediaMuxer(teil.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); try { val t = mx.addTrack(sp.format); mx.start(); val info = MediaCodec.BufferInfo(); for (k in sp.stuecke) { info.set(0, k.daten.size, k.zeit, MediaCodec.BUFFER_FLAG_KEY_FRAME); mx.writeSampleData(t, ByteBuffer.wrap(k.daten), info) }; mx.stop() } finally { mx.release() }
            val neu = Lieder.ablegen(c, MukkeLied(name, l.joinToString(" + ") { it.name.substringBeforeLast('.') }.take(120), "", "Mehrere Lieder", 0, 0, "", 0, 0f), teil); p.takt?.let { Lieder.taktMerken(neu, it) }; android.util.Log.i("piks", "Liedreihe: " + p.teile.joinToString { "${it.von} bis ${it.bis}" }); return neu
        } finally { fm.delete(); teil.delete() }
    }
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
