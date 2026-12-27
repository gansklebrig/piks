package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Safe
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Privater Bereich mit Passwort, dasselbe Format wie am Handy ([Safe]). Offen ist immer nur einer: der eigene oder eine Sicherung des Handys aus OneDrive (nur lesen).
 * Entschlüsselt wird nur im Arbeitsspeicher; das Passwort wird nie gespeichert und nie protokolliert.
 */
object TresorPc {
    class Inhalt(val id: String, val datei: File, val art: Int, val name: String, val mime: String, val datum: Long, val breite: Int, val hoehe: Int, val dauer: Long, val groesse: Long)
    private val eigen get() = Orte.tresor; private val schluessel get() = File(eigen, "schluessel.txt"); private val NAME = Regex("[0-9a-f-]{36}\\.piks")
    @Volatile private var haupt: ByteArray? = null; @Volatile private var ordner: File = eigen; @Volatile private var zuletzt = 0L
    private val angaben = ConcurrentHashMap<String, Inhalt>(); private val bilder = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, ByteArray>(64, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ByteArray>?) = size > 400 })
    val offen get() = haupt != null; val fremd get() = ordner != eigen
    fun eingerichtet() = schluessel.exists()
    private fun dateien(o: File = ordner) = o.listFiles { f -> NAME.matches(f.name) }?.toList() ?: emptyList()
    fun stand(): Map<String, Any?> = mapOf("offen" to offen, "da" to eingerichtet(), "fremd" to fremd, "anzahl" to dateien(eigen).size)
    @Synchronized fun zu() { haupt?.fill(0); haupt = null; ordner = eigen; angaben.clear(); bilder.values.forEach { it.fill(0) }; bilder.clear() }
    fun genutzt() { zuletzt = System.currentTimeMillis() }
    fun ruhe() { if (offen && !Arbeit.laeuft && System.currentTimeMillis() - zuletzt > 5 * 60_000) zu() }
    private fun k(): ByteArray { genutzt(); return haupt ?: throw Grund("Der Tresor ist zu.") }

    private fun warteZeit(): Long { val n = Merk.hole<Number>("tresorFalsch", 0).toInt(); if (n < 5) return 0; val seit = System.currentTimeMillis() - Merk.hole<Number>("tresorFalschUm", 0L).toLong(); val soll = minOf(30_000L shl minOf(n - 5, 5), 600_000L); return if (seit < 0) soll else maxOf(0, soll - seit) }
    fun anlegen(pw: CharArray) {
        if (eingerichtet()) throw Grund("Es gibt schon einen Tresor."); if (pw.size < 6) throw Grund("Nimm mindestens 6 Zeichen."); if (dateien(eigen).isNotEmpty()) throw Grund("Im Tresor liegen Dateien, aber der Schlüssel fehlt.")
        val s = Safe.zufall(32); val h = Safe.einpacken(s, pw, Safe.zufall(4).joinToString("") { "%02x".format(it) }); if (Safe.auspacken(h, pw)?.contentEquals(s) != true) throw Grund("Der Schlüssel ließ sich nicht anlegen."); huelleSchreiben(h); zu(); haupt = s; genutzt()
    }
    private fun huelleSchreiben(h: Safe.Huelle) { val t = File(eigen, "schluessel.neu"); java.io.FileOutputStream(t).use { it.write(h.text().toByteArray()); it.fd.sync() }; if (Safe.Huelle.lies(t.readText()).text() != h.text()) throw Grund("Die Festplatte ist voll."); java.nio.file.Files.move(t.toPath(), schluessel.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE) }
    /** [woher] = Ordner einer Sicherung, null = der eigene Tresor */
    fun oeffnen(pw: CharArray, woher: File?) {
        warteZeit().let { if (it > 0) throw Grund("Zu viele Versuche. Bitte noch ${(it + 999) / 1000} Sekunden warten.") }
        val l = if (woher == null) listOf(schluessel) else woher.listFiles { f -> f.name.startsWith("schluessel") && f.name.endsWith(".txt") }?.sortedByDescending { it.lastModified() } ?: emptyList(); if (l.none { it.exists() }) throw Grund("Hier fehlt die Schlüsseldatei.")
        val s = l.firstNotNullOfOrNull { f -> runCatching { Safe.auspacken(Safe.Huelle.lies(f.readText()), pw) }.getOrNull() }
        if (s == null) { Merk.setze("tresorFalsch", Merk.hole<Number>("tresorFalsch", 0).toInt() + 1); Merk.setze("tresorFalschUm", System.currentTimeMillis()); throw Grund("Das Passwort stimmt nicht.") }
        Merk.setze("tresorFalsch", 0); zu(); ordner = woher ?: eigen; haupt = s; genutzt()
    }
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
    private fun lies(f: File, o: Safe.Offen): Inhalt { val j = J(Js.lies(o.angaben)); return Inhalt(f.name.removeSuffix(Safe.ENDUNG), f, j.i("a"), j.s("n"), j.s("m"), j.l("d"), j.i("b"), j.i("h"), j.l("l"), o.laenge) }
    fun liste(): List<Inhalt> { val s = k(); return dateien().parallelStream().map { f -> angaben[f.name] ?: runCatching { Safe.Offen(s, f).use { lies(f, it) } }.onSuccess { angaben[f.name] = it }.onFailure { protokoll("Eine Tresordatei ist nicht lesbar: ${it.message}") }.getOrNull() }.toList().filterNotNull().sortedByDescending { it.datum } }
    fun inhalt(id: String): Inhalt { if (!NAME.matches(id + Safe.ENDUNG)) throw Grund("Diese Datei gibt es nicht."); val s = k(); return angaben["$id.piks"] ?: File(ordner, "$id.piks").let { f -> Safe.Offen(s, f).use { lies(f, it) } } }
    fun offenFuer(id: String): Safe.Offen { val i = inhalt(id); return Safe.Offen(k(), i.datei) }
    /** Als JPEG, höchstens [kante] groß; [adresse] = eigene Adresse, von der ffmpeg das Entschlüsselte liest, ohne dass etwas auf die Platte kommt */
    fun bild(id: String, kante: Int, adresse: String): ByteArray = bilder.getOrPut("$id/$kante") { val i = inhalt(id); val b = if (i.art == VIDEO) Bilder.ausQuelle(adresse, minOf(1000L, i.dauer / 3), kante) else { val roh = Safe.Offen(k(), i.datei).strom().use { it.readBytes() }; try { Bilder.ausSpeicher(roh, i.name, kante) ?: Bilder.ausQuelle(adresse, 0, kante) } finally { roh.fill(0) } }; ByteArrayOutputStream().also { Bilder.jpeg(b, .88f, it) }.toByteArray() }

    // ---------- Hinein und heraus ----------
    private fun frei() { if (fremd) throw Grund("Die Sicherung vom Handy lässt sich hier nur ansehen und herausholen.") }
    /** Erst liegt die geprüfte Kopie im Tresor, dann geht das Original in den Papierkorb */
    fun hinein(l: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean): String { val s = k().clone(); frei(); val gesamt = l.sumOf { it.groesse }.coerceAtLeast(1); var n = 0L; val neu = ArrayList<Pair<Ding, File>>()
        try { for (d in l) { if (d.fern) throw Grund("„${d.name}“ liegt nur in OneDrive. Hol die Datei zuerst auf den PC."); val f = File(eigen, java.util.UUID.randomUUID().toString() + Safe.ENDUNG); val t = File(eigen, f.name + ".teil")
            try { val (m, sha) = d.datei.inputStream().buffered(1 shl 16).use { i -> Safe.schreiben(s, i, t, ab, { melde("„${d.name}“ wird verschlüsselt", (n + it * .8f) / gesamt) }) { Js.text(mapOf("n" to d.name.take(200), "p" to d.ordner.take(300), "d" to d.datum, "m" to mime(d), "a" to d.art, "b" to d.breite, "h" to d.hoehe, "l" to d.dauer)) } }
                if (m == 0L || m != d.datei.length() || !Safe.stimmt(s, t, m, sha)) throw Grund("„${d.name}“ ließ sich nicht sicher kopieren. Es wurde nichts verändert."); if (!t.renameTo(f)) throw Grund("Die Festplatte ist voll."); neu += d to f; n += d.groesse } finally { t.delete() } } }
        catch (e: Throwable) { neu.forEach { it.second.delete() }; throw e } finally { s.fill(0) }
        melde("Die Originale kommen in den Papierkorb", 1f); val weg = ArrayList<String>(); var fehler = ""
        for ((d, f) in neu) try { Fenster.papierkorb(d.datei); weg += d.id } catch (e: Grund) { f.delete(); fehler = e.message ?: "" }
        Bestand.weg(weg); weg.forEach { Bestand.spurenWeg(it) }; if (fehler.isNotEmpty()) throw Grund(fehler + if (weg.isNotEmpty()) " ${weg.size} andere liegen jetzt im Tresor." else "")
        return if (weg.size == 1) "Eine Datei liegt jetzt im Tresor." else "${weg.size} Dateien liegen jetzt im Tresor." }
    private fun mime(d: Ding): String = when (val e = d.datei.extension.lowercase()) { "jpg", "jpeg" -> "image/jpeg"; "mov" -> "video/quicktime"; "mkv" -> "video/x-matroska"; "3gp" -> "video/3gpp"; "tif" -> "image/tiff"; else -> (if (d.art == VIDEO) "video/" else "image/") + e }
    /** Schreibt die Dateien offen nach [ziel]; beim eigenen Tresor wandert die verschlüsselte danach in den Papierkorb */
    fun heraus(ids: List<String>, ziel: File, melde: (String, Float) -> Unit, ab: () -> Boolean): List<Ding> { val s = k().clone(); ziel.mkdirs(); val l = ids.map { inhalt(it) }; val gesamt = l.sumOf { it.groesse }.coerceAtLeast(1); var n = 0L; val war = fremd; val aus = ArrayList<Ding>()
        for (i in l) { if (ab()) break; val name = i.name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trimEnd('.', ' ').ifEmpty { "Bild" }; val z = Foto.frei(ziel, name.substringBeforeLast('.', name), name.substringAfterLast('.', "jpg")); val t = File(ziel, z.name + ".teil")
            try { var m = 0L; Safe.Offen(s, i.datei).strom().use { e -> t.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { val x = e.read(b); if (x < 0) break; o.write(b, 0, x); m += x; melde("„${i.name}“ wird herausgeholt", (n + m).toFloat() / gesamt); if (ab()) throw InterruptedException("abgebrochen") }; o.fd.sync() } }; if (m != i.groesse || !t.renameTo(z)) throw Grund("„${i.name}“ ließ sich nicht herausholen.") } finally { t.delete() }
            if (i.datum > 0) z.setLastModified(i.datum); aus += Bestand.dazu(z); if (!war) { runCatching { Fenster.papierkorb(i.datei) }.onFailure { i.datei.delete() }; angaben.remove(i.datei.name) }; n += i.groesse }
        return aus }
    fun loeschen(ids: List<String>) { frei(); for (id in ids) { val i = inhalt(id); Fenster.papierkorb(i.datei); angaben.remove(i.datei.name) } }
}
