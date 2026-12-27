package de.gansklebrig.piks

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Bilder und Videos, die in OneDrive liegen – für den Reiter „OneDrive“. Die Angaben kommen aus dem Abgleich ([Wolke.abgleichen]) und stehen in der
 * Tabelle `online`; Vorschaubilder und geöffnete Bilder liegen nur im Zwischenspeicher. Hier wird ausschließlich gelesen, in OneDrive ändert sich nichts.
 */
object Online {
    /** Was ein [Medium] zu einem Bild in OneDrive macht: Kennung dort, Prüfsumme, Ordner */
    class Teil(val ding: String, val hash: String, val ordner: String)
    class Roh(val art: Int, val name: String, val ordner: String, val datum: Long, val b: Int, val h: Int, val groesse: Long, val dauer: Long, val mime: String, val hash: String)
    private const val AB = -2_000_000_000_000L   // eigene Nummern, weit weg von denen des Handys

    // ---------- Bestand ----------
    @Volatile var alle: List<Medium> = emptyList(); private set
    @Volatile private var geladen = false
    private fun zeit(s: String?) = if (s.isNullOrEmpty()) null else runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrNull()?.takeIf { it > 0 }
    /** Ein Eintrag aus der Antwort von Microsoft; null = kein Bild und kein Video */
    fun lesen(o: JSONObject, hash: String): Roh? {
        val f = o.optJSONObject("file") ?: return null; val name = o.optString("name"); val mime = f.optString("mimeType", ""); val bi = o.optJSONObject("image"); val vi = o.optJSONObject("video")
        val art = when { mime == "image/svg+xml" -> return null; mime.startsWith("video/") -> VIDEO; mime.startsWith("image/") -> BILD; vi != null && !mime.startsWith("audio/") -> VIDEO; bi != null -> BILD; else -> return null }
        val masse = if (art == VIDEO) vi ?: bi else bi; val fs = o.optJSONObject("fileSystemInfo")
        val datum = zeit(o.optJSONObject("photo")?.optString("takenDateTime")) ?: Tag.ausName(name) ?: listOfNotNull(zeit(fs?.optString("createdDateTime")), zeit(fs?.optString("lastModifiedDateTime"))).minOrNull() ?: 0L
        val ordner = Uri.decode((o.optJSONObject("parentReference")?.optString("path", "") ?: "").substringAfter("root:", "")).trim('/')
        return Roh(art, name, ordner, datum, masse?.optInt("width") ?: 0, masse?.optInt("height") ?: 0, o.optLong("size", 0), vi?.optLong("duration") ?: 0, mime, hash)
    }
    /** null = dort gelöscht oder kein Bild mehr. [ganz]: alles Alte vorher weg. */
    fun uebernehmen(neu: Map<String, Roh?>, ganz: Boolean) {
        if (neu.isEmpty() && !ganz) return
        runCatching { Lager.io.submit {}.get() }   // ein Abmelden von eben räumt erst noch auf, sonst löschte es die neue Liste gleich wieder
        val d = Lager.db
        Lager.tat {
            if (ganz) d.execSQL("DELETE FROM online")
            for ((k, r) in neu) if (r == null) { if (!ganz) d.execSQL("DELETE FROM online WHERE ding=?", arrayOf<Any>(k)) }
                else d.execSQL("INSERT INTO online(ding, art, name, ordner, datum, b, h, groesse, dauer, mime, hash) VALUES(?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(ding) DO UPDATE SET art=excluded.art, name=excluded.name, ordner=excluded.ordner, datum=excluded.datum, b=excluded.b, h=excluded.h, groesse=excluded.groesse, dauer=excluded.dauer, mime=excluded.mime, hash=excluded.hash",
                    arrayOf<Any>(k, r.art, r.name, r.ordner, r.datum, r.b, r.h, r.groesse, r.dauer, r.mime, r.hash))
        }
        einlesen()
    }
    private fun einlesen() {
        val l = ArrayList<Medium>()
        Lager.db.rawQuery("SELECT nr, ding, art, name, ordner, datum, b, h, groesse, dauer, mime, hash FROM online ORDER BY datum DESC, nr DESC", null).use { c -> while (c.moveToNext()) { val h = c.getString(11)
            l += Medium(AB - c.getLong(0), c.getInt(2), Uri.EMPTY, c.getString(3), c.getString(4), c.getLong(5), c.getInt(6), c.getInt(7), c.getLong(8), c.getLong(9), c.getString(10), h.hashCode().toLong(), online = Teil(c.getString(1), h, c.getString(4))) } }
        alle = l; geladen = true
    }
    /** Inhalt (Prüfsumme und Größe) → Datei auf dem Handy, soweit schon verglichen */
    private fun handy(): Map<String, Long> { val n = Lager.nachId; val r = HashMap<String, Long>()
        Lager.db.rawQuery("SELECT id, groesse, geaendert, hash FROM wolke", null).use { while (it.moveToNext()) { val m = n[it.getLong(0)] ?: continue; if (m.groesse == it.getLong(1) && m.geaendert == it.getLong(2)) r[it.getString(3) + "|" + m.groesse] = m.id } }; return r }
    /** Hintergrund-Thread */
    fun zeigen(nur: Boolean): List<Medium> { if (!geladen) einlesen(); var a = alle; if (a.isEmpty()) return a; val h = handy(); val weg = Sicht.versteckt; if (weg.isNotEmpty()) { val aus = h.filterValues { it in weg }.keys; if (aus.isNotEmpty()) a = a.filter { it.online!!.hash + "|" + it.groesse !in aus } }   // was am Handy für sich bleibt, taucht auch hier nicht auf
        if (!nur) return a; return a.filter { it.online!!.hash + "|" + it.groesse !in h } }
    /** dieselbe Datei auf dem Handy. Hintergrund-Thread */
    fun aufHandy(m: Medium): Medium? = handy()[m.online!!.hash + "|" + m.groesse]?.let { Lager.nachId[it] }
    fun vergessen(c: Context) { alle = emptyList(); geladen = true; val app = c.applicationContext; Lager.io.execute { runCatching { Lager.db.execSQL("DELETE FROM online") }; File(app.cacheDir, "online").deleteRecursively(); alle = emptyList(); Lager.neu() } }
    fun leeren(c: Context) = Lager.io.execute { File(c.applicationContext.cacheDir, "online").deleteRecursively() }
    /** Beim Öffnen des Reiters: höchstens alle zehn Minuten nachsehen, ob sich in OneDrive etwas geändert hat */
    fun auffrischen(c: Context) { if (Wolke.angemeldet(c) && !Wolke.laeuft && Lager.geladen && (System.currentTimeMillis() - Wolke.zuletzt(c) > 600_000 || !Wolke.gelesen(c)) && System.currentTimeMillis() - versucht > 60_000) { versucht = System.currentTimeMillis(); Wolke.abgleichen(c, {}, {}) } }
    private var versucht = 0L

    // ---------- Vorschaubilder und Zwischenspeicher ----------
    private fun ordner(art: String) = File(Lager.ctx.cacheDir, "online/$art")
    private fun marke(m: Medium) = Uri.encode(m.online!!.ding).replace('%', '_') + "_" + java.lang.Long.toHexString(m.geaendert and 0xFFFFFFFFL)
    private fun pfad(m: Medium) = "/me/drive/items/" + Uri.encode(m.online!!.ding, "!")
    private val KANTE = intArrayOf(400, 800, 1600); @Volatile private var eigeneGroesse = true; private var geschrieben = 0
    /** Hintergrund-Thread. Wirft bei fehlendem Netz [Wolke.Fehler], bei fehlender Vorschau [Wolke.Fehlt]. */
    fun vorschau(m: Medium, px: Int): Bitmap? {
        val k = KANTE.firstOrNull { it >= px } ?: KANTE.last(); val f = File(ordner("klein"), marke(m) + "_$k")
        if (f.isFile) f.setLastModified(System.currentTimeMillis()) else holeKlein(m, k, f)
        return runCatching { lies(f, px) }.getOrElse { f.delete(); throw it }
    }
    private fun holeKlein(m: Medium, k: Int, f: File) {
        val c = Lager.ctx
        // Zuerst die passende Größe; kennt OneDrive sie für diese Datei nicht, das fertige große Vorschaubild
        if (eigeneGroesse) try { Wolke.laden(c, pfad(m) + "/thumbnails/0/c${k}x$k/content", f); platz(); return } catch (e: Wolke.Fehlt) { if (e.code == 400) eigeneGroesse = false }
        Wolke.laden(c, pfad(m) + "/thumbnails/0/large/content", f); platz()
    }
    private fun lies(f: File, px: Int): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, i, _ -> val v = px.toFloat() / maxOf(i.size.width, i.size.height); if (v < 1) d.setTargetSize(maxOf(1, (i.size.width * v).toInt()), maxOf(1, (i.size.height * v).toInt())) }
    /** Hält den Zwischenspeicher klein: das am längsten nicht Gesehene fliegt zuerst raus */
    @Synchronized private fun platz(sofort: Boolean = false) {
        if (!sofort && ++geschrieben % 60 != 0) return
        for ((art, grenze) in listOf("klein" to (300L shl 20), "voll" to (600L shl 20))) { val l = ordner(art).walkTopDown().filter { it.isFile }.toList(); var s = l.sumOf { it.length() }; if (s <= grenze) continue
            for (f in l.sortedBy { it.lastModified() }) { if (s <= grenze * 3 / 4 || System.currentTimeMillis() - f.lastModified() < 600_000) break; s -= f.length(); f.delete(); if (art == "voll") f.parentFile?.delete() } }
    }

    // ---------- Ganze Dateien ----------
    /** Anteil des gerade geladenen Bildes, für den Balken im Vollbild */
    val fort = ConcurrentHashMap<Long, Float>()
    private fun vollDatei(m: Medium) = File(File(ordner("voll"), marke(m)), m.name.replace('/', '_'))
    fun schonDa(m: Medium) = vollDatei(m).isFile
    private val schloesser = ConcurrentHashMap<Long, Any>()
    /** Die unveränderte Datei aus OneDrive, im Zwischenspeicher. Hintergrund-Thread */
    fun voll(m: Medium, ab: () -> Boolean = { false }, stand: (Long) -> Unit = {}): File = synchronized(schloesser.getOrPut(m.id) { Any() }) {
        val f = vollDatei(m); if (f.isFile) { f.setLastModified(System.currentTimeMillis()); return@synchronized f }
        if (Lager.ctx.cacheDir.usableSpace < m.groesse + (100L shl 20)) throw Wolke.Fehler("Auf dem Handy ist nicht genug Platz.")
        try { Wolke.laden(Lager.ctx, pfad(m) + "/content", f, ab) { n -> if (m.groesse > 0) fort[m.id] = (n.toFloat() / m.groesse).coerceIn(0f, 1f); stand(n) } } catch (e: Wolke.Fehlt) { throw Wolke.Fehler("Diese Datei gibt es in OneDrive nicht mehr.") } finally { fort.remove(m.id) }
        platz(true); f
    }
    /** Kurzzeit-Adresse zum Abspielen, ohne die ganze Datei zu laden. Hintergrund-Thread. Nie anzeigen oder protokollieren. */
    fun strom(m: Medium): Wolke.Ziel { val f = vollDatei(m); return if (f.isFile) Wolke.Ziel(f.path, null) else try { Wolke.adresse(Lager.ctx, pfad(m) + "/content") } catch (e: Wolke.Fehlt) { throw Wolke.Fehler("Dieses Video gibt es in OneDrive nicht mehr.") } }

    // ---------- Mobile Daten ----------
    fun darfFunk(c: Context) = Einst.an(c, "online_funk", false)
    /** Größeres über mobile Daten nur, wenn der Nutzer es erlaubt */
    fun mitFunk(a: MainActivity, bytes: Long, was: String, ab: Long = 25L shl 20, tun: () -> Unit) {
        if (bytes < ab || !Wolke.gemessen(a) || darfFunk(a)) { tun(); return }
        Blatt(a).titel("Über mobile Daten laden?", "Du bist gerade nicht im WLAN. $was hat ${bytes(bytes)}.").zeile(R.drawable.ic_holen, "Dieses Mal laden") { tun() }
            .zeile(R.drawable.ic_haken, "Immer laden", "Lässt sich im Menü des Reiters wieder ausschalten") { Einst.setze(a, "online_funk", true); tun() }.zeigen()
    }

    // ---------- Aufs Handy holen, teilen, Einzelheiten ----------
    /** Legt unveränderte Kopien unter „Pictures/OneDrive“ ab. [danach] bekommt die neue (oder schon vorhandene) Datei, nur bei einem einzelnen Bild. */
    fun holen(a: MainActivity, l: List<Medium>, danach: ((Medium) -> Unit)? = null) {
        if (l.isEmpty()) return
        Lager.io.execute { val da = l.associateWith { aufHandy(it) }; val fehlt = l.filter { da[it] == null }
            haupt.post { if (a.isDestroyed) return@post
                if (fehlt.isEmpty()) { val x = da[l[0]]!!; if (danach != null) danach(x) else Fertig.zeigen(a, if (l.size == 1) "Liegt schon auf dem Handy." else "Alle liegen schon auf dem Handy.", l.mapNotNull { da[it]?.id }); return@post }
                mitFunk(a, fehlt.sumOf { it.groesse }, if (fehlt.size == 1) "Die Datei" else "Die Auswahl") { starten(a, fehlt, danach) } } }
    }
    private fun starten(a: MainActivity, l: List<Medium>, danach: ((Medium) -> Unit)?) {
        a.notizRecht(); val app = a.applicationContext
        val ok = Arbeit.start(a, "Aus OneDrive holen", Arbeit.DATEN) { melde, ab ->
            val gesamt = l.sumOf { it.groesse }.coerceAtLeast(1); var vorbei = 0L; val neu = ArrayList<Long>(); val hash = HashMap<Long, String>(); var schlecht = 0; var grund = ""
            for ((i, m) in l.withIndex()) {
                if (ab()) break; val kopf = if (l.size == 1) m.name else "${i + 1} von ${l.size}: ${m.name}"; melde(kopf, vorbei.toFloat() / gesamt)
                try { val f = voll(m, ab) { n -> melde(kopf, (vorbei + n).toFloat() / gesamt) }; val echt = m.online!!.hash.isEmpty() || (f.length() == m.groesse && QuickXor().let { q -> f.inputStream().use { s -> val b = ByteArray(1 shl 17); while (true) { val k = s.read(b); if (k < 0) break; q.update(b, 0, k) } }; q.base64() == m.online.hash })
                    val id = ablegen(app, f, m); neu += id; if (echt && m.online.hash.isNotEmpty()) hash[id] = m.online.hash
                } catch (e: InterruptedException) { break } catch (e: Exception) { schlecht++; grund = (e as? Wolke.Fehler)?.message ?: "Eine Datei ließ sich nicht speichern."; android.util.Log.w("piks", "Holen ${m.name}: ${e.message}") }
                vorbei += m.groesse
            }
            // Der Bestand muss die neuen Dateien kennen, bevor sie als „schon auf dem Handy“ gelten
            val warte = java.util.concurrent.CountDownLatch(1); Lager.laden { warte.countDown() }; warte.await(20, java.util.concurrent.TimeUnit.SECONDS)
            hash.forEach { (id, h) -> Lager.nachId[id]?.let { Wolke.geholt(app, it, h) } }; Lager.neu(); Arbeit.ergebnis = neu
            if (danach != null && neu.size == 1) haupt.post { Lager.nachId[neu[0]]?.let { if (!a.isDestroyed) danach(it) } }
            if (neu.isEmpty() && schlecht > 0) throw Arbeit.Grund(grund)
            (if (neu.size == 1) "Auf dem Handy, unverändert in voller Qualität" else if (neu.isEmpty()) "Abgebrochen" else "${zahl(neu.size)} Dateien aufs Handy geholt") + (if (schlecht > 0) ". ${if (schlecht == 1) "Eine ging" else "${zahl(schlecht)} gingen"} nicht: $grund" else if (neu.isNotEmpty() && ab()) ". Abgebrochen" else "")
        }
        Meldung.zeigen(a, if (ok) "Wird aus OneDrive geholt …" else "Piks ist gerade noch mit etwas anderem beschäftigt. Bitte kurz warten.", if (ok) "Stopp" else null, if (ok) 60000 else 4000) { if (ok) Arbeit.abbrechen() }
    }
    private fun ablegen(c: Context, f: File, m: Medium): Long {
        val cr = c.contentResolver; val basis = if (m.art == VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val u = cr.insert(basis, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, m.name); if (m.mime.startsWith("image/") || m.mime.startsWith("video/")) put(MediaStore.MediaColumns.MIME_TYPE, m.mime); put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/OneDrive"); if (m.datum > 0) put(MediaStore.MediaColumns.DATE_TAKEN, m.datum); put(MediaStore.MediaColumns.IS_PENDING, 1) }) ?: throw Wolke.Fehler("Auf dem Handy ist kein Platz.")
        try { cr.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o, 1 shl 17) } }; cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { cr.delete(u, null, null); throw e }
        val id = android.content.ContentUris.parseId(u)
        // Steht das Aufnahmedatum nicht in der Datei, gilt das aus OneDrive, sonst landete das Bild unter „Heute“
        val steht = if (m.art == VIDEO) runCatching { val r = android.media.MediaMetadataRetriever(); try { r.setDataSource(f.path); r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DATE)?.let { !it.startsWith("1904") && !it.startsWith("1970") } ?: false } finally { r.release() } }.getOrDefault(false)
            else runCatching { android.media.ExifInterface(f.path).getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL) != null }.getOrDefault(false)
        if (!steht && m.datum > 0) Lager.datumMerken(id, m.datum)
        return id
    }
    fun teilen(a: MainActivity, l: List<Medium>) {
        if (l.isEmpty()) return
        mitFunk(a, l.filter { !schonDa(it) }.sumOf { it.groesse }, if (l.size == 1) "Die Datei" else "Die Auswahl") {
            var ab = false; val schild = Runnable { Meldung.zeigen(a, "Wird aus OneDrive geladen …", "Abbrechen", 600000) { ab = true } }; haupt.postDelayed(schild, 250)
            Thread {
                val e = runCatching { l.map { m -> val h = aufHandy(m); if (h != null) h else { val f = voll(m, { ab }); Medium(m.id, m.art, Uri.fromFile(f), m.name, "", m.datum, m.breite, m.hoehe, f.length(), m.dauer, m.mime, m.geaendert, f) } } }
                haupt.post { haupt.removeCallbacks(schild); if (a.isDestroyed) return@post; val x = e.exceptionOrNull()
                    if (ab) Meldung.zeigen(a, "Abgebrochen", ms = 1500) else if (x != null) Meldung.zeigen(a, (x as? Wolke.Fehler)?.message ?: "Das ließ sich nicht laden.") else { Meldung.zeigen(a, "Geladen", ms = 800); Aktionen.teilen(a, e.getOrThrow()) } }
            }.start()
        }
    }
    fun details(a: MainActivity, m: Medium) = Lager.io.execute {
        val h = aufHandy(m); haupt.post { if (a.isDestroyed) return@post
            val b = Blatt(a).titel(Tag.voll(m.datum), m.name)
            b.dazu(a.zeile(R.drawable.ic_bild, if (m.breite > 0) "${m.breite} × ${m.hoehe}" else if (m.art == VIDEO) "Video" else "Bild", listOf(bytes(m.groesse), if (m.art == VIDEO && m.dauer > 0) dauer(m.dauer) else "").filter { it.isNotEmpty() }.joinToString(", ")))
            b.dazu(a.zeile(R.drawable.ic_wolke, m.online!!.ordner.replace("/", " / ").ifEmpty { "Oberste Ebene" }, "Ordner in OneDrive"))
            if (h != null) b.zeile(R.drawable.ic_handy, "Liegt auch auf dem Handy", "Dort öffnen") { val v = Betrachter(a, { Lager.alle }, h); a.schichtAuf(v); v.auf(null) } else b.dazu(a.zeile(R.drawable.ic_handy, "Nicht auf dem Handy"))
            b.zeigen() }
    }
}

/** Zeile über dem OneDrive-Raster: verbinden bzw. „Nur online | Alles“ und der Monat, den man gerade sieht */
class OnlineLeiste(c: Context, private val gewechselt: () -> Unit) : LinearLayout(c) {
    private val monat = c.text("", 14f, Stil.MATT).apply { gravity = Gravity.END }; private val wort = c.text("", 14.5f, Stil.MATT); private val tasten = LinearLayout(c); private var art = -1
    val nur get() = Einst.an(context, "online_nur", true)
    init { orientation = VERTICAL; bauen() }
    fun monat(s: String) { if (monat.text != s) monat.text = s }
    private fun bauen() {
        val c = context; val n = if (Wolke.angemeldet(c)) 1 else 0; if (n == art) { faerben(); return }; art = n; removeAllViews(); tasten.removeAllViews()
        if (n == 0) {
            addView(c.text("Hier siehst du alle Bilder und Videos aus deinem OneDrive, auch die, die nicht mehr auf dem Handy sind. Piks liest dort nur.", 15.5f, Stil.MATT).apply { setPadding(dp(20), dp(6), dp(20), dp(14)); setLineSpacing(0f, 1.2f) })
            addView(c.knopf("Mit OneDrive verbinden", true) { c.act.schichtAuf(WolkeSeite(c)) }, lin(VOLL, dp(54)).apply { setMargins(dp(20), 0, dp(20), dp(10)) }); return
        }
        tasten.gravity = Gravity.CENTER_VERTICAL; tasten.setPadding(dp(16), 0, dp(20), dp(8))
        for ((i, w) in listOf("Nur online", "Alles").withIndex()) tasten.addView(c.text(w, 15f, Stil.MATT, 600).apply { gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(16), 0, dp(16), 0); setOnClickListener { if (nur != (i == 0)) { Einst.setze(c, "online_nur", i == 0); faerben(); gewechselt() } } }, lin(INHALT, dp(44)).apply { marginEnd = dp(8) })
        tasten.addView(monat, lin(0, INHALT, 1f)); addView(tasten, lin()); wort.setPadding(dp(20), 0, dp(20), dp(8)); addView(wort, lin()); faerben()
    }
    private fun faerben() { if (art != 1) return; for (i in 0..1) (tasten.getChildAt(i) as android.widget.TextView).apply { val an = nur == (i == 0); isSelected = an; setTextColor(if (an) Stil.GOLD else Stil.MATT); contentDescription = text.toString() + if (an) ", gewählt" else ""
        background = welle(form = android.graphics.drawable.GradientDrawable().apply { setColor(if (an) Stil.GOLD_TON else 0); setStroke(maxOf(1, dp(1)), if (an) Stil.GOLD_DUNKEL else Stil.LINIE) }) } }
    private val takt = Runnable { stand() }
    /** Während OneDrive gelesen wird, steht hier, wie weit es ist */
    fun stand() { bauen(); removeCallbacks(takt); if (art != 1) return; val l = Wolke.laeuft; val erst = !Wolke.gelesen(context); val t = if (l && (erst || Online.alle.isEmpty())) Wolke.status.ifEmpty { "OneDrive wird gelesen …" } else if (l) "Schaut nach Neuem …" else ""
        if (wort.text != t) wort.text = t; wort.visibility = if (t.isEmpty()) GONE else VISIBLE; if (l && isAttachedToWindow) postDelayed(takt, 700) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); stand() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(takt) }
}
