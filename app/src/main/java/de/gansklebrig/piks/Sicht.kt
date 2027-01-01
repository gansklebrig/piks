package de.gansklebrig.piks

import android.content.Context

/**
 * Ordner und Alben, die für sich bleiben: wie im Tresor, nur ohne Passwort. Ihre Bilder stehen AUSSCHLIESSLICH dort – nicht in Galerie, Favoriten, Suche, Personen, Dingen, Orten,
 * Karte, Rückblick, Videos, Aufräumen oder einer Bildauswahl. Darum zeigt jede Übersicht [sichtbar] und jeder Ordner [ordner], nie `Lager.alle`.
 * Einträge: `o:<Pfad>` (gilt auch für alles darunter), `a:<Albumnummer>`, `m:<Pfad>` = reiner Musikordner: Seine Bilder (Plattenhüllen) stehen nirgends, auch nicht unter „Alben“;
 * die Lieder bleiben in [Lager.audio] und damit für Filme da.
 */
object Sicht {
    @Volatile private var ohne: Set<String>? = null
    fun ohne(c: Context): Set<String> = ohne ?: HashSet(Einst.p(c).getStringSet("galerie_ohne", emptySet())!!).also { ohne = it }
    fun ordnerSchl(pfad: String) = "o:$pfad"
    fun albumSchl(id: Long) = "a:$id"
    fun musikSchl(pfad: String) = "m:$pfad"
    /** Reine Musikordner */
    fun musik(c: Context): List<String> = ohne(c).filter { it.startsWith("m:") && it.length > 2 }.map { it.substring(2) }
    private fun unter(p: String, oben: String) = p == oben || p.startsWith("$oben/")
    /** Der Musikordner weiter oben, zu dem dieser schon gehört */
    private fun musikDrueber(c: Context, pfad: String) = musik(c).firstOrNull { pfad.startsWith("$it/") }
    fun weg(c: Context, k: String) = k in ohne(c)
    /** Ein Ordner weiter oben, der schon ganz ausgenommen ist */
    fun drueber(c: Context, pfad: String) = ohne(c).firstOrNull { it.startsWith("o:") && it.length > 2 && pfad.startsWith(it.substring(2) + "/") }?.substring(2)
    fun setze(c: Context, k: String, zeigen: Boolean) { val n = HashSet(ohne(c)); if (zeigen) n -= k else n += k; ablegen(c, n); neuRechnen(c) }
    private fun ablegen(c: Context, n: Set<String>) { ohne = n; Einst.p(c).edit().putStringSet("galerie_ohne", n).apply() }
    /** Der Ordner heißt jetzt anders */
    fun umziehen(c: Context, alt: String, neu: String) { val o = ohne(c); val da = listOf("o:", "m:").filter { it + alt in o }; if (da.isNotEmpty()) { ablegen(c, o - da.map { it + alt }.toSet() + da.map { it + neu }); neuRechnen(c) } }
    /** Aufgelöst: Die Nummer kann später ein anderes Album bekommen */
    fun vergiss(c: Context, id: Long) { val o = ohne(c); if (albumSchl(id) in o) ablegen(c, o - albumSchl(id)) }
    /** Mit Rückweg: Wer sich vertippt, holt es gleich zurück */
    fun umschalten(a: MainActivity, k: String, name: String) { val zeigen = weg(a, k); setze(a, k, zeigen); Meldung.zeigen(a, if (zeigen) "„$name“ erscheint wieder in der Galerie." else "„$name“ bleibt jetzt für sich: Zu finden nur noch unter „Alben“, nicht in Galerie, Suche oder Personen.", "Rückgängig", 7000) { setze(a, k, !zeigen) } }

    // Alben, die sich selbst füllen, werden über die Suche gefüllt; das dauert zu lang für den Hauptfaden
    @Volatile private var vonSelbst: Set<Long> = emptySet()
    private class Fuer(val alle: List<Medium>, val alben: Map<Long, List<Long>>, val ohne: Set<String>, val selbst: Set<Long>, val l: List<Medium>) {
        /** Für die Ordner-Ansicht: Was in einem Album für sich bleibt, fehlt auch in seinem Ordner, außer der Ordner bleibt selbst für sich */
        val ordner by lazy { val mu = ohne.filter { it.startsWith("m:") }.map { it.substring(2) }; val alle = if (mu.isEmpty()) alle else { val merk = HashMap<String, Boolean>(); alle.filter { m -> !merk.getOrPut(m.pfad) { mu.any { unter(m.pfad, it) } } } }; val nurAlben = ohne.filter { it.startsWith("a:") }.toSet(); if (nurAlben.isEmpty()) alle else { val da = filtern(alle, nurAlben, alben, selbst).mapTo(HashSet()) { it.id }; val pf = ohne.filter { it.startsWith("o:") }.map { it.substring(2) }; alle.filter { m -> m.id in da || pf.any { m.pfad == it || m.pfad.startsWith("$it/") } } } }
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
        val pfade = o.filter { it.startsWith("o:") || it.startsWith("m:") }.map { it.substring(2) }; val ids = HashSet(dazu); o.forEach { if (it.startsWith("a:")) it.substring(2).toLongOrNull()?.let { a -> inhalt[a]?.let(ids::addAll) } }
        val merk = HashMap<String, Boolean>(); fun weg(m: Medium) = m.id in ids || merk.getOrPut(m.pfad) { pfade.any { m.pfad == it || m.pfad.startsWith("$it/") } }
        val or = Lager.original; return l.filter { m -> !weg(m) && or[m.id]?.let { Lager.nachId[it] }?.let(::weg) != true } }   // die bearbeitete Kopie bleibt bei ihrem Original
    private fun selbstLesen(c: Context): Set<Long> { val o = ohne(c); val l = Lager.alben.filter { it.regel != null && albumSchl(it.id) in o }; if (l.isEmpty()) return emptySet(); val s = HashSet<Long>(); for (a in l) runCatching { Lager.albumBilder(a).forEach { s += it.id } }; return s }
    fun neuRechnen(c: Context) = Lager.io.execute { val s = selbstLesen(c); if (s != vonSelbst) vonSelbst = s; Lager.neu() }
    private var haengt = false
    fun start(c: Context) { if (haengt) return; haengt = true; Lager.hoerer += { if (Lager.alben.any { it.regel != null && albumSchl(it.id) in ohne(c) }) Lager.io.execute { val s = selbstLesen(c); if (s != vonSelbst) { vonSelbst = s; Lager.neu() } } } }

    fun wort(c: Context) = ohne(c).count { k -> k.startsWith("o:") || k.startsWith("a:") && Lager.alben.any { albumSchl(it.id) == k } }.let { if (it == 0) "Alle Ordner und Alben" else if (it == 1) "Ein Ordner oder Album fehlt dort" else "$it Ordner und Alben fehlen dort" }
    /** Menüzeile für einen Ordner oder ein Album */
    fun zeile(b: Blatt, a: MainActivity, k: String, name: String) { val d = if (k.startsWith("o:")) drueber(a, k.substring(2)) else null
        if (d != null) b.zeile(R.drawable.ic_raster, "Nicht in der Galerie", "Gehört zu „${Ordner.schoen(d.substringAfterLast('/'))}“, das ganz fehlt") { wahl(a) }
        else if (weg(a, k)) b.zeile(R.drawable.ic_raster, "Wieder in der Galerie zeigen", "Gerade nur hier zu finden") { umschalten(a, k, name) }
        else b.zeile(R.drawable.ic_raster, "Nicht in der Galerie zeigen", "Dann nur noch hier zu finden, auch nicht unter Personen und Dingen") { umschalten(a, k, name) }
        if (k.startsWith("o:")) { val p = k.substring(2); val n = Lager.audio.count { it.datei == null && unter(it.pfad.trim('/'), p) }; // ohne Erlaubnis für Musik kennt Piks die Lieder nicht; dann entscheidet der Name
            if (n > 0 || p.split('/').any { it.equals("Music", true) || it.equals("Musik", true) }) b.zeile(R.drawable.ic_ton, "Reiner Musikordner", "Bilder daraus nirgends zeigen, " + (if (n > 0) lieder(n) else "die Lieder") + " für Filme behalten") {
            // „Music“ mit einem einzigen Ordner darin steht als eine Zeile da; gemeint ist dann ganz „Music“, auch für Alben, die noch dazukommen
            val oben = p.substringBefore('/'); val ganz = (oben.equals("Music", true) || oben.equals("Musik", true)) && Lager.alle.none { unter(it.pfad, oben) && !unter(it.pfad, p) }; nurMusik(a, if (ganz) oben else p, true) } } }
    private fun lieder(n: Int) = if (n == 1) "1 Lied" else "${zahl(n)} Lieder"
    fun nurMusik(a: MainActivity, p: String, an: Boolean) { setze(a, musikSchl(p), !an); val n = Ordner.schoen(p.substringAfterLast('/')); Meldung.zeigen(a, if (an) "Aus „$n“ nimmt Piks jetzt nur noch die Musik." else "Bilder aus „$n“ erscheinen wieder.", "Rückgängig", 7000) { setze(a, musikSchl(p), an) } }
    private class MusikOrdner(val pfad: String, val lieder: Int, val bilder: Int)
    /** Alle Ordner mit Musik, auch die darüber. Obere stehen gleich da, tiefere zeigt die Suche. */
    fun musikWahl(a: MainActivity) = Lager.io.execute { val li = HashMap<String, Int>(); val bi = HashMap<String, Int>()
        fun zu(z: HashMap<String, Int>, pf: String) { var p = pf.trim('/'); while (p.isNotEmpty()) { z[p] = (z[p] ?: 0) + 1; p = p.substringBeforeLast('/', "") } }
        Lager.audio.forEach { if (it.datei == null) zu(li, it.pfad) }; Lager.alle.forEach { zu(bi, it.pfad) }; val an = musik(a)
        val alle = (li.keys + an).map { MusikOrdner(it, li[it] ?: 0, bi[it] ?: 0) }.sortedBy { it.pfad.lowercase() }
        haupt.post { if (a.isDestroyed) return@post; val sicht = android.view.View.VISIBLE; val fort = android.view.View.GONE
            val b = Blatt(a).titel("Reine Musikordner", "Aus eingeschalteten Ordnern nimmt Piks nur die Lieder. Plattenhüllen und andere Bilder daraus erscheinen nirgends, die Dateien bleiben unverändert."); val spalte = a.spalte(); val zeilen = HashMap<String, android.view.View>()
            val nichts = a.text(if (alle.isEmpty()) "Auf dem Handy liegt noch keine Musik." else "So heißt kein Ordner mit Musik.", 15f, Stil.MATT).apply { setPadding(a.dp(20), a.dp(12), a.dp(20), a.dp(12)) }
            val oben = alle.filter { o -> alle.size <= 30 || o.pfad.count { it == '/' } < 2 || o.pfad in an }.mapTo(HashSet()) { it.pfad }
            fun bau(o: MusikOrdner): android.view.View { val n = Ordner.schoen(o.pfad.substringAfterLast('/')); val wo = o.pfad.substringBeforeLast('/', "").replace("/", " › "); val drin = lieder(o.lieder) + ", " + (if (o.bilder == 1) "1 Bild" else "${zahl(o.bilder)} Bilder") + if (wo.isEmpty()) "" else ", in $wo"
                val d = musikDrueber(a, o.pfad); return if (d != null) a.zeile(null, n, "Gehört zu „${Ordner.schoen(d.substringAfterLast('/'))}“") { Meldung.zeigen(a, "Schalte zuerst „${Ordner.schoen(d.substringAfterLast('/'))}“ aus.") } else a.schalter(n, drin, o.pfad in musik(a)) { setze(a, musikSchl(o.pfad), !it) } }
            fun zeigen(w: String) { val l = alle.filter { o -> if (w.isEmpty()) o.pfad in oben else w.split(' ').all { it.isEmpty() || o.pfad.contains(it, true) } }.take(80); val jetzt = l.mapTo(HashSet()) { it.pfad }; zeilen.forEach { (p, v) -> v.visibility = if (p in jetzt) sicht else fort }
                l.filter { it.pfad !in zeilen }.forEach { o -> bau(o).also { zeilen[o.pfad] = it; spalte.addView(it) } }; nichts.visibility = if (l.isEmpty()) sicht else fort }
            if (alle.size > 8) b.dazu(suchfeld(a) { zeigen(it) }, lin().apply { setMargins(a.dp(20), 0, a.dp(20), a.dp(6)) }); b.dazu(nichts).dazu(spalte); zeigen(""); b.zeigen() } }
    /** Ein Ordner oder Album in einer Auswahl; [wort] zum Suchen */
    class Eintrag(val k: String, val name: String, val zusatz: String, val wort: String)
    /** Alle Ordner, auch die in anderen stecken, und alle Alben. Hintergrund-Thread. */
    fun eintraege(c: Context, fehlende: Boolean = false): List<Eintrag> { val l = ArrayList<Eintrag>(); val gesehen = HashSet<String>()
        fun g(o: Ordner, oben: String) { if (gesehen.add(o.pfad)) l += Eintrag(ordnerSchl(o.pfad), o.name, (if (oben.isEmpty()) "" else "In $oben, ") + if (o.anzahl == 1) "1 Bild" else "${zahl(o.anzahl)} Bilder", "${o.name} ${o.pfad}"); o.kinder.values.sortedBy { it.name.lowercase() }.forEach { g(Ordner.stauchen(it, it.name), if (oben.isEmpty()) o.name else "$oben › ${o.name}") } }
        val mu = musik(c); Ordner.baum(if (mu.isEmpty()) Lager.alle else Lager.alle.filter { m -> mu.none { unter(m.pfad, it) } }).forEach { g(it, "") }
        if (fehlende) ohne(c).filter { it.startsWith("o:") && it.substring(2) !in gesehen }.sorted().forEach { val p = it.substring(2); l += Eintrag(it, Ordner.schoen(p.substringAfterLast('/')), p, p) }
        Lager.alben.forEach { l += Eintrag(albumSchl(it.id), it.name, if (it.regel != null) "Album, füllt sich von selbst" else "Album", it.name) }; return l }
    private fun suchfeld(a: MainActivity, tun: (String) -> Unit) = Blatt.eingabefeld(a, "", "Ordner oder Album finden").apply { addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(e: android.text.Editable?) = tun(e.toString().trim()); override fun beforeTextChanged(a: CharSequence?, b: Int, d: Int, e: Int) {}; override fun onTextChanged(a: CharSequence?, b: Int, d: Int, e: Int) {} }) }
    private fun passt(e: Eintrag, w: String) = w.split(' ').filter { it.isNotEmpty() }.all { e.wort.contains(it, true) }
    /** Alle Ordner und Alben mit Schaltern. Was fehlt, steht für sich in einem zugeklappten Abschnitt; Umgeschaltetes bleibt an seinem Platz, bis das Blatt neu aufgeht. */
    fun wahl(a: MainActivity) = Lager.io.execute { val alle = eintraege(a, true); haupt.post { if (a.isDestroyed) return@post
        val b = Blatt(a).titel("Was in der Galerie erscheint", "Ausgeschaltetes ist nur noch in seinem Album oder Ordner zu finden: nicht in Galerie, Suche, Personen, Dingen, Videos oder Favoriten."); val zeilen = ArrayList<Pair<Eintrag, android.view.View>>()
        fun z(e: Eintrag, wohin: android.widget.LinearLayout?) { val d = if (e.k.startsWith("o:")) drueber(a, e.k.substring(2)) else null
            val v = if (d != null) a.zeile(null, e.name, "Fehlt mit „${Ordner.schoen(d.substringAfterLast('/'))}“") { Meldung.zeigen(a, "Schalte zuerst „${Ordner.schoen(d.substringAfterLast('/'))}“ wieder ein.") } else a.schalter(e.name, e.zusatz, !weg(a, e.k)) { setze(a, e.k, it) }
            zeilen += e to v; if (wohin != null) wohin.addView(v) else b.dazu(v) }
        val (fehlt, da) = alle.partition { weg(a, it.k) || it.k.startsWith("o:") && drueber(a, it.k.substring(2)) != null }; val nichts = a.text("So heißt kein Ordner und kein Album.", 15f, Stil.MATT).apply { setPadding(a.dp(20), a.dp(12), a.dp(20), a.dp(12)); visibility = android.view.View.GONE }; var kopf: android.view.View? = null; var spalte: android.widget.LinearLayout? = null; var auf = false
        b.dazu(suchfeld(a) { w -> var n = 0; for ((e, v) in zeilen) { val ja = passt(e, w); if (ja) n++; v.visibility = if (ja) android.view.View.VISIBLE else android.view.View.GONE }; nichts.visibility = if (n == 0) android.view.View.VISIBLE else android.view.View.GONE; val f = fehlt.any { passt(it, w) }
            kopf?.visibility = if (f) android.view.View.VISIBLE else android.view.View.GONE; spalte?.visibility = if (f && (auf || w.isNotEmpty())) android.view.View.VISIBLE else android.view.View.GONE }, lin().apply { setMargins(a.dp(20), 0, a.dp(20), a.dp(6)) }).dazu(nichts)
        if (fehlt.isNotEmpty()) { b.klappe("Nicht in der Galerie", if (fehlt.size == 1) "1 Ordner oder Album" else "${zahl(fehlt.size)} Ordner und Alben", false, { auf = it }) { s -> spalte = s; fehlt.forEach { z(it, s) } }; kopf = spalte!!.let { s -> (s.parent as android.view.ViewGroup).let { it.getChildAt(it.indexOfChild(s) - 1) } } }
        b.zeile(R.drawable.ic_ton, "Reine Musikordner", musik(a).size.let { if (it == 0) "Plattenhüllen aus der Galerie halten" else if (it == 1) "1 Ordner liefert nur Musik" else "$it Ordner liefern nur Musik" }) { musikWahl(a) }
        da.groupBy { it.k[0] }.forEach { (art, l) -> if (fehlt.isNotEmpty() || art == 'a') b.dazu(a.bereich(if (art == 'o') "Ordner" else "Alben")); l.forEach { z(it, null) } }; b.zeigen() } }

    /** Mehrere Ordner und Alben ankreuzen und alle auf einmal in den Tresor legen, aus der Galerie nehmen oder zu einem Film machen */
    fun mehrere(a: MainActivity, vor: String, titel: String = "Mehrere auswählen", /** statt der Auswahl, was damit geschehen soll: Name und Inhalt */ dann: ((String, () -> List<Medium>) -> Unit)? = null) = Lager.io.execute { val alle = eintraege(a); haupt.post { if (a.isDestroyed) return@post; val an = LinkedHashSet<String>(); if (alle.any { it.k == vor }) an += vor
        val b = Blatt(a).titel(titel, "Unterordner kommen mit."); val zeilen = ArrayList<Pair<Eintrag, android.view.View>>(); lateinit var weiter: android.widget.TextView
        fun wort() { weiter.text = if (an.isEmpty()) "Weiter" else "Weiter mit ${an.size}"; weiter.alpha = if (an.isEmpty()) .4f else 1f }
        weiter = a.knopf("Weiter", true) { if (an.isEmpty()) Meldung.zeigen(a, "Schalte mindestens einen Ordner oder ein Album ein.") else { b.schliessen(); val l = alle.filter { it.k in an }; if (dann != null) dann(if (l.size == 1) l[0].name else "${l.size} Ordnern", inhalt(l)) else mitMehreren(a, l) } }
        val nichts = a.text("So heißt kein Ordner und kein Album.", 15f, Stil.MATT).apply { setPadding(a.dp(20), a.dp(12), a.dp(20), a.dp(12)); visibility = android.view.View.GONE }
        b.dazu(weiter, lin().apply { setMargins(a.dp(20), a.dp(2), a.dp(20), a.dp(8)) }); b.dazu(suchfeld(a) { w -> var n = 0; for ((e, v) in zeilen) { val ja = passt(e, w); if (ja) n++; v.visibility = if (ja) android.view.View.VISIBLE else android.view.View.GONE }; nichts.visibility = if (n == 0) android.view.View.VISIBLE else android.view.View.GONE }, lin().apply { setMargins(a.dp(20), 0, a.dp(20), a.dp(6)) }).dazu(nichts)
        alle.sortedBy { it.k != vor }.forEach { e -> val v = a.schalter(e.name, e.zusatz, e.k in an) { if (it) an += e.k else an -= e.k; wort() }; zeilen += e to v; b.dazu(v) }; wort(); b.zeigen() } }
    /** Was in diesen Ordnern (samt Unterordnern) und Alben gerade liegt, jedes einmal */
    private fun inhalt(l: List<Eintrag>): () -> List<Medium> { val k = l.map { it.k }; val pf = k.filter { it.startsWith("o:") }.map { it.substring(2) }; return { val o = LinkedHashMap<Long, Medium>(); for (x in Sicht.ordner) if (pf.any { x.pfad == it || x.pfad.startsWith("$it/") }) o[x.id] = x; for (x in Lager.alben) if (albumSchl(x.id) in k) Lager.albumBilder(x).forEach { o[it.id] = it }; o.values.toList() } }
    private fun mitMehreren(a: MainActivity, l: List<Eintrag>) { val pf = l.filter { it.k.startsWith("o:") }.map { it.k.substring(2) }.sortedBy { it.length }.let { p -> p.filterIndexed { i, x -> p.take(i).none { x.startsWith("$it/") } } }; val al = Lager.alben.filter { x -> l.any { it.k == albumSchl(x.id) } }
        // Jeder wird im Tresor ein eigener Ordner; Namensgleiche bekommen den Namen des Ordners darüber dazu
        val n = pf.associateWith { Faecher.sauber(it.substringAfterLast('/')).ifEmpty { "Ordner" } }; val nA = al.associate { it.id to Faecher.sauber(it.name).ifEmpty { "Album" } }; val zahlen = (n.values + nA.values).groupingBy { it.lowercase() }.eachCount(); fun doppelt(s: String) = (zahlen[s.lowercase()] ?: 0) > 1
        fun sammeln(tun: (List<Medium>, Map<Long, String>) -> Unit) = Lager.io.execute { val wo = LinkedHashMap<Long, String>(); val m = ArrayList<Medium>()
            for (x in Sicht.ordner) { val p = pf.firstOrNull { x.pfad == it || x.pfad.startsWith("$it/") } ?: continue; val s = n.getValue(p); wo[x.id] = Faecher.sauberPfad((if (doppelt(s)) Faecher.sauber(p.substringBeforeLast('/', "").substringAfterLast('/') + " " + s) else s) + x.pfad.substring(p.length)); m += x }
            for (x in al) { val s = nA.getValue(x.id); Lager.albumBilder(x).forEach { if (wo.putIfAbsent(it.id, if (doppelt(s)) Faecher.sauber("Album $s") else s) == null) m += it } }; haupt.post { if (!a.isDestroyed) tun(m, wo) } }
        val name = l.joinToString(", ") { it.name }; Blatt(a).titel(if (l.size == 1) l[0].name else "${l.size} ausgewählt", if (l.size == 1) "" else name.take(160) + if (name.length > 160) " …" else "")
            .zeile(R.drawable.ic_schloss, "Alle in den Tresor legen", "Jeder wird dort ein eigener Ordner") { sammeln { m, wo -> Tresor.hinein(a, m) { wo[it.id] ?: "" } } }
            .zeile(R.drawable.ic_raster, "Nicht in der Galerie zeigen", "Dann nur noch in ihrem Ordner oder Album zu finden") { val neu = l.map { it.k }.filter { !weg(a, it) }; ablegen(a, ohne(a) + neu); neuRechnen(a); Meldung.zeigen(a, if (neu.size == 1) "Einer bleibt jetzt für sich." else "${neu.size} bleiben jetzt für sich.", "Rückgängig", 7000) { ablegen(a, ohne(a) - neu.toSet()); neuRechnen(a) } }
            .zeile(R.drawable.ic_raster, "Doppelte darin suchen", "Auch von Ordner zu Ordner, samt Ähnlichem") { a.schichtAuf(AehnlichSeite(a, true, (if (l.size == 1) l[0].name else "${l.size} Ordnern") to inhalt(l))) }
            .zeile(R.drawable.ic_film, "Film daraus machen", "Aus allen Aufnahmen, auf Wunsch von selbst geschnitten") { sammeln { m, _ -> Aktionen.filmAus(a, l[0].name, m) } }
            .zeile(R.drawable.ic_teilen, "Teilen", "Einzeln oder als ein Paket") { sammeln { m, _ -> if (m.isEmpty()) Meldung.zeigen(a, "Hier ist noch nichts drin.") else Aktionen.weitergeben(a, l[0].name, m) } }.zeigen() }
}
