package de.gansklebrig.piks

import android.content.Context
import android.media.ExifInterface
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer

object Exif {
    class Daten(val kamera: String, val werte: String)

    /** Mit Aufnahmeort, wenn erlaubt */
    fun original(c: Context, m: Medium): Uri = if (m.datei == null && !m.geheim && c.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED)
        MediaStore.setRequireOriginal(m.uri) else m.uri

    private fun auf(c: Context, m: Medium): ExifInterface? = runCatching { c.contentResolver.openInputStream(original(c, m)) }.recoverCatching { c.contentResolver.openInputStream(m.uri) }.getOrNull()?.use { ExifInterface(it) }

    fun lesen(c: Context, m: Medium): Daten? {
        if (m.art != BILD) return null
        val e = auf(c, m) ?: return null
        val marke = e.getAttribute(ExifInterface.TAG_MAKE)?.trim() ?: ""; val modell = e.getAttribute(ExifInterface.TAG_MODEL)?.trim() ?: ""
        val w = ArrayList<String>()
        e.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { w += "f/" + String.format(java.util.Locale.GERMAN, "%.1f", it) }
        e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let { w += if (it >= 1) "${it.toInt()} s" else "1/${Math.round(1 / it)} s" }
        e.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0).takeIf { it > 0 }?.let { w += "ISO $it" }
        e.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { w += String.format(java.util.Locale.GERMAN, "%.1f mm", it) }
        return Daten(if (modell.startsWith(marke, true)) modell else "$marke $modell".trim(), w.joinToString(", "))
    }

    /** Aufnahmezeit aus dem Bild selbst; ohne Zeitzone gilt die des Handys */
    fun datum(c: Context, m: Medium): Long? {
        val e = c.contentResolver.openInputStream(m.uri)?.use { ExifInterface(it) } ?: return null
        val t = e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: e.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED) ?: return null
        val z = e.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
        val f = java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US); if (z != null && Regex("[+-]\\d\\d:\\d\\d").matches(z)) f.timeZone = java.util.TimeZone.getTimeZone("GMT$z")
        return runCatching { f.parse(t.trim())!!.time }.getOrNull()?.takeIf { it in 631152000000L..System.currentTimeMillis() + 86400000L }
    }

    /** Breite, Länge – oder null */
    fun ort(c: Context, m: Medium): Pair<Double, Double>? {
        if (m.art == VIDEO) {
            val r = MediaMetadataRetriever()
            return try {
                if (m.datei != null) r.setDataSource(m.datei.path) else c.contentResolver.openFileDescriptor(runCatching { original(c, m) }.getOrDefault(m.uri), "r")!!.use { r.setDataSource(it.fileDescriptor) }
                val t = Regex("([+-][0-9.]+)([+-][0-9.]+)").find(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION) ?: "") ?: return null
                (t.groupValues[1].toDouble() to t.groupValues[2].toDouble()).takeIf { it.first != 0.0 || it.second != 0.0 }
            } catch (_: Exception) { null } finally { r.release() }
        }
        val e = auf(c, m) ?: return null; val p = FloatArray(2)
        @Suppress("DEPRECATION") return if (e.getLatLong(p) && (p[0] != 0f || p[1] != 0f) && !p[0].isNaN() && !p[1].isNaN()) p[0].toDouble() to p[1].toDouble() else null
    }

    /** Wie [ort], aber ein Lesefehler heißt nie „kein Ort“: Dann fliegt eine Ausnahme und es wird nicht geteilt. Ohne das Ortsrecht sieht Piks den Ort nicht, der Empfänger vielleicht schon. */
    private fun ortMoeglich(c: Context, m: Medium): Boolean {
        if (m.datei == null && m.mime != "image/gif" && c.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return true
        if (m.art == VIDEO) { val r = MediaMetadataRetriever(); try { if (m.datei != null) r.setDataSource(m.datei.path) else c.contentResolver.openFileDescriptor(original(c, m), "r")!!.use { r.setDataSource(it.fileDescriptor) }
            return !r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION).isNullOrBlank() } finally { r.release() } }
        if (auf(c, m) == null) throw IllegalStateException("nicht lesbar"); return ort(c, m) != null
    }

    private val GPS = ExifInterface::class.java.fields.filter { it.name.startsWith("TAG_GPS") }.mapNotNull { runCatching { it.get(null) as? String }.getOrNull() }
    private val UEBERNEHMEN = listOf(ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT) + GPS

    /** Angaben des Originals auf die bearbeitete Kopie übertragen, damit sie am selben Tag einsortiert bleibt. */
    fun uebertragen(c: Context, m: Medium, ziel: File) {
        val z = ExifInterface(ziel.path)
        auf(c, m)?.let { q -> UEBERNEHMEN.forEach { t -> q.getAttribute(t)?.let { v -> z.setAttribute(t, v) } } }
        if (z.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) == null) {
            val s = java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US).format(m.datum)
            z.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, s); z.setAttribute(ExifInterface.TAG_DATETIME, s)
        }
        z.setAttribute(ExifInterface.TAG_ORIENTATION, "1"); z.saveAttributes()
    }

    /** Kopie ohne Aufnahmeort – oder null, wenn das Bild gar keinen enthält. */
    fun ohneOrt(c: Context, m: Medium, ordner: File): File? {
        if (m.art == AUDIO || !ortMoeglich(c, m)) return null
        ordner.mkdirs(); val f = File(ordner, m.name.replace('/', '_'))
        if (m.art == VIDEO) { umpacken(c, m, f, 0, Long.MAX_VALUE, null); return f }
        if (m.mime == "image/jpeg") {
            c.contentResolver.openInputStream(m.uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
            val e = ExifInterface(f.path); GPS.forEach { e.setAttribute(it, null) }; e.saveAttributes()
            @Suppress("DEPRECATION") if (!ExifInterface(f.path).getLatLong(FloatArray(2))) return f
        }
        // HEIC und anderes: als JPEG neu schreiben, dann ist der Ort sicher weg
        val g = File(ordner, m.name.substringBeforeLast('.') + ".jpg")
        val b = android.graphics.ImageDecoder.decodeBitmap(if (m.datei != null) android.graphics.ImageDecoder.createSource(m.datei) else android.graphics.ImageDecoder.createSource(c.contentResolver, m.uri)) { d, _, _ -> d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE }
        g.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }; if (f != g) f.delete()
        return g
    }

    /** Schlüsselbild vor [vonUs]: dort beginnt ein Ausschnitt, der nicht neu berechnet wird */
    fun schnittstelle(c: Context, m: Medium, vonUs: Long): Long { val x = MediaExtractor(); try { c.contentResolver.openFileDescriptor(m.uri, "r")!!.use { fd -> x.setDataSource(fd.fileDescriptor); val s = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: throw IllegalStateException("Kein Bild im Video"); x.selectTrack(s); x.seekTo(vonUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); return maxOf(0, x.sampleTime) } } finally { x.release() } }
    /** Video ohne Neuberechnung in eine neue Datei packen: Ausschnitt von/bis (µs), auf Wunsch gedreht oder mit anderem [ton] (beginnt am echten Anfang). Liefert den echten Anfang. */
    fun umpacken(c: Context, m: Medium, ziel: File, vonUs: Long, bisUs: Long, drehung: Int?, ton: FilmTon.Spur? = null, fortschritt: (Float) -> Unit = {}): Long {
        val r = MediaMetadataRetriever(); val dreh: Int; val lang: Long
        val pfd: ParcelFileDescriptor = if (m.datei != null) ParcelFileDescriptor.open(m.datei, ParcelFileDescriptor.MODE_READ_ONLY) else c.contentResolver.openFileDescriptor(m.uri, "r")!!
        pfd.use { fd ->
            try { r.setDataSource(fd.fileDescriptor); dreh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                lang = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) * 1000 } finally { r.release() }
            val x = MediaExtractor(); var offen: MediaMuxer? = null; try { x.setDataSource(fd.fileDescriptor)
            val mux = MediaMuxer(ziel.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); offen = mux; mux.setOrientationHint(((drehung ?: 0) + dreh) % 360)
            val spur = HashMap<Int, Int>(); var puffer = 1 shl 20; var bildspur = -1
            for (i in 0 until x.trackCount) { val f = x.getTrackFormat(i); val mi = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mi.startsWith("video/") && (ton != null || !mi.startsWith("audio/"))) continue
                if (runCatching { spur[i] = mux.addTrack(f) }.isFailure) continue
                x.selectTrack(i); if (mi.startsWith("video/") && bildspur < 0) bildspur = i
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) puffer = maxOf(puffer, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)) }
            if (bildspur < 0) throw IllegalStateException("Kein Bild im Video"); val ts = if (ton != null) mux.addTrack(ton.format) else -1; var tn = 0; val ti = android.media.MediaCodec.BufferInfo()
            fun tonBis(z: Long) { val l = ton?.stuecke ?: return; while (tn < l.size && l[tn].zeit <= z) { val s = l[tn++]; ti.set(0, s.daten.size, s.zeit, android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME); mux.writeSampleData(ts, ByteBuffer.wrap(s.daten), ti) } }
            var anfang = 0L; val ende = minOf(bisUs, if (lang > 0) lang + 1_000_000 else Long.MAX_VALUE)
            x.seekTo(vonUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            // echter Anfang = Schlüsselbild vor der gewünschten Stelle
            while (x.sampleTrackIndex >= 0 && x.sampleTrackIndex != bildspur) if (!x.advance()) break
            if (x.sampleTime > 0) anfang = x.sampleTime
            x.seekTo(vonUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buf = ByteBuffer.allocate(puffer); val info = android.media.MediaCodec.BufferInfo(); mux.start(); var letzte = 0f; var n = 0
            while (true) {
                val t = x.sampleTrackIndex; if (t < 0) break
                val z = x.sampleTime
                if (z > ende && t == bildspur) { x.unselectTrack(t); if (t == bildspur) break; continue }
                val s = spur[t]
                if (s != null && z >= anfang && z <= ende) {
                    info.size = x.readSampleData(buf, 0); info.offset = 0; info.presentationTimeUs = z - anfang
                    info.flags = if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    tonBis(z - anfang); mux.writeSampleData(s, buf, info); n++
                    val p = ((z - anfang).toFloat() / maxOf(1, minOf(ende, if (lang > 0) lang else ende) - anfang)).coerceIn(0f, 1f); if (p - letzte > .02f) { letzte = p; fortschritt(p) }
                }
                if (!x.advance()) break
            }
            if (n == 0) throw IllegalStateException("Der Ausschnitt ist leer")
            tonBis(Long.MAX_VALUE); mux.stop()
            return anfang } finally { x.release(); runCatching { offen?.release() } }
        }
    }
}
