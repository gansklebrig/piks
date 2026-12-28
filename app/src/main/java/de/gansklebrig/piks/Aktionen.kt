package de.gansklebrig.piks

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.CancellationSignal
import android.provider.MediaStore
import android.view.WindowManager
import java.io.File

/** Räumt die Kopien vom Teilen auch dann weg, wenn Piks nicht wieder geöffnet wird */
class TeilenWeg : android.app.job.JobService() {
    override fun onStartJob(p: android.app.job.JobParameters): Boolean { val c = applicationContext; Thread { runCatching { Aktionen.teilenAufraeumen(c) }; if (java.io.File(c.cacheDir, "teilen").listFiles().isNullOrEmpty()) jobFinished(p, false) else { jobFinished(p, false); planen(c) } }.start(); return true }
    override fun onStopJob(p: android.app.job.JobParameters) = true
    companion object { fun planen(c: Context) { runCatching { c.getSystemService(android.app.job.JobScheduler::class.java).schedule(android.app.job.JobInfo.Builder(8, android.content.ComponentName(c, TeilenWeg::class.java)).setMinimumLatency(20 * 60_000L).setOverrideDeadline(60 * 60_000L).build()) } } }
}

/** Alles, was man mit einem oder mehreren Bildern tun kann. */
object Aktionen {
    // ---------- Teilen ----------
    /** Zum Teilen entstehen kurz Kopien, aus dem Tresor sogar unverschlüsselte. Sie sollen nicht liegen bleiben, bis zufällig wieder geteilt wird. */
    fun teilenAufraeumen(c: Context, aelterAls: Long = 15 * 60_000L) { File(c.cacheDir, "teilen").listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > aelterAls) it.deleteRecursively() } }
    /** Reste abgebrochener Rechnungen: Zehn Minuten Rohton sind über 100 MB */
    private val seit = System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime())
    /** Was vor dem Start dieses Programms liegen blieb, braucht niemand mehr: So überdauert auch nach einem Abbruch nichts Offenes aus dem Tresor */
    fun resteWeg(c: Context) { c.cacheDir.listFiles()?.forEach { if (it.isFile && it.lastModified() < seit) it.delete() }; if (!Arbeit.laeuft) c.cacheDir.listFiles()?.forEach { if (it.isFile && System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L) it.delete() } }
    fun teilen(a: MainActivity, l: List<Medium>) {
        TeilenWeg.planen(a)
        if (l.isEmpty()) return
        val weg = Einst.an(a, "ort_weg", true)
        if (weg && (l.size > 3 || l.any { it.art == VIDEO })) Meldung.zeigen(a, "Wird vorbereitet …", ms = 1500)
        Lager.io.execute {
            val ordner = File(a.cacheDir, "teilen"); ordner.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3600_000L) it.deleteRecursively() }
            var entfernt = 0; val uris = ArrayList<Uri>(); val fehler = ArrayList<String>(); val lf = Rechnet.an("Wird zum Teilen vorbereitet")
            for ((i, m) in l.withIndex()) {
                val z = File(ordner, System.currentTimeMillis().toString(36) + i); if (l.size > 1) lf.stand(i.toFloat() / l.size)
                val f = if (weg) try { Exif.ohneOrt(a, m, z) } catch (e: Exception) { fehler += m.name; continue } else null
                uris += when { f != null -> { entfernt++; Teiler.uri(f) }
                    m.datei != null -> { z.mkdirs(); val k = File(z, m.name.replace('/', '_')); m.datei.copyTo(k, true); Teiler.uri(k) }
                    // Bei Musik zählt der Name: Über die Adresse von Android stünde beim Empfänger sonst nur eine Nummer
                    m.art == AUDIO && m.groesse < 300L shl 20 -> { z.mkdirs(); val k = File(z, m.name.replace('/', '_')); runCatching { a.contentResolver.openInputStream(m.uri)!!.use { i -> k.outputStream().use { i.copyTo(it) } }; Teiler.uri(k) }.getOrElse { m.uri } }
                    else -> m.uri }
            }
            lf.ende()
            haupt.post {
                if (fehler.isNotEmpty()) Meldung.zeigen(a, if (fehler.size == 1) "Bei „${fehler[0]}“ ließ sich der Ort nicht entfernen – nicht geteilt." else "${fehler.size} Dateien nicht geteilt: Ort ließ sich nicht entfernen.")
                if (uris.isEmpty()) return@post
                val typ = when { l.all { it.art == BILD } -> if (l.size == 1 && entfernt == 0) l[0].mime else "image/*"; l.all { it.art == VIDEO } -> "video/*"; l.all { it.art == AUDIO } -> "audio/*"; else -> "*/*" }
                val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                i.type = typ; i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                i.clipData = android.content.ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
                if (entfernt > 0) Meldung.zeigen(a, if (entfernt == 1) "Aufnahmeort entfernt" else "Aufnahmeort bei $entfernt Dateien entfernt")
                if (a.isDestroyed) return@post; runCatching { a.startActivity(Intent.createChooser(i, null)) }.onFailure { android.util.Log.w("piks", "Teilen", it); Meldung.zeigen(a, "Das sind zu viele Dateien auf einmal. Nimm weniger, oder gib ein Album als Paket weiter.", ms = 5000) }
            }
        }
    }

    // ---------- Papierkorb ----------
    /** Alles aus einer Liste weitergeben: einzeln oder als ein Paket. Der Aufnahmeort wird wie beim Teilen entfernt – geht das nicht, bleibt die Datei draußen. */
    fun weitergeben(a: MainActivity, name: String, l: List<Medium>) {
        if (l.isEmpty()) return; val weg = Einst.an(a, "ort_weg", true)
        Blatt(a).titel("„$name“ weitergeben", "${zahl(l.size)} Dateien, zusammen ${bytes(l.sumOf { it.groesse })}." + if (weg) " Der Aufnahmeort wird entfernt." else "")
            .zeile(R.drawable.ic_teilen, "Als einzelne Bilder", "Für WhatsApp, Signal und Co.") { teilen(a, l) }
            .zeile(R.drawable.ic_ordner, "Als ein Paket", "Eine ZIP-Datei in voller Qualität") { paket(a, name, l, 0) }
            .zeile(R.drawable.ic_ordner, "Als kleines Paket", "Fotos verkleinert, lässt sich viel schneller verschicken") { paket(a, name, l, 2048) }.zeigen()
    }
    private fun paket(a: MainActivity, name: String, l: List<Medium>, kante: Int) {
        var ab = false; val weg = Einst.an(a, "ort_weg", true); fun stand(i: Int) = haupt.post { if (!a.isDestroyed && !ab) Meldung.zeigen(a, "Paket wird gepackt: ${zahl(i)} von ${zahl(l.size)}", "Stopp", 600000) { ab = true } }
        stand(0)
        Thread {
            val ordner = File(a.cacheDir, "teilen"); ordner.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3600_000L) it.deleteRecursively() }
            val z = File(ordner, System.currentTimeMillis().toString(36) + "p"); z.mkdirs(); val tmp = File(z, "tmp"); val zip = File(z, name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().ifEmpty { "Bilder" } + ".zip"); var fehler = 0; val namen = HashSet<String>()
            fun frei(n0: String): String { var n = n0.replace('/', '_'); var k = 1; while (!namen.add(n.lowercase())) n = n0.substringBeforeLast('.') + "_" + (++k) + "." + n0.substringAfterLast('.', "jpg"); return n }
            val e = runCatching { java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(zip), 1 shl 16)).use { o ->
                o.setLevel(java.util.zip.Deflater.NO_COMPRESSION)
                for ((i, m) in l.withIndex()) {
                    if (ab) break; if (i % 3 == 0) stand(i)
                    try {
                        if (kante > 0 && m.art == BILD && !m.gif) {
                            val b = android.graphics.ImageDecoder.decodeBitmap(if (m.datei != null) android.graphics.ImageDecoder.createSource(m.datei) else android.graphics.ImageDecoder.createSource(a.contentResolver, m.uri)) { d, inf, _ -> d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE; val f = kante.toFloat() / maxOf(inf.size.width, inf.size.height); if (f < 1) d.setTargetSize(maxOf(1, (inf.size.width * f).toInt()), maxOf(1, (inf.size.height * f).toInt())) }
                            val roh = java.io.ByteArrayOutputStream(); b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, roh); b.recycle()
                            o.putNextEntry(java.util.zip.ZipEntry(frei(m.name.substringBeforeLast('.') + ".jpg")).apply { time = m.datum }); roh.writeTo(o); o.closeEntry()
                        } else {
                            val f = if (weg) Exif.ohneOrt(a, m, tmp) else null   // wirft, wenn sich der Ort nicht entfernen lässt: dann bleibt die Datei draußen
                            o.putNextEntry(java.util.zip.ZipEntry(frei(f?.name ?: m.name)).apply { time = m.datum })
                            try { (f?.inputStream() ?: m.datei?.inputStream() ?: a.contentResolver.openInputStream(m.uri)!!).use { it.copyTo(o, 1 shl 16) } } finally { o.closeEntry(); f?.delete() }
                        }
                    } catch (x: Exception) { fehler++; android.util.Log.w("piks", "Paket: ${m.name}", x) }
                } } }
            tmp.deleteRecursively()
            haupt.post {
                if (a.isDestroyed) return@post
                if (ab || e.isFailure || fehler >= l.size) { zip.delete(); Meldung.zeigen(a, if (ab) "Abgebrochen" else "Das Paket ließ sich nicht packen."); return@post }
                Meldung.zeigen(a, "Paket fertig, ${bytes(zip.length())}" + if (fehler > 0) ". $fehler Dateien fehlen darin, bei ihnen ließ sich der Ort nicht entfernen." else "", ms = if (fehler > 0) 8000 else 3000)
                val u = Teiler.uri(zip); val i = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); i.clipData = android.content.ClipData.newRawUri("", u)
                runCatching { a.startActivity(Intent.createChooser(i, null)) }
            }
        }.start()
    }
    private fun inTeilen(a: MainActivity, uris: List<Uri>, bitte: (List<Uri>) -> PendingIntent, fertig: (Boolean) -> Unit) {
        val t = uris.chunked(800)
        fun k(i: Int) { if (i >= t.size) fertig(true) else a.bestaetigen({ bitte(t[i]) }) { ok -> if (ok) k(i + 1) else fertig(false) } }
        k(0)
    }
    fun schreibRecht(a: MainActivity, l: List<Medium>, fertig: (Boolean) -> Unit) = inTeilen(a, l.map { it.uri }, { MediaStore.createWriteRequest(a.contentResolver, it) }, fertig)
    fun loeschen(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) {
        if (l.isEmpty()) return
        val cr = a.contentResolver
        // zu einer bearbeiteten Kopie gehört das versteckte Original – beide gehen zusammen
        val alle = l + l.mapNotNull { m -> Lager.original[m.id]?.let { Lager.nachId[it] } }
        val uris = alle.map { it.uri }
        inTeilen(a, uris, { MediaStore.createTrashRequest(cr, it, true) }) { ok ->
            if (!ok) return@inTeilen
            danach(); Lager.laden()
            Meldung.zeigen(a, if (l.size == 1) "Im Papierkorb" else "${zahl(l.size)} im Papierkorb", "Rückgängig", 6000) { zurueckholen(a, uris) }
        }
    }
    fun zurueckholen(a: MainActivity, uris: List<Uri>, danach: () -> Unit = {}) = inTeilen(a, uris, { MediaStore.createTrashRequest(a.contentResolver, it, false) }) { if (it) { danach(); Lager.laden(); Meldung.zeigen(a, "Wiederhergestellt") } }
    fun endgueltig(a: MainActivity, l: List<Medium>, danach: () -> Unit) =
        Blatt.frage(a, if (l.size == 1) "Endgültig löschen?" else "${zahl(l.size)} Dateien endgültig löschen?", "Das lässt sich nicht rückgängig machen.", "Löschen") {
            inTeilen(a, l.map { it.uri }, { MediaStore.createDeleteRequest(a.contentResolver, it) }) { if (it) { danach(); Lager.laden() } }
        }

    // ---------- Ordnen ----------
    fun insAlbum(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) {
        val b = Blatt(a).titel("Zum Album hinzufügen")
        val ids = l.map { it.id }
        b.zeile(R.drawable.ic_plus, "Neues Album", farbe = Stil.GOLD) { Blatt.eingabe(a, "Neues Album", "", "Name des Albums", "Anlegen") { n -> Lager.albumNeu(n, null, ids); danach(); Meldung.zeigen(a, "Album „$n“ angelegt") } }
        Lager.alben.filter { it.regel == null }.forEach { al -> b.zeile(R.drawable.ic_album, al.name, rechts = zahl(Lager.albumInhalt[al.id]?.size ?: 0)) { Lager.insAlbum(al.id, ids); danach(); Meldung.zeigen(a, "In „${al.name}“ gelegt") } }
        b.zeigen()
    }

    fun verschieben(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) {
        val b = Blatt(a).titel("In welchen Ordner?", "Die Dateien ziehen wirklich um. In ein Album legst du sie, ohne sie zu verschieben.")
        b.zeile(R.drawable.ic_plus, "Neuer Ordner", farbe = Stil.GOLD) { Blatt.eingabe(a, "Neuer Ordner", "", "Name des Ordners", "Anlegen") { n -> los(a, l, (if (l.all { it.art == VIDEO }) "Movies/" else "Pictures/") + n.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim(), danach) } }
        val da = LinkedHashMap<String, Int>(); Lager.alle.forEach { da[it.pfad] = (da[it.pfad] ?: 0) + 1 }
        da.entries.filter { it.key.substringBefore('/') in setOf("DCIM", "Pictures", "Movies") && (it.key != "Movies" || l.all { m -> m.art == VIDEO }) }.sortedByDescending { it.value }.take(60).forEach { (p, n) ->
            if (l.any { it.pfad != p }) b.zeile(R.drawable.ic_ordner, Ordner.schoen(p.substringAfterLast('/')), if (p.count { it == '/' } > 1) p.substringBeforeLast('/') else "", zahl(n)) { los(a, l, p, danach) }
        }
        b.zeigen()
    }
    /** Den echten Ordner [pf] umbenennen: seine Dateien ziehen in den neuen um */
    /** Ein ganzes Album, ein Ordner oder ein Suchergebnis als Film */
    fun filmAus(a: MainActivity, name: String, alle: List<Medium>) { val l = alle.filter { it.art != AUDIO && it.online == null }; if (l.isEmpty()) { Meldung.zeigen(a, "Hier ist nichts, woraus ein Film werden kann."); return }
        val v = l.count { it.art == VIDEO }; val f = l.size - v; val b = Blatt(a).titel("Film aus „$name“", listOf(if (v == 1) "1 Video" else if (v > 0) "${zahl(v)} Videos" else "", if (f == 1) "1 Bild" else if (f > 0) "${zahl(f)} Bilder" else "").filter { it.isNotEmpty() }.joinToString(" und "))
        b.zeile(R.drawable.ic_auto, "Autoschnitt", if (l.size > FilmSeite.VIELE) "Piks schneidet die besten Stellen auf ein Lied oder mehrere. Bei so vielen Aufnahmen dauert das Ansehen beim ersten Mal eine Weile." else "Piks schneidet die besten Stellen auf ein Lied oder mehrere") { a.schichtAuf(FilmSeite(a, l, auto = true)) }
        b.zeile(R.drawable.ic_film, "Selbst schneiden", "Alle hintereinander, nach Datum") { a.schichtAuf(FilmSeite(a, l)) }
        if (l.size >= 2 && v > 0) b.zeile(R.drawable.ic_raster, "Videocollage", "Geteiltes Bild oder kleines Fenster") { a.schichtAuf(FeldSeite(a, l)) }; b.zeigen() }
    fun ordnerName(a: MainActivity, pf: String, neu: String) { val n = neu.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().trim('.'); if (n.isEmpty()) return; val ziel = pf.substringBeforeLast('/') + "/" + n; if (ziel == pf) return
        val l = Lager.alle.filter { it.pfad == pf }; val los = { los(a, l, ziel) { Titelbild.umziehen("ordner:$pf", "ordner:$ziel"); Sicht.umziehen(a, pf, ziel) } }
        if (Lager.alle.any { it.pfad.equals(ziel, true) }) Blatt.frage(a, "„$n“ gibt es schon", "Sollen die Bilder dort hineinziehen?", "Zusammenlegen", los) else los() }
    private fun los(a: MainActivity, l: List<Medium>, ziel: String, danach: () -> Unit) {
        val alle = (l + l.mapNotNull { m -> Lager.original[m.id]?.let { Lager.nachId[it] } }).filter { it.pfad != ziel }
        inTeilen(a, alle.map { it.uri }, { MediaStore.createWriteRequest(a.contentResolver, it) }) { ok ->
            if (!ok) return@inTeilen
            if (alle.size > 20) Meldung.zeigen(a, "Wird verschoben …", ms = 60000)
            Lager.io.execute {
                var gut = 0; val fehler = ArrayList<String>()
                for (m in alle) {
                    val r = runCatching { if (a.contentResolver.update(m.uri, ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, ziel) }, null, null) != 1) throw IllegalStateException("nicht möglich") }
                        .recoverCatching { umkopieren(a, m, ziel) }
                    if (r.isSuccess) gut++ else fehler += m.name
                }
                Lager.laden(); haupt.post { danach(); Meldung.zeigen(a, if (fehler.isEmpty()) "Verschoben nach „${Ordner.schoen(ziel.substringAfterLast('/'))}“" else "$gut verschoben, ${fehler.size} ging nicht (${fehler[0]})") }
            }
        }
    }
    /** Aus Ordnern anderer Apps (WhatsApp) geht es nur über eine geprüfte Kopie. */
    private fun umkopieren(a: Context, m: Medium, ziel: String) {
        val cr = a.contentResolver; val basis = if (m.art == VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val neu = cr.insert(basis, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, m.name); put(MediaStore.MediaColumns.MIME_TYPE, m.mime); put(MediaStore.MediaColumns.RELATIVE_PATH, ziel); put(MediaStore.MediaColumns.DATE_TAKEN, m.datum); put(MediaStore.MediaColumns.IS_PENDING, 1) }) ?: throw IllegalStateException("kein Ziel")
        try {
            val quelle = runCatching { Exif.original(a, m).also { cr.openInputStream(it)!!.close() } }.getOrDefault(m.uri)
            val n = cr.openInputStream(quelle)!!.use { i -> cr.openOutputStream(neu)!!.use { i.copyTo(it) } }
            if (n != m.groesse) throw IllegalStateException("Kopie unvollständig")
            cr.update(neu, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { cr.delete(neu, null, null); throw e }
        val id = ContentUris.parseId(neu); Lager.datumMerken(id, m.datum)
        Lager.tat { Lager.db.execSQL("INSERT OR IGNORE INTO albumbild SELECT album, ? FROM albumbild WHERE medium=?", arrayOf<Any>(id, m.id)) }
        if (m.id in Lager.fav) Lager.favorit(listOf(id), true)
        if (cr.delete(m.uri, null, null) != 1) { cr.delete(neu, null, null); throw IllegalStateException("Original blieb stehen") }   // sonst gäbe es das Bild zweimal
        // Die Datei hat eine neue Nummer: Bearbeitung, Momente und Titelbilder ziehen mit
        Lager.tat { for (s in listOf("kopie", "orig")) Lager.db.execSQL("UPDATE OR IGNORE bearb SET $s=? WHERE $s=?", arrayOf<Any>(id, m.id)) }; Spuren.eins(m.id, id)
    }

    fun umbenennen(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) {
        val eins = l.size == 1
        Blatt.eingabe(a, if (eins) "Umbenennen" else "${l.size} Dateien umbenennen", if (eins) l[0].name.substringBeforeLast('.') else "", if (eins) "Name" else "Name, z. B. Urlaub (wird durchnummeriert)", "Umbenennen") { t ->
            val n = t.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim(); if (n.isEmpty()) return@eingabe
            inTeilen(a, l.map { it.uri }, { MediaStore.createWriteRequest(a.contentResolver, it) }) { ok ->
                if (ok) Lager.io.execute {
                    var f = 0; val st = maxOf(2, l.size.toString().length)
                    l.sortedBy { it.datum }.forEachIndexed { i, m -> val e = m.name.substringAfterLast('.', ""); val neu = (if (eins) n else n + " " + (i + 1).toString().padStart(st, '0')) + if (e.isEmpty()) "" else ".$e"
                        if (runCatching { a.contentResolver.update(m.uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, neu) }, null, null) }.getOrDefault(0) != 1) f++ }
                    Lager.laden(); haupt.post { danach(); Meldung.zeigen(a, if (f == 0) "Umbenannt" else "$f Dateien ließen sich nicht umbenennen (Name schon vergeben?)") }
                }
            }
        }
    }

    // ---------- Bearbeitung zurücknehmen, andere Apps ----------
    fun zumOriginal(a: MainActivity, m: Medium) = Blatt.frage(a, "Zurück zum Original?", "Deine Bearbeitung kommt in den Papierkorb, das Original erscheint wieder.", "Zurücksetzen") {
        a.bestaetigen({ MediaStore.createTrashRequest(a.contentResolver, listOf(m.uri), true) }) { if (it) { Lager.bearbeitungVergessen(m.id); Meldung.zeigen(a, "Original wiederhergestellt") } }
    }
    private const val FORMAT = "de.goldformat.app"
    fun formatDa(c: Context) = runCatching { c.packageManager.getPackageInfo(FORMAT, 0) }.isSuccess
    fun inFormat(a: MainActivity, m: Medium) { runCatching { a.startActivity(Intent(Intent.ACTION_SEND).setPackage(FORMAT).setType("image/*").putExtra(Intent.EXTRA_STREAM, m.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { Meldung.zeigen(a, "Format ließ sich nicht öffnen.") } }
    fun hintergrund(a: MainActivity, m: Medium) { runCatching { a.startActivity(Intent.createChooser(Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(m.uri, m.mime).putExtra("mimeType", m.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Verwenden als")) } }
}

/** Reicht vorbereitete Kopien (cache/teilen) an andere Apps weiter – nur lesen, nur mit Erlaubnis im Einzelfall. */
class Teiler : android.content.ContentProvider() {
    companion object { fun uri(f: File): Uri = Uri.Builder().scheme("content").authority("de.gansklebrig.piks.teilen").appendPath(f.parentFile!!.name).appendPath(f.name).build() }
    private fun datei(u: Uri): File {
        val s = u.pathSegments; val w = File(context!!.cacheDir, "teilen").canonicalFile
        val f = File(File(w, s.getOrNull(0) ?: "?"), s.getOrNull(1) ?: "?").canonicalFile
        if (s.size != 2 || !f.path.startsWith(w.path + "/") || !f.isFile) throw java.io.FileNotFoundException()
        return f
    }
    override fun onCreate() = true
    override fun openFile(u: Uri, mode: String): android.os.ParcelFileDescriptor = if (mode != "r") throw SecurityException() else android.os.ParcelFileDescriptor.open(datei(u), android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    override fun getType(u: Uri): String = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(u.lastPathSegment?.substringAfterLast('.')?.lowercase()) ?: "application/octet-stream"
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): android.database.Cursor {
        val f = datei(u); val sp = p ?: arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE)
        return android.database.MatrixCursor(sp).apply { addRow(sp.map { when (it) { android.provider.OpenableColumns.DISPLAY_NAME -> f.name; android.provider.OpenableColumns.SIZE -> f.length(); else -> null } }) }
    }
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
