package de.gansklebrig.piks

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Dreht Fotos (JPEG) und Videos (MP4/MOV) ohne Neuberechnung: Geändert wird nur der Vermerk „so herum zeigen“ – die Bilddaten bleiben Byte für Byte gleich.
 * Reine Rechnung ohne Android-Klassen.
 */
object Drehung {
    /** Diese Bytes an dieser Stelle ersetzen (Datei bleibt gleich lang) – oder bei [einfuegen] davor einschieben. */
    class Flicken(val stelle: Long, val alt: ByteArray, val neu: ByteArray, val einfuegen: Boolean = false)
    private fun lies(c: FileChannel, p: Long, n: Int): ByteArray? { if (p < 0 || n < 0 || p + n > c.size()) return null; val b = ByteBuffer.allocate(n); var o = p; while (b.hasRemaining()) { val k = c.read(b, o); if (k <= 0) return null; o += k }; return b.array() }
    private fun u16(b: ByteArray, i: Int, le: Boolean = false) = if (le) (b[i].toInt() and 255) or (b[i + 1].toInt() and 255 shl 8) else (b[i].toInt() and 255 shl 8) or (b[i + 1].toInt() and 255)
    private fun u32(b: ByteArray, i: Int, le: Boolean = false): Long = if (le) u16(b, i, true).toLong() or (u16(b, i + 2, true).toLong() shl 16) else (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()

    // Reihenfolge beim Weiterdrehen um 90° im Uhrzeigersinn, einmal normal, einmal gespiegelt
    private val RUND = listOf(listOf(1, 6, 3, 8), listOf(2, 7, 4, 5))
    fun weiter(o: Int, grad: Int): Int { val k = Math.floorMod(grad / 90, 4); for (r in RUND) { val i = r.indexOf(o); if (i >= 0) return r[(i + k) % 4] }; return RUND[0][k] }

    /** null = dieses Foto lässt sich so nicht drehen */
    fun jpeg(c: FileChannel, grad: Int): Flicken? {
        val k = lies(c, 0, 4) ?: return null; if (u16(k, 0) != 0xFFD8) return null; var p = 2L; var nachApp0 = 2L
        while (true) { val m = lies(c, p, 4) ?: return null; if (m[0].toInt() and 255 != 0xFF) return null; val art = m[1].toInt() and 255; if (art == 0xFF) { p++; continue }; if (art == 0xDA || art == 0xD9) break; val n = u16(m, 2); if (n < 2) return null
            if (art == 0xE0) nachApp0 = p + 2 + n
            if (art == 0xE1) { val d = lies(c, p + 4, n - 2) ?: return null
                if (d.size > 14 && String(d, 0, 4, Charsets.ISO_8859_1) == "Exif") { val t = 6; val le = when (String(d, t, 2, Charsets.ISO_8859_1)) { "II" -> true; "MM" -> false; else -> return null }; val ifd = u32(d, t + 4, le); if (ifd > d.size) return null; val i0 = t + ifd.toInt(); if (i0 + 2 > d.size) return null; val z = u16(d, i0, le)
                    for (i in 0 until z) { val e = i0 + 2 + i * 12; if (e + 12 > d.size) return null; if (u16(d, e, le) == 0x0112) { if (u16(d, e + 2, le) != 3) return null; val o = u16(d, e + 8, le); val neu = weiter(if (o in 1..8) o else 1, grad); return Flicken(p + 4 + e + 8, byteArrayOf(d[e + 8], d[e + 9]), if (le) byteArrayOf(neu.toByte(), 0) else byteArrayOf(0, neu.toByte())) } }
                    return null } }   // EXIF ohne Drehvermerk: selten, lieber nicht umbauen
            p += 2 + n }
        val neu = weiter(1, grad)
        val exif = byteArrayOf(-1, 0xE1.toByte(), 0, 34) + "Exif".toByteArray() + byteArrayOf(0, 0) + "MM".toByteArray() + byteArrayOf(0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, neu.toByte(), 0, 0, 0, 0, 0, 0)
        return Flicken(nachApp0, ByteArray(0), exif, true)
    }

    fun mp4(c: FileChannel, grad: Int): Flicken? {
        class Kiste(val art: String, val von: Long, val bis: Long)
        fun kisten(von: Long, bis: Long): List<Kiste> { val o = ArrayList<Kiste>(); var p = von; while (p + 8 <= bis) { val k = lies(c, p, 8) ?: break; var n = u32(k, 0); var kopf = 8; if (n == 1L) { val g = lies(c, p + 8, 8) ?: break; n = (u32(g, 0) shl 32) or u32(g, 4); kopf = 16 } else if (n == 0L) n = bis - p; if (n < kopf || p + n > bis) break; o += Kiste(String(k, 4, 4, Charsets.ISO_8859_1), p + kopf, p + n); p += n; if (o.size > 5000) break }; return o }
        val moov = kisten(0, c.size()).firstOrNull { it.art == "moov" } ?: return null
        for (t in kisten(moov.von, moov.bis)) { if (t.art != "trak") continue; val i = kisten(t.von, t.bis); val mdia = i.firstOrNull { it.art == "mdia" } ?: continue; val hdlr = kisten(mdia.von, mdia.bis).firstOrNull { it.art == "hdlr" } ?: continue; val h = lies(c, hdlr.von, 12) ?: continue; if (String(h, 8, 4, Charsets.ISO_8859_1) != "vide") continue
            val tk = i.firstOrNull { it.art == "tkhd" } ?: return null; val v = lies(c, tk.von, 1) ?: return null; val at = tk.von + if (v[0].toInt() == 1) 52 else 40; val alt = lies(c, at, 36) ?: return null; val ma = lies(c, at + 36, 8) ?: return null; val w = u32(ma, 0); val ho = u32(ma, 4)
            val a = u32(alt, 0).toInt(); val b = u32(alt, 4).toInt(); val cc = u32(alt, 12).toInt(); val d = u32(alt, 16).toInt(); val e = 0x10000
            val jetzt = when { a == e && b == 0 && cc == 0 && d == e -> 0; a == 0 && b == e && cc == -e && d == 0 -> 90; a == -e && b == 0 && cc == 0 && d == -e -> 180; a == 0 && b == -e && cc == e && d == 0 -> 270; else -> return null }
            val n = Math.floorMod(jetzt + grad, 360); val bb = ByteBuffer.allocate(36); val z = { q: LongArray -> q.forEach { bb.putInt(it.toInt()) } }; val E = e.toLong()
            when (n) { 0 -> z(longArrayOf(E, 0, 0, 0, E, 0, 0, 0)); 90 -> z(longArrayOf(0, E, 0, -E, 0, 0, ho, 0)); 180 -> z(longArrayOf(-E, 0, 0, 0, -E, 0, w, ho)); else -> z(longArrayOf(0, -E, 0, E, 0, 0, 0, w)) }; bb.putInt(0x40000000); return Flicken(at, alt, bb.array()) }
        return null
    }
}
