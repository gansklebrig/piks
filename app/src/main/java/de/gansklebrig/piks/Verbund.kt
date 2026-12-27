package de.gansklebrig.piks

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.Gravity
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/**
 * Verbindung zum eigenen PC im WLAN (Leitung: [Draht], Abgleich rechnet der PC mit [Einklang]).
 * Das Handy hört nur zu, solange Piks offen ist oder etwas übertragen wird, und nur wenn ein PC gekoppelt ist oder gerade wird.
 * Herausgegeben werden Dateien nur, wenn sie der Nutzer zum Senden ausgewählt hat. Der Tresor kommt hier nirgends vor.
 */
object Verbund {
    private const val NAME = "piks_verbund"; private const val FRIST = 5 * 60_000L
    private lateinit var app: Context; private var stelle: Draht.Stelle? = null; private var offen = false
    val hoerer = CopyOnWriteArrayList<() -> Unit>()
    @Volatile var code = ""; private set; @Volatile private var codeBis = 0L; @Volatile private var versuche = 0
    /** Letztes Lebenszeichen vom PC */
    @Volatile var kontakt = 0L; private set; @Volatile private var fassung = 1L; @Volatile private var fragen = 0; @Volatile var fehler = ""; private set
    val verbunden get() = System.currentTimeMillis() - kontakt < 25_000
    val offeneFragen get() = fragen

    private fun p(c: Context) = c.applicationContext.getSharedPreferences("verbund", Context.MODE_PRIVATE)
    fun gekoppelt(c: Context) = p(c).getString("schein", "")!!.isNotEmpty()
    fun pc(c: Context) = p(c).getString("pc", "PC")!!
    fun zuletzt(c: Context) = p(c).getLong("abgleich", 0)
    private fun melden() = haupt.post { hoerer.forEach { it() } }

    // ---------- Zuhören ----------
    /** Piks ist zu sehen */
    fun auf(c: Context) { app = c.applicationContext; offen = true; stellen() }
    /** Piks ist weg; was gerade übertragen wird, läuft zu Ende */
    fun zu() { offen = false; codeWeg(); stellen() }
    private fun soll() = (offen && (gekoppelt(app) || koppelt())) || (gekoppelt(app) && laeuft)
    fun stellen() { if (!::app.isInitialized) return; Thread({ synchronized(this) { val s = stelle
        if (soll() && s == null) try { stelle = Draht.Stelle(tls(), Draht.PORT, ::antworten); fehler = "" } catch (e: Exception) { android.util.Log.w("piks", "Verbund", e); fehler = "Piks kann im WLAN gerade nicht zuhören. Schließe Piks und öffne es neu." }
        else if (!soll() && s != null) { s.zu(); stelle = null; kontakt = 0 } }; melden() }, "verbund").start() }
    /** Etwas außerhalb des Bestands hat sich geändert (Profile): Der PC fragt gleich nach */
    fun geaendert() { fassung++ }
    private val neues = { fassung++; Unit }.also { Lager.hoerer += it }

    private fun lade() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    /** Eigenes Zertifikat, der Schlüssel verlässt den Sicherheitsspeicher des Handys nie */
    private fun tls(): SSLContext {
        if (!lade().containsAlias(NAME)) KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512).build()) }.generateKeyPair()
        val k = lade(); val schluessel = k.getKey(NAME, null) as PrivateKey; val z = k.getCertificate(NAME) as X509Certificate
        val m = object : X509ExtendedKeyManager() {
            override fun chooseServerAlias(t: String?, i: Array<out Principal>?, s: Socket?) = if (t == null || t.startsWith("EC")) NAME else null
            override fun chooseEngineServerAlias(t: String?, i: Array<out Principal>?, e: SSLEngine?) = chooseServerAlias(t, i, null)
            override fun getServerAliases(t: String?, i: Array<out Principal>?) = arrayOf(NAME); override fun getClientAliases(t: String?, i: Array<out Principal>?): Array<String>? = null
            override fun chooseClientAlias(t: Array<out String>?, i: Array<out Principal>?, s: Socket?): String? = null
            override fun getCertificateChain(a: String?) = arrayOf(z); override fun getPrivateKey(a: String?) = schluessel
        }
        return SSLContext.getInstance("TLS").apply { init(arrayOf(m), null, null) }
    }
    private fun abdruck() = Draht.sha((lade().getCertificate(NAME) as X509Certificate).encoded)

    // ---------- Koppeln ----------
    private fun koppelt() = code.isNotEmpty() && System.currentTimeMillis() < codeBis
    fun codeNeu(c: Context) { app = c.applicationContext; code = Draht.code(); codeBis = System.currentTimeMillis() + FRIST; versuche = 0; stellen() }
    fun codeRest() = maxOf(0, codeBis - System.currentTimeMillis())
    fun codeWeg() { code = ""; codeBis = 0 }
    fun trennen(c: Context) { p(c).edit().clear().apply(); haupt.post { schlange = null }; kontakt = 0; fragen = 0; synchronized(this) { stelle?.zu(); stelle = null }; stellen() }

    // ---------- Antworten ----------
    private fun ja(vararg p: Pair<String, Any?>) = Draht.Antwort(JSONObject().put("ok", true).apply { p.forEach { put(it.first, it.second) } }.toString())
    private fun nein(s: String) = Draht.Antwort(JSONObject().put("ok", false).put("grund", s).toString())
    private fun antworten(g: Draht.Gast, n: Draht.Nachricht): Draht.Antwort {
        val j = try { JSONObject(n.kopf) } catch (e: Exception) { return nein("form") }; val was = j.optString("was")
        if (!g.darf) return when (was) { "koppeln" -> koppeln(j); "hallo" -> { val s = p(app).getString("schein", "")!!; g.darf = s.isNotEmpty() && Draht.gleich(Draht.sha(j.optString("schein")), s); if (g.darf) { gesehen(); ja("name" to Build.MODEL) } else nein("fremd") }; else -> nein("fremd") }
        gesehen()
        return try { when (was) {
            "stand" -> { val bis = System.currentTimeMillis() + j.optLong("warte").coerceIn(0, 20_000); val seit = j.optLong("seit"); while (fassung == seit && liste().isEmpty() && System.currentTimeMillis() < bis) Thread.sleep(150); gesehen(); ja("fassung" to fassung, "wartet" to liste().size) }
            "daten" -> daten(); "setzen" -> { setzen(j); ja("fassung" to fassung) }
            "liste" -> ja("l" to JSONArray().apply { for (m in liste()) put(JSONObject().put("id", m.id).put("name", m.name).put("groesse", m.groesse).put("datum", m.datum)) })
            "holen" -> holen(j); "summe" -> gewaehlt(j)?.let { m -> ja("sha" to summe(Exif.original(app, m))) } ?: nein("weg"); "geholt" -> { geholt(j.optLong("id"), j.optString("fehlt")); ja() }
            "wieweit" -> wieweit(j); "bringen" -> bringen(j, n); "gebracht" -> gebracht(j)
            "tschuess" -> { trennen(app); ja() }; else -> nein("unbekannt") } }
        catch (e: java.io.IOException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Verbund $was", e); nein("fehler") }
    }
    private fun gesehen() { val neu = !verbunden; kontakt = System.currentTimeMillis(); if (neu) melden() }
    private fun koppeln(j: JSONObject): Draht.Antwort {
        val c = synchronized(this) { if (!koppelt()) return nein("kein Code"); if (++versuche > 10) { codeWeg(); melden(); return nein("zu oft") }; code }; val e = j.optString("einmal"); if (e.length < 16) return nein("form"); val ab = abdruck()
        if (!Draht.gleich(j.optString("beweis"), Draht.beweis(c, e, "pc", ab))) return nein("Code")
        val schein = Draht.zufall(32); p(app).edit().clear().putString("schein", Draht.sha(schein)).putString("pc", j.optString("name").take(40).ifBlank { "PC" }).commit(); haupt.post { schlange = null }; codeWeg(); kontakt = System.currentTimeMillis(); melden()
        return ja("beweis" to Draht.beweis(c, e, "handy", ab), "schein" to schein, "name" to Build.MODEL)
    }

    // ---------- Abgleich: das Handy nennt seinen Stand und übernimmt, was der PC ausgerechnet hat ----------
    private fun meine() = Lager.nachId.values.filter { it.art != AUDIO && it.groesse > 0 }
    private fun <T> imLager(f: () -> T): T = Lager.io.submit(java.util.concurrent.Callable { f() }).get()
    private fun daten(): Draht.Antwort = imLager {
        val l = meine(); val k = LinkedHashMap<String, Int>(); val nr = HashMap<Long, Int>(); for (m in l) nr[m.id] = k.getOrPut(Draht.kennung(m.name, m.groesse)) { k.size }
        fun nrn(ids: Collection<Long>) = JSONArray(ids.mapNotNull { nr[it] }.distinct())
        val db = Lager.db
        val al = JSONObject(); for (a in Lager.alben) if (a.regel == null) al.put(a.name.trim(), nrn(Lager.albumInhalt[a.id] ?: emptyList()))
        val mo = JSONObject(); db.rawQuery("SELECT medium, zeit, art, aufdrop, wo FROM moment", null).use { while (it.moveToNext()) { val n = nr[it.getLong(0)] ?: continue; val f = mo.optJSONArray("$n") ?: JSONArray().also { x -> mo.put("$n", x) }; f.put("${it.getLong(1)},${it.getInt(2)},${it.getInt(3)},${it.getInt(4)}") } }
        val summe = HashMap<Long, FloatArray>(); val zahl = HashMap<Long, Int>(); db.rawQuery("SELECT person, vek FROM gesicht WHERE person IS NOT NULL", null).use { while (it.moveToNext()) { val q = it.getLong(0); val v = Naehe.floats(it.getBlob(1)); val s = summe[q]; if (s == null) summe[q] = v.copyOf() else if (s.size == v.size) for (i in v.indices) s[i] += v[i]; zahl.merge(q, 1, Int::plus) } }
        val pe = JSONArray(); db.rawQuery("SELECT id, name, weg FROM person", null).use { while (it.moveToNext()) { val id = it.getLong(0); val z = zahl[id] ?: continue; val n = it.getString(1) ?: ""; if (z >= 2 || n.isNotEmpty()) pe.put(JSONObject().put("id", id).put("name", n).put("weg", it.getInt(2) != 0).put("n", z).put("m", Base64.encodeToString(Naehe.bytes(summe[id]!!.let { v -> val f = 1f / z; FloatArray(v.size) { i -> v[i] * f } }), Base64.NO_WRAP))) } }
        ja("k" to JSONArray(k.keys.toList()), "fav" to nrn(Lager.fav.toList()), "alben" to al, "momente" to mo, "personen" to pe, "profile" to Profile.fuerPc(app))
    }
    private fun worte(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }
    private fun setzen(j: JSONObject) {
        val nach = HashMap<String, MutableList<Long>>(); meine().forEach { nach.getOrPut(Draht.kennung(it.name, it.groesse)) { ArrayList() } += it.id }; fun ids(a: JSONArray?) = worte(a).flatMap { nach[it] ?: emptyList() }
        ids(j.optJSONArray("favAn")).let { if (it.isNotEmpty()) Lager.favorit(it, true) }; ids(j.optJSONArray("favAus")).let { if (it.isNotEmpty()) Lager.favorit(it, false) }
        j.optJSONObject("albenDazu")?.let { o -> for (n in o.keys()) { val l = ids(o.getJSONArray(n)); if (l.isEmpty()) continue; val a = Lager.alben.firstOrNull { it.regel == null && it.name.trim() == n }; if (a != null) Lager.insAlbum(a.id, l) else Lager.albumNeu(n, null, l) } }
        j.optJSONObject("albenWeg")?.let { o -> for (n in o.keys()) Lager.alben.firstOrNull { it.regel == null && it.name.trim() == n }?.let { a -> Lager.ausAlbum(a.id, ids(o.getJSONArray(n))) } }
        val mo = j.optJSONObject("momente"); if (mo != null && mo.length() > 0) { val fertig = java.util.concurrent.CountDownLatch(1); haupt.post { runCatching { for (k in mo.keys()) for (id in nach[k] ?: continue) Momente.setzen(id, worte(mo.getJSONArray(k)).map { val t = it.split(','); AutoSchnitt.Moment(t[0].toLong(), t[1].toInt(), t[2] == "1", t[3].toInt()) }) }; fertig.countDown() }; fertig.await(20, java.util.concurrent.TimeUnit.SECONDS) }
        j.optJSONObject("namen")?.let { o -> for (k in o.keys()) nennen(k.toLong(), o.getString(k).trim().take(60)) }
        j.optJSONArray("profile")?.let { if (it.length() > 0) Profile.nimm(app, it) }; fragen = j.optInt("fragen"); imLager { }; p(app).edit().putLong("abgleich", System.currentTimeMillis()).apply(); melden()
    }
    /** Heißt schon jemand so, sind es dieselben: Die Gesichter kommen zusammen */
    private fun nennen(id: Long, n: String) { if (n.isEmpty()) return; val gleich = imLager { Lager.db.rawQuery("SELECT id FROM person WHERE id<>? AND weg=0 AND lower(name)=lower(?)", arrayOf("$id", n)).use { if (it.moveToFirst()) it.getLong(0) else null } }; if (gleich != null) Analyse.personZusammen(gleich, id) else Analyse.personName(id, n); imLager { } }

    // ---------- An den PC ----------
    /** Was zum PC soll, in dieser Reihenfolge; bleibt gemerkt, bis es dort ist */
    @Volatile private var schlange: List<Long>? = null
    private fun ids(): List<Long> = schlange ?: (p(app).getString("schlange", "")!!.split(',').mapNotNull { it.toLongOrNull() }).also { schlange = it }
    private fun merken(l: List<Long>) { schlange = l; p(app).edit().putString("schlange", l.joinToString(",")).apply(); fassung++ }
    fun liste(): List<Medium> = if (!::app.isInitialized) emptyList() else ids().mapNotNull { Lager.nachId[it] }
    private fun gewaehlt(j: JSONObject) = j.optLong("id").let { id -> if (id in ids()) Lager.nachId[id] else null }
    @Volatile private var laeuft = false; @Volatile private var geschickt = 0L; @Volatile private var fertigZahl = 0; @Volatile private var jetzt = ""; @Volatile private var schon = 0L; @Volatile private var schiefes = 0
    fun senden(a: MainActivity, l: List<Medium>) {
        app = a.applicationContext; if (!gekoppelt(a)) { a.schichtAuf(PcSeite(a)); return }; val neu = l.filter { it.art != AUDIO && it.id > 0 && it.datei == null }.map { it.id }; if (neu.isEmpty()) return
        synchronized(this) { merken((ids() + neu).distinct()) }; a.notizRecht(); if (!schicken()) { if (laeuft) Meldung.zeigen(a, "Kommt gleich mit dazu.") else Meldung.zeigen(a, "Piks ist gerade noch mit etwas anderem beschäftigt. Danach geht es an den PC.") }
    }
    /** Hält Piks wach, solange der PC holt */
    fun schicken(): Boolean {
        if (laeuft || liste().isEmpty()) return false; geschickt = 0; fertigZahl = 0; schiefes = 0; jetzt = ""; schon = 0
        laeuft = true; val g = Arbeit.start(app, "An den PC senden", Arbeit.DATEN) { melde, ab -> try { val anfang = System.currentTimeMillis(); while (true) { val rest = liste(); if (rest.isEmpty()) break; if (ab()) { synchronized(this) { merken(emptyList()) }; throw InterruptedException() }
                val da = verbunden; if (!da && System.currentTimeMillis() - maxOf(anfang, kontakt) > 3 * 60_000) throw Arbeit.Grund("Der PC hat sich nicht gemeldet. Öffne Piks am PC im selben WLAN, dann geht es weiter, sobald du Piks auch hier öffnest.")
                val gesamt = geschickt + rest.sumOf { it.groesse }; melde(if (!da) "Wartet auf den PC. Öffne dort Piks." else if (jetzt.isEmpty()) "${zahl(rest.size)} warten" else "$jetzt, noch ${zahl(rest.size)}", if (!da || gesamt <= 0) -1f else ((geschickt + schon).toFloat() / gesamt).coerceIn(0f, 1f)); Thread.sleep(300) }
            if (fertigZahl == 0 && schiefes > 0) throw Arbeit.Grund("Der PC konnte ${if (schiefes == 1) "die Datei" else "die Dateien"} nicht speichern. Ist dort genug Platz?")
            (if (fertigZahl == 1) "Eine Datei ist" else "${zahl(fertigZahl)} Dateien sind") + " am PC angekommen" + (if (schiefes > 0) ", ${zahl(schiefes)} nicht." else ".") } finally { laeuft = false; stellen() } }
        if (!g) laeuft = false; stellen(); return g
    }
    private fun holen(j: JSONObject): Draht.Antwort { val m = gewaehlt(j) ?: return nein("weg"); val u = Exif.original(app, m); val f = app.contentResolver.openAssetFileDescriptor(u, "r") ?: return nein("weg"); val lang = f.length.takeIf { it >= 0 } ?: m.groesse; val ab = j.optLong("ab").coerceIn(0, lang); val e = f.createInputStream(); if (ab > 0) try { e.channel.position(f.startOffset + ab) } catch (x: Exception) { e.close(); throw x }
        jetzt = m.name; schon = ab
        val z = object : java.io.FilterInputStream(e) { override fun read(b: ByteArray, o: Int, l: Int): Int { val n = super.read(b, o, l); if (n > 0) { schon += n; kontakt = System.currentTimeMillis() }; return n }; override fun close() { super.close(); f.close() } }
        return Draht.Antwort(JSONObject().put("ok", true).put("gesamt", lang).toString(), lang - ab, z) }
    private fun geholt(id: Long, fehlt: String) { val m = Lager.nachId[id]; synchronized(this) { val l = ids(); if (id !in l) return; if (fehlt.isEmpty()) { fertigZahl++; geschickt += m?.groesse ?: 0 } else { schiefes++; android.util.Log.w("piks", "PC: $fehlt") }; schon = 0; jetzt = ""; merken(l - id) } }
    private fun summe(u: Uri): String { val d = MessageDigest.getInstance("SHA-256"); app.contentResolver.openInputStream(u)!!.use { e -> val b = ByteArray(1 shl 17); while (true) { val n = e.read(b); if (n < 0) break; d.update(b, 0, n); kontakt = System.currentTimeMillis() } }; return Draht.hex(d.digest()) }

    // ---------- Vom PC ----------
    @Volatile private var bringt = 0L; @Volatile private var bringtText = ""; @Volatile private var bringtAnteil = -1f; private val angekommen = CopyOnWriteArrayList<Long>()
    private fun ordner(video: Boolean) = if (video) "Movies/Piks" else "Pictures/Piks"
    private fun teil(kennung: String): Uri? = p(app).getString("teil_" + Draht.sha(kennung).take(24), null)?.let { Uri.parse(it) }?.takeIf { u -> runCatching { app.contentResolver.openFileDescriptor(u, "r")!!.close(); true }.getOrDefault(false) }
    private fun wieweit(j: JSONObject): Draht.Antwort { val n = Draht.name(j.getString("name")); val g = j.getLong("groesse"); val k = Draht.kennung(n, g); val da = meine().firstOrNull { Draht.kennung(it.name, it.groesse) == k }
        if (da != null && summe(Exif.original(app, da)) == j.optString("sha")) return ja("da" to true)
        val u = teil(k); return ja("da" to false, "hat" to (u?.let { x -> app.contentResolver.openFileDescriptor(x, "r")!!.use { it.statSize } } ?: 0L).let { if (it > g) 0L else it }) }
    private fun bringen(j: JSONObject, n: Draht.Nachricht): Draht.Antwort {
        val name = Draht.name(j.getString("name")); val g = j.getLong("groesse"); val ab = j.optLong("ab"); val k = Draht.kennung(name, g); val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: ""; val video = mime.startsWith("video/"); if (!video && !mime.startsWith("image/")) return nein("art")
        if (g <= 0 || ab < 0 || ab + n.laenge > g) return nein("form"); if (android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path).availableBytes < g - ab + 100_000_000L) return nein("platz")
        val cr = app.contentResolver; val u = teil(k) ?: (cr.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, ordner(video)); j.optLong("datum").let { if (it > 0) put(MediaStore.MediaColumns.DATE_TAKEN, it) }; put(MediaStore.MediaColumns.IS_PENDING, 1) }) ?: return nein("platz")).also { p(app).edit().putString("teil_" + Draht.sha(k).take(24), it.toString()).commit() }
        empfangen(); bringtText = name
        cr.openFileDescriptor(u, "rw")!!.use { f -> if (f.statSize < ab) return nein("stelle"); FileOutputStream(f.fileDescriptor).use { o -> o.channel.truncate(ab); o.channel.position(ab); val b = ByteArray(1 shl 16); var da = ab; while (true) { val x = n.inhalt.read(b); if (x < 0) break; o.write(b, 0, x); da += x; bringtAnteil = da.toFloat() / g; bringt = System.currentTimeMillis(); kontakt = bringt }; o.flush(); f.fileDescriptor.sync() } }
        return ja()
    }
    private fun gebracht(j: JSONObject): Draht.Antwort { val k = Draht.kennung(Draht.name(j.getString("name")), j.getLong("groesse")); val u = teil(k) ?: return nein("weg"); val merk = "teil_" + Draht.sha(k).take(24); val cr = app.contentResolver; bringt = System.currentTimeMillis()
        if (summe(u) != j.getString("sha")) { cr.delete(u, null, null); p(app).edit().remove(merk).apply(); return nein("summe") }
        cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); val id = ContentUris.parseId(u); p(app).edit().remove(merk).apply(); j.optLong("datum").let { if (it > 0) imLager { Lager.datumMerken(id, it) } }; angekommen += id; bringt = System.currentTimeMillis(); Lager.laden(); return ja() }
    /** Zeigt an, dass etwas ankommt, und hält Piks dabei wach */
    private fun empfangen() { bringt = System.currentTimeMillis(); if (laeuft || Arbeit.laeuft) return; angekommen.clear(); laeuft = true
        if (!Arbeit.start(app, "Vom PC", Arbeit.DATEN) { melde, ab -> try { while (System.currentTimeMillis() - bringt < 9000) { if (ab()) { synchronized(this) { stelle?.zu(); stelle = null }; throw InterruptedException() }; melde(bringtText, bringtAnteil); Thread.sleep(300) }; Arbeit.ergebnis = angekommen.toList(); if (angekommen.isEmpty()) throw Arbeit.Grund("Die Übertragung vom PC ist abgebrochen. Sie geht weiter, sobald beide wieder verbunden sind.") else if (angekommen.size == 1) "Eine Datei vom PC ist da." else "${zahl(angekommen.size)} Dateien vom PC sind da." } finally { laeuft = false; stellen() } }) laeuft = false }

    /** Ist überhaupt ein WLAN (oder Kabel) da? */
    fun imNetz(c: Context) = runCatching { val m = c.getSystemService(ConnectivityManager::class.java); m.allNetworks.any { n -> m.getNetworkCapabilities(n)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } == true } }.getOrDefault(true)
    /** Die eigene Adresse, falls der PC das Handy nicht von selbst findet */
    fun adresse(): String = runCatching { java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }.flatMap { it.inetAddresses.toList() }.firstOrNull { it.isSiteLocalAddress && it.address.size == 4 }?.hostAddress }.getOrNull() ?: ""
    fun status(c: Context) = if (!gekoppelt(c)) "Namen, Favoriten und Alben gleich halten, Dateien schicken" else if (verbunden) "Verbunden mit ${pc(c)}" else "${pc(c)} ist gerade nicht da"
}

/** Die eine Seite für alles rund um den PC */
class PcSeite(c: Context) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val s = c.spalte(); private var weg = false; private var war = ""; private var uhr: android.widget.TextView? = null
    private val h = { if (!weg) bauen() }; private val takt = object : Runnable { override fun run() { if (weg) return; if (!Verbund.gekoppelt(context) && Verbund.codeRest() == 0L && context.act.vorn) Verbund.codeNeu(context); uhr?.text = gilt(); bauen(); haupt.postDelayed(this, 1000) } }
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val r = c.spalte(); addView(r, rahmen())
        r.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(4), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.titel("Mein PC", 23f)) }); r.addView(ScrollView(c).apply { addView(s) }, lin(VOLL, 0, 1f))
        if (!Verbund.gekoppelt(c)) Verbund.codeNeu(c); bauen()
    }
    private fun gilt() = "Gilt noch ${Verbund.codeRest() / 60000}:${"%02d".format(Verbund.codeRest() / 1000 % 60)} Minuten"
    /** Baut nur neu, wenn sich etwas geändert hat, damit die Seite beim Lesen still steht */
    private fun bauen() {
        val c = context; val a = c.act; val da = Verbund.gekoppelt(c); val l = Verbund.liste(); val stand = listOf(da, Verbund.code, Verbund.verbunden, Verbund.zuletzt(c), l.size, Verbund.offeneFragen, Verbund.fehler, Verbund.imNetz(c), Arbeit.laeuft).joinToString("|"); if (stand == war) return; war = stand
        s.removeAllViews(); uhr = null; s.setPadding(0, 0, 0, Rand.unten + dp(24)); fun absatz(t: String, f: Int = Stil.MATT) = s.addView(c.text(t, 15.5f, f).apply { setPadding(dp(20), dp(4), dp(20), dp(12)); setLineSpacing(0f, 1.2f) })
        if (Verbund.fehler.isNotEmpty()) absatz(Verbund.fehler, Stil.WARN); if (!Verbund.imNetz(c)) absatz("Dein Handy ist gerade nicht im WLAN.", Stil.WARN)
        if (!da) {
            absatz("Handy und PC gleichen dann Favoriten, Alben, Momente und Namen von Personen ab, und du schickst Bilder und Videos in voller Qualität hin und her.")
            absatz("Öffne am PC Piks, dort links „Handy“, und tippe diesen Code ein. Beide müssen im selben WLAN sein.", Stil.TEXT)
            s.addView(c.text(Draht.schoen(Verbund.code), 38f, Stil.GOLD, 600).apply { gravity = Gravity.CENTER; letterSpacing = .08f; setPadding(0, dp(18), 0, dp(4)); contentDescription = "Code " + Verbund.code.toList().joinToString(" ") })
            uhr = c.text(gilt(), 13.5f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(18)) }; s.addView(uhr)
            absatz("Alles bleibt in deinem WLAN und ist verschlüsselt. Der Tresor bleibt außen vor, und kein Gerät löscht Bilder auf dem anderen."); val ad = Verbund.adresse(); if (ad.isNotEmpty()) s.addView(c.text("Adresse dieses Handys: $ad", 13.5f, Stil.MATT).apply { setPadding(dp(20), 0, dp(20), 0) }); return
        }
        s.addView(c.text(if (Verbund.verbunden) "Verbunden mit ${Verbund.pc(c)}" else "${Verbund.pc(c)} ist gerade nicht da", 16f, if (Verbund.verbunden) Stil.GOLD else Stil.TEXT, 500).apply { setPadding(dp(20), dp(6), dp(20), dp(2)) })
        s.addView(c.text(if (!Verbund.verbunden) "Öffne Piks am PC, im selben WLAN. Der Rest geht von selbst." else if (Verbund.zuletzt(c) == 0L) "Der erste Abgleich läuft" else "Abgeglichen am ${Tag.voll(Verbund.zuletzt(c))}", 13.5f, Stil.MATT).apply { setPadding(dp(20), 0, dp(20), dp(10)) })
        if (Verbund.offeneFragen > 0) s.addView(c.zeile(R.drawable.ic_person, if (Verbund.offeneFragen == 1) "Eine Frage wartet am PC" else "${Verbund.offeneFragen} Fragen warten am PC", "Dort heißt jemand anders als hier"))
        if (l.isNotEmpty()) s.addView(c.zeile(R.drawable.ic_hoch, "Wartet auf den PC", bytes(l.sumOf { it.groesse }) + if (Arbeit.laeuft) "" else ", tippen startet", zahl(l.size)) { if (!Verbund.schicken()) Meldung.zeigen(a, "Läuft schon.") })
        s.addView(c.zeile(R.drawable.ic_info, "Bilder und Videos schicken", "Auswählen, dann „Mehr“ und „An den PC senden“")); s.addView(c.bereich("Verbindung")); val ad = Verbund.adresse(); if (ad.isNotEmpty()) s.addView(c.zeile(null, "Adresse dieses Handys", ad))
        s.addView(c.zeile(null, "Verbindung trennen", "Alles bleibt auf beiden Geräten, wie es ist", farbe = Stil.WARN) { Blatt.frage(c, "Vom PC trennen?", "Danach gleichen sich Handy und PC nicht mehr ab. Bilder, Namen und Alben bleiben überall erhalten.", "Trennen") { Verbund.trennen(c); a.schichtAb(this, true) } })
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Verbund.hoerer += h; haupt.post(takt); Wach.halten(this, "koppeln", !Verbund.gekoppelt(context)) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true; Verbund.hoerer -= h; haupt.removeCallbacks(takt); Verbund.codeWeg(); Verbund.stellen(); Wach.weg(this) }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
}
