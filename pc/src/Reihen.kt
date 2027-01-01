package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Motiv
import java.awt.image.BufferedImage
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Reihen fast gleicher Fotos und unscharfe Bilder, dieselben Rechnungen und Grenzen wie `Aufraeumen` am Handy. Vorgeschlagen wird nur, markiert nie von selbst. */
object Reihen {
    /** [schaerfe]: 0 = verwaschen, ab etwa 0,2 brauchbar · [klein]: 16×16 Graubild zum Vergleichen */
    class Guete(val stand: Long, val schaerfe: Float, val klein: ByteArray)
    const val UNSCHARF = .165f; private const val KENNUNG = 0x50494B52
    private val werte = ConcurrentHashMap<String, Guete>(); private val ablage get() = File(Orte.daten, "guete.dat"); private var gelesen = false
    /** Alles Gemerkte weg: Die nächste Suche sieht sich jede Datei neu an */
    fun vergessen() { lesen(); werte.clear(); File(Orte.daten, "filmbilder").deleteRecursively() }
    private fun kenn(d: Ding) = d.geaendert * 31 + d.groesse
    @Synchronized private fun lesen() { if (gelesen) return; gelesen = true; runCatching { if (ablage.exists()) DataInputStream(ablage.inputStream().buffered(1 shl 16)).use { e -> require(e.readInt() == KENNUNG); repeat(e.readInt()) { val id = e.readUTF(); val s = e.readLong(); val f = e.readFloat(); val k = ByteArray(256); e.readFully(k); werte[id] = Guete(s, f, k) } } }.onFailure { protokoll("guete.dat", it) } }
    @Synchronized private fun sichern() { val nach = Bestand.nach; val l = werte.entries.filter { it.key in nach }; runCatching { val n = File(ablage.path + ".neu"); DataOutputStream(n.outputStream().buffered(1 shl 16)).use { a -> a.writeInt(KENNUNG); a.writeInt(l.size); for ((id, g) in l) { a.writeUTF(id); a.writeLong(g.stand); a.writeFloat(g.schaerfe); a.write(g.klein) } }; java.nio.file.Files.move(n.toPath(), ablage.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }.onFailure { protokoll("guete.dat sichern", it) } }
    fun messen(b0: BufferedImage, stand: Long = 0): Guete { val f = 400f / maxOf(b0.width, b0.height); val b = if (f < .95f) Bilder.masse(b0, maxOf(1, (b0.width * f).toInt()), maxOf(1, (b0.height * f).toInt())) else b0; val w = b.width; val h = b.height; val p = px(b); val g = IntArray(w * h) { val c = p[it]; ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 }; return Guete(stand, schaerfe(g, w, h), klein(g, w, h)) }
    /** Wie fein sind die Kanten in den sechs kontrastreichsten von 36 Feldern? So zählt ein scharfes Motiv auch vor verschwommenem Hintergrund. */
    private fun schaerfe(g: IntArray, w: Int, h: Int): Float { if (w < 24 || h < 24) return 1f; val d = LongArray(36); val l = LongArray(36); val n = IntArray(36)
        for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; val k = y * 6 / h * 6 + x * 6 / w; d[k] += (Math.abs(g[i + 1] - g[i - 1]) + Math.abs(g[i + w] - g[i - w])).toLong(); l[k] += Math.abs(4 * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w]).toLong(); n[k]++ }
        val o = (0 until 36).filter { n[it] > 0 }.sortedByDescending { d[it].toFloat() / n[it] }.take(6); val dd = o.map { d[it].toFloat() / n[it] }.average(); val ll = o.map { l[it].toFloat() / n[it] }.average(); return (ll / (dd + 4)).toFloat() }
    private fun klein(g: IntArray, w: Int, h: Int): ByteArray { val s = LongArray(256); val n = IntArray(256); for (y in 0 until h) for (x in 0 until w) { val k = y * 16 / h * 16 + x * 16 / w; s[k] += g[y * w + x].toLong(); n[k]++ }; return ByteArray(256) { (s[it] / maxOf(1, n[it])).toInt().toByte() } }
    /** Gleicht das Muster von Hell und Dunkel fast genau? Einfarbige Bilder gelten nie als ähnlich. */
    fun aehnlich(a: ByteArray, b: ByteArray): Boolean { var ma = 0.0; var mb = 0.0; for (i in 0 until 256) { ma += a[i].toInt() and 255; mb += b[i].toInt() and 255 }; ma /= 256; mb /= 256; if (Math.abs(ma - mb) > 25) return false
        var ab = 0.0; var aa = 0.0; var bb = 0.0; for (i in 0 until 256) { val x = (a[i].toInt() and 255) - ma; val y = (b[i].toInt() and 255) - mb; ab += x * y; aa += x * x; bb += y * y }; return aa > 256 * 9 && bb > 256 * 9 && ab / Math.sqrt(aa * bb) > .93 }
    private fun schirm(d: Ding) = d.datei.path.contains("screenshot", true) || d.datei.path.contains("bildschirmfoto", true)

    /** Erst messen, was noch fehlt, dann (Reihen, das schärfste vorn · unscharfe). Nur was auf dem PC liegt. */
    fun suchen(alle: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean): Pair<List<List<Ding>>, List<Ding>> {
        val l = nachmessen(alle, melde, ab); val fav = Merk.hole("fav", emptyList<String>()).toHashSet(); return ordnen(l.mapNotNull { d -> werte[d.id]?.let { d to it } }, fav) }
    /** Dasselbe Foto in anderer Qualität und nur Ähnliches, das beste jeweils vorn, siehe [Motiv] */
    fun fassungen(alle: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean): Motiv.Fund<Ding> { val l = nachmessen(alle, melde, ab); val graue = object : LinkedHashMap<String, IntArray>(64, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, IntArray>?) = size > 900 }
        return Motiv.suchen(l.mapNotNull { d -> werte[d.id]?.let { Motiv.Bild(d, it.klein, d.breite, d.hoehe, d.groesse, d.datum) } }, ab, { melde("Vergleicht Fotos miteinander", it) }) { d, w, h -> graue.getOrPut("${d.id}/$w/$h") { runCatching { val p = px(Bilder.masse(Bilder.lesen(d.datei, 400), w, h)); IntArray(w * h) { val c = p[it]; ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 } }.getOrNull() ?: return@suchen null } } }
    /** Zwölf kleine Graubilder aus einem Video, gemerkt auf der Platte */
    private fun filmBild(d: Ding): ByteArray? { val o = File(Orte.daten, "filmbilder").apply { mkdirs() }; val f = File(o, "${d.id.hashCode().toUInt().toString(36)}_${(kenn(d) xor d.dauer).toULong().toString(36)}"); val n = Motiv.STELLEN * Motiv.SEITE * Motiv.SEITE; if (f.length() == n.toLong()) return f.readBytes()
        val s = Motiv.stellen(d.dauer); val k = Motiv.SEITE; val a = ArrayList<String>(); for (t in s) a += listOf("-threads", "1", "-ss", dez(t / 1000.0), "-i", d.ein); a += listOf("-filter_complex", s.indices.joinToString("") { "[$it:v:0]scale=$k:$k:flags=area,format=gray,trim=end_frame=1,setpts=0[b$it];" } + s.indices.joinToString("") { "[b$it]" } + "vstack=inputs=${s.size}", "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "gray", "-")
        val p = Ff.start(*a.toTypedArray()); p.outputStream.close(); val b = p.inputStream.use { it.readNBytes(n + 1) }; p.waitFor(); if (b.size != n) return null; runCatching { val t = File(f.path + ".neu"); t.writeBytes(b); java.nio.file.Files.move(t.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }; return b }
    /** Dasselbe Video in anderer Fassung und nur Ähnliches, siehe [Motiv] */
    fun filme(alle: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean): Motiv.Fund<Ding> { val l = alle.filter { it.art == VIDEO && !it.fern && !it.geheim && it.breite > 0 }.map { Motiv.Film(it, it.dauer, it.breite, it.hoehe, it.groesse) }; val k = Motiv.kandidaten(l); val da = ConcurrentHashMap<String, ByteArray>(); val i = AtomicInteger()
        viele(k.size) { x -> if (!ab()) { val d = k[x].d; runCatching { filmBild(d) }.getOrNull()?.let { da[d.id] = it }; melde("Sieht sich Videos an, ${i.incrementAndGet()} von ${k.size}", i.get().toFloat() / k.size) } }; if (ab()) throw InterruptedException("abgebrochen"); return Motiv.filme(l, ab) { da[it.id] } }
    private fun nachmessen(alle: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean): List<Ding> {
        lesen(); val l = alle.filter { it.art == BILD && !it.fern && !it.geheim && it.datei.extension.lowercase() != "gif" }; val offen = l.filter { werte[it.id]?.stand != kenn(it) }; val i = AtomicInteger()
        try { viele(offen.size) { k -> if (!ab()) { val d = offen[k]; runCatching { werte[d.id] = messen(Bilder.lesen(d.datei, 400), kenn(d)) }; val n = i.incrementAndGet(); if (n % 10 == 0) melde("Sieht sich Fotos an, $n von ${offen.size}", n.toFloat() / offen.size) } } } finally { if (offen.isNotEmpty()) sichern() }
        if (ab()) throw InterruptedException("abgebrochen"); return l }
    /** höchstens zehn Minuten auseinander und fast dasselbe Bild */
    internal fun ordnen(m: List<Pair<Ding, Guete>>, fav: Set<String>): Pair<List<List<Ding>>, List<Ding>> { val l = m.sortedByDescending { it.first.datum }; val o = ArrayList<List<Ding>>(); val weg = HashSet<String>(); val g = m.associate { it.first.id to it.second }
        for (i in l.indices) { val (a, ga) = l[i]; if (a.id in weg) continue; val r = arrayListOf(a); var letzte = a; var j = i + 1
            while (j < l.size && letzte.datum - l[j].first.datum <= 600_000) { val (b, gb) = l[j]; if (b.id !in weg && (b.breite > b.hoehe) == (a.breite > a.hoehe) && aehnlich(ga.klein, gb.klein)) { r += b; letzte = b; weg += b.id }; j++ }
            if (r.size > 1) { val voll = r.maxOf { it.breite.toLong() * it.hoehe } * 9 / 10; o += r.sortedWith(compareByDescending<Ding> { it.id in fav }.thenByDescending { it.name.contains("_Piks") }.thenByDescending { it.breite.toLong() * it.hoehe >= voll }.thenByDescending { g[it.id]!!.schaerfe }.thenByDescending { it.groesse }) } }
        return o to l.filter { (d, q) -> q.schaerfe < UNSCHARF && d.id !in fav && !schirm(d) }.map { it.first } }
}
