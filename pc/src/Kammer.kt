package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Safe
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Wohin eine Rechnung schreibt und woraus sie liest: eine gewöhnliche Datei oder ein [Kammer.Fach], das auf der Platte verschlüsselt ist */
interface Ablage { val lesen: String; val schreiben: String; val laenge: Long; fun aus(): OutputStream; fun ein(): InputStream; fun weg() }
class Platte(val f: File) : Ablage { override val lesen get() = f.path; override val schreiben get() = f.path; override val laenge get() = f.length(); override fun aus(): OutputStream = java.io.FileOutputStream(f); override fun ein(): InputStream = java.io.FileInputStream(f); override fun weg() { f.delete() } }

/**
 * Arbeiten mit Aufnahmen aus dem Tresor, ohne dass etwas offen auf die Platte kommt.
 * Aufnahmen heißen hier `s-<Kennung>`; ffmpeg liest sie über den eigenen Rechner (127.0.0.1), entschlüsselt wird nur im Arbeitsspeicher.
 * Zwischenstände und Ergebnisse liegen in [Fach]: AES-CTR mit einem Zufallsschlüssel, den es nur im Arbeitsspeicher gibt. Nach einem Absturz ist der Rest auf der Platte wertlos.
 * ffmpeg kann in ein Fach nur schreiben, wenn es darin springen darf (Kopf einer MP4-Datei). Das kann sein FTP, darum gibt es hier einen winzigen FTP-Dienst, der nur diese Fächer kennt.
 */
object Kammer {
    const val VOR = "s-"
    /** Vor der Adresse eines Fachs: Ohne den Schalter hält ffmpeg FTP für einen Strom, in dem es nicht zurück darf */
    val MP4 = listOf("-ftp-write-seekable", "1", "-f", "mp4")
    fun ist(id: String) = id.startsWith(VOR)

    // ---------- Schlüssel ----------
    /** Bleibt, solange der Tresor offen ist oder noch ein Film daraus gerechnet wird */
    private var schluessel: ByteArray? = null; private var nutzer = 0; private var offen = false
    @Synchronized fun auf(s: ByteArray) { schluessel?.fill(0); schluessel = s.clone(); offen = true }
    @Synchronized fun zu() { offen = false; if (nutzer == 0) leeren() }
    private fun leeren() { schluessel?.fill(0); schluessel = null; dinge.clear(); bilder.values.forEach { it.fill(0) }; bilder.clear(); Auge.geheimesWeg(); leicht.values.forEach { it.weg() }; leicht.clear(); genau?.weg(); genau = null; gedreht.values.forEach { it.weg() }; gedreht.clear(); Foto.vergessen(); VideoWerk.vergessen(); Mosaik.vergessen() }
    @Synchronized private fun halten() { if (schluessel == null) throw Grund("Der Tresor ist zu."); nutzer++ }
    @Synchronized private fun lassen() { nutzer--; if (nutzer == 0 && !offen) leeren() }
    val laeuft: Boolean @Synchronized get() = nutzer > 0
    /** Eine Arbeit mit Aufnahmen aus dem Tresor; er darf sich währenddessen schließen. Anmelden beim Anstellen, nicht erst beim Beginn. */
    class Pfand : AutoCloseable { private var da = true; init { halten() }; @Synchronized override fun close() { if (da) { da = false; lassen() } } }
    @Synchronized private fun k(): ByteArray = schluessel?.clone() ?: throw Grund("Der Tresor ist zu.")

    /** Den fertigen Film in den Tresor legen */
    fun ablegen(f: Fach, name: String, wohin: String, b: Int, h: Int, dauer: Long, ab: () -> Boolean, fort: (Float) -> Unit): String { val s = k(); try { return TresorPc.filmHinein(s, f, name, wohin, b, h, dauer, ab, fort) } finally { s.fill(0) } }

    /** Dasselbe für ein Foto */
    fun fotoAblegen(b: java.awt.image.BufferedImage, name: String, von: Ding): String { val f = Fach(); try { f.aus().buffered(1 shl 16).use { Bilder.jpeg(b, .95f, it) }; val s = k(); try { return TresorPc.filmHinein(s, f, name, ordnerVon(listOf(von)), b.width, b.height, 0, { false }, {}, BILD, von.datum) } finally { s.fill(0) } } finally { f.weg() } }
    fun ordnerVon(l: List<Ding?>) = TresorPc.ordnerVon(l.filterNotNull().map { Umkehr.herkunft(it.id) }.filter(::ist).map { it.removePrefix(VOR) })
    /** Zwischenstand einer Rechnung: verschlüsselt, sobald etwas aus dem Tresor dabei ist */
    fun zwischen(geheim: Boolean, name: String, endung: String): Ablage = if (geheim) Fach() else Platte(File.createTempFile(name, endung, Orte.temp))

    // ---------- Aufnahmen ----------
    private val dinge = ConcurrentHashMap<String, Ding>()
    fun melden(l: List<TresorPc.Inhalt>) { for (i in l) if (i.art != AUDIO) dinge.getOrPut(VOR + i.id) { Ding(VOR + i.id, i.art, i.datei, i.groesse, 0, i.datum, i.breite, i.hoehe, i.dauer, false, i.name) } }
    fun ding(id: String): Ding? = dinge[id]
    fun offen(id: String): Safe.Offen = Safe.Offen(k(), (dinge[id] ?: throw Grund("Der Tresor ist zu.")).datei)
    /** wird beim Start gesetzt */
    @Volatile var port = 0; @Volatile var geheim = ""
    fun adresse(id: String) = "http://127.0.0.1:$port/kammer?id=$id&g=$geheim"
    private val bilder = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, ByteArray>(64, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ByteArray>?) = size > 500 })
    private fun roh(d: Ding, kante: Int): java.awt.image.BufferedImage { val b = offen(d.id).strom().use { it.readBytes() }; return try { Bilder.ausSpeicher(b, d.name, if (kante <= 0) 20_000 else kante) ?: Bilder.ausQuelle(d.ein, 0, kante) } finally { b.fill(0) } }
    fun lesen(d: Ding, kante: Int) = roh(d, kante)
    /** Vorschaubild an der Stelle [ms], nur im Arbeitsspeicher gemerkt */
    fun bild(d: Ding, ms: Long, kante: Int): ByteArray = bilder["${d.id}/${ms / 100}/$kante"] ?: java.io.ByteArrayOutputStream().also { Bilder.jpeg(if (d.art == VIDEO) Bilder.ausQuelle(leicht[d.id]?.takeIf { it.fertig }?.lesen ?: d.ein, minOf(ms, maxOf(0, d.dauer - 150)), kante) else roh(d, kante), .84f, it) }.toByteArray().also { bilder["${d.id}/${ms / 100}/$kante"] = it }

    /** Leichte Fassung für die flüssige Vorschau, siehe [Leicht] */
    val leicht = ConcurrentHashMap<String, Fach>()
    /** Umgedrehte Zwischenfilme ([Umkehr]) aus Aufnahmen im Tresor. Es gibt sie nur, solange er offen ist; danach entstehen sie bei Bedarf neu. */
    val gedreht = ConcurrentHashMap<String, Fach>()
    fun umgekehrt(id: String): Fach = gedreht[id] ?: throw Grund("Der umgedrehte Teil muss neu gerechnet werden.")
    /** Die genaue Vorschau */
    @Volatile var genau: Fach? = null

    // ---------- Verschlüsselte Zwischenstände ----------
    private val faecher = ConcurrentHashMap<String, Fach>()
    fun fach(name: String) = faecher[name]
    class Fach : Ablage {
        val name = Safe.zufall(16).joinToString("") { "%02x".format(it) }; private val f = File.createTempFile("fach", ".dat", Orte.temp); private val r = RandomAccessFile(f, "rw"); private val k = SecretKeySpec(Safe.zufall(32), "AES"); @Volatile private var n = 0L; @Volatile var fertig = false
        init { faecher[name] = this }
        override val laenge get() = n; override val lesen get() = "http://127.0.0.1:$port/fach?n=$name&g=$geheim"; override val schreiben get() = "ftp://piks:$name@127.0.0.1:${Ftp.port}/$name"
        private fun gcm(pos: Long): Cipher { val iv = java.nio.ByteBuffer.allocate(16).putLong(0).putLong(pos / 16).array(); return Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k, IvParameterSpec(iv)); val v = (pos % 16).toInt(); if (v > 0) update(ByteArray(v)) } }
        fun rein(pos: Long, b: ByteArray, off: Int, m: Int) { if (m <= 0) return; val c = gcm(pos).update(b, off, m) ?: ByteArray(0); synchronized(r) { r.seek(pos); r.write(c); if (c.size < m) throw java.io.IOException("Verschlüsseln"); n = maxOf(n, pos + m) } }
        fun raus(pos: Long, b: ByteArray, off: Int, m: Int): Int { val x = minOf(m.toLong(), n - pos).toInt(); if (x <= 0) return -1; val e = ByteArray(x); synchronized(r) { r.seek(pos); r.readFully(e) }; return gcm(pos).update(e, 0, x, b, off) }
        /** ffmpeg legt auf, ohne auf die Quittung zu warten: erst weiterlesen, wenn alles angekommen ist */
        internal val schreibt = java.util.concurrent.atomic.AtomicInteger(); fun angekommen() { val ende = System.nanoTime() + 60_000_000_000L; while (schreibt.get() > 0 && System.nanoTime() < ende) Thread.sleep(5) }
        override fun aus(): OutputStream = object : OutputStream() { var p = 0L; override fun write(x: Int) = write(byteArrayOf(x.toByte()), 0, 1); override fun write(b: ByteArray, off: Int, m: Int) { rein(p, b, off, m); p += m } }
        override fun ein(): InputStream = object : InputStream() { var p = 0L; val e = ByteArray(1); override fun read() = if (read(e, 0, 1) < 1) -1 else e[0].toInt() and 255; override fun read(b: ByteArray, off: Int, m: Int): Int { if (m == 0) return 0; val x = raus(p, b, off, m); if (x > 0) p += x; return x } }
        override fun weg() { faecher.remove(name); runCatching { r.close() }; if (!f.delete()) { f.deleteOnExit(); Thread { repeat(40) { Thread.sleep(250); if (f.delete() || !f.exists()) return@Thread } }.apply { isDaemon = true }.start() } }   // Windows löscht nicht, solange z. B. der Virenschutz hineinsieht
    }

    /** Gerade so viel FTP, wie ffmpeg zum Schreiben braucht: anmelden, an einer Stelle ansetzen (REST), ablegen (STOR), nachlesen (RETR) */
    private object Ftp {
        private val s = ServerSocket(0, 20, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))); val port get() = s.localPort
        init { Thread({ while (true) { val c = try { s.accept() } catch (e: java.io.IOException) { break }; Thread({ runCatching { c.use(::reden) } }, "fach").apply { isDaemon = true }.start() } }, "faecher").apply { isDaemon = true }.start() }
        private fun reden(c: Socket) { c.tcpNoDelay = true; val e = c.getInputStream().bufferedReader(Charsets.ISO_8859_1); val a = c.getOutputStream(); fun sag(t: String) = synchronized(a) { a.write("$t\r\n".toByteArray()); a.flush() }
            var f: Fach? = null; var ab = 0L; var daten: ServerSocket? = null; var leitung: Thread? = null; var offen: Socket? = null; var brach = false
            fun ende() { leitung?.join(60_000); leitung = null }   // nie abschneiden: Was schon unterwegs ist, gehört noch in das Fach
            try { sag("220 Piks"); while (true) { val z = e.readLine() ?: break; val w = z.substringBefore(' ').uppercase(); val t = z.substringAfter(' ', "").trim()
                if (f == null && w !in setOf("USER", "PASS", "QUIT", "FEAT")) { sag("530 Nein"); continue }
                when (w) { "USER" -> sag("331 Weiter"); "PASS" -> { f = fach(t); sag(if (f != null) "230 Gut" else "530 Nein") }; "FEAT" -> sag("211 Nichts"); "TYPE" -> sag("200 Gut"); "PWD" -> sag("257 \"/\""); "CWD" -> sag("250 Gut"); "OPTS" -> sag("200 Gut")
                    "SIZE" -> if (f!!.laenge > 0) sag("213 ${f!!.laenge}") else sag("550 Leer")
                    "EPSV", "PASV" -> { ende(); daten?.close(); val d = ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))); d.soTimeout = 20_000; daten = d; sag(if (w == "EPSV") "229 Gut (|||${d.localPort}|)" else "227 Gut (127,0,0,1,${d.localPort shr 8},${d.localPort and 255})") }
                    "REST" -> { ab = t.toLongOrNull() ?: 0; sag("350 Gut") }
                    "STOR", "RETR" -> { val d = daten; val g = f!!; if (d == null) { sag("425 Nein"); continue }; val von = ab; ab = 0; brach = false; sag("150 Los"); val x = try { d.accept() } catch (_: java.io.IOException) { sag("425 Nein"); continue } finally { d.close(); daten = null }; offen = x; if (w == "STOR") g.schreibt.incrementAndGet()
                        leitung = Thread({ var gut = true; try { x.use { val b = ByteArray(1 shl 18); var p = von; if (w == "STOR") { val i = x.getInputStream(); while (true) { val m = i.read(b); if (m < 0) break; g.rein(p, b, 0, m); p += m } } else { val o = x.getOutputStream(); while (true) { val m = g.raus(p, b, 0, b.size); if (m < 0) break; o.write(b, 0, m); p += m } } } } catch (_: java.io.IOException) { gut = w == "RETR" } finally { if (w == "STOR") g.schreibt.decrementAndGet() }; if (!brach) sag(if (gut) "226 Fertig" else "451 Speicher") }, "fach-daten").apply { isDaemon = true; start() } }
                    "ABOR" -> { brach = true; ende(); sag("226 Halt") }
                    "QUIT" -> { ende(); sag("221 Ende"); return }; else -> sag("502 Kenne ich nicht") } } } finally { ende(); runCatching { offen?.close() }; daten?.close() } }
    }
}
