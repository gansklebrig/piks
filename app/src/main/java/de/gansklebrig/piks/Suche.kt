package de.gansklebrig.piks

import java.util.Calendar

/** Suche in ganz normaler Sprache: „Hund Juli 2025“, „Videos aus WhatsApp“, „Rechnung“ (Text im Bild). */
object Suche {
    private val FUELL = setOf("am", "im", "in", "mit", "von", "vom", "aus", "alle", "alles", "der", "die", "das", "den", "dem", "und", "bild", "bilder", "foto", "fotos", "ein", "eine", "auf", "bei", "vor", "nach", "letzten", "letzte", "letztes", "letzter", "zeige", "mir", "meine", "meinen")
    private val MONATE = listOf("januar", "februar", "märz", "april", "mai", "juni", "juli", "august", "september", "oktober", "november", "dezember")
    private val WOCHE = mapOf("montag" to 2, "dienstag" to 3, "mittwoch" to 4, "donnerstag" to 5, "freitag" to 6, "samstag" to 7, "sonntag" to 1)

    class Plan(val zeit: List<LongRange>, val monat: Int, val monate: IntRange?, val wochentag: Int, val art: String?, val fav: Boolean, val worte: List<String>, val text: String)

    fun norm(s: String): String = s.lowercase().replace("ß", "ss").replace("ae", "ä").replace("oe", "ö").replace("ue", "ü").replace('_', ' ')

    private fun tag(j: Int, m: Int, t: Int) = Calendar.getInstance().apply { clear(); set(j, m, t) }.timeInMillis
    private fun jahrVon(j: Int) = tag(j, 0, 1) until tag(j + 1, 0, 1)

    fun plan(q: String, jetzt: Long = System.currentTimeMillis()): Plan {
        var t = q.lowercase().trim(); val zeit = ArrayList<LongRange>(); var monat = -1; var monate: IntRange? = null; var wt = 0; var art: String? = null; var fav = false; val worte = ArrayList<String>()
        val c = Calendar.getInstance().apply { timeInMillis = jetzt }; val j = c.get(Calendar.YEAR); val m = c.get(Calendar.MONTH); val d = c.get(Calendar.DAY_OF_MONTH)
        fun nimm(r: Regex, f: (MatchResult) -> Unit) { val x = r.find(t); if (x != null) { f(x); t = t.removeRange(x.range) + " " } }
        nimm(Regex("""\b(\d{1,2})\.(\d{1,2})\.(\d{4}|\d{2})\b""")) { x -> val (a, b, e) = x.destructured; val y = e.toInt().let { if (it < 100) 2000 + it else it }; zeit += tag(y, b.toInt() - 1, a.toInt()) until tag(y, b.toInt() - 1, a.toInt() + 1) }
        nimm(Regex("""\b(\d{1,2})\. ?(${MONATE.joinToString("|")})( (\d{4}))?""")) { x -> val y = x.groupValues[4].toIntOrNull(); val mo = MONATE.indexOf(x.groupValues[2]); val a = x.groupValues[1].toInt()
            if (y != null) zeit += tag(y, mo, a) until tag(y, mo, a + 1) else { var e = tag(j, mo, a); if (e > jetzt) e = tag(j - 1, mo, a); val z = Calendar.getInstance().apply { timeInMillis = e }.get(Calendar.YEAR); zeit += e until tag(z, mo, a + 1) } }
        nimm(Regex("""\bletzte woche\b""")) { zeit += tag(j, m, d - 7)..jetzt }
        nimm(Regex("""\bletzten monat\b|\bletzter monat\b""")) { zeit += tag(j, m - 1, 1) until tag(j, m, 1) }
        nimm(Regex("""\bletztes jahr\b""")) { zeit += jahrVon(j - 1) }
        nimm(Regex("""\bdieses jahr\b""")) { zeit += jahrVon(j) }
        nimm(Regex("""\bdiese woche\b""")) { zeit += tag(j, m, d - 6)..jetzt }
        nimm(Regex("""\bdieser monat\b|\bdiesen monat\b""")) { zeit += tag(j, m, 1) until tag(j, m + 1, 1) }
        nimm(Regex("""\bvorgestern\b""")) { zeit += tag(j, m, d - 2) until tag(j, m, d - 1) }
        nimm(Regex("""\bgestern\b""")) { zeit += tag(j, m, d - 1) until tag(j, m, d) }
        nimm(Regex("""\bheute\b""")) { zeit += tag(j, m, d) until tag(j, m, d + 1) }
        for (w in t.split(Regex("""[\s,;]+"""))) {
            if (w.isEmpty()) continue
            val mo = MONATE.indexOf(if (w == "maerz") "märz" else w)
            when {
                w.length == 4 && w.toIntOrNull() in 1990..j + 1 -> zeit += jahrVon(w.toInt())
                mo >= 0 -> monat = mo
                w == "frühling" || w == "frühjahr" -> monate = 2..4
                w == "sommer" -> monate = 5..7
                w == "herbst" -> monate = 8..10
                w == "winter" -> monate = -1..1
                w in WOCHE -> wt = WOCHE[w]!!
                w == "video" || w == "videos" || w == "film" || w == "filme" -> art = "video"
                w == "gif" || w == "gifs" -> art = "gif"
                w == "favorit" || w == "favoriten" -> fav = true
                w in FUELL -> {}
                else -> worte += norm(w)
            }
        }
        return Plan(zeit, monat, monate, wt, art, fav, worte, q)
    }

    private fun zeitPasst(p: Plan, ms: Long, c: Calendar): Boolean {
        if (p.zeit.isNotEmpty() && p.zeit.none { ms in it }) return false
        if (p.monat < 0 && p.monate == null && p.wochentag == 0) return true
        c.timeInMillis = ms; val m = c.get(Calendar.MONTH)
        if (p.monat >= 0 && m != p.monat) return false
        p.monate?.let { if (m !in it && (m - 12) !in it) return false }
        return p.wochentag == 0 || c.get(Calendar.DAY_OF_WEEK) == p.wochentag
    }

    @Volatile private var index: Map<Long, String>? = null
    fun veraltet() { index = null }
    private fun index(): Map<Long, String> = index ?: Analyse.suchtexte().also { index = it }

    fun finde(q: String): List<Medium> = finde(plan(q), Sicht.sichtbar)
    fun finde(p: Plan, l: List<Medium>): List<Medium> {
        if (p.worte.isEmpty() && p.zeit.isEmpty() && p.monat < 0 && p.monate == null && p.wochentag == 0 && p.art == null && !p.fav) return emptyList()
        val c = Calendar.getInstance(); val ix = if (p.worte.isEmpty()) emptyMap() else index()
        return l.filter { m ->
            zeitPasst(p, m.datum, c) && (p.art == null || (p.art == "video" && m.art == VIDEO) || (p.art == "gif" && m.gif)) && (!p.fav || m.id in Lager.fav) && (p.worte.isEmpty() || (ix[m.id] ?: "").let { s -> p.worte.all { w -> passt(s, w) } })
        }
    }
    /** Ganze Wörter und Wortanfänge; Mehrzahl zählt auch (Hunde → Hund). In langen Wörtern auch mittendrin. */
    fun passt(s: String, w: String): Boolean {
        if (s.contains(" $w") || (w.length >= 5 && s.contains(w))) return true
        for (e in arrayOf("en", "er", "e", "n", "s")) if (w.length - e.length >= 3 && w.endsWith(e) && s.contains(" " + w.dropLast(e.length) + " ")) return true
        return false
    }
}
