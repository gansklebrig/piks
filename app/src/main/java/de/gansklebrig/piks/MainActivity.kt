package de.gansklebrig.piks

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout

class MainActivity : Activity() {
    lateinit var wurzel: FrameLayout; private set
    private val schichten = ArrayList<View>()
    private var galerie: RasterSeite? = null; private var alben: AlbenSeite? = null; private var dinge: DingeSeite? = null; private var online: RasterSeite? = null
    private var blaetter: Blaetterer? = null; private var fuss: Fussleiste? = null
    private var fremd = false; private var auswaehlen = false; private var gebaut = false; private var seite = 0
    private val hoerer = { datenNeu() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Stil.laden(this); Lager.start(this); Wach.neu(this)
        window.setDecorFitsSystemWindows(false); window.statusBarColor = 0; window.navigationBarColor = 0; window.isNavigationBarContrastEnforced = false
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        wurzel = FrameLayout(this); wurzel.setBackgroundColor(Stil.grund); setContentView(wurzel); seite = b?.getInt("seite") ?: 0
        wurzel.setOnApplyWindowInsetsListener { _, i ->
            val s = i.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); val o = s.top; val u = s.bottom
            wurzel.setPadding(s.left, 0, s.right, 0)
            if (!gebaut || o != Rand.oben || u != Rand.unten) { Rand.oben = o; Rand.unten = u; if (!gebaut) { gebaut = true; wurzel.post { aufbauen() } } }
            val t = i.getInsets(WindowInsets.Type.ime()).bottom; (schichten.lastOrNull() as? Blatt)?.tastaturRand(t)
            WindowInsets.CONSUMED
        }
        Lager.hoerer += hoerer; Arbeit.hoerer += arbeitHoerer; Arbeit.hoerer += balkenHoerer
        if (b != null && intent?.action == Rueckblick.AKTION) intent.action = Intent.ACTION_MAIN
        if (b == null) Thread { runCatching { Updater.aufraeumen(this) } }.start()
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("seite", blaetter?.seite ?: 0) }
    override fun onDestroy() { super.onDestroy(); Lager.hoerer -= hoerer; Arbeit.hoerer -= arbeitHoerer; Arbeit.hoerer -= balkenHoerer; if (Rechnet.hoerer === balkenRuf) Rechnet.hoerer = null; if (isFinishing) Analyse.halt() }
    override fun onResume() { super.onResume(); vorn = true; Verbund.auf(this); Wach.richten(this); val app = applicationContext; Thread { runCatching { Aktionen.teilenAufraeumen(app); Aktionen.resteWeg(app) } }.start(); Rechnet.hoerer = balkenRuf; balkenRuf(); wurzel.post { arbeitZeigen() }; if (gebaut && rechtDa()) { if (galerie == null && !fremd && !auswaehlen) aufbauen() else Lager.laden(true) { Analyse.start(this) } }; (schichten.lastOrNull() as? Einstellungen)?.auffrischen() }
    override fun onPause() { super.onPause(); vorn = false; ArrayList(schichten).forEach { (it as? Schicht)?.pausieren() } }
    /** Der Kopfhörer wurde herausgezogen, oder ein anderes Programm spielt Ton ab */
    fun tonWeg() { ArrayList(schichten).forEach { (it as? Schicht)?.tonWeg() } }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) { tresorZu(); Verbund.zu() }; if (rechtDa()) Analyse.nachtsWeiter(this) }

    // ---------- Aufbau ----------
    private fun aufbauen() {
        val i = intent; val akt = i?.action
        if (!Einst.an(this, "willkommen", false) && akt != Intent.ACTION_VIEW && akt != Intent.ACTION_GET_CONTENT && akt != Intent.ACTION_PICK) { willkommen(); return }
        if (akt == Intent.ACTION_VIEW || akt == "com.android.camera.action.REVIEW") { i.data?.let { fremdesBild(it, i.type); return } }
        if (!rechtDa()) { rechtSeite(); return }
        if (akt == Intent.ACTION_GET_CONTENT || akt == Intent.ACTION_PICK) { auswahlFuerApp(i); return }
        hauptseite()
        if (testbau() && intent?.getBooleanExtra("mukke_probe", false) == true) MukkeBib.probe = true
        Lager.laden { if (intent?.getBooleanExtra("wolke_probe", false) == true && testbau()) { Wolke.probeAn(); Lager.neu() }; if (testbau()) intent?.getStringExtra("wolke_dienst")?.let { Wolke.testDienst(this, it, intent.getBooleanExtra("wolke_schreiben", false)); Lager.neu() }; rueckblickOeffnen(); Drehen.aufraeumen(this); RueckblickWidget.auffrischen(this); Analyse.start(this); Updater.automatisch(this); Wolke.bereit(this); if (Wolke.angemeldet(this) && (System.currentTimeMillis() - Wolke.zuletzt(this) > 86400000L || !Wolke.gelesen(this))) Wolke.abgleichen(this, {}, {}) }
    }
    private fun hauptseite() {
        wurzel.removeAllViews(); schichten.clear()
        Sicht.start(applicationContext); val g = RasterSeite(this, Sicht.galerie(this).let { if (it.isEmpty()) "Galerie" else Tag.monatsname(it[0].datum) }, { Sicht.galerie(this) }, RasterSeite.GALERIE, merke = "galerie"); val a = AlbenSeite(this); val d = DingeSeite(this); galerie = g; alben = a; dinge = d
        val o = RasterSeite(this, "OneDrive", { Online.zeigen(Einst.an(this, "online_nur", true)) }, RasterSeite.ONLINE, merke = "online"); online = o
        val f = Fussleiste(this, listOf("Galerie", "Alben", "Personen & Dinge", "OneDrive")) { n -> if (n == 0 && blaetter!!.seite == 0) g.raster.nachOben() else if (n == 3 && blaetter!!.seite == 3) o.raster.nachOben() else blaetter!!.gehe(n) }
        val b = Blaetterer(this).apply { addView(g); addView(a); addView(d); addView(o); bewegt = { f.lage = it }; gelandet = { if (it == 3) { Online.auffrischen(this@MainActivity); o.datenNeu() } } }; blaetter = b; fuss = f
        wurzel.addView(b, rahmen()); wurzel.addView(f, rahmen(VOLL, INHALT, Gravity.BOTTOM))
        for (x in listOf(g, o)) x.auswahl = { an -> b.gesperrt = an; f.animate().translationY(if (an) f.height.toFloat() else 0f).setDuration(180).start() }
        b.gehe(seite, true); a.neu(); d.neu(); leistenNeu()
        if (Einst.an(this, "nach_design", false)) { Einst.setze(this, "nach_design", false); schichtAuf(Einstellungen(this)) }
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (i.action == Rueckblick.AKTION && galerie != null && Lager.geladen) { setIntent(i); rueckblickOeffnen() } }
    /** Tipp auf das Widget: die Bilder dieses Tages, sonst das gezeigte Bild */
    private fun rueckblickOeffnen() {
        if (intent?.action != Rueckblick.AKTION) return; intent.action = Intent.ACTION_MAIN; val m = Lager.nachId[intent.getLongExtra("bild", 0)] ?: return
        val j = Rueckblick.jahre().firstOrNull { x -> x.bilder.any { it.id == m.id } }; if (j != null) Rueckblick.oeffnen(this, j) else { val v = Betrachter(this, { Sicht.sichtbar }, m); schichtAuf(v); v.auf(null) }
    }
    fun testbau() = runCatching { packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA).metaData?.get("testbau")?.toString() == "1" }.getOrDefault(false)
    private fun datenNeu() { galerie?.datenNeu(); alben?.neu(); dinge?.neu(); online?.datenNeu(); ArrayList(schichten).forEach { (it as Schicht).datenNeu() } }

    private fun willkommen() {
        wurzel.removeAllViews(); val s = spalte().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20), Rand.oben + dp(36), dp(20), Rand.unten + dp(20)) }
        s.addView(titel("Willkommen bei Piks", 30f).apply { gravity = Gravity.CENTER; maxLines = 2 }); s.addView(text("Welches Aussehen gefällt dir? Du kannst es jederzeit in den Einstellungen wechseln.", 16f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(22)); setLineSpacing(0f, 1.15f) })
        val w = DesignWahl(this, dp(330)) {}; s.addView(w); s.addView(View(this), lin(1, 0, 1f))
        s.addView(knopf("Weiter", true) { Einst.p(this).edit().putString("design", if (w.gewaehlt) "B" else "A").putBoolean("willkommen", true).apply(); Stil.laden(this); wurzel.setBackgroundColor(Stil.grund); if (!rechtDa()) { rechtSeite(); rechtFragen() } else aufbauen() }, lin(VOLL, dp(54))); wurzel.addView(s, rahmen())
    }

    // ---------- Zugriff auf Bilder ----------
    private fun hat(r: String) = checkSelfPermission(r) == PackageManager.PERMISSION_GRANTED
    private fun rechtDa() = if (Build.VERSION.SDK_INT >= 33) hat(Manifest.permission.READ_MEDIA_IMAGES) || hat(Manifest.permission.READ_MEDIA_VIDEO) || (Build.VERSION.SDK_INT >= 34 && hat(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) else hat(Manifest.permission.READ_EXTERNAL_STORAGE)
    private fun rechtFragen() = requestPermissions(if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION), 1)
    private fun rechtSeite() {
        wurzel.removeAllViews(); galerie = null; val s = spalte().apply { gravity = Gravity.CENTER; setPadding(dp(32), Rand.oben, dp(32), Rand.unten) }
        s.addView(titel("Darf Piks deine Bilder sehen?", 24f).apply { gravity = Gravity.CENTER; maxLines = 3 }); s.addView(text("Eine Galerie braucht Zugriff auf Fotos und Videos. Wähle „Alle zulassen“. Deine Bilder verlassen das Handy dabei nicht.", 16f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(24)); setLineSpacing(0f, 1.15f) })
        s.addView(knopf("Zugriff erlauben", true) { if (abgelehnt) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) else rechtFragen() }); wurzel.addView(s, rahmen())
    }
    private var abgelehnt = false; private var audioDanach = false
    override fun onRequestPermissionsResult(n: Int, p: Array<String>, r: IntArray) {
        if (n == 1) { if (rechtDa()) aufbauen() else { abgelehnt = p.isNotEmpty() && !shouldShowRequestPermissionRationale(p[0]); rechtSeite() }
            if (Build.VERSION.SDK_INT >= 34 && !hat(Manifest.permission.READ_MEDIA_IMAGES) && hat(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) Meldung.zeigen(this, "Piks sieht nur ausgewählte Bilder.", "Alle erlauben", 9000) { rechtFragen() } }
        if (n == 4) { val t = nachAudio; nachAudio = null; if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) Lager.laden { t?.invoke() } else Meldung.zeigen(this, "Ohne die Erlaubnis kann Piks keine Musik zeigen.") }
        if (n == 2 && r.firstOrNull() == PackageManager.PERMISSION_GRANTED) Lager.laden { schichtAuf(AudioSeite(this)) } else if (n == 2) Meldung.zeigen(this, "Ohne die Erlaubnis kann Piks keine Musik zeigen.")
    }
    private var nachAudio: (() -> Unit)? = null
    /** Musik vom Handy braucht eine eigene Erlaubnis */
    fun mitAudio(tun: () -> Unit) { if (Build.VERSION.SDK_INT >= 33 && !hat(Manifest.permission.READ_MEDIA_AUDIO)) { nachAudio = tun; requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_AUDIO), 4) } else tun() }
    /** Für die Fortschrittsanzeige langer Arbeiten; ohne die Erlaubnis laufen sie genauso, nur ohne Benachrichtigung */
    fun notizRecht() { if (Build.VERSION.SDK_INT >= 33 && !hat(Manifest.permission.POST_NOTIFICATIONS) && !Einst.an(this, "notiz_gefragt", false)) { Einst.setze(this, "notiz_gefragt", true); requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5) } }
    var vorn = false; private set
    private val arbeitHoerer: (Arbeit.Stand) -> Unit = { arbeitZeigen() }
    private fun arbeitZeigen() { if (!vorn || isDestroyed) return; val l = Arbeit.abholen(); if (l.isEmpty()) return; getSystemService(android.app.NotificationManager::class.java).cancel(8); Lager.laden(); Fertig.zeigen(this, if (l.size == 1) l[0].text else { val f = l.filter { it.fehler }; "${zahl(l.size)} Aufträge sind fertig" + if (f.isEmpty()) "" else ", davon ${f.size} ohne Erfolg: " + f.map { it.text }.distinct().joinToString(" ") }, l.flatMap { it.ids }, ms = 9000) }
    fun audioOeffnen() { if (Build.VERSION.SDK_INT >= 33 && !hat(Manifest.permission.READ_MEDIA_AUDIO)) requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_AUDIO), 2) else schichtAuf(AudioSeite(this)) }

    // ---------- Von anderen Apps gerufen ----------
    private fun fremdesBild(u: Uri, typ: String?) {
        fremd = true
        fun zeig(m: Medium, l: () -> List<Medium>) { wurzel.removeAllViews(); wurzel.setBackgroundColor(0xFF000000.toInt()); val b = Betrachter(this, l, m); schichtAuf(b); b.auf(null) }
        val id = if (u.authority == "media") runCatching { android.content.ContentUris.parseId(u) }.getOrDefault(-1) else -1L
        if (id > 0 && rechtDa()) { Lager.laden { val m = Lager.nachId[id]; if (m != null) { val pf = m.pfad; zeig(m) { Lager.alle.filter { it.pfad == pf }.ifEmpty { listOf(m) } } } else zeig(ausUri(u, typ)) { listOf(ausUri(u, typ)) } } }
        else { val m = ausUri(u, typ); zeig(m) { listOf(m) } }
    }
    private fun ausUri(u: Uri, typ: String?): Medium {
        // Eine fremde App darf Piks nicht auf seine eigenen, geschützten Dateien zeigen lassen (Tresor, Datenbank)
        if (u.scheme == "file" && runCatching { java.io.File(u.path ?: "").canonicalPath.startsWith(dataDir.canonicalPath) }.getOrDefault(true)) return Medium(-1_000_000_000L, BILD, Uri.EMPTY, "Bild", "", 0, 0, 0, 0, 0, "", 0)
        val t = typ ?: runCatching { contentResolver.getType(u) }.getOrNull() ?: ""; var n = u.lastPathSegment ?: "Bild"; var g = 0L
        runCatching { contentResolver.query(u, null, null, null, null)?.use { if (it.moveToFirst()) { it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME).let { k -> if (k >= 0) n = it.getString(k) ?: n }; it.getColumnIndex(android.provider.OpenableColumns.SIZE).let { k -> if (k >= 0) g = it.getLong(k) } } } }
        return Medium(-1_000_000_000L - (u.hashCode().toLong() and 0xFFFFFFFL), if (t.startsWith("video")) VIDEO else BILD, u, n, "", System.currentTimeMillis(), 0, 0, g, 0, t, 0)
    }
    private fun auswahlFuerApp(i: Intent) {
        auswaehlen = true; wurzel.removeAllViews(); val t = i.type ?: i.data?.let { contentResolver.getType(it) } ?: "*/*"; val nur = when { t.contains("video") -> VIDEO; t.contains("image") -> BILD; else -> -1 }
        val s = RasterSeite(this, if (nur == VIDEO) "Video wählen" else "Bild wählen", { Sicht.sichtbar.filter { nur < 0 || it.art == nur } }, RasterSeite.WAHL); s.gewaehlt = { m -> setResult(RESULT_OK, Intent().setDataAndType(m.uri, m.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish() }
        if (i.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)) s.sammeln("Übernehmen") { l -> val u = l.take(500).map { it.uri }; val d = Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); d.clipData = android.content.ClipData.newRawUri("", u[0]).apply { u.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }; if (u.size == 1) d.setDataAndType(u[0], l[0].mime); setResult(RESULT_OK, d); finish() }
        schichtAuf(s); Lager.laden()
    }

    // ---------- Anzeige, dass Piks rechnet ----------
    private var balken: RechenBalken? = null; private var balkenAn = false
    private val balkenRuf: () -> Unit = { balkenZeigen() }; private val balkenHoerer: (Arbeit.Stand) -> Unit = { if (it.laeuft != balkenAn) { balkenAn = it.laeuft; balkenZeigen() } }
    private fun balkenZeigen() { if (isDestroyed || !gebaut) return; Wach.halten(this, Wach.RECHNET, Rechnet.wartet); val b = balken; if (b == null || b.parent !== wurzel) { if (!Rechnet.etwas) return; balken = RechenBalken(this).also { it.tag = "meldung"; wurzel.addView(it, rahmen(INHALT, INHALT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = Rand.oben + dp(62) }) } } else b.schlag() }

    // ---------- Schichten ----------
    fun schichtAuf(v: View) {
        if (v.parent != null) return
        schichten += v; wurzel.addView(v, rahmen()); leistenNeu()
        if (v !is Blatt && v !is Betrachter) { v.alpha = 0f; v.translationX = dp(36).toFloat(); v.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(sanft).start() }
    }
    fun schichtAb(v: View, bewegt: Boolean) {
        if (!schichten.remove(v)) return
        if (v is RasterSeite && v.art == RasterSeite.TRESOR && schichten.none { it is RasterSeite && it.art == RasterSeite.TRESOR }) { Tresor.geheim(this, false); Tresor.zu(); Tresor.nachgeraeumt(this) }
        leistenNeu()
        if (bewegt) v.animate().alpha(0f).translationX(dp(36).toFloat()).setDuration(170).setInterpolator(sanft).withEndAction { entfernen(v) }.start()
    }
    fun entfernen(v: View) { wurzel.removeView(v); if (schichten.isEmpty() && (fremd || auswaehlen)) finish() }
    /** Nur die oberste Schicht wird vorgelesen und ist mit Tasten erreichbar. */
    private fun ordneVorlesen() { val o = schichten.lastOrNull(); for (i in 0 until wurzel.childCount) { val k = wurzel.getChildAt(i); k.importantForAccessibility = if (o == null || k === o || k.tag == "meldung") View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS } }
    fun leistenNeu() { ordneVorlesen();  leisten(schichten.asReversed().firstNotNullOfOrNull { (it as Schicht).leisten } ?: true) }
    fun zurueckKnopf() { @Suppress("DEPRECATION") onBackPressed() }
    @Deprecated("") override fun onBackPressed() {
        val o = schichten.lastOrNull()
        if (o != null) { (o as Schicht).zurueck(); return }
        if (galerie?.zurueck() == true || online?.zurueck() == true) return
        val b = blaetter; if (b != null && b.seite != 0) { b.gehe(0); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ---------- Wege ----------
    fun sucheOeffnen(w: String) = schichtAuf(SuchSeite(this, w))
    fun albumOeffnen(a: Album) = schichtAuf(RasterSeite(this, a.name, { Lager.albumBilder(a) }, album = a))
    fun personOeffnen(p: Person) = schichtAuf(RasterSeite(this, p.name.ifEmpty { UNBENANNT }, { Analyse.mitPerson(p.id) }, person = p))
    fun dingOeffnen(w: String) = schichtAuf(RasterSeite(this, w, { Analyse.mitDing(w) }))
    fun ordnerOeffnen(pfad: String) = schichtAuf(RasterSeite(this, Ordner.schoen(pfad.substringAfterLast('/')).ifEmpty { "Hauptordner" }, { Sicht.ordner.filter { it.pfad == pfad } }).also { it.ordner = pfad })
    fun tresorOeffnen() = Tresor.aufschliessen(this) { Tresor.geheim(this, true); schichtAuf(RasterSeite(this, "Tresor", { Tresor.liste("") }, RasterSeite.TRESOR)); Tresor.nachholen(this) }
    fun fachOeffnen(x: Tresor.Fach) = schichtAuf(RasterSeite(this, x.name, { emptyList() }, RasterSeite.TRESOR, fach = x.pfad))
    /** Beim Verlassen der App schließt sich der Tresor samt allem, was darüber liegt. */
    /** Erst die Seiten weg, dann der Schlüssel: Ein angefangener Film aus dem Tresor merkt sich dabei noch verschlüsselt */
    private fun tresorZu() { try { val i = schichten.indexOfFirst { it is RasterSeite && it.art == RasterSeite.TRESOR }; if (i >= 0) { while (schichten.size > i) { val v = schichten.removeAt(schichten.size - 1); wurzel.removeView(v) }; Tresor.geheim(this, false); leistenNeu() } } finally { Tresor.zu() } }
    fun wolkeAbgleichen() { Meldung.zeigen(this, "OneDrive wird abgeglichen. Das erste Mal kann es etwas dauern."); Wolke.abgleichen(this, {}) { f -> if (!isDestroyed) Meldung.zeigen(this, f ?: Wolke.status); dinge?.neu() } }

    // ---------- Erlaubnis von Android für Änderungen an Dateien ----------
    private var antwort: ((Boolean) -> Unit)? = null
    fun bestaetigen(bitte: () -> PendingIntent, danach: (Boolean) -> Unit) {
        try { val p = bitte(); antwort = danach; startIntentSenderForResult(p.intentSender, 9, null, 0, 0, 0) } catch (e: Exception) { antwort = null; android.util.Log.w("piks", "Bestätigung", e); Meldung.zeigen(this, "Android lässt das bei dieser Datei nicht zu."); danach(false) }
    }
    private var dateiDa: ((android.net.Uri) -> Unit)? = null
    /** Die Dateiauswahl von Android; braucht keine Erlaubnis, weil der Nutzer jede Datei selbst antippt */
    fun dateiWaehlen(typen: Array<String>, danach: (android.net.Uri) -> Unit) { dateiDa = danach; try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, typen), 10) } catch (e: Exception) { dateiDa = null; Meldung.zeigen(this, "Auf diesem Handy gibt es keine Dateiauswahl.") } }
    override fun onActivityResult(n: Int, r: Int, d: Intent?) {
        super.onActivityResult(n, r, d)
        if (n == 10) { val x = dateiDa; dateiDa = null; if (r == RESULT_OK) d?.data?.let { x?.invoke(it) }; return }
        if (n == 9) { val a = antwort; antwort = null; a?.invoke(r == RESULT_OK)
            if (r == RESULT_OK && Build.VERSION.SDK_INT >= 31 && !MediaStore.canManageMedia(this) && !Einst.an(this, "recht_gefragt", false)) { Einst.setze(this, "recht_gefragt", true); haupt.postDelayed({ if (!isDestroyed) Blatt(this).titel("Künftig ohne diese Rückfrage?", "Android fragt bei jedem Löschen und Verschieben nach. Du kannst Piks das einmal dauerhaft erlauben. Gelöschtes landet weiter im Papierkorb.").knoepfe("Erlauben", "So lassen") { Einstellungen.medienRecht(this) }.zeigen() }, 900) } }
    }
    override fun onKeyDown(k: Int, e: KeyEvent): Boolean { if (e.isCtrlPressed && k == KeyEvent.KEYCODE_F && galerie != null && schichten.isEmpty()) { sucheOeffnen(""); return true }; return super.onKeyDown(k, e) }
}
