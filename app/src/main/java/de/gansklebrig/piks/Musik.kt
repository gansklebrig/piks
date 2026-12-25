package de.gansklebrig.piks

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Musik von Hand: ein Lied unter ein Video, ohne Takt und ohne Automatik. [ab] = Stelle im Lied, an der es losgeht, [ein] = so spät setzt es im Video ein (ms).
 */
data class Musik(val m: Medium, val ab: Long = 0, val ein: Long = 0, val laut: Float = .8f, val ton: Float = 1f, val aus: Boolean = true) {
    val schluessel get() = "${m.id}/$ab/$ein/$laut/$ton/$aus"
    companion object {
        /** Schreibt [v] von/bis (µs) mit der Musik nach [ziel]. Das Bild wird nur kopiert, nicht neu gerechnet. */
        fun schreiben(c: Context, v: Medium, ziel: File, vonUs: Long, bisUs: Long, u: Musik, abbruch: () -> Boolean, fort: (Float) -> Unit) {
            val r = FilmTon.RATE; val anfang = Exif.schnittstelle(c, v, vonUs); val n = (minOf(bisUs, v.dauer * 1000) - anfang) * r / 1_000_000; if (n <= 0) throw IllegalStateException("leer")
            if (c.cacheDir.usableSpace < n * 8 + v.groesse + (200L shl 20)) throw Arbeit.Grund("Dafür ist auf dem Handy zu wenig Platz frei.")
            val o = File.createTempFile("orig", ".pcm", c.cacheDir); val l = File.createTempFile("lied", ".pcm", c.cacheDir)
            try {
                if (u.ton > 0f) BufferedOutputStream(FileOutputStream(o), 1 shl 16).use { FilmTon.lesen(c, v.uri, anfang, n, it, genau = true, abbruch = abbruch) }; fort(.2f)
                val still = ((u.ein * 1000 + maxOf(0, vonUs - anfang)) * r / 1_000_000).coerceIn(0, n)
                BufferedOutputStream(FileOutputStream(l), 1 shl 16).use { FilmTon.stille(still, it); if (still < n) FilmTon.lesen(c, u.m.uri, u.ab * 1000, n - still, it, true, abbruch = abbruch) }; fort(.45f)
                val spur = FilmTon.mischen(if (u.ton > 0f) o else null, l, n, u.ton, u.laut, u.aus, u.ein > 0, abbruch); fort(.65f)
                Exif.umpacken(c, v, ziel, vonUs, bisUs, null, spur) { fort(.65f + it * .35f) }
            } finally { o.delete(); l.delete() }
        }
        /** Eine Datei im Zwischenspeicher als Video */
        fun ausDatei(f: File): Medium { val r = MediaMetadataRetriever(); val d = try { r.setDataSource(f.path); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0 } finally { r.release() }; return Medium(-88_000, VIDEO, Uri.fromFile(f), f.name, "", 0, 0, 0, f.length(), d, "video/mp4", f.lastModified(), f) }
    }
}
fun zehntel(ms: Long) = "${ms / 60000}:${String.format(java.util.Locale.GERMAN, "%04.1f", ms % 60000 / 1000f)}"

/**
 * Musik aussuchen und legen. Ohne [fertig] speichert die Seite selbst ein neues Video; mit [fertig] gibt sie die Einstellungen an den Videoschnitt zurück
 * (null = keine Musik mehr). [von]/[bis] in ms: der Ausschnitt, um den es geht.
 */
class MusikSeite(c: Context, private val m: Medium, private var musik: Musik? = null, private val von: Long = 0, private val bis: Long = m.dauer, private val fertig: ((Musik?) -> Unit)? = null) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val lang = maxOf(1L, bis - von); private val flaeche = TextureView(c); private val standbild = ImageView(c); private val unten = c.spalte(); private val sichern = c.text(if (fertig == null) "Speichern" else "Übernehmen", 16f, Stil.GOLD, 600); private val spielKnopf = ImageView(c)
    private var schirm: Surface? = null; private var sp: MediaPlayer? = null; private var bereit = false; private var mp: MediaPlayer? = null; private var mpFuer = 0L; private var laeuft = false; private var weg = false; private val start0 = musik; private var kopf: TextView? = null; private var bahn: Bahn? = null
    private val verlauf = Verlauf({ musik?.schluessel ?: "" }, { musik }) { s -> musik = s; anhalten(); neu() }

    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0)
            addView(c.text("Schließen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } }); addView(View(c), lin(0, 1, 1f)); addView(verlauf.knoepfe(c)); addView(View(c), lin(0, 1, 1f))
            addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { sichern() } }) })
        val k = FrameLayout(c); k.addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER)); k.addView(standbild.apply { scaleType = ImageView.ScaleType.FIT_CENTER }, rahmen())
        k.addView(spielKnopf.apply { setImageResource(R.drawable.ic_play); imageTintList = android.content.res.ColorStateList.valueOf(Stil.TEXT); scaleType = ImageView.ScaleType.CENTER; background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x99000000.toInt()) } }, rahmen(dp(56), dp(56), Gravity.CENTER))
        k.contentDescription = "Video mit Musik, antippen spielt ab oder hält an"; k.setOnClickListener { if (laeuft) anhalten() else spielen() }; s.addView(k, lin(VOLL, 0, 1f))
        s.addView(Deckel(c, (resources.displayMetrics.heightPixels * .52f).toInt()).apply { addView(unten) }); unten.setPadding(0, dp(6), 0, dp(6) + Rand.unten)
        k.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (k.width > 0 && m.breite > 0 && m.hoehe > 0) { val v = m.breite.toFloat() / m.hoehe; val b = minOf(k.width.toFloat(), k.height * v); val lp = flaeche.layoutParams as LayoutParams; if (lp.width != b.toInt()) { lp.width = b.toInt(); lp.height = (b / v).toInt(); flaeche.post { flaeche.requestLayout() } } } }
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener { override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t); oeffnen() }; override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { anhalten(); sp?.release(); sp = null; bereit = false; schirm?.release(); schirm = null; return true }; override fun onSurfaceTextureUpdated(t: SurfaceTexture) {} }
        Lager.io.execute { val b = runCatching { Vorschau.lesen(m, 1000) }.getOrNull(); haupt.post { if (b != null) standbild.setImageBitmap(b) } }
        neu(); verlauf.anfang(); if (musik == null) post { waehlen() }
    }
    private fun oeffnen() { sp = MediaPlayer().apply { setSurface(schirm); setOnPreparedListener { bereit = true; it.seekTo(von, MediaPlayer.SEEK_CLOSEST) }; setOnSeekCompleteListener { standbild.visibility = GONE }; setOnErrorListener { _, _, _ -> bereit = false; true }; runCatching { setDataSource(context, m.uri); prepareAsync() } } }
    private fun aendern(u: Musik, los: Boolean) { musik = u; if (los) { verlauf.merken(); if (laeuft) anlegen(true) }; bahn?.invalidate() }

    // ---------- Bedienung ----------
    private fun neu() {
        val c = context; unten.removeAllViews(); kopf = null; bahn = null; val u = musik; sichern.alpha = if (u != null || start0 != null) 1f else .4f
        if (u == null) { unten.addView(c.text("Leg ein Lied unter das Video und bestimm selbst, wo es losgeht und wie laut es ist. Am Schnitt ändert sich nichts, und das Original bleibt.", 15f, Stil.MATT).apply { setPadding(dp(20), dp(10), dp(20), dp(6)); setLineSpacing(0f, 1.15f) }); unten.addView(c.zeile(R.drawable.ic_ton, "Musik wählen", "Aus der Musik auf dem Handy") { waehlen() }); return }
        unten.addView(c.zeile(R.drawable.ic_ton, u.m.name.substringBeforeLast('.'), "Antippen wählt ein anderes Lied", dauer(u.m.dauer)) { waehlen() })
        bahn = Bahn(c).also { unten.addView(it, lin(VOLL, dp(40)).apply { setMargins(dp(20), dp(2), dp(20), dp(4)) }) }
        val rest = maxOf(1L, u.m.dauer - 1000)
        stelle("Lied ab", "Das Lied beginnt bei", rest, { musik!!.ab }) { v, los -> aendern(musik!!.copy(ab = v), los); if (los && !laeuft) spielen(musik!!.ein) }
        if (lang > 3000) stelle("Einsatz", "Setzt im Video ein bei", lang - 1000, { musik!!.ein }) { v, los -> aendern(musik!!.copy(ein = v), los); if (los && !laeuft) spielen(maxOf(0, v - 1500)) }
        unten.addView(c.schieber("Lautstärke der Musik", u.laut, "Lautstärke der Musik") { v, los, _ -> musik = musik!!.copy(laut = v); lautstaerke(); if (los) verlauf.merken() })
        unten.addView(c.schieber("Originalton des Videos", u.ton, "Originalton des Videos") { v, los, _ -> musik = musik!!.copy(ton = v); lautstaerke(); if (los) verlauf.merken() })
        unten.addView(c.schalter("Musik am Ende ausblenden", "", u.aus) { musik = musik!!.copy(aus = it); verlauf.merken() })
        unten.addView(c.zeile(R.drawable.ic_zu, "Ohne Musik") { anhalten(); musik = null; verlauf.merken(); neu() })
    }
    /** Schieber zum groben Suchen, darunter vier Tasten für den letzten Schliff */
    private fun stelle(kurz: String, satz: String, max: Long, wert: () -> Long, setzen: (Long, Boolean) -> Unit) { val c = context; lateinit var t: TextView
        val s = c.schieber("$satz ${zehntel(wert())}", wert().toFloat() / max, satz) { v, los, x -> val n = (v * max).toLong() / 100 * 100; x.text = "$satz ${zehntel(n)}"; setzen(n, los) }; t = s.getChildAt(0) as TextView; val balken = s.getChildAt(1) as android.widget.SeekBar; unten.addView(s)
        unten.addView(LinearLayout(c).apply { setPadding(dp(10), 0, dp(10), 0); for ((w, d) in listOf("−1 s" to -1000L, "−0,1 s" to -100L, "+0,1 s" to 100L, "+1 s" to 1000L)) addView(c.text(w, 14f, Stil.GOLD, 500).apply { gravity = Gravity.CENTER; minHeight = dp(44); background = welle(); contentDescription = "$kurz $w"
            setOnClickListener { val n = (wert() + d).coerceIn(0, max); t.text = "$satz ${zehntel(n)}"; balken.progress = (n * 1000 / max).toInt(); setzen(n, true) } }, lin(0, INHALT, 1f)) }) }
    private fun waehlen() { anhalten(); val a = context.act; a.mitAudio { a.schichtAuf(MusikWahl(context) { l -> val u = musik; musik = if (u == null) Musik(l) else u.copy(m = l, ab = 0); mp?.release(); mp = null; mpFuer = 0; verlauf.merken(); neu(); haupt.postDelayed({ if (!weg && !laeuft) spielen() }, 400) }) } }

    // ---------- Vorschau ----------
    private fun lautstaerke() { val u = musik ?: return; runCatching { mp?.setVolume(u.laut, u.laut) }; runCatching { sp?.setVolume(u.ton, u.ton) } }
    private fun spielen(ab: Long = -1) { val s = sp ?: return; if (!bereit) return; val jetzt = s.currentPosition.toLong(); val z = if (ab >= 0) von + ab else if (jetzt >= bis - 150 || jetzt < von) von else jetzt
        laeuft = true; spielKnopf.visibility = GONE; s.seekTo(z, MediaPlayer.SEEK_CLOSEST); s.start(); lautstaerke(); haupt.removeCallbacks(takt); haupt.postDelayed(takt, 60); context.act.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    private fun anhalten() { laeuft = false; haupt.removeCallbacks(takt); runCatching { if (bereit) sp?.pause() }; runCatching { mp?.pause() }; spielKnopf.visibility = VISIBLE; context.act.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    /** Hält die Musik dort, wo sie zum Bild gehört */
    private fun anlegen(hart: Boolean) { val u = musik ?: return; val s = sp ?: return; val im = s.currentPosition - von; val ziel = u.ab + im - u.ein
        if (im < u.ein || ziel >= u.m.dauer - 200) { runCatching { if (mp?.isPlaying == true) mp?.pause() }; return }
        if (mp == null || mpFuer != u.m.id) { mp?.release(); mp = runCatching { MediaPlayer().apply { setDataSource(context, u.m.uri); prepare() } }.getOrNull(); mpFuer = u.m.id; lautstaerke() }
        val p = mp ?: return; if (!p.isPlaying) { p.seekTo(ziel, MediaPlayer.SEEK_CLOSEST); p.start() } else if (hart || Math.abs(p.currentPosition - ziel) > 350) p.seekTo(ziel, MediaPlayer.SEEK_CLOSEST) }
    private val takt = object : Runnable { override fun run() { val s = sp ?: return; if (!laeuft) return; val z = s.currentPosition; if (z >= bis - 60 || (!s.isPlaying && z > von + 300)) { anhalten(); s.seekTo(von, MediaPlayer.SEEK_CLOSEST); bahn?.invalidate(); return }; anlegen(false); bahn?.invalidate(); haupt.postDelayed(this, 60) } }

    /** Oben das Video, darunter die Musik: zeigt, wo sie einsetzt und ob sie reicht. Antippen springt dorthin. */
    private inner class Bahn(c: Context) : View(c) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        init { contentDescription = "Verlauf: oben das Video, unten die Musik"; setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN || e.actionMasked == android.view.MotionEvent.ACTION_MOVE) { parent.requestDisallowInterceptTouchEvent(true); val z = von + (lang * (e.x / width).coerceIn(0f, 1f)).toLong(); if (bereit) { sp?.seekTo(minOf(z, bis - 100), MediaPlayer.SEEK_CLOSEST); if (laeuft) haupt.postDelayed({ if (laeuft) anlegen(true) }, 120) }; invalidate() }; true } }
        override fun onDraw(cv: android.graphics.Canvas) { val u = musik ?: return; val w = width.toFloat(); val h = height.toFloat(); val b = dpf(7f)
            p.color = Stil.RAHMEN; cv.drawRect(0f, dpf(6f), w, dpf(6f) + b, p); p.color = Stil.MATT; cv.drawRect(0f, dpf(6f), w, dpf(6f) + maxOf(1f, dpf(1f)), p)
            val x0 = w * u.ein / lang; val x1 = w * minOf(lang, u.ein + u.m.dauer - u.ab) / lang; p.color = Stil.LINIE; cv.drawRect(0f, h - dpf(6f) - b, w, h - dpf(6f), p); p.color = Stil.GOLD_DUNKEL; cv.drawRect(x0, h - dpf(6f) - b, x1, h - dpf(6f), p); p.color = Stil.GOLD; cv.drawRect(x0, h - dpf(8f) - b, x0 + dpf(2f), h - dpf(4f), p)
            val x = w * ((sp?.takeIf { bereit }?.currentPosition ?: 0) - von).coerceIn(0, lang) / lang; p.color = Stil.TEXT; cv.drawRect(x - dpf(1f), 0f, x + dpf(1f), h, p) }
    }

    // ---------- Speichern ----------
    private fun sichern() { val a = context.act; val u = musik; if (fertig != null) { if (u == null && start0 == null) { waehlen(); return }; anhalten(); a.schichtAb(this, true); fertig.invoke(u); return }
        if (u == null) { Meldung.zeigen(a, "Wähl erst ein Lied."); return }; if (Arbeit.laeuft) { Meldung.zeigen(a, "Piks ist gerade noch mit etwas anderem beschäftigt. Bitte kurz warten."); return }
        anhalten(); a.notizRecht(); val app = a.applicationContext
        if (Arbeit.start(a, "Musik wird unterlegt", Arbeit.MEDIEN) { melde, ab -> val f = File.createTempFile("musik", ".mp4", app.cacheDir)
            try { Musik.schreiben(app, m, f, von * 1000, if (bis >= m.dauer) Long.MAX_VALUE else bis * 1000, u, ab) { melde("Video wird gespeichert", it) }; Arbeit.ergebnis = listOf(Neu.video(app, f, m.name.substringBeforeLast('.') + "_Musik", m.datum, if (m.pfad.substringBefore('/') in listOf("DCIM", "Movies")) m.pfad else "Movies/Piks")); "Video mit Musik gespeichert, das Original ist noch da" }
            catch (e: Arbeit.Grund) { throw e } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Musik", e); throw Arbeit.Grund("Die Musik ließ sich nicht unterlegen.") } finally { f.delete() } }) a.schichtAb(this, true) }
    override fun zurueck(): Boolean { val a = context.act; if ((musik?.schluessel ?: "") == (start0?.schluessel ?: "")) a.schichtAb(this, true) else Blatt(context).titel("Musik verwerfen?", "Das Video bleibt unverändert.").knoepfe("Verwerfen", "Weiter bearbeiten") { a.schichtAb(this, true) }.zeigen(); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true; laeuft = false; haupt.removeCallbacks(takt); sp?.release(); sp = null; mp?.release(); mp = null; context.act.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
}
