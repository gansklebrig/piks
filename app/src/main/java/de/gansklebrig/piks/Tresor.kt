package de.gansklebrig.piks

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.text.InputType
import android.util.Base64
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Privater Bereich mit eigenem Passwort. Die Dateien liegen im geschützten Speicher dieser App und sind zusätzlich verschlüsselt ([Safe]), auch Name und Datum.
 * Beim Ansehen wird nur im Arbeitsspeicher entschlüsselt. Was im Tresor liegt, ist genau das, was als `*.piks` im Ordner liegt; die Tabelle `tresor` gibt es nur noch
 * für Dateien aus der Zeit vor dem Passwort. Hochgeladen wird nur, wenn der Nutzer es einschaltet, und nur verschlüsselt.
 */
object Tresor {
    private fun ordner() = File(Lager.ctx.filesDir, "tresor").apply { mkdirs() }
    private fun schluesselDatei() = File(ordner(), "schluessel.txt")
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("tresor", Context.MODE_PRIVATE)
    @Volatile private var haupt: ByteArray? = null
    /** Der Schlüssel liegt gerade im Speicher */
    val offen get() = haupt != null
    private val angaben = ConcurrentHashMap<String, Medium>()
    fun eingerichtet() = schluesselDatei().exists()
    private fun kennung() = Safe.Huelle.lies(schluesselDatei().readText()).kennung
    private fun dateien() = ordner().listFiles { f -> f.name.endsWith(Safe.ENDUNG) }?.toList() ?: emptyList()
    fun anzahl() = dateien().size + altZahl() + Eingang.briefe(ordner()).size
    private fun altZahl() = Lager.db.rawQuery("SELECT COUNT(*) FROM tresor", null).use { it.moveToFirst(); it.getInt(0) }
    fun zu() { if (haupt == null) return; haupt = null; faecher = null; angaben.clear(); Vorschau.leeren(); synchronized(leihen) { if (nutzer == 0) leihen.clear() } }

    // ---------- Für Filme ----------
    /** Nummer → Aufnahme für [Kammer]; bleibt, solange der Tresor offen ist oder ein Film daraus gerechnet wird */
    private val leihen = HashMap<Long, Medium>(); private var nutzer = 0; private var pfand: ByteArray? = null
    /** Hält den Schlüssel für eine Rechnung fest: Der Tresor darf sich inzwischen schließen. Beim Anstellen nehmen, danach immer schließen. */
    class Pfand internal constructor(internal val k: ByteArray) : AutoCloseable { private var da = true; override fun close() { synchronized(leihen) { if (!da) return; da = false; k.fill(0); if (--nutzer == 0) { pfand = null; if (!offen) leihen.clear() } } } }
    fun pfand(): Pfand { val k = haupt?.clone() ?: throw Arbeit.Grund("Der Tresor ist zu."); synchronized(leihen) { nutzer++; if (pfand == null) pfand = k.clone() }; return Pfand(k) }
    internal fun oeffnenFuer(kennung: String): Safe.Offen { val d = datei(kennung); val k = haupt ?: synchronized(leihen) { pfand?.clone() } ?: throw Safe.Falsch("Der Tresor ist zu."); return Safe.Offen(k, d) }
    /** Wo die verschlüsselte Datei zu dieser Kennung liegt; [Umkehr.VORN] = umgedrehter Zwischenfilm */
    private fun datei(kennung: String): File { java.util.UUID.fromString(kennung.removePrefix(Umkehr.VORN)); return File(if (kennung.startsWith(Umkehr.VORN)) Umkehr.ordner(Lager.ctx) else ordner(), kennung + Safe.ENDUNG) }
    internal fun art(kennung: String) = if (kennung.startsWith(Umkehr.VORN)) "video/mp4" else synchronized(leihen) { leihen.values.firstOrNull { it.uri.lastPathSegment == kennung }?.mime }
    /** Dieselben Aufnahmen, wie ein Film sie braucht */
    fun fuerFilm(l: List<Medium>): List<Medium> = l.filter { it.datei != null && verschlossen(it.datei) }.map { m -> synchronized(leihen) { leihen.getOrPut(m.id) { Medium(m.id, m.art, Uri.parse("content://${Kammer.ADRESSE}/${kenn(m)}"), m.name, "Tresor", m.datum, m.breite, m.hoehe, m.groesse, m.dauer, m.mime, m.geaendert) } } }
    /** Aus der Galerie oder, solange er offen ist, aus dem Tresor */
    fun medium(id: Long): Medium? = Lager.nachId[id] ?: synchronized(leihen) { leihen[id] }
    fun schluesselFuerEntwurf() = haupt?.clone()
    fun vorschau(m: Medium, px: Int): android.graphics.Bitmap? = if (m.art == VIDEO) MediaMetadataRetriever().let { r -> try { r.setDataSource(quelle(datei(m.uri.lastPathSegment!!))); r.getScaledFrameAtTime(Vorschau.stelle(r), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px) } finally { r.release() } }
        else android.graphics.ImageDecoder.decodeBitmap(bild(datei(m.uri.lastPathSegment!!))) { d, i, _ -> val z = px.toFloat() / minOf(i.size.width, i.size.height); if (z < 1f) d.setTargetSize(maxOf(1, (i.size.width * z).toInt()), maxOf(1, (i.size.height * z).toInt())); d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE }
    /** Der Ordner, aus dem die meisten dieser Aufnahmen kommen */
    fun filmOrdner(l: List<Medium>): String { val f = faecher(); return l.filter { it.geheim }.groupingBy { f.lage(it.uri.lastPathSegment!!) }.eachCount().maxByOrNull { it.value }?.key ?: "" }
    /** Der fertige Film: geprüft verschlüsselt ablegen, auch wenn der Tresor inzwischen zu ist */
    fun filmAblegen(p: Pfand, f: File, name: String, wohin: String, b: Int, h: Int, dauer: Long, datum: Long = System.currentTimeMillis(), mime: String = "video/mp4") { val n = hineinSchreiben(p.k, Medium(0, if (mime.startsWith("video/")) VIDEO else BILD, Uri.EMPTY, name, if (mime.startsWith("video/")) "Movies/Piks" else "Pictures/Piks", datum, b, h, f.length(), dauer, mime, datum)) { f.inputStream() }
        if (wohin.isNotEmpty()) runCatching { ordnen(p.k) { it.legen(listOf(n.name.removeSuffix(Safe.ENDUNG)), wohin) } }.onFailure { android.util.Log.w("piks", "Film einordnen", it) }; p(Lager.ctx).edit().putBoolean("film_neu", true).apply() }
    /** Wohin das Ergebnis einer Bearbeitung kommt, wenn etwas aus dem Tresor dabei ist: wieder dorthin, in denselben Ordner. Beim Anstellen holen, danach immer schließen. */
    class Ablage internal constructor(private val pf: Pfand, private val wohin: String) : AutoCloseable {
        private fun MediaMetadataRetriever.zahl(k: Int): Long = extractMetadata(k)?.toLongOrNull() ?: 0L
        fun video(f: File, name: String, datum: Long) { val r = MediaMetadataRetriever(); val b: Int; val h: Int; val d: Long
            try { r.setDataSource(f.path); val x = r.zahl(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(); val y = r.zahl(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt(); val quer = r.zahl(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L; b = if (quer) y else x; h = if (quer) x else y; d = r.zahl(MediaMetadataRetriever.METADATA_KEY_DURATION) } finally { r.release() }
            filmAblegen(pf, f, "$name.mp4", wohin, b, h, d, datum); Lager.neu() }
        fun foto(f: File, name: String, datum: Long, mime: String = "image/jpeg") { val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }; android.graphics.BitmapFactory.decodeFile(f.path, o); filmAblegen(pf, f, name, wohin, o.outWidth, o.outHeight, 0, datum, mime); Lager.neu() }
        override fun close() = pf.close()
    }
    /** null = nichts davon kommt aus dem Tresor */
    fun ablage(l: List<Medium>): Ablage? = l.filter { it.geheim }.takeIf { it.isNotEmpty() }?.let { val p = pfand(); try { Ablage(p, filmOrdner(it)) } catch (e: Throwable) { p.close(); throw e } }
    /** Einen umgedrehten Zwischenfilm verschlüsselt neben die anderen legen */
    internal fun umkehrAblegen(p: Pfand, f: File, kennung: String) { val z = datei(kennung); val t = File(z.path + ".teil"); try { val (n, sha) = f.inputStream().use { i -> Safe.schreiben(p.k, i, t) { "{}" } }; if (n != f.length() || !Safe.stimmt(p.k, t, n, sha) || !t.renameTo(z)) throw IllegalStateException("Speicher") } finally { t.delete() } }
    /** Auswahl für ein Projekt: gehört es zum Tresor, stehen auch dessen Aufnahmen da */
    fun wahl(mit: Boolean): List<Medium> = if (mit && offen) (fuerFilm(liste()) + Sicht.sichtbar).sortedByDescending { it.datum } else Sicht.sichtbar

    // ---------- Lesen ----------
    private fun verschlossen(f: File) = f.name.endsWith(Safe.ENDUNG)
    private fun schluessel() = haupt ?: throw Safe.Falsch("Der Tresor ist zu.")
    /** Hintergrund-Thread oder kurz: nur die Köpfe der Dateien werden gelesen */
    fun liste(): List<Medium> { val h = haupt ?: return emptyList(); val l = ArrayList<Medium>()
        for (f in dateien()) angaben[f.name]?.let { l += it } ?: runCatching { Safe.Offen(h, f).use { o -> val j = JSONObject(o.angaben); Medium(-(1L shl 41) - (java.util.UUID.fromString(f.name.removeSuffix(Safe.ENDUNG)).mostSignificantBits ushr 24), j.getInt("a"), Uri.fromFile(f), j.getString("n"), j.optString("p"), j.optLong("d"), j.optInt("b"), j.optInt("h"), o.laenge, j.optLong("l"), j.optString("m"), f.lastModified(), f) } }
            .onSuccess { if (haupt != null) angaben[f.name] = it; l += it }.onFailure { android.util.Log.w("piks", "Tresordatei nicht lesbar: ${it.message}") }
        return (l + Lager.tresor()).sortedByDescending { it.datum } }
    // ---------- Ordner ----------
    @Volatile private var faecher: Faecher? = null
    private fun ordnungDatei() = File(ordner(), Faecher.DATEI)
    private fun kenn(m: Medium) = m.datei!!.name.removeSuffix(Safe.ENDUNG)
    private fun faecher(): Faecher { faecher?.let { return it }; val h = haupt ?: return Faecher(); return synchronized(this) { (Faecher.laden(h, ordnungDatei()) ?: Faecher()).also { if (haupt != null) faecher = it } } }
    private fun ordnen(k: ByteArray? = haupt, tun: (Faecher) -> Unit) { if (k == null) return; synchronized(this) { val f = Faecher.laden(k, ordnungDatei()) ?: Faecher(); val vor = f.text(); tun(f); if (f.text() != vor) Faecher.sichern(k, ordnungDatei(), f); if (haupt != null) faecher = f } }
    private fun ordnenDann(a: MainActivity, danach: () -> Unit = {}, tun: (Faecher) -> Unit) = Lager.io.execute { val e = runCatching { ordnen(tun = tun) }; Lager.neu(); imHaupt(a) { if (e.isFailure) Meldung.zeigen(a, "Das ließ sich nicht speichern. Ist der Speicher voll?") else danach() } }
    /** Was genau in diesem Ordner liegt; „“ = lose im Tresor */
    fun liste(fach: String): List<Medium> { val f = faecher(); return liste().filter { f.lage(kenn(it)) == fach } }
    class Fach(val pfad: String, val anzahl: Int, val bild: Medium?) { val name get() = Ordner.schoen(pfad.substringAfterLast('/')) }
    fun faecherIn(fach: String): List<Fach> { val f = faecher(); val l = liste(); return f.kinder(fach).map { p -> val d = l.filter { Faecher.unter(f.lage(kenn(it)), p) }; Fach(p, d.size, f.titelVon(p)?.let { t -> l.firstOrNull { kenn(it) == t } } ?: d.firstOrNull()) }.sortedBy { it.name.lowercase() } }
    private fun schoen(p: String) = p.split('/').joinToString(" › ") { Ordner.schoen(it) }
    fun neuesFach(a: MainActivity, oben: String, fertig: (String) -> Unit = {}) = Blatt.eingabe(a, "Neuer Ordner im Tresor", "", "Name des Ordners", "Anlegen") { t -> val n = Faecher.sauber(t); if (n.isEmpty()) Meldung.zeigen(a, "Dieser Name geht nicht.") else { val p = Faecher.dazu(oben, n); ordnenDann(a, { fertig(p) }) { it.anlegen(p) } } }
    fun verschieben(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) { val f = faecher(); val hier = l.map { f.lage(kenn(it)) }.distinct().singleOrNull()
        fun hin(p: String) = ordnenDann(a, { danach(); Meldung.zeigen(a, (if (l.size == 1) "Liegt jetzt " else "${zahl(l.size)} liegen jetzt ") + if (p.isEmpty()) "lose im Tresor." else "in „${Ordner.schoen(p.substringAfterLast('/'))}“.") }) { it.legen(l.map(::kenn), p) }
        val b = Blatt(a).titel("In welchen Ordner?").zeile(R.drawable.ic_plus, "Neuer Ordner") { neuesFach(a, "") { hin(it) } }
        if (hier != "") b.zeile(R.drawable.ic_schloss, "In keinen Ordner", "Lose im Tresor") { hin("") }
        f.ordner.filter { it != hier }.forEach { p -> b.zeile(R.drawable.ic_ordner, schoen(p)) { hin(p) } }; b.zeigen() }
    /** [neu]: der Ordner heißt jetzt so; „“ = es gibt ihn nicht mehr */
    fun fachMenue(a: MainActivity, b: Blatt, p: String, neu: (String) -> Unit = {}) { val n = Ordner.schoen(p.substringAfterLast('/'))
        b.zeile(R.drawable.ic_film, "Film daraus machen", "Bleibt verschlüsselt im Tresor") { val f = faecher(); Aktionen.filmAus(a, n, fuerFilm(liste().filter { Faecher.unter(f.lage(kenn(it)), p) })) }
        b.zeile(R.drawable.ic_holen, "Ganzen Ordner herausholen", "Erscheint wieder in der Galerie, mit allen Unterordnern") { val f = faecher(); val l = liste().filter { Faecher.unter(f.lage(kenn(it)), p) }; if (l.isEmpty()) Meldung.zeigen(a, "In diesem Ordner liegt nichts.") else heraus(a, l, p) { if (faecher().let { x -> p !in x.ordner }) neu("") } }
        fun titel(q: () -> List<Medium>) = a.schichtAuf(RasterSeite(a, "Titelbild wählen", q, RasterSeite.WAHL).also { s -> s.gewaehlt = { m -> a.schichtAb(s, true); ordnenDann(a) { it.titel[p] = kenn(m) } } })
        if (liste().isNotEmpty()) b.zeile(R.drawable.ic_bild, "Titelbild wählen") { val hier = { val f = faecher(); liste().filter { Faecher.unter(f.lage(kenn(it)), p) } }; if (hier().isEmpty()) titel { liste() } else Blatt(a).titel("Titelbild wählen").zeile(R.drawable.ic_ordner, "Aus diesem Ordner") { titel(hier) }.zeile(R.drawable.ic_schloss, "Aus dem ganzen Tresor") { titel { liste() } }.zeigen() }
        if (faecher().titelVon(p) != null) b.zeile(R.drawable.ic_zuruecksetzen, "Titelbild wieder automatisch") { ordnenDann(a) { it.titel -= p } }
        b.zeile(R.drawable.ic_stift, "Umbenennen") { Blatt.eingabe(a, "Ordner umbenennen", n, "Name", "Umbenennen") { t -> val s = Faecher.sauber(t); if (s.isEmpty()) Meldung.zeigen(a, "Dieser Name geht nicht.") else { var z = p; ordnenDann(a, { neu(z) }) { z = it.umbenennen(p, s) } } } }
        b.zeile(R.drawable.ic_zu, "Ordner auflösen", "Die Bilder bleiben im Tresor, eine Ebene höher") { ordnenDann(a, { neu("") }) { it.aufloesen(p) } } }
    fun fachHalten(a: MainActivity, x: Fach) { val b = Blatt(a).titel(x.name); fachMenue(a, b, x.pfad); b.zeigen() }
    /** Ein Ordner vom Handy samt Unterordnern */
    fun ordnerHinein(a: MainActivity, pfad: String, l: List<Medium>, danach: () -> Unit = {}) { val name = Faecher.sauber(pfad.trim('/').substringAfterLast('/')).ifEmpty { "Ordner" }; hinein(a, l, danach) { m -> if (Faecher.unter(m.pfad, pfad)) Faecher.sauberPfad(name + m.pfad.substring(pfad.length)) else name } }
    fun albumHinein(a: MainActivity, album: String, l: List<Medium>, danach: () -> Unit = {}) { val n = Faecher.sauber(album).ifEmpty { "Album" }; hinein(a, l, danach) { n } }

    /** Der Inhalt einer Datei aus dem Tresor im Klartext */
    fun strom(f: File): InputStream = if (verschlossen(f)) Safe.Offen(schluessel(), f).strom().buffered(Safe.STUECK) else f.inputStream()
    fun bild(f: File): android.graphics.ImageDecoder.Source = if (verschlossen(f)) android.graphics.ImageDecoder.createSource(ByteBuffer.wrap(strom(f).use { it.readBytes() })) else android.graphics.ImageDecoder.createSource(f)
    /** Für Videos: Android liest Stück für Stück, ohne Zwischendatei */
    fun quelle(f: File): MediaDataSource { val o = if (verschlossen(f)) Safe.Offen(schluessel(), f) else null; val r = if (o == null) java.io.RandomAccessFile(f, "r") else null
        return object : MediaDataSource() { override fun readAt(pos: Long, b: ByteArray, off: Int, n: Int): Int = if (o != null) o.lies(pos, b, off, n) else synchronized(this) { r!!.seek(pos); r.read(b, off, n) }; override fun getSize() = o?.laenge ?: r!!.length(); override fun close() { o?.close(); r?.close() } } }

    // ---------- Aufschließen ----------
    fun aufschliessen(a: MainActivity, offen: () -> Unit) {
        if (haupt != null) { offen(); return }
        if (!eingerichtet()) { if (altZahl() > 0) handySperre(a) { einrichten(a, offen) } else einrichten(a, offen); return }
        if (fingerDa(a)) finger(a, offen) else passwort(a, offen)
    }
    /** Der alte Weg: nur noch, um vorhandene Bilder in den Tresor mit Passwort zu übernehmen */
    private fun handySperre(a: MainActivity, offen: () -> Unit) {
        val art = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (a.getSystemService(BiometricManager::class.java).canAuthenticate(art) == BiometricManager.BIOMETRIC_SUCCESS) BiometricPrompt.Builder(a).setTitle("Tresor öffnen").setAllowedAuthenticators(art).build().authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) = offen()
            override fun onAuthenticationError(code: Int, t: CharSequence) { if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) Meldung.zeigen(a, t.toString()) } })
        else Blatt(a).titel("Erst eine Displaysperre einrichten", "Im Tresor liegen schon Bilder. Damit nur du ein Passwort dafür festlegen kannst, muss in Android eine Displaysperre aktiv sein.")
            .knoepfe("Einstellungen öffnen") { runCatching { a.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } }.zeigen()
    }
    private fun feld(a: Context, hinweis: String) = Blatt.eingabefeld(a, "", hinweis).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; typeface = Stil.schrift(a); isSaveEnabled = false; importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS }
    private fun Blatt.felder(a: Context, l: List<EditText>, fertig: () -> Unit): Blatt { l.forEach { dazu(it, lin().apply { setMargins(a.dp(20), a.dp(4), a.dp(20), a.dp(4)) }) }
        dazu(a.schalter("Passwort zeigen", "", false) { an -> l.forEach { val s = it.selectionEnd; it.inputType = InputType.TYPE_CLASS_TEXT or if (an) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD; it.typeface = Stil.schrift(a); it.setSelection(s.coerceIn(0, it.length())) } })
        l.last().setOnEditorActionListener { _, x, _ -> if (x == EditorInfo.IME_ACTION_DONE) { fertig(); true } else false }; l.first().post { l.first().requestFocus(); a.getSystemService(InputMethodManager::class.java).showSoftInput(l.first(), 0) }; return this }
    private fun zeichen(f: EditText) = CharArray(f.length()).also { android.text.TextUtils.getChars(f.text, 0, f.length(), it, 0) }
    private fun warteZeit(c: Context): Long { val n = p(c).getInt("falsch", 0); if (n < 5) return 0; val seit = System.currentTimeMillis() - p(c).getLong("falschUm", 0); val soll = minOf(30_000L shl minOf(n - 5, 5), 600_000L); return if (seit < 0) soll else maxOf(0, soll - seit) }
    private fun passwort(a: MainActivity, offen: () -> Unit) {
        val f = feld(a, "Passwort"); lateinit var b: Blatt; var rechnet = false; val hinweis = a.text("", 14f, Stil.WARN).apply { setPadding(a.dp(20), a.dp(4), a.dp(20), a.dp(4)) }
        fun los() { if (rechnet || f.length() == 0) return; val w = warteZeit(a); if (w > 0) { hinweis.text = "Zu viele Versuche. Bitte noch ${(w + 999) / 1000} Sekunden warten."; return }; rechnet = true; hinweis.text = "Einen Moment …"; val pw = zeichen(f); val h = Safe.Huelle.lies(schluesselDatei().readText())
            Thread { val k = runCatching { Safe.auspacken(h, pw) }.getOrNull(); pw.fill('0'); if (k == null) p(a).edit().putInt("falsch", p(a).getInt("falsch", 0) + 1).putLong("falschUm", System.currentTimeMillis()).commit() else p(a).edit().putInt("falsch", 0).commit()
                imHaupt(a) { rechnet = false; if (k == null) { hinweis.text = "Das Passwort stimmt nicht."; f.selectAll() } else { haupt = k; b.schliessen(); offen() } } }.start() }
        b = Blatt(a).titel("Tresor öffnen").felder(a, listOf(f), ::los).dazu(hinweis); b.dazu(a.knopf("Öffnen", true) { los() }, lin().apply { setMargins(a.dp(20), a.dp(8), a.dp(20), a.dp(8)) })
        if (fingerDa(a)) b.zeile(R.drawable.ic_schloss, "Mit Fingerabdruck") { finger(a, offen) }
        b.zeigen()
    }
    private fun imHaupt(a: MainActivity, tun: () -> Unit) { de.gansklebrig.piks.haupt.post { if (!a.isDestroyed) tun() } }
    private fun neuesPasswort(a: MainActivity, titel: String, text: String, ja: String, dazu: (Blatt) -> Unit = {}, fertig: (CharArray) -> Unit) {
        val f = feld(a, "Passwort, mindestens 6 Zeichen"); val g = feld(a, "Noch einmal"); val hinweis = a.text("", 14f, Stil.WARN).apply { setPadding(a.dp(20), a.dp(4), a.dp(20), a.dp(4)) }; lateinit var b: Blatt
        fun los() { val x = zeichen(f); val y = zeichen(g); if (x.size < 6) hinweis.text = "Nimm mindestens 6 Zeichen." else if (!x.contentEquals(y)) hinweis.text = "Die beiden Eingaben sind verschieden." else { b.schliessen(); fertig(x) } }
        b = Blatt(a).titel(titel, text).felder(a, listOf(f, g), ::los).dazu(hinweis); b.dazu(a.knopf(ja, true) { los() }, lin().apply { setMargins(a.dp(20), a.dp(8), a.dp(20), a.dp(8)) }); dazu(b); b.zeigen()
    }
    private fun huelleSchreiben(h: Safe.Huelle) { val t = File(ordner(), "schluessel.neu"); java.io.FileOutputStream(t).use { it.write(h.text().toByteArray()); it.fd.sync() }; if (Safe.Huelle.lies(t.readText()).text() != h.text() || !t.renameTo(schluesselDatei())) throw Safe.Falsch("Der Speicher ist voll.") }
    private fun einrichten(a: MainActivity, offen: () -> Unit) = neuesPasswort(a, "Passwort für den Tresor", "Damit werden die Bilder und Videos im Tresor verschlüsselt. Schreib es dir auf: Ohne das Passwort kann niemand sie wiederherstellen, auch Piks nicht.", "Tresor anlegen", { b -> if (Wolke.angemeldet(a) && altZahl() == 0) b.zeile(R.drawable.ic_holen, "Früheren Tresor zurückholen", "Aus der Sicherung in OneDrive, mit dem Passwort von damals") { zurueckholen(a, offen) } }) { pw ->
        Thread { val e = runCatching { Rechnet.mit("Tresor wird angelegt") { lf -> if (dateien().isNotEmpty()) throw Safe.Falsch("Im Tresor liegen Dateien, aber der Schlüssel fehlt."); val k = Safe.zufall(32); val h = Safe.einpacken(k, pw, Safe.zufall(4).joinToString("") { "%02x".format(it) }); if (Safe.auspacken(h, pw)?.contentEquals(k) != true) throw Safe.Falsch("Der Schlüssel ließ sich nicht anlegen."); huelleSchreiben(h); umziehen(k, lf); k } }; pw.fill('0')
            imHaupt(a) { val k = e.getOrNull(); if (k == null) { if (eingerichtet()) Meldung.zeigen(a, "Ein Teil der Bilder wartet noch auf die Verschlüsselung. Öffne den Tresor noch einmal.") else Meldung.zeigen(a, e.exceptionOrNull()?.message ?: "Das ging nicht.") } else { haupt = k; offen(); if (fingerMoeglich(a)) Meldung.zeigen(a, "Tresor angelegt. Künftig auch mit Fingerabdruck öffnen?", "Ja", 9000) { fingerAn(a) } } } }.start() }
    /** Bilder aus der Zeit vor dem Passwort: verschlüsseln, gegenprüfen, erst dann die alte Datei löschen */
    private fun umziehen(k: ByteArray, lf: Rechnet.Lauf) { val l = Lager.tresor(); for ((i, m) in l.withIndex()) { lf.stand(i.toFloat() / l.size); hineinSchreiben(k, m) { m.datei!!.inputStream() }; Lager.db.execSQL("DELETE FROM tresor WHERE id=?", arrayOf<Any>(-m.id)); m.datei!!.delete() } }
    private val sortiert = java.util.concurrent.atomic.AtomicBoolean()
    /** Bei jedem Öffnen: Altes verschlüsseln und einsortieren, was ohne Passwort hineingelegt wurde */
    fun nachholen(a: MainActivity) { val k = haupt?.clone() ?: return; if (!sortiert.compareAndSet(false, true)) return
        Thread { var schlecht = 0; try { if (altZahl() > 0) { Rechnet.mit("Tresor wird verschlüsselt") { umziehen(k, it) }; Lager.neu() }; Eingang.schloss(k, ordner())
                if (Eingang.briefe(ordner()).isNotEmpty()) { schlecht = Rechnet.mit("Neues wird einsortiert") { lf -> Eingang.leeren(k, ordner(), { false }, { lf.stand(it) }) { m -> ordnen(k) { f -> m.forEach { (p, i) -> f.legen(i, p) } }; Lager.neu() } }; Lager.neu(); imHaupt(a) { if (wolkeAn(a)) sichern(a, false) } } else if (p(a).getBoolean("film_neu", false)) { p(a).edit().remove("film_neu").apply(); imHaupt(a) { if (wolkeAn(a)) sichern(a, false) } } } catch (e: Exception) { android.util.Log.w("piks", "Tresor nachholen", e) } finally { sortiert.set(false) }
            if (schlecht > 0) imHaupt(a) { Meldung.zeigen(a, if (schlecht == 1) "Eine Datei ist beschädigt und ließ sich nicht einsortieren." else "$schlecht Dateien sind beschädigt und ließen sich nicht einsortieren.") } }.start() }

    // ---------- Fingerabdruck ----------
    private const val STARK = BiometricManager.Authenticators.BIOMETRIC_STRONG
    private fun fingerMoeglich(c: Context) = c.getSystemService(BiometricManager::class.java).canAuthenticate(STARK) == BiometricManager.BIOMETRIC_SUCCESS
    private fun fingerDa(c: Context) = p(c).contains("finger") && fingerMoeglich(c)
    private fun fingerWeg(c: Context) { p(c).edit().remove("finger").apply(); runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("piks_tresor") } }
    private fun fingerPrompt(a: MainActivity, titel: String, c: Cipher, sonst: String, anders: () -> Unit, gut: (Cipher) -> Unit) = BiometricPrompt.Builder(a).setTitle(titel).setAllowedAuthenticators(STARK).setNegativeButton(sonst, a.mainExecutor) { _, _ -> anders() }.build()
        .authenticate(BiometricPrompt.CryptoObject(c), CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { r.cryptoObject?.cipher?.let(gut) }
            override fun onAuthenticationError(code: Int, t: CharSequence) { if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED && code != 13) { Meldung.zeigen(a, t.toString()); anders() } } })
    private fun fingerAn(a: MainActivity) { val k = haupt?.clone() ?: return
        runCatching { fingerWeg(a); val s = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(KeyGenParameterSpec.Builder("piks_tresor", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).setUserAuthenticationRequired(true).setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG).setInvalidatedByBiometricEnrollment(true).build()) }.generateKey()
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, s); fingerPrompt(a, "Tresor mit Fingerabdruck öffnen", c, "Abbrechen", {}) { x -> val d = x.doFinal(k); p(a).edit().putString("finger", Base64.encodeToString(x.iv + d, Base64.NO_WRAP)).apply(); Meldung.zeigen(a, "Der Tresor öffnet sich jetzt auch mit Fingerabdruck.") } }.onFailure { fingerWeg(a); Meldung.zeigen(a, "Der Fingerabdruck lässt sich hier nicht nutzen.") } }
    private fun finger(a: MainActivity, offen: () -> Unit) {
        try { val d = Base64.decode(p(a).getString("finger", ""), Base64.NO_WRAP); val s = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey("piks_tresor", null) as SecretKey; val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, s, GCMParameterSpec(128, d, 0, 12))
            fingerPrompt(a, "Tresor öffnen", c, "Passwort eingeben", { passwort(a, offen) }) { x -> val k = runCatching { x.doFinal(d, 12, d.size - 12) }.getOrNull(); if (k == null) passwort(a, offen) else { p(a).edit().putInt("falsch", 0).apply(); haupt = k; offen() } } }
        catch (e: KeyPermanentlyInvalidatedException) { fingerWeg(a); Meldung.zeigen(a, "Deine Fingerabdrücke haben sich geändert. Bitte einmal das Passwort eingeben."); passwort(a, offen) } catch (e: Exception) { fingerWeg(a); passwort(a, offen) }
    }

    // ---------- Hinein ----------
    fun hinein(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}, ziel: (Medium) -> String = { "" }) { if (l.isEmpty()) { Meldung.zeigen(a, "Hier liegt nichts, was in den Tresor kann."); return }
        // Ist er zu, geht es ohne Passwort: verschlossen in den Briefkasten, beim nächsten Öffnen einsortiert. Nur ein Tresor von vor dieser Fassung muss dafür einmal geöffnet werden.
        val los = { val war = haupt != null; val schloss = if (!war && eingerichtet() && altZahl() == 0) Eingang.offen(ordner()) else null; if (schloss != null) schieben(a, l, false, ziel, danach, schloss = schloss) else aufschliessen(a) { schieben(a, l, war, ziel, danach) } }
        if (Einst.an(a, "tresor_erklaert2", false)) los() else Blatt(a).titel("In den Tresor legen?", "Die Bilder verschwinden aus der Galerie, aus Dateimanagern und allen anderen Apps. Sie werden verschlüsselt und sind nur noch mit deinem Passwort zu sehen.\n\n" +
            "Wichtig: Sie liegen dann nur noch in Piks. Wenn du Piks löschst oder das Handy verlierst, sind sie weg, außer du schaltest im Tresor die Sicherung in OneDrive ein.").knoepfe("Verstanden") { Einst.setze(a, "tresor_erklaert2", true); los() }.zeigen()
    }
    private fun angabe(m: Medium) = JSONObject().put("n", m.name.take(200)).put("p", m.pfad.take(300)).put("d", m.datum).put("m", m.mime).put("a", m.art).put("b", m.breite).put("h", m.hoehe).put("l", m.dauer).toString()
    private fun briefSchreiben(s: java.security.PublicKey, m: Medium, fach: String, auf: () -> InputStream): File { val (f, n) = auf().use { i -> Eingang.legen(s, ordner(), fach, i) { angabe(m) } }; if (n == 0L || (m.groesse > 0 && n != m.groesse)) { Eingang.weg(f); throw IllegalStateException("Kopie stimmt nicht") }; return f }
    /** Abgebrochen: Die Originale sind alle noch da */
    private fun verwerfen(l: List<File>) = l.forEach { if (it.name.endsWith(Eingang.BRIEF)) { Eingang.weg(it); File(it.path.removeSuffix(Eingang.BRIEF) + Safe.ENDUNG).delete() } else it.delete() }
    private fun hineinSchreiben(k: ByteArray, m: Medium, auf: () -> InputStream): File {
        val f = File(ordner(), java.util.UUID.randomUUID().toString() + Safe.ENDUNG); val t = File(ordner(), f.name + ".teil")
        try { val (n, sha) = auf().use { i -> Safe.schreiben(k, i, t) { angabe(m) } }
            if (n == 0L || (m.groesse > 0 && n != m.groesse) || !Safe.stimmt(k, t, n, sha)) throw IllegalStateException("Kopie stimmt nicht"); if (!t.renameTo(f)) throw IllegalStateException("Speicher"); return f } finally { t.delete() }
    }
    /** [offen]: der Tresor war schon vorher offen und bleibt es. Android löscht je Rückfrage nur begrenzt viele, darum in Teilen; [schon] = so viele liegen bereits drin, [k0] der Schlüssel dafür. */
    private fun schieben(a: MainActivity, alle: List<Medium>, offen: Boolean, ziel: (Medium) -> String, danach: () -> Unit, schon: Int = 0, k0: ByteArray? = null, schloss: java.security.PublicKey? = null) {
        val k = if (schloss != null) null else k0 ?: haupt?.clone() ?: return; if (!offen && k0 == null) zu(); val l0 = alle.take(800); val rest = alle.drop(800); val summe = schon + l0.size
        // Von bearbeiteten Bildern kommt die Bearbeitung hinein; das Original bleibt nicht heimlich liegen.
        val l = (l0 + l0.mapNotNull { m -> Lager.original[m.id]?.let { Lager.nachId[it] } }).distinctBy { it.id }
        Thread { if (k != null && Eingang.offen(ordner()) == null) runCatching { Eingang.schloss(k, ordner()) }; val neu = ArrayList<File>(); var fehler: String? = null; val gesamt = l.sumOf { it.groesse }.coerceAtLeast(1); var n = 0L
            Rechnet.mit("Wird in den Tresor gelegt") { lf -> for (m in l) try { val q = runCatching { Exif.original(a, m).also { a.contentResolver.openInputStream(it)!!.close() } }.getOrDefault(m.uri); val auf = { a.contentResolver.openInputStream(q)!! }; neu += if (schloss != null) briefSchreiben(schloss, m, ziel(m), auf) else hineinSchreiben(k!!, m, auf); n += m.groesse; lf.stand(n.toFloat() / gesamt) } catch (e: Exception) { android.util.Log.w("piks", "Tresor", e); fehler = m.name; break } }
            if (fehler != null) { verwerfen(neu); imHaupt(a) { Meldung.zeigen(a, "„$fehler“ ließ sich nicht kopieren. " + if (schon == 0) "Es wurde nichts verändert." else "${zahl(schon)} liegen schon im Tresor, der Rest bleibt in der Galerie.") }; return@Thread }
            val offeneKopien = l.flatMap { Wolke.kopien(a, it) }.distinct()
            // Erst liegt die geprüfte Kopie im Tresor, dann wird das Original gelöscht: Bricht etwas ab, gibt es das Bild lieber doppelt als gar nicht.
            imHaupt(a) { a.bestaetigen({ MediaStore.createDeleteRequest(a.contentResolver, l.map { it.uri }) }) { ok ->
                if (ok) { val wo = l.map(ziel); if (rest.isEmpty()) danach(); Lager.io.execute { if (k != null && wo.any { it.isNotEmpty() }) runCatching { ordnen(k) { f -> wo.zip(neu).groupBy({ it.first }, { it.second.name.removeSuffix(Safe.ENDUNG) }).forEach { (p, x) -> f.legen(x, p) } } }.onFailure { android.util.Log.w("piks", "Tresor-Ordner", it) }; Analyse.vergessen(l.map { it.id }); Spuren.vergessen(l.map { it.id }); Lager.neu(); if (rest.isEmpty()) imHaupt(a) { if (k != null && wolkeAn(a)) sichern(a, false) } }; Lager.laden(); Lager.neu()
                    if (offeneKopien.isNotEmpty()) warnen(a, offeneKopien) else if (rest.isEmpty()) Meldung.zeigen(a, if (summe == 1) "Im Tresor" else "${zahl(summe)} im Tresor"); if (rest.isNotEmpty()) schieben(a, rest, offen, ziel, danach, summe, k, schloss) }
                else { verwerfen(neu); Lager.neu(); Meldung.zeigen(a, if (schon == 0) "Abgebrochen – die Bilder bleiben in der Galerie." else "Abgebrochen. ${zahl(schon)} liegen schon im Tresor, der Rest bleibt in der Galerie.") } } } }.start()
    }
    private fun warnen(a: MainActivity, l: List<String>) { val b = Blatt(a).titel(if (l.size == 1) "Eine Kopie liegt offen in OneDrive" else "${zahl(l.size)} Kopien liegen offen in OneDrive", "Im Tresor ist alles geschützt. Diese früher hochgeladenen Kopien kann aber weiter jeder sehen, der in dein OneDrive kommt. Piks löscht dort nie etwas, das machst du selbst.")
        b.dazu(a.text(l.take(12).joinToString("\n") + if (l.size > 12) "\nund ${l.size - 12} weitere" else "", 14f, Stil.MATT).apply { setPadding(a.dp(20), a.dp(4), a.dp(20), a.dp(8)) }); b.knoepfe("OneDrive öffnen", "Später") { val i = a.packageManager.getLaunchIntentForPackage("com.microsoft.skydrive") ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://onedrive.live.com")); runCatching { a.startActivity(i) } }.zeigen() }

    // ---------- Heraus, teilen, löschen ----------
    private fun entfernen(m: Medium) { if (!verschlossen(m.datei!!)) Lager.db.execSQL("DELETE FROM tresor WHERE id=?", arrayOf<Any>(-m.id)); m.datei.delete(); angaben.remove(m.datei.name) }
    /** [fach]: ein ganzer Ordner. Seine Bilder kommen an ihren alten Platz oder in einen Ordner dieses Namens, damit er als Ordner wieder da ist. */
    fun heraus(a: MainActivity, l: List<Medium>, fach: String? = null, danach: () -> Unit = {}) { Thread {
        var n = 0; val f = faecher(); val weg = ArrayList<String>()
        Rechnet.mit("Wird herausgeholt") { lf -> for (m in l) runCatching { lf.stand(n.toFloat() / l.size)
            val cr = a.contentResolver; val pf = if (fach != null && kenn(m) in f.von) Faecher.heim(m.pfad, f.lage(kenn(m)), if (m.art == VIDEO) setOf("DCIM", "Pictures", "Movies") else setOf("DCIM", "Pictures")) else m.pfad.takeIf { it.substringBefore('/') in setOf("DCIM", "Pictures") || (it.substringBefore('/') == "Movies" && m.art == VIDEO) } ?: "Pictures/Piks"
            val u = cr.insert(if (m.art == VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, m.name); put(MediaStore.MediaColumns.MIME_TYPE, m.mime); put(MediaStore.MediaColumns.RELATIVE_PATH, pf); put(MediaStore.MediaColumns.DATE_TAKEN, m.datum); put(MediaStore.MediaColumns.IS_PENDING, 1) })!!
            try { val k = strom(m.datei!!).use { i -> cr.openOutputStream(u)!!.use { i.copyTo(it) } }; if (k != m.groesse) throw IllegalStateException("unvollständig"); cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { cr.delete(u, null, null); throw e }
            Lager.datumMerken(ContentUris.parseId(u), m.datum); Frei.setze(listOf(ContentUris.parseId(u)), false); weg += kenn(m); entfernen(m); n++ }.onFailure { android.util.Log.w("piks", "Tresor heraus", it) } }
        runCatching { ordnen { x -> x.legen(weg, ""); if (fach != null && n == l.size) x.weg(fach) } }; Lager.laden { danach() }; imHaupt(a) { Meldung.zeigen(a, if (n == l.size) "Zurück in der Galerie, ohne Online-Freigabe" else "$n von ${l.size} zurückgeholt, der Rest bleibt im Tresor") } }.start()
    }
    /** Zum Teilen entsteht kurz eine offene Kopie; [Aktionen.teilen] räumt sie wie alle anderen wieder weg */
    fun teilen(a: MainActivity, l: List<Medium>) { Thread { val e = runCatching { Rechnet.mit("Wird zum Teilen vorbereitet") { val z = File(File(a.cacheDir, "teilen"), System.currentTimeMillis().toString(36) + "t").apply { mkdirs() }
            l.mapIndexed { i, m -> val f = File(File(z, "$i").apply { mkdirs() }, m.name.replace('/', '_')); strom(m.datei!!).use { q -> f.outputStream().use { q.copyTo(it) } }; Medium(m.id, m.art, Uri.fromFile(f), m.name, m.pfad, m.datum, m.breite, m.hoehe, m.groesse, m.dauer, m.mime, m.geaendert, f) } } }
        imHaupt(a) { e.getOrNull()?.let { Aktionen.teilen(a, it) } ?: Meldung.zeigen(a, "Das ließ sich nicht vorbereiten.") } }.start() }
    fun loeschen(a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) = Blatt.frage(a, "Endgültig löschen?", "Aus dem Tresor gelöschte Bilder kommen nicht in den Papierkorb." + if (oben(a).isEmpty()) "" else " Die verschlüsselte Sicherung in OneDrive bleibt bestehen.", "Löschen") {
        Lager.io.execute { runCatching { ordnen { f -> f.legen(l.map(::kenn), "") } }; l.forEach { entfernen(it) }; Lager.neu(); de.gansklebrig.piks.haupt.post { danach() } }
    }
    fun geheim(a: MainActivity, an: Boolean) { if (an && !(a.testbau() && a.intent?.getBooleanExtra("tresor_bild", false) == true)) a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }

    // ---------- Sicherung in OneDrive ----------
    fun wolkeAn(c: Context) = p(c).getBoolean("wolke", false) && Wolke.darfHochladen(c)
    private fun oben(c: Context): Set<String> = p(c).getStringSet("oben", emptySet()) ?: emptySet()
    private fun obenDazu(c: Context, n: String) = synchronized(this) { p(c).edit().putStringSet("oben", HashSet(oben(c)) + n).commit() }
    /** Lädt verschlüsselte Dateien und den mit dem Passwort eingepackten Schlüssel hoch */
    private fun sichern(a: MainActivity, sagen: Boolean) { val app = a.applicationContext; val da = oben(app); val fehlt = dateien().filter { it.name !in da }; val t = schluesselDatei().readText(); val sn = "schluessel-" + java.security.MessageDigest.getInstance("SHA-256").digest(t.toByteArray()).take(4).joinToString("") { "%02x".format(it) } + ".txt"
        val on = ordnungName(); if (fehlt.isEmpty() && sn in da && (on == null || on in da)) { if (sagen) Meldung.zeigen(a, "Der ganze Tresor ist in OneDrive gesichert."); return }; a.notizRecht(); val wlan = Einst.an(app, "hoch_wlan", true); val k = kennung()
        val nr = Arbeit.anstellen(a, "Tresor wird gesichert", Arbeit.DATEN) { melde, ab -> melde("OneDrive wird nachgesehen", -1f); runCatching { Wolke.tresore(app).firstOrNull { it.kennung == k } }.getOrNull()?.let { t -> (t.dateien + t.schluessel).forEach { obenDazu(app, it.name) } }; val dort = oben(app); val l = (if (sn in dort) emptyList() else listOf(File(app.cacheDir, sn).apply { writeText(t) })) + (if (on == null || on in dort) emptyList() else listOf(File(app.cacheDir, on).also { ordnungDatei().copyTo(it, true) })) + fehlt.filter { it.name !in dort }; val gesamt = l.sumOf { it.length() }.coerceAtLeast(1); var n = 0L; var gut = 0
            for ((i, f) in l.withIndex()) { while (wlan && Wolke.gemessen(app)) { if (ab()) break; melde("Wartet auf WLAN", n.toFloat() / gesamt); Thread.sleep(5000) }; if (ab()) break; val wort = "${i + 1} von ${l.size}, verschlüsselt"; melde(wort, n.toFloat() / gesamt); if (!f.exists()) continue
                try { Wolke.dateiHoch(app, f, "Tresor/$k", ab) { melde(wort, (n + it).toFloat() / gesamt) } } catch (e: Wolke.Fehler) { throw Arbeit.Grund(e.message ?: "Das Hochladen ging nicht.") }; obenDazu(app, f.name); n += f.length(); gut++ }
            File(app.cacheDir, sn).delete(); on?.let { File(app.cacheDir, it).delete() }; if (ab()) "Tresor: $gut von ${l.size} gesichert" else "Der Tresor ist verschlüsselt in OneDrive gesichert" }
        if (sagen) Meldung.zeigen(a, Arbeit.wort(nr, "Der Tresor wird verschlüsselt hochgeladen, auch wenn du Piks verlässt."), ms = 5000) }
    /** Die Ordnung liegt dort unter einem Namen je Stand, denn in OneDrive wird nie etwas überschrieben; der neueste gilt */
    private fun ordnungName(): String? = ordnungDatei().takeIf { it.exists() }?.let { "ordnung-" + java.security.MessageDigest.getInstance("SHA-256").digest(it.readBytes()).take(4).joinToString("") { b -> "%02x".format(b) } + ".dat" }
    /** Beim Verlassen des Tresors: Wurde nur umgeräumt, fehlt der neue Stand noch in der Sicherung */
    fun nachgeraeumt(a: MainActivity) { if (wolkeAn(a) && ordnungName().let { it != null && it !in oben(a) }) sichern(a, false) }
    private fun wolkeWahl(a: MainActivity, neu: () -> Unit) { val an = wolkeAn(a)
        Blatt(a).titel("Tresor und OneDrive", "Was im Tresor liegt, lädt Piks nur hoch, wenn du es hier einschaltest. Auch dann nur verschlüsselt: In OneDrive sind die Bilder nicht zu sehen, öffnen kann sie nur Piks mit deinem Passwort.")
            .zeile(if (!an) R.drawable.ic_haken else R.drawable.ic_schloss, "Nie hochladen", "Der Tresor bleibt nur auf dem Handy") { p(a).edit().putBoolean("wolke", false).apply(); neu(); if (oben(a).isNotEmpty()) Meldung.zeigen(a, "Ab jetzt wird nichts mehr hochgeladen. Schon Gesichertes bleibt in OneDrive.", ms = 6000) }
            .zeile(if (an) R.drawable.ic_haken else R.drawable.ic_wolke, "In einen eigenen Ordner sichern", if (!Wolke.darfHochladen(a)) "Dafür zuerst das Hochladen erlauben" else "Ordner „Tresor“ bei Piks in OneDrive, Neues kommt von selbst dazu") { val ein = { p(a).edit().putBoolean("wolke", true).apply(); neu(); sichern(a, true) }; if (Wolke.darfHochladen(a)) ein() else Wolke.anmelden(a, true) { ein() } }.zeigen() }
    /** Holt eine Sicherung zurück: auf einem neuen Handy den ganzen Tresor, sonst nur, was fehlt */
    private fun zurueckholen(a: MainActivity, fertig: () -> Unit) { val app = a.applicationContext; Meldung.zeigen(a, "Piks sieht in OneDrive nach …", ms = 60000)
        Thread { val e = runCatching { Wolke.tresore(app) }; imHaupt(a) { Meldung.zeigen(a, "Nachgesehen", ms = 500); val l = e.getOrNull(); if (l == null) { Meldung.zeigen(a, (e.exceptionOrNull() as? Wolke.Fehler)?.message ?: "OneDrive ließ sich nicht lesen."); return@imHaupt }; if (l.isEmpty()) { Meldung.zeigen(a, "In OneDrive liegt keine Sicherung des Tresors."); return@imHaupt }
            val eigen = if (eingerichtet()) kennung() else ""; fun nimm(t: Wolke.TresorOben) { if (t.kennung == eigen && haupt != null) holen(a, t, haupt!!.clone(), fertig) else fragen(a, t, fertig) }
            if (l.size == 1) nimm(l[0]) else { val b = Blatt(a).titel("Welche Sicherung?"); l.forEach { t -> b.zeile(R.drawable.ic_schloss, if (t.kennung == eigen) "Dieser Tresor" else "Tresor ${t.kennung}", "${zahl(t.dateien.size)} Dateien, ${bytes(t.dateien.sumOf { it.groesse })}") { nimm(t) } }; b.zeigen() } } }.start() }
    private fun fragen(a: MainActivity, t: Wolke.TresorOben, fertig: () -> Unit) { val app = a.applicationContext; val f = feld(a, "Passwort dieser Sicherung"); lateinit var b: Blatt; var rechnet = false; val hinweis = a.text("", 14f, Stil.WARN).apply { setPadding(a.dp(20), a.dp(4), a.dp(20), a.dp(4)) }
        fun los() { if (rechnet || f.length() == 0) return; rechnet = true; hinweis.text = "Einen Moment …"; val pw = zeichen(f)
            Thread { val r = runCatching { t.schluessel.firstNotNullOfOrNull { d -> val z = File(app.cacheDir, "schluessel.lesen"); z.delete(); Wolke.laden(app, d.pfad, z); val h = Safe.Huelle.lies(z.readText()); z.delete(); Safe.auspacken(h, pw)?.let { h to it } } }
                if (r.getOrNull() != null && !eingerichtet()) runCatching { huelleSchreiben(r.getOrNull()!!.first) }; pw.fill('0')
                imHaupt(a) { rechnet = false; val x = r.getOrNull(); if (x == null) hinweis.text = if (r.isFailure) "Die Sicherung ließ sich nicht lesen." else "Das Passwort stimmt nicht." else { b.schliessen(); if (haupt == null) haupt = x.second.clone(); holen(a, t, x.second, fertig) } } }.start() }
        b = Blatt(a).titel("Tresor zurückholen", "${zahl(t.dateien.size)} Dateien, ${bytes(t.dateien.sumOf { it.groesse })}").felder(a, listOf(f), ::los).dazu(hinweis); b.dazu(a.knopf("Zurückholen", true) { los() }, lin().apply { setMargins(a.dp(20), a.dp(8), a.dp(20), a.dp(8)) }); b.zeigen() }
    private fun holen(a: MainActivity, t: Wolke.TresorOben, k: ByteArray, fertig: () -> Unit) { val app = a.applicationContext; val eigen = eingerichtet() && kennung() == t.kennung; val mein = haupt?.clone() ?: return; val da = dateien().map { it.name }.toHashSet(); val l = t.dateien.filter { it.name !in da }
        if (l.isEmpty()) { Meldung.zeigen(a, "Es fehlt nichts, alles liegt schon im Tresor."); fertig(); return }; a.notizRecht()
        val nr = Arbeit.anstellen(a, "Tresor wird zurückgeholt", Arbeit.DATEN) { melde, ab -> val gesamt = l.sumOf { it.groesse }.coerceAtLeast(1); var n = 0L; var gut = 0; val neu = HashMap<String, String>()
            for ((i, d) in l.withIndex()) { if (ab()) break; val wort = "${i + 1} von ${l.size}"; val z = File(ordner(), d.name + ".teil"); try { Wolke.laden(app, d.pfad, z, ab) { melde(wort, (n + it).toFloat() / gesamt) }; Safe.Offen(k, z).use { o -> val b = ByteArray(Safe.STUECK); var q = 0L; while (true) { val m = o.lies(q, b, 0, b.size); if (m < 0) break; q += m }   // einmal ganz lesen: jedes Stück wird dabei geprüft
                    if (eigen) null else JSONObject(o.angaben) }?.let { j -> val o = Safe.Offen(k, z); hineinSchreiben(mein, Medium(0, j.getInt("a"), Uri.EMPTY, j.getString("n"), j.optString("p"), j.optLong("d"), j.optInt("b"), j.optInt("h"), o.laenge, j.optLong("l"), j.optString("m"), 0)) { o.strom() }.also { x -> neu[d.name.removeSuffix(Safe.ENDUNG)] = x.name.removeSuffix(Safe.ENDUNG) } } ?: run { if (!z.renameTo(File(ordner(), d.name))) throw Arbeit.Grund("Der Speicher ist voll."); obenDazu(app, d.name); d.name.removeSuffix(Safe.ENDUNG).let { x -> neu[x] = x } }; gut++ }
                catch (e: InterruptedException) { break } catch (e: Wolke.Fehler) { throw Arbeit.Grund(e.message ?: "OneDrive antwortet nicht.") } catch (e: Safe.Falsch) { android.util.Log.w("piks", "Tresor zurück: ${e.message}") } finally { z.delete() }; n += d.groesse }
            // Auch die Ordner kommen zurück, aber nur für das, was gerade geholt wurde: Hier Umgeräumtes bleibt
            if (neu.isNotEmpty()) t.ordnung.firstOrNull()?.let { d -> val z = File(app.cacheDir, "ordnung.lesen"); runCatching { Wolke.laden(app, d.pfad, z, ab); Faecher.laden(k, z)?.let { alt -> ordnen(mein) { f -> if (f.ordner.isEmpty()) alt.ordner.forEach(f::anlegen); for ((x, y) in neu) alt.lage(x).let { if (it.isNotEmpty()) f.legen(listOf(y), it) } } } }.onFailure { android.util.Log.w("piks", "Tresor-Ordner zurück: ${it.message}") }; z.delete() }
            Lager.neu(); if (gut == l.size) (if (gut == 1) "1 Datei ist zurück im Tresor" else "${zahl(gut)} Dateien sind zurück im Tresor") else "$gut von ${l.size} Dateien zurückgeholt" }
        if (Arbeit.platz(nr) > 0) Meldung.zeigen(a, Arbeit.wort(nr, ""), ms = 5000); fertig() }

    // ---------- Menü ----------
    fun menue(a: MainActivity, b: Blatt, neu: () -> Unit) {
        b.zeile(R.drawable.ic_wolke, "Sicherung in OneDrive", if (wolkeAn(a)) "An, verschlüsselt im eigenen Ordner" else "Aus, der Tresor wird nie hochgeladen") { wolkeWahl(a, neu) }
        if (Wolke.angemeldet(a)) b.zeile(R.drawable.ic_holen, "Aus OneDrive zurückholen", "Eine Sicherung dieses oder eines früheren Tresors") { zurueckholen(a, neu) }
        if (fingerMoeglich(a)) b.dazu(a.schalter("Mit Fingerabdruck öffnen", "Das Passwort gilt immer", fingerDa(a)) { if (it) fingerAn(a) else fingerWeg(a) })
        b.zeile(R.drawable.ic_schloss, "Passwort ändern", if (oben(a).isEmpty()) "" else "Alte Sicherungen gehen weiter auch mit dem alten Passwort auf") { val k = haupt?.clone() ?: return@zeile
            neuesPasswort(a, "Neues Passwort", "Schreib es dir auf: Ohne das Passwort kann niemand den Tresor öffnen.", "Ändern") { pw -> Thread { val e = runCatching { val h = Safe.einpacken(k, pw, kennung()); if (Safe.auspacken(h, pw)?.contentEquals(k) != true) throw IllegalStateException(); huelleSchreiben(h) }; pw.fill('0'); imHaupt(a) { Meldung.zeigen(a, if (e.isSuccess) "Das neue Passwort gilt ab jetzt." else "Das Passwort ließ sich nicht ändern."); if (e.isSuccess && wolkeAn(a)) sichern(a, false) } }.start() } }
    }
}
