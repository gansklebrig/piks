package de.gansklebrig.piks

import java.io.File
import java.util.TreeSet

/**
 * Ordner im Tresor. Reine JVM-Datei, auch das Windows-Programm nutzt sie. Welche Datei wo liegt, steht nicht in den Tresordateien selbst (deren Format bleibt, wie es ist),
 * sondern in einer eigenen, ebenso verschlüsselten Datei `ordnung.dat` daneben. Fehlt sie, liegt alles lose im Tresor: Verloren geht dabei nie ein Bild.
 * Klartext, je Zeile: `piks-ordnung 1` · `o⇥Pfad` · `f⇥Kennung⇥Pfad` · `t⇥Pfad⇥Kennung` (Titelbild). Pfade wie „Reise/Strand“. Zeilen nur ergänzen, nie umdeuten.
 */
class Faecher(val ordner: TreeSet<String> = TreeSet(), val von: HashMap<String, String> = HashMap(), /** selbst gewähltes Titelbild: Ordner → Kennung */ val titel: HashMap<String, String> = HashMap()) {
    /** Wo eine Datei liegt; „“ = lose im Tresor */
    fun lage(id: String) = von[id] ?: ""
    fun anlegen(pfad: String) { var p = pfad; while (p.isNotEmpty()) { ordner += p; p = drueber(p) } }
    fun legen(ids: Collection<String>, pfad: String) { if (pfad.isEmpty()) ids.forEach { von.remove(it) } else { anlegen(pfad); ids.forEach { von[it] = pfad } } }
    /** Der neue Pfad. Gibt es dort schon einen Ordner mit dem Namen, kommt beides zusammen. */
    fun umbenennen(alt: String, name: String): String { val neu = dazu(drueber(alt), sauber(name).ifEmpty { alt.substringAfterLast('/') }); if (neu != alt) umziehen(alt, neu); return neu }
    /** Nur der Ordner verschwindet; was darin liegt, rückt eine Ebene höher */
    fun aufloesen(pfad: String) { val hoch = drueber(pfad); val k = kinder(pfad); val frei = "$pfad/\u0000"; legen(ids(pfad, false), hoch); k.forEachIndexed { i, x -> umziehen(x, "$frei$i") }; ordner -= pfad; titel -= pfad   // über einen Zwischenplatz, sonst träfe „Reise/Reise“ auf sich selbst
        k.forEachIndexed { i, x -> umziehen("$frei$i", dazu(hoch, x.substringAfterLast('/'))) }; ordner.removeAll { "\u0000" in it }; if (k.none { it.substringAfterLast('/') == pfad.substringAfterLast('/') }) ordner -= pfad }
    /** Samt Unterordnern vergessen; die Dateien darin liegen danach lose, falls es sie noch gibt */
    fun weg(pfad: String) { ordner.removeAll { unter(it, pfad) }; von.values.removeAll { unter(it, pfad) }; titel.keys.removeAll { unter(it, pfad) } }
    private fun umziehen(alt: String, neu: String) { val o = ordner.filter { unter(it, alt) }; ordner.removeAll(o.toSet()); o.forEach { anlegen(neu + it.substring(alt.length)) }; for (e in von) if (unter(e.value, alt)) e.setValue(neu + e.value.substring(alt.length)); for (k in titel.keys.filter { unter(it, alt) }) titel.remove(k)?.let { titel.putIfAbsent(neu + k.substring(alt.length), it) } }
    /** Das gewählte Titelbild, solange es noch in diesem Ordner liegt */
    fun titelVon(pfad: String): String? = titel[pfad]?.takeIf { unter(lage(it), pfad) }
    fun kinder(pfad: String): List<String> = ordner.filter { it != pfad && drueber(it) == pfad }
    fun ids(pfad: String, tief: Boolean): List<String> = von.filterValues { if (tief) unter(it, pfad) else it == pfad }.keys.toList()
    fun text() = StringBuilder("piks-ordnung 1\n").also { s -> ordner.forEach { s.append("o\t$it\n") }; von.toSortedMap().forEach { (i, p) -> s.append("f\t$i\t$p\n") }; titel.toSortedMap().forEach { (p, i) -> if (p in ordner) s.append("t\t$p\t$i\n") } }.toString()

    companion object {
        const val DATEI = "ordnung.dat"
        fun drueber(p: String) = p.substringBeforeLast('/', "")
        fun unter(p: String, oben: String) = p == oben || p.startsWith("$oben/")
        fun dazu(oben: String, name: String) = if (oben.isEmpty()) name else "$oben/$name"
        /** Ein Ordnername, der auch als echter Ordner taugt; „“ = unbrauchbar */
        fun sauber(n: String) = n.replace(Regex("[\\p{Cntrl}\\\\/:*?\"<>|]"), " ").replace(Regex("\\s+"), " ").trim().trimStart('.').trimEnd('.', ' ').take(60).trim()
        fun sauberPfad(p: String) = p.split('/', '\\').map(::sauber).filter { it.isNotEmpty() }.joinToString("/")
        /** Wohin ein Bild gehört, das mit seinem Ordner aus dem Tresor kommt: an seinen alten Platz, wenn es von dort kam, sonst in einen Ordner dieses Namens */
        fun heim(alt: String, fach: String, erlaubt: Set<String>): String { val a = alt.trim('/'); return if (a.substringBefore('/') in erlaubt && ("/$a").endsWith("/$fach")) a else "Pictures/$fach" }
        fun lies(t: String): Faecher { val f = Faecher(); val z = t.lines(); if (z.firstOrNull() != "piks-ordnung 1") throw Safe.Falsch("Diese Ordnung kennt Piks nicht."); for (l in z) { val p = l.split('\t'); if (p[0] == "o" && p.size > 1 && p[1].isNotEmpty()) f.anlegen(p[1]) else if (p[0] == "f" && p.size > 2 && p[2].isNotEmpty()) { f.anlegen(p[2]); f.von[p[1]] = p[2] } else if (p[0] == "t" && p.size > 2 && p[1].isNotEmpty()) f.titel[p[1]] = p[2] }; return f }
        /** null = nicht lesbar */
        fun laden(haupt: ByteArray, d: File): Faecher? = if (!d.exists()) Faecher() else runCatching { Safe.Offen(haupt, d).strom().use { lies(it.readBytes().toString(Charsets.UTF_8)) } }.getOrNull()
        /** Erst vollständig geschrieben und gegengelesen, dann an die Stelle der alten */
        fun sichern(haupt: ByteArray, d: File, f: Faecher) { val t = File(d.parentFile, d.name + ".teil"); try { val b = f.text().toByteArray(); val (n, sha) = Safe.schreiben(haupt, b.inputStream(), t) { "ordnung" }; if (!Safe.stimmt(haupt, t, n, sha)) throw Safe.Falsch("Der Speicher ist voll."); java.nio.file.Files.move(t.toPath(), d.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) } finally { t.delete() } }
    }
}
