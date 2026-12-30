package de.gansklebrig.piks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Die eine Stelle, an der steht, dass Piks gerade rechnet. Jede längere Rechnung meldet sich mit [an] (oder [mit]) an;
 * die Hintergrundarbeit ([Arbeit]) erscheint von selbst. Gezeigt wird sie von [RechenBalken] über allen Seiten.
 */
object Rechnet {
    class Lauf internal constructor(@Volatile var text: String) {
        @Volatile var anteil = -1f; internal val seit = SystemClock.uptimeMillis()
        /** 0..1; unter 0 = man weiß es nicht */
        fun stand(p: Float) { anteil = p }
        fun ende() { synchronized(alle) { alle.remove(this) }; stupsen() }
    }
    private val alle = ArrayList<Lauf>()
    @Volatile var hoerer: (() -> Unit)? = null
    fun an(text: String): Lauf { val l = Lauf(text); synchronized(alle) { alle += l }; stupsen(); return l }
    inline fun <T> mit(text: String, tun: (Lauf) -> T): T { val l = an(text); try { return tun(l) } finally { l.ende() } }
    private fun stupsen() { haupt.post { hoerer?.invoke() } }
    /** Was gerade zu zeigen ist: das zuletzt Begonnene, sonst die Hintergrundarbeit. Ganz Kurzes blitzt nicht auf. */
    fun jetzt(): Triple<String, Float, Boolean>? { val n = SystemClock.uptimeMillis(); synchronized(alle) { alle.lastOrNull { n - it.seit > 350 } }?.let { return Triple(it.text, it.anteil, false) }
        val s = Arbeit.stand; return if (s != null && s.laeuft) Triple(s.titel + Arbeit.wartende.size.let { if (it == 0) "" else ", danach noch $it" }, s.anteil, true) else null }
    /** Jemand wartet am Bildschirm darauf; Hintergrundarbeit zählt nicht */
    val wartet get() = synchronized(alle) { alle.isNotEmpty() }
    val etwas get() = synchronized(alle) { alle.isNotEmpty() } || Arbeit.laeuft
}

/** Kleines Schild mit Balken unter der Kopfzeile. Bei Hintergrundarbeit lässt es sich antippen: ausblenden oder abbrechen. */
class RechenBalken(c: Context) : FrameLayout(c) {
    private val wort = c.text("", 13.5f, Stil.TEXT, 500).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }; private val zahl = c.text("", 13.5f, Stil.GOLD, 600)
    private var p = -1f; private var gezeigt = 0f; private var arbeit = false; private var weggetippt: String? = null; private var voll = ""; private val stift = Paint()
    /** Zeigt, dass sich die Hintergrundarbeit hier abbrechen lässt */ private val kreuz = android.widget.ImageView(c).apply { setImageResource(R.drawable.ic_zu); setColorFilter(Stil.GOLD); visibility = GONE }
    private val strich = object : View(c) { override fun onDraw(cv: Canvas) { val w = width.toFloat(); val h = height.toFloat(); stift.color = Stil.LINIE; cv.drawRect(0f, 0f, w, h, stift); stift.color = Stil.GOLD
        if (p >= 0) cv.drawRect(0f, 0f, w * gezeigt, h, stift) else { val t = (SystemClock.uptimeMillis() % 1400) / 1400f; val b = w * .3f; val x = (w + b) * t - b; cv.drawRect(maxOf(0f, x), 0f, minOf(w, x + b), h, stift) } } }
    init {
        visibility = GONE; translationZ = dpf(20f); outlineProvider = null
        val k = c.spalte().apply { setPadding(dp(14), dp(8), dp(14), dp(10)); background = GradientDrawable().apply { setColor(0xF224211A.toInt()); setStroke(1, Stil.GOLD_DUNKEL) }
            addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; addView(wort, lin(0, INHALT, 1f)); addView(zahl.apply { gravity = Gravity.END }, lin(INHALT).apply { marginStart = dp(10) }); addView(kreuz, lin(dp(18), dp(18)).apply { marginStart = dp(10) }) }); addView(strich, lin(VOLL, dp(3)).apply { topMargin = dp(7) }) }
        addView(k, rahmen(dp(250), INHALT))
        // Nur Hintergrundarbeit nimmt Tipps an, sonst gehen sie an die Seite darunter
        k.setOnClickListener { val nr = Arbeit.stand?.nr ?: 0; if (arbeit) Blatt(c).titel(voll, Arbeit.stand?.text ?: "").zeile(R.drawable.ic_haken, "Anzeige verkleinern", "Es läuft weiter, Piks sagt Bescheid") { weggetippt = voll; schlag() }.zeile(R.drawable.ic_zu, "Abbrechen", if (Arbeit.wartende.isEmpty()) "" else "Danach beginnt das Nächste", farbe = Stil.WARN) { Arbeit.abbrechen(nr) }.also { b -> val w = Arbeit.wartende; if (w.isNotEmpty()) { b.dazu(c.bereich("Warteschlange")); w.forEachIndexed { i, x -> b.zeile(R.drawable.ic_film, "${i + 1}. ${x.name}", "Tippen nimmt es heraus") { Arbeit.abbrechen(x.nr); Meldung.zeigen(c.act, "„${x.name}“ ist aus der Warteschlange genommen.") } }; b.zeile(R.drawable.ic_zu, "Alles abbrechen", "Das Laufende und alles, was wartet. Entwürfe bleiben.", farbe = Stil.WARN) { Arbeit.allesAb() } } }.zeigen() }
        k.isClickable = false
    }
    private val takt = Runnable { schlag() }
    fun schlag() {
        removeCallbacks(takt); if (!isAttachedToWindow) return
        val j = Rechnet.jetzt(); if (!Arbeit.laeuft) weggetippt = null; val zeigen = j != null; val klein = j != null && j.third && weggetippt == j.first
        if (zeigen) { val (t, a, h) = j!!; if (voll != t) { voll = t; /* im schmalen Schild kurz */ wort.text = t.replace(", danach noch ", ", +"); gezeigt = 0f }; arbeit = h; val kv = if (h && !klein) VISIBLE else GONE; if (kreuz.visibility != kv) kreuz.visibility = kv; val wv = if (klein) GONE else VISIBLE; if (wort.visibility != wv) { wort.visibility = wv; getChildAt(0).layoutParams = getChildAt(0).layoutParams.apply { width = context.dp(if (klein) 72 else 280) } }; getChildAt(0).isClickable = h; p = a; if (a >= 0) gezeigt = if (a < gezeigt) a else gezeigt + (a - gezeigt) * .35f
            val z = if (a >= 0) "${(a * 100).toInt()} %" else if (klein) "…" else ""; if (zahl.text.toString() != z) zahl.text = z; contentDescription = "$t $z"; strich.invalidate()
            if (visibility != VISIBLE) { animate().cancel(); alpha = 0f; visibility = VISIBLE; animate().alpha(1f).setDuration(160).withEndAction(null).start() } else if (alpha == 0f) alpha = 1f
        } else if (visibility == VISIBLE) { visibility = GONE; gezeigt = 0f }
        // Mit Vorlesehilfe seltener auffrischen, sonst kommt sie nicht zur Ruhe
        if (Rechnet.etwas) postDelayed(takt, if (!zeigen) 200 else if (context.getSystemService(android.view.accessibility.AccessibilityManager::class.java).isEnabled) 900 else 40)
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); schlag() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(takt) }
}
