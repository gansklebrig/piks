package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** Rechnet Licht und Farbe auf Bilder, auf alle Prozessorkerne verteilt. */
object Faerber {
    private val kerne = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
    private val pool = Executors.newFixedThreadPool(kerne) { Thread(it, "farbe").apply { isDaemon = true } }

    /** Neues, gefärbtes Bild (oder dasselbe, wenn nichts zu tun ist). [weg]: Quelle danach freigeben */
    fun anwenden(q: Bitmap, f: Farbe, weg: Boolean, ziel: Bitmap? = null): Bitmap {
        val sch = f.licht[Farbe.SCHAERFE] / 50f; val farbig = !f.nurFormOhneFarbe()
        if (!farbig && sch == 0f) return q
        val t = if (farbig) f.tabelle() else null; val b = q.width; val h = q.height; val z = ziel ?: Bitmap.createBitmap(b, h, Bitmap.Config.ARGB_8888)
        val o = if (sch == 0f) 0 else maxOf(1, Math.round(maxOf(b, h) / 1800f)); val st = 192
        (0 until h step st).map { y0 -> pool.submit {
            val y1 = minOf(h, y0 + st); val a = maxOf(0, y0 - o); val e = minOf(h, y1 + o); val px = IntArray(b * (e - a)); q.getPixels(px, 0, b, 0, a, b, e - a)
            if (t != null) Tabelle.anwenden(px, 0, px.size, t)
            if (o == 0) z.setPixels(px, 0, b, 0, y0, b, y1 - y0) else { val n = IntArray(px.size); Tabelle.schaerfen(px, n, b, e - a, o, sch); z.setPixels(n, (y0 - a) * b, b, 0, y0, b, y1 - y0) }
        } }.forEach { it.get() }
        if (weg) q.recycle()
        return z
    }

    /** Färbt immer nur den neuesten Stand – so bleibt das Drehen am Regler flüssig. */
    class Vorschau(private val fertig: (Bitmap?) -> Unit) {
        private val offen = AtomicReference<Pair<Bitmap, Farbe>?>(); private val eins = Executors.newSingleThreadExecutor { Thread(it, "farbschau").apply { isDaemon = true } }
        private val puffer = arrayOfNulls<Bitmap>(3); private var n = 0
        fun bitte(b: Bitmap, f: Farbe) { if (offen.getAndSet(b to f) == null) eins.execute { val (q, g) = offen.getAndSet(null) ?: return@execute
            n = (n + 1) % 3; var p = puffer[n]; if (p == null || p.width != q.width || p.height != q.height) { p = Bitmap.createBitmap(q.width, q.height, Bitmap.Config.ARGB_8888); puffer[n] = p }
            val e = runCatching { anwenden(q, g, false, p) }.getOrDefault(q); haupt.post { fertig(e) } } }
    }
}

fun Context.chips(l: List<String>, an: Int, tun: (Int) -> Unit): HorizontalScrollView {
    val h = HorizontalScrollView(this); h.isHorizontalScrollBarEnabled = false; val z = LinearLayout(this); h.addView(z); z.setPadding(dp(10), dp(6), dp(10), 0)
    l.forEachIndexed { i, t -> z.addView(TextView(this).apply { text = t; textSize = 15f; typeface = Stil.schrift(context); gravity = Gravity.CENTER; minHeight = dp(44); minWidth = dp(48); setPadding(dp(11), 0, dp(11), 0); setOnClickListener { chipMarkieren(h, i); tun(i) } }) }
    chipMarkieren(h, an, true); return h
}
/** [gleich] = beim Aufbauen sofort an die richtige Stelle, ohne sichtbares Rollen */
fun chipMarkieren(h: HorizontalScrollView, an: Int, gleich: Boolean = false) {
    val z = h.getChildAt(0) as LinearLayout; for (i in 0 until z.childCount) (z.getChildAt(i) as TextView).setTextColor(if (i == an) Stil.GOLD else Stil.MATT)
    fun hin(weich: Boolean) { val k = z.getChildAt(an) ?: return; val x = k.left - (h.width - k.width) / 2; if (weich) h.smoothScrollTo(x, 0) else h.scrollTo(x, 0) }
    if (gleich) h.addOnLayoutChangeListener(object : View.OnLayoutChangeListener { override fun onLayoutChange(v: View, a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, i: Int) { if (h.width > 0) { h.removeOnLayoutChangeListener(this); hin(false) } } }) else h.post { hin(true) }
}
fun Context.reglerZeile(dr: Drehregler, links: View, rechts: View) = LinearLayout(this).apply {
    gravity = Gravity.CENTER; setPadding(dp(8), dp(4), dp(8), dp(10)); addView(links, lin(0, INHALT, 1f)); addView(dr, LinearLayout.LayoutParams(dp(172), dp(172))); addView(rechts, lin(0, INHALT, 1f))
}

/** Licht, Farbe und Filter – dieselben Werkzeuge für Fotos und Videos. [neu] meldet jede Änderung, true = Finger losgelassen. */
class FarbTafel(private val c: Context, private val f: Farbe, private val neu: (Boolean) -> Unit) {
    private var auto: FloatArray? = null; private var klein: Bitmap? = null; private val proben = arrayOfNulls<Bitmap>(Farbe.FILTER.size); private var filterReihe: LinearLayout? = null; private var welche = 0
    private fun w(l: List<String>) = l.map { Wert(it, -50f, 50f) }

    /** Hintergrund: Auto-Werte und kleine Filter-Proben aus einem Bild gewinnen */
    fun vorbereiten(b0: Bitmap) {
        val b = if (b0.config == Bitmap.Config.HARDWARE) b0.copy(Bitmap.Config.ARGB_8888, false) else b0
        val k = Bitmap.createScaledBitmap(b, 64, 64, true); val px = IntArray(4096); k.getPixels(px, 0, 64, 0, 0, 64, 64)
        val l = px.map { ((it shr 16 and 255) * 54 + (it shr 8 and 255) * 183 + (it and 255) * 19) / 256 }.sorted(); val lo = l[120]; val hi = l[3975]; val mitte = l[2048]
        val a = FloatArray(6); a[0] = ((112 - mitte) / 112f * 24f).coerceIn(-10f, 18f); a[4] = ((245 - hi) / 245f * 90f).coerceIn(0f, 30f); a[5] = -(lo / 255f * 120f).coerceIn(0f, 26f); a[1] = 6f; for (i in a.indices) a[i] = Math.round(a[i]).toFloat(); auto = a
        val s = 190f / maxOf(1, minOf(b.width, b.height)); val z = Bitmap.createScaledBitmap(b, maxOf(1, (b.width * s).toInt()), maxOf(1, (b.height * s).toInt()), true).let { if (it === b0) it.copy(Bitmap.Config.ARGB_8888, false) else it }; klein = z
        for (i in proben.indices) proben[i] = Faerber.anwenden(z, Farbe().apply { filter = i }, false)
    }
    fun filterNeu() { filterReihe?.let { for (i in 0 until it.childCount) it.getChildAt(i).invalidate() } }

    fun licht(s: LinearLayout) {
        val dr = Drehregler(c).apply { werte = w(Farbe.LICHT); stand = f.licht; geaendert = neu }; val reihe = c.chips(Farbe.LICHT, 0) { dr.i = it }; dr.gewechselt = { chipMarkieren(reihe, dr.i) }; s.addView(reihe)
        s.addView(c.reglerZeile(dr, c.symbolText(R.drawable.ic_auto, "Auto") { auto?.let { a -> val schon = a.indices.all { f.licht[it] == a[it] }; for (i in a.indices) f.licht[i] = if (schon) 0f else a[i]; dr.invalidate(); neu(true) } },
            c.symbolText(R.drawable.ic_zuruecksetzen, "Alles auf 0") { f.licht.fill(0f); dr.invalidate(); neu(true) }))
    }
    fun farbe(s: LinearLayout) {
        val dr = Drehregler(c); val unten = android.widget.FrameLayout(c)
        fun zeig() { val l = if (welche == 0) Farbe.TON else Farbe.JE; dr.stand = if (welche == 0) f.ton else f.einzel; dr.versatz = if (welche == 0) 0 else (welche - 1) * 3; dr.werte = w(l); val st = if (welche == 0) 0 else 1; dr.i = st
            val r = c.chips(l, st) { dr.i = it }; dr.gewechselt = { chipMarkieren(r, dr.i) }; unten.removeAllViews(); unten.addView(r) }
        s.addView(c.chips(listOf("Alle Farben") + Farbe.FARBEN, welche) { welche = it; zeig() }); s.addView(unten); dr.geaendert = neu; zeig()
        s.addView(c.reglerZeile(dr, c.symbolText(R.drawable.ic_zuruecksetzen, "Diese auf 0") { if (welche == 0) f.ton.fill(0f) else for (i in 0..2) f.einzel[(welche - 1) * 3 + i] = 0f; dr.invalidate(); neu(true) },
            c.symbolText(R.drawable.ic_zu, "Alles auf 0") { f.ton.fill(0f); f.einzel.fill(0f); dr.invalidate(); neu(true) }))
    }
    fun filter(s: LinearLayout) {
        val z = LinearLayout(c).apply { setPadding(dp(16), dp(12), dp(16), dp(8)) }; filterReihe = z
        s.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(z) }); fuellen(z)
        s.addView(c.knopf("Diesen Look merken") {
            if (f.leer) Meldung.zeigen(c.act, "Ändere erst Licht, Farbe oder Filter, dann lässt sich der Look merken.")
            else { val k = f.kopie(); Blatt.eingabe(c, "Look merken", "", "Name, z. B. Feuerabend", "Merken") { n -> Lager.io.execute { Looks.merken(n, k); haupt.post { filterReihe?.let { fuellen(it, true) }; Meldung.zeigen(c.act, "Look „$n“ gemerkt. Für viele Fotos: auswählen, dann Mehr und Look anwenden.", ms = 6000) } } } }
        }, lin(INHALT).apply { gravity = Gravity.CENTER; bottomMargin = c.dp(10) })
    }
    private fun fuellen(z: LinearLayout, nachVorn: Boolean = false) {
        z.removeAllViews(); fun dazu(v: View) = z.addView(v, LinearLayout.LayoutParams(c.dp(84), c.dp(128)).apply { marginEnd = c.dp(8) })
        Farbe.FILTER.forEachIndexed { i, x -> dazu(Probe(i, x.first, null)) }
        Lager.io.execute { val l = Looks.alle(); haupt.post { l.reversed().forEach { z.addView(Probe(-1, it.name, it), 1, LinearLayout.LayoutParams(c.dp(84), c.dp(128)).apply { marginEnd = c.dp(8) }) }; if (nachVorn) (z.parent as? HorizontalScrollView)?.scrollTo(0, 0) } }
    }
    private inner class Probe(val nr: Int, val name: String, val look: Look?) : View(c) {
        private var eigen: Bitmap? = null
        private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val z = RectF()
        init {
            contentDescription = (if (look == null) "Filter " else "Look ") + name; setOnClickListener { if (look == null) f.filter = nr else f.nimm(look.farbe); neu(true); filterNeu() }
            if (look != null) { val lf = look.farbe; klein?.let { k -> Lager.io.execute { eigen = runCatching { Faerber.anwenden(k, lf, false) }.getOrNull(); postInvalidate() } }
                setOnLongClickListener { Blatt(c).titel("Look „$name“").zeile(R.drawable.ic_stift, "Umbenennen") { Blatt.eingabe(c, "Look umbenennen", name, "Name", "Umbenennen") { n -> Lager.io.execute { Looks.umbenennen(look.id, n); haupt.post { filterReihe?.let { fuellen(it) } } } } }.zeile(R.drawable.ic_muell, "Löschen", farbe = Stil.WARN) { Lager.io.execute { Looks.weg(look.id); haupt.post { filterReihe?.let { fuellen(it) } } } }.zeigen(); true } }
        }
        override fun onDraw(cv: Canvas) {
            val an = if (look != null) f.schluessel() == look.farbe.schluessel() else f.filter == nr; val e = (if (look != null) eigen else proben[nr]) ?: klein; z.set(0f, 0f, width.toFloat(), dpf(98f)); p.style = Paint.Style.FILL
            if (e != null) { val q = z.width() / z.height(); val w = minOf(e.width.toFloat(), e.height * q); val h = w / q; cv.drawBitmap(e, Rect(((e.width - w) / 2).toInt(), ((e.height - h) / 2).toInt(), ((e.width + w) / 2).toInt(), ((e.height + h) / 2).toInt()), z, p) } else { p.color = Stil.RAHMEN; cv.drawRect(z, p) }
            if (an) { p.color = Stil.GOLD; cv.drawRect(0f, dpf(96f), width.toFloat(), dpf(98f), p) }
            p.typeface = Stil.schrift(context); p.textSize = dpf(12.5f); p.textAlign = Paint.Align.CENTER; p.color = if (an) Stil.GOLD else Stil.MATT; cv.drawText(android.text.TextUtils.ellipsize(name, android.text.TextPaint(p), width.toFloat(), android.text.TextUtils.TruncateAt.END).toString(), width / 2f, dpf(117f), p)
        }
    }
}
