package de.gansklebrig.piks

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import java.io.File

/** Ein Lied aus der Sammlung in der Musik-App „Mukke“ (Bandcamp, Heimserver, Online-Drive) */
class MukkeLied(val id: String, val name: String, val kuenstler: String, val album: String, val nr: Int, val dauer: Long, val quelle: String, val hinzu: Long, val bpm: Float, /** Seite bei Bandcamp, zum Weitergeben; „“ = keine oder Mukke ist noch zu alt */ val seite: String = "")

/**
 * Lieder aus Mukke. Piks fragt Mukke über einen Inhalte-Anbieter (`Freigabe.kt` in `gansklebrig/mukke`) und bekommt nur Namen und die fertige Datei,
 * nie Zugangsdaten. Geholte Lieder liegen im eigenen Bereich (Tabelle `lied`) und stehen danach in [Lager.audio] wie jede andere Musik.
 */
object MukkeBib {
    private const val AN = "de.gansklebrig.mukke.musik"; private const val PAKET = "de.gansklebrig.mukke"
    class Fehler(s: String) : Exception(s)
    /** nur im Emulator-Bau: erfundene Sammlung, die Dateien kommen aus der Musik auf dem Gerät */
    @Volatile var probe = false
    fun installiert(c: Context) = probe || runCatching { c.packageManager.getPackageInfo(PAKET, 0) }.isSuccess
    @Volatile private var liste: List<MukkeLied>? = null
    fun gemerkt() = liste
    /** Hintergrund-Thread */
    fun lesen(c: Context): List<MukkeLied> {
        if (probe) { Thread.sleep(600); return (listOf(MukkeLied("bct:1", "Feuerkreis", "Glutnest", "Asche und Licht", 1, 40_000, "Bandcamp", 3, 124f, "https://glutnest.bandcamp.com/album/asche-und-licht"), MukkeLied("bct:2", "Kontaktstab", "Glutnest", "Asche und Licht", 2, 61_000, "Bandcamp", 3, 0f), MukkeLied("bct:3", "Drachenstab", "Nachtwind", "Isar", 1, 200_000, "Bandcamp", 2, 138f)) + (4..60).map { MukkeLied("bct:$it", "Probelied $it", "Nachtwind", "Lange Platte", it, 180_000, "Bandcamp", 1, 100f + it) }).also { liste = it } }
        if (c.packageManager.resolveContentProvider(AN, 0)?.packageName != PAKET) throw Fehler("Deine Mukke-App ist dafür noch zu alt. Mach dort einmal das Update, dann stehen hier deine Lieder.")
        val o = ArrayList<MukkeLied>(); val q = try { c.contentResolver.query(Uri.parse("content://$AN/titel"), null, null, null, null) } catch (e: SecurityException) { throw Fehler("Mukke erkennt diese Fassung von Piks nicht.") } ?: throw Fehler("Mukke antwortet nicht. Öffne die App einmal und versuch es dann noch mal.")
        q.use { val s = { n: String -> it.getColumnIndexOrThrow(n) }; while (it.moveToNext()) o += MukkeLied(it.getString(s("id")), it.getString(s("name")), it.getString(s("kuenstler")), it.getString(s("album")), it.getInt(s("nr")), it.getLong(s("dauer")), it.getString(s("quelle")), it.getLong(s("hinzu")), it.getFloat(s("bpm")), it.getColumnIndex("seite").let { n -> if (n < 0) "" else (it.getString(n) ?: "").takeIf { u -> u.startsWith("https://") } ?: "" }) }
        return o.sortedWith(compareByDescending<MukkeLied> { it.hinzu }.thenBy { it.kuenstler.lowercase() }.thenBy { it.album.lowercase() }.thenBy { it.nr }).also { liste = it } }
    /** Holt das Lied auf das Handy und liefert es wie jede andere Musik. Hintergrund-Thread. */
    fun holen(c: Context, l: MukkeLied, fort: (Float) -> Unit, ab: () -> Boolean): Medium {
        Lieder.da(l.id)?.let { return it }; val teil = File.createTempFile("lied", ".teil", c.cacheDir)
        try {
            if (probe) { for (i in 1..5) { if (ab()) throw InterruptedException("abgebrochen"); fort(i / 5f); Thread.sleep(300) }; val m = Lager.audio.firstOrNull { it.datei == null } ?: throw Fehler("keine Musik auf dem Gerät"); c.contentResolver.openInputStream(m.uri)!!.use { i -> teil.outputStream().use { i.copyTo(it) } } }
            else { val cl = c.contentResolver.acquireUnstableContentProviderClient(AN) ?: throw Fehler("Mukke antwortet nicht. Öffne die App einmal und versuch es dann noch mal.")
                try { val start = System.currentTimeMillis(); var stand = -1; var seit = start
                    while (true) { if (ab()) throw InterruptedException("abgebrochen"); val b = cl.call("holen", l.id, null) ?: throw Fehler("Mukke antwortet nicht."); b.getString("fehler")?.let { throw Fehler(it) }; if (b.getBoolean("fertig")) break
                        val p = b.getInt("prozent"); if (p != stand) { stand = p; seit = System.currentTimeMillis() }; if (System.currentTimeMillis() - seit > 90_000) throw Fehler("Es kommt nichts mehr an. Ist das Internet da?"); fort(p / 100f); Thread.sleep(250) }
                    cl.openFile(Uri.Builder().scheme("content").authority(AN).appendPath("ton").appendPath(l.id).build(), "r")?.use { f -> java.io.FileInputStream(f.fileDescriptor).use { i -> teil.outputStream().use { i.copyTo(it) } } } ?: throw Fehler("Das Lied kam nicht an.")
                } catch (e: android.os.DeadObjectException) { throw Fehler("Mukke wurde beendet. Bitte noch mal antippen.") } catch (e: SecurityException) { throw Fehler("Mukke erkennt diese Fassung von Piks nicht.") } finally { cl.close() } }
            if (teil.length() < 10_000) throw Fehler("Das Lied kam nicht an."); return Lieder.ablegen(c, l, teil)
        } finally { teil.delete() }
    }
}

/** Geholte Lieder im eigenen Bereich der App */
object Lieder {
    private const val AB = -5_000_000_000L
    private fun ordner(c: Context) = File(c.filesDir, "lieder").apply { mkdirs() }
    fun alle(): List<Medium> = runCatching { val o = ArrayList<Medium>(); Lager.db.rawQuery("SELECT id, datei, name, album, dauer FROM lied ORDER BY id DESC", null).use { while (it.moveToNext()) { val f = File(ordner(Lager.ctx), it.getString(1)); if (f.isFile) o += Medium(AB - it.getLong(0), AUDIO, Uri.fromFile(f), it.getString(2) + ".mp3", it.getString(3) + "/", f.lastModified(), 0, 0, f.length(), it.getLong(4), "audio/*", f.lastModified(), f) } }; o }.getOrDefault(emptyList())
    // Zusammengefügte Lieder haben zwei Tempi; ihr Raster liegt neben der Datei
    fun taktMerken(m: Medium, t: Takt) { File(m.datei!!.path + ".takt").writeText("${t.bpm} ${t.eins} ${t.proTakt} " + t.spur!!.joinToString(" ")) }
    /** Das gemerkte Raster eines zusammengefügten Lieds */
    fun gemerkt(m: Medium?): Takt? { val f = m?.datei?.let { File(it.path + ".takt") } ?: return null; if (!f.exists()) return null; return runCatching { val s = f.readText().split(' '); val z = s.drop(3).map { it.toDouble() }.toDoubleArray(); Takt(s[0].toDouble(), z[0], z, false, s[1].toInt(), s[2].toInt()) }.getOrNull() }
    /** Woraus eine Reihe besteht ([LiedFolge.reihe]); ein gewöhnliches Lied nur aus sich selbst */
    fun teile(m: Medium): List<Medium> { if (m.id > AB) return listOf(m); val q = Lager.db.rawQuery("SELECT quelle FROM lied WHERE id=?", arrayOf((AB - m.id).toString())).use { if (it.moveToFirst()) it.getString(0) else null } ?: return listOf(m); if (!q.startsWith("reihe:")) return listOf(m)
        val da = (Lager.audio + alle()).associateBy { it.id }; val l = q.substring(6).split(',').map { da[it.toLongOrNull() ?: 0] ?: return listOf(m) }; return l }
    /** Das Taktraster eines Lieds */
    fun takt(m: Medium?, h: Takt.Companion.Huelle): Takt? = gemerkt(m) ?: Takt.finden(h)
    /** Woher ein geholtes oder zusammengefügtes Lied kommt */
    fun quelle(m: Medium): String? = if (m.datei == null) null else Lager.db.rawQuery("SELECT quelle FROM lied WHERE id=?", arrayOf((AB - m.id).toString())).use { if (it.moveToFirst()) it.getString(0) else null }
    fun seite(quelle: String): String = Lager.db.rawQuery("SELECT seite FROM lied WHERE quelle=?", arrayOf(quelle)).use { if (it.moveToFirst()) it.getString(0) else null } ?: ""
    fun da(quelle: String): Medium? = Lager.db.rawQuery("SELECT id FROM lied WHERE quelle=?", arrayOf(quelle)).use { if (it.moveToFirst()) it.getLong(0) else null }?.let { id -> alle().firstOrNull { it.id == AB - id } }
    fun ablegen(c: Context, l: MukkeLied, teil: File): Medium {
        val dauer = android.media.MediaMetadataRetriever().let { r -> try { r.setDataSource(teil.path); r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() } catch (e: Exception) { null } finally { r.release() } } ?: throw MukkeBib.Fehler("Dieses Lied lässt sich auf dem Handy nicht lesen.")
        val f = File(ordner(c), java.util.UUID.randomUUID().toString()); if (!teil.renameTo(f)) teil.copyTo(f, true); Lager.db.delete("lied", "quelle=?", arrayOf(l.id))
        val id = Lager.db.insert("lied", null, ContentValues().apply { put("quelle", l.id); put("datei", f.name); put("name", "${l.kuenstler} - ${l.name}".trim(' ', '-')); put("album", l.album); put("dauer", dauer); put("seite", l.seite) }); Lager.liederNeu()
        return alle().first { it.id == AB - id } }
    /** Platz schaffen: alles weg, was in keinem angefangenen Film steckt */
    fun aufraeumen(c: Context): Long { val plaene = Entwuerfe.alle().map { it.plan }; var frei = 0L; for (m in alle()) if (Regex("[:\\[,]\\s*${m.id}\\b").let { r -> plaene.none { r.containsMatchIn(it) } }) { frei += m.groesse; m.datei?.delete(); Lager.db.execSQL("DELETE FROM lied WHERE id=?", arrayOf<Any>(AB - m.id)) }; val da = alle().map { it.datei!!.name }; ordner(c).listFiles()?.forEach { if (it.name.removeSuffix(".takt") !in da) it.delete() }; Lager.liederNeu(); return frei }
    fun groesse() = alle().sumOf { it.groesse }
}
