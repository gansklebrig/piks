package de.gansklebrig.piks

import android.content.Context
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Rückgängig und Wiederholen für alle Bearbeitungen. [schluessel] sagt, ob sich etwas geändert hat, [foto] hält den Stand fest,
 * [setzen] stellt ihn wieder her. [darf] = false: gerade nichts festhalten (etwa während Piks noch rechnet).
 */
class Verlauf<T>(private val schluessel: () -> String, private val foto: () -> T, private val darf: () -> Boolean = { true }, private val setzen: (T) -> Unit) {
    private val davor = ArrayList<Pair<String, T>>(); private val danach = ArrayList<Pair<String, T>>(); private var jetzt = schluessel() to foto(); private var links: View? = null; private var rechts: View? = null
    /** Gibt es etwas zurückzunehmen? */
    val leer get() = davor.isEmpty()
    fun anfang() { davor.clear(); danach.clear(); jetzt = schluessel() to foto(); zeigen() }
    /** Nach jeder Änderung rufen; ohne Änderung passiert nichts */
    fun merken() { if (!darf()) return; val k = schluessel(); if (k == jetzt.first) return; davor += jetzt; if (davor.size > 80) davor.removeAt(0); danach.clear(); jetzt = k to foto(); zeigen() }
    fun zurueck() { if (!darf()) return; merken(); if (davor.isEmpty()) return; danach += jetzt; jetzt = davor.removeAt(davor.size - 1); setzen(jetzt.second); zeigen() }
    fun vor() { if (!darf()) return; merken(); if (danach.isEmpty()) return; davor += jetzt; jetzt = danach.removeAt(danach.size - 1); setzen(jetzt.second); zeigen() }
    private fun zeigen() { fun an(v: View?, ja: Boolean) { v?.alpha = if (ja) 1f else .25f; v?.isEnabled = ja }; an(links, davor.isNotEmpty()); an(rechts, danach.isNotEmpty()) }
    /** Die zwei kleinen Pfeile */
    fun knoepfe(c: Context): LinearLayout = LinearLayout(c).apply {
        fun k(res: Int, w: String, tun: () -> Unit) = c.symbol(res, w) { tun() }.apply { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(10), dp(14), dp(10), dp(14)) }
        links = k(R.drawable.ic_undo, "Rückgängig") { zurueck() }; rechts = k(R.drawable.ic_redo, "Wiederholen") { vor() }; addView(links, lin(dp(40), dp(48))); addView(rechts, lin(dp(40), dp(48))); zeigen() }
}
