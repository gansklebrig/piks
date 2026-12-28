package de.gansklebrig.piks

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.OverScroller

/**
 * Das Bilderraster. Zeichnet nur, was sichtbar ist – auch bei Zehntausenden Bildern flüssig.
 * Design A: dichtes Quadrat-Raster. Design B: gerahmte Bilder in ihrem eigenen Format.
 * Tippen öffnet, langes Drücken wählt aus (weiterziehen wählt mehrere), zwei Finger ändern die Größe.
 */
class Raster(c: Context, private val merke: String) : View(c) {
    var liste: List<Medium> = emptyList(); private set
    private var teile: List<Abschnitt> = emptyList()
    private var tage = true
    var faden = false                       // Zeitleiste am rechten Rand
    var unten = 0
    var leerText = "Hier ist noch nichts."
    var oeffnen: ((Int, RectF) -> Unit)? = null
    var auswahlNeu: (() -> Unit)? = null
    var monat: ((Long) -> Unit)? = null
    var nurWaehlen: ((Medium) -> Unit)? = null
    val gewaehlt = LinkedHashSet<Medium>()
    var auswahlAn = false; private set
    /** Die Seite ist nur zum Auswählen da: auch ohne Gewähltes bleibt die Auswahl an */
    var immer = false

    private var xs = FloatArray(0); private var ys = FloatArray(0); private var bs = FloatArray(0); private var hs = FloatArray(0)
    private var kopfY = FloatArray(0)
    private var gesamt = 0f; private var hoechste = 0f
    private var pos = 0f
    private val roller = OverScroller(c)
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var spalten: Int
    private val einst = Einst.p(c)

    private val bild = Paint(Paint.FILTER_BITMAP_FLAG); private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val rand = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var wolke: android.graphics.drawable.Drawable? = null
    private val kopf = Paint(Paint.ANTI_ALIAS_FLAG); private val klein = Paint(Paint.ANTI_ALIAS_FLAG)
    private val von = Rect(); private val nach = RectF()
    private val herz = Path()

    private fun key() = "spalten_${merke}_${if (Stil.b) "B" else "A"}"
    init {
        spalten = einst.getInt(key(), if (Stil.b) 2 else 3)
        kopf.typeface = if (Stil.b) Stil.titelSchrift(c) else Stil.schrift(c, 500)
        kopf.textSize = dpf(if (Stil.b) 18f else 14.5f); kopf.color = if (Stil.b) Stil.TEXT else Stil.MATT
        klein.typeface = Stil.schrift(c, 600); klein.textSize = dpf(12f); klein.color = Stil.TEXT
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setze(l: List<Medium>, tage: Boolean = true) {
        if (l === liste && tage == this.tage) { invalidate(); return }
        if (l.size != liste.size) { if (zieht) zieht = false; gedrueckt = -1; removeCallbacks(lang); removeCallbacks(kante) }   // Plätze der alten Liste gelten nicht mehr
        val anker = if (liste.isNotEmpty() && ys.size == liste.size && pos > 1f) erstes().let { liste[it].id to ys[it] - pos } else null
        liste = l; this.tage = tage
        if (gewaehlt.isNotEmpty()) { val da = l.toHashSet(); if (gewaehlt.retainAll(da)) auswahlNeu?.invoke() }
        rechnen()
        if (anker != null) { val i = l.indexOfFirst { it.id == anker.first }; if (i >= 0) pos = grenze(ys[i] - anker.second) }
        pos = grenze(pos)
        invalidate()
    }

    // ---------- Anordnung ----------
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (w != ow) { val a = if (ys.isNotEmpty()) erstes() else 0; rechnen(); if (a < ys.size && pos > 1f) pos = grenze(ys[a] - dpf(40f)) } }

    private fun rechnen() {
        val n = liste.size
        if (xs.size != n) { xs = FloatArray(n); ys = FloatArray(n); bs = FloatArray(n); hs = FloatArray(n) }
        teile = if (n == 0) emptyList() else if (tage) abschnitte(liste, spalten >= 5, spalten) else listOf(Abschnitt("", 0, n))
        kopfY = FloatArray(teile.size)
        if (width == 0) return
        hoechste = 1f
        val b = Stil.b
        val luecke = dpf(if (b) (if (spalten <= 2) 14f else if (spalten == 3) 10f else 6f) else 2f)
        val links = dpf(if (b) 18f else 0f)
        val rechts = if (faden) dpf(30f) else links
        val zelle = (width - links - rechts - luecke * (spalten - 1)) / spalten
        val kopfH = if (!tage) dpf(4f) else dpf(if (b) 58f else 44f)
        var y = 0f
        val sp = FloatArray(spalten)
        for ((t, a) in teile.withIndex()) {
            kopfY[t] = y; y += kopfH
            if (!b) {
                for (i in a.ab until a.bis) {
                    val k = i - a.ab
                    xs[i] = links + (k % spalten) * (zelle + luecke); ys[i] = y + (k / spalten) * (zelle + luecke); bs[i] = zelle; hs[i] = zelle
                }
                y += ((a.bis - a.ab + spalten - 1) / spalten) * (zelle + luecke)
                hoechste = zelle
            } else {
                java.util.Arrays.fill(sp, y); val wenige = a.bis - a.ab; val mitte = if (wenige < spalten) (spalten - wenige) * (zelle + luecke) / 2 else 0f
                for (i in a.ab until a.bis) {
                    var s = 0; for (q in 1 until spalten) if (sp[q] < sp[s] - 1f) s = q
                    val m = liste[i]; val v = if (m.breite > 0 && m.hoehe > 0) (m.breite.toFloat() / m.hoehe).coerceIn(0.72f, 1.4f) else 1f
                    val h = zelle / v
                    xs[i] = links + mitte + s * (zelle + luecke); ys[i] = sp[s]; bs[i] = zelle; hs[i] = h; sp[s] += h + luecke
                    if (h > hoechste) hoechste = h
                }
                y = sp.max()
            }
        }
        gesamt = y + dpf(12f) + unten
        jahreRechnen()
    }
    private fun max() = maxOf(0f, gesamt - height)
    private fun grenze(v: Float) = v.coerceIn(0f, max())

    /** erstes Bild, das (teilweise) sichtbar ist; ys ist bis auf die Spaltenversätze aufsteigend */
    private fun erstes(grenzeY: Float = pos - hoechste): Int {
        var lo = 0; var hi = teile.size - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (kopfY[m] <= grenzeY) lo = m else hi = m - 1 }
        if (teile.isEmpty()) return 0
        val a = teile[lo]; var i = a.ab; var j = a.bis - 1
        while (i < j) { val m = (i + j) / 2; if (ys[m] < grenzeY - hoechste) i = m + 1 else j = m }
        i = maxOf(a.ab, i - spalten * 2)
        while (i < liste.size - 1 && ys[i] + hs[i] < pos) i++
        return i
    }

    /** Wo ist dieses Bild auf dem Schirm? Rollt es bei Bedarf ins Blickfeld (für die Öffnen/Schließen-Bewegung). */
    fun platz(i: Int, hinrollen: Boolean): RectF? {
        if (i !in liste.indices || ys.size != liste.size || width == 0) return null
        if (hinrollen && (ys[i] < pos || ys[i] + hs[i] > pos + height - unten)) { roller.forceFinished(true); pos = grenze(ys[i] - height / 3f); invalidate() }
        val o = IntArray(2); getLocationInWindow(o)
        val r = dpf(if (Stil.b) innen() else 0f)
        return RectF(xs[i] + o[0] + r, ys[i] - pos + o[1] + r, xs[i] + bs[i] + o[0] - r, ys[i] + hs[i] - pos + o[1] - r)
    }
    private fun innen() = when { spalten <= 2 -> 9f; spalten == 3 -> 6f; else -> 3f }
    fun nachOben() { if (pos > height * 3) pos = height * 3f; roller.startScroll(0, pos.toInt(), 0, -pos.toInt(), 450); invalidate() }

    // ---------- Zeichnen ----------
    private var altX = HashMap<Long, RectF>(); private var wandel = 1f; private var wandler: ValueAnimator? = null
    private var letzterMonat = -1

    override fun onDraw(c: Canvas) {
        c.drawColor(Stil.grund)
        if (liste.isEmpty()) {
            if (Lager.geladen) { klein.textAlign = Paint.Align.CENTER; val ts = klein.textSize; klein.textSize = dpf(16f); klein.color = Stil.MATT
                leerText.split('\n').forEachIndexed { i, z -> c.drawText(z, width / 2f, height * 0.38f + i * dpf(24f), klein) }
                klein.textSize = ts; klein.color = Stil.TEXT; klein.textAlign = Paint.Align.LEFT }
            return
        }
        if (width == 0 || ys.size != liste.size) return
        val jetzt = SystemClock.uptimeMillis(); var weiter = false
        // Überschriften
        if (tage) for (t in teile.indices) {
            val y = kopfY[t] - pos
            if (y > height) break
            if (y < -dpf(60f)) continue
            if (Stil.b) { kopf.textAlign = Paint.Align.CENTER; c.drawText(teile[t].titel, width / 2f, y + dpf(37f), kopf) }
            else { kopf.textAlign = Paint.Align.LEFT; c.drawText(teile[t].titel, dpf(20f), y + dpf(28f), kopf) }
        }
        val start = erstes()
        var i = start
        while (i < liste.size) {
            val y = ys[i] - pos
            if (y > height + hoechste) break
            if (y > height || y + hs[i] < 0) { i++; continue }
            if (zeichne(c, i, y, jetzt)) weiter = true
            i++
        }
        val m0 = liste[start]; val s = Tag.schluessel(m0.datum, true)
        if (s != letzterMonat) { letzterMonat = s; monat?.let { f -> post { f(m0.datum) } } }
        if (faden) zeichneFaden(c)
        if (weiter || wandel < 1f) postInvalidateOnAnimation()
    }

    private fun zeichne(c: Canvas, i: Int, y: Float, jetzt: Long): Boolean {
        val m = liste[i]; val an = m in gewaehlt; var weiter = false
        nach.set(xs[i], y, xs[i] + bs[i], y + hs[i])
        if (wandel < 1f) { val a = altX[m.id]; if (a != null) { val t = wandel; nach.set(a.left + (nach.left - a.left) * t, a.top + (nach.top - a.top) * t, a.right + (nach.right - a.right) * t, a.bottom + (nach.bottom - a.bottom) * t) } }
        if (Stil.b) {
            p.style = Paint.Style.FILL; p.color = if (an) Stil.GOLD_TON else Stil.RAHMEN; c.drawRect(nach, p)
            rand.strokeWidth = maxOf(1f, dpf(if (an) 2f else 1f)); rand.color = if (an || m.id in Lager.fav) Stil.GOLD else Stil.GOLD_DUNKEL
            c.drawRect(nach, rand)
            val r = dpf(innen()); nach.inset(r, r)
        }
        if (an) { val r = nach.width() * 0.07f; nach.inset(r, r) }
        val px = maxOf(nach.width(), nach.height()).toInt()
        var e = Vorschau.hole(m, px)
        if (e == null) { Vorschau.bitte(m, px, ::invalidate); e = Vorschau.irgendeine(m) }
        if (e == null) {
            p.style = Paint.Style.FILL; p.color = 0xFF161513.toInt(); c.drawRect(nach, p)
            if (Vorschau.defekt(m)) { klein.textAlign = Paint.Align.CENTER; klein.color = Stil.MATT; c.drawText(m.name.substringAfterLast('.').uppercase().take(5), nach.centerX(), nach.centerY(), klein); klein.color = Stil.TEXT; klein.textAlign = Paint.Align.LEFT }
        } else {
            val b = e.bild; val z = nach.width() / nach.height(); val q = b.width.toFloat() / b.height
            if (q > z) { val w = (b.height * z).toInt(); val x = (b.width - w) / 2; von.set(x, 0, x + w, b.height) }
            else { val h = (b.width / z).toInt(); val o = ((b.height - h) * 0.42f).toInt(); von.set(0, o, b.width, o + h) }
            val alt = jetzt - e.zeit
            if (alt < 160) { bild.alpha = (alt * 255 / 160).toInt(); weiter = true } else bild.alpha = 255
            c.drawBitmap(b, von, nach, bild)
        }
        if (spalten <= 5) {
            val marke = when { m.art == VIDEO -> dauer(m.dauer); m.gif -> "GIF"; else -> null }
            if (marke != null) {
                val w = klein.measureText(marke); val h = dpf(18f)
                p.style = Paint.Style.FILL; p.color = 0xA6000000.toInt(); c.drawRect(nach.right - w - dpf(14f), nach.bottom - h - dpf(3f), nach.right - dpf(4f), nach.bottom - dpf(3f), p)
                c.drawText(marke, nach.right - w - dpf(9f), nach.bottom - dpf(8f), klein)
            }
        }
        if (Wolke.marke && spalten <= 5 && Wolke.stand(m) == false) {   // noch nicht in OneDrive: durchgestrichene Wolke
            val g = dpf(22f); val x = nach.left + dpf(4f); val y = nach.top + dpf(4f); p.style = Paint.Style.FILL; p.color = 0xA6000000.toInt(); c.drawCircle(x + g / 2, y + g / 2, g / 2, p)
            val d = wolke ?: context.getDrawable(R.drawable.ic_wolke)!!.mutate().also { it.setTint(Stil.GOLD); wolke = it }; val i = dpf(4f).toInt(); d.setBounds((x + i).toInt(), (y + i).toInt(), (x + g - i).toInt(), (y + g - i).toInt()); d.draw(c)
            rand.strokeWidth = dpf(1.4f); rand.color = Stil.GOLD; c.drawLine(x + dpf(5f), y + g - dpf(5f), x + g - dpf(5f), y + dpf(5f), rand)
        }
        if (!Stil.b && m.id in Lager.fav) { p.style = Paint.Style.FILL; p.color = Stil.GOLD; c.drawRect(nach.left, nach.bottom - dpf(2f), nach.right, nach.bottom, p) }
        if (auswahlAn) {
            val r = dpf(if (spalten > 4) 7f else 11f); val cx = nach.left + r + dpf(6f); val cy = nach.top + r + dpf(6f)
            p.style = Paint.Style.FILL; p.color = if (an) Stil.GOLD else 0x66000000; c.drawCircle(cx, cy, r, p)
            rand.color = if (an) Stil.GOLD else Stil.TEXT; rand.strokeWidth = dpf(1.5f); c.drawCircle(cx, cy, r, rand)
            if (an) { rand.color = 0xFF0B0B0B.toInt(); rand.strokeWidth = dpf(2f); herz.reset(); herz.moveTo(cx - r * .45f, cy); herz.lineTo(cx - r * .1f, cy + r * .38f); herz.lineTo(cx + r * .5f, cy - r * .35f); c.drawPath(herz, rand) }
        }
        return weiter
    }

    // ---------- Goldfaden (Zeitleiste) ----------
    private class Marke(val y: Float, val t: String)
    private var marken: List<Marke> = emptyList()
    private var sperre: Rect? = null; private var fasst = false; private var fadenAlpha = 1f
    private fun fadenOben() = dpf(14f)
    private fun fadenUnten() = height - unten - dpf(22f)
    private fun jahreRechnen() {
        if (!faden || !tage || liste.isEmpty() || height == 0) { marken = emptyList(); return }
        val o = ArrayList<Marke>(); val a = fadenOben() + dpf(17f); val l = fadenUnten() - a - dpf(17f); val m = max()
        if (m <= height) { marken = o; return }
        var letzte = -1f; var j = Tag.jahr(System.currentTimeMillis()); var lm = Tag.schluessel(liste[0].datum, true)
        for ((t, s) in teile.withIndex()) {
            val d = liste[s.ab].datum; val k = Tag.schluessel(d, true)
            if (k == lm) continue
            lm = k
            val y = a + (kopfY[t] / m).coerceAtMost(1f) * l; val ja = Tag.jahr(d)
            if (letzte >= 0 && y - letzte < dpf(34f)) continue
            if (y < a + dpf(26f)) continue
            o += Marke(y, if (ja != j) "’%02d".format(ja % 100) else if (j == Tag.jahr(System.currentTimeMillis())) Tag.kurzMonat(d) else "·")
            j = ja; letzte = y
        }
        marken = o.filter { it.t != "·" }
    }
    private fun zeichneFaden(c: Canvas) {
        if (max() <= height) return
        val x = width - dpf(14f); val o = fadenOben(); val u = fadenUnten()
        p.style = Paint.Style.FILL; p.color = Stil.GOLD_DUNKEL; c.drawRect(x - dpf(.5f), o, x + dpf(.5f), u, p)
        klein.textAlign = Paint.Align.CENTER; klein.textSize = dpf(11f); klein.color = Stil.GOLD
        for (m in marken) { p.color = Stil.grund; c.drawRect(x - dpf(13f), m.y - dpf(9f), x + dpf(13f), m.y + dpf(7f), p); c.drawText(m.t, x, m.y + dpf(3f), klein) }
        val gy = o + dpf(17f) + (pos / max()) * (u - o - dpf(34f)); val w = dpf(if (fasst) 6f else 4.5f)
        val gr = Rect((width - dpf(34f)).toInt(), (gy - dpf(30f)).toInt(), width, (gy + dpf(30f)).toInt()); if (gr != sperre) { sperre = gr; systemGestureExclusionRects = listOf(gr) }
        p.color = if (fasst) Stil.GOLD_HELL else Stil.GOLD; c.drawRoundRect(x - w, gy - dpf(17f), x + w, gy + dpf(17f), w, w, p)
        if (fasst) {
            val d = liste[erstes().coerceIn(liste.indices)].datum; val t = Tag.monatsname(d); klein.textSize = dpf(17f)
            val b = klein.measureText(t) / 2 + dpf(16f); val cx = x - dpf(32f) - b
            p.color = 0xFF24211A.toInt(); c.drawRect(cx - b, gy - dpf(22f), cx + b, gy + dpf(22f), p); rand.color = Stil.GOLD; rand.strokeWidth = 1f; c.drawRect(cx - b, gy - dpf(22f), cx + b, gy + dpf(22f), rand)
            klein.color = Stil.TEXT; c.drawText(t, cx, gy + dpf(6f), klein)
        }
        klein.textAlign = Paint.Align.LEFT; klein.textSize = dpf(12f); klein.color = Stil.TEXT
    }

    // ---------- Berührung ----------
    private var x0 = 0f; private var y0 = 0f; private var ly = 0f; private var rollt = false; private var zieht = false
    private var vt: VelocityTracker? = null
    private var gedrueckt = -1
    private var ankerIdx = -1; private var vorher: Set<Medium> = emptySet(); private var ziehAn = true; private var fingerY = 0f; private var fingerX = 0f
    private var skaliert = false
    private val lang = Runnable {
        if (gedrueckt >= 0 && nurWaehlen == null) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); parent?.requestDisallowInterceptTouchEvent(true)
            auswahlAn = true; zieht = true; ankerIdx = gedrueckt; vorher = LinkedHashSet(gewaehlt); ziehAn = liste[gedrueckt] !in gewaehlt
            bereichWaehlen(gedrueckt)
        }
    }
    private val skala = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        var f = 1f
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { f = 1f; skaliert = true; parent?.requestDisallowInterceptTouchEvent(true); removeCallbacks(lang); return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            f *= d.scaleFactor
            if (f > 1.28f && spalten > (if (Stil.b) 1 else 2)) { spaltenAuf(spalten - 1, d.focusY); f = 1f }
            else if (f < 0.78f && spalten < 7) { spaltenAuf(spalten + 1, d.focusY); f = 1f }
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    fun spaltenAuf(n: Int, fy: Float) {
        if (liste.isEmpty()) return
        val alt = HashMap<Long, RectF>(); var i = erstes(); var fokus = i; var nah = Float.MAX_VALUE
        while (i < liste.size && ys[i] - pos < height) {
            alt[liste[i].id] = RectF(xs[i], ys[i] - pos, xs[i] + bs[i], ys[i] - pos + hs[i])
            val d = Math.abs(ys[i] + hs[i] / 2 - pos - fy); if (d < nah) { nah = d; fokus = i }; i++
        }
        val fv = ys[fokus] + hs[fokus] / 2 - pos
        spalten = n; einst.edit().putInt(key(), n).apply()
        roller.forceFinished(true); rechnen(); pos = grenze(ys[fokus] + hs[fokus] / 2 - fv)
        altX = alt; wandler?.cancel()
        wandler = ValueAnimator.ofFloat(0f, 1f).apply { duration = 240; interpolator = sanft; addUpdateListener { wandel = it.animatedValue as Float; invalidate() }; start() }
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
    fun spaltenWechsel() { val max = if (Stil.b) 3 else 5; spaltenAuf(if (spalten >= max) (if (Stil.b) 1 else 2) else spalten + 1, height / 3f) }

    private fun bei(x: Float, y: Float): Int {
        if (liste.isEmpty()) return -1
        var i = erstes(); val yy = y + pos
        while (i < liste.size && ys[i] <= yy + hoechste) { if (x >= xs[i] && x <= xs[i] + bs[i] && yy >= ys[i] && yy <= ys[i] + hs[i]) return i; i++ }
        return -1
    }
    private fun naechstes(x: Float, y: Float): Int {
        val t = bei(x, y); if (t >= 0) return t
        var best = -1; var d = Float.MAX_VALUE; var i = erstes()
        while (i < liste.size && ys[i] - pos < height) { val dx = xs[i] + bs[i] / 2 - x; val dy = ys[i] + hs[i] / 2 - pos - y; val q = dx * dx + dy * dy; if (q < d) { d = q; best = i }; i++ }
        return best
    }
    private fun bereichWaehlen(bis: Int) {
        gewaehlt.clear(); gewaehlt += vorher
        val r = minOf(ankerIdx, bis)..maxOf(ankerIdx, bis)
        for (i in r) if (ziehAn) gewaehlt += liste[i] else gewaehlt -= liste[i]
        auswahlNeu?.invoke(); invalidate()
    }
    /** [vonHand] = aufgehoben, ohne dass etwas mit den Bildern geschah: Das lässt sich zurückholen */
    fun auswahlEnde(vonHand: Boolean = false) { if (vonHand) verloren(ArrayList(gewaehlt)); auswahlAn = false; gewaehlt.clear(); auswahlNeu?.invoke(); invalidate() }
    /** Eine Auswahl von mehr als einem Bild ist weg: „Zurück“ holt sie wieder */
    private fun verloren(l: List<Medium>) { if (l.size < 2) return; Meldung.zeigen(context.act, "Auswahl von ${zahl(l.size)} aufgehoben", "Rückgängig", 8000) { auswahlHolen(l) } }
    private fun auswahlHolen(l: List<Medium>) { val ids = l.mapTo(HashSet()) { it.id }; val da = liste.filter { it.id in ids }; if (da.isEmpty()) return; auswahlAn = true; gewaehlt.clear(); gewaehlt += da; auswahlNeu?.invoke(); invalidate() }
    fun auswahlStart() { auswahlAn = true; auswahlNeu?.invoke(); invalidate() }
    fun alleWaehlen() { auswahlAn = true; if (gewaehlt.size == liste.size) { verloren(ArrayList(gewaehlt)); gewaehlt.clear() } else gewaehlt += liste; auswahlNeu?.invoke(); invalidate() }

    /** beim Auswählen am Rand selbst weiterrollen */
    private val kante = object : Runnable {
        override fun run() {
            if (!zieht) return
            val z = dpf(90f); val v = when { fingerY < z -> -(z - fingerY) / z; fingerY > height - unten - z -> ((fingerY - (height - unten - z)) / z).coerceAtMost(1.6f); else -> 0f }
            if (v != 0f) { pos = grenze(pos + v * dpf(14f)); val i = naechstes(fingerX, fingerY); if (i >= 0) bereichWaehlen(i) }
            postOnAnimation(this)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        skala.onTouchEvent(e)
        if (vt == null) vt = VelocityTracker.obtain(); vt!!.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x; y0 = e.y; ly = e.y; skaliert = false; zieht = false
                rollt = !roller.isFinished; roller.forceFinished(true)
                gedrueckt = if (rollt) -1 else bei(e.x, e.y)
                if (faden && e.x > width - dpf(34f) && max() > height) { fasst = true; gedrueckt = -1; parent?.requestDisallowInterceptTouchEvent(true); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); fadenZu(e.y) }
                else if (gedrueckt >= 0) postDelayed(lang, 380)
            }
            MotionEvent.ACTION_POINTER_DOWN -> { removeCallbacks(lang); gedrueckt = -1; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> {
                if (fasst) { fadenZu(e.y); return true }
                if (zieht) { val neu = fingerX == 0f && fingerY == 0f; fingerX = e.x; fingerY = e.y; if (neu) postOnAnimation(kante); val i = naechstes(e.x, e.y); if (i >= 0) bereichWaehlen(i); return true }
                if (skaliert || e.pointerCount > 1) { ly = e.y; return true }
                if (!rollt && Math.abs(e.y - y0) > slop) { rollt = true; ly = e.y; removeCallbacks(lang); gedrueckt = -1; parent?.requestDisallowInterceptTouchEvent(true) }
                if (Math.abs(e.x - x0) > slop) { removeCallbacks(lang); gedrueckt = -1 }
                if (rollt) { pos = grenze(pos + ly - e.y); ly = e.y; invalidate() }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(lang); removeCallbacks(kante)
                if (fasst) { fasst = false; invalidate() }
                else if (e.actionMasked == MotionEvent.ACTION_UP && !zieht && !skaliert) {
                    if (rollt) { vt!!.computeCurrentVelocity(1000, 24000f); val v = vt!!.yVelocity; if (Math.abs(v) > dp(60)) { roller.fling(0, pos.toInt(), 0, -v.toInt(), 0, 0, 0, max().toInt()); postInvalidateOnAnimation() } }
                    else if (gedrueckt in liste.indices && Math.abs(e.x - x0) <= slop && Math.abs(e.y - y0) <= slop) tippen(gedrueckt)
                }
                zieht = false; fingerX = 0f; fingerY = 0f; gedrueckt = -1; vt?.recycle(); vt = null
            }
        }
        return true
    }
    private fun tippen(i: Int) {
        playSoundEffect(android.view.SoundEffectConstants.CLICK)
        val m = liste[i]
        nurWaehlen?.let { it(m); return }
        if (auswahlAn) { if (!gewaehlt.remove(m)) gewaehlt += m; if (gewaehlt.isEmpty() && !immer) auswahlAn = false; auswahlNeu?.invoke(); invalidate() }
        else platz(i, false)?.let { oeffnen?.invoke(i, it) }
    }
    private fun fadenZu(y: Float) { val o = fadenOben() + dpf(17f); val u = fadenUnten() - dpf(17f); pos = grenze((y - o) / (u - o) * max()); invalidate() }
    override fun computeScroll() { if (roller.computeScrollOffset()) { pos = grenze(roller.currY.toFloat()); postInvalidateOnAnimation() } }

    // ---------- Vorlesen (TalkBack) und Test ----------
    private val knoten = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
            if (id == HOST_VIEW_ID) {
                val n = AccessibilityNodeInfo.obtain(this@Raster); onInitializeAccessibilityNodeInfo(n)
                if (liste.isEmpty()) n.contentDescription = leerText.replace('\n', ' ')   // gezeichnet, also muss es TalkBack eigens gesagt werden
                n.isScrollable = max() > 0; if (pos > 0) n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD); if (pos < max()) n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                if (liste.isNotEmpty() && ys.size == liste.size) { var i = erstes(); while (i < liste.size && ys[i] - pos < height) { n.addChild(this@Raster, i); i++ } }
                return n
            }
            if (id !in liste.indices || ys.size != liste.size) return null
            val m = liste[id]; val n = AccessibilityNodeInfo.obtain(this@Raster, id)
            n.packageName = context.packageName; n.className = "android.widget.ImageView"; n.setParent(this@Raster)
            n.contentDescription = (if (m.art == VIDEO) "Video " else "Bild ") + (id + 1) + ", " + Tag.voll(m.datum) + (if (m.art == VIDEO) ", " + dauer(m.dauer) else "") + (if (m.id in Lager.fav) ", Favorit" else "") + if (Wolke.marke && Wolke.stand(m) == false) ", nicht in OneDrive" else ""
            val r = Rect(xs[id].toInt(), (ys[id] - pos).toInt(), (xs[id] + bs[id]).toInt(), (ys[id] - pos + hs[id]).toInt())
            @Suppress("DEPRECATION") n.setBoundsInParent(r)
            val o = IntArray(2); getLocationOnScreen(o); r.offset(o[0], o[1]); r.intersect(o[0], o[1], o[0] + width, o[1] + height); n.setBoundsInScreen(r)
            n.isVisibleToUser = true; n.isEnabled = true; n.isClickable = true; n.isLongClickable = true; n.isSelected = m in gewaehlt; n.isFocusable = true
            n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK); n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
            return n
        }
        override fun performAction(id: Int, a: Int, x: Bundle?): Boolean {
            if (id == HOST_VIEW_ID) return when (a) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { pos = grenze(pos + height * .8f); invalidate(); sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED); true }
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { pos = grenze(pos - height * .8f); invalidate(); sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED); true }
                else -> performAccessibilityAction(a, x)
            }
            if (id !in liste.indices) return false
            return when (a) {
                AccessibilityNodeInfo.ACTION_CLICK -> { tippen(id); true }
                AccessibilityNodeInfo.ACTION_LONG_CLICK -> { auswahlAn = true; gewaehlt += liste[id]; auswahlNeu?.invoke(); invalidate(); true }
                else -> false
            }
        }
    }
    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = knoten
}
