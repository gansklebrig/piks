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
    /** Nicht das allererste Bild: Filme beginnen oft im Schwarzen (µs) */
    fun stelle(r: MediaMetadataRetriever): Long = minOf(1_000_000L, (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) * 333)
    private val stufen = intArrayOf(200, 400, 800, 1280)
    private fun stufe(px: Int) = when { px <= 200 -> 0; px <= 400 -> 1; px <= 800 -> 2; else -> 3 }
    /** Je eine Schlange fürs Handy und für OneDrive, damit langsames Netz die eigenen Bilder nicht aufhält */
    private class Schlange(name: String, faeden: Int) {
        val stapel = ArrayDeque<Auftrag>(); val offen = HashMap<Long, Auftrag>(); val kaputt = HashSet<Long>(); val spaeter = HashMap<Long, Long>()
        init { repeat(faeden) { Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE); arbeiten() }, "$name$it").apply { isDaemon = true; start() } } }
        fun arbeiten() {
            while (true) {
                val a = synchronized(stapel) { while (stapel.isEmpty()) (stapel as Object).wait(); stapel.removeLast() }
                val r = runCatching { lesen(a.m, a.px) }; val b = r.getOrNull(); val netz = b == null && a.m.online != null && r.exceptionOrNull() !is Wolke.Fehlt
                val zu = (a.m.datei != null || a.m.geheim) && !Tresor.offen   // der Tresor ist inzwischen verschlossen: nichts Entschlüsseltes behalten, aber auch nicht als kaputt merken
                if (b != null && !zu) cache.put(a.key, Eintrag(b, a.m.geaendert, SystemClock.uptimeMillis()))
                val f = synchronized(stapel) { offen.remove(a.key); if (netz) spaeter[a.m.id] = SystemClock.uptimeMillis() + 8000 else if (b == null && !zu) kaputt += a.m.id; ArrayList(a.fertig) }
                if (netz) haupt.postDelayed({ f.forEach { it() } }, 8200) else haupt.post { f.forEach { it() } }   // kein Netz: später nochmal, nicht aufgeben
            }
        }
    }
    private val handy = Schlange("vorschau", 4); private val fern by lazy { Schlange("vorschau-od", 4) }
    private fun schlange(m: Medium) = if (m.online != null) fern else handy

    /** Aus dem Speicher – notfalls eine andere Größe, bis die richtige da ist. */
    fun hole(m: Medium, px: Int): Eintrag? {
        val s = stufe(px)
        cache.get(m.id * 4 + s)?.let { if (it.geaendert == m.geaendert) return it }
        return null
    }
    fun irgendeine(m: Medium): Eintrag? { for (s in 3 downTo 0) cache.get(m.id * 4 + s)?.let { if (it.geaendert == m.geaendert) return it }; return null }
    fun defekt(m: Medium): Boolean { val q = schlange(m); return synchronized(q.stapel) { m.id in q.kaputt } }

    fun bitte(m: Medium, px: Int, fertig: () -> Unit) {
        val s = stufe(px); val key = m.id * 4 + s; val q = schlange(m)
        synchronized(q.stapel) {
            if (m.id in q.kaputt) return
            q.spaeter[m.id]?.let { if (SystemClock.uptimeMillis() < it) return else q.spaeter.remove(m.id) }
            val a = q.offen[key]
            if (a != null) { if (a.fertig.size < 4) a.fertig += fertig; if (q.stapel.remove(a)) q.stapel.addLast(a); return }
            val n = Auftrag(key, m, stufen[s]); n.fertig += fertig
            q.offen[key] = n; q.stapel.addLast(n)
            while (q.stapel.size > 160) q.offen.remove(q.stapel.removeFirst().key)
            (q.stapel as Object).notify()
        }
    }
    /** Hintergrund-Thread */
    fun lesen(m: Medium, px: Int): Bitmap? {
        if (m.online != null) return Online.vorschau(m, px)
        if (m.geheim) return Tresor.vorschau(m, px)
        if (Titelbild.eigen(m)) return ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(m.uri.path!!))) { d, i, _ -> val f = px.toFloat() / maxOf(i.size.width, i.size.height); if (f < 1) d.setTargetSize(maxOf(1, (i.size.width * f).toInt()), maxOf(1, (i.size.height * f).toInt())) }
        if (m.datei == null) return Lager.ctx.contentResolver.loadThumbnail(m.uri, Size(px, px), null)
        return if (m.art == VIDEO) videoBild(m.datei, px) else ImageDecoder.decodeBitmap(Tresor.bild(m.datei)) { d, i, _ ->
            val f = px.toFloat() / maxOf(i.size.width, i.size.height); if (f < 1) d.setTargetSize(maxOf(1, (i.size.width * f).toInt()), maxOf(1, (i.size.height * f).toInt()))
        }
    }
    private fun videoBild(f: File, px: Int): Bitmap? {
        val r = MediaMetadataRetriever()
        return try { r.setDataSource(Tresor.quelle(f)); r.getScaledFrameAtTime(Vorschau.stelle(r), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px) } finally { r.release() }
    }
    fun leeren() { cache.evictAll() }
}
