package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Draht
import de.gansklebrig.piks.Einklang
import java.io.File
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Verbindung zum eigenen Handy im WLAN. Dieser PC ruft an, das Handy hört zu (siehe [Draht]); so braucht die Windows-Firewall keine Ausnahme.
 * Läuft auf einem eigenen Faden: suchen, abgleichen, holen, bringen. Keine Seite löscht je eine Datei der anderen.
 */
object Handy {
    private val ablage = File(Orte.daten, "handy.json"); private var j: MutableMap<String, Any?> = LinkedHashMap()
    @Volatile var verbunden = false; private set; @Volatile private var text = ""; @Volatile private var anteil = -1f; @Volatile private var fassung = 0; @Volatile private var schluss = false; @Volatile private var sofort = false; @Volatile private var abgleichFaellig = true
    @Volatile private var fragen: List<Einklang.Frage> = emptyList(); @Volatile private var ergebnis = ""
    private val gekoppelt get() = synchronized(this) { (j["schein"] as? String)?.isNotEmpty() == true }
    private fun s(k: String) = synchronized(this) { j[k] as? String ?: "" }
    @Synchronized private fun setze(vararg p: Pair<String, Any?>) { for ((k, v) in p) j[k] = v; ablage.sicherSchreiben(Js.text(j)); fassung++ }
    @Synchronized private fun warte(): List<String> = (j["schlange"] as? List<*>)?.filterIsInstance<String>() ?: emptyList()
    fun ordner() = File(Merk.filme(), "Vom Handy")
    fun stand() = mapOf("fassung" to fassung, "da" to gekoppelt, "verbunden" to verbunden, "name" to s("name"), "text" to text, "anteil" to anteil, "zuletzt" to (synchronized(this) { (j["zuletzt"] as? Number)?.toLong() } ?: 0L), "wartet" to warte().size, "fragen" to fragen.map { mapOf("a" to it.a, "b" to it.b, "handy" to it.nameA, "pc" to it.nameB) }, "ergebnis" to ergebnis)

    fun laden() { j = runCatching { @Suppress("UNCHECKED_CAST") (Js.lies(ablage.readText()) as Map<String, Any?>).toMutableMap() }.getOrElse { LinkedHashMap() } }
    fun los() { Thread({ while (!schluss) { try { if (gekoppelt) runde() else warten(1000) } catch (e: InterruptedException) { break } catch (e: java.io.IOException) { /* gerade nicht erreichbar */ } catch (e: Throwable) { protokoll("Handy", e) }; ab(); if (gekoppelt) warten(3500) } }, "handy").apply { isDaemon = true; start() } }
    private fun ab() { verbunden = false; text = ""; anteil = -1f }
    private fun warten(ms: Long) { val bis = System.currentTimeMillis() + ms; while (!sofort && !schluss && System.currentTimeMillis() < bis) Thread.sleep(100); sofort = false }
    fun halt() { schluss = true }
    /** Gerade geht eine Datei hin oder her */ val uebertraegt get() = verbunden && (text.startsWith("Holt") || text.startsWith("Bringt"))

    // ---------- Finden ----------
    private val fest get() = System.getProperty("piks.handy")?.let { InetSocketAddress(it.substringBefore(':'), it.substringAfter(':').toInt()) }; private var letzteSuche = 0L
    /** Alle Rechner im eigenen Netz, die auf dem Piks-Anschluss antworten */
    private fun suche(): List<InetSocketAddress> { fest?.let { return listOf(it) }; val l = LinkedHashSet<String>()
        for (n in NetworkInterface.getNetworkInterfaces().toList()) { if (!n.isUp || n.isLoopback || n.isPointToPoint) continue; for (a in n.interfaceAddresses) { val x = a.address as? Inet4Address ?: continue; if (!x.isSiteLocalAddress) continue; val bits = maxOf(24, a.networkPrefixLength.toInt()); if (bits > 30) continue
            val roh = x.address.fold(0) { s, b -> (s shl 8) or (b.toInt() and 255) }; val netz = roh and (-1 shl (32 - bits)); for (i in 1 until (1 shl (32 - bits)) - 1) { val q = netz + i; if (q != roh) l += "${q ushr 24 and 255}.${q ushr 16 and 255}.${q ushr 8 and 255}.${q and 255}" } } }
        val o = ConcurrentLinkedQueue<InetSocketAddress>(); val pool = Executors.newFixedThreadPool(64) { Thread(it).apply { isDaemon = true } }; for (h in l.take(1024)) pool.execute { runCatching { Socket().use { it.connect(InetSocketAddress(h, Draht.PORT), 600) }; o += InetSocketAddress(h, Draht.PORT) } }; pool.shutdown(); pool.awaitTermination(20, TimeUnit.SECONDS); return o.toList() }

    // ---------- Koppeln ----------
    /** [adresse] nur, wenn das Handy sich nicht von selbst finden lässt */
    fun koppeln(eingabe: String, adresse: String, melde: (String, Float) -> Unit, abbruch: () -> Boolean): String {
        val c = Draht.codeLesen(eingabe); if (c.length != 8) throw Grund("Der Code hat acht Zeichen. Er steht am Handy unter „Mein PC“."); melde("Piks sucht dein Handy", -1f)
        val von = if (adresse.isBlank()) null else { if (!Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(adresse.trim())) throw Grund("Die Adresse sieht so aus: 192.168.0.23"); InetSocketAddress(adresse.trim(), Draht.PORT) }
        var falsch = false; for (versuch in 0 until 3) { for (h in if (von != null) listOf(von) else suche()) { if (abbruch()) throw InterruptedException(); if (!Draht.eigenesNetz(h.address ?: continue)) continue
            try { Draht.Anruf(h, null).use { a -> val e = Draht.zufall(16); melde("Handy gefunden, der Code wird geprüft", -1f); val r = J(Js.lies(a.frage(Js.text(mapOf("was" to "koppeln", "einmal" to e, "beweis" to Draht.beweis(c, e, "pc", a.zertifikat), "name" to rechnername()))).kopf)); if (!r.b("ok")) { falsch = true; return@use }
                // Auch das Handy muss den Code kennen, sonst sitzt jemand dazwischen
                if (!Draht.gleich(r.s("beweis"), Draht.beweis(c, e, "handy", a.zertifikat))) { falsch = true; return@use }
                synchronized(this) { j = LinkedHashMap() }; fragen = emptyList(); setze("schein" to r.s("schein"), "abdruck" to a.zertifikat, "name" to r.s("name").take(60).ifBlank { "Handy" }, "ort" to h.address.hostAddress); abgleichFaellig = true; sofort = true; return "Verbunden mit ${s("name")}" } } catch (e: java.io.IOException) { protokoll("Koppeln mit ${h.address.hostAddress}: ${e.javaClass.simpleName}") } }
            if (falsch) throw Grund("Der Code passt nicht. Am Handy steht vielleicht schon ein neuer."); Thread.sleep(800) }
        throw Grund("Piks findet dein Handy nicht. Ist es im selben WLAN, und ist dort „Mein PC“ offen? Im Gastnetz dürfen sich Geräte nicht sehen. Sonst tippe unten die Adresse ein, die am Handy steht.")
    }
    private fun rechnername() = (System.getenv("COMPUTERNAME") ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull() ?: "PC").take(40)
    fun trennen() { val alt = synchronized(this) { LinkedHashMap(j) }; synchronized(this) { j = LinkedHashMap() }; fragen = emptyList(); setze(); ab(); Thread { runCatching { Draht.Anruf(ort(alt["ort"] as String), alt["abdruck"] as String).use { it.frage(Js.text(mapOf("was" to "hallo", "schein" to alt["schein"]))); it.frage("""{"was":"tschuess"}""") } } }.start() }
    private fun ort(s: String) = fest ?: InetSocketAddress(s, Draht.PORT)

    // ---------- Eine Verbindung, solange sie hält ----------
    private fun anrufen(): Draht.Anruf? { val abdruck = s("abdruck"); fun hallo(h: InetSocketAddress): Draht.Anruf? { val a = Draht.Anruf(h, abdruck, 2500); return try { val r = J(Js.lies(a.frage(Js.text(mapOf("was" to "hallo", "schein" to s("schein")))).kopf)); if (r.b("ok")) a else { a.close(); getrennt = true; null } } catch (e: Throwable) { a.close(); throw e } }
        getrennt = false; runCatching { hallo(ort(s("ort"))) }.getOrNull()?.let { return it }
        // Das Handy kann eine neue Adresse bekommen haben. Gesucht wird selten, damit das Netz ruhig bleibt.
        if (!getrennt && System.currentTimeMillis() - letzteSuche > 60_000) { letzteSuche = System.currentTimeMillis(); for (h in suche()) runCatching { hallo(h) }.getOrNull()?.let { if (h.address.hostAddress != s("ort")) setze("ort" to h.address.hostAddress); return it } }
        if (getrennt) { protokoll("Das Handy kennt diesen PC nicht mehr"); synchronized(this) { j = LinkedHashMap() }; fragen = emptyList(); setze(); ergebnis = "Das Handy hat die Verbindung getrennt." }; return null }
    private var getrennt = false
    fun jetzt() { letzteSuche = 0; sofort = true; abgleichFaellig = true }
    private fun J.gut(): J { if (!b("ok")) throw java.io.IOException("Handy sagt nein: ${s("grund")}"); return this }
    private fun runde() { val a = anrufen() ?: return; a.use { verbunden = true; fassung++; var hier = -1; var dort = -1L; var zuletzt = 0L; abgleichFaellig = true
        fun f(warten: Int, vararg p: Pair<String, Any?>) = J(Js.lies(a.frage(Js.text(p.toMap()), warten = warten).kopf))
        while (!schluss && gekoppelt) {
            val st = f(30_000, "was" to "stand", "seit" to dort, "warte" to if (warte().isEmpty()) 2500 else 0).gut(); val neu = st.l("fassung")
            val stempel = Bestand.fassung * 31 + Erkennen.fassung * 7 + merkmal(); if (neu != dort || stempel != hier) abgleichFaellig = true; dort = neu
            if (abgleichFaellig && !Bestand.laeuft && System.currentTimeMillis() - zuletzt > 15_000 || sofort) { sofort = false; abgleichFaellig = false; zuletzt = System.currentTimeMillis(); text = "Gleicht ab"; dort = abgleichen(a); hier = Bestand.fassung * 31 + Erkennen.fassung * 7 + merkmal(); text = "" }
            if (st.i("wartet") > 0) holen(a); warte().firstOrNull()?.let { bringen(a, it) } } } }
    private fun merkmal() = Merk.hole("fav", emptyList<String>()).hashCode() + Merk.alben().hashCode() + Merk.hole<Any?>("momente", null).hashCode() + Profile.zeiten().hashCode()

    // ---------- Abgleichen ----------
    private fun mengen(k: String): Map<String, Set<String>> = synchronized(this) { (j[k] as? Map<*, *>)?.entries?.associate { (n, l) -> n.toString() to (l as List<*>).map { it.toString() }.toSet() } ?: emptyMap() }
    /** Rechnet aus, was sich auf beiden Seiten seit dem letzten Mal geändert hat. Erst übernimmt das Handy, dann dieser PC, dann wird der neue Stand gemerkt; bricht es dazwischen ab, beginnt es einfach von vorn. */
    private fun abgleichen(a: Draht.Anruf): Long {
        val d = J(Js.lies(a.frage("""{"was":"daten"}""", warten = 120_000).kopf)).gut(); val k = d.a("k").map { it.toString() }; fun kn(l: Any?) = (l as? List<*> ?: emptyList<Any>()).mapNotNull { k.getOrNull((it as Number).toInt()) }.toSet()
        val nach = HashMap<String, ArrayList<String>>(); val kenn = HashMap<String, String>(); for (x in Bestand.alle()) { val q = Draht.kennung(x.name, x.groesse); nach.getOrPut(q) { ArrayList() } += x.id; kenn[x.id] = q }; val beide = k.toHashSet().apply { retainAll(nach.keys) }; fun hierher(l: Collection<Any?>) = l.mapNotNull { kenn[it] }.toSet()
        val fav = Einklang.menge(mengen("basis")["fav"] ?: emptySet(), kn(d.a("fav")), hierher(Merk.hole("fav", emptyList<String>())), beide)
        val alben = Einklang.alben(mengen("alben"), (d.m["alben"] as? Map<*, *> ?: emptyMap<Any, Any>()).entries.associate { (n, l) -> n.toString() to kn(l) }, Merk.alben().entries.associate { (n, l) -> n.trim() to hierher(l) }, beide)
        fun wort(m: J) = "${m.l("zeit")},${m.i("art")},${if (m.b("drop")) 1 else 0},${m.i("wo")}"
        val mo = Einklang.momente(mengen("momente"), (d.m["momente"] as? Map<*, *> ?: emptyMap<Any, Any>()).entries.mapNotNull { (n, l) -> k.getOrNull(n.toString().toInt())?.let { it to (l as List<*>).map { w -> w.toString() }.toSet() } }.toMap(), Merk.hole<Map<String, Any?>>("momente", emptyMap()).entries.mapNotNull { (id, l) -> kenn[id]?.let { it to (l as? List<*> ?: emptyList<Any>()).map { m -> wort(J(m)) }.toSet() } }.toMap(), beide)
        val am = d.a("personen").map { J(it) }.map { p -> val b = java.nio.ByteBuffer.wrap(Base64.getDecoder().decode(p.s("m"))).asFloatBuffer(); Einklang.Person(p.l("id"), p.s("name"), p.b("weg"), p.i("n"), FloatArray(b.remaining()) { i -> b.get(i) }) }
        val na = Einklang.namen(synchronized(this) { j["personen"] as? List<*> ?: emptyList<Any>() }.map { J(it) }.map { Einklang.Paar(it.l("a"), it.l("b"), it.s("name")) }, am, Erkennen.fuerEinklang(), synchronized(this) { j["zwei"] as? List<*> ?: emptyList<Any>() }.map { it.toString() }.toSet())
        // Ältere Fassungen am Handy kennen noch keine Profile
        val dort = (d.m["profile"] as? List<*>)?.filterIsInstance<Map<String, Any?>>()?.filter { it["id"] is String }; val (hin, her) = if (dort == null) emptySet<String>() to emptySet() else Einklang.juenger(dort.associate { it["id"].toString() to J(it).l("zeit") }, Profile.zeiten())
        val r = J(Js.lies(a.frage(Js.text(mapOf("was" to "setzen", "favAn" to fav.dazuA, "favAus" to fav.wegA, "albenDazu" to alben.dazuA, "albenWeg" to alben.wegA, "momente" to mo.a, "namen" to na.a.mapKeys { "${it.key}" }, "fragen" to na.fragen.size, "profile" to Profile.alle().filter { it["id"] in hin })), warten = 120_000).kopf)).gut()
        fun ids(l: Collection<String>) = l.flatMap { nach[it] ?: emptyList() }
        if (fav.dazuB.isNotEmpty()) Merk.favorit(ids(fav.dazuB), true); if (fav.wegB.isNotEmpty()) Merk.favorit(ids(fav.wegB), false)
        for (n in alben.dazuB.keys + alben.wegB.keys) { val name = Merk.alben().keys.firstOrNull { it.trim() == n } ?: n; val weg = ids(alben.wegB[n] ?: emptySet()).toSet(); Merk.album(name, ((Merk.alben()[name] ?: emptyList()).filter { it !in weg } + ids(alben.dazuB[n] ?: emptySet())).distinct()) }
        if (mo.b.isNotEmpty()) { val m = LinkedHashMap(Merk.hole<Map<String, Any?>>("momente", emptyMap())); for ((q, l) in mo.b) for (id in nach[q] ?: continue) if (l.isEmpty()) m.remove(id) else m[id] = l.map { w -> val t = w.split(','); mapOf("zeit" to t[0].toLong(), "art" to t[1].toInt(), "drop" to (t[2] == "1"), "wo" to t[3].toInt()) }; Merk.setze("momente", m) }
        for ((id, n) in na.b) runCatching { Erkennen.benennen(id.toInt(), n) }.onFailure { protokoll("Name", it) }
        if (her.isNotEmpty()) { Profile.nimm(dort!!.filter { it["id"] in her }); merkNeu++ }
        fragen = na.fragen; setze("basis" to mapOf("fav" to fav.neu.toList()), "alben" to alben.basis.mapValues { it.value.toList() }, "momente" to mo.basis.mapValues { it.value.toList() }, "personen" to na.basis.map { mapOf("a" to it.a, "b" to it.b, "name" to it.name) }, "zuletzt" to System.currentTimeMillis())
        if (fav.dazuB.isNotEmpty() || fav.wegB.isNotEmpty() || alben.dazuB.isNotEmpty() || alben.wegB.isNotEmpty() || mo.b.isNotEmpty()) merkNeu++
        return r.l("fassung") }
    /** Favoriten, Alben oder Momente haben sich durch das Handy geändert: Die Oberfläche liest sie neu */
    @Volatile var merkNeu = 0; private set
    /** [name] = so heißt sie auf beiden Geräten; null = es sind zwei verschiedene Menschen */
    fun antwort(a: Long, b: Long, name: String?) { val f = fragen.firstOrNull { it.a == a && it.b == b } ?: return; if (name == null) setze("zwei" to (synchronized(this) { j["zwei"] as? List<*> ?: emptyList<Any>() } + "${f.nameA.trim().lowercase()}|${f.nameB.trim().lowercase()}").distinct(), "personen" to synchronized(this) { j["personen"] as? List<*> ?: emptyList<Any>() }.filter { J(it).let { p -> p.l("a") != a || p.l("b") != b } })
        else { val b2 = if (name == f.nameB) b else runCatching { Erkennen.benennen(b.toInt(), name).toLong() }.getOrDefault(b)
            // Der Name vom Handy gilt als alter Stand, so übernimmt das Handy beim nächsten Abgleich den gewählten
            setze("personen" to synchronized(this) { j["personen"] as? List<*> ?: emptyList<Any>() }.filter { J(it).let { p -> p.l("a") != a && p.l("b") != b2 } } + mapOf("a" to a, "b" to b2, "name" to f.nameA)) }
        fragen = fragen - f; sofort = true; abgleichFaellig = true; fassung++ }

    // ---------- Holen ----------
    private fun sha(f: File): String { val m = MessageDigest.getInstance("SHA-256"); f.inputStream().use { e -> val b = ByteArray(1 shl 17); while (true) { val n = e.read(b); if (n < 0) break; m.update(b, 0, n) } }; return Draht.hex(m.digest()) }
    private fun holen(a: Draht.Anruf) { val l = J(Js.lies(a.frage("""{"was":"liste"}""").kopf)).gut().a("l").map { J(it) }; val o = ordner(); o.mkdirs(); val neu = ArrayList<String>(); var schon = 0; var fehlt = 0
        for ((nr, m) in l.withIndex()) { val name = Draht.name(m.s("name")); val g = m.l("groesse"); fun fertig(grund: String) { a.frage(Js.text(mapOf("was" to "geholt", "id" to m.l("id"), "fehlt" to grund))) }
            val was = if (l.size == 1) name else "$name, ${nr + 1} von ${l.size}"; text = "Holt $was"; anteil = -1f
            val gleich = Bestand.alle().firstOrNull { !it.fern && it.groesse == g && it.name.equals(name, true) && it.datei.isFile }; if (gleich != null) { val x = J(Js.lies(a.frage(Js.text(mapOf("was" to "summe", "id" to m.l("id"))), warten = 900_000).kopf)); if (x.b("ok") && x.s("sha") == sha(gleich.datei)) { schon++; fertig(""); continue } }
            if (Bestand.art(File(name)) !in setOf(BILD, VIDEO)) { fehlt++; fertig("Art"); continue }; if (o.usableSpace < g + 200_000_000L) { fehlt++; fertig("Platz"); ergebnis = "Am PC ist nicht genug Platz für „$name“."; continue }
            val t = File(o, ".${Draht.sha(Draht.kennung(name, g) + m.l("datum")).take(20)}.teil"); var gut = false
            for (versuch in 0..1) { val ab = if (t.length() in 1..g) t.length() else { t.delete(); 0L }; val r = a.frage(Js.text(mapOf("was" to "holen", "id" to m.l("id"), "ab" to ab)), warten = 60_000); val q = J(Js.lies(r.kopf)); if (!q.b("ok")) break; if (q.l("gesamt") != ab + r.laenge) throw java.io.IOException("Länge"); val alles = q.l("gesamt")
                RandomAccessFile(t, "rw").use { z -> z.setLength(ab); z.seek(ab); val b = ByteArray(1 shl 16); var da = ab; while (true) { val n = r.inhalt.read(b); if (n < 0) break; z.write(b, 0, n); da += n; anteil = if (alles > 0) da.toFloat() / alles else -1f }; z.fd.sync() }
                val x = J(Js.lies(a.frage(Js.text(mapOf("was" to "summe", "id" to m.l("id"))), warten = 900_000).kopf)); if (x.b("ok") && x.s("sha") == sha(t)) { gut = true; break }; t.delete() }
            if (!gut) { fehlt++; t.delete(); fertig("Prüfsumme"); continue }
            val z = Foto.frei(o, name.substringBeforeLast('.'), name.substringAfterLast('.', "jpg")); java.nio.file.Files.move(t.toPath(), z.toPath()); m.l("datum").let { if (it > 0) z.setLastModified(it) }; neu += Bestand.dazu(z).id; fertig("") }
        text = ""; anteil = -1f; angekommen = neu; if (neu.isNotEmpty() || schon > 0 || fehlt > 0) { ergebnis = listOfNotNull(if (neu.isEmpty()) null else if (neu.size == 1) "Eine Datei vom Handy ist da." else "${neu.size} Dateien vom Handy sind da.", if (schon == 0) null else if (schon == 1) "Eine war schon hier." else "$schon waren schon hier.", if (fehlt == 0) null else if (fehlt == 1) "Eine kam nicht an." else "$fehlt kamen nicht an.").joinToString(" "); meldung++; abgleichFaellig = true; Erkennen.los() } }
    @Volatile private var angekommen: List<String> = emptyList(); @Volatile private var meldung = 0
    fun meldungen() = mapOf("nr" to meldung, "text" to ergebnis, "neu" to angekommen, "merk" to merkNeu)

    // ---------- Bringen ----------
    fun senden(ids: List<String>): Int { val l = ids.mapNotNull { Bestand.nach[it] }.filter { it.art != AUDIO && !it.fern }.map { it.id }; setze("schlange" to (warte() + l).distinct()); sofort = true; return l.size }
    fun nichtMehrSenden() { setze("schlange" to emptyList<String>()) }
    private var gebracht = 0
    private fun bringen(a: Draht.Anruf, id: String) { val d = Bestand.nach[id]; fun weiter(grund: String?) { val rest = warte() - id; setze("schlange" to rest); if (grund == null) gebracht++; if (grund != null) { ergebnis = grund; angekommen = emptyList(); meldung++ } else if (rest.isEmpty()) { ergebnis = if (gebracht == 1) "Eine Datei ist auf dem Handy." else "$gebracht Dateien sind auf dem Handy."; angekommen = emptyList(); meldung++; gebracht = 0; abgleichFaellig = true }; text = ""; anteil = -1f }
        if (d == null || !d.datei.isFile) { weiter("Eine Datei gab es nicht mehr."); return }; val name = Draht.name(d.name); text = "Bringt $name"; anteil = -1f; val g = d.datei.length(); val summe = sha(d.datei); val kopf = mapOf("name" to name, "groesse" to g, "datum" to d.datum, "sha" to summe)
        for (versuch in 0..1) { val w = J(Js.lies(a.frage(Js.text(kopf + ("was" to "wieweit")), warten = 900_000).kopf)).gut(); if (w.b("da")) { weiter(null); return }; val ab = w.l("hat").coerceIn(0, g)
            val r = d.datei.inputStream().let { e -> e.channel.position(ab); J(Js.lies(a.frage(Js.text(kopf + mapOf("was" to "bringen", "ab" to ab)), g - ab, e, 120_000) { n -> if (id !in warte()) throw java.io.IOException("abgebrochen"); anteil = (ab + n).toFloat() / g }.kopf)) }
            if (!r.b("ok")) { weiter(when (r.s("grund")) { "platz" -> "Auf dem Handy ist nicht genug Platz für „$name“."; "art" -> "Mit „$name“ kann das Handy nichts anfangen."; else -> "„$name“ kam nicht auf dem Handy an." }); return }
            val f = J(Js.lies(a.frage(Js.text(kopf + ("was" to "gebracht")), warten = 900_000).kopf)); if (f.b("ok")) { weiter(null); return } }
        weiter("„$name“ kam nicht heil auf dem Handy an.") }
}
