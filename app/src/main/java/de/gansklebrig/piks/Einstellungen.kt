package de.gansklebrig.piks

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

class Einstellungen(c: Context) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val s = c.spalte()
    init { setBackgroundColor(Stil.grund); isClickable = true; val r = c.spalte(); addView(r, rahmen()); r.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(4), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.titel("Einstellungen", 23f)) }); r.addView(ScrollView(c).apply { isVerticalScrollBarEnabled = false; addView(s) }, lin(VOLL, 0, 1f)); bauen() }
    private fun bauen() {
        val c = context; val a = c.act; s.removeAllViews(); s.setPadding(0, 0, 0, Rand.unten + dp(30))
        s.addView(c.bereich("Design")); s.addView(DesignWahl(c, dp(210)) { neu -> if (neu != Stil.b) { Einst.p(c).edit().putString("design", if (neu) "B" else "A").putBoolean("nach_design", true).apply(); a.recreate() } })
        s.addView(c.bereich("Verhalten"))
        s.addView(c.schalter("Aufnahmeort beim Teilen entfernen", "Niemand sieht, wo ein Bild entstanden ist", Einst.an(c, "ort_weg", true)) { Einst.setze(c, "ort_weg", it) })
        if (Build.VERSION.SDK_INT >= 31) { val an = MediaStore.canManageMedia(c); s.addView(c.zeile(null, "Löschen ohne Rückfrage von Android", if (an) "Eingeschaltet. Gelöschtes landet weiter im Papierkorb." else "Sonst fragt Android bei jedem Löschen und Verschieben nach", if (an) "An" else "Aus") { medienRecht(a) }) }
        s.addView(c.bereich("Rückblick"))
        s.addView(c.schalter("„Heute vor einem Jahr“ über der Galerie", "Nur an Tagen, an denen es alte Bilder gibt", Einst.an(c, "rueckblick", true)) { Einst.setze(c, "rueckblick", it); Lager.neu() })
        s.addView(c.zeile(null, "Rückblick auf den Startbildschirm legen", "Ein Rahmen, der jeden Tag ein altes Bild zeigt") { RueckblickWidget.anheften(a) })
        s.addView(c.bereich("Erkennung"))
        s.addView(c.schalter("Personen, Dinge und Text erkennen", "Läuft nur auf dem Handy, am liebsten beim Laden", Analyse.an(c)) { Einst.setze(c, "analyse", it); if (it) Analyse.start(c) else Analyse.halt(); Analyse.nachtsWeiter(c) })
        s.addView(c.zeile(null, "Erkanntes löschen", "Personen, Namen, Dinge und Texte vergessen und neu anfangen") { Blatt.frage(c, "Alles Erkannte löschen?", "Auch die Namen, die du Personen gegeben hast. Deine Bilder bleiben unberührt.", "Löschen") { Analyse.halt(); Analyse.allesVergessen(); haupt.postDelayed({ Analyse.start(c) }, 3000) } })
        if (Wolke.angemeldet(c)) { s.addView(c.bereich("OneDrive")); s.addView(c.zeile(null, "Von OneDrive abmelden", Wolke.status) { Wolke.abmelden(c); bauen(); Lager.neu() }) }
        if (Lager.audio.any { it.datei != null }) s.addView(c.zeile(null, "Geholte Lieder aufräumen", "${bytes(Lieder.groesse())} aus Mukke. Was in angefangenen Filmen steckt, bleibt") { val app = c.applicationContext; Lager.io.execute { val n = runCatching { Lieder.aufraeumen(app) }.getOrDefault(0L); haupt.post { Meldung.zeigen(a, "${bytes(n)} frei gemacht"); bauen() } } })
        s.addView(c.bereich("Bedienung")); s.addView(c.zeile(null, "Alle Handgriffe", "Wischen, Tippen, Drehregler auf einen Blick") { Handgriffe.zeigen(a) })
        s.addView(c.bereich("Update"))
        s.addView(c.zeile(null, "Nach Update suchen", "Installiert ist Piks ${Updater.name(c)}") { Updater.vonHand(a) })
        s.addView(c.schalter("Updates von selbst laden", "Piks sagt Bescheid, wenn etwas bereitliegt", Einst.an(c, "update_auto", true)) { Einst.setze(c, "update_auto", it) })
    }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
    override fun datenNeu() {}
    fun auffrischen() = bauen()
    companion object {
        fun medienRecht(a: MainActivity) { if (Build.VERSION.SDK_INT >= 31) runCatching { a.startActivity(Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:" + a.packageName))) } }
    }
}

object Handgriffe { fun zeigen(a: MainActivity) { val b = Blatt(a).titel("Alle Handgriffe")
    fun t(w: String, x: String) = b.dazu(a.zeile(null, w, x))
    t("Links und rechts wischen", "Zwischen Galerie, Alben, Personen & Dingen und OneDrive wechseln, im Vollbild blättern"); t("Bild antippen", "Vollbild. Noch ein Tipp zeigt die Knöpfe"); t("Video antippen", "Öffnet es. Der zweite Tipp startet, der nächste zeigt die Knöpfe"); t("Doppelt tippen oder zwei Finger", "Bild vergrößern"); t("Nach unten wischen", "Vollbild schließen"); t("Nach oben wischen", "Einzelheiten zum Bild")
    t("Lange drücken und weiterziehen", "Mehrere Bilder auswählen"); t("Musik unter ein Video", "Im Vollbild „Mehr“, „Musik dazu“: frei gelegt, ohne Takt"); t("Reiter OneDrive", "Zeigt, was online liegt. Im Vollbild lässt es sich aufs Handy holen und teilen"); t("Album, Ordner oder Ding gedrückt halten", "Umbenennen, teilen, Titelbild wählen"); t("Kleine Pfeile oben beim Bearbeiten", "Rückgängig und Wiederholen"); t("Filmstück gedrückt halten und ziehen", "Reihenfolge ändern"); t("Porträt gedrückt halten", "Unter „Personen & Dinge“ der Person einen Namen geben"); t("Zwei Finger im Raster", "Bilder größer oder kleiner zeigen"); if (!Stil.b) t("Am Goldfaden rechts ziehen", "Schnell durch die Jahre springen"); t("Unten nochmal auf „Galerie“ tippen", "Ganz nach oben springen")
    t("Drehregler ziehen", "Wert ändern"); t("Drehregler antippen", "Zurück auf den Grundwert"); t("Drehregler halten und drehen", "Anderen Regler wählen"); t("Beim Bearbeiten über das Bild wischen", "Links vom Finger das Original, rechts das Ergebnis"); t("Zauberstab (Stern oben beim Bearbeiten)", "Verbessert Licht und Farben mit einem Tipp und rückt schiefe Bilder gerade")
    t("Farbe an vielen Fotos ändern", "Beim Bearbeiten unter „Filter“ einen Look merken, dann Fotos auswählen, „Mehr“, „Look anwenden“"); t("Text im Bild", "Ziehen verschiebt, zwei Finger ändern Größe und Winkel, antippen schreibt um"); t("Collage", "Zwei bis neun Bilder auswählen, dann „Mehr“"); t("Film schneiden", "Videos und Fotos auswählen, dann „Mehr“"); t("Film im Takt", "Reiter „Takt“: goldene Schnitte ziehen, „Takt aussetzen“ lässt ein Stück einen Takt länger laufen"); t("Ein Video in Schnipsel zerlegen", "Bearbeiten, „Kürzen“, „Cuts“; danach Musik und Beat"); t("Bestes Stück auf den Drop", "Stück antippen, Reiter „Takt“, „Auf den Drop legen“"); t("Autoschnitt", "Videos auswählen, „Mehr“: Piks schneidet die besten Stellen auf ein Lied"); t("Beste Momente", "Video öffnen, „Mehr“, „Beste Momente markieren“: Sie kommen beim Autoschnitt sicher in den Film"); t("Videocollage", "Aufnahmen auswählen, „Mehr“: geteiltes Bild oder kleines Fenster, von Hand oder auf den Beat gefüllt"); t("Lieder von Bandcamp", "Bei „Musik wählen“ der Reiter „Bandcamp“: deine Sammlung aus der Mukke-App"); t("Schwarze Ränder füllen", "Im Film unter „Format“: „Andere Aufnahmen“ laufen neben Hochkant-Videos mit"); t("Übergänge und Effekte", "Im Film unter „Effekte“, dort auch Feuer-Look und eigene Vorlagen"); t("Tempo-Rampe", "Im Film „Tempo“, dann zum Beispiel „Schnell, langsam, schnell“"); t("Saubere Aufnahme statt Handyton", "Video öffnen, „Mehr“, „Guter Ton“"); t("Etwas aus dem Bild entfernen", "Bearbeiten, „Zeichnen“, „Entfernen“, dann übermalen"); t("Bild liegt falsch herum", "Im Vollbild „Mehr“, „Drehen ohne Verlust“"); t("Album weitergeben", "Im Menü eines Albums oder Ordners: einzeln oder als ein Paket"); b.zeigen() } }

/** Zwei kleine Vorschauen zum Antippen */
class DesignWahl(c: Context, h: Int, private val tun: (Boolean) -> Unit) : LinearLayout(c) {
    var gewaehlt = Stil.b
    init { setPadding(dp(14), dp(4), dp(14), dp(8)); for (b in listOf(false, true)) addView(Karte(c, b), lin(0, h, 1f).apply { setMargins(dp(6), 0, dp(6), 0) }) }
    private inner class Karte(c: Context, val b: Boolean) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val f = intArrayOf(0xFF6B4A2A.toInt(), 0xFF3A2C20.toInt(), 0xFF8A5C2C.toInt(), 0xFF4A4436.toInt(), 0xFF7A3E1E.toInt(), 0xFF2C2620.toInt(), 0xFF9A7234.toInt(), 0xFF54402C.toInt(), 0xFF3E3A30.toInt())
        init { contentDescription = if (b) "Design Passepartout" else "Design Goldfaden"; setOnClickListener { gewaehlt = b; for (i in 0 until this@DesignWahl.childCount) this@DesignWahl.getChildAt(i).invalidate(); tun(b) } }
        override fun onDraw(c: Canvas) {
            val an = gewaehlt == b; val w = width.toFloat(); val h = height - dpf(34f); p.style = Paint.Style.FILL; p.color = if (b) 0xFF0B0B0B.toInt() else 0xFF000000.toInt(); c.drawRect(0f, 0f, w, h, p); c.save(); c.clipRect(0f, 0f, w, h)
            p.color = Stil.TEXT; p.typeface = if (b) runCatching { android.graphics.Typeface.createFromAsset(context.assets, "schrift/Marcellus.ttf") }.getOrNull() else Stil.schrift(context, 500); p.textSize = dpf(13f); p.textAlign = if (b) Paint.Align.CENTER else Paint.Align.LEFT; c.drawText("Dezember", if (b) w / 2 else dpf(10f), dpf(24f), p)
            if (!b) { val z = (w - dpf(18f)) / 3; for (i in 0 until 12) { p.color = f[i % 9]; val x = (i % 3) * z; val y = dpf(36f) + (i / 3) * z; c.drawRect(x, y, x + z - dpf(1.5f), y + z - dpf(1.5f), p) }; p.color = Stil.GOLD_DUNKEL; c.drawRect(w - dpf(9f), dpf(36f), w - dpf(8f), h, p); p.color = Stil.GOLD; c.drawRoundRect(w - dpf(11f), dpf(44f), w - dpf(6f), dpf(64f), 9f, 9f, p) }
            else { val z = (w - dpf(26f)) / 2; val hs = floatArrayOf(1.3f, .9f, .9f, 1.3f, 1.2f, 1.1f); val y = floatArrayOf(dpf(36f), dpf(36f)); for (i in 0 until 6) { val k = i % 2; val x = dpf(9f) + k * (z + dpf(8f)); val u = y[k] + z * hs[i]; p.style = Paint.Style.FILL; p.color = Stil.RAHMEN; c.drawRect(x, y[k], x + z, u, p); p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = Stil.GOLD_DUNKEL; c.drawRect(x, y[k], x + z, u, p); p.style = Paint.Style.FILL; p.color = f[i]; val r = dpf(5f); c.drawRect(x + r, y[k] + r, x + z - r, u - r, p); y[k] = u + dpf(8f) } }
            c.restore(); p.style = Paint.Style.STROKE; p.strokeWidth = dpf(if (an) 2f else 1f); p.color = if (an) Stil.GOLD else Stil.LINIE; val q = p.strokeWidth / 2; c.drawRect(q, q, w - q, h - q, p); p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = Stil.schrift(context, 500); p.textSize = dpf(15f); p.color = if (an) Stil.GOLD else Stil.MATT; c.drawText(if (b) "Passepartout" else "Goldfaden", w / 2, height - dpf(11f), p)
        }
    }
}
