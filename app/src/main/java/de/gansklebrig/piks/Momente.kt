package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import de.gansklebrig.piks.AutoSchnitt.Moment

/** Die besten Momente in Videos (Tabelle `moment`). Nur vom Hauptfaden; geschrieben wird im Hintergrund. */
object Momente {
    private var da: HashMap<Long, List<Moment>>? = null
    private fun alle(): HashMap<Long, List<Moment>> = da ?: HashMap<Long, List<Moment>>().also { h -> runCatching { Lager.db.rawQuery("SELECT medium, zeit, art, aufdrop, wo FROM moment ORDER BY zeit", null).use { while (it.moveToNext()) h[it.getLong(0)] = (h[it.getLong(0)] ?: emptyList()) + Moment(it.getLong(1), it.getInt(2), it.getInt(3) != 0, it.getInt(4)) } }; da = h }
    fun vergessen() { haupt.post { da = null } }
    fun von(id: Long): List<Moment> = alle()[id] ?: emptyList()
    fun setzen(id: Long, l: List<Moment>) { val s = l.sortedBy { it.zeit }.distinctBy { it.zeit }; if (s.isEmpty()) alle().remove(id) else alle()[id] = s
        Lager.io.execute { runCatching { Lager.tat { Lager.db.execSQL("DELETE FROM moment WHERE medium=?", arrayOf<Any>(id)); for (m in s) Lager.db.execSQL("INSERT INTO moment(medium, zeit, art, aufdrop, wo) VALUES(?,?,?,?,?)", arrayOf<Any>(id, m.zeit, m.art, if (m.drop) 1 else 0, m.wo)) } }.onFailure { android.util.Log.w("piks", "Momente", it) } } }
}

/**
 * Beste Momente markieren: Video laufen lassen und im richtigen Augenblick tippen. Alles ist sofort gemerkt.
 * Ein gewählter Moment lässt sich verschieben, bekommt auf Wunsch Zeitlupe und kann auf dem Drop liegen.
 */
class MomentSeite(c: Context, private val videos: List<Medium>, start: Int = 0, private val fertig: (() -> Unit)? = null) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private var nr = start.coerceIn(videos.indices); private val m get() = videos[nr]; private var wahl = -1; private var stelle = 0L; private var laeuft = false; private var weg = false; private var bereit = false
    private val flaeche = TextureView(c); private var schirm: Surface? = null; private var sp: MediaPlayer? = null; private val wort = c.text("", 15f, Stil.MATT); private val info = c.text("", 14.5f, Stil.MATT); private val band = Band(c); private val kasten = FrameLayout(c); private val unten = c.spalte(); private val spielKnopf = ImageView(c)
    private var probe: Rampe? = null; private var probeAb = 0L; private var probeVon = 0L; private var probeBis = 0L; private var gang = 1f
    private val lauf = Bildlauf({ sp }, { bereit }, { it.start(); gang = 1f; tempo(if (probe != null) probe!!.tempo(0.0).toFloat() else probeTempo) }) { sp?.release(); sp = null; bereit = false; if (schirm != null) oeffnen() }
    private var probeTempo = 1f
    private class Stand(val nr: Int, val l: List<List<Moment>>)
    private val verlauf = Verlauf({ videos.joinToString("|") { Momente.von(it.id).toString() } }, { Stand(nr, videos.map { Momente.von(it.id) }) }) { s -> anhalten(); videos.forEachIndexed { i, v -> if (Momente.von(v.id) != s.l[i]) Momente.setzen(v.id, s.l[i]) }; wahl = -1; if (s.nr != nr) video(s.nr) else stand() }

    init {
        setBackgroundColor(Stil.grund); isClickable = true; val v = c.spalte(); addView(v, rahmen())
        v.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(wort.apply { gravity = Gravity.CENTER }, lin(0, INHALT, 1f)); addView(verlauf.knoepfe(c))
            addView(c.text("Fertig", 16f, Stil.GOLD, 600).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } }) })
        kasten.addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER)); kasten.contentDescription = "Video, antippen spielt ab oder hält an"; kasten.setOnClickListener { if (laeuft) anhalten() else spielen(stelle) }
        kasten.addView(spielKnopf.apply { setImageResource(R.drawable.ic_play); imageTintList = android.content.res.ColorStateList.valueOf(Stil.TEXT); scaleType = ImageView.ScaleType.CENTER; background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x99000000.toInt()) } }, rahmen(dp(56), dp(56), Gravity.CENTER))
        v.addView(kasten, lin(VOLL, 0, 1f)); kasten.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> passen() }
        v.addView(band, lin(VOLL, dp(66)).apply { setMargins(dp(20), dp(10), dp(20), 0) }); v.addView(info.apply { gravity = Gravity.CENTER; minLines = 2; setPadding(dp(20), dp(6), dp(20), dp(4)) })
        v.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(12), 0)
            if (videos.size > 1) addView(c.symbol(R.drawable.ic_zurueck, "Voriges Video") { if (nr > 0) video(nr - 1) }) else addView(View(c), lin(dp(48), 1))
            addView(c.knopf("Moment markieren", true) { markieren() }, lin(0, INHALT, 1f).apply { setMargins(dp(8), 0, dp(8), 0) })
            if (videos.size > 1) addView(c.symbol(R.drawable.ic_vor, "Nächstes Video") { if (nr < videos.size - 1) video(nr + 1) }) else addView(View(c), lin(dp(48), 1)) })
        v.addView(unten.apply { minimumHeight = dp(176); setPadding(0, dp(6), 0, dp(6) + Rand.unten) })
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener { override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t); oeffnen() }; override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { anhalten(); sp?.release(); sp = null; bereit = false; schirm?.release(); schirm = null; return true }; override fun onSurfaceTextureUpdated(t: SurfaceTexture) {} }
        stand()
    }
    private fun passen() { val k = kasten; if (k.width > 0 && m.breite > 0 && m.hoehe > 0) { val q = m.breite.toFloat() / m.hoehe; val b = minOf(k.width.toFloat(), k.height * q); val lp = flaeche.layoutParams as LayoutParams; if (lp.width != b.toInt() || lp.height != (b / q).toInt()) { lp.width = b.toInt(); lp.height = (b / q).toInt(); flaeche.post { flaeche.requestLayout() } } } }
    private fun oeffnen() { if (schirm == null) return; val v = m; sp = MediaPlayer().apply { setSurface(schirm); setOnPreparedListener { if (v === m) { bereit = true; if (!lauf.bereit()) it.seekTo(stelle, MediaPlayer.SEEK_CLOSEST) } }; setOnSeekCompleteListener { if (laeuft) lauf.angekommen() }; setOnCompletionListener { lauf.durch() }
        setOnErrorListener { _, w, x -> bereit = false; if (!lauf.fehler(w, x)) { anhalten(); sp?.release(); sp = null; Meldung.zeigen(context.act, "Dieses Video lässt sich nicht öffnen.") }; true }; runCatching { setDataSource(context, v.uri); prepareAsync() } } }
    private fun video(i: Int) { anhalten(); nr = i; wahl = -1; stelle = 0; sp?.release(); sp = null; bereit = false; band.neu(); passen(); oeffnen(); stand() }

    private val momente get() = Momente.von(m.id)
    private fun setze(l: List<Moment>, w: Moment?) { Momente.setzen(m.id, l); wahl = if (w == null) -1 else momente.indexOfFirst { it.zeit == w.zeit }; verlauf.merken(); stand() }
    /** Wer beim Zusehen tippt, tippt immer etwas zu spät: das wird ausgeglichen. */
    private fun markieren() {
        if (probe != null || probeTempo != 1f) anhalten(); val z = (if (laeuft) (runCatching { sp?.currentPosition?.toLong() }.getOrNull() ?: stelle) - 250 else stelle).coerceIn(0, maxOf(0, m.dauer - 50))
        val nah = momente.indexOfFirst { Math.abs(it.zeit - z) < 350 }; if (nah >= 0) { wahl = nah; stand(); Meldung.zeigen(context.act, "Hier ist schon ein Moment.", ms = 1500); return }
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); val n = Moment(z); setze(momente + n, n)
    }
    private fun aendern(f: (Moment) -> Moment): Moment? { val a = momente.getOrNull(wahl) ?: return null; val n = f(a); if (n.zeit != a.zeit && momente.any { it !== a && it.zeit == n.zeit }) return a; setze(momente.filter { it !== a } + n, n); return n }
    private fun stand() {
        val c = context; val l = momente; val w = l.getOrNull(wahl); wort.text = if (videos.size > 1) "Video ${nr + 1} von ${videos.size}" else "Beste Momente"
        info.text = if (w != null) "Moment ${wahl + 1} von ${l.size} bei ${zehntel(w.zeit)}" + (if (w.drop) ", liegt auf dem Drop" else if (w.wo == AutoSchnitt.ANFANG) ", eröffnet den Film" else if (w.wo == AutoSchnitt.ENDE) ", beendet den Film" else "") else if (l.isEmpty()) "Spiel das Video ab und tippe, wenn etwas Gutes passiert. Das geht auch, während es läuft." else (if (l.size == 1) "1 Moment markiert" else "${l.size} Momente markiert") + ". Tippe einen goldenen Strich an, um ihn einzustellen."
        unten.removeAllViews(); band.invalidate(); if (w == null) { val v = vorschlaege; if (v != null && offene().isNotEmpty()) info.text = "Hohle Kreise sind Vorschläge von Piks. Tippe einen an, um ihn zu übernehmen."
            if (v == null) unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(10), dp(16), 0); addView(c.knopf(if (sucht) "Piks sucht …" else "Piks schlägt Stellen vor") { vorschlagen() }) }); return }
        unten.addView(c.chips(listOf("Wie es passt", "Normal", "Zeitlupe", "Kurz abbremsen"), w.art) { a -> aendern { it.copy(art = a) }?.let { vorspielen(it) } })
        unten.addView(LinearLayout(c).apply { setPadding(dp(10), 0, dp(10), 0); for ((t, d) in listOf("−1 s" to -1000L, "−0,1 s" to -100L, "+0,1 s" to 100L, "+1 s" to 1000L)) addView(c.text(t, 14f, Stil.GOLD, 500).apply { gravity = Gravity.CENTER; minHeight = dp(44); background = welle(); setOnClickListener { if (laeuft) anhalten(); aendern { it.copy(zeit = (it.zeit + d).coerceIn(0, maxOf(0, m.dauer - 50))) }?.let { hin(it.zeit) } } }, lin(0, INHALT, 1f)) })
        unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, dp(8), 0)
            // Anfang, Drop und Ende gibt es im Film je nur einmal: der alte Platz wird wieder frei
            addView(c.chips(listOf("Irgendwo", "Am Anfang", "Auf den Drop", "Am Ende"), if (w.drop) 2 else if (w.wo == AutoSchnitt.ANFANG) 1 else if (w.wo == AutoSchnitt.ENDE) 3 else 0) { k -> fun frei(x: Moment) = if (k == 2 && x.drop) x.copy(drop = false) else if (k == 1 && x.wo == AutoSchnitt.ANFANG || k == 3 && x.wo == AutoSchnitt.ENDE) x.copy(wo = 0) else x
                val a = momente.getOrNull(wahl); if (a != null) { if (k > 0) for (v in videos) if (v.id != m.id) { val l0 = Momente.von(v.id); val l1 = l0.map { frei(it) }; if (l1 != l0) Momente.setzen(v.id, l1) }
                    val n = a.copy(drop = k == 2, wo = if (k == 1) AutoSchnitt.ANFANG else if (k == 3) AutoSchnitt.ENDE else 0); setze(momente.filter { it !== a }.map { frei(it) } + n, n) } }, lin(0, INHALT, 1f)); addView(c.symbol(R.drawable.ic_muell, "Moment entfernen", Stil.MATT) { val a = momente.getOrNull(wahl); if (a != null) setze(momente.filter { it !== a }, null) }) })
    }
    // ---------- Vorschläge ----------
    private var vorschlaege: Map<Long, List<Long>>? = null; private var sucht = false
    private fun offene(): List<Long> = vorschlaege?.get(m.id)?.filter { z -> momente.none { Math.abs(it.zeit - z) < 350 } } ?: emptyList()
    /** Dieselbe Suche wie im Autoschnitt; was gefunden wird, ist nur ein Vorschlag und erst nach einem Tipp ein Moment */
    private fun vorschlagen() { if (sucht) return; sucht = true; stand(); val app = context.applicationContext; val l = videos
        Thread { val e = runCatching { Rechnet.mit("Piks sieht sich das Video an") { lf -> AutoQuellen.holen(app, l.map { Triple(it.id, 0L, it.dauer) }, l, l.map { emptyList() }, lf) { weg } } }
            haupt.post { sucht = false; if (weg) return@post; val q = e.getOrNull(); if (q == null) { android.util.Log.w("piks", "Vorschläge", e.exceptionOrNull()); Meldung.zeigen(context.act, "Dieses Video ließ sich nicht ansehen."); stand(); return@post }
                vorschlaege = l.indices.associate { i -> l[i].id to q[i].spitzen.indices.sortedByDescending { q[i].staerke[it] }.take(8).map { q[i].spitzen[it] }.sorted() }; val n = vorschlaege!!.values.sumOf { it.size }; android.util.Log.i("piks", "Vorschläge ${vorschlaege!!.values}"); if (n == 0) Meldung.zeigen(context.act, "Piks hat keine Stelle gefunden, die heraussticht.") else if (offene().isEmpty()) Meldung.zeigen(context.act, "In diesem Video ist nichts Neues dabei, aber in den anderen."); stand() } }.start() }
    private fun waehle(i: Int) { anhalten(); wahl = i; momente.getOrNull(i)?.let { hin(it.zeit) }; stand() }
    private fun hin(z: Long) { stelle = z; if (bereit) runCatching { sp?.seekTo(z, MediaPlayer.SEEK_CLOSEST) }; band.invalidate() }

    // ---------- Abspielen ----------
    private fun tempo(v: Float) { if (Math.abs(v - gang) < .05f) return; gang = v; runCatching { sp?.playbackParams = PlaybackParams().setSpeed(v).setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_MUTE) } }
    private fun spielen(ab: Long) { if (weg) return; laeuft = true; spielKnopf.visibility = GONE; lauf.los(if (ab >= m.dauer - 150) 0 else ab); haupt.removeCallbacks(takt); haupt.postDelayed(takt, 40); Wach.halten(this@MomentSeite, "spielt", true) }
    private fun anhalten() { val lief = laeuft; laeuft = false; einzeln = false; lauf.halt(); haupt.removeCallbacks(takt); probe = null; probeTempo = 1f; if (lief && bereit) runCatching { sp?.pause() }; spielKnopf.visibility = VISIBLE; Wach.halten(this@MomentSeite, "spielt", false) }
    /** So sieht der Moment im Film aus: zwei Sekunden Film rund um die Stelle */
    private fun vorspielen(w: Moment) { anhalten(); val r = if (w.art == AutoSchnitt.BREMSEN) Rampe(Rampe.MITTE, .5) else null; probeTempo = if (w.art == AutoSchnitt.ZEITLUPE) AutoSchnitt.LANGSAM else 1f
        val lang = 2000.0; val davor = if (r != null) r.video(.5) * lang else lang * .4 * probeTempo; probeVon = maxOf(0, w.zeit - davor.toLong()); probeBis = minOf(m.dauer, probeVon + (lang * (r?.mittel ?: probeTempo.toDouble())).toLong()); probe = r; probeAb = 0; einzeln = true; spielen(probeVon) }
    override fun pausieren() { if (laeuft) anhalten() }
    private var einzeln = false
    private val takt = object : Runnable { override fun run() { if (!laeuft) return; if (sp == null || !bereit || !lauf.laeuft()) { haupt.postDelayed(this, 30); return }
        val p = runCatching { sp!!.currentPosition.toLong() }.getOrDefault(stelle); if (lauf.ende || (einzeln && p >= probeBis)) { val z = momente.getOrNull(wahl)?.zeit; val e = einzeln; einzeln = false; anhalten(); hin(if (e && z != null) z else 0); return }
        stelle = p; if (einzeln) probe?.let { r -> tempo(r.tempo(r.film((p - probeVon) / 2000.0)).toFloat()) }; band.invalidate(); haupt.postDelayed(this, 30) } }

    override fun zurueck(): Boolean { anhalten(); context.act.schichtAb(this, true); fertig?.invoke(); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true; laeuft = false; haupt.removeCallbacks(takt); sp?.release(); sp = null; band.ende(); Wach.halten(this@MomentSeite, "spielt", false) }

    /** Das ganze Video als Bilderstreifen mit goldenen Strichen für die Momente. Tippen und Ziehen spult, ein Tipp auf einen Strich wählt ihn. */
    private inner class Band(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val r = RectF(); private var bilder = arrayOfNulls<Bitmap>(0); private var auftrag = 0; private var x0 = 0f; private var bewegt = false; private var sprung = 0L
        init { contentDescription = "Zeitleiste mit Momenten, ziehen spult" }
        fun neu() { auftrag++; bilder = arrayOfNulls(0); invalidate() }
        fun ende() { auftrag++ }
        private fun laden() { if (bilder.isNotEmpty() || width == 0) return; val n = maxOf(4, (width / dpf(44f)).toInt()); bilder = arrayOfNulls(n); val a = ++auftrag; val v = m; val app = context.applicationContext
            Thread { val q = MediaMetadataRetriever(); runCatching { q.setDataSource(app, v.uri); for (i in 0 until n) { if (a != auftrag) break; val b = q.getScaledFrameAtTime(v.dauer * 1000 * (2 * i + 1) / (2 * n), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160); haupt.post { if (a == auftrag && b != null) { bilder[i] = b; invalidate() } } } }; runCatching { q.release() } }.start() }
        private fun x(z: Long) = width * z.toFloat() / maxOf(1, m.dauer)
        override fun onDraw(cv: Canvas) { laden(); val o = dpf(12f); val u = height - dpf(4f); val b = width / maxOf(1, bilder.size).toFloat(); p.color = Stil.LINIE; cv.drawRect(0f, o, width.toFloat(), u, p); p.color = 0xFFFFFFFF.toInt()
            for ((i, q) in bilder.withIndex()) if (q != null) { cv.save(); cv.clipRect(b * i, o, b * (i + 1), u); val f = maxOf(b / q.width, (u - o) / q.height); val w = q.width * f; val h = q.height * f; val mx = b * (i + .5f); val my = (o + u) / 2; r.set(mx - w / 2, my - h / 2, mx + w / 2, my + h / 2); cv.drawBitmap(q, null, r, p); cv.restore() }
            p.color = 0x66000000; cv.drawRect(0f, o, width.toFloat(), u, p)
            for ((i, w) in momente.withIndex()) { val x = x(w.zeit).coerceIn(dpf(2f), width - dpf(2f)); val an = i == wahl; p.color = Stil.GOLD; val d = dpf(if (an) 2f else 1.2f); cv.drawRect(x - d, dpf(6f), x + d, u, p); cv.drawCircle(x, dpf(7f), dpf(if (an) 6.5f else 4.5f), p); if (w.drop) { p.color = Stil.grund; cv.drawCircle(x, dpf(7f), dpf(2f), p) } }
            p.style = Paint.Style.STROKE; p.strokeWidth = dpf(1.5f); p.color = Stil.GOLD; for (z in offene()) { val x = x(z).coerceIn(dpf(6f), width - dpf(6f)); cv.drawCircle(x, dpf(7f), dpf(5f), p); cv.drawLine(x, dpf(12f), x, dpf(20f), p) }; p.style = Paint.Style.FILL
            val x = x(stelle).coerceIn(dpf(1f), width - dpf(1f)); p.color = Stil.TEXT; cv.drawRect(x - dpf(1f), o - dpf(3f), x + dpf(1f), height.toFloat(), p) }
        override fun onTouchEvent(e: MotionEvent): Boolean { val z = (m.dauer * (e.x / width).coerceIn(0f, 1f)).toLong().coerceAtMost(maxOf(0, m.dauer - 50))
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { x0 = e.x; bewegt = false }
                MotionEvent.ACTION_MOVE -> { if (!bewegt && Math.abs(e.x - x0) < dpf(6f)) return true; if (!bewegt) { bewegt = true; parent.requestDisallowInterceptTouchEvent(true); if (laeuft) anhalten(); if (wahl >= 0) { wahl = -1; this@MomentSeite.stand() } }; stelle = z; val t = SystemClock.uptimeMillis(); if (bereit && t - sprung > 70) { sprung = t; runCatching { sp?.seekTo(z, MediaPlayer.SEEK_CLOSEST) } }; invalidate() }
                MotionEvent.ACTION_UP -> if (bewegt) hin(z) else { val i = momente.indices.minByOrNull { Math.abs(x(momente[it].zeit) - e.x) }; if (i != null && Math.abs(x(momente[i].zeit) - e.x) < dpf(16f)) waehle(i) else offene().minByOrNull { Math.abs(x(it) - e.x) }?.takeIf { Math.abs(x(it) - e.x) < dpf(16f) }?.let { t -> anhalten(); performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); val n = Moment(t); hin(t); setze(momente + n, n) } ?: run { val lief = laeuft; anhalten(); wahl = -1; this@MomentSeite.stand(); if (lief) spielen(z) else hin(z) } } }
            return true }
    }
}
