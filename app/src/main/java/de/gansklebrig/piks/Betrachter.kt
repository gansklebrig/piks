package de.gansklebrig.piks

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Ein Bild groß: erst nur das Bild. Ein Tipp zeigt die Knöpfe, noch ein Tipp nimmt sie weg.
 * Links/rechts wischen blättert, nach unten schließt, nach oben zeigt Einzelheiten, Doppeltipp oder zwei Finger vergrößern.
 */
class Betrachter(c: Context, private val holen: () -> List<Medium>, start: Medium, private val raster: Raster? = null,
                 private val tresor: Boolean = false, private val albumId: Long? = null, private val herkunft: String = "", private val online: Boolean = false) : FrameLayout(c), Schicht {
    private var liste = holen().ifEmpty { listOf(start) }
    private var idx = liste.indexOfFirst { it.id == start.id }.coerceAtLeast(0)
    val jetzt: Medium? get() = liste.getOrNull(idx)
    private val flaeche = Flaeche(c)
    private val video = TextureView(c)
    private val oben = LinearLayout(c); private val fuss = c.spalte()
    private val spielKnopf = ImageView(c)
    private val sprungWort = c.text("", 16f, Stil.TEXT, 600).apply { gravity = Gravity.CENTER; setPadding(dp(18), dp(12), dp(18), dp(12)); background = GradientDrawable().apply { setColor(0xB3000000.toInt()); cornerRadius = dpf(26f) }; visibility = GONE; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val titel = c.text("", 16f, Stil.TEXT, 600); private val unter = c.text("", 13f, Stil.MATT)
    private val schild = c.spalte(); private val schildT = c.titel("", 24f); private val schildU = c.text("", 14f, Stil.MATT)
    private val herz = c.symbol(R.drawable.ic_herz, "Favorit", Stil.GOLD) { herzTipp() }
    private val leiste = LinearLayout(c); private val videoZeile = LinearLayout(c)
    private val regler = SeekBar(c); private val zeitL = c.text("0:00", 13f); private val zeitR = c.text("", 13f, Stil.MATT)
    private val pause = c.symbol(R.drawable.ic_pause, "Pause") { spieler?.let { if (it.isPlaying) anhalten() else abspielen() } }
    private var knoepfe = false
    private var spieler: MediaPlayer? = null; private var fuer: Long = 0; private var bereit = false; private var schirm: Surface? = null
    private var dia = false
    private var zu = false
    override val leisten get() = knoepfe

    init {
        isClickable = true
        addView(flaeche, rahmen())
        video.visibility = GONE; video.isOpaque = false
        addView(video, rahmen())
        spielKnopf.apply {
            setImageResource(R.drawable.ic_play); imageTintList = android.content.res.ColorStateList.valueOf(Stil.GOLD); scaleType = ImageView.ScaleType.CENTER; contentDescription = "Abspielen"
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xB3000000.toInt()); setStroke(dp(1), Stil.GOLD) }
            setOnClickListener { abspielen() }; visibility = GONE
        }
        addView(spielKnopf, rahmen(dp(76), dp(76), Gravity.CENTER))
        addView(sprungWort, rahmen(INHALT, INHALT, Gravity.CENTER_VERTICAL).apply { setMargins(dp(36), 0, dp(36), 0) })
        baueLeisten()
        video.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { schirm = Surface(s); spieler?.setSurface(schirm) }
            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { spieler?.setSurface(null); schirm?.release(); schirm = null; return true }
            override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
        }
        neuesBild()
    }

    fun auf(von: RectF?) { flaeche.oeffnen(von) }

    // ---------- Knöpfe ----------
    private fun baueLeisten() {
        val c = context
        oben.apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), Rand.oben + dp(4), dp(4), dp(18))
            if (!Stil.b) background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xCC000000.toInt(), 0x99000000.toInt(), 0))
            addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { schliessen() })
            addView(c.spalte().apply { gravity = Gravity.CENTER_HORIZONTAL; addView(titel, lin(INHALT)); addView(unter, lin(INHALT)); if (Stil.b) visibility = INVISIBLE }, lin(0, INHALT, 1f))
            addView(herz)
            isClickable = true
        }
        schild.apply {
            gravity = Gravity.CENTER_HORIZONTAL; visibility = if (Stil.b) VISIBLE else GONE
            addView(schildT, lin(INHALT)); addView(schildU.apply { gravity = Gravity.CENTER }, lin(INHALT).apply { topMargin = dp(4); bottomMargin = dp(14) })
        }
        videoZeile.apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(20), 0); visibility = GONE
            addView(pause); addView(zeitL)
            regler.progressTintList = android.content.res.ColorStateList.valueOf(Stil.GOLD); regler.thumbTintList = regler.progressTintList; regler.max = 1000
            regler.contentDescription = "Stelle im Video"
            addView(regler, lin(0, dp(44), 1f)); addView(zeitR)
            regler.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, vonMir: Boolean) { val sp = spieler ?: return; if (vonMir && bereit) { sp.seekTo(sp.duration.toLong() * p / 1000, MediaPlayer.SEEK_CLOSEST); zeitL.text = dauer(sp.duration.toLong() * p / 1000) } }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        leiste.apply {
            setPadding(dp(6), dp(6), dp(6), dp(6) + Rand.unten)
            fun k(r: Int, w: String, f: () -> Unit) = addView(c.symbolText(r, w) { f() }, lin(0, INHALT, 1f))
            if (online) {
                k(R.drawable.ic_teilen, "Teilen") { jetzt?.let { Online.teilen(c.act, listOf(it)) } }
                k(R.drawable.ic_holen, "Aufs Handy") { jetzt?.let { Online.holen(c.act, listOf(it)) } }
                k(R.drawable.ic_stift, "Bearbeiten") { bearbeiten() }
                k(R.drawable.ic_info, "Details") { details() }
                herz.visibility = INVISIBLE
            } else if (!tresor) {
                k(R.drawable.ic_teilen, "Teilen") { jetzt?.let { Aktionen.teilen(c.act, listOf(it)) } }
                k(R.drawable.ic_stift, "Bearbeiten") { bearbeiten() }
                k(R.drawable.ic_info, "Details") { details() }
                k(R.drawable.ic_muell, "Löschen") { jetzt?.let { Aktionen.loeschen(c.act, listOf(it)) } }
                k(R.drawable.ic_mehr, "Mehr") { mehr() }
            } else {
                k(R.drawable.ic_teilen, "Teilen") { jetzt?.let { Tresor.teilen(c.act, listOf(it)) } }
                k(R.drawable.ic_schloss, "Herausholen") { jetzt?.let { Tresor.heraus(c.act, listOf(it)) } }
                k(R.drawable.ic_stift, "Bearbeiten") { bearbeiten() }
                k(R.drawable.ic_muell, "Löschen") { jetzt?.let { Tresor.loeschen(c.act, listOf(it)) } }
                k(R.drawable.ic_mehr, "Mehr") { mehrTresor() }
                herz.visibility = INVISIBLE
            }
        }
        fuss.apply {
            if (!Stil.b) { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE6000000.toInt(), 0xB3000000.toInt(), 0)); setPadding(0, dp(22), 0, 0) }
            addView(schild); addView(videoZeile); addView(leiste); isClickable = true
        }
        addView(oben, rahmen(VOLL, INHALT)); addView(fuss, rahmen(VOLL, INHALT, Gravity.BOTTOM))
        oben.alpha = 0f; fuss.alpha = 0f; oben.visibility = INVISIBLE; fuss.visibility = INVISIBLE
    }

    private fun zeigeKnoepfe(an: Boolean) {
        if (dia) { diaEnde(); return }
        if (an == knoepfe) return
        knoepfe = an
        context.act.leistenNeu()
        for (v in listOf(oben, fuss)) {
            v.animate().cancel()
            if (an) { v.visibility = VISIBLE; v.animate().alpha(1f).setDuration(180).withEndAction(null).start() }
            else v.animate().alpha(0f).setDuration(160).withEndAction { v.visibility = INVISIBLE }.start()
        }
        flaeche.rahmenAuf(an && Stil.b)
        beschriften()
    }

    private fun beschriften() {
        val m = jetzt ?: return
        titel.text = if (tresor) m.name else Tag.titel(m.datum, false); unter.text = if (tresor) Tag.tagLang(m.datum) else Tag.uhrzeit(m.datum)
        herz.setImageResource(if (m.id in Lager.fav) R.drawable.ic_herz_voll else R.drawable.ic_herz)
        herz.contentDescription = if (m.id in Lager.fav) "Favorit entfernen" else "Favorit"
        if (Stil.b) {
            schildT.text = Tag.titel(m.datum, false)
            schildU.text = Tag.voll(m.datum) + "\n" + (if (herkunft.isEmpty()) "Bild " else "$herkunft, Bild ") + zahl(idx + 1) + " von " + zahl(liste.size)
            val id = m.id
            if (!tresor && !online) Lager.io.execute { val o = Analyse.ort(id); if (!o.isNullOrEmpty()) haupt.post { if (jetzt?.id == id) schildT.text = o } }
        }
        videoZeile.visibility = if (m.art == VIDEO) VISIBLE else GONE
    }

    private fun neuesBild() { sprungAb = -1; sprungUm = 0L;
        val m = jetzt ?: return
        if (fuer != m.id) stopp()
        spielKnopf.visibility = if (m.art == VIDEO && !dia) VISIBLE else GONE
        if (m.art == VIDEO) { zeitR.text = dauer(m.dauer); zeitL.text = "0:00"; regler.progress = 0; pause.setImageResource(R.drawable.ic_play) }
        flaeche.contentDescription = (if (m.art == VIDEO) "Video" else "Bild") + " im Vollbild, " + Tag.voll(m.datum)
        beschriften()
    }

    private fun herzTipp() {
        val m = jetzt ?: return; val an = m.id !in Lager.fav
        Lager.favorit(listOf(m.id), an); beschriften()
        herz.scaleX = .7f; herz.scaleY = .7f; herz.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
    }

    // ---------- Video ----------
    private val takt = object : Runnable {
        override fun run() {
            val s = spieler ?: return
            // Mit Vorlesehilfe nur einmal je Sekunde melden, sonst kommt sie nicht zur Ruhe
            val ruhig = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java).isEnabled
            if (bereit && s.isPlaying) { val p = s.currentPosition; if (!regler.isPressed && !(ruhig && zeitL.text == dauer(p.toLong()))) { regler.progress = (p * 1000L / maxOf(1, s.duration)).toInt(); zeitL.text = dauer(p.toLong()) } }
            haupt.postDelayed(this, 200)
        }
    }
    private fun abspielen() {
        val m = jetzt ?: return
        // Aus OneDrive läuft das Video direkt aus dem Netz; über mobile Daten nur mit Erlaubnis
        if (m.online != null && !(spieler != null && fuer == m.id) && adresse?.first != m.id) { Online.mitFunk(context.act, if (Online.schonDa(m)) 0 else maxOf(m.groesse, 1), "Das Video", 1) { stromHolen(m) }; return }
        spielKnopf.visibility = GONE; pause.setImageResource(R.drawable.ic_pause); pause.contentDescription = "Pause"
        val s = spieler
        if (s != null && fuer == m.id) { Wach.halten(this, Wach.BILD, true); zuEnde = false; if (bereit) { tonDa(s); s.start() }; return }
        stopp(); fuer = m.id; bereit = false; Wach.halten(this, Wach.BILD, true)   // erst nach stopp(), das nimmt es weg
        video.visibility = VISIBLE; flaeche.videoPlatz()
        spieler = MediaPlayer().apply {
            setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build())
            setOnPreparedListener { bereit = true; tonDa(it); if (sprungAb >= 0) { it.seekTo(sprungAb.toLong(), MediaPlayer.SEEK_CLOSEST); sprungAb = -1 }; it.start(); haupt.post(takt) }
            setOnCompletionListener { anhalten(); zuEnde = true; it.seekTo(0); regler.progress = 0; if (dia) flaeche.weiter() }
            setOnErrorListener { _, _, _ -> stopp(); if (dia) flaeche.weiter() else spielKnopf.visibility = VISIBLE; Meldung.zeigen(context.act, "Dieses Video lässt sich nicht abspielen."); true }
            if (schirm != null) setSurface(schirm) else if (video.isAvailable) { schirm = Surface(video.surfaceTexture); setSurface(schirm) }
            runCatching { val ad = adresse; adresse = null; if (m.online != null) ad!!.second.let { q -> if (q.schluessel == null) setDataSource(q.url) else setDataSource(context, android.net.Uri.parse(q.url), mapOf("Authorization" to "Bearer ${q.schluessel}")) } else if (m.datei != null) setDataSource(Tresor.quelle(m.datei)) else setDataSource(context, m.uri); prepareAsync() }.onFailure { stopp(); Meldung.zeigen(context.act, "Dieses Video lässt sich nicht abspielen.") }
        }
    }
    // ---------- Doppelt tippen springt ----------
    private var sprungUm = 0L; private var sprungZu = 0; private var sprungVor = false; private var sprungAb = -1; private var sprungWeite = 0; /** lief gerade bis zum Schluss durch */ private var zuEnde = false
    private val sprungWeg = Runnable { sprungWort.animate().alpha(0f).setDuration(200).withEndAction { sprungWort.visibility = GONE } }
    /** gerade gesprungen: jeder weitere Tipp auf dieselbe Seite springt noch einmal */
    private fun springtNoch(vor: Boolean) = sprungVor == vor && android.os.SystemClock.uptimeMillis() - sprungUm < 700
    /** 10 Sekunden vor oder zurück. Läuft das Video noch nicht, fängt es dort an. */
    private fun springen(vor: Boolean) { val m = jetzt ?: return; val s = spieler?.takeIf { fuer == m.id }; val noch = springtNoch(vor); val ganz = (if (s != null && bereit) s.duration else m.dauer.toInt()).coerceAtLeast(1)
        val von = if (android.os.SystemClock.uptimeMillis() - sprungUm < 700) sprungZu else if (s != null && bereit) (if (zuEnde && !vor) ganz else s.currentPosition) else maxOf(0, sprungAb); val weiter = zuEnde && !vor; zuEnde = false
        sprungZu = (von + if (vor) 10_000 else -10_000).coerceIn(0, maxOf(0, ganz - 300)); val weit = Math.abs(sprungZu - von); sprungWeite = (if (noch) sprungWeite else 0) + weit; sprungVor = vor; sprungUm = android.os.SystemClock.uptimeMillis()
        if (s != null && bereit) { s.seekTo(sprungZu.toLong(), MediaPlayer.SEEK_CLOSEST); regler.progress = (sprungZu * 1000L / ganz).toInt(); zeitL.text = dauer(sprungZu.toLong()); if (weiter) abspielen() } else { sprungAb = sprungZu; if (s == null) abspielen() }
        android.util.Log.i("piks", "Sprung nach $sprungZu"); sprungWort.text = if (weit == 0) (if (vor) "Ende" else "Anfang") else "${Math.round(sprungWeite / 1000f)} Sekunden ${if (vor) "vor" else "zurück"}"
        (sprungWort.layoutParams as LayoutParams).apply { gravity = Gravity.CENTER_VERTICAL or if (vor) Gravity.RIGHT else Gravity.LEFT; sprungWort.layoutParams = this }; sprungWort.animate().cancel(); sprungWort.alpha = 1f; sprungWort.visibility = VISIBLE; haupt.removeCallbacks(sprungWeg); haupt.postDelayed(sprungWeg, 700); flaeche.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }
    /** Nur ein Video mit Ton hält fremde Musik an */
    private fun tonDa(s: MediaPlayer) { if (runCatching { s.trackInfo.any { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO } }.getOrDefault(true)) Wach.halten(this, Wach.SPIELT, true) }
    private fun ausgespielt() { Wach.halten(this, Wach.BILD, false); Wach.halten(this, Wach.SPIELT, false) }
    /** Kurzzeit-Adresse des Videos aus OneDrive, gilt für genau ein Abspielen */
    private var adresse: Pair<Long, Wolke.Ziel>? = null; private var holt = 0L
    private fun stromHolen(m: Medium) {
        if (holt == m.id) return; holt = m.id; spielKnopf.alpha = .45f
        Thread { val e = runCatching { Online.strom(m) }
            haupt.post { holt = 0; spielKnopf.alpha = 1f; if (zu || jetzt?.id != m.id) return@post; val u = e.getOrNull(); if (!context.act.vorn) { u?.let { adresse = m.id to it }; return@post }; if (u == null) Meldung.zeigen(context.act, (e.exceptionOrNull() as? Wolke.Fehler)?.message ?: "Das Video lässt sich gerade nicht laden.") else { adresse = m.id to u; abspielen() } } }.start()
    }
    /** spielt gerade oder lädt noch */
    private fun videoLaeuft() = spieler != null && fuer == jetzt?.id && (!bereit || spieler!!.isPlaying)
    private fun anhalten() {
        runCatching { if (bereit) spieler?.pause() }; pause.setImageResource(R.drawable.ic_play); pause.contentDescription = "Weiter abspielen"
        if (!dia) spielKnopf.visibility = VISIBLE
        ausgespielt()
    }
    private fun stopp() {
        haupt.removeCallbacks(takt); spieler?.release(); spieler = null; bereit = false; fuer = 0; video.visibility = GONE
        ausgespielt()
    }
    override fun pausieren() { if (spieler != null) { if (!bereit) { stopp(); neuesBild() } else if (spieler!!.isPlaying) anhalten() }; if (dia) diaEnde() }   // noch am Laden: sonst liefe es im Hintergrund los

    // ---------- Diashow ----------
    private val diaTakt = Runnable { if (dia) { if (jetzt?.art == VIDEO) abspielen() else flaeche.weiter() } }
    fun diashow() { zeigeKnoepfe(false); dia = true; spielKnopf.visibility = GONE; Wach.halten(this, "dia", true); haupt.postDelayed(diaTakt, 3500) }
    private fun diaEnde() { dia = false; haupt.removeCallbacks(diaTakt); Wach.halten(this, "dia", false); neuesBild(); Meldung.zeigen(context.act, "Diashow beendet", ms = 1500) }

    // ---------- Aktionen ----------
    /** Dieselbe Aufnahme, wie die Werkzeuge sie brauchen; was dabei entsteht, kommt wieder in den Tresor */
    private fun ausTresor(): Medium? = jetzt?.let { Tresor.fuerFilm(listOf(it)).firstOrNull() } ?: null.also { Meldung.zeigen(context.act, "Diese Datei muss erst verschlüsselt werden. Öffne den Tresor noch einmal.") }
    private fun mehrTresor() { val roh = jetzt ?: return; val m = ausTresor() ?: return; val a = context.act; val b = Blatt(context)
        fun auf(s: () -> android.view.View) { stopp(); neuesBild(); a.schichtAuf(s()) }
        if (m.art == VIDEO) b.gruppe("Video") {
            zeile(R.drawable.ic_film, "Film oder Autoschnitt", "Mit Musik, Übergängen, rückwärts und Bumerang") { stopp(); neuesBild(); Aktionen.filmAus(a, m.name, listOf(m)) }
            zeile(R.drawable.ic_haken, "Beste Momente markieren", "Sie kommen beim Autoschnitt sicher in den Film") { auf { MomentSeite(context, listOf(m)) } }
            zeile(R.drawable.ic_ton, "Musik dazu", "Ein Lied frei darunterlegen, ganz ohne Takt") { auf { MusikSeite(context, m) } }
            zeile(R.drawable.ic_ton, "Guter Ton", "Handyton durch eine saubere Aufnahme ersetzen") { auf { TonSeite(context, m) } }
        }
        b.gruppe("Ordnen") { zeile(R.drawable.ic_ordner, "In einen Ordner", "Im Tresor") { Tresor.verschieben(a, listOf(roh)) }; zeile(R.drawable.ic_dia, "Diashow ab hier") { diashow() } }
        b.zeigen() }
    private fun bearbeiten() {
        if (tresor) { val t = ausTresor() ?: return; val a = context.act; if (t.gif) { Meldung.zeigen(a, "Bewegte Bilder lassen sich nicht bearbeiten."); return }; stopp(); neuesBild(); a.schichtAuf(if (t.art == VIDEO) VideoSchnitt(context, t) else Bearbeiter(context, t) { Meldung.zeigen(a, "Das neue Bild liegt im Tresor") }); return }
        val m = jetzt ?: return
        if (online) { if (m.gif) { Meldung.zeigen(context.act, "Bewegte Bilder lassen sich nicht bearbeiten."); return }   // erst holen, dann die Datei auf dem Handy bearbeiten
            val a = context.act; stopp(); neuesBild(); Online.holen(a, listOf(m)) { h -> if (!zu) a.schichtAuf(if (h.art == VIDEO) VideoSchnitt(a, h) else Bearbeiter(a, h) { neu -> Lager.laden { Lager.nachId[neu]?.let { x -> val v = Betrachter(a, { Lager.alle }, x); a.schichtAuf(v); v.auf(null) } } }) }; return }
        if (m.art == VIDEO) { stopp(); neuesBild(); context.act.schichtAuf(VideoSchnitt(context, m)) }
        else if (m.gif) Meldung.zeigen(context.act, "Bewegte Bilder lassen sich nicht bearbeiten.")
        else context.act.schichtAuf(Bearbeiter(context, m) { neu -> Lager.laden { zeige(neu) } })
    }
    /** Eine frisch bearbeitete Kopie gehört nicht in jede Liste (bei einer Person fehlt sie, solange sie nicht erkannt ist) – gezeigt wird sie trotzdem. */
    private var gast = 0L
    private fun mitGast(n: List<Medium>): List<Medium> { if (gast == 0L) return n; if (n.any { it.id == gast }) { gast = 0L; return n }; val g = Lager.nachId[gast]; if (g == null) { gast = 0L; return n }; return ArrayList(n).also { it.add(idx.coerceIn(0, it.size), g) } }
    private fun zeige(id: Long) { var l = holen(); if (l.none { it.id == id }) { gast = id; l = mitGast(l) }; if (l.isNotEmpty()) liste = l; val i = liste.indexOfFirst { it.id == id }; if (i >= 0) idx = i; flaeche.verwerfen(); neuesBild() }

    private fun mehr() {
        val m = jetzt ?: return; val a = context.act
        val b = Blatt(context)
        b.gruppe("Video") {
            if (m.art == VIDEO) zeile(R.drawable.ic_haken, "Beste Momente markieren", "Sie kommen beim Autoschnitt sicher in den Film") { stopp(); neuesBild(); a.schichtAuf(MomentSeite(context, listOf(m))) }
            if (m.art == VIDEO) zeile(R.drawable.ic_ton, "Musik dazu", "Ein Lied frei darunterlegen, ganz ohne Takt") { stopp(); neuesBild(); a.schichtAuf(MusikSeite(context, m)) }
            if (m.art == VIDEO) zeile(R.drawable.ic_ton, "Guter Ton", "Handyton durch eine saubere Aufnahme ersetzen") { stopp(); neuesBild(); a.schichtAuf(TonSeite(context, m)) }
        }
        b.gruppe("Bild") {
            zeile(R.drawable.ic_drehen, "Drehen ohne Verlust", "Liegt falsch herum? Ohne neu zu speichern richten") { Drehen.fragen(a, listOf(m)) { zeige(m.id) } }
            if (Lager.original.containsKey(m.id)) zeile(R.drawable.ic_zuruecksetzen, "Zurück zum Original", "Die Bearbeitung wird entfernt") { Aktionen.zumOriginal(a, m) }
            if (m.art == BILD) {
                if (Aktionen.formatDa(context)) zeile(R.drawable.ic_format, "In Format öffnen", "Für aufwendige Bearbeitung") { Aktionen.inFormat(a, m) }
                zeile(R.drawable.ic_bild, "Als Hintergrundbild oder Kontaktbild") { Aktionen.hintergrund(a, m) }
            }
            zeile(R.drawable.ic_dia, "Diashow ab hier") { diashow() }
        }
        b.gruppe("Ordnen und sichern") {
            zeile(R.drawable.ic_album, "Zum Album hinzufügen") { Aktionen.insAlbum(a, listOf(m)) }
            if (albumId != null) zeile(R.drawable.ic_zu, "Aus diesem Album nehmen") { Lager.ausAlbum(albumId, listOf(m.id)) }
            zeile(R.drawable.ic_ordner, "In anderen Ordner verschieben") { Aktionen.verschieben(a, listOf(m)) }
            zeile(R.drawable.ic_stift, "Umbenennen") { Aktionen.umbenennen(a, listOf(m)) }
            if (m.id > 0 && m.datei == null) zeile(R.drawable.ic_pc, "An den PC senden", if (Verbund.gekoppelt(context)) "In voller Qualität über dein WLAN" else "Dafür Handy und PC einmal verbinden") { stopp(); Verbund.senden(a, listOf(m)) }
            Frei.zeile(b, a, listOf(m))
            zeile(R.drawable.ic_schloss, "In den Tresor legen") { Tresor.hinein(a, listOf(m)) }
        }
        b.zeigen()
    }
    private fun details() { jetzt?.let { if (online) Online.details(context.act, it) else Einzelheiten.zeigen(context.act, it) } }

    // ---------- Schicht ----------
    override fun zurueck(): Boolean { if (dia) { diaEnde(); return true }; schliessen(); return true }
    fun schliessen() {
        if (zu) return
        zu = true; stopp(); dia = false; haupt.removeCallbacks(diaTakt)
        val ziel = jetzt?.let { m -> raster?.liste?.indexOfFirst { it.id == m.id }?.takeIf { it >= 0 } }?.let { raster?.platz(it, true) }
        for (v in listOf(oben, fuss, spielKnopf)) v.animate().alpha(0f).setDuration(120).start()
        val a = context.act
        a.schichtAb(this, false)
        flaeche.schliessenNach(ziel) { a.entfernen(this) }
    }
    override fun datenNeu() {
        val id = jetzt?.id ?: return
        val n = mitGast(holen())
        if (online && n.none { it.id == id }) { beschriften(); return }   // eben aufs Handy geholt: im Raster „Nur online“ fehlt es jetzt, hier bleibt es stehen
        if (n.isEmpty()) { schliessen(); return }
        val alt = idx
        liste = n; val i = n.indexOfFirst { it.id == id }
        idx = if (i >= 0) i else alt.coerceAtMost(n.size - 1)
        flaeche.aufraeumen()
        if (i < 0) { flaeche.zoomWeg(); neuesBild() } else beschriften()
        flaeche.invalidate()
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); stopp(); Wach.weg(this); lader.shutdownNow() }

    private val lader = Executors.newFixedThreadPool(2)

    private inner class Seite(val m: Medium) { @Volatile var d: Drawable? = null; @Volatile var stufe = 0; @Volatile var laedt = false; @Volatile var fehler = false; @Volatile var weg = false }

    /** Zeichnet das Bild samt Nachbarn und versteht die Gesten. */
    private inner class Flaeche(c: Context) : View(c) {
        private val seiten = HashMap<Long, Seite>()
        private val farbe = Paint(Paint.FILTER_BITMAP_FLAG); private val linie = Paint(Paint.ANTI_ALIAS_FLAG)
        private var versatz = 0f; private var zoom = 1f; private var px = 0f; private var py = 0f
        private var rahmenT = 0f
        private var zugY = 0f; private var zugX = 0f; private var zugAn = false
        private var bewegT = 1f; private var von: RectF? = null          // Öffnen/Schließen: 0 = Kachel, 1 = groß
        private var blende = -1f                                      // Diashow
        private var anim: ValueAnimator? = null
        private val luecke = dpf(20f)
        private val r = RectF(); private val src = Rect()

        fun verwerfen() { seiten.clear(); zoomWeg(); invalidate() }
        fun aufraeumen() { val g = HashSet<Long>(); for (i in idx - 1..idx + 1) liste.getOrNull(i)?.let { g += it.id }; seiten.values.forEach { if (it.m.id !in g) it.weg = true }; seiten.keys.retainAll(g) }
        fun zoomWeg() { zoom = 1f; px = 0f; py = 0f; versatz = 0f }

        // ---- Laden ----
        private fun seite(m: Medium): Seite { val s = seiten[m.id]; if (s != null && s.m == m) return s; return Seite(m).also { seiten[m.id] = it } }
        private fun lade(s: Seite, stufe: Int) {
            if (s.stufe >= stufe || s.laedt || s.fehler || zu) return
            s.laedt = true
            val gr = if (stufe == 1) maxOf(width, height).coerceIn(800, 3000) else 4096
            runCatching { lader.execute {
                val d = if (s.weg) null else runCatching { lies(s.m, gr) { s.weg || zu } }.getOrNull()
                post { s.laedt = false; if (d != null) { s.d = d; s.stufe = stufe; if (d is AnimatedImageDrawable) { d.callback = halter; d.start() } } else s.fehler = true; invalidate() }
            } }
        }
        private val halter = object : Drawable.Callback {
            override fun invalidateDrawable(w: Drawable) = invalidate()
            override fun scheduleDrawable(w: Drawable, r: Runnable, t: Long) { postDelayed(r, t - android.os.SystemClock.uptimeMillis()) }
            override fun unscheduleDrawable(w: Drawable, r: Runnable) { removeCallbacks(r) }
        }
        private fun lies(m: Medium, gr: Int, ab: () -> Boolean): Drawable? {
            if (m.online != null && m.art == BILD) { val f = Online.voll(m, ab) { postInvalidate() }
                return runCatching { aus(ImageDecoder.createSource(f), gr) }.getOrNull() ?: Online.vorschau(m, 1600)?.let { BitmapDrawable(resources, it) } }   // Formate, die Android nicht kennt (RAW): wenigstens die Vorschau von OneDrive
            if (m.art != BILD) return Vorschau.lesen(m, minOf(gr, 1600))?.let { BitmapDrawable(resources, it) }
            val q = if (m.datei != null) Tresor.bild(m.datei) else ImageDecoder.createSource(context.contentResolver, m.uri)
            return aus(q, gr)
        }
        private fun aus(q: ImageDecoder.Source, gr: Int): Drawable = ImageDecoder.decodeDrawable(q) { d, i, _ ->
            val f = gr.toFloat() / maxOf(i.size.width, i.size.height)
            if (f < 1f) d.setTargetSize(maxOf(1, (i.size.width * f).toInt()), maxOf(1, (i.size.height * f).toInt()))
        }

        // ---- Lage ----
        private fun verh(m: Medium): Float { val d = seiten[m.id]?.d; if (d != null && d.intrinsicHeight > 0) return d.intrinsicWidth.toFloat() / d.intrinsicHeight
            Vorschau.irgendeine(m)?.let { return it.bild.width.toFloat() / it.bild.height }
            return if (m.breite > 0 && m.hoehe > 0) m.breite.toFloat() / m.hoehe else 1f }
        private fun passend(v: Float, l: Float, t: Float, re: Float, u: Float, o: RectF) {
            val w = re - l; val h = u - t; val bw: Float; val bh: Float
            if (v > w / h) { bw = w; bh = w / v } else { bh = h; bw = h * v }
            val cx = (l + re) / 2; val cy = (t + u) / 2; o.set(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2)
        }
        private val a1 = RectF(); private val a2 = RectF()
        private fun lage(m: Medium, dx: Float, aktiv: Boolean, o: RectF) {
            val v = verh(m); passend(v, 0f, 0f, width.toFloat(), height.toFloat(), a1)
            if (rahmenT > 0f) {
                val s = dpf(48f); passend(v, s, Rand.oben + dpf(56f) + dpf(26f), width - s, height - fuss.height - dpf(44f), a2)
                a1.set(a1.left + (a2.left - a1.left) * rahmenT, a1.top + (a2.top - a1.top) * rahmenT, a1.right + (a2.right - a1.right) * rahmenT, a1.bottom + (a2.bottom - a1.bottom) * rahmenT)
            }
            o.set(a1)
            if (aktiv && zoom != 1f) { val cx = width / 2f; val cy = height / 2f; o.set(cx + (a1.left - cx) * zoom + px, cy + (a1.top - cy) * zoom + py, cx + (a1.right - cx) * zoom + px, cy + (a1.bottom - cy) * zoom + py) }
            o.offset(dx, 0f)
        }
        fun videoPlatz() { invalidate() }

        override fun onDraw(c: Canvas) {
            if (width == 0) return
            val hint = when { bewegT < 1f -> bewegT; zugAn || zugY > 0 -> 1f - (zugY / height * 1.6f).coerceIn(0f, .85f); else -> 1f }
            c.drawColor(((hint * 255).toInt() shl 24) or (if (rahmenT > 0) Stil.grund and 0xFFFFFF else 0))
            val m = jetzt ?: return
            if (blende >= 0f) {
                lage(m, 0f, false, r); male(c, m, r, 1f)
                liste.getOrNull(naechster())?.let { n -> lage(n, 0f, false, r); farbe.color = 0xFF000000.toInt(); farbe.alpha = (blende * 255).toInt(); c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), farbe); male(c, n, r, blende) }
                return
            }
            val v = von
            if (bewegT < 1f && v != null) {
                lage(m, 0f, true, r)
                val q = r.width() / r.height(); val zb: Float; val zh: Float
                if (q > v.width() / v.height()) { zh = v.height(); zb = zh * q } else { zb = v.width(); zh = zb / q }
                val t = bewegT; val cx = v.centerX(); val cy = v.centerY()
                val zug = 1f - (zugY / height * .5f).coerceIn(0f, .5f); val mx = r.centerX() + zugX; val my = r.centerY() + zugY; val gb = r.width() * zug; val gh = r.height() * zug
                val x = cx + (mx - cx) * t; val y = cy + (my - cy) * t; val b = zb + (gb - zb) * t; val h = zh + (gh - zh) * t
                c.save(); c.clipRect(v.left * (1 - t), v.top * (1 - t), v.right + (width - v.right) * t, v.bottom + (height - v.bottom) * t)
                r.set(x - b / 2, y - h / 2, x + b / 2, y + h / 2); male(c, m, r, 1f); c.restore()
                return
            }
            if (versatz != 0f) for (k in intArrayOf(-1, 1)) { val n = liste.getOrNull(idx + k) ?: continue; val dx = versatz + k * (width + luecke); if (dx > -width - luecke && dx < width + luecke) { lage(n, dx, false, r); male(c, n, r, 1f) } }
            lage(m, versatz, true, r)
            if (zugY > 0) { val s = 1f - (zugY / height * .5f).coerceIn(0f, .5f); val b = r.width() * s / 2; val h = r.height() * s / 2; r.set(r.centerX() + zugX - b, r.centerY() + zugY - h, r.centerX() + zugX + b, r.centerY() + zugY + h) }
            male(c, m, r, if (bewegT < 1f) bewegT else 1f)
            if (video.visibility == VISIBLE && video.width > 0) { video.pivotX = 0f; video.pivotY = 0f; video.translationX = r.left; video.translationY = r.top; video.scaleX = r.width() / video.width; video.scaleY = r.height() / video.height }
            // Nachbarn und höhere Auflösung vorbereiten
            lade(seite(m), 1); if (zoom > 1.5f && m.art == BILD && !m.gif) lade(seite(m), 2)
            if (seite(m).stufe > 0 && !(online && Wolke.gemessen(context))) for (k in intArrayOf(1, -1)) liste.getOrNull(idx + k)?.let { lade(seite(it), 1) }
        }
        private fun male(c: Canvas, m: Medium, z: RectF, alpha: Float) {
            if (rahmenT > 0.01f) {
                val p = dpf(24f) * rahmenT; linie.style = Paint.Style.FILL; linie.color = Stil.RAHMEN; linie.alpha = (rahmenT * 255).toInt(); c.drawRect(z.left - p, z.top - p, z.right + p, z.bottom + p, linie)
                linie.style = Paint.Style.STROKE; linie.strokeWidth = maxOf(1f, dpf(1f)); linie.color = Stil.GOLD; linie.alpha = (rahmenT * 255).toInt(); c.drawRect(z.left - p, z.top - p, z.right + p, z.bottom + p, linie)
            }
            val s = seiten[m.id]; val d = s?.d; val al = (alpha * 255).toInt()
            if (d != null) { d.setBounds(z.left.toInt(), z.top.toInt(), Math.ceil(z.right.toDouble()).toInt(), Math.ceil(z.bottom.toDouble()).toInt()); d.alpha = al; if (d is BitmapDrawable) d.setFilterBitmap(true); d.draw(c) }
            else {
                val e = Vorschau.irgendeine(m)
                if (e != null) { src.set(0, 0, e.bild.width, e.bild.height); farbe.color = -1; farbe.alpha = al; c.drawBitmap(e.bild, src, z, farbe) }
                if (m.online != null && s?.laedt == true) { val an = Online.fort[m.id] ?: 0f; val y = height - Rand.unten - dpf(3f); linie.style = Paint.Style.FILL; linie.color = Stil.GOLD_DUNKEL; linie.alpha = 120; c.drawRect(z.left, y, z.right, y + dpf(2f), linie); linie.color = Stil.GOLD; linie.alpha = 255; c.drawRect(z.left, y, z.left + z.width() * an, y + dpf(2f), linie) }
                if (s?.fehler == true) { linie.style = Paint.Style.FILL; linie.color = Stil.MATT; linie.textSize = dpf(16f); linie.textAlign = Paint.Align.CENTER; c.drawText(if (m.online != null) "Lässt sich gerade nicht aus OneDrive laden." else "Dieses Bild lässt sich nicht öffnen.", width / 2f + versatz, height / 2f, linie) }
            }
        }

        // ---- Bewegungen ----
        private fun lauf(ms: Long, neu: (Float) -> Unit, ende: () -> Unit = {}) {
            anim?.cancel()
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = ms; interpolator = sanft; var ab = false
                addUpdateListener { neu(it.animatedValue as Float); invalidate() }
                addListener(object : AnimatorListenerAdapter() { override fun onAnimationCancel(a: Animator) { ab = true }; override fun onAnimationEnd(a: Animator) { if (!ab) { anim = null; ende() } } }); start()
            }
        }
        fun oeffnen(v: RectF?) { von = v; bewegT = 0f; post { lauf(280, { bewegT = it }) { bewegT = 1f; invalidate() } } }
        fun schliessenNach(v: RectF?, ende: () -> Unit) { von = v; val rt = rahmenT; val z0 = zoom; lauf(if (v == null) 200 else 260, { bewegT = 1f - it; rahmenT = rt * (1 - it); zoom = z0 + (1 - z0) * it; if (v == null) alpha = 1f - it }, ende) }
        fun rahmenAuf(an: Boolean) { val a = rahmenT; val b = if (an) 1f else 0f; if (a == b) return; if (zoom != 1f) zoomWeg(); lauf(280, { rahmenT = a + (b - a) * it }) { rahmenT = b; invalidate() } }

        private fun blaettern(k: Int) {
            val a = versatz; val ziel = -k * (width + luecke)
            geplant = k
            lauf((240 * Math.abs(ziel - a) / width).toLong().coerceIn(120, 260), { versatz = a + (ziel - a) * it }) { uebernehmen(k) }
        }
        private var geplant = 0
        private fun uebernehmen(k: Int) { geplant = 0; idx = (idx + k).coerceIn(liste.indices); zoomWeg(); aufraeumen(); neuesBild(); invalidate() }
        private fun naechster() = if (idx + 1 < liste.size) idx + 1 else 0
        fun weiter() {
            liste.getOrNull(naechster())?.let { lade(seite(it), 1) }
            lauf(900, { blende = it }) { blende = -1f; idx = naechster(); zoomWeg(); aufraeumen(); neuesBild(); if (dia) haupt.postDelayed(diaTakt, 3500) }
        }

        private fun grenzen() {
            val m = jetzt ?: return; val pz = zoom; lage(m, 0f, false, r); val w = r.width() * pz; val h = r.height() * pz
            val mx = maxOf(0f, (w - width) / 2); val my = maxOf(0f, (h - height) / 2); px = px.coerceIn(-mx, mx); py = py.coerceIn(-my, my)
        }
        private fun zoomAuf(z: Float, fx: Float, fy: Float) {
            val z0 = zoom; val x0 = px; val y0 = py; val cx = width / 2f; val cy = height / 2f
            zoom = z; px = if (z == 1f) 0f else (fx - cx) - ((fx - cx) - x0) * z / z0; py = if (z == 1f) 0f else (fy - cy) - ((fy - cy) - y0) * z / z0; grenzen()
            val x1 = px; val y1 = py; zoom = z0; px = x0; py = y0
            lauf(240, { zoom = z0 + (z - z0) * it; px = x0 + (x1 - x0) * it; py = y0 + (y1 - y0) * it }) { zoom = z; px = x1; py = y1; invalidate() }
        }

        private val gesten = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
            private fun seite(e: MotionEvent) = e.x > width / 2f
            override fun onSingleTapUp(e: MotionEvent): Boolean { if (jetzt?.art == VIDEO && springtNoch(seite(e))) springen(seite(e)); return false }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { if (android.os.SystemClock.uptimeMillis() - sprungUm < 700) return true; if (!knoepfe && !dia && jetzt?.art == VIDEO && !videoLaeuft()) abspielen() else zeigeKnoepfe(!knoepfe); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (dia) return true
                if (jetzt?.art == VIDEO && zoom <= 1.05f && rahmenT <= 0) { springen(seite(e)); return true }
                if (rahmenT > 0) { zeigeKnoepfe(false); return true }
                val m = jetzt ?: return true
                if (zoom > 1.05f) zoomAuf(1f, e.x, e.y) else { lage(m, 0f, false, r); val f = maxOf(width / r.width(), height / r.height()); zoomAuf(if (f in 1.25f..4f) f else 2.5f, e.x, e.y) }
                return true
            }
        })
        private val skala = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean { if (dia) return false; anim?.cancel(); if (rahmenT > 0) { rahmenT = 0f }; if (knoepfe) zeigeKnoepfe(false); return true }
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val n = (zoom * d.scaleFactor).coerceIn(.6f, 12f); val f = n / zoom; val cx = width / 2f; val cy = height / 2f
                px = (d.focusX - cx) - ((d.focusX - cx) - px) * f; py = (d.focusY - cy) - ((d.focusY - cy) - py) * f; zoom = n; invalidate(); return true
            }
            override fun onScaleEnd(d: ScaleGestureDetector) { if (zoom < 1.05f) zoomAuf(1f, width / 2f, height / 2f) else { grenzen(); invalidate() } }
        }).apply { isQuickScaleEnabled = false }

        private var x0 = 0f; private var y0 = 0f; private var lx = 0f; private var ly = 0f; private var art = 0   // 1 = blättern, 2 = schließen, 3 = hoch, 4 = verschieben
        private var vt: VelocityTracker? = null; private val slop = ViewConfiguration.get(c).scaledTouchSlop; private var mehrere = false
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (zu || bewegT < 1f) return true
            gesten.onTouchEvent(e); skala.onTouchEvent(e)
            if (vt == null) vt = VelocityTracker.obtain(); vt!!.addMovement(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; lx = e.x; ly = e.y; art = 0; mehrere = false; if (geplant != 0) { val k = geplant; anim?.cancel(); anim = null; uebernehmen(k) } }
                MotionEvent.ACTION_POINTER_DOWN -> { mehrere = true; if (art == 1) versatz = 0f; if (art == 2) { zugY = 0f; zugX = 0f; zugAn = false }; art = 0 }
                MotionEvent.ACTION_POINTER_UP -> { val i = if (e.actionIndex == 0) 1 else 0; lx = e.getX(i); ly = e.getY(i) }
                MotionEvent.ACTION_MOVE -> {
                    if (e.pointerCount > 1 || dia) return true
                    val dx = e.x - x0; val dy = e.y - y0
                    if (art == 0 && !(mehrere && zoom <= 1.05f) && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                        lx = x0 + dx.coerceIn(-slop.toFloat(), slop.toFloat()); ly = y0 + dy.coerceIn(-slop.toFloat(), slop.toFloat())
                        art = if (zoom > 1.05f) 4 else if (Math.abs(dx) > Math.abs(dy)) 1 else if (dy > 0) 2 else 3
                        if (art == 2) { zugAn = true; if (knoepfe) zeigeKnoepfe(false) }
                    }
                    when (art) {
                        1 -> { versatz += e.x - lx; if ((idx == 0 && versatz > 0) || (idx == liste.size - 1 && versatz < 0)) versatz -= (e.x - lx) * .65f; invalidate() }
                        2 -> { zugY = maxOf(0f, dy); zugX = dx; invalidate() }
                        4 -> { px += e.x - lx; py += e.y - ly; val vor = px; grenzen(); val rest = vor - px
                            if (versatz != 0f || Math.abs(rest) > 0) { versatz += rest; if (Math.abs(versatz) < 1) versatz = 0f }; invalidate() }
                    }
                    lx = e.x; ly = e.y
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt!!.computeCurrentVelocity(1000); val vx = vt!!.xVelocity; val vy = vt!!.yVelocity; vt?.recycle(); vt = null
                    when (art) {
                        1, 4 -> if (versatz != 0f) {
                            val schw = width * (if (art == 4) .3f else .25f)
                            val k = if ((versatz < -schw || (versatz < 0 && vx < -dp(350))) && idx < liste.size - 1) 1 else if ((versatz > schw || (versatz > 0 && vx > dp(350))) && idx > 0) -1 else 0
                            if (k != 0) blaettern(k) else { val a = versatz; lauf(200, { versatz = a * (1 - it) }) { versatz = 0f; invalidate() } }
                        }
                        2 -> if (zugY > height * .14f || vy > dp(900)) schliessen() else { zugAn = false; val a = zugY; val b = zugX; lauf(200, { zugY = a * (1 - it); zugX = b * (1 - it) }) { zugY = 0f; zugX = 0f; invalidate() } }
                        3 -> if (y0 - e.y > dp(60) && !tresor) details()
                    }
                    art = 0
                }
            }
            return true
        }
    }
}

/** Datum, Ort, Kamera, Ordner, Alben, Personen und Dinge zu einem Bild */
object Einzelheiten {
    fun zeigen(a: MainActivity, m: Medium) {
        Lager.io.execute {
            val info = Analyse.info(m); val ex = runCatching { Exif.lesen(a, m) }.getOrNull()
            haupt.post { baue(a, m, info, ex) }
        }
    }
    private fun baue(a: MainActivity, m: Medium, i: Analyse.Info, ex: Exif.Daten?) {
        val b = Blatt(a).titel(Tag.voll(m.datum), m.name)
        val mp = m.breite.toLong() * m.hoehe / 100000 / 10.0
        b.dazu(a.zeile(R.drawable.ic_bild, if (m.breite > 0) "${m.breite} × ${m.hoehe}" else m.mime, listOf(if (m.art == BILD && mp >= .1) String.format(java.util.Locale.GERMAN, "%.1f Megapixel", mp) else "",
            bytes(m.groesse), if (m.art == VIDEO) dauer(m.dauer) else "").filter { it.isNotEmpty() }.joinToString(", ")))
        if (ex != null && ex.kamera.isNotEmpty()) b.dazu(a.zeile(R.drawable.ic_kamera, ex.kamera, ex.werte))
        val ort = i.ort
        if (i.lat != null && i.lon != null) b.zeile(R.drawable.ic_ort, ort.ifEmpty { "Aufnahmeort" }, "Auf der Karte zeigen") { a.schichtAuf(Karte(a, i.lat, i.lon)) }
        b.zeile(R.drawable.ic_ordner, m.pfad.split('/').let { t -> if (t.size > 1 && t[0] in setOf("DCIM", "Pictures", "Movies")) t.drop(1) else t }.joinToString(" / ") { Ordner.schoen(it) }.ifEmpty { "Hauptordner" }, "Ordner öffnen") { a.ordnerOeffnen(m.pfad) }
        val al = Lager.alben.filter { it.regel == null && (Lager.albumInhalt[it.id]?.contains(m.id) == true) }
        if (al.isNotEmpty()) b.zeile(R.drawable.ic_album, al.joinToString(", ") { it.name }, "In diesen Alben") { a.albumOeffnen(al[0]) }
        i.personen.forEach { p -> b.zeile(R.drawable.ic_person, p.name.ifEmpty { "Unbenannte Person" }, "Alle Bilder mit dieser Person") { a.personOeffnen(p) } }
        if (i.worte.isNotEmpty()) b.dazu(Wolkenzeile(a, i.worte) { w -> b.schliessen(); a.sucheOeffnen(w) }, lin().apply { setMargins(a.dp(20), a.dp(10), a.dp(20), a.dp(6)) })
        if (i.text.length > 3) b.zeile(R.drawable.ic_text, "Text im Bild kopieren", i.text.replace('\n', ' ').take(90)) {
            a.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Text", i.text)); Meldung.zeigen(a, "Text kopiert") }
        val w = Wolke.stand(m)
        if (w != null) b.dazu(a.zeile(R.drawable.ic_wolke, if (w) "In OneDrive gesichert" else "Noch nicht in OneDrive"))
        if (m.id > 0 && m.datei == null && !Frei.an(m)) b.dazu(a.zeile(R.drawable.ic_schloss, "Ohne Online-Freigabe", "Piks lädt es nicht nach OneDrive hoch"))
        b.zeigen()
    }
}

/** Schlagworte nebeneinander, mit Umbruch */
class Wolkenzeile(c: Context, worte: List<String>, gewaehlt: String? = null, tun: (String) -> Unit) : android.view.ViewGroup(c) {
    init { worte.forEach { w -> addView(c.text(w, 14.5f, if (w == gewaehlt) 0xFF0B0B0B.toInt() else Stil.TEXT).apply {
        gravity = Gravity.CENTER; minHeight = dp(40); setPadding(dp(14), 0, dp(14), 0); val an = w == gewaehlt
        background = welle(form = GradientDrawable().apply { if (an) setColor(Stil.GOLD) else setColor(Stil.GOLD_TON); setStroke(1, Stil.GOLD_DUNKEL) }); setOnClickListener { tun(w) } }) } }
    private fun gang(w: Int, setzen: Boolean): Int {
        var x = 0; var y = 0; var z = 0; val l = dp(8)
        for (i in 0 until childCount) { val k = getChildAt(i); if (x > 0 && x + k.measuredWidth > w) { x = 0; y += z + l; z = 0 }
            if (setzen) k.layout(x, y, x + k.measuredWidth, y + k.measuredHeight); x += k.measuredWidth + l; z = maxOf(z, k.measuredHeight) }
        return y + z
    }
    override fun onMeasure(ws: Int, hs: Int) { val w = MeasureSpec.getSize(ws); measureChildren(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)); setMeasuredDimension(w, gang(w, false)) }
    override fun onLayout(g: Boolean, l: Int, t: Int, r: Int, b: Int) { gang(r - l, true) }
}
