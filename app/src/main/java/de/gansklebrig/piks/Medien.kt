package de.gansklebrig.piks

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

/** Eine Aufnahme in einem angefangenen Film oder einer Videocollage; [stuecke] = so oft ist sie gerade zu sehen */
class Zutat(val m: Medium, val stuecke: Int)

/** Alle Aufnahmen eines angefangenen Projekts: neue dazunehmen, vorhandene ganz herausnehmen. Beim Entfernen verschwindet nur die eine Zeile, die Liste bleibt stehen. */
object MedienBlatt {
    private fun wort(z: Zutat) = when (z.stuecke) { 0 -> "Gerade nicht zu sehen, bleibt für den Autoschnitt"; 1 -> "1 Stück"; else -> "${z.stuecke} Stücke" }
    /** [entfernen] liefert, ob es ging */
    fun zeigen(c: Context, liste: List<Zutat>, dazu: () -> Unit, zeigen: (Medium) -> Unit, entfernen: (Medium) -> Boolean) {
        val b = Blatt(c).titel("Medien", "Antippen zeigt die Stelle. Der Papierkorb nimmt eine Aufnahme mit allen Stücken heraus, in der Galerie bleibt sie."); b.zeile(R.drawable.ic_plus, "Medien hinzufügen", "Mehrere Videos und Bilder auf einmal") { dazu() }
        var v = 0; var f = 0
        for (z in liste) { val name = if (z.m.art == VIDEO) "Video ${++v}" else "Bild ${++f}"
            val r = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(68); setPadding(dp(20), dp(4), dp(8), dp(4)); isClickable = true; background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22C9A24A), null, android.graphics.drawable.ColorDrawable(-1))
                addView(ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Stil.GOLD_TON); Vorschau.irgendeine(z.m)?.let { setImageBitmap(it.bild) } }, lin(dp(56), dp(56)))
                addView(c.spalte().apply { addView(c.text(name + if (z.m.art == VIDEO) ", " + dauer(z.m.dauer) else "", 16f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }); addView(c.text(wort(z), 13.5f, Stil.MATT).apply { maxLines = 2 }) }, lin(0, INHALT, 1f).apply { marginStart = dp(14) })
                if (z.stuecke > 0) setOnClickListener { b.schliessen(); zeigen(z.m) } }
            r.addView(c.symbol(R.drawable.ic_muell, "$name entfernen", Stil.MATT) { if (entfernen(z.m)) r.animate().alpha(0f).setDuration(140).withEndAction { r.visibility = View.GONE }.start() }); b.dazu(r) }
        b.zeigen()
    }
    /** Auswahl für mehrere; die Reihenfolge des Antippens gilt. [frei] = so viele passen noch */
    fun waehlen(c: Context, frei: Int, geheim: Boolean = false, tun: (List<Medium>) -> Unit) { val a = c.act
        a.schichtAuf(RasterSeite(c, "Medien hinzufügen", { Tresor.wahl(geheim) }, RasterSeite.WAHL).also { s -> s.sammeln("Hinzufügen") { l -> if (l.size > frei) Meldung.zeigen(a, "Es passen noch ${zahl(frei)} hinein. Nimm ein paar weniger.") else { a.schichtAb(s, true); tun(l) } } }) }
}
