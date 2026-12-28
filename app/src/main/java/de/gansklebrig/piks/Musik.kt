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
 * Musik von Hand: ein Lied unter ein Video, ohne Takt und ohne Automatik. [ab] = Stelle im Lied, an der es losgeht, [ein] = so spät setzt es im Video ein,
 * [lang] = so lang ist es zu hören (0 = bis zum Ende des Videos), [auf]/[zu] = Ein- und Ausblenden (alles ms), [nochmal] = zu kurze Musik fängt von vorn an.
 */
data class Musik(val m: Medium, val ab: Long = 0, val ein: Long = 0, val laut: Float = .8f, val ton: Float = 1f, val lang: Long = 0, val auf: Long = 0, val zu: Long = 2000, val nochmal: Boolean = false) {
    val schluessel get() = "${m.id}/$ab/$ein/$laut/$ton/$lang/$auf/$zu/$nochmal"
    fun stelle(video: Long) = Stelle(m.dauer, video, ab, ein, lang, auf, zu, nochmal)
    companion object {
        /** Schreibt [v] von/bis (µs) mit der Musik nach [ziel]. Das Bild wird nur kopiert, nicht neu gerechnet. */
        fun schreiben(c: Context, v: Medium, ziel: File, vonUs: Long, bisUs: Long, u: Musik, abbruch: () -> Boolean, fort: (Float) -> Unit) {
            val r = FilmTon.RATE; val anfang = Exif.schnittstelle(c, v, vonUs); val schluss = minOf(bisUs, v.dauer * 1000); val n = (schluss - anfang) * r / 1_000_000; if (n <= 0) throw IllegalStateException("leer")
            if (c.cacheDir.usableSpace < n * 12 + v.groesse + (200L shl 20)) throw Arbeit.Grund("Dafür ist auf dem Handy zu wenig Platz frei.")
            val o = File.createTempFile("orig", ".pcm", c.cacheDir); val l = File.createTempFile("lied", ".pcm", c.cacheDir); val t = File.createTempFile("teil", ".pcm", c.cacheDir)
            try {
                if (u.ton > 0f) BufferedOutputStream(FileOutputStream(o), 1 shl 16).use { FilmTon.lesen(c, v.uri, anfang, n, it, genau = true, abbruch = abbruch) }; fort(.2f)
                val s = u.stelle((schluss - maxOf(0, vonUs)) / 1000); val vor = maxOf(0, vonUs - anfang) * r / 1_000_000; fun werte(ms: Long) = ms * r / 1000
                val still = (vor + werte(s.ein)).coerceIn(0, n); val ende = (vor + werte(s.ende)).coerceIn(still, n); val teil = minOf(werte(s.teil), ende - still)
                BufferedOutputStream(FileOutputStream(t), 1 shl 16).use { if (teil > 0) FilmTon.lesen(c, u.m.uri, u.ab * 1000, teil, it, true, abbruch = abbruch) }; fort(.4f)
                BufferedOutputStream(FileOutputStream(l), 1 shl 16).use { a -> FilmTon.stille(still, a); var k = still; val b = ByteArray(1 shl 14)
                    while (k < ende) { val da = k; java.io.DataInputStream(java.io.BufferedInputStream(java.io.FileInputStream(t), 1 shl 16)).use { i -> var rest = minOf(teil, ende - k)
                        while (rest > 0) { if (abbruch()) throw InterruptedException("abgebrochen"); val w = minOf(rest, (b.size / 4).toLong()).toInt(); i.readFully(b, 0, w * 4)
                            for (j in 0 until w) { val g = s.blende(s.ein + (k + j - still) * 1000.0 / r); for (x in 0..1) { val q = j * 4 + x * 2; val e = ((((b[q].toInt() and 255) or (b[q + 1].toInt() shl 8)).toShort()) * g).toInt(); b[q] = e.toByte(); b[q + 1] = (e shr 8).toByte() } }
                            a.write(b, 0, w * 4); k += w; rest -= w } }; if (k == da) break }
                    FilmTon.stille(n - k, a) }; fort(.45f)
                val spur = FilmTon.mischen(if (u.ton > 0f) o else null, l, n, u.ton, u.laut, false, true, abbruch); fort(.65f)
                Exif.umpacken(c, v, ziel, vonUs, bisUs, null, spur) { fort(.65f + it * .35f) }
            } finally { o.delete(); l.delete(); t.delete() }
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
    private var schirm: Surface? = null; private var sp: MediaPlayer? = null; private var bereit = false; private val begleiter = Begleiter(c.applicationContext); private var frischGestellt = false; private var laeuft = false; private var weg = false; private val start0 = musik; private var bahn: Bahn? = null; private var band: LiedBand? = null; private var worte: TextView? = null; private var teilNr = 0; private var fein = 0
    private val lauf = Bildlauf({ sp }, { bereit }, { it.start(); lautstaerke() }) { Laut.weg(sp); sp?.release(); sp = null; bereit = false; oeffnen() }
    private companion object { val FEIN = listOf("Anfang im Lied", "Länge", "Einsatz im Video") }
    private val verlauf = Verlauf({ musik?.schluessel ?: "" }, { musik }) { s -> musik = s; anhalten(); neu() }

    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0)
            addView(c.text("Schließen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } }); addView(View(c), lin(0, 1, 1f)); addView(verlauf.knoepfe(c)); addView(View(c), lin(0, 1, 1f))
            addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { sichern() } }) })
        val k = FrameLayout(c); k.addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER)); k.addView(standbild.apply { scaleType = ImageView.ScaleType.FIT_CENTER }, rahmen())
        k.addView(spielKnopf.apply { setImageResource(R.drawable.ic_play); imageTintList = android.content.res.ColorStateList.valueOf(Stil.TEXT); scaleType = ImageView.ScaleType.CENTER; background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x99000000.toInt()) } }, rahmen(dp(56), dp(56), Gravity.CENTER))
        k.contentDescription = "Video mit Musik, antippen spielt ab oder hält an"; k.setOnClickListener { android.util.Log.i("piks", "Vorschau getippt, läuft $laeuft"); if (laeuft) anhalten() else spielen() }; s.addView(k, lin(VOLL, 0, 1f))
        s.addView(Deckel(c, (resources.displayMetrics.heightPixels * .6f).toInt()).apply { addView(unten) }); unten.setPadding(0, dp(6), 0, dp(6) + Rand.unten)
        k.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (k.width > 0 && m.breite > 0 && m.hoehe > 0) { val v = m.breite.toFloat() / m.hoehe; val b = minOf(k.width.toFloat(), k.height * v); val lp = flaeche.layoutParams as LayoutParams; if (lp.width != b.toInt()) { lp.width = b.toInt(); lp.height = (b / v).toInt(); flaeche.post { flaeche.requestLayout() } } } }
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener { override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t); oeffnen() }; override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { anhalten(); Laut.weg(sp); sp?.release(); sp = null; bereit = false; schirm?.release(); schirm = null; return true }; override fun onSurfaceTextureUpdated(t: SurfaceTexture) {} }
        Lager.io.execute { val b = runCatching { Vorschau.lesen(m, 1000) }.getOrNull(); haupt.post { if (b != null) standbild.setImageBitmap(b) } }
        neu(); verlauf.anfang(); if (musik == null) post { waehlen() }
    }
    private fun oeffnen() { if (schirm == null) return; sp = MediaPlayer().apply { setSurface(schirm); setOnPreparedListener { bereit = true; if (!lauf.bereit()) it.seekTo(von, MediaPlayer.SEEK_CLOSEST) }; setOnSeekCompleteListener { standbild.visibility = GONE; if (laeuft) lauf.angekommen() }; setOnCompletionListener { lauf.durch() }; setOnErrorListener { _, w, x -> bereit = false; if (!lauf.fehler(w, x)) { anhalten(); Laut.weg(sp); sp?.release(); sp = null; Meldung.zeigen(context.act, "Die Vorschau lässt sich gerade nicht abspielen.") }; true }; runCatching { setDataSource(context, m.uri); prepareAsync() } } }

    // ---------- Bedienung ----------
    /** Jede Änderung geht hier durch. [los] = Finger weg: merken und die Stelle [hoer] (ms im Video) vorspielen, -1 = nichts vorspielen */
    private fun setze(u: Musik, los: Boolean, hoer: Long = -1) { if (!los && laeuft) anhalten(); musik = u; if (los) frischGestellt = true; bahn?.invalidate(); band?.invalidate(); text(); if (los) { verlauf.merken(); if (hoer >= 0) spielen(hoer.coerceIn(0, maxOf(0, lang - 300))) } }
    private fun neu() {
        val c = context; if (musik != null && bahn != null) unten.minimumHeight = maxOf(unten.minimumHeight, unten.height)   // das Bild bleibt beim Reiterwechsel, wo es ist
        unten.removeAllViews(); bahn = null; band = null; worte = null; val u = musik; sichern.alpha = if (u != null || start0 != null) 1f else .4f
        if (u == null) { unten.addView(c.text("Leg ein Lied unter das Video und bestimm selbst, welcher Teil davon zu hören ist, wie lang und wie laut. Am Schnitt ändert sich nichts, und das Original bleibt.", 15f, Stil.MATT).apply { setPadding(dp(20), dp(10), dp(20), dp(6)); setLineSpacing(0f, 1.15f) }); unten.addView(c.zeile(R.drawable.ic_ton, "Musik wählen", "Aus der Musik auf dem Handy") { waehlen() }); return }
        unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, dp(6), 0); addView(c.zeile(R.drawable.ic_ton, u.m.name.substringBeforeLast('.'), "Antippen wählt ein anderes Lied", dauer(u.m.dauer)) { waehlen() }, lin(0, INHALT, 1f)); addView(c.symbol(R.drawable.ic_muell, "Ohne Musik", Stil.MATT) { anhalten(); musik = null; verlauf.merken(); neu() }) })
        bahn = Bahn(c).also { unten.addView(it, lin(VOLL, dp(50)).apply { setMargins(dp(20), 0, dp(20), 0) }) }
        unten.addView(LinearLayout(c).apply { setPadding(dp(12), 0, dp(12), 0); for ((i, w) in listOf("Ausschnitt", "Lautstärke", "Blenden").withIndex()) addView(c.text(w, 15f, if (teilNr == i) Stil.GOLD else Stil.MATT, 600).apply { gravity = Gravity.CENTER; minHeight = dp(46); background = welle(); setOnClickListener { teilNr = i; neu() } }, lin(0, INHALT, 1f)) })
        when (teilNr) { 0 -> ausschnitt(); 1 -> klang(); else -> blenden() }
    }
    private fun ausschnitt() { val c = context
        band = LiedBand(c, { musik }, { musik?.stelle(lang) }, { ab, los -> val u = musik!!; setze(u.copy(ab = ab), los, u.ein) }, { l, los -> val u = musik!!; setze(u.copy(lang = l), los, u.copy(lang = l).stelle(lang).ende - 2500) }).also { unten.addView(it, lin(VOLL, dp(112)).apply { setMargins(dp(20), 0, dp(20), 0) }) }
        worte = c.text("", 14f, Stil.TEXT).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(4), dp(16), 0); setLineSpacing(0f, 1.12f) }; unten.addView(worte); text()
        unten.addView(c.chips(if (lang > 3000) FEIN else FEIN.take(2), fein) { fein = it })
        unten.addView(LinearLayout(c).apply { setPadding(dp(10), 0, dp(10), 0); for ((w, d) in listOf("−1 s" to -1000L, "−0,1 s" to -100L, "+0,1 s" to 100L, "+1 s" to 1000L)) addView(c.text(w, 14f, Stil.GOLD, 500).apply { gravity = Gravity.CENTER; minHeight = dp(44); background = welle(); setOnClickListener { schub(d) } }, lin(0, INHALT, 1f)) })
        unten.addView(c.text("Schnell gewählt", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(6), dp(20), 0) })
        unten.addView(c.chips(listOf("Von vorn", "Stärkste Stelle", "Schluss des Lieds", "Bis zum Videoende"), -1) { val u = musik!!
            when (it) { 0 -> setze(u.copy(ab = 0), true, u.ein); 1 -> staerkste()
                2 -> { val t = if (u.lang > 0) u.lang else minOf(u.m.dauer, lang - u.ein); val n = u.copy(ab = maxOf(0, u.m.dauer - t)); setze(n, true, n.stelle(lang).ende - 4000) }
                3 -> { val n = u.copy(lang = 0); setze(n, true, n.stelle(lang).ende - 2500); if (n.stelle(lang).ende < lang - 300) Meldung.zeigen(c.act, "Ab dieser Stelle ist das Lied zu kurz. „Wiederholen“ füllt den Rest.") } } })
        unten.addView(c.schalter("Wiederholen, wenn die Musik zu kurz ist", "Der gewählte Teil fängt dann von vorn an", musik!!.nochmal) { val n = musik!!.copy(nochmal = it); setze(n, true, if (it && n.stelle(lang).wieder) n.ein + n.stelle(lang).teil - 2000 else -1) })
    }
    private fun klang() { val c = context; val u = musik!!
        unten.addView(Pegel(c, "Musik", u.laut) { v, los -> musik = musik!!.copy(laut = v); if (los) { verlauf.merken(); if (!laeuft) spielen(musik!!.ein) } })
        unten.addView(Pegel(c, "Originalton", u.ton, 2f) { v, los -> musik = musik!!.copy(ton = v); lautstaerke(); if (los) { verlauf.merken(); if (!laeuft) spielen(musik!!.ein) } })
        unten.addView(c.chips(listOf("Nur Musik", "Musik im Hintergrund", "Beides gleich"), -1) { musik = musik!!.copy(laut = floatArrayOf(1f, .25f, .8f)[it], ton = floatArrayOf(0f, 1f, .8f)[it]); lautstaerke(); verlauf.merken(); neu(); if (!laeuft) spielen(musik!!.ein) })
    }
    private fun blenden() { val c = context; val u = musik!!; fun w(s: String, ms: Long) = s + if (ms < 100) ": aus" else ": ${String.format(java.util.Locale.GERMAN, "%.1f", ms / 1000f)} s"
        unten.addView(c.schieber(w("Einblenden", u.auf), u.auf / 8000f, "Einblenden") { v, los, t -> val ms = Math.round(v * 80) * 100L; t.text = w("Einblenden", ms); setze(musik!!.copy(auf = ms), los, musik!!.ein) })
        unten.addView(c.schieber(w("Ausblenden", u.zu), u.zu / 8000f, "Ausblenden") { v, los, t -> val ms = Math.round(v * 80) * 100L; t.text = w("Ausblenden", ms); val n = musik!!.copy(zu = ms); setze(n, los, n.stelle(lang).ende - ms - 1200) })
        unten.addView(c.chips(listOf("Harter Schnitt", "Kurz", "Weich"), -1) { val n = musik!!.copy(auf = longArrayOf(0, 300, 2000)[it], zu = longArrayOf(0, 500, 4000)[it]); setze(n, true, n.stelle(lang).ende - n.zu - 1200); neu() })
    }
    private fun text() { val u = musik ?: return; val s = u.stelle(lang); val fehlt = lang - s.ende
        worte?.text = "Zu hören: ${zehntel(u.ab)} bis ${zehntel(u.ab + s.teil)} im Lied, ${zehntel(s.teil)} lang\n" + (if (u.ein > 0) "Setzt im Video bei ${zehntel(u.ein)} ein" else "Beginnt mit dem Video") + if (s.wieder) " und wiederholt sich bis zum Schluss" else if (fehlt > 100) ", endet ${zehntel(fehlt)} vor dem Schluss" else ", läuft bis zum Schluss" }
    /** Die vier Tasten: verschieben, was oben gewählt ist */
    private fun schub(d: Long) { val u = musik ?: return; val s = u.stelle(lang)
        when (fein) { 0 -> setze(u.copy(ab = (u.ab + d).coerceIn(0, maxOf(0, u.m.dauer - 1000))), true, u.ein)
            1 -> { val n = (s.teil + d).coerceAtLeast(Stelle.KURZ); val v = u.copy(lang = if (n >= s.hoechstens) 0 else n); setze(v, true, v.stelle(lang).ende - 2500) }
            else -> { val n = (u.ein + d).coerceIn(0, maxOf(0, lang - 1000)); setze(u.copy(ein = n), true, n - 1500) } } }
    private fun staerkste() { val u = musik ?: return; val h = Wellen.da(u.m); if (h == null) { Meldung.zeigen(context.act, if (Wellen.zuLang(u.m)) "Für diese Suche ist das Lied zu lang. Schieb es von Hand an die richtige Stelle." else "Piks hört sich das Lied noch an. Einen Moment."); return }
        setze(u.copy(ab = Stelle.staerkste(h.voll, h.alles, h.takt, u.stelle(lang).platz.coerceAtMost(u.m.dauer).let { if (u.lang > 0) minOf(it, u.lang) else it })), true, u.ein) }
    private fun waehlen() { anhalten(); val a = context.act; a.mitAudio { a.schichtAuf(MusikWahl(context) { l -> val u = musik; musik = if (u == null) Musik(l) else u.copy(m = l, ab = 0, lang = 0); begleiter.weg(); verlauf.merken(); neu(); haupt.postDelayed({ if (!weg && !laeuft) spielen() }, 400) }) } }

    // ---------- Vorschau ----------
    private fun lautstaerke() { val u = musik ?: return; sp?.let { Laut.setzen(it, u.ton) } }
    private fun spielen(ab: Long = -1) { if (weg) return; val jetzt = if (bereit) runCatching { sp?.currentPosition?.toLong() }.getOrNull() ?: von else von; val z = if (ab >= 0) von + ab else if (jetzt >= bis - 150 || jetzt < von) von else jetzt
        laeuft = true; frischGestellt = true; spielKnopf.visibility = GONE; begleiter.still(); lauf.los(z); haupt.removeCallbacks(takt); haupt.postDelayed(takt, 40); Wach.halten(this@MusikSeite, "spielt", true) }
    override fun pausieren() { if (laeuft) anhalten() }
    private fun anhalten() { laeuft = false; lauf.halt(); haupt.removeCallbacks(takt); runCatching { if (bereit) sp?.pause() }; begleiter.still(); spielKnopf.visibility = VISIBLE; Wach.halten(this@MusikSeite, "spielt", false) }
    private var gemeldet = 0L
    private val takt = object : Runnable { override fun run() { if (!laeuft) return; val s = sp; if (s == null || !bereit || !lauf.laeuft()) { begleiter.still(); haupt.postDelayed(this, 40); return }
        val z = s.currentPosition; if (z >= bis - 60 || lauf.ende) { anhalten(); runCatching { s.seekTo(von, MediaPlayer.SEEK_CLOSEST) }; bahn?.steht(0); band?.kopf(-1); android.util.Log.i("piks", "Vorschau zu Ende"); return }
        val im = z - von; musik?.let { u -> begleiter.mit(u, im, lang, frischGestellt); frischGestellt = false; band?.kopf(u.stelle(lang).im(im)) }; bahn?.steht(im); if (im / 500 != gemeldet) { gemeldet = im / 500; android.util.Log.i("piks", "Vorschau $im") }; haupt.postDelayed(this, 40) } }

    /** Oben das Video, darunter die Musik mit ihren Blenden. Oben tippen springt, den goldenen Block schieben ändert den Einsatz. */
    private inner class Bahn(c: Context) : View(c) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); private val weg0 = android.graphics.Path(); private var stelle = 0L; private var schiebt = false; private var x0 = 0f; private var ein0 = 0L; private var bewegt = false
        init { contentDescription = "Verlauf: oben das Video, unten die Musik. Die Musik lässt sich schieben" }
        fun steht(im: Long) { stelle = im; invalidate() }
        override fun onTouchEvent(e: android.view.MotionEvent): Boolean { val u = musik ?: return false
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { val s = u.stelle(lang); val x = e.x / width * lang; schiebt = lang > 3000 && e.y > height * .5f && x in (s.ein - lang * .06f)..(s.ende + lang * .06f); x0 = e.x; ein0 = u.ein; bewegt = false }
                android.view.MotionEvent.ACTION_MOVE -> { if (!bewegt && Math.abs(e.x - x0) < dpf(6f)) return true; if (!bewegt) { bewegt = true; parent.requestDisallowInterceptTouchEvent(true) }; if (schiebt) { setze(musik!!.copy(ein = (ein0 + ((e.x - x0) / width * lang).toLong()).coerceIn(0, lang - 1000) / 100 * 100), false) } else hin(e.x) }
                android.view.MotionEvent.ACTION_UP -> if (schiebt && bewegt) setze(musik!!, true, musik!!.ein - 1500) else hin(e.x)
                android.view.MotionEvent.ACTION_CANCEL -> if (schiebt && bewegt) setze(musik!!, true) }
            return true }
        private fun hin(x: Float) { val im = (lang * (x / width).coerceIn(0f, 1f)).toLong().coerceAtMost(maxOf(0, lang - 100)); if (!bereit) return; if (laeuft) spielen(im) else { runCatching { sp?.seekTo(von + im, MediaPlayer.SEEK_CLOSEST) } }; steht(im) }
        override fun onDraw(cv: android.graphics.Canvas) { val u = musik ?: return; val s = u.stelle(lang); val w = width.toFloat(); val h = height.toFloat(); val o = dpf(7f); val m0 = h * .42f; val u0 = h - dpf(6f)
            p.color = Stil.RAHMEN; cv.drawRect(0f, o, w, o + dpf(6f), p); p.color = Stil.LINIE; cv.drawRect(0f, m0, w, u0, p); p.color = Stil.GOLD_DUNKEL
            val stuecke = if (s.wieder) ((s.ende - s.ein + s.teil - 1) / s.teil).toInt() else 1; val a = w * s.ein / lang; val e = w * s.ende / lang
            // Höhe = Lautstärke über die Zeit, so sind die Blenden zu sehen
            weg0.reset(); weg0.moveTo(a, u0); val n = 48; for (i in 0..n) { val t = s.ein + (s.ende - s.ein) * i / n.toDouble(); weg0.lineTo(a + (e - a) * i / n, u0 - (u0 - m0) * s.blende(t)) }; weg0.lineTo(e, u0); weg0.close(); cv.drawPath(weg0, p)
            p.color = Stil.GOLD; cv.drawRect(a, m0 - dpf(2f), a + dpf(2f), u0 + dpf(2f), p); cv.drawRect(e - dpf(2f), m0 - dpf(2f), e, u0 + dpf(2f), p); if (stuecke in 2..60) for (i in 1 until stuecke) { val x = w * (s.ein + s.teil * i) / lang; cv.drawRect(x, m0, x + dpf(1f), u0, p) }
            val x = (w * stelle.coerceIn(0, lang) / lang).coerceIn(dpf(1f), w - dpf(1f)); p.color = Stil.TEXT; cv.drawRect(x - dpf(1f), 0f, x + dpf(1f), h, p) }
    }

    // ---------- Speichern ----------
    private fun sichern() { val a = context.act; val u = musik; if (fertig != null) { if (u == null && start0 == null) { waehlen(); return }; anhalten(); a.schichtAb(this, true); fertig.invoke(u); return }
        if (u == null) { Meldung.zeigen(a, "Wähl erst ein Lied."); return }; 
        anhalten(); a.notizRecht(); val app = a.applicationContext
        val ziel = try { Tresor.ablage(listOf(m)) } catch (e: Arbeit.Grund) { Meldung.zeigen(a, e.message!!); return }
        val nr = Arbeit.anstellen(a, "Musik wird unterlegt", Arbeit.MEDIEN, if (ziel != null) "Musik zu einem Video" else "Musik zu ${m.name}", { ziel?.close() }) { melde, ab -> val f = File.createTempFile("musik", ".mp4", app.cacheDir)
            try { Musik.schreiben(app, m, f, von * 1000, if (bis >= m.dauer) Long.MAX_VALUE else bis * 1000, u, ab) { melde("Video wird gespeichert", it) }; if (ziel != null) ziel.video(f, m.name.substringBeforeLast('.') + "_Musik", m.datum) else Arbeit.ergebnis = listOf(Neu.video(app, f, m.name.substringBeforeLast('.') + "_Musik", m.datum, if (m.pfad.substringBefore('/') in listOf("DCIM", "Movies")) m.pfad else "Movies/Piks")); if (ziel != null) "Das Video mit Musik liegt jetzt im Tresor" else "Video mit Musik gespeichert, das Original ist noch da" }
            catch (e: Arbeit.Grund) { throw e } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Musik", e); throw Arbeit.Grund("Die Musik ließ sich nicht unterlegen.") } finally { f.delete(); ziel?.close() } }; a.schichtAb(this, true); if (Arbeit.platz(nr) > 0) Meldung.zeigen(a, Arbeit.wort(nr, ""), ms = 5000) }
    override fun zurueck(): Boolean { val a = context.act; if ((musik?.schluessel ?: "") == (start0?.schluessel ?: "")) a.schichtAb(this, true) else Blatt(context).titel("Musik verwerfen?", "Das Video bleibt unverändert.").knoepfe("Verwerfen", "Weiter bearbeiten") { a.schichtAb(this, true) }.zeigen(); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true; laeuft = false; haupt.removeCallbacks(takt); Laut.weg(sp); sp?.release(); sp = null; begleiter.weg(); Wach.halten(this@MusikSeite, "spielt", false) }
}
