package de.gansklebrig.piks

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.io.File

/** Video kürzen, drehen, Einzelbild speichern. Das Original bleibt immer erhalten. */
class VideoSchnitt(c: Context, private val m: Medium) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val flaeche = TextureView(c); private val band = Band(c)
    private var sp: MediaPlayer? = null; private var bereit = false; private var schirm: Surface? = null
    private var dreh = 0; private var von = 0f; private var bis = 1f; private var laeuft = false
    private val info = c.text("", 15f, Stil.MATT); private val sichern = c.text("Speichern", 16f, Stil.GOLD, 600)
    private val spiel = c.symbolText(R.drawable.ic_play, "Abspielen") { wechseln() }

    init {
        setBackgroundColor(Stil.grund); isClickable = true
        val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0)
            addView(c.text("Abbrechen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } })
            addView(View(c), lin(0, 1, 1f)); addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { speichern() } }) })
        val k = FrameLayout(c); k.addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER)); s.addView(k, lin(VOLL, 0, 1f))
        k.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> passen() }
        s.addView(info.apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(6)) })
        s.addView(band, lin(VOLL, dp(76)).apply { setMargins(dp(18), 0, dp(18), 0) })
        s.addView(LinearLayout(c).apply { setPadding(dp(8), dp(12), dp(8), dp(10) + Rand.unten)
            addView(spiel, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_drehen, "Drehen") { dreh = (dreh + 90) % 360; passen() }, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_bild, "Einzelbild") { einzelbild() }, lin(0, INHALT, 1f)) })
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t); start() }
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { sp?.release(); sp = null; bereit = false; schirm?.release(); schirm = null; return true }
            override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
        }
        zeiten()
    }
    private fun start() {
        sp = MediaPlayer().apply { setSurface(schirm); setOnPreparedListener { bereit = true; it.seekTo((von * m.dauer).toLong(), MediaPlayer.SEEK_CLOSEST) }
            setOnErrorListener { _, _, _ -> Meldung.zeigen(context.act, "Dieses Video lässt sich nicht öffnen."); true }; runCatching { setDataSource(context, m.uri); prepareAsync() } }
    }
    private fun passen() {
        val k = flaeche.parent as? View ?: return; if (k.width == 0 || m.breite == 0 || m.hoehe == 0) return
        val v = m.breite.toFloat() / m.hoehe; val q = dreh % 180 != 0; val w = if (q) k.height else k.width; val h = if (q) k.width else k.height
        val b = minOf(w.toFloat(), h * v); val lp = flaeche.layoutParams as LayoutParams; if (lp.width != b.toInt()) { lp.width = b.toInt(); lp.height = (b / v).toInt(); flaeche.post { flaeche.requestLayout() } }
        flaeche.rotation = dreh.toFloat()
    }
    private fun zeiten() { info.text = "${dauer((von * m.dauer).toLong())} bis ${dauer((bis * m.dauer).toLong())}, Länge ${dauer(((bis - von) * m.dauer).toLong())}" }
    private val takt = object : Runnable { override fun run() { val s = sp ?: return; if (!laeuft || !bereit) return; val p = s.currentPosition.toFloat() / maxOf(1, m.dauer); band.stelle = p; band.invalidate(); if (p >= bis - .001f || !s.isPlaying) { s.pause(); s.seekTo((von * m.dauer).toLong(), MediaPlayer.SEEK_CLOSEST); band.stelle = von; band.invalidate(); laufen(false) } else haupt.postDelayed(this, 40) } }
    private fun laufen(an: Boolean) { laeuft = an; (spiel.getChildAt(0) as android.widget.ImageView).setImageResource(if (an) R.drawable.ic_pause else R.drawable.ic_play); (spiel.getChildAt(1) as android.widget.TextView).text = if (an) "Pause" else "Abspielen" }
    private fun wechseln() { val s = sp ?: return; if (!bereit) return; if (laeuft) { s.pause(); laufen(false) } else { if (band.stelle < von || band.stelle >= bis - .01f) s.seekTo((von * m.dauer).toLong(), MediaPlayer.SEEK_CLOSEST); s.start(); laufen(true); haupt.postDelayed(takt, 80) } }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); haupt.removeCallbacks(takt); sp?.release(); sp = null; bereit = false }

    private fun einzelbild() {
        val us = (band.stelle * m.dauer * 1000).toLong(); val a = context.act
        Lager.io.execute {
            val e = runCatching {
                val r = MediaMetadataRetriever(); val b = try { r.setDataSource(a, m.uri); r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST) } finally { r.release() } ?: throw IllegalStateException()
                val f = File(a.cacheDir, "einzelbild.tmp"); val g = if (dreh == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(dreh.toFloat()) }, true)
                f.outputStream().use { g.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                val x = android.media.ExifInterface(f.path); x.setAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL, java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US).format(m.datum)); x.saveAttributes()
                ablegen(a, f, m.name.substringBeforeLast('.') + "_Bild.jpg", "image/jpeg", false)
            }
            haupt.post { Meldung.zeigen(a, if (e.isSuccess) "Einzelbild gespeichert" else "Das Einzelbild ließ sich nicht speichern."); if (e.isSuccess) Lager.laden() }
        }
    }
    private fun ablegen(a: Context, f: File, name: String, mime: String, video: Boolean) {
        val cr = a.contentResolver; val top = m.pfad.substringBefore('/'); val pf = if (top == "DCIM" || (video && top == "Movies")) m.pfad else if (video) "Movies/Piks" else "Pictures/Piks"
        val u = cr.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, pf); put(MediaStore.MediaColumns.DATE_TAKEN, m.datum); put(MediaStore.MediaColumns.IS_PENDING, 1) })!!
        try { cr.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); Lager.datumMerken(android.content.ContentUris.parseId(u), m.datum) } catch (e: Exception) { cr.delete(u, null, null); throw e } finally { f.delete() }
    }
    private var schreibt = false
    private fun speichern() {
        if (schreibt) return
        if (von <= 0f && bis >= 1f && dreh == 0) { Meldung.zeigen(context.act, "Schieb die goldenen Griffe, um das Video zu kürzen."); return }
        schreibt = true; if (laeuft) wechseln(); val a = context.act; sichern.text = "Speichert …"
        Lager.io.execute {
            val f = File(a.cacheDir, "schnitt.mp4")
            val e = runCatching { Exif.umpacken(a, m, f, (von * m.dauer * 1000).toLong(), if (bis >= 1f) Long.MAX_VALUE else (bis * m.dauer * 1000).toLong(), dreh) { p -> haupt.post { sichern.text = "${(p * 100).toInt()} %" } }; ablegen(a, f, m.name.substringBeforeLast('.') + "_gekürzt.mp4", "video/mp4", true) }
            f.delete()
            haupt.post { schreibt = false; sichern.text = "Speichern"; if (e.isSuccess) { zurueck(); Lager.laden(); Meldung.zeigen(a, "Als neues Video gespeichert") } else Meldung.zeigen(a, "Dieses Video lässt sich hier nicht schneiden.") }
        }
    }

    private inner class Band(c: Context) : View(c) {
        var stelle = 0f; private val bilder = arrayOfNulls<Bitmap>(9); private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val z = RectF(); private var griff = 0; private var letzterSprung = 0L
        init { contentDescription = "Video-Ausschnitt"
            Lager.io.execute { val r = MediaMetadataRetriever(); try { r.setDataSource(c, m.uri); for (i in bilder.indices) { bilder[i] = r.getScaledFrameAtTime(m.dauer * 1000 * i / bilder.size, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160); postInvalidate() } } catch (_: Exception) {} finally { r.release() } } }
        private val g get() = dpf(16f)
        override fun onLayout(a: Boolean, l: Int, t: Int, r: Int, b: Int) { systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t)) }
        private fun x(t: Float) = g + t * (width - 2 * g)
        override fun onDraw(cv: Canvas) {
            val o = dpf(6f); val u = height - dpf(6f); val b = (width - 2 * g) / bilder.size
            for ((i, k) in bilder.withIndex()) { z.set(g + i * b, o, g + (i + 1) * b, u); p.color = Stil.RAHMEN; cv.drawRect(z, p); if (k != null) { val q = z.width() / z.height(); val w = minOf(k.width.toFloat(), k.height * q); val h = w / q; cv.drawBitmap(k, Rect(((k.width - w) / 2).toInt(), ((k.height - h) / 2).toInt(), ((k.width + w) / 2).toInt(), ((k.height + h) / 2).toInt()), z, p) } }
            p.color = 0xB3000000.toInt(); cv.drawRect(g, o, x(von), u, p); cv.drawRect(x(bis), o, width - g, u, p)
            p.color = Stil.GOLD; cv.drawRect(x(von) - g, o - dpf(2f), x(von), u + dpf(2f), p); cv.drawRect(x(bis), o - dpf(2f), x(bis) + g, u + dpf(2f), p); cv.drawRect(x(von), o - dpf(2f), x(bis), o, p); cv.drawRect(x(von), u, x(bis), u + dpf(2f), p)
            p.color = 0xFF0B0B0B.toInt(); for (q in floatArrayOf(x(von) - g / 2, x(bis) + g / 2)) cv.drawRect(q - dpf(1f), height / 2f - dpf(9f), q + dpf(1f), height / 2f + dpf(9f), p)
            p.color = -1; val s = x(stelle.coerceIn(von, bis)); cv.drawRect(s - dpf(1f), o - dpf(5f), s + dpf(1f), u + dpf(5f), p)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val t = ((e.x - g) / (width - 2 * g)).coerceIn(0f, 1f); val min = (500f / maxOf(1, m.dauer)).coerceAtMost(.5f)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { if (laeuft) wechseln(); val a = Math.abs(e.x - (x(von) - g / 2)); val b = Math.abs(e.x - (x(bis) + g / 2)); griff = if (minOf(a, b) < dpf(30f)) (if (a < b) 1 else 2) else 3 }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { springe(true); griff = 0; return true }
            }
            when (griff) { 1 -> { von = minOf(t, bis - min).coerceAtLeast(0f); stelle = von }; 2 -> { bis = maxOf(t, von + min).coerceAtMost(1f); stelle = bis }; 3 -> stelle = t.coerceIn(von, bis) }
            springe(false); zeiten(); invalidate(); return true
        }
        private fun springe(sicher: Boolean) { val n = android.os.SystemClock.uptimeMillis(); if (bereit && (sicher || n - letzterSprung > 70)) { letzterSprung = n; sp?.seekTo((stelle * m.dauer).toLong(), MediaPlayer.SEEK_CLOSEST) } }
    }
}
