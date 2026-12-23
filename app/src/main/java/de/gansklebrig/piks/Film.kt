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
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.io.File

/** Rollbarer Bereich, der höchstens [grenze] Pixel hoch wird */
class Deckel(c: Context, private val grenze: Int) : ScrollView(c) {
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(grenze, MeasureSpec.AT_MOST))
}

/** Schieberegler mit Beschriftung; [tun] bekommt 0..1 und ob losgelassen wurde */
fun Context.schieber(titel: String, wert: Float, beschreibung: String, tun: (Float, Boolean, TextView) -> Unit): LinearLayout = spalte().apply {
    setPadding(dp(20), dp(6), dp(20), 0); val t = text(titel, 14.5f, Stil.MATT); addView(t)
    addView(SeekBar(context).apply { max = 1000; progress = (wert.coerceIn(0f, 1f) * 1000).toInt(); contentDescription = beschreibung
        progressTintList = android.content.res.ColorStateList.valueOf(Stil.GOLD); thumbTintList = progressTintList; progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Stil.MATT)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar, p: Int, ich: Boolean) { if (ich) tun(p / 1000f, false, t) }
            override fun onStartTrackingTouch(b: SeekBar) {}
            override fun onStopTrackingTouch(b: SeekBar) { tun(b.progress / 1000f, true, t) } }) }, lin(VOLL, dp(40)))
}

/**
 * Film schneiden: mehrere Videos und Fotos kürzen, ordnen, Musik darunterlegen und als einen Film speichern.
 * Die Vorschau spielt die Stücke nacheinander ab (ohne Übergänge); der fertige Film wird im Hintergrund gerechnet.
 */
class FilmSeite(c: Context, l: List<Medium>) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val plan = FilmPlan(); private var wahl = 0; private var teil = 0
    private val buehne = FrameLayout(c); private val kasten = FrameLayout(c); private val flaeche = TextureView(c); private val standbild = ImageView(c)
    private val streifen = LinearLayout(c); private val rolle = HorizontalScrollView(c); private val unten = c.spalte(); private val reiter = LinearLayout(c)
    private val sichern = c.text("Speichern", 16f, Stil.GOLD, 600); private val laenge = c.text("", 15f, Stil.MATT); private var info: TextView? = null
    private var schirm: Surface? = null; private var sp: MediaPlayer? = null; private var spClip: Clip? = null; private var bereit = false; private var amEnde = false
    private var mp: MediaPlayer? = null; private var spielt = false; private var stueckStart = 0L; private var rechnet = false
    private val spielKnopf = ImageView(c)
    private val jetzt get() = plan.clips.getOrNull(wahl)
    private val arbeit: (Arbeit.Stand) -> Unit = { s -> if (rechnet) { if (s.laeuft) { val t = if (s.anteil >= 0) "${(s.anteil * 100).toInt()} %" else "…"; if (sichern.text != t) sichern.text = t } else { rechnet = false; sichern.text = "Speichern"; context.act.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (!s.fehler) zu() } } }

    init {
        l.filter { it.art != AUDIO && it.datei == null }.sortedBy { it.datum }.take(MAX).forEach { plan.clips += Clip(it) }
        plan.format = if (plan.clips.count { it.m.hoehe > it.m.breite } * 2 > plan.clips.size) 1 else 0
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0)
            addView(c.text("Abbrechen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } })
            addView(laenge.apply { gravity = Gravity.CENTER }, lin(0, INHALT, 1f)); addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { speichern() } }) })
        s.addView(buehne, lin(VOLL, 0, 1f)); buehne.addView(kasten, rahmen(dp(10), dp(10), Gravity.CENTER)); kasten.setBackgroundColor(0xFF000000.toInt()); kasten.clipChildren = true
        kasten.addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER)); kasten.addView(standbild.apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(0xFF000000.toInt()) }, rahmen())
        kasten.addView(spielKnopf.apply { setImageResource(R.drawable.ic_play); imageTintList = android.content.res.ColorStateList.valueOf(Stil.TEXT); scaleType = ImageView.ScaleType.CENTER; background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x99000000.toInt()) } }, rahmen(dp(56), dp(56), Gravity.CENTER))
        buehne.contentDescription = "Film-Vorschau, antippen spielt ab oder hält an"; buehne.setOnClickListener { if (spielt) halt() else spielen() }
        buehne.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> passen() }
        s.addView(rolle.apply { isHorizontalScrollBarEnabled = false; addView(streifen.apply { setPadding(dp(14), dp(8), dp(14), dp(4)) }) })
        s.addView(Deckel(c, (resources.displayMetrics.heightPixels * .36f).toInt()).apply { addView(unten) }); s.addView(View(c).apply { setBackgroundColor(Stil.LINIE) }, lin(VOLL, 1)); s.addView(reiter.apply { setPadding(dp(4), dp(4), dp(4), dp(4) + Rand.unten) })
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t); zeige() }
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { spWeg(); schirm?.release(); schirm = null; return true }
            override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
        }
        streifenNeu(); zeigeTeil(0)
        if (!Einst.an(c, "tipp_film", false)) { Einst.setze(c, "tipp_film", true); haupt.postDelayed({ if (isAttachedToWindow) Meldung.zeigen(c.act, "Tippe ein Stück an und zieh an den goldenen Griffen, um es zu kürzen.", ms = 7000) }, 600) }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Arbeit.hoerer += arbeit }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); Arbeit.hoerer -= arbeit; haupt.removeCallbacks(takt); haupt.removeCallbacks(hoerEnde); spWeg(); mp?.release(); mp = null; context.act.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    private fun spWeg() { sp?.release(); sp = null; spClip = null; bereit = false }

    // ---------- Vorschau ----------
    private fun passen() {
        val b = buehne.width - dp(24); val h = buehne.height - dp(12); if (b <= 0 || h <= 0) return
        val v = plan.verhaeltnis; val w = minOf(b.toFloat(), h * v); val lp = kasten.layoutParams as LayoutParams
        if (lp.width != w.toInt() || lp.height != (w / v).toInt()) { lp.width = w.toInt(); lp.height = (w / v).toInt(); kasten.post { kasten.requestLayout(); stueckPassen() } } else stueckPassen()
    }
    private fun stueckPassen() {
        val k = jetzt ?: return; val kw = (kasten.layoutParams as LayoutParams).width; val kh = (kasten.layoutParams as LayoutParams).height; if (kw <= 0 || k.m.breite <= 0 || k.m.hoehe <= 0) return
        val v = k.m.breite.toFloat() / k.m.hoehe; val nah = Math.abs(Math.log((v / plan.verhaeltnis).toDouble())) < .13; val w = if (plan.fuellen || nah) maxOf(kw.toFloat(), kh * v) else minOf(kw.toFloat(), kh * v)
        val lp = flaeche.layoutParams as LayoutParams; if (lp.width != w.toInt() || lp.height != (w / v).toInt()) { lp.width = w.toInt(); lp.height = (w / v).toInt(); flaeche.requestLayout() }
        standbild.scaleType = if (plan.fuellen || nah) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
    }
    /** Zeigt das gewählte Stück als Standbild, Videos an der Stelle [ms] */
    private fun zeige(ms: Long = -1) {
        val k = jetzt ?: return; stueckPassen()
        if (k.video) lade(k) { sp?.seekTo(if (ms >= 0) ms else k.von, MediaPlayer.SEEK_CLOSEST) }
        else { standbild.visibility = VISIBLE; standbild.tag = k; val m = k.m; Vorschau.irgendeine(m)?.let { standbild.setImageBitmap(it.bild) }
            Lager.io.execute { val b = runCatching { Vorschau.lesen(m, 1000) }.getOrNull(); haupt.post { if (standbild.tag === k && b != null) standbild.setImageBitmap(b) } } }
    }
    private fun lade(k: Clip, danach: () -> Unit) {
        if (spClip === k && bereit) { standbild.visibility = GONE; danach(); return }
        spWeg(); val s = schirm ?: return; spClip = k; amEnde = false
        standbild.tag = k; Vorschau.irgendeine(k.m)?.let { standbild.setImageBitmap(it.bild); standbild.visibility = VISIBLE }
        sp = MediaPlayer().apply { setSurface(s); setVolume(plan.tonLaut, plan.tonLaut)
            setOnPreparedListener { if (spClip === k) { bereit = true; danach() } }; setOnSeekCompleteListener { if (spClip === k) standbild.visibility = GONE }
            setOnCompletionListener { if (spClip === k) amEnde = true }; setOnErrorListener { _, _, _ -> if (spClip === k) amEnde = true; true }
            runCatching { setDataSource(context, k.m.uri); prepareAsync() }.onFailure { amEnde = true } }
    }
    private fun vorher(i: Int) = plan.clips.take(i).sumOf { it.dauer }
    private fun spielen() {
        if (plan.clips.isEmpty() || rechnet) return; haupt.removeCallbacks(hoerEnde); mp?.release(); mp = null
        spielt = true; spielKnopf.visibility = GONE; context.act.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        plan.musik?.let { m -> val ab = plan.musikAb + vorher(wahl); if (ab < m.dauer - 300) mp = runCatching { MediaPlayer().apply { setDataSource(context, m.uri); prepare(); seekTo(ab, MediaPlayer.SEEK_CLOSEST); setVolume(plan.musikLaut, plan.musikLaut); start() } }.getOrNull() }
        stueckStarten()
    }
    private fun stueckStarten() {
        val k = jetzt ?: return halt(); markieren(); stueckPassen(); stueckStart = SystemClock.uptimeMillis(); haupt.removeCallbacks(takt)
        if (k.video) lade(k) { if (spielt && spClip === k) { sp?.let { it.setVolume(plan.tonLaut, plan.tonLaut); it.seekTo(k.von, MediaPlayer.SEEK_CLOSEST); it.start() }; stueckStart = SystemClock.uptimeMillis() } } else zeige()
        haupt.postDelayed(takt, 80)
    }
    private val takt = object : Runnable { override fun run() {
        if (!spielt) return; val k = jetzt ?: return halt(); val seit = SystemClock.uptimeMillis() - stueckStart
        val fertig = if (k.video) amEnde || (bereit && (sp?.currentPosition ?: 0) >= k.bis - 40 && seit > 150) || seit > k.dauer + 2500 else seit >= k.dauer
        if (!fertig) { haupt.postDelayed(this, 40); return }
        if (wahl + 1 < plan.clips.size) { runCatching { sp?.pause() }; wahl++; zeigeTeil(teil); stueckStarten() } else { halt(); wahl = 0; markieren(); zeige(); zeigeTeil(teil) }
    } }
    private fun halt() {
        spielt = false; haupt.removeCallbacks(takt); runCatching { sp?.takeIf { bereit }?.pause() }; mp?.release(); mp = null; spielKnopf.visibility = VISIBLE
        if (!rechnet) context.act.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private val hoerEnde = Runnable { if (!spielt) { mp?.release(); mp = null } }
    private fun reinhoeren() { val m = plan.musik ?: return; if (spielt) return; haupt.removeCallbacks(hoerEnde); mp?.release()
        mp = runCatching { MediaPlayer().apply { setDataSource(context, m.uri); prepare(); seekTo(plan.musikAb, MediaPlayer.SEEK_CLOSEST); setVolume(plan.musikLaut, plan.musikLaut); start() } }.getOrNull(); haupt.postDelayed(hoerEnde, 5000) }

    // ---------- Stücke ----------
    private fun sek(ms: Long) = if (ms < 10_000) String.format(java.util.Locale.GERMAN, "%.1f s", ms / 1000f) else dauer(ms)
    private fun streifenNeu() {
        val c = context; streifen.removeAllViews(); if (wahl >= plan.clips.size) wahl = maxOf(0, plan.clips.size - 1)
        plan.clips.forEachIndexed { i, k -> streifen.addView(Stueck(c, k, i), lin(dp(72), dp(72)).apply { marginEnd = dp(6) }) }
        streifen.addView(c.symbol(R.drawable.ic_plus, "Stück hinzufügen", Stil.GOLD) { dazu() }.apply { background = android.graphics.drawable.GradientDrawable().apply { setStroke(dp(1), Stil.GOLD_DUNKEL) } }, lin(dp(72), dp(72)))
        markieren()
    }
    private fun markieren() {
        for (i in 0 until streifen.childCount) streifen.getChildAt(i).invalidate()
        laenge.text = if (plan.clips.isEmpty()) "Film" else "Film, " + sek(plan.dauer)
        streifen.getChildAt(wahl)?.let { v -> rolle.post { rolle.smoothScrollTo(v.left - (rolle.width - v.width) / 2, 0) } }
    }
    private fun dazu() { if (spielt) halt(); val a = context.act; if (plan.clips.size >= MAX) { Meldung.zeigen(a, "Mehr als $MAX Stücke passen nicht in einen Film."); return }
        a.schichtAuf(RasterSeite(context, "Stück hinzufügen", { Lager.alle }, RasterSeite.WAHL).also { s -> s.gewaehlt = { m -> a.schichtAb(s, true); plan.clips.add(minOf(wahl + 1, plan.clips.size), Clip(m)); wahl = minOf(wahl + 1, plan.clips.size - 1); streifenNeu(); zeige(); zeigeTeil(teil) } }) }
    private fun schieben(d: Int) { val i = wahl; val j = i + d; if (j !in plan.clips.indices) return; if (spielt) halt(); val k = plan.clips.removeAt(i); plan.clips.add(j, k); wahl = j; streifenNeu(); zeigeTeil(teil) }
    private fun entfernen() { if (plan.clips.size <= 1) { Meldung.zeigen(context.act, "Ein Stück muss bleiben."); return }; if (spielt) halt(); plan.clips.removeAt(wahl); spWeg(); streifenNeu(); zeige(); zeigeTeil(teil) }
    private inner class Stueck(c: Context, val k: Clip, val nr: Int) : View(c) {
        private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        init { contentDescription = "Stück ${nr + 1}, " + if (k.video) "Video" else "Foto"; setOnClickListener { if (spielt) halt(); wahl = plan.clips.indexOf(k).coerceAtLeast(0); markieren(); zeige(); zeigeTeil(teil) } }
        override fun onDraw(cv: Canvas) {
            val an = plan.clips.getOrNull(wahl) === k; val e = Vorschau.hole(k.m, width) ?: run { Vorschau.bitte(k.m, width, ::invalidate); Vorschau.irgendeine(k.m) }; val z = Rect(0, 0, width, height); p.style = Paint.Style.FILL; p.alpha = 255
            if (e == null) { p.color = Stil.GOLD_TON; cv.drawRect(z, p) } else { val b = e.bild; val s = minOf(b.width, b.height); cv.drawBitmap(b, Rect((b.width - s) / 2, (b.height - s) / 2, (b.width + s) / 2, (b.height + s) / 2), z, p) }
            p.color = 0xA6000000.toInt(); cv.drawRect(0f, height - dpf(22f), width.toFloat(), height.toFloat(), p)
            p.color = if (an) Stil.GOLD else Stil.TEXT; p.typeface = Stil.schrift(context, 500); p.textSize = dpf(12.5f); p.textAlign = Paint.Align.CENTER; cv.drawText((if (k.video) "▸ " else "") + sek(k.dauer), width / 2f, height - dpf(7f), p)
            if (an) { p.style = Paint.Style.STROKE; p.strokeWidth = dpf(2.5f); p.color = Stil.GOLD; cv.drawRect(dpf(1.25f), dpf(1.25f), width - dpf(1.25f), height - dpf(1.25f), p) }
        }
    }

    // ---------- Werkzeuge ----------
    private fun zeigeTeil(t: Int) {
        teil = t; val c = context; reiter.removeAllViews(); unten.removeAllViews(); info = null
        fun r(n: Int, res: Int, w: String) = reiter.addView(c.symbolText(res, w, if (teil == n) Stil.GOLD else Stil.TEXT) { zeigeTeil(n) }, lin(0, INHALT, 1f))
        r(0, R.drawable.ic_schere, "Schnitt"); r(1, R.drawable.ic_ton, "Musik"); r(2, R.drawable.ic_schneiden, "Format")
        when (t) { 0 -> schnitt(); 1 -> musik(); 2 -> format() }
    }
    private fun infoText() { val k = jetzt ?: return; info?.text = "Stück ${wahl + 1} von ${plan.clips.size}: " + if (k.video) "${dauer(k.von)} bis ${dauer(k.bis)}, Länge ${sek(k.dauer)}" else "Foto, steht ${sek(k.dauer)}" }
    private fun schnitt() {
        val c = context; val k = jetzt ?: return
        info = c.text("", 15f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(8), dp(12), dp(6)) }; unten.addView(info); infoText()
        if (k.video) unten.addView(Spanne(c, k), lin(VOLL, dp(64)).apply { setMargins(dp(18), 0, dp(18), 0) })
        else unten.addView(c.chips(STAND.map { sek(it) }, STAND.indexOfFirst { it >= k.bis }.coerceAtLeast(0)) { k.bis = STAND[it]; infoText(); markieren() })
        unten.addView(LinearLayout(c).apply { setPadding(dp(4), dp(8), dp(4), dp(6))
            addView(c.symbolText(R.drawable.ic_zurueck, "Früher") { schieben(-1) }, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_vor, "Später") { schieben(1) }, lin(0, INHALT, 1f))
            addView(c.symbolText(R.drawable.ic_plus, "Hinzufügen") { dazu() }, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_muell, "Entfernen") { entfernen() }, lin(0, INHALT, 1f)) })
    }
    private fun musik() {
        val c = context; val a = c.act; val mu = plan.musik
        unten.addView(c.zeile(R.drawable.ic_ton, mu?.name?.substringBeforeLast('.') ?: "Musik wählen", if (mu == null) "Aus der Musik auf dem Handy" else "Antippen wählt ein anderes Stück", if (mu == null) "" else dauer(mu.dauer)) {
            if (spielt) halt(); a.mitAudio { a.schichtAuf(MusikWahl(c) { m -> plan.musik = m; plan.musikAb = 0; zeigeTeil(1); reinhoeren() }) } })
        if (mu != null) {
            unten.addView(c.schieber("Musik beginnt bei ${dauer(plan.musikAb)}", plan.musikAb.toFloat() / maxOf(1, mu.dauer), "Anfang der Musik") { v, los, t -> plan.musikAb = (v * maxOf(0, mu.dauer - 2000)).toLong(); t.text = "Musik beginnt bei ${dauer(plan.musikAb)}"; if (los) { reinhoeren(); hinweis() } })
            unten.addView(c.schieber("Lautstärke der Musik", plan.musikLaut, "Lautstärke der Musik") { v, _, _ -> plan.musikLaut = v; runCatching { mp?.setVolume(v, v) } })
        }
        if (plan.clips.any { it.video }) unten.addView(c.schieber("Originalton der Videos", plan.tonLaut, "Originalton der Videos") { v, _, _ -> plan.tonLaut = v; runCatching { sp?.setVolume(v, v) } })
        if (mu != null) {
            unten.addView(c.schalter("Musik am Ende ausblenden", "", plan.ausblenden) { plan.ausblenden = it })
            notiz = c.text("", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(2), dp(20), dp(6)) }; unten.addView(notiz); hinweis()
            if (plan.clips.any { !it.video }) unten.addView(c.zeile(R.drawable.ic_auto, "Fotos auf die Musik verteilen", "Der Film endet dann mit der Musik") { verteilen() })
            unten.addView(c.zeile(R.drawable.ic_zu, "Ohne Musik") { haupt.removeCallbacks(hoerEnde); if (!spielt) { mp?.release(); mp = null }; plan.musik = null; zeigeTeil(1) })
        }
    }
    private var notiz: TextView? = null
    private fun hinweis() { val mu = plan.musik ?: return; val rest = mu.dauer - plan.musikAb; notiz?.text = if (rest < plan.dauer - 500) "Die Musik reicht für ${dauer(rest)}, der Film dauert ${dauer(plan.dauer)}. Danach bleibt es still." else "Die Musik reicht für den ganzen Film." }
    private fun verteilen() {
        val mu = plan.musik ?: return; val fotos = plan.clips.filter { !it.video }; if (fotos.isEmpty()) return
        val je = ((mu.dauer - plan.musikAb - plan.clips.filter { it.video }.sumOf { it.dauer }) / fotos.size).coerceIn(1500, 10000); fotos.forEach { it.von = 0; it.bis = je }
        markieren(); hinweis(); Meldung.zeigen(context.act, "Jedes Foto steht jetzt ${sek(je)}.")
    }
    private fun format() {
        val c = context
        unten.addView(c.chips(listOf("Quer 16:9", "Hoch 9:16", "Quadrat"), plan.format) { plan.format = it; passen() }.apply { setPadding(0, dp(4), 0, 0) })
        unten.addView(c.chips(listOf("Einpassen", "Füllen"), if (plan.fuellen) 1 else 0) { plan.fuellen = it == 1; stueckPassen() })
        unten.addView(c.chips(listOf("Weich überblenden", "Harter Schnitt"), if (plan.weich) 0 else 1) { plan.weich = it == 0 })
        unten.addView(c.text("Eingepasste Stücke bekommen einen weichen Hintergrund aus dem eigenen Bild. Die Vorschau zeigt Schnitt und Ton, Übergänge erst der fertige Film.", 13f, Stil.MATT).apply { setPadding(dp(20), dp(6), dp(20), dp(10)) })
    }
    /** Goldene Griffe für Anfang und Ende eines Videostücks */
    private inner class Spanne(c: Context, val k: Clip) : View(c) {
        private val bilder = arrayOfNulls<Bitmap>(8); private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val z = RectF(); private var griff = 0; private var sprung = 0L; private val lang = maxOf(1L, k.m.dauer)
        init { contentDescription = "Anfang und Ende des Stücks"; val m = k.m
            Lager.io.execute { val r = MediaMetadataRetriever(); try { r.setDataSource(c, m.uri); for (i in bilder.indices) { bilder[i] = r.getScaledFrameAtTime(m.dauer * 1000 * i / bilder.size, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160); postInvalidate() } } catch (_: Exception) {} finally { r.release() } } }
        private val g get() = dpf(16f)
        override fun onLayout(a: Boolean, l: Int, t: Int, r: Int, b: Int) { systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t)) }
        private fun x(ms: Long) = g + ms.toFloat() / lang * (width - 2 * g)
        override fun onDraw(cv: Canvas) {
            val o = dpf(6f); val u = height - dpf(6f); val b = (width - 2 * g) / bilder.size; p.style = Paint.Style.FILL
            for ((i, q) in bilder.withIndex()) { z.set(g + i * b, o, g + (i + 1) * b, u); p.color = Stil.RAHMEN; cv.drawRect(z, p); if (q != null) { val v = z.width() / z.height(); val w = minOf(q.width.toFloat(), q.height * v); val h = w / v; cv.drawBitmap(q, Rect(((q.width - w) / 2).toInt(), ((q.height - h) / 2).toInt(), ((q.width + w) / 2).toInt(), ((q.height + h) / 2).toInt()), z, p) } }
            val a = x(k.von); val e = x(k.bis); p.color = 0xB3000000.toInt(); cv.drawRect(g, o, a, u, p); cv.drawRect(e, o, width - g, u, p)
            p.color = Stil.GOLD; cv.drawRect(a - g, o - dpf(2f), a, u + dpf(2f), p); cv.drawRect(e, o - dpf(2f), e + g, u + dpf(2f), p); cv.drawRect(a, o - dpf(2f), e, o, p); cv.drawRect(a, u, e, u + dpf(2f), p)
            p.color = 0xFF0B0B0B.toInt(); for (q in floatArrayOf(a - g / 2, e + g / 2)) cv.drawRect(q - dpf(1f), height / 2f - dpf(9f), q + dpf(1f), height / 2f + dpf(9f), p)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val t = (((e.x - g) / (width - 2 * g)).coerceIn(0f, 1f) * lang).toLong(); val min = minOf(500L, lang / 2)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { if (spielt) halt(); parent?.requestDisallowInterceptTouchEvent(true); griff = if (Math.abs(e.x - (x(k.von) - g / 2)) <= Math.abs(e.x - (x(k.bis) + g / 2))) 1 else 2 }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { springe(true); griff = 0; markieren(); hinweis(); return true }
            }
            if (griff == 1) k.von = minOf(t, k.bis - min).coerceAtLeast(0) else if (griff == 2) k.bis = maxOf(t, k.von + min).coerceAtMost(lang)
            springe(false); infoText(); invalidate(); return true
        }
        private fun springe(sicher: Boolean) { val n = SystemClock.uptimeMillis(); if (bereit && spClip === k && (sicher || n - sprung > 70)) { sprung = n; sp?.seekTo(if (griff == 2) k.bis else k.von, MediaPlayer.SEEK_CLOSEST) } }
    }

    // ---------- Speichern ----------
    private fun speichern() {
        val a = context.act; if (rechnet) return; if (plan.clips.isEmpty()) return
        if (Arbeit.laeuft) { Meldung.zeigen(a, "Piks ist gerade noch mit etwas anderem beschäftigt. Bitte kurz warten."); return }
        halt(); spWeg(); val p = plan.kopie(); val app = a.applicationContext; a.notizRecht()
        rechnet = Arbeit.start(a, "Film wird gerechnet", Arbeit.MEDIEN) { melde, ab ->
            val f = File(app.cacheDir, "film.mp4")
            try { FilmBau.schreiben(app, p, f, ab, melde); val z = System.currentTimeMillis(); Neu.video(app, f, "Film_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(z), z); "Film gespeichert, er steht ganz oben in der Galerie" }
            catch (e: InterruptedException) { throw e } catch (e: Arbeit.Grund) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Film", e); throw Arbeit.Grund("Der Film ließ sich nicht rechnen.") } finally { f.delete() }
        }
        if (rechnet) { sichern.text = "0 %"; a.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); Meldung.zeigen(a, "Der Film wird gerechnet. Das dauert etwa so lange, wie er ist, und läuft auch weiter, wenn du Piks verlässt.", ms = 7000) }
    }
    private fun zu() = context.act.schichtAb(this, true)
    override fun zurueck(): Boolean {
        if (rechnet) Blatt(context).titel("Der Film wird noch gerechnet", "Du kannst die Seite schließen, er wird trotzdem fertig.").zeile(R.drawable.ic_haken, "Im Hintergrund weiterrechnen") { zu() }.zeile(R.drawable.ic_zu, "Abbrechen, keinen Film speichern", farbe = Stil.WARN) { Arbeit.abbrechen() }.zeigen()
        else Blatt(context).titel("Film verwerfen?", "Deine Bilder und Videos bleiben unverändert.").knoepfe("Verwerfen", "Weiter schneiden") { zu() }.zeigen()
        return true
    }
    companion object { const val MAX = 80; private val STAND = listOf(2000L, 3500L, 5000L, 8000L) }
}

/** Ein Musikstück vom Handy aussuchen */
class MusikWahl(c: Context, private val tun: (Medium) -> Unit) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private var liste = Lager.audio; private val leer = c.text("Keine Musik auf dem Handy gefunden.\nLege Musikdateien in den Ordner „Music“.", 15f, Stil.MATT)
    private val anpasser = object : BaseAdapter() { override fun getCount() = liste.size; override fun getItem(i: Int) = liste[i]; override fun getItemId(i: Int) = liste[i].id
        override fun getView(i: Int, alt: View?, p: ViewGroup): View { val m = liste[i]; val v = alt as? LinearLayout ?: context.zeile(R.drawable.ic_ton, "x", "x", "x"); v.findViewWithTag<TextView>("t").apply { text = m.name.substringBeforeLast('.'); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }; v.findViewWithTag<TextView>("z").text = Ordner.schoen(m.pfad.trimEnd('/').substringAfterLast('/')); v.findViewWithTag<TextView>("r").text = dauer(m.dauer); return v } }
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(4), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.titel("Musik wählen", 23f)) })
        val feld = Blatt.eingabefeld(c, "", "Suchen"); if (Lager.audio.size > 12) s.addView(feld, lin().apply { setMargins(dp(20), 0, dp(20), dp(4)) })
        feld.addTextChangedListener(object : TextWatcher { override fun afterTextChanged(e: Editable?) { val w = e.toString().trim(); liste = if (w.isEmpty()) Lager.audio else Lager.audio.filter { it.name.contains(w, true) || it.pfad.contains(w, true) }; anpasser.notifyDataSetChanged() }
            override fun beforeTextChanged(a: CharSequence?, b: Int, c2: Int, d: Int) {}; override fun onTextChanged(a: CharSequence?, b: Int, c2: Int, d: Int) {} })
        val k = FrameLayout(c); k.addView(ListView(c).apply { adapter = anpasser; divider = null; selector = android.graphics.drawable.ColorDrawable(0x22C9A24A); setPadding(0, 0, 0, Rand.unten); clipToPadding = false; setOnItemClickListener { _, _, i, _ -> val m = liste[i]; zurueck(); tun(m) } }, rahmen())
        k.addView(leer.apply { gravity = Gravity.CENTER; visibility = if (Lager.audio.isEmpty()) VISIBLE else GONE }, rahmen(INHALT, INHALT, Gravity.CENTER)); s.addView(k, lin(VOLL, 0, 1f))
    }
    override fun zurueck(): Boolean { context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); context.act.schichtAb(this, true); return true }
}
