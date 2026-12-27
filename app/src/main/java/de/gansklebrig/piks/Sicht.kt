package de.gansklebrig.piks

import android.content.Context

/**
 * Was beim Durchscrollen der Galerie erscheint. Ausgenommene Ordner und Alben sind nicht versteckt: In „Alben“, Suche, Personen und Filmen bleibt alles da.
 * Einträge: `o:<Pfad>` (gilt auch für alles darunter), `a:<Albumnummer>`.
 */
object Sicht {
    @Volatile private var ohne: Set<String>? = null
    fun ohne(c: Context): Set<String> = ohne ?: HashSet(Einst.p(c).getStringSet("galerie_ohne", emptySet())!!).also { ohne = it }
    fun ordnerSchl(pfad: String) = "o:$pfad"
    fun albumSchl(id: Long) = "a:$id"
    fun weg(c: Context, k: String) = k in ohne(c)
    /** Ein Ordner weiter oben, der schon ganz ausgenommen ist */
    fun drueber(c: Context, pfad: String) = ohne(c).firstOrNull { it.startsWith("o:") && it.length > 2 && pfad.startsWith(it.substring(2) + "/") }?.substring(2)
    fun setze(c: Context, k: String, zeigen: Boolean) { val n = HashSet(ohne(c)); if (zeigen) n -= k else n += k; ablegen(c, n); neuRechnen(c) }
    private fun ablegen(c: Context, n: Set<String>) { ohne = n; Einst.p(c).edit().putStringSet("galerie_ohne", n).apply() }
    /** Der Ordner heißt jetzt anders */
    fun umziehen(c: Context, alt: String, neu: String) { val o = ohne(c); if (ordnerSchl(alt) in o) { ablegen(c, o - ordnerSchl(alt) + ordnerSchl(neu)); neuRechnen(c) } }
    /** Aufgelöst: Die Nummer kann später ein anderes Album bekommen */
    fun vergiss(c: Context, id: Long) { val o = ohne(c); if (albumSchl(id) in o) ablegen(c, o - albumSchl(id)) }
    /** Mit Rückweg: Wer sich vertippt, holt es gleich zurück */
    fun umschalten(a: MainActivity, k: String, name: String) { val zeigen = weg(a, k); setze(a, k, zeigen); Meldung.zeigen(a, if (zeigen) "„$name“ erscheint wieder in der Galerie." else "„$name“ erscheint nicht mehr in der Galerie. Unter „Alben“ und in der Suche bleibt alles da.", "Rückgängig", 7000) { setze(a, k, !zeigen) } }

    // Alben, die sich selbst füllen, werden über die Suche gefüllt; das dauert zu lang für den Hauptfaden
    @Volatile private var vonSelbst: Set<Long> = emptySet()
    private class Fuer(val alle: List<Medium>, val alben: Map<Long, List<Long>>, val ohne: Set<String>, val selbst: Set<Long>, val l: List<Medium>)
    @Volatile private var fuer: Fuer? = null
    fun galerie(c: Context): List<Medium> { val o = ohne(c); val alle = Lager.alle; if (o.isEmpty()) return alle; val i = Lager.albumInhalt; val s = vonSelbst; fuer?.let { if (it.alle === alle && it.alben === i && it.ohne === o && it.selbst === s) return it.l }
        return filtern(alle, o, i, s).also { fuer = Fuer(alle, i, o, s, it) } }
    /** Ohne Alben gerechnet, wenn der Bestand noch nicht geladen ist (Widget) */
    fun filtern(l: List<Medium>, o: Set<String>, inhalt: Map<Long, List<Long>> = emptyMap(), dazu: Set<Long> = emptySet()): List<Medium> { if (o.isEmpty()) return l
        val pfade = o.filter { it.startsWith("o:") }.map { it.substring(2) }; val ids = HashSet(dazu); o.forEach { if (it.startsWith("a:")) it.substring(2).toLongOrNull()?.let { a -> inhalt[a]?.let(ids::addAll) } }
        val merk = HashMap<String, Boolean>(); return l.filter { m -> m.id !in ids && !merk.getOrPut(m.pfad) { pfade.any { m.pfad == it || m.pfad.startsWith("$it/") } } } }
    private fun selbstLesen(c: Context): Set<Long> { val o = ohne(c); val l = Lager.alben.filter { it.regel != null && albumSchl(it.id) in o }; if (l.isEmpty()) return emptySet(); val s = HashSet<Long>(); for (a in l) runCatching { Lager.albumBilder(a).forEach { s += it.id } }; return s }
    fun neuRechnen(c: Context) = Lager.io.execute { val s = selbstLesen(c); if (s != vonSelbst) vonSelbst = s; Lager.neu() }
    private var haengt = false
    fun start(c: Context) { if (haengt) return; haengt = true; Lager.hoerer += { if (Lager.alben.any { it.regel != null && albumSchl(it.id) in ohne(c) }) Lager.io.execute { val s = selbstLesen(c); if (s != vonSelbst) { vonSelbst = s; Lager.neu() } } } }

    fun wort(c: Context) = ohne(c).count { k -> !k.startsWith("a:") || Lager.alben.any { albumSchl(it.id) == k } }.let { if (it == 0) "Alle Ordner und Alben" else if (it == 1) "Ein Ordner oder Album fehlt dort" else "$it Ordner und Alben fehlen dort" }
    /** Menüzeile für einen Ordner oder ein Album */
    fun zeile(b: Blatt, a: MainActivity, k: String, name: String) { val d = if (k.startsWith("o:")) drueber(a, k.substring(2)) else null
        if (d != null) b.zeile(R.drawable.ic_raster, "Nicht in der Galerie", "Gehört zu „${Ordner.schoen(d.substringAfterLast('/'))}“, das ganz fehlt") { wahl(a) }
        else if (weg(a, k)) b.zeile(R.drawable.ic_raster, "Wieder in der Galerie zeigen", "Fehlt gerade beim Durchscrollen") { umschalten(a, k, name) }
        else b.zeile(R.drawable.ic_raster, "Nicht in der Galerie zeigen", "Fehlt nur beim Durchscrollen, sonst bleibt alles da") { umschalten(a, k, name) } }
    /** Alle Ordner und Alben mit Schaltern */
    fun wahl(a: MainActivity) { val or = Ordner.baum(Lager.alle); val da = or.map { it.pfad }.toHashSet(); val b = Blatt(a).titel("Was in der Galerie erscheint", "Ausgeschaltetes fehlt nur beim Durchscrollen der Galerie. In Alben, Ordnern, Suche und Filmen bleibt alles da.")
        fun s(k: String, n: String, z: String) = b.dazu(a.schalter(n, z, !weg(a, k)) { setze(a, k, it) })
        b.dazu(a.bereich("Ordner")); or.forEach { s(ordnerSchl(it.pfad), it.name, if (it.anzahl == 1) "1 Bild" else "${zahl(it.anzahl)} Bilder") }
        ohne(a).filter { it.startsWith("o:") && it.substring(2) !in da }.sorted().forEach { s(it, Ordner.schoen(it.substringAfterLast('/').removePrefix("o:")), it.substring(2)) }
        if (Lager.alben.isNotEmpty()) { b.dazu(a.bereich("Alben")); Lager.alben.forEach { s(albumSchl(it.id), it.name, if (it.regel != null) "Füllt sich von selbst" else "") } }; b.zeigen() }
}
