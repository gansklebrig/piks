package de.gansklebrig.piks

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.Executors

/**
 * Tauscht den Handyton eines Videos gegen eine saubere Aufnahme desselben Moments. Das Bild wird nicht neu berechnet, das Original bleibt.
 * Ablauf: [Aufnahme] einmal ganz anhören, [finden], den passenden [Ausschnitt] in voller Güte holen, [schreiben].
 */
object GuterTon {
    /** So viel vom Video reicht zum Vergleichen */
    private const val VERGLEICH = 600_000L

    /** Eine angehörte Aufnahme: Merkmale im Speicher, Mono-Ton in einer Datei */
    class Aufnahme(val m: Medium, private val datei: File, val merkmale: Abgleich.Merkmale) {
        private val r = RandomAccessFile(datei, "r"); val laenge = r.length() / 2
        fun lesen(ab: Long, ziel: FloatArray) { java.util.Arrays.fill(ziel, 0f); val von = maxOf(0L, ab); val bis = minOf(laenge, ab + ziel.size); if (bis <= von) return; val b = ByteArray(((bis - von) * 2).toInt()); r.seek(von * 2); r.readFully(b); for (i in 0 until b.size / 2) ziel[(von - ab).toInt() + i] = ((b[i * 2].toInt() and 255) or (b[i * 2 + 1].toInt() shl 8)).toShort() / 32768f }
        fun weg() { runCatching { r.close() }; datei.delete() }
    }
    fun anhoeren(c: Context, m: Medium, abbruch: () -> Boolean, fort: (Float) -> Unit): Aufnahme {
        platz(c, m.dauer * 24); val f = File.createTempFile("aufnahme", ".pcm", c.cacheDir); val k = Abgleich.Merkmale(); var da = 0L; val n = m.dauer * FilmTon.RATE / 1000; val ges = maxOf(1L, n / 4)
        try { BufferedOutputStream(FileOutputStream(f), 1 shl 16).use { o -> var b = ByteArray(0)
            FilmTon.lesen(c, m.uri, 0, n, FilmTon.Mono { p, l -> k.rein(p, l); if (b.size < l * 2) b = ByteArray(l * 2); for (i in 0 until l) { val v = (p[i] * 32767).toInt().coerceIn(-32768, 32767); b[i * 2] = v.toByte(); b[i * 2 + 1] = (v shr 8).toByte() }; o.write(b, 0, l * 2); da += l; fort((da / ges.toFloat()).coerceIn(0f, 1f)) }, true, abbruch = abbruch) } } catch (e: Throwable) { f.delete(); throw e }
        return Aufnahme(m, f, k)
    }
    fun finden(c: Context, m: Medium, a: Aufnahme, abbruch: () -> Boolean): List<Abgleich.Fund> {
        val n = minOf(m.dauer, VERGLEICH) * FilmTon.RATE / 1000; val v = FloatArray((n / 4).toInt()); var k = 0
        FilmTon.lesen(c, m.uri, 0, n, FilmTon.Mono { p, l -> val q = minOf(l, v.size - k); System.arraycopy(p, 0, v, k, q); k += q }, genau = true, abbruch = abbruch)
        if (v.none { Math.abs(it) > .002f }) throw Arbeit.Grund("Das Video hat keinen Ton zum Vergleichen.")
        val l = Abgleich.finden(v, a.merkmale, a.laenge, a::lesen, abbruch); l.firstOrNull()?.let { android.util.Log.i("piks", "Guter Ton: ${it.stelle} s, Gang ${it.gang}, Güte ${it.guete}, sicher ${it.sicher}, genau ${it.genau}, zweitbeste ${l.getOrNull(1)?.guete}") }; return l
    }
    private fun platz(c: Context, bytes: Long) { if (c.cacheDir.usableSpace < bytes + 300_000_000) throw Arbeit.Grund("Dafür ist auf dem Handy zu wenig Platz frei.") }

    /** Der Teil der Aufnahme, der zum Video gehört, in voller Güte und mit etwas Rand für den Versatz */
    class Ausschnitt(val datei: File, val ab: Double, val fund: Abgleich.Fund, val dauer: Double, val spitze: Float) { fun weg() { datei.delete() } }
    fun holen(c: Context, m: Medium, a: Medium, f: Abgleich.Fund, abbruch: () -> Boolean): Ausschnitt {
        val ab = maxOf(0.0, f.stelle - 3); val bis = minOf(a.dauer / 1000.0, f.stelle + m.dauer / 1000.0 * f.gang + 3); val n = maxOf(0L, ((bis - ab) * FilmTon.RATE).toLong()); platz(c, n * 8 + m.groesse)
        val d = File.createTempFile("ton", ".pcm", c.cacheDir); var sp = 0
        try { val o = BufferedOutputStream(FileOutputStream(d), 1 shl 16); o.use { FilmTon.lesen(c, a.uri, Math.round(ab * 1e6), n, object : OutputStream() { override fun write(b: Int) {}; override fun write(b: ByteArray, off: Int, len: Int) { var i = off; while (i < off + len) { val v = Math.abs((b[i].toInt() and 255) or (b[i + 1].toInt() shl 8)); if (v > sp) sp = v; i += 2 }; o.write(b, off, len) } }, true, abbruch = abbruch) } } catch (e: Throwable) { d.delete(); throw e }
        return Ausschnitt(d, Math.round(ab * 1e6) / 1e6, f, a.dauer / 1000.0, sp / 32768f)
    }
    /** Schreibt das Video von/bis (µs) mit dem neuen Ton nach [ziel]. [handy] = Anteil des Handytons (0..1), [versatz] in ms: positiv = Aufnahme später. */
    fun schreiben(c: Context, m: Medium, s: Ausschnitt, ziel: File, vonUs: Long, bisUs: Long, handy: Float, versatz: Float, abbruch: () -> Boolean, fort: (Float) -> Unit) {
        val anfang = Exif.schnittstelle(c, m, vonUs); val n = (minOf(bisUs, m.dauer * 1000) - anfang) * FilmTon.RATE / 1_000_000; if (n <= 0) throw IllegalStateException("leer"); val fo = File.createTempFile("handy", ".pcm", c.cacheDir); val fm = File.createTempFile("misch", ".pcm", c.cacheDir)
        try {
            BufferedOutputStream(FileOutputStream(fo), 1 shl 16).use { FilmTon.lesen(c, m.uri, anfang, n, it, genau = true, abbruch = abbruch) }; fort(.1f)
            // zu leise Aufnahmen anheben, nie übersteuern
            val laut = if (s.spitze > .001f) (.89f / s.spitze).coerceIn(1f, 8f) * (1 - handy * .3f) else 1f; val g = s.fund.gang; val rate = FilmTon.RATE
            var p0 = s.fund.stelle - versatz / 1000.0 + g * anfang / 1e6; if (g == 1.0) p0 = s.ab + Math.round((p0 - s.ab) * rate) / rate.toDouble()
            RandomAccessFile(s.datei, "r").use { r -> java.io.DataInputStream(java.io.BufferedInputStream(java.io.FileInputStream(fo), 1 shl 16)).use { o -> BufferedOutputStream(FileOutputStream(fm), 1 shl 16).use { aus ->
                val block = 4096; val b = ByteArray(block * 4); val z = ByteArray(block * 4); val l = FloatArray(block + 16); val q = FloatArray(block + 16); val roh = ByteArray(l.size * 4); val da = r.length() / 4; val blende = .05
                var k = 0L; while (k < n) { if (abbruch()) throw InterruptedException("abgebrochen"); val m1 = minOf(block.toLong(), n - k).toInt(); o.readFully(b, 0, m1 * 4)
                    val erst = (p0 + g * k / rate - s.ab) * rate; val i0 = Math.floor(erst + 1e-6).toLong() - 1; val von = i0.coerceIn(0, da); val bis = (i0 + l.size).coerceIn(0, da); java.util.Arrays.fill(l, 0f); java.util.Arrays.fill(q, 0f)
                    if (bis > von) { val h = ((bis - von) * 4).toInt(); r.seek(von * 4); r.readFully(roh, 0, h); for (i in 0 until h / 4) { val t = (von - i0).toInt() + i; l[t] = wert(roh, i * 4); q[t] = wert(roh, i * 4 + 2) } }
                    for (i in 0 until m1) { val x = erst + g * i - i0; val j = Math.floor(x + 1e-6).toInt(); val t = (x - j).toFloat().let { if (it < 1e-4f) 0f else it }; val sek = p0 + g * (k + i) / rate
                        val d = (minOf(sek, s.dauer - sek) / blende).coerceIn(0.0, 1.0).toFloat(); val gh = handy * d + (1 - d)   // wo es keine Aufnahme gibt, bleibt der Handyton
                        for (seite in 0..1) { val w = ((FilmTon.kurve(if (seite == 0) l else q, j, t) * laut * d + wert(b, i * 4 + seite * 2) * gh) * 32767).toInt().coerceIn(-32768, 32767); z[i * 4 + seite * 2] = w.toByte(); z[i * 4 + seite * 2 + 1] = (w shr 8).toByte() } }
                    aus.write(z, 0, m1 * 4); k += m1 } } } }
            fort(.3f); val spur = FilmTon.mischen(fm, null, n, 1f, 0f, false, true, abbruch); fort(.6f)
            Exif.umpacken(c, m, ziel, vonUs, bisUs, null, spur) { fort(.6f + it * .4f) }
        } finally { fo.delete(); fm.delete() }
    }
    private fun wert(b: ByteArray, i: Int) = ((b[i].toInt() and 255) or (b[i + 1].toInt() shl 8)).toShort() / 32768f
    fun sichern(c: Context, m: Medium, s: Ausschnitt, handy: Float, versatz: Float, abbruch: () -> Boolean, ziel: Tresor.Ablage? = null, fort: (Float) -> Unit): Long {
        val f = File(c.cacheDir, "guterton.mp4"); try { schreiben(c, m, s, f, 0, Long.MAX_VALUE, handy, versatz, abbruch, fort); if (ziel != null) { ziel.video(f, m.name.substringBeforeLast('.') + "_Ton", m.datum); return 0 }; return Neu.video(c, f, m.name.substringBeforeLast('.') + "_Ton", m.datum, if (m.pfad.substringBefore('/') in listOf("DCIM", "Movies")) m.pfad else "Movies/Piks") } finally { f.delete() }
    }
    /** Mehrere Videos vom selben Auftritt auf einmal. Gespeichert wird nur, was sicher passt. */
    fun viele(a: MainActivity, l: List<Medium>, danach: () -> Unit) = a.mitAudio { a.schichtAuf(MusikWahl(a, "Aufnahme wählen") { au ->
        val app = a.applicationContext; a.notizRecht()
        val ziel = try { Tresor.ablage(l) } catch (e: Arbeit.Grund) { Meldung.zeigen(a, e.message!!); return@MusikWahl }
        val nr = Arbeit.anstellen(a, "Guter Ton", Arbeit.MEDIEN, nie = { ziel?.close() }) { melde, ab -> val auf = anhoeren(app, au, ab) { melde("Piks hört sich die Aufnahme an", it * .4f) }; var gut = 0; val ids = ArrayList<Long>()
            try { l.forEachIndexed { i, m -> val p = { t: Float -> melde("Video ${i + 1} von ${l.size}", .4f + .6f * (i + t) / l.size) }; p(0f)
                try { val f = finden(app, m, auf, ab).firstOrNull(); if (f?.sicher == true) { val s = holen(app, m, au, f, ab); try { ids += sichern(app, m, s, 0f, 0f, ab, ziel.takeIf { m.geheim }, p) } finally { s.weg() }; gut++ } } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Guter Ton ${if (m.geheim) "im Tresor" else m.name}", e) } } } finally { auf.weg(); ziel?.close() }
            if (gut == 0) throw Arbeit.Grund("Kein Video passte sicher zu dieser Aufnahme. Einzeln kannst du die Stelle selbst wählen.")
            Arbeit.ergebnis = ids.filter { it > 0 }; (if (gut == 1) "1 Video hat" else "$gut Videos haben") + " jetzt den guten Ton, als Kopie" + (l.size - gut).let { if (it > 0) ". $it passten nicht sicher." else "" } }; danach(); Meldung.zeigen(a, Arbeit.wort(nr, "Piks vergleicht die Videos mit der Aufnahme. Das läuft im Hintergrund weiter."), ms = 5000) }) }
}

/** Ein Video, eine Aufnahme: finden, anhören, nachstellen, speichern */
class TonSeite(c: Context, private val m: Medium) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val flaeche = TextureView(c); private val standbild = ImageView(c); private val unten = c.spalte(); private val sichern = c.text("Speichern", 16f, Stil.GOLD, 600); private val spielKnopf = ImageView(c)
    private val arbeiter = Executors.newSingleThreadExecutor(); @Volatile private var weg = false; @Volatile private var lauf = 0; private var schirm: Surface? = null; private var sp: MediaPlayer? = null
    private var auf: GuterTon.Aufnahme? = null; private var funde: List<Abgleich.Fund> = emptyList(); private var nr = 0; private var aus: GuterTon.Ausschnitt? = null; private var medium: Medium? = null
    private var status = ""; private var statusText: TextView? = null; private var neuerTon = true; private var stelle = 0L; private var handy = 0f; private var schub = 0f; private var fein = false; private var speichert = false; private var probeAb = 0L
    private val probe = File(c.cacheDir, "tonprobe_${System.nanoTime()}.mp4")
    private val lang get() = minOf(15_000L, m.dauer)

    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0)
            addView(c.text("Schließen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } })
            addView(c.text("Guter Ton", 15f, Stil.MATT).apply { gravity = Gravity.CENTER }, lin(0, INHALT, 1f)); addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { speichern() } }) })
        val k = FrameLayout(c); k.addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER)); k.addView(standbild.apply { scaleType = ImageView.ScaleType.FIT_CENTER }, rahmen())
        k.addView(spielKnopf.apply { setImageResource(R.drawable.ic_play); imageTintList = android.content.res.ColorStateList.valueOf(Stil.TEXT); scaleType = ImageView.ScaleType.CENTER; background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x99000000.toInt()) }; visibility = GONE }, rahmen(dp(56), dp(56), Gravity.CENTER))
        k.contentDescription = "Video, antippen spielt ab oder hält an"; k.setOnClickListener { val p = sp; if (aus == null) return@setOnClickListener; if (p != null && runCatching { p.isPlaying }.getOrDefault(false)) { p.pause(); spielKnopf.visibility = VISIBLE; Wach.halten(this, Wach.SPIELT, false) } else if (p != null) { p.start(); spielKnopf.visibility = GONE; Wach.halten(this, Wach.SPIELT, true) } else spielen() }
        s.addView(k, lin(VOLL, 0, 1f)); s.addView(Deckel(c, (resources.displayMetrics.heightPixels * .5f).toInt()).apply { addView(unten) }); unten.setPadding(0, dp(6), 0, dp(6) + Rand.unten)
        k.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (k.width > 0 && m.breite > 0 && m.hoehe > 0) { val v = m.breite.toFloat() / m.hoehe; val b = minOf(k.width.toFloat(), k.height * v); val lp = flaeche.layoutParams as LayoutParams; if (lp.width != b.toInt()) { lp.width = b.toInt(); lp.height = (b / v).toInt(); flaeche.post { flaeche.requestLayout() } } } }
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener { override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t) }; override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}; override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { still(); schirm?.release(); schirm = null; return true }; override fun onSurfaceTextureUpdated(t: SurfaceTexture) {} }
        Lager.io.execute { val b = runCatching { Vorschau.lesen(m, 1000) }.getOrNull(); haupt.post { if (b != null) standbild.setImageBitmap(b) } }
        neu()
    }
    private fun still() { sp?.release(); sp = null; Wach.halten(this, "spielt", false) }
    override fun pausieren() { if (sp != null) { still(); spielKnopf.visibility = VISIBLE } }
    private fun zeit(s: Double) = (if (s < 0) "−" else "") + dauer(Math.abs(Math.round(s * 1000)))
    private fun neu() {
        val c = context; unten.removeAllViews(); statusText = null; val a = medium; val s = aus; sichern.alpha = if (s != null && !speichert) 1f else .4f
        if (a == null) { unten.addView(c.text("Lief beim Filmen eine saubere Aufnahme mit, vom Mischpult oder Rekorder? Piks findet selbst die passende Stelle und legt sie unter das Video. Das Bild bleibt, wie es ist, das Original auch.", 15f, Stil.MATT).apply { setPadding(dp(20), dp(10), dp(20), dp(6)); setLineSpacing(0f, 1.15f) }); unten.addView(c.zeile(R.drawable.ic_ton, "Aufnahme wählen", "MP3, WAV oder andere Tondatei auf dem Handy") { waehlen() }); return }
        unten.addView(c.zeile(R.drawable.ic_ton, a.name.substringBeforeLast('.'), "Antippen wählt eine andere Aufnahme", dauer(a.dauer)) { waehlen() })
        statusText = c.text(status, 15f, if (s == null || funde.getOrNull(nr)?.sicher != true) Stil.GOLD else Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), dp(8)) }; unten.addView(statusText); if (s == null) return
        unten.addView(c.chips(listOf("Handyton", "Gute Aufnahme"), if (neuerTon) 1 else 0) { neuerTon = it == 1; spielen() })
        if (m.dauer > lang + 2000) unten.addView(c.schieber("Reinhören ab ${dauer(stelle)}", stelle.toFloat() / (m.dauer - lang), "Reinhören ab") { v, los, t -> stelle = (v * (m.dauer - lang)).toLong(); t.text = "Reinhören ab ${dauer(stelle)}"; if (los) spielen() })
        unten.addView(c.schieber("Handyton dazumischen: ${(handy * 100).toInt()} %", handy, "Handyton dazumischen") { v, los, t -> handy = v; t.text = "Handyton dazumischen: ${(v * 100).toInt()} %"; if (los) { neuerTon = true; spielen() } })
        unten.addView(c.zeile(R.drawable.ic_takt, "Passt es nicht genau?", "Versatz ${schub.toInt()} ms, Stelle ${nr + 1} von ${funde.size}", if (fein) "Zu" else "Einstellen") { fein = !fein; neu() })
        if (fein) { val d = Drehregler(c).apply { werte = listOf(Wert("Versatz", -500f, 500f, 1f, " ms")); stand = floatArrayOf(schub); geaendert = { los -> schub = stand[0]; if (los) { neuerTon = true; spielen() } } }
            unten.addView(c.reglerZeile(d, c.symbolText(R.drawable.ic_vor, "Andere Stelle") { if (funde.size > 1) stelleNehmen((nr + 1) % funde.size) }, c.symbolText(R.drawable.ic_play, "Nochmal") { spielen() })); unten.addView(c.text("Kommt der Ton zu früh, dreh nach rechts. Antippen stellt zurück.", 13f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), dp(8)) }) }
    }
    private fun sagen(t: String) { status = t; statusText?.text = t }
    private fun waehlen() { if (speichert) return; val a = context.act; a.mitAudio { a.schichtAuf(MusikWahl(context, "Aufnahme wählen") { au -> suchen(au) }) } }
    private fun suchen(au: Medium) {
        val n = ++lauf; val halt = { weg || lauf != n }; medium = au; still(); aus?.weg(); aus = null; funde = emptyList(); schub = 0f; status = "Piks hört sich die Aufnahme an …"; neu(); val app = context.applicationContext
        arbeiter.execute { auf?.weg(); auf = null; var zul = 0L
            val lf = Rechnet.an("Piks hört sich die Aufnahme an")
            val e = runCatching { val a = GuterTon.anhoeren(app, au, halt) { p -> lf.stand(p); val z = System.currentTimeMillis(); if (z - zul > 300) { zul = z; haupt.post { if (!halt()) sagen("Piks hört sich die Aufnahme an … ${(p * 100).toInt()} %") } } }; auf = a; lf.text = "Die passende Stelle wird gesucht"; lf.stand(-1f); haupt.post { if (!halt()) sagen("Piks sucht die Stelle …") }; GuterTon.finden(app, m, a, halt) }; lf.ende()
            haupt.post { if (halt()) return@post; val l = e.getOrNull(); if (l.isNullOrEmpty()) { e.exceptionOrNull()?.let { android.util.Log.w("piks", "Guter Ton", it) }; status = (e.exceptionOrNull() as? Arbeit.Grund)?.message ?: "Diese Aufnahme passt nicht zum Video."; neu() } else { funde = l; stelleNehmen(0) } } }
    }
    private fun stelleNehmen(i: Int) {
        val n = ++lauf; val halt = { weg || lauf != n }; nr = i; val f = funde[i]; val au = medium ?: return; still(); aus?.weg(); aus = null; status = "Piks holt die Stelle bei ${zeit(f.stelle)} …"; neu(); val app = context.applicationContext
        arbeiter.execute { val e = runCatching { Rechnet.mit("Der Ton wird geholt") { GuterTon.holen(app, m, au, f, halt) } }
            haupt.post { if (halt()) { e.getOrNull()?.weg(); return@post }; val s = e.getOrNull(); if (s == null) { status = (e.exceptionOrNull() as? Arbeit.Grund)?.message ?: "Die Aufnahme ließ sich nicht lesen."; neu(); return@post }
                aus = s; stelle = 0; status = if (f.sicher) "Gefunden: Das Video beginnt bei ${zeit(f.stelle)} der Aufnahme." else "Vielleicht bei ${zeit(f.stelle)} der Aufnahme. Piks ist sich nicht sicher, hör kurz rein."; neu(); spielen() } }
    }
    /** Spielt genau das, was gespeichert würde – ein kurzes Stück davon wird dafür schnell gebaut */
    private fun spielen() {
        val s = aus ?: return; if (speichert) return; val n = ++lauf; val halt = { weg || lauf != n }; still(); spielKnopf.visibility = GONE; val app = context.applicationContext; val v = stelle * 1000; val h = handy; val ver = schub
        if (!neuerTon) { arbeiter.execute { val z = runCatching { Exif.schnittstelle(app, m, v) }.getOrDefault(v); haupt.post { if (!halt()) { probeAb = z / 1000; los(null, z / 1000) } } }; return }
        arbeiter.execute { val e = runCatching { Rechnet.mit("Hörprobe wird gebaut") { l -> GuterTon.schreiben(app, m, s, probe, v, v + lang * 1000, h, ver, halt) { l.stand(it) } } }; e.exceptionOrNull()?.let { if (it !is InterruptedException) android.util.Log.w("piks", "Tonprobe", it) }
            haupt.post { if (!halt()) { if (e.isSuccess) los(probe, 0) else Meldung.zeigen(context.act, "Die Vorschau ließ sich nicht bauen.") } } }
    }
    private fun los(f: File?, ab: Long) { val fl = schirm ?: return; still(); if (!context.act.vorn) { spielKnopf.visibility = VISIBLE; return }
        sp = MediaPlayer().apply { setSurface(fl); setOnPreparedListener { it.seekTo(ab, MediaPlayer.SEEK_CLOSEST) }; setOnSeekCompleteListener { if (sp === this) { standbild.visibility = GONE; start(); Wach.halten(this@TonSeite, "spielt", true) } }; setOnCompletionListener { if (sp === this) { spielKnopf.visibility = VISIBLE; Wach.halten(this@TonSeite, "spielt", false) } }
            runCatching { if (f != null) setDataSource(f.path) else setDataSource(context, m.uri); prepareAsync() } }
        haupt.removeCallbacks(ende); if (f == null) haupt.postDelayed(ende, lang + 800) }
    private val ende = Runnable { if (!neuerTon) { runCatching { sp?.pause() }; Wach.halten(this, "spielt", false); spielKnopf.visibility = VISIBLE } }

    private fun speichern() {
        val a = context.act; val s = aus; if (speichert) return; if (s == null) { Meldung.zeigen(a, if (medium == null) "Wähl erst eine Aufnahme." else "Piks sucht noch die Stelle. Einen Moment."); return }
        lauf++; still(); val app = a.applicationContext; val h = handy; val v = schub; a.notizRecht()
        val ziel = try { Tresor.ablage(listOf(m)) } catch (e: Arbeit.Grund) { Meldung.zeigen(a, e.message!!); return }
        speichert = true; val nr = Arbeit.anstellen(a, "Guter Ton", Arbeit.MEDIEN, if (ziel != null) "Guter Ton" else "Guter Ton: ${m.name}", { ziel?.close(); s.weg() }) { melde, ab -> try { Arbeit.ergebnis = listOf(GuterTon.sichern(app, m, s, h, v, ab, ziel) { melde("Video wird gespeichert", it) }).filter { it > 0 }; if (ziel != null) "Das Video mit gutem Ton liegt jetzt im Tresor" else "Video mit gutem Ton gespeichert, das Original ist noch da" } catch (e: Arbeit.Grund) { throw e } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Guter Ton", e); throw Arbeit.Grund("Der Ton ließ sich nicht austauschen.") } finally { s.weg(); ziel?.close() } }
        aus = null; a.schichtAb(this, true); if (Arbeit.platz(nr) > 0) Meldung.zeigen(a, Arbeit.wort(nr, ""), ms = 5000)
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true; Wach.weg(this); haupt.removeCallbacks(ende); still(); if (!speichert) aus?.weg(); arbeiter.execute { auf?.weg(); probe.delete() }; arbeiter.shutdown() }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
}
