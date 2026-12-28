package de.gansklebrig.piks

import android.content.ContentValues
import org.json.JSONArray
import org.json.JSONObject

/** Ein gemerkter Look: Licht, Farbe und Filter unter eigenem Namen, für ein Bild oder viele auf einmal. */
class Look(val id: Long, val name: String, val farbe: Farbe)

object Looks {
    private fun feld(f: FloatArray) = JSONArray(f.map { it.toDouble() })
    fun text(f: Farbe) = JSONObject().put("l", feld(f.licht)).put("t", feld(f.ton)).put("e", feld(f.einzel)).put("f", f.filter).toString()
    fun lies(t: String) = Farbe().also { f -> val j = JSONObject(t); f.filter = j.optInt("f").coerceIn(0, Farbe.FILTER.size - 1); for ((n, z) in listOf("l" to f.licht, "t" to f.ton, "e" to f.einzel)) j.optJSONArray(n)?.let { for (i in z.indices) z[i] = it.optDouble(i, 0.0).toFloat() } }
    fun alle(): List<Look> { val o = ArrayList<Look>(); Lager.db.rawQuery("SELECT id, name, werte FROM look ORDER BY id DESC", null).use { while (it.moveToNext()) { val t = it.getString(2); runCatching { lies(t) }.onSuccess { f -> o += Look(it.getLong(0), it.getString(1), f) } } }; return o }
    fun merken(name: String, f: Farbe) { Lager.db.insert("look", null, ContentValues().apply { put("name", name); put("werte", text(f)) }) }
    fun umbenennen(id: Long, n: String) = Lager.db.execSQL("UPDATE look SET name=? WHERE id=?", arrayOf<Any>(n, id))
    fun weg(id: Long) = Lager.db.execSQL("DELETE FROM look WHERE id=?", arrayOf<Any>(id))

    /** Auswahl zeigen und den Look auf alle Bilder rechnen; Zuschnitt und Gemaltes der einzelnen Bilder bleiben. */
    fun anwenden(a: MainActivity, l: List<Medium>, danach: () -> Unit) {
        val b = l.filter { it.art == BILD && !it.gif }; if (b.isEmpty()) { Meldung.zeigen(a, "Looks gibt es nur für Fotos. Videos färbst du einzeln beim Bearbeiten."); return }
        Lager.io.execute { val eigene = alle(); haupt.post {
            val bl = Blatt(a).titel(if (b.size == 1) "Look anwenden" else "Look auf ${zahl(b.size)} Fotos anwenden", if (eigene.isEmpty()) "Eigene Looks legst du beim Bearbeiten unter „Filter“ an. Die Originale bleiben erhalten." else "Die Originale bleiben erhalten.")
            eigene.forEach { x -> bl.zeile(R.drawable.ic_auto, x.name) { rechnen(a, b, x.farbe, danach) } }
            Farbe.FILTER.forEachIndexed { i, x -> if (i > 0) bl.zeile(R.drawable.ic_filter, x.first) { rechnen(a, b, Farbe().apply { filter = i }, danach) } }
            bl.zeigen() } }
    }
    @Volatile private var laeuft = false
    private fun rechnen(a: MainActivity, l: List<Medium>, f: Farbe, danach: () -> Unit) {
        if (laeuft) { Meldung.zeigen(a, "Es läuft schon ein Look. Einen Moment noch."); return }
        val pf = if (l.any { it.geheim }) try { Tresor.pfand() } catch (e: Arbeit.Grund) { Meldung.zeigen(a, e.message!!); return } else null   // der Tresor darf sich inzwischen schließen
        laeuft = true; var ab = false; danach()
        fun stand(n: Int) = haupt.post { if (!a.isDestroyed && !ab) Meldung.zeigen(a, "Look: ${zahl(n)} von ${zahl(l.size)}", "Stopp", 120000) { ab = true } }
        stand(0)
        Thread {
            var gut = 0; var schlecht = 0; val ids = ArrayList<Long>(); val lf = Rechnet.an("Look wird angewendet")
            for ((i, m) in l.withIndex()) { if (ab) break
                runCatching { val r = Rezept(); if (Lager.original.containsKey(m.id)) Lager.rezept(m.id)?.let { r.lies(it) }; r.farbe.nimm(f); Fotos.schreiben(a.applicationContext, m, r) }.onSuccess { gut++; ids += it }.onFailure { schlecht++; android.util.Log.w("piks", "Look", it) }; lf.stand((i + 1f) / l.size); if (i + 1 < l.size) stand(i + 1) }
            lf.ende(); laeuft = false; pf?.close(); Lager.laden(); haupt.post { if (!a.isDestroyed) if (pf != null) Meldung.zeigen(a, (if (gut == 1) "1 Foto liegt" else "${zahl(gut)} Fotos liegen") + " mit dem Look im Tresor" + if (schlecht > 0) ", $schlecht ging nicht" else "") else Fertig.zeigen(a, (if (gut == 1) "1 Foto fertig" else "${zahl(gut)} Fotos fertig") + (if (schlecht > 0) ", $schlecht ging nicht" else "") + (if (ab) " (gestoppt)" else ""), ids) }
        }.start()
    }
}
