package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.OverScroller
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/** Die drei Seiten nebeneinander: wischen oder unten tippen. */
class Blaetterer(c: Context) : ViewGroup(c) {
    var lage = 0f; private set
    var seite = 0; private set
    var gesperrt = false
    var bewegt: ((Float) -> Unit)? = null; var gelandet: ((Int) -> Unit)? = null
    private val roller = OverScroller(c, sanft); private val slop = ViewConfiguration.get(c).scaledTouchSlop * 1.4f
    private var x0 = 0f; private var y0 = 0f; private var l0 = 0f; private var zieht = false; private var nie = false; private var vt: VelocityTracker? = null
    override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, h); setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h)); for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)) }
    override fun onLayout(g: Boolean, l: Int, t: Int, r: Int, b: Int) { for (i in 0 until childCount) getChildAt(i).layout(0, 0, r - l, b - t); setze(seite.toFloat()) }
    private fun setze(v: Float) { lage = v.coerceIn(0f, childCount - 1f); for (i in 0 until childCount) { val k = getChildAt(i); k.translationX = (i - lage) * width; k.visibility = if (Math.abs(i - lage) < 1f) VISIBLE else INVISIBLE }; bewegt?.invoke(lage) }
    fun gehe(s: Int, sofort: Boolean = false) { val n = s.coerceIn(0, childCount - 1); seite = n; gelandet?.invoke(n); if (sofort || width == 0) { setze(n.toFloat()); return }; val a = (lage * 1000).toInt(); roller.startScroll(a, 0, n * 1000 - a, 0, 300); postInvalidateOnAnimation() }
    override fun computeScroll() { if (!zieht && roller.computeScrollOffset()) { setze(roller.currX / 1000f); postInvalidateOnAnimation() } }
    /** Liegt der Finger auf einer Leiste, die selbst quer rollt (Personen, Rückblick …)? Dann gehört das Wischen ihr, nicht dem Seitenwechsel. */
    private fun aufLeiste(v: View?, x: Float, y: Float): Boolean { if (v !is ViewGroup || v.visibility != VISIBLE) return false; if (v is HorizontalScrollView) return v.canScrollHorizontally(1) || v.canScrollHorizontally(-1)
        for (i in v.childCount - 1 downTo 0) { val k = v.getChildAt(i); val a = x + v.scrollX - k.left; val b = y + v.scrollY - k.top; if (k.visibility == VISIBLE && a >= 0 && b >= 0 && a < k.width && b < k.height && aufLeiste(k, a, b)) return true }; return false }
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (gesperrt) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; zieht = !roller.isFinished && Math.abs(lage - seite) > .02f; nie = !zieht && aufLeiste(getChildAt(seite), e.x, e.y); roller.forceFinished(true); l0 = lage; vt?.recycle(); vt = VelocityTracker.obtain(); vt!!.addMovement(e); return zieht }
            MotionEvent.ACTION_POINTER_DOWN -> nie = true
            MotionEvent.ACTION_MOVE -> { vt?.addMovement(e); val dx = e.x - x0; val dy = e.y - y0; if (!zieht && !nie) { if (Math.abs(dy) > slop) nie = true else if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.3f) { zieht = true; x0 += if (dx > 0) slop else -slop; l0 = lage; setze(l0 - (e.x - x0) / width); return true } } }
        }
        return zieht
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        vt?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (zieht) setze(l0 - (e.x - x0) / width) else return onInterceptTouchEvent(e).let { true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (zieht) { vt?.computeCurrentVelocity(1000); val v = vt?.xVelocity ?: 0f; val s = Math.round(l0); val d = lage - s; zieht = false; gehe(if (d > .25f || (v < -dp(350) && d > 0)) s + 1 else if (d < -.25f || (v > dp(350) && d < 0)) s - 1 else s) }; vt?.recycle(); vt = null }
        }
        return true
    }
}

/** Untere Leiste mit den drei Seiten; der goldene Strich läuft beim Wischen mit. */
class Fussleiste(c: Context, private val worte: List<String>, private val tun: (Int) -> Unit) : LinearLayout(c) {
    var lage = 0f; set(v) { field = v; for (i in 0 until childCount) (getChildAt(i) as TextView).setTextColor(misch(Stil.GOLD, Stil.MATT, Math.abs(i - v).coerceIn(0f, 1f))); invalidate() }
    private val p = Paint()
    init { setBackgroundColor(Stil.grund); isClickable = true; setWillNotDraw(false); setPadding(0, 0, 0, Rand.unten)
        worte.forEachIndexed { i, w -> addView(c.text(w.replace(' ', '\u00A0'), 15.5f, Stil.MATT, 500).apply { contentDescription = w; gravity = Gravity.CENTER; background = welle(); setPadding(dp(2), 0, dp(2), 0); maxLines = 1; setAutoSizeTextTypeUniformWithConfiguration(9, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP); setOnClickListener { tun(i) } }, lin(0, c.dp(60), ANTEIL[i])) }; lage = 0f }
    override fun onDraw(cv: Canvas) { p.color = Stil.LINIE; cv.drawRect(0f, 0f, width.toFloat(), 1f, p); if (childCount < 2 || width == 0) return
        val i = lage.toInt().coerceIn(0, childCount - 2); val t = lage - i; val a = getChildAt(i); val b = getChildAt(i + 1); val m = (a.left + a.right) / 2f * (1 - t) + (b.left + b.right) / 2f * t; val h = dpf(22f); p.color = Stil.GOLD; cv.drawRect(m - h, 0f, m + h, dpf(2f), p) }
    private companion object { val ANTEIL = floatArrayOf(1f, .95f, 1.75f, 1.2f) }
}

/** Bilderliste mit Kopfzeile, Raster und Auswahl – für Galerie, Alben, Ordner, Personen, Suche, Papierkorb und Tresor. */
class RasterSeite(c: Context, private var name: String, private val quelle: () -> List<Medium>, val art: Int = LISTE, private val album: Album? = null, private val person: Person? = null, merke: String = "liste", private var fach: String = "") : FrameLayout(c), Schicht {
    companion object { const val LISTE = 0; const val GALERIE = 1; const val PAPIERKORB = 2; const val TRESOR = 3; const val WAHL = 4; const val ONLINE = 5 }
    override val leisten get() = true
    /** eine der Hauptseiten: großer Titel, keine Zurück-Taste */
    private val haupt1 = art == GALERIE || art == ONLINE; private val leiste = if (art == ONLINE) OnlineLeiste(c) { neuLesen() } else null
    val raster = Raster(c, merke); private val spalte = c.spalte(); private val kopf = LinearLayout(c); private val wahlKopf = LinearLayout(c); private val wahlFuss = LinearLayout(c)
    private val titel = c.titel(name, if (haupt1) 28f else 23f); private val wahlText = c.text("", 18f, Stil.TEXT, 500); val zusatz = FrameLayout(c)
    var auswahl: ((Boolean) -> Unit)? = null; var gewaehlt: ((Medium) -> Unit)? = null
    private var sammelt = false; /** Pfad, wenn hier ein Ordner zu sehen ist */ var ordner: String? = null
    /** Mehrere auf einmal wählen, unten ein Knopf */
    fun sammeln(wort: String, tun: (List<Medium>) -> Unit) { val c = context; sammelt = true; raster.immer = true; raster.nurWaehlen = null; wahlKopf.getChildAt(2).visibility = GONE; wahlFuss.removeAllViews(); wahlFuss.addView(c.knopf(wort, true) { val l = raster.gewaehlt.toList(); if (l.isNotEmpty()) tun(l) }, lin().apply { setMargins(dp(20), 0, dp(20), 0) }); raster.unten = Rand.unten + dp(88); raster.auswahlStart() }

    init {
        setBackgroundColor(Stil.grund); isClickable = true; addView(spalte, rahmen())
        val kf = FrameLayout(c); spalte.addView(kf, lin(VOLL, INHALT).apply { topMargin = Rand.oben })
        kopf.apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(if (haupt1) (if (Stil.b) dp(4) else dp(20)) else dp(4), dp(4), dp(4), dp(4)); knoepfe() }
        kf.addView(kopf, rahmen(VOLL, INHALT))
        wahlKopf.apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), dp(4), dp(4), dp(4)); setBackgroundColor(Stil.grund); isClickable = true; visibility = GONE
            addView(c.symbol(R.drawable.ic_zu, "Auswahl beenden") { if (sammelt) c.act.schichtAb(this, true) else raster.auswahlEnde(true) }); addView(wahlText, lin(0, INHALT, 1f).apply { marginStart = dp(8) }); addView(c.text("Alle", 16f, Stil.GOLD, 600).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(16), 0, dp(16), 0); setOnClickListener { raster.alleWaehlen() } }) }
        kf.addView(wahlKopf, rahmen(VOLL, VOLL))
        spalte.addView(zusatz, lin()); spalte.addView(raster, lin(VOLL, 0, 1f))
        wahlFuss.apply { setBackgroundColor(Stil.grund); setPadding(dp(4), dp(8), dp(4), dp(8) + Rand.unten); isClickable = true; visibility = GONE; wahlKnoepfe() }
        addView(wahlFuss, rahmen(VOLL, INHALT, Gravity.BOTTOM))
        leiste?.let { zusatz.addView(it, rahmen(VOLL, INHALT)) }
        raster.unten = Rand.unten + dp(if (haupt1) 72 else 16); raster.faden = haupt1 && !Stil.b
        raster.oeffnen = { i, r -> val a = c.act; val m = raster.liste[i]; val b = Betrachter(c, { raster.liste }, m, raster, art == TRESOR, album?.takeIf { it.regel == null }?.id, if (art == GALERIE) "" else name, online = art == ONLINE)
            if (art == PAPIERKORB) Blatt(c).titel(m.name, "Wird ${if (m.ablauf > 0) "am " + Tag.tagLang(m.ablauf) else "nach 30 Tagen"} endgültig gelöscht.").zeile(R.drawable.ic_undo, "Wiederherstellen") { Aktionen.zurueckholen(a, listOf(m.uri)) { neuLesen() } }.zeile(R.drawable.ic_muell, "Endgültig löschen", farbe = Stil.WARN) { Aktionen.endgueltig(a, listOf(m)) { neuLesen() } }.zeigen()
            else { a.schichtAuf(b); b.auf(r); if (!Einst.an(c, "tipp1", false)) { Einst.setze(c, "tipp1", true); haupt.postDelayed({ Meldung.zeigen(a, "Tippe auf das Bild für die Knöpfe. Wischen blättert, nach unten schließt.", ms = 6000) }, 700) } } }
        raster.auswahlNeu = { wahlStand() }
        if (art == WAHL) raster.nurWaehlen = { gewaehlt?.invoke(it) }
        if (art == GALERIE) raster.monat = { ms -> titel.text = Tag.monatsname(ms) } else if (art == ONLINE) raster.monat = { ms -> leiste?.monat(Tag.monatsname(ms)) }
        raster.leerText = when (art) { PAPIERKORB -> "Der Papierkorb ist leer."; TRESOR -> "Der Tresor ist leer.\nLege Bilder über „Mehr“ hinein."; GALERIE -> "Hier ist noch nichts.\nIm Menü oben steht, welche Ordner erscheinen."; ONLINE -> ""; else -> if (album != null && album.regel == null) "Noch nichts in diesem Album.\nWähle in der Galerie Bilder aus\nund tippe auf „Album“." else "Hier ist noch nichts." }
        neuLesen()
    }
    private fun LinearLayout.knoepfe() {
        val c = context; removeAllViews()
        if (!haupt1) addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { c.act.zurueckKnopf() })
        if (art == GALERIE && Stil.b) { addView(c.symbol(R.drawable.ic_suche, "Suchen") { c.act.sucheOeffnen("") }); titel.gravity = Gravity.CENTER }
        if (art == ONLINE && Stil.b) { addView(android.view.View(c), lin(dp(48), 1)); titel.gravity = Gravity.CENTER }
        addView(titel, lin(0, INHALT, 1f).apply { marginStart = if (haupt1) 0 else dp(4) })
        when (art) {
            GALERIE -> { if (!Stil.b) addView(c.symbol(R.drawable.ic_suche, "Suchen") { c.act.sucheOeffnen("") }); addView(c.symbol(R.drawable.ic_mehr, "Menü") { menue() }) }
            PAPIERKORB -> addView(c.text("Leeren", 16f, Stil.GOLD, 600).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(16), 0, dp(16), 0); setOnClickListener { if (raster.liste.isNotEmpty()) Aktionen.endgueltig(c.act, raster.liste) { neuLesen() } } })
            WAHL -> {}
            else -> addView(c.symbol(R.drawable.ic_mehr, "Menü") { menue() })
        }
    }
    private fun menue() {
        val c = context; val a = c.act; val b = Blatt(c)
        if (art == ONLINE) {
            if (raster.liste.isNotEmpty()) { b.zeile(R.drawable.ic_haken, "Auswählen", "Zum Teilen oder aufs Handy holen") { raster.auswahlStart() }; b.zeile(R.drawable.ic_raster, "Größe der Bilder ändern", "Oder mit zwei Fingern im Raster ziehen") { raster.spaltenWechsel() } }
            b.zeile(R.drawable.ic_wolke, "Stand, Hochladen und Konto", if (Wolke.angemeldet(c)) Wolke.status else "Noch nicht verbunden") { a.schichtAuf(WolkeSeite(c)) }
            if (Wolke.angemeldet(c)) { b.zeile(R.drawable.ic_drehen, "Jetzt nachsehen, ob es Neues gibt") { if (!Wolke.laeuft) Wolke.abgleichen(c, {}) { f -> if (f != null && !a.isDestroyed) Meldung.zeigen(a, f) }; leiste?.stand() }
                b.dazu(c.schalter("Videos und Großes auch über mobile Daten", "Aus: Piks fragt vorher", Online.darfFunk(c)) { Einst.setze(c, "online_funk", it) }) }
            b.zeigen(); return
        }
        b.zeile(R.drawable.ic_haken, "Auswählen", "Oder ein Bild lange drücken und weiterziehen") { raster.auswahlStart() }
        b.zeile(R.drawable.ic_raster, "Größe der Bilder ändern", "Oder mit zwei Fingern im Raster ziehen") { raster.spaltenWechsel() }
        if (raster.liste.isNotEmpty() && art != TRESOR) b.zeile(R.drawable.ic_dia, "Diashow") { val s = Betrachter(c, { raster.liste }, raster.liste[0], null); a.schichtAuf(s); s.auf(null); s.diashow() }
        if (art == TRESOR && fach.isEmpty() && Lager.db.rawQuery("SELECT COUNT(*) FROM film WHERE NOT (${Entwuerfe.OFFENE})", null).use { it.moveToFirst(); it.getInt(0) } > 0) b.zeile(R.drawable.ic_film, "Angefangene Filme", "Weiter schneiden, wo du aufgehört hast") { a.schichtAuf(EntwurfSeite(c, true)) }
        if (art == TRESOR) { b.zeile(R.drawable.ic_plus, "Neuer Ordner", if (fach.isEmpty()) "Auch ganze Ordner gehen: in „Alben“ gedrückt halten" else "Hier in „$name“") { Tresor.neuesFach(a, fach) }
            if (fach.isEmpty()) Tresor.menue(a, b) { neuLesen() } else Tresor.fachMenue(a, b, fach) { p -> if (p.isEmpty()) a.schichtAb(this, true) else { fach = p; name = Ordner.schoen(p.substringAfterLast('/')); titel.text = name; neuLesen() } } }
        if (art == LISTE && raster.liste.isNotEmpty()) {
            b.zeile(R.drawable.ic_film, "Film daraus machen", "Aus allen ${zahl(raster.liste.size)} Aufnahmen, auf Wunsch von selbst geschnitten") { Aktionen.filmAus(a, name, raster.liste) }
            b.zeile(R.drawable.ic_teilen, "Alle weitergeben", "Einzeln oder als ein Paket") { Aktionen.weitergeben(a, name, raster.liste) }
        }
        ordner?.let { Sicht.zeile(b, a, Sicht.ordnerSchl(it), name); if (raster.liste.isNotEmpty()) b.zeile(R.drawable.ic_schloss, "Ganzen Ordner in den Tresor legen", "Mit seinen Unterordnern, jederzeit zurückzuholen") { Tresor.ordnerHinein(a, it, raster.liste) { a.schichtAb(this, true) } } }
        if (album != null) {
            Sicht.zeile(b, a, Sicht.albumSchl(album.id), name)
            if (raster.liste.isNotEmpty()) b.zeile(R.drawable.ic_schloss, "Ganzes Album in den Tresor legen", "Dort wird daraus ein Ordner") { Tresor.albumHinein(a, name, raster.liste) }
            b.zeile(R.drawable.ic_stift, "Album umbenennen") { Blatt.eingabe(c, "Album umbenennen", name, "Name", "Umbenennen") { Lager.albumName(album.id, it); name = it; titel.text = it } }
            b.zeile(R.drawable.ic_muell, "Album auflösen", "Die Bilder bleiben erhalten", farbe = Stil.WARN) { Blatt.frage(c, "Album „$name“ auflösen?", "Nur das Album verschwindet, die Bilder bleiben.", "Auflösen") { Lager.albumWeg(album.id); a.schichtAb(this, true) } }
        }
        if (person != null) {
            b.zeile(R.drawable.ic_stift, if (name == UNBENANNT) "Namen geben" else "Namen ändern") { PersonenWahl.benennen(c, person) { n -> name = n; titel.text = n } }
            b.zeile(R.drawable.ic_person, "Ist dieselbe Person wie …") { Lager.io.execute { val l = Analyse.personen().filter { it.id != person.id }; haupt.post { PersonenWahl.zeigen(a, l) { x -> Analyse.personZusammen(person.id, x.id); if (person.name.isEmpty() && x.name.isNotEmpty()) { Analyse.personName(person.id, x.name); name = x.name; titel.text = x.name } } } } }
            b.zeile(R.drawable.ic_zu, "Diese Person nicht anzeigen") { Analyse.personWeg(person.id); a.schichtAb(this, true) }
        }
        if (art == GALERIE) b.zeile(R.drawable.ic_ordner, "Was hier erscheint", Sicht.wort(c)) { Sicht.wahl(a) }
        if (art == GALERIE) b.zeile(R.drawable.ic_wolke, "OneDrive", if (Wolke.angemeldet(c)) Wolke.status else "Zeigen, was schon gesichert ist") { a.schichtAuf(WolkeSeite(c)) }
        if (art == GALERIE) b.zeile(R.drawable.ic_pc, "Mein PC", Verbund.status(c)) { a.schichtAuf(PcSeite(c)) }
        if (art == GALERIE) b.zeile(R.drawable.ic_einst, "Einstellungen") { a.schichtAuf(Einstellungen(c)) }
        b.zeigen()
    }
    private fun LinearLayout.wahlKnoepfe() {
        val c = context; val a = c.act; val w = { raster.gewaehlt.toList() }; val ende = { raster.auswahlEnde() }
        fun k(r: Int, t: String, f: (List<Medium>) -> Unit) = addView(c.symbolText(r, t) { val l = w(); if (l.isNotEmpty()) f(l) }, lin(0, INHALT, 1f))
        when (art) {
            ONLINE -> { k(R.drawable.ic_teilen, "Teilen") { Online.teilen(a, it) }; k(R.drawable.ic_holen, "Aufs Handy") { Online.holen(a, it); ende() }; k(R.drawable.ic_info, "Größe") { l -> Meldung.zeigen(a, "${zahl(l.size)} ausgewählt, zusammen " + bytes(l.sumOf { it.groesse })) } }
            PAPIERKORB -> { k(R.drawable.ic_undo, "Wiederherstellen") { l -> Aktionen.zurueckholen(a, l.map { it.uri }) { ende(); neuLesen() } }; k(R.drawable.ic_muell, "Endgültig löschen") { l -> Aktionen.endgueltig(a, l) { ende(); neuLesen() } } }
            TRESOR -> { k(R.drawable.ic_teilen, "Teilen") { Tresor.teilen(a, it) }; k(R.drawable.ic_schloss, "Herausholen") { Tresor.heraus(a, it) { ende(); neuLesen() } }; k(R.drawable.ic_ordner, "Ordner") { Tresor.verschieben(a, it) { ende() } }; k(R.drawable.ic_muell, "Löschen") { Tresor.loeschen(a, it) { ende(); neuLesen() } }
                k(R.drawable.ic_mehr, "Mehr") { roh -> val l = Tresor.fuerFilm(roh); if (l.isEmpty()) { Meldung.zeigen(a, "Diese Dateien müssen erst verschlüsselt werden. Öffne den Tresor noch einmal."); return@k }; val b = Blatt(c).titel("${zahl(l.size)} ausgewählt", "Was dabei entsteht, kommt wieder in den Tresor.")
                    b.gruppe("Film und Ton") {
                        if (l.size >= 2 || l.any { it.art == VIDEO }) zeile(R.drawable.ic_film, "Film schneiden", "Kürzen, ordnen, Musik darunterlegen") { ende(); a.schichtAuf(FilmSeite(c, l)) }
                        if (l.any { it.art == VIDEO }) zeile(R.drawable.ic_auto, "Autoschnitt", "Piks schneidet die besten Stellen auf ein Lied") { ende(); a.schichtAuf(FilmSeite(c, l, auto = true)) }
                        if (l.size >= 2 && l.any { it.art == VIDEO }) zeile(R.drawable.ic_raster, "Videocollage", "Geteiltes Bild oder kleines Fenster") { ende(); a.schichtAuf(FeldSeite(c, l)) }
                        if (l.all { it.art == VIDEO }) zeile(R.drawable.ic_haken, "Beste Momente markieren", "Sie kommen beim Autoschnitt sicher in den Film") { ende(); a.schichtAuf(MomentSeite(c, l)) }
                        if (l.all { it.art == VIDEO }) zeile(R.drawable.ic_ton, "Guter Ton", if (l.size == 1) "Handyton durch eine saubere Aufnahme ersetzen" else "Eine Aufnahme für alle, Piks findet die Stellen") { if (l.size == 1) { ende(); a.schichtAuf(TonSeite(c, l[0])) } else GuterTon.viele(a, l, ende) }
                    }
                    if (l.any { it.art == BILD }) b.gruppe("Bilder verändern") {
                        zeile(R.drawable.ic_filter, "Look anwenden", "Eigener Look oder Filter, Originale bleiben") { Looks.anwenden(a, l, ende) }
                        if (l.size in 2..CollageSeite.MAX) zeile(R.drawable.ic_bild, "Collage im goldenen Rahmen") { a.schichtAuf(CollageSeite(c, l, ende)) }
                    }
                    b.zeigen() } }
            else -> {
                k(R.drawable.ic_teilen, "Teilen") { Aktionen.teilen(a, it) }; k(R.drawable.ic_album, "Album") { Aktionen.insAlbum(a, it, ende) }; k(R.drawable.ic_ordner, "Verschieben") { Aktionen.verschieben(a, it, ende) }; k(R.drawable.ic_muell, "Löschen") { Aktionen.loeschen(a, it, ende) }
                k(R.drawable.ic_mehr, "Mehr") { l -> val b = Blatt(c).titel("${zahl(l.size)} ausgewählt"); val alleFav = l.all { it.id in Lager.fav }
                    b.zeile(if (alleFav) R.drawable.ic_herz else R.drawable.ic_herz_voll, if (alleFav) "Aus den Favoriten nehmen" else "Zu den Favoriten") { Lager.favorit(l.map { it.id }, !alleFav); ende() }
                    if (album != null && album.regel == null) b.zeile(R.drawable.ic_zu, "Aus diesem Album nehmen") { Lager.ausAlbum(album.id, l.map { it.id }); ende() }
                    if (person != null) b.zeile(R.drawable.ic_zu, "Das ist nicht $name") { Analyse.nichtDiese(person.id, l.map { it.id }); ende() }
                    b.gruppe("Film und Ton") {
                        if ((l.size >= 2 || l.any { it.art == VIDEO })) zeile(R.drawable.ic_film, "Film schneiden", "Kürzen, ordnen, Musik darunterlegen") { ende(); a.schichtAuf(FilmSeite(c, l)) }
                        if (l.any { it.art == VIDEO }) zeile(R.drawable.ic_auto, "Autoschnitt", "Piks schneidet die besten Stellen auf ein Lied") { ende(); a.schichtAuf(FilmSeite(c, l, auto = true)) }
                        if (l.size >= 2 && l.any { it.art == VIDEO }) zeile(R.drawable.ic_raster, "Videocollage", "Geteiltes Bild oder kleines Fenster") { ende(); a.schichtAuf(FeldSeite(c, l)) }
                        if (l.all { it.art == VIDEO }) zeile(R.drawable.ic_ton, "Guter Ton", if (l.size == 1) "Handyton durch eine saubere Aufnahme ersetzen" else "Eine Aufnahme für alle, Piks findet die Stellen") { if (l.size == 1) { ende(); a.schichtAuf(TonSeite(c, l[0])) } else GuterTon.viele(a, l, ende) }
                    }
                    b.gruppe("Bilder verändern") {
                        if (l.any { it.art == BILD }) zeile(R.drawable.ic_filter, "Look anwenden", "Eigener Look oder Filter, Originale bleiben") { Looks.anwenden(a, l, ende) }
                        if (l.size in 2..CollageSeite.MAX) zeile(R.drawable.ic_bild, "Collage im goldenen Rahmen") { a.schichtAuf(CollageSeite(c, l, ende)) }
                        zeile(R.drawable.ic_drehen, "Drehen ohne Verlust") { Drehen.fragen(a, l, ende) }
                    }
                    b.gruppe("Ordnen und sichern") {
                        zeile(R.drawable.ic_stift, "Umbenennen", if (l.size > 1) "Gemeinsamer Name mit Nummer" else "") { Aktionen.umbenennen(a, l, ende) }
                        if (Wolke.darfHochladen(c) && l.any { Wolke.stand(it) != true && Frei.an(it) }) zeile(R.drawable.ic_hoch, "Nach OneDrive hochladen") { Wolke.hochladenStart(a, l.filter { Wolke.stand(it) != true && Frei.an(it) }, Einst.an(c, "hoch_wlan", true)); ende() }
                        Frei.zeile(b, a, l, ende)
                        zeile(R.drawable.ic_pc, "An den PC senden", if (Verbund.gekoppelt(c)) "In voller Qualität über dein WLAN" else "Dafür Handy und PC einmal verbinden") { Verbund.senden(a, l); ende() }
                        zeile(R.drawable.ic_schloss, "In den Tresor legen") { Tresor.hinein(a, l, ende) }
                    }
                    b.dazu(c.zeile(R.drawable.ic_info, "Zusammen " + bytes(l.sumOf { it.groesse }))); b.zeigen() }
            }
        }
    }
    private fun wahlStand() {
        val an = raster.auswahlAn; val n = raster.gewaehlt.size; wahlText.text = if (n == 0) "Bilder antippen" else "${zahl(n)} ausgewählt"
        val war = wahlKopf.visibility == VISIBLE
        if (an != war) { if (an) { for (v in listOf<View>(wahlKopf, wahlFuss)) { v.visibility = VISIBLE; v.alpha = 0f; v.animate().alpha(1f).setDuration(160).withEndAction(null).start() } } else for (v in listOf<View>(wahlKopf, wahlFuss)) v.animate().alpha(0f).setDuration(140).withEndAction { v.visibility = GONE }.start(); auswahl?.invoke(an) }
        wahlFuss.alpha = if (n == 0 && war) .4f else if (war) 1f else wahlFuss.alpha
    }
    private var laeuft = false; private var nochmal = false
    fun neuLesen() {
        if (art == GALERIE) { raster.setze(quelle()); Rueckblick.leiste(context, zusatz); return }
        if (art == ONLINE) leiste?.stand()
        if (laeuft) { nochmal = true; return }; laeuft = true
        if (art == TRESOR) { val f = fach; Lager.io.execute { val l = runCatching { Tresor.liste(f) }.getOrDefault(emptyList()); val k = runCatching { Tresor.faecherIn(f) }.getOrDefault(emptyList()); haupt.post { laeuft = false; if (Tresor.offen) faecher(k); raster.setze(l, true); if (nochmal) { nochmal = false; neuLesen() } } }; return }
        Lager.io.execute { val l = runCatching(quelle).getOrDefault(emptyList()); haupt.post { laeuft = false; raster.setze(l, art != PAPIERKORB); if (art == ONLINE) onlineLeer(); if (nochmal) { nochmal = false; neuLesen() } } }
    }
    private var fachSchl = ""
    /** Die Ordner im Tresor als Reihe über den Bildern; sie springt nach einer Aktion nicht an den Anfang */
    private fun faecher(l: List<Tresor.Fach>) { val c = context; raster.leerText = if (l.isNotEmpty()) (if (fach.isEmpty()) "Alles liegt in Ordnern." else "") else if (fach.isEmpty()) "Der Tresor ist leer.\nLege Bilder über „Mehr“ hinein." else "Noch nichts in diesem Ordner.\nWähle im Tresor Bilder aus\nund tippe auf „Ordner“."; raster.invalidate()
        val k = l.joinToString("|") { "${it.pfad}/${it.anzahl}/${it.bild?.id}" }; if (k == fachSchl) return; fachSchl = k; val x = (zusatz.getChildAt(0) as? HorizontalScrollView)?.scrollX ?: 0; zusatz.removeAllViews(); if (l.isEmpty()) return
        zusatz.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(c).apply { setPadding(dp(16), dp(4), dp(4), dp(10)); l.forEach { f -> addView(Kachel(c, f.bild, f.name, if (f.anzahl == 0) "Leer" else zahl(f.anzahl)) { c.act.fachOeffnen(f) }.apply { setOnLongClickListener { Tresor.fachHalten(c.act, f); true } }, LinearLayout.LayoutParams(dp(112), INHALT).apply { marginEnd = dp(12) }) } }); post { scrollTo(x, 0) } }) }
    private fun onlineLeer() { val c = context; raster.leerText = when { !Wolke.angemeldet(c) -> ""; !Wolke.gelesen(c) -> if (Wolke.laeuft) "OneDrive wird zum ersten Mal gelesen.\nDas kann ein paar Minuten dauern." else "OneDrive wurde noch nicht gelesen."; Online.alle.isEmpty() -> "In OneDrive liegen keine Bilder."; else -> "Alle Bilder aus OneDrive\nliegen auch auf dem Handy." }; if (raster.liste.isEmpty()) { raster.invalidate(); leiste?.monat("") } }
    override fun datenNeu() = neuLesen()
    override fun zurueck(): Boolean { if (raster.auswahlAn && !sammelt) { raster.auswahlEnde(true); return true }; if (haupt1) return false; context.act.schichtAb(this, true); return true }
}
const val UNBENANNT = "Wer ist das?"

/** Bild mit Name und Anzahl darunter */
class Kachel(c: Context, private val m: Medium?, private val name: String, private val anzahl: String, private val rahmenB: Boolean = Stil.b, private val rund: Bitmap? = null, tun: () -> Unit) : View(c) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val z = RectF(); private val q = Rect(); private val fuss get() = dpf(if (anzahl.isEmpty()) 28f else if (rahmenB) 50f else 46f)
    var verhaeltnis = 1f
    init { contentDescription = if (anzahl.isEmpty()) name else "$name, $anzahl"; background = null; foreground = welle(); isClickable = true; setOnClickListener { tun() } }
    override fun onMeasure(w: Int, h: Int) { val b = MeasureSpec.getSize(w); setMeasuredDimension(b, (b / verhaeltnis + fuss).toInt()) }
    override fun onDraw(c: Canvas) {
        z.set(0f, 0f, width.toFloat(), height - fuss)
        if (rund != null) { val r = width / 2f - dpf(3f); c.save(); val k = android.graphics.Path().apply { addCircle(width / 2f, width / 2f, r - dpf(4f), android.graphics.Path.Direction.CW) }; c.clipPath(k); z.set(dpf(3f), dpf(3f), width - dpf(3f), width - dpf(3f)); c.drawBitmap(rund, null, z, p); c.restore(); p.style = Paint.Style.STROKE; p.strokeWidth = dpf(1.3f); p.color = Stil.GOLD; c.drawCircle(width / 2f, width / 2f, r, p); p.style = Paint.Style.FILL }
        else {
            if (rahmenB) { p.style = Paint.Style.FILL; p.color = Stil.RAHMEN; c.drawRect(z, p); p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, dpf(1f)); p.color = Stil.GOLD_DUNKEL; c.drawRect(z.left + 1, z.top + 1, z.right - 1, z.bottom - 1, p); p.style = Paint.Style.FILL; val i = dpf(if (width < dp(130)) 5f else 9f); z.inset(i, i) }
            var e = if (m == null) null else Vorschau.hole(m, z.height().toInt().coerceAtLeast(z.width().toInt())); if (e == null && m != null) { Vorschau.bitte(m, maxOf(z.height(), z.width()).toInt(), ::invalidate); e = Vorschau.irgendeine(m) }
            if (e == null) { p.color = 0xFF161513.toInt(); c.drawRect(z, p) } else { val b = e.bild; val v = z.width() / z.height(); val w = minOf(b.width.toFloat(), b.height * v); val h = w / v; val o = (b.height - h) * .42f; q.set(((b.width - w) / 2).toInt(), o.toInt(), ((b.width + w) / 2).toInt(), (o + h).toInt()); c.drawBitmap(b, q, z, p) }
        }
        val mitte = rahmenB || rund != null; p.textAlign = if (mitte) Paint.Align.CENTER else Paint.Align.LEFT; val x = if (mitte) width / 2f else 0f; val y = height - fuss
        p.color = Stil.TEXT; p.typeface = if (rahmenB && rund == null) Stil.titelSchrift(context) else Stil.schrift(context, 500); p.textSize = dpf(if (width < dp(130)) 14f else 16f)
        c.drawText(android.text.TextUtils.ellipsize(name, android.text.TextPaint(p), width.toFloat(), android.text.TextUtils.TruncateAt.END).toString(), x, y + dpf(20f), p)
        if (anzahl.isNotEmpty()) { p.color = Stil.MATT; p.typeface = Stil.schrift(context); p.textSize = dpf(13f); c.drawText(anzahl, x, y + dpf(38f), p) }
    }
}

/** Design B: Alben hängen als Bilder an goldenen Drähten */
class Wand(c: Context) : ViewGroup(c) {
    private val p = Paint()
    init { setWillNotDraw(false); setPadding(dp(20), 0, dp(20), 0) }
    private val pos = ArrayList<Rect>()
    override fun onMeasure(w: Int, h: Int) {
        val b = MeasureSpec.getSize(w) - paddingLeft - paddingRight; val l = dp(20); val gr = (b - l) * 58 / 100; val kl = b - l - gr; pos.clear(); var yl = dp(28); var yr = dp(60)
        for (i in 0 until childCount) { val k = getChildAt(i) as Kachel; val zeile = i / 2; val links = i % 2 == 0; val gross = links == (zeile % 2 == 0); val breit = if (gross) gr else kl; k.verhaeltnis = if (gross) .84f else .8f; k.measure(MeasureSpec.makeMeasureSpec(breit, MeasureSpec.EXACTLY), 0)
            val x = if (links) paddingLeft else paddingLeft + b - breit; val y = if (links) yl else yr; pos += Rect(x, y, x + breit, y + k.measuredHeight); if (links) yl = y + k.measuredHeight + dp(26) else yr = y + k.measuredHeight + dp(26)
            // nächste Zeile darf sich seitlich nicht überschneiden
            if (!links) { val u = maxOf(yl, yr); yl = maxOf(yl, u - dp(30)); yr = maxOf(yr, u - dp(30)) } }
        // breites Bild unter breitem Nachbarn: zeilenweise freihalten
        for (i in 2 until pos.size) for (j in maxOf(0, i - 3) until i) if (Rect.intersects(pos[i], pos[j])) pos[i].offset(0, pos[j].bottom - pos[i].top + dp(18))
        setMeasuredDimension(MeasureSpec.getSize(w), (pos.maxOfOrNull { it.bottom } ?: 0) + dp(8))
    }
    override fun onLayout(g: Boolean, l: Int, t: Int, r: Int, b: Int) { for (i in 0 until childCount) pos[i].let { getChildAt(i).layout(it.left, it.top, it.right, it.bottom) } }
    override fun onDraw(c: Canvas) {
        p.color = Stil.GOLD; c.drawRect(0f, 0f, width.toFloat(), maxOf(1f, dpf(1f)), p); p.color = Stil.GOLD_DUNKEL
        for (i in pos.indices) { val a = pos[i]; val o = pos.take(i).lastOrNull { it.left < a.right && it.right > a.left && it.bottom <= a.top }; val x = if (o == null) a.centerX() else maxOf(a.left, o.left) + dp(7); c.drawRect(x.toFloat(), if (o == null) 0f else o.bottom - dpf(50f), x + maxOf(1f, dpf(.8f)), a.top.toFloat(), p) }
    }
}

/** Seiten 2 und 3: Inhalt wird im Hintergrund gesammelt und nur neu gebaut, wenn sich wirklich etwas geändert hat. */
/** Gedrückt halten */
fun <T : View> T.halten(tun: () -> Unit): T { setOnLongClickListener { tun(); true }; return this }

abstract class Sammelseite(c: Context, private val ueber: String) : FrameLayout(c) {
    protected val inhalt = c.spalte(); private val rolle = ScrollView(c).apply { isVerticalScrollBarEnabled = false }; protected val kopf = LinearLayout(c)
    private var stand = ""; private var laeuft = false; private var nochmal = false
    init {
        setBackgroundColor(Stil.grund); val s = c.spalte(); addView(s, rahmen())
        kopf.apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(if (Stil.b) dp(52) else dp(20), dp(4), dp(4), dp(4)); addView(c.titel(ueber).apply { if (Stil.b) gravity = Gravity.CENTER }, lin(0, INHALT, 1f)) }
        s.addView(kopf, lin().apply { topMargin = Rand.oben }); s.addView(rolle, lin(VOLL, 0, 1f)); rolle.addView(inhalt); inhalt.setPadding(0, 0, 0, Rand.unten + dp(84))
    }
    /** Hintergrund: Kennung des Zustands und Bauplan für die Oberfläche */
    abstract fun sammeln(): Pair<String, () -> Unit>
    fun neu() {
        if (laeuft) { nochmal = true; return }; laeuft = true
        Lager.io.execute { val r = runCatching { sammeln() }; haupt.post { laeuft = false; r.onSuccess { (k, bau) -> if (k != stand) { stand = k; bleiben(bau) } }.onFailure { android.util.Log.w("piks", "Seite", it) }; if (nochmal) { nochmal = false; neu() } } }
    }
    /** Zuletzt geöffnete Zeile: an ihr richtet sich die Stelle aus, auch wenn darüber etwas dazukommt oder umsortiert wird */
    protected var anker = ""
    /** Neu sortiert oder gesucht: dann soll die Seite keiner Zeile folgen */
    protected var ohneAnker = false
    private fun sichtbar(v: View) = v.bottom > rolle.scrollY && v.top < rolle.scrollY + rolle.height
    /** Neu aufbauen, ohne dass etwas springt: Seite und waagrechte Leisten (Personen, Orte …) stehen danach wieder da, wo sie waren */
    private fun bleiben(bau: () -> Unit) {
        val fest = inhalt.findViewWithTag<View>(anker)?.takeIf(::sichtbar) ?: (0 until inhalt.childCount).map { inhalt.getChildAt(it) }.firstOrNull { it is OrdnerZeile && it.top >= rolle.scrollY && sichtbar(it) }; val name = if (ohneAnker) null else fest?.tag; ohneAnker = false; val ab = (fest?.top ?: 0) - rolle.scrollY
        val y = rolle.scrollY; val alt = leisten().mapValues { it.value.scrollX }.filterValues { it > 0 }; inhalt.removeAllViews(); bau(); if (y == 0 && alt.isEmpty()) return
        val o = rolle.viewTreeObserver; o.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener { override fun onPreDraw(): Boolean { (if (o.isAlive) o else rolle.viewTreeObserver).removeOnPreDrawListener(this); rolle.scrollTo(0, if (y == 0) 0 else name?.let { inhalt.findViewWithTag<View>(it) }?.let { it.top - ab } ?: y); leisten().forEach { (n, v) -> alt[n]?.let { v.scrollTo(it, 0) } }; return true } })
    }
    /** Waagrechte Leisten nach ihrer Überschrift */
    private fun leisten(): Map<String, HorizontalScrollView> { val m = HashMap<String, HorizontalScrollView>(); var n = ""; for (i in 0 until inhalt.childCount) { val v = inhalt.getChildAt(i); if (v is HorizontalScrollView) m[n] = v else ((v as? LinearLayout)?.getChildAt(0) as? android.widget.TextView)?.let { n = it.text.toString() } }; return m }
    protected fun gitter(n: Int, k: List<View>, luecke: Int = 12): LinearLayout = context.spalte().apply { setPadding(dp(20), dp(4), dp(20) - dp(luecke), 0); k.chunked(n).forEach { z -> addView(LinearLayout(context).apply { z.forEach { addView(it, lin(0, INHALT, 1f).apply { marginEnd = dp(luecke); bottomMargin = dp(8) }) }; repeat(n - z.size) { addView(View(context), lin(0, 1, 1f).apply { marginEnd = dp(luecke) }) } }) } }
    protected fun quer(k: List<View>, b: Int): View = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(context).apply { setPadding(dp(16), dp(4), dp(16), 0); k.forEach { addView(it, LinearLayout.LayoutParams(dp(b), INHALT).apply { setMargins(dp(4), 0, dp(6), 0) }) } }) }
}

class AlbenSeite(c: Context) : Sammelseite(c, "Alben") {
    private var wort = ""; private var sorte = Einst.p(c).getInt("ordner_sorte", 0).coerceIn(0, 2); private var musikAuf = Einst.an(c, "ordner_musik", false)
    private val feld = Blatt.eingabefeld(c, "", "Album oder Ordner finden")
    init { kopf.addView(c.symbol(R.drawable.ic_plus, "Neues Album", Stil.GOLD) { neuesAlbum(c.act) }); (kopf.parent as LinearLayout).addView(feld, 1, lin().apply { setMargins(dp(20), 0, dp(20), dp(6)) })
        feld.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(e: android.text.Editable?) { val w = e.toString().trim(); if (w != wort) { wort = w; ohneAnker = true; neu() } }; override fun beforeTextChanged(a: CharSequence?, b: Int, d: Int, e: Int) {}; override fun onTextChanged(a: CharSequence?, b: Int, d: Int, e: Int) {} }) }
    private fun passt(n: String) = wort.split(' ').filter { it.isNotEmpty() }.all { n.contains(it, true) }
    /** Ordner, in denen vor allem Musik liegt: Ihre Bilder sind Plattenhüllen und stehen für sich */
    private fun mitMusik(o: Ordner, lieder: Map<String, Int>): Boolean { val pf = o.pfad.trim('/'); if (pf.split('/').any { it.equals("Music", true) || it.equals("Musik", true) }) return true
        val drin = lieder.entries.sumOf { (p, n) -> if (p == pf || p.startsWith("$pf/")) n else 0 }; return drin > 0 && drin >= o.anzahl || (lieder[pf.substringBeforeLast('/', "")] ?: 0) >= 3 && '/' in pf && o.anzahl <= 30 }
    override fun sammeln(): Pair<String, () -> Unit> {
        fun vorn(art: String, l: List<Medium>) = Titelbild.von(art, l.firstOrNull())?.takeIf { l.isNotEmpty() }?.let { t -> val r = l.filter { it.id != t.id }; listOf(t) + if (r.size == l.size) r.drop(1) else r } ?: l   // gleich viele wie vorher, auch wenn das Titelbild von woanders kommt; das Titelbild steht vorn
        val fav = vorn("fav", Lager.favoriten()); val w = wort; val so = sorte; val alAlle = Lager.alben.filter { w.isEmpty() || passt(it.name) }.map { x -> val l = Lager.albumBilder(x); Triple(x, vorn("album:${x.id}", l), l.firstOrNull()?.datum ?: 0) }; val al = when (so) { 0 -> alAlle; 1 -> alAlle.sortedByDescending { it.third }; else -> alAlle.sortedBy { it.first.name.lowercase() } }.map { it.first to it.second }
        // Beim Suchen zählen auch die Unterordner
        val baum = Ordner.baum(Sicht.ordner).let { b -> if (w.isEmpty()) b else ArrayList<Ordner>().also { o -> fun g(x: Ordner) { if (passt(x.name) || passt(x.pfad.substringAfterLast('/'))) o += x; x.kinder.values.forEach { g(Ordner.stauchen(it, it.name)) } }; b.forEach(::g) } }.let { b -> when (so) { 1 -> b.sortedByDescending { it.bild?.datum ?: 0 }; 2 -> b.sortedBy { it.name.lowercase() }; else -> b } }
        val lieder = Lager.audio.filter { it.datei == null }.groupingBy { it.pfad.trim('/') }.eachCount(); val (mu, or) = baum.onEach { it.bild = Titelbild.von("ordner:${it.pfad}", it.bild) }.partition { mitMusik(it, lieder) }; val tr = Tresor.anzahl(); val fi = Lager.db.rawQuery("SELECT COUNT(*) FROM film WHERE ${Entwuerfe.OFFENE}", null).use { it.moveToFirst(); it.getInt(0) }
        val k = "${fav.size}/${fav.firstOrNull()?.id}|" + al.joinToString { "${it.first.id}${it.first.name}${it.second.size}/${it.second.firstOrNull()?.id}" } + "|" + or.joinToString { "${it.pfad}${it.anzahl}/${it.bild?.id}" } + "|" + mu.joinToString { "${it.pfad}${it.anzahl}/${it.bild?.id}" } + "|$w|$so|$musikAuf|$tr|$fi|" + Sicht.ohne(context).sorted()
        return k to { bauen(fav, al, or, mu, w, tr, fi) }
    }
    private fun bauen(fav: List<Medium>, al: List<Pair<Album, List<Medium>>>, or: List<Ordner>, mu: List<Ordner>, w: String, tr: Int, fi: Int) {
        val c = context; val a = c.act; fun n(i: Int) = if (Stil.b) (if (i == 1) "1 Bild" else "${zahl(i)} Bilder") else zahl(i)
        fun ohne(x: Album) = if (Sicht.weg(c, Sicht.albumSchl(x.id))) ", nicht in der Galerie" else ""
        val favTun = { a.schichtAuf(RasterSeite(c, "Favoriten", { Lager.favoriten() })) }
        fun zeilen(l: List<Ordner>) = l.forEach { o -> inhalt.addView(OrdnerZeile(c, o) { anker = "o:${o.pfad}"; a.schichtAuf(OrdnerSeite(c, o)) }.halten { Halten.ordner(a, o) }) }
        val sorten = listOf("Größte zuerst", "Neueste zuerst", "Nach Name"); val weiter: (View) -> Unit = { sorte = (sorte + 1) % sorten.size; Einst.p(c).edit().putInt("ordner_sorte", sorte).apply(); ohneAnker = true; neu() }
        if (w.isNotEmpty()) {
            if (al.isNotEmpty()) { inhalt.addView(c.bereich("Alben")); inhalt.addView(gitter(2, al.map { (x, l) -> Kachel(c, l.firstOrNull(), x.name, n(l.size) + ohne(x)) { a.albumOeffnen(x) }.apply { verhaeltnis = 1.5f; halten { Halten.album(a, x) } } })) }
            if (or.isNotEmpty()) { inhalt.addView(c.bereich("Ordner", sorten[sorte], weiter)); zeilen(or) }; if (mu.isNotEmpty()) { inhalt.addView(c.bereich("Ordner mit Musik")); zeilen(mu) }
            if (al.isEmpty() && or.isEmpty() && mu.isEmpty()) inhalt.addView(c.text("Kein Album und kein Ordner heißt so. Bilder findest du über die Lupe in der Galerie.", 15f, Stil.MATT).apply { setPadding(dp(20), dp(16), dp(20), 0) }); return }
        if (Stil.b) inhalt.addView(Wand(c).apply { addView(Kachel(c, fav.firstOrNull(), "Favoriten", n(fav.size)) { favTun() }.halten { Halten.favoriten(a) }); al.forEach { (x, l) -> addView(Kachel(c, l.firstOrNull(), x.name, n(l.size) + ohne(x)) { a.albumOeffnen(x) }.halten { Halten.album(a, x) }) } })
        else {
            inhalt.addView(BreitesBild(c, fav.firstOrNull(), "Favoriten", n(fav.size)) { favTun() }.halten { Halten.favoriten(a) }, lin(VOLL, dp(150)).apply { setMargins(dp(20), dp(4), dp(20), dp(14)) })
            if (al.isNotEmpty()) inhalt.addView(gitter(2, al.map { (x, l) -> Kachel(c, l.firstOrNull(), x.name, n(l.size) + ohne(x)) { a.albumOeffnen(x) }.apply { verhaeltnis = 1.5f; halten { Halten.album(a, x) } } }))
        }
        if (al.isEmpty()) inhalt.addView(c.zeile(R.drawable.ic_plus, "Erstes Album anlegen", "Bilder bleiben, wo sie sind; ein Album sammelt sie nur") { neuesAlbum(a) })
        if (fi > 0) inhalt.addView(c.zeile(R.drawable.ic_film, "Angefangene Filme", "Weiter schneiden, wo du aufgehört hast", zahl(fi)) { a.schichtAuf(EntwurfSeite(c)) })
        inhalt.addView(c.bereich("Ordner", sorten[sorte], weiter)); zeilen(or)
        if (mu.isNotEmpty()) { inhalt.addView(c.bereich("Ordner mit Musik", if (musikAuf) "Zuklappen" else "${zahl(mu.size)} zeigen") { musikAuf = !musikAuf; Einst.setze(c, "ordner_musik", musikAuf); neu() }); if (musikAuf) zeilen(mu) }
        inhalt.addView(c.bereich("Platz schaffen"))
        inhalt.addView(c.zeile(R.drawable.ic_auto, "Aufräumen", "Doppelte, fast gleiche und unscharfe Bilder, große Videos") { a.schichtAuf(AufraeumSeite(c)) })
        inhalt.addView(c.bereich("Privat und Papierkorb"))
        inhalt.addView(c.zeile(R.drawable.ic_schloss, "Tresor", "Mit eigenem Passwort verschlüsselt") { a.tresorOeffnen() })
        inhalt.addView(c.zeile(R.drawable.ic_muell, "Papierkorb", "Gelöschtes bleibt hier 30 Tage") { a.schichtAuf(RasterSeite(c, "Papierkorb", { runCatching { Lager.abfragen(true) }.getOrDefault(emptyList()).filter { it.art != AUDIO }.sortedBy { it.ablauf }.reversed() }, RasterSeite.PAPIERKORB)) })
    }
    companion object { fun neuesAlbum(a: MainActivity) = Blatt(a).titel("Neues Album")
        .zeile(R.drawable.ic_album, "Selbst zusammenstellen", "Du legst Bilder hinein") { Blatt.eingabe(a, "Neues Album", "", "Name des Albums", "Anlegen") { n -> Lager.albumNeu(n, null) { id -> Lager.alben.firstOrNull { it.id == id }?.let { a.albumOeffnen(it) } } } }
        .zeile(R.drawable.ic_auto, "Füllt sich von selbst", "Du suchst etwas, Piks sammelt alles Passende, auch künftig") { a.sucheOeffnen(""); Meldung.zeigen(a, "Suche etwas und tippe dann auf „Als Album behalten“.", ms = 7000) }.zeigen() }
}

class BreitesBild(c: Context, private val m: Medium?, private val t: String, private val n: String, tun: () -> Unit) : View(c) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val z = RectF(); private val q = Rect()
    init { contentDescription = "$t, $n"; foreground = welle(); setOnClickListener { tun() } }
    override fun onDraw(c: Canvas) {
        z.set(0f, 0f, width.toFloat(), height.toFloat()); val e = m?.let { Vorschau.hole(it, width) ?: run { Vorschau.bitte(it, width, ::invalidate); Vorschau.irgendeine(it) } }
        if (e == null) { p.color = Stil.GOLD_TON; c.drawRect(z, p) } else { val b = e.bild; val v = z.width() / z.height(); val w = minOf(b.width.toFloat(), b.height * v); val h = w / v; val o = (b.height - h) * .45f; q.set(((b.width - w) / 2).toInt(), o.toInt(), ((b.width + w) / 2).toInt(), (o + h).toInt()); c.drawBitmap(b, q, z, p)
            p.shader = android.graphics.LinearGradient(0f, height * .35f, 0f, height.toFloat(), 0, 0xCC000000.toInt(), android.graphics.Shader.TileMode.CLAMP); c.drawRect(z, p); p.shader = null }
        if (m == null) { p.color = Stil.MATT; p.typeface = Stil.schrift(context); p.textSize = dpf(15f); p.textAlign = Paint.Align.LEFT; c.drawText("Tippe im Vollbild auf das Herz.", dpf(16f), dpf(32f), p) }
        p.color = Stil.GOLD; c.drawRect(0f, height - dpf(2f), width.toFloat(), height.toFloat(), p); p.color = Stil.TEXT; p.typeface = Stil.titelSchrift(context); p.textSize = dpf(21f); p.textAlign = Paint.Align.LEFT; c.drawText(t, dpf(16f), height - dpf(18f), p); p.typeface = Stil.schrift(context); p.textSize = dpf(15f); p.textAlign = Paint.Align.RIGHT; c.drawText(n, width - dpf(16f), height - dpf(18f), p)
    }
}
class OrdnerZeile(c: Context, o: Ordner, tun: () -> Unit) : LinearLayout(c) {
    init { tag = "o:${o.pfad}"; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(66); setPadding(dp(20), dp(5), dp(20), dp(5)); background = welle(0x22C9A24A); contentDescription = "Ordner ${o.name}, ${o.anzahl}"; setOnClickListener { tun() }
        addView(Bildchen(c, o.bild), lin(dp(52), dp(52)).apply { marginEnd = dp(16) }); addView(c.spalte().apply { addView(c.text(o.name, 16.5f)); val k = o.kinder.values.sortedByDescending { it.anzahl }.joinToString(", ") { it.name }; if (k.isNotEmpty()) addView(c.text(k, 13f, Stil.MATT).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); if (Sicht.weg(c, Sicht.ordnerSchl(o.pfad))) addView(c.text("Nicht in der Galerie", 13f, Stil.GOLD)) }, lin(0, INHALT, 1f)); addView(c.text(zahl(o.anzahl), 15f, Stil.MATT), lin(INHALT).apply { marginStart = dp(12) }) }
}
class Bildchen(c: Context, private val m: Medium?) : View(c) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG); private val z = Rect(); private val q = Rect()
    override fun onDraw(c: Canvas) { z.set(0, 0, width, height); val e = m?.let { Vorschau.hole(it, width) ?: run { Vorschau.bitte(it, width, ::invalidate); Vorschau.irgendeine(it) } }; if (e == null) { p.color = Stil.GOLD_TON; c.drawRect(z, p) } else { val s = minOf(e.bild.width, e.bild.height); q.set((e.bild.width - s) / 2, (e.bild.height - s) / 2, (e.bild.width + s) / 2, (e.bild.height + s) / 2); c.drawBitmap(e.bild, q, z, p) } }
}

/** Ein Ordner: Unterordner oben als Knöpfe, darunter alle Bilder darin */
fun OrdnerSeite(c: Context, o: Ordner): RasterSeite {
    val pf = o.pfad; val nurEigene = o.kinder.isEmpty()
    val s = RasterSeite(c, o.name, { Sicht.ordner.filter { it.pfad == pf || (!nurEigene && it.pfad.startsWith("$pf/")) } }); s.ordner = pf
    if (o.kinder.isNotEmpty()) s.zusatz.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(c).apply { setPadding(dp(16), dp(2), dp(16), dp(10)); o.kinder.values.map { Ordner.stauchen(it, it.name) }.sortedByDescending { it.anzahl }.forEach { k ->
        addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(14), 0); minimumHeight = dp(46); background = welle(form = GradientDrawable().apply { setColor(Stil.GOLD_TON); setStroke(1, Stil.GOLD_DUNKEL) }); contentDescription = "Unterordner ${k.name}"; addView(android.widget.ImageView(c).apply { setImageResource(R.drawable.ic_ordner); imageTintList = android.content.res.ColorStateList.valueOf(Stil.GOLD) }, lin(dp(20), dp(20)).apply { marginEnd = dp(8) }); addView(c.text(k.name, 15f)); addView(c.text(zahl(k.anzahl), 13f, Stil.MATT), lin(INHALT).apply { marginStart = dp(8) }); setOnClickListener { c.act.schichtAuf(OrdnerSeite(c, k)) }; halten { Halten.ordner(c.act, k) } }, lin(INHALT).apply { marginEnd = dp(8) }) } }) })
    return s
}

class DingeSeite(c: Context) : Sammelseite(c, "Personen & Dinge") {
    private val fort = c.text("", 14f, Stil.MATT).apply { setPadding(dp(20), 0, dp(20), dp(6)); visibility = GONE }
    init { kopf.addView(c.symbol(R.drawable.ic_suche, "Suchen in Personen und Dingen") { c.act.sucheOeffnen("") }); ((kopf.parent) as LinearLayout).addView(fort, 1) }
    private val hoerer: () -> Unit = { stand(); if (!Analyse.laeuft || Analyse.fertig % 5 == 0) neu() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Analyse.hoerer += hoerer; stand() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); Analyse.hoerer -= hoerer }
    fun stand() { val l = Analyse.laeuft && Analyse.gesamt > 0 && Analyse.fertig < Analyse.gesamt; fort.visibility = if (l) VISIBLE else GONE; if (l) fort.text = "Piks schaut sich deine Bilder an: ${zahl(Analyse.fertig)} von ${zahl(Analyse.gesamt)}. Alles bleibt auf dem Handy." }
    override fun sammeln(): Pair<String, () -> Unit> {
        val pe = Analyse.personen(); val titel = { art: String, l: List<Analyse.Ding> -> l.map { d -> val t = Titelbild.von("$art:${d.name}", d.bild); if (t == null || t === d.bild) d else Analyse.Ding(d.name, d.anzahl, t) } }; val di = titel("ding", Analyse.dinge()); val or = titel("ort", Analyse.orte()); val g = pe.take(24).map { it to Gesichter.bild(it) }; val vi = Sicht.sichtbar.count { it.art == VIDEO }; val gi = Sicht.sichtbar.count { it.gif }; val sc = Sicht.sichtbar.count { it.pfad.contains("screenshot", true) }; Wolke.bereit(context)
        val wo = Wolke.status; val of = Wolke.offene().size; val an = Analyse.an(context); val hatOrt = or.isNotEmpty() || Lager.db.rawQuery("SELECT 1 FROM analyse WHERE lat IS NOT NULL LIMIT 1", null).use { it.moveToFirst() }
        val rb = Rueckblick.jahre()
        val k = rb.joinToString { it.titel + it.bilder.size + "/" + Rueckblick.bestes(it).id } + "|" + pe.joinToString { "${it.id}${it.name}${it.gesicht?.id}" + it.anzahl.toString() } + "|" + di.take(12).joinToString { it.name + it.anzahl + "/" + it.bild.id } + "|" + or.take(6).joinToString { it.name + it.anzahl } + "|$vi/$gi/$sc/$wo/$of/$an/$hatOrt/${di.size}"
        return k to { bauen(rb, pe, g, di, or, vi, gi, sc, of, an, hatOrt) }
    }
    private fun bauen(rb: List<Rueckblick.Jahr>, pe: List<Person>, g: List<Pair<Person, Bitmap?>>, di: List<Analyse.Ding>, or: List<Analyse.Ding>, vi: Int, gi: Int, sc: Int, of: Int, an: Boolean, hatOrt: Boolean) {
        val c = context; val a = c.act; stand()
        if (!an) inhalt.addView(c.zeile(R.drawable.ic_auto, "Bilder-Erkennung ist aus", "Antippen schaltet sie ein. Alles bleibt auf dem Handy.") { Einst.setze(c, "analyse", true); Analyse.start(c); neu() })
        else if (pe.isEmpty() && di.isEmpty()) inhalt.addView(c.text("Sobald Piks deine Bilder angesehen hat, findest du hier Personen, Tiere, Orte und Dinge.", 15.5f, Stil.MATT).apply { setPadding(dp(20), dp(8), dp(20), dp(8)); setLineSpacing(0f, 1.2f) })
        if (g.isNotEmpty()) { inhalt.addView(c.bereich("Personen", if (pe.size > 4) "Alle" else "") { PersonenWahl.zeigen(a, pe, true) { a.personOeffnen(it) } }); inhalt.addView(quer(g.map { (p, b) -> Kachel(c, null, p.name.ifEmpty { "Name?" }, zahl(p.anzahl), false, b ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)) { a.personOeffnen(p) }.also { k -> k.setOnLongClickListener { PersonenWahl.benennen(c, p); true } } }, 88))
            val ohne = pe.count { it.name.isEmpty() }; if (ohne > 0) inhalt.addView(c.zeile(R.drawable.ic_person, "Personen benennen", if (ohne == 1) "Eine hat noch keinen Namen" else "${zahl(ohne)} haben noch keinen Namen, eine nach der anderen") { NamensRunde.start(a) }) }
        if (di.isNotEmpty()) { inhalt.addView(c.bereich("Dinge", if (di.size > 9) "Alle" else "") { a.schichtAuf(AlleDinge(c, di)) }); inhalt.addView(gitter(3, di.take(9).map { d -> Kachel(c, d.bild, d.name, zahl(d.anzahl)) { a.dingOeffnen(d.name) }.halten { Halten.ding(a, d.name, "ding", true) { Analyse.mitDing(d.name) } } })) }
        if (hatOrt) { inhalt.addView(c.bereich("Orte")); inhalt.addView(c.zeile(R.drawable.ic_ort, "Karte", "Alle Bilder auf der Landkarte") { a.schichtAuf(Karte(c)) }); if (or.isNotEmpty()) inhalt.addView(quer(or.take(20).map { o -> Kachel(c, o.bild, o.name, zahl(o.anzahl)) { a.schichtAuf(RasterSeite(c, o.name, { Analyse.mitOrt(o.name) })) }.halten { Halten.ding(a, o.name, "ort", false) { Analyse.mitOrt(o.name) } } }, 132)) }
        if (rb.isNotEmpty()) { inhalt.addView(c.bereich("Rückblick")); inhalt.addView(quer(rb.map { j -> Kachel(c, Rueckblick.bestes(j), j.kurz, zahl(j.bilder.size)) { Rueckblick.oeffnen(a, j) } }, 132)) }
        inhalt.addView(c.bereich("Arten"))
        if (vi > 0) inhalt.addView(c.zeile(R.drawable.ic_play, "Videos", rechts = zahl(vi)) { a.schichtAuf(RasterSeite(c, "Videos", { Sicht.sichtbar.filter { it.art == VIDEO } })) })
        if (sc > 0) inhalt.addView(c.zeile(R.drawable.ic_handy, "Bildschirmfotos", rechts = zahl(sc)) { a.schichtAuf(RasterSeite(c, "Bildschirmfotos", { Sicht.sichtbar.filter { it.pfad.contains("screenshot", true) } })) })
        if (gi > 0) inhalt.addView(c.zeile(R.drawable.ic_gif, "Bewegte Bilder", rechts = zahl(gi)) { a.schichtAuf(RasterSeite(c, "Bewegte Bilder", { Sicht.sichtbar.filter { it.gif } })) })
        inhalt.addView(c.zeile(R.drawable.ic_ton, "Musik und Ton") { a.audioOeffnen() })
        inhalt.addView(c.bereich("OneDrive"))
        if (!Wolke.angemeldet(c)) inhalt.addView(c.zeile(R.drawable.ic_wolke, "Zeigen, was gesichert ist", "Einmal verbinden; Piks liest nur") { a.schichtAuf(WolkeSeite(c)) })
        else inhalt.addView(c.zeile(R.drawable.ic_wolke, if (of == 0) "Alles gesichert" else "Noch nicht gesichert", Wolke.status, if (of == 0) "" else zahl(of)) { a.schichtAuf(WolkeSeite(c)) })
    }
}
class AlleDinge(c: Context, l: List<Analyse.Ding>) : FrameLayout(c), Schicht {
    override val leisten get() = true
    init { setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen()); s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(4), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.titel("Alle Dinge", 23f)) })
        s.addView(ScrollView(c).apply { addView(Wolkenzeile(c, l.map { it.name + "  " + zahl(it.anzahl) }) { t -> c.act.dingOeffnen(t.substringBeforeLast("  ")) }.apply { setPadding(0, 0, 0, 0) }, FrameLayout.LayoutParams(VOLL, INHALT).apply { setMargins(dp(20), dp(8), dp(20), Rand.unten + dp(20)) }) }, lin(VOLL, 0, 1f)) }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
}

object Gesichter {
    private val cache = object : android.util.LruCache<Long, Bitmap>(120) {}
    /** Hintergrund: ausgeschnittenes Gesicht, 220 px */
    fun bild(p: Person): Bitmap? {
        val g = p.gesicht ?: return null; cache.get(g.id)?.let { return it }; val m = Lager.nachId[g.medium] ?: return null
        val b = runCatching { Vorschau.lesen(m, 1280) }.getOrNull()?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it } ?: return null
        val s = (maxOf(g.w * b.width, g.h * b.height) * 1.5f).coerceAtMost(minOf(b.width, b.height).toFloat()); val x = ((g.x + g.w / 2) * b.width - s / 2).coerceIn(0f, b.width - s); val y = ((g.y + g.h * .47f) * b.height - s / 2).coerceIn(0f, b.height - s)
        val o = Bitmap.createBitmap(220, 220, Bitmap.Config.ARGB_8888); Canvas(o).drawBitmap(b, Rect(x.toInt(), y.toInt(), (x + s).toInt(), (y + s).toInt()), Rect(0, 0, 220, 220), Paint(Paint.FILTER_BITMAP_FLAG)); cache.put(g.id, o); return o
    }
}
object PersonenWahl {
    /** Namen geben oder ändern; gibt es den Namen schon, lassen sich beide zusammenlegen */
    fun benennen(c: Context, p: Person, danach: (String) -> Unit = {}) = Blatt.eingabe(c, "Wer ist das?", p.name, "Name", "Speichern") { n -> danach(n); Lager.io.execute { val gl = Analyse.personen().firstOrNull { it.id != p.id && it.name.equals(n, true) }; haupt.post { if (gl != null) Blatt.frage(c, "Dieselbe Person?", "„${gl.name}“ gibt es schon. Sollen beide zusammengelegt werden?", "Zusammenlegen") { Analyse.personZusammen(p.id, gl.id); Analyse.personName(p.id, n) } else Analyse.personName(p.id, n) } } }
    /** [benennbar]: gedrückt halten gibt einen Namen */
    fun zeigen(a: MainActivity, l: List<Person>, benennbar: Boolean = false, tun: (Person) -> Unit) = Lager.io.execute { val g = l.take(90).map { it to Gesichter.bild(it) }; haupt.post { val b = Blatt(a).titel("Personen", if (benennbar) "Gedrückt halten gibt einen Namen." else ""); val s = a.spalte().apply { setPadding(dp(16), 0, dp(4), 0) }
    g.chunked(4).forEach { z -> s.addView(LinearLayout(a).apply { z.forEach { (p, x) -> addView(Kachel(a, null, p.name.ifEmpty { "Name?" }, zahl(p.anzahl), false, x ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)) { b.schliessen(); tun(p) }.also { k -> if (benennbar) k.setOnLongClickListener { b.schliessen(); benennen(a, p); true } }, lin(0, INHALT, 1f).apply { marginEnd = a.dp(12) }) }; repeat(4 - z.size) { addView(View(a), lin(0, 1, 1f).apply { marginEnd = a.dp(12) }) } }) }; b.dazu(s).zeigen() } } }

/** Suche: ein Feld, Ergebnisse sofort darunter */
class SuchSeite(c: Context, vor: String) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private var frage = vor; private val feld = Blatt.eingabefeld(c, vor, "Hund Juli 2025, Videos, Rechnung …")
    private val liste = RasterSeite(c, "", { if (frage.isBlank()) emptyList() else Suche.finde(frage) }, merke = "liste"); private val ideen = ScrollView(c); private val zeile = LinearLayout(c); private val zahlT = c.text("", 15f, Stil.MATT)
    private val los = Runnable { suchen() }
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), Rand.oben + dp(6), dp(12), dp(4)); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); feld.imeOptions = EditorInfo.IME_ACTION_SEARCH; addView(feld, lin(0, INHALT, 1f)); addView(c.symbol(R.drawable.ic_zu, "Suche leeren") { feld.setText(""); tastatur(true) }) })
        zeile.apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), 0, dp(12), 0); visibility = GONE; addView(zahlT, lin(0, INHALT, 1f)); addView(c.text("Als Album behalten", 15f, Stil.GOLD, 600).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(8), 0, dp(8), 0); setOnClickListener { tastatur(false); val q = frage.trim(); Blatt.eingabe(c, "Album, das sich selbst füllt", q.replaceFirstChar { it.uppercase() }, "Name", "Behalten") { n -> Lager.albumNeu(n, q); Meldung.zeigen(c.act, "Album „$n“ angelegt. Neue passende Bilder kommen von selbst dazu.") } } }) }
        s.addView(zeile); val k = FrameLayout(c); s.addView(k, lin(VOLL, 0, 1f)); k.addView(liste, rahmen()); k.addView(ideen, rahmen()); ideen.setBackgroundColor(Stil.grund)
        // Kopf der eingebetteten Liste ausblenden – nur die Auswahl nutzt ihn
        (liste.getChildAt(0) as LinearLayout).getChildAt(0).let { kf -> kf.visibility = GONE; liste.auswahl = { an -> kf.visibility = if (an) VISIBLE else GONE; (kf.layoutParams as LinearLayout.LayoutParams).topMargin = 0 } }
        feld.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(e: android.text.Editable) { frage = e.toString(); removeCallbacks(los); postDelayed(los, 160) }; override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} })
        feld.setOnEditorActionListener { _, _, _ -> tastatur(false); merken(); true }
        liste.raster.leerText = "Dazu habe ich nichts gefunden."
        baueIdeen(); suchen(); if (vor.isEmpty()) post { tastatur(true) }
    }
    private fun tastatur(an: Boolean) { val i = context.getSystemService(InputMethodManager::class.java); if (an) { feld.requestFocus(); i.showSoftInput(feld, 0) } else { i.hideSoftInputFromWindow(feld.windowToken, 0); feld.clearFocus() } }
    private fun merken() { val q = frage.trim(); if (q.length > 1) Lager.io.execute { Lager.db.execSQL("INSERT OR REPLACE INTO suche VALUES(?,?)", arrayOf<Any>(q, System.currentTimeMillis())) } }
    private fun suchen() { val leer = frage.isBlank(); ideen.visibility = if (leer) VISIBLE else GONE; zeile.visibility = if (leer) GONE else VISIBLE; liste.neuLesen(); val q = frage; if (!leer) Lager.io.execute { val n = Suche.finde(q).size; haupt.post { if (q == frage) zahlT.text = if (n == 1) "1 Treffer" else "${zahl(n)} Treffer" } } }
    private fun baueIdeen() = Lager.io.execute {
        val letzte = ArrayList<String>(); Lager.db.rawQuery("SELECT wort FROM suche ORDER BY zeit DESC LIMIT 6", null).use { while (it.moveToNext()) letzte += it.getString(0) }; val di = Analyse.dinge().take(14).map { it.name }; val pe = Analyse.personen().filter { it.name.isNotEmpty() }.take(8).map { it.name }; val or = Analyse.orte().take(8).map { it.name }
        haupt.post { val s = context.spalte(); s.setPadding(0, 0, 0, dp(30)); fun t(n: String, l: List<String>) { if (l.isEmpty()) return; s.addView(context.bereich(n)); s.addView(Wolkenzeile(context, l) { w -> feld.setText(w); feld.setSelection(w.length); tastatur(false); merken() }, lin().apply { setMargins(dp(20), 0, dp(20), 0) }) }
            t("Zuletzt gesucht", letzte); t("Personen", pe); t("Dinge", di); t("Orte", or); t("Zeit und Art", listOf("Gestern", "Letzte Woche", "Letzten Monat", "Letztes Jahr", "Sommer", "Videos", "Favoriten", "Beleg")); ideen.removeAllViews(); ideen.addView(s) }
    }
    override fun zurueck(): Boolean { if (liste.raster.auswahlAn) { liste.raster.auswahlEnde(true); return true }; tastatur(false); if (liste.raster.liste.isNotEmpty()) merken(); context.act.schichtAb(this, true); return true }
    override fun datenNeu() = liste.neuLesen()
}

/** Musik und Tonaufnahmen */
class AudioSeite(c: Context) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private var sp: MediaPlayer? = null; private var jetzt: Medium? = null; private val leiste = c.spalte(); private val titel = c.text("", 15.5f, Stil.TEXT, 500); private val regler = SeekBar(c); private val knopf = c.symbol(R.drawable.ic_pause, "Pause oder weiter") { sp?.let { if (it.isPlaying) it.pause() else it.start(); stand() } }
    override fun tonWeg() { sp?.let { if (it.isPlaying) it.pause(); stand() } }
    private val anpasser = object : android.widget.BaseAdapter() { override fun getCount() = Lager.audio.size; override fun getItem(i: Int) = Lager.audio[i]; override fun getItemId(i: Int) = Lager.audio[i].id
        override fun getView(i: Int, alt: View?, p: ViewGroup): View { val m = Lager.audio[i]; val v = alt as? LinearLayout ?: context.zeile(R.drawable.ic_ton, "x", "x", "x"); v.findViewWithTag<TextView>("t").apply { text = m.name.substringBeforeLast('.'); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setTextColor(if (m.id == jetzt?.id) Stil.GOLD else Stil.TEXT) }; v.findViewWithTag<TextView>("z").text = Ordner.schoen(m.pfad.substringAfterLast('/')) + ", " + Tag.tagLang(m.datum); v.findViewWithTag<TextView>("r").text = dauer(m.dauer); v.teilenKnopf(m.name.substringBeforeLast('.')) { LiedTeilen.los(context.act, m) }; return v } }
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen()); s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(4), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.titel("Musik und Ton", 23f), lin(0, INHALT, 1f)); addView(c.symbol(R.drawable.ic_ordner, "Reine Musikordner") { Sicht.musikWahl(c.act) }) })
        s.addView(android.widget.ListView(c).apply { adapter = anpasser; divider = null; selector = android.graphics.drawable.ColorDrawable(0x22C9A24A); setOnItemClickListener { _, _, i, _ -> spiele(Lager.audio[i]) }; setOnItemLongClickListener { _, _, i, _ -> val m = Lager.audio[i]; Blatt(c).titel(m.name).zeile(R.drawable.ic_teilen, "Teilen") { LiedTeilen.los(c.act, m) }.zeile(R.drawable.ic_stift, "Umbenennen") { Aktionen.umbenennen(c.act, listOf(m)) }.zeile(R.drawable.ic_muell, "Löschen") { Aktionen.loeschen(c.act, listOf(m)) }.zeigen(); true } }, lin(VOLL, 0, 1f))
        leiste.apply { visibility = GONE; setBackgroundColor(Stil.BLATT); setPadding(dp(8), dp(8), dp(8), dp(8) + Rand.unten); addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; addView(knopf); addView(titel.apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lin(0, INHALT, 1f)) }); regler.progressTintList = android.content.res.ColorStateList.valueOf(Stil.GOLD); regler.thumbTintList = regler.progressTintList; regler.contentDescription = "Stelle"; addView(regler, lin(VOLL, dp(40))) }
        s.addView(leiste); regler.max = 1000; regler.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(b: SeekBar, p: Int, ich: Boolean) { if (ich) sp?.let { it.seekTo((it.duration.toLong() * p / 1000).toInt()) } }; override fun onStartTrackingTouch(b: SeekBar) {}; override fun onStopTrackingTouch(b: SeekBar) {} })
    }
    private val takt = object : Runnable { override fun run() { val s = sp ?: return; if (!regler.isPressed) regler.progress = (s.currentPosition * 1000L / maxOf(1, s.duration)).toInt(); haupt.postDelayed(this, 300) } }
    private fun stand() { Wach.halten(this, Wach.TON, sp?.isPlaying == true); knopf.setImageResource(if (sp?.isPlaying == true) R.drawable.ic_pause else R.drawable.ic_play) }
    private fun spiele(m: Medium) { sp?.release(); haupt.removeCallbacks(takt); jetzt = m; titel.text = m.name.substringBeforeLast('.'); leiste.visibility = VISIBLE; sp = runCatching { MediaPlayer().apply { setDataSource(context, m.uri); prepare(); setOnCompletionListener { val i = Lager.audio.indexOfFirst { it.id == m.id }; Lager.audio.getOrNull(i + 1)?.let { spiele(it) } ?: stand() }; start() } }.getOrNull(); if (sp == null) Meldung.zeigen(context.act, "Diese Datei lässt sich nicht abspielen."); stand(); haupt.post(takt); anpasser.notifyDataSetChanged() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); Wach.weg(this); haupt.removeCallbacks(takt); sp?.release(); sp = null }
    override fun datenNeu() = anpasser.notifyDataSetChanged()
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
}
