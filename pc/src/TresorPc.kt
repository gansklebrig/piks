package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Eingang
import de.gansklebrig.piks.Faecher
import de.gansklebrig.piks.Safe
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Privater Bereich mit Passwort, dasselbe Format wie am Handy ([Safe]). Offen ist immer nur einer: der eigene oder eine Sicherung des Handys aus OneDrive (nur lesen).
 * Entschlüsselt wird nur im Arbeitsspeicher; das Passwort wird nie gespeichert und nie protokolliert.
 */
object TresorPc {
    class Inhalt(val id: String, val datei: File, val art: Int, val name: String, val mime: String, val datum: Long, val breite: Int, val hoehe: Int, val dauer: Long, val groesse: Long, val pfad: String)
    private val eigen get() = Orte.tresor; private val schluessel get() = File(eigen, "schluessel.txt"); private val NAME = Regex("[0-9a-f-]{36}\\.piks")
    @Volatile private var haupt: ByteArray? = null; @Volatile private var ordner: File = eigen; @Volatile private var zuletzt = 0L
    private val angaben = ConcurrentHashMap<String, Inhalt>(); private val bilder = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, ByteArray>(64, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ByteArray>?) = size > 400 })
    val offen get() = haupt != null; val fremd get() = ordner != eigen
    fun eingerichtet() = schluessel.exists()
    private fun dateien(o: File = ordner) = o.listFiles { f -> NAME.matches(f.name) }?.toList() ?: emptyList()
    fun stand(): Map<String, Any?> = mapOf("offen" to offen, "da" to eingerichtet(), "fremd" to fremd, "anzahl" to dateien(eigen).size + Eingang.briefe(eigen).size, /* Hineinlegen geht ohne Passwort */ "brief" to (Eingang.offen(eigen) != null), "wartet" to Eingang.briefe(eigen).size)
    @Synchronized fun zu() { Kammer.zu(); haupt?.fill(0); haupt = null; faecher = null; ordner = eigen; angaben.clear(); bilder.values.forEach { it.fill(0) }; bilder.clear() }
    fun genutzt() { zuletzt = System.currentTimeMillis() }
    fun ruhe() { if (offen && !Arbeit.laeuft && System.currentTimeMillis() - zuletzt > 5 * 60_000) zu() }
    private fun k(): ByteArray { genutzt(); return haupt ?: throw Grund("Der Tresor ist zu.") }

    private fun warteZeit(): Long { val n = Merk.hole<Number>("tresorFalsch", 0).toInt(); if (n < 5) return 0; val seit = System.currentTimeMillis() - Merk.hole<Number>("tresorFalschUm", 0L).toLong(); val soll = minOf(30_000L shl minOf(n - 5, 5), 600_000L); return if (seit < 0) soll else maxOf(0, soll - seit) }
    fun anlegen(pw: CharArray) {
        if (eingerichtet()) throw Grund("Es gibt schon einen Tresor."); if (pw.size < 6) throw Grund("Nimm mindestens 6 Zeichen."); if (dateien(eigen).isNotEmpty()) throw Grund("Im Tresor liegen Dateien, aber der Schlüssel fehlt.")
        val s = Safe.zufall(32); val h = Safe.einpacken(s, pw, Safe.zufall(4).joinToString("") { "%02x".format(it) }); if (Safe.auspacken(h, pw)?.contentEquals(s) != true) throw Grund("Der Schlüssel ließ sich nicht anlegen."); huelleSchreiben(h); zu(); haupt = s; if (!fremd) Kammer.auf(s); genutzt(); briefkasten()
    }
    private fun huelleSchreiben(h: Safe.Huelle) { val t = File(eigen, "schluessel.neu"); java.io.FileOutputStream(t).use { it.write(h.text().toByteArray()); it.fd.sync() }; if (Safe.Huelle.lies(t.readText()).text() != h.text()) throw Grund("Die Festplatte ist voll."); java.nio.file.Files.move(t.toPath(), schluessel.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE) }
    /** [woher] = Ordner einer Sicherung, null = der eigene Tresor */
    fun oeffnen(pw: CharArray, woher: File?) {
        warteZeit().let { if (it > 0) throw Grund("Zu viele Versuche. Bitte noch ${(it + 999) / 1000} Sekunden warten.") }
        val l = if (woher == null) listOf(schluessel) else woher.listFiles { f -> f.name.startsWith("schluessel") && f.name.endsWith(".txt") }?.sortedByDescending { it.lastModified() } ?: emptyList(); if (l.none { it.exists() }) throw Grund("Hier fehlt die Schlüsseldatei.")
        val s = l.firstNotNullOfOrNull { f -> runCatching { Safe.auspacken(Safe.Huelle.lies(f.readText()), pw) }.getOrNull() }
        if (s == null) { Merk.setze("tresorFalsch", Merk.hole<Number>("tresorFalsch", 0).toInt() + 1); Merk.setze("tresorFalschUm", System.currentTimeMillis()); throw Grund("Das Passwort stimmt nicht.") }
        Merk.setze("tresorFalsch", 0); zu(); ordner = woher ?: eigen; haupt = s; if (!fremd) Kammer.auf(s); genutzt(); briefkasten()
    }
    private fun briefkasten() { if (!fremd) try { Eingang.schloss(k(), eigen) } catch (e: Exception) { protokoll("Briefkasten", e) } }
    /** Was ohne Passwort hineingelegt wurde, jetzt richtig einsortieren */
    fun einsortieren(melde: (String, Float) -> Unit, ab: () -> Boolean): Int { if (fremd) return 0; val s = k().clone(); try { return Eingang.leeren(s, eigen, { ab() || !offen }, { genutzt(); melde("Neues wird einsortiert", it) }) { m -> ordnen(s) { x -> m.forEach { (p, i) -> x.legen(i, p) } } } } finally { s.fill(0) } }
    fun neuesPasswort(alt: CharArray, neu: CharArray) { if (fremd) throw Grund("Das geht nur beim eigenen Tresor."); if (neu.size < 6) throw Grund("Nimm mindestens 6 Zeichen."); val h = Safe.Huelle.lies(schluessel.readText()); warteZeit().let { if (it > 0) throw Grund("Zu viele Versuche. Bitte kurz warten.") }; val s = Safe.auspacken(h, alt) ?: throw Grund("Das bisherige Passwort stimmt nicht."); val n = Safe.einpacken(s, neu, h.kennung); if (Safe.auspacken(n, neu)?.contentEquals(s) != true) throw Grund("Das neue Passwort ließ sich nicht setzen."); huelleSchreiben(n) }

    // ---------- Sicherungen des Handys im OneDrive-Ordner ----------
    private fun oben() = listOf("OneDrive", "OneDriveConsumer", "OneDriveCommercial").mapNotNull { System.getenv(it) }.filter { it.isNotBlank() }.map { File(it) }.distinct() + listOfNotNull(System.getProperty("piks.onedrive")?.let { File(it) })
    /** Was dort liegt, lädt Windows von selbst hoch */
    fun inOneDrive(f: File) = oben().any { val o = it.canonicalFile; val z = f.canonicalFile; z == o || z.startsWith(o) }
    fun sicherungen(): List<File> { val o = oben(); val aus = LinkedHashSet<File>()
        for (r in o) for (apps in listOf("Apps", "Anwendungen", "Applications")) File(r, apps).listFiles { f -> f.isDirectory }?.forEach { a -> for (t in listOf("Piks/Tresor", "Tresor")) File(a, t).listFiles { f -> f.isDirectory }?.forEach { if (istSicherung(it)) aus += it } }; return aus.toList() }
    fun istSicherung(f: File) = f.listFiles()?.let { l -> l.any { it.name.startsWith("schluessel") } && l.any { NAME.matches(it.name) } } ?: false
    fun beschreiben(o: File): Map<String, Any?> { val l = dateien(o); val f = l.filter { Bestand.fern(it) }; return mapOf("ort" to o.path, "name" to o.name, "anzahl" to l.size, "groesse" to l.sumOf { it.length() }, "fern" to f.size, "fernGroesse" to f.sumOf { it.length() }) }

    // ---------- Lesen ----------
    private fun lies(f: File, o: Safe.Offen): Inhalt { val j = J(Js.lies(o.angaben)); return Inhalt(f.name.removeSuffix(Safe.ENDUNG), f, j.i("a"), j.s("n"), j.s("m"), j.l("d"), j.i("b"), j.i("h"), j.l("l"), o.laenge, j.s("p")) }
    fun liste(): List<Inhalt> { val s = k(); return dateien().parallelStream().map { f -> angaben[f.name] ?: runCatching { Safe.Offen(s, f).use { lies(f, it) } }.onSuccess { angaben[f.name] = it }.onFailure { protokoll("Eine Tresordatei ist nicht lesbar: ${it.message}") }.getOrNull() }.toList().filterNotNull().sortedByDescending { it.datum }.also { if (!fremd) Kammer.melden(it) } }
    fun inhalt(id: String): Inhalt { if (!NAME.matches(id + Safe.ENDUNG)) throw Grund("Diese Datei gibt es nicht."); val s = k(); return angaben["$id.piks"] ?: File(ordner, "$id.piks").let { f -> Safe.Offen(s, f).use { lies(f, it) } } }
    fun offenFuer(id: String): Safe.Offen { val i = inhalt(id); return Safe.Offen(k(), i.datei) }
    /** Als JPEG, höchstens [kante] groß; [adresse] = eigene Adresse, von der ffmpeg das Entschlüsselte liest, ohne dass etwas auf die Platte kommt */
    fun bild(id: String, kante: Int, adresse: String): ByteArray = bilder.getOrPut("$id/$kante") { val i = inhalt(id); val b = if (i.art == VIDEO) Bilder.ausQuelle(adresse, minOf(1000L, i.dauer / 3), kante) else { val roh = Safe.Offen(k(), i.datei).strom().use { it.readBytes() }; try { Bilder.ausSpeicher(roh, i.name, kante) ?: Bilder.ausQuelle(adresse, 0, kante) } finally { roh.fill(0) } }; ByteArrayOutputStream().also { Bilder.jpeg(b, .88f, it) }.toByteArray() }

    // ---------- Ordner ----------
    @Volatile private var faecher: Faecher? = null
    /** Die Sicherung des Handys führt die Ordnung unter einem Namen je Stand; der neueste gilt */
    private fun ordnungDatei(): File = if (!fremd) File(eigen, Faecher.DATEI) else ordner.listFiles { f -> f.name.startsWith("ordnung-") && f.name.endsWith(".dat") && !Bestand.fern(f) }?.maxByOrNull { it.lastModified() } ?: File(ordner, Faecher.DATEI)
    @Synchronized fun faecher(): Faecher = faecher ?: (Faecher.laden(k(), ordnungDatei()) ?: Faecher()).also { faecher = it }
    @Synchronized fun ordnen(s: ByteArray = k(), tun: (Faecher) -> Unit) { frei(); val f = Faecher.laden(s, ordnungDatei()) ?: Faecher(); val vor = f.text(); tun(f); if (f.text() != vor) Faecher.sichern(s, ordnungDatei(), f); if (offen) faecher = f }
    private fun name(n: String) = Faecher.sauber(n).ifEmpty { throw Grund("Dieser Name geht nicht.") }
    fun fachNeu(oben: String, n: String): String { val p = Faecher.dazu(oben, name(n)); ordnen { it.anlegen(p) }; return p }
    fun fachName(p: String, n: String): String { val s = name(n); var z = p; ordnen { z = it.umbenennen(p, s) }; return z }
    /** Kam der ganze Ordner von diesem PC, der Platz, an dem er lag; sonst null */
    fun alterPlatz(fach: String): File? { if (fremd) return null; val f = faecher(); val l = f.ids(fach, true).mapNotNull { runCatching { inhalt(it) }.getOrNull() }; if (l.isEmpty()) return null; val wurzeln = l.map { i -> wurzel(i, f.lage(i.id), fach) ?: return null }.distinct(); return wurzeln.singleOrNull()?.takeIf { it.parentFile?.isDirectory == true } }
    private fun wurzel(i: Inhalt, lage: String, fach: String): File? { var d = File(i.pfad); if (i.pfad.isEmpty() || !d.isAbsolute) return null; var p = lage; while (true) { if (Faecher.sauber(d.name) != p.substringAfterLast('/')) return null; if (p == fach) return d; d = d.parentFile ?: return null; p = Faecher.drueber(p) } }

    // ---------- Angefangene Filme ----------
    /** Stehen verschlüsselt in `filme.dat`: Schon ein Titel oder Dateiname kann etwas verraten */
    private val filmDatei get() = File(eigen, "filme.dat")
    private fun filme(): LinkedHashMap<String, Any?> = if (fremd || !filmDatei.exists()) LinkedHashMap() else LinkedHashMap(J(Safe.Offen(k(), filmDatei).strom().use { Js.lies(it.readBytes().toString(Charsets.UTF_8)) }).m)
    @Synchronized private fun filme(m: Map<String, Any?>) { frei(); val s = k(); val t = File(eigen, "filme.dat.teil"); try { val b = Js.text(m).toByteArray(); val (n, sha) = Safe.schreiben(s, b.inputStream(), t) { "filme" }; if (!Safe.stimmt(s, t, n, sha)) throw Grund("Die Festplatte ist voll."); java.nio.file.Files.move(t.toPath(), filmDatei.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) } finally { t.delete() } }
    @Synchronized fun filmSichern(n: String, titel: String, plan: Any?) = filme(filme().also { it[n] = mapOf("titel" to titel, "plan" to plan, "zeit" to System.currentTimeMillis()) })
    @Synchronized fun filmWeg(n: String): Boolean { if (!offen || fremd) return false; val m = filme(); if (m.remove(n) == null) return false; filme(m); return true }
    fun filmLesen(n: String): Any? = if (!offen || fremd) null else filme()[n]
    fun filmListe(): List<Map<String, Any?>> = if (fremd) emptyList() else runCatching { filme() }.onFailure { protokoll("Angefangene Filme im Tresor", it) }.getOrDefault(LinkedHashMap()).filterKeys { it != MOMENTE }.map { (n, x) -> val j = J(x); val l = j.j("plan").a("l"); mapOf("name" to n, "titel" to j.s("titel"), "zeit" to j.l("zeit"), "stuecke" to l.size, "bild" to l.firstOrNull()?.let { J(it).s("id") }) }.sortedByDescending { it["zeit"] as Long }

    // ---------- Markierte Momente ----------
    /** Stehen verschlüsselt in `filme.dat` unter diesem Namen, kein Film heißt so */
    private const val MOMENTE = "*momente"
    fun momente(): Map<String, Any?> = if (fremd || !offen) emptyMap() else runCatching { J(filme()[MOMENTE]).m }.getOrDefault(emptyMap())
    @Synchronized fun moment(id: String, l: List<Any?>) { if (!offen || fremd) return; val m = LinkedHashMap(momente()); if (l.isEmpty()) m.remove(id) else m[id] = l; filme(filme().also { it[MOMENTE] = m }) }

    // ---------- Hinein und heraus ----------
    private fun frei() { if (fremd) throw Grund("Die Sicherung vom Handy lässt sich hier nur ansehen und herausholen.") }
    /** Erst liegt die geprüfte Kopie im Tresor, dann geht das Original in den Papierkorb */
    fun hinein(l: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean, ziel: (Ding) -> String = { "" }): String { if (!offen || fremd) return briefe(l, melde, ab, ziel); val s = k().clone(); val gesamt = l.sumOf { it.groesse }.coerceAtLeast(1); var n = 0L; val neu = ArrayList<Pair<Ding, File>>()
        try { for (d in l) { if (d.fern) throw Grund("„${d.name}“ liegt nur in OneDrive. Hol die Datei zuerst auf den PC."); val f = File(eigen, java.util.UUID.randomUUID().toString() + Safe.ENDUNG); val t = File(eigen, f.name + ".teil")
            try { val (m, sha) = d.datei.inputStream().buffered(1 shl 16).use { i -> Safe.schreiben(s, i, t, ab, { melde("„${d.name}“ wird verschlüsselt", (n + it * .8f) / gesamt) }) { angabe(d) } }
                if (m == 0L || m != d.datei.length() || !Safe.stimmt(s, t, m, sha)) throw Grund("„${d.name}“ ließ sich nicht sicher kopieren. Es wurde nichts verändert."); if (!t.renameTo(f)) throw Grund("Die Festplatte ist voll."); neu += d to f; n += d.groesse } finally { t.delete() } } }
        catch (e: Throwable) { neu.forEach { it.second.delete() }; s.fill(0); throw e }
        melde("Die Originale kommen in den Papierkorb", 1f); val weg = ArrayList<String>(); val wo = LinkedHashMap<String, ArrayList<String>>(); var fehler = ""
        for ((d, f) in neu) try { Fenster.papierkorb(d.datei); weg += d.id; ziel(d).let { p -> if (p.isNotEmpty()) wo.getOrPut(p) { ArrayList() } += f.name.removeSuffix(Safe.ENDUNG) } } catch (e: Grund) { f.delete(); fehler = e.message ?: "" }
        try { if (wo.isNotEmpty()) ordnen(s) { x -> wo.forEach { (p, i) -> x.legen(i, p) } } } finally { s.fill(0) }
        Bestand.weg(weg); weg.forEach { Bestand.spurenWeg(it) }; if (fehler.isNotEmpty()) throw Grund(fehler + if (weg.isNotEmpty()) " ${weg.size} andere liegen jetzt im Tresor." else "")
        return if (weg.size == 1) "Eine Datei liegt jetzt im Tresor." else "${weg.size} Dateien liegen jetzt im Tresor." }
    /** Ohne Passwort: verschlossen in den Briefkasten, beim nächsten Öffnen einsortiert */
    private fun briefe(l: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean, ziel: (Ding) -> String): String { val schloss = Eingang.offen(eigen) ?: throw Grund("Öffne den Tresor einmal, danach geht das ohne Passwort."); val gesamt = l.sumOf { it.groesse }.coerceAtLeast(1); var n = 0L; val neu = ArrayList<Pair<Ding, File>>()
        try { for (d in l) { if (d.fern) throw Grund("„${d.name}“ liegt nur in OneDrive. Hol die Datei zuerst auf den PC."); val (f, m) = d.datei.inputStream().buffered(1 shl 16).use { i -> Eingang.legen(schloss, eigen, ziel(d), i, ab, { melde("„${d.name}“ wird verschlüsselt", (n + it * .8f) / gesamt) }) { angabe(d) } }; neu += d to f; if (m == 0L || m != d.datei.length()) throw Grund("„${d.name}“ ließ sich nicht sicher kopieren. Es wurde nichts verändert."); n += d.groesse } } catch (e: Throwable) { neu.forEach { Eingang.weg(it.second) }; throw e }
        melde("Die Originale kommen in den Papierkorb", 1f); val weg = ArrayList<String>(); var fehler = ""; for ((d, f) in neu) try { Fenster.papierkorb(d.datei); weg += d.id } catch (e: Grund) { Eingang.weg(f); fehler = e.message ?: "" }
        Bestand.weg(weg); weg.forEach { Bestand.spurenWeg(it) }; if (fehler.isNotEmpty()) throw Grund(fehler + if (weg.isNotEmpty()) " ${weg.size} andere liegen jetzt im Tresor." else ""); return if (weg.size == 1) "Eine Datei liegt jetzt im Tresor." else "${weg.size} Dateien liegen jetzt im Tresor." }
    private fun angabe(d: Ding) = Js.text(mapOf("n" to d.name.take(200), "p" to d.ordner.take(300), "d" to d.datum, "m" to mime(d), "a" to d.art, "b" to d.breite, "h" to d.hoehe, "l" to d.dauer))
    /** Ein fertiger Film aus [Kammer]: gleich verschlüsselt ablegen, auch wenn der Tresor inzwischen zu ist. [s] = Hauptschlüssel */
    fun filmHinein(s: ByteArray, f: Kammer.Fach, name: String, wohin: String, b: Int, h: Int, dauer: Long, ab: () -> Boolean, fort: (Float) -> Unit, art: Int = VIDEO, datum: Long = System.currentTimeMillis()): String { val id = java.util.UUID.randomUUID().toString(); val z = File(eigen, "$id.piks"); val t = File(eigen, "$id.piks.teil")
        try { val (n, sha) = f.ein().buffered(1 shl 17).use { i -> Safe.schreiben(s, i, t, ab, { fort(it.toFloat() / maxOf(1, f.laenge)) }) { Js.text(mapOf("n" to name, "p" to "", "d" to datum, "m" to if (art == BILD) "image/jpeg" else "video/mp4", "a" to art, "b" to b, "h" to h, "l" to dauer)) } }; if (n != f.laenge || n < 500 || !Safe.stimmt(s, t, n, sha) || !t.renameTo(z)) throw Grund("Der Film ließ sich nicht im Tresor ablegen. Ist die Festplatte voll?") } finally { t.delete() }
        if (wohin.isNotEmpty() && !fremd) runCatching { ordnen(s) { it.legen(listOf(id), wohin) } }.onFailure { protokoll("Film einordnen", it) }; return id }
    /** Ordner, in dem die meisten dieser Aufnahmen liegen */
    fun ordnerVon(ids: List<String>): String = if (fremd || !offen) "" else faecher().let { f -> ids.groupingBy { f.lage(it) }.eachCount().maxByOrNull { it.value }?.key ?: "" }
    private fun mime(d: Ding): String = when (val e = d.datei.extension.lowercase()) { "jpg", "jpeg" -> "image/jpeg"; "mov" -> "video/quicktime"; "mkv" -> "video/x-matroska"; "3gp" -> "video/3gpp"; "tif" -> "image/tiff"; else -> (if (d.art == VIDEO) "video/" else "image/") + e }
    /** Schreibt die Dateien offen nach [ziel]; beim eigenen Tresor wandert die verschlüsselte danach in den Papierkorb */
    /** [fach]: ein ganzer Ordner, er entsteht samt Unterordnern in [ziel0] neu */
    fun heraus(ids0: List<String>, ziel0: File, melde: (String, Float) -> Unit, ab: () -> Boolean, fach: String? = null): List<Ding> { var ziel = ziel0; val fa = faecher(); val da = dateien().mapTo(HashSet()) { it.name.removeSuffix(Safe.ENDUNG) }; val ids = if (fach == null) ids0 else fa.ids(fach, true).filter { it in da }; val weg = ArrayList<String>()
        val s = k().clone(); ziel.mkdirs(); val l = ids.map { inhalt(it) }; val gesamt = l.sumOf { it.groesse }.coerceAtLeast(1); var n = 0L; val war = fremd; val aus = ArrayList<Ding>()
        for (i in l) { if (ab()) break; if (fach != null) { ziel = File(ziel0, fach.substringAfterLast('/') + fa.lage(i.id).substring(fach.length)); ziel.mkdirs() }; val name = i.name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trimEnd('.', ' ').ifEmpty { "Bild" }; val z = Foto.frei(ziel, name.substringBeforeLast('.', name), name.substringAfterLast('.', "jpg")); val t = File(ziel, z.name + ".teil")
            try { var m = 0L; Safe.Offen(s, i.datei).strom().use { e -> t.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { val x = e.read(b); if (x < 0) break; o.write(b, 0, x); m += x; melde("„${i.name}“ wird herausgeholt", (n + m).toFloat() / gesamt); if (ab()) throw InterruptedException("abgebrochen") }; o.fd.sync() } }; if (m != i.groesse || !t.renameTo(z)) throw Grund("„${i.name}“ ließ sich nicht herausholen.") } finally { t.delete() }
            if (i.datum > 0) z.setLastModified(i.datum); aus += Bestand.dazu(z); if (!war) { runCatching { Fenster.papierkorb(i.datei) }.onFailure { i.datei.delete() }; angaben.remove(i.datei.name); weg += i.id }; n += i.groesse }
        if (!war && (weg.isNotEmpty() || fach != null)) ordnen(s) { x -> x.legen(weg, ""); if (fach != null && weg.size == l.size) x.weg(fach) }; s.fill(0); return aus }
    fun loeschen(ids: List<String>) { frei(); for (id in ids) { val i = inhalt(id); Fenster.papierkorb(i.datei); angaben.remove(i.datei.name) }; ordnen { it.legen(ids, "") } }
}
