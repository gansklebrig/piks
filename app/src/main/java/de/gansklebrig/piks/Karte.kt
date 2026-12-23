package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.OverScroller
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Landkarte in Schwarz-Gold mit deinen Bildern. Karten von OpenStreetMap, werden sparsam geladen und 30 Tage aufgehoben. */
class Karte(c: Context, private val lat: Double? = null, private val lon: Double? = null) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val f = Flaeche(c); private val lader = Executors.newFixedThreadPool(2)
    init {
        setBackgroundColor(Stil.grund); isClickable = true; addView(f, rahmen())
        addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }.apply { background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xCC0B0B0B.toInt()); setStroke(1, Stil.GOLD_DUNKEL) } }, rahmen(dp(48), dp(48)).apply { setMargins(dp(12), Rand.oben + dp(10), 0, 0) })
        addView(c.text("© OpenStreetMap-Mitwirkende", 11f, Stil.MATT).apply { setPadding(dp(8), dp(3), dp(8), dp(3)); setBackgroundColor(0xB3000000.toInt()); setOnClickListener { runCatching { c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.openstreetmap.org/copyright"))) } } }, rahmen(INHALT, INHALT, Gravity.BOTTOM or Gravity.END).apply { bottomMargin = Rand.unten })
        Lager.io.execute { val p = Analyse.punkte(); haupt.post { f.setze(p) } }
    }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); lader.shutdownNow() }

    private class Haufen(var x: Double, var y: Double, val l: ArrayList<Analyse.Punkt>)
    private inner class Flaeche(c: Context) : View(c) {
        private var punkte: List<Analyse.Punkt> = emptyList(); private var z = 5.0; private var mx = .5; private var my = .5   // Mitte in 0..1
        private val teile = object : LruCache<String, Bitmap>(48 shl 20) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
        private val offen = HashSet<String>(); private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val dunkel = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f); postConcat(ColorMatrix(floatArrayOf(-1.02f, 0f, 0f, 0f, 268f, 0f, -.93f, 0f, 0f, 244f, 0f, 0f, -.74f, 0f, 194f, 0f, 0f, 0f, 1f, 0f))) }) }
        private var haufen: List<Haufen> = emptyList(); private var hz = -1; private val roller = OverScroller(c); private var rx = 0; private var ry = 0; private var gestellt = false
        private val kachel = dpf(256f) / 1.6f
        private fun welt() = kachel * Math.pow(2.0, z)
        private fun x(l: Double) = (l + 180) / 360; private fun y(b: Double): Double { val s = Math.sin(Math.toRadians(b.coerceIn(-85.0, 85.0))); return .5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI) }
        fun setze(l: List<Analyse.Punkt>) { punkte = l; hz = -1; stellen(); invalidate() }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = stellen()
        private fun stellen() {
            if (width == 0 || gestellt) return
            if (lat != null && lon != null) { mx = x(lon); my = y(lat); z = 13.0; gestellt = true }
            else if (punkte.isNotEmpty()) { gestellt = true; val a = punkte.map { x(it.lon) }.sorted(); val b = punkte.map { y(it.lat) }.sorted(); val i = a.size / 50; val x0 = a[i]; val x1 = a[a.size - 1 - i]; val y0 = b[i]; val y1 = b[b.size - 1 - i]
                mx = (x0 + x1) / 2; my = (y0 + y1) / 2; val s = maxOf((x1 - x0) / width, (y1 - y0) / height, 1e-9) * 1.3; z = (Math.log(1 / (s * kachel)) / Math.log(2.0)).coerceIn(2.0, 14.0) }
        }
        private fun gruppieren() {
            val k = Math.round(z * 2).toInt(); if (k == hz) return; hz = k; val g = dpf(64f) / welt(); val m = HashMap<Long, Haufen>()
            for (q in punkte) { val a = x(q.lon); val b = y(q.lat); val h = m.getOrPut((a / g).toLong() * 100000000L + (b / g).toLong()) { Haufen(0.0, 0.0, ArrayList()) }; h.x += a; h.y += b; h.l += q }
            haufen = m.values.map { h -> h.x /= h.l.size; h.y /= h.l.size; h }.sortedBy { it.l.size }
        }
        override fun onDraw(c: Canvas) {
            c.drawColor(0xFF12110E.toInt()); val w = welt(); val l = mx * w - width / 2; val t = my * w - height / 2; val n = Math.floor(z + .3).toInt().coerceIn(1, 17); val k = w / (1 shl n); val r = RectF()
            var ty = Math.floor(t / k).toInt(); while (ty * k < t + height) { var tx = Math.floor(l / k).toInt(); while (tx * k < l + width) {
                if (ty in 0 until (1 shl n)) { val b = teil(n, Math.floorMod(tx, 1 shl n), ty); r.set((tx * k - l).toFloat(), (ty * k - t).toFloat(), ((tx + 1) * k - l).toFloat() + .5f, ((ty + 1) * k - t).toFloat() + .5f)
                    if (b != null) c.drawBitmap(b, null, r, dunkel) else { var q = 1; while (q <= 4 && n - q >= 1) { val e = teile.get("${n - q}/${Math.floorMod(tx, 1 shl n) shr q}/${ty shr q}"); if (e != null) { val s = e.width shr q; val ex = (Math.floorMod(tx, 1 shl n) and ((1 shl q) - 1)) * s; val ey = (ty and ((1 shl q) - 1)) * s; c.drawBitmap(e, Rect(ex, ey, ex + s, ey + s), r, dunkel); break }; q++ } } }
                tx++ }; ty++ }
            gruppieren(); val g = dpf(23f)
            for (h in haufen) { val hx = (h.x * w - l).toFloat(); val hy = (h.y * w - t).toFloat(); if (hx < -g || hy < -g || hx > width + g || hy > height + g) continue
                r.set(hx - g, hy - g, hx + g, hy + g); p.style = Paint.Style.FILL; p.color = Stil.GOLD; c.drawRect(r.left - dpf(2f), r.top - dpf(2f), r.right + dpf(2f), r.bottom + dpf(2f), p); p.color = Stil.RAHMEN; c.drawRect(r, p)
                val m = h.l[0].m; val e = Vorschau.hole(m, (g * 2).toInt()) ?: Vorschau.irgendeine(m); if (e != null) { val q = minOf(e.bild.width, e.bild.height); c.drawBitmap(e.bild, Rect((e.bild.width - q) / 2, (e.bild.height - q) / 2, (e.bild.width + q) / 2, (e.bild.height + q) / 2), r, p) } else Vorschau.bitte(m, (g * 2).toInt(), ::invalidate)
                if (h.l.size > 1) { val s = zahl(h.l.size); p.textSize = dpf(12f); p.typeface = Stil.schrift(context, 600); p.textAlign = Paint.Align.CENTER; val b = maxOf(p.measureText(s) / 2 + dpf(5f), dpf(10f)); p.color = Stil.GOLD; c.drawRect(hx + g - b, hy - g - dpf(9f), hx + g + b, hy - g + dpf(9f), p); p.color = 0xFF0B0B0B.toInt(); c.drawText(s, hx + g, hy - g + dpf(4.3f), p) } }
            if (punkte.isEmpty() && lat == null) { p.color = Stil.TEXT; p.textAlign = Paint.Align.CENTER; p.typeface = Stil.schrift(context); p.textSize = dpf(16f); c.drawText("Noch keine Bilder mit Aufnahmeort gefunden.", width / 2f, height / 2f, p) }
        }
        private fun teil(n: Int, tx: Int, ty: Int): Bitmap? {
            val k = "$n/$tx/$ty"; teile.get(k)?.let { return it }
            synchronized(offen) { if (!offen.add(k)) return null }
            runCatching { lader.execute {
                val d = File(context.cacheDir, "karte/$n-$tx-$ty.png"); var b: Bitmap? = null
                try {
                    if (d.exists() && System.currentTimeMillis() - d.lastModified() < 30L * 86400000) b = BitmapFactory.decodeFile(d.path)
                    if (b == null) { val c = URL("https://tile.openstreetmap.org/$k.png").openConnection() as HttpURLConnection; c.setRequestProperty("User-Agent", "Piks/${Updater.name(context)} (Android-Galerie; github.com/gansklebrig)"); c.connectTimeout = 10000; c.readTimeout = 15000
                        if (c.responseCode == 200) { val q = c.inputStream.use { it.readBytes() }; d.parentFile!!.mkdirs(); d.writeBytes(q); b = BitmapFactory.decodeByteArray(q, 0, q.size) }; c.disconnect() }
                } catch (_: Exception) {}
                if (b != null) { teile.put(k, b); synchronized(offen) { offen -= k }; postInvalidate() } else haupt.postDelayed({ synchronized(offen) { offen -= k } }, 15000)
            } }
            return null
        }
        private fun schieb(dx: Float, dy: Float) { val w = welt(); mx = ((mx + dx / w) + 1) % 1; my = (my + dy / w).coerceIn(0.0, 1.0); invalidate() }
        private fun zoom(f: Double, fx: Float, fy: Float) { val w = welt(); val ax = mx + (fx - width / 2) / w; val ay = my + (fy - height / 2) / w; z = (z + Math.log(f) / Math.log(2.0)).coerceIn(2.0, 18.0); val n = welt(); mx = ax - (fx - width / 2) / n; my = (ay - (fy - height / 2) / n).coerceIn(0.0, 1.0); invalidate() }
        private val skala = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: ScaleGestureDetector): Boolean { zoom(d.scaleFactor.toDouble(), d.focusX, d.focusY); return true } })
        private val g = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { roller.forceFinished(true); return true }
            override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean { schieb(dx, dy); return true }
            override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean { rx = 0; ry = 0; roller.fling(0, 0, -vx.toInt(), -vy.toInt(), -9999, 9999, -9999, 9999); postInvalidateOnAnimation(); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean { lauf(1.0, e.x, e.y); return true }
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val w = welt(); val h = haufen.lastOrNull { Math.abs(it.x * w - mx * w + width / 2 - e.x) < dpf(28f) && Math.abs(it.y * w - my * w + height / 2 - e.y) < dpf(28f) } ?: return false
                val l = h.l.map { it.m }.sortedByDescending { it.datum }; val ids = l.mapTo(HashSet()) { it.id }
                context.act.schichtAuf(RasterSeite(context, if (l.size == 1) "1 Bild hier" else "${zahl(l.size)} Bilder hier", { Lager.alle.filter { it.id in ids } })); return true
            }
        })
        private fun lauf(d: Double, fx: Float, fy: Float) { val v = android.animation.ValueAnimator.ofFloat(0f, d.toFloat()); var a = 0f; v.duration = 220; v.addUpdateListener { val n = it.animatedValue as Float; zoom(Math.pow(2.0, (n - a).toDouble()), fx, fy); a = n }; v.start() }
        override fun onTouchEvent(e: MotionEvent): Boolean { skala.onTouchEvent(e); if (!skala.isInProgress) g.onTouchEvent(e); return true }
        override fun computeScroll() { if (roller.computeScrollOffset()) { schieb((roller.currX - rx).toFloat(), (roller.currY - ry).toFloat()); rx = roller.currX; ry = roller.currY } }
    }
}
