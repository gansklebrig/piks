package de.gansklebrig.piks

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

const val BILD = 0; const val VIDEO = 1; const val AUDIO = 2

/** Ein Bild, Video oder eine Tondatei. [datei] ist nur im Tresor gesetzt, [online] nur bei Bildern, die in OneDrive liegen ([uri] ist dann leer). */
class Medium(val id: Long, val art: Int, val uri: Uri, val name: String, val pfad: String, val datum: Long,
             val breite: Int, val hoehe: Int, val groesse: Long, val dauer: Long, val mime: String, val geaendert: Long,
             val datei: File? = null, val ablauf: Long = 0, val datumUnsicher: Boolean = false, val online: Online.Teil? = null) {
    val gif get() = mime == "image/gif"
    override fun equals(other: Any?) = other is Medium && other.id == id && other.geaendert == geaendert && other.datei == datei
    override fun hashCode() = id.hashCode()
}

class Album(val id: Long, val name: String, val regel: String?)
class Person(val id: Long, val name: String, val anzahl: Int, val gesicht: Gesicht?)
class Gesicht(val id: Long, val medium: Long, val x: Float, val y: Float, val w: Float, val h: Float)

class Db(c: Context) : SQLiteOpenHelper(c, "galerie.db", null, 11) {
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
    override fun onCreate(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE fav(id INTEGER PRIMARY KEY)")
        d.execSQL("CREATE TABLE album(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, regel TEXT)")
        d.execSQL("CREATE TABLE albumbild(album INTEGER, medium INTEGER, PRIMARY KEY(album, medium))")
        d.execSQL("CREATE TABLE bearb(kopie INTEGER PRIMARY KEY, orig INTEGER, rezept TEXT)")
        d.execSQL("CREATE TABLE analyse(id INTEGER PRIMARY KEY, stand INTEGER, geaendert INTEGER, worte TEXT, text TEXT, lat REAL, lon REAL, ort TEXT)")
        d.execSQL("CREATE TABLE person(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT DEFAULT '', weg INTEGER DEFAULT 0)")
        d.execSQL("CREATE TABLE gesicht(id INTEGER PRIMARY KEY AUTOINCREMENT, medium INTEGER, x REAL, y REAL, w REAL, h REAL, vek BLOB, person INTEGER)")
        d.execSQL("CREATE INDEX g1 ON gesicht(medium)"); d.execSQL("CREATE INDEX g2 ON gesicht(person)")
        d.execSQL("CREATE TABLE tresor(id INTEGER PRIMARY KEY AUTOINCREMENT, datei TEXT, name TEXT, pfad TEXT, datum INTEGER, mime TEXT, art INTEGER, b INTEGER, h INTEGER, groesse INTEGER, dauer INTEGER)")
        d.execSQL("CREATE TABLE wolke(id INTEGER PRIMARY KEY, groesse INTEGER, geaendert INTEGER, hash TEXT)")
        zwei(d); drei(d); vier(d); fuenf(d); sechs(d); sieben(d); acht(d); neun(d); zehn(d); elf(d)   // jede neue Stufe auch hier eintragen, sonst fehlt sie nach einer frischen Installation
        d.execSQL("CREATE TABLE datum(id INTEGER PRIMARY KEY, ms INTEGER)")
        d.execSQL("CREATE TABLE suche(wort TEXT PRIMARY KEY, zeit INTEGER)")
    }
    override fun onUpgrade(d: SQLiteDatabase, alt: Int, neu: Int) { if (alt < 2) zwei(d); if (alt < 3) drei(d); if (alt < 4) vier(d); if (alt < 5) fuenf(d); if (alt < 6) sechs(d); if (alt < 7) sieben(d); if (alt < 8) acht(d); if (alt < 9) neun(d); if (alt < 10) zehn(d); if (alt < 11) elf(d) }
    /** Online-Freigabe je Bild, siehe [Frei] */
    private fun elf(d: SQLiteDatabase) { d.execSQL("ALTER TABLE lied ADD COLUMN seite TEXT") }
    private fun zehn(d: SQLiteDatabase) { d.execSQL("CREATE TABLE IF NOT EXISTS frei(id INTEGER PRIMARY KEY, an INTEGER)") }
    /** Moment als Anfang oder Ende des Films */
    private fun neun(d: SQLiteDatabase) { if (d.rawQuery("PRAGMA table_info(moment)", null).use { c -> var da = false; while (c.moveToNext()) if (c.getString(1) == "wo") da = true; !da }) d.execSQL("ALTER TABLE moment ADD COLUMN wo INTEGER DEFAULT 0"); d.execSQL("CREATE TABLE IF NOT EXISTS spur(id INTEGER PRIMARY KEY, s TEXT)") }
    /** aus Mukke geholte Lieder */
    private fun acht(d: SQLiteDatabase) { d.execSQL("CREATE TABLE IF NOT EXISTS lied(id INTEGER PRIMARY KEY AUTOINCREMENT, quelle TEXT UNIQUE, datei TEXT, name TEXT, album TEXT, dauer INTEGER)") }
    /** beste Momente in Videos, von Hand markiert */
    private fun sieben(d: SQLiteDatabase) { d.execSQL("CREATE TABLE IF NOT EXISTS moment(medium INTEGER, zeit INTEGER, art INTEGER, aufdrop INTEGER, PRIMARY KEY(medium, zeit))") }
    /** eigene Schnitt-Vorlagen */
    private fun sechs(d: SQLiteDatabase) { d.execSQL("CREATE TABLE IF NOT EXISTS vorlage(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, werte TEXT)") }
    /** Bilder und Videos, die in OneDrive liegen (nur die Angaben, nicht die Bilder) */
    private fun fuenf(d: SQLiteDatabase) { d.execSQL("CREATE TABLE IF NOT EXISTS online(nr INTEGER PRIMARY KEY AUTOINCREMENT, ding TEXT UNIQUE, art INTEGER, name TEXT, ordner TEXT, datum INTEGER, b INTEGER, h INTEGER, groesse INTEGER, dauer INTEGER, mime TEXT, hash TEXT)") }
    /** selbst gewählte Titelbilder */
    private fun vier(d: SQLiteDatabase) { d.execSQL("CREATE TABLE IF NOT EXISTS titel(art TEXT PRIMARY KEY, medium INTEGER)") }
    /** seit 1.0.17: angefangene Filme */
    private fun drei(d: SQLiteDatabase) { d.execSQL("CREATE TABLE IF NOT EXISTS film(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, zeit INTEGER, plan TEXT)") }
    /** seit 1.0.10: gemerkte Looks und Bildgüte fürs Aufräumen */
    private fun zwei(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE IF NOT EXISTS look(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, werte TEXT)")
        d.execSQL("CREATE TABLE IF NOT EXISTS guete(id INTEGER PRIMARY KEY, geaendert INTEGER, schaerfe REAL, klein BLOB)")
    }
}

/** Der Bestand: alles, was die App über Medien weiß. Änderungen meldet [neu] auf dem Hauptthread. */
object Lager {
    lateinit var ctx: Context; private set
    val db by lazy { Db(ctx).writableDatabase }
    val io = Executors.newSingleThreadExecutor { Thread(it, "lager") }
    @Volatile var alle: List<Medium> = emptyList(); private set       // Bilder und Videos, neueste zuerst
    @Volatile var audio: List<Medium> = emptyList(); private set
    private var vomHandy: List<Medium> = emptyList()
    /** Musik vom Handy und dazu, was aus Mukke geholt wurde */
    fun liederNeu() { audio = Lieder.alle() + vomHandy }
    @Volatile var nachId: Map<Long, Medium> = emptyMap(); private set // auch versteckte Originale
    @Volatile var geladen = false; private set
    val fav: MutableSet<Long> = java.util.Collections.synchronizedSet(HashSet())
    @Volatile var alben: List<Album> = emptyList(); private set
    @Volatile var albumInhalt: Map<Long, List<Long>> = emptyMap(); private set
    @Volatile var original: Map<Long, Long> = emptyMap(); private set  // Kopie → Original
    val hoerer = CopyOnWriteArrayList<() -> Unit>()
    private var bereit = false

    fun start(c: Context) {
        if (bereit) return
        bereit = true
        ctx = c.applicationContext
        val b = object : ContentObserver(haupt) {
            override fun onChange(self: Boolean) { haupt.removeCallbacks(nachladen); haupt.postDelayed(nachladen, 600) }
        }
        ctx.contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, b)
        io.execute { favLesen(); albenLesen(); datenLesen() }
    }
    private fun datenLesen() = db.rawQuery("SELECT id, ms FROM datum", null).use { while (it.moveToNext()) eigeneDaten[it.getLong(0)] = it.getLong(1) }
    private val nachladen = Runnable { laden(true) }

    fun neu() { haupt.post { hoerer.forEach { it() } } }

    private var zuletzt: List<Medium> = emptyList()
    private fun wieVorher(m: List<Medium>): Boolean { val z = zuletzt; if (z.size != m.size) return false; for (i in m.indices) { val a = m[i]; val b = z[i]; if (a != b || a.pfad != b.pfad || a.name != b.name || a.datum != b.datum || a.groesse != b.groesse || a.breite != b.breite || a.dauer != b.dauer) return false }; return true }
    fun laden(danach: (() -> Unit)? = null): Unit = laden(false, danach)
    /** [nurNeues]: hat sich gar nichts geändert, bleibt alles stehen. Android meldet sich auch, wenn irgendeine andere App eine Datei anlegt. */
    fun laden(nurNeues: Boolean, danach: (() -> Unit)? = null): Unit = io.execute {
        // Klappt das Lesen einmal nicht, bleibt der letzte Stand stehen, statt eine leere Galerie zu zeigen
        val m = runCatching { abfragen(false) }.getOrElse { android.util.Log.w("piks", "Bestand lesen", it); if (geladen) zuletzt else emptyList() }
        if (nurNeues && geladen && wieVorher(m)) { danach?.let { haupt.post(it) }; return@execute }; zuletzt = m
        runCatching { Wolke.geaendertes(ctx, m) }.onFailure { android.util.Log.w("piks", "OneDrive-Stand", it) }
        if (runCatching { Spuren.pruefen(ctx, m) }.onFailure { android.util.Log.w("piks", "Zählung", it) }.getOrDefault(false)) { fav.clear(); favLesen(); albenLesen(); eigeneDaten.clear(); datenLesen(); Momente.vergessen(); Titelbild.vergessen(); Wolke.neueZaehlung(ctx); haupt.post { laden() } }   // noch einmal, jetzt mit den richtigen Aufnahmedaten
        val o = HashMap<Long, Long>()
        db.rawQuery("SELECT kopie, orig FROM bearb", null).use { while (it.moveToNext()) o[it.getLong(0)] = it.getLong(1) }
        val ids = HashMap<Long, Medium>(m.size * 2); m.forEach { ids[it.id] = it }
        val versteckt = HashSet<Long>(); o.forEach { (k, v) -> if (k in ids && v in ids) versteckt += v }
        original = o.filter { it.key in ids && it.value in ids }
        nachId = ids
        alle = m.filter { it.art != AUDIO && it.id !in versteckt }
        vomHandy = m.filter { it.art == AUDIO }; liederNeu()
        geladen = true; Analyse.bestandNeu(); Suche.veraltet()
        neu()
        danach?.let { haupt.post(it) }
        datenNachlesen(m)
    }

    // ---------- Aufnahmedatum ----------
    // Android kennt das Datum oft nicht (Bilder ohne Zeitzone, nach einem Handy-Umzug kopierte Dateien) und nähme sonst den Tag des
    // Kopierens. Darum liest Piks es dann selbst aus dem Bild und merkt es sich.
    private val eigeneDaten = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    @Volatile private var liestDaten = false
    fun datumMerken(id: Long, ms: Long) { eigeneDaten[id] = ms; db.execSQL("INSERT OR REPLACE INTO datum VALUES(?,?)", arrayOf<Any>(id, ms)) }
    private fun datenNachlesen(l: List<Medium>) {
        val offen = l.filter { it.datumUnsicher }; if (offen.isEmpty() || liestDaten) return
        liestDaten = true
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try { offen.chunked(300).forEach { t -> val e = t.map { it.id to (runCatching { Exif.datum(ctx, it) }.getOrNull() ?: 0L) }; e.forEach { eigeneDaten[it.first] = it.second }; tat { e.forEach { db.execSQL("INSERT OR REPLACE INTO datum VALUES(?,?)", arrayOf<Any>(it.first, it.second)) } } } } catch (e: Exception) { android.util.Log.w("piks", "Datum", e) }
            liestDaten = false; laden()
        }, "datum").start()
    }

    fun abfragen(papierkorb: Boolean): List<Medium> {
        val out = ArrayList<Medium>()
        val sp = arrayOf(MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.ORIENTATION, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATE_EXPIRES, MediaStore.MediaColumns.DATE_ADDED)
        val q = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (1,2,3)")
            if (papierkorb) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        (ctx.contentResolver.query(MediaStore.Files.getContentUri("external"), sp, q, null) ?: throw IllegalStateException("Android antwortet nicht")).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val art = when (c.getInt(1)) { 1 -> BILD; 3 -> VIDEO; else -> AUDIO }
                val basis = when (art) { BILD -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI; VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI }
                val g = c.getLong(5) * 1000
                val nm = c.getString(2) ?: "?"; val sicher = c.getLong(4) > 0; val gelesen = eigeneDaten[id]
                val d = gelesen?.takeIf { it > 0 } ?: c.getLong(4).takeIf { it > 0 } ?: Tag.ausName(nm) ?: g.takeIf { it > 0 } ?: (c.getLong(13) * 1000)
                val quer = c.getInt(8) % 180 != 0
                val b = c.getInt(6); val h = c.getInt(7)
                out += Medium(id, art, ContentUris.withAppendedId(basis, id), c.getString(2) ?: "?", (c.getString(3) ?: "").trim('/'), d,
                    if (quer) h else b, if (quer) b else h, c.getLong(9), c.getLong(10), c.getString(11) ?: "", g, null, c.getLong(12) * 1000, !sicher && gelesen == null && art == BILD)
            }
        }
        out.sortWith(compareByDescending<Medium> { it.datum }.thenByDescending { it.id })
        return out
    }

    // ---------- Favoriten ----------
    private fun favLesen() { db.rawQuery("SELECT id FROM fav", null).use { while (it.moveToNext()) fav += it.getLong(0) } }
    fun favorit(ids: Collection<Long>, an: Boolean) {
        if (an) fav.addAll(ids) else fav.removeAll(ids.toSet())
        neu()
        io.execute { tat { ids.forEach { if (an) db.execSQL("INSERT OR IGNORE INTO fav VALUES(?)", arrayOf<Any>(it)) else db.execSQL("DELETE FROM fav WHERE id=?", arrayOf<Any>(it)) } } }
    }
    fun favoriten() = Sicht.sichtbar.filter { it.id in fav }

    inline fun tat(f: () -> Unit) { db.beginTransaction(); try { f(); db.setTransactionSuccessful() } finally { db.endTransaction() } }

    // ---------- Alben ----------
    private fun albenLesen() {
        val a = ArrayList<Album>(); val i = HashMap<Long, MutableList<Long>>()
        db.rawQuery("SELECT id, name, regel FROM album ORDER BY name COLLATE NOCASE", null).use { while (it.moveToNext()) a += Album(it.getLong(0), it.getString(1), it.getString(2)) }
        db.rawQuery("SELECT album, medium FROM albumbild", null).use { while (it.moveToNext()) i.getOrPut(it.getLong(0)) { ArrayList() } += it.getLong(1) }
        albumInhalt = i; alben = a
    }
    fun albumNeu(name: String, regel: String?, inhalt: Collection<Long> = emptyList(), fertig: ((Long) -> Unit)? = null) = io.execute {
        val id = db.insert("album", null, ContentValues().apply { put("name", name); put("regel", regel) })
        rein(id, inhalt); albenLesen(); neu(); fertig?.let { haupt.post { it(id) } }
    }
    private fun rein(album: Long, ids: Collection<Long>) = tat { ids.forEach { db.execSQL("INSERT OR IGNORE INTO albumbild VALUES(?,?)", arrayOf<Any>(album, it)) } }
    fun insAlbum(album: Long, ids: Collection<Long>) = io.execute { rein(album, ids); albenLesen(); neu() }
    fun ausAlbum(album: Long, ids: Collection<Long>) = io.execute { tat { ids.forEach { db.execSQL("DELETE FROM albumbild WHERE album=? AND medium=?", arrayOf<Any>(album, it)) } }; albenLesen(); neu() }
    fun albumName(id: Long, n: String) = io.execute { db.execSQL("UPDATE album SET name=? WHERE id=?", arrayOf<Any>(n, id)); albenLesen(); neu() }
    fun albumWeg(id: Long) = io.execute { tat { db.execSQL("DELETE FROM album WHERE id=?", arrayOf<Any>(id)); db.execSQL("DELETE FROM albumbild WHERE album=?", arrayOf<Any>(id)) }; Sicht.vergiss(ctx, id); albenLesen(); neu() }
    fun albumBilder(a: Album): List<Medium> = if (a.regel != null) (if (Sicht.weg(ctx, Sicht.albumSchl(a.id))) Suche.finde(Suche.plan(a.regel), alle) else Suche.finde(a.regel)) else {
        val s = (albumInhalt[a.id] ?: emptyList()).toHashSet(); alle.filter { it.id in s }
    }

    // ---------- Bearbeitete Kopien ----------
    fun bearbeitet(kopie: Long, orig: Long, rezept: String) {
        db.execSQL("INSERT OR REPLACE INTO bearb VALUES(?,?,?)", arrayOf<Any>(kopie, orig, rezept))
        // Alben und Favorit gehen auf die bearbeitete Fassung über
        if (kopie != orig) tat {
            db.execSQL("INSERT OR IGNORE INTO albumbild SELECT album, ? FROM albumbild WHERE medium=?", arrayOf<Any>(kopie, orig))
            if (orig in fav) { fav += kopie; db.execSQL("INSERT OR IGNORE INTO fav VALUES(?)", arrayOf<Any>(kopie)) }
        }
        albenLesen()
    }
    fun rezept(kopie: Long): String? = db.rawQuery("SELECT rezept FROM bearb WHERE kopie=?", arrayOf(kopie.toString())).use { if (it.moveToFirst()) it.getString(0) else null }
    fun bearbeitungVergessen(kopie: Long) = io.execute { db.execSQL("DELETE FROM bearb WHERE kopie=?", arrayOf<Any>(kopie)); laden() }

    // ---------- Tresor ----------
    fun tresor(): List<Medium> {
        val out = ArrayList<Medium>()
        db.rawQuery("SELECT id, datei, name, pfad, datum, mime, art, b, h, groesse, dauer FROM tresor ORDER BY datum DESC", null).use { c ->
            while (c.moveToNext()) {
                val f = File(c.getString(1))
                if (f.exists()) out += Medium(-c.getLong(0), c.getInt(6), Uri.fromFile(f), c.getString(2), c.getString(3), c.getLong(4), c.getInt(7), c.getInt(8),
                    c.getLong(9), c.getLong(10), c.getString(5), f.lastModified(), f)
            }
        }
        return out
    }
}

// ---------- Ordner ----------

/** Ein Ordner mit allem darunter. */
class Ordner(val pfad: String, val name: String) {
    val eigene = ArrayList<Medium>(); val kinder = LinkedHashMap<String, Ordner>()
    var anzahl = 0; var bild: Medium? = null
    fun alles(): List<Medium> { val o = ArrayList<Medium>(); fun g(n: Ordner) { o += n.eigene; n.kinder.values.forEach(::g) }; g(this); o.sortByDescending { it.datum }; return o }

    companion object {
        private val NAMEN = mapOf("camera" to "Kamera", "download" to "Downloads", "screenshots" to "Screenshots", "com.whatsapp" to "WhatsApp",
            "pictures" to "Bilder", "movies" to "Videos", "dcim" to "Kamera-Ordner", "org.telegram.messenger" to "Telegram", "screen recordings" to "Bildschirmaufnahmen",
            "whatsapp images" to "Bilder", "whatsapp video" to "Videos", "whatsapp animated gifs" to "GIFs", "whatsapp audio" to "Audio",
            "whatsapp documents" to "Dokumente", "sent" to "Gesendet", "private" to "Privat", "whatsapp stickers" to "Sticker", "whatsapp voice notes" to "Sprachnachrichten")
        fun schoen(teil: String) = NAMEN[teil.lowercase()] ?: teil
        private val DURCH = setOf("", "DCIM", "Pictures", "Movies", "Android", "Android/media")

        /** Oberste Ordner, wie man sie erwartet: Kamera, WhatsApp, Screenshots … statt DCIM/… */
        fun baum(m: List<Medium>): List<Ordner> {
            val w = Ordner("", "")
            for (x in m) {
                var n = w; n.anzahl++; if (n.bild == null) n.bild = x
                if (x.pfad.isNotEmpty()) for (t in x.pfad.split('/')) {
                    n = n.kinder.getOrPut(t) { Ordner(if (n.pfad.isEmpty()) t else n.pfad + "/" + t, schoen(t)) }
                    n.anzahl++; if (n.bild == null) n.bild = x
                }
                n.eigene += x
            }
            val out = ArrayList<Ordner>()
            fun auf(n: Ordner) {
                if (n.pfad in DURCH) { n.kinder.values.forEach(::auf); if (n.eigene.isNotEmpty()) out += Ordner(n.pfad, if (n.pfad.isEmpty()) "Ohne Ordner" else schoen(n.pfad)).also { it.eigene += n.eigene; it.anzahl = n.eigene.size; it.bild = n.eigene[0] } }
                else out += stauchen(n, n.name)
            }
            auf(w)
            out.sortWith(compareBy<Ordner> { if (it.pfad.equals("DCIM/Camera", true)) 0 else 1 }.thenByDescending { it.anzahl })
            return out
        }
        /** Ketten ohne eigene Bilder (WhatsApp/Media/…) überspringen */
        fun stauchen(n: Ordner, name: String): Ordner {
            var x = n
            while (x.eigene.isEmpty() && x.kinder.size == 1) x = x.kinder.values.first()
            if (x === n) return n
            return Ordner(x.pfad, name).also { it.eigene += x.eigene; it.kinder += x.kinder; it.anzahl = x.anzahl; it.bild = x.bild }
        }
    }
}

// ---------- Datum ----------

object Tag {
    private val lang = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMAN); private val langJ = SimpleDateFormat("d. MMMM yyyy", Locale.GERMAN)
    private val monat = SimpleDateFormat("MMMM yyyy", Locale.GERMAN); private val nurM = SimpleDateFormat("MMMM", Locale.GERMAN)
    private val uhr = SimpleDateFormat("HH:mm", Locale.GERMAN); private val voll = SimpleDateFormat("d. MMMM yyyy, HH:mm 'Uhr'", Locale.GERMAN)
    private val cal = Calendar.getInstance()
    private val IM_NAMEN = Regex("""(?<!\d)((?:19|20)\d{2})[-_.]?([01]\d)[-_.]?([0-3]\d)(?:[-_. T]{0,3}([0-2]\d)[-_.:]?([0-5]\d)[-_.:]?([0-5]\d))?(?:-WA(\d{4}))?""")
    /** IMG_20231004_142233, IMG-20231004-WA0007, Screenshot_2023-10-04-14-22-33 … */
    fun ausName(n: String): Long? {
        val g = IM_NAMEN.find(n)?.groupValues ?: return null; val j = g[1].toInt(); val m = g[2].toInt(); val t = g[3].toInt()
        if (j < 1990 || m !in 1..12 || t !in 1..31) return null
        val c = Calendar.getInstance().apply { clear(); set(j, m - 1, t, g[4].toIntOrNull()?.takeIf { it < 24 } ?: 12, g[5].toIntOrNull() ?: 0, g[6].toIntOrNull() ?: 0) }
        return (c.timeInMillis + (g[7].toIntOrNull() ?: 0) * 1000L).takeIf { it < System.currentTimeMillis() + 86400000L }
    }
    @Synchronized fun schluessel(ms: Long, jeMonat: Boolean): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) * 1000 + if (jeMonat) cal.get(Calendar.MONTH) else cal.get(Calendar.DAY_OF_YEAR) }
    @Synchronized fun jahr(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) }
    @Synchronized fun titel(ms: Long, jeMonat: Boolean): String {
        val jetzt = System.currentTimeMillis()
        if (jeMonat) return monatsname(ms)
        val k = schluessel(ms, false)
        return when { k == schluessel(jetzt, false) -> "Heute"; k == schluessel(jetzt - 86400000L, false) -> "Gestern"
            jahr(ms) == jahr(jetzt) -> lang.format(ms); else -> langJ.format(ms) }
    }
    @Synchronized fun monatsname(ms: Long): String = if (jahr(ms) == jahr(System.currentTimeMillis())) nurM.format(ms) else monat.format(ms)
    private val nurTag = SimpleDateFormat("d.", Locale.GERMAN); private val tagMonat = SimpleDateFormat("d. MMMM", Locale.GERMAN)
    /** „13. bis 19. Dezember“, „Mai bis September 2023“, „2020 bis 2023“ */
    @Synchronized fun spanne(a: Long, b: Long): String {
        val dies = jahr(b) == jahr(System.currentTimeMillis())
        return when { jahr(a) != jahr(b) -> "${jahr(a)} bis ${jahr(b)}"
            schluessel(a, true) != schluessel(b, true) -> nurM.format(a) + " bis " + (if (dies) nurM else monat).format(b)
            schluessel(a, false) == schluessel(b, false) -> titel(b, false)
            else -> nurTag.format(a) + " bis " + (if (dies) tagMonat else langJ).format(b) }
    }
    @Synchronized fun kurzMonat(ms: Long): String = nurM.format(ms).let { if (it.length > 4) it.take(3) else it }
    @Synchronized fun uhrzeit(ms: Long): String = uhr.format(ms)
    @Synchronized fun voll(ms: Long): String = voll.format(ms)
    @Synchronized fun tagLang(ms: Long): String = langJ.format(ms)
}

/** Aufeinanderfolgende Bilder eines Tages (oder Monats) */
class Abschnitt(val titel: String, val ab: Int, val bis: Int)

/** Tage; benachbarte Tage mit wenigen Bildern teilen sich eine Überschrift, bis eine Reihe voll ist. */
fun abschnitte(l: List<Medium>, jeMonat: Boolean, reihe: Int = 1): List<Abschnitt> {
    val out = ArrayList<Abschnitt>(); var i = 0; val heute = Tag.schluessel(System.currentTimeMillis(), false)
    fun ende(ab: Int): Int { val k = Tag.schluessel(l[ab].datum, jeMonat); var j = ab + 1; while (j < l.size && Tag.schluessel(l[j].datum, jeMonat) == k) j++; return j }
    while (i < l.size) {
        val erste = ende(i); var j = erste
        if (jeMonat || Tag.schluessel(l[i].datum, false) != heute) while (j < l.size && j - i < reihe) { val n = ende(j); if (n - j >= reihe) break; j = n }
        out += Abschnitt(if (j == erste) Tag.titel(l[i].datum, jeMonat) else Tag.spanne(l[j - 1].datum, l[i].datum), i, j); i = j
    }
    return out
}
