package de.gansklebrig.piks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/** Hört Lieder einmal ganz an, damit ihre Wellenform zu sehen ist. Die letzten drei bleiben im Speicher. */
object Wellen {
    private const val HOECHSTENS = 20 * 60_000L
    private val da = LinkedHashMap<Long, Takt.Companion.Huelle>(); private val kaputt = HashSet<Long>(); private val dran = HashMap<Long, ArrayList<() -> Unit>>()
    fun zuLang(m: Medium) = m.dauer > HOECHSTENS
    @Synchronized fun da(m: Medium): Takt.Companion.Huelle? = da[m.id]
    @Synchronized fun merken(m: Medium, h: Takt.Companion.Huelle) { da.remove(m.id); da[m.id] = h; while (da.size > 3) da.remove(da.keys.first()) }
    // Einmal angehörte Lieder bleiben im Zwischenspeicher, damit ein Entwurf sofort wieder offen ist
    private fun ordner(c: Context) = java.io.File(c.cacheDir, "wellen").apply { mkdirs() }
    private fun datei(c: Context, m: Medium) = java.io.File(ordner(c), "${m.id}_${m.geaendert}_${m.groesse}_1")
    private fun lesen(f: java.io.File): Takt.Companion.Huelle? { if (!f.exists()) return null; return runCatching { val b = java.nio.ByteBuffer.wrap(f.readBytes()); val a = Array(4) { FloatArray(b.int.also { n -> require(n in 0..20_000_000) }) { b.float } }; require(!b.hasRemaining() && a[0].isNotEmpty()); f.setLastModified(System.currentTimeMillis()); Takt.Companion.Huelle(a[0], a[1], a[2], a[3]) }.getOrElse { f.delete(); null } }
    private fun ablegen(c: Context, m: Medium, h: Takt.Companion.Huelle) { runCatching { val l = listOf(h.alles, h.tief, h.bass, h.voll); val b = java.nio.ByteBuffer.allocate(l.sumOf { 4 + it.size * 4 }); for (a in l) { b.putInt(a.size); a.forEach { b.putFloat(it) } }
        val z = datei(c, m); val t = java.io.File(z.path + ".neu"); t.writeBytes(b.array()); t.renameTo(z); ordner(c).listFiles()?.sortedByDescending { it.lastModified() }?.drop(40)?.forEach { it.delete() } } }
    /** Hört ein Lied an oder holt das Ergebnis vom letzten Mal. Hintergrund-Faden */
    fun untersuchen(c: Context, m: Medium, fort: (Float) -> Unit, halt: () -> Boolean): Takt.Companion.Huelle { lesen(datei(c, m))?.let { return it }; val t0 = android.os.SystemClock.elapsedRealtime(); return Takt.huelle(FilmTon.mono(c, m, fort, halt)).also { require(it.alles.any { v -> v > 0f }) { "Kein Ton zu lesen" }; android.util.Log.i("piks", "Lied angehört in ${android.os.SystemClock.elapsedRealtime() - t0} ms"); ablegen(c, m, it) } }
    /** Nur vom Hauptfaden. [halt] = niemand braucht es mehr */
    fun holen(c: Context, m: Medium, halt: () -> Boolean, fertig: () -> Unit) {
        if (da(m) != null || zuLang(m) || m.id in kaputt) return; dran[m.id]?.let { it += fertig; return }; dran[m.id] = arrayListOf(fertig); val app = c.applicationContext
        Thread { val e = runCatching { Rechnet.mit("Piks hört sich das Lied an") { l -> untersuchen(app, m, { l.stand(it * .9f) }, halt) } }
            haupt.post { val w = dran.remove(m.id); e.onSuccess { merken(m, it) }.onFailure { if (it !is InterruptedException) { kaputt += m.id; android.util.Log.w("piks", "Wellenform", it) } }; w?.forEach { it() } } }.start()
    }
}

/**
 * Das Lied als Wellenform. Der goldene Rahmen ist der Teil, der zu hören ist: Schieben bewegt das Lied unter dem Rahmen, der rechte Griff macht ihn kürzer oder länger
 * ([laenge] = null: feste Länge). Darunter das ganze Lied im Kleinen; ein Tipp springt dorthin.
 */
class LiedBand(c: Context, private val musik: () -> Musik?, private val stelle: () -> Stelle?, private val anfang: (Long, Boolean) -> Unit, private val laenge: ((Long, Boolean) -> Unit)?) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var griff = 0; private var x0 = 0f; private var ab0 = 0L; private var teil0 = 0L; private var bewegt = false; private var kopf = -1L; private var gefragt = 0L
    init { contentDescription = "Lied als Wellenform: schieben wählt den Teil" + if (laenge != null) ", der rechte Griff die Länge" else ""; if (android.os.Build.VERSION.SDK_INT >= 29) addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, r - l, b - t)) } }
    /** Stelle im Lied, die gerade zu hören ist, -1 = keine */
    fun kopf(z: Long) { if (z != kopf) { kopf = z; invalidate() } }
    private val gross get() = height - dpf(34f)
    /** ms je Bildpunkt: der größtmögliche Teil füllt gut die halbe Breite */
    private fun mass(s: Stelle) = maxOf(3000L, minOf(s.platz, s.lied)).toDouble() / (width * .62f)
    private val links get() = width * .16f
    override fun onDraw(cv: Canvas) {
        val u = musik() ?: return; val s = stelle() ?: return; if (width == 0) return
        if (gefragt != u.m.id) { gefragt = u.m.id; Wellen.holen(context, u.m, { !isAttachedToWindow }) { if (Wellen.da(u.m) == null) gefragt = 0; invalidate() } }
        val h = Wellen.da(u.m); val g = gross; val ms = mass(s); val a = links; val e = a + (s.teil / ms).toFloat(); val mitte = g / 2; val schritt = dpf(3f)
        var x = schritt / 2; while (x < width) { val z = s.ab + ((x - a) * ms).toLong(); if (z in 0 until s.lied) { val k = kraft(h, z, z + (schritt * ms).toLong()) * (mitte - dpf(6f)); p.color = if (x in a..e) Stil.GOLD else Stil.LINIE; cv.drawRect(x - dpf(1f), mitte - k, x + dpf(1f), mitte + k, p) }; x += schritt }
        p.color = Stil.GOLD; val r = dpf(2f); cv.drawRect(a - r, 0f, a, g, p); cv.drawRect(a, 0f, e, r, p); cv.drawRect(a, g - r, e, g, p)
        if (laenge != null) { cv.drawRect(e, 0f, e + dpf(12f), g, p); p.color = Stil.grund; cv.drawRect(e + dpf(5f), mitte - dpf(9f), e + dpf(7f), mitte + dpf(9f), p) } else cv.drawRect(e, 0f, e + r, g, p)
        if (kopf >= 0) { val q = a + ((kopf - s.ab) / ms).toFloat(); p.color = Stil.TEXT; cv.drawRect(q - dpf(1f), 0f, q + dpf(1f), g, p) }
        // das ganze Lied
        val o = height - dpf(24f); val hk = dpf(11f); val m2 = o + hk; val je = s.lied.toDouble() / width; val v0 = (s.ab / je).toFloat(); val v1 = maxOf(v0 + dpf(4f), ((s.ab + s.teil) / je).toFloat())
        x = schritt / 2; while (x < width) { val z = (x * je).toLong(); val k = maxOf(dpf(1f), kraft(h, z, z + (schritt * je).toLong()) * hk); p.color = if (x in v0..v1) Stil.GOLD else Stil.LINIE; cv.drawRect(x - dpf(1f), m2 - k, x + dpf(1f), m2 + k, p); x += schritt }
        p.color = Stil.GOLD; p.style = Paint.Style.STROKE; p.strokeWidth = dpf(1.5f); cv.drawRect(v0.coerceAtMost(width - dpf(5f)), o - dpf(1f), v1.coerceAtMost(width - dpf(1f)), height - dpf(1f), p); p.style = Paint.Style.FILL
    }
    /** 0..1; ohne Messung ein flacher Strich */
    private fun kraft(h: Takt.Companion.Huelle?, a: Long, b: Long): Float { if (h == null || h.voll.isEmpty()) return .08f; if (spitzeFuer !== h) { spitzeFuer = h; val l = h.voll.filterIndexed { i, _ -> i % 40 == 0 }.sorted(); spitze = maxOf(1e-9f, l[(l.size * .98).toInt().coerceAtMost(l.size - 1)]) }
        val i = (a * h.takt / 1000).toInt().coerceIn(0, h.voll.size - 1); val j = (b * h.takt / 1000).toInt().coerceIn(i + 1, h.voll.size); val n = maxOf(1, (j - i) / 24); var s = 0f; var k = i; var w = 0; while (k < j) { s += h.voll[k]; w++; k += n }
        return Math.sqrt((s / w / spitze).toDouble()).toFloat().coerceIn(.04f, 1f) }
    private var spitzeFuer: Takt.Companion.Huelle? = null; private var spitze = 1f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = stelle() ?: return false; val u = musik() ?: return false; val ms = mass(s); val ende = links + (s.teil / ms).toFloat(); val letzter = maxOf(0L, s.lied - 1000)
        fun oben(x: Float) = (ab0 - ((x - x0) * ms).toLong()).coerceIn(0, letzter) / 10 * 10
        fun unten(x: Float) = ((x / width).toDouble() * s.lied - s.teil / 2).toLong().coerceIn(0, letzter) / 100 * 100
        fun lang(x: Float) = (teil0 + ((x - x0) * ms).toLong()).coerceAtLeast(Stelle.KURZ).let { if (it >= s.hoechstens - 60) 0L else it / 10 * 10 }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; ab0 = u.ab; teil0 = s.teil; bewegt = false; griff = if (e.y > height - dpf(30f)) 3 else if (laenge != null && e.x > ende - dpf(14f) && e.x < ende + dpf(34f)) 2 else 1 }
            MotionEvent.ACTION_MOVE -> { if (!bewegt && Math.abs(e.x - x0) < dpf(5f)) return true; if (!bewegt) { bewegt = true; parent.requestDisallowInterceptTouchEvent(true) };   // nach oben und unten rollt weiter die Seite
                when (griff) { 1 -> anfang(oben(e.x), false); 2 -> laenge?.invoke(lang(e.x), false); 3 -> anfang(unten(e.x), false) } }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { when (griff) { 1 -> if (bewegt) anfang(musik()!!.ab, true); 2 -> if (bewegt) laenge?.invoke(musik()!!.lang, true); 3 -> if (e.actionMasked == MotionEvent.ACTION_UP) anfang(unten(e.x), true) else if (bewegt) anfang(musik()!!.ab, true) }; griff = 0 }
        }
        invalidate(); return true
    }
}
