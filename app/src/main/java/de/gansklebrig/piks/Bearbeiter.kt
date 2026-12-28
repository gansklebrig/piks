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
    /** art 0 = Stift, 1 = Verpixeln. Punkte 0..1 im Rahmen, Breite im Verhältnis zur langen Seite */
    class Strich(val farbe: Int, var breite: Float, val p: ArrayList<Float>, val art: Int = 0)
    class Schrift(var text: String, var x: Float, var y: Float, var gr: Float, var winkel: Float, var farbe: Int, var art: Int)
    val schriften = ArrayList<Schrift>()
    val striche = ArrayList<Strich>()
    /** Entfernte Stellen, in Koordinaten des Originals – sie kommen vor allem anderen */
    val flecke = ArrayList<Fleck>()
    /** Füllt die entfernten Stellen direkt in [b] (muss veränderbar sein) */
    fun fuellen(b: Bitmap) { for (f in flecke) { val (l, t, r, u) = f.bereich(b.width, b.height); val w = r - l; val h = u - t; if (w <= 0 || h <= 0) continue; val p = IntArray(w * h); b.getPixels(p, 0, w, l, t, w, h); b.setPixels(f.anwenden(p, b.width, b.height), 0, w, l, t, w, h) } }
    /** Was der Strich [s] (in Rahmen-Koordinaten) im ungedrehten Bild b×h überdeckt */
    fun maske(s: Strich, b: Int, h: Int): BooleanArray {
        val (rw, rh) = rahmen(b, h); val zurueck = Matrix(); matrix(b, h).invert(zurueck); val m = Bitmap.createBitmap(b, h, Bitmap.Config.ALPHA_8); val c = Canvas(m); c.setMatrix(zurueck)
        c.drawPath(pfad(s, rw, rh), Paint().apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = s.breite * maxOf(rw, rh); color = -0x1000000 })
        val z = java.nio.ByteBuffer.allocate(m.rowBytes * h); m.copyPixelsToBuffer(z); val r = m.rowBytes; return BooleanArray(b * h) { z.get(it / b * r + it % b).toInt() != 0 }
    }

    fun json(): String = JSONObject().put("rot", rot).put("fh", fh).put("fv", fv).put("w", winkel.toDouble()).put("v", verhaeltnis).put("f", farbe.filter)
        .put("s", JSONArray(listOf(schnitt.left, schnitt.top, schnitt.right, schnitt.bottom).map { it.toDouble() })).put("l", feld(farbe.licht)).put("t", feld(farbe.ton)).put("e", feld(farbe.einzel))
        .put("z", JSONArray(striche.map { s -> JSONObject().put("c", s.farbe).put("b", s.breite.toDouble()).put("a", s.art).put("p", JSONArray(s.p.map { it.toDouble() })) }))
        .put("tx", JSONArray(schriften.map { JSONObject().put("t", it.text).put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("g", it.gr.toDouble()).put("w", it.winkel.toDouble()).put("c", it.farbe).put("a", it.art) })).also { if (flecke.isNotEmpty()) it.put("x", JSONArray(flecke.map { f -> f.text })) }.toString()

    private fun feld(f: FloatArray) = JSONArray(f.map { it.toDouble() })
    fun lies(t: String) {
        val j = JSONObject(t); rot = j.optInt("rot"); fh = j.optBoolean("fh"); fv = j.optBoolean("fv"); winkel = j.optDouble("w", 0.0).toFloat(); verhaeltnis = j.optInt("v"); farbe.null0(); farbe.filter = j.optInt("f")
        j.optJSONArray("s")?.let { schnitt.set(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat(), it.getDouble(3).toFloat()) }
        for ((n, f) in listOf("l" to farbe.licht, "t" to farbe.ton, "e" to farbe.einzel)) j.optJSONArray(n)?.let { for (i in f.indices) f[i] = it.optDouble(i, 0.0).toFloat() }
        // Fassung 1.0.4 kannte sechs Regler: Helligkeit, Kontrast, Wärme, Sättigung, Schatten, Rand
        j.optJSONArray("werte")?.let { w -> val z = { i: Int -> w.optDouble(i, 0.0).toFloat() }; farbe.licht[0] = z(0); farbe.licht[1] = z(1); farbe.ton[0] = z(2); farbe.ton[2] = z(3); farbe.licht[5] = z(4); farbe.licht[Farbe.RAND] = z(5) }
        striche.clear(); j.optJSONArray("z")?.let { a -> for (i in 0 until a.length()) { val s = a.getJSONObject(i); val p = s.getJSONArray("p"); striche += Strich(s.getInt("c"), s.getDouble("b").toFloat(), ArrayList((0 until p.length()).map { p.getDouble(it).toFloat() }), s.optInt("a")) } }
        schriften.clear(); j.optJSONArray("tx")?.let { a -> for (i in 0 until a.length()) { val o = a.getJSONObject(i); schriften += Schrift(o.getString("t"), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getDouble("g").toFloat(), o.getDouble("w").toFloat(), o.getInt("c"), o.optInt("a")) } }
        val alt = flecke.associateBy { it.text }; flecke.clear(); j.optJSONArray("x")?.let { a -> for (i in 0 until a.length()) { val q = a.getString(i); flecke += alt[q] ?: Fleck.lies(q) } }
    }
    val leer get() = rot == 0 && !fh && !fv && winkel == 0f && schnitt.left <= 0f && schnitt.top <= 0f && schnitt.right >= 1f && schnitt.bottom >= 1f && farbe.leer && striche.isEmpty() && schriften.isEmpty() && flecke.isEmpty()

    /** Größe des gedrehten Bildes */
    fun rahmen(b: Int, h: Int) = if (rot % 2 == 0) b.toFloat() to h.toFloat() else h.toFloat() to b.toFloat()
    fun matrix(b: Int, h: Int): Matrix {
        val (w, ho) = rahmen(b, h); val a = Math.toRadians(Math.abs(winkel).toDouble())
        val s = (Math.cos(a) + maxOf(w / ho, ho / w) * Math.sin(a)).toFloat()
        return Matrix().apply { postTranslate(-b / 2f, -h / 2f); postRotate(rot * 90f); postScale(if (fh) -1f else 1f, if (fv) -1f else 1f); postRotate(winkel); postScale(s, s); postTranslate(w / 2, ho / 2) }
    }
    /** Drehen, Spiegeln, Geraderücken: Gemaltes, Verpixeltes und Schrift wandern mit dem Bild mit – ein verdecktes Gesicht bleibt verdeckt. */
    fun umformen(b: Int, h: Int, tun: () -> Unit) {
        val alt = matrix(b, h); val (w0, h0) = rahmen(b, h); tun(); val neu = matrix(b, h); val (w1, h1) = rahmen(b, h)
        val d = Matrix(); if (!alt.invert(d)) return; d.postConcat(neu); val k = d.mapRadius(1f); val q = FloatArray(2)
        fun punkt(x: Float, y: Float) { q[0] = x * w0; q[1] = y * h0; d.mapPoints(q); q[0] /= w1; q[1] /= h1 }
        for (s in striche) { s.breite *= k; var i = 0; while (i + 1 < s.p.size) { punkt(s.p[i], s.p[i + 1]); s.p[i] = q[0]; s.p[i + 1] = q[1]; i += 2 } }
        val v = FloatArray(9); d.getValues(v); val gespiegelt = v[0] * v[4] - v[1] * v[3] < 0
        for (t in schriften) { punkt(t.x, t.y); t.x = q[0]; t.y = q[1]; t.gr *= k; val a = Math.toRadians(t.winkel.toDouble()); q[0] = Math.cos(a).toFloat(); q[1] = Math.sin(a).toFloat(); d.mapVectors(q)
            var g = Math.toDegrees(Math.atan2(q[1].toDouble(), q[0].toDouble())).toFloat(); if (gespiegelt && Math.abs(g) > 90) g += if (g > 0) -180f else 180f; t.winkel = g }
    }

    private val klein = HashMap<Int, Bitmap>(); private var kleinFuer = ""
    /** Grob gemitteltes Bild: ein Bildpunkt je Kästchen */
    private fun koernig(bild: Bitmap, zelle: Int, w: Float, h: Float): Bitmap {
        val fuer = System.identityHashCode(bild).toString() + farbe.schluessel() + "$rot$fh$fv$winkel"; if (fuer != kleinFuer) { klein.clear(); kleinFuer = fuer }
        return klein.getOrPut(zelle) {
            var q = bild; val n = maxOf(1, (w / zelle).toInt() + 1); while (q.width / 2 > n && q.height > 3 && q.width > 3) q = Bitmap.createScaledBitmap(q, q.width / 2, q.height / 2, true)
            val z = Bitmap.createBitmap(n, maxOf(1, (h / zelle).toInt() + 1), Bitmap.Config.ARGB_8888); val mx = Matrix().apply { setScale(bild.width.toFloat() / q.width, bild.height.toFloat() / q.height); postConcat(matrix(bild.width, bild.height)); postScale(1f / zelle, 1f / zelle) }
            Canvas(z).drawBitmap(q, mx, Paint(Paint.FILTER_BITMAP_FLAG)); z
        }
    }
    private val zier by lazy { runCatching { android.graphics.Typeface.createFromAsset(Lager.ctx.assets, "schrift/Marcellus.ttf") }.getOrNull() }
    fun schriftPinsel(t: Schrift, lang: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = t.gr * lang; color = t.farbe; textAlign = Paint.Align.CENTER
        typeface = if (t.art == 1) zier else Stil.schrift(Lager.ctx, 600)
        if (t.farbe != 0xFF000000.toInt()) setShadowLayer(t.gr * lang * .08f, 0f, t.gr * lang * .02f, 0xB3000000.toInt()) }

    /** Malt in Rahmen-Koordinaten (0..Breite, 0..Höhe des gedrehten Bildes); [bild] ist schon gefärbt */
    fun malen(c: Canvas, bild: Bitmap, ohneAlles: Boolean = false) {
        c.drawBitmap(bild, matrix(bild.width, bild.height), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        if (ohneAlles) return
        val (w, h) = rahmen(bild.width, bild.height); val v = farbe.licht[Farbe.RAND] / 50f
        if (v != 0f) { val l = schnitt.left * w; val t = schnitt.top * h; val r = schnitt.right * w; val u = schnitt.bottom * h; val f = if (v > 0) 0x000000 else 0xFFFFFF
            val rad = Math.hypot((r - l) / 2.0, (u - t) / 2.0).toFloat() * 1.05f; val q = Paint().apply { shader = RadialGradient((l + r) / 2, (t + u) / 2, rad, intArrayOf(f, f, ((Math.abs(v) * 215).toInt() shl 24) or f), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP); isDither = true }
            c.drawRect(0f, 0f, w, h, q) }
        val lang = maxOf(w, h); val z = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        // zuerst verpixeln, damit Schrift und Striche darüber scharf bleiben
        for (s in striche) if (s.art == 1) { val zelle = maxOf(lang / 70f, s.breite * lang / 5f).toInt().coerceAtLeast(2); val k = koernig(bild, zelle, w, h)
            z.shader = android.graphics.BitmapShader(k, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(zelle.toFloat(), zelle.toFloat()) }) }; z.color = -1; z.strokeWidth = s.breite * lang; z.isFilterBitmap = false; c.drawPath(pfad(s, w, h), z) }
        z.shader = null
        for (s in striche) if (s.art == 0) { z.color = s.farbe; z.strokeWidth = s.breite * lang; c.drawPath(pfad(s, w, h), z) }
        for (t in schriften) { val q = schriftPinsel(t, lang); c.save(); c.translate(t.x * w, t.y * h); c.rotate(t.winkel); c.drawText(t.text, 0f, -(q.ascent() + q.descent()) / 2, q); c.restore() }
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
    private var roh: Bitmap? = null; private var bildFlecke = 0; private var sucht = false
    private var bild: Bitmap? = null; private val tafel = FarbTafel(c, r.farbe) { los -> schau.faerben(); if (los) merken() }
    private val schau = Schau(c); private val unten = FrameLayout(c); private val reiter = LinearLayout(c)
    private var teil = 0; private var anfang = ""; private val verlauf = Verlauf({ r.json() }, { r.json() }, { !sucht && !speichert }) { j -> stellen(j) }
    private val sichern = c.text("Speichern", 16f, Stil.GOLD, 600)
    private var speichert = false
    private var stiftFarbe = Stil.GOLD; private var stiftDicke = 1

    init {
        setBackgroundColor(Stil.grund); isClickable = true
        val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0); minimumHeight = dp(52) + Rand.oben
            addView(c.text("Abbrechen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } })
            addView(View(c), lin(0, 1, 1f)); addView(verlauf.knoepfe(c)); addView(c.symbol(R.drawable.ic_auto, "Zauberstab: automatisch verbessern", Stil.GOLD) { zaubern() }); addView(View(c), lin(0, 1, 1f))
            addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { speichern() } })
        })
        s.addView(schau, lin(VOLL, 0, 1f)); s.addView(unten, lin(VOLL, INHALT))
        s.addView(View(c).apply { setBackgroundColor(Stil.LINIE) }, lin(VOLL, 1)); s.addView(reiter.apply { setPadding(dp(4), dp(4), dp(4), dp(4) + Rand.unten) })
        origId?.let { Lager.rezept(m.id)?.let { t -> runCatching { r.lies(t) } } }
        anfang = r.json(); verlauf.anfang()
        zeigeTeil(0); knopfStand()
        Lager.io.execute {
            val b = runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, quelle.uri)) { d, i, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val f = 1700f / maxOf(i.size.width, i.size.height); if (f < 1) d.setTargetSize(maxOf(1, (i.size.width * f).toInt()), maxOf(1, (i.size.height * f).toInt())) } }.getOrNull()
            b?.let { tafel.vorbereiten(it) }; val fe = if (b != null && r.flecke.isNotEmpty()) b.copy(Bitmap.Config.ARGB_8888, true).also { q -> runCatching { r.fuellen(q) } } else b
            haupt.post { if (b == null) { Meldung.zeigen(c.act, "Dieses Bild lässt sich nicht bearbeiten."); weg() } else { roh = b; bild = fe; bildFlecke = r.flecke.size; schau.requestLayout(); schau.faerben(); if (teil == 3) tafel.filterNeu() } }
        }
    }
    override fun zurueck(): Boolean {
        if (speichert || sucht) return true
        if (r.json() != anfang) Blatt(context).titel("Änderungen verwerfen?").knoepfe("Verwerfen", "Weiter bearbeiten") { weg() }.zeigen() else weg()
        return true
    }
    private fun weg() = context.act.schichtAb(this, true)
    private fun merken() { verlauf.merken(); knopfStand() }
    private fun stellen(j: String) { r.lies(j); schau.wahl = null; schau.nachgeben(); if (r.flecke.size != bildFlecke) neuFuellen() else schau.faerben(); zeigeTeil(teil); knopfStand() }
    private fun knopfStand() { val g = r.json() != anfang; sichern.alpha = if (g) 1f else .4f; sichern.isEnabled = g }

    /** Ein Tipp: Licht und Farben ausgleichen, schiefen Horizont gerade rücken. Der Pfeil nimmt es zurück. */
    private fun zaubern() {
        val b = bild ?: return; val a = context.act
        Lager.io.execute {
            val s = 200f / maxOf(b.width, b.height); val k = if (s < 1) Bitmap.createScaledBitmap(b, maxOf(1, (b.width * s).toInt()), maxOf(1, (b.height * s).toInt()), true) else b
            val px = IntArray(k.width * k.height); k.getPixels(px, 0, k.width, 0, 0, k.width, k.height); val rat = Zauber.rat(px, k.width, k.height)
            haupt.post {
                if (!isAttachedToWindow) return@post
                rat.auf(r.farbe); var gerade = 0f
                if (rat.winkel != 0f && r.winkel == 0f) { gerade = Math.round(rat.winkel * 2) / 2f; val w = if (r.fh != r.fv) gerade else -gerade; r.umformen(b.width, b.height) { r.winkel = w } }
                schau.faerben(); schau.invalidate(); merken(); zeigeTeil(teil)
                Meldung.zeigen(a, "Licht und Farben verbessert" + (if (gerade != 0f) ", um ${String.format(java.util.Locale.GERMAN, "%.1f", Math.abs(gerade))}° gerade gerückt" else "") + ". Der Pfeil oben nimmt es zurück.", ms = 5000)
            }
        }
    }
    private fun neuFuellen() { val b = roh ?: return; val rz = Rezept().also { it.flecke += r.flecke }; bildFlecke = r.flecke.size
        Lager.io.execute { val q = if (rz.flecke.isEmpty()) b else Rechnet.mit("Das Bild wird aufgebaut") { b.copy(Bitmap.Config.ARGB_8888, true).also { rz.fuellen(it) } }; haupt.post { if (rz.flecke.size == r.flecke.size) { bild = q; schau.faerben(); schau.invalidate() } } } }
    /** Übermaltes verschwindet, sobald der Finger loslässt */
    private fun entfernen(s: Rezept.Strich, fertig: () -> Unit) {
        val b = bild ?: return fertig(); val a = context.act; sucht = true; Meldung.zeigen(a, "Wird aufgefüllt …", ms = 30000); val ma = r.maske(s, b.width, b.height)
        Thread { val e = runCatching { val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); Rechnet.mit("Die Stelle wird aufgefüllt") { Fuellen.rechnen(px, b.width, b.height, ma) { !isAttachedToWindow } } }; e.exceptionOrNull()?.let { android.util.Log.w("piks", "Entfernen", it) }; val f = e.getOrNull()
            val q = f?.let { x -> b.copy(Bitmap.Config.ARGB_8888, true).also { z -> Rezept().also { it.flecke += x }.fuellen(z) } }
            haupt.post { sucht = false; fertig(); if (!isAttachedToWindow) return@post
                if (f == null || q == null) { Meldung.zeigen(a, "Das ging nicht. Versuch es mit einem kleineren Strich."); return@post }
                r.flecke += f; bildFlecke = r.flecke.size; bild = q; schau.faerben(); schau.invalidate(); merken(); Meldung.zeigen(a, "Entfernt. Nicht schön? Nimm es mit dem Pfeil zurück oder mal nochmal drüber.", ms = 4000) } }.start()
    }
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
                val gerade = Drehregler(c).apply { werte = listOf(Wert("Gerade rücken", -30f, 30f, .5f, "°")); stand = floatArrayOf(r.winkel); geaendert = { los -> val b = bild; if (b != null) r.umformen(b.width, b.height) { r.winkel = stand[0] }; schau.invalidate(); if (los) merken() } }
                s.addView(c.reglerZeile(gerade,
                    c.symbolText(R.drawable.ic_spiegeln, "Spiegeln") { bild?.let { b -> r.umformen(b.width, b.height) { r.fh = !r.fh; r.winkel = 0f - r.winkel }; val a = r.schnitt; a.set(1 - a.right, a.top, 1 - a.left, a.bottom); schau.invalidate(); merken(); zeigeTeil(0) } },
                    c.symbolText(R.drawable.ic_drehen, "Drehen") { drehen(); merken() }))
            }
            1 -> tafel.licht(s)
            2 -> tafel.farbe(s)
            3 -> tafel.filter(s)
            4 -> malen(s)
        }
        if (t in 1..3 && !Einst.an(c, "tipp_vergleich", false)) { Einst.setze(c, "tipp_vergleich", true); Meldung.zeigen(c.act, "Leg den Finger aufs Bild und wische: links davon siehst du das Original.", ms = 6000) }
        schau.teilNeu()
    }
    private var malArt = 0; private var schriftArt = 0
    private fun malen(s: LinearLayout) {
        val c = context
        s.addView(c.chips(listOf("Stift", "Text", "Verpixeln", "Entfernen"), malArt) { malArt = it; schau.wahl = null; zeigeTeil(4) })
        if (malArt < 2) s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(6), dp(12), 0)
            for (f in intArrayOf(Stil.GOLD, -1, 0xFF000000.toInt(), 0xFFD9452B.toInt(), 0xFF6FA03C.toInt(), 0xFFF2D24A.toInt())) addView(FarbTupfer(c, f), LinearLayout.LayoutParams(dp(48), dp(48))) })
        fun dicken(l: List<String>) = s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(4), dp(12), dp(8)); l.forEachIndexed { i, n -> addView(c.text(n, 15f, if (i == stiftDicke) Stil.GOLD else Stil.MATT).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(20), 0, dp(20), 0); setOnClickListener { stiftDicke = i; zeigeTeil(4) } }) } })
        when (malArt) {
            0 -> dicken(listOf("Fein", "Mittel", "Dick"))
            1 -> { s.addView(LinearLayout(c).apply { setPadding(dp(8), dp(4), dp(8), 0)
                    addView(c.symbolText(R.drawable.ic_plus, "Neuer Text", Stil.GOLD) { textEingeben(null) }, lin(0, INHALT, 1f))
                    addView(c.symbolText(R.drawable.ic_text, "Schriftart") { schriftArt = 1 - schriftArt; schau.wahl?.let { it.art = schriftArt; merken() }; schau.invalidate() }, lin(0, INHALT, 1f))
                    addView(c.symbolText(R.drawable.ic_muell, "Entfernen") { schau.wahl?.let { r.schriften -= it; schau.wahl = null; schau.invalidate(); merken() } ?: Meldung.zeigen(c.act, "Tippe erst auf den Text, der weg soll.") }, lin(0, INHALT, 1f)) })
                s.addView(c.text("Text ziehen verschiebt, zwei Finger ändern Größe und Winkel, antippen schreibt um", 13f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(20), dp(4), dp(20), dp(10)) }) }
            3 -> { dicken(listOf("Fein", "Mittel", "Dick")); s.addView(c.text("Störendes ganz übermalen, etwas über den Rand hinaus, samt Schatten. Klappt am besten vor ruhigem Hintergrund.", 13f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(20), dp(2), dp(20), dp(12)) }) }
            2 -> { dicken(listOf("Klein", "Mittel", "Groß")); s.addView(c.knopf("Alle Gesichter verpixeln") { gesichterVerpixeln() }, lin(INHALT).apply { gravity = Gravity.CENTER; bottomMargin = dp(12) }) }
        }
    }
    private fun textEingeben(t: Rezept.Schrift?) = Blatt.eingabe(context, if (t == null) "Neuer Text" else "Text ändern", t?.text ?: "", "Dein Text", "Fertig") { x ->
        if (t == null) { val n = Rezept.Schrift(x, r.schnitt.centerX(), r.schnitt.centerY(), .07f * maxOf(r.schnitt.width(), r.schnitt.height()), 0f, stiftFarbe, schriftArt); r.schriften += n; schau.wahl = n } else t.text = x
        schau.invalidate(); merken() }
    /** Sucht jetzt im Bild nach Gesichtern, unabhängig von „Personen“. Findet nicht garantiert jedes – der Nutzer prüft und malt nach. */
    private fun gesichterVerpixeln() {
        val b = bild ?: return; val a = context.act; Meldung.zeigen(a, "Suche Gesichter …", ms = 15000)
        Lager.io.execute { val l = runCatching { Rechnet.mit("Gesichter werden gesucht") { Analyse.gesichterIn(b) } }; haupt.post {
            val f = l.getOrNull(); if (f == null) { Meldung.zeigen(a, "Die Gesichtssuche ging nicht. Male einfach über die Gesichter."); return@post }
            if (f.isEmpty()) { Meldung.zeigen(a, "Kein Gesicht gefunden. Male von Hand darüber."); return@post }
            val mx = r.matrix(b.width, b.height); val (w, h) = r.rahmen(b.width, b.height); val k = mx.mapRadius(1f) / maxOf(w, h)
            for (g in f) { val q = floatArrayOf(g.exactCenterX(), g.top + g.height() * .38f, g.exactCenterX(), g.top + g.height() * .66f); mx.mapPoints(q); r.striche += Rezept.Strich(-1, g.width() * 1.12f * k, arrayListOf(q[0] / w, q[1] / h, q[2] / w, q[3] / h), 1) }
            schau.invalidate(); merken(); Meldung.zeigen(a, (if (f.size == 1) "1 Gesicht verpixelt" else "${f.size} Gesichter verpixelt") + ". Schau kurz, ob eines fehlt.", ms = 6000) } }
    }
    private inner class FarbTupfer(c: Context, val f: Int) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { contentDescription = "Stiftfarbe " + when (f) { Stil.GOLD -> "Gold"; -1 -> "Weiß"; 0xFF000000.toInt() -> "Schwarz"; 0xFFD9452B.toInt() -> "Rot"; 0xFF6FA03C.toInt() -> "Grün"; else -> "Gelb" }; setOnClickListener { stiftFarbe = f; if (malArt == 1) schau.wahl?.let { it.farbe = f; schau.invalidate(); merken() }; (parent as View).let { v -> (v as LinearLayout).let { l -> for (i in 0 until l.childCount) l.getChildAt(i).invalidate() } } } }
        override fun onDraw(cv: Canvas) { val x = width / 2f; p.style = Paint.Style.FILL; p.color = f; cv.drawCircle(x, x, dpf(12f), p); p.style = Paint.Style.STROKE; p.strokeWidth = dpf(if (stiftFarbe == f) 2f else 1f); p.color = if (stiftFarbe == f) Stil.GOLD_HELL else Stil.LINIE; cv.drawCircle(x, x, dpf(if (stiftFarbe == f) 17f else 12f), p) }
    }
    private fun drehen() {
        val b = bild ?: return; val a = RectF(r.schnitt)
        // Gespiegelt wird erst nach dem Drehen – beim Weiterdrehen tauschen die beiden Achsen
        r.umformen(b.width, b.height) { r.rot = (r.rot + 1) % 4; val t = r.fh; r.fh = r.fv; r.fv = t }
        r.schnitt.set(1 - a.bottom, a.left, 1 - a.top, a.right)
        schau.gedreht(); if (r.verhaeltnis > 1) { schau.verhaeltnisSetzen() }
    }
    // ---------- Speichern ----------
    private fun speichern() {
        if (speichert || sucht || bild == null) return
        speichert = true; sichern.text = "Speichert …"; val a = context.act
        if (r.leer) { speichert = false; weg(); if (origId != null) Aktionen.zumOriginal(a, m); return }
        val fest = Rezept().also { it.lies(r.json()) }   // wer jetzt noch weitermalt, ändert das Bild nicht mitten im Rechnen
        Lager.io.execute {
            val e = runCatching { Rechnet.mit("Bild wird gespeichert") { Fotos.schreiben(a, m, fest) } }
            haupt.post {
                speichert = false; sichern.text = "Speichern"
                e.onSuccess { id -> weg(); fertig(id); if (id > 0) Fertig.zeigen(a, "Gespeichert, das Original bleibt erhalten", listOf(id), ansehen = false, ms = 5000) }.onFailure { Meldung.zeigen(a, "Speichern ging nicht: ${it.message ?: "unbekannter Fehler"}") }
            }
        }
    }
    // ---------- Bildfläche ----------
    private inner class Schau(c: Context) : View(c) {
        private val sicht = RectF(0f, 0f, 1f, 1f); private var anim: ValueAnimator? = null   // sichtbarer Ausschnitt (0..1 im Rahmen)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var vergleich = false; private var teiler = 0f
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
            c.translate(z.left, z.top); c.scale(s, s); r.malen(c, bunt ?: b)
            // Vorher/Nachher: links vom Finger das Original im selben Ausschnitt
            if (vergleich) { c.save(); c.clipRect(-1e6f, -1e6f, (teiler - z.left) / s, 1e6f); r.malen(c, b, true); c.restore() }
            c.restore()
            if (vergleich) { val o = maxOf(0f, z.top + sicht.top * z.height()); val u = minOf(height.toFloat(), z.top + sicht.bottom * z.height()); p.style = Paint.Style.FILL; p.color = Stil.GOLD; c.drawRect(teiler - dpf(1f), o, teiler + dpf(1f), u, p)
                p.typeface = Stil.schrift(context, 600); p.textSize = dpf(13f); p.setShadowLayer(dpf(3f), 0f, 0f, 0xE6000000.toInt())
                p.textAlign = Paint.Align.RIGHT; if (teiler > dpf(70f)) c.drawText("Vorher", teiler - dpf(10f), o + dpf(24f), p); p.textAlign = Paint.Align.LEFT; if (teiler < width - dpf(80f)) c.drawText("Nachher", teiler + dpf(10f), o + dpf(24f), p); p.clearShadowLayer() }
            val ecken = if (teil != 0) emptyList() else { val g = dp(30); listOf(sl to st, sl to su, sr to st, sr to su).map { (x, y) -> android.graphics.Rect(x.toInt() - g, y.toInt() - g, x.toInt() + g, y.toInt() + g) } }
            if (ecken != sperre) { sperre = ecken; systemGestureExclusionRects = ecken }
            if (teil == 4 && malArt == 1) wahl?.let { t -> if (t in r.schriften) { val (b2, h2) = halb(t, z); c.save(); c.translate(z.left + t.x * z.width(), z.top + t.y * z.height()); c.rotate(t.winkel); p.style = Paint.Style.STROKE; p.color = Stil.GOLD; p.strokeWidth = dpf(1f); c.drawRect(-b2, -h2, b2, h2, p); c.restore() } }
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
            when (teil) { 0 -> schneiden(e, z); 4 -> if (malArt == 1) schreiben(e, z) else zeichnen(e, z)
                else -> when (e.actionMasked) { MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> { vergleich = true; teiler = e.x; parent?.requestDisallowInterceptTouchEvent(true); invalidate() }; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { vergleich = false; invalidate() } } }
            return true
        }
        var wahl: Rezept.Schrift? = null; private var schonGewaehlt = false; private var bewegt = false; private var d0 = 0f; private var w0 = 0f; private var g0 = 0f; private var a0 = 0f
        private fun halb(t: Rezept.Schrift, z: RectF): Pair<Float, Float> { val q = r.schriftPinsel(t, maxOf(z.width(), z.height())); return q.measureText(t.text) / 2 + dpf(12f) to (q.descent() - q.ascent()) / 2 + dpf(6f) }
        private fun schreiben(e: MotionEvent, z: RectF) {
            fun abst() = Math.hypot((e.getX(1) - e.getX(0)).toDouble(), (e.getY(1) - e.getY(0)).toDouble()).toFloat()
            fun wink() = Math.toDegrees(Math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; bewegt = false; val t = r.schriften.lastOrNull { s -> val a = Math.toRadians(-s.winkel.toDouble()); val dx = e.x - (z.left + s.x * z.width()); val dy = e.y - (z.top + s.y * z.height()); val (b, h) = halb(s, z); val u = dx * Math.cos(a) - dy * Math.sin(a); val v = dx * Math.sin(a) + dy * Math.cos(a); Math.abs(u) < b && Math.abs(v) < maxOf(h, dpf(24f)) }
                    schonGewaehlt = t != null && t === wahl; wahl = t; if (t != null) { schriftArt = t.art } }
                MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) { if (wahl == null) wahl = r.schriften.lastOrNull(); wahl?.let { d0 = abst(); w0 = wink(); g0 = it.gr; a0 = it.winkel; bewegt = true } }
                MotionEvent.ACTION_MOVE -> wahl?.let { t -> if (e.pointerCount >= 2 && d0 > 0) { t.gr = (g0 * abst() / d0).coerceIn(.012f, .6f); var w = a0 + wink() - w0; w = ((w + 540) % 360) - 180; if (Math.abs(w) < 3) w = 0f; t.winkel = w }
                    else { val dx = e.x - lx; val dy = e.y - ly; if (bewegt || Math.hypot(dx.toDouble(), dy.toDouble()) > dpf(6f)) { bewegt = true; if (d0 == 0f) { t.x = (t.x + dx / z.width()).coerceIn(0f, 1f); t.y = (t.y + dy / z.height()).coerceIn(0f, 1f) }; lx = e.x; ly = e.y } } }
                MotionEvent.ACTION_UP -> { d0 = 0f; val t = wahl; if (bewegt) merken() else if (t != null && schonGewaehlt) textEingeben(t) else if (t == null && r.schriften.isEmpty()) textEingeben(null) }
                MotionEvent.ACTION_CANCEL -> d0 = 0f
            }
            invalidate()
        }
        private fun zeichnen(e: MotionEvent, z: RectF) {
            fun x(v: Float) = (v - z.left) / z.width()
            fun y(v: Float) = (v - z.top) / z.height()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (malArt == 3) { if (!sucht) strich = Rezept.Strich(0x8CC9A24A.toInt(), floatArrayOf(.018f, .04f, .08f)[stiftDicke] * maxOf(sicht.width(), sicht.height()), arrayListOf(x(e.x), y(e.y))) .also { r.striche += it } } else strich = Rezept.Strich(stiftFarbe, (if (malArt == 2) floatArrayOf(.035f, .07f, .14f) else floatArrayOf(.004f, .009f, .02f))[stiftDicke] * maxOf(sicht.width(), sicht.height()), arrayListOf(x(e.x), y(e.y)), if (malArt == 2) 1 else 0).also { r.striche += it }
                MotionEvent.ACTION_MOVE -> strich?.let { s -> for (i in 0 until e.historySize) { s.p += x(e.getHistoricalX(i)); s.p += y(e.getHistoricalY(i)) }; s.p += x(e.x); s.p += y(e.y) }
                MotionEvent.ACTION_UP -> { val s = strich; strich = null; if (malArt != 3) merken() else if (s != null) entfernen(s) { r.striche -= s; invalidate() } }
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
                    val dx = (e.x - lx) / z.width(); val dy = (e.y - ly) / z.height(); lx = e.x; ly = e.y; val min = minOf(.06f, s.width(), s.height()); val v = soll()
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
                            val b = (s.width() + zw).coerceIn(minOf(min, maxB, maxH * q), minOf(maxB, maxH * q)); val ho = b / q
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

object Fotos {
    /** Rechnet das Rezept in voller Auflösung auf das Original und legt die Kopie daneben. Hintergrund-Thread. */
    fun schreiben(a: Context, m: Medium, r: Rezept): Long { val quelle = Lager.original[m.id]?.let { Lager.nachId[it] } ?: m; val z = Tresor.ablage(listOf(quelle)); return try { rechnen(a, m, quelle, r, z) } finally { z?.close() } }
    private fun rechnen(a: Context, m: Medium, quelle: Medium, r: Rezept, ziel: Tresor.Ablage?): Long {
        fun lies(grenze: Long) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(a.contentResolver, quelle.uri)) { d, i, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.isMutableRequired = r.flecke.isNotEmpty(); val n = i.size.width.toLong() * i.size.height; if (n > grenze) { val f = Math.sqrt(grenze.toDouble() / n); d.setTargetSize((i.size.width * f).toInt(), (i.size.height * f).toInt()) } }
        fun rechnen(grenze: Long): Bitmap {
            val b = Faerber.anwenden(lies(grenze).also { r.fuellen(it) }, r.farbe, true); val (w, h) = r.rahmen(b.width, b.height); val s = r.schnitt; val l = s.left * w; val t = s.top * h
            val aus = Bitmap.createBitmap(maxOf(1, Math.round(s.width() * w)), maxOf(1, Math.round(s.height() * h)), Bitmap.Config.ARGB_8888); val c = Canvas(aus); c.translate(-l, -t); r.malen(c, b); b.recycle(); return aus
        }
        val aus = try { rechnen(52_000_000) } catch (_: OutOfMemoryError) { rechnen(16_000_000) }
        val png = quelle.mime == "image/png"; val f = File.createTempFile("bearbeitet", ".tmp", a.cacheDir)
        f.outputStream().use { if (!aus.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it)) throw IllegalStateException("Bild nicht schreibbar") }; aus.recycle()
        if (!png) runCatching { Exif.uebertragen(a, quelle, f) }
        if (quelle.geheim) try { ziel!!.foto(f, quelle.name.substringBeforeLast('.') + "_bearbeitet" + if (png) ".png" else ".jpg", quelle.datum, if (png) "image/png" else "image/jpeg"); return 0 } finally { f.delete() }
        val cr = a.contentResolver; val ordner = quelle.pfad.takeIf { it.substringBefore('/') in setOf("DCIM", "Pictures") } ?: "Pictures/Piks"
        val u = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, quelle.name.substringBeforeLast('.') + "_bearbeitet" + if (png) ".png" else ".jpg"); put(MediaStore.MediaColumns.MIME_TYPE, if (png) "image/png" else "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, ordner); put(MediaStore.MediaColumns.DATE_TAKEN, quelle.datum); put(MediaStore.MediaColumns.IS_PENDING, 1) }) ?: throw IllegalStateException("kein Speicherplatz")
        try { cr.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { cr.delete(u, null, null); throw e } finally { f.delete() }
        val id = ContentUris.parseId(u); Lager.datumMerken(id, quelle.datum); Lager.bearbeitet(id, quelle.id, r.json())
        if (m.id != quelle.id) {   // vorherige Bearbeitung ablösen; sie gehört dieser App und darf ohne Rückfrage weg
            Lager.tat { Lager.db.execSQL("INSERT OR IGNORE INTO albumbild SELECT album, ? FROM albumbild WHERE medium=?", arrayOf<Any>(id, m.id)); Lager.db.execSQL("DELETE FROM bearb WHERE kopie=?", arrayOf<Any>(m.id)) }
            if (m.id in Lager.fav) Lager.favorit(listOf(id), true); Spuren.eins(m.id, id)
            runCatching { cr.delete(m.uri, null, null) }
        }
        return id
    }
}
