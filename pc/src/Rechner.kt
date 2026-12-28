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
        Art("Intel", "-c:v h264_qsv -preset slower -global_quality 19 -profile:v high".split(' '), "-c:v hevc_qsv -preset slower -global_quality 24 -tag:v hvc1".split(' ')))
    private class Fund(val art: Art?, val grund: String); private val funde = ConcurrentHashMap<String, Fund>()
    /** mehr gleichzeitige Filme erlauben ältere Treiber nicht */ const val ZUGLEICH = 3
    val an: Boolean get() = Merk.hole<Map<String, Any?>>("einst", emptyMap())["karte"] != false
    fun fuer(w: Int, h: Int, klein: Boolean): List<String>? = if (!an) null else finde(w, h, klein).art?.let { if (klein) it.h265 else it.h264 }
    @Synchronized private fun finde(w: Int, h: Int, klein: Boolean): Fund = funde.getOrPut("$w/$h/$klein") { var grund = ""
        for (a in ARTEN) { val f = File.createTempFile("probe", ".mp4", Orte.temp); val log = File.createTempFile("probe", ".txt", Orte.temp)
            try { val p = Ff.start("-y", "-f", "lavfi", "-i", "testsrc2=s=${w}x$h:r=30", "-frames:v", "12", "-vf", "format=bgra,$FARBEN", *(if (klein) a.h265 else a.h264).toTypedArray(), "-pix_fmt", "nv12", f.path, fehlerNach = log); p.outputStream.close()
                if (!p.waitFor(25, TimeUnit.SECONDS)) { p.destroyForcibly(); continue }; if (p.exitValue() == 0 && Ff.bilder(f) == 12L) { protokoll("Grafikkarte ${a.name} rechnet ${w}x$h${if (klein) " H.265" else ""}"); return@getOrPut Fund(a, "") }
                val t = log.readText(); protokoll("Grafikkarte ${a.name} geht nicht: ${t.lines().take(3).joinToString(" ").take(300)}"); if (t.contains("nvenc API version", true) || t.contains("minimum required Nvidia driver", true)) grund = "Der Treiber deiner NVIDIA-Karte ist zu alt. Nach einem Treiber-Update nutzt Piks sie von selbst."
            } catch (e: java.io.IOException) { protokoll("Grafikkarte", e) } finally { f.delete(); log.delete() } }
        Fund(null, grund.ifEmpty { "Keine passende Grafikkarte gefunden. Der Prozessor rechnet." }) }
    /** Mitten im Film ausgefallen: in dieser Größe bis zum Neustart nicht mehr */
    fun weg(w: Int, h: Int, klein: Boolean) { funde["$w/$h/$klein"] = Fund(null, "Die Grafikkarte ist beim Rechnen ausgestiegen. Bis zum Neustart rechnet der Prozessor.") }
    fun stand(): Map<String, Any?> = if (!an) mapOf("name" to "", "grund" to "") else finde(1920, 1080, false).let { mapOf("name" to (it.art?.name ?: ""), "grund" to it.grund) }
    const val FARBEN = "scale=out_color_matrix=bt709:out_range=tv,setparams=color_primaries=bt709:color_trc=bt709:colorspace=bt709"
}

/** Wie viele Abschnitte eines Films zugleich gerechnet werden: so viele, wie Kerne und freier Speicher hergeben */
object Zugleich {
    val kerne = Runtime.getRuntime().availableProcessors()
    fun zahl(w: Int, h: Int, quelle: Long, karte: Boolean): Int { System.getProperty("piks.zugleich")?.toIntOrNull()?.let { return it }
        val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean; val ganz = os?.totalMemorySize ?: (8L shl 30); val frei = os?.freeMemorySize ?: (2L shl 30)
        val eigen = w.toLong() * h * 4 * 22; val je = eigen + quelle * 3 / 2 * 3 * (faeden(1) + 6) + (if (karte) 300L shl 20 else (300L shl 20) + w.toLong() * h * 3 / 2 * 60)
        return minOf(kerne / 4L, minOf(ganz * 2 / 5, frei * 3 / 5) / je, Runtime.getRuntime().maxMemory() * 3 / 5 / eigen, if (karte) Karte.ZUGLEICH.toLong() else 6L).toInt().coerceAtLeast(1) }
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
