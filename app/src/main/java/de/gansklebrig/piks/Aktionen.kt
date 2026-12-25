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

/** Alles, was man mit einem oder mehreren Bildern tun kann. */
object Aktionen {
    // ---------- Teilen ----------
    fun teilen(a: MainActivity, l: List<Medium>) {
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
                    m.datei != null -> { z.mkdirs(); val k = File(z, m.name); m.datei.copyTo(k, true); Teiler.uri(k) }
                    else -> m.uri }
            }
            lf.ende()
            haupt.post {
                if (fehler.isNotEmpty()) Meldung.zeigen(a, if (fehler.size == 1) "Bei „${fehler[0]}“ ließ sich der Ort nicht entfernen – nicht geteilt." else "${fehler.size} Dateien nicht geteilt: Ort ließ sich nicht entfernen.")
                if (uris.isEmpty()) return@post
                val typ = when { l.all { it.art == BILD } -> if (l.size == 1 && entfernt == 0) l[0].mime else "image/*"; l.all { it.art == VIDEO } -> "video/*"; else -> "*/*" }
                val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                i.type = typ; i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                i.clipData = android.content.ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
                if (entfernt > 0) Meldung.zeigen(a, if (entfernt == 1) "Aufnahmeort entfernt" else "Aufnahmeort bei $entfernt Dateien entfernt")
                a.startActivity(Intent.createChooser(i, null))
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
    fun ordnerName(a: MainActivity, pf: String, neu: String) { val n = neu.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().trim('.'); if (n.isEmpty()) return; val ziel = pf.substringBeforeLast('/') + "/" + n; if (ziel == pf) return
        val l = Lager.alle.filter { it.pfad == pf }; val los = { los(a, l, ziel) { Titelbild.umziehen("ordner:$pf", "ordner:$ziel") } }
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
        if (cr.delete(m.uri, null, null) != 1) throw IllegalStateException("Original blieb stehen")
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

/** Privater Bereich: Dateien liegen im geschützten Speicher dieser App, keine andere App kann sie sehen. */
object Tresor {
    private fun ordner() = File(Lager.ctx.filesDir, "tresor").apply { mkdirs() }

    fun aufschliessen(a: MainActivity, offen: () -> Unit) {
        val art = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        when (a.getSystemService(BiometricManager::class.java).canAuthenticate(art)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricPrompt.Builder(a).setTitle("Tresor öffnen").setAllowedAuthenticators(art).build()
                .authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) = offen()
                    override fun onAuthenticationError(code: Int, t: CharSequence) { if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) Meldung.zeigen(a, t.toString()) }
                })
            else -> Blatt(a).titel("Erst eine Displaysperre einrichten", "Der Tresor öffnet sich mit deinem Fingerabdruck oder der PIN des Handys. Dafür muss in Android eine Displaysperre aktiv sein.")
                .knoepfe("Einstellungen öffnen") { runCatching { a.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } }.zeigen()
        }
    }
    fun hinein(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) {
        val los = { schieben(a, l, danach) }
        if (Einst.an(a, "tresor_erklaert", false)) los() else Blatt(a).titel("In den Tresor legen?", "Die Bilder verschwinden aus der Galerie und aus allen anderen Apps und sind nur noch mit Fingerabdruck oder PIN zu sehen.\n\n" +
            "Wichtig: Sie liegen dann nur noch in Piks. Wenn du Piks deinstallierst, sind sie weg. Hol sie vorher heraus.").knoepfe("Verstanden") { Einst.setze(a, "tresor_erklaert", true); los() }.zeigen()
    }
    private fun schieben(a: MainActivity, l0: List<Medium>, danach: () -> Unit) {
        Meldung.zeigen(a, "Wird in den Tresor gelegt …", ms = 60000)
        Lager.io.execute {
            // Von bearbeiteten Bildern kommt die Bearbeitung hinein; das Original bleibt nicht heimlich liegen.
            val l = (l0 + l0.mapNotNull { m -> Lager.original[m.id]?.let { Lager.nachId[it] } }).distinctBy { it.id }
            val neu = ArrayList<Pair<Medium, File>>(); var fehler: String? = null
            for (m in l) {
                val f = File(ordner(), java.util.UUID.randomUUID().toString() + "." + m.name.substringAfterLast('.', "bin"))
                try {
                    val q = runCatching { Exif.original(a, m).also { a.contentResolver.openInputStream(it)!!.close() } }.getOrDefault(m.uri)
                    val n = a.contentResolver.openInputStream(q)!!.use { i -> java.io.FileOutputStream(f).use { o -> i.copyTo(o).also { o.fd.sync() } } }
                    if (n != f.length() || (m.groesse > 0 && n != m.groesse)) throw IllegalStateException("Kopie unvollständig")
                    neu += m to f
                } catch (e: Exception) { f.delete(); fehler = m.name; break }
            }
            if (fehler != null) { neu.forEach { it.second.delete() }; haupt.post { Meldung.zeigen(a, "„$fehler“ ließ sich nicht kopieren. Es wurde nichts verändert.") }; return@execute }
            // Erst eintragen, dann das Original löschen: Bricht etwas ab, gibt es das Bild lieber doppelt als gar nicht.
            val ids = neu.map { (m, f) -> Lager.db.insert("tresor", null, ContentValues().apply { put("datei", f.path); put("name", m.name); put("pfad", m.pfad); put("datum", m.datum); put("mime", m.mime); put("art", m.art); put("b", m.breite); put("h", m.hoehe); put("groesse", m.groesse); put("dauer", m.dauer) }) }
            haupt.post {
                a.bestaetigen({ MediaStore.createDeleteRequest(a.contentResolver, l.map { it.uri }) }) { ok ->
                    if (ok) { danach(); Lager.io.execute { Analyse.vergessen(l.map { it.id }) }; Lager.laden(); Meldung.zeigen(a, if (l0.size == 1) "Im Tresor" else "${zahl(l0.size)} im Tresor") }
                    else Lager.io.execute { neu.forEachIndexed { i, p -> Lager.db.execSQL("DELETE FROM tresor WHERE id=?", arrayOf<Any>(ids[i])); p.second.delete() }; haupt.post { Meldung.zeigen(a, "Abgebrochen – die Bilder bleiben in der Galerie.") } }
                }
            }
        }
    }
    fun heraus(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) = Lager.io.execute {
        var n = 0
        for (m in l) runCatching {
            val cr = a.contentResolver; val p = m.pfad.takeIf { it.substringBefore('/') in setOf("DCIM", "Pictures") || (it.substringBefore('/') == "Movies" && m.art == VIDEO) } ?: "Pictures/Piks"
            val u = cr.insert(if (m.art == VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, m.name); put(MediaStore.MediaColumns.MIME_TYPE, m.mime); put(MediaStore.MediaColumns.RELATIVE_PATH, p); put(MediaStore.MediaColumns.DATE_TAKEN, m.datum); put(MediaStore.MediaColumns.IS_PENDING, 1) })!!
            try {
                val k = m.datei!!.inputStream().use { i -> cr.openOutputStream(u)!!.use { i.copyTo(it) } }; if (k != m.datei.length()) throw IllegalStateException()
                cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) { cr.delete(u, null, null); throw e }
            Lager.datumMerken(ContentUris.parseId(u), m.datum); Lager.db.execSQL("DELETE FROM tresor WHERE id=?", arrayOf<Any>(-m.id)); m.datei!!.delete(); n++
        }
        Lager.laden { danach() }; haupt.post { Meldung.zeigen(a, if (n == l.size) "Zurück in der Galerie" else "$n von ${l.size} zurückgeholt, der Rest bleibt im Tresor") }
    }
    fun loeschen(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) = Blatt.frage(a, "Endgültig löschen?", "Aus dem Tresor gelöschte Bilder kommen nicht in den Papierkorb.", "Löschen") {
        Lager.io.execute { l.forEach { Lager.db.execSQL("DELETE FROM tresor WHERE id=?", arrayOf<Any>(-it.id)); it.datei?.delete() }; Lager.neu(); haupt.post { danach() } }
    }
    fun geheim(a: MainActivity, an: Boolean) { if (an) a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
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
