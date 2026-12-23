package de.gansklebrig.piks

import java.io.File
import java.util.Base64

/**
 * QuickXorHash – die Prüfsumme, die OneDrive für jede Datei speichert (Microsoft-Verfahren,
 * Umsetzung wie in rclone). Ohne Android-Klassen, damit sie sich am PC gegen bekannte Werte prüfen lässt.
 */
class QuickXor {
    private val data = ByteArray(DATA)
    private var size = 0L

    fun update(p: ByteArray, off: Int = 0, len: Int = p.size) {
        var pos = (size % DATA).toInt()
        var i = off
        val end = off + len
        while (i < end) {
            data[pos] = (data[pos].toInt() xor p[i].toInt()).toByte()
            i++; pos++
            if (pos == DATA) pos = 0
        }
        size += len
    }

    fun digest(): ByteArray {
        val h = ByteArray(SIZE + 1)
        for (i in 0 until DATA) {
            val shift = (i * 11) % 160
            val sb = shift / 8
            val bits = shift % 8
            val shifted = (data[i].toInt() and 0xFF) shl bits
            h[sb] = (h[sb].toInt() xor (shifted and 0xFF)).toByte()
            h[sb + 1] = (h[sb + 1].toInt() xor ((shifted ushr 8) and 0xFF)).toByte()
        }
        h[0] = (h[0].toInt() xor h[20].toInt()).toByte()
        for (k in 0 until 8) {
            val idx = SIZE - 8 + k
            h[idx] = (h[idx].toInt() xor ((size ushr (8 * k)) and 0xFF).toInt()).toByte()
        }
        return h.copyOf(SIZE)
    }

    fun base64(): String = Base64.getEncoder().encodeToString(digest())

    companion object {
        const val SIZE = 20
        const val DATA = 11 * 8 * SIZE   // 1760

        fun of(bytes: ByteArray): String = QuickXor().apply { update(bytes) }.base64()

        /** Prüfsumme einer Datei. abbruch() wird zwischendurch gefragt. */
        fun ofFile(f: File, abbruch: () -> Boolean = { false }): String? {
            val q = QuickXor()
            val buf = ByteArray(1 shl 20)
            f.inputStream().use { inp ->
                while (true) {
                    if (abbruch()) return null
                    val n = inp.read(buf)
                    if (n < 0) break
                    q.update(buf, 0, n)
                }
            }
            return q.base64()
        }
    }
}
