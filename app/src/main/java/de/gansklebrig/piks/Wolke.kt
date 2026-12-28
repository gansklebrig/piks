package de.gansklebrig.piks

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Zeigt, was schon in OneDrive liegt. „Gesichert“ gilt NUR bei gleicher Größe UND gleicher Prüfsumme;
 * im Zweifel gilt ein Bild als nicht gesichert. Anmeldung mit Gerätecode, Schlüssel verschlüsselt im Android-Schlüsselspeicher.
 * Ab Werk liest Piks nur. Erst wenn der Nutzer „Hochladen erlauben“ wählt, darf es zusätzlich in den eigenen App-Ordner schreiben
 * (Files.ReadWrite.AppFolder) – nirgends sonst. Piks löscht und überschreibt in OneDrive nie etwas.
 */
object Wolke {
    private const val ID = "fb02b18f-1ec3-45cd-8b11-67953a4e34d4"   // dieselbe Registrierung wie „Doppelt weg“
    private var AUTH = "https://login.microsoftonline.com/consumers/oauth2/v2.0"; private var GRAPH = "https://graph.microsoft.com/v1.0"
    private const val RECHT = "Files.Read offline_access"; private const val RECHT_SCHREIB = "Files.Read Files.ReadWrite.AppFolder offline_access"
    private fun recht(c: Context) = if (p(c).getBoolean("schreiben", false)) RECHT_SCHREIB else RECHT
    fun darfHochladen(c: Context) = probe || (p(c).contains("refresh") && p(c).getBoolean("schreiben", false))
    class Fehler(s: String, val schluss: Boolean = false) : Exception(s)
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("wolke", Context.MODE_PRIVATE)
    fun angemeldet(c: Context) = probe || p(c).contains("refresh")
    fun zuletzt(c: Context) = if (probe) System.currentTimeMillis() - 120_000 else p(c).getLong("stand", 0)
    @Volatile private var gesichert: Set<Long>? = null; @Volatile private var geprueft: Set<Long> = emptySet()
    @Volatile var status = ""; private set
    @Volatile var laeuft = false; private set
    /** Im Raster markieren, was noch nicht gesichert ist */
    @Volatile var marke = true
    fun markeSetzen(c: Context, an: Boolean) { marke = an; Einst.setze(c, "wolke_marke", an) }
    // Nur im Emulator-Bau erreichbar (MainActivity.testbau): erfundener Stand, damit sich die Anzeige ohne Konto prüfen lässt
    @Volatile private var probe = false
    fun probeAn() { probe = true; probeStand() }
    private fun probeStand() { val l = Lager.alle; val g = l.filterIndexed { i, _ -> i % 3 != 0 }.mapTo(HashSet()) { it.id }; geprueft = l.mapTo(HashSet()) { it.id }; gesichert = g; status = "${zahl(g.size)} von ${zahl(l.size)} in OneDrive gesichert" }

    /** Nur im Emulator-Bau: ein nachgebauter OneDrive-Dienst auf dem Testrechner. Gibt es nur für Adressen auf dem Gerät selbst. */
    fun testDienst(c: Context, u: String, schreiben: Boolean = false) { if (!u.startsWith("http://127.0.0.1:")) return; AUTH = "$u/auth"; GRAPH = "$u/v1.0"; if (p(c).getString("test", "") != u) { abmelden(c); p(c).edit().putString("test", u).putString("refresh", zu("probe")).commit() }; p(c).edit().putBoolean("schreiben", schreiben).commit() }

    // ---------- Schlüssel ----------
    private fun schluessel(): SecretKey { val k = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }; (k.getKey("piks_wolke", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(KeyGenParameterSpec.Builder("piks_wolke", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()) }.generateKey() }
    private fun zu(s: String): String { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, schluessel()); val d = c.doFinal(s.toByteArray()); return Base64.encodeToString(c.iv + d, Base64.NO_WRAP) }
    private fun auf(s: String?): String? = if (s == null) null else runCatching { val b = Base64.decode(s, Base64.NO_WRAP); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, schluessel(), GCMParameterSpec(128, b, 0, 12)); String(c.doFinal(b, 12, b.size - 12)) }.getOrNull()

    // ---------- Netz ----------
    private class Antwort(val code: Int, val j: JSONObject, val warten: Int)
    private fun frage(u: String, form: Map<String, String>? = null, token: String? = null): Antwort = try {
        val c = URL(u).openConnection() as HttpURLConnection; c.connectTimeout = 20000; c.readTimeout = 60000; token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        if (form != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded"); c.outputStream.use { it.write(form.entries.joinToString("&") { e -> e.key + "=" + URLEncoder.encode(e.value, "UTF-8") }.toByteArray()) } }
        val k = c.responseCode; val t = (if (k < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""; val w = c.getHeaderField("Retry-After")?.toIntOrNull() ?: 0; c.disconnect()
        Antwort(k, runCatching { JSONObject(t) }.getOrDefault(JSONObject()), w)
    } catch (e: java.io.IOException) { throw Fehler("Keine Verbindung zu Microsoft.") }

    class Code(val geraet: String, val code: String, val url: String, val takt: Int, val ablauf: Long)
    fun code(schreiben: Boolean = false): Code { val a = frage("$AUTH/devicecode", mapOf("client_id" to ID, "scope" to if (schreiben) RECHT_SCHREIB else RECHT)); if (a.code != 200) throw Fehler("Microsoft gibt gerade keinen Code aus.")
        return Code(a.j.getString("device_code"), a.j.getString("user_code"), a.j.optString("verification_uri", "https://www.microsoft.com/link"), a.j.optInt("interval", 5), System.currentTimeMillis() + a.j.optInt("expires_in", 900) * 1000L) }
    fun warten(c: Context, g: Code, schreiben: Boolean = false, ab: () -> Boolean): Boolean {
        var t = g.takt
        while (!ab() && System.currentTimeMillis() < g.ablauf) {
            Thread.sleep(t * 1000L); if (ab()) return false
            val a = try { frage("$AUTH/token", mapOf("grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "client_id" to ID, "device_code" to g.geraet)) } catch (_: Fehler) { continue }
            if (a.code == 200) { zugang = null; p(c).edit().remove("delta").putBoolean("schreiben", schreiben).remove("ordner").apply(); merken(c, a.j); return true }   // neues Konto möglich: OneDrive beim nächsten Abgleich ganz neu lesen
            when (a.j.optString("error")) { "authorization_pending" -> {}; "slow_down" -> t += 5; else -> throw Fehler("Die Anmeldung hat nicht geklappt. Bitte nochmal versuchen.") }
        }
        return false
    }
    @Volatile private var zugang: Pair<String, Long>? = null   // spart das Entschlüsseln bei jedem Vorschaubild
    private fun zugangWeg(c: Context) { zugang = null; p(c).edit().remove("access").apply() }
    private fun merken(c: Context, j: JSONObject) { val e = p(c).edit().putString("access", zu(j.getString("access_token"))).putLong("ablauf", System.currentTimeMillis() + (j.optLong("expires_in", 3600) - 120) * 1000); if (j.has("refresh_token")) e.putString("refresh", zu(j.getString("refresh_token"))); e.apply() }
    @Synchronized private fun token(c: Context): String {
        zugang?.let { if (System.currentTimeMillis() < it.second) return it.first }
        auf(p(c).getString("access", null))?.let { val bis = p(c).getLong("ablauf", 0); if (System.currentTimeMillis() < bis) { zugang = it to bis; return it } }
        val r = auf(p(c).getString("refresh", null)) ?: throw Fehler("Bitte neu bei OneDrive anmelden.")
        val a = frage("$AUTH/token", mapOf("grant_type" to "refresh_token", "client_id" to ID, "refresh_token" to r, "scope" to recht(c)))
        if (a.code != 200) { if (a.code == 429 || a.code >= 500) throw Fehler("OneDrive antwortet gerade nicht."); if (a.j.optString("error") == "invalid_grant") abmelden(c); throw Fehler("Bitte neu bei OneDrive anmelden.") }
        merken(c, a.j); return a.j.getString("access_token")
    }
    fun abmelden(c: Context) { probe = false; zugang = null; p(c).edit().clear().apply(); liste(c).delete(); Online.vergessen(c); gesichert = null; geprueft = emptySet(); status = "" }

    // ---------- Bilder aus OneDrive holen ----------
    private const val FASSUNG = 2   // welche Angaben die gespeicherte Liste enthält; eine neue Zahl liest OneDrive einmal ganz neu
    /** Wurde OneDrive schon so gelesen, dass sich die Bilder zeigen lassen? */
    fun gelesen(c: Context) = p(c).getInt("fassung", 0) == FASSUNG
    private fun auf(u: String, tok: String?): HttpURLConnection = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 45000; instanceFollowRedirects = false; tok?.let { setRequestProperty("Authorization", "Bearer $it") } }
    /** Die Kurzzeit-Adresse hinter einem Graph-Pfad. Nie anzeigen, nie ins Protokoll. Wirft [Fehler]; [Fehlt], wenn es das dort nicht (mehr) gibt. */
    class Fehlt(val code: Int) : Exception("fehlt")
    /** [schluessel] ist nur gesetzt, wenn Microsoft die Datei direkt von Graph liefert statt weiterzuleiten (geplant ab 2027) */
    class Ziel(val url: String, val schluessel: String?)
    fun adresse(c: Context, pfad: String): Ziel {
        var v = 0
        while (true) {
            val tok = token(c); val k = try { val x = auf("$GRAPH$pfad", tok); val code = x.responseCode; val o = x.getHeaderField("Location"); val w = x.getHeaderField("Retry-After")?.toIntOrNull() ?: 0; if (code == 200) x.disconnect() else runCatching { (if (code < 400) x.inputStream else x.errorStream)?.use { it.readBytes() } }; Triple(code, o, w) } catch (e: java.io.IOException) { throw Fehler("Keine Verbindung zu OneDrive.") }
            when { k.first in 301..308 && k.second != null -> return Ziel(k.second!!, null)
                k.first == 200 -> return Ziel("$GRAPH$pfad", tok)
                k.first == 401 && v++ < 1 -> zugangWeg(c)
                (k.first == 429 || k.first >= 500) && v++ < 3 -> Thread.sleep(k.third.coerceIn(1, 20) * 1000L)
                k.first in 400..499 && k.first != 401 && k.first != 429 -> throw Fehlt(k.first)
                else -> throw Fehler("OneDrive antwortet gerade nicht.") }
        }
    }
    /** Lädt die Datei hinter [pfad] nach [ziel]; [ziel] gibt es erst, wenn alles vollständig da ist. */
    fun laden(c: Context, pfad: String, ziel: java.io.File, ab: () -> Boolean = { false }, fort: (Long) -> Unit = {}) {
        val u = adresse(c, pfad); val t = java.io.File(ziel.parentFile!!.apply { mkdirs() }, ziel.name + "." + System.nanoTime().toString(36) + ".teil")
        try {
            val x = auf(u.url, u.schluessel).apply { instanceFollowRedirects = u.schluessel == null }; if (x.responseCode != 200) { x.disconnect(); throw Fehler("OneDrive meldet Fehler ${x.responseCode}.") }
            val soll = x.contentLengthLong; var n = 0L
            x.inputStream.use { i -> t.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { if (ab()) { x.disconnect(); throw InterruptedException("abgebrochen") }; val k = i.read(b); if (k < 0) break; o.write(b, 0, k); n += k; fort(n) } } }
            if (n == 0L || (soll >= 0 && n != soll)) throw Fehler("Die Verbindung ist abgebrochen.")
            if (!t.renameTo(ziel)) throw Fehler("Der Speicher ist voll.")
        } catch (e: java.io.IOException) { throw Fehler("Keine Verbindung zu OneDrive.") } finally { t.delete() }
    }
    /** Frisch aus OneDrive geholt und nachgerechnet: zählt sofort als gesichert. */
    fun geholt(c: Context, m: Medium, hash: String) { Lager.db.execSQL("INSERT OR REPLACE INTO wolke VALUES(?,?,?,?)", arrayOf<Any>(m.id, m.groesse, m.geaendert, hash)); val g = gesichert ?: return
        val n = HashSet(g); n += m.id; geprueft = geprueft + m.id; gesichert = n; val alle = Lager.alle; status = "${zahl(alle.count { it.id in n })} von ${zahl(alle.size)} in OneDrive gesichert"; p(c).edit().putStringSet("gut", n.mapTo(HashSet()) { it.toString() }).putString("status", status).apply() }

    // ---------- Abgleich ----------
    private fun liste(c: Context) = java.io.File(c.filesDir, "wolke.tsv")
    fun abgleichen(c0: Context, melden: () -> Unit, fertig: (String?) -> Unit) {
        if (probe) { probeStand(); Lager.neu(); haupt.post { melden(); fertig(null) }; return }
        val c = c0.applicationContext; synchronized(this) { if (laeuft) return; laeuft = true }
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            val e = runCatching {
                val m = HashMap<String, String>(); val alt = if (gelesen(c)) p(c).getString("delta", null) else null; val neues = LinkedHashMap<String, Online.Roh?>(); var ganz = false
                if (alt != null) runCatching { liste(c).forEachLine { val i = it.indexOf('\t'); if (i > 0) m[it.substring(0, i)] = it.substring(i + 1) } }
                val neu = "$GRAPH/me/drive/root/delta?\$select=id,name,size,file,deleted,photo,image,video,fileSystemInfo,parentReference"; var u = if (alt != null && m.isNotEmpty()) alt else { m.clear(); ganz = true; neu }; var n = 0; var v = 0
                while (true) {
                    val a = frage(u, token = token(c))
                    if (a.code == 410) { m.clear(); neues.clear(); ganz = true; u = neu; continue }
                    if (a.code == 401) { zugangWeg(c); if (++v > 2) throw Fehler("Bitte neu bei OneDrive anmelden."); continue }
                    if (a.code == 429 || a.code >= 500) { if (++v > 8) throw Fehler("OneDrive antwortet gerade nicht."); Thread.sleep(maxOf(a.warten, 5) * 1000L); continue }
                    if (a.code != 200) throw Fehler("OneDrive meldet Fehler ${a.code}."); v = 0
                    val l = a.j.optJSONArray("value"); if (l != null) for (i in 0 until l.length()) { val o = l.getJSONObject(i); val id = o.optString("id"); val h = o.optJSONObject("file")?.optJSONObject("hashes")?.optString("quickXorHash", "") ?: ""; if (o.has("deleted") || h.isEmpty()) m.remove(id) else { m[id] = "$h|${o.optLong("size", -1)}"; n++ }
                        neues[id] = if (o.has("deleted")) null else Online.lesen(o, h) }
                    status = "OneDrive wird gelesen: ${zahl(m.size)} Dateien"; melden()
                    val w = a.j.optString("@odata.nextLink", ""); if (w.isNotEmpty()) { u = w; continue }
                    Online.uebernehmen(neues, ganz); val t = java.io.File(c.filesDir, "wolke.neu"); t.bufferedWriter().use { o -> m.forEach { (k, x) -> o.write("$k\t$x\n") } }; if (!t.renameTo(liste(c))) throw Fehler("Speicher voll")
                    p(c).edit().putInt("fassung", FASSUNG).putString("delta", a.j.optString("@odata.deltaLink").ifEmpty { null }).putLong("stand", System.currentTimeMillis()).apply(); break
                }
                val da = m.values.toHashSet(); val gr = HashSet<Long>(); da.forEach { gr += it.substringAfterLast('|').toLong() }
                val hash = HashMap<Long, Triple<Long, Long, String>>(); Lager.db.rawQuery("SELECT id, groesse, geaendert, hash FROM wolke", null).use { while (it.moveToNext()) hash[it.getLong(0)] = Triple(it.getLong(1), it.getLong(2), it.getString(3)) }
                val gut = HashSet<Long>(); val pr = HashSet<Long>(); val alle = Lager.alle; val sicht = alle.mapTo(HashSet()) { it.id }
                val dazu = Lager.nachId.values.filter { it.art != AUDIO && it.id !in sicht }   // Originale hinter Bearbeitungen: auch sie liegen auf dem Handy
                for ((i, x) in (alle + dazu).withIndex()) {
                    if (i % 50 == 0) { status = "Vergleiche ${zahl(i)} von ${zahl(alle.size)}"; melden() }
                    if (x.id in sicht) pr += x.id; if (x.groesse !in gr) continue
                    val h = hash[x.id]?.takeIf { it.first == x.groesse && it.second == x.geaendert }?.third ?: summe(c, x)?.also { Lager.db.execSQL("INSERT OR REPLACE INTO wolke VALUES(?,?,?,?)", arrayOf<Any>(x.id, x.groesse, x.geaendert, it)) } ?: continue
                    if ("$h|${x.groesse}" in da && x.id in sicht) gut += x.id
                }
                geprueft = pr; gesichert = gut; status = "${zahl(gut.size)} von ${zahl(alle.size)} in OneDrive gesichert"; p(c).edit().putStringSet("gut", gut.mapTo(HashSet()) { it.toString() }).putString("status", status).apply()
            }
            laeuft = false; Lager.neu(); haupt.post { melden(); fertig(e.exceptionOrNull()?.let { (it as? Fehler)?.message ?: "Der Abgleich ist fehlgeschlagen." }) }
        }, "wolke").start()
    }
    /** Prüfsumme einer Datei, gemerkt, solange sie sich nicht ändert. Hintergrund-Thread */
    fun pruefsumme(c: Context, m: Medium): String? = Lager.db.rawQuery("SELECT hash FROM wolke WHERE id=? AND groesse=? AND geaendert=?", arrayOf(m.id.toString(), m.groesse.toString(), m.geaendert.toString())).use { if (it.moveToFirst()) it.getString(0) else null } ?: summe(c, m)?.also { Lager.db.execSQL("INSERT OR REPLACE INTO wolke VALUES(?,?,?,?)", arrayOf<Any>(m.id, m.groesse, m.geaendert, it)) }
    fun summen(): Map<Long, Triple<Long, Long, String>> { val h = HashMap<Long, Triple<Long, Long, String>>(); Lager.db.rawQuery("SELECT id, groesse, geaendert, hash FROM wolke", null).use { while (it.moveToNext()) h[it.getLong(0)] = Triple(it.getLong(1), it.getLong(2), it.getString(3)) }; return h }
    private fun summe(c: Context, m: Medium): String? = runCatching {
        val u = Exif.original(c, m); val q = QuickXor(); var n = 0L
        c.contentResolver.openInputStream(u)!!.use { i -> val b = ByteArray(1 shl 17); while (true) { val k = i.read(b); if (k < 0) break; q.update(b, 0, k); n += k } }
        if (n != m.groesse) null else q.base64()
    }.getOrNull()
    /** Android hat alle Bilder neu nummeriert: Der gemerkte Stand gilt nicht mehr, beim nächsten Abgleich wird neu verglichen (die Prüfsummen sind mit umgezogen) */
    /** Nach jedem Einlesen: Wer sich seit der Prüfung geändert hat, gilt nicht mehr als gesichert */
    fun geaendertes(c: Context, l: List<Medium>) { val g = gesichert ?: return; if (g.isEmpty() || probe) return; val alt = HashSet<Long>(); val da = HashMap<Long, Medium>(l.size * 2); for (m in l) da[m.id] = m
        Lager.db.rawQuery("SELECT * FROM wolke", null).use { while (it.moveToNext()) { val m = da[it.getLong(0)] ?: continue; if (m.id in g && (m.groesse != it.getLong(1) || m.geaendert != it.getLong(2))) alt += m.id } }
        if (alt.isEmpty()) return; val n = HashSet(g); n -= alt; gesichert = n; geprueft = geprueft - alt; status = "${zahl(l.count { it.id in n })} von ${zahl(l.count { it.art != AUDIO })} in OneDrive gesichert"; p(c).edit().putStringSet("gut", n.mapTo(HashSet()) { it.toString() }).putString("status", status).apply() }
    fun neueZaehlung(c: Context) { gesichert = null; geprueft = emptySet(); status = ""; p(c).edit().remove("gut").remove("status").putLong("stand", 0).apply() }
    fun bereit(c: Context) { marke = Einst.an(c, "wolke_marke", true); if (gesichert == null && angemeldet(c)) { val s = p(c).getStringSet("gut", null); if (s != null) { gesichert = s.mapTo(HashSet()) { it.toLong() }; geprueft = Lager.alle.filter { it.geaendert < zuletzt(c) }.mapTo(HashSet()) { it.id }; status = p(c).getString("status", "") ?: "" } } }
    /** null = unbekannt (nicht angemeldet oder noch nicht geprüft) */
    fun stand(m: Medium): Boolean? { val g = gesichert ?: return null; return if (m.id in g) true else if (m.id in geprueft) false else null }
    fun sichere(): List<Medium> = if (gesichert == null) emptyList() else Sicht.sichtbar.filter { stand(it) == true }
    fun offene(): List<Medium> = if (gesichert == null) emptyList() else Lager.alle.filter { stand(it) != true && Frei.an(it) }.let { l -> val weg = Sicht.versteckt; if (weg.isEmpty()) l else l.filter { it.id !in weg } }
    /** Fehlt dort und bleibt es auch: ohne Online-Freigabe ([Frei]) */
    fun gesperrte(): List<Medium> = if (gesichert == null) emptyList() else Lager.alle.filter { stand(it) != true && !Frei.an(it) }

    // ---------- Hochladen ----------
    private fun wort(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun senden(u: String, art: String, token: String?, json: String?, daten: ByteArray? = null, n: Int = 0, bereich: String? = null): Antwort = try {
        val c = URL(u).openConnection() as HttpURLConnection; c.connectTimeout = 20000; c.readTimeout = 120000; c.requestMethod = art; token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        if (json != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(json.toByteArray()) } }
        if (daten != null) { c.doOutput = true; c.setFixedLengthStreamingMode(n); c.setRequestProperty("Content-Range", bereich); c.outputStream.use { it.write(daten, 0, n) } }
        val k = c.responseCode; val t = (if (k < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""; val w = c.getHeaderField("Retry-After")?.toIntOrNull() ?: 0; c.disconnect()
        Antwort(k, runCatching { JSONObject(t) }.getOrDefault(JSONObject()), w)
    } catch (e: java.io.IOException) { Antwort(-1, JSONObject(), 0) }
    /** Wo Hochgeladenes landet, z. B. „Apps/Doppelt weg/Piks“ (der Ordner gehört der gemeinsamen Anmeldung beider Apps). Hintergrund-Thread. */
    fun zielOrdner(c: Context): String {
        p(c).getString("ordner", null)?.let { return it }
        if (probe) return "Apps/Piks"
        val a = runCatching { senden("$GRAPH/me/drive/special/approot?\$select=name,parentReference", "GET", token(c), null) }.getOrNull()
        if (a == null || a.code != 200) return "Apps (eigener Ordner von Piks)"
        val o = (a.j.optJSONObject("parentReference")?.optString("path", "") ?: "").substringAfter("root:", "").trim('/'); val s = listOf(o, a.j.optString("name"), "Piks").filter { it.isNotEmpty() }.joinToString("/")
        p(c).edit().putString("ordner", s).apply(); return s
    }
    fun gemessen(c: Context): Boolean { val m = c.getSystemService(android.net.ConnectivityManager::class.java); val n = m.activeNetwork ?: return true; return m.getNetworkCapabilities(n)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true }

    /**
     * Lädt in den App-Ordner hoch (Unterordner je Jahr) und prüft jede Datei danach: Größe UND Prüfsumme müssen stimmen, sonst gilt sie nicht als gesichert.
     * Was mit gleichem Inhalt schon irgendwo in OneDrive liegt, wird übersprungen. Liefert den Schlusssatz. Eigener Thread.
     */
    fun hochladen(c0: Context, l: List<Medium>, nurWlan: Boolean, melde: (String, Float) -> Unit, abbruch: () -> Boolean): String {
        val c = c0.applicationContext; val gesamt = l.sumOf { it.groesse }.coerceAtLeast(1); var vorbei = 0L; var gut = 0; var schon = 0; var schlecht = 0; var grund: String? = null; val neu = HashSet<Long>()
        if (probe) { for ((i, m) in l.withIndex()) { if (abbruch()) break; melde("${i + 1} von ${l.size}: ${m.name}", i.toFloat() / l.size); Thread.sleep(120); neu += m.id; gut++ } }
        else {
            val bekannt = HashSet<String>(); runCatching { liste(c).forEachLine { val i = it.indexOf('\t'); if (i > 0) bekannt += it.substring(i + 1) } }
            for ((i, m) in l.withIndex()) {
                if (abbruch()) break
                var gewartet = 0; while (nurWlan && gemessen(c) && !abbruch()) { melde("Wartet auf WLAN", vorbei.toFloat() / gesamt); Thread.sleep(5000); if (++gewartet > 720) { grund = "Kein WLAN gefunden."; break } }
                if (grund != null || abbruch()) break
                if (!Frei.an(m)) { vorbei += m.groesse; continue }   // inzwischen gesperrt
                val kopf = "${i + 1} von ${l.size}: ${m.name}"; melde(kopf, vorbei.toFloat() / gesamt)
                val e = runCatching { eine(c, m, bekannt, abbruch) { b -> melde(kopf, (vorbei + b).toFloat() / gesamt) } }
                val x = e.exceptionOrNull()
                if (x is InterruptedException) break
                if (x == null) { if (e.getOrThrow()) gut++ else schon++; neu += m.id } else { schlecht++; android.util.Log.w("piks", "Hochladen ${m.name}: ${x.message}"); grund = (x as? Fehler)?.message ?: "Eine Datei ließ sich nicht hochladen."; if ((x as? Fehler)?.schluss == true) break }
                vorbei += m.groesse
            }
        }
        if (neu.isNotEmpty()) { val g = HashSet(gesichert ?: emptySet()); g += neu; gesichert = g; geprueft = geprueft + neu; val alle = Lager.alle.size; status = "${zahl(g.count { Lager.nachId.containsKey(it) })} von ${zahl(alle)} in OneDrive gesichert"
            if (!probe) p(c).edit().putStringSet("gut", g.mapTo(HashSet()) { it.toString() }).putString("status", status).apply(); Lager.neu() }
        val s = StringBuilder(); if (gut > 0) s.append(if (gut == 1) "1 Datei hochgeladen und geprüft" else "${zahl(gut)} Dateien hochgeladen und geprüft"); if (schon > 0) s.append(if (s.isEmpty()) "" else ", ").append(if (schon == 1) "1 lag schon in OneDrive" else "${zahl(schon)} lagen schon in OneDrive")
        if (schlecht > 0) s.append(if (s.isEmpty()) "" else ". ").append(if (schlecht == 1) "1 Datei ging nicht" else "${zahl(schlecht)} gingen nicht").append(grund?.let { ": $it" } ?: "") else if (grund != null) s.append(if (s.isEmpty()) "" else ". ").append(grund)
        if (abbruch()) s.append(if (s.isEmpty()) "Abgebrochen" else ". Abgebrochen")
        return s.toString().ifEmpty { "Nichts hochzuladen." }
    }
    /** true = hochgeladen, false = lag schon da. Wirft, wenn es nicht ging oder die Gegenprobe nicht stimmt. */
    private fun eine(c: Context, m: Medium, bekannt: HashSet<String>, abbruch: () -> Boolean, fort: (Long) -> Unit): Boolean {
        if (m.groesse <= 0 || m.datei != null) throw Fehler("Diese Datei lässt sich nicht hochladen.")
        val h = summe(c, m) ?: throw Fehler("Eine Datei ließ sich nicht lesen.")
        if ("$h|${m.groesse}" in bekannt) return false
        val name = m.name.replace(Regex("[\"*:<>?/\\\\|]"), "_").trim().trimEnd('.').ifEmpty { "Datei" }
        val id = schicken(c, "Piks/${Tag.jahr(m.datum)}/${wort(name)}", m.groesse, h, abbruch, fort) { c.contentResolver.openInputStream(Exif.original(c, m))!! }
        bekannt += "$h|${m.groesse}"; if (id.isNotEmpty()) runCatching { liste(c).appendText("$id\t$h|${m.groesse}\n") }
        return true
    }
    /** Lädt [groesse] Byte nach [ziel0] im App-Ordner und prüft Größe und Prüfsumme gegen. Vorhandenes wird nie überschrieben. Liefert die Kennung in OneDrive. */
    private fun schicken(c: Context, ziel0: String, groesse: Long, h: String, abbruch: () -> Boolean, fort: (Long) -> Unit, auf: () -> java.io.InputStream): String {
        val u = "$GRAPH/me/drive/special/approot:/$ziel0:/createUploadSession"; var a: Antwort; var v = 0
        while (true) {
            a = senden(u, "POST", token(c), "{\"item\":{\"@microsoft.graph.conflictBehavior\":\"rename\"}}")
            if (a.code == 200) break
            if (abbruch()) throw InterruptedException("abgebrochen")
            when { a.code == 401 && v++ < 2 -> zugangWeg(c)
                a.code == 401 || a.code == 403 -> throw Fehler("OneDrive erlaubt Piks das Hochladen nicht. Bitte „Hochladen erlauben“ noch einmal wählen.", true)
                a.code == 507 -> throw Fehler("Dein OneDrive ist voll.", true)
                (a.code == 429 || a.code >= 500 || a.code == -1) && v++ < 6 -> Thread.sleep(maxOf(a.warten, 4) * 1000L)
                a.code == -1 -> throw Fehler("Keine Verbindung zu OneDrive.", true)
                else -> throw Fehler("OneDrive meldet Fehler ${a.code}.") }
        }
        val ziel = a.j.optString("uploadUrl"); if (ziel.isEmpty()) throw Fehler("OneDrive hat das Hochladen nicht angenommen.")
        var fertig: JSONObject? = null
        try {
            val stueck = 320 * 1024 * 16; val b = ByteArray(stueck); var pos = 0L
            auf().use { ein ->
                while (pos < groesse) {
                    var n = 0; while (n < stueck) { val k = ein.read(b, n, stueck - n); if (k < 0) break; n += k }
                    if (n == 0 || pos + n > groesse) throw Fehler("Eine Datei hat sich beim Hochladen geändert.")
                    var w = 0
                    while (true) {
                        if (abbruch()) throw InterruptedException("abgebrochen")
                        val r = senden(ziel, "PUT", null, null, b, n, "bytes $pos-${pos + n - 1}/${groesse}")
                        if (r.code == 202) break
                        if (r.code == 200 || r.code == 201) { fertig = r.j; break }
                        if ((r.code == -1 || r.code == 429 || r.code >= 500) && w++ < 6) { Thread.sleep(maxOf(r.warten, 3 * w) * 1000L); continue }
                        throw Fehler(if (r.code == 507) "Dein OneDrive ist voll." else if (r.code == -1) "Die Verbindung ist abgebrochen." else "OneDrive meldet Fehler ${r.code}.", r.code == 507 || r.code == -1)
                    }
                    pos += n; fort(pos)
                }
            }
            val j = fertig ?: throw Fehler("OneDrive hat die Datei nicht bestätigt.")
            val hh = j.optJSONObject("file")?.optJSONObject("hashes")?.optString("quickXorHash", "") ?: ""
            if (j.optLong("size", -1) != groesse || hh != h) throw Fehler("Bei einer Datei stimmt die Prüfsumme in OneDrive nicht. Sie gilt nicht als gesichert.")
            return j.optString("id")
        } finally { if (fertig == null) runCatching { senden(ziel, "DELETE", null, null) } }   // angefangenes Hochladen bei OneDrive wieder freigeben
    }

    // ---------- Tresor ----------
    /** Eine fertige (verschlüsselte) Datei in den Ordner [ordner] von Piks */
    fun dateiHoch(c: Context, f: java.io.File, ordner: String, abbruch: () -> Boolean, fort: (Long) -> Unit) { val n = f.length(); val q = QuickXor(); f.inputStream().use { i -> val b = ByteArray(1 shl 17); while (true) { val k = i.read(b); if (k < 0) break; q.update(b, 0, k) } }; if (probe) { fort(n); return }; schicken(c, "Piks/$ordner/${wort(f.name)}", n, q.base64(), abbruch, fort) { f.inputStream() } }
    class DateiOben(val name: String, val groesse: Long, val pfad: String)
    class TresorOben(val kennung: String, val schluessel: List<DateiOben>, val dateien: List<DateiOben>, val ordnung: List<DateiOben>)
    private fun kinder(c: Context, pfad: String): List<JSONObject> { val o = ArrayList<JSONObject>(); var u = "$GRAPH$pfad?\$select=id,name,size,file,folder,createdDateTime&\$top=200"; var v = 0
        while (true) { val a = frage(u, token = token(c)); when { a.code == 200 -> { a.j.optJSONArray("value")?.let { l -> for (i in 0 until l.length()) o += l.getJSONObject(i) }; u = a.j.optString("@odata.nextLink", ""); if (u.isEmpty()) return o }; a.code == 404 -> return o; a.code == 401 && v++ < 2 -> zugangWeg(c); (a.code == 429 || a.code >= 500) && v++ < 5 -> Thread.sleep(maxOf(a.warten, 3) * 1000L); a.code == 401 || a.code == 403 -> throw Fehler("Dafür braucht Piks seinen eigenen Ordner. Wähle bei OneDrive „Hochladen erlauben“."); else -> throw Fehler("OneDrive meldet Fehler ${a.code}.") } } }
    /** Alle Tresor-Sicherungen in OneDrive. Neueste Schlüsseldatei zuerst (nach einem neuen Passwort gibt es mehrere). */
    fun tresore(c: Context): List<TresorOben> = if (probe) emptyList() else kinder(c, "/me/drive/special/approot:/Piks/Tresor:/children").filter { it.has("folder") }.map { d -> val l = kinder(c, "/me/drive/items/${d.getString("id")}/children").sortedByDescending { it.optString("createdDateTime") }.map { DateiOben(it.optString("name"), it.optLong("size"), "/me/drive/items/${it.getString("id")}/content") }
        TresorOben(d.getString("name"), l.filter { it.name.startsWith("schluessel") }, l.filter { it.name.matches(Regex("[0-9a-f-]{36}\\.piks")) }, l.filter { it.name.startsWith("ordnung-") }) }.filter { it.schluessel.isNotEmpty() && it.dateien.isNotEmpty() }
    /** Wo genau dieser Inhalt offen in OneDrive liegt (Stand des letzten Abgleichs) */
    fun kopien(c: Context, m: Medium): List<String> = runCatching { val o = LinkedHashSet<String>(); fun pfad(x: android.database.Cursor) = listOf(x.getString(0), x.getString(1)).filter { s -> s.isNotEmpty() }.joinToString("/")
        // Hat der Abgleich dieses Bild noch nicht angesehen, wird die Prüfsumme gleich hier gerechnet: eine offene Kopie darf nicht unbemerkt bleiben
        val hash = Lager.db.rawQuery("SELECT hash FROM wolke WHERE id=? AND geaendert=? AND groesse=?", arrayOf("${m.id}", "${m.geaendert}", "${m.groesse}")).use { if (it.moveToFirst()) it.getString(0) else null }?.takeIf { it.isNotEmpty() }
            ?: if (Lager.db.rawQuery("SELECT 1 FROM online WHERE groesse=? LIMIT 1", arrayOf("${m.groesse}")).use { it.moveToFirst() }) summe(c, m) else null
        if (hash != null) Lager.db.rawQuery("SELECT ordner, name FROM online WHERE hash=? AND groesse=?", arrayOf(hash, "${m.groesse}")).use { while (it.moveToNext()) o += pfad(it) }; o.toList() }.getOrDefault(emptyList())

    /** Startet das Hochladen als Arbeit im Hintergrund. */
    fun hochladenStart(a: MainActivity, l0: List<Medium>, nurWlan: Boolean) { val l = l0.filter { Frei.an(it) }
        if (l.isEmpty()) { Meldung.zeigen(a, "Es fehlt nichts in OneDrive."); return }
        a.notizRecht(); val app = a.applicationContext
        val nr = Arbeit.anstellen(a, "Hochladen nach OneDrive", Arbeit.DATEN) { melde, ab -> hochladen(app, l, nurWlan, melde, ab) }
        Meldung.zeigen(a, Arbeit.wort(nr, "Das Hochladen läuft, auch wenn du Piks verlässt."), ms = 5000)
    }

    fun anmelden(a: MainActivity, schreiben: Boolean = false, fertig: () -> Unit) {
        Meldung.zeigen(a, "Einen Moment …", ms = 8000)
        Thread {
            val r = runCatching { code(schreiben) }
            haupt.post {
                val g = r.getOrNull() ?: run { Meldung.zeigen(a, r.exceptionOrNull()?.message ?: "Das ging nicht."); return@post }
                var ab = false
                val b = Blatt(a) { ab = true }.titel(if (schreiben) "Hochladen erlauben" else "Mit OneDrive verbinden", "Tippe auf „Anmeldeseite öffnen“ und gib dort diesen Code ein. Er ist schon kopiert. " + if (schreiben) "Piks darf danach in seinen eigenen Ordner hochladen. Alles andere in OneDrive kann es weiter nur lesen." else "Piks darf danach nur lesen, nichts ändern oder löschen.")
                b.dazu(a.text(g.code, 32f, Stil.GOLD, 600).apply { gravity = android.view.Gravity.CENTER; letterSpacing = .12f; setPadding(0, a.dp(12), 0, a.dp(4)) })
                b.dazu(a.knopf("Anmeldeseite öffnen", true) { a.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Code", g.code)); runCatching { a.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(g.url))) } }, lin().apply { setMargins(a.dp(20), a.dp(12), a.dp(20), a.dp(8)) }).zeigen()
                Thread { val e = runCatching { warten(a, g, schreiben) { ab } }; haupt.post { if (e.getOrDefault(false)) { b.schliessen(); fertig(); Meldung.zeigen(a, if (schreiben) "Hochladen ist erlaubt. Der Abgleich läuft." else "Mit OneDrive verbunden. Der Abgleich läuft.") } else e.exceptionOrNull()?.let { b.schliessen(); Meldung.zeigen(a, it.message ?: "Das ging nicht.") } } }.start()
            }
        }.start()
    }
}

/** Alles zu OneDrive an einem Ort: verbinden, Stand, was fehlt, was gesichert ist. */
class WolkeSeite(c: Context) : android.widget.FrameLayout(c), Schicht {
    override val leisten get() = true
    private val s = c.spalte(); private var weg = false; private var standText: android.widget.TextView? = null
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val r = c.spalte(); addView(r, rahmen())
        r.addView(android.widget.LinearLayout(c).apply { gravity = android.view.Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(4), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.titel("OneDrive", 23f)) })
        r.addView(android.widget.ScrollView(c).apply { addView(s) }, lin(VOLL, 0, 1f)); Wolke.bereit(c); bauen()
    }
    private fun bauen() {
        val c = context; val a = c.act; s.removeAllViews(); s.setPadding(0, 0, 0, Rand.unten + dp(24)); standText = null; lauf = null
        fun absatz(t: String) = s.addView(c.text(t, 15.5f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), dp(12)); setLineSpacing(0f, 1.2f) })
        if (!Wolke.angemeldet(c)) {
            absatz("Piks zeigt dir, welche Bilder und Videos schon in deinem OneDrive liegen und welche noch nicht.")
            absatz("Verglichen wird der Inhalt, nicht der Name: Als gesichert gilt nur, was dort in gleicher Größe und mit gleicher Prüfsumme liegt. Im Zweifel gilt ein Bild als nicht gesichert.")
            absatz("Piks darf in OneDrive erst einmal nur lesen. Hochladen kannst du später eigens erlauben; geändert oder gelöscht wird dort nie etwas.")
            s.addView(c.knopf("Mit OneDrive verbinden", true) { Wolke.anmelden(a) { if (!weg) { bauen(); abgleich() } } }, lin(VOLL, dp(54)).apply { setMargins(dp(20), dp(8), dp(20), 0) }); return
        }
        val of = Wolke.offene(); val si = Wolke.sichere(); val nie = Wolke.zuletzt(c) == 0L
        standText = c.text(if (Wolke.laeuft) Wolke.status.ifEmpty { "Der Abgleich läuft …" } else if (nie) "Noch nicht abgeglichen" else Wolke.status, 16f, Stil.GOLD, 500).apply { setPadding(dp(20), dp(6), dp(20), dp(2)) }; s.addView(standText)
        s.addView(c.text(if (nie) "Der erste Abgleich kann ein paar Minuten dauern." else "Stand: ${Tag.voll(Wolke.zuletzt(c))}", 13.5f, Stil.MATT).apply { setPadding(dp(20), 0, dp(20), dp(10)) })
        s.addView(c.zeile(R.drawable.ic_wolke, "Noch nicht gesichert", if (of.isEmpty()) "Es fehlt nichts" else bytes(of.sumOf { it.groesse }), zahl(of.size)) { if (of.isNotEmpty()) a.schichtAuf(RasterSeite(c, "Nicht in OneDrive", { Wolke.offene() })) })
        val ge = Wolke.gesperrte(); if (ge.isNotEmpty()) { val weg = Sicht.versteckt; val zu = ge.filter { it.id !in weg }; s.addView(c.zeile(R.drawable.ic_schloss, "Ohne Online-Freigabe", "Lädt Piks nicht hoch: aus dem Tresor geholt, nicht in der Galerie oder von Hand gesperrt", zahl(ge.size)) { if (zu.isNotEmpty()) a.schichtAuf(RasterSeite(c, "Ohne Online-Freigabe", { Wolke.gesperrte().let { l -> val w = Sicht.versteckt; l.filter { it.id !in w } } })) else Meldung.zeigen(a, "Diese Bilder bleiben für sich. Zu finden sind sie in ihrem Ordner oder Album.") }) }
        s.addView(c.zeile(R.drawable.ic_haken, "In OneDrive gesichert", if (si.isEmpty()) "" else bytes(si.sumOf { it.groesse }) + " belegen sie am Handy", zahl(si.size)) { if (si.isNotEmpty()) gesichertOeffnen() })
        s.addView(c.zeile(R.drawable.ic_drehen, "Neu abgleichen", "Piks gleicht auch von selbst einmal am Tag ab") { abgleich() })
        s.addView(c.bereich("Hochladen"))
        val ar = Arbeit.stand
        if (ar != null && ar.laeuft && Arbeit.art == Arbeit.DATEN) { lauf = c.zeile(R.drawable.ic_wolke, if (ar.titel.startsWith("Hochladen")) "Hochladen läuft" else ar.titel, ar.text, "Abbrechen", Stil.GOLD) { Arbeit.abbrechen() }; s.addView(lauf) }
        else if (!Wolke.darfHochladen(c)) s.addView(c.zeile(R.drawable.ic_hoch, "Hochladen erlauben", "Dann kann Piks Fehlendes selbst sichern") {
            Blatt(c).titel("Hochladen erlauben?", "Piks bekommt dann einen eigenen Ordner in deinem OneDrive und darf nur dorthin hochladen. Jede Datei wird danach mit Prüfsumme gegengeprüft. Piks ändert und löscht in OneDrive nichts. Du meldest dich dafür noch einmal an.").knoepfe("Erlauben") { Wolke.anmelden(a, true) { if (!weg) { bauen(); abgleich() } } }.zeigen() })
        else s.addView(c.zeile(R.drawable.ic_hoch, "Fehlendes hochladen", if (of.isEmpty()) "Es fehlt nichts" else "${zahl(of.size)} Dateien, " + bytes(of.sumOf { it.groesse })) { if (of.isEmpty()) Meldung.zeigen(a, "Alles ist schon in OneDrive.") else hochFragen(of) })
        s.addView(c.bereich("Anzeige"))
        s.addView(c.schalter("Im Raster markieren, was noch fehlt", "Kleine durchgestrichene Wolke oben links am Bild", Wolke.marke) { Wolke.markeSetzen(c, it); Lager.neu() })
        s.addView(c.text("Im Vollbild steht der Stand unter „Details“.", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(2), dp(20), dp(8)) })
        s.addView(c.bereich("Konto"))
        s.addView(c.zeile(null, "Von OneDrive abmelden", "Deine Dateien dort bleiben unberührt") { Wolke.abmelden(c); bauen(); Lager.neu() })
    }
    private var lauf: android.widget.LinearLayout? = null
    private val arbeit: (Arbeit.Stand) -> Unit = { st -> if (!weg) { if (!st.laeuft) bauen() else if (lauf?.parent != null) lauf?.findViewWithTag<android.widget.TextView>("z")?.text = st.text else if (Arbeit.art == Arbeit.DATEN) bauen() } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Arbeit.hoerer += arbeit }
    private fun hochFragen(of: List<Medium>) {
        val c = context; val a = c.act; var wlan = Einst.an(c, "hoch_wlan", true); val fotos = of.filter { it.art == BILD }
        val b = Blatt(c).titel("Nach OneDrive hochladen", "Piks prüft jede Datei danach mit Prüfsumme. In OneDrive wird nichts überschrieben oder gelöscht.")
        val wo = c.text("Ziel: wird nachgesehen …", 14f, Stil.MATT).apply { setPadding(dp(20), 0, dp(20), dp(6)) }; b.dazu(wo)
        Thread { val o = Wolke.zielOrdner(c); haupt.post { wo.text = "Ziel in OneDrive: $o, ein Ordner je Jahr" } }.start()
        b.dazu(c.schalter("Nur im WLAN", "Unterwegs wartet Piks, statt mobile Daten zu verbrauchen", wlan) { wlan = it; Einst.setze(c, "hoch_wlan", it) })
        b.zeile(R.drawable.ic_hoch, "Alles Fehlende", "${zahl(of.size)} Dateien, " + bytes(of.sumOf { it.groesse })) { Wolke.hochladenStart(a, of, wlan); haupt.post { bauen() } }
        if (fotos.isNotEmpty() && fotos.size < of.size) b.zeile(R.drawable.ic_bild, "Nur Fotos", "${zahl(fotos.size)} Dateien, " + bytes(fotos.sumOf { it.groesse })) { Wolke.hochladenStart(a, fotos, wlan); haupt.post { bauen() } }
        b.zeigen()
    }
    private fun abgleich() { val a = context.act; if (Wolke.laeuft) { Meldung.zeigen(a, "Der Abgleich läuft schon."); return }
        Wolke.abgleichen(a, { if (!weg) standText?.text = Wolke.status }) { f -> if (!weg) { bauen(); Meldung.zeigen(a, f ?: Wolke.status) } }; standText?.text = "Der Abgleich läuft …" }
    /** Wer hier löscht, verlässt sich auf den Stand – darum vorher frisch abgleichen. */
    private fun gesichertOeffnen() {
        val a = context.act; val auf = { a.schichtAuf(RasterSeite(a, "In OneDrive gesichert", { Wolke.sichere() })); Meldung.zeigen(a, "Diese liegen geprüft in OneDrive. Löschst du sie hier, bleiben sie dort.", ms = 7000) }
        if (System.currentTimeMillis() - Wolke.zuletzt(a) < 600_000) { auf(); return }
        if (Wolke.laeuft) { Meldung.zeigen(a, "Der Abgleich läuft noch. Gleich nochmal versuchen."); return }
        Meldung.zeigen(a, "Piks prüft erst den aktuellen Stand in OneDrive …", ms = 20000); Wolke.abgleichen(a, {}) { f -> if (!weg) { bauen(); if (f == null) auf() else Meldung.zeigen(a, f) } }
    }
    override fun datenNeu() { if (!weg) bauen() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true; Arbeit.hoerer -= arbeit }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
}
