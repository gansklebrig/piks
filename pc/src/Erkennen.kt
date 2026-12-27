package de.gansklebrig.piks.pc

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sieht sich im Hintergrund an, wer und was auf den Bildern ist. Alles geschieht auf diesem PC, nichts wird verschickt.
 * Gemerkt wird in `erkannt.dat` (Begriffe, Lage und Merkmale der Gesichter) und `personen.json` (Namen).
 */
object Erkennen {
    /** Ab hier gilt ein Gesicht als dieselbe Person; ab [ZUSAMMEN] verschmelzen am Ende zwei namenlose Gruppen */
    private const val GLEICH = .56f; private const val ZUSAMMEN = .66f; private const val SICHER = .55f; private const val KENNUNG = 0x50494B31; private const val TAGE = 35
    class G(val x: Float, val y: Float, val b: Float, val h: Float, val v: ByteArray, @Volatile var person: Int)
    private class E(val stand: Long, val worte: List<String>, val g: List<G>, /** zuletzt gesehen, in Tagen */ @Volatile var da: Int)
    private class Person(val id: Int, @Volatile var name: String = "", @Volatile var weg: Boolean = false) { val m = FloatArray(192); var n = 0
        fun dazu(v: ByteArray, f: Int = 1) { for (i in v.indices) m[i] += f * v[i].toFloat(); n += f }; fun naehe(v: ByteArray): Float { var s = 0f; var x = 0f; var y = 0f; for (i in v.indices) { val q = v[i].toFloat(); s += m[i] * q; x += m[i] * m[i]; y += q * q }; return if (x == 0f || y == 0f) 0f else s / Math.sqrt((x * y).toDouble()).toFloat() }
        fun naehe(p: Person): Float { var s = 0f; var x = 0f; var y = 0f; for (i in m.indices) { s += m[i] * p.m[i]; x += m[i] * m[i]; y += p.m[i] * p.m[i] }; return if (x == 0f || y == 0f) 0f else s / Math.sqrt((x * y).toDouble()).toFloat() } }
    private val ablage = File(Orte.daten, "erkannt.dat"); private val namen = File(Orte.daten, "personen.json")
    private val alle = LinkedHashMap<String, E>(); private val personen = LinkedHashMap<Int, Person>(); private var naechste = 1
    @Volatile var fassung = 0; private set
    @Volatile private var laeuft = false; @Volatile private var halt = false; /** in der Zwischenzeit kam Neues dazu */ @Volatile private var nochmal = false; private val fertig = AtomicInteger(); @Volatile private var gesamt = 0; @Volatile private var schmutzig = false
    var an: Boolean get() = Merk.hole("erkennen", true); set(v) { Merk.setze("erkennen", v); if (v) los() else halt = true }
    private fun heute() = (System.currentTimeMillis() / 86_400_000).toInt(); private fun kenn(d: Ding) = d.geaendert * 31 + d.groesse
    fun stand() = mapOf("fassung" to fassung, "text" to if (laeuft && gesamt > 0) "${fertig.get() / 10 * 10} von $gesamt angesehen" else "")

    @Synchronized fun laden() { alle.clear(); personen.clear(); naechste = 1
        runCatching { if (namen.exists()) for ((k, v) in Js.lies(namen.readText()) as Map<*, *>) { val j = J(v); personen[k.toString().toInt()] = Person(k.toString().toInt(), j.s("name"), j.b("weg")) } }.onFailure { protokoll("personen.json", it) }
        runCatching { if (ablage.exists()) DataInputStream(ablage.inputStream().buffered(1 shl 16)).use { e -> require(e.readInt() == KENNUNG); naechste = e.readInt(); repeat(e.readInt()) { val id = e.readUTF(); val st = e.readLong(); val da = e.readInt(); val w = e.readUTF().split(';').filter { it.isNotEmpty() }; val g = List(e.readUnsignedByte()) { val f = FloatArray(4) { e.readFloat() }; val p = e.readInt(); val v = ByteArray(192); e.readFully(v); G(f[0], f[1], f[2], f[3], v, p) }; alle[id] = E(st, w, g, da) } } }.onFailure { protokoll("erkannt.dat", it); alle.clear() }
        for (e in alle.values) for (g in e.g) if (g.person > 0) person(g.person).dazu(g.v); naechste = maxOf(naechste, (personen.keys.maxOrNull() ?: 0) + 1); fassung++ }
    private fun person(id: Int) = personen.getOrPut(id) { Person(id) }
    @Synchronized fun sichern() { if (!schmutzig) return; schmutzig = false; val t = heute(); val nach = Bestand.nach; if (nach.isNotEmpty()) { for ((id, e) in alle) if (id in nach) e.da = t; alle.entries.filter { t - it.value.da > TAGE }.forEach { raus(it.key) } }
        runCatching { val n = File(ablage.path + ".neu"); DataOutputStream(n.outputStream().buffered(1 shl 16)).use { a -> a.writeInt(KENNUNG); a.writeInt(naechste); a.writeInt(alle.size); for ((id, e) in alle) { a.writeUTF(id); a.writeLong(e.stand); a.writeInt(e.da); a.writeUTF(e.worte.joinToString(";")); a.writeByte(e.g.size); for (g in e.g) { a.writeFloat(g.x); a.writeFloat(g.y); a.writeFloat(g.b); a.writeFloat(g.h); a.writeInt(g.person); a.write(g.v) } } }; Files.move(n.toPath(), ablage.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            personen.values.filter { it.n <= 0 && it.name.isEmpty() }.forEach { personen.remove(it.id) }; namen.sicherSchreiben(Js.text(personen.values.filter { it.name.isNotEmpty() || it.weg }.associate { "${it.id}" to mapOf("name" to it.name, "weg" to it.weg) })) }.onFailure { schmutzig = true; protokoll("erkannt sichern", it) } }
    private fun raus(id: String) { alle.remove(id)?.g?.forEach { g -> if (g.person > 0) personen[g.person]?.dazu(g.v, -1) }; schmutzig = true }
    @Synchronized fun weg(id: String) { if (id in alle) { raus(id); fassung++ } }
    /** Alles vergessen, auch die Namen */
    @Synchronized fun vergessen() { halt = true; alle.clear(); personen.clear(); naechste = 1; ablage.delete(); namen.delete(); schmutzig = false; fassung++ }

    fun los() { if (!an || !Netze.vorhanden) return; synchronized(this) { if (laeuft) { nochmal = true; return }; laeuft = true; halt = false; nochmal = false }
        Thread({ try { val l = Bestand.alle().filter { !it.fern && (it.art == BILD || it.dauer > 0) }; val offen = synchronized(this) { l.filter { alle[it.id]?.stand != kenn(it) } }; gesamt = l.size; fertig.set(l.size - offen.size); val i = AtomicInteger()
            if (offen.isNotEmpty()) { val kerne = Runtime.getRuntime().availableProcessors(); (0 until (kerne / 2).coerceIn(1, 4)).map { Thread { val b = Blick(); while (!halt) { val d = offen.getOrNull(i.getAndIncrement()) ?: break; while (!halt && (Arbeit.laeuft || Bestand.laeuft)) Thread.sleep(400); if (halt) break; eins(b, d); val n = fertig.incrementAndGet(); if (n % 40 == 0) fassung++; if (n % 200 == 0) sichern() } }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() } }.forEach { it.join() }
                if (!halt) zusammenfinden(); sichern(); fassung++ }
        } catch (e: Throwable) { protokoll("Erkennen", e) } finally { laeuft = false; if (nochmal) los() } }, "erkennen").apply { isDaemon = true; start() } }
    private fun eins(b: Blick, d: Ding) { val st = kenn(d); val (w, g) = try { val x = if (d.art == VIDEO) Bilder.ausFf(d.datei, d.dauer / 3, 1280) else Bilder.lesen(d.datei, 1280); val di = b.dinge(x).filter { it.second >= SICHER }.map { it.first }; val ge = b.gesichter(x); val nacht = d.art == BILD && dunkel(x)
            (di + listOfNotNull("Porträt".takeIf { ge.size == 1 && ge[0].b > .3f }, "Gruppe".takeIf { ge.size >= 3 }, "Nacht".takeIf { nacht })) to ge } catch (e: Throwable) { if (e !is Grund) protokoll("Ansehen ${d.name}", e); emptyList<String>() to emptyList() }
        synchronized(this) { if (halt || Bestand.nach[d.id] == null) return; raus(d.id); alle[d.id] = E(st, w, g.map { q -> val v = ByteArray(192) { Math.round(q.v[it] * 256).coerceIn(-127, 127).toByte() }; var p = personen.values.maxByOrNull { it.naehe(v) }; if (p == null || p.naehe(v) < GLEICH) { p = Person(naechste++); personen[p.id] = p }; p.dazu(v); G(q.x, q.y, q.b, q.h, v, p.id) }, heute()); schmutzig = true } }
    private fun dunkel(b: java.awt.image.BufferedImage): Boolean { val k = Bilder.masse(b, minOf(b.width, 48), minOf(b.height, 48)); var s = 0L; for (c in px(k)) s += (c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255); return s / (k.width * k.height) < 380 }
    /** Dieselbe Person kann am Anfang in zwei Gruppen geraten sein. Namenlose gehen zu denen, die ihnen sehr ähnlich sind. */
    @Synchronized private fun zusammenfinden() { var noch = true; while (noch) { noch = false; val l = personen.values.filter { it.n > 0 }.sortedByDescending { it.n }; aussen@ for (a in l) for (b in l) if (a !== b && b.name.isEmpty() && !b.weg && (b.n < a.n || (b.n == a.n && a.id < b.id)) && a.naehe(b) >= ZUSAMMEN) { verlegen(b.id, a.id); noch = true; break@aussen } } }
    private fun verlegen(von: Int, zu: Int) { val z = person(zu); for (e in alle.values) for (g in e.g) if (g.person == von) { g.person = zu; z.dazu(g.v) }; personen.remove(von); schmutzig = true }

    /** Personen mit ihren mittleren Merkmalen, zum Vergleichen mit denen vom Handy */
    @Synchronized fun fuerEinklang() = personen.values.filter { it.n >= 2 || (it.n > 0 && it.name.isNotEmpty()) }.map { p -> de.gansklebrig.piks.Einklang.Person(p.id.toLong(), p.name, p.weg, p.n, FloatArray(192) { p.m[it] / p.n }) }

    // ---------- Für die Oberfläche ----------
    /** Alles auf einmal: Personen mit ihren Bildern, Begriffe mit ihren Bildern */
    @Synchronized fun uebersicht(): Map<String, Any?> { val nach = Bestand.nach; val p = LinkedHashMap<Int, LinkedHashSet<String>>(); val w = HashMap<String, ArrayList<String>>(); val bild = HashMap<Int, Float>()
        for ((id, e) in alle) { val d = nach[id] ?: continue; for (x in e.worte) w.getOrPut(x) { ArrayList() } += id; for (g in e.g) if (g.person > 0) { p.getOrPut(g.person) { LinkedHashSet() } += id; bild.merge(g.person, g.b * maxOf(1, d.breite), ::maxOf) } }
        return mapOf("an" to an, "geht" to Netze.vorhanden, "personen" to p.entries.mapNotNull { (id, l) -> val x = personen[id] ?: return@mapNotNull null; mapOf("id" to id, "name" to x.name, "weg" to x.weg, "l" to l.toList(), "v" to (bild[id] ?: 0f).toInt()) }, "dinge" to w) }
    @Synchronized fun benennen(id: Int, n: String): Int { val x = personen[id] ?: throw Grund("Diese Person gibt es nicht mehr."); val name = n.trim().take(60); val gleich = if (name.isEmpty()) null else personen.values.firstOrNull { it.id != id && it.name.equals(name, true) }; schmutzig = true; val z = if (gleich != null) { verlegen(id, gleich.id); gleich.id } else { x.name = name; id }; fassung++; sichern(); return z }
    @Synchronized fun ausblenden(id: Int, weg: Boolean) { personen[id]?.weg = weg; schmutzig = true; fassung++; sichern() }
    /** Das ist jemand anderes: Die Gesichter auf diesen Bildern verlassen die Person und finden sich neu */
    @Synchronized fun nicht(id: Int, ids: Collection<String>) { val alt = personen[id] ?: return; for (d in ids) for (g in alle[d]?.g ?: continue) if (g.person == id) { alt.dazu(g.v, -1); val p = personen.values.filter { it.id != id && it.n > 0 }.maxByOrNull { it.naehe(g.v) }?.takeIf { it.naehe(g.v) >= GLEICH } ?: Person(naechste++).also { personen[it.id] = it }; p.dazu(g.v); g.person = p.id }; schmutzig = true; fassung++; sichern() }
    @Synchronized private fun bestes(id: Int): Pair<Ding, G>? { val nach = Bestand.nach; val fuerSich = Bestand.fuerSich(); return alle.entries.asSequence().mapNotNull { (d, e) -> nach[d]?.takeIf { !fuerSich(it) }?.let { x -> e.g.filter { it.person == id }.maxByOrNull { it.b }?.let { x to it } } }.maxByOrNull { (d, g) -> g.b * d.breite } }
    /** Ausschnitt mit dem deutlichsten Gesicht dieser Person */
    fun portraet(id: Int): ByteArray { val (d, g) = bestes(id) ?: throw Grund("Kein Bild"); val b = if (d.art == VIDEO) Bilder.ausFf(d.datei, d.dauer / 3, 1280) else Bilder.lesen(d.datei, if (g.b > .2f) 1280 else 3000); val k = maxOf(g.b * b.width, g.h * b.height) * 1.7f; val s = minOf(k, minOf(b.width, b.height).toFloat()).toInt().coerceAtLeast(8); val x = ((g.x + g.b / 2) * b.width - s / 2).toInt().coerceIn(0, b.width - s); val y = ((g.y + g.h * .42f) * b.height - s / 2).toInt().coerceIn(0, b.height - s)
        val z = java.awt.image.BufferedImage(s, s, java.awt.image.BufferedImage.TYPE_INT_RGB); z.createGraphics().let { it.drawImage(b, -x, -y, null); it.dispose() }; return java.io.ByteArrayOutputStream().also { Bilder.jpeg(if (s > 260) Bilder.masse(z, 260, 260) else z, .88f, it) }.toByteArray() }
}
