package de.gansklebrig.piks

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import java.util.Calendar

/** Bilder vom selben Tag in früheren Jahren. Gibt es keine, zählen drei Tage davor und danach. */
object Rueckblick {
    const val AKTION = "de.gansklebrig.piks.RUECKBLICK"
    class Jahr(val titel: String, val kurz: String, val bilder: List<Medium>)
    /** Erinnerungen, keine Weiterleitungen: ohne Bildschirmfotos, Messenger und Downloads */
    private fun zaehlt(m: Medium): Boolean { val p = m.pfad.lowercase(); return !Aufraeumen.screenshot(m) && !m.gif && m.name != "?" && listOf("whatsapp", "telegram", "signal", "download").none { it in p } }
    fun jahre(l: List<Medium> = Sicht.galerie(Lager.ctx), jetzt: Long = System.currentTimeMillis()): List<Jahr> {
        val m = l.filter(::zaehlt); if (m.isEmpty()) return emptyList(); val o = ArrayList<Jahr>(); val heuer = Tag.jahr(jetzt)
        for (n in 1..(heuer - Tag.jahr(m.last().datum)).coerceAtMost(60)) {
            val c = Calendar.getInstance().apply { timeInMillis = jetzt; add(Calendar.YEAR, -n); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            fun zeit(v: Int, b: Int): List<Medium> { val x = c.clone() as Calendar; x.add(Calendar.DAY_OF_YEAR, v); val y = c.clone() as Calendar; y.add(Calendar.DAY_OF_YEAR, b); return m.filter { it.datum >= x.timeInMillis && it.datum < y.timeInMillis } }
            val vor = if (n == 1) "vor einem Jahr" else "vor $n Jahren"; val genau = zeit(0, 1); val b = genau.ifEmpty { zeit(-3, 4) }
            if (b.isNotEmpty()) o += Jahr((if (genau.isNotEmpty()) "Heute " else "Um diese Zeit ") + vor, vor.replaceFirstChar { it.uppercase() }, b)
        }
        return o
    }
    fun bestes(j: Jahr) = j.bilder.firstOrNull { it.id in Lager.fav } ?: j.bilder.firstOrNull { it.art == BILD } ?: j.bilder[0]
    fun oeffnen(a: MainActivity, j: Jahr) { val ids = j.bilder.map { it.id }; a.schichtAuf(RasterSeite(a, j.titel, { ids.mapNotNull { Lager.nachId[it] } })) }

    /** Schmale Leiste über der Galerie, höchstens einmal am Tag; Kreuz oder Öffnen räumt sie bis morgen weg. */
    fun leiste(c: Context, platz: FrameLayout) {
        val heute = Tag.schluessel(System.currentTimeMillis(), false)
        if (!Einst.an(c, "rueckblick", true) || Einst.p(c).getInt("rueck_weg", 0) == heute) { platz.removeAllViews(); platz.tag = null; return }
        Lager.io.execute { val j = runCatching { jahre() }.getOrDefault(emptyList()).firstOrNull { it.titel.startsWith("Heute") }; haupt.post {
            val k = j?.let { "$heute/${it.titel}/${it.bilder.size}/${bestes(it).id}" }; if (platz.tag == k) return@post; platz.tag = k; platz.removeAllViews(); if (j == null) return@post
            fun weg() { Einst.p(c).edit().putInt("rueck_weg", heute).apply(); platz.removeAllViews(); platz.tag = null }
            platz.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(4), dp(4), dp(8)); background = welle(); contentDescription = "Rückblick: ${j.titel}"
                addView(Bildchen(c, bestes(j)), lin(dp(44), dp(44)).apply { marginEnd = dp(14) }); addView(c.spalte().apply { addView(c.text(j.titel, 16f, Stil.TEXT, 500)); addView(c.text(if (j.bilder.size == 1) "1 Bild" else "${zahl(j.bilder.size)} Bilder", 13f, Stil.MATT)) }, lin(0, INHALT, 1f))
                addView(c.symbol(R.drawable.ic_zu, "Rückblick für heute ausblenden") { weg() }); setOnClickListener { oeffnen(c.act, j); weg() } }) } }
    }
}

/** Startbildschirm: jeden Tag ein Bild aus früheren Jahren. */
class RueckblickWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, w: AppWidgetManager, ids: IntArray) {
        val p = goAsync()
        Thread { try { for (i in ids) w.updateAppWidget(i, runCatching { bauen(c.applicationContext) }.onFailure { android.util.Log.w("piks", "Widget", it) }.getOrElse { leer(c) }) } finally { p.finish() } }.start()
    }
    private fun ziel(c: Context, id: Long) = PendingIntent.getActivity(c, 7, Intent(c, MainActivity::class.java).setAction(Rueckblick.AKTION).putExtra("bild", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun leer(c: Context) = RemoteViews(c.packageName, R.layout.widget).apply { setTextViewText(R.id.w_text, "Öffne Piks einmal, dann erscheint hier ein Rückblick"); setOnClickPendingIntent(R.id.w_alles, ziel(c, 0)) }
    private fun bauen(c: Context): RemoteViews {
        Lager.start(c); val l = if (Lager.geladen) Sicht.galerie(c) else Sicht.filtern(runCatching { Lager.abfragen(false) }.getOrDefault(emptyList()).filter { it.art != AUDIO }, Sicht.ohne(c))
        val fav = HashSet<Long>(); Lager.db.rawQuery("SELECT id FROM fav", null).use { while (it.moveToNext()) fav += it.getLong(0) }
        val tag = Tag.schluessel(System.currentTimeMillis(), false); val j = Rueckblick.jahre(l); val g = j.filter { it.titel.startsWith("Heute") }.ifEmpty { j }.let { if (it.isEmpty()) null else it[tag % it.size] }
        val bilder = l.filter { it.art == BILD && !Aufraeumen.screenshot(it) }; val ersatz = bilder.filter { it.id in fav }.ifEmpty { bilder }
        val m = g?.let { x -> x.bilder.firstOrNull { it.id in fav } ?: x.bilder[tag % x.bilder.size] } ?: ersatz.let { if (it.isEmpty()) null else it[(tag * 7919L % it.size).toInt()] } ?: return leer(c)
        val b = Vorschau.lesen(m, 800)?.let { x -> val y = if (x.config != Bitmap.Config.ARGB_8888) x.copy(Bitmap.Config.ARGB_8888, false) else x; val f = 800f / maxOf(y.width, y.height); if (f < 1) Bitmap.createScaledBitmap(y, (y.width * f).toInt(), (y.height * f).toInt(), true) else y } ?: return leer(c)
        return RemoteViews(c.packageName, R.layout.widget).apply { setImageViewBitmap(R.id.w_bild, b); setTextViewText(R.id.w_text, g?.titel ?: Tag.tagLang(m.datum)); setOnClickPendingIntent(R.id.w_alles, ziel(c, m.id)) }
    }
    companion object {
        fun auffrischen(c: Context) { val w = AppWidgetManager.getInstance(c) ?: return; val ids = w.getAppWidgetIds(ComponentName(c, RueckblickWidget::class.java)); if (ids.isNotEmpty()) c.sendBroadcast(Intent(c, RueckblickWidget::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)) }
        fun anheften(a: MainActivity) { val w = AppWidgetManager.getInstance(a); if (w == null || !w.isRequestPinAppWidgetSupported || !w.requestPinAppWidget(ComponentName(a, RueckblickWidget::class.java), null, null)) Meldung.zeigen(a, "Drück lange auf eine freie Stelle am Startbildschirm, wähle „Widgets“ und dann Piks.", ms = 8000) }
    }
}
