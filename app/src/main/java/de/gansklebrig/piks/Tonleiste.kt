package de.gansklebrig.piks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject

/** Ein Stück in der Tonleiste ([Tonband]) samt seiner Quelle: ein Lied oder der Ton eines Videos */
class TonClip(val m: Medium) : TonTeil() {
    override val quelle: Any get() = m.id
    fun kopie() = TonClip(m).also { it.wie(this) }
    fun json(): JSONObject = JSONObject().put("id", m.id).put("v", von).put("b", bis).put("a", ab).put("l", laut.toDouble()).put("e", ein).put("x", aus).put("z", zeile)
    companion object {
        fun lies(a: JSONArray?): List<TonClip> = (0 until (a?.length() ?: 0)).mapNotNull { i -> val q = a!!.optJSONObject(i) ?: return@mapNotNull null; val id = q.optLong("id"); val m = Lager.audio.firstOrNull { it.id == id } ?: Tresor.medium(id)?.takeIf { it.art == VIDEO } ?: return@mapNotNull null
            TonClip(m).also { it.von = q.optLong("v"); it.bis = q.optLong("b"); it.ab = q.optLong("a"); it.laut = q.optDouble("l", 1.0).toFloat(); it.ein = q.optInt("e"); it.aus = q.optInt("x"); it.zeile = q.optInt("z"); it.richten(m.dauer) } }.take(Tonband.HOECHSTENS)
        /** Hintergrund-Faden */
        fun hatTon(c: Context, m: Medium) = m.art == AUDIO || runCatching { MediaMetadataRetriever().let { r -> try { r.setDataSource(c, m.uri); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null } finally { r.release() } } }.getOrDefault(false)
    }
}

/** Spielt die Tonleiste in der schnellen Vorschau mit: je Stück ein Abspieler, kurz vorher geöffnet. Aufs Bild genau ist erst der fertige Film. */
class BandSpieler(private val c: Context) {
    private class Lauf(val t: TonClip) { val sp = MediaPlayer(); var bereit = false; var springt = 0L; var gestellt = 0; var letzte = 0L; var kaputt = false }
    private val da = HashMap<TonClip, Lauf>()
    /** Bei jedem Schritt der Vorschau; [im] = Zeit im Film (ms) */
    fun mit(l: List<TonClip>, im: Long) {
        val noetig = l.filter { it.laut > .005f && im > it.ab - 1500 && im < it.ende }.sortedBy { it.ab }.take(6); val i = da.entries.iterator(); while (i.hasNext()) { val e = i.next(); if (e.key !in noetig) { schluss(e.value); i.remove() } }
        for (t in noetig) { val x = da.getOrPut(t) { oeffnen(t, maxOf(0, im - t.ab)) }; if (!x.bereit || x.kaputt) continue; val q = im - t.ab; val jetzt = android.os.SystemClock.uptimeMillis()
            runCatching { Laut.setzen(x.sp, if (q < 0) 0f else Tonband.staerke(t, q, t.lang, 1000)); if (q >= 0) { if (!x.sp.isPlaying) { if (Math.abs(x.sp.currentPosition - t.von - q) > 120) hin(x, t.von + q, jetzt); x.sp.start(); x.letzte = jetzt }
                else if ((x.springt == 0L || jetzt - x.springt > 1500) && jetzt - x.letzte > 600 && x.gestellt < 3 && Math.abs(x.sp.currentPosition - t.von - q) > 250) { x.gestellt++; hin(x, t.von + q, jetzt) } } }.onFailure { x.kaputt = true } } }
    private fun hin(x: Lauf, z: Long, jetzt: Long) { x.springt = jetzt; x.letzte = jetzt; x.sp.seekTo(z, MediaPlayer.SEEK_CLOSEST) }
    private fun oeffnen(t: TonClip, q: Long) = Lauf(t).also { x -> x.sp.setOnPreparedListener { runCatching { it.seekTo(t.von + q, MediaPlayer.SEEK_CLOSEST) }; x.bereit = true }; x.sp.setOnSeekCompleteListener { x.springt = 0 }; x.sp.setOnErrorListener { _, _, _ -> x.kaputt = true; true }; runCatching { x.sp.setDataSource(c, t.m.uri); x.sp.prepareAsync() }.onFailure { x.kaputt = true } }
    private fun schluss(x: Lauf) { Laut.weg(x.sp); runCatching { x.sp.release() } }
    fun weg() { da.values.forEach(::schluss); da.clear() }
}

/**
 * Die Zeitleiste für den Ton: oben die Stücke des Films, darunter die Tonstücke mit Wellenform. Antippen wählt; das gewählte lässt sich ziehen, auch in eine andere Zeile, und an den Griffen kürzen.
 * Neben den Stücken rollt der Finger die Leiste, zwei Finger ändern den Maßstab, ein Tipp setzt die Marke.
 */
class TonLeiste(c: Context, private val plan: FilmPlan, private val gewaehlt: (Int) -> Unit, private val marke: (Long) -> Unit, /** true = fertig gezogen */ private val geaendert: (Boolean) -> Unit) : View(c) {
    var nr = -1; var stelle = 0L; private var pps = 0f /* Bildpunkte je ms */; private var x0 = 0f; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF(); private val wellen = HashMap<Long, Takt.Companion.Huelle?>(); private val spitzen = HashMap<Long, Float>()
    private val oben = dpf(22f); private val bildH = dpf(34f); private val zeile = dpf(46f); private val rand = dpf(14f); private val griff = dpf(20f); private val anfang get() = oben + bildH + dpf(6f)
    private var art = 0; private var xa = 0f; private var ya = 0f; private var alt = TonTeil(); private var rolle = 0f; private var bewegt = false; private var zoomt = false; private var gebaut = 0
    private val laenge get() = plan.grenzen().last() / 1000
    private val jetzt get() = plan.tonband.getOrNull(nr)
    private val zoomer = android.view.ScaleGestureDetector(c, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { zoomt = true; art = 0; parent.requestDisallowInterceptTouchEvent(true); return true }
        override fun onScale(d: android.view.ScaleGestureDetector): Boolean { val t = zeit(d.focusX); pps = (pps * d.scaleFactor).coerceIn(kleinst(), dpf(400f) / 1000); x0 = t * pps + rand - d.focusX; begrenzen(); invalidate(); return true } })
    init { if (android.os.Build.VERSION.SDK_INT >= 29) addOnLayoutChangeListener { _, l, t, rr, b, _, _, _, _ -> systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, rr - l, b - t)) } }
    private fun kleinst() = minOf(dpf(40f) / 1000, (width - 2 * rand) / maxOf(1000L, laenge))
    private fun x(ms: Long) = rand + ms * pps - x0; private fun zeit(x: Float) = ((x - rand + x0) / pps).toLong()
    private fun begrenzen() { val ganz = maxOf(laenge, plan.tonband.maxOfOrNull { it.ende } ?: 0) * pps + 2 * rand + dpf(60f); x0 = x0.coerceIn(0f, maxOf(0f, ganz - width)) }
    private fun zeilen() = (Tonband.zeilen(plan.tonband) + if (plan.tonband.isEmpty() || art == ZIEHEN) 1 else 0).coerceIn(1, Tonband.ZEILEN)
    override fun onMeasure(w: Int, h: Int) { gebaut = zeilen(); setMeasuredDimension(MeasureSpec.getSize(w), (anfang + gebaut * zeile + dpf(4f)).toInt()) }
    /** Nach jeder Änderung am Film */
    fun neu() { if (nr >= plan.tonband.size) nr = -1; if (zeilen() != gebaut) requestLayout(); contentDescription = "Tonleiste: " + (if (plan.tonband.isEmpty()) "leer" else if (plan.tonband.size == 1) "1 Tonstück" else "${plan.tonband.size} Tonstücke") + (jetzt?.let { ", gewählt Nummer ${nr + 1}, ab ${zehntel(it.ab)}, Länge ${zehntel(it.lang)}, Zeile ${it.zeile + 1}" } ?: ""); if (pps > 0) begrenzen(); invalidate() }
    /** Die Vorschau läuft: Marke mitführen, die Leiste blättert mit */
    fun laufen(ms: Long) { stelle = ms; if (pps > 0) { val x = x(ms); if (x > width * .85f || x < 0) { x0 += x - width * .15f; begrenzen() } }; invalidate() }
    fun stand(): FloatArray? = if (pps > 0) floatArrayOf(pps, x0) else null
    fun stand(s: FloatArray) { pps = s[0]; x0 = s[1] }
    fun zeigen(i: Int) { nr = i; if (width == 0) { neu(); post { if (width > 0) zeigen(i) }; return }; jetzt?.let { t -> if (pps > 0) { val a = x(t.ab); if (a < 0 || a > width * .8f) { x0 += a - width * .25f; begrenzen() } } }; neu() }

    override fun onDraw(cv: Canvas) {
        if (width == 0) return; if (pps <= 0) { pps = maxOf(kleinst(), minOf(dpf(60f) / 1000, (width - 2 * rand) / maxOf(1000L, laenge))); begrenzen() }
        val g = plan.grenzen(); p.textSize = dpf(11f); p.typeface = Stil.schrift(context); val schritt = longArrayOf(500, 1000, 2000, 5000, 10_000, 30_000, 60_000, 300_000, 900_000).firstOrNull { it * pps >= dpf(52f) } ?: 3_600_000L; var t = maxOf(0L, zeit(0f)) / schritt * schritt
        while (x(t) < width) { p.color = Stil.LINIE; val x = x(t); cv.drawRect(x, dpf(14f), x + dpf(1f), oben, p); p.color = Stil.MATT; cv.drawText(if (schritt < 1000) zehntel(t) else dauer(t), x + dpf(4f), dpf(13f), p); t += schritt }
        for (i in plan.clips.indices) { val a = x(g[i] / 1000); val b = x(g[i + 1] / 1000) - dpf(1.5f); if (b < 0 || a > width) continue; r.set(a, oben, maxOf(b, a + dpf(2f)), oben + bildH); p.color = Stil.GOLD_TON; cv.drawRoundRect(r, dpf(4f), dpf(4f), p)
            Vorschau.irgendeine(plan.clips[i].herkunft)?.bild?.let { bi -> if (r.width() > dpf(10f)) { cv.save(); cv.clipRect(r); val z = maxOf(bildH / bi.height, dpf(40f) / bi.width); var xx = r.left; while (xx < r.right && xx < width) { if (xx + bi.width * z > 0) { val o = RectF(xx, r.centerY() - bi.height * z / 2, xx + bi.width * z, r.centerY() + bi.height * z / 2); cv.drawBitmap(bi, null, o, null) }; xx += bi.width * z }; cv.restore() } }
            if (r.width() > dpf(16f)) { p.color = 0xB0000000.toInt(); cv.drawRect(r.left, r.bottom - dpf(14f), minOf(r.right, r.left + dpf(20f)), r.bottom, p); p.color = Stil.TEXT; cv.drawText("${i + 1}", r.left + dpf(4f), r.bottom - dpf(3f), p) } }
        for ((i, k) in plan.tonband.withIndex()) if (i != nr) stueck(cv, k, false); jetzt?.let { stueck(cv, it, true) }
        if (plan.tonband.isEmpty()) { p.color = Stil.MATT; p.textSize = dpf(13f); cv.drawText("Noch kein eigener Ton. Unten legst du ihn an.", rand, anfang + zeile * .6f, p) }
        val e = x(laenge); if (e < width) { p.color = 0x66000000; cv.drawRect(e, oben, width.toFloat(), height.toFloat(), p); p.color = Stil.MATT; cv.drawRect(e, oben, e + dpf(1f), height.toFloat(), p) }
        val m = x(stelle); p.color = Stil.TEXT; cv.drawRect(m - dpf(1f), dpf(4f), m + dpf(1f), height.toFloat(), p); cv.drawCircle(m, dpf(6f), dpf(4f), p)
    }
    private fun stueck(cv: Canvas, k: TonClip, an: Boolean) {
        val a = x(k.ab); val b = x(k.ende); if (b < 0 || a > width) return; val y = anfang + k.zeile * zeile; r.set(a, y, maxOf(b, a + dpf(6f)), y + zeile - dpf(5f)); p.color = if (an) Stil.GOLD_DUNKEL else Stil.GOLD_TON; p.alpha = if (an) 130 else 255; cv.drawRoundRect(r, dpf(6f), dpf(6f), p); p.alpha = 255
        if (k.m.id !in wellen) { wellen[k.m.id] = Wellen.da(k.m); if (wellen[k.m.id] == null && !Wellen.zuLang(k.m)) { val m = k.m; Wellen.holen(context, m, { !isAttachedToWindow }) { wellen[m.id] = Wellen.da(m); invalidate() } } }
        val h = wellen[k.m.id]; val mitte = r.centerY() + dpf(3f); val hoch = r.height() / 2 - dpf(7f); val s = dpf(3f); p.color = if (an) Stil.TEXT else Stil.GOLD; if (k.laut < .005f) p.alpha = 90; var xx = maxOf(a + s, s / 2); val spitze = h?.let { q -> spitzen.getOrPut(k.m.id) { val l = q.voll.filterIndexed { i, _ -> i % 40 == 0 }.sorted(); if (l.isEmpty()) 1f else maxOf(1e-9f, l[(l.size * .98).toInt().coerceAtMost(l.size - 1)]) } }
        while (xx < minOf(b - s / 2, width.toFloat())) { val q = ((xx - a) / pps).toLong(); val v = if (h == null || h.voll.isEmpty()) .12f else { val i = ((k.von + q) * h.takt / 1000).toInt().coerceIn(0, h.voll.size - 1); val j = ((k.von + q + s / pps) * h.takt / 1000).toInt().coerceIn(i + 1, h.voll.size); var w = 0f; var n = 0; var z = i; val je = maxOf(1, (j - i) / 16); while (z < j) { w += h.voll[z]; n++; z += je }; Math.sqrt((w / n / spitze!!).toDouble()).toFloat().coerceIn(0f, 1f) }
            val hh = maxOf(dpf(1f), hoch * v * minOf(1f, Tonband.staerke(k, q, k.lang, 1000).let { if (k.laut < .005f) 1f else it })); cv.drawRect(xx - dpf(.8f), mitte - hh, xx + dpf(.8f), mitte + hh, p); xx += s }
        p.alpha = 255; if (r.width() > dpf(48f)) { cv.save(); cv.clipRect(r.left, r.top, r.right - if (an) griff else 0f, r.bottom); p.color = Stil.TEXT; p.textSize = dpf(10.5f); p.setShadowLayer(dpf(2f), 0f, 0f, 0xFF000000.toInt()); cv.drawText(k.m.name.substringBeforeLast('.'), maxOf(r.left, 0f) + (if (an) griff else dpf(6f)) + dpf(2f), r.top + dpf(12f), p); p.clearShadowLayer(); cv.restore() }
        if (an) { p.color = Stil.GOLD; val gb = minOf(dpf(12f), r.width() / 3); cv.drawRoundRect(RectF(r.left, r.top, r.left + gb, r.bottom), dpf(5f), dpf(5f), p); cv.drawRoundRect(RectF(r.right - gb, r.top, r.right, r.bottom), dpf(5f), dpf(5f), p); p.style = Paint.Style.STROKE; p.strokeWidth = dpf(2f); cv.drawRoundRect(r, dpf(6f), dpf(6f), p); p.style = Paint.Style.FILL }
    }
    private fun treffer(x: Float, y: Float): Int { val l = plan.tonband.indices.filter { i -> val k = plan.tonband[i]; y >= anfang + k.zeile * zeile && y < anfang + (k.zeile + 1) * zeile && x >= x(k.ab) - dpf(6f) && x <= x(k.ende) + dpf(6f) }; return if (nr in l) nr else l.lastOrNull() ?: -1 }
    private fun marken(k: TonClip): List<Long> { val l = ArrayList<Long>(); l += 0L; l += stelle; plan.grenzen().forEach { l += it / 1000 }; for (o in plan.tonband) if (o !== k) { l += o.ab; l += o.ende }; if (plan.getaktet) { var s = 0L; for (i in plan.clips.indices) { val g = plan.grenzen()[i] / 1000; if (g > zeit(width.toFloat())) break; if (g + plan.laenge(i) > zeit(0f)) plan.schlaege(i).forEach { l += g + Math.round(it * 1000) }; s++ } }; return l }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (pps <= 0) return false; zoomer.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { xa = e.x; ya = e.y; bewegt = false; zoomt = false; rolle = x0; val k = jetzt; val i = treffer(e.x, e.y); art = ROLLEN
                if (k != null && i == nr) { alt = TonTeil().also { it.wie(k) }; val a = x(k.ab); val b = x(k.ende); val eng = minOf(griff, (b - a) / 3); art = if (e.x < a + eng) LINKS else if (e.x > b - eng) RECHTS else ZIEHEN; parent.requestDisallowInterceptTouchEvent(true) } }
            MotionEvent.ACTION_MOVE -> { if (zoomt) return true; if (!bewegt) { if (Math.hypot((e.x - xa).toDouble(), (e.y - ya).toDouble()) < dpf(6f)) return true; if (art == ROLLEN && Math.abs(e.x - xa) < Math.abs(e.y - ya)) return true; bewegt = true; parent.requestDisallowInterceptTouchEvent(true); if (art == ZIEHEN) requestLayout() }
                val k = jetzt; if (art == ROLLEN || k == null) { x0 = rolle - (e.x - xa); begrenzen(); invalidate(); return true }
                // am Rand blättert die Leiste mit
                if (e.x > width - dpf(24f)) { x0 += dpf(5f); begrenzen() } else if (e.x < dpf(24f)) { x0 -= dpf(5f); begrenzen() }
                val d = ((e.x - xa + x0 - rolle) / pps).toLong(); val nah = (dpf(8f) / pps).toLong()
                when (art) { ZIEHEN -> { val neu = Tonband.einrasten(maxOf(0, alt.ab + d), alt.lang, marken(k), nah); if (neu != k.ab && neu != alt.ab + d) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); k.ab = neu; k.zeile = ((e.y - anfang) / zeile).toInt().coerceIn(0, zeilen() - 1) }
                    LINKS -> { val z = Tonband.einrasten(maxOf(0, alt.ab + d), 0, marken(k), nah).coerceIn(maxOf(0, alt.ab - alt.von), alt.ende - Tonband.KLEINST); k.von = alt.von + (z - alt.ab); k.ab = z }
                    RECHTS -> { val z = Tonband.einrasten(maxOf(0, alt.ende + d), 0, marken(k), nah); k.bis = (alt.von + (z - alt.ab)).coerceIn(alt.von + Tonband.KLEINST, k.m.dauer) } }
                k.ein = minOf(k.ein, k.lang.toInt()); k.aus = minOf(k.aus, k.lang.toInt()); geaendert(false); invalidate() }
            MotionEvent.ACTION_UP -> { if (zoomt) return true; if (!bewegt) { val i = treffer(e.x, e.y); performClick(); if (i >= 0 && i != nr) { nr = i; art = 0; neu(); gewaehlt(i) } else { if (i < 0 && nr >= 0 && e.y > anfang) { nr = -1; gewaehlt(-1) }; stelle = zeit(e.x).coerceIn(0, laenge); marke(stelle); art = 0; neu() } } else fertig() }
            MotionEvent.ACTION_CANCEL -> if (bewegt) fertig() }
        return true }
    override fun performClick(): Boolean { super.performClick(); return true }
    private fun fertig() { val w = art; art = 0; if (w != ROLLEN) jetzt?.let { it.zeile = Tonband.zeile(plan.tonband, it); eng(plan.tonband); geaendert(true) }; neu() }
    companion object { private const val ROLLEN = 1; private const val ZIEHEN = 2; private const val LINKS = 3; private const val RECHTS = 4
        /** Leere Spuren dazwischen verschwinden */
        fun eng(l: List<TonTeil>) { val z = l.map { it.zeile }.toSortedSet().toList(); l.forEach { it.zeile = z.indexOf(it.zeile) } } }
}
