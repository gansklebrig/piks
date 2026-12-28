package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Mehrere Bilder in einem goldenen Rahmen. Antippen und ein zweites antippen tauscht, ziehen verschiebt den Ausschnitt, zwei Finger vergrößern. */
class CollageSeite(c: Context, l: List<Medium>, private val fertig: () -> Unit) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private class Teil(val m: Medium) { var b: Bitmap? = null; var zoom = 1f; var x = 0f; var y = 0f }
    private val teile = ArrayList(l.sortedBy { it.datum }.map { Teil(it) }); private val plaene = plaene(l.size); private var plan = 0; private var format = 0; private var stil = 0
    private val flaeche = Flaeche(c); private val sichern = c.text("Speichern", 16f, Stil.GOLD, 600); private var speichert = false
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0); addView(c.text("Abbrechen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } }); addView(View(c), lin(0, 1, 1f)); addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { speichern() } }) })
        s.addView(flaeche, lin(VOLL, 0, 1f)); s.addView(c.text("Zwei Bilder nacheinander antippen tauscht sie, ziehen verschiebt den Ausschnitt", 13f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(20), dp(6), dp(20), 0) })
        if (plaene.size > 1) s.addView(c.chips(plaene.indices.map { "Anordnung ${it + 1}" }, 0) { plan = it; teile.forEach { t -> t.x = 0f; t.y = 0f; t.zoom = 1f }; flaeche.invalidate() })
        s.addView(c.chips(FORMATE.map { it.first }, 0) { format = it; flaeche.invalidate() }); s.addView(c.chips(STILE, 0) { stil = it; flaeche.invalidate() }.apply { setPadding(0, 0, 0, dp(10) + Rand.unten) })
        Lager.io.execute { for (t in teile) { t.b = runCatching { Vorschau.lesen(t.m, 1000) }.getOrNull(); flaeche.postInvalidate() } }
    }
    override fun zurueck(): Boolean { if (!speichert) context.act.schichtAb(this, true); return true }
    private fun speichern() {
        if (speichert) return; speichert = true; sichern.text = "Speichert …"; val a = context.act; val v = FORMATE[format].second; val w = if (v >= 1) 2700 else (2700 * v).toInt(); val h = if (v >= 1) (2700 / v).toInt() else 2700; val orte = felder(w.toFloat(), h.toFloat())
        Thread { val lf = Rechnet.an("Collage wird gespeichert"); val e = runCatching {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val gross = teile.mapIndexed { i, t -> val g = maxOf(orte[i].width(), orte[i].height()) * t.zoom * 1.4f
                Teil(t.m).also { n -> n.zoom = t.zoom; n.x = t.x; n.y = t.y; n.b = if (t.m.art != BILD) t.b else runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(a.contentResolver, t.m.uri)) { d, inf, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val f = g / minOf(inf.size.width, inf.size.height); if (f < 1) d.setTargetSize((inf.size.width * f).toInt(), (inf.size.height * f).toInt()) } }.getOrDefault(t.b).let { if (it?.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it } } }
            male(Canvas(b), w.toFloat(), h.toFloat(), gross, -1); val z = System.currentTimeMillis(); Neu.foto(a, b, "Collage_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(z), z, teile.firstOrNull { it.m.geheim }?.m) }
            lf.ende(); haupt.post { speichert = false; sichern.text = "Speichern"; if (e.isSuccess) { a.schichtAb(this, true); fertig(); Lager.laden(); if (e.getOrNull() == 0L) Meldung.zeigen(a, "Die Collage liegt jetzt im Tresor") else Fertig.zeigen(a, "Collage gespeichert", listOf(e.getOrThrow())) } else { android.util.Log.w("piks", "Collage", e.exceptionOrNull()); Meldung.zeigen(a, "Speichern ging nicht.") } } }.start()
    }

    private fun aussen(e: Float) = when (stil) { 0 -> e * 34; 1 -> e * 52; 2 -> e * 12; else -> 0f }
    private fun luecke(e: Float) = when (stil) { 0 -> e * 14; 1 -> e * 34; 2 -> e * 12; else -> 0f }
    private fun felder(w: Float, h: Float): List<RectF> {
        val e = minOf(w, h) / 1000f; val a = aussen(e); val g = luecke(e); val (z, spalten) = plaene[plan]; val o = ArrayList<RectF>(); val lang = if (spalten) w else h; val quer = if (spalten) h else w
        // Reihen mit weniger Bildern werden etwas höher
        val gew = z.map { 1f / Math.sqrt(it.toDouble()).toFloat() }; val platz = lang - 2 * a - g * (z.size - 1); var p = a
        z.forEachIndexed { i, n -> val d = platz * gew[i] / gew.sum(); val b = (quer - 2 * a - g * (n - 1)) / n; for (k in 0 until n) { val q = a + k * (b + g); o += if (spalten) RectF(p, q, p + d, q + b) else RectF(q, p, q + b, p + d) }; p += d + g }
        return o
    }
    private fun male(c: Canvas, w: Float, h: Float, t: List<Teil>, wahl: Int) {
        val e = minOf(w, h) / 1000f; val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); p.color = if (stil == 1) Stil.RAHMEN else 0xFF0B0B0B.toInt(); c.drawRect(0f, 0f, w, h, p); val l = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Stil.GOLD }
        if (stil < 2) { l.strokeWidth = e * 7; c.drawRect(e * 3.5f, e * 3.5f, w - e * 3.5f, h - e * 3.5f, l); l.color = Stil.GOLD_DUNKEL; l.strokeWidth = e * 1.6f; c.drawRect(e * 14, e * 14, w - e * 14, h - e * 14, l) }
        felder(w, h).forEachIndexed { i, r -> val x = t[i]; val b = x.b
            if (stil == 1) { p.color = 0xFF0B0B0B.toInt(); c.drawRect(r.left - e * 12, r.top - e * 12, r.right + e * 12, r.bottom + e * 12, p) }
            if (b != null) { val s = maxOf(r.width() / b.width, r.height() / b.height) * x.zoom; val mx = (b.width * s - r.width()) / 2; val my = (b.height * s - r.height()) / 2; val cx = r.centerX() + x.x * mx; val cy = r.centerY() + (x.y + if (x.y == 0f && b.height > b.width) .15f else 0f) * my
                c.save(); c.clipRect(r); p.color = -1; c.drawBitmap(b, null, RectF(cx - b.width * s / 2, cy - b.height * s / 2, cx + b.width * s / 2, cy + b.height * s / 2), p); c.restore() } else { p.color = Stil.GOLD_TON; c.drawRect(r, p) }
            if (stil < 2) { l.color = Stil.GOLD; l.strokeWidth = e * 2.2f; val o = if (stil == 1) e * 12 else 0f; c.drawRect(r.left - o, r.top - o, r.right + o, r.bottom + o, l) }
            if (i == wahl) { l.color = Stil.GOLD_HELL; l.strokeWidth = e * 10; c.drawRect(r, l) } }
    }

    private inner class Flaeche(c: Context) : View(c) {
        private var wahl = -1; private var griff = -1; private var x0 = 0f; private var y0 = 0f; private var lx = 0f; private var ly = 0f; private var bewegt = false
        init { contentDescription = "Collage" }
        private fun platz(): RectF { val v = FORMATE[format].second; val b = width - dpf(32f); val h = height - dpf(20f); val w = minOf(b, h * v); val q = w / v; return RectF((width - w) / 2, (height - q) / 2, (width + w) / 2, (height + q) / 2) }
        override fun onDraw(c: Canvas) { val r = platz(); c.save(); c.translate(r.left, r.top); male(c, r.width(), r.height(), teile, wahl); c.restore() }
        private val skala = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: ScaleGestureDetector): Boolean { teile.getOrNull(griff)?.let { it.zoom = (it.zoom * d.scaleFactor).coerceIn(1f, 5f) }; bewegt = true; invalidate(); return true } })
        override fun onTouchEvent(e: MotionEvent): Boolean {
            skala.onTouchEvent(e); val r = platz(); val f = felder(r.width(), r.height())
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; lx = e.x; ly = e.y; bewegt = false; griff = f.indexOfFirst { it.contains(e.x - r.left, e.y - r.top) } }
                MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1 && griff >= 0) { if (!bewegt && Math.hypot((e.x - x0).toDouble(), (e.y - y0).toDouble()) > dpf(8f)) bewegt = true
                    val t = teile[griff]; val b = t.b; if (bewegt && b != null) { val z = f[griff]; val s = maxOf(z.width() / b.width, z.height() / b.height) * t.zoom; val mx = (b.width * s - z.width()) / 2; val my = (b.height * s - z.height()) / 2; if (mx > 1) t.x = (t.x + (e.x - lx) / mx).coerceIn(-1f, 1f); if (my > 1) t.y = (t.y + (e.y - ly) / my).coerceIn(-1f, 1f) }; lx = e.x; ly = e.y; invalidate() }
                MotionEvent.ACTION_POINTER_UP -> { val i = if (e.actionIndex == 0) 1 else 0; lx = e.getX(i); ly = e.getY(i) }
                MotionEvent.ACTION_UP -> if (!bewegt) { if (griff < 0 || griff == wahl) wahl = -1 else if (wahl < 0) wahl = griff else { val a = teile[wahl]; teile[wahl] = teile[griff]; teile[griff] = a; for (t in listOf(teile[wahl], teile[griff])) { t.x = 0f; t.y = 0f; t.zoom = 1f }; wahl = -1 }; invalidate() }
            }
            return true
        }
    }
    companion object {
        const val MAX = 9
        private val FORMATE = listOf("1:1" to 1f, "4:5" to .8f, "9:16" to .5625f, "3:2" to 1.5f, "16:9" to 16 / 9f); private val STILE = listOf("Goldrahmen", "Passepartout", "Schlicht", "Ohne Rand")
        /** Aufteilungen in Reihen zu 1 bis 3 (oder Spalten), die ausgewogensten zuerst */
        fun plaene(n: Int): List<Pair<List<Int>, Boolean>> {
            val o = ArrayList<List<Int>>(); fun g(rest: Int, l: List<Int>) { if (rest == 0) { o += l; return }; for (k in 1..minOf(3, rest)) g(rest - k, l + k) }; g(n, emptyList())
            val s = o.filter { it.size <= 4 }.sortedBy { l -> val m = Math.sqrt(n.toDouble()); Math.abs(l.size - m) * 2 + (l.max() - l.min()) * .7 }; val r = ArrayList<Pair<List<Int>, Boolean>>(); for (l in s) { r += l to false; if (l.size > 1 || n <= 3) r += l to true }
            // gleichmäßige Gitter kommen aus Reihen und Spalten doppelt heraus
            return r.distinctBy { (l, q) -> if (l.all { it == l[0] }) (if (q) listOf(l[0], l.size) else listOf(l.size, l[0])) else l + (if (q) 99 else 98) }.take(8)
        }
    }
}
