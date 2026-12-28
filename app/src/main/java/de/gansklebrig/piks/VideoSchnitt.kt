package de.gansklebrig.piks

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.io.File

/** Video kürzen, drehen, Licht und Farbe ändern, Einzelbild speichern. Das Original bleibt immer erhalten. */
class VideoSchnitt(c: Context, private val m: Medium) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val flaeche = TextureView(c); private val band = Band(c)
    private var sp: MediaPlayer? = null; private var bereit = false; private var schirm: Surface? = null; private var schau: VideoSchau? = null
    private val farbe = Farbe(); private val tafel = FarbTafel(c, farbe) { los -> schau?.faerben(farbe); if (los) merken() }; private val unten = c.spalte(); private val reiter = LinearLayout(c); private var teil = 0
    private var dreh = 0; private var von = 0f; private var bis = 1f; private var laeuft = false; private var tempo = 1f; private var ruhig = 0; private var musik: Musik? = null; private val begleiter = Begleiter(c.applicationContext); private var frischGestellt = false
    private val lauf = Bildlauf({ sp }, { bereit }, { s -> s.start(); if (tempo != 1f || stumm || musik != null) { stumm = true; tempoSetzen() } }) { sp?.release(); sp = null; bereit = false; if (schirm != null) start() }
    private class Stand(val f: Farbe, val dreh: Int, val von: Float, val bis: Float, val tempo: Float, val ruhig: Int, val musik: Musik?)
    private val verlauf = Verlauf({ "$dreh/$von/$bis/$tempo/$ruhig/${musik?.schluessel}/" + farbe.schluessel() }, { Stand(farbe.kopie(), dreh, von, bis, tempo, ruhig, musik) }, { !schreibt }) { s -> stellen(s) }
    private val info = c.text("", 15f, Stil.MATT); private val sichern = c.text("Speichern", 16f, Stil.GOLD, 600)
    private val spiel = c.symbolText(R.drawable.ic_play, "Abspielen") { wechseln() }

    init {
        setBackgroundColor(Stil.grund); isClickable = true
        val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0)
            addView(c.text("Abbrechen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } })
            addView(View(c), lin(0, 1, 1f)); addView(verlauf.knoepfe(c)); addView(c.symbol(R.drawable.ic_auto, "Zauberstab: automatisch verbessern", Stil.GOLD) { zaubern() }); addView(View(c), lin(0, 1, 1f)); addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { speichern() } }) })
        val k = FrameLayout(c); k.addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER)); s.addView(k, lin(VOLL, 0, 1f))
        k.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> passen() }
        k.setOnClickListener { wechseln() }
        // Vorher/Nachher: über das Bild wischen zeigt links vom Finger das Original
        var x0 = 0f; var vergleich = false
        k.setOnTouchListener { _, e -> when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; vergleich = false }
            MotionEvent.ACTION_MOVE -> if (teil in 1..3 && dreh == 0 && (vergleich || Math.abs(e.x - x0) > dp(12))) { vergleich = true; schau?.teilen(((e.x - flaeche.left) / maxOf(1, flaeche.width)).coerceIn(0f, 1f)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (vergleich) { schau?.teilen(-1f); vergleich = false; return@setOnTouchListener true } }
            vergleich }
        k.contentDescription = "Video, antippen spielt ab oder hält an"
        s.addView(unten); s.addView(View(c).apply { setBackgroundColor(Stil.LINIE) }, lin(VOLL, 1)); s.addView(reiter.apply { setPadding(dp(4), dp(4), dp(4), dp(4) + Rand.unten) })
        zeigeTeil(0)
        Thread { runCatching { Vorschau.lesen(m, 400)?.let { tafel.vorbereiten(it); haupt.post { tafel.filterNeu() } } } }.start()
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) {
                schau = VideoSchau(t, w, h, m.breite.coerceAtLeast(2), m.hoehe.coerceAtLeast(2), farbe, { f -> if (isAttachedToWindow) { schirm = f; start() } else f.release() }) { Meldung.zeigen(context.act, "Die Videovorschau ließ sich nicht starten.") } }
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) { schau?.groesse(w, h) }
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { sp?.release(); sp = null; bereit = false; schau?.ende(); schau = null; schirm?.release(); schirm = null; return true }
            override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
        }
        zeiten()
    }
    private fun merken() = verlauf.merken()
    private fun stellen(s: Stand) { farbe.nimm(s.f); dreh = s.dreh; von = s.von; bis = s.bis; tempo = s.tempo; ruhig = s.ruhig; musik = s.musik; if (laeuft) wechseln(); band.stelle = band.stelle.coerceIn(von, bis); band.invalidate(); schau?.faerben(farbe); passen(); zeiten(); zeigeTeil(teil) }
    private fun zeigeTeil(t: Int) {
        teil = t; val c = context; reiter.removeAllViews(); unten.removeAllViews()
        fun k(n: Int, res: Int, w: String) = reiter.addView(c.symbolText(res, w, if (teil == n) Stil.GOLD else Stil.TEXT) { zeigeTeil(n) }, lin(0, INHALT, 1f))
        k(0, R.drawable.ic_schere, "Kürzen"); k(4, R.drawable.ic_tempo, "Bewegung"); k(1, R.drawable.ic_licht, "Licht"); k(2, R.drawable.ic_farbe, "Farbe"); k(3, R.drawable.ic_filter, "Filter")
        when (t) {
            0 -> { for (v in listOf(info, band, spiel)) (v.parent as? android.view.ViewGroup)?.removeView(v)
                unten.addView(info.apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(6)) }); unten.addView(band, lin(VOLL, dp(76)).apply { setMargins(dp(18), 0, dp(18), 0) })
                unten.addView(LinearLayout(c).apply { setPadding(dp(8), dp(10), dp(8), dp(8)); addView(spiel, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_schere, "Cuts", Stil.GOLD) { cuts() }, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_drehen, "Drehen") { dreh = (dreh + 90) % 360; passen(); merken() }, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_ton, "Musik", if (musik != null) Stil.GOLD else Stil.TEXT) { musikDazu() }, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_bild, "Einzelbild") { einzelbild() }, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_spur, "Lichtspur") { lichtspur() }, lin(0, INHALT, 1f)) }) }
            1 -> tafel.licht(unten); 2 -> tafel.farbe(unten); 3 -> tafel.filter(unten)
            4 -> { (spiel.parent as? android.view.ViewGroup)?.removeView(spiel); unten.addView(c.chips(TEMPI.map { it.first }, TEMPI.indexOfFirst { it.second == tempo }) { tempo = TEMPI[it].second; if (laeuft) tempoSetzen(); merken(); zeigeTeil(4) }.apply { setPadding(0, dp(10), 0, 0) })
                unten.addView(c.text(when { tempo == 1f -> "Normales Tempo"; tempo < 1 -> "Zeitlupe, wird ${kurz(((bis - von) * m.dauer / tempo).toLong())} lang und stumm. Am flüssigsten mit Zeitlupen-Aufnahmen der Kamera."; else -> "Zeitraffer, wird ${kurz(((bis - von) * m.dauer / tempo).toLong())} lang und stumm" }, 14f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(20), dp(10), dp(20), dp(4)) })
                unten.addView(c.chips(listOf("Wackeln lassen", "Sanft beruhigen", "Stark beruhigen"), ruhig) { ruhig = it; merken(); zeigeTeil(4) })
                if (ruhig > 0) unten.addView(c.text(if (ruhig == 1) "Zittern verschwindet, Schwenks bleiben. Der Rand wird etwas beschnitten." else "Fast wie vom Stativ. Vom Rand geht rund ein Fünftel weg.", 14f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(20), dp(4), dp(20), dp(4)) })
                unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(6)); addView(spiel, lin(dp(110), INHALT)) }) }
        }
    }
    private fun zaubern() { val a = context.act
        Lager.io.execute { val rat = runCatching { val b0 = Vorschau.lesen(m, 200) ?: return@execute; val b = if (b0.config != Bitmap.Config.ARGB_8888) b0.copy(Bitmap.Config.ARGB_8888, false) else b0; val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); Zauber.rat(px, b.width, b.height) }.getOrNull() ?: return@execute
            haupt.post { if (!isAttachedToWindow) return@post; rat.auf(farbe); schau?.faerben(farbe); merken(); zeigeTeil(teil); Meldung.zeigen(a, "Licht und Farben verbessert. Unter „Licht“ und „Farbe“ kannst du nachstellen.", ms = 5000) } } }
    private fun kurz(ms: Long) = if (ms < 10_000) String.format(java.util.Locale.GERMAN, "%.1f Sekunden", ms / 1000f) else dauer(ms)
    private fun tempoSetzen() { val s = sp ?: return; runCatching { s.playbackParams = android.media.PlaybackParams().setSpeed(tempo).setAudioFallbackMode(android.media.PlaybackParams.AUDIO_FALLBACK_MODE_MUTE) }; val v = if (tempo == 1f) musik?.ton ?: 1f else 0f; s.setVolume(v, v) }
    /** Ein Lied frei darunterlegen: keine Takt-Automatik, die Stelle bestimmt der Nutzer. Gerechnet wird erst beim Speichern. */
    private fun musikDazu() { if (schreibt) return; if (laeuft) wechseln(); val a = context.act
        a.schichtAuf(MusikSeite(context, m, musik?.let { it.copy(ein = (it.ein * tempo).toLong(), lang = (it.lang * tempo).toLong()) }, (von * m.dauer).toLong(), (bis * m.dauer).toLong()) { u -> musik = u?.let { it.copy(ein = (it.ein / tempo).toLong(), lang = (it.lang / tempo).toLong()) }; begleiter.weg(); merken(); zeigeTeil(teil) }) }
    private fun musikMit() { val u = musik ?: return; val s = sp ?: return; begleiter.mit(u, ((s.currentPosition - von * m.dauer) / tempo).toLong(), ((bis - von) * m.dauer / tempo).toLong(), frischGestellt); frischGestellt = false }
    /** Das Video in Schnipsel zerlegen; weiter geht es im Film mit Musik und Takt */
    private fun cuts() { if (schreibt) return; if (laeuft) wechseln(); val a = context.act; val geaendert = !farbe.leer || tempo != 1f || ruhig > 0 || dreh != 0 || musik != null
        a.schichtAuf(CutSeite(context, m, (von * m.dauer).toLong(), (bis * m.dauer).toLong()) { l -> if (!geaendert) a.schichtAb(this, false); a.schichtAuf(FilmSeite(a, emptyList(), stuecke = l.map { t -> Clip(m).also { it.von = t.von; it.bis = t.bis } })); if (geaendert) Meldung.zeigen(a, "Licht, Farbe, Drehung und Musik kommen nicht mit in den Film. Speichere das Video dafür erst und schneide dann.", ms = 8000) }) }
    private fun lichtspur() {
        if (schreibt) return; if (laeuft) wechseln(); val v = (von * m.dauer * 1000).toLong(); val b = (bis * m.dauer * 1000).toLong()
        val los = { b2: Long -> context.act.schichtAuf(SpurSeite(context, m, v, b2, dreh, farbe.kopie())) }
        if (b - v > 20_000_000) Blatt(context).titel("Wie lang soll die Spur sein?", "Bei langen Ausschnitten legt sich oft zu viel übereinander. Die goldenen Griffe unter „Kürzen“ legen fest, wo sie beginnt.").zeile(R.drawable.ic_spur, "3 Sekunden ab dem linken Griff") { los(v + 3_000_000) }.zeile(R.drawable.ic_spur, "10 Sekunden ab dem linken Griff") { los(v + 10_000_000) }.zeile(R.drawable.ic_spur, "Ganzer Ausschnitt", dauer((b - v) / 1000)) { los(b) }.zeigen() else los(b)
    }
    private fun start() {
        sp = MediaPlayer().apply { setSurface(schirm); setOnPreparedListener { bereit = true; if (!lauf.bereit()) it.seekTo((von * m.dauer).toLong(), MediaPlayer.SEEK_CLOSEST) }; setOnSeekCompleteListener { if (laeuft) lauf.angekommen() }; setOnCompletionListener { lauf.durch() }
            setVolume(1f, 1f); setOnErrorListener { _, w, x -> bereit = false; if (!lauf.fehler(w, x)) { laufen(false); Meldung.zeigen(context.act, "Dieses Video lässt sich nicht öffnen.") }; true }; runCatching { setDataSource(context, m.uri); prepareAsync() } }
    }
    private fun passen() {
        val k = flaeche.parent as? View ?: return; if (k.width == 0 || m.breite == 0 || m.hoehe == 0) return
        val v = m.breite.toFloat() / m.hoehe; val q = dreh % 180 != 0; val w = if (q) k.height else k.width; val h = if (q) k.width else k.height
        val b = minOf(w.toFloat(), h * v); val lp = flaeche.layoutParams as LayoutParams; if (lp.width != b.toInt()) { lp.width = b.toInt(); lp.height = (b / v).toInt(); flaeche.post { flaeche.requestLayout() } }
        flaeche.rotation = dreh.toFloat()
    }
    private fun zeiten() { info.text = "${dauer((von * m.dauer).toLong())} bis ${dauer((bis * m.dauer).toLong())}, Länge ${dauer(((bis - von) * m.dauer).toLong())}" }
    private val takt = object : Runnable { override fun run() { if (!laeuft) return; val s = sp; if (s == null || !bereit || !lauf.laeuft()) { begleiter.still(); haupt.postDelayed(this, 40); return }; val p = s.currentPosition.toFloat() / maxOf(1, m.dauer); val zuEnde = p >= bis - .001f || lauf.ende; if (!zuEnde) { band.stelle = p; band.invalidate(); musikMit() }; if (zuEnde) { s.pause(); s.seekTo((von * m.dauer).toLong(), MediaPlayer.SEEK_CLOSEST); band.stelle = von; band.invalidate(); laufen(false) } else haupt.postDelayed(this, 40) } }
    private fun laufen(an: Boolean) { laeuft = an; Wach.halten(this, "spielt", an); if (!an) { lauf.halt(); begleiter.still() }; (spiel.getChildAt(0) as android.widget.ImageView).setImageResource(if (an) R.drawable.ic_pause else R.drawable.ic_play); (spiel.getChildAt(1) as android.widget.TextView).text = if (an) "Pause" else "Abspielen" }
    private fun wechseln() { if (laeuft) { runCatching { sp?.pause() }; laufen(false) } else { laufen(true); frischGestellt = true; lauf.los(((if (band.stelle < von || band.stelle >= bis - .01f) von else band.stelle) * m.dauer).toLong()); haupt.removeCallbacks(takt); haupt.postDelayed(takt, 80) } }
    override fun pausieren() { if (laeuft) wechseln() }
    private var ab = false; private var stumm = false
    override fun zurueck(): Boolean {
        if (schreibt) { Blatt(context).titel("Speichern abbrechen?", "Das Original ist unverändert.").knoepfe("Abbrechen", "Weiter speichern") { ab = true }.zeigen(); return true }
        if (!verlauf.leer || !farbe.leer || tempo != 1f || ruhig > 0 || musik != null) Blatt(context).titel("Änderungen verwerfen?").knoepfe("Verwerfen", "Weiter bearbeiten") { zu() }.zeigen() else zu(); return true
    }
    private fun zu() = context.act.schichtAb(this, true)
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); if (!schreibt) Wach.weg(this) else Wach.halten(this, "spielt", false); haupt.removeCallbacks(takt); sp?.release(); sp = null; begleiter.weg(); bereit = false; schau?.ende(); schau = null }

    private fun einzelbild() {
        val us = (band.stelle * m.dauer * 1000).toLong(); val a = context.act; val f0 = farbe.kopie()
        Lager.io.execute {
            val e = runCatching { val ziel = Tresor.ablage(listOf(m)); try {
                val r = MediaMetadataRetriever(); val b0 = try { r.setDataSource(a, m.uri); r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST) } finally { r.release() } ?: throw IllegalStateException()
                val soft = if (b0.config == Bitmap.Config.HARDWARE) b0.copy(Bitmap.Config.ARGB_8888, false) else b0; val b = if (f0.leer) soft else { val rz = Rezept(); rz.farbe.nimm(f0); val q = Faerber.anwenden(soft, f0, false); Bitmap.createBitmap(q.width, q.height, Bitmap.Config.ARGB_8888).also { rz.malen(Canvas(it), q) } }
                val f = File(a.cacheDir, "einzelbild.tmp"); val g = if (dreh == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(dreh.toFloat()) }, true)
                f.outputStream().use { g.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                val x = android.media.ExifInterface(f.path); x.setAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL, java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US).format(m.datum)); x.saveAttributes()
                ablegen(a, f, m.name.substringBeforeLast('.') + "_Bild.jpg", "image/jpeg", false, ziel) } finally { ziel?.close() }
            }
            haupt.post { if (e.getOrNull() == 0L) Meldung.zeigen(a, "Das Einzelbild liegt jetzt im Tresor") else if (e.isSuccess) { Lager.laden(); Fertig.zeigen(a, "Einzelbild gespeichert", listOf(e.getOrThrow())) } else Meldung.zeigen(a, "Das Einzelbild ließ sich nicht speichern.") }
        }
    }
    /** 0 = liegt im Tresor, weil die Aufnahme von dort ist */
    private fun ablegen(a: Context, f: File, name: String, mime: String, video: Boolean, ziel: Tresor.Ablage? = null): Long {
        if (ziel != null) try { if (video) ziel.video(f, name.removeSuffix(".mp4"), m.datum) else ziel.foto(f, name, m.datum); return 0 } finally { f.delete() }
        val cr = a.contentResolver; val top = m.pfad.substringBefore('/'); val pf = if (top == "DCIM" || (video && top == "Movies")) m.pfad else if (video) "Movies/Piks" else "Pictures/Piks"
        val u = cr.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, pf); put(MediaStore.MediaColumns.DATE_TAKEN, m.datum); put(MediaStore.MediaColumns.IS_PENDING, 1) })!!
        try { cr.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); val id = android.content.ContentUris.parseId(u); Lager.datumMerken(id, m.datum); return id } catch (e: Exception) { cr.delete(u, null, null); throw e } finally { f.delete() }
    }
    private var schreibt = false
    private fun speichern() {
        if (schreibt) return
        if (von <= 0f && bis >= 1f && dreh == 0 && farbe.leer && tempo == 1f && ruhig == 0 && musik == null) { Meldung.zeigen(context.act, "Noch nichts geändert. Schieb die goldenen Griffe ändere Farben oder leg Musik darunter."); return }
        val ziel = try { Tresor.ablage(listOf(m)) } catch (e: Arbeit.Grund) { Meldung.zeigen(context.act, e.message!!); return }
        schreibt = true; ab = false; if (laeuft) wechseln(); val a = context.act; sichern.text = "0 %"; val f0 = farbe.kopie(); val t0 = tempo; val ru = ruhig; val rechnen = !f0.leer || t0 != 1f || ru > 0; val v = (von * m.dauer * 1000).toLong(); val b = if (bis >= 1f) Long.MAX_VALUE else (bis * m.dauer * 1000).toLong(); val d = dreh; val kurz = von > 0f || bis < 1f
        Wach.halten(this@VideoSchnitt, "rechnet", true)
        if (rechnen) Meldung.zeigen(a, "Das Video wird neu berechnet. Lass Piks solange offen.", ms = 6000)
        val mu = musik
        Thread {
            val lf = Rechnet.an("Video wird gerechnet"); var f = File(a.cacheDir, "schnitt.mp4"); val teilP = if (mu != null) .7f else 1f; val ganz = { p: Float -> lf.stand(p); haupt.post { if (schreibt) sichern.text = "${(p * 100).toInt()} %" }; Unit }; val melde = { p: Float -> ganz(p * teilP) }
            val e = runCatching { var frueher = 0L; if (!rechnen && mu != null && d == 0) Musik.schreiben(a, m, f, v, b, mu, { ab }) { ganz(it) } else { if (!rechnen) frueher = maxOf(0, v - Exif.umpacken(a, m, f, v, b, d, fortschritt = melde)) / 1000 else {   // ohne Neuberechnung beginnt das Video am Schlüsselbild davor
                var k: Ruhe.Korrektur? = null; if (ru > 0) { k = Beruhigen.messen(a, m, v, b, { ab }) { melde(it * .4f) }.korrektur(if (ru == 1) 0f else 1f); android.util.Log.i("piks", "Ruck ${k?.vorher} -> ${k?.nachher}") }
                VideoFarbe.schreiben(a, m, f, v, b, d, f0, t0, k, { ab }) { melde(if (ru > 0) .4f + it * .6f else it) } }
                if (mu != null) { lf.text = "Musik wird unterlegt"; val mu = mu.copy(ein = mu.ein + frueher); val g = File(a.cacheDir, "schnitt_musik.mp4"); val z = Musik.ausDatei(f); try { Musik.schreiben(a, z, g, 0, Long.MAX_VALUE, mu, { ab }) { ganz(.7f + it * .3f) } } catch (x: Throwable) { g.delete(); throw x }; f.delete(); f = g } }
                 ablegen(a, f, m.name.substringBeforeLast('.') + (if (t0 < 1) "_Zeitlupe" else if (t0 > 1) "_Zeitraffer" else if (ru > 0) "_ruhig" else if (mu != null) "_Musik" else if (f0.leer && kurz) "_gekürzt" else "_bearbeitet") + ".mp4", "video/mp4", true, ziel) }
            lf.ende(); f.delete(); ziel?.close(); e.exceptionOrNull()?.let { android.util.Log.w("piks", "Video speichern", it) }
            haupt.post { schreibt = false; sichern.text = "Speichern"; Wach.halten(this@VideoSchnitt, "rechnet", false); if (e.getOrNull() == 0L) { zu(); Meldung.zeigen(a, "Das neue Video liegt im Tresor") } else if (e.isSuccess) { zu(); Lager.laden(); Fertig.zeigen(a, "Als neues Video gespeichert", listOf(e.getOrThrow())) } else Meldung.zeigen(a, if (ab) "Abgebrochen, das Original ist unverändert" else "Dieses Video lässt sich hier nicht bearbeiten.") }
        }.start()
    }

    private companion object { val TEMPI = listOf("¼×" to .25f, "½×" to .5f, "1×" to 1f, "2×" to 2f, "4×" to 4f, "8×" to 8f) }
    private inner class Band(c: Context) : View(c) {
        var stelle = 0f; private val bilder = arrayOfNulls<Bitmap>(9); private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val z = RectF(); private var griff = 0; private var letzterSprung = 0L
        init { contentDescription = "Video-Ausschnitt"
            Lager.io.execute { val r = MediaMetadataRetriever(); try { r.setDataSource(c, m.uri); for (i in bilder.indices) { bilder[i] = r.getScaledFrameAtTime(m.dauer * 1000 * i / bilder.size, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160); postInvalidate() } } catch (_: Exception) {} finally { r.release() } } }
        private val g get() = dpf(16f)
        override fun onLayout(a: Boolean, l: Int, t: Int, r: Int, b: Int) { systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t)) }
        private fun x(t: Float) = g + t * (width - 2 * g)
        override fun onDraw(cv: Canvas) {
            val o = dpf(6f); val u = height - dpf(6f); val b = (width - 2 * g) / bilder.size
            for ((i, k) in bilder.withIndex()) { z.set(g + i * b, o, g + (i + 1) * b, u); p.color = Stil.RAHMEN; cv.drawRect(z, p); if (k != null) { val q = z.width() / z.height(); val w = minOf(k.width.toFloat(), k.height * q); val h = w / q; cv.drawBitmap(k, Rect(((k.width - w) / 2).toInt(), ((k.height - h) / 2).toInt(), ((k.width + w) / 2).toInt(), ((k.height + h) / 2).toInt()), z, p) } }
            p.color = 0xB3000000.toInt(); cv.drawRect(g, o, x(von), u, p); cv.drawRect(x(bis), o, width - g, u, p)
            p.color = Stil.GOLD; cv.drawRect(x(von) - g, o - dpf(2f), x(von), u + dpf(2f), p); cv.drawRect(x(bis), o - dpf(2f), x(bis) + g, u + dpf(2f), p); cv.drawRect(x(von), o - dpf(2f), x(bis), o, p); cv.drawRect(x(von), u, x(bis), u + dpf(2f), p)
            p.color = 0xFF0B0B0B.toInt(); for (q in floatArrayOf(x(von) - g / 2, x(bis) + g / 2)) cv.drawRect(q - dpf(1f), height / 2f - dpf(9f), q + dpf(1f), height / 2f + dpf(9f), p)
            p.color = -1; val s = x(stelle.coerceIn(von, bis)); cv.drawRect(s - dpf(1f), o - dpf(5f), s + dpf(1f), u + dpf(5f), p)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val t = ((e.x - g) / (width - 2 * g)).coerceIn(0f, 1f); val min = (500f / maxOf(1, m.dauer)).coerceAtMost(.5f)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { if (laeuft) wechseln(); val a = Math.abs(e.x - (x(von) - g / 2)); val b = Math.abs(e.x - (x(bis) + g / 2)); griff = if (minOf(a, b) < dpf(30f)) (if (a < b) 1 else 2) else 3 }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { springe(true); griff = 0; merken(); return true }
            }
            when (griff) { 1 -> { von = minOf(t, bis - min).coerceAtLeast(0f); stelle = von }; 2 -> { bis = maxOf(t, von + min).coerceAtMost(1f); stelle = bis }; 3 -> stelle = t.coerceIn(von, bis) }
            springe(false); zeiten(); invalidate(); return true
        }
        private fun springe(sicher: Boolean) { val n = android.os.SystemClock.uptimeMillis(); if (bereit && (sicher || n - letzterSprung > 70)) { letzterSprung = n; sp?.seekTo((stelle * m.dauer).toLong(), MediaPlayer.SEEK_CLOSEST) } }
    }
}
