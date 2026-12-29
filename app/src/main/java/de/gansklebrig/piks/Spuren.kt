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
    const val WEIT = 1_000_000_000_000_000L; private const val MERKER = "medien_zaehlung"
    /** Tabelle und Spalte, in der eine Bildnummer steht */
    private val WO = listOf("fav" to "id", "albumbild" to "medium", "bearb" to "kopie", "bearb" to "orig", "titel" to "medium", "moment" to "medium",
        "analyse" to "id", "gesicht" to "medium", "wolke" to "id", "datum" to "id", "guete" to "id", "frei" to "id")
    private var da: HashMap<Long, String>? = null
    private fun spur(m: Medium) = "${m.pfad}/${m.name}|${m.groesse}"
    private fun alles(c: Context) = (if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO) else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)).all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /**
     * Nach jedem Einlesen. true = es wurde umgezogen, Gemerktes muss neu gelesen werden.
     * Android liest nach einer neuen Zählung oft minutenlang ein, und eine Speicherkarte kann fehlen. Darum wird nie etwas gelöscht: Was noch nicht wieder da ist,
     * wartet unter seiner alten Nummer plus [WEIT] (dort stört es niemanden) und zieht um, sobald das Bild wieder auftaucht.
     */
    fun pruefen(c: Context, l: List<Medium>): Boolean {
        val b = l.filter { it.id > 0 }; if (b.none { it.art != AUDIO } || !alles(c)) return false; val db = Lager.db
        val alt = da ?: HashMap<Long, String>().also { h -> db.rawQuery("SELECT id, s FROM spur", null).use { while (it.moveToNext()) h[it.getLong(0)] = it.getString(1) }; da = h }
        val jetzt = runCatching { MediaStore.getVersion(c) }.getOrNull() ?: return false; val p = Einst.p(c); val vorher = p.getString(MERKER, null); var um = false
        if (vorher != null && vorher != jetzt && alt.isNotEmpty()) {
            val hier = HashSet<String>(b.size * 2); val nr = HashMap<Long, String>(b.size * 2); for (m in b) { val s = spur(m); hier += s; nr[m.id] = s }
            val noch = alt.values.count { it in hier }; if (noch == 0) return false   // noch nichts Bekanntes eingelesen: abwarten, nichts merken
            if (alt.count { (id, s) -> nr[id] == s } < noch * .9) { umziehen(b, alt, true); um = true }   // sonst ist die Zählung dieselbe geblieben
        } else if (alt.keys.any { it >= WEIT }) { val hier = b.mapTo(HashSet()) { spur(it) }; if (alt.any { (id, s) -> id >= WEIT && s in hier }) { umziehen(b, alt, false); return true } }   // der Rest beim nächsten Einlesen, das gleich folgt
        val neu = b.filter { alt[it.id] != spur(it) }; if (neu.isNotEmpty()) Lager.tat { val s = db.compileStatement("INSERT OR REPLACE INTO spur VALUES(?,?)"); for (m in neu) { val t = spur(m); alt[m.id] = t; s.bindLong(1, m.id); s.bindString(2, t); s.executeInsert() } }
        if (vorher != jetzt) p.edit().putString(MERKER, jetzt).apply(); return um
    }
    /** [alle]: neue Zählung, alles Bisherige geht zuerst in die Warteschlange */
    private fun umziehen(l: List<Medium>, alt: HashMap<Long, String>, alle: Boolean) {
        val hier = HashMap<String, Long>(l.size * 2); for (m in l) hier[spur(m)] = m.id; val db = Lager.db
        val wartet = HashMap<Long, String>(); for ((id, s) in alt) if (id >= WEIT) wartet[id - WEIT] = s; if (alle) for ((id, s) in alt) if (id < WEIT) wartet[id] = s
        val zu = HashMap<Long, Long>(); for ((id, s) in wartet) hier[s]?.let { zu[id] = it }; android.util.Log.i("piks", "Neue Zählung: ${zu.size} von ${wartet.size} Bildern wiedergefunden")
        Lager.tat {
            db.execSQL("CREATE TEMP TABLE IF NOT EXISTS umzug(a INTEGER PRIMARY KEY, n INTEGER)"); db.execSQL("DELETE FROM umzug"); db.compileStatement("INSERT INTO umzug VALUES(?,?)").let { s -> for ((a, n) in zu) { s.bindLong(1, a); s.bindLong(2, n); s.executeInsert() } }
            for ((t, s) in WO) { if (alle) db.execSQL("UPDATE OR REPLACE $t SET $s=$s+$WEIT WHERE $s>0 AND $s<$WEIT")   // erst weit weg schieben, sonst stießen alte und neue Nummern zusammen
                db.execSQL("UPDATE OR IGNORE $t SET $s=(SELECT n FROM umzug WHERE a=$t.$s-$WEIT) WHERE $s>=$WEIT AND $s-$WEIT IN (SELECT a FROM umzug)"); db.execSQL("DELETE FROM $t WHERE $s>=$WEIT AND $s-$WEIT IN (SELECT a FROM umzug)") }
            db.execSQL("DELETE FROM umzug"); if (alle) { db.execSQL("DELETE FROM spur WHERE id<$WEIT") }
            val s = db.compileStatement("INSERT OR REPLACE INTO spur VALUES(?,?)"); for ((a, w) in wartet) if (a !in zu) { s.bindLong(1, a + WEIT); s.bindString(2, w); s.executeInsert() }; for (a in zu.keys) db.execSQL("DELETE FROM spur WHERE id=?", arrayOf<Any>(a + WEIT))
            val nummer = { id: Long -> if (id >= WEIT) zu[id - WEIT] ?: id else if (alle && id > 0) zu[id] ?: (id + WEIT) else id }
            for (e in Entwuerfe.alle()) runCatching { val j = JSONObject(e.plan); plan(j, nummer); db.execSQL("UPDATE film SET plan=? WHERE id=?", arrayOf<Any>(j.toString(), e.id)) }.onFailure { android.util.Log.w("piks", "Entwurf beim Umzug", it) }
        }
        Frei.vergessen(); alt.clear(); for ((a, w) in wartet) if (a !in zu) alt[a + WEIT] = w; if (!alle) da = null
    }
    /** Bildnummern in einem angefangenen Film ([FilmPlan.json], [FeldPlan.json]) austauschen */
    /** Im Tresor soll auch hier nichts mehr an das Bild erinnern */
    fun vergessen(ids: List<Long>) { Lager.tat { for (i in ids) { da?.remove(i); for ((t, s) in WO + ("spur" to "id")) Lager.db.execSQL("DELETE FROM $t WHERE $s=?", arrayOf<Any>(i)) } }; Titelbild.vergessen(); Frei.vergessen() }
    /** Ein einzelnes Bild hat eine neue Nummer bekommen (verschoben oder neu bearbeitet): Titelbild, Momente und angefangene Filme ziehen mit */
    fun eins(alt: Long, neu: Long) {
        Lager.tat {
            for ((t, s) in listOf("titel" to "medium", "moment" to "medium", "frei" to "id")) Lager.db.execSQL("UPDATE OR IGNORE $t SET $s=? WHERE $s=?", arrayOf<Any>(neu, alt))
            for (e in Entwuerfe.alle()) if (e.plan.contains(alt.toString())) runCatching { val j = JSONObject(e.plan); plan(j) { if (it == alt) neu else it }; Lager.db.execSQL("UPDATE film SET plan=? WHERE id=?", arrayOf<Any>(j.toString(), e.id)) }.onFailure { android.util.Log.w("piks", "Entwurf nachziehen", it) }
        }
        Momente.vergessen(); Titelbild.vergessen(); Frei.vergessen()
    }
    internal fun plan(j: JSONObject, zu: (Long) -> Long) {
        fun um(o: JSONObject, k: String) { if (o.has(k)) { val a = o.optLong(k); val n = zu(a); if (n != a) o.put(k, n) } }
        um(j, "mu"); j.optJSONArray("tb")?.let { a -> for (i in 0 until a.length()) um(a.getJSONObject(i), "id") }; j.optJSONArray("c")?.let { a -> for (i in 0 until a.length()) { val k = a.getJSONObject(i); um(k, "id"); k.optJSONObject("k")?.let { um(it, "u") } } }
        j.optJSONArray("aq")?.let { a -> for (i in 0 until a.length()) { val q = a.getJSONArray(i); q.put(0, zu(q.getLong(0))) } }
        j.optJSONObject("af")?.let { o -> val n = JSONObject(); for (k in o.keys()) n.put((k.toLongOrNull()?.let(zu) ?: k).toString(), o.get(k)); j.put("af", n) }
        (j.opt("p") as? JSONArray)?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { plan(it, zu) } }
    }
}
