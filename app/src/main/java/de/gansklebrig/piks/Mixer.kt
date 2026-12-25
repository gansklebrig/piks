package de.gansklebrig.piks

import android.content.Context
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.view.Gravity
import android.view.accessibility.AccessibilityEvent
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.util.WeakHashMap

/** Lautstärke in Worten; 1 = so laut wie aufgenommen */
fun pegelWort(v: Float) = if (v < .005f) "stumm" else "${Math.round(v * 100)} %"

/** Ein Zug im Mixer: Lautsprecher (antippen = stumm und zurück), Name mit Prozent, Schieber von 0 bis [max]. Bei 100 % rastet er ein. */
class Pegel(c: Context, private val name: String, private var wert: Float, private val max: Float = 1f, bild: Medium? = null, private val tun: (Float, Boolean) -> Unit) : LinearLayout(c) {
    private val wort: TextView = c.text("", 14.5f, Stil.MATT); private val leiste = SeekBar(c); private val taste: ImageView = c.symbol(R.drawable.ic_laut, "") { umschalten() }; private var vorher = if (wert < .005f) 1f else wert
    init {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(2), dp(12), dp(2)); addView(taste)
        if (bild != null) addView(ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; Vorschau.irgendeine(bild)?.let { setImageBitmap(it.bild) }; setBackgroundColor(Stil.GOLD_TON) }, lin(dp(44), dp(44)).apply { marginEnd = dp(8) })
        addView(c.spalte().apply { addView(wort.apply { setPadding(dp(8), dp(4), 0, 0) }); addView(leiste.apply { this.max = 1000; progress = (wert / this@Pegel.max * 1000).toInt().coerceIn(0, 1000); contentDescription = name
            progressTintList = android.content.res.ColorStateList.valueOf(Stil.GOLD); thumbTintList = progressTintList; progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Stil.MATT); setPadding(dp(16), 0, dp(16), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, ich: Boolean) { if (!ich) return; var v = p / 1000f * this@Pegel.max; if (this@Pegel.max > 1f && Math.abs(v - 1f) < .05f) v = 1f; if (v < .015f) v = 0f; if (v > 0f) vorher = v; wert = v; zeigen(); tun(v, false) }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) { stellen(); tun(wert, true) } }) }, lin(VOLL, dp(38))) }, lin(0, INHALT, 1f)); zeigen()
    }
    private fun stellen() { leiste.progress = (wert / max * 1000).toInt().coerceIn(0, 1000) }
    private fun umschalten() { wert = if (wert > 0f) { vorher = wert; 0f } else vorher; stellen(); zeigen(); tun(wert, true); leiste.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED) }
    private fun zeigen() { val still = wert < .005f; wort.text = "$name: ${pegelWort(wert)}"; taste.setImageResource(if (still) R.drawable.ic_stumm else R.drawable.ic_laut); taste.imageTintList = android.content.res.ColorStateList.valueOf(if (still) Stil.MATT else Stil.GOLD); taste.contentDescription = if (still) "$name wieder an" else "$name stumm schalten" }
}

/** Lautstärke eines Abspielers, auch über 100 % (dafür verstärkt Android). Vor dem Freigeben [weg] rufen. */
object Laut {
    private val mehr = WeakHashMap<MediaPlayer, LoudnessEnhancer>()
    fun setzen(p: MediaPlayer, v: Float) { runCatching { p.setVolume(minOf(1f, v), minOf(1f, v)) }; if (v > 1.01f || mehr.containsKey(p)) runCatching { mehr.getOrPut(p) { LoudnessEnhancer(p.audioSessionId) }.apply { setTargetGain(if (v > 1f) (2000 * Math.log10(v.toDouble())).toInt() else 0); enabled = v > 1f } } }
    fun weg(p: MediaPlayer?) { if (p != null) mehr.remove(p)?.let { runCatching { it.release() } } }
}
