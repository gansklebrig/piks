package de.gansklebrig.piks.pc

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

// ---------- JSON, so viel wie nötig ----------
object Js {
    fun text(o: Any?): String = StringBuilder().also { rein(it, o) }.toString()
    private fun rein(s: StringBuilder, o: Any?) { when (o) { null -> s.append("null"); is String -> wort(s, o); is Boolean -> s.append(o); is Double -> s.append(if (o.isFinite()) o else 0); is Float -> s.append(if (o.isFinite()) o else 0); is Number -> s.append(o)
        is Map<*, *> -> { s.append('{'); var e = true; for ((k, v) in o) { if (!e) s.append(','); e = false; wort(s, k.toString()); s.append(':'); rein(s, v) }; s.append('}') }
        is Iterable<*> -> { s.append('['); var e = true; for (v in o) { if (!e) s.append(','); e = false; rein(s, v) }; s.append(']') }
        is Array<*> -> rein(s, o.asList()); is DoubleArray -> rein(s, o.asList()); is LongArray -> rein(s, o.asList()); is IntArray -> rein(s, o.asList()); is FloatArray -> rein(s, o.asList()); else -> wort(s, o.toString()) } }
    private fun wort(s: StringBuilder, w: String) { s.append('"'); for (c in w) when { c == '"' -> s.append("\\\""); c == '\\' -> s.append("\\\\"); c == '\n' -> s.append("\\n"); c < ' ' || c == '\u2028' || c == '\u2029' || c == '<' -> s.append("\\u%04x".format(c.code)); else -> s.append(c) }; s.append('"') }
    fun lies(t: String): Any? = Leser(t).ganz()
    private class Leser(val t: String) { var i = 0
        fun ganz(): Any? { val v = wert(0); leer(); if (i < t.length) fehler(); return v }
        private fun fehler(): Nothing = throw IllegalArgumentException("JSON bei $i"); private fun leer() { while (i < t.length && t[i] <= ' ') i++ }
        private fun wert(tief: Int): Any? { if (tief > 60) fehler(); leer(); if (i >= t.length) fehler(); return when (val c = t[i]) {
            '{' -> { i++; val m = LinkedHashMap<String, Any?>(); leer(); if (t.getOrNull(i) == '}') { i++; return m }; while (true) { leer(); val k = str(); leer(); if (t.getOrNull(i++) != ':') fehler(); m[k] = wert(tief + 1); leer(); when (t.getOrNull(i++)) { ',' -> {}; '}' -> return m; else -> fehler() } }; @Suppress("UNREACHABLE_CODE") m }
            '[' -> { i++; val l = ArrayList<Any?>(); leer(); if (t.getOrNull(i) == ']') { i++; return l }; while (true) { l += wert(tief + 1); leer(); when (t.getOrNull(i++)) { ',' -> {}; ']' -> return l; else -> fehler() } }; @Suppress("UNREACHABLE_CODE") l }
            '"' -> str(); 't' -> fest("true", true); 'f' -> fest("false", false); 'n' -> fest("null", null)
            else -> { val a = i; while (i < t.length && (t[i].isDigit() || t[i] in "+-.eE")) i++; if (a == i) fehler(); val z = t.substring(a, i); c.let { }; z.toLongOrNull() ?: z.toDoubleOrNull() ?: fehler() } } }
        private fun fest(w: String, v: Any?): Any? { if (!t.startsWith(w, i)) fehler(); i += w.length; return v }
        private fun str(): String { if (t.getOrNull(i++) != '"') fehler(); val s = StringBuilder(); while (true) { val c = t.getOrNull(i++) ?: fehler(); if (c == '"') return s.toString(); if (c != '\\') { s.append(c); continue }; when (val d = t.getOrNull(i++)) { 'n' -> s.append('\n'); 't' -> s.append('\t'); 'r' -> s.append('\r'); 'b' -> s.append('\b'); 'f' -> s.append('\u000c'); 'u' -> { s.append(t.substring(i, i + 4).toInt(16).toChar()); i += 4 }; '"', '\\', '/' -> s.append(d); else -> fehler() } } } }
}
/** Bequemer Zugriff auf gelesenes JSON */
@Suppress("UNCHECKED_CAST") class J(o: Any?) { val m = o as? Map<String, Any?> ?: emptyMap()
    fun s(k: String, d: String = "") = m[k] as? String ?: d; fun l(k: String, d: Long = 0) = (m[k] as? Number)?.toLong() ?: d; fun i(k: String, d: Int = 0) = (m[k] as? Number)?.toInt() ?: d; fun f(k: String, d: Float = 0f) = (m[k] as? Number)?.toFloat() ?: d; fun d(k: String, d: Double = 0.0) = (m[k] as? Number)?.toDouble() ?: d; fun b(k: String, d: Boolean = false) = m[k] as? Boolean ?: d
    fun j(k: String) = J(m[k]); fun a(k: String): List<Any?> = m[k] as? List<Any?> ?: emptyList(); fun hat(k: String) = m[k] != null }

/** Verständliche Meldung für den Nutzer */
class Grund(s: String) : Exception(s)

val windows = System.getProperty("os.name").startsWith("Windows")
object Orte {
    val daten: File = File(System.getProperty("piks.daten") ?: ((System.getenv("LOCALAPPDATA") ?: (System.getProperty("user.home") + "/.local/share")) + File.separator + "Piks")).apply { mkdirs() }
    val klein = File(daten, "klein").apply { mkdirs() }; val bildchen = File(daten, "bildchen").apply { mkdirs() }; val temp = File(daten, "temp").apply { mkdirs() }; val tresor = File(daten, "tresor").apply { mkdirs() }; /** verbundene Lieder ([LiederBau]) */ val lieder = File(daten, "Verbundene Lieder").apply { mkdirs() }
    /** Programmordner: hier liegen ffmpeg und die Oberfläche */
    val programm: File = System.getProperty("piks.programm")?.let { File(it) } ?: File(Orte::class.java.protectionDomain.codeSource.location.toURI()).parentFile
}
/** Erst vollständig daneben schreiben, dann tauschen: Bei einem Absturz bleibt der alte Stand heil */
fun File.sicherSchreiben(t: String) { val n = File(parentFile, "$name.neu"); n.writeText(t); Files.move(n.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
fun protokoll(s: String, e: Throwable? = null) = synchronized(Orte) { runCatching { val f = File(Orte.daten, "protokoll.txt"); if (f.length() > 1_000_000) f.delete(); f.appendText("${java.time.LocalDateTime.now().withNano(0)} $s${if (e != null) ": " + e.stackTraceToString().take(1500) else ""}\n") } }

/** ffmpeg und ffprobe */
object Ff {
    private fun pfad(n: String): String { val f = File(Orte.programm, "ffmpeg/$n" + if (windows) ".exe" else ""); return if (f.exists()) f.path else n }
    val ffmpeg by lazy { pfad("ffmpeg") }; val ffprobe by lazy { pfad("ffprobe") }
    private val laufend = java.util.Collections.synchronizedSet(HashSet<Process>())
    init { Runtime.getRuntime().addShutdownHook(Thread { synchronized(laufend) { laufend.toList() }.forEach { it.destroyForcibly() } }) }
    fun merken(p: Process) { laufend += p; p.onExit().thenRun { laufend -= p } }
    val GRUND get() = listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin")
    fun start(vararg a: String, fehlerNach: File? = null): Process { val b = ProcessBuilder(listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin") + a); b.redirectError(if (fehlerNach != null) ProcessBuilder.Redirect.to(fehlerNach) else ProcessBuilder.Redirect.DISCARD); val p = b.start(); merken(p); return p }
    /** Läuft bis zum Ende; wirft bei Fehlern */
    fun lauf(vararg a: String, ab: () -> Boolean = { false }) { val f = File.createTempFile("ffm", ".txt", Orte.temp); try { val p = start(*a, fehlerNach = f); p.outputStream.close(); while (!p.waitFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)) if (ab()) { p.destroyForcibly().waitFor(); throw InterruptedException("abgebrochen") }; if (p.exitValue() != 0) throw IllegalStateException("ffmpeg: " + f.readText().take(800)) } finally { f.delete() } }
    fun probe(f: File) = probe(f.path)
    fun probe(f: String): J { val p = ProcessBuilder(ffprobe, "-v", "error", "-print_format", "json", "-show_format", "-show_streams", f).redirectError(ProcessBuilder.Redirect.DISCARD).start(); laufend += p; val t = p.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8); if (!p.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly(); laufend -= p; return J(runCatching { Js.lies(t) }.getOrNull()) }
    /** Zahl der Bilder in einem Video, ohne sie zu entschlüsseln */
    fun bilder(f: File) = bilder(f.path)
    fun bilder(f: String): Long { val p = ProcessBuilder(ffprobe, "-v", "error", "-select_streams", "v:0", "-count_packets", "-show_entries", "stream=nb_read_packets", "-of", "csv=p=0", f).redirectError(ProcessBuilder.Redirect.DISCARD).start(); merken(p); val t = p.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8); if (!p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly(); return t.trim().trim(',').toLongOrNull() ?: -1 }
    /** Bilder ohne Farbvermerk rechnet ffmpeg ab Fassung 8 sonst um, sobald am Ziel „bt709“ steht */
    const val FARBMARKE = "setparams=range=tv:color_primaries=bt709:color_trc=bt709:colorspace=bt709"
    /** Einkanalton auf beide Seiten in voller Stärke; „-ac 2“ machte ihn 3 dB leiser */
    const val MONO = "pan=stereo|c0=c0|c1=c0"
    /** Ton als 48 kHz Stereo, 16 Bit; genau [n] Abtastpaare, Fehlendes ist still */
    fun ton(f: String, vonUs: Long, n: Long, aus: java.io.OutputStream, ab: () -> Boolean, mono: Boolean = false) { val p = start("-ss", "%.6f".format(java.util.Locale.US, vonUs / 1e6), "-i", f, "-vn", "-sn", "-map", "0:a:0", *(if (mono) arrayOf("-af", MONO) else arrayOf("-ac", "2")), "-ar", "48000", "-t", "%.6f".format(java.util.Locale.US, n / 48000.0 + .1), "-f", "s16le", "-"); p.outputStream.close()
        try { var rest = n * 4; val b = ByteArray(1 shl 16); p.inputStream.use { i -> while (rest > 0) { if (ab()) throw InterruptedException("abgebrochen"); val m = i.read(b, 0, minOf(b.size.toLong(), rest).toInt()); if (m < 0) break; aus.write(b, 0, m); rest -= m } }; stille(rest, aus) } finally { p.destroyForcibly() } }
    fun stille(byte: Long, aus: java.io.OutputStream) { var r = byte; val b = ByteArray(1 shl 14); while (r > 0) { val m = minOf(r, b.size.toLong()).toInt(); aus.write(b, 0, m); r -= m } }
}
/**
 * Große Bilddaten zwischen Piks und ffmpeg laufen über den eigenen Rechner (127.0.0.1) statt über die Ein- und Ausgabe des Programms:
 * Unter Windows sind deren Leitungen nur 4 KB groß, das bremste Full HD auf 6 und 4K auf unter ein Bild je Sekunde.
 */
class Rohr private constructor(val p: Process, private val k: java.nio.channels.SocketChannel) : java.io.Closeable {
    /** false = zu Ende */
    fun lies(b: java.nio.ByteBuffer): Boolean { b.clear(); while (b.hasRemaining()) if (k.read(b) < 0) return false; b.flip(); return true }
    fun schreib(b: java.nio.ByteBuffer) { while (b.hasRemaining()) k.write(b) }
    override fun close() { runCatching { k.close() } }
    companion object {
        /** [befehl] bekommt die Adresse, unter der Piks wartet */
        fun auf(fehlerNach: File?, befehl: (String) -> List<String>): Rohr {
            java.nio.channels.ServerSocketChannel.open().use { s ->
                s.setOption(java.net.StandardSocketOptions.SO_RCVBUF, 4 shl 20); s.bind(java.net.InetSocketAddress(java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0), 1); s.configureBlocking(false)
                val b = ProcessBuilder(befehl("tcp://127.0.0.1:${(s.localAddress as java.net.InetSocketAddress).port}?send_buffer_size=4194304&recv_buffer_size=4194304")); b.redirectError(if (fehlerNach != null) ProcessBuilder.Redirect.to(fehlerNach) else ProcessBuilder.Redirect.DISCARD); val p = b.start(); Ff.merken(p); p.outputStream.close(); val ende = System.nanoTime() + 60_000_000_000L
                while (true) { val k = s.accept(); if (k != null) { k.configureBlocking(true); runCatching { k.setOption(java.net.StandardSocketOptions.SO_SNDBUF, 4 shl 20) }; return Rohr(p, k) }; if (!p.isAlive) { val x = s.accept(); if (x != null) { x.configureBlocking(true); return Rohr(p, x) }; throw java.io.IOException("ffmpeg beendet") }; if (System.nanoTime() > ende) { p.destroyForcibly(); throw java.io.IOException("ffmpeg antwortet nicht") }; Thread.sleep(2) }
            }
        }
        fun bilder(byte: Int): java.nio.ByteBuffer = java.nio.ByteBuffer.allocateDirect(byte).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    }
}
fun InputStream.voll(b: ByteArray, n: Int = b.size): Boolean { var k = 0; while (k < n) { val m = read(b, k, n - k); if (m < 0) return false; k += m }; return true }

/** Eine lange Arbeit im Hintergrund mit Fortschritt; es läuft immer nur eine */
/** Filme und Collagen speichern: einer nach dem anderen, während man im nächsten Projekt weiterarbeitet (dessen Arbeiten laufen über [Arbeit]) */
object Schlange {
    class Auftrag(val nr: Int, val titel: String, /** herausgenommen, bevor er dran war */ internal val nie: () -> Unit, internal val tun: ((String, Float) -> Unit, () -> Boolean) -> Pair<String, List<String>>) { @Volatile var text = ""; @Volatile var anteil = -1f; @Volatile var halt = false }
    private val reihe = ArrayDeque<Auftrag>(); private var jetzt: Auftrag? = null; private var zaehler = 0; private val fertige = ArrayDeque<Map<String, Any?>>()
    val laeuft: Boolean get() = synchronized(this) { jetzt != null }
    /** Liefert den Platz: 0 = beginnt sofort */
    @Synchronized fun dazu(titel: String, nie: () -> Unit = {}, tun: ((String, Float) -> Unit, () -> Boolean) -> Pair<String, List<String>>): Map<String, Any?> { val a = Auftrag(++zaehler, titel, nie, tun); val platz = if (jetzt == null) 0 else reihe.size + 1; if (jetzt == null) { jetzt = a; Thread({ rechnen() }, "schlange").start() } else reihe += a; return mapOf("nr" to a.nr, "platz" to platz) }
    private fun rechnen() { while (true) { val a = synchronized(this) { jetzt } ?: return; var fehler = ""; var gut: Pair<String, List<String>> = "" to emptyList()
        try { gut = a.tun({ t, x -> if (!a.halt) { a.text = t; a.anteil = x } }, { a.halt }) } catch (e: InterruptedException) { gut = "Abgebrochen" to emptyList() } catch (e: Throwable) { if (a.halt) gut = "Abgebrochen" to emptyList() else if (e is Grund) fehler = e.message ?: "" else { protokoll(a.titel, e); fehler = "„${a.titel}“ hat nicht geklappt. Einzelheiten stehen im Protokoll." } }
        synchronized(this) { fertige += mapOf("nr" to a.nr, "ergebnis" to gut.first, "neu" to gut.second, "fehler" to fehler); while (fertige.size > 30) fertige.removeFirst(); jetzt = reihe.removeFirstOrNull() } } }
    @Synchronized fun ab(nr: Int) { jetzt?.let { if (it.nr == nr) stoppen(it) }; reihe.removeAll { (it.nr == nr).also { x -> if (x) it.nie() } } }
    private fun stoppen(a: Auftrag) { a.halt = true; a.text = "Wird abgebrochen"; a.anteil = -1f }
    /** Das Laufende und alles, was wartet */
    @Synchronized fun alleAb() { reihe.forEach { it.nie() }; reihe.clear(); jetzt?.let(::stoppen) }
    @Synchronized fun stand(): Map<String, Any?> = mapOf("l" to (listOfNotNull(jetzt) + reihe).map { mapOf("nr" to it.nr, "titel" to it.titel, "text" to it.text, "anteil" to it.anteil) }, "fertig" to fertige.toList())
}

object Arbeit {
    @Volatile var titel = ""; @Volatile var text = ""; @Volatile var anteil = -1f; @Volatile var laeuft = false; @Volatile private var halt = false; @Volatile var ergebnis = ""; @Volatile var fehler = ""; @Volatile var nr = 0; @Volatile var neu: List<String> = emptyList(); /** Ergebnis für die Oberfläche, etwa ein neuer Schnitt */ @Volatile var daten: Any? = null
    fun abbrechen() { halt = true }
    @Synchronized fun start(t: String, tun: ((String, Float) -> Unit, () -> Boolean) -> String): Boolean { if (laeuft) return false; laeuft = true; halt = false; titel = t; text = ""; anteil = -1f; ergebnis = ""; fehler = ""; neu = emptyList(); daten = null; nr++
        Thread({ try { ergebnis = tun({ s, a -> text = s; anteil = a }, { halt }) } catch (e: InterruptedException) { ergebnis = "Abgebrochen" } catch (e: Grund) { fehler = e.message ?: "" } catch (e: Throwable) { protokoll(t, e); fehler = "Das hat nicht geklappt. Einzelheiten stehen im Protokoll." } finally { laeuft = false } }, "arbeit").start(); return true }
    fun stand() = mapOf("titel" to titel, "text" to text, "anteil" to anteil, "laeuft" to laeuft, "ergebnis" to ergebnis, "fehler" to fehler, "nr" to nr, "neu" to neu, "daten" to if (laeuft) null else daten)
}
