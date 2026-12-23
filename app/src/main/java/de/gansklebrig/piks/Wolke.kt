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
 * Zeigt, was schon in OneDrive liegt – nur lesend. „Gesichert“ gilt NUR bei gleicher Größe UND gleicher Prüfsumme;
 * im Zweifel gilt ein Bild als nicht gesichert. Anmeldung mit Gerätecode, Schlüssel verschlüsselt im Android-Schlüsselspeicher.
 */
object Wolke {
    private const val ID = "fb02b18f-1ec3-45cd-8b11-67953a4e34d4"   // dieselbe Registrierung wie „Doppelt weg“
    private const val AUTH = "https://login.microsoftonline.com/consumers/oauth2/v2.0"; private const val GRAPH = "https://graph.microsoft.com/v1.0"
    private const val RECHT = "Files.Read offline_access"
    class Fehler(s: String) : Exception(s)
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
    fun code(): Code { val a = frage("$AUTH/devicecode", mapOf("client_id" to ID, "scope" to RECHT)); if (a.code != 200) throw Fehler("Microsoft gibt gerade keinen Code aus.")
        return Code(a.j.getString("device_code"), a.j.getString("user_code"), a.j.optString("verification_uri", "https://www.microsoft.com/link"), a.j.optInt("interval", 5), System.currentTimeMillis() + a.j.optInt("expires_in", 900) * 1000L) }
    fun warten(c: Context, g: Code, ab: () -> Boolean): Boolean {
        var t = g.takt
        while (!ab() && System.currentTimeMillis() < g.ablauf) {
            Thread.sleep(t * 1000L); if (ab()) return false
            val a = try { frage("$AUTH/token", mapOf("grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "client_id" to ID, "device_code" to g.geraet)) } catch (_: Fehler) { continue }
            if (a.code == 200) { merken(c, a.j); return true }
            when (a.j.optString("error")) { "authorization_pending" -> {}; "slow_down" -> t += 5; else -> throw Fehler("Die Anmeldung hat nicht geklappt. Bitte nochmal versuchen.") }
        }
        return false
    }
    private fun merken(c: Context, j: JSONObject) { val e = p(c).edit().putString("access", zu(j.getString("access_token"))).putLong("ablauf", System.currentTimeMillis() + (j.optLong("expires_in", 3600) - 120) * 1000); if (j.has("refresh_token")) e.putString("refresh", zu(j.getString("refresh_token"))); e.apply() }
    private fun token(c: Context): String {
        auf(p(c).getString("access", null))?.let { if (System.currentTimeMillis() < p(c).getLong("ablauf", 0)) return it }
        val r = auf(p(c).getString("refresh", null)) ?: throw Fehler("Bitte neu bei OneDrive anmelden.")
        val a = frage("$AUTH/token", mapOf("grant_type" to "refresh_token", "client_id" to ID, "refresh_token" to r, "scope" to RECHT))
        if (a.code != 200) { if (a.j.optString("error") == "invalid_grant") abmelden(c); throw Fehler("Bitte neu bei OneDrive anmelden.") }
        merken(c, a.j); return a.j.getString("access_token")
    }
    fun abmelden(c: Context) { probe = false; p(c).edit().clear().apply(); liste(c).delete(); gesichert = null; geprueft = emptySet(); status = "" }

    // ---------- Abgleich ----------
    private fun liste(c: Context) = java.io.File(c.filesDir, "wolke.tsv")
    fun abgleichen(c0: Context, melden: () -> Unit, fertig: (String?) -> Unit) {
        if (probe) { probeStand(); Lager.neu(); haupt.post { melden(); fertig(null) }; return }
        val c = c0.applicationContext; synchronized(this) { if (laeuft) return; laeuft = true }
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            val e = runCatching {
                val m = HashMap<String, String>(); val alt = p(c).getString("delta", null)
                if (alt != null) runCatching { liste(c).forEachLine { val i = it.indexOf('\t'); if (i > 0) m[it.substring(0, i)] = it.substring(i + 1) } }
                val neu = "$GRAPH/me/drive/root/delta?\$select=id,name,size,file,deleted"; var u = if (alt != null && m.isNotEmpty()) alt else { m.clear(); neu }; var n = 0; var v = 0
                while (true) {
                    val a = frage(u, token = token(c))
                    if (a.code == 410) { m.clear(); u = neu; continue }
                    if (a.code == 401) { p(c).edit().remove("access").apply(); if (++v > 2) throw Fehler("Bitte neu bei OneDrive anmelden."); continue }
                    if (a.code == 429 || a.code >= 500) { if (++v > 8) throw Fehler("OneDrive antwortet gerade nicht."); Thread.sleep(maxOf(a.warten, 5) * 1000L); continue }
                    if (a.code != 200) throw Fehler("OneDrive meldet Fehler ${a.code}."); v = 0
                    val l = a.j.optJSONArray("value"); if (l != null) for (i in 0 until l.length()) { val o = l.getJSONObject(i); val id = o.optString("id"); val h = o.optJSONObject("file")?.optJSONObject("hashes")?.optString("quickXorHash", "") ?: ""; if (o.has("deleted") || h.isEmpty()) m.remove(id) else { m[id] = "$h|${o.optLong("size", -1)}"; n++ } }
                    status = "OneDrive wird gelesen: ${zahl(m.size)} Dateien"; melden()
                    val w = a.j.optString("@odata.nextLink", ""); if (w.isNotEmpty()) { u = w; continue }
                    val t = java.io.File(c.filesDir, "wolke.neu"); t.bufferedWriter().use { o -> m.forEach { (k, x) -> o.write("$k\t$x\n") } }; if (!t.renameTo(liste(c))) throw Fehler("Speicher voll")
                    p(c).edit().putString("delta", a.j.optString("@odata.deltaLink").ifEmpty { null }).putLong("stand", System.currentTimeMillis()).apply(); break
                }
                val da = m.values.toHashSet(); val gr = HashSet<Long>(); da.forEach { gr += it.substringAfterLast('|').toLong() }
                val hash = HashMap<Long, Triple<Long, Long, String>>(); Lager.db.rawQuery("SELECT id, groesse, geaendert, hash FROM wolke", null).use { while (it.moveToNext()) hash[it.getLong(0)] = Triple(it.getLong(1), it.getLong(2), it.getString(3)) }
                val gut = HashSet<Long>(); val pr = HashSet<Long>(); val alle = Lager.alle
                for ((i, x) in alle.withIndex()) {
                    if (i % 50 == 0) { status = "Vergleiche ${zahl(i)} von ${zahl(alle.size)}"; melden() }
                    pr += x.id; if (x.groesse !in gr) continue
                    val h = hash[x.id]?.takeIf { it.first == x.groesse && it.second == x.geaendert }?.third ?: summe(c, x)?.also { Lager.db.execSQL("INSERT OR REPLACE INTO wolke VALUES(?,?,?,?)", arrayOf<Any>(x.id, x.groesse, x.geaendert, it)) } ?: continue
                    if ("$h|${x.groesse}" in da) gut += x.id
                }
                geprueft = pr; gesichert = gut; status = "${zahl(gut.size)} von ${zahl(alle.size)} in OneDrive gesichert"; p(c).edit().putStringSet("gut", gut.mapTo(HashSet()) { it.toString() }).putString("status", status).apply()
            }
            laeuft = false; Lager.neu(); haupt.post { melden(); fertig(e.exceptionOrNull()?.let { (it as? Fehler)?.message ?: "Der Abgleich ist fehlgeschlagen." }) }
        }, "wolke").start()
    }
    private fun summe(c: Context, m: Medium): String? = runCatching {
        val u = Exif.original(c, m); val q = QuickXor(); var n = 0L
        c.contentResolver.openInputStream(u)!!.use { i -> val b = ByteArray(1 shl 17); while (true) { val k = i.read(b); if (k < 0) break; q.update(b, 0, k); n += k } }
        if (n != m.groesse) null else q.base64()
    }.getOrNull()
    fun bereit(c: Context) { marke = Einst.an(c, "wolke_marke", true); if (gesichert == null && angemeldet(c)) { val s = p(c).getStringSet("gut", null); if (s != null) { gesichert = s.mapTo(HashSet()) { it.toLong() }; geprueft = Lager.alle.filter { it.geaendert < zuletzt(c) }.mapTo(HashSet()) { it.id }; status = p(c).getString("status", "") ?: "" } } }
    /** null = unbekannt (nicht angemeldet oder noch nicht geprüft) */
    fun stand(m: Medium): Boolean? { val g = gesichert ?: return null; return if (m.id in g) true else if (m.id in geprueft) false else null }
    fun sichere(): List<Medium> = if (gesichert == null) emptyList() else Lager.alle.filter { stand(it) == true }
    fun offene(): List<Medium> = if (gesichert == null) emptyList() else Lager.alle.filter { stand(it) != true }

    fun anmelden(a: MainActivity, fertig: () -> Unit) {
        Meldung.zeigen(a, "Einen Moment …", ms = 8000)
        Thread {
            val r = runCatching { code() }
            haupt.post {
                val g = r.getOrNull() ?: run { Meldung.zeigen(a, r.exceptionOrNull()?.message ?: "Das ging nicht."); return@post }
                var ab = false
                val b = Blatt(a) { ab = true }.titel("Mit OneDrive verbinden", "Tippe auf „Anmeldeseite öffnen“ und gib dort diesen Code ein. Er ist schon kopiert. Piks darf danach nur lesen, nichts ändern oder löschen.")
                b.dazu(a.text(g.code, 32f, Stil.GOLD, 600).apply { gravity = android.view.Gravity.CENTER; letterSpacing = .12f; setPadding(0, a.dp(12), 0, a.dp(4)) })
                b.dazu(a.knopf("Anmeldeseite öffnen", true) { a.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Code", g.code)); runCatching { a.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(g.url))) } }, lin().apply { setMargins(a.dp(20), a.dp(12), a.dp(20), a.dp(8)) }).zeigen()
                Thread { val e = runCatching { warten(a, g) { ab } }; haupt.post { if (e.getOrDefault(false)) { b.schliessen(); fertig(); Meldung.zeigen(a, "Mit OneDrive verbunden. Der Abgleich läuft.") } else e.exceptionOrNull()?.let { b.schliessen(); Meldung.zeigen(a, it.message ?: "Das ging nicht.") } } }.start()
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
        val c = context; val a = c.act; s.removeAllViews(); s.setPadding(0, 0, 0, Rand.unten + dp(24)); standText = null
        fun absatz(t: String) = s.addView(c.text(t, 15.5f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), dp(12)); setLineSpacing(0f, 1.2f) })
        if (!Wolke.angemeldet(c)) {
            absatz("Piks zeigt dir, welche Bilder und Videos schon in deinem OneDrive liegen und welche noch nicht.")
            absatz("Verglichen wird der Inhalt, nicht der Name: Als gesichert gilt nur, was dort in gleicher Größe und mit gleicher Prüfsumme liegt. Im Zweifel gilt ein Bild als nicht gesichert.")
            absatz("Piks darf in OneDrive nur lesen. Es kann dort nichts ändern, löschen oder hochladen.")
            s.addView(c.knopf("Mit OneDrive verbinden", true) { Wolke.anmelden(a) { if (!weg) { bauen(); abgleich() } } }, lin(VOLL, dp(54)).apply { setMargins(dp(20), dp(8), dp(20), 0) }); return
        }
        val of = Wolke.offene(); val si = Wolke.sichere(); val nie = Wolke.zuletzt(c) == 0L
        standText = c.text(if (Wolke.laeuft) Wolke.status.ifEmpty { "Der Abgleich läuft …" } else if (nie) "Noch nicht abgeglichen" else Wolke.status, 16f, Stil.GOLD, 500).apply { setPadding(dp(20), dp(6), dp(20), dp(2)) }; s.addView(standText)
        s.addView(c.text(if (nie) "Der erste Abgleich kann ein paar Minuten dauern." else "Stand: ${Tag.voll(Wolke.zuletzt(c))}", 13.5f, Stil.MATT).apply { setPadding(dp(20), 0, dp(20), dp(10)) })
        s.addView(c.zeile(R.drawable.ic_wolke, "Noch nicht gesichert", if (of.isEmpty()) "Alles ist in OneDrive" else bytes(of.sumOf { it.groesse }), zahl(of.size)) { if (of.isNotEmpty()) a.schichtAuf(RasterSeite(c, "Nicht in OneDrive", { Wolke.offene() })) })
        s.addView(c.zeile(R.drawable.ic_haken, "In OneDrive gesichert", if (si.isEmpty()) "" else bytes(si.sumOf { it.groesse }) + " belegen sie am Handy", zahl(si.size)) { if (si.isNotEmpty()) gesichertOeffnen() })
        s.addView(c.zeile(R.drawable.ic_drehen, "Neu abgleichen", "Piks gleicht auch von selbst einmal am Tag ab") { abgleich() })
        s.addView(c.bereich("Anzeige"))
        s.addView(c.schalter("Im Raster markieren, was noch fehlt", "Kleine durchgestrichene Wolke oben links am Bild", Wolke.marke) { Wolke.markeSetzen(c, it); Lager.neu() })
        s.addView(c.text("Im Vollbild steht der Stand unter „Details“.", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(2), dp(20), dp(8)) })
        s.addView(c.bereich("Konto"))
        s.addView(c.zeile(null, "Von OneDrive abmelden", "Deine Dateien dort bleiben unberührt") { Wolke.abmelden(c); bauen(); Lager.neu() })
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
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
}
