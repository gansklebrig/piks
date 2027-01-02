package de.gansklebrig.piks

import org.json.JSONArray
import org.json.JSONObject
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

/** Hält die Hörprobe mit Klicks: Musik und Klick kommen aus demselben Tonstrom, liegen also auf die Abtastung genau zueinander. */
private class Klick(val c: Context, val plan: FilmPlan, val abMs: Long, val stand: (Long) -> Unit, val fertig: () -> Unit) {
    @Volatile private var halt = false
    fun stopp() { halt = true }
    fun start() { Thread {
        var at: android.media.AudioTrack? = null
        try {
            val rate = FilmTon.RATE; val t = plan.takt!!; val m = plan.musik!!; val a = plan.musikAbUs + abMs * 1000; val n = 16L * rate; val o = java.io.ByteArrayOutputStream((n * 4).toInt()); FilmTon.lesen(c, m.uri, a, n, o, true) { halt }; val p = java.nio.ByteBuffer.wrap(o.toByteArray()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer(); val d = ShortArray(p.remaining()); p.get(d); for (i in d.indices) d[i] = (d[i] * .55f).toInt().toShort()
            fun klick(us: Long, hz: Double, laut: Float, lang: Double) { val s = (us - a) * rate / 1_000_000; for (i in 0 until (lang * rate).toInt()) { val q = s + i; if (q < 0 || q >= n) continue; val v = Math.sin(2 * Math.PI * hz * i / rate) * Math.exp(-i / (lang * rate / 5)) * 32000 * laut; for (k in 0..1) { val z = (q * 2 + k).toInt(); d[z] = (d[z] + v).toInt().coerceIn(-32768, 32767).toShort() } } }
            var i = t.naechster(a / 1e6); val ende = (a + 16_000_000) / 1e6; while (t.zeit(i) < ende) { klick(Math.round(t.zeit(i) * 1e6), if (t.istEins(i)) 1760.0 else 1175.0, if (t.istEins(i)) .5f else .3f, .03); i++ }
            for (g in plan.grenzen()) klick(plan.musikAbUs + g, 2637.0, .7f, .12)   // Schnitte klingen heller und länger
            if (halt) return@Thread
            val f = android.media.AudioFormat.Builder().setSampleRate(rate).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO).setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).build(); val groesse = android.media.AudioTrack.getMinBufferSize(rate, f.channelMask, f.encoding) * 2
            val tr = android.media.AudioTrack(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build(), f, groesse, android.media.AudioTrack.MODE_STREAM, android.media.AudioManager.AUDIO_SESSION_ID_GENERATE); at = tr; tr.play()
            var k = 0; while (k < d.size && !halt) { val w = tr.write(d, k, minOf(2048, d.size - k)); if (w <= 0) break; k += w; val ms = abMs + tr.playbackHeadPosition * 1000L / rate; haupt.post { if (!halt) stand(ms) } }
        } catch (_: InterruptedException) {} catch (e: Exception) { android.util.Log.w("piks", "Klick", e) } finally { runCatching { at?.pause(); at?.flush(); at?.release() }; haupt.post { if (!halt) fertig() } }
    }.start() }
}

/**
 * Film schneiden: mehrere Videos und Fotos kürzen, ordnen, betiteln, Musik darunterlegen – auf Wunsch genau im Takt – und als einen Film speichern.
 * Die Vorschau spielt die Stücke nacheinander ab und deutet Übergänge und Effekte an; „Genau ansehen“ rechnet sie wie im Film. Der fertige Film wird im Hintergrund gerechnet. Alles bleibt als Entwurf erhalten.
 */
class FilmSeite(c: Context, l: List<Medium>, entwurf: Entwurf? = null, stuecke: List<Clip>? = null, auto: Boolean = false, /** nur ein Feld im geteilten Bild: kein eigener Entwurf, das Ergebnis geht an [uebernehmen] */ feld: FilmPlan? = null, private val uebernehmen: ((FilmPlan) -> Unit)? = null) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val plan = entwurf?.let { FilmPlan.lies(c, it.plan) } ?: feld?.kopie() ?: FilmPlan(); private var wahl = 0; private var teil = 0
    // Einstellungen des Autoschnitts; stehen hier oben, weil ein Profil sie schon beim Anlegen setzt
    private var autoStil = AutoSchnitt.TREIBEND; private var autoSek = 30; private var autoZahl = 0; private var autoTon = -1f; private var autoLupe = 1; private var autoDrop = true; private var autoVorlage: Vorlage? = null; private var autoLaeuft = false; private var autoAnfang = 0; private var autoEnde = 0; private var autoTitel = ""; private var autoFein = false; /** immer so lang wie das Lied */ private var autoGanz = false; /** Kommt der Ton aus einem Video: 0 = nicht zu sehen, 1 = ab und zu, 2 = oft */ private var autoSelbst = 1; /** Vielfaches der üblichen Schnittlänge */ private var autoAbstand = 1.0; /** jede Aufnahme mindestens einmal */ private var autoJede = auto && l.size > VIELE
    /** der gespeicherte Text, auch wenn beim Öffnen gerade etwas fehlt */ private val rohtext = entwurf?.plan
    @Volatile private var entwurfId = entwurf?.id ?: 0L; private val neuer = entwurf == null; private var name = entwurf?.name ?: "Film vom ${Tag.tagLang(System.currentTimeMillis())}"; private val anfang: String; private var gemerkt: String; private var weg = false
    private val buehne = FrameLayout(c); private val kasten = FrameLayout(c); private val flaeche = TextureView(c); private val standbild = ImageView(c)
    private val streifen = LinearLayout(c); private val rolle = HorizontalScrollView(c); private val unten = c.spalte(); private val reiter = LinearLayout(c)
    private val sichern = c.text(if (uebernehmen != null) "Übernehmen" else "Speichern", 16f, Stil.GOLD, 600); private val laenge = c.text("", 15f, Stil.MATT); private var info: TextView? = null
    private class Abspieler(val k: Clip) { val sp = MediaPlayer(); var bereit = false; var amEnde = false; var danach: (() -> Unit)? = null }
    private var schirm: Surface? = null; private var ab: Abspieler? = null; private var vor: Abspieler? = null
    private var mp: MediaPlayer? = null; private var spielt = false; private var stueckStart = 0L; private var filmStart = 0L; private var rechnet = false; private var auftrag = 0
    private var klick: Klick? = null; private var huelle: Takt.Companion.Huelle? = null; private var hoertZu = false; private var taktBild: TaktBild? = null; private var fein = false; private var marke = -1L
    private val verlauf = Verlauf({ plan.json() }, { plan.kopie() }, { !(plan.imTakt && plan.takt == null) }) { p -> stellen(p) }; private var finger = false
    /** Kurz nach einer Änderung festhalten, nie mitten im Ziehen */
    private val merker = object : Runnable { override fun run() { if (weg) return; if (finger) haupt.postDelayed(this, 250) else verlauf.merken() } }
    private fun merkenBald() { haupt.removeCallbacks(merker); haupt.postDelayed(merker, 300) }
    override fun dispatchTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) { MotionEvent.ACTION_DOWN -> finger = true; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { finger = false; merkenBald() } }; return super.dispatchTouchEvent(e) }
    private fun stellen(p: FilmPlan) { probeAb = true; if (spielt) halt(); klickAus(); val alt = plan.musik; plan.nimm(p); lookZeigen(); if (plan.musik !== alt) { huelle = null; drops = emptyList(); autoAus() }; wahl = wahl.coerceIn(0, maxOf(0, plan.clips.size - 1)); spWeg(); streifenNeu(); passen(); zeige(); zeigeTeil(teil) ; if (plan.angleich && plan.farben.isEmpty()) angleichen() }
    private val spielKnopf = ImageView(c); private val schimmer = View(c)
    private val titelBild = object : View(c) { override fun onDraw(cv: Canvas) { val t = jetzt?.titel ?: return; val i = wahl; val seit = (SystemClock.uptimeMillis() - stueckStart) * 1000; t.malen(cv, width, height, if (spielt) t.deckkraft(seit, plan.laenge(i) * 1000) else 1f, if (spielt && t.takt) t.sichtbar(seit, plan.schlaege(i), plan.laenge(i) / 1000.0) else -1) } }
    /** Was in den Rändern mitläuft, in der schnellen Vorschau als stehendes Bild */
    private inner class BalkenBild(c: Context) : View(c) { private val bilder = HashMap<Long, Bitmap?>(); private val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        fun neu() = invalidate()
        override fun onDraw(cv: Canvas) { val i = wahl; val k = jetzt ?: return; if (plan.balken != 2 || plan.fuellen || width == 0) return; val f = Balken.flaechen(plan, i, width, height) ?: return
            for ((s, o) in f.withIndex()) { val m = Balken.wahl(plan, i, s)?.first ?: continue; if (m.id !in bilder) { bilder[m.id] = null; Lager.io.execute { val b = runCatching { Vorschau.lesen(m, 480) }.getOrNull(); haupt.post { bilder[m.id] = b; invalidate() } } }
                p.color = 0xFF000000.toInt(); val r = android.graphics.RectF(o[0].toFloat(), o[1].toFloat(), (o[0] + o[2]).toFloat(), (o[1] + o[3]).toFloat()); cv.drawRect(r, p); val b = bilder[m.id] ?: continue; val z = maxOf(r.width() / b.width, r.height() / b.height); cv.save(); cv.clipRect(r); cv.drawBitmap(b, null, android.graphics.RectF(r.centerX() - b.width * z / 2, r.centerY() - b.height * z / 2, r.centerX() + b.width * z / 2, r.centerY() + b.height * z / 2), p); cv.restore() } } }
    private val balkenBild = BalkenBild(c)
    /** Kam schon beim Öffnen etwas aus dem Tresor? Dann bleibt auch der Entwurf verschlüsselt, wenn man es wieder herausnimmt und verwirft */
    private var geheimGewesen = false
    private val jetzt get() = plan.clips.getOrNull(wahl)
    private val arbeit: (Arbeit.Stand) -> Unit = { s -> if (rechnet && s.nr == auftrag) { if (s.laeuft) { val t = if (s.anteil >= 0) "${(s.anteil * 100).toInt()} %" else "…"; if (sichern.text != t) sichern.text = t } else { rechnet = false; sichern.text = "Speichern"; Wach.halten(this@FilmSeite, "rechnet", false); if (!s.fehler) zu() } } }
    /** Alle paar Augenblicke merken – so geht nichts verloren, auch wenn das Handy ausgeht */
    private val mitschrift = object : Runnable { override fun run() { if (weg) return; if (!spielt) entwurfMerken(); haupt.postDelayed(this, 1500) } }

    init {
        if (entwurf == null && feld == null) { l.filter { it.art != AUDIO && it.datei == null }.sortedBy { it.datum }.take(MAX).forEach { plan.clips += Clip(it) }; stuecke?.let { plan.clips += it.take(MAX) }; if (auto && l.size > MAX) plan.quellen = l.filter { it.art != AUDIO && it.datei == null }.take(MATERIAL).map { Triple(it.id, 0L, if (it.art == VIDEO) it.dauer else 3500L) }; if (!auto && l.size > MAX) post { Meldung.zeigen(c.act, "In einen Film passen $MAX Stücke, die ersten sind drin. Der Autoschnitt kann aus noch mehr Aufnahmen wählen.", ms = 7000) }; plan.ueber = Wirkung.WEICH; plan.format = if (plan.clips.count { it.m.hoehe > it.m.breite } * 2 > plan.clips.size) 1 else if (plan.clips.count { it.m.hoehe > 0 && it.m.breite > 2.1 * it.m.hoehe } * 2 > plan.clips.size) 5 else 0 }
        if (feld == null) (if (entwurf == null) Profile.neu(c)?.also { werteSetzen(it); folgeSetzen(it, true) } else Profile.von(c, plan.profil))?.let { autoSetzen(it) }
        if (autoJede) autoGanz = true
        anfang = plan.json(); gemerkt = anfang; verlauf.anfang(); geheimGewesen = plan.geheim
        entwurf?.let { e -> runCatching { val j = org.json.JSONObject(e.plan); val fehlt = (j.optJSONArray("c")?.length() ?: 0) - plan.clips.size; val lied = j.has("mu") && plan.musik == null
            if (fehlt > 0 || lied) post { Meldung.zeigen(c.act, listOfNotNull(if (fehlt > 0) (if (fehlt == 1) "Eine Aufnahme" else "$fehlt Aufnahmen") else null, if (lied) "das Lied" else null).joinToString(" und ").replaceFirstChar { it.uppercase() } + (if (fehlt + (if (lied) 1 else 0) == 1) " ist" else " sind") + " gerade nicht auf dem Handy.", ms = 5000) } } }
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0)
            addView(c.text("Schließen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } })
            addView(laenge.apply { gravity = Gravity.CENTER; maxLines = 1 }, lin(0, INHALT, 1f)); addView(verlauf.knoepfe(c)); addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { speichern() } }) })
        s.addView(buehne, lin(VOLL, 0, 1f)); buehne.addView(kasten, rahmen(dp(10), dp(10), Gravity.CENTER)); kasten.setBackgroundColor(0xFF000000.toInt()); kasten.clipChildren = true
        kasten.addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER)); kasten.addView(standbild.apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(0xFF000000.toInt()) }, rahmen()); kasten.addView(balkenBild, rahmen()); kasten.addView(schimmer, rahmen()); kasten.addView(titelBild, rahmen())
        kasten.addView(spielKnopf.apply { setImageResource(R.drawable.ic_play); imageTintList = android.content.res.ColorStateList.valueOf(Stil.TEXT); scaleType = ImageView.ScaleType.CENTER; background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x99000000.toInt()) } }, rahmen(dp(56), dp(56), Gravity.CENTER))
        buehne.contentDescription = "Film-Vorschau, antippen spielt ab oder hält an"; buehne.setOnClickListener { if (spielt) halt() else spielen() }
        buehne.setOnTouchListener { _, e -> if (!ausAn) false else { zoomGriff.onTouchEvent(e); zieher.onTouchEvent(e); if (e.actionMasked == MotionEvent.ACTION_UP) merkenBald(); true } }
        buehne.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> passen() }
        s.addView(rolle.apply { isHorizontalScrollBarEnabled = false; addView(streifen.apply { setPadding(dp(14), dp(8), dp(14), dp(4)) }) })
        s.addView(Deckel(c, (resources.displayMetrics.heightPixels * .4f).toInt()).apply { addView(unten) }); s.addView(View(c).apply { setBackgroundColor(Stil.LINIE) }, lin(VOLL, 1)); s.addView(reiter.apply { setPadding(dp(4), dp(4), dp(4), dp(4) + Rand.unten) })
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t); lookZeigen(); zeige() }
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { spWeg(); schirm?.release(); schirm = null; return true }
            override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
        }
        streifenNeu(); zeigeTeil(0)
        if (auto) haupt.postDelayed({ if (isAttachedToWindow) autoBlatt() }, 350) else if (stuecke != null) schnipselHinweis(stuecke.size)
        else if (!Einst.an(c, "tipp_film", false)) { Einst.setze(c, "tipp_film", true); haupt.postDelayed({ if (isAttachedToWindow) Meldung.zeigen(c.act, "Goldene Griffe kürzen ein Stück. Halten und ziehen ordnet die Stücke um.", ms = 7000) }, 600) }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Arbeit.hoerer += arbeit; haupt.postDelayed(mitschrift, 1500) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); folge.weg(); if (!weg) entwurfMerken(); weg = true; if (plan.geheim || geheimGewesen) context.cacheDir.listFiles { f -> f.name.startsWith("probe") }?.forEach { it.delete() }; probeAb = true; Arbeit.hoerer -= arbeit; haupt.removeCallbacks(takt); haupt.removeCallbacks(hoerEnde); haupt.removeCallbacks(mitschrift); haupt.removeCallbacks(merker); haupt.removeCallbacks(rollen); klickAus(); spWeg(); mp?.release(); mp = null; Wach.weg(this) }

    // ---------- Entwurf ----------
    private fun entwurfMerken() { if (uebernehmen != null) return; val j = plan.json(); if (j == gemerkt) return; val g = plan.geheim; val k = if (g) Tresor.schluesselFuerEntwurf() ?: return else null; gemerkt = j; val n = name; Lager.io.execute { val id = Entwuerfe.merken(entwurfId, n, j, k); entwurfId = id } }

    // ---------- Vorschau ----------
    private fun passen() {
        val b = buehne.width - dp(24); val h = buehne.height - dp(12); if (b <= 0 || h <= 0) return
        val v = plan.verhaeltnis; val w = minOf(b.toFloat(), h * v); val lp = kasten.layoutParams as LayoutParams
        if (lp.width != w.toInt() || lp.height != (w / v).toInt()) { lp.width = w.toInt(); lp.height = (w / v).toInt(); kasten.post { kasten.requestLayout(); stueckPassen() } } else stueckPassen()
    }
    private fun stueckPassen() {
        val k = jetzt ?: return; val kw = (kasten.layoutParams as LayoutParams).width; val kh = (kasten.layoutParams as LayoutParams).height; if (kw <= 0 || k.m.breite <= 0 || k.m.hoehe <= 0) return
        val v = k.m.breite.toFloat() / k.m.hoehe; val nah = k.m.id == Clip.TAFEL || Math.abs(Math.log((v / plan.verhaeltnis).toDouble())) < .13; val w = if (plan.fuellen || nah) maxOf(kw.toFloat(), kh * v) else minOf(kw.toFloat(), kh * v)
        val lp = flaeche.layoutParams as LayoutParams; if (lp.width != w.toInt() || lp.height != (w / v).toInt()) { lp.width = w.toInt(); lp.height = (w / v).toInt(); flaeche.requestLayout() }
        val sl = standbild.layoutParams as LayoutParams; if (sl.width != w.toInt() || sl.height != (w / v).toInt() || sl.gravity != Gravity.CENTER) { sl.width = w.toInt(); sl.height = (w / v).toInt(); sl.gravity = Gravity.CENTER; standbild.requestLayout() }
        val f = plan.farbe(k); val fm = f?.let { android.graphics.ColorMatrixColorFilter(floatArrayOf(it[0], 0f, 0f, 0f, 0f, 0f, it[1], 0f, 0f, 0f, 0f, 0f, it[2], 0f, 0f, 0f, 0f, 0f, 1f, 0f)) }; standbild.colorFilter = fm; flaeche.setLayerPaint(if (fm == null) null else Paint().apply { colorFilter = fm }); if (!spielt) andeuten(0.0)
        standbild.scaleType = ImageView.ScaleType.CENTER_CROP; titelBild.invalidate(); titelBild.post { knopfPlatz() }
    }
    /** Zeigt das gewählte Stück als Standbild, Videos an der Stelle [ms] */
    private fun zeige(ms: Long = -1) {
        val k = jetzt ?: return; stueckPassen()
        if (k.video) { val z = if (ms >= 0) ms else plan.quelle(wahl).first; lade(k, z) { it.seekTo(z, MediaPlayer.SEEK_CLOSEST) } }
        else { standbild.visibility = VISIBLE; standbild.tag = k; val m = k.m; Vorschau.irgendeine(m)?.let { standbild.setImageBitmap(it.bild) }
            Lager.io.execute { val b = runCatching { Vorschau.lesen(m, 1000) }.getOrNull(); haupt.post { if (standbild.tag === k && b != null) standbild.setImageBitmap(b) } } }
    }
    private fun weg(a: Abspieler?) { runCatching { a?.sp?.setSurface(null) }; Laut.weg(a?.sp); a?.sp?.release() }
    /** ein Feld der Videocollage: Die Musik gehört dann der Collage */ private val fern get() = uebernehmen != null
    /** wie laut der Originalton dieses Stücks ist */
    private fun klang(k: Clip) = if (k.normal && !plan.zumTon(k)) plan.tonLaut * k.laut else 0f
    /** wie laut der durchlaufende Ton an diesem Stück ist */
    private fun hauptLaut(k: Clip? = jetzt) = plan.musikLaut * (k?.haupt ?: 1f)
    private fun klangNeu() { ab?.let { Laut.setzen(it.sp, klang(it.k)) }; vor?.let { Laut.setzen(it.sp, klang(it.k)) } }
    private fun spWeg() { weg(ab); weg(vor); ab = null; vor = null }
    private fun oeffnen(k: Clip, ms: Long, mitBild: Boolean): Abspieler { val a = Abspieler(k); a.sp.apply { if (mitBild) setSurface(schirm); Laut.setzen(this, klang(k))
        setOnPreparedListener { a.bereit = true; if (a.danach == null) runCatching { it.seekTo(ms, MediaPlayer.SEEK_CLOSEST) }; a.danach?.invoke() }; setOnSeekCompleteListener { if (ab === a) standbild.visibility = GONE }
        setOnCompletionListener { a.amEnde = true }; setOnErrorListener { _, _, _ -> a.bereit = false; a.amEnde = true; true }; runCatching { setDataSource(context, k.m.uri); prepareAsync() }.onFailure { a.amEnde = true } }; return a }
    private fun lade(k: Clip, ms: Long, danach: (MediaPlayer) -> Unit) {
        val a = ab; if (a != null && a.k === k && a.bereit) { standbild.visibility = GONE; danach(a.sp); return }
        val v = vor; if (v != null && v.k === k && v.bereit && schirm != null) { vor = null; weg(ab); ab = v; val gut = runCatching { v.sp.setSurface(schirm) }.isSuccess; if (gut) { standbild.visibility = GONE; danach(v.sp); return } }
        spWeg(); if (schirm == null) return; standbild.tag = k; Vorschau.irgendeine(k.m)?.let { standbild.setImageBitmap(it.bild); standbild.visibility = VISIBLE }
        val n = oeffnen(k, ms, true); ab = n; n.danach = { if (ab === n) danach(n.sp) }
    }
    /** Wo im Film sind wir? Im Takt gibt die Musik die Zeit vor. */
    private fun filmzeit(): Long { val m = mp; if (plan.getaktet && m != null) { val p = runCatching { if (m.isPlaying) m.currentPosition.toLong() else -1 }.getOrDefault(-1); if (p >= 0) return p - plan.musikAbUs / 1000 }; return SystemClock.uptimeMillis() - filmStart }
    /** Ohne Takt gibt das Bild die Zeit vor: Die Musik wartet, wenn ein Stück noch lädt, genau wie sie später im Film liegt */
    private val folge = Begleiter(c); /** spielt die Tonleiste mit */ private val bandSpiel = BandSpieler(c.applicationContext); private var leiste: TonLeiste? = null; /** im Reiter „Musik“ steht die Tonleiste */ private var bandAn = false; private var tonNr = -1; private var tonMarke = 0L; private var tonKopie: TonClip? = null
    private fun musikMit(k: Clip, seit: Long) { val m = plan.musik ?: return; val g = plan.grenzen(); val im = g[wahl] / 1000 + if (k.video && ab?.bereit != true) 0L else seit; folge.mit(Musik(m, plan.musikAbUs / 1000, laut = hauptLaut(k), zu = 0), im, g.last() / 1000) }
    private fun spielen() {
        if (plan.clips.isEmpty() || rechnet) return; klickAus(); haupt.removeCallbacks(hoerEnde); mp?.release(); mp = null
        spielt = true; spielKnopf.visibility = GONE; Wach.halten(this@FilmSeite, "spielt", true); val vorher = plan.grenzen()[wahl] / 1000
        if (plan.getaktet) plan.musik?.let { m -> val a = plan.musikAbUs / 1000 + vorher; if (a < m.dauer - 300) mp = runCatching { MediaPlayer().apply { setDataSource(context, m.uri); prepare(); seekTo(a, MediaPlayer.SEEK_CLOSEST); setVolume(plan.musikLaut, plan.musikLaut); start() } }.getOrNull() }
        filmStart = SystemClock.uptimeMillis() - vorher; stueckStarten()
    }
    private fun stueckStarten() {
        val k = jetzt ?: return halt(); markieren(); stueckPassen(); hauptLaut(k).let { v -> runCatching { mp?.setVolume(v, v) } }; stueckStart = SystemClock.uptimeMillis(); folge.neuesStueck(); haupt.removeCallbacks(takt); val gr = plan.grenzen(); val wk = plan.wirkung(wahl, gr); stehtAb = (gr[wahl + 1] - gr[wahl] - plan.standUs(wahl, gr[wahl + 1] - gr[wahl])) / 1e6; steht = false; wirk = wk.takeIf { it.ein > 0 || it.aus > 0 || it.fx != 0 }; andeuten(0.0)
        if (k.video) { val z = plan.quelle(wahl).first; val schon = vor?.k === k; lade(k, z) { s -> if (spielt && ab?.k === k) { Laut.setzen(s, klang(k)); if (!schon) s.seekTo(z, MediaPlayer.SEEK_CLOSEST); gang = 0f; gehen(s, rampe(wahl)?.tempo(0.0)?.toFloat() ?: k.tempo); s.start(); stueckStart = SystemClock.uptimeMillis() } } } else zeige()
        // das nächste Video schon öffnen, damit der Wechsel sofort sitzt
        plan.clips.getOrNull(wahl + 1)?.let { n -> if (n.video && n !== k && vor?.k !== n) { weg(vor); vor = oeffnen(n, plan.quelle(wahl + 1).first, false) } }
        haupt.postDelayed(takt, 30)
    }
    // Übergänge und Effekte in der Vorschau: dieselbe Rechnung wie im Film, nur ohne Unschärfe und ohne Blick auf das vorige Stück
    private var wirk: Wirkung.Stueck? = null; private var stehtAb = 0.0; private var steht = false; private val lage1 = Lage(); private val lage2 = Lage()
    /** Wo liegt das Bild des gewählten Stücks [t] s nach seinem Anfang? Dieselbe Rechnung wie im Film. */
    private fun ort(t: Double): DoubleArray? { val k = jetzt ?: return null; if (!k.bewegt) return null; val lp = flaeche.layoutParams as LayoutParams; val kp = kasten.layoutParams as LayoutParams; if (lp.width <= 0 || kp.width <= 0) return null; return Ausschnitt.bei(k.zoom, k.zx, k.zy, k.fahrt, t * 1000 / maxOf(1L, plan.laenge(wahl)), lp.width.toDouble(), lp.height.toDouble(), kp.width.toDouble(), kp.height.toDouble()) }
    private fun andeuten(t: Double) {
        val w = wirk; val l = if (w == null || !spielt) null else Wirkung.bei(w, t, lage1, lage2)
        val o = ort(t); val kb = (kasten.layoutParams as LayoutParams).width; val kh = (kasten.layoutParams as LayoutParams).height
        for (v in listOf<View>(flaeche, standbild)) { val z = ((l?.zoom ?: 1.0) * (o?.get(0) ?: 1.0)).toFloat(); if (v.scaleX != z) { v.scaleX = z; v.scaleY = z }; v.translationX = ((l?.x ?: 0.0) * kb + (o?.get(1) ?: 0.0) * kb / 2).toFloat(); v.translationY = (-(l?.y ?: 0.0) * kh - (o?.get(2) ?: 0.0) * kh / 2).toFloat(); v.rotation = Math.toDegrees(-(l?.winkel ?: 0.0)).toFloat() }
        val dunkel = if (l == null) 0.0 else if (l.deck < 1) (1 - l.deck) * .8 else 1 - l.hell; schimmer.setBackgroundColor(if (l == null) 0 else if (l.weiss > dunkel) ((l.weiss * 255).toInt() shl 24) or 0xFFFBF2 else (dunkel * 255).toInt() shl 24)
    }
    private var gang = 0f
    private fun gehen(s: MediaPlayer, v: Float) { if (Math.abs(v - gang) < .06f) return; gang = v; runCatching { s.playbackParams = android.media.PlaybackParams().setSpeed(v).setAudioFallbackMode(android.media.PlaybackParams.AUDIO_FALLBACK_MODE_MUTE) } }
    private fun rampe(i: Int) = plan.clips.getOrNull(i)?.let { it.rampe(if (plan.getaktet) it.schlaege else 0) }
    private val takt = object : Runnable { override fun run() {
        if (!spielt) return; val k = jetzt ?: return halt(); val seit = SystemClock.uptimeMillis() - stueckStart; val a = ab; if (!plan.getaktet) musikMit(k, seit); val filmT = if (plan.getaktet) filmzeit() else plan.grenzen()[wahl] / 1000 + if (k.video && a?.bereit != true) 0L else seit; if (plan.tonband.isNotEmpty() && !fern) bandSpiel.mit(plan.tonband, filmT); tonMarke = filmT; leiste?.laufen(filmT)
        if (!steht && k.rampe != 0 && a != null && a.bereit && !a.amEnde) rampe(wahl)?.let { r -> gehen(a.sp, r.tempo(seit / maxOf(1.0, plan.laenge(wahl).toDouble())).toFloat()) }
        val hier = if (plan.getaktet) (filmzeit() - plan.grenzen()[wahl] / 1000) / 1000.0 else seit / 1000.0; if (wirk != null || k.fahrt != 0) andeuten(maxOf(0.0, hier)); if (!steht && k.video && hier >= stehtAb && plan.fxVon(wahl) and Wirkung.STAND != 0) { steht = true; runCatching { a?.sp?.pause() } }
        if (k.titel != null) titelBild.invalidate(); if (plan.getaktet) taktBild?.let { it.stelle = filmzeit(); it.mitlaufen() }
        val fertig = if (plan.getaktet) filmzeit() >= plan.grenzen()[wahl + 1] / 1000 - 8 else if (k.video) (a?.amEnde == true) || (steht && seit >= k.frei) || (a?.bereit == true && a.sp.currentPosition >= plan.quelle(wahl).second - 40 && seit > 150) || seit > k.frei + 2500 else seit >= k.frei
        if (!fertig) { haupt.postDelayed(this, if (plan.getaktet || wirk != null || k.fahrt != 0) 12 else 40); return }
        if (wahl + 1 < plan.clips.size) { runCatching { ab?.sp?.pause() }; wahl++; if (teil == 0 || (teil == 4 && nurEins)) zeigeTeil(teil); stueckStarten() } else { halt(); wahl = 0; markieren(); zeige(); if (teil == 0 || teil == 3 || (teil == 4 && nurEins)) zeigeTeil(teil) }   // nur neu bauen, was am Stück hängt: sonst geht ein Tipp in diesem Augenblick verloren
    } }
    private fun halt() {
        spielt = false; wirk = null; andeuten(0.0); haupt.removeCallbacks(takt); runCatching { ab?.takeIf { it.bereit }?.sp?.pause() }; mp?.release(); mp = null; folge.weg(); bandSpiel.weg(); spielKnopf.visibility = VISIBLE; titelBild.invalidate()
        Wach.halten(this@FilmSeite, "spielt", false)
    }
    override fun pausieren() { if (spielt) halt(); runCatching { klopfer?.pause() }; Wach.halten(this, "klopfen/spielt", false); klickAus(); haupt.removeCallbacks(hoerEnde); mp?.release(); mp = null }
    private val hoerEnde = Runnable { if (!spielt) { mp?.release(); mp = null } }
    private fun reinhoeren() { val m = plan.musik ?: return; if (spielt) return; klickAus(); haupt.removeCallbacks(hoerEnde); mp?.release()
        mp = runCatching { MediaPlayer().apply { setDataSource(context, m.uri); prepare(); seekTo(plan.musikAbUs / 1000, MediaPlayer.SEEK_CLOSEST); setVolume(plan.musikLaut, plan.musikLaut); start() } }.getOrNull(); haupt.postDelayed(hoerEnde, 5000) }

    // ---------- Stücke ----------
    private fun sek(ms: Long) = if (ms < 10_000) String.format(java.util.Locale.GERMAN, "%.1f s", ms / 1000f) else dauer(ms)
    private fun streifenNeu() {
        val c = context; streifen.removeAllViews(); if (wahl >= plan.clips.size) wahl = maxOf(0, plan.clips.size - 1)
        plan.clips.forEachIndexed { i, k -> streifen.addView(Stueck(c, k, i), lin(dp(72), dp(72)).apply { marginEnd = dp(6) }) }
        streifen.addView(c.symbol(R.drawable.ic_plus, "Stück hinzufügen", Stil.GOLD) { mehrDazu() }.apply { background = android.graphics.drawable.GradientDrawable().apply { setStroke(dp(1), Stil.GOLD_DUNKEL) } }, lin(dp(72), dp(72)))
        markieren()
    }
    /** Steht Text in der Mitte, macht der Abspielknopf ihm Platz */
    private fun knopfPlatz() { spielKnopf.translationY = if (jetzt?.titel?.lage == 1) maxOf(0f, titelBild.height / 2f - dpf(34f)) else 0f }
    private fun markieren() { plan.zumTonSetzen(); merkenBald()
        for (i in 0 until streifen.childCount) streifen.getChildAt(i).invalidate()
        laenge.text = if (plan.clips.isEmpty()) "Film" else "Film, " + sek(plan.dauer)
        streifen.getChildAt(wahl)?.let { v -> rolle.post { rolle.smoothScrollTo(v.left - (rolle.width - v.width) / 2, 0) } }; taktBild?.invalidate(); balkenBild.invalidate(); titelBild.invalidate(); titelBild.post { knopfPlatz() }
    }
    private fun waehle(i: Int) { if (spielt) halt(); wahl = i.coerceIn(0, maxOf(0, plan.clips.size - 1)); markieren(); zeige(); zeigeTeil(teil) }
    private fun rein(k: Clip, stelle: Int) { val i = stelle.coerceIn(0, plan.clips.size); plan.clips.add(i, k); if (plan.getaktet) k.schlaege = plan.clips.getOrNull(if (i > 0) i - 1 else i + 1)?.schlaege ?: 4; wahl = i; streifenNeu(); zeige(); zeigeTeil(teil) }
    // Medien des Films: was in den Stücken steckt und was der Autoschnitt zur Verfügung hat
    private fun zutaten(): List<Zutat> { val n = plan.clips.groupingBy { it.herkunft.id }.eachCount(); return (autoQuellen().map { it.first } + n.keys).distinct().filter { it != Clip.TAFEL }.mapNotNull { id -> (plan.clips.firstOrNull { it.herkunft.id == id }?.herkunft ?: Tresor.medium(id))?.let { Zutat(it, n[id] ?: 0) } } }
    private fun medien() { if (autoLaeuft) { Meldung.zeigen(context.act, "Der Autoschnitt läuft noch. Gleich geht es weiter."); return }; if (spielt) halt(); MedienBlatt.zeigen(context, zutaten(), { mehrDazu() }, { m -> plan.clips.indexOfFirst { it.herkunft.id == m.id }.let { if (it >= 0) waehle(it) } }) { m -> medienWeg(m) } }
    private fun mehrDazu() { if (autoLaeuft) return; if (spielt) halt(); val a = context.act; val frei = MAX - plan.clips.size; if (frei <= 0) { Meldung.zeigen(a, "Mehr als $MAX Stücke passen nicht in einen Film."); return }
        MedienBlatt.waehlen(context, frei, plan.geheim) { l -> val auto = plan.quellen.isNotEmpty() && plan.musik != null; val b = Blatt(context).titel(if (l.size == 1) "Wohin damit?" else "Wohin mit den ${l.size}?")
            if (!auto && wahl >= plan.clips.size - 1) alleRein(l, plan.clips.size) else { if (auto) b.zeile(R.drawable.ic_auto, "Alles neu schneiden", "Der Autoschnitt nimmt die neuen Aufnahmen mit auf") { verlauf.merken(); val da = plan.quellen.map { it.first }.toHashSet(); plan.quellen = plan.quellen + l.filter { it.id !in da }.map { Triple(it.id, 0L, if (it.art == VIDEO) it.dauer else 3500L) }; neuSchneiden() }
                b.zeile(R.drawable.ic_vor, "Ans Ende", "Alles andere bleibt, wie es ist") { alleRein(l, plan.clips.size) }; if (wahl < plan.clips.size - 1) b.zeile(R.drawable.ic_plus, "Hinter Stück ${wahl + 1}") { alleRein(l, wahl + 1) }; b.zeigen() } } }
    private fun alleRein(l: List<Medium>, stelle: Int) { val i = stelle.coerceIn(0, plan.clips.size); val s = plan.clips.getOrNull(if (i > 0) i - 1 else 0)?.schlaege ?: 4; val per = plan.takt?.let { 60000 / it.bpm }
        val neu = l.map { m -> Clip(m).also { k -> if (plan.tonVideo != null) k.laut = 0f; if (plan.getaktet) { k.schlaege = s; if (k.video && per != null) while (k.schlaege > 1 && k.schlaege * per > m.dauer) k.schlaege /= 2 } } }; plan.clips.addAll(i, neu); wahl = i; streifenNeu(); passen(); zeige(); zeigeTeil(teil); angleichen(); Meldung.zeigen(context.act, if (l.size == 1) "Hinzugefügt" else "${l.size} hinzugefügt", ms = 1800) }
    private fun medienWeg(m: Medium): Boolean { val a = context.act; if (plan.clips.none { it.herkunft.id != m.id && it.herkunft.id != Clip.TAFEL }) { Meldung.zeigen(a, "Eine Aufnahme muss im Film bleiben. Füge erst eine andere hinzu."); return false }
        verlauf.merken(); if (spielt) halt(); val vorn = plan.clips.take(wahl).count { it.herkunft.id == m.id }; if (plan.clips.any { it.herkunft.id == m.id && it.drop }) plan.dropWeg(); plan.quellen = plan.quellen.filter { it.first != m.id }; plan.clips.removeAll { it.herkunft.id == m.id }; wahl = (wahl - vorn).coerceIn(0, plan.clips.size - 1); spWeg(); streifenNeu(); passen(); zeige(); zeigeTeil(teil)
        val auto = plan.quellen.isNotEmpty() && plan.musik != null; Meldung.zeigen(a, "Entfernt. Der Pfeil oben holt es zurück.", if (auto) "Neu schneiden" else null, 7000) { neuSchneiden() }; return true }
    private fun schnipselHinweis(n: Int) = haupt.postDelayed({ if (isAttachedToWindow && plan.musik == null) Meldung.zeigen(context.act, if (n == 1) "Ein Schnipsel. Dazu passt noch Musik." else "$n Schnipsel. Musik dazu? Genau auf den Beat oder frei darunter.", "Im Takt", 9000, "Frei" to { zeigeTeil(1); musikWaehlen() }) { zeigeTeil(3); musikWaehlen { taktAn() } } }, 500)
    private fun cuts() { val k = jetzt ?: return; if (spielt) halt(); spWeg(); val a = context.act; val (v, b) = if (plan.getaktet) plan.quelle(wahl) else k.von to k.bis
        a.schichtAuf(CutSeite(context, k.m, v, b) { l -> val i = plan.clips.indexOf(k); if (i < 0) return@CutSeite; val frei = MAX - plan.clips.size + 1; val neu = l.take(frei).mapIndexed { j, t -> k.kopie().also { it.von = t.von; it.bis = t.bis; if (j > 0) { it.titel = null; it.drop = false; if (it.ueber > 0) it.ueber = Wirkung.HART } } }; plan.clips.removeAt(i); plan.clips.addAll(i, neu); if (plan.getaktet) neu.forEach { it.schlaege = plan.geschnitten(it) }; wahl = i; streifenNeu(); zeige(); zeigeTeil(teil); if (l.size > frei) Meldung.zeigen(a, "Mehr als $MAX Stücke passen nicht in einen Film.") else if (neu.size > 1) schnipselHinweis(neu.size) }) }
    private fun schieben(d: Int) { val i = wahl; val j = i + d; if (j !in plan.clips.indices) return; if (spielt) halt(); val k = plan.clips.removeAt(i); plan.clips.add(j, k); wahl = j; streifenNeu(); zeigeTeil(teil) }
    private fun entfernen() { if (plan.clips.size <= 1) { Meldung.zeigen(context.act, "Ein Stück muss bleiben."); return }; if (spielt) halt(); if (plan.clips[wahl].drop) plan.dropWeg(); plan.clips.removeAt(wahl); spWeg(); streifenNeu(); zeige(); zeigeTeil(teil) }
    // Umordnen: halten hebt ein Stück an, die anderen machen Platz; erst beim Loslassen wird umsortiert
    private var zieht: Stueck? = null; private var roh = 0f; private var griffX = 0f; private var von0 = 0; private var ziel = 0
    private val rollen = object : Runnable { override fun run() { if (zieht == null) return; val o = IntArray(2); rolle.getLocationOnScreen(o); val x = roh - o[0]; val d = if (x < dpf(56f)) -dp(7) else if (x > rolle.width - dpf(56f)) dp(7) else 0; if (d != 0) { rolle.scrollBy(d, 0); ziehen() }; haupt.postDelayed(this, 16) } }
    private fun imStreifen(): Float { val o = IntArray(2); streifen.getLocationOnScreen(o); return roh - o[0] }
    private fun anheben(v: Stueck) { if (spielt) halt(); klickAus(); zieht = v; von0 = plan.clips.indexOf(v.k); ziel = von0; griffX = imStreifen() - v.left; rolle.requestDisallowInterceptTouchEvent(true); streifen.requestDisallowInterceptTouchEvent(true); v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); v.translationZ = dpf(8f); v.animate().scaleX(1.1f).scaleY(1.1f).setDuration(120).start(); haupt.postDelayed(rollen, 16) }
    private fun ziehen() { val v = zieht ?: return; val x = imStreifen(); v.translationX = x - griffX - v.left; val schritt = dp(78); val n = ((v.left + v.translationX + v.width / 2f - dp(14)) / schritt).toInt().coerceIn(0, plan.clips.size - 1); if (n == ziel) return; ziel = n; v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        for (i in plan.clips.indices) if (i != von0) streifen.getChildAt(i).animate().translationX(if (i in (von0 + 1)..ziel) -schritt.toFloat() else if (i in ziel until von0) schritt.toFloat() else 0f).setDuration(140).start() }
    private fun ablegen(gilt: Boolean) { val v = zieht ?: return; zieht = null; haupt.removeCallbacks(rollen); v.isPressed = false; val x = rolle.scrollX; if (gilt && ziel != von0) { val k = plan.clips.removeAt(von0); plan.clips.add(ziel, k); wahl = ziel } else wahl = von0
        streifenNeu(); rolle.scrollTo(x, 0); zeige(); zeigeTeil(teil) }
    private inner class Stueck(c: Context, val k: Clip, val nr: Int) : View(c) {
        private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        init { contentDescription = "Stück ${nr + 1}, " + if (k.m.id == Clip.TAFEL) "Titelkarte" else if (k.video) "Video" else "Foto"; setOnClickListener { waehle(plan.clips.indexOf(k)) }; setOnLongClickListener { if (plan.clips.size > 1) { anheben(this); true } else false } }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (zieht !== this) { roh = e.rawX; return super.onTouchEvent(e) }
            when (e.actionMasked) { MotionEvent.ACTION_MOVE -> { roh = e.rawX; ziehen() }; MotionEvent.ACTION_UP -> ablegen(true); MotionEvent.ACTION_CANCEL -> ablegen(false) }
            return true
        }
        override fun onDraw(cv: Canvas) {
            val i = plan.clips.indexOf(k); val an = i == wahl; val e = Vorschau.hole(k.m, width) ?: run { Vorschau.bitte(k.m, width, ::invalidate); Vorschau.irgendeine(k.m) }; val z = Rect(0, 0, width, height); p.style = Paint.Style.FILL; p.alpha = 255
            if (e == null) { p.color = Stil.GOLD_TON; cv.drawRect(z, p) } else { val b = e.bild; val s = minOf(b.width, b.height); cv.drawBitmap(b, Rect((b.width - s) / 2, (b.height - s) / 2, (b.width + s) / 2, (b.height + s) / 2), z, p) }
            k.titel?.let { t -> p.color = if (t.gold) Stil.GOLD else -1; p.typeface = Stil.schrift(context, 600); p.textSize = dpf(12f); p.textAlign = Paint.Align.CENTER; p.setShadowLayer(dpf(3f), 0f, 0f, 0xE6000000.toInt()); cv.drawText(android.text.TextUtils.ellipsize(t.text.replace('\n', ' '), android.text.TextPaint(p), width - dpf(6f), android.text.TextUtils.TruncateAt.END).toString(), width / 2f, height / 2f, p); p.clearShadowLayer() }
            p.color = 0xA6000000.toInt(); cv.drawRect(0f, height - dpf(22f), width.toFloat(), height.toFloat(), p)
            p.color = if (an) Stil.GOLD else Stil.TEXT; p.typeface = Stil.schrift(context, 500); p.textSize = dpf(12.5f); p.textAlign = Paint.Align.CENTER; cv.drawText((if (k.video) "▸ " else "") + if (i >= 0) sek(plan.laenge(i)) else "", width / 2f, height - dpf(7f), p)
            if (k.fest) { p.color = 0xA6000000.toInt(); cv.drawRoundRect(dpf(4f), dpf(4f), dpf(27f), dpf(27f), dpf(5f), dpf(5f), p); context.getDrawable(R.drawable.ic_schloss)?.mutate()?.let { d -> d.setTint(Stil.GOLD); d.setBounds(dp(7), dp(7), dp(24), dp(24)); d.draw(cv) } }
            // Wo der durchlaufende Ton zu hören ist, sobald etwas herausgeschnitten wurde
            if (plan.musik != null && !fern && plan.clips.any { it.haupt < 1f }) { p.color = Stil.GOLD; p.alpha = (k.haupt * 255).toInt(); cv.drawRect(0f, height - dpf(3.5f), width.toFloat(), height.toFloat(), p); p.alpha = 255 }
            val zeichen = if (plan.zumTon(k)) R.drawable.ic_ton else if (k.video && k.normal && k.kehr == 0 && k.laut != (if (plan.tonVideo != null) 0f else 1f)) (if (k.laut < .005f) R.drawable.ic_stumm else R.drawable.ic_laut) else 0
            if (zeichen != 0) { p.color = 0xA6000000.toInt(); cv.drawRoundRect(width - dpf(27f), dpf(4f), width - dpf(4f), dpf(27f), dpf(5f), dpf(5f), p); context.getDrawable(zeichen)?.mutate()?.let { d -> d.setTint(Stil.GOLD); d.setBounds(width - dp(24), dp(7), width - dp(7), dp(24)); d.draw(cv) } }
            if (an) { p.style = Paint.Style.STROKE; p.strokeWidth = dpf(2.5f); p.color = Stil.GOLD; cv.drawRect(dpf(1.25f), dpf(1.25f), width - dpf(1.25f), height - dpf(1.25f), p) }
        }
    }

    // ---------- Werkzeuge ----------
    // Ausschnitt und Kamerafahrt: solange dieser Bereich offen ist, gehören die Finger im Bild dem Bild
    private var ausAn = false; private var ausZoom: SeekBar? = null
    private fun ausNeu(k: Clip) { ausZoom?.progress = ((k.zoom - 1) / 3 * 1000).toInt(); andeuten(0.0) }
    private val zoomGriff = android.view.ScaleGestureDetector(c, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: android.view.ScaleGestureDetector): Boolean { val k = jetzt ?: return true; k.zoom = (k.zoom * d.scaleFactor).coerceIn(1f, 4f); ausNeu(k); return true } })
    private val zieher = android.view.GestureDetector(c, object : android.view.GestureDetector.SimpleOnGestureListener() { override fun onDown(e: MotionEvent) = true; override fun onSingleTapUp(e: MotionEvent): Boolean { buehne.performClick(); return true }
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean { val k = jetzt ?: return true; if (spielt) halt(); val lp = flaeche.layoutParams as LayoutParams; val kp = kasten.layoutParams as LayoutParams; val ux = (lp.width * k.zoom - kp.width) / 2; val uy = (lp.height * k.zoom - kp.height) / 2; if (ux > 1) k.zx = (k.zx + dx / ux).coerceIn(-1f, 1f); if (uy > 1) k.zy = (k.zy + dy / uy).coerceIn(-1f, 1f); andeuten(0.0); return true } })
    private fun ausschnitt() { val c = context; val k = jetzt ?: return
        unten.addView(c.text("Zieh das Bild mit einem Finger, vergrößere mit zweien. Die Fahrt siehst du beim Abspielen.", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(10), dp(20), dp(2)); setLineSpacing(0f, 1.12f) })
        val s = c.schieber("Zoom", (k.zoom - 1) / 3, "Zoom des Stücks") { v, los, _ -> k.zoom = 1 + v * 3; if (spielt) halt(); andeuten(0.0); if (los) merkenBald() }; ausZoom = (0 until s.childCount).firstNotNullOfOrNull { s.getChildAt(it) as? SeekBar }; unten.addView(s)
        unten.addView(c.text("Kamerafahrt", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(8), dp(20), 0) }); unten.addView(c.chips(Ausschnitt.NAMEN, k.fahrt) { if (spielt) halt(); k.fahrt = it; andeuten(0.0); merkenBald() })
        unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(10), dp(16), dp(10)); addView(c.knopf("Zurücksetzen") { if (spielt) halt(); k.zoom = 1f; k.zx = 0f; k.zy = 0f; k.fahrt = 0; andeuten(0.0); zeigeTeil(0) }, lin(INHALT).apply { marginEnd = dp(10) }); addView(c.knopf("Fertig", true) { ausAn = false; zeigeTeil(0) }) })
        if (plan.clips.size > 1) unten.addView(c.zeile(R.drawable.ic_film, "Sanfte Fahrt für alle Stücke", "Abwechselnd hinein und heraus, gesperrte bleiben") { verlauf.merken(); plan.clips.forEachIndexed { i, q -> if (!q.fest && q.m.id != Clip.TAFEL) q.fahrt = if (i % 2 == 0) Ausschnitt.HINEIN else Ausschnitt.HERAUS }; andeuten(0.0); zeigeTeil(0); Meldung.zeigen(c.act, "Alle Stücke bewegen sich jetzt leicht.", ms = 2500) })
    }
    private fun zeigeTeil(t: Int) {
        if (t != 0) ausAn = false; ausZoom = null; if (t != 1) bandAn = false; leisteStand = leiste?.stand() ?: leisteStand; leiste = null
        merkenBald(); val gleich = teil == t && reiter.childCount > 0; teil = t; val c = context; if (!gleich) reiter.removeAllViews(); unten.removeAllViews(); info = null; taktBild = null
        fun r(n: Int, res: Int, w: String) { if (!gleich) reiter.addView(c.symbolText(res, w, if (teil == n) Stil.GOLD else Stil.TEXT) { if (n != 3) klickAus(); zeigeTeil(n) }, lin(0, INHALT, 1f)) }   // gleicher Reiter: Tasten stehen lassen, sonst geht ein Tipp genau beim Stückwechsel verloren
        r(0, R.drawable.ic_schere, "Schnitt"); r(1, R.drawable.ic_ton, "Musik"); r(3, R.drawable.ic_takt, "Takt"); r(4, R.drawable.ic_effekt, "Effekte"); r(2, R.drawable.ic_schneiden, "Format")
        when (t) { 0 -> if (ausAn) ausschnitt() else schnitt(); 1 -> if (bandAn && !fern) tonleiste() else musik(); 2 -> format(); 3 -> taktTeil(); 4 -> effekte() }
        if (!gleich) (unten.parent as? ScrollView)?.scrollTo(0, 0)   // ein anderer Reiter fängt oben an, derselbe bleibt an seiner Stelle
    }
    private fun schlagText(n: Int): String { val p = plan.takt?.proTakt ?: 4; val t = n / p; val s = n % p; return listOfNotNull(if (t > 0) (if (t == 1) "1 Takt" else "$t Takte") else null, if (s > 0) (if (s == 1) "1 Schlag" else "$s Schläge") else null).joinToString(" und ") }
    private fun infoText() { val k = jetzt ?: return; val z = "Stück ${wahl + 1} von ${plan.clips.size}: "
        info?.text = z + (if (plan.getaktet) schlagText(k.schlaege) + ", " + sek(plan.laenge(wahl)) + if (plan.zuKurz(wahl)) ". Das Video ist kürzer, sein letztes Bild bleibt stehen." else "" else if (k.video) "${dauer(k.von)} bis ${dauer(k.bis)}, Länge ${sek(k.frei)}" else "Foto, steht ${sek(k.frei)}") + (if (!plan.dropPasst) ". Vor dem Drop ist zu wenig Musik" else "") + (if (k.rampe != 0) ", ${RAMPEN[k.rampe - 1].first}" else if (k.tempo != 1f) ", ${tempoWort(k.tempo)}" else "") + (when (k.kehr) { Umkehr.RUECK -> ", rückwärts"; Umkehr.BUMERANG -> ", Bumerang"; else -> "" }) + (if (plan.zumTon(k)) ", Hauptvideo" else if (k.video && k.normal && k.kehr == 0 && k.laut != (if (plan.tonVideo != null) 0f else 1f)) (if (plan.tonVideo != null) ", eigener Ton " else ", ") + pegelWort(k.laut) else "") + (if (k.haupt < .005f) (if (plan.tonVideo != null) ", ohne Hauptton" else ", ohne Musik") else "") + if (k.fest) ", gesperrt" else "" }
    private fun schnitt() {
        val c = context; val k = jetzt ?: return
        info = c.text("", 15f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(4), dp(8), dp(4), dp(6)) }; val tafel = k.m.id == Clip.TAFEL
        unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(6), 0); addView(c.symbol(R.drawable.ic_zurueck, "Früher") { schieben(-1) }.apply { alpha = if (wahl > 0) 1f else .25f }); addView(info, lin(0, INHALT, 1f)); addView(c.symbol(R.drawable.ic_vor, "Später") { schieben(1) }.apply { alpha = if (wahl < plan.clips.size - 1) 1f else .25f }) }); infoText()
        if (plan.zumTon(k)) unten.addView(c.zeile(R.drawable.ic_ton, "Hauptvideo, läuft genau zum Ton", "Wohin du das Stück auch schiebst, Bild und Ton passen zusammen. Antippen trennt das Bild vom Ton.") { trennen(k) })
        else if (k.video) unten.addView(Spanne(c, k), lin(VOLL, dp(64)).apply { setMargins(dp(18), 0, dp(18), 0) })
        else if (!plan.getaktet) unten.addView(c.chips(STAND.map { sek(it) }, STAND.indexOfFirst { it >= k.bis }.coerceAtLeast(0)) { k.bis = STAND[it]; infoText(); markieren() })
        if (plan.getaktet) schlagKnoepfe()
        // dieses Stück: erst, was das Bild betrifft, dann der Rest
        val tasten = ArrayList<View>(); fun k(res: Int, w: String, an: Boolean = false, tun: () -> Unit) { tasten += c.symbolText(res, w, if (an) Stil.GOLD else Stil.TEXT) { tun() } }
        if (k.video) { k(R.drawable.ic_schere, "Cuts") { cuts() }; k(R.drawable.ic_tempo, "Tempo", !k.normal || k.kehr != 0) { tempoBlatt(k) } }
        if (!tafel) k(R.drawable.ic_ausschnitt, "Ausschnitt", k.bewegt) { ausAn = true; zeigeTeil(0) }; k(R.drawable.ic_text, "Text", k.titel != null) { textBlatt(k) }
        if (k.video || (plan.musik != null && !fern)) k(if (!k.video) (if (k.haupt < .005f) R.drawable.ic_stumm else R.drawable.ic_laut) else if (plan.zumTon(k)) (if (k.haupt < .005f) R.drawable.ic_stumm else R.drawable.ic_ton) else if (k.laut < .005f || !k.normal || k.kehr != 0) R.drawable.ic_stumm else R.drawable.ic_laut, "Ton", k.haupt < 1f || plan.zumTon(k) || (k.video && k.laut != (if (plan.tonVideo != null) 0f else 1f) && k.normal && k.kehr == 0)) { tonBlatt(k) }; if (!tafel) k(R.drawable.ic_tausch, "Ersetzen") { ersetzen(k) }; k(R.drawable.ic_plus, "Verdoppeln") { verdoppeln(k) }
        k(R.drawable.ic_schloss, if (k.fest) "Entsperren" else "Sperren", k.fest) { sperren(k) }; k(R.drawable.ic_muell, "Entfernen") { entfernen() }
        if (plan.tonVideo != null && !tafel && !plan.zumTon(k)) unten.addView(c.zeile(R.drawable.ic_ton, "Hier das Hauptvideo zeigen", "An der Stelle, die gerade zu hören ist") { tonZeigen(k) })
        for (reihe in tasten.chunked(if (tasten.size <= 5 || tasten.size > 8) 5 else 4)) unten.addView(LinearLayout(c).apply { setPadding(dp(4), dp(4), dp(4), 0); reihe.forEach { addView(it, lin(0, INHALT, 1f)) } })
        unten.addView(c.bereich("Ganzer Film")); if (uebernehmen == null) profilZeile()
        unten.addView(c.zeile(R.drawable.ic_bild, "Medien", zutaten().size.let { if (it == 1) "1 Aufnahme" else "$it Aufnahmen" } + ", hinzufügen oder entfernen") { medien() })
        if (plan.clips.count { !it.fest && it.m.id != Clip.TAFEL } > 1) unten.addView(c.zeile(R.drawable.ic_wuerfel, "Reihenfolge würfeln", if (plan.getaktet) "Der Rhythmus bleibt, Gesperrtes auch" else "Gesperrte Stücke bleiben stehen") { wuerfeln() })
        unten.addView(c.zeile(R.drawable.ic_auto, "Autoschnitt", if (plan.quellen.isEmpty()) "Piks sucht die besten Stellen und schneidet sie auf die Musik" else "Andere Version, anderer Stil oder andere Länge") { autoBlatt() })
    }
    /** Statt dieses Stücks das Video, von dem der Ton kommt, passend zu dem, was gerade klingt */
    private fun tonZeigen(k: Clip) { val m = plan.tonVideo ?: return; val i = plan.clips.indexOf(k); if (i < 0) return; if (spielt) halt(); verlauf.merken(); val lang = plan.laenge(i); val n = Clip(m); k.gestalt(n); n.tempo = 1f; n.rampe = 0; n.zoom = 1f; n.zx = 0f; n.zy = 0f; n.fahrt = 0; n.laut = 0f; n.von = ((plan.musikAbUs + plan.grenzen()[i]) / 1000).coerceIn(0, maxOf(0, m.dauer - lang)); n.bis = n.von + lang; n.gleich = true
        plan.clips[i] = n; spWeg(); streifenNeu(); passen(); zeige(); zeigeTeil(teil); angleichen() }
    /** Dasselbe Stück noch einmal dahinter */
    private fun verdoppeln(k: Clip) { if (plan.clips.size >= MAX) { Meldung.zeigen(context.act, "Mehr als $MAX Stücke gehen nicht."); return }; if (spielt) halt(); klickAus(); verlauf.merken(); val n = k.kopie(); n.drop = false; n.titel = null; wahl++; plan.clips.add(wahl, n); streifenNeu(); passen(); zeige(); zeigeTeil(teil); Meldung.zeigen(context.act, "Verdoppelt. Das neue Stück ist ausgewählt.", ms = 2500) }
    private fun sperren(k: Clip) { k.fest = !k.fest; markieren(); zeigeTeil(0); if (k.fest) Meldung.zeigen(context.act, "Gesperrt. „Andere Version“ und der Würfel lassen dieses Stück an seinem Platz.", ms = 4500) }
    private fun wuerfeln() { if (autoLaeuft) return; if (spielt) halt(); klickAus(); verlauf.merken(); val alt = plan.clips.toList(); val g = plan.grenzen(); val takt = plan.getaktet; val fest = BooleanArray(alt.size) { alt[it].fest || alt[it].m.id == Clip.TAFEL }
        val p = Wuerfel.werfen(LongArray(alt.size) { alt[it].herkunft.id }, fest, java.util.Random()) { q, platz -> if (takt && alt[q].video && (g[platz + 1] - g[platz]) / 1000 * alt[q].mittel(alt[platz].schlaege) > alt[q].m.dauer) .6 else 0.0 }
        plan.clips.clear(); p.forEachIndexed { i, q -> plan.clips += alt[q].kopie().also { n -> n.haupt = alt[i].haupt; if (takt) { val s = alt[i]; n.schlaege = s.schlaege; n.ueber = s.ueber; n.fx = s.fx; n.drop = s.drop; n.haupt = s.haupt } } }; spWeg(); streifenNeu(); passen(); zeige(); zeigeTeil(teil); Meldung.zeigen(context.act, "Neu gewürfelt", "Noch mal", 6000) { wuerfeln() } }
    /** Eine andere Aufnahme an dieselbe Stelle: Länge, Tempo, Text, Übergang und Effekte bleiben */
    private fun ersetzen(k: Clip) { if (spielt) halt(); val a = context.act; a.schichtAuf(RasterSeite(context, "Womit ersetzen?", { Tresor.wahl(plan.geheim) }, RasterSeite.WAHL).also { s -> s.gewaehlt = { m -> a.schichtAb(s, true); val i = plan.clips.indexOf(k); if (i >= 0) { verlauf.merken(); val lang = plan.laenge(i); val n = Clip(m); k.gestalt(n); n.zoom = 1f; n.zx = 0f; n.zy = 0f
            if (n.video) { val brauch = (lang * n.mittel(if (plan.getaktet) n.schlaege else 0)).toLong().coerceIn(100, m.dauer); val mitte = Momente.von(m.id).firstOrNull()?.zeit ?: (m.dauer / 2); n.von = (mitte - brauch / 2).coerceIn(0, maxOf(0, m.dauer - brauch)); n.bis = n.von + brauch } else { n.tempo = 1f; n.rampe = 0; n.bis = lang }
            if (plan.quellen.isNotEmpty() && plan.quellen.none { it.first == m.id }) plan.quellen = plan.quellen + Triple(m.id, 0L, if (m.art == VIDEO) m.dauer else 3500L)
            plan.clips[i] = n; spWeg(); streifenNeu(); passen(); zeige(); zeigeTeil(teil); angleichen(); Meldung.zeigen(a, if (n.video && plan.laenge(i) < lang - 60) "Ersetzt. Das neue Video ist kürzer." else "Ersetzt", ms = 2500) } } }) }
    private var kehrt = false
    private fun richtung(k: Clip, art: Int) { if (kehrt || art == k.kehr) return; val a = context.act; val i0 = plan.clips.indexOf(k); if (i0 < 0) return; val u = k.ur; val basis = if (u != null) Clip(u).also { k.gestalt(it); it.von = k.urVon; it.bis = k.urBis } else k
        fun rein(n: Clip) { val i = plan.clips.indexOf(k); if (i < 0) { Meldung.zeigen(a, "Das Stück hat sich inzwischen geändert. Bitte noch einmal."); return }; if (spielt) halt(); verlauf.merken(); plan.clips[i] = n; spWeg(); streifenNeu(); passen(); zeige(); zeigeTeil(teil) }
        if (art == Umkehr.VOR) { rein(basis); return }
        val m = basis.m
        val ab: Long; val bis: Long; if (plan.getaktet) { val n = (plan.laenge(i0) * basis.mittel(basis.schlaege)).toLong().let { if (art == Umkehr.BUMERANG) it / 2 else it }.coerceIn(200, m.dauer); ab = (if (u == null) plan.quelle(i0).first else basis.von).coerceIn(0, m.dauer - n); bis = ab + n } else { ab = basis.von; bis = basis.bis }
        if (bis - ab > Umkehr.LAENGSTE) { Meldung.zeigen(a, "Umdrehen geht bis 30 Sekunden. Kürze das Stück zuerst."); return }; kehrt = true; val app = a.applicationContext
        Thread { val e = runCatching { Rechnet.mit(if (art == Umkehr.RUECK) "Video wird umgedreht" else "Bumerang entsteht") { lf -> Umkehr.machen(app, m, ab, bis, art, lf) { weg } } }; haupt.post { kehrt = false; if (weg) return@post; val z = e.getOrNull(); if (z == null) { e.exceptionOrNull()?.let { android.util.Log.w("piks", "Umkehr", it) }; Meldung.zeigen(a, (e.exceptionOrNull() as? Arbeit.Grund)?.message ?: "Dieses Video ließ sich nicht umdrehen."); return@post }
            rein(Clip(z).also { n -> k.gestalt(n); n.kehr = art; n.ur = m; n.urVon = ab; n.urBis = bis }) } }.start() }
    /** Farben der Aufnahmen im Hintergrund vergleichen, wenn das gewünscht ist */
    private fun angleichen() { if (!plan.angleich) { stueckPassen(); return }; val l = (plan.clips.map { it.herkunft } + plan.quellen.mapNotNull { Tresor.medium(it.first) }).filter { it.id != Clip.TAFEL }.distinctBy { it.id }; val app = context.applicationContext; Thread { val r = runCatching { Rechnet.mit("Farben werden verglichen") { Farbmittel.rechnen(app, l, it) } }.getOrNull(); haupt.post { if (!weg && r != null) { plan.farben = r; stueckPassen(); merkenBald() } } }.start() }
    private fun tempoBlatt(k: Clip) { if (spielt) halt(); val b = Blatt(context).titel("Tempo und Richtung", "Alles außer normal vorwärts ist stumm; die Musik läuft weiter."); b.dazu(context.chips(listOf("Vorwärts", "Rückwärts", "Bumerang"), k.kehr) { b.schliessen(); richtung(k, it) })
        TEMPI.forEach { (n, v) -> b.zeile(if (k.tempo == v && k.rampe == 0) R.drawable.ic_haken else R.drawable.ic_tempo, n, when (v) { .25f -> "Starke Zeitlupe"; .5f -> "Zeitlupe"; 1f -> "Normal"; 2f -> "Schneller"; else -> "Zeitraffer" }) { k.tempo = v; k.rampe = 0; markieren(); zeigeTeil(teil) } }
        RAMPEN.forEachIndexed { i, (n, u) -> b.zeile(if (k.rampe == i + 1) R.drawable.ic_haken else R.drawable.ic_spur, n, u + if (plan.getaktet) ", auf den Schlag" else "") { k.tempo = 1f; k.rampe = i + 1; markieren(); zeigeTeil(teil) } }; b.zeigen() }
    private fun tonNeu() { klangNeu(); streifenPinsel(); merkenBald(); if (teil == 0) zeigeTeil(0) }
    private fun streifenPinsel() { for (i in 0 until streifen.childCount) streifen.getChildAt(i).invalidate() }
    /** Alles zum Ton an einem Stück: der eigene, der durchlaufende, trennen, Hauptvideo */
    private fun tonBlatt(k: Clip) { val c = context; val tv = plan.tonVideo; val drauf = plan.zumTon(k); val nr = plan.clips.indexOf(k); val b = Blatt(c).titel("Ton an diesem Stück", "Stück ${nr + 1} von ${plan.clips.size}" + if (drauf) ", Hauptvideo" else ""); val gleiche = plan.clips.count { it.m.id == k.m.id }; val videos = plan.clips.count { it.video }
        if (k.video && !drauf) { if (k.kehr != 0 || !k.normal) b.dazu(c.text(if (k.kehr != 0) "Rückwärts und Bumerang laufen ohne eigenen Ton." else "Bei anderem Tempo klingt der eigene Ton verzerrt, darum bleibt er aus.", 14f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), dp(8)) })
            else { if (!fern) b.zeile(R.drawable.ic_takt, "In die Tonleiste abtrennen", "Der Ton wird ein eigenes Stück: verschieben, kürzen, kopieren") { abtrennen(listOf(nr)) }
                if (tv != null) b.zeile(if (k.laut < .005f) R.drawable.ic_laut else R.drawable.ic_stumm, if (k.laut < .005f) "Eigenen Ton einschalten" else "Eigenen Ton ausschalten", "Zusätzlich zum Ton des Hauptvideos") { verlauf.merken(); k.laut = if (k.laut < .005f) 1f else 0f; tonNeu() }
                b.dazu(Pegel(c, "Eigener Ton", k.laut, 2f, k.m) { v, los -> k.laut = v; klangNeu(); if (los) tonNeu() })
                if (gleiche > 1) b.zeile(R.drawable.ic_film, "Alle $gleiche Stücke aus diesem Video ebenso") { verlauf.merken(); plan.clips.forEach { if (it.m.id == k.m.id && !plan.zumTon(it)) it.laut = k.laut }; tonNeu() }
                if (tv == null && videos > gleiche) b.zeile(R.drawable.ic_auto, "Alle anderen Videos stumm", "Nur dieses Video behält seinen Ton") { verlauf.merken(); plan.clips.forEach { if (it.video && it.m.id != k.m.id) it.laut = 0f }; tonNeu() } } }
        if (!fern && plan.musik != null) { val wort = if (tv != null) "Hauptton" else "Musik"; fun setz(tun: (Int, Clip) -> Unit) { verlauf.merken(); plan.clips.forEachIndexed(tun); hauptLaut().let { v -> runCatching { mp?.setVolume(v, v) } }; tonNeu(); if (teil == 1) zeigeTeil(1) }
            b.dazu(Pegel(c, "$wort hier", k.haupt, 1f) { v, los -> k.haupt = v; hauptLaut().let { x -> runCatching { mp?.setVolume(x, x) } }; if (los) tonNeu() })
            b.zeile(R.drawable.ic_schere, if (k.haupt < .005f) "$wort hier wieder hören" else "$wort hier herausschneiden", "Nur an diesem Stück") { val v = if (k.haupt < .005f) 1f else 0f; setz { _, q -> if (q === k) q.haupt = v } }
            if (nr < plan.clips.size - 1) b.zeile(R.drawable.ic_vor, "$wort endet nach diesem Stück", "Danach ist sie still".replace("sie", if (tv != null) "er" else "sie")) { setz { i, q -> q.haupt = if (i > nr) 0f else if (q.haupt < .005f && i == nr) 1f else q.haupt } }
            if (nr > 0) b.zeile(R.drawable.ic_zurueck, "$wort beginnt erst hier", "Davor ist es still") { setz { i, q -> q.haupt = if (i < nr) 0f else if (q.haupt < .005f && i == nr) 1f else q.haupt } }
            if (plan.clips.any { it.haupt < 1f }) b.zeile(R.drawable.ic_zuruecksetzen, "$wort wieder überall") { setz { _, q -> q.haupt = 1f } }
            b.dazu(c.text("Geschnitten wird an den Stückgrenzen. Für eine genauere Stelle teilst du das Stück vorher mit „Cuts“.", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(2), dp(20), dp(8)) }) }
        if (!fern && k.video) { if (!drauf && tv?.id != k.herkunft.id) b.zeile(R.drawable.ic_ton, "Zum Hauptvideo machen", "Sein Ton läuft durch den ganzen Film, die anderen sind still") { hauptVideo(k) }
            if (drauf || tv?.id != k.herkunft.id) b.zeile(R.drawable.ic_schere, "Ton vom Bild trennen", "Der Ton läuft weiter, das Bild lässt sich kürzen, verschieben oder ersetzen") { trennen(k) }
            if (tv != null) b.zeile(R.drawable.ic_zu, "Kein Hauptvideo mehr", "Jedes Video bekommt seinen eigenen Ton zurück") { ohneMusik() } }
        b.zeigen() }
    /** Der Mixer für jedes Video im Film; ein Video kann in vielen Stücken stecken */
    private fun mixer() { val c = context; val gr = plan.clips.filter { it.video }.groupBy { it.m.id }.values.toList(); val b = Blatt(c).titel("Einzelne Videos", "Ein einzelnes Stück stellst du unter „Schnitt“, „Ton dieses Stücks“ ein.")
        gr.forEachIndexed { i, l -> b.dazu(Pegel(c, "Video ${i + 1}" + if (l.size > 1) ", ${l.size} Stücke" else "", l.first().laut, 2f, l.first().m) { v, los -> l.forEach { it.laut = v }; klangNeu(); if (los) { streifenPinsel(); merkenBald() } }) }; b.zeigen() }
    private fun textBlatt(k: Clip) {
        if (spielt) halt(); val c = context; val alt = k.titel; val t = alt?.kopie() ?: Titel(""); val f = Blatt.eingabefeld(c, t.text, "Text, z. B. Feuerinsel im Dezember"); f.setSingleLine(false); f.maxLines = 3
        val b = Blatt(c).titel(if (k.m.id == Clip.TAFEL) "Titelkarte" else "Text über diesem Stück"); b.dazu(f, lin().apply { setMargins(dp(20), dp(4), dp(20), dp(4)) })
        b.dazu(c.chips(listOf("Oben", "Mitte", "Unten"), t.lage) { t.lage = it }); b.dazu(c.chips(listOf("Klein", "Mittel", "Groß"), t.gr) { t.gr = it }); b.dazu(c.chips(listOf("Schlicht", "Zierschrift"), t.art) { t.art = it }); b.dazu(c.chips(listOf("Gold", "Weiß"), if (t.gold) 0 else 1) { t.gold = it == 0 }); b.dazu(c.chips(listOf("3 Sekunden", "Ganzes Stück"), if (t.ganz) 1 else 0) { t.ganz = it == 1 }); if (k.m.art != AUDIO) b.dazu(c.schalter("Wort für Wort", if (plan.getaktet) "Jedes Wort kommt auf einem Schlag" else "Die Wörter kommen nacheinander", t.takt) { t.takt = it })
        fun neu() { markieren(); streifen.invalidate(); zeigeTeil(teil) }
        if (k.m.id != Clip.TAFEL) b.zeile(R.drawable.ic_plus, "Als eigene Titelkarte davor", "Der Text steht dann allein auf dunklem Grund") { val s = f.text.toString().trim(); if (s.isEmpty()) Meldung.zeigen(c.act, "Schreib erst einen Text.") else { t.text = s; t.ganz = true; rein(Clip(Clip.tafel(c)).also { it.bis = 3500; it.titel = t }, wahl) } }
        if (alt != null && k.m.id != Clip.TAFEL) b.zeile(R.drawable.ic_muell, "Text entfernen", farbe = Stil.WARN) { k.titel = null; neu() }
        b.knoepfe("Übernehmen") { val s = f.text.toString().trim(); t.text = s; k.titel = if (s.isEmpty()) null else t; neu() }.zeigen()
        if (t.text.isEmpty()) f.post { f.requestFocus(); c.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(f, 0) }
    }
    /** Wo die Musik im Film zu Ende ist, wenn man sie gekürzt hat (ms), sonst 0. Es zählen nur Lieder, nie der Ton von Videos. */
    private fun musikEnde(): Long = gekuerzteMusik().let { if (it == 0L && plan.musik != null && plan.tonVideo == null) plan.ziel else it }
    private fun gekuerzteMusik(): Long { if (plan.clips.isEmpty() || plan.tonVideo != null) return 0; var e = plan.tonband.filter { it.m.art == AUDIO && it.laut > .005f }.maxOfOrNull { it.ende } ?: 0L
        if (plan.musik != null && plan.musikLaut > .01f) { val i = plan.clips.indexOfLast { it.haupt > .005f }; if (i >= 0 && i < plan.clips.size - 1) { val x = plan.grenzen()[i + 1] / 1000; /* ist das Lied vorher zu Ende, hat es niemand gekürzt */ if (x < plan.musik!!.dauer - plan.musikAbUs / 1000 - 300) e = maxOf(e, x) } }; return if (e < 1000) 0 else e }
    private fun streckenBlatt(mu: Medium?) { if (spielt) halt(); val c = context; val kurz = musikEnde(); if (mu == null && kurz == 0L) return; var bis = kurz; var art = Strecken.VON_SELBST; var ganz = kurz == 0L; val ab = plan.musikAbUs / 1000
        val texte = listOf("Piks zeigt zuerst mehr von jeder Aufnahme. Reicht das nicht, laufen die Videos bis halb so schnell, danach beginnt der Film von vorn.", "Zu sehen bleibt dasselbe, nur langsamer oder schneller. Langsamer als ein Viertel geht nicht, dann beginnt der Film von vorn. Diese Videos verlieren ihren Originalton.", "Der Film läuft in seinem Tempo und beginnt von vorn, bis das Lied zu Ende ist.")
        val ziel = c.text("", 15f).apply { setPadding(dp(20), dp(2), dp(20), dp(6)) }; val t = c.text(texte[0], 14f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), dp(8)); minLines = 4 }; fun mal() { ziel.text = "Jetzt ${dauer(plan.dauer)}, danach ${dauer(if (bis > 0) bis else mu!!.dauer - if (ganz) 0 else ab)}."; t.text = texte[art] }; mal()
        val b = Blatt(c).titel("Auf die Länge der Musik"); b.dazu(ziel); b.dazu(c.chips(listOf("Von selbst", "Nur Tempo", "Wiederholen"), 0) { art = it; mal() }); b.dazu(t)
        if (kurz > 0 && mu != null) { val l = listOfNotNull("Gekürzte Musik, ${dauer(kurz)}" to 0, if (ab > 700) "Bis zum Schluss des Lieds, ${dauer(mu.dauer - ab)}" to 1 else null, "Ganzes Lied, ${dauer(mu.dauer)}" to 2); b.dazu(c.chips(l.map { it.first }, 0) { i -> val w = l[i].second; bis = if (w == 0) kurz else 0; ganz = w == 2; mal() }) }
        else if (kurz == 0L && ab > 700) b.dazu(c.schalter("Das ganze Lied", "Sonst ab der gewählten Stelle bei ${dauer(ab)}", true) { ganz = it; mal() })
        b.knoepfe("Anpassen", "Abbrechen") { val p = plan.kopie(); try { Strecken.strecken(p, art, ganz, bis); verlauf.merken(); plan.nimm(p); plan.haelt = true; autoNeu = false; autoGanz = bis == 0L && ganz; autoSek = maxOf(8, Math.round(plan.dauer / 1000f)); wahl = 0; spWeg(); streifenNeu(); passen(); zeige(); tonMarke = 0; zeigeTeil(1); angleichen(); Meldung.zeigen(c.act, "Der Film ist jetzt ${dauer(plan.dauer)} lang.", "Ansehen", 6000) { spielen() } } catch (e: Arbeit.Grund) { Meldung.zeigen(c.act, e.message!!, ms = 5000) } }.zeigen() }
    // ---------- Tonleiste ----------
    private fun bandAuf(i: Int = tonNr) { bandAn = true; tonNr = i; teil = 1; zeigeTeil(1); (unten.parent as? ScrollView)?.scrollTo(0, 0) }
    private val tonStueck get() = plan.tonband.getOrNull(tonNr)
    private fun tonleiste() { val c = context; val a = c.act; if (tonNr >= plan.tonband.size) tonNr = -1
        unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(16), 0); addView(c.symbol(R.drawable.ic_zurueck, "Tonleiste schließen") { bandAn = false; zeigeTeil(1) }); addView(c.text("Tonleiste", 17f, Stil.TEXT, 600), lin(0, INHALT, 1f)); addView(c.symbol(R.drawable.ic_plus, "Ton dazulegen", Stil.GOLD) { tonDazu() }) })
        val wort = c.text("", 14f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(6), dp(16), dp(2)) }
        fun worte() { val t = tonStueck; wort.text = if (t == null) (if (plan.tonband.isEmpty()) "Der Ton hier läuft unabhängig vom Bild." else "Tippe ein Tonstück an, dann kannst du es ziehen und an den Enden kürzen.") else "Ab ${zehntel(t.ab)}, Länge ${zehntel(t.lang)}" + (if (t.laut != 1f) ", ${pegelWort(t.laut)}" else "") + if (t.ende > plan.dauer + 40) ". Ragt über das Ende des Films" else "" }
        val l = TonLeiste(c, plan, { i -> tonNr = i; if (spielt) halt(); zeigeTeil(1) }, { ms -> marke(ms) }, { los -> if (spielt) halt(); worte(); if (los) merkenBald() }); l.nr = tonNr; l.stelle = tonMarke; leisteStand?.let { l.stand(it) }; leiste = l; unten.addView(l, lin(VOLL, INHALT)); l.neu(); unten.addView(wort); worte()
        val t = tonStueck; if (t == null) {
            val k = jetzt; if (k?.video == true) unten.addView(c.zeile(R.drawable.ic_schere, "Ton von Stück ${wahl + 1} abtrennen", "Das Bild bleibt und ist danach stumm") { abtrennen(listOf(wahl)) })
            if (plan.clips.count { it.video } > 1) unten.addView(c.zeile(R.drawable.ic_schere, "Ton aller Stücke abtrennen") { abtrennen(plan.clips.indices.toList()) })
            unten.addView(c.zeile(R.drawable.ic_ton, "Lied oder Geräusch dazulegen", "Beginnt an der Marke") { a.mitAudio { a.schichtAuf(MusikWahl(c, "Was soll dazu?") { m -> tonNeu(m) }) } })
            unten.addView(c.zeile(R.drawable.ic_film, "Ton aus einem Video dazulegen", "Beginnt an der Marke") { tonVonVideo() })
            if (plan.musik != null && plan.musikLaut > .01f) unten.addView(c.zeile(R.drawable.ic_ton, "Musik des Films in die Tonleiste", "Dann lässt auch sie sich frei verschieben, der Takt bleibt") { musikInLeiste() })
            tonKopie?.let { k2 -> unten.addView(c.zeile(R.drawable.ic_album, "Kopiertes Tonstück einfügen", "Beginnt an der Marke") { verlauf.merken(); tonRein(listOf(k2.kopie().also { it.ab = markeFrei() })) }) }; return }
        unten.addView(LinearLayout(c).apply { setPadding(dp(4), dp(2), dp(4), 0); fun k(res: Int, w: String, tun: () -> Unit) = addView(c.symbolText(res, w) { tun() }, lin(0, INHALT, 1f))
            k(R.drawable.ic_schere, "Teilen") { val neu = TonClip(t.m); verlauf.merken(); if (Tonband.teilen(t, tonMarke, neu)) { plan.tonband.add(tonNr + 1, neu); tonNr++; bandNeu() } else Meldung.zeigen(a, "Setz die Marke in das Tonstück: Tipp dorthin, wo geteilt werden soll.", ms = 4000) }
            k(R.drawable.ic_album, "Kopieren") { tonKopie = t.kopie(); Meldung.zeigen(a, "Kopiert. Tipp neben die Stücke und füge es an der Marke ein.", "Einfügen", 7000) { verlauf.merken(); tonRein(listOf(t.kopie().also { it.ab = markeFrei() })) } }
            k(R.drawable.ic_plus, "Verdoppeln") { verlauf.merken(); tonRein(listOf(t.kopie().also { it.ab = t.ende })) }
            k(R.drawable.ic_muell, "Entfernen") { verlauf.merken(); plan.tonband.remove(t); tonNr = -1; TonLeiste.eng(plan.tonband); bandNeu(); Meldung.zeigen(a, "Entfernt. Der Pfeil oben holt es zurück.", ms = 3000) } })
        unten.addView(LinearLayout(c).apply { setPadding(dp(10), 0, dp(10), 0); for ((w, d) in listOf("−1 s" to -1000L, "−0,1 s" to -100L, "+0,1 s" to 100L, "+1 s" to 1000L)) addView(c.text(w, 14f, Stil.GOLD, 500).apply { contentDescription = "Tonstück $w"; gravity = Gravity.CENTER; minHeight = dp(44); background = welle(); setOnClickListener { if (spielt) halt(); t.ab = maxOf(0, t.ab + d); t.zeile = Tonband.zeile(plan.tonband, t); TonLeiste.eng(plan.tonband); l.zeigen(tonNr); worte(); merkenBald() } }, lin(0, INHALT, 1f)) })
        unten.addView(Pegel(c, "Lautstärke", t.laut, 2f) { v, _ -> t.laut = v; l.invalidate(); worte(); merkenBald() })
        val zeiten = listOf(0, 500, 1000, 2000, 4000); fun wahl(n: String, jetzt: Int, tun: (Int) -> Unit) { unten.addView(c.text(n, 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(8), dp(20), 0) }); unten.addView(c.chips(zeiten.map { if (it == 0) "Aus" else sek(it.toLong()) }, zeiten.indexOf(jetzt)) { tun(minOf(zeiten[it], t.lang.toInt())); l.invalidate(); merkenBald() }) }
        if (t.m.art == AUDIO && plan.tonVideo == null) unten.addView(c.zeile(R.drawable.ic_tausch, "Film auf die Länge der Musik", "Er endet dann mit dem letzten Lied. Der Ton von Videos zählt nicht mit") { streckenBlatt(plan.musik) })
        wahl("Einblenden", t.ein) { t.ein = it }; wahl("Ausblenden", t.aus) { t.aus = it } }
    /** Maßstab und Rollstelle der Leiste, damit sie nach einer Aktion nicht springt */ private var leisteStand: FloatArray? = null
    private fun bandNeu() { leisteStand = leiste?.stand(); if (spielt) halt(); streifenPinsel(); merkenBald(); zeigeTeil(1) }
    private fun marke(ms: Long) { if (spielt) halt(); tonMarke = ms; val g = plan.grenzen(); var i = 0; while (i < plan.clips.size - 1 && ms * 1000 >= g[i + 1]) i++; val k = plan.clips.getOrNull(i) ?: return; leisteStand = leiste?.stand(); wahl = i; markieren(); val q = plan.quelle(i); zeige(if (k.video) (q.first + ((ms - g[i] / 1000) * k.tempo).toLong()).coerceIn(q.first, maxOf(q.first, q.second - 40)) else -1); if (tonStueck == null) zeigeTeil(1) }
    private fun markeFrei() = if (tonMarke > plan.dauer - 500) 0L else tonMarke
    private fun tonRein(l: List<TonClip>) { if (plan.tonband.size + l.size > Tonband.HOECHSTENS) { Meldung.zeigen(context.act, "Mehr als ${Tonband.HOECHSTENS} Tonstücke gehen nicht."); return }; for (t in l) { plan.tonband += t; t.zeile = Tonband.zeile(plan.tonband, t) }; TonLeiste.eng(plan.tonband); tonNr = plan.tonband.size - 1; bandNeu(); if (!bandAn) bandAuf(tonNr); leiste?.zeigen(tonNr) }
    private fun tonDazu() { val c = context; val a = c.act; val b = Blatt(c).titel("Ton dazulegen", "Beginnt an der Marke bei ${zehntel(markeFrei())}."); b.zeile(R.drawable.ic_ton, "Lied oder Geräusch") { a.mitAudio { a.schichtAuf(MusikWahl(c, "Was soll dazu?") { m -> tonNeu(m) }) } }; b.zeile(R.drawable.ic_film, "Ton aus einem Video") { tonVonVideo() }; if (jetzt?.video == true) b.zeile(R.drawable.ic_schere, "Ton von Stück ${wahl + 1} abtrennen") { abtrennen(listOf(wahl)) }; tonKopie?.let { k -> b.zeile(R.drawable.ic_album, "Kopiertes Tonstück") { verlauf.merken(); tonRein(listOf(k.kopie().also { it.ab = markeFrei() })) } }; b.zeigen() }
    private fun tonNeu(m: Medium) { verlauf.merken(); val ab = markeFrei(); tonRein(listOf(TonClip(m).also { it.ab = ab; it.bis = minOf(m.dauer, maxOf(1000L, plan.dauer - ab)) })) }
    private fun tonVonVideo() { val a = context.act; a.schichtAuf(RasterSeite(context, "Ton aus welchem Video?", { Tresor.wahl(plan.geheim).filter { it.art == VIDEO } }, RasterSeite.WAHL).also { s -> s.gewaehlt = { m -> a.schichtAb(s, true); val app = a.applicationContext; Lager.io.execute { val ja = TonClip.hatTon(app, m); haupt.post { if (!weg) { if (ja) tonNeu(m) else Meldung.zeigen(a, "In diesem Video ist kein Ton.", ms = 4000) } } } } }) }
    private fun musikInLeiste() { val m = plan.musik ?: return; verlauf.merken(); val ab = plan.musikAbUs / 1000; val v = plan.musikLaut; plan.musikLaut = 0f; tonRein(listOf(TonClip(m).also { it.von = ab; it.bis = minOf(m.dauer, ab + plan.dauer); it.laut = v; if (plan.ausblenden) it.aus = minOf(2500L, plan.dauer / 2).toInt() })); Meldung.zeigen(context.act, "Die Musik ist jetzt ein Tonstück. Schnitte im Takt richten sich weiter nach dem Lied.", ms = 5000) }
    /** Den Ton der Stücke [nummern] vom Bild lösen; das Bild bleibt und ist danach stumm */
    private fun abtrennen(nummern: List<Int>) { val a = context.act; val app = a.applicationContext; if (spielt) halt(); val g = plan.grenzen(); val alle = nummern.mapNotNull { i -> plan.clips.getOrNull(i)?.let { i to it } }; val haupt1 = alle.any { plan.zumTon(it.second) }
        val l = alle.filter { (_, k) -> k.video && k.normal && k.kehr == 0 && !plan.zumTon(k) && (nummern.size == 1 || k.laut > .005f) }
        Lager.io.execute { val mit = l.map { it.second.m }.distinctBy { it.id }.filter { TonClip.hatTon(app, it) }.map { it.id }.toSet(); haupt.post { if (weg) return@post; val gut = l.filter { it.second.m.id in mit && it.second in plan.clips }
            if (gut.isEmpty()) { Meldung.zeigen(a, if (haupt1) "Der Ton des Hauptvideos läuft schon durch den ganzen Film. „Musik des Films in die Tonleiste“ macht daraus ein eigenes Stück." else if (nummern.size == 1) "Dieses Stück hat keinen eigenen Ton. Bei anderem Tempo und rückwärts bleibt er aus." else "Hier gibt es keinen Ton zum Abtrennen.", ms = 5000); return@post }
            verlauf.merken(); val neu = gut.map { (i, k) -> val q = plan.quelle(i); TonClip(k.m).also { it.von = q.first; it.bis = minOf(q.second, q.first + (g[i + 1] - g[i]) / 1000); it.ab = g[i] / 1000; it.laut = if (k.laut < .005f) 1f else k.laut * plan.tonLaut; it.richten(k.m.dauer) }.also { k.laut = 0f } }; klangNeu(); tonRein(neu)
            Meldung.zeigen(a, if (neu.size == 1) "Der Ton liegt jetzt in der Tonleiste. Ziehen verschiebt ihn, an den Enden kürzt du." else "${neu.size} Töne liegen jetzt in der Tonleiste.", ms = 4500) } } }

    private fun musik() {
        val c = context; val a = c.act; val mu = plan.musik
        unten.addView(c.zeile(R.drawable.ic_ton, mu?.name?.substringBeforeLast('.')?.let { if (plan.tonVideo != null) "Ton von $it" else it } ?: "Musik wählen", if (mu == null) "Ein Lied oder der Ton aus einem Video" else if (plan.tonVideo != null) "Hauptvideo, läuft durch den ganzen Film. Antippen wählt etwas anderes" else "Antippen wählt ein anderes Stück", if (mu == null) "" else dauer(mu.dauer)) { musikWaehlen() })
        if (mu != null) {
            fun wo() = "Musik beginnt bei ${zehntel(plan.musikAbUs / 1000)}" + if (plan.getaktet) ", auf dem Schlag" else ""
            val t = c.text(wo(), 14.5f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), dp(4)) }
            fun stelle() = Stelle(mu.dauer, plan.dauer, plan.musikAbUs / 1000, 0, 0, 0, 0, false)
            val band = LiedBand(c, { Musik(mu, plan.musikAbUs / 1000) }, { stelle() }, { ms, los -> plan.dropWeg(); anfangSetzen(ms.coerceAtMost(maxOf(0, mu.dauer - 2000))); t.text = wo(); if (los) { reinhoeren(); hinweis() } }, null)
            unten.addView(band, lin(VOLL, dp(104)).apply { setMargins(dp(20), dp(2), dp(20), 0) }); unten.addView(t)
            unten.addView(c.chips(listOf("Von vorn", "Stärkste Stelle", "Schluss des Lieds"), -1) { val h = Wellen.da(mu); if (it == 1 && h == null) { Meldung.zeigen(a, if (Wellen.zuLang(mu)) "Für diese Suche ist das Lied zu lang. Schieb es von Hand an die richtige Stelle." else "Piks hört sich das Lied noch an. Einen Moment."); return@chips }
                plan.dropWeg(); anfangSetzen(when (it) { 0 -> 0L; 1 -> Stelle.staerkste(h!!.voll, h.alles, h.takt, minOf(plan.dauer, mu.dauer)); else -> maxOf(0, mu.dauer - plan.dauer) }.coerceAtMost(maxOf(0, mu.dauer - 2000))); t.text = wo(); band.invalidate(); reinhoeren(); hinweis() })
            if (plan.tonVideo == null && plan.clips.isNotEmpty()) unten.addView(c.zeile(R.drawable.ic_schere, "Film auf die Länge der Musik", musikEnde().let { e -> "Jetzt ${dauer(plan.dauer)}, " + if (e > 0) "die gekürzte Musik ${dauer(e)}" else "das Lied ${dauer(mu.dauer)}" }) { streckenBlatt(mu) })
            if (!plan.getaktet) { unten.addView(LinearLayout(c).apply { setPadding(dp(10), 0, dp(10), 0); for ((w, d) in listOf("−1 s" to -1000L, "−0,1 s" to -100L, "+0,1 s" to 100L, "+1 s" to 1000L)) addView(c.text(w, 14f, Stil.GOLD, 500).apply { gravity = Gravity.CENTER; minHeight = dp(44); background = welle(); setOnClickListener { plan.dropWeg(); anfangSetzen((plan.musikAb + d).coerceIn(0, maxOf(0, mu.dauer - 2000))); zeigeTeil(1); reinhoeren() } }, lin(0, INHALT, 1f)) })
                unten.addView(c.text("Die Musik läuft frei unter deinen Schnitten. Im Takt schneiden kannst du unter „Takt“.", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(2), dp(20), dp(4)) }) }
        }
        if (!fern && plan.tonVideo == null && plan.clips.any { it.video }) unten.addView(c.zeile(R.drawable.ic_film, "Hauptvideo festlegen", "Sein Ton läuft durch den ganzen Film, die anderen Videos sind still") { hauptWaehlen() })
        if (!fern) unten.addView(c.zeile(R.drawable.ic_takt, "Tonleiste", if (plan.tonband.isEmpty()) "Ton vom Video abtrennen, verschieben, kürzen, kopieren, weitere Töne dazulegen" else if (plan.tonband.size == 1) "1 eigenes Tonstück" else "${plan.tonband.size} eigene Tonstücke") { bandAuf() })
        if (mu != null && !fern) unten.addView(c.zeile(R.drawable.ic_schere, "Ton schneiden", if (plan.clips.any { it.haupt < 1f }) "An ${plan.clips.count { it.haupt < .005f }} von ${plan.clips.size} Stücken herausgeschnitten" else "An einzelnen Stücken herausnehmen, früher enden oder später beginnen lassen") { jetzt?.let { tonBlatt(it) } })
        if (mu != null && plan.tonVideo == null) unten.addView(c.zeile(R.drawable.ic_ton, "Mehrere Lieder", "Hintereinander und im Takt verbunden, auch für den Autoschnitt") { liederBlatt(Lieder.teile(mu)) {} })
        if (mu != null && plan.tonVideo == null) unten.addView(c.zeile(R.drawable.ic_plus, "Zweites Lied anhängen", "Mit weichem Übergang, für längere Filme") { zweitesLied(mu) })
        val filme = plan.clips.filter { it.video }; if (mu != null || filme.isNotEmpty()) unten.addView(c.bereich("Mixer"))
        if (mu != null) unten.addView(Pegel(c, if (plan.tonVideo != null) "Ton des Hauptvideos" else "Musik", plan.musikLaut) { v, _ -> plan.musikLaut = v; hauptLaut().let { x -> runCatching { mp?.setVolume(x, x) } }; merkenBald() })
        if (filme.isNotEmpty()) { unten.addView(Pegel(c, "Originalton", plan.tonLaut, 2f) { v, _ -> plan.tonLaut = v; klangNeu(); merkenBald() })
            unten.addView(c.zeile(R.drawable.ic_film, "Einzelne Videos", "Eins stumm, ein anderes lauter") { mixer() })
            if (mu != null) unten.addView(c.schalter("Musik macht Platz", "Sie wird leiser, sobald im Video jemand spricht. Zu hören unter „Film ansehen“.", plan.platz) { plan.platz = it; merkenBald() }) }
        if (mu != null) {
            unten.addView(c.schalter("Musik am Ende ausblenden", "", plan.ausblenden) { plan.ausblenden = it })
            notiz = c.text("", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(2), dp(20), dp(6)) }; unten.addView(notiz); hinweis()
            if (!plan.getaktet && plan.clips.any { !it.video }) unten.addView(c.zeile(R.drawable.ic_auto, "Fotos auf die Musik verteilen", "Der Film endet dann mit der Musik") { verteilen() })
            unten.addView(c.zeile(R.drawable.ic_zu, if (plan.tonVideo != null) "Kein Hauptvideo mehr" else "Ohne Musik", if (plan.tonVideo != null) "Jedes Video bekommt seinen eigenen Ton zurück" else "") { ohneMusik() })
        }
        if (a.isDestroyed) return
    }
    private fun musikWaehlen(danach: () -> Unit = {}) { if (spielt) halt(); val a = context.act; a.mitAudio { a.schichtAuf(MusikWahl(context, mitVideo = true) { m -> musikNehmen(m, danach) }) } }
    private var gekuerzt = false
    private fun ohneMusik() { haupt.removeCallbacks(hoerEnde); if (spielt) halt(); mp?.release(); mp = null; verlauf.merken(); plan.zumTonSetzen(true); plan.hauptWeg(); if (plan.tonVideo != null) { plan.tonLaut = 1f; autoTon = -1f }; plan.dropWeg(); plan.musik = null; plan.imTakt = false; plan.roh = null; huelle = null; autoAus(); streifenNeu(); passen(); zeigeTeil(teil) }
    /** Welches der Videos im Film gibt den Ton? */
    private fun hauptWaehlen() { val c = context; val l = plan.clips.filter { it.video }.distinctBy { it.herkunft.id }; if (l.size == 1) { hauptVideo(l[0]); return }; val b = Blatt(c).titel("Hauptvideo", "Sein Ton läuft durch den ganzen Film. Die anderen sind still, bis du ihren Ton am Stück einschaltest."); l.take(40).forEach { k -> b.zeile(R.drawable.ic_film, k.herkunft.name.substringBeforeLast('.'), "Stück ${plan.clips.indexOf(k) + 1}, ${dauer(k.herkunft.dauer)}") { hauptVideo(k) } }; b.zeigen() }
    /** Der Ton von [k] läuft durch den ganzen Film. Das Bild bleibt, wo es ist, und passt weiter zum Ton; mit [lose] ist es frei. */
    private fun hauptVideo(k: Clip, lose: Boolean = false) { if (autoLaeuft) return; if (spielt) halt(); verlauf.merken(); musikNehmen(k.herkunft, {}, k, lose) }
    /** Bild und Ton trennen: Der Ton läuft weiter, das Bild lässt sich verschieben, kürzen, ersetzen */
    private fun trennen(k: Clip) { if (spielt) halt(); if (plan.zumTon(k)) { verlauf.merken(); plan.zumTonSetzen(); k.gleich = false; k.laut = 0f; spWeg(); streifenNeu(); passen(); zeige(); zeigeTeil(teil); Meldung.zeigen(context.act, "Getrennt. Der Ton läuft weiter, das Bild kannst du jetzt kürzen, verschieben oder ersetzen.", ms = 5000) } else hauptVideo(k, true) }
    private fun musikNehmen(m: Medium, danach: () -> Unit, /** Hauptvideo an dieser Stelle */ stelle: Clip? = null, lose: Boolean = false) { gekuerzt = false; val war = plan.imTakt; autoAus(); plan.zumTonSetzen(true); plan.hauptWeg(); if (plan.tonVideo != null && m.art != VIDEO) { plan.musikLaut = .8f; plan.tonLaut = 1f; autoTon = -1f }; plan.musik = m; plan.ziel = 0; plan.haelt = false; if (m.art == VIDEO) tonAusVideo(m); plan.dropWeg(); plan.musikAb = 0; plan.roh = null; plan.dBpm = 0f; plan.dMs = 0f; plan.imTakt = false; huelle = null
        // Das Bild soll bleiben, wie es ist: Der Ton beginnt so weit vorn im Video, dass er genau dort darunter liegt
        if (stelle != null) { val i = plan.clips.indexOf(stelle); if (i >= 0 && stelle.normal && stelle.kehr == 0) plan.musikAb = (stelle.von - plan.grenzen()[i] / 1000).coerceIn(0, maxOf(0, m.dauer - 1000)); val lang0 = stelle.frei; plan.zumTonSetzen(); gekuerzt = !lose && stelle.frei < lang0 - 500; if (lose) plan.clips.forEach { it.gleich = false }; spWeg(); streifenNeu(); passen(); zeige() }
        markieren(); zeigeTeil(teil); danach(); if (war || Profile.von(context, plan.profil)?.teil("film")?.optBoolean("imTakt") == true) taktAn { if (!war) Profile.von(context, plan.profil)?.let { folgeSetzen(it, true); streifenNeu(); passen() } } else reinhoeren() }
    /** Mehrere Lieder hintereinander: sammeln, ordnen, dann zu einem verbinden */
    private fun liederBlatt(l: List<Medium>, danach: () -> Unit) { if (spielt) halt(); val a = context.act; val c = context
        val b = Blatt(c).titel("Lieder im Film", "Piks hängt sie im Takt aneinander, mit weichem Übergang. Der Autoschnitt schneidet dann auf alle."); l.forEachIndexed { i, m -> b.zeile(R.drawable.ic_ton, "${i + 1}. ${m.name.substringBeforeLast('.')}", dauer(m.dauer) + if (l.size > 1) ", tippen zum Ordnen oder Entfernen" else "") { if (l.size < 2) { liederBlatt(l, danach); return@zeile }
                val e = Blatt(c).titel(m.name.substringBeforeLast('.')); fun tausch(k: Int) = l.toMutableList().also { it[i] = l[k]; it[k] = m }
                if (i > 0) e.zeile(R.drawable.ic_zurueck, "Früher") { liederBlatt(tausch(i - 1), danach) }; if (i < l.size - 1) e.zeile(R.drawable.ic_vor, "Später") { liederBlatt(tausch(i + 1), danach) }; e.zeile(R.drawable.ic_zu, "Aus dem Film nehmen") { liederBlatt(l.filterIndexed { k, _ -> k != i }, danach) }; e.zeigen() } }
        if (l.size < LiedReihe.HOECHSTENS) b.zeile(R.drawable.ic_plus, "Noch ein Lied dazu") { a.mitAudio { a.schichtAuf(MusikWahl(context, "Noch ein Lied") { m -> liederBlatt(l + m, danach) }) } }
        b.knoepfe(if (l.size > 1) "${l.size} Lieder nehmen" else "Dieses Lied nehmen", fest = true) { if (l.size == 1) { if (l[0].id != plan.musik?.id) musikNehmen(l[0], danach) else danach() } else reiheBauen(l, danach) }.zeigen() }
    private fun reiheBauen(l: List<Medium>, danach: () -> Unit) { val a = context.act; val app = a.applicationContext; val vor = plan.musik; Meldung.zeigen(a, "Die Lieder werden verbunden …", ms = 3000)
        Thread { val e = runCatching { Rechnet.mit("Die Lieder werden verbunden") { lf -> LiedFolge.reihe(app, l, lf) { weg || plan.musik !== vor } } }
            haupt.post { if (weg || plan.musik !== vor) return@post; val m = e.getOrNull(); if (m == null) { e.exceptionOrNull()?.let { android.util.Log.w("piks", "Liedreihe", it) }; Meldung.zeigen(a, (e.exceptionOrNull() as? Arbeit.Grund)?.message ?: "Die Lieder ließen sich nicht verbinden."); return@post }
                autoGanz = true; autoSek = minOf(LAENGSTENS, (m.dauer / 1000).toInt()); Meldung.zeigen(a, "${l.size} Lieder sind verbunden, zusammen ${dauer(m.dauer)}.", ms = 3000); musikNehmen(m, danach) } }.start() }
    /** Nur dieser Ton ist zu hören. Stücke aus demselben Video laufen ab jetzt genau dazu. */
    private fun tonAusVideo(m: Medium) { plan.musikLaut = 1f; plan.tonLaut = 1f; autoTon = 0f; plan.clips.forEach { it.laut = 0f }; autoGanz = true; plan.quellen = plan.quellen.filter { it.first != m.id }; for (k in plan.clips) if (k.m.id == m.id && k.normal) { k.gleich = true; k.laut = 0f }
        haupt.postDelayed({ if (!weg) Meldung.zeigen(context.act, if (plan.clips.any { it.m.id != m.id && it.m.id != Clip.TAFEL }) "Der Ton kommt jetzt durchgehend aus diesem Video. Die anderen sind still, einzeln einschalten kannst du sie unter „Schnitt“, „Ton“." + if (gekuerzt) " Das Hauptvideo zeigt die Stelle, die dort gerade klingt. Ganz zu sehen ist es, wenn es am Anfang steht." else "" else "Der Ton kommt jetzt aus diesem Video. Nimm noch andere Aufnahmen dazu, die darüber laufen.", ms = 5000) }, 400) }
    private fun zweitesLied(mu: Medium) { if (spielt) halt(); val a = context.act; a.schichtAuf(MusikWahl(context, "Zweites Lied") { m -> val start = plan.musikAbUs / 1000; val hoechst = minOf(maxOf(4000, plan.dauer - 1000), mu.dauer - start - 500); if (hoechst < 3000 || m.dauer < 4000) { Meldung.zeigen(a, "Dafür ist eines der Lieder oder der Film zu kurz."); return@MusikWahl }
            var im = (plan.dauer * 6 / 10).coerceIn(2000, hoechst); var ab2 = 0L; var blende = 3000L; val c = context; val b = Blatt(c).titel("Zweites Lied", m.name.substringBeforeLast('.')); fun wann(): String { return "Wechsel nach ${zehntel(im)} im Film" }; fun wo() = "Das zweite Lied steigt ein bei ${zehntel(ab2)}"
            b.dazu(c.schieber(wann(), (im - 2000f) / (hoechst - 2000), "Wechsel der Lieder") { v, _, t -> im = 2000 + (v * (hoechst - 2000)).toLong(); t.text = wann() }); b.dazu(c.schieber(wo(), 0f, "Einstieg ins zweite Lied") { v, _, t -> ab2 = (v * (m.dauer - 3000)).toLong(); t.text = wo() }); b.dazu(c.chips(listOf("Kurz überblenden", "3 Sekunden", "6 Sekunden"), 1) { blende = longArrayOf(800, 3000, 6000)[it] })
            b.dazu(c.text("Gewechselt wird auf dem Schlag, darum rücken beide Stellen von selbst ein wenig.", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(8), dp(20), dp(4)) }); b.knoepfe("Verbinden") { verbinden(mu, m, start + im, ab2, blende) }.zeigen() }) }
    private fun verbinden(a1: Medium, b1: Medium, wechsel: Long, ab2: Long, blende: Long) { val a = context.act; val app = a.applicationContext; Thread { val e = runCatching { Rechnet.mit("Die Lieder werden verbunden") { lf -> val m = LiedFolge.machen(app, a1, b1, wechsel, ab2, blende, lf) { weg || plan.musik !== a1 }; m to Lieder.gemerkt(m) } }
            haupt.post { if (weg || plan.musik !== a1) return@post; val r = e.getOrNull(); if (r == null) { e.exceptionOrNull()?.let { android.util.Log.w("piks", "Zweites Lied", it) }; Meldung.zeigen(a, (e.exceptionOrNull() as? Arbeit.Grund)?.message ?: "Die Lieder ließen sich nicht verbinden."); return@post }
                if (spielt) halt(); klickAus(); verlauf.merken(); val war = plan.getaktet; val halt = plan.drop; val start = plan.musikAbUs / 1000; autoAus(); plan.musik = r.first; plan.dBpm = 0f; plan.dMs = 0f; plan.roh = r.second; plan.imTakt = war && r.second != null; if (halt < 0) plan.musikAb = start; if (!plan.imTakt && war) { plan.dropWeg(); plan.musikAb = start }; huelle = null; markieren(); zeigeTeil(teil); hoeren {}; Meldung.zeigen(a, "Beide Lieder sind verbunden.", ms = 3000) } }.start() }
    private fun anfangSetzen(ms: Long) { if (plan.dropStueck >= 0) { markieren(); return }; plan.musikAb = ms; if (plan.getaktet) { val t = plan.takt!!; plan.musikAb = Math.round(t.zeit(t.naechsteEins(ms / 1000.0)) * 1000); markieren() } }
    private var notiz: TextView? = null
    private fun hinweis() { val mu = plan.musik ?: return; val rest = mu.dauer - plan.musikAbUs / 1000; notiz?.text = if (rest < plan.dauer - 500) "Die Musik reicht für ${dauer(rest)}, der Film dauert ${dauer(plan.dauer)}. Danach bleibt es still." else "Die Musik reicht für den ganzen Film." }
    private fun verteilen() {
        val mu = plan.musik ?: return; val fotos = plan.clips.filter { !it.video }; if (fotos.isEmpty()) return
        val je = ((mu.dauer - plan.musikAb - plan.clips.filter { it.video }.sumOf { it.frei }) / fotos.size).coerceIn(1500, 10000); fotos.forEach { it.von = 0; it.bis = je }
        markieren(); hinweis(); Meldung.zeigen(context.act, "Jedes Foto steht jetzt ${sek(je)}.")
    }
    private fun format() {
        val c = context
        if (plan.feldB == 0) unten.addView(c.chips(listOf("Quer 16:9", "Hoch 9:16", "Hoch 4:5", "Quadrat", "Quer 4:3", "Ultrabreit 21:9"), FORMATE.indexOf(plan.format)) { plan.format = FORMATE[it]; passen() }.apply { setPadding(0, dp(4), 0, 0) })
        unten.addView(c.chips(listOf("Einpassen", "Füllen"), if (plan.fuellen) 1 else 0) { plan.fuellen = it == 1; stueckPassen(); balkenBild.neu(); zeigeTeil(2) })
        if (!plan.fuellen) unten.addView(c.chips(listOf("Ränder weich", "Schwarz", "Andere Aufnahmen"), plan.balken) { plan.balken = it; balkenBild.neu(); zeigeTeil(2) })
        if (!plan.fuellen) { unten.addView(c.text("Bewegung in den Rändern, jede einzeln an und aus", 13f, Stil.MATT).apply { setPadding(dp(22), dp(6), dp(22), 0) }); 
            val regler = c.spalte(); fun reglerNeu() { regler.removeAllViews(); if (plan.randFx == 0) return
                fun stark() = "Stärke: ${Math.round(plan.randKraft * 100)} %"
                fun oft() = "Häufigkeit: " + (if (plan.randOft > .99f) "jedes Stück" else if (Math.round(plan.randOft * 100) == 50) "jedes zweite Stück" else "etwa ${Math.round(plan.randOft * 100)} % der Stücke")
                regler.addView(c.schieber(stark(), plan.randKraft / 2, "Stärke der Bewegung in den Rändern") { v, fertig, t -> plan.randKraft = maxOf(2, Math.round(v * 40)) / 20f; t.text = stark(); if (fertig) merkenBald() })
                regler.addView(c.schieber(oft(), plan.randOft, "Häufigkeit der Bewegung in den Rändern") { v, fertig, t -> plan.randOft = maxOf(2, Math.round(v * 20)) / 20f; t.text = oft(); if (fertig) merkenBald() }) }
            // Jede Bewegung einzeln an und aus; die Reihe bleibt dabei stehen
            val reihe = LinearLayout(c).apply { setPadding(dp(10), dp(6), dp(10), 0) }; fun bits() = RandWirkung.an(plan.randFx, plan.randMix)
            fun setzen(b: Int) { plan.randFx = RandWirkung.wahl(b); if (plan.randFx == RandWirkung.GEMISCHT) plan.randMix = b; for (j in 0..8) (reihe.getChildAt(j) as TextView).let { t -> if (j == 8) t.text = if (b == RandWirkung.ALLE) "Alle aus" else "Alle an" else { val an = b shr j and 1 == 1; t.setTextColor(if (an) Stil.GOLD else Stil.MATT); t.isSelected = an } }; reglerNeu() }
            for (j in 0..8) reihe.addView(TextView(c).apply { text = if (j < 8) RandWirkung.NAMEN[j + 2] else ""; textSize = 15f; typeface = Stil.schrift(context); setTextColor(Stil.MATT); gravity = Gravity.CENTER; minHeight = dp(44); minWidth = dp(48); setPadding(dp(11), 0, dp(11), 0); setOnClickListener { setzen(if (j < 8) bits() xor (1 shl j) else if (bits() == RandWirkung.ALLE) 0 else RandWirkung.ALLE); merkenBald() } })
            setzen(bits()); unten.addView(android.widget.HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(reihe) }); unten.addView(regler) }
        unten.addView(c.text(if (plan.fuellen) "Jedes Stück füllt das ganze Bild, dafür fällt am Rand etwas weg." else when (plan.balken) { 0 -> "Wo ein Stück nicht ins Format passt, kommt ein weicher Hintergrund aus dem eigenen Bild."; 1 -> "Wo ein Stück nicht ins Format passt, bleibt der Rand schwarz."; else -> "Wo ein Stück nicht ins Format passt, laufen in den Rändern andere Aufnahmen aus diesem Film mit. Bewegt zu sehen unter „Effekte“, „Film ansehen“." }, 13f, Stil.MATT).apply { setPadding(dp(20), dp(6), dp(20), dp(10)) })
        if (uebernehmen == null) unten.addView(c.zeile(R.drawable.ic_raster, "Kleines Fenster oder geteiltes Bild", "Dieser Film bekommt weitere Felder dazu") { if (spielt) halt(); klickAus(); entwurfMerken(); c.act.schichtAuf(FeldSeite(c, emptyList(), basis = plan.kopie())) })
    }

    // ---------- Übergänge und Effekte ----------
    private var nurEins = false
    private fun effekte() {
        val c = context; val nur = nurEins; if (jetzt == null) return; val mehr = c.spalte()
        fun wort(s: String) = unten.addView(c.text(s, 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(8), dp(20), 0) })
        unten.addView(c.chips(listOf("Alle Stücke", "Nur Stück ${wahl + 1}"), if (nur) 1 else 0) { if (spielt) halt(); nurEins = it == 1; zeigeTeil(4) })
        if (nur && wahl == 0) wort("Ein Übergang gehört zum Anfang eines Stücks. Das erste Stück hat keinen.")
        else { wort(if (nur) "Übergang von Stück $wahl zu Stück ${wahl + 1}" else "Übergang")
            unten.addView(c.chips(Wirkung.NAMEN, if (nur) plan.ueberVon(wahl) else plan.ueber.takeIf { plan.clips.all { k -> k.ueber < 0 } } ?: -1) { if (spielt) halt(); plan.hand = true; if (nur) jetzt?.ueber = it else { plan.ueber = it; plan.clips.forEach { k -> k.ueber = -1 } }; merkenBald() }) }
        wort("Effekte"); val an = { if (nur) plan.fxVon(wahl) else if (plan.clips.all { it.fx < 0 }) plan.fx else plan.clips.indices.filter { plan.clips[it].m.id != Clip.TAFEL }.map { plan.fxVon(it) }.reduceOrNull { a, b -> a and b } ?: 0 }
        fun mehrNeu() { mehr.removeAllViews(); if (plan.clips.indices.none { plan.fxVon(it) and Wirkung.STAND.inv() != 0 }) return
            if (plan.getaktet) mehr.addView(c.chips(listOf("Am Schnitt", "Jeder Takt", "Jeder Schlag"), plan.fxWo) { if (spielt) halt(); plan.fxWo = it; merkenBald() }) else mehr.addView(c.text("Ohne Takt wirken Effekte am Anfang des Stücks. Mit „Im Takt schneiden“ gehen sie auf jeden Schlag.", 13f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), 0) })
            mehr.addView(c.schieber("Stärke", plan.fxKraft, "Stärke der Effekte") { v, _, _ -> plan.fxKraft = v }) }
        val reihe = LinearLayout(c).apply { setPadding(dp(4), dp(4), dp(4), 0) }
        for ((bit, w) in Wirkung.EFFEKTE) reihe.addView(c.text(w, 14f, Stil.MATT, 500).apply { gravity = Gravity.CENTER; minHeight = dp(46); background = welle(); fun faerben() { val ja = an() and bit != 0; setTextColor(if (ja) Stil.GOLD else Stil.MATT); contentDescription = w + if (ja) ", an" else ", aus" }; faerben()
            setOnClickListener { if (spielt) halt(); val n = an() xor bit; val soll = n and bit; plan.hand = true; if (nur) jetzt?.fx = plan.fxVon(wahl) and bit.inv() or soll else { if (plan.clips.all { it.fx < 0 }) plan.fx = n else plan.clips.indices.forEach { i -> plan.clips[i].fx = plan.fxVon(i) and bit.inv() or soll } }; faerben(); mehrNeu(); merkenBald() } }, lin(0, INHALT, 1f))
        unten.addView(reihe); mehrNeu(); unten.addView(mehr)
        unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(8), dp(16), dp(4)); if (plan.clips.size > 1) addView(c.knopf("Übergang ansehen") { ansehen(false) }, lin(INHALT).apply { marginEnd = dp(10) }); addView(c.knopf("Film ansehen") { ansehen(true) }) })
        if (plan.musik != null && plan.clips.size > 1) unten.addView(c.zeile(R.drawable.ic_auto, "Passend zur Musik auswählen", "Meist harte Schnitte, Besonderes nur, wo die Musik etwas Neues bringt") { passend() })
        // Farben für den ganzen Film: eigene Looks zuerst, dann die Filter
        val farben = FrameLayout(c); unten.addView(c.text("Look für den ganzen Film", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(12), dp(20), 0) }); unten.addView(farben, lin(VOLL, dp(50)))
        Lager.io.execute { val eigene = runCatching { Looks.alle() }.getOrDefault(emptyList()); haupt.post { if (weg || farben.parent == null) return@post
            val l = listOf<Pair<String, Farbe?>>("Ohne" to null) + eigene.map { it.name to it.farbe } + Farbe.FILTER.drop(1).mapIndexed { i, x -> x.first to Farbe().apply { filter = i + 1 } }; val nun = plan.look?.schluessel()
            farben.addView(c.chips(l.map { it.first }, if (nun == null) 0 else l.indexOfFirst { it.second?.schluessel() == nun }) { i -> plan.look = l[i].second?.kopie(); lookZeigen(); merkenBald() }) } }
        val feuer = c.spalte(); fun feuerNeu() { feuer.removeAllViews(); if (plan.feuer <= 0f) return; feuer.addView(c.schieber("Stärke des Feuer-Looks", plan.feuer, "Stärke des Feuer-Looks") { v, _, _ -> plan.feuer = maxOf(.05f, v) })
            feuer.addView(c.chips(listOf("Ohne Lichtspuren", "Kurze Spuren", "Lange Spuren"), if (plan.spur <= 0f) 0 else if (plan.spur < 1f) 1 else 2) { plan.spur = floatArrayOf(0f, .5f, 1.6f)[it]; merkenBald() }) }
        unten.addView(c.schalter("Feuer-Look", "Flammen leuchten, der Hintergrund wird schwarz. Zu sehen unter „Film ansehen“.", plan.feuer > 0f) { plan.feuer = if (it) .7f else 0f; if (!it) plan.spur = 0f; feuerNeu(); merkenBald() }); feuerNeu(); unten.addView(feuer)
        if (plan.clips.map { it.herkunft.id }.distinct().size > 1) unten.addView(c.schalter("Farben angleichen", "Alle Aufnahmen sehen aus wie aus einer Kamera", plan.angleich) { plan.angleich = it; angleichen(); merkenBald() })
        unten.addView(c.schalter("Film weich beginnen und enden", "Aus dem Schwarzen und wieder hinein", plan.weich && !plan.hartEnde) { plan.weich = it; if (it) plan.hartEnde = false; merkenBald() })
        unten.addView(c.zeile(R.drawable.ic_album, "Vorlagen", "Diesen Edit merken oder einen gemerkten anwenden") { vorlagen() })
    }
    /** Die Farben schon in der Vorschau zeigen, mit derselben Tabelle wie im Film (ab Android 13) */
    private fun lookZeigen() { if (android.os.Build.VERSION.SDK_INT < 33) return; val f = plan.look?.takeIf { !it.leer }
        val e = if (f == null) null else runCatching { val n = Farbe.N; val s = android.graphics.RuntimeShader(LOOK); s.setInputShader("lut", android.graphics.BitmapShader(android.graphics.Bitmap.createBitmap(f.tabelle(), n * n, n, android.graphics.Bitmap.Config.ARGB_8888), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply { filterMode = android.graphics.BitmapShader.FILTER_MODE_LINEAR }); android.graphics.RenderEffect.createRuntimeShaderEffect(s, "bild") }.onFailure { android.util.Log.w("piks", "Look-Vorschau", it) }.getOrNull()
        for (v in listOf<View>(flaeche, standbild, balkenBild)) v.setRenderEffect(e) }
    private fun passend(saat: Long = System.currentTimeMillis()) { if (spielt) halt(); hoeren { val h = huelle!!; val g = plan.grenzen(); val a = plan.musikAbUs / 1e6; val stil = if (plan.dauer / plan.clips.size > 3500) AutoSchnitt.RUHIG else AutoSchnitt.TREIBEND
        AutoSchnitt.passend(h, DoubleArray(g.size) { a + g[it] / 1e6 }, plan.dropStueck, stil, saat).forEachIndexed { i, s -> plan.clips[i].ueber = s.ueber; plan.clips[i].fx = s.fx }; plan.hand = false; markieren(); zeigeTeil(teil)
        Meldung.zeigen(context.act, "Übergänge und Effekte sind gesetzt.", "Andere", 7000) { passend() } } }

    // ---------- Genau ansehen ----------
    @Volatile private var probeAb = true; private var probeFuer = ""; private var probt = false
    /** Rechnet die Vorschau mit demselben Zeichner wie der Film, nur kleiner: den Übergang am gewählten Stück oder den ganzen Film */
    private fun ansehen(ganz: Boolean) {
        val a = context.act; if (spielt) halt(); klickAus(); if (probt) { Meldung.zeigen(a, "Die Vorschau wird schon gerechnet."); return }; if (rechnet) { Meldung.zeigen(a, "Dieser Film wird gerade schon gespeichert."); return }; if (plan.imTakt && plan.takt == null) { Meldung.zeigen(a, "Piks hört sich noch das Lied an. Einen Moment."); return }
        val i = maxOf(1, wahl).coerceAtMost(plan.clips.size - 1); val p = if (ganz) plan.kopie() else ausschnitt(i); val wort = if (ganz) "Der ganze Film" else "Übergang von Stück $i zu Stück ${i + 1}"; val f = File(a.cacheDir, if (uebernehmen != null) "probe_e.mp4" else "probe.mp4"); val j = p.json() + p.nrAb
        val zeigen = { spWeg(); a.schichtAuf(ProbeSeite(context, f, wort, p.verhaeltnis)); zeige() }; if (j == probeFuer && f.exists()) { zeigen(); return }
        spWeg(); standbild.visibility = View.VISIBLE; probt = true; probeAb = false; probeFuer = ""; val app = a.applicationContext; Meldung.zeigen(a, if (ganz) "Die Vorschau wird gerechnet. Das dauert ungefähr so lange wie der Film." else "Der Übergang wird gerechnet …", "Stopp", 600000) { probeAb = true }
        Thread { val e = runCatching { Rechnet.mit("Vorschau wird gerechnet") { l -> f.delete(); FilmBau.schreiben(app, p, f, { probeAb }, 960) { _, x -> l.stand(x) } } }; if (e.isFailure) { f.delete(); e.exceptionOrNull().let { if (it !is InterruptedException) android.util.Log.w("piks", "Vorschau", it) } }
            haupt.post { probt = false; if (a.isDestroyed) return@post; if (weg) { Meldung.zeigen(a, "Vorschau gestoppt", ms = 1200); return@post }; if (e.isSuccess) { probeFuer = j; Meldung.zeigen(a, "Fertig", ms = 600); zeigen() } else { zeige(); Meldung.zeigen(a, if (probeAb) "Gestoppt" else (e.exceptionOrNull() as? Arbeit.Grund)?.message ?: "Die Vorschau ließ sich nicht rechnen.", ms = 3000) } } }.start()
    }
    /** Nur die Stelle um den Schnitt vor Stück [i], höchstens gut zwei Sekunden davor und danach */
    private fun ausschnitt(i: Int): FilmPlan { val p = plan.kopie(); val g = plan.grenzen(); val a = p.clips[i - 1]; val b = p.clips[i]; var start = plan.musikAbUs + g[i - 1]; p.nrAb = i - 1; val (qa, _) = plan.quelle(i - 1); a.von = if (a.video) qa else 0
        if (plan.getaktet) { val per = 60 / plan.takt!!.bpm; val n = maxOf(1, Math.ceil(2 / per).toInt()); val zuviel = a.schlaege - n; if (zuviel > 0 && a.rampe == 0) { val t = plan.takt!!; val s0 = t.naechster(start / 1e6); val weg = t.zeit(s0 + zuviel) - t.zeit(s0); if (a.video) a.von = minOf(a.m.dauer, a.von + (weg * 1000 * a.tempo).toLong()); a.schlaege = n; start += (weg * 1e6).toLong() }; if (b.rampe == 0) b.schlaege = minOf(b.schlaege, n); p.drop = -1.0 }
        else { if (a.video) { if (a.rampe == 0) { val neu = maxOf(a.von, a.bis - (2000 * a.tempo).toLong()); start += ((neu - a.von) / a.tempo).toLong() * 1000; a.von = neu } } else if (a.bis > 2000) { start += (a.bis - 2000) * 1000; a.bis = 2000 }; if (b.rampe == 0) b.bis = if (b.video) minOf(b.bis, b.von + (2200 * b.tempo).toLong()) else minOf(b.bis, 2200) }
        val weg = (start - plan.musikAbUs) / 1000; for (t in p.tonband.toList()) { val vorn = weg - t.ab; if (vorn >= t.lang - Tonband.KLEINST) p.tonband.remove(t) else if (vorn > 0) { t.von += vorn; t.ab = 0; t.ein = 0 } else t.ab = -vorn }
        p.clips.clear(); p.clips += listOf(a, b); p.musikAb = start / 1000; p.weich = false; p.ausblenden = false; return p }

    // ---------- Autoschnitt ----------
    private fun autoBlatt() {
        if (spielt) halt(); klickAus(); val c = context; if (plan.clips.none { it.m.id != Clip.TAFEL }) return; val mu = plan.musik; if (mu == null) { Meldung.zeigen(c.act, "Wähl zuerst das Lied für den Autoschnitt.", ms = 3000); musikWaehlen { haupt.postDelayed({ if (!weg) autoBlatt() }, 200) }; return }
        Lager.io.execute { val v = runCatching { Vorlagen.alle() }.getOrDefault(emptyList()); haupt.post { if (weg) return@post
            autoVorlage = v.firstOrNull { it.id == autoVorlage?.id }; val b = Blatt(c).titel("Autoschnitt", "Piks sucht die besten Stellen und schneidet sie auf „${mu.name.substringBeforeLast('.')}“. Danach kannst du alles ändern, und der Pfeil oben nimmt es zurück.")
            val videos = autoQuellen().mapNotNull { Tresor.medium(it.first) }.filter { it.art == VIDEO }; val anz = videos.sumOf { Momente.von(it.id).size }
            if (videos.isNotEmpty()) b.zeile(R.drawable.ic_herz, "Beste Momente", if (anz == 0) "Markiere, was sicher in den Film soll" else if (anz == 1) "1 Moment markiert, kommt sicher in den Film" else "$anz Momente markiert, kommen sicher in den Film") { spWeg(); c.act.schichtAuf(MomentSeite(c, videos) { if (!weg) { zeige(); autoBlatt() } }) }
            if (plan.tonVideo == null) Lieder.teile(mu).let { t -> b.zeile(R.drawable.ic_ton, if (t.size > 1) "${t.size} Lieder" else "Mehrere Lieder", if (t.size > 1) t.joinToString(", ") { it.name.substringBeforeLast('.') } else "Noch welche anhängen, für längere Filme") { liederBlatt(t) { haupt.postDelayed({ if (!weg) autoBlatt() }, 300) } } }
            val ganz = (mu.dauer / 1000).toInt(); autoWieFilm(); val hoch = minOf(ganz, LAENGSTENS); val tief = minOf(8, hoch); if (autoSek > hoch || autoGanz) autoSek = hoch
            fun lang(n: Int) = "Länge: " + if (n >= ganz) (if (plan.tonVideo != null) "das ganze Video" else "das ganze Lied") else if (n < 60) "etwa $n Sekunden" else "etwa ${dauer(n * 1000L)} Minuten"
            // die kurzen Längen bekommen auf dem Regler mehr Platz
            b.dazu(c.schieber(lang(autoSek), if (hoch == tief) 1f else Math.sqrt((autoSek - tief) / (hoch - tief).toDouble()).toFloat(), "Länge des Films") { x, _, t -> val n = (tief + (hoch - tief) * x * x).toInt(); autoSek = if (n >= hoch) hoch else if (n > 40) n / 5 * 5 else n; autoGanz = n >= hoch; autoNeu = true; plan.ziel = 0; t.text = lang(autoSek) })
            b.dazu(c.chips(listOf("Ruhig", "Treibend", "Wild"), autoStil) { autoStil = it })
            fun abst(x: Double) = "Schnitte: " + if (x == 1.0) "so oft, wie es zum Stil passt" else if (x < 1) "öfter, Stücke ${kommaZahl(x)}-mal so lang" else "seltener, Stücke ${kommaZahl(x)}-mal so lang"
            b.dazu(c.schieber(abst(autoAbstand), ABSTAND.indexOfFirst { it == autoAbstand }.coerceAtLeast(0) / (ABSTAND.size - 1f), "Abstand der Schnitte") { x, _, t -> autoAbstand = ABSTAND[Math.round(x * (ABSTAND.size - 1))]; if (autoAbstand != 1.0) autoZahl = 0; t.text = abst(autoAbstand) + if (autoAbstand > 1 && autoJede && autoQuellen().size > 2) ". „Jede Aufnahme zeigen“ braucht trotzdem genug Stücke" else "" })
            if (plan.tonVideo != null) { b.dazu(c.text("Das Video, von dem der Ton kommt. Wo es zu sehen ist, passen Bild und Ton genau zusammen.", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(6), dp(20), 0) }); b.dazu(c.chips(listOf("Nicht zeigen", "Ab und zu zeigen", "Oft zeigen"), autoSelbst) { autoSelbst = it }) }
            autoQuellen().size.let { n -> if (n > 2) b.dazu(c.schalter("Jede Aufnahme zeigen", "Alle $n mindestens einmal, soweit die Länge reicht", autoJede) { autoJede = it }) }
            b.dazu(c.chips(listOf("Beginnt sofort", "Ruhiger Einstieg", "Einstieg mit Titel"), autoAnfang) { autoAnfang = it; if (it == 2) Blatt.eingabe(c, "Titel des Films", autoTitel, "Zum Beispiel: Feuer am Eisbach", "Übernehmen") { t -> autoTitel = t.trim() } })
            b.dazu(c.chips(listOf("Blendet aus", "Ruhiger Ausklang", "Endet auf dem Schlag"), autoEnde) { autoEnde = it })
            if (autoTon < 0) autoTon = if (plan.quellen.isEmpty()) 0f else plan.tonLaut; if (videos.isNotEmpty()) { if (plan.tonVideo == null) b.dazu(Pegel(c, "Originalton", autoTon, 2f) { v, _ -> autoTon = v }); b.dazu(Pegel(c, if (plan.tonVideo != null) "Ton des Hauptvideos" else "Musik", plan.musikLaut) { v, _ -> plan.musikLaut = v }) }
            fun zahl(n: Int) = "Schnitte: " + if (n == 0) "passend zur Musik" else "etwa $n"
            b.klappe("Feiner einstellen", "Schnitte, Zeitlupe, Drop" + if (v.isEmpty()) "" else ", Vorlage", autoFein, { autoFein = it }) { s ->
                s.addView(c.schieber(zahl(autoZahl), if (autoZahl == 0) 0f else autoZahl / 60f, "Zahl der Schnitte") { x, _, t -> autoZahl = Math.round(x * 60).let { if (it < 2) 0 else it }; if (autoZahl > 0) autoAbstand = 1.0; t.text = zahl(autoZahl) })
                s.addView(c.chips(listOf("Keine Zeitlupe", "Wenig Zeitlupe", "Viel Zeitlupe"), autoLupe) { autoLupe = it })
                if (v.isNotEmpty()) s.addView(c.chips(listOf("Ohne Vorlage") + v.map { it.name }, v.indexOfFirst { it.id == autoVorlage?.id } + 1) { autoVorlage = v.getOrNull(it - 1) })
                s.addView(c.schalter("Drop einbauen", "Die stärkste Stelle liegt genau dort, wo die Musik losgeht", autoDrop) { autoDrop = it }) }
            b.knoepfe("Los", fest = true) { auto(if (plan.quellen.isEmpty()) 1 else System.currentTimeMillis()) }.zeigen() } }
    }
    /** das ganze Material: was der erste Autoschnitt hatte, dazu inzwischen Hinzugefügtes */
    private fun autoQuellen(): List<Triple<Long, Long, Long>> { val schon = plan.quellen; val da = schon.map { it.first }.toHashSet(); val neu = plan.clips.filter { it.herkunft.id != Clip.TAFEL && it.herkunft.id !in da }.groupBy { it.herkunft.id }.map { (id, l) -> Triple(id, l.minOf { if (it.ur != null) it.urVon else it.von }, l.maxOf { if (it.ur != null) it.urBis else it.bis }) }; return (schon + neu).filter { Lager.nachId.containsKey(it.first) && it.first != plan.tonVideo?.id }.take(MATERIAL) }
    // Gesperrte Stücke behalten ihren Platz in der Musik, ohne Takt ihren Platz im Film
    private class Gesperrt(val k: Clip, val schlag: Long, val schlaege: Long, val ms: Long, val lang: Long)
    private fun gesperrte(): List<Gesperrt> { if (plan.clips.none { it.fest }) return emptyList(); val g = plan.grenzen(); val takt = plan.getaktet; var b = if (takt) plan.erster.toLong() else 0L
        return plan.clips.mapIndexedNotNull { i, k -> val hier = b; b += maxOf(1, k.schlaege); if (!k.fest) null else { val n = k.kopie(); n.drop = false; val (v, e) = plan.quelle(i); if (k.video) { n.von = v; n.bis = maxOf(v + 100, e) } else n.bis = (g[i + 1] - g[i]) / 1000; Gesperrt(n, if (takt) hier else -1, if (takt) maxOf(1, k.schlaege).toLong() else 0, g[i] / 1000, (g[i + 1] - g[i]) / 1000) } } }
    private fun einsetzen(l: List<Gesperrt>) { if (l.isEmpty()) return; val alt = plan.clips.toList()
        if (plan.getaktet) { val t = plan.takt!!; val per = 60000 / t.bpm; val e = plan.erster; val dropB = if (plan.drop >= 0) t.naechster(plan.drop / 1000) - e else -1
            val teile = Sperre.einsetzen(alt.map { maxOf(1, it.schlaege).toLong() }, l.map { (if (it.schlag >= 0) it.schlag - e else Math.round(it.ms / per)) to if (it.schlag >= 0) it.schlaege else maxOf(1, Math.round(it.lang / per)) })
            plan.clips.clear(); var b = 0L; var da = false; for (x in teile) { val k = if (x.alt >= 0) alt[x.alt].kopie() else l[x.fest].k; if (x.alt >= 0 && x.vorn > 0) { if (k.video) k.von = (k.von + x.vorn * per * k.mittel(k.schlaege)).toLong().coerceAtMost(maxOf(0, k.m.dauer - 200)); k.ueber = Wirkung.HART }; k.schlaege = x.lang.toInt(); k.drop = b == dropB.toLong(); da = da || k.drop; plan.clips += k; b += x.lang }
            if (dropB >= 0 && !da) { plan.drop = -1.0; plan.musikAb = Math.round(t.zeit(e) * 1000) } }
        else { val teile = Sperre.einsetzen(alt.map { maxOf(1, it.frei) }, l.map { it.ms to it.lang }, 250); plan.clips.clear()
            for (x in teile) { val k = if (x.alt >= 0) alt[x.alt].kopie() else l[x.fest].k; if (x.alt >= 0) { if (k.video) { val f = k.mittel(0); k.von = (k.von + x.vorn * f).toLong().coerceAtMost(maxOf(0, k.m.dauer - 200)); k.bis = minOf(k.m.dauer, (k.von + x.lang * f).toLong()) } else k.bis = x.lang; if (x.vorn > 0) k.ueber = Wirkung.HART }; plan.clips += k } }
        while (plan.clips.size > MAX) plan.clips.removeAt(plan.clips.indexOfLast { !it.fest }) ; plan.clips.forEachIndexed { i, k -> if (k.fest) android.util.Log.i("piks", "Gesperrt in Stück ${i + 1}: ${k.m.name} ab ${k.von}, Schläge ${k.schlaege}") } }
    private var autoLief = false; /** Am Regler wurde eine andere Länge verlangt */ private var autoNeu = false
    /** Steht die Länge des Films fest, wird auch der nächste Schnitt so lang */
    private fun autoWieFilm() { if (!autoNeu && plan.haelt && plan.clips.size > 1) { autoGanz = false; autoSek = maxOf(8, Math.round(plan.dauer / 1000f)) } }
    /** Mit geändertem Material neu schneiden. Kommt der Film aus einem Entwurf, bleiben Länge und Originalton, wie sie waren. */
    private fun neuSchneiden() { if (!autoLief) { autoGanz = false; autoSek = maxOf(8, Math.round(plan.dauer / 1000f)); autoTon = plan.tonLaut; if (plan.fxWo == Wirkung.JE_SCHLAG) autoStil = AutoSchnitt.WILD }; auto(System.currentTimeMillis()) }
    private fun auto(saat: Long) {
        if (autoLaeuft) return; val a = context.act; val mu = plan.musik ?: return; if (spielt) halt(); klickAus(); spWeg(); zeige()
        val q = autoQuellen(); if (q.isEmpty()) { if (plan.tonVideo != null) Meldung.zeigen(a, "Der Ton kommt schon aus diesem Video. Nimm andere Aufnahmen dazu, die Piks darüberlegen kann.", "Dazunehmen", 8000) { mehrDazu() }; return }; if (plan.clips.isNotEmpty() && plan.clips.all { it.fest }) { Meldung.zeigen(a, "Alle Stücke sind gesperrt. Entsperre welche, dann schneidet Piks neu."); return }
        val belegt = plan.clips.filter { it.fest && it.video && it.kehr == 0 }.mapNotNull { k -> q.indexOfFirst { it.first == k.m.id }.takeIf { it >= 0 }?.let { longArrayOf(it.toLong(), k.von, k.bis) } }
        val medien = q.map { Tresor.medium(it.first)!! }; val vorlage = autoVorlage; val stil = autoStil; autoWieFilm(); val soll = if (!autoNeu && plan.haelt && plan.clips.size > 1) plan.dauer else 0L; /* gekürzte Musik: der neue Schnitt wird genauso lang */ gekuerzteMusik().let { if (it > 0 && !autoNeu) { autoGanz = false; autoSek = maxOf(8, Math.round(it / 1000f)); plan.ziel = it } }; if (autoGanz) autoSek = minOf(LAENGSTENS, (mu.dauer / 1000).toInt()); val sek = if (autoSek >= mu.dauer / 1000) mu.dauer / 1000.0 else if (soll >= 8000) soll / 1000.0 else autoSek.toDouble(); val anzahl = if (autoZahl == 0) 0 else autoZahl + 1; val lupe = autoLupe; val anfang = autoAnfang; val ende = autoEnde; val filmtitel = autoTitel; val ton = maxOf(0f, autoTon); val lautVon = plan.clips.filter { it.video }.groupBy { it.m.id }.mapValues { (_, l) -> l.first().laut.takeIf { v -> l.all { it.laut == v } } ?: if (plan.tonVideo != null) 0f else 1f }; val stumm = plan.tonVideo != null; val momente = medien.map { if (it.art == VIDEO) Momente.von(it.id) else emptyList() }; val mitDrop = autoDrop; val selbst = autoSelbst; val jede = autoJede && q.size > 2; val abstand = autoAbstand; val app = a.applicationContext; autoLaeuft = true; Wach.halten(this, "auto", true); autoLief = true; sichern.alpha = .4f
        hoeren { val h = huelle!!; val fest = plan.takt
            Thread { val e = runCatching { Rechnet.mit("Piks sieht sich deine Aufnahmen an") { lf ->
                    val halt = { weg || plan.musik !== mu }; val quellen = AutoQuellen.holen(app, q, medien, momente, lf, halt)
                    val t = fest ?: Lieder.takt(mu, h); val dr = if (t != null && mitDrop) Takt.drops(h, t) else emptyList()
                    fun los(s: Int, ab: Double = abstand) = AutoSchnitt.machen(h, t, dr, quellen, s, sek, mitDrop, vorlage?.schlaege, MAX, saat, anzahl, lupe, belegt, anfang > 0, ende == 1, jede, ab)
                    // Ein langes Lied bekäme zu viele Stücke: dann ruhiger schneiden, statt den Film früher enden zu lassen
                    var x = los(stil); var s = stil; while (x != null && x.teile.size >= MAX && s > 0 && !halt()) x = los(--s); var ab = maxOf(1.0, abstand); while (x != null && x.teile.size >= MAX && ab < 12 && !halt()) { ab *= 1.5; x = los(s, ab) }; t to (x ?: throw IllegalStateException("nichts")) } }
                haupt.post { autoLaeuft = false; Wach.halten(this, "auto", false); sichern.alpha = 1f; if (weg || plan.musik !== mu) return@post; val r = e.getOrNull(); if (r == null) { e.exceptionOrNull()?.let { android.util.Log.w("piks", "Autoschnitt", it) }; Meldung.zeigen(a, "Der Autoschnitt hat hier nicht geklappt. Von Hand geht es weiter."); return@post }
                    val (t, x) = r; if (spielt) halt(); spWeg(); val gesperrt = gesperrte(); plan.quellen = q; plan.clips.clear(); plan.dropWeg()
                    for (s in x.teile) plan.clips += Clip(medien[s.quelle]).also { k -> k.von = s.von; k.bis = s.bis; k.schlaege = s.platz.schlaege; k.ueber = s.platz.ueber; k.fx = s.platz.fx; if (k.video) { k.rampe = s.platz.rampe; k.tempo = s.platz.tempo }; k.drop = s.platz.drop; k.laut = lautVon[k.m.id] ?: if (stumm) 0f else 1f }
                    // Das Tonvideo dazwischen, genau an der Stelle, die gerade klingt
                    plan.tonVideo?.let { tv -> if (selbst > 0) x.teile.forEachIndexed { i, s -> if (!s.platz.moment && i % (if (selbst == 2) 2 else 4) == 0) { val o = plan.clips[i]; val l = Math.round(s.platz.lang * 1000); plan.clips[i] = Clip(tv).also { k -> k.gleich = true; k.von = Math.round(s.platz.von * 1000).coerceIn(0, maxOf(0, tv.dauer - l)); k.bis = k.von + l; k.schlaege = o.schlaege; k.ueber = o.ueber; k.fx = o.fx; k.drop = o.drop; k.laut = 0f } } } }
                    if (t != null) { if (plan.roh == null) plan.roh = t; plan.imTakt = true } else plan.imTakt = false
                    val langSoll = Math.round(sek * 1000); plan.haelt = true; autoNeu = false
                    plan.musikAb = Math.round(x.start * 1000); plan.drop = if (x.drop >= 0) x.drop * 1000 else -1.0; plan.hand = false; plan.ueber = Wirkung.HART; plan.fx = 0; plan.fxWo = if (stil == AutoSchnitt.WILD) Wirkung.JE_SCHLAG else Wirkung.JE_TAKT; plan.fxKraft = if (stil == AutoSchnitt.WILD) .7f else .5f; if (!stumm) plan.tonLaut = ton; plan.ausblenden = ende != 2; plan.hartEnde = ende == 2; if (ende == 1) plan.weich = true
                    if (vorlage == null) Profile.von(a, plan.profil)?.let { wirkungSetzen(it); if (it.teil("film").optBoolean("hand")) folgeSetzen(it, false) }
                    vorlage?.let { it.anwenden(plan, false); lookZeigen() }; x.teile.forEachIndexed { i, s -> if (s.platz.moment) plan.clips.getOrNull(i)?.takeIf { it.video }?.let { it.rampe = s.platz.rampe; it.tempo = s.platz.tempo } }   // sonst rutschte der markierte Moment aus dem Bild
                    if (anfang == 2 && filmtitel.isNotEmpty()) plan.clips.firstOrNull()?.titel = Titel(filmtitel, ganz = false); einsetzen(gesperrt); if (soll > 0) plan.halten(plan.kopie(), langSoll); angleichen(); wahl = 0; streifenNeu(); passen(); zeige(); zeigeTeil(teil); android.util.Log.i("piks", "Autoschnitt ${plan.clips.size} Stücke, Drop ${plan.drop}, Takt ${plan.getaktet}"); x.teile.forEachIndexed { i, s -> if (s.platz.moment) android.util.Log.i("piks", "Moment in Stück ${i + 1}: ${s.von} bis ${s.bis}, Tempo ${s.platz.tempo}, Rampe ${s.platz.rampe}, Drop ${s.platz.drop}") }
                    Meldung.zeigen(a, "${plan.clips.size} Stücke, ${sek(plan.dauer)}. " + momente.sumOf { it.size }.let { g -> if (g == 0) (if (plan.tonVideo != null) "Der Ton kommt durchgehend aus einem Video." else if (ton == 0f) "Der Originalton ist aus." else "Zeitlupen laufen ohne Originalton.") else if (x.momente >= g) (if (g == 1) "Dein Moment ist drin." else "Alle $g Momente sind drin.") else "${x.momente} von $g Momenten sind drin. Mach den Film länger für mehr." } + (if (!jede) "" else plan.clips.map { it.m.id }.toHashSet().let { d -> q.count { it.first in d } }.let { n -> val da = q.size - x.doppelt; if (n >= da) " Alle $da Aufnahmen sind drin." else " $n von $da Aufnahmen sind drin. Ein längeres Lied zeigt mehr." }) + (if (x.doppelt == 0) "" else if (x.doppelt == 1) " Eine doppelte blieb draußen." else " ${x.doppelt} doppelte blieben draußen."), "Andere Version", 12000) { auto(System.currentTimeMillis()) } } }.start() }
    }

    // ---------- Profile ----------
    private fun werteLesen() = JSONObject().put("film", JSONObject().put("format", plan.format).put("fuellen", plan.fuellen).put("balken", plan.balken).put("randFx", plan.randFx).put("randKraft", plan.randKraft.toDouble()).put("randOft", plan.randOft.toDouble()).put("randMix", plan.randMix).put("weich", plan.weich).put("hartEnde", plan.hartEnde).put("ueber", plan.ueber).put("fx", plan.fx).put("fxWo", plan.fxWo).put("kraft", plan.fxKraft.toDouble()).put("filter", plan.look?.filter ?: 0).put("look", plan.look?.let { JSONObject(Looks.text(it)) } ?: "").put("feuer", plan.feuer.toDouble()).put("spur", plan.spur.toDouble()).put("musikLaut", plan.musikLaut.toDouble()).put("tonLaut", (if (autoTon >= 0) autoTon else plan.tonLaut).toDouble()).put("ausblenden", plan.ausblenden).put("platz", plan.platz).put("angleich", plan.angleich).also { if (plan.musik != null) it.put("imTakt", plan.imTakt); it.put("hand", plan.hand); val l = plan.clips.indices.map { i -> listOf(if (i == 0) plan.clips[0].ueber.let { u -> if (u >= 0) u else plan.ueber } else plan.ueberVon(i), plan.fxVon(i), if (plan.getaktet) plan.clips[i].schlaege else 0) }
            if (l.size > 1) it.put("folge", JSONArray((if (l.drop(1).distinct().size == 1) l.takeLast(1) else l.take(64)).map { x -> JSONArray(x) })); plan.clips.takeIf { plan.tonVideo == null }?.map { k -> k.laut }?.distinct()?.singleOrNull()?.let { x -> it.put("stueckLaut", x.toDouble()) } })
        .put("auto", JSONObject().put("stil", autoStil).put("schnitte", autoZahl).put("abstand", autoAbstand).put("zeitlupe", autoLupe).put("ohne", laengenAus).put("drop", autoDrop).put("selbst", autoSelbst).put("jede", autoJede).put("einstieg", autoAnfang > 0).put("ausklang", autoEnde == 1).also { val mu = plan.musik; if (mu != null) it.put("sekunden", autoSek).put("ganz", autoGanz || autoSek >= mu.dauer / 1000) })
        .put("sichern", JSONObject().put("kante", Einst.p(context).getInt("film_kante", 1920)).put("klein", Einst.p(context).getBoolean("film_klein", false)))
    /** Übergänge und Effekte des Profils, die für jedes Stück gelten sollen */
    private fun wirkungSetzen(p: Profil) { val f = p.teil("film"); if (p.ueberEigen) { plan.ueber = f.optInt("ueber").coerceIn(0, 7); plan.clips.forEach { it.ueber = -1 } }; if (p.fxEigen) { plan.fx = f.optInt("fx").coerceIn(0, 15); plan.fxWo = f.optInt("fxWo", plan.fxWo).coerceIn(0, 2); plan.fxKraft = f.optDouble("kraft", plan.fxKraft.toDouble()).toFloat().coerceIn(0f, 1f); plan.clips.forEach { it.fx = -1 } } }
    /** Übergang, Effekte und Länge im Takt Stück für Stück; hat der Film mehr Stücke als das Profil, geht es dort von vorn los */
    private fun folgeSetzen(p: Profil, auchTakt: Boolean) { val f = p.teil("film"); val l = f.optJSONArray("folge") ?: return; if (l.length() == 0) return; if (f.optBoolean("hand")) { plan.fxWo = f.optInt("fxWo", plan.fxWo).coerceIn(0, 2); plan.fxKraft = f.optDouble("kraft", plan.fxKraft.toDouble()).toFloat().coerceIn(0f, 1f) }
        plan.hand = f.optBoolean("hand"); val eins = l.length() == 1   // überall gleich: dann ist es die Einstellung für den ganzen Film
        if (eins) l.optJSONArray(0)?.let { x -> plan.ueber = x.optInt(0, plan.ueber).coerceIn(0, 7); plan.fx = x.optInt(1, plan.fx).coerceIn(0, 15) }
        plan.clips.forEachIndexed { i, k -> if (k.fest) return@forEachIndexed; val x = l.optJSONArray(i % l.length()) ?: return@forEachIndexed; k.ueber = if (eins) -1 else x.optInt(0, -1).coerceIn(-1, 7); k.fx = if (eins) -1 else x.optInt(1, -1).coerceIn(-1, 15); if (auchTakt && plan.getaktet && !k.drop) x.optInt(2).let { if (it in 1..256) k.schlaege = it } } }
    private fun werteSetzen(p: Profil) { val f = p.teil("film"); fun laut(k: String, v: Float) = f.optDouble(k, v.toDouble()).toFloat().coerceIn(0f, 2f)
        f.optInt("format", plan.format).let { if (it in FORMATE) plan.format = it }; plan.fuellen = f.optBoolean("fuellen", plan.fuellen); plan.balken = f.optInt("balken", plan.balken).coerceIn(0, 2); plan.randFx = f.optInt("randFx", plan.randFx).coerceIn(RandWirkung.NAMEN.indices); plan.randKraft = f.optDouble("randKraft", plan.randKraft.toDouble()).toFloat().coerceIn(0f, 2f); plan.randMix = f.optInt("randMix", plan.randMix) and RandWirkung.ALLE; plan.randOft = f.optDouble("randOft", plan.randOft.toDouble()).toFloat().coerceIn(0f, 1f); plan.weich = f.optBoolean("weich", plan.weich); plan.hartEnde = f.optBoolean("hartEnde", plan.hartEnde); plan.ueber = f.optInt("ueber", plan.ueber).coerceIn(0, 7); plan.fx = f.optInt("fx", plan.fx).coerceIn(0, 15); wirkungSetzen(p)
        if (f.has("filter")) { val n = f.optInt("filter").coerceIn(0, Farbe.FILTER.size - 1); plan.look = (f.optJSONObject("look")?.let { o -> runCatching { Looks.lies(o.toString()) }.getOrNull() }?.takeIf { it.filter == n } ?: Farbe().apply { filter = n }).takeIf { !it.leer } }
        plan.feuer = laut("feuer", plan.feuer).coerceAtMost(1f); plan.spur = laut("spur", plan.spur); if (plan.tonVideo == null) { plan.musikLaut = laut("musikLaut", plan.musikLaut); plan.tonLaut = laut("tonLaut", plan.tonLaut) }; plan.ausblenden = f.optBoolean("ausblenden", plan.ausblenden); plan.platz = f.optBoolean("platz", plan.platz); plan.angleich = f.optBoolean("angleich", plan.angleich); plan.profil = p.id
        val s = p.teil("sichern"); val e = Einst.p(context).edit(); if (s.optInt("kante") in listOf(1280, 1920, 2560, 3840)) e.putInt("film_kante", s.optInt("kante")); if (s.has("klein")) e.putBoolean("film_klein", s.optBoolean("klein")); e.apply() }
    private fun autoSetzen(p: Profil) { val a = p.teil("auto"); autoStil = a.optInt("stil", autoStil).coerceIn(0, 2); autoSek = a.optInt("sekunden", autoSek).coerceIn(8, LAENGSTENS); autoGanz = a.optBoolean("ganz"); autoZahl = a.optInt("schnitte", autoZahl).coerceIn(0, 60); autoAbstand = a.optDouble("abstand", autoAbstand).let { w -> ABSTAND.minByOrNull { Math.abs(it - w) }!! }; autoLupe = a.optInt("zeitlupe", autoLupe).coerceIn(0, 2); autoDrop = a.optBoolean("drop", autoDrop); if (a.optInt("ohne", -1) in 0..126) laengenAus = a.getInt("ohne"); autoSelbst = a.optInt("selbst", autoSelbst).coerceIn(0, 2); autoAnfang = if (!a.optBoolean("einstieg")) 0 else if (autoAnfang == 2) 2 else 1; autoEnde = if (a.optBoolean("ausklang")) 1 else if (p.teil("film").optBoolean("hartEnde")) 2 else 0; if (p.teil("film").has("tonLaut") && plan.tonVideo == null) autoTon = p.teil("film").optDouble("tonLaut", 1.0).toFloat().coerceIn(0f, 2f) }
    private fun profilZeile() { val c = context; val p = Profile.von(c, plan.profil)
        unten.addView(c.zeile(R.drawable.ic_einst, if (p == null) "Profil" else "Profil „${p.name}“", if (p == null) "Einstellungen speichern oder laden" else if (p.geaendert(werteLesen())) "Danach geändert" else "Geladen") { profilBlatt() }) }
    private fun profilBlatt() { if (spielt) halt(); klickAus(); val c = context; val l = Profile.alle(c); val jetzt = Profile.von(c, plan.profil)
        val b = Blatt(c).titel("Profile", "Ein Profil merkt sich Format, Takt, Autoschnitt, Übergänge und Effekte, Farben, Lautstärken und die Größe beim Speichern. Aufnahmen und Musik bleiben, wie sie sind.")
        for (p in l) b.zeile(if (p.id == jetzt?.id) R.drawable.ic_haken else R.drawable.ic_einst, p.name, p.text()) { profilLaden(p) }
        if (jetzt != null && jetzt.geaendert(werteLesen())) b.zeile(R.drawable.ic_zuruecksetzen, "„${jetzt.name}“ auf jetzigen Stand bringen") { Profile.setze(c, jetzt.id, jetzt.name, werteLesen()); zeigeTeil(teil); Meldung.zeigen(c.act, "„${jetzt.name}“ ist auf dem jetzigen Stand.") }
        b.zeile(R.drawable.ic_plus, "Jetzige Einstellungen speichern") { Blatt.eingabe(c, "Einstellungen als Profil speichern", "", "Zum Beispiel: Feuer, 16:9", "Speichern") { n -> if (n.isNotBlank()) profilMerken(n.trim()) } }
        if (l.isNotEmpty()) b.zeile(R.drawable.ic_stift, "Profile verwalten", "Umbenennen, löschen, für neue Filme voreinstellen") { profileVerwalten() }; b.zeigen() }
    private fun profilMerken(n: String) { val c = context; val alt = Profile.alle(c).firstOrNull { it.name.equals(n, true) }
        fun los() { if (alt == null && Profile.alle(c).size >= Profile.HOECHSTENS) { Meldung.zeigen(c.act, "Mehr als ${Profile.HOECHSTENS} Profile gehen nicht."); return }; val id = Profile.setze(c, alt?.id, alt?.name ?: n, werteLesen()); plan.profil = id; merkenBald(); zeigeTeil(teil); val name = alt?.name ?: n
            if (Profile.neu(c)?.id == id) Meldung.zeigen(c.act, "Profil „$name“ gespeichert.") else Meldung.zeigen(c.act, "Profil „$name“ gespeichert.", "Immer nehmen", 9000) { Profile.neuSetzen(c, id); Meldung.zeigen(c.act, "„$name“ gilt ab jetzt für jeden neuen Film.") } }
        if (alt == null) los() else Blatt.frage(c, "„${alt.name}“ überschreiben?", "So heißt schon ein Profil. Es bekommt dann die jetzigen Einstellungen.", "Überschreiben") { los() } }
    private fun profilLaden(p: Profil) { val a = context.act; if (autoLaeuft) return; werteSetzen(p); autoSetzen(p); val soll = p.teil("film").opt("imTakt"); p.teil("auto").let { if (it.has("jede")) autoJede = it.optBoolean("jede") }; if (plan.tonVideo == null) p.teil("film").optDouble("stueckLaut", -1.0).let { x -> if (x >= 0) plan.clips.forEach { k -> if (!k.gleich) k.laut = x.toFloat().coerceAtMost(2f) } }; val gleich = soll !is Boolean || soll == plan.imTakt; folgeSetzen(p, gleich); lookZeigen(); if (plan.angleich) angleichen(); balkenBild.neu(); streifenNeu(); passen(); zeige(); zeigeTeil(teil); val mu = plan.musik
        if (mu != null && soll is Boolean && soll != plan.imTakt) { if (soll) taktAn { folgeSetzen(p, true); streifenNeu(); passen() } else { plan.imTakt = false; markieren(); zeigeTeil(teil); zeige() } }
        if (mu == null) Meldung.zeigen(a, "„${p.name}“ ist geladen.") else Meldung.zeigen(a, "„${p.name}“ ist geladen.", "Schneiden", 9000) { auto(if (plan.quellen.isEmpty()) 1 else System.currentTimeMillis()) } }
    private fun profileVerwalten() { val c = context; val neu = Profile.neu(c)?.id; val b = Blatt(c).titel("Profile verwalten", "Ist der PC verbunden, stehen dieselben Profile auch dort."); for (p in Profile.alle(c)) b.zeile(R.drawable.ic_einst, p.name, p.text() + if (p.id == neu) "\nGilt für jeden neuen Film" else "") { profilEins(p) }; b.zeigen() }
    private fun profilEins(p: Profil) { val c = context; val neu = Profile.neu(c)?.id == p.id
        Blatt(c).titel(p.name, p.text()).zeile(R.drawable.ic_herz, if (neu) "Nicht mehr für neue Filme" else "Für jeden neuen Film nehmen", if (neu) "Neue Filme beginnen wieder mit den Grundwerten" else "Neue Filme beginnen gleich mit diesen Einstellungen") { Profile.neuSetzen(c, if (neu) "" else p.id); Meldung.zeigen(c.act, if (neu) "Neue Filme beginnen wieder mit den Grundwerten." else "„${p.name}“ gilt ab jetzt für jeden neuen Film.") }
            .zeile(R.drawable.ic_stift, "Umbenennen") { Blatt.eingabe(c, "Profil umbenennen", p.name, "Name", "Umbenennen") { n -> if (n.isNotBlank()) { if (Profile.alle(c).any { it.id != p.id && it.name.equals(n.trim(), true) }) Meldung.zeigen(c.act, "So heißt schon ein anderes Profil.") else { Profile.setze(c, p.id, n); zeigeTeil(teil) } } } }
            .zeile(R.drawable.ic_muell, "Profil löschen", "Filme bleiben, wie sie sind", farbe = Stil.WARN) { Profile.weg(c, p.id); zeigeTeil(teil); Meldung.zeigen(c.act, "Profil gelöscht") }.zeigen() }

    // ---------- Vorlagen ----------
    private fun vorlagen() { if (spielt) halt(); val c = context
        Lager.io.execute { val l = runCatching { Vorlagen.alle() }.getOrDefault(emptyList()); haupt.post { if (weg) return@post; val b = Blatt(c).titel("Vorlagen", "Eine Vorlage merkt sich Rhythmus, Tempo, Übergänge, Effekte und Look, aber keine Bilder und keine Musik.")
            b.zeile(R.drawable.ic_plus, "Diesen Edit als Vorlage merken") { Blatt.eingabe(c, "Vorlage merken", "Mein Edit" + if (l.isEmpty()) "" else " ${l.size + 1}", "Name", "Merken") { n -> val p = plan.kopie(); Lager.io.execute { val gut = runCatching { Vorlagen.merken(n, p) }.isSuccess; haupt.post { if (!weg) Meldung.zeigen(c.act, if (gut) "Vorlage „$n“ gemerkt. Sie steht auch im Autoschnitt bereit." else "Das ließ sich nicht merken.") } } } }
            for (v in l) b.zeile(R.drawable.ic_album, v.name, if (v.stuecke == 1) "1 Stück" else "${v.stuecke} Stücke") { vorlageBlatt(v) }; b.zeigen() } } }
    private fun vorlageBlatt(v: Vorlage) { val c = context; fun los(mitLaengen: Boolean) { klickAus(); v.anwenden(plan, mitLaengen); lookZeigen(); streifenNeu(); zeige(); zeigeTeil(teil); Meldung.zeigen(c.act, "Vorlage „${v.name}“ liegt auf dem Film. Der Pfeil oben nimmt sie zurück.") }
        Blatt(c).titel(v.name).zeile(R.drawable.ic_haken, "Ganz anwenden", "Auch die Länge der Stücke") { los(true) }.zeile(R.drawable.ic_effekt, "Nur Übergänge, Effekte und Look", "Deine Schnitte bleiben, wo sie sind") { los(false) }
            .zeile(R.drawable.ic_stift, "Umbenennen") { Blatt.eingabe(c, "Vorlage umbenennen", v.name, "Name", "Umbenennen") { n -> Lager.io.execute { Vorlagen.umbenennen(v.id, n) } } }.zeile(R.drawable.ic_muell, "Vorlage löschen", "Filme bleiben, wie sie sind", farbe = Stil.WARN) { Lager.io.execute { Vorlagen.weg(v.id) }; if (autoVorlage?.id == v.id) autoVorlage = null; Meldung.zeigen(c.act, "Vorlage gelöscht", ms = 2000) }.zeigen() }

    // ---------- Takt ----------
    private fun klickAus() { klick?.stopp(); klick = null; taktBild?.let { it.stelle = -1; it.invalidate() }; klickText?.text = "Mit Klick anhören" }
    private var klickText: TextView? = null
    private fun klicken() {
        if (klick != null) { klickAus(); return }; if (spielt) halt(); haupt.removeCallbacks(hoerEnde); mp?.release(); mp = null; val g = plan.grenzen(); val t = plan.takt ?: return
        val ab = maxOf(0L, g[wahl] / 1000 - (60000 / t.bpm).toLong() * t.proTakt); klickText?.text = "Stopp"
        klick = Klick(context.applicationContext, plan.kopie(), ab, { ms -> taktBild?.let { it.stelle = ms; it.mitlaufen() } }) { klick = null; klickText?.text = "Mit Klick anhören"; taktBild?.let { it.stelle = -1; it.invalidate() } }.also { it.start() }
    }
    /** Wer auf das Ergebnis wartet. Wechselt inzwischen das Lied, wird gleich das neue angehört – nie bleibt jemand ewig sitzen. */
    private val wartet = ArrayList<() -> Unit>()
    /** Niemand wartet mehr auf dieses Lied – auch der Autoschnitt nicht */
    private fun autoAus() { wartet.clear(); autoLaeuft = false; Wach.halten(this, "auto", false); sichern.alpha = 1f }
    private fun hoeren(danach: () -> Unit) {
        val m = plan.musik ?: return; if (huelle == null) huelle = Wellen.da(m); if (huelle != null) { danach(); return }; wartet += danach; if (hoertZu) return; hoertZu = true; val app = context.applicationContext
        Thread { val e = runCatching { Rechnet.mit("Piks hört sich das Lied an") { l -> Wellen.untersuchen(app, m, { l.stand(it * .9f) }) { weg || plan.musik !== m } } }; e.exceptionOrNull()?.let { android.util.Log.w("piks", "Takt", it) }
            haupt.post { hoertZu = false; if (weg) return@post; val w = ArrayList(wartet); wartet.clear()
                if (plan.musik !== m) { w.forEach { hoeren(it) }; return@post }
                huelle = e.getOrNull(); huelle?.let { Wellen.merken(m, it) }; if (huelle != null) { w.forEach { it() }; return@post }
                autoAus(); if (plan.roh == null) plan.imTakt = false; markieren(); zeigeTeil(teil); Meldung.zeigen(context.act, "Dieses Lied ließ sich nicht untersuchen. Ohne Takt kannst du es trotzdem benutzen.", ms = 7000) } }.start()
    }
    private fun taktAn(danach: () -> Unit = {}) {
        val m = plan.musik ?: return; plan.imTakt = true; if (teil == 3) zeigeTeil(3)
        hoeren { val h = huelle!!
            Thread { val t = if (plan.roh == null) runCatching { Rechnet.mit("Der Takt wird gesucht") { Lieder.takt(m, h) } }.getOrNull() else plan.roh
                haupt.post { if (weg || plan.musik !== m) return@post
                    if (t == null) { plan.imTakt = false; Meldung.zeigen(context.act, if (plan.tonVideo != null) "In diesem Video ist kein Takt zu hören. Klopf ihn mit der Hand mit." else "In diesem Lied ist kein Takt zu hören. Klopf ihn mit der Hand mit.", "Mitklopfen", 8000) { klopfen() } }
                    else { val neu = plan.roh == null; plan.roh = t; android.util.Log.i("piks", "Takt ${t.bpm} fest=${t.fest} erster=${t.erster}"); anfangSetzen(plan.musikAb); if (neu) { if (plan.zerlegt) plan.wieGeschnitten() else plan.muster(t.proTakt) }; danach() }
                    markieren(); if (teil == 3 || teil == 0) zeigeTeil(teil) } }.start() }
    }
    private fun schlagKnoepfe() { val c = context; val p = plan.takt?.proTakt ?: 4
        fun um(d: Int) { val k = jetzt ?: return; val n = k.schlaege + d; if (n < 1) return; if (spielt) halt(); klickAus(); k.schlaege = n; infoText(); markieren(); if (teil == 0 && k.video) zeigeTeil(0) }
        unten.addView(LinearLayout(c).apply { setPadding(dp(10), dp(4), dp(10), 0); for ((w, d) in listOf("Takt weniger" to -p, "− Schlag" to -1, "+ Schlag" to 1, "Takt aussetzen" to p)) addView(c.text(w, 14f, Stil.GOLD, 500).apply { gravity = Gravity.CENTER; minHeight = dp(46); background = welle(); setPadding(dp(4), 0, dp(4), 0); setOnClickListener { um(d) } }, lin(0, INHALT, if (Math.abs(d) == 1) .8f else 1.2f)) }) }
    /** Die Stücke ändern ihre Länge, der Film bleibt so lang, wie er ist (wenn seine Länge feststeht) */
    private fun halteLaenge(tun: () -> Unit) { if (!plan.haelt) { tun(); return }; val alt = plan.kopie(); val n = plan.clips.size; val lang = plan.dauer; tun(); plan.halten(alt, lang); if (plan.clips.size != n) { wahl = wahl.coerceIn(0, plan.clips.size - 1); spWeg(); streifenNeu(); passen(); zeige() } }
    private fun taktTeil() {
        val c = context
        if (plan.musik == null) { unten.addView(c.text("Schnitte genau auf den Schlag: Piks findet das Tempo der Musik, und du bestimmst, wann geschnitten wird.", 15f, Stil.MATT).apply { setPadding(dp(20), dp(12), dp(20), dp(6)); setLineSpacing(0f, 1.15f) }); unten.addView(c.zeile(R.drawable.ic_ton, "Erst Musik wählen", "Aus der Musik auf dem Handy") { musikWaehlen { taktAn() } }); return }
        unten.addView(c.schalter("Im Takt schneiden", "Jeder Schnitt sitzt genau auf einem Schlag", plan.imTakt) { an -> if (spielt) halt(); klickAus(); if (an) taktAn() else { plan.imTakt = false; markieren(); zeigeTeil(3); zeige() } })
        if (!plan.imTakt) return
        val t = plan.takt; if (t == null) { unten.addView(c.text("Piks hört sich das Lied an …", 15f, Stil.GOLD).apply { setPadding(dp(20), dp(10), dp(20), dp(20)) }); return }
        if (huelle == null) hoeren { taktBild?.invalidate() }
        info = c.text("", 14.5f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), dp(4)) }; unten.addView(info); infoText()
        val b = TaktBild(c); taktBild = b; unten.addView(b, lin(VOLL, dp(92))); b.hin(plan.grenzen()[wahl] / 1000); schlagKnoepfe()
        unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(4), dp(16), dp(4)); addView(c.knopf(if (klick != null) "Stopp" else "Mit Klick anhören") { klicken() }.also { klickText = it }) })
        dropZeile()
        val p = t.proTakt; val m = listOfNotNull(if (plan.zerlegt) "Wie geschnitten" to 0 else null, "Zufällig" to -1) + laengen(p); val alle = plan.clips.map { it.schlaege }.distinct()
        unten.addView(c.text("Alle Stücke schneiden nach", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(4), 0, 0) }); unten.addView(c.chips(m.map { it.first }, if (plan.zerlegt && plan.clips.all { it.schlaege == plan.geschnitten(it) }) 0 else if (alle.size == 1) m.indexOfFirst { it.second == alle[0] } else -1) { if (spielt) halt(); klickAus(); if (m[it].second == 0) { halteLaenge { plan.wieGeschnitten() }; markieren(); infoText(); return@chips }; if (m[it].second < 0) { val lang = plan.grenzen().last() - plan.grenzen().first(); halteLaenge { plan.zufall(if (laengenAus == 0) null else laengen(p).filterIndexed { i, _ -> laengenAus shr i and 1 == 0 }.map { it.second.toLong() }.toLongArray()) }; markieren(); infoText(); val nun = plan.grenzen().last() - plan.grenzen().first(); Meldung.zeigen(c.act, "Kurz und lang gemischt" + (if (Math.abs(nun - lang) > 500_000) ", der Film dauert jetzt " + dauer(nun / 1000) else "") + ". Noch einmal tippen mischt neu.", ms = 2500); return@chips }; halteLaenge { plan.muster(m[it].second) }; markieren(); infoText(); val kurz = plan.clips.count { k -> k.schlaege != m[it].second }; if (kurz > 0) Meldung.zeigen(c.act, if (kurz == 1) "Ein Video ist dafür zu kurz und bekam weniger Schläge." else "$kurz Videos sind dafür zu kurz und bekamen weniger Schläge.") })
        unten.addView(c.text("Zufällig nimmt (antippen schaltet eine Länge ab)", 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(8), dp(20), 0) }); unten.addView(laengenWahl(p))
        val bpm = String.format(java.util.Locale.GERMAN, "%.2f", t.bpm); unten.addView(c.zeile(R.drawable.ic_takt, "Passt der Klick nicht?", "$bpm Schläge pro Minute, ${if (t.fest) "festes Tempo" else "folgt der Musik"}. Hier stellst du nach.", if (fein) "Zu" else "Einstellen") { fein = !fein; zeigeTeil(3) })
        if (fein) feinabstimmung(plan.roh!!)
    }
    /** Längen, aus denen „Zufällig“ nicht mischt: je Länge in [laengen] ein Bit, gemerkt für jeden Film und in Profilen */
    private var laengenAus = Einst.p(c).getInt("film_laengen_aus", 0).let { if (it in 0..126) it else 0 }
        set(v) { field = v; Einst.p(context).edit().putInt("film_laengen_aus", v).apply() }
    private fun laengen(p: Int) = listOf("1 Schlag" to 1, "2 Schläge" to 2, "1 Takt" to p, "2 Takte" to 2 * p, "4 Takte" to 4 * p, "8 Takte" to 8 * p, "16 Takte" to 16 * p)
    private fun laengenWahl(p: Int): View { val c = context; val z = LinearLayout(c).apply { setPadding(dp(10), dp(2), dp(10), 0) }
        laengen(p).forEachIndexed { i, (n, _) -> z.addView(c.text(n, 15f).apply { gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(11), 0, dp(11), 0)
            fun malen() { val an = laengenAus shr i and 1 == 0; setTextColor(if (an) Stil.GOLD else Stil.MATT); paintFlags = if (an) paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv() else paintFlags or Paint.STRIKE_THRU_TEXT_FLAG; contentDescription = "Zufällig mit $n: " + if (an) "an" else "aus" }
            malen(); setOnClickListener { val w = laengenAus xor (1 shl i); if (w == 127) Meldung.zeigen(c.act, "Eine Länge muss übrig bleiben.") else { laengenAus = w; malen() } } }) }
        return HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(z) } }
    // ---------- Drop ----------
    private var drops: List<Double> = emptyList(); private var dropFuer: Any? = null
    private fun dropZeile() { val c = context; val s = plan.dropStueck
        if (s < 0) { unten.addView(c.zeile(R.drawable.ic_auto, "Auf den Drop legen", "Stück ${wahl + 1} beginnt genau, wenn die Musik losgeht") { dropSuchen() }); return }
        unten.addView(c.zeile(R.drawable.ic_auto, "Drop bei ${dauer(plan.drop.toLong())}, Stück ${s + 1}", if (plan.dropPasst) "Der Filmanfang richtet sich danach" else "Davor ist zu wenig Musik. Kürz die Stücke vor dem Drop.", "Ändern") { dropBlatt() })
        unten.addView(LinearLayout(c).apply { setPadding(dp(10), 0, dp(10), 0); val p = plan.takt!!.proTakt; for ((w, d) in listOf("Takt früher" to -p, "Schlag früher" to -1, "Schlag später" to 1, "Takt später" to p)) addView(c.text(w, 13.5f, Stil.GOLD, 500).apply { gravity = Gravity.CENTER; minHeight = dp(46); background = welle(); setOnClickListener { val t = plan.takt!!; val i = t.naechster(plan.drop / 1000) + d; if (t.zeit(i) >= 0 && t.zeit(i) * 1000 < (plan.musik?.dauer ?: 0) - 1000) dropLegen(plan.dropStueck, t.zeit(i) * 1000, false) } }, lin(0, INHALT, 1f)) }) }
    private fun dropSuchen() { val c = context; if (spielt) halt(); klickAus(); hoeren { val h = huelle!!; val t = plan.takt ?: return@hoeren; val i = wahl
        Thread { val l = runCatching { Rechnet.mit("Der Drop wird gesucht") { Takt.drops(h, t).map { t.zeit(it) * 1000 } } }.getOrDefault(emptyList()); haupt.post { if (weg || plan.takt == null) return@post; drops = l; dropFuer = plan.musik; android.util.Log.i("piks", "Drops $l")
            if (l.isEmpty()) Meldung.zeigen(c.act, "In diesem Lied geht es nirgends deutlich los. Such die Stelle selbst.", "Stelle suchen", 7000) { dropLegen(i, plan.musikAbUs / 1000.0 + plan.grenzen()[i] / 1000, true) } else dropLegen(i, l[0], true) } }.start() } }
    private fun dropLegen(i: Int, ms: Double, sagen: Boolean) { if (i !in plan.clips.indices) return; if (spielt) halt(); klickAus(); val kurz = plan.aufDrop(i, ms); markieren(); zeigeTeil(teil); taktBild?.hin(plan.grenzen()[i] / 1000)
        if (sagen) Meldung.zeigen(context.act, "Stück ${i + 1} beginnt jetzt beim Drop (${dauer(ms.toLong())})." + if (kurz) " Die Stücke davor wurden dafür kürzer." else "", if (drops.size > 1) "Andere Stelle" else null, 7000) { dropBlatt() } }
    private fun dropBlatt() { val s = plan.dropStueck; val b = Blatt(context).titel("Wo geht die Musik los?", "Danach kannst du schlagweise nachrücken und mit Klick anhören."); if (dropFuer !== plan.musik) drops = emptyList()
        drops.forEachIndexed { i, d -> b.zeile(if (Math.abs(d - plan.drop) < 30) R.drawable.ic_haken else R.drawable.ic_auto, "Bei ${dauer(d.toLong())}", if (i == 0) "Hier ändert sich am meisten" else "") { dropLegen(if (s >= 0) s else wahl, d, false) } }
        if (drops.isEmpty()) b.zeile(R.drawable.ic_suche, "Neu suchen") { wahl = maxOf(0, s); dropSuchen() }
        if (s >= 0 && s != wahl) b.zeile(R.drawable.ic_film, "Lieber Stück ${wahl + 1} auf den Drop") { dropLegen(wahl, plan.drop, false) }
        b.zeile(R.drawable.ic_zu, "Nicht mehr auf den Drop") { if (spielt) halt(); klickAus(); plan.dropWeg(); markieren(); zeigeTeil(teil) }; b.zeigen() }
    private fun feinabstimmung(r: Takt) { val c = context
        fun neu(auch: Boolean = true) { klickAus(); if (spielt) halt(); if (auch) anfangSetzen(plan.musikAbUs / 1000); markieren(); infoText(); if (auch) zeigeTeil(3) }
        val d = Drehregler(c).apply { werte = listOf(Wert("Tempo", -6f, 6f, .05f), Wert("Versatz", -200f, 200f, 2f, " ms")); stand = floatArrayOf(plan.dBpm, plan.dMs); geaendert = { los -> plan.dBpm = stand[0]; plan.dMs = stand[1]; taktBild?.invalidate(); if (los) { val neuBpm = String.format(java.util.Locale.GERMAN, "%.2f", plan.takt?.bpm ?: 0.0); info?.text = "$neuBpm Schläge pro Minute, Versatz ${plan.dMs.toInt()} ms"; klickAus(); markieren() } } }
        val wahlR = c.chips(listOf("Tempo", "Versatz"), 0) { d.i = it }; d.gewechselt = { chipMarkieren(wahlR, d.i) }; unten.addView(wahlR)
        unten.addView(c.reglerZeile(d, c.symbolText(R.drawable.ic_vor, "Eins weiter") { r.eins = (r.eins + 1) % r.proTakt; val n = plan.takt!!; if (plan.dropStueck < 0) plan.musikAb = Math.round(n.zeit(n.naechsteEins(plan.musikAbUs / 1e6)) * 1000); neu(false); zeigeTeil(3) }, c.symbolText(R.drawable.ic_text, "Mitklopfen") { klopfen() }))
        unten.addView(c.text("Klick zu früh: Versatz nach rechts. Klick läuft mit der Zeit davon: Tempo. Die hohen Klicks sollen auf der Eins liegen, sonst „Eins weiter“.", 13f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), dp(4)) })
        unten.addView(LinearLayout(c).apply { setPadding(dp(10), 0, dp(10), 0); for ((w, f) in listOf<Pair<String, () -> Unit>>("Halbes Tempo" to { r.halbieren() }, "Doppeltes Tempo" to { r.verdoppeln() })) addView(c.text(w, 14f, Stil.GOLD, 500).apply { gravity = Gravity.CENTER; minHeight = dp(46); background = welle(); setOnClickListener { plan.dBpm = 0f; f(); neu() } }, lin(0, INHALT, 1f)) })
        unten.addView(c.chips(listOf("4/4-Takt", "3/4-Takt"), if (r.proTakt == 3) 1 else 0) { r.proTakt = if (it == 1) 3 else 4; r.eins = huelle?.let { h -> Takt.eins(h, r, r.proTakt) } ?: 0; neu() })
        if (r.spur != null) unten.addView(c.chips(listOf("Festes Tempo", "Folgt der Musik"), if (r.fest) 0 else 1) { r.fest = it == 0; if (it == 1) plan.dBpm = 0f; neu() })
    }
    /** Mit der Hand mitklopfen; das Gerüst rastet danach auf die Musik ein */
    private var klopfer: MediaPlayer? = null
    private fun klopfen() {
        val m = plan.musik ?: return; klickAus(); if (spielt) halt(); val c = context; val z = ArrayList<Long>(); val b = Blatt(c).titel("Klopf den Takt mit", "Fang auf der Eins an und klopf mindestens acht Schläge."); val start = plan.musikAbUs / 1000
        val feld = c.text("Hier klopfen", 20f, Stil.GOLD, 600).apply { gravity = Gravity.CENTER; background = android.graphics.drawable.GradientDrawable().apply { setColor(Stil.GOLD_TON); setStroke(dp(1), Stil.GOLD) }
            setOnTouchListener { v, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) { klopfer?.let { z += it.currentPosition.toLong() }; v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); text = if (z.size < 2) "1" else "${z.size}, etwa ${Math.round(60000.0 * (z.size - 1) / maxOf(1, z.last() - z.first()))} pro Minute" }; true }
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener { override fun onViewAttachedToWindow(v: View) { klopfer?.release(); klopfer = runCatching { MediaPlayer().apply { setDataSource(c, m.uri); prepare(); seekTo(start, MediaPlayer.SEEK_CLOSEST); start() } }.getOrNull(); Wach.halten(this@FilmSeite, "klopfen/spielt", true) }; override fun onViewDetachedFromWindow(v: View) { klopfer?.release(); klopfer = null; Wach.halten(this@FilmSeite, "klopfen/spielt", false) } }) }
        b.dazu(feld, lin(VOLL, dp(150)).apply { setMargins(dp(20), dp(8), dp(20), dp(8)) })
        b.knoepfe("Übernehmen") { if (z.size < 5 || z.last() <= z.first()) { Meldung.zeigen(c.act, "Das waren zu wenige Schläge."); return@knoepfe }; val bpm = 60000.0 * (z.size - 1) / (z.last() - z.first())
            hoeren { val h = huelle!!; Thread { val t = Takt.naeher(h, bpm, .05); haupt.post { if (weg || plan.musik !== m) return@post; t.eins = Math.floorMod(t.naechster(z[0] / 1000.0), t.proTakt); plan.roh = t; plan.dBpm = 0f; plan.dMs = 0f; plan.imTakt = true; anfangSetzen(start); if (plan.zerlegt) plan.wieGeschnitten() else plan.muster(t.proTakt); markieren(); zeigeTeil(teil) } }.start() } }.zeigen()
    }
    /** Musik, Schläge und Schnitte auf einer Zeitleiste. Schnitt anfassen und ziehen verschiebt ihn von Schlag zu Schlag, sonst wird geblättert. */
    private inner class TaktBild(c: Context) : View(c) {
        var stelle = -1L; private var links = 0f; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var griff = -1; private var x0 = 0f; private var y0 = 0f; private var l0 = 0f; private var bewegt = false
        private val jeSek get() = maxOf(dpf(44f), dpf(26f) * ((plan.takt?.bpm ?: 120.0) / 60).toFloat())   // ein Schlag mindestens 26 dp
        init { contentDescription = "Zeitleiste mit Schlägen und Schnitten" }
        fun hin(ms: Long) { links = ms / 1000f * jeSek - dpf(60f); invalidate() }
        fun mitlaufen() { val x = stelle / 1000f * jeSek - links; if (x > width * .75f || x < 0) links = stelle / 1000f * jeSek - width * .25f; invalidate() }
        private fun x(us: Long) = us / 1e6f * jeSek - links
        override fun onDraw(cv: Canvas) {
            val t = plan.takt ?: return; val g = plan.grenzen(); val o = dpf(18f); val u = height - dpf(8f); val mitte = (o + u) / 2; val a0 = plan.musikAbUs / 1e6
            for (i in plan.clips.indices) { val a = x(g[i]); val e = x(g[i + 1]); if (e < 0 || a > width) continue; p.style = Paint.Style.FILL; p.color = if (i == wahl) Stil.GOLD_TON else if (i % 2 == 0) Stil.BLATT else Stil.RAHMEN; cv.drawRect(a, o, e, u, p); p.color = if (i == wahl) Stil.GOLD else Stil.MATT; p.textSize = dpf(12f); p.textAlign = Paint.Align.LEFT; p.typeface = Stil.schrift(context, 500); cv.drawText("${i + 1}" + if (i == plan.dropStueck) " Drop" else "", a + dpf(8f), dpf(13f), p) }
            huelle?.let { h -> p.color = Stil.GOLD_DUNKEL; p.strokeWidth = dpf(1.6f); var q = 0f; while (q < width) { val z = a0 + (q + links) / jeSek; val k = (z * h.takt).toInt(); val n = (dpf(2.5f) / jeSek * h.takt).toInt().coerceAtLeast(1); var m = 0f; for (d in 0 until n) if (k + d in h.alles.indices) m = maxOf(m, h.alles[k + d] * .5f + h.tief[k + d] * .5f); val y = minOf(1f, m / 5f) * (u - o) / 2 * .85f; cv.drawLine(q, mitte - y, q, mitte + y, p); q += dpf(2.5f) } }
            var i = t.naechster(a0 + links / jeSek) - 1; while (true) { val s = x(Math.round((t.zeit(i) - a0) * 1e6)); if (s > width) break; if (s >= 0) { val e = t.istEins(i); p.color = if (e) Stil.TEXT else Stil.MATT; p.strokeWidth = dpf(if (e) 1.6f else 1f); cv.drawLine(s, u - dpf(if (e) 22f else 9f), s, u, p) }; i++ }
            p.color = Stil.GOLD; for (j in g.indices) { val s = x(g[j]); if (s < -dpf(10f) || s > width + dpf(10f)) continue; p.strokeWidth = dpf(if (j == griff) 3.5f else 2.2f); cv.drawLine(s, o, s, u, p); if (j > 0) cv.drawCircle(s, o, dpf(if (j == griff) 8f else 5.5f), p) }
            if (stelle >= 0) { p.color = -1; p.strokeWidth = dpf(1.5f); val s = x(stelle * 1000); cv.drawLine(s, dpf(4f), s, height.toFloat(), p) }
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); if (spielt) halt(); x0 = e.x; y0 = e.y; l0 = links; bewegt = false; val g = plan.grenzen(); griff = (1 until g.size).minByOrNull { Math.abs(x(g[it]) - e.x) }?.takeIf { Math.abs(x(g[it]) - e.x) < dpf(16f) } ?: -1; invalidate() }
                MotionEvent.ACTION_MOVE -> { val dx = Math.abs(e.x - x0); val dy = Math.abs(e.y - y0)
                    if (!bewegt && dy > dpf(6f) && dy > dx) parent?.requestDisallowInterceptTouchEvent(false)   // senkrecht: die Seite rollt
                    else if (dx > dpf(6f)) { bewegt = true; parent?.requestDisallowInterceptTouchEvent(true) }
                    if (bewegt) if (griff > 0) { val t = plan.takt ?: return true; val k = plan.clips[griff - 1]; val von = plan.erster + plan.clips.take(griff - 1).sumOf { maxOf(1, it.schlaege) }; val n = maxOf(1, t.naechster(plan.musikAbUs / 1e6 + (e.x + links) / jeSek) - von); if (n != k.schlaege) { k.schlaege = n; performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); klickAus(); if (wahl != griff - 1) wahl = griff - 1; markieren(); infoText() } } else { links = (l0 - (e.x - x0)).coerceIn(-dpf(60f), maxOf(0f, plan.dauer / 1000f * jeSek - width * .4f)); invalidate() } }
                MotionEvent.ACTION_UP -> { val war = griff; griff = -1; if (!bewegt) { val g = plan.grenzen(); val i = (0 until g.size - 1).firstOrNull { e.x >= x(g[it]) && e.x < x(g[it + 1]) }; if (i != null && i != wahl) { wahl = i; markieren(); infoText(); zeige() } } else if (war > 0) zeige(); invalidate() }
                MotionEvent.ACTION_CANCEL -> { griff = -1; invalidate() }
            }
            return true
        }
    }
    /** Goldene Griffe für Anfang und Ende eines Videostücks. Im Takt ist die Länge fest; dann verschiebt man das Fenster. */
    private inner class Spanne(c: Context, val k: Clip) : View(c) {
        private val bilder = arrayOfNulls<Bitmap>(8); private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val z = RectF(); private var griff = 0; private var sprung = 0L; private val lang = maxOf(1L, k.m.dauer); private var x0 = 0f; private var v0 = 0L
        init { contentDescription = if (plan.getaktet) "Ausschnitt des Videos, ziehen verschiebt" else "Anfang und Ende des Stücks"; val m = k.m
            Lager.io.execute { val r = MediaMetadataRetriever(); try { r.setDataSource(c, m.uri); for (i in bilder.indices) { bilder[i] = r.getScaledFrameAtTime(m.dauer * 1000 * i / bilder.size, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160); postInvalidate() } } catch (_: Exception) {} finally { r.release() } } }
        private val g get() = dpf(16f)
        private fun spanne() = plan.clips.indexOf(k).let { if (it >= 0) plan.quelle(it) else k.von to k.bis }
        override fun onLayout(a: Boolean, l: Int, t: Int, r: Int, b: Int) { systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t)) }
        private fun x(ms: Long) = g + ms.toFloat() / lang * (width - 2 * g)
        override fun onDraw(cv: Canvas) {
            val o = dpf(6f); val u = height - dpf(6f); val b = (width - 2 * g) / bilder.size; p.style = Paint.Style.FILL
            for ((i, q) in bilder.withIndex()) { z.set(g + i * b, o, g + (i + 1) * b, u); p.color = Stil.RAHMEN; cv.drawRect(z, p); if (q != null) { val v = z.width() / z.height(); val w = minOf(q.width.toFloat(), q.height * v); val h = w / v; cv.drawBitmap(q, Rect(((q.width - w) / 2).toInt(), ((q.height - h) / 2).toInt(), ((q.width + w) / 2).toInt(), ((q.height + h) / 2).toInt()), z, p) } }
            val (v, bi) = spanne(); val a = x(v); val e = x(bi); p.color = 0xB3000000.toInt(); cv.drawRect(g, o, a, u, p); cv.drawRect(e, o, width - g, u, p)
            p.color = Stil.GOLD; val br = if (plan.getaktet) dpf(3f) else g; cv.drawRect(a - br, o - dpf(2f), a, u + dpf(2f), p); cv.drawRect(e, o - dpf(2f), e + br, u + dpf(2f), p); cv.drawRect(a, o - dpf(2f), e, o, p); cv.drawRect(a, u, e, u + dpf(2f), p)
            if (!plan.getaktet) { p.color = 0xFF0B0B0B.toInt(); for (q in floatArrayOf(a - g / 2, e + g / 2)) cv.drawRect(q - dpf(1f), height / 2f - dpf(9f), q + dpf(1f), height / 2f + dpf(9f), p) }
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val t = (((e.x - g) / (width - 2 * g)).coerceIn(0f, 1f) * lang).toLong(); val min = minOf(500L, lang / 2)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { if (spielt) halt(); parent?.requestDisallowInterceptTouchEvent(true); x0 = e.x; v0 = spanne().first; griff = if (plan.getaktet) 3 else if (Math.abs(e.x - (x(k.von) - g / 2)) <= Math.abs(e.x - (x(k.bis) + g / 2))) 1 else 2 }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { springe(true); griff = 0; markieren(); hinweis(); return true }
            }
            when (griff) { 1 -> k.von = minOf(t, k.bis - min).coerceAtLeast(0); 2 -> k.bis = maxOf(t, k.von + min).coerceAtMost(lang); 3 -> { val l = spanne().let { it.second - it.first }; k.von = (v0 + ((e.x - x0) / (width - 2 * g) * lang).toLong()).coerceIn(0, maxOf(0, lang - l)); k.bis = minOf(lang, maxOf(k.von + min, k.von + l)) } }
            springe(false); infoText(); invalidate(); return true
        }
        private fun springe(sicher: Boolean) { val n = SystemClock.uptimeMillis(); val a = ab; if (a?.bereit == true && a.k === k && (sicher || n - sprung > 70)) { sprung = n; a.sp.seekTo(if (griff == 2) k.bis else k.von, MediaPlayer.SEEK_CLOSEST) } }
    }

    // ---------- Speichern ----------
    private fun speichern() {
        uebernehmen?.let { f -> if (autoLaeuft || hoertZu) { Meldung.zeigen(context.act, "Einen Moment, Piks rechnet noch."); return }; halt(); weg = true; zu(); f(plan.kopie()); return }
        val a = context.act; if (rechnet) { zurueck(); return }; if (plan.clips.isEmpty()) return
        if (hoertZu) { Meldung.zeigen(a, "Piks hört sich noch das Lied an. Einen Moment."); return }
        if (autoLaeuft) { Meldung.zeigen(a, "Der Autoschnitt läuft noch. Einen Moment."); return }
        halt(); klickAus(); SpeicherWahl.zeigen(context, "Film speichern", plan, plan.dauer) { rechnen() }
    }
    private fun rechnen() { val a = context.act; if (rechnet) return
        probeAb = true; halt(); klickAus(); spWeg(); if (entwurfId == 0L) gemerkt = ""; entwurfMerken(); val p = plan.kopie(); val app = a.applicationContext; a.notizRecht()
        if (p.geheim) { val pf = try { Tresor.pfand() } catch (e: Arbeit.Grund) { Meldung.zeigen(a, e.message!!); return }; val wohin = Tresor.filmOrdner(p.clips.map { it.herkunft } + listOfNotNull(p.musik)); val titel = name.ifEmpty { "Film_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(System.currentTimeMillis()) }.replace(Regex("[\\\\/:*?\"<>|]"), " ").take(80)
            rechnet = true; auftrag = Arbeit.anstellen(a, "Film wird gerechnet", Arbeit.MEDIEN, "Film", { pf.close() }) { melde, ab -> val f = File(app.cacheDir, "film.mp4")
                try { val s = FilmBau.schreiben(app, p, f, ab, fort = melde); melde("Der Film kommt in den Tresor", -1f); val (w, h) = p.masse(s); Tresor.filmAblegen(pf, f, "$titel.mp4", wohin, w, h, p.dauer); Lager.neu(); "Der Film liegt jetzt im Tresor" + if (s < p.kante) " in ${SpeicherWahl.name(s)}, mehr schafft das Handy hier nicht" else "" }
                catch (e: InterruptedException) { throw e } catch (e: Arbeit.Grund) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Film aus dem Tresor", e); throw Arbeit.Grund("Der Film ließ sich nicht rechnen.") } finally { f.delete(); pf.close() } } }
        else { rechnet = true; auftrag = Arbeit.anstellen(a, "Film wird gerechnet", Arbeit.MEDIEN, name.ifEmpty { "Film" }) { melde, ab ->
            val f = File(app.cacheDir, "film.mp4")
            try { val s = FilmBau.schreiben(app, p, f, ab, fort = melde); val z = System.currentTimeMillis(); Arbeit.ergebnis = listOf(Neu.video(app, f, "Film_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(z), z)); "Film gespeichert" + if (s < p.kante) " in ${SpeicherWahl.name(s)}, mehr schafft das Handy hier nicht" else "" }
            catch (e: InterruptedException) { throw e } catch (e: Arbeit.Grund) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Film", e); throw Arbeit.Grund("Der Film ließ sich nicht rechnen.") } finally { f.delete() }
        } }
        val wartet = Arbeit.platz(auftrag) > 0; sichern.text = if (wartet) "Wartet" else "0 %"; Wach.halten(this@FilmSeite, "rechnet", true); Meldung.zeigen(a, Arbeit.wort(auftrag, "Der Film wird gerechnet, auch wenn du Piks verlässt.") + if (p.geheim) " Er kommt in den Tresor, der Entwurf auch." else " Zum Weiterbearbeiten bleibt er unter „Alben“ als Entwurf.", ms = 7000)
    }
    private fun zu() = context.act.schichtAb(this, true)
    private fun verwerfen() { weg = true; val id = entwurfId; val g = plan.geheim || geheimGewesen; val k = if (g) Tresor.schluesselFuerEntwurf() else null; Lager.io.execute { val i = if (id > 0) id else entwurfId; if (neuer) { if (i > 0) Entwuerfe.weg(i) } else if (!g || k != null) Entwuerfe.merken(i, name, rohtext ?: anfang, k); Lager.neu() }; zu() }
    override fun zurueck(): Boolean {
        if (uebernehmen != null) { if (plan.json() == anfang) { weg = true; zu() } else Blatt(context).titel("Änderungen verwerfen?", "Das Feld bleibt, wie es war.").knoepfe("Verwerfen", "Weiter bearbeiten") { weg = true; zu() }.zeigen(); return true }
        if (rechnet) Blatt(context).titel(if (Arbeit.platz(auftrag) > 0) "Der Film wartet noch" else "Der Film wird noch gerechnet", "Du kannst die Seite schließen, er wird trotzdem fertig.").zeile(R.drawable.ic_haken, "Im Hintergrund weiterrechnen") { zu() }.zeile(R.drawable.ic_zu, "Abbrechen, keinen Film speichern", farbe = Stil.WARN) { Arbeit.abbrechen(auftrag) }.zeigen()
        else if (plan.json() == anfang) { if (neuer && entwurfId > 0) verwerfen() else { entwurfMerken(); weg = true; zu() } }
        else Blatt(context).titel("Film behalten?", "Deine Bilder und Videos bleiben unverändert.").zeile(R.drawable.ic_haken, "Als Entwurf behalten", if (plan.geheim) "Verschlüsselt, im Menü des Tresors unter „Angefangene Filme“" else "Weiter geht es unter „Alben“, „Angefangene Filme“") { gemerkt = ""; entwurfMerken(); zu(); Lager.io.execute { Lager.neu() } }.zeile(R.drawable.ic_muell, if (neuer) "Verwerfen" else "Änderungen verwerfen", farbe = Stil.WARN) { verwerfen() }.zeigen()
        return true
    }
    companion object { private const val LOOK = """uniform shader bild; uniform shader lut;
half3 tab(half3 c){ c = clamp(c, 0., 1.); float b = c.b * 32.; float s = min(floor(b), 31.); float2 p = float2(c.r * 32. + .5, c.g * 32. + .5); return mix(lut.eval(float2(p.x + s * 33., p.y)).rgb, lut.eval(float2(p.x + (s + 1.) * 33., p.y)).rgb, half(b - s)); }
half4 main(float2 p){ half4 c = bild.eval(p); return half4(tab(c.rgb / max(c.a, .001)) * c.a, c.a); }"""
        /** Nach „Auf die Länge der Musik“ läuft ein Stück mit jedem beliebigen Tempo */ fun tempoWort(t: Float) = TEMPI.firstOrNull { it.second == t }?.first ?: "${"%.2f".format(java.util.Locale.GERMAN, t).trimEnd('0').trimEnd(',')}×"
        val ABSTAND = listOf(.5, .7, 1.0, 1.5, 2.0, 3.0, 4.0, 6.0, 8.0, 12.0); fun kommaZahl(x: Double) = (if (x == Math.floor(x)) x.toInt().toString() else x.toString()).replace('.', ','); const val MAX = 500; /** So lang wird ein Autoschnitt höchstens, Sekunden */ const val LAENGSTENS = 3600; /** So viele Aufnahmen sieht sich der Autoschnitt an */ const val MATERIAL = 1000; /** ab hier soll der Autoschnitt von selbst jede Aufnahme zeigen */ const val VIELE = 30; /** Reihenfolge der Knöpfe */ private val FORMATE = listOf(0, 1, 3, 2, 4, 5); private val STAND = listOf(2000L, 3500L, 5000L, 8000L); private val RAMPEN = listOf("Schnell, langsam, schnell" to "Zeitlupe genau in der Mitte", "In die Zeitlupe hinein" to "Erst schnell, dann langsam", "Aus der Zeitlupe heraus" to "Erst langsam, dann schnell"); private val TEMPI = listOf("¼×" to .25f, "½×" to .5f, "1×" to 1f, "2×" to 2f, "4×" to 4f) }
}

/** Liste der angefangenen Filme: antippen öffnet, lange drücken benennt um oder löscht */
class EntwurfSeite(c: Context, /** die aus dem Tresor */ private val geheim: Boolean = false) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val s = c.spalte(); private var weg = false
    init { setBackgroundColor(Stil.grund); isClickable = true; val r = c.spalte(); addView(r, rahmen())
        r.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(4), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.titel("Angefangene Filme", 23f)) }); r.addView(ScrollView(c).apply { addView(s) }, lin(VOLL, 0, 1f)); neu() }
    private fun neu() { Lager.io.execute { val k = if (geheim) Tresor.schluesselFuerEntwurf() ?: return@execute else null; val roh = Entwuerfe.liste(k); if (geheim) Tresor.fuerFilm(Tresor.liste()); val felder = roh.filter { FeldPlan.ist(it.plan) }.associate { e -> e.id to runCatching { FeldPlan.lies(context, e.plan) }.getOrNull() }; val l = roh.map { e -> e to (if (e.id in felder) felder[e.id]?.let { f -> f.felder.firstOrNull { it != null } } else runCatching { FilmPlan.lies(context, e.plan) }.getOrNull()) }; haupt.post { if (weg) return@post; val c = context; val a = c.act; s.removeAllViews(); s.setPadding(0, 0, 0, Rand.unten)
        if (l.isEmpty()) s.addView(c.text("Keine angefangenen Filme.", 15f, Stil.MATT).apply { setPadding(dp(20), dp(20), dp(20), 0) }) else s.addView(c.text("Lange drücken benennt um oder löscht.", 14f, Stil.MATT).apply { setPadding(dp(20), 0, dp(20), dp(8)) })
        for ((e, p) in l) s.addView(c.zeile(R.drawable.ic_film, e.name, if (p == null || p.clips.isEmpty()) "Die Bilder dazu gibt es nicht mehr" else (felder[e.id]?.let { if (it.art == Felder.FENSTER) "Kleines Fenster" else "${it.zahl} Felder" } ?: if (p.clips.size == 1) "1 Stück" else "${p.clips.size} Stücke") + ", zuletzt ${Tag.voll(e.zeit)}", p?.takeIf { it.clips.isNotEmpty() }?.let { dauer(felder[e.id]?.dauer ?: it.dauer) } ?: "") { if (p != null && p.clips.isNotEmpty()) a.schichtAuf(if (e.id in felder) FeldSeite(c, emptyList(), e) else FilmSeite(c, emptyList(), e)) }.apply { setOnLongClickListener {
            Blatt(c).titel(e.name).zeile(R.drawable.ic_stift, "Umbenennen") { Blatt.eingabe(c, "Film umbenennen", e.name, "Name", "Umbenennen") { n -> Lager.io.execute { Entwuerfe.name(e, n, if (geheim) Tresor.schluesselFuerEntwurf() ?: return@execute else null) }; neu() } }.zeile(R.drawable.ic_muell, "Entwurf löschen", "Bilder, Videos und fertige Filme bleiben", farbe = Stil.WARN) { Lager.io.execute { Entwuerfe.weg(e.id); Lager.neu() }; neu() }.zeigen(); true } }) } } }
    override fun datenNeu() { neu() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
}

/** Fragt vor dem Speichern nach der Größe; das Ergebnis steht danach in [FilmPlan.kante] und [FilmPlan.klein] */
object SpeicherWahl {
    private val GROESSEN = listOf(1280 to "HD", 1920 to "Full HD", 2560 to "2K", 3840 to "4K")
    private val BREIT = listOf("1720 × 720", "2560 × 1080", "UWQHD", "3840 × 1608")
    fun name(k: Int, format: Int = 0) = if (format == 5) BREIT.getOrNull(GROESSEN.indexOfFirst { it.first == k }) ?: "kleiner" else GROESSEN.firstOrNull { it.first == k }?.second ?: "kleiner"
    fun zeigen(c: Context, titel: String, plan: FilmPlan, dauer: Long, dazu: (Blatt) -> Unit = {}, tun: () -> Unit) {
        val m = Einst.p(c); val da = GROESSEN.filter { it.first <= 1920 || FilmBau.geht(plan, it.first, false) || FilmBau.geht(plan, it.first, true) }; val hevc = FilmBau.geht(plan, 1920, true)
        plan.kante = m.getInt("film_kante", 1920).let { k -> if (da.any { it.first == k }) k else 1920 }; plan.klein = hevc && m.getBoolean("film_klein", false)
        fun text(): String { val (w, h) = plan.masse(plan.kante); val mb = dauer / 1000.0 * (plan.rate(plan.kante, plan.klein) + 192_000) / 8 / 1e6; return "$w × $h Bildpunkte, höchstens etwa ${if (mb < 10) String.format(java.util.Locale.GERMAN, "%.1f", mb) else "${mb.toInt()}"} MB" }
        val t = c.text(text(), 14.5f, Stil.MATT).apply { setPadding(dp(20), dp(6), dp(20), dp(4)) }
        val b = Blatt(c).titel(titel, "Größer heißt schärfer, aber auch mehr Speicher und längeres Rechnen. Ein kleines Video wird dadurch nicht schärfer.")
        b.dazu(c.chips(da.map { name(it.first, plan.format) }, da.indexOfFirst { it.first == plan.kante }) { plan.kante = da[it].first; t.text = text() }); b.dazu(t)
        if (hevc) b.dazu(c.schalter("Kleinere Datei", "H.265. Sehr alte Geräte spielen das nicht ab", plan.klein) { plan.klein = it; t.text = text() })
        dazu(b); b.knoepfe("Film speichern") { m.edit().putInt("film_kante", plan.kante).putBoolean("film_klein", plan.klein).apply(); tun() }.zeigen()
    }
}
