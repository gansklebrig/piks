package de.gansklebrig.piks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo

class Wert(val name: String, val min: Float, val max: Float, val schritt: Float = 1f, val einheit: String = "")

/** Drehregler wie an einem Synth: ziehen dreht, antippen = Grundwert, gedrückt halten und drehen = anderer Regler. */
class Drehregler(c: Context) : View(c) {
    var werte: List<Wert> = emptyList(); var stand = FloatArray(0); var versatz = 0
    private var wert: Float get() = stand[versatz + i]; set(v) { stand[versatz + i] = v }
    var i = 0; set(v) { field = v; invalidate(); vorlesen() }
    var geaendert: ((Boolean) -> Unit)? = null      // true = Finger losgelassen
    var gewechselt: (() -> Unit)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var x0 = 0f; private var y0 = 0f; private var v0 = 0f; private var i0 = 0; private var bewegt = false; private var wahl = false; private var rest = 0
    init { isFocusable = true; vorlesen() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); vorlesen() }
    private fun vorlesen() { val w = werte.getOrNull(i) ?: return; contentDescription = "Drehregler ${w.name}: ${text(w)}" }
    private fun text(w: Wert): String { val v = wert; val t = if (w.schritt < .1f) String.format(java.util.Locale.GERMAN, "%.2f", v) else if (w.schritt < 1f) String.format(java.util.Locale.GERMAN, "%.1f", v) else v.toInt().toString(); return (if (v > 0) "+" else "") + t + w.einheit }
    private val halten = Runnable { if (!bewegt && werte.size > 1) { wahl = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); invalidate() } }

    override fun onDraw(c: Canvas) {
        val w = werte.getOrNull(i) ?: return
        val cx = width / 2f; val cy = height / 2f; val r = minOf(width, height) / 2f - dpf(2f); val v = wert
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; val anteil = if (v >= 0) v / w.max else -v / w.min
        for (k in -15..15) {
            val a = Math.toRadians(k * 9.0); val an = if (v >= 0) k in 0..Math.round(anteil * 15) else k in Math.round(anteil * 15)..0
            p.color = if (an) Stil.GOLD else Stil.GOLD_DUNKEL; p.strokeWidth = dpf(if (an) 2f else 1.2f); val ra = r * if (k % 5 == 0) 1f else .95f
            val s = Math.sin(a).toFloat(); val q = -Math.cos(a).toFloat(); c.drawLine(cx + s * r * .86f, cy + q * r * .86f, cx + s * ra, cy + q * ra, p)
        }
        p.style = Paint.Style.FILL; p.color = if (wahl) Stil.GOLD_TON else Stil.BLATT; c.drawCircle(cx, cy, r * .75f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dpf(1.3f); p.color = if (wahl || isPressed) Stil.GOLD_HELL else Stil.GOLD_DUNKEL; c.drawCircle(cx, cy, r * .75f, p)
        val a = Math.toRadians(anteil * 135.0); val s = Math.sin(a).toFloat(); val q = -Math.cos(a).toFloat()
        p.color = Stil.GOLD; p.strokeWidth = dpf(4f); c.drawLine(cx + s * r * .68f, cy + q * r * .68f, cx + s * r * .54f, cy + q * r * .54f, p)
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = Stil.schrift(context, 500)
        p.color = if (wahl) Stil.MATT else Stil.TEXT; p.textSize = r * .30f; c.drawText(text(w), cx, cy + r * .06f, p)
        p.color = if (wahl) Stil.GOLD_HELL else Stil.GOLD; p.textSize = r * .145f; p.typeface = Stil.schrift(context, 400); c.drawText(w.name, cx, cy + r * .28f, p)
    }
    private fun setze(n: Float) {
        val w = werte[i]; var v = (Math.round(n / w.schritt) * w.schritt).coerceIn(w.min, w.max); if (Math.abs(v) < w.schritt * .9f) v = 0f
        val alt = wert; if (v == alt) return
        if (v == 0f || (alt < 0) != (v < 0)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        wert = v; vorlesen(); invalidate(); geaendert?.invoke(false)
    }
    private fun waehle(n: Int) { val k = Math.floorMod(n, werte.size); if (k == i) return; i = k; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); gewechselt?.invoke() }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (werte.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent.requestDisallowInterceptTouchEvent(true); x0 = e.x; y0 = e.y; v0 = wert; i0 = i; bewegt = false; wahl = false; isPressed = true; postDelayed(halten, 350); invalidate() }
            MotionEvent.ACTION_MOVE -> {
                val d = (e.x - x0) - (e.y - y0)
                if (!bewegt && Math.abs(d) > dpf(7f)) { bewegt = true; removeCallbacks(halten); if (!wahl) { x0 = e.x; y0 = e.y; return true } }
                if (bewegt) if (wahl) waehle(i0 + Math.round(d / dpf(42f))) else { val w = werte[i]; setze(v0 + d / dpf(230f) * (w.max - w.min)) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(halten); isPressed = false
                if (!bewegt && !wahl && e.actionMasked == MotionEvent.ACTION_UP) { if (wert != 0f) performHapticFeedback(HapticFeedbackConstants.CONFIRM); wert = 0f; vorlesen() }
                wahl = false; invalidate(); geaendert?.invoke(true)
            }
        }
        return true
    }
    override fun onKeyDown(k: Int, e: KeyEvent): Boolean {
        val w = werte.getOrNull(i) ?: return false
        when (k) { KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP -> setze(wert + w.schritt); KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN -> setze(wert - w.schritt)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DEL -> setze(0f); else -> return super.onKeyDown(k, e) }
        geaendert?.invoke(true); return true
    }
    override fun onInitializeAccessibilityNodeInfo(n: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(n); val w = werte.getOrNull(i) ?: return
        n.className = "android.widget.SeekBar"; n.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, w.min, w.max, wert)
        n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD); n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }
    override fun performAccessibilityAction(a: Int, b: android.os.Bundle?): Boolean {
        val w = werte.getOrNull(i) ?: return false
        if (a == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || a == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) { setze(wert + (if (a == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) 1 else -1) * (w.max - w.min) / 20); geaendert?.invoke(true); return true }
        return super.performAccessibilityAction(a, b)
    }
}
