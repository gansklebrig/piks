package de.gansklebrig.piks

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.location.Geocoder
import android.os.Process
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Reine Rechnung an Gesichts-Merkmalen, ohne Android */
object Naehe {
    fun kos(a: FloatArray, b: FloatArray): Float { var s = 0f; var x = 0f; var y = 0f; for (i in a.indices) { s += a[i] * b[i]; x += a[i] * a[i]; y += b[i] * b[i] }; return if (x == 0f || y == 0f) 0f else s / Math.sqrt((x * y).toDouble()).toFloat() }
    fun bytes(f: FloatArray): ByteArray { val b = ByteBuffer.allocate(f.size * 4); f.forEach { b.putFloat(it) }; return b.array() }
    fun floats(b: ByteArray): FloatArray { val x = ByteBuffer.wrap(b); return FloatArray(b.size / 4) { x.float } }
}

/**
 * Erkennt im Hintergrund, was auf den Bildern ist: Dinge, Text, Gesichter, Aufnahmeort.
 * Alles passiert auf dem Handy; nur für Ortsnamen fragt Android seinen Kartendienst.
 */
object Analyse {
    private var fehler = 0
    private const val STAND = 1
    /** ab hier gilt ein Gesicht als dieselbe Person */
    const val GLEICH = 0.62f
    @Volatile var fertig = 0; private set
    @Volatile var gesamt = 0; private set
    @Volatile var laeuft = false; private set
    @Volatile private var stopp = false
    private var faden: Thread? = null
    val hoerer = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var cacheFuer: List<Medium>? = null; @Volatile private var personenCache: List<Person>? = null

    class Info(val worte: List<String>, val text: String, val lat: Double?, val lon: Double?, val ort: String, val personen: List<Person>)

    fun bestandNeu() { personenCache = null }
    fun an(c: Context) = Einst.an(c, "analyse", true)
    private fun melden() { haupt.post { hoerer.forEach { it() } } }

    @Synchronized fun start(c: Context) {
        if (laeuft || !an(c) || !Lager.geladen) return
        laeuft = true; stopp = false
        faden = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            try { arbeite(c.applicationContext) } catch (e: Throwable) { android.util.Log.w("piks", "Analyse unterbrochen", e) } finally { laeuft = false; Suche.veraltet(); melden() }
        }, "analyse").apply { start() }
    }
    fun halt() { stopp = true }

    private fun arbeite(c: Context) {
        val db = Lager.db; val da = HashMap<Long, Long>()
        db.rawQuery("SELECT id, geaendert FROM analyse WHERE stand>=$STAND", null).use { while (it.moveToNext()) da[it.getLong(0)] = it.getLong(1) }
        val alle = Sicht.sichtbar; val offen = alle.filter { da[it.id] != it.geaendert }
        // Einträge zu Bildern, die es nicht mehr gibt, aufräumen – nur wenn der Bestand sicher vollständig ist
        if (alle.isNotEmpty() && c.act33Voll()) { val ids = Lager.nachId.keys; val weg = da.keys.filter { it !in ids && it < Spuren.WEIT }
            // Im Papierkorb oder auf einer herausgenommenen Speicherkarte ist ein Bild nur vorübergehend weg. Vergessen wird erst, was mehr als einen Monat fehlt.
            val p = Einst.p(c); val t = System.currentTimeMillis(); val seit = p.getLong("fehlt_zeit", 0); if (t - seit > 35 * 86_400_000L) { val alt = p.getStringSet("fehlt", null) ?: emptySet<String>(); if (seit > 0) vergessen(weg.filter { it.toString() in alt }); p.edit().putStringSet("fehlt", weg.mapTo(HashSet()) { it.toString() }).putLong("fehlt_zeit", t).apply() } }
        gesamt = alle.size; fertig = alle.size - offen.size; melden()
        if (offen.isEmpty()) { ortsnamenNachholen(c); return }
        Werkzeug(c).use { w ->
            val personen = schwerpunkte(); var letzte = 0L; fehler = 0
            for (m in offen) {
                if (stopp) return
                eins(c, w, m, personen); fertig++
                val t = System.currentTimeMillis(); if (t - letzte > 4000) { letzte = t; personenCache = null; Suche.veraltet(); melden() }
            }
        }
        personenCache = null; if (fehler > 0) android.util.Log.w("piks", "Erkennung: $fehler Fehler, kommt beim nächsten Mal noch einmal dran")
        ortsnamenNachholen(c)
    }
    /** Ohne Internet gab es beim ersten Mal keinen Ortsnamen – beim nächsten Durchlauf nochmal fragen. */
    private fun ortsnamenNachholen(c: Context) {
        val l = ArrayList<Triple<Long, Double, Double>>(); Lager.db.rawQuery("SELECT id, lat, lon FROM analyse WHERE lat IS NOT NULL AND ort='' LIMIT 400", null).use { while (it.moveToNext()) l += Triple(it.getLong(0), it.getDouble(1), it.getDouble(2)) }
        if (l.isEmpty() || !Geocoder.isPresent()) return
        val o = Orte(c); var leer = 0
        for ((id, a, b) in l) { if (stopp || leer > 4) return; val n = o.name(a, b); if (n == null) leer++ else { leer = 0; Lager.db.execSQL("UPDATE analyse SET ort=? WHERE id=?", arrayOf<Any>(n, id)) } }
    }
    private class Orte(c: Context) {
        private val geo = if (Geocoder.isPresent()) Geocoder(c, Locale.GERMAN) else null; private val orte = HashMap<Long, String>()
        fun name(la: Double, lo: Double): String? {
            val g = geo ?: return null; val key = Math.round(la * 60) * 100000 + Math.round(lo * 40)
            orte[key]?.let { return it }
            @Suppress("DEPRECATION") val a = runCatching { g.getFromLocation(la, lo, 1)?.firstOrNull() }.getOrNull() ?: return null
            val n = a.locality ?: a.subAdminArea ?: a.adminArea ?: a.countryName ?: return null; orte[key] = n; return n
        }
    }
    private fun Context.act33Voll() = checkSelfPermission(if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_IMAGES else android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private class Mitte(val id: Long, var v: FloatArray, var n: Int)
    private fun schwerpunkte(): ArrayList<Mitte> {
        val m = HashMap<Long, Mitte>()
        Lager.db.rawQuery("SELECT person, vek FROM gesicht WHERE person IS NOT NULL", null).use { while (it.moveToNext()) { val f = Naehe.floats(it.getBlob(1)); val p = m[it.getLong(0)]; if (p == null) m[it.getLong(0)] = Mitte(it.getLong(0), f, 1) else { for (i in f.indices) p.v[i] += f[i]; p.n++ } } }
        return ArrayList(m.values)
    }

    private fun eins(c: Context, w: Werkzeug, m: Medium, personen: ArrayList<Mitte>) {
        val worte = LinkedHashSet<String>(); var text = ""; val db = Lager.db; var schief = 0
        /** Ging eine Erkennung schief, ist das etwas anderes als „nichts gefunden“: dann kommt das Bild beim nächsten Durchlauf noch einmal dran. */
        fun sicher(was: String, tun: () -> Unit) { try { tun() } catch (e: Throwable) { schief++; if (fehler++ < 6) android.util.Log.w("piks", "Erkennung ($was)", e) } }
        val b = runCatching { Vorschau.lesen(m, 1280)?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it } }.getOrNull()
        val gesichter = ArrayList<Pair<FloatArray, FloatArray>>()
        if (b != null) {
            val bild = InputImage.fromBitmap(b, 0)
            sicher("Dinge") { Tasks.await(w.dinge.process(bild), 20, TimeUnit.SECONDS).sortedByDescending { it.confidence }.forEach { l -> Begriffe.deutsch(l.text)?.let { worte += it } } }
            if (m.art == BILD) sicher("Text") { text = Tasks.await(w.text.process(bild), 20, TimeUnit.SECONDS).text.trim().take(4000) }
            sicher("Gesichter") { for (f in Tasks.await(w.gesicht.process(bild), 20, TimeUnit.SECONDS)) {
                val r = f.boundingBox; if (r.width() < 56) continue
                val l = f.getLandmark(FaceLandmark.LEFT_EYE)?.position; val re = f.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                if (l == null || re == null || Math.abs(f.headEulerAngleY) > 42) continue
                gesichter += w.merkmal(b, l, re) to floatArrayOf(r.left.toFloat() / b.width, r.top.toFloat() / b.height, r.width().toFloat() / b.width, r.height().toFloat() / b.height)
            } }
            if (text.length > 160 && m.art == BILD && "Beleg" !in worte && Regex("(?i)summe|gesamt|rechnung|betrag|mwst|€|eur\\b").containsMatchIn(text)) worte += "Beleg"
        }
        if (gesichter.size == 1 && gesichter[0].second[2] > .3f) worte += "Porträt"; if (gesichter.size >= 3) worte += "Gruppe"
        val ort = runCatching { Exif.ort(c, m) }.getOrNull(); val name = ort?.let { w.orte.name(it.first, it.second) }
        // höchstens drei Versuche, sonst liefe ein kaputtes Bild bei jedem Start wieder mit
        val vorher = if (schief == 0) 0 else db.rawQuery("SELECT stand FROM analyse WHERE id=? AND geaendert=?", arrayOf("${m.id}", "${m.geaendert}")).use { if (it.moveToFirst()) minOf(0, it.getInt(0)) else 0 }; val stand = if (schief == 0 || vorher <= -2) STAND else vorher - 1
        Lager.tat {
            db.execSQL("DELETE FROM gesicht WHERE medium=?", arrayOf<Any>(m.id))
            db.insertWithOnConflict("analyse", null, ContentValues().apply { put("id", m.id); put("stand", stand); put("geaendert", m.geaendert); put("worte", worte.joinToString(";")); put("text", text); put("lat", ort?.first); put("lon", ort?.second); put("ort", name ?: "") }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
            for ((v, k) in gesichter) {
                var p = personen.maxByOrNull { Naehe.kos(it.v, v) }; if (p != null && Naehe.kos(p.v, v) < GLEICH) p = null
                if (p == null) { p = Mitte(db.insert("person", null, ContentValues().apply { put("name", "") }), v.copyOf(), 1); personen += p } else { for (i in v.indices) p.v[i] += v[i]; p.n++ }
                db.insert("gesicht", null, ContentValues().apply { put("medium", m.id); put("x", k[0]); put("y", k[1]); put("w", k[2]); put("h", k[3]); put("vek", Naehe.bytes(v)); put("person", wohin(p.id)) })
            }
        }
    }
    fun vergessen(ids: Collection<Long>) { if (ids.isEmpty()) return; Lager.tat { ids.forEach { Lager.db.execSQL("DELETE FROM analyse WHERE id=?", arrayOf<Any>(it)); Lager.db.execSQL("DELETE FROM gesicht WHERE medium=?", arrayOf<Any>(it)); Lager.db.execSQL("DELETE FROM wolke WHERE id=?", arrayOf<Any>(it)); Lager.db.execSQL("DELETE FROM moment WHERE medium=?", arrayOf<Any>(it)) } }; Suche.veraltet(); personenCache = null }
    fun allesVergessen() = Lager.io.execute { Lager.tat { for (t in listOf("analyse", "gesicht", "person")) Lager.db.execSQL("DELETE FROM $t") }; personenCache = null; Suche.veraltet(); fertig = 0; melden() }

    // ---------- Abfragen ----------
    fun ort(id: Long): String? = Lager.db.rawQuery("SELECT ort FROM analyse WHERE id=?", arrayOf("$id")).use { if (it.moveToFirst()) it.getString(0) else null }
    fun info(m: Medium): Info {
        var worte = emptyList<String>(); var text = ""; var la: Double? = null; var lo: Double? = null; var ort = ""
        Lager.db.rawQuery("SELECT worte, text, lat, lon, ort FROM analyse WHERE id=?", arrayOf("${m.id}")).use { if (it.moveToFirst()) { worte = it.getString(0).split(';').filter { w -> w.isNotEmpty() }; text = it.getString(1) ?: ""; if (!it.isNull(2)) { la = it.getDouble(2); lo = it.getDouble(3) }; ort = it.getString(4) ?: "" } }
        val ids = HashSet<Long>(); Lager.db.rawQuery("SELECT person FROM gesicht WHERE medium=? AND person IS NOT NULL", arrayOf("${m.id}")).use { while (it.moveToNext()) ids += it.getLong(0) }
        return Info(worte, text, la, lo, ort, personen().filter { it.id in ids })
    }
    /** Personen, die mindestens dreimal vorkommen (oder einen Namen haben), häufigste zuerst */
    fun personen(): List<Person> = personenCache?.takeIf { cacheFuer === Sicht.sichtbar } ?: run { val fuer = Sicht.sichtbar; val weg = Sicht.versteckt
        val g = HashMap<Long, Gesicht>(); val n = HashMap<Long, HashSet<Long>>(); val da = Lager.nachId; val gr = HashMap<Long, Float>()
        Lager.db.rawQuery("SELECT id, medium, x, y, w, h, person FROM gesicht WHERE person IS NOT NULL", null).use { c -> while (c.moveToNext()) { val md = da[c.getLong(1)] ?: continue; if (md.id in weg) continue; val p = c.getLong(6); n.getOrPut(p) { HashSet() } += md.id
            val f = c.getFloat(4) * c.getFloat(5) * if (md.art == BILD) 1f else .2f; if (f > (gr[p] ?: 0f)) { gr[p] = f; g[p] = Gesicht(c.getLong(0), md.id, c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5)) } } }
        val o = ArrayList<Person>()
        Lager.db.rawQuery("SELECT id, name FROM person WHERE weg=0", null).use { while (it.moveToNext()) { val id = it.getLong(0); val z = n[id]?.size ?: 0; val na = it.getString(1) ?: ""; if (z >= 3 || (na.isNotEmpty() && z > 0)) o += Person(id, na, z, g[id]) } }
        o.sortWith(compareBy<Person> { it.name.isEmpty() }.thenByDescending { it.anzahl }); if (Lager.geladen) { cacheFuer = fuer; personenCache = o }; o
    }
    fun mitPerson(id: Long): List<Medium> { val s = HashSet<Long>(); Lager.db.rawQuery("SELECT medium FROM gesicht WHERE person=?", arrayOf("$id")).use { while (it.moveToNext()) s += it.getLong(0) }; return Sicht.sichtbar.filter { it.id in s } }
    fun personName(id: Long, n: String) = aendern { Lager.db.execSQL("UPDATE person SET name=? WHERE id=?", arrayOf<Any>(n, id)) }
    fun personWeg(id: Long) = aendern { Lager.db.execSQL("UPDATE person SET weg=1 WHERE id=?", arrayOf<Any>(id)) }
    /** Zusammengelegt, während die Erkennung noch läuft: neue Gesichter kommen gleich zur richtigen Person */
    private val umgeleitet = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private fun wohin(p: Long): Long { var q = p; var n = 0; while (n++ < 50) q = umgeleitet[q] ?: break; return q }
    fun personZusammen(bleibt: Long, geht: Long) = aendern { if (bleibt != geht) umgeleitet[geht] = bleibt; Lager.tat { Lager.db.execSQL("UPDATE gesicht SET person=? WHERE person=?", arrayOf<Any>(bleibt, geht)); Lager.db.execSQL("DELETE FROM person WHERE id=?", arrayOf<Any>(geht)) } }
    fun nichtDiese(person: Long, ids: List<Long>) = aendern { Lager.tat { ids.forEach { Lager.db.execSQL("UPDATE gesicht SET person=NULL WHERE person=? AND medium=?", arrayOf<Any>(person, it)) } } }
    private fun aendern(f: () -> Unit) = Lager.io.execute { f(); personenCache = null; Suche.veraltet(); Lager.neu(); melden() }

    /** Dinge mit Anzahl und Titelbild */
    class Ding(val name: String, val anzahl: Int, val bild: Medium)
    fun dinge(): List<Ding> {
        val n = HashMap<String, Int>(); val b = HashMap<String, ArrayList<Pair<Int, Medium>>>(); val da = Sicht.sichtbar.associateBy { it.id }
        Lager.db.rawQuery("SELECT id, worte FROM analyse WHERE worte<>'' ORDER BY id DESC", null).use { while (it.moveToNext()) { val m = da[it.getLong(0)] ?: continue
            it.getString(1).split(';').forEachIndexed { i, w -> n[w] = (n[w] ?: 0) + 1; val l = b.getOrPut(w) { ArrayList() }; val rang = i + if (m.art == VIDEO) 5 else 0; if (l.size < 40 || rang == 0) l += rang to m } } }
        // jedes Ding bekommt möglichst ein eigenes, typisches Titelbild
        val schon = HashSet<Long>()
        return n.entries.sortedByDescending { it.value }.map { e -> val l = b[e.key]!!.sortedBy { it.first }; val m = (l.firstOrNull { it.second.id !in schon } ?: l[0]).second; schon += m.id; Ding(e.key, e.value, m) }
    }
    fun mitDing(w: String): List<Medium> { val s = HashSet<Long>(); Lager.db.rawQuery("SELECT id FROM analyse WHERE ';'||worte||';' LIKE ?", arrayOf("%;$w;%")).use { while (it.moveToNext()) s += it.getLong(0) }; return Sicht.sichtbar.filter { it.id in s } }
    fun orte(): List<Ding> {
        val n = LinkedHashMap<String, Int>(); val b = HashMap<String, Medium>(); val da = Sicht.sichtbar.associateBy { it.id }
        Lager.db.rawQuery("SELECT id, ort FROM analyse WHERE ort<>''", null).use { while (it.moveToNext()) { val m = da[it.getLong(0)] ?: continue; val o = it.getString(1); n[o] = (n[o] ?: 0) + 1; if (o !in b || b[o]!!.datum < m.datum) b[o] = m } }
        return n.entries.sortedByDescending { it.value }.map { Ding(it.key, it.value, b[it.key]!!) }
    }
    fun mitOrt(o: String): List<Medium> { val s = HashSet<Long>(); Lager.db.rawQuery("SELECT id FROM analyse WHERE ort=?", arrayOf(o)).use { while (it.moveToNext()) s += it.getLong(0) }; return Sicht.sichtbar.filter { it.id in s } }
    class Punkt(val m: Medium, val lat: Double, val lon: Double)
    fun punkte(): List<Punkt> { val o = ArrayList<Punkt>(); val da = Sicht.sichtbar.associateBy { it.id }; Lager.db.rawQuery("SELECT id, lat, lon FROM analyse WHERE lat IS NOT NULL", null).use { while (it.moveToNext()) da[it.getLong(0)]?.let { m -> o += Punkt(m, it.getDouble(1), it.getDouble(2)) } }; return o }

    fun suchtexte(): Map<Long, String> {
        val name = HashMap<Long, String>(); Lager.db.rawQuery("SELECT id, name FROM person WHERE name<>''", null).use { while (it.moveToNext()) name[it.getLong(0)] = it.getString(1) }
        val zu = HashMap<Long, StringBuilder>()
        Lager.db.rawQuery("SELECT medium, person FROM gesicht WHERE person IS NOT NULL", null).use { while (it.moveToNext()) name[it.getLong(1)]?.let { n -> zu.getOrPut(it.getLong(0)) { StringBuilder() }.append(' ').append(n) } }
        Lager.alben.filter { it.regel == null }.forEach { a -> Lager.albumInhalt[a.id]?.forEach { zu.getOrPut(it) { StringBuilder() }.append(' ').append(a.name) } }
        Lager.db.rawQuery("SELECT id, worte, ort, text FROM analyse", null).use { while (it.moveToNext()) zu.getOrPut(it.getLong(0)) { StringBuilder() }.append(' ').append(it.getString(1).replace(';', ' ')).append(' ').append(it.getString(2)).append(' ').append(it.getString(3).replace('\n', ' ')) }
        val o = HashMap<Long, String>(Lager.alle.size * 2); val ord = HashMap<String, String>()
        for (m in Lager.alle) o[m.id] = Suche.norm(" " + ord.getOrPut(m.pfad) { m.pfad.split('/').joinToString(" ") { it + " " + Ordner.schoen(it) } } + " " + m.name.substringBeforeLast('.') + (zu[m.id] ?: "") + " ")
        return o
    }

    // ---------- Erkennung ----------
    private class Werkzeug(c: Context) : AutoCloseable {
        val dinge = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.62f).build())
        val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val gesicht = FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL).setMinFaceSize(0.06f).build())
        private val netz: Interpreter = c.assets.openFd("gesicht.tflite").use { f -> FileInputStream(f.fileDescriptor).use { Interpreter(it.channel.map(FileChannel.MapMode.READ_ONLY, f.startOffset, f.declaredLength), Interpreter.Options().setNumThreads(2)) } }
        val orte = Orte(c)

        /** Gesicht an den Augen ausgerichtet auf 112×112, daraus 192 Merkmale */
        fun merkmal(b: Bitmap, l: PointF, r: PointF): FloatArray {
            val (a, z) = if (l.x < r.x) l to r else r to l
            val k = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
            val m = Matrix().apply { setPolyToPoly(floatArrayOf(a.x, a.y, z.x, z.y), 0, floatArrayOf(38.3f, 51.7f, 73.5f, 51.5f), 0, 2) }
            Canvas(k).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG))
            val px = IntArray(112 * 112); k.getPixels(px, 0, 112, 0, 0, 112, 112)
            val e = ByteBuffer.allocateDirect(2 * 112 * 112 * 3 * 4).order(ByteOrder.nativeOrder())
            repeat(2) { for (p in px) { e.putFloat(((p shr 16 and 255) - 127.5f) / 128f); e.putFloat(((p shr 8 and 255) - 127.5f) / 128f); e.putFloat(((p and 255) - 127.5f) / 128f) } }
            e.rewind(); val o = Array(2) { FloatArray(192) }; netz.run(e, o)
            val v = o[0]; val n = Math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat(); if (n > 0) for (i in v.indices) v[i] /= n
            return v
        }
        override fun close() { runCatching { dinge.close() }; runCatching { text.close() }; runCatching { gesicht.close() }; runCatching { netz.close() } }
    }

    /** Gesichter in einem Bild suchen (fürs Verpixeln), auch kleine und schräge */
    fun gesichterIn(b: Bitmap): List<android.graphics.Rect> {
        val g = FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setMinFaceSize(0.02f).build())
        return try { Tasks.await(g.process(InputImage.fromBitmap(b, 0)), 30, TimeUnit.SECONDS).map { it.boundingBox } } finally { g.close() }
    }

    fun nachtsWeiter(c: Context) {
        val s = c.getSystemService(JobScheduler::class.java)
        if (!an(c)) { s.cancel(7); return }
        if (s.getPendingJob(7) == null) s.schedule(JobInfo.Builder(7, ComponentName(c, NachtArbeit::class.java)).setRequiresCharging(true).setRequiresDeviceIdle(true).setPeriodic(12 * 3600_000L).build())
    }
}

/** Arbeitet weiter, wenn das Handy lädt und nicht benutzt wird. */
class NachtArbeit : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        Lager.start(this)
        val h = object : () -> Unit { override fun invoke() { if (!Analyse.laeuft) { Analyse.hoerer.remove(this); jobFinished(p, false) } } }
        Lager.laden { if (Analyse.an(this) && Lager.alle.isNotEmpty()) { Analyse.hoerer += h; Analyse.start(this) } else jobFinished(p, false) }
        return true
    }
    override fun onStopJob(p: JobParameters): Boolean { Analyse.halt(); return false }
}
