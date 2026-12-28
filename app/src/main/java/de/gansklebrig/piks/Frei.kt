package de.gansklebrig.piks

/**
 * Online-Freigabe je Bild: Was sie nicht hat, lädt Piks nie nach OneDrive hoch. Aus ist sie von selbst bei allem, was aus dem Tresor kommt oder für sich bleibt ([Sicht]);
 * von Hand lässt sie sich für jedes Bild umstellen (Tabelle `frei`). Eine bearbeitete Kopie richtet sich nach ihrem Original.
 * Die Sicherung des Tresors ist davon nicht berührt: Sie ist verschlüsselt und wird dort eigens eingeschaltet.
 */
object Frei {
    @Volatile private var werte: Map<Long, Boolean>? = null
    private fun werte(): Map<Long, Boolean> = werte ?: HashMap<Long, Boolean>().also { h -> Lager.db.rawQuery("SELECT id, an FROM frei", null).use { while (it.moveToNext()) h[it.getLong(0)] = it.getInt(1) != 0 }; werte = h }
    /** Im Zweifel nein: Nicht hochladen lässt sich nachholen, Hochgeladenes nicht zurücknehmen */
    fun an(m: Medium): Boolean { val w = werte(); val o = Lager.original[m.id]; return w[m.id] ?: o?.let { w[it] } ?: (Sicht.versteckt.let { m.id !in it && (o == null || o !in it) }) }
    fun setze(ids: Collection<Long>, an: Boolean) { Lager.tat { for (i in ids) Lager.db.execSQL("INSERT OR REPLACE INTO frei VALUES(?,?)", arrayOf<Any>(i, if (an) 1 else 0)) }; vergessen() }
    fun vergessen() { werte = null }
    /** Menüzeile für eines oder mehrere Bilder */
    fun zeile(b: Blatt, a: MainActivity, l: List<Medium>, danach: () -> Unit = {}) { if (l.isEmpty() || l.any { it.id <= 0 || it.datei != null }) return; val alle = l.all { an(it) }; val wort = if (l.size == 1) "dieses Bild" else "diese Bilder"
        b.zeile(R.drawable.ic_wolke, if (alle) "Online-Freigabe ausschalten" else "Online-Freigabe einschalten", if (alle) "Piks lädt $wort dann nie nach OneDrive hoch" else "Gerade gesperrt, Piks lädt $wort nicht nach OneDrive hoch") {
            val vorher = l.associate { it.id to werte()[it.id] }; setze(l.map { it.id }, !alle); Lager.neu(); danach()
            Meldung.zeigen(a, (if (l.size == 1) "Online-Freigabe " else "Online-Freigabe für ${zahl(l.size)} Dateien ") + if (alle) "ausgeschaltet." + (if (l.any { Wolke.stand(it) == true }) " Was schon in OneDrive liegt, bleibt dort." else "") else "eingeschaltet.", "Rückgängig", 7000) {
                Lager.tat { for ((i, v) in vorher) if (v == null) Lager.db.execSQL("DELETE FROM frei WHERE id=?", arrayOf<Any>(i)) else Lager.db.execSQL("INSERT OR REPLACE INTO frei VALUES(?,?)", arrayOf<Any>(i, if (v) 1 else 0)) }; vergessen(); Lager.neu() } } }
}
