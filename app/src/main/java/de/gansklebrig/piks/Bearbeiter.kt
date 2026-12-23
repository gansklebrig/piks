package de.gansklebrig.piks

import android.animation.ValueAnimator
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Was an einem Bild geändert wurde. Das Original wird nie angefasst; gespeichert wird immer daneben. */
class Rezept {
    var rot = 0; var fh = false; var fv = false; var winkel = 0f
    val schnitt = RectF(0f, 0f, 1f, 1f); var verhaeltnis = 0
    val farbe = Farbe()
    class Strich(val farbe: Int, val breite: Float, val p: ArrayList<Float>)
    val striche = ArrayList<Strich>()

    fun json(): String = JSONObject().put("rot", rot).put("fh", fh).put("fv", fv).put("w", winkel.toDouble()).put("v", verhaeltnis).put("f", farbe.filter)
        .put("s", JSONArray(listOf(schnitt.left, schnitt.top, schnitt.right, schnitt.bottom).map { it.toDouble() })).put("l", feld(farbe.licht)).put("t", feld(farbe.ton)).put("e", feld(farbe.einzel))
        .put("z", JSONArray(striche.map { s -> JSONObject().put("c", s.farbe).put("b", s.breite.toDouble()).put("p", JSONArray(s.p.map { it.toDouble() })) })).toString()

    private fun feld(f: FloatArray) = JSONArray(f.map { it.toDouble() })
    fun lies(t: String) {
        val j = JSONObject(t); rot = j.optInt("rot"); fh = j.optBoolean("fh"); fv = j.optBoolean("fv"); winkel = j.optDouble("w", 0.0).toFloat(); verhaeltnis = j.optInt("v"); farbe.null0(); farbe.filter = j.optInt("f")
        j.optJSONArray("s")?.let { schnitt.set(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat(), it.getDouble(3).toFloat()) }
        for ((n, f) in listOf("l" to farbe.licht, "t" to farbe.ton, "e" to farbe.einzel)) j.optJSONArray(n)?.let { for (i in f.indices) f[i] = it.optDouble(i, 0.0).toFloat() }
        // Fassung 1.0.4 kannte sechs Regler: Helligkeit, Kontrast, Wärme, Sättigung, Schatten, Rand
        j.optJSONArray("werte")?.let { w -> val z = { i: Int -> w.optDouble(i, 0.0).toFloat() }; farbe.licht[0] = z(0); farbe.licht[1] = z(1); farbe.ton[0] = z(2); farbe.ton[2] = z(3); farbe.licht[5] = z(4); farbe.licht[Farbe.RAND] = z(5) }
        striche.clear(); j.optJSONArray("z")?.let { a -> for (i in 0 until a.length()) { val s = a.getJSONObject(i); val p = s.getJSONArray("p"); striche += Strich(s.getInt("c"), s.getDouble("b").toFloat(), ArrayList((0 until p.length()).map { p.getDouble(it).toFloat() })) } }
    }
    val leer get() = rot == 0 && !fh && !fv && winkel == 0f && schnitt.left <= 0f && schnitt.top <= 0f && schnitt.right >= 1f && schnitt.bottom >= 1f && farbe.leer && striche.isEmpty()

    /** Größe des gedrehten Bildes */
    fun rahmen(b: Int, h: Int) = if (rot % 2 == 0) b.toFloat() to h.toFloat() else h.toFloat() to b.toFloat()
    fun matrix(b: Int, h: Int): Matrix {
        val (w, ho) = rahmen(b, h); val a = Math.toRadians(Math.abs(winkel).toDouble())
        val s = (Math.cos(a) + maxOf(w / ho, ho / w) * Math.sin(a)).toFloat()
        return Matrix().apply { postTranslate(-b / 2f, -h / 2f); postRotate(rot * 90f); postScale(if (fh) -1f else 1f, if (fv) -1f else 1f); postRotate(winkel); postScale(s, s); postTranslate(w / 2, ho / 2) }
    }
    /** Malt in Rahmen-Koordinaten (0..Breite, 0..Höhe des gedrehten Bildes); [bild] ist schon gefärbt */
    fun malen(c: Canvas, bild: Bitmap, ohneAlles: Boolean = false) {
        c.drawBitmap(bild, matrix(bild.width, bild.height), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        if (ohneAlles) return
        val (w, h) = rahmen(bild.width, bild.height); val v = farbe.licht[Farbe.RAND] / 50f
        if (v != 0f) { val l = schnitt.left * w; val t = schnitt.top * h; val r = schnitt.right * w; val u = schnitt.bottom * h; val f = if (v > 0) 0x000000 else 0xFFFFFF
            val rad = Math.hypot((r - l) / 2.0, (u - t) / 2.0).toFloat() * 1.05f; val q = Paint().apply { shader = RadialGradient((l + r) / 2, (t + u) / 2, rad, intArrayOf(f, f, ((Math.abs(v) * 215).toInt() shl 24) or f), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP); isDither = true }
            c.drawRect(0f, 0f, w, h, q) }
        val lang = maxOf(w, h); val z = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        for (s in striche) { z.color = s.farbe; z.strokeWidth = s.breite * lang; c.drawPath(pfad(s, w, h), z) }
    }
    private fun pfad(s: Strich, w: Float, h: Float) = Path().apply {
        val q = s.p; if (q.size < 2) return@apply
        moveTo(q[0] * w, q[1] * h); if (q.size == 2) lineTo(q[0] * w + .1f, q[1] * h)
        var i = 2; while (i + 1 < q.size) { val mx = (q[i - 2] + q[i]) / 2 * w; val my = (q[i - 1] + q[i + 1]) / 2 * h; quadTo(q[i - 2] * w, q[i - 1] * h, mx, my); i += 2 }
        if (q.size > 2) lineTo(q[q.size - 2] * w, q[q.size - 1] * h)
    }
    companion object {
        val SEITEN = listOf("Frei" to 0f, "Original" to -1f, "1:1" to 1f, "4:5" to .8f, "3:4" to .75f, "2:3" to 2 / 3f, "9:16" to .5625f, "4:3" to 4 / 3f, "3:2" to 1.5f, "16:9" to 16 / 9f)
    }
}

class Bearbeiter(c: Context, private val m: Medium, private val fertig: (Long) -> Unit) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val r = Rezept()
    private val origId = Lager.original[m.id]; private val quelle: Medium = origId?.let { Lager.nachId[it] } ?: m
    private var bild: Bitmap? = null; private val tafel = FarbTafel(c, r.farbe) { los -> schau.faerben(); if (los) merken() }
    private val schau = Schau(c); private val unten = FrameLayout(c); private val reiter = LinearLayout(c)
    private var teil = 0; private val verlauf = ArrayList<String>(); private var letzter = ""; private var anfang = ""
    private val zurueckKnopf = c.symbol(R.drawable.ic_undo, "Rückgängig") { undo() }
    private val sichern = c.text("Speichern", 16f, Stil.GOLD, 600)
    private var speichert = false
    private var stiftFarbe = Stil.GOLD; private var stiftDicke = 1

    init {
        setBackgroundColor(Stil.grund); isClickable = true
        val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0); minimumHeight = dp(52) + Rand.oben
            addView(c.text("Abbrechen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } })
            addView(View(c), lin(0, 1, 1f)); addView(zurueckKnopf); addView(View(c), lin(0, 1, 1f))
            addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { speichern() } })
        })
        s.addView(schau, lin(VOLL, 0, 1f)); s.addView(unten, lin(VOLL, INHALT))
        s.addView(View(c).apply { setBackgroundColor(Stil.LINIE) }, lin(VOLL, 1)); s.addView(reiter.apply { setPadding(dp(4), dp(4), dp(4), dp(4) + Rand.unten) })
        origId?.let { Lager.rezept(m.id)?.let { t -> runCatching { r.lies(t) } } }
        letzter = r.json(); anfang = letzter
        zeigeTeil(0); knopfStand()
        Lager.io.execute {
            val b = runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, quelle.uri)) { d, i, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val f = 1700f / maxOf(i.size.width, i.size.height); if (f < 1) d.setTargetSize(maxOf(1, (i.size.width * f).toInt()), maxOf(1, (i.size.height * f).toInt())) } }.getOrNull()
            b?.let { tafel.vorbereiten(it) }
            haupt.post { if (b == null) { Meldung.zeigen(c.act, "Dieses Bild lässt sich nicht bearbeiten."); weg() } else { bild = b; schau.requestLayout(); schau.faerben(); if (teil == 3) tafel.filterNeu() } }
        }
    }
    override fun zurueck(): Boolean {
        if (speichert) return true
        if (r.json() != anfang) Blatt(context).titel("Änderungen verwerfen?").knoepfe("Verwerfen", "Weiter bearbeiten") { weg() }.zeigen() else weg()
        return true
    }
    private fun weg() = context.act.schichtAb(this, true)
    private fun merken() { val j = r.json(); if (j != letzter) { verlauf += letzter; if (verlauf.size > 60) verlauf.removeAt(0); letzter = j }; knopfStand() }
    private fun undo() { val j = verlauf.removeLastOrNull() ?: return; r.lies(j); letzter = j; schau.nachgeben(); schau.faerben(); zeigeTeil(teil); knopfStand() }
    private fun knopfStand() { zurueckKnopf.alpha = if (verlauf.isEmpty()) .25f else 1f; zurueckKnopf.isEnabled = verlauf.isNotEmpty(); val g = r.json() != anfang; sichern.alpha = if (g) 1f else .4f; sichern.isEnabled = g }

    // ---------- Werkzeuge ----------
    private fun zeigeTeil(t: Int) {
        teil = t; val c = context
        reiter.removeAllViews()
        fun k(n: Int, res: Int, w: String) = reiter.addView(c.symbolText(res, w, if (teil == n) Stil.GOLD else Stil.TEXT) { zeigeTeil(n) }, lin(0, INHALT, 1f))
        k(0, R.drawable.ic_schneiden, "Zuschneiden"); k(1, R.drawable.ic_licht, "Licht"); k(2, R.drawable.ic_farbe, "Farbe"); k(3, R.drawable.ic_filter, "Filter"); k(4, R.drawable.ic_zeichnen, "Zeichnen")
        unten.removeAllViews()
        val s = c.spalte(); unten.addView(s, rahmen(VOLL, INHALT))
        when (t) {
            0 -> {
                val reihe = c.chips(Rezept.SEITEN.map { it.first }, r.verhaeltnis) { r.verhaeltnis = it; schau.verhaeltnisSetzen(); merken() }
                s.addView(reihe)
                val gerade = Drehregler(c).apply { werte = listOf(Wert("Gerade rücken", -30f, 30f, .5f, "°")); stand = floatArrayOf(r.winkel); geaendert = { los -> r.winkel = stand[0]; schau.invalidate(); if (los) merken() } }
                s.addView(c.reglerZeile(gerade,
                    c.symbolText(R.drawable.ic_spiegeln, "Spiegeln") { r.fh = !r.fh; r.winkel = 0f - r.winkel; val a = r.schnitt; a.set(1 - a.right, a.top, 1 - a.left, a.bottom); r.striche.forEach { q -> for (i in q.p.indices step 2) q.p[i] = 1 - q.p[i] }; schau.invalidate(); merken(); zeigeTeil(0) },
                    c.symbolText(R.drawable.ic_drehen, "Drehen") { drehen(); merken() }))
            }
            1 -> tafel.licht(s)
            2 -> tafel.farbe(s)
            3 -> tafel.filter(s)
            4 -> {
                s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(12), dp(12), 0)
                    for (f in intArrayOf(Stil.GOLD, -1, 0xFF000000.toInt(), 0xFFD9452B.toInt(), 0xFF6FA03C.toInt(), 0xFFF2D24A.toInt())) addView(FarbTupfer(c, f), LinearLayout.LayoutParams(dp(48), dp(48))) })
                s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(4), dp(12), dp(12)); listOf("Fein", "Mittel", "Dick").forEachIndexed { i, n -> addView(c.text(n, 15f, if (i == stiftDicke) Stil.GOLD else Stil.MATT).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(20), 0, dp(20), 0); setOnClickListener { stiftDicke = i; zeigeTeil(3) } }) } })
            }
        }
        schau.teilNeu()
    }
    private inner class FarbTupfer(c: Context, val f: Int) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { contentDescription = "Stiftfarbe " + when (f) { Stil.GOLD -> "Gold"; -1 -> "Weiß"; 0xFF000000.toInt() -> "Schwarz"; 0xFFD9452B.toInt() -> "Rot"; 0xFF6FA03C.toInt() -> "Grün"; else -> "Gelb" }; setOnClickListener { stiftFarbe = f; (parent as View).let { v -> (v as LinearLayout).let { l -> for (i in 0 until l.childCount) l.getChildAt(i).invalidate() } } } }
        override fun onDraw(cv: Canvas) { val x = width / 2f; p.style = Paint.Style.FILL; p.color = f; cv.drawCircle(x, x, dpf(12f), p); p.style = Paint.Style.STROKE; p.strokeWidth = dpf(if (stiftFarbe == f) 2f else 1f); p.color = if (stiftFarbe == f) Stil.GOLD_HELL else Stil.LINIE; cv.drawCircle(x, x, dpf(if (stiftFarbe == f) 17f else 12f), p) }
    }
    private fun drehen() {
        val a = RectF(r.schnitt); r.schnitt.set(1 - a.bottom, a.left, 1 - a.top, a.right)
        r.striche.forEach { q -> var i = 0; while (i + 1 < q.p.size) { val x = q.p[i]; q.p[i] = 1 - q.p[i + 1]; q.p[i + 1] = x; i += 2 } }
        // Gespiegelt wird erst nach dem Drehen – beim Weiterdrehen tauschen die beiden Achsen
        r.rot = (r.rot + 1) % 4; val t = r.fh; r.fh = r.fv; r.fv = t
        schau.gedreht(); if (r.verhaeltnis > 1) { schau.verhaeltnisSetzen() }
    }
    // ---------- Speichern ----------
    private fun speichern() {
        if (speichert || bild == null) return
        speichert = true; sichern.text = "Speichert …"; val a = context.act
        if (r.leer) { speichert = false; weg(); if (origId != null) Aktionen.zumOriginal(a, m); return }
        Lager.io.execute {
            val e = runCatching { schreiben(a) }
            haupt.post {
                speichert = false; sichern.text = "Speichern"
                e.onSuccess { id -> weg(); fertig(id); Meldung.zeigen(a, "Gespeichert, das Original bleibt erhalten") }.onFailure { Meldung.zeigen(a, "Speichern ging nicht: ${it.message ?: "unbekannter Fehler"}") }
            }
        }
    }
    private fun schreiben(a: MainActivity): Long {
        fun lies(grenze: Long) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(a.contentResolver, quelle.uri)) { d, i, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val n = i.size.width.toLong() * i.size.height; if (n > grenze) { val f = Math.sqrt(grenze.toDouble() / n); d.setTargetSize((i.size.width * f).toInt(), (i.size.height * f).toInt()) } }
        fun rechnen(grenze: Long): Bitmap {
            val b = Faerber.anwenden(lies(grenze), r.farbe, true); val (w, h) = r.rahmen(b.width, b.height); val s = r.schnitt; val l = s.left * w; val t = s.top * h
            val aus = Bitmap.createBitmap(maxOf(1, Math.round(s.width() * w)), maxOf(1, Math.round(s.height() * h)), Bitmap.Config.ARGB_8888); val c = Canvas(aus); c.translate(-l, -t); r.malen(c, b); b.recycle(); return aus
        }
        val aus = try { rechnen(52_000_000) } catch (_: OutOfMemoryError) { rechnen(16_000_000) }
        val png = quelle.mime == "image/png"; val f = File(a.cacheDir, "bearbeitet.tmp")
        f.outputStream().use { if (!aus.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it)) throw IllegalStateException("Bild nicht schreibbar") }; aus.recycle()
        if (!png) runCatching { Exif.uebertragen(a, quelle, f) }
        val cr = a.contentResolver; val ordner = quelle.pfad.takeIf { it.substringBefore('/') in setOf("DCIM", "Pictures") } ?: "Pictures/Piks"
        val u = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, quelle.name.substringBeforeLast('.') + "_bearbeitet" + if (png) ".png" else ".jpg"); put(MediaStore.MediaColumns.MIME_TYPE, if (png) "image/png" else "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, ordner); put(MediaStore.MediaColumns.DATE_TAKEN, quelle.datum); put(MediaStore.MediaColumns.IS_PENDING, 1) }) ?: throw IllegalStateException("kein Speicherplatz")
        try { cr.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { cr.delete(u, null, null); throw e } finally { f.delete() }
        val id = ContentUris.parseId(u); Lager.datumMerken(id, quelle.datum); Lager.bearbeitet(id, quelle.id, r.json())
        if (m.id != quelle.id) {   // vorherige Bearbeitung ablösen; sie gehört dieser App und darf ohne Rückfrage weg
            Lager.tat { Lager.db.execSQL("INSERT OR IGNORE INTO albumbild SELECT album, ? FROM albumbild WHERE medium=?", arrayOf<Any>(id, m.id)); Lager.db.execSQL("DELETE FROM bearb WHERE kopie=?", arrayOf<Any>(m.id)) }
            if (m.id in Lager.fav) Lager.favorit(listOf(id), true)
            runCatching { cr.delete(m.uri, null, null) }
        }
        return id
    }

    // ---------- Bildfläche ----------
    private inner class Schau(c: Context) : View(c) {
        private val sicht = RectF(0f, 0f, 1f, 1f); private var anim: ValueAnimator? = null   // sichtbarer Ausschnitt (0..1 im Rahmen)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var vergleich = false
        private var griff = 0; private var lx = 0f; private var ly = 0f; private var strich: Rezept.Strich? = null
        private val a = RectF(); private var sperre: List<android.graphics.Rect> = emptyList()
        private var bunt: Bitmap? = null; private val maler = Faerber.Vorschau { b -> bunt = b; invalidate() }
        fun faerben() { bild?.let { maler.bitte(it, r.farbe.kopie()) } }
        private fun masse() = bild?.let { r.rahmen(it.width, it.height) }
        private fun zielSicht() = if (teil == 0) RectF(0f, 0f, 1f, 1f) else RectF(r.schnitt)
        fun teilNeu() { gleite(zielSicht()) }
        fun nachgeben() { sicht.set(zielSicht()); invalidate() }
        fun gedreht() { sicht.set(zielSicht()); invalidate() }
        private fun gleite(z: RectF) { val v = RectF(sicht); if (v == z) { invalidate(); return }; anim?.cancel(); anim = ValueAnimator.ofFloat(0f, 1f).apply { duration = 240; interpolator = sanft; addUpdateListener { val t = it.animatedValue as Float; sicht.set(v.left + (z.left - v.left) * t, v.top + (z.top - v.top) * t, v.right + (z.right - v.right) * t, v.bottom + (z.bottom - v.bottom) * t); invalidate() }; start() } }

        /** Platz des ganzen Rahmens auf dem Schirm */
        private fun platz(): RectF? {
            val (w, h) = masse() ?: return null; val rand = dpf(20f); val b = width - 2 * rand; val ho = height - 2 * dpf(14f); val sw = sicht.width() * w; val sh = sicht.height() * h
            val s = minOf(b / sw, ho / sh); val l = (width - sw * s) / 2 - sicht.left * w * s; val t = (height - sh * s) / 2 - sicht.top * h * s; a.set(l, t, l + w * s, t + h * s); return a
        }
        override fun onDraw(c: Canvas) {
            val b = bild ?: return; val z = platz() ?: return; val (w, _) = masse()!!; val s = z.width() / w
            val sl = z.left + r.schnitt.left * z.width(); val st = z.top + r.schnitt.top * z.height(); val sr = z.left + r.schnitt.right * z.width(); val su = z.top + r.schnitt.bottom * z.height()
            c.save(); if (teil == 0) c.clipRect(z) else c.clipRect(z.left + sicht.left * z.width(), z.top + sicht.top * z.height(), z.left + sicht.right * z.width(), z.top + sicht.bottom * z.height())
            c.translate(z.left, z.top); c.scale(s, s); r.malen(c, if (vergleich) b else bunt ?: b, vergleich); c.restore()
            val ecken = if (teil != 0) emptyList() else { val g = dp(30); listOf(sl to st, sl to su, sr to st, sr to su).map { (x, y) -> android.graphics.Rect(x.toInt() - g, y.toInt() - g, x.toInt() + g, y.toInt() + g) } }
            if (ecken != sperre) { sperre = ecken; systemGestureExclusionRects = ecken }
            if (teil == 0) {
                p.style = Paint.Style.FILL; p.color = 0xA6000000.toInt(); c.drawRect(z.left, z.top, z.right, st, p); c.drawRect(z.left, su, z.right, z.bottom, p); c.drawRect(z.left, st, sl, su, p); c.drawRect(sr, st, z.right, su, p)
                p.color = 0x59C9A24A; for (k in 1..2) { val x = sl + (sr - sl) * k / 3; val y = st + (su - st) * k / 3; c.drawRect(x, st, x + 1, su, p); c.drawRect(sl, y, sr, y + 1, p) }
                p.style = Paint.Style.STROKE; p.color = Stil.GOLD; p.strokeWidth = dpf(1f); c.drawRect(sl, st, sr, su, p); p.strokeWidth = dpf(3f); val e = dpf(20f)
                c.drawLines(floatArrayOf(sl, st, sl + e, st, sl, st, sl, st + e, sr, st, sr - e, st, sr, st, sr, st + e, sl, su, sl + e, su, sl, su, sl, su - e, sr, su, sr - e, su, sr, su, sr, su - e), p)
            }
        }
        private fun soll(): Float { val v = Rezept.SEITEN[r.verhaeltnis].second; val (w, h) = masse() ?: return 0f; return if (v < 0) w / h else v }
        fun verhaeltnisSetzen() {
            val v = soll(); if (v == 0f) return; val (w, h) = masse() ?: return
            // größtmöglicher Ausschnitt um die bisherige Mitte
            val q = v * h / w; val s = r.schnitt; val cx = s.centerX(); val cy = s.centerY(); val b: Float; val ho: Float; if (q > 1) { b = 1f; ho = 1 / q } else { ho = 1f; b = q }
            val l = (cx - b / 2).coerceIn(0f, 1 - b); val t = (cy - ho / 2).coerceIn(0f, 1 - ho); s.set(l, t, l + b, t + ho); invalidate()
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val z = platz() ?: return true
            when (teil) { 0 -> schneiden(e, z); 4 -> zeichnen(e, z)
                else -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { vergleich = true; invalidate() }; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { vergleich = false; invalidate() } } }
            return true
        }
        private fun zeichnen(e: MotionEvent, z: RectF) {
            fun x(v: Float) = (v - z.left) / z.width()
            fun y(v: Float) = (v - z.top) / z.height()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> strich = Rezept.Strich(stiftFarbe, floatArrayOf(.004f, .009f, .02f)[stiftDicke] * maxOf(sicht.width(), sicht.height()), arrayListOf(x(e.x), y(e.y))).also { r.striche += it }
                MotionEvent.ACTION_MOVE -> strich?.let { s -> for (i in 0 until e.historySize) { s.p += x(e.getHistoricalX(i)); s.p += y(e.getHistoricalY(i)) }; s.p += x(e.x); s.p += y(e.y) }
                MotionEvent.ACTION_UP -> { strich = null; merken() }
                MotionEvent.ACTION_CANCEL -> { strich?.let { r.striche -= it }; strich = null }
            }
            invalidate()
        }
        private fun schneiden(e: MotionEvent, z: RectF) {
            val s = r.schnitt; val g = dpf(34f)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lx = e.x; ly = e.y; val l = z.left + s.left * z.width(); val t = z.top + s.top * z.height(); val re = z.left + s.right * z.width(); val u = z.top + s.bottom * z.height()
                    griff = 0; if (e.x in l - g..re + g && e.y in t - g..u + g) {
                        if (Math.abs(e.x - l) < g && Math.abs(e.x - l) <= Math.abs(e.x - re)) griff = griff or 1 else if (Math.abs(e.x - re) < g) griff = griff or 4
                        if (Math.abs(e.y - t) < g && Math.abs(e.y - t) <= Math.abs(e.y - u)) griff = griff or 2 else if (Math.abs(e.y - u) < g) griff = griff or 8
                        if (griff == 0) griff = 16 }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.x - lx) / z.width(); val dy = (e.y - ly) / z.height(); lx = e.x; ly = e.y; val min = .06f; val v = soll()
                    if (griff == 16) { val x = dx.coerceIn(-s.left, 1 - s.right); val y = dy.coerceIn(-s.top, 1 - s.bottom); s.offset(x, y) }
                    else if (griff != 0) {
                        if (v == 0f) {
                            if (griff and 1 != 0) s.left = (s.left + dx).coerceIn(0f, s.right - min); if (griff and 4 != 0) s.right = (s.right + dx).coerceIn(s.left + min, 1f)
                            if (griff and 2 != 0) s.top = (s.top + dy).coerceIn(0f, s.bottom - min); if (griff and 8 != 0) s.bottom = (s.bottom + dy).coerceIn(s.top + min, 1f)
                        } else {
                            val (w, h) = masse()!!; val q = v * h / w   // Breite = q · Höhe (in 0..1-Maßen)
                            val zw = if (griff and 5 != 0) (if (griff and 1 != 0) -dx else dx) else (if (griff and 2 != 0) -dy else dy) * q
                            val fx = if (griff and 1 != 0) s.right else if (griff and 4 != 0) s.left else s.centerX(); val fy = if (griff and 2 != 0) s.bottom else if (griff and 8 != 0) s.top else s.centerY()
                            val maxB = when { griff and 1 != 0 -> fx; griff and 4 != 0 -> 1 - fx; else -> 2 * minOf(fx, 1 - fx) }; val maxH = when { griff and 2 != 0 -> fy; griff and 8 != 0 -> 1 - fy; else -> 2 * minOf(fy, 1 - fy) }
                            val b = (s.width() + zw).coerceIn(minOf(min, maxB), minOf(maxB, maxH * q)); val ho = b / q
                            val l = if (griff and 1 != 0) fx - b else if (griff and 4 != 0) fx else fx - b / 2; val t = if (griff and 2 != 0) fy - ho else if (griff and 8 != 0) fy else fy - ho / 2; s.set(l, t, l + b, t + ho)
                        }
                    }
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (griff != 0) merken(); griff = 0 }
            }
        }
    }
}
