package de.gansklebrig.piks

import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.view.Gravity

/** Selbst gewählte Titelbilder. Schlüssel: „fav“, „album:3“, „ordner:Pictures/Berge“, „ding:See“, „ort:München“ */
object Titelbild {
    private var karte: HashMap<String, Long>? = null
    private fun alle() = synchronized(this) { karte ?: HashMap<String, Long>().also { m -> Lager.db.rawQuery("SELECT art, medium FROM titel", null).use { while (it.moveToNext()) m[it.getString(0)] = it.getLong(1) }; karte = m } }
    fun vergessen() = synchronized(this) { karte = null }
    /** Das gewählte Titelbild; gibt es das nicht (mehr), das übliche */
    fun von(art: String, sonst: Medium?): Medium? = alle()[art]?.let { Lager.nachId[it] }?.takeIf { art.startsWith("album:") || art.startsWith("ordner:") || it.id !in Sicht.versteckt } ?: sonst
    fun hat(art: String) = alle().containsKey(art)
    fun setze(art: String, id: Long?) = Lager.io.execute { if (id == null) Lager.db.execSQL("DELETE FROM titel WHERE art=?", arrayOf<Any>(art)) else Lager.db.execSQL("INSERT OR REPLACE INTO titel(art, medium) VALUES(?,?)", arrayOf<Any>(art, id)); synchronized(this) { karte = null }; Lager.neu() }
    fun umziehen(alt: String, neu: String) { alle()[alt]?.let { setze(neu, it); setze(alt, null) } }
}

/** Gedrückt halten auf Alben, Ordnern, Dingen und Orten */
object Halten {
    private fun Blatt.titelbild(a: MainActivity, art: String, l: () -> List<Medium>): Blatt {
        zeile(R.drawable.ic_bild, "Titelbild wählen") { a.schichtAuf(RasterSeite(a, "Titelbild wählen", l, RasterSeite.WAHL).also { s -> s.gewaehlt = { m -> a.schichtAb(s, true); Titelbild.setze(art, m.id) } }) }
        if (Titelbild.hat(art)) zeile(R.drawable.ic_zuruecksetzen, "Titelbild wieder automatisch") { Titelbild.setze(art, null) }
        return this }
    private fun Blatt.weitergeben(a: MainActivity, name: String, l: () -> List<Medium>) = zeile(R.drawable.ic_film, "Film daraus machen", "Aus allen Aufnahmen, auf Wunsch von selbst geschnitten") { Lager.io.execute { val b = l(); haupt.post { Aktionen.filmAus(a, name, b) } } }.zeile(R.drawable.ic_teilen, "Teilen", "Einzeln oder als ein Paket") { Lager.io.execute { val b = l(); haupt.post { if (b.isEmpty()) Meldung.zeigen(a, "Hier ist noch nichts drin.") else Aktionen.weitergeben(a, name, b) } } }
    fun favoriten(a: MainActivity) = Blatt(a).titel("Favoriten").weitergeben(a, "Favoriten") { Lager.favoriten() }.titelbild(a, "fav") { Lager.favoriten() }.zeigen()
    fun album(a: MainActivity, x: Album) = Blatt(a).titel(x.name).also { Sicht.zeile(it, a, Sicht.albumSchl(x.id), x.name) }
        .zeile(R.drawable.ic_stift, "Umbenennen") { Blatt.eingabe(a, "Album umbenennen", x.name, "Name", "Umbenennen") { Lager.albumName(x.id, it) } }
        .zeile(R.drawable.ic_schloss, "Ganzes Album in den Tresor legen", "Dort wird daraus ein Ordner") { Lager.io.execute { val l = Lager.albumBilder(x); haupt.post { Tresor.albumHinein(a, x.name, l) } } }
        .weitergeben(a, x.name) { Lager.albumBilder(x) }.zeile(R.drawable.ic_haken, "Mehrere auswählen", "Alle zusammen in den Tresor, aus der Galerie oder in einen Film") { Sicht.mehrere(a, Sicht.albumSchl(x.id)) }.titelbild(a, "album:${x.id}") { Lager.albumBilder(x) }
        .zeile(R.drawable.ic_muell, "Album auflösen", "Die Bilder bleiben erhalten", farbe = Stil.WARN) { Blatt.frage(a, "Album „${x.name}“ auflösen?", "Nur das Album verschwindet, die Bilder bleiben.", "Auflösen") { Lager.albumWeg(x.id) } }.zeigen()
    fun ordner(a: MainActivity, o: Ordner) { val pf = o.pfad; val l = { Sicht.ordner.filter { it.pfad == pf || it.pfad.startsWith("$pf/") } }; val b = Blatt(a).titel(o.name)
        // Umbenannt wird der echte Ordner; bei Kamera, Bildschirmfotos und Ordnern anderer Apps kämen neue Bilder sonst woanders an
        if (o.kinder.isEmpty() && pf.substringBefore('/') in listOf("DCIM", "Pictures", "Movies") && '/' in pf && !pf.equals("DCIM/Camera", true) && !pf.contains("screenshot", true)) b.zeile(R.drawable.ic_stift, "Umbenennen", "Der Ordner auf dem Handy heißt dann auch so") { Blatt.eingabe(a, "Ordner umbenennen", o.name, "Name", "Umbenennen") { Aktionen.ordnerName(a, pf, it) } }
        Sicht.zeile(b, a, Sicht.ordnerSchl(pf), o.name); b.zeile(R.drawable.ic_schloss, "Ganzen Ordner in den Tresor legen", "Mit seinen Unterordnern, jederzeit zurückzuholen") { Lager.io.execute { val m = l(); haupt.post { Tresor.ordnerHinein(a, pf, m) } } }; b.weitergeben(a, o.name, l).zeile(R.drawable.ic_haken, "Mehrere auswählen", "Alle zusammen in den Tresor, aus der Galerie oder in einen Film") { Sicht.mehrere(a, Sicht.ordnerSchl(pf)) }.titelbild(a, "ordner:$pf", l).zeigen() }
    /** Dinge und Orte; [alsAlbum] = Suchwort für ein Album, das sich selbst füllt */
    fun ding(a: MainActivity, name: String, art: String, alsAlbum: Boolean, l: () -> List<Medium>) { val b = Blatt(a).titel(name).weitergeben(a, name, l).titelbild(a, "$art:$name", l)
        if (alsAlbum) b.zeile(R.drawable.ic_album, "Als Album behalten", "Mit eigenem Namen, füllt sich weiter von selbst") { Blatt.eingabe(a, "Als Album behalten", name, "Name des Albums", "Anlegen") { n -> Lager.albumNeu(n, name); Meldung.zeigen(a, "Album „$n“ angelegt") } }
        b.zeigen() }
}

/** Alle ohne Namen nacheinander: Gesicht sehen, Namen tippen oder antippen, weiter */
object NamensRunde {
    fun start(a: MainActivity) = Lager.io.execute { val alle = Analyse.personen(); val offen = alle.filter { it.name.isEmpty() }; val namen = ArrayList(alle.filter { it.name.isNotEmpty() }.sortedByDescending { it.anzahl })
        haupt.post { if (offen.isEmpty()) Meldung.zeigen(a, "Alle Personen haben schon einen Namen.") else zeigen(a, offen, namen) } }
    private fun zeigen(a: MainActivity, offen: List<Person>, namen: ArrayList<Person>) {
        var i = 0; var gut = 0; val b = Blatt(a).titel("Wer ist das?"); val bild = rund(a)
        val zahl = a.text("", 14.5f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }; val feld = Blatt.eingabefeld(a, "", "Name"); val vorschlag = FrameLayout(a)
        fun ende() { b.schliessen(); Meldung.zeigen(a, if (gut == 0) "Kein Name vergeben." else if (gut == 1) "1 Person benannt." else "$gut Personen benannt.") }
        lateinit var fragen: (Person) -> Unit
        fun chips() { vorschlag.removeAllViews(); val t = feld.text.toString().trim(); val l = namen.filter { t.isEmpty() || it.name.contains(t, true) }.take(20); vorschlag.visibility = if (l.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE; if (l.isNotEmpty()) vorschlag.addView(a.chips(l.map { it.name }, -1) { k -> fragen(l[k]) }) }
        fun weiter() = naechste(a, offen, { ++i }, ::ende) { zeig(it, bild, zahl, feld, i, offen.size); chips() }
        // Zusammenlegen lässt sich nicht zurücknehmen, deshalb erst beide Gesichter zeigen und fragen
        fragen = fr@{ gl -> val p = offen.getOrNull(i) ?: return@fr; feld.clearFocus(); a.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(feld.windowToken, 0)   // sonst läge die Frage hinter der Tastatur
            Blatt(a) { chips() }.titel("Ist das auch ${gl.name}?", "Dann legt Piks beide zusammen. Das lässt sich nicht zurücknehmen.")
            .dazu(LinearLayout(a).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(4)); for (x in listOf(p, gl)) addView(rund(a).also { v -> v.contentDescription = if (x === gl) "Gesicht von ${gl.name}" else "Neues Gesicht"; Lager.io.execute { val g = Gesichter.bild(x); haupt.post { v.setImageBitmap(g) } } }, LinearLayout.LayoutParams(dp(92), dp(92)).apply { setMargins(dp(10), 0, dp(10), 0) }) })
            .knoepfe("Ja, zusammenlegen", "Nein") { Analyse.personZusammen(gl.id, p.id); gut++; weiter() }.zeigen() }
        fun speichern() { val n = feld.text.toString().trim(); if (n.isEmpty()) { Meldung.zeigen(a, "Tippe einen Namen ein oder geh mit „Weiter“ zur nächsten Person."); return }; val p = offen.getOrNull(i) ?: return; val gl = namen.firstOrNull { it.name.equals(n, true) }
            if (gl != null) { fragen(gl); return }; gut++; Analyse.personName(p.id, n); namen.add(0, Person(p.id, n, p.anzahl, p.gesicht)); weiter() }
        feld.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}; override fun onTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}; override fun afterTextChanged(s: android.text.Editable?) { chips() } })
        feld.setOnEditorActionListener { _, k, _ -> if (k == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { speichern(); true } else false }
        b.dazu(bild, LinearLayout.LayoutParams(a.dp(132), a.dp(132)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = a.dp(4) }).dazu(zahl).dazu(vorschlag).dazu(feld, lin().apply { setMargins(a.dp(20), a.dp(4), a.dp(20), 0) })
        b.dazu(LinearLayout(a).apply { setPadding(dp(20), dp(14), dp(20), dp(4)); addView(a.knopf("Weiter") { weiter() }, lin(0, INHALT, 1f).apply { marginEnd = dp(10) }); addView(a.knopf("Speichern", true) { speichern() }, lin(0, INHALT, 1f)) })
        b.zeile(R.drawable.ic_zu, "Diese Person nicht anzeigen", offenLassen = true) { offen.getOrNull(i)?.let { p -> Analyse.personWeg(p.id); weiter() } }
        zeig(offen[0], bild, zahl, feld, 0, offen.size); chips(); b.zeigen(); feld.post { feld.requestFocus(); a.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(feld, 0) }
    }
    private fun rund(a: MainActivity) = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: android.view.View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } } }
    private fun naechste(a: MainActivity, offen: List<Person>, i: () -> Int, ende: () -> Unit, zeig: (Person) -> Unit) { val n = i(); if (n >= offen.size) ende() else zeig(offen[n]) }
    private fun zeig(p: Person, bild: ImageView, zahl: android.widget.TextView, feld: EditText, i: Int, von: Int) { bild.tag = p.id; bild.setImageBitmap(null); bild.contentDescription = "Gesicht ${i + 1} von $von"; zahl.text = (if (p.anzahl == 1) "1 Bild" else "${zahl(p.anzahl)} Bilder") + ", Person ${i + 1} von $von"; feld.setText("")
        Lager.io.execute { val b = Gesichter.bild(p); haupt.post { if (bild.tag == p.id) bild.setImageBitmap(b) } } }
}

/** „Gespeichert“ mit „Ansehen“ und „Teilen“ */
object Fertig {
    fun zeigen(a: MainActivity, s: String, ids: List<Long>, ansehen: Boolean = true, ms: Long = 8000) { if (ids.isEmpty()) { Meldung.zeigen(a, s, ms = ms); return }
        fun mit(tun: (List<Medium>) -> Unit) { val l = ids.mapNotNull { Lager.nachId[it] }; if (l.size == ids.size) tun(l) else Lager.laden { haupt.post { val k = ids.mapNotNull { Lager.nachId[it] }; if (k.isNotEmpty() && !a.isDestroyed) tun(k) } } }
        val teilen = { mit { Aktionen.teilen(a, it) } }
        if (ansehen) Meldung.zeigen(a, s, "Ansehen", ms, "Teilen" to teilen) { mit { l -> val v = Betrachter(a, { ids.mapNotNull { Lager.nachId[it] } }, l[0]); a.schichtAuf(v); v.auf(null) } } else Meldung.zeigen(a, s, "Teilen", ms, tun = teilen) }
}
