package de.gansklebrig.piks

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Alles, was über den drei Seiten liegen kann. Zurück-Geste schließt immer die oberste Schicht. */
interface Schicht {
    /** true = selbst behandelt */
    fun zurueck(): Boolean
    /** Statusleiste sichtbar? null = egal */
    val leisten: Boolean? get() = null
    fun datenNeu() {}
    /** Piks verschwindet vom Bildschirm oder ein anderes Programm will den Ton: alles Laufende anhalten */
    fun pausieren() {}
    fun tonWeg() = pausieren()
}

/** Blatt von unten: Menüs, Fragen, Eingaben. Nach unten wischen oder daneben tippen schließt es. */
class Blatt(c: Context, private val zu: (() -> Unit)? = null) : FrameLayout(c), Schicht {
    val inhalt = c.spalte()
    private val tafel = object : FrameLayout(c) {
        private var y0 = 0f; private var x0 = 0f; private var zieht = false; private var vt: VelocityTracker? = null
        private val slop = ViewConfiguration.get(c).scaledTouchSlop
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { y0 = e.rawY; x0 = e.rawX; zieht = false }
                MotionEvent.ACTION_MOVE -> if (!zieht && e.rawY - y0 > slop && e.rawY - y0 > Math.abs(e.rawX - x0) && rolle.scrollY == 0) {
                    zieht = true; y0 = e.rawY; vt = VelocityTracker.obtain(); return true
                }
            }
            return zieht
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { y0 = e.rawY; vt = VelocityTracker.obtain() }
                MotionEvent.ACTION_MOVE -> { vt?.addMovement(e); translationY = maxOf(0f, e.rawY - y0) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.computeCurrentVelocity(1000); val v = vt?.yVelocity ?: 0f; vt?.recycle(); vt = null; zieht = false
                    if (translationY > height * 0.3f || v > dp(700)) schliessen() else animate().translationY(0f).setDuration(180).setInterpolator(sanft).start()
                }
            }
            return true
        }
    }
    private val rolle = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
    private val stapel = c.spalte(); private val fuss = c.spalte()
    private var offen = true

    init {
        setBackgroundColor(0xB3000000.toInt()); alpha = 0f
        setOnClickListener { schliessen() }
        rolle.addView(inhalt)
        stapel.addView(rolle, lin(VOLL, INHALT, 1f)); tafel.addView(stapel, rahmen(VOLL, INHALT))
        tafel.background = GradientDrawable().apply { setColor(Stil.BLATT) }
        tafel.addView(View(c).apply { setBackgroundColor(Stil.GOLD_DUNKEL) }, rahmen(VOLL, maxOf(1, dp(1))))
        tafel.isClickable = true
        inhalt.setPadding(0, dp(14), 0, dp(14) + Rand.unten)
        addView(tafel, rahmen(VOLL, INHALT, Gravity.BOTTOM).apply { topMargin = Rand.oben + dp(40) })
    }

    fun titel(s: String, unter: String = ""): Blatt {
        inhalt.addView(context.text(s, 20f).apply { typeface = Stil.titelSchrift(context); setPadding(dp(20), dp(6), dp(20), if (unter.isEmpty()) dp(10) else dp(2)) })
        if (unter.isNotEmpty()) inhalt.addView(context.text(unter, 14.5f, Stil.MATT).apply { setPadding(dp(20), dp(2), dp(20), dp(12)); setLineSpacing(0f, 1.15f) })
        return this
    }
    fun zeile(res: Int?, t: String, zusatz: String = "", rechts: String = "", farbe: Int = Stil.TEXT, offenLassen: Boolean = false, tun: () -> Unit): Blatt {
        inhalt.addView(context.zeile(res, t, zusatz, rechts, farbe) { if (!offenLassen) schliessen(); tun() }); return this
    }
    /** [fest] = bleiben unten stehen, auch wenn das Blatt länger ist als der Bildschirm */
    fun knoepfe(ja: String, nein: String = "Abbrechen", fest: Boolean = false, tun: () -> Unit): Blatt {
        if (fest) { inhalt.setPadding(0, dp(14), 0, dp(6)); if (fuss.parent == null) stapel.addView(fuss.apply { setBackgroundColor(Stil.BLATT) }, lin()) }
        (if (fest) fuss else inhalt).addView(LinearLayout(context).apply {
            setPadding(dp(20), dp(if (fest) 8 else 14), dp(20), if (fest) dp(12) + Rand.unten else dp(8))
            addView(context.knopf(nein) { schliessen() }, lin(0, INHALT, 1f).apply { marginEnd = dp(10) })
            addView(context.knopf(ja, true) { schliessen(); tun() }, lin(0, INHALT, 1f))
        }); return this
    }
    /** Kleine Überschrift, damit lange Menüs überschaubar bleiben; steht nur da, wenn danach etwas kommt */
    fun gruppe(t: String, bauen: Blatt.() -> Unit): Blatt { val n = inhalt.childCount; bauen(); if (inhalt.childCount > n) inhalt.addView(context.text(t, 13.5f, Stil.MATT, 500).apply { setPadding(dp(20), dp(14), dp(20), dp(2)) }, n, lin()); return this }
    /** Seltenes: erst nach einem Tipp auf [t] zu sehen */
    fun klappe(t: String, zusatz: String, auf: Boolean, merken: (Boolean) -> Unit, bauen: (LinearLayout) -> Unit): Blatt {
        val s = context.spalte().apply { visibility = if (auf) VISIBLE else GONE }; bauen(s); val z = context.zeile(null, t, zusatz, if (auf) "Zuklappen" else "Aufklappen"); inhalt.addView(z); inhalt.addView(s)
        z.setOnClickListener { val an = s.visibility != VISIBLE; s.visibility = if (an) VISIBLE else GONE; z.findViewWithTag<TextView>("r")?.text = if (an) "Zuklappen" else "Aufklappen"; merken(an); if (an) rolle.post { rolle.smoothScrollTo(0, z.top) } }; return this
    }
    fun dazu(v: View, p: LinearLayout.LayoutParams = lin()): Blatt { inhalt.addView(v, p); return this }

    fun zeigen(): Blatt {
        // Eine noch offene Tastatur (etwa von der Ordnersuche) läge sonst über dem Blatt; Blätter mit Eingabe holen sie sich danach selbst
        context.act.currentFocus?.let { context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
        context.act.schichtAuf(this)
        post {
            tafel.translationY = tafel.height.toFloat()
            tafel.animate().translationY(0f).setDuration(260).setInterpolator(sanft).start()
            animate().alpha(1f).setDuration(180).start()
        }
        return this
    }
    fun schliessen() {
        if (!offen) return
        offen = false
        tastatur(false)
        zu?.invoke()
        val a = context.act
        a.schichtAb(this, false)
        tafel.animate().translationY(tafel.height.toFloat()).setDuration(200).start()
        animate().alpha(0f).setDuration(200).withEndAction { a.entfernen(this) }.start()
    }
    override fun zurueck(): Boolean { schliessen(); return true }

    private fun tastatur(an: Boolean) {
        val i = context.getSystemService(InputMethodManager::class.java)
        val f = findFocus()
        if (!an && f != null) i.hideSoftInputFromWindow(f.windowToken, 0)
    }
    /** Tastatur schiebt das Blatt hoch */
    fun tastaturRand(px: Int) { (tafel.layoutParams as LayoutParams).bottomMargin = px; tafel.requestLayout() }

    companion object {
        fun frage(c: Context, t: String, unter: String, ja: String, tun: () -> Unit) = Blatt(c).titel(t, unter).knoepfe(ja, tun = tun).zeigen()

        fun eingabe(c: Context, t: String, vor: String, hinweis: String, ja: String, tun: (String) -> Unit) {
            val e = eingabefeld(c, vor, hinweis)
            val b = Blatt(c).titel(t)
            b.dazu(e, lin().apply { setMargins(c.dp(20), c.dp(4), c.dp(20), 0) })
            val fertig = { val s = e.text.toString().trim(); if (s.isNotEmpty()) tun(s) }
            b.knoepfe(ja, tun = fertig).zeigen()
            e.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { b.schliessen(); fertig(); true } else false }
            e.post { e.requestFocus(); e.selectAll(); c.getSystemService(InputMethodManager::class.java).showSoftInput(e, 0) }
        }
        fun eingabefeld(c: Context, vor: String, hinweis: String) = EditText(c).apply {
            setText(vor); hint = hinweis; setTextColor(Stil.TEXT); setHintTextColor(0xFF8C8A85.toInt()); typeface = Stil.schrift(c)
            textSize = 17f; setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE; highlightColor = Stil.GOLD_DUNKEL
            backgroundTintList = android.content.res.ColorStateList.valueOf(Stil.GOLD); minHeight = c.dp(48)
        }
    }
}

/** Kurze Meldung unten, auf Wunsch mit Knopf („Rückgängig“) */
object Meldung {
    private var jetzt: View? = null
    private var weg: Runnable? = null
    fun zeigen(a: MainActivity, s: String, knopf: String? = null, ms: Long = 4000, zweit: Pair<String, () -> Unit>? = null, tun: (() -> Unit)? = null) {
        if (a.testbau()) android.util.Log.i("piks", "Meldung: $s"); jetzt?.let { a.wurzel.removeView(it) }; weg?.let { haupt.removeCallbacks(it) }
        val v = LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), dp(4), dp(8), dp(4)); minimumHeight = dp(50); isClickable = true
            background = GradientDrawable().apply { setColor(0xFF24211A.toInt()); setStroke(1, Stil.GOLD_DUNKEL) }
            addView(a.text(s, 15f), lin(0, INHALT, 1f))
            setOnClickListener { verschwinden(a) }
            fun k(w: String, t: (() -> Unit)?) = a.text(w, 15f, Stil.GOLD, 600).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { verschwinden(a); t?.invoke() } }
            if (knopf != null && zweit == null) addView(k(knopf, tun), lin(INHALT))
            // zwei Knöpfe stehen rechts übereinander, dann bleibt für den Satz genug Platz
            else if (knopf != null && zweit != null) addView(a.spalte().apply { addView(k(knopf, tun).apply { minHeight = dp(44) }); addView(k(zweit.first, zweit.second).apply { minHeight = dp(44) }) }, lin(INHALT))
        }
        jetzt = v; v.tag = "meldung"
        a.wurzel.addView(v, rahmen(VOLL, INHALT, Gravity.BOTTOM).apply { setMargins(a.dp(16), 0, a.dp(16), Rand.unten + a.dp(84)) })
        v.alpha = 0f; v.translationY = a.dp(16).toFloat(); v.animate().alpha(1f).translationY(0f).setDuration(200).start()
        weg = Runnable { verschwinden(a) }.also { haupt.postDelayed(it, ms) }
    }
    private fun verschwinden(a: MainActivity) {
        val v = jetzt ?: return; jetzt = null
        v.animate().alpha(0f).setDuration(200).withEndAction { a.wurzel.removeView(v) }.start()
    }
}
