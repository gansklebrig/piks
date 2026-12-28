package de.gansklebrig.piks

import android.content.Context

/**
 * Ordner und Alben, die für sich bleiben: wie im Tresor, nur ohne Passwort. Ihre Bilder stehen AUSSCHLIESSLICH dort – nicht in Galerie, Favoriten, Suche, Personen, Dingen, Orten,
 * Karte, Rückblick, Videos, Aufräumen oder einer Bildauswahl. Darum zeigt jede Übersicht [sichtbar] und jeder Ordner [ordner], nie `Lager.alle`.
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
    fun umschalten(a: MainActivity, k: String, name: String) { val zeigen = weg(a, k); setze(a, k, zeigen); Meldung.zeigen(a, if (zeigen) "„$name“ erscheint wieder in der Galerie." else "„$name“ bleibt jetzt für sich: Zu finden nur noch unter „Alben“, nicht in Galerie, Suche oder Personen.", "Rückgängig", 7000) { setze(a, k, !zeigen) } }

    // Alben, die sich selbst füllen, werden über die Suche gefüllt; das dauert zu lang für den Hauptfaden
    @Volatile private var vonSelbst: Set<Long> = emptySet()
    private class Fuer(val alle: List<Medium>, val alben: Map<Long, List<Long>>, val ohne: Set<String>, val selbst: Set<Long>, val l: List<Medium>) {
        /** Für die Ordner-Ansicht: Was in einem Album für sich bleibt, fehlt auch in seinem Ordner, außer der Ordner bleibt selbst für sich */
        val ordner by lazy { val nurAlben = ohne.filter { it.startsWith("a:") }.toSet(); if (nurAlben.isEmpty()) alle else { val da = filtern(alle, nurAlben, alben, selbst).mapTo(HashSet()) { it.id }; val pf = ohne.filter { it.startsWith("o:") }.map { it.substring(2) }; alle.filter { m -> m.id in da || pf.any { m.pfad == it || m.pfad.startsWith("$it/") } } } }
        val weg by lazy { val m = Lager.nachId.values.toList(); val h = HashSet<Long>(m.size); m.forEach { h += it.id }; filtern(m, ohne, alben, selbst).forEach { h -= it.id }; l.size.let { val da = l.mapTo(HashSet()) { it.id }; for ((neu, alt) in Lager.original) if (neu !in da && neu in h) h += alt }; h } }
    /** Alles, was in Übersichten erscheinen darf */
    val sichtbar: List<Medium> get() = galerie(Lager.ctx)
    /** Alles, was in der Ordner-Ansicht erscheint */
    val ordner: List<Medium> get() { val c = Lager.ctx; if (ohne(c).isEmpty()) return Lager.alle; galerie(c); return fuer!!.ordner }
    /** Nummern, die nirgends auftauchen dürfen */
    val versteckt: Set<Long> get() { val c = Lager.ctx; if (ohne(c).isEmpty()) return emptySet(); galerie(c); return fuer!!.weg }
    @Volatile private var fuer: Fuer? = null
    fun galerie(c: Context): List<Medium> { val o = ohne(c); val alle = Lager.alle; if (o.isEmpty()) return alle; val i = Lager.albumInhalt; val s = vonSelbst; fuer?.let { if (it.alle === alle && it.alben === i && it.ohne === o && it.selbst === s) return it.l }
        return filtern(alle, o, i, s).also { fuer = Fuer(alle, i, o, s, it) } }
    /** Ohne Alben gerechnet, wenn der Bestand noch nicht geladen ist (Widget) */
    fun filtern(l: List<Medium>, o: Set<String>, inhalt: Map<Long, List<Long>> = emptyMap(), dazu: Set<Long> = emptySet()): List<Medium> { if (o.isEmpty()) return l
        val pfade = o.filter { it.startsWith("o:") }.map { it.substring(2) }; val ids = HashSet(dazu); o.forEach { if (it.startsWith("a:")) it.substring(2).toLongOrNull()?.let { a -> inhalt[a]?.let(ids::addAll) } }
        val merk = HashMap<String, Boolean>(); fun weg(m: Medium) = m.id in ids || merk.getOrPut(m.pfad) { pfade.any { m.pfad == it || m.pfad.startsWith("$it/") } }
        val or = Lager.original; return l.filter { m -> !weg(m) && or[m.id]?.let { Lager.nachId[it] }?.let(::weg) != true } }   // die bearbeitete Kopie bleibt bei ihrem Original
    private fun selbstLesen(c: Context): Set<Long> { val o = ohne(c); val l = Lager.alben.filter { it.regel != null && albumSchl(it.id) in o }; if (l.isEmpty()) return emptySet(); val s = HashSet<Long>(); for (a in l) runCatching { Lager.albumBilder(a).forEach { s += it.id } }; return s }
    fun neuRechnen(c: Context) = Lager.io.execute { val s = selbstLesen(c); if (s != vonSelbst) vonSelbst = s; Lager.neu() }
    private var haengt = false
    fun start(c: Context) { if (haengt) return; haengt = true; Lager.hoerer += { if (Lager.alben.any { it.regel != null && albumSchl(it.id) in ohne(c) }) Lager.io.execute { val s = selbstLesen(c); if (s != vonSelbst) { vonSelbst = s; Lager.neu() } } } }

    fun wort(c: Context) = ohne(c).count { k -> !k.startsWith("a:") || Lager.alben.any { albumSchl(it.id) == k } }.let { if (it == 0) "Alle Ordner und Alben" else if (it == 1) "Ein Ordner oder Album fehlt dort" else "$it Ordner und Alben fehlen dort" }
    /** Menüzeile für einen Ordner oder ein Album */
    fun zeile(b: Blatt, a: MainActivity, k: String, name: String) { val d = if (k.startsWith("o:")) drueber(a, k.substring(2)) else null
        if (d != null) b.zeile(R.drawable.ic_raster, "Nicht in der Galerie", "Gehört zu „${Ordner.schoen(d.substringAfterLast('/'))}“, das ganz fehlt") { wahl(a) }
        else if (weg(a, k)) b.zeile(R.drawable.ic_raster, "Wieder in der Galerie zeigen", "Gerade nur hier zu finden") { umschalten(a, k, name) }
        else b.zeile(R.drawable.ic_raster, "Nicht in der Galerie zeigen", "Dann nur noch hier zu finden, auch nicht unter Personen und Dingen") { umschalten(a, k, name) } }
    /** Alle Ordner und Alben mit Schaltern */
    fun wahl(a: MainActivity) { val or = Ordner.baum(Lager.alle); val da = or.map { it.pfad }.toHashSet(); val b = Blatt(a).titel("Was in der Galerie erscheint", "Ausgeschaltetes ist nur noch in seinem Album oder Ordner zu finden: nicht in Galerie, Suche, Personen, Dingen, Videos oder Favoriten.")
        fun s(k: String, n: String, z: String) = b.dazu(a.schalter(n, z, !weg(a, k)) { setze(a, k, it) })
        b.dazu(a.bereich("Ordner")); or.sortedBy { !weg(a, ordnerSchl(it.pfad)) }.forEach { s(ordnerSchl(it.pfad), it.name, if (it.anzahl == 1) "1 Bild" else "${zahl(it.anzahl)} Bilder") }
        ohne(a).filter { it.startsWith("o:") && it.substring(2) !in da }.sorted().forEach { s(it, Ordner.schoen(it.substringAfterLast('/').removePrefix("o:")), it.substring(2)) }
        if (Lager.alben.isNotEmpty()) { b.dazu(a.bereich("Alben")); Lager.alben.sortedBy { !weg(a, albumSchl(it.id)) }.forEach { s(albumSchl(it.id), it.name, if (it.regel != null) "Füllt sich von selbst" else "") } }; b.zeigen() }
}
