package de.gansklebrig.piks.pc

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Kodieren auf der Grafikkarte. Benutzt wird sie nur, wenn ein kurzer Probefilm in genau dieser Größe gelingt; sonst rechnet der Prozessor wie bisher. */
object Karte {
    /** [art] = was in den Einstellungen steht, [h264]/[h265] = Angaben für ffmpeg */
    class Art(val name: String, val h264: List<String>, val h265: List<String>)
    private val ARTEN: List<Art> get() = System.getProperty("piks.karte")?.let { x -> listOf(Art("Probe", x.split(' '), x.split(' '))) } ?: listOf(
        Art("NVIDIA", "-c:v h264_nvenc -preset p6 -tune hq -rc vbr -cq 19 -b:v 0 -spatial-aq 1 -bf 3 -profile:v high".split(' '), "-c:v hevc_nvenc -preset p6 -tune hq -rc vbr -cq 24 -b:v 0 -spatial-aq 1 -profile:v main -tag:v hvc1".split(' ')),
        Art("AMD", "-c:v h264_amf -usage transcoding -quality quality -rc cqp -qp_i 18 -qp_p 20 -profile:v high".split(' '), "-c:v hevc_amf -usage transcoding -quality quality -rc cqp -qp_i 22 -qp_p 24 -tag:v hvc1".split(' ')),
        Art("Intel", "-c:v h264_qsv -preset slower -global_quality 19 -profile:v high".split(' '), "-c:v hevc_qsv -preset slower -global_quality 24 -tag:v hvc1".split(' ')),
        // Über Windows selbst: geht auch mit Treibern, die für die Wege oben zu alt sind. RATE = Bit je Sekunde nach Bildgröße
        Art("über Windows", "-c:v h264_mf -hw_encoding 1 -rate_control u_vbr -b:v RATE -profile:v high".split(' '), "-c:v hevc_mf -hw_encoding 1 -rate_control u_vbr -b:v RATE -tag:v hvc1".split(' ')))
    /** Zweiter Versuch ohne Wünsche ans Profil steckt im Rückfall auf den Prozessor; hier wird nur die Datenrate eingesetzt */
    private fun mass(l: List<String>, w: Int, h: Int, klein: Boolean) = l.map { if (it == "RATE") "${w.toLong() * h * (if (klein) 4 else 7)}" else it }
    private class Fund(val art: Art?, val grund: String); private val funde = ConcurrentHashMap<String, Fund>()
    /** so viele Filme nimmt eine heutige Karte zugleich an; ältere Treiber nur [SICHER], dann geht es damit weiter */ const val ZUGLEICH = 6; const val SICHER = 3
    val an: Boolean get() = Merk.hole<Map<String, Any?>>("einst", emptyMap())["karte"] != false
    fun fuer(w: Int, h: Int, klein: Boolean): List<String>? = if (!an) null else finde(w, h, klein).art?.let { mass(if (klein) it.h265 else it.h264, w, h, klein) }
    @Synchronized private fun finde(w: Int, h: Int, klein: Boolean): Fund = funde.getOrPut("$w/$h/$klein") { var alt = ""
        for (a in ARTEN) { val f = File.createTempFile("probe", ".mp4", Orte.temp); val log = File.createTempFile("probe", ".txt", Orte.temp)
            try { val p = Ff.start("-y", "-f", "lavfi", "-i", "testsrc2=s=${w}x$h:r=30", "-frames:v", "12", "-vf", "format=bgra,$FARBEN", *mass(if (klein) a.h265 else a.h264, w, h, klein).toTypedArray(), "-pix_fmt", "nv12", f.path, fehlerNach = log); p.outputStream.close()
                if (!p.waitFor(25, TimeUnit.SECONDS)) { p.destroyForcibly(); continue }; if (p.exitValue() == 0 && Ff.bilder(f) == 12L) { protokoll("Grafikkarte ${a.name} rechnet ${w}x$h${if (klein) " H.265" else ""}"); return@getOrPut Fund(a, alt) }
                val t = log.readText(); protokoll("Grafikkarte ${a.name} geht nicht: ${t.lines().take(3).joinToString(" ").take(300)}"); if (t.contains("nvenc API version", true) || t.contains("minimum required Nvidia driver", true)) alt = "Der Treiber deiner NVIDIA-Karte ist zu alt. Nach einem Treiber-Update rechnet Piks damit am schnellsten."
            } catch (e: java.io.IOException) { protokoll("Grafikkarte", e) } finally { f.delete(); log.delete() } }
        Fund(null, alt.ifEmpty { "Keine passende Grafikkarte gefunden. Der Prozessor rechnet." }) }
    /** Mitten im Film ausgefallen: in dieser Größe bis zum Neustart nicht mehr */
    fun weg(w: Int, h: Int, klein: Boolean) { funde["$w/$h/$klein"] = Fund(null, "Die Grafikkarte ist beim Rechnen ausgestiegen. Bis zum Neustart rechnet der Prozessor.") }
    fun stand(): Map<String, Any?> = if (!an) mapOf("name" to "", "grund" to "") else finde(1920, 1080, false).let { mapOf("name" to (it.art?.name ?: ""), "grund" to it.grund, "lesen" to Leser.stand(), "malen" to (if (Gl.bereit()) Gl.name.substringBefore('/') else ""), "letzter" to Merk.hole("rechnung", "")) }
    const val FARBEN = "scale=out_color_matrix=bt709:out_range=tv,setparams=color_primaries=bt709:color_trc=bt709:colorspace=bt709"
}

/**
 * Videos auf der Grafikkarte einlesen. Ob das auf diesem Rechner geht und ob es schneller ist, zeigt nur ein Versuch: Für jede Art von Aufnahme liest Piks einmal zwei Sekunden
 * auf jedem Weg und vergleicht die Bilder mit denen des Prozessors. Benutzt wird ein Weg nur, wenn er dieselben Bilder liefert und nicht langsamer ist.
 */
object Leser {
    /** [vor] kommt vor „-i“; [klein] = die Karte verkleinert gleich selbst, dann kommen nur noch kleine Bilder in den Arbeitsspeicher */
    class Weg(val name: String, val vor: List<String>, private val klein: Boolean = false) {
        /** Filter zwischen der Bildrate und [Spur.filter] */
        fun dazu(d: Ding, b: Int, h: Int, genau: Boolean = true) = if (!klein) "" else (if (b < d.breite && h < d.hoehe) "scale_cuda=w=$b:h=$h:interp_algo=${if (genau) "lanczos" else "bilinear"}," else "") + "hwdownload,format=pix_fmts=nv12|p010le," }
    private val WEGE: List<Weg> get() = System.getProperty("piks.lesen")?.let { x -> x.split('|').map { Weg("Probe", it.trim().split(' ')) } } ?: if (!windows) emptyList() else listOf(
        Weg("NVIDIA", "-hwaccel cuda -hwaccel_output_format cuda -extra_hw_frames 4".split(' '), true), Weg("Direct3D", "-hwaccel d3d11va".split(' ')))
    private class Fund(val weg: Weg?); private val funde = ConcurrentHashMap<String, Fund>(); private val sucht = ConcurrentHashMap.newKeySet<String>(); private val einer = Any()
    private fun art(d: Ding): String { val s = Spur.von(d); return "${s.codec}/${d.breite}/${d.hoehe}/${s.hdr}/${Math.round(s.fps / 10)}" }
    /** null = der Prozessor liest. [warten]: beim Speichern lohnt es sich, den Versuch abzuwarten; sonst läuft er nebenher und gilt ab dem nächsten Mal */
    fun fuer(d: Ding, warten: Boolean): Weg? { if (!Karte.an || d.art != VIDEO || d.fern || WEGE.isEmpty()) return null; val a = art(d); funde[a]?.let { return it.weg }
        if (warten) return suchen(d, a); if (sucht.add(a)) Thread({ try { suchen(d, a) } catch (e: Throwable) { protokoll("Leseprobe", e) } finally { sucht -= a } }, "leseprobe").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start(); return null }
    private fun suchen(d: Ding, a: String): Weg? = synchronized(einer) { funde.getOrPut(a) { val soll = lesen(d, null); if (soll == null) return@getOrPut Fund(null)
        var best: Weg? = null; var zeit = soll.second * 1.05; val wort = ArrayList<String>()
        for (w in WEGE) { val x = lesen(d, w); val gut = x != null && x.first.size == soll.first.size && unterschied(x.first, soll.first) < 4; wort += "${w.name} ${if (x == null) "geht nicht" else "${dez(x.second, 2)} s" + if (gut) "" else ", andere Bilder"}"; if (gut && x!!.second < zeit) { best = w; zeit = x.second } }
        protokoll("Lesen $a: Prozessor ${dez(soll.second, 2)} s, ${wort.joinToString()} → ${best?.name ?: "Prozessor"}"); Fund(best) }.weg }
    private fun unterschied(a: ByteArray, b: ByteArray): Double { var s = 0L; for (i in a.indices) s += Math.abs((a[i].toInt() and 255) - (b[i].toInt() and 255)); return s.toDouble() / maxOf(1, a.size) }
    /** Zwei Sekunden lesen, wie der Film es tut: erst auf Full HD, dann winzig zum Vergleichen */
    private fun lesen(d: Ding, w: Weg?): Pair<ByteArray, Double>? { val f = minOf(1.0, 1920.0 / maxOf(1, maxOf(d.breite, d.hoehe))); val b = maxOf(2, (d.breite * f / 2).toInt() * 2); val h = maxOf(2, (d.hoehe * f / 2).toInt() * 2); val t = System.nanoTime()
        val p = Ff.start(*((w?.vor ?: emptyList()) + listOf("-ss", dez(maxOf(0.0, d.dauer / 2000.0 - 1)), "-i", d.ein, "-an", "-sn", "-t", "2", "-vf", "fps=30," + (w?.dazu(d, b, h) ?: "") + Spur.von(d).filter(b, h) + ",scale=32:32:flags=area", "-f", "rawvideo", "-pix_fmt", "rgb24", "-")).toTypedArray()); p.outputStream.close()
        val wache = Thread { if (!p.waitFor(20, TimeUnit.SECONDS)) p.destroyForcibly() }.apply { isDaemon = true; start() }; val o = p.inputStream.use { it.readBytes() }; wache.join(); return if (p.exitValue() != 0 || o.size < 32 * 32 * 3) null else o to (System.nanoTime() - t) / 1e9 }
    /** Mitten im Lesen ausgefallen: diese Art liest bis zum Neustart der Prozessor */
    fun weg(d: Ding) { protokoll("Grafikkarte liest ${if (d.geheim) "eine Aufnahme aus dem Tresor" else d.name} nicht mehr"); funde[art(d)] = Fund(null) }
    internal fun setzen(d: Ding, w: Weg?) { funde[art(d)] = Fund(w) }
    internal fun leeren() = funde.clear()
    /** Welche Wege gerade benutzt werden, für die Einstellungen */
    fun stand(): String = funde.values.mapNotNull { it.weg?.name }.distinct().joinToString(" und ")
}

/** Wie viele Abschnitte eines Films zugleich gerechnet werden: so viele, wie Kerne und freier Speicher hergeben */
object Zugleich {
    val kerne = Runtime.getRuntime().availableProcessors()
    fun zahl(w: Int, h: Int, quelle: Long, karte: Boolean, /** die Karte liest auch: Dann liegen die großen Bilder dort und nicht im Arbeitsspeicher */ liest: Boolean = false): Int { System.getProperty("piks.zugleich")?.toIntOrNull()?.let { return it }
        val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean; val ganz = os?.totalMemorySize ?: (8L shl 30); val frei = os?.freeMemorySize ?: (2L shl 30)
        val eigen = w.toLong() * h * 4 * 22; val je = eigen + quelle * 3 / 2 * 3 * (if (liest) 3 else faeden(1) + 6) + (if (karte) 300L shl 20 else (300L shl 20) + w.toLong() * h * 3 / 2 * 60)
        return minOf(if (liest) kerne / 3L else kerne / 4L, minOf(ganz / 2, frei * 3 / 5, 22L shl 30) / je, Runtime.getRuntime().maxMemory() * 3 / 5 / eigen, if (karte) Karte.ZUGLEICH.toLong() else 6L).toInt().coerceAtLeast(1) }
    /** Fäden je lesendem ffmpeg: ohne Grenze nähme es so viele wie Kerne, und jeder hält eigene Bilder im Speicher */
    fun faeden(zugleich: Int) = (kerne / zugleich / 2).coerceIn(2, 6)
}

/** Große Bildspeicher wiederverwenden: Sonst sammeln sie sich zu vielen Gigabyte an, bevor Java aufräumt */
object Bildfelder {
    private val zahlen = HashMap<Int, ArrayDeque<IntArray>>(); private val roh = HashMap<Int, ArrayDeque<java.nio.ByteBuffer>>(); private var belegt = 0L; private var nutzer = 0
    private const val HOECHSTENS = 900L shl 20
    @Synchronized fun hole(n: Int): IntArray { zahlen[n]?.removeLastOrNull()?.let { belegt -= n * 4L; return it }; return IntArray(n) }
    @Synchronized fun gib(a: IntArray?) { if (a == null || a.isEmpty() || nutzer == 0 || belegt + a.size * 4L > HOECHSTENS) return; zahlen.getOrPut(a.size) { ArrayDeque() }.add(a); belegt += a.size * 4L }
    @Synchronized fun holeRoh(n: Int): java.nio.ByteBuffer { roh[n]?.removeLastOrNull()?.let { belegt -= n; it.clear(); return it }; return Rohr.bilder(n) }
    @Synchronized fun gibRoh(b: java.nio.ByteBuffer) { if (nutzer == 0 || belegt + b.capacity() > HOECHSTENS) return; roh.getOrPut(b.capacity()) { ArrayDeque() }.add(b); belegt += b.capacity() }
    /** Solange ein Film gerechnet wird, bleibt der Bildfelder stehen; danach geht der Speicher an Windows zurück */
    fun <T> waehrend(tun: () -> T): T { synchronized(this) { nutzer++ }; try { return tun() } finally { val leer = synchronized(this) { nutzer--; if (nutzer == 0) { zahlen.clear(); roh.clear(); belegt = 0 }; nutzer == 0 }; if (leer) System.gc() } }
}
