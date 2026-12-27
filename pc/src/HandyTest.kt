package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Draht
import de.gansklebrig.piks.Einklang
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/** Ein nachgebautes Handy: spricht dieselbe Sprache wie `Verbund.kt`, hält aber alles nur im Speicher */
internal class Nachbau(port: Int = 0) {
    class Datei(val name: String, val inhalt: ByteArray, val datum: Long = 1_700_000_000_000)
    class Wer(var name: String, val m: FloatArray)
    val code = Draht.code(); var schein = ""; val dateien = LinkedHashMap<Long, Datei>(); val fav = HashSet<String>(); val alben = LinkedHashMap<String, MutableSet<String>>(); val momente = HashMap<String, List<String>>(); val personen = LinkedHashMap<Long, Wer>()
    @Volatile var schlange: List<Long> = emptyList(); @Volatile var fassung = 1L; val teile = ConcurrentHashMap<String, ByteArray>(); val bekommen = ConcurrentHashMap<String, ByteArray>(); @Volatile var kappen = 0; @Volatile var verdrehen = false; val stellen = ArrayList<Long>(); @Volatile var fragen = -1; val profile = LinkedHashMap<String, Map<String, Any?>>()
    private val zert: Pair<SSLContext, String> = zertifikat(); private var g: Draht.Stelle = Draht.Stelle(zert.first, port, ::tun); val port = g.port
    fun zu() = g.zu(); fun auf() { g = Draht.Stelle(zert.first, port, ::tun) }
    private fun ja(vararg p: Pair<String, Any?>) = Draht.Antwort(Js.text(mapOf("ok" to true) + p)); private fun nein(s: String) = Draht.Antwort(Js.text(mapOf("ok" to false, "grund" to s)))
    private fun q(d: Datei) = Draht.kennung(d.name, d.inhalt.size.toLong())
    @Synchronized private fun daten(): Draht.Antwort { val k = dateien.values.map { q(it) }.distinct(); fun nr(l: Collection<String>) = l.map { k.indexOf(it) }.filter { it >= 0 }
        return ja("k" to k, "fav" to nr(fav), "alben" to alben.mapValues { nr(it.value) }, "profile" to profile.values.toList(), "momente" to momente.entries.filter { it.key in k }.associate { "${k.indexOf(it.key)}" to it.value }, "personen" to personen.map { (id, p) -> val b = java.nio.ByteBuffer.allocate(p.m.size * 4); p.m.forEach { b.putFloat(it) }; mapOf("id" to id, "name" to p.name, "weg" to false, "n" to 5, "m" to Base64.getEncoder().encodeToString(b.array())) }) }
    private fun J.menge(k: String) = a(k).map { it.toString() }
    @Synchronized private fun setzen(j: J): Draht.Antwort { fav += j.menge("favAn"); fav -= j.menge("favAus").toSet()
        for ((n, l) in j.m["albenDazu"] as Map<*, *>) alben.getOrPut(n.toString()) { HashSet() } += (l as List<*>).map { it.toString() }; for ((n, l) in j.m["albenWeg"] as Map<*, *>) alben[n.toString()]?.removeAll((l as List<*>).map { it.toString() }.toSet())
        for ((n, l) in j.m["momente"] as Map<*, *>) momente[n.toString()] = (l as List<*>).map { it.toString() }; for ((n, x) in j.m["namen"] as Map<*, *>) personen[n.toString().toLong()]!!.name = x.toString(); fragen = j.i("fragen"); j.a("profile").forEach { @Suppress("UNCHECKED_CAST") val p = it as Map<String, Any?>; profile[p["id"].toString()] = p }; return ja("fassung" to fassung) }
    private fun tun(g: Draht.Gast, n: Draht.Nachricht): Draht.Antwort { val j = J(Js.lies(n.kopf)); val was = j.s("was"); val id = j.l("id"); val name = j.s("name"); val k = Draht.kennung(name, j.l("groesse"))
        if (!g.darf) return when (was) { "koppeln" -> { val e = j.s("einmal"); if (!Draht.gleich(j.s("beweis"), Draht.beweis(code, e, "pc", zert.second))) nein("Code") else { schein = Draht.zufall(32); ja("beweis" to Draht.beweis(code, e, if (verdrehen) "pc" else "handy", zert.second), "schein" to schein, "name" to "Testhandy") } }; "hallo" -> if (schein.isNotEmpty() && j.s("schein") == schein) { g.darf = true; ja() } else nein("fremd"); else -> nein("fremd") }
        return when (was) { "stand" -> { val bis = System.currentTimeMillis() + minOf(400, j.l("warte")); while (fassung == j.l("seit") && schlange.isEmpty() && System.currentTimeMillis() < bis) Thread.sleep(30); ja("fassung" to fassung, "wartet" to schlange.size) }
            "daten" -> daten(); "setzen" -> setzen(j); "liste" -> ja("l" to schlange.map { i -> dateien[i]!!.let { mapOf("id" to i, "name" to it.name, "groesse" to it.inhalt.size, "datum" to it.datum) } })
            "holen" -> { if (id !in schlange) return nein("weg"); val d = dateien[id]!!; val ab = j.l("ab").toInt(); synchronized(stellen) { stellen += ab.toLong() }; val s = ByteArrayInputStream(d.inhalt, ab, d.inhalt.size - ab); val e = if (kappen > 0) { val h = kappen; kappen = 0; object : java.io.FilterInputStream(s) { var da = 0; override fun read(b: ByteArray, o: Int, l: Int): Int { if (da > h) throw java.io.IOException("Netz weg"); return super.read(b, o, l).also { da += it } } } } else s; Draht.Antwort(Js.text(mapOf("ok" to true, "gesamt" to d.inhalt.size)), (d.inhalt.size - ab).toLong(), e) }
            "summe" -> ja("sha" to Draht.sha(dateien[id]!!.inhalt)); "geholt" -> { schlange = schlange - id; ja() }
            "wieweit" -> if (dateien.values.any { q(it) == k && Draht.sha(it.inhalt) == j.s("sha") }) ja("da" to true) else ja("da" to false, "hat" to (teile[k]?.size ?: 0))
            "bringen" -> { val ab = j.l("ab").toInt(); synchronized(stellen) { stellen += ab.toLong() }; val o = java.io.ByteArrayOutputStream(); teile[k]?.let { o.write(it, 0, ab) }; try { val b = ByteArray(1 shl 15); while (true) { val x = n.inhalt.read(b); if (x < 0) break; o.write(b, 0, x); if (kappen in 1..o.size()) { kappen = 0; throw java.io.IOException("Netz weg") } } } finally { teile[k] = o.toByteArray() }; ja() }
            "gebracht" -> { val b = teile.remove(k) ?: return nein("weg"); if (Draht.sha(b) != j.s("sha")) nein("summe") else { bekommen[name] = b; ja() } }; "tschuess" -> { schein = ""; ja() }; else -> nein("unbekannt") } }

    companion object {
        /** Selbst unterschriebenes Zertifikat, Baustein für Baustein, damit kein Schlüssel im Quelltext liegen muss */
        fun zertifikat(): Pair<SSLContext, String> { fun t(a: Int, vararg b: ByteArray): ByteArray { val i = b.fold(ByteArray(0)) { x, y -> x + y }; val l = i.size; return byteArrayOf(a.toByte()) + (if (l < 128) byteArrayOf(l.toByte()) else if (l < 256) byteArrayOf(0x81.toByte(), l.toByte()) else byteArrayOf(0x82.toByte(), (l shr 8).toByte(), l.toByte())) + i }
            val p = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair(); fun oid(vararg x: Int) = t(6, ByteArray(x.size) { x[it].toByte() })
            val art = t(0x30, oid(0x2A, 0x86, 0x48, 0xCE, 0x3D, 4, 3, 2)); val name = t(0x30, t(0x31, t(0x30, oid(0x55, 4, 3), t(0x0C, "Probe".toByteArray()))))
            val k = t(0x30, t(0xA0, t(2, byteArrayOf(2))), t(2, byteArrayOf(1)), art, name, t(0x30, t(0x17, "200101000000Z".toByteArray()), t(0x17, "480101000000Z".toByteArray())), name, p.public.encoded); val s = Signature.getInstance("SHA256withECDSA").run { initSign(p.private); update(k); sign() }
            val z = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(t(0x30, k, art, t(3, byteArrayOf(0), s)))); val pw = CharArray(6) { 'x' }; val ks = KeyStore.getInstance("PKCS12").apply { load(null); setKeyEntry("a", p.private, pw, arrayOf(z)) }
            return SSLContext.getInstance("TLS").apply { init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pw) }.keyManagers, null, null) } to Draht.sha(z.encoded) }
    }
}

/** Prüfungen für die Verbindung zum Handy, aufgerufen vom [Selbsttest] */
internal class HandyTest(private val z: File, private val pruefe: (String, Boolean, Any?) -> Unit) {
    private fun bis(ms: Long = 20_000, f: () -> Boolean): Boolean { val e = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < e) { if (f()) return true; Thread.sleep(50) }; return f() }
    private fun s(vararg x: String) = x.toSet()
    fun rechnen() { val alle = s("a", "b", "c", "d"); val m = Einklang.menge(s("a", "b"), s("a", "c", "x"), s("a", "b", "d"), alle); pruefe("Favoriten: Neues auf beiden Seiten, Weggenommenes bleibt weg", m.neu == s("a", "c", "d") && m.dazuA == s("d") && m.dazuB == s("c") && m.wegB == s("b") && m.wegA.isEmpty(), m.neu)
        val erst = Einklang.menge(emptySet(), s("a"), s("b"), alle); pruefe("Beim ersten Mal kommt alles zusammen", erst.neu == s("a", "b") && erst.wegA.isEmpty() && erst.wegB.isEmpty(), "")
        val al = Einklang.alben(mapOf("Alt" to s("a", "b")), mapOf("Neu" to s("a")), mapOf("Alt" to s("a", "b"), "Leer" to s("x")), alle); pruefe("Aufgelöstes Album bleibt drüben stehen und kommt nicht wieder", "Alt" !in al.dazuA && "Alt" !in al.wegB && al.dazuB["Neu"] == s("a") && "Leer" !in al.dazuA, al.dazuA)
        val mo = Einklang.momente(mapOf("a" to s("100,0,0,0", "900,1,0,0")), mapOf("a" to s("100,2,1,0", "900,1,0,0")), mapOf("a" to s("100,0,0,0"), "b" to s("5,0,0,1")), alle); pruefe("Momente: Änderung gewinnt, Gelöschtes bleibt weg", mo.b["a"] == listOf("100,2,1,0") && mo.a["a"] == listOf("100,2,1,0") && mo.a["b"] == listOf("5,0,0,1"), mo.a)
        fun v(i: Int, r: Float = 0f) = FloatArray(8) { if (it == i) 1f else if (it == 7) r else 0f }
            fun p(id: Long, n: String, i: Int, r: Float = 0f) = Einklang.Person(id, n, false, 5, v(i, r))
        val n = Einklang.namen(emptyList(), listOf(p(1, "Anna", 0), p(2, "", 1), p(3, "Max", 2), p(4, "Ole", 3)), listOf(p(11, "", 0, .3f), p(12, "Ben", 1, .3f), p(13, "Moritz", 2, .2f), p(14, "Ida", 4)), emptySet())
        pruefe("Namen wandern nur zu denselben Gesichtern", n.b == mapOf(11L to "Anna") && n.a == mapOf(2L to "Ben") && n.fragen.map { it.a to it.b } == listOf(3L to 13L), "${n.a} ${n.b} ${n.fragen.size}")
        val um = Einklang.namen(listOf(Einklang.Paar(1, 11, "Anna")), listOf(p(1, "Anna", 0)), listOf(p(11, "Anna Lena", 0)), emptySet()); pruefe("Umbenennen wirkt drüben", um.a == mapOf(1L to "Anna Lena") && um.fragen.isEmpty(), um.a)
        val zwei = Einklang.namen(emptyList(), listOf(p(3, "Max", 2)), listOf(p(13, "Moritz", 2)), setOf("max|moritz")); pruefe("Zwei Personen: keine neue Frage", zwei.fragen.isEmpty() && zwei.a.isEmpty() && zwei.b.isEmpty(), "")
        pruefe("Dateinamen können nirgends hin", Draht.name("../../a\\b:c.jpg").let { '/' !in it && '\\' !in it && ':' !in it && !it.startsWith(".") } && Draht.name("nul.jpg") == "Datei_nul.jpg", Draht.name("../../a\\b:c.jpg")); pruefe("Nur das eigene Netz", Draht.eigenesNetz(InetAddress.getByName("192.168.0.7")) && !Draht.eigenesNetz(InetAddress.getByName("8.8.8.8")), "") }

    fun verbinden() { val h = Nachbau(); val fremd = Nachbau(); System.setProperty("piks.handy", "127.0.0.1:${h.port}"); val still = { _: String, _: Float -> }; val nie = { false }
        val gross = ByteArray(6_000_000).also { java.util.Random(4).nextBytes(it) }; fun bild(n: String, farbe: Int): Ding { val f = File(z, n); f.outputStream().use { Bilder.jpeg(java.awt.image.BufferedImage(320, 240, 1).also { b -> for (y in 0 until 240) for (x in 0 until 320) b.setRGB(x, y, farbe + x / 4) }, .9f, it) }; return Bestand.dazu(f) }
        val a = bild("handy-a.jpg", 0x803010); val b = bild("handy-b.jpg", 0x108030); val c = bild("nur-pc.jpg", 0x505010); val v = File(z, "handy-gross.mp4").let { it.writeBytes(gross); Bestand.dazu(it) }
        fun q(d: Ding) = Draht.kennung(d.name, d.groesse)
            h.dateien[1] = Nachbau.Datei(a.name, a.datei.readBytes()); h.dateien[2] = Nachbau.Datei(b.name, b.datei.readBytes()); val neu = ByteArray(5_000_000).also { java.util.Random(8).nextBytes(it) }; h.dateien[3] = Nachbau.Datei("vom handy ä.mp4", neu); h.dateien[4] = Nachbau.Datei(a.name, a.datei.readBytes())
        val altFav = Merk.hole("fav", emptyList<String>()); val altAlben = Merk.alben(); val altMo = Merk.hole<Any?>("momente", null); val altFilme = Merk.hole<String?>("filmOrdner", null); Merk.setze("filmOrdner", File(z, "filme").apply { deleteRecursively(); mkdirs() }.path)
        try { Merk.setze("fav", listOf(b.id, c.id)); Merk.setze("alben", mapOf("Feuer" to listOf(b.id, c.id))); Merk.setze("momente", mapOf(a.id to listOf(mapOf("zeit" to 1200L, "art" to 0, "drop" to true, "wo" to 0)))); h.fav += q(a); h.alben["Urlaub"] = hashSetOf(q(a)); h.momente[q(b)] = listOf("700,2,0,1"); Merk.setze("profile", emptyList<Any>()); val pa = Profile.setze(J(mapOf("name" to "Vom PC", "film" to mapOf("format" to 5, "kraft" to .5)))); h.profile["hh"] = mapOf("id" to "hh", "zeit" to 5L, "name" to "Vom Handy", "film" to mapOf("format" to 1, "feuer" to .7)); h.profile[pa] = mapOf("id" to pa, "zeit" to 3L, "name" to "Alt")
            pruefe("Falscher Code", runCatching { Handy.koppeln(Draht.code(), "", still, nie) }.exceptionOrNull() is Grund && h.schein.isEmpty(), ""); h.verdrehen = true; pruefe("Wer den Code nicht beweist, wird abgelehnt", runCatching { Handy.koppeln(h.code, "", still, nie) }.isFailure && Handy.stand()["da"] == false, ""); h.verdrehen = false
            // Ein anderes Gerät zwischen PC und Handy hat ein anderes Zertifikat; damit passt der Beweis nicht
            pruefe("Beweis gilt nur für ein Zertifikat", Draht.beweis(h.code, "x".repeat(32), "pc", "aa") != Draht.beweis(h.code, "x".repeat(32), "pc", "bb"), "")
            Handy.los(); val w = Handy.koppeln(Draht.schoen(h.code).lowercase(), "", still, nie); pruefe("Gekoppelt", w == "Verbunden mit Testhandy" && Handy.stand()["da"] == true, w); pruefe("Fremdes Zertifikat wird abgelehnt", runCatching { Draht.Anruf(InetSocketAddress("127.0.0.1", fremd.port), (Js.lies(File(Orte.daten, "handy.json").readText()) as Map<*, *>)["abdruck"].toString()).close() }.isFailure, "")
            pruefe("Ohne Schein kommt niemand an Daten", Draht.Anruf(InetSocketAddress("127.0.0.1", h.port), null).use { J(Js.lies(it.frage("""{"was":"daten"}""").kopf)).b("ok") } == false, "")
            pruefe("Erster Abgleich", bis { Handy.stand()["zuletzt"] as Long > 0 }, ""); val f = Merk.hole("fav", emptyList<String>()).toSet(); pruefe("Favoriten auf beiden Seiten", f == setOf(a.id, b.id, c.id) && h.fav == setOf(q(a), q(b)), "$f ${h.fav}"); pruefe("Alben auf beiden Seiten", Merk.alben()["Urlaub"] == listOf(a.id) && Merk.alben()["Feuer"]!!.toSet() == setOf(b.id, c.id) && h.alben["Feuer"] == setOf(q(b)), "${h.alben}")
            val m = Merk.hole<Map<String, Any?>>("momente", emptyMap()); pruefe("Momente auf beiden Seiten", h.momente[q(a)] == listOf("1200,0,1,0") && (m[b.id] as List<*>).map { J(it) }.single().let { it.l("zeit") == 700L && it.i("art") == 2 && it.i("wo") == 1 }, "${h.momente}")
            pruefe("Profile auf beiden Seiten, das jüngere gewinnt", h.profile[pa]!!["name"] == "Vom PC" && Profile.alle().map { it["name"] }.toSet() == setOf<Any?>("Vom PC", "Vom Handy"), Profile.alle().map { it["name"] }); Profile.setze(J(mapOf("id" to "hh", "film" to mapOf("format" to 0)))); Profile.setze(J(mapOf("id" to pa, "weg" to true))); Handy.jetzt()
            pruefe("Ändern und Löschen wandern mit, Fremdes bleibt", bis { h.profile[pa]!!["weg"] == true && (h.profile["hh"]!!["film"] as Map<*, *>).let { (it["format"] as Number).toInt() == 0 && (it["feuer"] as Number).toDouble() == .7 } }, h.profile["hh"])
            synchronized(h) { h.fav -= q(b) }; h.fassung++; Merk.album("Urlaub", emptyList()); Handy.jetzt(); pruefe("Wegnehmen wandert mit", bis { b.id !in Merk.hole("fav", emptyList<String>()) && h.alben["Urlaub"]!!.isEmpty() }, "${h.alben}"); pruefe("Was nur am PC liegt, bleibt unberührt", c.id in Merk.hole("fav", emptyList<String>()), "")
            Merk.album("Feuer", null); Handy.jetzt(); Thread.sleep(1500); pruefe("Aufgelöstes Album bleibt am Handy und kommt nicht zurück", "Feuer" !in Merk.alben() && h.alben["Feuer"] == setOf(q(b)), "")
            // Senden mit Unterbrechung
            val nr = Handy.meldungen()["nr"] as Int; h.kappen = 2_000_000; h.schlange = listOf(3, 4); pruefe("Vom Handy geholt", bis(40_000) { h.schlange.isEmpty() && Handy.meldungen()["nr"] as Int > nr }, Handy.meldungen()["text"]); val da = File(Handy.ordner(), "vom handy ä.mp4"); pruefe("Byte für Byte gleich, Zeit erhalten", da.isFile && da.readBytes().contentEquals(neu) && da.lastModified() == 1_700_000_000_000, ""); pruefe("Nach dem Abbruch weitergeholt statt neu", synchronized(h.stellen) { h.stellen.size == 2 && h.stellen[1] > 1_000_000 }, h.stellen); pruefe("Schon Vorhandenes wird nicht doppelt geholt", Handy.meldungen()["text"].toString().contains("schon hier") && Handy.ordner().listFiles()!!.size == 1, Handy.ordner().list()?.toList())
            h.stellen.clear(); h.kappen = 2_500_000; val zahl = Handy.senden(listOf(a.id, v.id)); pruefe("Aufs Handy gebracht", zahl == 2 && bis(40_000) { h.bekommen.containsKey(v.name) && Handy.stand()["wartet"] == 0 }, Handy.meldungen()["text"]); pruefe("Auch hier Byte für Byte gleich und weitergeführt", h.bekommen[v.name].contentEquals(gross) && h.bekommen.size == 1 && h.stellen.size == 2 && h.stellen[1] > 1_000_000, h.stellen)
            pruefe("Zum Schluss sind beide wieder verbunden", bis { Handy.stand()["verbunden"] == true }, ""); h.zu(); pruefe("Handy weg: merkt der PC", bis { Handy.stand()["verbunden"] == false }, ""); h.auf(); pruefe("Handy wieder da: von selbst verbunden", bis { Handy.stand()["verbunden"] == true }, "")
            h.schein = ""; h.zu(); h.auf(); pruefe("Am Handy getrennt: der PC sagt es", bis { Handy.stand()["da"] == false && Handy.stand()["ergebnis"].toString().contains("getrennt") }, ""); val x = Handy.koppeln(h.code, "", still, nie); Handy.trennen(); pruefe("Am PC getrennt: das Handy vergisst ihn", x.isNotEmpty() && bis { h.schein.isEmpty() } && Handy.stand()["da"] == false, "")
        } finally { Handy.halt(); h.zu(); fremd.zu(); Merk.setze("fav", altFav); Merk.setze("alben", altAlben); Merk.setze("momente", altMo); Merk.setze("filmOrdner", altFilme); Merk.setze("profile", emptyList<Any>()) } }
}
