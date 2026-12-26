package de.gansklebrig.piks

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Android kann alle Bilder neu nummerieren, etwa nach einem großen Systemupdate. Favoriten, Alben, Namen und angefangene Filme hingen dann an falschen Bildern.
 * Darum merkt sich Piks zu jeder Nummer Ordner, Name und Größe und zieht alles um, sobald Android eine neue Zählung meldet. Nur aus [Lager.io].
 */
object Spuren {
    private const val WEIT = 1_000_000_000_000_000L; private const val MERKER = "medien_zaehlung"
    /** Tabelle und Spalte, in der eine Bildnummer steht */
    private val WO = listOf("fav" to "id", "albumbild" to "medium", "bearb" to "kopie", "bearb" to "orig", "titel" to "medium", "moment" to "medium",
        "analyse" to "id", "gesicht" to "medium", "wolke" to "id", "datum" to "id", "guete" to "id")
    private var da: HashMap<Long, String>? = null
    private fun spur(m: Medium) = "${m.pfad}/${m.name}|${m.groesse}"
    private fun alles(c: Context) = (if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO) else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)).all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Nach jedem Einlesen. true = es wurde umgezogen, Gemerktes muss neu gelesen werden */
    fun pruefen(c: Context, l: List<Medium>): Boolean {
        val b = l.filter { it.art != AUDIO }; if (b.isEmpty() || !alles(c)) return false; val db = Lager.db
        val alt = da ?: HashMap<Long, String>().also { h -> db.rawQuery("SELECT id, s FROM spur", null).use { while (it.moveToNext()) h[it.getLong(0)] = it.getString(1) }; da = h }
        val jetzt = runCatching { MediaStore.getVersion(c) }.getOrNull() ?: return false; val p = Einst.p(c); val vorher = p.getString(MERKER, null); var um = false
        if (vorher != null && vorher != jetzt && alt.isNotEmpty()) um = umziehen(b, alt)
        val neu = b.filter { alt[it.id] != spur(it) }; if (neu.isNotEmpty()) Lager.tat { val s = db.compileStatement("INSERT OR REPLACE INTO spur VALUES(?,?)"); for (m in neu) { val t = spur(m); alt[m.id] = t; s.bindLong(1, m.id); s.bindString(2, t); s.executeInsert() } }
        if (vorher != jetzt) p.edit().putString(MERKER, jetzt).apply(); return um
    }
    private fun umziehen(l: List<Medium>, alt: HashMap<Long, String>): Boolean {
        val hier = HashMap<String, Long>(l.size * 2); val jetzt = HashMap<Long, String>(l.size * 2); for (m in l) { val s = spur(m); hier[s] = m.id; jetzt[m.id] = s }
        val noch = alt.values.count { it in hier }; val gleich = alt.count { (id, s) -> jetzt[id] == s }
        if (noch == 0 || gleich >= noch * .9) return false   // Zählung ist dieselbe geblieben, oder es ist gar nichts wiederzuerkennen
        val zu = HashMap<Long, Long>(); for ((id, s) in alt) hier[s]?.let { zu[id] = it }; android.util.Log.i("piks", "Neue Zählung: ${zu.size} von ${alt.size} Bildern wiedergefunden"); val db = Lager.db
        Lager.tat {
            db.execSQL("CREATE TEMP TABLE IF NOT EXISTS umzug(a INTEGER PRIMARY KEY, n INTEGER)"); db.execSQL("DELETE FROM umzug"); db.compileStatement("INSERT INTO umzug VALUES(?,?)").let { s -> for ((a, n) in zu) { s.bindLong(1, a); s.bindLong(2, n); s.executeInsert() } }
            // erst weit weg schieben, dann auf die neue Nummer: sonst stießen alte und neue Nummern zusammen
            for ((t, s) in WO) { db.execSQL("UPDATE $t SET $s=$s+$WEIT WHERE $s>0 AND $s IN (SELECT a FROM umzug)"); db.execSQL("DELETE FROM $t WHERE $s>0 AND $s<$WEIT")
                db.execSQL("UPDATE OR IGNORE $t SET $s=(SELECT n FROM umzug WHERE a=$t.$s-$WEIT) WHERE $s>=$WEIT"); db.execSQL("DELETE FROM $t WHERE $s>=$WEIT") }
            db.execSQL("DROP TABLE umzug"); db.execSQL("DELETE FROM spur")
            for (e in Entwuerfe.alle()) runCatching { val j = JSONObject(e.plan); plan(j, zu); db.execSQL("UPDATE film SET plan=? WHERE id=?", arrayOf<Any>(j.toString(), e.id)) }.onFailure { android.util.Log.w("piks", "Entwurf beim Umzug", it) }
        }
        alt.clear(); return true
    }
    /** Bildnummern in einem angefangenen Film ([FilmPlan.json], [FeldPlan.json]) austauschen */
    internal fun plan(j: JSONObject, zu: Map<Long, Long>) {
        fun um(o: JSONObject, k: String) { if (o.has(k)) zu[o.optLong(k)]?.let { o.put(k, it) } }
        um(j, "mu"); j.optJSONArray("c")?.let { a -> for (i in 0 until a.length()) { val k = a.getJSONObject(i); um(k, "id"); k.optJSONObject("k")?.let { um(it, "u") } } }
        j.optJSONArray("aq")?.let { a -> for (i in 0 until a.length()) { val q = a.getJSONArray(i); zu[q.getLong(0)]?.let { q.put(0, it) } } }
        j.optJSONObject("af")?.let { o -> val n = JSONObject(); for (k in o.keys()) n.put((zu[k.toLongOrNull() ?: 0L] ?: k).toString(), o.get(k)); j.put("af", n) }
        (j.opt("p") as? JSONArray)?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { plan(it, zu) } }
    }
}
