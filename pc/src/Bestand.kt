package de.gansklebrig.piks.pc

import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

const val BILD = 0; const val VIDEO = 1; const val AUDIO = 2

/** [fern] = liegt nur in OneDrive und wird erst beim Öffnen geladen */
class Ding(val id: String, val art: Int, val datei: File, val groesse: Long, val geaendert: Long, val datum: Long, val breite: Int, val hoehe: Int, val dauer: Long, val fern: Boolean, private val titel: String? = null) {
    val name: String get() = titel ?: datei.name; /** aus dem Tresor, siehe [Kammer] */ val geheim get() = Kammer.ist(Umkehr.herkunft(id)); /** woraus ffmpeg liest */ val ein: String get() = if (Kammer.ist(id)) Kammer.adresse(id) else if (geheim) Kammer.umgekehrt(id).lesen else datei.path; val ordner: String get() = if (geheim) "Tresor" else datei.parent ?: ""
    fun kurz() = mapOf("id" to id, "a" to art, "n" to name, "o" to ordner, "d" to datum, "b" to breite, "h" to hoehe, "l" to dauer, "g" to groesse, "f" to fern, "z" to geaendert)
}

/** Alle Bilder, Videos und Lieder aus den gewählten Ordnern. Gemerkt wird in `bestand.tsv`; neu gelesen wird nur, was sich geändert hat. */
object Bestand {
    private val BILDER = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif", "avif", "tif", "tiff"); private val VIDEOS = setOf("mp4", "mov", "m4v", "mkv", "webm", "avi", "3gp", "mts", "m2ts", "wmv"); private val TOENE = setOf("mp3", "m4a", "flac", "wav", "ogg", "opus", "aac", "wma", "aif", "aiff")
    private val ablage = File(Orte.daten, "bestand.tsv")
    @Volatile var nach: Map<String, Ding> = emptyMap(); private set
    @Volatile var stand = ""; @Volatile var laeuft = false; private set
    @Volatile var fassung = 0; private set
    /** Titelkarte: ein schwarzes Bild, auf dem nur Text steht */
    const val KARTE = "karte"; private val karte = Ding(KARTE, BILD, File("Titelkarte"), 0, 0, 0, 0, 0, 0, false)
    fun ding(id: String): Ding? = nach[id] ?: if (Kammer.ist(id)) Kammer.ding(id) else if (id == KARTE) karte else if (id.startsWith("u:")) runCatching { Umkehr.ding(id) }.getOrNull() else null
    fun alle() = nach.values.filter { it.art != AUDIO }.sortedByDescending { it.datum }
    /** Bleibt eine Aufnahme für sich (Einstellung `ohne`, siehe `galerie.js`)? Dann darf sie in keiner Übersicht auftauchen, auch nicht als Porträt */
    fun fuerSich(): (Ding) -> Boolean {
        val o = (Merk.hole<Map<String, Any?>>("einst", emptyMap())["ohne"] as? List<*>)?.filterIsInstance<String>() ?: emptyList(); if (o.isEmpty()) return { false }
        val ordner = o.filter { it.startsWith("o:") }.map { it.substring(2) }; val a = Merk.alben(); val ids = o.filter { it.startsWith("a:") }.flatMapTo(HashSet()) { a[it.substring(2)] ?: emptyList() }
        return { d -> d.id in ids || ordner.any { d.ordner == it || d.ordner.startsWith(it) && d.ordner[it.length] in "/\\" } }
    }
    fun lieder() = nach.values.filter { it.art == AUDIO }.sortedBy { it.name.lowercase() }
    fun kennung(f: File) = java.security.MessageDigest.getInstance("SHA-1").digest(f.path.toByteArray()).take(9).joinToString("") { "%02x".format(it) }
    fun art(f: File): Int = when (f.extension.lowercase()) { in BILDER -> BILD; in VIDEOS -> VIDEO; in TOENE -> AUDIO; else -> -1 }
    /** Dateien, die OneDrive nur als Platzhalter zeigt: Lesen würde sie herunterladen */
    fun fern(f: File): Boolean = windows && runCatching { ((Files.getAttribute(f.toPath(), "dos:attributes") as Int) and (0x400000 or 0x40000 or 0x1000)) != 0 }.getOrDefault(f.path.contains("OneDrive", true))
    fun laden() { val m = LinkedHashMap<String, Ding>(); runCatching { if (ablage.exists()) ablage.forEachLine { z -> val s = z.split('\t'); if (s.size == 10) { val f = File(s[1]); m[s[0]] = Ding(s[0], s[2].toInt(), f, s[3].toLong(), s[4].toLong(), s[5].toLong(), s[6].toInt(), s[7].toInt(), s[8].toLong(), s[9] == "1") } } }.onFailure { protokoll("Bestand", it) }; nach = m; fassung++ }
    @Synchronized private fun sichern() = ablage.sicherSchreiben(nach.values.joinToString("") { d -> listOf(d.id, d.datei.path, d.art, d.groesse, d.geaendert, d.datum, d.breite, d.hoehe, d.dauer, if (d.fern) 1 else 0).joinToString("\t", postfix = "\n") })
    private var noch: Pair<List<File>, () -> Unit>? = null
    fun lesen(ordner: List<File>, fertig: () -> Unit = {}) { synchronized(this) { if (laeuft) { noch = ordner to fertig; return }; laeuft = true }; val nurTon = Merk.nurMusik()
        Thread({ try { stand = "Ordner werden gelesen"; val funde = LinkedHashMap<String, File>()
            for (o in ordner) if (o.isDirectory) runCatching { o.walkTopDown().onEnter { !it.name.startsWith(".") && it.name != "\$RECYCLE.BIN" && !it.name.equals("Tresor", true) }.onFail { _, _ -> }.forEach { f -> if (f.isFile && !f.name.startsWith(".") && art(f).let { it == AUDIO || it >= 0 && !nurTon(f.path) }) funde.putIfAbsent(kennung(f), f) } }
            // Ist ein Ordner gerade nicht da (USB-Platte), bleiben seine Einträge gemerkt, aber unsichtbar
            val alt = nach; val neu = ConcurrentHashMap<String, Ding>(); val n = AtomicInteger(); val pool = Executors.newFixedThreadPool(maxOf(2, Runtime.getRuntime().availableProcessors() - 1))
            for ((id, f) in funde) pool.execute { runCatching { val g = f.length(); val z = f.lastModified(); val w = fern(f); val a = alt[id]; neu[id] = if (a != null && a.groesse == g && a.geaendert == z && a.fern == w) a else eins(id, f, g, z, w) }.onFailure { protokoll("Lesen ${f.path}", it) }; val k = n.incrementAndGet(); if (k % 25 == 0) stand = "$k von ${funde.size} Dateien"; if (k % 1500 == 0) { nach = LinkedHashMap(alt.filterKeys { it in funde } + neu); fassung++ } }
            pool.shutdown(); pool.awaitTermination(12, java.util.concurrent.TimeUnit.HOURS); nach = LinkedHashMap(neu); fassung++; sichern(); stand = ""
        } catch (e: Throwable) { protokoll("Bestand lesen", e); stand = "Die Ordner ließen sich nicht ganz lesen." } finally { val w = synchronized(this) { laeuft = false; noch.also { noch = null } }; fertig(); w?.let { lesen(it.first, it.second) } } }, "bestand").start() }
    fun dazu(f: File): Ding { val id = kennung(f); val d = eins(id, f, f.length(), f.lastModified(), false); synchronized(this) { nach = LinkedHashMap(nach).also { it[id] = d }; fassung++ }; sichern(); return d }
    fun weg(l: List<String>) { synchronized(this) { nach = LinkedHashMap(nach).also { m -> l.forEach { m.remove(it) } }; fassung++ }; sichern() }

    /** Vorschaubilder und Zwischenfilme einer Datei löschen, die in den Tresor oder in den Papierkorb gegangen ist */
    fun spurenWeg(id: String) { for (o in listOf(Orte.klein, Orte.bildchen)) o.listFiles { f -> f.name.startsWith(id) }?.forEach { it.delete() }; Leicht.weg(id); Umkehr.weg(id); Auge.weg(id); Erkennen.weg(id) }

    private val AUSNAME = Regex("(20[0-4]\\d|19[89]\\d)[-_.]?(0[1-9]|1[0-2])[-_.]?([0-2]\\d|3[01])(?:[-_ .T]*(?:at |um )?([01]\\d|2[0-3])[-_.]?([0-5]\\d)[-_.]?([0-5]\\d))?")
    private fun ausName(n: String): Long? = AUSNAME.find(n)?.let { m -> val g = m.groupValues; runCatching { LocalDateTime.of(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toIntOrNull() ?: 12, g[5].toIntOrNull() ?: 0, g[6].toIntOrNull() ?: 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull() }
    private fun eins(id: String, f: File, g: Long, z: Long, w: Boolean): Ding { val art = art(f); val ersatz = ausName(f.name) ?: z; if (w) return Ding(id, art, f, g, z, ersatz, 0, 0, 0, true)
        if (art == BILD) { val e = if (f.extension.lowercase() in setOf("jpg", "jpeg")) Exif.lesen(f) else null; if (e != null && e.breite > 0) { val quer = e.lage >= 5; return Ding(id, art, f, g, z, e.datum ?: ersatz, if (quer) e.hoehe else e.breite, if (quer) e.breite else e.hoehe, 0, false) }
            runCatching { ImageIO.createImageInputStream(f)?.use { s -> val r = ImageIO.getImageReaders(s); if (r.hasNext()) { val x = r.next(); try { x.input = s; return Ding(id, art, f, g, z, ersatz, x.getWidth(0), x.getHeight(0), 0, false) } finally { x.dispose() } } } } }
        val p = Ff.probe(f); val v = p.a("streams").map { J(it) }.firstOrNull { it.s("codec_type") == "video" && it.j("disposition").i("attached_pic") == 0 }; val fo = p.j("format"); val dauer = (fo.s("duration").toDoubleOrNull() ?: 0.0) * 1000
        val dreh = v?.a("side_data_list")?.map { J(it) }?.firstOrNull { it.hat("rotation") }?.i("rotation") ?: v?.j("tags")?.s("rotate")?.toIntOrNull() ?: 0; val quer = Math.floorMod(dreh, 180) == 90; val zeit = fo.j("tags").s("creation_time").let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }?.takeIf { it > 0 }
        val b = v?.i("width") ?: 0; val h = v?.i("height") ?: 0; return Ding(id, art, f, g, z, zeit ?: ersatz, if (quer) h else b, if (quer) b else h, if (art == BILD) 0 else dauer.toLong(), false) }
}

/** Das Nötigste aus JPEG-Dateien: Größe, Lage, Aufnahmezeit – und die Angaben unverändert in ein neues Bild übernehmen */
object Exif {
    class Angaben(val breite: Int, val hoehe: Int, val lage: Int, val datum: Long?, val block: ByteArray?, val profil: List<ByteArray>)
    fun lesen(f: File): Angaben? = runCatching { RandomAccessFile(f, "r").use { r -> if (r.readUnsignedShort() != 0xFFD8) return null; var b = 0; var h = 0; var lage = 1; var datum: Long? = null; var block: ByteArray? = null; val profil = ArrayList<ByteArray>()
        while (true) { var m = r.read(); if (m != 0xFF) break; while (m == 0xFF) m = r.read(); if (m < 0 || m == 0xD9 || m == 0xDA) break; if (m in 0xD0..0xD7 || m == 1) continue; val n = r.readUnsignedShort() - 2; val ab = r.filePointer
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) { r.read(); h = r.readUnsignedShort(); b = r.readUnsignedShort() }
            if (m == 0xE1 && n > 14 && block == null) { val d = ByteArray(n); r.readFully(d); if (String(d, 0, 4, Charsets.ISO_8859_1) == "Exif") { block = d; tiff(d) { l, t -> lage = l ?: lage; datum = t ?: datum } } }
            if (m == 0xE2 && n > 14) { val d = ByteArray(n); r.readFully(d); if (String(d, 0, 11, Charsets.ISO_8859_1) == "ICC_PROFILE") profil += d }
            r.seek(ab + n) }
        Angaben(b, h, if (lage in 1..8) lage else 1, datum, block, profil) } }.getOrNull()
    fun lage(d: ByteArray): Int { var p = 2; while (p + 4 < d.size && d[p].toInt() == -1) { val m = d[p + 1].toInt() and 255; val n = (d[p + 2].toInt() and 255 shl 8) or (d[p + 3].toInt() and 255); if (m == 0xDA) break; if (m == 0xE1 && n > 16 && p + 2 + n <= d.size && String(d, p + 4, 4, Charsets.ISO_8859_1) == "Exif") { var l = 1; tiff(d.copyOfRange(p + 4, p + 2 + n)) { a, _ -> if (a != null && a in 1..8) l = a }; return l }; p += 2 + n }; return 1 }
    private fun tiff(d: ByteArray, aus: (Int?, Long?) -> Unit) { val klein = d[6].toInt() == 'I'.code; fun u2(p: Int): Int { val a = d[p].toInt() and 255; val b = d[p + 1].toInt() and 255; return if (klein) b shl 8 or a else a shl 8 or b }; fun u4(p: Int) = if (klein) u2(p + 2) shl 16 or u2(p) else u2(p) shl 16 or u2(p + 2)
        runCatching { var lage: Int? = null; var zeit: Long? = null; fun text(e: Int): String { val n = u4(e + 4); val p = if (n > 4) 6 + u4(e + 8) else e + 8; return String(d, p, n, Charsets.ISO_8859_1).trimEnd('\u0000', ' ') }; fun datum(s: String) = runCatching { LocalDateTime.of(s.substring(0, 4).toInt(), s.substring(5, 7).toInt(), s.substring(8, 10).toInt(), s.substring(11, 13).toInt(), s.substring(14, 16).toInt(), s.substring(17, 19).toInt()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
            fun ifd(o: Int, tief: Int) { val p = 6 + o; val n = u2(p); for (i in 0 until n) { val e = p + 2 + i * 12; when (u2(e)) { 0x112 -> lage = u2(e + 8); 0x132 -> if (zeit == null) zeit = datum(text(e)); 0x9003 -> datum(text(e))?.let { zeit = it }; 0x8769 -> if (tief == 0) ifd(u4(e + 8), 1) } } }
            ifd(u4(10), 0); aus(lage, zeit) } }
    /** Aufnahmeangaben für die bearbeitete Fassung: Lage auf „gerade“, sonst unverändert */
    fun gerade(b: ByteArray): ByteArray { val d = b.copyOf(); val klein = d[6].toInt() == 'I'.code; fun u2(p: Int): Int { val x = d[p].toInt() and 255; val y = d[p + 1].toInt() and 255; return if (klein) y shl 8 or x else x shl 8 or y }; fun u4(p: Int) = if (klein) u2(p + 2) shl 16 or u2(p) else u2(p) shl 16 or u2(p + 2)
        runCatching { val p = 6 + u4(10); for (i in 0 until u2(p)) { val e = p + 2 + i * 12; if (u2(e) == 0x112) { d[e + 8] = if (klein) 1 else 0; d[e + 9] = if (klein) 0 else 1 } } }; return d }
}

object Bilder {
    fun drehen(b: BufferedImage, lage: Int): BufferedImage { if (lage == 1) return b; val w = b.width.toDouble(); val h = b.height.toDouble(); val quer = lage >= 5; val z = BufferedImage(if (quer) b.height else b.width, if (quer) b.width else b.height, BufferedImage.TYPE_INT_RGB)
        val t = when (lage) { 2 -> AffineTransform(-1.0, 0.0, 0.0, 1.0, w, 0.0); 3 -> AffineTransform(-1.0, 0.0, 0.0, -1.0, w, h); 4 -> AffineTransform(1.0, 0.0, 0.0, -1.0, 0.0, h); 5 -> AffineTransform(0.0, 1.0, 1.0, 0.0, 0.0, 0.0); 6 -> AffineTransform(0.0, 1.0, -1.0, 0.0, h, 0.0); 7 -> AffineTransform(0.0, -1.0, -1.0, 0.0, h, w); else -> AffineTransform(0.0, -1.0, 1.0, 0.0, 0.0, w) }
        val g = z.createGraphics(); g.drawImage(b, t, null); g.dispose(); return z }
    fun rgb(b: BufferedImage): BufferedImage { if (b.type == BufferedImage.TYPE_INT_RGB) return b; val z = BufferedImage(b.width, b.height, BufferedImage.TYPE_INT_RGB); val g = z.createGraphics(); g.color = java.awt.Color.BLACK; g.fillRect(0, 0, z.width, z.height); g.drawImage(b, 0, 0, null); g.dispose(); return z }
    fun masse(b: BufferedImage, w: Int, h: Int): BufferedImage { var q = b; while (q.width >= w * 2 && q.height >= h * 2) q = einmal(q, maxOf(w, q.width / 2), maxOf(h, q.height / 2)); return if (q.width == w && q.height == h) q else einmal(q, w, h) }
    private fun einmal(b: BufferedImage, w: Int, h: Int): BufferedImage { val z = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB); val g = z.createGraphics(); g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); g.drawImage(b, 0, 0, w, h, null); g.dispose(); return z }
    /** Liest ein Bild aufrecht, höchstens [kante] groß (0 = voll). Was Java nicht kennt (HEIC, WebP, AVIF), liest ffmpeg. */
    fun lesen(f: File, kante: Int): BufferedImage { if (f.path == "Titelkarte") return BufferedImage(64, 36, BufferedImage.TYPE_INT_RGB); val endung = f.extension.lowercase(); val e = if (endung in setOf("jpg", "jpeg")) Exif.lesen(f) else null; var b: BufferedImage? = null
        if (endung in setOf("jpg", "jpeg", "png", "gif", "bmp", "tif", "tiff")) runCatching { ImageIO.createImageInputStream(f).use { s -> val r = ImageIO.getImageReaders(s).next(); try { r.input = s; val p = r.defaultReadParam; if (kante > 0) { val k = maxOf(r.getWidth(0), r.getHeight(0)) / (kante * 2); if (k > 1) p.setSourceSubsampling(k, k, 0, 0) }; b = r.read(0, p) } finally { r.dispose() } } }
        val x = b?.let { drehen(rgb(it), e?.lage ?: 1) } ?: ausFf(f, 0, kante); if (kante <= 0) return x; val s = kante.toDouble() / maxOf(x.width, x.height); return if (s >= 1) x else masse(x, maxOf(1, Math.round(x.width * s).toInt()), maxOf(1, Math.round(x.height * s).toInt())) }
    fun ausFf(d: Ding, ms: Long, kante: Int) = ausQuelle(d.ein, ms, kante)
    fun lesen(d: Ding, kante: Int): BufferedImage = if (d.geheim) Kammer.lesen(d, kante) else lesen(d.datei, kante)
    fun ausFf(f: File, ms: Long, kante: Int) = ausQuelle(f.path, ms, kante)
    /** Bilder aus dem Speicher, für den Tresor; null = das kann nur ffmpeg */
    fun ausSpeicher(d: ByteArray, name: String, kante: Int): BufferedImage? { if (name.substringAfterLast('.').lowercase() !in setOf("jpg", "jpeg", "png", "gif", "bmp")) return null; val b = runCatching { ImageIO.createImageInputStream(d.inputStream()).use { s -> val r = ImageIO.getImageReaders(s).next(); try { r.input = s; val p = r.defaultReadParam; val k = maxOf(r.getWidth(0), r.getHeight(0)) / (kante * 2); if (k > 1) p.setSourceSubsampling(k, k, 0, 0); r.read(0, p) } finally { r.dispose() } } }.getOrNull() ?: return null
        val x = drehen(rgb(b), Exif.lage(d)); val s = kante.toDouble() / maxOf(x.width, x.height); return if (s >= 1) x else masse(x, maxOf(1, Math.round(x.width * s).toInt()), maxOf(1, Math.round(x.height * s).toInt())) }
    fun ausQuelle(f: String, ms: Long, kante: Int): BufferedImage { val a = ArrayList<String>(); if (ms > 0) a += listOf("-ss", "%.3f".format(java.util.Locale.US, ms / 1000.0)); a += listOf("-i", f, "-frames:v", "1"); if (kante > 0) a += listOf("-vf", "scale='min($kante,iw)':'min($kante,ih)':force_original_aspect_ratio=decrease"); a += listOf("-c:v", "bmp", "-f", "image2pipe", "-")
        val p = Ff.start(*a.toTypedArray()); p.outputStream.close(); val d = p.inputStream.use { it.readBytes() }; p.waitFor(); if (d.isEmpty()) throw Grund("Diese Datei lässt sich nicht lesen."); return rgb(ImageIO.read(d.inputStream())) }
    fun jpeg(b: BufferedImage, guete: Float, aus: java.io.OutputStream, angaben: Exif.Angaben? = null) { val roh = java.io.ByteArrayOutputStream(); val w = ImageIO.getImageWritersByFormatName("jpeg").next(); try { val p = w.defaultWriteParam; p.compressionMode = ImageWriteParam.MODE_EXPLICIT; p.compressionQuality = guete; ImageIO.createImageOutputStream(roh).use { w.output = it; w.write(null, IIOImage(b, null, null), p) } } finally { w.dispose() }
        val d = roh.toByteArray(); if (angaben == null) { aus.write(d); return }; aus.write(d, 0, 2); fun block(m: Int, x: ByteArray) { aus.write(0xFF); aus.write(m); aus.write((x.size + 2) shr 8); aus.write((x.size + 2) and 255); aus.write(x) }; angaben.block?.let { block(0xE1, Exif.gerade(it)) }; aus.write(d, 2, d.size - 2) }

    // ---------- Vorschaubilder ----------
    private val sperren = ConcurrentHashMap<String, Any>()
    fun klein(d: Ding): File { val f = File(Orte.klein, "${d.id}_${(d.geaendert xor d.groesse).toString(36)}.jpg"); if (f.exists()) return f; if (d.fern) throw Grund("nur in OneDrive")
        synchronized(sperren.computeIfAbsent(d.id) { Any() }) { if (!f.exists()) { val b = if (d.art == VIDEO) ausFf(d.datei, minOf(1000L, d.dauer / 3), 420) else lesen(d.datei, 420); val t = File(Orte.klein, f.name + ".teil"); t.outputStream().use { jpeg(b, .84f, it) }; t.renameTo(f) } }; sperren.remove(d.id); return f }
}

/** Kleine Bilder aus Videos für Filmleiste und Kürzen */
object Bildchen { private val sperre = java.util.concurrent.Semaphore(maxOf(2, Runtime.getRuntime().availableProcessors() / 2))
    fun von(d: Ding, ms: Long): File { if (d.art != VIDEO) return Bilder.klein(d); val f = File(Orte.bildchen, "${d.id.replace(':', '_')}_${d.geaendert.toString(36)}_${ms / 100}.jpg"); if (f.exists()) return f; if (d.fern) throw Grund("nur in OneDrive"); sperre.acquire(); try { if (!f.exists()) { val q = Leicht.da(d) ?: d.datei; val b = Bilder.ausFf(q, minOf(ms, maxOf(0, d.dauer - 150)), 200); val t = File(Orte.bildchen, "${f.name}.${Thread.currentThread().threadId()}"); t.outputStream().use { Bilder.jpeg(b, .8f, it) }; if (!t.renameTo(f)) t.delete() } } finally { sperre.release() }; return f }
    fun aufraeumen() { Orte.bildchen.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 30L * 86_400_000) it.delete() } } }

/** Favoriten, Alben, Ordner und Einstellungen */
object Merk {
    private val f = File(Orte.daten, "merk.json"); private var j: MutableMap<String, Any?> = LinkedHashMap()
    fun laden() { j = runCatching { @Suppress("UNCHECKED_CAST") (Js.lies(f.readText()) as Map<String, Any?>).toMutableMap() }.getOrElse { if (f.exists()) { protokoll("merk.json", it); runCatching { f.copyTo(File(Orte.daten, "merk-kaputt.json"), true) } }; LinkedHashMap() } }
    @Synchronized fun setze(k: String, v: Any?) { j[k] = v; f.sicherSchreiben(Js.text(j)) }
    @Synchronized fun <T> hole(k: String, sonst: T): T { @Suppress("UNCHECKED_CAST") return (j[k] as? T) ?: sonst }
    fun ordner(): List<File> { val l = hole<List<String>?>("ordner", null); if (l != null) return (l.map { File(it) } + filme()).filter { it.isDirectory }.distinctBy { it.canonicalPath }; val h = System.getProperty("user.home"); val o = System.getenv("OneDrive")
        return listOfNotNull(File(h, "Pictures"), File(h, "Bilder"), File(h, "Videos"), File(h, "Music"), o?.let { File(it, "Bilder") }, o?.let { File(it, "Pictures") }, filme().takeIf { it.isDirectory }).filter { it.isDirectory }.distinctBy { it.canonicalPath } }
    /** Reine Musikquellen: Aus ihnen und allem darunter kommen nur Lieder, nie Bilder oder Videos (Plattenhüllen!) */
    fun musik(): List<String> = hole("musikOrdner", emptyList())
    fun nurMusik(): (String) -> Boolean { val l = musik().map { it.trimEnd('/', '\\') }; return if (l.isEmpty()) { _ -> false } else { p -> l.any { p.startsWith(it, windows) && p.length > it.length && p[it.length] in "/\\" } } }
    /** Alles, was Piks einliest */
    fun quellen(): List<File> = ordner() + musik().map { File(it) }.filter { it.isDirectory } + listOf(Orte.lieder, Bandcamp.ordner).filter { it.isDirectory }
    /** Hier landen fertige Filme */
    fun filme(): File = hole<String?>("filmOrdner", null)?.let { File(it) } ?: File(File(System.getProperty("user.home"), "Videos"), "Piks")
    @Synchronized fun favorit(ids: List<String>, an: Boolean) { val s = LinkedHashSet(hole("fav", emptyList<String>())); if (an) s += ids else s -= ids.toSet(); setze("fav", s.toList()) }
    fun alben(): Map<String, List<String>> = hole("alben", emptyMap())
    @Synchronized fun album(n: String, ids: List<String>?) { val m = LinkedHashMap(alben()); if (ids == null) m.remove(n) else m[n] = ids; setze("alben", m) }
}

/** Einstellungsprofile für Filme. Jedes trägt den Zeitpunkt seiner letzten Änderung; beim Abgleich mit dem Handy gewinnt das jüngere. Gelöschte bleiben als Vermerk, sonst kämen sie vom Handy zurück. */
object Profile {
    const val HOECHSTENS = 200
    fun alle(): List<Map<String, Any?>> = Merk.hole<List<Any?>>("profile", emptyList()).filterIsInstance<Map<String, Any?>>()
    /** Nur was in [j] steht, ändert sich; Angaben, die nur das Handy kennt, bleiben erhalten */
    @Synchronized fun setze(j: J): String { val l = alle(); val id = j.s("id").take(40).ifEmpty { de.gansklebrig.piks.Draht.zufall(8) }; val alt = l.firstOrNull { it["id"] == id }; val neu = LinkedHashMap(alt ?: emptyMap()); neu["id"] = id; if (j.b("weg")) { neu.clear(); neu["id"] = id; neu["weg"] = true } else { if (j.hat("name")) neu["name"] = j.s("name").trim().take(60).ifEmpty { "Profil" }; for (t in listOf("film", "auto", "sichern")) (j.m[t] as? Map<*, *>)?.let { n -> neu[t] = LinkedHashMap((neu[t] as? Map<*, *>) ?: emptyMap<Any, Any>()).also { it.putAll(n) } } }
        neu["zeit"] = maxOf(System.currentTimeMillis(), ((alt?.get("zeit") as? Number)?.toLong() ?: 0) + 1); if (alt == null && l.count { it["weg"] != true } >= HOECHSTENS) throw Grund("Mehr als $HOECHSTENS Profile gehen nicht."); Merk.setze("profile", l.filter { it["id"] != id } + neu); return id }
    fun zeiten() = alle().associate { it["id"].toString() to ((it["zeit"] as? Number)?.toLong() ?: 0L) }
    /** Vom Handy: nur die Einträge, die dort jünger sind */
    @Synchronized fun nimm(l: List<Map<String, Any?>>) { val z = l.associateBy { it["id"].toString() }; Merk.setze("profile", alle().filter { it["id"].toString() !in z } + z.values) }
}
