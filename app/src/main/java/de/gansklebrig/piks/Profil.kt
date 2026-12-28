package de.gansklebrig.piks

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Einstellungsprofil für Filme: `film`, `auto` (Autoschnitt) und `sichern`, nie Aufnahmen, Lied oder Schnitte.
 * Dieselben Schlüssel wie am PC (`pc/ui/profile.js`); beide gleichen sie ab. Schlüssel nur ergänzen, nie umbenennen.
 */
class Profil(val id: String, val name: String, val werte: JSONObject) {
    fun teil(n: String): JSONObject = werte.optJSONObject(n) ?: JSONObject()
    /** Hart und weich sind Grundwerte, dort entscheidet der Autoschnitt je Stück; alles andere ist gewollt und gilt für den ganzen Film */
    val ueberEigen get() = teil("film").optInt("ueber") > Wirkung.WEICH
    val fxEigen get() = teil("film").optInt("fx") != 0
    fun text(): String { val f = teil("film"); val a = teil("auto"); val s = teil("sichern"); return listOfNotNull(FORMATE[f.optInt("format", -1)], STILE.getOrNull(a.optInt("stil", -1)), if (a.optBoolean("ganz")) "ganzes Lied" else a.optInt("sekunden").takeIf { it > 0 }?.let { dauer(it * 1000L) }, Farbe.FILTER.getOrNull(f.optInt("filter"))?.first?.takeIf { f.optInt("filter") > 0 }, if (f.optDouble("feuer", 0.0) > 0) "Feuer-Look" else null, if (f.optInt("balken") == 2 && !f.optBoolean("fuellen")) "Ränder als Collage" else null, s.optInt("kante").takeIf { it > 0 }?.let { SpeicherWahl.name(it, f.optInt("format")) }).joinToString(", ") }
    /** Weicht [jetzt] ab? Was der Autoschnitt selbst setzt, zählt nicht, ebenso wenig, was nur eine Seite kennt. */
    fun geaendert(jetzt: JSONObject): Boolean { for (t in TEILE) { val a = teil(t); val b = jetzt.optJSONObject(t) ?: continue; for (k in b.keys()) { if (k in LOSE || !a.has(k) || (k == "sekunden" && a.optBoolean("ganz") && b.optBoolean("ganz"))) continue; val x = a.get(k); val y = b.get(k); if (if (x is Number && y is Number) Math.abs(x.toDouble() - y.toDouble()) > .006 else x.toString() != y.toString()) return true } }; return false }
    companion object { val TEILE = listOf("film", "auto", "sichern"); private val LOSE = setOf("ueber", "fx", "fxWo", "kraft", "imTakt", "look", "hand", "folge", "stueckLaut", "jede"); private val FORMATE = mapOf(0 to "16:9", 1 to "9:16", 2 to "1:1", 3 to "4:5", 4 to "4:3", 5 to "21:9"); private val STILE = listOf("ruhig", "treibend", "wild") }
}

/** Alle Profile. Jedes trägt den Zeitpunkt seiner letzten Änderung, beim Abgleich gewinnt das jüngere; Gelöschte bleiben als Vermerk, sonst kämen sie vom PC zurück. */
object Profile {
    const val HOECHSTENS = 200
    private fun roh(c: Context): List<JSONObject> = runCatching { val a = JSONArray(Einst.p(c).getString("profile", "[]")); (0 until a.length()).map { a.getJSONObject(it) } }.getOrDefault(emptyList())
    private fun schreib(c: Context, l: List<JSONObject>) { Einst.p(c).edit().putString("profile", JSONArray(l).toString()).apply(); Verbund.geaendert() }
    fun alle(c: Context) = roh(c).filter { !it.optBoolean("weg") }.map { Profil(it.getString("id"), it.optString("name", "Profil"), it) }.sortedBy { it.name.lowercase() }
    fun von(c: Context, id: String) = if (id.isEmpty()) null else alle(c).firstOrNull { it.id == id }
    /** Das Profil, mit dem jeder neue Film beginnt; gilt nur auf diesem Gerät */
    fun neu(c: Context) = von(c, Einst.p(c).getString("profil_neu", "")!!)
    fun neuSetzen(c: Context, id: String) = Einst.p(c).edit().putString("profil_neu", id).apply()
    /** [werte] ergänzt, was schon da ist: Angaben, die nur der PC kennt, bleiben erhalten */
    @Synchronized fun setze(c: Context, id: String?, name: String, werte: JSONObject? = null): String { val l = roh(c); val alt = l.firstOrNull { it.getString("id") == id }; val j = JSONObject(alt?.toString() ?: "{}"); val n = id ?: Draht.zufall(8)
        j.put("id", n).put("name", name.trim().take(60).ifEmpty { "Profil" }).put("zeit", maxOf(System.currentTimeMillis(), (alt?.optLong("zeit") ?: 0) + 1)); j.remove("weg")
        if (werte != null) for (t in Profil.TEILE) { val q = werte.optJSONObject(t) ?: continue; val z = j.optJSONObject(t) ?: JSONObject().also { j.put(t, it) }; for (k in q.keys()) z.put(k, q.get(k)) }
        schreib(c, l.filter { it.getString("id") != n } + j); return n }
    @Synchronized fun weg(c: Context, id: String) { val l = roh(c); val alt = l.firstOrNull { it.getString("id") == id } ?: return; schreib(c, l - alt + JSONObject().put("id", id).put("weg", true).put("zeit", maxOf(System.currentTimeMillis(), alt.optLong("zeit") + 1))) }
    fun fuerPc(c: Context) = JSONArray(roh(c))
    /** Vom PC: er hat schon geprüft, dass seine jünger sind */
    @Synchronized fun nimm(c: Context, a: JSONArray) { val neu = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("id").length in 1..40 }; if (neu.isEmpty()) return; val ids = neu.map { it.getString("id") }.toSet(); schreib(c, roh(c).filter { it.getString("id") !in ids } + neu) }
}
