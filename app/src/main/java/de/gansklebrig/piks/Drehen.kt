package de.gansklebrig.piks

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Falsch herum liegende Fotos und Videos richten, ohne sie neu zu rechnen: geändert wird nur der Drehvermerk in der Datei (siehe [Drehung]).
 * Die eine Ausnahme von „Original nie anfassen“: Bilddaten bleiben Byte für Byte gleich, und zurückdrehen stellt die Datei wieder her.
 */
object Drehen {
    fun fragen(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) {
        val g = l.filter { geht(it) }; if (g.isEmpty()) { Meldung.zeigen(a, "Das geht nur bei JPEG-Fotos und MP4-Videos. Andere drehst du beim Bearbeiten.", ms = 6000); return }
        val b = Blatt(a).titel(if (l.size == 1) "Drehen ohne Verlust" else "${zahl(g.size)} drehen ohne Verlust", "Bild und Ton werden nicht neu gerechnet, die Qualität bleibt genau gleich.")
        b.zeile(R.drawable.ic_drehen, "Nach rechts") { los(a, g, 90, danach) }.zeile(R.drawable.ic_undo, "Nach links") { los(a, g, 270, danach) }.zeile(R.drawable.ic_zuruecksetzen, "Auf den Kopf") { los(a, g, 180, danach) }.zeigen()
    }
    private fun geht(m: Medium) = m.datei == null && (m.mime == "image/jpeg" || (m.art == VIDEO && m.mime in setOf("video/mp4", "video/quicktime", "video/3gpp")))
    private fun ablage(c: Context) = File(c.filesDir, "drehen").apply { mkdirs() }

    private fun los(a: MainActivity, l: List<Medium>, grad: Int, danach: () -> Unit) {
        // Eine bearbeitete Fassung hängt am Original: Drehte man eins davon, passten Zuschnitt und Verpixeltes nicht mehr
        val haengt = l.filter { it.id in Lager.original.keys || it.id in Lager.original.values }.map { it.id }.toSet(); val g = l.filter { it.id !in haengt }
        if (g.isEmpty()) { Meldung.zeigen(a, "Dieses Bild ist bearbeitet. Öffne „Bearbeiten“ und dreh es dort.", ms = 6000); return }
        Aktionen.schreibRecht(a, g) { ok -> if (!ok) return@schreibRecht
            if (g.size > 5) Meldung.zeigen(a, "Wird gedreht …", ms = 60000)
            Lager.io.execute {
                var gut = 0; var schlecht = 0
                for (m in g) { val e = runCatching { Lager.datumMerken(m.id, m.datum); eins(a, m, grad) }; if (e.isSuccess) gut++ else { schlecht++; android.util.Log.w("piks", "Drehen ${m.name}", e.exceptionOrNull()) } }
                Thread.sleep(500); Lager.laden { danach(); Meldung.zeigen(a, (if (gut == 1) "Gedreht, ohne Verlust" else "${zahl(gut)} gedreht, ohne Verlust") + (if (schlecht > 0) ". $schlecht ließen sich so nicht drehen, nimm dort „Bearbeiten“" else "") + (if (haengt.isNotEmpty()) ". ${haengt.size} bearbeitete übersprungen" else ""), ms = 5000) }
            } }
    }
    private fun eins(c: Context, m: Medium, grad: Int) {
        val cr = c.contentResolver
        val f = cr.openFileDescriptor(Exif.original(c, m), "r")!!.use { p -> FileInputStream(p.fileDescriptor).channel.let { if (m.art == VIDEO) Drehung.mp4(it, grad) else Drehung.jpeg(it, grad) } } ?: throw IllegalStateException("kein Drehvermerk möglich")
        if (!f.einfuegen) { // wenige Bytes an Ort und Stelle
            cr.openFileDescriptor(m.uri, "rw")!!.use { p -> val k = FileOutputStream(p.fileDescriptor).channel; val b = java.nio.ByteBuffer.wrap(f.neu); while (b.hasRemaining()) k.write(b, f.stelle + b.position()); k.force(true) }; return }
        if (c.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) throw IllegalStateException("ohne Ortsrecht liefert Android vielleicht geschwärzte Angaben")
        // Foto ohne Vermerk (etwa aus WhatsApp): Vermerk einschieben. Vorher eine Sicherung, falls das Handy mittendrin ausgeht.
        val alt = cr.openInputStream(Exif.original(c, m))!!.use { it.readBytes() }; if (alt.size.toLong() != m.groesse) throw IllegalStateException("Datei hat sich geändert")
        val s = File(ablage(c), "${m.id}.jpg"); FileOutputStream(s).use { it.write(alt); it.fd.sync() }
        val neu = java.io.ByteArrayOutputStream(alt.size + 40).apply { write(alt, 0, f.stelle.toInt()); write(f.neu); write(alt, f.stelle.toInt(), alt.size - f.stelle.toInt()) }.toByteArray()
        fun schreib(b: ByteArray) = cr.openFileDescriptor(m.uri, "rwt")!!.use { p -> FileOutputStream(p.fileDescriptor).let { it.write(b); it.fd.sync() } }
        try { schreib(neu); if (!cr.openInputStream(Exif.original(c, m))!!.use { it.readBytes() }.contentEquals(neu)) throw IllegalStateException("Gegenprobe") ; s.delete() } catch (e: Exception) { if (runCatching { schreib(alt) }.isSuccess) s.delete(); throw e }
    }
    /** Beim Start: Ist das Handy mitten im Drehen ausgegangen, liegt hier noch die Sicherung – dann kommt sie als eigenes Foto zurück. */
    fun aufraeumen(c: Context) = Lager.io.execute {
        for (s in ablage(c).listFiles().orEmpty()) runCatching {
            val id = s.nameWithoutExtension.toLong(); val m = Lager.nachId[id]; val b = s.readBytes(); if (b.size < 4 || b[b.size - 1] != 0xD9.toByte()) { if (System.currentTimeMillis() - s.lastModified() > 60000) s.delete(); return@runCatching }
            val jetzt = m?.let { c.contentResolver.openInputStream(Exif.original(c, it))?.use { q -> q.readBytes() } }
            if (jetzt == null || (jetzt.size != b.size + 36 && !jetzt.contentEquals(b))) { val cr = c.contentResolver; val u = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, (m?.name?.substringBeforeLast('.') ?: "Foto") + "_gerettet.jpg"); put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg"); put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Piks") })!!; cr.openOutputStream(u)!!.use { it.write(b) } }
            s.delete()
        }.onFailure { android.util.Log.w("piks", "Dreh-Sicherung", it) }
    }
}
