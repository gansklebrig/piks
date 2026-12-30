package de.gansklebrig.piks.pc

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Dieselbe Datei mehrfach: gleiche Größe und gleiche SHA-256, vor dem Löschen noch einmal Byte für Byte verglichen. Was nur in OneDrive liegt, wird nie dafür heruntergeladen. */
object Doppelt {
    private val summen = ConcurrentHashMap<String, String>(); @Volatile private var letzte: List<List<String>> = emptyList(); @Volatile private var fassung: List<List<String>> = emptyList()
    private fun summe(d: Ding, ab: () -> Boolean): String? { val k = "${d.id}/${d.groesse}/${d.geaendert}"; summen[k]?.let { return it }
        return try { val m = MessageDigest.getInstance("SHA-256"); (if (d.geheim) Kammer.offen(d.id).strom() else d.datei.inputStream()).use { i -> val b = ByteArray(1 shl 18); while (true) { if (ab()) throw InterruptedException("abgebrochen"); val n = i.read(b); if (n < 0) break; m.update(b, 0, n) } }; m.digest().joinToString("") { "%02x".format(it) }.also { summen[k] = it } } catch (e: java.io.IOException) { null } }
    /** Vorn steht, was bleiben soll: Favoriten und was in einem Album liegt, dann das Älteste */
    fun gruppen(l: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean): List<List<Ding>> { val g = l.filter { !it.fern && it.groesse > 0 && it.art != AUDIO }.groupBy { it.art to it.groesse }.values.filter { it.size > 1 }; val n = g.sumOf { it.size }; var i = 0; val fav = Merk.hole("fav", emptyList<String>()).toHashSet(); val alben = Merk.alben().values.flatten().toHashSet()
        return g.flatMap { x -> x.groupBy { d -> melde("Vergleicht gleich große Dateien, $i von $n", i++.toFloat() / maxOf(1, n)); summe(d, ab) ?: "?${d.id}" }.values.filter { it.size > 1 } }
            .map { x -> x.sortedWith(compareByDescending<Ding> { it.id in fav }.thenByDescending { it.id in alben }.thenBy { it.geaendert }.thenBy { it.name.length }) }.sortedByDescending { it[0].datum }.also { r -> letzte = r.map { x -> x.map { it.id } } } }
    /** Erst dieselbe Datei mehrfach, dahinter dasselbe Foto in anderer Qualität (das beste vorn) */
    fun alle(l: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean): Pair<List<List<Ding>>, List<List<Ding>>> { val g = gruppen(l, melde, ab); val weg = g.flatMap { it.drop(1) }.mapTo(HashSet()) { it.id }; val f = Reihen.fassungen(l.filter { it.id !in weg }, melde, ab); fassung = f.map { x -> x.map { it.id } }; return g to f }
    /** Für den Autoschnitt: jede Aufnahme nur einmal; [wichtig] = mit markierten Momenten, die bleiben */
    fun einmal(l: List<Ding>, wichtig: Set<String>, ab: () -> Boolean): List<Ding> { val raus = HashSet<String>(); for (x in l.filter { !it.fern && it.groesse > 0 }.groupBy { it.art to it.groesse }.values.filter { it.size > 1 }) for (g in x.groupBy { summe(it, ab) ?: "?${it.id}" }.values) { if (g.size < 2) continue; val eins = g.firstOrNull { it.id in wichtig } ?: g[0]; g.forEach { if (it !== eins && it.id !in wichtig) raus += it.id } }; return if (raus.isEmpty()) l else l.filter { it.id !in raus } }
    private fun gleich(a: File, b: File) = runCatching { a.length() == b.length() && Files.mismatch(a.toPath(), b.toPath()) == -1L }.getOrDefault(false)
    /** Löscht nur, was mit einer Datei übereinstimmt, die stehen bleibt (bei [fassung]: wenn das andere Foto noch lesbar da ist); Alben und Herz gehen auf diese über */
    fun loeschen(ids: List<String>): Pair<List<String>, String> { val an = ids.toHashSet(); val weg = ArrayList<String>(); var grund = ""
        fun besser(x: String) = fassung.firstOrNull { x in it }?.firstOrNull { it !in an }
        val zuletzt = fassung.flatten().toHashSet()
        // Geht auch das erste einer Gruppe, weil es das Foto besser gibt, werden seine Kopien mit ihm verglichen und kommen vor ihm an die Reihe
        for (id in ids.sortedBy { it in zuletzt }) { val d = Bestand.nach[id] ?: continue; val g = letzte.firstOrNull { id in it }.orEmpty(); val b = (g.firstOrNull { it !in an } ?: g.firstOrNull { it != id && it !in weg && id !in zuletzt && besser(it) != null })?.let { Bestand.nach[it] }; val f = if (b != null) null else besser(id)?.let { Bestand.nach[it] }?.takeIf { x -> x.datei.length() == x.groesse && d.datei.length() == d.groesse && runCatching { Bilder.lesen(x.datei, 400) }.isSuccess }; val bleibt = b ?: f; if (bleibt == null || b != null && !gleich(d.datei, b.datei)) { grund = "Manche Dateien haben sich geändert und bleiben darum stehen."; continue }
            try { Fenster.papierkorb(d.datei); weg += id; if (id in Merk.hole("fav", emptyList<String>())) Merk.favorit(listOf(bleibt.id), true); for ((n, l) in Merk.alben()) if (id in l) Merk.album(n, (l.map { if (it == id) bleibt.id else it }).distinct()) } catch (e: Grund) { grund = e.message ?: "" } }
        Bestand.weg(weg); weg.forEach { Bestand.spurenWeg(it) }; return weg to grund }
}
