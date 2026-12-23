package de.gansklebrig.piks

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.os.Process
import android.os.SystemClock
import android.util.LruCache
import android.util.Size
import java.io.File

/** Kleine Vorschaubilder: sofort aus dem Speicher, sonst im Hintergrund – das zuletzt Gewünschte zuerst. */
object Vorschau {
    class Eintrag(val bild: Bitmap, val geaendert: Long, val zeit: Long)
    private val cache = object : LruCache<Long, Eintrag>((Runtime.getRuntime().maxMemory() / 3).coerceIn(48L shl 20, 220L shl 20).toInt()) {
        override fun sizeOf(k: Long, v: Eintrag) = v.bild.allocationByteCount
    }
    private class Auftrag(val key: Long, val m: Medium, val px: Int) { val fertig = ArrayList<() -> Unit>() }
    private val stapel = ArrayDeque<Auftrag>()
    private val offen = HashMap<Long, Auftrag>()
    private val kaputt = HashSet<Long>()

    init {
        repeat(4) { Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE); arbeiten() }, "vorschau$it").apply { isDaemon = true; start() } }
    }
    private fun stufe(px: Int) = when { px <= 200 -> 0; px <= 400 -> 1; px <= 800 -> 2; else -> 3 }
    private val GROESSE = intArrayOf(200, 400, 800, 1280)

    /** Aus dem Speicher – notfalls eine andere Größe, bis die richtige da ist. */
    fun hole(m: Medium, px: Int): Eintrag? {
        val s = stufe(px)
        cache.get(m.id * 4 + s)?.let { if (it.geaendert == m.geaendert) return it }
        return null
    }
    fun irgendeine(m: Medium): Eintrag? { for (s in 3 downTo 0) cache.get(m.id * 4 + s)?.let { if (it.geaendert == m.geaendert) return it }; return null }
    fun defekt(m: Medium) = synchronized(stapel) { m.id in kaputt }

    fun bitte(m: Medium, px: Int, fertig: () -> Unit) {
        val s = stufe(px); val key = m.id * 4 + s
        synchronized(stapel) {
            if (m.id in kaputt) return
            val a = offen[key]
            if (a != null) { if (a.fertig.size < 4) a.fertig += fertig; if (stapel.remove(a)) stapel.addLast(a); return }
            val n = Auftrag(key, m, GROESSE[s]); n.fertig += fertig
            offen[key] = n; stapel.addLast(n)
            while (stapel.size > 160) offen.remove(stapel.removeFirst().key)
            (stapel as Object).notify()
        }
    }
    private fun arbeiten() {
        while (true) {
            val a = synchronized(stapel) { while (stapel.isEmpty()) (stapel as Object).wait(); stapel.removeLast() }
            val b = runCatching { lesen(a.m, a.px) }.getOrNull()
            if (b != null) cache.put(a.key, Eintrag(b, a.m.geaendert, SystemClock.uptimeMillis()))
            val f = synchronized(stapel) { offen.remove(a.key); if (b == null) kaputt += a.m.id; ArrayList(a.fertig) }
            haupt.post { f.forEach { it() } }
        }
    }
    /** Hintergrund-Thread */
    fun lesen(m: Medium, px: Int): Bitmap? {
        if (m.datei == null) return Lager.ctx.contentResolver.loadThumbnail(m.uri, Size(px, px), null)
        return if (m.art == VIDEO) videoBild(m.datei, px) else ImageDecoder.decodeBitmap(ImageDecoder.createSource(m.datei)) { d, i, _ ->
            val f = px.toFloat() / maxOf(i.size.width, i.size.height); if (f < 1) d.setTargetSize(maxOf(1, (i.size.width * f).toInt()), maxOf(1, (i.size.height * f).toInt()))
        }
    }
    private fun videoBild(f: File, px: Int): Bitmap? {
        val r = MediaMetadataRetriever()
        return try { r.setDataSource(f.path); r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px) } finally { r.release() }
    }
    fun leeren() { cache.evictAll() }
}
