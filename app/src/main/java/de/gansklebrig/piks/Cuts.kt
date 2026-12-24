package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/** Ein Teil des Videos (ms); [an] = kommt in den Film */
class Teil(val von: Long, val bis: Long, val an: Boolean = true)

/** Die Teile eines Videos zwischen den Cuts. Reine Rechnung, lückenlos und in der Reihenfolge des Videos. */
class Schnipsel(var teile: List<Teil>) {
    val von get() = teile.first().von; val bis get() = teile.last().bis; val an get() = teile.filter { it.an }
    fun bei(ms: Long) = teile.indexOfFirst { ms < it.bis }.let { if (it < 0) teile.size - 1 else it }
    /** Cut bei [ms]; zu nah an einem anderen gibt es keinen */
    fun cut(ms: Long): Boolean { val i = bei(ms); val t = teile[i]; if (ms - t.von < MIN || t.bis - ms < MIN) return false; teile = teile.take(i) + Teil(t.von, ms, t.an) + Teil(ms, t.bis, t.an) + teile.drop(i + 1); return true }
    /** Nummer des Cuts nahe [ms] (zwischen Teil i-1 und i), sonst -1 */
    fun nah(ms: Long, spiel: Long) = (1 until teile.size).filter { Math.abs(teile[it].von - ms) <= spiel }.minByOrNull { Math.abs(teile[it].von - ms) } ?: -1
    fun cutWeg(i: Int) { val a = teile[i - 1]; val b = teile[i]; teile = teile.take(i - 1) + Teil(a.von, b.bis, a.an || b.an) + teile.drop(i + 1) }
    fun umschalten(i: Int) { teile = teile.mapIndexed { j, t -> if (j == i) Teil(t.von, t.bis, !t.an) else t } }
    companion object {
        const val MIN = 200L
        /** [n] Schnipsel von je [lang] ms aus [von]..[bis]: in jedem gleich großen Abschnitt die bewegteste Stelle. [zeiten]/[wert] = wie viel sich wann bewegt */
        fun auto(von: Long, bis: Long, n: Int, lang: Long, zeiten: LongArray, wert: FloatArray): Schnipsel {
            val l = ArrayList<Teil>(); val feld = (bis - von) / n.toDouble(); val b = minOf(lang, (feld * .8).toLong(), feld.toLong() - MIN - 1).coerceAtLeast(MIN); var p = von
            for (i in 0 until n) { val a = maxOf(p + if (l.isEmpty()) 0 else MIN, von + (feld * i).toLong()); val z = (von + feld * (i + 1)).toLong() - b; if (z < a) continue; var best = -1f; var wo = (a + z) / 2; var s = a
                while (s <= z) { var q = 0f; for (k in zeiten.indices) if (zeiten[k] in s until s + b) q += wert[k]; if (q > best * 1.02f) { best = q; wo = s }; s += maxOf(50L, (z - a) / 40) }
                if (wo - p < MIN) wo = if (l.isEmpty()) von else p + MIN; if (wo > p) l += Teil(p, wo, false); l += Teil(wo, wo + b); p = wo + b }
            if (bis - p >= MIN) l += Teil(p, bis, false) else if (l.isNotEmpty() && p < bis) { val t = l.removeAt(l.size - 1); l += Teil(t.von, bis, t.an) }
            return Schnipsel(l.ifEmpty { listOf(Teil(von, bis)) })
        }
    }
}

/**
 * Cuts in einem Video setzen: Die Linie in der Mitte steht still, das Video läuft darunter durch. Cuts gehen auch beim Abspielen.
 * Beim Abspielen werden weggelassene Teile schon übersprungen. [fertig] bekommt die Teile, die bleiben.
 */
class CutSeite(c: Context, private val m: Medium, von: Long, bis: Long, private val fertig: (List<Teil>) -> Unit) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val s = Schnipsel(listOf(Teil(von, bis))); private val frueher = ArrayList<List<Teil>>(); private var stelle = von; private var laeuft = false; private var weg = false
    private val flaeche = TextureView(c); private var schirm: Surface? = null; private var sp: MediaPlayer? = null; private var bereit = false; private var sprung = 0L; private var gesprungen = 0L
    private val info = c.text("", 15f, Stil.MATT); private val leiste = Leiste(c); private val knoepfe = LinearLayout(c); private val weiter = c.text("Weiter", 16f, Stil.GOLD, 600)
    private val spiel = c.symbolText(R.drawable.ic_play, "Abspielen") { wechseln() }; private val cut = c.symbolText(R.drawable.ic_schere, "Cut hier", Stil.GOLD) { cutten() }; private val raus = c.symbolText(R.drawable.ic_zu, "Weglassen") { umschalten() }; private val zuruecknehmen = c.symbolText(R.drawable.ic_undo, "Rückgängig") { rueck() }

    init {
        setBackgroundColor(Stil.grund); isClickable = true; val v = c.spalte(); addView(v, rahmen())
        v.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0)
            addView(c.text("Abbrechen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } }); addView(c.text("Cuts setzen", 15f, Stil.MATT).apply { gravity = Gravity.CENTER }, lin(0, INHALT, 1f))
            addView(weiter.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { ende() } }) })
        val k = FrameLayout(c); k.addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER)); v.addView(k, lin(VOLL, 0, 1f)); k.contentDescription = "Video, antippen spielt ab oder hält an"; k.setOnClickListener { wechseln() }
        k.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (k.width > 0 && m.breite > 0 && m.hoehe > 0) { val q = m.breite.toFloat() / m.hoehe; val b = minOf(k.width.toFloat(), k.height * q); val lp = flaeche.layoutParams as LayoutParams; if (lp.width != b.toInt()) { lp.width = b.toInt(); lp.height = (b / q).toInt(); flaeche.post { flaeche.requestLayout() } } } }
        v.addView(info.apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(10), dp(12), dp(6)) }); v.addView(leiste, lin(VOLL, dp(84)))
        v.addView(knoepfe.apply { setPadding(dp(6), dp(8), dp(6), 0); for (b in listOf(spiel, cut, raus, zuruecknehmen)) addView(b, lin(0, INHALT, 1f)) })
        v.addView(LinearLayout(c).apply { setPadding(dp(10), 0, dp(10), 0); for ((w, d) in listOf("Bild zurück" to -34L, "Bild vor" to 34L)) addView(c.text(w, 14f, Stil.GOLD, 500).apply { gravity = Gravity.CENTER; minHeight = dp(46); background = welle(); setOnClickListener { if (laeuft) wechseln(); hin(stelle + d, true) } }, lin(0, INHALT, 1f)) })
        v.addView(c.zeile(R.drawable.ic_auto, "Automatisch zerlegen", "Piks nimmt die bewegtesten Stellen") { automatisch() }, lin(VOLL, INHALT).apply { bottomMargin = Rand.unten })
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t); sp = MediaPlayer().apply { setSurface(schirm); setOnPreparedListener { bereit = true; it.seekTo(stelle, MediaPlayer.SEEK_CLOSEST) }; setOnSeekCompleteListener { gesprungen = 0 }; setOnCompletionListener { if (laeuft) anhalten() }; setOnErrorListener { _, _, _ -> Meldung.zeigen(context.act, "Dieses Video lässt sich nicht öffnen."); true }; runCatching { setDataSource(context, m.uri); prepareAsync() } } }
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { laeuft = false; bereit = false; sp?.release(); sp = null; schirm?.release(); schirm = null; return true }
            override fun onSurfaceTextureUpdated(t: SurfaceTexture) {} }
        stand()
    }
    private fun wort(l: LinearLayout, res: Int, w: String) { (l.getChildAt(0) as ImageView).setImageResource(res); (l.getChildAt(1) as TextView).text = w; l.contentDescription = w }
    private fun zeit(ms: Long) = String.format(java.util.Locale.GERMAN, "%d:%04.1f", ms / 60000, ms % 60000 / 1000f)
    private fun amCut() = s.nah(stelle, if (laeuft) 0 else maxOf(20L, (dpf(9f) / leiste.jeMs).toLong()))
    private fun stand() {
        val i = s.bei(stelle); val t = s.teile[i]; val an = s.an; val c = amCut(); info.text = if (s.teile.size == 1) "Spiel ab und tippe „Cut hier“, wo geschnitten werden soll" else "Schnipsel ${i + 1} von ${s.teile.size}: ${zeit(t.von)} bis ${zeit(t.bis)}" + (if (t.an) "" else ", bleibt weg") + ". Zusammen ${zeit(an.sumOf { it.bis - it.von })}"
        wort(cut, R.drawable.ic_schere, if (c > 0) "Cut weg" else "Cut hier"); wort(raus, if (t.an) R.drawable.ic_zu else R.drawable.ic_haken, if (t.an) "Weglassen" else "Behalten"); raus.alpha = if (s.teile.size > 1) 1f else .4f; zuruecknehmen.alpha = if (frueher.isEmpty()) .4f else 1f; weiter.alpha = if (an.isEmpty()) .4f else 1f; leiste.invalidate()
    }
    private fun merken() { frueher += s.teile; if (frueher.size > 60) frueher.removeAt(0) }
    private fun rueck() { if (frueher.isEmpty()) return; s.teile = frueher.removeAt(frueher.size - 1); stand() }
    private fun cutten() {
        if (laeuft) sp?.let { stelle = it.currentPosition.toLong() }; val c = amCut(); val alt = s.teile
        if (c > 0) { merken(); s.cutWeg(c) } else if (s.cut(stelle.coerceIn(s.von, s.bis))) { frueher += alt } else { Meldung.zeigen(context.act, "Hier ist schon ein Cut oder der Rand ganz nah.", ms = 1800); return }
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); stand() }
    private fun umschalten() { if (s.teile.size < 2) return; merken(); s.umschalten(s.bei(stelle)); stand() }
    private fun hin(ms: Long, sicher: Boolean) { stelle = ms.coerceIn(s.von, s.bis); val n = SystemClock.uptimeMillis(); if (bereit && (sicher || n - sprung > 60)) { sprung = n; sp?.seekTo(stelle, MediaPlayer.SEEK_CLOSEST) }; stand() }
    private fun anhalten() { laeuft = false; haupt.removeCallbacks(takt); runCatching { sp?.pause() }; wort(spiel, R.drawable.ic_play, "Abspielen"); stand() }
    private fun wechseln() { val p = sp ?: return; if (!bereit) return; if (laeuft) { anhalten(); return }; if (s.an.isEmpty()) return
        if (stelle >= s.an.last().bis - 60) hin(s.an.first().von, true); laeuft = true; p.start(); wort(spiel, R.drawable.ic_pause, "Pause"); haupt.postDelayed(takt, 60) }
    private val takt = object : Runnable { override fun run() { val p = sp ?: return; if (!laeuft) return
        if (gesprungen == 0L || SystemClock.uptimeMillis() - gesprungen > 1500) { stelle = p.currentPosition.toLong().coerceIn(s.von, s.bis); val i = s.bei(stelle)
            if (!s.teile[i].an || stelle >= s.bis - 30) { val n = if (stelle >= s.bis - 30) null else s.teile.drop(i).firstOrNull { it.an }; if (n == null) { anhalten(); return }; gesprungen = SystemClock.uptimeMillis(); stelle = n.von; p.seekTo(n.von, MediaPlayer.SEEK_CLOSEST) } }
        stand(); haupt.postDelayed(this, 30) } }

    private fun automatisch() { if (laeuft) anhalten(); val lang = s.bis - s.von; val b = Blatt(context).titel("Wie viele Schnipsel?", "Piks teilt das Video gleichmäßig auf und nimmt aus jedem Abschnitt die Stelle, an der am meisten passiert.")
        for (n in listOf(4, 8, 12, 16, 24)) if (lang / n >= 500) b.zeile(R.drawable.ic_schere, "$n Schnipsel", "Je ${String.format(java.util.Locale.GERMAN, "%.1f", minOf(2000.0, lang / n * .8) / 1000)} Sekunden") { zerlegen(n) }
        if (lang < 2000) { Meldung.zeigen(context.act, "Dafür ist das Video zu kurz."); return }; b.zeigen() }
    private var sucht = false
    private fun zerlegen(n: Int) { if (sucht) return; sucht = true; val von = s.von; val bis = s.bis; val app = context.applicationContext; info.text = "Piks sieht sich das Video an …"
        Thread { val e = runCatching { val anz = ((bis - von) / 400).coerceIn(12, 110).toInt(); val z = LongArray(anz) { von + (bis - von) * it / anz }; val w = FloatArray(anz); var alt: IntArray? = null; val r = MediaMetadataRetriever()
                try { r.setDataSource(app, m.uri); for (i in 0 until anz) { if (weg) return@Thread; val bild = r.getScaledFrameAtTime(z[i] * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 48, 48) ?: continue; val q = if (bild.config == Bitmap.Config.HARDWARE) bild.copy(Bitmap.Config.ARGB_8888, false) else bild; val px = IntArray(q.width * q.height); q.getPixels(px, 0, q.width, 0, 0, q.width, q.height); val a = alt
                    if (a != null && a.size == px.size) { var d = 0L; for (k in px.indices) { d += Math.abs((px[k] shr 8 and 255) - (a[k] shr 8 and 255)) + Math.abs((px[k] and 255) - (a[k] and 255)) }; w[i] = d.toFloat() / px.size }; alt = px
                    if (i % 4 == 0) haupt.post { if (!weg && sucht) info.text = "Piks sieht sich das Video an … ${i * 100 / anz} %" } } } finally { r.release() }
                Schnipsel.auto(von, bis, n, 2000, z, w).teile }
            haupt.post { sucht = false; if (weg) return@post; val t = e.getOrNull(); if (t == null) Meldung.zeigen(context.act, "Das hat bei diesem Video nicht geklappt.") else { merken(); s.teile = t; hin(s.an.first().von, true) }; stand() } }.start() }

    private fun ende() { val l = s.an; if (l.isEmpty()) { Meldung.zeigen(context.act, "Ein Schnipsel muss bleiben."); return }; if (laeuft) anhalten(); context.act.schichtAb(this, true); fertig(l) }
    override fun zurueck(): Boolean { if (frueher.isEmpty()) context.act.schichtAb(this, true) else Blatt(context).titel("Cuts verwerfen?", "Das Video bleibt unverändert.").knoepfe("Verwerfen", "Weiter schneiden") { context.act.schichtAb(this, true) }.zeigen(); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true; laeuft = false; haupt.removeCallbacks(takt); sp?.release(); sp = null; leiste.ende() }

    /** Filmstreifen unter der festen Mittellinie. Ziehen spult, zwei Finger ändern den Maßstab, Antippen springt hin. */
    private inner class Leiste(c: Context) : View(c) {
        private val ganz = maxOf(1L, m.dauer); private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val z = RectF(); private var x0 = 0f; private var s0 = 0L; private var bewegt = false; private var zoomt = false
        var jeMs = dpf(if (ganz < 40_000) 44f else 26f) / 1000f; private set
        private val bilder = object : LinkedHashMap<Long, Bitmap?>(64, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, Bitmap?>?) = size > 220 }; private val bestellt = HashSet<Long>(); private val lader = Executors.newSingleThreadExecutor(); private var r: MediaMetadataRetriever? = null
        private val zoom = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: ScaleGestureDetector): Boolean { zoomt = true; jeMs = (jeMs * d.scaleFactor).coerceIn(minOf(width * .8f / ganz, dpf(26f) / 1000), dpf(260f) / 1000); invalidate(); return true } })
        init { contentDescription = "Zeitleiste mit Cuts, ziehen spult" }
        fun ende() { lader.execute { r?.release(); r = null }; lader.shutdown() }
        private fun x(ms: Long) = width / 2f + (ms - stelle) * jeMs
        private fun bitte(t: Long) { if (!bestellt.add(t) || lader.isShutdown) return; lader.execute { if (weg) return@execute; val b = runCatching { val q = r ?: MediaMetadataRetriever().also { it.setDataSource(context, m.uri); r = it }; q.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 140, 140) }.getOrNull(); haupt.post { bilder[t] = b; bestellt.remove(t); invalidate() } } }
        override fun onLayout(a: Boolean, l: Int, t: Int, r: Int, b: Int) { systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t)) }
        override fun onDraw(cv: Canvas) {
            val o = dpf(12f); val u = height - dpf(8f); val hoch = u - o
            // Rasterschritt in Zweierpotenzen, damit beim Zoomen nicht jedes Bild neu geholt wird
            var schritt = 250L; while (schritt * jeMs < hoch * .8f) schritt *= 2; val br = schritt * jeMs; cv.save(); cv.clipRect(x(s.von), o, x(s.bis), u)
            var t = maxOf(0L, ((stelle - width / 2f / jeMs) / schritt).toLong()) * schritt; while (x(t) < width && t < ganz) { val b = bilder[t]; z.set(x(t), o, x(t) + br, u); if (b == null) { if (!bilder.containsKey(t)) bitte(t); p.color = if (t / schritt % 2 == 0L) Stil.BLATT else Stil.RAHMEN; cv.drawRect(z, p) } else { val q = br / hoch; val w = minOf(b.width.toFloat(), b.height * q); val h = w / q; cv.drawBitmap(b, Rect(((b.width - w) / 2).toInt(), ((b.height - h) / 2).toInt(), ((b.width + w) / 2).toInt(), ((b.height + h) / 2).toInt()), z, p) }; t += schritt }
            cv.restore(); val i = s.bei(stelle)
            s.teile.forEachIndexed { j, e -> val a = x(e.von); val b = x(e.bis); if (b < 0 || a > width) return@forEachIndexed; if (!e.an) { p.color = 0xD9000000.toInt(); cv.drawRect(a, o, b, u, p) }
                p.color = if (j == i) Stil.GOLD else Stil.GOLD_DUNKEL; if (e.an) { cv.drawRect(a, o - dpf(2.5f), b, o, p); cv.drawRect(a, u, b, u + dpf(2.5f), p) }
                if (j > 0) { p.color = 0xFF0B0B0B.toInt(); cv.drawRect(a - dpf(3f), o - dpf(3f), a + dpf(3f), u + dpf(3f), p); p.color = Stil.GOLD; cv.drawRect(a - dpf(1f), o - dpf(6f), a + dpf(1f), u + dpf(6f), p) } }
            p.color = -1; val w = width / 2f; cv.drawRect(w - dpf(1.2f), 0f, w + dpf(1.2f), height.toFloat(), p); cv.drawCircle(w, dpf(4f), dpf(4f), p)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            zoom.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { if (laeuft) anhalten(); x0 = e.x; s0 = stelle; bewegt = false; zoomt = false }
                MotionEvent.ACTION_MOVE -> if (!zoomt && e.pointerCount == 1) { if (Math.abs(e.x - x0) > dpf(6f)) bewegt = true; if (bewegt) hin(s0 - ((e.x - x0) / jeMs).toLong(), false) }
                MotionEvent.ACTION_UP -> if (!zoomt) { if (bewegt) { val c = s.nah(stelle, (dpf(7f) / jeMs).toLong()); hin(if (c > 0) s.teile[c].von else stelle, true) } else hin(stelle + ((e.x - width / 2f) / jeMs).toLong(), true) }
            }
            return true
        }
    }
}
